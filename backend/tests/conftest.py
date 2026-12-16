"""Test fixtures. Uses PostgreSQL when TEST_DATABASE_URL is set, otherwise in-memory SQLite."""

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
from app.db.models import BrokerAccount, User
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


@pytest_asyncio.fixture
async def registered(client: AsyncClient) -> dict:
    email = f"trader-{secrets.token_hex(4)}@example.com"
    r = await client.post(
        "/api/v1/auth/register", json={"email": email, "password": "Str0ngPass!", "display_name": "Test Trader"}
    )
    assert r.status_code == 201, r.text
    data = r.json()
    return {
        "email": email,
        "password": "Str0ngPass!",
        "tokens": data,
        "headers": {"Authorization": f"Bearer {data['access_token']}"},
    }


@pytest_asyncio.fixture
async def second_user(client: AsyncClient) -> dict:
    email = f"other-{secrets.token_hex(4)}@example.com"
    r = await client.post(
        "/api/v1/auth/register", json={"email": email, "password": "Str0ngPass!", "display_name": "Other Trader"}
    )
    assert r.status_code == 201, r.text
    return {"email": email, "tokens": r.json(), "headers": {"Authorization": f"Bearer {r.json()['access_token']}"}}


ACCOUNT_PAYLOAD = {
    "name": "Deriv Demo",
    "broker": "deriv",
    "account_login": 51234567,
    "server": "Deriv-Demo",
    "account_type": "demo",
    "currency": "USD",
    "leverage": 500,
}


async def make_account(client: AsyncClient, headers: dict, **overrides) -> dict:
    payload = {**ACCOUNT_PAYLOAD, **overrides}
    r = await client.post("/api/v1/accounts", json=payload, headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


async def ea_auth(client: AsyncClient, account: dict) -> dict:
    r = await client.post(
        "/api/v1/ea/auth",
        json={"account_id": account["id"], "api_secret": account["ea_secret"], "terminal": "TestTerminal"},
    )
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


async def ea_heartbeat(client: AsyncClient, ea_headers: dict, account: dict, **overrides):
    payload = {
        "account_login": account["account_login"],
        "server": account["server"],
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


async def force_online(factory, account_id: str) -> None:
    async with factory() as session:
        acct = await session.get(BrokerAccount, account_id)
        acct.status = "online"
        acct.last_heartbeat_at = utcnow() + timedelta(seconds=5)
        await session.commit()


async def get_user(factory, user_id: str) -> User:
    async with factory() as session:
        return await session.get(User, user_id)
