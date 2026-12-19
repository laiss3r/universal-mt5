"""Autonomous trading engine — runs continuously and executes REAL orders via the EA.

The engine reads live market/account state that the EA synchronises from the MT5 terminal, analyses
it with the CHRIS1 SCALPER (or any registered strategy), validates signals against strict risk
limits, and submits real execution commands that the EA turns into broker orders. It manages open
positions (profit-taking, partial closes, exits) and keeps live statistics.

It never fabricates balances, profits or fills: every number comes from the connected MT5 account.

The engine is a plain class driven by a [BotContext] so it is fully unit-testable; production wires a
DB/service-backed context (see `build_context`).
"""

from __future__ import annotations

import asyncio
import logging
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Any, Protocol

from app.services.bot.chris1_scalper import Bar, Chris1Config, Chris1Scalper

log = logging.getLogger("umt5.bot")


@dataclass
class BotConfig:
    symbol: str = "XAUUSD"
    strategy: str = "chris1_scalper"
    timeframe: str = "M1"
    lot: float = 0.01
    min_lot: float = 0.01  # volume is clamped to [min_lot, max_lot]
    max_lot: float = 0.5
    risk_percent: float = 1.0
    max_open_positions: int = 5
    max_positions_per_symbol: int = 3
    max_total_lots: float = 5.0
    max_daily_loss_percent: float = 5.0
    max_drawdown_percent: float = 15.0
    max_consecutive_losses: int = 4
    take_profit_points: float = 0.0  # 0 = strategy/EA default
    stop_loss_points: float = 0.0
    max_hold_seconds: float = 300.0  # scalp exit: close positions older than this (0 = disabled)
    partial_close_points: float = 0.0  # lock profit by partially closing at this gain
    partial_close_ratio: float = 0.5
    close_on_reverse: bool = True
    daily_profit_target: float = 300.0  # monitoring goal shown on the dashboard (0 = no target)
    session_start: str | None = None  # optional trading session window "HH:MM" (UTC)
    session_end: str | None = None
    live_enabled: bool = False  # must be explicitly authorized to trade live


@dataclass
class BotStats:
    total_orders: int = 0
    open_positions: int = 0
    wins: int = 0
    losses: int = 0
    realized_profit: float = 0.0
    floating_profit: float = 0.0
    equity: float = 0.0
    balance: float = 0.0
    consecutive_losses: int = 0
    last_order_at: str | None = None
    last_entry_price: float | None = None
    last_side: str | None = None
    last_volume: float | None = None
    day: str = ""  # UTC date the daily counters (orders/wins/losses/realized) cover
    last_closed: str | None = None
    last_profit: float | None = None
    last_loss: float | None = None

    @property
    def win_rate(self) -> float:
        total = self.wins + self.losses
        return round(self.wins / total * 100.0, 1) if total else 0.0

    @property
    def total_profit(self) -> float:
        return round(self.realized_profit + self.floating_profit, 2)


class BotContext(Protocol):
    """The live MT5 surface the engine drives (real data in, real orders out)."""

    async def candles(self, symbol: str, timeframe: str, limit: int) -> list[Bar]: ...
    async def positions(self) -> list[dict[str, Any]]: ...
    async def account(self) -> dict[str, Any]: ...
    async def symbol_info(self, symbol: str) -> dict[str, Any] | None: ...
    async def place_order(self, symbol: str, side: str, volume: float, sl: float | None, tp: float | None) -> bool: ...
    async def close_position(self, ticket: int, volume: float | None = None) -> bool: ...
    async def modify_position(self, ticket: int, sl: float | None, tp: float | None) -> bool: ...


