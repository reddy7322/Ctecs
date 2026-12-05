package com.example.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.util.Size
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import com.example.model.CameraCropMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class CameraResolution(
    val width: Int,
    val height: Int,
    val label: String,           // e.g. "4000 × 3000"
    val megapixelsText: String,  // e.g. "12.0 MP"
    val isMax: Boolean = false,
    val category: String = "Photo", // "Photo" or "Video"
    val tag: String = ""         // e.g. "4K UHD", "1080p FHD"
) {
    val key: String get() = "$width x $height"

    val displayTitle: String
        get() = if (megapixelsText.isNotBlank()) {
            "$label ($megapixelsText${if (isMax) " • Max" else ""})"
        } else if (tag.isNotBlank()) {
            "$label ($tag)"
        } else {
            label
        }
}

data class AspectRatioOption(
    val id: String,                 // "4:3", "16:9", "1:1", "Full"
    val title: String,              // "Standard (4:3)", "Widescreen (16:9)", "Square (1:1)", "Full Screen"
    val shortLabel: String,         // "4:3", "16:9", "1:1", "Full"
    val description: String,        // "Native 4:3 sensor full capture", etc.
    val isRecommendedForPhoto: Boolean = false,
    val isRecommendedForVideo: Boolean = false
)

data class CroppedOutputInfo(
    val outputWidth: Int,
    val outputHeight: Int,
    val outputMegapixelsText: String,
    val isCropped: Boolean,
    val cropPercent: Int,
    val cropDescription: String,
    val estimatedFileSize: String
)

object CameraResolutionHelper {

    private const val TAG = "CameraResolutionHelper"

