@file:OptIn(ExperimentalMaterial3Api::class)

package com.freddyja.partyphotoshare.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freddyja.partyphotoshare.data.FolderInfo
import com.freddyja.partyphotoshare.util.photoCountLabel

@Composable
fun FolderPickerScreen(
    hasPermission: Boolean,
    askedOnce: Boolean,
    folders: List<FolderInfo>,
    loading: Boolean,
    error: String?,
    currentBucketId: String?,
    pending: FolderInfo?,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onFolderTap: (FolderInfo) -> Unit,
    onConfirm: () -> Unit,
    onBack: (() -> Unit)?,
    onRefresh: () -> Unit,
) {
    BackHandler(enabled = onBack != null) { onBack?.invoke() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Choose a folder", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Guests will see photos from this folder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (hasPermission) {
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh folders")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (pending != null) ConfirmFolderCard(pending, onConfirm)
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                !hasPermission -> MessageState(
                    icon = Icons.Outlined.PhotoLibrary,
                    title = "Allow photo access",
                    body = "Party Photo Share needs to read your gallery so you can pick a folder to share. Photos stay on your phone and are only shared on your local Wi-Fi.",
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(onClick = onRequestPermission, shape = CircleShape) { Text("Allow photo access") }
                        if (askedOnce) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = onOpenSettings, shape = CircleShape) { Text("Open Settings") }
                        }
                    }
                }

                loading && folders.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                error != null && folders.isEmpty() -> MessageState(
                    icon = Icons.Filled.ErrorOutline,
                    title = "Couldn't load folders",
                    body = error,
                    modifier = Modifier.align(Alignment.Center),
                ) { Button(onClick = onRefresh, shape = CircleShape) { Text("Try again") } }

                folders.isEmpty() -> MessageState(
                    icon = Icons.Outlined.PhotoLibrary,
                    title = "No photos yet",
                    body = "Take some photos or add an event folder, then tap refresh.",
                    modifier = Modifier.align(Alignment.Center),
                ) { OutlinedButton(onClick = onRefresh, shape = CircleShape) { Text("Refresh") } }

                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        Text(
                            "GALLERY FOLDERS",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                        )
                    }
                    items(folders, key = { it.bucketId }) { folder ->
                        FolderRow(
                            folder = folder,
                            isPending = pending?.bucketId == folder.bucketId,
                            isCurrent = folder.bucketId == currentBucketId,
                            onClick = { onFolderTap(folder) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(folder: FolderInfo, isPending: Boolean, isCurrent: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isPending) colors.primaryContainer else colors.surfaceContainerLow,
        border = if (isPending) BorderStroke(2.dp, colors.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderCover(folder.coverUri, 56.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(folderIcon(folder.name), contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        folder.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(photoCountLabel(folder.count), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (isCurrent) {
                    Text("Currently shared folder", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
            }
            RadioButton(selected = isPending, onClick = onClick)
        }
    }
}

@Composable
private fun ConfirmFolderCard(folder: FolderInfo, onConfirm: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 12.dp,
        tonalElevation = 3.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FolderCover(folder.coverUri, 64.dp)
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
                    Text(photoCountLabel(folder.count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onConfirm,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Icon(Icons.Filled.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Confirm Folder", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
