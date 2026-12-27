@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")

package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadsTest {
    private val dir = kotlin.io.path.createTempDirectory().toFile()
    private val video = Random(1).nextBytes(3_000_000)
    private val ranges = CopyOnWriteArrayList<String?>()
    private val hits = CopyOnWriteArrayList<String>()

    /** Breaks the connection after this many bytes, once per entry */
    private val breaks = CopyOnWriteArrayList<Int>()
    @Volatile private var slow = false
    private val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { exchange ->
            val path = exchange.requestURI.path
            hits += path
            val body = files[path]
            when {
                exchange.requestHeaders.getFirst("Referer") != "https://site.example/" && !path.endsWith(".srt") -> exchange.sendResponseHeaders(403, -1)
                body == null -> exchange.sendResponseHeaders(404, -1)
                else -> {
                    val range = exchange.requestHeaders.getFirst("Range")
                    if (path.endsWith(".mp4")) ranges += range
                    val from = range?.substringAfter('=')?.substringBefore('-')?.toInt() ?: 0
                    val to = range?.substringAfter('-')?.toIntOrNull() ?: (body.size - 1)
                    if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $from-$to/${body.size}")
                    exchange.sendResponseHeaders(if (range != null) 206 else 200, (to - from + 1).toLong())
                    val stop = if (path.endsWith(".mp4")) breaks.removeFirstOrNull() else null
                    runCatching {
                        var at = from
                        while (at <= to) {
                            if (stop != null && at - from >= stop) break
                            val size = minOf(100_000, to - at + 1)
                            exchange.responseBody.write(body, at, size)
                            at += size
                            if (slow) Thread.sleep(60)
                        }
                    }
                }
            }
            runCatching { exchange.close() }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val engine = DownloadEngine { okhttp3.OkHttpClient() }

    @AfterTest
    fun stop() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun link(path: String, type: ExtractorLinkType = ExtractorLinkType.VIDEO, quality: Int = 720) =
        ExtractorLink("test", path, "$base$path", "https://site.example/", quality, type = type)

    private suspend fun save(link: ExtractorLink, height: Int = 1080) = engine.download(link, File(dir, "show/video"), height) {}

    @Test
    fun `a broken connection continues where it stopped`() = runBlocking {
        files["/v.mp4"] = video
        breaks += listOf(700_000, 900_000)
        val saved = save(link("/v.mp4"))
        assertContentEquals(video, saved.video.readBytes())
        assertEquals(3, ranges.size)
        assertNull(ranges[0])
        assertTrue(ranges.drop(1).all { it != null && it != "bytes=0-" })
        assertEquals(listOf("video.mp4"), saved.video.parentFile.list()!!.toList())
    }

    @Test
    fun `errors of the site are clear and leave nothing behind`() = runBlocking {
        assertTrue("404" in assertFailsWith<DownloadEngine.NotDownloadable> { save(link("/missing.mp4")) }.message!!)
        files["/tiny.mp4"] = ByteArray(500)
        assertFailsWith<DownloadEngine.NotDownloadable> { save(link("/tiny.mp4")) }
        assertEquals(emptyList(), File(dir, "show").list().orEmpty().toList())
    }

    @Test
    fun `encrypted hls with several qualities and languages`() = runBlocking {
        val key = Random(2).nextBytes(16)
        files["/key"] = key
        val parts = (0 until 12).map { Random(it + 10).nextBytes(40_000 + it) }
        parts.forEachIndexed { i, part ->
            val iv = java.nio.ByteBuffer.allocate(16).putLong(0).putLong(7L + i).array()
            files["/hd/$i.ts"] = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            }.doFinal(part)
            files["/audio/$i.ts"] = byteArrayOf(i.toByte())
        }
        fun list(extra: String) = ("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n$extra" + parts.indices.joinToString("") { "#EXTINF:4.0,\n$it.ts\n" } + "#EXT-X-ENDLIST\n").toByteArray()
        files["/hd/i.m3u8"] = list("#EXT-X-KEY:METHOD=AES-128,URI=\"/key\"\n")
        files["/audio/i.m3u8"] = list("")
        files["/m.m3u8"] = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Korean",LANGUAGE="ko",URI="audio/i.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=3840x2160,AUDIO="a"
            uhd/i.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080,CODECS="avc1,mp4a",AUDIO="a"
            hd/i.m3u8
        """.trimIndent().toByteArray()
        // Also when the extension calls it an ordinary video
        val saved = save(link("/m.m3u8", ExtractorLinkType.VIDEO))
        assertContentEquals(parts.reduce { a, b -> a + b }, saved.video.readBytes())
        assertEquals("video.ts", saved.video.name)
        assertEquals(listOf("video.ko Korean.m4a"), saved.audios.map { it.name })
        assertEquals(12, saved.audios.single().length())
        assertEquals(setOf("video.ts", "video.ko Korean.m4a"), saved.video.parentFile.list()!!.toSet())
    }

    @Test
    fun `no language is lost and the original comes first`() {
        val languages = listOf("ces" to "Czech", "deu" to "German", "eng" to "English", "fil" to "Filipino", "fra" to "French", "hin" to "Hindi", "ita" to "Italian", "kor" to "Korean")
        val text = "#EXTM3U\n" + languages.joinToString("\n") { (code, name) ->
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"$name\",LANGUAGE=\"$code\",DEFAULT=${if (code == "kor") "YES" else "NO"},URI=\"$code.m3u8\""
        } + "\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1920x1080,AUDIO=\"a\"\nv.m3u8\n"
        val master = HlsPlaylist.master(text, "https://a.b/")
        assertEquals(listOf("kor") + languages.map { it.first }.filter { it != "kor" }, HlsPlaylist.audiosFor(master, master.variants.single(), all = true).map { it.language })
        assertEquals(listOf("kor", "eng"), HlsPlaylist.audiosFor(master, master.variants.single(), all = false).map { it.language })
    }

    @Test
    fun `playlists that cannot be saved`() {
        val live = "#EXTM3U\n#EXTINF:4,\na.ts\n"
        assertTrue("live" in assertFailsWith<IllegalStateException> { HlsPlaylist.media(live, base) }.message!!)
        val drm = "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST"
        assertTrue("protected" in assertFailsWith<IllegalStateException> { HlsPlaylist.media(drm, base) }.message!!)
        val ranged = HlsPlaylist.media("#EXTM3U\n#EXT-X-MAP:URI=\"v.mp4\",BYTERANGE=\"100@0\"\n#EXTINF:4,\n#EXT-X-BYTERANGE:50@100\nv.mp4\n#EXTINF:4,\n#EXT-X-BYTERANGE:60\nv.mp4\n#EXT-X-ENDLIST", "https://a.b/c/")
        assertEquals(listOf(HlsPlaylist.Range(100, 50), HlsPlaylist.Range(150, 60)), ranged.segments.map { it.range })
        assertTrue(ranged.isFragmentedMp4)
    }

    private val show = DownloadShow(
        url = "u", name = "My: Show?", sourceId = "s",
        episodes = (1..3).map { DownloadEpisode("data$it", if (it == 2) "The \"Big\" One" else null, 1, it) },
    )

    private fun manager(links: suspend (String) -> List<ExtractorLink>) = DesktopDownloads(
        stateFile = File(dir, "downloads.json"), folder = { File(dir, "dl") }, maxHeight = { 1080 },
        links = { _, data -> DesktopMediaRepository.ExtractedMediaLinks(links(data), listOf(SubtitleFile("English", "$base/en.srt"))) },
    )

    private suspend fun DesktopDownloads.waitFor(check: (DownloadsState) -> Boolean) = withTimeout(20_000) { state.first(check) }

    @Test
    fun `a season is saved from the sources that work`() = runBlocking {
        files["/v.mp4"] = video
        files["/en.srt"] = "1\n00:00:01,000 --> 00:00:02,000\nHello\n".toByteArray()
        val downloads = manager { data ->
            when (data) {
                "data1" -> listOf(link("/dead.mp4", quality = 1080), link("/v.mp4", quality = 480))
                "data2" -> listOf(link("/v.mp4"))
                else -> listOf(link("/dead.mp4"))
            }
        }
        assertEquals(3, downloads.add(show, listOf(0, 1, 2)))
        val done = downloads.waitFor { s -> s.items.all { it.state == DownloadState.Done || it.state == DownloadState.Failed } }
        assertEquals(listOf(DownloadState.Done, DownloadState.Done, DownloadState.Failed), done.items.map { it.state })
        assertEquals(
            setOf("My Show S01E01.mp4", "My Show S01E01.English.srt", "My Show S01E02 - The Big One.mp4", "My Show S01E02 - The Big One.English.srt"),
            File(dir, "dl/My Show/Season 01").list()!!.toSet(),
        )
        // Offline playback and a second press
        val local = downloads.localLinks("s", "data1")!!
        assertTrue(local.links.single().isLocalFile)
        assertEquals(local.links.single().url, local.links.single().playableUrl())
        assertEquals("English", local.subtitles.single().lang)
        assertNull(downloads.localLinks("s", "data3"))
        assertEquals(0, downloads.add(show, listOf(0, 1)))
        // Known after a restart
        assertEquals(done.items.map { it.id }, manager { emptyList() }.state.value.items.map { it.id })
        // Removing
        downloads.remove(done.items[0].id, deleteFiles = false)
        downloads.remove(done.items[1].id, deleteFiles = true)
        withTimeout(5_000) { while (File(dir, "dl/My Show/Season 01").list()!!.size != 2) delay(20) }
        assertTrue(File(dir, "dl/My Show/Season 01/My Show S01E01.mp4").isFile)
    }

    /** An mp4 header with a length, and noise around it */
    private fun mp4(seconds: Int) = Random(5).nextBytes(150_000) + "mvhd".toByteArray() +
        java.nio.ByteBuffer.allocate(32).putInt(12, 1000).putInt(16, seconds * 1000).array() + Random(6).nextBytes(50_000)

    @Test
    fun `short clips are not taken for an episode`() = runBlocking {
        files["/clip.mp4"] = mp4(8)
        files["/v.mp4"] = mp4(2_700)
        val downloads = manager { listOf(link("/clip.mp4", quality = 1080), link("/v.mp4", quality = 480)) }
        downloads.add(show, listOf(0))
        val done = downloads.waitFor { it.items.single().state == DownloadState.Done }
        assertContentEquals(files["/v.mp4"], File(done.items.single().file!!).readBytes())
        assertEquals(2_700.0, DownloadEngine.mp4Seconds(File(done.items.single().file!!)))
    }

    @Test
    fun `pause and resume`() = runBlocking {
        files["/v.mp4"] = video
        slow = true
        val downloads = manager { listOf(link("/v.mp4")) }
        downloads.add(show, listOf(0))
        val id = downloads.state.value.items.single().id
        downloads.waitFor { it.items.single().bytes > 500_000 }
        downloads.pause(id)
        delay(300)
        val paused = downloads.state.value.items.single()
        assertEquals(DownloadState.Paused, paused.state)
        delay(300)
        assertEquals(paused.bytes, downloads.state.value.items.single().bytes)
        slow = false
        // Straight away again, the old connection may still be closing
        downloads.resume(id); downloads.pause(id); downloads.resume(id)
        val done = downloads.waitFor { it.items.single().state == DownloadState.Done }
        assertContentEquals(video, File(done.items.single().file!!).readBytes())
        assertTrue(ranges.last()!!.removePrefix("bytes=").removeSuffix("-").toInt() > 400_000)
    }

    @Test
    fun `removing an unfinished download leaves nothing`() = runBlocking {
        files["/v.mp4"] = video
        slow = true
        val downloads = manager { listOf(link("/v.mp4")) }
        downloads.add(show, listOf(0, 1, 2))
        downloads.waitFor { s -> s.items.count { it.bytes > 0 } == 2 }
        downloads.state.value.items.forEach { downloads.remove(it.id, deleteFiles = true) }
        withTimeout(5_000) { while (File(dir, "dl").walk().any { it.isFile } || File(dir, "dl/My Show").exists()) delay(20) }
        assertEquals(0, downloads.state.value.shows.size)
    }

    @Test
    fun `file names that windows accepts`() {
        assertEquals("a b c", DownloadEngine.safeName(" a/b:  c. "))
        assertEquals("_con", DownloadEngine.safeName("con"))
        assertEquals("মিসির আলি", DownloadEngine.safeName("মিসির আলি"))
    }

    @Test
    fun `what stays on the home page`() {
        val entry = WatchHistoryEntry("u", "n", sourceId = "s", sourceName = "s", positionMs = 10, durationMs = 100_000)
        assertTrue(entry.belongsOnHome)
        assertFalse(entry.copy(hiddenFromHome = true).belongsOnHome)
        assertFalse(entry.copy(positionMs = 99_000).belongsOnHome)
        assertTrue(entry.copy(positionMs = 99_000, episodeIndex = 3, episodeCount = 5).belongsOnHome)
        assertFalse(entry.copy(positionMs = 99_000, episodeIndex = 4, episodeCount = 5).belongsOnHome)

        val store = DesktopLibraryStore(File(dir, "library.json"))
        val item = DesktopSearchResult("n", "u", "a", null, null)
        fun watch() = store.recordHistory(item, DesktopSource.AllSources, null, -1, 10, 100_000)
        watch()
        store.setHiddenFromHome("u", true)
        assertEquals(listOf(false), store.state.value.history.map { it.belongsOnHome })
        watch()
        assertEquals(listOf(true), DesktopLibraryStore(File(dir, "library.json")).state.value.history.map { it.belongsOnHome })
    }
}
