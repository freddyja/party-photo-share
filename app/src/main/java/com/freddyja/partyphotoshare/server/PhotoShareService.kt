package com.freddyja.partyphotoshare.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.freddyja.partyphotoshare.redirect.RedirectSettingsStore
import com.freddyja.partyphotoshare.redirect.RedirectSyncClient
import com.freddyja.partyphotoshare.redirect.RedirectSyncState
import com.freddyja.partyphotoshare.redirect.SyncStatus
import com.freddyja.partyphotoshare.relay.RelayStatus
import com.freddyja.partyphotoshare.relay.RelayStore
import com.freddyja.partyphotoshare.relay.RelayUploader
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.freddyja.partyphotoshare.MainActivity
import com.freddyja.partyphotoshare.R
import com.freddyja.partyphotoshare.data.MediaRepository
import com.freddyja.partyphotoshare.net.LocalAddress
import com.freddyja.partyphotoshare.net.NetworkUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.BindException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

data class ShareState(
    val running: Boolean = false,
    val starting: Boolean = false,
    val url: String? = null,
    val address: LocalAddress? = null,
    val folderName: String? = null,
    val photoCount: Int = 0,
    val guestCount: Int = 0,
    val error: String? = null,
)

/** Foreground service that keeps PhotoShareServer running while Freddy is sharing. */
class PhotoShareService : Service() {
    companion object {
        private const val TAG = "PhotoShareService"
        const val ACTION_START = "com.freddyja.partyphotoshare.action.START"
        const val ACTION_STOP = "com.freddyja.partyphotoshare.action.STOP"
        const val EXTRA_BUCKET_ID = "bucket_id"
        const val EXTRA_FOLDER_NAME = "folder_name"
        private const val CHANNEL_ID = "photo_share"
        private const val NOTIFICATION_ID = 8080
        private const val NO_NETWORK =
            "No Wi-Fi or hotspot connection found. Connect to Wi-Fi or turn on your hotspot."

        private val _state = MutableStateFlow(ShareState())
        val state: StateFlow<ShareState> = _state.asStateFlow()

        fun start(context: Context, bucketId: String, folderName: String) {
            _state.update { it.copy(starting = true, error = null, folderName = folderName) }
            val intent = Intent(context, PhotoShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_BUCKET_ID, bucketId)
                .putExtra(EXTRA_FOLDER_NAME, folderName)
            ContextCompat.startForegroundService(context, intent)
        }

        private const val RETRY_MS = 15_000L
        private const val HEARTBEAT_MS = 5 * 60_000L

        @Volatile
        private var resyncRequested = false

        /** Ask the running service to re-publish the redirect target (e.g. after settings changed). */
        fun requestResync() {
            resyncRequested = true
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PhotoShareService::class.java))
        }
    }

    private lateinit var repository: MediaRepository
    private var server: PhotoShareServer? = null
    private var ticker: ScheduledExecutorService? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var syncClient: RedirectSyncClient? = null
    private var syncExecutor: ExecutorService? = null
    private val syncInFlight = AtomicBoolean(false)
    private var lastAttemptKey: String? = null
    private var lastAttemptMs = 0L
    @Volatile
    private var lastSuccessMs = 0L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var relay: RelayUploader? = null
    /** Set when update.php refuses an https target (v001 redirect accepts only http://<LAN IP>/). */
    @Volatile
    private var relayRedirectRejected = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repository = MediaRepository(this)
        syncClient = RedirectSyncClient(RedirectSettingsStore(this))
        syncExecutor = Executors.newSingleThreadExecutor()
        relay = RelayUploader(repository, RelayStore(this), RedirectSettingsStore(this))
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val folderName = intent?.getStringExtra(EXTRA_FOLDER_NAME) ?: "Party Photos"
        // Must be called promptly after startForegroundService().
        startInForeground(buildNotification(folderName, null, 0))

        val bucketId = intent?.getStringExtra(EXTRA_BUCKET_ID)
        if (bucketId == null) {
            fail("No folder selected.")
            return START_NOT_STICKY
        }
        val srv = server ?: PhotoShareServer(this, repository).also { server = it }
        // Switching folders while live just repoints the running server: the next
        // /api/photos poll serves the new folder and guests reset to it automatically.
        srv.folderName = folderName
        srv.bucketId = bucketId
        try {
            srv.start()
        } catch (e: BindException) {
            fail("Port ${PhotoShareServer.DEFAULT_PORT} is already in use. Close other sharing apps and try again.")
            return START_NOT_STICKY
        } catch (e: Exception) {
            fail("Couldn't start the local server: ${e.message}")
            return START_NOT_STICKY
        }
        acquireLocks()
        relay?.start()
        _state.update { it.copy(running = true, starting = false, folderName = folderName, error = null) }
        // Start Sharing tapped or folder switched: always publish the target again.
        lastAttemptKey = null
        refreshStatus(force = true)
        startTicker()
        registerNetworkCallback()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val wasRunning = _state.value.running
        unregisterNetworkCallback()
        ticker?.shutdownNow()
        ticker = null
        val client = syncClient
        val exec = syncExecutor
        if (wasRunning && client != null && exec != null) {
            try {
                exec.execute { client.clearTarget() }
            } catch (_: Exception) {
            }
        }
        exec?.shutdown()
        syncExecutor = null
        relay?.stop()
        relay = null
        RedirectSyncClient.publish(RedirectSyncState())
        server?.stop()
        server = null
        releaseLocks()
        val last = _state.value
        _state.value = ShareState(error = if (last.running) null else last.error)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun fail(message: String) {
        Log.w(TAG, message)
        _state.value = ShareState(error = message)
        stopSelf()
    }

    private fun startTicker() {
        if (ticker != null) return
        ticker = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({
                try {
                    refreshStatus(force = false)
                } catch (t: Throwable) {
                    Log.w(TAG, "status refresh failed", t)
                }
            }, 2, 2, TimeUnit.SECONDS)
        }
    }

    /** Updates IP (networks can change mid-party), photo count and guest count. */
    private fun refreshStatus(force: Boolean) {
        val srv = server ?: return
        val bucket = srv.bucketId ?: return
        val address = NetworkUtils.findLocalAddress()
        val count = try { repository.countPhotos(bucket) } catch (e: Exception) { 0 }
        val guests = srv.activeGuestCount()
        val url = address?.let { PhotoShareServer.rootUrl(it.ip) }
        val previous = _state.value
        if (!previous.running) return
        val next = previous.copy(
            address = address,
            url = url,
            photoCount = count,
            guestCount = guests,
            error = if (address == null) NO_NETWORK else null,
        )
        if (force || next != previous) {
            _state.value = next
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification(srv.folderName, url, guests))
        }
        if (address != null) relay?.tick(bucket, srv.folderName)
        maybeSyncRedirect(url, srv.folderName, force)
    }

    /**
     * Publishes "http://<ip>:8080/" + folder name to the permanent redirect when sharing starts,
     * the folder changes, the local IP changes, a retry/heartbeat is due, or settings changed.
     */
    @Synchronized
    private fun maybeSyncRedirect(url: String?, folderName: String, force: Boolean) {
        val client = syncClient ?: return
        val exec = syncExecutor ?: return
        if (url == null) {
            RedirectSyncClient.publish(RedirectSyncState(SyncStatus.OFFLINE, null, "No local network"))
            return
        }
        if (!RedirectSettingsStore(this).load().hasToken) {
            RedirectSyncClient.publish(RedirectSyncState(SyncStatus.NO_TOKEN, RedirectSyncClient.hostPortOf(url)))
            return
        }
        // Prefer the HTTPS relay gallery for the permanent link; the local URL stays the offline fallback.
        val relayUrl = RelayUploader.state.value
            .takeIf { it.status == RelayStatus.LIVE && !relayRedirectRejected }?.galleryUrl
        val target = relayUrl ?: url
        val now = SystemClock.elapsedRealtime()
        val key = target + "|" + folderName
        val changed = key != lastAttemptKey
        val retryDue = RedirectSyncClient.state.value.status != SyncStatus.SYNCED && now - lastAttemptMs > RETRY_MS
        val heartbeatDue = now - lastSuccessMs > HEARTBEAT_MS
        if (!(force || changed || resyncRequested || retryDue || heartbeatDue)) return
        if (!syncInFlight.compareAndSet(false, true)) return
        lastAttemptKey = key
        lastAttemptMs = now
        resyncRequested = false
        if (changed) {
            RedirectSyncClient.publish(RedirectSyncState(SyncStatus.PENDING, RedirectSyncClient.hostPortOf(url)))
        }
        try {
            exec.execute {
                try {
                    var result = client.syncTarget(target, folderName)
                    if (target == relayUrl && result.status == SyncStatus.ERROR && result.message == "Server rejected address") {
                        // Live update.php only stores http://<LAN IP>/ targets: keep the local URL there.
                        relayRedirectRejected = true
                        lastAttemptKey = url + "|" + folderName
                        result = client.syncTarget(url, folderName)
                    }
                    if (result.status == SyncStatus.SYNCED) lastSuccessMs = SystemClock.elapsedRealtime()
                    RedirectSyncClient.publish(result)
                } catch (t: Throwable) {
                    Log.w(TAG, "redirect sync failed", t)
                    RedirectSyncClient.publish(RedirectSyncState(SyncStatus.ERROR, null, "Sync failed"))
                } finally {
                    syncInFlight.set(false)
                }
            }
        } catch (e: Exception) {
            syncInFlight.set(false)
        }
    }

    /** Wakes the status check as soon as Wi-Fi/hotspot networks change (the 2s ticker is the safety net). */
    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = kick()
            override fun onLost(network: Network) = kick()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = kick()
        }
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), cb)
            networkCallback = cb
        } catch (e: Exception) {
            Log.w(TAG, "network callback unavailable", e)
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    private fun kick() {
        try {
            ticker?.execute {
                try {
                    refreshStatus(force = false)
                } catch (t: Throwable) {
                    Log.w(TAG, "status refresh failed", t)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Photo sharing", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shows while your party photos are being shared on Wi-Fi"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(folderName: String, url: String?, guests: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, PhotoShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (url != null) {
            "${url} · ${guests} guest${if (guests == 1) "" else "s"} connected"
        } else {
            "Waiting for Wi-Fi or hotspot"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_share)
            .setContentTitle("Sharing \"${folderName}\"")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop sharing", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PartyPhotoShare:server").apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L)
                }
            }
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "PartyPhotoShare:server").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't acquire locks", e)
        }
    }

    private fun releaseLocks() {
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) { }
        try { wifiLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) { }
        wakeLock = null
        wifiLock = null
    }
}
