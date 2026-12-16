"""AI assistant: market analysis, explanations, strategy evaluation and risk analysis.

Design rule: this module produces *text and numbers only*. It has no import of command_service or any
execution path, and an architecture test enforces that. Every result carries a disclaimer.
"""

from __future__ import annotations

import json
import logging
from dataclasses import dataclass
from typing import Any, Protocol

import httpx
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.utc import utcnow
from app.db.models import AiAnalysis, BrokerAccount, Deal, Position, Strategy, SymbolInfo
from app.schemas.ai import AiAnalysisOut, AnalysisRequest, AnalysisResult, IndicatorSnapshot
from app.services import indicators as ind
from app.services import market_service
from app.services.strategies import Bar, Signal, build

log = logging.getLogger("uvicorn.error")
DISCLAIMER = (
    "AI output is informational only and is not investment advice. It never places, modifies or closes trades; "
    "all orders are subject to your risk profile and must be executed through the trading engine."
)


@dataclass
class AnalysisContext:
    symbol: str
    timeframe: str
    question: str
    bars: list[Bar]
    account: dict[str, Any] | None
    open_positions: list[dict[str, Any]]
    performance: dict[str, Any]
    strategies: list[dict[str, Any]]


class AIProvider(Protocol):
    name: str
    model: str

    async def analyze(self, ctx: AnalysisContext) -> AnalysisResult: ...


# ------------------------------------------------------------------ rule based provider
def _snapshot(bars: list[Bar]) -> IndicatorSnapshot:
    closes = [b.close for b in bars]
    sma20 = ind.sma(closes, 20)
    sma50 = ind.sma(closes, 50)
    ema12 = ind.ema(closes, 12)
    ema26 = ind.ema(closes, 26)
    rsi14 = ind.rsi(closes, 14)
    line, sig, hist = ind.macd(closes)
    mid, upper, lower = ind.bollinger(closes)
    atr14 = ind.atr([b.high for b in bars], [b.low for b in bars], closes, 14)
    return IndicatorSnapshot(
        close=closes[-1],
        sma20=sma20[-1],
        sma50=sma50[-1],
        ema12=ema12[-1],
        ema26=ema26[-1],
        rsi14=rsi14[-1],
        macd=line[-1],
        macd_signal=sig[-1],
        macd_hist=hist[-1],
        bb_upper=upper[-1],
        bb_lower=lower[-1],
        atr14=atr14[-1],
        high20=ind.highest([b.high for b in bars], 20),
        low20=ind.lowest([b.low for b in bars], 20),
    )


def _fmt(v: float | None, digits: int = 5) -> str:
    return "n/a" if v is None else f"{v:.{digits}f}"


