package com.universalmt5.app.data.remote

import com.universalmt5.app.data.model.WsEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean

enum class LiveState { Disconnected, Connecting, Connected }

/**
 * Live event stream from the backend (`/api/v1/ws`). Reconnects with backoff while started and
 * re-authenticates using the latest access token on every (re)connect.
 */
class LiveUpdatesSocket(
    private val client: OkHttpClient,
    private val tokenProvider: TokenProvider,
    private val baseUrlProvider: () -> String,
    private val scope: CoroutineScope,
) {
    private val _events = MutableSharedFlow<WsEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<WsEvent> = _events.asSharedFlow()

    private val _state = MutableStateFlow(LiveState.Disconnected)
    val state: StateFlow<LiveState> = _state.asStateFlow()

    private val running = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var pingJob: Job? = null
    private var attempts = 0

    fun start() {
        if (!running.compareAndSet(false, true)) return
        attempts = 0
        open()
    }

    fun stop() {
        running.set(false)
        reconnectJob?.cancel()
        pingJob?.cancel()
        socket?.close(1000, "client stopped")
        socket = null
        _state.value = LiveState.Disconnected
    }

    /** Re-open with a fresh token (after a refresh) without resetting backoff unnecessarily. */
    fun restart() {
        if (!running.get()) return
        socket?.close(1000, "restarting")
        socket = null
        open()
    }

    private fun open() {
        if (!running.get()) return
        val token = tokenProvider.accessToken()
        if (token == null) {
            _state.value = LiveState.Disconnected
            scheduleReconnect()
            return
        }
        _state.value = LiveState.Connecting
        val url = buildWsUrl(baseUrlProvider(), token)
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            attempts = 0
            _state.value = LiveState.Connected
            pingJob?.cancel()
            pingJob = scope.launch {
                while (isActive) {
                    delay(25_000)
                    webSocket.send("{\"type\":\"ping\"}")
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val event = runCatching { AppJson.decodeFromString(WsEvent.serializer(), text) }.getOrNull() ?: return
            if (event.type == "pong") return
            _events.tryEmit(event)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            pingJob?.cancel()
            _state.value = LiveState.Disconnected
            scheduleReconnect()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            pingJob?.cancel()
            _state.value = LiveState.Disconnected
            if (code == 4401) {
                // Token rejected: force a refresh so the next attempt carries a valid token.
                scope.launch { tokenProvider.refreshAccessToken() }
            }
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (!running.get()) return
        reconnectJob?.cancel()
        val backoff = (1L shl attempts.coerceAtMost(5)).coerceAtMost(30L) * 1000 // 1s, 2s, 4s ... 30s
        attempts += 1
        reconnectJob = scope.launch {
            delay(backoff)
            open()
        }
    }

    companion object {
        fun buildWsUrl(baseUrl: String, token: String): String {
            val base = baseUrl.trimEnd('/')
            val wsBase = when {
                base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
                base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
                else -> "wss://$base"
            }
            return "$wsBase/api/v1/ws?token=${java.net.URLEncoder.encode(token, "UTF-8")}"
        }
    }
}
