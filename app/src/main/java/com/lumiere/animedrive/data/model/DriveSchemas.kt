package com.lumiere.animedrive.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DownloadHistoryDto(
    @SerialName("schema_version") val schemaVersion: Int = 2,
    @SerialName("active_base_url") val activeBaseUrl: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    val episodes: Map<String, EpisodeRecordDto> = emptyMap(),
    @SerialName("seen_pd_ids") val seenPdIds: Map<String, String> = emptyMap(),
)

@Serializable
data class EpisodeRecordDto(
    val anime: String = "Unknown",
    @SerialName("anime_slug") val animeSlug: String = "",
    @SerialName("episode_num") val episodeNum: Double? = null,
    @SerialName("episode_label") val episodeLabel: String = "Episode 00",
    val folder: String = "",
    @SerialName("source_url") val sourceUrl: String? = null,
    val status: String = "partial",
    val files: Map<String, EpisodeFileDto> = emptyMap(),
    @SerialName("check_attempts") val checkAttempts: Int = 0,
    @SerialName("last_checked_at") val lastCheckedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
)

@Serializable
data class EpisodeFileDto(
    val filename: String = "",
    val container: String = "mkv",
    @SerialName("pd_id") val pdId: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
    @SerialName("downloaded_at") val downloadedAt: String? = null,
    @SerialName("drive_file_id") val driveFileId: String? = null,
)

@Serializable
data class DriveQuotaDto(
    val total: Long? = null,
    val used: Long? = null,
    val free: Long? = null,
    val trashed: Long? = null,
)

@Serializable
data class LastRunDto(
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("finished_at") val finishedAt: String? = null,
    @SerialName("dry_run") val dryRun: Boolean = false,
    @SerialName("active_base_url") val activeBaseUrl: String? = null,
    @SerialName("domain_source") val domainSource: String? = null,
    @SerialName("drive_quota") val driveQuota: DriveQuotaDto? = null,
    @SerialName("episodes_seen") val episodesSeen: Int = 0,
    @SerialName("episodes_skipped") val episodesSkipped: Int = 0,
    @SerialName("files_uploaded") val filesUploaded: Int = 0,
    @SerialName("files_failed") val filesFailed: Int = 0,
    @SerialName("rate_limit_hits") val rateLimitHits: Int = 0,
    @SerialName("stopped_by_time_budget") val stoppedByTimeBudget: Boolean = false,
    @SerialName("stopped_by_file_limit") val stoppedByFileLimit: Boolean = false,
    @SerialName("stopped_by_low_drive_space") val stoppedByLowDriveSpace: Boolean = false,
    @SerialName("stopped_by_rate_limit") val stoppedByRateLimit: Boolean = false,
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
)

@Serializable
data class DriveFileListDto(
    val files: List<DriveFileItemDto> = emptyList(),
)

@Serializable
data class DriveFileItemDto(
    val id: String = "",
    val name: String = "",
    val mimeType: String? = null,
    val size: String? = null,
)

@Serializable
data class JikanSearchResponseDto(
    val data: List<JikanAnimeDto> = emptyList(),
)

@Serializable
data class JikanAnimeDto(
    @SerialName("mal_id") val malId: Int = 0,
    val title: String = "",
    val synopsis: String? = null,
    val score: Double? = null,
    val episodes: Int? = null,
    val images: JikanImagesDto? = null,
)

@Serializable
data class JikanImagesDto(
    val jpg: JikanImageUrlDto? = null,
    val webp: JikanImageUrlDto? = null,
)

@Serializable
data class JikanImageUrlDto(
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("large_image_url") val largeImageUrl: String? = null,
)
