package server

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"time"

	"github.com/coder/websocket"

	"findmybro2/server/internal/hub"
	"findmybro2/server/internal/protocol"
	"findmybro2/server/internal/store"
	"findmybro2/server/internal/token"
)

const wsWriteTimeout = 10 * time.Second

func (s *Server) handleWS(w http.ResponseWriter, r *http.Request) {
	rawToken := extractWSToken(r)
	if rawToken == "" {
		writeError(w, http.StatusUnauthorized, "missing_token", "missing wsToken")
		return
	}

	now := s.nowFn().UTC()
	claims, err := s.signer.Verify(rawToken, now)
	if err != nil {
		switch {
		case errors.Is(err, token.ErrExpired):
			writeError(w, http.StatusUnauthorized, "token_expired", "wsToken has expired")
		default:
			writeError(w, http.StatusUnauthorized, "invalid_token", "invalid wsToken")
		}
		return
	}

	checkCtx, cancel := context.WithTimeout(r.Context(), restTimeout)
	err = s.store.VerifyMember(checkCtx, claims.RoomCode, claims.RiderId)
	cancel()
	if err != nil {
		switch {
		case errors.Is(err, store.ErrRoomNotFound):
			writeError(w, http.StatusNotFound, "room_not_found", "Room "+claims.RoomCode+" not found")
		case errors.Is(err, store.ErrRiderNotInRoom):
			writeError(w, http.StatusUnauthorized, "rider_not_member", "rider is no longer a member of this room")
		default:
			s.logger.Error("ws membership check failed", "roomCode", claims.RoomCode, "error", err)
			writeError(w, http.StatusInternalServerError, "server_error", "failed to verify membership")
		}
		return
	}

	acceptOpts := &websocket.AcceptOptions{}
	if len(s.cfg.AllowedOrigins) > 0 {
		acceptOpts.OriginPatterns = s.cfg.AllowedOrigins
	}
	conn, err := websocket.Accept(w, r, acceptOpts)
	if err != nil {
		s.logger.Warn("websocket accept failed", "roomCode", claims.RoomCode, "error", err)
		return
	}
	conn.SetReadLimit(protocol.MaxWSMessageBytes)

	client := hub.NewClient(claims.RoomCode, claims.RiderId, claims.Callsign, func(reason string) {
		_ = conn.Close(websocket.StatusNormalClosure, reason)
	})

	// Subscribe to Redis Pub/Sub FIRST so no concurrent updates can slip between
	// reading the snapshot and listening to live events.
	regCtx, regCancel := context.WithTimeout(r.Context(), restTimeout)
	err = s.hub.Register(regCtx, client)
	regCancel()
	if err != nil {
		_ = conn.Close(websocket.StatusInternalError, "subscription failed")
		return
	}
	defer func() {
		s.hub.Unregister(client)
		client.SignalClose("connection closed")
	}()

	nowMs := s.nowFn().UTC().UnixMilli()
	initCtx, initCancel := context.WithTimeout(r.Context(), restTimeout)
	rider, prevPresence, err := s.store.TouchRiderOnConnect(initCtx, claims.RoomCode, claims.RiderId, nowMs)
	if err != nil {
		initCancel()
		if errors.Is(err, store.ErrRoomNotFound) || errors.Is(err, store.ErrRiderNotInRoom) {
			_ = conn.Close(websocket.StatusPolicyViolation, "room membership unavailable")
		} else {
			_ = conn.Close(websocket.StatusInternalError, "failed to load rider state")
		}
		return
	}
	snapshot, err := s.store.GetRoomSnapshot(initCtx, claims.RoomCode)
	initCancel()
	if err != nil {
		_ = conn.Close(websocket.StatusInternalError, "failed to read room snapshot")
		return
	}

	// Write room_snapshot synchronously before launching the write pump so it is
	// guaranteed to be the very first frame received by the client.
	snapBytes, err := protocol.EncodeEnvelope(protocol.Envelope{
		Type:         protocol.MsgTypeRoomSnapshot,
		RoomCode:     claims.RoomCode,
		ServerTimeMs: nowMs,
		Payload:      snapshot,
	})
	if err != nil {
		_ = conn.Close(websocket.StatusInternalError, "failed to encode snapshot")
		return
	}
	writeCtx, writeCancel := context.WithTimeout(r.Context(), wsWriteTimeout)
	err = conn.Write(writeCtx, websocket.MessageText, snapBytes)
	writeCancel()
	if err != nil {
		return
	}

	// Launch writer & RFC 6455 Ping/Pong heartbeat pumps.
	pumpCtx, pumpCancel := context.WithCancel(r.Context())
	defer pumpCancel()

	doneWrite := make(chan struct{})
	go func() {
		defer close(doneWrite)
		s.writePump(pumpCtx, conn, client)
	}()

	donePing := make(chan struct{})
	go func() {
		defer close(donePing)
		s.pingPump(pumpCtx, conn, client)
	}()

	// Broadcast rider_joined (and presence recovery if previously STALE/LOST).
	pubCtx, pubCancel := context.WithTimeout(pumpCtx, restTimeout)
	if prevPresence != "" && prevPresence != protocol.PresenceLive {
		_ = s.store.PublishEvent(pubCtx, claims.RoomCode, protocol.Envelope{
			Type:         protocol.MsgTypePresenceUpdate,
			RoomCode:     claims.RoomCode,
			ServerTimeMs: nowMs,
			Payload: protocol.PresenceUpdatePayload{
				RiderId:        rider.RiderId,
				Callsign:       rider.Callsign,
				Status:         protocol.PresenceLive,
				PreviousStatus: prevPresence,
				LastSeenMs:     nowMs,
			},
		})
	}
	_ = s.store.PublishEvent(pubCtx, claims.RoomCode, protocol.Envelope{
		Type:         protocol.MsgTypeRiderJoined,
		RoomCode:     claims.RoomCode,
		ServerTimeMs: nowMs,
		Payload:      protocol.RiderJoinedPayload{Rider: rider},
	})
	pubCancel()

	// Run read loop until disconnect or explicit leave.
	s.readPump(pumpCtx, conn, client, claims)

	pumpCancel()
	client.SignalClose("read loop ended")
	<-doneWrite
	<-donePing
}

