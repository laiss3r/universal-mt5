"""Aggregated dashboard payload for the Android home screen."""

from __future__ import annotations

from datetime import timedelta
from typing import Any

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.utc import utcnow
from app.db.models import BrokerAccount, EquitySnapshot, Position, Strategy, TradingCommand
from app.schemas.accounts import AccountOut
from app.schemas.dashboard import DashboardSummary, EquityPoint, PositionSummary
from app.schemas.market import SymbolOut
from app.services import account_service, market_service
from app.services.risk_service import risk_status


async def build(session: AsyncSession, user, *, active_account_id: str | None = None) -> DashboardSummary:  # noqa: ANN001
    accounts = await account_service.list_accounts(session, user)
    account_ids = [a.id for a in accounts]
    active = next((a for a in accounts if a.id == (active_account_id or user.active_account_id)), None)
    if active is None and accounts:
        active = accounts[0]

    positions = []
    if active is not None:
        positions = (await session.execute(select(Position).where(Position.account_id == active.id))).scalars().all()
    floating = sum(p.profit + p.swap for p in positions)
    summary = PositionSummary(
        open_positions=len(positions),
        floating_pnl=round(floating, 2),
        buy_count=sum(1 for p in positions if p.side == "buy"),
        sell_count=sum(1 for p in positions if p.side == "sell"),
    )

    curve: list[EquityPoint] = []
    risk: dict[str, Any] | None = None
    if active is not None:
        since = utcnow() - timedelta(hours=24)
        snaps = (
            (
                await session.execute(
                    select(EquitySnapshot)
                    .where(EquitySnapshot.account_id == active.id, EquitySnapshot.recorded_at >= since)
                    .order_by(EquitySnapshot.recorded_at)
                )
            )
            .scalars()
            .all()
        )
        curve = [EquityPoint(time=s.recorded_at, balance=s.balance, equity=s.equity) for s in snaps]
        profile = await account_service.get_profile(session, active.id)
        orm_account = await session.get(BrokerAccount, active.id)
        if orm_account is not None:
            risk = risk_status(account=orm_account, profile=profile, open_positions=len(positions))

    active_strategies = (
        int(
            await session.scalar(
                select(func.count())
                .select_from(Strategy)
                .where(Strategy.account_id.in_(account_ids), Strategy.is_active.is_(True))
            )
            or 0
        )
        if account_ids
        else 0
    )
    recent = (
        (
            await session.execute(
                select(TradingCommand)
                .where(TradingCommand.user_id == user.id)
                .order_by(TradingCommand.created_at.desc())
                .limit(10)
            )
        )
        .scalars()
        .all()
    )
    market: list[SymbolOut] = await market_service.overview(session, account_ids) if account_ids else []

    return DashboardSummary(
        accounts=accounts,
        active_account=AccountOut.model_validate(active) if active else None,
        positions=summary,
        today_pnl=round(active.day_pnl if active else 0.0, 2),
        equity_curve=curve,
        active_strategies=active_strategies,
        recent_commands=[
            {
                "id": c.id,
                "action": c.action,
                "side": c.side,
                "symbol": c.symbol,
                "volume": c.volume,
                "status": c.status,
                "source": c.source,
                "reason": c.reason,
                "created_at": c.created_at,
            }
            for c in recent
        ],
        risk_status=risk,
        market=[m.model_dump() for m in market[:12]],
        generated_at=utcnow(),
    )
