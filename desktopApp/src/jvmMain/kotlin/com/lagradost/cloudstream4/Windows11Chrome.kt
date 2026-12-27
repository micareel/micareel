package com.lagradost.cloudstream4

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import com.lagradost.cloudstream4.generated.resources.Res
import com.lagradost.cloudstream4.generated.resources.default_icon
import org.jetbrains.compose.resources.painterResource
import javax.imageio.ImageIO

@Composable
fun rememberMicaReelAppIcon(): Painter {
    val fallback = painterResource(Res.drawable.default_icon)
    return remember(fallback) {
        runCatching {
            val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("micareel_icon.png")
                ?: return@runCatching fallback
            stream.use { input ->
                val buffered = ImageIO.read(input) ?: return@runCatching fallback
                BitmapPainter(buffered.toComposeImageBitmap())
            }
        }.getOrDefault(fallback)
    }
}

/**
 * Windows 11-style integrated title bar with drag area and Minimize/Maximize/Close caption buttons.
 */
@Composable
fun WindowScope.Windows11TitleBar(
    title: String,
    windowState: WindowState,
    onClose: () -> Unit,
    onToggleSidebar: () -> Unit,
    onMinimize: () -> Unit = { windowState.isMinimized = true },
) {
    WindowDraggableArea(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Hamburger toggle button (Windows 11 NavigationView style)
            TitleBarIconButton(
                symbol = "☰",
                contentDescription = "Toggle Navigation",
                onClick = onToggleSidebar,
                hoverColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            )
            Spacer(Modifier.width(6.dp))
            Image(
                painter = rememberMicaReelAppIcon(),
                contentDescription = null,
                modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // Windows 11 Caption Controls: Minimize, Maximize/Restore, Close
            TitleBarCaptionButton(
                glyph = CaptionGlyph.Minimize,
                contentDescription = "Minimize",
                onClick = onMinimize,
                hoverColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            )
            TitleBarCaptionButton(
                glyph = if (windowState.placement == WindowPlacement.Maximized) {
                    CaptionGlyph.Restore
                } else {
                    CaptionGlyph.Maximize
                },
                contentDescription = "Maximize or Restore",
                onClick = {
                    windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Maximized
                    }
                },
                hoverColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            )
            TitleBarCaptionButton(
                glyph = CaptionGlyph.Close,
                contentDescription = "Close",
                onClick = onClose,
                hoverColor = Color(0xFFC42B1C),
                hoverContentColor = Color.White,
            )
        }
    }
}

private enum class CaptionGlyph {
    Minimize,
    Maximize,
    Restore,
    Close,
}

