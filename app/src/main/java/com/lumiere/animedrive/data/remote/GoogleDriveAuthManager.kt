package com.lumiere.animedrive.data.remote

import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.lumiere.animedrive.data.prefs.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class GoogleDriveAuthManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    companion object {
        const val DRIVE_READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    }

    private val signInClient: GoogleSignInClient by lazy {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DRIVE_READONLY_SCOPE))
            .build()
        GoogleSignIn.getClient(context, options)
    }

    fun getSignInIntent(): Intent = signInClient.signInIntent

    fun getLastSignedInAccount(): GoogleSignInAccount? {
        return GoogleSignIn.getLastSignedInAccount(context)
    }

    suspend fun handleSignInResult(data: Intent?): Result<String> {
        return runCatching {
            val account = GoogleSignIn.getSignedInAccountFromIntent(data).await()
            val email = account.email ?: "Signed-in Google Account"
            settingsRepository.setSignedInEmail(email)
            email
        }
    }

    suspend fun signOut() {
        runCatching { signInClient.signOut().await() }
        settingsRepository.setSignedInEmail("")
    }

    suspend fun getAccessToken(): String {
        val settings = settingsRepository.getSettings()
        if (settings.manualAccessToken.isNotBlank()) {
            return settings.manualAccessToken
        }

        val account = getLastSignedInAccount()?.account
            ?: throw IllegalStateException(
                "Belum login Google Drive. Silakan Sign-In di tab Status atau isi Access Token di Settings."
            )

        return withContext(Dispatchers.IO) {
            GoogleAuthUtil.getToken(context, account, "oauth2:$DRIVE_READONLY_SCOPE")
        }
    }
}
