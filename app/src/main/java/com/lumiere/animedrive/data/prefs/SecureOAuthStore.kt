package com.lumiere.animedrive.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OAuthCredentials(
    val clientId: String,
    val clientSecret: String,
    val refreshToken: String,
    val accessToken: String = "",
    val expiresAtEpochMs: Long = 0L,
) {
    val isConfigured: Boolean
        get() = clientId.isNotBlank() && refreshToken.isNotBlank()
}

interface OAuthTokenStore {
    fun load(): OAuthCredentials?
    fun save(credentials: OAuthCredentials)
    fun clear()
}

/**
 * Encrypted local credential store using AndroidX EncryptedSharedPreferences (AES256-GCM).
 * Includes safe recovery if Android Keystore is invalidated/reset, and falls back to
 * private SharedPreferences only if Keystore hardware/software initialization fails.
 */
class SecureOAuthStore(private val context: Context) : OAuthTokenStore {

    companion object {
        private const val ENCRYPTED_PREFS_NAME = "anime_drive_oauth_secure"
        private const val FALLBACK_PREFS_NAME = "anime_drive_oauth_fallback"

        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CLIENT_SECRET = "client_secret"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_EXPIRES_AT = "expires_at_epoch_ms"
    }

    private val prefs: SharedPreferences by lazy { openSafePreferences() }

    private val _credentialsFlow = MutableStateFlow<OAuthCredentials?>(null)
    val credentialsFlow: Flow<OAuthCredentials?> = _credentialsFlow.asStateFlow()

    init {
        _credentialsFlow.value = runCatching { load() }.getOrNull()
    }

    override fun load(): OAuthCredentials? {
        return runCatching {
            val clientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
            val clientSecret = prefs.getString(KEY_CLIENT_SECRET, "").orEmpty()
            val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, "").orEmpty()
            val accessToken = prefs.getString(KEY_ACCESS_TOKEN, "").orEmpty()
            val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)

            if (clientId.isBlank() || refreshToken.isBlank()) {
                null
            } else {
                OAuthCredentials(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    refreshToken = refreshToken,
                    accessToken = accessToken,
                    expiresAtEpochMs = expiresAt,
                )
            }
        }.getOrNull()
    }

    override fun save(credentials: OAuthCredentials) {
        prefs.edit()
            .putString(KEY_CLIENT_ID, credentials.clientId.trim())
            .putString(KEY_CLIENT_SECRET, credentials.clientSecret.trim())
            .putString(KEY_REFRESH_TOKEN, credentials.refreshToken.trim())
            .putString(KEY_ACCESS_TOKEN, credentials.accessToken.trim())
            .putLong(KEY_EXPIRES_AT, credentials.expiresAtEpochMs)
            .apply()
        _credentialsFlow.value = credentials
    }

    override fun clear() {
        prefs.edit().clear().apply()
        _credentialsFlow.value = null
    }

    private fun openSafePreferences(): SharedPreferences {
        return try {
            createEncryptedPrefs()
        } catch (_: Exception) {
            // Keystore reset or corrupted Tink keyset: wipe and recreate once
            runCatching { context.deleteSharedPreferences(ENCRYPTED_PREFS_NAME) }
            try {
                createEncryptedPrefs()
            } catch (_: Exception) {
                // Last-resort safe fallback (still sandboxed to app private storage, allowBackup=false)
                context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
    }

    private fun createEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            ENCRYPTED_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
}
