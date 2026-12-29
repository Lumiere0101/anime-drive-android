package com.lumiere.animedrive.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Save
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.lumiere.animedrive.data.prefs.OAuthCredentials
import com.lumiere.animedrive.util.AppDiagnostics
import java.time.Instant
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lumiere.animedrive.data.local.SyncStatusEntity
import com.lumiere.animedrive.data.prefs.AppSettings
import com.lumiere.animedrive.util.Formatters

@Composable
fun StatusScreen(
    syncStatus: SyncStatusEntity?,
    settings: AppSettings,
    oauthCredentials: OAuthCredentials?,
    isSyncing: Boolean,
    isImportingOAuth: Boolean,
    totalCatalogFiles: Int,
    onSyncCatalog: () -> Unit,
    onImportOAuthAndSync: (rawSnippet: String, onSuccessClearInput: () -> Unit) -> Unit,
    onClearOAuth: () -> Unit,
    onSignInGoogle: () -> Unit,
    onSignOutGoogle: () -> Unit,
    onSaveDriveSettings: (folderName: String, folderId: String, manualToken: String) -> Unit,
    onCopiedMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val diagnostics = remember(context) { AppDiagnostics.collect(context) }

    var oauthImportInput by remember { mutableStateOf("") }
    var folderName by remember(settings.driveFolderName) { mutableStateOf(settings.driveFolderName) }
    var folderId by remember(settings.driveFolderIdOverride) { mutableStateOf(settings.driveFolderIdOverride) }
    var manualToken by remember(settings.manualAccessToken) { mutableStateOf(settings.manualAccessToken) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Bot & Drive Status Card (from _meta/last_run.json)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Bot & Drive Status",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Button(
                        onClick = onSyncCatalog,
                        enabled = !isSyncing,
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isSyncing) "Syncing..." else "Sync Catalog")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                StatusRow("Last Bot Run (WIB)", Formatters.formatWibTimestamp(syncStatus?.finishedAt ?: syncStatus?.startedAt))
                StatusRow("Active Mirror", syncStatus?.activeBaseUrl ?: "-")
                StatusRow("Catalog Cached", "$totalCatalogFiles files")
                StatusRow(
                    "Last Run Stats",
                    if (syncStatus != null) {
                        "Seen ${syncStatus.episodesSeen} · Uploaded ${syncStatus.filesUploaded} · Failed ${syncStatus.filesFailed}"
                    } else "-",
                )

                val total = syncStatus?.driveTotalBytes
                val used = syncStatus?.driveUsedBytes
                val free = syncStatus?.driveFreeBytes
                if (free != null || used != null || total != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(10.dp))
                    StatusRow("Drive Free Space", Formatters.formatBytes(free))
                    StatusRow(
                        "Drive Usage",
                        "${Formatters.formatBytes(used)} / ${if (total != null) Formatters.formatBytes(total) else "Unlimited"}",
                    )
                    if (total != null && total > 0L && used != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (used.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                    }
                }

                if (!syncStatus?.warnings.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Warnings:\n${syncStatus?.warnings}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // 2. Primary Auth: Import rclone / OAuth Refresh Token (Auto-Refresh, no Play Services needed)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Import rclone / OAuth Refresh Token",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                val isOAuthReady = oauthCredentials?.isConfigured == true
                if (isOAuthReady) {
                    val expiryText = oauthCredentials?.expiresAtEpochMs
                        ?.takeIf { it > 0L }
                        ?.let { Formatters.formatWibTimestamp(Instant.ofEpochMilli(it).toString()) }
                        ?: "Auto-refresh saat dibutuhkan"
                    Text(
                        text = "Status: Aktif (Terenkripsi di perangkat, auto-refresh otomatis tanpa Google Play Services)\nToken saat ini berlaku s/d: $expiryText",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                } else {
                    Text(
                        text = "Tempelkan blok [gdrive] dari rclone.conf atau JSON {\"client_id\":\"...\",\"client_secret\":\"...\",\"refresh_token\":\"...\"} di bawah ini. Disimpan terenkripsi secara lokal dan diperbarui otomatis.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = oauthImportInput,
                    onValueChange = { oauthImportInput = it },
                    label = { Text("Tempel rclone.conf [gdrive] atau JSON OAuth") },
                    placeholder = {
                        Text(
                            "[gdrive]\nclient_id = ...\nclient_secret = ...\ntoken = {\"refresh_token\":\"...\"}",
                            fontFamily = FontFamily.Monospace,
                        )
                    },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            onImportOAuthAndSync(oauthImportInput) {
                                oauthImportInput = ""
                            }
                        },
                        enabled = !isImportingOAuth && oauthImportInput.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isImportingOAuth) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isImportingOAuth) "Mengimpor..." else "Import & Test Sync")
                    }

                    if (isOAuthReady) {
                        OutlinedButton(
                            onClick = onClearOAuth,
                            enabled = !isImportingOAuth,
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Hapus Token",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3. Fallback Auth: Google Play Services AuthorizationClient
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Google Drive Account (Opsi Cadangan)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (settings.signedInEmail.isNotBlank()) {
                        "Terhubung sebagai: ${settings.signedInEmail}"
                    } else {
                        "Opsional: gunakan Google Play Services jika OAuth Android Client ID sudah terdaftar di Google Cloud Console."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSignInGoogle) {
                        Icon(Icons.Default.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (settings.signedInEmail.isNotBlank()) "Re-authorize Drive" else "Authorize Google Drive")
                    }
                    if (settings.signedInEmail.isNotBlank()) {
                        OutlinedButton(onClick = onSignOutGoogle) {
                            Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sign Out")
                        }
                    }
                }
            }
        }

        // 3. Drive Settings & SHA-1 Setup Instructions Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Drive Settings & OAuth Setup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Drive Root Folder Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = folderId,
                    onValueChange = { folderId = it },
                    label = { Text("Optional: Direct Drive Folder ID") },
                    placeholder = { Text("Kosongkan untuk auto-find Anime_MKV") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = manualToken,
                    onValueChange = { manualToken = it },
                    label = { Text("Optional: Manual OAuth2 Access Token") },
                    placeholder = { Text("Alternatif jika belum setup OAuth SHA-1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = { onSaveDriveSettings(folderName, folderId, manualToken) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Simpan Konfigurasi")
                }

                HorizontalDivider()

                Text(
                    text = "Panduan Singkat Setup Google Sign-In (SHA-1)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "1. Buka Google Cloud Console -> APIs & Services -> Enable Google Drive API.\n" +
                        "2. OAuth Consent Screen -> tambahkan akun Gmail Anda sebagai Test User + scope drive.readonly.\n" +
                        "3. Credentials -> Create OAuth Client ID (Android):\n" +
                        "   • Package: com.lumiere.animedrive\n" +
                        "   • SHA-1: ambil dari keystore debug/release (atau output step 'Print APK SHA-1' di GitHub Actions build_apk.yml).",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Default,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 4. App & Runtime Signing Diagnostics Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "App & Signing Diagnostics",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                StatusRow("Package Name", diagnostics.packageName)
                StatusRow(
                    "Version / Build",
                    "${diagnostics.versionName} (${diagnostics.versionCode}) · ${diagnostics.buildType}",
                )
                HorizontalDivider()
                Text(
                    text = "Runtime SHA-1 (PackageManager)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = diagnostics.runtimeSha1,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                )
                OutlinedButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(diagnostics.runtimeSha1))
                        onCopiedMessage("Runtime SHA-1 disalin ke clipboard")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Runtime SHA-1")
                }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
        )
    }
}
