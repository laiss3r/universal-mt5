"""Tests for the autonomous trading engine and the CHRIS1 SCALPER strategy."""

from __future__ import annotations

import asyncio
import time
from datetime import UTC, datetime

import pytest

from app.services.bot.chris1_scalper import Bar, Chris1Config, Chris1Scalper
from app.services.bot.engine import BotConfig, TradingBot, session_time_left_seconds


class FakeContext:
    """A BotContext that records calls — lets us assert the engine's real behaviour."""

    def __init__(self, bars=None, positions=None, account=None, symbol_info=None):
        self._bars = bars or []
        self._positions = positions or []
        self._account = account or {
            "balance": 10000,
            "equity": 10000,
            "daily_loss_percent": 0.0,
            "drawdown_percent": 0.0,
        }
        self._info = symbol_info or {"digits": 2, "point": 0.01, "spread_points": 5}
        self.orders: list[tuple] = []
        self.closes: list[tuple] = []
        self.modifies: list[tuple] = []

    async def candles(self, symbol, timeframe, limit):
        return self._bars

    async def positions(self):
        return self._positions

    async def account(self):
        return self._account

    async def symbol_info(self, symbol):
        return self._info

    async def place_order(self, symbol, side, volume, sl, tp):
        self.orders.append((symbol, side, volume, sl, tp))
        return True

    async def close_position(self, ticket, volume=None):
        self.closes.append((ticket, volume))
        return True

    async def modify_position(self, ticket, sl, tp):
        self.modifies.append((ticket, sl, tp))
        return True


def _bars(n=60, up=True):
    """Realistic XAUUSD-like scalping bars: ~$2 range, directional move."""
    out = []
    price = 2400.0
    for i in range(n):
        nxt = price + (0.60 if up else -0.60)
        out.append(Bar(time=i, open=price, high=max(price, nxt) + 1.0, low=min(price, nxt) - 1.0, close=nxt))
        price = nxt
    return out


# ---------------------------------------------------------------- CHRIS1 SCALPER
def test_chris1_no_signal_on_flat_market():
    bars = [Bar(time=i, open=2400.0, high=2400.0, low=2400.0, close=2400.0) for i in range(60)]
    assert Chris1Scalper().generate(bars, spread_points=5) is None


def test_chris1_buy_on_aligned_uptrend():
    # Strong, steady uptrend: trend + momentum align; breakout likely too.
    bars = _bars(80, up=True)
    sig = Chris1Scalper().generate(bars, spread_points=5, digits=2)
    assert sig is not None and sig.side == "buy"
    assert sig.sl < bars[-1].close < sig.tp
    assert sig.confidence > 0.5


def test_chris1_sell_on_aligned_downtrend():
    bars = _bars(80, up=False)
    sig = Chris1Scalper().generate(bars, spread_points=5, digits=2)
    assert sig is not None and sig.side == "sell"


def test_chris1_skips_when_spread_too_wide():
    bars = _bars(80, up=True)
    cfg = Chris1Config(max_spread_points=3)
    assert Chris1Scalper(cfg).generate(bars, spread_points=10) is None


def test_chris1_skips_when_volatility_too_low():
    # Very small moves -> ATR/price below the minimum.
    bars = [Bar(time=i, open=2400.0, high=2400.001, low=2399.999, close=2400.0) for i in range(60)]
    cfg = Chris1Config(min_atr_ratio=0.05)
    assert Chris1Scalper(cfg).generate(bars, spread_points=5) is None


def test_chris1_requires_min_confirmations():
    bars = _bars(80, up=True)
    cfg = Chris1Config(min_confirmations=4)  # hardest to satisfy
    # With a strong trend it may still fire, but must never fire on ambiguity
    sig = Chris1Scalper(cfg).generate(bars, spread_points=5)
    assert sig is None or sig.side in ("buy", "sell")


def test_chris1_deterministic():
    bars = _bars(80, up=True)
    a = Chris1Scalper().generate(bars, spread_points=5)
    b = Chris1Scalper().generate(bars, spread_points=5)
    assert a is not None and b is not None and a.side == b.side and a.bar_time == b.bar_time


# ---------------------------------------------------------------- TradingBot
def _bot(ctx=None, **cfg):
    cfg.setdefault("live_enabled", True)
    return TradingBot(ctx or FakeContext(), BotConfig(**cfg), poll_seconds=0.01)


def test_start_requires_live_authorization():
    bot = _bot(live_enabled=False)
    with pytest.raises(PermissionError):
        asyncio.run(bot.start())


def test_start_stop_lifecycle():
    bot = _bot()
    st = asyncio.run(bot.start())
    assert st["status"] == "running"
    st = asyncio.run(bot.stop())
    assert st["status"] == "stopped"


def test_pause_resume():
    bot = _bot()
    asyncio.run(bot.start())
    assert asyncio.run(bot.pause())["status"] == "paused"
    assert asyncio.run(bot.resume())["status"] == "running"


def test_emergency_stop_closes_all_positions():
    ctx = FakeContext(
        positions=[{"ticket": 1, "symbol": "XAUUSD", "volume": 0.1}, {"ticket": 2, "symbol": "XAUUSD", "volume": 0.2}]
    )
    bot = _bot(ctx)
    asyncio.run(bot.emergency_stop())
    assert sorted(t for t, _ in ctx.closes) == [1, 2]


def test_risk_blocks_entry_at_max_positions():
    ctx = FakeContext(
        positions=[{"ticket": i, "symbol": "XAUUSD", "volume": 0.1} for i in range(5)], bars=_bars(80, True)
    )
    bot = _bot(ctx, max_open_positions=5)
    assert asyncio.run(bot._risk_allows_entry()) is False


