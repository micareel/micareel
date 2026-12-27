package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkPlayList
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What [MergedCatalog] needs from the extensions. An interface, so it can be tested without real ones. */
interface MergedBackend {
    fun sources(): List<DesktopSource>
    suspend fun search(source: DesktopSource, query: String): List<SearchResponse>
    suspend fun load(source: DesktopSource, item: SearchResponse): LoadResponse?
    suspend fun links(source: DesktopSource, apiName: String, data: String): DesktopMediaRepository.ExtractedMediaLinks
}

/** Checks whether a link answers with something that looks like a video. */
fun interface LinkProbe {
    suspend fun isPlayable(link: ExtractorLink): Boolean
}

/** @property verified false when the link did not answer the quick check. It is only tried after all others. */
data class MergedLink(
    val link: ExtractorLink,
    val source: DesktopSource,
    val verified: Boolean,
)

/** The links for one episode. Keeps growing while the remaining extensions answer. */
class MergedLinkSession internal constructor(
    val total: Int,
    private val job: Job,
    private val onResult: (source: DesktopSource, worked: Boolean) -> Unit,
) {
    internal val mutableLinks = MutableStateFlow<List<MergedLink>>(emptyList())
    internal val mutableChecked = MutableStateFlow(0)
    internal val mutableFinished = MutableStateFlow(false)
    internal val subtitlesBySource = ConcurrentHashMap<String, List<SubtitleFile>>()

    /** Checked links first, in the order they became available. */
    val links: StateFlow<List<MergedLink>> = mutableLinks.asStateFlow()
    val checked: StateFlow<Int> = mutableChecked.asStateFlow()
    val finished: StateFlow<Boolean> = mutableFinished.asStateFlow()

    fun sourceOf(url: String): DesktopSource? = links.value.firstOrNull { it.link.url == url }?.source

    /** Subtitles from the same extension come first, because their timing matches its video. */
    fun subtitlesFor(url: String): List<SubtitleFile> {
        val own = sourceOf(url)?.id
        return (subtitlesBySource[own].orEmpty() + subtitlesBySource.filterKeys { it != own }.values.flatten())
            .distinctBy { it.url }
    }

    fun hasOwnSubtitles(url: String): Boolean = !subtitlesBySource[sourceOf(url)?.id].isNullOrEmpty()

    fun reportResult(url: String, worked: Boolean) {
        sourceOf(url)?.let { onResult(it, worked) }
    }

    fun close() {
        job.cancel()
        mutableFinished.value = true
    }
}

