package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"findmybro2/server/internal/config"
	"findmybro2/server/internal/hub"
	"findmybro2/server/internal/server"
	"findmybro2/server/internal/store"
	"findmybro2/server/internal/token"
)

func main() {
	logger := slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo}))
	slog.SetDefault(logger)

	cfg, err := config.Load()
	if err != nil {
		logger.Error("invalid configuration", "error", err)
		os.Exit(1)
	}

	signer, err := token.NewSigner(cfg.TokenSecret, cfg.TokenTTL)
	if err != nil {
		logger.Error("failed to initialize token signer", "error", err)
		os.Exit(1)
	}

	rdb, err := store.NewClient(cfg.RedisURL)
	if err != nil {
		logger.Error("failed to configure redis client", "error", err)
		os.Exit(1)
	}
	st := store.New(rdb)
	defer func() {
		if err := st.Close(); err != nil {
			logger.Warn("redis close error", "error", err)
		}
	}()

	pingCtx, pingCancel := context.WithTimeout(context.Background(), 5*time.Second)
	if err := st.Ping(pingCtx); err != nil {
		logger.Warn("initial redis ping failed; /healthz will report degraded until reachable", "error", err)
	}
	pingCancel()

	roomHub := hub.New(st, logger)
	sweeper := hub.NewSweeper(st, logger, cfg.SweepInterval, cfg.StaleAfter, cfg.LostAfter, time.Now)
	srv := server.New(cfg, st, roomHub, signer, logger, time.Now)

	httpServer := &http.Server{
		Addr:              cfg.Addr(),
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	appCtx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	sweeperDone := make(chan struct{})
	go func() {
		defer close(sweeperDone)
		sweeper.Run(appCtx)
	}()

	serverErr := make(chan error, 1)
	go func() {
		logger.Info("convoy server listening",
			"addr", cfg.Addr(),
			"env", cfg.Env,
			"sweepInterval", cfg.SweepInterval.String(),
			"pingInterval", cfg.PingInterval.String(),
		)
		if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			serverErr <- err
		}
		close(serverErr)
	}()

	select {
	case err := <-serverErr:
		if err != nil {
			logger.Error("http server failed", "error", err)
		}
	case <-appCtx.Done():
		logger.Info("shutdown signal received")
	}

	stop()
	roomHub.Close()
	<-sweeperDone

	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := httpServer.Shutdown(shutdownCtx); err != nil {
		logger.Error("graceful shutdown failed", "error", err)
	}
	logger.Info("convoy server stopped")
}
