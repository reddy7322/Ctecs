package com.example.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin

/**
 * Six authentic graphite stroke weights and styles for the CTECS engineering notebook UI.
 */
enum class PencilStrokeStyle {
    /** Delicate HB construction/UI guide lines. */
    FINE_GRAPHITE,
    /** Balanced 2B section separators and structural rules. */
    MEDIUM_GRAPHITE,
    /** Assertive 4B outlines and primary technical boundaries. */
    HEAVY_GRAPHITE,
    /** Dashed/broken construction guidelines with organic spacing. */
    BROKEN_GRAPHITE,
    /** Double-pass architectural ink outline (primary + offset faint ghost stroke). */
    DOUBLE_PENCIL_STROKE,
    /** Ultra-faint decorative background sketch lines and drafting hairlines. */
    LIGHT_SKETCH
}

enum class PencilRulerOrientation {
    HORIZONTAL,
    VERTICAL
}

@Immutable
data class PencilScaleColors(
    val fineGuide: Color,
    val mediumSeparator: Color,
    val heavyOutline: Color,
    val brokenGuide: Color,
    val lightSketch: Color,
    val labelInk: Color,
    val accentTick: Color,
    val isDark: Boolean
)

/**
 * Resolves high-contrast graphite (Light Ivory Paper) or chalk-grey (Dark Charcoal Paper)
 * scale-line colors from the active [CtecsTheme].
 */
@Composable
fun rememberPencilScaleColors(
    isDark: Boolean = CtecsTheme.colors.isDark
): PencilScaleColors {
    val c = CtecsTheme.colors
    return remember(isDark, c.textPrimary, c.textSecondary, c.outline, c.subtleSeparator, c.accent) {
        if (isDark) {
            PencilScaleColors(
                fineGuide = Color(0xFFD6D0C6).copy(alpha = 0.22f),
                mediumSeparator = Color(0xFFD6D0C6).copy(alpha = 0.44f),
                heavyOutline = Color(0xFFF1ECE3).copy(alpha = 0.68f),
                brokenGuide = Color(0xFFC2BBB0).copy(alpha = 0.28f),
                lightSketch = Color(0xFFE8E2D6).copy(alpha = 0.13f),
                labelInk = Color(0xFFD4CEC3).copy(alpha = 0.56f),
                accentTick = c.accent.copy(alpha = 0.72f),
                isDark = true
            )
        } else {
            PencilScaleColors(
                fineGuide = Color(0xFF5D5953).copy(alpha = 0.20f),
                mediumSeparator = Color(0xFF423F3B).copy(alpha = 0.42f),
                heavyOutline = Color(0xFF2E2C29).copy(alpha = 0.66f),
                brokenGuide = Color(0xFF77736D).copy(alpha = 0.30f),
                lightSketch = Color(0xFF6E6557).copy(alpha = 0.12f),
                labelInk = Color(0xFF56514A).copy(alpha = 0.58f),
                accentTick = c.accent.copy(alpha = 0.72f),
                isDark = false
            )
        }
    }
}

/** Deterministic lightweight micro-noise in [-1f, 1f] so strokes feel hand-drawn yet never flicker. */
internal fun pencilNoise(index: Int, seed: Int = 17): Float {
    val raw = sin((index * 12.9898f + seed * 78.233f).toDouble()) * 43758.5453
    val frac = raw - kotlin.math.floor(raw)
    return (frac.toFloat() * 2f) - 1f
}

/** Balanced irregular engineering tick pattern (0 = short, 1 = medium, 2 = long). */
private fun irregularTickTier(index: Int, seed: Int): Int {
    if (index == 0) return 2
    if (index % 8 == 0) return 2
    if (index % 4 == 0) return 1
    val n = abs(pencilNoise(index, seed + 31))
    return when {
        n > 0.86f -> 1
        else -> 0
    }
}

