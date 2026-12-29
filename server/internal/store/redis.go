package store

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
	"strconv"
	"time"

	"github.com/redis/go-redis/v9"

	"findmybro2/server/internal/geo"
	"findmybro2/server/internal/protocol"
)

const (
	activeRoomsKey  = "convoy:rooms:active"
	roomKeyTTL      = 12 * time.Hour
	roomKeyTTLSecs  = int64(roomKeyTTL / time.Second)
	maxCreateTries  = 16
	redisErrMissing = -1
	redisErrFull    = -2
)

var (
	ErrRoomNotFound     = errors.New("room not found")
	ErrRoomFull         = errors.New("room has reached maximum capacity")
	ErrRiderNotInRoom   = errors.New("rider is not a member of this room")
	ErrRoomCodeExhaust  = errors.New("failed to allocate unique room code")
)

func roomMetaKey(code string) string {
	return "convoy:room:{" + code + "}:meta"
}

func roomRidersKey(code string) string {
	return "convoy:room:{" + code + "}:riders"
}

func roomEventsChannel(code string) string {
	return "convoy:room:{" + code + "}:events"
}

// ParseRedisOptions wraps redis.ParseURL to ensure TLS 1.2+ for Upstash rediss:// URLs.
func ParseRedisOptions(redisURL string) (*redis.Options, error) {
	opts, err := redis.ParseURL(redisURL)
	if err != nil {
		return nil, fmt.Errorf("parse REDIS_URL: %w", err)
	}
	if opts.TLSConfig != nil && opts.TLSConfig.MinVersion < tls.VersionTLS12 {
		opts.TLSConfig.MinVersion = tls.VersionTLS12
	}
	return opts, nil
}

// NewClient initializes a go-redis client from REDIS_URL (supports redis:// and rediss://).
func NewClient(redisURL string) (*redis.Client, error) {
	opts, err := ParseRedisOptions(redisURL)
	if err != nil {
		return nil, err
	}
	return redis.NewClient(opts), nil
}

// Store encapsulates Redis persistence and Pub/Sub for convoy rooms.
type Store struct {
	client *redis.Client
	ttl    time.Duration
}

// New creates a Store backed by the supplied go-redis client.
func New(client *redis.Client) *Store {
	return &Store{
		client: client,
		ttl:    roomKeyTTL,
	}
}

// Ping verifies Redis connectivity.
func (s *Store) Ping(ctx context.Context) error {
	return s.client.Ping(ctx).Err()
}

// Close closes the underlying Redis client.
func (s *Store) Close() error {
	return s.client.Close()
}

// Channel returns the Redis Pub/Sub channel name for a room.
func (s *Store) Channel(roomCode string) string {
	return roomEventsChannel(roomCode)
}

// SubscribeRoom opens a Redis Pub/Sub subscription for a room's event channel and waits
// until Redis confirms the subscription is active.
func (s *Store) SubscribeRoom(ctx context.Context, roomCode string) (*redis.PubSub, error) {
	ps := s.client.Subscribe(ctx, roomEventsChannel(roomCode))
	if _, err := ps.Receive(ctx); err != nil {
		_ = ps.Close()
		return nil, fmt.Errorf("subscribe room %s: %w", roomCode, err)
	}
	return ps, nil
}

// PublishEvent encodes and publishes an envelope to the room's Redis Pub/Sub channel.
func (s *Store) PublishEvent(ctx context.Context, roomCode string, env protocol.Envelope) error {
	data, err := protocol.EncodeEnvelope(env)
	if err != nil {
		return fmt.Errorf("encode event %s: %w", env.Type, err)
	}
	if err := s.client.Publish(ctx, roomEventsChannel(roomCode), data).Err(); err != nil {
		return fmt.Errorf("publish event %s for room %s: %w", env.Type, roomCode, err)
	}
	return nil
}

