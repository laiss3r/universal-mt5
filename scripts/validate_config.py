#!/usr/bin/env python3
"""Configuration validation for Universal MT5.

Runs in CI before builds:
  * version consistency (pyproject / Android versionName / CHANGELOG)
  * EA protocol cross-check (routes the EA calls must exist in the backend)
  * backend settings loadability

Usage:
  python scripts/validate_config.py [--version X.Y.Z] [--ea-protocol]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ERRORS: list[str] = []


def fail(msg: str) -> None:
    ERRORS.append(msg)


def check_version(expected: str | None) -> None:
    pyproject = (ROOT / "backend" / "pyproject.toml").read_text()
    m = re.search(r'version\s*=\s*"([^"]+)"', pyproject)
    backend_version = m.group(1) if m else None
    if not backend_version:
        fail("backend/pyproject.toml has no version")

    gradle = (ROOT / "app" / "build.gradle.kts").read_text()
    gm = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)
    app_version = gm.group(1) if gm else None
    if not app_version:
        fail("app/build.gradle.kts has no versionName")

    if backend_version and app_version and backend_version != app_version:
        fail(f"version mismatch: backend {backend_version} vs android {app_version}")

    if expected:
        if backend_version != expected:
            fail(f"tag version {expected} does not match project version {backend_version}")
        changelog = (ROOT / "CHANGELOG.md").read_text() if (ROOT / "CHANGELOG.md").exists() else ""
        if f"## [{expected}]" not in changelog:
            fail(f"CHANGELOG.md has no entry for {expected}")


def check_ea_protocol() -> None:
    """The endpoints the EA calls must exist in the FastAPI router."""
    ea_sources = ""
    for f in (ROOT / "ea").glob("*.mq*"):
        ea_sources += f.read_text()
    backend = ""
    for f in (ROOT / "backend" / "app").rglob("*.py"):
        backend += f.read_text()

    # routes the EA uses
    used = set(re.findall(r'"/api/v1/ea/[a-z/{}_-]+"', ea_sources))
    used |= set(re.findall(r'"/api/v1/ea/commands/" \+ id \+ "/result"', ea_sources))
    for path in sorted(p.strip('"') for p in used):
        # normalize dynamic segments
        static = re.sub(r"\{[^}]+\}", "*", path)
        # backend route decorators use prefixes; look for the tail segment
        tail = static.rsplit("/api/v1/", 1)[-1]
        base = tail.rstrip('"').split("*")[0].split("commands/")[0]
        if base and f'"/{base}' not in backend and f"'/{base}'" not in backend and f'prefix="/{base.split("/")[0]}"' not in backend:
            # soft check: the EA resource name must exist as a router prefix
            head = base.split("/")[0]
            if head and f'prefix="/{head}"' not in backend and f"/{head}" not in backend:
                fail(f"EA calls {path} but no matching backend route/prefix found")

    required = ["auth", "heartbeat", "commands", "positions", "deals", "candles", "symbols", "config", "disconnect"]
    for r in required:
        if f'prefix="/ea"' not in backend:
            fail("backend has no /ea router")
            break
        if f'"/{r}"' not in backend and f'"/{r}' not in backend and f"'/{r}'" not in backend and f'"/{r}' not in backend:
            # decorators look like @router.post("/heartbeat"
            if not re.search(r'@router\.(get|post|put|patch|delete)\("/' + r + '"', backend):
                fail(f"EA protocol requires /ea/{r} route")

    # every route in the EA should reference the v1 prefix
    if "/api/v1/" not in ea_sources:
        fail("EA does not reference /api/v1/ endpoints")


def check_backend_settings() -> None:
    env_example = ROOT / "backend" / ".env.example"
    if not env_example.exists():
        fail("backend/.env.example is missing")
        return
    text = env_example.read_text()
    for key in ("DATABASE_URL", "JWT_SECRET", "AI_PROVIDER"):
        if key not in text:
            fail(f"backend/.env.example is missing {key}")


def check_workflows() -> None:
    wf = ROOT / ".github" / "workflows"
    if not (wf / "ci.yml").exists():
        fail(".github/workflows/ci.yml is missing")
    if not (wf / "release.yml").exists():
        fail(".github/workflows/release.yml is missing")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", default=None)
    parser.add_argument("--ea-protocol", action="store_true")
    args = parser.parse_args()

    check_version(args.version)
    check_backend_settings()
    check_workflows()
    if args.ea_protocol:
        check_ea_protocol()

    if ERRORS:
        print("Configuration validation FAILED:")
        for e in ERRORS:
            print("  -", e)
        return 1
    print("Configuration validation passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
