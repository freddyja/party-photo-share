package com.freddyja.partyphotoshare.server

import android.content.Context
import android.util.Log
import com.freddyja.partyphotoshare.data.MediaRepository
import com.freddyja.partyphotoshare.data.PhotoInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Tiny dependency-free HTTP/1.1 server (one request per connection) that shares
 * the selected MediaStore folder with guests on the same Wi-Fi or hotspot.
 *
 * GET /                       guest gallery page (assets/guest_gallery.html)
 * GET /api/photos             live JSON listing of the ACTIVE shared folder (folderId, folderName, photos)
 * GET /api/thumb/{id}         resized JPEG thumbnail
 * GET /api/photo/{id}         full photo (?download=1 adds Content-Disposition: attachment)
 * GET /api/download-zip?ids=  ZIP containing only the requested photo ids
 */
class PhotoShareServer(
    context: Context,
    private val repository: MediaRepository,
    private val port: Int = DEFAULT_PORT,
) {
    companion object {
        const val DEFAULT_PORT = 8080
        private const val TAG = "PhotoShareServer"
        private const val MAX_WORKERS = 12
        private const val MAX_ZIP_PHOTOS = 1000
        private const val MAX_HEADERS = 100
        private const val MAX_LINE = 16 * 1024
        private const val GUEST_WINDOW_MS = 20_000L
        private const val BUFFER = 64 * 1024

        /** Stable guest URL used for the QR code: always the server root, never folder-specific. */
        fun rootUrl(ip: String): String = "http://$ip:$DEFAULT_PORT/"
    }

    private val appContext = context.applicationContext

    @Volatile var bucketId: String? = null
    @Volatile var folderName: String = "Party Photos"
    @Volatile private var running = false

    private var serverSocket: ServerSocket? = null
    private var workers: ExecutorService? = null
    private val guestsLastSeen = ConcurrentHashMap<String, Long>()
    private val galleryHtml: ByteArray by lazy {
        appContext.assets.open("guest_gallery.html").use { it.readBytes() }
    }

    val isRunning: Boolean get() = running

    @Synchronized
    @Throws(IOException::class)
    fun start() {
        if (running) return
        val socket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), port), 50)
        }
        val pool = Executors.newFixedThreadPool(MAX_WORKERS) { r ->
            Thread(r, "PhotoShareServer-worker").apply { isDaemon = true }
        }
        serverSocket = socket
        workers = pool
        running = true
        Thread({ acceptLoop(socket, pool) }, "PhotoShareServer-accept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "Listening on 0.0.0.0:${port}")
    }

    @Synchronized
    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: IOException) { }
        serverSocket = null
        workers?.shutdownNow()
        workers = null
        guestsLastSeen.clear()
    }

    /** Distinct guest devices that polled the gallery in the last 20 seconds. */
    fun activeGuestCount(): Int {
        val cutoff = System.currentTimeMillis() - GUEST_WINDOW_MS
        guestsLastSeen.entries.removeIf { it.value < cutoff }
        return guestsLastSeen.size
    }

    private fun acceptLoop(socket: ServerSocket, pool: ExecutorService) {
        while (running && !socket.isClosed) {
            val client: Socket
            try {
                client = socket.accept()
            } catch (e: IOException) {
                if (!running) break
                Log.w(TAG, "accept failed: ${e.message}")
                Thread.sleep(50)
                continue
            }
            try {
                pool.execute { handleClient(client) }
            } catch (e: RejectedExecutionException) {
                closeQuietly(client)
            }
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = 20_000
            client.tcpNoDelay = true
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream(), BUFFER)
            val requestLine = readLine(input) ?: return
            var headerCount = 0
            while (headerCount++ < MAX_HEADERS) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                sendText(output, 400, "Bad request", false)
                return
            }
            val method = parts[0].uppercase(Locale.US)
            val headOnly = method == "HEAD"
            if (method != "GET" && !headOnly) {
                sendText(output, 405, "Method not allowed", false, mapOf("Allow" to "GET, HEAD"))
                return
            }
            val target = parts[1]
            val path = decode(target.substringBefore('?'))
            val query = parseQuery(target.substringAfter('?', ""))
            if (path == "/api/photos") {
                client.inetAddress?.hostAddress?.let { guestsLastSeen[it] = System.currentTimeMillis() }
            }
            try {
                route(path, query, output, headOnly)
            } catch (e: SecurityException) {
                sendText(output, 503, "Photo access was revoked on the host phone", headOnly)
            }
            output.flush()
        } catch (e: Exception) {
            Log.d(TAG, "request failed: ${e.message}")
        } finally {
            closeQuietly(client)
        }
    }

    private fun route(path: String, query: Map<String, String>, out: OutputStream, headOnly: Boolean) {
        when {
            path == "/" || path == "/index.html" ->
                sendBytes(out, 200, "text/html; charset=utf-8", galleryHtml, headOnly)
            path == "/favicon.ico" -> writeHead(out, 204, "image/x-icon", 0)
            path == "/api/photos" -> servePhotoList(out, headOnly)
            path.startsWith("/api/thumb/") -> serveThumb(path.removePrefix("/api/thumb/"), out, headOnly)
            path.startsWith("/api/photo/") ->
                servePhoto(path.removePrefix("/api/photo/"), query["download"] == "1", out, headOnly)
            path == "/api/download-zip" -> serveZip(query["ids"].orEmpty(), out, headOnly)
            path == "/api/status" ->
                sendJson(out, 200, JSONObject().put("ok", true).put("folderId", bucketId ?: JSONObject.NULL).put("folderName", folderName), headOnly)
            else -> sendText(out, 404, "Not found", headOnly)
        }
    }

    private fun servePhotoList(out: OutputStream, headOnly: Boolean) {
        val bucket = bucketId
            ?: return sendJson(out, 503, JSONObject().put("error", "No folder selected"), headOnly)
        val photos = repository.queryPhotos(bucket)
        val array = JSONArray()
        for (p in photos) {
            array.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("dateAdded", p.dateAddedSec * 1000)
                    .put("thumbUrl", "/api/thumb/${p.id}")
                    .put("fullUrl", "/api/photo/${p.id}"),
            )
        }
        val json = JSONObject()
            .put("folderId", bucket)
            .put("folderName", folderName)
            .put("count", photos.size)
            .put("updatedAt", System.currentTimeMillis())
            .put("photos", array)
        sendJson(out, 200, json, headOnly)
    }

    private fun serveThumb(idText: String, out: OutputStream, headOnly: Boolean) {
        val photo = resolvePhoto(idText) ?: return sendText(out, 404, "Photo not found", headOnly)
        val bytes = repository.loadThumbnailJpeg(photo)
            ?: return sendText(out, 500, "Thumbnail unavailable", headOnly)
        sendBytes(out, 200, "image/jpeg", bytes, headOnly, "private, max-age=3600")
    }

    private fun servePhoto(idText: String, download: Boolean, out: OutputStream, headOnly: Boolean) {
        val photo = resolvePhoto(idText) ?: return sendText(out, 404, "Photo not found", headOnly)
        val stream = repository.openPhoto(photo) ?: return sendText(out, 404, "Photo unavailable", headOnly)
        stream.input.use { input ->
            val disposition = contentDisposition(if (download) "attachment" else "inline", photo.name)
            writeHead(
                out, 200, photo.mimeType, stream.length.takeIf { it >= 0 },
                mapOf("Content-Disposition" to disposition), "private, max-age=3600",
            )
            if (!headOnly) input.copyTo(out, BUFFER)
            out.flush()
        }
    }

    private fun serveZip(idsParam: String, out: OutputStream, headOnly: Boolean) {
        val ids = idsParam.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct().take(MAX_ZIP_PHOTOS)
        val bucket = bucketId
        if (ids.isEmpty() || bucket == null) return sendText(out, 400, "No photos selected", headOnly)
        val photos = ids.mapNotNull { repository.findPhotoInBucket(it, bucket) }
        if (photos.isEmpty()) return sendText(out, 404, "None of the selected photos were found", headOnly)

        val zipName = safeFileBase(folderName) + "-" + photos.size + "-photos.zip"
        writeHead(
            out, 200, "application/zip", null,
            mapOf("Content-Disposition" to contentDisposition("attachment", zipName)), "no-store",
        )
        if (headOnly) {
            out.flush()
            return
        }
        val usedNames = HashSet<String>()
        ZipOutputStream(NonClosingOutputStream(out)).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION) // photos are already compressed
            for (photo in photos) {
                val stream = try { repository.openPhoto(photo) } catch (e: Exception) { null } ?: continue
                stream.input.use { input ->
                    val entry = ZipEntry(uniqueName(photo.name, usedNames)).apply { time = photo.dateAddedSec * 1000 }
                    zip.putNextEntry(entry)
                    input.copyTo(zip, BUFFER)
                    zip.closeEntry()
                }
            }
            zip.finish()
        }
        out.flush()
    }

    private fun resolvePhoto(idText: String): PhotoInfo? {
        val id = idText.trim('/').toLongOrNull() ?: return null
        val bucket = bucketId ?: return null
        return repository.findPhotoInBucket(id, bucket)
    }

    // ---------- HTTP helpers ----------

    private fun writeHead(
        out: OutputStream,
        status: Int,
        contentType: String,
        contentLength: Long?,
        extra: Map<String, String> = emptyMap(),
        cacheControl: String = "no-store",
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        if (contentLength != null) sb.append("Content-Length: ").append(contentLength).append("\r\n")
        sb.append("Cache-Control: ").append(cacheControl).append("\r\n")
        sb.append("X-Content-Type-Options: nosniff\r\n")
        sb.append("Connection: close\r\n")
        for ((key, value) in extra) sb.append(key).append(": ").append(value).append("\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun sendBytes(
        out: OutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
        headOnly: Boolean,
        cacheControl: String = "no-store",
    ) {
        writeHead(out, status, contentType, body.size.toLong(), emptyMap(), cacheControl)
        if (!headOnly) out.write(body)
        out.flush()
    }

    private fun sendJson(out: OutputStream, status: Int, json: JSONObject, headOnly: Boolean) =
        sendBytes(out, status, "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8), headOnly)

    private fun sendText(
        out: OutputStream,
        status: Int,
        text: String,
        headOnly: Boolean,
        extra: Map<String, String> = emptyMap(),
    ) {
        val body = text.toByteArray(Charsets.UTF_8)
        writeHead(out, status, "text/plain; charset=utf-8", body.size.toLong(), extra)
        if (!headOnly) out.write(body)
        out.flush()
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "OK"
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_LINE) throw IOException("Request line too long")
        }
        return sb.toString()
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val map = HashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            map[key] = value
        }
        return map
    }

    private fun decode(value: String): String =
        try { URLDecoder.decode(value, "UTF-8") } catch (e: Exception) { value }

    private fun contentDisposition(type: String, fileName: String): String {
        val ascii = fileName.replace(Regex("[^A-Za-z0-9._() -]"), "_")
        val encoded = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        return "${type}; filename=\"${ascii}\"; filename*=UTF-8''${encoded}"
    }

    private fun safeFileBase(name: String): String =
        name.replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifEmpty { "party-photos" }.take(60)

    private fun uniqueName(original: String, used: MutableSet<String>): String {
        val clean = original.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "photo.jpg" }
        if (used.add(clean.lowercase(Locale.US))) return clean
        val dot = clean.lastIndexOf('.')
        val base = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var i = 2
        while (true) {
            val candidate = "${base} (${i})${ext}"
            if (used.add(candidate.lowercase(Locale.US))) return candidate
            i++
        }
    }

    private fun closeQuietly(socket: Socket) {
        try { socket.close() } catch (_: IOException) { }
    }

    /** Lets ZipOutputStream finish without closing the socket stream underneath. */
    private class NonClosingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
        }

        override fun close() {
            flush()
        }
    }
}
