package com.freddyja.partyphotoshare.redirect

import android.content.Context

/** Redirect settings. The sync token is entered once by Freddy in Settings and never hardcoded. */
data class RedirectSettings(
    val redirectUrl: String = RedirectSettingsStore.DEFAULT_REDIRECT_URL,
    val updateEndpoint: String = RedirectSettingsStore.DEFAULT_UPDATE_ENDPOINT,
    val syncToken: String = "",
    val useLocalQr: Boolean = false,
) {
    val hasToken: Boolean get() = syncToken.isNotBlank()
}

class RedirectSettingsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): RedirectSettings = RedirectSettings(
        redirectUrl = prefs.getString(KEY_URL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_REDIRECT_URL,
        updateEndpoint = prefs.getString(KEY_ENDPOINT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_UPDATE_ENDPOINT,
        syncToken = prefs.getString(KEY_TOKEN, null) ?: "",
        useLocalQr = prefs.getBoolean(KEY_USE_LOCAL_QR, false),
    )

    fun save(redirectUrl: String, updateEndpoint: String, syncToken: String) {
        prefs.edit()
            .putString(KEY_URL, redirectUrl.trim().ifBlank { DEFAULT_REDIRECT_URL })
            .putString(KEY_ENDPOINT, updateEndpoint.trim().ifBlank { DEFAULT_UPDATE_ENDPOINT })
            .putString(KEY_TOKEN, syncToken.trim())
            .apply()
    }

    fun setUseLocalQr(value: Boolean) {
        prefs.edit().putBoolean(KEY_USE_LOCAL_QR, value).apply()
    }

    companion object {
        const val DEFAULT_REDIRECT_URL = "https://computingmadeeasy.org/party-photo-share/"
        const val DEFAULT_UPDATE_ENDPOINT = "https://computingmadeeasy.org/party-photo-share/update.php"
        private const val PREFS = "party_photo_share_redirect"
        private const val KEY_URL = "redirect_url"
        private const val KEY_ENDPOINT = "update_endpoint"
        private const val KEY_TOKEN = "sync_token"
        private const val KEY_USE_LOCAL_QR = "use_local_qr"

        fun isHttpsUrl(value: String): Boolean {
            val v = value.trim()
            return v.startsWith("https://") && v.length > "https://".length && !v.contains(" ")
        }
    }
}
