package com.example.video

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import com.example.model.OutputQualityPreset
import kotlin.math.roundToInt

/**
 * User-facing smart video file-size profile mapped onto the existing [OutputQualityPreset]
 * and [com.example.model.CameraSettings.videoOutputSizeOptimization] fields so no schema
 * migration is required and existing defaults stay intact.
 */
enum class VideoEncodingMode(
    val title: String,
    val shortLabel: String,
    val subtitle: String,
    val qualityPreset: OutputQualityPreset,
    val sizeOptimizationEnabled: Boolean,
    val preferHevc: Boolean,
    val keyframeIntervalSeconds: Int
) {
    EFFICIENT_SIZE(
        title = "Efficient Size",
        shortLabel = "Efficient",
        subtitle = "Smaller files with sharp road & overlay detail",
        qualityPreset = OutputQualityPreset.BALANCED,
        sizeOptimizationEnabled = true,
        preferHevc = true,
        keyframeIntervalSeconds = 2
    ),
    BALANCED(
        title = "Balanced",
        shortLabel = "Balanced",
        subtitle = "Smart balance of compact size & visual quality",
        qualityPreset = OutputQualityPreset.HIGH,
        sizeOptimizationEnabled = true,
        preferHevc = true,
        keyframeIntervalSeconds = 2
    ),
    HIGH_QUALITY(
        title = "High Quality",
        shortLabel = "High Quality",
        subtitle = "Prioritize maximum detail with larger file size",
        qualityPreset = OutputQualityPreset.MAXIMUM,
        sizeOptimizationEnabled = false,
        preferHevc = true,
        keyframeIntervalSeconds = 1
    );

    companion object {
        fun fromCameraSettings(
            preset: OutputQualityPreset,
            sizeOptimizationEnabled: Boolean
        ): VideoEncodingMode = when {
            !sizeOptimizationEnabled && preset == OutputQualityPreset.MAXIMUM -> HIGH_QUALITY
            sizeOptimizationEnabled && (preset == OutputQualityPreset.BALANCED || preset == OutputQualityPreset.SMALLER_SIZE) -> EFFICIENT_SIZE
            sizeOptimizationEnabled -> BALANCED
            preset == OutputQualityPreset.HIGH -> BALANCED
            else -> EFFICIENT_SIZE
        }
    }
}

/**
 * Optional scene complexity characteristics used to adapt bitrate targets so complex
 * scenes (detailed asphalt, fast vehicle motion, low-light noise) retain crisp detail
 * while simpler scenes avoid wasting bitrate.
 */
enum class VideoSceneComplexity(val bitrateMultiplier: Double, val recommendedGopSeconds: Int) {
    SIMPLE(bitrateMultiplier = 0.85, recommendedGopSeconds = 2),
    NORMAL(bitrateMultiplier = 1.00, recommendedGopSeconds = 2),
    DETAILED_OR_FAST_MOTION(bitrateMultiplier = 1.22, recommendedGopSeconds = 2),
    LOW_LIGHT(bitrateMultiplier = 1.15, recommendedGopSeconds = 1)
}

/**
 * Selected hardware or software encoder candidate and capabilities for a given resolution & FPS.
 */
data class SelectedVideoEncoder(
    val codecName: String?,
    val mimeType: String,
    val isHardwareAccelerated: Boolean,
    val supportsVbr: Boolean,
    val preferredProfile: Int?,
    val minBitrateBps: Int,
    val maxBitrateBps: Int
)

/**
 * Complete resolved encoding parameters applied to a [MediaCodec] video encoder and audio path.
 */
data class ResolvedVideoEncodingConfig(
    val encoder: SelectedVideoEncoder,
    val width: Int,
    val height: Int,
    val fps: Int,
    val targetBitrateBps: Int,
    val bitrateMode: Int?,
    val keyframeIntervalSeconds: Int,
    val sceneComplexity: VideoSceneComplexity,
    val targetAudioBitrateBps: Int,
    val shouldUseHevc: Boolean
) {
    val estimatedSizeMbPerMinute: Double
        get() = ((targetBitrateBps + targetAudioBitrateBps).toDouble() / 8.0 * 60.0) / (1024.0 * 1024.0)
}

