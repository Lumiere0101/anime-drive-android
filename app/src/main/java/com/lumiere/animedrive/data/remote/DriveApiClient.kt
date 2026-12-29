package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.model.DriveFileItemDto
import com.lumiere.animedrive.data.model.DriveFileListDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class DriveApiClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = "https://www.googleapis.com/drive/v3",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }

    suspend fun findFolderByName(
        accessToken: String,
        folderName: String,
        parentId: String? = null,
    ): DriveFileItemDto? = withContext(Dispatchers.IO) {
        val escaped = escapeDriveQueryValue(folderName)
        val parentClause = if (!parentId.isNullOrBlank()) " and '$parentId' in parents" else ""
        val query = "name = '$escaped' and mimeType = '$FOLDER_MIME' and trashed = false$parentClause"
        listFiles(accessToken, query).firstOrNull()
    }

    suspend fun findFileByName(
        accessToken: String,
        fileName: String,
        parentId: String,
    ): DriveFileItemDto? = withContext(Dispatchers.IO) {
        val escaped = escapeDriveQueryValue(fileName)
        val query = "name = '$escaped' and '$parentId' in parents and trashed = false"
        listFiles(accessToken, query).firstOrNull()
    }

    /**
     * Fallback lookup when a legacy download_history.json entry has drive_file_id == null.
     * Walks "<rootFolderId>/<relativeFolder>/<filename>" via Drive API v3.
     */
    suspend fun resolvePathToFileId(
        accessToken: String,
        rootFolderId: String,
        relativeFolder: String,
        filename: String,
    ): String? {
        var currentParentId = rootFolderId
        val segments = relativeFolder.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        for (segment in segments) {
            val nextFolder = findFolderByName(accessToken, segment, currentParentId) ?: return null
            currentParentId = nextFolder.id
        }
        return findFileByName(accessToken, filename, currentParentId)?.id
    }

    suspend fun readFileText(accessToken: String, fileId: String): String = withContext(Dispatchers.IO) {
        val url = buildMediaDownloadUrl(fileId)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Drive API read failed (${response.code}): ${response.message}")
            }
            response.body?.string() ?: throw IOException("Empty response body from Drive API")
        }
    }

    fun buildMediaDownloadUrl(fileId: String): String {
        return "${baseUrl.trimEnd('/')}/files/$fileId?alt=media"
    }

    private fun listFiles(accessToken: String, query: String): List<DriveFileItemDto> {
        val url = "${baseUrl.trimEnd('/')}/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name,mimeType,size)")
            .addQueryParameter("pageSize", "10")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val snippet = response.body?.string()?.take(200).orEmpty()
                throw IOException("Drive API list failed (${response.code}): $snippet")
            }
            val body = response.body?.string() ?: return emptyList()
            return json.decodeFromString<DriveFileListDto>(body).files
        }
    }

    private fun escapeDriveQueryValue(value: String): String {
        return value.replace("\\", "\\\\").replace("'", "\\'")
    }
}
