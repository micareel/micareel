package com.lagradost.micareel

import android.content.Context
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
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

@Serializable
enum class OfflineDownloadStatus {
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
}

@Serializable
data class OfflineDownloadItem(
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
    val status: OfflineDownloadStatus = OfflineDownloadStatus.Queued,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float
        get() = if (status == OfflineDownloadStatus.Completed) {
            1f
        } else if (segmentTotal > 0) {
            (segmentDone.toFloat() / segmentTotal.toFloat()).coerceIn(0f, 1f)
        } else if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

class AndroidOfflineDownloadManager(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, okhttp3.Call>()
    private val activeTokens = ConcurrentHashMap<String, Long>()
    private val tokenGen = java.util.concurrent.atomic.AtomicLong(0L)
    private val notifChannelId = "micareel_downloads"

    private fun notifManager(): android.app.NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager

    private fun ensureNotifChannel() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runCatching {
                val nm = notifManager() ?: return
                if (nm.getNotificationChannel(notifChannelId) == null) {
                    val ch = android.app.NotificationChannel(
                        notifChannelId,
                        "Offline Downloads",
                        android.app.NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "Shows progress of offline movie and episode downloads"
                        setShowBadge(false)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
        }
    }

    private fun fmtBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0) else String.format("%.1f MB", mb)
    }

    private fun postDownloadNotification(item: OfflineDownloadItem) {
        runCatching {
            ensureNotifChannel()
            val nm = notifManager() ?: return
            val notifId = item.id.hashCode() and 0x7FFFFFFF
            val builder = androidx.core.app.NotificationCompat.Builder(context, notifChannelId)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(if (item.mediaType == "series") "${item.seriesTitle} • ${item.title}" else item.title)
                .setOnlyAlertOnce(true)
            when (item.status) {
                OfflineDownloadStatus.Downloading -> {
                    val pct = (item.progressFraction * 100).toInt().coerceIn(0, 100)
                    val indeterminate = item.segmentTotal <= 0 && item.totalBytes <= 0L
                    val spd = if (item.speedBytesPerSec > 0L) " • ${fmtBytes(item.speedBytesPerSec)}/s" else ""
                    val text = if (item.segmentTotal > 0) {
                        "$pct% • ${fmtBytes(item.downloadedBytes)} (${item.segmentDone}/${item.segmentTotal} parts)$spd"
                    } else if (item.totalBytes > 0L) {
                        "$pct% • ${fmtBytes(item.downloadedBytes)} / ${fmtBytes(item.totalBytes)}$spd"
                    } else {
                        "Downloading... ${fmtBytes(item.downloadedBytes)}$spd"
                    }
                    builder
                        .setContentText(text)
                        .setProgress(100, pct, indeterminate)
                        .setOngoing(true)
                }
                OfflineDownloadStatus.Completed -> {
                    builder
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentText("Downloaded • ${fmtBytes(item.downloadedBytes)}")
                        .setProgress(0, 0, false)
                        .setOngoing(false)
                        .setAutoCancel(true)
                }
                OfflineDownloadStatus.Failed -> {
                    builder
                        .setSmallIcon(android.R.drawable.stat_notify_error)
                        .setContentText(item.errorMessage ?: "Download failed")
                        .setProgress(0, 0, false)
                        .setOngoing(false)
                        .setAutoCancel(true)
                }
                OfflineDownloadStatus.Paused -> {
                    builder
                        .setContentText("Paused • ${fmtBytes(item.downloadedBytes)}")
                        .setProgress(0, 0, false)
                        .setOngoing(false)
                        .setAutoCancel(true)
                }
                OfflineDownloadStatus.Queued -> return
            }
            nm.notify(notifId, builder.build())
        }
    }

    private fun cancelDownloadNotification(itemId: String) {
        runCatching {
            notifManager()?.cancel(itemId.hashCode() and 0x7FFFFFFF)
        }
    }

    private val indexFile: File
        get() = File(File(context.filesDir, "MicaReel").apply { mkdirs() }, "downloads_index.json")

    private val downloadsDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "MicaReelDownloads").apply { mkdirs() }

    private val _downloads = MutableStateFlow(loadIndex())
    val downloads: StateFlow<List<OfflineDownloadItem>> = _downloads.asStateFlow()

    private fun loadIndex(): List<OfflineDownloadItem> {
        return runCatching {
            if (!indexFile.exists()) return emptyList()
            val list = json.decodeFromString<List<OfflineDownloadItem>>(indexFile.readText())
            // Reset any stuck Downloading items from a killed session to Failed so user can retry/switch source
            list.map { item ->
                if (item.status == OfflineDownloadStatus.Downloading || item.status == OfflineDownloadStatus.Queued) {
                    item.copy(
                        status = OfflineDownloadStatus.Paused,
                        errorMessage = "Paused — tap Resume to continue",
                    )
                } else {
                    item
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveIndex(list: List<OfflineDownloadItem>) {
        runCatching {
            indexFile.writeText(json.encodeToString(list))
        }
    }

    private fun updateItem(id: String, transform: (OfflineDownloadItem) -> OfflineDownloadItem) {
        val next = _downloads.value.map { if (it.id == id) transform(it) else it }
        _downloads.value = next
        saveIndex(next)
        next.firstOrNull { it.id == id }?.let { postDownloadNotification(it) }
    }

    fun makeId(seriesUrl: String, episodeIndex: Int): String =
        "${seriesUrl.hashCode()}_$episodeIndex"

    fun getItem(seriesUrl: String, episodeIndex: Int = -1): OfflineDownloadItem? =
        _downloads.value.firstOrNull { it.id == makeId(seriesUrl, episodeIndex) }

    fun isCompleted(seriesUrl: String, episodeIndex: Int = -1): Boolean {
        val item = getItem(seriesUrl, episodeIndex) ?: return false
        return item.status == OfflineDownloadStatus.Completed &&
            item.localPath.isNotBlank() &&
            File(item.localPath).exists()
    }

    fun launchExtraction(block: suspend () -> Unit) {
        scope.launch {
            runCatching { block() }
        }
    }

    fun getMaxConcurrent(): Int =
        AndroidNetworkConfig.preferences(context).getInt("android_max_concurrent_downloads", 1).coerceIn(1, 3)

    fun setMaxConcurrent(value: Int) {
        AndroidNetworkConfig.preferences(context).edit()
            .putInt("android_max_concurrent_downloads", value.coerceIn(1, 3))
            .apply()
        dispatchQueue()
    }

    @Synchronized
    private fun dispatchQueue() {
        val limit = getMaxConcurrent()
        while (activeJobs.size < limit) {
            val next = _downloads.value
                .filter {
                    it.status == OfflineDownloadStatus.Queued &&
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

    fun enqueue(item: OfflineDownloadItem) {
        val safeFileName = "${item.seriesTitle}_${item.title}"
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .take(64)
            .plus("_${item.id.hashCode().toUInt()}.mp4")
        val targetFile = File(downloadsDir, safeFileName)
        val entry = item.copy(
            localPath = targetFile.absolutePath,
            downloadedBytes = 0L,
            totalBytes = 0L,
            status = OfflineDownloadStatus.Queued,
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
            status = OfflineDownloadStatus.Queued,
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
            if (it.status == OfflineDownloadStatus.Downloading || it.status == OfflineDownloadStatus.Queued) {
                it.copy(status = OfflineDownloadStatus.Paused, speedBytesPerSec = 0L)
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
            it.copy(status = OfflineDownloadStatus.Queued, errorMessage = null, speedBytesPerSec = 0L)
        }
        dispatchQueue()
    }

    fun remove(itemId: String) {
        activeCalls.remove(itemId)?.cancel()
        activeJobs.remove(itemId)?.cancel()
        activeTokens.remove(itemId)
        cancelDownloadNotification(itemId)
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
        val targets = _downloads.value.filter { it.seriesUrl == seriesUrl }
        targets.forEach { remove(it.id) }
    }

    private fun startDownloadJob(entry: OfflineDownloadItem, targetFile: File, attempt: Int = 0) {
        activeCalls.remove(entry.id)?.cancel()
        activeJobs.remove(entry.id)?.cancel()
        val myToken = tokenGen.incrementAndGet()
        activeTokens[entry.id] = myToken
        val job = scope.launch {
            val wakeLock = runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MicaReel:Download")?.apply {
                    acquire(30 * 60 * 1000L)
                }
            }.getOrNull()
            if (entry.streamUrl.isBlank()) {
                updateItem(entry.id) {
                    it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "Empty stream URL — tap Switch Source")
                }
                return@launch
            }
            if (entry.streamUrl.contains(".mpd", ignoreCase = true)) {
                updateItem(entry.id) {
                    it.copy(
                        status = OfflineDownloadStatus.Failed,
                        errorMessage = "DASH (.mpd) not supported yet — tap Switch Source",
                    )
                }
                return@launch
            }
            updateItem(entry.id) { it.copy(status = OfflineDownloadStatus.Downloading, errorMessage = null) }
            val headers = runCatching {
                json.decodeFromString<Map<String, String>>(entry.headersJson)
            }.getOrDefault(emptyMap())
            val resolvedHeaders = buildMap {
                putAll(headers)
                if (entry.referer.isNotBlank()) put("Referer", entry.referer)
                if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    put(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36",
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
                val call = AndroidNetworkConfig.sharedOkHttpClient.newCall(reqBuilder.build())
                activeCalls[entry.id] = call
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        updateItem(entry.id) {
                            it.copy(
                                status = OfflineDownloadStatus.Failed,
                                errorMessage = "HTTP ${resp.code} — tap Resume or Switch Source",
                            )
                        }
                        return@launch
                    }
                    val resumedPartial = isResumeAttempt && resp.code == 206
                    val body = resp.body
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("mpegurl")) {
                        val playlistText = body.string()
                        downloadHlsFromPlaylist(entry, targetFile, entry.streamUrl, playlistText, resolvedHeaders)
                        return@launch
                    }
                    if (
                        contentType.contains("text/html") ||
                        contentType.contains("application/json") ||
                        contentType.contains("dash+xml")
                    ) {
                        updateItem(entry.id) {
                            it.copy(
                                status = OfflineDownloadStatus.Failed,
                                errorMessage = "Server sent $contentType — tap Switch Source",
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
                            parts = 6,
                        )
                        if (okMulti) return@launch
                    }
                    var downloaded = if (resumedPartial) existingBytes else 0L
                    var lastReportMs = System.currentTimeMillis()
                    var lastReportBytes = downloaded
                    var headerChecked = resumedPartial
                    body.byteStream().use { input ->
                        FileOutputStream(targetFile, resumedPartial).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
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
                                        updateItem(entry.id) {
                                            it.copy(
                                                status = OfflineDownloadStatus.Failed,
                                                errorMessage = "Link returned webpage instead of video — tap Switch Source",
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
                                    updateItem(entry.id) {
                                        it.copy(
                                            downloadedBytes = downloaded,
                                            totalBytes = total,
                                            speedBytesPerSec = speed,
                                            status = OfflineDownloadStatus.Downloading,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (downloaded < 512_000L) {
                        targetFile.delete()
                        updateItem(entry.id) {
                            it.copy(
                                status = OfflineDownloadStatus.Failed,
                                errorMessage = "File too small (${downloaded / 1024} KB) — tap Switch Source",
                            )
                        }
                    } else {
                        updateItem(entry.id) {
                            it.copy(
                                downloadedBytes = downloaded,
                                totalBytes = if (total > 0L) total else downloaded,
                                status = OfflineDownloadStatus.Completed,
                                errorMessage = null,
                            )
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = (e.message ?: "Download failed")
                val isTransient = msg.contains("abort", ignoreCase = true) ||
                    msg.contains("reset", ignoreCase = true) ||
                    msg.contains("unexpected end", ignoreCase = true) ||
                    msg.contains("timeout", ignoreCase = true)
                if (isTransient && attempt < 3 && activeTokens[entry.id] == myToken) {
                    updateItem(entry.id) {
                        it.copy(
                            status = OfflineDownloadStatus.Downloading,
                            speedBytesPerSec = 0L,
                            errorMessage = "Reconnecting (${attempt + 1}/3)...",
                        )
                    }
                    kotlinx.coroutines.delay(2000)
                    if (activeTokens[entry.id] == myToken) {
                        val latest = _downloads.value.firstOrNull { it.id == entry.id } ?: entry
                        startDownloadJob(latest, targetFile, attempt + 1)
                    }
                    return@launch
                }
                updateItem(entry.id) {
                    it.copy(
                        status = OfflineDownloadStatus.Failed,
                        speedBytesPerSec = 0L,
                        errorMessage = msg.take(90),
                    )
                }
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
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
        entry: OfflineDownloadItem,
        targetFile: File,
        total: Long,
        headers: Map<String, String>,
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
                    if (failed.get()) return@runAsync
                    val reqBuilder = Request.Builder()
                        .url(entry.streamUrl)
                        .header("Range", "bytes=$start-$end")
                    headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                    AndroidNetworkConfig.sharedOkHttpClient.newCall(reqBuilder.build()).execute().use { r ->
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
                                while (pos <= end && !failed.get()) {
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
                                        updateItem(entry.id) {
                                            it.copy(
                                                downloadedBytes = totalNow,
                                                totalBytes = total,
                                                speedBytesPerSec = speed,
                                                status = OfflineDownloadStatus.Downloading,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            futures.forEach { it.get() }
            if (failed.get() || downloadedAtom.get() < total - 1024L) {
                return false
            }
            updateItem(entry.id) {
                it.copy(
                    downloadedBytes = total,
                    totalBytes = total,
                    speedBytesPerSec = 0L,
                    status = OfflineDownloadStatus.Completed,
                    errorMessage = null,
                )
            }
            true
        }.getOrElse { false }
    }

    private fun downloadHlsStream(
        entry: OfflineDownloadItem,
        targetFile: File,
        headers: Map<String, String>,
    ) {
        val reqBuilder = Request.Builder().url(entry.streamUrl)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        AndroidNetworkConfig.sharedOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                updateItem(entry.id) {
                    it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "HLS HTTP ${resp.code} — tap Switch Source")
                }
                return
            }
            val playlistText = resp.body.string()
            downloadHlsFromPlaylist(entry, targetFile, entry.streamUrl, playlistText, headers)
        }
    }

    private fun downloadHlsFromPlaylist(
        entry: OfflineDownloadItem,
        targetFile: File,
        baseUrl: String,
        playlistText: String,
        headers: Map<String, String>,
    ) {
        fun resolveUrl(base: String, ref: String): String {
            return runCatching { java.net.URI(base).resolve(ref.trim()).toString() }.getOrDefault(ref.trim())
        }
        val lines = playlistText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.none { it.startsWith("#EXTM3U", ignoreCase = true) }) {
            updateItem(entry.id) {
                it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "Invalid HLS playlist — tap Switch Source")
            }
            return
        }
        // If master playlist, pick the highest-bandwidth variant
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
                    it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "No HLS quality stream found — tap Switch Source")
                }
                return
            }
            val subReq = Request.Builder().url(bestUrl)
            headers.forEach { (k, v) -> subReq.header(k, v) }
            AndroidNetworkConfig.sharedOkHttpClient.newCall(subReq.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    updateItem(entry.id) {
                        it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "HLS variant HTTP ${resp.code}")
                    }
                    return
                }
                downloadHlsFromPlaylist(entry, targetFile, bestUrl, resp.body.string(), headers)
            }
            return
        }

        if (lines.any { it.startsWith("#EXT-X-KEY", ignoreCase = true) && !it.contains("METHOD=NONE", ignoreCase = true) }) {
            updateItem(entry.id) {
                it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "Encrypted HLS stream — tap Switch Source")
            }
            return
        }

        val segmentUrls = lines.filter { !it.startsWith("#") }.map { resolveUrl(baseUrl, it) }
        if (segmentUrls.isEmpty()) {
            updateItem(entry.id) {
                it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "Empty HLS segments — tap Switch Source")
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
                        AndroidNetworkConfig.sharedOkHttpClient.newCall(segReq.build()).execute().use { resp ->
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
                            status = OfflineDownloadStatus.Downloading,
                        )
                    }
                }
            }
        }
        if (totalDownloaded < 512_000L) {
            tsFile.delete()
            updateItem(entry.id) {
                it.copy(status = OfflineDownloadStatus.Failed, errorMessage = "HLS too small (${totalDownloaded / 1024} KB)")
            }
        } else {
            updateItem(entry.id) {
                it.copy(
                    localPath = tsFile.absolutePath,
                    downloadedBytes = totalDownloaded,
                    totalBytes = totalDownloaded,
                    status = OfflineDownloadStatus.Completed,
                    errorMessage = null,
                )
            }
        }
    }
}
