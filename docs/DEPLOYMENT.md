# Deployment

## Backend (production)

```bash
# 1. PostgreSQL 16 + (optional) Redis 7
createuser universal_mt5 -P
createdb universal_mt5 -O universal_mt5

# 2. Application
cd backend
cp .env.example .env      # set DATABASE_URL, JWT_SECRET (openssl rand -base64 48), REDIS_URL
pip install -r requirements.txt
alembic upgrade head
uvicorn app.main:app --host 0.0.0.0 --port 8000 --workers 2
```
Put it behind TLS (Caddy/nginx). The API serves `/api/health`, OpenAPI at `/api/docs`.

Docker: `docker compose up -d` in `backend/` runs api + postgres + redis.

## Android

- Debug: `./gradlew :app:assembleDebug`.
- Release: create a keystore, fill `keystore.properties` (see `keystore.properties.example`), then
  `./gradlew :app:assembleRelease :app:bundleRelease`. CI builds with repository secrets
  (`UMT5_KEYSTORE_BASE64`, `UMT5_KEYSTORE_PASSWORD`, `UMT5_KEY_ALIAS`, `UMT5_KEY_PASSWORD`).
- Self-hosted backends: set the URL in-app (Settings > Backend server) or bake a default with
  `./gradlew assembleRelease -PUMT5_BASE_URL=https://mt5.example.com`.

## Expert Advisor VPS

See `ea/README.md`. Requirements: Windows Server VPS (2+ GB RAM), MT5 terminal with the account
logged in, "Allow WebRequest for listed URL" set to the backend origin, the EA attached to a chart
with the account ID + EA secret from the app.

## Release process

1. Update `CHANGELOG.md` and versions in `backend/pyproject.toml` + `app/build.gradle.kts`
   (`scripts/validate_config.py --version X.Y.Z` verifies consistency).
2. Commit, then `git tag vX.Y.Z && git push origin vX.Y.Z`.
3. GitHub Actions runs tests, builds the signed APK/AAB, compiles the EA on Windows and publishes
   the release with `SHA256SUMS.txt`.

## Local end-to-end smoke test

```bash
# terminal 1 — backend with embedded/local postgres
cd backend && uvicorn app.main:app --port 8000

# terminal 2 — bridge in dry-run (exercises the EA protocol without trading)
python -m bridge.umt5_bridge --backend http://127.0.0.1:8000     --account-id <from app> --api-secret <from app> --dry-run --iterations 3
```
