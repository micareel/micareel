package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

@Serializable
private data class OpenSubtitlesSearchItem(
    @SerialName("SubFileName")
    val subFileName: String = "",
    @SerialName("LanguageName")
    val languageName: String = "",
    @SerialName("SubDownloadLink")
    val subDownloadLink: String = "",
    @SerialName("SubDownloadsCnt")
    val downloadsCount: String = "0",
    @SerialName("SubFormat")
    val subFormat: String = "srt",
)

data class OnlineSubtitleResult(
    val fileName: String,
    val language: String,
    val downloadUrl: String,
    val format: String,
    val downloads: Int,
)

object DesktopSubtitleDownloader {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun subtitlesDir(): File =
        File(DesktopRepositoryManager.defaultDataDir(), "Subtitles").apply { mkdirs() }

    suspend fun searchOnline(query: String): Result<List<OnlineSubtitleResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = query.trim()
            if (cleaned.isBlank()) return@runCatching emptyList()
            val encoded = URLEncoder.encode(cleaned, StandardCharsets.UTF_8.name()).replace("+", "%20")
            val url = "https://rest.opensubtitles.org/search/query-$encoded"
            val body = app.get(
                url,
                headers = mapOf(
                    "User-Agent" to "TemporaryUserAgent",
                    "Accept" to "application/json",
                ),
            ).text

            val items = json.decodeFromString<List<OpenSubtitlesSearchItem>>(body)
            items
                .filter { it.subDownloadLink.isNotBlank() }
                .map { item ->
                    OnlineSubtitleResult(
                        fileName = item.subFileName.ifBlank { "subtitle.${item.subFormat.ifBlank { "srt" }}" },
                        language = item.languageName.ifBlank { "Unknown" },
                        downloadUrl = item.subDownloadLink,
                        format = item.subFormat.ifBlank { "srt" },
                        downloads = item.downloadsCount.toIntOrNull() ?: 0,
                    )
                }
                .sortedByDescending { it.downloads }
                .take(20)
        }
    }

    suspend fun downloadSubtitle(result: OnlineSubtitleResult): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = result.fileName
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .ifBlank { "subtitle.srt" }
            val finalName = if (safeName.contains('.')) safeName else "$safeName.${result.format}"
            val outFile = File(subtitlesDir(), finalName)

            val request = Request.Builder()
                .url(result.downloadUrl)
                .header("User-Agent", "TemporaryUserAgent")
                .build()

            app.baseClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val bytes = resp.body.bytes()
                if (bytes.isEmpty()) error("Empty subtitle response")
                val isGzip = result.downloadUrl.endsWith(".gz", ignoreCase = true) ||
                    (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())

                if (isGzip) {
                    GZIPInputStream(bytes.inputStream()).use { gz ->
                        outFile.outputStream().use { out -> gz.copyTo(out) }
                    }
                } else {
                    outFile.writeBytes(bytes)
                }
            }
            outFile
        }
    }

    fun browserSearchUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return "https://www.opensubtitles.org/en/search2/sublanguageid-all/moviename-$encoded"
    }
}
