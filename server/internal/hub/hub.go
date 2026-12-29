package hub

import (
	"context"
	"log/slog"
	"sync"

	"github.com/redis/go-redis/v9"

	"findmybro2/server/internal/store"
)

const defaultClientQueueSize = 64

// Client represents one connected WebSocket rider attached to a room.
type Client struct {
	RoomCode  string
	RiderId   string
	Callsign  string
	send      chan []byte
	done      chan struct{}
	closeOnce sync.Once
	onClose   func(reason string)
}

// NewClient constructs a Client with a bounded outbound message buffer.
func NewClient(roomCode, riderId, callsign string, onClose func(reason string)) *Client {
	return &Client{
		RoomCode: roomCode,
		RiderId:  riderId,
		Callsign: callsign,
		send:     make(chan []byte, defaultClientQueueSize),
		done:     make(chan struct{}),
		onClose:  onClose,
	}
}

// SendQueue returns the outbound byte channel drained by the connection write pump.
func (c *Client) SendQueue() <-chan []byte {
	return c.send
}

// Done is closed when the client has been disconnected or evicted.
func (c *Client) Done() <-chan struct{} {
	return c.done
}

// Enqueue attempts a non-blocking send. Returns false if the client is closed or backpressured.
func (c *Client) Enqueue(msg []byte) bool {
	select {
	case <-c.done:
		return false
	default:
	}
	select {
	case c.send <- msg:
		return true
	case <-c.done:
		return false
	default:
		return false
	}
}

// SignalClose marks the client done and invokes its close callback exactly once.
func (c *Client) SignalClose(reason string) {
	c.closeOnce.Do(func() {
		close(c.done)
		if c.onClose != nil {
			c.onClose(reason)
		}
	})
}

type roomEntry struct {
	code    string
	clients map[string]*Client
	cancel  context.CancelFunc
	pubsub  *redis.PubSub
}

// Hub manages local WebSocket clients per room and maintains one ref-counted
// Redis Pub/Sub subscription per active room on this server instance.
type Hub struct {
	store  *store.Store
	logger *slog.Logger

	mu     sync.Mutex
	rooms  map[string]*roomEntry
	closed bool
	wg     sync.WaitGroup
}

// New creates a Hub backed by store.
func New(s *store.Store, logger *slog.Logger) *Hub {
	if logger == nil {
		logger = slog.Default()
	}
	return &Hub{
		store:  s,
		logger: logger,
		rooms:  make(map[string]*roomEntry),
	}
}

// Register attaches client to its room and guarantees an active Redis Pub/Sub
// subscription exists before returning (so subsequent snapshot reads cannot miss events).
func (h *Hub) Register(ctx context.Context, client *Client) error {
	h.mu.Lock()
	if h.closed {
		h.mu.Unlock()
		return context.Canceled
	}

	room, exists := h.rooms[client.RoomCode]
	if exists {
		replaced := room.clients[client.RiderId]
		room.clients[client.RiderId] = client
		h.mu.Unlock()
		if replaced != nil && replaced != client {
			go replaced.SignalClose("replaced by new connection")
		}
		return nil
	}
	h.mu.Unlock()

	// Subscribe outside lock so slow Redis calls do not block other rooms.
	ps, err := h.store.SubscribeRoom(ctx, client.RoomCode)
	if err != nil {
		return err
	}

	subCtx, cancel := context.WithCancel(context.Background())

	h.mu.Lock()
	if h.closed {
		h.mu.Unlock()
		cancel()
		_ = ps.Close()
		return context.Canceled
	}

	// Re-check in case another goroutine created the room while we subscribed.
	if existing, ok := h.rooms[client.RoomCode]; ok {
		replaced := existing.clients[client.RiderId]
		existing.clients[client.RiderId] = client
		h.mu.Unlock()
		cancel()
		_ = ps.Close()
		if replaced != nil && replaced != client {
			go replaced.SignalClose("replaced by new connection")
		}
		return nil
	}

	entry := &roomEntry{
		code:    client.RoomCode,
		clients: map[string]*Client{client.RiderId: client},
		cancel:  cancel,
		pubsub:  ps,
	}
	h.rooms[client.RoomCode] = entry
	h.wg.Add(1)
	go h.pumpPubSub(subCtx, entry)
	h.mu.Unlock()
	return nil
}

// Unregister detaches client only if it is still the active connection for its riderId.
// When the last local client leaves a room, its Redis Pub/Sub subscription is closed.
func (h *Hub) Unregister(client *Client) {
	var toClose *roomEntry

	h.mu.Lock()
	room, ok := h.rooms[client.RoomCode]
	if !ok {
		h.mu.Unlock()
		return
	}
	if cur, exists := room.clients[client.RiderId]; exists && cur == client {
		delete(room.clients, client.RiderId)
	}
	if len(room.clients) == 0 {
		delete(h.rooms, client.RoomCode)
		toClose = room
	}
	h.mu.Unlock()

	if toClose != nil {
		toClose.cancel()
		_ = toClose.pubsub.Close()
	}
}

// Close shuts down all room subscriptions and disconnects all local clients.
func (h *Hub) Close() {
	h.mu.Lock()
	if h.closed {
		h.mu.Unlock()
		return
	}
	h.closed = true
	rooms := make([]*roomEntry, 0, len(h.rooms))
	clients := make([]*Client, 0)
	for code, r := range h.rooms {
		rooms = append(rooms, r)
		for _, c := range r.clients {
			clients = append(clients, c)
		}
		delete(h.rooms, code)
	}
	h.mu.Unlock()

	for _, c := range clients {
		c.SignalClose("server shutting down")
	}
	for _, r := range rooms {
		r.cancel()
		_ = r.pubsub.Close()
	}
	h.wg.Wait()
}

func (h *Hub) pumpPubSub(ctx context.Context, entry *roomEntry) {
	defer h.wg.Done()
	ch := entry.pubsub.Channel()
	for {
		select {
		case <-ctx.Done():
			return
		case msg, ok := <-ch:
			if !ok {
				return
			}
			h.fanOut(entry.code, []byte(msg.Payload))
		}
	}
}

func (h *Hub) fanOut(roomCode string, payload []byte) {
	h.mu.Lock()
	room, ok := h.rooms[roomCode]
	if !ok {
		h.mu.Unlock()
		return
	}
	targets := make([]*Client, 0, len(room.clients))
	for _, c := range room.clients {
		targets = append(targets, c)
	}
	h.mu.Unlock()

	var slow []*Client
	for _, c := range targets {
		if !c.Enqueue(payload) {
			slow = append(slow, c)
		}
	}
	for _, c := range slow {
		h.logger.Warn("evicting slow websocket client", "roomCode", roomCode, "riderId", c.RiderId)
		c.SignalClose("slow client")
	}
}
