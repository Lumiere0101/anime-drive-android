package com.lumiere.animedrive.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object DownloadStatus {
    const val ONLINE = "ONLINE"
    const val DOWNLOADING = "DOWNLOADING"
    const val OFFLINE_READY = "OFFLINE_READY"
    const val FAILED = "FAILED"
}

@Entity(
    tableName = "episode_files",
    indices = [
        Index(value = ["animeSlug"]),
        Index(value = ["downloadedAtEpochMs"]),
        Index(value = ["downloadStatus"]),
    ],
)
data class EpisodeFileEntity(
    @PrimaryKey val id: String, // "$episodeSlug|$resolution"
    val episodeSlug: String,
    val anime: String,
    val animeSlug: String,
    val episodeNum: Double?,
    val episodeLabel: String,
    val folder: String,
    val resolution: String,
    val filename: String,
    val container: String,
    val pdId: String?,
    val sizeBytes: Long,
    val downloadedAtIso: String?,
    val downloadedAtEpochMs: Long,
    val driveFileId: String?,
    val downloadStatus: String = DownloadStatus.ONLINE,
    val downloadedBytes: Long = 0L,
    val localPath: String? = null,
    val errorMessage: String? = null,
) {
    val progressPercent: Int
        get() = when {
            downloadStatus == DownloadStatus.OFFLINE_READY -> 100
            sizeBytes <= 0L -> 0
            else -> ((downloadedBytes * 100L) / sizeBytes).toInt().coerceIn(0, 99)
        }
}

@Entity(tableName = "anime_metadata")
data class AnimeMetadataEntity(
    @PrimaryKey val animeSlug: String,
    val animeTitle: String,
    val posterUrl: String?,
    val synopsis: String?,
    val score: Double?,
    val episodesCount: Int?,
    val fetchedAtEpochMs: Long,
)

@Entity(tableName = "sync_status")
data class SyncStatusEntity(
    @PrimaryKey val id: Int = 1,
    val startedAt: String?,
    val finishedAt: String?,
    val activeBaseUrl: String?,
    val domainSource: String?,
    val driveTotalBytes: Long?,
    val driveUsedBytes: Long?,
    val driveFreeBytes: Long?,
    val episodesSeen: Int,
    val episodesSkipped: Int,
    val filesUploaded: Int,
    val filesFailed: Int,
    val stoppedByLowDriveSpace: Boolean,
    val stoppedByRateLimit: Boolean,
    val stoppedByTimeBudget: Boolean,
    val warnings: String, // newline-separated
    val errors: String, // newline-separated
    val syncedAtEpochMs: Long,
)
