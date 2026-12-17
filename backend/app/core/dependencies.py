"""FastAPI dependencies: account-scoped authentication, rate limiting, audit context.

Local-first identity: there is no cloud user login. The app authenticates to a single trading account
with a token derived from that account's pairing secret (stored on-device), exactly like an MT5
terminal authenticates with locally-stored account credentials. The EA uses the same mechanism.
"""

from __future__ import annotations

import ipaddress
from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.errors import Unauthorized
from app.core.rate_limit import RateLimiter
from app.core.security import TokenError, decode_token
from app.db.base import get_session
from app.db.models import BrokerAccount

_bearer = HTTPBearer(
    auto_error=False,
    description="Bearer account token (from the on-device pairing secret) or EA token",
)


def _client_ip(request: Request) -> str:
    forwarded = request.headers.get("x-forwarded-for")
    if forwarded:
        return forwarded.split(",")[0].strip()
    return request.client.host if request.client else "unknown"


async def get_current_account(
    request: Request,
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BrokerAccount:
    """Resolve the authenticated trading account from its token (issued with the pairing secret)."""
    if creds is None:
        raise Unauthorized("Missing bearer token")
    try:
        payload = decode_token(creds.credentials, settings, "account")
    except TokenError as exc:
        raise Unauthorized(str(exc)) from exc
    account = await session.get(BrokerAccount, payload["sub"])
    if account is None:
        raise Unauthorized("Account not found")
    request.state.account_id = account.id
    return account


async def get_ea_account(
    request: Request,
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BrokerAccount:
    """The Expert Advisor authenticates with the same pairing secret, but a distinct token type."""
    if creds is None:
        raise Unauthorized("Missing EA bearer token")
    try:
        payload = decode_token(creds.credentials, settings, "ea")
    except TokenError as exc:
        raise Unauthorized(str(exc)) from exc
    account = await session.get(BrokerAccount, payload["sub"])
    if account is None:
        raise Unauthorized("Account no longer exists")
    request.state.ea_account_id = account.id
    return account


def require_matching_account(account_id: str, account: BrokerAccount) -> None:
    """When a request body/query names an account, it must be the authenticated one."""
    if account_id and account_id != account.id:
        raise Unauthorized("Account mismatch")


async def get_limiter(request: Request) -> RateLimiter:
    limiter: RateLimiter | None = getattr(request.app.state, "rate_limiter", None)
    if limiter is None:
        from app.core.rate_limit import InMemoryRateLimiter

        limiter = InMemoryRateLimiter()
        request.app.state.rate_limiter = limiter
    return limiter


async def enforce_rate_limit(
    request: Request,
    limiter: Annotated[RateLimiter, Depends(get_limiter)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> None:
    ip = _client_ip(request)
    try:
        ipaddress.ip_address(ip)
    except ValueError:
        ip = "unknown"
    remaining, limit = await limiter.hit(f"ip:{ip}", settings.rate_limit_per_minute, 60)
    request.state.rate_remaining = remaining
    request.state.rate_limit = limit


async def enforce_auth_rate_limit(
    request: Request,
    limiter: Annotated[RateLimiter, Depends(get_limiter)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> None:
    ip = _client_ip(request)
    try:
        ipaddress.ip_address(ip)
    except ValueError:
        ip = "unknown"
    remaining, limit = await limiter.hit(f"auth:{ip}", settings.auth_rate_limit_per_minute, 60)
    request.state.rate_remaining = remaining
    request.state.rate_limit = limit


__all__ = [
    "get_current_account",
    "get_ea_account",
    "require_matching_account",
    "enforce_rate_limit",
    "enforce_auth_rate_limit",
    "get_limiter",
    "_client_ip",
]
