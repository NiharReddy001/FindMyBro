package server

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"time"

	"findmybro2/server/internal/config"
	"findmybro2/server/internal/hub"
	"findmybro2/server/internal/protocol"
	"findmybro2/server/internal/store"
	"findmybro2/server/internal/token"
)

const (
	maxJSONBodyBytes = 4 * 1024
	restTimeout      = 5 * time.Second
)

// Server wires REST and WebSocket endpoints onto a net/http ServeMux.
type Server struct {
	cfg    config.Config
	store  *store.Store
	hub    *hub.Hub
	signer *token.Signer
	logger *slog.Logger
	nowFn  func() time.Time
	mux    *http.ServeMux
}

// New constructs a Server and registers all v1 routes.
func New(
	cfg config.Config,
	s *store.Store,
	h *hub.Hub,
	signer *token.Signer,
	logger *slog.Logger,
	nowFn func() time.Time,
) *Server {
	if logger == nil {
		logger = slog.Default()
	}
	if nowFn == nil {
		nowFn = time.Now
	}
	srv := &Server{
		cfg:    cfg,
		store:  s,
		hub:    h,
		signer: signer,
		logger: logger,
		nowFn:  nowFn,
		mux:    http.NewServeMux(),
	}
	srv.routes()
	return srv
}

// Handler returns the root http.Handler for net/http.Server or httptest.
func (s *Server) Handler() http.Handler {
	return s.mux
}

func (s *Server) routes() {
	s.mux.HandleFunc("GET /healthz", s.handleHealthz)
	s.mux.HandleFunc("POST /v1/rooms", s.handleCreateRoom)
	s.mux.HandleFunc("POST /v1/rooms/{code}/join", s.handleJoinRoom)
	s.mux.HandleFunc("GET /v1/ws", s.handleWS)
}

func (s *Server) handleHealthz(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), restTimeout)
	defer cancel()

	nowMs := s.nowFn().UTC().UnixMilli()
	if err := s.store.Ping(ctx); err != nil {
		s.logger.Warn("healthz redis ping failed", "error", err)
		writeJSON(w, http.StatusServiceUnavailable, protocol.HealthResponse{
			Status:       "degraded",
			Redis:        "error",
			ServerTimeMs: nowMs,
		})
		return
	}
	writeJSON(w, http.StatusOK, protocol.HealthResponse{
		Status:       "ok",
		Redis:        "ok",
		ServerTimeMs: nowMs,
	})
}

func (s *Server) handleCreateRoom(w http.ResponseWriter, r *http.Request) {
	var req protocol.RoomActionRequest
	if err := decodeJSONBody(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	callsign, err := protocol.ValidateCallsign(req.Callsign)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid_callsign", err.Error())
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), restTimeout)
	defer cancel()

	now := s.nowFn().UTC()
	roomCode, rider, err := s.store.CreateRoom(ctx, callsign, now.UnixMilli())
	if err != nil {
		s.logger.Error("create room failed", "error", err)
		writeError(w, http.StatusInternalServerError, "server_error", "failed to create room")
		return
	}

	wsToken, createdAtMs, expiresAtMs, err := s.signer.Sign(roomCode, rider.RiderId, rider.Callsign, true, now)
	if err != nil {
		s.logger.Error("sign token failed", "error", err)
		writeError(w, http.StatusInternalServerError, "server_error", "failed to sign ws token")
		return
	}

	writeJSON(w, http.StatusCreated, protocol.RoomSessionResponse{
		RoomCode:    roomCode,
		RiderId:     rider.RiderId,
		Callsign:    rider.Callsign,
		IsLeader:    true,
		WSToken:     wsToken,
		CreatedAtMs: createdAtMs,
		ExpiresAtMs: expiresAtMs,
	})
}

func (s *Server) handleJoinRoom(w http.ResponseWriter, r *http.Request) {
	roomCode := protocol.NormalizeRoomCode(r.PathValue("code"))
	if !protocol.IsValidRoomCode(roomCode) {
		writeError(w, http.StatusBadRequest, "invalid_room_code", "room code must be 6 characters from ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
		return
	}

	var req protocol.RoomActionRequest
	if err := decodeJSONBody(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	callsign, err := protocol.ValidateCallsign(req.Callsign)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid_callsign", err.Error())
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), restTimeout)
	defer cancel()

	now := s.nowFn().UTC()
	rider, err := s.store.JoinRoom(ctx, roomCode, callsign, now.UnixMilli())
	if err != nil {
		switch {
		case errors.Is(err, store.ErrRoomNotFound):
			writeError(w, http.StatusNotFound, "room_not_found", "Room "+roomCode+" not found")
		case errors.Is(err, store.ErrRoomFull):
			writeError(w, http.StatusConflict, "room_full", "Room "+roomCode+" is full")
		default:
			s.logger.Error("join room failed", "roomCode", roomCode, "error", err)
			writeError(w, http.StatusInternalServerError, "server_error", "failed to join room")
		}
		return
	}

	wsToken, createdAtMs, expiresAtMs, err := s.signer.Sign(roomCode, rider.RiderId, rider.Callsign, false, now)
	if err != nil {
		s.logger.Error("sign token failed", "roomCode", roomCode, "error", err)
		writeError(w, http.StatusInternalServerError, "server_error", "failed to sign ws token")
		return
	}

	writeJSON(w, http.StatusOK, protocol.RoomSessionResponse{
		RoomCode:    roomCode,
		RiderId:     rider.RiderId,
		Callsign:    rider.Callsign,
		IsLeader:    false,
		WSToken:     wsToken,
		CreatedAtMs: createdAtMs,
		ExpiresAtMs: expiresAtMs,
	})
}

func decodeJSONBody(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, maxJSONBodyBytes)
	defer r.Body.Close()

	dec := json.NewDecoder(r.Body)
	if err := dec.Decode(dst); err != nil {
		return errors.New("invalid JSON request body")
	}
	if err := dec.Decode(&struct{}{}); !errors.Is(err, io.EOF) {
		return errors.New("request body must contain a single JSON object")
	}
	return nil
}

func writeError(w http.ResponseWriter, status int, code, message string) {
	writeJSON(w, status, protocol.APIErrorResponse{
		Error:   code,
		Message: message,
	})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}
