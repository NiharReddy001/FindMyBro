# syntax=docker/dockerfile:1

FROM golang:1.26-alpine AS builder
WORKDIR /src

# Download dependencies first for better layer caching.
COPY go.mod go.sum ./
RUN go mod download

COPY . .
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/convoy-server ./cmd/convoy-server

FROM alpine:3.21
# ca-certificates is required for TLS connections to Upstash (rediss://).
RUN apk add --no-cache ca-certificates tzdata && \
    addgroup -S convoy && adduser -S -G convoy convoy

COPY --from=builder /out/convoy-server /usr/local/bin/convoy-server

USER convoy
ENV PORT=8080
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=3s --start-period=5s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${PORT}/healthz || exit 1

ENTRYPOINT ["/usr/local/bin/convoy-server"]
