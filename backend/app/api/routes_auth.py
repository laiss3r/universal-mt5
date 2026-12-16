"""Authentication endpoints: register, login, refresh, logout, me."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_auth_rate_limit, enforce_rate_limit, get_current_user
from app.core.errors import NotFound
from app.db.base import get_session
from app.db.models import User
from app.schemas.auth import LoginRequest, LogoutRequest, RefreshRequest, RegisterRequest, TokenPair, UserOut
from app.schemas.common import MessageOut
from app.services import audit, auth_service

router = APIRouter(prefix="/auth", tags=["auth"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


@router.post(
    "/register",
    response_model=TokenPair,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(enforce_auth_rate_limit)],
)
async def register(
    req: RegisterRequest,
    request: Request,
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> TokenPair:
    tokens = await auth_service.register(
        session, req, settings, ip=_ip(request), user_agent=request.headers.get("user-agent", "")
    )
    await audit.record(session, action="auth.register", user_id=tokens.user.id, ip=_ip(request))
    await session.commit()
    return tokens


@router.post("/login", response_model=TokenPair, dependencies=[Depends(enforce_auth_rate_limit)])
async def login(
    req: LoginRequest,
    request: Request,
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> TokenPair:
    tokens = await auth_service.login(
        session, req, settings, ip=_ip(request), user_agent=request.headers.get("user-agent", "")
    )
    await audit.record(session, action="auth.login", user_id=tokens.user.id, ip=_ip(request))
    await session.commit()
    return tokens


@router.post("/refresh", response_model=TokenPair, dependencies=[Depends(enforce_auth_rate_limit)])
async def refresh(
    req: RefreshRequest,
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> TokenPair:
    tokens = await auth_service.refresh(session, req.refresh_token, settings)
    await audit.record(session, action="auth.refresh", user_id=tokens.user.id)
    await session.commit()
    return tokens


@router.post("/logout", response_model=MessageOut, dependencies=[Depends(enforce_rate_limit)])
async def logout(
    request: Request,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
    body: LogoutRequest | None = None,
) -> MessageOut:
    revoked = await auth_service.logout(session, user, body.refresh_token if body else None)
    await audit.record(session, action="auth.logout", user_id=user.id, ip=_ip(request), detail={"revoked": revoked})
    await session.commit()
    return MessageOut(message="Logged out", details={"revoked_tokens": revoked})


@router.get("/me", response_model=UserOut, dependencies=[Depends(enforce_rate_limit)])
async def me(user: Annotated[User, Depends(get_current_user)]) -> UserOut:
    return UserOut.model_validate(user)


@router.put("/me", response_model=UserOut, dependencies=[Depends(enforce_rate_limit)])
async def update_me(
    patch: dict,
    request: Request,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> UserOut:
    if "display_name" in patch:
        name = str(patch["display_name"]).strip()
        if 2 <= len(name) <= 80:
            user.display_name = name
    if "preferences" in patch and isinstance(patch["preferences"], dict):
        user.preferences = {**(user.preferences or {}), **patch["preferences"]}
    await audit.record(session, action="user.update", user_id=user.id, ip=_ip(request))
    await session.commit()
    await session.refresh(user)
    return UserOut.model_validate(user)


@router.get("/sessions", dependencies=[Depends(enforce_rate_limit)])
async def list_sessions(
    user: Annotated[User, Depends(get_current_user)], session: Annotated[AsyncSession, Depends(get_session)]
):
    from sqlalchemy import select

    from app.db.models import RefreshToken

    rows = (
        (
            await session.execute(
                select(RefreshToken)
                .where(RefreshToken.user_id == user.id, RefreshToken.revoked_at.is_(None))
                .order_by(RefreshToken.created_at.desc())
            )
        )
        .scalars()
        .all()
    )
    return [
        {"id": r.id, "created_at": r.created_at, "expires_at": r.expires_at, "ip": r.ip, "user_agent": r.user_agent}
        for r in rows
    ]


@router.delete("/sessions/{session_id}", response_model=MessageOut, dependencies=[Depends(enforce_rate_limit)])
async def revoke_session(
    session_id: str,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> MessageOut:
    from sqlalchemy import select

    from app.core.utc import utcnow
    from app.db.models import RefreshToken

    row = await session.scalar(
        select(RefreshToken).where(RefreshToken.id == session_id, RefreshToken.user_id == user.id)
    )
    if row is None:
        raise NotFound("Session not found")
    row.revoked_at = utcnow()
    await audit.record(
        session, action="auth.revoke_session", user_id=user.id, resource_type="session", resource_id=session_id
    )
    await session.commit()
    return MessageOut(message="Session revoked")
