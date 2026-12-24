package com.lagradost.cloudstream4

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream4.compose.WhiteButton
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopDownloadsScreen(
    downloads: DesktopDownloads,
    onPlay: (DownloadShow, DownloadItem) -> Unit,
) {
    val state by downloads.state.collectAsState()
    val speeds by downloads.speeds.collectAsState()
    var folder by remember { mutableStateOf(DesktopDownloads.downloadFolder()) }
    var quality by remember { mutableStateOf(DesktopDownloads.qualityPref.get()) }
    var allAudio by remember { mutableStateOf(DesktopDownloads.allAudioPref.get()) }
    var removing by remember { mutableStateOf<DownloadItem?>(null) }

    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove this download?") },
            text = { Text("${state.shows[item.showUrl]?.name.orEmpty()} ${item.title}".trim() + "\n\nYou can keep the video file on your computer or delete it too.") },
            confirmButton = {
                TextButton(onClick = { downloads.remove(item.id, deleteFiles = true); removing = null }) {
                    Text("Delete the file", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { removing = null }) { Text("Cancel") }
                    TextButton(onClick = { downloads.remove(item.id, deleteFiles = false); removing = null }) { Text("Keep the file") }
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 8.dp, top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Quality up to", style = MaterialTheme.typography.labelLarge)
            listOf(2160 to "Best", 1080 to "1080p", 720 to "720p", 480 to "480p").forEach { (height, label) ->
                FilterChip(
                    selected = quality == height,
                    onClick = { quality = height; DesktopDownloads.qualityPref.set(height) },
                    label = { Text(label) },
                )
            }
            FilterChip(
                selected = allAudio,
                onClick = { allAudio = !allAudio; DesktopDownloads.allAudioPref.set(allAudio) },
                label = { Text(if (allAudio) "All audio languages" else "Main audio + English") },
            )
            OutlinedButton(onClick = { chooseFolder(folder)?.let { DesktopDownloads.setDownloadFolder(it); folder = it } }, shape = RoundedCornerShape(8.dp)) {
                Text("Folder: ${folder.path}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val active = state.items.count { it.state == DownloadState.Queued || it.state == DownloadState.Running }
            val stopped = state.items.count { it.state == DownloadState.Paused || it.state == DownloadState.Failed }
            if (active > 0) OutlinedButton(onClick = downloads::pauseAll, shape = RoundedCornerShape(8.dp)) { Text("Pause all") }
            if (stopped > 0) WhiteButton(text = "Resume all") { downloads.resumeAll() }
        }

        if (state.items.isEmpty()) {
            EmptyCard("No downloads yet", "Open a show and press ⬇ next to an episode, or \"⬇ Download season\" for all of them.")
            return@Column
        }
        // Unfinished shows first, then the newest
        val groups = remember(state) {
            state.items.groupBy { it.showUrl }.entries.sortedWith(
                compareBy<Map.Entry<String, List<DownloadItem>>> { (_, items) -> items.all { it.state == DownloadState.Done } }
                    .thenByDescending { (_, items) -> items.maxOf { it.addedAt } }
            )
        }
        ScrollColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { (url, items) ->
                val show = state.shows[url]
                item(key = "show_$url") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = show?.posterUrl, contentDescription = show?.name, contentScale = ContentScale.Crop,
                            modifier = Modifier.width(40.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        Column {
                            Text(show?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${items.count { it.state == DownloadState.Done }} of ${items.size} finished  •  ${size(items.sumOf { it.bytes })}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(items.sortedBy { it.episodeIndex }, key = { it.id }) { item ->
                    DownloadRow(
                        item = item,
                        speed = speeds[item.id],
                        onPlay = { show?.let { onPlay(it, item) } },
                        onPause = { downloads.pause(item.id) },
                        onResume = { downloads.resume(item.id) },
                        onRemove = { if (item.state == DownloadState.Done) removing = item else downloads.remove(item.id, deleteFiles = true) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    speed: Long?,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
) {
    val missing = item.state == DownloadState.Done && item.file?.let { File(it).isFile } != true
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.state == DownloadState.Running || item.state == DownloadState.Paused && item.bytes > 0) {
                    val fraction = item.fraction
                    if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    else if (item.state == DownloadState.Running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val percent = item.fraction?.let { "${(it * 100).toInt()}%" }
                Text(
                    text = when (item.state) {
                        DownloadState.Queued -> "Waiting"
                        DownloadState.Running -> if (item.bytes == 0L) "Looking for a working source..."
                        else listOfNotNull(percent, size(item.bytes), speed?.let { "${size(it)}/s" }).joinToString("  •  ")
                        DownloadState.Paused -> listOfNotNull("Paused", percent, item.bytes.takeIf { it > 0 }?.let(::size)).joinToString("  •  ")
                        DownloadState.Failed -> "Failed: ${item.error.orEmpty()}"
                        DownloadState.Done -> if (missing) "The file was moved or deleted" else size(item.bytes)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.state == DownloadState.Failed || missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                missing -> WhiteButton(text = "Download again", onClick = onResume)
                item.state == DownloadState.Done -> {
                    WhiteButton(text = "▶ Play", onClick = onPlay)
                    OutlinedButton(onClick = { item.file?.let { showInFolder(File(it)) } }, shape = RoundedCornerShape(8.dp)) { Text("Folder") }
                }
                item.state == DownloadState.Queued || item.state == DownloadState.Running ->
                    OutlinedButton(onClick = onPause, shape = RoundedCornerShape(8.dp)) { Text("Pause") }
                else -> WhiteButton(text = if (item.state == DownloadState.Failed) "Try again" else "Resume", onClick = onResume)
            }
            OutlinedButton(onClick = onRemove, shape = RoundedCornerShape(8.dp)) { Text("Remove") }
        }
    }
}

private fun chooseFolder(current: File): File? {
    val chooser = JFileChooser(current.takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))).apply {
        dialogTitle = "Download folder"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun showInFolder(file: File) {
    runCatching {
        if (System.getProperty("os.name").startsWith("Windows")) {
            // As two arguments, Explorer accepts spaces in the path this way
            Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", file.absolutePath))
        } else {
            Desktop.getDesktop().open(file.parentFile)
        }
    }
}

internal fun size(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(java.util.Locale.ENGLISH, bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(java.util.Locale.ENGLISH, bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}
