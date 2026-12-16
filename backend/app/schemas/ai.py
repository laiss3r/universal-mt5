from __future__ import annotations

from datetime import datetime
from typing import Any

from pydantic import BaseModel, Field

from app.schemas.common import OrmModel


class AnalysisRequest(BaseModel):
    symbol: str = Field(min_length=1, max_length=32)
    timeframe: str = "M15"
    account_id: str | None = Field(default=None, description="Include this account's performance and risk context")
    question: str = Field(default="", max_length=1000)


class IndicatorSnapshot(BaseModel):
    close: float
    sma20: float | None
    sma50: float | None
    ema12: float | None
    ema26: float | None
    rsi14: float | None
    macd: float | None
    macd_signal: float | None
    macd_hist: float | None
    bb_upper: float | None
    bb_lower: float | None
    atr14: float | None
    high20: float | None
    low20: float | None


class AnalysisResult(BaseModel):
    symbol: str
    timeframe: str
    provider: str
    model: str
    generated_at: datetime
    summary: str
    trend: str
    momentum: str
    volatility: str
    indicators: IndicatorSnapshot
    key_levels: list[dict[str, Any]]
    signal_explanations: list[str]
    strategy_recommendations: list[str]
    risk_analysis: list[str]
    performance_summary: str | None
    disclaimer: str
    fallback: bool = False


class AiAnalysisOut(OrmModel):
    id: str
    account_id: str | None
    symbol: str
    timeframe: str
    question: str
    provider: str
    model: str
    result: dict[str, Any]
    created_at: datetime
