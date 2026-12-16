from __future__ import annotations

from datetime import datetime
from typing import Any

from pydantic import BaseModel

from app.schemas.accounts import AccountOut


class EquityPoint(BaseModel):
    time: datetime
    balance: float
    equity: float


class PositionSummary(BaseModel):
    open_positions: int
    floating_pnl: float
    buy_count: int = 0
    sell_count: int = 0


class DashboardSummary(BaseModel):
    accounts: list[AccountOut]
    active_account: AccountOut | None
    positions: PositionSummary
    today_pnl: float
    equity_curve: list[EquityPoint]
    active_strategies: int
    recent_commands: list[dict[str, Any]]
    risk_status: dict[str, Any] | None
    market: list[dict[str, Any]]
    generated_at: datetime
