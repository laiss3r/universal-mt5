package com.universalmt5.app.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * An MT5 trading-account profile stored **only on this device** — exactly like an MT5 terminal
 * remembers account logins locally. The MT5 login/password/server never leave the device; only the
 * opaque backend pairing id + secret are used to reach the relay.
 */
@Serializable
data class LocalAccount(
    val localId: String,
    val name: String,
    val broker: String,
    /** MT5 account login (number). Device-only. */
    val accountLogin: String,
    /** Optional saved MT5 password (device-only, behind the Android Keystore). */
    val password: String = "",
    /** MT5 server. Device-only. */
    val server: String,
    val accountType: String = "demo",
    val currency: String = "USD",
    val leverage: String = "500",
    /** Backend relay channel id (opaque). */
    val accountId: String,
    /** Backend pairing secret (device-only). Exchanged for a short-lived account token. */
    val apiSecret: String,
)

/** Local account storage. No cloud login: the app works without signing in, and accounts live here. */
interface LocalAccountStore {
    fun all(): List<LocalAccount>
    fun active(): LocalAccount?
    fun save(account: LocalAccount)
    fun setActive(localId: String)
    fun remove(localId: String)
}

/** Production store backed by EncryptedSharedPreferences (Android Keystore). */
class SecureLocalAccountStore(context: Context) : LocalAccountStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "umt_local_accounts",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override fun all(): List<LocalAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<LocalAccount>>(raw) }.getOrDefault(emptyList())
    }

    override fun active(): LocalAccount? {
        val activeId = prefs.getString(KEY_ACTIVE, null)
        val list = all()
        return list.firstOrNull { it.localId == activeId } ?: list.firstOrNull()
    }

    override fun save(account: LocalAccount) {
        val list = all().filterNot { it.localId == account.localId } + account
        prefs.edit().putString(KEY_ACCOUNTS, json.encodeToString(list)).apply()
    }

    override fun setActive(localId: String) {
        prefs.edit().putString(KEY_ACTIVE, localId).apply()
    }

    override fun remove(localId: String) {
        val list = all().filterNot { it.localId == localId }
        prefs.edit().putString(KEY_ACCOUNTS, json.encodeToString(list)).apply()
        if (prefs.getString(KEY_ACTIVE, null) == localId) prefs.edit().remove(KEY_ACTIVE).apply()
    }

    private companion object {
        const val KEY_ACCOUNTS = "accounts"
        const val KEY_ACTIVE = "active"
    }
}

/** JVM-test store. */
class InMemoryLocalAccountStore : LocalAccountStore {
    private val list = mutableListOf<LocalAccount>()
    private var activeId: String? = null

    override fun all(): List<LocalAccount> = list.toList()
    override fun active(): LocalAccount? = list.firstOrNull { it.localId == activeId } ?: list.firstOrNull()
    override fun save(account: LocalAccount) {
        list.removeAll { it.localId == account.localId }
        list.add(account)
    }

    override fun setActive(localId: String) {
        activeId = localId
    }

    override fun remove(localId: String) {
        list.removeAll { it.localId == localId }
        if (activeId == localId) activeId = null
    }
}
