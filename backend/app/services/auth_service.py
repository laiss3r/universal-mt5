"""Account pairing and token issuance.

There is no user registration or password login. An "account" here is a relay channel for one trading
account: it is created with a random pairing secret (returned once, stored on-device and in the EA) and
holds no login credentials. The app and EA exchange that secret for a short-lived account token — the
same way an MT5 terminal authenticates with locally-stored account credentials.
"""

from __future__ import annotations

from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import Unauthorized, Validation
from app.core.security import (
    constant_time_equals,
    create_account_token,
    generate_ea_secret,
    hash_ea_secret,
    secret_hint,
    validate_password_strength,
)
from app.db.models import BrokerAccount, RiskProfile
from app.schemas.auth import AccountToken, PairRequest, PairResponse


def verify_secret(stored_hash: str, provided: str) -> bool:
    return constant_time_equals(stored_hash, hash_ea_secret(provided))


async def pair_account(session: AsyncSession, req: PairRequest) -> PairResponse:
    """Create a new relay channel for a trading account. Stores no login credentials."""
    secret = generate_ea_secret()
    account = BrokerAccount(
        name=req.name.strip(),
        broker=req.broker,
        account_type=req.account_type,
        currency=(req.currency or "USD").upper(),
        leverage=req.leverage,
        ea_secret_hash=hash_ea_secret(secret),
        ea_secret_hint=secret_hint(secret),
    )
    session.add(account)
    await session.flush()
    session.add(RiskProfile(account_id=account.id))
    await session.flush()
    return PairResponse(account_id=account.id, api_secret=secret, name=account.name)


async def issue_account_token(
    session: AsyncSession, account_id: str, api_secret: str, settings: Settings
) -> AccountToken:
    """Exchange the on-device pairing secret for a short-lived account token (the app's 'login')."""
    if not account_id or not api_secret:
        raise Validation("account_id and api_secret are required")
    account = await session.get(BrokerAccount, account_id)
    if account is None or not verify_secret(account.ea_secret_hash, api_secret):
        raise Unauthorized("Invalid account id or API secret")
    return AccountToken(
        access_token=create_account_token(account.id, settings),
        token_type="bearer",
        expires_in=settings.access_token_ttl_minutes * 60,
        account_id=account.id,
    )


# Kept for compatibility with password-strength checks used by optional local app locks.
def check_local_password_strength(password: str) -> str | None:
    return validate_password_strength(password)
