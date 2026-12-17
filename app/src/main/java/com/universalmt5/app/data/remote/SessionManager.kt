package com.universalmt5.app.data.remote

import com.universalmt5.app.data.local.TokenStore
import com.universalmt5.app.data.remote.api.ApiException
import com.universalmt5.app.data.model.LoginRequest
import com.universalmt5.app.data.model.LogoutRequest
import com.universalmt5.app.data.model.RefreshRequest
import com.universalmt5.app.data.model.RegisterRequest
import com.universalmt5.app.data.model.TokenPair
import com.universalmt5.app.data.model.UserOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

sealed interface SessionEvent {
    data class SessionLost(val reason: String) : SessionEvent
    data class LoginSucceeded(val user: UserOut) : SessionEvent
    data object LoggedOut : SessionEvent
}

/** Owns the session lifecycle; also serves as the [TokenProvider] for OkHttp. */
class SessionManager(
    private val tokens: TokenStore,
    private val authApi: () -> com.universalmt5.app.data.remote.api.AuthApi,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val json: Json = AppJson,
) : TokenProvider {
    private val _user = MutableStateFlow(tokens.userJson()?.let { runCatching { json.decodeFromString<UserOut>(it) }.getOrNull() })
    val user: StateFlow<UserOut?> = _user.asStateFlow()
    val isLoggedIn: StateFlow<Boolean> = _user.map { it != null }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, _user.value != null)

    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<SessionEvent> = _events.asSharedFlow()

    private val refreshMutex = Mutex()
    private var inFlightRefresh: Deferred<String?>? = null

    suspend fun login(email: String, password: String): Result<UserOut> {
        val response = authApi().login(LoginRequest(email.trim(), password))
        return handleAuthResponse(response, "Invalid email or password")
    }

    suspend fun register(email: String, password: String, displayName: String): Result<UserOut> {
        val response = authApi().register(RegisterRequest(email.trim(), password, displayName.trim()))
        return handleAuthResponse(response, "Registration failed")
    }

    private suspend fun handleAuthResponse(response: retrofit2.Response<TokenPair>, failureMessage: String): Result<UserOut> {
        if (!response.isSuccessful) {
            return Result.failure(ApiException.from(response).let { if (it.error == null) ApiException(response.code(), null, failureMessage) else it })
        }
        val pair = response.body() ?: return Result.failure(IllegalStateException("Empty auth response"))
        store(pair)
        _events.emit(SessionEvent.LoginSucceeded(pair.user))
        return Result.success(pair.user)
    }

    private fun store(pair: TokenPair) {
        tokens.save(pair.access_token, pair.refresh_token, json.encodeToString(UserOut.serializer(), pair.user))
        _user.value = pair.user
    }

    /** Try to restore a previous session on app start. Returns true when a valid session exists. */
    suspend fun restore(): Boolean {
        if (tokens.refreshToken() == null) return false
        if (tokens.accessToken() != null && _user.value != null) {
            // Access tokens are short-lived; refresh proactively so the first screen has a valid one.
            refreshAccessToken()?.let { return true }
        }
        return refreshAccessToken() != null
    }

    suspend fun logout(everywhere: Boolean = true): Result<Unit> {
        val refresh = tokens.refreshToken()
        val result = runCatching {
            if (refresh != null) authApi().logout(LogoutRequest(if (everywhere) null else refresh))
        }
        clearSession()
        _events.emit(SessionEvent.LoggedOut)
        return Result.success(Unit)
    }

    fun updateCurrentUser(user: UserOut) {
        tokens.save(tokens.accessToken().orEmpty(), tokens.refreshToken().orEmpty(), json.encodeToString(UserOut.serializer(), user))
        _user.value = user
    }

    private fun clearSession() {
        tokens.clear()
        _user.value = null
    }

    // ---------------------------------------------------------------- TokenProvider
    override fun accessToken(): String? = tokens.accessToken()

    override suspend fun refreshAccessToken(): String? {
        // Single-flight: concurrent 401s share one refresh request.
        val deferred = refreshMutex.withLock {
            inFlightRefresh ?: scope.async { performRefresh() }.also { inFlightRefresh = it }
        }
        return try {
            deferred.await()
        } finally {
            refreshMutex.withLock { if (inFlightRefresh === deferred) inFlightRefresh = null }
        }
    }

    private suspend fun performRefresh(): String? {
        val refreshToken = tokens.refreshToken() ?: return null
        val response = runCatching { authApi().refresh(RefreshRequest(refreshToken)) }.getOrElse { return null }
        if (!response.isSuccessful) {
            clearSession()
            _events.emit(SessionEvent.SessionLost("Your session expired. Please sign in again."))
            return null
        }
        val pair = response.body() ?: return null
        store(pair)
        return pair.access_token
    }

    override fun onSessionInvalid() {
        if (tokens.refreshToken() == null && _user.value == null) return
        clearSession()
        scope.launch { _events.emit(SessionEvent.SessionLost("You were signed out.")) }
    }
}
