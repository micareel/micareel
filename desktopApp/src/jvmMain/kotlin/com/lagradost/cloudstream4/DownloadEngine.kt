package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Saves one link to disk. Interrupted downloads continue where they stopped. */
internal class DownloadEngine(private val allAudio: () -> Boolean = { true }, private val client: () -> OkHttpClient) {
    /** @property fraction 0..1, or null while the size is unknown */
    data class Progress(val bytes: Long, val fraction: Float?)

    /** @property seconds length of the video, null when it is not known */
    data class Saved(val video: File, val audios: List<File> = emptyList(), val seconds: Double? = null)

    /** A problem that trying again does not solve */
    open class NotDownloadable(message: String) : IOException(message)

    private class IsPlaylist : NotDownloadable("This is a playlist.")

    private val http: OkHttpClient
        get() = client().newBuilder().readTimeout(40, TimeUnit.SECONDS).build()

    fun canDownload(link: ExtractorLink): Boolean =
        link !is DrmExtractorLink && link.url.startsWith("http", ignoreCase = true) &&
            (link.type == ExtractorLinkType.VIDEO || link.type == ExtractorLinkType.M3U8)

    private fun request(link: ExtractorLink, url: String, range: String? = null): Request = Request.Builder().url(url).apply {
        header("User-Agent", USER_AGENT)
        if (link.referer.isNotBlank()) header("Referer", link.referer)
        link.headers.forEach { (name, value) -> header(name, value) }
        range?.let { header("Range", it) }
    }.build()

