@file:OptIn(ExperimentalMaterial3Api::class)

package com.freddyja.partyphotoshare.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.freddyja.partyphotoshare.redirect.RedirectSettings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freddyja.partyphotoshare.data.FolderInfo
import com.freddyja.partyphotoshare.net.LocalAddress
import com.freddyja.partyphotoshare.net.NetworkKind
import com.freddyja.partyphotoshare.server.PhotoShareServer
import com.freddyja.partyphotoshare.server.ShareState
import com.freddyja.partyphotoshare.util.photoCountLabel
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    folder: FolderInfo,
    address: LocalAddress?,
    share: ShareState,
    onChangeFolder: () -> Unit,
    onStartSharing: () -> Unit,
    onShowQr: () -> Unit,
    onStopSharing: () -> Unit,
    onRefreshNetwork: () -> Unit,
    redirect: RedirectSettings,
    onSaveRedirect: (String, String, String) -> Unit,
) {
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        RedirectSettingsDialog(
            current = redirect,
            onDismiss = { showSettings = false },
            onSave = onSaveRedirect,
        )
    }
    // Keep Wi-Fi / hotspot status fresh while this screen is open.
    LaunchedEffect(Unit) {
        while (true) {
            delay(3_000)
            onRefreshNetwork()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Party Photo Share") },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Redirect settings")
                    }
                    AssistChip(
                        onClick = onRefreshNetwork,
                        label = { Text(address?.kind?.label ?: "No Wi-Fi") },
                        leadingIcon = { Icon(networkIcon(address), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SelectedFolderCard(folder, onChangeFolder)
            NetworkStatusCard(address)
            RedirectInfoCard(redirect) { showSettings = true }
            if (share.running) {
                Button(
                    onClick = onShowQr,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                ) {
                    Icon(Icons.Filled.QrCode2, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Sharing live · Show QR Code", style = MaterialTheme.typography.titleMedium)
                }
                OutlinedButton(onClick = onStopSharing, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                    Text("Stop Sharing")
                }
            } else {
                Button(
                    onClick = onStartSharing,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                ) {
                    Icon(Icons.Filled.Wifi, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Start Sharing", style = MaterialTheme.typography.titleMedium)
                }
            }
            Text(
                "Runs locally on your phone · Same Wi-Fi network",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            HowItWorksCard()
        }
    }
}

@Composable
private fun SelectedFolderCard(folder: FolderInfo, onChangeFolder: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderCover(folder.coverUri, 72.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("SELECTED FOLDER", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    folder.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(folderIcon(folder.name), contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text(photoCountLabel(folder.count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedButton(onClick = onChangeFolder, shape = CircleShape) { Text("Change") }
        }
    }
}

@Composable
private fun NetworkStatusCard(address: LocalAddress?) {
    val (title, body) = when {
        address == null -> "No Wi-Fi or hotspot" to "Connect to Wi-Fi or turn on your hotspot so guests can join."
        address.kind == NetworkKind.HOTSPOT -> "Hotspot is on" to "Guests join your hotspot, then open ${PhotoShareServer.rootUrl(address.ip)}"
        address.kind == NetworkKind.WIFI -> "Connected to Wi-Fi" to "Guests on this Wi-Fi open ${PhotoShareServer.rootUrl(address.ip)}"
        else -> "Local network" to "Guests open ${PhotoShareServer.rootUrl(address.ip)}"
    }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (address == null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(networkIcon(address), contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun RedirectInfoCard(redirect: RedirectSettings, onOpenSettings: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Permanent QR link", style = MaterialTheme.typography.titleMedium)
                Text(redirect.redirectUrl, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (redirect.hasToken) "Auto-sync is on" else "Add your sync token to turn on auto-sync",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (redirect.hasToken) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            OutlinedButton(onClick = onOpenSettings, shape = CircleShape) { Text("Settings") }
        }
    }
}

@Composable
private fun HowItWorksCard() {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("How it works", style = MaterialTheme.typography.titleMedium)
            Step("1", "Tap Start Sharing to show the QR code.")
            Step("2", "Guests on your Wi-Fi or hotspot scan it. The same QR works every party.")
            Step("3", "They see new photos live, tap their favorites, and download them.")
        }
    }
}

@Composable
private fun Step(number: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(number, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun networkIcon(address: LocalAddress?): ImageVector = when (address?.kind) {
    null -> Icons.Filled.WifiOff
    NetworkKind.HOTSPOT -> Icons.Filled.WifiTethering
    else -> Icons.Filled.Wifi
}
