"""Security primitives: passwords, tokens, EA secrets, request hardening."""

from __future__ import annotations

import pytest

from app.core.config import Settings
from app.core.security import (
    TokenError,
    constant_time_equals,
    create_account_token,
    create_ea_token,
    decode_token,
    generate_ea_secret,
    generate_refresh_token,
    hash_ea_secret,
    hash_password,
    secret_hint,
    validate_password_strength,
    verify_password,
)

pytestmark = pytest.mark.asyncio
SETTINGS = Settings(jwt_secret="unit-test-secret-unit-test-secret-unit-test", access_token_ttl_minutes=1)


def test_password_hash_roundtrip_and_uniqueness():
    h1 = hash_password("Str0ngPass!")
    h2 = hash_password("Str0ngPass!")
    assert h1 != h2  # salted
    assert verify_password(h1, "Str0ngPass!")
    assert not verify_password(h1, "wrong")
    assert not verify_password("not-a-hash", "x")


@pytest.mark.parametrize(
    "p,ok", [("abcdefgh", False), ("12345678", False), ("abc12", False), ("abcdefg1", True), ("password1", False)]
)
def test_password_strength(p, ok):
    assert (validate_password_strength(p) is None) is ok


def test_account_and_ea_tokens_are_typed_and_expiring():
    tok = create_account_token("user-1", SETTINGS)
    payload = decode_token(tok, SETTINGS, "account")
    assert payload["sub"] == "user-1" and payload["type"] == "account"
    with pytest.raises(TokenError):
        decode_token(tok, SETTINGS, "ea")
    ea = create_ea_token("acct-1", SETTINGS)
    assert decode_token(ea, SETTINGS, "ea")["sub"] == "acct-1"
    with pytest.raises(TokenError):
        decode_token(ea, SETTINGS, "account")
    with pytest.raises(TokenError):
        decode_token(tok, Settings(jwt_secret="another-secret-another-secret-another"), "account")
    short = Settings(jwt_secret="x" * 40, access_token_ttl_minutes=-1)
    with pytest.raises(TokenError):
        decode_token(create_account_token("u", short), short, "account")  # already expired


def test_ea_secret_handling():
    s = generate_ea_secret()
    assert len(s) >= 40
    assert hash_ea_secret(s) != s and len(hash_ea_secret(s)) == 64
    assert constant_time_equals(s, s) and not constant_time_equals(s, s + "x")
    assert secret_hint(s) == "••••" + s[-4:]
    a, b = generate_ea_secret(), generate_ea_secret()
    assert a != b


def test_refresh_tokens_are_hashed():
    raw, h = generate_refresh_token()
    assert raw != h and len(h) == 64


def test_settings_production_validation():
    problems = Settings(
        environment="production", jwt_secret="short", database_url="sqlite:///:memory:"
    ).validate_for_production()
    assert any("JWT_SECRET" in p for p in problems)
    assert any("PostgreSQL" in p for p in problems)
    assert any("REDIS_URL" in p for p in problems)
    ok = Settings(
        environment="production",
        jwt_secret="x" * 64,
        database_url="postgresql+asyncpg://a:b@h/db",
        redis_url="redis://h",
    ).validate_for_production()
    assert ok == []


def test_settings_origins_parsing():
    s = Settings(cors_origins="http://a, http://b", jwt_secret="x" * 40)
    assert s.cors_origins == ["http://a", "http://b"]
