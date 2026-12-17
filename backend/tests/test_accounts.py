from __future__ import annotations

import pytest
from httpx import AsyncClient
from sqlalchemy import select

from app.db.models import BrokerAccount
from tests.conftest import ea_auth, make_account

pytestmark = pytest.mark.asyncio


async def test_account_view_hides_secret(client: AsyncClient):
    account = await make_account(client)
    assert account["ea_secret"] and len(account["ea_secret"]) >= 40
    assert account["ea_secret_hint"].endswith(account["ea_secret"][-4:])
    me = await client.get("/api/v1/accounts/me", headers=account["headers"])
    assert me.status_code == 200
    body = me.json()
    assert body["trading_enabled"] is True
    # The raw secret is never returned after pairing; no login fields exist.
    assert '"ea_secret":' not in me.text
    assert "account_login" not in me.text and "password" not in me.text


@pytest.mark.parametrize("broker", ["exness", "xm", "ic_markets", "pepperstone", "other", "deriv"])
async def test_supported_brokers(client: AsyncClient, broker: str):
    account = await make_account(client, broker=broker, name=f"{broker} acct")
    assert account["broker"] == broker


async def test_invalid_broker_rejected(client: AsyncClient):
    r = await client.post("/api/v1/auth/pair", json={"name": "X", "broker": "unknown_broker"})
    assert r.status_code == 422


async def test_account_isolation(client: AsyncClient, second_user: dict):
    account = await make_account(client)
    # A different account's token cannot read or manage this account.
    for path in (f"/api/v1/accounts/{account['id']}", f"/api/v1/accounts/{account['id']}/sessions"):
        r = await client.get(path, headers=second_user["headers"])
        assert r.status_code in (401, 404), path
    r = await client.delete(f"/api/v1/accounts/{account['id']}", headers=second_user["headers"])
    assert r.status_code in (401, 404)
    r = await client.post(f"/api/v1/accounts/{account['id']}/rotate-secret", headers=second_user["headers"])
    assert r.status_code in (401, 404)


async def test_update_account_metadata(client: AsyncClient):
    account = await make_account(client)
    r = await client.patch(
        f"/api/v1/accounts/{account['id']}", json={"name": "Renamed", "leverage": 1000}, headers=account["headers"]
    )
    assert r.status_code == 200 and r.json()["name"] == "Renamed" and r.json()["leverage"] == 1000
    # Rejects updating a different account
    other = await make_account(client, name="Other")
    r = await client.patch(f"/api/v1/accounts/{other['id']}", json={"name": "Nope"}, headers=account["headers"])
    assert r.status_code in (401, 404)


async def test_rotate_secret_invalidates_old(client: AsyncClient):
    account = await make_account(client)
    old_secret = account["ea_secret"]
    r = await client.post(f"/api/v1/accounts/{account['id']}/rotate-secret", headers=account["headers"])
    assert r.status_code == 200
    new_secret = r.json()["ea_secret"]
    assert new_secret != old_secret
    bad = await client.post("/api/v1/ea/auth", json={"account_id": account["id"], "api_secret": old_secret})
    assert bad.status_code == 401
    good = await client.post("/api/v1/ea/auth", json={"account_id": account["id"], "api_secret": new_secret})
    assert good.status_code == 200


async def test_delete_account(client: AsyncClient, factory):
    account = await make_account(client)
    r = await client.delete(f"/api/v1/accounts/{account['id']}", headers=account["headers"])
    assert r.status_code == 200
    async with factory() as session:
        assert await session.scalar(select(BrokerAccount).where(BrokerAccount.id == account["id"])) is None


async def test_cannot_delete_account_with_open_positions(client: AsyncClient, factory):
    account = await make_account(client)
    ea = await ea_auth(client, account)
    r = await client.post(
        "/api/v1/ea/positions",
        headers=ea,
        json={
            "positions": [
                {
                    "ticket": 1,
                    "symbol": "EURUSD",
                    "side": "buy",
                    "volume": 0.1,
                    "open_price": 1.1,
                    "profit": 5.0,
                    "opened_at": "2026-01-01T00:00:00Z",
                }
            ]
        },
    )
    assert r.status_code == 200
    r = await client.delete(f"/api/v1/accounts/{account['id']}", headers=account["headers"])
    assert r.status_code == 409


async def test_trading_toggle(client: AsyncClient):
    account = await make_account(client)
    r = await client.post(f"/api/v1/accounts/{account['id']}/trading/false", headers=account["headers"])
    assert r.status_code == 200 and r.json()["trading_enabled"] is False
    r = await client.get(f"/api/v1/risk/{account['id']}/status", headers=account["headers"])
    assert r.json()["limits_ok"] is False and "Trading is disabled" in r.json()["reasons"][0]
    r = await client.post(f"/api/v1/accounts/{account['id']}/trading/true", headers=account["headers"])
    assert r.json()["trading_enabled"] is True
