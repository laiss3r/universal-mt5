"""Optional Python executor for Windows VPS deployments.

Instead of the MQL5 EA you may run this bridge with the MetaTrader5 Python package on a Windows
machine that has an MT5 terminal installed. It speaks the same backend protocol as the EA.

    pip install MetaTrader5 httpx
    python -m bridge.umt5_bridge --backend https://mt5.example.com --account-id ... --api-secret ...

The MetaTrader5 package is Windows-only; on other platforms the bridge runs in --dry-run mode
(which exercises the protocol without trading) and the unit tests use a fake MetaTrader5 module.
"""

from __future__ import annotations

import argparse
import logging
import os
import sys
import time
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Any

log = logging.getLogger("umt5.bridge")


@dataclass
class BridgeConfig:
    backend: str
    account_id: str
    api_secret: str
    magic: int = 26051987
    poll_seconds: float = 1.0
    sync_seconds: float = 10.0
    dry_run: bool = False
    manage_all: bool = False
    client_risk: bool = True
    max_positions: int = 5
    max_daily_loss_pct: float = 5.0
    max_drawdown_pct: float = 15.0


class BackendClient:
    """Thin wrapper over the EA REST protocol (shared contract with UniversalMT5EA.mq5)."""

    def __init__(self, cfg: BridgeConfig, http: Any):
        self.cfg = cfg
        self.http = http
        self.token: str | None = None

    def auth(self) -> bool:
        r = self.http.post(
            f"{self.cfg.backend}/api/v1/ea/auth",
            json={
                "account_id": self.cfg.account_id,
                "api_secret": self.cfg.api_secret,
                "client_version": "bridge-1.0.0",
                "terminal": "python-bridge",
            },
        )
        if r.status_code != 200:
            log.error("auth failed: %s %s", r.status_code, r.text)
            return False
        self.token = r.json()["token"]
        return True

    def _headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self.token}"} if self.token else {}

    def get(self, path: str) -> Any:
        return self.http.get(f"{self.cfg.backend}{path}", headers=self._headers())

    def post(self, path: str, payload: dict[str, Any]) -> Any:
        return self.http.post(
            f"{self.cfg.backend}{path}", json=payload, headers=self._headers()
        )

    def ensure_auth(self, response: Any) -> bool:
        if getattr(response, "status_code", None) == 401:
            self.token = None
            return self.auth()
        return True


