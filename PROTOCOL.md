// 1. Join room (Client to Server)
{ "type": "join", "ride_code": "7X9K2", "rider_name": "Nihar" }

// 2. Live GPS tick every 2-3s (Client to Server, broadcast to room)
{ "type": "loc_update", "rider_id": "u1", "lat": 17.4401, "lng": 78.3489, "bearing": 142.5, "speed_mps": 14.2, "battery": 84, "ts": 1767000000 }

// 3. Synced route/destination (Host to Server to All)
{ "type": "route_sync", "dest_name": "Ananthagiri Hills", "dest_lat": 17.3112, "dest_lng": 77.8617, "polyline": "encoded_string..." }

// 4. Glove-safe quick signal (Any rider to All)
{ "type": "quick_signal", "rider_id": "u1", "kind": "WAIT_UP" }