package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.model.JikanAnimeDto
import com.lumiere.animedrive.data.model.JikanSearchResponseDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

class JikanApiClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = "https://api.jikan.moe/v4",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    suspend fun searchTopAnime(title: String): JikanAnimeDto? = withContext(Dispatchers.IO) {
        val cleanQuery = title.trim()
        if (cleanQuery.isBlank()) return@withContext null

        val url = "${baseUrl.trimEnd('/')}/anime".toHttpUrl().newBuilder()
            .addQueryParameter("q", cleanQuery)
            .addQueryParameter("limit", "1")
            .addQueryParameter("sfw", "true")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AnimeDriveAndroid/1.0")
            .get()
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string() ?: return@use null
                json.decodeFromString<JikanSearchResponseDto>(body).data.firstOrNull()
            }
        }.getOrNull()
    }
}
