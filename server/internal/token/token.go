package token

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

var (
	ErrMalformed = errors.New("ws token is malformed")
	ErrSignature = errors.New("ws token signature is invalid")
	ErrExpired   = errors.New("ws token has expired")
	ErrEmptyKey  = errors.New("signing secret must not be empty")
)

// Claims represents the authenticated payload signed inside wsToken.
type Claims struct {
	RoomCode string `json:"roomCode"`
	RiderId  string `json:"riderId"`
	Callsign string `json:"callsign"`
	IsLeader bool   `json:"isLeader"`
	IssuedAt int64  `json:"iatMs"`
	ExpMs    int64  `json:"expMs"`
}

// Signer signs and verifies HMAC-SHA256 wsTokens formatted as <base64url(payload)>.<base64url(hmacSha256)>.
type Signer struct {
	secret []byte
	ttl    time.Duration
}

// NewSigner constructs a token Signer with the given HMAC secret and token TTL.
func NewSigner(secret []byte, ttl time.Duration) (*Signer, error) {
	if len(secret) == 0 {
		return nil, ErrEmptyKey
	}
	if ttl <= 0 {
		return nil, errors.New("token ttl must be positive")
	}
	keyCopy := make([]byte, len(secret))
	copy(keyCopy, secret)
	return &Signer{secret: keyCopy, ttl: ttl}, nil
}

// Sign creates a signed wsToken and returns the token plus issuedAt/expiresAt epoch milliseconds.
func (s *Signer) Sign(roomCode, riderId, callsign string, isLeader bool, now time.Time) (string, int64, int64, error) {
	iatMs := now.UTC().UnixMilli()
	expMs := now.UTC().Add(s.ttl).UnixMilli()
	claims := Claims{
		RoomCode: roomCode,
		RiderId:  riderId,
		Callsign: callsign,
		IsLeader: isLeader,
		IssuedAt: iatMs,
		ExpMs:    expMs,
	}
	payloadBytes, err := json.Marshal(claims)
	if err != nil {
		return "", 0, 0, fmt.Errorf("marshal token claims: %w", err)
	}
	encodedPayload := base64.RawURLEncoding.EncodeToString(payloadBytes)
	sig := s.computeMAC(encodedPayload)
	encodedSig := base64.RawURLEncoding.EncodeToString(sig)
	return encodedPayload + "." + encodedSig, iatMs, expMs, nil
}

// Verify validates the token structure, HMAC-SHA256 signature (constant-time), and expiry.
func (s *Signer) Verify(raw string, now time.Time) (Claims, error) {
	encodedPayload, encodedSig, ok := strings.Cut(strings.TrimSpace(raw), ".")
	if !ok || encodedPayload == "" || encodedSig == "" || strings.Contains(encodedSig, ".") {
		return Claims{}, ErrMalformed
	}

	gotSig, err := base64.RawURLEncoding.DecodeString(encodedSig)
	if err != nil {
		return Claims{}, ErrMalformed
	}
	expectedSig := s.computeMAC(encodedPayload)
	if !hmac.Equal(gotSig, expectedSig) {
		return Claims{}, ErrSignature
	}

	payloadBytes, err := base64.RawURLEncoding.DecodeString(encodedPayload)
	if err != nil {
		return Claims{}, ErrMalformed
	}

	var claims Claims
	if err := json.Unmarshal(payloadBytes, &claims); err != nil {
		return Claims{}, ErrMalformed
	}
	if claims.RoomCode == "" || claims.RiderId == "" || claims.Callsign == "" || claims.ExpMs <= 0 {
		return Claims{}, ErrMalformed
	}
	if now.UTC().UnixMilli() >= claims.ExpMs {
		return Claims{}, ErrExpired
	}
	return claims, nil
}

func (s *Signer) computeMAC(encodedPayload string) []byte {
	mac := hmac.New(sha256.New, s.secret)
	mac.Write([]byte(encodedPayload))
	return mac.Sum(nil)
}
