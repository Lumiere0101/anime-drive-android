package com.lumiere.animedrive.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class TitleAndMetadataParserTest {

    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `TitleNormalizer cleans leading symbols and generates fallback without Season or Cour`() {
        assertEquals(
            listOf("Zombie Sagashitemasu"),
            TitleNormalizer.buildSearchCandidates("#Zombie Sagashitemasu"),
        )
        assertEquals(
            listOf("Sousou no Frieren Season 2", "Sousou no Frieren"),
            TitleNormalizer.buildSearchCandidates("Sousou no Frieren Season 2"),
        )
        assertEquals(
            listOf("Bleach: Thousand-Year Blood War Cour 2", "Bleach: Thousand-Year Blood War", "Bleach"),
            TitleNormalizer.buildSearchCandidates("Bleach: Thousand-Year Blood War Cour 2 [Sub Indo]"),
        )
    }

    @Test
    fun `AniListApiClient parses GraphQL Media response and retries on HTTP 429`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "1"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": {
                        "Media": {
                          "id": 154587,
                          "title": { "romaji": "Sousou no Frieren", "english": "Frieren" },
                          "description": "An elf mage<br><i>travels north</i>.",
                          "averageScore": 91,
                          "episodes": 28,
                          "coverImage": {
                            "extraLarge": "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx154587.jpg",
                            "large": "https://s4.anilist.co/large.jpg"
                          }
                        }
                      }
                    }
                    """.trimIndent()
                )
        )

        val aniList = AniListApiClient(httpClient, endpointUrl = server.url("/graphql").toString())
        val result = aniList.searchTopAnime("Sousou no Frieren")

        assertNotNull(result)
        assertEquals("Sousou no Frieren", result!!.title)
        assertEquals(
            "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx154587.jpg",
            result.posterUrl,
        )
        assertEquals("An elf mage\ntravels north.", result.synopsis)
        assertEquals(9.1, result.score!!, 0.001)
        assertEquals(28, result.episodesCount)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `JikanApiClient parses v4 anime search response`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": [
                        {
                          "mal_id": 52991,
                          "title": "Sousou no Frieren",
                          "synopsis": "After a ten-year quest...",
                          "score": 9.3,
                          "episodes": 28,
                          "images": {
                            "webp": { "large_image_url": "https://cdn.myanimelist.net/images/anime/frieren.webp" },
                            "jpg": { "image_url": "https://cdn.myanimelist.net/images/anime/frieren.jpg" }
                          }
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val jikan = JikanApiClient(httpClient, baseUrl = server.url("/v4").toString())
        val dto = jikan.searchTopAnime("Sousou no Frieren")

        assertNotNull(dto)
        assertEquals("Sousou no Frieren", dto!!.title)
        assertEquals("https://cdn.myanimelist.net/images/anime/frieren.webp", dto.images?.webp?.largeImageUrl)
        assertEquals(9.3, dto.score!!, 0.001)
    }
}
