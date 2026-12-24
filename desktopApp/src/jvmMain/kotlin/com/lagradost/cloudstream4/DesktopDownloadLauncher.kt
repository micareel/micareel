package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import java.awt.Desktop
import java.io.File
import java.net.URI

enum class WindowsDownloaderType(val displayName: String) {
    Inbuilt("MicaReel"),
    Idm("Internet Download Manager (IDM)"),
    Fdm("Free Download Manager (FDM)"),
    Custom("Custom Downloader (.exe)"),
    Browser("Browser / Default"),
}

data class DetectedDownloader(
    val type: WindowsDownloaderType,
    val executablePath: String?,
)

/**
 * Auto-detects Windows external download managers (IDM, FDM, or a user-configured `.exe`)
 * and hands off extracted stream URLs to them.
 */
object DesktopDownloadLauncher {
    private val customPathPref = FilePreferenceStore().getString("desktop_custom_downloader_path", "")

    fun getCustomPath(): String = customPathPref.get()

    fun setCustomPath(path: String) {
        customPathPref.set(path.trim().trim('"'))
    }

    fun detectAvailableDownloaders(): List<DetectedDownloader> {
        val detected = mutableListOf(DetectedDownloader(WindowsDownloaderType.Inbuilt, null))

        findExecutable("IDMan.exe", listOf(
            "C:\\Program Files (x86)\\Internet Download Manager\\IDMan.exe",
            "C:\\Program Files\\Internet Download Manager\\IDMan.exe",
        ))?.let { detected.add(DetectedDownloader(WindowsDownloaderType.Idm, it)) }

        findExecutable("fdm.exe", listOf(
            "C:\\Program Files\\Softdeluxe\\Free Download Manager\\fdm.exe",
            "C:\\Program Files (x86)\\Softdeluxe\\Free Download Manager\\fdm.exe",
            "${System.getenv("LOCALAPPDATA")}\\Softdeluxe\\Free Download Manager\\fdm.exe",
        ))?.let { detected.add(DetectedDownloader(WindowsDownloaderType.Fdm, it)) }

        val customPath = getCustomPath()
        if (customPath.isNotBlank() && File(customPath).isFile) {
            detected.add(DetectedDownloader(WindowsDownloaderType.Custom, customPath))
        }

        detected.add(DetectedDownloader(WindowsDownloaderType.Browser, null))
        return detected
    }

    /**
     * IDM, FDM and custom downloaders only accept a URL on the command line, so direct videos that
     * need a referer or headers go through [LocalStreamProxy], which adds them.
     * MicaReel has to stay open until such a download finishes.
     */
    fun needsProxy(downloader: DetectedDownloader, link: ExtractorLink): Boolean =
        downloader.type != WindowsDownloaderType.Browser && downloader.type != WindowsDownloaderType.Inbuilt &&
            link.type == ExtractorLinkType.VIDEO &&
            (link.referer.isNotBlank() || link.headers.isNotEmpty())

    fun launch(
        downloader: DetectedDownloader,
        link: ExtractorLink,
        suggestedTitle: String,
    ): Result<Unit> = runCatching {
        val safeName = suggestedTitle
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .ifBlank { "CloudStream_Video" }

        val ext = guessExtension(link)
        val downloadUrl = if (needsProxy(downloader, link)) {
            LocalStreamProxy.registerStream(link, fileName = "$safeName.$ext")
        } else {
            link.url
        }

        when (downloader.type) {
            // Handled by DesktopDownloads
            WindowsDownloaderType.Inbuilt -> Unit
            WindowsDownloaderType.Idm -> {
                val exe = downloader.executablePath ?: error("IDMan.exe not found")
                ProcessBuilder(
                    exe,
                    "/d", downloadUrl,
                    "/f", "$safeName.$ext",
                ).start()
            }
            WindowsDownloaderType.Fdm -> {
                val exe = downloader.executablePath ?: error("fdm.exe not found")
                ProcessBuilder(exe, downloadUrl).start()
            }
            WindowsDownloaderType.Custom -> {
                val exe = downloader.executablePath ?: error("Custom downloader .exe not found")
                ProcessBuilder(exe, downloadUrl).start()
            }
            WindowsDownloaderType.Browser -> {
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().browse(URI(link.url))
                } else {
                    ProcessBuilder("cmd", "/c", "start", "", link.url).start()
                }
            }
        }
    }

    private fun guessExtension(link: ExtractorLink): String {
        val path = link.url.substringBefore("?").lowercase()
        return when {
            path.endsWith(".mkv") -> "mkv"
            path.endsWith(".webm") -> "webm"
            path.endsWith(".m3u8") -> "m3u8"
            else -> "mp4"
        }
    }

    private fun findExecutable(binaryName: String, knownPaths: List<String>): String? {
        for (path in knownPaths) {
            val file = File(path)
            if (file.isFile) return file.absolutePath
        }
        val pathEnv = System.getenv("PATH") ?: return null
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            val candidate = File(dir, binaryName)
            if (candidate.isFile) return candidate.absolutePath
        }
        return null
    }
}
