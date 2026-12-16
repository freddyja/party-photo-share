package com.freddyja.partyphotoshare.relay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import com.freddyja.partyphotoshare.data.MediaRepository
import com.freddyja.partyphotoshare.data.PhotoInfo
import com.freddyja.partyphotoshare.redirect.RedirectSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class RelayStatus { OFF, CONNECTING, LIVE, OFFLINE, NO_TOKEN, ERROR }

data class RelayState(
    val status: RelayStatus = RelayStatus.OFF,
    /** https://computingmadeeasy.org/party-photo-share/g/?p=<party> once the relay accepted this party. */
    val galleryUrl: String? = null,
    val uploaded: Int = 0,
    val pending: Int = 0,
    val message: String? = null,
)

/**
 * Pushes the shared folder's photos to the HTTPS relay (v001): every preview first (newest first),
 * then every full-size file, with per-photo exponential backoff. Runs on its own single thread;
 * the service calls [tick] from its 2 s status loop.
 */
class RelayUploader(
    private val repository: MediaRepository,
    private val relayStore: RelayStore,
    private val redirectStore: RedirectSettingsStore,
) {
    private val exec: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "RelayUploader").apply { isDaemon = true } }
    private val busy = AtomicBoolean(false)
    @Volatile private var partyId: String? = null
    @Volatile private var openedFolder: String? = null
    @Volatile private var openedName: String? = null
    private val done = HashSet<String>()            // "folder|id|preview" / "folder|id|full"
    private val failures = HashMap<String, Int>()
    private val retryAt = HashMap<String, Long>()
    private var offlineUntil = 0L
    private var lastOpenMs = 0L

    fun start() {
        if (partyId == null) partyId = relayStore.partyIdForSession()
    }

    /** Called every couple of seconds by PhotoShareService. Never blocks the caller. */
    fun tick(bucketId: String, folderName: String) {
        if (!relayStore.enabled) { publish(RelayState(RelayStatus.OFF)); return }
        if (!redirectStore.load().hasToken) { publish(RelayState(RelayStatus.NO_TOKEN, message = "Add the sync token to turn on the secure gallery")); return }
        if (!busy.compareAndSet(false, true)) return
        try {
            exec.execute {
                try { runOnce(bucketId, folderName) } catch (t: Throwable) {
                    Log.w(TAG, "relay pass failed", t)
                    publish(state.value.copy(status = RelayStatus.ERROR, message = "Relay error"))
                } finally { busy.set(false) }
            }
        } catch (e: Exception) { busy.set(false) }
    }

    /** Best effort when sharing stops: the gallery shows "Sharing ended"; photos stay until retention cleanup. */
    fun stop() {
        val p = partyId
        try {
            exec.execute {
                try { if (p != null && openedFolder != null) postState(JSONObject().put("party", p).put("action", "end")) } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
        exec.shutdown()
        publish(RelayState())
    }

    private fun runOnce(bucketId: String, folderName: String) {
        val now = SystemClock.elapsedRealtime()
        if (now < offlineUntil) return
        val party = partyId ?: relayStore.partyIdForSession().also { partyId = it }
        val folderKey = folderKeyOf(bucketId)
        if (openedFolder != folderKey || openedName != folderName || now - lastOpenMs > REOPEN_MS) {
            if (state.value.status != RelayStatus.LIVE) publish(state.value.copy(status = RelayStatus.CONNECTING))
            val res = try {
                postState(JSONObject().put("party", party).put("action", "open").put("folderKey", folderKey).put("folderName", folderName))
            } catch (e: IOException) {
                goOffline(); return
            }
            if (res.first == 401 || res.first == 403) { publish(RelayState(RelayStatus.ERROR, message = "Token rejected by relay")); offlineUntil = now + 60_000; return }
            if (res.first != 200 || res.second == null) { publish(RelayState(RelayStatus.ERROR, message = "Relay error " + res.first)); offlineUntil = now + 30_000; return }
            if (openedFolder != folderKey) { done.clear(); failures.clear(); retryAt.clear() }
            res.second!!.optJSONArray("have")?.let { have ->
                for (i in 0 until have.length()) {
                    val h = have.getJSONObject(i)
                    if (h.optBoolean("preview")) done.add(folderKey + "|" + h.optString("id") + "|preview")
                    if (h.optBoolean("full")) done.add(folderKey + "|" + h.optString("id") + "|full")
                }
            }
            openedFolder = folderKey
            openedName = folderName
            lastOpenMs = now
        }
        val photos = try { repository.queryPhotos(bucketId) } catch (e: Exception) { emptyList() }
        val work = ArrayList<Pair<PhotoInfo, String>>()
        photos.forEach { if (!done.contains(key(folderKey, it, "preview"))) work.add(it to "preview") }
        photos.forEach { if (!done.contains(key(folderKey, it, "full"))) work.add(it to "full") }
        val uploaded = photos.count { done.contains(key(folderKey, it, "preview")) }
        publish(RelayState(RelayStatus.LIVE, relayStore.galleryUrl(party), uploaded, work.size))
        val deadline = SystemClock.elapsedRealtime() + PASS_BUDGET_MS
        for ((photo, v) in work) {
            if (SystemClock.elapsedRealtime() > deadline) break
            val k = key(folderKey, photo, v)
            if ((retryAt[k] ?: 0L) > SystemClock.elapsedRealtime()) continue
            if (v == "full" && !done.contains(key(folderKey, photo, "preview"))) continue
            val code = try { upload(party, folderKey, folderName, photo, v) } catch (e: IOException) { goOffline(); return }
            when {
                code == 200 -> { done.add(k); failures.remove(k); retryAt.remove(k) }
                code == 401 || code == 403 || code == 429 -> { offlineUntil = SystemClock.elapsedRealtime() + 60_000; publish(state.value.copy(status = RelayStatus.ERROR, message = "Relay refused upload ($code)")); return }
                else -> {
                    val n = (failures[k] ?: 0) + 1
                    failures[k] = n
                    if (n >= MAX_ATTEMPTS) done.add(k) // give up on this file for this session (e.g. unsupported image)
                    else retryAt[k] = SystemClock.elapsedRealtime() + (2_000L shl n.coerceAtMost(6))
                }
            }
        }
        val up = photos.count { done.contains(key(folderKey, it, "preview")) }
        val pend = photos.size * 2 - photos.count { done.contains(key(folderKey, it, "preview")) } - photos.count { done.contains(key(folderKey, it, "full")) }
        publish(RelayState(RelayStatus.LIVE, relayStore.galleryUrl(party), up, pend))
    }

    private fun goOffline() {
        offlineUntil = SystemClock.elapsedRealtime() + OFFLINE_BACKOFF_MS
        publish(RelayState(RelayStatus.OFFLINE, null, message = "No internet: guests use the local Wi-Fi gallery"))
    }

    private fun key(folder: String, p: PhotoInfo, v: String) = folder + "|" + p.id + "|" + v

    private fun upload(party: String, folderKey: String, folderName: String, photo: PhotoInfo, v: String): Int {
        val (bytes, type) = if (v == "preview") {
            (repository.loadThumbnailJpeg(photo, PREVIEW_PX) ?: return 415) to "image/jpeg"
        } else {
            fullBytes(photo) ?: return 415
        }
        val url = relayStore.baseUrl + "relay/upload.php?p=" + party + "&f=" + enc(folderKey) + "&id=" + photo.id + "&v=" + v
        val conn = open(url)
        return try {
            conn.setRequestProperty("Content-Type", type)
            conn.setRequestProperty("X-Photo-Name", enc(photo.name))
            conn.setRequestProperty("X-Folder-Name", enc(folderName))
            conn.setRequestProperty("X-Taken-At", (photo.dateAddedSec * 1000).toString())
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            conn.responseCode
        } finally { conn.disconnect() }
    }

    /** Original bytes for JPEG/PNG/WebP; anything else (e.g. HEIC) is re-encoded to JPEG 92. */
    private fun fullBytes(photo: PhotoInfo): Pair<ByteArray, String>? {
        val mime = photo.mimeType.lowercase()
        if (photo.sizeBytes in 1..MAX_FULL_BYTES && (mime == "image/jpeg" || mime == "image/png" || mime == "image/webp")) {
            val s = repository.openPhoto(photo) ?: return null
            return s.input.use { it.readBytes() } to mime
        }
        val s = repository.openPhoto(photo) ?: return null
        val bmp: Bitmap = s.input.use { BitmapFactory.decodeStream(it) } ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
        bmp.recycle()
        val b = out.toByteArray()
        return if (b.size <= MAX_FULL_BYTES) b to "image/jpeg" else null
    }

    private fun postState(body: JSONObject): Pair<Int, JSONObject?> {
        val conn = open(relayStore.baseUrl + "relay/state.php")
        return try {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val b = body.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(b.size)
            conn.outputStream.use { it.write(b) }
            val code = conn.responseCode
            val json = if (code == 200) try { JSONObject(conn.inputStream.bufferedReader().use { it.readText() }) } catch (e: Exception) { null } else null
            code to json
        } finally { conn.disconnect() }
    }

    private fun open(url: String): HttpURLConnection {
        require(url.startsWith("https://")) { "relay must be https" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 30_000
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Sync-Token", redirectStore.load().syncToken)
            setRequestProperty("User-Agent", "PartyPhotoShare/0.3.0")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        private const val TAG = "RelayUploader"
        private const val PREVIEW_PX = 640
        private const val MAX_FULL_BYTES = 25L * 1024 * 1024
        private const val MAX_ATTEMPTS = 6
        private const val PASS_BUDGET_MS = 20_000L
        private const val REOPEN_MS = 4 * 60_000L
        private const val OFFLINE_BACKOFF_MS = 15_000L

        /** MediaStore bucket ids can be negative numbers; the relay accepts [A-Za-z0-9_-]{1,64}. */
        fun folderKeyOf(bucketId: String): String = "b" + bucketId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(60)

        private val _state = MutableStateFlow(RelayState())
        val state: StateFlow<RelayState> = _state.asStateFlow()
        fun publish(next: RelayState) { _state.value = next }
    }
}
