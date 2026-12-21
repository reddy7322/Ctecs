package com.example

import com.example.geo.AutoProjectCandidate
import com.example.geo.AutoProjectDetector
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.AutoProjectMatchStatus
import com.example.model.AutoProjectSwitchingSettings
import com.example.model.Chainage
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/**
 * Unit tests for Feature B:
 * - Auto project detection & switching within 10 KM default radius
 * - Shortest perpendicular geodesic distance to LineString segments
 * - Stability validation (consecutive reliable fixes) & switching margin hysteresis
 * - Poor GPS rejection, GPS loss, invalid/empty KMZ/KML skipped
 * - Manual override respect and disabled mode
 * - Tied distances / overlapping corridors favor active project
 * - Cache invalidation on updated geometryVersion
 * - None within 10 KM -> NO NEARBY ALIGNMENT
 */
class AutoProjectDetectorTest {

    private val metresPerDegLngAt19 = 111_320.0 * cos(Math.toRadians(19.010))

    private fun makeCandidate(
        id: String,
        name: String,
        lng: Double,
        code: String = name,
        version: Long = 1L,
        validGeometry: Boolean = true
    ): AutoProjectCandidate {
        val p0 = GeoPoint(19.000, lng)
        val p1 = GeoPoint(19.020, lng)
        val alignments = if (validGeometry) {
            listOf(
                RouteAlignment(
                    id = "${id}_align",
                    name = "$name Line",
                    points = listOf(p0, p1),
                    carriagewayType = "MAIN",
                    direction = "INCREASING"
                )
            )
        } else {
            emptyList()
        }
        val route = RouteData(
            id = "${id}_route",
            name = "$name Route",
            fileName = "$id.kmz",
            markers = listOf(RouteMarker("m0", "KM 100+000", Chainage.fromMetres(100_000L), p0)),
            alignments = alignments,
            bounds = GeoBounds(19.000, 19.020, lng - 0.001, lng + 0.001),
            startChainage = Chainage.fromMetres(100_000L),
            endChainage = Chainage.fromMetres(102_220L)
        )
        return AutoProjectCandidate(
            projectId = id,
            projectName = name,
            projectCode = code,
            routes = listOf(route),
            geometryVersion = version
        )
    }

    private fun pointEastOf(baseLng: Double, eastMetres: Double, lat: Double = 19.010): GeoPoint =
        GeoPoint(lat, baseLng + (eastMetres / metresPerDegLngAt19))

    private fun reliableFix(
        point: GeoPoint,
        timeMs: Long,
        accuracy: Float = 6f,
        status: LocationStatus = LocationStatus.READY
    ): LocationState = LocationState(
        status = status,
        point = point,
        accuracy = accuracy,
        speed = 5f,
        lastFixTime = timeMs
    )

    @Test
    fun singleProjectWithin10Km_activatesAfterStabilityFixes() {
        val detector = AutoProjectDetector()
        val projectA = makeCandidate("proj_a", "Project A", lng = 72.870)
        val settings = AutoProjectSwitchingSettings(enabled = true, detectionRadiusMetres = 10_000.0, stabilityRequiredSamples = 3)
        val gps = pointEastOf(72.870, 500.0)
        val t0 = 1_000_000L

        val e1 = detector.evaluate(reliableFix(gps, t0), listOf(projectA), activeProjectId = null, settings = settings, nowMs = t0)
        assertEquals(AutoProjectMatchStatus.NEARBY_DETECTED, e1.status)
        assertNull(e1.shouldSwitchToProjectId)

        val e2 = detector.evaluate(reliableFix(gps, t0 + 2_000L), listOf(projectA), activeProjectId = null, settings = settings, nowMs = t0 + 2_000L)
        assertEquals(AutoProjectMatchStatus.NEARBY_DETECTED, e2.status)
        assertNull(e2.shouldSwitchToProjectId)

        val e3 = detector.evaluate(reliableFix(gps, t0 + 4_000L), listOf(projectA), activeProjectId = null, settings = settings, nowMs = t0 + 4_000L)
        assertEquals(AutoProjectMatchStatus.SWITCHED, e3.status)
        assertEquals("proj_a", e3.shouldSwitchToProjectId)
        assertTrue(e3.compactStatusText.contains("SWITCHED"))
    }

