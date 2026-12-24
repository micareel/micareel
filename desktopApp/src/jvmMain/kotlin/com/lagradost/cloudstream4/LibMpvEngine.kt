package com.lagradost.cloudstream4

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.StringArray
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class MpvTrack(
    val id: Int,
    val type: String, // "audio" or "sub"
    val title: String,
    val lang: String?,
    val selected: Boolean,
    /** Set for subtitles that were added from a separate file */
    val externalUrl: String? = null,
) {
    fun displayName(): String {
        val parts = listOfNotNull(
            title.takeIf { it.isNotBlank() },
            lang?.takeIf { it.isNotBlank() && !title.contains(it, ignoreCase = true) }?.uppercase(),
        )
        return if (parts.isNotEmpty()) parts.joinToString(" • ") else "Track $id"
    }
}

internal interface LibMpvNative : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    fun mpv_command(ctx: Pointer, args: StringArray): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: StringArray): Int
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer?
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_error_string(error: Int): String?

    companion object {
        const val MPV_FORMAT_NONE = 0
        const val MPV_FORMAT_STRING = 1
        const val MPV_FORMAT_FLAG = 3
        const val MPV_FORMAT_INT64 = 4
        const val MPV_FORMAT_DOUBLE = 5

        const val MPV_EVENT_NONE = 0
        const val MPV_EVENT_SHUTDOWN = 1
        const val MPV_EVENT_START_FILE = 6
        const val MPV_EVENT_END_FILE = 7
        const val MPV_EVENT_FILE_LOADED = 8
        const val MPV_EVENT_PAUSE = 12
        const val MPV_EVENT_UNPAUSE = 13
        const val MPV_EVENT_PLAYBACK_RESTART = 21

        const val MPV_END_FILE_REASON_EOF = 0
        const val MPV_END_FILE_REASON_ERROR = 4
    }
}

@Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
internal class MpvEventStruct(pointer: Pointer) : Structure(pointer) {
    @JvmField var event_id: Int = 0
    @JvmField var error: Int = 0
    @JvmField var reply_userdata: Long = 0L
    @JvmField var data: Pointer? = null

    init {
        read()
    }
}

internal object MpvNativeLoader {
    @Volatile
    private var loadedNative: LibMpvNative? = null

    @Volatile
    var lastError: String? = null
        private set

    private val json = Json { ignoreUnknownKeys = true }

    private val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private val isMacOs: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    fun findExistingDll(): File? {
        val userDir = System.getProperty("user.dir").orEmpty()
        val localAppData = System.getenv("LOCALAPPDATA").orEmpty()
        val composeResDir = System.getProperty("compose.application.resources.dir").orEmpty()
        val candidateDirs = listOfNotNull(
            composeResDir.takeIf { it.isNotBlank() }?.let { File(it, "mpv") },
            composeResDir.takeIf { it.isNotBlank() }?.let { File(it) },
            userDir.takeIf { it.isNotBlank() }?.let { File(it, "mpv") },
            userDir.takeIf { it.isNotBlank() }?.let { File(it, "app/mpv") },
            userDir.takeIf { it.isNotBlank() }?.let { File(it, "desktopApp/build/mpv-runtime") },
            localAppData.takeIf { it.isNotBlank() }?.let { File(it, "MicaReel/mpv") },
            File(DesktopRepositoryManager.defaultDataDir(), "mpv"),
            if (isMacOs) File("/opt/homebrew/lib") else null,
            if (isMacOs) File("/usr/local/lib") else null,
        )
        val libNames = when {
            isWindows -> listOf("libmpv-2.dll", "mpv-2.dll")
            isMacOs -> listOf("libmpv.2.dylib", "libmpv.dylib", "libmpv.1.dylib")
            else -> listOf("libmpv.so.2", "libmpv.so")
        }
        for (dir in candidateDirs) {
            for (name in libNames) {
                val f = File(dir, name)
                if (f.isFile && f.length() > 100_000L) {
                    return f
                }
            }
        }
        return null
    }

