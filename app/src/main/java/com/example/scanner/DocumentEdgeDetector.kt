package com.example.scanner

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Real-time automatic document, receipt, and book-spread boundary detector.
 *
 * Works purely on-device using luminance gradients, adaptive foreground/background contrast
 * separation, and corner-extreme convex quadrilateral estimation. Designed to run smoothly on
 * live CameraX ImageAnalysis frames as well as static captured bitmaps.
 */
object DocumentEdgeDetector {

    private const val ANALYSIS_MAX_DIM = 160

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

        // 1. Estimate border (desk/background) luminance vs central page luminance
        var borderSum = 0L
        var borderCount = 0
        val marginX = max(2, w / 16)
        val marginY = max(2, h / 16)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < marginX || x >= w - marginX || y < marginY || y >= h - marginY) {
                    borderSum += luma[y * w + x]
                    borderCount++
                }
            }
        }
        val borderMean = if (borderCount > 0) (borderSum / borderCount).toInt() else 64

        var centerSum = 0L
        var centerCount = 0
        for (y in (h / 4) until (3 * h / 4)) {
            for (x in (w / 4) until (3 * w / 4)) {
                centerSum += luma[y * w + x]
                centerCount++
            }
        }
        val centerMean = if (centerCount > 0) (centerSum / centerCount).toInt() else 200
        val brightPageOnDarkBg = centerMean >= borderMean + 18
        val contrastSpread = abs(centerMean - borderMean)

        // 2. Compute Sobel edge magnitude & foreground mask
        val grad = IntArray(w * h)
        var maxGrad = 1
        var gradSum = 0L
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val tl = luma[(y - 1) * w + (x - 1)]
                val tc = luma[(y - 1) * w + x]
                val tr = luma[(y - 1) * w + (x + 1)]
                val ml = luma[y * w + (x - 1)]
                val mr = luma[y * w + (x + 1)]
                val bl = luma[(y + 1) * w + (x - 1)]
                val bc = luma[(y + 1) * w + x]
                val br = luma[(y + 1) * w + (x + 1)]
                val gx = -tl + tr - 2 * ml + 2 * mr - bl + br
                val gy = -tl - 2 * tc - tr + bl + 2 * bc + br
                val mag = min(255, (abs(gx) + abs(gy)) / 4)
                grad[y * w + x] = mag
                if (mag > maxGrad) maxGrad = mag
                gradSum += mag
            }
        }
        val meanGrad = (gradSum / max(1, (w - 2) * (h - 2))).toInt()
        val edgeThreshold = max(24, min(110, meanGrad * 2 + 12))

        // 3. Collect candidate page boundary points using foreground mask when paper contrasts clearly,
        //    or strong outer Sobel edges when lighting is uniform.
        val fgThreshold = if (brightPageOnDarkBg) {
            borderMean + (contrastSpread * 0.42f).toInt()
        } else {
            borderMean - (contrastSpread * 0.42f).toInt()
        }
        val useForegroundMask = contrastSpread >= 24

        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var minDiff = Int.MAX_VALUE
        var maxDiff = Int.MIN_VALUE
        var tlX = (w * 0.08f).toInt()
        var tlY = (h * 0.08f).toInt()
        var brX = (w * 0.92f).toInt()
        var brY = (h * 0.92f).toInt()
        var trX = (w * 0.92f).toInt()
        var trY = (h * 0.08f).toInt()
        var blX = (w * 0.08f).toInt()
        var blY = (h * 0.92f).toInt()

        var supportPoints = 0
        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val idx = y * w + x
                val isPaper = if (useForegroundMask) {
                    if (brightPageOnDarkBg) luma[idx] >= fgThreshold else luma[idx] <= fgThreshold
                } else {
                    grad[idx] >= edgeThreshold
                }
                if (!isPaper) continue

                // For foreground mask, require it to be on the outer boundary or a 3x3 supported paper pixel
                if (useForegroundMask) {
                    val leftIn = if (brightPageOnDarkBg) luma[idx - 1] >= fgThreshold else luma[idx - 1] <= fgThreshold
                    val rightIn = if (brightPageOnDarkBg) luma[idx + 1] >= fgThreshold else luma[idx + 1] <= fgThreshold
                    val topIn = if (brightPageOnDarkBg) luma[idx - w] >= fgThreshold else luma[idx - w] <= fgThreshold
                    val botIn = if (brightPageOnDarkBg) luma[idx + w] >= fgThreshold else luma[idx + w] <= fgThreshold
                    val neighbors = (if (leftIn) 1 else 0) + (if (rightIn) 1 else 0) +
                        (if (topIn) 1 else 0) + (if (botIn) 1 else 0)
                    if (neighbors < 2) continue // suppress isolated noise speckles
                }

                supportPoints++
                val s = x + y
                val d = x - y
                if (s < minSum) {
                    minSum = s; tlX = x; tlY = y
                }
                if (s > maxSum) {
                    maxSum = s; brX = x; brY = y
                }
                if (d > maxDiff) {
                    maxDiff = d; trX = x; trY = y
                }
                if (d < minDiff) {
                    minDiff = d; blX = x; blY = y
                }
            }
        }

        val detectedQuad = DocumentQuad(
            topLeft = NormalizedPoint(tlX.toFloat() / w, tlY.toFloat() / h).clamped(),
            topRight = NormalizedPoint(trX.toFloat() / w, trY.toFloat() / h).clamped(),
            bottomRight = NormalizedPoint(brX.toFloat() / w, brY.toFloat() / h).clamped(),
            bottomLeft = NormalizedPoint(blX.toFloat() / w, blY.toFloat() / h).clamped()
        )

        val area = detectedQuad.areaFraction()
        val coverageRatio = supportPoints.toFloat() / (w * h).toFloat()
        val valid = detectedQuad.isValid() && area in 0.08f..0.96f && supportPoints >= (w * h) / 45

        val confidence = if (!valid) {
            0.18f
        } else {
            val contrastScore = (contrastSpread / 80f).coerceIn(0.25f, 1f)
            val areaScore = when {
                mode == ScanMode.RECEIPT && area in 0.10f..0.75f -> 0.95f
                area in 0.18f..0.88f -> 0.95f
                else -> 0.65f
            }
            val edgeScore = (maxGrad / 90f).coerceIn(0.3f, 1f)
            val densityScore = (coverageRatio * 2.5f).coerceIn(0.35f, 1f)
            ((contrastScore * 0.40f) + (areaScore * 0.30f) + (edgeScore * 0.20f) + (densityScore * 0.10f))
                .coerceIn(0.2f, 0.99f)
        }

        val finalQuad = if (valid && confidence >= 0.42f) detectedQuad else fallbackQuad(mode)

        // 4. Book spine detection (vertical dark shadow crease near horizontal center of the quad)
        val spineInfo = detectBookSpine(luma, w, h, finalQuad, mode)

        return DocumentEdgeDetectionResult(
            quad = finalQuad,
            confidence = confidence,
            hasBookSpine = spineInfo.first,
            spineXNormalized = spineInfo.second,
            isDetected = valid && confidence >= 0.42f
        )
    }

    /**
     * Detects a vertical book binding crease near the middle third of the scanned quad.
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

        val searchStart = leftX + (spanW * 0.35f).toInt()
        val searchEnd = leftX + (spanW * 0.65f).toInt()
        var bestSpineX = (leftX + rightX) / 2
        var minColMean = Float.MAX_VALUE
        var flankSum = 0f
        var flankCount = 0

        for (x in leftX + spanW / 6 until rightX - spanW / 6) {
            var colSum = 0L
            for (y in topY + spanH / 8 until bottomY - spanH / 8) {
                colSum += luma[y * w + x]
            }
            val colMean = colSum.toFloat() / max(1, (spanH * 3) / 4)
            if (x in searchStart..searchEnd) {
                if (colMean < minColMean) {
                    minColMean = colMean
                    bestSpineX = x
                }
            } else {
                flankSum += colMean
                flankCount++
            }
        }

        val flankMean = if (flankCount > 0) flankSum / flankCount else 180f
        val valleyDrop = flankMean - minColMean
        val spineNorm = ((bestSpineX - leftX).toFloat() / spanW.toFloat()).coerceIn(0.38f, 0.62f)
        val spineDetected = valleyDrop >= 16f || mode == ScanMode.BOOK
        return Pair(spineDetected, if (valleyDrop >= 12f) spineNorm else 0.5f)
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
            isDetected = false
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
 * Tracks consecutive stable detected document quads so Auto-Capture fires smoothly when
 * the user holds steady over a document/book/receipt.
 */