    @Test
    fun beyond10Km_reportsNoNearbyAlignment_andRetainsActiveProject() {
        val detector = AutoProjectDetector()
        val projectA = makeCandidate("proj_a", "Project A", lng = 72.870)
        val gpsFar = pointEastOf(72.870, 11_500.0) // 11.5 km away
        val t0 = 2_000_000L

        val res = detector.evaluate(
            locationState = reliableFix(gpsFar, t0),
            candidates = listOf(projectA),
            activeProjectId = "proj_a",
            settings = AutoProjectSwitchingSettings(),
            nowMs = t0
        )
        assertEquals(AutoProjectMatchStatus.NO_NEARBY_ALIGNMENT, res.status)
        assertEquals("NO NEARBY ALIGNMENT", res.compactStatusText)
        assertNull(res.shouldSwitchToProjectId)
        assertEquals("proj_a", res.activeProjectId)
    }

    @Test
    fun switchingCorridor_respectsMarginAndStabilityHysteresis() {
        val detector = AutoProjectDetector()
        val projA = makeCandidate("proj_a", "Project A", lng = 72.870)
        val projB = makeCandidate("proj_b", "Project B", lng = 72.870 + (2_000.0 / metresPerDegLngAt19))
        val settings = AutoProjectSwitchingSettings(
            enabled = true,
            detectionRadiusMetres = 10_000.0,
            stabilityRequiredSamples = 3,
            switchingMarginMetres = 150.0
        )
        val t0 = 3_000_000L

        // Midway (950 m from A, 1050 m from B -> margin not met) -> keep A
        val nearMid = pointEastOf(72.870, 1_040.0) // 960 m from B, 1040 m from A (diff 80 m <= 150 m)
        val midRes = detector.evaluate(reliableFix(nearMid, t0), listOf(projA, projB), "proj_a", settings, t0)
        assertEquals(AutoProjectMatchStatus.ACTIVE, midRes.status)
        assertNull(midRes.shouldSwitchToProjectId)

        // Clearly closer to B (300 m from B, 1700 m from A -> diff 1400 m > 150 m)
        val nearB = pointEastOf(72.870, 1_700.0)
        val s1 = detector.evaluate(reliableFix(nearB, t0 + 2_000L), listOf(projA, projB), "proj_a", settings, t0 + 2_000L)
        assertNull(s1.shouldSwitchToProjectId)
        val s2 = detector.evaluate(reliableFix(nearB, t0 + 4_000L), listOf(projA, projB), "proj_a", settings, t0 + 4_000L)
        assertNull(s2.shouldSwitchToProjectId)
        val s3 = detector.evaluate(reliableFix(nearB, t0 + 6_000L), listOf(projA, projB), "proj_a", settings, t0 + 6_000L)
        assertEquals(AutoProjectMatchStatus.SWITCHED, s3.status)
        assertEquals("proj_b", s3.shouldSwitchToProjectId)
    }

    @Test
    fun overlappingTie_favorsCurrentlyActiveProject() {
        val detector = AutoProjectDetector()
        val projA = makeCandidate("proj_a", "Project A", lng = 72.870)
        val projB = makeCandidate("proj_b", "Project B", lng = 72.870)
        val gps = pointEastOf(72.870, 20.0)
        val t0 = 4_000_000L

        val res = detector.evaluate(
            locationState = reliableFix(gps, t0),
            candidates = listOf(projB, projA),
            activeProjectId = "proj_a",
            settings = AutoProjectSwitchingSettings(stabilityRequiredSamples = 1),
            nowMs = t0
        )
        assertEquals(AutoProjectMatchStatus.ACTIVE, res.status)
        assertNull(res.shouldSwitchToProjectId)
    }

