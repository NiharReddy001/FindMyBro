package geo

import (
	"math"

	"findmybro2/server/internal/protocol"
)

const earthRadiusMeters = 6_371_000.0

// HaversineDistanceMeters computes the great-circle distance between two WGS-84 points in meters.
func HaversineDistanceMeters(lat1, lng1, lat2, lng2 float64) float64 {
	dLat := toRadians(lat2 - lat1)
	dLng := toRadians(lng2 - lng1)
	rLat1 := toRadians(lat1)
	rLat2 := toRadians(lat2)

	sinHalfLat := math.Sin(dLat / 2.0)
	sinHalfLng := math.Sin(dLng / 2.0)
	a := sinHalfLat*sinHalfLat + math.Cos(rLat1)*math.Cos(rLat2)*sinHalfLng*sinHalfLng
	if a < 0 {
		a = 0
	} else if a > 1 {
		a = 1
	}
	c := 2.0 * math.Asin(math.Sqrt(a))
	return earthRadiusMeters * c
}

// NormalizeBearingDegrees maps any finite bearing angle into [0, 360).
func NormalizeBearingDegrees(deg float64) float64 {
	if math.IsNaN(deg) || math.IsInf(deg, 0) {
		return 0
	}
	mod := math.Mod(deg, 360.0)
	if mod < 0 {
		mod += 360.0
	}
	return mod
}

// ConvoySpreadMeters returns the maximum pairwise separation in meters across all riders
// that have valid telemetry fixes. Returns 0 if fewer than 2 valid fixes exist.
func ConvoySpreadMeters(riders []protocol.RiderState) float64 {
	type point struct{ lat, lng float64 }
	pts := make([]point, 0, len(riders))
	for _, r := range riders {
		if r.Telemetry == nil {
			continue
		}
		if !protocol.IsValidCoord(r.Telemetry.Lat, r.Telemetry.Lng) {
			continue
		}
		pts = append(pts, point{lat: r.Telemetry.Lat, lng: r.Telemetry.Lng})
	}
	if len(pts) < 2 {
		return 0
	}

	maxDist := 0.0
	for i := 0; i < len(pts)-1; i++ {
		for j := i + 1; j < len(pts); j++ {
			if d := HaversineDistanceMeters(pts[i].lat, pts[i].lng, pts[j].lat, pts[j].lng); d > maxDist {
				maxDist = d
			}
		}
	}
	return maxDist
}

func toRadians(deg float64) float64 {
	return deg * math.Pi / 180.0
}
