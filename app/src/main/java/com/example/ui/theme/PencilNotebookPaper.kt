package com.example.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.random.Random

/**
 * Semantic palette tokens for the realistic CTECS Civil Engineering Ruler Notebook Paper theme.
 * Strictly active only when Pencil Art Light or Pencil Art Dark is selected.
 */
@Immutable
data class PencilNotebookPalette(
    val paperBase: Color,
    val paperEdgeAge: Color,
    val ruledLineBlueGrey: Color,
    val marginLineColor: Color,
    val marginLineGhost: Color,
    val gridLineColor: Color,
    val crossMarkColor: Color,
    val rulerInk: Color,
    val rulerMajorInk: Color,
    val rulerLabelInk: Color,
    val sketchOutline: Color,
    val dimensionArrowInk: Color,
    val isDark: Boolean
)

@Composable
fun rememberPencilNotebookPalette(
    isDark: Boolean = isAppDarkTheme()
): PencilNotebookPalette = remember(isDark) {
    if (isDark) {
        PencilNotebookPalette(
            paperBase = PencilDarkCharcoalPaper,               // #1E1D1A
            paperEdgeAge = Color(0xFF100F0D).copy(alpha = 0.34f),
            ruledLineBlueGrey = Color(0xFF9EA6AD).copy(alpha = 0.14f),
            marginLineColor = Color(0xFFD08374).copy(alpha = 0.34f),
            marginLineGhost = Color(0xFFD08374).copy(alpha = 0.14f),
            gridLineColor = Color(0xFFD6D0C6).copy(alpha = 0.08f),
            crossMarkColor = Color(0xFFD6D0C6).copy(alpha = 0.22f),
            rulerInk = Color(0xFFD6D0C6).copy(alpha = 0.26f),
            rulerMajorInk = Color(0xFFF1ECE3).copy(alpha = 0.44f),
            rulerLabelInk = Color(0xFFD4CEC3).copy(alpha = 0.50f),
            sketchOutline = Color(0xFFD6D0C6).copy(alpha = 0.42f),
            dimensionArrowInk = Color(0xFFE58A42).copy(alpha = 0.34f),
            isDark = true
        )
    } else {
        PencilNotebookPalette(
            paperBase = PencilPaperIvory,                       // #F7F3EA
            paperEdgeAge = Color(0xFFCBBBA0).copy(alpha = 0.20f),
            ruledLineBlueGrey = Color(0xFF5D7A96).copy(alpha = 0.16f),
            marginLineColor = Color(0xFFC15349).copy(alpha = 0.34f),
            marginLineGhost = Color(0xFFC15349).copy(alpha = 0.13f),
            gridLineColor = Color(0xFF5D5953).copy(alpha = 0.075f),
            crossMarkColor = Color(0xFF5D5953).copy(alpha = 0.21f),
            rulerInk = Color(0xFF4F4B45).copy(alpha = 0.25f),
            rulerMajorInk = Color(0xFF2E2C29).copy(alpha = 0.42f),
            rulerLabelInk = Color(0xFF56514A).copy(alpha = 0.52f),
            sketchOutline = Color(0xFF423F3B).copy(alpha = 0.44f),
            dimensionArrowInk = Color(0xFFB56A2E).copy(alpha = 0.34f),
            isDark = false
        )
    }
}

/**
 * Cached procedural engineering notebook paper grain, fibre weave, and warm ageing tile.
 * Generated at most once per mode (Light Ivory vs Dark Charcoal) to keep frame rate silky-smooth.
 */
object PencilNotebookTextureCache {
    private const val TILE_SIZE = 192

    @Volatile
    private var lightTile: ImageBitmap? = null

    @Volatile
    private var darkTile: ImageBitmap? = null

    fun getTile(isDark: Boolean): ImageBitmap {
        val cached = if (isDark) darkTile else lightTile
        if (cached != null) return cached
        return synchronized(this) {
            val recheck = if (isDark) darkTile else lightTile
            if (recheck != null) {
                recheck
            } else {
                generateTile(isDark).also { created ->
                    if (isDark) darkTile = created else lightTile = created
                }
            }
        }
    }

    private fun generateTile(isDark: Boolean): ImageBitmap {
        val bitmap = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)
        val baseColor = if (isDark) PencilDarkCharcoalPaper else PencilPaperIvory
        canvas.drawColor(baseColor.toArgb())

