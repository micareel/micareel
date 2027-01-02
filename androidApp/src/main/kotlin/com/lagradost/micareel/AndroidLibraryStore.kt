package com.lagradost.micareel

import android.content.Context
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class SavedBookmark(
    val url: String,
    val name: String,
    val posterUrl: String? = null,
    val apiName: String = "",
    val typeName: String? = null,
    val sourceId: String,
    val sourceName: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class WatchHistoryEntry(
    val url: String,
    val name: String,
    val posterUrl: String? = null,
    val apiName: String = "",
    val typeName: String? = null,
    val sourceId: String,
    val sourceName: String,
    val episodeTitle: String? = null,
    val episodeIndex: Int = -1,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watchedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class AndroidLibraryState(
    val bookmarks: List<SavedBookmark> = emptyList(),
    val history: List<WatchHistoryEntry> = emptyList(),
    val watchedEpisodes: Set<String> = emptySet(),
    val collections: Map<String, List<SavedBookmark>> = mapOf(
        "Watchlist" to emptyList(),
        "Favorites" to emptyList(),
    ),
)

data class AndroidSearchResult(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override var type: TvType?,
    override var posterUrl: String?,
    override var posterHeaders: Map<String, String>? = null,
    override var id: Int? = null,
    override var quality: SearchQuality? = null,
    override var score: Score? = null,
) : SearchResponse

fun SavedBookmark.toSearchResponse(): SearchResponse = AndroidSearchResult(
    name = name,
    url = url,
    apiName = apiName,
    type = typeName?.let { raw -> TvType.entries.firstOrNull { it.name == raw } },
    posterUrl = posterUrl,
)

fun WatchHistoryEntry.toSearchResponse(): SearchResponse = AndroidSearchResult(
    name = name,
    url = url,
    apiName = apiName,
    type = typeName?.let { raw -> TvType.entries.firstOrNull { it.name == raw } },
    posterUrl = posterUrl,
)

class AndroidLibraryStore(private val context: Context) {
    private var file = AndroidProfiles.libraryFileFor(context, AndroidProfiles.getActiveProfile(context).id)
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<AndroidLibraryState> = _state.asStateFlow()

    fun switchProfile(profileId: String) {
        synchronized(lock) {
            file = AndroidProfiles.libraryFileFor(context, profileId)
            _state.value = loadFromDisk()
        }
    }

    private fun loadFromDisk(): AndroidLibraryState = synchronized(lock) {
        if (!file.exists()) return AndroidLibraryState()
        return runCatching {
            json.decodeFromString<AndroidLibraryState>(file.readText(Charsets.UTF_8))
        }.getOrElse { AndroidLibraryState() }
    }

    private fun saveToDisk(state: AndroidLibraryState) {
        synchronized(lock) {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(state), Charsets.UTF_8)
        }
        _state.value = state
    }

    fun isBookmarked(url: String): Boolean {
        val current = _state.value
        return current.bookmarks.any { it.url == url } ||
            current.collections.values.flatten().any { it.url == url }
    }

    fun toggleBookmark(item: SearchResponse, source: AndroidSource, collectionName: String = "Watchlist") {
        val current = _state.value
        val existingInCollection = current.collections[collectionName]?.any { it.url == item.url } == true
        val entry = SavedBookmark(
            url = item.url,
            name = item.name,
            posterUrl = item.posterUrl,
            apiName = item.apiName,
            typeName = item.type?.name,
            sourceId = source.id,
            sourceName = source.displayName,
        )

        val updatedCollections = current.collections.toMutableMap()
        val list = updatedCollections[collectionName].orEmpty().toMutableList()
        if (existingInCollection) {
            list.removeAll { it.url == item.url }
        } else {
            list.removeAll { it.url == item.url }
            list.add(0, entry)
        }
        updatedCollections[collectionName] = list

        val updatedBookmarks = if (updatedCollections.values.flatten().any { it.url == item.url }) {
            (listOf(entry) + current.bookmarks.filterNot { it.url == item.url }).distinctBy { it.url }
        } else {
            current.bookmarks.filterNot { it.url == item.url }
        }

        saveToDisk(current.copy(bookmarks = updatedBookmarks, collections = updatedCollections))
    }

    fun recordHistory(
        item: SearchResponse,
        source: AndroidSource,
        episodeTitle: String? = null,
        episodeIndex: Int = -1,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
    ) {
        val current = _state.value
        val entry = WatchHistoryEntry(
            url = item.url,
            name = item.name,
            posterUrl = item.posterUrl,
            apiName = item.apiName,
            typeName = item.type?.name,
            sourceId = source.id,
            sourceName = source.displayName,
            episodeTitle = episodeTitle,
            episodeIndex = episodeIndex,
            positionMs = positionMs,
            durationMs = durationMs,
            watchedAt = System.currentTimeMillis(),
        )
        val updatedHistory = listOf(entry) + current.history.filterNot { it.url == item.url }
        val updatedWatched = if (episodeIndex >= 0 && durationMs > 0L && positionMs >= (durationMs * 0.85).toLong()) {
            current.watchedEpisodes + "${item.url}#$episodeIndex"
        } else {
            current.watchedEpisodes
        }
        saveToDisk(current.copy(history = updatedHistory.take(100), watchedEpisodes = updatedWatched))
    }

    fun getSavedPositionMs(url: String, episodeIndex: Int): Long {
        val entry = _state.value.history.firstOrNull { it.url == url } ?: return 0L
        if (episodeIndex >= 0 && entry.episodeIndex != episodeIndex) return 0L
        return entry.positionMs
    }

    fun removeFromHistory(url: String) {
        val current = _state.value
        saveToDisk(current.copy(history = current.history.filterNot { it.url == url }))
    }

    fun clearHistory() {
        val current = _state.value
        saveToDisk(current.copy(history = emptyList()))
    }

    fun exportJson(): String = synchronized(lock) {
        json.encodeToString(_state.value)
    }

    fun importJson(raw: String): Boolean {
        return runCatching {
            val imported = json.decodeFromString<AndroidLibraryState>(raw)
            saveToDisk(imported)
            true
        }.getOrDefault(false)
    }
}
