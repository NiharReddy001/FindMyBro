package config

import (
	"errors"
	"fmt"
	"os"
	"strings"
	"time"
)

const (
	DefaultPort          = "8080"
	DefaultDevRedisURL   = "redis://localhost:6379/0"
	DefaultDevSecret     = "dev-insecure-convoy-secret-do-not-use-in-prod"
	DefaultEnv           = "prod"
	DefaultTokenTTL      = 12 * time.Hour
	DefaultPingInterval  = 15 * time.Second
	DefaultPongTimeout   = 10 * time.Second
	DefaultSweepInterval = 5 * time.Second
	DefaultStaleAfter    = 15 * time.Second
	DefaultLostAfter     = 60 * time.Second
)

// Config holds validated runtime settings for the convoy server.
type Config struct {
	Port           string
	RedisURL       string
	TokenSecret    []byte
	Env            string
	AllowedOrigins []string
	TokenTTL       time.Duration
	PingInterval   time.Duration
	PongTimeout    time.Duration
	SweepInterval  time.Duration
	StaleAfter     time.Duration
	LostAfter      time.Duration
}

// IsDev reports whether the server is running in development mode.
func (c Config) IsDev() bool {
	return strings.EqualFold(c.Env, "dev")
}

// Addr returns the TCP listen address formatted for net/http.Server.
func (c Config) Addr() string {
	if strings.Contains(c.Port, ":") {
		return c.Port
	}
	return ":" + c.Port
}

// Load reads configuration from process environment variables and validates it.
func Load() (Config, error) {
	return LoadFrom(os.Getenv)
}

// LoadFrom reads configuration using the supplied lookup function (useful for tests).
func LoadFrom(getenv func(string) string) (Config, error) {
	env := strings.TrimSpace(getenv("ENV"))
	if env == "" {
		env = DefaultEnv
	}
	isDev := strings.EqualFold(env, "dev")

	port := strings.TrimSpace(getenv("PORT"))
	if port == "" {
		port = DefaultPort
	}

	redisURL := strings.TrimSpace(getenv("REDIS_URL"))
	if redisURL == "" {
		if isDev {
			redisURL = DefaultDevRedisURL
		} else {
			return Config{}, errors.New("REDIS_URL is required when ENV is not dev")
		}
	}

	secret := getenv("CONVOY_TOKEN_SECRET")
	if strings.TrimSpace(secret) == "" {
		if isDev {
			secret = DefaultDevSecret
		} else {
			return Config{}, errors.New("CONVOY_TOKEN_SECRET is required when ENV is not dev")
		}
	} else if !isDev && len(secret) < 16 {
		return Config{}, fmt.Errorf("CONVOY_TOKEN_SECRET must be at least 16 bytes in non-dev env (got %d)", len(secret))
	}

	var origins []string
	if raw := strings.TrimSpace(getenv("ALLOWED_ORIGINS")); raw != "" {
		for _, part := range strings.Split(raw, ",") {
			if trimmed := strings.TrimSpace(part); trimmed != "" {
				origins = append(origins, trimmed)
			}
		}
	}

	return Config{
		Port:           port,
		RedisURL:       redisURL,
		TokenSecret:    []byte(secret),
		Env:            env,
		AllowedOrigins: origins,
		TokenTTL:       DefaultTokenTTL,
		PingInterval:   DefaultPingInterval,
		PongTimeout:    DefaultPongTimeout,
		SweepInterval:  DefaultSweepInterval,
		StaleAfter:     DefaultStaleAfter,
		LostAfter:      DefaultLostAfter,
	}, nil
}
