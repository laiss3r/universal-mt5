package com.universalmt5.app.data.remote

import com.universalmt5.app.data.local.LocalAccount
import com.universalmt5.app.data.local.LocalAccountStore
import com.universalmt5.app.data.model.AccountToken
import com.universalmt5.app.data.model.PairRequest
import com.universalmt5.app.data.model.PairResponse
import com.universalmt5.app.data.model.TokenRequest
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.data.remote.api.ApiException
import com.universalmt5.app.data.remote.api.AuthApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

sealed interface SessionEvent {
    data class SessionLost(val reason: String) : SessionEvent
    data class AccountReady(val account: LocalAccount) : SessionEvent
    data object SignedOut : SessionEvent
}

/**
 * Local-first session. There is no cloud login: the app signs in to a trading account using the
 * pairing secret stored on-device (like an MT5 terminal's saved account login) and exchanges it for
 * a short-lived account token. The active [LocalAccount] is the identity.
 */
class SessionManager(
    private val store: LocalAccountStore,
    private val authApi: () -> AuthApi,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : TokenProvider {
    private val _activeAccount = MutableStateFlow(store.active())
    val activeAccount: StateFlow<LocalAccount?> = _activeAccount.asStateFlow()

    /** Display shim derived from the active local account (screens read id/name/email). */
    private val _user = MutableStateFlow(_activeAccount.value?.toUserShim())
    val user: StateFlow<UserOut?> = _user.asStateFlow()

    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<SessionEvent> = _events.asSharedFlow()

    @Volatile private var cachedToken: String? = null
    private val refreshMutex = Mutex()
    private var inFlight: Deferred<String?>? = null

    private fun LocalAccount.toUserShim(): UserOut = UserOut(
        id = accountId,
        display_name = name,
        email = "MT5 $accountLogin @ $server",
        active_account_id = accountId,
    )

    /** Restore the active account on launch. Returns true when an account is available (no login). */
    fun restore(): Boolean {
        val acc = store.active()
        _activeAccount.value = acc
        _user.value = acc?.toUserShim()
        return acc != null
    }

    /**
     * "Sign in" to an MT5 account: save its credentials locally and pair a relay channel with the
     * backend. The MT5 login/password/server are stored only on-device.
     */
    suspend fun connectAccount(
        name: String,
        broker: String,
        accountLogin: String,
        password: String,
        server: String,
        accountType: String,
        currency: String,
        leverage: String,
    ): Result<LocalAccount> {
        // Pair a relay channel (no credentials sent).
        val pair: PairResponse = try {
            val resp = authApi().pair(
                PairRequest(
                    name = name,
                    broker = broker,
                    account_type = accountType,
                    currency = currency,
                    leverage = leverage.toIntOrNull() ?: 0,
                ),
            )
            if (!resp.isSuccessful) return Result.failure(ApiException.from(resp))
            resp.body() ?: return Result.failure(IllegalStateException("Empty pair response"))
        } catch (e: Exception) {
            return Result.failure(ApiException.network(e))
        }
        val account = LocalAccount(
            localId = UUID.randomUUID().toString(),
            name = name,
            broker = broker,
            accountLogin = accountLogin,
            password = password,
            server = server,
            accountType = accountType,
            currency = currency,
            leverage = leverage,
            accountId = pair.account_id,
            apiSecret = pair.api_secret,
        )
        store.save(account)
        store.setActive(account.localId)
        setActive(account)
        _events.emit(SessionEvent.AccountReady(account))
        return Result.success(account)
    }

    fun localAccounts(): List<LocalAccount> = store.all()

    fun switchTo(localId: String) {
        store.all().firstOrNull { it.localId == localId }?.let { setActive(it) }
    }

    fun setActive(account: LocalAccount) {
        cachedToken = null
        store.setActive(account.localId)
        _activeAccount.value = account
        _user.value = account.toUserShim()
        // Kick off a token fetch so the first request is fast.
        scope.launch { refreshAccessToken() }
    }

    fun removeAccount(localId: String) {
        store.remove(localId)
        if (_activeAccount.value?.localId == localId) {
            cachedToken = null
            _activeAccount.value = store.active()
            _user.value = _activeAccount.value?.toUserShim()
        }
    }

    suspend fun logout(): Result<Unit> {
        cachedToken = null
        _events.emit(SessionEvent.SignedOut)
        return Result.success(Unit)
    }

    // ---------------------------------------------------------------- TokenProvider
    override fun accessToken(): String? = cachedToken

    override suspend fun refreshAccessToken(): String? {
        val deferred = refreshMutex.withLock {
            inFlight ?: scope.async { fetchToken() }.also { inFlight = it }
        }
        return try {
            deferred.await()
        } finally {
            refreshMutex.withLock { if (inFlight === deferred) inFlight = null }
        }
    }

    private suspend fun fetchToken(): String? {
        val account = _activeAccount.value ?: return null
        val response = runCatching {
            authApi().token(TokenRequest(account_id = account.accountId, api_secret = account.apiSecret))
        }.getOrNull() ?: return null
        if (!response.isSuccessful) {
            _events.emit(SessionEvent.SessionLost("Could not authenticate to the trading server."))
            return null
        }
        val token: AccountToken = response.body() ?: return null
        cachedToken = token.access_token
        return token.access_token
    }

    override fun onSessionInvalid() {
        // The account token is short-lived; just drop it and re-fetch on the next request.
        cachedToken = null
    }
}
