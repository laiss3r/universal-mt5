"""Risk engine — every order (manual or automated) passes through `evaluate` before it is queued.

The engine is deliberately pure: it receives plain values (not ORM state) so it can be unit-tested
exhaustively and reused by the strategy runner, the REST API and the backtester.
"""

from __future__ import annotations

import math
from dataclasses import dataclass, field
from datetime import datetime
from datetime import time as dtime
from typing import Any
from zoneinfo import ZoneInfo

from app.core.utc import utcnow


@dataclass
class SymbolSpec:
    digits: int = 5
    point: float = 0.00001
    tick_size: float = 0.00001
    tick_value: float = 1.0  # account currency per tick per 1.0 lot
    lot_step: float = 0.01
    min_lot: float = 0.01
    max_lot: float = 100.0
    bid: float = 0.0
    ask: float = 0.0


@dataclass
class RiskDecision:
    allowed: bool = True
    violations: list[str] = field(default_factory=list)
    messages: list[str] = field(default_factory=list)
    computed: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return {
            "allowed": self.allowed,
            "violations": list(self.violations),
            "messages": list(self.messages),
            "computed": dict(self.computed),
            "evaluated_at": utcnow().isoformat(),
        }

    def reject(self, code: str, message: str) -> None:
        self.allowed = False
        self.violations.append(code)
        self.messages.append(message)


VIOLATIONS = {
    "TRADING_DISABLED": "Trading is disabled for this account (emergency stop or manual halt).",
    "OUTSIDE_SCHEDULE": "Current time is outside the configured trading schedule.",
    "LOT_OUT_OF_RANGE": "Volume is outside the allowed lot range.",
    "MAX_POSITIONS_EXCEEDED": "Maximum number of open positions reached.",
    "MAX_DAILY_LOSS_REACHED": "Maximum daily loss reached; new trades are blocked.",
    "MAX_DRAWDOWN_REACHED": "Maximum drawdown reached; new trades are blocked.",
    "SL_REQUIRED": "A stop loss is required by the risk profile.",
    "RISK_PERCENT_UNVERIFIABLE": "Risk-percent sizing needs a stop loss and symbol specifications.",
    "UNKNOWN_SYMBOL": "Symbol specifications have not been synced by the EA yet.",
}


def daily_loss_percent(day_start_equity: float, equity: float) -> float:
    if day_start_equity <= 0:
        return 0.0
    return max(0.0, (day_start_equity - equity) / day_start_equity * 100.0)


def drawdown_percent(peak_equity: float, equity: float) -> float:
    if peak_equity <= 0:
        return 0.0
    return max(0.0, (peak_equity - equity) / peak_equity * 100.0)


def is_within_schedule(schedule: list[dict[str, Any]], timezone_name: str, now: datetime | None = None) -> bool:
    """schedule = [{"days": [1..7], "start": "HH:MM", "end": "HH:MM"}]. Windows may cross midnight."""
    if not schedule:
        return True
    try:
        tz = ZoneInfo(timezone_name)
    except Exception:
        tz = ZoneInfo("UTC")
    local = (now or utcnow()).astimezone(tz)
    weekday = local.isoweekday()
    minutes = local.hour * 60 + local.minute

    def _minutes(hhmm: str) -> int:
        h, m = hhmm.split(":")
        return int(h) * 60 + int(m)

    previous_weekday = weekday - 1 if weekday > 1 else 7
    for window in schedule:
        days = window.get("days", [])
        start = _minutes(window["start"])
        end = _minutes(window["end"])
        if start <= end:
            if weekday in days and start <= minutes < end:
                return True
        else:
            # Crosses midnight: the evening part belongs to the listed day, the morning part to the next day.
            if weekday in days and minutes >= start:
                return True
            if previous_weekday in days and minutes < end:
                return True
    return False


def round_volume(volume: float, lot_step: float, min_lot: float, max_lot: float) -> float:
    if lot_step <= 0:
        lot_step = 0.01
    steps = math.floor(volume / lot_step + 1e-9)
    vol = round(steps * lot_step, 8)
    return min(max(vol, min_lot), max_lot)


def size_lot_by_risk(
    *,
    equity: float,
    risk_percent: float,
    entry: float,
    stop_loss: float,
    spec: SymbolSpec,
    profile_min_lot: float,
    profile_max_lot: float,
) -> tuple[float | None, float]:
    """Return (volume, risk_amount). volume is None when it cannot be computed."""
    risk_amount = equity * risk_percent / 100.0
    distance = abs(entry - stop_loss)
    if distance <= 0 or spec.tick_size <= 0 or spec.tick_value <= 0:
        return None, risk_amount
    ticks = distance / spec.tick_size
    loss_per_lot = ticks * spec.tick_value
    if loss_per_lot <= 0:
        return None, risk_amount
    raw_lots = risk_amount / loss_per_lot
    lo = max(spec.min_lot, profile_min_lot)
    hi = min(spec.max_lot, profile_max_lot)
    return round_volume(raw_lots, spec.lot_step, lo, hi), risk_amount