class RuleBasedProvider:
    """Deterministic analyst built on the same indicators the strategies use. Works fully offline."""

    name = "rule"
    model = "umt5-analyst-1"

    async def analyze(self, ctx: AnalysisContext) -> AnalysisResult:
        bars = ctx.bars
        snap = _snapshot(bars)
        explanations: list[str] = []
        recommendations: list[str] = []
        trend = momentum = volatility = "neutral"

        if snap.sma20 is not None and snap.sma50 is not None:
            if snap.sma20 > snap.sma50:
                trend = "up"
                explanations.append(
                    f"SMA20 ({_fmt(snap.sma20)}) is above SMA50 ({_fmt(snap.sma50)}): bullish structure."
                )
            else:
                trend = "down"
                explanations.append(
                    f"SMA20 ({_fmt(snap.sma20)}) is below SMA50 ({_fmt(snap.sma50)}): bearish structure."
                )
        if snap.macd_hist is not None:
            momentum = "bullish" if snap.macd_hist > 0 else "bearish"
            explanations.append(
                f"MACD histogram is {'positive' if snap.macd_hist > 0 else 'negative'} ({snap.macd_hist:.6f})."
            )
        if snap.rsi14 is not None:
            if snap.rsi14 >= 70:
                momentum = "overbought"
                explanations.append(
                    f"RSI(14) {_fmt(snap.rsi14, 1)} signals overbought conditions; watch for a pullback."
                )
            elif snap.rsi14 <= 30:
                momentum = "oversold"
                explanations.append(f"RSI(14) {_fmt(snap.rsi14, 1)} signals oversold conditions; watch for a bounce.")
            else:
                explanations.append(f"RSI(14) {_fmt(snap.rsi14, 1)} is in neutral territory.")
        if snap.atr14 is not None and snap.close:
            ratio = snap.atr14 / snap.close * 100.0
            volatility = "high" if ratio > 0.5 else ("low" if ratio < 0.15 else "normal")
            explanations.append(f"ATR(14) is {_fmt(snap.atr14)} ({ratio:.2f}% of price): {volatility} volatility.")
        if snap.bb_upper is not None and snap.bb_lower is not None and snap.bb_upper > 0:
            width = (snap.bb_upper - snap.bb_lower) / snap.bb_upper * 100.0
            explanations.append(
                f"Bollinger bandwidth is {width:.2f}% ({'expanding' if width > 1.5 else 'contracting'} regime)."
            )

        # Which of the modular strategies would fire on the last closed bar?
        for st_type in ("ma_cross", "rsi", "macd", "bollinger", "breakout", "trend_follow", "price_action"):
            try:
                sig: Signal | None = build(st_type, {}).generate(bars)
            except ValueError:
                sig = None
            if sig is not None:
                explanations.append(
                    f"{st_type.replace('_', ' ').title()}: {sig.reason} → {sig.side.upper()} signal "
                    f"(confidence {sig.confidence:.0%})."
                )

        if trend == "up" or trend == "down":
            recommendations += [
                "Trend-following setups (EMA crossover, breakout) tend to suit the current directional structure."
            ]
        else:
            recommendations += [
                "Mean-reversion setups (RSI extremes, Bollinger re-entry) tend to suit range-bound conditions."
            ]
        if volatility == "high":
            recommendations.append(
                "Volatility is high: use wider stops and smaller position size rather than larger lots."
            )
        elif volatility == "low":
            recommendations.append("Volatility is low: breakout strategies may produce fewer but cleaner signals.")
        if ctx.strategies:
            names = ", ".join(s.get("name", "?") for s in ctx.strategies[:5])
            recommendations.append(
                f"Configured strategies on this account: {names}. Compare their backtests before enabling live mode."
            )

        levels: list[dict[str, Any]] = []
        if snap.high20 is not None:
            levels.append({"type": "resistance", "price": snap.high20, "note": "20-bar high"})
        if snap.low20 is not None:
            levels.append({"type": "support", "price": snap.low20, "note": "20-bar low"})
        if snap.bb_upper is not None:
            levels.append({"type": "band", "price": snap.bb_upper, "note": "Bollinger upper"})
        if snap.bb_lower is not None:
            levels.append({"type": "band", "price": snap.bb_lower, "note": "Bollinger lower"})

        risk: list[str] = []
        if ctx.account:
            eq = float(ctx.account.get("equity", 0) or 0)
            dd = float(ctx.account.get("drawdown_percent", 0) or 0)
            dl = float(ctx.account.get("daily_loss_percent", 0) or 0)
            risk.append(f"Equity {eq:.2f} {ctx.account.get('currency', '')}; daily loss {dl:.2f}%, drawdown {dd:.2f}%.")
            if not ctx.account.get("trading_enabled", True):
                risk.append("Trading is currently disabled for this account (emergency stop).")
        if ctx.open_positions:
            same = [p for p in ctx.open_positions if p.get("symbol") == ctx.symbol]
            if same:
                risk.append(
                    f"You already hold {len(same)} position(s) in {ctx.symbol}; a new trade increases concentration."
                )
            floating = sum(float(p.get("profit", 0) or 0) for p in ctx.open_positions)
            risk.append(f"Total floating P/L across {len(ctx.open_positions)} position(s): {floating:.2f}.")
        else:
            risk.append("No open positions: a new trade would be the first exposure on this account.")
        risk.append("Use a stop loss; the risk engine blocks orders without one when required by the profile.")

        perf = None
        if ctx.performance and ctx.performance.get("closed_trades", 0) > 0:
            perf = (
                f"History: {ctx.performance['closed_trades']} closed trades, "
                f"win rate {ctx.performance['win_rate']:.1f}%, "
                f"net {ctx.performance['net_profit']:.2f}, profit factor {ctx.performance['profit_factor']:.2f}."
            )

        summary = (
            f"{ctx.symbol} {ctx.timeframe}: trend {trend}, momentum {momentum}, volatility {volatility}. "
            f"Last close {_fmt(snap.close)}. {len(ctx.open_positions)} open position(s)."
        )
        if ctx.question:
            summary = f"Q: {ctx.question.strip()} — " + summary
        return AnalysisResult(
            symbol=ctx.symbol,
            timeframe=ctx.timeframe,
            provider=self.name,
            model=self.model,
            generated_at=utcnow(),
            summary=summary,
            trend=trend,
            momentum=momentum,
            volatility=volatility,
            indicators=snap,
            key_levels=levels,
            signal_explanations=explanations,
            strategy_recommendations=recommendations,
            risk_analysis=risk,
            performance_summary=perf,
            disclaimer=DISCLAIMER,
        )


