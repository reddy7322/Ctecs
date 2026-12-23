package com.example.camera.thermal

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * Reusable ARGB color lookup tables and zero-allocation thermal bitmap renderer.
 * Operates exclusively on genuine radiometric float frames supplied by hardware/SDK adapters.
 */
object ThermalPaletteMapper {

    private const val LUT_SIZE = 256

    private val ironbowLut: IntArray by lazy {
        buildLut(
            0.00f to intArrayOf(0, 0, 16),
            0.20f to intArrayOf(46, 0, 118),
            0.40f to intArrayOf(152, 16, 138),
            0.60f to intArrayOf(228, 72, 42),
            0.80f to intArrayOf(255, 178, 20),
            1.00f to intArrayOf(255, 255, 232)
        )
    }

    private val whiteHotLut: IntArray by lazy {
        IntArray(LUT_SIZE) { i -> Color.rgb(i, i, i) }
    }

    private val blackHotLut: IntArray by lazy {
        IntArray(LUT_SIZE) { i ->
            val v = 255 - i
            Color.rgb(v, v, v)
        }
    }

    private val rainbowLut: IntArray by lazy {
        buildLut(
            0.00f to intArrayOf(0, 0, 140),
            0.25f to intArrayOf(0, 180, 255),
            0.50f to intArrayOf(0, 235, 90),
            0.75f to intArrayOf(255, 220, 0),
            1.00f to intArrayOf(245, 25, 25)
        )
    }

    private val lavaLut: IntArray by lazy {
        buildLut(
            0.00f to intArrayOf(12, 10, 20),
            0.30f to intArrayOf(120, 18, 28),
            0.60f to intArrayOf(228, 68, 12),
            0.85f to intArrayOf(255, 190, 24),
            1.00f to intArrayOf(255, 255, 255)
        )
    }

    fun getLut(palette: ThermalPalette): IntArray = when (palette) {
        ThermalPalette.IRONBOW -> ironbowLut
        ThermalPalette.WHITE_HOT -> whiteHotLut
        ThermalPalette.BLACK_HOT -> blackHotLut
        ThermalPalette.RAINBOW -> rainbowLut
        ThermalPalette.LAVA -> lavaLut
    }

    /**
     * Renders a genuine [ThermalRawFrame] into [reusablePixels] and [reusableBitmap], returning
     * the updated bitmap without per-frame heap churn when dimensions match.
     */
    fun renderToPixels(
        frame: ThermalRawFrame,
        palette: ThermalPalette,
        minTempC: Float,
        maxTempC: Float,
        outputPixels: IntArray
    ) {
        val count = frame.width * frame.height
        val temps = frame.temperaturesCelsius
        val lut = getLut(palette)
        val span = (maxTempC - minTempC).takeIf { it.isFinite() && it > 0.001f } ?: 1f
        val maxIdx = LUT_SIZE - 1
        val limit = minOf(count, temps.size, outputPixels.size)
        for (i in 0 until limit) {
            val t = temps[i]
            outputPixels[i] = if (t.isFinite()) {
                val normalized = ((t - minTempC) / span).coerceIn(0f, 1f)
                lut[(normalized * maxIdx).roundToInt().coerceIn(0, maxIdx)]
            } else {
                Color.BLACK
            }
        }
    }

    fun renderBitmap(
        frame: ThermalRawFrame,
        palette: ThermalPalette,
        minTempC: Float,
        maxTempC: Float,
        reusableBitmap: Bitmap?,
        reusablePixels: IntArray?
    ): Pair<Bitmap, IntArray> {
        val pixelCount = frame.width * frame.height
        val pixels = if (reusablePixels != null && reusablePixels.size == pixelCount) {
            reusablePixels
        } else {
            IntArray(pixelCount)
        }
        renderToPixels(
            frame = frame,
            palette = palette,
            minTempC = minTempC,
            maxTempC = maxTempC,
            outputPixels = pixels
        )
        val bitmap = if (
            reusableBitmap != null &&
            !reusableBitmap.isRecycled &&
            reusableBitmap.width == frame.width &&
            reusableBitmap.height == frame.height
        ) {
            reusableBitmap
        } else {
            Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        }
        bitmap.setPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
        return bitmap to pixels
    }

    private fun buildLut(vararg stops: Pair<Float, IntArray>): IntArray {
        val lut = IntArray(LUT_SIZE)
        for (i in 0 until LUT_SIZE) {
            val t = i.toFloat() / (LUT_SIZE - 1)
            var left = stops.first()
            var right = stops.last()
            for (s in 0 until stops.lastIndex) {
                if (t >= stops[s].first && t <= stops[s + 1].first) {
                    left = stops[s]
                    right = stops[s + 1]
                    break
                }
            }
            val seg = (right.first - left.first).takeIf { it > 0f } ?: 1f
            val localT = ((t - left.first) / seg).coerceIn(0f, 1f)
            val r = (left.second[0] + (right.second[0] - left.second[0]) * localT).roundToInt().coerceIn(0, 255)
            val g = (left.second[1] + (right.second[1] - left.second[1]) * localT).roundToInt().coerceIn(0, 255)
            val b = (left.second[2] + (right.second[2] - left.second[2]) * localT).roundToInt().coerceIn(0, 255)
            lut[i] = Color.rgb(r, g, b)
        }
        return lut
    }
}
