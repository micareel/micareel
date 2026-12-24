package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.metaproviders.TmdbProvider
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream4.viewmodels.Plugin
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

/**
 * Represents a selectable multimedia website/provider on Windows 11.
 */
sealed class DesktopSource {
    abstract val id: String
    abstract val displayName: String
    abstract val subtitle: String

    data object Tmdb : DesktopSource() {
        override val id: String = "builtin:tmdb"
        override val displayName: String = "TMDB"
        override val subtitle: String = "themoviedb.org (Built-in KMP)"
    }

    /** All installed extensions shown as one catalog, see [MergedCatalog]. */
    data object AllSources : DesktopSource() {
        override val id: String = "builtin:all"
        override val displayName: String = "All Sources"
        override val subtitle: String = "Every installed extension"
    }

    data class AndroidCs3Plugin(
        val internalName: String,
        override val displayName: String,
        val repositoryUrl: String?,
        val filePath: String,
    ) : DesktopSource() {
        override val id: String = "cs3:$internalName"
        override val subtitle: String = "Loaded via Windows DEX Loader"
    }
}

data class TaggedSearchResult(
    val item: SearchResponse,
    val source: DesktopSource,
)

/**
 * Windows/JVM media catalog with in-memory Home caching, pagination,
 * multi-source search, and stream extraction.
 */
class DesktopMediaRepository {
    private val tmdbProvider: MainAPI = object : TmdbProvider() {
        override val useMetaLoadResponse: Boolean = true
    }

    private val skipTimes = SkipTimes()

    init {
        // Extensions store the ids of a show under these names. Left empty they would overwrite each other.
        LoadResponse.malIdPrefix = "mal"
        LoadResponse.aniListIdPrefix = "anilist"
        LoadResponse.kitsuIdPrefix = "kitsu"
        LoadResponse.simklIdPrefix = "simkl"
    }

    @Volatile
    private var installedSources: List<DesktopSource> = emptyList()

    val downloads = DesktopDownloads(links = { sourceId, data ->
        val source = if (sourceId == DesktopSource.AllSources.id) DesktopSource.AllSources
        else installedSources.firstOrNull { it.id == sourceId } ?: error("The extension of this download is not installed.")
        loadLinks(source, data, waitForAll = true)
    })

    val merged = MergedCatalog(
        backend = object : MergedBackend {
            override fun sources(): List<DesktopSource> = installedSources

            override suspend fun search(source: DesktopSource, query: String): List<SearchResponse> =
                this@DesktopMediaRepository.search(source, query)

            override suspend fun load(source: DesktopSource, item: SearchResponse): LoadResponse? =
                withContext(Dispatchers.IO) {
                    providersFor(source, item.apiName).firstNotNullOfOrNull { api ->
                        runCatching { retryTransientNetwork { api.load(item.url) } }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                            .getOrNull()
                    }
                }

            override suspend fun links(source: DesktopSource, apiName: String, data: String): ExtractedMediaLinks =
                extractLinks(withContext(Dispatchers.IO) { providersFor(source, apiName) }, data)
        },
        probe = HttpLinkProbe,
        scoreFile = java.io.File(DesktopRepositoryManager.defaultDataDir(), "merged_sources.json"),
    )

    /** An extension can register several providers. Use the one the item came from when it is known. */
    private suspend fun providersFor(source: DesktopSource, apiName: String): List<MainAPI> {
        val all = resolveProviders(source)
        return all.filter { it.name == apiName }.ifEmpty { all }
    }

    private val cachedHomeRows = ConcurrentHashMap<String, List<HomePageList>>()
    private val cachedSearches = ConcurrentHashMap<String, List<SearchResponse>>()
    private val homeCacheJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    @kotlinx.serialization.Serializable
    private data class DiskHomeItem(
        val name: String,
        val url: String,
        val posterUrl: String? = null,
        val typeName: String = "Movie",
        val apiName: String = "",
    )

    @kotlinx.serialization.Serializable
    private data class DiskHomeSection(
        val name: String,
        val items: List<DiskHomeItem>,
    )

    private fun homeCacheFile(sourceId: String): java.io.File {
        val dir = java.io.File(DesktopRepositoryManager.defaultDataDir(), "home_cache").apply { mkdirs() }
        val safe = sourceId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return java.io.File(dir, "$safe.json")
    }

