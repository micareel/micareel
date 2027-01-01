package com.lagradost.cloudstream4

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream4.compose.LocalFocusOutlineDefault
import com.lagradost.cloudstream4.compose.WhiteButton
import com.lagradost.cloudstream4.theme.CloudStreamTheme
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import com.lagradost.cloudstream4.viewmodels.AddRepositoryDialog
import com.lagradost.cloudstream4.viewmodels.ExtensionsAction
import com.lagradost.cloudstream4.viewmodels.ExtensionsViewModel2
import com.lagradost.cloudstream4.viewmodels.RepositoryStatus
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.Path.Companion.toOkioPath
import java.io.File
import kotlin.system.exitProcess

enum class DesktopTab(
    val label: String,
    val glyph: String,
    val shortcutHint: String,
) {
    Home("Home", "⌂", "Ctrl+1"),
    Search("Search", "⌕", "Ctrl+2"),
    Extensions("Extensions", "⊞", "Ctrl+3"),
    Library("Library", "★", "Ctrl+4"),
    Settings("Settings", "⚙", "Ctrl+5"),
}

fun main(args: Array<String>) {
    val startupArg = args.firstOrNull {
        it.startsWith("cloudstreamrepo://", ignoreCase = true) ||
            it.endsWith(".cs3", ignoreCase = true)
    }
    val startupRepoArg = startupArg?.takeIf { it.startsWith("cloudstreamrepo://", ignoreCase = true) }
    val startupCs3Arg = startupArg?.takeIf { it.endsWith(".cs3", ignoreCase = true) }
    if (!SingleInstanceGuard.tryAcquireOrForward(startupArg)) {
        exitProcess(0)
    }
    application {
        SingletonImageLoader.setSafe { context ->
            val cacheDir = File(DesktopRepositoryManager.defaultDataDir(), "ImageCache").apply { mkdirs() }
            ImageLoader.Builder(context)
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizePercent(context, 0.12)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(cacheDir.toOkioPath())
                        .maxSizeBytes(50L * 1024L * 1024L)
                        .build()
                }
                .components {
                    add(OkHttpNetworkFetcherFactory(callFactory = { DesktopNetworkConfig.sharedOkHttpClient }))
                }
                .crossfade(true)
                .build()
        }
        val initialRepoArg = remember { startupRepoArg }
        val initialCs3Arg = remember { startupCs3Arg }
    val windowState = rememberWindowState(width = 1280.dp, height = 800.dp)
    var activeTab by remember {
        mutableStateOf(if (initialRepoArg != null || initialCs3Arg != null) DesktopTab.Extensions else DesktopTab.Home)
    }
    var sidebarExpanded by remember { mutableStateOf(true) }
    var selectedMedia by remember { mutableStateOf<SearchResponse?>(null) }
    var pendingSearchQuery by remember { mutableStateOf<String?>(null) }
    var activePlayerRequest by remember { mutableStateOf<InbuiltPlayerRequest?>(null) }
    var isPlayerAlwaysOnTop by remember { mutableStateOf(false) }
    var isPlayerFullscreen by remember { mutableStateOf(false) }
    var savedPreFullscreenBounds by remember { mutableStateOf<java.awt.Rectangle?>(null) }
    var isClosing by remember { mutableStateOf(false) }
    var isMinimizing by remember { mutableStateOf(false) }

    Tray(
        icon = rememberMicaReelAppIcon(),
        tooltip = "MicaReel",
        onAction = { windowState.isMinimized = false },
        menu = {
            Item("Open MicaReel") {
                windowState.isMinimized = false
            }
            Separator()
            Item("Exit") {
                isClosing = true
            }
        },
    )

    LaunchedEffect(isClosing) {
        if (isClosing) {
            delay(185)
            SingleInstanceGuard.release()
            exitApplication()
        }
    }
    LaunchedEffect(isMinimizing) {
        if (isMinimizing) {
            delay(165)
            windowState.isMinimized = true
            isMinimizing = false
        }
    }

    Window(
        onCloseRequest = { isClosing = true },
        state = windowState,
        undecorated = true,
        title = "MicaReel",
        icon = rememberMicaReelAppIcon(),
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.isCtrlPressed) {
                when (event.key) {
                    Key.One -> { activeTab = DesktopTab.Home; selectedMedia = null; true }
                    Key.Two, Key.F -> { activeTab = DesktopTab.Search; selectedMedia = null; true }
                    Key.Three -> { activeTab = DesktopTab.Extensions; selectedMedia = null; true }
                    Key.Four -> { activeTab = DesktopTab.Library; selectedMedia = null; true }
                    Key.Five, Key.Comma -> { activeTab = DesktopTab.Settings; selectedMedia = null; true }
                    Key.B -> { sidebarExpanded = !sidebarExpanded; true }
                    else -> false
                }
            } else {
                false
            }
        },
    ) {
        val appSettings = rememberAppSettings()
        val mediaRepository = remember { DesktopMediaRepository() }
        val libraryStore = remember { DesktopLibraryStore() }
        val repositoryManager = remember { DesktopRepositoryManager() }
        @OptIn(InternalAPI::class)
        val extensionsViewModel = remember(appSettings) {
            ExtensionsViewModel2(
                settings = appSettings,
                manager = repositoryManager,
            )
        }
        LaunchedEffect(window, extensionsViewModel) {
            enableWindows11DwmAnimations(window)
            initialCs3Arg?.let { cs3Path ->
                val srcFile = File(cs3Path)
                if (srcFile.isFile) {
                    val extDir = File(DesktopRepositoryManager.defaultDataDir(), "Extensions").apply { mkdirs() }
                    runCatching { srcFile.copyTo(File(extDir, srcFile.name), overwrite = true) }
                    extensionsViewModel.onAction(ExtensionsAction.Init)
                }
            }
            SingleInstanceGuard.listenForMessages { msg ->
                windowState.isMinimized = false
                window.toFront()
                window.requestFocus()
                when {
                    msg.startsWith("cloudstreamrepo://", ignoreCase = true) -> {
                        activeTab = DesktopTab.Extensions
                        selectedMedia = null
                        extensionsViewModel.onAction(
                            ExtensionsAction.SetRepositoryDialog(AddRepositoryDialog(url = msg)),
                        )
                    }
                    msg.endsWith(".cs3", ignoreCase = true) -> {
                        val srcFile = File(msg)
                        if (srcFile.isFile) {
                            val extDir = File(DesktopRepositoryManager.defaultDataDir(), "Extensions").apply { mkdirs() }
                            runCatching { srcFile.copyTo(File(extDir, srcFile.name), overwrite = true) }
                            activeTab = DesktopTab.Extensions
                            selectedMedia = null
                            extensionsViewModel.onAction(ExtensionsAction.Init)
                        }
                    }
                }
            }
        }
        var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
        var outdatedExtensionsCount by remember { mutableStateOf(0) }
        val appPinPref = remember { FilePreferenceStore().getString("desktop_app_pin", "") }
        val configuredPin = appPinPref.collectPreferenceState().trim()
        var isAppUnlocked by remember(configuredPin) { mutableStateOf(configuredPin.isEmpty()) }
        LaunchedEffect(windowState.placement, isPlayerFullscreen) {
            setWindows11FullscreenBorder(
                window,
                isPlayerFullscreen ||
                    windowState.placement == WindowPlacement.Fullscreen ||
                    windowState.placement == WindowPlacement.Maximized,
            )
        }
        LaunchedEffect(extensionsViewModel) {
            DesktopNetworkConfig.applyDoh()
            launch(Dispatchers.IO) {
                delay(1500)
                MpvNativeLoader.ensureLoaded()
            }
            extensionsViewModel.onAction(ExtensionsAction.Init)
            if (initialRepoArg != null) {
                extensionsViewModel.onAction(
                    ExtensionsAction.SetRepositoryDialog(AddRepositoryDialog(url = initialRepoArg)),
                )
            }
            if (appSettings.plugins.autoUpdate.get()) {
                launch {
                    // Wait for the repositories, but do not let one slow repository block the rest
                    withTimeoutOrNull(60_000L) {
                        extensionsViewModel.state.first { state ->
                            val repositories = state.repositories.data.values
                            repositories.isNotEmpty() && repositories.none { it.status is RepositoryStatus.Loading }
                        }
                    }
                    val installed = extensionsViewModel.state.value.plugins.data.values
                    val outdated = repositoryManager.findOutdatedPlugins(installed)
                    outdatedExtensionsCount = outdated.size
                    outdated.forEach { plugin ->
                        extensionsViewModel.onAction(ExtensionsAction.DownloadPlugin(plugin.uuid))
                    }
                    if (outdated.isNotEmpty()) outdatedExtensionsCount = 0
                }
            }
            if (appSettings.updates.showAppUpdates.get()) {
                availableUpdate = DesktopUpdateChecker.checkForUpdateIfDue().getOrNull()
            }
        }
        val extensionsState by extensionsViewModel.state.collectAsState()
        val downloadedPlugins = remember(extensionsState.plugins) {
            extensionsState.plugins.data.values.toList()
        }
        var showDonateDialog by remember { mutableStateOf(false) }
        var isStartupDonatePrompt by remember { mutableStateOf(false) }
        var showJoinPartyDialog by remember { mutableStateOf(false) }
        val onboardingDonePref = remember { FilePreferenceStore().getBoolean("desktop_onboarding_repo_done", false) }
        var showOnboardingDialog by remember { mutableStateOf(!onboardingDonePref.get() && repositoryManager.getRepositories().isEmpty()) }
        LaunchedEffect(Unit) {
            launch { DesktopTelemetry.sendHeartbeatIfDue() }
            if (DesktopFirebaseSync.isConfigured && DesktopFirebaseSync.loadSession() != null) {
                launch {
                    DesktopFirebaseSync.pullLibrary().onSuccess { raw ->
                        if (!raw.isNullOrBlank()) {
                            runCatching {
                                val parsed = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                                val libRaw = (parsed?.get("library") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: raw
                                val repoRaw = (parsed?.get("repositories") as? kotlinx.serialization.json.JsonPrimitive)?.content
                                libraryStore.importJson(libRaw)
                                if (!repoRaw.isNullOrBlank() && repositoryManager.importRepositoriesJson(repoRaw)) {
                                    extensionsViewModel.onAction(ExtensionsAction.Init)
                                }
                            }
                        }
                    }
                }
            }
            if (DonationPromptTracker.shouldShowOnStartup()) {
                isStartupDonatePrompt = true
                showDonateDialog = true
            }
        }
        val desktopLibState by libraryStore.state.collectAsState()
        var desktopFirstSyncSkip by remember { mutableStateOf(true) }
        LaunchedEffect(desktopLibState) {
            if (desktopFirstSyncSkip) {
                desktopFirstSyncSkip = false
                return@LaunchedEffect
            }
            if (!DesktopFirebaseSync.isConfigured || DesktopFirebaseSync.loadSession() == null) return@LaunchedEffect
            delay(5_000)
            val bundle = kotlinx.serialization.json.buildJsonObject {
                put("library", kotlinx.serialization.json.JsonPrimitive(libraryStore.exportJson()))
                put("repositories", kotlinx.serialization.json.JsonPrimitive(repositoryManager.exportRepositoriesJson()))
            }.toString()
            DesktopFirebaseSync.pushLibrary(bundle)
        }
        val availableSources = remember(downloadedPlugins) {
            mediaRepository.availableSources(downloadedPlugins)
        }
        val selectedSourcePref = remember {
            FilePreferenceStore().getString("desktop_selected_source", "")
        }
        val selectedSourceId = selectedSourcePref.collectPreferenceState()
        val selectedSource = remember(availableSources, selectedSourceId) {
            availableSources.firstOrNull { it.id == selectedSourceId }
        }
        val themeName = appSettings.ui.theme.collectPreferenceState()
        val primaryColorName = appSettings.ui.primaryColor.collectPreferenceState()
        val fluentDecelerate = remember { CubicBezierEasing(0.1f, 0.9f, 0.2f, 1.0f) }
        val windowAlpha by animateFloatAsState(
            targetValue = if (isClosing) 0f else 1f,
            animationSpec = tween(durationMillis = 180, easing = fluentDecelerate),
            label = "WindowAlpha",
        )
        val windowScale by animateFloatAsState(
            targetValue = if (isClosing) 0.94f else 1f,
            animationSpec = tween(durationMillis = 180, easing = fluentDecelerate),
            label = "WindowScale",
        )
        val windowOffsetY = 0f

        CloudStreamTheme(
            mode = resolveThemeMode(themeName),
            primaryColor = resolvePrimaryColor(primaryColorName),
        ) {
            CompositionLocalProvider(LocalFocusOutlineDefault provides false) {
                val isFloatingWindow = windowState.placement == WindowPlacement.Floating
                val outerCornerRadius = if (isFloatingWindow) 10.dp else 0.dp
                val outerShape = RoundedCornerShape(outerCornerRadius)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(outerShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .then(
                            if (isFloatingWindow) {
                                Modifier.border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    shape = outerShape,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .graphicsLayer {
                            alpha = windowAlpha
                            scaleX = windowScale
                            scaleY = windowScale
                            translationY = windowOffsetY
                        },
                ) {
                val playerReq = activePlayerRequest
                LaunchedEffect(playerReq, isPlayerAlwaysOnTop) {
                    window.isAlwaysOnTop = playerReq != null && isPlayerAlwaysOnTop
                }
                if (playerReq != null) {
                    fun setBorderlessFullscreen(enable: Boolean) {
                        if (enable == isPlayerFullscreen) return
                        if (enable) {
                            savedPreFullscreenBounds = window.bounds
                            if (windowState.placement == WindowPlacement.Maximized) {
                                windowState.placement = WindowPlacement.Floating
                            }
                            val screenBounds = window.graphicsConfiguration?.bounds
                                ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
                            window.bounds = screenBounds
                            isPlayerFullscreen = true
                        } else {
                            isPlayerFullscreen = false
                            savedPreFullscreenBounds?.let { prev ->
                                window.bounds = prev
                            }
                        }
                    }

                    DesktopInbuiltPlayerScreen(
                        request = playerReq,
                        repository = mediaRepository,
                        libraryStore = libraryStore,
                        isFullscreen = isPlayerFullscreen,
                        isAlwaysOnTop = isPlayerAlwaysOnTop,
                        onToggleAlwaysOnTop = { isPlayerAlwaysOnTop = !isPlayerAlwaysOnTop },
                        onMinimizeWindow = { windowState.isMinimized = true },
                        windowScope = this@Window,
                        onToggleFullscreen = {
                            setBorderlessFullscreen(!isPlayerFullscreen)
                        },
                        onBack = {
                            if (isPlayerFullscreen) {
                                setBorderlessFullscreen(false)
                            }
                            isPlayerAlwaysOnTop = false
                            activePlayerRequest = null
                        },
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Windows11TitleBar(
                            title = "MicaReel",
                            windowState = windowState,
                            onClose = { isClosing = true },
                            onMinimize = { windowState.isMinimized = true },
                            onToggleSidebar = { sidebarExpanded = !sidebarExpanded },
                        )
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            Windows11NavigationPane(
                                activeTab = activeTab,
                                expanded = sidebarExpanded,
                                extensionsBadgeCount = outdatedExtensionsCount,
                                onSelectTab = {
                                    activeTab = it
                                    selectedMedia = null
                                },
                                onOpenDonate = {
                                    isStartupDonatePrompt = false
                                    showDonateDialog = true
                                },
                            )
                            Windows11ContentSurface(modifier = Modifier.weight(1f).fillMaxSize()) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    DesktopTopHeader(
                                        activeTab = activeTab,
                                        activeThemeMode = resolveThemeMode(themeName),
                                        onOpenParty = { showJoinPartyDialog = true },
                                        onCycleTheme = {
                                            val modes = CloudStreamThemeMode.entries
                                            val currentIdx = modes.indexOf(resolveThemeMode(themeName)).coerceAtLeast(0)
                                            val nextMode = modes[(currentIdx + 1) % modes.size]
                                            appSettings.ui.theme.set(nextMode.name)
                                        },
                                    )
                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        val currentMedia = selectedMedia
                                        val navKey = if (currentMedia != null && selectedSource != null) {
                                            "details:${currentMedia.url}"
                                        } else {
                                            "tab:${activeTab.name}"
                                        }
                                        AnimatedContent(
                                            targetState = navKey,
                                            transitionSpec = {
                                                (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 28 }) togetherWith
                                                    fadeOut(tween(150))
                                            },
                                            label = "DesktopContentTransition",
                                        ) { _ ->
                                            if (currentMedia != null && selectedSource != null) {
                                                DesktopMediaDetailsView(
                                                    selectedItem = currentMedia,
                                                    selectedSource = selectedSource,
                                                    repository = mediaRepository,
                                                    libraryStore = libraryStore,
                                                    onBack = { selectedMedia = null },
                                                    onOpenDetails = { item, sourceId ->
                                                        if (sourceId != null) selectedSourcePref.set(sourceId)
                                                        selectedMedia = item
                                                    },
                                                    onPlayInbuilt = { activePlayerRequest = it },
                                                    onSearchActor = { actorName ->
                                                        pendingSearchQuery = actorName
                                                        selectedMedia = null
                                                        activeTab = DesktopTab.Search
                                                    },
                                                )
                                            } else {
                                                when (activeTab) {
                                                    DesktopTab.Home -> DesktopHomeScreen(
                                                        repository = mediaRepository,
                                                        libraryStore = libraryStore,
                                                        availableSources = availableSources,
                                                        selectedSource = selectedSource,
                                                        onSelectSource = { selectedSourcePref.set(it.id) },
                                                        onOpenExtensions = { activeTab = DesktopTab.Extensions },
                                                        onOpenDetails = { item, sourceId ->
                                                            if (sourceId != null) selectedSourcePref.set(sourceId)
                                                            selectedMedia = item
                                                        },
                                                    )
                                                    DesktopTab.Search -> DesktopSearchScreen(
                                                        repository = mediaRepository,
                                                        availableSources = availableSources,
                                                        selectedSource = selectedSource,
                                                        onSelectSource = { selectedSourcePref.set(it.id) },
                                                        onOpenExtensions = { activeTab = DesktopTab.Extensions },
                                                        onOpenDetails = { item, sourceId ->
                                                            if (sourceId != null) selectedSourcePref.set(sourceId)
                                                            selectedMedia = item
                                                        },
                                                        initialQuery = pendingSearchQuery,
                                                        onConsumeInitialQuery = { pendingSearchQuery = null },
                                                    )
                                                    DesktopTab.Extensions -> DesktopExtensionsScreen(
                                                        viewModel = extensionsViewModel,
                                                    )
                                                    DesktopTab.Library -> DesktopLibraryScreen(
                                                        libraryStore = libraryStore,
                                                        onOpenItem = { item, sourceId ->
                                                            selectedSourcePref.set(sourceId)
                                                            selectedMedia = item
                                                        },
                                                    )
                                                    DesktopTab.Settings -> Column(modifier = Modifier.fillMaxSize()) {
                                                        DesktopFirebaseSyncCard(
                                                            libraryStore = libraryStore,
                                                            repositoryManager = remember { DesktopRepositoryManager() },
                                                            extensionsViewModel = extensionsViewModel,
                                                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                                                        )
                                                        DesktopSettingsScreen(
                                                            appSettings = appSettings,
                                                            onOpenDonateDialog = {
                                                                isStartupDonatePrompt = false
                                                                showDonateDialog = true
                                                            },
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
                }
                }
                availableUpdate?.let { update ->
                    val updateScope = rememberCoroutineScope()
                    var updating by remember(update) { mutableStateOf(false) }
                    var updateProgress by remember(update) { mutableStateOf<Float?>(null) }
                    var updateError by remember(update) { mutableStateOf<String?>(null) }

                    AlertDialog(
                        onDismissRequest = { if (!updating) availableUpdate = null },
                        title = { Text("Update Available: v${update.latestVersion}") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "A new version of MicaReel is ready (current: v${update.currentVersion}).",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (update.releaseNotes.isNotBlank()) {
                                    Text(
                                        text = update.releaseNotes.take(260),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (updating) {
                                    val p = updateProgress
                                    if (p != null) {
                                        LinearProgressIndicator(
                                            progress = { p },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    Text(
                                        text = "Downloading installer...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                updateError?.let { err ->
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            WhiteButton(text = if (updating) "Downloading..." else "Install Update") {
                                if (!updating) {
                                    if (update.downloadUrl.endsWith(".exe", ignoreCase = true)) {
                                        updateScope.launch {
                                            updating = true
                                            updateError = null
                                            DesktopUpdateChecker.downloadAndLaunchInstaller(
                                                url = update.downloadUrl,
                                                onProgress = { updateProgress = it },
                                            ).onSuccess {
                                                SingleInstanceGuard.release()
                                                exitApplication()
                                            }.onFailure { err ->
                                                updating = false
                                                updateError = "Download failed: ${err.message}. Opening browser..."
                                                DesktopUpdateChecker.openUpdateUrl(update.downloadUrl)
                                            }
                                        }
                                    } else {
                                        DesktopUpdateChecker.openUpdateUrl(update.downloadUrl)
                                        availableUpdate = null
                                    }
                                }
                            }
                        },
                        dismissButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    enabled = !updating,
                                    onClick = {
                                        DesktopUpdateChecker.openUpdateUrl(update.releasePageUrl)
                                        availableUpdate = null
                                    },
                                ) {
                                    Text("Release Notes")
                                }
                                TextButton(
                                    enabled = !updating,
                                    onClick = { availableUpdate = null },
                                ) {
                                    Text("Later")
                                }
                            }
                        },
                    )
                }
                if (configuredPin.isNotEmpty() && !isAppUnlocked) {
                    var enteredPin by remember { mutableStateOf("") }
                    var pinErr by remember { mutableStateOf(false) }
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("🔒 Enter MicaReel PIN") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = enteredPin,
                                    onValueChange = {
                                        if (it.length <= 6 && it.all(Char::isDigit)) {
                                            enteredPin = it
                                            pinErr = false
                                        }
                                    },
                                    placeholder = { Text("PIN") },
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                )
                                if (pinErr) {
                                    Text("Incorrect PIN", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        confirmButton = {
                            WhiteButton(text = "Unlock") {
                                if (enteredPin == configuredPin) {
                                    isAppUnlocked = true
                                } else {
                                    pinErr = true
                                    enteredPin = ""
                                }
                            }
                        },
                    )
                }
                if (showOnboardingDialog) {
                    val onboardScope = rememberCoroutineScope()
                    var repoUrl by remember { mutableStateOf("") }
                    var repoName by remember { mutableStateOf("") }
                    var repoBusy by remember { mutableStateOf(false) }
                    var repoErr by remember { mutableStateOf<String?>(null) }
                    AlertDialog(
                        onDismissRequest = {},
                        title = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Welcome to MicaReel", fontWeight = FontWeight.Bold)
                                Text(
                                    "Quick 1-time setup to start watching",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                val steps = listOf(
                                    "1" to "Find a repository link (repo.json / cloudstreamrepo://) or shortcode on Google.",
                                    "2" to "Paste the link or shortcode in the box below.",
                                    "3" to "Click \"Add Repository\" to load plugins automatically.",
                                    "4" to "Open Extensions, install your favorite sources, then go to Home or Search!",
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        steps.forEach { (num, desc) ->
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                                ) {
                                                    Text(
                                                        text = num,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    )
                                                }
                                                Text(
                                                    text = desc,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = "Tip: You can also double-click any .cs3 file on your PC to import it directly.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                androidx.compose.material3.OutlinedTextField(
                                    value = repoUrl,
                                    onValueChange = { repoUrl = it; repoErr = null },
                                    label = { Text("Repository URL or shortcode") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                androidx.compose.material3.OutlinedTextField(
                                    value = repoName,
                                    onValueChange = { repoName = it },
                                    label = { Text("Name (optional)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                repoErr?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        confirmButton = {
                            WhiteButton(text = if (repoBusy) "Adding..." else "Add Repository") {
                                val trimmed = repoUrl.trim()
                                if (trimmed.isEmpty()) {
                                    repoErr = "Please enter a repository URL or shortcode"
                                } else if (!repoBusy) {
                                    repoBusy = true
                                    repoErr = null
                                    onboardScope.launch {
                                        runCatching {
                                            val (resolvedInfo, _) = repositoryManager.getPlugins(
                                                com.lagradost.cloudstream4.viewmodels.RepositoryInfo(
                                                    null,
                                                    repoName.trim().ifBlank { "Repository" },
                                                    trimmed,
                                                    null,
                                                ),
                                                kotlin.uuid.Uuid.random(),
                                            )
                                            repositoryManager.updateRepositoryInfo(resolvedInfo)
                                            extensionsViewModel.onAction(ExtensionsAction.Init)
                                            onboardingDonePref.set(true)
                                            activeTab = DesktopTab.Extensions
                                            showOnboardingDialog = false
                                        }.onFailure { err ->
                                            repoErr = err.message ?: "Invalid repository URL or shortcode"
                                        }
                                        repoBusy = false
                                    }
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(
                                enabled = !repoBusy,
                                onClick = {
                                    onboardingDonePref.set(true)
                                    showOnboardingDialog = false
                                },
                            ) { Text("Skip") }
                        },
                    )
                }
                if (showJoinPartyDialog) {
                    val partyScope = rememberCoroutineScope()
                    var joinCode by remember { mutableStateOf("") }
                    var joinBusy by remember { mutableStateOf(false) }
                    var joinErr by remember { mutableStateOf<String?>(null) }
                    AlertDialog(
                        onDismissRequest = { if (!joinBusy) showJoinPartyDialog = false },
                        title = { Text("👥 Join Watch Together") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    "Enter the 6-character room code shared by your friend (works across Windows & Android).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                androidx.compose.material3.OutlinedTextField(
                                    value = joinCode,
                                    onValueChange = { joinCode = it.uppercase().take(8); joinErr = null },
                                    placeholder = { Text("e.g. A1B2C3") },
                                    singleLine = true,
                                )
                                joinErr?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        confirmButton = {
                            WhiteButton(text = if (joinBusy) "Joining..." else "Join Room") {
                                if (!joinBusy && joinCode.isNotBlank()) {
                                    joinBusy = true
                                    joinErr = null
                                    partyScope.launch {
                                        DesktopWatchTogether.fetchRoom(joinCode)
                                            .onSuccess { room ->
                                                val parsedHeaders = runCatching {
                                                    kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(room.headersJson)
                                                }.getOrDefault(emptyMap())
                                                val resolvedType = com.lagradost.cloudstream3.utils.ExtractorLinkType.entries
                                                    .firstOrNull { it.name.equals(room.linkType, ignoreCase = true) }
                                                    ?: if (room.streamUrl.contains(".m3u8", ignoreCase = true)) {
                                                        com.lagradost.cloudstream3.utils.ExtractorLinkType.M3U8
                                                    } else {
                                                        com.lagradost.cloudstream3.utils.ExtractorLinkType.VIDEO
                                                    }
                                                val link = com.lagradost.cloudstream3.utils.newExtractorLink(
                                                    source = room.sourceName,
                                                    name = room.mediaTitle,
                                                    url = room.streamUrl,
                                                    type = resolvedType,
                                                ) {
                                                    this.referer = room.referer
                                                    this.headers = parsedHeaders
                                                }
                                                activePlayerRequest = InbuiltPlayerRequest(
                                                    title = room.mediaTitle,
                                                    links = listOf(link),
                                                    subtitles = emptyList(),
                                                    initialLink = link,
                                                    watchPartyCode = room.code,
                                                    isWatchPartyHost = false,
                                                )
                                                showJoinPartyDialog = false
                                            }
                                            .onFailure { joinErr = it.message ?: "Failed to join room" }
                                        joinBusy = false
                                    }
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(enabled = !joinBusy, onClick = { showJoinPartyDialog = false }) { Text("Cancel") }
                        },
                    )
                }
                if (showDonateDialog) {
                    DonateDialog(
                        onDismiss = {
                            showDonateDialog = false
                            isStartupDonatePrompt = false
                        },
                        onDismissForever = if (isStartupDonatePrompt) {
                            {
                                DonationPromptTracker.markDismissedForever()
                                showDonateDialog = false
                                isStartupDonatePrompt = false
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun DesktopTopHeader(
    activeTab: DesktopTab,
    activeThemeMode: CloudStreamThemeMode,
    onOpenParty: () -> Unit = {},
    onCycleTheme: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isHovered) 1.03f else 1f,
        animationSpec = tween(140),
        label = "ThemeBtnScale",
    )
    val bgColor by animateColorAsState(
        targetValue = if (isHovered) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = tween(160),
        label = "ThemeBtnBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isHovered) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        },
        animationSpec = tween(160),
        label = "ThemeBtnBorder",
    )

    val themeGlyph = when (activeThemeMode) {
        CloudStreamThemeMode.Dark -> "☾"
        CloudStreamThemeMode.AmoledLight -> "☀"
        CloudStreamThemeMode.SilentBlue -> "◈"
        CloudStreamThemeMode.FollowSystem -> "⚙"
        else -> "◐"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                text = activeTab.label,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Shortcut: ${activeTab.shortcutHint}  •  Toggle sidebar: Ctrl+B",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = onOpenParty,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("👥 Party", style = MaterialTheme.typography.labelMedium)
            }
            Surface(
                onClick = onCycleTheme,
                interactionSource = interactionSource,
                shape = RoundedCornerShape(10.dp),
                color = bgColor,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .hoverable(interactionSource)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
            ) {
                AnimatedContent(
                    targetState = activeThemeMode,
                    transitionSpec = {
                        (fadeIn(tween(150)) + slideInVertically { it / 3 }) togetherWith
                            (fadeOut(tween(120)) + slideOutVertically { -it / 3 })
                    },
                    label = "ThemeLabelAnim",
                ) { mode ->
                    Text(
                        text = "$themeGlyph Theme: ${mode.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}
