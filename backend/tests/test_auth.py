from __future__ import annotations

import pytest
from httpx import AsyncClient

from tests.conftest import ea_auth, ea_token_for, make_account, account_token_for

pytestmark = pytest.mark.asyncio


async def test_pair_creates_account_with_secret(client: AsyncClient):
    r = await client.post(
        "/api/v1/auth/pair",
        json={"name": "My MT5", "broker": "deriv", "account_type": "demo", "currency": "USD", "leverage": 500},
    )
    assert r.status_code == 201, r.text
    pair = r.json()
    assert pair["account_id"] and len(pair["api_secret"]) >= 40
    # No login credentials are stored or echoed.
    assert "password" not in r.text and "account_login" not in r.text


async def test_token_exchange_with_local_secret(client: AsyncClient):
    account = await make_account(client)
    tok = await client.post("/api/v1/auth/token", json={"account_id": account["id"], "api_secret": account["ea_secret"]})
    assert tok.status_code == 200, tok.text
    body = tok.json()
    assert body["token_type"] == "bearer" and body["account_id"] == account["id"]
    me = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {body['access_token']}"})
    assert me.status_code == 200 and me.json()["id"] == account["id"]


async def test_token_rejects_wrong_secret(client: AsyncClient):
    account = await make_account(client)
    bad = await client.post("/api/v1/auth/token", json={"account_id": account["id"], "api_secret": "x" * 40})
    assert bad.status_code == 401
    bad2 = await client.post("/api/v1/auth/token", json={"account_id": "nonexistent-account", "api_secret": account["ea_secret"]})
    assert bad2.status_code == 401


async def test_me_requires_token(client: AsyncClient):
    r = await client.get("/api/v1/auth/me")
    assert r.status_code == 401


async def test_account_isolation_with_tokens(client: AsyncClient):
    a = await make_account(client)
    b = await make_account(client, name="Other", account_login=999)
    # a's token cannot read b's account
    r = await client.get(f"/api/v1/accounts/{b['id']}", headers=a["headers"])
    assert r.status_code in (401, 404)
    # b's token cannot place orders on a's account
    r = await client.post(
        "/api/v1/trading/orders",
        headers=b["headers"],
        json={"account_id": a["id"], "symbol": "EURUSD", "side": "buy", "volume": 0.1, "sl": 1.08, "tp": 1.09},
    )
    assert r.status_code in (401, 404)


async def test_ea_token_cannot_call_app_endpoints(client: AsyncClient):
    account = await make_account(client)
    ea = await ea_auth(client, account)
    r = await client.get("/api/v1/auth/me", headers=ea)
    assert r.status_code == 401


async def test_app_token_cannot_call_ea_endpoints(client: AsyncClient):
    account = await make_account(client)
    r = await client.get("/api/v1/ea/commands", headers=account["headers"])
    assert r.status_code == 401


async def test_auth_rate_limit(app, client: AsyncClient, settings):
    from app.core.rate_limit import InMemoryRateLimiter

    app.state.rate_limiter = InMemoryRateLimiter()
    settings.auth_rate_limit_per_minute = 3
    codes = []
    for _ in range(5):
        r = await client.post("/api/v1/auth/token", json={"account_id": "x" * 10, "api_secret": "y" * 20})
        codes.append(r.status_code)
    assert codes[:3] == [401, 401, 401]
    assert codes[3] == 429
    body = (await client.post("/api/v1/auth/token", json={"account_id": "x" * 10, "api_secret": "y" * 20})).json()
    assert body["code"] == "rate_limited"
