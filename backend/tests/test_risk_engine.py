"""Pure unit tests for the risk engine (no DB)."""

from __future__ import annotations

from datetime import datetime

import pytest

from app.services.risk_service import (
    SymbolSpec,
    daily_loss_percent,
    drawdown_percent,
    evaluate,
    is_within_schedule,
    round_volume,
    size_lot_by_risk,
)

BASE_PROFILE = {
    "sizing_mode": "fixed_lot",
    "fixed_lot": 0.1,
    "risk_percent": 1.0,
    "min_lot": 0.01,
    "max_lot": 1.0,
    "max_daily_loss_percent": 5.0,
    "max_drawdown_percent": 15.0,
    "max_open_positions": 3,
    "require_stop_loss": True,
    "schedule_enabled": False,
    "schedule_timezone": "UTC",
    "schedule": [],
}
EURUSD = SymbolSpec(
    digits=5,
    point=0.00001,
    tick_size=0.00001,
    tick_value=1.0,
    lot_step=0.01,
    min_lot=0.01,
    max_lot=50,
    bid=1.08500,
    ask=1.08512,
)


def _eval(**overrides):
    kwargs = dict(
        action="open",
        side="buy",
        trading_enabled=True,
        profile=dict(BASE_PROFILE),
        open_positions=0,
        equity=10_000,
        day_start_equity=10_000,
        peak_equity=10_000,
        volume=0.1,
        sl=1.0800,
        tp=1.0900,
        symbol_spec=EURUSD,
    )
    kwargs.update(overrides)
    return evaluate(**kwargs)


def test_healthy_order_is_allowed_with_fixed_lot():
    d = _eval()
    assert d.allowed and d.violations == []
    assert d.computed["volume"] == 0.1


def test_trading_disabled_blocks_unless_bypassed():
    d = _eval(trading_enabled=False)
    assert not d.allowed and d.violations == ["TRADING_DISABLED"]
    assert _eval(trading_enabled=False, bypass_trading_disabled=True).allowed


def test_stop_loss_required():
    d = _eval(sl=None)
    assert not d.allowed and "SL_REQUIRED" in d.violations


def test_lot_bounds_enforced():
    d = _eval(volume=2.0)
    assert "LOT_OUT_OF_RANGE" in d.violations
    d = _eval(volume=0.001)
    assert "LOT_OUT_OF_RANGE" in d.violations  # explicit sub-minimum volume is rejected, never silently clamped
    d = _eval(volume=0.137)
    assert d.allowed and d.computed["volume"] == pytest.approx(0.13)  # snapped down to the lot step


def test_lot_bounds_symbol_limits():
    spec = SymbolSpec(min_lot=0.1, max_lot=1.0, lot_step=0.01)
    d = _eval(volume=0.1, symbol_spec=spec)
    assert d.allowed


def test_max_open_positions():
    d = _eval(open_positions=3)
    assert "MAX_POSITIONS_EXCEEDED" in d.violations
    assert _eval(open_positions=2).allowed


def test_daily_loss_and_drawdown_limits():
    assert "MAX_DAILY_LOSS_REACHED" in _eval(equity=9_400, day_start_equity=10_000).violations
    assert "MAX_DAILY_LOSS_REACHED" not in _eval(equity=9_600, day_start_equity=10_000).violations
    assert "MAX_DRAWDOWN_REACHED" in _eval(equity=8_000, peak_equity=10_000).violations
    # Floating profit never trips the limit (daily loss is clamped at 0)
    assert "MAX_DAILY_LOSS_REACHED" not in _eval(equity=11_000, day_start_equity=10_000).violations


def test_close_and_modify_actions_skip_open_checks():
    d = _eval(action="close", sl=None, tp=None, volume=None, open_positions=99, equity=1.0)
    assert d.allowed
    d = _eval(action="modify", sl=None, tp=1.09, volume=None)
    assert d.allowed