// CreateRoom atomically allocates a unique 6-character room code and persists the leader rider.
func (s *Store) CreateRoom(ctx context.Context, callsign string, nowMs int64) (string, protocol.RiderState, error) {
	riderId, err := protocol.GenerateUUIDv4()
	if err != nil {
		return "", protocol.RiderState{}, err
	}
	rider := protocol.RiderState{
		RiderId:    riderId,
		Callsign:   callsign,
		IsLeader:   true,
		Presence:   protocol.PresenceLive,
		JoinedAtMs: nowMs,
		LastSeenMs: nowMs,
	}
	riderJSON, err := json.Marshal(rider)
	if err != nil {
		return "", protocol.RiderState{}, fmt.Errorf("marshal leader rider: %w", err)
	}

	ttlSecs := int64(s.ttl / time.Second)
	if ttlSecs <= 0 {
		ttlSecs = roomKeyTTLSecs
	}

	for i := 0; i < maxCreateTries; i++ {
		code, err := protocol.GenerateRoomCode()
		if err != nil {
			return "", protocol.RiderState{}, err
		}
		res, err := createRoomScript.Run(ctx, s.client,
			[]string{roomMetaKey(code), roomRidersKey(code)},
			code, riderId, string(riderJSON), nowMs, ttlSecs,
		).Int()
		if err != nil {
			return "", protocol.RiderState{}, fmt.Errorf("create room script: %w", err)
		}
		if res == 1 {
			if err := s.client.SAdd(ctx, activeRoomsKey, code).Err(); err != nil {
				return "", protocol.RiderState{}, fmt.Errorf("register active room: %w", err)
			}
			return code, rider, nil
		}
	}
	return "", protocol.RiderState{}, ErrRoomCodeExhaust
}

// JoinRoom atomically adds a non-leader rider to an existing room if under capacity.
func (s *Store) JoinRoom(ctx context.Context, roomCode, callsign string, nowMs int64) (protocol.RiderState, error) {
	riderId, err := protocol.GenerateUUIDv4()
	if err != nil {
		return protocol.RiderState{}, err
	}
	rider := protocol.RiderState{
		RiderId:    riderId,
		Callsign:   callsign,
		IsLeader:   false,
		Presence:   protocol.PresenceLive,
		JoinedAtMs: nowMs,
		LastSeenMs: nowMs,
	}
	riderJSON, err := json.Marshal(rider)
	if err != nil {
		return protocol.RiderState{}, fmt.Errorf("marshal rider: %w", err)
	}

	ttlSecs := int64(s.ttl / time.Second)
	if ttlSecs <= 0 {
		ttlSecs = roomKeyTTLSecs
	}

	res, err := joinRoomScript.Run(ctx, s.client,
		[]string{roomMetaKey(roomCode), roomRidersKey(roomCode)},
		riderId, string(riderJSON), protocol.MaxConvoyRiders, nowMs, ttlSecs,
	).Int()
	if err != nil {
		return protocol.RiderState{}, fmt.Errorf("join room script: %w", err)
	}
	switch res {
	case redisErrMissing:
		return protocol.RiderState{}, ErrRoomNotFound
	case redisErrFull:
		return protocol.RiderState{}, ErrRoomFull
	}

	_ = s.client.SAdd(ctx, activeRoomsKey, roomCode).Err()
	return rider, nil
}

// VerifyMember checks that both the room and rider currently exist in Redis.
func (s *Store) VerifyMember(ctx context.Context, roomCode, riderId string) error {
	pipe := s.client.Pipeline()
	metaExists := pipe.Exists(ctx, roomMetaKey(roomCode))
	riderExists := pipe.HExists(ctx, roomRidersKey(roomCode), riderId)
	if _, err := pipe.Exec(ctx); err != nil {
		return fmt.Errorf("verify member: %w", err)
	}
	if metaExists.Val() == 0 {
		return ErrRoomNotFound
	}
	if !riderExists.Val() {
		return ErrRiderNotInRoom
	}
	return nil
}

