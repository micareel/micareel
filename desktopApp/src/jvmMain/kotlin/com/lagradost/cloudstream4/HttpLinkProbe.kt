package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Reads the first bytes of a link to sort out dead ones before the player has to wait for them. */
object HttpLinkProbe : LinkProbe {
    private const val SAMPLE_BYTES = 1024L

    override suspend fun isPlayable(link: ExtractorLink): Boolean = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(link.url).apply {
            link.headers.forEach { (name, value) -> header(name, value) }
            if (link.referer.isNotBlank()) header("Referer", link.referer)
            if (link.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                header("User-Agent", USER_AGENT)
            }
            if (!link.isM3u8 && !link.isDash) header("Range", "bytes=0-${SAMPLE_BYTES - 1}")
        }.build()
        val client = DesktopNetworkConfig.sharedOkHttpClient.newBuilder()
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use false
            val source = response.body.source()
            source.request(SAMPLE_BYTES)
            val start = source.buffer.snapshot(minOf(source.buffer.size, SAMPLE_BYTES).toInt()).utf8().trimStart('\uFEFF', ' ', '\r', '\n')
            val type = response.header("Content-Type").orEmpty().lowercase()
            when {
                start.isEmpty() -> false
                link.isM3u8 -> start.startsWith("#EXTM3U")
                link.isDash -> "<MPD" in start || start.startsWith("<?xml")
                // An error page with status 200
                else -> "text/html" !in type && !start.startsWith("<!doctype html", ignoreCase = true) &&
                    !start.startsWith("<html", ignoreCase = true)
            }
        }
    }
}
