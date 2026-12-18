"""Autonomous bot control: configuration, START/STOP/PAUSE/RESUME, emergency stop, live status."""

from __future__ import annotations

from typing import Annotated, Any

from fastapi import APIRouter, Depends, Request
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_rate_limit, get_current_account
from app.core.errors import Validation
from app.db.base import get_session
from app.db.models import BotConfig, BrokerAccount, Position
from app.schemas.bot import BotConfigIn, BotStatus
from app.services import audit
from app.services.bot.context import build_context
from app.services.bot.engine import BotConfig as EngineConfig
from app.services.bot.engine import TradingBot, session_time_left_seconds

router = APIRouter(prefix="/bot", tags=["bot"])

_EMPTY_STATUS: dict[str, Any] = {
    "status": "stopped",
    "symbol": "",
    "strategy": "",
    "timeframe": "",
    "live_enabled": False,
    "started_at": None,
    "duration": "",
    "daily_profit_target": 0.0,
    "daily_realized": 0.0,
    "progress_percent": 0.0,
    "time_left_seconds": None,
    "lots_min": 0.0,
    "lots_max": 0.0,
    "stats": {},
}


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


def _bots(app) -> dict[str, TradingBot]:
    if not hasattr(app.state, "bots"):
        app.state.bots = {}
    return app.state.bots


def _session_factory(request: Request):
    return request.app.state.session_factory


async def _engine_config(session: AsyncSession, account_id: str) -> tuple[EngineConfig, bool]:
    row = await session.get(BotConfig, account_id)
    if row is None:
        return EngineConfig(), False
    data = dict(row.config or {})
    cfg = EngineConfig(**{k: v for k, v in data.items() if k in EngineConfig.__dataclass_fields__})
    return cfg, bool(row.live_enabled)


@router.get("/config", response_model=BotConfigIn, dependencies=[Depends(enforce_rate_limit)])
async def get_config(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BotConfigIn:
    cfg, live = await _engine_config(session, account.id)
    return BotConfigIn(
        **{k: getattr(cfg, k) for k in BotConfigIn.model_fields if k != "live_enabled"}, live_enabled=live
    )


@router.put("/config", response_model=BotConfigIn, dependencies=[Depends(enforce_rate_limit)])
async def put_config(
    req: BotConfigIn,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BotConfigIn:
    row = await session.get(BotConfig, account.id)
    if row is None:
        row = BotConfig(account_id=account.id)
        session.add(row)
    row.config = req.model_dump(exclude={"live_enabled"})
    row.live_enabled = req.live_enabled
    await session.flush()
    await audit.record(
        session,
        action="bot.config",
        account_id=account.id,
        resource_type="bot",
        resource_id=account.id,
        detail={"symbol": req.symbol, "strategy": req.strategy, "live_enabled": req.live_enabled},
        ip=_ip(request),
    )
    await session.commit()
    return req


async def _run_control(request: Request, account_id: str, action: str) -> dict[str, Any]:
    bot = _bots(request.app).get(account_id)
    if bot is None:
        return dict(_EMPTY_STATUS)
    if action == "start":
        return await bot.start()
    if action == "stop":
        return await bot.stop()
    if action == "pause":
        return await bot.pause()
    if action == "resume":
        return await bot.resume()
    if action == "close-all":
        return await bot.close_all()
    return await bot.emergency_stop()


@router.post("/start", response_model=BotStatus, dependencies=[Depends(enforce_rate_limit)])
async def start(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> BotStatus:
    cfg, live = await _engine_config(session, account.id)
    if not live:
        raise Validation("Enable live trading in the bot configuration before starting the bot")
    ctx = build_context(_session_factory(request), account.id, settings)
    bot = TradingBot(ctx, cfg)
    _bots(request.app)[account.id] = bot
    await audit.record(
        session, action="bot.start", account_id=account.id, resource_type="bot", resource_id=account.id, ip=_ip(request)
    )
    await session.commit()
    return BotStatus(**(await bot.start()))


@router.post("/{action}", response_model=BotStatus, dependencies=[Depends(enforce_rate_limit)])
async def control(
    action: str,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> BotStatus:
    if action not in {"stop", "pause", "resume", "close-all", "emergency-stop"}:
        raise Validation(f"Unknown bot action '{action}'")
    status = await _run_control(request, account.id, action)
    await audit.record(
        session,
        action=f"bot.{action}",
        account_id=account.id,
        resource_type="bot",
        resource_id=account.id,
        ip=_ip(request),
    )
    await session.commit()
    return BotStatus(**{k: v for k, v in status.items() if k in BotStatus.model_fields})


@router.get("/status", dependencies=[Depends(enforce_rate_limit)])
async def status(
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> dict[str, Any]:
    bot = _bots(request.app).get(account.id)
    cfg, live = await _engine_config(session, account.id)
    base: dict[str, Any] = (
        bot.status_payload()
        if bot
        else {
            **_EMPTY_STATUS,
            "symbol": cfg.symbol,
            "strategy": cfg.strategy,
            "timeframe": cfg.timeframe,
            "live_enabled": live,
            "daily_profit_target": cfg.daily_profit_target,
            "time_left_seconds": session_time_left_seconds(cfg),
            "lots_min": cfg.min_lot,
            "lots_max": cfg.max_lot,
        }
    )
    # Real open positions and account state (synchronised from the EA).
    pos_rows = (await session.execute(select(Position).where(Position.account_id == account.id))).scalars().all()
    acct = await session.get(BrokerAccount, account.id)
    base["positions"] = [
        {
            "ticket": p.ticket,
            "symbol": p.symbol,
            "side": p.side,
            "volume": p.volume,
            "entry_price": p.open_price,
            "current_price": p.current_price,
            "floating_pnl": p.profit,
            "status": "open",
            "sl": p.sl,
            "tp": p.tp,
        }
        for p in pos_rows
    ]
    base["account"] = {
        "equity": acct.equity,
        "balance": acct.balance,
        "currency": acct.currency,
        "margin": acct.margin,
        "free_margin": acct.free_margin,
        "margin_level": round(acct.equity / acct.margin * 100.0, 2) if acct.margin else 0.0,
    }
    return base
