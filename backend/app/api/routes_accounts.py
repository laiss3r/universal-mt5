"""Account management endpoints (local-first, account-scoped).

The authenticated token belongs to exactly one trading account, so every route acts on that account.
MT5 login credentials are never sent here — the app keeps them on-device.
"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.dependencies import enforce_rate_limit, get_current_account, require_matching_account
from app.db.base import get_session
from app.db.models import BrokerAccount, EaSession
from app.schemas.accounts import AccountOut, AccountUpdate, AccountWithSecret
from app.schemas.common import MessageOut
from app.services import account_service, audit

router = APIRouter(prefix="/accounts", tags=["accounts"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


@router.get("/me", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def get_me(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountOut:
    return await account_service.to_out(session, account)


@router.get("/{account_id}", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def get_account(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    account_id: str,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountOut:
    require_matching_account(account_id, account)
    return await account_service.to_out(session, account)


@router.patch("/{account_id}", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def update_account(
    req: AccountUpdate,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    account_id: str,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountOut:
    require_matching_account(account_id, account)
    account = await account_service.update_account(session, account, req)
    await audit.record(
        session,
        action="account.update",
        account_id=account.id,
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
    account_id: str,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> MessageOut:
    require_matching_account(account_id, account)
    await account_service.delete_account(session, account)
    await audit.record(
        session,
        action="account.delete",
        account_id=account.id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return MessageOut(message="Account deleted")


@router.post(
    "/{account_id}/rotate-secret", response_model=AccountWithSecret, dependencies=[Depends(enforce_rate_limit)]
)
async def rotate_secret(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    account_id: str,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountWithSecret:
    require_matching_account(account_id, account)
    secret = await account_service.rotate_secret(session, account)
    await audit.record(
        session,
        action="account.rotate_secret",
        account_id=account.id,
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
    account_id: str,
    session: Annotated[AsyncSession, Depends(get_session)],
    enabled: bool,
) -> AccountOut:
    require_matching_account(account_id, account)
    account = await account_service.set_trading_enabled(session, account, enabled)
    await audit.record(
        session,
        action="account.trading_enabled" if enabled else "account.trading_disabled",
        account_id=account.id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return await account_service.to_out(session, account)


@router.get("/{account_id}/sessions", dependencies=[Depends(enforce_rate_limit)])
async def list_ea_sessions(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    account_id: str,
    session: Annotated[AsyncSession, Depends(get_session)],
):
    require_matching_account(account_id, account)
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
