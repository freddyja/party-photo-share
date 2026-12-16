package com.freddyja.partyphotoshare.relay

import android.content.Context
import java.security.SecureRandom

/**
 * HTTPS relay settings (v001). The upload token is NOT stored here: the relay reuses the
 * redirect sync token from RedirectSettingsStore (same token update.php checks).
 */
class RelayStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean(KEY_ENABLED, true)
    val baseUrl: String get() = prefs.getString(KEY_BASE, null)?.takeIf { it.startsWith("https://") } ?: DEFAULT_BASE

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** One party id per sharing session; reused for up to 12 h so a quick restart keeps the same QR. */
    fun partyIdForSession(forceNew: Boolean = false): String {
        val now = System.currentTimeMillis()
        val existing = prefs.getString(KEY_PARTY, null)
        val created = prefs.getLong(KEY_PARTY_CREATED, 0L)
        if (!forceNew && existing != null && PARTY_RE.matches(existing) && now - created < REUSE_MS) {
            return existing
        }
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_PARTY, id).putLong(KEY_PARTY_CREATED, now).apply()
        return id
    }

    fun galleryUrl(partyId: String): String = baseUrl + "g/?p=" + partyId

    companion object {
        const val DEFAULT_BASE = "https://computingmadeeasy.org/party-photo-share/"
        private const val PREFS = "party_photo_share_relay"
        private const val KEY_ENABLED = "relay_enabled"
        private const val KEY_BASE = "relay_base"
        private const val KEY_PARTY = "party_id"
        private const val KEY_PARTY_CREATED = "party_created"
        private const val REUSE_MS = 12 * 60 * 60 * 1000L
        val PARTY_RE = Regex("^[a-f0-9]{32}$")
    }
}
