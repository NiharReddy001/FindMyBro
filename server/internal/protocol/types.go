package protocol

import (
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"math/big"
	"regexp"
	"strings"
	"time"
)

// Constants mirrored from docs/PROTOCOL.md, docs/DESIGN.md, and core/model/ConvoyConstants.kt.
const (
	RoomCodeLength    = 6
	RoomCodeAlphabet  = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
	CallsignMinLength = 2
	CallsignMaxLength = 16
	MaxConvoyRiders   = 25
	MaxSignalMsgLen   = 120
	MaxWSMessageBytes = 64 * 1024

	PresenceStaleThresholdMs int64 = 15_000
	PresenceLostThresholdMs  int64 = 60_000
	TokenTTLMs               int64 = 12 * 60 * 60 * 1000
)

var callsignRegexp = regexp.MustCompile(`^[A-Z0-9_-]{2,16}$`)

// PresenceStatus mirrors core/model/ConvoyModels.kt PresenceStatus.
type PresenceStatus string

const (
	PresenceLive  PresenceStatus = "LIVE"
	PresenceStale PresenceStatus = "STALE"
	PresenceLost  PresenceStatus = "LOST"
)

// PresenceFromAgeMs returns the presence bucket for a rider whose last seen age is ageMs.
func PresenceFromAgeMs(ageMs int64) PresenceStatus {
	if ageMs < 0 {
		ageMs = 0
	}
	switch {
	case ageMs < PresenceStaleThresholdMs:
		return PresenceLive
	case ageMs <= PresenceLostThresholdMs:
		return PresenceStale
	default:
		return PresenceLost
	}
}

// SignalType mirrors core/model/ConvoyModels.kt SignalType.
type SignalType string

const (
	SignalFuel   SignalType = "FUEL"
	SignalStop   SignalType = "STOP"
	SignalHazard SignalType = "HAZARD"
	SignalWait   SignalType = "WAIT"
)

// IsValid reports whether s is a supported quick signal.
func (s SignalType) IsValid() bool {
	switch s {
	case SignalFuel, SignalStop, SignalHazard, SignalWait:
		return true
	default:
		return false
	}
}

// Client -> Server message types.
const (
	MsgTypeTelemetry = "telemetry"
	MsgTypeSignal    = "signal"
	MsgTypeLeave     = "leave"
	MsgTypePing      = "ping"
)

// Server -> Client message types.
const (
	MsgTypeRoomSnapshot    = "room_snapshot"
	MsgTypeTelemetryUpdate = "telemetry_update"
	MsgTypeSignalBroadcast = "signal_broadcast"
	MsgTypeRiderJoined     = "rider_joined"
	MsgTypeRiderLeft       = "rider_left"
	MsgTypePresenceUpdate  = "presence_update"
	MsgTypePong            = "pong"
	MsgTypeError           = "error"
)

// REST payloads.
type HealthResponse struct {
	Status       string `json:"status"`
	Redis        string `json:"redis"`
	ServerTimeMs int64  `json:"serverTimeMs"`
}

type RoomActionRequest struct {
	Callsign string `json:"callsign"`
}

type RoomSessionResponse struct {
	RoomCode    string `json:"roomCode"`
	RiderId     string `json:"riderId"`
	Callsign    string `json:"callsign"`
	IsLeader    bool   `json:"isLeader"`
	WSToken     string `json:"wsToken"`
	CreatedAtMs int64  `json:"createdAtMs"`
	ExpiresAtMs int64  `json:"expiresAtMs"`
}

type APIErrorResponse struct {
	Error   string `json:"error"`
	Message string `json:"message"`
}

// WebSocket envelope & domain models (camelCase, matching core/model/ConvoyModels.kt).
type InboundMessage struct {
	Type    string          `json:"type"`
	Payload json.RawMessage `json:"payload,omitempty"`
}

type Envelope struct {
	Type         string `json:"type"`
	RoomCode     string `json:"roomCode,omitempty"`
	ServerTimeMs int64  `json:"serverTimeMs"`
	Payload      any    `json:"payload,omitempty"`
}

// RiderTelemetry matches core/model/ConvoyModels.kt RiderTelemetry.
type RiderTelemetry struct {
	RiderId        string  `json:"riderId"`
	Callsign       string  `json:"callsign"`
	Lat            float64 `json:"lat"`
	Lng            float64 `json:"lng"`
	SpeedMps       float64 `json:"speedMps"`
	BearingDeg     float64 `json:"bearingDeg"`
	AccuracyMeters float32 `json:"accuracyMeters"`
	BatteryPercent *int    `json:"batteryPercent,omitempty"`
	IsEcoThermal   bool    `json:"isEcoThermal"`
	TimestampMs    int64   `json:"timestampMs"`
}