class AutoCaptureStabilityTracker(
    private val requiredStableFrames: Int = 6,
    private val maxCornerMovement: Float = 0.032f,
    private val minConfidence: Float = 0.52f,
    private val cooldownMs: Long = 2_400L
) {
    private var lastQuad: DocumentQuad? = null
    private var stableCount: Int = 0
    private var lastTriggerMs: Long = Long.MIN_VALUE / 2

    data class StabilityUpdate(
        val progress: Float,
        val shouldAutoCapture: Boolean
    )

    fun reset() {
        lastQuad = null
        stableCount = 0
    }

    fun update(
        result: DocumentEdgeDetectionResult,
        nowMs: Long = System.currentTimeMillis()
    ): StabilityUpdate {
        if (!result.isDetected || result.confidence < minConfidence || !result.quad.isValid()) {
            stableCount = 0
            lastQuad = null
            return StabilityUpdate(progress = 0f, shouldAutoCapture = false)
        }
        if (lastTriggerMs != Long.MIN_VALUE / 2 && nowMs - lastTriggerMs < cooldownMs) {
            return StabilityUpdate(progress = 0f, shouldAutoCapture = false)
        }
        val prev = lastQuad
        if (prev != null && prev.maxCornerDelta(result.quad) <= maxCornerMovement) {
            stableCount++
        } else {
            stableCount = 1
        }
        lastQuad = result.quad

        val progress = (stableCount.toFloat() / requiredStableFrames.toFloat()).coerceIn(0f, 1f)
        if (stableCount >= requiredStableFrames) {
            lastTriggerMs = nowMs
            stableCount = 0
            return StabilityUpdate(progress = 1f, shouldAutoCapture = true)
        }
        return StabilityUpdate(progress = progress, shouldAutoCapture = false)
    }
}
