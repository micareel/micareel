package com.lagradost.cloudstream4

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** "Skip intro" */
@Composable
internal fun SkipPromptOverlay(parentWin: java.awt.Window, bottomGap: Int, label: String, onSkip: () -> Unit) {
    CornerWindow(parentWin, width = 170, height = 46, bottomGap = bottomGap) {
        PromptButton(label, primary = true, modifier = Modifier.fillMaxSize(), onClick = onSkip)
    }
}

/** @param seconds counts down after the episode has ended, null while the credits are still running */
@Composable
internal fun NextEpisodeOverlay(
    parentWin: java.awt.Window,
    bottomGap: Int,
    episodeLabel: String,
    seconds: Int?,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
) {
    CornerWindow(parentWin, width = 340, height = 116, bottomGap = bottomGap) {
        Column(
            modifier = Modifier.fillMaxSize().background(Color(0xFF181A22)).padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (seconds != null) "Next episode in ${seconds}s" else "Next episode",
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                text = episodeLabel,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.weight(1f, fill = false).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PromptButton("▶ Play now", primary = true, modifier = Modifier.weight(1f).fillMaxHeight(), onClick = onNext)
                PromptButton(
                    label = if (seconds != null) "Cancel" else "Watch credits",
                    primary = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun PromptButton(label: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (primary) Color.White else Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) Color.Black else Color.White,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

/** The video is a native surface that covers everything Compose draws, so this needs its own window. */
@Composable
private fun CornerWindow(
    parentWin: java.awt.Window,
    width: Int,
    height: Int,
    bottomGap: Int,
    content: @Composable () -> Unit,
) {
    val currentContent by rememberUpdatedState(content)
    val gap by rememberUpdatedState(bottomGap)
    val window = remember(parentWin) {
        javax.swing.JWindow(parentWin).apply {
            background = java.awt.Color(0x18, 0x1A, 0x22)
            // Must not take the keyboard away from the player when it appears
            isAutoRequestFocus = false
            focusableWindowState = false
            contentPane.add(
                androidx.compose.ui.awt.ComposePanel().apply {
                    background = java.awt.Color(0x18, 0x1A, 0x22)
                    setContent { currentContent() }
                }
            )
        }
    }
    fun place() {
        val b = parentWin.bounds
        window.setBounds(b.x + b.width - width - 28, b.y + b.height - height - 28 - gap, width, height)
    }
    DisposableEffect(window, bottomGap) {
        place()
        if (!window.isVisible) window.isVisible = true
        onDispose { }
    }
    DisposableEffect(window) {
        val listener = object : java.awt.event.ComponentAdapter() {
            override fun componentMoved(e: java.awt.event.ComponentEvent?) = place()
            override fun componentResized(e: java.awt.event.ComponentEvent?) = place()
        }
        parentWin.addComponentListener(listener)
        onDispose {
            parentWin.removeComponentListener(listener)
            runCatching {
                window.isVisible = false
                window.dispose()
            }
        }
    }
}