class Mt5Bridge:
    """Protocol logic. `mt5` is the MetaTrader5 module (or a fake in tests)."""

    def __init__(self, cfg: BridgeConfig, client: BackendClient, mt5: Any):
        self.cfg = cfg
        self.client = client
        self.mt5 = mt5
        self.day_anchor: str | None = None
        self.day_start_balance: float = 0.0
        self.peak_equity: float = 0.0

    # ------------------------------------------------------------------ lifecycle
    def run(self, max_iterations: int | None = None) -> None:
        if not self.client.auth():
            raise SystemExit("authentication failed")
        iterations = 0
        last_sync = 0.0
        while max_iterations is None or iterations < max_iterations:
            self.heartbeat()
            self.pull_commands()
            now = time.time()
            if now - last_sync >= self.cfg.sync_seconds:
                last_sync = now
                self.sync_positions()
                self.sync_deals()
            iterations += 1
            time.sleep(self.cfg.poll_seconds)

    # ------------------------------------------------------------------ account state
    def _account(self) -> dict[str, Any]:
        info = self.mt5.account_info()
        return {
            "account_login": getattr(info, "login", 0),
            "server": getattr(info, "server", ""),
            "currency": getattr(info, "currency", "USD"),
            "balance": float(getattr(info, "balance", 0.0)),
            "equity": float(getattr(info, "equity", 0.0)),
            "margin": float(getattr(info, "margin", 0.0)),
            "free_margin": float(getattr(info, "margin_free", 0.0)),
            "leverage": int(getattr(info, "leverage", 0)),
            "open_positions": len(self.mt5.positions_get() or ()),
            "terminal": "python-bridge",
            "trading_allowed_by_terminal": True,
        }

    def heartbeat(self) -> dict[str, Any]:
        payload = self._account()
        r = self.client.post("/api/v1/ea/heartbeat", payload)
        if not self.client.ensure_auth(r):
            return {}
        if r.status_code != 200:
            log.warning("heartbeat failed: %s", r.status_code)
            return {}
        data = r.json()
        self._update_anchors(payload["balance"], payload["equity"])
        return data

    def _update_anchors(self, balance: float, equity: float) -> None:
        today = datetime.now(UTC).strftime("%Y-%m-%d")
        if self.day_anchor != today:
            self.day_anchor = today
            self.day_start_balance = balance
            self.peak_equity = equity
            return
        self.peak_equity = max(self.peak_equity, equity)

    # ------------------------------------------------------------------ commands
    def pull_commands(self) -> list[dict[str, Any]]:
        r = self.client.get("/api/v1/ea/commands?limit=50")
        if not self.client.ensure_auth(r) or r.status_code != 200:
            return []
        commands = r.json()
        for cmd in commands:
            self.execute(cmd)
        return commands

    def execute(self, cmd: dict[str, Any]) -> None:
        action = cmd.get("action")
        result: dict[str, Any]
        if action == "open" and not self._risk_allows_open():
            result = {
                "status": "rejected",
                "retcode": "RISK_LIMIT",
                "message": "client-side risk limit",
            }
        elif self.cfg.dry_run:
            result = {
                "status": "rejected",
                "retcode": "DRY_RUN",
                "message": "dry-run mode: no trading",
            }
        else:
            result = self._execute_live(cmd)
        self.report(cmd["id"], result)

    def _risk_allows_open(self) -> bool:
        if not self.cfg.client_risk:
            return True
        account = self._account()
        if account["open_positions"] >= self.cfg.max_positions:
            return False
        if self.day_start_balance > 0:
            daily_loss = (
                (self.day_start_balance - account["equity"])
                / self.day_start_balance
                * 100.0
            )
            if daily_loss >= self.cfg.max_daily_loss_pct and daily_loss > 0:
                return False
        if self.peak_equity > 0:
            dd = (self.peak_equity - account["equity"]) / self.peak_equity * 100.0
            if dd >= self.cfg.max_drawdown_pct and dd > 0:
                return False
        return True

    def _execute_live(self, cmd: dict[str, Any]) -> dict[str, Any]:
        import MetaTrader5 as mt5  # local import keeps --dry-run usable without the package

        action = cmd.get("action")
        if action == "open":
            side = cmd.get("side")
            order_type = mt5.ORDER_TYPE_BUY if side == "buy" else mt5.ORDER_TYPE_SELL
            tick = mt5.symbol_info_tick(cmd["symbol"])
            price = tick.ask if side == "buy" else tick.bid
            request = {
                "action": mt5.TRADE_ACTION_DEAL,
                "symbol": cmd["symbol"],
                "volume": cmd.get("volume") or 0.01,
                "type": order_type,
                "price": price,
                "sl": cmd.get("sl") or 0.0,
                "tp": cmd.get("tp") or 0.0,
                "deviation": 20,
                "magic": self.cfg.magic,
                "comment": cmd.get("comment") or "umt5-bridge",
                "type_time": mt5.ORDER_TIME_GTC,
                "type_filling": mt5.ORDER_FILLING_IOC,
            }
            result = mt5.order_send(request)
        elif action == "close":
            request = {
                "action": mt5.TRADE_ACTION_DEAL,
                "symbol": cmd.get("symbol", ""),
                "volume": cmd.get("volume")
                or self._position_volume(int(cmd.get("position_ticket", 0))),
                "type": mt5.ORDER_TYPE_SELL,
                "position": int(cmd.get("position_ticket", 0)),
                "deviation": 20,
                "magic": self.cfg.magic,
                "comment": "umt5-close",
            }
            result = mt5.order_send(request)
        elif action == "modify":
            request = {
                "action": mt5.TRADE_ACTION_SLTP,
                "position": int(cmd.get("position_ticket", 0)),
                "sl": cmd.get("sl") or 0.0,
                "tp": cmd.get("tp") or 0.0,
                "symbol": cmd.get("symbol", ""),
            }
            result = mt5.order_send(request)
        else:
            return {
                "status": "error",
                "retcode": "UNKNOWN_ACTION",
                "message": str(action),
            }

        if result is None:
            return {
                "status": "error",
                "retcode": "NULL_RESULT",
                "message": "order_send returned None",
            }
        retcode = int(getattr(result, "retcode", 0))
        ok = retcode in (mt5.TRADE_RETCODE_DONE, mt5.TRADE_RETCODE_PLACED)
        return {
            "status": "filled" if ok else "error",
            "ticket": int(getattr(result, "order", 0) or 0),
            "deal_ticket": int(getattr(result, "deal", 0) or 0),
            "price": float(getattr(result, "price", 0.0) or 0.0),
            "volume": float(getattr(result, "volume", 0.0) or 0.0),
            "sl": float(cmd.get("sl") or 0.0),
            "tp": float(cmd.get("tp") or 0.0),
            "retcode": str(retcode),
            "message": str(getattr(result, "comment", "")),
        }

    def _position_volume(self, ticket: int) -> float:
        for pos in self.mt5.positions_get() or ():
            if int(getattr(pos, "ticket", 0)) == ticket:
                return float(getattr(pos, "volume", 0.0))
        return 0.0

    def report(self, command_id: str, result: dict[str, Any]) -> None:
        r = self.client.post(f"/api/v1/ea/commands/{command_id}/result", result)
        self.client.ensure_auth(r)

    # ------------------------------------------------------------------ sync
    def sync_positions(self) -> None:
        positions = []
        for pos in self.mt5.positions_get() or ():
            if (
                not self.cfg.manage_all
                and int(getattr(pos, "magic", 0)) != self.cfg.magic
            ):
                continue
            positions.append(
                {
                    "ticket": int(getattr(pos, "ticket", 0)),
                    "symbol": getattr(pos, "symbol", ""),
                    "side": "buy" if int(getattr(pos, "type", 0)) == 0 else "sell",
                    "volume": float(getattr(pos, "volume", 0.0)),
                    "open_price": float(getattr(pos, "price_open", 0.0)),
                    "current_price": float(getattr(pos, "price_current", 0.0)),
                    "sl": float(getattr(pos, "sl", 0.0)),
                    "tp": float(getattr(pos, "tp", 0.0)),
                    "profit": float(getattr(pos, "profit", 0.0)),
                    "swap": float(getattr(pos, "swap", 0.0)),
                    "commission": 0.0,
                    "magic": int(getattr(pos, "magic", 0)),
                    "comment": str(getattr(pos, "comment", "")),
                    "opened_at": datetime.fromtimestamp(
                        int(getattr(pos, "time", 0)), tz=UTC
                    ).isoformat(),
                }
            )
        r = self.client.post(
            "/api/v1/ea/positions", {"positions": positions, "full": True}
        )
        self.client.ensure_auth(r)

    def sync_deals(self) -> None:
        from datetime import timedelta

        since = datetime.now(UTC) - timedelta(days=7)
        deals = self.mt5.history_deals_get(since, datetime.now(UTC)) or ()
        payload = []
        for deal in deals:
            if (
                not self.cfg.manage_all
                and int(getattr(deal, "magic", 0)) != self.cfg.magic
            ):
                continue
            entry = int(getattr(deal, "entry", 0))
            payload.append(
                {
                    "deal_ticket": int(getattr(deal, "ticket", 0)),
                    "order_ticket": int(getattr(deal, "order", 0)),
                    "symbol": getattr(deal, "symbol", ""),
                    "side": "buy" if int(getattr(deal, "type", 0)) == 0 else "sell",
                    "entry": "in" if entry == 0 else ("out" if entry == 1 else "inout"),
                    "volume": float(getattr(deal, "volume", 0.0)),
                    "price": float(getattr(deal, "price", 0.0)),
                    "profit": float(getattr(deal, "profit", 0.0)),
                    "commission": float(getattr(deal, "commission", 0.0)),
                    "swap": float(getattr(deal, "swap", 0.0)),
                    "balance": float(getattr(deal, "balance", 0.0)),
                    "magic": int(getattr(deal, "magic", 0)),
                    "comment": str(getattr(deal, "comment", "")),
                    "reason": str(int(getattr(deal, "reason", 0))),
                    "occurred_at": datetime.fromtimestamp(
                        int(getattr(deal, "time", 0)), tz=UTC
                    ).isoformat(),
                }
            )
        if payload:
            r = self.client.post("/api/v1/ea/deals", {"deals": payload})
            self.client.ensure_auth(r)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Universal MT5 Python bridge")
    parser.add_argument(
        "--backend", default=os.environ.get("UMT5_BACKEND", "https://127.0.0.1:8000")
    )
    parser.add_argument("--account-id", default=os.environ.get("UMT5_ACCOUNT_ID", ""))
    parser.add_argument("--api-secret", default=os.environ.get("UMT5_API_SECRET", ""))
    parser.add_argument("--magic", type=int, default=26051987)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--manage-all", action="store_true")
    parser.add_argument(
        "--iterations", type=int, default=None, help="stop after N loops (tests)"
    )
    args = parser.parse_args(argv)

    logging.basicConfig(
        level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s"
    )
    cfg = BridgeConfig(
        backend=args.backend.rstrip("/"),
        account_id=args.account_id,
        api_secret=args.api_secret,
        magic=args.magic,
        dry_run=args.dry_run or sys.platform != "win32",
        manage_all=args.manage_all,
    )
    if not cfg.account_id or not cfg.api_secret:
        print(
            "account-id and api-secret are required (env UMT5_ACCOUNT_ID / UMT5_API_SECRET)",
            file=sys.stderr,
        )
        return 2

    try:
        import httpx
    except ImportError:
        print("pip install httpx", file=sys.stderr)
        return 2

    mt5 = None
    if not cfg.dry_run:
        if args.connector == "pytrader":
            # Reach the MT5 terminal through the PyTrader EA (works from Linux as well).
            from bridge.pytrader_bridge import connect_pytrader

            try:
                mt5 = connect_pytrader(
                    args.pytrader_host,
                    args.pytrader_port,
                    {},
                    args.pytrader_auth or "None",
                )
                print(
                    f"connected to PyTrader EA at {args.pytrader_host}:{args.pytrader_port}"
                )
            except Exception as e:  # noqa: BLE001 - surface any connector failure to the operator
                print(f"PyTrader connection failed: {e}", file=sys.stderr)
                return 1
        else:
            try:
                import MetaTrader5 as mt5_mod

                if not mt5_mod.initialize():
                    print("MT5 terminal initialization failed", file=sys.stderr)
                    return 1
                mt5 = mt5_mod
            except ImportError:
                print(
                    "MetaTrader5 package is Windows-only; use --connector pytrader or --dry-run",
                    file=sys.stderr,
                )
                return 2

    client = BackendClient(cfg, httpx.Client(timeout=20.0))
    bridge = Mt5Bridge(cfg, client, mt5)
    bridge.run(max_iterations=args.iterations)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