    suspend fun getDiskCachedHomeRows(source: DesktopSource): List<HomePageList>? = withContext(Dispatchers.IO) {
        cachedHomeRows[source.id]?.let { return@withContext it }
        val file = homeCacheFile(source.id)
        if (!file.isFile) return@withContext null
        runCatching {
            val sections = homeCacheJson.decodeFromString<List<DiskHomeSection>>(file.readText())
            sections.mapNotNull { sec ->
                val list = sec.items.map { item ->
                    val tvType = TvType.entries.firstOrNull { it.name == item.typeName } ?: TvType.Movie
                    DesktopSearchResult(
                        name = item.name,
                        url = item.url,
                        apiName = item.apiName,
                        type = tvType,
                        posterUrl = item.posterUrl,
                    )
                }
                if (list.isEmpty()) null else HomePageList(name = sec.name, list = list)
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun saveDiskHomeRows(sourceId: String, rows: List<HomePageList>) {
        if (rows.isEmpty()) return
        runCatching {
            val payload = rows.map { sec ->
                DiskHomeSection(
                    name = sec.name,
                    items = sec.list.take(30).map { item ->
                        DiskHomeItem(
                            name = item.name,
                            url = item.url,
                            posterUrl = item.posterUrl,
                            typeName = (item.type ?: TvType.Movie).name,
                            apiName = item.apiName,
                        )
                    },
                )
            }
            homeCacheFile(sourceId).writeText(homeCacheJson.encodeToString(payload))
        }
    }
    private val homePageBySource = ConcurrentHashMap<String, Int>()
    private val sectionPageByKey = ConcurrentHashMap<String, Int>()
    private val sectionMainPageByKey = ConcurrentHashMap<String, com.lagradost.cloudstream3.MainPageData>()
    private val cachedDetails = ConcurrentHashMap<String, LoadResponse>()
    private val inFlightDetails = ConcurrentHashMap<String, Deferred<LoadResponse?>>()
    private val cachedFallbackRecs = ConcurrentHashMap<String, List<SearchResponse>>()

    fun availableSources(downloadedPlugins: List<Plugin>): List<DesktopSource> {
        val pluginSources = downloadedPlugins
            .filter { it.downloadLocation != null }
            .distinctBy { it.info.internalName }
            .map { plugin ->
                DesktopSource.AndroidCs3Plugin(
                    internalName = plugin.info.internalName,
                    displayName = plugin.info.name,
                    repositoryUrl = plugin.info.repositoryUrl ?: plugin.source?.repositoryUrl,
                    filePath = plugin.downloadLocation!!,
                )
            }
        val sources = listOf(DesktopSource.Tmdb) + pluginSources
        if (sources != installedSources) {
            installedSources = sources
            merged.reset()
            cachedDetails.keys.removeAll { it.startsWith("${DesktopSource.AllSources.id}|") }
        }
        return sources
    }

    fun getCachedHomeRows(sourceId: String): List<HomePageList>? = cachedHomeRows[sourceId]

    private suspend fun resolveProviders(source: DesktopSource): List<MainAPI> = when (source) {
        DesktopSource.Tmdb -> listOf(tmdbProvider)
        // Never asked directly, MergedCatalog asks the extensions behind it
        DesktopSource.AllSources -> emptyList()
        is DesktopSource.AndroidCs3Plugin -> {
            val providers = DesktopCs3Loader.loadProviders(source.filePath).getOrThrow()
            if (providers.isEmpty()) {
                error("No MainAPI providers were registered by ${source.displayName}")
            }
            providers
        }
    }

    suspend fun loadHomeRows(source: DesktopSource, forceRefresh: Boolean = false): List<HomePageList> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                cachedHomeRows[source.id]?.let { return@withContext it }
            }
            val rows = fetchHomePage(source, page = 1)
            cachedHomeRows[source.id] = rows
            homePageBySource[source.id] = 1
            sectionPageByKey.keys.removeAll { it.startsWith("${source.id}|") }
            sectionMainPageByKey.keys.removeAll { it.startsWith("${source.id}|") }
            saveDiskHomeRows(source.id, rows)
            rows
        }

    data class LoadMoreResult(
        val rows: List<HomePageList>,
        val addedCount: Int,
        val page: Int,
    )

    suspend fun loadMoreHomeRows(source: DesktopSource): LoadMoreResult = withContext(Dispatchers.IO) {
        val nextPage = (homePageBySource[source.id] ?: 1) + 1
        val incoming = fetchHomePage(source, page = nextPage)
        val existing = cachedHomeRows[source.id].orEmpty()

        var addedCount = 0
        val mergedMap = LinkedHashMap<String, MutableList<SearchResponse>>()
        existing.forEach { section ->
            mergedMap.getOrPut(section.name) { mutableListOf() }.addAll(section.list)
        }
        incoming.forEach { section ->
            val target = mergedMap.getOrPut(section.name) { mutableListOf() }
            val seenUrls = target.mapTo(HashSet()) { it.url }
            section.list.forEach { item ->
                if (seenUrls.add(item.url)) {
                    target.add(item)
                    addedCount++
                }
            }
        }

        val merged = mergedMap.map { (name, list) -> HomePageList(name = name, list = list) }
        cachedHomeRows[source.id] = merged
        homePageBySource[source.id] = nextPage
        LoadMoreResult(rows = merged, addedCount = addedCount, page = nextPage)
    }

    suspend fun loadMoreForSection(
        source: DesktopSource,
        sectionName: String,
    ): LoadMoreResult = withContext(Dispatchers.IO) {
        val secKey = "${source.id}|${sectionName.lowercase()}"
        val nextPage = (sectionPageByKey[secKey] ?: homePageBySource[source.id] ?: 1) + 1
        val providers = resolveProviders(source)
        val incomingForSection = mutableListOf<SearchResponse>()

        val recordedPageData = sectionMainPageByKey[secKey]
        for (api in providers) {
            if (!api.hasMainPage || api.mainPage.isEmpty()) continue
            val targetPageData = recordedPageData
                ?: api.mainPage.firstOrNull { it.name.equals(sectionName, ignoreCase = true) }
            if (targetPageData != null) {
                val items = fetchSingleMainPage(api, targetPageData, nextPage).getOrElse { emptyList() }
                val matched = items.filter { it.name.equals(sectionName, ignoreCase = true) }
                val toAdd = if (matched.isNotEmpty()) matched else items
                toAdd.forEach { incomingForSection.addAll(it.list) }
            }
        }

        if (incomingForSection.isEmpty()) {
            val fallbackAll = fetchHomePage(source, page = nextPage)
            fallbackAll.firstOrNull { it.name.equals(sectionName, ignoreCase = true) }
                ?.let { incomingForSection.addAll(it.list) }
        }

        val existing = cachedHomeRows[source.id].orEmpty()
        var addedCount = 0
        val updatedRows = existing.map { section ->
            if (!section.name.equals(sectionName, ignoreCase = true)) {
                section
            } else {
                val combined = section.list.toMutableList()
                val seenUrls = combined.mapTo(HashSet()) { it.url }
                incomingForSection.forEach { item ->
                    if (seenUrls.add(item.url)) {
                        combined.add(item)
                        addedCount++
                    }
                }
                HomePageList(name = section.name, list = combined)
            }
        }

        cachedHomeRows[source.id] = updatedRows
        sectionPageByKey[secKey] = nextPage
        LoadMoreResult(rows = updatedRows, addedCount = addedCount, page = nextPage)
    }

    private suspend fun fetchSingleMainPage(
        api: MainAPI,
        pageData: com.lagradost.cloudstream3.MainPageData,
        page: Int,
    ): Result<List<HomePageList>> = runCatching {
        val request = MainPageRequest(
            name = pageData.name,
            data = pageData.data,
            horizontalImages = pageData.horizontalImages,
        )
        try {
            retryTransientNetwork {
                api.getMainPage(page, request)?.items.orEmpty()
            }
        } catch (t: IllegalArgumentException) {
            if (!pageData.data.startsWith("http") && api.mainUrl.startsWith("http")) {
                val fixedUrl = "${api.mainUrl.trimEnd('/')}/${pageData.data.trimStart('/')}"
                val retryReq = MainPageRequest(pageData.name, fixedUrl, pageData.horizontalImages)
                retryTransientNetwork {
                    api.getMainPage(page, retryReq)?.items.orEmpty()
                }
            } else {
                throw t
            }
        }
    }

    private suspend fun fetchHomePage(source: DesktopSource, page: Int): List<HomePageList> {
        val providers = resolveProviders(source)
        val collected = Collections.synchronizedList(mutableListOf<HomePageList>())
        var lastError: Throwable? = null

        val completed = withTimeoutOrNull(22_000L) {
            val job = extractionScope.launch {
                for (api in providers) {
                    if (!api.hasMainPage || api.mainPage.isEmpty()) continue
                    coroutineScope {
                        api.mainPage.take(4).map { pageData ->
                            async {
                                fetchSingleMainPage(api, pageData, page)
                                    .onSuccess { items ->
                                        val nonEmpty = items.filter { it.list.isNotEmpty() }
                                        nonEmpty.forEach { item ->
                                            sectionMainPageByKey["${source.id}|${item.name.lowercase()}"] = pageData
                                        }
                                        collected.addAll(nonEmpty)
                                    }
                                    .onFailure { lastError = it }
                            }
                        }.awaitAll()
                    }
                }
            }
            try {
                job.join()
                true
            } finally {
                if (job.isActive) job.cancel()
            }
        }

        if (collected.isEmpty()) {
            if (completed == null) {
                throw IllegalStateException("Loading ${source.displayName} timed out (22s). Try Refresh or enable Cloudflare DoH in Settings.")
            }
            lastError?.let { throw it }
        }
        return collected.toList()
    }

    suspend fun search(source: DesktopSource, query: String): List<SearchResponse> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val trimmed = query.trim()
        val cacheKey = "${source.id}|${trimmed.lowercase()}"
        cachedSearches[cacheKey]?.let { return@withContext it }
        val providers = resolveProviders(source)
        val collected = mutableListOf<SearchResponse>()
        var lastError: Throwable? = null

        for (api in providers) {
            try {
                val results = api.search(trimmed, 1)?.items ?: api.search(trimmed).orEmpty()
                collected.addAll(results)
            } catch (t: Throwable) {
                lastError = t
            }
        }

        if (collected.isEmpty() && lastError != null) {
            throw lastError
        }
        if (collected.isNotEmpty()) {
            if (cachedSearches.size > 30) cachedSearches.clear()
            cachedSearches[cacheKey] = collected
        }
        collected
    }

