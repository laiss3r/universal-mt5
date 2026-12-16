"""Trading strategies. Each strategy turns a list of closed bars into at most one Signal.

Strategies never talk to the database or the command queue — they are pure so they can be unit-tested,
backtested and run in shadow mode. Execution is the exclusive responsibility of StrategyRunner, which
routes every signal through the risk engine (see command_service).
"""

from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from typing import Any

from app.services import indicators as ind

STRATEGY_TYPES = ("ma_cross", "rsi", "macd", "bollinger", "breakout", "trend_follow", "price_action")


@dataclass(frozen=True)
class Bar:
    time: int
    open: float
    high: float
    low: float
    close: float
    volume: int = 0


@dataclass
class Signal:
    side: str  # buy | sell
    confidence: float  # 0..1
    reason: str
    bar_time: int
    sl: float | None = None
    tp: float | None = None
    indicators: dict[str, Any] = field(default_factory=dict)


def _cross_up(prev_a: float | None, prev_b: float | None, a: float | None, b: float | None) -> bool:
    return None not in (prev_a, prev_b, a, b) and prev_a <= prev_b and a > b  # type: ignore[operator]


def _cross_down(prev_a: float | None, prev_b: float | None, a: float | None, b: float | None) -> bool:
    return None not in (prev_a, prev_b, a, b) and prev_a >= prev_b and a < b  # type: ignore[operator]


def _atr_stops(
    bars: list[Bar], side: str, entry: float, sl_mult: float, tp_mult: float, atr_period: int
) -> tuple[float | None, float | None]:
    closes = [b.close for b in bars]
    highs = [b.high for b in bars]
    lows = [b.low for b in bars]
    atr_vals = ind.atr(highs, lows, closes, atr_period)
    a = atr_vals[-1]
    if a is None or a <= 0:
        return None, None
    if side == "buy":
        return round(entry - sl_mult * a, 8), round(entry + tp_mult * a, 8)
    return round(entry + sl_mult * a, 8), round(entry - tp_mult * a, 8)


class Strategy(ABC):
    type: str = "base"
    default_params: dict[str, Any] = {}

    def __init__(self, params: dict[str, Any] | None = None):
        self.params = self.validate_params(params or {})

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        out = dict(cls.default_params)
        for key in cls.default_params:
            if key in params and params[key] is not None:
                out[key] = params[key]
        return out

    @staticmethod
    def _num(params: dict[str, Any], key: str, lo: float, hi: float, is_int: bool = False) -> float | int:
        try:
            v = float(params[key])
        except (TypeError, ValueError, KeyError) as exc:
            raise ValueError(f"parameter {key} must be a number") from exc
        v = min(max(v, lo), hi)
        return int(round(v)) if is_int else v

    @abstractmethod
    def min_bars(self) -> int: ...

    @abstractmethod
    def generate(self, bars: list[Bar]) -> Signal | None: ...


