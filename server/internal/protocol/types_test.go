package protocol

import (
	"strings"
	"testing"
)

func TestCallsignAndRoomCodeValidation(t *testing.T) {
	got, err := ValidateCallsign("  nihar_1-a ")
	if err != nil || got != "NIHAR_1-A" {
		t.Fatalf("expected NIHAR_1-A, got %q (err=%v)", got, err)
	}
	for _, bad := range []string{"", "A", "TOO_LONG_CALLSIGN_99", "BAD SPACE", "NO@SYM"} {
		if _, err := ValidateCallsign(bad); err == nil {
			t.Fatalf("expected error for callsign %q", bad)
		}
	}

	for i := 0; i < 50; i++ {
		code, err := GenerateRoomCode()
		if err != nil {
			t.Fatalf("generate room code: %v", err)
		}
		if !IsValidRoomCode(code) {
			t.Fatalf("generated invalid room code %q", code)
		}
		if strings.ContainsAny(code, "O0I1") {
			t.Fatalf("room code %q contains ambiguous character", code)
		}
	}
	if IsValidRoomCode("AB0123") || IsValidRoomCode("SHORT") {
		t.Fatal("expected invalid room codes to be rejected")
	}
}

func TestPresenceFromAgeMs(t *testing.T) {
	cases := []struct {
		ageMs int64
		want  PresenceStatus
	}{
		{-100, PresenceLive},
		{0, PresenceLive},
		{14_999, PresenceLive},
		{15_000, PresenceStale},
		{60_000, PresenceStale},
		{60_001, PresenceLost},
	}
	for _, tc := range cases {
		if got := PresenceFromAgeMs(tc.ageMs); got != tc.want {
			t.Fatalf("age %d: want %s, got %s", tc.ageMs, tc.want, got)
		}
	}
}

func TestValidateTelemetryAndSignal(t *testing.T) {
	lat, lng := 17.4401, 78.3489
	batt := 84
	tel, err := ValidateTelemetry(TelemetryInput{
		Lat:            &lat,
		Lng:            &lng,
		SpeedMps:       14.2,
		BearingDeg:     -45,
		AccuracyMeters: 4.5,
		BatteryPercent: &batt,
		TimestampMs:    999_999_999_999_999, // wildly in the future -> replaced by nowMs
	}, "real-id", "NIHAR", 1_767_052_800_000)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if tel.RiderId != "real-id" || tel.Callsign != "NIHAR" || tel.BearingDeg != 315 || tel.TimestampMs != 1_767_052_800_000 {
		t.Fatalf("unexpected normalized telemetry: %+v", tel)
	}

	badLat := 95.0
	if _, err := ValidateTelemetry(TelemetryInput{Lat: &badLat, Lng: &lng}, "id", "NIHAR", 1000); err == nil {
		t.Fatal("expected error for out-of-range latitude")
	}

	sig, err := ValidateSignal(SignalInput{Type: "fuel", Message: "  pump ahead  "}, "real-id", "NIHAR", &tel, 1_767_052_800_500)
	if err != nil {
		t.Fatalf("unexpected signal error: %v", err)
	}
	if sig.Type != SignalFuel || sig.Lat == nil || *sig.Lat != lat || sig.Message != "pump ahead" || sig.Id == "" {
		t.Fatalf("unexpected signal: %+v", sig)
	}
	if _, err := ValidateSignal(SignalInput{Type: "INVALID"}, "id", "NIHAR", nil, 1000); err == nil {
		t.Fatal("expected error for invalid signal type")
	}
}
