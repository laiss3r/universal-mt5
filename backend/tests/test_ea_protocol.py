"""End-to-end EA protocol tests: auth, heartbeat, commands, positions, deals, candles, symbols."""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from httpx import AsyncClient

from tests.conftest import ea_auth, ea_heartbeat, make_account

pytestmark = pytest.mark.asyncio

SYMBOLS = [
    {
        "symbol": "EURUSD",
        "digits": 5,
        "point": 0.00001,
        "tick_size": 0.00001,
        "tick_value": 1.0,
        "lot_step": 0.01,
        "min_lot": 0.01,
        "max_lot": 50,
        "contract_size": 100000,
        "bid": 1.08500,
        "ask": 1.08512,
        "spread": 12,
    },
    {
        "symbol": "XAUUSD",
        "digits": 2,
        "point": 0.01,
        "tick_size": 0.01,
        "tick_value": 1.0,
        "lot_step": 0.01,
        "min_lot": 0.01,
        "max_lot": 10,
        "contract_size": 100,
        "bid": 2400.00,
        "ask": 2400.30,
        "spread": 30,
    },
]


async def test_ea_auth_rejects_bad_secret(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    r = await client.post("/api/v1/ea/auth", json={"account_id": account["id"], "api_secret": "x" * 40})
    assert r.status_code == 401
    r = await client.post("/api/v1/ea/auth", json={"account_id": "does-not-exist", "api_secret": account["ea_secret"]})
    assert r.status_code == 401


async def test_heartbeat_updates_account_and_anchors_day(client: AsyncClient, registered: dict, factory):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    hb = await ea_heartbeat(client, ea, account, balance=5000, equity=5100)
    assert hb["trading_enabled"] is True
    assert hb["risk_limits"]["max_open_positions"] == 5
    assert hb["config"]["candle_symbols"] == ["EURUSD"]

    # Loss within the day: day_start_equity stays anchored at the first heartbeat of the day
    await ea_heartbeat(client, ea, account, balance=5000, equity=4800)
    acc = (await client.get(f"/api/v1/accounts/{account['id']}", headers=registered["headers"])).json()
    assert acc["status"] == "online"
    assert acc["equity"] == 4800
    status = (await client.get(f"/api/v1/risk/{account['id']}/status", headers=registered["headers"])).json()
    assert status["daily_loss_percent"] == pytest.approx(300 / 5100 * 100, rel=1e-3)  # 5.88% > 5% limit
    assert "Maximum daily loss" in " ".join(status["reasons"])

    # Equity snapshot recorded for the dashboard curve
    dash = (await client.get("/api/v1/dashboard", headers=registered["headers"])).json()
    assert len(dash["equity_curve"]) >= 1
    assert dash["equity_curve"][0]["equity"] in (5100.0, 4800.0)


async def test_full_command_lifecycle(client: AsyncClient, registered: dict, factory):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account)

    order = await client.post(
        "/api/v1/trading/orders",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "symbol": "EURUSD",
            "side": "buy",
            "volume": 0.1,
            "sl": 1.0800,
            "tp": 1.0900,
        },
    )
    assert order.status_code == 201, order.text
    cmd = order.json()
    assert cmd["status"] == "pending" and cmd["risk_check"]["allowed"] is True
    assert cmd["risk_check"]["computed"]["volume"] == 0.1

    # EA polls: gets exactly one command, marked dispatched
    pending = await client.get("/api/v1/ea/commands", headers=ea)
    assert pending.status_code == 200 and len(pending.json()) == 1
    assert pending.json()[0]["id"] == cmd["id"]
    assert (await client.get("/api/v1/ea/commands", headers=ea)).json() == []

    # EA executes and reports
    res = await client.post(
        f"/api/v1/ea/commands/{cmd['id']}/result",
        headers=ea,
        json={
            "status": "filled",
            "ticket": 987001,
            "deal_ticket": 987002,
            "price": 1.08512,
            "sl": 1.08,
            "tp": 1.09,
            "volume": 0.1,
            "retcode": "10009",
            "message": "done",
            "position_ticket": 987001,
        },
    )
    assert res.status_code == 200 and res.json()["status"] == "filled"
    # A second result for the same command is refused
    assert (
        await client.post(f"/api/v1/ea/commands/{cmd['id']}/result", headers=ea, json={"status": "filled"})
    ).status_code == 409

    mine = (await client.get(f"/api/v1/trading/commands/{cmd['id']}", headers=registered["headers"])).json()
    assert mine["status"] == "filled" and mine["result"]["ticket"] == 987001

    # Position sync from EA, then history
    r = await client.post(
        "/api/v1/ea/positions",
        headers=ea,
        json={
            "positions": [
                {
                    "ticket": 987001,
                    "symbol": "EURUSD",
                    "side": "buy",
                    "volume": 0.1,
                    "open_price": 1.08512,
                    "current_price": 1.0860,
                    "sl": 1.08,
                    "tp": 1.09,
                    "profit": 8.8,
                    "opened_at": datetime.now(UTC).isoformat(),
                }
            ]
        },
    )
    assert r.json()["synced"] == 1
    positions = (await client.get("/api/v1/trading/positions", headers=registered["headers"])).json()
    assert len(positions) == 1 and positions[0]["net_profit"] == pytest.approx(8.8)
    # Second sync without the position removes it
    r = await client.post("/api/v1/ea/positions", headers=ea, json={"positions": []})
    assert r.json()["removed"] == 1
    assert (await client.get("/api/v1/trading/positions", headers=registered["headers"])).json() == []

    deals_payload = {
        "deals": [
            {
                "deal_ticket": 987002,
                "order_ticket": 987001,
                "symbol": "EURUSD",
                "side": "buy",
                "entry": "in",
                "volume": 0.1,
                "price": 1.08512,
                "profit": 0,
                "commission": -0.5,
                "occurred_at": datetime.now(UTC).isoformat(),
            }
        ]
    }
    assert (await client.post("/api/v1/ea/deals", headers=ea, json=deals_payload)).json()["inserted"] == 1
    assert (await client.post("/api/v1/ea/deals", headers=ea, json=deals_payload)).json()["duplicates"] == 1
    history = (await client.get("/api/v1/trading/history", headers=registered["headers"])).json()
    assert len(history) == 1 and history[0]["net_profit"] == pytest.approx(-0.5)