class MaCrossStrategy(Strategy):
    type = "ma_cross"
    default_params = {"fast": 20, "slow": 50, "sl_atr": 1.5, "tp_atr": 3.0, "atr_period": 14}

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["fast"] = cls._num(p, "fast", 2, 200, is_int=True)
        p["slow"] = cls._num(p, "slow", 5, 400, is_int=True)
        if p["slow"] <= p["fast"]:
            p["slow"] = p["fast"] + 1
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["slow"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        if len(bars) < self.min_bars():
            return None
        closes = [b.close for b in bars]
        fast = ind.ema(closes, int(self.params["fast"]))
        slow = ind.ema(closes, int(self.params["slow"]))
        side = None
        if _cross_up(fast[-2], slow[-2], fast[-1], slow[-1]):
            side = "buy"
        elif _cross_down(fast[-2], slow[-2], fast[-1], slow[-1]):
            side = "sell"
        if side is None:
            return None
        sl, tp = _atr_stops(
            bars,
            side,
            closes[-1],
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.6,
            reason=f"EMA{self.params['fast']} crossed {'above' if side == 'buy' else 'below'} EMA{self.params['slow']}",
            bar_time=bars[-1].time,
            sl=sl,
            tp=tp,
            indicators={"ema_fast": fast[-1], "ema_slow": slow[-1], "close": closes[-1]},
        )


class RsiStrategy(Strategy):
    type = "rsi"
    default_params = {
        "period": 14,
        "oversold": 30.0,
        "overbought": 70.0,
        "sl_atr": 1.5,
        "tp_atr": 2.5,
        "atr_period": 14,
    }

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["period"] = cls._num(p, "period", 2, 100, is_int=True)
        p["oversold"] = cls._num(p, "oversold", 1, 49)
        p["overbought"] = cls._num(p, "overbought", 51, 99)
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["period"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        if len(bars) < self.min_bars():
            return None
        closes = [b.close for b in bars]
        values = ind.rsi(closes, int(self.params["period"]))
        prev, cur = values[-2], values[-1]
        if prev is None or cur is None:
            return None
        os, ob = float(self.params["oversold"]), float(self.params["overbought"])
        side = None
        if prev < os <= cur:
            side = "buy"
        elif prev > ob >= cur:
            side = "sell"
        if side is None:
            return None
        sl, tp = _atr_stops(
            bars,
            side,
            closes[-1],
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.55,
            reason=(
                f"RSI{self.params['period']} {'recovered above' if side == 'buy' else 'fell below'} "
                f"{os if side == 'buy' else ob}"
            ),
            bar_time=bars[-1].time,
            sl=sl,
            tp=tp,
            indicators={"rsi": cur, "close": closes[-1]},
        )


class MacdStrategy(Strategy):
    type = "macd"
    default_params = {
        "fast": 12,
        "slow": 26,
        "signal": 9,
        "require_zero_filter": False,
        "sl_atr": 1.5,
        "tp_atr": 3.0,
        "atr_period": 14,
    }

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["fast"] = cls._num(p, "fast", 2, 100, is_int=True)
        p["slow"] = cls._num(p, "slow", 5, 200, is_int=True)
        if p["slow"] <= p["fast"]:
            p["slow"] = p["fast"] + 1
        p["signal"] = cls._num(p, "signal", 2, 50, is_int=True)
        p["require_zero_filter"] = bool(p["require_zero_filter"])
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["slow"]) + int(self.params["signal"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        if len(bars) < self.min_bars():
            return None
        closes = [b.close for b in bars]
        line, sig, hist = ind.macd(
            closes, int(self.params["fast"]), int(self.params["slow"]), int(self.params["signal"])
        )
        side = None
        if _cross_up(hist[-2], 0, hist[-1], 0) or (
            hist[-2] is not None and hist[-2] <= 0 and hist[-1] is not None and hist[-1] > 0
        ):
            side = "buy"
        elif hist[-2] is not None and hist[-2] >= 0 and hist[-1] is not None and hist[-1] < 0:
            side = "sell"
        if side is None:
            return None
        if self.params["require_zero_filter"]:
            if side == "buy" and not (line[-1] is not None and line[-1] > 0):
                return None
            if side == "sell" and not (line[-1] is not None and line[-1] < 0):
                return None
        sl, tp = _atr_stops(
            bars,
            side,
            closes[-1],
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.55,
            reason=f"MACD histogram turned {'positive' if side == 'buy' else 'negative'}",
            bar_time=bars[-1].time,
            sl=sl,
            tp=tp,
            indicators={"macd": line[-1], "signal": sig[-1], "hist": hist[-1]},
        )


class BollingerStrategy(Strategy):
    type = "bollinger"
    default_params = {"period": 20, "dev": 2.0, "sl_atr": 1.5, "tp_atr": 2.5, "atr_period": 14}

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["period"] = cls._num(p, "period", 5, 100, is_int=True)
        p["dev"] = cls._num(p, "dev", 0.5, 5)
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["period"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        if len(bars) < self.min_bars():
            return None
        closes = [b.close for b in bars]
        mid, upper, lower = ind.bollinger(closes, int(self.params["period"]), float(self.params["dev"]))
        side = None
        if lower[-2] is not None and closes[-2] < lower[-2] and lower[-1] is not None and closes[-1] >= lower[-1]:
            side = "buy"
        elif upper[-2] is not None and closes[-2] > upper[-2] and upper[-1] is not None and closes[-1] <= upper[-1]:
            side = "sell"
        if side is None:
            return None
        sl, tp = _atr_stops(
            bars,
            side,
            closes[-1],
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.5,
            reason=f"Price re-entered the Bollinger band from {'below' if side == 'buy' else 'above'}",
            bar_time=bars[-1].time,
            sl=sl,
            tp=tp,
            indicators={"bb_mid": mid[-1], "bb_upper": upper[-1], "bb_lower": lower[-1]},
        )


class BreakoutStrategy(Strategy):
    type = "breakout"
    default_params = {"lookback": 20, "sl_atr": 1.5, "tp_atr": 3.0, "atr_period": 14}

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["lookback"] = cls._num(p, "lookback", 5, 200, is_int=True)
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["lookback"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        n = int(self.params["lookback"])
        if len(bars) < self.min_bars():
            return None
        prior = bars[:-1][-n:]
        prior_high = max(b.high for b in prior)
        prior_low = min(b.low for b in prior)
        last = bars[-1]
        side = None
        if last.close > prior_high:
            side = "buy"
        elif last.close < prior_low:
            side = "sell"
        if side is None:
            return None
        sl, tp = _atr_stops(
            bars,
            side,
            last.close,
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.6,
            reason=(
                f"Close broke the {n}-bar {'high' if side == 'buy' else 'low'} "
                f"({prior_high if side == 'buy' else prior_low:.5f})"
            ),
            bar_time=last.time,
            sl=sl,
            tp=tp,
            indicators={"prior_high": prior_high, "prior_low": prior_low, "close": last.close},
        )


class TrendFollowStrategy(Strategy):
    type = "trend_follow"
    default_params = {"fast": 20, "slow": 50, "sl_atr": 2.0, "tp_atr": 4.0, "atr_period": 14}

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["fast"] = cls._num(p, "fast", 2, 200, is_int=True)
        p["slow"] = cls._num(p, "slow", 5, 400, is_int=True)
        if p["slow"] <= p["fast"]:
            p["slow"] = p["fast"] + 1
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["slow"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        if len(bars) < self.min_bars():
            return None
        closes = [b.close for b in bars]
        fast = ind.ema(closes, int(self.params["fast"]))
        slow = ind.ema(closes, int(self.params["slow"]))
        if None in (fast[-1], slow[-1], fast[-2]):
            return None
        side = None
        if fast[-1] > slow[-1] and closes[-2] < fast[-2] and closes[-1] > fast[-1]:  # uptrend pullback reclaimed
            side = "buy"
        elif fast[-1] < slow[-1] and closes[-2] > fast[-2] and closes[-1] < fast[-1]:
            side = "sell"
        if side is None:
            return None
        sl, tp = _atr_stops(
            bars,
            side,
            closes[-1],
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.55,
            reason=(
                f"Trend {'up' if side == 'buy' else 'down'} (EMA{self.params['fast']} vs EMA{self.params['slow']}), "
                "pullback reclaimed"
            ),
            bar_time=bars[-1].time,
            sl=sl,
            tp=tp,
            indicators={"ema_fast": fast[-1], "ema_slow": slow[-1], "close": closes[-1]},
        )


class PriceActionStrategy(Strategy):
    type = "price_action"
    default_params = {"body_atr": 0.5, "sl_atr": 1.5, "tp_atr": 2.0, "atr_period": 14}

    @classmethod
    def validate_params(cls, params: dict[str, Any]) -> dict[str, Any]:
        p = super().validate_params(params)
        p["body_atr"] = cls._num(p, "body_atr", 0.05, 5)
        p["sl_atr"] = cls._num(p, "sl_atr", 0.1, 20)
        p["tp_atr"] = cls._num(p, "tp_atr", 0.1, 40)
        p["atr_period"] = cls._num(p, "atr_period", 2, 100, is_int=True)
        return p

    def min_bars(self) -> int:
        return int(self.params["atr_period"]) + 3

    def generate(self, bars: list[Bar]) -> Signal | None:
        if len(bars) < self.min_bars():
            return None
        closes = [b.close for b in bars]
        a = ind.atr([b.high for b in bars], [b.low for b in bars], closes, int(self.params["atr_period"]))[-1]
        if a is None:
            return None
        prev, last = bars[-2], bars[-1]
        last_body = abs(last.close - last.open)
        side = None
        if last_body < float(self.params["body_atr"]) * a:
            return None
        if prev.close < prev.open and last.close > last.open and last.close >= prev.open and last.open <= prev.close:
            side = "buy"  # bullish engulfing
        elif prev.close > prev.open and last.close < last.open and last.close <= prev.open and last.open >= prev.close:
            side = "sell"  # bearish engulfing
        if side is None:
            return None
        sl, tp = _atr_stops(
            bars,
            side,
            closes[-1],
            float(self.params["sl_atr"]),
            float(self.params["tp_atr"]),
            int(self.params["atr_period"]),
        )
        return Signal(
            side=side,
            confidence=0.5,
            reason=(
                f"{'Bullish' if side == 'buy' else 'Bearish'} engulfing candle with body {last_body:.5f} (ATR {a:.5f})"
            ),
            bar_time=last.time,
            sl=sl,
            tp=tp,
            indicators={"atr": a, "body": last_body},
        )


_REGISTRY: dict[str, type[Strategy]] = {
    cls.type: cls
    for cls in (
        MaCrossStrategy,
        RsiStrategy,
        MacdStrategy,
        BollingerStrategy,
        BreakoutStrategy,
        TrendFollowStrategy,
        PriceActionStrategy,
    )
}


def build(strategy_type: str, params: dict[str, Any] | None) -> Strategy:
    cls = _REGISTRY.get(strategy_type)
    if cls is None:
        raise ValueError(f"Unknown strategy type '{strategy_type}'. Supported: {', '.join(STRATEGY_TYPES)}")
    return cls(params)


def available_strategies() -> list[dict[str, Any]]:
    return [
        {"type": c.type, "default_params": dict(c.default_params), "min_bars": c().min_bars()}
        for c in _REGISTRY.values()
    ]


__all__ = ["Bar", "Signal", "Strategy", "build", "available_strategies", "STRATEGY_TYPES"] + [
    c.__name__ for c in _REGISTRY.values()
]
