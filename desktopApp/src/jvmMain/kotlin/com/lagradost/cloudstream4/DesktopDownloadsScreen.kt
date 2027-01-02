package com.lagradost.cloudstream4

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream4.compose.WhiteButton
import java.io.File

private fun formatDesktopDownloadBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format("%.2f GB", mb / 1024.0)
    } else {
        String.format("%.1f MB", mb)
    }
}

@Composable
fun DesktopDownloadsScreen(
    onPlayOffline: (DesktopDownloadItem) -> Unit,
    onSwitchSourceForDownload: (DesktopDownloadItem) -> Unit,
) {
    val allItems by DesktopOfflineDownloadManager.downloads.collectAsState()
    val expandedFolders = remember { mutableStateMapOf<String, Boolean>() }

    if (allItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.width(460.dp),
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("⬇", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "No Offline Downloads Yet",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Open any movie or series and click Download to watch offline. Series episodes are grouped inside folders here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    val totalCompleted = allItems.count { it.status == DesktopDownloadStatus.Completed }
    val totalBytes = allItems.sumOf {
        if (it.status == DesktopDownloadStatus.Completed) it.downloadedBytes else 0L
    }
    val movieItems = allItems.filter { it.mediaType == "movie" }
    val seriesFolders = allItems
        .filter { it.mediaType != "movie" }
        .groupBy { it.seriesUrl }
        .values
        .toList()
        .sortedByDescending { group -> group.maxOfOrNull { it.createdAtMs } ?: 0L }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Offline Downloads",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "$totalCompleted ready offline • ${formatDesktopDownloadBytes(totalBytes)} used",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = "${allItems.size} items",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    OutlinedButton(onClick = {
                        runCatching {
                            if (java.awt.Desktop.isDesktopSupported()) {
                                java.awt.Desktop.getDesktop().open(DesktopOfflineDownloadManager.downloadsDir)
                            }
                        }
                    }) {
                        Text("📁 Open Folder")
                    }
                }
            }
        }

        if (seriesFolders.isNotEmpty()) {
            item {
                Text(
                    text = "Series Folders (${seriesFolders.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(seriesFolders, key = { it.first().seriesUrl }) { folderItems ->
                val head = folderItems.first()
                val sortedEps = folderItems.sortedWith(
                    compareBy({ it.seasonNumber ?: 0 }, { it.episodeNumber ?: it.episodeIndex }),
                )
                val isExpanded = expandedFolders[head.seriesUrl] ?: true
                val doneCount = sortedEps.count { it.status == DesktopDownloadStatus.Completed }
                val folderBytes = sortedEps.sumOf {
                    if (it.status == DesktopDownloadStatus.Completed) it.downloadedBytes else 0L
                }
                val hasError = sortedEps.any { it.status == DesktopDownloadStatus.Failed }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (hasError) Color(0x66EF4444) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedFolders[head.seriesUrl] = !isExpanded }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(50.dp)
                                    .height(70.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1A1D28)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (!head.posterUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = head.posterUrl,
                                        contentDescription = head.seriesTitle,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Text("📁", style = MaterialTheme.typography.titleLarge)
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "📁 ${head.seriesTitle}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$doneCount/${sortedEps.size} downloaded • ${formatDesktopDownloadBytes(folderBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (hasError) {
                                    Text(
                                        text = "Some episodes failed — click Switch Source",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFEF4444),
                                    )
                                }
                            }
                            Text(
                                text = if (isExpanded) "▾" else "▸",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (isExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                sortedEps.forEach { epItem ->
                                    DesktopDownloadEntryRow(
                                        item = epItem,
                                        onPlayOffline = onPlayOffline,
                                        onSwitchSource = onSwitchSourceForDownload,
                                        onDelete = { DesktopOfflineDownloadManager.remove(epItem.id) },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(onClick = { DesktopOfflineDownloadManager.removeSeriesFolder(head.seriesUrl) }) {
                                        Text("Delete Folder", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (movieItems.isNotEmpty()) {
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Movies (${movieItems.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(movieItems, key = { it.id }) { movie ->
                DesktopDownloadEntryRow(
                    item = movie,
                    onPlayOffline = onPlayOffline,
                    onSwitchSource = onSwitchSourceForDownload,
                    onDelete = { DesktopOfflineDownloadManager.remove(movie.id) },
                )
            }
        }
    }
}

@Composable
private fun DesktopDownloadEntryRow(
    item: DesktopDownloadItem,
    onPlayOffline: (DesktopDownloadItem) -> Unit,
    onSwitchSource: (DesktopDownloadItem) -> Unit,
    onDelete: () -> Unit,
) {
    val fileExists = item.localPath.isNotBlank() && File(item.localPath).exists()
    val isDone = item.status == DesktopDownloadStatus.Completed && fileExists
    val isFailed = item.status == DesktopDownloadStatus.Failed
    val isPaused = item.status == DesktopDownloadStatus.Paused
    val isDownloading = item.status == DesktopDownloadStatus.Downloading || item.status == DesktopDownloadStatus.Queued

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isDone -> Color(0xFF22C55E)
                                isFailed -> Color(0xFFEF4444)
                                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            isDone -> "✓"
                            isFailed -> "!"
                            isPaused -> "❚❚"
                            else -> "⬇"
                        },
                        color = if (isDone || isFailed) Color.White else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaLabel = buildString {
                        if (item.quality > 0) append("${item.quality}p")
                        if (item.streamName.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(item.streamName)
                        }
                    }
                    if (metaLabel.isNotBlank()) {
                        Text(
                            text = metaLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = when {
                            isDone -> "Downloaded • ${formatDesktopDownloadBytes(item.downloadedBytes)}"
                            item.status == DesktopDownloadStatus.Queued -> if (item.streamUrl.isBlank()) "Extracting stream link..." else "Queued — waiting for slot"
                            isDownloading -> {
                                val pct = (item.progressFraction * 100).toInt()
                                val spd = if (item.speedBytesPerSec > 0L) {
                                    " • ${formatDesktopDownloadBytes(item.speedBytesPerSec)}/s"
                                } else ""
                                if (item.segmentTotal > 0) {
                                    "Downloading $pct% • ${formatDesktopDownloadBytes(item.downloadedBytes)} (${item.segmentDone}/${item.segmentTotal} parts)$spd"
                                } else if (item.totalBytes > 0L) {
                                    "Downloading $pct% (${formatDesktopDownloadBytes(item.downloadedBytes)} / ${formatDesktopDownloadBytes(item.totalBytes)})$spd"
                                } else {
                                    "Downloading... ${formatDesktopDownloadBytes(item.downloadedBytes)}$spd"
                                }
                            }
                            isPaused -> "Paused • ${formatDesktopDownloadBytes(item.downloadedBytes)}${if (item.totalBytes > 0L) " / ${formatDesktopDownloadBytes(item.totalBytes)}" else ""}"
                            isFailed -> item.errorMessage ?: "Download failed"
                            else -> "Queued"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isFailed) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isDone) {
                        WhiteButton(text = "▶ Play Offline") { onPlayOffline(item) }
                        OutlinedButton(onClick = {
                            runCatching {
                                val f = File(item.localPath)
                                val folder = f.parentFile ?: DesktopOfflineDownloadManager.downloadsDir
                                if (java.awt.Desktop.isDesktopSupported()) {
                                    java.awt.Desktop.getDesktop().open(folder)
                                }
                            }
                        }) {
                            Text("Share / Folder")
                        }
                    } else if (item.streamUrl.isNotBlank()) {
                        OutlinedButton(onClick = { onPlayOffline(item) }) {
                            Text("▶ Play")
                        }
                    }
                    if (item.status == DesktopDownloadStatus.Downloading) {
                        OutlinedButton(onClick = { DesktopOfflineDownloadManager.pause(item.id) }) {
                            Text("Pause")
                        }
                    } else if ((isPaused || isFailed) && item.streamUrl.isNotBlank()) {
                        WhiteButton(text = "Resume") { DesktopOfflineDownloadManager.resume(item.id) }
                    }
                    if (isFailed) {
                        OutlinedButton(onClick = { onSwitchSource(item) }) {
                            Text("Switch Source")
                        }
                    } else if (item.episodeData.isNotBlank()) {
                        OutlinedButton(onClick = { onSwitchSource(item) }) {
                            Text("Change")
                        }
                    }
                    TextButton(onClick = onDelete) {
                        Text(if (isDownloading) "Cancel" else "Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (isDownloading) {
                if (item.segmentTotal > 0 || item.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { item.progressFraction },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                    )
                }
            }
        }
    }
}
