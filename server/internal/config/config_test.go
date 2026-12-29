package config

import (
	"testing"
)

func mapEnv(vals map[string]string) func(string) string {
	return func(k string) string { return vals[k] }
}

func TestLoadFromDevDefaults(t *testing.T) {
	cfg, err := LoadFrom(mapEnv(map[string]string{"ENV": "dev"}))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if !cfg.IsDev() {
		t.Fatalf("expected dev mode")
	}
	if cfg.Port != DefaultPort || cfg.Addr() != ":8080" {
		t.Fatalf("unexpected port/addr: %q / %q", cfg.Port, cfg.Addr())
	}
	if cfg.RedisURL != DefaultDevRedisURL {
		t.Fatalf("unexpected redis URL: %q", cfg.RedisURL)
	}
	if len(cfg.TokenSecret) == 0 {
		t.Fatalf("expected dev fallback secret")
	}
	if cfg.SweepInterval != DefaultSweepInterval || cfg.StaleAfter != DefaultStaleAfter || cfg.LostAfter != DefaultLostAfter {
		t.Fatalf("unexpected timing defaults: %+v", cfg)
	}
}

func TestLoadFromProdRequiresEnv(t *testing.T) {
	if _, err := LoadFrom(mapEnv(map[string]string{})); err == nil {
		t.Fatal("expected error when REDIS_URL missing in prod")
	}
	if _, err := LoadFrom(mapEnv(map[string]string{"REDIS_URL": "rediss://default:x@h:6379"})); err == nil {
		t.Fatal("expected error when CONVOY_TOKEN_SECRET missing in prod")
	}
	if _, err := LoadFrom(mapEnv(map[string]string{
		"REDIS_URL":           "rediss://default:x@h:6379",
		"CONVOY_TOKEN_SECRET": "too-short",
	})); err == nil {
		t.Fatal("expected error when CONVOY_TOKEN_SECRET too short in prod")
	}
	cfg, err := LoadFrom(mapEnv(map[string]string{
		"PORT":                "9090",
		"REDIS_URL":           "rediss://default:x@h:6379",
		"CONVOY_TOKEN_SECRET": "0123456789abcdef0123456789abcdef",
		"ALLOWED_ORIGINS":     "https://a.example.com, https://b.example.com",
	}))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cfg.Addr() != ":9090" || len(cfg.AllowedOrigins) != 2 {
		t.Fatalf("unexpected config: %+v", cfg)
	}
}
