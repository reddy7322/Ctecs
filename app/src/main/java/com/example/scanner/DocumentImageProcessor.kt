package com.example.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * High-resolution, offline-first document & book image processing pipeline:
 * - True 4-point projective perspective correction with foreshortening-aware aspect ratio
 * - High-resolution output up to 2480px (A4 300-DPI class) without quality loss
 * - 90°/180°/270° lossless rotation
 * - 2-page book spread splitting with gutter protection
 * - Bilinear cylindrical curved-book dewarping + adaptive spine shadow normalization
 * - Upper-envelope illumination/shadow removal (zero halos around bold text), unwanted dark border
 *   cleanup, edge-aware unsharp-mask text sharpening, grayscale, and Sauvola adaptive B&W
 * - Fast bitmap quality assessment (sharpness, lighting, glare, shadow uniformity)
 */
object DocumentImageProcessor {

    private const val MAX_OUTPUT_DIMENSION = 2480

    fun processPage(
        source: Bitmap,
        cropQuad: DocumentQuad,
        rotationDegrees: Int = 0,
        filterMode: ScanFilterMode = ScanFilterMode.AUTO_ENHANCE,
        bookDewarpEnabled: Boolean = false,
        isLeftBookPage: Boolean = true,
        maxOutputDimension: Int = MAX_OUTPUT_DIMENSION
    ): Bitmap {
        val warped = applyPerspectiveCrop(source, cropQuad, rotationDegrees, maxOutputDimension)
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
     * correcting trapezoidal foreshortening and preserving natural high-resolution detail.
     */
    fun applyPerspectiveCrop(
        source: Bitmap,
        quad: DocumentQuad,
        rotationDegrees: Int = 0,
        maxOutputDimension: Int = MAX_OUTPUT_DIMENSION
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

        // Compensate for perspective foreshortening: when top vs bottom width differs sharply,
        // the true height along the viewing axis is foreshortened and needs mild elongation.
        val widthRatio = max(topWidth, bottomWidth) / max(1f, min(topWidth, bottomWidth))
        val heightRatio = max(leftHeight, rightHeight) / max(1f, min(leftHeight, rightHeight))
        val verticalForeshortenBoost = (1f + (widthRatio - 1f).coerceIn(0f, 0.55f) * 0.25f)
        val horizontalForeshortenBoost = (1f + (heightRatio - 1f).coerceIn(0f, 0.55f) * 0.25f)

        var outW = (max(topWidth, bottomWidth) * horizontalForeshortenBoost).roundToInt().coerceAtLeast(64)
        var outH = (max(leftHeight, rightHeight) * verticalForeshortenBoost).roundToInt().coerceAtLeast(64)

        val maxSide = max(outW, outH)
        val cap = maxOutputDimension.coerceIn(512, 3200)
        if (maxSide > cap) {
            val scale = cap.toFloat() / maxSide.toFloat()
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
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        if (mapped) {
            canvas.drawBitmap(source, matrix, paint)
        } else {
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
     * around [spineXNormalized].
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
     * Curved book-page flattening & adaptive spine shadow correction:
     * 1. Cylindrical horizontal unstretching near the inner binding edge.
     * 2. Smooth vertical baseline arch flattening near the gutter.
     * 3. Bilinear sub-pixel resampling so text curves stay crisp with zero jagged aliasing.
     * 4. Adaptive spine-shadow illumination normalization measured from the page's own gutter drop.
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

        // Measure actual gutter shadow drop vs middle-of-page paper luminance so shadow lift is adaptive
        val midPaperLuma = sampleColumnPercentileLuma(srcPixels, w, h, w / 2)
        val spineColX = if (isLeftPage) max(0, w - max(2, w / 30)) else min(w - 1, max(2, w / 30))
        val spineLuma = sampleColumnPercentileLuma(srcPixels, w, h, spineColX)
        val measuredShadowBoost = ((midPaperLuma / max(52f, spineLuma)) - 1f).coerceIn(0.06f, 0.42f)

        val maxVerticalCurvePx = h * 0.028f

        for (y in 0 until h) {
            val yNorm = y.toFloat() / max(1, h - 1).toFloat()
            val verticalEnvelope = sin(yNorm * PI).toFloat()

            for (x in 0 until w) {
                val xNorm = x.toFloat() / max(1, w - 1).toFloat()
                // Distance from the spine edge: 0 at spine, 1 at outer page margin
                val distFromSpine = if (isLeftPage) (1f - xNorm) else xNorm

                // Cylindrical horizontal remapping: expand compressed pixels close to the spine
                val curvedDist = if (distFromSpine < 0.36f) {
                    val u = distFromSpine / 0.36f
                    (u.pow(1.18f)) * 0.36f
                } else {
                    distFromSpine
                }
                val srcXNorm = if (isLeftPage) (1f - curvedDist) else curvedDist

                // Vertical baseline curve correction peaking smoothly near the spine
                val spineWeight = (1f - (distFromSpine / 0.42f).coerceIn(0f, 1f)).pow(1.55f)
                val verticalShift = spineWeight * (0.5f - verticalEnvelope) * maxVerticalCurvePx
                val srcXf = (srcXNorm * (w - 1)).coerceIn(0f, (w - 1).toFloat())
                val srcYf = (y + verticalShift).coerceIn(0f, (h - 1).toFloat())

                val px = sampleBilinear(srcPixels, w, h, srcXf, srcYf)

                // Smoothly normalize book-gutter shadow across inner 26% of page width
                val shadowLift = if (distFromSpine < 0.26f) {
                    val s = 1f - (distFromSpine / 0.26f)
                    1f + measuredShadowBoost * s * s
                } else {
                    1f
                }

                if (shadowLift > 1.002f) {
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
     * Applies high-accuracy document enhancement filters:
     * - Upper-envelope local paper illumination estimation (removes uneven shadows without dark halos)
     * - Unwanted dark outer border cleanup
     * - Edge-aware Unsharp Mask sharpening for crisp text readability
     * - Sauvola adaptive local binarization + speckle denoising for B&W scans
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

        val out = IntArray(w * h)
        when (filterMode) {
            ScanFilterMode.SHADOW_REMOVAL -> {
                val bgSurface = estimatePaperIlluminationSurface(luma, w, h)
                for (i in pixels.indices) {
                    val bg = max(56, bgSurface[i])
                    val gain = (246f / bg.toFloat()).coerceIn(0.90f, 2.55f)
                    val p = pixels[i]
                    val r = (((p shr 16) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val g = (((p shr 8) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    val b = ((p and 0xFF) * gain).roundToInt().coerceIn(0, 255)
                    // Clean faint background paper noise near white
                    out[i] = if (r > 236 && g > 236 && b > 236) {
                        (0xFF shl 24) or (252 shl 16) or (252 shl 8) or 252
                    } else {
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                cleanResidualDarkBorders(out, w, h)
            }

            ScanFilterMode.AUTO_ENHANCE -> {
                val bgSurface = estimatePaperIlluminationSurface(luma, w, h)
                val normalized = IntArray(w * h)
                for (i in pixels.indices) {
                    val bg = max(56, bgSurface[i])
                    val gain = (250f / bg.toFloat()).coerceIn(0.92f, 2.65f)
                    val p = pixels[i]
                    fun enhanceChannel(c: Int): Int {
                        val norm = (c * gain).coerceIn(0f, 255f)
                        val stretched = ((norm - 22f) * 1.18f).coerceIn(0f, 255f)
                        return if (stretched > 232f) 253 else stretched.roundToInt()
                    }
                    val r = enhanceChannel((p shr 16) and 0xFF)
                    val g = enhanceChannel((p shr 8) and 0xFF)
                    val b = enhanceChannel(p and 0xFF)
                    normalized[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                // Edge-aware unsharp mask boosts printed text sharpness without adding background grain
                applyEdgeAwareSharpen(normalized, out, w, h, amount = 0.55f, edgeThreshold = 10)
                cleanResidualDarkBorders(out, w, h)
            }

            ScanFilterMode.GRAYSCALE -> {
                val bgSurface = estimatePaperIlluminationSurface(luma, w, h)
                val normGray = IntArray(w * h)
                for (i in pixels.indices) {
                    val bg = max(56, bgSurface[i])
                    val norm = (luma[i] * 248f / bg.toFloat()).coerceIn(0f, 255f)
                    val v = ((norm - 18f) * 1.15f).roundToInt().coerceIn(0, 255)
                    val cleaned = if (v > 235) 252 else v
                    normGray[i] = (0xFF shl 24) or (cleaned shl 16) or (cleaned shl 8) or cleaned
                }
                applyEdgeAwareSharpen(normGray, out, w, h, amount = 0.45f, edgeThreshold = 10)
                cleanResidualDarkBorders(out, w, h)
            }

            ScanFilterMode.BLACK_AND_WHITE -> {
                // Sauvola adaptive local thresholding (integral sum + integral sum-of-squares)
                val integral = buildIntegralImage(luma, w, h)
                val integralSq = buildSquaredIntegralImage(luma, w, h)
                val bwRadius = max(10, min(w, h) / 22)
                val sauvolaK = 0.22f
                val binary = BooleanArray(w * h)

                for (y in 0 until h) {
                    val rowOff = y * w
                    for (x in 0 until w) {
                        val idx = rowOff + x
                        val (mean, std) = localMeanAndStd(integral, integralSq, w, h, x, y, bwRadius)
                        val threshold = mean * (1f + sauvolaK * ((std / 128f) - 1f))
                        val isInk = luma[idx] < threshold && luma[idx] < (mean - 9f) && luma[idx] < 215
                        binary[idx] = isInk
                    }
                }
                // Remove isolated 1-pixel speckles while preserving crisp thin letter strokes
                for (y in 0 until h) {
                    val rowOff = y * w
                    for (x in 0 until w) {
                        val idx = rowOff + x
                        val isInk = if (binary[idx] && x > 0 && x < w - 1 && y > 0 && y < h - 1) {
                            binary[idx - 1] || binary[idx + 1] || binary[idx - w] || binary[idx + w]
                        } else {
                            binary[idx]
                        }
                        val v = if (isInk) 16 else 255
                        out[idx] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    }
                }
                cleanResidualDarkBorders(out, w, h)
            }

            ScanFilterMode.ORIGINAL -> Unit
        }

        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Evaluates visual scan quality (focus sharpness, illumination, glare, shadow uniformity, grade)
     * on any captured or processed bitmap.
     */
    fun assessBitmapQuality(
        bitmap: Bitmap,
        cropQuad: DocumentQuad = DocumentQuad.FULL_FRAME
    ): ScanQualityMetrics {
        val srcW = bitmap.width
        val srcH = bitmap.height
        if (srcW < 16 || srcH < 16) return ScanQualityMetrics()
        val maxDim = 192
        val scale = min(1f, maxDim.toFloat() / max(srcW, srcH).toFloat())
        val w = max(24, (srcW * scale).roundToInt())
        val h = max(24, (srcH * scale).roundToInt())
        val scaled = if (w == srcW && h == srcH) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        val luma = IntArray(w * h)
        for (i in px.indices) {
            val p = px[i]
            luma[i] = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }
        return DocumentEdgeDetector.evaluateLumaQuality(
            rawLuma = luma,
            w = w,
            h = h,
            quad = cropQuad,
            isDetected = true
        )
    }

    // =========================================================================
    // Illumination Surface, Sharpening, Bilinear Sampling & Border Cleanup
    // =========================================================================

    /**
     * Estimates the smooth paper-white illumination surface using a coarse tile upper-envelope
     * (85th-percentile paper luminance per block) bilinearly upsampled to full resolution.
     * Unlike a plain box mean, this is immune to bold dark text blocks -> zero dark halos!
     */
    private fun estimatePaperIlluminationSurface(luma: IntArray, w: Int, h: Int): IntArray {
        val gridCols = 16
        val gridRows = max(10, (gridCols * h) / max(1, w)).coerceAtMost(24)
        val cellW = max(1f, w.toFloat() / gridCols)
        val cellH = max(1f, h.toFloat() / gridRows)

        val grid = FloatArray(gridCols * gridRows)
        val hist = IntArray(256)

        for (gy in 0 until gridRows) {
            val y0 = (gy * cellH).toInt().coerceIn(0, h - 1)
            val y1 = min(h, ((gy + 1) * cellH).roundToInt()).coerceAtLeast(y0 + 1)
            for (gx in 0 until gridCols) {
                val x0 = (gx * cellW).toInt().coerceIn(0, w - 1)
                val x1 = min(w, ((gx + 1) * cellW).roundToInt()).coerceAtLeast(x0 + 1)
                hist.fill(0)
                var cnt = 0
                val stepY = max(1, (y1 - y0) / 14)
                val stepX = max(1, (x1 - x0) / 14)
                var y = y0
                while (y < y1) {
                    val rowOff = y * w
                    var x = x0
                    while (x < x1) {
                        hist[luma[rowOff + x].coerceIn(0, 255)]++
                        cnt++
                        x += stepX
                    }
                    y += stepY
                }
                // 85th percentile captures bright paper background while ignoring dark ink text
                val target = (cnt * 0.85f).toInt().coerceIn(0, max(0, cnt - 1))
                var acc = 0
                var p85 = 200
                for (b in 0..255) {
                    acc += hist[b]
                    if (acc > target) {
                        p85 = b
                        break
                    }
                }
                grid[gy * gridCols + gx] = p85.toFloat()
            }
        }

        // Smooth the coarse illumination grid (3x3 box pass) so shadow transitions have no block seams
        val smoothGrid = FloatArray(gridCols * gridRows)
        for (gy in 0 until gridRows) {
            for (gx in 0 until gridCols) {
                var sum = 0f
                var cnt = 0
                for (dy in -1..1) {
                    val ny = (gy + dy).coerceIn(0, gridRows - 1)
                    for (dx in -1..1) {
                        val nx = (gx + dx).coerceIn(0, gridCols - 1)
                        sum += grid[ny * gridCols + nx]
                        cnt++
                    }
                }
                smoothGrid[gy * gridCols + gx] = sum / cnt
            }
        }

        // Bilinearly interpolate coarse surface to full pixel resolution
        val surface = IntArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) / cellH - 0.5f).coerceIn(0f, (gridRows - 1).toFloat())
            val gy0 = floor(fy).toInt()
            val gy1 = min(gridRows - 1, gy0 + 1)
            val ty = fy - gy0
            val rowOff = y * w
            val gRow0 = gy0 * gridCols
            val gRow1 = gy1 * gridCols

            for (x in 0 until w) {
                val fx = ((x + 0.5f) / cellW - 0.5f).coerceIn(0f, (gridCols - 1).toFloat())
                val gx0 = floor(fx).toInt()
                val gx1 = min(gridCols - 1, gx0 + 1)
                val tx = fx - gx0

                val v00 = smoothGrid[gRow0 + gx0]
                val v10 = smoothGrid[gRow0 + gx1]
                val v01 = smoothGrid[gRow1 + gx0]
                val v11 = smoothGrid[gRow1 + gx1]
                val top = v00 + (v10 - v00) * tx
                val bot = v01 + (v11 - v01) * tx
                surface[rowOff + x] = (top + (bot - top) * ty).roundToInt().coerceIn(48, 255)
            }
        }
        return surface
    }

    /**
     * Edge-aware 3x3 Unsharp Mask: sharpens character strokes where local contrast exceeds
     * [edgeThreshold] while keeping clean white paper backgrounds completely noise-free.
     */
    private fun applyEdgeAwareSharpen(
        src: IntArray,
        dst: IntArray,
        w: Int,
        h: Int,
        amount: Float,
        edgeThreshold: Int
    ) {
        if (w < 3 || h < 3) {
            src.copyInto(dst)
            return
        }
        // Copy border rows directly
        for (x in 0 until w) {
            dst[x] = src[x]
            dst[(h - 1) * w + x] = src[(h - 1) * w + x]
        }
        for (y in 1 until h - 1) {
            val rowOff = y * w
            dst[rowOff] = src[rowOff]
            dst[rowOff + w - 1] = src[rowOff + w - 1]
            for (x in 1 until w - 1) {
                val idx = rowOff + x
                val c = src[idx]
                val t = src[idx - w]
                val b = src[idx + w]
                val l = src[idx - 1]
                val r = src[idx + 1]

                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF

                val avgR = (((t shr 16) and 0xFF) + ((b shr 16) and 0xFF) + ((l shr 16) and 0xFF) + ((r shr 16) and 0xFF)) shr 2
                val avgG = (((t shr 8) and 0xFF) + ((b shr 8) and 0xFF) + ((l shr 8) and 0xFF) + ((r shr 8) and 0xFF)) shr 2
                val avgB = ((t and 0xFF) + (b and 0xFF) + (l and 0xFF) + (r and 0xFF)) shr 2

                val dr = cr - avgR
                val dg = cg - avgG
                val db = cb - avgB
                if (abs(dr) >= edgeThreshold || abs(dg) >= edgeThreshold || abs(db) >= edgeThreshold) {
                    val nr = (cr + dr * amount).roundToInt().coerceIn(0, 255)
                    val ng = (cg + dg * amount).roundToInt().coerceIn(0, 255)
                    val nb = (cb + db * amount).roundToInt().coerceIn(0, 255)
                    dst[idx] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                } else {
                    dst[idx] = c
                }
            }
        }
    }

    /**
     * Neutralizes tiny unwanted dark desk slivers (<= 1.2% of page side) that can appear along
     * the very edge of a perspective-warped scan.
     */
    private fun cleanResidualDarkBorders(pixels: IntArray, w: Int, h: Int) {
        val maxStripX = min(8, (w * 0.012f).toInt())
        val maxStripY = min(8, (h * 0.012f).toInt())
        if (maxStripX <= 0 && maxStripY <= 0) return

        val paperWhite = (0xFF shl 24) or (252 shl 16) or (252 shl 8) or 252

        fun rowDarkRatio(y: Int): Float {
            var dark = 0
            val rowOff = y * w
            for (x in 0 until w) {
                val p = pixels[rowOff + x]
                val lum = (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3
                if (lum < 110) dark++
            }
            return dark.toFloat() / max(1, w)
        }

        fun colDarkRatio(x: Int): Float {
            var dark = 0
            for (y in 0 until h) {
                val p = pixels[y * w + x]
                val lum = (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3
                if (lum < 110) dark++
            }
            return dark.toFloat() / max(1, h)
        }

        for (y in 0 until maxStripY) {
            if (rowDarkRatio(y) > 0.65f) {
                val rowOff = y * w
                for (x in 0 until w) pixels[rowOff + x] = paperWhite
            } else break
        }
        for (y in h - 1 downTo max(0, h - maxStripY)) {
            if (rowDarkRatio(y) > 0.65f) {
                val rowOff = y * w
                for (x in 0 until w) pixels[rowOff + x] = paperWhite
            } else break
        }
        for (x in 0 until maxStripX) {
            if (colDarkRatio(x) > 0.65f) {
                for (y in 0 until h) pixels[y * w + x] = paperWhite
            } else break
        }
        for (x in w - 1 downTo max(0, w - maxStripX)) {
            if (colDarkRatio(x) > 0.65f) {
                for (y in 0 until h) pixels[y * w + x] = paperWhite
            } else break
        }
    }

    private fun sampleBilinear(pixels: IntArray, w: Int, h: Int, xf: Float, yf: Float): Int {
        val x0 = floor(xf).toInt().coerceIn(0, w - 1)
        val y0 = floor(yf).toInt().coerceIn(0, h - 1)
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val tx = xf - x0
        val ty = yf - y0

        val p00 = pixels[y0 * w + x0]
        val p10 = pixels[y0 * w + x1]
        val p01 = pixels[y1 * w + x0]
        val p11 = pixels[y1 * w + x1]

        fun blend(shift: Int): Int {
            val c00 = (p00 shr shift) and 0xFF
            val c10 = (p10 shr shift) and 0xFF
            val c01 = (p01 shr shift) and 0xFF
            val c11 = (p11 shr shift) and 0xFF
            val top = c00 + (c10 - c00) * tx
            val bot = c01 + (c11 - c01) * tx
            return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
        }

        val r = blend(16)
        val g = blend(8)
        val b = blend(0)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sampleColumnPercentileLuma(pixels: IntArray, w: Int, h: Int, colX: Int): Float {
        val cx = colX.coerceIn(0, w - 1)
        val samples = IntArray(min(h, 64))
        val step = max(1, h / samples.size)
        var n = 0
        var y = 0
        while (y < h && n < samples.size) {
            val p = pixels[y * w + cx]
            samples[n++] = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
            y += step
        }
        if (n == 0) return 200f
        samples.sort(0, n)
        return samples[(n * 0.75f).toInt().coerceIn(0, n - 1)].toFloat()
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

    private fun buildSquaredIntegralImage(luma: IntArray, w: Int, h: Int): LongArray {
        val stride = w + 1
        val integralSq = LongArray(stride * (h + 1))
        for (y in 1..h) {
            var rowSum = 0L
            val srcRow = (y - 1) * w
            val dstRow = y * stride
            val prevRow = (y - 1) * stride
            for (x in 1..w) {
                val v = luma[srcRow + (x - 1)].toLong()
                rowSum += v * v
                integralSq[dstRow + x] = integralSq[prevRow + x] + rowSum
            }
        }
        return integralSq
    }

    private fun localMeanAndStd(
        integral: LongArray,
        integralSq: LongArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radius: Int
    ): Pair<Float, Float> {
        val stride = w + 1
        val x0 = max(0, cx - radius)
        val y0 = max(0, cy - radius)
        val x1 = min(w - 1, cx + radius)
        val y1 = min(h - 1, cy + radius)
        val area = max(1, (x1 - x0 + 1) * (y1 - y0 + 1)).toFloat()
        val sum = integral[(y1 + 1) * stride + (x1 + 1)] -
            integral[y0 * stride + (x1 + 1)] -
            integral[(y1 + 1) * stride + x0] +
            integral[y0 * stride + x0]
        val sumSq = integralSq[(y1 + 1) * stride + (x1 + 1)] -
            integralSq[y0 * stride + (x1 + 1)] -
            integralSq[(y1 + 1) * stride + x0] +
            integralSq[y0 * stride + x0]
        val mean = sum.toFloat() / area
        val variance = max(0f, (sumSq.toFloat() / area) - mean * mean)
        return Pair(mean, sqrt(variance))
    }
}