    @Test
    fun poorGpsAndMissingGps_areSafelyRejectedWithoutSwitching() {
        val detector = AutoProjectDetector()
        val projA = makeCandidate("proj_a", "Project A", lng = 72.870)
        val gps = pointEastOf(72.870, 10.0)
        val t0 = 5_000_000L

        val poor = detector.evaluate(
            locationState = reliableFix(gps, t0, accuracy = 120f, status = LocationStatus.POOR_ACCURACY),
            candidates = listOf(projA),
            activeProjectId = null,
            nowMs = t0
        )
        assertEquals(AutoProjectMatchStatus.GPS_SEARCHING, poor.status)
        assertNull(poor.shouldSwitchToProjectId)

        val missing = detector.evaluate(
            locationState = null,
            candidates = listOf(projA),
            activeProjectId = null,
            nowMs = t0 + 1_000L
        )
        assertEquals(AutoProjectMatchStatus.GPS_SEARCHING, missing.status)
        assertNull(missing.shouldSwitchToProjectId)
    }

    @Test
    fun manualOverrideAndDisabledMode_preventUnexpectedAutoSwitch() {
        val detector = AutoProjectDetector()
        val projA = makeCandidate("proj_a", "Project A", lng = 72.870)
        val projB = makeCandidate("proj_b", "Project B", lng = 72.870 + (1_500.0 / metresPerDegLngAt19))
        val nearB = pointEastOf(72.870, 1_450.0)
        val t0 = 6_000_000L

        // Disabled mode never switches
        val disabled = detector.evaluate(
            reliableFix(nearB, t0),
            listOf(projA, projB),
            activeProjectId = "proj_a",
            settings = AutoProjectSwitchingSettings(enabled = false),
            nowMs = t0
        )
        assertEquals(AutoProjectMatchStatus.DISABLED, disabled.status)
        assertNull(disabled.shouldSwitchToProjectId)

        // Manual override respected while near anchor
        detector.onManualProjectSelected("proj_a", nearB, nowMs = t0)
        val manual = detector.evaluate(
            reliableFix(nearB, t0 + 2_000L),
            listOf(projA, projB),
            activeProjectId = "proj_a",
            settings = AutoProjectSwitchingSettings(enabled = true, stabilityRequiredSamples = 1),
            nowMs = t0 + 2_000L
        )
        assertEquals(AutoProjectMatchStatus.MANUAL_OVERRIDE, manual.status)
        assertNull(manual.shouldSwitchToProjectId)
    }

    @Test
    fun invalidGeometrySkipped_andGeometryVersionUpdateRefreshesCache() {
        val detector = AutoProjectDetector()
        val invalid = makeCandidate("proj_invalid", "Empty KMZ", lng = 72.870, validGeometry = false)
        val farV1 = makeCandidate("proj_b", "Project B", lng = 72.870 + (20_000.0 / metresPerDegLngAt19), version = 1L)
        val gps = pointEastOf(72.870, 50.0)
        val t0 = 7_000_000L

        val initial = detector.evaluate(
            reliableFix(gps, t0),
            listOf(invalid, farV1),
            activeProjectId = null,
            settings = AutoProjectSwitchingSettings(stabilityRequiredSamples = 1),
            nowMs = t0
        )
        assertEquals(AutoProjectMatchStatus.NO_NEARBY_ALIGNMENT, initial.status)

        // Replace geometry of proj_b with bumped version now passing right near gps
        val nearV2 = makeCandidate("proj_b", "Project B", lng = 72.870, version = 2L)
        val updated = detector.evaluate(
            reliableFix(gps, t0 + 2_000L),
            listOf(invalid, nearV2),
            activeProjectId = null,
            settings = AutoProjectSwitchingSettings(stabilityRequiredSamples = 1),
            nowMs = t0 + 2_000L
        )
        assertEquals(AutoProjectMatchStatus.SWITCHED, updated.status)
        assertNotNull(updated.shouldSwitchToProjectId)
        assertEquals("proj_b", updated.shouldSwitchToProjectId)
    }
}
