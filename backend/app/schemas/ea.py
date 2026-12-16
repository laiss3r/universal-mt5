"""Expert Advisor <-> backend protocol schemas."""

from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field, model_validator

from app.schemas.common import OrmModel

CommandStatus = Literal["filled", "rejected", "error"]


class EaAuthRequest(BaseModel):
    account_id: str = Field(min_length=8)
    api_secret: str = Field(min_length=16)
    client_version: str = Field(default="1.0.0", max_length=32)
    terminal: str = Field(default="", max_length=200)


class EaAuthResponse(BaseModel):
    token: str
    token_type: str = "bearer"
    expires_in: int
    account_login: int
    server: str
    account_currency: str
    poll_interval_ms: int
    sync_interval_seconds: int


class EaHeartbeatRequest(BaseModel):
    account_login: int
    server: str
    currency: str = "USD"
    balance: float
    equity: float
    margin: float = 0.0
    free_margin: float = 0.0
    leverage: int = 0
    open_positions: int = 0
    terminal: str = ""
    trading_allowed_by_terminal: bool = True


class EaHeartbeatResponse(BaseModel):
    server_time: datetime
    pending_commands: int
    trading_enabled: bool
    risk_limits: dict[str, Any]
    config: dict[str, Any]


class EaCommandOut(OrmModel):
    id: str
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
    comment: str
    status: str
    created_at: datetime
    expires_at: datetime

    @model_validator(mode="before")
    @classmethod
    def _from_orm(cls, data: Any) -> Any:
        """ORM TradingCommand exposes `reason`; the EA protocol calls it `comment`."""
        if hasattr(data, "reason") and not hasattr(data, "comment"):
            fields = {}
            for name in cls.model_fields:
                source = "reason" if name == "comment" else name
                if hasattr(data, source):
                    fields[name] = getattr(data, source)
            return fields
        return data


class EaCommandResult(BaseModel):
    status: CommandStatus
    ticket: int = 0
    deal_ticket: int = 0
    price: float = 0.0
    sl: float = 0.0
    tp: float = 0.0
    volume: float = 0.0
    retcode: str = ""
    message: str = ""
    position_ticket: int = 0


class EaPosition(BaseModel):
    ticket: int
    symbol: str
    side: Literal["buy", "sell"]
    volume: float
    open_price: float
    current_price: float = 0.0
    sl: float = 0.0
    tp: float = 0.0
    profit: float = 0.0
    swap: float = 0.0
    commission: float = 0.0
    magic: int = 0
    comment: str = ""
    opened_at: datetime


class EaPositionsSync(BaseModel):
    positions: list[EaPosition]
    full: bool = True


class EaDeal(BaseModel):
    deal_ticket: int
    order_ticket: int = 0
    symbol: str
    side: Literal["buy", "sell"]
    entry: Literal["in", "out", "inout"] = "in"
    volume: float
    price: float
    profit: float = 0.0
    commission: float = 0.0
    swap: float = 0.0
    balance: float = 0.0
    magic: int = 0
    comment: str = ""
    reason: str = ""
    occurred_at: datetime


class EaDealsSync(BaseModel):
    deals: list[EaDeal] = Field(default_factory=list, max_length=2000)


class EaCandle(BaseModel):
    time: int
    open: float
    high: float
    low: float
    close: float
    tick_volume: int = 0


class EaCandlesSync(BaseModel):
    symbol: str
    timeframe: str
    candles: list[EaCandle] = Field(min_length=1, max_length=2000)


class EaSymbolInfo(BaseModel):
    symbol: str
    description: str = ""
    digits: int = 5
    point: float
    tick_size: float
    tick_value: float
    lot_step: float
    min_lot: float
    max_lot: float
    contract_size: float
    bid: float = 0.0
    ask: float = 0.0
    spread: int = 0
    trading_mode: str = "enabled"


class EaSymbolsSync(BaseModel):
    symbols: list[EaSymbolInfo] = Field(min_length=1, max_length=200)


class EaConfig(BaseModel):
    candle_symbols: list[str]
    candle_timeframes: list[str]
    candle_bars: int
    poll_interval_ms: int
    sync_interval_seconds: int
    risk_limits: dict[str, Any]


class EaSessionOut(OrmModel):
    id: str
    ip: str
    terminal: str
    client_version: str
    connected_at: datetime
    last_seen_at: datetime
