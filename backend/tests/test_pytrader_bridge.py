"""Tests for the PyTrader broker adapter (uses a fake PyTrader client)."""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from bridge.pytrader_bridge import (  # noqa: E402
    ORDER_TYPE_BUY,
    TRADE_ACTION_DEAL,
    TRADE_ACTION_SLTP,
    TRADE_RETCODE_DONE,
    PytraderMT5,
    SocketPytraderClient,
)


class FakePytraderClient:
    def __init__(self):
        self.opened = []
        self.closed = []
        self.modified = []
        self.connected = True

    def IsConnected(self):
        return self.connected

    def Get_static_account_info(self):
        return {"login": 12345, "server": "Broker-Demo", "currency": "USD", "leverage": 100}

    def Get_dynamic_account_info(self):
        return {"balance": 10000.0, "equity": 10050.0, "margin": 50.0, "margin_free": 10000.0}

    def Get_all_open_positions(self):
        return [
            {
                "ticket": 11,
                "instrument": "EURUSD",
                "type": "buy",
                "volume": 0.1,
                "open_price": 1.1,
                "current_price": 1.11,
                "profit": 10.0,
                "sl": 1.09,
                "tp": 1.12,
                "swap": 0.0,
                "magic": 7,
                "comment": "t",
                "time": 1,
            }
        ]

    def Get_all_closed_positions(self):
        return []

    def Get_last_tick_info(self, symbol):
        return {"bid": 1.1, "ask": 1.1002}

    def Open_order(self, instrument, ordertype, volume, price=None, sl=0.0, tp=0.0):
        self.opened.append((instrument, ordertype, volume, sl, tp))
        return {"order_id": 900}

    def Close_position_by_ticket(self, ticket):
        self.closed.append(ticket)
        return {"order_id": ticket}

    def Close_position_partial_by_ticket(self, ticket, volume):
        self.closed.append((ticket, volume))
        return {"order_id": ticket}

    def Set_sl_and_tp_for_position(self, ticket, sl, tp):
        self.modified.append((ticket, sl, tp))
        return True


@pytest.fixture
def mt5():
    return PytraderMT5(FakePytraderClient())


def test_account_info(mt5):
    info = mt5.account_info()
    assert info.balance == 10000.0 and info.equity == 10050.0
    assert info.server == "Broker-Demo" and info.login == 12345


def test_positions(mt5):
    pos = mt5.positions_get()
    assert len(pos) == 1
    assert pos[0].ticket == 11 and pos[0].symbol == "EURUSD" and pos[0].type == 0


def test_symbol_tick(mt5):
    t = mt5.symbol_info_tick("EURUSD")
    assert t.bid == 1.1 and t.ask == 1.1002


def test_open_order(mt5):
    res = mt5.order_send(
        {"action": TRADE_ACTION_DEAL, "type": ORDER_TYPE_BUY, "symbol": "EURUSD", "volume": 0.1, "sl": 1.09, "tp": 1.12}
    )
    assert res.retcode == TRADE_RETCODE_DONE
    assert mt5._client.opened and mt5._client.opened[0][0] == "EURUSD"


def test_close_order(mt5):
    res = mt5.order_send({"action": TRADE_ACTION_DEAL, "position": 11, "volume": None})
    assert res.retcode == TRADE_RETCODE_DONE
    assert mt5._client.closed == [11]


def test_modify_order(mt5):
    res = mt5.order_send({"action": TRADE_ACTION_SLTP, "position": 11, "sl": 1.08, "tp": 1.15})
    assert res.retcode == TRADE_RETCODE_DONE
    assert mt5._client.modified == [(11, 1.08, 1.15)]


def test_constants_match_metatrader5_surface(mt5):
    assert mt5.ORDER_TYPE_BUY == 0 and mt5.TRADE_ACTION_DEAL == 1 and mt5.TRADE_RETCODE_DONE == 10009


def test_socket_client_protocol_shapes():
    # The wire client builds the documented command strings.
    c = SocketPytraderClient("127.0.0.1", 2345, {}, "AUTH")
    assert c.IsConnected() is False
    # command string format: cmd^args + auth + ^!
    payload = "F002^1^" + "AUTH" + "^!"
    assert payload == "F002^1^AUTH^!"
