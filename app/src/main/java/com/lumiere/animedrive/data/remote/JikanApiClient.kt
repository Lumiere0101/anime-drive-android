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
    @Volatile
    private var rateLimitedUntilEpochMs: Long = 0L

    fun isCoolingDown(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < rateLimitedUntilEpochMs

    suspend fun searchTopAnime(title: String): JikanAnimeDto? = withContext(Dispatchers.IO) {
        val cleanQuery = title.trim()
        if (cleanQuery.isBlank() || isCoolingDown()) return@withContext null

        val url = "${baseUrl.trimEnd('/')}/anime".toHttpUrl().newBuilder()
            .addQueryParameter("q", cleanQuery)
            .addQueryParameter("limit", "5")
            .build()

        var attempt = 0
        while (attempt < 2) {
            attempt++
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "AnimeDriveAndroid/1.0.4")
                .get()
                .build()

            val response = runCatching { httpClient.newCall(request).execute() }.getOrNull()
                ?: return@withContext null

            response.use { resp ->
                if (resp.code == 429) {
                    if (attempt < 2) {
                        delay(1200L)
                        return@use
                    }
                    rateLimitedUntilEpochMs = System.currentTimeMillis() + 30_000L
                    return@withContext null
                }
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                return@withContext parseResponse(body)
            }
        }
        null
    }

    internal fun parseResponse(rawJson: String): JikanAnimeDto? {
        val items = runCatching {
            json.decodeFromString<JikanSearchResponseDto>(rawJson).data
        }.getOrNull().orEmpty()
        if (items.isEmpty()) return null

        return items.firstOrNull { dto ->
            val poster = dto.images?.webp?.largeImageUrl
                ?: dto.images?.jpg?.largeImageUrl
                ?: dto.images?.jpg?.imageUrl
            !poster.isNullOrBlank()
        } ?: items.first()
    }
}
