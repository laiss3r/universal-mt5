"""Protocol tests for the optional Python bridge (uses a fake MetaTrader5 module)."""

from __future__ import annotations

import sys
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from bridge.umt5_bridge import BackendClient, BridgeConfig, Mt5Bridge  # noqa: E402


class FakeResponse:
    def __init__(self, status_code=200, payload=None):
        self.status_code = status_code
        self._payload = payload or {}
        self.text = str(payload)

    def json(self):
        return self._payload


class FakeHttp:
    """Records calls; scripted responses per (method, path fragment)."""

    def __init__(self):
        self.calls = []
        self.responses = {}

    def post(self, url, json=None, headers=None):
        self.calls.append(("POST", url, json))
        for frag, resp in self.responses.items():
            if frag in url:
                return resp
        return FakeResponse()

    def get(self, url, headers=None):
        self.calls.append(("GET", url, None))
        for frag, resp in self.responses.items():
            if frag in url:
                return resp
        return FakeResponse()


class FakeMt5:
    """Behaves like the MetaTrader5 module for the surfaces the bridge uses."""

    def __init__(self):
        self.positions = [
            SimpleNamespace(
                ticket=11,
                symbol="EURUSD",
                type=0,
                volume=0.10,
                price_open=1.085,
                price_current=1.086,
                sl=1.08,
                tp=1.09,
                profit=10.0,
                swap=0.0,
                magic=26051987,
                comment="t",
                time=1700000000,
            ),
        ]
        self.deals = [
            SimpleNamespace(
                ticket=21,
                order=20,
                symbol="EURUSD",
                type=0,
                entry=0,
                volume=0.10,
                price=1.085,
                profit=0.0,
                commission=-0.5,
                swap=0.0,
                balance=10000.0,
                magic=26051987,
                comment="d",
                reason=0,
                time=1700000000,
            ),
        ]
        self.sent = []

    def account_info(self):
        return SimpleNamespace(
            login=51234567,
            server="Deriv-Demo",
            currency="USD",
            balance=10000.0,
            equity=10010.0,
            margin=10.0,
            margin_free=10000.0,
            leverage=500,
        )

    def positions_get(self):
        return tuple(self.positions)

    def history_deals_get(self, date_from, date_to):
        return tuple(self.deals)

    def order_send(self, request):
        self.sent.append(request)
        return SimpleNamespace(
            retcode=10009, order=900, deal=901, price=1.0851, volume=request.get("volume", 0.0), comment="ok"
        )


def make_bridge(http=None, mt5=None, **cfg_overrides):
    cfg = BridgeConfig(backend="https://backend.test", account_id="acc-1", api_secret="s" * 40, **cfg_overrides)
    http = http or FakeHttp()
    http.responses["/ea/auth"] = FakeResponse(200, {"token": "tok-123", "expires_in": 3600})
    client = BackendClient(cfg, http)
    return Mt5Bridge(cfg, client, mt5 or FakeMt5()), http, cfg


def test_auth_exchanges_secret_for_token():
    bridge, http, cfg = make_bridge()
    assert bridge.client.auth() is True
    method, url, body = http.calls[0]
    assert method == "POST" and url.endswith("/api/v1/ea/auth")
    assert body["account_id"] == "acc-1" and body["api_secret"] == "s" * 40
    assert bridge.client.token == "tok-123"


def test_auth_failure_is_reported():
    bridge, http, cfg = make_bridge()
    http.responses["/ea/auth"] = FakeResponse(401, {"detail": "bad secret"})
    assert bridge.client.auth() is False


def test_heartbeat_sends_account_state():
    bridge, http, cfg = make_bridge()
    bridge.client.auth()
    http.responses["/heartbeat"] = FakeResponse(
        200,
        {
            "server_time": "2026-01-01T00:00:00Z",
            "pending_commands": 0,
            "trading_enabled": True,
            "risk_limits": {},
            "config": {},
        },
    )
    data = bridge.heartbeat()
    assert data["trading_enabled"] is True
    hb = [c for c in http.calls if c[1].endswith("/heartbeat")][0][2]
    assert hb["account_login"] == 51234567 and hb["balance"] == 10000.0
    assert hb["open_positions"] == 1