    private interface WinKernel32 : StdCallLibrary {
        fun SetDllDirectoryW(lpPathName: WString): Boolean
    }

    private fun loadDllFile(dllFile: File): LibMpvNative {
        val parent = dllFile.parentFile
        if (isWindows) {
            runCatching {
                val k32 = Native.load("kernel32", WinKernel32::class.java, W32APIOptions.DEFAULT_OPTIONS)
                k32.SetDllDirectoryW(WString(parent.absolutePath))
            }
        }
        NativeLibrary.addSearchPath(dllFile.nameWithoutExtension, parent.absolutePath)
        return Native.load(dllFile.absolutePath, LibMpvNative::class.java)
    }

    @Synchronized
    fun ensureLoaded(onStatus: (String) -> Unit = {}): LibMpvNative? {
        loadedNative?.let { return it }
        lastError = null

        val existing = findExistingDll()
        if (existing != null) {
            return runCatching {
                loadDllFile(existing).also { loadedNative = it }
            }.onFailure { err ->
                lastError = "Failed to load ${existing.name}: ${err.message ?: err.javaClass.simpleName}"
            }.getOrNull()
        }

        if (!isWindows) {
            lastError = if (isMacOs) {
                "libmpv not found. Install mpv via Homebrew: brew install mpv"
            } else {
                "libmpv not found. Please install libmpv using your package manager."
            }
            return null
        }

        // Auto-fetch official Windows libmpv-2.dll once into AppData/MicaReel/mpv
        val targetDir = File(DesktopRepositoryManager.defaultDataDir(), "mpv").apply { mkdirs() }
        val targetDll = File(targetDir, "libmpv-2.dll")

        return runCatching {
            onStatus("Fetching built-in native video engine (first-time setup)...")
            downloadAndExtractLibMpv(targetDir, targetDll, onStatus)
            val resolvedDll = listOf(targetDll, File(targetDir, "mpv-2.dll"))
                .firstOrNull { it.isFile && it.length() > 1_000_000L }
                ?: error("libmpv-2.dll was not found in extracted archive")
            loadDllFile(resolvedDll).also { loadedNative = it }
        }.onFailure { err ->
            lastError = err.message ?: err.javaClass.simpleName
        }.getOrNull()
    }

