"""SQLAlchemy ORM models. Every trading record is scoped to a user through BrokerAccount.user_id."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Any

from sqlalchemy import (
    JSON,
    Boolean,
    DateTime,
    Float,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.utc import utcnow
from app.db.base import Base


def new_id() -> str:
    return uuid.uuid4().hex


class TimestampMixin:
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utcnow, onupdate=utcnow, nullable=False
    )


class User(TimestampMixin, Base):
    __tablename__ = "users"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    email: Mapped[str] = mapped_column(String(320), unique=True, index=True, nullable=False)
    password_hash: Mapped[str] = mapped_column(String(256), nullable=False)
    display_name: Mapped[str] = mapped_column(String(80), nullable=False)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    is_verified: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    active_account_id: Mapped[str | None] = mapped_column(String(36), nullable=True)  # soft ref, validated in service
    preferences: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)

    refresh_tokens: Mapped[list[RefreshToken]] = relationship(back_populates="user", cascade="all, delete-orphan")


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False
    )
    token_hash: Mapped[str] = mapped_column(String(64), unique=True, nullable=False)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)
    user_agent: Mapped[str] = mapped_column(String(256), default="", nullable=False)
    ip: Mapped[str] = mapped_column(String(64), default="", nullable=False)

    user: Mapped[User] = relationship(back_populates="refresh_tokens")


class BrokerAccount(TimestampMixin, Base):
    __tablename__ = "broker_accounts"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False
    )

    name: Mapped[str] = mapped_column(String(80), nullable=False)
    broker: Mapped[str] = mapped_column(
        String(32), nullable=False
    )  # deriv | exness | xm | ic_markets | pepperstone | other
    account_login: Mapped[int] = mapped_column(Integer, nullable=False)
    server: Mapped[str] = mapped_column(String(120), nullable=False)
    account_type: Mapped[str] = mapped_column(String(16), default="demo", nullable=False)  # demo | real | contest
    currency: Mapped[str] = mapped_column(String(8), default="USD", nullable=False)
    leverage: Mapped[int] = mapped_column(Integer, default=0, nullable=False)

    # EA authentication: only a SHA-256 of the secret is stored.
    ea_secret_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    ea_secret_hint: Mapped[str] = mapped_column(String(12), default="", nullable=False)

    # Connection & trading state
    status: Mapped[str] = mapped_column(String(16), default="offline", nullable=False)  # offline | online | error
    last_heartbeat_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    last_error: Mapped[str] = mapped_column(String(400), default="", nullable=False)
    trading_enabled: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    emergency_stopped_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)

    # Last known account snapshot (reported by the EA)
    balance: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    equity: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    margin: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    free_margin: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    day_start_equity: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    peak_equity: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    day_start_date: Mapped[str] = mapped_column(String(10), default="", nullable=False)

    risk_profile: Mapped[RiskProfile | None] = relationship(
        back_populates="account", cascade="all, delete-orphan", uselist=False
    )
    ea_sessions: Mapped[list[EaSession]] = relationship(back_populates="account", cascade="all, delete-orphan")


class RiskProfile(TimestampMixin, Base):
    __tablename__ = "risk_profiles"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), unique=True, index=True, nullable=False
    )

    sizing_mode: Mapped[str] = mapped_column(
        String(16), default="fixed_lot", nullable=False
    )  # fixed_lot | risk_percent
    fixed_lot: Mapped[float] = mapped_column(Float, default=0.01, nullable=False)
    risk_percent: Mapped[float] = mapped_column(Float, default=1.0, nullable=False)
    min_lot: Mapped[float] = mapped_column(Float, default=0.01, nullable=False)
    max_lot: Mapped[float] = mapped_column(Float, default=1.0, nullable=False)

    max_daily_loss_percent: Mapped[float] = mapped_column(Float, default=5.0, nullable=False)
    max_drawdown_percent: Mapped[float] = mapped_column(Float, default=15.0, nullable=False)
    max_open_positions: Mapped[int] = mapped_column(Integer, default=5, nullable=False)
    require_stop_loss: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)

    schedule_enabled: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    schedule_timezone: Mapped[str] = mapped_column(String(64), default="UTC", nullable=False)
    schedule: Mapped[list[dict[str, Any]]] = mapped_column(
        JSON, default=list, nullable=False
    )  # [{days:[1..7], start:"HH:MM", end:"HH:MM"}]

    break_even_enabled: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    break_even_trigger_points: Mapped[int] = mapped_column(Integer, default=200, nullable=False)
    break_even_offset_points: Mapped[int] = mapped_column(Integer, default=20, nullable=False)
    trailing_enabled: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    trailing_start_points: Mapped[int] = mapped_column(Integer, default=300, nullable=False)
    trailing_distance_points: Mapped[int] = mapped_column(Integer, default=150, nullable=False)

    account: Mapped[BrokerAccount] = relationship(back_populates="risk_profile")


class TradingCommand(TimestampMixin, Base):
    __tablename__ = "trading_commands"
    __table_args__ = (
        UniqueConstraint("user_id", "client_order_id", name="uq_command_client_order"),
        Index("ix_commands_account_status", "account_id", "status"),
    )

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False
    )
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    client_order_id: Mapped[str] = mapped_column(String(64), nullable=False)

    action: Mapped[str] = mapped_column(String(16), nullable=False)  # open | close | modify
    side: Mapped[str] = mapped_column(String(8), default="", nullable=False)  # buy | sell (open) ; "" for close/modify
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    volume: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    sl: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    tp: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    position_ticket: Mapped[int] = mapped_column(Integer, default=0, nullable=False)

    source: Mapped[str] = mapped_column(
        String(48), default="manual", nullable=False
    )  # manual | strategy:<id> | emergency_close
    is_automated: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    status: Mapped[str] = mapped_column(String(16), default="pending", nullable=False, index=True)
    # pending -> dispatched -> filled | rejected | error ; cancelled | expired

    risk_check: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    result: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    reason: Mapped[str] = mapped_column(String(300), default="", nullable=False)

    dispatched_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    completed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)


class Position(Base):
    __tablename__ = "positions"
    __table_args__ = (UniqueConstraint("account_id", "ticket", name="uq_position_ticket"),)

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    ticket: Mapped[int] = mapped_column(Integer, nullable=False)
    symbol: Mapped[str] = mapped_column(String(32), index=True, nullable=False)
    side: Mapped[str] = mapped_column(String(8), nullable=False)  # buy | sell
    volume: Mapped[float] = mapped_column(Float, nullable=False)
    open_price: Mapped[float] = mapped_column(Float, nullable=False)
    current_price: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    sl: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    tp: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    profit: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    swap: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    commission: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    magic: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    comment: Mapped[str] = mapped_column(String(120), default="", nullable=False)
    opened_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utcnow, onupdate=utcnow, nullable=False
    )


class Deal(Base):
    __tablename__ = "deals"
    __table_args__ = (UniqueConstraint("account_id", "deal_ticket", name="uq_deal_ticket"),)

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    deal_ticket: Mapped[int] = mapped_column(Integer, nullable=False)
    order_ticket: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    symbol: Mapped[str] = mapped_column(String(32), index=True, nullable=False)
    side: Mapped[str] = mapped_column(String(8), nullable=False)  # buy | sell
    entry: Mapped[str] = mapped_column(String(8), nullable=False)  # in | out | inout
    volume: Mapped[float] = mapped_column(Float, nullable=False)
    price: Mapped[float] = mapped_column(Float, nullable=False)
    profit: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    commission: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    swap: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    balance: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    magic: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    comment: Mapped[str] = mapped_column(String(120), default="", nullable=False)
    reason: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    occurred_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True, nullable=False)


class EquitySnapshot(Base):
    __tablename__ = "equity_snapshots"
    __table_args__ = (Index("ix_equity_account_time", "account_id", "recorded_at"),)

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    balance: Mapped[float] = mapped_column(Float, nullable=False)
    equity: Mapped[float] = mapped_column(Float, nullable=False)
    margin: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    free_margin: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    recorded_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class SymbolInfo(Base):
    __tablename__ = "symbol_infos"
    __table_args__ = (UniqueConstraint("account_id", "symbol", name="uq_symbol_info"),)

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    description: Mapped[str] = mapped_column(String(120), default="", nullable=False)
    digits: Mapped[int] = mapped_column(Integer, default=5, nullable=False)
    point: Mapped[float] = mapped_column(Float, default=0.00001, nullable=False)
    tick_size: Mapped[float] = mapped_column(Float, default=0.00001, nullable=False)
    tick_value: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    lot_step: Mapped[float] = mapped_column(Float, default=0.01, nullable=False)
    min_lot: Mapped[float] = mapped_column(Float, default=0.01, nullable=False)
    max_lot: Mapped[float] = mapped_column(Float, default=100.0, nullable=False)
    contract_size: Mapped[float] = mapped_column(Float, default=100000.0, nullable=False)
    bid: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    ask: Mapped[float] = mapped_column(Float, default=0.0, nullable=False)
    spread: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    trading_mode: Mapped[str] = mapped_column(String(16), default="enabled", nullable=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utcnow, onupdate=utcnow, nullable=False
    )


class Candle(Base):
    __tablename__ = "candles"
    __table_args__ = (
        UniqueConstraint("account_id", "symbol", "timeframe", "time", name="uq_candle"),
        Index("ix_candles_symbol_time", "symbol", "timeframe", "time"),
    )

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    timeframe: Mapped[str] = mapped_column(String(8), nullable=False)  # M1 | M5 | M15 | M30 | H1 | H4 | D1 | W1 | MN1
    time: Mapped[int] = mapped_column(Integer, nullable=False)  # bar open time, unix seconds
    open: Mapped[float] = mapped_column(Float, nullable=False)
    high: Mapped[float] = mapped_column(Float, nullable=False)
    low: Mapped[float] = mapped_column(Float, nullable=False)
    close: Mapped[float] = mapped_column(Float, nullable=False)
    tick_volume: Mapped[int] = mapped_column(Integer, default=0, nullable=False)


class Strategy(TimestampMixin, Base):
    __tablename__ = "strategies"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False
    )
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    name: Mapped[str] = mapped_column(String(80), nullable=False)
    strategy_type: Mapped[str] = mapped_column(String(24), nullable=False)
    timeframe: Mapped[str] = mapped_column(String(8), default="M15", nullable=False)
    symbols: Mapped[list[str]] = mapped_column(JSON, default=list, nullable=False)
    params: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    mode: Mapped[str] = mapped_column(String(8), default="demo", nullable=False)  # shadow | demo | live
    is_active: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    last_signal: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    last_signal_bar: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    last_evaluated_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    stats: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)


class AiAnalysis(Base):
    __tablename__ = "ai_analyses"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False
    )
    account_id: Mapped[str | None] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="SET NULL"), nullable=True
    )
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    timeframe: Mapped[str] = mapped_column(String(8), nullable=False)
    question: Mapped[str] = mapped_column(Text, default="", nullable=False)
    provider: Mapped[str] = mapped_column(String(24), nullable=False)
    model: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    request_summary: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    result: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False, index=True)


class AuditLog(Base):
    __tablename__ = "audit_logs"
    __table_args__ = (Index("ix_audit_user_time", "user_id", "created_at"),)

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    user_id: Mapped[str | None] = mapped_column(String(36), nullable=True, index=True)
    action: Mapped[str] = mapped_column(String(48), nullable=False, index=True)
    resource_type: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    resource_id: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    detail: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    ip: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False, index=True)


class EaSession(Base):
    __tablename__ = "ea_sessions"

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    account_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("broker_accounts.id", ondelete="CASCADE"), index=True, nullable=False
    )
    jti: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    ip: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    terminal: Mapped[str] = mapped_column(String(200), default="", nullable=False)
    client_version: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    connected_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)
    last_seen_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)

    account: Mapped[BrokerAccount] = relationship(back_populates="ea_sessions")