/**
 * Pure JVM-testable codec/bitrate/audio optimization engine with real [MediaCodecList] probing
 * on Android devices.
 *
 * Priorities:
 * 1. Never silently reduce selected resolution or frame rate.
 * 2. Prefer hardware-accelerated H.265/HEVC when compatible; fall back cleanly to H.264/AVC.
 * 3. Use Variable Bitrate (VBR) and efficient profiles where supported.
 * 4. Keep adaptive bitrate above perceptual quality floors to prevent blocking/blur.
 * 5. Never inflate already-compact recordings when optimizing file size.
 */
object VideoEncoderOptimizer {

    private const val TAG = "VideoEncoderOptimizer"

    const val MIME_HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC // "video/hevc"
    const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC   // "video/avc"
    const val MIME_AAC = MediaFormat.MIMETYPE_AUDIO_AAC   // "audio/mp4a-latm"

    /** HEVC typically achieves equivalent visual quality at ~68% of H.264's bitrate. */
    const val HEVC_BITRATE_EFFICIENCY_FACTOR = 0.68

    /** Default GOP length (seconds) for smaller files with responsive seeking. */
    const val DEFAULT_KEYFRAME_INTERVAL_SEC = 2

    /** Minimum threshold ratio: skip re-encoding if source bitrate is within 1.20x of target. */
    const val REENCODE_SAVINGS_THRESHOLD_RATIO = 1.20

    /** Audio bitrate targets for clear speech & ambient road audio without bloat. */
    const val AUDIO_TARGET_MONO_BPS = 96_000
    const val AUDIO_TARGET_STEREO_BPS = 128_000
    const val AUDIO_PASSTHROUGH_MAX_BPS = 192_000

