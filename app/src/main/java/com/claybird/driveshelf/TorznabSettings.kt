package com.claybird.driveshelf

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The user's own Torznab indexer (Jackett / Prowlarr). The endpoint is kept with the other
 * discovery settings; the API key lives in encrypted preferences.
 */
class TorznabSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("discovery_providers", Context.MODE_PRIVATE)
    private val secrets by lazy {
        val masterKey = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            app,
            "torznab_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var endpoint: String
        get() = prefs.getString(KEY_ENDPOINT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ENDPOINT, value).apply()

    var apiKey: String
        get() = secrets.getString(KEY_API, "").orEmpty()
        set(value) = secrets.edit().putString(KEY_API, value).apply()

    val isConfigured: Boolean get() = normalizeEndpoint(endpoint) != null && apiKey.isNotBlank()

    fun provider(): TorznabProvider? =
        normalizeEndpoint(endpoint)?.takeIf { apiKey.isNotBlank() }?.let { TorznabProvider(it, apiKey) }

    companion object {
        private const val KEY_ENDPOINT = "torznab_endpoint"
        private const val KEY_API = "api_key"

        /** Accepts an http(s) URL, including a LAN address such as http://192.168.1.20:9117/api/v2.0/indexers/all/results/torznab/. */
        fun normalizeEndpoint(raw: String): String? {
            val input = raw.trim()
            if (input.isEmpty()) return null
            val withScheme = if ("://" in input) input else "http://$input"
            val parsed = withScheme.toHttpUrlOrNull() ?: return null
            return parsed.toString()
        }
    }
}
