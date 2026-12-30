package main

import (
	"bytes"
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"math"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
)

type joinResp struct {
	RoomCode string `json:"roomCode"`
	RiderID  string `json:"riderId"`
	Callsign string `json:"callsign"`
	WSToken  string `json:"wsToken"`
}

type serverEnvelope struct {
	Type    string          `json:"type"`
	Payload json.RawMessage `json:"payload"`
}

type serverErrorPayload struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

func main() {
	baseURL := flag.String("url", "http://127.0.0.1:8080", "server base URL")
	code := flag.String("code", "", "6-char room code from your phone")
	callsign := flag.String("callsign", "GHOST1", "bot callsign")
	lat := flag.Float64("lat", 17.4239, "starting latitude (defaults to Necklace Road)")
	lng := flag.Float64("lng", 78.4738, "starting longitude")
	flag.Parse()

	if *code == "" {
		log.Fatal("pass -code <ROOM_CODE> from your phone")
	}

	// 1. Join the room via REST
	body, _ := json.Marshal(map[string]string{"callsign": *callsign})
	resp, err := http.Post(fmt.Sprintf("%s/v1/rooms/%s/join", strings.TrimRight(*baseURL, "/"), strings.ToUpper(*code)), "application/json", bytes.NewReader(body))
	if err != nil {
		log.Fatalf("join failed: %v", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		log.Fatalf("join returned HTTP %d (check room code)", resp.StatusCode)
	}

	var session joinResp
	if err := json.NewDecoder(resp.Body).Decode(&session); err != nil {
		log.Fatalf("decode join response: %v", err)
	}
	riderCallsign := session.Callsign
	if riderCallsign == "" {
		riderCallsign = strings.ToUpper(strings.TrimSpace(*callsign))
	}
	log.Printf("Joined %s as %s (%s)", session.RoomCode, riderCallsign, session.RiderID)

	// 2. Upgrade to WebSocket
	u, err := url.Parse(*baseURL)
	if err != nil {
		log.Fatal(err)
	}
	if u.Scheme == "https" {
		u.Scheme = "wss"
	} else {
		u.Scheme = "ws"
	}
	u.Path = "/v1/ws"
	q := u.Query()
	q.Set("code", session.RoomCode)
	q.Set("token", session.WSToken)
	u.RawQuery = q.Encode()

	ctx := context.Background()
	conn, _, err := websocket.Dial(ctx, u.String(), nil)
	if err != nil {
		log.Fatalf("ws dial failed: %v", err)
	}
	defer conn.Close(websocket.StatusNormalClosure, "bye")

	// Keep reader active so server 15s pings get automatic pongs, and surface server errors.
	go func() {
		for {
			msgType, data, err := conn.Read(ctx)
			if err != nil {
				status := websocket.CloseStatus(err)
				if status != websocket.StatusNormalClosure && ctx.Err() == nil {
					log.Printf("ws read error (close status %d): %v", status, err)
				}
				return
			}
			if msgType != websocket.MessageText {
				log.Printf("ws received non-text frame (type=%d, bytes=%d)", msgType, len(data))
				continue
			}
			var env serverEnvelope
			if err := json.Unmarshal(data, &env); err != nil {
				log.Printf("ws received invalid JSON frame: %v (raw=%s)", err, string(data))
				continue
			}
			if env.Type == "error" {
				var errPayload serverErrorPayload
				if err := json.Unmarshal(env.Payload, &errPayload); err != nil {
					log.Printf("server error frame (unparsed payload): %s", string(data))
					continue
				}
				log.Printf("server error [%s]: %s", errPayload.Code, errPayload.Message)
			}
		}
	}()

	// 3. Drive a ~450m loop at 1.5s cadence and fire a FUEL signal on tick 5
	ticker := time.NewTicker(1500 * time.Millisecond)
	defer ticker.Stop()

	angle := 0.0
	tick := 0
	for range ticker.C {
		tick++
		angle += 0.15
		curLat := *lat + 0.002*math.Cos(angle)
		curLng := *lng + 0.002*math.Sin(angle)
		bearing := math.Mod(math.Atan2(math.Cos(angle), -math.Sin(angle))*180/math.Pi+360, 360)
		nowMs := time.Now().UTC().UnixMilli()

		frame := map[string]any{
			"type":        "telemetry",
			"timestampMs": nowMs,
			"payload": map[string]any{
				"riderId":        session.RiderID,
				"callsign":       riderCallsign,
				"lat":            curLat,
				"lng":            curLng,
				"speedMps":       48.5 / 3.6,
				"bearingDeg":     bearing,
				"accuracyMeters": 5.0,
				"batteryPercent": 91,
				"isEcoThermal":   false,
				"timestampMs":    nowMs,
			},
		}
		if err := wsjson.Write(ctx, conn, frame); err != nil {
			log.Fatalf("write telemetry failed: %v", err)
		}
		log.Printf("tick %d: %.5f, %.5f (%.0f deg)", tick, curLat, curLng, bearing)

		if tick == 5 {
			sigNowMs := time.Now().UTC().UnixMilli()
			sig := map[string]any{
				"type":        "signal",
				"timestampMs": sigNowMs,
				"payload": map[string]any{
					"type":        "FUEL",
					"lat":         curLat,
					"lng":         curLng,
					"timestampMs": sigNowMs,
				},
			}
			if err := wsjson.Write(ctx, conn, sig); err != nil {
				log.Printf("write FUEL signal failed: %v", err)
			} else {
				log.Printf("sent FUEL signal")
			}
		}
	}
}