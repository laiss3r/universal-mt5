# Architecture

Universal MT5 is a three-tier system: **Android app** → **FastAPI backend** → **MT5 Expert Advisor**
(on a Windows terminal/VPS) → **broker**. The app is a remote control and monitoring surface; it
never touches broker credentials and never fakes data it does not have.

```
┌─────────────────────┐   HTTPS/JSON + WSS    ┌──────────────────────────┐
│  Android (Compose)  │ ◄───────────────────► │  FastAPI backend         │
│  dashboard, orders  │                       │  auth · risk · strategies│
│  strategies, AI UI  │                       │  AI analysis · audit     │
└─────────────────────┘                       │  PostgreSQL · Redis      │
                                              └────────────┬─────────────┘
                                                           │ HTTPS/JSON (EA protocol)
                                              ┌────────────▼─────────────┐
                                              │  MQL5 EA / Python bridge │
                                              │  Windows MT5 terminal    │
                                              └────────────┬─────────────┘
                                                           │ broker API
                                              ┌────────────▼─────────────┐
                                              │  Broker (MT5)            │
                                              └──────────────────────────┘
```

## Trust boundaries

1. **Device ↔ backend**: local-first, no cloud login. Each trading account is paired with an
   on-device secret; the app exchanges it for a short-lived account-scoped JWT. MT5 login/password/
   server stay on-device. Isolation is enforced per account (the token scopes every query).
2. **Backend ↔ EA**: per-account API secret (stored as SHA-256) exchanged for a short-lived EA token.
   The EA only receives commands for its own account; the backend only accepts results for dispatched
   commands (idempotent, terminal-state protected).
3. **EA ↔ broker**: standard MT5 terminal credentials, never transmitted anywhere else.

## Order lifecycle

```
app / strategy ──► POST /trading/orders ──► risk engine ──► TradingCommand(pending)
                                                        │
        EA polls GET /ea/commands ◄─────────────────────┘ (status=dispatched, single delivery)
        EA executes via CTrade ──► POST /ea/commands/{id}/result (filled|rejected|error)
        EA syncs positions/deals ──► POST /ea/positions, /ea/deals
        backend ──► WebSocket account.updated / command.updated / positions.updated ──► app
```

Guarantees:
- **Risk before dispatch**: no command exists that has not passed the risk engine.
- **At-most-once execution**: commands are marked `dispatched` when polled and only accepted with a
  result once; stale dispatches requeue once, then expire (TTL 90 s).
- **Idempotent creation**: `client_order_id` returns the original command instead of duplicating.
- **Defense in depth**: the EA re-checks max positions, daily loss, drawdown and the halt flag.

## Strategy execution

Strategies are pure functions over synchronized candles (see `backend/app/services/strategies.py`).
The runner evaluates active strategies on a timer, deduplicates per bar, and routes every signal
through the same `command_service` path as manual orders with `is_automated=True`. Modes:
`shadow` (record only), `demo` (demo accounts only), `live` (explicit opt-in per strategy).

## AI assistant

`backend/app/services/ai_service.py` produces **text and numbers only** — it has no import of the
execution layer (enforced by `tests/test_ai.py::test_ai_module_never_imports_execution_paths`).
Two providers: a deterministic offline analyst (indicators + regime detection) and any
OpenAI-compatible endpoint with strict-JSON parsing and automatic fallback.

## Storage

- PostgreSQL (async SQLAlchemy + asyncpg) with Alembic migrations; JSON columns for flexible
  payloads (risk checks, signals, stats). SQLite supported for tests/dev.
- Room (SQLite) on Android as a display cache; network is the source of truth.
- Redis (optional): rate limiting with a Lua sliding window; in-memory fallback for single instance.

## EA protocol (v1)

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/ea/auth` | Exchange account ID + secret for an EA token |
| `GET /api/v1/ea/config` | Symbols/timeframes to stream, poll/sync intervals |
| `POST /api/v1/ea/heartbeat` | Account state in; halt flag + risk limits out |
| `GET /api/v1/ea/commands` | Pending commands (marks dispatched) |
| `POST /api/v1/ea/commands/{id}/result` | Execution result (filled/rejected/error) |
| `POST /api/v1/ea/positions` | Full position snapshot |
| `POST /api/v1/ea/deals` | Incremental deals (server dedupes by ticket) |
| `POST /api/v1/ea/candles` | Candle batches for strategies/charts |
| `POST /api/v1/ea/symbols` | Symbol specifications (digits, tick value, lot bounds) |
| `POST /api/v1/ea/disconnect` | Graceful offline |

`scripts/validate_config.py --ea-protocol` cross-checks the routes the EA calls against the backend.
