package com.lumiere.animedrive.data.repository

import com.lumiere.animedrive.data.model.DownloadHistoryDto
import com.lumiere.animedrive.data.model.LastRunDto
import com.lumiere.animedrive.util.AppDiagnostics
import com.lumiere.animedrive.util.Formatters
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SchemaAndRepositoryTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `parses schema v2 download_history with both present and null drive_file_id`() {
        val raw = """
            {
              "schema_version": 2,
              "active_base_url": "https://v2.samehadaku.how",
              "updated_at": "2026-12-29T10:00:00+07:00",
              "episodes": {
                "sample-anime-episode-1": {
                  "anime": "Sample Anime",
                  "anime_slug": "sample-anime",
                  "episode_num": 1.0,
                  "episode_label": "Episode 01",
                  "folder": "Sample Anime/Episode 01",
                  "status": "complete",
                  "files": {
                    "1080p": {
                      "filename": "Sample Anime - Episode 01 [1080p].mkv",
                      "container": "mkv",
                      "pd_id": "abc123",
                      "size_bytes": 524288000,
                      "downloaded_at": "2026-12-29T09:30:00+07:00",
                      "drive_file_id": "1DriveIdXYZ"
                    },
                    "720p": {
                      "filename": "Sample Anime - Episode 01 [720p].mp4",
                      "container": "mp4",
                      "pd_id": "def456",
                      "size_bytes": 209715200,
                      "downloaded_at": "2026-12-29T09:20:00+07:00"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val history = json.decodeFromString<DownloadHistoryDto>(raw)
        val entities = AnimeRepository.buildEpisodeEntities(history, emptyMap())

        assertEquals(2, entities.size)
        val f1080 = entities.first { it.resolution == "1080p" }
        val f720 = entities.first { it.resolution == "720p" }

        assertEquals("1DriveIdXYZ", f1080.driveFileId)
        assertNull(f720.driveFileId)
        assertEquals("mkv", f1080.container)
        assertEquals("mp4", f720.container)
    }

    @Test
    fun `parses last_run json with drive quota and formats bytes`() {
        val raw = """
            {
              "started_at": "2026-12-29T09:00:00+07:00",
              "finished_at": "2026-12-29T09:05:00+07:00",
              "active_base_url": "https://v2.samehadaku.how",
              "drive_quota": {
                "total": 16106127360,
                "used": 5368709120,
                "free": 10737418240
              },
              "episodes_seen": 12,
              "files_uploaded": 4,
              "files_failed": 0,
              "warnings": []
            }
        """.trimIndent()

        val lastRun = json.decodeFromString<LastRunDto>(raw)
        assertEquals("https://v2.samehadaku.how", lastRun.activeBaseUrl)
        assertEquals(4, lastRun.filesUploaded)
        assertEquals("10.00 GB", Formatters.formatBytes(lastRun.driveQuota?.free))
        assertEquals("5.00 GB", Formatters.formatBytes(lastRun.driveQuota?.used))
    }

    @Test
    fun `formats runtime SHA-1 digest bytes as uppercase colon hex`() {
        val sample = byteArrayOf(0x32, 0x43, 0x9D.toByte(), 0xBD.toByte(), 0x0A)
        assertEquals("32:43:9D:BD:0A", AppDiagnostics.formatSha1Bytes(sample))
    }
}
