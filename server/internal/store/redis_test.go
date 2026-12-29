package store

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"testing"
	"time"

	"github.com/alicebob/miniredis/v2"

	"findmybro2/server/internal/protocol"
)

func newTestStore(t *testing.T) (*Store, *miniredis.Miniredis) {
	t.Helper()
	mr := miniredis.RunT(t)
	rdb, err := NewClient("redis://" + mr.Addr() + "/0")
	if err != nil {
		t.Fatalf("new redis client: %v", err)
	}
	t.Cleanup(func() { _ = rdb.Close() })
	return New(rdb), mr
}

func TestParseRedisOptionsLocalAndUpstashTLS(t *testing.T) {
	localOpts, err := ParseRedisOptions("redis://localhost:6379/2")
	if err != nil {
		t.Fatalf("parse local url: %v", err)
	}
	if localOpts.Addr != "localhost:6379" || localOpts.DB != 2 || localOpts.TLSConfig != nil {
		t.Fatalf("unexpected local opts: addr=%s db=%d tls=%v", localOpts.Addr, localOpts.DB, localOpts.TLSConfig)
	}

	upstashOpts, err := ParseRedisOptions("rediss://default:secret@sample-123.upstash.io:6379")
	if err != nil {
		t.Fatalf("parse upstash url: %v", err)
	}
	if upstashOpts.Addr != "sample-123.upstash.io:6379" || upstashOpts.Username != "default" || upstashOpts.Password != "secret" {
		t.Fatalf("unexpected upstash auth/addr: %+v", upstashOpts)
	}
	if upstashOpts.TLSConfig == nil || upstashOpts.TLSConfig.MinVersion < tls.VersionTLS12 {
		t.Fatalf("expected TLS 1.2+ config for rediss://, got %+v", upstashOpts.TLSConfig)
	}
}

func TestRoomLifecycleCapacityAndSweeper(t *testing.T) {
	ctx := context.Background()
	st, _ := newTestStore(t)
	baseMs := int64(1_767_052_800_000)

	code, leader, err := st.CreateRoom(ctx, "NIHAR", baseMs)
	if err != nil {
		t.Fatalf("create room: %v", err)
	}
	if !leader.IsLeader || !protocol.IsValidRoomCode(code) {
		t.Fatalf("unexpected room/leader: %s %+v", code, leader)
	}

	// Missing room returns ErrRoomNotFound.
	if _, err := st.JoinRoom(ctx, "ZZZZZZ", "GHOST", baseMs); !errors.Is(err, ErrRoomNotFound) {
		t.Fatalf("expected ErrRoomNotFound, got %v", err)
	}

	// Fill up to MaxConvoyRiders (25) and confirm 26th fails with ErrRoomFull.
	var second protocol.RiderState
	for i := 1; i < protocol.MaxConvoyRiders; i++ {
		r, err := st.JoinRoom(ctx, code, fmt.Sprintf("RIDER%d", i), baseMs+int64(i)*10)
		if err != nil {
			t.Fatalf("join rider %d: %v", i, err)
		}
		if i == 1 {
			second = r
		}
	}
	if _, err := st.JoinRoom(ctx, code, "OVERFLOW", baseMs+500); !errors.Is(err, ErrRoomFull) {
		t.Fatalf("expected ErrRoomFull, got %v", err)
	}

	// Persist telemetry and verify large epoch ms survives Lua cjson round-trip cleanly.
	tel := protocol.RiderTelemetry{
		RiderId:     second.RiderId,
		Callsign:    second.Callsign,
		Lat:         17.4401,
		Lng:         78.3489,
		SpeedMps:    12.5,
		BearingDeg:  90,
		TimestampMs: baseMs + 1000,
	}
	saveRes, err := st.SaveTelemetry(ctx, code, tel, baseMs+1000)
	if err != nil {
		t.Fatalf("save telemetry: %v", err)
	}
	if saveRes.Rider.Telemetry == nil || saveRes.Rider.LastSeenMs != baseMs+1000 {
		t.Fatalf("unexpected saved telemetry rider: %+v", saveRes.Rider)
	}

	// Sweep at +20s: leader (lastSeen baseMs) -> STALE, second (lastSeen +1s) -> STALE too.
	transitions, empty, err := st.SweepRoom(ctx, code, baseMs+20_000, 15*time.Second, 60*time.Second)
	if err != nil || empty {
		t.Fatalf("sweep stale failed: empty=%v err=%v", empty, err)
	}
	if len(transitions) != protocol.MaxConvoyRiders {
		t.Fatalf("expected %d STALE transitions, got %d", protocol.MaxConvoyRiders, len(transitions))
	}

	// Re-sweeping at the same timestamp must be idempotent (zero duplicate transitions).
	again, _, err := st.SweepRoom(ctx, code, baseMs+20_000, 15*time.Second, 60*time.Second)
	if err != nil || len(again) != 0 {
		t.Fatalf("expected zero duplicate transitions, got %d (err=%v)", len(again), err)
	}

	// Sweep at +65s -> all LOST.
	lost, _, err := st.SweepRoom(ctx, code, baseMs+65_000, 15*time.Second, 60*time.Second)
	if err != nil || len(lost) != protocol.MaxConvoyRiders {
		t.Fatalf("expected %d LOST transitions, got %d (err=%v)", protocol.MaxConvoyRiders, len(lost), err)
	}
	for _, tr := range lost {
		if tr.Status != protocol.PresenceLost || tr.PreviousStatus != protocol.PresenceStale {
			t.Fatalf("unexpected transition: %+v", tr)
		}
	}

	// Leader leaving promotes earliest joined rider (second).
	leaveRes, err := st.LeaveRoom(ctx, code, leader.RiderId, baseMs+70_000)
	if err != nil {
		t.Fatalf("leader leave: %v", err)
	}
	if !leaveRes.Removed || leaveRes.RoomEmpty || leaveRes.NewLeaderId != second.RiderId {
		t.Fatalf("expected %s promoted to leader, got %+v", second.RiderId, leaveRes)
	}
}

func TestLeaveLastRiderDeletesRoom(t *testing.T) {
	ctx := context.Background()
	st, mr := newTestStore(t)
	nowMs := int64(1_767_052_800_000)

	code, leader, err := st.CreateRoom(ctx, "SOLO", nowMs)
	if err != nil {
		t.Fatalf("create room: %v", err)
	}
	res, err := st.LeaveRoom(ctx, code, leader.RiderId, nowMs+1000)
	if err != nil {
		t.Fatalf("leave: %v", err)
	}
	if !res.Removed || !res.RoomEmpty {
		t.Fatalf("expected room removed and empty, got %+v", res)
	}
	if mr.Exists(roomMetaKey(code)) || mr.Exists(roomRidersKey(code)) {
		t.Fatal("expected Redis room keys to be deleted after last rider left")
	}
	if _, err := st.GetRoomSnapshot(ctx, code); !errors.Is(err, ErrRoomNotFound) {
		t.Fatalf("expected ErrRoomNotFound after cleanup, got %v", err)
	}
}
