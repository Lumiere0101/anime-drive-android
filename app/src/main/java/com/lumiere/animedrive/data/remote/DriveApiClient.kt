package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.model.DriveFileItemDto
import com.lumiere.animedrive.data.model.DriveFileListDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

typealias AccessTokenProvider = suspend (forceRefresh: Boolean) -> String

class DriveApiClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = "https://www.googleapis.com/drive/v3",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }

    suspend fun findFolderByName(
        tokenProvider: AccessTokenProvider,
        folderName: String,
        parentId: String? = null,
    ): DriveFileItemDto? = withContext(Dispatchers.IO) {
        val escaped = escapeDriveQueryValue(folderName)
        val parentClause = if (!parentId.isNullOrBlank()) " and '$parentId' in parents" else ""
        val query = "name = '$escaped' and mimeType = '$FOLDER_MIME' and trashed = false$parentClause"
        listFiles(tokenProvider, query).firstOrNull()
    }

    suspend fun findFileByName(
        tokenProvider: AccessTokenProvider,
        fileName: String,
        parentId: String,
    ): DriveFileItemDto? = withContext(Dispatchers.IO) {
        val escaped = escapeDriveQueryValue(fileName)
        val query = "name = '$escaped' and '$parentId' in parents and trashed = false"
        listFiles(tokenProvider, query).firstOrNull()
    }

    /**
     * Fallback lookup when a legacy download_history.json entry has drive_file_id == null.
     * Walks "<rootFolderId>/<relativeFolder>/<filename>" via Drive API v3.
     */
    suspend fun resolvePathToFileId(
        tokenProvider: AccessTokenProvider,
        rootFolderId: String,
        relativeFolder: String,
        filename: String,
    ): String? {
        var currentParentId = rootFolderId
        val segments = relativeFolder.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        for (segment in segments) {
            val nextFolder = findFolderByName(tokenProvider, segment, currentParentId) ?: return null
            currentParentId = nextFolder.id
        }
        return findFileByName(tokenProvider, filename, currentParentId)?.id
    }

    suspend fun readFileText(
        tokenProvider: AccessTokenProvider,
        fileId: String,
    ): String = withContext(Dispatchers.IO) {
        val url = buildMediaDownloadUrl(fileId)
        executeWithAuthRetry(tokenProvider) { accessToken ->
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
        }.use { response ->
            if (!response.isSuccessful) {
                throw IOException("Drive API read failed (${response.code}): ${response.message}")
            }
            response.body?.string() ?: throw IOException("Empty response body from Drive API")
        }
    }

    fun buildMediaDownloadUrl(fileId: String): String {
        return "${baseUrl.trimEnd('/')}/files/$fileId?alt=media"
    }

    private suspend fun listFiles(
        tokenProvider: AccessTokenProvider,
        query: String,
    ): List<DriveFileItemDto> {
        val url = "${baseUrl.trimEnd('/')}/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name,mimeType,size)")
            .addQueryParameter("pageSize", "10")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .build()

        executeWithAuthRetry(tokenProvider) { accessToken ->
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
        }.use { response ->
            if (!response.isSuccessful) {
                val snippet = response.body?.string()?.take(200).orEmpty()
                throw IOException("Drive API list failed (${response.code}): $snippet")
            }
            val body = response.body?.string() ?: return emptyList()
            return json.decodeFromString<DriveFileListDto>(body).files
        }
    }

    /**
     * Executes an authenticated Drive API request; if HTTP 401 Unauthorized is returned,
     * forces a token refresh via `tokenProvider(true)` and retries exactly once.
     */
    private suspend fun executeWithAuthRetry(
        tokenProvider: AccessTokenProvider,
        buildRequest: (accessToken: String) -> Request,
    ): Response {
        val initialToken = tokenProvider(false)
        val firstResponse = httpClient.newCall(buildRequest(initialToken)).execute()
        if (firstResponse.code != 401) {
            return firstResponse
        }

        firstResponse.close()
        val refreshedToken = tokenProvider(true)
        return httpClient.newCall(buildRequest(refreshedToken)).execute()
    }

    private fun escapeDriveQueryValue(value: String): String {
        return value.replace("\\", "\\\\").replace("'", "\\'")
    }
}