// TouchRiderOnConnect marks an existing member LIVE with updated lastSeenMs and returns
// the updated rider state plus their previous presence status.
func (s *Store) TouchRiderOnConnect(ctx context.Context, roomCode, riderId string, nowMs int64) (protocol.RiderState, protocol.PresenceStatus, error) {
	ttlSecs := int64(s.ttl / time.Second)
	if ttlSecs <= 0 {
		ttlSecs = roomKeyTTLSecs
	}
	res, err := touchRiderScript.Run(ctx, s.client,
		[]string{roomMetaKey(roomCode), roomRidersKey(roomCode)},
		riderId, nowMs, ttlSecs,
	).Result()
	if err != nil {
		return protocol.RiderState{}, "", fmt.Errorf("touch rider script: %w", err)
	}
	arr, ok := res.([]any)
	if !ok || len(arr) < 1 {
		return protocol.RiderState{}, "", fmt.Errorf("unexpected touch rider result: %T", res)
	}
	code, _ := arr[0].(int64)
	switch code {
	case redisErrMissing:
		return protocol.RiderState{}, "", ErrRoomNotFound
	case -3:
		return protocol.RiderState{}, "", ErrRiderNotInRoom
	}
	prevStatus := protocol.PresenceStatus(asString(arr[1]))
	var rider protocol.RiderState
	if err := json.Unmarshal([]byte(asString(arr[2])), &rider); err != nil {
		return protocol.RiderState{}, "", fmt.Errorf("unmarshal touched rider: %w", err)
	}
	return rider, prevStatus, nil
}

// GetRoomSnapshot reads the full room state from Redis.
func (s *Store) GetRoomSnapshot(ctx context.Context, roomCode string) (protocol.RoomSnapshotPayload, error) {
	pipe := s.client.Pipeline()
	metaCmd := pipe.HGetAll(ctx, roomMetaKey(roomCode))
	ridersCmd := pipe.HGetAll(ctx, roomRidersKey(roomCode))
	if _, err := pipe.Exec(ctx); err != nil {
		return protocol.RoomSnapshotPayload{}, fmt.Errorf("read room snapshot: %w", err)
	}

	meta := metaCmd.Val()
	if len(meta) == 0 {
		return protocol.RoomSnapshotPayload{}, ErrRoomNotFound
	}

	rawRiders := ridersCmd.Val()
	riders := make([]protocol.RiderState, 0, len(rawRiders))
	leaderId := meta["leaderId"]
	for _, raw := range rawRiders {
		var r protocol.RiderState
		if err := json.Unmarshal([]byte(raw), &r); err != nil {
			continue
		}
		if leaderId != "" {
			r.IsLeader = r.RiderId == leaderId
		}
		riders = append(riders, r)
	}
	sortRiders(riders)

	var latestSignal *protocol.QuickSignal
	if sigRaw := meta["latestSignal"]; sigRaw != "" {
		var sig protocol.QuickSignal
		if err := json.Unmarshal([]byte(sigRaw), &sig); err == nil {
			latestSignal = &sig
		}
	}

	return protocol.RoomSnapshotPayload{
		RoomCode:     roomCode,
		LeaderId:     leaderId,
		SpreadMeters: geo.ConvoySpreadMeters(riders),
		Riders:       riders,
		LatestSignal: latestSignal,
	}, nil
}

// TelemetrySaveResult captures the atomic update output after persisting telemetry.
type TelemetrySaveResult struct {
	Rider            protocol.RiderState
	PreviousPresence protocol.PresenceStatus
	SpreadMeters     float64
}

// SaveTelemetry atomically saves a rider's latest telemetry, marks them LIVE, and recomputes convoy spread.
func (s *Store) SaveTelemetry(ctx context.Context, roomCode string, tel protocol.RiderTelemetry, nowMs int64) (TelemetrySaveResult, error) {
	telJSON, err := json.Marshal(tel)
	if err != nil {
		return TelemetrySaveResult{}, fmt.Errorf("marshal telemetry: %w", err)
	}
	ttlSecs := int64(s.ttl / time.Second)
	if ttlSecs <= 0 {
		ttlSecs = roomKeyTTLSecs
	}

	res, err := saveTelemetryScript.Run(ctx, s.client,
		[]string{roomMetaKey(roomCode), roomRidersKey(roomCode)},
		tel.RiderId, string(telJSON), nowMs, ttlSecs,
	).Result()
	if err != nil {
		return TelemetrySaveResult{}, fmt.Errorf("save telemetry script: %w", err)
	}
	arr, ok := res.([]any)
	if !ok || len(arr) < 1 {
		return TelemetrySaveResult{}, fmt.Errorf("unexpected save telemetry result: %T", res)
	}
	code, _ := arr[0].(int64)
	switch code {
	case redisErrMissing:
		return TelemetrySaveResult{}, ErrRoomNotFound
	case -3:
		return TelemetrySaveResult{}, ErrRiderNotInRoom
	}

	prevStatus := protocol.PresenceStatus(asString(arr[1]))
	var updated protocol.RiderState
	if err := json.Unmarshal([]byte(asString(arr[2])), &updated); err != nil {
		return TelemetrySaveResult{}, fmt.Errorf("unmarshal updated rider: %w", err)
	}

	rawAll, ok := arr[3].([]any)
	riders := make([]protocol.RiderState, 0, len(rawAll))
	if ok {
		for _, item := range rawAll {
			var r protocol.RiderState
			if err := json.Unmarshal([]byte(asString(item)), &r); err == nil {
				riders = append(riders, r)
			}
		}
	}

	return TelemetrySaveResult{
		Rider:            updated,
		PreviousPresence: prevStatus,
		SpreadMeters:     geo.ConvoySpreadMeters(riders),
	}, nil
}

