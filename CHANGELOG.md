# Changelog

All notable changes to Universal MT5 are documented here. Versions follow semantic versioning.

## [Unreleased]

## [1.6.0] - 2026-12-19

### Added
- **Fast scalp behaviour (matches dedicated gold-bot panels).** Configurable hold time (`max_hold_seconds`,
  default 5 min) auto-closes positions after the scalp window — the TIME LEFT tile counts down to the
  oldest position's auto-close. OPEN NOW now reflects the real account continuously. Default
  timeframe is M1 gold scalping.
- **Manual broker login.** "Can't find your broker?" now opens a manual MT5 login — type server,
  login and password exactly as in the terminal (no broker-registry entry needed).

### Changed
- **Trade view now shows the full MT5 account state** exactly like the MT5 terminal: floating result
  on top, then Balance / Equity / Margin / Free Margin / Margin Level (%).
- **The app is trimmed to what matters.** Removed the AI Assistant, Algo Trading/strategies,
  Dashboard, Risk and account-management screens, the placeholder drawer items and their API
  plumbing. What remains: the MT5 terminal (Quotes, Charts, Trade, History, Messages), Connect to
  MT5, the Trading Bot, and Settings.
- Removed the paid MetaApi code entirely — the app is completely free end to end.

## [1.5.0] - 2026-12-18

### Added
- **Connect to MT5 screen.** A dedicated, unmissable place to connect the app to a real MT5 account:
  a banner on the Quotes home screen, a drawer item, and entries from the bot and settings screens.
  It shows the two **free** paths — broker login (search your broker, server, login, password — same
  as the MT5 app) and the free Expert Advisor bridge that links your own MT5 terminal for live
  prices, positions and real execution.

### Changed
- **Completely free — removed the paid MetaApi option from the UI.** The app now connects to MT5
  exclusively through your broker account and your own terminal bridge: no paid cloud middleman,
  no API keys, no subscriptions. Broker credentials stay with the Expert Advisor on your terminal.

## [1.4.0] - 2026-12-18

### Added
- **Live automation panel.** The Trading Bot screen now mirrors the dedicated bot-control panels
  used for XAUUSD gold scalping: a daily profit-target progress bar, **ORDERS / OPEN NOW / TIME
  LEFT / WINS / LOSSES / LOTS** tiles, a "last placed order" card (side, lots @ price, entry time,
  live P/L), a one-tap **Start/Stop the bot** button, a **SIDE | LOTS | ENTRY | P/L | STATUS**
  open-positions table, and the MT5 account summary (Balance, Equity, Margin, Free Margin, Margin
  Level %) — every number comes from the connected MT5 account.
- **Session window, lot range, daily target.** Optional UTC trading-session window with a live
  "time left" countdown, configurable min/max lots (order volume is clamped to the range), and a
  daily profit target driving the progress bar. Daily counters (orders, wins, losses, realized
  P/L) roll over at UTC midnight.
- **Connect MT5 account from the bot screen.** When no broker data is flowing, the panel offers a
  direct "Connect MT5 account" action into the broker login (Deriv, Exness, XM, IC Markets,
  Pepperstone, …).

## [1.3.0] - 2026-12-18

### Added
- **Autonomous live trading engine.** A real, continuously-running bot (backend) that analyses live
  EA-synchronised market data, generates BUY/SELL signals with the **CHRIS1 SCALPER** (XAUUSD gold
  scalping: EMA trend + RSI/MACD momentum + breakout + ATR/spread gates), validates against strict
  risk limits (max positions, per-symbol caps, exposure, daily loss, drawdown, consecutive losses),
  and submits **real orders** through the Expert Advisor. It manages positions (profit-locking
  partial closes, exits) and tracks live statistics — every number comes from the connected MT5
  account, nothing is simulated.
- **CHRIS1 SCALPER preset** — a configurable gold-scalping strategy (independent, not a reproduction
  of any proprietary algorithm) with RSI/EMA/MACD/ATR confirmations on M1–M15.
- **Bot controls & config** — START / STOP / PAUSE / RESUME / CLOSE ALL / EMERGENCY STOP, plus a
  persistent per-account configuration (symbol, lot, risk limits, TP/SL, partial-close) and explicit
  authorization required before live trading can start.
- **Live Bot Dashboard** (Android) — bot status, live performance (orders, wins, losses, win rate,
  realized/floating/total profit, equity), open positions, and recent activity, all from the real
  account; with the full bot control panel.

