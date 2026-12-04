package com.lagradost.cloudstream4

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.lagradost.cloudstream4.compose.WhiteButton
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI

/**
 * Update these constants with your real donation links and UPI ID.
 */
object DonationConfig {
    const val BUY_ME_A_COFFEE_URL = "https://buymeacoffee.com/bughimer"
    const val DISCORD_URL = "https://discord.gg/eZ4xN6TCF"
}

/**
 * Controls occasional startup donation prompts using persistent preferences.
 */
object DonationPromptTracker {
    private const val MIN_LAUNCHES_BEFORE_FIRST_PROMPT = 3
    private const val LAUNCH_INTERVAL = 5
    private const val MIN_INTERVAL_MS = 3L * 24L * 60L * 60L * 1000L // 3 days

    private val store by lazy { FilePreferenceStore() }
    private val launchCountPref by lazy { store.getInt("donation_launch_count", 0) }
    private val lastShownAtPref by lazy { store.getLong("donation_last_shown_ms", 0L) }
    private val dismissedForeverPref by lazy { store.getBoolean("donation_dont_show_again", false) }

    fun shouldShowOnStartup(): Boolean {
        if (dismissedForeverPref.get()) return false
        val launches = launchCountPref.get() + 1
        launchCountPref.set(launches)

        if (launches < MIN_LAUNCHES_BEFORE_FIRST_PROMPT) return false
        if ((launches - MIN_LAUNCHES_BEFORE_FIRST_PROMPT) % LAUNCH_INTERVAL != 0) return false

        val now = System.currentTimeMillis()
        val lastShown = lastShownAtPref.get()
        if (lastShown > 0L && (now - lastShown) < MIN_INTERVAL_MS) return false

        lastShownAtPref.set(now)
        return true
    }

    fun markDismissedForever() {
        dismissedForeverPref.set(true)
    }
}

private fun openDonationUrl(url: String): Boolean = runCatching {
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(URI(url))
        true
    } else {
        false
    }
}.getOrDefault(false)

private fun copyDonationText(text: String): Boolean = runCatching {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    true
}.getOrDefault(false)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DonateDialog(
    onDismiss: () -> Unit,
    onDismissForever: (() -> Unit)? = null,
) {
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .widthIn(min = 420.dp, max = 520.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "♥",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Support MicaReel",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Text(
                    text = "MicaReel is free and built for Windows 11. If you enjoy using it, you can support ongoing development via Buy Me a Coffee.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            statusMessage = if (openDonationUrl(DonationConfig.BUY_ME_A_COFFEE_URL)) {
                                "Opened Buy Me a Coffee in browser"
                            } else {
                                "Could not open browser"
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Buy Me a Coffee")
                    }
                    OutlinedButton(
                        onClick = {
                            statusMessage = if (openDonationUrl(DonationConfig.DISCORD_URL)) {
                                "Opened Discord server in browser"
                            } else {
                                "Could not open browser"
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Discord (Issues & Help)")
                    }
                    OutlinedButton(
                        onClick = {
                            statusMessage = if (copyDonationText(DonationConfig.BUY_ME_A_COFFEE_URL)) {
                                "Buy Me a Coffee link copied to clipboard"
                            } else {
                                "Could not access clipboard"
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Copy Link")
                    }
                }

                statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (onDismissForever != null) {
                        Arrangement.SpaceBetween
                    } else {
                        Arrangement.End
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onDismissForever != null) {
                        TextButton(onClick = onDismissForever) {
                            Text("Don't show again")
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(if (onDismissForever != null) "Maybe later" else "Close")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DonationSettingsContent(
    onOpenDonateDialog: () -> Unit,
) {
    var feedback by remember { mutableStateOf<String?>(null) }

    Text(
        text = "Support MicaReel development on Buy Me a Coffee.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WhiteButton(text = "♥ Buy Me a Coffee") {
            feedback = if (openDonationUrl(DonationConfig.BUY_ME_A_COFFEE_URL)) {
                "Opened Buy Me a Coffee"
            } else {
                "Could not open browser"
            }
        }
        OutlinedButton(
            onClick = {
                feedback = if (openDonationUrl(DonationConfig.DISCORD_URL)) {
                    "Opened Discord server"
                } else {
                    "Could not open browser"
                }
            },
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("💬 Discord (Issues & Help)")
        }
        OutlinedButton(
            onClick = {
                onOpenDonateDialog()
            },
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("Donate Dialog")
        }
    }
    feedback?.let { msg ->
        Spacer(Modifier.height(8.dp))
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
