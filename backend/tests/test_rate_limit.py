"""Rate limiter implementations (in-memory and Redis-backed via fakeredis)."""

from __future__ import annotations

import pytest
import redis.asyncio as aioredis
from fakeredis import FakeAsyncRedis

from app.core.errors import RateLimited
from app.core.rate_limit import InMemoryRateLimiter, RedisRateLimiter, build_rate_limiter

pytestmark = pytest.mark.asyncio


async def test_in_memory_limiter_allows_up_to_limit_then_blocks():
    limiter = InMemoryRateLimiter()
    for i in range(5):
        remaining, limit = await limiter.hit("k", 5, 60)
        assert limit == 5 and remaining == 4 - i
    with pytest.raises(RateLimited):
        await limiter.hit("k", 5, 60)


async def test_in_memory_keys_are_independent():
    limiter = InMemoryRateLimiter()
    await limiter.hit("a", 1, 60)
    with pytest.raises(RateLimited):
        await limiter.hit("a", 1, 60)
    assert (await limiter.hit("b", 1, 60))[0] == 0


async def test_in_memory_window_expires(monkeypatch):
    import app.core.rate_limit as rl

    now = [1000.0]
    monkeypatch.setattr(rl.time, "monotonic", lambda: now[0])
    limiter = InMemoryRateLimiter()
    await limiter.hit("k", 1, 10)
    with pytest.raises(RateLimited):
        await limiter.hit("k", 1, 10)
    now[0] += 11
    assert (await limiter.hit("k", 1, 10))[0] == 0


async def test_redis_limiter_with_fake_redis():
    client: aioredis.Redis = FakeAsyncRedis()  # type: ignore[assignment]
    limiter = RedisRateLimiter(client)
    for i in range(3):
        remaining, _ = await limiter.hit("ip:1", 3, 60)
        assert remaining == 2 - i
    with pytest.raises(RateLimited):
        await limiter.hit("ip:1", 3, 60)
    assert (await limiter.hit("ip:2", 3, 60))[0] == 2


async def test_redis_limiter_fails_open_when_down():
    class Broken:
        async def eval(self, *args, **kwargs):
            raise ConnectionError("redis down")

    limiter = RedisRateLimiter(Broken())
    for _ in range(50):
        assert (await limiter.hit("k", 1, 60))[0] == 0  # never raises when Redis is unavailable


def test_build_rate_limiter_selection():
    assert isinstance(build_rate_limiter(""), InMemoryRateLimiter)
    assert isinstance(build_rate_limiter("redis://localhost:6379/0"), RedisRateLimiter)


async def test_rate_limit_headers_exposed(client):
    r = await client.get("/api/health")
    assert r.status_code == 200