        val rng = Random(if (isDark) 9199 else 40417)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val grainRgb = if (isDark) 0x00E8E2D6 else 0x006A5E4B
        val warmAgeRgb = if (isDark) 0x0011100E else 0x00C6B28D

        // Soft organic paper ageing blotches (extremely subtle so UI stays clean & crisp)
        for (i in 0 until 6) {
            val cx = rng.nextFloat() * TILE_SIZE
            val cy = rng.nextFloat() * TILE_SIZE
            val rad = 32f + rng.nextFloat() * 48f
            val alpha = if (isDark) rng.nextInt(5, 11) else rng.nextInt(4, 10)
            paint.shader = RadialGradient(
                cx, cy, rad,
                (alpha shl 24) or warmAgeRgb,
                0x00000000,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, rad, paint)
        }
        paint.shader = null

        // Fine paper tooth & mineral grain speckles
        for (i in 0 until 680) {
            val x = rng.nextFloat() * TILE_SIZE
            val y = rng.nextFloat() * TILE_SIZE
            val alpha = if (isDark) rng.nextInt(3, 12) else rng.nextInt(3, 11)
            paint.color = (alpha shl 24) or grainRgb
            val r = if (i % 9 == 0) 1.25f else 0.7f
            canvas.drawCircle(x, y, r, paint)
        }

        // Ultra-fine diagonal cotton/wood paper fibres
        paint.strokeWidth = 0.6f
        for (i in 0 until 42) {
            val x0 = rng.nextFloat() * TILE_SIZE
            val y0 = rng.nextFloat() * TILE_SIZE
            val len = 6f + rng.nextFloat() * 16f
            val dx = len * (if (rng.nextBoolean()) 0.86f else -0.86f)
            val dy = len * (0.14f + rng.nextFloat() * 0.42f)
            val isLightFibre = i % 3 != 0
            val rgb = if (isLightFibre) 0x00FFFFFF else grainRgb
            val alpha = if (isLightFibre) rng.nextInt(2, 6) else rng.nextInt(4, 10)
            paint.color = (alpha shl 24) or rgb
            canvas.drawLine(x0, y0, x0 + dx, y0 + dy, paint)
        }

        // Delicate horizontal pressed-paper weave hairlines
        paint.strokeWidth = 0.45f
        for (y in 6 until TILE_SIZE step 12) {
            val alpha = if (isDark) 4 else 5
            paint.color = (alpha shl 24) or grainRgb
            canvas.drawLine(0f, y.toFloat(), TILE_SIZE.toFloat(), y.toFloat(), paint)
        }

        return bitmap.asImageBitmap()
    }
}

// ============================================================================
// 1. PENCIL GRAPHITE TEXTURE (tiled procedural paper grain + subtle edge ageing)
// ============================================================================
@Composable
fun PencilGraphiteTexture(
    modifier: Modifier = Modifier,
    isDark: Boolean = isAppDarkTheme(),
    showAgeingVignette: Boolean = true
) {
    val tile = remember(isDark) { PencilNotebookTextureCache.getTile(isDark) }
    val palette = rememberPencilNotebookPalette(isDark = isDark)
    Canvas(modifier = modifier) {
        val tw = tile.width
        val th = tile.height
        if (tw > 0 && th > 0) {
            var y = 0
            while (y < size.height) {
                var x = 0
                while (x < size.width) {
                    drawImage(image = tile, topLeft = Offset(x.toFloat(), y.toFloat()))
                    x += tw
                }
                y += th
            }
        }
        if (showAgeingVignette && size.width > 10f && size.height > 10f) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Transparent, palette.paperEdgeAge),
                    center = Offset(size.width * 0.5f, size.height * 0.48f),
                    radius = maxOf(size.width, size.height) * 0.78f
                ),
                size = size
            )
            // Soft binding shadow along the far-left notebook spine
            val spineWidth = 18.dp.toPx()
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        palette.paperEdgeAge.copy(alpha = palette.paperEdgeAge.alpha * 1.15f),
                        Color.Transparent
                    ),
                    startX = 0f,
                    endX = spineWidth
                ),
                size = androidx.compose.ui.geometry.Size(spineWidth, size.height)
            )
        }
    }
}

