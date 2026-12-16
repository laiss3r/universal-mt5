from __future__ import annotations

import pytest
from httpx import AsyncClient
from sqlalchemy import select

from app.db.models import BrokerAccount
from tests.conftest import ea_auth, make_account

pytestmark = pytest.mark.asyncio


async def test_create_account_returns_secret_once(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    assert account["ea_secret"] and len(account["ea_secret"]) >= 32
    assert account["broker"] == "deriv" and account["account_type"] == "demo"
    assert account["status"] == "offline"
    assert account["ea_secret_hint"].endswith(account["ea_secret"][-4:])

    listed = await client.get("/api/v1/accounts", headers=registered["headers"])
    assert listed.status_code == 200
    assert len(listed.json()) == 1
    assert '"ea_secret":' not in listed.text  # never leaked after creation (only the hint)
    assert listed.json()[0]["trading_enabled"] is True


@pytest.mark.parametrize("broker", ["exness", "xm", "ic_markets", "pepperstone", "other", "deriv"])
async def test_supported_brokers(client: AsyncClient, registered: dict, broker: str):
    account = await make_account(client, registered["headers"], broker=broker, account_login=1000 + len(broker))
    assert account["broker"] == broker


async def test_invalid_broker_rejected(client: AsyncClient, registered: dict):
    r = await client.post(
        "/api/v1/accounts",
        json={"name": "X", "broker": "unknown_broker", "account_login": 1, "server": "srv"},
        headers=registered["headers"],
    )
    assert r.status_code == 422


async def test_duplicate_login_server_rejected(client: AsyncClient, registered: dict):
    await make_account(client, registered["headers"])
    r = await client.post(
        "/api/v1/accounts",
        json={"name": "Dup", "broker": "deriv", "account_login": 51234567, "server": "deriv-demo"},
        headers=registered["headers"],
    )
    assert r.status_code == 409


async def test_account_isolation(client: AsyncClient, registered: dict, second_user: dict):
    account = await make_account(client, registered["headers"])
    for path in (f"/api/v1/accounts/{account['id']}", f"/api/v1/accounts/{account['id']}/sessions"):
        r = await client.get(path, headers=second_user["headers"])
        assert r.status_code == 403, path
    r = await client.delete(f"/api/v1/accounts/{account['id']}", headers=second_user["headers"])
    assert r.status_code == 403
    r = await client.post(f"/api/v1/accounts/{account['id']}/activate", headers=second_user["headers"])
    assert r.status_code == 404
    # Second user sees none of the first user's accounts
    assert (await client.get("/api/v1/accounts", headers=second_user["headers"])).json() == []


async def test_activate_switches_account(client: AsyncClient, registered: dict):
    a1 = await make_account(client, registered["headers"])
    a2 = await make_account(
        client,
        registered["headers"],
        name="Exness Real",
        broker="exness",
        account_login=99,
        server="Exness-Real",
        account_type="real",
    )
    me = await client.get("/api/v1/auth/me", headers=registered["headers"])
    assert me.json()["active_account_id"] == a1["id"]
    r = await client.post(f"/api/v1/accounts/{a2['id']}/activate", headers=registered["headers"])
    assert r.status_code == 200
    me = await client.get("/api/v1/auth/me", headers=registered["headers"])
    assert me.json()["active_account_id"] == a2["id"]
    dash = await client.get("/api/v1/dashboard", headers=registered["headers"])
    assert dash.status_code == 200
    assert dash.json()["active_account"]["id"] == a2["id"]
    assert dash.json()["active_account"]["account_type"] == "real"


async def test_rotate_secret_invalidates_old(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    old_secret = account["ea_secret"]
    r = await client.post(f"/api/v1/accounts/{account['id']}/rotate-secret", headers=registered["headers"])
    assert r.status_code == 200
    new_secret = r.json()["ea_secret"]
    assert new_secret != old_secret
    bad = await client.post("/api/v1/ea/auth", json={"account_id": account["id"], "api_secret": old_secret})
    assert bad.status_code == 401
    good = await client.post("/api/v1/ea/auth", json={"account_id": account["id"], "api_secret": new_secret})
    assert good.status_code == 200


async def test_update_and_delete_account(client: AsyncClient, registered: dict, factory):
    account = await make_account(client, registered["headers"])
    r = await client.patch(
        f"/api/v1/accounts/{account['id']}", json={"name": "Renamed", "leverage": 1000}, headers=registered["headers"]
    )
    assert r.status_code == 200 and r.json()["name"] == "Renamed" and r.json()["leverage"] == 1000
    r = await client.delete(f"/api/v1/accounts/{account['id']}", headers=registered["headers"])
    assert r.status_code == 200
    async with factory() as session:
        assert await session.scalar(select(BrokerAccount).where(BrokerAccount.id == account["id"])) is None


async def test_cannot_delete_account_with_open_positions(client: AsyncClient, registered: dict, factory):
    account = await make_account(client, registered["headers"])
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
    r = await client.delete(f"/api/v1/accounts/{account['id']}", headers=registered["headers"])
    assert r.status_code == 409


async def test_trading_toggle(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    r = await client.post(f"/api/v1/accounts/{account['id']}/trading/false", headers=registered["headers"])
    assert r.status_code == 200 and r.json()["trading_enabled"] is False
    r = await client.get(f"/api/v1/risk/{account['id']}/status", headers=registered["headers"])
    assert r.json()["limits_ok"] is False and "Trading is disabled" in r.json()["reasons"][0]
    r = await client.post(f"/api/v1/accounts/{account['id']}/trading/true", headers=registered["headers"])
    assert r.json()["trading_enabled"] is True
