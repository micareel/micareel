package com.lagradost.micareel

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
import androidx.compose.material3.Button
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
import java.io.File

private fun formatDownloadBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format("%.2f GB", mb / 1024.0)
    } else {
        String.format("%.1f MB", mb)
    }
}

@Composable
fun AndroidDownloadsScreen(
    downloadManager: AndroidOfflineDownloadManager,
    onPlayOffline: (OfflineDownloadItem) -> Unit,
    onSwitchSourceForDownload: (OfflineDownloadItem) -> Unit,
) {
    val allItems by downloadManager.downloads.collectAsState()
    val expandedFolders = remember { mutableStateMapOf<String, Boolean>() }

    if (allItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("⬇", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "No Downloads Yet",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Open any movie or series and tap the Download button to watch offline. Series episodes are grouped in folders here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    val totalCompleted = allItems.count { it.status == OfflineDownloadStatus.Completed }
    val totalBytes = allItems.sumOf {
        if (it.status == OfflineDownloadStatus.Completed) it.downloadedBytes else 0L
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
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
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
                            text = "$totalCompleted ready offline • ${formatDownloadBytes(totalBytes)} used",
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
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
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
                val doneCount = sortedEps.count { it.status == OfflineDownloadStatus.Completed }
                val folderBytes = sortedEps.sumOf {
                    if (it.status == OfflineDownloadStatus.Completed) it.downloadedBytes else 0L
                }
                val hasError = sortedEps.any { it.status == OfflineDownloadStatus.Failed }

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
                        // Folder header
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
                                    text = "$doneCount/${sortedEps.size} downloaded • ${formatDownloadBytes(folderBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (hasError) {
                                    Text(
                                        text = "Some episodes failed — open to switch source",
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
                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                sortedEps.forEach { epItem ->
                                    DownloadEntryRow(
                                        item = epItem,
                                        onPlayOffline = onPlayOffline,
                                        onPause = { downloadManager.pause(epItem.id) },
                                        onResume = { downloadManager.resume(epItem.id) },
                                        onSwitchSource = onSwitchSourceForDownload,
                                        onDelete = { downloadManager.remove(epItem.id) },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(onClick = { downloadManager.removeSeriesFolder(head.seriesUrl) }) {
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
                DownloadEntryRow(
                    item = movie,
                    onPlayOffline = onPlayOffline,
                    onPause = { downloadManager.pause(movie.id) },
                    onResume = { downloadManager.resume(movie.id) },
                    onSwitchSource = onSwitchSourceForDownload,
                    onDelete = { downloadManager.remove(movie.id) },
                )
            }
        }
    }
}

@Composable
private fun DownloadEntryRow(
    item: OfflineDownloadItem,
    onPlayOffline: (OfflineDownloadItem) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSwitchSource: (OfflineDownloadItem) -> Unit,
    onDelete: () -> Unit,
) {
    val fileExists = item.localPath.isNotBlank() && File(item.localPath).exists()
    val isDone = item.status == OfflineDownloadStatus.Completed && fileExists
    val isFailed = item.status == OfflineDownloadStatus.Failed
    val isPaused = item.status == OfflineDownloadStatus.Paused
    val isDownloading = item.status == OfflineDownloadStatus.Downloading || item.status == OfflineDownloadStatus.Queued

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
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
                // Status badge / tick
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
                            isDone -> "Downloaded • ${formatDownloadBytes(item.downloadedBytes)}"
                            item.status == OfflineDownloadStatus.Queued -> if (item.streamUrl.isBlank()) "Extracting stream link..." else "Queued — waiting for slot"
                            isDownloading -> {
                                val pct = (item.progressFraction * 100).toInt()
                                val spd = if (item.speedBytesPerSec > 0L) {
                                    " • ${formatDownloadBytes(item.speedBytesPerSec)}/s"
                                } else ""
                                if (item.segmentTotal > 0) {
                                    "Downloading $pct% • ${formatDownloadBytes(item.downloadedBytes)} (${item.segmentDone}/${item.segmentTotal} parts)$spd"
                                } else if (item.totalBytes > 0L) {
                                    "Downloading $pct% (${formatDownloadBytes(item.downloadedBytes)} / ${formatDownloadBytes(item.totalBytes)})$spd"
                                } else {
                                    "Downloading... ${formatDownloadBytes(item.downloadedBytes)}$spd"
                                }
                            }
                            isPaused -> "Paused • ${formatDownloadBytes(item.downloadedBytes)}${if (item.totalBytes > 0L) " / ${formatDownloadBytes(item.totalBytes)}" else ""}"
                            isFailed -> item.errorMessage ?: "Download failed"
                            else -> "Queued"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isFailed) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isDone) {
                    val shareCtx = androidx.compose.ui.platform.LocalContext.current
                    Button(
                        onClick = { onPlayOffline(item) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("▶ Play Offline") }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val file = File(item.localPath)
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    shareCtx,
                                    "${shareCtx.packageName}.fileprovider",
                                    file,
                                )
                                val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = if (file.extension.equals("ts", ignoreCase = true)) "video/mp2t" else "video/mp4"
                                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                shareCtx.startActivity(
                                    android.content.Intent.createChooser(sendIntent, "Share ${item.title}").apply {
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    },
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Share") }
                } else if (item.streamUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onPlayOffline(item) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("▶ Play") }
                }
                if (item.status == OfflineDownloadStatus.Downloading) {
                    OutlinedButton(
                        onClick = onPause,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Pause") }
                } else if ((isPaused || isFailed) && item.streamUrl.isNotBlank()) {
                    Button(
                        onClick = onResume,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("Resume") }
                }
                if (isFailed) {
                    OutlinedButton(
                        onClick = { onSwitchSource(item) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Switch") }
                } else if (item.episodeData.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onSwitchSource(item) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Change") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDelete) {
                    Text(if (isDownloading) "Cancel" else "Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
