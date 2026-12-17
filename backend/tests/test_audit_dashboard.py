"""Audit trail, dashboard summary, health and security headers."""

from __future__ import annotations

import pytest
from httpx import AsyncClient

from tests.conftest import ea_auth, ea_heartbeat, make_account
from tests.test_ea_protocol import SYMBOLS

pytestmark = pytest.mark.asyncio


async def test_security_headers_and_health(client: AsyncClient):
    r = await client.get("/api/health")
    assert r.status_code == 200 and r.json()["status"] in {"ok", "degraded"}
    assert r.headers["x-content-type-options"] == "nosniff"
    assert r.headers["x-frame-options"] == "DENY"


async def test_audit_trail_records_sensitive_actions(client: AsyncClient, second_user: dict):
    account = await make_account(client)
    await client.post("/api/v1/ea/auth", json={"account_id": account["id"], "api_secret": account["ea_secret"]})
    await client.post(f"/api/v1/accounts/{account['id']}/rotate-secret", headers=account["headers"])
    await client.post("/api/v1/trading/emergency-stop", headers=account["headers"], json={})
    logs = (await client.get("/api/v1/audit/logs", headers=account["headers"])).json()
    actions = {row["action"] for row in logs}
    assert {"account.pair", "account.rotate_secret", "trading.emergency_stop", "ea.auth"} <= actions
    # Secrets never appear in audit details
    assert account["ea_secret"] not in str(logs)
    # Audit logs are private per account: the other account sees only its own pairing/token events.
    other = (await client.get("/api/v1/audit/logs", headers=second_user["headers"])).json()
    assert other and all(row["account_id"] == second_user["id"] for row in other)
    assert "ea.auth" not in {row["action"] for row in other}
    assert "account.rotate_secret" not in {row["action"] for row in other}
    # Filter by action
    only = (await client.get("/api/v1/audit/logs", params={"action": "ea.auth"}, headers=account["headers"])).json()
    assert all(row["action"] == "ea.auth" for row in only) and len(only) == 1


async def test_dashboard_for_fresh_account(client: AsyncClient):
    account = await make_account(client)
    dash = (await client.get("/api/v1/dashboard", headers=account["headers"])).json()
    # Single-account dashboard: the paired account, no positions, no market data yet.
    assert dash["active_account"]["id"] == account["id"]
    assert dash["positions"]["open_positions"] == 0 and dash["equity_curve"] == [] and dash["market"] == []


async def test_dashboard_with_live_account(client: AsyncClient):
    account = await make_account(client)
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account, balance=1000, equity=1012.5)
    await client.post(
        "/api/v1/ea/positions",
        headers=ea,
        json={
            "positions": [
                {
                    "ticket": 1,
                    "symbol": "EURUSD",
                    "side": "buy",
                    "volume": 0.1,
                    "open_price": 1.08,
                    "profit": 12.5,
                    "swap": -0.5,
                    "opened_at": "2026-01-01T00:00:00Z",
                },
                {
                    "ticket": 2,
                    "symbol": "XAUUSD",
                    "side": "sell",
                    "volume": 0.5,
                    "open_price": 2400,
                    "profit": 0.5,
                    "opened_at": "2026-01-01T00:00:00Z",
                },
            ]
        },
    )
    candles = [
        {"time": 1700000000, "open": 1.08, "high": 1.081, "low": 1.079, "close": 1.08},
        {"time": 1700000900, "open": 1.08, "high": 1.082, "low": 1.079, "close": 1.0815},
    ]
    await client.post(
        "/api/v1/ea/candles", headers=ea, json={"symbol": "EURUSD", "timeframe": "M15", "candles": candles}
    )
    dash = (await client.get("/api/v1/dashboard", headers=account["headers"])).json()
    assert dash["active_account"]["id"] == account["id"]
    assert dash["active_account"]["equity"] == 1012.5 and dash["active_account"]["open_positions"] == 2
    assert (
        dash["positions"]["open_positions"] == 2
        and dash["positions"]["buy_count"] == 1
        and dash["positions"]["sell_count"] == 1
    )
    assert dash["positions"]["floating_pnl"] == pytest.approx(12.5)
    assert dash["today_pnl"] == pytest.approx(12.5)
    assert len(dash["equity_curve"]) == 1 and dash["equity_curve"][0]["equity"] == 1012.5
    assert dash["risk_status"]["limits_ok"] is True
    assert {m["symbol"] for m in dash["market"]} == {"EURUSD", "XAUUSD"}
    eurusd = next(m for m in dash["market"] if m["symbol"] == "EURUSD")
    assert eurusd["last_price"] == 1.0815 and eurusd["last_change"] == pytest.approx(0.0015)


async def test_validation_errors_have_stable_shape(client: AsyncClient):
    account = await make_account(client)
    r = await client.post("/api/v1/auth/pair", json={"name": "x"})
    assert r.status_code == 422 and r.json()["code"] == "validation_error"
    r = await client.get("/api/v1/accounts/does-not-exist", headers=account["headers"])
    assert r.status_code in (401, 404)
