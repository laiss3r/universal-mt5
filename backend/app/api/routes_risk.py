"""Risk profile management and live risk status."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.dependencies import enforce_rate_limit, get_current_account, get_current_user
from app.db.base import get_session
from app.db.models import BrokerAccount, Position, User
from app.schemas.common import MessageOut
from app.schemas.risk import RiskProfileIn, RiskProfileOut, RiskStatus
from app.services import account_service, audit
from app.services.risk_service import risk_status

router = APIRouter(prefix="/risk", tags=["risk"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


async def _open_count(session: AsyncSession, account_id: str) -> int:
    return int(
        await session.scalar(select(func.count()).select_from(Position).where(Position.account_id == account_id)) or 0
    )


@router.get("/{account_id}", response_model=RiskProfileOut, dependencies=[Depends(enforce_rate_limit)])
async def get_profile(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> RiskProfileOut:
    profile = await account_service.get_profile(session, account.id)
    return RiskProfileOut.model_validate(profile)


@router.put("/{account_id}", response_model=RiskProfileOut, dependencies=[Depends(enforce_rate_limit)])
async def update_profile(
    req: RiskProfileIn,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> RiskProfileOut:
    if req.max_lot < req.min_lot:
        from app.core.errors import Validation

        raise Validation("max_lot must be greater than or equal to min_lot")
    if req.fixed_lot < req.min_lot or req.fixed_lot > req.max_lot:
        from app.core.errors import Validation

        raise Validation("fixed_lot must be within [min_lot, max_lot]")
    profile = await account_service.get_profile(session, account.id)
    for key, value in req.model_dump().items():
        setattr(profile, key, value)
    profile.schedule = [w.model_dump() for w in req.schedule]
    await session.flush()
    await audit.record(
        session,
        action="risk.update",
        user_id=account.user_id,
        resource_type="risk_profile",
        resource_id=profile.id,
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(profile)
    return RiskProfileOut.model_validate(profile)


@router.get("/{account_id}/status", response_model=RiskStatus, dependencies=[Depends(enforce_rate_limit)])
async def status(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> RiskStatus:
    profile = await account_service.get_profile(session, account.id)
    data = risk_status(account=account, profile=profile, open_positions=await _open_count(session, account.id))
    return RiskStatus(**data)


@router.post("/{account_id}/resume", response_model=MessageOut, dependencies=[Depends(enforce_rate_limit)])
async def resume(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> MessageOut:
    from app.services import command_service

    await command_service.resume_trading(session, account)
    await audit.record(
        session,
        action="risk.resume_trading",
        user_id=account.user_id,
        resource_type="account",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return MessageOut(message="Trading resumed")


@router.get("", dependencies=[Depends(enforce_rate_limit)])
async def all_profiles(
    user: Annotated[User, Depends(get_current_user)], session: Annotated[AsyncSession, Depends(get_session)]
):
    ids = list(
        (await session.execute(select(BrokerAccount.id).where(BrokerAccount.user_id == user.id))).scalars().all()
    )
    if not ids:
        return []
    from app.db.models import RiskProfile

    rows = (await session.execute(select(RiskProfile).where(RiskProfile.account_id.in_(ids)))).scalars().all()
    return [RiskProfileOut.model_validate(r) for r in rows]
