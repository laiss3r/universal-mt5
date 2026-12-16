"""Broker account endpoints (multi-broker, per-user isolation)."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_rate_limit, get_current_account, get_current_user
from app.core.errors import NotFound
from app.db.base import get_session
from app.db.models import BrokerAccount, EaSession, User
from app.schemas.accounts import AccountCreate, AccountOut, AccountUpdate, AccountWithSecret
from app.schemas.common import MessageOut
from app.services import account_service, audit

router = APIRouter(prefix="/accounts", tags=["accounts"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


@router.get("", response_model=list[AccountOut], dependencies=[Depends(enforce_rate_limit)])
async def list_accounts(
    user: Annotated[User, Depends(get_current_user)], session: Annotated[AsyncSession, Depends(get_session)]
):
    return await account_service.list_accounts(session, user)


@router.post(
    "",
    response_model=AccountWithSecret,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(enforce_rate_limit)],
)
async def create_account(
    req: AccountCreate,
    request: Request,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountWithSecret:
    account, secret = await account_service.create_account(session, user, req)
    await audit.record(
        session,
        action="account.create",
        user_id=user.id,
        resource_type="account",
        resource_id=account.id,
        detail=audit.redact(
            {
                "broker": account.broker,
                "login": account.account_login,
                "server": account.server,
                "type": account.account_type,
            }
        ),
        ip=_ip(request),
    )
    await session.commit()
    return await account_service.to_out(session, account, with_secret=secret)  # type: ignore[return-value]


@router.get("/{account_id}", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def get_account(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
):
    return await account_service.to_out(session, account)


@router.patch("/{account_id}", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def update_account(
    req: AccountUpdate,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountOut:
    account = await account_service.update_account(session, account, req)
    await audit.record(
        session,
        action="account.update",
        user_id=account.user_id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(account)
    return await account_service.to_out(session, account)


@router.delete("/{account_id}", response_model=MessageOut, dependencies=[Depends(enforce_rate_limit)])
async def delete_account(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> MessageOut:
    await account_service.delete_account(session, user, account)
    await audit.record(
        session,
        action="account.delete",
        user_id=user.id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return MessageOut(message="Account deleted")


@router.post("/{account_id}/activate", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def activate_account(
    account_id: str,
    request: Request,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountOut:
    account = await account_service.activate(session, user, account_id)
    await audit.record(
        session,
        action="account.activate",
        user_id=user.id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return await account_service.to_out(session, account)


@router.post(
    "/{account_id}/rotate-secret", response_model=AccountWithSecret, dependencies=[Depends(enforce_rate_limit)]
)
async def rotate_secret(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountWithSecret:
    secret = await account_service.rotate_secret(session, account)
    await audit.record(
        session,
        action="account.rotate_secret",
        user_id=account.user_id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return await account_service.to_out(session, account, with_secret=secret)  # type: ignore[return-value]


@router.post("/{account_id}/trading/{enabled}", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def set_trading(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    enabled: bool,
) -> AccountOut:
    account = await account_service.set_trading_enabled(session, account, enabled)
    await audit.record(
        session,
        action="account.trading_enabled" if enabled else "account.trading_disabled",
        user_id=account.user_id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return await account_service.to_out(session, account)


@router.get("/{account_id}/sessions", dependencies=[Depends(enforce_rate_limit)])
async def list_ea_sessions(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
):
    rows = (
        (
            await session.execute(
                select(EaSession)
                .where(EaSession.account_id == account.id)
                .order_by(EaSession.connected_at.desc())
                .limit(20)
            )
        )
        .scalars()
        .all()
    )
    return [
        {
            "id": r.id,
            "ip": r.ip,
            "terminal": r.terminal,
            "client_version": r.client_version,
            "connected_at": r.connected_at,
            "last_seen_at": r.last_seen_at,
        }
        for r in rows
    ]


__all__ = ["router", "NotFound", "Settings", "get_settings"]
