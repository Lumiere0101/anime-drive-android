package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.prefs.OAuthCredentials
import com.lumiere.animedrive.data.prefs.OAuthTokenStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

private class InMemoryOAuthStore(initial: OAuthCredentials? = null) : OAuthTokenStore {
    @Volatile
    private var current: OAuthCredentials? = initial

    override fun load(): OAuthCredentials? = current

    override fun save(credentials: OAuthCredentials) {
        current = credentials
    }

    override fun clear() {
        current = null
    }
}

class OAuthTokenRefresherAndRetryTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `reuses valid cached token when remaining ttl exceeds 120 seconds`() = runTest {
        val now = 1_700_000_000_000L
        val store = InMemoryOAuthStore(
            OAuthCredentials(
                clientId = "cid",
                clientSecret = "csec",
                refreshToken = "rtok",
                accessToken = "cached-fresh-token",
                expiresAtEpochMs = now + 300_000L, // 300s remaining (>120s)
            )
        )
        val refresher = OAuthTokenRefresher(
            httpClient = client,
            store = store,
            tokenEndpoint = server.url("/token").toString(),
            clockEpochMs = { now },
        )

        val token = refresher.getValidAccessToken()
        assertEquals("cached-fresh-token", token)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `auto-refreshes when remaining ttl is under 120 seconds and serializes parallel calls via mutex`() = runTest {
        val now = 1_700_000_000_000L
        val store = InMemoryOAuthStore(
            OAuthCredentials(
                clientId = "cid-123",
                clientSecret = "csec-456",
                refreshToken = "rtok-789",
                accessToken = "expiring-soon-token",
                expiresAtEpochMs = now + 60_000L, // only 60s left (<120s)
            )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"brand-new-token","expires_in":3600,"token_type":"Bearer"}""")
        )

        val refresher = OAuthTokenRefresher(
            httpClient = client,
            store = store,
            tokenEndpoint = server.url("/token").toString(),
            clockEpochMs = { now },
        )

        val results = (1..5).map { async { refresher.getValidAccessToken() } }.awaitAll()
        results.forEach { assertEquals("brand-new-token", it) }

        // Mutex guarantees only a single POST /token refresh occurred across 5 concurrent callers
        assertEquals(1, server.requestCount)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        val body = req.body.readUtf8()
        assert(body.contains("grant_type=refresh_token"))
        assert(body.contains("refresh_token=rtok-789"))
        assert(body.contains("client_id=cid-123"))
        assert(body.contains("client_secret=csec-456"))

        val updated = store.load()!!
        assertEquals("brand-new-token", updated.accessToken)
        assertEquals(now + 3_600_000L, updated.expiresAtEpochMs)
    }

    @Test
    fun `DriveApiClient retries once with forceRefresh on HTTP 401`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hello":"drive"}"""))

        val driveApi = DriveApiClient(
            httpClient = client,
            baseUrl = server.url("/drive/v3").toString(),
        )

        var forceRefreshCalls = 0
        val text = driveApi.readFileText(
            tokenProvider = { force ->
                if (force) {
                    forceRefreshCalls++
                    "refreshed-token"
                } else {
                    "stale-token"
                }
            },
            fileId = "file-123",
        )

        assertEquals("""{"hello":"drive"}""", text)
        assertEquals(1, forceRefreshCalls)
        assertEquals(2, server.requestCount)
        assertEquals("Bearer stale-token", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer refreshed-token", server.takeRequest().getHeader("Authorization"))
    }
}