def test_schedule_window():
    profile = {
        **BASE_PROFILE,
        "schedule_enabled": True,
        "schedule": [{"days": [1, 2, 3, 4, 5], "start": "08:00", "end": "17:00"}],
    }
    inside = datetime(2026, 3, 2, 12, 0, tzinfo=__import__("datetime").UTC)  # Monday
    outside = datetime(2026, 3, 2, 18, 0, tzinfo=__import__("datetime").UTC)
    weekend = datetime(2026, 3, 1, 12, 0, tzinfo=__import__("datetime").UTC)
    assert is_within_schedule(profile["schedule"], "UTC", inside)
    assert not is_within_schedule(profile["schedule"], "UTC", outside)
    assert not is_within_schedule(profile["schedule"], "UTC", weekend)
    assert "OUTSIDE_SCHEDULE" in _eval(profile=profile, now=outside).violations
    assert _eval(profile=profile, now=inside).allowed


def test_schedule_crossing_midnight_and_timezone():
    sched = [{"days": [1], "start": "22:00", "end": "06:00"}]
    utc = __import__("datetime").UTC
    assert is_within_schedule(sched, "UTC", datetime(2026, 3, 2, 23, 0, tzinfo=utc))
    assert is_within_schedule(
        sched, "UTC", datetime(2026, 3, 3, 3, 0, tzinfo=utc)
    )  # Tuesday 03:00 but window started Monday
    assert not is_within_schedule(sched, "UTC", datetime(2026, 3, 3, 12, 0, tzinfo=utc))
    # 00:30 Tokyo on Monday == 15:30 Sunday UTC
    assert is_within_schedule(
        [{"days": [7], "start": "15:00", "end": "16:00"}], "Asia/Tokyo", datetime(2026, 3, 1, 6, 30, tzinfo=utc)
    )
    assert not is_within_schedule(
        [{"days": [1], "start": "15:00", "end": "16:00"}], "Asia/Tokyo", datetime(2026, 3, 1, 6, 30, tzinfo=utc)
    )


def test_risk_percent_sizing():
    profile = {**BASE_PROFILE, "sizing_mode": "risk_percent", "risk_percent": 1.0}
    # risk 100 USD, stop distance 0.00512 (entry 1.08512 - sl 1.0800) = 512 ticks * 1 USD -> 0.195 lots -> floor to 0.19
    d = _eval(profile=profile, volume=None)
    assert d.allowed
    assert d.computed["volume"] == pytest.approx(0.19)
    assert d.computed["risk_amount"] == 100.0
    assert d.computed["stop_distance_points"] == pytest.approx(512.0)


def test_risk_percent_requires_symbol_spec_and_sl():
    profile = {**BASE_PROFILE, "sizing_mode": "risk_percent"}
    d = _eval(profile=profile, volume=None, symbol_spec=None)
    assert not d.allowed and "RISK_PERCENT_UNVERIFIABLE" in d.violations
    d = _eval(profile=profile, volume=None, sl=None)
    assert "SL_REQUIRED" in d.violations and "RISK_PERCENT_UNVERIFIABLE" in d.violations


def test_size_lot_by_risk_clamps_to_bounds():
    lots, risk = size_lot_by_risk(
        equity=10_000,
        risk_percent=1,
        entry=1.08512,
        stop_loss=1.08,
        spec=EURUSD,
        profile_min_lot=0.01,
        profile_max_lot=0.05,
    )
    assert risk == 100 and lots == 0.05  # clamped down to the profile max


def test_helpers():
    assert daily_loss_percent(10_000, 9_500) == pytest.approx(5.0)
    assert daily_loss_percent(10_000, 11_000) == 0.0
    assert daily_loss_percent(0, 100) == 0.0
    assert drawdown_percent(10_000, 8_500) == pytest.approx(15.0)
    assert round_volume(0.195, 0.01, 0.01, 1.0) == pytest.approx(0.19)
    assert round_volume(0.001, 0.01, 0.01, 1.0) == pytest.approx(0.01)
    assert round_volume(7.0, 0.1, 0.1, 5.0) == pytest.approx(5.0)
