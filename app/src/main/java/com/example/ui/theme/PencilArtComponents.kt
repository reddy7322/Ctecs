package com.example.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.provider.Settings

/**
 * Draws a subtle organic hand-sketched graphite border around a container.
 * Uses deterministic micro-jitter per container so lines stay crisp and never flicker on recomposition.
 */
fun Modifier.pencilOutline(
    color: Color,
    strokeWidth: Dp = 1.dp,
    cornerRadius: Dp = 6.dp,
    doubleStroke: Boolean = false
): Modifier = this.drawBehind {
    val sw = strokeWidth.toPx().coerceAtLeast(0.75f)
    val r = cornerRadius.toPx().coerceIn(0f, size.minDimension * 0.25f)
    val w = size.width
    val h = size.height
    if (w < 4f || h < 4f) return@drawBehind

    val jitter = sw * 0.55f
    val path = Path().apply {
        moveTo(r + jitter * 0.3f, sw * 0.5f)
        quadraticTo(w * 0.35f, -jitter * 0.35f, w * 0.68f, sw * 0.6f)
        lineTo(w - r, sw * 0.45f)
        quadraticTo(w - sw * 0.45f, sw * 0.45f, w - sw * 0.45f, r)
        quadraticTo(w + jitter * 0.25f, h * 0.52f, w - sw * 0.55f, h - r)
        quadraticTo(w - sw * 0.55f, h - sw * 0.45f, w - r, h - sw * 0.5f)
        quadraticTo(w * 0.55f, h + jitter * 0.3f, r, h - sw * 0.45f)
        quadraticTo(sw * 0.45f, h - sw * 0.45f, sw * 0.5f, h - r)
        quadraticTo(-jitter * 0.25f, h * 0.46f, sw * 0.45f, r)
        quadraticTo(sw * 0.45f, sw * 0.5f, r + jitter * 0.3f, sw * 0.5f)
    }

    drawPath(
        path = path,
        color = color,
        style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )

    if (doubleStroke) {
        val ghostPath = Path().apply {
            moveTo(r, sw * 1.4f)
            lineTo(w - r - jitter, sw * 0.9f)
            moveTo(w - r, h - sw * 1.2f)
            lineTo(r + jitter * 1.5f, h - sw * 0.8f)
        }
        drawPath(
            path = ghostPath,
            color = color.copy(alpha = color.alpha * 0.32f),
            style = Stroke(width = sw * 0.65f, cap = StrokeCap.Round)
        )
    }
}

/**
 * Draws a subtle hand-drawn tapered pencil underline along the bottom edge of a text/header/tab.
 */
fun Modifier.pencilUnderline(
    color: Color,
    strokeWidth: Dp = 1.4.dp,
    horizontalInset: Dp = 2.dp,
    verticalOffset: Dp = 0.dp
): Modifier = this.drawBehind {
    val sw = strokeWidth.toPx().coerceAtLeast(1f)
    val inset = horizontalInset.toPx().coerceAtMost(size.width * 0.25f)
    val y = size.height - sw * 0.6f + verticalOffset.toPx()
    val startX = inset
    val endX = (size.width - inset).coerceAtLeast(startX + 2f)

    val path = Path().apply {
        moveTo(startX, y + sw * 0.15f)
        quadraticTo((startX + endX) * 0.35f, y - sw * 0.35f, (startX + endX) * 0.72f, y + sw * 0.2f)
        lineTo(endX, y - sw * 0.1f)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

/**
 * Fine hand-drawn graphite horizontal divider rule.
 */
@Composable
fun PencilDivider(
    modifier: Modifier = Modifier,
    color: Color = CtecsTheme.colors.subtleSeparator,
    thickness: Dp = 1.dp
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(thickness + 2.dp)
    ) {
        val midY = size.height / 2f
        val sw = thickness.toPx().coerceAtLeast(0.75f)
        val path = Path().apply {
            moveTo(2f, midY + sw * 0.2f)
            quadraticTo(size.width * 0.28f, midY - sw * 0.35f, size.width * 0.62f, midY + sw * 0.25f)
            lineTo(size.width - 2f, midY - sw * 0.15f)
        }
        drawPath(
            path = path,
            color = color.copy(alpha = color.alpha.coerceAtLeast(0.65f)),
            style = Stroke(width = sw, cap = StrokeCap.Round)
        )
    }
}

/**
 * Hand-drawn graphite "+" separator tailored for the hero chainage odometer in Pencil Art mode.
 */
@Composable
fun PencilOdometerSeparator(
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "+",
            color = color,
            fontSize = (fontSize.value * 0.78f).sp,
            fontFamily = PencilNumeralFontFamily,
            fontWeight = FontWeight.Light
        )
    }
}

/**
 * Lightweight animated pencil-sketching loading indicator.
 * Respects system animator duration scale (shows crisp static drafted arc when animations are off).
 */
@Composable
fun PencilLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    color: Color = CtecsTheme.colors.textPrimary,
    accentColor: Color = CtecsTheme.colors.accent
) {
    val view = LocalView.current
    val animationsEnabled = try {
        Settings.Global.getFloat(
            view.context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) > 0f
    } catch (_: Throwable) {
        true
    }

    val sweepProgress = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "pencil_loader")
        val progress by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "pencil_stroke_progress"
        )
        progress
    } else {
        0.65f
    }

    Canvas(modifier = modifier.size(size)) {
        val strokePx = 1.8.dp.toPx()
        val inset = strokePx + 2f
        val arcSize = androidx.compose.ui.geometry.Size(
            this.size.width - inset * 2f,
            this.size.height - inset * 2f
        )
        // Faint sketched circle guide
        drawArc(
            color = color.copy(alpha = 0.18f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx * 0.6f, cap = StrokeCap.Round)
        )
        // Active drafted stroke sweeping smoothly around the guide
        val start = sweepProgress * 360f - 90f
        drawArc(
            color = color,
            startAngle = start,
            sweepAngle = 155f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        // Small sketch-orange pencil tip dot at leading edge
        val endRad = Math.toRadians((start + 155f).toDouble())
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val radius = arcSize.width / 2f
        drawCircle(
            color = accentColor,
            radius = strokePx * 1.15f,
            center = Offset(
                cx + (kotlin.math.cos(endRad) * radius).toFloat(),
                cy + (kotlin.math.sin(endRad) * radius).toFloat()
            )
        )
    }
}
