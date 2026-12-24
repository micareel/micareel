package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class DownloadState { Queued, Running, Paused, Failed, Done }

/** Kept so that a download can be played with its history, its next episode and its picture. */
@Serializable
data class DownloadShow(
    val url: String,
    val name: String,
    val posterUrl: String? = null,
    val apiName: String = "",
    val typeName: String? = null,
    val sourceId: String,
    val episodes: List<DownloadEpisode> = emptyList(),
) {
    fun toSearchResponse(): SearchResponse =
        DesktopSearchResult(name, url, apiName, TvType.entries.firstOrNull { it.name == typeName }, posterUrl)

    fun toEpisodes(): List<Episode> = episodes.map {
        @Suppress("DEPRECATION_ERROR", "DEPRECATION")
        Episode(data = it.data, name = it.name, season = it.season, episode = it.episode)
    }
}

@Serializable
data class DownloadEpisode(val data: String, val name: String? = null, val season: Int? = null, val episode: Int? = null)

@Serializable
data class DownloadedSubtitle(val lang: String, val path: String)

@Serializable
data class DownloadItem(
    val id: String,
    val showUrl: String,
    val sourceId: String,
    val data: String,
    val title: String,
    val episodeIndex: Int = -1,
    val state: DownloadState = DownloadState.Queued,
    val bytes: Long = 0L,
    val fraction: Float? = null,
    /** Path without extension, everything of this download starts with it */
    val target: String,
    val file: String? = null,
    val audioFiles: List<String> = emptyList(),
    val subtitles: List<DownloadedSubtitle> = emptyList(),
    val error: String? = null,
    val addedAt: Long = 0L,
)

@Serializable
data class DownloadsState(
    val shows: Map<String, DownloadShow> = emptyMap(),
    val items: List<DownloadItem> = emptyList(),
)