// SignalSaveResult captures the result of recording a quick signal in Redis.
type SignalSaveResult struct {
	PreviousPresence protocol.PresenceStatus
	LastSeenMs       int64
}

// SaveSignal atomically saves latestSignal on the room meta hash and marks the sender LIVE.
func (s *Store) SaveSignal(ctx context.Context, roomCode string, sig protocol.QuickSignal, nowMs int64) (SignalSaveResult, error) {
	sigJSON, err := json.Marshal(sig)
	if err != nil {
		return SignalSaveResult{}, fmt.Errorf("marshal signal: %w", err)
	}
	ttlSecs := int64(s.ttl / time.Second)
	if ttlSecs <= 0 {
		ttlSecs = roomKeyTTLSecs
	}

	res, err := saveSignalScript.Run(ctx, s.client,
		[]string{roomMetaKey(roomCode), roomRidersKey(roomCode)},
		sig.RiderId, string(sigJSON), nowMs, ttlSecs,
	).Result()
	if err != nil {
		return SignalSaveResult{}, fmt.Errorf("save signal script: %w", err)
	}
	arr, ok := res.([]any)
	if !ok || len(arr) < 1 {
		return SignalSaveResult{}, fmt.Errorf("unexpected save signal result: %T", res)
	}
	code, _ := arr[0].(int64)
	switch code {
	case redisErrMissing:
		return SignalSaveResult{}, ErrRoomNotFound
	case -3:
		return SignalSaveResult{}, ErrRiderNotInRoom
	}

	return SignalSaveResult{
		PreviousPresence: protocol.PresenceStatus(asString(arr[1])),
		LastSeenMs:       nowMs,
	}, nil
}

// LeaveResult describes the outcome of removing a rider from a room.
type LeaveResult struct {
	Removed      bool
	RoomEmpty    bool
	Callsign     string
	NewLeaderId  string
	SpreadMeters float64
}

// LeaveRoom atomically removes a rider, promotes the earliest remaining rider if the leader left,
// and cleans up all room keys when the room becomes empty.
func (s *Store) LeaveRoom(ctx context.Context, roomCode, riderId string, nowMs int64) (LeaveResult, error) {
	ttlSecs := int64(s.ttl / time.Second)
	if ttlSecs <= 0 {
		ttlSecs = roomKeyTTLSecs
	}

	res, err := leaveRoomScript.Run(ctx, s.client,
		[]string{roomMetaKey(roomCode), roomRidersKey(roomCode)},
		riderId, nowMs, ttlSecs,
	).Result()
	if err != nil {
		return LeaveResult{}, fmt.Errorf("leave room script: %w", err)
	}
	arr, ok := res.([]any)
	if !ok || len(arr) < 1 {
		return LeaveResult{}, fmt.Errorf("unexpected leave room result: %T", res)
	}
	code, _ := arr[0].(int64)
	if code == 0 {
		return LeaveResult{Removed: false}, nil
	}
	if code == 2 {
		// Room is empty and keys have been deleted.
		_ = s.client.SRem(ctx, activeRoomsKey, roomCode).Err()
		return LeaveResult{
			Removed:   true,
			RoomEmpty: true,
			Callsign:  asString(arr[1]),
		}, nil
	}

	callsign := asString(arr[1])
	newLeaderId := asString(arr[2])
	rawRemaining, ok := arr[3].([]any)
	riders := make([]protocol.RiderState, 0, len(rawRemaining))
	if ok {
		for _, item := range rawRemaining {
			var r protocol.RiderState
			if err := json.Unmarshal([]byte(asString(item)), &r); err == nil {
				riders = append(riders, r)
			}
		}
	}

	return LeaveResult{
		Removed:      true,
		RoomEmpty:    false,
		Callsign:     callsign,
		NewLeaderId:  newLeaderId,
		SpreadMeters: geo.ConvoySpreadMeters(riders),
	}, nil
}