private fun strokeWidthDp(style: PencilStrokeStyle): Dp = when (style) {
    PencilStrokeStyle.FINE_GRAPHITE -> 0.75.dp
    PencilStrokeStyle.MEDIUM_GRAPHITE -> 1.05.dp
    PencilStrokeStyle.HEAVY_GRAPHITE -> 1.55.dp
    PencilStrokeStyle.BROKEN_GRAPHITE -> 0.85.dp
    PencilStrokeStyle.DOUBLE_PENCIL_STROKE -> 1.15.dp
    PencilStrokeStyle.LIGHT_SKETCH -> 0.6.dp
}

private fun strokeColorFor(style: PencilStrokeStyle, palette: PencilScaleColors): Color = when (style) {
    PencilStrokeStyle.FINE_GRAPHITE -> palette.fineGuide
    PencilStrokeStyle.MEDIUM_GRAPHITE -> palette.mediumSeparator
    PencilStrokeStyle.HEAVY_GRAPHITE -> palette.heavyOutline
    PencilStrokeStyle.BROKEN_GRAPHITE -> palette.brokenGuide
    PencilStrokeStyle.DOUBLE_PENCIL_STROKE -> palette.mediumSeparator
    PencilStrokeStyle.LIGHT_SKETCH -> palette.lightSketch
}

/** Builds an organic segmented hand-drawn line path between [start] and [end]. */
private fun buildOrganicLinePath(
    start: Offset,
    end: Offset,
    jitterPx: Float,
    seed: Int,
    segments: Int = 5
): Path = Path().apply {
    moveTo(start.x, start.y)
    val dx = end.x - start.x
    val dy = end.y - start.y
    val len = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
    val nx = -dy / len
    val ny = dx / len
    for (i in 1..segments) {
        val tPrev = (i - 0.5f) / segments
        val t = i.toFloat() / segments
        val offsetMag = pencilNoise(i, seed) * jitterPx
        val cx = start.x + dx * tPrev + nx * offsetMag
        val cy = start.y + dy * tPrev + ny * offsetMag
        val ex = start.x + dx * t + nx * (pencilNoise(i + 41, seed) * jitterPx * 0.45f)
        val ey = start.y + dy * t + ny * (pencilNoise(i + 41, seed) * jitterPx * 0.45f)
        quadraticTo(cx, cy, ex, ey)
    }
}

private fun DrawScope.drawStyledPencilPath(
    path: Path,
    color: Color,
    strokePx: Float,
    style: PencilStrokeStyle,
    reveal: Float = 1f,
    grainAlpha: Float = 0.22f
) {
    val clamped = reveal.coerceIn(0f, 1f)
    if (clamped <= 0.01f) return
    val drawPath = if (clamped < 0.995f) {
        val pm = PathMeasure()
        pm.setPath(path, false)
        val partial = Path()
        pm.getSegment(0f, pm.length * clamped, partial, true)
        partial
    } else {
        path
    }
    val dashEffect = if (style == PencilStrokeStyle.BROKEN_GRAPHITE) {
        PathEffect.dashPathEffect(floatArrayOf(strokePx * 8f, strokePx * 4.5f, strokePx * 3f, strokePx * 4f), 0f)
    } else {
        null
    }
    drawPath(
        path = drawPath,
        color = color,
        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)
    )
    // Subtle graphite tooth / grain overlay pass
    if (style != PencilStrokeStyle.LIGHT_SKETCH && style != PencilStrokeStyle.BROKEN_GRAPHITE) {
        drawPath(
            path = drawPath,
            color = color.copy(alpha = (color.alpha * grainAlpha).coerceIn(0f, 1f)),
            style = Stroke(
                width = strokePx * 1.45f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(strokePx * 2.2f, strokePx * 6.5f), 2f)
            )
        )
    }
}

