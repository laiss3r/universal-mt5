"""PyTrader broker connector for Universal MT5.

Connects to a MetaTrader terminal running the **PyTrader EA**
(https://github.com/TheSnowGuru/PyTrader-python-mt4-mt5-trading-api-connector-drag-n-drop), a
popular open MT5 bridge (EA = TCP server on the terminal, Python = client). This lets a Linux
backend drive a Windows MT5 terminal without a cloud service.

We do NOT redistribute PyTrader's code (its repo has no open-source license). Instead this adapter
exposes the same MetaTrader5-style surface our `umt5_bridge` uses, and accepts any client that
implements PyTrader's `Pytrader_API` protocol — either the official client you install from the
PyTrader repo, or the thin [SocketPytraderClient] below which speaks the same wire protocol.

Usage (with the official PyTrader client installed):
    from Pytrader_API_V4_01 import Pytrader_API
    client = Pytrader_API()
    ok = client.Connect(server="127.0.0.1", port=2345, instrument_lookup=lookup, authorization_code="...")
    mt5 = PytraderMT5(client)          # drop-in for the MetaTrader5 module in umt5_bridge

Usage (no install, using the bundled wire client):
    mt5 = connect_pytrader("127.0.0.1", 2345, lookup, "authcode")
"""

from __future__ import annotations

import socket
from dataclasses import dataclass
from types import SimpleNamespace
from typing import Any

# ---- the MetaTrader5 constants our bridge references -------------------------------------------
ORDER_TYPE_BUY = 0
ORDER_TYPE_SELL = 1
TRADE_ACTION_DEAL = 1
TRADE_ACTION_SLTP = 6
ORDER_TIME_GTC = 0
ORDER_FILLING_IOC = 0
TRADE_RETCODE_DONE = 10009
TRADE_RETCODE_PLACED = 10008


def _rows(obj) -> list[dict]:
    """Accept a pandas DataFrame (official PyTrader) or a list of dicts (wire client/fakes)."""
    if obj is None:
        return []
    if hasattr(obj, "iterrows"):
        return [dict(row) for _, row in obj.iterrows()]
    return [dict(r) for r in obj]


@dataclass
class _Tick:
    bid: float
    ask: float


