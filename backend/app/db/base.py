"""Async engine, session factory and schema helpers shared by Postgres and SQLite (tests/dev)."""

from __future__ import annotations

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from sqlalchemy import event
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine
from sqlalchemy.orm import DeclarativeBase
from sqlalchemy.pool import StaticPool

from app.core.config import get_settings


class Base(DeclarativeBase):
    pass


def create_engine_and_session(database_url: str | None = None) -> tuple[object, async_sessionmaker[AsyncSession]]:
    url = database_url or get_settings().database_url
    if url.startswith("sqlite"):
        kwargs: dict = {"connect_args": {"check_same_thread": False}, "future": True}
        if ":memory:" in url:
            kwargs["poolclass"] = StaticPool
        engine = create_async_engine(url, **kwargs)

        @event.listens_for(engine.sync_engine, "connect")
        def _fk_on(dbapi_conn, _record):  # noqa: ANN001
            cur = dbapi_conn.cursor()
            cur.execute("PRAGMA foreign_keys=ON")
            cur.close()
    else:
        engine = create_async_engine(url, pool_pre_ping=True, pool_size=5, max_overflow=5, future=True)
    return engine, async_sessionmaker(engine, expire_on_commit=False, class_=AsyncSession)


async def init_models(engine) -> None:
    """Create tables when they don't exist. Alembic migrations are used for production upgrades."""
    from app.db import models  # noqa: F401  (register metadata)

    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)


async def drop_models(engine) -> None:
    from app.db import models  # noqa: F401

    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.drop_all)


async def get_session() -> AsyncIterator[AsyncSession]:
    """FastAPI dependency; the session factory is bound to the app at startup (see main.py)."""
    raise RuntimeError("get_session dependency was not bound — call bind_session_dependency(app)")


def bind_session_dependency(app) -> None:
    """Attach the engine/session factory to app.state and override get_session."""
    engine, factory = create_engine_and_session()
    app.state.engine = engine
    app.state.session_factory = factory

    async def _session() -> AsyncIterator[AsyncSession]:
        async with factory() as session:
            yield session

    app.dependency_overrides[get_session] = _session


@asynccontextmanager
async def session_scope(factory: async_sessionmaker[AsyncSession]) -> AsyncIterator[AsyncSession]:
    async with factory() as session:
        try:
            yield session
            await session.commit()
        except Exception:
            await session.rollback()
            raise
