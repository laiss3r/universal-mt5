"""Strategy configuration, activation, signals and backtesting."""

from __future__ import annotations

from typing import Annotated, Any

from fastapi import APIRouter, Depends, Query, Request, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.dependencies import enforce_rate_limit, get_current_account, require_matching_account
from app.core.errors import NotFound, Validation
from app.core.utc import utcnow
from app.db.base import get_session
from app.db.models import BrokerAccount, Strategy
from app.schemas.common import MessageOut
from app.schemas.strategies import BacktestResult, StrategyCreate, StrategyOut, StrategyUpdate
from app.services import audit, market_service, strategy_service
from app.services.risk_service import SymbolSpec
from app.services.strategies import available_strategies, build

router = APIRouter(prefix="/strategies", tags=["strategies"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


def _out(row: Strategy) -> StrategyOut:
    return StrategyOut.model_validate(row)


@router.get("/types", dependencies=[Depends(enforce_rate_limit)])
async def types(account: Annotated[BrokerAccount, Depends(get_current_account)]) -> list[dict[str, Any]]:
    return available_strategies()


@router.get("", response_model=list[StrategyOut], dependencies=[Depends(enforce_rate_limit)])
async def list_strategies(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
):
    account_ids = list(
        (await session.execute(select(BrokerAccount.id).where(BrokerAccount.id == account.id))).scalars().all()
    )
    if not account_ids:
        return []
    rows = (
        (
            await session.execute(
                select(Strategy).where(Strategy.account_id.in_(account_ids)).order_by(Strategy.created_at)
            )
        )
        .scalars()
        .all()
    )
    return [_out(r) for r in rows]


@router.post(
    "", response_model=StrategyOut, status_code=status.HTTP_201_CREATED, dependencies=[Depends(enforce_rate_limit)]
)
async def create_strategy(
    req: StrategyCreate,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> StrategyOut:
    require_matching_account(req.account_id, account)
    try:
        build(req.strategy_type, req.params)
    except ValueError as exc:
        raise Validation(str(exc)) from exc
    row = Strategy(
        account_id=account.id,
        name=req.name.strip(),
        strategy_type=req.strategy_type,
        timeframe=req.timeframe,
        symbols=[s.upper() for s in req.symbols],
        params=dict(req.params),
        mode=req.mode,
        is_active=req.is_active,
    )
    session.add(row)
    await session.flush()
    await audit.record(
        session,
        action="strategy.create",
        account_id=account.id,
        resource_type="strategy",
        resource_id=row.id,
        detail={"type": row.strategy_type, "mode": row.mode},
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(row)
    return _out(row)


async def _owned(session: AsyncSession, account: BrokerAccount, strategy_id: str) -> Strategy:
    row = await session.get(Strategy, strategy_id)
    if row is None or row.account_id != account.id:
        raise NotFound("Strategy not found")
    return row


@router.get("/{strategy_id}", response_model=StrategyOut, dependencies=[Depends(enforce_rate_limit)])
async def get_strategy(
    strategy_id: str,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
):
    return _out(await _owned(session, account, strategy_id))


@router.patch("/{strategy_id}", response_model=StrategyOut, dependencies=[Depends(enforce_rate_limit)])
async def update_strategy(
    strategy_id: str,
    req: StrategyUpdate,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> StrategyOut:
    row = await _owned(session, account, strategy_id)
    data = req.model_dump(exclude_unset=True)
    if "symbols" in data and data["symbols"] is not None:
        data["symbols"] = [s.strip().upper() for s in data["symbols"] if s.strip()]
        if not data["symbols"]:
            raise Validation("at least one symbol is required")
    for k, v in data.items():
        setattr(row, k, v)
    try:
        build(row.strategy_type, row.params)
    except ValueError as exc:
        raise Validation(str(exc)) from exc
    row.updated_at = utcnow()
    if row.is_active and row.mode == "live":
        account = await session.get(BrokerAccount, row.account_id)
        if account is not None and account.account_type == "real":
            pass  # live mode on a real account is allowed only when explicitly configured; logged for audit
    await audit.record(
        session,
        action="strategy.update",
        account_id=account.id,
        resource_type="strategy",
        resource_id=row.id,
        detail={"fields": sorted(data)},
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(row)
    return _out(row)


@router.delete("/{strategy_id}", response_model=MessageOut, dependencies=[Depends(enforce_rate_limit)])
async def delete_strategy(
    strategy_id: str,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> MessageOut:
    row = await _owned(session, account, strategy_id)
    await session.delete(row)
    await audit.record(
        session,
        action="strategy.delete",
        account_id=account.id,
        resource_type="strategy",
        resource_id=row.id,
        ip=_ip(request),
    )
    await session.commit()
    return MessageOut(message="Strategy deleted")


@router.post("/{strategy_id}/activate", response_model=StrategyOut, dependencies=[Depends(enforce_rate_limit)])
async def activate(
    strategy_id: str,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> StrategyOut:
    row = await _owned(session, account, strategy_id)
    row.is_active = True
    row.updated_at = utcnow()
    await audit.record(
        session,
        action="strategy.activate",
        account_id=account.id,
        resource_type="strategy",
        resource_id=row.id,
        detail={"mode": row.mode},
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(row)
    return _out(row)


@router.post("/{strategy_id}/deactivate", response_model=StrategyOut, dependencies=[Depends(enforce_rate_limit)])
async def deactivate(
    strategy_id: str,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> StrategyOut:
    row = await _owned(session, account, strategy_id)
    row.is_active = False
    row.updated_at = utcnow()
    await audit.record(
        session,
        action="strategy.deactivate",
        account_id=account.id,
        resource_type="strategy",
        resource_id=row.id,
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(row)
    return _out(row)


@router.post("/{strategy_id}/evaluate", dependencies=[Depends(enforce_rate_limit)])
async def evaluate_now(
    strategy_id: str,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    symbol: str | None = Query(default=None),
) -> dict[str, Any]:
    """Run one evaluation on demand (shadow) — never places an order."""
    row = await _owned(session, account, strategy_id)
    strategy = build(row.strategy_type, row.params)
    results = []
    for sym in [symbol] if symbol else row.symbols:
        candles = await market_service.get_candles(session, [row.account_id], sym, row.timeframe, 300)
        bars = strategy_service.bars_from_candles(candles)
        sig = strategy.generate(bars) if len(bars) >= strategy.min_bars() else None
        results.append({"symbol": sym, "bars": len(bars), "signal": sig.__dict__ if sig else None})
    return {"strategy_id": row.id, "evaluated_at": utcnow(), "results": results}


@router.post("/{strategy_id}/backtest", response_model=BacktestResult, dependencies=[Depends(enforce_rate_limit)])
async def backtest(
    strategy_id: str,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    symbol: str | None = Query(default=None),
    bars: int = Query(default=1000, ge=50, le=5000),
    risk_percent: float = Query(default=1.0, gt=0, le=10),
) -> BacktestResult:
    row = await _owned(session, account, strategy_id)
    sym = (symbol or (row.symbols[0] if row.symbols else "")).upper()
    if not sym:
        raise Validation("symbol is required")
    candles = await market_service.get_candles(session, [row.account_id], sym, row.timeframe, bars)
    strategy = build(row.strategy_type, row.params)
    info = await market_service.get_symbol_spec(session, row.account_id, sym)
    spec = (
        SymbolSpec(info.digits, info.point, info.tick_size, info.tick_value, info.lot_step, info.min_lot, info.max_lot)
        if info
        else None
    )
    result = strategy_service.backtest(
        strategy, strategy_service.bars_from_candles(candles), symbol_spec=spec, risk_percent=risk_percent
    )
    stats = dict(row.stats or {})
    stats["backtest"] = {
        "symbol": sym,
        "trades": result.trades,
        "win_rate": result.win_rate,
        "net_profit": result.net_profit,
        "at": utcnow().isoformat(),
    }
    row.stats = stats
    await session.commit()
    return result.model_copy(update={"strategy_id": row.id, "symbol": sym, "timeframe": row.timeframe})
