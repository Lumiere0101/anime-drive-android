package com.lumiere.animedrive.data.download

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class DownloadResult(
    val finalFile: File,
    val totalBytes: Long,
    val resumed: Boolean,
)

/**
 * Resumable HTTP downloader with:
 * - 128 KB streaming buffer
 * - Safe HTTP Range resume (distinguishing 206 Partial Content vs 200 OK vs 416)
 * - Automatic 1x retry on HTTP 401 via [refreshAccessToken]
 * - Atomic rename from `<filename>.part` -> `<filename>`
 */
class ResumableFileDownloader(
    private val httpClient: OkHttpClient,
    private val bufferSizeBytes: Int = DEFAULT_BUFFER_SIZE_BYTES,
) {
    companion object {
        const val DEFAULT_BUFFER_SIZE_BYTES = 128 * 1024 // 128 KB
    }

    fun download(
        url: String,
        destFile: File,
        accessToken: String?,
        expectedSizeBytes: Long = -1L,
        refreshAccessToken: (() -> String?)? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): DownloadResult {
        destFile.parentFile?.mkdirs()
        val partFile = File(destFile.parentFile, "${destFile.name}.part")

        var existingBytes = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
        if (expectedSizeBytes > 0L && existingBytes > expectedSizeBytes) {
            // Corrupt/oversized partial file -> restart cleanly
            partFile.delete()
            existingBytes = 0L
        }

        var currentToken = accessToken
        var authRetried = false

        fun executeRequest(rangeStart: Long): Response {
            while (true) {
                val builder = Request.Builder().url(url).get()
                if (!currentToken.isNullOrBlank()) {
                    builder.header("Authorization", "Bearer $currentToken")
                }
                if (rangeStart > 0L) {
                    builder.header("Range", "bytes=$rangeStart-")
                }
                val resp = httpClient.newCall(builder.build()).execute()
                if (resp.code == 401 && !authRetried && refreshAccessToken != null) {
                    resp.close()
                    authRetried = true
                    val refreshed = refreshAccessToken.invoke()
                    if (!refreshed.isNullOrBlank()) {
                        currentToken = refreshed
                        continue
                    }
                    throw IOException("Download failed with HTTP 401: token refresh returned empty token")
                }
                return resp
            }
        }

        var response = executeRequest(existingBytes)

        // Handle 416 Range Not Satisfiable (e.g., part file already complete or server size changed)
        if (response.code == 416) {
            response.close()
            if (expectedSizeBytes > 0L && existingBytes == expectedSizeBytes) {
                atomicRename(partFile, destFile)
                onProgress(existingBytes, existingBytes)
                return DownloadResult(finalFile = destFile, totalBytes = existingBytes, resumed = true)
            }
            partFile.delete()
            existingBytes = 0L
            response = executeRequest(0L)
        }

        response.use { resp ->
            if (resp.code != 200 && resp.code != 206) {
                throw IOException("Download failed with HTTP ${resp.code}: ${resp.message}")
            }

            val body = resp.body ?: throw IOException("Empty response body during download")
            val isPartial = resp.code == 206 && existingBytes > 0L

            val contentLength = body.contentLength()
            val totalBytes = when {
                isPartial -> parseTotalFromContentRange(resp.header("Content-Range"))
                    ?: if (contentLength > 0L) existingBytes + contentLength else expectedSizeBytes
                contentLength > 0L -> contentLength
                else -> expectedSizeBytes
            }

            var writtenBytes = if (isPartial) existingBytes else 0L
            val appendMode = isPartial

            val buffer = ByteArray(bufferSizeBytes)
            var lastReportedBytes = writtenBytes
            var lastReportTimeMs = 0L

            body.byteStream().use { input ->
                FileOutputStream(partFile, appendMode).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        writtenBytes += read

                        val now = System.currentTimeMillis()
                        if (now - lastReportTimeMs >= 300L || writtenBytes - lastReportedBytes >= 512 * 1024) {
                            onProgress(writtenBytes, totalBytes)
                            lastReportedBytes = writtenBytes
                            lastReportTimeMs = now
                        }
                    }
                    output.flush()
                }
            }

            if (totalBytes > 0L && writtenBytes < totalBytes) {
                throw IOException("Incomplete download: got $writtenBytes of $totalBytes bytes")
            }

            atomicRename(partFile, destFile)
            val finalSize = destFile.length()
            onProgress(finalSize, finalSize)
            return DownloadResult(
                finalFile = destFile,
                totalBytes = finalSize,
                resumed = isPartial,
            )
        }
    }

    private fun parseTotalFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        // Format: "bytes 1024-2047/4096"
        val slashIndex = header.lastIndexOf('/')
        if (slashIndex == -1 || slashIndex + 1 >= header.length) return null
        val totalPart = header.substring(slashIndex + 1).trim()
        return totalPart.toLongOrNull()
    }

    private fun atomicRename(partFile: File, destFile: File) {
        try {
            Files.move(
                partFile.toPath(),
                destFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(
                partFile.toPath(),
                destFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
