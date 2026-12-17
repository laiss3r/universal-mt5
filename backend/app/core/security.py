"""Password hashing, JWT issuing/validation, API-secret handling and idempotency keys."""

from __future__ import annotations

import hashlib
import hmac
import secrets
from datetime import UTC, datetime, timedelta
from typing import Any, Literal

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerifyMismatchError

from app.core.config import Settings

TokenType = Literal["account", "ea"]

_hasher = PasswordHasher(time_cost=3, memory_cost=65536, parallelism=2)


# ---------------------------------------------------------------- passwords
def hash_password(password: str) -> str:
    return _hasher.hash(password)


def verify_password(password_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerifyMismatchError, InvalidHashError, ValueError):
        return False


def validate_password_strength(password: str) -> str | None:
    """Return a human readable problem, or None when the password is acceptable."""
    if len(password) < 8:
        return "Password must be at least 8 characters"
    if not any(ch.isdigit() for ch in password):
        return "Password must contain a digit"
    if not any(ch.isalpha() for ch in password):
        return "Password must contain a letter"
    if password.lower() in {"password1", "12345678", "qwerty12"}:
        return "Password is too common"
    return None


# ---------------------------------------------------------------- EA secrets
def generate_ea_secret() -> str:
    return secrets.token_urlsafe(32)


def hash_ea_secret(secret: str) -> str:
    return hashlib.sha256(secret.encode("utf-8")).hexdigest()


def constant_time_equals(a: str, b: str) -> bool:
    return hmac.compare_digest(a.encode("utf-8"), b.encode("utf-8"))


def secret_hint(secret: str) -> str:
    return "••••" + secret[-4:]


# ---------------------------------------------------------------- tokens
def generate_refresh_token() -> tuple[str, str]:
    """Return (raw_token, sha256_hash). Only the hash is persisted."""
    raw = secrets.token_urlsafe(48)
    return raw, hashlib.sha256(raw.encode("utf-8")).hexdigest()


def create_account_token(account_id: str, settings: Settings) -> str:
    """Token for the app to control an account. The credential (pairing secret) stays on-device."""
    now = datetime.now(UTC)
    payload: dict[str, Any] = {
        "sub": account_id,
        "type": "account",
        "iat": int(now.timestamp()),
        "exp": int((now + timedelta(minutes=settings.access_token_ttl_minutes)).timestamp()),
        "jti": secrets.token_hex(8),
    }
    return jwt.encode(payload, settings.jwt_secret, algorithm=settings.jwt_algorithm)


def create_ea_token(account_id: str, settings: Settings) -> str:
    now = datetime.now(UTC)
    payload: dict[str, Any] = {
        "sub": account_id,
        "type": "ea",
        "iat": int(now.timestamp()),
        "exp": int((now + timedelta(minutes=settings.ea_token_ttl_minutes)).timestamp()),
        "jti": secrets.token_hex(8),
    }
    return jwt.encode(payload, settings.jwt_secret, algorithm=settings.jwt_algorithm)


class TokenError(ValueError):
    pass


def decode_token(token: str, settings: Settings, expected_type: TokenType) -> dict[str, Any]:
    try:
        payload = jwt.decode(token, settings.jwt_secret, algorithms=[settings.jwt_algorithm])
    except jwt.ExpiredSignatureError as exc:
        raise TokenError("Token expired") from exc
    except jwt.InvalidTokenError as exc:
        raise TokenError("Invalid token") from exc
    if payload.get("type") != expected_type:
        raise TokenError(f"Invalid token type for this endpoint (expected {expected_type})")
    if not payload.get("sub"):
        raise TokenError("Token has no subject")
    return payload
