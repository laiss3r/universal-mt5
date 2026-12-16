from __future__ import annotations

import pytest
from httpx import AsyncClient

pytestmark = pytest.mark.asyncio


async def test_register_login_me_flow(client: AsyncClient, registered: dict):
    me = await client.get("/api/v1/auth/me", headers=registered["headers"])
    assert me.status_code == 200
    assert me.json()["email"] == registered["email"]
    assert "password" not in me.text and "password_hash" not in me.text


async def test_duplicate_email_rejected(client: AsyncClient, registered: dict):
    r = await client.post(
        "/api/v1/auth/register",
        json={"email": registered["email"].upper(), "password": "An0therPass!", "display_name": "Dup"},
    )
    assert r.status_code == 409


@pytest.mark.parametrize("password", ["short1", "nonumbersonly", "123456789", "password1"])
async def test_weak_passwords_rejected(client: AsyncClient, password: str):
    r = await client.post(
        "/api/v1/auth/register",
        json={"email": "weak@example.com", "password": password, "display_name": "Weak"},
    )
    assert r.status_code == 422, r.text


async def test_login_wrong_password(client: AsyncClient, registered: dict):
    r = await client.post("/api/v1/auth/login", json={"email": registered["email"], "password": "wrong-password-1"})
    assert r.status_code == 401
    assert r.json()["code"] == "unauthorized"


async def test_refresh_rotates_tokens(client: AsyncClient, registered: dict):
    r = await client.post("/api/v1/auth/refresh", json={"refresh_token": registered["tokens"]["refresh_token"]})
    assert r.status_code == 200, r.text
    new = r.json()
    assert new["access_token"] != registered["tokens"]["access_token"]
    assert new["refresh_token"] != registered["tokens"]["refresh_token"]
    # old refresh token is dead
    again = await client.post("/api/v1/auth/refresh", json={"refresh_token": registered["tokens"]["refresh_token"]})
    assert again.status_code == 401
    # new access token works
    me = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {new['access_token']}"})
    assert me.status_code == 200


async def test_logout_revokes_refresh_token(client: AsyncClient, registered: dict):
    r = await client.post(
        "/api/v1/auth/logout",
        json={"refresh_token": registered["tokens"]["refresh_token"]},
        headers=registered["headers"],
    )
    assert r.status_code == 200
    refresh = await client.post("/api/v1/auth/refresh", json={"refresh_token": registered["tokens"]["refresh_token"]})
    assert refresh.status_code == 401


async def test_logout_all_sessions(client: AsyncClient, registered: dict):
    second = await client.post(
        "/api/v1/auth/login", json={"email": registered["email"], "password": registered["password"]}
    )
    assert second.status_code == 200
    r = await client.post("/api/v1/auth/logout", headers=registered["headers"])
    assert r.status_code and r.json()["details"]["revoked_tokens"] == 2
    for tok in (registered["tokens"]["refresh_token"], second.json()["refresh_token"]):
        assert (await client.post("/api/v1/auth/refresh", json={"refresh_token": tok})).status_code == 401


async def test_missing_token(client: AsyncClient):
    r = await client.get("/api/v1/auth/me")
    assert r.status_code == 401


async def test_ea_token_cannot_call_user_endpoints(client: AsyncClient, registered: dict, settings):
    from tests.conftest import ea_token_for, make_account

    account = await make_account(client, registered["headers"])
    token = ea_token_for(account["id"], settings)
    r = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {token}"})
    assert r.status_code == 401


async def test_user_token_cannot_call_ea_endpoints(client: AsyncClient, registered: dict):
    r = await client.get("/api/v1/ea/commands", headers=registered["headers"])
    assert r.status_code == 401


async def test_auth_rate_limit(app, client: AsyncClient, settings):
    """Auth endpoints are limited per IP (default 10/min); general endpoints have a higher ceiling."""
    from app.core.rate_limit import InMemoryRateLimiter

    app.state.rate_limiter = InMemoryRateLimiter()
    settings.auth_rate_limit_per_minute = 3
    codes = []
    for _ in range(5):
        r = await client.post("/api/v1/auth/login", json={"email": "nobody@example.com", "password": "whatever-1"})
        codes.append(r.status_code)
    assert codes[:3] == [401, 401, 401]
    assert codes[3] == 429
    body = (
        await client.post("/api/v1/auth/login", json={"email": "nobody@example.com", "password": "whatever-1"})
    ).json()
    assert body["code"] == "rate_limited"
    # General limit is unaffected: a non-auth endpoint still answers.
    settings.rate_limit_per_minute = 1000
    me = await client.get("/api/v1/auth/me")
    assert me.status_code == 401  # no token, but not rate limited
