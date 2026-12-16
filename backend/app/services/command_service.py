"""Trading commands: creation (through the risk engine), lifecycle, emergency stop."""

from __future__ import annotations

import secrets
from datetime import timedelta
from typing import Any

from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import Conflict, NotFound, RiskRejected, Validation
from app.core.utc import utcnow
from app.db.models import BrokerAccount, Position, RiskProfile, TradingCommand, User
from app.schemas.ea import EaCommandResult
from app.schemas.trading import OrderRequest
from app.services import market_service
from app.services.risk_service import RiskDecision, SymbolSpec, evaluate, profile_to_dict

TERMINAL_STATUSES = {"filled", "rejected", "error", "cancelled", "expired"}


def _new_client_order_id() -> str:
    return "umt5-" + secrets.token_hex(8)


async def _count_open(session: AsyncSession, account_id: str) -> int:
    return int(
        await session.scalar(select(func.count()).select_from(Position).where(Position.account_id == account_id)) or 0
    )


async def _spec_for(session: AsyncSession, account_id: str, symbol: str) -> SymbolSpec | None:
    return await market_service.get_symbol_spec(session, account_id, symbol)


async def _create(
    session: AsyncSession,
    *,
    account: BrokerAccount,
    profile: RiskProfile,
    action: str,
    side: str,
    symbol: str,
    volume: float | None,
    sl: float | None,
    tp: float | None,
    position_ticket: int,
    source: str,
    is_automated: bool,
    comment: str,
    client_order_id: str | None,
    settings: Settings,
    bypass_trading_disabled: bool = False,
) -> TradingCommand:
    if client_order_id:
        existing = await session.scalar(
            select(TradingCommand).where(
                TradingCommand.user_id == account.user_id, TradingCommand.client_order_id == client_order_id
            )
        )
        if existing is not None:
            same = (
                existing.account_id == account.id
                and existing.symbol == symbol.strip().upper()
                and existing.action == action
                and existing.side == side
                and existing.position_ticket == position_ticket
                and float(existing.sl or 0) == float(sl or 0)
                and float(existing.tp or 0) == float(tp or 0)
            )
            if not same:
                raise Conflict("client_order_id was already used for a different order")
            return existing
    else:
        client_order_id = _new_client_order_id()

    symbol_upper = symbol.strip().upper()
    spec = await _spec_for(session, account.id, symbol_upper) if action == "open" else None
    open_positions = await _count_open(session, account.id)
    decision: RiskDecision = evaluate(
        action=action,
        side=side,
        trading_enabled=account.trading_enabled,
        profile=profile_to_dict(profile),
        open_positions=open_positions,
        equity=account.equity,
        day_start_equity=account.day_start_equity,
        peak_equity=account.peak_equity,
        volume=volume,
        sl=sl or None,
        tp=tp or None,
        symbol_spec=spec,
        is_automated=is_automated,
        bypass_trading_disabled=bypass_trading_disabled,
    )
    if not decision.allowed:
        raise RiskRejected(
            "Order rejected by risk management: " + "; ".join(decision.messages),
            extra={"violations": decision.violations, "messages": decision.messages, "computed": decision.computed},
        )

    computed = decision.computed
    final_volume = float(computed.get("volume") or volume or 0.0)
    cmd = TradingCommand(
        user_id=account.user_id,
        account_id=account.id,
        client_order_id=client_order_id,
        action=action,
        side=side,
        symbol=symbol_upper,
        volume=final_volume,
        sl=float(sl) if sl else 0.0,
        tp=float(tp) if tp else 0.0,
        position_ticket=position_ticket,
        source=source,
        is_automated=is_automated,
        status="pending",
        risk_check=decision.to_dict(),
        expires_at=utcnow() + timedelta(seconds=settings.command_ttl_seconds),
    )
    if comment:
        cmd.reason = comment[:300]
    session.add(cmd)
    await session.flush()
    return cmd


