"""Indicators, strategies, the automated runner and the backtester."""

from __future__ import annotations

import math

import pytest
from httpx import AsyncClient

from app.services import indicators as ind
from app.services.strategies import Bar, build
from app.services.strategy_service import StrategyRunner, backtest, bars_from_candles
from tests.conftest import ea_auth, ea_heartbeat, make_account
from tests.test_ea_protocol import SYMBOLS

pytestmark = pytest.mark.asyncio


def bars_from_closes(closes: list[float], start: int = 1_700_000_000) -> list[Bar]:
    out = []
    for i, c in enumerate(closes):
        out.append(Bar(time=start + i * 900, open=c, high=c + 0.0005, low=c - 0.0005, close=c))
    return out


# ------------------------------------------------------------------ indicators
def test_sma_and_ema():
    vals = [1, 2, 3, 4, 5, 6]
    s = ind.sma(vals, 3)
    assert s[:2] == [None, None] and s[2] == 2.0 and s[5] == 5.0
    e = ind.ema(vals, 3)
    assert e[2] == 2.0
    assert e[3] == pytest.approx(4 * 0.5 + 2.0 * 0.5)
    assert e[5] == pytest.approx(6 * 0.5 + e[4] * 0.5)


def test_rsi_all_gains_is_100_and_wilder_smoothing():
    up = [float(i) for i in range(1, 20)]
    assert ind.rsi(up, 14)[-1] == 100.0
    down = [float(-i) for i in range(1, 20)]
    assert ind.rsi(down, 14)[-1] == 0.0
    # Hand-computed Wilder smoothing (period 3): changes +1,+1,-1,+2,+1,-1,+2
    closes = [1, 2, 3, 2, 4, 5, 4, 6]
    r = ind.rsi(closes, 3)
    assert r[2] is None
    assert r[3] == pytest.approx(100 - 100 / (1 + (2 / 3) / (1 / 3)))  # 66.67
    assert r[4] == pytest.approx(100 - 100 / (1 + ((2 / 3) * 2 + 2) / 3 / (((1 / 3) * 2) / 3)))  # 83.33
    assert r[5] == pytest.approx(87.87, abs=0.01)
    # RSI is never < 0 or > 100 on noisy data
    noisy = [1 + math.sin(i) for i in range(200)]
    assert all(0 <= v <= 100 for v in ind.rsi(noisy, 14)[14:])


def test_macd_lines_align_and_hist():
    closes = [math.sin(i / 5) + 1 for i in range(80)]
    line, sig, hist = ind.macd(closes)
    assert line[24] is None and line[25] is not None
    assert sig[25] is None and sig[33] is not None
    for i in range(len(closes)):
        if hist[i] is not None:
            assert hist[i] == pytest.approx(line[i] - sig[i])


def test_bollinger_and_atr():
    vals = [1.0] * 10 + [1.1] * 10
    mid, up, lo = ind.bollinger(vals, 5, 2)
    assert mid[4] == 1.0 and up[4] == 1.0 and lo[4] == 1.0  # zero deviation
    assert up[14] == pytest.approx(1.1)
    highs = [2, 2, 2, 2]
    lows = [1, 1, 1, 1]
    closes = [1.5, 1.5, 1.5, 1.5]
    a = ind.atr(highs, lows, closes, 3)
    assert a[2] is None and a[3] == pytest.approx(1.0)


# ------------------------------------------------------------------ strategies
def test_ma_cross_generates_buy_on_cross_bar_only():
    closes = [1.0] * 60 + [1.0 + i * 0.002 for i in range(1, 31)]
    bars = bars_from_closes(closes)
    strat = build("ma_cross", {"fast": 5, "slow": 20})
    signals = [(n, strat.generate(bars[:n])) for n in range(61, len(bars) + 1)]
    buys = [sig for _, sig in signals if sig and sig.side == "buy"]
    assert len(buys) == 1  # exactly one cross in the series
    assert buys[0].sl < bars[0].close + 1 and buys[0].tp > buys[0].sl
    assert strat.generate(bars) is None  # no cross on the final bar
    # A single-bar jump produces the cross on the last bar
    jump = bars_from_closes([1.0] * 70 + [1.01])
    sig = strat.generate(jump)
    assert sig is not None and sig.side == "buy" and sig.bar_time == jump[-1].time


