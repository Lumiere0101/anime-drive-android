package com.lumiere.animedrive.ui

import android.app.Application
import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumiere.animedrive.AnimeDriveApp
import com.lumiere.animedrive.data.local.AnimeMetadataEntity
import com.lumiere.animedrive.data.local.DownloadStatus
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import com.lumiere.animedrive.data.local.SyncStatusEntity
import com.lumiere.animedrive.data.prefs.AppSettings
import com.lumiere.animedrive.data.prefs.OAuthCredentials
import com.lumiere.animedrive.data.remote.DriveAuthOutcome
import com.lumiere.animedrive.ui.model.EpisodeGrouper
import com.lumiere.animedrive.ui.model.EpisodeSortMode
import com.lumiere.animedrive.ui.model.GroupedEpisode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AnimeGroupUi(
    val animeSlug: String,
    val animeTitle: String,
    val episodes: List<GroupedEpisode>,
    val fileCount: Int,
    val metadata: AnimeMetadataEntity?,
    val offlineCount: Int,
) {
    val episodeCount: Int get() = episodes.size
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AnimeDriveApp
    private val repository = app.repository
    private val settingsRepository = app.settingsRepository
    val authManager = app.authManager

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val oauthCredentials: StateFlow<OAuthCredentials?> = authManager.oauthCredentialsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val allFiles: StateFlow<List<EpisodeFileEntity>> = repository.observeAllFiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val latestGroupedEpisodes: StateFlow<List<GroupedEpisode>> = combine(
        repository.observeLatest7Days(),
        repository.observeAnimeMetadata(),
    ) { files, metadataList ->
        val metaBySlug = metadataList.associateBy { it.animeSlug }
        EpisodeGrouper.groupEpisodes(
            files = files,
            metadataBySlug = metaBySlug,
            sortMode = EpisodeSortMode.LATEST_DESC,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val offlineFiles: StateFlow<List<EpisodeFileEntity>> = repository.observeOfflineFiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncStatus: StateFlow<SyncStatusEntity?> = repository.observeSyncStatus()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val libraryGroups: StateFlow<List<AnimeGroupUi>> = combine(
        repository.observeAllFiles(),
        repository.observeAnimeMetadata(),
    ) { files, metadataList ->
        val metaBySlug = metadataList.associateBy { it.animeSlug }
        files.groupBy { it.anime.trim().lowercase() }
            .values
            .map { groupFiles ->
                val representative = groupFiles.first()
                val slug = representative.animeSlug
                val title = representative.anime
                val meta = groupFiles.firstNotNullOfOrNull { metaBySlug[it.animeSlug] }
                val groupedEps = EpisodeGrouper.groupEpisodes(
                    files = groupFiles,
                    metadataBySlug = metaBySlug,
                    sortMode = EpisodeSortMode.EPISODE_DESC,
                )
                AnimeGroupUi(
                    animeSlug = slug,
                    animeTitle = title,
                    episodes = groupedEps,
                    fileCount = groupFiles.size,
                    metadata = meta,
                    offlineCount = groupFiles.count { it.downloadStatus == DownloadStatus.OFFLINE_READY },
                )
            }
            .sortedBy { it.animeTitle.lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isImportingOAuth = MutableStateFlow(false)
    val isImportingOAuth: StateFlow<Boolean> = _isImportingOAuth.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private val _authResolutionIntents = MutableSharedFlow<IntentSender>(extraBufferCapacity = 2)
    val authResolutionIntents = _authResolutionIntents.asSharedFlow()

    init {
        // Automatically backfill missing/expired posters for existing catalog items on startup
        viewModelScope.launch {
            runCatching { repository.backfillMissingMetadata(forceRetry = false) }
        }
    }

    fun syncCatalog() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            val result = repository.syncCatalogFromDrive()
            _isSyncing.value = false
            result.onSuccess { count ->
                _messages.tryEmit("Sync berhasil: $count file tersimpan di katalog offline")
                // Trigger background poster backfill for newly synced or previously failed titles
                viewModelScope.launch {
                    runCatching { repository.backfillMissingMetadata(forceRetry = true) }
                }
            }.onFailure { err ->
                _messages.tryEmit("Sync gagal: ${err.message ?: "Unknown error"}")
            }
        }
    }

    fun requestAnimeMetadata(animeSlug: String, animeTitle: String, forceRetry: Boolean = false) {
        viewModelScope.launch {
            repository.ensureAnimeMetadataCached(
                animeSlug = animeSlug,
                animeTitle = animeTitle,
                forceRetry = forceRetry,
            )
        }
    }

    fun startDownload(file: EpisodeFileEntity) {
        repository.enqueueDownload(file)
        _messages.tryEmit("Mulai download: ${file.anime} ${file.episodeLabel} [${file.resolution}]")
    }

    fun cancelDownload(file: EpisodeFileEntity) {
        repository.cancelDownload(file.id)
        _messages.tryEmit("Download dibatalkan: ${file.episodeLabel} [${file.resolution}]")
    }

    fun deleteLocalFile(file: EpisodeFileEntity) {
        viewModelScope.launch {
            repository.deleteLocalFile(file)
            _messages.tryEmit("File lokal dihapus: ${file.filename}")
        }
    }

    fun updateDriveSettings(folderName: String, folderIdOverride: String, manualAccessToken: String) {
        viewModelScope.launch {
            settingsRepository.updateDriveConfig(folderName, folderIdOverride, manualAccessToken)
            _messages.tryEmit("Konfigurasi Drive tersimpan")
        }
    }

    fun importOAuthAndSync(rawSnippet: String, onSuccessClearInput: () -> Unit) {
        if (_isImportingOAuth.value) return
        viewModelScope.launch {
            _isImportingOAuth.value = true
            val result = authManager.importOAuthConfig(rawSnippet)
            _isImportingOAuth.value = false
            result.onSuccess {
                onSuccessClearInput()
                _messages.tryEmit("OAuth Refresh Token tersimpan terenkripsi! Menguji sync Drive...")
                syncCatalog()
            }.onFailure { err ->
                _messages.tryEmit("Import gagal: ${err.message ?: "Format tidak dikenali"}")
            }
        }
    }

    fun clearImportedOAuth() {
        viewModelScope.launch {
            authManager.clearImportedOAuth()
            _messages.tryEmit("OAuth Refresh Token dihapus dari perangkat")
        }
    }

    fun startGoogleDriveAuthorization() {
        viewModelScope.launch {
            authManager.authorizeDrive()
                .onSuccess { outcome ->
                    when (outcome) {
                        is DriveAuthOutcome.Authorized -> {
                            _messages.tryEmit("Terhubung: ${outcome.accountLabel}")
                            syncCatalog()
                        }
                        is DriveAuthOutcome.NeedsResolution -> {
                            _authResolutionIntents.tryEmit(outcome.intentSender)
                        }
                    }
                }
                .onFailure { err ->
                    _messages.tryEmit("Google Authorization gagal: ${err.message ?: "Cek SHA-1 & Package Name"}")
                }
        }
    }

    fun handleGoogleAuthorizationResult(data: Intent?) {
        viewModelScope.launch {
            authManager.handleAuthorizationIntent(data)
                .onSuccess { label ->
                    _messages.tryEmit("Terhubung: $label")
                    syncCatalog()
                }
                .onFailure { err ->
                    _messages.tryEmit("Google Authorization gagal: ${err.message ?: "Cek SHA-1 & Test User"}")
                }
        }
    }

    fun notifyMessage(message: String) {
        _messages.tryEmit(message)
    }

    fun signOutGoogle() {
        viewModelScope.launch {
            authManager.signOut()
            _messages.tryEmit("Signed out dari Google Drive")
        }
    }
}