async def create_order(
    session: AsyncSession,
    *,
    account: BrokerAccount,
    profile: RiskProfile,
    req: OrderRequest,
    settings: Settings,
    is_automated: bool = False,
    source: str = "manual",
) -> TradingCommand:
    if req.sl and req.tp and req.sl == req.tp:
        raise Validation("Stop loss and take profit cannot be identical")
    return await _create(
        session,
        account=account,
        profile=profile,
        action="open",
        side=req.side,
        symbol=req.symbol,
        volume=req.volume,
        sl=req.sl,
        tp=req.tp,
        position_ticket=0,
        source=source,
        is_automated=is_automated,
        comment=req.comment,
        client_order_id=req.client_order_id,
        settings=settings,
    )


async def close_position(
    session: AsyncSession,
    *,
    account: BrokerAccount,
    profile: RiskProfile,
    ticket: int,
    volume: float | None,
    settings: Settings,
    is_automated: bool = False,
    source: str = "manual",
    bypass_trading_disabled: bool = False,
    client_order_id: str | None = None,
) -> TradingCommand:
    position = await session.scalar(
        select(Position).where(Position.account_id == account.id, Position.ticket == ticket)
    )
    if position is None:
        raise NotFound("Position not found")
    if volume is None:
        volume = position.volume
    elif volume <= 0 or volume > position.volume + 1e-9:
        raise Validation("Close volume must be positive and not exceed the position volume")
    return await _create(
        session,
        account=account,
        profile=profile,
        action="close",
        side=position.side,
        symbol=position.symbol,
        volume=volume,
        sl=None,
        tp=None,
        position_ticket=ticket,
        source=source,
        is_automated=is_automated,
        comment="",
        client_order_id=client_order_id,
        settings=settings,
        bypass_trading_disabled=bypass_trading_disabled,
    )


async def modify_position(
    session: AsyncSession,
    *,
    account: BrokerAccount,
    profile: RiskProfile,
    ticket: int,
    sl: float | None,
    tp: float | None,
    settings: Settings,
    is_automated: bool = False,
    source: str = "manual",
) -> TradingCommand:
    position = await session.scalar(
        select(Position).where(Position.account_id == account.id, Position.ticket == ticket)
    )
    if position is None:
        raise NotFound("Position not found")
    if sl is None and tp is None:
        raise Validation("sl or tp is required")
    return await _create(
        session,
        account=account,
        profile=profile,
        action="modify",
        side=position.side,
        symbol=position.symbol,
        volume=position.volume,
        sl=sl,
        tp=tp,
        position_ticket=ticket,
        source=source,
        is_automated=is_automated,
        comment="",
        client_order_id=None,
        settings=settings,
        bypass_trading_disabled=True,
    )


async def cancel(session: AsyncSession, user: User, command_id: str) -> TradingCommand:
    cmd = await session.get(TradingCommand, command_id)
    if cmd is None or cmd.user_id != user.id:
        raise NotFound("Command not found")
    if cmd.status != "pending":
        raise Conflict(f"Only pending commands can be cancelled (status: {cmd.status})")
    cmd.status = "cancelled"
    cmd.completed_at = utcnow()
    cmd.reason = "cancelled by user"
    await session.flush()
    return cmd


async def emergency_stop(
    session: AsyncSession,
    *,
    user: User,
    settings: Settings,
    account_id: str | None = None,
    close_all: bool = False,
) -> dict[str, Any]:
    """Halt trading: disable new orders, cancel pending commands, optionally close every position."""
    query = select(BrokerAccount).where(BrokerAccount.user_id == user.id)
    if account_id:
        query = query.where(BrokerAccount.id == account_id)
    accounts = (await session.execute(query)).scalars().all()
    if account_id and not accounts:
        raise NotFound("Account not found")
    now = utcnow()
    cancelled = 0
    close_commands = 0
    for account in accounts:
        account.trading_enabled = False
        account.emergency_stopped_at = now
        result = await session.execute(
            update(TradingCommand)
            .where(
                TradingCommand.account_id == account.id,
                TradingCommand.status == "pending",
                TradingCommand.source != "emergency_close",
            )
            .values(status="cancelled", completed_at=now, reason="emergency stop")
        )
        cancelled += int(result.rowcount or 0)
        if close_all:
            positions = (
                (await session.execute(select(Position).where(Position.account_id == account.id))).scalars().all()
            )
            profile = await session.scalar(select(RiskProfile).where(RiskProfile.account_id == account.id))
            if profile is None:
                profile = RiskProfile(account_id=account.id)
                session.add(profile)
                await session.flush()
            for pos in positions:
                await _create(
                    session,
                    account=account,
                    profile=profile,
                    action="close",
                    side=pos.side,
                    symbol=pos.symbol,
                    volume=pos.volume,
                    sl=None,
                    tp=None,
                    position_ticket=pos.ticket,
                    source="emergency_close",
                    is_automated=True,
                    comment="emergency stop",
                    client_order_id=None,
                    settings=settings,
                    bypass_trading_disabled=True,
                )
                close_commands += 1
    await session.flush()
    return {
        "accounts": [a.id for a in accounts],
        "trading_enabled": False,
        "cancelled_commands": cancelled,
        "close_commands": close_commands,
        "close_all": close_all,
        "at": now.isoformat(),
    }


