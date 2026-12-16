"""Market data: candles and symbol specifications reported by EAs, served to their owners."""

from __future__ import annotations

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import get_settings
from app.db.models import Candle, Position, Strategy, SymbolInfo
from app.schemas.ea import EaCandlesSync, EaSymbolInfo
from app.schemas.market import SymbolOut
from app.services.risk_service import SymbolSpec


async def upsert_candles(session: AsyncSession, account_id: str, payload: EaCandlesSync) -> int:
    symbol = payload.symbol.upper()
    timeframe = payload.timeframe.upper()
    if not payload.candles:
        return 0
    times = [c.time for c in payload.candles]
    existing = set(
        (
            await session.execute(
                select(Candle.time).where(
                    Candle.account_id == account_id,
                    Candle.symbol == symbol,
                    Candle.timeframe == timeframe,
                    Candle.time >= min(times),
                    Candle.time <= max(times),
                )
            )
        )
        .scalars()
        .all()
    )
    inserted = 0
    for c in payload.candles:
        if c.time in existing:
            continue
        session.add(
            Candle(
                account_id=account_id,
                symbol=symbol,
                timeframe=timeframe,
                time=c.time,
                open=c.open,
                high=c.high,
                low=c.low,
                close=c.close,
                tick_volume=c.tick_volume,
            )
        )
        inserted += 1
    await session.flush()
    # Bound storage per symbol/timeframe to the newest N bars.
    max_keep = get_settings().max_candles_per_symbol
    if inserted:
        cutoff = (
            await session.execute(
                select(Candle.time)
                .where(Candle.account_id == account_id, Candle.symbol == symbol, Candle.timeframe == timeframe)
                .order_by(Candle.time.desc())
                .offset(max_keep)
                .limit(1)
            )
        ).scalar()
        if cutoff is not None:
            await session.execute(
                Candle.__table__.delete().where(
                    Candle.__table__.c.account_id == account_id,
                    Candle.__table__.c.symbol == symbol,
                    Candle.__table__.c.timeframe == timeframe,
                    Candle.__table__.c.time < cutoff,
                )
            )
    return inserted


async def upsert_symbols(session: AsyncSession, account_id: str, symbols: list[EaSymbolInfo]) -> int:
    existing = {
        row.symbol: row
        for row in (await session.execute(select(SymbolInfo).where(SymbolInfo.account_id == account_id)))
        .scalars()
        .all()
    }
    for s in symbols:
        sym = s.symbol.upper()
        row = existing.get(sym)
        data = s.model_dump()
        data["symbol"] = sym
        if row is None:
            session.add(SymbolInfo(account_id=account_id, **data))
        else:
            for k, v in data.items():
                setattr(row, k, v)
    await session.flush()
    return len(symbols)


async def get_symbol_spec(session: AsyncSession, account_id: str, symbol: str) -> SymbolSpec | None:
    row = await session.scalar(
        select(SymbolInfo).where(SymbolInfo.account_id == account_id, SymbolInfo.symbol == symbol.upper())
    )
    if row is None:
        return None
    return SymbolSpec(
        digits=row.digits,
        point=row.point,
        tick_size=row.tick_size,
        tick_value=row.tick_value,
        lot_step=row.lot_step,
        min_lot=row.min_lot,
        max_lot=row.max_lot,
        bid=row.bid,
        ask=row.ask,
    )


async def get_candles(
    session: AsyncSession, account_ids: list[str], symbol: str, timeframe: str, limit: int
) -> list[Candle]:
    if not account_ids:
        return []
    rows = (
        (
            await session.execute(
                select(Candle)
                .where(
                    Candle.account_id.in_(account_ids),
                    Candle.symbol == symbol.upper(),
                    Candle.timeframe == timeframe.upper(),
                )
                .order_by(Candle.time.desc())
                .limit(min(limit, 2000))
            )
        )
        .scalars()
        .all()
    )
    return list(reversed(rows))


async def overview(session: AsyncSession, account_ids: list[str]) -> list[SymbolOut]:
    """Symbols with their latest quote from the most recently updated account that has them."""
    if not account_ids:
        return []
    infos = (await session.execute(select(SymbolInfo).where(SymbolInfo.account_id.in_(account_ids)))).scalars().all()
    if not infos:
        return []
    best: dict[str, SymbolInfo] = {}
    for info in infos:
        cur = best.get(info.symbol)
        if cur is None or info.updated_at > cur.updated_at:
            best[info.symbol] = info
    out: list[SymbolOut] = []
    for symbol, info in sorted(best.items()):
        last = await session.scalar(
            select(Candle)
            .where(Candle.account_id == info.account_id, Candle.symbol == symbol)
            .order_by(Candle.time.desc())
            .limit(1)
        )
        prev = None
        if last is not None:
            prev = await session.scalar(
                select(Candle)
                .where(
                    Candle.account_id == info.account_id,
                    Candle.symbol == symbol,
                    Candle.timeframe == last.timeframe,
                    Candle.time < last.time,
                )
                .order_by(Candle.time.desc())
                .limit(1)
            )
        last_price = last.close if last else 0.0
        change = (last_price - prev.close) if (last and prev) else 0.0
        tfs = (
            (
                await session.execute(
                    select(Candle.timeframe)
                    .where(Candle.account_id == info.account_id, Candle.symbol == symbol)
                    .distinct()
                )
            )
            .scalars()
            .all()
        )
        out.append(
            SymbolOut(
                symbol=symbol,
                bid=info.bid,
                ask=info.ask,
                digits=info.digits,
                last_price=last_price,
                last_change=round(change, info.digits),
                last_change_percent=round(change / prev.close * 100.0, 4) if (prev and prev.close) else 0.0,
                last_time=last.time if last else 0,
                timeframes=sorted(tfs),
            )
        )
    return out


async def required_candle_symbols(session: AsyncSession, account_id: str) -> tuple[list[str], list[str]]:
    """Union of symbols from open positions, active strategies and a default watchlist."""
    symbols: set[str] = set()
    timeframes: set[str] = {"M15", "H1"}
    for pos in (await session.execute(select(Position.symbol).where(Position.account_id == account_id))).scalars():
        symbols.add(pos.upper())
    for strat in (
        await session.execute(select(Strategy).where(Strategy.account_id == account_id, Strategy.is_active.is_(True)))
    ).scalars():
        for s in strat.symbols or []:
            symbols.add(s.upper())
        timeframes.add(str(strat.timeframe).upper())
    if not symbols:
        symbols = {"EURUSD"}
    return sorted(symbols), sorted(timeframes)


async def count_candles(session: AsyncSession, account_id: str) -> int:
    return int(
        await session.scalar(select(func.count()).select_from(Candle).where(Candle.account_id == account_id)) or 0
    )
