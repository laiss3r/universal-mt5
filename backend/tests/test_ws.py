"""WebSocket live updates and token validation."""

from __future__ import annotations

import asyncio
import json
from contextlib import asynccontextmanager

import pytest
from httpx import AsyncClient
from httpx_ws import WebSocketDisconnect, WebSocketUpgradeError, aconnect_ws
from httpx_ws.transport import ASGIWebSocketTransport

from app.realtime import ConnectionManager
from tests.conftest import ea_auth, make_account

pytestmark = pytest.mark.asyncio


@asynccontextmanager
async def ws_client(app):
    """Created inside the test task: pytest-asyncio runs fixtures in their own tasks, which breaks anyio cancel scopes."""
    async with AsyncClient(transport=ASGIWebSocketTransport(app=app), base_url="http://test") as c:
        yield c


async def test_ws_rejects_bad_token(app):
    try:
        async with ws_client(app) as c:
            async with aconnect_ws("/api/v1/ws?token=garbage", client=c):
                pass
    except* (WebSocketUpgradeError, WebSocketDisconnect):
        pass  # httpx-ws may surface the close inside an ExceptionGroup
    else:
        raise AssertionError("a websocket with an invalid token must be refused")


async def test_ws_connects_and_receives_events(client: AsyncClient, registered: dict, app):
    token = registered["tokens"]["access_token"]
    async with ws_client(app) as c, aconnect_ws(f"/api/v1/ws?token={token}", client=c) as ws:
        hello = json.loads(await ws.receive_text())
        assert hello["type"] == "connection.established"
        # A trading event published for this user arrives on the socket
        from app.realtime import manager

        await manager.publish(registered["tokens"]["user"]["id"], "account.updated", {"id": "abc", "equity": 1.5})
        msg = json.loads(await asyncio.wait_for(ws.receive_text(), 2))
        assert msg["type"] == "account.updated" and msg["data"]["equity"] == 1.5
        # ping/pong
        await ws.send_text(json.dumps({"type": "ping"}))
        assert json.loads(await ws.receive_text())["type"] == "pong"
        assert manager.connected_users == 1
    await asyncio.sleep(0.05)
    assert manager.connected_users == 0


async def test_ws_events_flow_from_ea_heartbeat(client: AsyncClient, registered: dict, app):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    token = registered["tokens"]["access_token"]
    async with ws_client(app) as c, aconnect_ws(f"/api/v1/ws?token={token}", client=c) as ws:
        await ws.receive_text()
        await client.post(
            "/api/v1/ea/heartbeat",
            headers=ea,
            json={"account_login": 1, "server": "s", "balance": 1, "equity": 2, "open_positions": 0},
        )
        msg = json.loads(await asyncio.wait_for(ws.receive_text(), 2))
        assert msg["type"] == "account.updated" and msg["data"]["equity"] == 2


async def test_manager_publish_without_subscribers_is_noop():
    m = ConnectionManager()
    await m.publish("nobody", "x", {"a": 1})
    assert m.connected_users == 0
