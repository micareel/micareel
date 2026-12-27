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
}

/** Movies and episodes are never this short. */
private const val PLACEHOLDER_CLIP_MS = 60_000L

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
    /** Set for merged shows. More links can arrive during playback. */
    val linkSession: MergedLinkSession? = null,
) {
    val hasPreviousEpisode: Boolean get() = currentEpisodeIndex > 0
    val hasNextEpisode: Boolean get() = currentEpisodeIndex in 0 until episodes.lastIndex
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
    val showUrl = request.mediaItem?.url
    fun savedChoice(): TrackChoice? = showUrl?.let { libraryStore.getTrackChoice(it) }

    /** The subtitle file to start with: what the viewer chose for this show before, else [default]. */
    fun startSubtitle(files: List<SubtitleFile>, episodeIndex: Int, default: SubtitleFile?): SubtitleFile? {
        val choice = savedChoice() ?: return default
        if (choice.subtitlesOff) return null
        val saved = choice.subtitle ?: return default
        if (saved.localFile != null && saved.localEpisode == episodeIndex && File(saved.localFile).isFile) {
            @Suppress("DEPRECATION_ERROR", "DEPRECATION")
            return SubtitleFile(lang = saved.title, url = saved.localFile)
        }
        return TrackChoices.subtitleFile(files, choice, episodeIndex) ?: default
    }
    // Another subtitle than the first one was picked before the player was opened
    val pickedBeforeStart = request.initialSubtitle != request.subtitles.firstOrNull()
    var activeSubtitle by remember(request) {
        mutableStateOf(
            if (pickedBeforeStart) request.initialSubtitle
            else startSubtitle(request.subtitles, request.currentEpisodeIndex, request.initialSubtitle)
        )
    }
    var currentEpIndex by remember(request) { mutableIntStateOf(request.currentEpisodeIndex) }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var fileLoaded by remember(request) { mutableStateOf(false) }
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
    var linkSession by remember(request) { mutableStateOf(request.linkSession) }
    var waitingForLink by remember(request) { mutableStateOf(false) }
    var loadingEpisode by remember(request) { mutableStateOf(false) }
    var pickedByUser by remember(request) { mutableStateOf<String?>(null) }
    var osdMessage by remember { mutableStateOf<String?>(null) }
    var nextEpisodeCountdown by remember { mutableStateOf<Int?>(null) }
    var creditsDismissed by remember(request) { mutableStateOf(false) }
    var countdownCancelled by remember(request) { mutableStateOf(false) }
    var chapterSegments by remember(request) { mutableStateOf<List<SkipSegment>>(emptyList()) }
    var onlineSegments by remember(request) { mutableStateOf<List<SkipSegment>>(emptyList()) }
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

    fun saveAudioChoice(track: MpvTrack, all: List<MpvTrack>) {
        val url = showUrl ?: return
        libraryStore.updateTrackChoice(url) {
            it.copy(audio = SavedTrack(track.title, track.lang, all.indexOfFirst { t -> t.id == track.id }, all.size))
        }
    }

    /** Null means subtitles off */
    fun saveSubtitleChoice(subtitle: SavedTrack?) {
        val url = showUrl ?: return
        libraryStore.updateTrackChoice(url) { it.copy(subtitle = subtitle, subtitlesOff = subtitle == null) }
    }

    fun saveSubtitleFileChoice(file: SubtitleFile) {
        val isLocal = File(file.url).isAbsolute && File(file.url).isFile
        saveSubtitleChoice(
            SavedTrack(
                title = file.lang,
                localFile = file.url.takeIf { isLocal },
                localEpisode = if (isLocal) currentEpIndex else -1,
            )
        )
    }

    LaunchedEffect(request) {
        if (pickedBeforeStart) request.initialSubtitle?.let { saveSubtitleFileChoice(it) } ?: saveSubtitleChoice(null)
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
                    episodeCount = request.episodes.size,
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

    fun linkLabel(link: ExtractorLink): String =
        listOfNotNull(linkSession?.sourceOf(link.url)?.displayName, link.name.ifBlank { link.source }).joinToString(": ")

    /** Moves on to the next source, or waits for one while other extensions are still being asked. */
    fun tryNextLink(reason: String, failMessage: String) {
        val session = linkSession
        // While waiting, the failure of the current link was already counted
        if (!waitingForLink) session?.reportResult(activeLink.url, worked = false)
        val nextLink = currentLinks.firstOrNull { it.url !in triedUrls }
        when {
            nextLink != null -> {
                waitingForLink = false
                triedUrls = triedUrls + nextLink.url
                isBuffering = true
                playerError = null
                fallbackNotice = "$reason${linkLabel(nextLink)} (${triedUrls.size}/${currentLinks.size})..."
                if (session != null) activeSubtitle = session.subtitlesFor(nextLink.url).let { startSubtitle(it, currentEpIndex, it.firstOrNull()) }
                activeLink = nextLink
            }
            session != null && !session.finished.value -> {
                waitingForLink = true
                isBuffering = true
                playerError = null
                fallbackNotice = "Looking for another source..."
            }
            else -> {
                waitingForLink = false
                isBuffering = false
                isPlaying = false
                fallbackNotice = null
                playerError = failMessage
            }
        }
    }

    // Merged shows: add the links of slower extensions as they arrive
    LaunchedEffect(linkSession) {
        val session = linkSession ?: return@LaunchedEffect
        kotlinx.coroutines.flow.combine(session.links, session.finished) { links, finished -> links to finished }
            .collect { (links, finished) ->
                currentLinks = links.map { it.link }
                currentSubtitles = (currentSubtitles + session.subtitlesFor(activeLink.url)).distinctBy { it.url }
                if (waitingForLink && (finished || currentLinks.any { it.url !in triedUrls })) {
                    tryNextLink("Trying ", "None of the ${currentLinks.size} links worked. No other extension has this one.")
                }
            }
    }
    // Counts as working only after a few seconds, so that placeholder clips do not
    LaunchedEffect(linkSession, activeLink, fileLoaded) {
        if (linkSession == null || !fileLoaded) return@LaunchedEffect
        delay(5_000)
        linkSession?.reportResult(activeLink.url, worked = true)
    }
    DisposableEffect(linkSession) {
        val session = linkSession
        onDispose { session?.close() }
    }

    fun switchToEpisode(index: Int) {
        val ep = request.episodes.getOrNull(index) ?: return
        val src = request.source ?: return
        nextEpisodeCountdown = null
        creditsDismissed = false
        countdownCancelled = false
        chapterSegments = emptyList()
        onlineSegments = emptyList()
        activeDialog = PlayerDialogType.None
        fileLoaded = false
        isBuffering = true
        playerError = null
        currentTimeMs = 0L
        totalTimeMs = 0L
        seekSliderPos = 0f
        lastKnownPlayingPosMs = 0L
        waitingForLink = false
        loadingEpisode = true
        linkSession?.close()
        linkSession = null
        mpvController?.stop()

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
                        val defaultSubtitle = extracted.subtitles.firstOrNull {
                            val l = it.lang.lowercase()
                            l.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(l)
                        } ?: extracted.subtitles.firstOrNull()
                        activeSubtitle = startSubtitle(extracted.subtitles, index, defaultSubtitle)
                        triedUrls = setOf(first.url)
                        fallbackNotice = null
                        linkSession = extracted.session
                        activeLink = first
                    }
                }
                .onFailure { err ->
                    isBuffering = false
                    playerError = err.message ?: "Failed to load episode"
                }
            loadingEpisode = false
        }
    }

    LaunchedEffect(nextEpisodeCountdown, activeDialog) {
        val count = nextEpisodeCountdown ?: return@LaunchedEffect
        // Waits while a menu is open
        if (activeDialog != PlayerDialogType.None) return@LaunchedEffect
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
                // Files of a download are named "video.kor Korean.m4a", only the language matters here
                val videoName = activeLink.takeIf { it.isLocalFile }?.let { File(it.url).nameWithoutExtension + "." }
                val aTracks = tracks.filter { it.type == "audio" }.map { track ->
                    val name = track.externalUrl?.let { File(it).nameWithoutExtension }
                    if (videoName != null && name != null && name.startsWith(videoName)) {
                        track.copy(title = name.removePrefix(videoName), lang = null)
                    } else {
                        track
                    }
                }
                // A separate file has no name inside the player, the list of the extension has it
                val fileNames = (currentSubtitles + listOfNotNull(activeSubtitle)).associate { it.url to it.lang }
                val sTracks = tracks.filter { it.type == "sub" }
                    .map { track -> fileNames[track.externalUrl]?.let { track.copy(title = it) } ?: track }
                val choice = savedChoice()
                val savedAudio = choice?.audio
                    ?.let { saved -> aTracks.getOrNull(TrackChoices.bestMatch(aTracks.map { it.title to it.lang }, saved)) }
                    // mpv would start with the first language of the alphabet
                    ?: activeLink.takeIf { it.isLocalFile }?.let { repository.downloads.mainAudioOf(it.url) }
                        ?.let { main -> aTracks.firstOrNull { it.externalUrl?.let(::File) == File(main) } }
                if (savedAudio != null && !savedAudio.selected) mp.setAudioTrack(savedAudio.id)
                audioTracks = aTracks
                selectedAudioTrackId = (savedAudio ?: aTracks.firstOrNull { it.selected } ?: aTracks.firstOrNull())?.id ?: -1
                chapterSegments = SkipTimes.fromChapters(mp.getChapters(), mp.getDurationMs())
                subtitleTracks = sTracks

                var currentSubTrack = sTracks.firstOrNull { it.selected }?.id ?: -1
                val savedSubtitle = choice?.subtitle
                val savedMatch = when {
                    savedSubtitle == null -> null
                    // The viewer's own file for this episode was loaded on purpose
                    savedSubtitle.localFile != null && savedSubtitle.localFile == activeSubtitle?.url ->
                        sTracks.firstOrNull { it.externalUrl == activeSubtitle?.url }
                    else -> sTracks.getOrNull(TrackChoices.bestMatch(sTracks.map { it.title to it.lang }, savedSubtitle))
                }
                if (choice?.subtitlesOff == true) {
                    mp.setSubtitleTrack(-1)
                    currentSubTrack = -1
                } else if (savedMatch != null) {
                    mp.setSubtitleTrack(savedMatch.id)
                    currentSubTrack = savedMatch.id
                } else if (preferredSubLang.equals("Off", ignoreCase = true)) {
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
            scope.launch { tryNextLink("Trying next source: ", "All ${currentLinks.size} sources failed. Try another provider.") }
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
                    episodeCount = request.episodes.size,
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
                // Some sites answer with a short "video was removed" clip instead of an error
                if (
                    linkSession != null && dur in 1L until PLACEHOLDER_CLIP_MS && activeLink.url != pickedByUser &&
                    currentLinks.any { it.url !in triedUrls }
                ) {
                    fileLoaded = false
                    tryNextLink("Only a short clip — trying ", "")
                    continue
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
                val eof = mp.isEofReached()
                isPlaying = !mp.isPaused() && !eof
                // The player stays on the last picture instead of reporting an end
                val ended = eof && !isSeeking && PlayerPrompts.isRealEnd(maxOf(currentTimeMs, lastKnownPlayingPosMs), dur)
                if (!ended) {
                    nextEpisodeCountdown = null
                    countdownCancelled = false
                    if (currentTimeMs < dur / 2) creditsDismissed = false
                } else if (nextEpisodeCountdown == null && !countdownCancelled && currentEpIndex in 0 until request.episodes.lastIndex) {
                    nextEpisodeCountdown = 5
                }
            } else {
                isBuffering = playerError == null && !fileLoaded
                isPlaying = false
            }
        }
    }

    // Auto-skip hung/dead sources ONLY if the initial load never completes within 15s
    // (Never interrupt or switch sources during normal mid-video buffering!)
    LaunchedEffect(activeLink, fileLoaded, playerError, loadingEpisode) {
        if (playerError != null || fileLoaded || loadingEpisode) return@LaunchedEffect
        delay(15_000)
        if (playerError == null && !fileLoaded && !waitingForLink) {
            tryNextLink("Source timed out — trying ", "All ${currentLinks.size} sources timed out or failed.")
        }
    }

    // Attach HWND, initialize libmpv once, and start/switch media whenever activeLink changes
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

        val streamUrl = activeLink.playableUrl()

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
                    val streamUrl = activeLink.playableUrl()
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

    val skipSegments = remember(chapterSegments, onlineSegments) {
        // Chapters belong to exactly this video, so they win
        chapterSegments + onlineSegments.filter { online -> chapterSegments.none { it.kind == online.kind } }
    }
    val prompt = when {
        !fileLoaded || playerError != null || isLocked && nextEpisodeCountdown == null -> null
        nextEpisodeCountdown != null -> PlayerPrompts.NextEpisode
        else -> PlayerPrompts.promptAt(currentTimeMs, totalTimeMs, skipSegments, hasNext)
            ?.takeUnless { it is PlayerPrompts.NextEpisode && (creditsDismissed || countdownCancelled) }
            // "Skip" stays for 10 seconds, later it comes back together with the controls
            ?.takeUnless { it is PlayerPrompts.Skip && currentTimeMs > it.segment.startMs + 10_000L && !controlsVisible }
    }

    val latestPrompt by androidx.compose.runtime.rememberUpdatedState(prompt)

    fun acceptPrompt() {
        when (val current = latestPrompt) {
            is PlayerPrompts.Skip -> {
                mpvController?.seekToMs(current.segment.endMs)
                currentTimeMs = current.segment.endMs
            }
            PlayerPrompts.NextEpisode -> switchToEpisode(currentEpIndex + 1)
            null -> Unit
        }
    }

    LaunchedEffect(request, currentEpIndex, fileLoaded, totalTimeMs > 60_000L) {
        val item = request.mediaItem ?: return@LaunchedEffect
        val src = request.source ?: return@LaunchedEffect
        if (!fileLoaded || totalTimeMs <= 60_000L) return@LaunchedEffect
        onlineSegments = repository.loadSkipSegments(src, item, request.episodes.getOrNull(currentEpIndex), totalTimeMs)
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
            AwtKeyEvent.VK_ENTER -> { if (prompt != null) { acceptPrompt(); true } else false }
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

    val currentHandleKeyCode by androidx.compose.runtime.rememberUpdatedState(
        // Not "::handleKeyCode": references to it are always equal, so the first one with its old values would stay
        @androidx.compose.runtime.DontMemoize { keyCode: Int -> handleKeyCode(keyCode) }
    )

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
    }

    if (parentWin != null && activeDialog == PlayerDialogType.None && prompt != null) {
        val bottomGap = if (controlsVisible) 90 else 0
        when (prompt) {
            is PlayerPrompts.Skip -> SkipPromptOverlay(parentWin, bottomGap, prompt.segment.kind.label, ::acceptPrompt)
            PlayerPrompts.NextEpisode -> {
                val next = request.episodes.getOrNull(currentEpIndex + 1)
                NextEpisodeOverlay(
                    parentWin = parentWin,
                    bottomGap = bottomGap,
                    episodeLabel = listOfNotNull(
                        next?.episode?.let { number -> next.season?.let { "S$it E$number" } ?: "Episode $number" },
                        next?.name?.takeIf { it.isNotBlank() },
                    ).joinToString(" • ").ifBlank { "Episode ${currentEpIndex + 2}" },
                    seconds = nextEpisodeCountdown,
                    onNext = ::acceptPrompt,
                    onDismiss = {
                        // "Watch credits" only hides the card, the countdown still comes at the end
                        if (nextEpisodeCountdown != null) countdownCancelled = true else creditsDismissed = true
                        nextEpisodeCountdown = null
                    },
                )
            }
        }
    }

    if (parentWin != null && controlsVisible && !isLocked && activeDialog == PlayerDialogType.None) {
        PlayerTopBarOverlay(
            parentWin = parentWin,
            parentBounds = parentBounds,
            isFullscreen = isFullscreen,
            currentTitle = currentTitle,
            subtitleLine = fallbackNotice ?: "${linkLabel(activeLink)} • ${Qualities.getStringByInt(activeLink.quality).ifBlank { "${activeLink.quality}p" }}",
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
            totalTimeMs = totalTimeMs,
            seekSliderPos = seekSliderPos,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            volume = volume,
            isMuted = isMuted,
            isFullscreen = isFullscreen,
            onUnlock = { isLocked = false; bumpActivity() },
            onSeekPreview = { fraction ->
                isSeeking = true
                seekSliderPos = fraction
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
        PlayerModalWindow(
            title = "Episodes (${request.episodes.size})",
            onDismiss = { activeDialog = PlayerDialogType.None },
        ) {
            ScrollColumn(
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
            ScrollColumn(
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
                            waitingForLink = false
                            pickedByUser = link.url
                            linkSession?.let { session ->
                                activeSubtitle = session.subtitlesFor(link.url).let { startSubtitle(it, currentEpIndex, it.firstOrNull()) }
                            }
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
                                Text("${linkSession?.sourceOf(link.url)?.displayName ?: link.source} • $q • ${link.type.name}", style = MaterialTheme.typography.bodySmall)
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
            val tracksScroll = rememberScrollState()
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 14.dp)
                    .verticalScroll(tracksScroll),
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
                                    saveAudioChoice(track, audioTracks)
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
                            saveSubtitleChoice(null)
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
                                saveSubtitleChoice(SavedTrack(track.title, track.lang, subtitleTracks.indexOf(track), subtitleTracks.size))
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
                                    saveSubtitleFileChoice(localSub)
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
                                    saveSubtitleFileChoice(sub)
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
                                                saveSubtitleFileChoice(subFile)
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
            VerticalBar(tracksScroll)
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
                "Enter" to "Skip Intro / Play Next Episode (when offered)",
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
            ScrollColumn(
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
    totalTimeMs: Long,
    seekSliderPos: Float,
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
    val bottomHeightPx = if (isLocked) 48 else 90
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD9101012))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Slider(
                    value = seekSliderPos,
                    onValueChange = onSeekPreview,
                    onValueChangeFinished = onSeekCommit,
                    colors = SliderDefaults.colors(
                        thumbColor = primaryAccent,
                        activeTrackColor = primaryAccent,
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
