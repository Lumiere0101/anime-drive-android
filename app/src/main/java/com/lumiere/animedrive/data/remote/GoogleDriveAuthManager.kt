package com.lumiere.animedrive.data.remote

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.lumiere.animedrive.data.prefs.SettingsRepository
import kotlinx.coroutines.tasks.await

sealed class DriveAuthOutcome {
    data class Authorized(val accessToken: String, val accountLabel: String) : DriveAuthOutcome()
    data class NeedsResolution(val intentSender: IntentSender) : DriveAuthOutcome()
}

/**
 * Modern Google Play Services AuthorizationClient (Identity API) for Google Drive API v3.
 * Replaces deprecated GoogleSignIn and directly requests an OAuth 2.0 access token
 * for drive.readonly using the Android OAuth Client ID (Package Name + SHA-1).
 */
class GoogleDriveAuthManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    companion object {
        const val DRIVE_READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    }

    @Volatile
    private var cachedAccessToken: String? = null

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
            cachedAccessToken = token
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
        cachedAccessToken = token
        val label = result.toGoogleSignInAccount()?.email
            ?.takeIf { it.isNotBlank() }
            ?: "Google Drive Authorized"
        settingsRepository.setSignedInEmail(label)
        label
    }

    suspend fun signOut() {
        cachedAccessToken = null
        runCatching { Identity.getSignInClient(context).signOut().await() }
        settingsRepository.setSignedInEmail("")
    }

    suspend fun getAccessToken(): String {
        val settings = settingsRepository.getSettings()
        if (settings.manualAccessToken.isNotBlank()) {
            return settings.manualAccessToken
        }

        // Request a fresh token silently via Play Services AuthorizationClient
        val silent = runCatching {
            Identity.getAuthorizationClient(context)
                .authorize(buildAuthorizationRequest())
                .await()
        }.getOrNull()

        if (silent != null && !silent.hasResolution() && !silent.accessToken.isNullOrBlank()) {
            val token = silent.accessToken!!
            cachedAccessToken = token
            return token
        }

        cachedAccessToken?.takeIf { it.isNotBlank() }?.let { return it }

        throw IllegalStateException(
            "Belum terhubung ke Google Drive. Silakan tekan 'Authorize Google Drive' di tab Status atau isi Access Token di Settings."
        )
    }
}
