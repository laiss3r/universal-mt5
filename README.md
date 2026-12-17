# Universal MT5

**Universal MT5** is a commercial-quality, multi-broker MT5 trading automation platform:

| Component | Stack | Purpose |
|---|---|---|
| `app/` | Kotlin, Jetpack Compose, MVVM, Room | Premium dark-fintech Android dashboard |
| `backend/` | Python, FastAPI, PostgreSQL, Redis, WebSockets | Secure API, risk engine, strategies, AI analysis |
| `ea/` | MQL5 Expert Advisor | Executes authorized commands on a Windows MT5 terminal/VPS |
| `bridge/` | Python | Optional executor: MetaTrader5 package **or** a [PyTrader EA](https://github.com/TheSnowGuru/PyTrader-python-mt4-mt5-trading-api-connector-drag-n-drop) connection |
| `.github/workflows/` | GitHub Actions | CI (tests, lint, EA compile) and release-on-tag |

The Android app **never** pretends to install EAs and never touches broker credentials: it talks to
the backend, the backend issues authenticated commands, and the EA on the VPS executes them and
synchronizes account state back.

## Supported brokers

Deriv, Exness, XM, IC Markets, Pepperstone and any other MT5 broker. The architecture is broker
agnostic: a "broker account" is an MT5 login + server + type, stored **on your device** (like the
MT5 terminal) — never in the cloud.

## Feature overview

**Android app**
- Local-first, MT5-style: account logins are saved on-device (optional sign-in, no cloud account)
- Broker & server fields with search-style suggestions as you type (like MT5)
- MT5-style **Quotes** (live Bid/Ask/Spread) and **Chart** (candlesticks, M1–D1 timeframes)
- One-tap Buy/Sell from the chart; live broker-connection status
- Premium dark dashboard: equity curve, balance, day P&L, floating P/L, market watch, live status
- Multiple broker accounts, switching, EA setup (account ID + one-time secret), trading toggle
- Manual trading: order ticket with risk-% sizing preview, SL/TP in points, positions with close/modify
- Trade history with win rate, profit factor, gross/net, commission and swap
- Strategies: MA cross, RSI, MACD, Bollinger, breakout, trend-follow, price action — with backtests
- AI assistant: market analysis, signal explanations, strategy ideas, risk notes (analysis only)
- Risk settings: lot sizing, max daily loss, max drawdown, max positions, schedules, SL requirement
- Emergency stop (halt + optional close-all) with confirmation
- Live updates over WebSocket; sessions secured with EncryptedSharedPreferences (Android Keystore)

**Backend**
- Local-first identity: **no cloud accounts or email/password logins**. Each trading account is a
  relay channel paired with an on-device secret; the app exchanges that secret for a short-lived
  account token (like an MT5 terminal's saved login). Login is optional.
- Per-account EA secrets (SHA-256 hashed, shown once), EA bearer tokens with expiry
- Risk engine on every order: daily loss, drawdown, max positions, lot bounds, schedule, SL requirement,
  fixed-lot or risk-% sizing — for manual *and* automated orders
- Strategy runner: signals only, demo-only, or live execution — always through the risk gate
- Backtester (SL/TP/exit simulation) and trade statistics
- AI assistant: deterministic rule-based analyst (offline) or any OpenAI-compatible endpoint;
  analysis is strictly separated from execution (architecture test enforces it)
- Audit log, rate limiting (Redis or in-memory), WebSocket fan-out, Alembic migrations

**MQL5 EA**
- Authenticates with the backend using the account ID + secret
- Heartbeat with balance/equity/margin; receives risk limits and trading-halt state
- Polls and executes market orders, closes (full/partial), modifications; reports results
- Synchronizes positions, deals, candles and symbol specifications
- Client-side risk enforcement (defense in depth), break-even and trailing stops

## Quick start

### Backend
```bash
cd backend
cp .env.example .env            # set DATABASE_URL, JWT_SECRET, optional REDIS_URL / AI settings
pip install -r requirements-dev.txt
alembic upgrade head            # or let the app create tables on first start
uvicorn app.main:app --host 0.0.0.0 --port 8000
```
Tests:
```bash
cd backend
pytest                          # SQLite in-memory
TEST_DATABASE_URL=postgresql+asyncpg://user:pass@localhost/universal_mt5 pytest   # PostgreSQL
```

### Android
```bash
./gradlew :app:assembleDebug            # debug APK
./gradlew :app:testDebugUnitTest        # unit tests
./gradlew :app:assembleRelease :app:bundleRelease   # needs keystore.properties (see below)
```
Point the app at your backend: Settings > Backend server (default `https://10.0.2.2:8000/` for the
emulator; production builds should use HTTPS).

### Expert Advisor
See `ea/README.md` for VPS installation.

### Broker connection options (how the app reaches a real MT5 broker)
1. **Built-in demo** — works immediately, no broker (the app ships a market simulator).
2. **MetaApi cloud** — connect any MT5 account from Settings (MetaApi API token + account id).
3. **VPS + our EA** — self-hosted: run `ea/UniversalMT5EA.mq5` on a Windows MT5 terminal.
4. **PyTrader EA** — use the popular [PyTrader](https://github.com/TheSnowGuru/PyTrader-python-mt4-mt5-trading-api-connector-drag-n-drop) bridge (`--connector pytrader` in `bridge/`); works from Linux too.

```
# bridge via the PyTrader EA on an MT5 terminal:
python -m bridge.umt5_bridge --backend https://your-server --account-id ... --api-secret ... \
    --connector pytrader --pytrader-host 127.0.0.1 --pytrader-port 2345
``` In short: compile `UniversalMT5EA.mq5` in MetaEditor, attach
it to any chart of the account, paste the Account ID + EA secret from the Android app (Account >
EA setup), and allow WebRequest for the backend URL in Tools > Options > Expert Advisors.

## Release engineering

- `ci.yml` runs backend tests (PostgreSQL service), Android tests/lint/APK, config validation and a
  real MetaEditor compile of the EA on a Windows runner.
- `release.yml` triggers on tags `v*`: verifies the tag against the project version and CHANGELOG,
  runs all tests, builds the **signed** APK + AAB (secrets: `UMT5_KEYSTORE_BASE64`,
  `UMT5_KEYSTORE_PASSWORD`, `UMT5_KEY_ALIAS`, `UMT5_KEY_PASSWORD`), compiles the EA, and publishes a
  GitHub Release with release notes from `CHANGELOG.md` plus `SHA256SUMS.txt`.

Local release build without CI:
```bash
cp keystore.properties.example keystore.properties   # fill in your keystore
./gradlew :app:assembleRelease :app:bundleRelease
```

## Security model

- Credentials for brokers are **never** transmitted to the app or backend; they stay in the MT5
  terminal on your VPS. The EA authenticates with a per-account secret that can be rotated at any time.
- All API traffic is TLS; tokens are short-lived account-scoped JWTs derived from an on-device
  pairing secret. Android keeps MT5 login/password/server and the pairing secret in
  Android-Keystore-backed encrypted storage; backups are disabled. Each account is isolated by its
  token.
- Every order passes the server-side risk engine; the EA repeats risk checks locally. Emergency stop
  halts trading instantly and cancels pending commands.
- Rate limiting, audit logging and input validation on every endpoint.

## Repository layout

```
app/            Android application (Kotlin + Compose)
backend/        FastAPI backend (app/, tests/, alembic/)
ea/             MQL5 Expert Advisor + includes
bridge/         Optional Python/MT5 bridge executor
scripts/        CI helpers (config validation, release notes)
docs/           Architecture, security and deployment guides
.github/        CI and release workflows
```