def evaluate(
    *,
    action: str,
    side: str,
    trading_enabled: bool,
    profile: dict[str, Any],
    open_positions: int,
    equity: float,
    day_start_equity: float,
    peak_equity: float,
    volume: float | None,
    sl: float | None,
    tp: float | None,
    symbol_spec: SymbolSpec | None,
    is_automated: bool = False,
    bypass_trading_disabled: bool = False,
    now: datetime | None = None,
) -> RiskDecision:
    """Evaluate an order against an account's risk profile.

    profile keys mirror RiskProfile columns (sizing_mode, fixed_lot, risk_percent, min_lot, max_lot,
    max_daily_loss_percent, max_drawdown_percent, max_open_positions, require_stop_loss,
    schedule_enabled, schedule_timezone, schedule).
    """
    decision = RiskDecision()
    computed: dict[str, Any] = {}

    if not trading_enabled and not bypass_trading_disabled:
        decision.reject("TRADING_DISABLED", VIOLATIONS["TRADING_DISABLED"])
        return decision

    if action == "open":
        if profile.get("schedule_enabled") and not is_within_schedule(
            profile.get("schedule") or [], profile.get("schedule_timezone") or "UTC", now
        ):
            decision.reject("OUTSIDE_SCHEDULE", VIOLATIONS["OUTSIDE_SCHEDULE"])

        loss_pct = daily_loss_percent(day_start_equity, equity)
        dd_pct = drawdown_percent(peak_equity, equity)
        computed["daily_loss_percent"] = round(loss_pct, 4)
        computed["drawdown_percent"] = round(dd_pct, 4)
        if loss_pct >= float(profile.get("max_daily_loss_percent", 100.0)) and loss_pct > 0:
            decision.reject("MAX_DAILY_LOSS_REACHED", VIOLATIONS["MAX_DAILY_LOSS_REACHED"])
        if dd_pct >= float(profile.get("max_drawdown_percent", 100.0)) and dd_pct > 0:
            decision.reject("MAX_DRAWDOWN_REACHED", VIOLATIONS["MAX_DRAWDOWN_REACHED"])

        if open_positions >= int(profile.get("max_open_positions", 100)):
            decision.reject("MAX_POSITIONS_EXCEEDED", VIOLATIONS["MAX_POSITIONS_EXCEEDED"])

        if profile.get("require_stop_loss", True) and not sl:
            decision.reject("SL_REQUIRED", VIOLATIONS["SL_REQUIRED"])

        sizing_mode = profile.get("sizing_mode", "fixed_lot")
        min_lot = float(profile.get("min_lot", 0.01))
        max_lot = float(profile.get("max_lot", 1.0))
        computed["sizing_mode"] = sizing_mode

        if sizing_mode == "risk_percent":
            entry = None
            if symbol_spec is not None:
                entry = symbol_spec.ask if side == "buy" else symbol_spec.bid
            if not sl or not entry or symbol_spec is None:
                decision.reject(
                    "RISK_PERCENT_UNVERIFIABLE",
                    VIOLATIONS["RISK_PERCENT_UNVERIFIABLE"] + " Provide a fixed volume or wait for symbol sync.",
                )
            else:
                lots, risk_amount = size_lot_by_risk(
                    equity=equity,
                    risk_percent=float(profile.get("risk_percent", 1.0)),
                    entry=entry,
                    stop_loss=float(sl),
                    spec=symbol_spec,
                    profile_min_lot=min_lot,
                    profile_max_lot=max_lot,
                )
                computed["risk_amount"] = round(risk_amount, 2)
                computed["entry_estimate"] = entry
                computed["stop_distance_points"] = (
                    round(abs(entry - float(sl)) / symbol_spec.point, 1) if symbol_spec.point else None
                )
                if lots is None:
                    decision.reject("RISK_PERCENT_UNVERIFIABLE", VIOLATIONS["RISK_PERCENT_UNVERIFIABLE"])
                elif volume is not None and abs(volume - lots) > symbol_spec.lot_step / 2:
                    # Client supplied a volume that doesn't match the risk sizing; the engine enforces its own.
                    computed["requested_volume"] = volume
                volume = lots
        else:
            if volume is None:
                volume = round_volume(
                    float(profile.get("fixed_lot", 0.01)),
                    symbol_spec.lot_step if symbol_spec else 0.01,
                    min_lot,
                    max_lot,
                )
            elif symbol_spec is not None and symbol_spec.lot_step > 0:
                # Explicit volume: snap down to the lot step, but never silently clamp — out of range is rejected below.
                volume = round(math.floor(volume / symbol_spec.lot_step + 1e-9) * symbol_spec.lot_step, 8)

        if volume is None or volume <= 0:
            decision.reject("LOT_OUT_OF_RANGE", VIOLATIONS["LOT_OUT_OF_RANGE"])
        else:
            if volume < min_lot - 1e-12 or volume > max_lot + 1e-12:
                decision.reject("LOT_OUT_OF_RANGE", f"Volume {volume} outside [{min_lot}, {max_lot}]")
            if symbol_spec is not None and (
                volume < symbol_spec.min_lot - 1e-12 or volume > symbol_spec.max_lot + 1e-12
            ):
                decision.reject(
                    "LOT_OUT_OF_RANGE",
                    f"Volume {volume} outside symbol limits [{symbol_spec.min_lot}, {symbol_spec.max_lot}]",
                )
        computed["volume"] = volume
        computed["sl"] = sl
        computed["tp"] = tp

    decision.computed = computed
    return decision


