package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.LoadResponse.Companion.getTMDbId
import com.lagradost.cloudstream3.LoadResponse.Companion.isMovie
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

enum class SkipKind(val label: String) { Intro("Skip intro"), Recap("Skip recap"), Credits("Skip credits") }

data class SkipSegment(val kind: SkipKind, val startMs: Long, val endMs: Long)

data class VideoChapter(val title: String, val startMs: Long)

/** The ids the skip services know a show by. */
data class SkipIds(val tmdb: String? = null, val imdb: String? = null, val mal: String? = null, val isMovie: Boolean = false) {
    val isEmpty: Boolean get() = tmdb == null && imdb == null && mal == null

    companion object {
        fun of(details: LoadResponse) = SkipIds(
            tmdb = details.getTMDbId()?.takeIf { it.toIntOrNull() != null }
                ?: tmdbIdIn(details.url),
            imdb = details.getImdbId()?.takeIf { it.startsWith("tt") },
            mal = details.getMalId()?.takeIf { it.toIntOrNull() != null && details.type in setOf(TvType.Anime, TvType.OVA) },
            isMovie = details.isMovie(),
        )

        fun tmdbIdIn(url: String): String? = Regex("""themoviedb\.org/(?:tv|movie)/(\d+)""").find(url)?.groupValues?.get(1)
    }
}

