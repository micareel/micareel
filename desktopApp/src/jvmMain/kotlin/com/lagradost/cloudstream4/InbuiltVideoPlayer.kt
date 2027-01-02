package com.lagradost.cloudstream4

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream4.compose.WhiteButton
import com.sun.jna.Native
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.AWTEvent
import java.awt.Canvas
import java.awt.FileDialog
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent as AwtKeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.io.File

enum class PlayerAspectMode(val label: String, val vlcRatio: String?) {
    Default("Fit", null),
    Wide16x9("16:9", "16:9"),
    Classic4x3("4:3", "4:3"),
    Cinema21x9("21:9", "21:9"),
}

enum class PlayerDialogType {
    None,
    Sources,
    Tracks,
    Speed,
    Episodes,
    Shortcuts,
    Party,
}

data class InbuiltPlayerRequest(
    val title: String,
    val links: List<ExtractorLink>,
    val subtitles: List<SubtitleFile>,
    val initialLink: ExtractorLink,
    val initialSubtitle: SubtitleFile? = null,
    val seriesName: String? = null,
    val episodes: List<Episode> = emptyList(),
    val currentEpisodeIndex: Int = -1,
    val source: DesktopSource? = null,
    val mediaItem: SearchResponse? = null,
    val watchPartyCode: String? = null,
    val isWatchPartyHost: Boolean = false,
) {
    val hasPreviousEpisode: Boolean get() = currentEpisodeIndex > 0
    val hasNextEpisode: Boolean get() = currentEpisodeIndex in 0 until episodes.lastIndex
}

private fun nextUntriedAfterCurrentDesktop(
    links: List<ExtractorLink>,
    currentUrl: String,
    tried: Set<String>,
): ExtractorLink? {
    if (links.isEmpty()) return null
    val curIdx = links.indexOfFirst { it.url == currentUrl }.coerceAtLeast(0)
    for (i in (curIdx + 1) until links.size) {
        if (links[i].url !in tried) return links[i]
    }
    for (i in 0 until curIdx) {
        if (links[i].url !in tried) return links[i]
    }
    return null
}

private fun sortLinksByQualityDesktop(links: List<ExtractorLink>): List<ExtractorLink> =
    links.distinctBy { it.url }
        .sortedWith(compareByDescending<ExtractorLink> { it.quality }.thenBy { it.name.lowercase() })

private data class DesktopSourceHealth(
    val ok: Boolean,
    val latencyMs: Long,
)