func (s *Server) writePump(ctx context.Context, conn *websocket.Conn, client *hub.Client) {
	for {
		select {
		case <-ctx.Done():
			return
		case <-client.Done():
			return
		case msg := <-client.SendQueue():
			wCtx, cancel := context.WithTimeout(ctx, wsWriteTimeout)
			err := conn.Write(wCtx, websocket.MessageText, msg)
			cancel()
			if err != nil {
				client.SignalClose("write failed")
				return
			}
		}
	}
}

func (s *Server) pingPump(ctx context.Context, conn *websocket.Conn, client *hub.Client) {
	interval := s.cfg.PingInterval
	if interval <= 0 {
		interval = 15 * time.Second
	}
	pongWait := s.cfg.PongTimeout
	if pongWait <= 0 {
		pongWait = 10 * time.Second
	}

	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case <-client.Done():
			return
		case <-ticker.C:
			pCtx, cancel := context.WithTimeout(ctx, pongWait)
			err := conn.Ping(pCtx)
			cancel()
			if err != nil {
				s.logger.Debug("websocket ping failed", "roomCode", client.RoomCode, "riderId", client.RiderId, "error", err)
				client.SignalClose("ping timeout")
				return
			}
		}
	}
}

func (s *Server) readPump(ctx context.Context, conn *websocket.Conn, client *hub.Client, claims token.Claims) {
	for {
		msgType, data, err := conn.Read(ctx)
		if err != nil {
			return
		}
		if msgType != websocket.MessageText {
			s.sendClientError(client, "unsupported_frame", "only JSON text frames are supported")
			continue
		}

		var env protocol.InboundMessage
		if err := json.Unmarshal(data, &env); err != nil {
			s.sendClientError(client, "invalid_json", "message must be valid JSON")
			continue
		}

		switch env.Type {
		case protocol.MsgTypeTelemetry:
			s.handleTelemetry(ctx, client, claims, env.Payload)
		case protocol.MsgTypeSignal:
			s.handleSignal(ctx, client, claims, env.Payload)
		case protocol.MsgTypeLeave:
			s.handleLeave(client, claims)
			return
		case protocol.MsgTypePing:
			pongBytes, err := protocol.EncodeEnvelope(protocol.Envelope{
				Type:         protocol.MsgTypePong,
				RoomCode:     claims.RoomCode,
				ServerTimeMs: s.nowFn().UTC().UnixMilli(),
			})
			if err == nil {
				client.Enqueue(pongBytes)
			}
		default:
			s.sendClientError(client, "unknown_type", "unsupported message type: "+env.Type)
		}
	}
}

