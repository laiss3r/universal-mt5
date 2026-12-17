"""Dashboard payload for the Android home screen (single, account-scoped)."""

from __future__ import annotations

from datetime import timedelta

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.utc import utcnow
from app.db.models import BrokerAccount, EquitySnapshot, Position, Strategy, TradingCommand
from app.schemas.dashboard import DashboardSummary, EquityPoint, PositionSummary
from app.schemas.market import SymbolOut
from app.services import account_service, market_service
from app.services.risk_service import risk_status


async def build(session: AsyncSession, account: BrokerAccount) -> DashboardSummary:
    out = await account_service.to_out(session, account)

    positions = (await session.execute(select(Position).where(Position.account_id == account.id))).scalars().all()
    floating = sum(p.profit + p.swap for p in positions)
    summary = PositionSummary(
        open_positions=len(positions),
        floating_pnl=round(floating, 2),
        buy_count=sum(1 for p in positions if p.side == "buy"),
        sell_count=sum(1 for p in positions if p.side == "sell"),
    )

    since = utcnow() - timedelta(hours=24)
    snaps = (
        (
            await session.execute(
                select(EquitySnapshot)
                .where(EquitySnapshot.account_id == account.id, EquitySnapshot.recorded_at >= since)
                .order_by(EquitySnapshot.recorded_at)
            )
        )
        .scalars()
        .all()
    )
    curve = [EquityPoint(time=s.recorded_at, balance=s.balance, equity=s.equity) for s in snaps]

    profile = await account_service.get_profile(session, account.id)
    risk = risk_status(account=account, profile=profile, open_positions=len(positions))

    active_strategies = int(
        await session.scalar(
            select(func.count())
            .select_from(Strategy)
            .where(Strategy.account_id == account.id, Strategy.is_active.is_(True))
        )
        or 0
    )
    recent = (
        (
            await session.execute(
                select(TradingCommand)
                .where(TradingCommand.account_id == account.id)
                .order_by(TradingCommand.created_at.desc())
                .limit(10)
            )
        )
        .scalars()
        .all()
    )
    market: list[SymbolOut] = await market_service.overview(session, [account.id])

    return DashboardSummary(
        accounts=[out],
        active_account=out,
        positions=summary,
        today_pnl=round(out.day_pnl, 2),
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
