package com.freddyja.partyphotoshare.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.freddyja.partyphotoshare.ui.screens.FolderPickerScreen
import com.freddyja.partyphotoshare.ui.screens.HomeScreen
import com.freddyja.partyphotoshare.ui.screens.QrScreen

enum class Screen { PICKER, HOME, QR }

@Composable
fun AppRoot(vm: AppViewModel) {
    val context = LocalContext.current
    val share by vm.shareState.collectAsStateWithLifecycle()
    val sync by vm.syncState.collectAsStateWithLifecycle()
    val relay by vm.relayState.collectAsStateWithLifecycle()
    var hasPermission by remember { mutableStateOf(hasMediaPermission(context)) }
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    var screen by rememberSaveable {
        mutableStateOf(
            when {
                share.running -> Screen.QR
                vm.selectedFolder == null -> Screen.PICKER
                else -> Screen.HOME
            },
        )
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedOnce = true
        hasPermission = hasMediaPermission(context)
        if (hasPermission) vm.refreshFolders()
    }
    val requestPermissions: () -> Unit = { launcher.launch(requiredPermissions()) }

    LaunchedEffect(Unit) {
        if (!hasPermission) requestPermissions()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = hasMediaPermission(context)
        if (hasPermission) vm.refreshFolders()
        vm.refreshNetwork()
    }
    // Sharing stopped elsewhere (e.g. notification action): leave the QR screen.
    LaunchedEffect(share.running, share.starting, share.error) {
        if (screen == Screen.QR && !share.running && !share.starting && share.error == null) {
            screen = Screen.HOME
        }
    }

    when (screen) {
        Screen.PICKER -> FolderPickerScreen(
            hasPermission = hasPermission,
            askedOnce = askedOnce,
            folders = vm.folders,
            loading = vm.loadingFolders,
            error = vm.folderError,
            currentBucketId = vm.selectedFolder?.bucketId,
            pending = vm.pendingFolder,
            onRequestPermission = requestPermissions,
            onOpenSettings = { openAppSettings(context) },
            onFolderTap = vm::selectPending,
            onConfirm = { if (vm.confirmPending()) screen = Screen.HOME },
            onBack = if (vm.selectedFolder != null) {
                {
                    vm.clearPending()
                    screen = Screen.HOME
                }
            } else {
                null
            },
            onRefresh = vm::refreshFolders,
        )

        Screen.HOME -> {
            val folder = vm.selectedFolder
            if (folder == null) {
                LaunchedEffect(Unit) { screen = Screen.PICKER }
            } else {
                HomeScreen(
                    folder = folder,
                    address = vm.localAddress,
                    share = share,
                    onChangeFolder = { screen = Screen.PICKER },
                    onStartSharing = {
                        vm.startSharing()
                        screen = Screen.QR
                    },
                    onShowQr = { screen = Screen.QR },
                    onStopSharing = vm::stopSharing,
                    onRefreshNetwork = vm::refreshNetwork,
                    redirect = vm.redirectSettings,
                    onSaveRedirect = vm::saveRedirectSettings,
                )
            }
        }

        Screen.QR -> QrScreen(
            share = share,
            folderName = share.folderName ?: vm.selectedFolder?.name ?: "Party Photos",
            onStop = {
                vm.stopSharing()
                screen = Screen.HOME
            },
            onBack = { screen = Screen.HOME },
            onRetry = vm::startSharing,
            permanentUrl = vm.redirectSettings.redirectUrl,
            useLocalQr = vm.redirectSettings.useLocalQr,
            sync = sync,
            relayUrl = relay.galleryUrl,
            onToggleQr = { vm.setUseLocalQr(!vm.redirectSettings.useLocalQr) },
        )
    }
}

private fun mediaPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun requiredPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.POST_NOTIFICATIONS)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun hasMediaPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, mediaPermission()) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
