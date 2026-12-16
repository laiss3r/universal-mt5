"""FastAPI dependencies: current user, account ownership, rate limiting, audit."""

from __future__ import annotations

import ipaddress
from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.errors import Forbidden, Unauthorized, Validation
from app.core.rate_limit import RateLimiter
from app.core.security import TokenError, decode_token
from app.core.utc import utcnow
from app.db.base import get_session
from app.db.models import BrokerAccount, User

_bearer = HTTPBearer(auto_error=False, description="Bearer access token (user) or EA token")


def _client_ip(request: Request) -> str:
    forwarded = request.headers.get("x-forwarded-for")
    if forwarded:
        return forwarded.split(",")[0].strip()
    return request.client.host if request.client else "unknown"


async def get_current_user(
    request: Request,
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> User:
    if creds is None:
        raise Unauthorized("Missing bearer token")
    try:
        payload = decode_token(creds.credentials, settings, "access")
    except TokenError as exc:
        raise Unauthorized(str(exc)) from exc
    user = await session.get(User, payload["sub"])
    if user is None or not user.is_active:
        raise Unauthorized("User not found or disabled")
    request.state.user_id = user.id
    return user


async def get_current_account(
    account_id: str,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BrokerAccount:
    """Resolve an account id from the path and enforce ownership isolation."""
    account = await session.get(BrokerAccount, account_id)
    if account is None or account.user_id != user.id:
        # Same response for 'missing' and 'not yours' to avoid leaking ids.
        raise Forbidden("Account not found")
    return account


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


# EA authentication -------------------------------------------------------


async def get_ea_account(
    request: Request,
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BrokerAccount:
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


async def require_owner_of_account(
    account_id: str,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BrokerAccount:
    """Body/path parameter variant (used when account_id is a query or body field)."""
    if not account_id:
        raise Validation("account_id is required")
    account = await session.get(BrokerAccount, account_id)
    if account is None or account.user_id != user.id:
        raise Forbidden("Account not found")
    return account


__all__ = [
    "get_current_user",
    "get_current_account",
    "get_ea_account",
    "enforce_rate_limit",
    "enforce_auth_rate_limit",
    "require_owner_of_account",
    "utcnow",
    "select",
]
