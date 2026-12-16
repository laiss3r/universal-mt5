from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field, model_validator

from app.schemas.common import OrmModel

Side = Literal["buy", "sell"]


class OrderRequest(BaseModel):
    """Manual market order. SL/TP are absolute prices (0 = none)."""

    account_id: str
    symbol: str = Field(min_length=1, max_length=32)
    side: Side
    volume: float | None = Field(default=None, gt=0, description="Omit to size by the risk profile (risk_percent mode)")
    sl: float | None = Field(default=None, ge=0)
    tp: float | None = Field(default=None, ge=0)
    client_order_id: str | None = Field(default=None, max_length=64, description="Idempotency key")
    comment: str = Field(default="", max_length=100)

    @model_validator(mode="after")
    def _sl_tp_sanity(self) -> OrderRequest:
        if self.sl and self.tp and self.sl == self.tp:
            raise ValueError("stop loss and take profit cannot be identical")
        return self


class ClosePositionRequest(BaseModel):
    account_id: str
    ticket: int = Field(gt=0)
    volume: float | None = Field(default=None, gt=0, description="Partial close volume; omit for full")
    client_order_id: str | None = Field(default=None, max_length=64)


class ModifyPositionRequest(BaseModel):
    account_id: str
    sl: float | None = Field(default=None, ge=0)
    tp: float | None = Field(default=None, ge=0)

    @model_validator(mode="after")
    def _not_empty(self) -> ModifyPositionRequest:
        if self.sl is None and self.tp is None:
            raise ValueError("sl or tp is required")
        return self


class EmergencyStopRequest(BaseModel):
    account_id: str | None = Field(default=None, description="Omit to stop every account")
    close_all: bool = False


class CommandOut(OrmModel):
    id: str
    account_id: str
    client_order_id: str
    action: str
    side: str
    symbol: str
    volume: float
    sl: float
    tp: float
    position_ticket: int
    source: str
    is_automated: bool
    status: str
    reason: str
    risk_check: dict[str, Any]
    result: dict[str, Any]
    created_at: datetime
    dispatched_at: datetime | None
    completed_at: datetime | None


class PositionOut(OrmModel):
    id: str
    account_id: str
    ticket: int
    symbol: str
    side: str
    volume: float
    open_price: float
    current_price: float
    sl: float
    tp: float
    profit: float
    swap: float
    commission: float
    net_profit: float = 0.0
    magic: int
    comment: str
    opened_at: datetime
    updated_at: datetime


class DealOut(OrmModel):
    id: str
    account_id: str
    deal_ticket: int
    order_ticket: int
    symbol: str
    side: str
    entry: str
    volume: float
    price: float
    profit: float
    commission: float
    swap: float
    balance: float
    net_profit: float = 0.0
    magic: int
    comment: str
    reason: str
    occurred_at: datetime


class HistorySummary(BaseModel):
    total_deals: int
    closed_trades: int
    net_profit: float
    gross_profit: float
    gross_loss: float
    win_rate: float
    profit_factor: float
    commission: float
    swap: float
