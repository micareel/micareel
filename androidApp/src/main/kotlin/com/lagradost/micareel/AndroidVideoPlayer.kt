package com.lagradost.micareel

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.util.Rational
import android.util.TypedValue
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.net.URLEncoder

enum class AndroidResizeMode(val label: String, val mode: Int) {
    Fit("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    Fill("Fill", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    Zoom("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
}

enum class AndroidPlayerDialog {
    None,
    Sources,
    Tracks,
    Speed,
    Episodes,
    Party,
}

data class AndroidPlayerRequest(
    val title: String,
    val links: List<ExtractorLink>,
    val subtitles: List<SubtitleFile>,
    val initialLink: ExtractorLink,
    val initialSubtitle: SubtitleFile? = null,
    val seriesName: String? = null,
    val episodes: List<Episode> = emptyList(),
    val currentEpisodeIndex: Int = -1,
    val source: AndroidSource? = null,
    val mediaItem: SearchResponse? = null,
    val watchPartyCode: String? = null,
    val isWatchPartyHost: Boolean = false,
    val liveLinks: kotlinx.coroutines.flow.StateFlow<List<ExtractorLink>>? = null,
)

private fun nextUntriedAfterCurrentAndroid(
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

private fun sortLinksByQualityAndroid(links: List<ExtractorLink>): List<ExtractorLink> =
    links.distinctBy { it.url }
        .sortedWith(compareByDescending<ExtractorLink> { it.quality }.thenBy { it.name.lowercase() })

private data class AndroidSourceHealth(
    val ok: Boolean,
    val latencyMs: Long,
)

private suspend fun probeAndroidSourceHealth(link: ExtractorLink): AndroidSourceHealth =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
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
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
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
            AndroidSourceHealth(ok = code in 200..399, latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L))
        }.getOrElse {
            AndroidSourceHealth(ok = false, latencyMs = -1L)
        }
    }

data class Media3TrackOption(
    val group: Tracks.Group,
    val trackIndex: Int,
    val label: String,
    val selected: Boolean,
)

