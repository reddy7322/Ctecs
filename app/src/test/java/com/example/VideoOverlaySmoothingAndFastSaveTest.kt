package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.model.CaptureSnapshot
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.model.SmartDirectionState
import com.example.model.DirectionDetectionState
import com.example.model.TravelChainageDirection
import com.example.overlay.OverlayRenderer
import com.example.overlay.VideoChainageSmoother
import com.example.overlay.VideoOverlayProcessor
import com.example.video.VideoExportMethod
import com.example.video.VideoExportStrategySelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VideoOverlaySmoothingAndFastSaveTest {

    private fun makeSnapshot(
        timestampMs: Long,
        videoElapsedMs: Long? = null,
        chainageMetres: Long,
        lat: Double = 29.5000,
        lng: Double = 77.7000,
        speedMps: Float? = 20f,
        bearing: Float? = 0f,
        direction: TravelChainageDirection = TravelChainageDirection.FORWARD,
        side: String = "LHS",
        source: ChainageSource = ChainageSource.KMZ,
        alignmentId: String = "NH-58-MAIN",
        correctionPointInfo: String? = null,
        calibrationOffsetMm: Long? = null,
        isManual: Boolean = false,
        isGpsRetained: Boolean = false,
        isUncertain: Boolean = false,
        locationNull: Boolean = false
    ): CaptureSnapshot {
        val mm = chainageMetres * Chainage.MILLIMETRES_PER_METRE
        val match = ChainageMatchResult(
            chainage = Chainage.fromMillimetres(mm),
            preciseChainageMillimetres = mm,
            confidence = if (isUncertain) MatchConfidence.LOW else MatchConfidence.HIGH,
            detectedSide = side,
            source = source,
            matchedAlignmentId = alignmentId,
            correctionPointInfo = correctionPointInfo,
            calibrationOffsetMillimetres = calibrationOffsetMm,
            isManual = isManual,
            isUncertain = isUncertain,
            travelDirection = direction,
            smartDirectionState = SmartDirectionState(
                detectionState = if (side == "RHS") {
                    DirectionDetectionState.RHS_CONFIRMED
                } else {
                    DirectionDetectionState.LHS_CONFIRMED
                },
                confirmedSide = side,
                isIncreasingChainage = direction == TravelChainageDirection.FORWARD
            )
        )
        return CaptureSnapshot(
            timestamp = timestampMs,
            videoElapsedMs = videoElapsedMs,
            location = if (locationNull) null else GeoPoint(lat, lng, 250.0),
            lastValidLocation = GeoPoint(lat, lng, 250.0),
            locationName = "Roorkee, Uttarakhand",
            gpsAccuracy = 3.5f,
            bearing = bearing,
            lastValidBearing = bearing,
            isGpsRetained = isGpsRetained,
            matchResult = match,
            projectProfile = ProjectProfile(highwayId = "NH-58", packageSection = "Pkg-2", roadSide = RoadSide.LHS),
            overlayConfig = OverlayConfig(showMapInset = false, showLogo = false),
            speedMps = speedMps,
            isVideoCapture = true
        )
    }

    @Test
    fun `smoother interpolates continuously forward without jumps and maintains monotonic progression`() {
        val smoother = VideoChainageSmoother()
        val t0 = 1_000_000L
        smoother.ingestSnapshot(makeSnapshot(t0, chainageMetres = 10_000L, speedMps = 20f, direction = TravelChainageDirection.FORWARD), t0)

        val midBeforeNextFix = smoother.peekDisplayChainageMetres(t0 + 500L)
        assertTrue("Expected forward interpolation between fixes, got $midBeforeNextFix", midBeforeNextFix in 10_008L..10_012L)

        // Second fix at +1000ms moves 20m forward smoothly
        val s1 = makeSnapshot(t0 + 1_000L, chainageMetres = 10_020L, lat = 29.50018, speedMps = 20f, direction = TravelChainageDirection.FORWARD)
        smoother.ingestSnapshot(s1, t0 + 1_000L)
        val afterSecondFix = smoother.peekDisplayChainageMetres(t0 + 1_000L)
        assertTrue("Should stay monotonic and smooth, got $afterSecondFix", afterSecondFix in 10_018L..10_021L)

        // Minor backward GPS noise (-1.5m) while moving forward must NOT flicker backward
        val noisy = makeSnapshot(t0 + 1_500L, chainageMetres = 10_019L, lat = 29.50017, speedMps = 20f, direction = TravelChainageDirection.FORWARD)
        smoother.ingestSnapshot(noisy, t0 + 1_500L)
        val afterNoise = smoother.peekDisplayChainageMetres(t0 + 1_500L)
        assertTrue("Minor backward jitter must not step backward (got $afterNoise vs $afterSecondFix)", afterNoise >= afterSecondFix)
    }

    @Test
    fun `smoother interpolates continuously in reverse direction and suppresses backward flicker`() {
        val smoother = VideoChainageSmoother()
        val t0 = 2_000_000L
        smoother.ingestSnapshot(makeSnapshot(t0, chainageMetres = 50_000L, speedMps = 15f, direction = TravelChainageDirection.REVERSE, side = "RHS"), t0)

        val mid = smoother.peekDisplayChainageMetres(t0 + 1_000L)
        assertTrue("Expected decreasing reverse chainage, got $mid", mid in 49_983L..49_987L)

        // Minor opposite noise (+1m) must not bounce chainage upward during reverse travel
        val s1 = makeSnapshot(t0 + 1_000L, chainageMetres = 49_985L, speedMps = 15f, direction = TravelChainageDirection.REVERSE, side = "RHS")
        smoother.ingestSnapshot(s1, t0 + 1_000L)
        val prev = smoother.peekDisplayChainageMetres(t0 + 1_000L)

        val noisyUp = makeSnapshot(t0 + 1_300L, chainageMetres = 49_986L, speedMps = 15f, direction = TravelChainageDirection.REVERSE, side = "RHS")
        smoother.ingestSnapshot(noisyUp, t0 + 1_300L)
        val afterNoise = smoother.peekDisplayChainageMetres(t0 + 1_300L)
        assertTrue("Minor opposite jitter during reverse travel must not increase (got $afterNoise vs $prev)", afterNoise <= prev)
    }

    @Test
    fun `smoother dead-bands stationary GPS fluctuations`() {
        val smoother = VideoChainageSmoother()
        val t0 = 3_000_000L
        smoother.ingestSnapshot(makeSnapshot(t0, chainageMetres = 12_500L, speedMps = 0.1f, direction = TravelChainageDirection.STATIONARY), t0)

        smoother.ingestSnapshot(makeSnapshot(t0 + 1_000L, chainageMetres = 12_501L, speedMps = 0.1f, direction = TravelChainageDirection.STATIONARY), t0 + 1_000L)
        assertEquals(12_500L, smoother.peekDisplayChainageMetres(t0 + 1_000L))
        assertEquals(12_500L, smoother.peekDisplayChainageMetres(t0 + 5_000L))
    }

    @Test
    fun `smoother and post-processor snap cleanly across real chainage equation jumps`() {
        val smoother = VideoChainageSmoother()
        val t0 = 4_000_000L
        val beforeEq = makeSnapshot(t0, videoElapsedMs = 0L, chainageMetres = 10_500L, speedMps = 20f)
        val afterEq = makeSnapshot(
            t0 + 1_000L,
            videoElapsedMs = 1_000L,
            chainageMetres = 12_000L,
            speedMps = 20f,
            correctionPointInfo = "EQ-10+500->12+000"
        )

        smoother.ingestSnapshot(beforeEq, t0)
        smoother.ingestSnapshot(afterEq, t0 + 1_000L)
        assertEquals(12_000L, smoother.peekDisplayChainageMetres(t0 + 1_000L))
        assertEquals(1L, smoother.totalSnappedCorrections)

        // Post-processor must NOT fabricate 11+250 midpoint across the equation discontinuity
        val midSnap = VideoOverlayProcessor.getSnapshotAtTime(
            timeline = listOf(beforeEq, afterEq),
            defaultSnapshot = beforeEq,
            msFromStart = 500L
        )
        assertEquals(12_000L, midSnap.matchResult.chainage?.metres)
        val earlySnap = VideoOverlayProcessor.getSnapshotAtTime(
            timeline = listOf(beforeEq, afterEq),
            defaultSnapshot = beforeEq,
            msFromStart = 200L
        )
        assertEquals(10_500L, earlySnap.matchResult.chainage?.metres)
    }

    @Test
    fun `smoother freezes last reliable chainage during GPS loss and caps extrapolation`() {
        val smoother = VideoChainageSmoother()
        val t0 = 5_000_000L
        val live = makeSnapshot(t0, chainageMetres = 20_000L, speedMps = 25f, direction = TravelChainageDirection.FORWARD)
        smoother.ingestSnapshot(live, t0)

        // Even without another fix, extrapolation MUST stop at MAX_EXTRAPOLATION_MS
        val atCap = smoother.peekDisplayChainageMetres(t0 + VideoChainageSmoother.MAX_EXTRAPOLATION_MS)
        val wellPastCap = smoother.peekDisplayChainageMetres(t0 + 30_000L)
        assertEquals("Extrapolation must remain bounded at MAX_EXTRAPOLATION_MS", atCap, wellPastCap)

        // Explicit GPS loss holds reliable location/chainage and marks retained
        val lost = makeSnapshot(t0 + 1_000L, chainageMetres = 20_000L, locationNull = true, isGpsRetained = true, isUncertain = true)
        smoother.ingestSnapshot(lost, t0 + 1_000L)
        val sampled = smoother.sampleForFrame(lost, t0 + 5_000L)
        assertTrue(sampled.isGpsRetained)
        assertNotNull(sampled.location)
        assertEquals(20_000L, sampled.matchResult.chainage?.metres)
    }

    @Test
    fun `long duration binary search lookup returns exact interpolated chainage quickly`() {
        val baseWall = 10_000_000L
        val count = 10_000
        val timeline = (0 until count).map { i ->
            makeSnapshot(
                timestampMs = baseWall + i * 1_000L,
                videoElapsedMs = i * 1_000L,
                chainageMetres = 100_000L + i * 15L,
                speedMps = 15f
            )
        }
        val startNs = System.nanoTime()
        val mid = VideoOverlayProcessor.getSnapshotAtTime(timeline, timeline.first(), 5_432_500L)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val expectedMetres = 100_000L + (5_432L * 15L) + 8L // rounded midpoint of 15m step
        assertEquals(expectedMetres, mid.matchResult.chainage?.metres)
        assertTrue("Binary search lookup should be instant (<25ms), took ${elapsedMs}ms", elapsedMs < 25.0)
    }

    @Test
    fun `same filesystem atomic move reduces required free space estimate`() {
        val fileBytes = 100L * 1024L * 1024L // 100 MB
        val copyNeed = VideoExportStrategySelector.estimateRequiredSpaceBytes(
            sourceFileSizeBytes = fileBytes,
            method = VideoExportMethod.DIRECT_STREAM_COPY,
            publishToMediaStore = true,
            sameFilesystemMove = false
        )
        val moveNeed = VideoExportStrategySelector.estimateRequiredSpaceBytes(
            sourceFileSizeBytes = fileBytes,
            method = VideoExportMethod.DIRECT_STREAM_COPY,
            publishToMediaStore = true,
            sameFilesystemMove = true
        )
        assertTrue("Atomic rename should need far less space ($moveNeed vs $copyNeed)", moveNeed < copyNeed)

        val localOnlyMoveNeed = VideoExportStrategySelector.estimateRequiredSpaceBytes(
            sourceFileSizeBytes = fileBytes,
            method = VideoExportMethod.DIRECT_STREAM_COPY,
            publishToMediaStore = false,
            sameFilesystemMove = true
        )
        assertEquals(VideoExportStrategySelector.MIN_STORAGE_HEADROOM_BYTES, localOnlyMoveNeed)
    }

    @Test
    fun `overlay renderer handles repeated video frame draws with cached paints without error`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var maxMs = 0.0
        for (i in 0 until 5) {
            val snap = makeSnapshot(1_000_000L + i * 1_000L, chainageMetres = 15_000L + i * 18L)
            val t0 = System.nanoTime()
            OverlayRenderer.drawOverlayOnCanvas(app, canvas, 1280, 720, snap, isVideoFrame = true)
            val dt = (System.nanoTime() - t0) / 1_000_000.0
            if (dt > maxMs) maxMs = dt
        }
        assertFalse(bitmap.isRecycled)
        bitmap.recycle()
    }
}
