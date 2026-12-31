package com.example.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Checks whether system animations are enabled (animator duration scale > 0).
 * Keeps Pencil Art animations smooth and respectful of reduced-motion preferences.
 */
@Composable
fun rememberPencilAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Throwable) {
            true
        }
    }
}

/**
 * Animates a subtle graphite stroke reveal progress (0f -> 1f) once on mount.
 */
@Composable
fun rememberPencilRevealProgress(
    durationMillis: Int = 340,
    enabled: Boolean = rememberPencilAnimationsEnabled()
): Float {
    var started by remember { mutableStateOf(!enabled) }
    LaunchedEffect(enabled) {
        if (enabled) started = true
    }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMillis = durationMillis, easing = FastOutSlowInEasing),
        label = "pencil_reveal_progress"
    )
    return if (enabled) progress else 1f
}

/**
 * Draws ultra-subtle 45-degree diagonal HB pencil hatching inside a container corner or badge.
 * Cached via [drawWithCache] so scrolling tool grids remains silky-smooth.
 */
fun Modifier.pencilHatchShading(
    color: Color,
    spacing: Dp = 5.dp,
    strokeWidth: Dp = 0.75.dp,
    cornerOnly: Boolean = false
): Modifier = this.drawWithCache {
    val step = spacing.toPx().coerceAtLeast(4f)
    val sw = strokeWidth.toPx().coerceAtLeast(0.6f)
    val w = size.width
    val h = size.height
    val path = Path().apply {
        if (cornerOnly) {
            val span = minOf(w, h) * 0.42f
            var d = step
            while (d <= span * 1.4f) {
                val x1 = (w - d).coerceAtLeast(w - span)
                val y1 = h
                val x2 = w
                val y2 = (h - d).coerceAtLeast(h - span)
                if (x1 < w && y2 < h) {
                    moveTo(x1, y1)
                    lineTo(x2, y2)
                }
                d += step
            }
        } else {
            var x = -h
            while (x < w + h) {
                moveTo(x, h)
                lineTo(x + h, 0f)
                x += step
            }
        }
    }
    onDrawBehind {
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = sw, cap = StrokeCap.Round)
        )
    }
}

/**
 * Draws an authentic civil-engineering drafting corner registration frame
 * (tiny extended crosshair ticks at corners like a manual drawing sheet).
 */
fun Modifier.pencilCornerTicks(
    color: Color,
    tickLength: Dp = 5.dp,
    strokeWidth: Dp = 0.9.dp
): Modifier = this.drawBehind {
    val t = tickLength.toPx()
    val sw = strokeWidth.toPx().coerceAtLeast(0.75f)
    val w = size.width
    val h = size.height
    if (w < t * 3f || h < t * 3f) return@drawBehind
    val c = color.copy(alpha = color.alpha.coerceAtLeast(0.32f))
    // Top-left drafting cross tick
    drawLine(c, Offset(-t * 0.2f, 0f), Offset(t, 0f), sw, StrokeCap.Round)
    drawLine(c, Offset(0f, -t * 0.2f), Offset(0f, t), sw, StrokeCap.Round)
    // Bottom-right drafting cross tick
    drawLine(c, Offset(w - t, h), Offset(w + t * 0.2f, h), sw, StrokeCap.Round)
    drawLine(c, Offset(w, h - t), Offset(w, h + t * 0.2f), sw, StrokeCap.Round)
}

/**
 * Draws a fine horizontal engineering dimension line with end ticks and tiny chevron arrows
 * extending right from a section heading.
 */
