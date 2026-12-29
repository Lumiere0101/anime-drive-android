package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.prefs.OAuthCredentials
import com.lumiere.animedrive.data.prefs.OAuthTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@Serializable
private data class GoogleTokenResponseDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600L,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("token_type") val tokenType: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

/**
 * Mutex-protected OAuth 2.0 refresh token manager.
 * Automatically refreshes the access token via POST https://oauth2.googleapis.com/token
 * whenever it is missing, expired, within 120 seconds of expiry, or forceRefresh=true.
 */
class OAuthTokenRefresher(
    private val httpClient: OkHttpClient,
    private val store: OAuthTokenStore,
    private val tokenEndpoint: String = GOOGLE_TOKEN_ENDPOINT,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    companion object {
        const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        const val EXPIRY_SAFETY_BUFFER_MS = 120_000L // 120 seconds
    }

    private val refreshMutex = Mutex()

    fun hasCredentials(): Boolean = store.load()?.isConfigured == true

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): String? {
        val snapshot = store.load() ?: return null
        if (!snapshot.isConfigured) return null

        val now = clockEpochMs()
        if (!forceRefresh && isTokenFresh(snapshot, now)) {
            return snapshot.accessToken
        }

        return refreshMutex.withLock {
            // Re-check inside lock so concurrent callers reuse a token just refreshed by another coroutine
            val current = store.load() ?: return@withLock null
            if (!current.isConfigured) return@withLock null

            val lockedNow = clockEpochMs()
            if (!forceRefresh && isTokenFresh(current, lockedNow)) {
                return@withLock current.accessToken
            }

            // If forceRefresh was requested by two coroutines concurrently, avoid double-refresh if
            // the token was already updated within the last 10 seconds with plenty of TTL remaining.
            val wasJustRefreshed = forceRefresh &&
                current.accessToken.isNotBlank() &&
                current.accessToken != snapshot.accessToken &&
                isTokenFresh(current, lockedNow)
            if (wasJustRefreshed) {
                return@withLock current.accessToken
            }

            refreshFromServer(current, lockedNow)
        }
    }

    private fun isTokenFresh(creds: OAuthCredentials, nowMs: Long): Boolean {
        return creds.accessToken.isNotBlank() &&
            creds.expiresAtEpochMs > (nowMs + EXPIRY_SAFETY_BUFFER_MS)
    }

    private suspend fun refreshFromServer(
        creds: OAuthCredentials,
        nowMs: Long,
    ): String = withContext(Dispatchers.IO) {
        val formBuilder = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", creds.refreshToken)
            .add("client_id", creds.clientId)
        if (creds.clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", creds.clientSecret)
        }

        val request = Request.Builder()
            .url(tokenEndpoint)
            .post(formBuilder.build())
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            val parsed = runCatching { json.decodeFromString<GoogleTokenResponseDto>(rawBody) }.getOrNull()

            if (!response.isSuccessful) {
                val errDetail = parsed?.errorDescription
                    ?: parsed?.error
                    ?: rawBody.take(180).ifBlank { response.message }
                throw IOException("OAuth token refresh failed (${response.code}): $errDetail")
            }

            val newAccessToken = parsed?.accessToken?.trim().orEmpty()
            if (newAccessToken.isBlank()) {
                throw IOException("OAuth token refresh returned empty access_token")
            }

            val expiresInSec = parsed?.expiresIn?.coerceAtLeast(60L) ?: 3600L
            val newExpiresAt = nowMs + (expiresInSec * 1000L)
            val updatedRefresh = parsed?.refreshToken?.takeIf { it.isNotBlank() } ?: creds.refreshToken

            store.save(
                creds.copy(
                    refreshToken = updatedRefresh,
                    accessToken = newAccessToken,
                    expiresAtEpochMs = newExpiresAt,
                )
            )
            newAccessToken
        }
    }
}