def test_command_rejected_by_client_risk_when_positions_maxed():
    bridge, http, cfg = make_bridge(max_positions=1)
    bridge.client.auth()
    http.responses["/ea/commands"] = FakeResponse(
        200, [{"id": "cmd-1", "action": "open", "side": "buy", "symbol": "EURUSD", "volume": 0.1}]
    )
    bridge.pull_commands()
    result_post = [c for c in http.calls if c[1].endswith("/commands/cmd-1/result")][0][2]
    assert result_post["status"] == "rejected" and result_post["retcode"] == "RISK_LIMIT"
    assert bridge.mt5.sent == []  # nothing sent to the broker


def test_dry_run_never_trades():
    bridge, http, cfg = make_bridge(dry_run=True)
    bridge.client.auth()
    http.responses["/ea/commands"] = FakeResponse(
        200, [{"id": "cmd-2", "action": "open", "side": "buy", "symbol": "EURUSD", "volume": 0.1}]
    )
    bridge.pull_commands()
    result_post = [c for c in http.calls if c[1].endswith("/commands/cmd-2/result")][0][2]
    assert result_post["retcode"] == "DRY_RUN"
    assert bridge.mt5.sent == []


def test_open_command_executes_and_reports_fill():
    bridge, http, cfg = make_bridge()
    bridge.client.auth()
    http.responses["/ea/commands"] = FakeResponse(
        200,
        [{"id": "cmd-3", "action": "open", "side": "buy", "symbol": "EURUSD", "volume": 0.1, "sl": 1.08, "tp": 1.09}],
    )

    # order_send path imports MetaTrader5; patch the module lookup
    class FakeModule:
        ORDER_TYPE_BUY = 0
        ORDER_TYPE_SELL = 1
        ORDER_TIME_GTC = 0
        ORDER_FILLING_IOC = 0
        TRADE_ACTION_DEAL = 1
        TRADE_ACTION_SLTP = 6
        TRADE_RETCODE_DONE = 10009
        TRADE_RETCODE_PLACED = 10008

        @staticmethod
        def symbol_info_tick(symbol):
            return SimpleNamespace(ask=1.0851, bid=1.0850)

        @staticmethod
        def order_send(request):
            return SimpleNamespace(retcode=10009, order=900, deal=901, price=1.0851, volume=0.1, comment="filled")

    sys.modules["MetaTrader5"] = FakeModule
    try:
        bridge.cfg.dry_run = False
        bridge.pull_commands()
    finally:
        del sys.modules["MetaTrader5"]
    result_post = [c for c in http.calls if c[1].endswith("/commands/cmd-3/result")][0][2]
    assert result_post["status"] == "filled" and result_post["ticket"] == 900


def test_positions_and_deals_sync_payloads():
    bridge, http, cfg = make_bridge()
    bridge.client.auth()
    bridge.sync_positions()
    pos_payload = [c for c in http.calls if c[1].endswith("/ea/positions")][0][2]
    assert pos_payload["positions"][0]["ticket"] == 11 and pos_payload["full"] is True
    bridge.sync_deals()
    deal_payload = [c for c in http.calls if c[1].endswith("/ea/deals")][0][2]
    d = deal_payload["deals"][0]
    assert d["deal_ticket"] == 21 and d["entry"] == "in" and d["profit"] == 0.0


def test_daily_loss_anchor_blocks_after_loss():
    bridge, http, cfg = make_bridge(max_daily_loss_pct=1.0, client_risk=True)
    bridge.client.auth()
    bridge._update_anchors(10000.0, 10000.0)
    bridge.mt5.account_info = lambda: SimpleNamespace(
        login=1, server="s", currency="USD", balance=9800.0, equity=9800.0, margin=0.0, margin_free=9800.0, leverage=500
    )
    assert bridge._risk_allows_open() is False