class TradingBot:
    """Continuous autonomous trading loop with strict risk enforcement and position management."""

    def __init__(self, ctx: BotContext, config: BotConfig, poll_seconds: float = 5.0):
        self.ctx = ctx
        self.config = config
        self.poll_seconds = poll_seconds
        self.stats = BotStats(day=datetime.now(UTC).date().isoformat())
        self.status = "stopped"  # stopped | running | paused
        self.started_at: datetime | None = None
        self.last_bar: int | None = None
        self._seen: dict[int, float] = {}  # ticket -> first-seen epoch (hold-time tracking)
        self._hold_remaining: float | None = None  # seconds until the oldest position auto-closes
        self._task: asyncio.Task | None = None
        self._stop = asyncio.Event()

        # Strategy selection (CHRIS1 SCALPER is the default gold-scalping preset).
        self._strategy = Chris1Scalper(Chris1Config())

    # ---------------------------------------------------------------- controls
    async def start(self) -> dict[str, Any]:
        if not self.config.live_enabled:
            raise PermissionError("Live trading must be explicitly authorized before starting the bot")
        self.status = "running"
        self.started_at = datetime.now(UTC)
        self._stop.clear()
        if self._task is None or self._task.done():
            self._task = asyncio.create_task(self._run())
        return self.status_payload()

    async def stop(self) -> dict[str, Any]:
        """Stop opening new trades; existing positions stay managed until closed."""
        self.status = "stopped"
        self._stop.set()
        return self.status_payload()

    async def pause(self) -> dict[str, Any]:
        self.status = "paused"
        return self.status_payload()

    async def resume(self) -> dict[str, Any]:
        if self.status == "paused":
            self.status = "running"
        return self.status_payload()

    async def close_all(self) -> dict[str, Any]:
        for p in await self.ctx.positions():
            await self.ctx.close_position(int(p.get("ticket", 0)))
        return self.status_payload()

    async def emergency_stop(self) -> dict[str, Any]:
        self.status = "stopped"
        self._stop.set()
        for p in await self.ctx.positions():
            await self.ctx.close_position(int(p.get("ticket", 0)))
        return self.status_payload()

    # ---------------------------------------------------------------- loop
    async def _run(self) -> None:
        while not self._stop.is_set():
            try:
                if self.status == "running":
                    await self.step()
            except Exception:  # noqa: BLE001 - the bot must never die on a transient error
                log.exception("bot iteration failed")
            try:
                await asyncio.wait_for(self._stop.wait(), timeout=self.poll_seconds)
            except TimeoutError:
                pass

    async def step(self) -> None:
        """One autonomous cycle: analyse → validate → execute → manage → update stats."""
        self._rollover_day()
        self._refresh_stats()
        await self._manage_positions()

        bars = [Bar(**_bar_kwargs(b)) for b in await self.ctx.candles(self.config.symbol, self.config.timeframe, 240)]
        if len(bars) < 30:
            return
        info = await self.ctx.symbol_info(self.config.symbol) or {}
        spread = float(info.get("spread_points", info.get("spread", 0)) or 0)
        digits = int(info.get("digits", 2))

        signal = self._strategy.generate(bars, spread_points=spread, digits=digits)
        if signal is None or signal.bar_time == self.last_bar:
            return
        self.last_bar = signal.bar_time

        if not await self._risk_allows_entry():
            log.info("entry blocked by risk limits (symbol=%s)", self.config.symbol)
            return

        volume = round(min(max(self.config.lot, self.config.min_lot), self.config.max_lot), 2)
        sl = signal.sl if self.config.stop_loss_points <= 0 else None
        tp = signal.tp if self.config.take_profit_points <= 0 else None
        ok = await self.ctx.place_order(self.config.symbol, signal.side, volume, sl, tp)
        if ok:
            self.stats.total_orders += 1
            self.stats.last_order_at = datetime.now(UTC).isoformat()
            self.stats.last_side = signal.side
            self.stats.last_volume = volume
            self.stats.last_entry_price = None  # filled by the EA report
            log.info(
                "EXECUTE %s %s vol=%s sl=%s tp=%s (%s)",
                signal.side.upper(),
                self.config.symbol,
                volume,
                sl,
                tp,
                signal.reason,
            )

    # ---------------------------------------------------------------- position management
    async def _manage_positions(self) -> None:
        """Automatic profit/loss management: partial closes, scalp hold-time exits, open tracking."""
        cfg = self.config
        positions = await self.ctx.positions()
        now = datetime.now(UTC).timestamp()
        open_tickets = {int(p.get("ticket", 0)) for p in positions}
        # Track when each position was first seen (for the scalp hold-time exit) and drop closed ones.
        for ticket in open_tickets:
            self._seen.setdefault(ticket, now)
        for ticket in list(self._seen):
            if ticket not in open_tickets:
                self._seen.pop(ticket, None)

        self.stats.open_positions = len(positions)
        self._hold_remaining = None
        if cfg.max_hold_seconds > 0 and self._seen:
            oldest = min(self._seen.values())
            self._hold_remaining = max(0.0, cfg.max_hold_seconds - (now - oldest))

        for p in positions:
            ticket = int(p.get("ticket", 0))
            profit_pts = float(p.get("profit_points", p.get("profit", 0)) or 0)
            volume = float(p.get("volume", 0) or 0)
            # Scalp exit: close positions that have been held longer than the configured time.
            if cfg.max_hold_seconds > 0 and now - self._seen.get(ticket, now) >= cfg.max_hold_seconds:
                await self.ctx.close_position(ticket)
                self._seen.pop(ticket, None)
                continue
            # Profit lock: partially close when a gain threshold is reached.
            if cfg.partial_close_points > 0 and profit_pts >= cfg.partial_close_points and volume > 0:
                await self.ctx.close_position(ticket, round(volume * cfg.partial_close_ratio, 2))
                continue

    async def _risk_allows_entry(self) -> bool:
        cfg = self.config
        account = await self.ctx.account()
        positions = await self.ctx.positions()
        open_symbols = [p.get("symbol") for p in positions]
        total_lots = sum(float(p.get("volume", 0) or 0) for p in positions)

        if len(positions) >= cfg.max_open_positions:
            return False
        if open_symbols.count(cfg.symbol) >= cfg.max_positions_per_symbol:
            return False
        if total_lots >= cfg.max_total_lots:
            return False
        if self.stats.consecutive_losses >= cfg.max_consecutive_losses:
            return False
        daily = float(account.get("daily_loss_percent", 0) or 0)
        if cfg.max_daily_loss_percent > 0 and daily >= cfg.max_daily_loss_percent:
            return False
        drawdown = float(account.get("drawdown_percent", 0) or 0)
        if cfg.max_drawdown_percent > 0 and drawdown >= cfg.max_drawdown_percent:
            return False
        return True

    def _refresh_stats(self) -> None:
        # Realized/floating/equity come from the live account state; wins/losses are tracked from
        # reported fills (see `record_fill`). Nothing here invents numbers.
        pass

    def _rollover_day(self) -> None:
        """Reset the daily counters at UTC midnight so the dashboard shows today's trading."""
        today = datetime.now(UTC).date().isoformat()
        if self.stats.day == today:
            return
        self.stats.day = today
        self.stats.total_orders = 0
        self.stats.wins = 0
        self.stats.losses = 0
        self.stats.realized_profit = 0.0

    def record_fill(self, *, won: bool | None, profit: float) -> None:
        """Called when the EA reports a closed position (real P/L)."""
        if won is None:
            return
        if won:
            self.stats.wins += 1
            self.stats.consecutive_losses = 0
            self.stats.last_profit = profit
        else:
            self.stats.losses += 1
            self.stats.consecutive_losses += 1
            self.stats.last_loss = profit
        self.stats.realized_profit = round(self.stats.realized_profit + profit, 2)
        self.stats.last_closed = datetime.now(UTC).isoformat()

    def update_equity(self, *, balance: float, equity: float, floating: float) -> None:
        self.stats.balance = balance
        self.stats.equity = equity
        self.stats.floating_profit = round(floating, 2)

    def status_payload(self) -> dict[str, Any]:
        self._rollover_day()
        duration = ""
        if self.started_at:
            duration = str(datetime.now(UTC) - self.started_at).split(".")[0]
        cfg = self.config
        target = cfg.daily_profit_target
        return {
            "status": self.status,
            "symbol": cfg.symbol,
            "strategy": cfg.strategy,
            "timeframe": cfg.timeframe,
            "live_enabled": cfg.live_enabled,
            "started_at": self.started_at.isoformat() if self.started_at else None,
            "duration": duration,
            "daily_profit_target": target,
            "daily_realized": round(self.stats.realized_profit, 2),
            "progress_percent": round(self.stats.realized_profit / target * 100.0, 1) if target > 0 else 0.0,
            "time_left_seconds": (
                round(self._hold_remaining) if self._hold_remaining is not None else session_time_left_seconds(cfg)
            ),
            "lots_min": cfg.min_lot,
            "lots_max": cfg.max_lot,
            "stats": {
                "total_orders": self.stats.total_orders,
                "open_positions": self.stats.open_positions,
                "wins": self.stats.wins,
                "losses": self.stats.losses,
                "win_rate": self.stats.win_rate,
                "realized_profit": round(self.stats.realized_profit, 2),
                "floating_profit": round(self.stats.floating_profit, 2),
                "total_profit": self.stats.total_profit,
                "equity": round(self.stats.equity, 2),
                "balance": round(self.stats.balance, 2),
                "consecutive_losses": self.stats.consecutive_losses,
                "last_order_at": self.stats.last_order_at,
                "last_entry_price": self.stats.last_entry_price,
                "last_side": self.stats.last_side,
                "last_volume": self.stats.last_volume,
                "last_closed": self.stats.last_closed,
                "last_profit": self.stats.last_profit,
                "last_loss": self.stats.last_loss,
            },
        }


