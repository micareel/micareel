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

    suspend fun loadHome(source: AndroidSource, forceRefresh: Boolean = false): List<HomePageList> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                cachedHomeRows[source.id]?.let { return@withContext it }
            }
            val api = resolveMainApi(source)
            val pages = api.mainPage
            if (pages.isEmpty()) return@withContext emptyList()

            val loaded = coroutineScope {
                pages.take(6).map { page ->
                    async {
                        runCatching {
                            withTimeoutOrNull(14_000L) {
                                api.getMainPage(1, MainPageRequest(page.name, page.data, false))
                            }?.items.orEmpty()
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().filter { it.list.isNotEmpty() }
            }

            if (loaded.isNotEmpty()) {
                cachedHomeRows[source.id] = loaded
                saveDiskHomeRows(source.id, loaded)
            }
            loaded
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
        val api = resolveMainApi(source)
        val result = api.search(query)?.toList().orEmpty()
        if (result.isNotEmpty()) {
            cachedSearches[cacheKey] = result
        }
        return result
    }

    suspend fun loadDetails(source: AndroidSource, url: String): LoadResponse? = withContext(Dispatchers.IO) {
        val api = resolveMainApi(source)
        withTimeoutOrNull(15_000L) {
            api.load(url)
        }
    }

    suspend fun loadLinks(source: AndroidSource, data: String): ExtractedStreams = withContext(Dispatchers.IO) {
        val api = resolveMainApi(source)
        val links = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val subs = Collections.synchronizedList(mutableListOf<SubtitleFile>())

        withTimeoutOrNull(20_000L) {
            api.loadLinks(
                data = data,
                isCasting = false,
                subtitleCallback = { sub -> subs.add(sub) },
                callback = { link -> links.add(link) },
            )
        }
        ExtractedStreams(
            links = links.distinctBy { it.url },
            subtitles = subs.distinctBy { it.url },
        )
    }

    private suspend fun resolveMainApi(source: AndroidSource): MainAPI {
        return when (source) {
            AndroidSource.Tmdb -> tmdbProvider
            is AndroidSource.AndroidCs3Plugin -> {
                val providers = AndroidCs3Loader.loadProviders(context, source.filePath).getOrThrow()
                providers.firstOrNull()
                    ?: error("Extension '${source.displayName}' did not register a MainAPI provider")
            }
        }
    }

    data class ExtractedStreams(
        val links: List<ExtractorLink>,
        val subtitles: List<SubtitleFile>,
    )
}
