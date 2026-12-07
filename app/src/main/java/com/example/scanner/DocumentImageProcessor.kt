package com.example.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * High-speed, offline-first document & book image processing pipeline:
 * - True 4-point projective perspective correction & crop
 * - 90°/180°/270° lossless rotation
 * - 2-page book spread splitting
 * - Curved book-page cylindrical dewarping + spine shadow lifting
 * - Fast integral-image shadow removal, smart Auto Enhance, Grayscale, and adaptive Black & White
 */
object DocumentImageProcessor {

    private const val MAX_OUTPUT_DIMENSION = 1800

    fun processPage(
        source: Bitmap,
        cropQuad: DocumentQuad,
        rotationDegrees: Int = 0,
        filterMode: ScanFilterMode = ScanFilterMode.AUTO_ENHANCE,
        bookDewarpEnabled: Boolean = false,
        isLeftBookPage: Boolean = true
    ): Bitmap {
        val warped = applyPerspectiveCrop(source, cropQuad, rotationDegrees)
        val flattened = if (bookDewarpEnabled) {
            val res = dewarpCurvedBookPage(warped, isLeftPage = isLeftBookPage)
            if (warped !== source) warped.recycle()
            res
        } else {
            warped
        }
        val filtered = applyScanFilter(flattened, filterMode)
        if (filtered !== flattened && flattened !== source) {
            flattened.recycle()
        }
        return filtered
    }

    /**
     * Applies 4-point perspective homography from [quad] onto a rectangular output bitmap,
     * preserving natural page aspect ratio and applying [rotationDegrees].
     */
    fun applyPerspectiveCrop(
        source: Bitmap,
        quad: DocumentQuad,
        rotationDegrees: Int = 0
    ): Bitmap {
        val safeQuad = if (quad.isValid()) quad else DocumentQuad.DEFAULT_MARGIN
        val srcW = source.width.toFloat()
        val srcH = source.height.toFloat()

        val tlX = safeQuad.topLeft.x * srcW
        val tlY = safeQuad.topLeft.y * srcH
        val trX = safeQuad.topRight.x * srcW
        val trY = safeQuad.topRight.y * srcH
        val brX = safeQuad.bottomRight.x * srcW
        val brY = safeQuad.bottomRight.y * srcH
        val blX = safeQuad.bottomLeft.x * srcW
        val blY = safeQuad.bottomLeft.y * srcH

        val topWidth = hypot(trX - tlX, trY - tlY)
        val bottomWidth = hypot(brX - blX, brY - blY)
        val leftHeight = hypot(blX - tlX, blY - tlY)
        val rightHeight = hypot(brX - trX, brY - trY)

        var outW = max(topWidth, bottomWidth).roundToInt().coerceAtLeast(64)
        var outH = max(leftHeight, rightHeight).roundToInt().coerceAtLeast(64)

        val maxSide = max(outW, outH)
        if (maxSide > MAX_OUTPUT_DIMENSION) {
            val scale = MAX_OUTPUT_DIMENSION.toFloat() / maxSide.toFloat()
            outW = max(64, (outW * scale).roundToInt())
            outH = max(64, (outH * scale).roundToInt())
        }

        val srcPts = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPts = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat()
        )

        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val matrix = Matrix()
        val mapped = matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (mapped) {
            canvas.drawBitmap(source, matrix, paint)
        } else {
            // Safe bounding-box crop fallback if degenerate quad
            val cropL = min(tlX, blX).roundToInt().coerceIn(0, source.width - 1)
            val cropT = min(tlY, trY).roundToInt().coerceIn(0, source.height - 1)
            val cropR = max(trX, brX).roundToInt().coerceIn(cropL + 1, source.width)
            val cropB = max(blY, brY).roundToInt().coerceIn(cropT + 1, source.height)
            val sub = Bitmap.createBitmap(source, cropL, cropT, cropR - cropL, cropB - cropT)
            val scaled = Bitmap.createScaledBitmap(sub, outW, outH, true)
            canvas.drawBitmap(scaled, 0f, 0f, paint)
            if (scaled !== sub) scaled.recycle()
            if (sub !== source) sub.recycle()
        }

