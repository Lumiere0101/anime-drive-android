package com.lumiere.animedrive.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "anime_drive_settings",
)

data class AppSettings(
    val driveFolderName: String = "Anime_MKV",
    val driveFolderIdOverride: String = "",
    val manualAccessToken: String = "",
    val signedInEmail: String = "",
    val darkModeEnabled: Boolean = true,
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val DRIVE_FOLDER_NAME = stringPreferencesKey("drive_folder_name")
        val DRIVE_FOLDER_ID_OVERRIDE = stringPreferencesKey("drive_folder_id_override")
        val MANUAL_ACCESS_TOKEN = stringPreferencesKey("manual_access_token")
        val SIGNED_IN_EMAIL = stringPreferencesKey("signed_in_email")
        val DARK_MODE_ENABLED = booleanPreferencesKey("dark_mode_enabled")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            driveFolderName = prefs[Keys.DRIVE_FOLDER_NAME]?.ifBlank { "Anime_MKV" } ?: "Anime_MKV",
            driveFolderIdOverride = prefs[Keys.DRIVE_FOLDER_ID_OVERRIDE] ?: "",
            manualAccessToken = prefs[Keys.MANUAL_ACCESS_TOKEN] ?: "",
            signedInEmail = prefs[Keys.SIGNED_IN_EMAIL] ?: "",
            darkModeEnabled = prefs[Keys.DARK_MODE_ENABLED] ?: true,
        )
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun updateDriveConfig(
        folderName: String,
        folderIdOverride: String,
        manualAccessToken: String,
    ) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DRIVE_FOLDER_NAME] = folderName.trim().ifBlank { "Anime_MKV" }
            prefs[Keys.DRIVE_FOLDER_ID_OVERRIDE] = folderIdOverride.trim()
            prefs[Keys.MANUAL_ACCESS_TOKEN] = manualAccessToken.trim()
        }
    }

    suspend fun setSignedInEmail(email: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SIGNED_IN_EMAIL] = email.trim()
        }
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DARK_MODE_ENABLED] = enabled
        }
    }
}
