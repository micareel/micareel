package com.lagradost.micareel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import com.lagradost.cloudstream4.viewmodels.ExtensionsAction
import com.lagradost.cloudstream4.viewmodels.ExtensionsViewModel2
import com.lagradost.cloudstream4.viewmodels.PluginStatus
import com.lagradost.cloudstream4.viewmodels.RepositoryInfo
import kotlinx.coroutines.launch

enum class AndroidTab(val label: String, val iconGlyph: String) {
    Home("Home", "⌂"),
    Search("Search", "⌕"),
    Library("Library", "★"),
    Downloads("Downloads", "⬇"),
    Extensions("Extensions", "⊞"),
}

private data class PendingAndroidStreamChoice(
    val title: String,
    val links: List<ExtractorLink>,
    val subtitles: List<SubtitleFile>,
    val episodes: List<Episode> = emptyList(),
    val epIndex: Int = -1,
    val mediaItem: SearchResponse,
    val source: AndroidSource,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MicaReelAndroidRoot(
    themeMode: CloudStreamThemeMode,
    onThemeModeChange: (CloudStreamThemeMode) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val repoManager = remember(context) { AndroidRepositoryManager(context) }
    val appSettings = rememberAppSettings()
    val extensionsVm = remember(repoManager, appSettings) { ExtensionsViewModel2(appSettings, repoManager) }

    val localCs3Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val extDir = java.io.File(java.io.File(context.filesDir, "MicaReel"), "Extensions").apply { mkdirs() }
                val fileName = (uri.lastPathSegment?.substringAfterLast('/') ?: "extension_${System.currentTimeMillis()}.cs3")
                    .let { if (it.endsWith(".cs3", ignoreCase = true)) it else "$it.cs3" }
                val dest = java.io.File(extDir, fileName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                extensionsVm.onAction(ExtensionsAction.Init)
            }
        }
    }
    val mediaRepo = remember(context) { AndroidMediaRepository(context) }
    val libraryStore = remember(context) { AndroidLibraryStore(context) }
    val downloadManager = remember(context) { AndroidOfflineDownloadManager(context) }
    var pendingDownloadSourcePick by remember {
        mutableStateOf<Pair<OfflineDownloadItem, List<ExtractorLink>>?>(null)
    }
    var pendingDownloadSwitchTarget by remember { mutableStateOf<OfflineDownloadItem?>(null) }
    var downloadStatusToast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(downloadStatusToast) {
        val msg = downloadStatusToast ?: return@LaunchedEffect
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        downloadStatusToast = null
    }
    var localBackupStatus by remember { mutableStateOf<String?>(null) }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val bundle = kotlinx.serialization.json.buildJsonObject {
                        put("library", kotlinx.serialization.json.JsonPrimitive(libraryStore.exportJson()))
                        put("repositories", kotlinx.serialization.json.JsonPrimitive(repoManager.exportRepositoriesJson()))
                    }.toString()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bundle.toByteArray(Charsets.UTF_8))
                    }
                    localBackupStatus = "Backup exported ✓"
                }.onFailure { err ->
                    localBackupStatus = "Export failed: ${err.message}"
                }
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    }.orEmpty()
                    val parsed = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                    val libRaw = (parsed?.get("library") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: raw
                    val repoRaw = (parsed?.get("repositories") as? kotlinx.serialization.json.JsonPrimitive)?.content
                    val okLib = libraryStore.importJson(libRaw)
                    val okRepo = if (!repoRaw.isNullOrBlank()) {
                        repoManager.importRepositoriesJson(repoRaw).also {
                            if (it) extensionsVm.onAction(ExtensionsAction.Init)
                        }
                    } else false
                    localBackupStatus = if (okLib || okRepo) "Backup restored ✓" else "Invalid backup file"
                }.onFailure { err ->
                    localBackupStatus = "Import failed: ${err.message}"
                }
            }
        }
    }

    LaunchedEffect(extensionsVm) {
        extensionsVm.onAction(ExtensionsAction.Init)
    }

    val extState by extensionsVm.state.collectAsState()
    val libraryState by libraryStore.state.collectAsState()

    var androidFirstSyncSkip by remember { mutableStateOf(true) }
    LaunchedEffect(libraryState) {
        if (androidFirstSyncSkip) {
            androidFirstSyncSkip = false
            return@LaunchedEffect
        }
        if (!AndroidFirebaseSync.isConfigured || AndroidFirebaseSync.loadSession(context) == null) return@LaunchedEffect
        kotlinx.coroutines.delay(5_000)
        val bundle = kotlinx.serialization.json.buildJsonObject {
            put("library", kotlinx.serialization.json.JsonPrimitive(libraryStore.exportJson()))
            put("repositories", kotlinx.serialization.json.JsonPrimitive(repoManager.exportRepositoriesJson()))
        }.toString()
        AndroidFirebaseSync.pushLibrary(context, bundle)
    }

    val downloadedPlugins = remember(extState.plugins) {
        extState.plugins.data.values.filter { !it.downloadLocation.isNullOrBlank() }
    }
    val sources = remember(downloadedPlugins) { mediaRepo.availableSources(downloadedPlugins) }
    val appPrefs = remember(context) { AndroidNetworkConfig.preferences(context) }
    var activeSource by remember { mutableStateOf<AndroidSource?>(null) }
    LaunchedEffect(sources) {
        val savedId = appPrefs.getString("android_last_source_id", null)
        val restored = savedId?.let { id -> sources.firstOrNull { it.id == id } }
        activeSource = when {
            restored != null -> restored
            activeSource != null && sources.any { it.id == activeSource?.id } -> activeSource
            else -> sources.firstOrNull()
        }
    }
    val selectAndRememberSource: (AndroidSource) -> Unit = { src ->
        activeSource = src
        appPrefs.edit().putString("android_last_source_id", src.id).apply()
    }

    var currentTab by remember { mutableStateOf(AndroidTab.Home) }
    var homeRefreshNonce by remember { mutableIntStateOf(0) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showDonateDialog by remember { mutableStateOf(false) }
    var showJoinPartyDialog by remember { mutableStateOf(false) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var activeProfile by remember { mutableStateOf(AndroidProfiles.getActiveProfile(context)) }
    var showAddRepoDialog by remember { mutableStateOf(false) }
    var showOnboardingDialog by remember {
        mutableStateOf(
            !AndroidNetworkConfig.preferences(context).getBoolean("android_onboarding_repo_done", false) &&
                repoManager.getRepositories().isEmpty(),
        )
    }
    var androidPinStored by remember { mutableStateOf(AndroidNetworkConfig.preferences(context).getString("android_app_pin", "").orEmpty().trim()) }
    var isAndroidUnlocked by remember { mutableStateOf(androidPinStored.isEmpty()) }
    var startupUpdateBanner by remember { mutableStateOf<AndroidUpdateInfo?>(null) }

    LaunchedEffect(Unit) {
        launch { AndroidTelemetry.sendHeartbeatIfDue(context) }
        if (AndroidFirebaseSync.isConfigured && AndroidFirebaseSync.loadSession(context) != null) {
            launch {
                AndroidFirebaseSync.pullLibrary(context).onSuccess { raw ->
                    if (!raw.isNullOrBlank()) {
                        runCatching {
                            val parsed = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                            val libRaw = (parsed?.get("library") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: raw
                            val repoRaw = (parsed?.get("repositories") as? kotlinx.serialization.json.JsonPrimitive)?.content
                            libraryStore.importJson(libRaw)
                            if (!repoRaw.isNullOrBlank() && repoManager.importRepositoriesJson(repoRaw)) {
                                extensionsVm.onAction(ExtensionsAction.Init)
                            }
                        }
                    }
                }
            }
        }
        val prefs = AndroidNetworkConfig.preferences(context)
        val lastShown = prefs.getLong("android_donate_v2_last_shown", 0L)
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - lastShown >= sevenDaysMs) {
            showDonateDialog = true
            prefs.edit().putLong("android_donate_v2_last_shown", System.currentTimeMillis()).apply()
        }
        AndroidUpdater.checkForUpdate().getOrNull()?.let { info ->
            if (AndroidUpdater.isNewerVersion(info.versionTag, BuildConfig.VERSION_NAME)) {
                startupUpdateBanner = info
            }
        }
    }

    var selectedPreview by remember { mutableStateOf<Pair<SearchResponse, AndroidSource>?>(null) }
    var pendingStreamChoice by remember { mutableStateOf<PendingAndroidStreamChoice?>(null) }
    var activePlayerRequest by remember { mutableStateOf<AndroidPlayerRequest?>(null) }
    var isExtracting by remember { mutableStateOf(false) }
    var extractionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var extractionMessage by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = isExtracting) {
        extractionJob?.cancel()
        extractionJob = null
        isExtracting = false
    }

    var lastBackPressMs by remember { mutableStateOf(0L) }
    val hostAct = context as? android.app.Activity
    BackHandler(
        enabled = !isExtracting && activePlayerRequest == null && selectedPreview == null &&
            !showSettings && !showOnboardingDialog && isAndroidUnlocked &&
            !showProfileDialog && !showJoinPartyDialog && !showDonateDialog &&
            !showAddRepoDialog && !showSourcePicker,
    ) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 2_000L) {
            hostAct?.finish()
        } else {
            lastBackPressMs = now
            android.widget.Toast.makeText(context, "Press Back again to exit", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Active full-screen player
    val playerReq = activePlayerRequest
    if (playerReq != null) {
        AndroidInbuiltPlayerScreen(
            request = playerReq,
            repository = mediaRepo,
            libraryStore = libraryStore,
            onBack = { activePlayerRequest = null },
        )
        return
    }

    fun launchStreamExtraction(
        item: SearchResponse,
        source: AndroidSource,
        title: String,
        data: String,
        episodes: List<Episode> = emptyList(),
        epIndex: Int = -1,
        hostPartyCode: String? = null,
    ) {
        isExtracting = true
        extractionMessage = null
        extractionJob?.cancel()
        val liveLinksFlow = kotlinx.coroutines.flow.MutableStateFlow<List<ExtractorLink>>(emptyList())
        var playerLaunched = false
        extractionJob = scope.launch {
            runCatching {
                mediaRepo.loadLinksStreaming(source, data) { link, subs ->
                    val updated = (liveLinksFlow.value + link).distinctBy { it.url }
                    liveLinksFlow.value = updated
                    if (!playerLaunched) {
                        playerLaunched = true
                        isExtracting = false
                        activePlayerRequest = AndroidPlayerRequest(
                            title = title,
                            links = updated,
                            subtitles = subs,
                            initialLink = link,
                            initialSubtitle = subs.firstOrNull {
                                val l = it.lang.lowercase()
                                l.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(l)
                            } ?: subs.firstOrNull(),
                            seriesName = item.name,
                            episodes = episodes,
                            currentEpisodeIndex = epIndex,
                            source = source,
                            mediaItem = item,
                            watchPartyCode = hostPartyCode,
                            isWatchPartyHost = hostPartyCode != null,
                            liveLinks = liveLinksFlow,
                        )
                    }
                }
            }.onSuccess { extracted ->
                isExtracting = false
                if (!playerLaunched && extracted.links.isEmpty()) {
                    extractionMessage = "No playable streams found for $title"
                } else if (extracted.links.isNotEmpty()) {
                    liveLinksFlow.value = extracted.links
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                isExtracting = false
                if (!playerLaunched) {
                    extractionMessage = err.message ?: "Failed to extract streams"
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("MicaReel", fontWeight = FontWeight.Bold)
                },
                actions = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 10.dp),
                    ) {
                        if (currentTab == AndroidTab.Home) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { showJoinPartyDialog = true },
                            ) {
                                Text(
                                    text = "👥 Party",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { homeRefreshNonce++ },
                            ) {
                                Text(
                                    text = "↻",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                        Surface(
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = Color.Transparent,
                            border = BorderStroke(2.dp, Color.White.copy(alpha = 0.32f)),
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { showProfileDialog = true },
                        ) {
                            AndroidProfileAvatarImage(
                                avatarKey = activeProfile.avatarKey,
                                size = 36.dp,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            modifier = Modifier.clickable { showSettings = true },
                        ) {
                            Text(
                                text = "⚙ Settings",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 4.dp,
            ) {
                AndroidTab.entries.forEach { tab ->
                    val isSelected = currentTab == tab
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { currentTab = tab },
                        icon = {
                            Text(
                                text = tab.iconGlyph,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (currentTab) {
                AndroidTab.Home -> Column(modifier = Modifier.fillMaxSize()) {
                    startupUpdateBanner?.let { info ->
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Update available: ${info.versionTag}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        startupUpdateBanner = null
                                        showSettings = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                ) {
                                    Text("Install")
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.14f),
                                    modifier = Modifier.clickable { startupUpdateBanner = null },
                                ) {
                                    Text(
                                        text = "✕",
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                    val currentHomeSource = activeSource
                    if (currentHomeSource == null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Card(
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "No Sources Installed",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "Add a repository or install an extension to browse movies, series, anime & live TV.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(onClick = { currentTab = AndroidTab.Extensions }) {
                                            Text("Open Extensions")
                                        }
                                        OutlinedButton(onClick = { showAddRepoDialog = true }) {
                                            Text("+ Add Repo")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        AndroidHomeScreen(
                            source = currentHomeSource,
                            sources = sources,
                            onSelectSource = selectAndRememberSource,
                            refreshNonce = homeRefreshNonce,
                            onRefresh = { homeRefreshNonce++ },
                            mediaRepo = mediaRepo,
                            libraryState = libraryState,
                            onItemClick = { item, src -> selectedPreview = item to src },
                        )
                    }
                }

                AndroidTab.Search -> AndroidSearchScreen(
                    sources = sources,
                    mediaRepo = mediaRepo,
                    onItemClick = { item, src -> selectedPreview = item to src },
                )

                AndroidTab.Library -> AndroidLibraryScreen(
                    libraryState = libraryState,
                    sources = sources,
                    onItemClick = { item, src -> selectedPreview = item to src },
                    onRemoveHistory = { url -> libraryStore.removeFromHistory(url) },
                    onClearHistory = { libraryStore.clearHistory() },
                )

                AndroidTab.Downloads -> AndroidDownloadsScreen(
                    downloadManager = downloadManager,
                    onPlayOffline = { dl ->
                        val f = java.io.File(dl.localPath)
                        val isCompleteFile = dl.status == OfflineDownloadStatus.Completed && f.exists() && f.length() >= 512_000L
                        scope.launch {
                            val localLink = if (isCompleteFile) {
                                com.lagradost.cloudstream3.utils.newExtractorLink(
                                    source = "Offline",
                                    name = dl.title,
                                    url = android.net.Uri.fromFile(f).toString(),
                                    type = com.lagradost.cloudstream3.utils.ExtractorLinkType.VIDEO,
                                ) {
                                    this.quality = if (dl.quality > 0) dl.quality else 0
                                }
                            } else if (dl.streamUrl.isNotBlank()) {
                                val parsedHeaders = runCatching {
                                    kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(dl.headersJson)
                                }.getOrDefault(emptyMap())
                                com.lagradost.cloudstream3.utils.newExtractorLink(
                                    source = dl.sourceDisplayName.ifBlank { "Stream" },
                                    name = dl.title,
                                    url = dl.streamUrl,
                                    type = if (dl.streamUrl.contains(".m3u8", ignoreCase = true)) {
                                        com.lagradost.cloudstream3.utils.ExtractorLinkType.M3U8
                                    } else {
                                        com.lagradost.cloudstream3.utils.ExtractorLinkType.VIDEO
                                    },
                                ) {
                                    this.referer = dl.referer
                                    this.headers = parsedHeaders
                                }
                            } else {
                                downloadStatusToast = "Offline file missing — please re-download"
                                return@launch
                            }
                            activePlayerRequest = AndroidPlayerRequest(
                                title = dl.title,
                                links = listOf(localLink),
                                subtitles = emptyList(),
                                initialLink = localLink,
                                seriesName = dl.seriesTitle,
                            )
                        }
                    },
                    onSwitchSourceForDownload = { dl ->
                        val src = sources.firstOrNull { it.id == dl.sourceId }
                        if (src == null || dl.episodeData.isBlank()) {
                            downloadStatusToast = "Source extension not found — install ${dl.sourceDisplayName.ifBlank { "source" }}"
                        } else {
                            isExtracting = true
                            extractionJob?.cancel()
                            extractionJob = scope.launch {
                                runCatching { mediaRepo.loadLinks(src, dl.episodeData) }
                                    .onSuccess { extracted ->
                                        isExtracting = false
                                        if (extracted.links.isEmpty()) {
                                            downloadStatusToast = "No alternate streams found"
                                        } else {
                                            pendingDownloadSwitchTarget = dl
                                            pendingDownloadSourcePick = dl to extracted.links
                                        }
                                    }
                                    .onFailure { err ->
                                        isExtracting = false
                                        downloadStatusToast = err.message ?: "Failed to load sources"
                                    }
                            }
                        }
                    },
                )

                AndroidTab.Extensions -> AndroidExtensionsScreen(
                    extensionsVm = extensionsVm,
                    onAddRepoClick = { showAddRepoDialog = true },
                    onImportCs3Click = { localCs3Launcher.launch(arrayOf("*/*")) },
                )
            }

        }
    }

    // Details dialog
    selectedPreview?.let { (item, src) ->
        AndroidDetailsDialog(
            item = item,
            source = src,
            mediaRepo = mediaRepo,
            libraryStore = libraryStore,
            downloadManager = downloadManager,
            onDismiss = { selectedPreview = null },
            onOpenItem = { nextItem -> selectedPreview = nextItem to src },
            onPlayMovie = { title, data ->
                launchStreamExtraction(item, src, title, data)
            },
            onHostMovieParty = { title, data ->
                launchStreamExtraction(item, src, title, data, hostPartyCode = AndroidWatchTogether.generateRoomCode())
            },
            onPlayEpisode = { title, ep, allEps, idx ->
                launchStreamExtraction(item, src, title, ep.data, allEps, idx)
            },
            onDownloadMovie = { title, data ->
                val id = downloadManager.makeId(item.url, -1)
                downloadManager.enqueue(
                    OfflineDownloadItem(
                        id = id,
                        mediaType = "movie",
                        seriesTitle = title,
                        seriesUrl = item.url,
                        title = title,
                        episodeIndex = -1,
                        posterUrl = item.posterUrl,
                        sourceId = src.id,
                        sourceDisplayName = src.displayName,
                        episodeData = data,
                    ),
                )
                downloadStatusToast = "Downloading — check Downloads tab"
                scope.launch {
                    runCatching { mediaRepo.loadLinks(src, data) }
                        .onSuccess { extracted ->
                            val best = extracted.links
                                .distinctBy { it.url }
                                .sortedWith(
                                    compareBy<ExtractorLink> { it.isM3u8 || it.isDash }
                                        .thenByDescending { it.quality },
                                )
                                .firstOrNull()
                            if (best != null) {
                                downloadManager.retryWithLink(id, best)
                            }
                        }
                }
            },
            onDownloadEpisode = { seriesTitle, epTitle, ep, idx ->
                val id = downloadManager.makeId(item.url, idx)
                downloadManager.enqueue(
                    OfflineDownloadItem(
                        id = id,
                        mediaType = "series",
                        seriesTitle = seriesTitle,
                        seriesUrl = item.url,
                        title = epTitle,
                        episodeIndex = idx,
                        episodeNumber = ep.episode ?: (idx + 1),
                        seasonNumber = ep.season,
                        posterUrl = item.posterUrl,
                        sourceId = src.id,
                        sourceDisplayName = src.displayName,
                        episodeData = ep.data,
                    ),
                )
                downloadStatusToast = "Downloading $epTitle — check Downloads tab"
                downloadManager.launchExtraction {
                    runCatching { mediaRepo.loadLinks(src, ep.data) }
                        .onSuccess { extracted ->
                            val best = extracted.links
                                .distinctBy { it.url }
                                .sortedWith(
                                    compareBy<ExtractorLink> { it.isM3u8 || it.isDash }
                                        .thenByDescending { it.quality },
                                )
                                .firstOrNull()
                            if (best != null) {
                                downloadManager.retryWithLink(id, best)
                            }
                        }
                }
            },
        )
    }

    pendingDownloadSourcePick?.let { (entry, links) ->
        val sortedLinks = remember(links) {
            links.distinctBy { it.url }
                .sortedWith(
                    compareBy<ExtractorLink> { it.isM3u8 || it.isDash }
                        .thenByDescending { it.quality },
                )
        }
        val dlHealthMap = remember(sortedLinks) {
            androidx.compose.runtime.mutableStateMapOf<String, Pair<Boolean, Long>>()
        }
        LaunchedEffect(sortedLinks) {
            sortedLinks.forEach { link ->
                if (!dlHealthMap.containsKey(link.url)) {
                    launch(kotlinx.coroutines.Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val res = runCatching {
                            val c = (java.net.URL(link.url).openConnection() as java.net.HttpURLConnection).apply {
                                instanceFollowRedirects = true
                                connectTimeout = 3500
                                readTimeout = 3500
                                requestMethod = "HEAD"
                                if (link.referer.isNotBlank()) setRequestProperty("Referer", link.referer)
                                link.headers.forEach { (k, v) -> setRequestProperty(k, v) }
                            }
                            val code = c.responseCode
                            c.disconnect()
                            (code in 200..399) to (System.currentTimeMillis() - start).coerceAtLeast(1L)
                        }.getOrElse { false to -1L }
                        dlHealthMap[link.url] = res
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = {
                pendingDownloadSourcePick = null
                pendingDownloadSwitchTarget = null
            },
            title = {
                Text(
                    if (pendingDownloadSwitchTarget != null) "Switch Download Source (${sortedLinks.size})" else "Choose Download Source (${sortedLinks.size})",
                )
            },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sortedLinks) { link ->
                        val isDirect = !link.isM3u8 && !link.isDash
                        val health = dlHealthMap[link.url]
                        val dotColor = when {
                            health == null -> Color(0xFF94A3B8)
                            !health.first -> Color(0xFFEF4444)
                            health.second < 600L -> Color(0xFF22C55E)
                            else -> Color(0xFFF59E0B)
                        }
                        val healthLabel = when {
                            health == null -> "..."
                            !health.first -> "Down"
                            else -> "${health.second} ms"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val switchTarget = pendingDownloadSwitchTarget
                                    pendingDownloadSourcePick = null
                                    pendingDownloadSwitchTarget = null
                                    if (switchTarget != null) {
                                        downloadManager.retryWithLink(switchTarget.id, link)
                                        downloadStatusToast = "Retrying with ${link.name.ifBlank { link.source }}"
                                    } else {
                                        val headersJson = runCatching {
                                            kotlinx.serialization.json.Json.encodeToString(link.headers)
                                        }.getOrDefault("{}")
                                        downloadManager.enqueue(
                                            entry.copy(
                                                streamUrl = link.url,
                                                streamName = link.name.ifBlank { link.source },
                                                referer = link.referer,
                                                headersJson = headersJson,
                                            ),
                                        )
                                        downloadStatusToast = "Added to Downloads"
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        link.name.ifBlank { link.source },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        buildString {
                                            append(link.source)
                                            if (link.quality > 0) append(" • ${link.quality}p")
                                            append(if (isDirect) " • Direct MP4" else " • HLS/DASH")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(androidx.compose.foundation.shape.CircleShape)
                                                .background(dotColor),
                                        )
                                        Text(
                                            text = healthLabel,
                                            color = dotColor,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (isDirect) Color(0x3322C55E) else Color(0x33F59E0B),
                                    ) {
                                        Text(
                                            text = if (isDirect) "MP4" else "HLS",
                                            color = if (isDirect) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDownloadSourcePick = null
                    pendingDownloadSwitchTarget = null
                }) { Text("Cancel") }
            },
        )
    }

    if (isExtracting) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) {},
            contentAlignment = Alignment.Center,
        ) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text("Fetching stream links...")
                    TextButton(onClick = {
                        extractionJob?.cancel()
                        extractionJob = null
                        isExtracting = false
                    }) {
                        Text("Cancel")
                    }
                }
            }
        }
    }

    // Stream Picker dialog
    pendingStreamChoice?.let { choice ->
        AlertDialog(
            onDismissRequest = { pendingStreamChoice = null },
            title = { Text("Choose Stream") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(choice.links) { _, link ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pendingStreamChoice = null
                                    activePlayerRequest = AndroidPlayerRequest(
                                        title = choice.title,
                                        links = choice.links,
                                        subtitles = choice.subtitles,
                                        initialLink = link,
                                        initialSubtitle = choice.subtitles.firstOrNull(),
                                        seriesName = choice.mediaItem.name,
                                        episodes = choice.episodes,
                                        currentEpisodeIndex = choice.epIndex,
                                        source = choice.source,
                                        mediaItem = choice.mediaItem,
                                    )
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(link.name.ifBlank { link.source }, style = MaterialTheme.typography.titleSmall)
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
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("Stream URL", link.url))
                                        },
                                    ) { Text("Copy URL") }
                                    OutlinedButton(
                                        onClick = {
                                            pendingStreamChoice = null
                                            val extIntent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(Uri.parse(link.url), "video/*")
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            runCatching { context.startActivity(Intent.createChooser(extIntent, "Open with")) }
                                        },
                                    ) { Text("External") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingStreamChoice = null }) { Text("Cancel") }
            },
        )
    }

    // Source picker dialog
    if (showSourcePicker) {
        AlertDialog(
            onDismissRequest = { showSourcePicker = false },
            title = { Text("Select Provider") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sources) { src ->
                        val selected = src.id == activeSource?.id
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectAndRememberSource(src)
                                    showSourcePicker = false
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(src.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(src.subtitle, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSourcePicker = false }) { Text("Close") }
            },
        )
    }

    // Full-screen Material 3 Settings Screen
    if (showSettings) {
        var currentDoh by remember { mutableStateOf(AndroidNetworkConfig.currentProvider()) }
        var updateStatus by remember { mutableStateOf<String?>(null) }
        var availableUpdate by remember { mutableStateOf<AndroidUpdateInfo?>(null) }
        var checkingUpdate by remember { mutableStateOf(false) }
        var downloadingUpdate by remember { mutableStateOf(false) }
        var downloadPct by remember { mutableIntStateOf(0) }
        BackHandler(enabled = !downloadingUpdate) {
            showSettings = false
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            TextButton(
                                enabled = !downloadingUpdate,
                                onClick = { showSettings = false },
                            ) {
                                Text("← Back", fontWeight = FontWeight.SemiBold)
                            }
                        },
                        title = { Text("Settings", fontWeight = FontWeight.Bold) },
                        actions = {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                modifier = Modifier.padding(end = 12.dp),
                            ) {
                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        },
                    )
                },
            ) { settingsPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(settingsPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CloudStreamThemeMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = themeMode == mode,
                                        onClick = { onThemeModeChange(mode) },
                                        label = { Text(mode.name) },
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        var maxConcurrent by remember { mutableIntStateOf(downloadManager.getMaxConcurrent()) }
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Downloads & Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Choose how many episodes can download at the same time. Extra items wait in queue automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(1, 2, 3).forEach { count ->
                                    FilterChip(
                                        selected = maxConcurrent == count,
                                        onClick = {
                                            maxConcurrent = count
                                            downloadManager.setMaxConcurrent(count)
                                        },
                                        label = { Text("$count at a time") },
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Network & DNS-over-HTTPS (DoH)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Use encrypted DNS to bypass ISP blocks on streaming domains.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AndroidDohProvider.entries.forEach { provider ->
                                    FilterChip(
                                        selected = currentDoh == provider,
                                        onClick = {
                                            currentDoh = provider
                                            AndroidNetworkConfig.setProvider(provider)
                                        },
                                        label = { Text(provider.label) },
                                    )
                                }
                            }
                        }
                    }

                    Text("Updates", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text("App Updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            enabled = !checkingUpdate && !downloadingUpdate,
                            onClick = {
                                checkingUpdate = true
                                updateStatus = "Checking GitHub Releases..."
                                scope.launch {
                                    AndroidUpdater.checkForUpdate()
                                        .onSuccess { info ->
                                            if (info == null) {
                                                availableUpdate = null
                                                updateStatus = "No Android APK found in latest release"
                                            } else if (AndroidUpdater.isNewerVersion(info.versionTag, BuildConfig.VERSION_NAME)) {
                                                availableUpdate = info
                                                updateStatus = "Update available: ${info.versionTag} (${info.apkName})"
                                            } else {
                                                availableUpdate = null
                                                updateStatus = "You are up to date (v${BuildConfig.VERSION_NAME}) ✓"
                                            }
                                            checkingUpdate = false
                                        }
                                        .onFailure { err ->
                                            updateStatus = err.message ?: "Could not check updates"
                                            checkingUpdate = false
                                        }
                                }
                            },
                        ) {
                            Text(if (checkingUpdate) "Checking..." else "Check for Updates")
                        }
                        availableUpdate?.let { info ->
                            Button(
                                enabled = !downloadingUpdate,
                                onClick = {
                                    downloadingUpdate = true
                                    downloadPct = 0
                                    updateStatus = "Downloading ${info.apkName}..."
                                    scope.launch {
                                        AndroidUpdater.downloadAndInstallApk(context, info) { pct ->
                                            downloadPct = pct
                                            updateStatus = "Downloading ${info.apkName}... $pct%"
                                        }.onSuccess {
                                            updateStatus = "Opening installer..."
                                        }.onFailure { err ->
                                            updateStatus = err.message ?: "Download failed"
                                        }
                                        downloadingUpdate = false
                                    }
                                },
                            ) {
                                Text(if (downloadingUpdate) "$downloadPct%" else "Install")
                            }
                        }
                    }
                    if (downloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { downloadPct / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    updateStatus?.let { st ->
                        Text(st, style = MaterialTheme.typography.bodySmall)
                    }

                    Text("Account & Sync", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text("Cloud Sync & Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    var fbSession by remember { mutableStateOf(AndroidFirebaseSync.loadSession(context)) }
                    var fbEmail by remember { mutableStateOf("") }
                    var fbPassword by remember { mutableStateOf("") }
                    var fbShowPassword by remember { mutableStateOf(false) }
                    var fbStatus by remember { mutableStateOf<String?>(null) }
                    var fbBusy by remember { mutableStateOf(false) }

                    if (!AndroidFirebaseSync.isConfigured) {
                        Text(
                            text = "Cloud Sync is not configured in this build.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (fbSession != null) {
                        Text("Signed in: ${fbSession?.email}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !fbBusy,
                                onClick = {
                                    fbBusy = true
                                    fbStatus = "Uploading library & repos..."
                                    scope.launch {
                                        val repoCount = repoManager.getRepositories().size
                                        val libState = libraryStore.state.value
                                        val bundle = kotlinx.serialization.json.buildJsonObject {
                                            put("library", kotlinx.serialization.json.JsonPrimitive(libraryStore.exportJson()))
                                            put("repositories", kotlinx.serialization.json.JsonPrimitive(repoManager.exportRepositoriesJson()))
                                        }.toString()
                                        AndroidFirebaseSync.pushLibrary(context, bundle)
                                            .onSuccess {
                                                fbStatus = "Uploaded ✓ (${libState.history.size} history, ${libState.bookmarks.size} saved, $repoCount repos)"
                                            }
                                            .onFailure { fbStatus = it.message ?: "Upload failed" }
                                        fbBusy = false
                                    }
                                },
                            ) { Text("↑ Upload") }
                            OutlinedButton(
                                enabled = !fbBusy,
                                onClick = {
                                    fbBusy = true
                                    fbStatus = "Downloading library & repos..."
                                    scope.launch {
                                        AndroidFirebaseSync.pullLibrary(context)
                                            .onSuccess { raw ->
                                                if (raw.isNullOrBlank()) {
                                                    fbStatus = "No cloud backup found"
                                                } else {
                                                    val parsed = runCatching {
                                                        kotlinx.serialization.json.Json.parseToJsonElement(raw)
                                                            as? kotlinx.serialization.json.JsonObject
                                                    }.getOrNull()
                                                    val libRaw = parsed?.get("library")?.let {
                                                        (it as? kotlinx.serialization.json.JsonPrimitive)?.content
                                                    } ?: raw
                                                    val repoRaw = parsed?.get("repositories")?.let {
                                                        (it as? kotlinx.serialization.json.JsonPrimitive)?.content
                                                    }
                                                    val okLib = libraryStore.importJson(libRaw)
                                                    val okRepo = if (!repoRaw.isNullOrBlank()) {
                                                        repoManager.importRepositoriesJson(repoRaw).also {
                                                            if (it) extensionsVm.onAction(ExtensionsAction.Init)
                                                        }
                                                    } else {
                                                        false
                                                    }
                                                    val repoCount = repoManager.getRepositories().size
                                                    val libState = libraryStore.state.value
                                                    fbStatus = when {
                                                        okLib && okRepo -> "Synced ✓ (${libState.history.size} history, ${libState.bookmarks.size} saved, $repoCount repos)"
                                                        okLib -> "Library restored ✓ (${libState.history.size} history, no repos in backup)"
                                                        okRepo -> "Repos restored ✓ ($repoCount repos)"
                                                        else -> "Could not parse backup"
                                                    }
                                                }
                                            }
                                            .onFailure { fbStatus = it.message ?: "Download failed" }
                                        fbBusy = false
                                    }
                                },
                            ) { Text("↓ Sync") }
                            TextButton(onClick = {
                                AndroidFirebaseSync.signOut(context)
                                fbSession = null
                                fbStatus = "Signed out"
                            }) { Text("Sign Out") }
                        }
                    } else {
                        OutlinedTextField(
                            value = fbEmail,
                            onValueChange = { fbEmail = it },
                            label = { Text("Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = fbPassword,
                            onValueChange = { fbPassword = it },
                            label = { Text("Password") },
                            singleLine = true,
                            visualTransformation = if (fbShowPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { fbShowPassword = !fbShowPassword }) {
                                    Text(if (fbShowPassword) "Hide" else "Show")
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !fbBusy && fbEmail.isNotBlank() && fbPassword.length >= 6,
                                onClick = {
                                    fbBusy = true
                                    fbStatus = "Signing in..."
                                    scope.launch {
                                        AndroidFirebaseSync.signIn(context, fbEmail, fbPassword)
                                            .onSuccess { fbSession = it; fbStatus = "Signed in ✓" }
                                            .onFailure { fbStatus = it.message ?: "Login failed" }
                                        fbBusy = false
                                    }
                                },
                            ) { Text("Sign In") }
                            OutlinedButton(
                                enabled = !fbBusy && fbEmail.isNotBlank() && fbPassword.length >= 6,
                                onClick = {
                                    fbBusy = true
                                    fbStatus = "Creating account..."
                                    scope.launch {
                                        AndroidFirebaseSync.signUp(context, fbEmail, fbPassword)
                                            .onSuccess { fbSession = it; fbStatus = "Account created ✓" }
                                            .onFailure { fbStatus = it.message ?: "Sign up failed" }
                                        fbBusy = false
                                    }
                                },
                            ) { Text("Sign Up") }
                        }
                    }
                    fbStatus?.let { st ->
                        Text(st, style = MaterialTheme.typography.bodySmall)
                    }

                    Text("Privacy & Support", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text("Support MicaReel", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    var telemetryOn by remember { mutableStateOf(AndroidTelemetry.isEnabled(context)) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Anonymous Usage Stats", style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(
                            checked = telemetryOn,
                            onCheckedChange = {
                                telemetryOn = it
                                AndroidTelemetry.setEnabled(context, it)
                            },
                        )
                    }
                    var androidPinInput by remember { mutableStateOf(androidPinStored) }
                    var showAndroidPin by remember { mutableStateOf(false) }
                    var androidPinMsg by remember { mutableStateOf<String?>(null) }
                    Text("Security", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text("Security & App Lock", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (androidPinStored.isNotEmpty()) "Enabled (${androidPinStored.length}-digit PIN)" else "Disabled",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (androidPinStored.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = androidPinInput,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { androidPinInput = it; androidPinMsg = null } },
                        label = { Text("4–6 digit PIN") },
                        singleLine = true,
                        visualTransformation = if (showAndroidPin) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        trailingIcon = {
                            TextButton(onClick = { showAndroidPin = !showAndroidPin }) {
                                Text(if (showAndroidPin) "Hide" else "Show")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = {
                            val trimmed = androidPinInput.trim()
                            if (trimmed.length < 4) {
                                androidPinMsg = "PIN must be at least 4 digits"
                            } else {
                                AndroidNetworkConfig.preferences(context).edit()
                                    .putString("android_app_pin", trimmed)
                                    .apply()
                                androidPinStored = trimmed
                                androidPinMsg = "PIN saved ✓"
                            }
                        }) { Text(if (androidPinStored.isNotEmpty()) "Update PIN" else "Enable Lock") }
                        if (androidPinStored.isNotEmpty()) {
                            OutlinedButton(onClick = {
                                showSettings = false
                                isAndroidUnlocked = false
                            }) { Text("Lock Now") }
                            OutlinedButton(onClick = {
                                AndroidNetworkConfig.preferences(context).edit()
                                    .remove("android_app_pin")
                                    .apply()
                                androidPinStored = ""
                                androidPinInput = ""
                                isAndroidUnlocked = true
                                androidPinMsg = "App Lock disabled"
                            }) { Text("Disable") }
                        }
                    }
                    androidPinMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("Storage & Backup", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text("Local Backup (JSON)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { exportBackupLauncher.launch("micareel_backup.json") },
                            modifier = Modifier.weight(1f),
                        ) { Text("Export") }
                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                            modifier = Modifier.weight(1f),
                        ) { Text("Import") }
                    }
                    localBackupStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    var cacheStatus by remember { mutableStateOf<String?>(null) }
                    var cacheSizeMb by remember {
                        mutableStateOf(
                            runCatching {
                                fun dirSize(f: java.io.File?): Long {
                                    if (f == null || !f.exists()) return 0L
                                    if (f.isFile) return f.length()
                                    return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
                                }
                                (dirSize(context.cacheDir) + dirSize(context.externalCacheDir)) / (1024.0 * 1024.0)
                            }.getOrDefault(0.0),
                        )
                    }
                    Text("Storage & Cache", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = String.format("Cache size: %.1f MB", cacheSizeMb),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = {
                            val freed = runCatching {
                                fun deleteChildren(dir: java.io.File?): Long {
                                    if (dir == null || !dir.exists()) return 0L
                                    var bytes = 0L
                                    dir.listFiles()?.forEach { child ->
                                        bytes += if (child.isDirectory) {
                                            val sub = deleteChildren(child)
                                            child.delete()
                                            sub
                                        } else {
                                            val len = child.length()
                                            if (child.delete()) len else 0L
                                        }
                                    }
                                    return bytes
                                }
                                deleteChildren(context.cacheDir) + deleteChildren(context.externalCacheDir)
                            }.getOrDefault(0L)
                            cacheSizeMb = 0.0
                            cacheStatus = String.format("Cleared %.1f MB cache ✓", freed / (1024.0 * 1024.0))
                        }) {
                            Text("Clear Cache")
                        }
                    }
                    cacheStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    OutlinedButton(
                        onClick = {
                            showSettings = false
                            showDonateDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("♥ Support Goal (\$0 / \$200)")
                    }
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://buymeacoffee.com/bughimer"))
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("♥ Buy Me a Coffee")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val adUrl = resolveSupportAdUrlAndroid()
                                if (!adUrl.isNullOrBlank()) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(adUrl)).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("🎬 Watch Ad to Support")
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (androidPinStored.isNotEmpty() && !isAndroidUnlocked) {
        var enteredPin by remember { mutableStateOf("") }
        var showEnteredPin by remember { mutableStateOf(false) }
        var pinErr by remember { mutableStateOf(false) }
        fun tryUnlockAndroid() {
            if (enteredPin == androidPinStored) {
                isAndroidUnlocked = true
                enteredPin = ""
                pinErr = false
            } else {
                pinErr = true
                enteredPin = ""
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("MicaReel is Locked", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Enter your PIN to unlock",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = enteredPin,
                        onValueChange = {
                            if (it.length <= 6 && it.all(Char::isDigit)) {
                                enteredPin = it
                                pinErr = false
                            }
                        },
                        label = { Text("PIN") },
                        singleLine = true,
                        visualTransformation = if (showEnteredPin) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { tryUnlockAndroid() }),
                        trailingIcon = {
                            TextButton(onClick = { showEnteredPin = !showEnteredPin }) {
                                Text(if (showEnteredPin) "Hide" else "Show")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (pinErr) {
                        Text(
                            "Incorrect PIN. Please try again.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = { tryUnlockAndroid() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Unlock") }
                    val canUseBiometric = remember(context) {
                        androidx.biometric.BiometricManager.from(context).canAuthenticate(
                            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK,
                        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
                    }
                    val hostFragmentActivity = context as? androidx.fragment.app.FragmentActivity
                    if (canUseBiometric && hostFragmentActivity != null) {
                        OutlinedButton(
                            onClick = {
                                val executor = androidx.core.content.ContextCompat.getMainExecutor(context)
                                val prompt = androidx.biometric.BiometricPrompt(
                                    hostFragmentActivity,
                                    executor,
                                    object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                                        override fun onAuthenticationSucceeded(
                                            result: androidx.biometric.BiometricPrompt.AuthenticationResult,
                                        ) {
                                            isAndroidUnlocked = true
                                            enteredPin = ""
                                            pinErr = false
                                        }
                                    },
                                )
                                val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                                    .setTitle("Unlock MicaReel")
                                    .setSubtitle("Use fingerprint or face to unlock")
                                    .setNegativeButtonText("Use PIN")
                                    .build()
                                prompt.authenticate(info)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("🔒 Unlock with Fingerprint") }
                    }
                }
            }
        }
    }

    if (showOnboardingDialog) {
        var step by remember { mutableIntStateOf(0) }
        var repoUrl by remember { mutableStateOf("") }
        var repoName by remember { mutableStateOf("") }
        var repoBusy by remember { mutableStateOf(false) }
        var repoErr by remember { mutableStateOf<String?>(null) }
        var repoAddedSuccess by remember { mutableStateOf(false) }

        fun finishOnboarding(openExtensions: Boolean) {
            AndroidNetworkConfig.preferences(context).edit()
                .putBoolean("android_onboarding_repo_done", true)
                .apply()
            if (openExtensions) currentTab = AndroidTab.Extensions
            showOnboardingDialog = false
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
        AlertDialog(
            onDismissRequest = {},
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (i in 0..3) {
                            Box(
                                modifier = Modifier
                                    .height(6.dp)
                                    .width(if (i == step) 22.dp else 8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (i <= step) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                                    ),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "Step ${step + 1} of 4",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = when (step) {
                            0 -> "Welcome to MicaReel"
                            1 -> "Find a Repository"
                            2 -> "Add Repository"
                            else -> "You're All Set!"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (step) {
                        0 -> {
                            Text(
                                "Stream movies, series, anime & live TV in one clean player with Cloud Sync and Watch Together.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "Let's finish a quick 1-minute setup to add your first source.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        1 -> {
                            Text(
                                "MicaReel does not bundle or link any video sources by default.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "Search Google for a repository link (repo.json / cloudstreamrepo://) or shortcode and copy it.\n\nTip: You can also tap any .cs3 file directly on your phone to import it.",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        2 -> {
                            Text(
                                "Paste your repository URL or shortcode below:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = repoUrl,
                                onValueChange = { repoUrl = it; repoErr = null },
                                label = { Text("Repository URL or shortcode") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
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
                        else -> {
                            Text(
                                if (repoAddedSuccess) "Repository added successfully! ✓" else "Setup complete!",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                "Open Extensions to install your favorite plugins, then head to Home or Search to start watching!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                when (step) {
                    0, 1 -> Button(onClick = { step++ }) { Text("Next →") }
                    2 -> Button(
                        enabled = !repoBusy,
                        onClick = {
                            val trimmed = repoUrl.trim()
                            if (trimmed.isEmpty()) {
                                repoErr = "Please enter a repository URL or shortcode"
                            } else {
                                repoBusy = true
                                repoErr = null
                                scope.launch {
                                    runCatching {
                                        val (resolvedInfo, _) = repoManager.getPlugins(
                                            RepositoryInfo(null, repoName.trim().ifBlank { "Repository" }, trimmed, null),
                                            kotlin.uuid.Uuid.random(),
                                        )
                                        repoManager.updateRepositoryInfo(resolvedInfo)
                                        extensionsVm.onAction(ExtensionsAction.Init)
                                        repoAddedSuccess = true
                                        step = 3
                                    }.onFailure { err ->
                                        repoErr = err.message ?: "Invalid repository URL or shortcode"
                                    }
                                    repoBusy = false
                                }
                            }
                        },
                    ) { Text(if (repoBusy) "Adding..." else "Add Repository") }
                    else -> Button(onClick = { finishOnboarding(openExtensions = true) }) { Text("Open Extensions") }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (step in 1..2) {
                        TextButton(enabled = !repoBusy, onClick = { step-- }) { Text("← Back") }
                    }
                    if (step < 3) {
                        TextButton(enabled = !repoBusy, onClick = { finishOnboarding(openExtensions = false) }) { Text("Skip") }
                    }
                }
            },
        )
        }
    }

    if (showProfileDialog) {
        var profilesList by remember { mutableStateOf(AndroidProfiles.listProfiles(context)) }
        var newProfileName by remember { mutableStateOf("") }
        var showAddForm by remember { mutableStateOf(false) }
        var editingAvatarForId by remember { mutableStateOf<String?>(null) }
        var editProfileName by remember { mutableStateOf("") }
        var editAvatarKey by remember { mutableStateOf("smile") }
        var selectedAvatarKey by remember {
            mutableStateOf(AndroidProfiles.DEFAULT_AVATARS[profilesList.size % AndroidProfiles.DEFAULT_AVATARS.size].key)
        }
        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Who's watching?",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Each profile keeps its own history, watchlist & progress.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        profilesList.forEach { profile ->
                            val isCurrent = profile.id == activeProfile.id
                            val preset = AndroidProfiles.presetFor(profile.avatarKey)
                            val avatarColor = Color(preset.colorTop)
                            Surface(
                                color = if (isCurrent) {
                                    avatarColor.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (isCurrent) 1.5.dp else 1.dp,
                                    color = if (isCurrent) {
                                        avatarColor.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    },
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        AndroidProfiles.setActiveProfile(context, profile.id)
                                        activeProfile = profile
                                        libraryStore.switchProfile(profile.id)
                                        showProfileDialog = false
                                    },
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            AndroidProfileAvatarImage(
                                                avatarKey = profile.avatarKey,
                                                size = 48.dp,
                                            )
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = profile.name,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                Text(
                                                    text = if (isCurrent) "Active profile" else "Tap to switch",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (isCurrent) avatarColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    if (editingAvatarForId == profile.id) {
                                                        editingAvatarForId = null
                                                    } else {
                                                        editingAvatarForId = profile.id
                                                        editProfileName = profile.name
                                                        editAvatarKey = profile.avatarKey
                                                    }
                                                },
                                            ) {
                                                Text(
                                                    if (editingAvatarForId == profile.id) "Close" else "Edit",
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            }
                                            if (profile.id != AndroidProfiles.DEFAULT_PROFILE_ID) {
                                                TextButton(
                                                    onClick = {
                                                        AndroidProfiles.deleteProfile(context, profile.id)
                                                        profilesList = AndroidProfiles.listProfiles(context)
                                                        val fallback = AndroidProfiles.getActiveProfile(context)
                                                        activeProfile = fallback
                                                        libraryStore.switchProfile(fallback.id)
                                                    },
                                                ) {
                                                    Text(
                                                        "Delete",
                                                        color = MaterialTheme.colorScheme.error,
                                                        style = MaterialTheme.typography.labelMedium,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (editingAvatarForId == profile.id) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            OutlinedTextField(
                                                value = editProfileName,
                                                onValueChange = { editProfileName = it },
                                                label = { Text("Profile name") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                AndroidProfiles.DEFAULT_AVATARS.forEach { option ->
                                                    val picked = option.key == editAvatarKey
                                                    Surface(
                                                        onClick = { editAvatarKey = option.key },
                                                        shape = androidx.compose.foundation.shape.CircleShape,
                                                        color = Color.Transparent,
                                                        border = if (picked) {
                                                            BorderStroke(2.5.dp, Color.White)
                                                        } else {
                                                            null
                                                        },
                                                    ) {
                                                        AndroidProfileAvatarImage(
                                                            avatarKey = option.key,
                                                            size = 38.dp,
                                                            modifier = Modifier.padding(if (picked) 2.dp else 0.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                TextButton(onClick = { editingAvatarForId = null }) {
                                                    Text("Cancel")
                                                }
                                                Spacer(Modifier.width(8.dp))
                                                Button(onClick = {
                                                    if (editProfileName.isNotBlank()) {
                                                        val updated = AndroidProfiles.updateProfile(
                                                            context,
                                                            profile.id,
                                                            editProfileName,
                                                            editAvatarKey,
                                                        )
                                                        profilesList = AndroidProfiles.listProfiles(context)
                                                        if (activeProfile.id == profile.id && updated != null) {
                                                            activeProfile = updated
                                                        }
                                                        editingAvatarForId = null
                                                    }
                                                }) { Text("Save") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (showAddForm) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    "Create New Profile",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                OutlinedTextField(
                                    value = newProfileName,
                                    onValueChange = { newProfileName = it },
                                    label = { Text("Profile name") },
                                    placeholder = { Text("e.g. Kids, Guest, Anime...") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    "Choose an avatar",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AndroidProfiles.DEFAULT_AVATARS.forEach { preset ->
                                        val isPicked = preset.key == selectedAvatarKey
                                        Surface(
                                            onClick = { selectedAvatarKey = preset.key },
                                            shape = androidx.compose.foundation.shape.CircleShape,
                                            color = Color.Transparent,
                                            border = if (isPicked) {
                                                BorderStroke(2.5.dp, Color.White)
                                            } else {
                                                null
                                            },
                                        ) {
                                            AndroidProfileAvatarImage(
                                                avatarKey = preset.key,
                                                size = 38.dp,
                                                modifier = Modifier.padding(if (isPicked) 2.dp else 0.dp),
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = { showAddForm = false; newProfileName = "" }) {
                                        Text("Cancel")
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Button(onClick = {
                                        if (newProfileName.isNotBlank()) {
                                            val preset = AndroidProfiles.presetFor(selectedAvatarKey)
                                            val created = AndroidProfiles.addProfile(
                                                context,
                                                newProfileName,
                                                preset.colorTop,
                                                preset.key,
                                            )
                                            newProfileName = ""
                                            profilesList = AndroidProfiles.listProfiles(context)
                                            selectedAvatarKey = AndroidProfiles.DEFAULT_AVATARS[profilesList.size % AndroidProfiles.DEFAULT_AVATARS.size].key
                                            AndroidProfiles.setActiveProfile(context, created.id)
                                            activeProfile = created
                                            libraryStore.switchProfile(created.id)
                                            showAddForm = false
                                        }
                                    }) { Text("Create Profile") }
                                }
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showAddForm = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Text("+  Add New Profile", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showProfileDialog = false }) { Text("Done") }
            },
        )
    }

    if (showJoinPartyDialog) {
        var joinCode by remember { mutableStateOf("") }
        var joinBusy by remember { mutableStateOf(false) }
        var joinErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!joinBusy) showJoinPartyDialog = false },
            title = { Text("👥 Join Watch Together") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the 6-character room code shared by your friend (works across Android & Windows).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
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
                Button(
                    enabled = !joinBusy && joinCode.isNotBlank(),
                    onClick = {
                        joinBusy = true
                        joinErr = null
                        scope.launch {
                            AndroidWatchTogether.fetchRoom(joinCode)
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
                                    activePlayerRequest = AndroidPlayerRequest(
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
                    },
                ) { Text(if (joinBusy) "Joining..." else "Join") }
            },
            dismissButton = {
                TextButton(enabled = !joinBusy, onClick = { showJoinPartyDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showDonateDialog) {
        val monthlyGoalUsd = 200
        val monthlyRaisedUsd = 0
        val donateProgress = (monthlyRaisedUsd.toFloat() / monthlyGoalUsd.toFloat()).coerceIn(0f, 1f)
        AlertDialog(
            onDismissRequest = { showDonateDialog = false },
            title = { Text("♥ Support MicaReel") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "We need \$$monthlyGoalUsd/month to support development and keep MicaReel free. Can't pay? You can support us for free by watching an ad!",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Monthly Goal",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "\$$monthlyRaisedUsd / \$$monthlyGoalUsd (${(donateProgress * 100).toInt()}%)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { donateProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                            )
                        }
                    }
                    Button(
                        onClick = {
                            showDonateDialog = false
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://buymeacoffee.com/bughimer"))
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("☕ Buy Me a Coffee")
                    }
                    OutlinedButton(
                        onClick = {
                            showDonateDialog = false
                            scope.launch {
                                val adUrl = resolveSupportAdUrlAndroid()
                                if (!adUrl.isNullOrBlank()) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(adUrl)).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("🎬 Watch Ad")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDonateDialog = false }) {
                    Text("Maybe Later")
                }
            },
        )
    }

    if (showAddRepoDialog) {
        var repoName by remember { mutableStateOf("") }
        var repoUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddRepoDialog = false },
            title = { Text("Add Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = repoName,
                        onValueChange = { repoName = it },
                        label = { Text("Name (optional)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = repoUrl,
                        onValueChange = { repoUrl = it },
                        label = { Text("Repository URL or shortcode") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val url = repoUrl.trim()
                        if (url.isNotEmpty()) {
                            val name = repoName.trim().ifBlank { "Repository" }
                            scope.launch {
                                repoManager.updateRepositoryInfo(RepositoryInfo(null, name, url, null))
                                extensionsVm.onAction(ExtensionsAction.Init)
                            }
                            showAddRepoDialog = false
                        }
                    },
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRepoDialog = false }) { Text("Cancel") }
            },
        )
    }

    extractionMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { extractionMessage = null },
            title = { Text("Notice") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { extractionMessage = null }) { Text("OK") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AndroidHomeScreen(
    source: AndroidSource,
    sources: List<AndroidSource>,
    onSelectSource: (AndroidSource) -> Unit,
    refreshNonce: Int,
    onRefresh: () -> Unit,
    mediaRepo: AndroidMediaRepository,
    libraryState: AndroidLibraryState,
    onItemClick: (SearchResponse, AndroidSource) -> Unit,
) {
    var rows by remember(source) { mutableStateOf<List<HomePageList>>(emptyList()) }
    var categories by remember(source) { mutableStateOf<List<String>>(emptyList()) }
    var selectedCategory by remember(source) { mutableStateOf<String?>(null) }
    var categoryItems by remember(source, selectedCategory) { mutableStateOf<List<SearchResponse>>(emptyList()) }
    var categoryPage by remember(source, selectedCategory) { mutableIntStateOf(1) }
    var categoryLoading by remember(source, selectedCategory) { mutableStateOf(false) }
    var loading by remember(source) { mutableStateOf(true) }
    var isPullRefreshing by remember(source) { mutableStateOf(false) }
    var loadingMore by remember(source) { mutableStateOf(false) }
    var loadingSectionName by remember(source) { mutableStateOf<String?>(null) }
    val sectionPages = remember(source) { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    var currentPage by remember(source) { mutableIntStateOf(1) }
    var errorMsg by remember(source) { mutableStateOf<String?>(null) }
    val homeScope = rememberCoroutineScope()

    LaunchedEffect(source, refreshNonce) {
        loading = true
        currentPage = 1
        errorMsg = null
        val cached = if (refreshNonce == 0) mediaRepo.getDiskCachedHomeRows(source) else null
        if (!cached.isNullOrEmpty()) {
            rows = cached
            loading = false
        }
        categories = mediaRepo.getAvailableCategories(source)
        runCatching { mediaRepo.loadHome(source, forceRefresh = refreshNonce > 0 || cached != null, page = 1) }
            .onSuccess { fresh ->
                val nonEmpty = fresh.filter { it.list.isNotEmpty() }
                if (nonEmpty.isNotEmpty()) {
                    rows = nonEmpty
                    if (categories.isEmpty()) {
                        categories = nonEmpty.map { it.name }.distinct()
                    }
                }
                loading = false
                isPullRefreshing = false
            }
            .onFailure { err ->
                if (rows.isEmpty()) errorMsg = err.message ?: "Failed to load home"
                loading = false
                isPullRefreshing = false
            }
    }

    LaunchedEffect(source, selectedCategory) {
        val cat = selectedCategory ?: return@LaunchedEffect
        categoryLoading = true
        categoryPage = 1
        val loaded = mediaRepo.loadSectionPage(source, cat, 1)
        categoryItems = loaded.ifEmpty {
            rows.firstOrNull { it.name.equals(cat, ignoreCase = true) }?.list.orEmpty()
        }
        categoryLoading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (sources.size > 1) {
            val orderedSources = remember(sources, source.id) {
                listOf(source) + sources.filterNot { it.id == source.id }
            }
            val srcRowState = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(source.id) {
                srcRowState.animateScrollToItem(0)
            }
            LazyRow(
                state = srcRowState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(orderedSources, key = { it.id }) { src ->
                    FilterChip(
                        selected = src.id == source.id,
                        onClick = { onSelectSource(src) },
                        label = { Text(src.displayName, maxLines = 1) },
                    )
                }
            }
        }

        if (categories.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All") },
                    )
                }
                items(categories) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        label = { Text(cat, maxLines = 1) },
                    )
                }
            }
        }

        val activeCat = selectedCategory
        if (activeCat != null) {
            PullToRefreshBox(
                isRefreshing = categoryLoading && categoryItems.isNotEmpty(),
                onRefresh = {
                    if (!categoryLoading) {
                        categoryLoading = true
                        categoryPage = 1
                        homeScope.launch {
                            val loaded = mediaRepo.loadSectionPage(source, activeCat, 1)
                            categoryItems = loaded.ifEmpty {
                                rows.firstOrNull { it.name.equals(activeCat, ignoreCase = true) }?.list.orEmpty()
                            }
                            categoryLoading = false
                        }
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                if (categoryLoading && categoryItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (categoryItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("No items found in $activeCat", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(categoryItems) { item ->
                            PosterCard(
                                title = item.name,
                                posterUrl = item.posterUrl,
                                onClick = { onItemClick(item, source) },
                            )
                        }
                        item {
                            Card(
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(2f / 3f)
                                    .clickable(enabled = !categoryLoading) {
                                        val nextPage = categoryPage + 1
                                        categoryLoading = true
                                        homeScope.launch {
                                            val more = mediaRepo.loadSectionPage(source, activeCat, nextPage)
                                            if (more.isNotEmpty()) {
                                                categoryPage = nextPage
                                                categoryItems = (categoryItems + more).distinctBy { it.url }
                                            }
                                            categoryLoading = false
                                        }
                                    },
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    if (categoryLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                    } else {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("+", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                                            Text("Load More", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return@Column
        }

        PullToRefreshBox(
            isRefreshing = isPullRefreshing,
            onRefresh = {
                isPullRefreshing = true
                onRefresh()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                loading && rows.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                errorMsg != null && rows.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(errorMsg.orEmpty(), color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = {
                                isPullRefreshing = true
                                onRefresh()
                            }) {
                                Text("↻ Refresh")
                            }
                        }
                    }
                }
                !loading && rows.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "No home rows returned by ${source.displayName}. Try Search or switch provider.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = {
                                isPullRefreshing = true
                                onRefresh()
                            }) {
                                Text("↻ Refresh")
                            }
                        }
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
        val featured = rows.firstOrNull()?.list?.firstOrNull()
        if (featured != null) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(190.dp)
                        .clickable { onItemClick(featured, source) },
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (!featured.posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = featured.posterUrl,
                                contentDescription = featured.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color(0xDD000000)),
                                    )
                                )
                                .padding(16.dp),
                            contentAlignment = Alignment.BottomStart,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "FEATURED",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = featured.name,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (libraryState.history.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Continue Watching",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(libraryState.history.take(15)) { entry ->
                            val originalSource = sources.firstOrNull { it.id == entry.sourceId } ?: source
                            PosterCard(
                                title = entry.name,
                                posterUrl = entry.posterUrl,
                                badge = entry.episodeTitle ?: entry.sourceName,
                                onClick = { onItemClick(entry.toSearchResponse(), originalSource) },
                            )
                        }
                    }
                }
            }
        }

        items(rows) { section ->
            val secPage = sectionPages[section.name] ?: 1
            val isSecLoading = loadingSectionName == section.name
            fun loadMoreForSection() {
                if (isSecLoading) return
                val nextPage = secPage + 1
                loadingSectionName = section.name
                homeScope.launch {
                    runCatching { mediaRepo.loadSectionPage(source, section.name, nextPage) }
                        .onSuccess { moreItems ->
                            if (moreItems.isNotEmpty()) {
                                sectionPages[section.name] = nextPage
                                rows = rows.map { existing ->
                                    if (existing.name == section.name) {
                                        HomePageList(existing.name, (existing.list + moreItems).distinctBy { it.url })
                                    } else {
                                        existing
                                    }
                                }
                            }
                        }
                    loadingSectionName = null
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = section.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !isSecLoading,
                        onClick = { loadMoreForSection() },
                    ) {
                        Text(if (isSecLoading) "Loading..." else "Load More →")
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(section.list) { item ->
                        PosterCard(
                            title = item.name,
                            posterUrl = item.posterUrl,
                            onClick = { onItemClick(item, source) },
                        )
                    }
                    item {
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier
                                .width(120.dp)
                                .aspectRatio(2f / 3f)
                                .clickable(enabled = !isSecLoading) { loadMoreForSection() },
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (isSecLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("+", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                                        Text("Load More", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (rows.isNotEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    OutlinedButton(
                        enabled = !loadingMore,
                        onClick = {
                            val nextPage = currentPage + 1
                            loadingMore = true
                            homeScope.launch {
                                runCatching { mediaRepo.loadHome(source, forceRefresh = true, page = nextPage) }
                                    .onSuccess { more ->
                                        if (more.isNotEmpty()) {
                                            currentPage = nextPage
                                            val merged = rows.toMutableList()
                                            more.forEach { newRow ->
                                                val idx = merged.indexOfFirst { it.name.equals(newRow.name, ignoreCase = true) }
                                                if (idx >= 0) {
                                                    val combined = (merged[idx].list + newRow.list).distinctBy { it.url }
                                                    merged[idx] = HomePageList(merged[idx].name, combined)
                                                } else {
                                                    merged.add(newRow)
                                                }
                                            }
                                            rows = merged
                                        }
                                    }
                                loadingMore = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (loadingMore) "Loading page ${currentPage + 1}..." else "Load More")
                    }
                }
            }
        }
                }
            }
        }
    }
}

private object AndroidSearchCache {
    var query: String = ""
    var submittedQuery: String = ""
    var sourceIdsKey: String = ""
    var results: List<AndroidTaggedSearchResult> = emptyList()
    var filterIdx: Int = 0
    var selectedSearchSourceId: String? = null
}

@Composable
private fun AndroidSearchScreen(
    sources: List<AndroidSource>,
    mediaRepo: AndroidMediaRepository,
    onItemClick: (SearchResponse, AndroidSource) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { AndroidNetworkConfig.preferences(context) }
    var recentSearches by remember {
        mutableStateOf(
            prefs.getString("android_recent_searches", "")
                .orEmpty()
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotBlank() }
        )
    }
    var query by remember { mutableStateOf(AndroidSearchCache.query) }
    var submittedQuery by remember { mutableStateOf(AndroidSearchCache.submittedQuery) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf(AndroidSearchCache.results) }
    var searching by remember { mutableStateOf(false) }

    fun submitQuery(raw: String) {
        val trimmed = raw.trim()
        query = trimmed
        submittedQuery = trimmed
        AndroidSearchCache.query = trimmed
        AndroidSearchCache.submittedQuery = trimmed
        suggestions = emptyList()
        if (trimmed.isNotBlank()) {
            val updated = (listOf(trimmed) + recentSearches.filterNot { it.equals(trimmed, ignoreCase = true) }).take(10)
            recentSearches = updated
            prefs.edit().putString("android_recent_searches", updated.joinToString("\n")).apply()
        } else {
            AndroidSearchCache.results = emptyList()
            results = emptyList()
        }
    }

    LaunchedEffect(query, submittedQuery) {
        AndroidSearchCache.query = query
        val trimmed = query.trim()
        if (trimmed.length < 2 || trimmed == submittedQuery) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(300)
        suggestions = fetchSearchSuggestionsAndroid(trimmed)
    }

    LaunchedEffect(submittedQuery, sources) {
        if (submittedQuery.isBlank()) {
            results = emptyList()
            AndroidSearchCache.results = emptyList()
            searching = false
            return@LaunchedEffect
        }
        val sourcesKey = sources.joinToString(",") { it.id }
        if (submittedQuery == AndroidSearchCache.submittedQuery &&
            sourcesKey == AndroidSearchCache.sourceIdsKey &&
            AndroidSearchCache.results.isNotEmpty()
        ) {
            results = AndroidSearchCache.results
            searching = false
            return@LaunchedEffect
        }
        searching = true
        AndroidSearchCache.submittedQuery = submittedQuery
        AndroidSearchCache.sourceIdsKey = sourcesKey
        mediaRepo.searchAllSourcesFlow(submittedQuery, sources).collect { list ->
            results = list
            AndroidSearchCache.results = list
        }
        searching = false
    }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search movies, series, anime...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitQuery(query) }),
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        TextButton(onClick = {
                            query = ""
                            submittedQuery = ""
                        }) { Text("✕") }
                    }
                },
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { submitQuery(query) }) {
                Text("Go")
            }
        }

        if (suggestions.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    suggestions.take(6).forEach { s ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { submitQuery(s) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("⌕", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            Text(s, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (submittedQuery.isBlank() && recentSearches.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Recent Searches", style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = {
                    recentSearches = emptyList()
                    prefs.edit().remove("android_recent_searches").apply()
                }) { Text("Clear") }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recentSearches) { item ->
                    FilterChip(
                        selected = false,
                        onClick = { submitQuery(item) },
                        label = { Text(item) },
                    )
                }
            }
        }

        var filterIdx by remember { mutableIntStateOf(AndroidSearchCache.filterIdx) }
        var selectedSearchSourceId by remember { mutableStateOf(AndroidSearchCache.selectedSearchSourceId) }
        val filters = listOf("All", "Movies", "Series")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            filters.forEachIndexed { idx, label ->
                FilterChip(
                    selected = filterIdx == idx,
                    onClick = {
                        filterIdx = idx
                        AndroidSearchCache.filterIdx = idx
                    },
                    label = { Text(label) },
                )
            }
        }
        if (sources.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedSearchSourceId == null,
                        onClick = {
                            selectedSearchSourceId = null
                            AndroidSearchCache.selectedSearchSourceId = null
                        },
                        label = { Text("All Sources (${results.size})") },
                    )
                }
                items(sources) { src ->
                    val count = results.count { it.source.id == src.id }
                    FilterChip(
                        selected = selectedSearchSourceId == src.id,
                        onClick = {
                            val next = if (selectedSearchSourceId == src.id) null else src.id
                            selectedSearchSourceId = next
                            AndroidSearchCache.selectedSearchSourceId = next
                        },
                        label = { Text(if (count > 0) "${src.displayName} ($count)" else src.displayName) },
                    )
                }
            }
        }

        if (searching) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Searching all ${sources.size} sources...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val typeFilteredResults = results.filter {
            when (filterIdx) {
                1 -> it.item.type == TvType.Movie || it.item.type == TvType.AnimeMovie
                2 -> it.item.type != TvType.Movie && it.item.type != TvType.AnimeMovie
                else -> true
            }
        }

        val activeSourceFilterId = selectedSearchSourceId
        if (activeSourceFilterId != null) {
            val activeSrcItems = typeFilteredResults.filter { it.source.id == activeSourceFilterId }
            val activeSrcName = sources.firstOrNull { it.id == activeSourceFilterId }?.displayName ?: "Source"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = activeSrcName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = "${activeSrcItems.size} found",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                TextButton(
                    onClick = {
                        selectedSearchSourceId = null
                        AndroidSearchCache.selectedSearchSourceId = null
                    },
                ) {
                    Text("← All Sources")
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 110.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(activeSrcItems) { tagged ->
                    PosterCard(
                        title = tagged.item.name,
                        posterUrl = tagged.item.posterUrl,
                        badge = tagged.item.type?.name,
                        onClick = { onItemClick(tagged.item, tagged.source) },
                    )
                }
            }
        } else {
            val groupedBySource = remember(typeFilteredResults) {
                typeFilteredResults.groupBy { it.source }
            }
            if (!searching && submittedQuery.isNotBlank() && groupedBySource.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No results found for \"$submittedQuery\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(groupedBySource.entries.toList(), key = { it.key.id }) { (src, itemsList) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = src.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                        ) {
                                            Text(
                                                text = "${itemsList.size} found",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            selectedSearchSourceId = src.id
                                            AndroidSearchCache.selectedSearchSourceId = src.id
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text("View all →", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    items(itemsList) { tagged ->
                                        PosterCard(
                                            title = tagged.item.name,
                                            posterUrl = tagged.item.posterUrl,
                                            badge = tagged.item.type?.name,
                                            onClick = { onItemClick(tagged.item, tagged.source) },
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

@Composable
private fun AndroidLibraryScreen(
    libraryState: AndroidLibraryState,
    sources: List<AndroidSource>,
    onItemClick: (SearchResponse, AndroidSource) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("History", "Watchlist", "Favorites")

    fun resolveSource(sourceId: String): AndroidSource =
        sources.firstOrNull { it.id == sourceId } ?: AndroidSource.Tmdb

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        label = { Text(label) },
                    )
                }
            }
            if (selectedTab == 0 && libraryState.history.isNotEmpty()) {
                TextButton(onClick = onClearHistory) { Text("Clear") }
            }
        }

        when (selectedTab) {
            0 -> {
                if (libraryState.history.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No watch history yet")
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(libraryState.history) { entry ->
                            Box {
                                PosterCard(
                                    title = entry.name,
                                    posterUrl = entry.posterUrl,
                                    badge = entry.episodeTitle ?: entry.sourceName,
                                    onClick = { onItemClick(entry.toSearchResponse(), resolveSource(entry.sourceId)) },
                                )
                                Surface(
                                    color = Color(0xCC000000),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .clickable { onRemoveHistory(entry.url) },
                                ) {
                                    Text(
                                        text = "✕",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                val colName = if (selectedTab == 1) "Watchlist" else "Favorites"
                val itemsList = libraryState.collections[colName].orEmpty()
                if (itemsList.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No items in $colName")
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(itemsList) { saved ->
                            PosterCard(
                                title = saved.name,
                                posterUrl = saved.posterUrl,
                                badge = saved.sourceName,
                                onClick = { onItemClick(saved.toSearchResponse(), resolveSource(saved.sourceId)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidExtensionsScreen(
    extensionsVm: ExtensionsViewModel2,
    onAddRepoClick: () -> Unit,
    onImportCs3Click: () -> Unit,
) {
    val state by extensionsVm.state.collectAsState()
    var search by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = {
                    search = it
                    extensionsVm.onAction(ExtensionsAction.Search(it))
                },
                placeholder = { Text("Search extensions...") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onAddRepoClick) {
                Text("+ Repo")
            }
            OutlinedButton(onClick = onImportCs3Click) {
                Text("+ .cs3")
            }
        }

        val repos = state.repositories.data.values.toList()
        val allPlugins = state.plugins.data.values.toList()
        val missingPlugins = allPlugins.filter { it.downloadLocation.isNullOrBlank() && it.source != null }

        if (missingPlugins.isNotEmpty()) {
            OutlinedButton(
                onClick = {
                    missingPlugins.forEach { plugin ->
                        extensionsVm.onAction(ExtensionsAction.DownloadPlugin(plugin.uuid))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("⬇ Install All (${missingPlugins.size})")
            }
        }

        if (repos.isEmpty() && allPlugins.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No repositories added yet")
                    Button(onClick = onAddRepoClick) { Text("Add Repository") }
                }
            }
            return
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            repos.forEach { repo ->
                item(key = "repo_${repo.uuid}") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(repo.info.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    repo.info.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = {
                                    extensionsVm.onAction(ExtensionsAction.DeleteRepository(repo.uuid))
                                },
                            ) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }

            items(
                items = allPlugins.filter {
                    search.isBlank() || it.info.name.contains(search, ignoreCase = true)
                },
                key = { "${it.repository}_${it.info.internalName}" },
            ) { plugin ->
                val downloaded = !plugin.downloadLocation.isNullOrBlank()
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(plugin.info.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            val desc = plugin.info.language ?: plugin.info.description.orEmpty()
                            if (desc.isNotBlank()) {
                                Text(desc, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        when (plugin.status) {
                            is PluginStatus.Downloading -> {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                            else -> {
                                if (downloaded) {
                                    OutlinedButton(
                                        onClick = {
                                            extensionsVm.onAction(ExtensionsAction.DeletePlugin(plugin.uuid))
                                        },
                                    ) {
                                        Text("Delete")
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            extensionsVm.onAction(ExtensionsAction.DownloadPlugin(plugin.uuid))
                                        },
                                    ) {
                                        Text("Install")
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

@Composable
private fun AndroidDetailsDialog(
    item: SearchResponse,
    source: AndroidSource,
    mediaRepo: AndroidMediaRepository,
    libraryStore: AndroidLibraryStore,
    downloadManager: AndroidOfflineDownloadManager,
    onDismiss: () -> Unit,
    onOpenItem: (SearchResponse) -> Unit,
    onPlayMovie: (title: String, data: String) -> Unit,
    onHostMovieParty: (title: String, data: String) -> Unit = { t, d -> onPlayMovie(t, d) },
    onPlayEpisode: (title: String, ep: Episode, allEps: List<Episode>, index: Int) -> Unit,
    onDownloadMovie: (title: String, data: String) -> Unit = { _, _ -> },
    onDownloadEpisode: (seriesTitle: String, epTitle: String, ep: Episode, index: Int) -> Unit = { _, _, _, _ -> },
) {
    var details by remember(item, source) { mutableStateOf<LoadResponse?>(null) }
    var detailsError by remember(item, source) { mutableStateOf<String?>(null) }
    var retryNonce by remember(item, source) { mutableIntStateOf(0) }
    var loading by remember(item, source) { mutableStateOf(true) }
    val libState by libraryStore.state.collectAsState()
    val allDownloads by downloadManager.downloads.collectAsState()
    val inWatchlist = libState.collections["Watchlist"]?.any { it.url == item.url } == true
    val inFavorites = libState.collections["Favorites"]?.any { it.url == item.url } == true

    LaunchedEffect(item, source, retryNonce) {
        loading = true
        detailsError = null
        runCatching { mediaRepo.loadDetails(source, item.url) }
            .onSuccess { loaded ->
                details = loaded
                if (loaded == null) {
                    detailsError = "Could not load details from ${source.displayName}. Tap Retry or switch source."
                }
                loading = false
            }
            .onFailure { err ->
                details = null
                detailsError = err.message ?: "Failed to load details"
                loading = false
            }
    }

    BackHandler(onBack = onDismiss)

    val loaded = details
    val backdropUrl = loaded?.backgroundPosterUrl?.takeIf { it.isNotBlank() }
        ?: loaded?.posterUrl?.takeIf { it.isNotBlank() }
        ?: item.posterUrl

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // Hero Backdrop Banner
            Box(modifier = Modifier.fillMaxWidth().height(250.dp)) {
                if (!backdropUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = backdropUrl,
                        contentDescription = loaded?.name ?: item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0x66000000), Color(0x33000000), MaterialTheme.colorScheme.background),
                            )
                        ),
                )
                Surface(
                    color = Color(0xB314161F),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(horizontal = 14.dp, vertical = 38.dp)
                        .clickable(onClick = onDismiss),
                ) {
                    Text(
                        text = "← Back",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    val thumbUrl = loaded?.posterUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl
                    if (!thumbUrl.isNullOrBlank()) {
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.width(86.dp).aspectRatio(2f / 3f),
                        ) {
                            AsyncImage(
                                model = thumbUrl,
                                contentDescription = loaded?.name ?: item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = loaded?.name ?: item.name,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = source.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            loaded?.year?.let { yr ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = yr.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            loaded?.score?.toString(1)?.takeIf { it.isNotBlank() && it != "0.0" }?.let { sc ->
                                Surface(
                                    color = Color(0xCC2A2208),
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = "★ $sc",
                                        color = Color(0xFFFFD54F),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        val tagsList = loaded?.tags.orEmpty().take(4)
                        if (tagsList.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(tagsList) { tag ->
                                    Surface(
                                        color = Color(0x99161922),
                                        shape = RoundedCornerShape(6.dp),
                                    ) {
                                        Text(
                                            text = tag,
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (loading) {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Action Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val savedHistory = libState.history.firstOrNull { it.url == item.url }
                        val savedTimeLabel = savedHistory?.positionMs?.takeIf { it > 5_000L }?.let { ms ->
                            val totalSec = ms / 1000L
                            val m = totalSec / 60L
                            val s = totalSec % 60L
                            String.format("%d:%02d", m, s)
                        }
                        when (loaded) {
                            is MovieLoadResponse -> {
                                val movieDl = allDownloads.firstOrNull { it.id == downloadManager.makeId(item.url, -1) }
                                val movieDownloaded = movieDl?.status == OfflineDownloadStatus.Completed
                                Button(
                                    onClick = { onPlayMovie(loaded.name, loaded.dataUrl) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (savedTimeLabel != null) "▶ Resume $savedTimeLabel" else "▶ Play Movie")
                                }
                                OutlinedButton(
                                    onClick = { onDownloadMovie(loaded.name, loaded.dataUrl) },
                                ) {
                                    Text(if (movieDownloaded) "✓ Saved" else "⬇")
                                }
                                OutlinedButton(
                                    onClick = { onHostMovieParty(loaded.name, loaded.dataUrl) },
                                ) {
                                    Text("👥")
                                }
                            }
                            is LiveStreamLoadResponse -> {
                                Button(
                                    onClick = { onPlayMovie(loaded.name, loaded.dataUrl) },
                                    modifier = Modifier.weight(1f),
                                ) { Text("▶ Watch Live") }
                            }
                            is TvSeriesLoadResponse -> {
                                val resumeIdx = savedHistory?.episodeIndex?.takeIf { it in loaded.episodes.indices } ?: 0
                                val targetEp = loaded.episodes.getOrNull(resumeIdx)
                                if (targetEp != null) {
                                    val epNum = targetEp.episode ?: (resumeIdx + 1)
                                    val label = if (savedHistory != null && savedHistory.episodeIndex in loaded.episodes.indices) {
                                        if (savedTimeLabel != null) "▶ Resume E$epNum ($savedTimeLabel)" else "▶ Resume E$epNum"
                                    } else {
                                        "▶ Play E$epNum"
                                    }
                                    Button(
                                        onClick = {
                                            val epTitle = buildString {
                                                append(loaded.name)
                                                targetEp.season?.let { append(" • S$it") }
                                                append("E$epNum")
                                                targetEp.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                            }
                                            onPlayEpisode(epTitle, targetEp, loaded.episodes, resumeIdx)
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(label) }
                                }
                            }
                            is AnimeLoadResponse -> {
                                val firstList = loaded.episodes[DubStatus.Subbed]?.takeIf { it.isNotEmpty() }
                                    ?: loaded.episodes[DubStatus.Dubbed]?.takeIf { it.isNotEmpty() }
                                    ?: loaded.episodes.values.firstOrNull { it.isNotEmpty() }
                                val resumeIdx = savedHistory?.episodeIndex?.takeIf { firstList != null && it in firstList.indices } ?: 0
                                val targetEp = firstList?.getOrNull(resumeIdx)
                                if (targetEp != null && firstList != null) {
                                    val epNum = targetEp.episode ?: (resumeIdx + 1)
                                    val label = if (savedHistory != null && savedHistory.episodeIndex in firstList.indices) {
                                        if (savedTimeLabel != null) "▶ Resume E$epNum ($savedTimeLabel)" else "▶ Resume E$epNum"
                                    } else {
                                        "▶ Play E$epNum"
                                    }
                                    Button(
                                        onClick = {
                                            val epTitle = buildString {
                                                append(loaded.name)
                                                append(" • E$epNum")
                                                targetEp.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                            }
                                            onPlayEpisode(epTitle, targetEp, firstList, resumeIdx)
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(label) }
                                }
                            }
                            else -> Unit
                        }
                        FilterChip(
                            selected = inWatchlist,
                            onClick = { libraryStore.toggleBookmark(item, source, "Watchlist") },
                            label = { Text(if (inWatchlist) "✓ Saved" else "+ List") },
                        )
                        FilterChip(
                            selected = inFavorites,
                            onClick = { libraryStore.toggleBookmark(item, source, "Favorites") },
                            label = { Text(if (inFavorites) "♥" else "♡") },
                        )
                    }

                    val trailerUrl = loaded?.trailers?.firstOrNull()?.extractorUrl?.takeIf { it.isNotBlank() }
                    if (trailerUrl != null) {
                        val detailsContext = LocalContext.current
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    detailsContext.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(trailerUrl)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("▶ Watch Trailer")
                        }
                    }

                    loaded?.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = plot,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }

                    when (loaded) {
                        is TvSeriesLoadResponse -> {
                            val eps = loaded.episodes
                            val seasons = eps.mapNotNull { it.season }.distinct().sorted()
                            var selectedSeason by remember(loaded) { mutableStateOf(seasons.firstOrNull()) }
                            val visibleEps = if (seasons.size > 1 && selectedSeason != null) {
                                eps.filter { it.season == selectedSeason }
                            } else {
                                eps
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Episodes (${visibleEps.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                OutlinedButton(
                                    onClick = {
                                        visibleEps.forEach { ep ->
                                            val idx = eps.indexOf(ep)
                                            val existing = allDownloads.firstOrNull {
                                                it.id == downloadManager.makeId(item.url, idx)
                                            }
                                            if (existing == null || existing.status == OfflineDownloadStatus.Failed) {
                                                val epNum = ep.episode ?: (idx + 1)
                                                val epTitle = buildString {
                                                    ep.season?.let { append("S$it ") }
                                                    append("E$epNum")
                                                    ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                                }
                                                onDownloadEpisode(loaded.name, epTitle, ep, idx)
                                            }
                                        }
                                    },
                                ) {
                                    Text("⬇ Download All")
                                }
                            }
                            if (seasons.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(seasons) { s ->
                                        FilterChip(
                                            selected = selectedSeason == s,
                                            onClick = { selectedSeason = s },
                                            label = { Text("Season $s") },
                                        )
                                    }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                visibleEps.forEach { ep ->
                                    val idx = eps.indexOf(ep)
                                    val isWatched = libState.watchedEpisodes.contains("${item.url}#$idx")
                                    val epNum = ep.episode ?: (idx + 1)
                                    Surface(
                                        color = if (isWatched) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val epTitle = buildString {
                                                    append(loaded.name)
                                                    ep.season?.let { append(" • S$it") }
                                                    append("E$epNum")
                                                    ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                                }
                                                onPlayEpisode(epTitle, ep, eps, idx)
                                            },
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                val epThumb = ep.posterUrl?.takeIf { it.isNotBlank() }
                                                Box(
                                                    modifier = Modifier
                                                        .width(124.dp)
                                                        .height(70.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(if (isWatched) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color(0xFF1A1D28)),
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
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0x88FFFFFF),
                                                            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                                                        )
                                                    }
                                                    Surface(
                                                        color = Color(0x99000000),
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.size(30.dp).align(Alignment.Center),
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Text("▶", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                                        }
                                                    }
                                                    if (isWatched) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.primary,
                                                            shape = RoundedCornerShape(6.dp),
                                                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                                                        ) {
                                                            Text(
                                                                text = "✓",
                                                                color = MaterialTheme.colorScheme.onPrimary,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                            )
                                                        }
                                                    }
                                                }
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                                                val epDl = allDownloads.firstOrNull { it.id == downloadManager.makeId(item.url, idx) }
                                                val epDownloaded = epDl?.status == OfflineDownloadStatus.Completed
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = when {
                                                        epDownloaded -> Color(0x3322C55E)
                                                        epDl?.status == OfflineDownloadStatus.Failed -> Color(0x33EF4444)
                                                        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                                    },
                                                    modifier = Modifier
                                                        .size(34.dp)
                                                        .clickable {
                                                            val epTitle = buildString {
                                                                ep.season?.let { append("S$it ") }
                                                                append("E$epNum")
                                                                ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                                            }
                                                            onDownloadEpisode(loaded.name, epTitle, ep, idx)
                                                        },
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = when {
                                                                epDownloaded -> "✓"
                                                                epDl?.status == OfflineDownloadStatus.Failed -> "!"
                                                                epDl?.status == OfflineDownloadStatus.Downloading -> "…"
                                                                else -> "⬇"
                                                            },
                                                            color = when {
                                                                epDownloaded -> Color(0xFF22C55E)
                                                                epDl?.status == OfflineDownloadStatus.Failed -> Color(0xFFEF4444)
                                                                else -> MaterialTheme.colorScheme.primary
                                                            },
                                                            style = MaterialTheme.typography.labelLarge,
                                                            fontWeight = FontWeight.Bold,
                                                        )
                                                    }
                                                }
                                            }
                                            ep.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                                Text(
                                                    text = desc.trim(),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 4,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        is AnimeLoadResponse -> {
                            val dubStatuses = loaded.episodes.entries
                                .filter { it.value.isNotEmpty() }
                                .map { it.key }
                            if (dubStatuses.isEmpty()) {
                                Text(
                                    text = "No episodes available yet for ${loaded.name}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                var selectedDub by remember(loaded) { mutableStateOf(dubStatuses.first()) }
                                val eps = loaded.episodes[selectedDub].orEmpty()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Episodes (${eps.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (dubStatuses.size > 1) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            dubStatuses.forEach { st ->
                                                FilterChip(
                                                    selected = selectedDub == st,
                                                    onClick = { selectedDub = st },
                                                    label = { Text(if (st == DubStatus.Dubbed) "Dub" else "Sub") },
                                                )
                                            }
                                        }
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    eps.forEachIndexed { idx, ep ->
                                        val isWatched = libState.watchedEpisodes.contains("${item.url}#$idx")
                                        val epNum = ep.episode ?: (idx + 1)
                                        Surface(
                                            color = if (isWatched) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    val epTitle = buildString {
                                                        append(loaded.name)
                                                        append(" • E$epNum")
                                                        ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                                    }
                                                    onPlayEpisode(epTitle, ep, eps, idx)
                                                },
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    val epThumb = ep.posterUrl?.takeIf { it.isNotBlank() }
                                                    if (epThumb != null) {
                                                        Box(
                                                            modifier = Modifier
                                                                .width(88.dp)
                                                                .height(54.dp)
                                                                .clip(RoundedCornerShape(8.dp)),
                                                        ) {
                                                            AsyncImage(
                                                                model = epThumb,
                                                                contentDescription = ep.name ?: "Episode $epNum",
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier.fillMaxSize(),
                                                            )
                                                            if (isWatched) {
                                                                Surface(
                                                                    color = MaterialTheme.colorScheme.primary,
                                                                    shape = RoundedCornerShape(6.dp),
                                                                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
                                                                ) {
                                                                    Text(
                                                                        text = "✓",
                                                                        color = MaterialTheme.colorScheme.onPrimary,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    } else {
                                                        Surface(
                                                            color = if (isWatched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
                                                            shape = RoundedCornerShape(8.dp),
                                                            modifier = Modifier.size(42.dp),
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Text(
                                                                    text = if (isWatched) "✓" else "E$epNum",
                                                                    style = MaterialTheme.typography.labelMedium,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = if (isWatched) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                                                )
                                                            }
                                                        }
                                                    }
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = ep.name?.takeIf { it.isNotBlank() } ?: "Episode $epNum",
                                                            style = MaterialTheme.typography.bodyLarge,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Text(
                                                            text = buildString {
                                                                append(if (selectedDub == DubStatus.Dubbed) "Dub" else "Sub")
                                                                append(" • Episode $epNum")
                                                                ep.runTime?.takeIf { it > 0 }?.let { append(" • ${it}m") }
                                                            },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                    val animeDl = allDownloads.firstOrNull { it.id == downloadManager.makeId(item.url, idx) }
                                                    val animeDownloaded = animeDl?.status == OfflineDownloadStatus.Completed
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = when {
                                                            animeDownloaded -> Color(0x3322C55E)
                                                            animeDl?.status == OfflineDownloadStatus.Failed -> Color(0x33EF4444)
                                                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                                        },
                                                        modifier = Modifier
                                                            .size(34.dp)
                                                            .clickable {
                                                                val epTitle = buildString {
                                                                    append("E$epNum")
                                                                    ep.name?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                                                                }
                                                                onDownloadEpisode(loaded.name, epTitle, ep, idx)
                                                            },
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Text(
                                                                text = when {
                                                                    animeDownloaded -> "✓"
                                                                    animeDl?.status == OfflineDownloadStatus.Failed -> "!"
                                                                    animeDl?.status == OfflineDownloadStatus.Downloading -> "…"
                                                                    else -> "⬇"
                                                                },
                                                                color = when {
                                                                    animeDownloaded -> Color(0xFF22C55E)
                                                                    animeDl?.status == OfflineDownloadStatus.Failed -> Color(0xFFEF4444)
                                                                    else -> MaterialTheme.colorScheme.primary
                                                                },
                                                                style = MaterialTheme.typography.labelLarge,
                                                                fontWeight = FontWeight.Bold,
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = "▶",
                                                        color = MaterialTheme.colorScheme.primary,
                                                        style = MaterialTheme.typography.titleMedium,
                                                    )
                                                }
                                                ep.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                                    Text(
                                                        text = desc.trim(),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 3,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        is MovieLoadResponse, is LiveStreamLoadResponse -> Unit

                        else -> {
                            Text(
                                text = detailsError ?: "Details unavailable for this item.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Button(
                                onClick = { retryNonce++ },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("↻ Retry")
                            }
                        }
                    }

                    val actorsList = loaded?.actors.orEmpty().take(12)
                    if (actorsList.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Cast",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(actorsList) { actorData ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text(
                                            text = actorData.actor.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val recs = loaded?.recommendations.orEmpty().take(15)
                    if (recs.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "More Like This",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(recs) { rec ->
                                    PosterCard(
                                        title = rec.name,
                                        posterUrl = rec.posterUrl,
                                        onClick = {
                                            if (rec.url.isNotBlank()) {
                                                onOpenItem(rec)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun PosterCard(
    title: String,
    posterUrl: String?,
    badge: String? = null,
    onClick: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = if (isFocused) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .width(120.dp)
            .graphicsLayer {
                val scale = if (isFocused) 1.06f else 1f
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            if (!posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC000000)),
                        )
                    )
                    .padding(6.dp),
            ) {
                Column {
                    if (!badge.isNullOrBlank()) {
                        Text(
                            text = badge,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private suspend fun fetchSearchSuggestionsAndroid(query: String): List<String> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val collected = mutableListOf<String>()
        for (type in listOf("movie", "series")) {
            val url = "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
            runCatching {
                val req = okhttp3.Request.Builder().url(url).build()
                AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val obj = json.parseToJsonElement(resp.body.string()) as? kotlinx.serialization.json.JsonObject ?: return@use
                    val metas = obj["metas"] as? kotlinx.serialization.json.JsonArray ?: return@use
                    metas.take(5).forEach { el ->
                        val name = (el as? kotlinx.serialization.json.JsonObject)
                            ?.get("name")
                            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                            ?.trim()
                        if (!name.isNullOrBlank()) collected.add(name)
                    }
                }
            }
        }
        collected.distinctBy { it.lowercase() }.take(6)
    }

private suspend fun resolveSupportAdUrlAndroid(): String? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val fallback = "https://asiafilm.org/4/49c903465e0186fddc9f8ada5bc39f55"
        runCatching {
            val req = okhttp3.Request.Builder()
                .url("https://micareel.github.io/micareel/support.json")
                .build()
            AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching fallback
                val obj = kotlinx.serialization.json.Json.parseToJsonElement(resp.body.string())
                    as? kotlinx.serialization.json.JsonObject ?: return@runCatching fallback
                val enabled = (obj["enabled"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: true
                if (!enabled) return@runCatching null
                (obj["url"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: fallback
            }
        }.getOrDefault(fallback)
    }
