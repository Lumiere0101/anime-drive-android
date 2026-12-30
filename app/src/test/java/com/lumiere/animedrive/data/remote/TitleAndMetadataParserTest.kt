package com.lumiere.animedrive.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `TitleNormalizer handles cross symbols decorative stars and long arc titles`() {
        assertEquals(
            listOf(
                "Monster Strike Mera×Death",
                "Monster Strike Mera Death",
                "Monster Strike Mera x Death",
                "Monster Strike",
            ),
            TitleNormalizer.buildSearchCandidates("Monster Strike Mera×Death"),
        )

        assertEquals(
            listOf("Magical Explorer"),
            TitleNormalizer.buildSearchCandidates("Magical★Explorer"),
        )

        val shinTennis = TitleNormalizer.buildSearchCandidates("Shin Tennis no Oujisama Kesshou Member Ketteisen")
        assertTrue(shinTennis.contains("Shin Tennis no Oujisama Kesshou Member Ketteisen"))
        assertTrue(shinTennis.contains("Shin Tennis no Oujisama"))

        val tougen = TitleNormalizer.buildSearchCandidates("Tougen Anki Nikko Kegon no Taki-hen")
        assertTrue(tougen.contains("Tougen Anki"))
    }

    @Test
    fun `AniListApiClient parses Page media response and retries on short HTTP 429`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "1"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": {
                        "Page": {
                          "media": [
                            {
                              "id": 999999,
                              "title": { "romaji": "No Cover Placeholder" },
                              "coverImage": { "extraLarge": null, "large": null, "medium": null }
                            },
                            {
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
                          ]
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
    fun `AniListApiClient enters cooldown on long HTTP 429 without stalling`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "60"))

        val aniList = AniListApiClient(httpClient, endpointUrl = server.url("/graphql").toString())
        val first = aniList.searchTopAnime("Monster Strike")
        assertNull(first)
        assertTrue(aniList.isCoolingDown())

        // Subsequent call during cooldown skips network immediately
        val second = aniList.searchTopAnime("Another Anime")
        assertNull(second)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `KitsuApiClient skips temporary presigned S3 URLs and selects permanent poster CDN`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": [
                        {
                          "id": "51105",
                          "attributes": {
                            "canonicalTitle": "Presigned Only Entry",
                            "posterImage": {
                              "large": null,
                              "medium": null,
                              "original": "https://kitsu-production-media.s3.us-west-002.backblazeb2.com/a.jpg?X-Amz-Expires=900&X-Amz-Signature=deadbeef"
                            }
                          }
                        },
                        {
                          "id": "51106",
                          "attributes": {
                            "canonicalTitle": "Monster Strike: Mera×Death - Shinigami to Boku no Ijou na Koi",
                            "synopsis": "Mera and Death story.",
                            "averageRating": "78.5",
                            "episodeCount": 12,
                            "posterImage": {
                              "large": "https://media.kitsu.app/anime/51106/poster_image/large-abc.jpeg",
                              "medium": "https://media.kitsu.app/anime/51106/poster_image/medium-abc.jpeg"
                            }
                          }
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val kitsu = KitsuApiClient(httpClient, baseUrl = server.url("/api/edge").toString())
        val result = kitsu.searchTopAnime("Monster Strike Mera×Death")

        assertNotNull(result)
        assertEquals("Monster Strike: Mera×Death - Shinigami to Boku no Ijou na Koi", result!!.title)
        assertEquals("https://media.kitsu.app/anime/51106/poster_image/large-abc.jpeg", result.posterUrl)
        assertEquals(7.85, result.score!!, 0.001)
        assertEquals(12, result.episodesCount)
    }

    @Test
    fun `JikanApiClient parses v4 anime search response and picks first result with image`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": [
                        {
                          "mal_id": 1,
                          "title": "Empty Image Entry",
                          "images": {}
                        },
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
