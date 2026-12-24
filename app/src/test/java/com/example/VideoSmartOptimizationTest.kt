package com.example

import android.app.Application
import android.media.MediaCodecInfo
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraQualityEngine
import com.example.model.CameraCropMode
import com.example.model.CameraSettings
import com.example.model.OutputQualityPreset
import com.example.ui.MainViewModel
import com.example.video.VideoEncoderOptimizer
import com.example.video.VideoEncoderOptimizer.CodecCandidate
import com.example.video.VideoEncodingMode
import com.example.video.VideoExportMethod
import com.example.video.VideoExportStrategySelector
import com.example.video.VideoSceneComplexity
import android.os.Looper
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VideoSmartOptimizationTest {

    @Test
    fun encoderSelection_prefersHardwareHevc_fallsBackToHardwareAvc_thenSoftwareAvc() {
        val hwHevc = CodecCandidate(
            name = "c2.qti.hevc.encoder",
            mimeType = VideoEncoderOptimizer.MIME_HEVC,
            isHardware = true,
            supportsSizeAndFps = true,
            supportsVbr = true,
            supportedProfiles = setOf(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain),
            minBitrateBps = 500_000,
            maxBitrateBps = 60_000_000
        )
        val hwAvc = CodecCandidate(
            name = "c2.qti.avc.encoder",
            mimeType = VideoEncoderOptimizer.MIME_AVC,
            isHardware = true,
            supportsSizeAndFps = true,
            supportsVbr = true,
            supportedProfiles = setOf(
                MediaCodecInfo.CodecProfileLevel.AVCProfileMain,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
            ),
            minBitrateBps = 500_000,
            maxBitrateBps = 50_000_000
        )
        val swAvc = CodecCandidate(
            name = "c2.android.avc.encoder",
            mimeType = VideoEncoderOptimizer.MIME_AVC,
            isHardware = false,
            supportsSizeAndFps = true,
            supportsVbr = false
        )

        // 1. Hardware HEVC preferred when supported
        val selectedHevc = VideoEncoderOptimizer.pickBestEncoderCandidate(
            candidates = listOf(swAvc, hwAvc, hwHevc),
            preferHevc = true
        )
        assertEquals("c2.qti.hevc.encoder", selectedHevc.codecName)
        assertEquals(VideoEncoderOptimizer.MIME_HEVC, selectedHevc.mimeType)
        assertTrue(selectedHevc.isHardwareAccelerated)
        assertTrue(selectedHevc.supportsVbr)
        assertEquals(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, selectedHevc.preferredProfile)

        // 2. Falls back to hardware AVC when HEVC unavailable or disabled
        val selectedAvc = VideoEncoderOptimizer.pickBestEncoderCandidate(
            candidates = listOf(swAvc, hwAvc, hwHevc.copy(supportsSizeAndFps = false)),
            preferHevc = true
        )
        assertEquals("c2.qti.avc.encoder", selectedAvc.codecName)
        assertEquals(VideoEncoderOptimizer.MIME_AVC, selectedAvc.mimeType)
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCProfileHigh, selectedAvc.preferredProfile)

        val forcedAvc = VideoEncoderOptimizer.pickBestEncoderCandidate(
            candidates = listOf(swAvc, hwAvc, hwHevc),
            preferHevc = false
        )
        assertEquals("c2.qti.avc.encoder", forcedAvc.codecName)

        // 3. Software AVC fallback when hardware unavailable
        val selectedSw = VideoEncoderOptimizer.pickBestEncoderCandidate(
            candidates = listOf(hwAvc.copy(supportsSizeAndFps = false), swAvc),
            preferHevc = true
        )
        assertEquals("c2.android.avc.encoder", selectedSw.codecName)
        assertFalse(selectedSw.isHardwareAccelerated)
        assertNull(selectedSw.preferredProfile)

        assertTrue(VideoEncoderOptimizer.isSoftwareCodecName("c2.android.hevc.encoder"))
        assertTrue(VideoEncoderOptimizer.isSoftwareCodecName("OMX.google.h264.encoder"))
        assertFalse(VideoEncoderOptimizer.isSoftwareCodecName("c2.qti.hevc.encoder"))
    }

    @Test
    fun adaptiveBitrate_scalesByResolutionFpsCodecComplexity_andProtectsQualityFloors() {
        val resolutions = listOf(
            3840 to 2160, // 4K
            1920 to 1080, // 1080p
            1280 to 720,  // 720p
            854 to 480    // 480p
        )
        var prevBps = Int.MAX_VALUE
        for ((w, h) in resolutions) {
            val avc30 = CameraQualityEngine.resolveEffectiveVideoBitrate(
                videoWidth = w,
                videoHeight = h,
                fps = 30,
                qualityPreset = OutputQualityPreset.HIGH,
                sizeOptimizationEnabled = true,
                codecMimeType = VideoEncoderOptimizer.MIME_AVC
            )
            val hevc30 = CameraQualityEngine.resolveEffectiveVideoBitrate(
                videoWidth = w,
                videoHeight = h,
                fps = 30,
                qualityPreset = OutputQualityPreset.HIGH,
                sizeOptimizationEnabled = true,
                codecMimeType = VideoEncoderOptimizer.MIME_HEVC
            )
            val hevc60 = CameraQualityEngine.resolveEffectiveVideoBitrate(
                videoWidth = w,
                videoHeight = h,
                fps = 60,
                qualityPreset = OutputQualityPreset.HIGH,
                sizeOptimizationEnabled = true,
                codecMimeType = VideoEncoderOptimizer.MIME_HEVC
            )
            assertTrue("Higher resolution must keep strictly higher bitrate ($w x $h)", avc30 < prevBps)
            assertTrue("HEVC must be meaningfully smaller than AVC at $w x $h", hevc30 < (avc30 * 0.78).toInt())
            assertTrue("60fps must retain higher bitrate than 30fps at $w x $h", hevc60 > hevc30)
            prevBps = avc30
        }

        // Scene complexity ordering at 1080p 30fps
        val simple = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.HIGH, true, VideoSceneComplexity.SIMPLE
        )
        val normal = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.HIGH, true, VideoSceneComplexity.NORMAL
        )
        val lowLight = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.HIGH, true, VideoSceneComplexity.LOW_LIGHT
        )
        val fastMotion = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.HIGH, true, VideoSceneComplexity.DETAILED_OR_FAST_MOTION
        )
        assertTrue(simple < normal)
        assertTrue(normal < lowLight)
        assertTrue(lowLight < fastMotion)

        // Perceptual floor protects road texture/text overlays even on SMALLER_SIZE + SIMPLE
        val floored4k = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            3840, 2160, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.SMALLER_SIZE, true, VideoSceneComplexity.SIMPLE
        )
        assertTrue("4K AVC must never drop below crisp 8 Mbps floor", floored4k >= 8_000_000)

        // Anti-bloat cap prevents inflating an already-compact 3 Mbps 1080p source
        val capped = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.HIGH, true,
            VideoSceneComplexity.NORMAL, sourceBitrateBps = 3_000_000L
        )
        assertTrue("Optimized target must stay below compact source bitrate", capped <= 3_000_000)

        // Low-light GOP tightens to 1s; normal/simple uses 2s for better efficiency
        assertEquals(2, VideoSceneComplexity.SIMPLE.recommendedGopSeconds)
        assertEquals(2, VideoSceneComplexity.NORMAL.recommendedGopSeconds)
        assertEquals(1, VideoSceneComplexity.LOW_LIGHT.recommendedGopSeconds)
    }

    @Test
    fun fileSizeComparison_demonstratesSubstantialReductionAtEquivalentResolutionAndFps() {
        val typicalOem1080p30Bps = 18_000_000L // typical camera HAL default H.264 bitrate
        val hevcEfficient1080p30 = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_HEVC, OutputQualityPreset.BALANCED, true,
            VideoSceneComplexity.NORMAL, sourceBitrateBps = typicalOem1080p30Bps
        )
        val avcBalanced1080p30 = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            1920, 1080, 30, VideoEncoderOptimizer.MIME_AVC, OutputQualityPreset.HIGH, true,
            VideoSceneComplexity.NORMAL, sourceBitrateBps = typicalOem1080p30Bps
        )
        val savingsHevcPct = 100.0 * (typicalOem1080p30Bps - hevcEfficient1080p30) / typicalOem1080p30Bps
        val savingsAvcPct = 100.0 * (typicalOem1080p30Bps - avcBalanced1080p30) / typicalOem1080p30Bps
        assertTrue("HEVC Efficient must save >70% vs 18 Mbps OEM default (actual=$savingsHevcPct%)", savingsHevcPct > 70.0)
        assertTrue("AVC Balanced must save >70% vs 18 Mbps OEM default (actual=$savingsAvcPct%)", savingsAvcPct > 70.0)

        val typicalOem4k30Bps = 45_000_000L
        val hevcBalanced4k30 = VideoEncoderOptimizer.calculateAdaptiveBitrateBps(
            3840, 2160, 30, VideoEncoderOptimizer.MIME_HEVC, OutputQualityPreset.HIGH, true,
            VideoSceneComplexity.NORMAL, sourceBitrateBps = typicalOem4k30Bps
        )
        assertTrue("4K HEVC Balanced must shrink 45 Mbps source by >65%", hevcBalanced4k30 < typicalOem4k30Bps * 0.35)
    }

    @Test
    fun audioOptimization_selectsEfficientAacTargetsAndPreservesStandardTracks() {
        assertEquals(96_000, VideoEncoderOptimizer.resolveOptimalAudioBitrateBps(1))
        assertEquals(128_000, VideoEncoderOptimizer.resolveOptimalAudioBitrateBps(2))

        // Standard CameraX AAC recordings stay lossless passthrough
        assertFalse(VideoEncoderOptimizer.shouldOptimizeAudioTrack(VideoEncoderOptimizer.MIME_AAC, 128_000, 2))
        assertFalse(VideoEncoderOptimizer.shouldOptimizeAudioTrack(VideoEncoderOptimizer.MIME_AAC, 96_000, 1))
        // Oversized AAC gets flagged for optimization
        assertTrue(VideoEncoderOptimizer.shouldOptimizeAudioTrack(VideoEncoderOptimizer.MIME_AAC, 320_000, 2))
        assertTrue(VideoEncoderOptimizer.shouldOptimizeAudioTrack(VideoEncoderOptimizer.MIME_AAC, 192_000, 1))
        // Non-AAC tracks left untouched for playback safety
        assertFalse(VideoEncoderOptimizer.shouldOptimizeAudioTrack("audio/amr-wb", 256_000, 1))
    }

    @Test
    fun strategySelector_routesSizeOptimizationOnlyWhenEnabledAndWorthwhile() {
        // Default OFF keeps instant DIRECT_STREAM_COPY
        val offPlan = VideoExportStrategySelector.selectPlan(
            displayWidth = 1920,
            displayHeight = 1080,
            sourceRotationDegrees = 0,
            cropMode = CameraCropMode.FULL,
            hasRealtimeOverlay = true,
            requireOverlayBurnIn = false,
            enableSmartSizeOptimization = false,
            sourceBitrateBps = 20_000_000L,
            sourceVideoMime = VideoEncoderOptimizer.MIME_AVC,
            sourceFps = 30,
            qualityPreset = OutputQualityPreset.HIGH,
            hevcSupportedOnDevice = true
        )
        assertEquals(VideoExportMethod.DIRECT_STREAM_COPY, offPlan.method)
        assertFalse(offPlan.isSizeOptimization)

        // ON with bloated 20 Mbps 1080p source triggers smart GPU transcode keeping exact 1920x1080
        val optPlan = VideoExportStrategySelector.selectPlan(
            displayWidth = 1920,
            displayHeight = 1080,
            sourceRotationDegrees = 0,
            cropMode = CameraCropMode.FULL,
            hasRealtimeOverlay = true,
            requireOverlayBurnIn = false,
            enableSmartSizeOptimization = true,
            sourceBitrateBps = 20_000_000L,
            sourceVideoMime = VideoEncoderOptimizer.MIME_AVC,
            sourceFps = 30,
            qualityPreset = OutputQualityPreset.HIGH,
            hevcSupportedOnDevice = true
        )
        assertEquals(VideoExportMethod.HARDWARE_GPU_TRANSCODE, optPlan.method)
        assertTrue(optPlan.isSizeOptimization)
        assertEquals(1920, optPlan.outputDisplayWidth)
        assertEquals(1080, optPlan.outputDisplayHeight)
        assertTrue(optPlan.reason.contains("HEVC"))

        // ON with already-compact 2.2 Mbps HEVC source skips re-encoding for instant save
        val alreadyCompactPlan = VideoExportStrategySelector.selectPlan(
            displayWidth = 1920,
            displayHeight = 1080,
            sourceRotationDegrees = 0,
            cropMode = CameraCropMode.FULL,
            hasRealtimeOverlay = true,
            requireOverlayBurnIn = false,
            enableSmartSizeOptimization = true,
            sourceBitrateBps = 2_200_000L,
            sourceVideoMime = VideoEncoderOptimizer.MIME_HEVC,
            sourceFps = 30,
            qualityPreset = OutputQualityPreset.HIGH,
            hevcSupportedOnDevice = true
        )
        assertEquals(VideoExportMethod.DIRECT_STREAM_COPY, alreadyCompactPlan.method)
        assertFalse(alreadyCompactPlan.isSizeOptimization)
    }

    @Test
    fun encodingModeMapping_andMainViewModelSnapshot_reflectUserSettings() {
        assertEquals(
            VideoEncodingMode.HIGH_QUALITY,
            VideoEncodingMode.fromCameraSettings(OutputQualityPreset.MAXIMUM, false)
        )
        assertEquals(
            VideoEncodingMode.BALANCED,
            VideoEncodingMode.fromCameraSettings(OutputQualityPreset.HIGH, true)
        )
        assertEquals(
            VideoEncodingMode.EFFICIENT_SIZE,
            VideoEncodingMode.fromCameraSettings(OutputQualityPreset.BALANCED, true)
        )

        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = MainViewModel(app)
        viewModel.saveCameraSettingsSilent(
            CameraSettings(
                videoQualityPreset = OutputQualityPreset.BALANCED,
                videoOutputSizeOptimization = true,
                videoFps = 60
            )
        )
        runBlocking {
            withTimeout(5_000L) {
                while (
                    viewModel.cameraSettings.value.videoFps != 60 ||
                    viewModel.cameraSettings.value.videoQualityPreset != OutputQualityPreset.BALANCED ||
                    !viewModel.cameraSettings.value.videoOutputSizeOptimization
                ) {
                    shadowOf(Looper.getMainLooper()).idle()
                    kotlinx.coroutines.delay(25L)
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        val snap = viewModel.createCurrentSnapshot()
        assertNotNull(snap)
        assertEquals(OutputQualityPreset.BALANCED, snap.videoQualityPreset)
        assertTrue(snap.videoOutputSizeOptimization)
        assertEquals(60, snap.targetVideoFps)
    }
}
