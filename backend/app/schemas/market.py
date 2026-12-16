from __future__ import annotations

from datetime import datetime

from pydantic import BaseModel

from app.schemas.common import OrmModel


class CandleOut(OrmModel):
    symbol: str
    timeframe: str
    time: int
    open: float
    high: float
    low: float
    close: float
    tick_volume: int


class SymbolInfoOut(OrmModel):
    symbol: str
    description: str
    digits: int
    point: float
    tick_size: float
    tick_value: float
    lot_step: float
    min_lot: float
    max_lot: float
    contract_size: float
    bid: float
    ask: float
    spread: int
    trading_mode: str
    updated_at: datetime


class SymbolOut(BaseModel):
    symbol: str
    bid: float = 0.0
    ask: float = 0.0
    digits: int = 5
    last_price: float = 0.0
    last_change: float = 0.0
    last_change_percent: float = 0.0
    last_time: int = 0
    timeframes: list[str] = []


class MarketOverview(BaseModel):
    symbols: list[SymbolOut]
    generated_at: datetime
