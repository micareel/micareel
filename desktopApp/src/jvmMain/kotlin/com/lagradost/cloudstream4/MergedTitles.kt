package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer

/** What a title is, as far as merging is concerned. A movie is never merged with a series. */
enum class MergedKind { Movie, Series, Other }

/**
 * A title split into the parts that matter when comparing extensions.
 *
 * @property key lowercase title without punctuation, year, season or quality tags
 * @property season set when an extension lists every season as its own show ("Name Season 2")
 */
data class ParsedTitle(
    val key: String,
    val year: Int?,
    val season: Int?,
)

/** The identity of a merged show. Stable between sessions, so history and bookmarks keep working. */
data class MergedShowId(
    val key: String,
    val kind: MergedKind,
    val year: Int?,
) {
    val url: String = buildString {
        append(URL_PREFIX).append(kind.name.lowercase())
        append("?t=").append(URLEncoder.encode(key, Charsets.UTF_8))
        year?.let { append("&y=").append(it) }
    }

    companion object {
        const val URL_PREFIX = "micareel-merged:"

        fun isMergedUrl(url: String): Boolean = url.startsWith(URL_PREFIX)

        fun parse(url: String): MergedShowId? {
            if (!isMergedUrl(url)) return null
            val body = url.removePrefix(URL_PREFIX).substringBefore('#')
            val kind = MergedKind.entries.firstOrNull { it.name.equals(body.substringBefore('?'), ignoreCase = true) }
                ?: return null
            val params = body.substringAfter('?', "").split('&').associate {
                it.substringBefore('=') to it.substringAfter('=', "")
            }
            val key = params["t"]?.let { URLDecoder.decode(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() } ?: return null
            return MergedShowId(key, kind, params["y"]?.toIntOrNull())
        }
    }
}

/** One extension's entry for a merged show. */
data class MergedCandidate(
    val source: DesktopSource,
    val item: SearchResponse,
    val title: ParsedTitle,
)

/** One card in the merged search results. */
data class MergedShow(
    val id: MergedShowId,
    val name: String,
    val posterItem: SearchResponse,
    val type: TvType?,
    val candidates: List<MergedCandidate>,
) {
    /** Extensions that can play it. TMDB only provides information. */
    val sourceCount: Int = candidates.filter { it.source !is DesktopSource.Tmdb }.distinctBy { it.source.id }.size

    fun toSearchResponse(): SearchResponse = DesktopSearchResult(
        name = name,
        url = id.url,
        apiName = DesktopSource.AllSources.displayName,
        type = type,
        posterUrl = posterItem.posterUrl,
        posterHeaders = posterItem.posterHeaders,
        quality = null,
        score = posterItem.score,
    )
}

object MergedTitles {
    private val yearInBrackets = Regex("""[(\[]\s*((?:19|20)\d{2})(?:\s*[-–]\s*(?:(?:19|20)\d{2})?)?\s*[)\]]""")
    private val seasonRange = Regex("""\b(?:seasons?|s)\s*\d{1,2}\s*(?:-|–|to|&)\s*(?:s(?:eason)?\s*)?\d{1,2}\b""", RegexOption.IGNORE_CASE)
    private val seasonPatterns = listOf(
        Regex("""\bseason\s*0*(\d{1,2})\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(\d{1,2})(?:st|nd|rd|th)\s+season\b""", RegexOption.IGNORE_CASE),
        Regex("""(?<=\s|\(|\[)S0*(\d{1,2})(?=\s*[)\]]|\s*$)"""),
    )

    // Only tags that say nothing about the content. "Dub" is kept on purpose:
    // a dubbed version must not silently replace the original one.
    private const val NOISE =
        """(?:4k|2160p|1080p|720p|480p|360p|uhd|fhd|hd|hdrip|web-?dl|web-?rip|blu-?ray|bdrip|hevc|x26[45]|10bit|complete|full series|""" +
            """(?:eng(?:lish)?\s+)?(?:sub|subs|subbed|subtitles?)|e-?sub)"""
    private val noiseInBrackets = Regex("""[(\[]\s*$NOISE(?:[\s,|/&+-]+$NOISE)*\s*[)\]]""", RegexOption.IGNORE_CASE)
    private val noiseAtEnd = Regex("""(?:[\s|,–-]+$NOISE)+\s*$""", RegexOption.IGNORE_CASE)

    private val spaces = Regex("""\s+""")
    private val emptyBrackets = Regex("""[(\[]\s*[)\]]""")
    private val diacritics = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val apostrophes = Regex("""['’‘`´]""")
    private val notWord = Regex("""[^\p{L}\p{M}\p{N}]+""")

    fun normalize(text: String): String {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(diacritics, "")
        return Normalizer.normalize(plain, Normalizer.Form.NFC)
            .replace("&", " and ")
            .replace(apostrophes, "")
            .replace(notWord, " ")
            .trim()
            .lowercase()
    }

    fun parse(name: String): ParsedTitle {
        var rest = name
        val year = yearInBrackets.find(rest)?.groupValues?.get(1)?.toIntOrNull()
        rest = rest.replace(yearInBrackets, " ").replace(noiseInBrackets, " ")
        val withoutRange = rest.replace(seasonRange, " ")
        var season: Int? = null
        if (withoutRange != rest) {
            rest = withoutRange
        } else {
            for (pattern in seasonPatterns) {
                val match = pattern.find(rest) ?: continue
                season = match.groupValues[1].toIntOrNull()
                rest = rest.removeRange(match.range)
                break
            }
        }
        rest = rest.replace(noiseAtEnd, "")
        val key = normalize(rest)
        // "Season 2" or "HD" alone is the title itself, not a tag
        return if (key.isBlank()) ParsedTitle(normalize(name), null, null) else ParsedTitle(key, year, season)
    }

    /** The title without year, season and quality tags, but with its normal spelling. */
    fun displayName(name: String): String {
        var rest = name.replace(yearInBrackets, " ").replace(noiseInBrackets, " ")
        if (parse(name).season != null) {
            seasonPatterns.firstOrNull { it.containsMatchIn(rest) }?.let { rest = rest.replaceFirst(it, " ") }
        }
        return rest.replace(noiseAtEnd, "")
            .replace(spaces, " ")
            .replace(emptyBrackets, "")
            .trim(' ', '-', '–', ':', '|', ',')
            .ifBlank { name.trim() }
    }

    fun kindOf(type: TvType?): MergedKind? = when (type) {
        TvType.Movie, TvType.AnimeMovie, TvType.Documentary, TvType.Video -> MergedKind.Movie
        TvType.TvSeries, TvType.Anime, TvType.AsianDrama, TvType.Cartoon, TvType.OVA -> MergedKind.Series
        null, TvType.Others, TvType.CustomMedia -> null
        else -> MergedKind.Other
    }

    private fun yearOf(item: SearchResponse): Int? = when (item) {
        is MovieSearchResponse -> item.year
        is TvSeriesSearchResponse -> item.year
        is AnimeSearchResponse -> item.year
        else -> null
    }?.takeIf { it in 1900..2100 }

    fun candidate(source: DesktopSource, item: SearchResponse): MergedCandidate {
        val parsed = parse(item.name)
        // The year of a "Season 3" entry is the year of that season, not of the show
        val year = if (parsed.season != null) null else parsed.year ?: yearOf(item)
        return MergedCandidate(source, item, parsed.copy(year = year))
    }

    /** Groups search results of many extensions into one entry per show, keeping the order of first appearance. */
    fun merge(results: List<TaggedSearchResult>): List<MergedShow> = results
        .asSequence()
        .filter { it.item.type != TvType.Torrent }
        .distinctBy { "${it.source.id}|${it.item.apiName}|${it.item.url}" }
        .map { candidate(it.source, it.item) }
        .filter { it.title.key.isNotBlank() }
        .groupBy { it.title.key }
        .flatMap { (key, sameTitle) -> splitByKind(key, sameTitle) }

    private fun splitByKind(key: String, candidates: List<MergedCandidate>): List<MergedShow> {
        val byKind = candidates.groupBy { kindOf(it.item.type) }
        val known = byKind.filterKeys { it != null }.mapKeys { it.key!! }
        val unknown = byKind[null].orEmpty()
        val groups = when {
            unknown.isEmpty() -> known
            // Safe to join only when there is a single possibility
            known.size == 1 -> mapOf(known.keys.first() to candidates)
            known.isEmpty() -> mapOf(MergedKind.Other to unknown)
            else -> known + (MergedKind.Other to known[MergedKind.Other].orEmpty() + unknown)
        }
        return groups.flatMap { (kind, group) -> splitByYear(key, kind, group) }
    }

    /** Remakes share a title but not a year. One year of difference is normal between countries. */
    private fun splitByYear(key: String, kind: MergedKind, group: List<MergedCandidate>): List<MergedShow> {
        val years = group.mapNotNull { it.title.year }.distinct().sorted()
        val clusters = mutableListOf<MutableList<Int>>()
        for (year in years) {
            val current = clusters.lastOrNull()
            if (current != null && year - current.first() <= 1) current.add(year) else clusters.add(mutableListOf(year))
        }
        if (clusters.size <= 1) return listOf(show(MergedShowId(key, kind, null), group))
        val dated = clusters.map { cluster ->
            show(MergedShowId(key, kind, cluster.first()), group.filter { it.title.year in cluster })
        }
        val undated = group.filter { it.title.year == null }
        return if (undated.isEmpty()) dated else dated + show(MergedShowId(key, kind, null), undated)
    }

    private fun show(id: MergedShowId, candidates: List<MergedCandidate>): MergedShow {
        val main = candidates.firstOrNull { it.source is DesktopSource.Tmdb }
            ?: candidates.firstOrNull { it.title.season == null && !it.item.posterUrl.isNullOrBlank() }
            ?: candidates.first()
        val poster = (listOf(main) + candidates).firstOrNull { !it.item.posterUrl.isNullOrBlank() } ?: main
        return MergedShow(
            id = id,
            name = displayName(main.item.name),
            posterItem = poster.item,
            type = main.item.type ?: candidates.firstNotNullOfOrNull { it.item.type },
            candidates = candidates,
        )
    }

    /** Best match for the query first. Stable, so cards do not jump around while extensions answer. */
    fun rank(shows: List<MergedShow>, query: String): List<MergedShow> {
        val wanted = parse(query).key
        return shows.sortedBy { show ->
            val key = show.id.key
            when {
                key == wanted -> 0
                key.startsWith("$wanted ") -> 1
                " $wanted " in " $key " -> 2
                wanted.split(' ').all { it in key } -> 3
                else -> 4
            }
        }
    }
}
