package com.lumiere.animedrive.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import com.lumiere.animedrive.ui.components.EmptyStateBox
import com.lumiere.animedrive.ui.components.GroupedEpisodeCard
import com.lumiere.animedrive.ui.model.GroupedEpisode

@Composable
fun LatestScreen(
    episodes: List<GroupedEpisode>,
    onRequestMetadata: (animeSlug: String, animeTitle: String) -> Unit,
    onDownload: (EpisodeFileEntity) -> Unit,
    onCancelDownload: (EpisodeFileEntity) -> Unit,
    onPlayBuiltIn: (EpisodeFileEntity) -> Unit,
    onOpenExternal: (EpisodeFileEntity) -> Unit,
) {
    var selectedRes by remember { mutableStateOf("ALL") }

    val countAll = episodes.size
    val count1080 = remember(episodes) {
        episodes.count { ep -> ep.files.any { it.resolution.equals("1080p", ignoreCase = true) } }
    }
    val count720 = remember(episodes) {
        episodes.count { ep -> ep.files.any { it.resolution.equals("720p", ignoreCase = true) } }
    }

    val filtered = remember(episodes, selectedRes) {
        if (selectedRes == "ALL") {
            episodes
        } else {
            episodes.mapNotNull { ep ->
                val matchingFiles = ep.files.filter { it.resolution.equals(selectedRes, ignoreCase = true) }
                if (matchingFiles.isEmpty()) null else ep.copy(files = matchingFiles)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedRes == "ALL",
                onClick = { selectedRes = "ALL" },
                label = { Text("All ($countAll)") },
            )
            FilterChip(
                selected = selectedRes == "1080p",
                onClick = { selectedRes = "1080p" },
                label = { Text("1080p ($count1080)") },
            )
            FilterChip(
                selected = selectedRes == "720p",
                onClick = { selectedRes = "720p" },
                label = { Text("720p ($count720)") },
            )
        }

        if (filtered.isEmpty()) {
            EmptyStateBox(
                title = "Belum ada episode terbaru (7 hari)",
                subtitle = "Buka tab Status untuk sync katalog Google Drive.",
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.groupKey }) { episode ->
                    LaunchedEffect(episode.animeSlug, episode.posterUrl) {
                        if (episode.posterUrl.isNullOrBlank()) {
                            onRequestMetadata(episode.animeSlug, episode.animeTitle)
                        }
                    }
                    GroupedEpisodeCard(
                        episode = episode,
                        showAnimeTitle = true,
                        showPosterThumbnail = true,
                        onDownload = onDownload,
                        onCancelDownload = onCancelDownload,
                        onPlayBuiltIn = onPlayBuiltIn,
                        onOpenExternal = onOpenExternal,
                    )
                }
            }
        }
    }
}