private suspend fun probeDesktopSourceHealth(link: ExtractorLink): DesktopSourceHealth =
    withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val conn = (java.net.URL(link.url).openConnection() as java.net.HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 3500
                readTimeout = 3500
                requestMethod = "HEAD"
                if (link.referer.isNotBlank()) setRequestProperty("Referer", link.referer)
                link.headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (getRequestProperty("User-Agent").isNullOrBlank()) {
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
                }
            }
            var code = conn.responseCode
            conn.disconnect()
            if (code == 405 || code == 403 || code == 400) {
                val getConn = (java.net.URL(link.url).openConnection() as java.net.HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 3500
                    readTimeout = 3500
                    requestMethod = "GET"
                    setRequestProperty("Range", "bytes=0-0")
                    if (link.referer.isNotBlank()) setRequestProperty("Referer", link.referer)
                    link.headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                code = getConn.responseCode
                getConn.disconnect()
            }
            DesktopSourceHealth(ok = code in 200..399, latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L))
        }.getOrElse {
            DesktopSourceHealth(ok = false, latencyMs = -1L)
        }
    }

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun DesktopInbuiltPlayerScreen(
    request: InbuiltPlayerRequest,
    repository: DesktopMediaRepository,
    libraryStore: DesktopLibraryStore,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isAlwaysOnTop: Boolean = false,
    onToggleAlwaysOnTop: () -> Unit = {},
    onMinimizeWindow: () -> Unit = {},
    windowScope: androidx.compose.ui.window.WindowScope? = null,
) {
    var currentTitle by remember(request) { mutableStateOf(request.title) }
    var currentLinks by remember(request) { mutableStateOf(request.links) }
    var currentSubtitles by remember(request) { mutableStateOf(request.subtitles) }
    var activeLink by remember(request) { mutableStateOf(request.initialLink) }
    var activeSubtitle by remember(request) { mutableStateOf(request.initialSubtitle) }
    var currentEpIndex by remember(request) { mutableIntStateOf(request.currentEpisodeIndex) }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var fileLoaded by remember(request) { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }

    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var bufferedTimeMs by remember { mutableLongStateOf(0L) }
    var totalTimeMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }
    var bufferedSliderPos by remember { mutableFloatStateOf(0f) }

    val prefs = remember { FilePreferenceStore() }
    val volumePref = remember { prefs.getInt("desktop_player_volume", 100) }
    val speedPref = remember { prefs.getFloat("desktop_player_speed", 1.0f) }
    val aspectPref = remember { prefs.getString("desktop_player_aspect", PlayerAspectMode.Default.name) }
    val preferredSubLangPref = remember { prefs.getString("desktop_preferred_subtitle_lang", "Auto") }
    var preferredSubLang by remember { mutableStateOf(preferredSubLangPref.get()) }

    var volume by remember { mutableIntStateOf(volumePref.get().coerceIn(0, 100)) }
    var isMuted by remember { mutableStateOf(false) }
    var playbackRate by remember { mutableFloatStateOf(speedPref.get().coerceIn(0.25f, 3.0f)) }
    var aspectMode by remember {
        mutableStateOf(
            PlayerAspectMode.entries.firstOrNull { it.name == aspectPref.get() } ?: PlayerAspectMode.Default
        )
    }
    var isLocked by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var lastActivityTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activeDialog by remember { mutableStateOf(PlayerDialogType.None) }
    var triedUrls by remember(request) { mutableStateOf(setOf(request.initialLink.url)) }
    var fallbackNotice by remember { mutableStateOf<String?>(null) }
    var osdMessage by remember { mutableStateOf<String?>(null) }
    var nextEpisodeCountdown by remember { mutableStateOf<Int?>(null) }
    var lastTrackSwitchPosMs by remember { mutableLongStateOf(-1L) }
    var lastTrackSwitchAtMs by remember { mutableLongStateOf(0L) }
    var lastKnownPlayingPosMs by remember(request) { mutableLongStateOf(0L) }
    var lastRecoveryReloadAtMs by remember { mutableLongStateOf(0L) }

    fun markTrackSwitch() {
        val pos = if (currentTimeMs > 0L && (totalTimeMs <= 0L || currentTimeMs < totalTimeMs - 5_000L)) {
            currentTimeMs
        } else {
            lastKnownPlayingPosMs
        }
        if (pos > 0L) {
            lastTrackSwitchPosMs = pos
            lastTrackSwitchAtMs = System.currentTimeMillis()
        }
    }

    var lastPointerScreenPos by remember { mutableStateOf(runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()) }

    fun bumpActivity() {
        lastActivityTick = System.currentTimeMillis()
        controlsVisible = true
    }

    fun bumpActivityOnMove() {
        val current = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return
        val prev = lastPointerScreenPos
        if (prev == null || kotlin.math.abs(current.x - prev.x) >= 4 || kotlin.math.abs(current.y - prev.y) >= 4) {
            lastPointerScreenPos = current
            bumpActivity()
        }
    }

    // Auto-save Watch History every 5 seconds while playing
    LaunchedEffect(isPlaying, currentEpIndex, currentTitle) {
        val item = request.mediaItem ?: return@LaunchedEffect
        val src = request.source ?: return@LaunchedEffect
        while (isPlaying) {
            delay(5000)
            if (currentTimeMs > 0L) {
                libraryStore.recordHistory(
                    item = item,
                    source = src,
                    episodeTitle = if (request.episodes.isNotEmpty()) currentTitle else null,
                    episodeIndex = currentEpIndex,
                    positionMs = currentTimeMs,
                    durationMs = totalTimeMs,
                )
            }
        }
    }

    // Auto-hide top & bottom bars after 2.5 seconds of mouse inactivity while playing
    LaunchedEffect(controlsVisible, isPlaying, lastActivityTick, activeDialog) {
        if (controlsVisible && isPlaying && activeDialog == PlayerDialogType.None) {
            delay(2500)
            if (System.currentTimeMillis() - lastActivityTick >= 2400) {
                controlsVisible = false
            }
        }
    }

    // Poll global cursor position because native child HWND consumes WM_MOUSEMOVE events
    LaunchedEffect(Unit) {
        while (true) {
            delay(120)
            bumpActivityOnMove()
        }
    }

    var audioTracks by remember { mutableStateOf<List<MpvTrack>>(emptyList()) }
    var selectedAudioTrackId by remember { mutableIntStateOf(-1) }
    var subtitleTracks by remember { mutableStateOf<List<MpvTrack>>(emptyList()) }
    var selectedSubtitleTrackId by remember { mutableIntStateOf(-1) }
    var subtitleDelayUs by remember { mutableLongStateOf(0L) }

    val scope = rememberCoroutineScope()
    val playerFocusRequester = remember { FocusRequester() }
    var mpvInitializing by remember { mutableStateOf(true) }
    var mpvInitialized by remember { mutableStateOf(false) }
    var mpvStatusMessage by remember { mutableStateOf("Starting native video engine...") }
    var mpvController by remember { mutableStateOf<MpvPlayerController?>(null) }

    LaunchedEffect(osdMessage) {
        val msg = osdMessage
        if (msg != null) {
            mpvController?.showOsdText(msg, 1400)
            delay(1400)
            osdMessage = null
        }
    }

    LaunchedEffect(Unit) {
        val controller = withContext(Dispatchers.IO) {
            val api = MpvNativeLoader.ensureLoaded { status ->
                mpvStatusMessage = status
            }
            api?.let { MpvPlayerController.create(it) }
        }
        mpvController = controller
        mpvInitializing = false
    }
    var canvasReady by remember { mutableStateOf(false) }
    val videoCanvas = remember {
        object : Canvas() {
            init {
                background = java.awt.Color.BLACK
                isFocusable = false
                addMouseMotionListener(object : MouseMotionAdapter() {
                    override fun mouseMoved(e: MouseEvent?) {
                        bumpActivityOnMove()
                    }
                })
                addMouseListener(object : MouseAdapter() {
                    override fun mousePressed(e: MouseEvent?) {
                        bumpActivity()
                    }
                    override fun mouseClicked(e: MouseEvent) {
                        if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) {
                            onToggleFullscreen()
                        }
                    }
                })
                addMouseWheelListener { e ->
                    bumpActivity()
                    val delta = if (e.wheelRotation < 0) 5 else -5
                    val nextVol = (volume + delta).coerceIn(0, 100)
                    volume = nextVol
                    isMuted = nextVol == 0
                    volumePref.set(nextVol)
                    mpvController?.setVolume(nextVol)
                    osdMessage = if (isMuted) "Muted" else "Volume: $nextVol%"
                }
            }
            override fun addNotify() {
                super.addNotify()
                canvasReady = true
            }
            override fun removeNotify() {
                canvasReady = false
                super.removeNotify()
            }
        }
    }

    val blankCursor = remember {
        val img = java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "blank_cursor")
    }

    LaunchedEffect(controlsVisible, isPlaying, activeDialog, isLocked) {
        val hideCursor = !controlsVisible && isPlaying && activeDialog == PlayerDialogType.None && !isLocked
        videoCanvas.cursor = if (hideCursor) blankCursor else java.awt.Cursor.getDefaultCursor()
    }

    val prefetchedEpisodes = remember(request) {
        androidx.compose.runtime.mutableStateMapOf<Int, Pair<List<ExtractorLink>, List<SubtitleFile>>>()
    }
    val prefetchInFlight = remember(request) { mutableSetOf<Int>() }

    // Smart Next-Episode Pre-Load (NO disk download — resolves next episode links in memory
    // once current episode reaches 70% with healthy buffer so Next plays instantly)
    LaunchedEffect(currentEpIndex, seekSliderPos, bufferedTimeMs, currentTimeMs, isPlaying) {
        val src = request.source ?: return@LaunchedEffect
        val nextIdx = currentEpIndex + 1
        val nextEp = request.episodes.getOrNull(nextIdx) ?: return@LaunchedEffect
        if (prefetchedEpisodes.containsKey(nextIdx) || nextIdx in prefetchInFlight) return@LaunchedEffect
        val bufAheadMs = (bufferedTimeMs - currentTimeMs).coerceAtLeast(0L)
        val shouldPrefetch = isPlaying && seekSliderPos >= 0.70f && bufAheadMs >= 10_000L
        if (!shouldPrefetch) return@LaunchedEffect
        prefetchInFlight.add(nextIdx)
        scope.launch {
            runCatching { repository.loadLinks(src, nextEp.data) }
                .onSuccess { extracted ->
                    if (extracted.links.isNotEmpty()) {
                        prefetchedEpisodes[nextIdx] = extracted.links to extracted.subtitles
                    }
                }
            prefetchInFlight.remove(nextIdx)
        }
    }

    fun switchToEpisode(index: Int) {
        val ep = request.episodes.getOrNull(index) ?: return
        val src = request.source ?: return
        nextEpisodeCountdown = null
        activeDialog = PlayerDialogType.None
        fileLoaded = false
        isBuffering = true
        playerError = null
        currentTimeMs = 0L
        totalTimeMs = 0L
        seekSliderPos = 0f
        lastKnownPlayingPosMs = 0L
        mpvController?.stop()

        // Instant switch if next episode was already pre-loaded in background!
        val cached = prefetchedEpisodes[index]
        if (cached != null && cached.first.isNotEmpty()) {
            val (links, subs) = cached
            val first = links.first()
            currentEpIndex = index
            currentTitle = buildString {
                append(request.seriesName ?: request.title)
                ep.season?.let { append(" • S$it") }
                ep.episode?.let { append("E$it") }
                ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
            }
            currentLinks = sortLinksByQualityDesktop(links)
            currentSubtitles = subs
            activeSubtitle = subs.firstOrNull {
                val l = it.lang.lowercase()
                l.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(l)
            } ?: subs.firstOrNull()
            triedUrls = setOf(first.url)
            fallbackNotice = null
            activeLink = first
            osdMessage = "⚡ Instant load"
            return
        }

        scope.launch {
            runCatching { repository.loadLinks(src, ep.data) }
                .onSuccess { extracted ->
                    val first = extracted.links.firstOrNull()
                    if (first == null) {
                        isBuffering = false
                        playerError = "No streams found for Episode ${ep.episode ?: (index + 1)}"
                    } else {
                        currentEpIndex = index
                        currentTitle = buildString {
                            append(request.seriesName ?: request.title)
                            ep.season?.let { append(" • S$it") }
                            ep.episode?.let { append("E$it") }
                            ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                        }
                        currentLinks = extracted.links
                        currentSubtitles = extracted.subtitles
                        activeSubtitle = extracted.subtitles.firstOrNull {
                            val l = it.lang.lowercase()
                            l.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(l)
                        } ?: extracted.subtitles.firstOrNull()
                        triedUrls = setOf(first.url)
                        fallbackNotice = null
                        activeLink = first
                    }
                }
                .onFailure { err ->
                    isBuffering = false
                    playerError = err.message ?: "Failed to load episode"
                }
        }
    }

    LaunchedEffect(nextEpisodeCountdown) {
        val count = nextEpisodeCountdown ?: return@LaunchedEffect
        if (count <= 0) {
            nextEpisodeCountdown = null
            if (currentEpIndex in 0 until request.episodes.lastIndex) {
                switchToEpisode(currentEpIndex + 1)
            }
        } else {
            delay(1000)
            if (nextEpisodeCountdown == count) {
                nextEpisodeCountdown = count - 1
            }
        }
    }

    // Manage libmpv controller lifecycle for the lifetime of the player screen only
    DisposableEffect(mpvController, mpvInitializing) {
        if (mpvInitializing) {
            return@DisposableEffect onDispose {}
        }
        val mp = mpvController
        if (mp == null) {
            val detail = MpvNativeLoader.lastError?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            playerError = "Native video engine (libmpv-2.dll) could not be loaded$detail. Check your internet connection and retry."
            isBuffering = false
            return@DisposableEffect onDispose {}
        }

        mp.onFileLoaded = {
            fileLoaded = true
            isPlaying = true
            isBuffering = false
            playerError = null
            fallbackNotice = null
            scope.launch(Dispatchers.IO) {
                delay(250)
                val tracks = mp.getTracks()
                val aTracks = tracks.filter { it.type == "audio" }
                val sTracks = tracks.filter { it.type == "sub" }
                audioTracks = aTracks
                selectedAudioTrackId = aTracks.firstOrNull { it.selected }?.id ?: aTracks.firstOrNull()?.id ?: -1
                subtitleTracks = sTracks

                var currentSubTrack = sTracks.firstOrNull { it.selected }?.id ?: -1
                if (preferredSubLang.equals("Off", ignoreCase = true)) {
                    mp.setSubtitleTrack(-1)
                    currentSubTrack = -1
                } else {
                    val targetLang = if (preferredSubLang.equals("Auto", ignoreCase = true)) "English" else preferredSubLang
                    val match = sTracks.firstOrNull { track ->
                        val lower = track.displayName().lowercase()
                        if (targetLang.equals("English", ignoreCase = true)) {
                            lower.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(lower)
                        } else {
                            lower.contains(targetLang.lowercase())
                        }
                    }
                    if (match != null) {
                        mp.setSubtitleTrack(match.id)
                        currentSubTrack = match.id
                    }
                }
                selectedSubtitleTrackId = currentSubTrack
            }
        }
        mp.onPlayingChanged = { playing -> isPlaying = playing }
        mp.onBufferingChanged = { buffering -> isBuffering = buffering }
        mp.onEndReached = {
            isPlaying = false
        }
        mp.onError = {
            val nextLink = nextUntriedAfterCurrentDesktop(currentLinks, activeLink.url, triedUrls)
            if (nextLink != null) {
                triedUrls = triedUrls + nextLink.url
                isBuffering = true
                playerError = null
                fallbackNotice = "Trying next source (${triedUrls.size}/${currentLinks.size}): ${nextLink.name.ifBlank { nextLink.source }}..."
                activeLink = nextLink
            } else {
                isBuffering = false
                isPlaying = false
                fallbackNotice = null
                playerError = "All ${currentLinks.size} sources failed. Try another provider."
            }
        }

        onDispose {
            val item = request.mediaItem
            val src = request.source
            if (item != null && src != null && currentTimeMs > 0L) {
                libraryStore.recordHistory(
                    item = item,
                    source = src,
                    episodeTitle = if (request.episodes.isNotEmpty()) currentTitle else null,
                    episodeIndex = currentEpIndex,
                    positionMs = currentTimeMs,
                    durationMs = totalTimeMs,
                )
            }
            mpvInitialized = false
            runCatching { mp.release() }
        }
    }

    // Poll playback position & buffering state smoothly while mpv is initialized
    LaunchedEffect(mpvController, mpvInitialized) {
        val mp = mpvController ?: return@LaunchedEffect
        if (!mpvInitialized) return@LaunchedEffect
        while (true) {
            delay(250)
            if (fileLoaded && playerError == null) {
                val dur = mp.getDurationMs()
                if (dur > 0L) totalTimeMs = dur
                val buf = mp.getBufferedMs().coerceAtLeast(0L)
                bufferedTimeMs = buf
                if (dur > 0L) {
                    bufferedSliderPos = (buf.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
                if (!isSeeking) {
                    val pos = mp.getTimeMs()
                    currentTimeMs = pos
                    if (dur > 5_000L && pos in 1L until (dur - 5_000L)) {
                        lastKnownPlayingPosMs = pos
                    }
                    if (dur > 0L) {
                        seekSliderPos = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    }
                }
                isBuffering = mp.isBuffering()
                isPlaying = !mp.isPaused() && !mp.isEofReached()
            } else {
                isBuffering = playerError == null && !fileLoaded
                isPlaying = false
            }
        }
    }

    // Auto-skip hung/dead sources ONLY if the initial load never completes within 15s
    // (Never interrupt or switch sources during normal mid-video buffering!)
    LaunchedEffect(activeLink, fileLoaded, playerError) {
        if (playerError != null || fileLoaded) return@LaunchedEffect
        delay(15_000)
        if (playerError == null && !fileLoaded) {
            val nextLink = nextUntriedAfterCurrentDesktop(currentLinks, activeLink.url, triedUrls)
            if (nextLink != null) {
                triedUrls = triedUrls + nextLink.url
                isBuffering = true
                fallbackNotice = "Source timed out — trying ${nextLink.name.ifBlank { nextLink.source }} (${triedUrls.size}/${currentLinks.size})..."
                activeLink = nextLink
            } else {
                isBuffering = false
                isPlaying = false
                fallbackNotice = null
                playerError = "All ${currentLinks.size} sources timed out or failed."
            }
        }
    }

    // Attach HWND, initialize libmpv once, and start/switch media whenever activeLink changes
    var partyCode by remember(request.watchPartyCode) { mutableStateOf(request.watchPartyCode) }
    var partyIsHost by remember(request.isWatchPartyHost) { mutableStateOf(request.isWatchPartyHost) }
    var partyStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(partyCode, partyIsHost, fileLoaded) {
        val code = partyCode ?: return@LaunchedEffect
        if (!fileLoaded) return@LaunchedEffect
        if (partyIsHost) {
            launch { DesktopWatchTogether.cleanupExpiredRooms() }
            while (true) {
                val headersJson = runCatching {
                    kotlinx.serialization.json.Json.encodeToString(activeLink.headers)
                }.getOrDefault("{}")
                val room = WatchRoomState(
                    code = code,
                    hostId = DesktopWatchTogether.clientId,
                    mediaTitle = currentTitle,
                    sourceName = request.source?.displayName ?: "MicaReel",
                    streamUrl = activeLink.url,
                    referer = activeLink.referer,
                    headersJson = headersJson,
                    linkType = activeLink.type.name,
                    isPlaying = isPlaying,
                    positionMs = currentTimeMs,
                    updatedAtMs = System.currentTimeMillis(),
                )
                DesktopWatchTogether.upsertRoom(room)
                    .onSuccess { partyStatus = "Hosting • Live ($code)" }
                    .onFailure { partyStatus = it.message ?: "Sync error" }
                delay(2_000)
            }
        } else {
            while (true) {
                DesktopWatchTogether.fetchRoom(code)
                    .onSuccess { room ->
                        partyStatus = "Synced with Host ($code)"
                        val mp = mpvController
                        if (mp != null) {
                            if (room.streamUrl.isNotBlank() && room.streamUrl != activeLink.url) {
                                val parsedHeaders = runCatching {
                                    kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(room.headersJson)
                                }.getOrDefault(emptyMap())
                                val resolvedType = com.lagradost.cloudstream3.utils.ExtractorLinkType.entries
                                    .firstOrNull { it.name.equals(room.linkType, ignoreCase = true) }
                                    ?: com.lagradost.cloudstream3.utils.ExtractorLinkType.VIDEO
                                val nextLink = com.lagradost.cloudstream3.utils.newExtractorLink(
                                    source = room.sourceName,
                                    name = room.mediaTitle,
                                    url = room.streamUrl,
                                    type = resolvedType,
                                ) {
                                    this.referer = room.referer
                                    this.headers = parsedHeaders
                                }
                                currentTitle = room.mediaTitle
                                currentLinks = listOf(nextLink)
                                activeLink = nextLink
                                playerError = null
                                osdMessage = "Host switched: ${room.mediaTitle}"
                            } else {
                                val expected = DesktopWatchTogether.expectedPositionMs(room)
                                val drift = kotlin.math.abs(expected - currentTimeMs)
                                if (drift > 2_500L) {
                                    mp.seekToMs(expected)
                                    currentTimeMs = expected
                                }
                                if (room.isPlaying && mp.isPaused()) {
                                    mp.setPaused(false)
                                    isPlaying = true
                                } else if (!room.isPlaying && !mp.isPaused()) {
                                    mp.setPaused(true)
                                    isPlaying = false
                                }
                            }
                        }
                    }
                    .onFailure { partyStatus = it.message ?: "Disconnected" }
                delay(1_500)
            }
        }
    }

    LaunchedEffect(mpvController, activeLink, canvasReady) {
        val mp = mpvController ?: return@LaunchedEffect
        if (!canvasReady || !videoCanvas.isDisplayable) return@LaunchedEffect

        if (!mpvInitialized) {
            val hwnd = runCatching { Native.getComponentID(videoCanvas) }.getOrDefault(0L)
            if (hwnd == 0L) {
                playerError = "Video surface handle unavailable."
                isBuffering = false
                return@LaunchedEffect
            }
            val cachingMs = prefs.getInt("desktop_player_network_caching_ms", 1500).get().coerceIn(500, 15000)
            val ok = withContext(Dispatchers.IO) {
                mp.attachWindow(hwnd)
                mp.initialize(cachingMs)
            }
            if (!ok) {
                playerError = "Failed to initialize libmpv Direct3D11 engine."
                isBuffering = false
                return@LaunchedEffect
            }
            mpvInitialized = true
        }

        fileLoaded = false
        isBuffering = true
        playerError = null
        currentTimeMs = 0L
        totalTimeMs = 0L
        seekSliderPos = 0f

        val isLocalFile = activeLink.source.equals("Offline", ignoreCase = true) ||
            activeLink.url.startsWith("file:", ignoreCase = true) ||
            (!activeLink.url.startsWith("http://", ignoreCase = true) &&
                !activeLink.url.startsWith("https://", ignoreCase = true) &&
                runCatching { File(activeLink.url).exists() }.getOrDefault(false))

        val streamUrl = if (
            isLocalFile ||
            activeLink.isDash ||
            (activeLink.isM3u8 && activeLink.referer.isBlank() && activeLink.headers.isEmpty())
        ) {
            activeLink.url
        } else {
            LocalStreamProxy.registerStream(activeLink)
        }

        val resumeMs = request.mediaItem?.let { libraryStore.getSavedPositionMs(it.url, currentEpIndex) } ?: 0L
        val useDirectHeaders = streamUrl == activeLink.url

        withContext(Dispatchers.IO) {
            mp.play(
                url = streamUrl,
                referer = if (useDirectHeaders) activeLink.referer else "",
                headers = if (useDirectHeaders) activeLink.headers else emptyMap(),
                startSeconds = if (resumeMs > 5_000L) resumeMs / 1000L else 0L,
                subtitleUrl = activeSubtitle?.url?.takeIf { it.isNotBlank() },
            )
            mp.setVolume(if (isMuted) 0 else volume)
            mp.setSpeed(playbackRate)
            mp.setAspectRatio(aspectMode.vlcRatio)
        }
    }

    fun togglePlayPause() {
        val mp = mpvController ?: return
        scope.launch(Dispatchers.IO) {
            if (mp.isEofReached()) {
                val target = if (totalTimeMs > 5_000L && lastKnownPlayingPosMs in 1L until (totalTimeMs - 5_000L)) {
                    lastKnownPlayingPosMs
                } else {
                    0L
                }
                mp.seekToMs(target)
                mp.setPaused(false)
                delay(400)
                if (mp.isEofReached()) {
                    val streamUrl = if (
                        activeLink.isDash ||
                        (activeLink.isM3u8 && activeLink.referer.isBlank() && activeLink.headers.isEmpty())
                    ) {
                        activeLink.url
                    } else {
                        LocalStreamProxy.registerStream(activeLink)
                    }
                    val useDirectHeaders = streamUrl == activeLink.url
                    mp.play(
                        url = streamUrl,
                        referer = if (useDirectHeaders) activeLink.referer else "",
                        headers = if (useDirectHeaders) activeLink.headers else emptyMap(),
                        startSeconds = (target / 1000L).coerceAtLeast(0L),
                        subtitleUrl = activeSubtitle?.url?.takeIf { it.isNotBlank() },
                    )
                    mp.setVolume(if (isMuted) 0 else volume)
                    mp.setSpeed(playbackRate)
                    mp.setAspectRatio(aspectMode.vlcRatio)
                }
                currentTimeMs = target
                isPlaying = true
            } else {
                val nextPaused = !mp.isPaused()
                isPlaying = !nextPaused
                mp.setPaused(nextPaused)
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        val mp = mpvController ?: return
        val target = (currentTimeMs + deltaMs).coerceIn(0L, totalTimeMs.coerceAtLeast(currentTimeMs + deltaMs))
        mp.seekToMs(target)
        currentTimeMs = target
    }

    val hasPrevious = currentEpIndex > 0
    val hasNext = currentEpIndex in 0 until request.episodes.lastIndex

    fun adjustVolume(delta: Int) {
        isMuted = false
        volume = (volume + delta).coerceIn(0, 100)
        volumePref.set(volume)
        mpvController?.setVolume(volume)
    }

    fun adjustSpeed(delta: Float) {
        playbackRate = (playbackRate + delta).coerceIn(0.25f, 3.0f)
        speedPref.set(playbackRate)
        mpvController?.setSpeed(playbackRate)
    }

    fun cycleAspectRatio() {
        val modes = PlayerAspectMode.entries
        aspectMode = modes[(aspectMode.ordinal + 1) % modes.size]
        aspectPref.set(aspectMode.name)
        mpvController?.setAspectRatio(aspectMode.vlcRatio)
    }

    fun takeSnapshot() {
        val mp = mpvController ?: return
        val outDir = File(System.getProperty("user.home"), "Pictures/MicaReel").apply { mkdirs() }
        val outFile = File(outDir, "MicaReel_${System.currentTimeMillis()}.png")
        val saved = runCatching { mp.takeSnapshot(outFile.absolutePath) }.getOrDefault(false)
        osdMessage = if (saved) {
            "Snapshot saved: ${outFile.name}"
        } else {
            "Snapshot unavailable"
        }
    }

    fun shiftSubtitleDelay(deltaUs: Long) {
        subtitleDelayUs = if (deltaUs == 0L) 0L else (subtitleDelayUs + deltaUs).coerceIn(-30_000_000L, 30_000_000L)
        val secs = subtitleDelayUs / 1_000_000.0
        mpvController?.setSubtitleDelaySeconds(secs)
        osdMessage = if (subtitleDelayUs == 0L) {
            "Subtitle Sync: 0.0s"
        } else {
            String.format("Subtitle Sync: %+.1fs", secs)
        }
    }

    fun handleKeyCode(keyCode: Int): Boolean {
        if (keyCode == AwtKeyEvent.VK_X) {
            isLocked = !isLocked
            bumpActivity()
            return true
        }
        if (keyCode == AwtKeyEvent.VK_ESCAPE) {
            return when {
                activeDialog != PlayerDialogType.None -> { activeDialog = PlayerDialogType.None; true }
                isFullscreen -> { onToggleFullscreen(); true }
                else -> false
            }
        }
        if (isLocked || activeDialog != PlayerDialogType.None) return false
        return when (keyCode) {
            AwtKeyEvent.VK_SPACE, AwtKeyEvent.VK_K, 0xB3 -> {
                togglePlayPause()
                osdMessage = if (isPlaying) "Playing" else "Paused"
                true
            }
            0xB0 -> { if (hasNext) switchToEpisode(currentEpIndex + 1); true }
            0xB1 -> { if (hasPrevious) switchToEpisode(currentEpIndex - 1); true }
            AwtKeyEvent.VK_LEFT, AwtKeyEvent.VK_J -> {
                seekBy(-10_000L)
                osdMessage = "⏪ -10s (${formatMillis(currentTimeMs)})"
                true
            }
            AwtKeyEvent.VK_RIGHT, AwtKeyEvent.VK_L -> {
                seekBy(10_000L)
                osdMessage = "⏩ +10s (${formatMillis(currentTimeMs)})"
                true
            }
            AwtKeyEvent.VK_I -> {
                seekBy(85_000L)
                osdMessage = "⏭ +85s Skip Intro (${formatMillis(currentTimeMs)})"
                true
            }
            AwtKeyEvent.VK_UP -> { adjustVolume(5); osdMessage = "Volume: $volume%"; true }
            AwtKeyEvent.VK_DOWN -> { adjustVolume(-5); osdMessage = "Volume: $volume%"; true }
            AwtKeyEvent.VK_M -> {
                isMuted = !isMuted
                mpvController?.setVolume(if (isMuted) 0 else volume)
                osdMessage = if (isMuted) "Muted" else "Volume: $volume%"
                true
            }
            AwtKeyEvent.VK_F -> { onToggleFullscreen(); true }
            AwtKeyEvent.VK_T -> {
                onToggleAlwaysOnTop()
                osdMessage = if (!isAlwaysOnTop) "Always on Top: ON" else "Always on Top: OFF"
                true
            }
            AwtKeyEvent.VK_P -> { if (hasPrevious) switchToEpisode(currentEpIndex - 1); true }
            AwtKeyEvent.VK_N -> { if (hasNext) switchToEpisode(currentEpIndex + 1); true }
            AwtKeyEvent.VK_OPEN_BRACKET -> { adjustSpeed(-0.25f); osdMessage = "Speed: ${playbackRate}x"; true }
            AwtKeyEvent.VK_CLOSE_BRACKET -> { adjustSpeed(0.25f); osdMessage = "Speed: ${playbackRate}x"; true }
            AwtKeyEvent.VK_A -> { cycleAspectRatio(); osdMessage = "Aspect: ${aspectMode.label}"; true }
            AwtKeyEvent.VK_G -> { shiftSubtitleDelay(-500_000L); true }
            AwtKeyEvent.VK_B -> { shiftSubtitleDelay(500_000L); true }
            AwtKeyEvent.VK_F12 -> { takeSnapshot(); true }
            AwtKeyEvent.VK_S -> { bumpActivity(); activeDialog = PlayerDialogType.Sources; true }
            AwtKeyEvent.VK_E -> { if (request.episodes.isNotEmpty()) { bumpActivity(); activeDialog = PlayerDialogType.Episodes }; true }
            AwtKeyEvent.VK_C -> { bumpActivity(); activeDialog = PlayerDialogType.Tracks; true }
            AwtKeyEvent.VK_H, AwtKeyEvent.VK_SLASH -> {
                bumpActivity()
                activeDialog = if (activeDialog == PlayerDialogType.Shortcuts) PlayerDialogType.None else PlayerDialogType.Shortcuts
                true
            }
            else -> false
        }
    }

    LaunchedEffect(activeDialog) {
        if (activeDialog == PlayerDialogType.None) {
            runCatching { playerFocusRequester.requestFocus() }
        }
    }

    val currentHandleKeyCode by androidx.compose.runtime.rememberUpdatedState(::handleKeyCode)

    DisposableEffect(Unit) {
        val awtListener = AWTEventListener { event ->
            val keyEvent = event as? AwtKeyEvent ?: return@AWTEventListener
            if (keyEvent.id == AwtKeyEvent.KEY_PRESSED) {
                if (currentHandleKeyCode(keyEvent.keyCode)) {
                    keyEvent.consume()
                }
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(awtListener, AWTEvent.KEY_EVENT_MASK)
        onDispose {
            Toolkit.getDefaultToolkit().removeAWTEventListener(awtListener)
        }
    }

    val primaryAccent = MaterialTheme.colorScheme.primary
    val parentWin = windowScope?.window
    var parentBounds by remember(parentWin) {
        mutableStateOf(parentWin?.bounds ?: java.awt.Rectangle(0, 0, 1280, 800))
    }
    DisposableEffect(parentWin) {
        if (parentWin == null) return@DisposableEffect onDispose {}
        parentBounds = parentWin.bounds
        val listener = object : java.awt.event.ComponentAdapter() {
            override fun componentMoved(e: java.awt.event.ComponentEvent?) {
                parentBounds = parentWin.bounds
            }
            override fun componentResized(e: java.awt.event.ComponentEvent?) {
                parentBounds = parentWin.bounds
            }
        }
        parentWin.addComponentListener(listener)
        onDispose { parentWin.removeComponentListener(listener) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(playerFocusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Move) { bumpActivityOnMove() }
            .onPointerEvent(PointerEventType.Press) { bumpActivity() },
    ) {
        if (!mpvInitializing && mpvController != null && playerError == null) {
            SwingPanel(
                factory = { videoCanvas },
                modifier = if (fileLoaded) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.size(1.dp).align(Alignment.TopStart)
                },
            )
        }

        if (mpvInitializing || (!fileLoaded && playerError == null)) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = primaryAccent)
                Text(
                    text = if (mpvInitializing) mpvStatusMessage else "Buffering video stream...",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (playerError != null) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = playerError ?: "Playback error",
                    color = Color(0xFFFF6B6B),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!mpvInitializing && mpvController == null) {
                        WhiteButton(text = "Retry Setup") {
                            mpvInitializing = true
                            playerError = null
                            scope.launch {
                                val controller = withContext(Dispatchers.IO) {
                                    val api = MpvNativeLoader.ensureLoaded { status ->
                                        mpvStatusMessage = status
                                    }
                                    api?.let { MpvPlayerController.create(it) }
                                }
                                mpvController = controller
                                mpvInitializing = false
                            }
                        }
                    } else {
                        WhiteButton(text = "Switch Source") { activeDialog = PlayerDialogType.Sources }
                    }
                    OutlinedButton(onClick = onBack) { Text("Back", color = Color.White) }
                }
            }
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = osdMessage != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC12141A),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            ) {
                Text(
                    text = osdMessage.orEmpty(),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        nextEpisodeCountdown?.let { seconds ->
            val nextEp = request.episodes.getOrNull(currentEpIndex + 1)
            if (nextEp != null) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xEE181A22),
                    border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.6f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Next Episode in ${seconds}s",
                            color = primaryAccent,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = nextEp.name ?: "Episode ${nextEp.episode ?: (currentEpIndex + 2)}",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WhiteButton(text = "Play Now") {
                                nextEpisodeCountdown = null
                                switchToEpisode(currentEpIndex + 1)
                            }
                            OutlinedButton(
                                onClick = { nextEpisodeCountdown = null },
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("Cancel", color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    if (parentWin != null && controlsVisible && !isLocked && activeDialog == PlayerDialogType.None) {
        PlayerTopBarOverlay(
            parentWin = parentWin,
            parentBounds = parentBounds,
            isFullscreen = isFullscreen,
            currentTitle = currentTitle,
            subtitleLine = fallbackNotice ?: "${activeLink.name} • ${Qualities.getStringByInt(activeLink.quality).ifBlank { "${activeLink.quality}p" }}",
            highlightSubtitle = fallbackNotice != null,
            primaryAccent = primaryAccent,
            episodesCount = request.episodes.size,
            sourcesCount = currentLinks.size,
            playbackRate = playbackRate,
            aspectLabel = aspectMode.label,
            isAlwaysOnTop = isAlwaysOnTop,
            onBack = onBack,
            onOpenEpisodes = { activeDialog = PlayerDialogType.Episodes },
            onOpenSources = { activeDialog = PlayerDialogType.Sources },
            onOpenTracks = { activeDialog = PlayerDialogType.Tracks },
            onOpenSpeed = { activeDialog = PlayerDialogType.Speed },
            onCycleAspect = { cycleAspectRatio(); osdMessage = "Aspect: ${aspectMode.label}" },
            onTogglePin = {
                onToggleAlwaysOnTop()
                osdMessage = if (!isAlwaysOnTop) "Always on Top: ON" else "Always on Top: OFF"
            },
            onSnapshot = { takeSnapshot() },
            onOpenShortcuts = { activeDialog = PlayerDialogType.Shortcuts },
            onOpenParty = { activeDialog = PlayerDialogType.Party },
            onMinimizeWindow = onMinimizeWindow,
        )
    }

    if (parentWin != null && controlsVisible && activeDialog == PlayerDialogType.None) {
        PlayerBottomBarOverlay(
            parentWin = parentWin,
            parentBounds = parentBounds,
            primaryAccent = primaryAccent,
            isLocked = isLocked,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            currentTimeMs = currentTimeMs,
            bufferedTimeMs = bufferedTimeMs,
            totalTimeMs = totalTimeMs,
            seekSliderPos = seekSliderPos,
            bufferedSliderPos = bufferedSliderPos,
            isSeeking = isSeeking,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            volume = volume,
            isMuted = isMuted,
            isFullscreen = isFullscreen,
            onUnlock = { isLocked = false; bumpActivity() },
            onSeekPreview = { fraction ->
                isSeeking = true
                seekSliderPos = fraction
                if (totalTimeMs > 0L) {
                    currentTimeMs = (fraction * totalTimeMs).toLong()
                }
            },
            onSeekCommit = {
                if (totalTimeMs > 0) {
                    val target = (seekSliderPos * totalTimeMs).toLong()
                    mpvController?.seekToMs(target)
                    currentTimeMs = target
                }
                isSeeking = false
            },
            onPrevious = { switchToEpisode(currentEpIndex - 1) },
            onSeekBy = { seekBy(it) },
            onTogglePlayPause = ::togglePlayPause,
            onNext = { switchToEpisode(currentEpIndex + 1) },
            onToggleMute = {
                isMuted = !isMuted
                mpvController?.setVolume(if (isMuted) 0 else volume)
            },
            onVolumeChange = { v ->
                isMuted = false
                volume = (v * 100).toInt().coerceIn(0, 100)
                volumePref.set(volume)
                mpvController?.setVolume(volume)
            },
            onLock = { isLocked = true },
            onToggleFullscreen = onToggleFullscreen,
        )
    }

    // Episodes Switcher Dialog
    if (activeDialog == PlayerDialogType.Episodes) {
        val epListState = rememberLazyListState(
            initialFirstVisibleItemIndex = (currentEpIndex - 1).coerceAtLeast(0),
        )
        PlayerModalWindow(
            title = "Episodes (${request.episodes.size})",
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            LazyColumn(
                state = epListState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(request.episodes) { idx, ep ->
                    val selected = idx == currentEpIndex
                    val epLabel = buildString {
                        ep.season?.let { append("S$it ") }
                        ep.episode?.let { append("E$it • ") }
                        append(ep.name?.takeIf { it.isNotBlank() } ?: "Episode ${idx + 1}")
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        ),
                        onClick = { switchToEpisode(idx) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = epLabel,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Text("Playing", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    // In-player Watch Together Party Dialog
    if (activeDialog == PlayerDialogType.Party) {
        PlayerModalWindow(
            title = "👥 Watch Together",
            heightDp = 300,
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val activeCode = partyCode
                if (activeCode.isNullOrBlank()) {
                    Text(
                        text = "Create a room and share the 6-character code with friends on Windows or Android to watch in real-time sync!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    WhiteButton(text = "Create Watch Room") {
                        val code = DesktopWatchTogether.generateRoomCode()
                        partyIsHost = true
                        partyCode = code
                        partyStatus = "Starting room $code..."
                    }
                } else {
                    Text(
                        text = "Room Code: $activeCode",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    partyStatus?.let { st ->
                        Text(st, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WhiteButton(text = "Copy Code") {
                            runCatching {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                    java.awt.datatransfer.StringSelection(activeCode),
                                    null,
                                )
                            }
                            partyStatus = "Code $activeCode copied!"
                        }
                        OutlinedButton(
                            onClick = {
                                val old = activeCode
                                val wasHost = partyIsHost
                                partyCode = null
                                partyIsHost = false
                                partyStatus = null
                                if (wasHost) scope.launch { DesktopWatchTogether.deleteRoom(old) }
                            },
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Leave Room")
                        }
                    }
                }
            }
        }
    }

    // In-player Source Switcher Dialog
    if (activeDialog == PlayerDialogType.Sources) {
        val sortedLinks = remember(currentLinks) { sortLinksByQualityDesktop(currentLinks) }
        val activeIdx = sortedLinks.indexOfFirst { it.url == activeLink.url }
        val srcListState = rememberLazyListState(
            initialFirstVisibleItemIndex = (activeIdx - 1).coerceAtLeast(0),
        )
        val healthMap = remember(currentLinks) { androidx.compose.runtime.mutableStateMapOf<String, DesktopSourceHealth>() }
        LaunchedEffect(sortedLinks) {
            sortedLinks.forEach { link ->
                if (!healthMap.containsKey(link.url)) {
                    launch {
                        healthMap[link.url] = probeDesktopSourceHealth(link)
                    }
                }
            }
        }
        PlayerModalWindow(
            title = "Switch Stream Source (${sortedLinks.size})",
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            LazyColumn(
                state = srcListState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(sortedLinks) { _, link ->
                    val selected = link.url == activeLink.url && link.name == activeLink.name
                    val health = healthMap[link.url]
                    val dotColor = when {
                        health == null -> Color(0xFF94A3B8)
                        !health.ok -> Color(0xFFEF4444)
                        health.latencyMs < 600L -> Color(0xFF22C55E)
                        else -> Color(0xFFF59E0B)
                    }
                    val healthLabel = when {
                        health == null -> "..."
                        !health.ok -> "Down"
                        else -> "${health.latencyMs} ms"
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        ),
                        onClick = {
                            playerError = null
                            fallbackNotice = null
                            isBuffering = true
                            triedUrls = triedUrls + link.url
                            activeLink = link
                            activeDialog = PlayerDialogType.None
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(link.name.ifBlank { link.source }, fontWeight = FontWeight.SemiBold)
                                val q = Qualities.getStringByInt(link.quality).ifBlank { "${link.quality}p" }
                                Text("${link.source} • $q • ${link.type.name}", style = MaterialTheme.typography.bodySmall)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    Text(
                                        text = healthLabel,
                                        color = dotColor,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                if (selected) Text("Active", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    // In-player Audio & Subtitles Dialog
    if (activeDialog == PlayerDialogType.Tracks) {
        val defaultSubQuery = remember(currentTitle, request.seriesName) {
            buildSubtitleSearchQuery(request.seriesName, currentTitle)
        }
        var subQuery by remember(defaultSubQuery) { mutableStateOf(defaultSubQuery) }
        var searchingOnlineSubs by remember { mutableStateOf(false) }
        var onlineSubResults by remember { mutableStateOf<List<OnlineSubtitleResult>>(emptyList()) }
        var onlineSubStatus by remember { mutableStateOf<String?>(null) }
        var downloadingSubUrl by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(defaultSubQuery) {
            if (defaultSubQuery.isNotBlank() && onlineSubResults.isEmpty()) {
                searchingOnlineSubs = true
                onlineSubStatus = "Searching subtitles for \"$defaultSubQuery\"..."
                DesktopSubtitleDownloader.searchOnline(defaultSubQuery)
                    .onSuccess { list ->
                        onlineSubResults = list
                        onlineSubStatus = if (list.isEmpty()) {
                            "No online .srt found for \"$defaultSubQuery\". Try editing title or Browser."
                        } else {
                            "Found ${list.size} subtitle files — click Apply"
                        }
                    }
                    .onFailure { err ->
                        onlineSubStatus = "Search failed (${err.message ?: "Network error"}). Try Browser."
                    }
                searchingOnlineSubs = false
            }
        }

        PlayerModalWindow(
            title = "Audio & Subtitles",
            heightDp = 540,
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Audio Track", style = MaterialTheme.typography.labelLarge)
                if (audioTracks.isEmpty()) {
                    Text("Default audio track", style = MaterialTheme.typography.bodySmall)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        audioTracks.forEach { track ->
                            FilterChip(
                                selected = selectedAudioTrackId == track.id,
                                onClick = {
                                    markTrackSwitch()
                                    selectedAudioTrackId = track.id
                                    scope.launch(Dispatchers.IO) { mpvController?.setAudioTrack(track.id) }
                                },
                                label = { Text(track.displayName()) },
                            )
                        }
                    }
                }

                Text(
                    text = String.format("Subtitle Timing Sync (%+.1fs)", subtitleDelayUs / 1_000_000.0),
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { shiftSubtitleDelay(-500_000L) },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("-0.5s (G)")
                    }
                    OutlinedButton(
                        onClick = { shiftSubtitleDelay(0L) },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Reset (0s)")
                    }
                    OutlinedButton(
                        onClick = { shiftSubtitleDelay(500_000L) },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("+0.5s (B)")
                    }
                }

                Text("Subtitles", style = MaterialTheme.typography.labelLarge)
                if (subtitleTracks.isEmpty() && currentSubtitles.isEmpty()) {
                    Text("No subtitle tracks loaded", style = MaterialTheme.typography.bodySmall)
                }
                val duplicateSubLabels = subtitleTracks.groupingBy { it.displayName() }.eachCount()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedSubtitleTrackId == -1 && activeSubtitle == null,
                        onClick = {
                            markTrackSwitch()
                            selectedSubtitleTrackId = -1
                            activeSubtitle = null
                            scope.launch(Dispatchers.IO) { mpvController?.setSubtitleTrack(-1) }
                        },
                        label = { Text("Off") },
                    )
                    subtitleTracks.forEach { track ->
                        val baseLabel = track.displayName()
                        val trackLabel = if ((duplicateSubLabels[baseLabel] ?: 0) > 1) "$baseLabel #${track.id}" else baseLabel
                        FilterChip(
                            selected = selectedSubtitleTrackId == track.id,
                            onClick = {
                                markTrackSwitch()
                                selectedSubtitleTrackId = track.id
                                scope.launch(Dispatchers.IO) { mpvController?.setSubtitleTrack(track.id) }
                            },
                            label = { Text(trackLabel) },
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val file = pickLocalSubtitleFile()
                            if (file != null) {
                                scope.launch {
                                    val localSub = newSubtitleFile(lang = file.name, url = file.absolutePath)
                                    if (currentSubtitles.none { it.url == localSub.url }) {
                                        currentSubtitles = currentSubtitles + localSub
                                    }
                                    markTrackSwitch()
                                    activeSubtitle = localSub
                                    mpvController?.addExternalSubtitle(file.absolutePath)
                                }
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("+ Load .srt / .vtt")
                    }
                }

                if (currentSubtitles.isNotEmpty()) {
                    Text("External / Local Subtitles", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        currentSubtitles.forEach { sub ->
                            FilterChip(
                                selected = activeSubtitle?.url == sub.url,
                                onClick = {
                                    markTrackSwitch()
                                    activeSubtitle = sub
                                    mpvController?.addExternalSubtitle(sub.url)
                                },
                                label = { Text(sub.lang) },
                            )
                        }
                    }
                }

                Text("Download Subtitles from Internet (.srt)", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = subQuery,
                        onValueChange = { subQuery = it },
                        placeholder = { Text("Movie or series title...") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f),
                    )
                    WhiteButton(text = if (searchingOnlineSubs) "Searching..." else "Search") {
                        if (!searchingOnlineSubs && subQuery.isNotBlank()) {
                            scope.launch {
                                searchingOnlineSubs = true
                                onlineSubStatus = "Searching OpenSubtitles..."
                                DesktopSubtitleDownloader.searchOnline(subQuery)
                                    .onSuccess { list ->
                                        onlineSubResults = list
                                        onlineSubStatus = if (list.isEmpty()) {
                                            "No subtitles found. Try a shorter title or Browse OpenSubtitles."
                                        } else {
                                            "Found ${list.size} subtitles"
                                        }
                                    }
                                    .onFailure { err ->
                                        onlineSubStatus = "Search failed (${err.message ?: "Network error"}). Try Browser."
                                    }
                                searchingOnlineSubs = false
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            DesktopUpdateChecker.openUpdateUrl(
                                DesktopSubtitleDownloader.browserSearchUrl(subQuery),
                            )
                        },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Browser")
                    }
                }
                onlineSubStatus?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                onlineSubResults.forEach { item ->
                    val isDownloading = downloadingSubUrl == item.downloadUrl
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.fileName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${item.language} • ${item.format.uppercase()} • ${item.downloads} downloads",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            WhiteButton(text = if (isDownloading) "Applying..." else "Apply") {
                                if (!isDownloading) {
                                    scope.launch {
                                        downloadingSubUrl = item.downloadUrl
                                        DesktopSubtitleDownloader.downloadSubtitle(item)
                                            .onSuccess { srtFile ->
                                                val subFile = newSubtitleFile(
                                                    lang = "${item.language} (${srtFile.name})",
                                                    url = srtFile.absolutePath,
                                                )
                                                if (currentSubtitles.none { it.url == subFile.url }) {
                                                    currentSubtitles = currentSubtitles + subFile
                                                }
                                                markTrackSwitch()
                                                activeSubtitle = subFile
                                                mpvController?.addExternalSubtitle(srtFile.absolutePath)
                                                onlineSubStatus = "Applied: ${srtFile.name}"
                                            }
                                            .onFailure { err ->
                                                onlineSubStatus = "Download failed: ${err.message}"
                                            }
                                        downloadingSubUrl = null
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // In-player Playback Speed Dialog
    if (activeDialog == PlayerDialogType.Speed) {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        PlayerModalWindow(
            title = "Playback Speed",
            heightDp = 240,
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                speeds.forEach { rate ->
                    FilterChip(
                        selected = playbackRate == rate,
                        onClick = {
                            playbackRate = rate
                            speedPref.set(rate)
                            mpvController?.setSpeed(rate)
                            activeDialog = PlayerDialogType.None
                        },
                        label = { Text("${rate}x") },
                    )
                }
            }
        }
    }

    // Keyboard Shortcuts Cheat Sheet Dialog
    if (activeDialog == PlayerDialogType.Shortcuts) {
        val shortcuts = remember {
            listOf(
                "Space / K" to "Play / Pause",
                "← / J" to "Rewind 10s",
                "→ / L" to "Forward 10s",
                "↑ / ↓" to "Volume +5% / -5%",
                "M" to "Mute / Unmute",
                "F / Esc" to "Toggle / Exit Fullscreen",
                "[ / ]" to "Speed -0.25x / +0.25x",
                "A" to "Cycle Aspect Ratio",
                "P / N" to "Previous / Next Episode",
                "S" to "Switch Stream Source",
                "E" to "Open Episodes List",
                "C" to "Audio & Subtitles",
                "G / B" to "Subtitle Sync -0.5s / +0.5s",
                "T" to "Always on Top (Pin)",
                "F12" to "Save Video Snapshot",
                "X" to "Lock / Unlock Controls",
                "H / ?" to "Show / Hide Shortcuts",
            )
        }
        PlayerModalWindow(
            title = "Player Keyboard Shortcuts",
            heightDp = 460,
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(shortcuts) { (keyLabel, actionLabel) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(actionLabel, style = MaterialTheme.typography.bodyMedium)
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        ) {
                            Text(
                                text = keyLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTopBarOverlay(
    parentWin: java.awt.Window,
    parentBounds: java.awt.Rectangle,
    isFullscreen: Boolean,
    currentTitle: String,
    subtitleLine: String,
    highlightSubtitle: Boolean,
    primaryAccent: Color,
    episodesCount: Int,
    sourcesCount: Int,
    playbackRate: Float,
    aspectLabel: String,
    isAlwaysOnTop: Boolean,
    onBack: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenTracks: () -> Unit,
    onOpenSpeed: () -> Unit,
    onCycleAspect: () -> Unit,
    onTogglePin: () -> Unit,
    onSnapshot: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onOpenParty: () -> Unit = {},
    onMinimizeWindow: () -> Unit,
) {
    val topHeightPx = 56
    FloatingHudJWindow(
        parentWin = parentWin,
        height = topHeightPx,
        alignBottom = false,
        isFullscreen = isFullscreen,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD9101012))
                .then(
                    if (!isFullscreen) {
                        var dragStartMouse by remember { mutableStateOf<Point?>(null) }
                        var dragStartWin by remember { mutableStateOf<Point?>(null) }
                        Modifier.pointerInput(parentWin) {
                            detectDragGestures(
                                onDragStart = {
                                    dragStartMouse = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                                    dragStartWin = parentWin.location
                                },
                                onDragEnd = {
                                    dragStartMouse = null
                                    dragStartWin = null
                                },
                                onDragCancel = {
                                    dragStartMouse = null
                                    dragStartWin = null
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val startM = dragStartMouse ?: return@detectDragGestures
                                    val startW = dragStartWin ?: return@detectDragGestures
                                    val nowM = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return@detectDragGestures
                                    parentWin.setLocation(
                                        startW.x + (nowM.x - startM.x),
                                        startW.y + (nowM.y - startM.y),
                                    )
                                },
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                PlayerPillButton(label = "← Back", onClick = onBack)
                Column {
                    Text(
                        text = currentTitle,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleLine,
                        color = if (highlightSubtitle) primaryAccent else Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (episodesCount > 0) {
                    PlayerPillButton(label = "Episodes ($episodesCount)", onClick = onOpenEpisodes)
                }
                PlayerPillButton(label = "Sources ($sourcesCount)", onClick = onOpenSources)
                PlayerPillButton(label = "Audio / Subs", onClick = onOpenTracks)
                PlayerPillButton(label = "${playbackRate}x", onClick = onOpenSpeed)
                PlayerPillButton(label = aspectLabel, onClick = onCycleAspect)
                PlayerPillButton(label = if (isAlwaysOnTop) "Pinned" else "Pin", onClick = onTogglePin)
                PlayerPillButton(label = "Party", onClick = onOpenParty)
                PlayerPillButton(label = "📷", onClick = onSnapshot)
                PlayerPillButton(label = "?", onClick = onOpenShortcuts)
                PlayerPillButton(label = "─", onClick = onMinimizeWindow)
            }
        }
    }
}

@Composable
private fun PlayerBottomBarOverlay(
    parentWin: java.awt.Window,
    parentBounds: java.awt.Rectangle,
    primaryAccent: Color,
    isLocked: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    currentTimeMs: Long,
    bufferedTimeMs: Long,
    totalTimeMs: Long,
    seekSliderPos: Float,
    bufferedSliderPos: Float,
    isSeeking: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    volume: Int,
    isMuted: Boolean,
    isFullscreen: Boolean,
    onUnlock: () -> Unit,
    onSeekPreview: (Float) -> Unit,
    onSeekCommit: () -> Unit,
    onPrevious: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onLock: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val bottomHeightPx = if (isLocked) 48 else 104
    FloatingHudJWindow(
        parentWin = parentWin,
        height = bottomHeightPx,
        alignBottom = true,
        isFullscreen = isFullscreen,
    ) {
        if (isLocked) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD9101012))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPillButton(label = "🔒 Locked — Click to Unlock (X)", onClick = onUnlock)
            }
        } else {
            val bufAheadSec = ((bufferedTimeMs - currentTimeMs) / 1000L).coerceAtLeast(0L)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD9101012))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // YouTube / Netflix style seek bar with buffered ahead track & scrub timestamp tooltip
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (isSeeking && totalTimeMs > 0L) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xEE181A22))
                                .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = formatMillis((seekSliderPos * totalTimeMs).toLong()),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        onSeekPreview(frac)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        onSeekPreview(frac)
                                    },
                                    onDragEnd = { onSeekCommit() },
                                    onDragCancel = { onSeekCommit() },
                                )
                            }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        if (ev.type == PointerEventType.Press) {
                                            val pos = ev.changes.firstOrNull()?.position
                                            if (pos != null && size.width > 0) {
                                                val frac = (pos.x / size.width).coerceIn(0f, 1f)
                                                onSeekPreview(frac)
                                            }
                                        } else if (ev.type == PointerEventType.Release && isSeeking) {
                                            onSeekCommit()
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        val trackHeight = if (isSeeking) 6.dp else 4.dp
                        // Unloaded base track
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(trackHeight)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.22f)),
                        )
                        // Buffered / loaded-ahead track (YouTube/Netflix style)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(bufferedSliderPos.coerceIn(0f, 1f))
                                .height(trackHeight)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.50f)),
                        )
                        // Played progress track
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(seekSliderPos.coerceIn(0f, 1f))
                                .height(trackHeight)
                                .clip(RoundedCornerShape(999.dp))
                                .background(primaryAccent),
                        )
                        // Thumb circle
                        Slider(
                            value = seekSliderPos,
                            onValueChange = onSeekPreview,
                            onValueChangeFinished = onSeekCommit,
                            colors = SliderDefaults.colors(
                                thumbColor = primaryAccent,
                                activeTrackColor = Color.Transparent,
                                inactiveTrackColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().height(22.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "${formatMillis(currentTimeMs)} / ${formatMillis(totalTimeMs)}",
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                        if (bufAheadSec >= 5L && !isBuffering) {
                            Text(
                                text = "+${bufAheadSec}s loaded",
                                color = Color.White.copy(alpha = 0.55f),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = primaryAccent,
                            )
                            Text(
                                text = "Buffering...",
                                color = Color.White.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (hasPrevious) {
                            PlayerCircleButton(label = "⏮", size = 34.dp, onClick = onPrevious)
                        }
                        PlayerCircleButton(label = "-10s", size = 38.dp, onClick = { onSeekBy(-10_000L) })
                        PlayerCircleButton(
                            label = if (isPlaying) "❚❚" else "▶",
                            size = 42.dp,
                            highlighted = true,
                            onClick = onTogglePlayPause,
                        )
                        PlayerCircleButton(label = "+10s", size = 38.dp, onClick = { onSeekBy(10_000L) })
                        PlayerPillButton(label = "+85s", onClick = { onSeekBy(85_000L) })
                        if (hasNext) {
                            PlayerCircleButton(label = "⏭", size = 34.dp, onClick = onNext)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PlayerPillButton(
                            label = if (isMuted || volume == 0) "🔇" else "🔊 $volume%",
                            onClick = onToggleMute,
                        )
                        Slider(
                            value = if (isMuted) 0f else volume / 100f,
                            onValueChange = onVolumeChange,
                            modifier = Modifier.width(96.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                            ),
                        )
                        PlayerPillButton(label = "🔒", onClick = onLock)
                        PlayerPillButton(
                            label = if (isFullscreen) "Exit Fullscreen" else "⛶ Fullscreen",
                            onClick = onToggleFullscreen,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingHudJWindow(
    parentWin: java.awt.Window,
    height: Int,
    alignBottom: Boolean,
    isFullscreen: Boolean,
    content: @Composable () -> Unit,
) {
    val currentContent by androidx.compose.runtime.rememberUpdatedState(content)
    val currentHeight by androidx.compose.runtime.rememberUpdatedState(height)
    val hudWindow = remember(parentWin) {
        javax.swing.JWindow(parentWin).apply {
            background = java.awt.Color(0x0D, 0x0E, 0x12)
            runCatching { opacity = 0.88f }
            focusableWindowState = true
            val panel = androidx.compose.ui.awt.ComposePanel().apply {
                background = java.awt.Color(0x0D, 0x0E, 0x12)
                setContent {
                    currentContent()
                }
            }
            contentPane.add(panel)
        }
    }
    fun syncBounds() {
        val b = parentWin.bounds
        val h = currentHeight.coerceAtLeast(20)
        val y = if (alignBottom) b.y + b.height - h else b.y
        hudWindow.setBounds(b.x, y, b.width.coerceAtLeast(100), h)
    }
    LaunchedEffect(hudWindow, height, alignBottom, isFullscreen) {
        syncBounds()
        if (!hudWindow.isVisible) {
            hudWindow.isVisible = true
        }
        setWindows11FullscreenBorder(hudWindow, isFullscreen)
    }
    DisposableEffect(hudWindow, parentWin) {
        syncBounds()
        val listener = object : java.awt.event.ComponentAdapter() {
            override fun componentMoved(e: java.awt.event.ComponentEvent?) = syncBounds()
            override fun componentResized(e: java.awt.event.ComponentEvent?) = syncBounds()
        }
        parentWin.addComponentListener(listener)
        onDispose {
            parentWin.removeComponentListener(listener)
            runCatching {
                hudWindow.isVisible = false
                hudWindow.dispose()
            }
        }
    }
}

@Composable
private fun PlayerModalWindow(
    title: String,
    heightDp: Int = 420,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    DialogWindow(
        onCloseRequest = onDismiss,
        title = title,
        undecorated = true,
        state = rememberDialogState(width = 560.dp, height = heightDp.dp),
        resizable = false,
    ) {
        LaunchedEffect(window) {
            enableWindows11DwmAnimations(window)
        }
        val shape = RoundedCornerShape(10.dp)
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), shape),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                WindowDraggableArea(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        TextButton(onClick = onDismiss) {
                            Text("✕", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    content()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(8.dp)) {
                            Text("Close")
                        }
                    }
                }
            }
        }
    }
}

private fun buildSubtitleSearchQuery(seriesName: String?, title: String): String {
    val cleanTitle = title
        .replace("•", " ")
        .replace("—", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    val cleanSeries = seriesName?.trim().orEmpty()
    if (cleanSeries.isBlank()) return cleanTitle
    return if (cleanTitle.contains(cleanSeries, ignoreCase = true)) {
        cleanTitle
    } else {
        "$cleanSeries $cleanTitle".trim()
    }
}

@Composable
private fun PlayerPillButton(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        onClick = onClick,
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun PlayerCircleButton(
    label: String,
    size: androidx.compose.ui.unit.Dp,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.size(size).clip(CircleShape),
        shape = CircleShape,
        color = if (highlighted) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
        onClick = onClick,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = Color.White,
                fontSize = if (highlighted) 16.sp else 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun pickLocalSubtitleFile(): File? = runCatching {
    val dialog = FileDialog(null as Frame?, "Select Subtitle (.srt, .vtt, .ass)", FileDialog.LOAD).apply {
        setFilenameFilter { _, name ->
            val lower = name.lowercase()
            lower.endsWith(".srt") || lower.endsWith(".vtt") || lower.endsWith(".ass") ||
                lower.endsWith(".ssa") || lower.endsWith(".sub")
        }
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val fileName = dialog.file ?: return null
    File(dir, fileName).takeIf { it.exists() && it.isFile }
}.getOrNull()

private fun formatMillis(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000L
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}
