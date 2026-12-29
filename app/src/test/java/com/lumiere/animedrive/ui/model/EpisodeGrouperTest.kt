package com.lumiere.animedrive.ui.model

import com.lumiere.animedrive.data.local.AnimeMetadataEntity
import com.lumiere.animedrive.data.local.DownloadStatus
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeGrouperTest {

    private fun sampleFile(
        id: String,
        anime: String = "Zombie Sagashitemasu",
        animeSlug: String = "zombie-sagashitemasu",
        epNum: Double? = 12.0,
        epLabel: String = "Episode 12",
        res: String = "720p",
        container: String = "mkv",
        sizeBytes: Long = 90_000_000L,
        epochMs: Long = 1_700_000_000_000L,
        status: String = DownloadStatus.ONLINE,
        downloadedBytes: Long = 0L,
    ) = EpisodeFileEntity(
        id = id,
        episodeSlug = "$animeSlug-ep-${epNum?.toInt() ?: 0}",
        anime = anime,
        animeSlug = animeSlug,
        episodeNum = epNum,
        episodeLabel = epLabel,
        folder = "$anime/$epLabel",
        resolution = res,
        filename = "$anime - $epLabel [$res].$container",
        container = container,
        pdId = null,
        sizeBytes = sizeBytes,
        downloadedAtIso = "2026-12-29T10:00:00+07:00",
        downloadedAtEpochMs = epochMs,
        driveFileId = "drive-$id",
        downloadStatus = status,
        downloadedBytes = downloadedBytes,
    )

    @Test
    fun `merges 720p and 1080p into one GroupedEpisode with ordered resolutions and mixed status`() {
        val f1080 = sampleFile(
            id = "ep12|1080p",
            res = "1080p",
            sizeBytes = 248_000_000L,
            epochMs = 2_000L,
            status = DownloadStatus.OFFLINE_READY,
            downloadedBytes = 248_000_000L,
        )
        val f720 = sampleFile(
            id = "ep12|720p",
            res = "720p",
            sizeBytes = 91_000_000L,
            epochMs = 1_000L,
            status = DownloadStatus.DOWNLOADING,
            downloadedBytes = 45_500_000L,
        )

        val meta = mapOf(
            "zombie-sagashitemasu" to AnimeMetadataEntity(
                animeSlug = "zombie-sagashitemasu",
                animeTitle = "Zombie Sagashitemasu",
                posterUrl = "https://s4.anilist.co/poster.jpg",
                synopsis = "Synopsis",
                score = 8.1,
                episodesCount = 12,
                fetchedAtEpochMs = 1_000L,
            )
        )

        val grouped = EpisodeGrouper.groupEpisodes(
            files = listOf(f1080, f720),
            metadataBySlug = meta,
            sortMode = EpisodeSortMode.LATEST_DESC,
        )

        assertEquals(1, grouped.size)
        val ep = grouped.first()
        assertEquals("https://s4.anilist.co/poster.jpg", ep.posterUrl)
        assertEquals(2_000L, ep.latestDownloadedAtEpochMs)
        assertEquals(listOf("720p", "1080p"), ep.files.map { it.resolution })
        assertFalse(ep.hasDuplicateResolutions)
        assertEquals("720p", ep.buttonLabelFor(ep.files[0]))
        assertEquals("1080p", ep.buttonLabelFor(ep.files[1]))
        assertEquals(DownloadStatus.DOWNLOADING, ep.files[0].downloadStatus)
        assertEquals(DownloadStatus.OFFLINE_READY, ep.files[1].downloadStatus)
        assertEquals(1, ep.offlineCount)
    }

    @Test
    fun `includes container extension in button label when duplicate resolutions exist`() {
        val mkv = sampleFile(id = "ep5|1080p-mkv", epNum = 5.0, epLabel = "Episode 05", res = "1080p", container = "mkv")
        val mp4 = sampleFile(id = "ep5|1080p-mp4", epNum = 5.0, epLabel = "Episode 05", res = "1080p", container = "mp4")

        val grouped = EpisodeGrouper.groupEpisodes(listOf(mp4, mkv))
        assertEquals(1, grouped.size)
        val ep = grouped.first()
        assertTrue(ep.hasDuplicateResolutions)
        // MKV ordered before MP4
        assertEquals("1080p MKV", ep.buttonLabelFor(ep.files[0]))
        assertEquals("1080p MP4", ep.buttonLabelFor(ep.files[1]))
    }

    @Test
    fun `sorts descending by episode number in EPISODE_DESC mode`() {
        val ep1 = sampleFile(id = "ep1|720p", epNum = 1.0, epLabel = "Episode 01", epochMs = 5_000L)
        val ep12 = sampleFile(id = "ep12|720p", epNum = 12.0, epLabel = "Episode 12", epochMs = 1_000L)
        val ep3 = sampleFile(id = "ep3|720p", epNum = 3.0, epLabel = "Episode 03", epochMs = 3_000L)

        val libraryOrder = EpisodeGrouper.groupEpisodes(
            files = listOf(ep1, ep12, ep3),
            sortMode = EpisodeSortMode.EPISODE_DESC,
        )
        assertEquals(listOf(12.0, 3.0, 1.0), libraryOrder.map { it.episodeNum })

        val latestOrder = EpisodeGrouper.groupEpisodes(
            files = listOf(ep1, ep12, ep3),
            sortMode = EpisodeSortMode.LATEST_DESC,
        )
        assertEquals(listOf(1.0, 3.0, 12.0), latestOrder.map { it.episodeNum })
    }
}
