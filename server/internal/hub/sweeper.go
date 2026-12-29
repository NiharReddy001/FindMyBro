package hub

import (
	"context"
	"log/slog"
	"time"

	"findmybro2/server/internal/protocol"
	"findmybro2/server/internal/store"
)

const perSweepTimeout = 10 * time.Second

// Sweeper periodically inspects active Redis rooms and transitions riders between
// LIVE (<15s), STALE (15-60s), and LOST (>60s), publishing presence_update events.
type Sweeper struct {
	store      *store.Store
	logger     *slog.Logger
	interval   time.Duration
	staleAfter time.Duration
	lostAfter  time.Duration
	nowFn      func() time.Time
}

// NewSweeper creates a background presence sweeper.
func NewSweeper(
	s *store.Store,
	logger *slog.Logger,
	interval time.Duration,
	staleAfter time.Duration,
	lostAfter time.Duration,
	nowFn func() time.Time,
) *Sweeper {
	if logger == nil {
		logger = slog.Default()
	}
	if nowFn == nil {
		nowFn = time.Now
	}
	return &Sweeper{
		store:      s,
		logger:     logger,
		interval:   interval,
		staleAfter: staleAfter,
		lostAfter:  lostAfter,
		nowFn:      nowFn,
	}
}

// Run executes the sweep loop until ctx is canceled.
func (s *Sweeper) Run(ctx context.Context) {
	ticker := time.NewTicker(s.interval)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			s.SweepOnce(ctx)
		}
	}
}

// SweepOnce performs a single presence sweep across all active rooms.
func (s *Sweeper) SweepOnce(parentCtx context.Context) {
	ctx, cancel := context.WithTimeout(parentCtx, perSweepTimeout)
	defer cancel()

	rooms, err := s.store.ListActiveRooms(ctx)
	if err != nil {
		if parentCtx.Err() == nil {
			s.logger.Warn("sweeper failed to list active rooms", "error", err)
		}
		return
	}
	nowMs := s.nowFn().UTC().UnixMilli()

	for _, roomCode := range rooms {
		if ctx.Err() != nil {
			return
		}
		transitions, empty, err := s.store.SweepRoom(ctx, roomCode, nowMs, s.staleAfter, s.lostAfter)
		if err != nil {
			s.logger.Warn("sweeper failed on room", "roomCode", roomCode, "error", err)
			continue
		}
		if empty {
			_ = s.store.RemoveActiveRoom(ctx, roomCode)
			continue
		}
		for _, t := range transitions {
			env := protocol.Envelope{
				Type:         protocol.MsgTypePresenceUpdate,
				RoomCode:     roomCode,
				ServerTimeMs: nowMs,
				Payload:      t,
			}
			if err := s.store.PublishEvent(ctx, roomCode, env); err != nil {
				s.logger.Warn("sweeper failed to publish presence_update",
					"roomCode", roomCode, "riderId", t.RiderId, "error", err)
			}
		}
	}
}
