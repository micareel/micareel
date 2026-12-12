package com.lagradost.micareel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import com.lagradost.cloudstream4.viewmodels.ExtensionsAction
import com.lagradost.cloudstream4.viewmodels.ExtensionsViewModel2
import com.lagradost.cloudstream4.viewmodels.PluginStatus
import com.lagradost.cloudstream4.viewmodels.RepositoryInfo
import kotlinx.coroutines.launch

enum class AndroidTab(val label: String, val iconGlyph: String) {
    Home("Home", "⌂"),
    Search("Search", "⌕"),
    Library("Library", "★"),
    Extensions("Extensions", "⊞"),
}

private data class PendingAndroidStreamChoice(
    val title: String,
    val links: List<ExtractorLink>,
    val subtitles: List<SubtitleFile>,
    val episodes: List<Episode> = emptyList(),
    val epIndex: Int = -1,
    val mediaItem: SearchResponse,
    val source: AndroidSource,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MicaReelAndroidRoot(
    themeMode: CloudStreamThemeMode,
    onThemeModeChange: (CloudStreamThemeMode) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val repoManager = remember(context) { AndroidRepositoryManager(context) }
    val appSettings = rememberAppSettings()
    val extensionsVm = remember(repoManager, appSettings) { ExtensionsViewModel2(appSettings, repoManager) }
    val mediaRepo = remember(context) { AndroidMediaRepository(context) }
    val libraryStore = remember(context) { AndroidLibraryStore(context) }

    LaunchedEffect(extensionsVm) {
        extensionsVm.onAction(ExtensionsAction.Init)
    }

    val extState by extensionsVm.state.collectAsState()
    val libraryState by libraryStore.state.collectAsState()

    val downloadedPlugins = remember(extState.plugins) {
        extState.plugins.data.values.filter { !it.downloadLocation.isNullOrBlank() }
    }
    val sources = remember(downloadedPlugins) { mediaRepo.availableSources(downloadedPlugins) }
    var activeSource by remember { mutableStateOf<AndroidSource>(AndroidSource.Tmdb) }
    LaunchedEffect(sources) {
        if (sources.none { it.id == activeSource.id }) {
            activeSource = sources.firstOrNull() ?: AndroidSource.Tmdb
        }
    }

    var currentTab by remember { mutableStateOf(AndroidTab.Home) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAddRepoDialog by remember { mutableStateOf(false) }

    var selectedPreview by remember { mutableStateOf<Pair<SearchResponse, AndroidSource>?>(null) }
    var pendingStreamChoice by remember { mutableStateOf<PendingAndroidStreamChoice?>(null) }
    var activePlayerRequest by remember { mutableStateOf<AndroidPlayerRequest?>(null) }
    var isExtracting by remember { mutableStateOf(false) }
    var extractionMessage by remember { mutableStateOf<String?>(null) }

    // Active full-screen player
    val playerReq = activePlayerRequest
    if (playerReq != null) {
        AndroidInbuiltPlayerScreen(
            request = playerReq,
            repository = mediaRepo,
            libraryStore = libraryStore,
            onBack = { activePlayerRequest = null },
        )
        return
    }

    fun launchStreamExtraction(
        item: SearchResponse,
        source: AndroidSource,
        title: String,
        data: String,
        episodes: List<Episode> = emptyList(),
        epIndex: Int = -1,
    ) {
        isExtracting = true
        extractionMessage = null
        scope.launch {
            runCatching { mediaRepo.loadLinks(source, data) }
                .onSuccess { extracted ->
                    isExtracting = false
                    if (extracted.links.isEmpty()) {
                        extractionMessage = "No playable streams found for $title"
                    } else if (extracted.links.size == 1) {
                        val link = extracted.links.first()
                        activePlayerRequest = AndroidPlayerRequest(
                            title = title,
                            links = extracted.links,
                            subtitles = extracted.subtitles,
                            initialLink = link,
                            initialSubtitle = extracted.subtitles.firstOrNull(),
                            seriesName = item.name,
                            episodes = episodes,
                            currentEpisodeIndex = epIndex,
                            source = source,
                            mediaItem = item,
                        )
                    } else {
                        pendingStreamChoice = PendingAndroidStreamChoice(
                            title = title,
                            links = extracted.links,
                            subtitles = extracted.subtitles,
                            episodes = episodes,
                            epIndex = epIndex,
                            mediaItem = item,
                            source = source,
                        )
                    }
                }
                .onFailure { err ->
                    isExtracting = false
                    extractionMessage = err.message ?: "Failed to extract streams"
                }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("MicaReel", fontWeight = FontWeight.Bold)
                        FilterChip(
                            selected = true,
                            onClick = { showSourcePicker = true },
                            label = {
                                Text(
                                    activeSource.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { showSettings = true }) {
                        Text("Settings")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                AndroidTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Text(tab.iconGlyph, style = MaterialTheme.typography.titleMedium) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (currentTab) {
                AndroidTab.Home -> AndroidHomeScreen(
                    source = activeSource,
                    mediaRepo = mediaRepo,
                    libraryState = libraryState,
                    onItemClick = { item, src -> selectedPreview = item to src },
                )

                AndroidTab.Search -> AndroidSearchScreen(
                    sources = sources,
                    mediaRepo = mediaRepo,
                    onItemClick = { item, src -> selectedPreview = item to src },
                )

                AndroidTab.Library -> AndroidLibraryScreen(
                    libraryState = libraryState,
                    sources = sources,
                    onItemClick = { item, src -> selectedPreview = item to src },
                    onClearHistory = { libraryStore.clearHistory() },
                )

                AndroidTab.Extensions -> AndroidExtensionsScreen(
                    extensionsVm = extensionsVm,
                    onAddRepoClick = { showAddRepoDialog = true },
                )
            }

            if (isExtracting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text("Fetching stream links...")
                        }
                    }
                }
            }
        }
    }

    // Details dialog
    selectedPreview?.let { (item, src) ->
        AndroidDetailsDialog(
            item = item,
            source = src,
            mediaRepo = mediaRepo,
            libraryStore = libraryStore,
            onDismiss = { selectedPreview = null },
            onPlayMovie = { title, data ->
                selectedPreview = null
                launchStreamExtraction(item, src, title, data)
            },
            onPlayEpisode = { title, ep, allEps, idx ->
                selectedPreview = null
                launchStreamExtraction(item, src, title, ep.data, allEps, idx)
            },
        )
    }

    // Stream Picker dialog
    pendingStreamChoice?.let { choice ->
        AlertDialog(
            onDismissRequest = { pendingStreamChoice = null },
            title = { Text("Choose Stream") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(choice.links) { _, link ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pendingStreamChoice = null
                                    activePlayerRequest = AndroidPlayerRequest(
                                        title = choice.title,
                                        links = choice.links,
                                        subtitles = choice.subtitles,
                                        initialLink = link,
                                        initialSubtitle = choice.subtitles.firstOrNull(),
                                        seriesName = choice.mediaItem.name,
                                        episodes = choice.episodes,
                                        currentEpisodeIndex = choice.epIndex,
                                        source = choice.source,
                                        mediaItem = choice.mediaItem,
                                    )
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(link.name.ifBlank { link.source }, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = buildString {
                                        append(link.source)
                                        if (link.isM3u8) append(" • HLS")
                                        if (link.isDash) append(" • DASH")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingStreamChoice = null }) { Text("Cancel") }
            },
        )
    }

    // Source picker dialog
    if (showSourcePicker) {
        AlertDialog(
            onDismissRequest = { showSourcePicker = false },
            title = { Text("Select Provider") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sources) { src ->
                        val selected = src.id == activeSource.id
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeSource = src
                                    showSourcePicker = false
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(src.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(src.subtitle, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSourcePicker = false }) { Text("Close") }
            },
        )
    }

    // Settings dialog
    if (showSettings) {
        var currentDoh by remember { mutableStateOf(AndroidNetworkConfig.currentProvider()) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("MicaReel Settings") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Theme", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CloudStreamThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                label = { Text(mode.name) },
                            )
                        }
                    }

                    Text("DNS-over-HTTPS (DoH)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AndroidDohProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = currentDoh == provider,
                                onClick = {
                                    currentDoh = provider
                                    AndroidNetworkConfig.setProvider(provider)
                                },
                                label = { Text(provider.label) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) { Text("Done") }
            },
        )
    }

    if (showAddRepoDialog) {
        var repoName by remember { mutableStateOf("") }
        var repoUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddRepoDialog = false },
            title = { Text("Add Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = repoName,
                        onValueChange = { repoName = it },
                        label = { Text("Name (optional)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = repoUrl,
                        onValueChange = { repoUrl = it },
                        label = { Text("Repository URL or shortcode") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val url = repoUrl.trim()
                        if (url.isNotEmpty()) {
                            val name = repoName.trim().ifBlank { "Repository" }
                            scope.launch {
                                repoManager.updateRepositoryInfo(RepositoryInfo(null, name, url, null))
                                extensionsVm.onAction(ExtensionsAction.Init)
                            }
                            showAddRepoDialog = false
                        }
                    },
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRepoDialog = false }) { Text("Cancel") }
            },
        )
    }

    extractionMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { extractionMessage = null },
            title = { Text("Notice") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { extractionMessage = null }) { Text("OK") }
            },
        )
    }
}

