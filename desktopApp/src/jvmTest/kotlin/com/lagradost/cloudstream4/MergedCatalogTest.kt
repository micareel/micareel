@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")

package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MergedCatalogTest {
    private class Extension(
        val name: String,
        val title: String = "Misaeng",
        val type: TvType? = TvType.TvSeries,
        val response: ((SearchResponse) -> LoadResponse?)? = null,
        val loadDelay: Long = 0,
        val linkDelay: Long = 0,
        /** link name to "does it work" */
        val links: (data: String) -> List<Pair<String, Boolean>> = { listOf("$name-$it" to true) },
        val subtitles: List<SubtitleFile> = emptyList(),
    ) {
        val source = DesktopSource.AndroidCs3Plugin(name, name, null, "$name.cs3")
        val item: SearchResponse = DesktopSearchResult(title, "https://$name.test/show", name, type, null)
    }

    private class Fake(val extensions: List<Extension>) : MergedBackend, LinkProbe {
        val asked = CopyOnWriteArrayList<String>()
        val searches = CopyOnWriteArrayList<String>()
        private fun of(source: DesktopSource) = extensions.first { it.source == source }
        override fun sources(): List<DesktopSource> = extensions.map { it.source }
        override suspend fun search(source: DesktopSource, query: String): List<SearchResponse> {
            searches.add(query)
            return listOf(of(source).item).filter { MergedTitles.normalize(query) in MergedTitles.normalize(it.name) }
        }
        override suspend fun load(source: DesktopSource, item: SearchResponse): LoadResponse? {
            val extension = of(source)
            delay(extension.loadDelay)
            return extension.response?.invoke(item) ?: error("site is down")
        }
        override suspend fun links(source: DesktopSource, apiName: String, data: String): DesktopMediaRepository.ExtractedMediaLinks {
            val extension = of(source)
            asked.add("${extension.name}:$data")
            delay(extension.linkDelay)
            return DesktopMediaRepository.ExtractedMediaLinks(
                extension.links(data).map { (name, works) ->
                    ExtractorLink(extension.name, name, "https://$name/${if (works) "ok" else "dead"}", "", 720, type = ExtractorLinkType.VIDEO)
                },
                extension.subtitles,
            )
        }
        override suspend fun isPlayable(link: ExtractorLink): Boolean = link.url.endsWith("/ok")
    }

    private val timing = MergedCatalog.Timing(
        searchMs = 400, detailsMs = 1_500, detailsGraceMs = 300, linksMs = 1_500, probeMs = 300,
        unverifiedAfterMs = 700, firstLinkMs = 3_000,
    )

    private fun series(vararg episodes: Pair<Int?, Int?>, names: Boolean = false): (SearchResponse) -> LoadResponse = { item ->
        TvSeriesLoadResponse(item.name, item.url, item.apiName, TvType.TvSeries, episodes.map { (season, number) ->
            Episode("s${season}e$number", if (names) "Episode $number" else null, season, if (names) null else number)
        })
    }

    private fun movie(item: SearchResponse): LoadResponse = MovieLoadResponse(item.name, item.url, item.apiName, TvType.Movie, "film")

    private class Setup(val fake: Fake, val catalog: MergedCatalog, val url: String)

    private fun setup(vararg extensions: Extension, complete: Boolean = true, scoreFile: File? = null): Setup {
        val fake = Fake(extensions.toList())
        val catalog = MergedCatalog(fake, fake, scoreFile, timing)
        val shows = MergedTitles.merge(extensions.map { TaggedSearchResult(it.item, it.source) })
        catalog.remember(shows, complete)
        return Setup(fake, catalog, shows.first().id.url)
    }

    @Test
    fun `episode lists are joined`() = runBlocking {
        val s = setup(
            // Listed first on purpose: it must not give the show its name
            Extension("c", title = "Misaeng Season 2", response = series(1 to 1)),
            Extension("a", response = series(1 to 1, 1 to 2)),
            Extension("b", response = series(null to 2, null to 3)),
            Extension("d", response = series(0 to 1)),
            Extension("dead"),
        )
        val details = assertIs<TvSeriesLoadResponse>(s.catalog.loadDetails(s.url))
        assertEquals(listOf(1 to 1, 1 to 2, 1 to 3, 2 to 1, 0 to 1), details.episodes.map { it.season to it.episode })
        assertEquals(s.url, details.url)
        assertEquals("Misaeng", details.name)
        assertEquals("${s.url}#s1e3", details.episodes[2].data)
    }

    @Test
    fun `dead and missing sources are skipped`() = runBlocking {
        val s = setup(
            Extension("down"),
            Extension("missing", response = series(1 to 2)),
            Extension("nolinks", response = series(1 to 1), links = { emptyList() }),
            Extension("broken", response = series(1 to 1), links = { listOf("broken" to false) }),
            Extension("good", response = series(1 to 1), linkDelay = 200),
        )
        val session = s.catalog.openLinks("${s.url}#s1e1")
        assertEquals("good", session.links.value.first().source.displayName)
        assertTrue(session.links.value.first().verified)
        // The dead link is kept as a last resort, behind the good one
        session.finished.first { it }
        assertEquals(listOf(true, false), session.links.value.map { it.verified })
        assertEquals(5, session.checked.value)
        assertFalse(s.fake.asked.any { it.startsWith("missing") })
        session.close()
    }

    @Test
    fun `starts with the fastest and keeps collecting`() = runBlocking {
        val s = setup(
            Extension("slow", response = series(1 to 1), linkDelay = 600),
            Extension("fast", response = series(1 to 1)),
        )
        val start = System.currentTimeMillis()
        val session = s.catalog.openLinks("${s.url}#s1e1")
        assertTrue(System.currentTimeMillis() - start < 500)
        assertEquals(listOf("fast"), session.links.value.map { it.source.displayName })
        assertFalse(session.finished.value)
        assertEquals(2, session.links.first { it.size == 2 }.size)
        session.close()
    }

    @Test
    fun `a hanging source does not block`() = runBlocking {
        val s = setup(
            Extension("hangs", response = series(1 to 1), loadDelay = 60_000),
            Extension("good", response = series(1 to 1)),
        )
        val start = System.currentTimeMillis()
        s.catalog.loadDetails(s.url)
        val session = s.catalog.openLinks("${s.url}#s1e1")
        assertTrue(System.currentTimeMillis() - start < 1_200)
        assertEquals("good", session.links.value.single().source.displayName)
        session.close()
    }

    @Test
    fun `unchecked links are used when nothing better exists`() = runBlocking {
        val s = setup(Extension("odd", response = series(1 to 1), links = { listOf("odd" to false) }))
        val session = s.catalog.openLinks("${s.url}#s1e1")
        assertEquals(false, session.links.value.single().verified)
    }

    @Test
    fun `clear message when nothing works`() = runBlocking {
        val s = setup(Extension("a"), Extension("b", response = series(1 to 1), links = { emptyList() }))
        val error = assertFailsWith<IllegalStateException> { s.catalog.openLinks("${s.url}#s1e1") }
        assertEquals("No working link for S1E1 in any of the 2 extensions that have the show.", error.message)
    }

    @Test
    fun `never guesses an episode`() = runBlocking {
        val s = setup(
            Extension("named", response = series(1 to 5, 1 to 4, names = true)),
            Extension("unclear", response = { item ->
                TvSeriesLoadResponse(item.name, item.url, item.apiName, TvType.TvSeries, listOf(Episode("x", "Finale"), Episode("y", "Pilot")))
            }),
        )
        val session = s.catalog.openLinks("${s.url}#s1e4", waitForAll = true)
        assertEquals(listOf("named:s1e4"), s.fake.asked.toList())
        assertTrue(session.finished.value)
    }

    @Test
    fun `anime prefers original audio`() = runBlocking {
        val s = setup(Extension("anime", type = TvType.Anime, response = { item ->
            AnimeLoadResponse(name = item.name, url = item.url, apiName = item.apiName, type = TvType.Anime, episodes = mutableMapOf(
                DubStatus.Dubbed to listOf(Episode("dub1", episode = 1), Episode("dub2", episode = 2)),
                DubStatus.Subbed to listOf(Episode("sub1", episode = 1)),
            ))
        }))
        assertEquals(2, assertIs<TvSeriesLoadResponse>(s.catalog.loadDetails(s.url)).episodes.size)
        s.catalog.openLinks("${s.url}#s1e1", waitForAll = true)
        s.catalog.openLinks("${s.url}#s1e2", waitForAll = true)
        assertEquals(listOf("anime:sub1", "anime:dub2"), s.fake.asked.toList())
    }

    @Test
    fun `unnumbered episodes of a single source keep their order`() = runBlocking {
        val names = listOf("Ch01 New Worlds", "The Living Dead", "Queen of Magic")
        // Like the Internet Archive: called a movie in the search, but opens as a list without numbers
        val archive = Extension("Archive", type = TvType.Movie, response = { item ->
            TvSeriesLoadResponse(item.name, item.url, "Archive", TvType.TvSeries, names.map { Episode("data $it", it) })
        })
        val other = Extension("Other", type = TvType.Movie)
        val fake = Fake(listOf(archive, other))
        val catalog = MergedCatalog(fake, fake, timing = timing)
        val url = MergedTitles.merge(fake.extensions.map { TaggedSearchResult(it.item, it.source) }).single().id.url
        val series = assertIs<TvSeriesLoadResponse>(catalog.loadDetails(url))
        assertEquals(names, series.episodes.map { it.name })
        fake.asked.clear()
        catalog.openLinks(series.episodes[2].data).close()
        assertEquals(listOf("Archive:data Queen of Magic"), fake.asked.toList())
    }

    @Test
    fun `movies work too`() = runBlocking {
        val s = setup(
            Extension("a", type = TvType.Movie, response = ::movie),
            Extension("wrapped", type = TvType.Movie, response = series(1 to 1)),
            Extension("wrong", type = TvType.Movie, response = series(1 to 1, 1 to 2)),
        )
        val details = assertIs<MovieLoadResponse>(s.catalog.loadDetails(s.url))
        assertEquals("${s.url}#movie", details.dataUrl)
        s.catalog.openLinks(details.dataUrl, waitForAll = true)
        assertEquals(setOf("a:film", "wrapped:s1e1"), s.fake.asked.toSet())
    }

    @Test
    fun `history works after a restart`() = runBlocking {
        val first = setup(Extension("a", response = series(1 to 1)), Extension("b", response = series(1 to 1)))
        val restarted = MergedCatalog(first.fake, first.fake, null, timing)
        val session = restarted.openLinks("${first.url}#s1e1", waitForAll = true)
        assertEquals(setOf("a", "b"), session.links.value.map { it.source.displayName }.toSet())
        assertEquals(listOf("a", "b"), restarted.sourceNames(first.url).sorted())
        assertTrue(first.fake.searches.all { it == "misaeng" })
    }

    @Test
    fun `sources that worked before are asked first`() = runBlocking {
        val file = File.createTempFile("scores", ".json").apply { delete() }
        val s = setup(Extension("bad", response = series(1 to 1)), Extension("good", response = series(1 to 1)), scoreFile = file)
        val session = s.catalog.openLinks("${s.url}#s1e1", waitForAll = true)
        session.reportResult(session.links.value.first { it.source.displayName == "good" }.link.url, worked = true)
        session.reportResult(session.links.value.first { it.source.displayName == "bad" }.link.url, worked = false)
        val deadline = System.currentTimeMillis() + 2_000
        while ((!file.exists() || "-1" !in file.readText()) && System.currentTimeMillis() < deadline) delay(20)
        val text = file.readText()
        assertTrue("\"cs3:good\":1" in text && "\"cs3:bad\":-1" in text, text)
        file.delete()
        Unit
    }

    @Test
    fun `subtitles of the playing source come first`() = runBlocking {
        val s = setup(
            Extension("a", response = series(1 to 1), subtitles = listOf(SubtitleFile("English", "https://a/sub"))),
            Extension("b", response = series(1 to 1), subtitles = listOf(SubtitleFile("English", "https://b/sub"))),
        )
        val session = s.catalog.openLinks("${s.url}#s1e1", waitForAll = true)
        val link = session.links.value.first { it.source.displayName == "b" }.link
        assertEquals(listOf("https://b/sub", "https://a/sub"), session.subtitlesFor(link.url).map { it.url })
    }

    @Test
    fun `tmdb item becomes a merged card`() = runBlocking {
        val fake = Fake(listOf(Extension("a", response = series(1 to 1))))
        val catalog = MergedCatalog(fake, fake, null, timing)
        val card = catalog.showFor(DesktopSource.Tmdb, DesktopSearchResult("Misaeng", "https://tmdb/1", "TMDB", TvType.TvSeries, null))
        assertTrue(MergedShowId.isMergedUrl(card.url))
        assertEquals("a", catalog.openLinks("${card.url}#s1e1").links.value.single().source.displayName)
    }
}
