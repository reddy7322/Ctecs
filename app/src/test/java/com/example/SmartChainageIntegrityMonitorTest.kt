package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.geo.KmzCalibrationEngine
import com.example.geo.SmartChainageIntegrityMonitor
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageIntegrityDiagnosticEvent
import com.example.model.ChainageMatchResult
import com.example.model.ChainageProgressionTrend
import com.example.model.ChainageSource
import com.example.model.DirectionDetectionState
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.GpsAccuracyLevel
import com.example.model.IntegrityEventCategory
import com.example.model.IntegrityStatus
import com.example.model.KmzManualCalibration
import com.example.model.ManualChainageCalibrationState
import com.example.model.ManualChainageMode
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartDirectionState
import com.example.model.TravelChainageDirection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartChainageIntegrityMonitorTest {

    private val baseLat = 17.3000
    private val baseLng = 78.5000
    private val degLatPerMetre = 1.0 / 111_194.9266

    private lateinit var monitor: SmartChainageIntegrityMonitor
    private lateinit var route: RouteData
    private lateinit var alignment: RouteAlignment

    @Before
    fun setUp() {
        monitor = SmartChainageIntegrityMonitor()
        KmzCalibrationEngine.clearAnchorCache()
        route = buildRoute(startChainageM = 130_000L, lengthM = 45_000L)
        alignment = route.alignments.first()
    }

    private fun buildRoute(
        routeId: String = "route-integrity-nh",
        startChainageM: Long = 130_000L,
        lengthM: Long = 45_000L,
        decreasing: Boolean = false
    ): RouteData {
        val points = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        var d = 0L
        while (d <= lengthM) {
            val pt = GeoPoint(baseLat + d * degLatPerMetre, baseLng)
            points.add(pt)
            val chM = if (decreasing) startChainageM - d else startChainageM + d
            val ch = Chainage(chM)
            markers.add(RouteMarker("m-$d", ch.format(), ch, pt))
            d += 500L
        }
        val align = RouteAlignment(
            id = "align-main",
            name = "Main Highway CL",
            points = points,
            direction = if (decreasing) "DECREASING" else "INCREASING"
        )
        val endChainageM = if (decreasing) startChainageM - lengthM else startChainageM + lengthM
        return RouteData(
            id = routeId,
            name = "NH Integrity Test Corridor",
            fileName = "$routeId.kmz",
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds(baseLat, baseLat + lengthM * degLatPerMetre, baseLng - 0.01, baseLng + 0.01),
            startChainage = Chainage(minOf(startChainageM, endChainageM)),
            endChainage = Chainage(maxOf(startChainageM, endChainageM)),
            selectedAlignmentId = align.id
        )
    }

    private fun pointAtMetres(metresFromStart: Double): GeoPoint =
        GeoPoint(baseLat + metresFromStart * degLatPerMetre, baseLng)

    private fun locFix(
        metresFromStart: Double,
        timeMs: Long,
        accuracy: Float = 4.0f,
        speedMps: Float? = 15f,
        status: LocationStatus = LocationStatus.READY
    ): LocationState = LocationState(
        point = pointAtMetres(metresFromStart),
        accuracy = accuracy,
        speed = speedMps,
        bearing = 0f,
        status = status,
        lastFixTime = timeMs
    )

    private fun kmzMatch(
        origM: Long,
        displayedM: Long = origM,
        distAlongM: Double = (origM - 130_000L).toDouble(),
        accuracy: Float = 4.0f,
        source: ChainageSource = ChainageSource.KMZ,
        confidence: MatchConfidence = MatchConfidence.HIGH,
        direction: TravelChainageDirection = TravelChainageDirection.FORWARD,
        calibrationCode: String? = null,
        calibrationOffsetMm: Long? = null,
        smartDirectionState: SmartDirectionState? = null
    ): ChainageMatchResult = ChainageMatchResult(
        chainage = Chainage(displayedM),
        rawUncorrectedChainage = Chainage(origM),
        preciseChainageMillimetres = displayedM * Chainage.MILLIMETRES_PER_METRE,
        rawPreciseChainageMillimetres = origM * Chainage.MILLIMETRES_PER_METRE,
        projectedPoint = pointAtMetres(distAlongM),
        gpsAccuracy = accuracy,
        confidence = confidence,
        matchedAlignmentId = alignment.id,
        matchedAlignmentName = alignment.name,
        source = source,
        distanceAlongAlignmentMetres = distAlongM,
        travelDirection = direction,
        calibrationCode = calibrationCode,
        calibrationOffsetMillimetres = calibrationOffsetMm,
        smartDirectionState = smartDirectionState
    )

    // Scenarios 1 & 2: Normal forward and normal reverse GPS movement
    @Test
    fun scenarios1And2_normalForwardAndReverseMovement_reportNormalWithoutWarnings() {
        val t0 = 1_700_000_000_000L
        // Normal forward: 15 m/s over 2 s = 30 m per step
        val f1 = monitor.evaluate(
            locationState = locFix(35_000.0, t0, speedMps = 15f),
            matchResult = kmzMatch(165_000L, direction = TravelChainageDirection.FORWARD),
            routeData = route,
            nowMs = t0
        )
        assertEquals(IntegrityStatus.NORMAL, f1.result.status)
        assertNull(f1.diagnosticEvent)

        val f2 = monitor.evaluate(
            locationState = locFix(35_030.0, t0 + 2_000L, speedMps = 15f),
            matchResult = kmzMatch(165_030L, direction = TravelChainageDirection.FORWARD),
            routeData = route,
            nowMs = t0 + 2_000L
        )
        assertEquals(IntegrityStatus.NORMAL, f2.result.status)
        assertNull(f2.result.issue)
        assertNull(f2.diagnosticEvent)

        // Normal reverse movement on fresh monitor: decreasing chainage with REVERSE travel
        monitor.reset()
        val r1 = monitor.evaluate(
            locationState = locFix(35_500.0, t0 + 10_000L, speedMps = 15f),
            matchResult = kmzMatch(165_500L, direction = TravelChainageDirection.REVERSE),
            routeData = route,
            nowMs = t0 + 10_000L
        )
        assertEquals(IntegrityStatus.NORMAL, r1.result.status)

        val r2 = monitor.evaluate(
            locationState = locFix(35_470.0, t0 + 12_000L, speedMps = 15f),
            matchResult = kmzMatch(165_470L, direction = TravelChainageDirection.REVERSE),
            routeData = route,
            nowMs = t0 + 12_000L
        )
        assertEquals(IntegrityStatus.NORMAL, r2.result.status)
        assertNull(r2.diagnosticEvent)
    }

    // Scenario 3: Sudden GPS / chainage jump (165+500 -> 166+850 = 1,350 m)
    @Test
    fun scenario3_suddenChainageJump1350m_triggersCriticalWhilePlausibleTravelDoesNot() {
        val t0 = 1_700_000_010_000L
        val m1 = kmzMatch(165_500L)
        monitor.evaluate(locFix(35_500.0, t0, speedMps = 12f), m1, route, nowMs = t0)

        // Jump 1,350 m in 2 seconds -> CRITICAL
        val mJump = kmzMatch(166_850L)
        val out = monitor.evaluate(
            locationState = locFix(35_524.0, t0 + 2_000L, speedMps = 12f),
            matchResult = mJump,
            routeData = route,
            nowMs = t0 + 2_000L
        )
        assertEquals(IntegrityStatus.CRITICAL, out.result.status)
        assertEquals(IntegrityEventCategory.CHAINAGE_JUMP, out.result.category)
        assertTrue(out.result.issue.orEmpty().contains("1,350 m"))
        assertNotNull(out.diagnosticEvent)
        // Strict read-only verification: original matchResult untouched
        assertEquals(166_850L, mJump.chainage?.metres)

        // Legitimate highway travel: 1,200 m over 40 s at 30 m/s -> NORMAL (no false alert!)
        monitor.reset()
        monitor.evaluate(locFix(35_500.0, t0, speedMps = 30f), kmzMatch(165_500L), route, nowMs = t0)
        val plausible = monitor.evaluate(
            locationState = locFix(36_700.0, t0 + 40_000L, speedMps = 30f),
            matchResult = kmzMatch(166_700L),
            routeData = route,
            nowMs = t0 + 40_000L
        )
        assertEquals(IntegrityStatus.NORMAL, plausible.result.status)
    }

    // Scenarios 4 & 5: Poor/degraded GPS accuracy & temporary GPS signal loss
    @Test
    fun scenarios4And5_gpsAccuracyAndTemporarySignalLoss_handledWithoutFalseCritical() {
        val t0 = 1_700_000_020_000L

        // Degraded accuracy (±18 m with 15 m threshold)
        val degraded = monitor.evaluate(
            locationState = locFix(35_000.0, t0, accuracy = 18f, status = LocationStatus.POOR_ACCURACY),
            matchResult = kmzMatch(165_000L, accuracy = 18f),
            routeData = route,
            preferredGpsAccuracyThresholdMetres = 15f,
            nowMs = t0
        )
        assertEquals(IntegrityStatus.WARNING, degraded.result.status)
        assertEquals(GpsAccuracyLevel.DEGRADED, degraded.result.gpsAccuracyLevel)
        assertEquals("GPS accuracy degraded – ±18 m", degraded.result.issue)
        assertNotNull(degraded.diagnosticEvent)

        // Poor accuracy (±48 m)
        val poor = monitor.evaluate(
            locationState = locFix(35_010.0, t0 + 2_000L, accuracy = 48f, status = LocationStatus.POOR_ACCURACY),
            matchResult = kmzMatch(165_010L, accuracy = 48f),
            routeData = route,
            preferredGpsAccuracyThresholdMetres = 15f,
            nowMs = t0 + 2_000L
        )
        assertEquals(IntegrityStatus.WARNING, poor.result.status)
        assertEquals(GpsAccuracyLevel.POOR, poor.result.gpsAccuracyLevel)
        assertEquals("GPS accuracy poor – ±48 m", poor.result.issue)

        // Temporary GPS loss -> UNAVAILABLE (never CRITICAL, never NORMAL)
        val lost = monitor.evaluate(
            locationState = LocationState(point = null, status = LocationStatus.STALE, lastFixTime = t0 + 2_000L),
            matchResult = kmzMatch(165_010L).copy(isGpsStaleOrUnavailable = true, gpsAvailabilityStatus = "GPS Stale"),
            routeData = route,
            nowMs = t0 + 5_000L
        )
        assertEquals(IntegrityStatus.UNAVAILABLE, lost.result.status)
        assertEquals(GpsAccuracyLevel.UNAVAILABLE, lost.result.gpsAccuracyLevel)
        assertEquals("Chainage integrity unavailable – GPS signal insufficient", lost.result.issue)
        assertNull(lost.diagnosticEvent)

        // Recovery 500 m down the road after tunnel/GPS loss -> baseline reset cleanly, NO false jump!
        val recovered = monitor.evaluate(
            locationState = locFix(35_510.0, t0 + 20_000L, accuracy = 4f),
            matchResult = kmzMatch(165_510L),
            routeData = route,
            nowMs = t0 + 20_000L
        )
        assertEquals(IntegrityStatus.NORMAL, recovered.result.status)
    }

    // Scenario 6: GPS movement inconsistent with chainage, direction mismatch, alignment no-match, legitimate U-turn
    @Test
    fun scenario6_gpsAndDirectionMismatches_detectedWithoutFalseAlertOnLegitimateTurn() {
        val t0 = 1_700_000_030_000L

        // 6a. Chainage changes 80 m while GPS barely moves (2 m) -> WARNING
        monitor.evaluate(locFix(35_000.0, t0, speedMps = 0.5f), kmzMatch(165_000L), route, nowMs = t0)
        val mismatchStatic = monitor.evaluate(
            locationState = locFix(35_002.0, t0 + 2_000L, speedMps = 0.5f),
            matchResult = kmzMatch(165_080L),
            routeData = route,
            nowMs = t0 + 2_000L
        )
        assertEquals(IntegrityStatus.WARNING, mismatchStatic.result.status)
        assertEquals(IntegrityEventCategory.GPS_CHAINAGE_MISMATCH, mismatchStatic.result.category)

        // 6b. Forward movement with unexpected reverse chainage change -> WARNING
        monitor.reset()
        monitor.evaluate(
            locFix(35_000.0, t0, speedMps = 15f),
            kmzMatch(165_000L, direction = TravelChainageDirection.FORWARD),
            route,
            nowMs = t0
        )
        val dirConflict = monitor.evaluate(
            locationState = locFix(35_040.0, t0 + 2_000L, speedMps = 15f),
            matchResult = kmzMatch(164_960L, direction = TravelChainageDirection.FORWARD),
            routeData = route,
            nowMs = t0 + 2_000L
        )
        assertEquals(IntegrityStatus.WARNING, dirConflict.result.status)
        assertEquals(IntegrityEventCategory.DIRECTION_MISMATCH, dirConflict.result.category)
        assertEquals("Forward movement detected with unexpected reverse chainage change", dirConflict.result.issue)

        // 6c. Legitimate direction transition (DIRECTION_CHANGING) -> NO false direction warning
        monitor.reset()
        monitor.evaluate(
            locFix(35_000.0, t0, speedMps = 10f),
            kmzMatch(165_000L, direction = TravelChainageDirection.FORWARD),
            route,
            nowMs = t0
        )
        val uTurnState = SmartDirectionState(
            detectionState = DirectionDetectionState.DIRECTION_CHANGING,
            chainageTrend = ChainageProgressionTrend.DECREASING
        )
        val legitTurn = monitor.evaluate(
            locationState = locFix(35_030.0, t0 + 3_000L, speedMps = 10f),
            matchResult = kmzMatch(164_970L, direction = TravelChainageDirection.FORWARD, smartDirectionState = uTurnState),
            routeData = route,
            nowMs = t0 + 3_000L
        )
        assertEquals(IntegrityStatus.NORMAL, legitTurn.result.status)

        // 6d. GPS unable to match selected KMZ alignment -> WARNING
        monitor.reset()
        val noMatch = monitor.evaluate(
            locationState = locFix(35_000.0, t0),
            matchResult = kmzMatch(165_000L, confidence = MatchConfidence.NO_MATCH),
            routeData = route,
            nowMs = t0
        )
        assertEquals(IntegrityStatus.WARNING, noMatch.result.status)
        assertEquals(IntegrityEventCategory.ALIGNMENT_MATCH, noMatch.result.category)
    }

    // Scenarios 7, 8, 9, 10, 11: Calibration range integrity (in-range, out-of-range CRITICAL, custom, full alignment, multiple)
    @Test
    fun scenarios7To11_calibrationRangeIntegrity_detectsViolationsAndRespectsCustomFullAndMultiple() {
        val t0 = 1_700_000_040_000L
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L, // +37 m, range 131+500..136+500
            calibrationCode = "CAL-01"
        )

        // Scenario 7: In-range & exact boundaries (131+500, 134+000, 136+500) -> NORMAL
        for ((idx, origM) in listOf(131_500L, 134_000L, 136_500L).withIndex()) {
            monitor.reset()
            val out = monitor.evaluate(
                locationState = locFix((origM - 130_000L).toDouble(), t0 + idx * 1_000L),
                matchResult = kmzMatch(
                    origM = origM,
                    displayedM = origM + 37L,
                    source = ChainageSource.CUSTOM_CORRECTION,
                    calibrationCode = "CAL-01",
                    calibrationOffsetMm = 37_000L
                ),
                routeData = route,
                calibrations = listOf(cal01),
                activeCalibration = cal01,
                nowMs = t0 + idx * 1_000L
            )
            assertEquals("Expected NORMAL inside range at $origM", IntegrityStatus.NORMAL, out.result.status)
            assertEquals("CAL-01", out.result.calibrationId)
            assertEquals("131+500 – 136+500", out.result.selectedRange)
        }

        // Scenario 8: Out-of-range correction applied (131+000, 136+501, 165+500) -> CRITICAL
        for ((idx, origM) in listOf(131_000L, 136_501L, 165_500L).withIndex()) {
            monitor.reset()
            val badMatch = kmzMatch(
                origM = origM,
                displayedM = origM + 37L,
                source = ChainageSource.CUSTOM_CORRECTION,
                calibrationCode = "CAL-01",
                calibrationOffsetMm = 37_000L
            )
            val out = monitor.evaluate(
                locationState = locFix((origM - 130_000L).toDouble(), t0 + 10_000L + idx * 1_000L),
                matchResult = badMatch,
                routeData = route,
                calibrations = listOf(cal01),
                activeCalibration = cal01,
                nowMs = t0 + 10_000L + idx * 1_000L
            )
            assertEquals("Expected CRITICAL outside range at $origM", IntegrityStatus.CRITICAL, out.result.status)
            assertEquals(IntegrityEventCategory.CALIBRATION_RANGE_VIOLATION, out.result.category)
            assertEquals(
                "CAL-01 correction outside selected range – ${Chainage(origM).format()}",
                out.result.issue
            )
            assertNotNull(out.diagnosticEvent)
            // Read-only check: monitor MUST NOT mutate the matchResult or calibration offset
            assertEquals(origM + 37L, badMatch.chainage?.metres)
            assertEquals(37L, cal01.offsetMetres)
        }

        // Scenario 9: Custom range (132+000 – 136+000)
        val calCustom = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            startChainageMetresOverride = 132_000L,
            endChainageMetresOverride = 136_000L,
            calibrationCode = "CAL-CUST"
        )
        monitor.reset()
        val custViolation = monitor.evaluate(
            locationState = locFix(1_900.0, t0 + 20_000L),
            matchResult = kmzMatch(
                origM = 131_900L,
                displayedM = 131_937L,
                source = ChainageSource.CUSTOM_CORRECTION,
                calibrationCode = "CAL-CUST",
                calibrationOffsetMm = 37_000L
            ),
            routeData = route,
            calibrations = listOf(calCustom),
            activeCalibration = calCustom,
            nowMs = t0 + 20_000L
        )
        assertEquals(IntegrityStatus.CRITICAL, custViolation.result.status)
        assertEquals("132+000 – 136+000", custViolation.result.selectedRange)

        // Scenario 10: Full Alignment range (130+000 – 175+000) -> 165+500 is NORMAL
        val calFull = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            startChainageMetresOverride = 130_000L,
            endChainageMetresOverride = 175_000L,
            calibrationCode = "CAL-FULL"
        )
        monitor.reset()
        val fullOk = monitor.evaluate(
            locationState = locFix(35_500.0, t0 + 30_000L),
            matchResult = kmzMatch(
                origM = 165_500L,
                displayedM = 165_537L,
                source = ChainageSource.CUSTOM_CORRECTION,
                calibrationCode = "CAL-FULL",
                calibrationOffsetMm = 37_000L
            ),
            routeData = route,
            calibrations = listOf(calFull),
            activeCalibration = calFull,
            nowMs = t0 + 30_000L
        )
        assertEquals(IntegrityStatus.NORMAL, fullOk.result.status)

        // Scenario 11: Multiple calibrations (CAL-01 & CAL-02) respected independently
        val cal02 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 166_515L,
            manualReferenceMetres = 166_500L, // -15 m, range 164+000..169+000
            calibrationCode = "CAL-02"
        )
        monitor.reset()
        val multiOk = monitor.evaluate(
            locationState = locFix(36_500.0, t0 + 40_000L),
            matchResult = kmzMatch(
                origM = 166_500L,
                displayedM = 166_485L,
                source = ChainageSource.CUSTOM_CORRECTION,
                calibrationCode = "CAL-02",
                calibrationOffsetMm = -15_000L
            ),
            routeData = route,
            calibrations = listOf(cal01, cal02),
            activeCalibration = cal02,
            nowMs = t0 + 40_000L
        )
        assertEquals(IntegrityStatus.NORMAL, multiOk.result.status)
        assertEquals("CAL-02", multiOk.result.calibrationId)
    }

    // Scenarios 12 & 13: Manual Chainage active protection & Manual Chainage reset
    @Test
    fun scenarios12And13_manualChainageProtectedAndResetResumesCleanly() {
        val t0 = 1_700_000_050_000L
        val manualState = ManualChainageCalibrationState(
            isActive = true,
            mode = ManualChainageMode.CONTINUE_STABLE,
            anchorChainageMetres = 174_250L,
            currentChainageMetres = 174_250L,
            anchorFormattedText = "174+250",
            travelDirection = TravelChainageDirection.FORWARD
        )
        val manualMatch = kmzMatch(
            origM = 135_000L,
            displayedM = 174_250L,
            source = ChainageSource.MANUAL
        ).copy(isManual = true)

        // Even though GPS/original is 135+000 and manual is 174+250, MANUAL mode is NORMAL (not an error!)
        val activeManual = monitor.evaluate(
            locationState = locFix(5_000.0, t0, accuracy = 4f),
            matchResult = manualMatch,
            routeData = route,
            manualState = manualState,
            nowMs = t0
        )
        assertEquals(IntegrityStatus.NORMAL, activeManual.result.status)
        assertTrue(activeManual.result.isManualModeActive)
        assertEquals("Manual Chainage Active – Automatic updates ignored", activeManual.result.issue)
        assertEquals(174_250L, activeManual.result.displayedChainage)
        assertNull(activeManual.diagnosticEvent)

        // Moving GPS while manual is active still does NOT trigger a chainage jump error,
        // while poor GPS accuracy IS still reported independently as WARNING
        val manualPoorGps = monitor.evaluate(
            locationState = locFix(8_000.0, t0 + 5_000L, accuracy = 22f, status = LocationStatus.POOR_ACCURACY),
            matchResult = manualMatch.copy(rawUncorrectedChainage = Chainage(138_000L), rawPreciseChainageMillimetres = 138_000_000L),
            routeData = route,
            manualState = manualState,
            preferredGpsAccuracyThresholdMetres = 15f,
            nowMs = t0 + 5_000L
        )
        assertEquals(IntegrityStatus.WARNING, manualPoorGps.result.status)
        assertEquals(IntegrityEventCategory.GPS_ACCURACY, manualPoorGps.result.category)
        assertTrue(manualPoorGps.result.isManualModeActive)
        // Manual state remains completely unmodified
        assertTrue(manualState.isActive)
        assertEquals(174_250L, manualState.effectiveCurrentMetres)

        // Scenario 13: Reset restores automatic chainage cleanly with NO false jump from 174+250 -> 138+020
        val afterReset = monitor.evaluate(
            locationState = locFix(8_020.0, t0 + 7_000L, accuracy = 4f),
            matchResult = kmzMatch(138_020L),
            routeData = route,
            manualState = ManualChainageCalibrationState.inactive(),
            nowMs = t0 + 7_000L
        )
        assertEquals(IntegrityStatus.NORMAL, afterReset.result.status)
        assertFalse(afterReset.result.isManualModeActive)
    }

    // Scenarios 14, 15, 16, 17, 18: Orientation/pause/resume/background gap, duplicate updates, bounded local offline persistence
    @Test
    fun scenarios14To18_lifecycleGapsDuplicateUpdatesAndBoundedOfflinePersistence() = runBlocking {
        val t0 = 1_700_000_060_000L
        val loc1 = locFix(35_000.0, t0, accuracy = 20f, status = LocationStatus.POOR_ACCURACY)
        val m1 = kmzMatch(165_000L, accuracy = 20f)

        // Repeated identical GPS update is ignored and produces zero duplicate diagnostic events
        val first = monitor.evaluate(loc1, m1, route, preferredGpsAccuracyThresholdMetres = 15f, nowMs = t0)
        assertFalse(first.wasDuplicateUpdate)
        assertNotNull(first.diagnosticEvent)

        val duplicate = monitor.evaluate(loc1, m1, route, preferredGpsAccuracyThresholdMetres = 15f, nowMs = t0 + 500L)
        assertTrue(duplicate.wasDuplicateUpdate)
        assertNull(duplicate.diagnosticEvent)

        // Pause/background gap (> 60 s) -> returning to foreground at new valid position produces NO false jump
        val resumed = monitor.evaluate(
            locationState = locFix(38_500.0, t0 + 120_000L, accuracy = 4f),
            matchResult = kmzMatch(168_500L),
            routeData = route,
            nowMs = t0 + 120_000L
        )
        assertEquals(IntegrityStatus.NORMAL, resumed.result.status)

        // Offline local persistence via existing PreferencesManager (bounded to MAX_HISTORY_ENTRIES = 50)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesManager(context)
        val manyEvents = (1..65).map { i ->
            ChainageIntegrityDiagnosticEvent(
                timestamp = t0 + i * 1_000L,
                severity = IntegrityStatus.WARNING,
                category = IntegrityEventCategory.GPS_ACCURACY,
                originalChainageMetres = 165_000L + i,
                correctedChainageMetres = 165_000L + i,
                gpsAccuracyMetres = 20f,
                direction = "Forward",
                calibrationId = null,
                selectedRange = null,
                explanation = "GPS accuracy degraded – ±20 m (#$i)"
            )
        }
        prefs.saveChainageIntegrityHistory(manyEvents)
        PreferencesManager.awaitPendingWrites()

        // Simulate orientation/process restore
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val restored = prefs.getInitialChainageIntegrityHistory()
        assertEquals(ChainageIntegrityDiagnosticEvent.MAX_HISTORY_ENTRIES, restored.size)
        assertEquals("GPS accuracy degraded – ±20 m (#1)", restored.first().explanation)

        // Clear diagnostic history works cleanly
        prefs.clearChainageIntegrityHistory()
        PreferencesManager.awaitPendingWrites()
        PreferencesManager.clearMemoryCacheForProcessRestart()
        assertTrue(prefs.getInitialChainageIntegrityHistory().isEmpty())
    }
}
