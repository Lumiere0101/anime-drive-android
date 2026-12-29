package com.lumiere.animedrive.data.download

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ResumableFileDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var downloader: ResumableFileDownloader

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        downloader = ResumableFileDownloader(OkHttpClient(), bufferSizeBytes = 1024)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `fresh 200 download writes atomically and removes part file`() {
        val payload = "0123456789abcdef".repeat(64)
        server.enqueue(MockResponse().setResponseCode(200).setBody(payload))

        val dest = File(tempFolder.root, "Episode 01 [1080p].mkv")
        val result = downloader.download(
            url = server.url("/files/abc?alt=media").toString(),
            destFile = dest,
            accessToken = "test-token",
        )

        assertFalse(result.resumed)
        assertTrue(dest.exists())
        assertFalse(File(tempFolder.root, "Episode 01 [1080p].mkv.part").exists())
        assertEquals(payload, dest.readText())

        val recorded = server.takeRequest()
        assertEquals("Bearer test-token", recorded.getHeader("Authorization"))
    }

    @Test
    fun `resumes partial download on HTTP 206 Partial Content`() {
        val part1 = "HELLO_PART_1_"
        val part2 = "WORLD_PART_2"
        val full = part1 + part2

        val dest = File(tempFolder.root, "Episode 02 [720p].mp4")
        val partFile = File(tempFolder.root, "Episode 02 [720p].mp4.part")
        partFile.writeText(part1)

        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes ${part1.length}-${full.length - 1}/${full.length}")
                .setBody(part2)
        )

        val result = downloader.download(
            url = server.url("/files/def?alt=media").toString(),
            destFile = dest,
            accessToken = null,
            expectedSizeBytes = full.length.toLong(),
        )

        assertTrue(result.resumed)
        assertTrue(dest.exists())
        assertFalse(partFile.exists())
        assertEquals(full, dest.readText())

        val recorded = server.takeRequest()
        assertEquals("bytes=${part1.length}-", recorded.getHeader("Range"))
    }

    @Test
    fun `overwrites part file cleanly when server ignores Range and returns 200 OK`() {
        val stalePart = "STALE_DATA_"
        val freshFull = "FRESH_COMPLETE_VIDEO_PAYLOAD"

        val dest = File(tempFolder.root, "Episode 03 [1080p].mkv")
        val partFile = File(tempFolder.root, "Episode 03 [1080p].mkv.part")
        partFile.writeText(stalePart)

        server.enqueue(MockResponse().setResponseCode(200).setBody(freshFull))

        val result = downloader.download(
            url = server.url("/files/ghi?alt=media").toString(),
            destFile = dest,
            accessToken = "tok",
        )

        assertFalse(result.resumed)
        assertTrue(dest.exists())
        assertFalse(partFile.exists())
        assertEquals(freshFull, dest.readText())
    }

    @Test
    fun `retries once with refreshed access token on HTTP 401`() {
        val payload = "AUTHORIZED_VIDEO_CONTENT"
        server.enqueue(MockResponse().setResponseCode(401).setBody("Token expired"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(payload))

        var refreshCalled = 0
        val dest = File(tempFolder.root, "Episode 04 [1080p].mkv")
        val result = downloader.download(
            url = server.url("/files/jkl?alt=media").toString(),
            destFile = dest,
            accessToken = "expired-token",
            refreshAccessToken = {
                refreshCalled++
                "fresh-token"
            },
        )

        assertEquals(1, refreshCalled)
        assertTrue(dest.exists())
        assertEquals(payload, dest.readText())
        assertEquals(payload.length.toLong(), result.totalBytes)
        assertEquals("Bearer expired-token", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer fresh-token", server.takeRequest().getHeader("Authorization"))
    }
}