// ListActiveRooms returns all currently indexed active room codes.
func (s *Store) ListActiveRooms(ctx context.Context) ([]string, error) {
	return s.client.SMembers(ctx, activeRoomsKey).Result()
}

// RemoveActiveRoom deletes a room code from the active rooms index.
func (s *Store) RemoveActiveRoom(ctx context.Context, roomCode string) error {
	return s.client.SRem(ctx, activeRoomsKey, roomCode).Err()
}

// SweepRoom checks all riders in roomCode and atomically transitions any rider whose
// presence bucket changed according to staleAfter and lostAfter.
// Returns (transitions, roomEmpty, err).
func (s *Store) SweepRoom(
	ctx context.Context,
	roomCode string,
	nowMs int64,
	staleAfter time.Duration,
	lostAfter time.Duration,
) ([]protocol.PresenceUpdatePayload, bool, error) {
	rawRiders, err := s.client.HGetAll(ctx, roomRidersKey(roomCode)).Result()
	if err != nil {
		return nil, false, fmt.Errorf("sweep hgetall %s: %w", roomCode, err)
	}
	if len(rawRiders) == 0 {
		return nil, true, nil
	}

	staleMs := staleAfter.Milliseconds()
	lostMs := lostAfter.Milliseconds()
	var transitions []protocol.PresenceUpdatePayload

	for riderId, raw := range rawRiders {
		var r protocol.RiderState
		if err := json.Unmarshal([]byte(raw), &r); err != nil {
			continue
		}
		ageMs := nowMs - r.LastSeenMs
		if ageMs < 0 {
			ageMs = 0
		}
		var target protocol.PresenceStatus
		switch {
		case ageMs < staleMs:
			target = protocol.PresenceLive
		case ageMs <= lostMs:
			target = protocol.PresenceStale
		default:
			target = protocol.PresenceLost
		}
		if target == r.Presence {
			continue
		}

		changed, err := transitionPresenceScript.Run(ctx, s.client,
			[]string{roomRidersKey(roomCode)},
			riderId, strconv.FormatInt(r.LastSeenMs, 10), string(target),
		).Int()
		if err != nil {
			return transitions, false, fmt.Errorf("transition presence %s/%s: %w", roomCode, riderId, err)
		}
		if changed == 1 {
			transitions = append(transitions, protocol.PresenceUpdatePayload{
				RiderId:        r.RiderId,
				Callsign:       r.Callsign,
				Status:         target,
				PreviousStatus: r.Presence,
				LastSeenMs:     r.LastSeenMs,
			})
		}
	}

	sort.Slice(transitions, func(i, j int) bool {
		return transitions[i].RiderId < transitions[j].RiderId
	})
	return transitions, false, nil
}

// GetRider returns a single rider's current state from Redis.
func (s *Store) GetRider(ctx context.Context, roomCode, riderId string) (protocol.RiderState, error) {
	raw, err := s.client.HGet(ctx, roomRidersKey(roomCode), riderId).Result()
	if errors.Is(err, redis.Nil) {
		return protocol.RiderState{}, ErrRiderNotInRoom
	}
	if err != nil {
		return protocol.RiderState{}, fmt.Errorf("get rider: %w", err)
	}
	var r protocol.RiderState
	if err := json.Unmarshal([]byte(raw), &r); err != nil {
		return protocol.RiderState{}, fmt.Errorf("unmarshal rider: %w", err)
	}
	return r, nil
}