class PytraderMT5:
    """Adapts a PyTrader client to the MetaTrader5-module surface used by `umt5_bridge`."""

    # constants (so `mt5.ORDER_TYPE_BUY` etc. work)
    ORDER_TYPE_BUY = ORDER_TYPE_BUY
    ORDER_TYPE_SELL = ORDER_TYPE_SELL
    TRADE_ACTION_DEAL = TRADE_ACTION_DEAL
    TRADE_ACTION_SLTP = TRADE_ACTION_SLTP
    ORDER_TIME_GTC = ORDER_TIME_GTC
    ORDER_FILLING_IOC = ORDER_FILLING_IOC
    TRADE_RETCODE_DONE = TRADE_RETCODE_DONE
    TRADE_RETCODE_PLACED = TRADE_RETCODE_PLACED

    def __init__(self, client: Any, instrument_lookup: dict | None = None):
        self._client = client
        self._lookup = instrument_lookup or {}

    def initialize(self) -> bool:
        return bool(getattr(self._client, "IsConnected", lambda: True)())

    def account_info(self):
        info = self._client.Get_dynamic_account_info() or {}
        static = self._client.Get_static_account_info() or {}
        return SimpleNamespace(
            login=int(static.get("login", 0)),
            server=str(static.get("server", "")),
            currency=str(static.get("currency", "USD")),
            balance=float(info.get("balance", 0.0)),
            equity=float(info.get("equity", 0.0)),
            margin=float(info.get("margin", 0.0)),
            margin_free=float(info.get("margin_free", info.get("freeMargin", 0.0))),
            leverage=int(static.get("leverage", 0)),
        )

    def positions_get(self):
        out = []
        for row in _rows(self._client.Get_all_open_positions()):
            out.append(
                SimpleNamespace(
                    ticket=int(row.get("ticket", row.get("id", 0))),
                    symbol=str(row.get("instrument", row.get("symbol", ""))),
                    type=0
                    if str(row.get("type", row.get("position_type", "")))
                    .lower()
                    .find("buy")
                    >= 0
                    else 1,
                    volume=float(row.get("volume", 0.0)),
                    price_open=float(row.get("open_price", row.get("openPrice", 0.0))),
                    price_current=float(
                        row.get("current_price", row.get("currentPrice", 0.0))
                    ),
                    sl=float(row.get("sl", row.get("stopLoss", 0.0)) or 0.0),
                    tp=float(row.get("tp", row.get("takeProfit", 0.0)) or 0.0),
                    profit=float(row.get("profit", 0.0)),
                    swap=float(row.get("swap", 0.0)),
                    magic=int(row.get("magic", 0) or 0),
                    comment=str(row.get("comment", "")),
                    time=int(row.get("time", 0) or 0),
                )
            )
        return out

    def history_deals_get(self, date_from, date_to):
        src = (
            self._client.Get_all_closed_positions()
            if hasattr(self._client, "Get_all_closed_positions")
            else []
        )
        out = []
        for row in _rows(src):
            out.append(
                SimpleNamespace(
                    ticket=int(row.get("ticket", 0)),
                    order=int(row.get("order", 0)),
                    symbol=str(row.get("instrument", row.get("symbol", ""))),
                    type=0 if str(row.get("type", "")).lower().find("buy") >= 0 else 1,
                    entry=1,
                    volume=float(row.get("volume", 0.0)),
                    price=float(row.get("price", 0.0)),
                    profit=float(row.get("profit", 0.0)),
                    commission=float(row.get("commission", 0.0) or 0.0),
                    swap=float(row.get("swap", 0.0) or 0.0),
                    balance=0.0,
                    magic=int(row.get("magic", 0) or 0),
                    comment=str(row.get("comment", "")),
                    reason=0,
                    time=int(row.get("time", 0) or 0),
                )
            )
        return out

    def symbol_info_tick(self, symbol: str):
        info = self._client.Get_last_tick_info(symbol) or {}
        return _Tick(bid=float(info.get("bid", 0.0)), ask=float(info.get("ask", 0.0)))

    def order_send(self, request: dict):
        action = request.get("action")
        symbol = request.get("symbol", "")
        if action == TRADE_ACTION_DEAL and "position" not in request:
            side = "buy" if request.get("type") == ORDER_TYPE_BUY else "sell"
            ok, detail = self._open(
                symbol,
                side,
                request.get("volume", 0.01),
                request.get("sl"),
                request.get("tp"),
            )
        elif action == TRADE_ACTION_DEAL and "position" in request:
            ok, detail = self._close(int(request["position"]), request.get("volume"))
        elif action == TRADE_ACTION_SLTP:
            ok, detail = self._modify(
                int(request.get("position", 0)), request.get("sl"), request.get("tp")
            )
        else:
            ok, detail = False, {"comment": "unsupported action"}
        return SimpleNamespace(
            retcode=TRADE_RETCODE_DONE if ok else 10019,
            order=int(detail.get("order", 0) or 0),
            deal=int(detail.get("deal", 0) or 0),
            price=float(detail.get("price", 0.0) or 0.0),
            volume=float(detail.get("volume", request.get("volume", 0.0)) or 0.0),
            comment=str(detail.get("comment", "")),
        )

    def _open(
        self, symbol: str, side: str, volume: float, sl: float | None, tp: float | None
    ):
        price = self.symbol_info_tick(symbol)
        result = self._client.Open_order(
            instrument=symbol,
            ordertype=side,
            volume=volume,
            price=(price.ask if side == "buy" else price.bid),
            sl=sl or 0.0,
            tp=tp or 0.0,
        )
        return True, {
            "order": result.get("order_id", 0) if isinstance(result, dict) else 0,
            "price": price.ask,
        }

    def _close(self, ticket: int, volume: float | None):
        self._client.Close_position_by_ticket(
            ticket
        ) if volume is None else self._client.Close_position_partial_by_ticket(
            ticket, volume
        )
        return True, {"order": ticket}

    def _modify(self, ticket: int, sl: float | None, tp: float | None):
        self._client.Set_sl_and_tp_for_position(ticket, sl or 0.0, tp or 0.0)
        return True, {"order": ticket}


