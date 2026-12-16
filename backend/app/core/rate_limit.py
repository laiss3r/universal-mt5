"""Sliding-window rate limiter backed by Redis when configured, in-memory otherwise."""

from __future__ import annotations

import time
from collections import defaultdict, deque

from app.core.errors import RateLimited


class RateLimiter:
    async def hit(self, key: str, limit: int, window_seconds: int) -> tuple[int, int]:
        """Record one request. Returns (remaining, limit). Raises RateLimited when exceeded."""
        raise NotImplementedError


class InMemoryRateLimiter(RateLimiter):
    """Fixed-window limiter with a bounded number of tracked keys (single-process deployments)."""

    def __init__(self, max_keys: int = 100_000):
        self._hits: dict[str, deque[float]] = defaultdict(deque)
        self._max_keys = max_keys

    async def hit(self, key: str, limit: int, window_seconds: int) -> tuple[int, int]:
        now = time.monotonic()
        if len(self._hits) >= self._max_keys and key not in self._hits:
            self._evict_oldest(now, window_seconds)
        bucket = self._hits[key]
        cutoff = now - window_seconds
        while bucket and bucket[0] < cutoff:
            bucket.popleft()
        if len(bucket) >= limit:
            raise RateLimited("Rate limit exceeded. Try again later.")
        bucket.append(now)
        return limit - len(bucket), limit

    def _evict_oldest(self, now: float, window_seconds: int) -> None:
        cutoff = now - window_seconds
        stale = [k for k, v in self._hits.items() if not v or v[-1] < cutoff]
        for k in stale[: max(1, len(stale) // 2)]:
            del self._hits[k]


class RedisRateLimiter(RateLimiter):
    """Uses a sorted set per key: timestamps within the window. Atomic via a Lua script."""

    _SCRIPT = """
    local key = KEYS[1]
    local now = tonumber(ARGV[1])
    local window = tonumber(ARGV[2])
    local limit = tonumber(ARGV[3])
    redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
    local count = redis.call('ZCARD', key)
    if count >= limit then
        return count
    end
    local seq = redis.call('INCR', key .. ':seq')
    redis.call('ZADD', key, now, now .. '-' .. seq)
    redis.call('EXPIRE', key .. ':seq', window)
    redis.call('EXPIRE', key, window)
    return count
    """

    def __init__(self, redis_client):
        self._redis = redis_client

    async def hit(self, key: str, limit: int, window_seconds: int) -> tuple[int, int]:
        now_ms = int(time.time() * 1000)
        window_ms = window_seconds * 1000
        try:
            count = await self._redis.eval(self._SCRIPT, 1, key, now_ms, window_ms, limit)
        except Exception as exc:  # redis unavailable -> fail open rather than blocking trading
            count = 0
            if not getattr(self, "_warned", False):
                import logging

                logging.getLogger("uvicorn.error").warning("Redis rate limiter unavailable, failing open: %s", exc)
                self._warned = True
        count = int(count or 0)
        if count >= limit:
            raise RateLimited("Rate limit exceeded. Try again later.")
        return max(0, limit - count - 1), limit


def build_rate_limiter(redis_url: str) -> RateLimiter:
    if not redis_url:
        return InMemoryRateLimiter()
    try:
        import redis.asyncio as aioredis

        return RedisRateLimiter(aioredis.from_url(redis_url, encoding="utf-8", decode_responses=False))
    except Exception:
        return InMemoryRateLimiter()
