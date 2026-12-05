package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.metaproviders.TmdbProvider
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream4.viewmodels.Plugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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

    private val cachedHomeRows = ConcurrentHashMap<String, List<HomePageList>>()
    private val homePageBySource = ConcurrentHashMap<String, Int>()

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
        return listOf(DesktopSource.Tmdb) + pluginSources
    }

    fun getCachedHomeRows(sourceId: String): List<HomePageList>? = cachedHomeRows[sourceId]

    private suspend fun resolveProviders(source: DesktopSource): List<MainAPI> = when (source) {
        DesktopSource.Tmdb -> listOf(tmdbProvider)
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

    private suspend fun fetchHomePage(source: DesktopSource, page: Int): List<HomePageList> {
        val providers = resolveProviders(source)
        val collected = mutableListOf<HomePageList>()
        var lastError: Throwable? = null

        for (api in providers) {
            if (!api.hasMainPage || api.mainPage.isEmpty()) continue
            for (pageData in api.mainPage.take(4)) {
                try {
                    val request = MainPageRequest(
                        name = pageData.name,
                        data = pageData.data,
                        horizontalImages = pageData.horizontalImages,
                    )
                    val items = retryTransientNetwork {
                        api.getMainPage(page, request)?.items.orEmpty()
                    }
                    collected.addAll(items.filter { it.list.isNotEmpty() })
                } catch (t: IllegalArgumentException) {
                    if (!pageData.data.startsWith("http") && api.mainUrl.startsWith("http")) {
                        runCatching {
                            val fixedUrl = "${api.mainUrl.trimEnd('/')}/${pageData.data.trimStart('/')}"
                            val retryReq = MainPageRequest(pageData.name, fixedUrl, pageData.horizontalImages)
                            api.getMainPage(page, retryReq)?.items.orEmpty()
                        }.onSuccess { retryItems ->
                            collected.addAll(retryItems.filter { it.list.isNotEmpty() })
                        }.onFailure { lastError = it }
                    } else {
                        lastError = t
                    }
                } catch (t: Throwable) {
                    lastError = t
                }
            }
        }

        if (collected.isEmpty() && lastError != null) {
            throw lastError
        }
        return collected
    }

    suspend fun search(source: DesktopSource, query: String): List<SearchResponse> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val providers = resolveProviders(source)
        val trimmed = query.trim()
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

    suspend fun loadDetails(source: DesktopSource, url: String): LoadResponse? = withContext(Dispatchers.IO) {
        val providers = resolveProviders(source)
        var lastError: Throwable? = null
        for (api in providers) {
            try {
                val result = retryTransientNetwork { api.load(url) }
                if (result != null) return@withContext result
            } catch (t: Throwable) {
                lastError = t
            }
        }
        lastError?.let { throw it }
        null
    }

    suspend fun loadTmdbFallbackRecommendations(title: String): List<SearchResponse> = withContext(Dispatchers.IO) {
        val cleanTitle = title
            .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleanTitle.isBlank()) return@withContext emptyList()
        runCatching {
            val match = tmdbProvider.search(cleanTitle)?.firstOrNull() ?: return@runCatching emptyList()
            tmdbProvider.load(match.url)?.recommendations.orEmpty()
        }.getOrElse { emptyList() }
    }

    data class ExtractedMediaLinks(
        val links: List<ExtractorLink>,
        val subtitles: List<SubtitleFile>,
    )

    suspend fun loadLinks(source: DesktopSource, data: String): ExtractedMediaLinks = withContext(Dispatchers.IO) {
        val providers = resolveProviders(source)
        val links = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val subtitles = Collections.synchronizedList(mutableListOf<SubtitleFile>())
        var lastError: Throwable? = null

        for (api in providers) {
            try {
                retryTransientNetwork {
                    api.loadLinks(
                        data = data,
                        isCasting = false,
                        subtitleCallback = { sub -> subtitles.add(sub) },
                        callback = { link -> links.add(link) },
                    )
                }
                if (links.isNotEmpty()) break
            } catch (t: Throwable) {
                lastError = t
            }
        }

        if (links.isEmpty() && lastError != null) {
            throw lastError
        }

        val sortedLinks = links
            .distinctBy { "${it.url}|${it.name}" }
            .sortedByDescending { it.quality }
        val uniqueSubs = subtitles.distinctBy { it.url }

        ExtractedMediaLinks(links = sortedLinks, subtitles = uniqueSubs)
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