@Composable
private fun TitleBarCaptionButton(
    glyph: CaptionGlyph,
    contentDescription: String,
    onClick: () -> Unit,
    hoverColor: Color,
    hoverContentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val bgColor by animateColorAsState(
        targetValue = if (isHovered) hoverColor else Color.Transparent,
        animationSpec = tween(140),
        label = "CaptionBg",
    )
    val iconColor by animateColorAsState(
        targetValue = if (isHovered) hoverContentColor else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(140),
        label = "CaptionIconColor",
    )
    val iconScale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.86f
            isHovered -> 1.1f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "CaptionIconScale",
    )
    val closeRotation by animateFloatAsState(
        targetValue = if (glyph == CaptionGlyph.Close && isHovered) 90f else 0f,
        animationSpec = tween(200),
        label = "CloseRotation",
    )

    Box(
        modifier = Modifier
            .width(46.dp)
            .fillMaxHeight()
            .background(bgColor)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(10.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                    rotationZ = closeRotation
                },
        ) {
            val strokePx = 1.2.dp.toPx()
            when (glyph) {
                CaptionGlyph.Minimize -> {
                    val y = size.height / 2f
                    drawLine(
                        color = iconColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round,
                    )
                }
                CaptionGlyph.Maximize -> {
                    drawRect(
                        color = iconColor,
                        topLeft = Offset(0.5f, 0.5f),
                        size = Size(size.width - 1f, size.height - 1f),
                        style = Stroke(width = strokePx),
                    )
                }
                CaptionGlyph.Restore -> {
                    val backOffset = size.width * 0.22f
                    val boxSize = size.width - backOffset - 0.5f
                    // Back square (top-right)
                    drawLine(
                        color = iconColor,
                        start = Offset(backOffset, 0.5f),
                        end = Offset(size.width - 0.5f, 0.5f),
                        strokeWidth = strokePx,
                    )
                    drawLine(
                        color = iconColor,
                        start = Offset(size.width - 0.5f, 0.5f),
                        end = Offset(size.width - 0.5f, boxSize + 0.5f),
                        strokeWidth = strokePx,
                    )
                    // Front square (bottom-left)
                    drawRect(
                        color = iconColor,
                        topLeft = Offset(0.5f, backOffset),
                        size = Size(boxSize, boxSize),
                        style = Stroke(width = strokePx),
                    )
                }
                CaptionGlyph.Close -> {
                    drawLine(
                        color = iconColor,
                        start = Offset(0f, 0f),
                        end = Offset(size.width, size.height),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = iconColor,
                        start = Offset(size.width, 0f),
                        end = Offset(0f, size.height),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

@Composable
private fun TitleBarIconButton(
    symbol: String,
    contentDescription: String,
    onClick: () -> Unit,
    hoverColor: Color,
    hoverContentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val bgColor by animateColorAsState(
        if (isHovered) hoverColor else Color.Transparent,
        label = "CaptionBg",
    )

    Box(
        modifier = Modifier
            .width(46.dp)
            .fillMaxHeight()
            .background(bgColor)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            fontSize = 12.sp,
            color = if (isHovered) hoverContentColor else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Windows 11 Fluent NavigationView-style collapsible sidebar with left pill indicator
 * and Settings pinned to the bottom.
 */
@Composable
fun Windows11NavigationPane(
    activeTab: DesktopTab,
    expanded: Boolean,
    onSelectTab: (DesktopTab) -> Unit,
    onOpenDonate: () -> Unit = {},
    extensionsBadgeCount: Int = 0,
    modifier: Modifier = Modifier,
) {
    val paneWidth by animateDpAsState(if (expanded) 228.dp else 64.dp, label = "PaneWidth")
    val topTabs = remember { DesktopTab.entries.filter { it != DesktopTab.Settings } }

    Column(
        modifier = modifier
            .width(paneWidth)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            topTabs.forEach { tab ->
                FluentNavItem(
                    glyph = tab.glyph,
                    label = tab.label,
                    shortcutHint = tab.shortcutHint,
                    selected = tab == activeTab,
                    expanded = expanded,
                    badgeCount = if (tab == DesktopTab.Extensions) extensionsBadgeCount else 0,
                    onClick = { onSelectTab(tab) },
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FluentNavItem(
                glyph = "♥",
                label = "Donate",
                shortcutHint = "",
                selected = false,
                expanded = expanded,
                onClick = onOpenDonate,
            )
            FluentNavItem(
                glyph = DesktopTab.Settings.glyph,
                label = DesktopTab.Settings.label,
                shortcutHint = DesktopTab.Settings.shortcutHint,
                selected = activeTab == DesktopTab.Settings,
                expanded = expanded,
                onClick = { onSelectTab(DesktopTab.Settings) },
            )
        }
    }
}

@Composable
private fun FluentNavItem(
    glyph: String,
    label: String,
    shortcutHint: String,
    selected: Boolean,
    expanded: Boolean,
    badgeCount: Int = 0,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val itemBg by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            isHovered -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
            else -> Color.Transparent
        },
        animationSpec = tween(150),
        label = "NavItemBg",
    )
    val pillHeight by animateDpAsState(
        targetValue = when {
            selected -> 18.dp
            isHovered -> 10.dp
            else -> 0.dp
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "NavPillHeight",
    )
    val pillColor by animateColorAsState(
        targetValue = when {
            selected -> MaterialTheme.colorScheme.primary
            isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            else -> Color.Transparent
        },
        animationSpec = tween(150),
        label = "NavPillColor",
    )
    val itemScale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "NavItemScale",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .graphicsLayer {
                scaleX = itemScale
                scaleY = itemScale
            }
            .clip(RoundedCornerShape(8.dp))
            .background(itemBg)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(end = if (expanded) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Windows 11 left selection pill indicator
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(pillHeight)
                .clip(RoundedCornerShape(999.dp))
                .background(pillColor),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = glyph,
            fontSize = 15.sp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (expanded) {
            Spacer(Modifier.width(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (badgeCount > 0) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = "↑ $badgeCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            if (shortcutHint.isNotEmpty()) {
                Text(
                    text = shortcutHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Windows 11-style rounded content canvas container with subtle 1dp border.
 */
@Composable
fun Windows11ContentSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.padding(end = 8.dp, bottom = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        content()
    }
}