func (s *Server) handleTelemetry(ctx context.Context, client *hub.Client, claims token.Claims, raw json.RawMessage) {
	var in protocol.TelemetryInput
	if err := json.Unmarshal(raw, &in); err != nil {
		s.sendClientError(client, "invalid_telemetry", "invalid telemetry payload")
		return
	}
	nowMs := s.nowFn().UTC().UnixMilli()
	tel, err := protocol.ValidateTelemetry(in, claims.RiderId, claims.Callsign, nowMs)
	if err != nil {
		s.sendClientError(client, "invalid_telemetry", err.Error())
		return
	}

	opCtx, cancel := context.WithTimeout(ctx, restTimeout)
	defer cancel()

	res, err := s.store.SaveTelemetry(opCtx, claims.RoomCode, tel, nowMs)
	if err != nil {
		if errors.Is(err, store.ErrRoomNotFound) || errors.Is(err, store.ErrRiderNotInRoom) {
			s.sendClientError(client, "not_member", "rider is no longer in this room")
			client.SignalClose("not a room member")
			return
		}
		s.logger.Warn("save telemetry failed", "roomCode", claims.RoomCode, "riderId", claims.RiderId, "error", err)
		s.sendClientError(client, "server_error", "failed to persist telemetry")
		return
	}

	if res.PreviousPresence != "" && res.PreviousPresence != protocol.PresenceLive {
		_ = s.store.PublishEvent(opCtx, claims.RoomCode, protocol.Envelope{
			Type:         protocol.MsgTypePresenceUpdate,
			RoomCode:     claims.RoomCode,
			ServerTimeMs: nowMs,
			Payload: protocol.PresenceUpdatePayload{
				RiderId:        res.Rider.RiderId,
				Callsign:       res.Rider.Callsign,
				Status:         protocol.PresenceLive,
				PreviousStatus: res.PreviousPresence,
				LastSeenMs:     nowMs,
			},
		})
	}

	err = s.store.PublishEvent(opCtx, claims.RoomCode, protocol.Envelope{
		Type:         protocol.MsgTypeTelemetryUpdate,
		RoomCode:     claims.RoomCode,
		ServerTimeMs: nowMs,
		Payload: protocol.TelemetryUpdatePayload{
			Telemetry:    tel,
			Presence:     protocol.PresenceLive,
			IsLeader:     res.Rider.IsLeader,
			LastSeenMs:   nowMs,
			SpreadMeters: res.SpreadMeters,
		},
	})
	if err != nil {
		s.logger.Warn("publish telemetry_update failed", "roomCode", claims.RoomCode, "error", err)
	}
}

