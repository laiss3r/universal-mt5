from __future__ import annotations

from datetime import datetime
from typing import Any

from pydantic import BaseModel

from app.schemas.common import OrmModel


class AuditLogOut(OrmModel):
    id: str
    account_id: str | None
    action: str
    resource_type: str
    resource_id: str
    detail: dict[str, Any]
    ip: str
    created_at: datetime


class Page(BaseModel):
    items: list[Any]
    total: int
    limit: int
    offset: int