// TelemetryInput is the client-supplied telemetry payload; riderId/callsign are ignored and set from wsToken.
type TelemetryInput struct {
	Lat            *float64 `json:"lat"`
	Lng            *float64 `json:"lng"`
	SpeedMps       float64  `json:"speedMps"`
	BearingDeg     float64  `json:"bearingDeg"`
	AccuracyMeters float32  `json:"accuracyMeters"`
	BatteryPercent *int     `json:"batteryPercent,omitempty"`
	IsEcoThermal   bool     `json:"isEcoThermal"`
	TimestampMs    int64    `json:"timestampMs"`
}

// QuickSignal matches core/model/ConvoyModels.kt QuickSignal.
type QuickSignal struct {
	Id          string     `json:"id"`
	RiderId     string     `json:"riderId"`
	Callsign    string     `json:"callsign"`
	Type        SignalType `json:"type"`
	Lat         *float64   `json:"lat,omitempty"`
	Lng         *float64   `json:"lng,omitempty"`
	TimestampMs int64      `json:"timestampMs"`
	Message     string     `json:"message,omitempty"`
}

// SignalInput is the client-supplied quick-signal payload.
type SignalInput struct {
	Type    SignalType `json:"type"`
	Lat     *float64   `json:"lat,omitempty"`
	Lng     *float64   `json:"lng,omitempty"`
	Message string     `json:"message,omitempty"`
}

// RiderState is the persisted and wire representation of a rider inside a room.
type RiderState struct {
	RiderId    string          `json:"riderId"`
	Callsign   string          `json:"callsign"`
	IsLeader   bool            `json:"isLeader"`
	Presence   PresenceStatus  `json:"presence"`
	JoinedAtMs int64           `json:"joinedAtMs"`
	LastSeenMs int64           `json:"lastSeenMs"`
	Telemetry  *RiderTelemetry `json:"telemetry,omitempty"`
}

type RoomSnapshotPayload struct {
	RoomCode     string       `json:"roomCode"`
	LeaderId     string       `json:"leaderId"`
	SpreadMeters float64      `json:"spreadMeters"`
	Riders       []RiderState `json:"riders"`
	LatestSignal *QuickSignal `json:"latestSignal,omitempty"`
}

type TelemetryUpdatePayload struct {
	Telemetry    RiderTelemetry `json:"telemetry"`
	Presence     PresenceStatus `json:"presence"`
	IsLeader     bool           `json:"isLeader"`
	LastSeenMs   int64          `json:"lastSeenMs"`
	SpreadMeters float64        `json:"spreadMeters"`
}

type RiderJoinedPayload struct {
	Rider RiderState `json:"rider"`
}

type RiderLeftPayload struct {
	RiderId      string  `json:"riderId"`
	Callsign     string  `json:"callsign"`
	Reason       string  `json:"reason"`
	NewLeaderId  string  `json:"newLeaderId,omitempty"`
	SpreadMeters float64 `json:"spreadMeters"`
}

type PresenceUpdatePayload struct {
	RiderId        string         `json:"riderId"`
	Callsign       string         `json:"callsign"`
	Status         PresenceStatus `json:"status"`
	PreviousStatus PresenceStatus `json:"previousStatus"`
	LastSeenMs     int64          `json:"lastSeenMs"`
}

type ErrorPayload struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

// NormalizeCallsign trims whitespace and uppercases a callsign.
func NormalizeCallsign(raw string) string {
	return strings.ToUpper(strings.TrimSpace(raw))
}

// ValidateCallsign normalizes and validates a callsign against docs/PROTOCOL.md rules.
func ValidateCallsign(raw string) (string, error) {
	c := NormalizeCallsign(raw)
	if !callsignRegexp.MatchString(c) {
		return "", fmt.Errorf("callsign must be %d-%d characters using A-Z, 0-9, '-', or '_'", CallsignMinLength, CallsignMaxLength)
	}
	return c, nil
}

// NormalizeRoomCode trims whitespace and uppercases a room code.
func NormalizeRoomCode(raw string) string {
	return strings.ToUpper(strings.TrimSpace(raw))
}

// IsValidRoomCode checks length and allowed alphabet (no O/0/I/1).
func IsValidRoomCode(raw string) bool {
	code := NormalizeRoomCode(raw)
	if len(code) != RoomCodeLength {
		return false
	}
	for i := 0; i < len(code); i++ {
		if !strings.ContainsRune(RoomCodeAlphabet, rune(code[i])) {
			return false
		}
	}
	return true
}

// GenerateRoomCode returns a cryptographically random 6-char room code.
func GenerateRoomCode() (string, error) {
	var b strings.Builder
	b.Grow(RoomCodeLength)
	maxIdx := big.NewInt(int64(len(RoomCodeAlphabet)))
	for i := 0; i < RoomCodeLength; i++ {
		n, err := rand.Int(rand.Reader, maxIdx)
		if err != nil {
			return "", fmt.Errorf("generate room code: %w", err)
		}
		b.WriteByte(RoomCodeAlphabet[n.Int64()])
	}
	return b.String(), nil
}

