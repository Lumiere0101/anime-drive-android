package com.lumiere.animedrive.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
private data class KitsuResponseDto(
    val data: List<KitsuAnimeItemDto> = emptyList(),
)

@Serializable
private data class KitsuAnimeItemDto(
    val id: String = "",
    val attributes: KitsuAnimeAttributesDto? = null,
)

@Serializable
private data class KitsuAnimeAttributesDto(
    val canonicalTitle: String? = null,
    val synopsis: String? = null,
    val averageRating: String? = null,
    val episodeCount: Int? = null,
    val posterImage: KitsuPosterImageDto? = null,
)

@Serializable
private data class KitsuPosterImageDto(
    val small: String? = null,
    val medium: String? = null,
    val large: String? = null,
    val original: String? = null,
)

/**
 * Kitsu API v2 fallback client (no API key required, generous rate limits,
 * strong fuzzy matching for seasonal/special titles including symbols like × and ★).
 */
class KitsuApiClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = "https://kitsu.app/api/edge",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    @Volatile
    private var rateLimitedUntilEpochMs: Long = 0L

    fun isCoolingDown(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < rateLimitedUntilEpochMs

    suspend fun searchTopAnime(queryText: String): AnimeMetadataResult? = withContext(Dispatchers.IO) {
        val clean = queryText.trim()
        if (clean.isBlank() || isCoolingDown()) return@withContext null

        val url = "${baseUrl.trimEnd('/')}/anime".toHttpUrl().newBuilder()
            .addQueryParameter("filter[text]", clean)
            .addQueryParameter("page[limit]", "5")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.api+json")
            .header("User-Agent", "AnimeDriveAndroid/1.0.4")
            .get()
            .build()

        val response = runCatching { httpClient.newCall(request).execute() }.getOrNull()
            ?: return@withContext null

        response.use { resp ->
            if (resp.code == 429) {
                val retrySec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(10L, 60L) ?: 30L
                rateLimitedUntilEpochMs = System.currentTimeMillis() + retrySec * 1000L
                return@withContext null
            }
            if (!resp.isSuccessful) return@withContext null
            val body = resp.body?.string() ?: return@withContext null
            return@withContext parseResponse(body)
        }
    }

    internal fun parseResponse(rawJson: String): AnimeMetadataResult? {
        val items = runCatching {
            json.decodeFromString<KitsuResponseDto>(rawJson).data
        }.getOrNull().orEmpty()

        for (item in items) {
            val attrs = item.attributes ?: continue
            val poster = selectPermanentPosterUrl(attrs.posterImage) ?: continue
            val score10 = attrs.averageRating?.toDoubleOrNull()?.let { it / 10.0 }
            return AnimeMetadataResult(
                title = attrs.canonicalTitle.orEmpty(),
                posterUrl = poster,
                synopsis = attrs.synopsis?.trim()?.takeIf { it.isNotBlank() },
                score = score10,
                episodesCount = attrs.episodeCount,
            )
        }
        return null
    }

    companion object {
        internal fun isTemporaryPresignedUrl(url: String): Boolean {
            return url.contains("X-Amz-Signature=", ignoreCase = true) ||
                url.contains("X-Amz-Expires=", ignoreCase = true)
        }

        private fun selectPermanentPosterUrl(posterImage: KitsuPosterImageDto?): String? {
            if (posterImage == null) return null
            val candidates = listOfNotNull(
                posterImage.large,
                posterImage.medium,
                posterImage.small,
                posterImage.original,
            )
            return candidates.firstOrNull { url ->
                url.isNotBlank() && !isTemporaryPresignedUrl(url)
            }
        }
    }
}
