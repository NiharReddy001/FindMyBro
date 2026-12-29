package geo

import (
	"math"
	"testing"

	"findmybro2/server/internal/protocol"
)

func TestHaversineAndSpread(t *testing.T) {
	// ~1 deg latitude is ~111.19 km.
	d := HaversineDistanceMeters(17.0, 78.0, 18.0, 78.0)
	if math.Abs(d-111_195) > 200 {
		t.Fatalf("unexpected distance: %f", d)
	}

	if got := NormalizeBearingDegrees(-30); got != 330 {
		t.Fatalf("expected 330, got %f", got)
	}
	if got := NormalizeBearingDegrees(725); got != 5 {
		t.Fatalf("expected 5, got %f", got)
	}

	riders := []protocol.RiderState{
		{RiderId: "r1", Telemetry: &protocol.RiderTelemetry{Lat: 17.3850, Lng: 78.4867}},
		{RiderId: "r2", Telemetry: nil},
		{RiderId: "r3", Telemetry: &protocol.RiderTelemetry{Lat: 17.3950, Lng: 78.4867}},
		{RiderId: "r4", Telemetry: &protocol.RiderTelemetry{Lat: 17.3900, Lng: 78.4867}},
	}
	spread := ConvoySpreadMeters(riders)
	want := HaversineDistanceMeters(17.3850, 78.4867, 17.3950, 78.4867)
	if math.Abs(spread-want) > 0.001 {
		t.Fatalf("expected spread %f, got %f", want, spread)
	}
}