async def test_command_expiry(client: AsyncClient, registered: dict, factory, settings):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    await ea_heartbeat(client, ea, account)
    settings.command_ttl_seconds = 0
    order = await client.post(
        "/api/v1/trading/orders",
        headers=registered["headers"],
        json={"account_id": account["id"], "symbol": "EURUSD", "side": "buy", "volume": 0.1, "sl": 1.08, "tp": 1.09},
    )
    assert order.status_code == 201
    cmd_id = order.json()["id"]
    from app.services import command_service

    async with factory() as session:
        assert await command_service.expire_stale(session) == 1
        await session.commit()
    assert (await client.get(f"/api/v1/trading/commands/{cmd_id}", headers=registered["headers"])).json()[
        "status"
    ] == "expired"
    assert (await client.get("/api/v1/ea/commands", headers=ea)).json() == []


async def test_candles_and_market_overview(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    candles = [
        {
            "time": 1700000000 + i * 60,
            "open": 1.08 + i * 1e-4,
            "high": 1.081 + i * 1e-4,
            "low": 1.079 + i * 1e-4,
            "close": 1.0805 + i * 1e-4,
        }
        for i in range(50)
    ]
    r = await client.post(
        "/api/v1/ea/candles", headers=ea, json={"symbol": "eurusd", "timeframe": "m15", "candles": candles}
    )
    assert r.json() == {"inserted": 50, "received": 50}
    r = await client.post(
        "/api/v1/ea/candles", headers=ea, json={"symbol": "EURUSD", "timeframe": "M15", "candles": candles}
    )
    assert r.json()["inserted"] == 0  # idempotent upsert

    got = (
        await client.get(
            "/api/v1/market/candles",
            params={"symbol": "EURUSD", "timeframe": "M15", "limit": 10},
            headers=registered["headers"],
        )
    ).json()
    assert len(got) == 10 and got[0]["time"] == 1700000000 + 40 * 60
    assert [c["time"] for c in got] == sorted(c["time"] for c in got)

    await client.post("/api/v1/ea/symbols", headers=ea, json={"symbols": SYMBOLS})
    overview = (await client.get("/api/v1/market/symbols", headers=registered["headers"])).json()
    syms = {s["symbol"]: s for s in overview["symbols"]}
    assert syms["EURUSD"]["last_price"] == pytest.approx(1.0805 + 49 * 1e-4)
    assert syms["EURUSD"]["bid"] == 1.085 and syms["XAUUSD"]["digits"] == 2
    info = (await client.get("/api/v1/market/symbols/EURUSD/info", headers=registered["headers"])).json()
    assert info["tick_value"] == 1.0 and info["lot_step"] == 0.01


async def test_ea_config_reflects_strategy_symbols(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    r = await client.post(
        "/api/v1/strategies",
        headers=registered["headers"],
        json={
            "account_id": account["id"],
            "name": "RSI bot",
            "strategy_type": "rsi",
            "timeframe": "H1",
            "symbols": ["gbpusd", "XAUUSD"],
            "mode": "shadow",
            "is_active": True,
        },
    )
    assert r.status_code == 201
    cfg = (await client.get("/api/v1/ea/config", headers=ea)).json()
    assert cfg["candle_symbols"] == ["GBPUSD", "XAUUSD"]  # union of active strategy symbols
    assert "H1" in cfg["candle_timeframes"]
