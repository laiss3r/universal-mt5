"""Shared pydantic base models."""

from __future__ import annotations

from datetime import datetime
from typing import Any

from pydantic import BaseModel, ConfigDict, field_serializer


class OrmModel(BaseModel):
    """Base for schemas serialized from ORM objects."""

    model_config = ConfigDict(from_attributes=True)

    @field_serializer("*")
    def _serialize(self, v: Any, _info):  # noqa: ANN001
        if isinstance(v, datetime):
            return v if v.tzinfo else v.replace(tzinfo=__import__("datetime").UTC)
        return v


class MessageOut(BaseModel):
    message: str
    details: dict[str, Any] = {}


class HealthOut(BaseModel):
    status: str
    version: str
    database: str
    redis: str
    time: datetime
