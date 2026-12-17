"""Test fixtures. Uses PostgreSQL when TEST_DATABASE_URL is set, otherwise in-memory SQLite.

Local-first model: there is no user registration. `make_account` pairs a trading account (getting an
opaque id + secret) and returns an account-scoped token, exactly like the app does with its
on-device credentials.
"""

from __future__ import annotations

import os
import secrets
from collections.abc import AsyncIterator
from datetime import timedelta

import pytest
import pytest_asyncio
from httpx import ASGITransport, AsyncClient
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings, reset_settings_cache
from app.core.security import create_ea_token
from app.core.utc import utcnow
from app.db.base import create_engine_and_session, drop_models, init_models
from app.db.base import get_session as get_session_dep
from app.db.models import BrokerAccount
from app.main import create_app

TEST_DB_URL = os.environ.get("TEST_DATABASE_URL", "sqlite+aiosqlite:///:memory:")
IS_POSTGRES = TEST_DB_URL.startswith("postgresql")


@pytest.fixture(scope="session")
def test_database_url() -> str:
    return TEST_DB_URL


@pytest.fixture
def settings(test_database_url: str) -> Settings:
    reset_settings_cache()
    return Settings(
        database_url=test_database_url,
        jwt_secret=secrets.token_urlsafe(32),
        rate_limit_per_minute=1000,
        auth_rate_limit_per_minute=1000,
        auto_strategy_enabled=True,
        environment="test",
        cors_origins=[],
    )


@pytest_asyncio.fixture
async def app(settings: Settings):
    application = create_app(settings, start_background=False)
    engine, factory = create_engine_and_session(settings.database_url)
    application.state.engine = engine
    application.state.session_factory = factory
    application.state.rate_limiter = None  # rebuilt on first use
    await drop_models(engine)
    await init_models(engine)

    async def _override() -> AsyncIterator[AsyncSession]:
        async with factory() as session:
            yield session

    application.dependency_overrides[get_session_dep] = _override
    application.dependency_overrides[get_settings] = lambda: settings
    yield application
    await engine.dispose()


@pytest_asyncio.fixture
async def client(app):
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as c:
        yield c


@pytest_asyncio.fixture
async def factory(app):
    return app.state.session_factory


ACCOUNT_PAYLOAD = {
    "name": "Deriv Demo",
    "broker": "deriv",
    "account_type": "demo",
    "currency": "USD",
    "leverage": 500,
}


async def make_account(client: AsyncClient, _headers: dict | None = None, **overrides) -> dict:
    """Pair a trading account and obtain its account-scoped token (the app's local 'login')."""
    payload = {**ACCOUNT_PAYLOAD, **overrides}
    r = await client.post("/api/v1/auth/pair", json=payload)
    assert r.status_code == 201, r.text
    pair = r.json()
    tok = await client.post(
        "/api/v1/auth/token", json={"account_id": pair["account_id"], "api_secret": pair["api_secret"]}
    )
    assert tok.status_code == 200, tok.text
    headers = {"Authorization": f"Bearer {tok.json()['access_token']}"}
    # Fetch the account view to get display/state fields.
    me = await client.get("/api/v1/accounts/me", headers=headers)
    assert me.status_code == 200, me.text
    account = me.json()
    return {
        **account,
        "ea_secret": pair["api_secret"],
        "access_token": tok.json()["access_token"],
        "headers": headers,
    }


@pytest_asyncio.fixture
async def registered(client: AsyncClient) -> dict:
    """A paired account with its token — the primary account for most tests."""
    return await make_account(client)


@pytest_asyncio.fixture
async def second_user(client: AsyncClient) -> dict:
    """A second, independent paired account (for isolation tests)."""
    return await make_account(client, name="Other Account", account_login=999)


async def ea_auth(client: AsyncClient, account: dict) -> dict:
    r = await client.post(
        "/api/v1/ea/auth",
        json={"account_id": account["id"], "api_secret": account["ea_secret"], "terminal": "TestTerminal"},
    )
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


async def ea_heartbeat(client: AsyncClient, ea_headers: dict, account: dict, **overrides):
    payload = {
        "account_login": 51234567,
        "server": "Test-Demo",
        "currency": "USD",
        "balance": 10_000.0,
        "equity": 10_000.0,
        "margin": 0.0,
        "free_margin": 10_000.0,
        "leverage": 500,
        "open_positions": 0,
    }
    payload.update(overrides)
    r = await client.post("/api/v1/ea/heartbeat", json=payload, headers=ea_headers)
    assert r.status_code == 200, r.text
    return r.json()


def ea_token_for(account_id: str, settings: Settings) -> str:
    return create_ea_token(account_id, settings)


def account_token_for(account_id: str, settings: Settings) -> str:
    from app.core.security import create_account_token

    return create_account_token(account_id, settings)


async def force_online(factory, account_id: str) -> None:
    async with factory() as session:
        acct = await session.get(BrokerAccount, account_id)
        acct.status = "online"
        acct.last_heartbeat_at = utcnow() + timedelta(seconds=5)
        await session.commit()
