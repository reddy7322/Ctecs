package com.example

import com.example.geo.ChainageMatcher
import com.example.geo.ChainageProgressionTracker
import com.example.geo.GeoUtils
import com.example.geo.KmzCalibrationEngine
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.location.LocationTracker
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.ManualChainageCalibrationState
import com.example.model.ManualChainageMode
import com.example.model.MatchConfidence
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.TravelChainageDirection
import com.example.parser.KmlKmzCalibrationCodec
import com.example.survey.engine.SurveyGeometryEngine
import com.example.ui.notes.calculateChainageDiffMetres
import com.example.ui.notes.formatHighwayChainageInput
import com.example.ui.notes.parseChainageMetres
import com.example.ui.weather.buildLiveHighwayLocationSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.cos

/**
 * End-to-end verification of:
 * 1. GPS-based KMZ chainage synchronization along curved route geometry (never straight-line).
 * 2. All-speed accuracy: slow walking (1–5 km/h), normal walking, stationary GPS drift suppression,
 *    reverse slow walking, and high-speed highway travel (30–120 km/h) with zero minimum speed lock.
 * 3. Strict calibration priority:
 *    (1) Verified calibration within ±2.5 km -> (2) Original KMZ -> (3) Last reliable chainage on GPS loss.
 * 4. ±2.5 km inclusive boundary entry/exit, consecutive reference transitions, overlapping ranges,
 *    and lane/carriageway-scoped calibration matching with zero duplicate offset.
 * 5. Millimetre fixed-point precision (1 m = 1,000 mm, "+0.001 m" / "-0.001 m") and 3-decimal
 *    formatting across core models, matcher, calibration engine, KML export codec, Weather, Camera EXIF, and DPR.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzChainageSynchronizationAndPrecisionTest {

    private fun offsetPoint(originLat: Double, originLng: Double, northMetres: Double, eastMetres: Double = 0.0): GeoPoint {
        val metresPerDeg = 111_194.92664455873
        val dLat = northMetres / metresPerDeg
        val dLng = eastMetres / (metresPerDeg * cos(Math.toRadians(originLat)))
        return GeoPoint(originLat + dLat, originLng + dLng)
    }

    /**
     * Builds a straight north-running highway alignment from [startChainageMetres]
     * for [lengthMetres] with markers every 100 m and polyline vertices every 100 m.
     */
    private fun buildStraightHighwayRoute(
        routeId: String = "nh44_test",
        alignmentId: String = "main_cl",
        alignmentName: String = "NH-44 Main Centreline",
        startChainageMetres: Long = 100_000L, // 100+000.000
        lengthMetres: Int = 12_000,
        originLat: Double = 17.4000,
        originLng: Double = 78.5000
    ): Pair<RouteData, List<GeoPoint>> {
        val points = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        val stepM = 100
        val numSteps = lengthMetres / stepM
        for (i in 0..numSteps) {
            val dM = i * stepM.toDouble()
            val pt = offsetPoint(originLat, originLng, northMetres = dM)
            points.add(pt)
            val chM = startChainageMetres + dM.toLong()
            markers.add(
                RouteMarker(
                    id = "m_$i",
                    label = Chainage(chM).format(),
                    chainage = Chainage(chM),
                    point = pt,
                    chainageMillimetres = chM * Chainage.MILLIMETRES_PER_METRE
                )
            )
        }
        val alignment = RouteAlignment(
            id = alignmentId,
            name = alignmentName,
            points = points,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        val route = RouteData(
            id = routeId,
            name = alignmentName,
            fileName = "NH44_Test.kmz",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds(
                minLat = points.minOf { it.latitude },
                maxLat = points.maxOf { it.latitude },
                minLng = points.minOf { it.longitude },
                maxLng = points.maxOf { it.longitude }
            ),
            startChainage = Chainage(startChainageMetres),
            endChainage = Chainage(startChainageMetres + lengthMetres)
        )
        return route to points
    }

    /**
     * Builds an L-shaped / curved 90-degree route:
     * 0..1000 m heading North, then 1000..2000 m heading East.
     * Straight-line distance from start to end is ~1414.2 m, whereas route geometry distance is 2000.0 m.
     */
    private fun buildCurvedLShapedRoute(): Pair<RouteData, GeoPoint> {
        val originLat = 17.5000
        val originLng = 78.6000
        val points = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        val baseChM = 50_000L

        for (i in 0..10) {
            val dM = i * 100.0
            val pt = offsetPoint(originLat, originLng, northMetres = dM)
            points.add(pt)
            val chM = baseChM + dM.toLong()
            markers.add(
                RouteMarker(
                    id = "n_$i",
                    label = Chainage(chM).format(),
                    chainage = Chainage(chM),
                    point = pt,
                    chainageMillimetres = chM * Chainage.MILLIMETRES_PER_METRE
                )
            )
        }
        val corner = points.last()
        for (i in 1..10) {
            val dM = i * 100.0
            val pt = offsetPoint(corner.latitude, corner.longitude, northMetres = 0.0, eastMetres = dM)
            points.add(pt)
            val chM = baseChM + 1_000L + dM.toLong()
            markers.add(
                RouteMarker(
                    id = "e_$i",
                    label = Chainage(chM).format(),
                    chainage = Chainage(chM),
                    point = pt,
                    chainageMillimetres = chM * Chainage.MILLIMETRES_PER_METRE
                )
            )
        }
        val alignment = RouteAlignment(
            id = "curved_cl",
            name = "Curved Highway CL",
            points = points,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        val route = RouteData(
            id = "curved_route",
            name = "Curved Highway CL",
            fileName = "Curved.kmz",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds(
                minLat = points.minOf { it.latitude },
                maxLat = points.maxOf { it.latitude },
                minLng = points.minOf { it.longitude },
                maxLng = points.maxOf { it.longitude }
            ),
            startChainage = Chainage(baseChM),
            endChainage = Chainage(baseChM + 2_000L)
        )
        return route to points.last()
    }

    // ------------------------------------------------------------------------
    // 1. Slow walking (1 km/h = 0.28 m/s to 5 km/h = 1.39 m/s) — NO minimum speed
    // ------------------------------------------------------------------------
    @Test
    fun slowWalking_1kmh_updatesChainageOnEveryValidFixAndDetectsForwardDirection() {
        ChainageMatcher.resetJumpValidationState()
        val (route, _) = buildStraightHighwayRoute()
        val tracker = ChainageProgressionTracker()

        val speedMps = 0.28f // ~1.0 km/h slow walking
        val stepM = 0.28     // 1 Hz fix -> 0.28 m per second
        val startOffsetM = 500.0
        val observedMm = mutableListOf<Long>()
        var lastResult: ChainageMatchResult? = null

        for (step in 0..12) {
            val distM = startOffsetM + step * stepM
            val pt = offsetPoint(17.4000, 78.5000, northMetres = distM)
            val tMs = 1_000L + step * 1_000L
            val raw = ChainageMatcher.match(
                gpsPoint = pt,
                gpsAccuracy = 3.5f,
                bearing = 0.0f,
                routeData = route,
                previousResult = lastResult,
                fixTimeMs = tMs
            )
            val tracked = tracker.processResult(
                rawResult = raw,
                routeId = route.id,
                nowMs = tMs,
                speedMps = speedMps
            )
            assertEquals(ChainageSource.KMZ, tracked.source)
            assertFalse("Slow walking fix must not be marked uncertain", tracked.isUncertain)
            val mm = tracked.effectivePreciseMillimetres!!
            observedMm.add(mm)
            lastResult = tracked
        }

        // Every single 0.28 m fix must strictly advance chainage — zero frozen/suppressed fixes
        for (i in 1 until observedMm.size) {
            val deltaMm = observedMm[i] - observedMm[i - 1]
            assertTrue(
                "Expected positive ~280 mm progression at 1 km/h step $i, got $deltaMm mm",
                deltaMm in 200L..360L
            )
        }

        // Total advancement over 12 seconds at 0.28 m/s ≈ 3.36 m (3,360 mm)
        val totalDeltaMm = observedMm.last() - observedMm.first()
        assertTrue(
            "Expected ~3360 mm total slow-walk progression, got $totalDeltaMm mm",
            totalDeltaMm in 3_200L..3_520L
        )
        assertEquals(
            "Small 1 km/h steps must accumulate to detect FORWARD travel direction",
            TravelChainageDirection.FORWARD,
            lastResult?.travelDirection
        )
        assertTrue(
            "Visible display chainage must use standard whole-metre format (no millimetre decimals): ${lastResult!!.displayChainage}",
            Regex("""^\d+\+\d{3}$""").matches(lastResult!!.displayChainage)
        )
    }

    @Test
    fun slowWalking_1kmh_wakesAdaptiveGpsPollingAndPassesSurveyReliabilityCheck() {
        // Verify LocationTracker threshold wakes active polling at ~1 km/h (0.28 m/s)
        assertTrue(
            "1 km/h (0.28 m/s) must exceed MOVEMENT_WAKE_SPEED_MPS",
            0.28f >= LocationTracker.MOVEMENT_WAKE_SPEED_MPS
        )
        assertTrue(
            "1 km/h (0.28 m/s) must exceed STATIONARY_SPEED_THRESHOLD_MPS",
            0.28f > LocationTracker.STATIONARY_SPEED_THRESHOLD_MPS
        )

        // Verify SurveyGeometryEngine accepts 1 km/h slow walking (0.28 m step at 0.28 m/s)
        val p1 = GeoPoint(17.4000, 78.5000)
        val p2SlowWalk = offsetPoint(p1.latitude, p1.longitude, northMetres = 0.28)
        assertTrue(
            "SurveyGeometryEngine must accept 1 km/h slow walking",
            SurveyGeometryEngine.isMovementReliable(p1, p2SlowWalk, accuracy = 4.0f, speedMps = 0.28f)
        )

        // Verify stationary tiny jitter at 0.05 m/s is still rejected
        val p2Jitter = offsetPoint(p1.latitude, p1.longitude, northMetres = 0.05)
        assertFalse(
            "SurveyGeometryEngine must still reject stationary 5 cm jitter",
            SurveyGeometryEngine.isMovementReliable(p1, p2Jitter, accuracy = 5.0f, speedMps = 0.05f)
        )
    }

    // ------------------------------------------------------------------------
    // 2. Stationary GPS drift suppression vs Reverse slow walking (1–5 km/h)
    // ------------------------------------------------------------------------
    @Test
    fun stationaryNoisyGpsDriftIsSuppressedWhileReverseSlowWalkingUpdatesCleanly() {
        ChainageMatcher.resetJumpValidationState()
        val (route, _) = buildStraightHighwayRoute()
        val tracker = ChainageProgressionTracker()

        // Establish initial anchor at 2000 m along alignment
        val anchorDistM = 2_000.0
        val anchorPt = offsetPoint(17.4000, 78.5000, northMetres = anchorDistM)
        val initRaw = ChainageMatcher.match(anchorPt, gpsAccuracy = 4.0f, routeData = route, fixTimeMs = 1_000L)
        val initTracked = tracker.processResult(initRaw, route.id, nowMs = 1_000L, speedMps = 0.0f)
        val anchoredMm = initTracked.effectivePreciseMillimetres!!

        // Simulate oscillating stationary GPS noise (±0.9 m back and forth, noisy accuracy 12 m, speed 0.05 m/s)
        val jitterOffsets = listOf(+0.9, -0.8, +1.0, -0.7, +0.6, -0.9)
        var lastResult = initTracked
        for ((idx, jitterM) in jitterOffsets.withIndex()) {
            val tMs = 2_000L + idx * 1_000L
            val noisyPt = offsetPoint(17.4000, 78.5000, northMetres = anchorDistM + jitterM)
            val raw = ChainageMatcher.match(noisyPt, gpsAccuracy = 12.0f, routeData = route, previousResult = lastResult, fixTimeMs = tMs)
            val tracked = tracker.processResult(raw, route.id, nowMs = tMs, speedMps = 0.05f)
            assertEquals(
                "Oscillating stationary noisy GPS drift must not bounce chainage (step $idx)",
                anchoredMm,
                tracked.effectivePreciseMillimetres
            )
            lastResult = tracked
        }

        // Now begin genuine slow REVERSE walking at ~2 km/h (0.55 m/s backward)
        var prevMm = anchoredMm
        for (step in 1..8) {
            val revDistM = anchorDistM - step * 0.55
            val revPt = offsetPoint(17.4000, 78.5000, northMetres = revDistM)
            val tMs = 10_000L + step * 1_000L
            val raw = ChainageMatcher.match(revPt, gpsAccuracy = 4.0f, bearing = 180.0f, routeData = route, previousResult = lastResult, fixTimeMs = tMs)
            val tracked = tracker.processResult(raw, route.id, nowMs = tMs, speedMps = 0.55f)
            val currMm = tracked.effectivePreciseMillimetres!!
            assertTrue(
                "Reverse slow walking must decrease chainage at step $step (prev=$prevMm, curr=$currMm)",
                currMm < prevMm
            )
            prevMm = currMm
            lastResult = tracked
        }

        assertEquals(
            "Slow reverse walking must detect REVERSE travel direction",
            TravelChainageDirection.REVERSE,
            lastResult.travelDirection
        )
        assertTrue(
            "Expected ~4.4 m total reverse decrease, got ${anchoredMm - prevMm} mm",
            (anchoredMm - prevMm) in 4_200L..4_600L
        )
    }

    // ------------------------------------------------------------------------
    // 3. Curved route geometry distance (never straight-line) & high-speed driving
    // ------------------------------------------------------------------------
    @Test
    fun curvedRouteUsesPolylineGeometryDistanceAcrossHighwaySpeeds() {
        ChainageMatcher.resetJumpValidationState()
        val (route, endPoint) = buildCurvedLShapedRoute()
        val tracker = ChainageProgressionTracker()

        // Straight-line distance from start to end is ~1414.2 m, route polyline distance is 2000.0 m
        val straightLineM = GeoUtils.distanceMetres(
            route.alignments.first().points.first(),
            endPoint
        )
        assertTrue("Sanity: straight-line distance should be ~1414 m, got $straightLineM", straightLineM in 1_390.0..1_440.0)

        // Drive smoothly along the curved route from 0 m to 2000 m at 30 km/h -> 60 km/h -> 120 km/h
        val corner = route.alignments.first().points[10]
        val speeds = listOf(8.33f, 16.67f, 25.0f, 33.33f) // 30, 60, 90, 120 km/h
        var prevResult: ChainageMatchResult? = null
        for (step in 1..20) {
            val routeDistM = step * 100.0
            val speedMps = speeds[((step - 1) / 5).coerceIn(0, speeds.lastIndex)]
            val pt = if (routeDistM <= 1_000.0) {
                offsetPoint(17.5000, 78.6000, northMetres = routeDistM)
            } else {
                offsetPoint(corner.latitude, corner.longitude, northMetres = 0.0, eastMetres = routeDistM - 1_000.0)
            }
            val tMs = 1_000L + step * 5_000L
            val bearing = if (routeDistM <= 1_000.0) 0.0f else 90.0f
            val raw = ChainageMatcher.match(pt, gpsAccuracy = 3.0f, bearing = bearing, routeData = route, previousResult = prevResult, fixTimeMs = tMs)
            val tracked = tracker.processResult(raw, route.id, nowMs = tMs, speedMps = speedMps)
            prevResult = tracked
            val expectedMm = (50_000L + routeDistM.toLong()) * 1_000L
            val actualMm = tracked.effectivePreciseMillimetres!!
            assertTrue(
                "At curved route distance $routeDistM m (speed $speedMps m/s), expected ~$expectedMm mm, got $actualMm mm",
                abs(actualMm - expectedMm) <= 1_500L // within 1.5 m of polyline distance (NOT 586 m straight-line error)
            )
        }
    }

    // ------------------------------------------------------------------------
    // 4 & 5. Strict calibration priority + ±2.5 km inclusive boundary entry/exit
    // ------------------------------------------------------------------------
    @Test
    fun calibrationPriority_verifiedOverridesKmzWithin2500m_unverifiedIgnored_fallbackOutside() {
        ChainageMatcher.resetJumpValidationState()
        KmzCalibrationEngine.clearAnchorCache()
        val (route, _) = buildStraightHighwayRoute(startChainageMetres = 100_000L, lengthMetres = 12_000)
        val alignment = route.alignments.first()

        // Create VERIFIED calibration at 5,000 m along route (original KMZ = 105+000.000, site reference = 105+042.375)
        // Offset = +42.375 m (+42,375 mm)
        val calPt = offsetPoint(17.4000, 78.5000, northMetres = 5_000.0)
        val calMatch = ChainageMatcher.match(calPt, gpsAccuracy = 3.0f, routeData = route)
        val verifiedCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 105_000L,
            manualReferenceMetres = 105_042L,
            anchorDistanceAlongMetres = calMatch.distanceAlongAlignmentMetres,
            anchorPoint = calPt,
            gpsAccuracyMetres = 3.0f,
            calibrationCode = "CAL-01",
            verificationStatus = CalibrationVerificationStatus.VERIFIED,
            originalKmzMillimetresOverride = 105_000_000L,
            manualReferenceMillimetresOverride = 105_042_375L
        )
        assertEquals(CalibrationVerificationStatus.VERIFIED, verifiedCal.verificationStatus)
        assertEquals(42_375L, verifiedCal.offsetMillimetres)

        // Also create an UNVERIFIED calibration at 9,000 m (must NEVER override KMZ!)
        val unverifiedPt = offsetPoint(17.4000, 78.5000, northMetres = 9_000.0)
        val unvBase = ChainageMatcher.match(unverifiedPt, gpsAccuracy = 3.0f, routeData = route)
        val unverifiedCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 109_000L,
            manualReferenceMetres = 109_500L,
            anchorDistanceAlongMetres = unvBase.distanceAlongAlignmentMetres,
            anchorPoint = unverifiedPt,
            gpsAccuracyMetres = 3.0f,
            calibrationCode = "CAL-UNV",
            verificationStatus = CalibrationVerificationStatus.UNVERIFIED
        )

        val calMap = mapOf(
            verifiedCal.id to verifiedCal,
            unverifiedCal.id to unverifiedCal
        )

        // A. Exact start boundary (-2,500.0 m -> 2,500.0 m along route) -> INCLUSIVE (Priority 1)
        val startBoundaryPt = offsetPoint(17.4000, 78.5000, northMetres = 2_500.0)
        val startMatch = ChainageMatcher.match(startBoundaryPt, gpsAccuracy = 3.0f, routeData = route)
        val startApplied = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = startMatch,
            routeData = route,
            calibrations = calMap
        )
        assertEquals(ChainageSource.CUSTOM_CORRECTION, startApplied.source)
        assertEquals("CAL-01", startApplied.calibrationCode)
        assertEquals(42_375L, startApplied.calibrationOffsetMillimetres)
        assertEquals(
            "Corrected must equal raw + exact offset (no duplicate offset)",
            startApplied.effectiveRawPreciseMillimetres!! + 42_375L,
            startApplied.effectivePreciseMillimetres!!
        )

        // B. Exact end boundary (+2,500.0 m -> 7,500.0 m along route) -> INCLUSIVE (Priority 1)
        val endBoundaryPt = offsetPoint(17.4000, 78.5000, northMetres = 7_500.0)
        val endMatch = ChainageMatcher.match(endBoundaryPt, gpsAccuracy = 3.0f, routeData = route)
        val endApplied = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = endMatch,
            routeData = route,
            calibrations = calMap
        )
        assertEquals(ChainageSource.CUSTOM_CORRECTION, endApplied.source)
        assertEquals(42_375L, endApplied.calibrationOffsetMillimetres)

        // C. Just outside end boundary (+2,510.0 m -> 7,510.0 m along route) -> falls back to Original KMZ (Priority 2)
        val outsidePt = offsetPoint(17.4000, 78.5000, northMetres = 7_510.0)
        val outsideMatch = ChainageMatcher.match(outsidePt, gpsAccuracy = 3.0f, routeData = route)
        val outsideApplied = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = outsideMatch,
            routeData = route,
            calibrations = calMap
        )
        assertEquals(ChainageSource.KMZ, outsideApplied.source)
        assertEquals(
            "Outside ±2.5 km must return exact original KMZ chainage",
            outsideMatch.effectivePreciseMillimetres,
            outsideApplied.effectivePreciseMillimetres
        )

        // D. Inside UNVERIFIED calibration coverage (9,000 m) -> MUST ignore unverified and use Original KMZ
        val unvApplied = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = unvBase,
            routeData = route,
            calibrations = calMap
        )
        assertEquals("Unverified calibration must NOT override original KMZ", ChainageSource.KMZ, unvApplied.source)
        assertEquals(unvBase.effectivePreciseMillimetres, unvApplied.effectivePreciseMillimetres)

        // E. Repeated application inside CAL-01 must NEVER apply duplicate offsets
        val repeatApplied = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = startApplied,
            routeData = route,
            calibrations = calMap
        )
        assertEquals(
            "Repeated calibration application must never double-apply offset",
            startApplied.effectivePreciseMillimetres,
            repeatApplied.effectivePreciseMillimetres
        )
    }

    // ------------------------------------------------------------------------
    // 6. Consecutive calibration transitions & overlapping ranges
    // ------------------------------------------------------------------------
    @Test
    fun consecutiveAndOverlappingCalibrationRangesTransitionCleanlyWithoutOscillation() {
        ChainageMatcher.resetJumpValidationState()
        KmzCalibrationEngine.clearAnchorCache()
        val (route, _) = buildStraightHighwayRoute(startChainageMetres = 100_000L, lengthMetres = 12_000)
        val alignment = route.alignments.first()

        // CAL-01 anchored at 3,000 m (coverage 500..5,500 m), offset +10.000 m
        val pt1 = offsetPoint(17.4000, 78.5000, northMetres = 3_000.0)
        val m1 = ChainageMatcher.match(pt1, gpsAccuracy = 3.0f, routeData = route)
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 103_000L,
            manualReferenceMetres = 103_010L,
            anchorDistanceAlongMetres = m1.distanceAlongAlignmentMetres,
            anchorPoint = pt1,
            gpsAccuracyMetres = 3.0f,
            calibrationCode = "CAL-01"
        )

        // CAL-02 anchored at 6,000 m (coverage 3,500..8,500 m) — OVERLAPS CAL-01 from 3,500..5,500 m! Offset +25.000 m
        val pt2 = offsetPoint(17.4000, 78.5000, northMetres = 6_000.0)
        val m2 = ChainageMatcher.match(pt2, gpsAccuracy = 3.0f, routeData = route)
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 106_000L,
            manualReferenceMetres = 106_025L,
            anchorDistanceAlongMetres = m2.distanceAlongAlignmentMetres,
            anchorPoint = pt2,
            gpsAccuracyMetres = 3.0f,
            calibrationCode = "CAL-02"
        )

        val calMap = mapOf(cal1.id to cal1, cal2.id to cal2)

        // At 3,100 m -> strictly closer to CAL-01
        val posNear1 = offsetPoint(17.4000, 78.5000, northMetres = 3_100.0)
        val res1 = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = ChainageMatcher.match(posNear1, gpsAccuracy = 3.0f, routeData = route),
            routeData = route,
            calibrations = calMap
        )
        assertEquals("CAL-01", res1.calibrationCode)

        // At 4,500 m (exact midpoint of overlap) with previous active CAL-01 -> hysteresis prevents oscillation
        val posMid = offsetPoint(17.4000, 78.5000, northMetres = 4_500.0)
        val resMid = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = ChainageMatcher.match(posMid, gpsAccuracy = 3.0f, routeData = route),
            routeData = route,
            calibrations = calMap,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals("Overlap midpoint should hold CAL-01 via hysteresis", "CAL-01", resMid.calibrationCode)

        // At 5,800 m -> outside CAL-01, cleanly transitions to CAL-02
        val posNear2 = offsetPoint(17.4000, 78.5000, northMetres = 5_800.0)
        val res2 = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = ChainageMatcher.match(posNear2, gpsAccuracy = 3.0f, routeData = route),
            routeData = route,
            calibrations = calMap,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals("Must transition automatically to CAL-02", "CAL-02", res2.calibrationCode)
        assertEquals(ChainageSource.CUSTOM_CORRECTION, res2.source)
    }

    // ------------------------------------------------------------------------
    // 7. GPS poor accuracy (> 35 m), signal loss & clean recovery
    // ------------------------------------------------------------------------
    @Test
    fun gpsPoorAccuracyAndLossRetainsLastReliableChainageAndRecoversCleanly() {
        ChainageMatcher.resetJumpValidationState()
        val (route, _) = buildStraightHighwayRoute()
        val tracker = ChainageProgressionTracker()

        // Valid fix at 1,000 m
        val pt1 = offsetPoint(17.4000, 78.5000, northMetres = 1_000.0)
        val r1 = tracker.processResult(
            ChainageMatcher.match(pt1, gpsAccuracy = 3.0f, routeData = route, fixTimeMs = 1_000L),
            routeId = route.id,
            nowMs = 1_000L,
            speedMps = 5.0f
        )
        val reliableMm = r1.effectivePreciseMillimetres!!
        assertFalse(r1.isUncertain)

        // Poor GPS accuracy (55 m > 35 m threshold) with wild jumped position at 1,800 m -> MUST retain last reliable chainage
        val wildPt = offsetPoint(17.4000, 78.5000, northMetres = 1_800.0)
        val rPoor = tracker.processResult(
            ChainageMatcher.match(wildPt, gpsAccuracy = 55.0f, routeData = route, previousResult = r1, fixTimeMs = 2_000L),
            routeId = route.id,
            nowMs = 2_000L,
            speedMps = 5.0f
        )
        assertTrue("Poor GPS accuracy > 35 m must flag uncertain", rPoor.isUncertain)
        assertEquals(
            "Poor GPS must retain last reliable chainage, never jump to wild fix",
            reliableMm,
            rPoor.effectivePreciseMillimetres
        )

        // Recovery with valid accurate GPS fix at 1,020 m -> updates smoothly
        val ptRecover = offsetPoint(17.4000, 78.5000, northMetres = 1_020.0)
        val rRecover = tracker.processResult(
            ChainageMatcher.match(ptRecover, gpsAccuracy = 3.5f, routeData = route, previousResult = rPoor, fixTimeMs = 5_000L),
            routeId = route.id,
            nowMs = 5_000L,
            speedMps = 5.0f
        )
        assertFalse("Good GPS recovery must clear uncertain flag", rRecover.isUncertain)
        assertTrue(
            "Recovered chainage must advance ~20 m from reliable anchor",
            abs((rRecover.effectivePreciseMillimetres!! - reliableMm) - 20_000L) <= 500L
        )
    }

    // ------------------------------------------------------------------------
    // 8. Millimetre precision (+0.001 m / -0.001 m) across ALL app modules
    // ------------------------------------------------------------------------
    @Test
    fun millimetrePrecisionConsistentAcrossModelsCodecWeatherExifAndDpr() {
        // Core Chainage millimetre arithmetic & formatting
        assertEquals("196+040.000", Chainage.formatMillimetres(196_040_000L))
        assertEquals("196+040.001", Chainage.formatMillimetres(196_040_001L))
        assertEquals("196+039.999", Chainage.formatMillimetres(196_039_999L))
        assertEquals(196_040_001L, Chainage.parseMillimetres("196+040.001"))
        assertEquals(196_039_999L, Chainage.parseMillimetres("196+039.999"))
        assertEquals("+0.001 m", Chainage.formatOffsetMillimetres(1L))
        assertEquals("-0.001 m", Chainage.formatOffsetMillimetres(-1L))

        // ChainageMatchResult display formatting (3 decimal places)
        val matchResult = ChainageMatchResult(
            chainage = Chainage(196_040L),
            preciseChainageMillimetres = 196_040_001L,
            rawUncorrectedChainage = Chainage(196_000L),
            rawPreciseChainageMillimetres = 196_000_000L,
            calibrationOffsetMillimetres = 40_001L,
            source = ChainageSource.CUSTOM_CORRECTION,
            confidence = MatchConfidence.HIGH,
            offsetMetres = 1.2
        )
        assertEquals(196_040_001L, matchResult.effectivePreciseMillimetres)
        assertEquals("196+040", matchResult.displayChainage)
        assertEquals("KM 196+040", matchResult.displayKmChainage)
        assertEquals("196+000", matchResult.displayRawChainage)

        // ManualChainageCalibrationState EXIF summary (standard visible format + internal mm preserved)
        val manualState = ManualChainageCalibrationState(
            isActive = true,
            mode = ManualChainageMode.DYNAMIC_CORRECTION,
            anchorChainageMetres = 196_040L,
            anchorChainageMillimetres = 196_040_001L,
            currentChainageMetres = 196_040L,
            currentChainageMillimetres = 196_040_002L,
            anchorRawAlignmentChainageMetres = 196_000L,
            anchorRawAlignmentChainageMillimetres = 196_000_000L,
            computedOffsetMetres = 40L,
            computedOffsetMillimetres = 40_001L,
            isDynamicAnchorCalibrated = true,
            travelDirection = TravelChainageDirection.FORWARD
        )
        assertEquals(196_040_002L, manualState.effectiveCurrentMillimetres)
        val exif = manualState.formatExifSummary()!!
        assertTrue("EXIF summary must contain standard visible reference 196+040: $exif", exif.contains("196+040"))
        assertTrue("EXIF summary must contain standard visible offset +40m: $exif", exif.contains("+40m"))

        // Weather module live location snapshot (standard visible format + stale GPS handling)
        val (route, _) = buildStraightHighwayRoute()
        val profile = ProjectProfile(highwayId = "NH-44", roadSide = RoadSide.LHS)
        val weatherSnap = buildLiveHighwayLocationSnapshot(
            matchResult = matchResult,
            locationState = LocationState(
                point = GeoPoint(17.4, 78.5),
                accuracy = 3.5f,
                status = LocationStatus.READY,
                lastFixTime = 10_000L
            ),
            projectProfile = profile,
            activeRoute = route,
            resolvedLocationName = "Hyderabad",
            nowMs = 11_000L
        )
        assertEquals("196+040", weatherSnap.currentChainageText)
        assertFalse(weatherSnap.isChainageStale)

        val staleMatchResult = matchResult.copy(
            isGpsStaleOrUnavailable = true,
            gpsAvailabilityStatus = "GPS Signal Lost",
            isUncertain = true
        )
        val staleWeatherSnap = buildLiveHighwayLocationSnapshot(
            matchResult = staleMatchResult,
            locationState = LocationState(status = LocationStatus.STALE, lastFixTime = 1_000L),
            projectProfile = profile,
            activeRoute = route,
            resolvedLocationName = "Hyderabad",
            nowMs = 60_000L
        )
        assertEquals("196+040", staleWeatherSnap.currentChainageText)
        assertTrue("Weather snapshot must mark stale when GPS is unavailable", staleWeatherSnap.isChainageStale)
        assertTrue("Weather staleReason must surface GPS Signal Lost", staleWeatherSnap.staleReason.contains("GPS Signal Lost", ignoreCase = true))

        // DPR / SmartNotesScreen exact millimetre internal chainage parsing & standard visible formatting
        assertEquals("196+040", formatHighwayChainageInput("196+040.001"))
        assertEquals(196_040.001, parseChainageMetres("196+040.001")!!, 0.0001)
        assertEquals(
            "DPR length diff must preserve exact 0.001 m (1 mm) precision",
            0.001,
            calculateChainageDiffMetres("196+040.000", "196+040.001"),
            0.00001
        )

        // KML/KMZ Calibration Codec millimetre round-trip preservation
        val cal = KmzManualCalibration(
            routeId = route.id,
            alignmentId = route.alignments.first().id,
            alignmentName = route.alignments.first().name,
            originalKmzMetres = 196_000L,
            manualReferenceMetres = 196_040L,
            originalKmzMillimetres = 196_000_000L,
            manualReferenceMillimetres = 196_040_001L,
            anchorDistanceAlongMetres = 5_000.0,
            calibrationCode = "CAL-01"
        )
        val baseKml = """<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Test</name></Document></kml>"""
        val updatedKml = KmlKmzCalibrationCodec.upsertCalibrationsInKmlXml(baseKml, route, listOf(cal))
        val extracted = KmlKmzCalibrationCodec.extractEmbeddedCalibrationsFromKmlXml(updatedKml)
        assertEquals(1, extracted.size)
        assertEquals(196_040_001L, extracted.first().manualReferenceMillimetres)
        assertEquals(196_000_000L, extracted.first().originalKmzMillimetres)
        assertEquals(40_001L, extracted.first().offsetMillimetres)
    }

    // ------------------------------------------------------------------------
    // 9. Lane / Carriageway (LHS vs RHS) scoped calibration selection
    // ------------------------------------------------------------------------
    @Test
    fun carriagewayScopedCalibrationsSelectMatchingLhsOrRhsReference() {
        ChainageMatcher.resetJumpValidationState()
        KmzCalibrationEngine.clearAnchorCache()
        val (route, _) = buildStraightHighwayRoute(startChainageMetres = 100_000L, lengthMetres = 10_000)
        val alignment = route.alignments.first()

        val pt = offsetPoint(17.4000, 78.5000, northMetres = 5_000.0)
        val baseMatch = ChainageMatcher.match(pt, gpsAccuracy = 3.0f, routeData = route)

        val calLhs = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 105_000L,
            manualReferenceMetres = 105_015L,
            anchorDistanceAlongMetres = baseMatch.distanceAlongAlignmentMetres,
            anchorPoint = pt,
            gpsAccuracyMetres = 3.0f,
            idOverride = "cal_lhs_105",
            calibrationCode = "CAL-LHS",
            laneOrDirection = "LHS"
        )

        val calRhs = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = alignment,
            originalKmzMetres = 105_000L,
            manualReferenceMetres = 105_085L,
            anchorDistanceAlongMetres = baseMatch.distanceAlongAlignmentMetres,
            anchorPoint = pt,
            gpsAccuracyMetres = 3.0f,
            idOverride = "cal_rhs_105",
            calibrationCode = "CAL-RHS",
            laneOrDirection = "RHS"
        )

        val calMap = mapOf(calLhs.id to calLhs, calRhs.id to calRhs)

        val appliedLhs = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = baseMatch,
            routeData = route,
            calibrations = calMap,
            activeLaneOrDirection = "LHS"
        )
        assertEquals("LHS carriageway must select CAL-LHS", "CAL-LHS", appliedLhs.calibrationCode)

        val appliedRhs = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = baseMatch,
            routeData = route,
            calibrations = calMap,
            activeLaneOrDirection = "RHS"
        )
        assertEquals("RHS carriageway must select CAL-RHS", "CAL-RHS", appliedRhs.calibrationCode)
        assertNotEquals(appliedLhs.effectivePreciseMillimetres, appliedRhs.effectivePreciseMillimetres)
    }

    // ------------------------------------------------------------------------
    // 10. Manual Continue Stable mode at 1 km/h slow walking
    // ------------------------------------------------------------------------
    @Test
    fun manualContinueStableModeUpdatesAt1KmhSlowWalking() {
        ChainageMatcher.resetJumpValidationState()
        val (route, _) = buildStraightHighwayRoute(startChainageMetres = 100_000L, lengthMetres = 5_000)
        val tracker = ChainageProgressionTracker()

        val startPt = offsetPoint(17.4000, 78.5000, northMetres = 1_000.0)
        val startLoc = LocationState(
            point = startPt,
            accuracy = 3.0f,
            bearing = 0.0f,
            speed = 0.28f,
            status = LocationStatus.READY,
            lastFixTime = 1_000L
        )
        val startMatch = ChainageMatcher.match(startPt, gpsAccuracy = 3.0f, bearing = 0.0f, routeData = route, fixTimeMs = 1_000L)
        var calState = tracker.establishManualCalibration(
            enteredChainage = Chainage(101_050L),
            mode = ManualChainageMode.CONTINUE_STABLE,
            currentAutoResult = startMatch,
            locationState = startLoc,
            routeId = route.id,
            nowMs = 1_000L,
            enteredMillimetres = 101_050_000L
        )

        var prevMm = calState.effectiveCurrentMillimetres!!
        var prevAuto = startMatch
        // Walk slowly at 1 km/h (0.28 m/s) for 6 fixes
        for (step in 1..6) {
            val tMs = 1_000L + step * 1_000L
            val pt = offsetPoint(17.4000, 78.5000, northMetres = 1_000.0 + step * 0.28)
            val loc = LocationState(
                point = pt,
                accuracy = 3.0f,
                bearing = 0.0f,
                speed = 0.28f,
                status = LocationStatus.READY,
                lastFixTime = tMs
            )
            val raw = ChainageMatcher.match(pt, gpsAccuracy = 3.0f, bearing = 0.0f, routeData = route, previousResult = prevAuto, fixTimeMs = tMs)
            prevAuto = raw
            val resolution = tracker.processWithManualCalibration(
                autoResult = raw,
                locationState = loc,
                routeData = route,
                calibration = calState,
                nowMs = tMs
            )
            calState = resolution.updatedCalibration
            val currMm = resolution.matchResult.effectivePreciseMillimetres!!
            assertTrue(
                "Continue Stable mode must progress at 1 km/h step $step (prev=$prevMm, curr=$currMm)",
                currMm > prevMm
            )
            prevMm = currMm
        }
        assertTrue(
            "Expected ~1.68 m slow-walk advancement in Continue Stable mode, got ${prevMm - 101_050_000L} mm",
            (prevMm - 101_050_000L) in 1_400L..1_950L
        )
    }
}
