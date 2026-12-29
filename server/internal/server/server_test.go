package server

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/alicebob/miniredis/v2"
	"github.com/coder/websocket"

	"findmybro2/server/internal/config"
	"findmybro2/server/internal/hub"
	"findmybro2/server/internal/protocol"
	"findmybro2/server/internal/store"
	"findmybro2/server/internal/token"
)

type testEnv struct {
	t       *testing.T
	mr      *miniredis.Miniredis
	store   *store.Store
	hub     *hub.Hub
	sweeper *hub.Sweeper
	httpSrv *httptest.Server
	clockMs *atomic.Int64
	signer  *token.Signer
}

func newTestEnv(t *testing.T, sweepInterval, pingInterval time.Duration) *testEnv {
	t.Helper()
	mr := miniredis.RunT(t)
	rdb, err := store.NewClient("redis://" + mr.Addr() + "/0")
	if err != nil {
		t.Fatalf("new redis client: %v", err)
	}
	st := store.New(rdb)

	cfg := config.Config{
		Port:          "0",
		RedisURL:      "redis://" + mr.Addr() + "/0",
		TokenSecret:   []byte("test-convoy-secret-0123456789abcdef"),
		Env:           "dev",
		TokenTTL:      12 * time.Hour,
		PingInterval:  pingInterval,
		PongTimeout:   2 * time.Second,
		SweepInterval: sweepInterval,
		StaleAfter:    15 * time.Second,
		LostAfter:     60 * time.Second,
	}

	var clockMs atomic.Int64
	clockMs.Store(1_767_052_800_000)
	nowFn := func() time.Time { return time.UnixMilli(clockMs.Load()).UTC() }

	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	signer, err := token.NewSigner(cfg.TokenSecret, cfg.TokenTTL)
	if err != nil {
		t.Fatalf("new signer: %v", err)
	}
	h := hub.New(st, logger)
	sw := hub.NewSweeper(st, logger, cfg.SweepInterval, cfg.StaleAfter, cfg.LostAfter, nowFn)
	srv := New(cfg, st, h, signer, logger, nowFn)
	ts := httptest.NewServer(srv.Handler())

	t.Cleanup(func() {
		h.Close()
		ts.Close()
		_ = st.Close()
	})

	return &testEnv{
		t:       t,
		mr:      mr,
		store:   st,
		hub:     h,
		sweeper: sw,
		httpSrv: ts,
		clockMs: &clockMs,
		signer:  signer,
	}
}

type rawEnvelope struct {
	Type         string          `json:"type"`
	RoomCode     string          `json:"roomCode"`
	ServerTimeMs int64           `json:"serverTimeMs"`
	Payload      json.RawMessage `json:"payload"`
}

