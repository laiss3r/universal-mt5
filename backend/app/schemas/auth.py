from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field, field_validator

BrokerName = Literal["deriv", "exness", "xm", "ic_markets", "pepperstone", "other"]
AccountType = Literal["demo", "real", "contest"]


class PairRequest(BaseModel):
    """Create a relay channel for a trading account. No login credentials are sent or stored."""

    name: str = Field(min_length=2, max_length=80)
    broker: BrokerName = "other"
    account_type: AccountType = "demo"
    currency: str = Field(default="USD", min_length=3, max_length=8)
    leverage: int = Field(default=0, ge=0)

    @field_validator("currency")
    @classmethod
    def _upper(cls, v: str) -> str:
        return v.upper().strip()


class PairResponse(BaseModel):
    account_id: str
    api_secret: str  # shown once, stored on-device (and in the EA terminal)
    name: str


class TokenRequest(BaseModel):
    """Exchange the on-device pairing secret for a short-lived account token (the local 'login')."""

    account_id: str = Field(min_length=8)
    api_secret: str = Field(min_length=16)


class AccountToken(BaseModel):
    access_token: str
    token_type: str = "bearer"
    expires_in: int
    account_id: str
