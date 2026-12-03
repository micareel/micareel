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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream4.compose.LocalFocusOutlineDefault
import com.lagradost.cloudstream4.theme.CloudStreamTheme
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import com.lagradost.cloudstream4.viewmodels.ExtensionsAction
import com.lagradost.cloudstream4.viewmodels.ExtensionsViewModel2
import kotlinx.coroutines.delay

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

fun main() = application {
    val windowState = rememberWindowState(width = 1280.dp, height = 800.dp)
    var activeTab by remember { mutableStateOf(DesktopTab.Home) }
    var sidebarExpanded by remember { mutableStateOf(true) }
    var selectedMedia by remember { mutableStateOf<SearchResponse?>(null) }
    var activePlayerRequest by remember { mutableStateOf<InbuiltPlayerRequest?>(null) }
    var isClosing by remember { mutableStateOf(false) }
    var isMinimizing by remember { mutableStateOf(false) }

    LaunchedEffect(isClosing) {
        if (isClosing) {
            delay(185)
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
        LaunchedEffect(window) {
            enableWindows11DwmAnimations(window)
        }
        val appSettings = rememberAppSettings()
        val mediaRepository = remember { DesktopMediaRepository() }
        val libraryStore = remember { DesktopLibraryStore() }
        @OptIn(InternalAPI::class)
        val extensionsViewModel = remember(appSettings) {
            ExtensionsViewModel2(
                settings = appSettings,
                manager = DesktopRepositoryManager(),
            )
        }
        LaunchedEffect(extensionsViewModel) {
            DesktopNetworkConfig.applyDoh()
            extensionsViewModel.onAction(ExtensionsAction.Init)
        }
        val extensionsState by extensionsViewModel.state.collectAsState()
        val downloadedPlugins = remember(extensionsState.plugins) {
            extensionsState.plugins.data.values.toList()
        }
        var showDonateDialog by remember { mutableStateOf(false) }
        var isStartupDonatePrompt by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (DonationPromptTracker.shouldShowOnStartup()) {
                isStartupDonatePrompt = true
                showDonateDialog = true
            }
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
            targetValue = if (isClosing || isMinimizing || windowState.isMinimized) 0f else 1f,
            animationSpec = tween(durationMillis = if (isClosing) 180 else 160, easing = fluentDecelerate),
            label = "WindowAlpha",
        )
        val windowScale by animateFloatAsState(
            targetValue = when {
                isClosing -> 0.94f
                isMinimizing || windowState.isMinimized -> 0.88f
                else -> 1f
            },
            animationSpec = tween(durationMillis = if (isClosing) 180 else 160, easing = fluentDecelerate),
            label = "WindowScale",
        )
        val windowOffsetY by animateFloatAsState(
            targetValue = if (isMinimizing || windowState.isMinimized) 44f else 0f,
            animationSpec = tween(durationMillis = 160, easing = fluentDecelerate),
            label = "WindowOffsetY",
        )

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
                if (playerReq != null) {
                    val isFullscreen = windowState.placement == WindowPlacement.Fullscreen
                    DesktopInbuiltPlayerScreen(
                        request = playerReq,
                        repository = mediaRepository,
                        libraryStore = libraryStore,
                        isFullscreen = isFullscreen,
                        onToggleFullscreen = {
                            windowState.placement = if (isFullscreen) {
                                WindowPlacement.Floating
                            } else {
                                WindowPlacement.Fullscreen
                            }
                        },
                        onBack = {
                            if (isFullscreen) {
                                windowState.placement = WindowPlacement.Floating
                            }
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
                            onMinimize = { isMinimizing = true },
                            onToggleSidebar = { sidebarExpanded = !sidebarExpanded },
                        )
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            Windows11NavigationPane(
                                activeTab = activeTab,
                                expanded = sidebarExpanded,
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
                                                    onOpenDetails = { selectedMedia = it },
                                                    onPlayInbuilt = { activePlayerRequest = it },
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
                                                    DesktopTab.Settings -> DesktopSettingsScreen(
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

@Composable
private fun DesktopTopHeader(
    activeTab: DesktopTab,
    activeThemeMode: CloudStreamThemeMode,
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
