"""CHRIS1 SCALPER — an autonomous XAUUSD (gold) scalping strategy.

This is an independent, fully-specified strategy inspired by the *behaviour* of popular gold-scalping
bots (fast momentum + short-term trend + breakout entries). It is NOT a reproduction of any
proprietary third-party algorithm.

Every signal is derived from measurable market state (EMA trend, RSI/MACD momentum, breakout,
ATR volatility, spread). It never alternates BUY/SELL randomly: a signal is emitted only when the
configured confirmations agree.
"""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any

from app.services import indicators as ind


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
    side: str  # "buy" | "sell"
    confidence: float  # 0..1
    reason: str
    bar_time: int
    sl: float | None = None
    tp: float | None = None
    indicators: dict[str, Any] | None = None


@dataclass
class Chris1Config:
    ema_fast: int = 9
    ema_slow: int = 21
    rsi_period: int = 14
    rsi_bull: float = 52.0
    rsi_bear: float = 48.0
    macd_fast: int = 12
    macd_slow: int = 26
    macd_signal: int = 9
    atr_period: int = 14
    breakout_lookback: int = 20
    min_atr_ratio: float = 0.0002  # ATR / price (0.02%); skip dead, non-moving markets
    max_spread_points: float = 50.0  # skip entries when the spread is too wide
    sl_atr_mult: float = 1.2
    tp_atr_mult: float = 2.0
    min_confirmations: int = 3  # how many of (trend, momentum, breakout, volatility) must agree


class Chris1Scalper:
    """XAUUSD gold scalper. Pure, deterministic, unit-testable."""

    def __init__(self, config: Chris1Config | None = None):
        self.config = config or Chris1Config()

    def generate(
        self,
        bars: Sequence[Bar],
        *,
        spread_points: float = 0.0,
        digits: int = 2,
    ) -> Signal | None:
        c = self.config
        closes = [b.close for b in bars]
        highs = [b.high for b in bars]
        lows = [b.low for b in bars]
        if len(closes) < max(c.ema_slow, c.breakout_lookback, c.macd_slow) + 5:
            return None

        ema_f = ind.ema(closes, c.ema_fast)
        ema_s = ind.ema(closes, c.ema_slow)
        rsi = ind.rsi(closes, c.rsi_period)
        _macd_line, _sig_line, hist = ind.macd(closes, c.macd_fast, c.macd_slow, c.macd_signal)
        atr = ind.atr(highs, lows, closes, c.atr_period)

        last = closes[-1]
        prev = closes[-2]
        ef, es = ema_f[-1], ema_s[-1]
        r = rsi[-1]
        h = hist[-1]
        a = atr[-1]
        if None in (ef, es, r, h, a):
            return None

        # --- volatility gate: skip dead or chaotic markets
        atr_ratio = a / last if last else 0.0
        if atr_ratio < c.min_atr_ratio:
            return None
        # --- spread gate: skip when the spread is too wide to scalp
        if spread_points > c.max_spread_points:
            return None

        # --- confirmations (each measurable)
        trend_up = ef > es and last > ef
        trend_down = ef < es and last < ef
        momentum_up = r >= c.rsi_bull and h > -1e-9  # non-negative MACD histogram (float-tolerant)
        momentum_down = r <= c.rsi_bear and h < 1e-9
        prior_high = max(highs[-c.breakout_lookback - 1 : -1])
        prior_low = min(lows[-c.breakout_lookback - 1 : -1])
        breakout_up = prev <= prior_high and last > prior_high
        breakout_down = prev >= prior_low and last < prior_low
        volatility_ok = True  # already gated above

        buy_score = sum([trend_up, momentum_up, breakout_up, volatility_ok])
        sell_score = sum([trend_down, momentum_down, breakout_down, volatility_ok])

        if buy_score < c.min_confirmations and sell_score < c.min_confirmations:
            return None
        if buy_score == sell_score:
            return None  # never fire on ambiguity

        side = "buy" if buy_score > sell_score else "sell"
        confirm = buy_score if side == "buy" else sell_score

        # ATR-based protective stops (protective, never martingale)
        if side == "buy":
            sl = round(last - c.sl_atr_mult * a, digits)
            tp = round(last + c.tp_atr_mult * a, digits)
        else:
            sl = round(last + c.sl_atr_mult * a, digits)
            tp = round(last - c.tp_atr_mult * a, digits)

        parts = []
        if trend_up or trend_down:
            parts.append("trend")
        if momentum_up or momentum_down:
            parts.append("momentum")
        if breakout_up or breakout_down:
            parts.append("breakout")
        return Signal(
            side=side,
            confidence=round(confirm / 4.0, 2),
            reason=f"CHRIS1 SCALPER: {' + '.join(parts)} aligned ({side.upper()})",
            bar_time=bars[-1].time,
            sl=sl,
            tp=tp,
            indicators={
                "ema_fast": round(ef, digits),
                "ema_slow": round(es, digits),
                "rsi": round(r, 2),
                "macd_hist": round(h, digits + 2),
                "atr": round(a, digits),
                "atr_ratio": round(atr_ratio, 5),
                "spread_points": spread_points,
                "confirmations": confirm,
            },
        )
