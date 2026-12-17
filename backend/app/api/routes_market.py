"""Market data endpoints served from EA-synced candles (no fabricated prices)."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Query
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.dependencies import enforce_rate_limit, get_current_account
from app.core.utc import utcnow
from app.db.base import get_session
from app.db.models import BrokerAccount, SymbolInfo
from app.schemas.market import CandleOut, MarketOverview, SymbolInfoOut
from app.services import market_service

router = APIRouter(prefix="/market", tags=["market"])


async def _account_ids(session: AsyncSession, account: BrokerAccount, account_id: str | None) -> list[str]:
    if account_id:
        acct = await session.get(BrokerAccount, account_id)
        if acct is None or acct.id != account.id:
            return []
        return [acct.id]
    return list((await session.execute(select(BrokerAccount.id).where(BrokerAccount.id == account.id))).scalars().all())


@router.get("/symbols", response_model=MarketOverview, dependencies=[Depends(enforce_rate_limit)])
async def symbols(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    account_id: str | None = None,
) -> MarketOverview:
    ids = await _account_ids(session, account, account_id)
    return MarketOverview(symbols=await market_service.overview(session, ids), generated_at=utcnow())


@router.get("/candles", response_model=list[CandleOut], dependencies=[Depends(enforce_rate_limit)])
async def candles(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    symbol: str = Query(min_length=1, max_length=32),
    timeframe: str = Query(default="M15", max_length=8),
    limit: int = Query(default=200, ge=1, le=2000),
    account_id: str | None = None,
) -> list[CandleOut]:
    ids = await _account_ids(session, account, account_id)
    rows = await market_service.get_candles(session, ids, symbol, timeframe, limit)
    return [CandleOut.model_validate(r) for r in rows]


@router.get("/symbols/{symbol}/info", response_model=SymbolInfoOut, dependencies=[Depends(enforce_rate_limit)])
async def symbol_info(
    symbol: str,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    account_id: str | None = None,
) -> SymbolInfoOut:
    ids = await _account_ids(session, account, account_id)
    if not ids:
        from app.core.errors import NotFound

        raise NotFound("Symbol not found")
    row = await session.scalar(
        select(SymbolInfo)
        .where(SymbolInfo.account_id.in_(ids), SymbolInfo.symbol == symbol.upper())
        .order_by(SymbolInfo.updated_at.desc())
    )
    if row is None:
        from app.core.errors import NotFound

        raise NotFound("Symbol not found")
    return SymbolInfoOut.model_validate(row)
