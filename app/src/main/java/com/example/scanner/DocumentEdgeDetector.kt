package com.example.scanner

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-accuracy real-time automatic document, receipt, and book-spread boundary detector.
 *
 * Upgraded pipeline:
 * 1. Fast 3x3 Gaussian smoothing to resist low-light noise and textured desk backgrounds.
 * 2. Illumination-invariant adaptive foreground + Sobel gradient segmentation (handles uneven
 *    shadows, low light, glare spots, and low-contrast backgrounds).
 * 3. Largest central connected-component extraction to reject background desk clutter and glare.
 * 4. Monotone-chain Convex Hull + greedy area-preserving 4-vertex quadrilateral fitting so
 *    heavily tilted or rotated documents get accurate corners without clipping page edges.
 * 5. Single-pass focus sharpness (Laplacian variance), glare, lighting, clipping, tilt, and
 *    perceptual frame-signature evaluation for smart auto-capture gating.
 */
object DocumentEdgeDetector {

    private const val ANALYSIS_MAX_DIM = 192

    fun detectFromBitmap(
        bitmap: Bitmap,
        mode: ScanMode = ScanMode.DOCUMENT
    ): DocumentEdgeDetectionResult {
        val srcW = bitmap.width
        val srcH = bitmap.height
        if (srcW < 16 || srcH < 16) {
            return fallbackResult(mode)
        }
        val scale = ANALYSIS_MAX_DIM.toFloat() / max(srcW, srcH).toFloat()
        val w = max(24, (srcW * scale).toInt())
        val h = max(24, (srcH * scale).toInt())
        val scaled = if (w == srcW && h == srcH) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            luma[i] = (r * 77 + g * 150 + b * 29) shr 8
        }
        return detectFromLuma(luma, w, h, mode)
    }

    fun detectFromImageProxy(
        imageProxy: ImageProxy,
        mode: ScanMode = ScanMode.DOCUMENT
    ): DocumentEdgeDetectionResult {
        val plane = imageProxy.planes.firstOrNull() ?: return fallbackResult(mode)
        val srcW = imageProxy.width
        val srcH = imageProxy.height
        if (srcW < 16 || srcH < 16) return fallbackResult(mode)

        val rotation = imageProxy.imageInfo.rotationDegrees
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        val step = max(1, max(srcW, srcH) / ANALYSIS_MAX_DIM)
        val sampledW = max(16, srcW / step)
        val sampledH = max(16, srcH / step)
        val rawLuma = IntArray(sampledW * sampledH)

        for (y in 0 until sampledH) {
            val sy = min(srcH - 1, y * step)
            val rowOffset = sy * rowStride
            for (x in 0 until sampledW) {
                val sx = min(srcW - 1, x * step)
                val idx = rowOffset + sx * pixelStride
                rawLuma[y * sampledW + x] = if (idx in 0 until buffer.limit()) {
                    buffer.get(idx).toInt() and 0xFF
                } else {
                    128
                }
            }
        }

        val (rotLuma, outW, outH) = rotateLuma(rawLuma, sampledW, sampledH, rotation)
        return detectFromLuma(rotLuma, outW, outH, mode)
    }

    internal fun detectFromLuma(
        luma: IntArray,
        w: Int,
        h: Int,
        mode: ScanMode
    ): DocumentEdgeDetectionResult {
        if (w < 16 || h < 16 || luma.size < w * h) return fallbackResult(mode)

        // 1. 3x3 Gaussian blur to denoise low-light sensor grain and desk texture
        val smooth = gaussianBlur3x3(luma, w, h)

        // 2. Estimate border (desk/background) luminance vs central page luminance using robust percentiles
        val marginX = max(2, w / 16)
        val marginY = max(2, h / 16)
        val borderHist = IntArray(256)
        var borderCount = 0
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                if (x < marginX || x >= w - marginX || y < marginY || y >= h - marginY) {
                    borderHist[smooth[rowOff + x].coerceIn(0, 255)]++
                    borderCount++
                }
            }
        }
        val borderMedian = histogramPercentile(borderHist, borderCount, 0.50f)

        val centerHist = IntArray(256)
        var centerCount = 0
        for (y in (h / 4) until (3 * h / 4)) {
            val rowOff = y * w
            for (x in (w / 4) until (3 * w / 4)) {
                centerHist[smooth[rowOff + x].coerceIn(0, 255)]++
                centerCount++
            }
        }
        // Use 65th percentile for center so printed black text inside the document doesn't pull down paper brightness
        val centerPaperLuma = histogramPercentile(centerHist, centerCount, 0.65f)
        val centerLowLuma = histogramPercentile(centerHist, centerCount, 0.35f)
        val brightSpread = centerPaperLuma - borderMedian
        val darkSpread = borderMedian - centerLowLuma
        val brightPageOnDarkBg = brightSpread >= darkSpread
        val contrastSpread = max(abs(brightSpread), abs(darkSpread))

        // 3. Sobel edge magnitude map (on smoothed luma)
        val grad = IntArray(w * h)
        var maxGrad = 1
        var gradSum = 0L
        for (y in 1 until h - 1) {
            val prevRow = (y - 1) * w
            val curRow = y * w
            val nextRow = (y + 1) * w
            for (x in 1 until w - 1) {
                val tl = smooth[prevRow + x - 1]
                val tc = smooth[prevRow + x]
                val tr = smooth[prevRow + x + 1]
                val ml = smooth[curRow + x - 1]
                val mr = smooth[curRow + x + 1]
                val bl = smooth[nextRow + x - 1]
                val bc = smooth[nextRow + x]
                val br = smooth[nextRow + x + 1]
                val gx = -tl + tr - 2 * ml + 2 * mr - bl + br
                val gy = -tl - 2 * tc - tr + bl + 2 * bc + br
                val mag = min(255, (abs(gx) + abs(gy)) / 4)
                grad[curRow + x] = mag
                if (mag > maxGrad) maxGrad = mag
                gradSum += mag
            }
        }
        val meanGrad = (gradSum / max(1, (w - 2) * (h - 2))).toInt()
        val edgeThreshold = max(18, min(95, meanGrad * 2 + 10))

        // 4. Illumination-resilient paper foreground mask (tolerates shadows & uneven lighting)
        val useForegroundMask = contrastSpread >= 16
        val mask = BooleanArray(w * h)

        if (useForegroundMask) {
            // Compute coarse local background reference via integral image so shadowed page corners stay inside mask
            val integral = buildIntegral(smooth, w, h)
            val localR = max(8, min(w, h) / 4)
            // Global adaptive threshold lowered slightly to include shadowed paper regions without leaking into dark desk
            val globalThresh = if (brightPageOnDarkBg) {
                borderMedian + (contrastSpread * 0.34f).toInt()
            } else {
                borderMedian - (contrastSpread * 0.34f).toInt()
            }
            val strictDeskGuard = if (brightPageOnDarkBg) {
                borderMedian + max(8, (contrastSpread * 0.18f).toInt())
            } else {
                borderMedian - max(8, (contrastSpread * 0.18f).toInt())
            }

            for (y in 1 until h - 1) {
                val rowOff = y * w
                for (x in 1 until w - 1) {
                    val idx = rowOff + x
                    val v = smooth[idx]
                    val localAvg = localMean(integral, w, h, x, y, localR)
                    val isPaper = if (brightPageOnDarkBg) {
                        v >= globalThresh || (v >= strictDeskGuard && v >= localAvg + 6)
                    } else {
                        v <= globalThresh || (v <= strictDeskGuard && v <= localAvg - 6)
                    }
                    mask[idx] = isPaper
                }
            }
            // Morphological closing/despeckling (3x3 majority filter fills printed text holes & removes desk glare specks)
            morphCleanMask(mask, w, h)
        }

        // 5. Extract dominant central connected component (eliminates background clutter & desk corners)
        val boundaryPoints = mutableListOf<IntPoint>()
        var supportPoints = 0
        if (useForegroundMask) {
            val comp = extractDominantCentralComponent(mask, w, h)
            supportPoints = comp.pixelCount
            boundaryPoints.addAll(comp.boundaryPoints)
        }

        // Fallback to strong Sobel edge hull when paper-vs-background luminance contrast is low
        val usedEdgeFallback = boundaryPoints.size < 12 || supportPoints < (w * h) / 45
        if (usedEdgeFallback) {
            boundaryPoints.clear()
            supportPoints = 0
            for (y in 2 until h - 2) {
                val rowOff = y * w
                for (x in 2 until w - 2) {
                    if (grad[rowOff + x] >= edgeThreshold) {
                        supportPoints++
                        boundaryPoints.add(IntPoint(x, y))
                    }
                }
            }
        }

        // 6. Compute Monotone-Chain Convex Hull -> Fit optimal 4-corner quadrilateral (handles tilted/rotated docs!)
        val hull = computeConvexHull(boundaryPoints)
        val rawQuad = fitQuadFromHull(hull, w, h)

        // Check edge support and apply a tiny protective margin so page borders are never clipped off
        val refinedQuad = if (rawQuad != null && rawQuad.isValid()) {
            refineQuadWithSafetyMargin(rawQuad, grad, w, h)
        } else {
            null
        }

        val area = refinedQuad?.areaFraction() ?: 0f
        val coverageRatio = supportPoints.toFloat() / (w * h).toFloat()
        val minArea = if (mode == ScanMode.RECEIPT) 0.06f else 0.08f
        val valid = refinedQuad != null && refinedQuad.isValid() && area in minArea..0.97f &&
            supportPoints >= (w * h) / 55

        val confidence = if (!valid) {
            0.18f
        } else {
            val contrastScore = (contrastSpread / 68f).coerceIn(0.28f, 1f)
            val areaScore = when {
                mode == ScanMode.RECEIPT && area in 0.08f..0.78f -> 0.96f
                area in 0.16f..0.90f -> 0.96f
                else -> 0.68f
            }
            val edgeScore = (maxGrad / 82f).coerceIn(0.32f, 1f)
            val densityScore = (coverageRatio * 2.4f).coerceIn(0.35f, 1f)
            val boundarySupport = measureQuadEdgeSupport(refinedQuad!!, grad, w, h)
            (
                contrastScore * 0.30f +
                    areaScore * 0.25f +
                    edgeScore * 0.15f +
                    densityScore * 0.10f +
                    boundarySupport * 0.20f
                ).coerceIn(0.20f, 0.99f)
        }

        val isDetected = valid && confidence >= 0.42f
        val finalQuad = if (isDetected && refinedQuad != null) refinedQuad else fallbackQuad(mode)

        // 7. Book spine & multi-page spread detection (illumination-normalized valley + symmetry)
        val spineInfo = detectBookSpine(smooth, w, h, finalQuad, mode)
        val detectedPageCount = if (spineInfo.first && (mode == ScanMode.BOOK || (finalQuad.topLeft.distanceTo(finalQuad.topRight) > finalQuad.topLeft.distanceTo(finalQuad.bottomLeft) * 1.05f))) {
            2
        } else {
            1
        }

        // 8. Real-time scan quality metrics (sharpness/blur, low light, glare, shadows, clipping, tilt)
        val quality = evaluateLumaQuality(
            rawLuma = luma,
            w = w,
            h = h,
            quad = finalQuad,
            isDetected = isDetected,
            borderMedian = borderMedian,
            brightPageOnDarkBg = brightPageOnDarkBg
        )
        val guidance = resolveGuidance(isDetected, quality, mode)
        val signature = computePerceptualSignature(smooth, w, h, finalQuad)

        return DocumentEdgeDetectionResult(
            quad = finalQuad,
            confidence = confidence,
            hasBookSpine = spineInfo.first,
            spineXNormalized = spineInfo.second,
            isDetected = isDetected,
            detectedPageCount = detectedPageCount,
            quality = quality,
            guidance = guidance,
            frameSignature = signature
        )
    }

    /**
     * Evaluates focus sharpness, illumination, glare, shadow uniformity, clipping, and tilt
     * directly from grayscale luma inside [quad].
     */
    internal fun evaluateLumaQuality(
        rawLuma: IntArray,
        w: Int,
        h: Int,
        quad: DocumentQuad,
        isDetected: Boolean,
        borderMedian: Int = 50,
        brightPageOnDarkBg: Boolean = true
    ): ScanQualityMetrics {
        val leftX = (min(quad.topLeft.x, quad.bottomLeft.x) * w).toInt().coerceIn(2, w - 3)
        val rightX = (max(quad.topRight.x, quad.bottomRight.x) * w).toInt().coerceIn(leftX + 4, w - 2)
        val topY = (min(quad.topLeft.y, quad.topRight.y) * h).toInt().coerceIn(2, h - 3)
        val bottomY = (max(quad.bottomLeft.y, quad.bottomRight.y) * h).toInt().coerceIn(topY + 4, h - 2)

        val midX = (leftX + rightX) / 2
        val midY = (topY + bottomY) / 2

        var lumaSum = 0L
        var glareCount = 0
        var count = 0
        var lapSum = 0.0
        var lapSqSum = 0.0
        var lapCount = 0

        val qSums = LongArray(4)
        val qCounts = IntArray(4)

        for (y in topY until bottomY) {
            val rowOff = y * w
            val yHalf = if (y < midY) 0 else 2
            for (x in leftX until rightX) {
                val idx = rowOff + x
                val v = rawLuma[idx]
                lumaSum += v
                if (v >= 248) glareCount++
                count++

                val qIdx = yHalf + if (x < midX) 0 else 1
                qSums[qIdx] += v
                qCounts[qIdx]++

                if (x > 1 && x < w - 2 && y > 1 && y < h - 2) {
                    val lap = (
                        -4 * v +
                            rawLuma[idx - 1] +
                            rawLuma[idx + 1] +
                            rawLuma[idx - w] +
                            rawLuma[idx + w]
                        ).toDouble()
                    lapSum += lap
                    lapSqSum += lap * lap
                    lapCount++
                }
            }
        }

        val meanLuma = if (count > 0) lumaSum.toFloat() / count else 128f
        val glareFraction = if (count > 0) glareCount.toFloat() / count else 0f

        // Laplacian variance for focus sharpness (normalized across typical mobile camera ranges)
        val lapMean = if (lapCount > 0) lapSum / lapCount else 0.0
        val lapVariance = if (lapCount > 0) max(0.0, (lapSqSum / lapCount) - lapMean * lapMean) else 0.0
        val sharpnessScore = (sqrt(lapVariance).toFloat() / 22f).coerceIn(0f, 1f)

        // Lighting score penalizes both dark underexposed (<65) and blown-out (>245) scans
        val lightingScore = when {
            meanLuma < 45f -> (meanLuma / 90f).coerceIn(0.10f, 0.50f)
            meanLuma < 85f -> 0.50f + ((meanLuma - 45f) / 40f) * 0.35f
            meanLuma <= 238f -> 0.92f - (glareFraction * 0.7f).coerceIn(0f, 0.45f)
            else -> (1f - (meanLuma - 238f) / 30f).coerceIn(0.35f, 0.85f)
        }.coerceIn(0f, 1f)

        // Shadow uniformity across 4 quadrants of the page
        val qMeans = FloatArray(4) { i ->
            if (qCounts[i] > 0) qSums[i].toFloat() / qCounts[i] else meanLuma
        }
        val maxQDiff = (qMeans.maxOrNull() ?: meanLuma) - (qMeans.minOrNull() ?: meanLuma)
        val shadowUniformity = (1f - (maxQDiff / 110f)).coerceIn(0.15f, 1f)

        // Detect incomplete page capture (edges jammed against camera frame border)
        val pts = quad.orderedPoints()
        val edgeNearBorder = pts.count { it.x <= 0.014f || it.x >= 0.986f || it.y <= 0.014f || it.y >= 0.986f }
        val borderHasPaper = if (brightPageOnDarkBg) {
            borderMedian >= (meanLuma * 0.80f).toInt() && meanLuma > 100f
        } else {
            borderMedian <= (meanLuma * 1.2f).toInt()
        }
        val isPageClipped = isDetected && (edgeNearBorder >= 2 || (edgeNearBorder >= 1 && borderHasPaper))
        val area = quad.areaFraction()
        val isTooSmall = isDetected && area < 0.16f
        val tiltDeg = quad.estimatedTiltDegrees()

        // Overall 0..100 scan quality score
        var scoreF = sharpnessScore * 42f +
            lightingScore * 26f +
            shadowUniformity * 16f +
            (1f - glareFraction.coerceIn(0f, 0.5f) * 2f) * 16f
        if (isPageClipped) scoreF -= 22f
        if (isTooSmall) scoreF -= 14f
        if (abs(tiltDeg) > 18f) scoreF -= 10f
        val overallScore = scoreF.roundToInt().coerceIn(5, 100)

        val grade = when {
            overallScore >= 80 && sharpnessScore >= 0.42f && !isPageClipped -> ScanQualityGrade.EXCELLENT
            overallScore >= 62 && sharpnessScore >= 0.28f && !isPageClipped -> ScanQualityGrade.GOOD
            overallScore >= 42 -> ScanQualityGrade.FAIR
            else -> ScanQualityGrade.POOR
        }

        val warning = when {
            isPageClipped -> "Page edge may be cut off"
            sharpnessScore < 0.28f -> "Scan appears blurry"
            lightingScore < 0.45f -> "Low light detected"
            glareFraction > 0.28f -> "Glare detected on page"
            abs(tiltDeg) > 18f -> "Document tilted (${abs(tiltDeg).roundToInt()}°)"
            else -> null
        }

        return ScanQualityMetrics(
            sharpnessScore = sharpnessScore,
            lightingScore = lightingScore,
            glareFraction = glareFraction,
            shadowUniformity = shadowUniformity,
            tiltAngleDegrees = tiltDeg,
            isPageClipped = isPageClipped,
            isTooSmall = isTooSmall,
            overallScore = overallScore,
            grade = grade,
            summaryWarning = warning
        )
    }

    private fun resolveGuidance(
        isDetected: Boolean,
        quality: ScanQualityMetrics,
        mode: ScanMode
    ): ScanAlignmentGuidance {
        if (!isDetected) {
            return if (quality.lightingScore < 0.42f) {
                ScanAlignmentGuidance.LOW_LIGHT
            } else {
                ScanAlignmentGuidance.FIND_DOCUMENT
            }
        }
        return when {
            quality.isPageClipped -> ScanAlignmentGuidance.MOVE_BACK_CLIPPED
            quality.isTooSmall && mode != ScanMode.RECEIPT -> ScanAlignmentGuidance.MOVE_CLOSER
            quality.lightingScore < 0.42f -> ScanAlignmentGuidance.LOW_LIGHT
            quality.glareFraction > 0.30f -> ScanAlignmentGuidance.REDUCE_GLARE
            quality.sharpnessScore < 0.24f -> ScanAlignmentGuidance.FOCUS_BLURRY
            abs(quality.tiltAngleDegrees) > 20f -> ScanAlignmentGuidance.STRAIGHTEN_TILT
            else -> ScanAlignmentGuidance.READY
        }
    }

    /**
     * Detects a vertical book binding crease near the middle third of the scanned quad
     * using illumination-normalized valley depth + left/right flank symmetry.
     */
    internal fun detectBookSpine(
        luma: IntArray,
        w: Int,
        h: Int,
        quad: DocumentQuad,
        mode: ScanMode
    ): Pair<Boolean, Float> {
        val leftX = (min(quad.topLeft.x, quad.bottomLeft.x) * w).toInt().coerceIn(2, w - 3)
        val rightX = (max(quad.topRight.x, quad.bottomRight.x) * w).toInt().coerceIn(leftX + 4, w - 2)
        val topY = (min(quad.topLeft.y, quad.topRight.y) * h).toInt().coerceIn(2, h - 3)
        val bottomY = (max(quad.bottomLeft.y, quad.bottomRight.y) * h).toInt().coerceIn(topY + 4, h - 2)

        val spanW = rightX - leftX
        val spanH = bottomY - topY
        if (spanW < 20 || spanH < 12) return Pair(mode == ScanMode.BOOK, 0.5f)

        val colMeans = FloatArray(spanW)
        val yStart = topY + spanH / 8
        val yEnd = bottomY - spanH / 8
        val sampleH = max(1, yEnd - yStart)
        for (dx in 0 until spanW) {
            val x = leftX + dx
            var colSum = 0L
            for (y in yStart until yEnd) {
                colSum += luma[y * w + x]
            }
            colMeans[dx] = colSum.toFloat() / sampleH
        }

        // Search middle 30% band comparing each column against its immediate left and right flanks
        // (resists uneven one-sided room lighting!)
        val searchStart = (spanW * 0.35f).toInt()
        val searchEnd = (spanW * 0.65f).toInt()
        val flankDist = max(4, (spanW * 0.14f).toInt())

        var bestDx = spanW / 2
        var bestValley = -1f
        for (dx in searchStart..searchEnd) {
            val leftFlank = colMeans[max(0, dx - flankDist)]
            val rightFlank = colMeans[min(spanW - 1, dx + flankDist)]
            val localBaseline = (leftFlank + rightFlank) * 0.5f
            val valley = localBaseline - colMeans[dx]
            // Both sides of a real book spine are brighter than the center crease
            if (leftFlank > colMeans[dx] + 4f && rightFlank > colMeans[dx] + 4f && valley > bestValley) {
                bestValley = valley
                bestDx = dx
            }
        }

        val spineNorm = (bestDx.toFloat() / spanW.toFloat()).coerceIn(0.38f, 0.62f)
        val spineDetected = bestValley >= 14f || mode == ScanMode.BOOK
        return Pair(spineDetected, if (bestValley >= 10f) spineNorm else 0.5f)
    }

    /**
     * Computes a compact 64-bit perceptual luma hash inside [quad] to prevent duplicate auto-captures.
     */
    internal fun computePerceptualSignature(
        luma: IntArray,
        w: Int,
        h: Int,
        quad: DocumentQuad
    ): Long {
        val leftX = (min(quad.topLeft.x, quad.bottomLeft.x) * w).toInt().coerceIn(0, w - 1)
        val rightX = (max(quad.topRight.x, quad.bottomRight.x) * w).toInt().coerceIn(leftX + 1, w)
        val topY = (min(quad.topLeft.y, quad.topRight.y) * h).toInt().coerceIn(0, h - 1)
        val bottomY = (max(quad.bottomLeft.y, quad.bottomRight.y) * h).toInt().coerceIn(topY + 1, h)
        val spanW = max(1, rightX - leftX)
        val spanH = max(1, bottomY - topY)

        val cells = IntArray(64)
        var sum = 0
        for (cy in 0 until 8) {
            val sy = (topY + ((cy + 0.5f) * spanH / 8f).toInt()).coerceIn(0, h - 1)
            for (cx in 0 until 8) {
                val sx = (leftX + ((cx + 0.5f) * spanW / 8f).toInt()).coerceIn(0, w - 1)
                val v = luma[sy * w + sx]
                cells[cy * 8 + cx] = v
                sum += v
            }
        }
        val avg = sum / 64
        var hash = 0L
        for (i in 0 until 64) {
            if (cells[i] >= avg) {
                hash = hash or (1L shl i)
            }
        }
        return hash
    }

    internal fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    // =========================================================================
    // Geometry & Morphological Internals
    // =========================================================================

    private data class IntPoint(val x: Int, val y: Int)

    private data class ComponentResult(
        val pixelCount: Int,
        val boundaryPoints: List<IntPoint>
    )

    private fun gaussianBlur3x3(src: IntArray, w: Int, h: Int): IntArray {
        val dst = IntArray(w * h)
        for (y in 0 until h) {
            val yPrev = max(0, y - 1) * w
            val yCur = y * w
            val yNext = min(h - 1, y + 1) * w
            for (x in 0 until w) {
                val xPrev = max(0, x - 1)
                val xNext = min(w - 1, x + 1)
                val v = (
                    src[yPrev + xPrev] + 2 * src[yPrev + x] + src[yPrev + xNext] +
                        2 * src[yCur + xPrev] + 4 * src[yCur + x] + 2 * src[yCur + xNext] +
                        src[yNext + xPrev] + 2 * src[yNext + x] + src[yNext + xNext]
                    ) shr 4
                dst[yCur + x] = v
            }
        }
        return dst
    }

    private fun histogramPercentile(hist: IntArray, total: Int, percentile: Float): Int {
        if (total <= 0) return 128
        val target = (total * percentile).toInt().coerceIn(0, total - 1)
        var acc = 0
        for (i in 0 until 256) {
            acc += hist[i]
            if (acc > target) return i
        }
        return 128
    }

    private fun buildIntegral(luma: IntArray, w: Int, h: Int): LongArray {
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

    private fun localMean(integral: LongArray, w: Int, h: Int, cx: Int, cy: Int, r: Int): Int {
        val stride = w + 1
        val x0 = max(0, cx - r)
        val y0 = max(0, cy - r)
        val x1 = min(w - 1, cx + r)
        val y1 = min(h - 1, cy + r)
        val area = (x1 - x0 + 1) * (y1 - y0 + 1)
        val sum = integral[(y1 + 1) * stride + (x1 + 1)] -
            integral[y0 * stride + (x1 + 1)] -
            integral[(y1 + 1) * stride + x0] +
            integral[y0 * stride + x0]
        return (sum / max(1, area)).toInt()
    }

    /**
     * Fast 3x3 morphological majority filter: fills internal ink holes and eliminates desk speckles.
     */
    private fun morphCleanMask(mask: BooleanArray, w: Int, h: Int) {
        val copy = mask.copyOf()
        for (y in 1 until h - 1) {
            val rowOff = y * w
            for (x in 1 until w - 1) {
                val idx = rowOff + x
                var count = 0
                if (copy[idx - w - 1]) count++
                if (copy[idx - w]) count++
                if (copy[idx - w + 1]) count++
                if (copy[idx - 1]) count++
                if (copy[idx]) count++
                if (copy[idx + 1]) count++
                if (copy[idx + w - 1]) count++
                if (copy[idx + w]) count++
                if (copy[idx + w + 1]) count++
                mask[idx] = count >= 5
            }
        }
    }

    /**
     * Finds the largest 4-connected foreground component overlapping the central document region.
     */
    private fun extractDominantCentralComponent(mask: BooleanArray, w: Int, h: Int): ComponentResult {
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var bestCount = 0
        var bestBoundary = emptyList<IntPoint>()

        val seedMinX = w / 5
        val seedMaxX = (w * 4) / 5
        val seedMinY = h / 5
        val seedMaxY = (h * 4) / 5
        val strideStep = max(2, min(w, h) / 28)

        for (sy in seedMinY until seedMaxY step strideStep) {
            for (sx in seedMinX until seedMaxX step strideStep) {
                val startIdx = sy * w + sx
                if (!mask[startIdx] || visited[startIdx]) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                val boundary = mutableListOf<IntPoint>()
                var count = 0

                while (head < tail) {
                    val cur = queue[head++]
                    val cx = cur % w
                    val cy = cur / w
                    count++

                    var isBoundary = cx <= 1 || cx >= w - 2 || cy <= 1 || cy >= h - 2
                    if (cx > 1) {
                        val n = cur - 1
                        if (mask[n]) {
                            if (!visited[n]) { visited[n] = true; queue[tail++] = n }
                        } else isBoundary = true
                    }
                    if (cx < w - 2) {
                        val n = cur + 1
                        if (mask[n]) {
                            if (!visited[n]) { visited[n] = true; queue[tail++] = n }
                        } else isBoundary = true
                    }
                    if (cy > 1) {
                        val n = cur - w
                        if (mask[n]) {
                            if (!visited[n]) { visited[n] = true; queue[tail++] = n }
                        } else isBoundary = true
                    }
                    if (cy < h - 2) {
                        val n = cur + w
                        if (mask[n]) {
                            if (!visited[n]) { visited[n] = true; queue[tail++] = n }
                        } else isBoundary = true
                    }

                    if (isBoundary) {
                        boundary.add(IntPoint(cx, cy))
                    }
                }

                if (count > bestCount) {
                    bestCount = count
                    bestBoundary = boundary
                }
            }
        }
        return ComponentResult(bestCount, bestBoundary)
    }

    /**
     * Andrew's Monotone Chain 2D Convex Hull (O(N log N), guaranteed convex polygon).
     */
    private fun computeConvexHull(points: List<IntPoint>): List<IntPoint> {
        if (points.size <= 3) return points
        val sorted = points.sortedWith(compareBy<IntPoint> { it.x }.thenBy { it.y })
        val lower = ArrayList<IntPoint>(sorted.size / 2 + 2)
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0L) {
                lower.removeAt(lower.size - 1)
            }
            lower.add(p)
        }
        val upper = ArrayList<IntPoint>(sorted.size / 2 + 2)
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0L) {
                upper.removeAt(upper.size - 1)
            }
            upper.add(p)
        }
        if (lower.isNotEmpty()) lower.removeAt(lower.size - 1)
        if (upper.isNotEmpty()) upper.removeAt(upper.size - 1)
        lower.addAll(upper)
        return lower
    }

    private fun cross(o: IntPoint, a: IntPoint, b: IntPoint): Long {
        return (a.x - o.x).toLong() * (b.y - o.y).toLong() -
            (a.y - o.y).toLong() * (b.x - o.x).toLong()
    }

    /**
     * Reduces a convex hull to its dominant 4-corner quadrilateral by iteratively dropping
     * the vertex with the smallest triangle area contribution. Works accurately at ANY tilt/rotation angle!
     */
    private fun fitQuadFromHull(hull: List<IntPoint>, w: Int, h: Int): DocumentQuad? {
        if (hull.size < 4) return null
        val poly = hull.toMutableList()
        while (poly.size > 4) {
            var minArea = Double.MAX_VALUE
            var minIdx = 0
            val n = poly.size
            for (i in 0 until n) {
                val prev = poly[(i - 1 + n) % n]
                val cur = poly[i]
                val next = poly[(i + 1) % n]
                val triArea = abs(cross(prev, cur, next)).toDouble()
                if (triArea < minArea) {
                    minArea = triArea
                    minIdx = i
                }
            }
            poly.removeAt(minIdx)
        }
        if (poly.size != 4) return null

        val normalized = poly.map {
            NormalizedPoint(it.x.toFloat() / w.toFloat(), it.y.toFloat() / h.toFloat()).clamped()
        }
        return orderQuadCorners(normalized)
    }

    /**
     * Orders 4 arbitrary convex vertices consistently into (topLeft, topRight, bottomRight, bottomLeft),
     * preserving true corner assignment even when the document is tilted up to ~40°.
     */
    internal fun orderQuadCorners(points: List<NormalizedPoint>): DocumentQuad {
        require(points.size == 4)
        val cx = points.sumOf { it.x.toDouble() }.toFloat() / 4f
        val cy = points.sumOf { it.y.toDouble() }.toFloat() / 4f

        // Sort clockwise around centroid (screen coordinates: +x right, +y down)
        val cw = points.sortedBy { pt ->
            atan2((pt.y - cy).toDouble(), (pt.x - cx).toDouble())
        }
        // Pick the vertex closest to top-left (smallest x + y) as index 0
        var tlIndex = 0
        var bestSum = Float.MAX_VALUE
        cw.forEachIndexed { idx, pt ->
            val s = pt.x + pt.y
            if (s < bestSum) {
                bestSum = s
                tlIndex = idx
            }
        }
        val ordered = List(4) { i -> cw[(tlIndex + i) % 4] }
        return DocumentQuad(
            topLeft = ordered[0],
            topRight = ordered[1],
            bottomRight = ordered[2],
            bottomLeft = ordered[3]
        )
    }

    private fun refineQuadWithSafetyMargin(
        quad: DocumentQuad,
        grad: IntArray,
        w: Int,
        h: Int
    ): DocumentQuad {
        val baseSupport = measureQuadEdgeSupport(quad, grad, w, h)
        val slightlyExpanded = quad.expandedSafely(0.006f)
        if (!slightlyExpanded.isValid()) return quad
        val expandedSupport = measureQuadEdgeSupport(slightlyExpanded, grad, w, h)
        // Prefer slight outward protection if edge gradient is comparable or stronger (prevents losing text on edges)
        return if (expandedSupport >= baseSupport * 0.88f) slightlyExpanded else quad
    }

    private fun measureQuadEdgeSupport(quad: DocumentQuad, grad: IntArray, w: Int, h: Int): Float {
        val pts = quad.orderedPoints()
        var total = 0
        var strong = 0
        for (e in 0 until 4) {
            val a = pts[e]
            val b = pts[(e + 1) % 4]
            for (s in 1..10) {
                val t = s / 11f
                val px = ((a.x + (b.x - a.x) * t) * (w - 1)).roundToInt().coerceIn(1, w - 2)
                val py = ((a.y + (b.y - a.y) * t) * (h - 1)).roundToInt().coerceIn(1, h - 2)
                // Check 3x3 neighborhood max gradient along the edge
                var localMax = 0
                for (dy in -1..1) {
                    val row = (py + dy) * w
                    for (dx in -1..1) {
                        val g = grad[row + px + dx]
                        if (g > localMax) localMax = g
                    }
                }
                total++
                if (localMax >= 22) strong++
            }
        }
        return if (total > 0) strong.toFloat() / total.toFloat() else 0.3f
    }

    private fun fallbackQuad(mode: ScanMode): DocumentQuad = when (mode) {
        ScanMode.RECEIPT -> DocumentQuad.DEFAULT_RECEIPT
        ScanMode.BOOK -> DocumentQuad(
            topLeft = NormalizedPoint(0.04f, 0.12f),
            topRight = NormalizedPoint(0.96f, 0.12f),
            bottomRight = NormalizedPoint(0.96f, 0.88f),
            bottomLeft = NormalizedPoint(0.04f, 0.88f)
        )
        else -> DocumentQuad.DEFAULT_MARGIN
    }

    private fun fallbackResult(mode: ScanMode): DocumentEdgeDetectionResult =
        DocumentEdgeDetectionResult(
            quad = fallbackQuad(mode),
            confidence = 0.2f,
            hasBookSpine = mode == ScanMode.BOOK,
            spineXNormalized = 0.5f,
            isDetected = false,
            detectedPageCount = if (mode == ScanMode.BOOK) 2 else 1,
            quality = ScanQualityMetrics(
                sharpnessScore = 0.5f,
                lightingScore = 0.5f,
                overallScore = 50,
                grade = ScanQualityGrade.FAIR
            ),
            guidance = ScanAlignmentGuidance.FIND_DOCUMENT
        )

    private fun rotateLuma(
        src: IntArray,
        w: Int,
        h: Int,
        rotationDegrees: Int
    ): Triple<IntArray, Int, Int> {
        return when (((rotationDegrees % 360) + 360) % 360) {
            90 -> {
                val out = IntArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val nx = h - 1 - y
                        val ny = x
                        out[ny * h + nx] = src[y * w + x]
                    }
                }
                Triple(out, h, w)
            }
            180 -> {
                val out = IntArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        out[(h - 1 - y) * w + (w - 1 - x)] = src[y * w + x]
                    }
                }
                Triple(out, w, h)
            }
            270 -> {
                val out = IntArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val nx = y
                        val ny = w - 1 - x
                        out[ny * h + nx] = src[y * w + x]
                    }
                }
                Triple(out, h, w)
            }
            else -> Triple(src, w, h)
        }
    }
}

