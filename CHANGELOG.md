# Changelog

All notable changes to Universal MT5 are documented here. Versions follow semantic versioning.

## [1.0.0] - 2026-12-17

### Added
- Premium dark-fintech Android app (Kotlin + Jetpack Compose, MVVM, Room, Navigation):
  dashboard with equity curve and live status, multi-broker account management with EA setup and
  one-time secrets, manual order ticket with risk-% sizing preview, positions (close/modify),
  trade history with statistics, strategy management with backtesting, AI assistant, risk profile
  editor, settings, and emergency stop.
- FastAPI backend with JWT auth (rotating single-use refresh tokens), argon2 hashing, per-account EA
  secrets, strict per-user isolation, audit logging, rate limiting (Redis or in-memory) and
  WebSocket live updates.
- Risk engine enforcing max daily loss, max drawdown, max open positions, lot bounds, stop-loss
  requirement and trading schedules on every order — manual and automated — with fixed-lot or
  risk-percent position sizing.
- Strategy engine: MA crossover, RSI, MACD, Bollinger Bands, breakout, trend-following and price
  action strategies with configurable parameters, shadow/demo/live execution modes and a backtester.
- AI assistant with a deterministic offline analyst and an OpenAI-compatible provider, strictly
  separated from trade execution.
- MQL5 Expert Advisor for Windows MT5 terminals/VPS: authentication, heartbeat, order execution
  (market/partial close/modify), position/deal/candle/symbol synchronization, client-side risk
  enforcement, break-even and trailing stops.
- Optional Python bridge executor for Windows VPS deployments.
- GitHub Actions: CI (backend tests on PostgreSQL, Android tests/lint/APK, EA compile on Windows,
  configuration validation) and release-on-tag with signed APK/AAB, EA artifact and checksums.

[1.0.0]: https://github.com/universal-mt5/universal-mt5/releases/tag/v1.0.0
