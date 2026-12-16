"""WebSocket connection manager for live updates to Android clients (per-user fan-out)."""

from __future__ import annotations

import asyncio
import json
import logging
from collections import defaultdict
from typing import Any

from fastapi import WebSocket

log = logging.getLogger("uvicorn.error")


class ConnectionManager:
    def __init__(self) -> None:
        self._by_user: dict[str, set[WebSocket]] = defaultdict(set)
        self._lock = asyncio.Lock()

    async def connect(self, user_id: str, ws: WebSocket) -> None:
        await ws.accept()
        async with self._lock:
            self._by_user[user_id].add(ws)
        await self.send_personal(user_id, ws, {"type": "connection.established", "data": {"user_id": user_id}})

    async def disconnect(self, user_id: str, ws: WebSocket) -> None:
        async with self._lock:
            self._by_user[user_id].discard(ws)
            if not self._by_user[user_id]:
                self._by_user.pop(user_id, None)

    @property
    def connected_users(self) -> int:
        return len(self._by_user)

    async def send_personal(self, user_id: str, ws: WebSocket, message: dict[str, Any]) -> None:
        try:
            await ws.send_text(json.dumps(message, default=str))
        except Exception:
            await self.disconnect(user_id, ws)

    async def publish(self, user_id: str, event: str, data: Any) -> None:
        """Fire-and-forget friendly: never raises so callers can ignore it in request paths."""
        sockets = list(self._by_user.get(user_id, ()))
        if not sockets:
            return
        payload = json.dumps({"type": event, "data": data}, default=str)
        for ws in sockets:
            try:
                await ws.send_text(payload)
            except Exception:
                await self.disconnect(user_id, ws)

    def publish_all(self, user_ids: set[str], event: str, data: Any) -> None:
        for uid in user_ids:
            try:
                loop = asyncio.get_running_loop()
            except RuntimeError:
                return
            loop.create_task(self.publish(uid, event, data))


manager = ConnectionManager()
