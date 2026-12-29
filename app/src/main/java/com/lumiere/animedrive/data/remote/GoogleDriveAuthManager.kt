package com.lumiere.animedrive.data.remote

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.lumiere.animedrive.data.prefs.OAuthCredentials
import com.lumiere.animedrive.data.prefs.SecureOAuthStore
import com.lumiere.animedrive.data.prefs.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import okhttp3.OkHttpClient

sealed class DriveAuthOutcome {
    data class Authorized(val accessToken: String, val accountLabel: String) : DriveAuthOutcome()
    data class NeedsResolution(val intentSender: IntentSender) : DriveAuthOutcome()
}

/**
 * Manages Google Drive OAuth2 authentication with priority order:
 * 1) Imported OAuth2 Refresh Token (auto-refreshed via POST https://oauth2.googleapis.com/token,
 *    stored in EncryptedSharedPreferences — independent of Google Play Services).
 * 2) Optional one-time manual access token in Settings.
 * 3) Optional fallback: Google Play Services Identity.getAuthorizationClient().
 */
class GoogleDriveAuthManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    httpClient: OkHttpClient,
    val secureOAuthStore: SecureOAuthStore = SecureOAuthStore(context),
) {
    companion object {
        const val DRIVE_READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    }

    private val tokenRefresher = OAuthTokenRefresher(
        httpClient = httpClient,
        store = secureOAuthStore,
    )

    val oauthCredentialsFlow: Flow<OAuthCredentials?> = secureOAuthStore.credentialsFlow

    @Volatile
    private var cachedPlayServicesToken: String? = null

    suspend fun importOAuthConfig(rawSnippet: String): Result<OAuthCredentials> = runCatching {
        val parsed = OAuthConfigParser.parse(rawSnippet)
        secureOAuthStore.save(parsed)
        // Immediately verify by obtaining a fresh/valid access token
        tokenRefresher.getValidAccessToken(forceRefresh = true)
            ?: throw IllegalStateException("Gagal melakukan refresh token setelah import.")
        settingsRepository.setSignedInEmail("OAuth Refresh Token (Auto-Refresh)")
        secureOAuthStore.load() ?: parsed
    }

    suspend fun clearImportedOAuth() {
        secureOAuthStore.clear()
        val settings = settingsRepository.getSettings()
        if (settings.signedInEmail.startsWith("OAuth Refresh Token")) {
            settingsRepository.setSignedInEmail("")
        }
    }

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): String {
        // 1. Primary: OAuth2 Refresh Token auto-refresh (independent of Play Services)
        if (tokenRefresher.hasCredentials()) {
            val token = tokenRefresher.getValidAccessToken(forceRefresh = forceRefresh)
            if (!token.isNullOrBlank()) {
                return token
            }
        }

        // 2. Manual temporary access token override in Settings
        val settings = settingsRepository.getSettings()
        if (settings.manualAccessToken.isNotBlank()) {
            return settings.manualAccessToken
        }

        // 3. Optional fallback: Google Play Services AuthorizationClient
        val silent = runCatching {
            Identity.getAuthorizationClient(context)
                .authorize(buildAuthorizationRequest())
                .await()
        }.getOrNull()

        if (silent != null && !silent.hasResolution() && !silent.accessToken.isNullOrBlank()) {
            val token = silent.accessToken!!
            cachedPlayServicesToken = token
            return token
        }

        if (!forceRefresh) {
            cachedPlayServicesToken?.takeIf { it.isNotBlank() }?.let { return it }
        }

        throw IllegalStateException(
            "Belum terhubung ke Google Drive. Tempelkan rclone.conf / OAuth Refresh Token di tab Status lalu tekan 'Import & Test Sync'."
        )
    }

    // Legacy alias kept for compatibility
    suspend fun getAccessToken(): String = getValidAccessToken(forceRefresh = false)

    private fun buildAuthorizationRequest(): AuthorizationRequest {
        return AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_READONLY_SCOPE)))
            .build()
    }

    suspend fun authorizeDrive(): Result<DriveAuthOutcome> = runCatching {
        val result = Identity.getAuthorizationClient(context)
            .authorize(buildAuthorizationRequest())
            .await()

        if (result.hasResolution()) {
            val pendingIntent = result.pendingIntent
                ?: throw IllegalStateException("Google Authorization memerlukan consent tetapi PendingIntent kosong.")
            DriveAuthOutcome.NeedsResolution(pendingIntent.intentSender)
        } else {
            val token = result.accessToken
                ?: throw IllegalStateException("Google Authorization berhasil tetapi access token kosong.")
            cachedPlayServicesToken = token
            val label = result.toGoogleSignInAccount()?.email
                ?.takeIf { it.isNotBlank() }
                ?: "Google Drive Authorized"
            settingsRepository.setSignedInEmail(label)
            DriveAuthOutcome.Authorized(accessToken = token, accountLabel = label)
        }
    }

    suspend fun handleAuthorizationIntent(data: Intent?): Result<String> = runCatching {
        val result = Identity.getAuthorizationClient(context)
            .getAuthorizationResultFromIntent(data)
        val token = result.accessToken
            ?: throw IllegalStateException("Access token kosong dari hasil Google Authorization.")
        cachedPlayServicesToken = token
        val label = result.toGoogleSignInAccount()?.email
            ?.takeIf { it.isNotBlank() }
            ?: "Google Drive Authorized"
        settingsRepository.setSignedInEmail(label)
        label
    }

    suspend fun signOut() {
        cachedPlayServicesToken = null
        secureOAuthStore.clear()
        runCatching { Identity.getSignInClient(context).signOut().await() }
        settingsRepository.setSignedInEmail("")
    }
}