    private fun downloadAndExtractLibMpv(targetDir: File, targetDll: File, onStatus: (String) -> Unit) {
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        val releaseUrls = listOf(
            "https://api.github.com/repos/zhongfly/mpv-winbuild/releases/latest",
            "https://api.github.com/repos/mpv-player/mpv/releases/latest",
        )

        var assetUrl: String? = null
        for (apiUrl in releaseUrls) {
            runCatching {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MicaReel-Desktop")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching
                    val body = resp.body.string()
                    val root = json.parseToJsonElement(body).jsonObject
                    val assets = root["assets"]?.jsonArray ?: return@runCatching
                    val namesAndUrls = assets.mapNotNull { el ->
                        val obj = el.jsonObject
                        val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                        val url = obj["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                        name to url
                    }
                    // Prefer standard x86_64 build (compatible with all 64-bit CPUs), fallback to v3
                    assetUrl = namesAndUrls.firstOrNull { (name, _) ->
                        name.startsWith("mpv-dev-x86_64-") &&
                            !name.contains("-v3-") &&
                            name.endsWith(".7z", ignoreCase = true)
                    }?.second
                        ?: namesAndUrls.firstOrNull { (name, _) ->
                            name.startsWith("mpv-dev-x86_64") && name.endsWith(".7z", ignoreCase = true)
                        }?.second
                        ?: namesAndUrls.firstOrNull { (name, _) ->
                            name.contains("libmpv", ignoreCase = true) &&
                                name.contains("x86_64", ignoreCase = true) &&
                                name.endsWith(".7z", ignoreCase = true)
                        }?.second
                }
            }
            if (assetUrl != null) break
        }

        val downloadUrl = assetUrl ?: error("Unable to locate Windows libmpv release asset")
        val temp7z = File(targetDll.parentFile, "libmpv-download.7z")
        try {
            val req = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "MicaReel-Desktop")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed (${resp.code})")
                val totalBytes = resp.body.contentLength()
                var downloaded = 0L
                var lastPct = -1
                resp.body.byteStream().use { input ->
                    FileOutputStream(temp7z).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            out.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onStatus("Downloading native video engine... $pct%")
                                }
                            }
                        }
                    }
                }
            }

            onStatus("Extracting native video engine...")
            RandomAccessFile(temp7z, "r").use { raf ->
                SevenZip.openInArchive(null, RandomAccessFileInStream(raf)).use { inArchive ->
                    val simple = inArchive.simpleInterface
                    for (item in simple.archiveItems) {
                        if (item.isFolder) continue
                        val rawPath = item.path?.replace('\\', '/') ?: continue
                        val fileName = rawPath.substringAfterLast('/')
                        val itemSize = item.size ?: 0L
                        if (fileName.endsWith(".dll", ignoreCase = true) && itemSize > 0L) {
                            val destFile = File(targetDir, fileName)
                            val tmpFile = File(targetDir, "$fileName.tmp")
                            FileOutputStream(tmpFile).use { fos ->
                                val result = item.extractSlow(ISequentialOutStream { data ->
                                    fos.write(data)
                                    data.size
                                })
                                if (result != ExtractOperationResult.OK) {
                                    error("7z extract failed for $fileName: $result")
                                }
                            }
                            if (destFile.exists()) destFile.delete()
                            tmpFile.renameTo(destFile)
                        }
                    }
                }
            }
        } finally {
            temp7z.delete()
        }
    }
}

