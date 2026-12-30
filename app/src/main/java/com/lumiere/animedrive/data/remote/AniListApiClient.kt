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
    val Page: AniListPageDto? = null,
)

@Serializable
private data class AniListPageDto(
    val media: List<AniListMediaDto> = emptyList(),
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
 * AniList GraphQL API v2 client (no API key required, crisp cover images, ~30 req/min limit).
 * Tracks X-RateLimit-Remaining and HTTP 429 cooldown so callers immediately fall back to Kitsu/Jikan
 * instead of hammering a rate-limited window.
 */
class AniListApiClient(
    private val httpClient: OkHttpClient,
    private val endpointUrl: String = "https://graphql.anilist.co",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    @Volatile
    private var rateLimitedUntilEpochMs: Long = 0L

    fun isCoolingDown(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < rateLimitedUntilEpochMs

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HTML_TAG_RE = Regex("<[^>]+>")
        private val QUERY = """
            query (${'$'}search: String) {
              Page(page: 1, perPage: 5) {
                media(search: ${'$'}search, type: ANIME) {
                  id
                  title { romaji english }
                  description(asHtml: false)
                  averageScore
                  episodes
                  coverImage { extraLarge large medium }
                }
              }
            }
        """.trimIndent()
    }

    suspend fun searchTopAnime(queryText: String): AnimeMetadataResult? = withContext(Dispatchers.IO) {
        val clean = queryText.trim()
        if (clean.isBlank() || isCoolingDown()) return@withContext null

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
                .header("User-Agent", "AnimeDriveAndroid/1.0.4")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = runCatching { httpClient.newCall(request).execute() }.getOrNull()
                ?: return@withContext null

            response.use { resp ->
                val remaining = resp.header("X-RateLimit-Remaining")?.toIntOrNull()
                if (remaining != null && remaining <= 2) {
                    rateLimitedUntilEpochMs = System.currentTimeMillis() + 25_000L
                }

                if (resp.code == 429) {
                    val rawRetrySec = resp.header("Retry-After")?.toLongOrNull()
                    if (attempt < 2 && rawRetrySec != null && rawRetrySec in 1L..3L) {
                        delay(rawRetrySec * 1000L)
                        return@use
                    }
                    val cooldownSec = (rawRetrySec ?: 45L).coerceIn(10L, 65L)
                    rateLimitedUntilEpochMs = System.currentTimeMillis() + cooldownSec * 1000L
                    return@withContext null
                }
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                return@withContext parseResponse(body)
            }
        }
        null
    }

    internal fun parseResponse(rawJson: String): AnimeMetadataResult? {
        val data = runCatching {
            json.decodeFromString<AniListResponseDto>(rawJson).data
        }.getOrNull() ?: return null

        val candidates = buildList {
            data.Page?.media?.let { addAll(it) }
            data.Media?.let { add(it) }
        }
        if (candidates.isEmpty()) return null

        val chosen = candidates.firstOrNull { media ->
            !selectPosterUrl(media.coverImage).isNullOrBlank()
        } ?: candidates.first()

        val posterUrl = selectPosterUrl(chosen.coverImage)
        val cleanSynopsis = chosen.description
            ?.replace("<br>", "\n", ignoreCase = true)
            ?.replace("<br/>", "\n", ignoreCase = true)
            ?.let { HTML_TAG_RE.replace(it, "") }
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        return AnimeMetadataResult(
            title = chosen.title?.romaji ?: chosen.title?.english ?: "",
            posterUrl = posterUrl,
            synopsis = cleanSynopsis,
            score = chosen.averageScore?.let { it / 10.0 },
            episodesCount = chosen.episodes,
        )
    }

    private fun selectPosterUrl(coverImage: AniListCoverImageDto?): String? {
        return (coverImage?.extraLarge ?: coverImage?.large ?: coverImage?.medium)
            ?.takeIf { it.isNotBlank() }
    }
}
