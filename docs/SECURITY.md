# Security

## Credential handling

- **Broker credentials never leave your devices.** The MT5 login, password and server are stored
  only on the Android device (and inside the MT5 terminal on the VPS). The backend never receives
  or stores them — it only knows an opaque account reference + a secret hash.
- **EA secret**: 32-byte URL-safe random secret generated per account, displayed exactly once,
  stored server-side as SHA-256, compared in constant time, rotatable (old secret dies instantly).
- **No cloud logins.** There is no user registration or email/password. Authentication is a
  per-account pairing secret (32-byte random) kept on-device and in the EA terminal.
- **Android token storage**: EncryptedSharedPreferences (AES-256-GCM) backed by the Android Keystore;
  app backups and device-to-device transfer are disabled via `data_extraction_rules.xml`.

## Transport & sessions

- All traffic is HTTPS (cleartext only allowed for 10.0.2.2/localhost development).
- Access tokens: JWT HS256, 30-minute TTL, typed (`account` vs `ea`) so EA tokens cannot call app
  endpoints and vice versa. Both are scoped to a single trading account.
- The long-lived credential is the on-device pairing secret; the account token is short-lived and
  re-derived from it. Rotating the secret invalidates the old one immediately.
- EA tokens: 60-minute TTL; 401 triggers re-authentication.

## Authorization & isolation

- Every account, position, deal, command, strategy and analysis row is scoped to `user_id`; route
  dependencies resolve ownership and return indistinguishable 403/404 for foreign resources.
- The EA can only read/act on its own `account_id` (bound to its token subject).

## Abuse protection

- Rate limiting (per-IP): 120 rpm general, 10 rpm auth; Redis Lua sliding window or in-memory
  fallback; 429 with standard body.
- Request validation on every endpoint (pydantic), output encoding by default, strict CORS allowlist.
- Order TTL (90 s) and single-delivery dispatch prevent command pile-up and replay.

## Trading safety

- Server-side risk engine on **every** order (manual and automated): max daily loss, max drawdown,
  max open positions, lot bounds, stop-loss requirement, trading schedules, fixed-lot or risk-%
  sizing with symbol metadata from the EA.
- Emergency stop: halts trading, cancels pending commands, optionally closes all positions
  (close commands bypass the halt flag but are audited).
- Client-side risk re-checks in the EA (max positions, daily loss, drawdown, halt flag).
- Audit log for auth, account changes, secret rotation, orders, risk changes and emergency stops
  (secrets redacted).

## AI separation

The AI module cannot execute trades by construction (no import of execution paths; verified by an
architecture test) and every response carries an explicit disclaimer. Risk limits configured in the
risk profile always apply regardless of AI suggestions.