private fun DrawScope.drawCrossMark(
    center: Offset,
    armPx: Float,
    color: Color,
    strokePx: Float
) {
    drawLine(
        color = color,
        start = Offset(center.x - armPx, center.y),
        end = Offset(center.x + armPx, center.y),
        strokeWidth = strokePx,
        cap = StrokeCap.Round
    )
    drawLine(
        color = color,
        start = Offset(center.x, center.y - armPx),
        end = Offset(center.x, center.y + armPx),
        strokeWidth = strokePx,
        cap = StrokeCap.Round
    )
}

// ============================================================================
// 1. PENCIL TECHNICAL GRID (background drafting grid with optional parallax)
// ============================================================================
@Composable
fun PencilTechnicalGrid(
    modifier: Modifier = Modifier,
    cellSize: Dp = 32.dp,
    parallaxOffsetY: Float = 0f,
    parallaxFactor: Float = 0.08f,
    showCrossMarks: Boolean = true,
    showDiagonalHairlines: Boolean = false
) {
    val colors = rememberPencilScaleColors()
    val reveal = rememberPencilRevealProgress(durationMillis = 480)
    Canvas(
        modifier = modifier.drawWithCache {
            val step = cellSize.toPx().coerceAtLeast(16f)
            val w = size.width
            val h = size.height
            val majorPath = Path()
            val minorPath = Path()
            val crossCenters = ArrayList<Offset>()

            var col = 0
            var x = step * 0.5f
            while (x < w) {
                val target = if (col % 4 == 0) majorPath else minorPath
                val j = pencilNoise(col, 9) * 0.6f
                target.moveTo(x + j, 0f)
                target.lineTo(x - j, h)
                col++
                x += step
            }

            var row = 0
            var y = step * 0.5f
            while (y < h) {
                val target = if (row % 4 == 0) majorPath else minorPath
                val j = pencilNoise(row, 23) * 0.6f
                target.moveTo(0f, y + j)
                target.lineTo(w, y - j)
                if (showCrossMarks && row % 4 == 0) {
                    var cx = step * 0.5f
                    var cIdx = 0
                    while (cx < w) {
                        if (cIdx % 4 == 0) {
                            crossCenters.add(Offset(cx, y))
                        }
                        cIdx++
                        cx += step
                    }
                }
                row++
                y += step
            }

            val diagPath = if (showDiagonalHairlines) {
                Path().apply {
                    val diagStep = step * 5f
                    var dx = -h
                    while (dx < w + h) {
                        moveTo(dx, h)
                        lineTo(dx + h * 0.35f, 0f)
                        dx += diagStep
                    }
                }
            } else null

            val py = (parallaxOffsetY * parallaxFactor) % step
            onDrawBehind {
                drawContext.canvas.save()
                drawContext.canvas.translate(0f, -py * 0.5f)
                val alphaScale = reveal.coerceIn(0f, 1f)
                drawPath(
                    path = minorPath,
                    color = colors.lightSketch.copy(alpha = colors.lightSketch.alpha * alphaScale),
                    style = Stroke(width = 0.55.dp.toPx(), cap = StrokeCap.Round)
                )
                drawPath(
                    path = majorPath,
                    color = colors.fineGuide.copy(alpha = colors.fineGuide.alpha * 0.55f * alphaScale),
                    style = Stroke(
                        width = 0.7.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f), 0f)
                    )
                )
                if (diagPath != null) {
                    drawPath(
                        path = diagPath,
                        color = colors.lightSketch.copy(alpha = colors.lightSketch.alpha * 0.65f * alphaScale),
                        style = Stroke(width = 0.5.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                if (showCrossMarks) {
                    val arm = 3.2.dp.toPx()
                    val crossColor = colors.fineGuide.copy(alpha = colors.fineGuide.alpha * 0.9f * alphaScale)
                    crossCenters.forEach { pt ->
                        drawCrossMark(pt, arm, crossColor, 0.75.dp.toPx())
                    }
                }
                drawContext.canvas.restore()
            }
        }
    ) {}
}

// ============================================================================
// 2. PENCIL GUIDE LINES (subtle graphite guides behind headings & sections)
// ============================================================================
@Composable
fun Modifier.pencilGuideLines(
    enabled: Boolean = CtecsTheme.colors.isPencilArt,
    lineSpacing: Dp = 18.dp,
    horizontalOverhang: Dp = 4.dp,
    showBaselineAccent: Boolean = true,
    seed: Int = 5
): Modifier {
    if (!enabled) return this
    val colors = rememberPencilScaleColors()
    return this.drawWithCache {
        val spacingPx = lineSpacing.toPx().coerceAtLeast(10f)
        val overhang = horizontalOverhang.toPx()
        val path = Path()
        var row = 0
        var y = spacingPx
        while (y < size.height - 2f) {
            val j = pencilNoise(row, seed) * 0.65f
            path.moveTo(-overhang, y + j)
            path.lineTo(size.width + overhang, y - j * 0.6f)
            row++
            y += spacingPx
        }
        val basePath = if (showBaselineAccent && size.height > 8f) {
            buildOrganicLinePath(
                start = Offset(0f, size.height - 1f),
                end = Offset(size.width, size.height - 1f),
                jitterPx = 0.6f,
                seed = seed + 13
            )
        } else null
        onDrawBehind {
            drawPath(
                path = path,
                color = colors.lightSketch,
                style = Stroke(width = 0.6.dp.toPx(), cap = StrokeCap.Round)
            )
            if (basePath != null) {
                drawStyledPencilPath(
                    path = basePath,
                    color = colors.brokenGuide.copy(alpha = colors.brokenGuide.alpha * 0.75f),
                    strokePx = 0.75.dp.toPx(),
                    style = PencilStrokeStyle.BROKEN_GRAPHITE
                )
            }
        }
    }
}

@Composable
fun PencilGuideLines(
    modifier: Modifier = Modifier,
    lineSpacing: Dp = 18.dp,
    showBaselineAccent: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.pencilGuideLines(
            lineSpacing = lineSpacing,
            showBaselineAccent = showBaselineAccent
        ),
        content = content
    )
}

