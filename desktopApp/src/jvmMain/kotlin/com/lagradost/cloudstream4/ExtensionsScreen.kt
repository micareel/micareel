package com.lagradost.cloudstream4

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream4.compose.WhiteButton
import com.lagradost.cloudstream4.viewmodels.AddRepositoryDialog
import com.lagradost.cloudstream4.viewmodels.ExtensionsAction
import com.lagradost.cloudstream4.viewmodels.ExtensionsViewModel2
import com.lagradost.cloudstream4.viewmodels.Plugin
import com.lagradost.cloudstream4.viewmodels.PluginStatus
import com.lagradost.cloudstream4.viewmodels.Repository
import com.lagradost.cloudstream4.viewmodels.RepositoryStatus
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private enum class PluginInstallFilter(val label: String) {
    All("All"),
    Installed("Installed"),
    Available("Not Installed"),
}

@Composable
fun DesktopExtensionsScreen(
    viewModel: ExtensionsViewModel2,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val repositories = remember(state.repositories) {
        state.repositories.sorted.mapNotNull { state.repositories.data[it] }
    }
    val selectedRepoUuid = state.pluginFilter.repository
    val allPlugins = remember(state.plugins, selectedRepoUuid) {
        val raw = state.plugins.sorted.mapNotNull { state.plugins.data[it] }
        if (selectedRepoUuid != null) {
            raw
        } else {
            val repoPaths = raw.asSequence()
                .filter { it.source != null && !it.downloadLocation.isNullOrBlank() }
                .map { it.downloadLocation!!.lowercase() }
                .toHashSet()
            val repoInternalNames = raw.asSequence()
                .filter { it.source != null }
                .map { it.info.internalName.lowercase() }
                .toHashSet()
            raw.filter { plugin ->
                if (plugin.source != null) {
                    true
                } else {
                    val loc = plugin.downloadLocation?.lowercase()
                    val dupByPath = loc != null && loc in repoPaths
                    val dupByName = plugin.info.internalName.lowercase() in repoInternalNames
                    !dupByPath && !dupByName
                }
            }
        }
    }

    var installFilter by remember { mutableStateOf(PluginInstallFilter.All) }
    var selectedLanguage by remember { mutableStateOf<String?>(null) }
    var actionFeedback by remember { mutableStateOf<String?>(null) }

    val availableLanguages = remember(allPlugins) {
        allPlugins
            .mapNotNull { it.info.language?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
    }

    val installedCount = remember(allPlugins) {
        allPlugins.count { it.downloadLocation != null }
    }

    val filteredPlugins = remember(allPlugins, installFilter, selectedLanguage) {
        allPlugins.filter { plugin ->
            val matchesInstall = when (installFilter) {
                PluginInstallFilter.All -> true
                PluginInstallFilter.Installed -> plugin.downloadLocation != null
                PluginInstallFilter.Available -> plugin.downloadLocation == null
            }
            val matchesLang = selectedLanguage == null ||
                plugin.info.language?.trim()?.uppercase() == selectedLanguage
            matchesInstall && matchesLang
        }
    }

    val installLocalCs3 = remember(viewModel) {
        {
            val file = pickLocalCs3File()
            if (file != null) {
                val extensionsDir = File(DesktopRepositoryManager.defaultDataDir(), "Extensions").apply { mkdirs() }
                val target = File(extensionsDir, file.name)
                runCatching {
                    Files.copy(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    viewModel.onAction(ExtensionsAction.Init)
                    actionFeedback = "Installed local extension: ${file.name}"
                }.onFailure { err ->
                    actionFeedback = "Failed to install ${file.name}: ${err.message}"
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Search + Actions toolbar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.pluginFilter.query.query,
                onValueChange = { viewModel.onAction(ExtensionsAction.Search(it)) },
                placeholder = { Text("Search plugins by name, author, or description...") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                trailingIcon = {
                    if (state.pluginFilter.query.query.isNotEmpty()) {
                        TextButton(onClick = { viewModel.onAction(ExtensionsAction.ClearPluginSearch) }) {
                            Text("✕")
                        }
                    }
                },
                modifier = Modifier.weight(1f),
            )
            WhiteButton(text = "+ Add Repo") {
                viewModel.onAction(ExtensionsAction.SetRepositoryDialog(AddRepositoryDialog()))
            }
            OutlinedButton(
                onClick = installLocalCs3,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("+ Local .cs3")
            }
            val missingVisible = remember(filteredPlugins) {
                filteredPlugins.filter { it.downloadLocation == null && it.status !is PluginStatus.Downloading }
            }
            if (missingVisible.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        missingVisible.forEach { plugin ->
                            viewModel.onAction(ExtensionsAction.DownloadPlugin(plugin.uuid))
                        }
                        actionFeedback = "Installing ${missingVisible.size} extension(s)..."
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Install All (${missingVisible.size})")
                }
            }
            if (state.derivedRepositoryState.downloadedAndEnabled > 0) {
                OutlinedButton(
                    onClick = {
                        viewModel.onAction(ExtensionsAction.UpdateAllPlugins)
                        actionFeedback = "Checking updates for installed extensions..."
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Update All")
                }
            }
            OutlinedButton(
                onClick = {
                    val dir = File(DesktopRepositoryManager.defaultDataDir(), "Extensions").apply { mkdirs() }
                    runCatching {
                        if (Desktop.isDesktopSupported()) {
                            Desktop.getDesktop().open(dir)
                        }
                    }
                },
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Folder")
            }
        }

        // Summary + Install/Language filter strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(PluginInstallFilter.entries) { filter ->
                    val label = when (filter) {
                        PluginInstallFilter.All -> "All (${allPlugins.size})"
                        PluginInstallFilter.Installed -> "Installed ($installedCount)"
                        PluginInstallFilter.Available -> "Not Installed (${(allPlugins.size - installedCount).coerceAtLeast(0)})"
                    }
                    FilterChip(
                        selected = installFilter == filter,
                        onClick = { installFilter = filter },
                        label = { Text(label) },
                    )
                }

                if (availableLanguages.size > 1) {
                    item(key = "lang_all") {
                        FilterChip(
                            selected = selectedLanguage == null,
                            onClick = { selectedLanguage = null },
                            label = { Text("Any Lang") },
                        )
                    }
                    items(availableLanguages, key = { "lang_$it" }) { lang ->
                        FilterChip(
                            selected = selectedLanguage == lang,
                            onClick = {
                                selectedLanguage = if (selectedLanguage == lang) null else lang
                            },
                            label = { Text(lang) },
                        )
                    }
                }
            }

            actionFeedback?.let { msg ->
                Spacer(Modifier.width(12.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Repository filter strip
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "all_repos") {
                FilterChip(
                    selected = selectedRepoUuid == null,
                    onClick = { viewModel.onAction(ExtensionsAction.SelectRepository(null)) },
                    label = { Text("All Repos (${repositories.size})") },
                )
            }
            items(repositories, key = { it.uuid.toString() }) { repo ->
                RepositoryChip(
                    repository = repo,
                    selected = selectedRepoUuid == repo.uuid,
                    onSelect = { viewModel.onAction(ExtensionsAction.SelectRepository(repo.uuid)) },
                    onReload = { viewModel.onAction(ExtensionsAction.ReloadRepository(repo.uuid)) },
                    onDelete = { viewModel.onAction(ExtensionsAction.DeleteRepository(repo.uuid)) },
                )
            }
        }

        // Plugins grid or empty state
        if (filteredPlugins.isEmpty()) {
            EmptyExtensionsCard(
                hasRepos = repositories.any { it.sortingOrder >= 0 },
                hasQuery = state.pluginFilter.query.query.isNotBlank() ||
                    installFilter != PluginInstallFilter.All ||
                    selectedLanguage != null,
                onAddRepo = { viewModel.onAction(ExtensionsAction.SetRepositoryDialog(AddRepositoryDialog())) },
                onInstallLocal = installLocalCs3,
                onClearQuery = {
                    viewModel.onAction(ExtensionsAction.ClearPluginSearch)
                    installFilter = PluginInstallFilter.All
                    selectedLanguage = null
                },
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 310.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(filteredPlugins, key = { it.uuid.toString() }) { plugin ->
                    PluginFluentCard(
                        plugin = plugin,
                        onDownload = { viewModel.onAction(ExtensionsAction.DownloadPlugin(plugin.uuid)) },
                        onDelete = { viewModel.onAction(ExtensionsAction.DeletePlugin(plugin.uuid)) },
                        onCancel = { viewModel.onAction(ExtensionsAction.CancelPluginDownloader(plugin.uuid)) },
                    )
                }
            }
        }
    }

    // Add Repository Dialog
    state.addDialog?.let { dialog ->
        var urlInput by remember(dialog) { mutableStateOf(dialog.url) }
        val submitRepo = {
            if (!dialog.loading && urlInput.isNotBlank()) {
                viewModel.onAction(ExtensionsAction.DownloadRepositoryWithDialog(urlInput.trim()))
            }
        }
        AlertDialog(
            onDismissRequest = {
                if (!dialog.loading) {
                    viewModel.onAction(ExtensionsAction.SetRepositoryDialog(null))
                }
            },
            title = { Text("Add Extension Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Paste a repository JSON URL, cloudstreamrepo:// link, or shortcode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        placeholder = { Text("https://example.com/repo.json") },
                        singleLine = true,
                        enabled = !dialog.loading,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitRepo() }),
                        trailingIcon = {
                            TextButton(
                                enabled = !dialog.loading,
                                onClick = {
                                    readClipboardText()?.let { pasted ->
                                        urlInput = pasted.trim()
                                    }
                                },
                            ) {
                                Text("Paste")
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (dialog.loading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Fetching repository & plugin list...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    dialog.error?.let { err ->
                        Text(
                            text = err.message ?: "Failed to load repository",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                WhiteButton(text = if (dialog.loading) "Adding..." else "Add Repository") {
                    submitRepo()
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        enabled = !dialog.loading,
                        onClick = {
                            viewModel.onAction(ExtensionsAction.SetRepositoryDialog(null))
                            installLocalCs3()
                        },
                    ) {
                        Text("Install .cs3")
                    }
                    TextButton(
                        enabled = !dialog.loading,
                        onClick = { viewModel.onAction(ExtensionsAction.SetRepositoryDialog(null)) },
                    ) {
                        Text("Cancel")
                    }
                }
            },
        )
    }
}

private fun pickLocalCs3File(): File? = runCatching {
    val dialog = FileDialog(null as Frame?, "Select .cs3 Extension", FileDialog.LOAD).apply {
        setFilenameFilter { _, name -> name.endsWith(".cs3", ignoreCase = true) }
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val fileName = dialog.file ?: return null
    File(dir, fileName).takeIf { it.exists() && it.isFile }
}.getOrNull()

private fun readClipboardText(): String? = runCatching {
    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
    if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
        clipboard.getData(DataFlavor.stringFlavor) as? String
    } else {
        null
    }
}.getOrNull()

private fun formatBytes(bytes: Long?): String? {
    if (bytes == null || bytes <= 0L) return null
    val kb = bytes / 1024.0
    return if (kb < 1024.0) {
        "${kb.toInt().coerceAtLeast(1)} KB"
    } else {
        String.format("%.1f MB", kb / 1024.0)
    }
}

@Composable
private fun RepositoryChip(
    repository: Repository,
    selected: Boolean,
    onSelect: () -> Unit,
    onReload: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
        onClick = onSelect,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (repository.status) {
                RepositoryStatus.Loading -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                is RepositoryStatus.Failure -> Text("!", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                RepositoryStatus.Success -> Unit
            }
            Text(
                text = repository.info.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (repository.sortingOrder >= 0) {
                TextButton(
                    onClick = onReload,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(24.dp),
                ) {
                    Text("↻", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(24.dp),
                ) {
                    Text("✕", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginFluentCard(
    plugin: Plugin,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val isDownloaded = plugin.downloadLocation != null
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (isDownloaded) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isDownloaded) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = plugin.info.name.firstOrNull()?.uppercase() ?: "?",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isDownloaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = plugin.info.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildList {
                        add("v${plugin.info.version}")
                        plugin.info.language?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
                        formatBytes(plugin.source?.size)?.let { add(it) }
                        if (plugin.info.authors.isNotEmpty()) add(plugin.info.authors.joinToString(", "))
                    }.joinToString(" • ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PluginStatusBadge(status = plugin.info.status)
                    if (isDownloaded) {
                        Text(
                            text = "Installed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            plugin.info.description?.takeIf { it.isNotBlank() }?.let { desc ->
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (plugin.info.tvTypes.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    plugin.info.tvTypes.take(4).forEach { type ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = type.name,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            when (val status = plugin.status) {
                is PluginStatus.Downloading -> {
                    val fraction = status.total?.takeIf { it > 0 }?.let {
                        (status.progress.toFloat() / it.toFloat()).coerceIn(0f, 1f)
                    }
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel Download")
                    }
                }
                is PluginStatus.Failed -> {
                    Text(
                        text = status.cause.message ?: "Download failed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (plugin.source != null) {
                        WhiteButton(text = "Retry Download", modifier = Modifier.fillMaxWidth(), onClick = onDownload)
                    }
                }
                PluginStatus.Idle -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isDownloaded) {
                            OutlinedButton(
                                onClick = onDelete,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("Remove")
                            }
                        }
                        if (plugin.source != null) {
                            WhiteButton(
                                text = if (isDownloaded) "Re-download" else "Download",
                                modifier = Modifier.weight(1f),
                                onClick = onDownload,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginStatusBadge(status: Int) {
    val (label, color) = when (status) {
        0 -> "Down" to Color(0xFFD32F2F)
        1 -> "OK" to Color(0xFF2E7D32)
        2 -> "Slow" to Color(0xFFED6C02)
        3 -> "Beta" to Color(0xFF0288D1)
        else -> "Unknown" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.16f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun EmptyExtensionsCard(
    hasRepos: Boolean,
    hasQuery: Boolean,
    onAddRepo: () -> Unit,
    onInstallLocal: () -> Unit,
    onClearQuery: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.width(500.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = when {
                        hasQuery -> "No matching plugins"
                        hasRepos -> "No plugins found in selected repository"
                        else -> "No repositories added yet"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = when {
                        hasQuery -> "Try clearing your search or status/language filters."
                        hasRepos -> "Reload the repository or select another repository."
                        else -> "Add a repository URL / shortcode, or install a local .cs3 file directly on Windows."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (hasQuery) {
                        WhiteButton(text = "Clear Filters", onClick = onClearQuery)
                    } else {
                        WhiteButton(text = "+ Add Repository", onClick = onAddRepo)
                        OutlinedButton(onClick = onInstallLocal, shape = RoundedCornerShape(10.dp)) {
                            Text("+ Install Local .cs3")
                        }
                    }
                }
            }
        }
    }
}