func (s *Server) handleSignal(ctx context.Context, client *hub.Client, claims token.Claims, raw json.RawMessage) {
	var in protocol.SignalInput
	if err := json.Unmarshal(raw, &in); err != nil {
		s.sendClientError(client, "invalid_signal", "invalid signal payload")
		return
	}

	opCtx, cancel := context.WithTimeout(ctx, restTimeout)
	defer cancel()

	var fallback *protocol.RiderTelemetry
	if in.Lat == nil || in.Lng == nil {
		if rider, err := s.store.GetRider(opCtx, claims.RoomCode, claims.RiderId); err == nil {
			fallback = rider.Telemetry
		}
	}

	nowMs := s.nowFn().UTC().UnixMilli()
	sig, err := protocol.ValidateSignal(in, claims.RiderId, claims.Callsign, fallback, nowMs)
	if err != nil {
		s.sendClientError(client, "invalid_signal", err.Error())
		return
	}

	res, err := s.store.SaveSignal(opCtx, claims.RoomCode, sig, nowMs)
	if err != nil {
		if errors.Is(err, store.ErrRoomNotFound) || errors.Is(err, store.ErrRiderNotInRoom) {
			s.sendClientError(client, "not_member", "rider is no longer in this room")
			client.SignalClose("not a room member")
			return
		}
		s.logger.Warn("save signal failed", "roomCode", claims.RoomCode, "error", err)
		s.sendClientError(client, "server_error", "failed to persist signal")
		return
	}

	if res.PreviousPresence != "" && res.PreviousPresence != protocol.PresenceLive {
		_ = s.store.PublishEvent(opCtx, claims.RoomCode, protocol.Envelope{
			Type:         protocol.MsgTypePresenceUpdate,
			RoomCode:     claims.RoomCode,
			ServerTimeMs: nowMs,
			Payload: protocol.PresenceUpdatePayload{
				RiderId:        claims.RiderId,
				Callsign:       claims.Callsign,
				Status:         protocol.PresenceLive,
				PreviousStatus: res.PreviousPresence,
				LastSeenMs:     nowMs,
			},
		})
	}

	err = s.store.PublishEvent(opCtx, claims.RoomCode, protocol.Envelope{
		Type:         protocol.MsgTypeSignalBroadcast,
		RoomCode:     claims.RoomCode,
		ServerTimeMs: nowMs,
		Payload:      sig,
	})
	if err != nil {
		s.logger.Warn("publish signal_broadcast failed", "roomCode", claims.RoomCode, "error", err)
	}
}

func (s *Server) handleLeave(client *hub.Client, claims token.Claims) {
	// Detach from client ctx cancellation so leave cleanup completes reliably.
	leaveCtx, cancel := context.WithTimeout(context.Background(), restTimeout)
	defer cancel()

	nowMs := s.nowFn().UTC().UnixMilli()
	res, err := s.store.LeaveRoom(leaveCtx, claims.RoomCode, claims.RiderId, nowMs)
	if err != nil {
		s.logger.Warn("leave room failed", "roomCode", claims.RoomCode, "riderId", claims.RiderId, "error", err)
		client.SignalClose("leave failed")
		return
	}
	if res.Removed && !res.RoomEmpty {
		_ = s.store.PublishEvent(leaveCtx, claims.RoomCode, protocol.Envelope{
			Type:         protocol.MsgTypeRiderLeft,
			RoomCode:     claims.RoomCode,
			ServerTimeMs: nowMs,
			Payload: protocol.RiderLeftPayload{
				RiderId:      claims.RiderId,
				Callsign:     claims.Callsign,
				Reason:       "leave",
				NewLeaderId:  res.NewLeaderId,
				SpreadMeters: res.SpreadMeters,
			},
		})
	}
	client.SignalClose("left room")
}

func (s *Server) sendClientError(client *hub.Client, code, message string) {
	msg, err := protocol.EncodeEnvelope(protocol.Envelope{
		Type:         protocol.MsgTypeError,
		RoomCode:     client.RoomCode,
		ServerTimeMs: s.nowFn().UTC().UnixMilli(),
		Payload: protocol.ErrorPayload{
			Code:    code,
			Message: message,
		},
	})
	if err == nil {
		client.Enqueue(msg)
	}
}

func extractWSToken(r *http.Request) string {
	auth := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(auth) > 7 && strings.EqualFold(auth[:7], "Bearer ") {
		if tok := strings.TrimSpace(auth[7:]); tok != "" {
			return tok
		}
	}
	return strings.TrimSpace(r.URL.Query().Get("token"))
}
