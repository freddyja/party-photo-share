package com.freddyja.partyphotoshare.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.freddyja.partyphotoshare.data.FolderInfo
import com.freddyja.partyphotoshare.data.MediaRepository
import com.freddyja.partyphotoshare.net.LocalAddress
import com.freddyja.partyphotoshare.net.NetworkUtils
import com.freddyja.partyphotoshare.redirect.RedirectSettings
import com.freddyja.partyphotoshare.redirect.RedirectSettingsStore
import com.freddyja.partyphotoshare.redirect.RedirectSyncClient
import com.freddyja.partyphotoshare.redirect.RedirectSyncState
import com.freddyja.partyphotoshare.server.PhotoShareService
import com.freddyja.partyphotoshare.server.ShareState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = MediaRepository(application)
    private val prefs = application.getSharedPreferences("party_photo_share", Context.MODE_PRIVATE)
    private val redirectStore = RedirectSettingsStore(application)

    var folders by mutableStateOf<List<FolderInfo>>(emptyList())
        private set
    var loadingFolders by mutableStateOf(false)
        private set
    var folderError by mutableStateOf<String?>(null)
        private set
    var selectedFolder by mutableStateOf(restoreSelection())
        private set
    var pendingFolder by mutableStateOf<FolderInfo?>(null)
    var localAddress by mutableStateOf<LocalAddress?>(null)
        private set

    val shareState: StateFlow<ShareState> = PhotoShareService.state
    val syncState: StateFlow<RedirectSyncState> = RedirectSyncClient.state
    val relayState: StateFlow<com.freddyja.partyphotoshare.relay.RelayState> = com.freddyja.partyphotoshare.relay.RelayUploader.state

    var redirectSettings by mutableStateOf(redirectStore.load())
        private set

    fun saveRedirectSettings(redirectUrl: String, updateEndpoint: String, token: String) {
        redirectStore.save(redirectUrl, updateEndpoint, token)
        redirectSettings = redirectStore.load()
        PhotoShareService.requestResync()
    }

    fun setUseLocalQr(value: Boolean) {
        redirectStore.setUseLocalQr(value)
        redirectSettings = redirectStore.load()
    }

    fun refreshFolders() {
        viewModelScope.launch {
            loadingFolders = true
            try {
                val list = withContext(Dispatchers.IO) { repository.queryFolders() }
                folders = list
                folderError = null
                selectedFolder?.let { current ->
                    list.firstOrNull { it.bucketId == current.bucketId }?.let { updated ->
                        selectedFolder = updated
                        save(updated)
                    }
                }
                pendingFolder?.let { p -> pendingFolder = list.firstOrNull { it.bucketId == p.bucketId } }
            } catch (e: SecurityException) {
                folderError = "Photo access is needed to list your folders."
            } catch (e: Exception) {
                folderError = "Couldn't read your gallery: ${e.message}"
            } finally {
                loadingFolders = false
            }
        }
    }

    fun selectPending(folder: FolderInfo) {
        pendingFolder = folder
    }

    fun clearPending() {
        pendingFolder = null
    }

    /** Saves the tapped folder as the shared folder. Restarts sharing if it is live. */
    fun confirmPending(): Boolean {
        val folder = pendingFolder ?: return false
        selectedFolder = folder
        save(folder)
        pendingFolder = null
        if (shareState.value.running) startSharing()
        return true
    }

    fun refreshNetwork() {
        viewModelScope.launch {
            localAddress = withContext(Dispatchers.IO) { NetworkUtils.findLocalAddress() }
        }
    }

    fun startSharing() {
        val folder = selectedFolder ?: return
        PhotoShareService.start(getApplication(), folder.bucketId, folder.name)
    }

    fun stopSharing() {
        PhotoShareService.stop(getApplication())
    }

    private fun save(folder: FolderInfo) {
        prefs.edit()
            .putString(KEY_BUCKET, folder.bucketId)
            .putString(KEY_NAME, folder.name)
            .putInt(KEY_COUNT, folder.count)
            .putString(KEY_COVER, folder.coverUri?.toString())
            .apply()
    }

    private fun restoreSelection(): FolderInfo? {
        val id = prefs.getString(KEY_BUCKET, null) ?: return null
        return FolderInfo(
            bucketId = id,
            name = prefs.getString(KEY_NAME, null) ?: "Selected folder",
            count = prefs.getInt(KEY_COUNT, 0),
            coverUri = prefs.getString(KEY_COVER, null)?.let(Uri::parse),
            latestDateAddedSec = 0,
        )
    }

    private companion object {
        const val KEY_BUCKET = "bucket_id"
        const val KEY_NAME = "bucket_name"
        const val KEY_COUNT = "bucket_count"
        const val KEY_COVER = "bucket_cover"
    }
}
