package com.lumiere.animedrive

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import com.lumiere.animedrive.ui.MainViewModel
import com.lumiere.animedrive.ui.player.PlayerActivity
import com.lumiere.animedrive.ui.screens.LatestScreen
import com.lumiere.animedrive.ui.screens.LibraryScreen
import com.lumiere.animedrive.ui.screens.OfflineScreen
import com.lumiere.animedrive.ui.screens.StatusScreen
import com.lumiere.animedrive.ui.theme.AnimeDriveTheme
import com.lumiere.animedrive.util.Formatters

private data class NavTab(
    val label: String,
    val icon: ImageVector,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AnimeDriveRoot()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnimeDriveRoot(
    vm: MainViewModel = viewModel(),
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val oauthCredentials by vm.oauthCredentials.collectAsState()
    val latestGroupedEpisodes by vm.latestGroupedEpisodes.collectAsState()
    val allFiles by vm.allFiles.collectAsState()
    val libraryGroups by vm.libraryGroups.collectAsState()
    val offlineFiles by vm.offlineFiles.collectAsState()
    val syncStatus by vm.syncStatus.collectAsState()
    val isSyncing by vm.isSyncing.collectAsState()
    val isImportingOAuth by vm.isImportingOAuth.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val authResolutionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        vm.handleGoogleAuthorizationResult(result.data)
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        vm.authResolutionIntents.collect { intentSender ->
            authResolutionLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
        }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val playBuiltIn: (EpisodeFileEntity) -> Unit = { file ->
        file.localPath?.let { path ->
            context.startActivity(
                PlayerActivity.createIntent(
                    context = context,
                    filePath = path,
                    title = "${file.anime} - ${file.episodeLabel} [${file.resolution}]",
                )
            )
        }
    }

    val openExternal: (EpisodeFileEntity) -> Unit = { file ->
        file.localPath?.let { path ->
            Formatters.openInExternalPlayer(context, path, file.container)
        }
    }

    val tabs = remember {
        listOf(
            NavTab("Latest", Icons.Default.NewReleases),
            NavTab("Library", Icons.Default.VideoLibrary),
            NavTab("Offline", Icons.Default.DownloadDone),
            NavTab("Status", Icons.Default.Info),
        )
    }

    AnimeDriveTheme(darkTheme = settings.darkModeEnabled) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (selectedTab) {
                                0 -> "Latest (7 Days)"
                                1 -> "Anime Library"
                                2 -> "Offline Downloads"
                                else -> "Drive Status & Settings"
                            }
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { vm.syncCatalog() },
                            enabled = !isSyncing,
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = "Sync Catalog",
                            )
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar {
                    tabs.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding)) {
                when (selectedTab) {
                    0 -> LatestScreen(
                        episodes = latestGroupedEpisodes,
                        onRequestMetadata = { slug, title -> vm.requestAnimeMetadata(slug, title) },
                        onDownload = vm::startDownload,
                        onCancelDownload = vm::cancelDownload,
                        onPlayBuiltIn = playBuiltIn,
                        onOpenExternal = openExternal,
                    )
                    1 -> LibraryScreen(
                        groups = libraryGroups,
                        onRequestMetadata = { slug, title -> vm.requestAnimeMetadata(slug, title) },
                        onDownload = vm::startDownload,
                        onCancelDownload = vm::cancelDownload,
                        onPlayBuiltIn = playBuiltIn,
                        onOpenExternal = openExternal,
                    )
                    2 -> OfflineScreen(
                        offlineFiles = offlineFiles,
                        onPlayBuiltIn = playBuiltIn,
                        onOpenExternal = openExternal,
                        onDeleteLocal = vm::deleteLocalFile,
                    )
                    else -> StatusScreen(
                        syncStatus = syncStatus,
                        settings = settings,
                        oauthCredentials = oauthCredentials,
                        isSyncing = isSyncing,
                        isImportingOAuth = isImportingOAuth,
                        totalCatalogFiles = allFiles.size,
                        onSyncCatalog = vm::syncCatalog,
                        onImportOAuthAndSync = vm::importOAuthAndSync,
                        onClearOAuth = vm::clearImportedOAuth,
                        onSignInGoogle = vm::startGoogleDriveAuthorization,
                        onSignOutGoogle = vm::signOutGoogle,
                        onSaveDriveSettings = vm::updateDriveSettings,
                        onCopiedMessage = vm::notifyMessage,
                    )
                }
            }
        }
    }
}