// ============================================================================
// 3. PENCIL SCALE RULER (horizontal or vertical ruler strip with ticks & numbers)
// ============================================================================
@Composable
fun PencilScaleRuler(
    modifier: Modifier = Modifier,
    orientation: PencilRulerOrientation = PencilRulerOrientation.HORIZONTAL,
    tickStep: Dp = 10.dp,
    showLabels: Boolean = true,
    labelIntervalTicks: Int = 8,
    labelPrefix: String = "",
    startValue: Int = 0,
    style: PencilStrokeStyle = PencilStrokeStyle.FINE_GRAPHITE,
    flipTicks: Boolean = false,
    seed: Int = 42
) {
    val colors = rememberPencilScaleColors()
    val reveal = rememberPencilRevealProgress(durationMillis = 420)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = remember(colors.labelInk) {
        TextStyle(
            color = colors.labelInk,
            fontFamily = PencilNumeralFontFamily,
            fontSize = 7.5.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 0.2.sp
        )
    }

    val sizedModifier = if (orientation == PencilRulerOrientation.HORIZONTAL) {
        modifier
            .fillMaxWidth()
            .height(if (showLabels) 18.dp else 11.dp)
    } else {
        modifier
            .width(if (showLabels) 20.dp else 10.dp)
    }

    Canvas(modifier = sizedModifier) {
        val baseColor = strokeColorFor(style, colors)
        val baseStroke = strokeWidthDp(style).toPx()
        val stepPx = tickStep.toPx().coerceAtLeast(with(density) { 7.dp.toPx() })

        if (orientation == PencilRulerOrientation.HORIZONTAL) {
            val spineY = if (flipTicks) size.height - 1.5f else 1.5f
            val dir = if (flipTicks) -1f else 1f
            val spine = buildOrganicLinePath(
                start = Offset(0f, spineY),
                end = Offset(size.width, spineY),
                jitterPx = 0.45f,
                seed = seed,
                segments = 6
            )
            drawStyledPencilPath(spine, baseColor, baseStroke, style, reveal = reveal)

            val maxTicks = ((size.width - 4f) / stepPx).toInt().coerceAtLeast(0)
            val visibleTicks = (maxTicks * reveal).toInt()
            for (i in 0..visibleTicks) {
                val wobble = pencilNoise(i, seed + 5) * 1.15f
                val x = (i * stepPx + 2f + wobble).coerceIn(1f, size.width - 1f)
                val tier = irregularTickTier(i, seed)
                val tickLen = when (tier) {
                    2 -> 8.2.dp.toPx()
                    1 -> 5.5.dp.toPx()
                    else -> 3.0.dp.toPx()
                }
                val tickColor = if (tier == 2 && i > 0) colors.accentTick else baseColor
                val tickSw = if (tier == 2) baseStroke * 1.25f else baseStroke * 0.85f
                drawLine(
                    color = tickColor,
                    start = Offset(x, spineY),
                    end = Offset(x, spineY + dir * tickLen),
                    strokeWidth = tickSw,
                    cap = StrokeCap.Round
                )
                if (showLabels && labelIntervalTicks > 0 && i % labelIntervalTicks == 0 && x < size.width - 18f) {
                    val text = "$labelPrefix${startValue + (i / labelIntervalTicks) * 5}"
                    val measured = textMeasurer.measure(text, style = labelStyle)
                    val textY = if (flipTicks) {
                        (spineY - tickLen - measured.size.height + 2f).coerceAtLeast(0f)
                    } else {
                        (spineY + tickLen - 1f).coerceAtMost(size.height - measured.size.height)
                    }
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset((x + 2f).coerceAtLeast(1f), textY)
                    )
                }
            }
        } else {
            val spineX = if (flipTicks) size.width - 1.5f else 1.5f
            val dir = if (flipTicks) -1f else 1f
            val spine = buildOrganicLinePath(
                start = Offset(spineX, 0f),
                end = Offset(spineX, size.height),
                jitterPx = 0.45f,
                seed = seed,
                segments = 6
            )
            drawStyledPencilPath(spine, baseColor, baseStroke, style, reveal = reveal)

            val maxTicks = ((size.height - 4f) / stepPx).toInt().coerceAtLeast(0)
            val visibleTicks = (maxTicks * reveal).toInt()
            for (i in 0..visibleTicks) {
                val wobble = pencilNoise(i, seed + 11) * 1.1f
                val y = (i * stepPx + 2f + wobble).coerceIn(1f, size.height - 1f)
                val tier = irregularTickTier(i, seed)
                val tickLen = when (tier) {
                    2 -> 7.0.dp.toPx()
                    1 -> 4.6.dp.toPx()
                    else -> 2.6.dp.toPx()
                }
                val tickColor = if (tier == 2 && i > 0) colors.accentTick else baseColor
                val tickSw = if (tier == 2) baseStroke * 1.2f else baseStroke * 0.85f
                drawLine(
                    color = tickColor,
                    start = Offset(spineX, y),
                    end = Offset(spineX + dir * tickLen, y),
                    strokeWidth = tickSw,
                    cap = StrokeCap.Round
                )
                if (showLabels && labelIntervalTicks > 0 && i % labelIntervalTicks == 0 && i > 0 && y < size.height - 14f) {
                    val text = "$labelPrefix${startValue + (i / labelIntervalTicks) * 5}"
                    val measured = textMeasurer.measure(text, style = labelStyle)
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(
                            x = if (flipTicks) 1f else (spineX + tickLen + 1f).coerceAtMost(size.width - measured.size.width),
                            y = (y - measured.size.height * 0.5f).coerceIn(0f, size.height - measured.size.height)
                        )
                    )
                }
            }
        }
    }
}