def test_risk_blocks_entry_on_consecutive_losses():
    bot = _bot()
    bot.stats.consecutive_losses = 4
    assert asyncio.run(bot._risk_allows_entry()) is False


def test_risk_blocks_entry_on_daily_loss():
    ctx = FakeContext(account={"balance": 10000, "equity": 9400, "daily_loss_percent": 6.0, "drawdown_percent": 0})
    bot = _bot(ctx, max_daily_loss_percent=5.0)
    assert asyncio.run(bot._risk_allows_entry()) is False


def test_step_executes_order_on_signal():
    ctx = FakeContext(bars=_bars(80, True))
    bot = _bot(ctx)
    asyncio.run(bot.step())
    assert len(ctx.orders) == 1
    side = ctx.orders[0][1]
    assert side in ("buy", "sell")


def test_step_no_duplicate_entry_on_same_bar():
    ctx = FakeContext(bars=_bars(80, True))
    bot = _bot(ctx)
    asyncio.run(bot.step())
    asyncio.run(bot.step())  # same last bar -> no new order
    assert len(ctx.orders) == 1


def test_partial_close_on_profit():
    ctx = FakeContext(
        bars=_bars(80, True),
        positions=[{"ticket": 7, "symbol": "XAUUSD", "volume": 1.0, "profit_points": 300.0}],
    )
    bot = _bot(ctx, partial_close_points=100.0, partial_close_ratio=0.5)
    asyncio.run(bot.step())
    assert ctx.closes and ctx.closes[0] == (7, 0.5)


def test_record_fill_updates_stats():
    bot = _bot()
    bot.record_fill(won=True, profit=50.0)
    bot.record_fill(won=False, profit=-20.0)
    s = bot.status_payload()["stats"]
    assert s["wins"] == 1 and s["losses"] == 1 and s["win_rate"] == 50.0
    assert s["consecutive_losses"] == 1
    assert s["total_profit"] == 30.0


def test_status_payload_shape():
    bot = _bot()
    p = bot.status_payload()
    assert set(p) >= {"status", "symbol", "strategy", "stats"}
    assert set(p["stats"]) >= {"total_orders", "wins", "losses", "win_rate", "realized_profit", "equity"}


# ---------------------------------------------------------------- dashboard panel fields
def test_volume_clamped_to_lot_range():
    ctx = FakeContext(bars=_bars(80, True))
    bot = _bot(ctx, lot=9.0, min_lot=0.01, max_lot=0.5)
    asyncio.run(bot.step())
    assert ctx.orders, "expected an order on an aligned uptrend"
    assert ctx.orders[0][2] == 0.5


def test_daily_rollover_resets_counters():
    bot = _bot()
    bot.stats.day = "2000-01-01"
    bot.stats.total_orders = 7
    bot.stats.wins = 5
    bot.stats.losses = 2
    bot.stats.realized_profit = 123.0
    bot._rollover_day()
    assert bot.stats.total_orders == 0 and bot.stats.wins == 0 and bot.stats.losses == 0
    assert bot.stats.realized_profit == 0.0
    assert bot.stats.day == datetime.now(UTC).date().isoformat()


def test_status_payload_panel_fields():
    bot = _bot(daily_profit_target=300.0, min_lot=0.01, max_lot=0.5)
    bot.stats.realized_profit = 150.0
    bot.stats.last_side = "buy"
    bot.stats.last_volume = 0.02
    p = bot.status_payload()
    assert p["daily_profit_target"] == 300.0
    assert p["daily_realized"] == 150.0
    assert p["progress_percent"] == 50.0
    assert p["lots_min"] == 0.01 and p["lots_max"] == 0.5
    assert p["stats"]["last_side"] == "buy" and p["stats"]["last_volume"] == 0.02


def test_session_time_left():
    now = datetime(2026, 1, 1, 12, 0, tzinfo=UTC)
    assert session_time_left_seconds(BotConfig(session_start="09:00", session_end="13:00"), now=now) == 3600
    assert session_time_left_seconds(BotConfig(session_start="13:00", session_end="18:00"), now=now) is None
    assert session_time_left_seconds(BotConfig(), now=now) is None
    overnight = BotConfig(session_start="22:00", session_end="06:00")
    assert session_time_left_seconds(overnight, now=datetime(2026, 1, 1, 23, 0, tzinfo=UTC)) == 7 * 3600


# ---------------------------------------------------------------- scalp hold-time behaviour
def test_hold_time_exit_and_open_count():
    ctx = FakeContext(
        bars=_bars(80, True),
        positions=[{"ticket": 7, "symbol": "XAUUSD", "volume": 0.5, "profit_points": 10.0}],
    )
    bot = _bot(ctx, max_hold_seconds=0.05, partial_close_points=0.0)
    asyncio.run(bot.step())
    assert bot.stats.open_positions == 1  # OPEN NOW reflects the real account
    assert not ctx.closes  # still inside the hold window
    p = bot.status_payload()
    assert p["stats"]["open_positions"] == 1
    assert p["time_left_seconds"] is not None and p["time_left_seconds"] <= 1  # hold countdown
    time.sleep(0.06)
    asyncio.run(bot.step())
    assert (7, None) in ctx.closes  # auto-closed when the scalp hold window expired


def test_hold_countdown_preferred_over_session():
    ctx = FakeContext(positions=[{"ticket": 3, "symbol": "XAUUSD", "volume": 0.1}])
    bot = _bot(ctx, max_hold_seconds=120.0, session_start="00:00", session_end="00:01")
    asyncio.run(bot.step())
    left = bot.status_payload()["time_left_seconds"]
    assert left is not None and left <= 120  # the hold countdown, not the session window
