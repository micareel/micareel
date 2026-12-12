package com.lagradost.micareel

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
)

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
    var currentLinks by remember(request) { mutableStateOf(request.links) }
    var currentSubtitles by remember(request) { mutableStateOf(request.subtitles) }
    var currentEpIndex by remember(request) { mutableIntStateOf(request.currentEpisodeIndex) }
    var activeLink by remember(request) { mutableStateOf(request.initialLink) }
    var activeSubtitle by remember(request) { mutableStateOf(request.initialSubtitle) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var totalTimeMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(true) }
    var resizeMode by remember { mutableStateOf(AndroidResizeMode.Fit) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var activeDialog by remember { mutableStateOf(AndroidPlayerDialog.None) }

    var audioTracks by remember { mutableStateOf<List<Media3TrackOption>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<Media3TrackOption>>(emptyList()) }
    var subtitlesDisabled by remember { mutableStateOf(false) }
    var triedUrls by remember(request) { mutableStateOf(setOf(request.initialLink.url)) }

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
        ExoPlayer.Builder(context).build()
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
        subtitlesDisabled = exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    }

    // Attach listener & release on exit
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playerError = null
                    totalTimeMs = exoPlayer.duration.coerceAtLeast(0L)
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTracks(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                val nextLink = currentLinks.firstOrNull { it.url !in triedUrls }
                if (nextLink != null) {
                    triedUrls = triedUrls + nextLink.url
                    activeLink = nextLink
                } else {
                    isBuffering = false
                    playerError = error.localizedMessage ?: "Playback failed on ${activeLink.name}"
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
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Load activeLink + activeSubtitle into ExoPlayer
    LaunchedEffect(activeLink, activeSubtitle) {
        isBuffering = true
        playerError = null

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
        val dataSourceFactory = OkHttpDataSource.Factory(AndroidNetworkConfig.sharedOkHttpClient)
            .setDefaultRequestProperties(headers)
        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(dataSourceFactory)

        val mediaItemBuilder = MediaItem.Builder().setUri(activeLink.url)
        if (activeLink.isM3u8) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else if (activeLink.isDash) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        }

        val subConfigs = activeSubtitle?.url?.takeIf { it.isNotBlank() }?.let { subUrl ->
            val mime = if (subUrl.contains(".vtt", ignoreCase = true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            listOf(
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                    .setMimeType(mime)
                    .setLanguage(activeSubtitle?.lang ?: "en")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            )
        }.orEmpty()
        if (subConfigs.isNotEmpty()) {
            mediaItemBuilder.setSubtitleConfigurations(subConfigs)
        }

        val resumeMs = request.mediaItem?.let { libraryStore.getSavedPositionMs(it.url, currentEpIndex) } ?: 0L
        val mediaSource = mediaSourceFactory.createMediaSource(mediaItemBuilder.build())
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        if (resumeMs > 5_000L) {
            exoPlayer.seekTo(resumeMs)
        }
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
        exoPlayer.playWhenReady = true
    }

    // Poll playback progress
    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(350)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            if (dur > 0L) totalTimeMs = dur
            if (!isSeeking) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                currentTimeMs = pos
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

    fun switchToEpisode(index: Int) {
        val src = request.source ?: return
        val ep = request.episodes.getOrNull(index) ?: return
        activeDialog = AndroidPlayerDialog.None
        isBuffering = true
        playerError = null
        exoPlayer.stop()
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
                        activeLink = first
                    }
                }
                .onFailure { err ->
                    isBuffering = false
                    playerError = err.message ?: "Failed to load episode"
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                controlsVisible = !controlsVisible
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
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center),
            )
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
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (request.episodes.isNotEmpty()) {
                                PlayerChipButton(
                                    text = "Episodes",
                                    onClick = { activeDialog = AndroidPlayerDialog.Episodes },
                                )
                            }
                            PlayerChipButton(
                                text = "Sources (${currentLinks.size})",
                                onClick = { activeDialog = AndroidPlayerDialog.Sources },
                            )
                            PlayerChipButton(
                                text = "Audio/Sub",
                                onClick = { activeDialog = AndroidPlayerDialog.Tracks },
                            )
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

                    // Bottom seek bar + utility row
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter),
                    ) {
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
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color(0x55FFFFFF),
                            ),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${formatAndroidMs(currentTimeMs)} / ${formatAndroidMs(totalTimeMs)}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    }

    // Dialogs
    when (activeDialog) {
        AndroidPlayerDialog.Sources -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AndroidPlayerDialog.None },
                title = { Text("Select Stream Source") },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(currentLinks) { _, link ->
                            val selected = link.url == activeLink.url
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        triedUrls = setOf(link.url)
                                        activeLink = link
                                        activeDialog = AndroidPlayerDialog.None
                                    },
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = link.name.ifBlank { link.source },
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = buildString {
                                            append(link.source)
                                            if (link.isM3u8) append(" • HLS")
                                            if (link.isDash) append(" • DASH")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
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
                title = { Text("Playback Speed") },
                text = {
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
                                    activeDialog = AndroidPlayerDialog.None
                                },
                                label = { Text("${spd}x") },
                            )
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
                title = { Text("Episodes") },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(request.episodes) { idx, ep ->
                            val selected = idx == currentEpIndex
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { switchToEpisode(idx) },
                            ) {
                                Text(
                                    text = buildString {
                                        ep.season?.let { append("S$it ") }
                                        append("E${ep.episode ?: (idx + 1)}")
                                        ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                    },
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium,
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
