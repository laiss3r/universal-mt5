"""FastAPI application factory and lifecycle."""

from __future__ import annotations

import asyncio
import logging
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Request
from fastapi.encoders import jsonable_encoder
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from sqlalchemy.ext.asyncio import async_sessionmaker

from app import __version__
from app.core.config import Settings, get_settings
from app.core.errors import AppError
from app.core.rate_limit import build_rate_limiter
from app.core.utc import utcnow
from app.db.base import bind_session_dependency, init_models
from app.realtime import manager
from app.schemas.common import HealthOut
from app.services import command_service, ea_service
from app.services.strategy_service import StrategyRunner

log = logging.getLogger("uvicorn.error")


def create_app(settings: Settings | None = None, *, start_background: bool = True) -> FastAPI:
    settings = settings or get_settings()
    problems = settings.validate_for_production()
    if problems:
        raise RuntimeError("Invalid production configuration: " + "; ".join(problems))
    settings.ensure_secret()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        bind_session_dependency(app)
        await init_models(app.state.engine)
        app.state.rate_limiter = build_rate_limiter(settings.redis_url)
        runner: StrategyRunner | None = None
        tasks: list[asyncio.Task] = []
        if start_background:
            runner = StrategyRunner(app.state.session_factory, settings, publish=manager.publish)
            runner.start()
            tasks = [
                asyncio.create_task(_expire_loop(app.state.session_factory, settings), name="expire-commands"),
                asyncio.create_task(_offline_loop(app.state.session_factory, settings), name="offline-accounts"),
            ]
        log.info("Universal MT5 backend %s started (%s)", __version__, settings.environment)
        yield
        if runner:
            await runner.stop()
        for t in tasks:
            t.cancel()
        await app.state.engine.dispose()

    app = FastAPI(
        title=settings.app_name,
        version=__version__,
        lifespan=lifespan,
        docs_url="/api/docs",
        openapi_url="/api/openapi.json",
        redoc_url=None,
    )

    if settings.cors_origins:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=settings.cors_origins,
            allow_credentials=True,
            allow_methods=["*"],
            allow_headers=["*"],
        )

    @app.middleware("http")
    async def _headers(request: Request, call_next):  # noqa: ANN001, ANN202
        response = await call_next(request)
        remaining = getattr(request.state, "rate_remaining", None)
        if remaining is not None:
            response.headers["X-RateLimit-Limit"] = str(getattr(request.state, "rate_limit", ""))
            response.headers["X-RateLimit-Remaining"] = str(remaining)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["X-Frame-Options"] = "DENY"
        response.headers["Referrer-Policy"] = "no-referrer"
        return response

    @app.exception_handler(AppError)
    async def _app_error(request: Request, exc: AppError) -> JSONResponse:
        body: dict[str, Any] = {"detail": exc.detail, "code": exc.code}
        if exc.extra:
            body["extra"] = exc.extra
        return JSONResponse(status_code=exc.status_code, content=body)

    @app.exception_handler(RequestValidationError)
    async def _validation_error(request: Request, exc: RequestValidationError) -> JSONResponse:
        return JSONResponse(
            status_code=422,
            content={"detail": "Invalid request", "code": "validation_error", "errors": jsonable_encoder(exc.errors())},
        )

    @app.exception_handler(Exception)
    async def _unhandled(request: Request, exc: Exception) -> JSONResponse:  # noqa: BLE001
        log.exception("unhandled error on %s %s", request.method, request.url.path)
        return JSONResponse(status_code=500, content={"detail": "Internal server error", "code": "internal_error"})

    from app.api import (
        routes_accounts,
        routes_ai,
        routes_auth,
        routes_bot,
        routes_ea,
        routes_market,
        routes_risk,
        routes_strategies,
        routes_trading,
        routes_ws,
    )

    prefix = settings.api_v1_prefix
    for r in (
        routes_auth.router,
        routes_accounts.router,
        routes_trading.router,
        routes_market.router,
        routes_strategies.router,
        routes_risk.router,
        routes_ai.router,
        routes_ea.router,
        routes_ws.router,
        routes_bot.router,
    ):
        app.include_router(r, prefix=prefix)

    @app.get("/api/health", response_model=HealthOut, tags=["health"])
    async def health() -> HealthOut:
        db_status = "unknown"
        try:
            async with app.state.engine.connect() as conn:
                await conn.execute(__import__("sqlalchemy").text("SELECT 1"))
                db_status = "ok"
        except Exception as exc:  # noqa: BLE001
            db_status = f"error: {type(exc).__name__}"
        return HealthOut(
            status="ok" if db_status == "ok" else "degraded",
            version=__version__,
            database=db_status,
            redis="connected" if settings.redis_url else "in-memory",
            time=utcnow(),
        )

    return app


async def _expire_loop(sessions: async_sessionmaker, settings: Settings) -> None:
    while True:
        try:
            async with sessions() as session:
                n = await command_service.expire_stale(session)
                r = await command_service.requeue_dispatched(session, settings.command_ttl_seconds * 2)
                await session.commit()
            if n or r:
                log.info("expired %d stale commands, requeued %d", n, r)
        except asyncio.CancelledError:
            return
        except Exception:  # noqa: BLE001
            log.exception("command expiry loop failed")
        await asyncio.sleep(10)


async def _offline_loop(sessions: async_sessionmaker, settings: Settings) -> None:
    while True:
        try:
            async with sessions() as session:
                n = await ea_service.mark_stale_accounts_offline(
                    session, stale_after_seconds=max(30, settings.ea_sync_interval_seconds * 3)
                )
                await session.commit()
            if n:
                log.info("marked %d accounts offline (no heartbeat)", n)
        except asyncio.CancelledError:
            return
        except Exception:  # noqa: BLE001
            log.exception("offline loop failed")
        await asyncio.sleep(15)


app = create_app()
