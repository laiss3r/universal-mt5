# Universal MT5 — Expert Advisor

`UniversalMT5EA.mq5` runs on a **Windows** MT5 terminal (VPS recommended) and is the only component
that talks to your broker account. It keeps the Universal MT5 backend synchronized and executes the
orders your app and strategies authorize.

## Files

| File | Purpose |
|---|---|
| `UniversalMT5EA.mq5` | Main Expert Advisor |
| `UmtJson.mqh` | Minimal JSON builder/parser (MQL5 has none built in) |
| `UmtHttp.mqh` | HTTP transport via `WebRequest` |

## Installation

1. Copy the `ea/` folder into `<DataFolder>/MQL5/Experts/UniversalMT5/` (File > Open Data Folder).
2. Open `UniversalMT5EA.mq5` in MetaEditor (F4) and press **Compile** (F7). Fix any errors; the CI
   workflow compiles the same sources on a Windows runner so a clean compile is expected.
3. In the MT5 terminal: **Tools > Options > Expert Advisors** and
   - enable *Allow automated trading*,
   - enable *Allow WebRequest for listed URL* and add your backend base URL exactly
     (e.g. `https://mt5.example.com` — no trailing slash).
4. Drag the EA onto any chart of the account you want to connect.
5. Fill the inputs (right-click chart > Expert Advisors > Properties):

| Input | Value |
|---|---|
| `InpBackendUrl` | Backend base URL (HTTPS recommended) |
| `InpAccountId` | Account ID from the Android app (Account > EA setup) |
| `InpApiSecret` | EA secret generated when the account was created (shown once; rotate from the app if lost) |
| `InpMagic` | Magic number marking EA orders (default 26051987) |
| `InpClientRisk` | Enforce risk limits locally (recommended) |
| `InpManageAll` | Manage all positions, not only EA-created ones |

## What it does

- **Authentication** — exchanges the account ID + secret for a short-lived bearer token (re-auths on 401).
- **Heartbeat** — reports login/server/balance/equity/margin/leverage every poll; receives the
  trading-halted flag and risk limits; maintains daily-loss and drawdown anchors.
- **Commands** — polls `/api/v1/ea/commands`, executes market opens, full/partial closes and SL/TP
  modifications with `CTrade`, reports every result (filled/rejected/error) with retcodes.
- **Sync** — positions (full snapshot), deals (incremental, server-side dedupe), candles for the
  symbols/timeframes the backend requests (strategies + charts), and symbol specifications used for
  risk-based lot sizing.
- **Risk (client-side, defense in depth)** — refuses to open when halted, when max positions is
  reached, when the daily loss or drawdown limit is breached. The server enforces the same limits
  before a command is ever dispatched.
- **Trailing / break-even** — after configurable profit thresholds (200 points break-even, 300
  points trailing with 150-point distance).

## Strategy tester

`WebRequest` is disabled in the MT5 strategy tester, so the EA reports that limitation rather than
pretending to trade: attach it to a **demo** account chart first. All order logic is exercised by the
backend test suite and the Python bridge unit tests.

## Security notes

- The EA secret is a credential. Store it only in the terminal inputs on your VPS; never share it.
  Rotating it from the Android app invalidates the old one immediately.
- The EA only executes commands the backend authorized; the backend only authorizes commands that
  passed the risk engine and your strategy/permission settings.
- Use TLS (HTTPS) for `InpBackendUrl` in production; plain HTTP is only acceptable on localhost.
