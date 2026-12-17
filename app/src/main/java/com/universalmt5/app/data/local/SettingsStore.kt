package com.universalmt5.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "umt_settings")

/** Non-secret preferences: backend URL, display name, interface density. */
class SettingsStore(private val context: Context) {
    private val baseUrlKey = stringPreferencesKey("base_url")
    private val displayNameKey = stringPreferencesKey("display_name")
    private val metaTokenKey = stringPreferencesKey("metaapi_token")
    private val metaAccountKey = stringPreferencesKey("metaapi_account")

    val baseUrl: Flow<String> = context.dataStore.data.map { it[baseUrlKey] ?: DEFAULT_BASE_URL }
    val displayName: Flow<String> = context.dataStore.data.map { it[displayNameKey] ?: "" }
    val metaApiToken: Flow<String> = context.dataStore.data.map { it[metaTokenKey] ?: "" }
    val metaApiAccount: Flow<String> = context.dataStore.data.map { it[metaAccountKey] ?: "" }

    suspend fun currentBaseUrl(): String = normalizeBaseUrl(baseUrl.first())

    suspend fun setBaseUrl(url: String): String {
        val normalized = normalizeBaseUrl(url)
        context.dataStore.edit { it[baseUrlKey] = normalized }
        return normalized
    }

    suspend fun metaApiConfig(): Pair<String, String> = metaApiToken.first() to metaApiAccount.first()

    suspend fun setMetaApi(token: String, accountId: String) {
        context.dataStore.edit {
            it[metaTokenKey] = token.trim()
            it[metaAccountKey] = accountId.trim()
        }
    }

    suspend fun setDisplayName(name: String) {
        context.dataStore.edit { it[displayNameKey] = name }
    }

    companion object {
        /** Overridable at build time for self-hosted deployments; falls back to the emulator host. */
        var DEFAULT_BASE_URL: String = "https://10.0.2.2:8000/"

        fun normalizeBaseUrl(raw: String): String {
            var value = raw.trim()
            if (value.isEmpty()) return DEFAULT_BASE_URL
            if (!value.startsWith("http://") && !value.startsWith("https://")) value = "https://$value"
            if (!value.endsWith("/")) value = "$value/"
            return value
        }
    }
}