fun Modifier.pencilDimensionRule(
    color: Color,
    accentColor: Color = color,
    strokeWidth: Dp = 1.dp
): Modifier = this.drawWithCache {
    val sw = strokeWidth.toPx().coerceAtLeast(0.8f)
    val path = Path().apply {
        val midY = size.height * 0.5f
        val left = 2f
        val right = (size.width - 2f).coerceAtLeast(left + 4f)
        // Main slightly-organic HB line
        moveTo(left, midY + sw * 0.2f)
        quadraticTo(size.width * 0.35f, midY - sw * 0.35f, size.width * 0.72f, midY + sw * 0.15f)
        lineTo(right, midY)
        // Left & right architectural dimension ticks
        val tickH = 4.dp.toPx()
        moveTo(left, midY - tickH)
        lineTo(left, midY + tickH)
        moveTo(right, midY - tickH)
        lineTo(right, midY + tickH)
    }
    val arrowPath = Path().apply {
        val midY = size.height * 0.5f
        val right = (size.width - 2f).coerceAtLeast(6f)
        val a = 3.2.dp.toPx()
        moveTo(right - a, midY - a * 0.65f)
        lineTo(right, midY)
        lineTo(right - a, midY + a * 0.65f)
    }
    onDrawBehind {
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = arrowPath,
            color = accentColor.copy(alpha = 0.75f),
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Draws an authentic engineering drawing sheet border with irregular balanced ruler ticks
 * along both margins, subtle horizontal broken construction guide lines, and corner registration
 * cross marks atop the cached paper texture background. Zero allocations per frame.
 */
@Composable
fun Modifier.pencilDraftingSheetBackground(
    enabled: Boolean = isAppPencilArtTheme(),
    isDarkGraphite: Boolean = isAppDarkTheme(),
    showMarginTicks: Boolean = true
): Modifier {
    if (!enabled) return this
    val scaleColors = rememberPencilScaleColors(isDark = isDarkGraphite)
    return this
        .pencilPaperBackground(enabled = true, isDarkGraphite = isDarkGraphite)
        .then(
            if (showMarginTicks) {
                Modifier.drawWithCache {
                    val tickStep = 14.dp.toPx().coerceAtLeast(10f)
                    val shortLen = 2.6.dp.toPx()
                    val medLen = 4.6.dp.toPx()
                    val longLen = 7.0.dp.toPx()
                    val minorTicks = Path()
                    val majorTicks = Path()
                    val guides = Path()
                    val crossMarks = Path()
                    val w = size.width
                    val h = size.height

                    var i = 1
                    var y = tickStep
                    while (y < h - tickStep * 0.5f) {
                        val wobble = pencilNoise(i, 37) * 1.15f
                        val yy = (y + wobble).coerceIn(2f, h - 2f)
                        val isMajor = i % 8 == 0
                        val isMed = !isMajor && i % 4 == 0
                        val len = when {
                            isMajor -> longLen
                            isMed -> medLen
                            else -> shortLen
                        }
                        val dst = if (isMajor) majorTicks else minorTicks
                        // Left edge tick
                        dst.moveTo(0f, yy)
                        dst.lineTo(len, yy)
                        // Right edge tick (subtle slight asymmetry for hand-drawn feel)
                        val rLen = len * (0.9f + kotlin.math.abs(pencilNoise(i, 59)) * 0.2f)
                        dst.moveTo(w - rLen, yy)
                        dst.lineTo(w, yy)

                        // Occasional faint horizontal engineering construction guide
                        if (i % 16 == 0 && w > 80f) {
                            val j = pencilNoise(i, 71) * 0.7f
                            guides.moveTo(longLen + 4f, yy + j)
                            guides.lineTo(w - longLen - 4f, yy - j * 0.6f)
                            val arm = 3.0.dp.toPx()
                            val cx = longLen + 14.dp.toPx()
                            crossMarks.moveTo(cx - arm, yy)
                            crossMarks.lineTo(cx + arm, yy)
                            crossMarks.moveTo(cx, yy - arm)
                            crossMarks.lineTo(cx, yy + arm)
                        }
                        i++
                        y += tickStep
                    }

                    // Faint top-edge spine hairlines near left & right corners
                    val marginX = 12.dp.toPx()
                    val armTop = 3.5.dp.toPx()
                    crossMarks.moveTo(marginX - armTop, 10.dp.toPx())
                    crossMarks.lineTo(marginX + armTop, 10.dp.toPx())
                    crossMarks.moveTo(marginX, 10.dp.toPx() - armTop)
                    crossMarks.lineTo(marginX, 10.dp.toPx() + armTop)
                    crossMarks.moveTo(w - marginX - armTop, 10.dp.toPx())
                    crossMarks.lineTo(w - marginX + armTop, 10.dp.toPx())
                    crossMarks.moveTo(w - marginX, 10.dp.toPx() - armTop)
                    crossMarks.lineTo(w - marginX, 10.dp.toPx() + armTop)

                    val dashEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                        floatArrayOf(12f, 8f, 4f, 8f), 0f
                    )
                    val fineSw = 0.65.dp.toPx()
                    val majorSw = 0.95.dp.toPx()

                    onDrawBehind {
                        drawPath(
                            path = guides,
                            color = scaleColors.lightSketch,
                            style = Stroke(width = fineSw, cap = StrokeCap.Round, pathEffect = dashEffect)
                        )
                        drawPath(
                            path = minorTicks,
                            color = scaleColors.fineGuide,
                            style = Stroke(width = fineSw, cap = StrokeCap.Round)
                        )
                        drawPath(
                            path = majorTicks,
                            color = scaleColors.mediumSeparator.copy(alpha = scaleColors.mediumSeparator.alpha * 0.85f),
                            style = Stroke(width = majorSw, cap = StrokeCap.Round)
                        )
                        drawPath(
                            path = crossMarks,
                            color = scaleColors.fineGuide.copy(alpha = scaleColors.fineGuide.alpha * 1.1f),
                            style = Stroke(width = fineSw, cap = StrokeCap.Round)
                        )
                    }
                }
            } else {
                Modifier
            }
        )
}
