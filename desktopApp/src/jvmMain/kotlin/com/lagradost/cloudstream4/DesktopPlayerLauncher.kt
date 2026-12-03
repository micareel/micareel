package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import java.awt.Desktop
import java.io.File
import java.net.URI

enum class WindowsVideoPlayer(val displayName: String) {
    Inbuilt("Inbuilt Player"),
    Mpv("mpv"),
    Vlc("VLC (External)"),
    SystemDefault("Browser / Default"),
}

data class DetectedPlayer(
    val type: WindowsVideoPlayer,
    val executablePath: String?,
)

/**
 * Auto-detects installed Windows video players (mpv, VLC) and launches streams
 * with HTTP headers, Referer, and optional subtitle URLs.
 */
object DesktopPlayerLauncher {

    fun detectAvailablePlayers(): List<DetectedPlayer> {
        val detected = mutableListOf(
            DetectedPlayer(WindowsVideoPlayer.Inbuilt, null),
        )
        findExecutable("mpv.exe", listOf(
            "C:\\Program Files\\mpv\\mpv.exe",
            "C:\\Program Files (x86)\\mpv\\mpv.exe",
            "${System.getenv("LOCALAPPDATA")}\\Programs\\mpv\\mpv.exe",
            "${System.getenv("USERPROFILE")}\\scoop\\apps\\mpv\\current\\mpv.exe",
        ))?.let { detected.add(DetectedPlayer(WindowsVideoPlayer.Mpv, it)) }

        findExecutable("vlc.exe", listOf(
            "C:\\Program Files\\VideoLAN\\VLC\\vlc.exe",
            "C:\\Program Files (x86)\\VideoLAN\\VLC\\vlc.exe",
            "${System.getenv("USERPROFILE")}\\scoop\\apps\\vlc\\current\\vlc.exe",
        ))?.let { detected.add(DetectedPlayer(WindowsVideoPlayer.Vlc, it)) }

        detected.add(DetectedPlayer(WindowsVideoPlayer.SystemDefault, null))
        return detected
    }

    fun launch(
        player: DetectedPlayer,
        link: ExtractorLink,
        title: String,
        subtitle: SubtitleFile? = null,
    ): Result<Unit> = runCatching {
        when (player.type) {
            WindowsVideoPlayer.Inbuilt -> Unit
            WindowsVideoPlayer.Mpv -> {
                val exe = player.executablePath ?: error("mpv.exe not found")
                val args = mutableListOf(exe, link.url, "--force-media-title=$title")
                if (link.referer.isNotBlank()) {
                    args.add("--referrer=${link.referer}")
                }
                val userAgent = link.headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
                if (!userAgent.isNullOrBlank()) {
                    args.add("--user-agent=$userAgent")
                }
                val extraHeaders = link.headers.entries
                    .filterNot { it.key.equals("user-agent", ignoreCase = true) }
                    .map { "${it.key}: ${it.value}" }
                if (extraHeaders.isNotEmpty()) {
                    args.add("--http-header-fields=${extraHeaders.joinToString(",")}")
                }
                if (subtitle != null && subtitle.url.isNotBlank()) {
                    args.add("--sub-file=${subtitle.url}")
                }
                ProcessBuilder(args).start()
            }
            WindowsVideoPlayer.Vlc -> {
                val exe = player.executablePath ?: error("vlc.exe not found")
                val streamUrl = if (link.isM3u8 || link.isDash) {
                    link.url
                } else {
                    LocalStreamProxy.registerStream(link)
                }
                val args = mutableListOf(exe, streamUrl, "--meta-title=$title")
                if (streamUrl == link.url) {
                    if (link.referer.isNotBlank()) {
                        args.add("--http-referrer=${link.referer}")
                    }
                    val userAgent = link.headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
                    if (!userAgent.isNullOrBlank()) {
                        args.add("--http-user-agent=$userAgent")
                    }
                }
                if (subtitle != null && subtitle.url.isNotBlank()) {
                    args.add("--sub-file=${subtitle.url}")
                }
                ProcessBuilder(args).start()
            }
            WindowsVideoPlayer.SystemDefault -> {
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().browse(URI(link.url))
                } else {
                    ProcessBuilder("cmd", "/c", "start", "", link.url).start()
                }
            }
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
