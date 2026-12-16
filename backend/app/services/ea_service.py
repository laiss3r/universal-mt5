"""Expert Advisor protocol: authentication, heartbeats, position/deal synchronisation."""

from __future__ import annotations

from datetime import timedelta
from typing import Any

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import Unauthorized
from app.core.security import constant_time_equals, create_ea_token, hash_ea_secret
from app.core.utc import utcnow
from app.db.models import BrokerAccount, Deal, EaSession, EquitySnapshot, Position, TradingCommand
from app.schemas.ea import (
    EaAuthRequest,
    EaAuthResponse,
    EaDeal,
    EaHeartbeatRequest,
    EaHeartbeatResponse,
    EaPosition,
)
from app.services import market_service
from app.services.risk_service import account_day_key, profile_to_dict


async def authenticate(
    session: AsyncSession, req: EaAuthRequest, settings: Settings, *, ip: str
) -> tuple[EaAuthResponse, str]:
    account = await session.get(BrokerAccount, req.account_id)
    if account is None:
        raise Unauthorized("Invalid account id or API secret")
    if not constant_time_equals(account.ea_secret_hash, hash_ea_secret(req.api_secret)):
        raise Unauthorized("Invalid account id or API secret")
    if account.account_login and account.account_login != 0:
        pass  # login is informational; the secret is the credential
    session.add(
        EaSession(
            account_id=account.id, ip=ip[:64], terminal=req.terminal[:200], client_version=req.client_version[:32]
        )
    )
    account.status = "online"
    account.last_heartbeat_at = utcnow()
    account.last_error = ""
    await session.flush()
    resp = EaAuthResponse(
        token=create_ea_token(account.id, settings),
        expires_in=settings.ea_token_ttl_minutes * 60,
        account_login=account.account_login,
        server=account.server,
        account_currency=account.currency,
        poll_interval_ms=settings.ea_poll_interval_ms,
        sync_interval_seconds=settings.ea_sync_interval_seconds,
    )
    return resp, account.user_id


async def heartbeat(
    session: AsyncSession, account: BrokerAccount, req: EaHeartbeatRequest, settings: Settings
) -> EaHeartbeatResponse:
    from app.services.account_service import get_profile

    now = utcnow()
    account.status = "online"
    account.last_heartbeat_at = now
    account.last_error = ""
    account.currency = req.currency or account.currency
    account.leverage = req.leverage or account.leverage
    account.balance = req.balance
    account.equity = req.equity
    account.margin = req.margin
    account.free_margin = req.free_margin

    today = account_day_key(now)
    if account.day_start_date != today:
        # First heartbeat of a new UTC day: reset the daily anchor to the current equity.
        account.day_start_date = today
        account.day_start_equity = req.equity
    if req.equity > account.peak_equity or account.peak_equity <= 0:
        account.peak_equity = req.equity

    profile = await get_profile(session, account.id)

    # One equity snapshot per minute keeps the dashboard curve smooth and storage bounded.
    last = await session.scalar(
        select(EquitySnapshot.recorded_at)
        .where(EquitySnapshot.account_id == account.id)
        .order_by(EquitySnapshot.recorded_at.desc())
        .limit(1)
    )
    if last is None or (now - (last.replace(tzinfo=now.tzinfo) if last.tzinfo is None else last)) > timedelta(
        seconds=60
    ):
        session.add(
            EquitySnapshot(
                account_id=account.id,
                balance=req.balance,
                equity=req.equity,
                margin=req.margin,
                free_margin=req.free_margin,
            )
        )
        # Keep roughly 30 days of one-minute snapshots.
        await session.execute(
            EquitySnapshot.__table__.delete().where(
                EquitySnapshot.__table__.c.account_id == account.id,
                EquitySnapshot.__table__.c.recorded_at < now - timedelta(days=30),
            )
        )

    pending = int(
        await session.scalar(
            select(func.count())
            .select_from(TradingCommand)
            .where(TradingCommand.account_id == account.id, TradingCommand.status == "pending")
        )
        or 0
    )
    await session.flush()
    return EaHeartbeatResponse(
        server_time=now,
        pending_commands=pending,
        trading_enabled=account.trading_enabled,
        risk_limits={
            **profile_to_dict(profile),
            "account_currency": account.currency,
            "account_type": account.account_type,
        },
        config={
            "candle_symbols": (await market_service.required_candle_symbols(session, account.id))[0],
            "candle_timeframes": (await market_service.required_candle_symbols(session, account.id))[1],
            "candle_bars": settings.ea_candle_bars,
            "require_stop_loss": profile.require_stop_loss,
        },
    )


async def sync_positions(session: AsyncSession, account: BrokerAccount, positions: list[EaPosition]) -> dict[str, Any]:
    """Replace the account's position set with the EA's authoritative snapshot."""
    existing = {
        row.ticket: row
        for row in (await session.execute(select(Position).where(Position.account_id == account.id))).scalars().all()
    }
    seen: set[int] = set()
    for p in positions:
        seen.add(p.ticket)
        row = existing.get(p.ticket)
        if row is None:
            row = Position(account_id=account.id, ticket=p.ticket)
            session.add(row)
        row.symbol = p.symbol.upper()
        row.side = p.side
        row.volume = p.volume
        row.open_price = p.open_price
        row.current_price = p.current_price
        row.sl = p.sl
        row.tp = p.tp
        row.profit = p.profit
        row.swap = p.swap
        row.commission = p.commission
        row.magic = p.magic
        row.comment = p.comment[:120]
        row.opened_at = p.opened_at
    for ticket, row in existing.items():
        if ticket not in seen:
            await session.delete(row)
    await session.flush()
    return {"synced": len(positions), "removed": len(existing) - len(seen)}


async def sync_deals(session: AsyncSession, account: BrokerAccount, deals: list[EaDeal]) -> dict[str, int]:
    if not deals:
        return {"inserted": 0, "duplicates": 0}
    tickets = [d.deal_ticket for d in deals]
    existing = set(
        (
            await session.execute(
                select(Deal.deal_ticket).where(Deal.account_id == account.id, Deal.deal_ticket.in_(tickets))
            )
        )
        .scalars()
        .all()
    )
    inserted = 0
    for d in deals:
        if d.deal_ticket in existing:
            continue
        session.add(
            Deal(
                account_id=account.id,
                deal_ticket=d.deal_ticket,
                order_ticket=d.order_ticket,
                symbol=d.symbol.upper(),
                side=d.side,
                entry=d.entry,
                volume=d.volume,
                price=d.price,
                profit=d.profit,
                commission=d.commission,
                swap=d.swap,
                balance=d.balance,
                magic=d.magic,
                comment=d.comment[:120],
                reason=d.reason[:32],
                occurred_at=d.occurred_at,
            )
        )
        inserted += 1
    await session.flush()
    return {"inserted": inserted, "duplicates": len(deals) - inserted}


async def mark_stale_accounts_offline(session: AsyncSession, stale_after_seconds: int) -> int:
    cutoff = utcnow() - timedelta(seconds=stale_after_seconds)
    rows = (
        (
            await session.execute(
                select(BrokerAccount).where(BrokerAccount.status == "online", BrokerAccount.last_heartbeat_at < cutoff)
            )
        )
        .scalars()
        .all()
    )
    for account in rows:
        account.status = "offline"
    await session.flush()
    return len(rows)
