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
import com.lumiere.animedrive.data.remote.AniListApiClient
import com.lumiere.animedrive.data.remote.DriveApiClient
import com.lumiere.animedrive.data.remote.GoogleDriveAuthManager
import com.lumiere.animedrive.data.remote.JikanApiClient
import com.lumiere.animedrive.data.remote.KitsuApiClient
import com.lumiere.animedrive.data.remote.TitleNormalizer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class AnimeRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val authManager: GoogleDriveAuthManager,
    private val driveApiClient: DriveApiClient,
    private val aniListApiClient: AniListApiClient,
    private val kitsuApiClient: KitsuApiClient,
    private val jikanApiClient: JikanApiClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    private val metadataMutex = Mutex()
    private var lastMetadataRequestMs = 0L
    private val failedAttemptCooldownMs = ConcurrentHashMap<String, Long>()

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
     * Fetch & cache anime poster/synopsis in Room DB using a 3-tier waterfall:
     * 1. AniList GraphQL (primary, high-res covers, respects 30 req/min cooldown)
     * 2. Kitsu API v2 (fast fuzzy matcher, strong coverage for symbols like ×/★ & seasonal arcs)
     * 3. Jikan API v4 (MAL fallback)
     * Never permanently caches null/empty or temporary presigned posterUrl so failures auto-retry.
     */
    suspend fun ensureAnimeMetadataCached(
        animeSlug: String,
        animeTitle: String,
        forceRetry: Boolean = false,
    ): Boolean {
        val cacheTtlMs = TimeUnit.DAYS.toMillis(14)
        val retryCooldownMs = TimeUnit.SECONDS.toMillis(30)
        val now = System.currentTimeMillis()

        fun isValidCached(meta: com.lumiere.animedrive.data.local.AnimeMetadataEntity?): Boolean {
            val url = meta?.posterUrl
            return meta != null &&
                !url.isNullOrBlank() &&
                !KitsuApiClient.isTemporaryPresignedUrl(url) &&
                (now - meta.fetchedAtEpochMs) < cacheTtlMs
        }

        val cached = database.animeMetadataDao().getBySlug(animeSlug)
        if (isValidCached(cached)) {
            return true
        }

        if (!forceRetry) {
            val lastFailed = failedAttemptCooldownMs[animeSlug] ?: 0L
            if ((now - lastFailed) < retryCooldownMs) {
                return false
            }
        }

        return metadataMutex.withLock {
            val lockedNow = System.currentTimeMillis()
            val rechecked = database.animeMetadataDao().getBySlug(animeSlug)
            if (rechecked != null &&
                !rechecked.posterUrl.isNullOrBlank() &&
                !KitsuApiClient.isTemporaryPresignedUrl(rechecked.posterUrl) &&
                (lockedNow - rechecked.fetchedAtEpochMs) < cacheTtlMs
            ) {
                return@withLock true
            }

            if (!forceRetry) {
                val lastFailed = failedAttemptCooldownMs[animeSlug] ?: 0L
                if ((lockedNow - lastFailed) < retryCooldownMs) {
                    return@withLock false
                }
            }

            val candidates = TitleNormalizer.buildSearchCandidates(animeTitle)
            if (candidates.isEmpty()) return@withLock false

            var resolvedPoster: String? = null
            var resolvedSynopsis: String? = null
            var resolvedScore: Double? = null
            var resolvedEpisodes: Int? = null

            // 1. Primary: AniList GraphQL API (top 2 most specific queries to conserve 30 req/min quota)
            if (!aniListApiClient.isCoolingDown()) {
                for (query in candidates.take(2)) {
                    if (aniListApiClient.isCoolingDown()) break
                    throttleMetadataRequest(minIntervalMs = 350L)
                    val aniList = aniListApiClient.searchTopAnime(query)
                    if (aniList != null && !aniList.posterUrl.isNullOrBlank()) {
                        resolvedPoster = aniList.posterUrl
                        resolvedSynopsis = aniList.synopsis
                        resolvedScore = aniList.score
                        resolvedEpisodes = aniList.episodesCount
                        break
                    }
                }
            }

            // 2. Secondary: Kitsu API v2 (fast, generous rate limit, handles ×/★ & Japanese arc titles)
            if (resolvedPoster.isNullOrBlank() && !kitsuApiClient.isCoolingDown()) {
                for (query in candidates) {
                    if (kitsuApiClient.isCoolingDown()) break
                    throttleMetadataRequest(minIntervalMs = 200L)
                    val kitsu = kitsuApiClient.searchTopAnime(query)
                    if (kitsu != null && !kitsu.posterUrl.isNullOrBlank()) {
                        resolvedPoster = kitsu.posterUrl
                        resolvedSynopsis = kitsu.synopsis
                        resolvedScore = kitsu.score
                        resolvedEpisodes = kitsu.episodesCount
                        break
                    }
                }
            }

            // 3. Tertiary fallback: Jikan API v4 (MAL)
            if (resolvedPoster.isNullOrBlank() && !jikanApiClient.isCoolingDown()) {
                for (query in candidates.take(3)) {
                    if (jikanApiClient.isCoolingDown()) break
                    throttleMetadataRequest(minIntervalMs = 450L)
                    val jikan = jikanApiClient.searchTopAnime(query)
                    val poster = jikan?.images?.webp?.largeImageUrl
                        ?: jikan?.images?.jpg?.largeImageUrl
                        ?: jikan?.images?.jpg?.imageUrl
                    if (!poster.isNullOrBlank()) {
                        resolvedPoster = poster
                        resolvedSynopsis = jikan?.synopsis
                        resolvedScore = jikan?.score
                        resolvedEpisodes = jikan?.episodes
                        break
                    }
                }
            }

            if (!resolvedPoster.isNullOrBlank()) {
                failedAttemptCooldownMs.remove(animeSlug)
                database.animeMetadataDao().upsert(
                    AnimeMetadataEntity(
                        animeSlug = animeSlug,
                        animeTitle = animeTitle,
                        posterUrl = resolvedPoster,
                        synopsis = resolvedSynopsis,
                        score = resolvedScore,
                        episodesCount = resolvedEpisodes,
                        fetchedAtEpochMs = System.currentTimeMillis(),
                    )
                )
                true
            } else {
                // Do NOT cache posterUrl = null permanently; allow retry after short cooldown
                failedAttemptCooldownMs[animeSlug] = System.currentTimeMillis()
                false
            }
        }
    }

    /**
     * Automatically backfills missing, expired, or invalid posters for all anime in the local catalog.
     */
    suspend fun backfillMissingMetadata(forceRetry: Boolean = false): Int {
        if (forceRetry) {
            failedAttemptCooldownMs.clear()
        }
        val cacheTtlMs = TimeUnit.DAYS.toMillis(14)
        val now = System.currentTimeMillis()

        val allFiles = database.episodeFileDao().getAllSnapshot()
        if (allFiles.isEmpty()) return 0

        val existingBySlug = database.animeMetadataDao().getAllSnapshot().associateBy { it.animeSlug }
        val distinctAnime = LinkedHashMap<String, String>()
        for (file in allFiles) {
            if (file.animeSlug.isNotBlank() && !distinctAnime.containsKey(file.animeSlug)) {
                distinctAnime[file.animeSlug] = file.anime
            }
        }

        var updatedCount = 0
        for ((slug, title) in distinctAnime) {
            val cached = existingBySlug[slug]
            val cachedUrl = cached?.posterUrl
            val needsFetch = cached == null ||
                cachedUrl.isNullOrBlank() ||
                KitsuApiClient.isTemporaryPresignedUrl(cachedUrl) ||
                (now - cached.fetchedAtEpochMs) >= cacheTtlMs
            if (needsFetch) {
                if (ensureAnimeMetadataCached(slug, title, forceRetry = forceRetry)) {
                    updatedCount++
                }
            }
        }
        return updatedCount
    }

    private suspend fun throttleMetadataRequest(minIntervalMs: Long) {
        val elapsed = System.currentTimeMillis() - lastMetadataRequestMs
        if (elapsed < minIntervalMs) {
            delay(minIntervalMs - elapsed)
        }
        lastMetadataRequestMs = System.currentTimeMillis()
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