    /**
     * Checks whether a codec name represents a software-only Android implementation.
     */
    fun isSoftwareCodecName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("c2.android.") ||
            lower.startsWith("omx.google.") ||
            lower.startsWith("omx.ffmpeg.") ||
            lower.contains(".sw.") ||
            lower.contains("software")
    }

    /**
     * Estimates perceptual target bitrate (bps) using resolution, frame rate, codec efficiency,
     * quality preset, size-optimization flag, and scene complexity.
     *
     * Floors prevent excessive compression artifacts on road textures, signs, and overlays;
     * ceilings avoid bloated files that add size without visible gain.
     */
    fun calculateAdaptiveBitrateBps(
        width: Int,
        height: Int,
        fps: Int,
        mimeType: String,
        qualityPreset: OutputQualityPreset,
        sizeOptimizationEnabled: Boolean,
        sceneComplexity: VideoSceneComplexity = VideoSceneComplexity.NORMAL,
        sourceBitrateBps: Long = 0L,
        encoderMinBps: Int = 500_000,
        encoderMaxBps: Int = 50_000_000
    ): Int {
        val safeW = width.coerceAtLeast(320)
        val safeH = height.coerceAtLeast(240)
        val pixels = safeW.toLong() * safeH.toLong()
        val safeFps = fps.coerceIn(15, 60)

        // Frame-rate scaling anchored at 30fps (60fps needs ~1.40x, not 2.0x, due to inter-frame prediction)
        val baseBitsPerPixelAt30 = 3.0
        val fpsFactor = when {
            safeFps >= 55 -> 1.40
            safeFps >= 45 -> 1.25
            safeFps <= 24 -> 0.88
            else -> 1.0
        }

        // Codec efficiency multiplier (HEVC saves ~32% bitrate at equivalent perceptual quality)
        val isHevc = mimeType.equals(MIME_HEVC, ignoreCase = true)
        val codecFactor = if (isHevc) HEVC_BITRATE_EFFICIENCY_FACTOR else 1.0

        val presetFactor = qualityPreset.videoBitrateMultiplier.toDouble()
        val optFactor = if (sizeOptimizationEnabled) 0.78 else 1.0
        val complexityFactor = sceneComplexity.bitrateMultiplier

        val rawBps = (pixels * baseBitsPerPixelAt30 * fpsFactor * codecFactor * presetFactor * optFactor * complexityFactor).toLong()

        // Resolution-aware perceptual floor so text overlays & road cracks never turn blocky
        val perceptualFloorBps = resolvePerceptualFloorBps(pixels, isHevc, safeFps)
        val perceptualCeilingBps = resolvePerceptualCeilingBps(pixels, isHevc, safeFps)

        var target = rawBps.coerceIn(perceptualFloorBps, perceptualCeilingBps)

        // Anti-bloat guard: when optimizing or transcoding an existing file, never exceed ~96% of a
        // valid source bitrate (preserves quality while preventing pointless file inflation).
        if (sourceBitrateBps > 400_000L && sizeOptimizationEnabled) {
            val cappedToSource = (sourceBitrateBps * 0.96).toLong()
            if (cappedToSource in perceptualFloorBps..target) {
                target = cappedToSource
            }
        } else if (sourceBitrateBps > 400_000L && target > (sourceBitrateBps * 1.10).toLong()) {
            target = (sourceBitrateBps * 1.05).toLong().coerceAtLeast(perceptualFloorBps)
        }

        val safeMin = encoderMinBps.coerceAtLeast(500_000).toLong()
        val safeMax = encoderMaxBps.coerceAtLeast(safeMin.toInt()).toLong()
        return target.coerceIn(safeMin, safeMax).toInt()
    }

    private fun resolvePerceptualFloorBps(pixels: Long, isHevc: Boolean, fps: Int): Long {
        val avcBaseFloor = when {
            pixels >= 7_500_000L -> 8_000_000L  // 4K UHD
            pixels >= 3_000_000L -> 4_500_000L  // 1440p QHD
            pixels >= 1_800_000L -> 2_200_000L  // 1080p FHD
            pixels >= 800_000L -> 1_300_000L    // 720p HD
            else -> 800_000L                    // 480p SD
        }
        val codecAdjusted = if (isHevc) (avcBaseFloor * HEVC_BITRATE_EFFICIENCY_FACTOR).toLong() else avcBaseFloor
        val fpsAdjusted = if (fps >= 55) (codecAdjusted * 1.25).toLong() else codecAdjusted
        return fpsAdjusted
    }

    private fun resolvePerceptualCeilingBps(pixels: Long, isHevc: Boolean, fps: Int): Long {
        val avcBaseCeil = when {
            pixels >= 7_500_000L -> 36_000_000L // 4K UHD
            pixels >= 3_000_000L -> 20_000_000L // 1440p QHD
            pixels >= 1_800_000L -> 12_000_000L // 1080p FHD
            pixels >= 800_000L -> 6_500_000L    // 720p HD
            else -> 3_500_000L                  // 480p SD
        }
        val codecAdjusted = if (isHevc) (avcBaseCeil * 0.75).toLong() else avcBaseCeil
        val fpsAdjusted = if (fps >= 55) (codecAdjusted * 1.35).toLong() else codecAdjusted
        return fpsAdjusted
    }

    /**
     * Resolves an efficient AAC audio bitrate keeping speech & environmental sound clear.
     */
    fun resolveOptimalAudioBitrateBps(channelCount: Int): Int {
        return if (channelCount <= 1) AUDIO_TARGET_MONO_BPS else AUDIO_TARGET_STEREO_BPS
    }

    /**
     * Returns true if an existing audio track bitrate is unnecessarily high and benefits from
     * AAC-LC optimization; false when direct lossless stream copy is optimal.
     */
    fun shouldOptimizeAudioTrack(mimeType: String, bitrateBps: Int, channelCount: Int): Boolean {
        val isAac = mimeType.equals(MIME_AAC, ignoreCase = true)
        if (!isAac && mimeType.startsWith("audio/")) return false // Avoid risky transcode of exotic audio
        if (bitrateBps <= 0) return false
        val maxEfficient = if (channelCount <= 1) 144_000 else AUDIO_PASSTHROUGH_MAX_BPS
        return bitrateBps > maxEfficient
    }

    /**
     * Estimates scene complexity conservatively from source video characteristics when optimizing
     * an already-recorded video without expensive extra decode passes.
     */
    fun estimateSceneComplexityFromSource(
        width: Int,
        height: Int,
        fps: Int,
        sourceBitrateBps: Long,
        sourceMimeType: String
    ): VideoSceneComplexity {
        if (sourceBitrateBps <= 0L || width <= 0 || height <= 0) {
            return VideoSceneComplexity.NORMAL
        }
        val isSourceHevc = sourceMimeType.equals(MIME_HEVC, ignoreCase = true)
        // Normalize effective bits-per-pixel-per-second relative to AVC
        val effectiveBps = if (isSourceHevc) sourceBitrateBps / HEVC_BITRATE_EFFICIENCY_FACTOR else sourceBitrateBps.toDouble()
        val bppPerFrame = effectiveBps / (width.toDouble() * height.toDouble() * fps.coerceIn(15, 60).toDouble())
        return when {
            bppPerFrame >= 0.24 -> VideoSceneComplexity.DETAILED_OR_FAST_MOTION
            bppPerFrame in 0.01..0.055 -> VideoSceneComplexity.SIMPLE
            else -> VideoSceneComplexity.NORMAL
        }
    }

    /**
     * Determines whether an unmodified recorded MP4 should undergo smart size optimization
     * rather than instant direct stream copy.
     *
     * Returns true ONLY when optimization is explicitly enabled AND the source file is
     * meaningfully larger than the efficient target bitrate (avoiding pointless re-encoding
     * and preserving instant saves whenever a recording is already compact).
     */
    fun shouldOptimizeUnmodifiedRecording(
        sizeOptimizationEnabled: Boolean,
        sourceBitrateBps: Long,
        sourceMimeType: String,
        width: Int,
        height: Int,
        fps: Int,
        qualityPreset: OutputQualityPreset,
        hevcSupportedOnDevice: Boolean
    ): Boolean {
        if (!sizeOptimizationEnabled) return false
        if (sourceBitrateBps <= 500_000L || width <= 0 || height <= 0) return false

        val targetMime = if (hevcSupportedOnDevice) MIME_HEVC else MIME_AVC
        val complexity = estimateSceneComplexityFromSource(width, height, fps, sourceBitrateBps, sourceMimeType)
        val targetBps = calculateAdaptiveBitrateBps(
            width = width,
            height = height,
            fps = fps,
            mimeType = targetMime,
            qualityPreset = qualityPreset,
            sizeOptimizationEnabled = true,
            sceneComplexity = complexity,
            sourceBitrateBps = sourceBitrateBps
        )
        val thresholdBps = (targetBps.toDouble() * REENCODE_SAVINGS_THRESHOLD_RATIO).toLong()
        return sourceBitrateBps > thresholdBps
    }

    /**
     * Lightweight descriptor used by pure JVM selection tests without requiring Android [MediaCodecInfo].
     */
    data class CodecCandidate(
        val name: String,
        val mimeType: String,
        val isHardware: Boolean,
        val supportsSizeAndFps: Boolean,
        val supportsVbr: Boolean,
        val supportedProfiles: Set<Int> = emptySet(),
        val minBitrateBps: Int = 500_000,
        val maxBitrateBps: Int = 50_000_000
    )

    /**
     * Pure deterministic encoder selector:
     * 1. Hardware HEVC (when [preferHevc] is true)
     * 2. Hardware AVC
     * 3. Software AVC fallback (never forces incompatible codecs)
     */
    fun pickBestEncoderCandidate(
        candidates: List<CodecCandidate>,
        preferHevc: Boolean,
        preferSoftware: Boolean = false
    ): SelectedVideoEncoder {
        val viable = candidates.filter { it.supportsSizeAndFps }

        fun toSelected(c: CodecCandidate): SelectedVideoEncoder {
            val profile = selectBestProfile(c.mimeType, c.supportedProfiles)
            return SelectedVideoEncoder(
                codecName = c.name,
                mimeType = c.mimeType,
                isHardwareAccelerated = c.isHardware,
                supportsVbr = c.supportsVbr,
                preferredProfile = profile,
                minBitrateBps = c.minBitrateBps.coerceAtLeast(500_000),
                maxBitrateBps = c.maxBitrateBps.coerceAtLeast(c.minBitrateBps.coerceAtLeast(500_000))
            )
        }

        if (preferSoftware) {
            viable.firstOrNull { !it.isHardware && it.mimeType.equals(MIME_AVC, ignoreCase = true) }
                ?.let { return toSelected(it) }
        }

        if (preferHevc && !preferSoftware) {
            viable.firstOrNull { it.isHardware && it.mimeType.equals(MIME_HEVC, ignoreCase = true) }
                ?.let { return toSelected(it) }
        }

        viable.firstOrNull { it.isHardware && it.mimeType.equals(MIME_AVC, ignoreCase = true) }
            ?.let { return toSelected(it) }

        viable.firstOrNull { it.mimeType.equals(MIME_AVC, ignoreCase = true) }
            ?.let { return toSelected(it) }

        return SelectedVideoEncoder(
            codecName = null,
            mimeType = MIME_AVC,
            isHardwareAccelerated = false,
            supportsVbr = false,
            preferredProfile = null,
            minBitrateBps = 500_000,
            maxBitrateBps = 50_000_000
        )
    }

    private fun selectBestProfile(mimeType: String, supportedProfiles: Set<Int>): Int? {
        return when {
            mimeType.equals(MIME_HEVC, ignoreCase = true) -> when {
                supportedProfiles.contains(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain) ->
                    MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                else -> null
            }
            mimeType.equals(MIME_AVC, ignoreCase = true) -> when {
                supportedProfiles.contains(MediaCodecInfo.CodecProfileLevel.AVCProfileHigh) ->
                    MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                supportedProfiles.contains(MediaCodecInfo.CodecProfileLevel.AVCProfileMain) ->
                    MediaCodecInfo.CodecProfileLevel.AVCProfileMain
                else -> null
            }
            else -> null
        }
    }

    /**
     * Probes real device [MediaCodecList] to select the best compatible hardware video encoder
     * for `[width] x [height] @ [fps]`.
     */
    fun selectBestDeviceVideoEncoder(
        width: Int,
        height: Int,
        fps: Int,
        preferHevc: Boolean = true,
        preferSoftware: Boolean = false
    ): SelectedVideoEncoder {
        val candidates = try {
            queryDeviceCodecCandidates(width, height, fps)
        } catch (t: Throwable) {
            Log.w(TAG, "MediaCodecList probe failed; using default AVC fallback: ${t.message}")
            emptyList()
        }
        return pickBestEncoderCandidate(
            candidates = candidates,
            preferHevc = preferHevc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N,
            preferSoftware = preferSoftware
        )
    }

    /**
     * Returns true if this device exposes a genuine hardware-accelerated H.265/HEVC encoder
     * supporting `[width] x [height] @ [fps]`.
     */
    fun isHardwareHevcSupported(width: Int, height: Int, fps: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        return try {
            queryDeviceCodecCandidates(width, height, fps).any {
                it.isHardware && it.supportsSizeAndFps && it.mimeType.equals(MIME_HEVC, ignoreCase = true)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun queryDeviceCodecCandidates(width: Int, height: Int, fps: Int): List<CodecCandidate> {
        val safeW = (width and 1.inv()).coerceAtLeast(16)
        val safeH = (height and 1.inv()).coerceAtLeast(16)
        val safeFps = fps.coerceIn(15, 60).toDouble()
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val out = mutableListOf<CodecCandidate>()

        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated && !info.isSoftwareOnly
            } else {
                !isSoftwareCodecName(info.name)
            }

            for (mime in listOf(MIME_HEVC, MIME_AVC)) {
                if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) continue
                try {
                    val caps = info.getCapabilitiesForType(mime)
                    val videoCaps = caps.videoCapabilities ?: continue
                    val sizeAndFpsOk = try {
                        videoCaps.areSizeAndRateSupported(safeW, safeH, safeFps) ||
                            videoCaps.areSizeAndRateSupported(safeH, safeW, safeFps)
                    } catch (_: Throwable) {
                        videoCaps.isSizeSupported(safeW, safeH) || videoCaps.isSizeSupported(safeH, safeW)
                    }
                    val supportsVbr = try {
                        caps.encoderCapabilities?.isBitrateModeSupported(
                            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                        ) == true
                    } catch (_: Throwable) {
                        false
                    }
                    val bitrateRange = try {
                        videoCaps.bitrateRange
                    } catch (_: Throwable) {
                        null
                    }
                    val profiles = caps.profileLevels?.map { it.profile }?.toSet().orEmpty()

                    out.add(
                        CodecCandidate(
                            name = info.name,
                            mimeType = mime,
                            isHardware = isHw,
                            supportsSizeAndFps = sizeAndFpsOk,
                            supportsVbr = supportsVbr,
                            supportedProfiles = profiles,
                            minBitrateBps = bitrateRange?.lower ?: 500_000,
                            maxBitrateBps = bitrateRange?.upper ?: 50_000_000
                        )
                    )
                } catch (_: Throwable) {
                    // Ignore malformed OEM codec descriptors
                }
            }
        }
        return out
    }

    /**
     * Resolves the full encoding configuration (codec, profile, VBR, bitrate, GOP, audio target)
     * preserving the exact selected `[width] x [height] @ [fps]`.
     */
    fun resolveEncodingConfig(
        width: Int,
        height: Int,
        fps: Int,
        qualityPreset: OutputQualityPreset,
        sizeOptimizationEnabled: Boolean,
        preferHevc: Boolean = true,
        preferSoftware: Boolean = false,
        sourceBitrateBps: Long = 0L,
        sourceMimeType: String = "",
        audioChannelCount: Int = 2,
        sceneComplexityOverride: VideoSceneComplexity? = null
    ): ResolvedVideoEncodingConfig {
        val safeW = (width and 1.inv()).coerceAtLeast(16)
        val safeH = (height and 1.inv()).coerceAtLeast(16)
        val safeFps = fps.coerceIn(15, 60)

        val encoder = selectBestDeviceVideoEncoder(
            width = safeW,
            height = safeH,
            fps = safeFps,
            preferHevc = preferHevc,
            preferSoftware = preferSoftware
        )
        val complexity = sceneComplexityOverride ?: estimateSceneComplexityFromSource(
            width = safeW,
            height = safeH,
            fps = safeFps,
            sourceBitrateBps = sourceBitrateBps,
            sourceMimeType = sourceMimeType
        )
        val targetBitrate = calculateAdaptiveBitrateBps(
            width = safeW,
            height = safeH,
            fps = safeFps,
            mimeType = encoder.mimeType,
            qualityPreset = qualityPreset,
            sizeOptimizationEnabled = sizeOptimizationEnabled,
            sceneComplexity = complexity,
            sourceBitrateBps = sourceBitrateBps,
            encoderMinBps = encoder.minBitrateBps,
            encoderMaxBps = encoder.maxBitrateBps
        )
        val gopSeconds = if (!sizeOptimizationEnabled && qualityPreset == OutputQualityPreset.MAXIMUM) {
            1
        } else {
            complexity.recommendedGopSeconds
        }
        val bitrateMode = if (encoder.supportsVbr) {
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
        } else {
            null
        }
        return ResolvedVideoEncodingConfig(
            encoder = encoder,
            width = safeW,
            height = safeH,
            fps = safeFps,
            targetBitrateBps = targetBitrate,
            bitrateMode = bitrateMode,
            keyframeIntervalSeconds = gopSeconds,
            sceneComplexity = complexity,
            targetAudioBitrateBps = resolveOptimalAudioBitrateBps(audioChannelCount),
            shouldUseHevc = encoder.mimeType.equals(MIME_HEVC, ignoreCase = true)
        )
    }

    /**
     * Instantiates the chosen [MediaCodec] encoder with safe fallback to MIME default creation.
     */
    fun createEncoder(selected: SelectedVideoEncoder): MediaCodec {
        if (!selected.codecName.isNullOrBlank()) {
            try {
                return MediaCodec.createByCodecName(selected.codecName)
            } catch (e: Throwable) {
                Log.w(TAG, "Failed creating ${selected.codecName}; falling back to MIME ${selected.mimeType}: ${e.message}")
            }
        }
        return MediaCodec.createEncoderByType(selected.mimeType)
    }

    /**
     * Builds an optimized [MediaFormat] preserving exact resolution & FPS while applying VBR,
     * efficient profile, and smart keyframe interval when supported by the encoder.
     */
    fun buildOptimizedVideoFormat(
        config: ResolvedVideoEncodingConfig,
        colorFormat: Int = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
        includeProfile: Boolean = true
    ): MediaFormat {
        return MediaFormat.createVideoFormat(config.encoder.mimeType, config.width, config.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, config.targetBitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.keyframeIntervalSeconds)
            if (config.bitrateMode != null) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, config.bitrateMode)
            }
            if (includeProfile && config.encoder.preferredProfile != null) {
                setInteger(MediaFormat.KEY_PROFILE, config.encoder.preferredProfile)
            }
        }
    }
}