    /** Stops the connection at once when the download is paused. */
    private suspend fun open(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) =
                continuation.resume(response) { _, value, _ -> value.close() }
        })
    }

    private suspend fun <T> retrying(times: Int = 4, block: suspend () -> T): T {
        var wait = 1_000L
        repeat(times - 1) {
            try {
                return block()
            } catch (e: NotDownloadable) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                delay(wait)
                wait *= 2
            }
        }
        return block()
    }

    private suspend fun text(link: ExtractorLink, url: String): Pair<String, String> = retrying {
        open(request(link, url)).use { response ->
            if (!response.isSuccessful) throw httpError(response.code)
            val body = response.peekBody(8L * 1024 * 1024).string()
            response.request.url.toString() to body
        }
    }

    private fun httpError(code: Int): IOException {
        val message = "The site answered with an error (HTTP $code)."
        return if (code in 400..499 && code != 408 && code != 429) NotDownloadable(message) else IOException(message)
    }

    /** @param target path without extension */
    suspend fun download(link: ExtractorLink, target: File, maxHeight: Int, onProgress: (Progress) -> Unit): Saved {
        if (!canDownload(link)) throw NotDownloadable("This kind of link cannot be downloaded here.")
        target.parentFile.mkdirs()
        if (link.isM3u8) return hls(link, target, maxHeight, onProgress)
        return try {
            direct(link, target, onProgress)
        } catch (_: IsPlaylist) {
            hls(link, target, maxHeight, onProgress)
        }
    }

    // One file ---------------------------------------------------------------

    private suspend fun direct(link: ExtractorLink, target: File, onProgress: (Progress) -> Unit): Saved {
        val part = File(target.path + ".part")
        // Remembers how large the whole file is, another file must not be appended to this one
        val sizeFile = File(target.path + ".size")
        var extension = "mp4"
        var failures = 0
        while (true) {
            val before = part.length()
            try {
                val expected = sizeFile.takeIf { it.isFile }?.readText()?.toLongOrNull()
                if (before > 0L && expected == null) part.delete()
                val have = part.length()
                val done = open(request(link, link.url, if (have > 0L) "bytes=$have-" else null)).use { response ->
                    if (response.code == 416 && expected == have) return@use true
                    if (response.code == 416) {
                        part.delete()
                        throw IOException("The file on the site has changed.")
                    }
                    if (!response.isSuccessful) throw httpError(response.code)
                    val type = response.header("Content-Type").orEmpty().lowercase()
                    if ("mpegurl" in type) throw IsPlaylist()
                    if (type.startsWith("text/html")) throw NotDownloadable("The site sent a web page instead of a video.")
                    extension = extensionOf(link.url, type)

                    val total = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: response.header("Content-Length")?.toLongOrNull()?.takeIf { response.code == 200 }
                    val append = response.code == 206 && total != null && total == expected && have > 0L
                    if (response.code == 206 && have > 0L && !append) {
                        part.delete()
                        throw IOException("The file on the site has changed.")
                    }
                    if (total != null) {
                        checkSpace(target, total - if (append) have else 0L)
                        sizeFile.writeText(total.toString())
                    }
                    var written = if (append) have else 0L
                    FileOutputStream(part, append).use { out ->
                        response.body.byteStream().use { input ->
                            val buffer = ByteArray(128 * 1024)
                            var first = !append
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (first && HlsPlaylist.isPlaylist(String(buffer, 0, minOf(read, 64), Charsets.UTF_8))) {
                                    throw IsPlaylist()
                                }
                                first = false
                                out.write(buffer, 0, read)
                                written += read
                                onProgress(Progress(written, total?.let { (written.toFloat() / it).coerceIn(0f, 1f) }))
                            }
                        }
                    }
                    if (total != null && written < total) throw IOException("The connection was lost.")
                    true
                }
                if (done) break
            } catch (e: NotDownloadable) {
                part.delete()
                sizeFile.delete()
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Only counts when nothing new arrived, so that a weak connection still gets there
                failures = if (part.length() > before) 0 else failures + 1
                if (failures >= 4) throw e
                delay(1_500L * (failures + 1))
            }
        }
        if (part.length() < MIN_VIDEO_BYTES) {
            part.delete()
            sizeFile.delete()
            throw NotDownloadable("The site sent an empty or very short file.")
        }
        val video = File("${target.path}.$extension")
        finish(part, video)
        sizeFile.delete()
        return Saved(video, seconds = mp4Seconds(video))
    }

    private fun extensionOf(url: String, type: String): String {
        val fromUrl = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when {
            fromUrl in setOf("mp4", "mkv", "webm", "avi", "mov", "ts", "m4v", "ogv") -> fromUrl
            "matroska" in type -> "mkv"
            "webm" in type -> "webm"
            else -> "mp4"
        }
    }

    // HLS ----------------------------------------------------------------------

    private suspend fun hls(link: ExtractorLink, target: File, maxHeight: Int, onProgress: (Progress) -> Unit): Saved {
        val (baseUrl, first) = text(link, link.url)
        if (!HlsPlaylist.isPlaylist(first)) throw NotDownloadable("The site did not send a video.")
        val tracks = mutableListOf<Pair<String, HlsPlaylist.Media>>()
        if (HlsPlaylist.isMaster(first)) {
            val master = HlsPlaylist.master(first, baseUrl)
            val variant = HlsPlaylist.choose(master.variants, maxHeight) ?: throw NotDownloadable("The stream is empty.")
            tracks += "" to media(link, variant.url)
            // Languages that are kept in separate files
            HlsPlaylist.audiosFor(master, variant, allAudio()).forEachIndexed { index, audio ->
                val name = safeName(listOfNotNull(audio.language, audio.name.takeIf { it != audio.language }).joinToString(" "))
                val suffix = ".${name.ifBlank { "audio" }}"
                // Two languages can have the same name
                tracks += (if (tracks.any { it.first == suffix }) "$suffix $index" else suffix) to media(link, audio.url)
            }
        } else {
            tracks += "" to parseMedia(first, baseUrl)
        }

        val total = tracks.sumOf { it.second.segments.size }
        val done = AtomicInteger()
        val bytes = AtomicLong()
        val files = tracks.map { (suffix, media) ->
            val name = target.path + suffix
            val folder = File("$name.parts")
            // Parts of another version of the video must not be mixed in
            val fingerprint = "${media.segments.size} ${media.durationSeconds}"
            val stamp = File(folder, "stamp")
            if (stamp.takeIf { it.isFile }?.readText() != fingerprint) {
                folder.deleteRecursively()
                folder.mkdirs()
                stamp.writeText(fingerprint)
            }
            fetchParts(link, media, folder) { size ->
                val sum = bytes.addAndGet(size)
                onProgress(Progress(sum, done.incrementAndGet().toFloat() / total))
            }
            val extension = if (suffix.isNotEmpty()) "m4a" else if (media.isFragmentedMp4) "mp4" else "ts"
            Triple(folder, media, File("$name.$extension"))
        }
        checkSpace(target, bytes.get())
        files.forEach { (folder, media, output) -> join(folder, media, output) }
        files.forEach { it.first.deleteRecursively() }
        return Saved(files.first().third, files.drop(1).map { it.third }, files.first().second.durationSeconds)
    }

    private suspend fun media(link: ExtractorLink, url: String): HlsPlaylist.Media {
        val (base, text) = text(link, url)
        return parseMedia(text, base)
    }

    private fun parseMedia(text: String, base: String): HlsPlaylist.Media =
        try {
            HlsPlaylist.media(text, base)
        } catch (e: IllegalStateException) {
            throw NotDownloadable(e.message ?: "The stream cannot be read.")
        }

    private fun partFile(folder: File, index: Int) = File(folder, "%06d".format(index))

    private suspend fun fetchParts(link: ExtractorLink, media: HlsPlaylist.Media, folder: File, onPart: (Long) -> Unit) {
        val keys = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        media.segments.mapNotNull { it.key?.url }.distinct().forEach { url -> keys[url] = bytes(link, url, null) }
        media.segments.mapNotNull { it.init }.distinct().forEachIndexed { index, init ->
            val file = File(folder, "init$index")
            if (!file.isFile) writeWhole(file, bytes(link, init.url, init.range))
        }
        val limit = Semaphore(5)
        coroutineScope {
            media.segments.mapIndexed { index, segment ->
                async {
                    limit.withPermit {
                        val file = partFile(folder, index)
                        if (!file.isFile) {
                            var data = bytes(link, segment.url, segment.range)
                            segment.key?.let { key ->
                                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                                cipher.init(
                                    Cipher.DECRYPT_MODE, SecretKeySpec(keys.getValue(key.url), "AES"),
                                    IvParameterSpec(HlsPlaylist.ivOf(segment)),
                                )
                                data = runCatching { cipher.doFinal(data) }
                                    .getOrElse { throw NotDownloadable("The stream could not be decrypted.") }
                            }
                            writeWhole(file, data)
                        }
                        onPart(file.length())
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun bytes(link: ExtractorLink, url: String, range: HlsPlaylist.Range?): ByteArray = retrying(5) {
        val header = range?.let { "bytes=${it.start}-${it.start + it.length - 1}" }
        open(request(link, url, header)).use { response ->
            if (!response.isSuccessful) throw httpError(response.code)
            val body = response.body.bytes()
            // A server that ignores the range sends the whole file
            if (range != null && response.code == 200 && body.size > range.length) {
                body.copyOfRange(range.start.toInt(), (range.start + range.length).toInt())
            } else {
                body
            }
        }
    }

    /** A part exists completely or not at all, also after a crash. */
    private fun writeWhole(file: File, data: ByteArray) {
        val temp = File(file.path + ".tmp")
        temp.writeBytes(data)
        if (!temp.renameTo(file)) throw IOException("Cannot write to ${file.parent}")
    }

    private suspend fun join(folder: File, media: HlsPlaylist.Media, output: File) {
        val temp = File(output.path + ".part")
        val inits = media.segments.mapNotNull { it.init }.distinct()
        var current: HlsPlaylist.Init? = null
        temp.outputStream().buffered(1 shl 20).use { out ->
            media.segments.forEachIndexed { index, segment ->
                currentCoroutineContext().ensureActive()
                if (segment.init != null && segment.init != current) {
                    current = segment.init
                    File(folder, "init${inits.indexOf(segment.init)}").inputStream().use { it.copyTo(out) }
                }
                partFile(folder, index).inputStream().use { it.copyTo(out) }
            }
        }
        finish(temp, output)
    }

    // Files ----------------------------------------------------------------------

    private fun finish(part: File, output: File) {
        if (output.exists()) output.delete()
        if (!part.renameTo(output)) throw IOException("Cannot save ${output.name}. Is it open in another program?")
    }

    private fun checkSpace(target: File, needed: Long) {
        val free = target.parentFile.usableSpace
        if (free in 1 until needed + 50L * 1024 * 1024) {
            throw NotDownloadable("Not enough free space: ${needed / 1_048_576} MB needed, ${free / 1_048_576} MB free.")
        }
    }

    suspend fun saveSubtitle(url: String, headers: Map<String, String>, target: File): File? = try {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        open(request).use { response ->
            val text = if (response.isSuccessful) response.peekBody(5L * 1024 * 1024).bytes() else ByteArray(0)
            val extension = url.substringBefore('?').substringAfterLast('.', "").lowercase()
                .takeIf { it in setOf("srt", "vtt", "ass", "ssa") }
                ?: if (String(text, 0, minOf(16, text.size)).contains("WEBVTT")) "vtt" else "srt"
            if (text.size < 20) null else File("${target.path}.$extension").also { it.writeBytes(text) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val MIN_VIDEO_BYTES = 100_000L

        /** Reads the length from the "mvhd" box, which is close to the start or the end of an mp4. */
        internal fun mp4Seconds(file: File): Double? = runCatching {
            java.io.RandomAccessFile(file, "r").use { input ->
                val window = 4L * 1024 * 1024
                for (start in listOf(0L, (input.length() - window).coerceAtLeast(0L)).distinct()) {
                    input.seek(start)
                    val bytes = ByteArray(minOf(window, input.length() - start).toInt()).also { input.readFully(it) }
                    val at = String(bytes, Charsets.ISO_8859_1).indexOf("mvhd")
                    if (at < 0 || at + 36 > bytes.size) continue
                    val box = java.nio.ByteBuffer.wrap(bytes, at + 4, 32).slice()
                    val long = box.get(0).toInt() == 1
                    val scale = box.getInt(if (long) 20 else 12).toLong() and 0xFFFFFFFFL
                    val length = if (long) box.getLong(24) else box.getInt(16).toLong() and 0xFFFFFFFFL
                    if (scale > 0L && length > 0L) return@use length.toDouble() / scale
                }
                null
            }
        }.getOrNull()

        /** A file name that Windows accepts. */
        fun safeName(raw: String, maxLength: Int = 100): String {
            val name = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ")
                .trim().take(maxLength).trimEnd('.', ' ')
            return if (name.uppercase().matches(Regex("CON|PRN|AUX|NUL|COM\\d|LPT\\d"))) "_$name" else name
        }
    }
}
