package com.example

import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.navigation.ActiveChainageNavigationTarget
import com.example.navigation.ChainageLiveNavigationTracker
import com.example.navigation.ChainageNavigationResolver
import com.example.navigation.ChainageTravelDirection
import com.example.navigation.DestinationResolutionStatus
import com.example.navigation.ExternalNavApp
import com.example.navigation.ExternalNavigationLauncher
import com.example.navigation.LiveNavStatus
import com.example.parser.KmzParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ChainageNavigationCorrectionTest {

    private fun loadRealNh58Route(): RouteData {
        val candidates = listOf(
            File("src/test/resources/sample_nh58.kmz"),
            File("app/src/test/resources/sample_nh58.kmz")
        )
        val kmzFile = candidates.firstOrNull { it.exists() }
        assertNotNull("sample_nh58.kmz must exist in test resources", kmzFile)
        return kmzFile!!.inputStream().use { input ->
            KmzParser.parse(input, "sample_nh58.kmz")
        }
    }

    private fun straightRouteWithEquation(equationExtraGeomMetres: Double = 200.0): RouteData {
        // 5 km nominal route (100+000 to 105+000) with a physical extra 200m detour inside 102+000..103+000
        // (4% discrepancy — previously silently hidden by the old 5% mask!)
        val latPerM = 1.0 / 111_195.0
        val pts = listOf(
            GeoPoint(20.0, 73.0),
            GeoPoint(20.0 + 1000.0 * latPerM, 73.0),
            GeoPoint(20.0 + 2000.0 * latPerM, 73.0),
            GeoPoint(20.0 + (3000.0 + equationExtraGeomMetres) * latPerM, 73.0),
            GeoPoint(20.0 + (4000.0 + equationExtraGeomMetres) * latPerM, 73.0),
            GeoPoint(20.0 + (5000.0 + equationExtraGeomMetres) * latPerM, 73.0)
        )
        val markers = pts.mapIndexed { idx, p ->
            val km = 100 + idx
            RouteMarker("m_$km", "$km+000", Chainage.fromMetres(km * 1000L), p)
        }
        return RouteData(
            id = "route_eq",
            name = "NH-EQ Test",
            fileName = "nh_eq.kmz",
            markers = markers,
            alignments = listOf(RouteAlignment("align_eq", "Mainline EQ", pts, direction = "INCREASING")),
            bounds = GeoBounds(pts.first().latitude, pts.last().latitude, 73.0, 73.0),
            startChainage = Chainage.fromMetres(100_000L),
            endChainage = Chainage.fromMetres(105_000L)
        )
    }

    @Test
    fun realNh58KmzGeneratesAccurateRouteSliceInIncreasingAndDecreasingDirections() {
        val route = loadRealNh58Route()
        val align = route.alignments.firstOrNull { it.points.size >= 2 }
        assertNotNull("NH-58 must have alignment geometry", align)
        val startMarker = route.markers.firstOrNull { it.chainage.metres in 140_000L..141_000L }
            ?: route.markers.first()
        val destMarker = route.markers.firstOrNull { it.chainage.metres in 145_000L..146_000L }
            ?: route.markers.last()

        val matchStart = ChainageMatcher.match(
            gpsPoint = startMarker.point,
            gpsAccuracy = 4.0f,
            routeData = route
        )
        val inc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = destMarker.chainage.format(),
            matchResult = matchStart,
            activeRoute = route
        )
        assertTrue(inc.canStartNavigation)
        assertTrue(inc.isRouteContinuous)
        assertNotNull(inc.routeSlice)
        assertTrue(inc.routeSlice!!.points.size >= 2)
        assertEquals(ChainageTravelDirection.INCREASING, inc.travelDirection)

        val matchEnd = ChainageMatcher.match(
            gpsPoint = destMarker.point,
            gpsAccuracy = 4.0f,
            routeData = route
        )
        val dec = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = startMarker.chainage.format(),
            matchResult = matchEnd,
            activeRoute = route
        )
        assertTrue(dec.canStartNavigation)
        assertEquals(ChainageTravelDirection.DECREASING, dec.travelDirection)
    }

    @Test
    fun chainageEquationOf4PercentIsNeverSilentlyMasked() {
        val route = straightRouteWithEquation(equationExtraGeomMetres = 200.0)
        val match = ChainageMatcher.match(route.markers.first().point, 3.0f, routeData = route)
        val calc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "105+000",
            matchResult = match,
            activeRoute = route
        )
        assertTrue("200m equation on 5km route must be flagged", calc.hasChainageEquationOnSpan)
        assertEquals(5000L, calc.chainageDifferenceMetres)
        assertNotNull(calc.alignmentTravelDistanceMetres)
        assertTrue(
            "Alignment travel distance must reflect ~5200m, was ${calc.alignmentTravelDistanceMetres}",
            abs(calc.alignmentTravelDistanceMetres!! - 5200L) <= 15L
        )
        assertNotNull(calc.chainageEquationNote)
        assertTrue(calc.equationSpans.isNotEmpty())
    }

    @Test
    fun multiAlignmentDoesNotMixDistanceAlongAcrossLhsAndRhs() {
        val latPerM = 1.0 / 111_195.0
        val lhsPts = (0..4).map { km -> GeoPoint(21.0 + km * 1000.0 * latPerM, 74.0) }
        val rhsPts = (0..4).map { km -> GeoPoint(21.0 + km * 1000.0 * latPerM, 74.0004) }
        val markers = (0..4).map { km ->
            RouteMarker("m_$km", "${50 + km}+000", Chainage.fromMetres((50 + km) * 1000L), lhsPts[km])
        }
        val route = RouteData(
            id = "route_dual",
            name = "Dual Carriageway",
            fileName = "dual.kmz",
            markers = markers,
            alignments = listOf(
                RouteAlignment("align_lhs", "LHS Track", lhsPts, direction = "INCREASING", carriagewayType = "LHS"),
                RouteAlignment("align_rhs", "RHS Track", rhsPts, direction = "DECREASING", carriagewayType = "RHS")
            ),
            bounds = GeoBounds(lhsPts.first().latitude, lhsPts.last().latitude, 74.0, 74.0004),
            startChainage = Chainage.fromMetres(50_000L),
            endChainage = Chainage.fromMetres(54_000L)
        )
        // Deliberately pass a bogus distanceAlongAlignmentMetres from the OTHER alignment
        val staleOtherMatch = ChainageMatchResult(
            chainage = Chainage.fromMetres(51_000L),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 4f,
            detectedSide = "RHS",
            matchedAlignmentId = "align_lhs",
            matchedAlignmentName = "LHS Track",
            matchedSegmentIndex = 1,
            projectedPoint = rhsPts[1],
            distanceAlongAlignmentMetres = 3800.0 // wrong alignment value
        )
        val calc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "53+000",
            matchResult = staleOtherMatch,
            activeRoute = route,
            projectRoadSide = RoadSide.RHS
        )
        assertEquals("align_rhs", calc.alignmentId)
        assertNotNull(calc.alignmentTravelDistanceMetres)
        assertTrue(
            "Must re-project onto align_rhs (~2000m), not mix 3800m from align_lhs; got ${calc.alignmentTravelDistanceMetres}",
            abs(calc.alignmentTravelDistanceMetres!! - 2000L) <= 50L
        )
    }

    @Test
    fun disconnectedAlignmentGapIsDetectedAndBlocksNavigation() {
        // Jump > 12km between vertex 1 and 2
        val pts = listOf(
            GeoPoint(22.0, 75.0),
            GeoPoint(22.009, 75.0),
            GeoPoint(22.200, 75.0) // ~21km jump
        )
        val markers = listOf(
            RouteMarker("m1", "10+000", Chainage.fromMetres(10_000L), pts[0]),
            RouteMarker("m2", "11+000", Chainage.fromMetres(11_000L), pts[1]),
            RouteMarker("m3", "32+000", Chainage.fromMetres(32_000L), pts[2])
        )
        val route = RouteData(
            id = "route_gap",
            name = "Disconnected Route",
            fileName = "gap.kmz",
            markers = markers,
            alignments = listOf(RouteAlignment("align_gap", "Gap Line", pts)),
            bounds = GeoBounds(22.0, 22.2, 75.0, 75.0),
            startChainage = Chainage.fromMetres(10_000L),
            endChainage = Chainage.fromMetres(32_000L)
        )
        val match = ChainageMatcher.match(pts[0], 4f, routeData = route)
        val calc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "32+000",
            matchResult = match,
            activeRoute = route
        )
        assertFalse("Disconnected alignment must not be marked continuous", calc.isRouteContinuous)
        assertFalse("Disconnected alignment must block Start Navigation", calc.canStartNavigation)
        assertNotNull(calc.unavailableReason)
    }

    @Test
    fun binarySearchInterpolationAndCacheKeyCollisionSafety() {
        val ptsA = (0..10).map { i -> GeoPoint(19.0 + i * 0.001, 72.8) }
        val ptsB = ptsA.mapIndexed { idx, p -> if (idx == 5) GeoPoint(p.latitude, 72.805) else p }
        val markers = listOf(
            RouteMarker("s", "0+000", Chainage.fromMetres(0L), ptsA.first()),
            RouteMarker("e", "1+100", Chainage.fromMetres(1100L), ptsA.last())
        )
        val cachedA = ChainageMatcher.getOrCreateCachedGeometry(RouteAlignment("same_id", "A", ptsA), markers)
        val cachedB = ChainageMatcher.getOrCreateCachedGeometry(RouteAlignment("same_id", "B", ptsB), markers)
        assertTrue(
            "Edited interior geometry must not collide in spatial cache",
            cachedB.totalLengthM > cachedA.totalLengthM + 100.0
        )

        val mid = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedA, cachedA.totalLengthM * 0.5)
        assertTrue(abs(mid.latitude - 19.005) < 0.0005)
        assertEquals(ptsA.first().latitude, ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedA, -10.0).latitude, 1e-6)
        assertEquals(ptsA.last().latitude, ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedA, cachedA.totalLengthM + 50.0).latitude, 1e-6)
    }

    @Test
    fun liveNavigationTrackerEnforcesGpsReliabilityOffRouteAndConsecutiveArrival() {
        val latPerM = 1.0 / 111_195.0
        val destPt = GeoPoint(19.0 + 1000.0 * latPerM, 72.0)
        val target = ActiveChainageNavigationTarget(
            destinationChainage = Chainage.fromMetres(101_000L),
            destinationPoint = destPt,
            alignmentName = "Main",
            routeId = "r1",
            travelDirection = ChainageTravelDirection.INCREASING,
            initialDistanceMetres = 1000L,
            alignmentId = "a1",
            destinationAlignmentDistanceMetres = 1000.0
        )
        val tracker = ChainageLiveNavigationTracker()
        assertEquals(LiveNavStatus.READY, tracker.startNavigation(target).status)

        // Poor GPS -> GPS_UNCERTAIN
        val uncertain = tracker.update(
            matchResult = ChainageMatchResult(chainage = Chainage.fromMetres(100_990L), confidence = MatchConfidence.LOW, gpsAccuracy = 80f, timestamp = 1L),
            gpsPoint = destPt,
            gpsAccuracy = 80f,
            routeData = null
        )
        assertEquals(LiveNavStatus.GPS_UNCERTAIN, uncertain?.status)

        // Off route -> OFF_ROUTE
        val offRoute = tracker.update(
            matchResult = ChainageMatchResult(chainage = Chainage.fromMetres(100_990L), confidence = MatchConfidence.HIGH, gpsAccuracy = 5f, offsetMetres = 140.0, timestamp = 2L),
            gpsPoint = destPt,
            gpsAccuracy = 5f,
            routeData = null
        )
        assertEquals(LiveNavStatus.OFF_ROUTE, offRoute?.status)

        // Single reliable arrival fix must NOT falsely declare reached
        val firstHit = tracker.update(
            matchResult = ChainageMatchResult(chainage = Chainage.fromMetres(100_995L), confidence = MatchConfidence.HIGH, gpsAccuracy = 4f, offsetMetres = 2.0, matchedAlignmentId = "a1", matchedSegmentIndex = 0, distanceAlongAlignmentMetres = 995.0, timestamp = 3L),
            gpsPoint = destPt,
            gpsAccuracy = 4f,
            routeData = null
        )
        assertEquals(LiveNavStatus.NAVIGATING, firstHit?.status)
        assertFalse(tracker.consumeArrivalNotification())

        // Second consecutive reliable fix confirms Destination Reached
        val secondHit = tracker.update(
            matchResult = ChainageMatchResult(chainage = Chainage.fromMetres(101_000L), confidence = MatchConfidence.HIGH, gpsAccuracy = 4f, offsetMetres = 1.5, matchedAlignmentId = "a1", matchedSegmentIndex = 0, distanceAlongAlignmentMetres = 1000.0, timestamp = 4L),
            gpsPoint = destPt,
            gpsAccuracy = 4f,
            routeData = null
        )
        assertEquals(LiveNavStatus.DESTINATION_REACHED, secondHit?.status)
        assertTrue(tracker.consumeArrivalNotification())
        assertFalse("Notification must only fire once", tracker.consumeArrivalNotification())

        tracker.clear()
        assertEquals(null, tracker.getState())
    }

    @Test
    fun inputParsingAndExternalNavigationIntentsValidateCoordinates() {
        assertEquals(196_494L, ChainageNavigationResolver.parseAndValidateDestinationChainage("196+494").first?.metres)
        assertEquals(196_494L, ChainageNavigationResolver.parseAndValidateDestinationChainage("196.494").first?.metres)
        assertEquals(196_400L, ChainageNavigationResolver.parseAndValidateDestinationChainage("196/400").first?.metres)
        assertEquals(null, ChainageNavigationResolver.parseAndValidateDestinationChainage("-10+000").first)

        val origin = GeoPoint(19.01, 72.85)
        val dest = GeoPoint(19.05, 72.87)
        val gMaps = ExternalNavigationLauncher.buildDirectionsIntent(ExternalNavApp.GOOGLE_MAPS, origin, dest, "196+494")
        assertTrue(gMaps.dataString.orEmpty().contains("origin=19.010000,72.850000"))
        assertTrue(gMaps.dataString.orEmpty().contains("destination=19.050000,72.870000"))

        val mappls = ExternalNavigationLauncher.buildDirectionsIntent(ExternalNavApp.MAPPLS, origin, dest, "196+494")
        assertTrue(mappls.dataString.orEmpty().contains("maps.mappls.com/direction"))
        assertTrue(mappls.dataString.orEmpty().contains("19.010000,72.850000;19.050000,72.870000"))

        val mapplsNoOrigin = ExternalNavigationLauncher.buildDirectionsIntent(ExternalNavApp.MAPPLS, GeoPoint(0.0, 0.0), dest, "196+494")
        assertTrue("Invalid (0,0) origin must be dropped", mapplsNoOrigin.dataString.orEmpty().startsWith("geo:"))
    }

    @Test
    fun unknownRoadSideDoesNotSilentlyDefaultToRhs() {
        val calc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "100+000",
            matchResult = ChainageMatchResult(confidence = MatchConfidence.NO_MATCH, detectedSide = ""),
            activeRoute = null,
            projectRoadSide = RoadSide.NONE
        )
        assertEquals("Uncertain", calc.currentSideLabel)
    }

    @Test
    fun preferredDistanceAlongDisambiguatesBackEquationSpan() {
        val latPerM = 1.0 / 111_195.0
        // Section 1: 0..1000m (100+000 -> 101+000)
        // Back equation at 1000m drops back to 100+500, then increases to 101+500 at 2000m
        val pts = listOf(
            GeoPoint(20.0, 73.0),
            GeoPoint(20.0 + 1000.0 * latPerM, 73.0),
            GeoPoint(20.0 + 1001.0 * latPerM, 73.0),
            GeoPoint(20.0 + 2001.0 * latPerM, 73.0)
        )
        val markers = listOf(
            RouteMarker("m0", "100+000", Chainage.fromMetres(100_000L), pts[0]),
            RouteMarker("m1", "101+000", Chainage.fromMetres(101_000L), pts[1]),
            RouteMarker("m2", "100+500", Chainage.fromMetres(100_500L), pts[2]),
            RouteMarker("m3", "101+500", Chainage.fromMetres(101_500L), pts[3])
        )
        val route = RouteData(
            id = "route_back_eq",
            name = "Back Eq Route",
            fileName = "back_eq.kmz",
            markers = markers,
            alignments = listOf(RouteAlignment("a_back", "Back Eq", pts)),
            bounds = GeoBounds(pts.first().latitude, pts.last().latitude, 73.0, 73.0),
            startChainage = Chainage.fromMetres(100_000L),
            endChainage = Chainage.fromMetres(101_500L)
        )
        // 100+750 exists around ~750m AND around ~1251m
        val nearFirst = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(
            routeData = route,
            originalKmzMetres = 100_750L,
            targetAlignment = route.alignments.first(),
            preferredDistanceAlongMetres = 700.0
        )
        val nearSecond = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(
            routeData = route,
            originalKmzMetres = 100_750L,
            targetAlignment = route.alignments.first(),
            preferredDistanceAlongMetres = 1300.0
        )
        assertTrue("Expected first span (~750m), got ${nearFirst.distanceAlongAlignmentMetres}", nearFirst.distanceAlongAlignmentMetres < 900.0)
        assertTrue("Expected second span (~1251m), got ${nearSecond.distanceAlongAlignmentMetres}", nearSecond.distanceAlongAlignmentMetres > 1100.0)
    }

    @Test
    fun exact141500To143525ContinuousRouteShows2025KmAndHidesCenterlineName() {
        val latPerM = 1.0 / 111_195.0
        val pts = (0..5).map { km -> GeoPoint(19.0 + km * 1000.0 * latPerM, 72.8) }
        val markers = (0..5).map { km ->
            RouteMarker("m_$km", "${140 + km}+000", Chainage.fromMetres((140 + km) * 1000L), pts[km])
        }
        val route = RouteData(
            id = "route_141",
            name = "NH-48 Corridor",
            fileName = "nh48.kmz",
            markers = markers,
            alignments = listOf(
                RouteAlignment("a_cl", "NH-48 Centerline", pts, direction = "INCREASING", carriagewayType = "MAIN")
            ),
            bounds = GeoBounds(pts.first().latitude, pts.last().latitude, 72.8, 72.8),
            startChainage = Chainage.fromMetres(140_000L),
            endChainage = Chainage.fromMetres(145_000L)
        )
        val match = ChainageMatchResult(
            chainage = Chainage.fromMetres(141_500L),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 4f,
            detectedSide = "LHS",
            matchedAlignmentId = "a_cl",
            matchedAlignmentName = "NH-48 Centerline",
            matchedSegmentIndex = 1,
            projectedPoint = GeoPoint(19.0 + 1500.0 * latPerM, 72.8),
            distanceAlongAlignmentMetres = 1500.0
        )
        val calc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "143+525",
            matchResult = match,
            activeRoute = route,
            projectRoadSide = RoadSide.LHS
        )
        assertTrue(calc.canStartNavigation)
        assertEquals(2025L, calc.chainageDifferenceMetres)
        assertEquals("2.025 km", calc.formattedChainageDifference)
        assertTrue(
            "Physical route distance should be ~2025m, was ${calc.alignmentTravelDistanceMetres}",
            abs((calc.alignmentTravelDistanceMetres ?: 0L) - 2025L) <= 10L
        )
        assertEquals("Route: Valid", calc.routeStatusLabel)
        assertTrue(calc.directionStatusLabel.startsWith("↑"))
        assertFalse(
            "Main navigation display name must never contain Centerline, got '${calc.alignmentName}'",
            calc.alignmentName.contains("centerline", ignoreCase = true)
        )
        assertFalse(
            "locationDetailsText must not contain Centerline or raw lat/lng",
            calc.locationDetailsText.contains("centerline", ignoreCase = true)
        )
    }

    @Test
    fun shortestPathRouterPicksShortestConnectedPathAndBlocksOppositeCarriagewayShortcut() {
        val latPerM = 1.0 / 111_195.0
        val lngPerM = 1.0 / (111_195.0 * kotlin.math.cos(Math.toRadians(20.0)))
        val pStart = GeoPoint(20.0, 73.0)
        val pEnd = GeoPoint(20.0 + 2000.0 * latPerM, 73.0)

        // Direct valid route: 2000m
        val directAlign = RouteAlignment(
            id = "direct_main",
            name = "Direct Main",
            points = listOf(pStart, pEnd),
            carriagewayType = "MAIN"
        )
        // Longer connected detour: 2000m + ~600m lateral excursion
        val detourMid = GeoPoint(20.0 + 1000.0 * latPerM, 73.0 + 600.0 * lngPerM)
        val detourAlign = RouteAlignment(
            id = "detour_main",
            name = "Detour Branch",
            points = listOf(pStart, detourMid, pEnd),
            carriagewayType = "MAIN"
        )
        // Separate opposite carriageway alignment (must NEVER be used as shortcut)
        val rhsAlign = RouteAlignment(
            id = "opp_rhs",
            name = "RHS Opposite",
            points = listOf(pStart, pEnd),
            carriagewayType = "RHS"
        )
        val lhsAlign = RouteAlignment(
            id = "own_lhs",
            name = "LHS Own",
            points = listOf(GeoPoint(20.0, 73.0005), GeoPoint(20.0 + 2000.0 * latPerM, 73.0005)),
            carriagewayType = "LHS"
        )

        val route = RouteData(
            id = "route_sp",
            name = "Shortest Path Test",
            fileName = "sp.kmz",
            markers = listOf(
                RouteMarker("s", "10+000", Chainage.fromMetres(10_000L), pStart),
                RouteMarker("e", "12+000", Chainage.fromMetres(12_000L), pEnd)
            ),
            alignments = listOf(directAlign, detourAlign, lhsAlign, rhsAlign),
            bounds = GeoBounds(20.0, 20.02, 73.0, 73.01),
            startChainage = Chainage.fromMetres(10_000L),
            endChainage = Chainage.fromMetres(12_000L)
        )

        val best = com.example.navigation.ChainageShortestPathRouter.findShortestValidRoute(
            routeData = route,
            startAlignment = detourAlign,
            startDistAlongM = 0.0,
            destAlignment = detourAlign,
            destDistAlongM = detourAlign.totalLengthMetres,
            preferredSide = null,
            nominalChainageDiffMetres = 2000L
        )
        assertTrue(best.isValid)
        assertTrue("Expected shortest route (~2000m via direct_main), got ${best.totalPhysicalDistanceMetres}", best.totalPhysicalDistanceMetres < 2050.0)
        assertTrue("Expected path to switch to direct_main", best.pathAlignmentIds.contains("direct_main"))

        val crossSide = com.example.navigation.ChainageShortestPathRouter.findShortestValidRoute(
            routeData = route,
            startAlignment = lhsAlign,
            startDistAlongM = 0.0,
            destAlignment = rhsAlign,
            destDistAlongM = 1000.0,
            preferredSide = "LHS",
            nominalChainageDiffMetres = 1000L
        )
        assertFalse("Opposite carriageway shortcut LHS->RHS must be rejected", crossSide.isValid)
    }

    @Test
    fun parallelCarriagewayMarkerIsolationPreventsCrossSideContamination() {
        val latPerM = 1.0 / 111_195.0
        val lhsPts = listOf(GeoPoint(20.0, 73.0), GeoPoint(20.0 + 1000.0 * latPerM, 73.0))
        val rhsPts = listOf(GeoPoint(20.0, 73.0002), GeoPoint(20.0 + 1000.0 * latPerM, 73.0002))
        val mixedMarkers = listOf(
            RouteMarker("l0", "LHS 100+000", Chainage.fromMetres(100_000L), lhsPts[0], folderName = "LHS"),
            RouteMarker("l1", "LHS 101+000", Chainage.fromMetres(101_000L), lhsPts[1], folderName = "LHS"),
            // Intentionally offset RHS stone values close to LHS (< 30m away!)
            RouteMarker("r0", "RHS 105+000", Chainage.fromMetres(105_000L), rhsPts[0], folderName = "RHS"),
            RouteMarker("r1", "RHS 104+000", Chainage.fromMetres(104_000L), rhsPts[1], folderName = "RHS")
        )
        val cachedLhs = ChainageMatcher.getOrCreateCachedGeometry(
            RouteAlignment("lhs_only", "LHS Carriageway", lhsPts, carriagewayType = "LHS"),
            mixedMarkers
        )
        val cachedRhs = ChainageMatcher.getOrCreateCachedGeometry(
            RouteAlignment("rhs_only", "RHS Carriageway", rhsPts, carriagewayType = "RHS"),
            mixedMarkers
        )
        assertTrue(cachedLhs.mappedMarkers.all { it.chainageMetres in 100_000L..101_000L })
        assertTrue(cachedRhs.mappedMarkers.all { it.chainageMetres in 104_000L..105_000L })
    }

    @Test
    fun temporaryGpsLossHoldsDirectionAndOffRouteRecoversCleanly() {
        val latPerM = 1.0 / 111_195.0
        val destPt = GeoPoint(19.0 + 1000.0 * latPerM, 72.0)
        val target = ActiveChainageNavigationTarget(
            destinationChainage = Chainage.fromMetres(101_000L),
            destinationPoint = destPt,
            alignmentName = "Main",
            routeId = "r_hold",
            travelDirection = ChainageTravelDirection.INCREASING,
            initialDistanceMetres = 1000L,
            alignmentId = "a_hold",
            destinationAlignmentDistanceMetres = 1000.0
        )
        val tracker = ChainageLiveNavigationTracker()
        tracker.startNavigation(target)

        // Confirmed navigating fix
        val nav1 = tracker.update(
            matchResult = ChainageMatchResult(
                chainage = Chainage.fromMetres(100_300L),
                confidence = MatchConfidence.HIGH,
                gpsAccuracy = 5f,
                offsetMetres = 2.0,
                matchedAlignmentId = "a_hold",
                matchedSegmentIndex = 0,
                distanceAlongAlignmentMetres = 300.0,
                timestamp = 10L
            ),
            gpsPoint = GeoPoint(19.0 + 300.0 * latPerM, 72.0),
            gpsAccuracy = 5f,
            routeData = null
        )
        assertEquals(LiveNavStatus.NAVIGATING, nav1?.status)
        val heldDir = nav1?.travelDirectionLabel
        val heldDist = nav1?.remainingAlignmentDistanceMetres

        // Temporary GPS signal loss must HOLD previous chainage, distance & direction
        val lost = tracker.update(
            matchResult = ChainageMatchResult(confidence = MatchConfidence.NO_MATCH, gpsAccuracy = 999f, isUncertain = true, timestamp = 11L),
            gpsPoint = null,
            gpsAccuracy = 999f,
            routeData = null
        )
        assertEquals(LiveNavStatus.GPS_UNCERTAIN, lost?.status)
        assertEquals(heldDir, lost?.travelDirectionLabel)
        assertEquals(heldDist, lost?.remainingAlignmentDistanceMetres)
        assertEquals(Chainage.fromMetres(100_300L), lost?.currentChainage)

        // Off-route excursion (> 100m)
        val off = tracker.update(
            matchResult = ChainageMatchResult(
                chainage = Chainage.fromMetres(100_400L),
                confidence = MatchConfidence.HIGH,
                gpsAccuracy = 5f,
                offsetMetres = 160.0,
                timestamp = 12L
            ),
            gpsPoint = GeoPoint(19.0 + 400.0 * latPerM, 72.002),
            gpsAccuracy = 5f,
            routeData = null
        )
        assertEquals(LiveNavStatus.OFF_ROUTE, off?.status)
        assertEquals("Route: Off Route", off?.routeStatusLabel)

        // Return to route -> recovers cleanly to NAVIGATING with updated remaining distance
        val recovered = tracker.update(
            matchResult = ChainageMatchResult(
                chainage = Chainage.fromMetres(100_550L),
                confidence = MatchConfidence.HIGH,
                gpsAccuracy = 4f,
                offsetMetres = 3.0,
                matchedAlignmentId = "a_hold",
                matchedSegmentIndex = 0,
                distanceAlongAlignmentMetres = 550.0,
                timestamp = 13L
            ),
            gpsPoint = GeoPoint(19.0 + 550.0 * latPerM, 72.0),
            gpsAccuracy = 4f,
            routeData = null
        )
        assertEquals(LiveNavStatus.NAVIGATING, recovered?.status)
        assertEquals("Route: Valid", recovered?.routeStatusLabel)
        assertEquals(450L, recovered?.remainingAlignmentDistanceMetres)
    }

    @Test
    fun largeAlignmentWith1000VerticesResolvesFastAndAccurately() {
        val latPerM = 1.0 / 111_195.0
        val pts = (0..1000).map { i -> GeoPoint(19.0 + i * 10.0 * latPerM, 72.5) }
        val markers = (0..10).map { km ->
            RouteMarker("lm_$km", "${50 + km}+000", Chainage.fromMetres((50 + km) * 1000L), pts[km * 100])
        }
        val route = RouteData(
            id = "route_large_1000",
            name = "Large 10km Route",
            fileName = "large.kmz",
            markers = markers,
            alignments = listOf(RouteAlignment("a_large", "Large Line", pts, direction = "INCREASING")),
            bounds = GeoBounds(pts.first().latitude, pts.last().latitude, 72.5, 72.5),
            startChainage = Chainage.fromMetres(50_000L),
            endChainage = Chainage.fromMetres(60_000L)
        )
        val match = ChainageMatcher.match(pts[250], 4f, routeData = route)
        val startMs = System.nanoTime()
        val calc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "57+500",
            matchResult = match,
            activeRoute = route
        )
        val elapsedMs = (System.nanoTime() - startMs) / 1_000_000L
        assertTrue(calc.canStartNavigation)
        assertTrue("Large alignment resolution took too long: ${elapsedMs}ms", elapsedMs < 2000L)
        assertTrue(abs((calc.alignmentTravelDistanceMetres ?: 0L) - 5000L) <= 20L)
    }
}