    /**
     * Resolves the exact Camera2 camera ID for the currently bound CameraX [cameraInfo],
     * falling back cleanly to the first camera matching [isFrontCamera] when unbound.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun resolveActiveCameraId(
        context: Context,
        isFrontCamera: Boolean,
        cameraInfo: CameraInfo? = null
    ): String? {
        if (cameraInfo != null) {
            try {
                val boundId = Camera2CameraInfo.from(cameraInfo).cameraId
                if (boundId.isNotBlank()) return boundId
            } catch (_: Throwable) {}
        }
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return null
            val targetFacing = if (isFrontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == targetFacing
            } ?: cameraManager.cameraIdList.firstOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Dynamically resolves the device's physical full-screen landscape `long / short` aspect ratio
     * (e.g., `20:9 ≈ 2.222` on 3200×1440 / 2400×1080 phones, `19.5:9 ≈ 2.167`, `16:9 ≈ 1.778`,
     * or `4:3 ≈ 1.333` on 4:3 tablets) so Landscape + Full mode matches the native camera's
     * full-width framing dynamically without hardcoding any fixed output resolution.
     */
    fun resolveDeviceLandscapeFullAspectRatio(context: Context): Float {
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bounds = wm.maximumWindowMetrics.bounds
                    val longDim = max(bounds.width(), bounds.height()).toFloat()
                    val shortDim = min(bounds.width(), bounds.height()).toFloat()
                    if (longDim > 0f && shortDim > 0f) {
                        return (longDim / shortDim).coerceIn(1.33f, 2.35f)
                    }
                } else {
                    val dm = DisplayMetrics()
                    @Suppress("DEPRECATION")
                    wm.defaultDisplay?.getRealMetrics(dm)
                    val longDim = max(dm.widthPixels, dm.heightPixels).toFloat()
                    val shortDim = min(dm.widthPixels, dm.heightPixels).toFloat()
                    if (longDim > 0f && shortDim > 0f) {
                        return (longDim / shortDim).coerceIn(1.33f, 2.35f)
                    }
                }
            }
        } catch (_: Throwable) {}

        return try {
            val dm = context.resources.displayMetrics
            val longDim = max(dm.widthPixels, dm.heightPixels).toFloat()
            val shortDim = min(dm.widthPixels, dm.heightPixels).toFloat()
            if (longDim > 0f && shortDim > 0f) {
                (longDim / shortDim).coerceIn(1.33f, 2.35f)
            } else {
                16f / 9f
            }
        } catch (_: Throwable) {
            16f / 9f
        }
    }

    /**
     * Pure, deterministic resolution filter for CameraX [ResolutionSelector] that selects the
     * highest suitable full-native-sensor photo size while explicitly preventing silent fallback
     * to low-resolution square (e.g. 1088x1088) output on OEM HALs.
     *
     * Priority order:
     * 1. Native full-sensor aspect ratio sizes (within ±0.10 of [sensorLongShortRatio]) up to [maxSafePixels],
     *    sorted descending by pixel count (e.g. 4000x3000 12MP, 4608x3456 16MP, 5120x3840 20MP).
     * 2. Native full-sensor aspect ratio sizes above [maxSafePixels] sorted ascending (smallest safe ultra-high-MP
     *    rather than collapsing to low-res).
     * 3. Any remaining non-square sizes sorted descending by pixel count.
     * 4. Square sizes ONLY if the camera literally exposes nothing else.
     */
    fun selectOptimalNativePhotoSizes(
        supportedSizes: List<Size>,
        sensorLongShortRatio: Float = 4f / 3f,
        maxSafePixels: Long = 24_000_000L
    ): List<Size> {
        if (supportedSizes.isEmpty()) return emptyList()

        val safeTargetRatio = sensorLongShortRatio.coerceIn(1.20f, 2.20f)
        fun Size.longShortRatio(): Float {
            val l = max(width, height).toFloat()
            val s = min(width, height).coerceAtLeast(1).toFloat()
            return l / s
        }
        fun Size.pixels(): Long = width.toLong() * height.toLong()
        fun Size.isNearlySquare(): Boolean = abs(longShortRatio() - 1.0f) <= 0.06f

        val nonSquare = supportedSizes.filterNot { it.isNearlySquare() }
        val squareOnly = supportedSizes.filter { it.isNearlySquare() }

        val nativeRatio = nonSquare.filter { abs(it.longShortRatio() - safeTargetRatio) <= 0.10f }
        val otherNonSquare = nonSquare.filter { abs(it.longShortRatio() - safeTargetRatio) > 0.10f }

        val nativeWithinCap = nativeRatio
            .filter { it.pixels() <= maxSafePixels }
            .sortedByDescending { it.pixels() }
        val nativeAboveCap = nativeRatio
            .filter { it.pixels() > maxSafePixels }
            .sortedBy { it.pixels() }

        val otherWithinCap = otherNonSquare
            .filter { it.pixels() <= maxSafePixels }
            .sortedByDescending { it.pixels() }
        val otherAboveCap = otherNonSquare
            .filter { it.pixels() > maxSafePixels }
            .sortedBy { it.pixels() }

        val ordered = buildList {
            addAll(nativeWithinCap)
            addAll(nativeAboveCap)
            addAll(otherWithinCap)
            addAll(otherAboveCap)
            if (isEmpty()) {
                addAll(squareOnly.sortedByDescending { it.pixels() })
            }
        }
        return ordered.ifEmpty { supportedSizes }
    }

    /**
     * Pure, deterministic resolution filter for Landscape + Full photo mode.
     *
     * Dynamically reads the active camera's supported JPEG sizes and selects the maximum-quality
     * full-width wide landscape resolution matching [targetLandscapeRatio] (e.g., `4000 × 1800`
     * 20:9 on Galaxy S21 Ultra) while guaranteeing we NEVER downgrade to a low-resolution wide
     * stream (e.g., `2400 × 1080`) when a full-width sensor stream (`4000px` wide) is available:
     *
     * 1. Full-width wide sizes matching [targetLandscapeRatio] (±0.14) with `longEdge >= 90%` of
     *    the sensor's max safe horizontal width (e.g. `4000 × 1800`).
     * 2. Full-width wide sizes (`ratio >= 1.60`, e.g. `4000 × 2252` 16:9) preserving full horizontal
     *    field of view when the HAL does not expose a full-width display-ratio JPEG.
     * 3. Full-width native sensor sizes ordered by [selectOptimalNativePhotoSizes] (e.g. `4000 × 3000`),
     *    so horizontal FOV and sharpness are never sacrificed.
     */
    fun selectOptimalLandscapeFullPhotoSizes(
        supportedSizes: List<Size>,
        targetLandscapeRatio: Float,
        nativeSensorRatio: Float = 4f / 3f,
        maxSafePixels: Long = 24_000_000L
    ): List<Size> {
        if (supportedSizes.isEmpty()) return emptyList()
        val safeTarget = targetLandscapeRatio.coerceIn(1.33f, 2.35f)
        if (safeTarget < 1.50f) {
            return selectOptimalNativePhotoSizes(supportedSizes, nativeSensorRatio, maxSafePixels)
        }

        fun Size.longEdge(): Int = max(width, height)
        fun Size.shortEdge(): Int = min(width, height).coerceAtLeast(1)
        fun Size.longShortRatio(): Float = longEdge().toFloat() / shortEdge().toFloat()
        fun Size.pixels(): Long = width.toLong() * height.toLong()
        fun Size.isNearlySquare(): Boolean = abs(longShortRatio() - 1.0f) <= 0.06f

        val nonSquare = supportedSizes.filterNot { it.isNearlySquare() }
        if (nonSquare.isEmpty()) {
            return selectOptimalNativePhotoSizes(supportedSizes, nativeSensorRatio, maxSafePixels)
        }

        val safeNonSquare = nonSquare.filter { it.pixels() <= maxSafePixels }
        val referenceFullWidth = (safeNonSquare.maxOfOrNull { it.longEdge() }
            ?: nonSquare.minByOrNull { it.pixels() }?.longEdge()
            ?: 0)
        val minFullHorizontalWidth = (referenceFullWidth * 0.90f).toInt().coerceAtLeast(1)

        val exactWideMatches = safeNonSquare
            .filter { size ->
                size.longEdge() >= minFullHorizontalWidth &&
                    abs(size.longShortRatio() - safeTarget) <= 0.14f
            }
            .sortedWith(
                compareBy<Size> { abs(it.longShortRatio() - safeTarget) }
                    .thenByDescending { it.longEdge() }
                    .thenByDescending { it.pixels() }
            )

        val otherFullWidthWide = safeNonSquare
            .filter { size ->
                size !in exactWideMatches &&
                    size.longEdge() >= minFullHorizontalWidth &&
                    size.longShortRatio() >= 1.60f &&
                    size.longShortRatio() <= safeTarget + 0.16f
            }
            .sortedWith(
                compareBy<Size> { abs(it.longShortRatio() - safeTarget) }
                    .thenByDescending { it.longEdge() }
                    .thenByDescending { it.pixels() }
            )

        val nativeFallback = selectOptimalNativePhotoSizes(
            supportedSizes = supportedSizes,
            sensorLongShortRatio = nativeSensorRatio,
            maxSafePixels = maxSafePixels
        )

        return buildList {
            addAll(exactWideMatches)
            addAll(otherFullWidthWide)
            addAll(nativeFallback)
        }.distinct().ifEmpty { supportedSizes }
    }

    /**
     * Pure, deterministic preview resolution filter for Landscape + Full photo mode so the live
     * viewfinder stream matches the wide Landscape + Full capture stream natively.
     */
    fun selectOptimalLandscapeFullPreviewSizes(
        supportedSizes: List<Size>,
        targetLandscapeRatio: Float,
        nativeSensorRatio: Float = 4f / 3f
    ): List<Size> {
        if (supportedSizes.isEmpty()) return emptyList()
        val safeTarget = targetLandscapeRatio.coerceIn(1.33f, 2.35f)
        if (safeTarget < 1.50f) {
            return selectOptimalNativePhotoSizes(supportedSizes, nativeSensorRatio, maxSafePixels = 4_000_000L)
        }

        fun Size.longEdge(): Int = max(width, height)
        fun Size.shortEdge(): Int = min(width, height).coerceAtLeast(1)
        fun Size.longShortRatio(): Float = longEdge().toFloat() / shortEdge().toFloat()
        fun Size.pixels(): Long = width.toLong() * height.toLong()
        fun Size.isNearlySquare(): Boolean = abs(longShortRatio() - 1.0f) <= 0.06f

        val nonSquare = supportedSizes.filterNot { it.isNearlySquare() }
        if (nonSquare.isEmpty()) return supportedSizes

        // Prefer standard high-res preview candidates (at least 720p-class width) closest to target wide ratio
        val exactWide = nonSquare
            .filter { abs(it.longShortRatio() - safeTarget) <= 0.14f && it.longEdge() >= 1280 }
            .sortedWith(
                compareByDescending<Size> { it.pixels() }
                    .thenBy { abs(it.longShortRatio() - safeTarget) }
            )
        val otherWide = nonSquare
            .filter {
                it !in exactWide &&
                    it.longShortRatio() >= 1.60f &&
                    it.longShortRatio() <= safeTarget + 0.16f &&
                    it.longEdge() >= 1280
            }
            .sortedWith(
                compareBy<Size> { abs(it.longShortRatio() - safeTarget) }
                    .thenByDescending { it.pixels() }
            )
        val remaining = nonSquare
            .filter { it !in exactWide && it !in otherWide }
            .sortedByDescending { it.pixels() }

        return buildList {
            addAll(exactWide)
            addAll(otherWide)
            addAll(remaining)
        }.distinct().ifEmpty { supportedSizes }
    }

    /**
     * Builds an orientation-agnostic CameraX [ResolutionSelector] for still photography that
     * preserves full native sensor framing and maximum suitable resolution in both Portrait and Landscape.
     */
    fun buildNativePhotoResolutionSelector(
        sensorLongShortRatio: Float = 4f / 3f,
        maxSafePixels: Long = 24_000_000L
    ): ResolutionSelector {
        val aspectStrategy = if (sensorLongShortRatio >= 1.55f) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .setResolutionFilter { supportedSizes, _ ->
                selectOptimalNativePhotoSizes(
                    supportedSizes = supportedSizes,
                    sensorLongShortRatio = sensorLongShortRatio,
                    maxSafePixels = maxSafePixels
                )
            }
            .build()
    }

    /**
     * Builds a CameraX [ResolutionSelector] specifically for Landscape + Full still photography
     * that dynamically selects the camera's highest-quality full-width wide landscape JPEG stream
     * (e.g. `4000 × 1800` 20:9 on supported hardware, falling back cleanly to full-width 16:9 or 4:3).
     */
    fun buildLandscapeFullPhotoResolutionSelector(
        targetLandscapeRatio: Float,
        nativeSensorRatio: Float = 4f / 3f,
        maxSafePixels: Long = 24_000_000L
    ): ResolutionSelector {
        val aspectStrategy = if (targetLandscapeRatio >= 1.50f) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .setResolutionFilter { supportedSizes, _ ->
                selectOptimalLandscapeFullPhotoSizes(
                    supportedSizes = supportedSizes,
                    targetLandscapeRatio = targetLandscapeRatio,
                    nativeSensorRatio = nativeSensorRatio,
                    maxSafePixels = maxSafePixels
                )
            }
            .build()
    }

    /**
     * Builds a CameraX [ResolutionSelector] for live Preview matching the active capture sensor
     * aspect ratio (native 4:3 for Photo mode, 16:9 for Video mode) so viewfinder framing matches
     * final saved output 1:1 with zero hidden FOV discrepancy.
     */
    fun buildNativePreviewResolutionSelector(
        sensorLongShortRatio: Float = 4f / 3f,
        isVideoMode: Boolean = false
    ): ResolutionSelector {
        val aspectStrategy = if (isVideoMode || sensorLongShortRatio >= 1.55f) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()
    }

    /**
     * Builds a CameraX [ResolutionSelector] for live Preview in Landscape + Full photo mode
     * matching the wide landscape capture stream aspect ratio.
     */
    fun buildLandscapeFullPreviewResolutionSelector(
        targetLandscapeRatio: Float,
        nativeSensorRatio: Float = 4f / 3f
    ): ResolutionSelector {
        val aspectStrategy = if (targetLandscapeRatio >= 1.50f) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .setResolutionFilter { supportedSizes, _ ->
                selectOptimalLandscapeFullPreviewSizes(
                    supportedSizes = supportedSizes,
                    targetLandscapeRatio = targetLandscapeRatio,
                    nativeSensorRatio = nativeSensorRatio
                )
            }
            .build()
    }

    /**
     * Resolves the effective `long / short` aspect ratio of the live preview stream so
     * [CameraOutputFormatEngine.computeEdgeToEdgePreviewTransform] scales the viewfinder
     * accurately without double-zooming when a native wide preview stream (e.g., 20:9 `1920×864`)
     * is selected for Landscape + Full mode.
     */
    fun resolveEffectivePreviewAspectRatio(
        context: Context,
        isFrontCamera: Boolean,
        isVideoMode: Boolean,
        isLandscape: Boolean,
        cropMode: CameraCropMode,
        targetLandscapeFullRatio: Float,
        cameraInfo: CameraInfo? = null
    ): Float {
        val nativeRatio = resolveNativeSensorAspectRatio(
            context = context,
            isFrontCamera = isFrontCamera,
            isVideoMode = isVideoMode,
            cameraInfo = cameraInfo
        )
        if (isVideoMode || !isLandscape || cropMode != CameraCropMode.FULL || targetLandscapeFullRatio < 1.50f) {
            return nativeRatio
        }
        val rawPreviewSizes = queryCamera2PreviewSizes(context, isFrontCamera, cameraInfo)
        if (rawPreviewSizes.isEmpty()) return nativeRatio
        // Match CameraX's standard PREVIEW upper bound (1920x1080) when predicting the bound preview stream ratio
        val cameraXBounded = rawPreviewSizes
            .filter { max(it.width, it.height) <= 1920 && min(it.width, it.height) <= 1080 }
            .ifEmpty { rawPreviewSizes }
        val selected = selectOptimalLandscapeFullPreviewSizes(
            supportedSizes = cameraXBounded,
            targetLandscapeRatio = targetLandscapeFullRatio,
            nativeSensorRatio = nativeRatio
        ).firstOrNull() ?: return nativeRatio
        val longDim = max(selected.width, selected.height).toFloat()
        val shortDim = min(selected.width, selected.height).coerceAtLeast(1).toFloat()
        return (longDim / shortDim).coerceIn(1.20f, 2.35f)
    }

    private fun queryCamera2PreviewSizes(
        context: Context,
        isFrontCamera: Boolean,
        cameraInfo: CameraInfo? = null
    ): List<Size> {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return emptyList()
            val matchedCameraId = resolveActiveCameraId(context, isFrontCamera, cameraInfo) ?: return emptyList()
            val characteristics = cameraManager.getCameraCharacteristics(matchedCameraId)
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
            map.getOutputSizes(android.graphics.SurfaceTexture::class.java)?.toList().orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Retrieves all genuinely supported still-photo output resolutions from the active camera.
     * Deduplicates orientation variants, calculates megapixels, sorts descending by pixel count,
     * and tags the max available resolution.
     */
    fun getSupportedPhotoResolutions(
        context: Context,
        isFrontCamera: Boolean,
        cameraInfo: CameraInfo? = null
    ): List<CameraResolution> {
        val rawSizes = queryCamera2Sizes(context, isFrontCamera, isVideo = false, cameraInfo = cameraInfo)
        if (rawSizes.isEmpty()) {
            return getDefaultPhotoFallbackList()
        }

        // Normalize dimensions (maxWidth x minHeight) to deduplicate orientation flips
        val uniqueSizes = rawSizes.map { size ->
            val w = Math.max(size.width, size.height)
            val h = Math.min(size.width, size.height)
            Size(w, h)
        }.distinctBy { "${it.width}x${it.height}" }
            .sortedByDescending { it.width.toLong() * it.height }

        val maxPixels = uniqueSizes.firstOrNull()?.let { it.width.toLong() * it.height } ?: 0L

        return uniqueSizes.map { size ->
            val w = size.width
            val h = size.height
            val pixels = w.toLong() * h
            val mp = pixels / 1_000_000.0
            val mpText = String.format(Locale.US, "%.1f MP", mp)
            val isMax = (pixels == maxPixels && maxPixels > 0)

            CameraResolution(
                width = w,
                height = h,
                label = "$w × $h",
                megapixelsText = mpText,
                isMax = isMax,
                category = "Photo"
            )
        }
    }

    /**
     * Retrieves all genuinely supported video recording resolutions from the active camera & encoder capabilities.
     * Deduplicates orientation variants, sorts descending by pixel count, and assigns standard tags (4K, FHD, HD, SD).
     */
    fun getSupportedVideoResolutions(
        context: Context,
        isFrontCamera: Boolean,
        cameraInfo: CameraInfo? = null
    ): List<CameraResolution> {
        val rawSizes = queryCamera2Sizes(context, isFrontCamera, isVideo = true, cameraInfo = cameraInfo)
        if (rawSizes.isEmpty()) {
            return getDefaultVideoFallbackList()
        }

        val uniqueSizes = rawSizes.map { size ->
            val w = Math.max(size.width, size.height)
            val h = Math.min(size.width, size.height)
            Size(w, h)
        }.distinctBy { "${it.width}x${it.height}" }
            .sortedByDescending { it.width.toLong() * it.height }

        val maxPixels = uniqueSizes.firstOrNull()?.let { it.width.toLong() * it.height } ?: 0L

        return uniqueSizes.map { size ->
            val w = size.width
            val h = size.height
            val pixels = w.toLong() * h
            val tag = when {
                w >= 3840 && h >= 2160 -> "4K UHD • 30fps"
                w >= 2560 && h >= 1440 -> "2K QHD • 30fps"
                w >= 1920 && h >= 1080 -> "1080p FHD • 30/60fps"
                w >= 1280 && h >= 720 -> "720p HD • 30fps"
                else -> "SD • 30fps"
            }
            val isMax = (pixels == maxPixels && maxPixels > 0)

            CameraResolution(
                width = w,
                height = h,
                label = "$w × $h",
                megapixelsText = "",
                isMax = isMax,
                category = "Video",
                tag = tag
            )
        }
    }

    /**
     * Automatically selects the highest suitable full-native-sensor photo size supported by the active lens.
     *
     * Preserves the camera's full native sensor aspect ratio (e.g. 4:3 corner-to-corner, never silently cropping to 16:9)
     * while capping extreme >20MP raw buffers to keep capture ultra-fast and OOM-safe.
     */
    fun resolveBestAutomaticPhotoSize(
        context: Context,
        isFrontCamera: Boolean,
        isLandscape: Boolean,
        cameraInfo: CameraInfo? = null
    ): Size {
        val supported = getSupportedPhotoResolutions(context, isFrontCamera, cameraInfo)
        val sensorRatio = resolveNativeSensorAspectRatio(context, isFrontCamera, isVideoMode = false, cameraInfo = cameraInfo)
        val maxSafePixels = 24_000_000L // Up to 24MP native capture for crisp detail + safe memory

        val orderedSizes = selectOptimalNativePhotoSizes(
            supportedSizes = supported.map { Size(it.width, it.height) },
            sensorLongShortRatio = sensorRatio,
            maxSafePixels = maxSafePixels
        )
        val best = orderedSizes.firstOrNull() ?: Size(4000, 3000)

        val longEdge = Math.max(best.width, best.height)
        val shortEdge = Math.min(best.width, best.height)
        return if (isLandscape) Size(longEdge, shortEdge) else Size(shortEdge, longEdge)
    }

    /**
     * Automatically selects the highest suitable native video resolution supported by the active lens
     * (4K UHD -> 2K QHD -> 1080p FHD -> 720p HD -> SD).
     */
    fun resolveBestAutomaticVideoResolution(
        context: Context,
        isFrontCamera: Boolean,
        cameraInfo: CameraInfo? = null
    ): String {
        val supported = getSupportedVideoResolutions(context, isFrontCamera, cameraInfo)
        // Prefer standard high-definition 16:9 / native video sizes up to 4K UHD (3840x2160)
        val best = supported.firstOrNull { it.width <= 4096 && it.height <= 2160 }
            ?: supported.firstOrNull()
            ?: CameraResolution(1920, 1080, "1920 × 1080", "", isMax = true, category = "Video")
        return best.key
    }

    /**
     * Resolves the active camera sensor's native `long / short` aspect ratio so the live preview
     * `FIT_CENTER` frame and crop guides match the real captured output 1:1.
     */
    fun resolveNativeSensorAspectRatio(
        context: Context,
        isFrontCamera: Boolean,
        isVideoMode: Boolean,
        cameraInfo: CameraInfo? = null
    ): Float {
        if (isVideoMode) {
            val videoSizes = queryCamera2Sizes(context, isFrontCamera, isVideo = true, cameraInfo = cameraInfo)
            val bestVideo = videoSizes
                .map { Size(Math.max(it.width, it.height), Math.min(it.width, it.height)) }
                .filter { it.width <= 4096 && it.height <= 2160 && it.height > 0 }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
            if (bestVideo != null && bestVideo.height > 0) {
                return (bestVideo.width.toFloat() / bestVideo.height.toFloat()).coerceIn(1.2f, 2.2f)
            }
            return 16f / 9f
        }

        try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            val camId = resolveActiveCameraId(context, isFrontCamera, cameraInfo)
            if (cameraManager != null && camId != null) {
                val chars = cameraManager.getCameraCharacteristics(camId)
                val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                if (activeArray != null && activeArray.width() > 0 && activeArray.height() > 0) {
                    val longDim = Math.max(activeArray.width(), activeArray.height()).toFloat()
                    val shortDim = Math.min(activeArray.width(), activeArray.height()).toFloat()
                    return (longDim / shortDim).coerceIn(1.2f, 2.2f)
                }
            }
        } catch (ignored: Throwable) {}

        val photoSizes = queryCamera2Sizes(context, isFrontCamera, isVideo = false, cameraInfo = cameraInfo)
        val bestPhoto = photoSizes
            .map { Size(Math.max(it.width, it.height), Math.min(it.width, it.height)) }
            .filter { it.height > 0 && abs(it.width.toFloat() / it.height.toFloat() - 1.0f) > 0.06f }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
        if (bestPhoto != null && bestPhoto.height > 0) {
            return (bestPhoto.width.toFloat() / bestPhoto.height.toFloat()).coerceIn(1.2f, 2.2f)
        }
        return 4f / 3f
    }

    private fun queryCamera2Sizes(
        context: Context,
        isFrontCamera: Boolean,
        isVideo: Boolean,
        cameraInfo: CameraInfo? = null
    ): List<Size> {
        try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return emptyList()
            val matchedCameraId = resolveActiveCameraId(context, isFrontCamera, cameraInfo)

            if (matchedCameraId != null) {
                val characteristics = cameraManager.getCameraCharacteristics(matchedCameraId)
                val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                if (map != null) {
                    val sizes = if (isVideo) {
                        map.getOutputSizes(MediaRecorder::class.java)
                            ?: map.getOutputSizes(android.graphics.SurfaceTexture::class.java)
                    } else {
                        map.getOutputSizes(ImageFormat.JPEG)
                            ?: map.getOutputSizes(android.graphics.SurfaceTexture::class.java)
                    }
                    if (sizes != null && sizes.isNotEmpty()) {
                        return sizes.toList()
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to query Camera2 output sizes", e)
        }
        return emptyList()
    }

    private fun getDefaultPhotoFallbackList(): List<CameraResolution> {
        return listOf(
            CameraResolution(4000, 3000, "4000 × 3000", "12.0 MP", isMax = true),
            CameraResolution(3264, 2448, "3264 × 2448", "8.0 MP"),
            CameraResolution(2560, 1920, "2560 × 1920", "4.9 MP"),
            CameraResolution(2400, 1080, "2400 × 1080", "2.6 MP"),
            CameraResolution(1920, 1440, "1920 × 1440", "2.8 MP"),
            CameraResolution(1920, 1080, "1920 × 1080", "2.1 MP"),
            CameraResolution(1920, 864, "1920 × 864", "1.7 MP"),
            CameraResolution(1440, 1080, "1440 × 1080", "1.6 MP"),
            CameraResolution(1088, 1088, "1088 × 1088", "1.2 MP"),
            CameraResolution(1280, 720, "1280 × 720", "0.9 MP"),
            CameraResolution(960, 720, "960 × 720", "0.7 MP"),
            CameraResolution(720, 480, "720 × 480", "0.3 MP"),
            CameraResolution(640, 480, "640 × 480", "0.3 MP"),
            CameraResolution(640, 360, "640 × 360", "0.2 MP"),
            CameraResolution(352, 288, "352 × 288", "0.1 MP")
        )
    }

    private fun getDefaultVideoFallbackList(): List<CameraResolution> {
        return listOf(
            CameraResolution(3840, 2160, "3840 × 2160", "", isMax = true, category = "Video", tag = "4K UHD • 30fps"),
            CameraResolution(1920, 1080, "1920 × 1080", "", isMax = false, category = "Video", tag = "1080p FHD • 30/60fps"),
            CameraResolution(1280, 720, "1280 × 720", "", isMax = false, category = "Video", tag = "720p HD • 30fps"),
            CameraResolution(720, 480, "720 × 480", "", isMax = false, category = "Video", tag = "480p SD • 30fps"),
            CameraResolution(640, 480, "640 × 480", "", isMax = false, category = "Video", tag = "VGA • 30fps")
        )
    }

    val AVAILABLE_ASPECT_RATIOS: List<AspectRatioOption> = listOf(
        AspectRatioOption("4:3", "Standard (4:3)", "4:3", "Standard sensor frame • Max output resolution", isRecommendedForPhoto = true),
        AspectRatioOption("16:9", "Widescreen (16:9)", "16:9", "High-definition widescreen format", isRecommendedForVideo = true),
        AspectRatioOption("1:1", "Square (1:1)", "1:1", "Symmetrical square crop • Ideal for engineering reports"),
        AspectRatioOption("Full", "Full Screen", "Full", "Device full display aspect ratio")
    )

    fun calculateCropDetails(
        rawWidth: Int,
        rawHeight: Int,
        aspectRatioId: String,
        isLandscape: Boolean = false
    ): CroppedOutputInfo {
        val maxDim = Math.max(rawWidth, rawHeight)
        val minDim = Math.min(rawWidth, rawHeight)
        val w = if (isLandscape) maxDim else minDim
        val h = if (isLandscape) minDim else maxDim

        val targetRatio = when (aspectRatioId.lowercase(Locale.US)) {
            "1:1", "square" -> 1.0f
            "4:3", "standard" -> if (isLandscape) 4f / 3f else 3f / 4f
            "16:9", "widescreen" -> if (isLandscape) 16f / 9f else 9f / 16f
            "full", "full screen" -> if (isLandscape) 19.5f / 9f else 9f / 19.5f
            else -> if (isLandscape) 4f / 3f else 3f / 4f
        }

        val currentRatio = w.toFloat() / h.toFloat()
        val outW: Int
        val outH: Int
        if (Math.abs(currentRatio - targetRatio) < 0.02f || aspectRatioId.equals("Full", ignoreCase = true)) {
            outW = w
            outH = h
        } else if (currentRatio > targetRatio) {
            outH = h
            outW = (h * targetRatio).toInt().coerceIn(1, w)
        } else {
            outW = w
            outH = (w / targetRatio).toInt().coerceIn(1, h)
        }

        val rawPixels = w.toLong() * h
        val outPixels = outW.toLong() * outH
        val isCropped = rawPixels > 0 && outPixels < (rawPixels * 0.98)
        val cropPercent = if (rawPixels > 0) (((rawPixels - outPixels).toDouble() / rawPixels) * 100).toInt().coerceIn(0, 99) else 0

        val mp = outPixels / 1_000_000.0
        val mpText = String.format(Locale.US, "%.1f MP", mp)

        val cropDesc = if (isCropped) {
            "Center crop: $outW × $outH ($cropPercent% trimmed)"
        } else {
            "Full sensor: $w × $h (No crop)"
        }

        val estMb = (outPixels * 0.32) / (1024 * 1024)
        val estFileSize = String.format(Locale.US, "~%.1f MB", estMb.coerceAtLeast(0.3))

        return CroppedOutputInfo(
            outputWidth = outW,
            outputHeight = outH,
            outputMegapixelsText = mpText,
            isCropped = isCropped,
            cropPercent = cropPercent,
            cropDescription = cropDesc,
            estimatedFileSize = estFileSize
        )
    }

    fun getPhotoBadgeText(resolutionStr: String, aspectRatioStr: String): String {
        val parts = resolutionStr.split("x", "×").mapNotNull { it.trim().toIntOrNull() }
        val mpText = if (parts.size == 2) {
            val mp = (parts[0].toLong() * parts[1]) / 1_000_000.0
            if (mp >= 1.0) String.format(Locale.US, "%.0fMP", mp) else String.format(Locale.US, "%.1fMP", mp)
        } else "12MP"
        val ratioLabel = when (aspectRatioStr.lowercase(Locale.US)) {
            "1:1", "square" -> "1:1"
            "4:3", "standard" -> "4:3"
            "16:9", "widescreen" -> "16:9"
            "full", "full screen" -> "Full"
            else -> aspectRatioStr
        }
        return "$ratioLabel • $mpText"
    }

    fun getVideoBadgeText(videoResolutionStr: String, aspectRatioStr: String): String {
        val parts = videoResolutionStr.split("x", "×").mapNotNull { it.trim().toIntOrNull() }
        val maxDim = if (parts.size == 2) Math.max(parts[0], parts[1]) else 1920
        val qualityTag = when {
            maxDim >= 3840 -> "4K"
            maxDim >= 2560 -> "2K"
            maxDim >= 1920 -> "1080p"
            maxDim >= 1280 -> "720p"
            else -> "SD"
        }
        val ratioLabel = when (aspectRatioStr.lowercase(Locale.US)) {
            "1:1", "square" -> "1:1"
            "4:3", "standard" -> "4:3"
            "16:9", "widescreen" -> "16:9"
            "full", "full screen" -> "Full"
            else -> aspectRatioStr
        }
        return "$ratioLabel • $qualityTag"
    }
}