### Changed
- **MT5-accurate navigation and layout.** The app now mirrors the MT5 mobile UI: a 5-tab bottom bar
  (**Quotes | Charts | Trade | History | Messages**), a navigation drawer with the account header
  (name, login/server, Demo ribbon) and the familiar MT5 menu (Trade, News, Mailbox, Journal,
  Settings, Economic calendar, MQL5 Algo Trading, …). The **Trade** tab shows the Balance / Equity /
  Free-margin summary over open positions; the **Charts** tab leads with the one-tap **SELL / BUY**
  panel and volume stepper over the candlestick chart. Messages is a light inbox view.

## [1.2.0] - 2026-12-17

### Added
- **PyTrader broker bridge.** Integrated the popular
  [PyTrader](https://github.com/TheSnowGuru/PyTrader-python-mt4-mt5-trading-api-connector-drag-n-drop)
  MT5 bridge (github.com/topics/mt5-api) as a first-class connection option: `bridge/pytrader_bridge.py`
  is a MetaTrader5-compatible adapter that drives a real MT5 terminal running the PyTrader EA over its
  socket protocol — so the Python bridge can reach a Windows MT5 terminal **from Linux** (no cloud
  service, no MetaTrader5 package). Selected with `--connector pytrader`. PyTrader's code is not
  redistributed (its repo has no open license); we connect to its EA with our own adapter. 8 tests.



### Added
- **Works fully as an MT5 terminal.** The app runs a complete terminal out of the box on a built-in
  market simulator (demo feed): live-ticking quotes, candlestick charts (M1–D1), one-tap Buy/Sell,
  open positions with live P/L, trade history, and an equity curve — no broker, backend or EA
  needed. Clearly labelled "Demo — simulated".
- **MetaApi live-broker connection.** A real MetaApi cloud client (account-information, positions,
  trade, history-deals) plus a `MarketFeed` abstraction so the terminal can run on either the demo
  simulator or a live MT5 broker. Enter a MetaApi API token + account id in Settings to connect a
  real broker for live balances, positions and trading.
- **MT5-style broker directory & login.** A "Find broker" screen searches a registry of real MT5
  brokerage companies (legal names, brand, official trade servers) with the same look as the MT5
  app — search field, broker list with logos, regulated-broker disclaimer, and "Can't find your
  broker?" manual fallback. Selecting a broker opens an MT5-style **login screen** (open demo/real
  account, Type, Login, Password, **server dropdown with the broker's official servers**, save
  password). The demo/real account type is inferred from the chosen server.
- **MT5 terminal experience.** New **Chart** screen (candlesticks, M1–D1 timeframe switch, live
  Bid/Ask/Spread header) and an MT5-style **Quotes** market watch (live Bid/Ask/Spread + daily
  change), both fed by the live EA↔broker connection. Tap any quote to open its chart.
- **One-tap trading** from the chart (Buy/Sell at market with volume, optional SL/TP in points).
- **Broker & server search suggestions** in the connect-account form: type a few characters and get
  matching brokers/servers (plus your previously saved servers).
- Live **broker-connection status** ("Broker connected" / "No connection") reflecting the real EA
  heartbeat.

## [1.1.0] - 2026-12-17

### Changed
- **Local-first authentication.** The app no longer stores logins or creates accounts in the cloud.
  Identity is the trading account itself, authenticated with an on-device pairing secret — the same
  way an MT5 terminal uses locally-saved account credentials. Login is optional: the app opens
  straight to the dashboard (or an MT5-style "connect account" form on first run).
- MT5 account login, password and server are stored only on-device (Android Keystore-encrypted) and
  never sent to the backend. The backend stores an opaque account reference + secret hash only.
- Removed user registration, email/password login, and refresh-token sessions. Authentication is
  `POST /auth/pair` (create a relay channel) + `POST /auth/token` (exchange the on-device secret for a
  short-lived account token).
- Android "Accounts" screen now lists locally-saved MT5 accounts and switches between them, like the
  MT5 terminal's account switcher.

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

[1.2.0]: https://github.com/laiss3r/universal-mt5/releases/tag/v1.2.0
[1.1.0]: https://github.com/laiss3r/universal-mt5/releases/tag/v1.1.0
[1.0.0]: https://github.com/laiss3r/universal-mt5/releases/tag/v1.0.0