func sortRiders(riders []protocol.RiderState) {
	sort.Slice(riders, func(i, j int) bool {
		if riders[i].IsLeader != riders[j].IsLeader {
			return riders[i].IsLeader
		}
		if riders[i].JoinedAtMs != riders[j].JoinedAtMs {
			return riders[i].JoinedAtMs < riders[j].JoinedAtMs
		}
		return riders[i].RiderId < riders[j].RiderId
	})
}

func asString(v any) string {
	switch x := v.(type) {
	case string:
		return x
	case []byte:
		return string(x)
	default:
		return ""
	}
}

// Lua scripts keep all mutations atomic per room hash-tag slot {code}.
var (
	createRoomScript = redis.NewScript(`
local metaKey = KEYS[1]
local ridersKey = KEYS[2]
if redis.call("EXISTS", metaKey) == 1 then
  return 0
end
local roomCode = ARGV[1]
local riderId = ARGV[2]
local riderJSON = ARGV[3]
local nowMs = ARGV[4]
local ttlSecs = tonumber(ARGV[5])

redis.call("HSET", metaKey,
  "roomCode", roomCode,
  "leaderId", riderId,
  "createdAtMs", nowMs,
  "updatedAtMs", nowMs
)
redis.call("HSET", ridersKey, riderId, riderJSON)
redis.call("EXPIRE", metaKey, ttlSecs)
redis.call("EXPIRE", ridersKey, ttlSecs)
return 1
`)

	joinRoomScript = redis.NewScript(`
local metaKey = KEYS[1]
local ridersKey = KEYS[2]
if redis.call("EXISTS", metaKey) == 0 then
  return -1
end
local riderId = ARGV[1]
local riderJSON = ARGV[2]
local maxRiders = tonumber(ARGV[3])
local nowMs = ARGV[4]
local ttlSecs = tonumber(ARGV[5])

if redis.call("HLEN", ridersKey) >= maxRiders then
  return -2
end
redis.call("HSET", ridersKey, riderId, riderJSON)
redis.call("HSET", metaKey, "updatedAtMs", nowMs)
redis.call("EXPIRE", metaKey, ttlSecs)
redis.call("EXPIRE", ridersKey, ttlSecs)
return 1
`)

	touchRiderScript = redis.NewScript(`
local metaKey = KEYS[1]
local ridersKey = KEYS[2]
if redis.call("EXISTS", metaKey) == 0 then
  return { -1 }
end
local riderId = ARGV[1]
local nowMsStr = ARGV[2]
local nowMs = tonumber(nowMsStr)
local ttlSecs = tonumber(ARGV[3])

local raw = redis.call("HGET", ridersKey, riderId)
if not raw then
  return { -3 }
end
local rider = cjson.decode(raw)
local prev = rider["presence"] or "LIVE"
local leaderId = redis.call("HGET", metaKey, "leaderId")
rider["presence"] = "LIVE"
rider["lastSeenMs"] = nowMs
if leaderId and leaderId ~= "" then
  rider["isLeader"] = (rider["riderId"] == leaderId)
end
local encoded = cjson.encode(rider)
redis.call("HSET", ridersKey, riderId, encoded)
redis.call("HSET", metaKey, "updatedAtMs", nowMsStr)
redis.call("EXPIRE", metaKey, ttlSecs)
redis.call("EXPIRE", ridersKey, ttlSecs)
return { 1, prev, encoded }
`)

	saveTelemetryScript = redis.NewScript(`
local metaKey = KEYS[1]
local ridersKey = KEYS[2]
if redis.call("EXISTS", metaKey) == 0 then
  return { -1 }
end
local riderId = ARGV[1]
local telJSON = ARGV[2]
local nowMsStr = ARGV[3]
local nowMs = tonumber(nowMsStr)
local ttlSecs = tonumber(ARGV[4])

local raw = redis.call("HGET", ridersKey, riderId)
if not raw then
  return { -3 }
end
local rider = cjson.decode(raw)
local prev = rider["presence"] or "LIVE"
local tel = cjson.decode(telJSON)
local leaderId = redis.call("HGET", metaKey, "leaderId")
rider["telemetry"] = tel
rider["lastSeenMs"] = nowMs
rider["presence"] = "LIVE"
if leaderId and leaderId ~= "" then
  rider["isLeader"] = (rider["riderId"] == leaderId)
end
local encoded = cjson.encode(rider)
redis.call("HSET", ridersKey, riderId, encoded)
redis.call("HSET", metaKey, "updatedAtMs", nowMsStr)
redis.call("EXPIRE", metaKey, ttlSecs)
redis.call("EXPIRE", ridersKey, ttlSecs)
local allRiders = redis.call("HVALS", ridersKey)
return { 1, prev, encoded, allRiders }
`)

	saveSignalScript = redis.NewScript(`
local metaKey = KEYS[1]
local ridersKey = KEYS[2]
if redis.call("EXISTS", metaKey) == 0 then
  return { -1 }
end
local riderId = ARGV[1]
local sigJSON = ARGV[2]
local nowMsStr = ARGV[3]
local nowMs = tonumber(nowMsStr)
local ttlSecs = tonumber(ARGV[4])

local raw = redis.call("HGET", ridersKey, riderId)
if not raw then
  return { -3 }
end
local rider = cjson.decode(raw)
local prev = rider["presence"] or "LIVE"
rider["lastSeenMs"] = nowMs
rider["presence"] = "LIVE"
redis.call("HSET", ridersKey, riderId, cjson.encode(rider))
redis.call("HSET", metaKey, "latestSignal", sigJSON, "updatedAtMs", nowMsStr)
redis.call("EXPIRE", metaKey, ttlSecs)
redis.call("EXPIRE", ridersKey, ttlSecs)
return { 1, prev }
`)

	leaveRoomScript = redis.NewScript(`
local metaKey = KEYS[1]
local ridersKey = KEYS[2]
local riderId = ARGV[1]
local nowMs = ARGV[2]
local ttlSecs = tonumber(ARGV[3])

local raw = redis.call("HGET", ridersKey, riderId)
if not raw then
  return { 0 }
end
local leaving = cjson.decode(raw)
local callsign = leaving["callsign"] or ""
redis.call("HDEL", ridersKey, riderId)

local remainingCount = redis.call("HLEN", ridersKey)
if remainingCount == 0 then
  redis.call("DEL", metaKey)
  redis.call("DEL", ridersKey)
  return { 2, callsign }
end

local currentLeader = redis.call("HGET", metaKey, "leaderId")
local newLeaderId = ""
if currentLeader == riderId then
  local allEntries = redis.call("HGETALL", ridersKey)
  local bestRider = nil
  local bestKey = nil
  for i = 1, #allEntries, 2 do
    local candId = allEntries[i]
    local cand = cjson.decode(allEntries[i + 1])
    local candJoined = tonumber(cand["joinedAtMs"]) or 0
    if not bestRider then
      bestRider = cand
      bestKey = candId
    else
      local bestJoined = tonumber(bestRider["joinedAtMs"]) or 0
      if candJoined < bestJoined or (candJoined == bestJoined and candId < bestKey) then
        bestRider = cand
        bestKey = candId
      end
    end
  end
  if bestRider then
    bestRider["isLeader"] = true
    newLeaderId = bestKey
    redis.call("HSET", ridersKey, bestKey, cjson.encode(bestRider))
    redis.call("HSET", metaKey, "leaderId", bestKey)
  end
end

redis.call("HSET", metaKey, "updatedAtMs", nowMs)
redis.call("EXPIRE", metaKey, ttlSecs)
redis.call("EXPIRE", ridersKey, ttlSecs)
local allRiders = redis.call("HVALS", ridersKey)
return { 1, callsign, newLeaderId, allRiders }
`)

	transitionPresenceScript = redis.NewScript(`
local ridersKey = KEYS[1]
local riderId = ARGV[1]
local expectedLastSeen = tonumber(ARGV[2])
local targetStatus = ARGV[3]

local raw = redis.call("HGET", ridersKey, riderId)
if not raw then
  return 0
end
local rider = cjson.decode(raw)
local currentLastSeen = tonumber(rider["lastSeenMs"]) or 0
if currentLastSeen ~= expectedLastSeen then
  return 0
end
if rider["presence"] == targetStatus then
  return 0
end
rider["presence"] = targetStatus
redis.call("HSET", ridersKey, riderId, cjson.encode(rider))
return 1
`)
)
