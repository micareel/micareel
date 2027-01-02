package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
enum class DesktopDownloadStatus {
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
}

@Serializable
data class DesktopDownloadItem(
    val id: String,
    val mediaType: String, // "movie" or "series"
    val seriesTitle: String,
    val seriesUrl: String,
    val title: String,
    val episodeIndex: Int = -1,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val posterUrl: String? = null,
    val sourceId: String = "",
    val sourceDisplayName: String = "",
    val episodeData: String = "",
    val streamUrl: String = "",
    val streamName: String = "",
    val quality: Int = 0,
    val referer: String = "",
    val headersJson: String = "{}",
    val localPath: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val segmentDone: Int = 0,
    val segmentTotal: Int = 0,
    val status: DesktopDownloadStatus = DesktopDownloadStatus.Queued,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float
        get() = if (status == DesktopDownloadStatus.Completed) {
            1f
        } else if (segmentTotal > 0) {
            (segmentDone.toFloat() / segmentTotal.toFloat()).coerceIn(0f, 1f)
        } else if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

object DesktopOfflineDownloadManager {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, okhttp3.Call>()
    private val activeTokens = ConcurrentHashMap<String, Long>()
    private val tokenGen = java.util.concurrent.atomic.AtomicLong(0L)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val indexFile: File
        get() = File(DesktopRepositoryManager.defaultDataDir().apply { mkdirs() }, "downloads_index.json")

    val downloadsDir: File
        get() {
            val userDownloads = File(System.getProperty("user.home"), "Downloads")
            val dir = if (userDownloads.exists() || userDownloads.mkdirs()) {
                File(userDownloads, "MicaReel")
            } else {
                File(DesktopRepositoryManager.defaultDataDir(), "Downloads")
            }
            return dir.apply { mkdirs() }
        }

    private val _downloads = MutableStateFlow(loadIndex())
    val downloads: StateFlow<List<DesktopDownloadItem>> = _downloads.asStateFlow()

    private fun loadIndex(): List<DesktopDownloadItem> {
        return runCatching {
            if (!indexFile.exists()) return emptyList()
            val list = json.decodeFromString<List<DesktopDownloadItem>>(indexFile.readText())
            list.map { item ->
                if (item.status == DesktopDownloadStatus.Downloading || item.status == DesktopDownloadStatus.Queued) {
                    item.copy(
                        status = DesktopDownloadStatus.Paused,
                        errorMessage = "Paused — click Resume to continue",
                    )
                } else {
                    item
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveIndex(list: List<DesktopDownloadItem>) {
        runCatching {
            indexFile.writeText(json.encodeToString(list))
        }
    }

    private fun updateItem(id: String, transform: (DesktopDownloadItem) -> DesktopDownloadItem) {
        val next = _downloads.value.map { if (it.id == id) transform(it) else it }
        _downloads.value = next
        saveIndex(next)
    }

    fun makeId(seriesUrl: String, episodeIndex: Int): String =
        "${seriesUrl.hashCode()}_$episodeIndex"

    fun getItem(seriesUrl: String, episodeIndex: Int = -1): DesktopDownloadItem? =
        _downloads.value.firstOrNull { it.id == makeId(seriesUrl, episodeIndex) }

    fun isCompleted(seriesUrl: String, episodeIndex: Int = -1): Boolean {
        val item = getItem(seriesUrl, episodeIndex) ?: return false
        return item.status == DesktopDownloadStatus.Completed &&
            item.localPath.isNotBlank() &&
            File(item.localPath).exists()
    }

    private val maxConcurrentPref by lazy {
        FilePreferenceStore().getInt("desktop_max_concurrent_downloads", 1)
    }

    fun launchExtraction(block: suspend () -> Unit) {
        scope.launch {
            runCatching { block() }
        }
    }

    fun getMaxConcurrent(): Int = maxConcurrentPref.get().coerceIn(1, 3)

    fun setMaxConcurrent(value: Int) {
        maxConcurrentPref.set(value.coerceIn(1, 3))
        dispatchQueue()
    }

    @Synchronized
    private fun dispatchQueue() {
        val limit = getMaxConcurrent()
        while (activeJobs.size < limit) {
            val next = _downloads.value
                .filter {
                    it.status == DesktopDownloadStatus.Queued &&
                        it.streamUrl.isNotBlank() &&
                        !activeJobs.containsKey(it.id)
                }
                .minByOrNull { it.createdAtMs }
                ?: break
            val targetFile = File(next.localPath.ifBlank {
                File(downloadsDir, "${next.id.hashCode().toUInt()}.mp4").absolutePath
            })
            startDownloadJob(next, targetFile)
        }
    }

    fun enqueue(item: DesktopDownloadItem) {
        val safeFileName = "${item.seriesTitle}_${item.title}"
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .take(64)
            .plus("_${item.id.hashCode().toUInt()}.mp4")
        val targetFile = File(downloadsDir, safeFileName)
        val entry = item.copy(
            localPath = targetFile.absolutePath,
            downloadedBytes = 0L,
            totalBytes = 0L,
            status = DesktopDownloadStatus.Queued,
            errorMessage = null,
            createdAtMs = System.currentTimeMillis(),
        )
        val current = _downloads.value.filterNot { it.id == entry.id }
        val updated = listOf(entry) + current
        _downloads.value = updated
        saveIndex(updated)
        dispatchQueue()
    }

    fun retryWithLink(itemId: String, link: ExtractorLink) {
        activeCalls.remove(itemId)?.cancel()
        activeJobs.remove(itemId)?.cancel()
        activeTokens[itemId] = tokenGen.incrementAndGet()
        val existing = _downloads.value.firstOrNull { it.id == itemId } ?: return
        val headersJson = runCatching { Json.encodeToString(link.headers) }.getOrDefault("{}")
        val targetFile = File(existing.localPath.ifBlank {
            File(downloadsDir, "${existing.id.hashCode().toUInt()}.mp4").absolutePath
        })
        if (targetFile.exists()) targetFile.delete()
        val updated = existing.copy(
            streamUrl = link.url,
            streamName = link.name.ifBlank { link.source },
            quality = link.quality,
            referer = link.referer,
            headersJson = headersJson,
            localPath = targetFile.absolutePath,
            downloadedBytes = 0L,
            totalBytes = 0L,
            segmentDone = 0,
            segmentTotal = 0,
            status = DesktopDownloadStatus.Queued,
            errorMessage = null,
        )
        updateItem(itemId) { updated }
        dispatchQueue()
    }

    fun pause(itemId: String) {
        activeCalls.remove(itemId)?.cancel()
        activeJobs.remove(itemId)?.cancel()
        activeTokens[itemId] = tokenGen.incrementAndGet()
        updateItem(itemId) {
            if (it.status == DesktopDownloadStatus.Downloading || it.status == DesktopDownloadStatus.Queued) {
                it.copy(status = DesktopDownloadStatus.Paused, speedBytesPerSec = 0L)
            } else {
                it
            }
        }
        dispatchQueue()
    }

    fun resume(itemId: String) {
        val existing = _downloads.value.firstOrNull { it.id == itemId } ?: return
        if (existing.streamUrl.isBlank()) return
        updateItem(itemId) {
            it.copy(status = DesktopDownloadStatus.Queued, errorMessage = null, speedBytesPerSec = 0L)
        }
        dispatchQueue()
    }

    fun remove(itemId: String) {
        activeCalls.remove(itemId)?.cancel()
        activeJobs.remove(itemId)?.cancel()
        activeTokens.remove(itemId)
        val existing = _downloads.value.firstOrNull { it.id == itemId }
        if (existing != null && existing.localPath.isNotBlank()) {
            runCatching { File(existing.localPath).delete() }
        }
        val next = _downloads.value.filterNot { it.id == itemId }
        _downloads.value = next
        saveIndex(next)
        dispatchQueue()
    }

    fun removeSeriesFolder(seriesUrl: String) {
        _downloads.value.filter { it.seriesUrl == seriesUrl }.forEach { remove(it.id) }
    }

    private fun startDownloadJob(entry: DesktopDownloadItem, targetFile: File) {
        activeCalls.remove(entry.id)?.cancel()
        activeJobs.remove(entry.id)?.cancel()
        val myToken = tokenGen.incrementAndGet()
        activeTokens[entry.id] = myToken
        fun updateIfCurrent(transform: (DesktopDownloadItem) -> DesktopDownloadItem) {
            if (activeTokens[entry.id] == myToken) {
                updateItem(entry.id, transform)
            }
        }
        val job = scope.launch {
            if (entry.streamUrl.isBlank()) {
                updateIfCurrent {
                    it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "Empty stream URL — click Switch Source")
                }
                return@launch
            }
            if (entry.streamUrl.contains(".mpd", ignoreCase = true)) {
                updateIfCurrent {
                    it.copy(
                        status = DesktopDownloadStatus.Failed,
                        errorMessage = "DASH (.mpd) not supported yet — click Switch Source",
                    )
                }
                return@launch
            }
            updateIfCurrent { it.copy(status = DesktopDownloadStatus.Downloading, errorMessage = null) }
            val headers = runCatching {
                json.decodeFromString<Map<String, String>>(entry.headersJson)
            }.getOrDefault(emptyMap())
            val resolvedHeaders = buildMap {
                putAll(headers)
                if (entry.referer.isNotBlank()) put("Referer", entry.referer)
                if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    put(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36",
                    )
                }
            }
            try {
                if (entry.streamUrl.contains(".m3u8", ignoreCase = true)) {
                    downloadHlsStream(entry, targetFile, resolvedHeaders)
                    return@launch
                }
                val existingBytes = if (targetFile.exists()) targetFile.length().coerceAtLeast(0L) else 0L
                val isResumeAttempt = existingBytes > 0L && entry.totalBytes > 0L && existingBytes < entry.totalBytes
                val reqBuilder = Request.Builder().url(entry.streamUrl)
                if (isResumeAttempt) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }
                resolvedHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
                val call = httpClient.newCall(reqBuilder.build())
                activeCalls[entry.id] = call
                call.execute().use { resp ->
                    if (activeTokens[entry.id] != myToken) return@launch
                    if (!resp.isSuccessful) {
                        updateIfCurrent {
                            it.copy(
                                status = DesktopDownloadStatus.Failed,
                                errorMessage = "HTTP ${resp.code} — click Resume or Switch Source",
                            )
                        }
                        return@launch
                    }
                    val resumedPartial = isResumeAttempt && resp.code == 206
                    val body = resp.body
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("mpegurl")) {
                        downloadHlsFromPlaylist(entry, targetFile, entry.streamUrl, body.string(), resolvedHeaders)
                        return@launch
                    }
                    if (
                        contentType.contains("text/html") ||
                        contentType.contains("application/json") ||
                        contentType.contains("dash+xml")
                    ) {
                        updateIfCurrent {
                            it.copy(
                                status = DesktopDownloadStatus.Failed,
                                errorMessage = "Server sent $contentType — click Switch Source",
                            )
                        }
                        return@launch
                    }
                    val total = if (resumedPartial) entry.totalBytes else body.contentLength().coerceAtLeast(0L)
                    val acceptRanges = resp.header("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)
                    if (
                        !resumedPartial &&
                        acceptRanges &&
                        total >= 4L * 1024L * 1024L &&
                        !contentType.contains("mpegurl") &&
                        !contentType.contains("text/html")
                    ) {
                        resp.close()
                        val okMulti = downloadDirectMultiPart(
                            entry = entry,
                            targetFile = targetFile,
                            total = total,
                            headers = resolvedHeaders,
                            myToken = myToken,
                            parts = 6,
                        )
                        if (okMulti || activeTokens[entry.id] != myToken) return@launch
                    }
                    var downloaded = if (resumedPartial) existingBytes else 0L
                    var lastReportMs = System.currentTimeMillis()
                    var lastReportBytes = downloaded
                    var headerChecked = resumedPartial
                    body.byteStream().use { input ->
                        FileOutputStream(targetFile, resumedPartial).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            while (activeTokens[entry.id] == myToken) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                if (!headerChecked && read > 0) {
                                    headerChecked = true
                                    val head = String(buffer, 0, minOf(read, 128), Charsets.UTF_8).trimStart()
                                    if (head.startsWith("#EXTM3U", ignoreCase = true)) {
                                        val rest = String(buffer, 0, read, Charsets.UTF_8) +
                                            input.bufferedReader().readText()
                                        downloadHlsFromPlaylist(entry, targetFile, entry.streamUrl, rest, resolvedHeaders)
                                        return@launch
                                    }
                                    if (
                                        head.startsWith("<!DOC", ignoreCase = true) ||
                                        head.startsWith("<html", ignoreCase = true) ||
                                        head.startsWith("{")
                                    ) {
                                        targetFile.delete()
                                        updateIfCurrent {
                                            it.copy(
                                                status = DesktopDownloadStatus.Failed,
                                                errorMessage = "Link returned webpage instead of video — click Switch Source",
                                            )
                                        }
                                        return@launch
                                    }
                                }
                                output.write(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                val elapsed = now - lastReportMs
                                if (elapsed >= 450L) {
                                    val speed = ((downloaded - lastReportBytes) * 1000L / elapsed.coerceAtLeast(1L)).coerceAtLeast(0L)
                                    lastReportMs = now
                                    lastReportBytes = downloaded
                                    updateIfCurrent {
                                        it.copy(
                                            downloadedBytes = downloaded,
                                            totalBytes = total,
                                            speedBytesPerSec = speed,
                                            status = DesktopDownloadStatus.Downloading,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (activeTokens[entry.id] != myToken) return@launch
                    if (downloaded < 512_000L) {
                        targetFile.delete()
                        updateIfCurrent {
                            it.copy(
                                status = DesktopDownloadStatus.Failed,
                                errorMessage = "File too small (${downloaded / 1024} KB) — click Switch Source",
                            )
                        }
                    } else {
                        updateIfCurrent {
                            it.copy(
                                downloadedBytes = downloaded,
                                totalBytes = if (total > 0L) total else downloaded,
                                status = DesktopDownloadStatus.Completed,
                                errorMessage = null,
                            )
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeTokens[entry.id] != myToken) return@launch
                updateIfCurrent {
                    it.copy(
                        status = DesktopDownloadStatus.Failed,
                        speedBytesPerSec = 0L,
                        errorMessage = (e.message ?: "Download failed").take(90),
                    )
                }
            } finally {
                if (activeTokens[entry.id] == myToken) {
                    activeCalls.remove(entry.id)
                    activeJobs.remove(entry.id)
                    dispatchQueue()
                }
            }
        }
        activeJobs[entry.id] = job
    }

    private fun downloadDirectMultiPart(
        entry: DesktopDownloadItem,
        targetFile: File,
        total: Long,
        headers: Map<String, String>,
        myToken: Long,
        parts: Int = 6,
    ): Boolean {
        return runCatching {
            java.io.RandomAccessFile(targetFile, "rw").use { it.setLength(total) }
            val chunkSize = total / parts
            val downloadedAtom = java.util.concurrent.atomic.AtomicLong(0L)
            val lastReportMsAtom = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            val lastReportBytesAtom = java.util.concurrent.atomic.AtomicLong(0L)
            val failed = java.util.concurrent.atomic.AtomicBoolean(false)

            val futures = (0 until parts).map { idx ->
                val start = idx * chunkSize
                val end = if (idx == parts - 1) total - 1 else ((idx + 1) * chunkSize) - 1
                java.util.concurrent.CompletableFuture.runAsync {
                    if (activeTokens[entry.id] != myToken || failed.get()) return@runAsync
                    val reqBuilder = Request.Builder()
                        .url(entry.streamUrl)
                        .header("Range", "bytes=$start-$end")
                    headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                    val call = httpClient.newCall(reqBuilder.build())
                    call.execute().use { r ->
                        if (r.code != 206 && r.code != 200) {
                            failed.set(true)
                            throw IllegalStateException("Range HTTP ${r.code}")
                        }
                        if (r.code == 200 && idx > 0) {
                            failed.set(true)
                            throw IllegalStateException("Server ignored Range")
                        }
                        java.io.RandomAccessFile(targetFile, "rw").use { raf ->
                            raf.seek(start)
                            r.body.byteStream().use { input ->
                                val buf = ByteArray(256 * 1024)
                                var pos = start
                                while (pos <= end && activeTokens[entry.id] == myToken && !failed.get()) {
                                    val toRead = minOf(buf.size.toLong(), (end - pos + 1)).toInt()
                                    val read = input.read(buf, 0, toRead)
                                    if (read == -1) break
                                    raf.write(buf, 0, read)
                                    pos += read
                                    val totalNow = downloadedAtom.addAndGet(read.toLong())
                                    val now = System.currentTimeMillis()
                                    val prevMs = lastReportMsAtom.get()
                                    val elapsed = now - prevMs
                                    if (elapsed >= 450L && lastReportMsAtom.compareAndSet(prevMs, now)) {
                                        val prevBytes = lastReportBytesAtom.getAndSet(totalNow)
                                        val speed = ((totalNow - prevBytes) * 1000L / elapsed.coerceAtLeast(1L)).coerceAtLeast(0L)
                                        if (activeTokens[entry.id] == myToken) {
                                            updateItem(entry.id) {
                                                it.copy(
                                                    downloadedBytes = totalNow,
                                                    totalBytes = total,
                                                    speedBytesPerSec = speed,
                                                    status = DesktopDownloadStatus.Downloading,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            futures.forEach { it.get() }
            if (activeTokens[entry.id] != myToken) return true
            if (failed.get() || downloadedAtom.get() < total - 1024L) {
                return false
            }
            updateItem(entry.id) {
                it.copy(
                    downloadedBytes = total,
                    totalBytes = total,
                    speedBytesPerSec = 0L,
                    status = DesktopDownloadStatus.Completed,
                    errorMessage = null,
                )
            }
            true
        }.getOrElse { false }
    }

    private fun downloadHlsStream(
        entry: DesktopDownloadItem,
        targetFile: File,
        headers: Map<String, String>,
    ) {
        val reqBuilder = Request.Builder().url(entry.streamUrl)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                updateItem(entry.id) {
                    it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "HLS HTTP ${resp.code} — click Switch Source")
                }
                return
            }
            downloadHlsFromPlaylist(entry, targetFile, entry.streamUrl, resp.body.string(), headers)
        }
    }

    private fun downloadHlsFromPlaylist(
        entry: DesktopDownloadItem,
        targetFile: File,
        baseUrl: String,
        playlistText: String,
        headers: Map<String, String>,
    ) {
        fun resolveUrl(base: String, ref: String): String =
            runCatching { java.net.URI(base).resolve(ref.trim()).toString() }.getOrDefault(ref.trim())
        val lines = playlistText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.none { it.startsWith("#EXTM3U", ignoreCase = true) }) {
            updateItem(entry.id) {
                it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "Invalid HLS playlist — click Switch Source")
            }
            return
        }
        val variantIdx = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }
        if (variantIdx >= 0) {
            var bestBw = -1L
            var bestUrl: String? = null
            for (i in lines.indices) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val nextUrl = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }
                    if (nextUrl != null && bw >= bestBw) {
                        bestBw = bw
                        bestUrl = resolveUrl(baseUrl, nextUrl)
                    }
                }
            }
            if (bestUrl == null) {
                updateItem(entry.id) {
                    it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "No HLS quality stream found — click Switch Source")
                }
                return
            }
            val subReq = Request.Builder().url(bestUrl)
            headers.forEach { (k, v) -> subReq.header(k, v) }
            httpClient.newCall(subReq.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    updateItem(entry.id) {
                        it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "HLS variant HTTP ${resp.code}")
                    }
                    return
                }
                downloadHlsFromPlaylist(entry, targetFile, bestUrl, resp.body.string(), headers)
            }
            return
        }

        if (lines.any { it.startsWith("#EXT-X-KEY", ignoreCase = true) && !it.contains("METHOD=NONE", ignoreCase = true) }) {
            updateItem(entry.id) {
                it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "Encrypted HLS stream — click Switch Source")
            }
            return
        }

        val segmentUrls = lines.filter { !it.startsWith("#") }.map { resolveUrl(baseUrl, it) }
        if (segmentUrls.isEmpty()) {
            updateItem(entry.id) {
                it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "Empty HLS segments — click Switch Source")
            }
            return
        }

        val tsFile = File(targetFile.parentFile, targetFile.nameWithoutExtension + ".ts")
        if (targetFile.exists()) targetFile.delete()
        val canResumeHls = tsFile.exists() && entry.segmentDone in 1 until segmentUrls.size
        val startSeg = if (canResumeHls) entry.segmentDone else 0
        var totalDownloaded = if (canResumeHls) tsFile.length().coerceAtLeast(0L) else 0L
        var lastReportMs = System.currentTimeMillis()
        var lastReportBytes = totalDownloaded
        var doneCount = startSeg
        FileOutputStream(tsFile, canResumeHls).use { out ->
            segmentUrls.drop(startSeg).chunked(4).forEach { batch ->
                val futures = batch.map { segUrl ->
                    java.util.concurrent.CompletableFuture.supplyAsync {
                        val segReq = Request.Builder().url(segUrl)
                        headers.forEach { (k, v) -> segReq.header(k, v) }
                        httpClient.newCall(segReq.build()).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                throw IllegalStateException("HLS segment failed (HTTP ${resp.code})")
                            }
                            resp.body.bytes()
                        }
                    }
                }
                futures.forEach { fut ->
                    val bytes = fut.get()
                    out.write(bytes)
                    totalDownloaded += bytes.size
                    doneCount++
                }
                val now = System.currentTimeMillis()
                val elapsed = (now - lastReportMs).coerceAtLeast(1L)
                if (elapsed >= 400L || doneCount == segmentUrls.size) {
                    val speed = ((totalDownloaded - lastReportBytes) * 1000L / elapsed).coerceAtLeast(0L)
                    lastReportMs = now
                    lastReportBytes = totalDownloaded
                    updateItem(entry.id) {
                        it.copy(
                            localPath = tsFile.absolutePath,
                            downloadedBytes = totalDownloaded,
                            totalBytes = 0L,
                            speedBytesPerSec = speed,
                            segmentDone = doneCount,
                            segmentTotal = segmentUrls.size,
                            status = DesktopDownloadStatus.Downloading,
                        )
                    }
                }
            }
        }
        if (totalDownloaded < 512_000L) {
            tsFile.delete()
            updateItem(entry.id) {
                it.copy(status = DesktopDownloadStatus.Failed, errorMessage = "HLS too small (${totalDownloaded / 1024} KB)")
            }
        } else {
            updateItem(entry.id) {
                it.copy(
                    localPath = tsFile.absolutePath,
                    downloadedBytes = totalDownloaded,
                    totalBytes = totalDownloaded,
                    status = DesktopDownloadStatus.Completed,
                    errorMessage = null,
                )
            }
        }
    }
}