# ------------------------------------------------------------------ OpenAI-compatible provider
SYSTEM_PROMPT = (
    "You are a disciplined trading analyst for an MT5 automation platform. You NEVER place, modify or close trades "
    "and you never promise returns. Analyse the provided market context and respond with STRICT JSON matching: "
    '{"summary": string, "trend": "up|down|neutral", "momentum": "bullish|bearish|overbought|oversold|neutral", '
    '"volatility": "high|normal|low", "signal_explanations": [string], "strategy_recommendations": [string], '
    '"risk_analysis": [string]}. Base every statement on the data provided. If data is insufficient say so.'
)


class OpenAICompatibleProvider:
    name = "openai_compatible"

    def __init__(self, settings: Settings, client: httpx.AsyncClient | None = None, fallback: AIProvider | None = None):
        self.model = settings.ai_model
        self._settings = settings
        self._client = client or httpx.AsyncClient(timeout=settings.ai_timeout_seconds)
        self._fallback = fallback or RuleBasedProvider()

    async def analyze(self, ctx: AnalysisContext) -> AnalysisResult:
        user_payload = {
            "symbol": ctx.symbol,
            "timeframe": ctx.timeframe,
            "question": ctx.question or None,
            "recent_bars": [as_bar_dict(b) for b in ctx.bars[-60:]],
            "account": ctx.account,
            "open_positions": ctx.open_positions,
            "performance": ctx.performance,
            "strategies": ctx.strategies,
        }
        body = {
            "model": self.model,
            "temperature": 0.2,
            "response_format": {"type": "json_object"},
            "messages": [
                {"role": "system", "content": SYSTEM_PROMPT},
                {"role": "user", "content": json.dumps(user_payload, default=str)},
            ],
        }
        headers = {"Authorization": f"Bearer {self._settings.ai_api_key}"} if self._settings.ai_api_key else {}
        try:
            resp = await self._client.post(
                f"{self._settings.ai_api_base.rstrip('/')}/chat/completions", json=body, headers=headers
            )
            resp.raise_for_status()
            data = resp.json()
            content = data["choices"][0]["message"]["content"]
            parsed = json.loads(content)
            rule = await RuleBasedProvider().analyze(ctx)  # deterministic indicators & risk notes
            return AnalysisResult(
                symbol=ctx.symbol,
                timeframe=ctx.timeframe,
                provider=self.name,
                model=str(data.get("model", self.model)),
                generated_at=utcnow(),
                summary=str(parsed.get("summary", rule.summary)),
                trend=str(parsed.get("trend", rule.trend)),
                momentum=str(parsed.get("momentum", rule.momentum)),
                volatility=str(parsed.get("volatility", rule.volatility)),
                indicators=rule.indicators,
                key_levels=rule.key_levels,
                signal_explanations=[str(x) for x in parsed.get("signal_explanations", rule.signal_explanations)],
                strategy_recommendations=[
                    str(x) for x in parsed.get("strategy_recommendations", rule.strategy_recommendations)
                ],
                risk_analysis=[str(x) for x in parsed.get("risk_analysis", rule.risk_analysis)],
                performance_summary=rule.performance_summary,
                disclaimer=DISCLAIMER,
            )
        except Exception as exc:  # noqa: BLE001
            log.warning("AI provider failed (%s); falling back to rule-based analysis", exc)
            result = await self._fallback.analyze(ctx)
            return result.model_copy(update={"fallback": True})


def as_bar_dict(b: Bar) -> dict[str, Any]:
    return {"time": b.time, "o": b.open, "h": b.high, "l": b.low, "c": b.close}


def get_provider(settings: Settings, client: httpx.AsyncClient | None = None) -> AIProvider:
    if settings.ai_provider == "openai_compatible":
        return OpenAICompatibleProvider(settings, client=client)
    return RuleBasedProvider()


