package token

import (
	"errors"
	"strings"
	"testing"
	"time"
)

func TestSignerSignAndVerify(t *testing.T) {
	signer, err := NewSigner([]byte("super-secret-convoy-key-0123456789"), 12*time.Hour)
	if err != nil {
		t.Fatalf("new signer: %v", err)
	}
	now := time.UnixMilli(1_767_052_800_000).UTC()
	tok, iat, exp, err := signer.Sign("K7M2P9", "rider-1", "NIHAR", true, now)
	if err != nil {
		t.Fatalf("sign: %v", err)
	}
	if strings.Count(tok, ".") != 1 {
		t.Fatalf("expected <payload>.<sig> format, got %q", tok)
	}
	if exp-iat != int64((12*time.Hour)/time.Millisecond) {
		t.Fatalf("unexpected ttl: %d", exp-iat)
	}

	claims, err := signer.Verify(tok, now.Add(time.Minute))
	if err != nil {
		t.Fatalf("verify: %v", err)
	}
	if claims.RoomCode != "K7M2P9" || claims.RiderId != "rider-1" || claims.Callsign != "NIHAR" || !claims.IsLeader {
		t.Fatalf("unexpected claims: %+v", claims)
	}

	// Tampered signature must fail.
	parts := strings.Split(tok, ".")
	tampered := parts[0] + ".AAAA" + parts[1][4:]
	if _, err := signer.Verify(tampered, now.Add(time.Minute)); !errors.Is(err, ErrSignature) {
		t.Fatalf("expected ErrSignature, got %v", err)
	}

	// Different secret must fail.
	other, _ := NewSigner([]byte("other-secret-convoy-key-0123456789"), 12*time.Hour)
	if _, err := other.Verify(tok, now.Add(time.Minute)); !errors.Is(err, ErrSignature) {
		t.Fatalf("expected ErrSignature with wrong key, got %v", err)
	}

	// Expired token must fail.
	if _, err := signer.Verify(tok, now.Add(12*time.Hour)); !errors.Is(err, ErrExpired) {
		t.Fatalf("expected ErrExpired, got %v", err)
	}

	// Malformed token must fail.
	if _, err := signer.Verify("not-a-token", now); !errors.Is(err, ErrMalformed) {
		t.Fatalf("expected ErrMalformed, got %v", err)
	}
}
