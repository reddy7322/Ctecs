package com.example

import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageProgressionTrend
import com.example.model.ChainageSource
import com.example.model.DirectionControlMode
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartDirectionPreferences
import com.example.navigation.SmartDirectionManager
import com.example.ui.home.formatAlignmentOffsetDistance
import com.example.ui.home.formatHomeChainageOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/**
 * Unit tests for Feature A:
 * - Automatic direction detection at speed >= 10 km/h (increasing = LHS ↑, decreasing = RHS ↓)
 * - Stability filter against temporary GPS fluctuations
 * - Retaining last confirmed direction below 10 km/h and when stationary
 * - GPS loss without inventing direction
 * - Respecting manual override mode
 * - Dynamic shortest perpendicular geodesic offset distance (including > 1 km) and formatting
 */
class AutoDirectionAndOffsetTest {

    private fun buildNorthSouthRoute(): RouteData {
        val p0 = GeoPoint(19.000, 72.870)
        val p1 = GeoPoint(19.020, 72.870)
        val p2 = GeoPoint(19.040, 72.870)
        return RouteData(
            id = "route_auto_dir",
            name = "NH-48 Test",
            fileName = "nh48.kmz",
            markers = listOf(
                RouteMarker("m0", "KM 168+000", Chainage.fromMetres(168_000L), p0),
                RouteMarker("m1", "KM 170+220", Chainage.fromMetres(170_220L), p1),
                RouteMarker("m2", "KM 172+440", Chainage.fromMetres(172_440L), p2)
            ),
            alignments = listOf(
                RouteAlignment(
                    id = "align_main",
                    name = "Main Centerline",
                    points = listOf(p0, p1, p2),
                    carriagewayType = "MAIN",
                    direction = "INCREASING"
                )
            ),
            bounds = GeoBounds(19.000, 19.040, 72.869, 72.871),
            startChainage = Chainage.fromMetres(168_000L),
            endChainage = Chainage.fromMetres(172_440L)
        )
    }

    private fun buildCurvedRoute(): RouteData {
        val a = GeoPoint(19.000, 72.870)
        val b = GeoPoint(19.010, 72.870)
        val c = GeoPoint(19.010, 72.880)
        return RouteData(
            id = "route_curved",
            name = "Curved Highway",
            fileName = "curved.kmz",
            markers = listOf(
                RouteMarker("m0", "KM 100+000", Chainage.fromMetres(100_000L), a),
                RouteMarker("m1", "KM 101+112", Chainage.fromMetres(101_112L), b),
                RouteMarker("m2", "KM 102+160", Chainage.fromMetres(102_160L), c)
            ),
            alignments = listOf(
                RouteAlignment(
                    id = "align_curve",
                    name = "Curve Centerline",
                    points = listOf(a, b, c),
                    carriagewayType = "MAIN",
                    direction = "INCREASING"
                )
            ),
            bounds = GeoBounds(19.000, 19.011, 72.869, 72.881),
            startChainage = Chainage.fromMetres(100_000L),
            endChainage = Chainage.fromMetres(102_160L)
        )
    }

    private fun makeLocation(
        point: GeoPoint,
        speedKmh: Float,
        timeMs: Long,
        accuracy: Float = 5f,
        status: LocationStatus = LocationStatus.READY
    ): LocationState = LocationState(
        status = status,
        point = point,
        accuracy = accuracy,
        speed = speedKmh / 3.6f,
        lastFixTime = timeMs
    )

    private fun makeMatch(
        chainageMetres: Long,
        point: GeoPoint,
        offsetMetres: Double = 8.0,
        alignmentName: String = "Main Centerline",
        confidence: MatchConfidence = MatchConfidence.HIGH
    ): ChainageMatchResult = ChainageMatchResult(
        chainage = Chainage.fromMetres(chainageMetres),
        source = ChainageSource.KMZ,
        confidence = confidence,
        offsetMetres = offsetMetres,
        signedLateralOffsetMetres = offsetMetres,
        matchedAlignmentName = alignmentName,
        projectedPoint = point
    )

    @Test
    fun speedAtOrAbove10Kmh_increasingChainage_confirmsLhsUp() {
        val manager = SmartDirectionManager()
        val route = buildNorthSouthRoute()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)
        val t0 = 1_000_000L

        // Anchor fix + 2 consecutive increasing fixes at 12 km/h
        manager.evaluate(
            locationState = makeLocation(GeoPoint(19.001, 72.870), speedKmh = 12f, timeMs = t0),
            matchResult = makeMatch(168_100L, GeoPoint(19.001, 72.870)),
            routeData = route,
            preferences = prefs,
            nowMs = t0
        )
        manager.evaluate(
            locationState = makeLocation(GeoPoint(19.0012, 72.870), speedKmh = 12f, timeMs = t0 + 2_000L),
            matchResult = makeMatch(168_120L, GeoPoint(19.0012, 72.870)),
            routeData = route,
            preferences = prefs,
            nowMs = t0 + 2_000L
        )
        val state = manager.evaluate(
            locationState = makeLocation(GeoPoint(19.0014, 72.870), speedKmh = 12f, timeMs = t0 + 4_000L),
            matchResult = makeMatch(168_140L, GeoPoint(19.0014, 72.870)),
            routeData = route,
            preferences = prefs,
            nowMs = t0 + 4_000L
        )

