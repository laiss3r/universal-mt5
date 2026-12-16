"""AI assistant: rule provider, OpenAI-compatible provider with mocked HTTP, fallback, isolation guarantees."""

from __future__ import annotations

import json
import pathlib

import httpx
import pytest
from httpx import AsyncClient

from app.core.config import Settings
from app.services import ai_service
from app.services.strategies import Bar
from tests.conftest import ea_auth, ea_heartbeat, make_account

pytestmark = pytest.mark.asyncio


def _bars(n=120):
    return [
        Bar(time=i * 900, open=1.0 + i * 1e-4, high=1.0005 + i * 1e-4, low=0.9995 + i * 1e-4, close=1.0 + i * 1e-4)
        for i in range(n)
    ]


async def _context(**overrides):
    base = dict(
        symbol="EURUSD",
        timeframe="M15",
        question="",
        bars=_bars(),
        account=None,
        open_positions=[],
        performance={},
        strategies=[],
    )
    base.update(overrides)
    return ai_service.AnalysisContext(**base)


async def test_rule_based_analysis_structure():
    result = await ai_service.RuleBasedProvider().analyze(
        await _context(
            account={
                "equity": 10_000,
                "currency": "USD",
                "drawdown_percent": 4.0,
                "daily_loss_percent": 1.0,
                "trading_enabled": True,
            },
            performance={"closed_trades": 10, "win_rate": 60.0, "net_profit": 120.0, "profit_factor": 1.5},
        )
    )
    assert result.provider == "rule" and result.fallback is False
    assert result.trend == "up"  # steadily rising series
    assert result.indicators.rsi14 is not None and result.indicators.atr14 is not None
    assert any("SMA20" in e for e in result.signal_explanations)
    assert result.risk_analysis and "stop loss" in result.risk_analysis[-1]
    assert result.performance_summary and "10 closed trades" in result.performance_summary
    assert "never places" in result.disclaimer


async def test_rule_based_overbought_momentum():
    closes = [1.0] * 50 + [1.0 + i * 0.002 for i in range(1, 30)]
    bars = [Bar(time=i, open=c, high=c, low=c, close=c) for i, c in enumerate(closes)]
    result = await ai_service.RuleBasedProvider().analyze(await _context(bars=bars))
    assert result.momentum in {"overbought", "bullish"}
    assert any("RSI" in e for e in result.signal_explanations)


async def test_openai_compatible_provider_parses_response():
    captured = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["url"] = str(request.url)
        captured["auth"] = request.headers.get("authorization")
        body = json.loads(request.content)
        captured["model"] = body["model"]
        captured["messages"] = body["messages"]
        return httpx.Response(
            200,
            json={
                "model": "gpt-x",
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "summary": "Uptrend intact.",
                                    "trend": "up",
                                    "momentum": "bullish",
                                    "volatility": "normal",
                                    "signal_explanations": ["EMA stack bullish"],
                                    "strategy_recommendations": ["trend following"],
                                    "risk_analysis": ["Use stops"],
                                }
                            )
                        }
                    }
                ],
            },
        )

    settings = Settings(
        ai_provider="openai_compatible",
        ai_api_key="sk-test",
        ai_api_base="https://ai.example.com/v1",
        ai_model="gpt-x",
        jwt_secret="x" * 40,
    )
    provider = ai_service.OpenAICompatibleProvider(
        settings, client=httpx.AsyncClient(transport=httpx.MockTransport(handler))
    )
    result = await provider.analyze(await _context(question="Should I buy?"))
    assert captured["url"] == "https://ai.example.com/v1/chat/completions"
    assert captured["auth"] == "Bearer sk-test" and captured["model"] == "gpt-x"
    assert "NEVER place" in captured["messages"][0]["content"]
    assert json.loads(captured["messages"][1]["content"])["symbol"] == "EURUSD"
    assert result.provider == "openai_compatible" and result.model == "gpt-x" and result.summary == "Uptrend intact."
    assert result.indicators.close == pytest.approx(1.0 + 119 * 1e-4)  # deterministic indicators are merged in
    assert result.fallback is False


async def test_openai_provider_falls_back_on_error():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(500, text="boom")

    settings = Settings(
        ai_provider="openai_compatible",
        ai_api_key="sk-test",
        ai_api_base="https://ai.example.com/v1",
        ai_model="gpt-x",
        jwt_secret="x" * 40,
    )
    provider = ai_service.OpenAICompatibleProvider(
        settings, client=httpx.AsyncClient(transport=httpx.MockTransport(handler))
    )
    result = await provider.analyze(await _context())
    assert result.fallback is True and result.provider == "rule" and result.trend == "up"


async def test_get_provider_selection():
    assert isinstance(ai_service.get_provider(Settings(jwt_secret="x" * 40)), ai_service.RuleBasedProvider)
    assert isinstance(
        ai_service.get_provider(Settings(ai_provider="openai_compatible", jwt_secret="x" * 40)),
        ai_service.OpenAICompatibleProvider,
    )


def test_ai_module_never_imports_execution_paths():
    """Architecture guard: the AI package must not import any execution path."""
    source = pathlib.Path(ai_service.__file__).read_text()
    import_lines = [ln for ln in source.splitlines() if ln.strip().startswith(("import ", "from "))]
    joined = "\n".join(import_lines)
    for forbidden in ("command_service", "routes_trading", "strategies_service", "create_order", "close_position"):
        assert forbidden not in joined, forbidden
    # And it never constructs a TradingCommand itself
    assert "TradingCommand(" not in source


async def test_analyze_endpoint_requires_candles(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    r = await client.post(
        "/api/v1/ai/analyze",
        headers=registered["headers"],
        json={"symbol": "EURUSD", "timeframe": "M15", "account_id": account["id"]},
    )
    assert r.status_code == 422 and "Not enough market data" in r.json()["detail"]


async def test_analyze_endpoint_with_data(client: AsyncClient, registered: dict):
    account = await make_account(client, registered["headers"])
    ea = await ea_auth(client, account)
    await ea_heartbeat(client, ea, account)
    candles = [
        {
            "time": 1_700_000_000 + i * 900,
            "open": 1.0 + i * 1e-4,
            "high": 1.0005 + i * 1e-4,
            "low": 0.9995 + i * 1e-4,
            "close": 1.0 + i * 1e-4,
        }
        for i in range(120)
    ]
    await client.post(
        "/api/v1/ea/candles", headers=ea, json={"symbol": "EURUSD", "timeframe": "M15", "candles": candles}
    )
    r = await client.post(
        "/api/v1/ai/analyze",
        headers=registered["headers"],
        json={"symbol": "EURUSD", "timeframe": "M15", "account_id": account["id"], "question": "What is the trend?"},
    )
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["provider"] == "rule" and body["trend"] == "up"
    assert body["summary"].startswith("Q: What is the trend?")
    assert "never places" in body["disclaimer"]
    history = (await client.get("/api/v1/ai/analyses", headers=registered["headers"])).json()
    assert len(history) == 1 and history[0]["symbol"] == "EURUSD"
    cfg = (await client.get("/api/v1/ai/config", headers=registered["headers"])).json()
    assert cfg["external"] is False
    # Analysis must not create any trading command
    assert (await client.get("/api/v1/trading/commands", headers=registered["headers"])).json() == []
