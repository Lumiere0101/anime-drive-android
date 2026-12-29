package com.lumiere.animedrive.data.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.lumiere.animedrive.data.download.EpisodeDownloadWorker
import com.lumiere.animedrive.data.local.AnimeMetadataEntity
import com.lumiere.animedrive.data.local.AppDatabase
import com.lumiere.animedrive.data.local.DownloadStatus
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import com.lumiere.animedrive.data.local.SyncStatusEntity
import com.lumiere.animedrive.data.model.DownloadHistoryDto
import com.lumiere.animedrive.data.model.LastRunDto
import com.lumiere.animedrive.data.prefs.SettingsRepository
import com.lumiere.animedrive.data.remote.DriveApiClient
import com.lumiere.animedrive.data.remote.GoogleDriveAuthManager
import com.lumiere.animedrive.data.remote.JikanApiClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

class AnimeRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val authManager: GoogleDriveAuthManager,
    private val driveApiClient: DriveApiClient,
    private val jikanApiClient: JikanApiClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    private val jikanMutex = Mutex()
    private var lastJikanRequestMs = 0L

    fun observeAllFiles(): Flow<List<EpisodeFileEntity>> = database.episodeFileDao().observeAll()

    fun observeLatest7Days(): Flow<List<EpisodeFileEntity>> {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
        return database.episodeFileDao().observeLatestSince(cutoff)
    }

    fun observeOfflineFiles(): Flow<List<EpisodeFileEntity>> = database.episodeFileDao().observeOfflineFiles()

    fun observeAnimeMetadata(): Flow<List<AnimeMetadataEntity>> = database.animeMetadataDao().observeAll()

    fun observeSyncStatus(): Flow<SyncStatusEntity?> = database.syncStatusDao().observeStatus()

    suspend fun resolveRootFolderId(): String {
        val settings = settingsRepository.getSettings()
        if (settings.driveFolderIdOverride.isNotBlank()) {
            return settings.driveFolderIdOverride
        }
        val tokenProvider: suspend (Boolean) -> String = { force ->
            authManager.getValidAccessToken(forceRefresh = force)
        }
        val folder = driveApiClient.findFolderByName(tokenProvider, settings.driveFolderName)
            ?: throw IllegalStateException(
                "Folder '${settings.driveFolderName}' tidak ditemukan di Google Drive akun ini."
            )
        return folder.id
    }

    suspend fun syncCatalogFromDrive(): Result<Int> = runCatching {
        val tokenProvider: suspend (Boolean) -> String = { force ->
            authManager.getValidAccessToken(forceRefresh = force)
        }
        val rootFolderId = resolveRootFolderId()
        val metaFolder = driveApiClient.findFolderByName(tokenProvider, "_meta", rootFolderId)
            ?: throw IllegalStateException("Subfolder '_meta' tidak ditemukan di dalam folder Drive.")

        val historyFile = driveApiClient.findFileByName(tokenProvider, "download_history.json", metaFolder.id)
            ?: throw IllegalStateException("File '_meta/download_history.json' tidak ditemukan.")

        val rawHistory = driveApiClient.readFileText(tokenProvider, historyFile.id)
        val historyDto = json.decodeFromString<DownloadHistoryDto>(rawHistory)

        val existingMap = database.episodeFileDao().getAllSnapshot().associateBy { it.id }
        val mergedEntities = buildEpisodeEntities(historyDto, existingMap)
        database.episodeFileDao().upsertAll(mergedEntities)

        // Read _meta/last_run.json if present
        val lastRunFile = driveApiClient.findFileByName(tokenProvider, "last_run.json", metaFolder.id)
        if (lastRunFile != null) {
            val rawLastRun = driveApiClient.readFileText(tokenProvider, lastRunFile.id)
            val lastRun = json.decodeFromString<LastRunDto>(rawLastRun)
            database.syncStatusDao().upsert(
                SyncStatusEntity(
                    id = 1,
                    startedAt = lastRun.startedAt,
                    finishedAt = lastRun.finishedAt,
                    activeBaseUrl = lastRun.activeBaseUrl ?: historyDto.activeBaseUrl,
                    domainSource = lastRun.domainSource,
                    driveTotalBytes = lastRun.driveQuota?.total,
                    driveUsedBytes = lastRun.driveQuota?.used,
                    driveFreeBytes = lastRun.driveQuota?.free,
                    episodesSeen = lastRun.episodesSeen,
                    episodesSkipped = lastRun.episodesSkipped,
                    filesUploaded = lastRun.filesUploaded,
                    filesFailed = lastRun.filesFailed,
                    stoppedByLowDriveSpace = lastRun.stoppedByLowDriveSpace,
                    stoppedByRateLimit = lastRun.stoppedByRateLimit,
                    stoppedByTimeBudget = lastRun.stoppedByTimeBudget,
                    warnings = lastRun.warnings.joinToString("\n"),
                    errors = lastRun.errors.joinToString("\n"),
                    syncedAtEpochMs = System.currentTimeMillis(),
                )
            )
        }

        mergedEntities.size
    }

    /**
     * Fetch & cache Jikan poster/synopsis in Room DB with polite throttling (450ms)
     * so Jikan's 3 req/sec rate limit is respected.
     */
    suspend fun ensureAnimeMetadataCached(animeSlug: String, animeTitle: String) {
        val cached = database.animeMetadataDao().getBySlug(animeSlug)
        val cacheTtlMs = TimeUnit.DAYS.toMillis(14)
        if (cached != null && (System.currentTimeMillis() - cached.fetchedAtEpochMs) < cacheTtlMs) {
            return
        }

        jikanMutex.withLock {
            // Double-check after acquiring lock
            val rechecked = database.animeMetadataDao().getBySlug(animeSlug)
            if (rechecked != null && (System.currentTimeMillis() - rechecked.fetchedAtEpochMs) < cacheTtlMs) {
                return
            }

            val elapsed = System.currentTimeMillis() - lastJikanRequestMs
            if (elapsed < 450L) {
                delay(450L - elapsed)
            }
            lastJikanRequestMs = System.currentTimeMillis()

            val result = jikanApiClient.searchTopAnime(animeTitle)
            if (result != null) {
                database.animeMetadataDao().upsert(
                    AnimeMetadataEntity(
                        animeSlug = animeSlug,
                        animeTitle = animeTitle,
                        posterUrl = result.images?.webp?.largeImageUrl
                            ?: result.images?.jpg?.largeImageUrl
                            ?: result.images?.jpg?.imageUrl,
                        synopsis = result.synopsis,
                        score = result.score,
                        episodesCount = result.episodes,
                        fetchedAtEpochMs = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

    fun enqueueDownload(episodeFile: EpisodeFileEntity) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<EpisodeDownloadWorker>()
            .setInputData(workDataOf(EpisodeDownloadWorker.KEY_EPISODE_FILE_ID to episodeFile.id))
            .setConstraints(constraints)
            .addTag(episodeFile.id)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            EpisodeDownloadWorker.uniqueWorkName(episodeFile.id),
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun cancelDownload(episodeFileId: String) {
        WorkManager.getInstance(context)
            .cancelUniqueWork(EpisodeDownloadWorker.uniqueWorkName(episodeFileId))
    }

    suspend fun deleteLocalFile(episodeFile: EpisodeFileEntity) {
        episodeFile.localPath?.let { path ->
            val file = File(path)
            if (file.exists()) file.delete()
            val part = File("$path.part")
            if (part.exists()) part.delete()
        }
        database.episodeFileDao().markOnlineOnly(episodeFile.id)
    }

    companion object {
        fun buildEpisodeEntities(
            history: DownloadHistoryDto,
            existingById: Map<String, EpisodeFileEntity>,
        ): List<EpisodeFileEntity> {
            val result = mutableListOf<EpisodeFileEntity>()
            for ((episodeSlug, ep) in history.episodes) {
                val safeAnimeSlug = ep.animeSlug.ifBlank { episodeSlug }
                for ((resolution, fileDto) in ep.files) {
                    val id = "$episodeSlug|$resolution"
                    val prev = existingById[id]
                    val localExists = prev?.localPath?.let { File(it).exists() } == true
                    val status = when {
                        localExists && prev?.downloadStatus == DownloadStatus.OFFLINE_READY -> DownloadStatus.OFFLINE_READY
                        prev?.downloadStatus == DownloadStatus.DOWNLOADING -> DownloadStatus.DOWNLOADING
                        else -> DownloadStatus.ONLINE
                    }
                    val iso = fileDto.downloadedAt ?: ep.completedAt ?: ep.lastCheckedAt
                    val epochMs = parseIsoToEpochMs(iso)

                    result += EpisodeFileEntity(
                        id = id,
                        episodeSlug = episodeSlug,
                        anime = ep.anime,
                        animeSlug = safeAnimeSlug,
                        episodeNum = ep.episodeNum,
                        episodeLabel = ep.episodeLabel,
                        folder = ep.folder,
                        resolution = resolution,
                        filename = fileDto.filename,
                        container = fileDto.container.lowercase(),
                        pdId = fileDto.pdId,
                        sizeBytes = fileDto.sizeBytes,
                        downloadedAtIso = iso,
                        downloadedAtEpochMs = epochMs,
                        driveFileId = fileDto.driveFileId ?: prev?.driveFileId,
                        downloadStatus = status,
                        downloadedBytes = if (localExists) prev?.downloadedBytes ?: fileDto.sizeBytes else 0L,
                        localPath = if (localExists) prev?.localPath else null,
                        errorMessage = null,
                    )
                }
            }
            return result
        }

        fun parseIsoToEpochMs(iso: String?): Long {
            if (iso.isNullOrBlank()) return 0L
            return runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
                .recoverCatching { Instant.parse(iso).toEpochMilli() }
                .getOrDefault(0L)
        }
    }
}