// ============================================================================
// 4. PENCIL SCALE DIVIDER (technical drawing separator with ticks & animation)
// ============================================================================
@Composable
fun PencilScaleDivider(
    modifier: Modifier = Modifier,
    style: PencilStrokeStyle = PencilStrokeStyle.MEDIUM_GRAPHITE,
    showTicks: Boolean = true,
    showEndArrows: Boolean = true,
    showCenterMark: Boolean = false,
    seed: Int = 19
) {
    val colors = rememberPencilScaleColors()
    val reveal = rememberPencilRevealProgress(durationMillis = 360)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
    ) {
        val midY = size.height * 0.5f
        val left = 2f
        val right = (size.width - 2f).coerceAtLeast(left + 4f)
        val color = strokeColorFor(style, colors)
        val sw = strokeWidthDp(style).toPx()

        val mainPath = buildOrganicLinePath(
            start = Offset(left, midY),
            end = Offset(right, midY),
            jitterPx = 0.55f,
            seed = seed,
            segments = 6
        )
        drawStyledPencilPath(mainPath, color, sw, style, reveal = reveal)

        if (style == PencilStrokeStyle.DOUBLE_PENCIL_STROKE) {
            val ghost = buildOrganicLinePath(
                start = Offset(left + 4f, midY + sw * 1.4f),
                end = Offset(right - 4f, midY + sw * 1.2f),
                jitterPx = 0.4f,
                seed = seed + 3,
                segments = 4
            )
            drawStyledPencilPath(ghost, color.copy(alpha = color.alpha * 0.35f), sw * 0.65f, PencilStrokeStyle.LIGHT_SKETCH, reveal = reveal)
        }

        if (showEndArrows && reveal > 0.08f) {
            val tickH = 3.6.dp.toPx()
            drawLine(color, Offset(left, midY - tickH), Offset(left, midY + tickH), sw, StrokeCap.Round)
            if (reveal > 0.9f) {
                drawLine(color, Offset(right, midY - tickH), Offset(right, midY + tickH), sw, StrokeCap.Round)
                val arrow = 2.8.dp.toPx()
                drawLine(colors.accentTick, Offset(right - arrow, midY - arrow * 0.7f), Offset(right, midY), sw, StrokeCap.Round)
                drawLine(colors.accentTick, Offset(right - arrow, midY + arrow * 0.7f), Offset(right, midY), sw, StrokeCap.Round)
            }
        }

        if (showTicks) {
            val step = 18.dp.toPx()
            val count = ((right - left - 12f) / step).toInt().coerceAtLeast(0)
            val vis = (count * reveal).toInt()
            for (i in 1..vis) {
                val tx = left + i * step + pencilNoise(i, seed + 7) * 1.5f
                val tier = irregularTickTier(i, seed)
                val len = when (tier) {
                    2 -> 3.4.dp.toPx()
                    1 -> 2.3.dp.toPx()
                    else -> 1.4.dp.toPx()
                }
                drawLine(
                    color = if (tier == 2) colors.accentTick.copy(alpha = 0.55f) else color.copy(alpha = color.alpha * 0.75f),
                    start = Offset(tx, midY - len * 0.45f),
                    end = Offset(tx, midY + len * 0.55f),
                    strokeWidth = sw * 0.75f,
                    cap = StrokeCap.Round
                )
            }
        }

        if (showCenterMark && reveal > 0.5f) {
            drawCrossMark(Offset(size.width * 0.5f, midY), 3.4.dp.toPx(), colors.accentTick, sw * 0.9f)
        }
    }
}

