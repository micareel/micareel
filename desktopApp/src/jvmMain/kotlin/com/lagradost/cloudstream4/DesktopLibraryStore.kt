package com.lagradost.cloudstream4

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
    val episodeCount: Int = 0,
    /** Removed from "Continue Watching" but still in the history. Watching it again brings it back. */
    val hiddenFromHome: Boolean = false,
) {
    val isFinished: Boolean get() = durationMs > 0L && positionMs >= durationMs / 100 * 95
    val hasNextEpisode: Boolean get() = episodeIndex >= 0 && episodeIndex + 1 < episodeCount

    /** Started and not finished, or finished with another episode to go. Files from older versions have no count. */
    val belongsOnHome: Boolean
        get() = !hiddenFromHome && (!isFinished || hasNextEpisode || (episodeIndex >= 0 && episodeCount == 0))
}

@Serializable
data class DesktopLibraryState(
    val bookmarks: List<SavedBookmark> = emptyList(),
    val history: List<WatchHistoryEntry> = emptyList(),
    val watchedEpisodes: Set<String> = emptySet(),
    val collections: Map<String, List<SavedBookmark>> = mapOf(
        "Watchlist" to emptyList(),
        "Favorites" to emptyList(),
    ),
    /** Audio and subtitle choice by show */
    val trackChoices: Map<String, TrackChoice> = emptyMap(),
)

