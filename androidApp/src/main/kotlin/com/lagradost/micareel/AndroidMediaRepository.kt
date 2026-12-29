package com.lagradost.micareel

import android.content.Context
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

sealed class AndroidSource {
    abstract val id: String
    abstract val displayName: String
    abstract val subtitle: String

    data object Tmdb : AndroidSource() {
        override val id: String = "builtin:tmdb"
        override val displayName: String = "TMDB"
        override val subtitle: String = "themoviedb.org (Built-in)"
    }

    data class AndroidCs3Plugin(
        val internalName: String,
        override val displayName: String,
        val repositoryUrl: String?,
        val filePath: String,
    ) : AndroidSource() {
        override val id: String = "cs3:$internalName"
        override val subtitle: String = "Loaded via Android DEX Loader"
    }
}

data class AndroidTaggedSearchResult(
    val item: SearchResponse,
    val source: AndroidSource,
)

class AndroidMediaRepository(private val context: Context) {
    private val tmdbProvider: MainAPI = object : TmdbProvider() {
        override val useMetaLoadResponse: Boolean = true
    }

    private val cachedHomeRows = ConcurrentHashMap<String, List<HomePageList>>()
    private val cachedSearches = ConcurrentHashMap<String, List<SearchResponse>>()
    private val cachedDetails = ConcurrentHashMap<String, LoadResponse>()
    private val homeCacheJson = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class DiskHomeItem(
        val name: String,
        val url: String,
        val posterUrl: String? = null,
        val typeName: String = "Movie",
        val apiName: String = "",
    )

    @Serializable
    private data class DiskHomeSection(
        val name: String,
        val items: List<DiskHomeItem>,
    )

    private fun homeCacheFile(sourceId: String): File {
        val dir = File(File(context.filesDir, "MicaReel"), "home_cache").apply { mkdirs() }
        val safe = sourceId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(dir, "$safe.json")
    }

    suspend fun getDiskCachedHomeRows(source: AndroidSource): List<HomePageList>? = withContext(Dispatchers.IO) {
        cachedHomeRows[source.id]?.let { return@withContext it }
        val file = homeCacheFile(source.id)
        if (!file.isFile) return@withContext null
        runCatching {
            val sections = homeCacheJson.decodeFromString<List<DiskHomeSection>>(file.readText())
            sections.mapNotNull { sec ->
                val list = sec.items.map { item ->
                    val tvType = TvType.entries.firstOrNull { it.name == item.typeName } ?: TvType.Movie
                    AndroidSearchResult(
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
            val sections = rows.map { row ->
                DiskHomeSection(
                    name = row.name,
                    items = row.list.take(25).map { item ->
                        DiskHomeItem(
                            name = item.name,
                            url = item.url,
                            posterUrl = item.posterUrl,
                            typeName = item.type?.name ?: "Movie",
                            apiName = item.apiName,
                        )
                    },
                )
            }
            homeCacheFile(sourceId).writeText(homeCacheJson.encodeToString(sections))
        }
    }

    fun availableSources(downloadedPlugins: List<Plugin>): List<AndroidSource> {
        val builtIns = listOf(AndroidSource.Tmdb)
        val installed = downloadedPlugins
            .filter { !it.downloadLocation.isNullOrBlank() }
            .map { plugin ->
                AndroidSource.AndroidCs3Plugin(
                    internalName = plugin.info.internalName,
                    displayName = plugin.info.name,
                    repositoryUrl = plugin.info.repositoryUrl,
                    filePath = plugin.downloadLocation!!,
                )
            }
            .distinctBy { it.internalName }
        return builtIns + installed
    }

    suspend fun loadHome(source: AndroidSource, forceRefresh: Boolean = false, page: Int = 1): List<HomePageList> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh && page == 1) {
                cachedHomeRows[source.id]?.let { return@withContext it }
            }
            val providers = resolveProviders(source)
            var firstError: Throwable? = null
            val loaded = mutableListOf<HomePageList>()
            for (api in providers) {
                val pages = api.mainPage
                if (pages.isEmpty()) continue
                val rows = coroutineScope {
                    pages.take(6).map { pageReq ->
                        async {
                            runCatching {
                                withTimeoutOrNull(12_000L) {
                                    api.getMainPage(page, MainPageRequest(pageReq.name, pageReq.data, false))
                                }?.items.orEmpty()
                            }.onFailure { err ->
                                if (firstError == null) firstError = err
                            }.getOrDefault(emptyList())
                        }
                    }.awaitAll().flatten().filter { it.list.isNotEmpty() }
                }
                if (rows.isNotEmpty()) {
                    loaded.addAll(rows)
                    break
                }
            }

            if (loaded.isEmpty() && firstError != null) {
                throw firstError!!
            }

            if (loaded.isNotEmpty() && page == 1) {
                cachedHomeRows[source.id] = loaded
                saveDiskHomeRows(source.id, loaded)
            }
            loaded
        }

    suspend fun getAvailableCategories(source: AndroidSource): List<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                resolveProviders(source)
                    .flatMap { it.mainPage }
                    .map { it.name.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
            }.getOrDefault(emptyList())
        }

