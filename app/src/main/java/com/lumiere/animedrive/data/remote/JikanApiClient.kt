package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.model.JikanAnimeDto
import com.lumiere.animedrive.data.model.JikanSearchResponseDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
            .build()

        var attempt = 0
        while (attempt < 2) {
            attempt++
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "AnimeDriveAndroid/1.0.3")
                .get()
                .build()

            val response = runCatching { httpClient.newCall(request).execute() }.getOrNull()
                ?: return@withContext null

            response.use { resp ->
                if (resp.code == 429 && attempt < 2) {
                    delay(1200L)
                    return@use
                }
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                return@withContext parseResponse(body)
            }
        }
        null
    }

    internal fun parseResponse(rawJson: String): JikanAnimeDto? {
        return runCatching {
            json.decodeFromString<JikanSearchResponseDto>(rawJson).data.firstOrNull()
        }.getOrNull()
    }
}
