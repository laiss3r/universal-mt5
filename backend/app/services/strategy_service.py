"""Strategy runner (automated execution through the risk engine) and the backtester."""

from __future__ import annotations

import asyncio
import logging
from collections.abc import Awaitable, Callable
from dataclasses import asdict, dataclass
from typing import Any

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.config import Settings
from app.core.errors import RiskRejected
from app.core.utc import utcnow
from app.db.models import BrokerAccount, Candle, Position
from app.db.models import Strategy as StrategyRow
from app.schemas.strategies import BacktestResult, BacktestTrade
from app.schemas.trading import OrderRequest
from app.services import command_service, market_service
from app.services.risk_service import SymbolSpec, size_lot_by_risk
from app.services.strategies import Bar, Strategy, build

log = logging.getLogger("uvicorn.error")
PublishFn = Callable[[str, str, Any], Awaitable[None]]


def bars_from_candles(candles: list[Candle]) -> list[Bar]:
    return [Bar(time=c.time, open=c.open, high=c.high, low=c.low, close=c.close, volume=c.tick_volume) for c in candles]


# ------------------------------------------------------------------ runner
class StrategyRunner:
    """Evaluates active strategies against EA-synced candles and queues orders via the risk engine."""

    def __init__(
        self, session_factory: async_sessionmaker[AsyncSession], settings: Settings, publish: PublishFn | None = None
    ):
        self._sessions = session_factory
        self._settings = settings
        self._publish = publish
        self._task: asyncio.Task | None = None
        self._wake = asyncio.Event()

    def start(self) -> None:
        if self._task is None or self._task.done():
            self._task = asyncio.create_task(self.run_forever(), name="strategy-runner")

    async def stop(self) -> None:
        if self._task:
            self._task.cancel()
            try:
                await self._task
            except (asyncio.CancelledError, Exception):
                pass
            self._task = None

    async def run_forever(self) -> None:
        while True:
            try:
                await self.run_once()
            except asyncio.CancelledError:
                raise
            except Exception:  # noqa: BLE001
                log.exception("strategy runner iteration failed")
            try:
                await asyncio.wait_for(self._wake.wait(), timeout=self._settings.strategy_eval_interval_seconds)
            except TimeoutError:
                pass
            self._wake.clear()

    async def run_once(self) -> dict[str, int]:
        counters = {"evaluated": 0, "signals": 0, "orders": 0, "rejected": 0, "skipped": 0}
        if not self._settings.auto_strategy_enabled:
            return counters
        async with self._sessions() as session:
            rows = (await session.execute(select(StrategyRow).where(StrategyRow.is_active.is_(True)))).scalars().all()
            for row in rows:
                try:
                    result = await self._evaluate(session, row)
                except Exception:  # noqa: BLE001
                    log.exception("strategy %s failed", row.id)
                    result = {"evaluated": 0, "signals": 0, "orders": 0, "rejected": 0, "skipped": 0}
                for k in counters:
                    counters[k] += result.get(k, 0)
            await session.commit()
        return counters

    async def _evaluate(self, session: AsyncSession, row: StrategyRow) -> dict[str, int]:
        result = {"evaluated": 0, "signals": 0, "orders": 0, "rejected": 0, "skipped": 0}
        account = await session.get(BrokerAccount, row.account_id)
        if account is None or account.status != "online":
            return result  # no live EA: no fresh candles and nobody to execute
        try:
            strategy = build(row.strategy_type, row.params)
        except ValueError:
            row.stats = {**(row.stats or {}), "error": "invalid parameters"}
            return result
        row.last_evaluated_at = utcnow()
        for symbol in row.symbols or []:
            candles = await market_service.get_candles(session, [row.account_id], symbol, row.timeframe, 300)
            bars = bars_from_candles(candles)
            result["evaluated"] += 1
            if len(bars) < strategy.min_bars():
                continue
            signal = strategy.generate(bars)
            if signal is None or signal.bar_time == row.last_signal_bar:
                continue
            result["signals"] += 1
            row.last_signal = asdict(signal)
            row.last_signal_bar = signal.bar_time
            stats = dict(row.stats or {})
            stats["signals"] = int(stats.get("signals", 0)) + 1
            row.stats = dict(stats)  # fresh object so the JSON column is re-serialized after inner flushes

            event = {
                **asdict(signal),
                "strategy_id": row.id,
                "strategy_name": row.name,
                "symbol": symbol,
                "mode": row.mode,
                "executed": False,
                "command_id": None,
                "skipped_reason": None,
            }
            if row.mode == "shadow":
                event["skipped_reason"] = "shadow mode: signal recorded only"
                result["skipped"] += 1
                await self._emit(account.user_id, event)
                continue
            if row.mode == "demo" and account.account_type != "demo":
                event["skipped_reason"] = "demo mode: account is not a demo account"
                result["skipped"] += 1
                await self._emit(account.user_id, event)
                continue

            # Exit positions on this symbol that oppose the new signal before entering.
            opposing = (
                (
                    await session.execute(
                        select(Position).where(
                            Position.account_id == row.account_id,
                            Position.symbol == symbol,
                            Position.side != signal.side,
                        )
                    )
                )
                .scalars()
                .all()
            )
            for pos in opposing:
                try:
                    await command_service.close_position(
                        session,
                        account=account,
                        profile=await _profile(session, row.account_id),
                        ticket=pos.ticket,
                        volume=None,
                        settings=self._settings,
                        is_automated=True,
                        source=f"strategy:{row.id}",
                    )
                except RiskRejected as exc:
                    log.warning("strategy %s could not close opposing position %s: %s", row.id, pos.ticket, exc.detail)

            req = OrderRequest(
                account_id=row.account_id,
                symbol=symbol,
                side=signal.side,  # type: ignore[arg-type]
                volume=None,  # sized by the risk profile
                sl=signal.sl,
                tp=signal.tp,
                client_order_id=f"strategy-{row.id}-{signal.bar_time}",
                comment=f"{row.name[:60]} ({row.strategy_type})",
            )
            try:
                cmd = await command_service.create_order(
                    session,
                    account=account,
                    profile=await _profile(session, row.account_id),
                    req=req,
                    settings=self._settings,
                    is_automated=True,
                    source=f"strategy:{row.id}",
                )
                stats["orders"] = int(stats.get("orders", 0)) + 1
                row.stats = dict(stats)
                result["orders"] += 1
                event.update(executed=True, command_id=cmd.id)
            except RiskRejected as exc:
                stats["risk_rejected"] = int(stats.get("risk_rejected", 0)) + 1
                row.stats = dict(stats)
                result["rejected"] += 1
                event["skipped_reason"] = exc.detail
            await self._emit(account.user_id, event)
        return result

    async def _emit(self, user_id: str, event: dict[str, Any]) -> None:
        if self._publish is not None:
            try:
                await self._publish(user_id, "strategy.signal", event)
            except Exception:  # noqa: BLE001
                log.warning("could not publish strategy signal")


