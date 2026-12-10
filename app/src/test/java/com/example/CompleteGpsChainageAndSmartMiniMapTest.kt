package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.geo.ChainageMatcher
import com.example.geo.ChainageProgressionTracker
import com.example.geo.GeoUtils
import com.example.geo.KmzCalibrationEngine
import com.example.location.LocationTracker
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageComparisonRow
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.ManualChainageCalibrationState
import com.example.model.ManualChainageMode
import com.example.model.MatchConfidence
import com.example.model.MiniMapOrientationMode
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartCalibrationNavSummary
import com.example.model.TravelChainageDirection
import com.example.ui.map.CentrelineMarkerKind
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.map.KmzCentrelineMiniMapEngine
import com.example.ui.map.LocalMetricPoint
import com.example.ui.map.MiniMapDetailLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.cos

/**
 * Comprehensive verification suite covering:
 * - Part 1: 50 m chainage update fix (marker-only & polyline KMZ) + all-speed movement accuracy
 * - Part 2: Accurate KMZ/KML centreline matching & parallel carriageway LHS/RHS detection
 * - Part 3: Strict verified calibration priority (±2.5 km inclusive boundaries, overlap, zero double offset)
 * - Part 4: Millimetre internal precision (0.001 m) + standard whole-metre visible display ("165+040", no decimals)
 * - Part 5: Smart Google Maps-inspired display-only mini map (adaptive zoom, Direction-Up/North-Up,
 *           geodesic 500 m / 1 km markers, genuine source stones, weak GPS badge, zero interactivity)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CompleteGpsChainageAndSmartMiniMapTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        ChainageMatcher.clearCache()
    }

    private fun offsetPoint(
        originLat: Double,
        originLng: Double,
        northMetres: Double,
        eastMetres: Double = 0.0
    ): GeoPoint {
        val metresPerDeg = 111_194.92664455873
        val dLat = northMetres / metresPerDeg
        val dLng = eastMetres / (metresPerDeg * cos(Math.toRadians(originLat)))
        return GeoPoint(originLat + dLat, originLng + dLng)
    }

    /**
     * Builds a marker-only KMZ route (NO polyline alignments!) with markers placed every 50 m.
     * Previously, `matchToMarkersDirectly` snapped directly to the nearest 50 m marker, causing
     * chainage to remain frozen until ~25-50 m of movement!
     */
    private fun build50mMarkerOnlyRoute(
        startChainageM: Long = 165_000L,
        count: Int = 20,
        originLat: Double = 18.5000,
        originLng: Double = 73.8500
    ): RouteData {
        val markers = (0..count).map { i ->
            val dM = i * 50.0
            val pt = offsetPoint(originLat, originLng, northMetres = dM)
            val chM = startChainageM + dM.toLong()
            RouteMarker(
                id = "m50_$i",
                label = Chainage(chM).format(),
                chainage = Chainage(chM),
                point = pt,
                chainageMillimetres = chM * Chainage.MILLIMETRES_PER_METRE
            )
        }
        return RouteData(
            id = "marker_only_50m",
            name = "NH-65 50m Marker Route",
            fileName = "nh65_50m_markers.kmz",
            markers = markers,
            alignments = emptyList(),
            bounds = GeoBounds.fromPoints(markers.map { it.point }),
            startChainage = Chainage(startChainageM),
            endChainage = Chainage(startChainageM + count * 50L)
        )
    }

    /**
     * Builds a polyline + marker highway corridor (12 km straight North).
     */
    private fun buildPolylineHighwayRoute(
        routeId: String = "nh44_corridor",
        startChainageM: Long = 165_000L,
        lengthMetres: Int = 12_000,
        originLat: Double = 17.4000,
        originLng: Double = 78.5000
    ): RouteData {
        val stepM = 100
        val pts = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        for (i in 0..(lengthMetres / stepM)) {
            val dM = i * stepM.toDouble()
            val pt = offsetPoint(originLat, originLng, northMetres = dM)
            pts.add(pt)
            val chM = startChainageM + dM.toLong()
            markers.add(
                RouteMarker(
                    id = "pl_$i",
                    label = Chainage(chM).format(),
                    chainage = Chainage(chM),
                    point = pt,
                    chainageMillimetres = chM * Chainage.MILLIMETRES_PER_METRE
                )
            )
        }
        return RouteData(
            id = routeId,
            name = "NH-44 Corridor",
            fileName = "$routeId.kmz",
            markers = markers,
            alignments = listOf(
                RouteAlignment("cl_main", "NH-44 Main CL", pts, direction = "INCREASING", carriagewayType = "MAIN")
            ),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage(startChainageM),
            endChainage = Chainage(startChainageM + lengthMetres)
        )
    }

    /**
     * Builds a dual parallel carriageway route (LHS 10 m West of CL, RHS 10 m East of CL).
     */
    private fun buildDualCarriagewayRoute(
        originLat: Double = 19.2000,
        originLng: Double = 74.1000
    ): RouteData {
        val mainPts = (0..30).map { i -> offsetPoint(originLat, originLng, northMetres = i * 100.0, eastMetres = 0.0) }
        val lhsPts = (0..30).map { i -> offsetPoint(originLat, originLng, northMetres = i * 100.0, eastMetres = -10.0) }
        val rhsPts = (0..30).map { i -> offsetPoint(originLat, originLng, northMetres = i * 100.0, eastMetres = 10.0) }
        val markers = (0..30).map { i ->
            val chM = 200_000L + i * 100L
            RouteMarker("dc_$i", Chainage(chM).format(), Chainage(chM), mainPts[i], chainageMillimetres = chM * 1_000L)
        }
        return RouteData(
            id = "dual_cw",
            name = "Expressway Dual Carriageway",
            fileName = "expressway.kmz",
            markers = markers,
            alignments = listOf(
                RouteAlignment("cw_main", "Main Centreline", mainPts, direction = "INCREASING", carriagewayType = "MAIN"),
                RouteAlignment("cw_lhs", "LHS Carriageway", lhsPts, direction = "INCREASING", carriagewayType = "LHS"),
                RouteAlignment("cw_rhs", "RHS Carriageway", rhsPts, direction = "INCREASING", carriagewayType = "RHS")
            ),
            bounds = GeoBounds.fromPoints(mainPts + lhsPts + rhsPts),
            startChainage = Chainage(200_000L),
            endChainage = Chainage(203_000L)
        )
    }

    // =========================================================================
    // 8.1 Movement & Speed Tests (50 m fix + all speeds + slow walking)
    // =========================================================================

    @Test
    fun test8_1_markerOnly50mRoute_updatesProgressivelyOn1mTo15mMovementsNeverWaiting50m() {
        val route = build50mMarkerOnlyRoute(startChainageM = 165_000L)
        val tracker = ChainageProgressionTracker()
        val testDistancesM = listOf(0.0, 1.0, 3.0, 8.0, 15.0, 27.5, 42.0, 50.0, 53.0)
        val observedDisplay = mutableListOf<String>()
        val observedMm = mutableListOf<Long>()
        var prev: ChainageMatchResult? = null

        testDistancesM.forEachIndexed { idx, distM ->
            val pt = offsetPoint(18.5000, 73.8500, northMetres = distM)
            val tMs = 10_000L + idx * 1_000L
            val raw = ChainageMatcher.match(
                gpsPoint = pt,
                gpsAccuracy = 4.0f,
                bearing = 0f,
                routeData = route,
                previousResult = prev,
                fixTimeMs = tMs
            )
            val tracked = tracker.processResult(raw, route.id, nowMs = tMs, speedMps = 1.2f)
            assertEquals(ChainageSource.KMZ, tracked.source)
            assertNotNull("Marker-only projection must retain mm precision", tracked.preciseChainageMillimetres)
            val expectedMm = (165_000L * 1_000L) + Math.round(distM * 1_000.0)
            val errMm = abs(tracked.effectivePreciseMillimetres!! - expectedMm)
            assertTrue(
                "At dist=$distM m expected ~$expectedMm mm, got ${tracked.effectivePreciseMillimetres} (err=$errMm mm)",
                errMm <= 300L
            )
            observedDisplay.add(tracked.displayChainage)
            observedMm.add(tracked.effectivePreciseMillimetres!!)
            prev = tracked
        }

        // Verify strictly progressive updates (0, 1, 3, 8, 15, 28, 42, 50, 53 m — NOT stuck at 165+000!)
        for (i in 1 until observedMm.size) {
            assertTrue("Step $i must advance smoothly", observedMm[i] > observedMm[i - 1])
        }
        assertEquals("165+000", observedDisplay[0])
        assertEquals("165+001", observedDisplay[1])
        assertEquals("165+003", observedDisplay[2])
        assertEquals("165+008", observedDisplay[3])
        assertEquals("165+015", observedDisplay[4])
        assertEquals("165+042", observedDisplay[6])
        assertEquals("165+053", observedDisplay[8])
    }

    @Test
    fun test8_1_slowWalkingWithZeroReportedSensorSpeedAnd8mAccuracy_stillUpdatesContinuously() {
        // Real-world Android phones often report speed=0.0f and accuracy=8m while walking 1.5 km/h (~0.42 m/s)
        val route = buildPolylineHighwayRoute(startChainageM = 165_000L)
        val tracker = ChainageProgressionTracker()
        var prev: ChainageMatchResult? = null
        val observedMm = mutableListOf<Long>()

        for (step in 0..15) {
            val distM = 200.0 + step * 0.45 // ~1.6 km/h slow walk
            val pt = offsetPoint(17.4000, 78.5000, northMetres = distM)
            val tMs = 1_000L + step * 1_000L
            val raw = ChainageMatcher.match(
                gpsPoint = pt,
                gpsAccuracy = 8.0f,
                bearing = null, // No GPS bearing while walking slowly
                routeData = route,
                previousResult = prev,
                fixTimeMs = tMs
            )
            val tracked = tracker.processResult(
                rawResult = raw,
                routeId = route.id,
                nowMs = tMs,
                speedMps = 0.0f // Sensor speed zeroed out by OS during slow walk
            )
            observedMm.add(tracked.effectivePreciseMillimetres!!)
            prev = tracked
        }

        val totalAdvancedMm = observedMm.last() - observedMm.first()
        assertTrue(
            "Consistent slow walking (~6.75 m total) must advance chainage even when speed=0.0f & accuracy=8m; got $totalAdvancedMm mm",
            totalAdvancedMm >= 5_500L
        )
        assertTrue(
            "Displayed chainage should reach 165+206 or 165+207 with no millimetre decimals, got ${prev?.displayChainage}",
            prev?.displayChainage == "165+206" || prev?.displayChainage == "165+207"
        )
        assertEquals(TravelChainageDirection.FORWARD, prev?.travelDirection)
    }

    @Test
    fun test8_1_allSpeedProfiles_cyclingSlowVehicleHighwayForwardAndReverse() {
        val route = buildPolylineHighwayRoute(startChainageM = 165_000L)
        val tracker = ChainageProgressionTracker()

        // Test cycling (5 m/s), slow vehicle (10 m/s), highway (28 m/s = 100.8 km/h), then reverse (-1.5 m/s)
        val speedProfiles = listOf(
            Triple(5.0f, 5.0, 5),    // Cycling: +25 m
            Triple(10.0f, 10.0, 5),  // Slow vehicle: +50 m
            Triple(28.0f, 28.0, 5),  // Highway 100 km/h: +140 m
            Triple(1.5f, -1.5, 6)    // Reverse walking: -9 m
        )

        var currentDistM = 1_000.0
        var tMs = 1_000L
        var prev: ChainageMatchResult? = null

        for ((speedMps, stepM, count) in speedProfiles) {
            repeat(count) {
                currentDistM += stepM
                tMs += 1_000L
                val pt = offsetPoint(17.4000, 78.5000, northMetres = currentDistM)
                val bearing = if (stepM >= 0) 0f else 180f
                val raw = ChainageMatcher.match(pt, 4.0f, bearing, route, previousResult = prev, fixTimeMs = tMs)
                val tracked = tracker.processResult(raw, route.id, nowMs = tMs, speedMps = speedMps)
                val expectedMm = 165_000_000L + Math.round(currentDistM * 1_000.0)
                val errMm = abs(tracked.effectivePreciseMillimetres!! - expectedMm)
                assertTrue("Speed $speedMps m/s error too large: $errMm mm", errMm <= 500L)
                prev = tracked
            }
        }
        assertEquals(TravelChainageDirection.REVERSE, prev?.travelDirection)
    }

    @Test
    fun test8_1_locationTrackerConstantsHaveZeroMinDistanceAndLowSlowWalkThreshold() {
        assertTrue(
            "Slow-walk movement wake threshold must support ~1 km/h walking",
            LocationTracker.MOVEMENT_WAKE_SPEED_MPS <= 0.25f
        )
        assertTrue(
            "Stationary displacement threshold must stay responsive below 1 m",
            LocationTracker.STATIONARY_DISPLACEMENT_METRES <= 1.0
        )
    }

    // =========================================================================
    // 8.2 Calibration Priority Tests (±2.5 km inclusive, overlap, zero double offset)
    // =========================================================================

    @Test
    fun test8_2_calibrationPriority_inclusive2500mBoundaries_overlapAndReverse() {
        val route = buildPolylineHighwayRoute(
            routeId = "nh44_corridor",
            startChainageM = 160_000L,
            lengthMetres = 20_000
        )
        val calA = KmzManualCalibration(
            id = "cal_A",
            routeId = "nh44_corridor",
            alignmentId = "cl_main",
            alignmentName = "NH-44 Main CL",
            originalKmzMetres = 167_500L,
            manualReferenceMetres = 167_520L, // +20 m offset
            anchorDistanceAlongMetres = 7_500.0,
            coverageRadiusMetres = KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES, // ±2,500 m -> [5,000 .. 10,000] m along route
            verificationStatus = CalibrationVerificationStatus.VERIFIED,
            calibrationCode = "CAL-01"
        )
        val calB = KmzManualCalibration(
            id = "cal_B",
            routeId = "nh44_corridor",
            alignmentId = "cl_main",
            alignmentName = "NH-44 Main CL",
            originalKmzMetres = 171_500L,
            manualReferenceMetres = 171_490L, // -10 m offset
            anchorDistanceAlongMetres = 11_500.0,
            coverageRadiusMetres = KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES, // ±2,500 m -> [9,000 .. 14,000] m along route
            verificationStatus = CalibrationVerificationStatus.VERIFIED,
            calibrationCode = "CAL-02"
        )
        val unverifiedCal = KmzManualCalibration(
            id = "cal_unverified",
            routeId = "nh44_corridor",
            alignmentId = "cl_main",
            alignmentName = "NH-44 Main CL",
            originalKmzMetres = 162_000L,
            manualReferenceMetres = 162_500L,
            anchorDistanceAlongMetres = 2_000.0,
            verificationStatus = CalibrationVerificationStatus.UNVERIFIED, // Must NEVER be applied!
            calibrationCode = "CAL-03"
        )
        val calMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(calA) to calA,
            KmzCalibrationEngine.recordStorageKey(calB) to calB,
            KmzCalibrationEngine.recordStorageKey(unverifiedCal) to unverifiedCal
        )

        fun evalAtDist(distM: Double, rawMm: Long = 160_000_000L + Math.round(distM * 1_000.0)) =
            KmzCalibrationEngine.evaluateAndApply(
                rawChainage = Chainage.fromMillimetres(rawMm),
                distanceAlongAlignmentMetres = distM,
                routeData = route,
                calibrations = calMap,
                matchedAlignmentId = "cl_main",
                matchedAlignmentName = "NH-44 Main CL",
                rawChainageMillimetres = rawMm
            )

        // 1. Outside all verified ranges (and inside UNVERIFIED range at 2,000 m) -> Original KMZ only
        val outsideRes = evalAtDist(2_000.0)
        assertFalse("Unverified/outside calibration must not apply", outsideRes.isCalibratedOutputActive)
        assertEquals(162_000_000L, outsideRes.outputChainageMillimetres)
        assertEquals(0L, outsideRes.appliedOffsetMillimetres)

        // 2. Just outside start boundary (4,995 m, 5 m before -2,500 m) -> Original KMZ
        val justBeforeStart = evalAtDist(4_995.0)
        assertFalse(justBeforeStart.isCalibratedOutputActive)
        assertEquals(164_995_000L, justBeforeStart.outputChainageMillimetres)

        // 3. Exact inclusive START boundary (-2,500.000 m -> 5,000.0 m along route -> 165+000) -> Verified calA applied!
        val exactStart = evalAtDist(5_000.0)
        assertTrue("Start boundary (-2.5 km) must be INCLUSIVE", exactStart.isCalibratedOutputActive)
        assertEquals("cal_A", exactStart.calibration?.id)
        assertEquals(165_020_000L, exactStart.outputChainageMillimetres)
        assertEquals(165_000_000L, exactStart.rawKmzChainageMillimetres) // Raw preserved separately!

        // 4. Inside calA core -> +20 m offset, zero double offset
        val coreA = evalAtDist(7_500.0)
        assertTrue(coreA.isCalibratedOutputActive)
        assertEquals(20_000L, coreA.appliedOffsetMillimetres)
        assertEquals(167_520_000L, coreA.outputChainageMillimetres)

        // 5. Overlap zone between calA [5k..10k] and calB [9k..14k] -> active verified reference transitions cleanly
        val nearA = evalAtDist(9_100.0)
        val nearB = evalAtDist(9_900.0)
        assertTrue(nearA.isCalibratedOutputActive && nearB.isCalibratedOutputActive)
        assertEquals("cal_A", nearA.calibration?.id)
        assertEquals("cal_B", nearB.calibration?.id)
        assertEquals(20_000L, nearA.appliedOffsetMillimetres)
        assertEquals(-10_000L, nearB.appliedOffsetMillimetres)

        // 6. Exact inclusive END boundary of calB (+2,500.000 m -> 14,000.0 m -> 174+000) -> Verified calB applied!
        val exactEndB = evalAtDist(14_000.0)
        assertTrue("End boundary (+2.5 km) must be INCLUSIVE", exactEndB.isCalibratedOutputActive)
        assertEquals("cal_B", exactEndB.calibration?.id)
        assertEquals(173_990_000L, exactEndB.outputChainageMillimetres)

        // 7. Just past END boundary (14,005 m) -> Reverts cleanly to Original KMZ
        val pastEndB = evalAtDist(14_005.0)
        assertFalse(pastEndB.isCalibratedOutputActive)
        assertEquals(174_005_000L, pastEndB.outputChainageMillimetres)
    }

    // =========================================================================
    // 8.3 GPS & Road Conditions (Drift, Weak GPS, Parallel Carriageways LHS/RHS)
    // =========================================================================

    @Test
    fun test8_3_stationaryDriftSuppressed_andParallelCarriagewaysDetectLhsRhsReliably() {
        val dualRoute = buildDualCarriagewayRoute()
        val tracker = ChainageProgressionTracker()

        // 1. Stationary jitter (±1.5 m oscillation around 200+500 with accuracy=12 m, speed=0) must NOT drift!
        val jitterOffsets = listOf(0.0, 1.2, -1.1, 1.4, -0.9, 1.0, -1.2)
        var prev: ChainageMatchResult? = null
        val stationaryValues = mutableListOf<Long>()
        jitterOffsets.forEachIndexed { idx, dM ->
            val pt = offsetPoint(19.2000, 74.1000, northMetres = 500.0 + dM, eastMetres = -10.0)
            val raw = ChainageMatcher.match(pt, 12.0f, 0f, dualRoute, previousResult = prev, fixTimeMs = 1_000L + idx * 1_000L)
            val tracked = tracker.processResult(raw, dualRoute.id, nowMs = 1_000L + idx * 1_000L, speedMps = 0.0f)
            stationaryValues.add(tracked.effectivePreciseMillimetres!!)
            prev = tracked
        }
        val spreadMm = stationaryValues.max() - stationaryValues.min()
        assertTrue("Stationary jitter should remain tightly damped, spread was $spreadMm mm", spreadMm <= 500L)

        // 2. Weak GPS vs strong GPS on LHS and RHS carriageways
        val lhsPt = offsetPoint(19.2000, 74.1000, northMetres = 600.0, eastMetres = -10.0)
        val lhsMatch = ChainageMatcher.match(lhsPt, 3.5f, 0f, dualRoute, previousResult = null, fixTimeMs = 20_000L)
        assertEquals("LHS", lhsMatch.detectedSide)

        val rhsPt = offsetPoint(19.2000, 74.1000, northMetres = 600.0, eastMetres = 10.0)
        val rhsMatch = ChainageMatcher.match(rhsPt, 3.5f, 0f, dualRoute, previousResult = null, fixTimeMs = 22_000L)
        assertEquals("RHS", rhsMatch.detectedSide)
    }

    // =========================================================================
    // 8.4 Internal Millimetre Precision & Standard Visible Display Format
    // =========================================================================

    @Test
    fun test8_4_internalMillimetrePrecisionRetained_visibleDisplaysHaveNoMillimetreDecimals() {
        val preciseMm = 165_040_375L // 165+040.375 internally
        val rawMm = 165_010_125L     // 165+010.125 internally
        val offsetMm = 30_250L       // +30.250 m internally

        // Internal mm precision preserved
        assertEquals("165+040.375", Chainage.formatMillimetres(preciseMm))
        assertEquals(165_040_375L, Chainage.parseMillimetres("165+040.375"))

        // Standard visible format strictly removes millimetre decimals
        assertEquals("165+040", Chainage.formatStandardFromMillimetres(preciseMm))
        assertEquals("165+041", Chainage.formatStandardFromMillimetres(165_040_600L))
        assertEquals("+30 m", Chainage.formatOffsetMetresStandard(offsetMm))
        assertEquals("165+040", Chainage.sanitizeDisplayChainageText("165+040.005"))
        assertEquals("KM 202+560", Chainage.sanitizeDisplayChainageText("KM 202+560.125"))
        assertEquals("--+---", Chainage.sanitizeDisplayChainageText("--+---.---"))

        // ChainageMatchResult visible properties never show decimals, while internal mm remains intact
        val matchResult = ChainageMatchResult(
            chainage = Chainage.fromMillimetres(preciseMm),
            rawUncorrectedChainage = Chainage.fromMillimetres(rawMm),
            offsetMetres = 2.0,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ,
            preciseChainageMillimetres = preciseMm,
            rawPreciseChainageMillimetres = rawMm,
            calibrationOffsetMillimetres = offsetMm
        )
        assertEquals(preciseMm, matchResult.effectivePreciseMillimetres)
        assertEquals("165+040", matchResult.displayChainage)
        assertEquals("165+010", matchResult.displayRawChainage)
        assertEquals("KM 165+040", matchResult.displayKmChainage)
        assertFalse("Visible display must not contain decimal point", matchResult.displayChainage.contains('.'))
        assertFalse("Visible raw display must not contain decimal point", matchResult.displayRawChainage?.contains('.') == true)

        // ManualChainageCalibrationState visible display
        val manualState = ManualChainageCalibrationState(
            isActive = true,
            mode = ManualChainageMode.DYNAMIC_CORRECTION,
            currentChainageMetres = 165_040L,
            currentChainageMillimetres = preciseMm,
            computedOffsetMetres = 30L,
            computedOffsetMillimetres = offsetMm
        )
        assertEquals("165+040", manualState.effectiveDisplayChainage)
        assertEquals("+30m", manualState.formattedOffsetBadge)
        assertFalse(manualState.effectiveDisplayChainage?.contains('.') == true)

        // KmzManualCalibration & SmartCalibrationNavSummary & ChainageComparisonRow visible display
        val cal = KmzManualCalibration(
            routeId = "r1",
            alignmentId = "a1",
            originalKmzMetres = 165_010L,
            manualReferenceMetres = 165_040L,
            anchorDistanceAlongMetres = 5_010.0,
            originalKmzMillimetres = rawMm,
            manualReferenceMillimetres = preciseMm
        )
        assertEquals("165+010", cal.formattedOriginalKmz)
        assertEquals("165+040", cal.formattedManualReference)
        assertEquals("+30 m", cal.formattedOffset)
        assertEquals(offsetMm, cal.offsetMillimetres) // Internal millimetre precision preserved!

        val navSummary = SmartCalibrationNavSummary()
        assertEquals("--+---", navSummary.currentChainageFormatted)
        assertEquals("--+---", navSummary.originalChainageFormatted)

        val row = ChainageComparisonRow(
            originalKmzMetres = 165_010L,
            correctedMetres = 165_040L,
            offsetMetres = 30L,
            distanceAlongMetres = 5_010.0,
            isCalibrated = true,
            originalKmzMillimetres = rawMm,
            correctedMillimetres = preciseMm,
            offsetMillimetres = offsetMm
        )
        assertEquals("165+010", row.originalFormatted)
        assertEquals("165+040", row.correctedFormatted)
        assertEquals("+30 m", row.formattedOffset)
    }

    // =========================================================================
    // 8.5 Smart Display-Only Mini Map Tests
    // =========================================================================

    @Test
    fun test8_5_smartMiniMapEngine_adaptiveZoomDirectionUpLookAheadAndMilestoneApproach() {
        // 1. Adaptive zoom spans grow smoothly from walking -> vehicle -> highway, and widen for weak GPS
        val walkSpan = KmzCentrelineMiniMapEngine.resolveAdaptiveSpanMetres(speedMps = 1.0f, gpsAccuracyMetres = 4f)
        val slowVehSpan = KmzCentrelineMiniMapEngine.resolveAdaptiveSpanMetres(speedMps = 4.0f, gpsAccuracyMetres = 4f)
        val highwaySpan = KmzCentrelineMiniMapEngine.resolveAdaptiveSpanMetres(speedMps = 25.0f, gpsAccuracyMetres = 4f)
        val weakGpsSpan = KmzCentrelineMiniMapEngine.resolveAdaptiveSpanMetres(speedMps = 1.0f, gpsAccuracyMetres = 45f)

        assertTrue("Walking span ($walkSpan) < slow vehicle ($slowVehSpan) < highway ($highwaySpan)",
            walkSpan < slowVehSpan && slowVehSpan < highwaySpan)
        assertTrue("Degraded GPS accuracy should gently widen viewport ($weakGpsSpan > $walkSpan)", weakGpsSpan > walkSpan)
        assertEquals(MiniMapDetailLevel.CLOSE, KmzCentrelineMiniMapEngine.resolveDetailLevel(walkSpan))
        assertEquals(MiniMapDetailLevel.MEDIUM, KmzCentrelineMiniMapEngine.resolveDetailLevel(highwaySpan))

        // 2. Direction-Up applies forward look-ahead and negative bearing rotation; North-Up keeps rotation=0
        val line = listOf(
            LocalMetricPoint(0.0, 0.0),
            LocalMetricPoint(0.0, -500.0),
            LocalMetricPoint(0.0, -1_500.0)
        )
        val gps = LocalMetricPoint(0.0, -300.0)

        val dirUp = KmzCentrelineMiniMapEngine.computeSmartViewport(
            projectedCentreline = line,
            projectedGps = gps,
            speedMps = 12f,
            gpsAccuracyMetres = 4f,
            bearingDegrees = 45f,
            orientationMode = MiniMapOrientationMode.DIRECTION_UP
        )
        assertTrue(dirUp.isDirectionUpActive)
        assertEquals(-45f, dirUp.rotationDegrees, 0.01f)
        assertTrue("Direction-Up must shift center forward along heading (NE)", dirUp.centerXMetres > gps.xMetres && dirUp.centerYMetres < gps.yMetres)

        val northUp = KmzCentrelineMiniMapEngine.computeSmartViewport(
            projectedCentreline = line,
            projectedGps = gps,
            speedMps = 12f,
            gpsAccuracyMetres = 4f,
            bearingDegrees = 45f,
            orientationMode = MiniMapOrientationMode.NORTH_UP
        )
        assertFalse(northUp.isDirectionUpActive)
        assertEquals(0f, northUp.rotationDegrees, 0.01f)
        assertEquals(gps.xMetres, northUp.centerXMetres, 0.01)
        assertEquals(gps.yMetres, northUp.centerYMetres, 0.01)

        // 3. Milestone approach glow triggers within 160 m and stays off beyond 160 m
        assertTrue(KmzCentrelineMiniMapEngine.isApproachingMilestone(LocalMetricPoint(0.0, 0.0), LocalMetricPoint(0.0, -120.0)))
        assertFalse(KmzCentrelineMiniMapEngine.isApproachingMilestone(LocalMetricPoint(0.0, 0.0), LocalMetricPoint(0.0, -300.0)))

        // 4. Parallel carriageway metadata preserved in read-only CentrelineMiniMapModel
        val dualRoute = buildDualCarriagewayRoute()
        val model = KmzCentrelineMiniMapEngine.buildModel(dualRoute)
        assertTrue(model.hasCentreline)
        assertEquals(2, model.secondaryAlignmentGeometries.size)
        assertTrue(model.secondaryAlignmentGeometries.any { it.carriagewayType == "LHS" })
        assertTrue(model.secondaryAlignmentGeometries.any { it.carriagewayType == "RHS" })

        // Verify physical stones are NEVER invented when absent from source KMZ/KML
        val purePolylineOnlyRoute = dualRoute.copy(markers = emptyList(), physicalStones = emptyList())
        val pureModel = KmzCentrelineMiniMapEngine.buildModel(purePolylineOnlyRoute)
        assertTrue("Must never fabricate physical stones when absent", pureModel.sourcePhysicalStones.isEmpty())
    }

    @Test
    fun test8_5_smartMiniMapComposable_strictlyDisplayOnlyWithWeakGpsIndicator() {
        val route = buildDualCarriagewayRoute()
        val gps = route.alignments.first().points[5]

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 48f,
                    bearing = 15f,
                    speedMps = 1.2f,
                    isGpsWeakOrUnavailable = true,
                    gpsStatusLabel = "Weak GPS",
                    orientationMode = MiniMapOrientationMode.DIRECTION_UP,
                    sideLabel = "LHS",
                    isVisible = true,
                    animationsEnabled = false
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_gps_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Weak GPS", substring = true).assertIsDisplayed()
        // Only the two visual-only controls (layer switch + compass toggle) exist; zero app-mutating controls
        composeRule.onNodeWithTag("home_minimap_layer_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_compass_toggle").assertIsDisplayed()
        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(2)
    }
}
