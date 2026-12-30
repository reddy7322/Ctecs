package com.example.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlin.random.Random

/**
 * Lightweight, cached procedural paper grain & fine fibre texture generator.
 * Allocates a single small 128x128 tile once per mode (ivory vs dark graphite)
 * so scrolling, camera overlays, and maps remain silky-smooth with zero repeated allocations.
 */
object PencilPaperTextureCache {
    private const val TILE_SIZE = 128

    @Volatile
    private var lightTile: ImageBitmap? = null

    @Volatile
    private var darkTile: ImageBitmap? = null

    fun getPaperTile(isDarkGraphite: Boolean): ImageBitmap {
        val existing = if (isDarkGraphite) darkTile else lightTile
        if (existing != null) return existing
        return synchronized(this) {
            val checkAgain = if (isDarkGraphite) darkTile else lightTile
            if (checkAgain != null) {
                checkAgain
            } else {
                val created = generatePaperTile(isDarkGraphite)
                if (isDarkGraphite) {
                    darkTile = created
                } else {
                    lightTile = created
                }
                created
            }
        }
    }

    private fun generatePaperTile(isDarkGraphite: Boolean): ImageBitmap {
        val bitmap = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)
        val baseColor = if (isDarkGraphite) PencilDarkCharcoalPaper else PencilPaperIvory
        canvas.drawColor(baseColor.toArgb())

        val rng = Random(if (isDarkGraphite) 7322 else 148755)
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val grainBaseRgb = if (isDarkGraphite) 0x00E8E2D6 else 0x006E6557

        // Subtle warm paper grain speckles
        for (i in 0 until 420) {
            val x = rng.nextFloat() * TILE_SIZE
            val y = rng.nextFloat() * TILE_SIZE
            val alpha = rng.nextInt(3, 11)
            grainPaint.color = (alpha shl 24) or grainBaseRgb
            val r = if (i % 7 == 0) 1.2f else 0.7f
            canvas.drawCircle(x, y, r, grainPaint)
        }

        // Ultra-fine diagonal paper fibres (subtle organic warmth, never distracting)
        val fibreRgb = if (isDarkGraphite) 0x00FFFFFF else 0x00FFFFFF
        grainPaint.strokeWidth = 0.65f
        for (i in 0 until 26) {
            val x0 = rng.nextFloat() * TILE_SIZE
            val y0 = rng.nextFloat() * TILE_SIZE
            val len = 6f + rng.nextFloat() * 14f
            val dx = len * (if (rng.nextBoolean()) 0.85f else -0.85f)
            val dy = len * (0.15f + rng.nextFloat() * 0.4f)
            val alpha = if (i % 2 == 0) rng.nextInt(4, 9) else rng.nextInt(2, 6)
            val colorRgb = if (i % 3 == 0) grainBaseRgb else fibreRgb
            grainPaint.color = (alpha shl 24) or colorRgb
            canvas.drawLine(x0, y0, x0 + dx, y0 + dy, grainPaint)
        }

        // Very faint graphite tooth lines along horizontal paper weave
        grainPaint.strokeWidth = 0.5f
        for (y in 8 until TILE_SIZE step 16) {
            val alpha = if (isDarkGraphite) 4 else 5
            grainPaint.color = (alpha shl 24) or grainBaseRgb
            canvas.drawLine(0f, y.toFloat(), TILE_SIZE.toFloat(), y.toFloat(), grainPaint)
        }

        return bitmap.asImageBitmap()
    }
}

/**
 * Draws the subtle cached ivory paper (or charcoal graphite paper) grain across a screen background.
 * When Pencil Art theme is inactive, this modifier is a complete no-op.
 */
@Composable
fun Modifier.pencilPaperBackground(
    enabled: Boolean = isAppPencilArtTheme(),
    isDarkGraphite: Boolean = isAppDarkTheme()
): Modifier {
    if (!enabled) return this
    val tile = remember(isDarkGraphite) { PencilPaperTextureCache.getPaperTile(isDarkGraphite) }
    val shadeColor = if (isDarkGraphite) {
        ColorFilterTintShadeDark
    } else {
        ColorFilterTintShadeLight
    }
    return this.drawBehind {
        val tw = tile.width
        val th = tile.height
        if (tw > 0 && th > 0) {
            var y = 0
            while (y < size.height) {
                var x = 0
                while (x < size.width) {
                    drawImage(
                        image = tile,
                        topLeft = Offset(x.toFloat(), y.toFloat())
                    )
                    x += tw
                }
                y += th
            }
        }
        // Soft natural graphite vignette along extreme edges
        drawRect(
            color = shadeColor,
            size = size
        )
    }
}

private val ColorFilterTintShadeLight = androidx.compose.ui.graphics.Color(0x045D5953)
private val ColorFilterTintShadeDark = androidx.compose.ui.graphics.Color(0x08000000)
