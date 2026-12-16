"""Order placement through the REST API and every risk-limit path, emergency stop, idempotency."""

from __future__ import annotations

import pytest
from httpx import AsyncClient

from tests.conftest import ea_auth, ea_heartbeat, make_account
from tests.test_ea_protocol import SYMBOLS

pytestmark = pytest.mark.asyncio


async def _connected_account(client, headers, **overrides):
    account = await make_account(client, headers, **overrides)
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account)
    return account, ea


async def test_order_requires_connected_account(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    r = await client.post(
        "/api/v1/trading/orders",
        headers=registered["headers"],
        json={"account_id": account["id"], "symbol": "EURUSD", "side": "buy", "volume": 0.1, "sl": 1.08, "tp": 1.09},
    )
    assert r.status_code == 422 and r.json()["code"] == "account_offline"


async def test_order_for_foreign_account_rejected(client: AsyncClient, registered: dict, second_user: dict):
    account, _ = await _connected_account(client, second_user["headers"])
    r = await client.post(
        "/api/v1/trading/orders",
        headers=registered["headers"],
        json={"account_id": account["id"], "symbol": "EURUSD", "side": "buy", "volume": 0.1, "sl": 1.08, "tp": 1.09},
    )
    assert r.status_code == 404


async def test_risk_rejections_via_api(client: AsyncClient, registered: dict):
    account, _ = await _connected_account(client, registered["headers"])
    h = registered["headers"]
    base = {"account_id": account["id"], "symbol": "EURUSD", "side": "buy", "volume": 0.1, "sl": 1.08, "tp": 1.09}

    r = await client.post("/api/v1/trading/orders", headers=h, json={**base, "sl": None})
    assert (
        r.status_code == 422
        and r.json()["code"] == "risk_rejected"
        and "SL_REQUIRED" in r.json()["extra"]["violations"]
    )

    r = await client.post("/api/v1/trading/orders", headers=h, json={**base, "volume": 5.0})
    assert r.status_code == 422 and "LOT_OUT_OF_RANGE" in r.json()["extra"]["violations"]

    # Lower the limits and verify each guard fires.
    prof = (await client.get(f"/api/v1/risk/{account['id']}", headers=h)).json()
    r = await client.put(
        f"/api/v1/risk/{account['id']}",
        headers=h,
        json={
            **prof,
            "max_open_positions": 1,
            "max_daily_loss_percent": 2.0,
            "max_drawdown_percent": 3.0,
            "schedule_enabled": True,
            "schedule": [{"days": [1, 2, 3, 4, 5, 6, 7], "start": "00:00", "end": "00:01"}],
        },
    )
    assert r.status_code == 200, r.text
    r = await client.post("/api/v1/trading/orders", headers=h, json=base)
    assert "OUTSIDE_SCHEDULE" in r.json()["extra"]["violations"]

    # Fake a position + losses via the EA protocol
    ea_h = await ea_auth(client, account)
    await client.post(
        "/api/v1/ea/positions",
        headers=ea_h,
        json={
            "positions": [
                {
                    "ticket": 5,
                    "symbol": "EURUSD",
                    "side": "buy",
                    "volume": 0.1,
                    "open_price": 1.08,
                    "profit": -1,
                    "opened_at": "2026-01-01T00:00:00Z",
                }
            ]
        },
    )
    prof = (await client.get(f"/api/v1/risk/{account['id']}", headers=h)).json()
    await client.put(f"/api/v1/risk/{account['id']}", headers=h, json={**prof, "schedule_enabled": False})
    r = await client.post("/api/v1/trading/orders", headers=h, json=base)
    assert "MAX_POSITIONS_EXCEEDED" in r.json()["extra"]["violations"]

    await ea_heartbeat(client, ea_h, account, equity=9700)  # -3% -> beyond 2% daily loss
    r = await client.post("/api/v1/trading/orders", headers=h, json=base)
    assert "MAX_DAILY_LOSS_REACHED" in r.json()["extra"]["violations"]
    await ea_heartbeat(client, ea_h, account, equity=9600)  # -4% -> beyond 3% drawdown
    r = await client.post("/api/v1/trading/orders", headers=h, json=base)
    assert set(r.json()["extra"]["violations"]) >= {
        "MAX_DAILY_LOSS_REACHED",
        "MAX_DRAWDOWN_REACHED",
        "MAX_POSITIONS_EXCEEDED",
    }


async def test_idempotent_client_order_id(client: AsyncClient, registered: dict):
    account, _ = await _connected_account(client, registered["headers"])
    h = registered["headers"]
    body = {
        "account_id": account["id"],
        "symbol": "EURUSD",
        "side": "buy",
        "volume": 0.1,
        "sl": 1.08,
        "tp": 1.09,
        "client_order_id": "order-abc",
    }
    first = await client.post("/api/v1/trading/orders", headers=h, json=body)
    second = await client.post("/api/v1/trading/orders", headers=h, json=body)
    assert first.status_code == second.status_code == 201
    assert first.json()["id"] == second.json()["id"]
    conflict = await client.post("/api/v1/trading/orders", headers=h, json={**body, "side": "sell"})
    assert conflict.status_code == 409


async def test_risk_percent_sizing_from_profile(client: AsyncClient, registered: dict):
    account, _ = await _connected_account(client, registered["headers"])
    h = registered["headers"]
    prof = (await client.get(f"/api/v1/risk/{account['id']}", headers=h)).json()
    r = await client.put(
        f"/api/v1/risk/{account['id']}",
        headers=h,
        json={**prof, "sizing_mode": "risk_percent", "risk_percent": 2.0, "max_lot": 1.0},
    )
    assert r.status_code == 200
    order = await client.post(
        "/api/v1/trading/orders",
        headers=h,
        json={"account_id": account["id"], "symbol": "EURUSD", "side": "buy", "sl": 1.0800, "tp": 1.09},
    )
    assert order.status_code == 201, order.text
    # 2% of 10,000 = 200 USD risk; 512 ticks * 1 USD per lot -> 0.39 lots
    assert order.json()["volume"] == pytest.approx(0.39)
    assert order.json()["risk_check"]["computed"]["risk_amount"] == 200.0


async def test_risk_profile_validation(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    h = registered["headers"]
    prof = (await client.get(f"/api/v1/risk/{account['id']}", headers=h)).json()
    r = await client.put(f"/api/v1/risk/{account['id']}", headers=h, json={**prof, "max_lot": 0.001, "min_lot": 0.01})
    assert r.status_code == 422
    r = await client.put(
        f"/api/v1/risk/{account['id']}",
        headers=h,
        json={**prof, "schedule": [{"days": [0], "start": "10:00", "end": "11:00"}]},
    )
    assert r.status_code == 422


async def test_cancel_pending_command(client: AsyncClient, registered: dict):
    account, _ = await _connected_account(client, registered["headers"])
    h = registered["headers"]
    order = (
        await client.post(
            "/api/v1/trading/orders",
            headers=h,
            json={
                "account_id": account["id"],
                "symbol": "EURUSD",
                "side": "buy",
                "volume": 0.1,
                "sl": 1.08,
                "tp": 1.09,
            },
        )
    ).json()
    r = await client.post(f"/api/v1/trading/commands/{order['id']}/cancel", headers=h)
    assert r.status_code == 200 and r.json()["status"] == "cancelled"
    assert (await client.post(f"/api/v1/trading/commands/{order['id']}/cancel", headers=h)).status_code == 409
    listed = (await client.get("/api/v1/trading/commands", headers=h, params={"status": "cancelled"})).json()
    assert [c["id"] for c in listed] == [order["id"]]


async def test_emergency_stop_halts_and_closes(client: AsyncClient, registered: dict):
    account, ea = await _connected_account(client, registered["headers"])
    h = registered["headers"]
    order = (
        await client.post(
            "/api/v1/trading/orders",
            headers=h,
            json={
                "account_id": account["id"],
                "symbol": "EURUSD",
                "side": "buy",
                "volume": 0.1,
                "sl": 1.08,
                "tp": 1.09,
            },
        )
    ).json()
    assert order["status"] == "pending"
    await client.post(
        "/api/v1/ea/positions",
        headers=ea,
        json={
            "positions": [
                {
                    "ticket": 11,
                    "symbol": "EURUSD",
                    "side": "buy",
                    "volume": 0.1,
                    "open_price": 1.08,
                    "profit": 2,
                    "opened_at": "2026-01-01T00:00:00Z",
                },
                {
                    "ticket": 12,
                    "symbol": "XAUUSD",
                    "side": "sell",
                    "volume": 0.5,
                    "open_price": 2400,
                    "profit": -5,
                    "opened_at": "2026-01-01T00:00:00Z",
                },
            ]
        },
    )
    r = await client.post(
        "/api/v1/trading/emergency-stop", headers=h, json={"account_id": account["id"], "close_all": True}
    )
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["cancelled_commands"] == 1 and body["close_commands"] == 2 and body["trading_enabled"] is False

    acc = (await client.get(f"/api/v1/accounts/{account['id']}", headers=h)).json()
    assert acc["trading_enabled"] is False
    # New manual orders are blocked while halted
    r = await client.post(
        "/api/v1/trading/orders",
        headers=h,
        json={"account_id": account["id"], "symbol": "EURUSD", "side": "buy", "volume": 0.1, "sl": 1.08, "tp": 1.09},
    )
    assert r.status_code == 422 and "TRADING_DISABLED" in r.json()["extra"]["violations"]

    # The EA still receives the close commands (bypass), and the heartbeat reports trading disabled
    pending = (await client.get("/api/v1/ea/commands", headers=ea)).json()
    assert [c["source"] for c in pending] == ["emergency_close", "emergency_close"]
    hb = await ea_heartbeat(client, ea, account)
    assert hb["trading_enabled"] is False and hb["pending_commands"] == 0

    # Resume
    r = await client.post(f"/api/v1/risk/{account['id']}/resume", headers=h)
    assert r.status_code == 200
    assert (await client.get(f"/api/v1/accounts/{account['id']}", headers=h)).json()["trading_enabled"] is True


async def test_emergency_stop_all_accounts(client: AsyncClient, registered: dict):
    a1, _ = await _connected_account(client, registered["headers"])
    a2, _ = await _connected_account(
        client, registered["headers"], name="XM", broker="xm", account_login=2, server="XM-Demo"
    )
    r = await client.post("/api/v1/trading/emergency-stop", headers=registered["headers"], json={})
    assert r.status_code == 200 and sorted(r.json()["accounts"]) == sorted([a1["id"], a2["id"]])
    accounts = (await client.get("/api/v1/accounts", headers=registered["headers"])).json()
    assert all(a["trading_enabled"] is False for a in accounts)


async def test_close_and_modify_positions(client: AsyncClient, registered: dict):
    account, ea = await _connected_account(client, registered["headers"])
    h = registered["headers"]
    await client.post(
        "/api/v1/ea/positions",
        headers=ea,
        json={
            "positions": [
                {
                    "ticket": 77,
                    "symbol": "EURUSD",
                    "side": "buy",
                    "volume": 0.2,
                    "open_price": 1.08,
                    "sl": 1.07,
                    "tp": 1.1,
                    "opened_at": "2026-01-01T00:00:00Z",
                }
            ]
        },
    )
    r = await client.post(
        "/api/v1/trading/positions/close", headers=h, json={"account_id": account["id"], "ticket": 77, "volume": 0.5}
    )
    assert r.status_code == 422
    r = await client.post(
        "/api/v1/trading/positions/close", headers=h, json={"account_id": account["id"], "ticket": 77, "volume": 0.1}
    )
    assert r.status_code == 201 and r.json()["action"] == "close" and r.json()["volume"] == 0.1
    r = await client.patch("/api/v1/trading/positions/77", headers=h, json={"account_id": account["id"], "sl": 1.075})
    assert r.status_code == 200 and r.json()["action"] == "modify" and r.json()["sl"] == 1.075
    r = await client.post(
        "/api/v1/trading/positions/close", headers=h, json={"account_id": account["id"], "ticket": 999}
    )
    assert r.status_code == 404