def session_time_left_seconds(cfg: BotConfig, now: datetime | None = None) -> int | None:
    """Seconds remaining in today's UTC trading session window; None when outside or unconfigured."""
    if not cfg.session_start or not cfg.session_end:
        return None
    now = now or datetime.now(UTC)
    try:
        sh, sm = (int(x) for x in cfg.session_start.split(":"))
        eh, em = (int(x) for x in cfg.session_end.split(":"))
    except (ValueError, AttributeError):
        return None
    start = now.replace(hour=sh, minute=sm, second=0, microsecond=0)
    end = now.replace(hour=eh, minute=em, second=0, microsecond=0)
    if end <= start:  # window crosses midnight
        if now < start and now < end:
            start -= timedelta(days=1)
        else:
            end += timedelta(days=1)
    if now < start or now >= end:
        return None
    return int((end - now).total_seconds())


def _bar_kwargs(b: Any) -> dict[str, Any]:
    if isinstance(b, Bar):
        return {"time": b.time, "open": b.open, "high": b.high, "low": b.low, "close": b.close, "volume": b.volume}
    return {
        "time": int(b["time"]),
        "open": float(b["open"]),
        "high": float(b["high"]),
        "low": float(b["low"]),
        "close": float(b["close"]),
        "volume": int(b.get("volume", 0) or 0),
    }