async def resume_trading(session: AsyncSession, account: BrokerAccount) -> BrokerAccount:
    account.trading_enabled = True
    account.emergency_stopped_at = None
    await session.flush()
    return account


async def expire_stale(session: AsyncSession) -> int:
    now = utcnow()
    result = await session.execute(
        update(TradingCommand)
        .where(TradingCommand.status == "pending", TradingCommand.expires_at < now)
        .values(status="expired", completed_at=now, reason="expired before the EA executed it")
    )
    return int(result.rowcount or 0)


async def fetch_pending_for_ea(session: AsyncSession, account_id: str, limit: int = 50) -> list[TradingCommand]:
    """Hand pending commands to the EA and mark them dispatched (single delivery per poll)."""
    now = utcnow()
    await session.execute(
        update(TradingCommand)
        .where(
            TradingCommand.account_id == account_id, TradingCommand.status == "pending", TradingCommand.expires_at < now
        )
        .values(status="expired", completed_at=now, reason="expired before the EA executed it")
    )
    rows = (
        (
            await session.execute(
                select(TradingCommand)
                .where(TradingCommand.account_id == account_id, TradingCommand.status == "pending")
                .order_by(TradingCommand.created_at)
                .limit(limit)
                .with_for_update(skip_locked=True)
            )
        )
        .scalars()
        .all()
    )
    for cmd in rows:
        cmd.status = "dispatched"
        cmd.dispatched_at = now
    await session.flush()
    return list(rows)


async def requeue_dispatched(session: AsyncSession, older_than_seconds: int) -> int:
    """Safety net: commands dispatched but never acknowledged return to pending once (then expire)."""
    cutoff = utcnow() - timedelta(seconds=older_than_seconds)
    result = await session.execute(
        update(TradingCommand)
        .where(TradingCommand.status == "dispatched", TradingCommand.dispatched_at < cutoff)
        .values(status="pending", dispatched_at=None)
    )
    return int(result.rowcount or 0)


async def apply_result(session: AsyncSession, cmd: TradingCommand, result: EaCommandResult) -> TradingCommand:
    if cmd.status in TERMINAL_STATUSES:
        raise Conflict(f"Command already completed with status {cmd.status}")
    cmd.result = result.model_dump()
    cmd.completed_at = utcnow()
    cmd.status = result.status
    if result.message:
        cmd.reason = result.message[:300]
    await session.flush()
    return cmd


async def list_commands(
    session: AsyncSession, user: User, *, account_id: str | None, limit: int, offset: int, status: str | None
) -> tuple[list[TradingCommand], int]:
    query = select(TradingCommand).where(TradingCommand.user_id == user.id)
    count_query = select(func.count()).select_from(TradingCommand).where(TradingCommand.user_id == user.id)
    if account_id:
        query = query.where(TradingCommand.account_id == account_id)
        count_query = count_query.where(TradingCommand.account_id == account_id)
    if status:
        query = query.where(TradingCommand.status == status)
        count_query = count_query.where(TradingCommand.status == status)
    total = int(await session.scalar(count_query) or 0)
    rows = (
        (await session.execute(query.order_by(TradingCommand.created_at.desc()).offset(offset).limit(limit)))
        .scalars()
        .all()
    )
    return list(rows), total