def connect_pytrader(
    server: str,
    port: int = 2345,
    instrument_lookup: dict | None = None,
    authorization_code: str = "None",
) -> PytraderMT5:
    """Connect using the official PyTrader client if installed, else the bundled wire client."""
    try:  # official PyTrader client (install from the PyTrader repo)
        from Pytrader_API_V4_01 import Pytrader_API  # type: ignore

        client = Pytrader_API()
        ok = client.Connect(
            server=server,
            port=port,
            instrument_lookup=instrument_lookup or {},
            authorization_code=authorization_code,
        )
        if not ok:
            raise RuntimeError(
                f"PyTrader connect failed: {getattr(client, 'socket_error_message', 'unknown')}"
            )
        return PytraderMT5(client, instrument_lookup)
    except ImportError:
        client = SocketPytraderClient(
            server, port, instrument_lookup or {}, authorization_code
        )
        if not client.connect():
            raise RuntimeError(
                "PyTrader EA connection failed (is the EA running on the MT5 terminal?)"
            )
        return PytraderMT5(client, instrument_lookup)


class SocketPytraderClient:
    """A minimal client speaking the PyTrader EA wire protocol (cmd^arg^... + authcode + ^!).

    Commands are '^'-separated; responses are '^'-separated ending with '!'. Command codes follow
    the PyTrader EA (F002 account, F061 positions, F070 open order). Used only when the official
    PyTrader client is not installed.
    """

    def __init__(
        self, server: str, port: int, instrument_lookup: dict, authorization_code: str
    ):
        self.server, self.port = server, port
        self._lookup = instrument_lookup
        self._auth = authorization_code
        self._sock: socket.socket | None = None

    def connect(self) -> bool:
        try:
            self._sock = socket.create_connection((self.server, self.port), timeout=10)
            return True
        except OSError:
            return False

    def _send(self, command: str) -> list[str]:
        if self._sock is None:
            raise RuntimeError("not connected")
        payload = command + self._auth + "^!"
        self._sock.sendall(payload.encode("utf-8"))
        buf = ""
        while True:
            chunk = self._sock.recv(65536).decode("utf-8", "ignore")
            buf += chunk
            if buf.endswith("!"):
                break
        return buf.rstrip("!").split("^")

    def IsConnected(self) -> bool:
        return self._sock is not None

    def Get_dynamic_account_info(self) -> dict:
        x = self._send("F002^1^")
        try:
            return {
                "balance": float(x[0]),
                "equity": float(x[1]),
                "margin": float(x[2]),
                "margin_free": float(x[3]),
            }
        except (ValueError, IndexError):
            return {}

    def Get_static_account_info(self) -> dict:
        return {}

    def Get_last_tick_info(self, symbol: str) -> dict:
        x = self._send(f"F034^1^{symbol}")
        try:
            return {"bid": float(x[0]), "ask": float(x[1])}
        except (ValueError, IndexError):
            return {"bid": 0.0, "ask": 0.0}

    def Get_all_open_positions(self) -> list[dict]:
        x = self._send("F061^1^")
        out = []
        for row in [r for r in "^".join(x).split(";") if r]:
            f = row.split("|")
            if len(f) >= 8:
                out.append(
                    {
                        "ticket": f[0],
                        "instrument": f[1],
                        "type": f[2],
                        "volume": f[3],
                        "open_price": f[4],
                        "current_price": f[5],
                        "profit": f[6],
                        "sl": f[7] if len(f) > 7 else 0,
                    }
                )
        return out

    def Get_all_closed_positions(self) -> list[dict]:
        return []

    def Open_order(self, instrument, ordertype, volume, price=None, sl=0.0, tp=0.0):
        x = self._send(f"F070^11^{instrument}^{ordertype}^{volume}^{sl}^{tp}")
        return {"order_id": x[0] if x else 0}

    def Close_position_by_ticket(self, ticket):
        self._send(f"F071^1^{ticket}")
        return {"order_id": ticket}

    def Close_position_partial_by_ticket(self, ticket, volume):
        self._send(f"F072^1^{ticket}^{volume}")
        return {"order_id": ticket}

    def Set_sl_and_tp_for_position(self, ticket, sl, tp):
        self._send(f"F073^1^{ticket}^{sl}^{tp}")
        return True
