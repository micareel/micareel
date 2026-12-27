package com.lagradost.cloudstream4

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream4.compose.WhiteButton
import com.lagradost.cloudstream4.theme.CloudStreamPrimaryColor
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import com.mihon.common.preference.PreferenceData
import com.mihon.presentation.settings.widget.SwitchPreferenceWidget
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

@Composable
internal fun <T> PreferenceData<T>.collectPreferenceState(): T {
    val flow = remember(this) { changes() }
    val value by flow.collectAsState(initial = get())
    return value
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopSettingsScreen(
    appSettings: AppSettings,
    onOpenDonateDialog: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val selectedThemeName = appSettings.ui.theme.collectPreferenceState()
    val selectedColorName = appSettings.ui.primaryColor.collectPreferenceState()
    val autoUpdatePlugins = appSettings.plugins.autoUpdate.collectPreferenceState()
    val searchSuggestions = appSettings.ui.searchSuggestions.collectPreferenceState()
    val bottomTitle = appSettings.ui.bottomTitle.collectPreferenceState()
    val showAppUpdates = appSettings.updates.showAppUpdates.collectPreferenceState()
    var selectedDoh by remember { mutableStateOf(DesktopNetworkConfig.currentProvider()) }
    val networkCachingPref = remember { FilePreferenceStore().getInt("desktop_player_network_caching_ms", 1500) }
    var selectedCachingMs by remember { mutableStateOf(networkCachingPref.get()) }
    var customDownloaderPath by remember { mutableStateOf(DesktopDownloadLauncher.getCustomPath()) }
    var downloaderSavedMsg by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatusMsg by remember { mutableStateOf<String?>(null) }
    var foundUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var backupStatusMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val settingsPath = remember { FilePreferenceStore.defaultSettingsFile().absolutePath }

    val scrollState = rememberScrollState()
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        SettingsSectionCard(title = "Appearance & Theme") {
            Text(
                text = "Theme Mode",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CloudStreamThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = selectedThemeName == mode.name,
                        onClick = { appSettings.ui.theme.set(mode.name) },
                        label = { Text(mode.displayLabel()) },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "Accent Color",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CloudStreamPrimaryColor.entries
                    .filter { it != CloudStreamPrimaryColor.DYNAMIC && it != CloudStreamPrimaryColor.DYNAMIC_TWO }
                    .forEach { colorOption ->
                        val isSelected = selectedColorName.equals(colorOption.name, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(colorOption.color)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(3.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
                                    } else {
                                        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                    }
                                )
                                .clickable { appSettings.ui.primaryColor.set(colorOption.name) },
                        )
                    }
            }
        }

        SettingsSectionCard(title = "Behavior & Preferences") {
            SwitchPreferenceWidget(
                title = "Auto-update Extensions",
                subtitle = "Automatically check repository extensions for updates",
                checked = autoUpdatePlugins,
                onCheckedChanged = { appSettings.plugins.autoUpdate.set(it) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            SwitchPreferenceWidget(
                title = "Search Suggestions",
                subtitle = "Show search suggestions while typing",
                checked = searchSuggestions,
                onCheckedChanged = { appSettings.ui.searchSuggestions.set(it) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            SwitchPreferenceWidget(
                title = "Show Titles Below Posters",
                subtitle = "Display media titles under poster cards in grids",
                checked = bottomTitle,
                onCheckedChanged = { appSettings.ui.bottomTitle.set(it) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            SwitchPreferenceWidget(
                title = "Check App Updates",
                subtitle = "Notify when a new MicaReel release is available (Current: v${DesktopUpdateChecker.CURRENT_VERSION})",
                checked = showAppUpdates,
                onCheckedChanged = { appSettings.updates.showAppUpdates.set(it) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            val telemetryEnabled = DesktopTelemetry.enabledPref.collectPreferenceState()
            SwitchPreferenceWidget(
                title = "Anonymous Usage Stats",
                subtitle = "Share anonymous app version and platform count (no personal data or history)",
                checked = telemetryEnabled,
                onCheckedChanged = { DesktopTelemetry.setEnabled(it) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            val appPinPref = remember { FilePreferenceStore().getString("desktop_app_pin", "") }
            var pinInput by remember { mutableStateOf(appPinPref.get()) }
            var pinSavedMsg by remember { mutableStateOf<String?>(null) }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "App Lock / Parental PIN (optional)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pinInput = it },
                    placeholder = { Text("4-digit PIN (leave empty to disable)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        appPinPref.set(pinInput.trim())
                        pinSavedMsg = if (pinInput.isBlank()) "App Lock disabled" else "App Lock PIN saved ✓"
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Save PIN")
                }
            }
            pinSavedMsg?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    enabled = !checkingUpdate,
                    onClick = {
                        scope.launch {
                            checkingUpdate = true
                            updateStatusMsg = "Checking GitHub Releases..."
                            DesktopUpdateChecker.checkForUpdate()
                                .onSuccess { info ->
                                    foundUpdate = info
                                    updateStatusMsg = if (info != null) {
                                        "Update v${info.latestVersion} available!"
                                    } else {
                                        "You are on the latest version (v${DesktopUpdateChecker.CURRENT_VERSION})"
                                    }
                                }
                                .onFailure { err ->
                                    updateStatusMsg = "Update check failed: ${err.message ?: "Network error"}"
                                }
                            checkingUpdate = false
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(if (checkingUpdate) "Checking..." else "Check for Updates")
                }
                foundUpdate?.let { info ->
                    WhiteButton(text = "Download v${info.latestVersion}") {
                        DesktopUpdateChecker.openUpdateUrl(info.downloadUrl)
                    }
                }
            }
            updateStatusMsg?.let { msg ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        SettingsSectionCard(title = "Network & DNS-over-HTTPS (DoH)") {
            Text(
                text = "Encrypted DNS for ISP-blocked streaming domains",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesktopDohProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = selectedDoh == provider,
                        onClick = {
                            selectedDoh = provider
                            DesktopNetworkConfig.setProvider(provider)
                        },
                        label = { Text(provider.label) },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "Player Stream Buffer (Network Caching)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    1500 to "1.5s (Fast)",
                    3000 to "3s (Balanced)",
                    6000 to "6s (High Buffer)",
                ).forEach { (ms, label) ->
                    FilterChip(
                        selected = selectedCachingMs == ms,
                        onClick = {
                            selectedCachingMs = ms
                            networkCachingPref.set(ms)
                        },
                        label = { Text(label) },
                    )
                }
            }
        }

        SettingsSectionCard(title = "External Download Manager (IDM / FDM / Custom)") {
            val detected = remember(customDownloaderPath) {
                DesktopDownloadLauncher.detectAvailableDownloaders()
            }
            Text(
                text = "Detected: " + detected.joinToString(", ") { it.type.displayName },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = customDownloaderPath,
                onValueChange = {
                    customDownloaderPath = it
                    downloaderSavedMsg = null
                },
                label = { Text("Custom Downloader .exe Path (Optional)") },
                placeholder = { Text("C:\\Program Files\\...\\downloader.exe") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WhiteButton(text = "Save Downloader Path") {
                    DesktopDownloadLauncher.setCustomPath(customDownloaderPath)
                    downloaderSavedMsg = if (customDownloaderPath.isBlank()) {
                        "Cleared custom downloader path"
                    } else {
                        "Saved custom downloader path"
                    }
                }
                downloaderSavedMsg?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        SettingsSectionCard(title = "Support & Donate") {
            DonationSettingsContent(onOpenDonateDialog = onOpenDonateDialog)
        }

        SettingsSectionCard(title = "Windows Storage") {
            Text(
                text = "Settings File Location",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = settingsPath,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WhiteButton(text = "Copy Path") {
                    runCatching {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(
                            StringSelection(settingsPath),
                            null,
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        val target = DesktopBackupManager.pickExportFile()
                        if (target != null) {
                            DesktopBackupManager.exportBackup(target)
                                .onSuccess { count ->
                                    backupStatusMsg = "Exported $count config/library files to ${target.name}"
                                }
                                .onFailure { err ->
                                    backupStatusMsg = "Export failed: ${err.message}"
                                }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Export Backup (.zip)")
                }
                OutlinedButton(
                    onClick = {
                        val src = DesktopBackupManager.pickImportFile()
                        if (src != null) {
                            DesktopBackupManager.importBackup(src)
                                .onSuccess { count ->
                                    backupStatusMsg = "Restored $count files from ${src.name} — restart MicaReel to apply all changes."
                                }
                                .onFailure { err ->
                                    backupStatusMsg = "Import failed: ${err.message}"
                                }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Import Backup (.zip)")
                }
                OutlinedButton(
                    onClick = {
                        val freedBytes = clearDesktopCaches()
                        val mb = freedBytes / (1024.0 * 1024.0)
                        backupStatusMsg = String.format("Cleared %.1f MB cache (Images, Home, Subtitles & DexCache)", mb)
                    },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Clear Cache")
                }
                OutlinedButton(
                    onClick = {
                        appSettings.ui.theme.set(CloudStreamThemeMode.Dark.name)
                        appSettings.ui.primaryColor.set(CloudStreamPrimaryColor.NORMAL.name)
                        appSettings.plugins.autoUpdate.set(true)
                        appSettings.ui.searchSuggestions.set(true)
                        appSettings.ui.bottomTitle.set(true)
                        appSettings.updates.showAppUpdates.set(true)
                    }
                ) {
                    Text("Reset Defaults")
                }
            }
            backupStatusMsg?.let { msg ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    VerticalBar(scrollState)
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

internal fun resolveThemeMode(name: String): CloudStreamThemeMode =
    CloudStreamThemeMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: CloudStreamThemeMode.Dark

internal fun resolvePrimaryColor(name: String): CloudStreamPrimaryColor =
    CloudStreamPrimaryColor.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: CloudStreamPrimaryColor.NORMAL

private fun CloudStreamThemeMode.displayLabel(): String = when (this) {
    CloudStreamThemeMode.FollowSystem -> "System"
    CloudStreamThemeMode.AmoledLight -> "AMOLED Light"
    CloudStreamThemeMode.SilentBlue -> "Silent Blue"
    else -> name
}

private fun clearDesktopCaches(): Long {
    val base = DesktopRepositoryManager.defaultDataDir()
    val targets = listOf(
        File(base, "ImageCache"),
        File(base, "Subtitles"),
        File(base, "home_cache"),
        File(base, "DexCache"),
    )
    var freed = 0L
    for (dir in targets) {
        if (dir.exists()) {
            dir.walkBottomUp().forEach { file ->
                if (file.isFile) {
                    val len = file.length()
                    if (file.delete()) freed += len
                }
            }
            dir.mkdirs()
        }
    }
    return freed
}