    suspend fun loadSectionPage(
        source: AndroidSource,
        sectionName: String,
        page: Int,
    ): List<SearchResponse> = withContext(Dispatchers.IO) {
        val providers = resolveProviders(source)
        for (api in providers) {
            val match = api.mainPage.firstOrNull { it.name.equals(sectionName, ignoreCase = true) }
                ?: api.mainPage.firstOrNull { sectionName.contains(it.name, ignoreCase = true) || it.name.contains(sectionName, ignoreCase = true) }
                ?: continue
            val items = runCatching {
                withTimeoutOrNull(12_000L) {
                    api.getMainPage(page, MainPageRequest(match.name, match.data, false))
                }?.items?.flatMap { it.list }.orEmpty()
            }.getOrDefault(emptyList())
            if (items.isNotEmpty()) return@withContext items
        }
        // Fallback: load full page and pick matching section
        val all = runCatching { loadHome(source, forceRefresh = true, page = page) }.getOrDefault(emptyList())
        all.firstOrNull { it.name.equals(sectionName, ignoreCase = true) }?.list.orEmpty()
    }

    fun searchAllSourcesFlow(
        query: String,
        sources: List<AndroidSource>,
    ): Flow<List<AndroidTaggedSearchResult>> = channelFlow {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            send(emptyList())
            return@channelFlow
        }
        val aggregated = Collections.synchronizedList(mutableListOf<AndroidTaggedSearchResult>())
        coroutineScope {
            sources.forEach { src ->
                launch(Dispatchers.IO) {
                    val items = runCatching {
                        withTimeoutOrNull(12_000L) {
                            searchSingleSource(src, trimmed)
                        }.orEmpty()
                    }.getOrDefault(emptyList())
                    if (items.isNotEmpty()) {
                        aggregated.addAll(items.map { AndroidTaggedSearchResult(it, src) })
                        send(aggregated.toList())
                    }
                }
            }
        }
        send(aggregated.toList())
    }

    private suspend fun searchSingleSource(source: AndroidSource, query: String): List<SearchResponse> {
        val cacheKey = "${source.id}::${query.lowercase()}"
        cachedSearches[cacheKey]?.let { return it }
        val providers = resolveProviders(source)
        val collected = mutableListOf<SearchResponse>()
        for (api in providers) {
            val result = runCatching {
                api.search(query, 1)?.items ?: api.search(query).orEmpty()
            }.getOrDefault(emptyList())
            collected.addAll(result)
        }
        if (collected.isNotEmpty()) {
            cachedSearches[cacheKey] = collected
        }
        return collected
    }

    suspend fun loadDetails(source: AndroidSource, url: String): LoadResponse? = withContext(Dispatchers.IO) {
        val cacheKey = "${source.id}|$url"
        cachedDetails[cacheKey]?.let { return@withContext it }

        val providers = resolveProviders(source)
        var lastError: Throwable? = null
        val completed = withTimeoutOrNull(25_000L) {
            for (api in providers) {
                try {
                    val result = api.load(url)
                    if (result != null) {
                        if (cachedDetails.size > 100) cachedDetails.clear()
                        cachedDetails[cacheKey] = result
                        return@withTimeoutOrNull result
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    lastError = t
                }
            }
            null
        }
        if (completed == null) {
            lastError?.let { throw it }
            throw IllegalStateException("Loading details timed out or returned empty from ${source.displayName}.")
        }
        completed
    }

    suspend fun loadLinksStreaming(
        source: AndroidSource,
        data: String,
        onLinkFound: (ExtractorLink, List<SubtitleFile>) -> Unit,
    ): ExtractedStreams = withContext(Dispatchers.IO) {
        val providers = resolveProviders(source)
        val links = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val subs = Collections.synchronizedList(mutableListOf<SubtitleFile>())
        val seenUrls = Collections.synchronizedSet(mutableSetOf<String>())

        withTimeoutOrNull(25_000L) {
            for (api in providers) {
                val found = runCatching {
                    api.loadLinks(
                        data = data,
                        isCasting = false,
                        subtitleCallback = { sub -> subs.add(sub) },
                        callback = { link ->
                            if (seenUrls.add(link.url)) {
                                links.add(link)
                                onLinkFound(link, subs.toList().distinctBy { it.url })
                            }
                        },
                    )
                }.isSuccess
                if (found && links.isNotEmpty()) break
            }
        }
        val sortedLinks = links
            .distinctBy { it.url }
            .sortedWith(compareByDescending<ExtractorLink> { linkQualityScore(it) }.thenBy { it.name.lowercase() })
        ExtractedStreams(
            links = sortedLinks,
            subtitles = subs.distinctBy { it.url },
        )
    }

    suspend fun loadLinks(source: AndroidSource, data: String): ExtractedStreams = withContext(Dispatchers.IO) {
        val providers = resolveProviders(source)
        val links = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val subs = Collections.synchronizedList(mutableListOf<SubtitleFile>())

        withTimeoutOrNull(25_000L) {
            for (api in providers) {
                val found = runCatching {
                    api.loadLinks(
                        data = data,
                        isCasting = false,
                        subtitleCallback = { sub -> subs.add(sub) },
                        callback = { link -> links.add(link) },
                    )
                }.isSuccess
                if (found && links.isNotEmpty()) break
            }
        }
        val sortedLinks = links
            .distinctBy { it.url }
            .sortedByDescending { linkQualityScore(it) }
        ExtractedStreams(
            links = sortedLinks,
            subtitles = subs.distinctBy { it.url },
        )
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

    private suspend fun resolveProviders(source: AndroidSource): List<MainAPI> {
        return when (source) {
            AndroidSource.Tmdb -> listOf(tmdbProvider)
            is AndroidSource.AndroidCs3Plugin -> {
                val providers = AndroidCs3Loader.loadProviders(context, source.filePath).getOrThrow()
                if (providers.isEmpty()) {
                    error("Extension '${source.displayName}' did not register a MainAPI provider")
                }
                providers
            }
        }
    }

    data class ExtractedStreams(
        val links: List<ExtractorLink>,
        val subtitles: List<SubtitleFile>,
    )
}
