package com.universalmt5.app.data.remote

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** What the OkHttp layer needs from the session layer (implemented by SessionManager). */
interface TokenProvider {
    fun accessToken(): String?
    /** Refresh the access token; returns null when the session cannot be recovered. Single-flight. */
    suspend fun refreshAccessToken(): String?
    /** Called when the server rejects a fresh token — the session is over. */
    fun onSessionInvalid()
}

/** Adds the bearer token and retargets requests to the currently configured backend. */
class AuthInterceptor(private val provider: TokenProvider, private val baseUrlProvider: () -> String) : Interceptor {
    @Volatile
    var attachToken: Boolean = true

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val rewritten = retarget(original, baseUrlProvider())
        val request = if (attachToken) provider.accessToken()?.let { rewritten.newBuilder().header("Authorization", "Bearer $it").build() } ?: rewritten else rewritten
        return chain.proceed(request)
    }

    companion object {
        fun retarget(request: Request, baseUrl: String): Request {
            val target = runCatching { java.net.URI(baseUrl) }.getOrNull() ?: return request
            val old = request.url
            val newUrl = old.newBuilder()
                .scheme(target.scheme ?: "https")
                .host(target.host ?: return request)
                .port(if (target.port > 0) target.port else if (target.scheme == "http") 80 else 443)
                .build()
            return request.newBuilder().url(newUrl).build()
        }
    }
}

/** On 401: refresh once (single-flight) and retry; a second 401 ends the session. */
class TokenAuthenticator(private val provider: TokenProvider) : okhttp3.Authenticator {
    private val lock = ReentrantLock()

    override fun authenticate(route: okhttp3.Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null
        // Never try to refresh the refresh endpoint itself with a bad token loop.
        if (response.request.url.encodedPath.endsWith("/auth/refresh") || response.request.url.encodedPath.endsWith("/auth/login")) return null
        val current = provider.accessToken()
        val failed = response.request.header("Authorization")?.removePrefix("Bearer ")
        // Another request may already have refreshed: reuse the newer token instead of refreshing again.
        if (current != null && failed != null && current != failed) {
            return response.request.newBuilder().header("Authorization", "Bearer $current").build()
        }
        val refreshed = lock.withLock {
            runBlockingRefresh()
        }
        if (refreshed == null) {
            provider.onSessionInvalid()
            return null
        }
        return response.request.newBuilder().header("Authorization", "Bearer $refreshed").build()
    }

    /** OkHttp calls authenticate() on its own thread; blocking there while the refresh completes is acceptable. */
    private fun runBlockingRefresh(): String? = kotlinx.coroutines.runBlocking { provider.refreshAccessToken() }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