# ------------------------------------------------------------------ service
async def build_context(session: AsyncSession, user_id: str, req: AnalysisRequest) -> AnalysisContext:
    account = None
    if req.account_id:
        acct = await session.get(BrokerAccount, req.account_id)
        if acct is not None and acct.user_id == user_id:
            account_ids = [acct.id]
            positions = (await session.execute(select(Position).where(Position.account_id == acct.id))).scalars().all()
            open_positions = [
                {
                    "symbol": p.symbol,
                    "side": p.side,
                    "volume": p.volume,
                    "profit": p.profit + p.swap,
                    "ticket": p.ticket,
                }
                for p in positions
            ]
            day_start = utcnow().replace(hour=0, minute=0, second=0, microsecond=0)
            closed = (
                (
                    await session.execute(
                        select(Deal).where(Deal.account_id == acct.id, Deal.entry.in_(("out", "inout")))
                    )
                )
                .scalars()
                .all()
            )
            today_closed = [d for d in closed if d.occurred_at >= day_start]
            profits = [d.profit + d.commission + d.swap for d in closed]
            gp = sum(p for p in profits if p > 0)
            gl = sum(-p for p in profits if p < 0)
            account = {
                "id": acct.id,
                "name": acct.name,
                "currency": acct.currency,
                "balance": acct.balance,
                "equity": acct.equity,
                "account_type": acct.account_type,
                "trading_enabled": acct.trading_enabled,
                "daily_loss_percent": max(0.0, (acct.day_start_equity - acct.equity) / acct.day_start_equity * 100)
                if acct.day_start_equity > 0
                else 0.0,
                "drawdown_percent": max(0.0, (acct.peak_equity - acct.equity) / acct.peak_equity * 100)
                if acct.peak_equity > 0
                else 0.0,
                "today_closed_trades": len(today_closed),
            }
            performance = {
                "closed_trades": len(profits),
                "net_profit": round(sum(profits), 2),
                "gross_profit": round(gp, 2),
                "gross_loss": round(gl, 2),
                "win_rate": round(100.0 * sum(1 for p in profits if p > 0) / len(profits), 1) if profits else 0.0,
                "profit_factor": round(gp / gl, 2) if gl > 0 else 0.0,
            }
            strategies = [
                {"id": s.id, "name": s.name, "type": s.strategy_type, "mode": s.mode, "active": s.is_active}
                for s in (await session.execute(select(Strategy).where(Strategy.account_id == acct.id))).scalars().all()
            ]
        else:
            account_ids, open_positions, performance, strategies = [], [], {}, []
    else:
        account_ids = (
            (await session.execute(select(BrokerAccount.id).where(BrokerAccount.user_id == user_id))).scalars().all()
        )
        open_positions = (
            [
                {
                    "symbol": p.symbol,
                    "side": p.side,
                    "volume": p.volume,
                    "profit": p.profit + p.swap,
                    "ticket": p.ticket,
                }
                for p in (await session.execute(select(Position).where(Position.account_id.in_(account_ids))))
                .scalars()
                .all()
            ]
            if account_ids
            else []
        )
        performance, strategies = {}, []

    candles = await market_service.get_candles(session, list(account_ids), req.symbol, req.timeframe, 400)
    bars = [Bar(time=c.time, open=c.open, high=c.high, low=c.low, close=c.close, volume=c.tick_volume) for c in candles]
    if len(bars) < 30:
        raise ValueError(
            f"Not enough market data for {req.symbol} {req.timeframe} ({len(bars)} bars). "
            "Connect an EA to stream candles."
        )
    return AnalysisContext(
        symbol=req.symbol.upper(),
        timeframe=req.timeframe.upper(),
        question=req.question,
        bars=bars,
        account=account,
        open_positions=open_positions,
        performance=performance,
        strategies=strategies,
    )


async def analyze(
    session: AsyncSession, user_id: str, req: AnalysisRequest, settings: Settings
) -> tuple[AnalysisResult, AiAnalysis]:
    ctx = await build_context(session, user_id, req)
    provider = get_provider(settings)
    result = await provider.analyze(ctx)
    row = AiAnalysis(
        user_id=user_id,
        account_id=req.account_id if (ctx.account and req.account_id) else None,
        symbol=result.symbol,
        timeframe=result.timeframe,
        question=req.question,
        provider=result.provider,
        model=result.model,
        request_summary={
            "bars": len(ctx.bars),
            "account": ctx.account is not None,
            "open_positions": len(ctx.open_positions),
            "strategies": len(ctx.strategies),
        },
        result=result.model_dump(mode="json"),
    )
    session.add(row)
    await session.flush()
    return result, row


async def list_analyses(session: AsyncSession, user_id: str, limit: int = 20) -> list[AiAnalysis]:
    rows = (
        (
            await session.execute(
                select(AiAnalysis)
                .where(AiAnalysis.user_id == user_id)
                .order_by(AiAnalysis.created_at.desc())
                .limit(limit)
            )
        )
        .scalars()
        .all()
    )
    return list(rows)


async def count_symbols(session: AsyncSession, account_ids: list[str]) -> int:
    if not account_ids:
        return 0
    return int(
        await session.scalar(select(func.count()).select_from(SymbolInfo).where(SymbolInfo.account_id.in_(account_ids)))
        or 0
    )


__all__ = [
    "AIProvider",
    "AnalysisContext",
    "RuleBasedProvider",
    "OpenAICompatibleProvider",
    "get_provider",
    "analyze",
    "build_context",
    "list_analyses",
    "AiAnalysisOut",
    "DISCLAIMER",
]
