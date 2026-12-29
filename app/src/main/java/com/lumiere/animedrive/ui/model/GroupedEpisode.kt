package com.lumiere.animedrive.ui.model

import com.lumiere.animedrive.data.local.AnimeMetadataEntity
import com.lumiere.animedrive.data.local.DownloadStatus
import com.lumiere.animedrive.data.local.EpisodeFileEntity

data class GroupedEpisode(
    val groupKey: String,
    val animeSlug: String,
    val animeTitle: String,
    val episodeNum: Double?,
    val episodeLabel: String,
    val latestDownloadedAtEpochMs: Long,
    val latestDownloadedAtIso: String?,
    val files: List<EpisodeFileEntity>,
    val posterUrl: String? = null,
) {
    val hasDuplicateResolutions: Boolean
        get() = files.map { it.resolution.lowercase() }.distinct().size < files.size

    val offlineCount: Int
        get() = files.count { it.downloadStatus == DownloadStatus.OFFLINE_READY }

    fun buttonLabelFor(file: EpisodeFileEntity): String {
        return if (hasDuplicateResolutions) {
            "${file.resolution} ${file.container.uppercase()}"
        } else {
            file.resolution
        }
    }
}

enum class EpisodeSortMode {
    LATEST_DESC,
    EPISODE_DESC,
}

object EpisodeGrouper {
    private val RES_NUMBER_RE = Regex("(\\d+)")

    fun resolutionSortRank(resolution: String): Int {
        return RES_NUMBER_RE.find(resolution)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: Int.MAX_VALUE
    }

    fun containerSortRank(container: String): Int {
        return when (container.lowercase()) {
            "mkv" -> 0
            "mp4" -> 1
            else -> 2
        }
    }

    /**
     * Groups files belonging to the same (animeTitle, episodeNumber/label) into a single GroupedEpisode.
     * Files inside each group are ordered by resolution ascending (e.g. 720p then 1080p), then MKV before MP4.
     */
    fun groupEpisodes(
        files: List<EpisodeFileEntity>,
        metadataBySlug: Map<String, AnimeMetadataEntity> = emptyMap(),
        sortMode: EpisodeSortMode = EpisodeSortMode.LATEST_DESC,
    ): List<GroupedEpisode> {
        if (files.isEmpty()) return emptyList()

        val grouped = files.groupBy { file ->
            val titleKey = file.anime.trim().lowercase()
            val epKey = file.episodeNum?.let { num ->
                if (num % 1.0 == 0.0) "n:${num.toLong()}" else "n:$num"
            } ?: "l:${file.episodeLabel.trim().lowercase()}"
            "$titleKey|$epKey"
        }

        val items = grouped.map { (groupKey, groupFiles) ->
            val sortedFiles = groupFiles.sortedWith(
                compareBy<EpisodeFileEntity>(
                    { resolutionSortRank(it.resolution) },
                    { containerSortRank(it.container) },
                    { it.filename.lowercase() },
                )
            )
            val newestFile = groupFiles.maxByOrNull { it.downloadedAtEpochMs } ?: sortedFiles.first()
            val firstFile = sortedFiles.first()
            val meta = metadataBySlug[firstFile.animeSlug]

            GroupedEpisode(
                groupKey = groupKey,
                animeSlug = firstFile.animeSlug,
                animeTitle = firstFile.anime,
                episodeNum = firstFile.episodeNum,
                episodeLabel = firstFile.episodeLabel,
                latestDownloadedAtEpochMs = newestFile.downloadedAtEpochMs,
                latestDownloadedAtIso = newestFile.downloadedAtIso,
                files = sortedFiles,
                posterUrl = meta?.posterUrl?.takeIf { it.isNotBlank() },
            )
        }

        return when (sortMode) {
            EpisodeSortMode.LATEST_DESC -> items.sortedWith(
                compareByDescending<GroupedEpisode> { it.latestDownloadedAtEpochMs }
                    .thenBy { it.animeTitle.lowercase() }
                    .thenByDescending { it.episodeNum ?: -1.0 }
            )
            EpisodeSortMode.EPISODE_DESC -> items.sortedWith(
                compareBy<GroupedEpisode> { it.episodeNum == null }
                    .thenByDescending { it.episodeNum ?: -1.0 }
                    .thenByDescending { it.episodeLabel.lowercase() }
            )
        }
    }
}
