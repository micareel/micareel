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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream4.compose.WhiteButton
import com.sun.jna.NativeLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.base.TrackDescription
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
) {
    val hasPreviousEpisode: Boolean get() = currentEpisodeIndex > 0
    val hasNextEpisode: Boolean get() = currentEpisodeIndex in 0 until episodes.lastIndex
}

private object VlcNativeLoader {
    @Volatile
    private var initialized = false

    fun ensureLoaded(): Boolean {
        if (initialized) return true
        val discovered = runCatching { NativeDiscovery().discover() }.getOrDefault(false)
        if (!discovered) {
            listOf(
                "C:\\Program Files\\VideoLAN\\VLC",
                "C:\\Program Files (x86)\\VideoLAN\\VLC",
            ).firstOrNull { File(it, "libvlc.dll").isFile }?.let { path ->
                NativeLibrary.addSearchPath("libvlc", path)
                NativeLibrary.addSearchPath("libvlccore", path)
            }
        }
        initialized = runCatching {
            val f = MediaPlayerFactory("--quiet")
            f.release()
            true
        }.getOrDefault(false)
        return initialized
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
) {
    var currentTitle by remember(request) { mutableStateOf(request.title) }
    var currentLinks by remember(request) { mutableStateOf(request.links) }
    var currentSubtitles by remember(request) { mutableStateOf(request.subtitles) }
    var activeLink by remember(request) { mutableStateOf(request.initialLink) }
    var activeSubtitle by remember(request) { mutableStateOf(request.initialSubtitle) }
    var currentEpIndex by remember(request) { mutableIntStateOf(request.currentEpisodeIndex) }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }

    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var totalTimeMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }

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

    LaunchedEffect(osdMessage) {
        if (osdMessage != null) {
            delay(1400)
            osdMessage = null
        }
    }

    fun bumpActivity() {
        lastActivityTick = System.currentTimeMillis()
        controlsVisible = true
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

    // Poll global cursor position because libvlc's child HWND consumes native WM_MOUSEMOVE events
    LaunchedEffect(Unit) {
        var lastPoint: Point? = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
        while (true) {
            delay(120)
            val currentPoint = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
            if (currentPoint != null && currentPoint != lastPoint) {
                lastPoint = currentPoint
                bumpActivity()
            }
        }
    }

    var audioTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var selectedAudioTrackId by remember { mutableIntStateOf(-1) }
    var subtitleTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var selectedSubtitleTrackId by remember { mutableIntStateOf(-1) }
    var subtitleDelayUs by remember { mutableLongStateOf(0L) }

    val scope = rememberCoroutineScope()
    val playerFocusRequester = remember { FocusRequester() }
    val vlcReady = remember { VlcNativeLoader.ensureLoaded() }
    val factory = remember(vlcReady) {
        if (vlcReady) {
            runCatching {
                MediaPlayerFactory("--quiet", "--no-video-title-show", "--network-caching=1500")
            }.getOrNull()
        } else {
            null
        }
    }
    val mediaPlayer = remember(factory) {
        factory?.mediaPlayers()?.newEmbeddedMediaPlayer()
    }
    var canvasReady by remember { mutableStateOf(false) }
    val videoCanvas = remember {
        object : Canvas() {
            init {
                background = java.awt.Color.BLACK
                isFocusable = false
                addMouseMotionListener(object : MouseMotionAdapter() {
                    override fun mouseMoved(e: MouseEvent?) {
                        bumpActivity()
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
                    mediaPlayer?.audio()?.setVolume(nextVol)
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

    fun switchToEpisode(index: Int) {
        val ep = request.episodes.getOrNull(index) ?: return
        val src = request.source ?: return
        nextEpisodeCountdown = null
        activeDialog = PlayerDialogType.None
        isBuffering = true
        playerError = null
        mediaPlayer?.controls()?.stop()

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
                        activeSubtitle = extracted.subtitles.firstOrNull()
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

    // Manage mediaPlayer & factory lifecycle for the lifetime of the player screen only
    DisposableEffect(mediaPlayer) {
        if (mediaPlayer == null || factory == null) {
            playerError = "VLC runtime (libvlc.dll) not found. Please install VLC 64-bit."
            isBuffering = false
            return@DisposableEffect onDispose {}
        }

        val listener = object : MediaPlayerEventAdapter() {
            override fun playing(mp: MediaPlayer) {
                isPlaying = true
                isBuffering = false
                playerError = null
                fallbackNotice = null
                scope.launch(Dispatchers.IO) {
                    delay(300)
                    runCatching {
                        audioTracks = mp.audio().trackDescriptions()
                        selectedAudioTrackId = mp.audio().track()
                        val subs = mp.subpictures().trackDescriptions()
                        subtitleTracks = subs
                        var currentSubTrack = mp.subpictures().track()
                        if (preferredSubLang.equals("Off", ignoreCase = true)) {
                            mp.subpictures().setTrack(-1)
                            currentSubTrack = -1
                        } else if (!preferredSubLang.equals("Auto", ignoreCase = true)) {
                            val match = subs.firstOrNull {
                                it.id() >= 0 && (it.description() ?: "").contains(preferredSubLang, ignoreCase = true)
                            }
                            if (match != null) {
                                mp.subpictures().setTrack(match.id())
                                currentSubTrack = match.id()
                            }
                        }
                        selectedSubtitleTrackId = currentSubTrack
                    }
                }
            }

            override fun paused(mp: MediaPlayer) {
                isPlaying = false
            }

            override fun stopped(mp: MediaPlayer) {
                isPlaying = false
            }

            override fun finished(mp: MediaPlayer) {
                isPlaying = false
                if (currentEpIndex in 0 until request.episodes.lastIndex) {
                    nextEpisodeCountdown = 5
                }
            }

            override fun buffering(mp: MediaPlayer, newCache: Float) {
                isBuffering = newCache < 99f
            }

            override fun lengthChanged(mp: MediaPlayer, newLength: Long) {
                totalTimeMs = newLength.coerceAtLeast(0L)
            }

            override fun timeChanged(mp: MediaPlayer, newTime: Long) {
                if (!isSeeking) {
                    currentTimeMs = newTime.coerceAtLeast(0L)
                    if (totalTimeMs > 0) {
                        seekSliderPos = (newTime.toFloat() / totalTimeMs.toFloat()).coerceIn(0f, 1f)
                    }
                }
            }

            override fun error(mp: MediaPlayer) {
                val nextLink = currentLinks.firstOrNull { it.url !in triedUrls }
                if (nextLink != null) {
                    triedUrls = triedUrls + nextLink.url
                    isBuffering = true
                    playerError = null
                    fallbackNotice = "Source failed — switching to ${nextLink.name.ifBlank { nextLink.source }}..."
                    activeLink = nextLink
                } else {
                    isBuffering = false
                    isPlaying = false
                    fallbackNotice = null
                    playerError = "Playback error on ${activeLink.name}. Try switching stream source."
                }
            }
        }

        mediaPlayer.events().addMediaPlayerEventListener(listener)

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
            runCatching {
                mediaPlayer.events().removeMediaPlayerEventListener(listener)
                mediaPlayer.controls().stop()
                mediaPlayer.release()
                factory.release()
            }
        }
    }

    // Attach video surface and start/switch media whenever Canvas HWND is ready and activeLink changes
    LaunchedEffect(mediaPlayer, activeLink, canvasReady) {
        val mp = mediaPlayer ?: return@LaunchedEffect
        val fac = factory ?: return@LaunchedEffect
        if (!canvasReady || !videoCanvas.isDisplayable) return@LaunchedEffect

        runCatching {
            mp.videoSurface().set(fac.videoSurfaces().newVideoSurface(videoCanvas))
        }.onFailure { err ->
            playerError = "Video surface error: ${err.message}"
            isBuffering = false
            return@LaunchedEffect
        }
        isBuffering = true
        playerError = null
        currentTimeMs = 0L
        totalTimeMs = 0L
        seekSliderPos = 0f

        val streamUrl = if (
            activeLink.isDash ||
            (activeLink.isM3u8 && activeLink.referer.isBlank() && activeLink.headers.isEmpty())
        ) {
            activeLink.url
        } else {
            LocalStreamProxy.registerStream(activeLink)
        }

        val options = mutableListOf<String>()
        val resumeMs = request.mediaItem?.let { libraryStore.getSavedPositionMs(it.url, currentEpIndex) } ?: 0L
        if (resumeMs > 5_000L) {
            options.add(":start-time=${resumeMs / 1000L}")
        }
        if (streamUrl == activeLink.url && activeLink.referer.isNotBlank()) {
            options.add(":http-referrer=${activeLink.referer}")
        }
        val ua = activeLink.headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        if (streamUrl == activeLink.url && !ua.isNullOrBlank()) {
            options.add(":http-user-agent=$ua")
        }
        activeSubtitle?.url?.takeIf { it.isNotBlank() }?.let { subUrl ->
            if (subUrl.startsWith("http://", ignoreCase = true) || subUrl.startsWith("https://", ignoreCase = true)) {
                options.add(":input-slave=$subUrl")
            } else {
                options.add(":sub-file=$subUrl")
            }
        }

        mp.media().play(streamUrl, *options.toTypedArray())
        mp.audio().setVolume(if (isMuted) 0 else volume)
        mp.controls().setRate(playbackRate)
        mp.video().setAspectRatio(aspectMode.vlcRatio)
    }

    fun togglePlayPause() {
        mediaPlayer?.controls()?.pause()
    }

    fun seekBy(deltaMs: Long) {
        val mp = mediaPlayer ?: return
        val target = (currentTimeMs + deltaMs).coerceIn(0L, totalTimeMs.coerceAtLeast(currentTimeMs + deltaMs))
        mp.controls().setTime(target)
        currentTimeMs = target
    }

    val hasPrevious = currentEpIndex > 0
    val hasNext = currentEpIndex in 0 until request.episodes.lastIndex

    fun adjustVolume(delta: Int) {
        isMuted = false
        volume = (volume + delta).coerceIn(0, 100)
        volumePref.set(volume)
        mediaPlayer?.audio()?.setVolume(volume)
    }

    fun adjustSpeed(delta: Float) {
        playbackRate = (playbackRate + delta).coerceIn(0.25f, 3.0f)
        speedPref.set(playbackRate)
        mediaPlayer?.controls()?.setRate(playbackRate)
    }

    fun cycleAspectRatio() {
        val modes = PlayerAspectMode.entries
        aspectMode = modes[(aspectMode.ordinal + 1) % modes.size]
        aspectPref.set(aspectMode.name)
        mediaPlayer?.video()?.setAspectRatio(aspectMode.vlcRatio)
    }

    fun takeSnapshot() {
        val mp = mediaPlayer ?: return
        val outDir = File(System.getProperty("user.home"), "Pictures/MicaReel").apply { mkdirs() }
        val outFile = File(outDir, "MicaReel_${System.currentTimeMillis()}.png")
        val saved = runCatching { mp.snapshots().save(outFile) }.getOrDefault(false)
        osdMessage = if (saved) {
            "Snapshot saved: ${outFile.name}"
        } else {
            "Snapshot unavailable"
        }
    }

    fun shiftSubtitleDelay(deltaUs: Long) {
        subtitleDelayUs = if (deltaUs == 0L) 0L else (subtitleDelayUs + deltaUs).coerceIn(-30_000_000L, 30_000_000L)
        mediaPlayer?.subpictures()?.setDelay(subtitleDelayUs)
        val secs = subtitleDelayUs / 1_000_000.0
        osdMessage = if (subtitleDelayUs == 0L) {
            "Subtitle Sync: 0.0s"
        } else {
            String.format("Subtitle Sync: %+.1fs", secs)
        }
    }

    fun handleKeyCode(keyCode: Int): Boolean {
        bumpActivity()
        if (keyCode == AwtKeyEvent.VK_X) {
            isLocked = !isLocked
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
            AwtKeyEvent.VK_SPACE, AwtKeyEvent.VK_K -> { togglePlayPause(); true }
            AwtKeyEvent.VK_LEFT, AwtKeyEvent.VK_J -> { seekBy(-10_000L); true }
            AwtKeyEvent.VK_RIGHT, AwtKeyEvent.VK_L -> { seekBy(10_000L); true }
            AwtKeyEvent.VK_UP -> { adjustVolume(5); osdMessage = "Volume: $volume%"; true }
            AwtKeyEvent.VK_DOWN -> { adjustVolume(-5); osdMessage = "Volume: $volume%"; true }
            AwtKeyEvent.VK_M -> {
                isMuted = !isMuted
                mediaPlayer?.audio()?.setVolume(if (isMuted) 0 else volume)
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
            AwtKeyEvent.VK_S -> { activeDialog = PlayerDialogType.Sources; true }
            AwtKeyEvent.VK_E -> { if (request.episodes.isNotEmpty()) activeDialog = PlayerDialogType.Episodes; true }
            AwtKeyEvent.VK_C -> { activeDialog = PlayerDialogType.Tracks; true }
            AwtKeyEvent.VK_H, AwtKeyEvent.VK_SLASH -> {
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

    DisposableEffect(Unit) {
        val awtListener = AWTEventListener { event ->
            val keyEvent = event as? AwtKeyEvent ?: return@AWTEventListener
            if (keyEvent.id == AwtKeyEvent.KEY_PRESSED) {
                if (handleKeyCode(keyEvent.keyCode)) {
                    keyEvent.consume()
                }
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(awtListener, AWTEvent.KEY_EVENT_MASK)
        onDispose {
            Toolkit.getDefaultToolkit().removeAWTEventListener(awtListener)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(playerFocusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Move) { bumpActivity() }
            .onPointerEvent(PointerEventType.Press) { bumpActivity() },
    ) {
        // Top Bar (animated slide + fade, auto-hides after 2.5s and hidden when locked)
        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
            exit = fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 2 },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF101012))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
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
                        val qualityLabel = Qualities.getStringByInt(activeLink.quality).ifBlank { "${activeLink.quality}p" }
                        Text(
                            text = fallbackNotice ?: "${activeLink.name} • $qualityLabel",
                            color = if (fallbackNotice != null) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (request.episodes.isNotEmpty()) {
                        PlayerPillButton(
                            label = "Episodes (${request.episodes.size})",
                            onClick = { activeDialog = PlayerDialogType.Episodes },
                        )
                    }
                    PlayerPillButton(
                        label = "Sources (${currentLinks.size})",
                        onClick = { activeDialog = PlayerDialogType.Sources },
                    )
                    PlayerPillButton(
                        label = "Audio / Subs",
                        onClick = { activeDialog = PlayerDialogType.Tracks },
                    )
                    PlayerPillButton(
                        label = "${playbackRate}x",
                        onClick = { activeDialog = PlayerDialogType.Speed },
                    )
                    PlayerPillButton(
                        label = aspectMode.label,
                        onClick = { cycleAspectRatio(); osdMessage = "Aspect: ${aspectMode.label}" },
                    )
                    PlayerPillButton(
                        label = if (isAlwaysOnTop) "Pinned" else "Pin",
                        onClick = {
                            onToggleAlwaysOnTop()
                            osdMessage = if (!isAlwaysOnTop) "Always on Top: ON" else "Always on Top: OFF"
                        },
                    )
                    PlayerPillButton(
                        label = "📷",
                        onClick = { takeSnapshot() },
                    )
                    PlayerPillButton(
                        label = "?",
                        onClick = { activeDialog = PlayerDialogType.Shortcuts },
                    )
                }
            }
        }

        // Hardware-Accelerated Video Surface (Zero-Jitter Direct3D/OpenGL Canvas)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black),
        ) {
            if (vlcReady && playerError == null) {
                SwingPanel(
                    factory = { videoCanvas },
                    modifier = Modifier.fillMaxSize(),
                )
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
                        if (!vlcReady) {
                            WhiteButton(text = "Download VLC") {
                                DesktopUpdateChecker.openUpdateUrl("https://www.videolan.org/vlc/")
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
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Next Episode in ${seconds}s",
                                color = MaterialTheme.colorScheme.primary,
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

        // Bottom Transport & Seekbar (animated slide + fade, auto-hides after 2.5s)
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
            exit = fadeOut(tween(220)) + slideOutVertically(tween(220)) { it / 2 },
        ) {
            if (isLocked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF101012))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    PlayerPillButton(
                        label = "🔒 Locked — Click to Unlock (X)",
                        onClick = { isLocked = false; bumpActivity() },
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF101012))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Slider(
                        value = seekSliderPos,
                        onValueChange = { fraction ->
                            isSeeking = true
                            seekSliderPos = fraction
                        },
                        onValueChangeFinished = {
                            if (totalTimeMs > 0) {
                                val target = (seekSliderPos * totalTimeMs).toLong()
                                mediaPlayer?.controls()?.setTime(target)
                                currentTimeMs = target
                            }
                            isSeeking = false
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                        ),
                        modifier = Modifier.fillMaxWidth().height(24.dp),
                    )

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
                            )
                            if (isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (hasPrevious) {
                                PlayerCircleButton(
                                    label = "⏮",
                                    size = 34.dp,
                                    onClick = { switchToEpisode(currentEpIndex - 1) },
                                )
                            }
                            PlayerCircleButton(label = "-10s", size = 38.dp, onClick = { seekBy(-10_000L) })
                            PlayerCircleButton(
                                label = if (isPlaying) "❚❚" else "▶",
                                size = 42.dp,
                                highlighted = true,
                                onClick = ::togglePlayPause,
                            )
                            PlayerCircleButton(label = "+10s", size = 38.dp, onClick = { seekBy(10_000L) })
                            if (hasNext) {
                                PlayerCircleButton(
                                    label = "⏭",
                                    size = 34.dp,
                                    onClick = { switchToEpisode(currentEpIndex + 1) },
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PlayerPillButton(
                                label = if (isMuted || volume == 0) "🔇" else "🔊 $volume%",
                                onClick = {
                                    isMuted = !isMuted
                                    mediaPlayer?.audio()?.setVolume(if (isMuted) 0 else volume)
                                },
                            )
                            Slider(
                                value = if (isMuted) 0f else volume / 100f,
                                onValueChange = { v ->
                                    isMuted = false
                                    volume = (v * 100).toInt().coerceIn(0, 100)
                                    volumePref.set(volume)
                                    mediaPlayer?.audio()?.setVolume(volume)
                                },
                                modifier = Modifier.width(96.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                                ),
                            )
                            PlayerPillButton(
                                label = "🔒",
                                onClick = { isLocked = true },
                            )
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

    // Episodes Switcher Dialog
    if (activeDialog == PlayerDialogType.Episodes) {
        PlayerModalWindow(
            title = "Episodes (${request.episodes.size})",
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            LazyColumn(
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

    // In-player Source Switcher Dialog
    if (activeDialog == PlayerDialogType.Sources) {
        PlayerModalWindow(
            title = "Switch Stream Source (${currentLinks.size})",
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(currentLinks) { _, link ->
                    val selected = link.url == activeLink.url && link.name == activeLink.name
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
                            if (selected) Text("Active", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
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
                                selected = selectedAudioTrackId == track.id(),
                                onClick = {
                                    selectedAudioTrackId = track.id()
                                    mediaPlayer?.audio()?.setTrack(track.id())
                                },
                                label = { Text(track.description() ?: "Track ${track.id()}") },
                            )
                        }
                    }
                }

                Text("Preferred Subtitle Language", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Auto", "English", "Hindi", "Off").forEach { langOpt ->
                        FilterChip(
                            selected = preferredSubLang.equals(langOpt, ignoreCase = true),
                            onClick = {
                                preferredSubLang = langOpt
                                preferredSubLangPref.set(langOpt)
                            },
                            label = { Text(langOpt) },
                        )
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

                Text("Embedded Subtitles", style = MaterialTheme.typography.labelLarge)
                if (subtitleTracks.isEmpty() && currentSubtitles.isEmpty()) {
                    Text("No subtitle tracks loaded", style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedSubtitleTrackId == -1 && activeSubtitle == null,
                        onClick = {
                            selectedSubtitleTrackId = -1
                            activeSubtitle = null
                            mediaPlayer?.subpictures()?.setTrack(-1)
                        },
                        label = { Text("Off") },
                    )
                    subtitleTracks.forEach { track ->
                        FilterChip(
                            selected = selectedSubtitleTrackId == track.id(),
                            onClick = {
                                selectedSubtitleTrackId = track.id()
                                mediaPlayer?.subpictures()?.setTrack(track.id())
                            },
                            label = { Text(track.description() ?: "Sub ${track.id()}") },
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val file = pickLocalSubtitleFile()
                            if (file != null) {
                                val localSub = SubtitleFile(lang = file.name, url = file.absolutePath)
                                if (currentSubtitles.none { it.url == localSub.url }) {
                                    currentSubtitles = currentSubtitles + localSub
                                }
                                activeSubtitle = localSub
                                mediaPlayer?.subpictures()?.setSubTitleFile(file)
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
                                    activeSubtitle = sub
                                    val localFile = File(sub.url)
                                    if (localFile.isFile) {
                                        mediaPlayer?.subpictures()?.setSubTitleFile(localFile)
                                    } else {
                                        mediaPlayer?.subpictures()?.setSubTitleUri(sub.url)
                                    }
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
                                                val subFile = SubtitleFile(
                                                    lang = "${item.language} (${srtFile.name})",
                                                    url = srtFile.absolutePath,
                                                )
                                                if (currentSubtitles.none { it.url == subFile.url }) {
                                                    currentSubtitles = currentSubtitles + subFile
                                                }
                                                activeSubtitle = subFile
                                                mediaPlayer?.subpictures()?.setSubTitleFile(srtFile)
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
                            mediaPlayer?.controls()?.setRate(rate)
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
