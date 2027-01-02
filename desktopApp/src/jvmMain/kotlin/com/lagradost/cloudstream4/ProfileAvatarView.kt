package com.lagradost.cloudstream4

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ProfileAvatarImage(
    avatarKey: String,
    size: Dp = 46.dp,
    modifier: Modifier = Modifier,
) {
    val preset = DesktopProfiles.presetFor(avatarKey)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(preset.colorTop), Color(preset.colorBottom)),
                ),
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val sw = w * 0.085f
            val white = Color.White
            val softWhite = Color.White.copy(alpha = 0.25f)
            val dark = Color(0xFF0F172A)

            when (preset.key) {
                "smile" -> {
                    drawCircle(white, radius = w * 0.085f, center = Offset(w * 0.34f, h * 0.40f))
                    drawCircle(white, radius = w * 0.085f, center = Offset(w * 0.66f, h * 0.40f))
                    val mouth = Path().apply {
                        moveTo(w * 0.28f, h * 0.60f)
                        quadraticTo(w * 0.50f, h * 0.80f, w * 0.72f, h * 0.60f)
                    }
                    drawPath(mouth, white, style = Stroke(width = sw, cap = StrokeCap.Round))
                }
                "cool" -> {
                    // Sunglasses lenses
                    drawRoundRect(
                        color = dark,
                        topLeft = Offset(w * 0.16f, h * 0.34f),
                        size = Size(w * 0.28f, h * 0.18f),
                        cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                    )
                    drawRoundRect(
                        color = dark,
                        topLeft = Offset(w * 0.56f, h * 0.34f),
                        size = Size(w * 0.28f, h * 0.18f),
                        cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                    )
                    // Bridge
                    drawLine(dark, Offset(w * 0.43f, h * 0.41f), Offset(w * 0.57f, h * 0.41f), strokeWidth = sw * 0.7f)
                    // Lens glare
                    drawLine(softWhite, Offset(w * 0.22f, h * 0.47f), Offset(w * 0.32f, h * 0.38f), strokeWidth = w * 0.04f, cap = StrokeCap.Round)
                    drawLine(softWhite, Offset(w * 0.62f, h * 0.47f), Offset(w * 0.72f, h * 0.38f), strokeWidth = w * 0.04f, cap = StrokeCap.Round)
                    // Smirk
                    val smirk = Path().apply {
                        moveTo(w * 0.34f, h * 0.67f)
                        quadraticTo(w * 0.52f, h * 0.76f, w * 0.69f, h * 0.62f)
                    }
                    drawPath(smirk, white, style = Stroke(width = sw * 0.85f, cap = StrokeCap.Round))
                }
                "cat" -> {
                    // Ears
                    val leftEar = Path().apply {
                        moveTo(w * 0.22f, h * 0.44f)
                        lineTo(w * 0.26f, h * 0.18f)
                        lineTo(w * 0.44f, h * 0.34f)
                        close()
                    }
                    val rightEar = Path().apply {
                        moveTo(w * 0.78f, h * 0.44f)
                        lineTo(w * 0.74f, h * 0.18f)
                        lineTo(w * 0.56f, h * 0.34f)
                        close()
                    }
                    drawPath(leftEar, white)
                    drawPath(rightEar, white)
                    // Head circle
                    drawCircle(white, radius = w * 0.30f, center = Offset(w * 0.50f, h * 0.58f))
                    // Eyes & nose
                    drawCircle(dark, radius = w * 0.055f, center = Offset(w * 0.39f, h * 0.54f))
                    drawCircle(dark, radius = w * 0.055f, center = Offset(w * 0.61f, h * 0.54f))
                    drawCircle(Color(0xFFFB7185), radius = w * 0.045f, center = Offset(w * 0.50f, h * 0.64f))
                }
                "robot" -> {
                    // Antenna
                    drawLine(white, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.30f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
                    drawCircle(white, radius = w * 0.06f, center = Offset(w * 0.50f, h * 0.16f))
                    // Head
                    drawRoundRect(
                        color = white,
                        topLeft = Offset(w * 0.21f, h * 0.30f),
                        size = Size(w * 0.58f, h * 0.46f),
                        cornerRadius = CornerRadius(w * 0.13f, w * 0.13f),
                    )
                    // Visor
                    drawRoundRect(
                        color = dark,
                        topLeft = Offset(w * 0.29f, h * 0.41f),
                        size = Size(w * 0.42f, h * 0.20f),
                        cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    )
                    // Glowing eyes
                    drawCircle(Color(0xFF38BDF8), radius = w * 0.055f, center = Offset(w * 0.40f, h * 0.51f))
                    drawCircle(Color(0xFF38BDF8), radius = w * 0.055f, center = Offset(w * 0.60f, h * 0.51f))
                    // Mouth
                    drawLine(dark, Offset(w * 0.39f, h * 0.68f), Offset(w * 0.61f, h * 0.68f), strokeWidth = w * 0.045f, cap = StrokeCap.Round)
                }
                "cinema" -> {
                    // Clapperboard body
                    drawRoundRect(
                        color = white,
                        topLeft = Offset(w * 0.20f, h * 0.36f),
                        size = Size(w * 0.60f, h * 0.42f),
                        cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    )
                    // Play triangle inside
                    val play = Path().apply {
                        moveTo(w * 0.44f, h * 0.47f)
                        lineTo(w * 0.44f, h * 0.67f)
                        lineTo(w * 0.62f, h * 0.57f)
                        close()
                    }
                    drawPath(play, Color(preset.colorBottom))
                    // Clapper top bar
                    drawRoundRect(
                        color = white.copy(alpha = 0.85f),
                        topLeft = Offset(w * 0.20f, h * 0.23f),
                        size = Size(w * 0.60f, h * 0.11f),
                        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
                    )
                }
                "gamer" -> {
                    // Controller body
                    drawRoundRect(
                        color = white,
                        topLeft = Offset(w * 0.16f, h * 0.33f),
                        size = Size(w * 0.68f, h * 0.36f),
                        cornerRadius = CornerRadius(w * 0.18f, w * 0.18f),
                    )
                    // D-pad
                    drawLine(dark, Offset(w * 0.29f, h * 0.51f), Offset(w * 0.41f, h * 0.51f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                    drawLine(dark, Offset(w * 0.35f, h * 0.45f), Offset(w * 0.35f, h * 0.57f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                    // Action buttons
                    drawCircle(Color(0xFFEF4444), radius = w * 0.042f, center = Offset(w * 0.67f, h * 0.47f))
                    drawCircle(Color(0xFF3B82F6), radius = w * 0.042f, center = Offset(w * 0.60f, h * 0.55f))
                }
                "ghost" -> {
                    val body = Path().apply {
                        moveTo(w * 0.24f, h * 0.72f)
                        lineTo(w * 0.24f, h * 0.44f)
                        cubicTo(w * 0.24f, h * 0.16f, w * 0.76f, h * 0.16f, w * 0.76f, h * 0.44f)
                        lineTo(w * 0.76f, h * 0.72f)
                        lineTo(w * 0.63f, h * 0.65f)
                        lineTo(w * 0.50f, h * 0.74f)
                        lineTo(w * 0.37f, h * 0.65f)
                        close()
                    }
                    drawPath(body, white)
                    drawCircle(dark, radius = w * 0.055f, center = Offset(w * 0.40f, h * 0.44f))
                    drawCircle(dark, radius = w * 0.055f, center = Offset(w * 0.60f, h * 0.44f))
                }
                else -> {
                    // Star badge
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val outer = w * 0.30f
                    val inner = w * 0.13f
                    val star = Path()
                    for (i in 0 until 10) {
                        val r = if (i % 2 == 0) outer else inner
                        val angle = Math.toRadians((i * 36.0) - 90.0)
                        val x = cx + (r * cos(angle)).toFloat()
                        val y = cy + (r * sin(angle)).toFloat()
                        if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                    }
                    star.close()
                    drawPath(star, white)
                    drawPath(star, white, style = Stroke(width = w * 0.03f, join = StrokeJoin.Round))
                }
            }
        }
    }
}