internal class MpvPlayerController private constructor(
    private val api: LibMpvNative,
    private val handle: Pointer,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val released = AtomicBoolean(false)

    var onFileLoaded: () -> Unit = {}
    var onPlayingChanged: (Boolean) -> Unit = {}
    var onBufferingChanged: (Boolean) -> Unit = {}
    var onEndReached: () -> Unit = {}
    var onError: (String) -> Unit = {}

    private var eventThread: Thread? = null
    @Volatile
    private var pendingSubtitleUrl: String? = null

    fun attachWindow(hwnd: Long) {
        if (released.get() || hwnd == 0L) return
        setInt64Option("wid", hwnd)
    }

    private var initialized = false

    /** Safe to call again: switching sources during startup must not initialize libmpv twice. */
    @Synchronized
    fun initialize(cacheMs: Int): Boolean {
        if (released.get()) return false
        if (initialized) return true
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val isWin = osName.contains("win")
        val isMac = osName.contains("mac")
        api.mpv_set_option_string(handle, "vo", "gpu")
        if (isWin) {
            api.mpv_set_option_string(handle, "gpu-api", "d3d11")
            api.mpv_set_option_string(handle, "hwdec", "d3d11va,nvdec,dxva2,auto-safe")
            api.mpv_set_option_string(handle, "d3d11-sync-interval", "1")
        } else if (isMac) {
            api.mpv_set_option_string(handle, "hwdec", "videotoolbox,auto-safe")
        } else {
            api.mpv_set_option_string(handle, "hwdec", "auto-safe")
        }
        api.mpv_set_option_string(handle, "gpu-shader-cache", "yes")
        api.mpv_set_option_string(handle, "hwdec-codecs", "all")
        api.mpv_set_option_string(handle, "vd-lavc-threads", "0")
        api.mpv_set_option_string(handle, "scale", "bilinear")
        api.mpv_set_option_string(handle, "cscale", "bilinear")
        api.mpv_set_option_string(handle, "dscale", "mitchell")
        api.mpv_set_option_string(handle, "deband", "no")
        api.mpv_set_option_string(handle, "video-sync", "audio")
        api.mpv_set_option_string(handle, "swapchain-depth", "4")
        api.mpv_set_option_string(handle, "framedrop", "vo")
        api.mpv_set_option_string(handle, "keep-open", "yes")
        // Downloads keep other languages in files next to the video
        api.mpv_set_option_string(handle, "audio-file-auto", "fuzzy")
        api.mpv_set_option_string(handle, "sub-auto", "no")
        api.mpv_set_option_string(handle, "osc", "no")
        api.mpv_set_option_string(handle, "osd-level", "1")
        api.mpv_set_option_string(handle, "osd-on-seek", "no")
        api.mpv_set_option_string(handle, "osd-font-size", "26")
        api.mpv_set_option_string(handle, "input-default-bindings", "no")
        api.mpv_set_option_string(handle, "input-vo-keyboard", "no")
        api.mpv_set_option_string(handle, "input-cursor", "no")
        api.mpv_set_option_string(handle, "cursor-autohide", "2500")
        api.mpv_set_option_string(handle, "cursor-autohide-fs-only", "no")
        api.mpv_set_option_string(handle, "ytdl", "no")
        api.mpv_set_option_string(handle, "cache", "yes")
        val cacheSecs = (cacheMs / 1000.0).coerceAtLeast(60.0)
        api.mpv_set_option_string(handle, "cache-secs", cacheSecs.toString())
        api.mpv_set_option_string(handle, "demuxer-readahead-secs", "60")
        api.mpv_set_option_string(handle, "cache-pause-wait", "1")
        api.mpv_set_option_string(handle, "stream-buffer-size", "32MiB")
        api.mpv_set_option_string(handle, "hr-seek", "default")
        api.mpv_set_option_string(handle, "demuxer-max-bytes", "512MiB")
        api.mpv_set_option_string(handle, "demuxer-max-back-bytes", "128MiB")
        api.mpv_set_option_string(handle, "user-agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")

        val rc = api.mpv_initialize(handle)
        if (rc < 0) return false

        initialized = true
        startEventLoop()
        return true
    }

    private fun startEventLoop() {
        eventThread = thread(isDaemon = true, name = "MpvEventLoop") {
            while (!released.get()) {
                val ptr = api.mpv_wait_event(handle, 0.25) ?: continue
                val ev = MpvEventStruct(ptr)
                when (ev.event_id) {
                    LibMpvNative.MPV_EVENT_SHUTDOWN -> break
                    LibMpvNative.MPV_EVENT_START_FILE -> {
                        onBufferingChanged(true)
                    }
                    LibMpvNative.MPV_EVENT_FILE_LOADED -> {
                        onBufferingChanged(false)
                        onPlayingChanged(true)
                        val pendingSub = pendingSubtitleUrl
                        pendingSubtitleUrl = null
                        if (!pendingSub.isNullOrBlank()) {
                            command("sub-add", pendingSub, "select")
                        }
                        onFileLoaded()
                    }
                    LibMpvNative.MPV_EVENT_PAUSE -> {
                        onPlayingChanged(false)
                    }
                    LibMpvNative.MPV_EVENT_UNPAUSE,
                    LibMpvNative.MPV_EVENT_PLAYBACK_RESTART -> {
                        onBufferingChanged(false)
                        onPlayingChanged(true)
                    }
                    LibMpvNative.MPV_EVENT_END_FILE -> {
                        val reason = ev.data?.getInt(0) ?: -1
                        onPlayingChanged(false)
                        onBufferingChanged(false)
                        when (reason) {
                            LibMpvNative.MPV_END_FILE_REASON_EOF -> onEndReached()
                            LibMpvNative.MPV_END_FILE_REASON_ERROR -> {
                                val errCode = ev.data?.getInt(4) ?: ev.error
                                val msg = api.mpv_error_string(errCode) ?: "Playback error"
                                onError(msg)
                            }
                        }
                    }
                }
            }
        }
    }

    fun play(
        url: String,
        referer: String = "",
        headers: Map<String, String> = emptyMap(),
        startSeconds: Long = 0L,
        subtitleUrl: String? = null,
    ) {
        if (released.get()) return
        val ua = headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        if (!ua.isNullOrBlank()) {
            setStringProperty("user-agent", ua)
        }
        // Also when blank, otherwise the referer of the previous source would be sent
        setStringProperty("referrer", referer)
        val extraHeaders = headers.entries
            .filter { !it.key.equals("user-agent", ignoreCase = true) && !it.key.equals("referer", ignoreCase = true) }
            .map { "${it.key}: ${it.value}" }
        if (extraHeaders.isNotEmpty()) {
            setStringProperty("http-header-fields", extraHeaders.joinToString(","))
        } else {
            setStringProperty("http-header-fields", "")
        }

        if (startSeconds > 5L) {
            setStringProperty("start", startSeconds.toString())
        } else {
            setStringProperty("start", "none")
        }

        pendingSubtitleUrl = subtitleUrl?.takeIf { it.isNotBlank() }
        setFlagProperty("pause", false)
        command("loadfile", url, "replace")
    }

    fun stop() {
        if (released.get()) return
        command("stop")
    }

    fun setPaused(paused: Boolean) {
        if (released.get()) return
        if (!paused && isEofReached()) {
            val pos = getTimeMs()
            val dur = getDurationMs()
            val target = if (dur > 5_000L && pos >= dur - 2_000L) 0L else (pos - 500L).coerceAtLeast(0L)
            seekToMs(target)
        }
        setFlagProperty("pause", paused)
    }

    fun togglePause() {
        if (released.get()) return
        command("cycle", "pause")
    }

    fun isPaused(): Boolean = getFlagProperty("pause") ?: false

    fun isBuffering(): Boolean = getFlagProperty("paused-for-cache") ?: false

    fun isEofReached(): Boolean = getFlagProperty("eof-reached") ?: false

    fun getTimeMs(): Long = ((getDoubleProperty("time-pos") ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)

    fun getDurationMs(): Long = ((getDoubleProperty("duration") ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)

    fun seekToMs(ms: Long) {
        if (released.get()) return
        val secs = (ms.coerceAtLeast(0L) / 1000.0).toString()
        command("seek", secs, "absolute")
    }

    fun setVolume(vol: Int) {
        if (released.get()) return
        setDoubleProperty("volume", vol.coerceIn(0, 100).toDouble())
    }

    fun setSpeed(rate: Float) {
        if (released.get()) return
        setDoubleProperty("speed", rate.toDouble())
    }

    fun setAspectRatio(ratio: String?) {
        if (released.get()) return
        setStringProperty("video-aspect-override", ratio ?: "-1")
    }

    fun setAudioTrack(id: Int) {
        if (released.get()) return
        if (id <= 0) {
            setStringProperty("aid", "no")
        } else {
            setInt64Property("aid", id.toLong())
        }
    }

    fun setSubtitleTrack(id: Int) {
        if (released.get()) return
        setStringProperty("sid", if (id <= 0) "no" else id.toString())
    }

    fun addExternalSubtitle(pathOrUrl: String) {
        if (released.get()) return
        @Suppress("UNCHECKED_CAST")
        val terminated = arrayOfNulls<String>(4).apply {
            this[0] = "sub-add"
            this[1] = pathOrUrl
            this[2] = "select"
        } as Array<String>
        api.mpv_command_async(handle, 0L, StringArray(terminated))
    }

    fun setSubtitleDelaySeconds(seconds: Double) {
        if (released.get()) return
        setDoubleProperty("sub-delay", seconds)
    }

    fun showOsdText(text: String, durationMs: Int = 1400) {
        if (released.get()) return
        command("show-text", text, durationMs.toString())
    }

    fun takeSnapshot(outputPath: String): Boolean {
        if (released.get()) return false
        return command("screenshot-to-file", outputPath, "subtitles") >= 0
    }

    fun getTracks(): List<MpvTrack> {
        if (released.get()) return emptyList()
        val raw = getStringProperty("track-list") ?: return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                val type = obj["type"]?.jsonPrimitive?.content ?: return@mapNotNull null
                if (type != "audio" && type != "sub") return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.content.orEmpty()
                val lang = obj["lang"]?.jsonPrimitive?.content
                val selected = obj["selected"]?.jsonPrimitive?.booleanOrNull ?: false
                MpvTrack(id = id, type = type, title = title, lang = lang, selected = selected, externalUrl = obj["external-filename"]?.jsonPrimitive?.content)
            }
        }.getOrDefault(emptyList())
    }

    fun getChapters(): List<VideoChapter> {
        if (released.get()) return emptyList()
        val raw = getStringProperty("chapter-list") ?: return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
                val seconds = el.jsonObject["time"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                VideoChapter(el.jsonObject["title"]?.jsonPrimitive?.content.orEmpty(), (seconds * 1000.0).toLong())
            }
        }.getOrDefault(emptyList())
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { api.mpv_wakeup(handle) }
        runCatching { eventThread?.join(500) }
        runCatching { api.mpv_terminate_destroy(handle) }
    }

    private fun command(vararg args: String): Int {
        @Suppress("UNCHECKED_CAST")
        val terminated = arrayOfNulls<String>(args.size + 1).apply {
            args.copyInto(this)
        } as Array<String>
        return api.mpv_command(handle, StringArray(terminated))
    }

    private fun setStringProperty(name: String, value: String): Int =
        api.mpv_set_property_string(handle, name, value)

    private fun setFlagProperty(name: String, value: Boolean): Int {
        val mem = Memory(4).apply { setInt(0, if (value) 1 else 0) }
        return api.mpv_set_property(handle, name, LibMpvNative.MPV_FORMAT_FLAG, mem)
    }

    private fun setInt64Option(name: String, value: Long): Int {
        val mem = Memory(8).apply { setLong(0, value) }
        return api.mpv_set_option(handle, name, LibMpvNative.MPV_FORMAT_INT64, mem)
    }

    private fun setInt64Property(name: String, value: Long): Int {
        val mem = Memory(8).apply { setLong(0, value) }
        return api.mpv_set_property(handle, name, LibMpvNative.MPV_FORMAT_INT64, mem)
    }

    private fun setDoubleProperty(name: String, value: Double): Int {
        val mem = Memory(8).apply { setDouble(0, value) }
        return api.mpv_set_property(handle, name, LibMpvNative.MPV_FORMAT_DOUBLE, mem)
    }

    private fun getFlagProperty(name: String): Boolean? {
        val mem = Memory(4)
        val rc = api.mpv_get_property(handle, name, LibMpvNative.MPV_FORMAT_FLAG, mem)
        return if (rc >= 0) mem.getInt(0) != 0 else null
    }

    private fun getDoubleProperty(name: String): Double? {
        val mem = Memory(8)
        val rc = api.mpv_get_property(handle, name, LibMpvNative.MPV_FORMAT_DOUBLE, mem)
        return if (rc >= 0) mem.getDouble(0) else null
    }

    private fun getStringProperty(name: String): String? {
        val ptr = api.mpv_get_property_string(handle, name) ?: return null
        return try {
            ptr.getString(0)
        } finally {
            api.mpv_free(ptr)
        }
    }

    companion object {
        fun create(api: LibMpvNative): MpvPlayerController? {
            val handle = api.mpv_create() ?: return null
            return MpvPlayerController(api, handle)
        }
    }
}