// ============================================================================
// 5. PENCIL SCALE BORDER (modifier + composable with irregular edge ticks)
// ============================================================================
@Composable
fun Modifier.pencilScaleBorder(
    enabled: Boolean = CtecsTheme.colors.isPencilArt,
    style: PencilStrokeStyle = PencilStrokeStyle.MEDIUM_GRAPHITE,
    cornerRadius: Dp = 6.dp,
    topTicks: Boolean = true,
    bottomTicks: Boolean = false,
    startTicks: Boolean = false,
    endTicks: Boolean = false,
    showCornerMarks: Boolean = true,
    tickStep: Dp = 14.dp,
    seed: Int = 27
): Modifier {
    if (!enabled) return this
    val colors = rememberPencilScaleColors()
    return this.drawWithCache {
        val w = size.width
        val h = size.height
        val sw = strokeWidthDp(style).toPx().coerceAtLeast(0.7f)
        val r = cornerRadius.toPx().coerceIn(0f, minOf(w, h) * 0.25f)
        val borderColor = strokeColorFor(style, colors)
        val jitter = sw * 0.48f

        val outlinePath = Path().apply {
            moveTo(r + jitter * 0.3f, sw * 0.5f)
            quadraticTo(w * 0.36f, -jitter * 0.3f, w * 0.68f, sw * 0.6f)
            lineTo(w - r, sw * 0.45f)
            quadraticTo(w - sw * 0.45f, sw * 0.45f, w - sw * 0.45f, r)
            quadraticTo(w + jitter * 0.25f, h * 0.50f, w - sw * 0.5f, h - r)
            quadraticTo(w - sw * 0.5f, h - sw * 0.45f, w - r, h - sw * 0.5f)
            quadraticTo(w * 0.52f, h + jitter * 0.28f, r, h - sw * 0.45f)
            quadraticTo(sw * 0.45f, h - sw * 0.45f, sw * 0.5f, h - r)
            quadraticTo(-jitter * 0.22f, h * 0.48f, sw * 0.45f, r)
            quadraticTo(sw * 0.45f, sw * 0.5f, r + jitter * 0.3f, sw * 0.5f)
        }
        val ghostPath = if (style == PencilStrokeStyle.DOUBLE_PENCIL_STROKE) {
            Path().apply {
                moveTo(r + 2f, sw * 1.6f)
                lineTo(w - r - 2f, sw * 1.1f)
                moveTo(w - sw * 1.4f, r + 4f)
                lineTo(w - sw * 1.1f, h - r - 4f)
                moveTo(w - r - 2f, h - sw * 1.4f)
                lineTo(r + 2f, h - sw * 1.1f)
            }
        } else null

        val ticksPath = Path()
        val accentTicksPath = Path()
        val stepPx = tickStep.toPx().coerceAtLeast(8f)

        if (topTicks && w > stepPx * 2f) {
            var i = 1
            var x = r + stepPx * 0.6f
            while (x < w - r - 4f) {
                val tier = irregularTickTier(i, seed)
                val len = when (tier) {
                    2 -> 4.6.dp.toPx()
                    1 -> 3.0.dp.toPx()
                    else -> 1.8.dp.toPx()
                }
                val dst = if (tier == 2) accentTicksPath else ticksPath
                dst.moveTo(x, sw * 0.5f)
                dst.lineTo(x, sw * 0.5f + len)
                i++
                x += stepPx + pencilNoise(i, seed) * 2.2f
            }
        }
        if (bottomTicks && w > stepPx * 2f) {
            var i = 1
            var x = r + stepPx * 0.7f
            while (x < w - r - 4f) {
                val tier = irregularTickTier(i, seed + 13)
                val len = when (tier) {
                    2 -> 4.4.dp.toPx()
                    1 -> 2.9.dp.toPx()
                    else -> 1.7.dp.toPx()
                }
                val dst = if (tier == 2) accentTicksPath else ticksPath
                dst.moveTo(x, h - sw * 0.5f)
                dst.lineTo(x, h - sw * 0.5f - len)
                i++
                x += stepPx + pencilNoise(i, seed + 9) * 2.2f
            }
        }
        if (startTicks && h > stepPx * 2f) {
            var i = 1
            var y = r + stepPx * 0.6f
            while (y < h - r - 4f) {
                val tier = irregularTickTier(i, seed + 21)
                val len = when (tier) {
                    2 -> 4.4.dp.toPx()
                    1 -> 2.8.dp.toPx()
                    else -> 1.7.dp.toPx()
                }
                val dst = if (tier == 2) accentTicksPath else ticksPath
                dst.moveTo(sw * 0.5f, y)
                dst.lineTo(sw * 0.5f + len, y)
                i++
                y += stepPx + pencilNoise(i, seed + 15) * 2.0f
            }
        }
        if (endTicks && h > stepPx * 2f) {
            var i = 1
            var y = r + stepPx * 0.6f
            while (y < h - r - 4f) {
                val tier = irregularTickTier(i, seed + 29)
                val len = when (tier) {
                    2 -> 4.4.dp.toPx()
                    1 -> 2.8.dp.toPx()
                    else -> 1.7.dp.toPx()
                }
                val dst = if (tier == 2) accentTicksPath else ticksPath
                dst.moveTo(w - sw * 0.5f, y)
                dst.lineTo(w - sw * 0.5f - len, y)
                i++
                y += stepPx + pencilNoise(i, seed + 23) * 2.0f
            }
        }

        val dashEffect = if (style == PencilStrokeStyle.BROKEN_GRAPHITE) {
            PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
        } else null

        onDrawWithContent {
            drawContent()
            if (w < 6f || h < 6f) return@onDrawWithContent
            drawPath(
                path = outlinePath,
                color = borderColor,
                style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)
            )
            if (ghostPath != null) {
                drawPath(
                    path = ghostPath,
                    color = borderColor.copy(alpha = borderColor.alpha * 0.34f),
                    style = Stroke(width = sw * 0.65f, cap = StrokeCap.Round)
                )
            }
            drawPath(
                path = ticksPath,
                color = colors.fineGuide.copy(alpha = (colors.fineGuide.alpha * 1.35f).coerceAtMost(0.75f)),
                style = Stroke(width = 0.7.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = accentTicksPath,
                color = colors.accentTick.copy(alpha = 0.62f),
                style = Stroke(width = 0.9.dp.toPx(), cap = StrokeCap.Round)
            )
            if (showCornerMarks) {
                val arm = 3.8.dp.toPx()
                val markColor = colors.heavyOutline.copy(alpha = 0.55f)
                drawCrossMark(Offset(0f, 0f), arm, markColor, 0.85.dp.toPx())
                drawCrossMark(Offset(w, h), arm, markColor, 0.85.dp.toPx())
            }
        }
    }
}

