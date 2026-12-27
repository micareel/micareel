package com.lagradost.cloudstream4

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerExtrasTest {
    private fun match(saved: SavedTrack, vararg options: Pair<String, String?>) = TrackChoices.bestMatch(options.toList(), saved)

    @Test
    fun `language names and codes are the same language`() {
        listOf("en" to "", "eng" to "", "en-US" to "", null to "English", null to "English [CC]", null to "eng", "EN" to "Stereo")
            .forEach { (lang, title) -> assertEquals("en", TrackChoices.languageOf(title, lang), "$lang $title") }
        assertEquals("bn", TrackChoices.languageOf("Bangla", null))
        assertEquals("zh", TrackChoices.languageOf("", "chi"))
        assertEquals("ko", TrackChoices.languageOf("Korean 5.1", null))
        assertNull(TrackChoices.languageOf("This is it", null))
        assertNull(TrackChoices.languageOf("", "und"))
    }

    @Test
    fun `saved track is found again in another source`() {
        assertEquals(1, match(SavedTrack("", "hin"), "" to "kor", "Hindi" to null))
        assertEquals(2, match(SavedTrack("English SDH", "eng"), "" to "ara", "English" to "eng", "English SDH" to "eng"))
        assertEquals(1, match(SavedTrack("Full", "eng", 1, 3), "Signs" to "eng", "Dialogue" to "eng", "" to "ara"))
        assertEquals(-1, match(SavedTrack("", "ben"), "" to "eng", "" to "ara"))
        assertEquals(1, match(SavedTrack("", null, 1, 2), "" to null, "" to null))
        assertEquals(-1, match(SavedTrack("", null, 1, 2), "" to null, "" to null, "" to null))
        assertEquals(-1, match(SavedTrack("English")))
    }

    @Test
    fun `choices survive a restart and old library files still load`() {
        val file = kotlin.io.path.createTempFile().toFile()
        file.writeText("""{"bookmarks":[],"history":[],"watchedEpisodes":[]}""")
        DesktopLibraryStore(file).updateTrackChoice("u") { it.copy(audio = SavedTrack("", "kor")) }
        DesktopLibraryStore(file).updateTrackChoice("u") { it.copy(subtitlesOff = true) }
        val choice = DesktopLibraryStore(file).getTrackChoice("u")
        assertEquals("kor", choice?.audio?.lang)
        assertEquals(true, choice?.subtitlesOff)
        assertNull(DesktopLibraryStore(file).getTrackChoice("other"))
    }

    private val hour = 3_600_000L
    private val intro = SkipSegment(SkipKind.Intro, 60_000, 150_000)
    private val credits = SkipSegment(SkipKind.Credits, hour - 120_000, hour)

    @Test
    fun `buttons appear at the right time`() {
        fun at(ms: Long, next: Boolean = true, vararg s: SkipSegment = arrayOf(intro, credits)) = PlayerPrompts.promptAt(ms, hour, s.toList(), next)
        assertNull(at(30_000))
        assertEquals(PlayerPrompts.Skip(intro), at(60_000))
        assertNull(at(150_000))
        assertEquals(PlayerPrompts.NextEpisode, at(hour - 110_000))
        assertNull(at(hour - 110_000, next = false))
        // Unknown credits: the last minute
        assertNull(PlayerPrompts.promptAt(hour - 61_000, hour, emptyList(), true))
        assertEquals(PlayerPrompts.NextEpisode, PlayerPrompts.promptAt(hour - 59_000, hour, emptyList(), true))
        // A preview follows the credits
        val early = SkipSegment(SkipKind.Credits, hour - 200_000, hour - 100_000)
        assertEquals(PlayerPrompts.Skip(early), PlayerPrompts.promptAt(hour - 190_000, hour, listOf(early), true))
        assertEquals(PlayerPrompts.NextEpisode, PlayerPrompts.promptAt(hour - 30_000, hour, listOf(early), true))
    }

    @Test
    fun `a stream that breaks in the middle is not the end`() {
        assertTrue(!PlayerPrompts.isRealEnd(hour / 2, hour))
        assertTrue(!PlayerPrompts.isRealEnd(0, 0))
        assertTrue(PlayerPrompts.isRealEnd(hour - 5_000, hour))
    }

    @Test
    fun `chapters name the intro and the credits`() {
        val chapters = listOf("Prologue" to 0L, "Opening" to 60_000L, "Part A" to 150_000L, "Ending" to hour - 90_000L)
        assertEquals(
            listOf(intro, SkipSegment(SkipKind.Credits, hour - 90_000, hour)),
            SkipTimes.fromChapters(chapters.map { VideoChapter(it.first, it.second) }, hour),
        )
        assertEquals(emptyList(), SkipTimes.fromChapters(listOf(VideoChapter("Chapter 1", 0), VideoChapter("Opening the door", 90_000)), hour))
    }

    @Test
    fun `answers of the services`() = runBlocking {
        val asked = mutableListOf<String>()
        val times = SkipTimes { url ->
            asked += url
            when {
                "theintrodb" in url -> """{"tvdb_id":1,"type":"tv","intro":[{"start_ms":null,"end_ms":90000}],"credits":[{"start_ms":3500000,"end_ms":null}]}"""
                "introdb.app" in url -> """{"intro":{"start_sec":1,"start_ms":60000,"end_ms":150000},"recap":null,"outro":{"start_ms":1000,"end_ms":50000}}"""
                else -> """{"found":true,"results":[{"interval":{"startTime":60.0,"endTime":150.0},"skipType":"op","skipId":"x","episodeLength":1}]}"""
            }
        }
        assertEquals(
            listOf(SkipSegment(SkipKind.Intro, 0, 90_000), SkipSegment(SkipKind.Credits, 3_500_000, hour)),
            times.online(SkipIds(tmdb = "5"), 1, 2, hour),
        )
        // Credits in the first half cannot be right and are dropped
        assertEquals(listOf(intro), SkipTimes { if ("introdb.app" in it) """{"intro":{"start_ms":60000,"end_ms":150000},"outro":{"start_ms":1000,"end_ms":50000}}""" else null }.online(SkipIds(imdb = "tt1"), 1, 1, hour))
        assertEquals(listOf(intro), times.online(SkipIds(mal = "21"), 1, 1, hour))
        assertEquals(emptyList(), SkipTimes { error("offline") }.online(SkipIds(tmdb = "5"), 1, 1, hour))
        asked.clear()
        assertEquals(emptyList(), times.online(SkipIds(), 1, 1, hour))
        times.online(SkipIds(tmdb = "5"), 1, 2, hour)
        assertTrue(asked.isEmpty())
    }
}
