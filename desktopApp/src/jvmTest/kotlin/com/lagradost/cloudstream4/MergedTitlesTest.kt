package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.TvType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class MergedTitlesTest {
    private fun source(name: String) = DesktopSource.AndroidCs3Plugin(name, name, null, "$name.cs3")

    private fun result(source: String, title: String, type: TvType? = TvType.TvSeries) = TaggedSearchResult(
        DesktopSearchResult(title, "https://$source.test/${title.hashCode()}", source, type, null),
        source(source),
    )

    private fun key(title: String) = MergedTitles.parse(title).key

    @Test
    fun `same title written differently`() {
        val expected = key("100 Days of Deception")
        listOf(
            "100 Days Of Deception (2026)", "100 days of deception [1080p]", "100 Days of Deception - Eng Sub",
            "100 Days of Deception (English Subtitles)", " 100  Days of Deception! ", "100 Days of Deception | WEB-DL 720p",
        ).forEach { assertEquals(expected, key(it), it) }
        assertEquals(key("Hansel & Gretel"), key("Hansel and Gretel"))
        assertEquals(key("It's Okay to Not Be Okay"), key("It’s Okay to Not Be Okay"))
        assertEquals(key("Pokémon"), key("Pokemon"))
    }

    @Test
    fun `different things stay different`() {
        assertNotEquals(key("Iron Man"), key("Iron Man 2"))
        assertNotEquals(key("Squid Game"), key("Squid Game (Hindi Dubbed)"))
        assertNotEquals(key("Blade Runner"), key("Blade Runner 2049"))
        assertEquals("1917", key("1917"))
        assertEquals("subtitle", key("Subtitle"))
        assertEquals("season of the witch", key("Season of the Witch"))
        assertEquals(null, MergedTitles.parse("Season of the Witch").season)
        assertEquals("hd", key("HD"))
    }

    @Test
    fun `display name keeps the spelling`() {
        assertEquals("Misaeng", MergedTitles.displayName("Misaeng (2014) [1080p]"))
        assertEquals("Kingdom", MergedTitles.displayName("Kingdom - Season 2 (Eng Sub)"))
        assertEquals("Kingdom", MergedTitles.displayName("Kingdom (Season 2)"))
        assertEquals("Spider-Man: No Way Home", MergedTitles.displayName("Spider-Man: No Way Home"))
        assertEquals("Squid Game (Hindi Dubbed)", MergedTitles.displayName("Squid Game (Hindi Dubbed)"))
        assertEquals("1917", MergedTitles.displayName("1917"))
    }

    @Test
    fun `other scripts are kept`() {
        assertEquals("মিসির আলি", key("মিসির আলি"))
        assertEquals("미생", key("미생"))
        assertNotEquals(key("কলকাতা"), key("কলকত"))
    }

    @Test
    fun `season is recognised`() {
        listOf("Kingdom Season 2", "Kingdom S2", "Kingdom (Season 02)", "Kingdom 2nd Season", "Kingdom - Season 2 (2020) 1080p").forEach {
            assertEquals(ParsedTitle("kingdom", if ("2020" in it) 2020 else null, 2), MergedTitles.parse(it), it)
        }
        assertEquals(ParsedTitle("kingdom", null, null), MergedTitles.parse("Kingdom Season 1-3"))
    }

    @Test
    fun `one card for one show`() {
        val shows = MergedTitles.merge(
            listOf(
                result("a", "Kingdom"), result("b", "Kingdom (2019)", TvType.AsianDrama), result("c", "Kingdom Season 1"),
                result("c", "Kingdom Season 2"), result("d", "KINGDOM", null), result("a", "Kingdom of Heaven", TvType.Movie),
            )
        )
        assertEquals(listOf("kingdom", "kingdom of heaven"), shows.map { it.id.key })
        assertEquals(4, shows.first().sourceCount)
        assertEquals(5, shows.first().candidates.size)
        assertEquals("Kingdom", shows.first().name)
    }

    @Test
    fun `remakes and movies are not mixed`() {
        val shows = MergedTitles.merge(
            listOf(
                result("a", "Oldboy (2003)", TvType.Movie), result("b", "Oldboy (2013)", TvType.Movie),
                result("c", "Oldboy (2004)", TvType.Movie), result("d", "Oldboy", TvType.Movie), result("e", "Oldboy"),
            )
        )
        assertEquals(4, shows.size)
        assertEquals(listOf(2, 1, 1, 1), shows.map { it.candidates.size })
        assertEquals(4, shows.map { it.id.url }.toSet().size)
    }

    @Test
    fun `address survives a restart`() {
        val id = MergedShowId("tom and jerry মি 100%", MergedKind.Series, 2021)
        assertEquals(id, MergedShowId.parse(id.url))
        assertEquals(id, MergedShowId.parse("${id.url}#s1e2"))
        assertFalse(MergedShowId.isMergedUrl("https://example.com"))
        assertEquals(null, MergedShowId.parse("micareel-merged:nonsense"))
    }

    @Test
    fun `exact match first`() {
        val shows = MergedTitles.merge(
            listOf(result("a", "The Good Doctor Strange"), result("a", "Doctor Strange"), result("a", "Doctor Strange 2"), result("b", "Other"))
        )
        assertEquals(
            listOf("doctor strange", "doctor strange 2", "the good doctor strange", "other"),
            MergedTitles.rank(shows, "Doctor strange").map { it.id.key },
        )
    }
}