@OptIn(UnstableApi::class, ExperimentalLayoutApi::class)
@Composable
fun AndroidInbuiltPlayerScreen(
    request: AndroidPlayerRequest,
    repository: AndroidMediaRepository,
    libraryStore: AndroidLibraryStore,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()

    var currentTitle by remember(request) { mutableStateOf(request.title) }
    var currentLinks by remember(request) { mutableStateOf(sortLinksByQualityAndroid(request.links)) }
    var currentSubtitles by remember(request) { mutableStateOf(request.subtitles) }
    var currentEpIndex by remember(request) { mutableIntStateOf(request.currentEpisodeIndex) }
    var activeLink by remember(request) { mutableStateOf(request.initialLink) }
    var activeSubtitle by remember(request) { mutableStateOf(request.initialSubtitle) }

    LaunchedEffect(request.liveLinks) {
        val flow = request.liveLinks ?: return@LaunchedEffect
        flow.collect { incoming ->
            if (incoming.isNotEmpty() && currentEpIndex == request.currentEpisodeIndex) {
                currentLinks = sortLinksByQualityAndroid(currentLinks + incoming)
            }
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var hasReachedReady by remember(activeLink) { mutableStateOf(false) }
    var retriedCurrentLink by remember(activeLink) { mutableStateOf(false) }
    var autoEnglishApplied by remember(activeLink) { mutableStateOf(false) }
    var loadedEpisodeIndex by remember { mutableIntStateOf(request.currentEpisodeIndex) }
    var isSwitchingEpisode by remember { mutableStateOf(false) }
    var switchingLabel by remember { mutableStateOf("") }
    var playerError by remember { mutableStateOf<String?>(null) }
    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var bufferedTimeMs by remember { mutableLongStateOf(0L) }
    var lastValidPlaybackPosMs by remember(request, currentEpIndex) { mutableLongStateOf(0L) }
    var totalTimeMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }
    var bufferedSliderPos by remember { mutableFloatStateOf(0f) }

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(true) }
    var resizeMode by remember { mutableStateOf(AndroidResizeMode.Fit) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var audioBoostDb by remember { mutableIntStateOf(0) }
    var sleepTimerMinutes by remember { mutableIntStateOf(0) }
    var sleepSecondsLeft by remember { mutableIntStateOf(0) }
    var isHolding2x by remember { mutableStateOf(false) }
    val playerPrefs = remember(context) { AndroidNetworkConfig.preferences(context) }
    var subtitleSizeSp by remember { mutableFloatStateOf(playerPrefs.getFloat("android_sub_size_sp", 18f)) }
    var subtitleYellow by remember { mutableStateOf(playerPrefs.getBoolean("android_sub_yellow", false)) }
    var subtitleBgBox by remember { mutableStateOf(playerPrefs.getBoolean("android_sub_bg_box", false)) }
    var subtitleOffsetMs by remember { mutableLongStateOf(0L) }
    var resumedAtMsBanner by remember { mutableStateOf<Long?>(null) }
    var resumeBannerShown by remember(request, currentEpIndex) { mutableStateOf(false) }

    LaunchedEffect(subtitleSizeSp, subtitleYellow, subtitleBgBox) {
        playerPrefs.edit()
            .putFloat("android_sub_size_sp", subtitleSizeSp)
            .putBoolean("android_sub_yellow", subtitleYellow)
            .putBoolean("android_sub_bg_box", subtitleBgBox)
            .apply()
    }
    LaunchedEffect(resumedAtMsBanner) {
        if (resumedAtMsBanner != null) {
            delay(6_000)
            resumedAtMsBanner = null
        }
    }
    var activeDialog by remember { mutableStateOf(AndroidPlayerDialog.None) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var brightnessLevel by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it in 0f..1f } ?: 0.6f
        )
    }
    LaunchedEffect(gestureHudText) {
        if (gestureHudText != null) {
            delay(1200)
            gestureHudText = null
        }
    }

    var audioTracks by remember { mutableStateOf<List<Media3TrackOption>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<Media3TrackOption>>(emptyList()) }
    var subtitlesDisabled by remember { mutableStateOf(false) }
    var triedUrls by remember(request) { mutableStateOf(setOf(request.initialLink.url)) }
    var nextEpisodeCountdown by remember { mutableStateOf<Int?>(null) }

    val localSubLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val sub = SubtitleFile(lang = uri.lastPathSegment ?: "Local Subtitle", url = uri.toString())
            if (currentSubtitles.none { it.url == sub.url }) {
                currentSubtitles = currentSubtitles + sub
            }
            activeSubtitle = sub
            activeDialog = AndroidPlayerDialog.None
        }
    }

    // Restore system brightness control when leaving the video player
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                win.attributes = lp
            }
        }
    }

    // Enter landscape & immersive mode while player is open
    DisposableEffect(activity, isLandscape) {
        if (activity != null) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (activity != null) {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                60_000,  // minBufferMs (60s ahead)
                180_000, // maxBufferMs (3 min ahead)
                2_500,   // bufferForPlaybackMs
                4_000,   // bufferForPlaybackAfterRebufferMs
            )
            .setBackBuffer(30_000, true) // Keep 30s behind for instant rewind
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
    }

    LaunchedEffect(sleepTimerMinutes) {
        sleepSecondsLeft = sleepTimerMinutes * 60
        while (sleepSecondsLeft > 0) {
            delay(1000)
            sleepSecondsLeft--
            if (sleepSecondsLeft == 0) {
                exoPlayer.pause()
                sleepTimerMinutes = 0
                gestureHudText = "Sleep Timer paused video"
            }
        }
    }

    DisposableEffect(exoPlayer, audioBoostDb) {
        val enhancer = if (audioBoostDb > 0) {
            runCatching {
                LoudnessEnhancer(exoPlayer.audioSessionId).apply {
                    setTargetGain(audioBoostDb * 100)
                    enabled = true
                }
            }.getOrNull()
        } else {
            null
        }
        onDispose {
            runCatching { enhancer?.release() }
        }
    }

    fun refreshTracks(tracks: Tracks) {
        val aList = mutableListOf<Media3TrackOption>()
        val sList = mutableListOf<Media3TrackOption>()
        tracks.groups.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val lang = format.language?.uppercase()?.takeIf { it.isNotBlank() && it != "UND" }
                val rawLabel = format.label?.takeIf { it.isNotBlank() }
                val label = when {
                    rawLabel != null && lang != null -> "$rawLabel • $lang"
                    rawLabel != null -> rawLabel
                    lang != null -> lang
                    else -> "Track ${i + 1}"
                }
                val opt = Media3TrackOption(
                    group = group,
                    trackIndex = i,
                    label = label,
                    selected = group.isTrackSelected(i),
                )
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> aList.add(opt)
                    C.TRACK_TYPE_TEXT -> sList.add(opt)
                }
            }
        }
        audioTracks = aList
        subtitleTracks = sList
        if (!autoEnglishApplied && sList.isNotEmpty()) {
            val eng = sList.firstOrNull { opt ->
                val lower = opt.label.lowercase()
                lower.contains("english") ||
                    Regex("""\b(en|eng)\b""").containsMatchIn(lower)
            }
            if (eng != null) {
                autoEnglishApplied = true
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(
                        TrackSelectionOverride(eng.group.mediaTrackGroup, eng.trackIndex)
                    )
                    .build()
                subtitlesDisabled = false
                return
            }
        }
        subtitlesDisabled = exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    }

    // Attach listener & release on exit
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    hasReachedReady = true
                    isSwitchingEpisode = false
                    playerError = null
                    totalTimeMs = exoPlayer.duration.coerceAtLeast(0L)
                }
                if (playbackState == Player.STATE_ENDED && currentEpIndex in 0 until request.episodes.lastIndex) {
                    nextEpisodeCountdown = 5
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                MainActivity.isVideoPlaying = playing
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTracks(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                val recoverPos = currentTimeMs.coerceAtLeast(exoPlayer.currentPosition.coerceAtLeast(0L))
                if (hasReachedReady && !retriedCurrentLink) {
                    retriedCurrentLink = true
                    isBuffering = true
                    gestureHudText = "Reconnecting stream..."
                    exoPlayer.seekTo(recoverPos)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                    return
                }
                val nextLink = nextUntriedAfterCurrentAndroid(currentLinks, activeLink.url, triedUrls)
                if (nextLink != null) {
                    triedUrls = triedUrls + nextLink.url
                    isBuffering = true
                    gestureHudText = "Trying next source (${triedUrls.size}/${currentLinks.size}): ${nextLink.name.ifBlank { nextLink.source }}"
                    activeLink = nextLink
                } else {
                    isBuffering = false
                    isSwitchingEpisode = false
                    playerError = "All ${currentLinks.size} sources failed. (${error.localizedMessage ?: "Playback error"})"
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            val item = request.mediaItem
            val src = request.source
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            if (item != null && src != null && pos > 0L) {
                libraryStore.recordHistory(
                    item = item,
                    source = src,
                    episodeTitle = if (request.episodes.isNotEmpty()) currentTitle else null,
                    episodeIndex = currentEpIndex,
                    positionMs = pos,
                    durationMs = dur,
                )
            }
            MainActivity.isVideoPlaying = false
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Load activeLink + activeSubtitle into ExoPlayer
    LaunchedEffect(activeLink, activeSubtitle, subtitleOffsetMs) {
        isBuffering = true
        playerError = null
        val savedPos = exoPlayer.currentPosition.coerceAtLeast(0L)

        val headers = buildMap {
            putAll(activeLink.headers)
            if (activeLink.referer.isNotBlank()) {
                put("Referer", activeLink.referer)
            }
            if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                put(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36",
                )
            }
        }
        val isLocalOfflineFile = activeLink.source.equals("Offline", ignoreCase = true) ||
            activeLink.url.startsWith("file://", ignoreCase = true) ||
            activeLink.url.startsWith("content://", ignoreCase = true)
        val okHttpFactory = OkHttpDataSource.Factory(AndroidNetworkConfig.sharedOkHttpClient)
            .setDefaultRequestProperties(headers)
        val dataSourceFactory = if (isLocalOfflineFile) {
            androidx.media3.datasource.DefaultDataSource.Factory(context, okHttpFactory)
        } else {
            okHttpFactory
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(6))

        val mediaItemBuilder = MediaItem.Builder().setUri(activeLink.url)
        if (activeLink.isM3u8) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else if (activeLink.isDash) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        }

        val subConfigs = activeSubtitle?.url?.takeIf { it.isNotBlank() }?.let { rawSubUrl ->
            val resolvedUri = if (subtitleOffsetMs != 0L) {
                buildShiftedSubtitleUri(context, rawSubUrl, subtitleOffsetMs) ?: Uri.parse(rawSubUrl)
            } else {
                Uri.parse(rawSubUrl)
            }
            val mime = if (rawSubUrl.contains(".vtt", ignoreCase = true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            listOf(
                MediaItem.SubtitleConfiguration.Builder(resolvedUri)
                    .setMimeType(mime)
                    .setLanguage(activeSubtitle?.lang ?: "en")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            )
        }.orEmpty()
        if (subConfigs.isNotEmpty()) {
            mediaItemBuilder.setSubtitleConfigurations(subConfigs)
        }

        val isEpisodeChanged = loadedEpisodeIndex != currentEpIndex
        val bestSavedPos = maxOf(savedPos, currentTimeMs, lastValidPlaybackPosMs)
        val resumeMs = if (isEpisodeChanged) {
            loadedEpisodeIndex = currentEpIndex
            lastValidPlaybackPosMs = 0L
            request.mediaItem?.let { libraryStore.getSavedPositionMs(it.url, currentEpIndex) } ?: 0L
        } else if (bestSavedPos > 5_000L) {
            bestSavedPos
        } else {
            request.mediaItem?.let { libraryStore.getSavedPositionMs(it.url, currentEpIndex) } ?: 0L
        }
        val mediaSource = mediaSourceFactory.createMediaSource(mediaItemBuilder.build())
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        val seekTarget = if (resumeMs > 5_000L) resumeMs else 0L
        exoPlayer.seekTo(seekTarget)
        if (!resumeBannerShown && seekTarget > 10_000L) {
            resumeBannerShown = true
            resumedAtMsBanner = seekTarget
        }
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
        exoPlayer.playWhenReady = true
    }

    // Auto-skip hung/dead sources ONLY if the source never started playing within 15 seconds
    LaunchedEffect(activeLink, hasReachedReady, playerError) {
        if (hasReachedReady || playerError != null) return@LaunchedEffect
        delay(15_000)
        if (!hasReachedReady && playerError == null && exoPlayer.playbackState == Player.STATE_BUFFERING) {
            val nextLink = nextUntriedAfterCurrentAndroid(currentLinks, activeLink.url, triedUrls)
            if (nextLink != null) {
                triedUrls = triedUrls + nextLink.url
                gestureHudText = "Source timed out — trying ${nextLink.name.ifBlank { nextLink.source }} (${triedUrls.size}/${currentLinks.size})"
                activeLink = nextLink
            }
        }
    }

    // Poll playback progress
    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(350)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            if (dur > 0L) totalTimeMs = dur
            val buf = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            bufferedTimeMs = buf
            if (dur > 0L) {
                bufferedSliderPos = (buf.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            if (!isSeeking) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                currentTimeMs = pos
                if (pos > 5_000L && exoPlayer.playbackState == Player.STATE_READY) {
                    lastValidPlaybackPosMs = pos
                }
                if (dur > 0L) {
                    seekSliderPos = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
            }
        }
    }

    // Auto-hide controls after 4 seconds while playing
    LaunchedEffect(controlsVisible, isPlaying, activeDialog, isLocked) {
        if (controlsVisible && isPlaying && activeDialog == AndroidPlayerDialog.None && !isLocked) {
            delay(4000)
            controlsVisible = false
        }
    }

    val prefetchedEpisodes = remember(request) {
        androidx.compose.runtime.mutableStateMapOf<Int, Pair<List<ExtractorLink>, List<SubtitleFile>>>()
    }
    val prefetchInFlight = remember(request) { mutableSetOf<Int>() }

    // Smart Next-Episode Pre-Load (NO disk download — just resolves links + subtitles in memory
    // once current episode reaches 70% or has healthy buffer, so clicking Next plays instantly)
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
        val src = request.source ?: return
        val ep = request.episodes.getOrNull(index) ?: return
        nextEpisodeCountdown = null
        activeDialog = AndroidPlayerDialog.None
        playerError = null
        currentTimeMs = 0L
        lastValidPlaybackPosMs = 0L
        totalTimeMs = 0L
        seekSliderPos = 0f
        exoPlayer.stop()
        exoPlayer.seekTo(0L)

        // Instant switch if next episode was already pre-loaded in background!
        val cached = prefetchedEpisodes[index]
        if (cached != null && cached.first.isNotEmpty()) {
            val (links, subs) = cached
            val first = links.first()
            isBuffering = true
            isSwitchingEpisode = false
            currentEpIndex = index
            currentTitle = buildString {
                append(request.seriesName ?: request.title)
                ep.season?.let { append(" • S$it") }
                ep.episode?.let { append("E$it") }
                ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
            }
            currentLinks = sortLinksByQualityAndroid(links)
            currentSubtitles = subs
            activeSubtitle = subs.firstOrNull {
                val l = it.lang.lowercase()
                l.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(l)
            } ?: subs.firstOrNull()
            triedUrls = setOf(first.url)
            activeLink = first
            gestureHudText = "⚡ Instant load"
            return
        }

        isBuffering = true
        isSwitchingEpisode = true
        switchingLabel = buildString {
            append("Loading ")
            ep.season?.let { append("S$it ") }
            append("E${ep.episode ?: (index + 1)}...")
        }
        scope.launch {
            runCatching { repository.loadLinks(src, ep.data) }
                .onSuccess { extracted ->
                    val first = extracted.links.firstOrNull()
                    if (first == null) {
                        isBuffering = false
                        isSwitchingEpisode = false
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
                        activeLink = first
                    }
                }
                .onFailure { err ->
                    isBuffering = false
                    isSwitchingEpisode = false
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

    BackHandler {
        when {
            activeDialog != AndroidPlayerDialog.None -> activeDialog = AndroidPlayerDialog.None
            isLocked -> isLocked = false
            else -> onBack()
        }
    }

    val playerFocusRequester = remember { FocusRequester() }
    var partyCode by remember(request.watchPartyCode) { mutableStateOf(request.watchPartyCode) }
    var partyIsHost by remember(request.isWatchPartyHost) { mutableStateOf(request.isWatchPartyHost) }
    var partyStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(partyCode, partyIsHost) {
        val code = partyCode ?: return@LaunchedEffect
        if (partyIsHost) {
            launch { AndroidWatchTogether.cleanupExpiredRooms() }
            while (true) {
                val headersJson = runCatching {
                    Json.encodeToString(activeLink.headers)
                }.getOrDefault("{}")
                val room = AndroidWatchRoomState(
                    code = code,
                    hostId = AndroidWatchTogether.clientId,
                    mediaTitle = currentTitle,
                    sourceName = request.source?.displayName ?: "MicaReel",
                    streamUrl = activeLink.url,
                    referer = activeLink.referer,
                    headersJson = headersJson,
                    linkType = activeLink.type.name,
                    isPlaying = exoPlayer.isPlaying,
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    updatedAtMs = System.currentTimeMillis(),
                )
                AndroidWatchTogether.upsertRoom(room)
                    .onSuccess { partyStatus = "Hosting • Live ($code)" }
                    .onFailure { partyStatus = it.message ?: "Sync error" }
                delay(2_000)
            }
        } else {
            while (true) {
                AndroidWatchTogether.fetchRoom(code)
                    .onSuccess { room ->
                        partyStatus = "Synced with Host ($code)"
                        if (room.streamUrl.isNotBlank() && room.streamUrl != activeLink.url) {
                            val parsedHeaders = runCatching {
                                Json.decodeFromString<Map<String, String>>(room.headersJson)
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
                            gestureHudText = "Host switched: ${room.mediaTitle}"
                        } else {
                            val expected = AndroidWatchTogether.expectedPositionMs(room)
                            val drift = kotlin.math.abs(expected - exoPlayer.currentPosition)
                            if (drift > 2_500L) {
                                exoPlayer.seekTo(expected)
                            }
                            if (room.isPlaying && !exoPlayer.isPlaying) {
                                exoPlayer.play()
                            } else if (!room.isPlaying && exoPlayer.isPlaying) {
                                exoPlayer.pause()
                            }
                        }
                    }
                    .onFailure { partyStatus = it.message ?: "Disconnected" }
                delay(1_500)
            }
        }
    }

    // Auto-pause when headphones or Bluetooth audio disconnects
    DisposableEffect(context, exoPlayer) {
        val noisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && exoPlayer.isPlaying) {
                    exoPlayer.pause()
                    gestureHudText = "🎧 Audio disconnected — Paused"
                }
            }
        }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        context.registerReceiver(noisyReceiver, filter)
        onDispose { runCatching { context.unregisterReceiver(noisyReceiver) } }
    }

    // Pre-fetch next episode links once playback crosses 90%
    var prefetchedNextEpIdx by remember { mutableIntStateOf(-1) }
    LaunchedEffect(currentTimeMs, totalTimeMs, currentEpIndex) {
        val nextIdx = currentEpIndex + 1
        val src = request.source ?: return@LaunchedEffect
        if (nextIdx in request.episodes.indices &&
            totalTimeMs > 30_000L &&
            currentTimeMs >= (totalTimeMs * 0.90).toLong() &&
            prefetchedNextEpIdx != nextIdx
        ) {
            prefetchedNextEpIdx = nextIdx
            val nextEp = request.episodes[nextIdx]
            launch(Dispatchers.IO) {
                runCatching { repository.loadLinks(src, nextEp.data) }
            }
        }
    }

    LaunchedEffect(activeDialog) {
        if (activeDialog == AndroidPlayerDialog.None) {
            runCatching { playerFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(playerFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || activeDialog != AndroidPlayerDialog.None) {
                    return@onPreviewKeyEvent false
                }
                if (isLocked) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause -> {
                        controlsVisible = true
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                            gestureHudText = "❚❚ Paused"
                        } else {
                            exoPlayer.play()
                            gestureHudText = "▶ Playing"
                        }
                        true
                    }
                    Key.DirectionLeft, Key.MediaRewind -> {
                        controlsVisible = true
                        val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                        exoPlayer.seekTo(target)
                        gestureHudText = "⏪ -10s"
                        true
                    }
                    Key.DirectionRight, Key.MediaFastForward -> {
                        controlsVisible = true
                        val target = (exoPlayer.currentPosition + 10_000L)
                            .coerceAtMost(totalTimeMs.coerceAtLeast(exoPlayer.currentPosition + 10_000L))
                        exoPlayer.seekTo(target)
                        gestureHudText = "⏩ +10s"
                        true
                    }
                    Key.DirectionUp, Key.DirectionDown -> {
                        controlsVisible = true
                        false
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        if (!isLocked) {
                            val holdJob = scope.launch {
                                delay(380)
                                isHolding2x = true
                                exoPlayer.playbackParameters = PlaybackParameters(2.0f)
                                gestureHudText = "⏩ 2x Speed"
                            }
                            tryAwaitRelease()
                            holdJob.cancel()
                            if (isHolding2x) {
                                isHolding2x = false
                                exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
                            }
                        } else {
                            tryAwaitRelease()
                        }
                    },
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { offset ->
                        if (!isLocked) {
                            val leftZone = size.width * 0.40f
                            val rightZone = size.width * 0.60f
                            if (offset.x < leftZone) {
                                exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                gestureHudText = "⏪ -10s"
                            } else if (offset.x > rightZone) {
                                val target = (exoPlayer.currentPosition + 10_000L)
                                    .coerceAtMost(totalTimeMs.coerceAtLeast(exoPlayer.currentPosition + 10_000L))
                                exoPlayer.seekTo(target)
                                gestureHudText = "⏩ +10s"
                            }
                        }
                    },
                )
            }
            .pointerInput(isLocked) {
                var startX = 0f
                var volAcc = 0f
                var gestureAllowed = false
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        val edgeX = size.width * 0.08f
                        val topEdge = size.height * 0.10f
                        val bottomEdge = size.height * 0.86f
                        gestureAllowed = !isLocked &&
                            offset.x in edgeX..(size.width - edgeX) &&
                            offset.y in topEdge..bottomEdge
                        startX = offset.x
                        volAcc = 0f
                    },
                    onVerticalDrag = { _, dragAmount ->
                        if (isLocked || !gestureAllowed) return@detectVerticalDragGestures
                        val halfWidth = size.width / 2f
                        val deltaFrac = -dragAmount / (size.height.coerceAtLeast(400) * 0.6f)
                        if (startX < halfWidth) {
                            brightnessLevel = (brightnessLevel + deltaFrac).coerceIn(0.05f, 1.0f)
                            activity?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = brightnessLevel
                                win.attributes = lp
                            }
                            gestureHudText = "☀ Brightness ${(brightnessLevel * 100).toInt()}%"
                        } else if (audioManager != null) {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            volAcc += deltaFrac * maxVol
                            if (kotlin.math.abs(volAcc) >= 1f) {
                                val step = volAcc.toInt()
                                volAcc -= step
                                val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val next = (cur + step).coerceIn(0, maxVol)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                gestureHudText = "🔊 Volume ${(next * 100) / maxVol}%"
                            } else {
                                val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                gestureHudText = "🔊 Volume ${(cur * 100) / maxVol}%"
                            }
                        }
                    },
                )
            }
            .pointerInput(isLocked) {
                var startPosMs = 0L
                var dragDeltaPx = 0f
                var targetMs = 0L
                var gestureAllowed = false
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val edgeX = size.width * 0.08f
                        val topEdge = size.height * 0.10f
                        val bottomEdge = size.height * 0.86f
                        gestureAllowed = !isLocked &&
                            offset.x in edgeX..(size.width - edgeX) &&
                            offset.y in topEdge..bottomEdge
                        if (!gestureAllowed) return@detectHorizontalDragGestures
                        startPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        dragDeltaPx = 0f
                        targetMs = startPosMs
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        if (isLocked || !gestureAllowed) return@detectHorizontalDragGestures
                        dragDeltaPx += dragAmount
                        if (kotlin.math.abs(dragDeltaPx) < 48f) return@detectHorizontalDragGestures
                        val dur = exoPlayer.duration.coerceAtLeast(totalTimeMs).coerceAtLeast(1L)
                        // Full screen width swipe = ~90 seconds seek (smooth & precise)
                        val deltaMs = ((dragDeltaPx / size.width.coerceAtLeast(400)) * 90_000f).toLong()
                        targetMs = (startPosMs + deltaMs).coerceIn(0L, dur)
                        val diffSec = (targetMs - startPosMs) / 1000L
                        val arrow = if (diffSec >= 0) "⏩" else "⏪"
                        val sign = if (diffSec >= 0) "+" else ""
                        gestureHudText = "$arrow ${formatAndroidMs(targetMs)} ($sign${diffSec}s)"
                    },
                    onDragEnd = {
                        if (isLocked || !gestureAllowed) return@detectHorizontalDragGestures
                        if (kotlin.math.abs(dragDeltaPx) >= 48f) {
                            exoPlayer.seekTo(targetMs)
                            currentTimeMs = targetMs
                        }
                    },
                )
            },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    this.resizeMode = resizeMode.mode
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                if (view.resizeMode != resizeMode.mode) {
                    view.resizeMode = resizeMode.mode
                }
                view.subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subtitleSizeSp)
                val fg = if (subtitleYellow) android.graphics.Color.YELLOW else android.graphics.Color.WHITE
                val bg = if (subtitleBgBox) android.graphics.Color.argb(170, 0, 0, 0) else android.graphics.Color.TRANSPARENT
                view.subtitleView?.setStyle(
                    CaptionStyleCompat(
                        fg,
                        bg,
                        android.graphics.Color.TRANSPARENT,
                        CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                        android.graphics.Color.BLACK,
                        null,
                    )
                )
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (isSwitchingEpisode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xE60B0D14)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = switchingLabel.ifBlank { "Loading episode..." },
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        } else if (isBuffering) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        gestureHudText?.let { hud ->
            Surface(
                color = Color(0xCC14161F),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    text = hud,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        if (playerError != null) {
            Surface(
                color = Color(0xE614161F),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Playback Error", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(playerError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = Color(0xFFCCCCCC))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { activeDialog = AndroidPlayerDialog.Sources }) {
                            Text("Switch Source")
                        }
                        OutlinedButton(onClick = onBack) {
                            Text("Back")
                        }
                    }
                }
            }
        }

        // HUD Overlay
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (isLocked) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .padding(16.dp),
                ) {
                    Surface(
                        color = Color(0xCC161922),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clickable { isLocked = false },
                    ) {
                        Text(
                            text = "Unlock",
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xB3000000), Color.Transparent, Color(0xCC000000)),
                            )
                        )
                        .systemBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    // Top bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            PlayerChipButton(text = "← Back", onClick = onBack)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = currentTitle,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = activeLink.name.ifBlank { activeLink.source },
                                    color = Color(0xFFB4B9C8),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            var batteryPct by remember { mutableIntStateOf(-1) }
                            var isCharging by remember { mutableStateOf(false) }
                            DisposableEffect(context) {
                                fun updateFromIntent(intent: Intent?) {
                                    if (intent == null) return
                                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                                    if (level >= 0 && scale > 0) {
                                        batteryPct = ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
                                    }
                                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                                    isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                                        status == BatteryManager.BATTERY_STATUS_FULL
                                }
                                val receiver = object : BroadcastReceiver() {
                                    override fun onReceive(ctx: Context?, intent: Intent?) {
                                        updateFromIntent(intent)
                                    }
                                }
                                val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                                updateFromIntent(context.registerReceiver(receiver, filter))
                                onDispose {
                                    runCatching { context.unregisterReceiver(receiver) }
                                }
                            }
                            if (batteryPct >= 0) {
                                Surface(
                                    color = if (batteryPct <= 15 && !isCharging) Color(0xCC6E1E1E) else Color(0xB3161922),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        text = if (isCharging) "⚡ $batteryPct%" else "🔋 $batteryPct%",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            if (request.episodes.isNotEmpty()) {
                                PlayerChipButton(
                                    text = "Episodes",
                                    onClick = { activeDialog = AndroidPlayerDialog.Episodes },
                                )
                            }
                            PlayerChipButton(
                                text = if (partyCode != null) "👥 $partyCode" else "Party",
                                onClick = { activeDialog = AndroidPlayerDialog.Party },
                            )
                            PlayerChipButton(
                                text = "Sources (${currentLinks.size})",
                                onClick = { activeDialog = AndroidPlayerDialog.Sources },
                            )
                            PlayerChipButton(
                                text = "Audio/Sub",
                                onClick = { activeDialog = AndroidPlayerDialog.Tracks },
                            )
                            PlayerChipButton(
                                text = "Cast",
                                onClick = {
                                    val castIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(Uri.parse(activeLink.url), "video/*")
                                        putExtra("title", currentTitle)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(castIntent, "Cast / Play on TV"))
                                    }.onFailure {
                                        runCatching {
                                            context.startActivity(Intent(android.provider.Settings.ACTION_CAST_SETTINGS))
                                        }
                                    }
                                },
                            )
                            PlayerChipButton(
                                text = "⬇",
                                onClick = { launchExternalDownloadManager(context, currentTitle, activeLink) },
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                                PlayerChipButton(
                                    text = "PiP",
                                    onClick = {
                                        runCatching {
                                            val params = PictureInPictureParams.Builder()
                                                .setAspectRatio(Rational(16, 9))
                                                .build()
                                            activity.enterPictureInPictureMode(params)
                                        }
                                    },
                                )
                            }
                            PlayerChipButton(
                                text = "Lock",
                                onClick = { isLocked = true },
                            )
                        }
                    }

                    // Center Play/Pause + Seek +/-10s
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(26.dp),
                    ) {
                        Surface(
                            color = Color(0x99161922),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("-10s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(62.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (isPlaying) "❚❚" else "▶",
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        Surface(
                            color = Color(0x99161922),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    val target = (exoPlayer.currentPosition + 10_000L)
                                        .coerceAtMost(totalTimeMs.coerceAtLeast(exoPlayer.currentPosition + 10_000L))
                                    exoPlayer.seekTo(target)
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("+10s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // Bottom seek bar + utility row (YouTube / Netflix style with buffered ahead bar & scrub preview)
                    val bufAheadSec = ((bufferedTimeMs - currentTimeMs) / 1000L).coerceAtLeast(0L)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isSeeking) 52.dp else 32.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            if (isSeeking && totalTimeMs > 0L) {
                                Surface(
                                    color = Color(0xEE181A22),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(bottom = 2.dp),
                                ) {
                                    Text(
                                        text = "${formatAndroidMs(currentTimeMs)} / ${formatAndroidMs(totalTimeMs)}",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                val trackHeight = if (isSeeking) 6.dp else 4.dp
                                // Base unloaded track
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(trackHeight)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White.copy(alpha = 0.24f)),
                                )
                                // Buffered ahead track (YouTube / Netflix style)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(bufferedSliderPos.coerceIn(0f, 1f))
                                        .height(trackHeight)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White.copy(alpha = 0.55f)),
                                )
                                // Played progress track
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(seekSliderPos.coerceIn(0f, 1f))
                                        .height(trackHeight)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                                Slider(
                                    value = seekSliderPos,
                                    onValueChange = { frac ->
                                        isSeeking = true
                                        seekSliderPos = frac
                                        if (totalTimeMs > 0L) {
                                            currentTimeMs = (totalTimeMs * frac).toLong()
                                        }
                                    },
                                    onValueChangeFinished = {
                                        if (totalTimeMs > 0L) {
                                            exoPlayer.seekTo((totalTimeMs * seekSliderPos).toLong())
                                        }
                                        isSeeking = false
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = Color.Transparent,
                                        inactiveTrackColor = Color.Transparent,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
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
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "${formatAndroidMs(currentTimeMs)} / ${formatAndroidMs(totalTimeMs)}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (bufAheadSec >= 5L && !isBuffering) {
                                    Text(
                                        text = "+${bufAheadSec}s",
                                        color = Color.White.copy(alpha = 0.58f),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (currentEpIndex > 0) {
                                    PlayerChipButton(
                                        text = "⏮ Prev",
                                        onClick = { switchToEpisode(currentEpIndex - 1) },
                                    )
                                }
                                if (currentEpIndex in 0 until request.episodes.lastIndex) {
                                    PlayerChipButton(
                                        text = "Next ⏭",
                                        onClick = { switchToEpisode(currentEpIndex + 1) },
                                    )
                                }
                                PlayerChipButton(
                                    text = "+85s",
                                    onClick = {
                                        val target = (exoPlayer.currentPosition + 85_000L)
                                            .coerceAtMost(totalTimeMs.coerceAtLeast(exoPlayer.currentPosition + 85_000L))
                                        exoPlayer.seekTo(target)
                                    },
                                )
                                PlayerChipButton(
                                    text = "${playbackSpeed}x",
                                    onClick = { activeDialog = AndroidPlayerDialog.Speed },
                                )
                                PlayerChipButton(
                                    text = resizeMode.label,
                                    onClick = {
                                        val all = AndroidResizeMode.entries
                                        resizeMode = all[(resizeMode.ordinal + 1) % all.size]
                                    },
                                )
                                PlayerChipButton(
                                    text = if (isLandscape) "Portrait" else "Landscape",
                                    onClick = { isLandscape = !isLandscape },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Resume "Start Over" pill
        resumedAtMsBanner?.let { resumedMs ->
            Surface(
                color = Color(0xE614161F),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .systemBarsPadding()
                    .padding(start = 18.dp, bottom = 78.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Resumed at ${formatAndroidMs(resumedMs)}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(
                        onClick = {
                            exoPlayer.seekTo(0L)
                            currentTimeMs = 0L
                            lastValidPlaybackPosMs = 0L
                            resumedAtMsBanner = null
                        },
                    ) {
                        Text("Start Over", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Auto-next episode countdown overlay
        nextEpisodeCountdown?.let { sec ->
            Surface(
                color = Color(0xE614161F),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .systemBarsPadding()
                    .padding(20.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Next episode in ${sec}s...",
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { nextEpisodeCountdown = null }) {
                            Text("Cancel")
                        }
                        OutlinedButton(onClick = { switchToEpisode(currentEpIndex + 1) }) {
                            Text("Play Now")
                        }
                    }
                }
            }
        }
    }

    // Dialogs
    when (activeDialog) {
        AndroidPlayerDialog.Party -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AndroidPlayerDialog.None },
                title = { Text("👥 Watch Together") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val activeCode = partyCode
                        if (activeCode.isNullOrBlank()) {
                            Text(
                                "Create a room and share the 6-character code with friends on Android or Windows to watch in real-time sync!",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            Text(
                                "Room Code: $activeCode",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            partyStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                },
                confirmButton = {
                    val activeCode = partyCode
                    if (activeCode.isNullOrBlank()) {
                        TextButton(onClick = {
                            val code = AndroidWatchTogether.generateRoomCode()
                            partyIsHost = true
                            partyCode = code
                            partyStatus = "Starting room $code..."
                        }) { Text("Create Room") }
                    } else {
                        TextButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Watch Together Code", activeCode))
                            partyStatus = "Code $activeCode copied!"
                        }) { Text("Copy Code") }
                    }
                },
                dismissButton = {
                    val activeCode = partyCode
                    if (!activeCode.isNullOrBlank()) {
                        TextButton(onClick = {
                            val old = activeCode
                            val wasHost = partyIsHost
                            partyCode = null
                            partyIsHost = false
                            partyStatus = null
                            if (wasHost) scope.launch { AndroidWatchTogether.deleteRoom(old) }
                            activeDialog = AndroidPlayerDialog.None
                        }) { Text("Leave") }
                    } else {
                        TextButton(onClick = { activeDialog = AndroidPlayerDialog.None }) { Text("Close") }
                    }
                },
            )
        }
        AndroidPlayerDialog.Sources -> {
            val sortedLinks = remember(currentLinks) { sortLinksByQualityAndroid(currentLinks) }
            val activeIdx = sortedLinks.indexOfFirst { it.url == activeLink.url }
            val srcListState = rememberLazyListState(
                initialFirstVisibleItemIndex = (activeIdx - 1).coerceAtLeast(0),
            )
            val healthMap = remember(currentLinks) { androidx.compose.runtime.mutableStateMapOf<String, AndroidSourceHealth>() }
            LaunchedEffect(sortedLinks) {
                sortedLinks.forEach { link ->
                    if (!healthMap.containsKey(link.url)) {
                        launch {
                            healthMap[link.url] = probeAndroidSourceHealth(link)
                        }
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { activeDialog = AndroidPlayerDialog.None },
                title = { Text("Select Stream Source (${sortedLinks.size})") },
                text = {
                    LazyColumn(
                        state = srcListState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(sortedLinks) { _, link ->
                            val selected = link.url == activeLink.url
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
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        triedUrls = triedUrls + link.url
                                        activeLink = link
                                        activeDialog = AndroidPlayerDialog.None
                                    },
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = link.name.ifBlank { link.source },
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f),
                                        )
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
                                    }
                                    Text(
                                        text = buildString {
                                            append(link.source)
                                            if (link.isM3u8) append(" • HLS")
                                            if (link.isDash) append(" • DASH")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                launchExternalDownloadManager(context, currentTitle, link)
                                            },
                                        ) { Text("⬇ Download") }
                                        OutlinedButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("Stream URL", link.url))
                                                gestureHudText = "Link copied"
                                            },
                                        ) { Text("Copy URL") }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AndroidPlayerDialog.None }) { Text("Close") }
                },
            )
        }

        AndroidPlayerDialog.Tracks -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AndroidPlayerDialog.None },
                title = { Text("Audio & Subtitles") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Audio Tracks", style = MaterialTheme.typography.labelLarge)
                        if (audioTracks.isEmpty()) {
                            Text("Default audio track", style = MaterialTheme.typography.bodySmall)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                audioTracks.forEach { track ->
                                    FilterChip(
                                        selected = track.selected,
                                        onClick = {
                                            val params = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setOverrideForType(
                                                    TrackSelectionOverride(track.group.mediaTrackGroup, track.trackIndex)
                                                )
                                                .build()
                                            exoPlayer.trackSelectionParameters = params
                                        },
                                        label = { Text(track.label) },
                                    )
                                }
                            }
                        }

                        Text("Audio Boost", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("100%" to 0, "125%" to 4, "150%" to 8, "200%" to 12).forEach { (label, db) ->
                                FilterChip(
                                    selected = audioBoostDb == db,
                                    onClick = { audioBoostDb = db },
                                    label = { Text(label) },
                                )
                            }
                        }

                        Text("Subtitles", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = subtitlesDisabled,
                                onClick = {
                                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                        .buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                        .build()
                                    subtitlesDisabled = true
                                },
                                label = { Text("Off") },
                            )
                            subtitleTracks.forEach { track ->
                                FilterChip(
                                    selected = !subtitlesDisabled && track.selected,
                                    onClick = {
                                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                            .buildUpon()
                                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                            .setOverrideForType(
                                                TrackSelectionOverride(track.group.mediaTrackGroup, track.trackIndex)
                                            )
                                            .build()
                                        subtitlesDisabled = false
                                    },
                                    label = { Text(track.label) },
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    localSubLauncher.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "*/*"))
                                },
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("+ Load .srt / .vtt")
                            }
                        }

                        if (currentSubtitles.isNotEmpty()) {
                            Text("External Subtitles", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                currentSubtitles.forEach { sub ->
                                    FilterChip(
                                        selected = activeSubtitle?.url == sub.url,
                                        onClick = {
                                            activeSubtitle = sub
                                            activeDialog = AndroidPlayerDialog.None
                                        },
                                        label = { Text(sub.lang) },
                                    )
                                }
                            }
                        }

                        Text("Subtitle Size", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Small" to 14f, "Medium" to 18f, "Large" to 24f).forEach { (label, sp) ->
                                FilterChip(
                                    selected = subtitleSizeSp == sp,
                                    onClick = { subtitleSizeSp = sp },
                                    label = { Text(label) },
                                )
                            }
                        }

                        Text("Subtitle Style", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !subtitleYellow,
                                onClick = { subtitleYellow = false },
                                label = { Text("White") },
                            )
                            FilterChip(
                                selected = subtitleYellow,
                                onClick = { subtitleYellow = true },
                                label = { Text("Yellow") },
                            )
                            FilterChip(
                                selected = subtitleBgBox,
                                onClick = { subtitleBgBox = !subtitleBgBox },
                                label = { Text("Background Box") },
                            )
                        }

                        Text(
                            text = String.format("Subtitle Timing Sync (%+.1fs)", subtitleOffsetMs / 1000.0),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { subtitleOffsetMs = (subtitleOffsetMs - 500L).coerceIn(-30_000L, 30_000L) }) {
                                Text("-0.5s")
                            }
                            OutlinedButton(onClick = { subtitleOffsetMs = 0L }) {
                                Text("Reset")
                            }
                            OutlinedButton(onClick = { subtitleOffsetMs = (subtitleOffsetMs + 500L).coerceIn(-30_000L, 30_000L) }) {
                                Text("+0.5s")
                            }
                        }

                        var subQuery by remember { mutableStateOf(request.seriesName ?: currentTitle) }
                        var onlineSubs by remember { mutableStateOf<List<SubtitleFile>>(emptyList()) }
                        var searchingSubs by remember { mutableStateOf(false) }
                        var subSearchMsg by remember { mutableStateOf<String?>(null) }

                        Text("Download Subtitles from Internet (.srt)", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = subQuery,
                                onValueChange = { subQuery = it },
                                singleLine = true,
                                placeholder = { Text("Movie / series name...") },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                enabled = !searchingSubs && subQuery.isNotBlank(),
                                onClick = {
                                    searchingSubs = true
                                    subSearchMsg = null
                                    scope.launch {
                                        val found = searchOnlineSubtitlesAndroid(subQuery.trim())
                                        onlineSubs = found
                                        searchingSubs = false
                                        if (found.isEmpty()) {
                                            subSearchMsg = "No online subtitles found"
                                        }
                                    }
                                },
                            ) {
                                Text(if (searchingSubs) "..." else "Search")
                            }
                        }
                        subSearchMsg?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.bodySmall)
                        }
                        if (onlineSubs.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                onlineSubs.take(12).forEach { sub ->
                                    FilterChip(
                                        selected = activeSubtitle?.url == sub.url,
                                        onClick = {
                                            if (currentSubtitles.none { it.url == sub.url }) {
                                                currentSubtitles = currentSubtitles + sub
                                            }
                                            activeSubtitle = sub
                                            activeDialog = AndroidPlayerDialog.None
                                        },
                                        label = { Text(sub.lang) },
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AndroidPlayerDialog.None }) { Text("Close") }
                },
            )
        }

        AndroidPlayerDialog.Speed -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AndroidPlayerDialog.None },
                title = { Text("Speed & Sleep Timer") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Playback Speed", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                FilterChip(
                                    selected = playbackSpeed == spd,
                                    onClick = {
                                        playbackSpeed = spd
                                        exoPlayer.playbackParameters = PlaybackParameters(spd)
                                    },
                                    label = { Text("${spd}x") },
                                )
                            }
                        }
                        Text(
                            text = if (sleepSecondsLeft > 0) {
                                "Sleep Timer (${sleepSecondsLeft / 60}m ${sleepSecondsLeft % 60}s left)"
                            } else {
                                "Sleep Timer"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("Off" to 0, "15m" to 15, "30m" to 30, "60m" to 60).forEach { (label, mins) ->
                                FilterChip(
                                    selected = sleepTimerMinutes == mins,
                                    onClick = { sleepTimerMinutes = mins },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AndroidPlayerDialog.None }) { Text("Close") }
                },
            )
        }

        AndroidPlayerDialog.Episodes -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AndroidPlayerDialog.None },
                title = { Text("Episodes (${request.episodes.size})") },
                text = {
                    val seasons = request.episodes.mapNotNull { it.season }.distinct().sorted()
                    val currentSeason = request.episodes.getOrNull(currentEpIndex)?.season ?: seasons.firstOrNull()
                    var selectedSeason by remember(request.episodes, currentEpIndex) { mutableStateOf(currentSeason) }
                    val visibleEpisodes = if (seasons.size > 1 && selectedSeason != null) {
                        request.episodes.filter { it.season == selectedSeason }
                    } else {
                        request.episodes
                    }
                    val currentVisibleIdx = visibleEpisodes.indexOfFirst {
                        request.episodes.indexOf(it) == currentEpIndex
                    }
                    val epListState = rememberLazyListState(
                        initialFirstVisibleItemIndex = (currentVisibleIdx - 1).coerceAtLeast(0),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (seasons.size > 1) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                seasons.forEach { s ->
                                    FilterChip(
                                        selected = selectedSeason == s,
                                        onClick = { selectedSeason = s },
                                        label = { Text("S$s") },
                                    )
                                }
                            }
                        }
                        LazyColumn(
                            state = epListState,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(visibleEpisodes) { _, ep ->
                                val realIdx = request.episodes.indexOf(ep)
                                val selected = realIdx == currentEpIndex
                                val epNum = ep.episode ?: (realIdx + 1)
                                Surface(
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { switchToEpisode(realIdx) },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            val epThumb = ep.posterUrl?.takeIf { it.isNotBlank() }
                                            Box(
                                                modifier = Modifier
                                                    .width(104.dp)
                                                    .height(58.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color(0xFF1A1D28)),
                                            ) {
                                                if (epThumb != null) {
                                                    AsyncImage(
                                                        model = epThumb,
                                                        contentDescription = ep.name ?: "Episode $epNum",
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                } else {
                                                    Text(
                                                        text = "E$epNum",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.Bold,
                                                        color = Color(0x88FFFFFF),
                                                        modifier = Modifier.align(Alignment.TopStart).padding(5.dp),
                                                    )
                                                }
                                                Surface(
                                                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0x99000000),
                                                    shape = RoundedCornerShape(999.dp),
                                                    modifier = Modifier.size(26.dp).align(Alignment.Center),
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = "▶",
                                                            color = Color.White,
                                                            style = MaterialTheme.typography.labelSmall,
                                                        )
                                                    }
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = "$epNum. ${ep.name?.takeIf { it.isNotBlank() } ?: "Episode $epNum"}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = buildString {
                                                        ep.season?.let { append("S$it • ") }
                                                        append("Ep $epNum")
                                                        ep.runTime?.takeIf { it > 0 }?.let { append(" • ${it}m") }
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        ep.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                            Text(
                                                text = desc.trim(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AndroidPlayerDialog.None }) { Text("Close") }
                },
            )
        }

        AndroidPlayerDialog.None -> Unit
    }
}

