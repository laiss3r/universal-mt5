"""Bot configuration and status schemas."""

from __future__ import annotations

from typing import Any

from pydantic import BaseModel, Field


class BotConfigIn(BaseModel):
    symbol: str = "XAUUSD"
    strategy: str = "chris1_scalper"
    timeframe: str = "M1"
    lot: float = Field(default=0.01, gt=0)
    min_lot: float = Field(default=0.01, gt=0)
    max_lot: float = Field(default=0.5, gt=0)
    risk_percent: float = Field(default=1.0, gt=0, le=100)
    max_open_positions: int = Field(default=5, ge=1, le=100)
    max_positions_per_symbol: int = Field(default=3, ge=1, le=100)
    max_total_lots: float = Field(default=5.0, gt=0)
    max_daily_loss_percent: float = Field(default=5.0, gt=0, le=100)
    max_drawdown_percent: float = Field(default=15.0, gt=0, le=100)
    max_consecutive_losses: int = Field(default=4, ge=1, le=100)
    take_profit_points: float = Field(default=0.0, ge=0)
    stop_loss_points: float = Field(default=0.0, ge=0)
    max_hold_seconds: float = Field(default=300.0, ge=0)
    partial_close_points: float = Field(default=0.0, ge=0)
    partial_close_ratio: float = Field(default=0.5, gt=0, le=1)
    close_on_reverse: bool = True
    daily_profit_target: float = Field(default=300.0, ge=0)
    session_start: str | None = Field(default=None, pattern=r"^\d{2}:\d{2}$")
    session_end: str | None = Field(default=None, pattern=r"^\d{2}:\d{2}$")
    live_enabled: bool = False


class BotStatus(BaseModel):
    status: str
    symbol: str
    strategy: str
    timeframe: str
    live_enabled: bool
    started_at: str | None
    duration: str
    stats: dict[str, Any]
