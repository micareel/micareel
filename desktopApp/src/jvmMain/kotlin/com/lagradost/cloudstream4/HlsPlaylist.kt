package com.lagradost.cloudstream4

import java.net.URI

/** Just enough of the HLS format to save a finished video to disk. */
internal object HlsPlaylist {
    data class Variant(val url: String, val bandwidth: Long, val height: Int?, val audioGroup: String?)
    data class Audio(val url: String, val group: String, val name: String, val language: String?, val isDefault: Boolean = false)
    data class Master(val variants: List<Variant>, val audios: List<Audio>)

    data class Range(val start: Long, val length: Long)
    data class Key(val url: String, val iv: ByteArray?)
    data class Segment(val url: String, val range: Range?, val key: Key?, val sequence: Long, val init: Init?)
    data class Init(val url: String, val range: Range?)
    data class Media(val segments: List<Segment>, val durationSeconds: Double) {
        val isFragmentedMp4: Boolean get() = segments.any { it.init != null }
    }

    fun isPlaylist(text: String): Boolean = text.trimStart('\uFEFF', ' ', '\n', '\r').startsWith("#EXTM3U")

    fun isMaster(text: String): Boolean = "#EXT-X-STREAM-INF" in text

    private val attribute = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    private fun attributes(line: String): Map<String, String> =
        attribute.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

    private fun resolve(base: String, raw: String): String =
        if (raw.startsWith("http://") || raw.startsWith("https://")) raw
        else runCatching { URI(base).resolve(raw).toString() }.getOrDefault(raw)

    private fun lines(text: String) = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

    fun master(text: String, base: String): Master {
        val variants = mutableListOf<Variant>()
        val audios = mutableListOf<Audio>()
        var pending: Map<String, String>? = null
        for (line in lines(text)) {
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> pending = attributes(line)
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val a = attributes(line)
                    val uri = a["URI"]
                    if (a["TYPE"] == "AUDIO" && !uri.isNullOrBlank()) {
                        audios += Audio(resolve(base, uri), a["GROUP-ID"].orEmpty(), a["NAME"].orEmpty(), a["LANGUAGE"], a["DEFAULT"] == "YES")
                    }
                }
                !line.startsWith("#") -> pending?.let { a ->
                    variants += Variant(
                        url = resolve(base, line),
                        bandwidth = a["BANDWIDTH"]?.toLongOrNull() ?: 0L,
                        height = a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull(),
                        audioGroup = a["AUDIO"],
                    )
                    pending = null
                }
            }
        }
        return Master(variants, audios)
    }

    /** The best picture that is not larger than [maxHeight], else the smallest one there is. */
    fun choose(variants: List<Variant>, maxHeight: Int): Variant? {
        val best = compareBy<Variant>({ it.height ?: 0 }, { it.bandwidth })
        return variants.filter { (it.height ?: 0) <= maxHeight }.maxWithOrNull(best) ?: variants.minWithOrNull(best)
    }

    /** The language the site starts with comes first. Without [all] only that one and English are kept. */
    fun audiosFor(master: Master, variant: Variant, all: Boolean): List<Audio> {
        val audios = master.audios.filter { it.group == variant.audioGroup }.distinctBy { it.url }.sortedByDescending { it.isDefault }
        return if (all) audios else audios.filterIndexed { index, audio ->
            index == 0 || TrackChoices.languageOf(audio.name, audio.language) == "en"
        }
    }

    /** @throws IllegalStateException when the stream cannot be saved */
    fun media(text: String, base: String): Media {
        check("#EXT-X-ENDLIST" in text) { "This is a live stream, it has no end to download." }
        var sequence = 0L
        var duration = 0.0
        var key: Key? = null
        var init: Init? = null
        var range: String? = null
        var nextStart = 0L
        val segments = mutableListOf<Segment>()

        fun parseRange(raw: String, fallbackStart: Long): Range {
            val length = raw.substringBefore('@').toLong()
            return Range(raw.substringAfter('@', "").toLongOrNull() ?: fallbackStart, length)
        }
        for (line in lines(text)) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                line.startsWith("#EXTINF:") -> duration += line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                line.startsWith("#EXT-X-BYTERANGE:") -> range = line.substringAfter(':')
                line.startsWith("#EXT-X-KEY:") -> {
                    val a = attributes(line)
                    key = when (a["METHOD"]) {
                        null, "NONE" -> null
                        "AES-128" -> Key(
                            resolve(base, a["URI"] ?: error("The key of this stream is missing.")),
                            a["IV"]?.removePrefix("0x")?.removePrefix("0X")?.padStart(32, '0')
                                ?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray(),
                        )
                        else -> error("This stream is copy protected and cannot be downloaded.")
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val a = attributes(line)
                    init = Init(resolve(base, a["URI"].orEmpty()), a["BYTERANGE"]?.let { parseRange(it, 0L) })
                }
                !line.startsWith("#") -> {
                    val part = range?.let { parseRange(it, nextStart) }
                    nextStart = part?.let { it.start + it.length } ?: 0L
                    segments += Segment(resolve(base, line), part, key, sequence++, init)
                    range = null
                }
            }
        }
        check(segments.isNotEmpty()) { "The stream is empty." }
        return Media(segments, duration)
    }

    /** Without an explicit value the number of the segment is used. */
    fun ivOf(segment: Segment): ByteArray =
        segment.key?.iv ?: java.nio.ByteBuffer.allocate(16).putLong(0L).putLong(segment.sequence).array()
}