@Composable
private fun PlayerChipButton(text: String, onClick: () -> Unit) {
    Surface(
        color = Color(0xB3161922),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun formatAndroidMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format("%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format("%02d:%02d", mins, secs)
    }
}

private suspend fun searchOnlineSubtitlesAndroid(query: String): List<SubtitleFile> =
    withContext(Dispatchers.IO) {
        val json = Json { ignoreUnknownKeys = true }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val types = listOf("movie", "series")
        for (mediaType in types) {
            val catalogUrl = "https://v3-cinemeta.strem.io/catalog/$mediaType/top/search=$encoded.json"
            val imdbId = runCatching {
                val req = Request.Builder().url(catalogUrl).build()
                AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val obj = json.parseToJsonElement(resp.body.string()).jsonObject
                    val metas = obj["metas"]?.jsonArray ?: return@runCatching null
                    metas.firstOrNull()?.jsonObject?.get("imdb_id")?.jsonPrimitive?.content
                }
            }.getOrNull() ?: continue

            val subUrl = "https://opensubtitles-v3.strem.io/subtitles/$mediaType/$imdbId.json"
            val subs = runCatching {
                val req = Request.Builder().url(subUrl).build()
                AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching emptyList()
                    val obj = json.parseToJsonElement(resp.body.string()).jsonObject
                    val arr = obj["subtitles"]?.jsonArray ?: return@runCatching emptyList()
                    arr.mapNotNull { el ->
                        val item = el.jsonObject
                        val url = item["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                        val lang = item["lang"]?.jsonPrimitive?.content ?: "Sub"
                        SubtitleFile(lang = lang.uppercase(), url = url)
                    }
                }
            }.getOrDefault(emptyList())

            if (subs.isNotEmpty()) return@withContext subs
        }
        emptyList()
    }