data class DesktopSearchResult(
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

fun SavedBookmark.toSearchResponse(): SearchResponse = DesktopSearchResult(
    name = name,
    url = url,
    apiName = apiName,
    type = typeName?.let { raw -> TvType.entries.firstOrNull { it.name == raw } },
    posterUrl = posterUrl,
)

fun WatchHistoryEntry.toSearchResponse(): SearchResponse = DesktopSearchResult(
    name = name,
    url = url,
    apiName = apiName,
    type = typeName?.let { raw -> TvType.entries.firstOrNull { it.name == raw } },
    posterUrl = posterUrl,
)

/**
 * Persistent Windows store for Bookmarks and Watch History in `%APPDATA%\MicaReel\library.json`.
 */
class DesktopLibraryStore(
    private val file: File = File(DesktopRepositoryManager.defaultDataDir(), "library.json"),
) {
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<DesktopLibraryState> = _state.asStateFlow()

    private fun loadFromDisk(): DesktopLibraryState = synchronized(lock) {
        if (!file.exists()) return DesktopLibraryState()
        return runCatching {
            json.decodeFromString<DesktopLibraryState>(file.readText(Charsets.UTF_8))
        }.getOrElse { DesktopLibraryState() }
    }

    private fun saveToDisk(newState: DesktopLibraryState) {
        synchronized(lock) {
            _state.value = newState
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(json.encodeToString(newState), Charsets.UTF_8)
            }
        }
    }

    fun isBookmarked(url: String): Boolean = _state.value.bookmarks.any { it.url == url }

    fun toggleBookmark(item: SearchResponse, source: DesktopSource) {
        val current = _state.value
        val exists = current.bookmarks.any { it.url == item.url }
        val updated = if (exists) {
            current.bookmarks.filterNot { it.url == item.url }
        } else {
            listOf(
                SavedBookmark(
                    url = item.url,
                    name = item.name,
                    posterUrl = item.posterUrl,
                    apiName = item.apiName,
                    typeName = item.type?.name,
                    sourceId = source.id,
                    sourceName = source.displayName,
                )
            ) + current.bookmarks
        }
        saveToDisk(current.copy(bookmarks = updated))
    }

    fun removeBookmark(url: String) {
        val current = _state.value
        saveToDisk(current.copy(bookmarks = current.bookmarks.filterNot { it.url == url }))
    }

    fun recordHistory(
        item: SearchResponse,
        source: DesktopSource,
        episodeTitle: String?,
        episodeIndex: Int,
        positionMs: Long,
        durationMs: Long,
        episodeCount: Int = 0,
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
            episodeCount = episodeCount,
        )
        val updated = (listOf(entry) + current.history.filterNot { it.url == item.url }).take(500)
        val updatedWatched = if (episodeIndex >= 0 && durationMs > 0L && positionMs >= (durationMs * 0.85f).toLong()) {
            current.watchedEpisodes + episodeKey(item.url, episodeIndex)
        } else {
            current.watchedEpisodes
        }
        saveToDisk(current.copy(history = updated, watchedEpisodes = updatedWatched))
    }

    private fun episodeKey(seriesUrl: String, episodeIndex: Int): String = "$seriesUrl#ep$episodeIndex"

    fun isEpisodeWatched(seriesUrl: String, episodeIndex: Int): Boolean =
        episodeKey(seriesUrl, episodeIndex) in _state.value.watchedEpisodes

    fun toggleEpisodeWatched(seriesUrl: String, episodeIndex: Int) {
        if (episodeIndex < 0) return
        val current = _state.value
        val key = episodeKey(seriesUrl, episodeIndex)
        val updated = if (key in current.watchedEpisodes) {
            current.watchedEpisodes - key
        } else {
            current.watchedEpisodes + key
        }
        saveToDisk(current.copy(watchedEpisodes = updated))
    }

    fun createCollection(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val current = _state.value
        if (current.collections.containsKey(trimmed)) return
        saveToDisk(current.copy(collections = current.collections + (trimmed to emptyList())))
    }

    fun deleteCollection(name: String) {
        val current = _state.value
        if (!current.collections.containsKey(name)) return
        saveToDisk(current.copy(collections = current.collections - name))
    }

    fun isInCollection(collectionName: String, url: String): Boolean =
        _state.value.collections[collectionName]?.any { it.url == url } == true

    fun toggleInCollection(collectionName: String, item: SearchResponse, source: DesktopSource) {
        val current = _state.value
        val existing = current.collections[collectionName].orEmpty()
        val updatedList = if (existing.any { it.url == item.url }) {
            existing.filterNot { it.url == item.url }
        } else {
            listOf(
                SavedBookmark(
                    url = item.url,
                    name = item.name,
                    posterUrl = item.posterUrl,
                    apiName = item.apiName,
                    typeName = item.type?.name,
                    sourceId = source.id,
                    sourceName = source.displayName,
                ),
            ) + existing
        }
        saveToDisk(current.copy(collections = current.collections + (collectionName to updatedList)))
    }

    fun removeFromCollection(collectionName: String, url: String) {
        val current = _state.value
        val existing = current.collections[collectionName] ?: return
        saveToDisk(
            current.copy(
                collections = current.collections + (collectionName to existing.filterNot { it.url == url }),
            ),
        )
    }

    fun getSavedPositionMs(url: String, episodeIndex: Int): Long {
        val entry = _state.value.history.firstOrNull { it.url == url } ?: return 0L
        // Something watched to the end starts again from the beginning
        if (entry.episodeIndex != episodeIndex || PlayerPrompts.isRealEnd(entry.positionMs, entry.durationMs)) return 0L
        return entry.positionMs
    }

    fun getTrackChoice(url: String): TrackChoice? = _state.value.trackChoices[url]

    fun updateTrackChoice(url: String, change: (TrackChoice) -> TrackChoice) {
        val current = _state.value
        val updated = change(current.trackChoices[url] ?: TrackChoice()).copy(updatedAt = System.currentTimeMillis())
        val kept = (current.trackChoices + (url to updated)).entries.sortedByDescending { it.value.updatedAt }.take(300)
        saveToDisk(current.copy(trackChoices = kept.associate { it.key to it.value }))
    }

    fun setHiddenFromHome(url: String, hidden: Boolean) {
        val current = _state.value
        saveToDisk(current.copy(history = current.history.map { if (it.url == url) it.copy(hiddenFromHome = hidden) else it }))
    }

    fun removeHistory(url: String) {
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
            val imported = json.decodeFromString<DesktopLibraryState>(raw)
            saveToDisk(imported)
            true
        }.getOrDefault(false)
    }
}
