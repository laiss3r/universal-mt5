"""Production [BotContext]: wires the autonomous engine to the live EA-synchronised MT5 state.

Reads real market/account data the EA syncs from the terminal, and submits real execution commands
that the EA turns into broker orders. Nothing here is simulated.
"""

from __future__ import annotations

from typing import Any

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.db.models import BrokerAccount, Position, SymbolInfo
from app.schemas.trading import OrderRequest
from app.services import market_service
from app.services.bot.engine import BotContext
from app.services.command_service import close_position as cmd_close
from app.services.command_service import create_order
from app.services.command_service import modify_position as cmd_modify


class DbBotContext(BotContext):
    def __init__(self, session_factory: async_sessionmaker[AsyncSession], account_id: str, settings):
        self._sessions = session_factory
        self._account_id = account_id
        self._settings = settings

    async def _account(self, session: AsyncSession):
        return await session.get(BrokerAccount, self._account_id)

    async def candles(self, symbol: str, timeframe: str, limit: int) -> list[dict[str, Any]]:
        async with self._sessions() as s:
            rows = await market_service.get_candles(s, [self._account_id], symbol, timeframe, limit)
            return [
                {
                    "time": c.time,
                    "open": c.open,
                    "high": c.high,
                    "low": c.low,
                    "close": c.close,
                    "volume": c.tick_volume,
                }
                for c in rows
            ]

    async def symbol_info(self, symbol: str) -> dict[str, Any] | None:
        async with self._sessions() as s:
            row = await s.scalar(
                select(SymbolInfo).where(SymbolInfo.account_id == self._account_id, SymbolInfo.symbol == symbol.upper())
            )
            if row is None:
                return None
            return {
                "digits": row.digits,
                "point": row.point,
                "spread": row.spread,
                "spread_points": row.spread,
                "tick_size": row.tick_size,
                "tick_value": row.tick_value,
            }

    async def positions(self) -> list[dict[str, Any]]:
        async with self._sessions() as s:
            rows = (await s.execute(select(Position).where(Position.account_id == self._account_id))).scalars().all()
            info = await self.symbol_info_any(s)
            out = []
            for p in rows:
                point = (info or {}).get(p.symbol, {}).get("point", 0.00001)
                direction = 1 if p.side == "buy" else -1
                profit_points = (p.current_price - p.open_price) * direction / point if point else 0.0
                out.append(
                    {
                        "ticket": p.ticket,
                        "symbol": p.symbol,
                        "side": p.side,
                        "volume": p.volume,
                        "open_price": p.open_price,
                        "current_price": p.current_price,
                        "sl": p.sl,
                        "tp": p.tp,
                        "profit": p.profit,
                        "profit_points": round(profit_points, 1),
                    }
                )
            return out

    async def symbol_info_any(self, s: AsyncSession) -> dict[str, Any]:
        rows = (await s.execute(select(SymbolInfo).where(SymbolInfo.account_id == self._account_id))).scalars().all()
        return {r.symbol: {"point": r.point} for r in rows}

    async def account(self) -> dict[str, Any]:
        async with self._sessions() as s:
            acct = await self._account(s)
            day_start = acct.day_start_equity
            peak = acct.peak_equity
            daily = max(0.0, (day_start - acct.equity) / day_start * 100) if day_start > 0 else 0.0
            drawdown = max(0.0, (peak - acct.equity) / peak * 100) if peak > 0 else 0.0
            return {
                "balance": acct.balance,
                "equity": acct.equity,
                "currency": acct.currency,
                "daily_loss_percent": round(daily, 3),
                "drawdown_percent": round(drawdown, 3),
                "status": acct.status,
            }

    async def place_order(self, symbol: str, side: str, volume: float, sl: float | None, tp: float | None) -> bool:
        async with self._sessions() as s:
            acct = await self._account(s)
            try:
                await create_order(
                    s,
                    account=acct,
                    profile=await _profile(s, self._account_id),
                    req=OrderRequest(
                        account_id=self._account_id, symbol=symbol, side=side, volume=volume, sl=sl, tp=tp
                    ),
                    settings=self._settings,
                    is_automated=True,
                    source="bot:chris1_scalper",
                )
                await s.commit()
                return True
            except Exception:  # noqa: BLE001
                await s.rollback()
                return False

    async def close_position(self, ticket: int, volume: float | None = None) -> bool:
        async with self._sessions() as s:
            acct = await self._account(s)
            try:
                await cmd_close(
                    s,
                    account=acct,
                    profile=await _profile(s, self._account_id),
                    ticket=ticket,
                    volume=volume,
                    settings=self._settings,
                    is_automated=True,
                    source="bot:chris1_scalper",
                )
                await s.commit()
                return True
            except Exception:  # noqa: BLE001
                await s.rollback()
                return False

    async def modify_position(self, ticket: int, sl: float | None, tp: float | None) -> bool:
        async with self._sessions() as s:
            acct = await self._account(s)
            try:
                await cmd_modify(
                    s,
                    account=acct,
                    profile=await _profile(s, self._account_id),
                    ticket=ticket,
                    sl=sl,
                    tp=tp,
                    settings=self._settings,
                    is_automated=True,
                    source="bot:chris1_scalper",
                )
                await s.commit()
                return True
            except Exception:  # noqa: BLE001
                await s.rollback()
                return False


async def _profile(s: AsyncSession, account_id: str):
    from app.services.account_service import get_profile

    return await get_profile(s, account_id)


def build_context(session_factory: async_sessionmaker[AsyncSession], account_id: str, settings) -> DbBotContext:
    return DbBotContext(session_factory, account_id, settings)
