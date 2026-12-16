"""Expert Advisor endpoints (authenticated with the per-account EA token)."""

from __future__ import annotations

from typing import Annotated, Any

from fastapi import APIRouter, Depends, Query, Request
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_auth_rate_limit, enforce_rate_limit, get_ea_account
from app.core.errors import NotFound
from app.db.base import get_session
from app.db.models import BrokerAccount, TradingCommand
from app.realtime import manager
from app.schemas.common import MessageOut
from app.schemas.ea import (
    EaAuthRequest,
    EaAuthResponse,
    EaCandlesSync,
    EaCommandOut,
    EaCommandResult,
    EaConfig,
    EaDealsSync,
    EaHeartbeatRequest,
    EaHeartbeatResponse,
    EaPositionsSync,
    EaSymbolsSync,
)
from app.services import audit, command_service, ea_service, market_service
from app.services.account_service import get_profile
from app.services.risk_service import profile_to_dict

router = APIRouter(prefix="/ea", tags=["ea"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


@router.post("/auth", response_model=EaAuthResponse, dependencies=[Depends(enforce_auth_rate_limit)])
async def auth(
    req: EaAuthRequest,
    request: Request,
    settings: Annotated[Settings, Depends(get_settings)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> EaAuthResponse:
    resp, user_id = await ea_service.authenticate(session, req, settings, ip=_ip(request))
    await audit.record(
        session,
        action="ea.auth",
        user_id=user_id,
        resource_type="account",
        resource_id=req.account_id,
        detail={"terminal": req.terminal, "version": req.client_version},
        ip=_ip(request),
    )
    await session.commit()
    return resp


@router.get("/config", response_model=EaConfig, dependencies=[Depends(enforce_rate_limit)])
async def config(
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> EaConfig:
    symbols, timeframes = await market_service.required_candle_symbols(session, account.id)
    profile = await get_profile(session, account.id)
    return EaConfig(
        candle_symbols=symbols,
        candle_timeframes=timeframes,
        candle_bars=settings.ea_candle_bars,
        poll_interval_ms=settings.ea_poll_interval_ms,
        sync_interval_seconds=settings.ea_sync_interval_seconds,
        risk_limits={
            **profile_to_dict(profile),
            "account_currency": account.currency,
            "account_type": account.account_type,
        },
    )


@router.post("/heartbeat", response_model=EaHeartbeatResponse, dependencies=[Depends(enforce_rate_limit)])
async def heartbeat(
    req: EaHeartbeatRequest,
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> EaHeartbeatResponse:
    account.last_error = (
        "" if req.trading_allowed_by_terminal else "Terminal does not allow algorithmic trading (AutoTrading disabled)"
    )
    resp = await ea_service.heartbeat(session, account, req, settings)
    await session.commit()
    await manager.publish(
        account.user_id,
        "account.updated",
        {
            "id": account.id,
            "status": account.status,
            "balance": account.balance,
            "equity": account.equity,
            "margin": account.margin,
            "free_margin": account.free_margin,
            "currency": account.currency,
            "trading_enabled": account.trading_enabled,
            "last_heartbeat_at": account.last_heartbeat_at,
        },
    )
    return resp


@router.get("/commands", response_model=list[EaCommandOut], dependencies=[Depends(enforce_rate_limit)])
async def pending_commands(
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    limit: int = Query(default=50, ge=1, le=200),
) -> list[EaCommandOut]:
    rows = await command_service.fetch_pending_for_ea(session, account.id, limit)
    await session.commit()
    return [EaCommandOut.model_validate(r) for r in rows]


@router.post("/commands/{command_id}/result", response_model=EaCommandOut, dependencies=[Depends(enforce_rate_limit)])
async def command_result(
    command_id: str,
    result: EaCommandResult,
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> EaCommandOut:
    cmd = await session.get(TradingCommand, command_id)
    if cmd is None or cmd.account_id != account.id:
        raise NotFound("Command not found")
    cmd = await command_service.apply_result(session, cmd, result)
    await audit.record(
        session,
        action="ea.command_result",
        user_id=cmd.user_id,
        resource_type="command",
        resource_id=cmd.id,
        detail={"status": cmd.status, "retcode": result.retcode},
    )
    await session.commit()
    await session.refresh(cmd)
    await manager.publish(
        cmd.user_id,
        "command.updated",
        {
            "id": cmd.id,
            "status": cmd.status,
            "action": cmd.action,
            "symbol": cmd.symbol,
            "side": cmd.side,
            "result": cmd.result,
            "reason": cmd.reason,
            "completed_at": cmd.completed_at,
        },
    )
    return EaCommandOut.model_validate(cmd)


@router.post("/positions", response_model=dict, dependencies=[Depends(enforce_rate_limit)])
async def sync_positions(
    payload: EaPositionsSync,
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> dict[str, Any]:
    result = await ea_service.sync_positions(session, account, payload.positions)
    await session.commit()
    await manager.publish(
        account.user_id, "positions.updated", {"account_id": account.id, "count": len(payload.positions)}
    )
    return result


@router.post("/deals", response_model=dict, dependencies=[Depends(enforce_rate_limit)])
async def sync_deals(
    payload: EaDealsSync,
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> dict[str, Any]:
    result = await ea_service.sync_deals(session, account, payload.deals)
    await session.commit()
    if result["inserted"]:
        await manager.publish(
            account.user_id, "history.updated", {"account_id": account.id, "inserted": result["inserted"]}
        )
    return result


@router.post("/candles", response_model=dict, dependencies=[Depends(enforce_rate_limit)])
async def sync_candles(
    payload: EaCandlesSync,
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> dict[str, Any]:
    inserted = await market_service.upsert_candles(session, account.id, payload)
    await session.commit()
    await manager.publish(
        account.user_id,
        "candles.updated",
        {
            "account_id": account.id,
            "symbol": payload.symbol.upper(),
            "timeframe": payload.timeframe.upper(),
            "inserted": inserted,
        },
    )
    return {"inserted": inserted, "received": len(payload.candles)}


@router.post("/symbols", response_model=dict, dependencies=[Depends(enforce_rate_limit)])
async def sync_symbols(
    payload: EaSymbolsSync,
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> dict[str, Any]:
    count = await market_service.upsert_symbols(session, account.id, payload.symbols)
    await session.commit()
    return {"upserted": count}


@router.post("/disconnect", response_model=MessageOut, dependencies=[Depends(enforce_rate_limit)])
async def disconnect(
    account: Annotated[BrokerAccount, Depends(get_ea_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> MessageOut:
    from app.core.utc import utcnow

    account.status = "offline"
    account.last_heartbeat_at = utcnow()
    await session.commit()
    await manager.publish(account.user_id, "account.updated", {"id": account.id, "status": "offline"})
    return MessageOut(message="Disconnected")