    fun searchAllSourcesStreaming(
        sources: List<DesktopSource>,
        query: String,
    ): Flow<Pair<DesktopSource, List<SearchResponse>>> = channelFlow {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@channelFlow
        for (src in sources) {
            launch(Dispatchers.IO) {
                val items = withTimeoutOrNull(8_000L) {
                    runCatching { search(src, trimmed) }.getOrElse { emptyList() }
                } ?: emptyList()
                send(src to items)
            }
        }
    }

    suspend fun searchAllSources(
        sources: List<DesktopSource>,
        query: String,
    ): List<TaggedSearchResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val trimmed = query.trim()
        sources.map { src ->
            async {
                runCatching {
                    search(src, trimmed).map { item -> TaggedSearchResult(item = item, source = src) }
                }.getOrElse { emptyList() }
            }
        }.awaitAll().flatten()
    }

    fun getCachedDetails(source: DesktopSource, url: String): LoadResponse? =
        cachedDetails["${source.id}|$url"]

    suspend fun prefetchDetails(source: DesktopSource, url: String) {
        val cacheKey = "${source.id}|$url"
        if (cachedDetails.containsKey(cacheKey) || inFlightDetails.containsKey(cacheKey)) return
        runCatching { loadDetails(source, url) }
    }

    suspend fun loadDetails(source: DesktopSource, url: String): LoadResponse? = withContext(Dispatchers.IO) {
        val cacheKey = "${source.id}|$url"
        cachedDetails[cacheKey]?.let { return@withContext it }
        if (source is DesktopSource.AllSources) {
            return@withContext merged.loadDetails(url).also { cachedDetails[cacheKey] = it }
        }

        inFlightDetails[cacheKey]?.let { existing ->
            runCatching { existing.await() }.getOrNull()?.let { return@withContext it }
        }

        val deferred = extractionScope.async {
            val providers = resolveProviders(source)
            var lastError: Throwable? = null
            for (api in providers) {
                try {
                    val result = api.load(url)
                    if (result != null) {
                        if (cachedDetails.size > 100) cachedDetails.clear()
                        cachedDetails[cacheKey] = result
                        return@async result
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    lastError = t
                }
            }
            lastError?.let { throw it }
            null
        }
        val prev = inFlightDetails.putIfAbsent(cacheKey, deferred)
        val active = prev ?: deferred
        if (prev != null) deferred.cancel()
        try {
            val completed = withTimeoutOrNull(30_000L) {
                active.await()
            }
            if (completed == null && !active.isCompleted) {
                active.cancel()
                inFlightDetails.remove(cacheKey, active)
                throw IllegalStateException("Loading details timed out (30s). Tap Retry or try enabling Cloudflare DoH in Settings.")
            }
            completed
        } finally {
            if (prev == null) {
                inFlightDetails.remove(cacheKey, deferred)
            }
        }
    }

    /** Shows like [title] for the home screen. Empty when it is not certain which show is meant. */
    suspend fun loadSimilar(title: String, kind: MergedKind?): List<SearchResponse> = withContext(Dispatchers.IO) {
        val wanted = MergedTitles.parse(title).key
        cachedSimilar["$kind|$wanted"]?.let { return@withContext it }
        withTimeoutOrNull(20_000L) {
            runCatching {
                val match = tmdbProvider.search(MergedTitles.displayName(title), 1)?.items.orEmpty().firstOrNull {
                    MergedTitles.parse(it.name).key == wanted && (kind == null || MergedTitles.kindOf(it.type) == kind)
                }
                match?.let { tmdbProvider.load(it.url)?.recommendations }.orEmpty()
                    .also { cachedSimilar["$kind|$wanted"] = it }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
        }.orEmpty()
    }

    private val cachedSimilar = ConcurrentHashMap<String, List<SearchResponse>>()

    suspend fun loadTmdbFallbackRecommendations(title: String): List<SearchResponse> = withContext(Dispatchers.IO) {
        val cleanTitle = title
            .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleanTitle.isBlank()) return@withContext emptyList()
        val cacheKey = cleanTitle.lowercase()
        cachedFallbackRecs[cacheKey]?.let { return@withContext it }
        runCatching {
            val match = tmdbProvider.search(cleanTitle, 1)?.items?.firstOrNull() ?: return@runCatching emptyList()
            val recs = tmdbProvider.load(match.url)?.recommendations.orEmpty()
            if (cachedFallbackRecs.size > 100) cachedFallbackRecs.clear()
            cachedFallbackRecs[cacheKey] = recs
            recs
        }.getOrElse { emptyList() }
    }

    private val skipIds = ConcurrentHashMap<String, SkipIds>()

    /** Intro, recap and credits of an episode. Empty when nobody knows them. */
    suspend fun loadSkipSegments(
        source: DesktopSource,
        item: SearchResponse,
        episode: com.lagradost.cloudstream3.Episode?,
        durationMs: Long,
    ): List<SkipSegment> = withContext(Dispatchers.IO) {
        val ids = skipIds["${source.id}|${item.url}"] ?: run {
            val details = getCachedDetails(source, item.url)
                ?: runCatching { loadDetails(source, item.url) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
                ?: return@withContext emptyList()
            val own = SkipIds.of(details)
            val found = if (own.isEmpty && !own.isMovie) own.copy(tmdb = findTmdbSeries(details)) else own
            // Not kept when empty, the lookup may only have failed for the moment
            found.also { if (!it.isEmpty) skipIds["${source.id}|${item.url}"] = it }
        }
        skipTimes.online(ids, episode?.season ?: 1, episode?.episode, durationMs)
    }

    /** Only an exact and unambiguous title counts: skip times of another show would be worse than none. */
    private suspend fun findTmdbSeries(details: LoadResponse): String? {
        val wanted = MergedTitles.parse(details.name)
        val year = details.year ?: wanted.year
        val matches = withTimeoutOrNull(10_000L) {
            runCatching { tmdbProvider.search(MergedTitles.displayName(details.name), 1)?.items }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull()
        }.orEmpty().filter { MergedTitles.kindOf(it.type) == MergedKind.Series && MergedTitles.parse(it.name).key == wanted.key }
        val sameYear = matches.filter { match ->
            val matchYear = (match as? com.lagradost.cloudstream3.TvSeriesSearchResponse)?.year
            year == null || matchYear == null || kotlin.math.abs(matchYear - year) <= 1
        }
        return sameYear.singleOrNull()?.let { SkipIds.tmdbIdIn(it.url) }
    }

    /** @property session set for merged shows, where more links keep arriving during playback */
    data class ExtractedMediaLinks(
        val links: List<ExtractorLink>,
        val subtitles: List<SubtitleFile>,
        val session: MergedLinkSession? = null,
    )

    private val extractionScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    /** @param waitForAll only matters for merged shows: wait for every extension instead of the first good link */
    suspend fun loadLinks(
        source: DesktopSource,
        data: String,
        waitForAll: Boolean = false,
    ): ExtractedMediaLinks {
        if (!waitForAll) downloads.localLinks(source.id, data)?.let { return it }
        if (source is DesktopSource.AllSources) {
            val session = merged.openLinks(data, waitForAll)
            val links = session.links.value.map { it.link }
            return ExtractedMediaLinks(links, session.subtitlesFor(links.first().url), session)
        }
        if (source is DesktopSource.Tmdb) {
            throw IllegalStateException(
                "TMDB is a metadata catalog and does not host playable video streams. Search this title in Search to stream from an installed extension."
            )
        }
        return extractLinks(withContext(Dispatchers.IO) { resolveProviders(source) }, data)
    }

    private suspend fun extractLinks(providers: List<MainAPI>, data: String): ExtractedMediaLinks {
        val links = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val subtitles = Collections.synchronizedList(mutableListOf<SubtitleFile>())
        var lastError: Throwable? = null

        for (api in providers) {
            val providerJob = extractionScope.launch {
                try {
                    retryTransientNetwork {
                        api.loadLinks(
                            data = data,
                            isCasting = false,
                            subtitleCallback = { sub -> subtitles.add(sub) },
                            callback = { link -> links.add(link) },
                        )
                    }
                } catch (t: Throwable) {
                    if (t !is kotlinx.coroutines.CancellationException) {
                        lastError = t
                    }
                }
            }
            try {
                val completed = withTimeoutOrNull(18_000L) {
                    providerJob.join()
                    true
                }
                if (completed == null) {
                    providerJob.cancel()
                    if (links.isEmpty()) {
                        lastError = IllegalStateException("Stream extraction timed out (18s). Try another source or Retry.")
                    }
                }
            } finally {
                if (providerJob.isActive) {
                    providerJob.cancel()
                }
            }
            if (links.isNotEmpty()) break
        }

        if (links.isEmpty() && lastError != null) {
            throw lastError!!
        }

        val sortedLinks = links
            .distinctBy { "${it.url}|${it.name}" }
            .sortedByDescending { linkQualityScore(it) }
        val uniqueSubs = subtitles.distinctBy { it.url }

        return ExtractedMediaLinks(links = sortedLinks, subtitles = uniqueSubs)
    }

    private fun linkQualityScore(link: ExtractorLink): Int {
        val text = "${link.name} ${link.source} ${link.url}".lowercase()
        val inferred = when {
            "2160" in text || "4k" in text || "uhd" in text -> 2160
            "1440" in text || "2k" in text -> 1440
            "1080" in text || "fhd" in text -> 1080
            "720" in text || " hd" in text -> 720
            "480" in text -> 480
            "360" in text -> 360
            else -> 0
        }
        return maxOf(link.quality, inferred)
    }

    private suspend fun <T> retryTransientNetwork(
        maxAttempts: Int = 3,
        block: suspend () -> T,
    ): T {
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            try {
                return block()
            } catch (t: Throwable) {
                lastError = t
                if (!isTransientNetworkError(t) || attempt == maxAttempts) {
                    throw t
                }
                delay(350L * attempt)
            }
        }
        throw lastError ?: IllegalStateException("Network request failed")
    }

    private fun isTransientNetworkError(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is SocketException || cur is SSLException || cur is EOFException || cur is SocketTimeoutException) {
                return true
            }
            val msg = cur.message.orEmpty()
            if (msg.contains("Connection reset", ignoreCase = true) ||
                msg.contains("Broken pipe", ignoreCase = true) ||
                msg.contains("unexpected end of stream", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }
}
