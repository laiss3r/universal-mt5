from __future__ import annotations

from datetime import datetime
from typing import Literal

from pydantic import BaseModel, Field, field_validator

from app.schemas.common import OrmModel

BrokerName = Literal["deriv", "exness", "xm", "ic_markets", "pepperstone", "other"]
AccountType = Literal["demo", "real", "contest"]


class AccountUpdate(BaseModel):
    """Display metadata only — login credentials (MT5 account/password/server) stay on-device."""

    name: str | None = Field(default=None, min_length=2, max_length=80)
    broker: BrokerName | None = None
    account_type: AccountType | None = None
    currency: str | None = Field(default=None, min_length=3, max_length=8)
    leverage: int | None = Field(default=None, ge=0)

    @field_validator("currency")
    @classmethod
    def _upper(cls, v: str | None) -> str | None:
        return v.upper().strip() if v else v


class AccountOut(OrmModel):
    id: str
    name: str
    broker: str
    account_type: str
    currency: str
    leverage: int
    status: str
    ea_secret_hint: str
    last_heartbeat_at: datetime | None
    last_error: str
    trading_enabled: bool
    balance: float
    equity: float
    margin: float
    free_margin: float
    open_positions: int = 0
    day_pnl: float = 0.0
    created_at: datetime


class AccountWithSecret(AccountOut):
    """Returned exactly once, when the account is paired or the secret is rotated."""

    ea_secret: str