/**
 * Smart Auto-Capture Stability & Quality Gatekeeper.
 *
 * Ensures automatic capture triggers ONLY when:
 * - Document boundaries are accurately detected & valid
 * - Edges are not clipped off-frame (prevents incomplete page captures)
 * - Focus sharpness is clear (rejects blurry frames)
 * - Consecutive frames are steady (rejects camera shake / motion)
 * - The page is not a duplicate of the immediately preceding auto-captured page
 */
class AutoCaptureStabilityTracker(
    private val requiredStableFrames: Int = 6,
    private val maxCornerMovement: Float = 0.028f,
    private val minConfidence: Float = 0.52f,
    private val cooldownMs: Long = 2_400L,
    private val minSharpness: Float = 0.24f,
    private val minLighting: Float = 0.34f,
    private val duplicateSignatureHammingThreshold: Int = 7
) {
    private var lastQuad: DocumentQuad? = null
    private var stableCount: Int = 0
    private var lastTriggerMs: Long = Long.MIN_VALUE / 2
    private var lastCapturedSignature: Long = 0L
    private var duplicateGuardArmed: Boolean = false

    data class StabilityUpdate(
        val progress: Float,
        val shouldAutoCapture: Boolean,
        val guidance: ScanAlignmentGuidance = ScanAlignmentGuidance.READY
    )

    fun reset(clearDuplicateGuard: Boolean = false) {
        lastQuad = null
        stableCount = 0
        if (clearDuplicateGuard) {
            duplicateGuardArmed = false
            lastCapturedSignature = 0L
        }
    }

    fun markManualCapture(signature: Long = 0L, nowMs: Long = System.currentTimeMillis()) {
        lastTriggerMs = nowMs
        stableCount = 0
        if (signature != 0L) {
            lastCapturedSignature = signature
            duplicateGuardArmed = true
        }
    }

    fun update(
        result: DocumentEdgeDetectionResult,
        nowMs: Long = System.currentTimeMillis()
    ): StabilityUpdate {
        if (!result.isDetected || result.confidence < minConfidence || !result.quad.isValid()) {
            stableCount = 0
            lastQuad = null
            // Leaving the document clears duplicate guard so returning later works smoothly
            duplicateGuardArmed = false
            return StabilityUpdate(
                progress = 0f,
                shouldAutoCapture = false,
                guidance = result.guidance
            )
        }

        // Reject incomplete (clipped) pages, severe blur, or extreme darkness before counting stability
        if (result.quality.isPageClipped) {
            stableCount = 0
            lastQuad = result.quad
            return StabilityUpdate(0f, false, ScanAlignmentGuidance.MOVE_BACK_CLIPPED)
        }
        if (result.quality.sharpnessScore < minSharpness) {
            stableCount = max(0, stableCount - 1)
            lastQuad = result.quad
            return StabilityUpdate(0f, false, ScanAlignmentGuidance.FOCUS_BLURRY)
        }
        if (result.quality.lightingScore < minLighting) {
            stableCount = 0
            lastQuad = result.quad
            return StabilityUpdate(0f, false, ScanAlignmentGuidance.LOW_LIGHT)
        }

        // Duplicate capture protection: if the user hasn't moved to a new page after auto-capture, hold off
        if (duplicateGuardArmed && lastCapturedSignature != 0L && result.frameSignature != 0L) {
            val diffBits = DocumentEdgeDetector.hammingDistance(lastCapturedSignature, result.frameSignature)
            if (diffBits < duplicateSignatureHammingThreshold) {
                stableCount = 0
                return StabilityUpdate(
                    progress = 0f,
                    shouldAutoCapture = false,
                    guidance = ScanAlignmentGuidance.DUPLICATE_PAGE
                )
            } else {
                duplicateGuardArmed = false
            }
        }

        if (lastTriggerMs != Long.MIN_VALUE / 2 && nowMs - lastTriggerMs < cooldownMs) {
            return StabilityUpdate(
                progress = 0f,
                shouldAutoCapture = false,
                guidance = ScanAlignmentGuidance.DUPLICATE_PAGE
            )
        }

        val prev = lastQuad
        val movement = prev?.maxCornerDelta(result.quad) ?: 0f
        if (prev != null && movement <= maxCornerMovement) {
            stableCount++
        } else {
            stableCount = 1
        }
        lastQuad = result.quad

        val progress = (stableCount.toFloat() / requiredStableFrames.toFloat()).coerceIn(0f, 1f)
        if (stableCount >= requiredStableFrames) {
            lastTriggerMs = nowMs
            stableCount = 0
            if (result.frameSignature != 0L) {
                lastCapturedSignature = result.frameSignature
                duplicateGuardArmed = true
            }
            return StabilityUpdate(
                progress = 1f,
                shouldAutoCapture = true,
                guidance = ScanAlignmentGuidance.HOLD_STEADY
            )
        }
        val activeGuidance = when {
            prev != null && movement > maxCornerMovement -> ScanAlignmentGuidance.MOTION_DETECTED
            stableCount >= 2 -> ScanAlignmentGuidance.HOLD_STEADY
            else -> result.guidance
        }
        return StabilityUpdate(
            progress = progress,
            shouldAutoCapture = false,
            guidance = activeGuidance
        )
    }
}
