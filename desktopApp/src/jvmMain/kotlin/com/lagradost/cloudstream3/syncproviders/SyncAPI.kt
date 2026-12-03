@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3.syncproviders

import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType

interface AuthAPI {
    val name: String get() = ""
    val idPrefix: String get() = ""
    val mainUrl: String get() = ""
    val requiresLogin: Boolean get() = false
}

open class AuthRepo(open val api: AuthAPI) {
    val idPrefix: String get() = api.idPrefix
    val name: String get() = api.name
    val mainUrl: String get() = api.mainUrl
    open suspend fun freshAuth(): Any? = null
}

/**
 * Minimal JVM shim for `:app`'s [SyncAPI] and nested types so `.cs3` plugins like
 * CineStream can resolve `SyncAPI`, `SyncAPI$LibraryMetadata`, and `SyncRepo` on Windows.
 */
interface SyncAPI : AuthAPI {
    val syncIdName: SyncIdName get() = SyncIdName.LocalList
    var requireLibraryRefresh: Boolean
        get() = false
        set(_) {}

    suspend fun updateStatus(auth: Any?, id: String, newStatus: AbstractSyncStatus): Boolean = false
    suspend fun status(auth: Any?, id: String): AbstractSyncStatus? = null
    suspend fun load(auth: Any?, id: String): SyncResult? = null
    suspend fun library(auth: Any?): LibraryMetadata? = null

    open class AbstractSyncStatus
    open class SyncResult

    data class LibraryMetadata(
        val allLibraryLists: List<LibraryList> = emptyList(),
        val supportedListSorting: Set<Any> = emptySet(),
    )

    data class LibraryList(
        val name: Any,
        val items: List<LibraryItem> = emptyList(),
    )

    data class LibraryItem(
        override val name: String,
        override val url: String,
        val syncId: String,
        val episodesCompleted: Int? = null,
        val episodesTotal: Int? = null,
        val personalRating: Score? = null,
        val lastUpdatedUnixTime: Long? = null,
        override val apiName: String = "",
        override var type: TvType? = null,
        override var posterUrl: String? = null,
        override var posterHeaders: Map<String, String>? = null,
        override var quality: SearchQuality? = null,
        override var id: Int? = null,
        override var score: Score? = null,
    ) : SearchResponse
}

class SyncRepo(override val api: SyncAPI) : AuthRepo(api) {
    val syncIdName: SyncIdName = api.syncIdName
    var requireLibraryRefresh: Boolean
        get() = api.requireLibraryRefresh
        set(value) {
            api.requireLibraryRefresh = value
        }

    suspend fun updateStatus(id: String, newStatus: SyncAPI.AbstractSyncStatus): Result<Boolean> =
        Result.success(false)

    suspend fun status(id: String): Result<SyncAPI.AbstractSyncStatus?> =
        Result.success(null)

    suspend fun load(id: String): Result<SyncAPI.SyncResult?> =
        Result.success(null)

    suspend fun library(): Result<SyncAPI.LibraryMetadata?> =
        Result.success(null)
}
