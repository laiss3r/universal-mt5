"""Local-first authentication: account pairing and secret-based tokens.

There is no cloud sign-up or email/password login. The app pairs a trading account (getting an opaque
id + secret to store on-device), then exchanges that locally-stored secret for a short-lived account
token — the same credential model as an MT5 terminal's locally-saved account login.
"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_auth_rate_limit, enforce_rate_limit, get_current_account
from app.db.base import get_session
from app.db.models import BrokerAccount
from app.schemas.accounts import AccountOut
from app.schemas.auth import AccountToken, PairRequest, PairResponse, TokenRequest
from app.services import account_service, audit, auth_service

router = APIRouter(prefix="/auth", tags=["auth"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


@router.post(
    "/pair",
    response_model=PairResponse,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(enforce_auth_rate_limit)],
)
async def pair(
    req: PairRequest,
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> PairResponse:
    """Create a relay channel for a trading account. Stores no login credentials — the MT5
    account number, password and server never leave the user's device."""
    resp = await auth_service.pair_account(session, req)
    await audit.record(
        session,
        action="account.pair",
        account_id=resp.account_id,
        resource_type="account",
        resource_id=resp.account_id,
        detail={"broker": req.broker, "account_type": req.account_type},
        ip=_ip(request),
    )
    await session.commit()
    return resp


@router.post("/token", response_model=AccountToken, dependencies=[Depends(enforce_auth_rate_limit)])
async def token(
    req: TokenRequest,
    request: Request,
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountToken:
    """Exchange the on-device pairing secret for a short-lived account token (the local 'login')."""
    tok = await auth_service.issue_account_token(session, req.account_id, req.api_secret, settings)
    await audit.record(
        session,
        action="auth.token",
        account_id=req.account_id,
        resource_type="account",
        resource_id=req.account_id,
        ip=_ip(request),
    )
    await session.commit()
    return tok


@router.get("/me", response_model=AccountOut, dependencies=[Depends(enforce_rate_limit)])
async def me(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AccountOut:
    return await account_service.to_out(session, account)