/** The download list: a queue of two at a time that survives a restart. */
class DesktopDownloads(
    private val stateFile: File = File(DesktopRepositoryManager.defaultDataDir(), "downloads.json"),
    private val links: suspend (sourceId: String, data: String) -> DesktopMediaRepository.ExtractedMediaLinks,
    private val folder: () -> File = ::downloadFolder,
    private val maxHeight: () -> Int = { qualityPref.get() },
    parallel: Int = 2,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engine = DownloadEngine({ allAudioPref.get() }) { DesktopNetworkConfig.sharedOkHttpClient }
    private val slots = Semaphore(parallel)
    private val jobs = ConcurrentHashMap<String, Job>()

    /** Links the viewer picked. They expire, so they are not saved. */
    private val picked = ConcurrentHashMap<String, Pair<ExtractorLink, List<SubtitleFile>>>()
    private val lock = Any()

    private val _state = MutableStateFlow(load())
    val state: StateFlow<DownloadsState> = _state.asStateFlow()

    private val _speeds = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Bytes per second by download id */
    val speeds: StateFlow<Map<String, Long>> = _speeds.asStateFlow()

    private fun load(): DownloadsState {
        val saved = runCatching { json.decodeFromString<DownloadsState>(stateFile.readText()) }.getOrNull() ?: return DownloadsState()
        // The app was closed in the middle of these
        return saved.copy(items = saved.items.map {
            if (it.state == DownloadState.Running || it.state == DownloadState.Queued) it.copy(state = DownloadState.Paused) else it
        })
    }

    private fun change(save: Boolean = true, block: (DownloadsState) -> DownloadsState) = synchronized(lock) {
        val updated = block(_state.value)
        _state.value = updated
        if (save) runCatching {
            stateFile.parentFile?.mkdirs()
            val temp = File(stateFile.path + ".tmp")
            temp.writeText(json.encodeToString(updated))
            java.nio.file.Files.move(temp.toPath(), stateFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun update(id: String, save: Boolean = true, block: (DownloadItem) -> DownloadItem) =
        change(save) { state -> state.copy(items = state.items.map { if (it.id == id) block(it) else it }) }

    private fun item(id: String) = _state.value.items.firstOrNull { it.id == id }

    fun find(sourceId: String, data: String): DownloadItem? =
        _state.value.items.firstOrNull { it.sourceId == sourceId && it.data == data }

    /** @param indices positions in [DownloadShow.episodes], or -1 for a movie with [movieData] */
    fun add(
        show: DownloadShow,
        indices: List<Int>,
        movieData: String? = null,
        link: ExtractorLink? = null,
        subtitles: List<SubtitleFile> = emptyList(),
    ): Int {
        val known = _state.value.items.associateBy { it.sourceId to it.data }
        val added = mutableListOf<DownloadItem>()
        val again = mutableListOf<String>()
        val taken = _state.value.items.map { it.target.lowercase() }.toMutableSet()
        for (index in indices) {
            val episode = show.episodes.getOrNull(index)
            val data = episode?.data ?: movieData ?: continue
            val old = known[show.sourceId to data]
            if (old != null) {
                if (old.state == DownloadState.Done && old.file?.let { File(it).isFile } == true) continue
                if (link != null) picked[old.id] = link to subtitles
                again += old.id
                continue
            }
            val base = File(folder(), relativePath(show, episode, index)).path
            var target = base
            var number = 2
            while (!taken.add(target.lowercase())) target = "$base (${number++})"
            val item = DownloadItem(
                id = UUID.randomUUID().toString(), showUrl = show.url, sourceId = show.sourceId, data = data,
                title = titleOf(show, episode, index), episodeIndex = index, target = target,
                addedAt = System.currentTimeMillis(),
            )
            if (link != null) picked[item.id] = link to subtitles
            added += item
        }
        change { it.copy(shows = it.shows + (show.url to show), items = it.items + added) }
        (again + added.map { it.id }).forEach(::resume)
        return again.size + added.size
    }

    fun resume(id: String) {
        val current = item(id) ?: return
        val previous = jobs[id]
        if (previous?.isActive == true) return
        if (current.state == DownloadState.Done && current.file?.let { File(it).isFile } == true) return
        update(id) { it.copy(state = DownloadState.Queued, error = null) }
        jobs[id] = scope.launch {
            // A paused download may still be closing its file
            previous?.join()
            slots.withPermit { run(id) }
        }
    }

    fun pause(id: String) {
        jobs[id]?.cancel()
        update(id) { if (it.state == DownloadState.Running || it.state == DownloadState.Queued) it.copy(state = DownloadState.Paused) else it }
        _speeds.value -= id
    }

    fun pauseAll() = _state.value.items.filter { it.state == DownloadState.Queued || it.state == DownloadState.Running }
        // Waiting ones first, otherwise they would start in the place of the paused ones
        .sortedBy { it.state == DownloadState.Running }.forEach { pause(it.id) }

    fun resumeAll() = _state.value.items.filter { it.state == DownloadState.Paused || it.state == DownloadState.Failed }.forEach { resume(it.id) }

    /** @param deleteFiles false keeps a finished video on the disk and only removes it from the list */
    fun remove(id: String, deleteFiles: Boolean) {
        val current = item(id) ?: return
        val job = jobs.remove(id)
        picked.remove(id)
        change { state ->
            val items = state.items.filterNot { it.id == id }
            state.copy(items = items, shows = state.shows.filterKeys { url -> items.any { it.showUrl == url } })
        }
        _speeds.value -= id
        scope.launch {
            job?.cancelAndJoin()
            if (deleteFiles || current.state != DownloadState.Done) deleteFilesOf(current)
        }
    }

    /** Only files this download has made. */
    private fun deleteFilesOf(item: DownloadItem) {
        (listOfNotNull(item.file) + item.audioFiles + item.subtitles.map { it.path }).forEach { File(it).delete() }
        val target = File(item.target)
        listOf(".part", ".size").forEach { File(item.target + it).delete() }
        target.parentFile?.listFiles { file -> file.isDirectory && file.name.startsWith(target.name) && file.name.endsWith(".parts") }
            ?.filter { File(it, "stamp").isFile }?.forEach { it.deleteRecursively() }
        // The folders of the show, when nothing is left in them
        var parent = target.parentFile
        while (parent != null && parent != folder() && parent.path.startsWith(folder().path) && parent.list()?.isEmpty() == true) {
            parent.delete()
            parent = parent.parentFile
        }
    }

    private suspend fun run(id: String) {
        val current = item(id) ?: return
        update(id) { it.copy(state = DownloadState.Running, error = null) }
        var session: MergedLinkSession? = null
        try {
            val chosen = picked[id]
            var lastError: Throwable? = null
            var saved: DownloadEngine.Saved? = null
            var subtitles: List<SubtitleFile> = emptyList()

            suspend fun attempt(link: ExtractorLink, itsSubtitles: List<SubtitleFile>): Boolean = try {
                val result = download(id, link, File(current.target))
                // Some sites answer with a short "video was removed" clip. What the viewer picked is kept.
                if (link !== chosen?.first && (result.seconds ?: 60.0) < 60.0) {
                    (result.audios + result.video).forEach { it.delete() }
                    error("The site only has a short clip.")
                }
                saved = result
                subtitles = itsSubtitles
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                false
            }

            val finished = chosen != null && attempt(chosen.first, chosen.second)
            if (!finished) {
                val found = links(current.sourceId, current.data)
                session = found.session
                val usable = found.links.filter { engine.canDownload(it) && it.url != chosen?.first?.url }
                if (usable.isEmpty() && lastError == null) error("No source has a link that can be downloaded.")
                val limit = maxHeight()
                // Good quality first, but not above the limit
                for (link in usable.sortedByDescending { if (it.quality <= limit) it.quality else -it.quality }.take(8)) {
                    if (attempt(link, session?.subtitlesFor(link.url) ?: found.subtitles)) {
                        session?.reportResult(link.url, worked = true)
                        break
                    }
                    session?.reportResult(link.url, worked = false)
                }
            }
            val result = saved ?: throw lastError ?: IllegalStateException("The download did not work.")
            val savedSubtitles = subtitles.distinctBy { it.lang }.take(12).mapNotNull { subtitle ->
                val name = DownloadEngine.safeName(subtitle.lang, 30).ifBlank { "subtitle" }
                engine.saveSubtitle(subtitle.url, subtitle.headers.orEmpty(), File("${current.target}.$name"))
                    ?.let { DownloadedSubtitle(subtitle.lang, it.path) }
            }
            picked.remove(id)
            update(id) {
                it.copy(
                    state = DownloadState.Done, file = result.video.path, audioFiles = result.audios.map { file -> file.path },
                    bytes = result.video.length() + result.audios.sumOf { file -> file.length() },
                    fraction = 1f, subtitles = savedSubtitles, error = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            update(id) { it.copy(state = DownloadState.Failed, error = e.message ?: "The download did not work.") }
        } finally {
            session?.close()
            _speeds.value -= id
        }
    }

    private suspend fun download(id: String, link: ExtractorLink, target: File): DownloadEngine.Saved {
        var shownAt = 0L
        var savedAt = System.currentTimeMillis()
        var speedFrom = -1L
        var speedAt = 0L
        val progressLock = Any()
        return engine.download(link, target, maxHeight()) { progress ->
            synchronized(progressLock) {
                val now = System.currentTimeMillis()
                if (now - shownAt >= 400L) {
                    shownAt = now
                    val save = now - savedAt > 5_000L
                    if (save) savedAt = now
                    // Not after it was paused, that would bring the old state back
                    update(id, save) {
                        if (it.state == DownloadState.Running) it.copy(bytes = progress.bytes, fraction = progress.fraction) else it
                    }
                    if (speedFrom < 0L || progress.bytes < speedFrom) {
                        speedFrom = progress.bytes
                        speedAt = now
                    } else if (now - speedAt >= 1_500L) {
                        _speeds.value += id to (progress.bytes - speedFrom) * 1000L / (now - speedAt)
                        speedFrom = progress.bytes
                        speedAt = now
                    }
                }
            }
        }
    }

    /** The language the site starts with, when the languages of a download are in separate files. */
    fun mainAudioOf(file: String): String? = _state.value.items.firstOrNull { it.file == file || it.file?.let { path -> File(path).absolutePath } == file }
        ?.audioFiles?.firstOrNull()

    /** The saved file of an episode, so that it plays without the internet. */
    fun localLinks(sourceId: String, data: String): DesktopMediaRepository.ExtractedMediaLinks? {
        val item = find(sourceId, data)?.takeIf { it.state == DownloadState.Done } ?: return null
        val file = item.file?.let(::File)?.takeIf { it.isFile } ?: return null
        @Suppress("DEPRECATION_ERROR", "DEPRECATION")
        return DesktopMediaRepository.ExtractedMediaLinks(
            links = listOf(
                ExtractorLink("Downloaded", "Downloaded", file.absolutePath, "", Qualities.Unknown.value, type = ExtractorLinkType.VIDEO)
            ),
            subtitles = item.subtitles.filter { File(it.path).isFile }.map { SubtitleFile(it.lang, it.path) },
        )
    }

    companion object {
        private val folderPref = FilePreferenceStore().getString("desktop_download_folder", "")
        val allAudioPref = FilePreferenceStore().getBoolean("desktop_download_all_audio", true)
        val qualityPref = FilePreferenceStore().getInt("desktop_download_quality", 1080)

        fun downloadFolder(): File = folderPref.get().takeIf { it.isNotBlank() }?.let(::File)
            ?: File(System.getProperty("user.home"), "Videos/MicaReel")

        fun setDownloadFolder(folder: File) = folderPref.set(folder.absolutePath)

        private fun number(value: Int) = value.toString().padStart(2, '0')

        private fun codeOf(show: DownloadShow, episode: DownloadEpisode, index: Int): String {
            val number = episode.episode ?: (index + 1)
            return (if (show.episodes.any { it.season != null }) "S${number(episode.season ?: 1)}" else "") + "E${number(number)}"
        }

        fun titleOf(show: DownloadShow, episode: DownloadEpisode?, index: Int): String {
            if (episode == null) return show.name
            val name = episode.name?.takeIf { it.isNotBlank() && !it.matches(Regex("(?i)(episode|ep)\\.?\\s*\\d+")) }
            return listOfNotNull(codeOf(show, episode, index), name).joinToString(" • ")
        }

        fun relativePath(show: DownloadShow, episode: DownloadEpisode?, index: Int): String {
            val name = DownloadEngine.safeName(show.name, 80).ifBlank { "Video" }
            if (episode == null) return "$name/$name"
            val title = DownloadEngine.safeName(titleOf(show, episode, index).replace(" • ", " - "), 80)
            val season = episode.season?.let { "Season ${number(it)}/" }.orEmpty()
            return "$name/$season$name $title"
        }
    }
}

/** A file on this computer, not something from the internet */
internal val ExtractorLink.isLocalFile: Boolean
    get() = !url.startsWith("http", ignoreCase = true) && File(url).isAbsolute

/** What an engine without support for special headers can open: the link itself, or the local proxy that adds them. */
internal fun ExtractorLink.playableUrl(): String =
    if (isLocalFile || isDash || (isM3u8 && referer.isBlank() && headers.isEmpty())) url else LocalStreamProxy.registerStream(this)
