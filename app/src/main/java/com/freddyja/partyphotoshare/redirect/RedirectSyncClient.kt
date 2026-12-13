package com.freddyja.partyphotoshare.redirect

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class SyncStatus { OFF, PENDING, SYNCED, OFFLINE, NO_TOKEN, ERROR }

data class RedirectSyncState(
    val status: SyncStatus = SyncStatus.OFF,
    /** "192.168.1.20:8080" of the last target we tried to publish. */
    val hostPort: String? = null,
    val message: String? = null,
)

/**
 * Publishes the phone's current local URL + active folder name to update.php on the permanent
 * redirect host, so the printed/permanent QR code keeps working across folders and networks.
 * Blocking: call from a background thread only.
 */
class RedirectSyncClient(private val store: RedirectSettingsStore) {

    fun syncTarget(target: String, folderName: String): RedirectSyncState {
        val hostPort = hostPortOf(target)
        val s = store.load()
        if (!s.hasToken) return RedirectSyncState(SyncStatus.NO_TOKEN, hostPort, "No sync token set")
        if (!RedirectSettingsStore.isHttpsUrl(s.updateEndpoint)) {
            return RedirectSyncState(SyncStatus.ERROR, hostPort, "Update endpoint must be https")
        }
        val body = JSONObject().put("target", target).put("folderName", folderName).toString()
        return send(s, body, hostPort)
    }

    /** Best effort: tells the server sharing stopped so guests see the info page, not a dead IP. */
    fun clearTarget() {
        val s = store.load()
        if (!s.hasToken || !RedirectSettingsStore.isHttpsUrl(s.updateEndpoint)) return
        send(s, JSONObject().put("clear", true).toString(), null)
    }

    private fun send(s: RedirectSettings, body: String, hostPort: String?): RedirectSyncState {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(s.updateEndpoint.trim()).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = 8_000
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-Sync-Token", s.syncToken)
                setRequestProperty("User-Agent", "PartyPhotoShare/0.2.0")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            when {
                code in 200..299 -> RedirectSyncState(SyncStatus.SYNCED, hostPort)
                code == 401 || code == 403 -> RedirectSyncState(SyncStatus.ERROR, hostPort, "Token rejected")
                code == 503 -> RedirectSyncState(SyncStatus.ERROR, hostPort, "Server not configured")
                code == 422 -> RedirectSyncState(SyncStatus.ERROR, hostPort, "Server rejected address")
                else -> RedirectSyncState(SyncStatus.ERROR, hostPort, "Server error " + code)
            }
        } catch (e: IOException) {
            RedirectSyncState(SyncStatus.OFFLINE, hostPort, "Offline")
        } catch (e: Exception) {
            RedirectSyncState(SyncStatus.ERROR, hostPort, "Sync failed")
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        private val _state = MutableStateFlow(RedirectSyncState())
        val state: StateFlow<RedirectSyncState> = _state.asStateFlow()

        fun publish(next: RedirectSyncState) {
            _state.value = next
        }

        fun hostPortOf(target: String): String = target.removePrefix("http://").trimEnd('/')
    }
}
