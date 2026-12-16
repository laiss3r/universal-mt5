"""WebSocket for live updates and the dashboard/audit endpoints."""

from __future__ import annotations

import json
from typing import Annotated

from fastapi import APIRouter, Depends, Query, Request, WebSocket, WebSocketDisconnect
from sqlalchemy import desc, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_rate_limit, get_current_user
from app.core.security import TokenError, decode_token
from app.db.base import get_session
from app.db.models import AuditLog, User
from app.realtime import manager
from app.schemas.audit import AuditLogOut
from app.schemas.dashboard import DashboardSummary
from app.services import dashboard_service

router = APIRouter(tags=["realtime"])


@router.websocket("/ws")
async def websocket_endpoint(
    ws: WebSocket, token: str | None = Query(default=None), settings: Settings = Depends(get_settings)
) -> None:
    raw = token or ws.headers.get("authorization", "").removeprefix("Bearer ").strip()
    if not raw:
        await ws.close(code=4401)
        return
    try:
        payload = decode_token(raw, settings, "access")
    except TokenError:
        await ws.close(code=4401)
        return
    user_id = payload["sub"]
    await manager.connect(user_id, ws)
    try:
        while True:
            raw_msg = await ws.receive_text()
            try:
                data = json.loads(raw_msg)
            except json.JSONDecodeError:
                continue
            if data.get("type") == "ping":
                await ws.send_text(json.dumps({"type": "pong", "data": {}}))
    except WebSocketDisconnect:
        pass
    finally:
        await manager.disconnect(user_id, ws)


@router.get("/dashboard", response_model=DashboardSummary, dependencies=[Depends(enforce_rate_limit)])
async def dashboard(
    request: Request,
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
    account_id: str | None = None,
) -> DashboardSummary:
    return await dashboard_service.build(session, user, active_account_id=account_id)


@router.get("/audit/logs", response_model=list[AuditLogOut], dependencies=[Depends(enforce_rate_limit)])
async def audit_logs(
    user: Annotated[User, Depends(get_current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
    limit: int = Query(default=100, ge=1, le=500),
    action: str | None = None,
) -> list[AuditLogOut]:
    query = select(AuditLog).where(AuditLog.user_id == user.id)
    if action:
        query = query.where(AuditLog.action == action)
    rows = (await session.execute(query.order_by(desc(AuditLog.created_at)).limit(limit))).scalars().all()
    return [AuditLogOut.model_validate(r) for r in rows]
