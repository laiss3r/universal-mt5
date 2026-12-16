"""Pure technical-indicator functions over sequences of floats. No numpy dependency on purpose.

Every function returns a list aligned with the input (None where not yet defined) so results can be
inspected per bar. They are deterministic and unit-tested against hand-computed values.
"""

from __future__ import annotations

from math import isfinite
from statistics import fmean, pstdev


def sma(values: list[float], period: int) -> list[float | None]:
    out: list[float | None] = [None] * len(values)
    if period <= 0:
        return out
    window_sum = 0.0
    for i, v in enumerate(values):
        window_sum += v
        if i >= period:
            window_sum -= values[i - period]
        if i >= period - 1:
            out[i] = window_sum / period
    return out


def ema(values: list[float], period: int) -> list[float | None]:
    out: list[float | None] = [None] * len(values)
    if period <= 0 or len(values) < period:
        return out
    k = 2.0 / (period + 1)
    seed = fmean(values[:period])
    out[period - 1] = seed
    prev = seed
    for i in range(period, len(values)):
        prev = values[i] * k + prev * (1 - k)
        out[i] = prev
    return out


def rsi(values: list[float], period: int = 14) -> list[float | None]:
    """Wilder's RSI."""
    out: list[float | None] = [None] * len(values)
    if period <= 0 or len(values) <= period:
        return out
    gains = 0.0
    losses = 0.0
    for i in range(1, period + 1):
        change = values[i] - values[i - 1]
        gains += max(change, 0.0)
        losses += max(-change, 0.0)
    avg_gain = gains / period
    avg_loss = losses / period
    out[period] = _rsi_value(avg_gain, avg_loss)
    for i in range(period + 1, len(values)):
        change = values[i] - values[i - 1]
        avg_gain = (avg_gain * (period - 1) + max(change, 0.0)) / period
        avg_loss = (avg_loss * (period - 1) + max(-change, 0.0)) / period
        out[i] = _rsi_value(avg_gain, avg_loss)
    return out


def _rsi_value(avg_gain: float, avg_loss: float) -> float:
    if avg_loss == 0:
        return 100.0 if avg_gain > 0 else 50.0
    rs = avg_gain / avg_loss
    return 100.0 - 100.0 / (1.0 + rs)


def macd(
    values: list[float], fast: int = 12, slow: int = 26, signal: int = 9
) -> tuple[list[float | None], list[float | None], list[float | None]]:
    ema_fast = ema(values, fast)
    ema_slow = ema(values, slow)
    line: list[float | None] = [
        (f - s) if (f is not None and s is not None) else None for f, s in zip(ema_fast, ema_slow, strict=True)
    ]
    # Signal line = EMA of the macd line over defined values.
    defined = [(i, v) for i, v in enumerate(line) if v is not None]
    sig: list[float | None] = [None] * len(values)
    if len(defined) >= signal:
        seed_values = [v for _, v in defined[:signal]]
        k = 2.0 / (signal + 1)
        prev = fmean(seed_values)
        sig[defined[signal - 1][0]] = prev
        for i, v in defined[signal:]:
            prev = v * k + prev * (1 - k)
            sig[i] = prev
    hist = [(lv - sv) if (lv is not None and sv is not None) else None for lv, sv in zip(line, sig, strict=True)]
    return line, sig, hist


def bollinger(
    values: list[float], period: int = 20, dev: float = 2.0
) -> tuple[list[float | None], list[float | None], list[float | None]]:
    mid = sma(values, period)
    upper: list[float | None] = [None] * len(values)
    lower: list[float | None] = [None] * len(values)
    for i in range(period - 1, len(values)):
        if mid[i] is None:
            continue
        window = values[i - period + 1 : i + 1]
        sd = pstdev(window)
        upper[i] = mid[i] + dev * sd  # type: ignore[operator]
        lower[i] = mid[i] - dev * sd  # type: ignore[operator]
    return mid, upper, lower


def true_range(high: list[float], low: list[float], close: list[float]) -> list[float]:
    tr = [high[0] - low[0]] if high else []
    for i in range(1, len(close)):
        tr.append(max(high[i] - low[i], abs(high[i] - close[i - 1]), abs(low[i] - close[i - 1])))
    return tr


def atr(high: list[float], low: list[float], close: list[float], period: int = 14) -> list[float | None]:
    """Wilder's ATR."""
    out: list[float | None] = [None] * len(close)
    if len(close) <= period:
        return out
    tr = true_range(high, low, close)
    prev = fmean(tr[1 : period + 1])
    out[period] = prev
    for i in range(period + 1, len(close)):
        prev = (prev * (period - 1) + tr[i]) / period
        out[i] = prev
    return out


def highest(values: list[float], period: int) -> float | None:
    if period <= 0 or len(values) < period:
        return None
    return max(values[-period:])


def lowest(values: list[float], period: int) -> float | None:
    if period <= 0 or len(values) < period:
        return None
    return min(values[-period:])


def pct_change(values: list[float], period: int = 1) -> float | None:
    if len(values) <= period or values[-period - 1] == 0:
        return None
    return (values[-1] - values[-period - 1]) / values[-period - 1] * 100.0


def is_finite(v: float | None) -> bool:
    return v is not None and isfinite(v)


__all__ = [
    "sma",
    "ema",
    "rsi",
    "macd",
    "bollinger",
    "atr",
    "true_range",
    "highest",
    "lowest",
    "pct_change",
    "is_finite",
]