        return rotateBitmap(output, rotationDegrees)
    }

    fun rotateBitmap(source: Bitmap, rotationDegrees: Int): Bitmap {
        val norm = ((rotationDegrees % 360) + 360) % 360
        if (norm == 0) return source
        val matrix = Matrix().apply { postRotate(norm.toFloat()) }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated !== source) source.recycle()
        return rotated
    }

    /**
     * Splits a captured 2-page open book spread into separate Left and Right page bitmaps
     * around [spineXNormalized], with slight gutter overlap trimming.
     */
    fun splitBookSpread(
        spread: Bitmap,
        spineXNormalized: Float = 0.5f
    ): Pair<Bitmap, Bitmap> {
        val w = spread.width
        val h = spread.height
        val spineX = (w * spineXNormalized.coerceIn(0.38f, 0.62f)).roundToInt().coerceIn(8, w - 8)
        val leftPage = Bitmap.createBitmap(spread, 0, 0, spineX, h)
        val rightPage = Bitmap.createBitmap(spread, spineX, 0, w - spineX, h)
        return Pair(leftPage, rightPage)
    }

    /**
     * Curved book-page flattening & spine shadow correction:
     * 1. Cylindrical horizontal unstretching near the inner binding edge (where pages curve away).
     * 2. Gentle vertical arc baseline flattening near the spine gutter.
     * 3. Illumination boost along the inner gutter shadow so text near the spine is bright & legible.
     */
    fun dewarpCurvedBookPage(
        source: Bitmap,
        isLeftPage: Boolean = true
    ): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 16 || h < 16) return source.copy(Bitmap.Config.ARGB_8888, false)

        val srcPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)
        val dstPixels = IntArray(w * h)

        val maxVerticalCurvePx = h * 0.026f

        for (y in 0 until h) {
            val yNorm = y.toFloat() / max(1, h - 1).toFloat() // 0..1
            // Center of page bows less; top & bottom curve slightly toward spine
            val verticalEnvelope = sin(yNorm * PI).toFloat()

            for (x in 0 until w) {
                val xNorm = x.toFloat() / max(1, w - 1).toFloat()
                // Distance from the spine edge: 0 at spine, 1 at outer page margin
                val distFromSpine = if (isLeftPage) (1f - xNorm) else xNorm

                // Cylindrical horizontal remapping: expand compressed pixels close to the spine
                val curvedDist = if (distFromSpine < 0.35f) {
                    val u = distFromSpine / 0.35f
                    (u.pow(1.16f)) * 0.35f
                } else {
                    distFromSpine
                }
                val srcXNorm = if (isLeftPage) (1f - curvedDist) else curvedDist

                // Vertical baseline curve correction peaking near the spine
                val spineWeight = (1f - (distFromSpine / 0.40f).coerceIn(0f, 1f)).pow(1.6f)
                val verticalShift = spineWeight * (0.5f - verticalEnvelope) * maxVerticalCurvePx
                val srcX = (srcXNorm * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val srcY = (y + verticalShift).roundToInt().coerceIn(0, h - 1)

                val px = srcPixels[srcY * w + srcX]

                // Lift book-gutter spine shadow smoothly within inner 22% of page width
                val shadowLift = if (distFromSpine < 0.22f) {
                    val s = 1f - (distFromSpine / 0.22f)
                    1f + 0.22f * s * s
                } else {
                    1f
                }

                if (shadowLift > 1.001f) {
                    val r = (((px shr 16) and 0xFF) * shadowLift).roundToInt().coerceIn(0, 255)
                    val g = (((px shr 8) and 0xFF) * shadowLift).roundToInt().coerceIn(0, 255)
                    val b = ((px and 0xFF) * shadowLift).roundToInt().coerceIn(0, 255)
                    dstPixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    dstPixels[y * w + x] = px
                }
            }
        }

        return Bitmap.createBitmap(dstPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Applies Google-Drive-Scan-style document enhancement filters.
     */
    fun applyScanFilter(
        source: Bitmap,
        filterMode: ScanFilterMode
    ): Bitmap {
        if (filterMode == ScanFilterMode.ORIGINAL) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            luma[i] = (r * 77 + g * 150 + b * 29) shr 8
        }

        // Fast O(W*H) integral image for local illumination & adaptive threshold estimation
        val integral = buildIntegralImage(luma, w, h)
        val windowRadius = max(12, min(w, h) / 14)

        val out = IntArray(w * h)
        when (filterMode) {
            ScanFilterMode.SHADOW_REMOVAL -> {
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val idx = y * w + x
                        val bg = max(48, localMean(integral, w, h, x, y, windowRadius))
                        val gain = (244f / bg.toFloat()).coerceIn(0.88f, 2.35f)
                        val p = pixels[idx]
                        val r = (((p shr 16) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                        val g = (((p shr 8) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                        val b = ((p and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                        out[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            ScanFilterMode.AUTO_ENHANCE -> {
                // Step 1: shadow removal + crisp white-paper normalization + subtle contrast boost
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val idx = y * w + x
                        val bg = max(48, localMean(integral, w, h, x, y, windowRadius))
                        val gain = (248f / bg.toFloat()).coerceIn(0.90f, 2.45f)
                        val p = pixels[idx]
                        fun enhanceChannel(c: Int): Int {
                            val norm = (c * gain).coerceIn(0f, 255f)
                            // Mild S-curve contrast around mid-high paper tones so ink darkens & paper whitens
                            val stretched = ((norm - 24f) * 1.16f).coerceIn(0f, 255f)
                            return if (stretched > 232f) 252 else stretched.roundToInt()
                        }
                        val r = enhanceChannel((p shr 16) and 0xFF)
                        val g = enhanceChannel((p shr 8) and 0xFF)
                        val b = enhanceChannel(p and 0xFF)
                        out[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            ScanFilterMode.GRAYSCALE -> {
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val idx = y * w + x
                        val bg = max(48, localMean(integral, w, h, x, y, windowRadius))
                        val norm = (luma[idx] * 246f / bg.toFloat()).coerceIn(0f, 255f)
                        val v = ((norm - 18f) * 1.12f).roundToInt().coerceIn(0, 255)
                        out[idx] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    }
                }
            }

            ScanFilterMode.BLACK_AND_WHITE -> {
                // Adaptive local Bradley/Sauvola threshold: crisp black text on pure white paper
                val bwRadius = max(10, min(w, h) / 20)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val idx = y * w + x
                        val localAvg = localMean(integral, w, h, x, y, bwRadius)
                        val threshold = (localAvg * 0.86f).toInt()
                        val v = if (luma[idx] < threshold && luma[idx] < 210) 18 else 255
                        out[idx] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    }
                }
            }

            ScanFilterMode.ORIGINAL -> Unit
        }

        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun buildIntegralImage(luma: IntArray, w: Int, h: Int): LongArray {
        val stride = w + 1
        val integral = LongArray(stride * (h + 1))
        for (y in 1..h) {
            var rowSum = 0L
            val srcRow = (y - 1) * w
            val dstRow = y * stride
            val prevRow = (y - 1) * stride
            for (x in 1..w) {
                rowSum += luma[srcRow + (x - 1)]
                integral[dstRow + x] = integral[prevRow + x] + rowSum
            }
        }
        return integral
    }

    private fun localMean(
        integral: LongArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radius: Int
    ): Int {
        val stride = w + 1
        val x0 = max(0, cx - radius)
        val y0 = max(0, cy - radius)
        val x1 = min(w - 1, cx + radius)
        val y1 = min(h - 1, cy + radius)
        val area = (x1 - x0 + 1) * (y1 - y0 + 1)
        val sum = integral[(y1 + 1) * stride + (x1 + 1)] -
            integral[y0 * stride + (x1 + 1)] -
            integral[(y1 + 1) * stride + x0] +
            integral[y0 * stride + x0]
        return (sum / max(1, area)).toInt()
    }
}
