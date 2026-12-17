"""AI assistant endpoints. Analysis only — never execution."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Query, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings, get_settings
from app.core.dependencies import enforce_rate_limit, get_current_account
from app.core.errors import Validation
from app.db.base import get_session
from app.db.models import BrokerAccount
from app.realtime import manager
from app.schemas.ai import AiAnalysisOut, AnalysisRequest, AnalysisResult
from app.services import ai_service, audit

router = APIRouter(prefix="/ai", tags=["ai"])


def _ip(request: Request) -> str:
    return (
        request.headers.get("x-forwarded-for", request.client.host if request.client else "unknown")
        .split(",")[0]
        .strip()
    )


@router.get("/config", dependencies=[Depends(enforce_rate_limit)])
async def config(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> dict:
    return {
        "provider": settings.ai_provider,
        "model": settings.ai_model if settings.ai_provider == "openai_compatible" else "umt5-analyst-1",
        "external": settings.ai_provider == "openai_compatible",
        "disclaimer": ai_service.DISCLAIMER,
    }


@router.post(
    "/analyze",
    response_model=AnalysisResult,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(enforce_rate_limit)],
)
async def analyze(
    req: AnalysisRequest,
    request: Request,
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> AnalysisResult:
    try:
        result, _row = await ai_service.analyze(session, account, req, settings)
    except ValueError as exc:
        raise Validation(str(exc)) from exc
    await audit.record(
        session,
        action="ai.analyze",
        account_id=account.id,
        resource_type="ai_analysis",
        resource_id=_row.id,
        detail={
            "symbol": req.symbol,
            "timeframe": req.timeframe,
            "provider": result.provider,
            "fallback": result.fallback,
        },
        ip=_ip(request),
    )
    await session.commit()
    await manager.publish(account.id, "ai.completed", result.model_dump(mode="json"))
    return result


@router.get("/analyses", response_model=list[AiAnalysisOut], dependencies=[Depends(enforce_rate_limit)])
async def list_analyses(
    account: Annotated[BrokerAccount, Depends(get_current_account)],
    session: Annotated[AsyncSession, Depends(get_session)],
    limit: int = Query(default=20, ge=1, le=100),
) -> list[AiAnalysisOut]:
    return [AiAnalysisOut.model_validate(r) for r in await ai_service.list_analyses(session, account.id, limit)]
