package com.lumiere.animedrive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import com.lumiere.animedrive.ui.AnimeGroupUi
import com.lumiere.animedrive.ui.components.EmptyStateBox
import com.lumiere.animedrive.ui.components.GroupedEpisodeCard
import com.lumiere.animedrive.ui.components.PillBadge
import com.lumiere.animedrive.ui.components.PosterImage
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    groups: List<AnimeGroupUi>,
    onRequestMetadata: (animeSlug: String, animeTitle: String) -> Unit,
    onDownload: (EpisodeFileEntity) -> Unit,
    onCancelDownload: (EpisodeFileEntity) -> Unit,
    onPlayBuiltIn: (EpisodeFileEntity) -> Unit,
    onOpenExternal: (EpisodeFileEntity) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedSlug by remember { mutableStateOf<String?>(null) }

    val filteredGroups = remember(groups, query) {
        if (query.isBlank()) groups
        else groups.filter { it.animeTitle.contains(query.trim(), ignoreCase = true) }
    }

    val selectedGroup = remember(groups, selectedSlug) {
        groups.firstOrNull { it.animeSlug == selectedSlug }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Cari judul anime...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        if (filteredGroups.isEmpty()) {
            EmptyStateBox(
                title = "Library masih kosong",
                subtitle = "Sync katalog dari Google Drive agar daftar anime tersimpan offline di perangkat.",
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(filteredGroups, key = { it.animeSlug }) { group ->
                    LaunchedEffect(group.animeSlug, group.metadata?.posterUrl) {
                        if (group.metadata?.posterUrl.isNullOrBlank()) {
                            onRequestMetadata(group.animeSlug, group.animeTitle)
                        }
                    }
                    AnimePosterGridCard(
                        group = group,
                        onClick = { selectedSlug = group.animeSlug },
                    )
                }
            }
        }
    }

    if (selectedGroup != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedSlug = null },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                // Header with Anime Poster + Title + Stats + Synopsis
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    PosterImage(
                        posterUrl = selectedGroup.metadata?.posterUrl,
                        contentDescription = selectedGroup.animeTitle,
                        modifier = Modifier
                            .size(width = 86.dp, height = 124.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedGroup.animeTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PillBadge(
                                text = formatEpisodeBadge(selectedGroup.episodeCount, selectedGroup.fileCount),
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            selectedGroup.metadata?.score?.let { score ->
                                PillBadge(
                                    text = "★ ${String.format(Locale.US, "%.1f", score)}",
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        selectedGroup.metadata?.synopsis?.takeIf { it.isNotBlank() }?.let { synopsis ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = synopsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    contentPadding = PaddingValues(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(selectedGroup.episodes, key = { it.groupKey }) { episode ->
                        GroupedEpisodeCard(
                            episode = episode,
                            showAnimeTitle = false,
                            showPosterThumbnail = false,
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
}

@Composable
private fun AnimePosterGridCard(
    group: AnimeGroupUi,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.70f)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)),
            ) {
                PosterImage(
                    posterUrl = group.metadata?.posterUrl,
                    contentDescription = group.animeTitle,
                    modifier = Modifier.fillMaxSize(),
                )

                // Subtle bottom scrim for clean contrast
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                            )
                        ),
                )

                // Top-left offline indicator
                if (group.offlineCount > 0) {
                    PillBadge(
                        text = "${group.offlineCount} offline",
                        containerColor = Color(0xCC065F46),
                        contentColor = Color(0xFFA7F3D0),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                    )
                }

                // Top-right score pill
                group.metadata?.score?.let { score ->
                    PillBadge(
                        text = "★ ${String.format(Locale.US, "%.1f", score)}",
                        containerColor = Color(0xCC0F172A),
                        contentColor = Color(0xFFFDE047),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    )
                }

                // Bottom-left episode count pill
                PillBadge(
                    text = formatEpisodeBadge(group.episodeCount, group.fileCount),
                    containerColor = Color(0xCC1E1B4B),
                    contentColor = Color(0xFFE0E7FF),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Text(
                    text = group.animeTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatEpisodeBadge(episodeCount: Int, fileCount: Int): String {
    val epWord = if (episodeCount == 1) "1 Episode" else "$episodeCount Eps"
    return if (fileCount > episodeCount) "$epWord • $fileCount files" else epWord
}