@Composable
fun PencilScaleBorder(
    modifier: Modifier = Modifier,
    style: PencilStrokeStyle = PencilStrokeStyle.MEDIUM_GRAPHITE,
    cornerRadius: Dp = 6.dp,
    topTicks: Boolean = true,
    bottomTicks: Boolean = false,
    startTicks: Boolean = false,
    endTicks: Boolean = false,
    showCornerMarks: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.pencilScaleBorder(
            style = style,
            cornerRadius = cornerRadius,
            topTicks = topTicks,
            bottomTicks = bottomTicks,
            startTicks = startTicks,
            endTicks = endTicks,
            showCornerMarks = showCornerMarks
        ),
        content = content
    )
}

// ============================================================================
// 6. PENCIL SKETCH FRAME (complete notebook frame for dialogs, groups & cards)
// ============================================================================
@Composable
fun PencilSketchFrame(
    modifier: Modifier = Modifier,
    style: PencilStrokeStyle = PencilStrokeStyle.DOUBLE_PENCIL_STROKE,
    cornerRadius: Dp = 8.dp,
    showRulerHeader: Boolean = true,
    showSideRuler: Boolean = false,
    showCornerMarks: Boolean = true,
    contentPadding: Dp = 12.dp,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .pencilScaleBorder(
                style = style,
                cornerRadius = cornerRadius,
                topTicks = showRulerHeader,
                bottomTicks = showRulerHeader,
                startTicks = showSideRuler,
                endTicks = showSideRuler,
                showCornerMarks = showCornerMarks,
                tickStep = 16.dp
            )
            .padding(contentPadding),
        content = content
    )
}