func (e *testEnv) postJSON(path string, body any) (int, []byte) {
	e.t.Helper()
	b, err := json.Marshal(body)
	if err != nil {
		e.t.Fatalf("marshal body: %v", err)
	}
	resp, err := http.Post(e.httpSrv.URL+path, "application/json", bytes.NewReader(b))
	if err != nil {
		e.t.Fatalf("POST %s: %v", path, err)
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, data
}

func (e *testEnv) createRoom(callsign string) protocol.RoomSessionResponse {
	e.t.Helper()
	status, data := e.postJSON("/v1/rooms", map[string]string{"callsign": callsign})
	if status != http.StatusCreated {
		e.t.Fatalf("create room expected 201, got %d: %s", status, string(data))
	}
	var res protocol.RoomSessionResponse
	if err := json.Unmarshal(data, &res); err != nil {
		e.t.Fatalf("unmarshal create room: %v", err)
	}
	return res
}

func (e *testEnv) joinRoom(code, callsign string) protocol.RoomSessionResponse {
	e.t.Helper()
	status, data := e.postJSON("/v1/rooms/"+code+"/join", map[string]string{"callsign": callsign})
	if status != http.StatusOK {
		e.t.Fatalf("join room expected 200, got %d: %s", status, string(data))
	}
	var res protocol.RoomSessionResponse
	if err := json.Unmarshal(data, &res); err != nil {
		e.t.Fatalf("unmarshal join room: %v", err)
	}
	return res
}

func (e *testEnv) dialWS(wsToken string, useQuery bool) *websocket.Conn {
	e.t.Helper()
	wsURL := "ws" + strings.TrimPrefix(e.httpSrv.URL, "http") + "/v1/ws"
	opts := &websocket.DialOptions{}
	if useQuery {
		wsURL += "?token=" + wsToken
	} else {
		opts.HTTPHeader = http.Header{"Authorization": []string{"Bearer " + wsToken}}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, _, err := websocket.Dial(ctx, wsURL, opts)
	if err != nil {
		e.t.Fatalf("ws dial failed: %v", err)
	}
	e.t.Cleanup(func() { _ = conn.CloseNow() })
	return conn
}

func writeWSJSON(t *testing.T, conn *websocket.Conn, v any) {
	t.Helper()
	data, err := json.Marshal(v)
	if err != nil {
		t.Fatalf("marshal ws frame: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	if err := conn.Write(ctx, websocket.MessageText, data); err != nil {
		t.Fatalf("ws write failed: %v", err)
	}
}

func readEnvelope(t *testing.T, conn *websocket.Conn, timeout time.Duration) rawEnvelope {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	_, data, err := conn.Read(ctx)
	if err != nil {
		t.Fatalf("ws read failed: %v", err)
	}
	var env rawEnvelope
	if err := json.Unmarshal(data, &env); err != nil {
		t.Fatalf("unmarshal envelope %q: %v", string(data), err)
	}
	return env
}

func waitForType(t *testing.T, conn *websocket.Conn, want string, timeout time.Duration) rawEnvelope {
	t.Helper()
	deadline := time.Now().Add(timeout)
	for {
		remaining := time.Until(deadline)
		if remaining <= 0 {
			t.Fatalf("timed out waiting for message type %q", want)
		}
		env := readEnvelope(t, conn, remaining)
		if env.Type == want {
			return env
		}
	}
}

func TestHealthzAndRESTAuthValidation(t *testing.T) {
	env := newTestEnv(t, 5*time.Second, 15*time.Second)

	resp, err := http.Get(env.httpSrv.URL + "/healthz")
	if err != nil {
		t.Fatalf("GET /healthz: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200, got %d", resp.StatusCode)
	}
	var health protocol.HealthResponse
	if err := json.NewDecoder(resp.Body).Decode(&health); err != nil {
		t.Fatalf("decode healthz: %v", err)
	}
	if health.Status != "ok" || health.Redis != "ok" || health.ServerTimeMs != env.clockMs.Load() {
		t.Fatalf("unexpected health response: %+v", health)
	}

	// Bad callsign -> 400.
	if status, _ := env.postJSON("/v1/rooms", map[string]string{"callsign": "X"}); status != http.StatusBadRequest {
		t.Fatalf("expected 400 for short callsign, got %d", status)
	}
	// Invalid room code format -> 400.
	if status, _ := env.postJSON("/v1/rooms/BAD01!/join", map[string]string{"callsign": "ARJUN"}); status != http.StatusBadRequest {
		t.Fatalf("expected 400 for invalid room code, got %d", status)
	}
	// Valid format, missing room -> 404.
	if status, _ := env.postJSON("/v1/rooms/ZZZZZZ/join", map[string]string{"callsign": "ARJUN"}); status != http.StatusNotFound {
		t.Fatalf("expected 404 for unknown room, got %d", status)
	}
	// Missing WS token -> 401.
	wsURL := "ws" + strings.TrimPrefix(env.httpSrv.URL, "http") + "/v1/ws"
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	if _, httpResp, err := websocket.Dial(ctx, wsURL, nil); err == nil || httpResp == nil || httpResp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 without token, got resp=%v err=%v", httpResp, err)
	}
}

func TestLiveWSBroadcastSignalLeaveAndLeaderPromotion(t *testing.T) {
	env := newTestEnv(t, 5*time.Second, 15*time.Second)

	nihar := env.createRoom("nihar")
	if nihar.Callsign != "NIHAR" || !nihar.IsLeader {
		t.Fatalf("unexpected leader session: %+v", nihar)
	}
	arjun := env.joinRoom(nihar.RoomCode, "arjun")
	if arjun.Callsign != "ARJUN" || arjun.IsLeader || arjun.RoomCode != nihar.RoomCode {
		t.Fatalf("unexpected join session: %+v", arjun)
	}

	// Connect leader via Authorization header and confirm immediate room_snapshot is frame #1.
	c1 := env.dialWS(nihar.WSToken, false)
	snap1Env := readEnvelope(t, c1, 3*time.Second)
	if snap1Env.Type != protocol.MsgTypeRoomSnapshot {
		t.Fatalf("expected immediate room_snapshot, got %q", snap1Env.Type)
	}
	var snap1 protocol.RoomSnapshotPayload
	if err := json.Unmarshal(snap1Env.Payload, &snap1); err != nil {
		t.Fatalf("decode snapshot: %v", err)
	}
	if snap1.RoomCode != nihar.RoomCode || len(snap1.Riders) != 2 || snap1.LeaderId != nihar.RiderId {
		t.Fatalf("unexpected snapshot: %+v", snap1)
	}

	// Connect second rider via ?token= query param.
	c2 := env.dialWS(arjun.WSToken, true)
	snap2Env := readEnvelope(t, c2, 3*time.Second)
	if snap2Env.Type != protocol.MsgTypeRoomSnapshot {
		t.Fatalf("expected immediate room_snapshot for c2, got %q", snap2Env.Type)
	}
	waitForType(t, c1, protocol.MsgTypeRiderJoined, 3*time.Second)

	// Send telemetry from c2 with spoofed riderId/callsign -> server must overwrite from wsToken!
	writeWSJSON(t, c2, map[string]any{
		"type": "telemetry",
		"payload": map[string]any{
			"riderId":        "spoofed-id",
			"callsign":       "HACKER",
			"lat":            17.4401,
			"lng":            78.3489,
			"speedMps":       14.2,
			"bearingDeg":     142.5,
			"accuracyMeters": 4.5,
			"batteryPercent": 84,
			"isEcoThermal":   false,
			"timestampMs":    env.clockMs.Load(),
		},
	})
	telEnv := waitForType(t, c1, protocol.MsgTypeTelemetryUpdate, 3*time.Second)
	var telPayload protocol.TelemetryUpdatePayload
	if err := json.Unmarshal(telEnv.Payload, &telPayload); err != nil {
		t.Fatalf("decode telemetry_update: %v", err)
	}
	if telPayload.Telemetry.RiderId != arjun.RiderId || telPayload.Telemetry.Callsign != "ARJUN" {
		t.Fatalf("spoofed identity was not overwritten: %+v", telPayload.Telemetry)
	}
	if telPayload.Presence != protocol.PresenceLive || telPayload.Telemetry.Lat != 17.4401 {
		t.Fatalf("unexpected telemetry payload: %+v", telPayload)
	}

	// Send quick signal from c2 without lat/lng -> should fall back to c2's last known telemetry!
	writeWSJSON(t, c2, map[string]any{
		"type": "signal",
		"payload": map[string]any{
			"type":    "FUEL",
			"message": "Low fuel at exit 4",
		},
	})
	sigEnv := waitForType(t, c1, protocol.MsgTypeSignalBroadcast, 3*time.Second)
	var sig protocol.QuickSignal
	if err := json.Unmarshal(sigEnv.Payload, &sig); err != nil {
		t.Fatalf("decode signal_broadcast: %v", err)
	}
	if sig.Type != protocol.SignalFuel || sig.RiderId != arjun.RiderId || sig.Lat == nil || *sig.Lat != 17.4401 {
		t.Fatalf("unexpected signal broadcast: %+v", sig)
	}

	// Application-level ping -> pong.
	writeWSJSON(t, c1, map[string]any{"type": "ping"})
	waitForType(t, c1, protocol.MsgTypePong, 3*time.Second)

	// Leader sends clean leave -> c2 receives rider_left with newLeaderId == arjun.RiderId.
	writeWSJSON(t, c1, map[string]any{"type": "leave"})
	leftEnv := waitForType(t, c2, protocol.MsgTypeRiderLeft, 3*time.Second)
	var left protocol.RiderLeftPayload
	if err := json.Unmarshal(leftEnv.Payload, &left); err != nil {
		t.Fatalf("decode rider_left: %v", err)
	}
	if left.RiderId != nihar.RiderId || left.NewLeaderId != arjun.RiderId || left.Reason != "leave" {
		t.Fatalf("unexpected rider_left payload: %+v", left)
	}

	// Verify leader who explicitly left cannot reconnect with the old token.
	wsURL := "ws" + strings.TrimPrefix(env.httpSrv.URL, "http") + "/v1/ws?token=" + nihar.WSToken
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	if _, resp, err := websocket.Dial(ctx, wsURL, nil); err == nil || resp == nil || resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for rider who left, got resp=%v err=%v", resp, err)
	}
}

func TestLiveWSStalenessSweeperAndRecovery(t *testing.T) {
	env := newTestEnv(t, 40*time.Millisecond, 15*time.Second)

	sweepCtx, sweepCancel := context.WithCancel(context.Background())
	sweeperDone := make(chan struct{})
	go func() {
		defer close(sweeperDone)
		env.sweeper.Run(sweepCtx)
	}()
	defer func() {
		sweepCancel()
		<-sweeperDone
	}()

	nihar := env.createRoom("NIHAR")
	arjun := env.joinRoom(nihar.RoomCode, "ARJUN")

	c1 := env.dialWS(nihar.WSToken, false)
	_ = readEnvelope(t, c1, 3*time.Second) // room_snapshot

	c2 := env.dialWS(arjun.WSToken, false)
	_ = readEnvelope(t, c2, 3*time.Second) // room_snapshot
	waitForType(t, c1, protocol.MsgTypeRiderJoined, 3*time.Second)

	// Advance clock by 16s -> background sweeper transitions riders to STALE.
	env.clockMs.Add(16_000)
	staleEnv := waitForType(t, c1, protocol.MsgTypePresenceUpdate, 3*time.Second)
	var stalePayload protocol.PresenceUpdatePayload
	if err := json.Unmarshal(staleEnv.Payload, &stalePayload); err != nil {
		t.Fatalf("decode presence_update: %v", err)
	}
	if stalePayload.Status != protocol.PresenceStale || stalePayload.PreviousStatus != protocol.PresenceLive {
		t.Fatalf("expected LIVE->STALE, got %+v", stalePayload)
	}

	// Advance clock past 60s -> background sweeper transitions riders to LOST.
	env.clockMs.Add(45_000) // total +61s
	deadline := time.Now().Add(3 * time.Second)
	sawLost := false
	for !sawLost && time.Now().Before(deadline) {
		msg := readEnvelope(t, c1, time.Until(deadline))
		if msg.Type != protocol.MsgTypePresenceUpdate {
			continue
		}
		var p protocol.PresenceUpdatePayload
		if err := json.Unmarshal(msg.Payload, &p); err == nil && p.Status == protocol.PresenceLost {
			sawLost = true
			if p.PreviousStatus != protocol.PresenceStale {
				t.Fatalf("expected STALE->LOST, got %+v", p)
			}
		}
	}
	if !sawLost {
		t.Fatal("timed out waiting for LOST presence_update")
	}

	// Sending fresh telemetry from c2 must immediately recover c2 back to LIVE.
	writeWSJSON(t, c2, map[string]any{
		"type": "telemetry",
		"payload": map[string]any{
			"lat": 17.3900,
			"lng": 78.4900,
		},
	})
	deadline = time.Now().Add(3 * time.Second)
	sawLiveRecovery := false
	for !sawLiveRecovery && time.Now().Before(deadline) {
		msg := readEnvelope(t, c1, time.Until(deadline))
		if msg.Type != protocol.MsgTypePresenceUpdate {
			continue
		}
		var p protocol.PresenceUpdatePayload
		if err := json.Unmarshal(msg.Payload, &p); err == nil && p.RiderId == arjun.RiderId && p.Status == protocol.PresenceLive {
			sawLiveRecovery = true
			if p.PreviousStatus != protocol.PresenceLost {
				t.Fatalf("expected LOST->LIVE recovery, got %+v", p)
			}
		}
	}
	if !sawLiveRecovery {
		t.Fatal("timed out waiting for LOST->LIVE recovery presence_update")
	}
}

func TestReconnectReplacesOldSocketWithoutRemoval(t *testing.T) {
	env := newTestEnv(t, 5*time.Second, 15*time.Second)

	nihar := env.createRoom("NIHAR")
	c1 := env.dialWS(nihar.WSToken, false)
	_ = readEnvelope(t, c1, 3*time.Second)                    // snapshot
	waitForType(t, c1, protocol.MsgTypeRiderJoined, 2*time.Second) // drain c1's own join broadcast

	// Second connection for the same rider replaces c1 cleanly.
	c1New := env.dialWS(nihar.WSToken, false)
	snapEnv := readEnvelope(t, c1New, 3*time.Second)
	if snapEnv.Type != protocol.MsgTypeRoomSnapshot {
		t.Fatalf("expected snapshot on reconnect, got %q", snapEnv.Type)
	}

	// c1New should still be able to send telemetry and receive its own broadcast.
	writeWSJSON(t, c1New, map[string]any{
		"type": "telemetry",
		"payload": map[string]any{
			"lat": 17.385,
			"lng": 78.4867,
		},
	})
	waitForType(t, c1New, protocol.MsgTypeTelemetryUpdate, 3*time.Second)

	// Confirm the replaced connection actually receives a close error (ignoring any in-flight frame).
	readCtx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	for {
		_, _, err := c1.Read(readCtx)
		if err != nil {
			if readCtx.Err() != nil {
				t.Fatalf("timed out waiting for replaced connection to close: %v", err)
			}
			break
		}
	}

	// Confirm the rider was NOT removed from Redis by the old socket teardown.
	snap, err := env.store.GetRoomSnapshot(context.Background(), nihar.RoomCode)
	if err != nil {
		t.Fatalf("snapshot after reconnect: %v", err)
	}
	if len(snap.Riders) != 1 || snap.Riders[0].RiderId != nihar.RiderId {
		t.Fatalf("expected replaced rider to stay in room, got %+v", snap.Riders)
	}
}

func TestMultiInstanceRedisPubSubFanOut(t *testing.T) {
	mr := miniredis.RunT(t)
	newNode := func() (*httptest.Server, *hub.Hub, *store.Store) {
		rdb, err := store.NewClient("redis://" + mr.Addr() + "/0")
		if err != nil {
			t.Fatalf("new redis client: %v", err)
		}
		st := store.New(rdb)
		cfg := config.Config{
			Port:          "0",
			RedisURL:      "redis://" + mr.Addr() + "/0",
			TokenSecret:   []byte("shared-cluster-secret-0123456789abcdef"),
			Env:           "dev",
			TokenTTL:      12 * time.Hour,
			PingInterval:  15 * time.Second,
			PongTimeout:   2 * time.Second,
			SweepInterval: 5 * time.Second,
			StaleAfter:    15 * time.Second,
			LostAfter:     60 * time.Second,
		}
		logger := slog.New(slog.NewTextHandler(io.Discard, nil))
		signer, err := token.NewSigner(cfg.TokenSecret, cfg.TokenTTL)
		if err != nil {
			t.Fatalf("new signer: %v", err)
		}
		h := hub.New(st, logger)
		srv := New(cfg, st, h, signer, logger, time.Now)
		ts := httptest.NewServer(srv.Handler())
		t.Cleanup(func() {
			h.Close()
			ts.Close()
			_ = st.Close()
		})
		return ts, h, st
	}

	nodeA, _, _ := newNode()
	nodeB, _, _ := newNode()

	post := func(base, path string, body any) (int, []byte) {
		b, _ := json.Marshal(body)
		resp, err := http.Post(base+path, "application/json", bytes.NewReader(b))
		if err != nil {
			t.Fatalf("POST %s%s: %v", base, path, err)
		}
		defer resp.Body.Close()
		data, _ := io.ReadAll(resp.Body)
		return resp.StatusCode, data
	}

	status, raw := post(nodeA.URL, "/v1/rooms", map[string]string{"callsign": "ALPHA"})
	if status != http.StatusCreated {
		t.Fatalf("nodeA create room: %d %s", status, string(raw))
	}
	var sA protocol.RoomSessionResponse
	_ = json.Unmarshal(raw, &sA)

	status, raw = post(nodeB.URL, "/v1/rooms/"+sA.RoomCode+"/join", map[string]string{"callsign": "BRAVO"})
	if status != http.StatusOK {
		t.Fatalf("nodeB join room: %d %s", status, string(raw))
	}
	var sB protocol.RoomSessionResponse
	_ = json.Unmarshal(raw, &sB)

	dial := func(base, tok string) *websocket.Conn {
		wsURL := "ws" + strings.TrimPrefix(base, "http") + "/v1/ws?token=" + tok
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		c, _, err := websocket.Dial(ctx, wsURL, nil)
		if err != nil {
			t.Fatalf("dial %s: %v", base, err)
		}
		t.Cleanup(func() { _ = c.CloseNow() })
		return c
	}

	cA := dial(nodeA.URL, sA.WSToken)
	_ = readEnvelope(t, cA, 3*time.Second)
	cB := dial(nodeB.URL, sB.WSToken)
	_ = readEnvelope(t, cB, 3*time.Second)

	// Send signal on nodeB -> must arrive on nodeA via Redis Pub/Sub.
	writeWSJSON(t, cB, map[string]any{
		"type":    "signal",
		"payload": map[string]any{"type": "HAZARD", "message": "gravel"},
	})
	sigEnv := waitForType(t, cA, protocol.MsgTypeSignalBroadcast, 3*time.Second)
	var sig protocol.QuickSignal
	if err := json.Unmarshal(sigEnv.Payload, &sig); err != nil {
		t.Fatalf("decode signal: %v", err)
	}
	if sig.Type != protocol.SignalHazard || sig.Callsign != "BRAVO" {
		t.Fatalf("unexpected cross-node signal: %+v", sig)
	}
}

func TestPingHeartbeatAndHealthzDegraded(t *testing.T) {
	env := newTestEnv(t, 5*time.Second, 50*time.Millisecond)
	nihar := env.createRoom("NIHAR")
	c := env.dialWS(nihar.WSToken, false)
	_ = readEnvelope(t, c, 3*time.Second)

	// Keep reading across several 50ms ping cycles by exchanging app pings.
	for i := 0; i < 4; i++ {
		time.Sleep(65 * time.Millisecond)
		writeWSJSON(t, c, map[string]any{"type": "ping"})
		waitForType(t, c, protocol.MsgTypePong, 2*time.Second)
	}

	// Shut down Redis -> /healthz must return 503 degraded.
	env.mr.Close()
	resp, err := http.Get(env.httpSrv.URL + "/healthz")
	if err != nil {
		t.Fatalf("GET /healthz: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusServiceUnavailable {
		t.Fatalf("expected 503 when Redis down, got %d", resp.StatusCode)
	}
	var h protocol.HealthResponse
	if err := json.NewDecoder(resp.Body).Decode(&h); err != nil {
		t.Fatalf("decode healthz: %v", err)
	}
	if h.Status != "degraded" || h.Redis != "error" {
		t.Fatalf("unexpected degraded healthz: %+v", h)
	}
}
