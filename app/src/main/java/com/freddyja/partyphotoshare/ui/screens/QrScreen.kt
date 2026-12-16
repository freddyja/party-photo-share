package com.freddyja.partyphotoshare.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCode2
import com.freddyja.partyphotoshare.redirect.RedirectSyncState
import com.freddyja.partyphotoshare.redirect.SyncStatus
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.freddyja.partyphotoshare.server.ShareState
import com.freddyja.partyphotoshare.ui.theme.PartyColors
import com.freddyja.partyphotoshare.util.QrCodeGenerator

@Composable
fun QrScreen(
    share: ShareState,
    folderName: String,
    onStop: () -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    permanentUrl: String,
    useLocalQr: Boolean,
    sync: RedirectSyncState,
    onToggleQr: () -> Unit,
    relayUrl: String? = null,
) {
    BackHandler(onBack = onBack)
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // Default: the permanent redirect link, so the QR never changes. Fallback: the local IP URL.
    // v003: when the HTTPS relay is live, the QR opens the secure gallery for this party.
    val url = if (useLocalQr) share.url else (relayUrl ?: permanentUrl)
    val qr = remember(url) { url?.let { QrCodeGenerator.render(it, 900).asImageBitmap() } }

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.weight(1f))
                StatusPill(share)
            }
            SyncPill(sync)
            Spacer(Modifier.height(8.dp))
            Text("Scan to join", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(folderName, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    qr != null && share.running -> Image(
                        bitmap = qr,
                        contentDescription = "QR code for ${url}",
                        filterQuality = FilterQuality.None,
                        modifier = Modifier
                            .sizeIn(maxWidth = 440.dp, maxHeight = 440.dp)
                            .aspectRatio(1f, matchHeightConstraintsFirst = true)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.White)
                            .padding(16.dp),
                    )
                    share.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.WifiOff, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(56.dp))
                        Spacer(Modifier.height(12.dp))
                        Text(share.error, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                    }
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Starting local server…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (url != null && share.running) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        url,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (useLocalQr) {
                        "Offline fallback: guests on this Wi-Fi or hotspot scan the local address"
                    } else if (relayUrl != null) {
                        "Secure gallery: works on any internet connection. Save to Photos on iPhone and Android"
                    } else if (sync.status == SyncStatus.SYNCED) {
                        "Same QR every party. Guests join your Wi-Fi or hotspot, then scan"
                    } else {
                        "Redirect not synced yet. If guests cannot connect, tap Use Local IP QR"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatChip(Icons.Filled.Photo, share.photoCount.toString(), if (share.photoCount == 1) "photo" else "photos")
                StatChip(Icons.Filled.People, share.guestCount.toString(), "connected")
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onToggleQr, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.QrCode2, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (useLocalQr) "Use Permanent QR" else "Use Local IP QR")
            }
            Spacer(Modifier.height(12.dp))
            if (!share.running && !share.starting && share.error != null) {
                OutlinedButton(onClick = onRetry, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("Try Again") }
                Spacer(Modifier.height(8.dp))
            }
            Button(
                onClick = onStop,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Stop Sharing", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun StatusPill(share: ShareState) {
    val (label, dot, container, content) = when {
        share.running && share.url != null ->
            listOf("Sharing live", PartyColors.Live, PartyColors.LiveContainer, PartyColors.OnLiveContainer)
        share.starting -> listOf("Starting…", Color(0xFFF9AB00), Color(0xFFFEF3D6), Color(0xFF5C4300))
        else -> listOf(
            "Not connected",
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    Surface(color = container as Color, shape = CircleShape) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dot as Color),
            )
            Spacer(Modifier.width(6.dp))
            Text(label as String, style = MaterialTheme.typography.labelLarge, color = content as Color)
        }
    }
}

@Composable
private fun SyncPill(sync: RedirectSyncState) {
    val synced = sync.status == SyncStatus.SYNCED
    val label = when (sync.status) {
        SyncStatus.SYNCED -> "Redirect synced \u00B7 " + (sync.hostPort ?: "")
        SyncStatus.PENDING -> "Sync pending\u2026"
        SyncStatus.NO_TOKEN -> "Sync pending \u00B7 add token in Settings"
        SyncStatus.ERROR -> "Sync pending \u00B7 " + (sync.message ?: "error")
        SyncStatus.OFFLINE, SyncStatus.OFF -> "Sync pending / offline"
    }
    val container = if (synced) PartyColors.LiveContainer else Color(0xFFFEF3D6)
    val content = if (synced) PartyColors.OnLiveContainer else Color(0xFF5C4300)
    val dot = if (synced) PartyColors.Live else Color(0xFFF9AB00)
    Surface(color = container, shape = CircleShape) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dot),
            )
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}

@Composable
private fun StatChip(icon: ImageVector, value: String, label: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