/** Finds intros, recaps and credits: from the chapters of the video, else from the services the mobile app uses. */
class SkipTimes(private val get: suspend (String) -> String? = { url -> app.get(url).takeIf { it.isSuccessful }?.text }) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private val cache = ConcurrentHashMap<String, List<SkipSegment>>()

    suspend fun online(ids: SkipIds, season: Int, episode: Int?, durationMs: Long): List<SkipSegment> {
        if (ids.isEmpty || (episode == null && !ids.isMovie)) return emptyList()
        val key = "$ids|$season|$episode|${durationMs / 1000}"
        cache[key]?.let { return it }
        for (service in listOf(::aniSkip, ::theIntroDb, ::introDb)) {
            val found = try {
                withTimeoutOrNull(10_000L) { service(ids, season, episode ?: 0, durationMs) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            val usable = clean(found.orEmpty(), durationMs)
            if (usable.isNotEmpty()) return usable.also { cache[key] = it }
        }
        return emptyList()
    }

    @Serializable
    private data class Span(@SerialName("start_ms") val startMs: Long? = null, @SerialName("end_ms") val endMs: Long? = null)

    @Serializable
    private data class TheIntroDbAnswer(
        val intro: List<Span> = emptyList(),
        val recap: List<Span> = emptyList(),
        val credits: List<Span> = emptyList(),
    )

    private suspend fun theIntroDb(ids: SkipIds, season: Int, episode: Int, durationMs: Long): List<SkipSegment>? {
        val id = ids.tmdb?.let { "tmdb_id=$it" } ?: ids.imdb?.let { "imdb_id=$it" } ?: return null
        val part = if (ids.isMovie) "" else "&season=$season&episode=$episode"
        val answer = json.decodeFromString<TheIntroDbAnswer>(get("https://api.theintrodb.org/v4/media?$id$part") ?: return null)
        fun List<Span>.segments(kind: SkipKind) = map { SkipSegment(kind, it.startMs ?: 0L, it.endMs ?: durationMs) }
        return answer.intro.segments(SkipKind.Intro) + answer.recap.segments(SkipKind.Recap) +
            answer.credits.segments(SkipKind.Credits)
    }

    @Serializable
    private data class IntroDbAnswer(val intro: Span? = null, val recap: Span? = null, val outro: Span? = null)

    private suspend fun introDb(ids: SkipIds, season: Int, episode: Int, durationMs: Long): List<SkipSegment>? {
        if (ids.isMovie) return null
        val imdb = ids.imdb ?: return null
        val answer = json.decodeFromString<IntroDbAnswer>(
            get("https://api.introdb.app/segments?imdb_id=$imdb&season=$season&episode=$episode") ?: return null
        )
        fun Span?.segment(kind: SkipKind): SkipSegment? {
            return SkipSegment(kind, this?.startMs ?: return null, endMs ?: return null)
        }
        return listOfNotNull(
            answer.intro.segment(SkipKind.Intro), answer.recap.segment(SkipKind.Recap), answer.outro.segment(SkipKind.Credits),
        )
    }

    @Serializable
    private data class AniSkipAnswer(val results: List<AniSkipResult> = emptyList())

    @Serializable
    private data class AniSkipResult(val interval: AniSkipInterval, val skipType: String)

    @Serializable
    private data class AniSkipInterval(val startTime: Double, val endTime: Double)

    private suspend fun aniSkip(ids: SkipIds, season: Int, episode: Int, durationMs: Long): List<SkipSegment>? {
        val mal = ids.mal ?: return null
        val types = listOf("op", "mixed-op", "ed", "mixed-ed", "recap").joinToString("&") { "types[]=$it" }
        val answer = json.decodeFromString<AniSkipAnswer>(
            get("https://api.aniskip.com/v2/skip-times/$mal/$episode?$types&episodeLength=${durationMs / 1000}") ?: return null
        )
        return answer.results.mapNotNull {
            val kind = when (it.skipType) {
                "op", "mixed-op" -> SkipKind.Intro
                "ed", "mixed-ed" -> SkipKind.Credits
                "recap" -> SkipKind.Recap
                else -> return@mapNotNull null
            }
            SkipSegment(kind, (it.interval.startTime * 1000).toLong(), (it.interval.endTime * 1000).toLong())
        }
    }

    companion object {
        private val intro = Regex("""^(intro|introduction|opening|opening credits|opening theme|op|op\s?\d|main titles?|title sequence)$""")
        private val recap = Regex("""^(recap|previously|previously on.*)$""")
        private val credits = Regex("""^(credits|end credits|closing credits|ending|ending theme|ed|ed\s?\d|outro)$""")

        fun fromChapters(chapters: List<VideoChapter>, durationMs: Long): List<SkipSegment> {
            val sorted = chapters.sortedBy { it.startMs }
            return clean(
                sorted.mapIndexedNotNull { index, chapter ->
                    val title = chapter.title.trim().lowercase()
                    val kind = when {
                        intro.matches(title) -> SkipKind.Intro
                        recap.matches(title) -> SkipKind.Recap
                        credits.matches(title) -> SkipKind.Credits
                        else -> return@mapIndexedNotNull null
                    }
                    SkipSegment(kind, chapter.startMs, sorted.getOrNull(index + 1)?.startMs ?: durationMs)
                },
                durationMs,
            )
        }

        /** Drops times that cannot belong to this video, for example when a service means another cut of it. */
        fun clean(segments: List<SkipSegment>, durationMs: Long): List<SkipSegment> {
            if (durationMs <= 0L) return emptyList()
            return segments
                .map { it.copy(startMs = it.startMs.coerceAtLeast(0L), endMs = it.endMs.coerceAtMost(durationMs)) }
                .filter { segment ->
                    val length = segment.endMs - segment.startMs
                    when (segment.kind) {
                        SkipKind.Credits -> length >= 5_000L && segment.startMs >= durationMs / 2
                        else -> length in 5_000L..300_000L && segment.startMs < durationMs / 2
                    }
                }
                .sortedBy { it.startMs }
        }
    }
}

/** Decides which button is offered at a position of the video. */
internal object PlayerPrompts {
    sealed interface Prompt
    data class Skip(val segment: SkipSegment) : Prompt
    data object NextEpisode : Prompt

    /** The video was watched to its end. A broken stream that stops in the middle does not count. */
    fun isRealEnd(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 60_000L && positionMs >= minOf(durationMs - 15_000L, durationMs / 100 * 97)

    /** Without known credits the last part is used: 3%, but at most a minute. */
    fun fallbackCreditsStart(durationMs: Long): Long = durationMs - minOf(60_000L, durationMs / 100 * 3)

    fun promptAt(positionMs: Long, durationMs: Long, segments: List<SkipSegment>, hasNext: Boolean): Prompt? {
        if (durationMs <= 60_000L || positionMs <= 0L) return null
        val current = segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 1_000L }
        // After the credits there can be another scene or a preview, then the credits are only skipped
        val creditsAreLast = current?.kind == SkipKind.Credits && durationMs - current.endMs < 20_000L
        val hasKnownCredits = segments.any { it.kind == SkipKind.Credits }
        return when {
            hasNext && creditsAreLast -> NextEpisode
            current != null && !creditsAreLast -> Skip(current)
            hasNext && positionMs >= fallbackCreditsStart(durationMs) &&
                (!hasKnownCredits || segments.none { it.kind == SkipKind.Credits && it.startMs > positionMs }) -> NextEpisode
            else -> null
        }
    }
}