@Composable
private fun AndroidHomeScreen(
    source: AndroidSource,
    mediaRepo: AndroidMediaRepository,
    libraryState: AndroidLibraryState,
    onItemClick: (SearchResponse, AndroidSource) -> Unit,
) {
    var rows by remember(source) { mutableStateOf<List<HomePageList>>(emptyList()) }
    var loading by remember(source) { mutableStateOf(true) }
    var errorMsg by remember(source) { mutableStateOf<String?>(null) }

    LaunchedEffect(source) {
        loading = true
        errorMsg = null
        val cached = mediaRepo.getDiskCachedHomeRows(source)
        if (!cached.isNullOrEmpty()) {
            rows = cached
            loading = false
        }
        runCatching { mediaRepo.loadHome(source, forceRefresh = cached != null) }
            .onSuccess { fresh ->
                if (fresh.isNotEmpty()) rows = fresh
                loading = false
            }
            .onFailure { err ->
                if (rows.isEmpty()) errorMsg = err.message ?: "Failed to load home"
                loading = false
            }
    }

    if (loading && rows.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (errorMsg != null && rows.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(errorMsg.orEmpty(), color = MaterialTheme.colorScheme.error)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (libraryState.history.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Continue Watching",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(libraryState.history.take(15)) { entry ->
                            PosterCard(
                                title = entry.name,
                                posterUrl = entry.posterUrl,
                                badge = entry.episodeTitle,
                                onClick = { onItemClick(entry.toSearchResponse(), source) },
                            )
                        }
                    }
                }
            }
        }

        items(rows) { section ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = section.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(section.list) { item ->
                        PosterCard(
                            title = item.name,
                            posterUrl = item.posterUrl,
                            onClick = { onItemClick(item, source) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidSearchScreen(
    sources: List<AndroidSource>,
    mediaRepo: AndroidMediaRepository,
    onItemClick: (SearchResponse, AndroidSource) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var submittedQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AndroidTaggedSearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    LaunchedEffect(submittedQuery, sources) {
        if (submittedQuery.isBlank()) {
            results = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        mediaRepo.searchAllSourcesFlow(submittedQuery, sources).collect { list ->
            results = list
        }
        searching = false
    }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search movies, series, anime...") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { submittedQuery = query.trim() }) {
                Text("Go")
            }
        }

        if (searching && results.isEmpty()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 110.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(results) { tagged ->
                PosterCard(
                    title = tagged.item.name,
                    posterUrl = tagged.item.posterUrl,
                    badge = tagged.source.displayName,
                    onClick = { onItemClick(tagged.item, tagged.source) },
                )
            }
        }
    }
}

@Composable
private fun AndroidLibraryScreen(
    libraryState: AndroidLibraryState,
    sources: List<AndroidSource>,
    onItemClick: (SearchResponse, AndroidSource) -> Unit,
    onClearHistory: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("History", "Watchlist", "Favorites")

    fun resolveSource(sourceId: String): AndroidSource =
        sources.firstOrNull { it.id == sourceId } ?: AndroidSource.Tmdb

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        label = { Text(label) },
                    )
                }
            }
            if (selectedTab == 0 && libraryState.history.isNotEmpty()) {
                TextButton(onClick = onClearHistory) { Text("Clear") }
            }
        }

        when (selectedTab) {
            0 -> {
                if (libraryState.history.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No watch history yet")
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(libraryState.history) { entry ->
                            PosterCard(
                                title = entry.name,
                                posterUrl = entry.posterUrl,
                                badge = entry.episodeTitle ?: entry.sourceName,
                                onClick = { onItemClick(entry.toSearchResponse(), resolveSource(entry.sourceId)) },
                            )
                        }
                    }
                }
            }

            else -> {
                val colName = if (selectedTab == 1) "Watchlist" else "Favorites"
                val itemsList = libraryState.collections[colName].orEmpty()
                if (itemsList.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No items in $colName")
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(itemsList) { saved ->
                            PosterCard(
                                title = saved.name,
                                posterUrl = saved.posterUrl,
                                badge = saved.sourceName,
                                onClick = { onItemClick(saved.toSearchResponse(), resolveSource(saved.sourceId)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidExtensionsScreen(
    extensionsVm: ExtensionsViewModel2,
    onAddRepoClick: () -> Unit,
) {
    val state by extensionsVm.state.collectAsState()
    var search by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = {
                    search = it
                    extensionsVm.onAction(ExtensionsAction.Search(it))
                },
                placeholder = { Text("Search extensions...") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onAddRepoClick) {
                Text("+ Repo")
            }
        }

        val repos = state.repositories.data.values.toList()
        val allPlugins = state.plugins.data.values.toList()

        if (repos.isEmpty() && allPlugins.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No repositories added yet")
                    Button(onClick = onAddRepoClick) { Text("Add Repository") }
                }
            }
            return
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            repos.forEach { repo ->
                item(key = "repo_${repo.uuid}") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(repo.info.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    repo.info.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = {
                                    extensionsVm.onAction(ExtensionsAction.DeleteRepository(repo.uuid))
                                },
                            ) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }

            items(
                items = allPlugins.filter {
                    search.isBlank() || it.info.name.contains(search, ignoreCase = true)
                },
                key = { "${it.repository}_${it.info.internalName}" },
            ) { plugin ->
                val downloaded = !plugin.downloadLocation.isNullOrBlank()
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(plugin.info.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            val desc = plugin.info.language ?: plugin.info.description.orEmpty()
                            if (desc.isNotBlank()) {
                                Text(desc, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        when (plugin.status) {
                            is PluginStatus.Downloading -> {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                            else -> {
                                if (downloaded) {
                                    OutlinedButton(
                                        onClick = {
                                            extensionsVm.onAction(ExtensionsAction.DeletePlugin(plugin.repository))
                                        },
                                    ) {
                                        Text("Delete")
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            extensionsVm.onAction(ExtensionsAction.DownloadPlugin(plugin.repository))
                                        },
                                    ) {
                                        Text("Install")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidDetailsDialog(
    item: SearchResponse,
    source: AndroidSource,
    mediaRepo: AndroidMediaRepository,
    libraryStore: AndroidLibraryStore,
    onDismiss: () -> Unit,
    onPlayMovie: (title: String, data: String) -> Unit,
    onPlayEpisode: (title: String, ep: Episode, allEps: List<Episode>, index: Int) -> Unit,
) {
    var details by remember(item, source) { mutableStateOf<LoadResponse?>(null) }
    var loading by remember(item, source) { mutableStateOf(true) }
    val libState by libraryStore.state.collectAsState()
    val inWatchlist = libState.collections["Watchlist"]?.any { it.url == item.url } == true
    val inFavorites = libState.collections["Favorites"]?.any { it.url == item.url } == true

    LaunchedEffect(item, source) {
        loading = true
        details = runCatching { mediaRepo.loadDetails(source, item.url) }.getOrNull()
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(details?.name ?: item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            if (loading) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val loaded = details
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = inWatchlist,
                            onClick = { libraryStore.toggleBookmark(item, source, "Watchlist") },
                            label = { Text(if (inWatchlist) "✓ Watchlist" else "+ Watchlist") },
                        )
                        FilterChip(
                            selected = inFavorites,
                            onClick = { libraryStore.toggleBookmark(item, source, "Favorites") },
                            label = { Text(if (inFavorites) "♥ Favorited" else "♡ Favorite") },
                        )
                    }

                    loaded?.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                        Text(plot, style = MaterialTheme.typography.bodySmall)
                    }

                    when (loaded) {
                        is MovieLoadResponse -> {
                            Button(
                                onClick = { onPlayMovie(loaded.name, loaded.dataUrl) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("▶ Play Movie")
                            }
                        }

                        is TvSeriesLoadResponse -> {
                            val eps = loaded.episodes
                            Text("Episodes (${eps.size})", style = MaterialTheme.typography.titleSmall)
                            eps.forEachIndexed { idx, ep ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val epTitle = buildString {
                                                append(loaded.name)
                                                ep.season?.let { append(" • S$it") }
                                                append("E${ep.episode ?: (idx + 1)}")
                                                ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                            }
                                            onPlayEpisode(epTitle, ep, eps, idx)
                                        },
                                ) {
                                    Text(
                                        text = buildString {
                                            ep.season?.let { append("S$it ") }
                                            append("E${ep.episode ?: (idx + 1)}")
                                            ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                        },
                                        modifier = Modifier.padding(10.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }

                        else -> {
                            Button(
                                onClick = { onPlayMovie(item.name, item.url) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("▶ Play")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun PosterCard(
    title: String,
    posterUrl: String?,
    badge: String? = null,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .width(120.dp)
            .clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            if (!posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC000000)),
                        )
                    )
                    .padding(6.dp),
            ) {
                Column {
                    if (!badge.isNullOrBlank()) {
                        Text(
                            text = badge,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
