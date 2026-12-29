package com.lumiere.animedrive.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class AnimeMetadataResult(
    val title: String,
    val posterUrl: String?,
    val synopsis: String?,
    val score: Double?,
    val episodesCount: Int?,
)

@Serializable
private data class AniListGraphQlRequest(
    val query: String,
    val variables: Map<String, String>,
)

@Serializable
private data class AniListResponseDto(
    val data: AniListDataDto? = null,
)

@Serializable
private data class AniListDataDto(
    val Media: AniListMediaDto? = null,
)

@Serializable
private data class AniListMediaDto(
    val id: Int = 0,
    val title: AniListTitleDto? = null,
    val description: String? = null,
    val averageScore: Int? = null,
    val episodes: Int? = null,
    val coverImage: AniListCoverImageDto? = null,
)

@Serializable
private data class AniListTitleDto(
    val romaji: String? = null,
    val english: String? = null,
)

@Serializable
private data class AniListCoverImageDto(
    val extraLarge: String? = null,
    val large: String? = null,
    val medium: String? = null,
)

/**
 * AniList GraphQL API v2 client (no API key required, crisp cover images, 90 req/min limit).
 */
class AniListApiClient(
    private val httpClient: OkHttpClient,
    private val endpointUrl: String = "https://graphql.anilist.co",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HTML_TAG_RE = Regex("<[^>]+>")
        private val QUERY = """
            query (${'$'}search: String) {
              Media(search: ${'$'}search, type: ANIME) {
                id
                title { romaji english }
                description(asHtml: false)
                averageScore
                episodes
                coverImage { extraLarge large medium }
              }
            }
        """.trimIndent()
    }

    suspend fun searchTopAnime(queryText: String): AnimeMetadataResult? = withContext(Dispatchers.IO) {
        val clean = queryText.trim()
        if (clean.isBlank()) return@withContext null

        val payload = json.encodeToString(
            AniListGraphQlRequest(
                query = QUERY,
                variables = mapOf("search" to clean),
            )
        )

        var attempt = 0
        while (attempt < 2) {
            attempt++
            val request = Request.Builder()
                .url(endpointUrl)
                .header("Accept", "application/json")
                .header("User-Agent", "AnimeDriveAndroid/1.0.3")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = runCatching { httpClient.newCall(request).execute() }.getOrNull()
                ?: return@withContext null

            response.use { resp ->
                if (resp.code == 429 && attempt < 2) {
                    val retryAfterSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 5L) ?: 2L
                    delay(retryAfterSec * 1000L)
                    return@use
                }
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                return@withContext parseResponse(body)
            }
        }
        null
    }

    internal fun parseResponse(rawJson: String): AnimeMetadataResult? {
        val media = runCatching {
            json.decodeFromString<AniListResponseDto>(rawJson).data?.Media
        }.getOrNull() ?: return null

        val posterUrl = media.coverImage?.extraLarge
            ?: media.coverImage?.large
            ?: media.coverImage?.medium
        val cleanSynopsis = media.description
            ?.replace("<br>", "\n", ignoreCase = true)
            ?.replace("<br/>", "\n", ignoreCase = true)
            ?.let { HTML_TAG_RE.replace(it, "") }
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        return AnimeMetadataResult(
            title = media.title?.romaji ?: media.title?.english ?: "",
            posterUrl = posterUrl?.takeIf { it.isNotBlank() },
            synopsis = cleanSynopsis,
            score = media.averageScore?.let { it / 10.0 },
            episodesCount = media.episodes,
        )
    }
}