def profile_to_dict(profile) -> dict[str, Any]:  # noqa: ANN001 (RiskProfile ORM)
    return {
        "sizing_mode": profile.sizing_mode,
        "fixed_lot": profile.fixed_lot,
        "risk_percent": profile.risk_percent,
        "min_lot": profile.min_lot,
        "max_lot": profile.max_lot,
        "max_daily_loss_percent": profile.max_daily_loss_percent,
        "max_drawdown_percent": profile.max_drawdown_percent,
        "max_open_positions": profile.max_open_positions,
        "require_stop_loss": profile.require_stop_loss,
        "schedule_enabled": profile.schedule_enabled,
        "schedule_timezone": profile.schedule_timezone,
        "schedule": list(profile.schedule or []),
        "break_even_enabled": profile.break_even_enabled,
        "break_even_trigger_points": profile.break_even_trigger_points,
        "break_even_offset_points": profile.break_even_offset_points,
        "trailing_enabled": profile.trailing_enabled,
        "trailing_start_points": profile.trailing_start_points,
        "trailing_distance_points": profile.trailing_distance_points,
    }


def account_day_key(now: datetime | None = None) -> str:
    return (now or utcnow()).strftime("%Y-%m-%d")


def risk_status(
    *,
    account,  # noqa: ANN001 BrokerAccount
    profile,  # noqa: ANN001 RiskProfile
    open_positions: int,
    now: datetime | None = None,
) -> dict[str, Any]:
    loss_pct = daily_loss_percent(account.day_start_equity, account.equity)
    dd_pct = drawdown_percent(account.peak_equity, account.equity)
    within = (
        is_within_schedule(profile.schedule or [], profile.schedule_timezone, now) if profile.schedule_enabled else True
    )
    reasons: list[str] = []
    if not account.trading_enabled:
        reasons.append(VIOLATIONS["TRADING_DISABLED"])
    if loss_pct >= profile.max_daily_loss_percent and loss_pct > 0:
        reasons.append(VIOLATIONS["MAX_DAILY_LOSS_REACHED"])
    if dd_pct >= profile.max_drawdown_percent and dd_pct > 0:
        reasons.append(VIOLATIONS["MAX_DRAWDOWN_REACHED"])
    if open_positions >= profile.max_open_positions:
        reasons.append(VIOLATIONS["MAX_POSITIONS_EXCEEDED"])
    if profile.schedule_enabled and not within:
        reasons.append(VIOLATIONS["OUTSIDE_SCHEDULE"])
    return {
        "account_id": account.id,
        "trading_enabled": account.trading_enabled,
        "open_positions": open_positions,
        "max_open_positions": profile.max_open_positions,
        "daily_loss_percent": round(loss_pct, 4),
        "max_daily_loss_percent": profile.max_daily_loss_percent,
        "drawdown_percent": round(dd_pct, 4),
        "max_drawdown_percent": profile.max_drawdown_percent,
        "within_schedule": within,
        "schedule_enabled": profile.schedule_enabled,
        "limits_ok": not reasons,
        "reasons": reasons,
    }


__all__ = [
    "RiskDecision",
    "SymbolSpec",
    "VIOLATIONS",
    "evaluate",
    "is_within_schedule",
    "round_volume",
    "size_lot_by_risk",
    "daily_loss_percent",
    "drawdown_percent",
    "profile_to_dict",
    "risk_status",
    "account_day_key",
    "dtime",
]
