package com.universalmt5.app.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Minimal persistence for session tokens. Implementations must be thread-safe. */
interface TokenStore {
    fun accessToken(): String?
    fun refreshToken(): String?
    fun userJson(): String?
    fun save(accessToken: String, refreshToken: String, userJson: String)
    fun updateAccessToken(accessToken: String)
    fun clear()
}

/** Production store backed by EncryptedSharedPreferences (AES-256-GCM, keys wrapped by the Android Keystore). */
class SecureTokenStore(context: Context) : TokenStore {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "umt_secure_session",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override fun accessToken(): String? = prefs.getString(KEY_ACCESS, null)
    override fun refreshToken(): String? = prefs.getString(KEY_REFRESH, null)
    override fun userJson(): String? = prefs.getString(KEY_USER, null)

    override fun save(accessToken: String, refreshToken: String, userJson: String) {
        prefs.edit().putString(KEY_ACCESS, accessToken).putString(KEY_REFRESH, refreshToken).putString(KEY_USER, userJson).apply()
    }

    override fun updateAccessToken(accessToken: String) {
        prefs.edit().putString(KEY_ACCESS, accessToken).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_ACCESS).remove(KEY_REFRESH).remove(KEY_USER).apply()
    }

    private companion object {
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_USER = "user_json"
    }
}

/** JVM-test store. */
class InMemoryTokenStore : TokenStore {
    private var access: String? = null
    private var refresh: String? = null
    private var user: String? = null
    override fun accessToken(): String? = access
    override fun refreshToken(): String? = refresh
    override fun userJson(): String? = user
    override fun save(accessToken: String, refreshToken: String, userJson: String) {
        access = accessToken; refresh = refreshToken; user = userJson
    }
    override fun updateAccessToken(accessToken: String) { access = accessToken }
    override fun clear() { access = null; refresh = null; user = null }
}
