from __future__ import annotations

from datetime import datetime
from typing import Literal

from pydantic import BaseModel, Field, field_validator

from app.schemas.common import OrmModel

SIZING_MODES = Literal["fixed_lot", "risk_percent"]


class ScheduleWindow(BaseModel):
    days: list[int] = Field(min_length=1, max_length=7, description="ISO weekdays 1=Mon .. 7=Sun")
    start: str = Field(pattern=r"^([01]\d|2[0-3]):[0-5]\d$")
    end: str = Field(pattern=r"^([01]\d|2[0-3]):[0-5]\d$")

    @field_validator("days")
    @classmethod
    def _days(cls, v: list[int]) -> list[int]:
        if any(d < 1 or d > 7 for d in v):
            raise ValueError("days must be ISO weekdays 1..7")
        return sorted(set(v))


class RiskProfileIn(BaseModel):
    sizing_mode: SIZING_MODES = "fixed_lot"
    fixed_lot: float = Field(default=0.01, gt=0)
    risk_percent: float = Field(default=1.0, gt=0, le=100)
    min_lot: float = Field(default=0.01, gt=0)
    max_lot: float = Field(default=1.0, gt=0)
    max_daily_loss_percent: float = Field(default=5.0, gt=0, le=100)
    max_drawdown_percent: float = Field(default=15.0, gt=0, le=100)
    max_open_positions: int = Field(default=5, ge=1, le=100)
    require_stop_loss: bool = True
    schedule_enabled: bool = False
    schedule_timezone: str = "UTC"
    schedule: list[ScheduleWindow] = Field(default_factory=list)
    break_even_enabled: bool = False
    break_even_trigger_points: int = Field(default=200, ge=0)
    break_even_offset_points: int = Field(default=20, ge=0)
    trailing_enabled: bool = False
    trailing_start_points: int = Field(default=300, ge=0)
    trailing_distance_points: int = Field(default=150, ge=0)


class RiskProfileOut(RiskProfileIn, OrmModel):
    id: str
    account_id: str
    updated_at: datetime


class RiskStatus(BaseModel):
    account_id: str
    trading_enabled: bool
    open_positions: int
    max_open_positions: int
    daily_loss_percent: float
    max_daily_loss_percent: float
    drawdown_percent: float
    max_drawdown_percent: float
    within_schedule: bool
    schedule_enabled: bool
    limits_ok: bool
    reasons: list[str]
