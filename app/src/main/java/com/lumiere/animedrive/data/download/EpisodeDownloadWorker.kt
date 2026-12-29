package com.lumiere.animedrive.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lumiere.animedrive.AnimeDriveApp
import com.lumiere.animedrive.R
import com.lumiere.animedrive.data.local.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

class EpisodeDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_EPISODE_FILE_ID = "episode_file_id"
        const val KEY_PROGRESS = "progress"
        const val CHANNEL_ID = "anime_drive_downloads"

        fun uniqueWorkName(episodeFileId: String): String = "download_$episodeFileId"

        fun sanitizePathSegment(name: String): String {
            return name.replace(Regex("[\\\\/:*?\"<>|]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '.')
                .ifBlank { "Unknown" }
        }

        fun resolveOfflineFile(context: Context, anime: String, filename: String): File {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            val animeDir = File(File(baseDir, "offline_anime"), sanitizePathSegment(anime))
            return File(animeDir, sanitizePathSegment(filename))
        }
    }

    override suspend fun doWork(): Result {
        val fileRecordId = inputData.getString(KEY_EPISODE_FILE_ID) ?: return Result.failure()
        val app = applicationContext as AnimeDriveApp
        val dao = app.database.episodeFileDao()
        val record = dao.getById(fileRecordId) ?: return Result.failure()

        val notificationId = fileRecordId.hashCode() and 0x7FFFFFFF
        ensureNotificationChannel()
        setForeground(createForegroundInfo(notificationId, record.anime, record.episodeLabel, 0))

        dao.updateDownloadProgress(
            id = record.id,
            status = DownloadStatus.DOWNLOADING,
            downloadedBytes = record.downloadedBytes,
            totalBytes = record.sizeBytes,
            errorMessage = null,
        )

        return try {
            val tokenProvider: suspend (Boolean) -> String = { force ->
                app.authManager.getValidAccessToken(forceRefresh = force)
            }
            var driveFileId = record.driveFileId
            if (driveFileId.isNullOrBlank()) {
                val rootId = app.repository.resolveRootFolderId()
                driveFileId = app.driveApiClient.resolvePathToFileId(
                    tokenProvider = tokenProvider,
                    rootFolderId = rootId,
                    relativeFolder = record.folder,
                    filename = record.filename,
                )
                if (!driveFileId.isNullOrBlank()) {
                    dao.updateDriveFileId(record.id, driveFileId)
                }
            }

            if (driveFileId.isNullOrBlank()) {
                throw IllegalStateException("File tidak ditemukan di Google Drive (${record.folder}/${record.filename})")
            }

            val token = app.authManager.getValidAccessToken(forceRefresh = false)
            val destFile = resolveOfflineFile(applicationContext, record.anime, record.filename)
            val downloadUrl = app.driveApiClient.buildMediaDownloadUrl(driveFileId)
            val downloader = ResumableFileDownloader(app.downloadHttpClient)

            val result = withContext(Dispatchers.IO) {
                downloader.download(
                    url = downloadUrl,
                    destFile = destFile,
                    accessToken = token,
                    expectedSizeBytes = record.sizeBytes,
                    refreshAccessToken = {
                        runBlocking { app.authManager.getValidAccessToken(forceRefresh = true) }
                    },
                    onProgress = { downloaded, total ->
                        val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 0
                        runBlocking {
                            dao.updateDownloadProgress(
                                id = record.id,
                                status = DownloadStatus.DOWNLOADING,
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                errorMessage = null,
                            )
                            setProgress(workDataOf(KEY_PROGRESS to pct))
                            setForeground(createForegroundInfo(notificationId, record.anime, record.episodeLabel, pct))
                        }
                    },
                )
            }

            dao.markOfflineReady(
                id = record.id,
                localPath = result.finalFile.absolutePath,
                finalSizeBytes = result.totalBytes,
            )
            Result.success()
        } catch (ce: CancellationException) {
            dao.updateDownloadProgress(
                id = record.id,
                status = DownloadStatus.ONLINE,
                downloadedBytes = 0L,
                totalBytes = record.sizeBytes,
                errorMessage = "Download dibatalkan",
            )
            throw ce
        } catch (exc: Exception) {
            dao.updateDownloadProgress(
                id = record.id,
                status = DownloadStatus.FAILED,
                downloadedBytes = record.downloadedBytes,
                totalBytes = record.sizeBytes,
                errorMessage = exc.message ?: "Download gagal",
            )
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun ensureNotificationChannel() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = applicationContext.getString(R.string.download_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun createForegroundInfo(
        notificationId: Int,
        anime: String,
        episodeLabel: String,
        progress: Int,
    ): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $anime")
            .setContentText("$episodeLabel ($progress%)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }
}
