"""Account management: pairing metadata, rotation, deletion. No login credentials are stored."""

from __future__ import annotations

from datetime import UTC, datetime

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import Conflict
from app.core.security import generate_ea_secret, hash_ea_secret, secret_hint
from app.core.utc import utcnow
from app.db.models import BrokerAccount, Deal, EaSession, Position, RiskProfile
from app.schemas.accounts import AccountOut, AccountUpdate, AccountWithSecret


async def get_profile(session: AsyncSession, account_id: str) -> RiskProfile:
    profile = await session.scalar(select(RiskProfile).where(RiskProfile.account_id == account_id))
    if profile is None:
        profile = RiskProfile(account_id=account_id)
        session.add(profile)
        await session.flush()
    return profile


async def update_account(session: AsyncSession, account: BrokerAccount, req: AccountUpdate) -> BrokerAccount:
    data = req.model_dump(exclude_unset=True)
    if "currency" in data and data["currency"]:
        data["currency"] = data["currency"].upper()
    for key, value in data.items():
        setattr(account, key, value)
    account.updated_at = utcnow()
    await session.flush()
    return account


async def delete_account(session: AsyncSession, account: BrokerAccount) -> None:
    open_positions = await session.scalar(
        select(func.count()).select_from(Position).where(Position.account_id == account.id)
    )
    if open_positions:
        raise Conflict("Close all open positions before deleting this account")
    await session.execute(EaSession.__table__.delete().where(EaSession.__table__.c.account_id == account.id))
    await session.delete(account)
    await session.flush()


async def rotate_secret(session: AsyncSession, account: BrokerAccount) -> str:
    secret = generate_ea_secret()
    account.ea_secret_hash = hash_ea_secret(secret)
    account.ea_secret_hint = secret_hint(secret)
    account.updated_at = utcnow()
    # Old EA/app tokens remain valid until expiry, but re-authentication needs the new secret.
    await session.execute(EaSession.__table__.delete().where(EaSession.__table__.c.account_id == account.id))
    await session.flush()
    return secret


async def set_trading_enabled(session: AsyncSession, account: BrokerAccount, enabled: bool) -> BrokerAccount:
    account.trading_enabled = enabled
    account.emergency_stopped_at = None if enabled else utcnow()
    await session.flush()
    return account


async def _day_pnl(session: AsyncSession, account: BrokerAccount) -> float:
    day_start = datetime.now(UTC).replace(hour=0, minute=0, second=0, microsecond=0)
    realized = await session.scalar(
        select(func.coalesce(func.sum(Deal.profit + Deal.commission + Deal.swap), 0.0)).where(
            Deal.account_id == account.id, Deal.occurred_at >= day_start, Deal.entry.in_(("out", "inout"))
        )
    )
    floating = await session.scalar(
        select(func.coalesce(func.sum(Position.profit + Position.swap), 0.0)).where(Position.account_id == account.id)
    )
    return float(realized or 0.0) + float(floating or 0.0)


async def to_out(
    session: AsyncSession, account: BrokerAccount, *, with_secret: str | None = None
) -> AccountOut | AccountWithSecret:
    open_positions = (
        await session.scalar(select(func.count()).select_from(Position).where(Position.account_id == account.id)) or 0
    )
    base = {
        "id": account.id,
        "name": account.name,
        "broker": account.broker,
        "account_type": account.account_type,
        "currency": account.currency,
        "leverage": account.leverage,
        "status": account.status,
        "ea_secret_hint": account.ea_secret_hint,
        "last_heartbeat_at": account.last_heartbeat_at,
        "last_error": account.last_error,
        "trading_enabled": account.trading_enabled,
        "balance": account.balance,
        "equity": account.equity,
        "margin": account.margin,
        "free_margin": account.free_margin,
        "open_positions": int(open_positions),
        "day_pnl": round(await _day_pnl(session, account), 2),
        "created_at": account.created_at,
    }
    if with_secret is not None:
        return AccountWithSecret(**base, ea_secret=with_secret)
    return AccountOut(**base)


__all__ = [
    "update_account",
    "delete_account",
    "rotate_secret",
    "set_trading_enabled",
    "to_out",
    "get_profile",
]
