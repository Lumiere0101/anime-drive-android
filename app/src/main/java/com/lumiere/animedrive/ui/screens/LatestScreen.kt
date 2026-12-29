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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lumiere.animedrive.data.local.EpisodeFileEntity
import com.lumiere.animedrive.ui.components.EmptyStateBox
import com.lumiere.animedrive.ui.components.EpisodeFileCard

@Composable
fun LatestScreen(
    files: List<EpisodeFileEntity>,
    onDownload: (EpisodeFileEntity) -> Unit,
    onCancelDownload: (EpisodeFileEntity) -> Unit,
    onPlayBuiltIn: (EpisodeFileEntity) -> Unit,
    onOpenExternal: (EpisodeFileEntity) -> Unit,
) {
    var selectedRes by remember { mutableStateOf("ALL") }
    val filtered = remember(files, selectedRes) {
        if (selectedRes == "ALL") files
        else files.filter { it.resolution.equals(selectedRes, ignoreCase = true) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("ALL", "1080p", "720p").forEach { res ->
                FilterChip(
                    selected = selectedRes == res,
                    onClick = { selectedRes = res },
                    label = { Text(if (res == "ALL") "All (${files.size})" else res) },
                )
            }
        }

        if (filtered.isEmpty()) {
            EmptyStateBox(
                title = "Belum ada episode terbaru (7 hari)",
                subtitle = "Buka tab Status untuk login Google Drive lalu tekan Sync Catalog.",
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { file ->
                    EpisodeFileCard(
                        file = file,
                        onDownload = { onDownload(file) },
                        onCancelDownload = { onCancelDownload(file) },
                        onPlayBuiltIn = { onPlayBuiltIn(file) },
                        onOpenExternal = { onOpenExternal(file) },
                    )
                }
            }
        }
    }
}
