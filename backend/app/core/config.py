"""Application settings loaded from environment variables (and an optional .env file)."""

from __future__ import annotations

import secrets
from functools import lru_cache

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    app_name: str = "Universal MT5 Backend"
    version: str = "1.0.0"
    environment: str = "development"
    api_v1_prefix: str = "/api/v1"
    log_level: str = "INFO"

    # Database
    database_url: str = "postgresql+asyncpg://universal_mt5:universal_mt5@localhost:5432/universal_mt5"

    # Auth
    jwt_secret: str = ""
    jwt_algorithm: str = "HS256"
    access_token_ttl_minutes: int = 30
    refresh_token_ttl_days: int = 30
    ea_token_ttl_minutes: int = 60
    allow_registration: bool = True

    # CORS
    cors_origins: list[str] = Field(default_factory=list)

    # Redis (optional)
    redis_url: str = ""

    # Rate limiting
    rate_limit_per_minute: int = 120
    auth_rate_limit_per_minute: int = 10

    # Trading automation
    auto_strategy_enabled: bool = True
    strategy_eval_interval_seconds: int = 15
    command_ttl_seconds: int = 90
    max_candles_per_symbol: int = 1000

    # EA
    ea_poll_interval_ms: int = 1000
    ea_sync_interval_seconds: int = 10
    ea_candle_bars: int = 300

    # AI assistant
    ai_provider: str = "rule"  # rule | openai_compatible
    ai_api_base: str = "https://api.openai.com/v1"
    ai_api_key: str = ""
    ai_model: str = "gpt-4o-mini"
    ai_timeout_seconds: int = 45

    @field_validator("cors_origins", mode="before")
    @classmethod
    def _split_origins(cls, v: object) -> object:
        if isinstance(v, str):
            return [o.strip() for o in v.split(",") if o.strip()]
        return v

    @field_validator("redis_url", "ai_api_key", mode="before")
    @classmethod
    def _empty_to_str(cls, v: object) -> object:
        return "" if v is None else v

    def validate_for_production(self) -> list[str]:
        """Return a list of configuration problems that must block a production start."""
        problems: list[str] = []
        if self.environment.lower() in {"production", "prod"}:
            if not self.jwt_secret or len(self.jwt_secret) < 32:
                problems.append("JWT_SECRET must be set to a value of at least 32 characters in production")
            if self.database_url.startswith("sqlite"):
                problems.append("DATABASE_URL must point to PostgreSQL in production")
            if not self.redis_url:
                problems.append("REDIS_URL should be set in production (multi-instance rate limiting)")
        return problems

    def ensure_secret(self) -> None:
        """Generate an ephemeral secret for development so the server can boot without one."""
        if not self.jwt_secret:
            self.jwt_secret = secrets.token_urlsafe(48)


@lru_cache
def get_settings() -> Settings:
    return Settings()


def reset_settings_cache() -> None:
    get_settings.cache_clear()