private suspend fun buildShiftedSubtitleUri(
    context: Context,
    subUrl: String,
    offsetMs: Long,
): Uri? = withContext(Dispatchers.IO) {
    runCatching {
        val rawText = when {
            subUrl.startsWith("http", ignoreCase = true) -> {
                val req = Request.Builder().url(subUrl).build()
                AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    resp.body.string()
                }
            }
            subUrl.startsWith("content://", ignoreCase = true) -> {
                context.contentResolver.openInputStream(Uri.parse(subUrl))?.bufferedReader()?.use { it.readText() }
                    ?: return@runCatching null
            }
            else -> File(subUrl).takeIf { it.isFile }?.readText() ?: return@runCatching null
        }

        val regex = Regex("""(\d{2}):(\d{2}):(\d{2})([,.])(\d{3})""")
        val shifted = regex.replace(rawText) { match ->
            val h = match.groupValues[1].toLong()
            val m = match.groupValues[2].toLong()
            val s = match.groupValues[3].toLong()
            val sep = match.groupValues[4]
            val ms = match.groupValues[5].toLong()
            val total = (h * 3_600_000L + m * 60_000L + s * 1_000L + ms + offsetMs).coerceAtLeast(0L)
            val nh = total / 3_600_000L
            val nm = (total % 3_600_000L) / 60_000L
            val ns = (total % 60_000L) / 1_000L
            val nms = total % 1_000L
            String.format("%02d:%02d:%02d%s%03d", nh, nm, ns, sep, nms)
        }
        val outFile = File(context.cacheDir, "shifted_sub.srt")
        outFile.writeText(shifted)
        Uri.fromFile(outFile)
    }.getOrNull()
}

private fun launchExternalDownloadManager(
    context: Context,
    title: String,
    link: ExtractorLink,
) {
    val safeName = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80)
    val mime = when {
        link.isM3u8 -> "application/x-mpegURL"
        link.isDash -> "application/dash+xml"
        else -> "video/*"
    }
    val headersBundle = android.os.Bundle().apply {
        if (link.referer.isNotBlank()) putString("Referer", link.referer)
        link.headers.forEach { (k, v) -> putString(k, v) }
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(link.url), mime)
        putExtra("title", safeName)
        putExtra("android.media.intent.extra.HTTP_HEADERS", headersBundle)
        putExtra("headers", headersBundle)
        putExtra("extra_filename", safeName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Download / Open with (1DM, ADM, VLC...)"))
    }.onFailure {
        runCatching {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }
}