def test_rsi_strategy_signals_on_recovery():
    closes = [1.0] * 30 + [1.0 - i * 0.003 for i in range(1, 15)] + [1.0 - 0.003 * 14 + i * 0.002 for i in range(1, 8)]
    sig = build("rsi", {"period": 14, "oversold": 35}).generate(bars_from_closes(closes))
    assert sig is None or sig.side == "sell"  # RSI may still be below oversold: no spurious signal
    # Force a clear recovery by evaluating only up to the recovery bars
    for n in range(44, len(closes) + 1):
        s = build("rsi", {"period": 14, "oversold": 35}).generate(bars_from_closes(closes[:n]))
        if s and s.side == "buy":
            break
    assert s is not None and s.side == "buy" and "RSI" in s.reason


def test_macd_strategy_and_zero_filter():
    closes = [1.0] * 40 + [1.0 + i * 0.001 for i in range(1, 31)]
    bars = bars_from_closes(closes)
    found = None
    for n in range(41, len(bars) + 1):
        s = build("macd", {}).generate(bars[:n])
        if s:
            found = s
            break
    assert found is not None and found.side == "buy"
    assert "MACD" in found.reason


def test_bollinger_mean_reversion():
    closes = [1.0] * 30 + [0.99, 0.97, 0.95, 0.94, 0.985]
    sig = build("bollinger", {"period": 20, "dev": 2}).generate(bars_from_closes(closes))
    assert sig is not None and sig.side == "buy"


def test_breakout():
    closes = [1.0 + (0.001 if i % 2 else -0.001) for i in range(40)] + [1.05]
    sig = build("breakout", {"lookback": 20}).generate(bars_from_closes(closes))
    assert sig is not None and sig.side == "buy" and "broke" in sig.reason
    closes2 = [1.0 + (0.001 if i % 2 else -0.001) for i in range(40)] + [0.95]
    assert build("breakout", {"lookback": 20}).generate(bars_from_closes(closes2)).side == "sell"


def test_price_action_engulfing():
    bars = [Bar(time=i, open=1.0, high=1.002, low=0.998, close=1.001) for i in range(30)]
    prev = Bar(time=31, open=1.01, high=1.012, low=1.004, close=1.005)  # red
    last = Bar(time=32, open=1.004, high=1.013, low=1.003, close=1.012)  # green engulfing
    bars += [prev, last]
    sig = build("price_action", {"body_atr": 0.3}).generate(bars)
    assert sig is not None and sig.side == "buy" and "engulfing" in sig.reason


def test_params_validation_clamps_and_rejects():
    p = build("ma_cross", {"fast": 50, "slow": 10, "sl_atr": 1000}).params
    assert p["slow"] == 51 and p["sl_atr"] == 20.0  # slow > fast enforced, ATR clamped
    with pytest.raises(ValueError):
        build("ma_cross", {"fast": "abc"})
    with pytest.raises(ValueError):
        build("unknown_strategy", {})
    assert (
        len(
            {
                s["type"]
                for s in __import__("app.services.strategies", fromlist=["available_strategies"]).available_strategies()
            }
        )
        == 7
    )


def test_insufficient_bars_returns_none():
    assert build("ma_cross", {}).generate(bars_from_closes([1.0] * 10)) is None


# ------------------------------------------------------------------ backtest
def test_backtest_simulates_sl_and_tp():
    closes = [1.0] * 60
    bars = bars_from_closes(closes)
    # uptrend then a crash: trades should trigger and stats be consistent
    trend = [1.0 + i * 0.001 for i in range(60)]
    crash = [1.06 - i * 0.004 for i in range(1, 40)]
    bars = bars_from_closes(trend + crash)
    result = backtest(build("ma_cross", {"fast": 5, "slow": 20}), bars, initial_balance=10_000, risk_percent=1.0)
    assert result.trades >= 1
    assert result.trades == result.wins + result.losses
    assert result.win_rate == pytest.approx(100.0 * result.wins / max(result.trades, 1), abs=0.01)
    assert result.max_drawdown >= 0
    assert result.trade_log[0].exit_reason in {"stop_loss", "take_profit", "opposite_signal", "end_of_data"}
    # with no trades possible, everything is zero
    empty = backtest(build("ma_cross", {}), bars_from_closes([1.0] * 5))
    assert empty.trades == 0 and empty.net_profit == 0.0


