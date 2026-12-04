package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.net.URI

@Serializable
private data class GitHubReleaseAsset(
    val name: String = "",
    @SerialName("browser_download_url")
    val browserDownloadUrl: String = "",
)

@Serializable
private data class GitHubLatestRelease(
    @SerialName("tag_name")
    val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url")
    val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAsset> = emptyList(),
)

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val releasePageUrl: String,
)

object DesktopUpdateChecker {
    const val CURRENT_VERSION = "1.0.0"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/micareel/micareel/releases/latest"
    private const val CHECK_COOLDOWN_MS = 24L * 60L * 60L * 1000L // 24 hours

    private val lastCheckPref by lazy {
        FilePreferenceStore().getLong("desktop_last_update_check_ms", 0L)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun checkForUpdateIfDue(): Result<AppUpdateInfo?> {
        val now = System.currentTimeMillis()
        val last = lastCheckPref.get()
        if (last > 0L && (now - last) < CHECK_COOLDOWN_MS) {
            return Result.success(null)
        }
        return checkForUpdate()
    }

    suspend fun checkForUpdate(): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            lastCheckPref.set(System.currentTimeMillis())
            val responseText = app.get(
                LATEST_RELEASE_API,
                headers = mapOf("Accept" to "application/vnd.github+json"),
            ).text
            val release = json.decodeFromString<GitHubLatestRelease>(responseText)
            if (release.draft || release.prerelease) return@runCatching null

            val latest = release.tagName.trim().removePrefix("v").removePrefix("V")
            if (latest.isBlank() || !isNewerVersion(latest, CURRENT_VERSION)) {
                return@runCatching null
            }

            val exeAsset = release.assets.firstOrNull {
                it.name.endsWith(".exe", ignoreCase = true)
            }
            AppUpdateInfo(
                currentVersion = CURRENT_VERSION,
                latestVersion = latest,
                releaseNotes = release.body.trim(),
                downloadUrl = exeAsset?.browserDownloadUrl?.takeIf { it.isNotBlank() } ?: release.htmlUrl,
                releasePageUrl = release.htmlUrl.ifBlank { "https://github.com/micareel/micareel/releases" },
            )
        }
    }

    fun openUpdateUrl(url: String): Boolean = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else {
            false
        }
    }.getOrDefault(false)

    suspend fun downloadAndLaunchInstaller(
        url: String,
        onProgress: (Float?) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tempDir = File(System.getProperty("java.io.tmpdir"), "MicaReelUpdates").apply { mkdirs() }
            val outFile = File(tempDir, "MicaReel-Setup-${System.currentTimeMillis()}.exe")
            val request = Request.Builder().url(url).build()

            app.baseClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body
                val total = body.contentLength()
                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    outFile.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            } else {
                                onProgress(null)
                            }
                        }
                    }
                }
            }
            ProcessBuilder(outFile.absolutePath).start()
            Unit
        }
    }

    internal fun isNewerVersion(candidate: String, current: String): Boolean {
        val a = candidate.split(".", "-", "+").mapNotNull { it.toIntOrNull() }
        val b = current.split(".", "-", "+").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }
}
