"""Manual trading, positions, history, commands and the emergency stop."""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Query, Request, status
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_rate_limit, get_current_account, require_matching_account
from app.core.errors import NotFound, RiskRejected
from app.core.utc import ensure_utc
from app.db.base import get_session
from app.db.models import BrokerAccount, Deal, Position, TradingCommand
from app.realtime import manager
from app.schemas.trading import (
    ClosePositionRequest,
    CommandOut,
    DealOut,
    EmergencyStopRequest,
    HistorySummary,
    ModifyPositionRequest,
    OrderRequest,
    PositionOut,
)
from app.services import account_service, audit, command_service

router = APIRouter(prefix="/trading", tags=["trading"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


def _position_out(p: Position) -> PositionOut:
    return PositionOut(
        id=p.id,
        account_id=p.account_id,
        ticket=p.ticket,
        symbol=p.symbol,
        side=p.side,
        volume=p.volume,
        open_price=p.open_price,
        current_price=p.current_price,
        sl=p.sl,
        tp=p.tp,
        profit=p.profit,
        swap=p.swap,
        commission=p.commission,
        net_profit=round(p.profit + p.swap + p.commission, 2),
        magic=p.magic,
        comment=p.comment,
        opened_at=ensure_utc(p.opened_at) or datetime.now(UTC),
        updated_at=ensure_utc(p.updated_at) or datetime.now(UTC),
    )


def _deal_out(d: Deal) -> DealOut:
    return DealOut(
        id=d.id,
        account_id=d.account_id,
        deal_ticket=d.deal_ticket,
        order_ticket=d.order_ticket,
        symbol=d.symbol,
        side=d.side,
        entry=d.entry,
        volume=d.volume,
        price=d.price,
        profit=d.profit,
        commission=d.commission,
        swap=d.swap,
        balance=d.balance,
        net_profit=round(d.profit + d.swap + d.commission, 2),
        magic=d.magic,
        comment=d.comment,
        reason=d.reason,
        occurred_at=ensure_utc(d.occurred_at) or datetime.now(UTC),
    )


async def _load_account(session: AsyncSession, account: BrokerAccount, account_id: str) -> BrokerAccount:
    require_matching_account(account_id, account)
    return account


# ---------------------------------------------------------------- orders
@router.post(
    "/orders",
    response_model=CommandOut,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(enforce_rate_limit)],
)
async def place_order(
    req: OrderRequest,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> Any:
    account = await _load_account(session, account, req.account_id)
    profile = await account_service.get_profile(session, account.id)
    if account.status != "online":
        raise RiskRejected(
            "Account is not connected (no EA heartbeat). Orders can only be queued for connected accounts.",
            code="account_offline",
        )
    try:
        cmd = await command_service.create_order(session, account=account, profile=profile, req=req, settings=settings)
    except RiskRejected as exc:
        await audit.record(
            session,
            action="order.rejected",
            account_id=account.id,
            resource_type="account",
            resource_id=account.id,
            detail=audit.redact({"symbol": req.symbol, "side": req.side, "violations": exc.extra.get("violations")}),
            ip=_ip(request),
        )
        await session.commit()
        raise
    await audit.record(
        session,
        action="order.create",
        account_id=account.id,
        resource_type="command",
        resource_id=cmd.id,
        detail=audit.redact({"symbol": cmd.symbol, "side": cmd.side, "volume": cmd.volume, "sl": cmd.sl, "tp": cmd.tp}),
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(cmd)
    await manager.publish(account.id, "command.updated", CommandOut.model_validate(cmd).model_dump(mode="json"))
    return CommandOut.model_validate(cmd)


@router.post(
    "/positions/close",
    response_model=CommandOut,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(enforce_rate_limit)],
)
async def close_position(
    req: ClosePositionRequest,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> Any:
    account = await _load_account(session, account, req.account_id)
    profile = await account_service.get_profile(session, account.id)
    cmd = await command_service.close_position(
        session,
        account=account,
        profile=profile,
        ticket=req.ticket,
        volume=req.volume,
        settings=settings,
        client_order_id=req.client_order_id,
    )
    await audit.record(
        session,
        action="position.close",
        account_id=account.id,
        resource_type="command",
        resource_id=cmd.id,
        detail={"ticket": req.ticket},
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(cmd)
    await manager.publish(account.id, "command.updated", CommandOut.model_validate(cmd).model_dump(mode="json"))
    return CommandOut.model_validate(cmd)


@router.patch("/positions/{ticket}", response_model=CommandOut, dependencies=[Depends(enforce_rate_limit)])
async def modify_position(
    ticket: int,
    req: ModifyPositionRequest,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> Any:
    account = await _load_account(session, account, req.account_id)
    profile = await account_service.get_profile(session, account.id)
    cmd = await command_service.modify_position(
        session, account=account, profile=profile, ticket=ticket, sl=req.sl, tp=req.tp, settings=settings
    )
    await audit.record(
        session,
        action="position.modify",
        account_id=account.id,
        resource_type="command",
        resource_id=cmd.id,
        detail={"ticket": ticket, "sl": req.sl, "tp": req.tp},
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(cmd)
    await manager.publish(account.id, "command.updated", CommandOut.model_validate(cmd).model_dump(mode="json"))
    return CommandOut.model_validate(cmd)


@router.post("/emergency-stop", response_model=dict, dependencies=[Depends(enforce_rate_limit)])
async def emergency_stop(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
    req: EmergencyStopRequest | None = None,
) -> dict:
    req = req or EmergencyStopRequest()
    result = await command_service.emergency_stop(
        session, account=account, settings=settings, account_id=req.account_id, close_all=req.close_all
    )
    await audit.record(
        session, action="trading.emergency_stop", account_id=account.id, detail=audit.redact(result), ip=_ip(request)
    )
    await session.commit()
    await manager.publish(account.id, "account.updated", {"event": "emergency_stop", **result})
    return result


# ---------------------------------------------------------------- commands
@router.get("/commands", response_model=list[CommandOut], dependencies=[Depends(enforce_rate_limit)])
async def list_commands(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    status_filter: str | None = Query(default=None, alias="status"),
    limit: int = Query(default=50, ge=1, le=200),
    offset: int = Query(default=0, ge=0),
) -> list[CommandOut]:
    rows, _total = await command_service.list_commands(
        session, account, limit=limit, offset=offset, status=status_filter
    )
    return [CommandOut.model_validate(r) for r in rows]


@router.get("/commands/{command_id}", response_model=CommandOut, dependencies=[Depends(enforce_rate_limit)])
async def get_command(
    command_id: str,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
):
    cmd = await session.get(TradingCommand, command_id)
    if cmd is None or cmd.account_id != account.id:
        raise NotFound("Command not found")
    return CommandOut.model_validate(cmd)


@router.post("/commands/{command_id}/cancel", response_model=CommandOut, dependencies=[Depends(enforce_rate_limit)])
async def cancel_command(
    command_id: str,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> CommandOut:
    cmd = await command_service.cancel(session, account, command_id)
    await audit.record(
        session,
        action="command.cancel",
        account_id=account.id,
        resource_type="command",
        resource_id=cmd.id,
        ip=_ip(request),
    )
    await session.commit()
    await session.refresh(cmd)
    await manager.publish(account.id, "command.updated", CommandOut.model_validate(cmd).model_dump(mode="json"))
    return CommandOut.model_validate(cmd)


# ---------------------------------------------------------------- positions & history
@router.get("/positions", response_model=list[PositionOut], dependencies=[Depends(enforce_rate_limit)])
async def list_positions(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    account_id: str | None = None,
) -> list[PositionOut]:
    account_ids = (
        [account_id]
        if account_id
        else list(
            (await session.execute(select(BrokerAccount.id).where(BrokerAccount.id == account.id))).scalars().all()
        )
    )
    if not account_ids:
        return []
    owned = (
        (
            await session.execute(
                select(BrokerAccount.id).where(BrokerAccount.id.in_(account_ids), BrokerAccount.id == account.id)
            )
        )
        .scalars()
        .all()
    )
    if not owned:
        return []
    rows = (
        (
            await session.execute(
                select(Position).where(Position.account_id.in_(owned)).order_by(Position.opened_at.desc())
            )
        )
        .scalars()
        .all()
    )
    return [_position_out(p) for p in rows]


@router.get("/history", response_model=list[DealOut], dependencies=[Depends(enforce_rate_limit)])
async def history(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    account_id: str | None = None,
    symbol: str | None = None,
    limit: int = Query(default=100, ge=1, le=500),
) -> list[DealOut]:
    account_ids = (
        [account_id]
        if account_id
        else list(
            (await session.execute(select(BrokerAccount.id).where(BrokerAccount.id == account.id))).scalars().all()
        )
    )
    if not account_ids:
        return []
    owned = (
        (
            await session.execute(
                select(BrokerAccount.id).where(BrokerAccount.id.in_(account_ids), BrokerAccount.id == account.id)
            )
        )
        .scalars()
        .all()
    )
    if not owned:
        return []
    query = select(Deal).where(Deal.account_id.in_(owned))
    if symbol:
        query = query.where(Deal.symbol == symbol.upper())
    rows = (await session.execute(query.order_by(Deal.occurred_at.desc()).limit(limit))).scalars().all()
    return [_deal_out(d) for d in rows]


@router.get("/history/summary", response_model=HistorySummary, dependencies=[Depends(enforce_rate_limit)])
async def history_summary(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    account_id: str | None = None,
) -> HistorySummary:
    account_ids = (
        [account_id]
        if account_id
        else list(
            (await session.execute(select(BrokerAccount.id).where(BrokerAccount.id == account.id))).scalars().all()
        )
    )
    if not account_ids:
        return HistorySummary(
            total_deals=0,
            closed_trades=0,
            net_profit=0,
            gross_profit=0,
            gross_loss=0,
            win_rate=0,
            profit_factor=0,
            commission=0,
            swap=0,
        )
    owned = (
        (
            await session.execute(
                select(BrokerAccount.id).where(BrokerAccount.id.in_(account_ids), BrokerAccount.id == account.id)
            )
        )
        .scalars()
        .all()
    )
    if not owned:
        return HistorySummary(
            total_deals=0,
            closed_trades=0,
            net_profit=0,
            gross_profit=0,
            gross_loss=0,
            win_rate=0,
            profit_factor=0,
            commission=0,
            swap=0,
        )
    deals = (
        (await session.execute(select(Deal).where(Deal.account_id.in_(owned), Deal.entry.in_(("out", "inout")))))
        .scalars()
        .all()
    )
    total = int(await session.scalar(select(func.count()).select_from(Deal).where(Deal.account_id.in_(owned))) or 0)
    pnls = [d.profit + d.commission + d.swap for d in deals]
    gp = sum(p for p in pnls if p > 0)
    gl = sum(-p for p in pnls if p < 0)
    wins = sum(1 for p in pnls if p > 0)
    return HistorySummary(
        total_deals=total,
        closed_trades=len(pnls),
        net_profit=round(sum(pnls), 2),
        gross_profit=round(gp, 2),
        gross_loss=round(gl, 2),
        win_rate=round(wins / len(pnls) * 100.0, 1) if pnls else 0.0,
        profit_factor=round(gp / gl, 2) if gl > 0 else 0.0,
        commission=round(sum(d.commission for d in deals), 2),
        swap=round(sum(d.swap for d in deals), 2),
    )