def test_backtest_profit_uses_tick_value():
    from app.services.risk_service import SymbolSpec

    spec = SymbolSpec(point=0.00001, tick_size=0.00001, tick_value=1.0, lot_step=0.01, min_lot=0.01, max_lot=50)
    trend = [1.0 + i * 0.001 for i in range(60)]
    bars = bars_from_closes(trend)
    bars = [Bar(b.time, b.open, b.open + 0.0002, b.open - 0.0002, b.close) for b in bars]
    r = backtest(build("ma_cross", {"fast": 5, "slow": 20}), bars, symbol_spec=spec, risk_percent=1.0)
    assert all(math.isfinite(t.profit) for t in r.trade_log)


# ------------------------------------------------------------------ runner via API (end-to-end with EA candles)
async def _seed_candles(client, ea, closes, symbol="EURUSD", timeframe="M15"):
    candles = [
        {"time": 1_700_000_000 + i * 900, "open": c, "high": c + 0.0003, "low": c - 0.0003, "close": c}
        for i, c in enumerate(closes)
    ]
    r = await client.post(
        "/api/v1/ea/candles", headers=ea, json={"symbol": symbol, "timeframe": timeframe, "candles": candles}
    )
    assert r.status_code == 200, r.text


async def test_runner_creates_order_in_demo_mode(client: AsyncClient, registered: dict, factory, settings):
    account, ea = await make_account(client, registered["headers"]), None
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account)
    closes = [1.0] * 70 + [1.01]
    await _seed_candles(client, ea, closes)
    r = await client.post(
        "/api/v1/strategies",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "name": "MA bot",
            "strategy_type": "ma_cross",
            "timeframe": "M15",
            "symbols": ["EURUSD"],
            "params": {"fast": 5, "slow": 20},
            "mode": "demo",
            "is_active": True,
        },
    )
    assert r.status_code == 201, r.text
    sid = r.json()["id"]

    runner = StrategyRunner(factory, settings)
    counts = await runner.run_once()
    assert counts["signals"] >= 1 and counts["orders"] >= 1, counts
    # Second run does not duplicate the same bar's signal
    again = await runner.run_once()
    assert again["orders"] == 0

    cmds = (await client.get("/api/v1/trading/commands", headers=registered["headers"])).json()
    assert any(c["source"] == f"strategy:{sid}" and c["is_automated"] for c in cmds)
    strat = (await client.get(f"/api/v1/strategies/{sid}", headers=registered["headers"])).json()
    assert strat["last_signal"]["side"] == "buy", strat
    assert strat["stats"].get("orders") == 1, strat["stats"]

    # EA receives the order; execute it, then backtest the same data
    pending = (await client.get("/api/v1/ea/commands", headers=ea)).json()
    assert len(pending) == 1
    await client.post(
        f"/api/v1/ea/commands/{pending[0]['id']}/result",
        headers=ea,
        json={"status": "filled", "ticket": 1, "price": 1.1, "retcode": "10009"},
    )
    bt = await client.post(f"/api/v1/strategies/{sid}/backtest", headers=registered["headers"])
    assert bt.status_code == 200 and bt.json()["bars"] == 71 and bt.json()["trades"] >= 0


