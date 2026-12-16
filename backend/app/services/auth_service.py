"""Registration, login, token refresh and logout."""

from __future__ import annotations

import hashlib
from datetime import timedelta

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import Conflict, Forbidden, Unauthorized, Validation
from app.core.security import (
    create_access_token,
    generate_refresh_token,
    hash_password,
    validate_password_strength,
    verify_password,
)
from app.core.utc import ensure_utc, utcnow
from app.db.models import RefreshToken, User
from app.schemas.auth import LoginRequest, RegisterRequest, TokenPair, UserOut


async def _issue_tokens(session: AsyncSession, user: User, settings: Settings, ip: str, user_agent: str) -> TokenPair:
    raw_refresh, refresh_hash = generate_refresh_token()
    session.add(
        RefreshToken(
            user_id=user.id,
            token_hash=refresh_hash,
            expires_at=utcnow() + timedelta(days=settings.refresh_token_ttl_days),
            ip=ip[:64],
            user_agent=user_agent[:256],
        )
    )
    await session.flush()
    return TokenPair(
        access_token=create_access_token(user.id, settings),
        refresh_token=raw_refresh,
        expires_in=settings.access_token_ttl_minutes * 60,
        user=UserOut.model_validate(user),
    )


async def register(
    session: AsyncSession, req: RegisterRequest, settings: Settings, *, ip: str, user_agent: str
) -> TokenPair:
    if not settings.allow_registration:
        raise Forbidden("Registration is disabled")
    problem = validate_password_strength(req.password)
    if problem:
        raise Validation(problem)
    email = req.email.lower().strip()
    existing = await session.scalar(select(User).where(func.lower(User.email) == email))
    if existing is not None:
        raise Conflict("An account with this email already exists")
    user = User(email=email, password_hash=hash_password(req.password), display_name=req.display_name.strip())
    session.add(user)
    await session.flush()
    return await _issue_tokens(session, user, settings, ip, user_agent)


async def login(session: AsyncSession, req: LoginRequest, settings: Settings, *, ip: str, user_agent: str) -> TokenPair:
    email = req.email.lower().strip()
    user = await session.scalar(select(User).where(func.lower(User.email) == email))
    if user is None or not verify_password(user.password_hash, req.password):
        raise Unauthorized("Invalid email or password")
    if not user.is_active:
        raise Unauthorized("Account is disabled")
    return await _issue_tokens(session, user, settings, ip, user_agent)


async def refresh(session: AsyncSession, raw_token: str, settings: Settings) -> TokenPair:
    token_hash = hashlib.sha256(raw_token.encode("utf-8")).hexdigest()
    token = await session.scalar(select(RefreshToken).where(RefreshToken.token_hash == token_hash))
    expires_at = ensure_utc(token.expires_at) if token is not None else None
    if token is None or token.revoked_at is not None or expires_at is None or expires_at <= utcnow():
        raise Unauthorized("Refresh token is invalid or expired")
    # Rotate: the presented token can never be reused.
    token.revoked_at = utcnow()
    user = await session.get(User, token.user_id)
    if user is None or not user.is_active:
        raise Unauthorized("User not found or disabled")
    return await _issue_tokens(session, user, settings, token.ip, token.user_agent)


async def logout(session: AsyncSession, user: User, raw_token: str | None) -> int:
    """Revoke one refresh token (or all of the user's tokens when none is given)."""
    now = utcnow()
    if raw_token:
        token_hash = hashlib.sha256(raw_token.encode("utf-8")).hexdigest()
        token = await session.scalar(
            select(RefreshToken).where(RefreshToken.token_hash == token_hash, RefreshToken.user_id == user.id)
        )
        if token and token.revoked_at is None:
            token.revoked_at = now
            await session.flush()
            return 1
        return 0
    result = await session.execute(
        RefreshToken.__table__.update()
        .where(RefreshToken.__table__.c.user_id == user.id, RefreshToken.__table__.c.revoked_at.is_(None))
        .values(revoked_at=now)
    )
    return int(result.rowcount or 0)


async def revoke_all_for_user(session: AsyncSession, user_id: str) -> int:
    result = await session.execute(
        RefreshToken.__table__.update()
        .where(RefreshToken.__table__.c.user_id == user_id, RefreshToken.__table__.c.revoked_at.is_(None))
        .values(revoked_at=utcnow())
    )
    return int(result.rowcount or 0)
