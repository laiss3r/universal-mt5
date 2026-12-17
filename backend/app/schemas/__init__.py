"""Request/response schemas. Imported lazily by routers."""

from app.schemas.accounts import AccountOut, AccountUpdate, AccountWithSecret
from app.schemas.ai import AiAnalysisOut, AnalysisRequest, AnalysisResult
from app.schemas.audit import AuditLogOut
from app.schemas.auth import AccountToken, PairRequest, PairResponse, TokenRequest
from app.schemas.common import HealthOut, MessageOut, OrmModel
from app.schemas.dashboard import DashboardSummary
from app.schemas.ea import (
    EaAuthRequest,
    EaAuthResponse,
    EaCandle,
    EaCommandOut,
    EaCommandResult,
    EaConfig,
    EaDeal,
    EaHeartbeatRequest,
    EaHeartbeatResponse,
    EaPosition,
    EaSymbolInfo,
)
from app.schemas.market import CandleOut, SymbolInfoOut, SymbolOut
from app.schemas.risk import RiskProfileIn, RiskProfileOut, RiskStatus
from app.schemas.strategies import BacktestResult, StrategyCreate, StrategyOut, StrategyUpdate
from app.schemas.trading import (
    CommandOut,
    DealOut,
    EmergencyStopRequest,
    ModifyPositionRequest,
    OrderRequest,
    PositionOut,
)

__all__ = [
    "AccountOut",
    "AccountUpdate",
    "AccountWithSecret",
    "AiAnalysisOut",
    "AnalysisRequest",
    "AnalysisResult",
    "AuditLogOut",
    "AccountToken",
    "PairRequest",
    "PairResponse",
    "TokenRequest",
    "HealthOut",
    "MessageOut",
    "OrmModel",
    "DashboardSummary",
    "EaAuthRequest",
    "EaAuthResponse",
    "EaCandle",
    "EaCommandOut",
    "EaCommandResult",
    "EaConfig",
    "EaDeal",
    "EaHeartbeatRequest",
    "EaHeartbeatResponse",
    "EaPosition",
    "EaSymbolInfo",
    "CandleOut",
    "SymbolInfoOut",
    "SymbolOut",
    "RiskProfileIn",
    "RiskProfileOut",
    "RiskStatus",
    "BacktestResult",
    "StrategyCreate",
    "StrategyOut",
    "StrategyUpdate",
    "CommandOut",
    "DealOut",
    "EmergencyStopRequest",
    "ModifyPositionRequest",
    "OrderRequest",
    "PositionOut",
]