async def test_runner_skips_live_mode_on_real_account_and_shadow_records_only(
    client: AsyncClient, registered: dict, factory, settings
):
    account = await make_account(client, registered["headers"], account_type="real")
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account)
    await _seed_candles(client, ea, [1.0] * 70 + [1.01])
    # demo mode on a real account -> skipped
    r = await client.post(
        "/api/v1/strategies",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "name": "Demo-only",
            "strategy_type": "ma_cross",
            "symbols": ["EURUSD"],
            "params": {"fast": 5, "slow": 20},
            "mode": "demo",
            "is_active": True,
        },
    )
    sid = r.json()["id"]
    runner = StrategyRunner(factory, settings)
    counts = await runner.run_once()
    assert counts["orders"] == 0 and counts["skipped"] == 1
    strat = (await client.get(f"/api/v1/strategies/{sid}", headers=registered["headers"])).json()
    assert strat["last_signal"]["side"] == "buy"

    # shadow mode: recorded, never executed
    r = await client.post(
        "/api/v1/strategies",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "name": "Shadow",
            "strategy_type": "rsi",
            "symbols": ["EURUSD"],
            "mode": "shadow",
            "is_active": True,
        },
    )
    assert (await runner.run_once())["skipped"] >= 0
    cmds = (await client.get("/api/v1/trading/commands", headers=registered["headers"])).json()
    assert cmds == []

    # live mode on a real account executes (explicitly allowed) but still passes the risk gate
    r = await client.post(
        "/api/v1/strategies",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "name": "Live",
            "strategy_type": "breakout",
            "symbols": ["EURUSD"],
            "mode": "live",
            "is_active": True,
        },
    )
    # no new bar for breakout on this data -> either order or nothing; just ensure no crash
    await runner.run_once()


async def test_runner_respects_trading_disabled(client: AsyncClient, registered: dict, factory, settings):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account)
    await _seed_candles(client, ea, [1.0] * 70 + [1.01])
    await client.post(
        "/api/v1/trading/emergency-stop", headers=registered["headers"], json={"account_id": account["id"]}
    )
    await client.post(
        "/api/v1/strategies",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "name": "Halted",
            "strategy_type": "ma_cross",
            "symbols": ["EURUSD"],
            "params": {"fast": 5, "slow": 20},
            "mode": "demo",
            "is_active": True,
        },
    )
    counts = await StrategyRunner(factory, settings).run_once()
    assert counts["orders"] == 0 and counts["rejected"] == 1
    assert (await client.get("/api/v1/trading/commands", headers=registered["headers"])).json() == []


async def test_strategy_crud_and_types(client: AsyncClient, registered: dict):
    h = registered["headers"]
    account = await make_account(client, h)
    types = (await client.get("/api/v1/strategies/types", headers=h)).json()
    assert {t["type"] for t in types} == {
        "ma_cross",
        "rsi",
        "macd",
        "bollinger",
        "breakout",
        "trend_follow",
        "price_action",
    }
    r = await client.post(
        "/api/v1/strategies",
        headers=h,
        json={"account_id": account["id"], "name": "Bad", "strategy_type": "nope", "symbols": ["EURUSD"]},
    )
    assert r.status_code == 422
    r = await client.post(
        "/api/v1/strategies",
        headers=h,
        json={
            "account_id": account["id"],
            "name": "BB",
            "strategy_type": "bollinger",
            "symbols": ["eurusd", "EURUSD", " "],
            "params": {"period": 10},
        },
    )
    assert r.status_code == 201 and r.json()["symbols"] == ["EURUSD"] and r.json()["params"]["period"] == 10
    sid = r.json()["id"]
    r = await client.patch(
        f"/api/v1/strategies/{sid}", headers=h, json={"params": {"period": 15}, "mode": "shadow", "symbols": ["GBPUSD"]}
    )
    assert r.json()["params"]["period"] == 15 and r.json()["mode"] == "shadow" and r.json()["symbols"] == ["GBPUSD"]
    r = await client.post(f"/api/v1/strategies/{sid}/activate", headers=h)
    assert r.json()["is_active"] is True
    r = await client.post(f"/api/v1/strategies/{sid}/deactivate", headers=h)
    assert r.json()["is_active"] is False
    r = await client.delete(f"/api/v1/strategies/{sid}", headers=h)
    assert r.status_code == 200
    assert (await client.get("/api/v1/strategies", headers=h)).json() == []


def test_bars_from_candles_roundtrip():
    class C:
        time, open, high, low, close, tick_volume = 1, 2.0, 3.0, 1.0, 2.5, 10

    b = bars_from_candles([C()])[0]
    assert b.time == 1 and b.close == 2.5 and b.volume == 10
