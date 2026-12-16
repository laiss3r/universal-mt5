from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field, field_validator

from app.schemas.common import OrmModel

StrategyType = Literal["ma_cross", "rsi", "macd", "bollinger", "breakout", "trend_follow", "price_action"]
StrategyMode = Literal["shadow", "demo", "live"]
Timeframe = Literal["M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1"]


class StrategyCreate(BaseModel):
    account_id: str
    name: str = Field(min_length=2, max_length=80)
    strategy_type: StrategyType
    timeframe: Timeframe = "M15"
    symbols: list[str] = Field(min_length=1, max_length=20)
    params: dict[str, Any] = Field(default_factory=dict)
    mode: StrategyMode = "demo"
    is_active: bool = False

    @field_validator("symbols")
    @classmethod
    def _clean_symbols(cls, v: list[str]) -> list[str]:
        out = sorted({s.strip().upper() for s in v if s.strip()})
        if not out:
            raise ValueError("at least one symbol is required")
        return out


class StrategyUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=2, max_length=80)
    strategy_type: StrategyType | None = None
    timeframe: Timeframe | None = None
    symbols: list[str] | None = None
    params: dict[str, Any] | None = None
    mode: StrategyMode | None = None
    is_active: bool | None = None


class StrategyOut(OrmModel):
    id: str
    account_id: str
    name: str
    strategy_type: str
    timeframe: str
    symbols: list[str]
    params: dict[str, Any]
    mode: str
    is_active: bool
    last_signal: dict[str, Any]
    last_signal_bar: int
    last_evaluated_at: datetime | None
    stats: dict[str, Any]
    created_at: datetime
    updated_at: datetime


class SignalOut(BaseModel):
    side: str
    confidence: float
    reason: str
    bar_time: int
    sl: float | None
    tp: float | None
    strategy_id: str
    strategy_name: str
    symbol: str
    mode: str
    executed: bool = False
    command_id: str | None = None
    skipped_reason: str | None = None


class BacktestTrade(BaseModel):
    side: str
    entry_time: int
    entry_price: float
    exit_time: int
    exit_price: float
    exit_reason: str
    volume: float
    profit: float


class BacktestResult(BaseModel):
    strategy_id: str
    symbol: str
    timeframe: str
    bars: int
    trades: int
    wins: int
    losses: int
    win_rate: float
    net_profit: float
    gross_profit: float
    gross_loss: float
    profit_factor: float
    max_drawdown: float
    max_drawdown_percent: float
    trade_log: list[BacktestTrade]