// GenerateUUIDv4 returns a cryptographically random RFC 4122 version 4 UUID string.
func GenerateUUIDv4() (string, error) {
	var u [16]byte
	if _, err := rand.Read(u[:]); err != nil {
		return "", fmt.Errorf("generate uuid: %w", err)
	}
	u[6] = (u[6] & 0x0f) | 0x40 // version 4
	u[8] = (u[8] & 0x3f) | 0x80 // RFC 4122 variant
	return fmt.Sprintf("%x-%x-%x-%x-%x", u[0:4], u[4:6], u[6:8], u[8:10], u[10:16]), nil
}

// IsValidCoord checks whether lat/lng are finite WGS-84 coordinates.
func IsValidCoord(lat, lng float64) bool {
	return !math.IsNaN(lat) && !math.IsInf(lat, 0) &&
		!math.IsNaN(lng) && !math.IsInf(lng, 0) &&
		lat >= -90.0 && lat <= 90.0 &&
		lng >= -180.0 && lng <= 180.0
}

// ValidateTelemetry validates client telemetry input and builds an authoritative RiderTelemetry sample.
func ValidateTelemetry(in TelemetryInput, riderId, callsign string, nowMs int64) (RiderTelemetry, error) {
	if in.Lat == nil || in.Lng == nil {
		return RiderTelemetry{}, errors.New("lat and lng are required")
	}
	if !IsValidCoord(*in.Lat, *in.Lng) {
		return RiderTelemetry{}, errors.New("lat must be in [-90, 90] and lng in [-180, 180]")
	}
	if math.IsNaN(in.SpeedMps) || math.IsInf(in.SpeedMps, 0) || in.SpeedMps < 0 {
		return RiderTelemetry{}, errors.New("speedMps must be a finite non-negative number")
	}
	if math.IsNaN(in.BearingDeg) || math.IsInf(in.BearingDeg, 0) {
		return RiderTelemetry{}, errors.New("bearingDeg must be finite")
	}
	acc := float64(in.AccuracyMeters)
	if math.IsNaN(acc) || math.IsInf(acc, 0) || in.AccuracyMeters < 0 {
		return RiderTelemetry{}, errors.New("accuracyMeters must be a finite non-negative number")
	}
	var batt *int
	if in.BatteryPercent != nil {
		if *in.BatteryPercent < 0 || *in.BatteryPercent > 100 {
			return RiderTelemetry{}, errors.New("batteryPercent must be between 0 and 100")
		}
		v := *in.BatteryPercent
		batt = &v
	}

	bearing := math.Mod(in.BearingDeg, 360.0)
	if bearing < 0 {
		bearing += 360.0
	}

	ts := in.TimestampMs
	if ts <= 0 || ts > nowMs+60_000 {
		ts = nowMs
	}

	return RiderTelemetry{
		RiderId:        riderId,
		Callsign:       callsign,
		Lat:            *in.Lat,
		Lng:            *in.Lng,
		SpeedMps:       in.SpeedMps,
		BearingDeg:     bearing,
		AccuracyMeters: in.AccuracyMeters,
		BatteryPercent: batt,
		IsEcoThermal:   in.IsEcoThermal,
		TimestampMs:    ts,
	}, nil
}

// ValidateSignal validates a quick signal input and builds an authoritative QuickSignal event.
func ValidateSignal(in SignalInput, riderId, callsign string, fallback *RiderTelemetry, nowMs int64) (QuickSignal, error) {
	sigType := SignalType(strings.ToUpper(strings.TrimSpace(string(in.Type))))
	if !sigType.IsValid() {
		return QuickSignal{}, fmt.Errorf("signal type must be one of FUEL, STOP, HAZARD, WAIT")
	}

	var latPtr, lngPtr *float64
	if in.Lat != nil || in.Lng != nil {
		if in.Lat == nil || in.Lng == nil {
			return QuickSignal{}, errors.New("lat and lng must both be provided when specifying signal location")
		}
		if !IsValidCoord(*in.Lat, *in.Lng) {
			return QuickSignal{}, errors.New("signal lat/lng out of valid WGS-84 range")
		}
		lat, lng := *in.Lat, *in.Lng
		latPtr, lngPtr = &lat, &lng
	} else if fallback != nil && IsValidCoord(fallback.Lat, fallback.Lng) {
		lat, lng := fallback.Lat, fallback.Lng
		latPtr, lngPtr = &lat, &lng
	}

	msg := strings.TrimSpace(in.Message)
	if runes := []rune(msg); len(runes) > MaxSignalMsgLen {
		msg = string(runes[:MaxSignalMsgLen])
	}

	id, err := GenerateUUIDv4()
	if err != nil {
		return QuickSignal{}, err
	}

	return QuickSignal{
		Id:          id,
		RiderId:     riderId,
		Callsign:    callsign,
		Type:        sigType,
		Lat:         latPtr,
		Lng:         lngPtr,
		TimestampMs: nowMs,
		Message:     msg,
	}, nil
}

// EncodeEnvelope marshals a server envelope to JSON bytes.
func EncodeEnvelope(env Envelope) ([]byte, error) {
	if env.ServerTimeMs == 0 {
		env.ServerTimeMs = time.Now().UTC().UnixMilli()
	}
	return json.Marshal(env)
}