/** Shows several extensions as if they were one: one card, one episode list and one pool of links. */
class MergedCatalog(
    private val backend: MergedBackend,
    private val probe: LinkProbe,
    private val scoreFile: File? = null,
    private val timing: Timing = Timing(),
) {
    /** @property detailsGraceMs how long to wait for more extensions once the first one has answered */
    data class Timing(
        val searchMs: Long = 8_000,
        val detailsMs: Long = 25_000,
        val detailsGraceMs: Long = 5_000,
        val linksMs: Long = 20_000,
        val probeMs: Long = 8_000,
        val unverifiedAfterMs: Long = 12_000,
        val firstLinkMs: Long = 60_000,
    )

    private data class EpisodeKey(val season: Int, val episode: Int)

    private sealed interface Target {
        data object Movie : Target
        data class Single(val key: EpisodeKey) : Target

        /** Place in the list of one extension, for episodes without a number. Only that extension is asked. */
        data class Position(val index: Int, val candidate: Int) : Target
    }

    private class Known(val candidates: List<MergedCandidate>, val complete: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val known = ConcurrentHashMap<String, Known>()
    private val details = ConcurrentHashMap<String, Deferred<LoadResponse?>>()
    private val loadLimit = Semaphore(12)
    private val linkLimit = Semaphore(8)
    private val probeLimit = Semaphore(8)

    // Search ---------------------------------------------------------------

    /** Remembers which extensions offer a show. [complete] is false while extensions are still searching. */
    fun remember(shows: List<MergedShow>, complete: Boolean) {
        if (known.size > 2_000) known.clear()
        shows.forEach { show ->
            // Do not replace a complete answer with a partial one
            if (complete || known[show.id.url]?.complete != true) {
                known[show.id.url] = Known(show.candidates, complete)
            }
        }
    }

    /** Forgets which extensions offer what. Needed after extensions were added or removed. */
    fun reset() {
        known.clear()
        details.clear()
    }

    /** A card for a title that did not come from a merged search, such as a TMDB item. */
    fun showFor(source: DesktopSource, item: SearchResponse): SearchResponse {
        val show = MergedTitles.merge(listOf(TaggedSearchResult(item, source))).firstOrNull() ?: return item
        val year = show.candidates.first().title.year
        val id = show.id.copy(year = year)
        known.putIfAbsent(id.url, Known(show.candidates, complete = false))
        return show.copy(id = id).toSearchResponse()
    }

    private suspend fun candidates(id: MergedShowId): List<MergedCandidate> {
        val current = known[id.url]
        if (current != null && current.complete) return current.candidates
        // The card was opened while some extensions were still searching. Give those only a short moment.
        val hasSource = current?.candidates.orEmpty().any { it.source !is DesktopSource.Tmdb }
        val patience = if (hasSource) timing.searchMs / 2 else timing.searchMs
        val found = coroutineScope {
            backend.sources().map { source ->
                async {
                    val answer = scope.async { runCatching { backend.search(source, id.key) }.getOrDefault(emptyList()) }
                    withTimeoutOrNull(patience) { answer.await() }.orEmpty()
                        .map { TaggedSearchResult(it, source) }
                }
            }.awaitAll().flatten()
        }
        val sameTitle = MergedTitles.merge(found).filter { it.id.key == id.key }
        val matching = sameTitle.filter { show ->
            // The kind is only unknown when no extension named it
            (show.id.kind == id.kind || (show.id.kind == MergedKind.Other) != (id.kind == MergedKind.Other)) &&
                fitsYear(show, id.year)
        }
        val best = matching.filter { it.id.kind == id.kind }.ifEmpty { matching }
        val picked = if (id.year == null) listOfNotNull(best.maxByOrNull { it.sourceCount }) else best
        val merged = (current?.candidates.orEmpty() + picked.flatMap { it.candidates })
            .distinctBy { it.cacheKey }
        if (merged.isNotEmpty()) known[id.url] = Known(merged, complete = found.isNotEmpty())
        return merged
    }

    private fun fitsYear(show: MergedShow, year: Int?): Boolean {
        if (year == null) return true
        val years = show.candidates.mapNotNull { it.title.year }
        return years.isEmpty() || years.any { kotlin.math.abs(it - year) <= 1 }
    }

    // Details --------------------------------------------------------------

    private val MergedCandidate.cacheKey: String get() = "${source.id}|${item.apiName}|${item.url}"

    private fun loadAsync(candidate: MergedCandidate): Deferred<LoadResponse?> {
        if (details.size > 400) details.entries.removeIf { it.value.isCompleted }
        return details.computeIfAbsent(candidate.cacheKey) { key ->
            scope.async {
                val result = loadLimit.withPermit {
                    withTimeoutOrNull(timing.detailsMs) {
                        runCatching { backend.load(candidate.source, candidate.item) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrNull()
                    }
                }
                if (result == null) details.remove(key)
                result
            }
        }
    }

    /** Loads the show from all its extensions and joins the answers into one page. */
    suspend fun loadDetails(url: String): LoadResponse {
        val id = MergedShowId.parse(url) ?: error("Not a merged show")
        val candidates = candidates(id)
        if (candidates.isEmpty()) error("None of your extensions has this title right now.")

        val loaded = MutableStateFlow<Map<MergedCandidate, LoadResponse?>>(emptyMap())
        val jobs = candidates.map { candidate ->
            scope.launch {
                val response = withTimeoutOrNull(timing.detailsMs) { loadAsync(candidate).await() }
                loaded.update { it + (candidate to response) }
            }
        }
        try {
            withTimeoutOrNull(timing.detailsMs) {
                loaded.first { answers ->
                    answers.size == candidates.size ||
                        answers.any { (candidate, response) -> response != null && candidate.source !is DesktopSource.Tmdb }
                }
                withTimeoutOrNull(timing.detailsGraceMs) { jobs.joinAll() }
            }
        } finally {
            jobs.forEach { it.cancel() }
        }

        // Keep the search order: the result must not depend on which extension was faster
        val answers = candidates.mapNotNull { candidate -> loaded.value[candidate]?.let { candidate to it } }
        if (answers.isEmpty()) error("None of the ${sourceNames(candidates).size} extensions could open this title.")
        return join(id, answers)
    }

    private fun sourceNames(candidates: List<MergedCandidate>): List<String> = candidates
        .filter { it.source !is DesktopSource.Tmdb }
        .map { it.source.displayName }
        .distinct()

    /** Names of the extensions that offer this show, for display. */
    fun sourceNames(url: String): List<String> = sourceNames(known[url.substringBefore('#')]?.candidates.orEmpty())

    private fun join(id: MergedShowId, answers: List<Pair<MergedCandidate, LoadResponse>>): LoadResponse {
        val playable = answers.filter { it.first.source !is DesktopSource.Tmdb }
        // TMDB has the best descriptions, otherwise use the most complete one
        val main = answers.firstOrNull { it.first.source is DesktopSource.Tmdb }?.second
            // Not the page of a later season, it describes only that season
            ?: answers.filter { it.first.title.season == null }.ifEmpty { answers }.map { it.second }.maxBy { (it.plot?.length ?: 0) + if (it.posterUrl.isNullOrBlank()) 0 else 1_000 }
        val all = listOf(main) + answers.map { it.second }

        val episodes = LinkedHashMap<EpisodeKey, Episode>()
        // TMDB first, only for names and pictures of episodes that an extension really has
        val information = answers.filter { it.first.source is DesktopSource.Tmdb }
            .map { (candidate, response) -> episodesOf(candidate, response) }
        playable.forEach { (candidate, response) ->
            episodesOf(candidate, response).forEach { (key, episode) ->
                val best = information.firstNotNullOfOrNull { it[key] } ?: episode
                val current = episodes[key]
                episodes[key] = current?.fillFrom(best)?.fillFrom(episode)
                    ?: best.copy(
                        data = "${id.url}#s${key.season}e${key.episode}",
                        season = key.season,
                        episode = key.episode,
                    ).fillFrom(episode)
            }
        }

        // Numbers are needed to find the same episode elsewhere. With a single list nothing has to be compared.
        val onlyList = playable.map { (candidate, response) -> candidate to listedEpisodes(response) }
            .filter { it.second.isNotEmpty() }.singleOrNull()
        val finalEpisodes = if (onlyList != null && onlyList.second.size > maxOf(1, episodes.size)) {
            val (candidate, list) = onlyList
            list.mapIndexed { index, episode ->
                episode.copy(data = "${id.url}#i${index}c${candidate.cacheKey.hashCode().toUInt()}")
            }
        } else {
            // Specials (season 0) last
            episodes.entries
                .sortedWith(compareBy({ it.key.season == 0 }, { it.key.season }, { it.key.episode }))
                .map { it.value }
        }

        val isSeries = when (id.kind) {
            MergedKind.Series -> true
            // Some extensions call everything a movie
            MergedKind.Movie -> finalEpisodes.size > 1 && playable.none { movieData(it.first, it.second) != null }
            MergedKind.Other -> finalEpisodes.size > 1 || playable.none { directData(it.second) != null }
        }
        val name = MergedTitles.displayName(main.name)
        val poster = all.firstOrNull { !it.posterUrl.isNullOrBlank() }
        @Suppress("DEPRECATION_ERROR")
        return if (isSeries) {
            TvSeriesLoadResponse(
                name = name,
                url = id.url,
                apiName = DesktopSource.AllSources.displayName,
                type = main.type.takeIf { MergedTitles.kindOf(it) == MergedKind.Series } ?: TvType.TvSeries,
                episodes = finalEpisodes,
            )
        } else {
            val canPlay = playable.any { (candidate, response) -> movieData(candidate, response) != null }
            MovieLoadResponse(
                name = name,
                url = id.url,
                apiName = DesktopSource.AllSources.displayName,
                type = main.type.takeIf { MergedTitles.kindOf(it) == id.kind } ?: TvType.Movie,
                dataUrl = if (canPlay) "${id.url}#movie" else "",
            )
        }.apply {
            posterUrl = poster?.posterUrl
            posterHeaders = poster?.posterHeaders
            backgroundPosterUrl = all.firstNotNullOfOrNull { it.backgroundPosterUrl }
            year = all.firstNotNullOfOrNull { it.year }
            plot = all.firstOrNull { !it.plot.isNullOrBlank() }?.plot
            tags = all.firstOrNull { !it.tags.isNullOrEmpty() }?.tags
            score = all.firstNotNullOfOrNull { it.score }
            duration = all.firstNotNullOfOrNull { it.duration }
            actors = all.firstOrNull { !it.actors.isNullOrEmpty() }?.actors
            trailers = all.firstOrNull { it.trailers.isNotEmpty() }?.trailers ?: mutableListOf()
            // Ids of a page for one later season do not fit the whole show
            answers.filter { it.first.title.season == null }.asReversed().forEach { syncData.putAll(it.second.syncData) }
            // MyAnimeList has a separate id for every season
            if (episodes.keys.map { it.season }.distinct().size > 1) syncData.remove(LoadResponse.malIdPrefix)
        }
    }

    private fun Episode.fillFrom(other: Episode): Episode = apply {
        if (name.isGeneric() && !other.name.isGeneric()) name = other.name
        posterUrl = posterUrl ?: other.posterUrl
        description = description ?: other.description
        score = score ?: other.score
        date = date ?: other.date
        runTime = runTime ?: other.runTime
    }

    private fun String?.isGeneric(): Boolean = isNullOrBlank() || genericEpisodeName.matches(trim())

    /** The list as the extension shows it. Original audio first, dubbed only when nothing else exists. */
    private fun listedEpisodes(response: LoadResponse): List<Episode> = when (response) {
        is TvSeriesLoadResponse -> response.episodes
        is AnimeLoadResponse -> listOf(DubStatus.Subbed, DubStatus.None, DubStatus.Dubbed)
            .firstNotNullOfOrNull { status -> response.episodes[status]?.takeIf { it.isNotEmpty() } }.orEmpty()
        else -> emptyList()
    }

    /** Every episode an extension offers, by season and number. Episodes without a clear number are left out. */
    private fun episodesOf(candidate: MergedCandidate, response: LoadResponse): Map<EpisodeKey, Episode> {
        val lists = when (response) {
            is TvSeriesLoadResponse -> listOf(response.episodes)
            // Original audio first, dubbed only when nothing else exists
            is AnimeLoadResponse -> listOf(DubStatus.Subbed, DubStatus.None, DubStatus.Dubbed)
                .mapNotNull { response.episodes[it] }
            else -> emptyList()
        }
        val hint = candidate.title.season
        val result = LinkedHashMap<EpisodeKey, Episode>()
        for (list in lists) {
            val seasons = list.mapNotNull { it.season }.distinct()
            // "Name Season 2" usually numbers its own episodes as season 1 or not at all
            val useHint = hint != null && seasons.all { it == 1 }
            list.forEach { episode ->
                val number = episode.episode ?: episode.name?.let { name ->
                    episodeInName.find(name)?.groupValues?.get(1)?.toIntOrNull()
                }
                if (number != null) {
                    val season = if (useHint) hint!! else episode.season ?: 1
                    result.putIfAbsent(EpisodeKey(season, number), episode)
                }
            }
        }
        return result
    }

    private fun directData(response: LoadResponse): String? = when (response) {
        is MovieLoadResponse -> response.dataUrl
        is LiveStreamLoadResponse -> response.dataUrl
        else -> null
    }?.takeIf { it.isNotBlank() }

    /** Some extensions wrap a movie in a series with a single episode. */
    private fun movieData(candidate: MergedCandidate, response: LoadResponse): String? =
        directData(response) ?: when (response) {
            is TvSeriesLoadResponse -> response.episodes.singleOrNull()?.data
            is AnimeLoadResponse -> episodesOf(candidate, response).values.singleOrNull()?.data
                ?: response.episodes.values.flatten().singleOrNull()?.data
            else -> null
        }

    // Links ----------------------------------------------------------------

    private fun parseTarget(data: String): Target {
        val part = data.substringAfter('#', "")
        positionPattern.matchEntire(part)?.let { match ->
            return Target.Position(match.groupValues[1].toInt(), match.groupValues[2].toUInt().toInt())
        }
        val match = targetPattern.matchEntire(part) ?: return Target.Movie
        return Target.Single(EpisodeKey(match.groupValues[1].toInt(), match.groupValues[2].toInt()))
    }

    /**
     * Asks every extension for this episode at the same time.
     *
     * Returns as soon as one link passed the check, or when all extensions are done if [waitForAll].
     * The returned session keeps collecting links until it is closed.
     */
    suspend fun openLinks(data: String, waitForAll: Boolean = false): MergedLinkSession {
        val id = MergedShowId.parse(data) ?: error("Not a merged show")
        val target = parseTarget(data)
        val candidates = candidates(id)
            .filter { it.source !is DesktopSource.Tmdb }
            .filter { target !is Target.Position || it.cacheKey.hashCode() == target.candidate }
            .sortedByDescending { scores[it.source.id] ?: 0 }
        if (candidates.isEmpty()) error("None of your extensions has this title right now.")

        val job = SupervisorJob(scope.coroutineContext[Job])
        val session = MergedLinkSession(candidates.size, job, ::reportSource)
        val workScope = CoroutineScope(scope.coroutineContext + job)
        val workers = candidates.map { candidate ->
            workScope.launch {
                try {
                    collectLinks(candidate, target, session)
                } finally {
                    session.mutableChecked.update { it + 1 }
                }
            }
        }
        workScope.launch {
            workers.joinAll()
            session.mutableFinished.value = true
        }

        try {
            if (waitForAll) {
                withTimeoutOrNull(timing.firstLinkMs) { session.finished.first { it } }
            } else {
                val checkedLink = withTimeoutOrNull(timing.unverifiedAfterMs) { session.awaitLink(verifiedOnly = true) }
                if (checkedLink == null) {
                    withTimeoutOrNull(timing.firstLinkMs - timing.unverifiedAfterMs) {
                        session.awaitLink(verifiedOnly = false)
                    }
                }
            }
        } catch (e: CancellationException) {
            session.close()
            throw e
        }
        if (session.links.value.isEmpty()) {
            session.close()
            val what = (target as? Target.Single)?.let { "S${it.key.season}E${it.key.episode}" } ?: "this title"
            error("No working link for $what in any of the ${sourceNames(candidates).size} extensions that have the show.")
        }
        return session
    }

    /** Suspends until there is a link to play or nothing more will come. */
    private suspend fun MergedLinkSession.awaitLink(verifiedOnly: Boolean): Boolean {
        kotlinx.coroutines.flow.combine(links, finished) { list, done ->
            done || list.any { it.verified || !verifiedOnly }
        }.first { it }
        return true
    }

    private suspend fun collectLinks(candidate: MergedCandidate, target: Target, session: MergedLinkSession) {
        val response = withTimeoutOrNull(timing.detailsMs) { loadAsync(candidate).await() } ?: return
        val data = when (target) {
            Target.Movie -> movieData(candidate, response)
            is Target.Single -> episodesOf(candidate, response)[target.key]?.data
            is Target.Position -> listedEpisodes(response).getOrNull(target.index)?.data
        } ?: return

        val extracted = linkLimit.withPermit {
            withTimeoutOrNull(timing.linksMs) {
                runCatching { backend.links(candidate.source, candidate.item.apiName, data) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            }
        } ?: return
        if (extracted.subtitles.isNotEmpty()) {
            session.subtitlesBySource.merge(candidate.source.id, extracted.subtitles) { a, b -> a + b }
        }
        val playable = extracted.links.filter(::isSupported)
        val checked = coroutineScope {
            playable.map { link ->
                async {
                    val ok = probeLimit.withPermit {
                        withTimeoutOrNull(timing.probeMs) {
                            runCatching { probe.isPlayable(link) }
                                .onFailure { if (it is CancellationException) throw it }
                                .getOrDefault(false)
                        } ?: false
                    }
                    MergedLink(link, candidate.source, ok)
                }
            }.awaitAll()
        }
        if (checked.isEmpty()) return
        session.mutableLinks.update { current ->
            (current + checked).distinctBy { it.link.url }.sortedByDescending { it.verified }
        }
    }

    private fun isSupported(link: ExtractorLink): Boolean =
        link !is DrmExtractorLink && link !is ExtractorLinkPlayList && link.url.startsWith("http", ignoreCase = true) &&
            link.type != ExtractorLinkType.TORRENT && link.type != ExtractorLinkType.MAGNET

    // Which extensions usually work ------------------------------------------

    private val scores: ConcurrentHashMap<String, Int> = ConcurrentHashMap(
        scoreFile?.takeIf { it.isFile }
            ?.let { file -> runCatching { Json.decodeFromString<Map<String, Int>>(file.readText()) }.getOrNull() }
            .orEmpty()
    )

    private fun reportSource(source: DesktopSource, worked: Boolean) {
        scores.compute(source.id) { _, old -> ((old ?: 0) + if (worked) 1 else -1).coerceIn(-5, 10) }
        val file = scoreFile ?: return
        scope.launch {
            synchronized(scores) {
                runCatching {
                    file.parentFile?.mkdirs()
                    file.writeText(Json.encodeToString<Map<String, Int>>(scores.toMap()))
                }
            }
        }
    }

    private companion object {
        val targetPattern = Regex("""s(\d+)e(\d+)""")
        val positionPattern = Regex("""i(\d{1,5})c(\d{1,10})""")
        val episodeInName = Regex("""\b(?:episode|ep|e)\.?\s*0*(\d{1,4})\b""", RegexOption.IGNORE_CASE)
        val genericEpisodeName = Regex("""(?:episode|ep|e)?\.?\s*\d*""", RegexOption.IGNORE_CASE)
    }
}