// ============================================================================
// 2. PENCIL ENGINEERING GRID (subtle technical grid + cross marks + parallax)
// ============================================================================
@Composable
fun PencilEngineeringGrid(
    modifier: Modifier = Modifier,
    cellSize: Dp = 28.dp,
    parallaxOffsetY: Float = 0f,
    parallaxFactor: Float = 0.08f,
    showCrossMarks: Boolean = true,
    isDark: Boolean = isAppDarkTheme()
) {
    val palette = rememberPencilNotebookPalette(isDark = isDark)
    val reveal = rememberPencilRevealProgress(durationMillis = 480)
    Canvas(
        modifier = modifier.drawWithCache {
            val step = cellSize.toPx().coerceAtLeast(16f)
            val w = size.width
            val h = size.height
            val gridPath = Path()
            val crossPath = Path()
            val arm = 2.8.dp.toPx()

            var col = 0
            var x = step
            while (x < w) {
                val j = pencilNoise(col, 13) * 0.45f
                gridPath.moveTo(x + j, 0f)
                gridPath.lineTo(x - j, h)
                col++
                x += step
            }

            var row = 0
            var y = step
            while (y < h) {
                if (showCrossMarks && row % 3 == 0) {
                    var cx = step
                    var cIdx = 0
                    while (cx < w) {
                        if (cIdx % 3 == 0) {
                            val jx = pencilNoise(cIdx + row, 21) * 0.4f
                            val jy = pencilNoise(row, 29) * 0.4f
                            crossPath.moveTo(cx + jx - arm, y + jy)
                            crossPath.lineTo(cx + jx + arm, y + jy)
                            crossPath.moveTo(cx + jx, y + jy - arm)
                            crossPath.lineTo(cx + jx, y + jy + arm)
                        }
                        cIdx++
                        cx += step
                    }
                }
                row++
                y += step
            }

            val py = (parallaxOffsetY * parallaxFactor) % step
            onDrawBehind {
                val alphaScale = reveal.coerceIn(0f, 1f)
                drawContext.canvas.save()
                drawContext.canvas.translate(0f, -py * 0.5f)
                drawPath(
                    path = gridPath,
                    color = palette.gridLineColor.copy(alpha = palette.gridLineColor.alpha * alphaScale),
                    style = Stroke(width = 0.55.dp.toPx(), cap = StrokeCap.Round)
                )
                if (showCrossMarks) {
                    drawPath(
                        path = crossPath,
                        color = palette.crossMarkColor.copy(alpha = palette.crossMarkColor.alpha * alphaScale),
                        style = Stroke(width = 0.7.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                drawContext.canvas.restore()
            }
        }
    ) {}
}

// ============================================================================
// 3. PENCIL HORIZONTAL RULED LINES (blue-grey Light / graphite-grey Dark)
// ============================================================================
@Composable
fun PencilHorizontalRuledLines(
    modifier: Modifier = Modifier,
    lineSpacing: Dp = 28.dp,
    topOffset: Dp = 18.dp,
    isDark: Boolean = isAppDarkTheme()
) {
    val palette = rememberPencilNotebookPalette(isDark = isDark)
    val reveal = rememberPencilRevealProgress(durationMillis = 520)
    Canvas(
        modifier = modifier.drawWithCache {
            val step = lineSpacing.toPx().coerceAtLeast(14f)
            val startY = topOffset.toPx().coerceAtLeast(0f)
            val w = size.width
            val h = size.height
            val majorPath = Path()
            val minorPath = Path()

            var idx = 0
            var y = startY
            while (y < h) {
                val j = pencilNoise(idx, 5) * 0.55f
                val target = if (idx % 5 == 0) majorPath else minorPath
                target.moveTo(0f, y + j)
                target.quadraticTo(w * 0.5f, y - j * 0.6f, w, y + j * 0.45f)
                idx++
                y += step
            }

            val sw = 0.68.dp.toPx()
            val majorSw = 0.85.dp.toPx()
            onDrawBehind {
                val progress = reveal.coerceIn(0f, 1f)
                val clipW = (w * progress).coerceAtLeast(0f)
                if (clipW <= 1f) return@onDrawBehind
                drawContext.canvas.save()
                drawContext.canvas.clipRect(0f, 0f, clipW, h)
                drawPath(
                    path = minorPath,
                    color = palette.ruledLineBlueGrey,
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
                drawPath(
                    path = majorPath,
                    color = palette.ruledLineBlueGrey.copy(alpha = (palette.ruledLineBlueGrey.alpha * 1.45f).coerceAtMost(0.45f)),
                    style = Stroke(width = majorSw, cap = StrokeCap.Round)
                )
                drawContext.canvas.restore()
            }
        }
    ) {}
}

// ============================================================================
// 4. PENCIL VERTICAL MARGIN LINE (subtle red Light / soft contrasting Dark)
// ============================================================================
@Composable
fun PencilVerticalMarginLine(
    modifier: Modifier = Modifier,
    marginOffset: Dp = 30.dp,
    doubleLine: Boolean = true,
    isDark: Boolean = isAppDarkTheme()
) {
    val palette = rememberPencilNotebookPalette(isDark = isDark)
    val reveal = rememberPencilRevealProgress(durationMillis = 560)
    Canvas(
        modifier = modifier.drawWithCache {
            val x = marginOffset.toPx().coerceIn(8f, (size.width * 0.2f).coerceAtLeast(12f))
            val h = size.height
            val mainPath = Path().apply {
                moveTo(x + pencilNoise(1, 31) * 0.4f, 0f)
                quadraticTo(x - 0.5f, h * 0.35f, x + 0.4f, h * 0.7f)
                lineTo(x - pencilNoise(2, 31) * 0.35f, h)
            }
            val ghostPath = if (doubleLine) {
                val gx = x + 3.dp.toPx()
                Path().apply {
                    moveTo(gx, 0f)
                    lineTo(gx + 0.3f, h)
                }
            } else null

            val sw = 0.85.dp.toPx()
            val ghostSw = 0.55.dp.toPx()
            onDrawBehind {
                val clipH = (h * reveal.coerceIn(0f, 1f)).coerceAtLeast(0f)
                if (clipH <= 1f) return@onDrawBehind
                drawContext.canvas.save()
                drawContext.canvas.clipRect(0f, 0f, size.width, clipH)
                drawPath(
                    path = mainPath,
                    color = palette.marginLineColor,
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
                if (ghostPath != null) {
                    drawPath(
                        path = ghostPath,
                        color = palette.marginLineGhost,
                        style = Stroke(width = ghostSw, cap = StrokeCap.Round)
                    )
                }
                drawContext.canvas.restore()
            }
        }
    ) {}
}

// ============================================================================
// 5. PENCIL RULER SCALE (delegates to PencilScaleRuler + optional arrows)
// ============================================================================
@Composable
fun PencilRulerScale(
    modifier: Modifier = Modifier,
    orientation: PencilRulerOrientation = PencilRulerOrientation.HORIZONTAL,
    tickStep: Dp = 10.dp,
    showLabels: Boolean = true,
    flipTicks: Boolean = false,
    style: PencilStrokeStyle = PencilStrokeStyle.FINE_GRAPHITE,
    seed: Int = 42
) {
    PencilScaleRuler(
        modifier = modifier,
        orientation = orientation,
        tickStep = tickStep,
        showLabels = showLabels,
        style = style,
        flipTicks = flipTicks,
        seed = seed
    )
}

// ============================================================================
// 6. PENCIL NOTEBOOK BACKGROUND (complete full-screen engineering notebook)
// ============================================================================
/**
 * Full-screen realistic civil engineering ruler-notebook paper background.
 * Covers 100% of available screen area (edge-to-edge safe) while remaining
 * completely non-interactive and subtle so foreground text & controls stay crisp.
 */
@Composable
fun PencilNotebookBackground(
    modifier: Modifier = Modifier,
    enabled: Boolean = isAppPencilArtTheme(),
    isDark: Boolean = isAppDarkTheme(),
    parallaxOffsetY: Float = 0f,
    showRulerEdge: Boolean = true,
    showMarginLine: Boolean = true,
    showGrid: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    if (!enabled) {
        Box(modifier = modifier, content = content)
        return
    }
    val palette = rememberPencilNotebookPalette(isDark = isDark)
    Box(modifier = modifier) {
        // Layer 1: Cached procedural ivory / dark-charcoal paper fibre & ageing texture
        PencilGraphiteTexture(
            modifier = Modifier.matchParentSize(),
            isDark = isDark,
            showAgeingVignette = true
        )
        // Layer 2: Light engineering grid intersections & cross marks (optional subtle parallax)
        if (showGrid) {
            PencilEngineeringGrid(
                modifier = Modifier.matchParentSize(),
                cellSize = 28.dp,
                parallaxOffsetY = parallaxOffsetY,
                parallaxFactor = 0.08f,
                showCrossMarks = true,
                isDark = isDark
            )
        }
        // Layer 3: Fine horizontal notebook ruling (blue-grey Light / graphite-grey Dark)
        PencilHorizontalRuledLines(
            modifier = Modifier.matchParentSize(),
            lineSpacing = 28.dp,
            topOffset = 22.dp,
            isDark = isDark
        )
        // Layer 4: Vertical left notebook margin line (subtle crimson red Light / warm contrasting Dark)
        if (showMarginLine) {
            PencilVerticalMarginLine(
                modifier = Modifier.matchParentSize(),
                marginOffset = 28.dp,
                doubleLine = true,
                isDark = isDark
            )
        }
        // Layer 5: Hand-drawn edge scale markings & occasional faint dimension arrows
        if (showRulerEdge) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val step = 14.dp.toPx().coerceAtLeast(10f)
                        val shortLen = 2.8.dp.toPx()
                        val medLen = 5.0.dp.toPx()
                        val longLen = 7.6.dp.toPx()
                        val minorTicks = Path()
                        val majorTicks = Path()
                        val arrows = Path()

                        // Left & right vertical notebook margin scale ticks
                        var i = 1
                        var y = step
                        while (y < h - step * 0.5f) {
                            val wobble = pencilNoise(i, 43) * 0.9f
                            val yy = (y + wobble).coerceIn(2f, h - 2f)
                            val isMajor = i % 8 == 0
                            val isMed = !isMajor && i % 4 == 0
                            val len = when {
                                isMajor -> longLen
                                isMed -> medLen
                                else -> shortLen
                            }
                            val dst = if (isMajor) majorTicks else minorTicks
                            dst.moveTo(0f, yy)
                            dst.lineTo(len, yy)
                            val rLen = len * (0.9f + abs(pencilNoise(i, 61)) * 0.18f)
                            dst.moveTo(w - rLen, yy)
                            dst.lineTo(w, yy)
                            i++
                            y += step
                        }

                        // Faint architectural dimension arrow spanning near bottom margin
                        if (w > 180f && h > 160f) {
                            val ay = h - 20.dp.toPx()
                            val ax1 = 36.dp.toPx()
                            val ax2 = w - 24.dp.toPx()
                            if (ax2 > ax1 + 60f) {
                                arrows.moveTo(ax1, ay)
                                arrows.lineTo(ax2, ay)
                                val a = 3.5.dp.toPx()
                                arrows.moveTo(ax1 + a, ay - a * 0.65f)
                                arrows.lineTo(ax1, ay)
                                arrows.lineTo(ax1 + a, ay + a * 0.65f)
                                arrows.moveTo(ax2 - a, ay - a * 0.65f)
                                arrows.lineTo(ax2, ay)
                                arrows.lineTo(ax2 - a, ay + a * 0.65f)
                            }
                        }

                        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                        val fineSw = 0.65.dp.toPx()
                        val majorSw = 0.95.dp.toPx()
                        onDrawBehind {
                            drawPath(
                                path = minorTicks,
                                color = palette.rulerInk,
                                style = Stroke(width = fineSw, cap = StrokeCap.Round)
                            )
                            drawPath(
                                path = majorTicks,
                                color = palette.rulerMajorInk,
                                style = Stroke(width = majorSw, cap = StrokeCap.Round)
                            )
                            drawPath(
                                path = arrows,
                                color = palette.dimensionArrowInk,
                                style = Stroke(width = fineSw, cap = StrokeCap.Round, pathEffect = dashEffect)
                            )
                        }
                    }
            ) {}
        }
        // Layer 6: Foreground app content (100% interactive)
        content()
    }
}

/**
 * Modifier shortcut that applies cached engineering notebook paper texture, ruling, and
 * subtle left margin line behind any standalone screen, dialog, or bottom sheet surface.
 */
@Composable
fun Modifier.pencilNotebookSurface(
    enabled: Boolean = isAppPencilArtTheme(),
    isDark: Boolean = isAppDarkTheme(),
    showMarginLine: Boolean = true,
    lineSpacing: Dp = 26.dp
): Modifier {
    if (!enabled) return this
    val tile = remember(isDark) { PencilNotebookTextureCache.getTile(isDark) }
    val palette = rememberPencilNotebookPalette(isDark = isDark)
    return this.drawBehind {
        val tw = tile.width
        val th = tile.height
        if (tw > 0 && th > 0) {
            var y = 0
            while (y < size.height) {
                var x = 0
                while (x < size.width) {
                    drawImage(image = tile, topLeft = Offset(x.toFloat(), y.toFloat()))
                    x += tw
                }
                y += th
            }
        }
        val step = lineSpacing.toPx().coerceAtLeast(14f)
        val sw = 0.6.dp.toPx()
        var ry = step
        while (ry < size.height - 6f) {
            drawLine(
                color = palette.ruledLineBlueGrey.copy(alpha = palette.ruledLineBlueGrey.alpha * 0.85f),
                start = Offset(4f, ry),
                end = Offset(size.width - 4f, ry),
                strokeWidth = sw,
                cap = StrokeCap.Round
            )
            ry += step
        }
        if (showMarginLine && size.width > 90.dp.toPx()) {
            val mx = 22.dp.toPx()
            drawLine(
                color = palette.marginLineColor.copy(alpha = palette.marginLineColor.alpha * 0.72f),
                start = Offset(mx, 0f),
                end = Offset(mx, size.height),
                strokeWidth = 0.75.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

// ============================================================================
// 7. PENCIL NOTEBOOK PAPER (sheet container for dialogs, bottom sheets, reports)
// ============================================================================
@Composable
fun PencilNotebookPaper(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp,
    showMarginLine: Boolean = true,
    showScaleBorder: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = CtecsSpacing.CardPaddingHorizontal, vertical = CtecsSpacing.CardPaddingVertical),
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isAppDarkTheme()
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .pencilNotebookSurface(
                enabled = true,
                isDark = isDark,
                showMarginLine = showMarginLine,
                lineSpacing = 24.dp
            )
            .then(
                if (showScaleBorder) {
                    Modifier.pencilScaleBorder(
                        enabled = true,
                        style = PencilStrokeStyle.DOUBLE_PENCIL_STROKE,
                        cornerRadius = cornerRadius,
                        topTicks = true,
                        bottomTicks = true,
                        startTicks = false,
                        endTicks = false,
                        showCornerMarks = true,
                        tickStep = 16.dp
                    )
                } else {
                    Modifier
                }
            )
            .padding(contentPadding),
        content = content
    )
}

// ============================================================================
// 8. PENCIL SKETCH CARD (notebook paper panel with graphite outline & press shift)
// ============================================================================
@Composable
fun PencilSketchCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 7.dp,
    doubleStroke: Boolean = true,
    showScaleTicks: Boolean = true,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = CtecsSpacing.CardPaddingHorizontal, vertical = CtecsSpacing.CardPaddingVertical),
    content: @Composable ColumnScope.() -> Unit
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shift by animateDpAsState(
        targetValue = if (onClick != null && pressed) 1.5.dp else 0.dp,
        animationSpec = tween(durationMillis = 90),
        label = "pencil_sketch_card_shift"
    )
    val shape = RoundedCornerShape(cornerRadius)

    val clickMod = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = ripple(bounded = true, color = c.accent),
            onClick = onClick
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .offset(x = shift, y = shift)
            .clip(shape)
            .background(if (pressed && onClick != null) c.secondarySurface else c.surface.copy(alpha = 0.90f))
            .pencilScaleBorder(
                enabled = true,
                style = when {
                    pressed && onClick != null -> PencilStrokeStyle.HEAVY_GRAPHITE
                    doubleStroke -> PencilStrokeStyle.DOUBLE_PENCIL_STROKE
                    else -> PencilStrokeStyle.MEDIUM_GRAPHITE
                },
                cornerRadius = cornerRadius,
                topTicks = showScaleTicks,
                bottomTicks = false,
                showCornerMarks = showScaleTicks,
                tickStep = 16.dp
            )
            .then(clickMod)
            .padding(contentPadding),
        content = content
    )
}

// ============================================================================
// 9. PENCIL SKETCH DIVIDER (hand-drawn horizontal notebook rule)
// ============================================================================
@Composable
fun PencilSketchDivider(
    modifier: Modifier = Modifier,
    style: PencilStrokeStyle = PencilStrokeStyle.MEDIUM_GRAPHITE,
    showTicks: Boolean = true,
    showEndArrows: Boolean = false,
    showCenterMark: Boolean = false,
    seed: Int = 29
) {
    PencilScaleDivider(
        modifier = modifier,
        style = style,
        showTicks = showTicks,
        showEndArrows = showEndArrows,
        showCenterMark = showCenterMark,
        seed = seed
    )
}
