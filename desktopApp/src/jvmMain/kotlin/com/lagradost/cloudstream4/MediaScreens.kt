package com.lagradost.cloudstream4

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream4.compose.WhiteButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

private enum class SearchTypeFilter(val label: String) {
    All("All"),
    Movies("Movies"),
    Series("TV Series"),
}

private enum class StreamDialogMode {
    Play,
    Download,
}

@Composable
fun DesktopHomeScreen(
    repository: DesktopMediaRepository,
    libraryStore: DesktopLibraryStore,
    availableSources: List<DesktopSource>,
    selectedSource: DesktopSource?,
    onSelectSource: (DesktopSource) -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenDetails: (item: SearchResponse, sourceId: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var rows by remember { mutableStateOf<List<HomePageList>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadingSectionName by remember { mutableStateOf<String?>(null) }
    var loadMoreStatus by remember { mutableStateOf<String?>(null) }
    var sectionStatuses by remember(selectedSource?.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var expandedSections by remember(selectedSource?.id) { mutableStateOf<Set<String>>(emptySet()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val libraryState by libraryStore.state.collectAsState()
    val scope = rememberCoroutineScope()

    fun load(source: DesktopSource, forceRefresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch {
            loadMoreStatus = null
            if (!forceRefresh) {
                repository.getCachedHomeRows(source.id)?.let { cached ->
                    rows = cached
                    error = null
                    loading = false
                    return@launch
                }
                val diskCached = repository.getDiskCachedHomeRows(source)
                if (!diskCached.isNullOrEmpty()) {
                    rows = diskCached
                    error = null
                    loading = false
                    // Stale-while-revalidate: refresh quietly in background
                    runCatching { repository.loadHomeRows(source, forceRefresh = true) }
                        .onSuccess { fresh ->
                            if (fresh.isNotEmpty() && !loadingMore && loadingSectionName == null) {
                                rows = fresh
                            }
                        }
                    return@launch
                }
            }
            loading = true
            error = null
            // Otherwise the rows of the previous source would stay under the name of the new one
            rows = emptyList()
            runCatching { repository.loadHomeRows(source, forceRefresh = forceRefresh) }
                .onSuccess { rows = it.filter { r -> r.list.isNotEmpty() } }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    error = it.message ?: "Failed to load catalog"
                }
            loading = false
        }
    }

    fun loadMore(source: DesktopSource) {
        if (loadingMore) return
        scope.launch {
            loadingMore = true
            loadMoreStatus = null
            runCatching { repository.loadMoreHomeRows(source) }
                .onSuccess { res ->
                    rows = res.rows
                    loadMoreStatus = if (res.addedCount > 0) {
                        "Loaded +${res.addedCount} new items (Page ${res.page}) — added to rows above (click Expand Grid to view all)"
                    } else {
                        "No additional items returned on Page ${res.page}"
                    }
                }
                .onFailure { err ->
                    loadMoreStatus = "Load more failed: ${err.message ?: "Unknown error"}"
                }
            loadingMore = false
        }
    }

    fun loadSectionMore(source: DesktopSource, sectionName: String) {
        if (loadingSectionName != null || loadingMore) return
        scope.launch {
            loadingSectionName = sectionName
            runCatching { repository.loadMoreForSection(source, sectionName) }
                .onSuccess { res ->
                    rows = res.rows
                    val msg = if (res.addedCount > 0) {
                        "+${res.addedCount} new items (Page ${res.page})"
                    } else {
                        "No more items on Page ${res.page}"
                    }
                    sectionStatuses = sectionStatuses + (sectionName to msg)
                }
                .onFailure { err ->
                    sectionStatuses = sectionStatuses + (sectionName to "Load failed: ${err.message ?: "Network error"}")
                }
            loadingSectionName = null
        }
    }

    LaunchedEffect(selectedSource?.id) {
        if (selectedSource != null) {
            load(selectedSource, forceRefresh = false)
        } else {
            rows = emptyList()
            error = null
            loading = false
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SourceSelectorBar(
            availableSources = availableSources,
            selectedSource = selectedSource,
            onSelectSource = onSelectSource,
            onOpenExtensions = onOpenExtensions,
            trailingAction = {
                if (selectedSource != null) {
                    AnimatedRefreshButton(
                        loading = loading,
                        onClick = { load(selectedSource, forceRefresh = true) },
                    )
                }
            },
        )

        val continueWatching = remember(libraryState.history) {
            libraryState.history.filter { it.belongsOnHome }.sortedByDescending { it.watchedAt }.take(20)
        }
        // Suggestions follow what was watched last
        val lastWatched = remember(libraryState.history) {
            libraryState.history.sortedByDescending { it.watchedAt }.filterNot { it.hiddenFromHome }.take(2).map { it.name to it.typeName }
        }
        var similar by remember { mutableStateOf<List<Pair<String, List<SearchResponse>>>>(emptyList()) }
        LaunchedEffect(lastWatched) {
            val watched = libraryStore.state.value.history.map { MergedTitles.parse(it.name).key }.toSet()
            similar = lastWatched.mapNotNull { (name, type) ->
                val kind = MergedTitles.kindOf(com.lagradost.cloudstream3.TvType.entries.firstOrNull { it.name == type })
                    ?.takeIf { it != MergedKind.Other }
                val suggestions = repository.loadSimilar(name, kind).distinctBy { it.url }
                    .filter { MergedTitles.parse(it.name).key !in watched }.take(20)
                if (suggestions.isEmpty()) null else MergedTitles.displayName(name) to suggestions
            }
        }

        when {
            // What was watched is also shown while the source is loading or does not answer
            continueWatching.isEmpty() && rows.isEmpty() -> HomeFeedStatus(
                selectedSource, availableSources, loading, error, onSelectSource, onOpenExtensions,
                onRetry = { selectedSource?.let { load(it, forceRefresh = true) } },
            )
            else -> {
                run {
                    ScrollColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (continueWatching.isNotEmpty()) {
                            item(key = "continue_watching_row") {
                                HomeRow("Continue Watching") {
                                    items(continueWatching, key = { "cw_${it.url}" }) { entry ->
                                        val item = remember(entry.url, entry.posterUrl) { entry.toSearchResponse() }
                                        MediaPosterCard(
                                            item = item,
                                            onClick = { onOpenDetails(item, entry.sourceId) },
                                            modifier = Modifier.width(156.dp),
                                            subtitleOverride = when {
                                                entry.isFinished && entry.hasNextEpisode -> "Next: episode ${entry.episodeIndex + 2}"
                                                else -> entry.episodeTitle?.removePrefix(entry.name)?.trim(' ', '•', '—')
                                                    ?.takeIf { it.isNotBlank() } ?: entry.sourceName
                                            },
                                            progressFraction = if (entry.isFinished || entry.durationMs <= 0L) null
                                            else (entry.positionMs.toFloat() / entry.durationMs).coerceIn(0.02f, 1f),
                                            onRemove = { libraryStore.setHiddenFromHome(entry.url, true) },
                                        )
                                    }
                                }
                            }
                        }
                        val heroItem = rows.firstOrNull()?.list?.firstOrNull()
                        if (heroItem != null && selectedSource != null) {
                            item(key = "home_hero_banner") {
                                val heroBookmarked = libraryState.bookmarks.any { it.url == heroItem.url }
                                Surface(
                                    modifier = Modifier.fillMaxWidth().height(230.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                ) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AsyncImage(
                                            model = heroItem.posterUrl,
                                            contentDescription = heroItem.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    Brush.horizontalGradient(
                                                        colors = listOf(
                                                            Color(0xF0101218),
                                                            Color(0xCC101218),
                                                            Color(0x55101218),
                                                        ),
                                                    ),
                                                ),
                                        )
                                        Column(
                                            modifier = Modifier
                                                .align(Alignment.CenterStart)
                                                .fillMaxWidth(0.68f)
                                                .padding(24.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                            ) {
                                                Text(
                                                    text = "Featured • ${selectedSource.displayName}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                            Text(
                                                text = heroItem.name,
                                                style = MaterialTheme.typography.headlineMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val heroMeta = buildList {
                                                heroItem.type?.name?.let { add(it) }
                                                heroItem.score?.toDouble()?.let { add("★ ${((it * 10).toInt() / 10.0)}") }
                                            }.joinToString("  •  ")
                                            if (heroMeta.isNotBlank()) {
                                                Text(
                                                    text = heroMeta,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = Color.White.copy(alpha = 0.8f),
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                WhiteButton(text = "▶ Open & Watch") {
                                                    onOpenDetails(heroItem, selectedSource.id)
                                                }
                                                OutlinedButton(
                                                    onClick = { libraryStore.toggleBookmark(heroItem, selectedSource) },
                                                    shape = RoundedCornerShape(8.dp),
                                                ) {
                                                    Text(
                                                        text = if (heroBookmarked) "★ Bookmarked" else "☆ Bookmark",
                                                        color = Color.White,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        similar.forEach { (name, suggestions) ->
                            item(key = "similar_$name") {
                                HomeRow("Because you watched $name") {
                                    items(suggestions, key = { it.url }) { item ->
                                        MediaPosterCard(
                                            item = item,
                                            onClick = { onOpenDetails(item, DesktopSource.Tmdb.id) },
                                            modifier = Modifier.width(156.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (rows.isEmpty()) {
                            item(key = "home_feed_status") {
                                Box(Modifier.fillMaxWidth().height(300.dp)) {
                                    HomeFeedStatus(
                                        selectedSource, availableSources, loading, error, onSelectSource, onOpenExtensions,
                                        onRetry = { selectedSource?.let { load(it, forceRefresh = true) } },
                                    )
                                }
                            }
                        }

                        if (selectedSource != null) items(rows, key = { it.name }) { section ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    val uniqueSectionItems = remember(section.list) {
                                        section.list.distinctBy { it.url }
                                    }
                                    val isExpanded = section.name in expandedSections
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                text = section.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                            ) {
                                                Text(
                                                    text = "${uniqueSectionItems.size} items",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                expandedSections = if (isExpanded) {
                                                    expandedSections - section.name
                                                } else {
                                                    expandedSections + section.name
                                                }
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.height(30.dp),
                                        ) {
                                            Text(
                                                text = if (isExpanded) "Row View" else "Expand Grid ⊞",
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }
                                    if (isExpanded) {
                                        @OptIn(ExperimentalLayoutApi::class)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            uniqueSectionItems.forEach { item ->
                                                androidx.compose.runtime.key("${section.name}_${item.url}") {
                                                    MediaPosterCard(
                                                        item = item,
                                                        onClick = { onOpenDetails(item, selectedSource.id) },
                                                        modifier = Modifier.width(156.dp),
                                                        onHoverPrefetch = { repository.prefetchDetails(selectedSource, item.url) },
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        ScrollRow(
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            items(uniqueSectionItems, key = { "${section.name}_${it.url}" }) { item ->
                                                MediaPosterCard(
                                                    item = item,
                                                    onClick = { onOpenDetails(item, selectedSource.id) },
                                                    modifier = Modifier.width(156.dp),
                                                    onHoverPrefetch = { repository.prefetchDetails(selectedSource, item.url) },
                                                )
                                            }
                                        }
                                    }
                                    // Per-section Load More at the bottom of the section
                                    val isThisSectionLoading = loadingSectionName == section.name
                                    val secStatus = sectionStatuses[section.name]
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = secStatus.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        OutlinedButton(
                                            onClick = { loadSectionMore(selectedSource, section.name) },
                                            enabled = loadingSectionName == null && !loadingMore,
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        ) {
                                            Text(
                                                text = if (isThisSectionLoading) "Loading more..." else "+ Load More",
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (selectedSource != null && rows.isNotEmpty()) item(key = "home_load_more") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                loadMoreStatus?.let { status ->
                                    Text(
                                        text = status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { loadMore(selectedSource) },
                                    enabled = !loadingMore,
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(if (loadingMore) "Loading more..." else "Load More")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Whether the same show from several extensions is shown as one card. */
internal const val MERGE_SHOWS_PREFERENCE = "desktop_merge_shows"

private object DesktopSearchUiCache {
    var searchedQuery: String = ""
    var searchComplete: Boolean = false
    var query: String = ""
    var searchAllSources: Boolean = false
    var results: List<TaggedSearchResult> = emptyList()
    var hasSearched: Boolean = false
    var error: String? = null
    var filter: SearchTypeFilter = SearchTypeFilter.All
    var lastSourceId: String? = null
    var lastSearchAllSources: Boolean = false
}

@Composable
fun DesktopSearchScreen(
    repository: DesktopMediaRepository,
    availableSources: List<DesktopSource>,
    selectedSource: DesktopSource?,
    onSelectSource: (DesktopSource) -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenDetails: (item: SearchResponse, sourceId: String?) -> Unit,
    modifier: Modifier = Modifier,
    initialQuery: String? = null,
    onConsumeInitialQuery: () -> Unit = {},
) {
    var query by remember { mutableStateOf(DesktopSearchUiCache.query) }
    var searchAllSources by remember { mutableStateOf(DesktopSearchUiCache.searchAllSources) }
    var results by remember { mutableStateOf(DesktopSearchUiCache.results) }
    var loading by remember { mutableStateOf(false) }
    var remainingSources by remember { mutableStateOf(0) }
    var hasSearched by remember { mutableStateOf(DesktopSearchUiCache.hasSearched) }
    var error by remember { mutableStateOf(DesktopSearchUiCache.error) }
    var filter by remember { mutableStateOf(DesktopSearchUiCache.filter) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var skipNextClear by remember { mutableStateOf(false) }
    var searchedQuery by remember { mutableStateOf(DesktopSearchUiCache.searchedQuery) }
    var searchComplete by remember { mutableStateOf(DesktopSearchUiCache.searchComplete) }
    val mergeShowsPref = remember { FilePreferenceStore().getBoolean(MERGE_SHOWS_PREFERENCE, true) }
    val mergeShows = mergeShowsPref.collectPreferenceState()

    LaunchedEffect(searchedQuery, searchComplete) {
        DesktopSearchUiCache.searchedQuery = searchedQuery
        DesktopSearchUiCache.searchComplete = searchComplete
    }
    LaunchedEffect(query, searchAllSources, results, hasSearched, error, filter) {
        DesktopSearchUiCache.query = query
        DesktopSearchUiCache.searchAllSources = searchAllSources
        DesktopSearchUiCache.results = results
        DesktopSearchUiCache.hasSearched = hasSearched
        DesktopSearchUiCache.error = error
        DesktopSearchUiCache.filter = filter
    }
    val scope = rememberCoroutineScope()
    val searchFocusRequester = remember { FocusRequester() }
    val recentSearchesPref = remember {
        FilePreferenceStore().getString("desktop_recent_searches", "")
    }
    var recentSearches by remember {
        mutableStateOf(
            recentSearchesPref.get()
                .split("|")
                .map { it.trim() }
                .filter { it.isNotEmpty() },
        )
    }

    LaunchedEffect(Unit) {
        runCatching { searchFocusRequester.requestFocus() }
    }

    fun recordRecentSearch(term: String) {
        val updated = (listOf(term) + recentSearches.filterNot { it.equals(term, ignoreCase = true) }).take(8)
        recentSearches = updated
        recentSearchesPref.set(updated.joinToString("|"))
    }

    fun executeSearch(overrideQuery: String? = null) {
        val trimmed = (overrideQuery ?: query).trim()
        if (trimmed.isEmpty()) return
        if (overrideQuery != null) query = trimmed
        if (!searchAllSources && selectedSource == null) return
        recordRecentSearch(trimmed)
        searchJob?.cancel()
        searchJob = scope.launch {
            loading = true
            hasSearched = true
            error = null
            results = emptyList()
            searchedQuery = trimmed
            searchComplete = false
            if (searchAllSources) {
                remainingSources = availableSources.size
                runCatching {
                    repository.searchAllSourcesStreaming(availableSources, trimmed)
                        .collect { (src, items) ->
                            if (items.isNotEmpty()) {
                                val tagged = items.map { TaggedSearchResult(it, src) }
                                results = results + tagged
                            }
                            remainingSources = (remainingSources - 1).coerceAtLeast(0)
                        }
                }.onFailure { err ->
                    if (results.isEmpty()) error = err.message ?: "Search failed"
                }
                remainingSources = 0
                searchComplete = true
            } else {
                val active = selectedSource!!
                runCatching {
                    repository.search(active, trimmed).map { TaggedSearchResult(it, active) }
                }
                    .onSuccess { results = it }
                    .onFailure { error = it.message ?: "Search failed" }
            }
            loading = false
        }
    }

    LaunchedEffect(initialQuery) {
        val q = initialQuery?.trim()
        if (!q.isNullOrBlank()) {
            executeSearch(q)
            onConsumeInitialQuery()
        }
    }

    LaunchedEffect(selectedSource?.id, searchAllSources) {
        val sourceChanged = DesktopSearchUiCache.lastSourceId != selectedSource?.id
        val modeChanged = DesktopSearchUiCache.lastSearchAllSources != searchAllSources
        DesktopSearchUiCache.lastSourceId = selectedSource?.id
        DesktopSearchUiCache.lastSearchAllSources = searchAllSources
        if (skipNextClear) {
            skipNextClear = false
        } else if (!searchAllSources && (sourceChanged || modeChanged)) {
            results = emptyList()
            hasSearched = false
            error = null
        }
    }

    val filteredResults = remember(results, filter) {
        when (filter) {
            SearchTypeFilter.All -> results
            SearchTypeFilter.Movies -> results.filter { it.item.type == TvType.Movie || it.item.type == TvType.AnimeMovie }
            SearchTypeFilter.Series -> results.filter { it.item.type == TvType.TvSeries || it.item.type == TvType.Anime }
        }
    }

    val mergedShows = remember(results, searchedQuery, searchAllSources, mergeShows) {
        if (searchAllSources && mergeShows) {
            // A title that only TMDB knows can not be played
            MergedTitles.rank(MergedTitles.merge(results), searchedQuery).filter { it.sourceCount > 0 }
        } else {
            emptyList()
        }
    }
    LaunchedEffect(mergedShows, searchComplete) {
        repository.merged.remember(mergedShows, complete = searchComplete)
    }
    val filteredShows = remember(mergedShows, filter) {
        when (filter) {
            SearchTypeFilter.All -> mergedShows
            SearchTypeFilter.Movies -> mergedShows.filter { it.id.kind == MergedKind.Movie }
            SearchTypeFilter.Series -> mergedShows.filter { it.id.kind == MergedKind.Series }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SourceSelectorBar(
            availableSources = availableSources,
            selectedSource = selectedSource,
            onSelectSource = onSelectSource,
            onOpenExtensions = onOpenExtensions,
        )

        if (!searchAllSources && selectedSource == null) {
            NoSourceSelectedCard(
                availableSources = availableSources,
                onSelectSource = onSelectSource,
                onOpenExtensions = onOpenExtensions,
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = {
                            Text(
                                if (searchAllSources) {
                                    "Search across all ${availableSources.size} sources..."
                                } else {
                                    "Search ${selectedSource?.displayName.orEmpty()}..."
                                }
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                TextButton(onClick = { query = "" }) {
                                    Text("✕")
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(searchFocusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                                    executeSearch()
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                    WhiteButton(text = if (loading) "Searching..." else "Search") {
                        if (!loading) executeSearch()
                    }
                }

                if (recentSearches.isNotEmpty() && !hasSearched) {
                    ScrollRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item(key = "recent_label") {
                            Text(
                                text = "Recent:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(recentSearches, key = { "recent_$it" }) { term ->
                            FilterChip(
                                selected = false,
                                onClick = { executeSearch(term) },
                                label = { Text(term) },
                            )
                        }
                        item(key = "clear_recent") {
                            TextButton(
                                onClick = {
                                    recentSearches = emptyList()
                                    recentSearchesPref.set("")
                                },
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = searchAllSources,
                        onClick = { searchAllSources = !searchAllSources },
                        label = { Text("All Sources") },
                    )
                    if (searchAllSources) {
                        FilterChip(
                            selected = mergeShows,
                            onClick = { mergeShowsPref.set(!mergeShows) },
                            label = { Text("One card per show") },
                        )
                    }
                    SearchTypeFilter.entries.forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(option.label) },
                        )
                    }
                    if (loading && searchAllSources && remainingSources > 0) {
                        Spacer(Modifier.width(4.dp))
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Searching $remainingSources more...",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                when {
                    loading && results.isEmpty() -> CenteredLoader(
                        if (searchAllSources) "Searching all sources..." else "Searching ${selectedSource?.displayName.orEmpty()}..."
                    )
                    error != null && results.isEmpty() -> CenteredError(message = error ?: "Search error", onRetry = ::executeSearch)
                    !hasSearched -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Type a title above and press Enter to search.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    (if (searchAllSources && mergeShows) filteredShows.isEmpty() else filteredResults.isEmpty()) -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (loading) "Searching..." else "No results found for \"$searchedQuery\".",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    searchAllSources && mergeShows -> {
                        ScrollGrid(
                            columns = GridCells.Adaptive(minSize = 164.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(filteredShows, key = { it.id.url }) { show ->
                                MediaPosterCard(
                                    item = show.toSearchResponse(),
                                    onClick = { onOpenDetails(show.toSearchResponse(), DesktopSource.AllSources.id) },
                                    subtitleOverride = if (show.sourceCount == 1) "1 source" else "${show.sourceCount} sources",
                                )
                            }
                        }
                    }
                    searchAllSources -> {
                        val groupedBySource = remember(filteredResults) {
                            filteredResults.groupBy { it.source }
                        }
                        ScrollColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(groupedBySource.entries.toList(), key = { it.key.id }) { (source, itemsList) ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Text(
                                                    text = source.displayName,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                                ) {
                                                    Text(
                                                        text = "${itemsList.size} found",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    )
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    skipNextClear = true
                                                    onSelectSource(source)
                                                    searchAllSources = false
                                                    results = itemsList
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                modifier = Modifier.height(30.dp),
                                            ) {
                                                Text("View all →", style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                        val uniqueItems = remember(itemsList) {
                                            itemsList.distinctBy { it.item.url }
                                        }
                                        ScrollRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            items(uniqueItems, key = { "${source.id}_${it.item.url}" }) { tagged ->
                                                MediaPosterCard(
                                                    item = tagged.item,
                                                    onClick = { onOpenDetails(tagged.item, source.id) },
                                                    modifier = Modifier.width(152.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val uniqueGridItems = remember(filteredResults) {
                            filteredResults.distinctBy { "${it.source.id}_${it.item.url}" }
                        }
                        ScrollGrid(
                            columns = GridCells.Adaptive(minSize = 164.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(uniqueGridItems, key = { "${it.source.id}_${it.item.url}" }) { tagged ->
                                MediaPosterCard(
                                    item = tagged.item,
                                    onClick = { onOpenDetails(tagged.item, tagged.source.id) },
                                    subtitleOverride = if (searchAllSources) tagged.source.displayName else null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What the home page says instead of the rows of the source. */
@Composable
private fun HomeFeedStatus(
    source: DesktopSource?,
    availableSources: List<DesktopSource>,
    loading: Boolean,
    error: String?,
    onSelectSource: (DesktopSource) -> Unit,
    onOpenExtensions: () -> Unit,
    onRetry: () -> Unit,
) {
    when {
        source == null -> NoSourceSelectedCard(
            availableSources = availableSources,
            onSelectSource = onSelectSource,
            onOpenExtensions = onOpenExtensions,
        )
        loading -> CenteredLoader("Loading ${source.displayName}...")
        else -> CenteredError(
            message = error ?: "No homepage items returned by ${source.displayName}. Try Search or Refresh.",
            onRetry = onRetry,
        )
    }
}

@Composable
private fun HomeRow(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            ScrollRow(horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
private fun SourceSelectorBar(
    availableSources: List<DesktopSource>,
    selectedSource: DesktopSource?,
    onSelectSource: (DesktopSource) -> Unit,
    onOpenExtensions: () -> Unit,
    trailingAction: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Website / Source:",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ScrollRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(availableSources, key = { it.id }) { source ->
                FilterChip(
                    selected = selectedSource?.id == source.id,
                    onClick = { onSelectSource(source) },
                    label = { Text(source.displayName) },
                )
            }
            item(key = "manage_extensions_btn") {
                val extInteraction = remember { MutableInteractionSource() }
                val extHovered by extInteraction.collectIsHoveredAsState()
                val extScale by animateFloatAsState(
                    targetValue = if (extHovered) 1.03f else 1f,
                    animationSpec = tween(140),
                    label = "ExtBtnScale",
                )
                OutlinedButton(
                    onClick = onOpenExtensions,
                    interactionSource = extInteraction,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(34.dp)
                        .hoverable(extInteraction)
                        .graphicsLayer {
                            scaleX = extScale
                            scaleY = extScale
                        },
                ) {
                    Text("+ Extensions", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        trailingAction()
    }
}

@Composable
private fun AnimatedRefreshButton(
    loading: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isHovered && !loading) 1.03f else 1f,
        animationSpec = tween(140),
        label = "RefreshBtnScale",
    )
    val infiniteTransition = rememberInfiniteTransition(label = "RefreshSpinTransition")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "RefreshSpinAngle",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isHovered || loading) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        },
        animationSpec = tween(150),
        label = "RefreshBtnBorder",
    )

    OutlinedButton(
        onClick = onClick,
        enabled = !loading,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, borderColor),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier
            .height(34.dp)
            .hoverable(interactionSource)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "↻",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.graphicsLayer {
                    rotationZ = if (loading) spinAngle else 0f
                },
            )
            Text(
                text = if (loading) "Refreshing..." else "Refresh",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun NoSourceSelectedCard(
    availableSources: List<DesktopSource>,
    onSelectSource: (DesktopSource) -> Unit,
    onOpenExtensions: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.width(520.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Select a Website / Source",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Home will only show multimedia from the website/source you select. Pick a source below or download extensions.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    availableSources.firstOrNull()?.let { first ->
                        WhiteButton(text = "Use ${first.displayName}") {
                            onSelectSource(first)
                        }
                    }
                    OutlinedButton(onClick = onOpenExtensions, shape = RoundedCornerShape(8.dp)) {
                        Text("Open Extensions")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopMediaDetailsView(
    selectedItem: SearchResponse,
    selectedSource: DesktopSource,
    repository: DesktopMediaRepository,
    libraryStore: DesktopLibraryStore,
    onBack: () -> Unit,
    onOpenDetails: (SearchResponse, String?) -> Unit,
    onPlayInbuilt: (InbuiltPlayerRequest) -> Unit,
    modifier: Modifier = Modifier,
    onSearchActor: (String) -> Unit = {},
) {
    val libraryState by libraryStore.state.collectAsState()
    val isBookmarked = remember(libraryState.bookmarks, selectedItem.url) {
        libraryState.bookmarks.any { it.url == selectedItem.url }
    }
    var details by remember(selectedItem.url) {
        mutableStateOf(repository.getCachedDetails(selectedSource, selectedItem.url))
    }
    var loading by remember(selectedItem.url) { mutableStateOf(details == null) }
    var error by remember(selectedItem.url) { mutableStateOf<String?>(null) }
    var streamTargetTitle by remember(selectedItem.url) { mutableStateOf<String?>(null) }
    var streamTargetData by remember(selectedItem.url) { mutableStateOf<String?>(null) }
    var streamTargetEpisodeIndex by remember(selectedItem.url) { mutableStateOf(-1) }
    var streamTargetEpisodes by remember(selectedItem.url) { mutableStateOf<List<Episode>>(emptyList()) }
    var streamTargetSeriesName by remember(selectedItem.url) { mutableStateOf<String?>(null) }
    var autoLaunchInbuilt by remember(selectedItem.url) { mutableStateOf(true) }
    var streamDialogMode by remember(selectedItem.url) { mutableStateOf(StreamDialogMode.Play) }
    val scope = rememberCoroutineScope()

    val downloads = repository.downloads
    val downloadState by downloads.state.collectAsState()
    var askDownload by remember(selectedItem.url) { mutableStateOf<List<Int>?>(null) }

    fun downloadShow(loaded: LoadResponse) = DownloadShow(
        url = selectedItem.url, name = loaded.name, posterUrl = loaded.posterUrl ?: selectedItem.posterUrl,
        apiName = selectedItem.apiName, typeName = loaded.type.name, sourceId = selectedSource.id,
        episodes = (loaded as? TvSeriesLoadResponse)?.episodes.orEmpty().map { DownloadEpisode(it.data, it.name, it.season, it.episode) },
    )

    fun fetch() {
        scope.launch {
            loading = true
            error = null
            runCatching { repository.loadDetails(selectedSource, selectedItem.url) }
                .onSuccess { details = it }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    error = it.message ?: "Failed to load details"
                }
            loading = false
        }
    }

    LaunchedEffect(selectedItem.url) {
        if (details == null) {
            fetch()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onBack, shape = RoundedCornerShape(8.dp)) {
                Text("← Back")
            }
            Text(
                text = details?.name ?: selectedItem.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        when {
            loading -> Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        AsyncImage(
                            model = selectedItem.posterUrl,
                            contentDescription = selectedItem.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(170.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = selectedItem.name,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            selectedItem.type?.name?.let { typeName ->
                                Text(
                                    text = typeName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            androidx.compose.material3.LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(0.6f),
                            )
                            Text(
                                text = "Loading episodes & stream info...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(
                                onClick = { libraryStore.toggleBookmark(selectedItem, selectedSource) },
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text(if (isBookmarked) "★ Bookmarked" else "☆ Bookmark")
                            }
                        }
                    }
                }
            }
            error != null || details == null -> CenteredError(
                message = error ?: "Details unavailable for this item.",
                onRetry = ::fetch,
            )
            else -> {
                val loaded = details!!
                val tvResponse = loaded as? TvSeriesLoadResponse
                val seasons = remember(tvResponse) {
                    tvResponse?.episodes
                        ?.map { it.season ?: 1 }
                        ?.distinct()
                        ?.sorted()
                        .orEmpty()
                }
                var selectedSeason by remember(loaded.url, seasons) {
                    mutableStateOf(seasons.firstOrNull() ?: 1)
                }
                val seasonEpisodes = remember(tvResponse, selectedSeason) {
                    tvResponse?.episodes?.filter { (it.season ?: 1) == selectedSeason }.orEmpty()
                }

                val directRecs = loaded.recommendations.orEmpty()
                var fallbackRecs by remember(loaded.url) { mutableStateOf<List<SearchResponse>>(emptyList()) }
                LaunchedEffect(loaded.url, directRecs.size) {
                    if (directRecs.isEmpty() && selectedSource !is DesktopSource.Tmdb) {
                        fallbackRecs = repository.loadTmdbFallbackRecommendations(loaded.name)
                    }
                }
                val shownRecs = if (directRecs.isNotEmpty()) directRecs else fallbackRecs
                val isFallbackRecs = directRecs.isEmpty() && fallbackRecs.isNotEmpty()

                ScrollColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(key = "details_hero") {
                        // Hero summary card
                        Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            AsyncImage(
                                model = loaded.posterUrl ?: selectedItem.posterUrl,
                                contentDescription = loaded.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(170.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = loaded.name,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                val meta = buildList {
                                    add(loaded.type.name)
                                    loaded.year?.let { add(it.toString()) }
                                    loaded.duration?.takeIf { it > 0 }?.let { add("${it}m") }
                                    loaded.score?.toDouble()?.let { score ->
                                        add("★ ${((score * 10).toInt() / 10.0)}")
                                    }
                                }.joinToString("  •  ")
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                                loaded.tags?.takeIf { it.isNotEmpty() }?.let { tags ->
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        tags.take(8).forEach { tag ->
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                            ) {
                                                Text(
                                                    text = tag,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (selectedSource is DesktopSource.AllSources) {
                                    val names = remember(loaded) { repository.merged.sourceNames(loaded.url) }
                                    Text(
                                        text = when {
                                            names.isEmpty() -> "None of your extensions has this title right now."
                                            names.size <= 6 -> "Found in: ${names.joinToString()}"
                                            else -> "Found in: ${names.take(6).joinToString()} and ${names.size - 6} more"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                loaded.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                                    Text(
                                        text = plot,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (tvResponse != null && tvResponse.episodes.isNotEmpty()) {
                                        val lastHistory = libraryState.history.firstOrNull { it.url == loaded.url }
                                        val resumeIndex = when {
                                            lastHistory != null && lastHistory.episodeIndex in tvResponse.episodes.indices -> {
                                                val isFinished = libraryStore.isEpisodeWatched(loaded.url, lastHistory.episodeIndex)
                                                if (isFinished && lastHistory.episodeIndex + 1 < tvResponse.episodes.size) {
                                                    lastHistory.episodeIndex + 1
                                                } else {
                                                    lastHistory.episodeIndex
                                                }
                                            }
                                            else -> 0
                                        }
                                        val resumeEp = tvResponse.episodes[resumeIndex]
                                        val resumeLabel = buildString {
                                            append(if (lastHistory != null) "▶ Resume " else "▶ Watch ")
                                            resumeEp.season?.let { append("S$it") }
                                            append("E${resumeEp.episode ?: (resumeIndex + 1)}")
                                        }
                                        WhiteButton(text = resumeLabel) {
                                            streamDialogMode = StreamDialogMode.Play
                                            autoLaunchInbuilt = true
                                            streamTargetTitle = buildString {
                                                append(loaded.name)
                                                resumeEp.season?.let { append(" • S$it") }
                                                resumeEp.episode?.let { append("E$it") }
                                                resumeEp.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                            }
                                            streamTargetData = resumeEp.data
                                            streamTargetSeriesName = loaded.name
                                            streamTargetEpisodes = tvResponse.episodes
                                            streamTargetEpisodeIndex = resumeIndex
                                        }
                                    }
                                    if (loaded is MovieLoadResponse && loaded.dataUrl.isNotBlank()) {
                                        var movieMenuExpanded by remember { mutableStateOf(false) }
                                        WhiteButton(text = "▶ Watch Movie") {
                                            streamDialogMode = StreamDialogMode.Play
                                            autoLaunchInbuilt = true
                                            streamTargetTitle = loaded.name
                                            streamTargetData = loaded.dataUrl
                                            streamTargetEpisodes = emptyList()
                                            streamTargetEpisodeIndex = -1
                                            streamTargetSeriesName = null
                                        }
                                        OutlinedButton(
                                            onClick = { downloads.add(downloadShow(loaded), listOf(-1), movieData = loaded.dataUrl) },
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text(downloadLabel(downloadState.items.firstOrNull {
                                                it.sourceId == selectedSource.id && it.data == loaded.dataUrl
                                            }) + " Download")
                                        }
                                        Box {
                                            OutlinedButton(
                                                onClick = { movieMenuExpanded = true },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            ) {
                                                Text("⋮", fontWeight = FontWeight.Bold)
                                            }
                                            DropdownMenu(
                                                expanded = movieMenuExpanded,
                                                onDismissRequest = { movieMenuExpanded = false },
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Play with...") },
                                                    onClick = {
                                                        movieMenuExpanded = false
                                                        streamDialogMode = StreamDialogMode.Play
                                                        autoLaunchInbuilt = false
                                                        streamTargetTitle = loaded.name
                                                        streamTargetData = loaded.dataUrl
                                                        streamTargetEpisodes = emptyList()
                                                        streamTargetEpisodeIndex = -1
                                                        streamTargetSeriesName = null
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Download with...") },
                                                    onClick = {
                                                        movieMenuExpanded = false
                                                        streamDialogMode = StreamDialogMode.Download
                                                        autoLaunchInbuilt = false
                                                        streamTargetTitle = loaded.name
                                                        streamTargetData = loaded.dataUrl
                                                        streamTargetEpisodes = emptyList()
                                                        streamTargetEpisodeIndex = -1
                                                        streamTargetSeriesName = null
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    val trailerUrl = remember(loaded) {
                                        loaded.trailers.firstOrNull()?.extractorUrl?.takeIf { it.isNotBlank() }
                                    }
                                    if (trailerUrl != null) {
                                        OutlinedButton(
                                            onClick = { DesktopUpdateChecker.openUpdateUrl(trailerUrl) },
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("▶ Watch Trailer")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { libraryStore.toggleBookmark(selectedItem, selectedSource) },
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Text(if (isBookmarked) "★ Bookmarked" else "☆ Bookmark")
                                    }
                                    var collectionsMenuExpanded by remember { mutableStateOf(false) }
                                    Box {
                                        OutlinedButton(
                                            onClick = { collectionsMenuExpanded = true },
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("+ List")
                                        }
                                        DropdownMenu(
                                            expanded = collectionsMenuExpanded,
                                            onDismissRequest = { collectionsMenuExpanded = false },
                                        ) {
                                            libraryState.collections.keys.forEach { colName ->
                                                val inCol = libraryState.collections[colName]?.any { it.url == selectedItem.url } == true
                                                DropdownMenuItem(
                                                    text = { Text(if (inCol) "✓ $colName" else colName) },
                                                    onClick = {
                                                        libraryStore.toggleInCollection(colName, selectedItem, selectedSource)
                                                        collectionsMenuExpanded = false
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }

                    // Cast
                    loaded.actors?.takeIf { it.isNotEmpty() }?.let { cast ->
                        item(key = "details_cast") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Cast",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                ScrollRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(cast.take(15), key = { "${it.actor.name}_${it.roleString}" }) { actorData ->
                                        Surface(
                                            onClick = { onSearchActor(actorData.actor.name) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                                        ) {
                                            Column(modifier = Modifier.width(140.dp).padding(10.dp)) {
                                                Text(
                                                    text = actorData.actor.name,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                actorData.roleString?.takeIf { it.isNotBlank() }?.let { role ->
                                                    Text(
                                                        text = role,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Seasons & Episodes (virtualized for 60fps even on 500+ episode series)
                    if (tvResponse != null && seasons.isNotEmpty()) {
                        item(key = "details_episodes_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Episodes",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (selectedSource !is DesktopSource.Tmdb) {
                                        fun indices(season: Int?) = tvResponse.episodes.indices.filter {
                                            season == null || (tvResponse.episodes[it].season ?: 1) == season
                                        }
                                        OutlinedButton(onClick = { askDownload = indices(selectedSeason) }, shape = RoundedCornerShape(8.dp)) {
                                            Text("⬇ Download season")
                                        }
                                        if (seasons.size > 1) {
                                            OutlinedButton(onClick = { askDownload = indices(null) }, shape = RoundedCornerShape(8.dp)) {
                                                Text("⬇ All seasons")
                                            }
                                        }
                                    }
                                }
                                ScrollRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(seasons, key = { it }) { seasonNum ->
                                        FilterChip(
                                            selected = selectedSeason == seasonNum,
                                            onClick = { selectedSeason = seasonNum },
                                            label = { Text("Season $seasonNum") },
                                        )
                                    }
                                }
                            }
                        }
                        val uniqueSeasonEpisodes = seasonEpisodes.distinctBy { it.data }
                        items(uniqueSeasonEpisodes, key = { "ep_${it.data}" }) { ep ->
                            val globalEpIndex = tvResponse.episodes.indexOfFirst { it.data == ep.data }
                            val epWatched = globalEpIndex >= 0 &&
                                "${loaded.url}#ep$globalEpIndex" in libraryState.watchedEpisodes
                            EpisodeRowCard(
                                episode = ep,
                                isWatched = epWatched,
                                onToggleWatched = {
                                    if (globalEpIndex >= 0) {
                                        libraryStore.toggleEpisodeWatched(loaded.url, globalEpIndex)
                                    }
                                },
                                onPlay = {
                                    streamDialogMode = StreamDialogMode.Play
                                    autoLaunchInbuilt = true
                                    streamTargetTitle = buildString {
                                        append(loaded.name)
                                        ep.season?.let { append(" • S$it") }
                                        ep.episode?.let { append("E$it") }
                                        ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                    }
                                    streamTargetData = ep.data
                                    streamTargetSeriesName = loaded.name
                                    streamTargetEpisodes = tvResponse.episodes
                                    streamTargetEpisodeIndex = tvResponse.episodes.indexOfFirst { it.data == ep.data }
                                },
                                onPlayWith = {
                                    streamDialogMode = StreamDialogMode.Play
                                    autoLaunchInbuilt = false
                                    streamTargetTitle = buildString {
                                        append(loaded.name)
                                        ep.season?.let { append(" • S$it") }
                                        ep.episode?.let { append("E$it") }
                                        ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                    }
                                    streamTargetData = ep.data
                                    streamTargetSeriesName = loaded.name
                                    streamTargetEpisodes = tvResponse.episodes
                                    streamTargetEpisodeIndex = tvResponse.episodes.indexOfFirst { it.data == ep.data }
                                },
                                download = downloadState.items.firstOrNull { it.sourceId == selectedSource.id && it.data == ep.data },
                                onDownload = {
                                    downloads.add(downloadShow(loaded), listOf(tvResponse.episodes.indexOfFirst { it.data == ep.data }))
                                },
                                onDownloadWith = {
                                    streamDialogMode = StreamDialogMode.Download
                                    autoLaunchInbuilt = false
                                    streamTargetTitle = buildString {
                                        append(loaded.name)
                                        ep.season?.let { append(" • S$it") }
                                        ep.episode?.let { append("E$it") }
                                    }
                                    streamTargetData = ep.data
                                    streamTargetSeriesName = loaded.name
                                    streamTargetEpisodes = tvResponse.episodes
                                    streamTargetEpisodeIndex = tvResponse.episodes.indexOfFirst { it.data == ep.data }
                                },
                            )
                        }
                    }

                    // Recommendations (from extension, or TMDB fallback if extension has none)
                    if (shownRecs.isNotEmpty()) {
                        item(key = "details_recommendations") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = if (isFallbackRecs) "More Like This" else "Recommendations",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                ScrollRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(shownRecs.take(15).distinctBy { it.url }, key = { it.url }) { rec ->
                                        MediaPosterCard(
                                            item = rec,
                                            onClick = {
                                                onOpenDetails(
                                                    rec,
                                                    if (isFallbackRecs) DesktopSource.Tmdb.id else null,
                                                )
                                            },
                                            modifier = Modifier.width(148.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val activeData = streamTargetData
    if (activeData != null) {
        StreamPickerDialog(
            title = streamTargetTitle ?: selectedItem.name,
            data = activeData,
            source = selectedSource,
            repository = repository,
            mode = streamDialogMode,
            autoLaunchInbuilt = autoLaunchInbuilt,
            onPlayInbuilt = { req ->
                val enriched = req.copy(
                    seriesName = streamTargetSeriesName,
                    episodes = streamTargetEpisodes,
                    currentEpisodeIndex = streamTargetEpisodeIndex,
                    source = selectedSource,
                    mediaItem = selectedItem,
                )
                streamTargetData = null
                streamTargetTitle = null
                onPlayInbuilt(enriched)
            },
            onDownload = { link, subtitles ->
                details?.let {
                    downloads.add(
                        downloadShow(it), listOf(streamTargetEpisodeIndex), movieData = activeData.takeIf { streamTargetEpisodeIndex < 0 },
                        link = link, subtitles = subtitles,
                    )
                }
            },
            onDismiss = {
                streamTargetData = null
                streamTargetTitle = null
            },
        )
    }

    askDownload?.let { indices ->
        AlertDialog(
            onDismissRequest = { askDownload = null },
            title = { Text("Download ${indices.size} episodes?") },
            text = {
                Text(
                    "They are saved in ${DesktopDownloads.downloadFolder().path}, two at a time. Episodes you already have are skipped. " +
                        "Free space: ${size(freeSpace(DesktopDownloads.downloadFolder()))}."
                )
            },
            confirmButton = {
                WhiteButton(text = "Download") {
                    details?.let { downloads.add(downloadShow(it), indices) }
                    askDownload = null
                }
            },
            dismissButton = { TextButton(onClick = { askDownload = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamPickerDialog(
    title: String,
    data: String,
    source: DesktopSource,
    repository: DesktopMediaRepository,
    mode: StreamDialogMode,
    autoLaunchInbuilt: Boolean,
    onPlayInbuilt: (InbuiltPlayerRequest) -> Unit,
    onDownload: (ExtractorLink, List<SubtitleFile>) -> Unit,
    onDismiss: () -> Unit,
) {
    val players = remember { DesktopPlayerLauncher.detectAvailablePlayers() }
    val downloaders = remember { DesktopDownloadLauncher.detectAvailableDownloaders() }
    var selectedPlayer by remember { mutableStateOf(players.first()) }
    var selectedDownloader by remember { mutableStateOf(downloaders.first()) }
    var extracted by remember(data) { mutableStateOf<DesktopMediaRepository.ExtractedMediaLinks?>(null) }
    var loading by remember(data) { mutableStateOf(true) }
    var error by remember(data) { mutableStateOf<String?>(null) }
    var launchStatus by remember { mutableStateOf<String?>(null) }
    var selectedSubtitle by remember(data) { mutableStateOf<SubtitleFile?>(null) }
    var extractJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()

    fun dismissAndCancel() {
        extractJob?.cancel()
        extractJob = null
        onDismiss()
    }

    // The player takes over the session, so it must stay open then
    var handedOver by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            extractJob?.cancel()
            if (!handedOver) extracted?.session?.close()
        }
    }

    fun fetchStreams() {
        extractJob?.cancel()
        if (source is DesktopSource.Tmdb) {
            loading = false
            error = "TMDB is a metadata catalog and does not host playable video streams. Search this title in Search to stream from an installed extension."
            return
        }
        extractJob = scope.launch {
            loading = true
            error = null
            val autoPlay = mode == StreamDialogMode.Play && autoLaunchInbuilt
            runCatching { repository.loadLinks(source, data, waitForAll = !autoPlay) }
                .onSuccess {
                    extracted = it
                    selectedSubtitle = it.subtitles.firstOrNull()
                    if (autoPlay && it.links.isNotEmpty()) {
                        handedOver = true
                        onPlayInbuilt(
                            InbuiltPlayerRequest(
                                title = title,
                                links = it.links,
                                subtitles = it.subtitles,
                                initialLink = it.links.first(),
                                initialSubtitle = it.subtitles.firstOrNull(),
                                linkSession = it.session,
                            )
                        )
                    }
                }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    error = it.message ?: "Failed to extract stream links"
                }
            loading = false
        }
    }

    LaunchedEffect(data) {
        fetchStreams()
    }

    if (mode == StreamDialogMode.Play && autoLaunchInbuilt) {
        AlertDialog(
            onDismissRequest = ::dismissAndCancel,
            title = {
                Text(
                    text = title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                when {
                    loading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = if (source is DesktopSource.AllSources) {
                                "Looking for a working source in all your extensions..."
                            } else {
                                "Loading stream..."
                            },
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    error != null -> Text(
                        text = error ?: "Failed to load stream",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    else -> Text("No playable streams found.", style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                if (!loading && error != null && source !is DesktopSource.Tmdb) {
                    WhiteButton(text = "Retry", onClick = ::fetchStreams)
                }
            },
            dismissButton = {
                TextButton(onClick = ::dismissAndCancel) { Text("Cancel") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = ::dismissAndCancel,
        title = {
            Text(
                text = if (mode == StreamDialogMode.Download) "Download: $title" else "Play: $title",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().height(380.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (mode == StreamDialogMode.Download) "Download with" else "Windows Player",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (mode == StreamDialogMode.Download) {
                        downloaders.forEach { dl ->
                            FilterChip(
                                selected = selectedDownloader.type == dl.type,
                                onClick = { selectedDownloader = dl },
                                label = { Text(dl.type.displayName) },
                            )
                        }
                    } else {
                        players.forEach { player ->
                            FilterChip(
                                selected = selectedPlayer.type == player.type,
                                onClick = { selectedPlayer = player },
                                label = { Text(player.type.displayName) },
                            )
                        }
                    }
                }

                val subs = extracted?.subtitles.orEmpty()
                if (subs.isNotEmpty()) {
                    Text(
                        text = "Subtitles (${subs.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ScrollRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = "no_sub") {
                            FilterChip(
                                selected = selectedSubtitle == null,
                                onClick = { selectedSubtitle = null },
                                label = { Text("Off") },
                            )
                        }
                        items(subs, key = { it.url }) { sub ->
                            FilterChip(
                                selected = selectedSubtitle?.url == sub.url,
                                onClick = { selectedSubtitle = sub },
                                label = { Text(sub.lang) },
                            )
                        }
                    }
                }

                launchStatus?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                when {
                    loading -> Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator()
                            Text("Extracting video streams...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    error != null -> Column(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(error ?: "Extraction failed", color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        WhiteButton(text = "Retry", onClick = ::fetchStreams)
                    }
                    extracted?.links.isNullOrEmpty() -> Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("No playable streams found for this item.")
                    }
                    else -> {
                        val links = extracted?.links.orEmpty()
                        ScrollColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(links, key = { "${it.url}_${it.name}" }) { link ->
                                StreamLinkCard(
                                    link = link,
                                    sourceName = extracted?.session?.sourceOf(link.url)?.displayName,
                                    actionLabel = if (mode == StreamDialogMode.Download) "⬇ Download" else "▶ Play",
                                    onCopy = {
                                        runCatching {
                                            Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                                StringSelection(link.url),
                                                null,
                                            )
                                            launchStatus = "Copied stream URL to clipboard"
                                        }
                                    },
                                    onAction = {
                                        if (mode == StreamDialogMode.Download && selectedDownloader.type == WindowsDownloaderType.Inbuilt) {
                                            onDownload(link, extracted?.session?.subtitlesFor(link.url) ?: subs)
                                            launchStatus = "Added to Downloads (Ctrl+J)"
                                        } else if (mode == StreamDialogMode.Download) {
                                            DesktopDownloadLauncher.launch(
                                                downloader = selectedDownloader,
                                                link = link,
                                                suggestedTitle = title,
                                            ).onSuccess {
                                                launchStatus = "Sent to ${selectedDownloader.type.displayName}" +
                                                    if (DesktopDownloadLauncher.needsProxy(selectedDownloader, link)) {
                                                        " — keep MicaReel open until it finishes"
                                                    } else {
                                                        ""
                                                    }
                                            }.onFailure { err ->
                                                launchStatus = "Download launch failed: ${err.message}"
                                            }
                                        } else if (selectedPlayer.type == WindowsVideoPlayer.Inbuilt) {
                                            handedOver = true
                                            onPlayInbuilt(
                                                InbuiltPlayerRequest(
                                                    title = title,
                                                    links = links,
                                                    subtitles = subs,
                                                    initialLink = link,
                                                    initialSubtitle = selectedSubtitle,
                                                    linkSession = extracted?.session,
                                                )
                                            )
                                        } else {
                                            DesktopPlayerLauncher.launch(
                                                player = selectedPlayer,
                                                link = link,
                                                title = title,
                                                subtitle = selectedSubtitle,
                                            ).onSuccess {
                                                launchStatus = "Launched in ${selectedPlayer.type.displayName}"
                                            }.onFailure { err ->
                                                launchStatus = "Launch failed: ${err.message}"
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun StreamLinkCard(
    link: ExtractorLink,
    sourceName: String?,
    actionLabel: String,
    onCopy: () -> Unit,
    onAction: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = link.name.ifBlank { link.source },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val qualityText = Qualities.getStringByInt(link.quality).ifBlank { "${link.quality}p" }
                Text(
                    text = "${sourceName ?: link.source} • $qualityText • ${link.type.name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(onClick = onCopy, shape = RoundedCornerShape(8.dp)) {
                Text("Copy")
            }
            WhiteButton(text = actionLabel, onClick = onAction)
        }
    }
}

/** The folder may not exist yet. */
private fun freeSpace(folder: java.io.File): Long =
    generateSequence(folder.absoluteFile) { it.parentFile }.firstOrNull { it.isDirectory }?.usableSpace ?: 0L

private fun downloadLabel(item: DownloadItem?): String = when (item?.state) {
    null -> "⬇"
    DownloadState.Queued -> "Waiting"
    DownloadState.Running -> item.fraction?.let { "${(it * 100).toInt()}%" } ?: "..."
    DownloadState.Paused -> "Paused"
    DownloadState.Failed -> "Try again"
    DownloadState.Done -> "✓"
}

@Composable
private fun EpisodeRowCard(
    episode: Episode,
    isWatched: Boolean = false,
    onToggleWatched: () -> Unit = {},
    onPlay: () -> Unit,
    onPlayWith: () -> Unit,
    download: DownloadItem? = null,
    onDownload: () -> Unit,
    onDownloadWith: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.clickable(onClick = onPlay),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!episode.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = episode.posterUrl,
                    contentDescription = episode.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(120.dp)
                        .height(68.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val epTitle = buildString {
                    episode.episode?.let { append("E$it • ") }
                    append(episode.name ?: "Episode ${episode.episode ?: ""}")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = epTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isWatched) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        ) {
                            Text(
                                text = "✓ Watched",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                episode.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            OutlinedButton(onClick = onDownload, shape = RoundedCornerShape(8.dp)) {
                Text(downloadLabel(download))
            }
            WhiteButton(text = "▶ Play", onClick = onPlay)
            Box {
                OutlinedButton(
                    onClick = { menuExpanded = true },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("⋮", fontWeight = FontWeight.Bold)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Play with...") },
                        onClick = {
                            menuExpanded = false
                            onPlayWith()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (isWatched) "Mark Unwatched" else "Mark Watched") },
                        onClick = {
                            menuExpanded = false
                            onToggleWatched()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Download with...") },
                        onClick = {
                            menuExpanded = false
                            onDownloadWith()
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun MediaPosterCard(
    item: SearchResponse,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleOverride: String? = null,
    progressFraction: Float? = null,
    onRemove: (() -> Unit)? = null,
    onHoverPrefetch: (suspend () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    LaunchedEffect(isHovered, item.url) {
        if (isHovered && onHoverPrefetch != null) {
            delay(60)
            onHoverPrefetch()
        }
    }
    val hoverScale by animateFloatAsState(
        targetValue = if (isHovered) 1.03f else 1f,
        animationSpec = tween(150),
        label = "PosterHoverScale",
    )

    Card(
        modifier = modifier
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = 1.dp,
            color = if (isHovered) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                val context = LocalPlatformContext.current
                val posterRequest = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
                        .size(300, 450)
                        .precision(Precision.INEXACT)
                        .crossfade(true)
                        .build()
                }
                AsyncImage(
                    model = posterRequest,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                if (onRemove != null) {
                    Surface(
                        onClick = onRemove,
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC101218),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("✕", color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                if (progressFraction != null && progressFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                                .height(4.dp)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val badge = subtitleOverride ?: buildList {
                    item.type?.name?.let { add(it) }
                    item.score?.toDouble()?.let { add("★ ${((it * 10).toInt() / 10.0)}") }
                }.joinToString(" • ")
                if (badge.isNotBlank()) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CenteredLoader(label: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CenteredError(message: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            WhiteButton(text = "Retry", onClick = onRetry)
        }
    }
}
