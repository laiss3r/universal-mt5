"""Audit trail writer."""

from __future__ import annotations

from typing import Any

from sqlalchemy.ext.asyncio import AsyncSession

from app.db.models import AuditLog


async def record(
    session: AsyncSession,
    *,
    action: str,
    account_id: str | None = None,
    resource_type: str = "",
    resource_id: str = "",
    detail: dict[str, Any] | None = None,
    ip: str = "",
) -> AuditLog:
    entry = AuditLog(
        account_id=account_id,
        action=action,
        resource_type=resource_type,
        resource_id=str(resource_id),
        detail=detail or {},
        ip=ip or "",
    )
    session.add(entry)
    await session.flush()
    return entry


def redact(detail: dict[str, Any]) -> dict[str, Any]:
    """Remove obviously sensitive keys before persisting audit details."""
    blocked = {"password", "api_secret", "ea_secret", "refresh_token", "access_token", "token", "authorization"}
    return {k: ("***" if k.lower() in blocked else v) for k, v in detail.items()}