async def _profile(session: AsyncSession, account_id: str):  # noqa: ANN202
    from app.services.account_service import get_profile

    return await get_profile(session, account_id)


# ------------------------------------------------------------------ backtest
@dataclass
class _OpenTrade:
    side: str
    entry_time: int
    entry_price: float
    sl: float
    tp: float
    volume: float


def _profit(side: str, entry: float, exit_price: float, volume: float, spec: SymbolSpec | None) -> float:
    direction = 1.0 if side == "buy" else -1.0
    diff = (exit_price - entry) * direction
    if spec is not None and spec.tick_size > 0 and spec.tick_value > 0:
        return diff / spec.tick_size * spec.tick_value * volume
    return diff * 100_000.0 * volume


def backtest(
    strategy: Strategy,
    bars: list[Bar],
    *,
    symbol_spec: SymbolSpec | None = None,
    initial_balance: float = 10_000.0,
    risk_percent: float = 1.0,
    commission_per_lot: float = 0.0,
    max_trades_logged: int = 200,
) -> BacktestResult:
    if len(bars) < strategy.min_bars() + 2:
        return BacktestResult(
            strategy_id="",
            symbol="",
            timeframe="",
            bars=len(bars),
            trades=0,
            wins=0,
            losses=0,
            win_rate=0.0,
            net_profit=0.0,
            gross_profit=0.0,
            gross_loss=0.0,
            profit_factor=0.0,
            max_drawdown=0.0,
            max_drawdown_percent=0.0,
            trade_log=[],
        )
    balance = initial_balance
    peak = balance
    max_dd = 0.0
    max_dd_pct = 0.0
    gross_profit = 0.0
    gross_loss = 0.0
    wins = losses = 0
    trade_log: list[BacktestTrade] = []
    open_trade: _OpenTrade | None = None

    def _close(trade: _OpenTrade, exit_time: int, exit_price: float, reason: str) -> None:
        nonlocal balance, peak, max_dd, max_dd_pct, gross_profit, gross_loss, wins, losses
        pnl = (
            _profit(trade.side, trade.entry_price, exit_price, trade.volume, symbol_spec)
            - commission_per_lot * trade.volume
        )
        balance += pnl
        if pnl >= 0:
            wins += 1
            gross_profit += pnl
        else:
            losses += 1
            gross_loss += -pnl
        peak = max(peak, balance)
        dd = peak - balance
        max_dd = max(max_dd, dd)
        if peak > 0:
            max_dd_pct = max(max_dd_pct, dd / peak * 100.0)
        if len(trade_log) < max_trades_logged:
            trade_log.append(
                BacktestTrade(
                    side=trade.side,
                    entry_time=trade.entry_time,
                    entry_price=trade.entry_price,
                    exit_time=exit_time,
                    exit_price=exit_price,
                    exit_reason=reason,
                    volume=trade.volume,
                    profit=round(pnl, 2),
                )
            )

    for i in range(strategy.min_bars(), len(bars)):
        bar = bars[i]
        if open_trade is not None:
            # Conservative: stop loss is checked before take profit within the same bar.
            if open_trade.side == "buy":
                if bar.low <= open_trade.sl:
                    _close(open_trade, bar.time, open_trade.sl, "stop_loss")
                    open_trade = None
                elif bar.high >= open_trade.tp:
                    _close(open_trade, bar.time, open_trade.tp, "take_profit")
                    open_trade = None
            else:
                if bar.high >= open_trade.sl:
                    _close(open_trade, bar.time, open_trade.sl, "stop_loss")
                    open_trade = None
                elif bar.low <= open_trade.tp:
                    _close(open_trade, bar.time, open_trade.tp, "take_profit")
                    open_trade = None

        window = bars[:i]  # signals use closed bars only; entry happens at this bar's open
        signal = strategy.generate(window)
        if signal is None:
            continue
        if open_trade is not None:
            if signal.side != open_trade.side:
                _close(open_trade, bar.time, bar.open, "opposite_signal")
                open_trade = None
            else:
                continue
        if signal.sl is None:
            continue  # the risk profile requires a stop loss; skip signals without one
        volume = 0.1
        if symbol_spec is not None:
            lots, _ = size_lot_by_risk(
                equity=max(balance, 1.0),
                risk_percent=risk_percent,
                entry=bar.open,
                stop_loss=float(signal.sl),
                spec=symbol_spec,
                profile_min_lot=symbol_spec.min_lot,
                profile_max_lot=symbol_spec.max_lot,
            )
            volume = lots if lots else 0.1
        else:
            distance = abs(bar.open - float(signal.sl))
            if distance > 0:
                volume = round(balance * risk_percent / 100.0 / (distance * 100_000.0), 2) or 0.01
        tp = (
            float(signal.tp)
            if signal.tp is not None
            else (bar.open + 2.0 * abs(bar.open - float(signal.sl)) * (1 if signal.side == "buy" else -1))
        )
        open_trade = _OpenTrade(signal.side, bar.time, bar.open, float(signal.sl), tp, volume)

    if open_trade is not None:  # close the dangling trade at the last close
        _close(open_trade, bars[-1].time, bars[-1].close, "end_of_data")

    trades = wins + losses
    return BacktestResult(
        strategy_id="",
        symbol="",
        timeframe="",
        bars=len(bars),
        trades=trades,
        wins=wins,
        losses=losses,
        win_rate=round(wins / trades * 100.0, 2) if trades else 0.0,
        net_profit=round(balance - initial_balance, 2),
        gross_profit=round(gross_profit, 2),
        gross_loss=round(gross_loss, 2),
        profit_factor=round(gross_profit / gross_loss, 2)
        if gross_loss > 0
        else (float("inf") if gross_profit > 0 else 0.0),
        max_drawdown=round(max_dd, 2),
        max_drawdown_percent=round(max_dd_pct, 2),
        trade_log=trade_log,
    )


__all__ = ["StrategyRunner", "backtest", "bars_from_candles"]