        assertEquals("LHS", state.confirmedSide)
        assertEquals(ChainageProgressionTrend.INCREASING, state.chainageTrend)
        assertEquals("↑", state.directionArrow)
    }

    @Test
    fun speedAtOrAbove10Kmh_decreasingChainage_confirmsRhsDown() {
        val manager = SmartDirectionManager()
        val route = buildNorthSouthRoute()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)
        val t0 = 2_000_000L

        manager.evaluate(
            locationState = makeLocation(GeoPoint(19.010, 72.870), speedKmh = 10f, timeMs = t0),
            matchResult = makeMatch(169_100L, GeoPoint(19.010, 72.870)),
            routeData = route,
            preferences = prefs,
            nowMs = t0
        )
        manager.evaluate(
            locationState = makeLocation(GeoPoint(19.0098, 72.870), speedKmh = 10f, timeMs = t0 + 2_000L),
            matchResult = makeMatch(169_080L, GeoPoint(19.0098, 72.870)),
            routeData = route,
            preferences = prefs,
            nowMs = t0 + 2_000L
        )
        val state = manager.evaluate(
            locationState = makeLocation(GeoPoint(19.0096, 72.870), speedKmh = 10f, timeMs = t0 + 4_000L),
            matchResult = makeMatch(169_060L, GeoPoint(19.0096, 72.870)),
            routeData = route,
            preferences = prefs,
            nowMs = t0 + 4_000L
        )

        assertEquals("RHS", state.confirmedSide)
        assertEquals(ChainageProgressionTrend.DECREASING, state.chainageTrend)
        assertEquals("↓", state.directionArrow)
    }

    @Test
    fun singleOppositeSpike_doesNotFlipDirection_andLowSpeedRetainsConfirmedDirection() {
        val manager = SmartDirectionManager()
        val route = buildNorthSouthRoute()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)
        val t0 = 3_000_000L

        // Establish LHS ↑
        manager.evaluate(makeLocation(GeoPoint(19.005, 72.870), 18f, t0), makeMatch(168_500L, GeoPoint(19.005, 72.870)), route, prefs, t0)
        manager.evaluate(makeLocation(GeoPoint(19.0052, 72.870), 18f, t0 + 2_000L), makeMatch(168_520L, GeoPoint(19.0052, 72.870)), route, prefs, t0 + 2_000L)
        val confirmed = manager.evaluate(makeLocation(GeoPoint(19.0054, 72.870), 18f, t0 + 4_000L), makeMatch(168_540L, GeoPoint(19.0054, 72.870)), route, prefs, t0 + 4_000L)
        assertEquals("LHS", confirmed.confirmedSide)

        // Single decreasing GPS noise spike must NOT flip direction
        val afterSpike = manager.evaluate(
            makeLocation(GeoPoint(19.0053, 72.870), 18f, t0 + 6_000L),
            makeMatch(168_532L, GeoPoint(19.0053, 72.870)),
            route,
            prefs,
            t0 + 6_000L
        )
        assertEquals("LHS", afterSpike.confirmedSide)
        assertEquals("↑", afterSpike.directionArrow)

        // Slow down below 10 km/h and send decreasing jitter -> MUST retain LHS ↑
        val slow1 = manager.evaluate(
            makeLocation(GeoPoint(19.0052, 72.870), 4f, t0 + 8_000L),
            makeMatch(168_520L, GeoPoint(19.0052, 72.870)),
            route,
            prefs,
            t0 + 8_000L
        )
        val slow2 = manager.evaluate(
            makeLocation(GeoPoint(19.0050, 72.870), 0f, t0 + 10_000L),
            makeMatch(168_500L, GeoPoint(19.0050, 72.870)),
            route,
            prefs,
            t0 + 10_000L
        )
        assertEquals("LHS", slow1.confirmedSide)
        assertEquals("LHS", slow2.confirmedSide)
        assertEquals("↑", slow2.directionArrow)
    }

    @Test
    fun manualOverride_isNeverOverwrittenByAutoDirection() {
        val manager = SmartDirectionManager()
        val route = buildNorthSouthRoute()
        val manualPrefs = SmartDirectionPreferences(
            controlMode = DirectionControlMode.MANUAL_OVERRIDE,
            manualOverrideSide = "RHS",
            manualSelectedAtMs = 4_000_000L
        )
        val t0 = 4_000_000L

        val s1 = manager.evaluate(makeLocation(GeoPoint(19.005, 72.870), 45f, t0), makeMatch(168_500L, GeoPoint(19.005, 72.870)), route, manualPrefs, t0)
        val s2 = manager.evaluate(makeLocation(GeoPoint(19.006, 72.870), 45f, t0 + 2_000L), makeMatch(168_600L, GeoPoint(19.006, 72.870)), route, manualPrefs, t0 + 2_000L)
        val s3 = manager.evaluate(makeLocation(GeoPoint(19.007, 72.870), 45f, t0 + 4_000L), makeMatch(168_700L, GeoPoint(19.007, 72.870)), route, manualPrefs, t0 + 4_000L)

        assertEquals("RHS", s1.confirmedSide)
        assertEquals("RHS", s2.confirmedSide)
        assertEquals("RHS", s3.confirmedSide)
        assertTrue(s3.isManualOverride)
    }

    @Test
    fun gpsLoss_neverInventsDirection() {
        val manager = SmartDirectionManager()
        val route = buildNorthSouthRoute()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)

        val state = manager.evaluate(
            locationState = null,
            matchResult = null,
            routeData = route,
            preferences = prefs,
            nowMs = 5_000_000L
        )
        assertNull(state.confirmedSide)
    }

    @Test
    fun computeNearestAlignmentOffset_worksCloseFarCurvedAndInvalid() {
        val nsRoute = buildNorthSouthRoute()
        val metresPerDegLng = 111_320.0 * cos(Math.toRadians(19.010))

        // Close offset: 12 m East of alignment
        val closePt = GeoPoint(19.010, 72.870 + (12.0 / metresPerDegLng))
        val closeDist = ChainageMatcher.computeNearestAlignmentOffsetMetres(closePt, nsRoute)
        assertNotNull(closeDist)
        assertEquals(12.0, closeDist!!, 1.0)

        // Far offset: 1.2 km East of alignment
        val farPt12 = GeoPoint(19.010, 72.870 + (1_200.0 / metresPerDegLng))
        val farDist12 = ChainageMatcher.computeNearestAlignmentOffsetMetres(farPt12, nsRoute)
        assertNotNull(farDist12)
        assertEquals(1_200.0, farDist12!!, 15.0)
        assertEquals("↔ 1.2 km", formatHomeChainageOffset(farDist12, true, MatchConfidence.NO_MATCH, ChainageSource.KMZ))

        // Far offset: 2.4 km East of alignment
        val farPt24 = GeoPoint(19.010, 72.870 + (2_400.0 / metresPerDegLng))
        val farDist24 = ChainageMatcher.computeNearestAlignmentOffsetMetres(farPt24, nsRoute)
        assertNotNull(farDist24)
        assertEquals(2_400.0, farDist24!!, 20.0)
        assertEquals("↔ 2.4 km", formatHomeChainageOffset(farDist24, true, MatchConfidence.NO_MATCH, ChainageSource.KMZ))

        // Curved alignment perpendicular offset (~45 m north of East-West leg)
        val curvedRoute = buildCurvedRoute()
        val metresPerDegLat = 111_132.0
        val curvePt = GeoPoint(19.010 + (45.0 / metresPerDegLat), 72.875)
        val curveDist = ChainageMatcher.computeNearestAlignmentOffsetMetres(curvePt, curvedRoute)
        assertNotNull(curveDist)
        assertEquals(45.0, curveDist!!, 2.0)

        // Invalid / missing alignment -> null
        assertNull(ChainageMatcher.computeNearestAlignmentOffsetMetres(closePt, null))
        val emptyRoute = nsRoute.copy(alignments = emptyList())
        assertNull(ChainageMatcher.computeNearestAlignmentOffsetMetres(closePt, emptyRoute))
        assertNull(ChainageMatcher.computeNearestAlignmentOffsetMetres(GeoPoint(Double.NaN, 72.870), nsRoute))
    }

    @Test
    fun offsetFormatting_matchesMetresAndKmRules() {
        assertEquals("8 m", formatAlignmentOffsetDistance(8.2))
        assertEquals("45 m", formatAlignmentOffsetDistance(45.4))
        assertEquals("850 m", formatAlignmentOffsetDistance(850.0))
        assertEquals("1.2 km", formatAlignmentOffsetDistance(1_200.0))
        assertEquals("2.4 km", formatAlignmentOffsetDistance(2_400.0))
        assertEquals("--", formatAlignmentOffsetDistance(null))
        assertEquals("--", formatAlignmentOffsetDistance(Double.NaN))
        assertEquals("↔ 12 m", formatHomeChainageOffset(12.0, true, MatchConfidence.HIGH, ChainageSource.KMZ))
        assertEquals("↔ --", formatHomeChainageOffset(null, true, MatchConfidence.NO_MATCH, ChainageSource.KMZ))
        assertEquals("↔ --", formatHomeChainageOffset(12.0, false, MatchConfidence.HIGH, ChainageSource.KMZ))
        assertEquals("↔ --", formatHomeChainageOffset(12.0, true, MatchConfidence.HIGH, ChainageSource.MANUAL))
        assertTrue(GeoUtils.distanceMetres(GeoPoint(19.0, 72.87), GeoPoint(19.0, 72.87)) == 0.0)
    }
}
