package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.AlignmentStoneState
import com.example.model.CalibrationComparisonScope
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.TravelChainageDirection
import com.example.ui.MainViewModel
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
import kotlin.math.abs

/**
 * Comprehensive verification for KMZ Calibration Map and Before/After 500 m Table live-position
 * synchronization, partial-polyline vs full-marker-corridor alignment resolution, forward/reverse
 * tracking, alignment switching, GPS-unavailable/stale handling, range integrity, and monotonic
 * async sequence protection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzCalibrationMapAndTableLiveSyncTest {

    private val baseLat = 29.4000
    private val baseLng = 77.7000
    private val degLatPerMetre = 1.0 / 111_194.9266

    @Before
    fun setUp() {
        KmzCalibrationEngine.clearAnchorCache()
        ChainageMatcher.resetJumpValidationState()
    }

    /**
     * Reproduces the real NH-58 KMZ structure:
     * - Full 80 km marker corridor covering 130+000..209+500 (markers every 500 m)
     * - Partial nominal polyline covering ONLY 163+500..209+500 (46 km / 46 KM stones)
     */
    private fun buildPartialPolylineFullMarkersRoute(
        routeId: String = "route-nh58-50m",
        markerStartM: Long = 130_000L,
        markerEndM: Long = 209_500L,
        polylineStartM: Long = 163_500L
    ): RouteData {
        val markers = mutableListOf<RouteMarker>()
        val polyPoints = mutableListOf<GeoPoint>()
        var chM = markerStartM
        while (chM <= markerEndM) {
            val dFromStart = chM - markerStartM
            val pt = GeoPoint(baseLat + dFromStart * degLatPerMetre, baseLng)
            val ch = Chainage(chM)
            markers.add(RouteMarker("m-$chM", ch.format(), ch, pt))
            if (chM >= polylineStartM) {
                polyPoints.add(pt)
            }
            chM += 500L
        }
        val partialPolyline = RouteAlignment(
            id = "align-nh58-cl",
            name = "Muzzafarnagar-Haridwar-NH-58-50m Centreline",
            points = polyPoints,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = routeId,
            name = "NH-58 Corridor",
            fileName = "Muzzafarnagar-Haridwar-NH-58-50m.kmz",
            markers = markers,
            alignments = listOf(partialPolyline),
            bounds = GeoBounds(
                minLat = baseLat,
                maxLat = baseLat + (markerEndM - markerStartM) * degLatPerMetre,
                minLng = baseLng - 0.02,
                maxLng = baseLng + 0.02
            ),
            startChainage = Chainage(markerStartM),
            endChainage = Chainage(markerEndM),
            selectedAlignmentId = partialPolyline.id
        )
    }

    private fun pointForChainage(
        chainageMetres: Long,
        corridorStartM: Long = 130_000L,
        lateralWestMetres: Double = 0.0
    ): GeoPoint {
        val d = chainageMetres - corridorStartM
        val lat = baseLat + d * degLatPerMetre
        val degLngPerMetre = 1.0 / (111_194.9266 * kotlin.math.cos(Math.toRadians(lat)))
        return GeoPoint(lat, baseLng - lateralWestMetres * degLngPerMetre)
    }

    private fun matchAt(
        route: RouteData,
        gpsPoint: GeoPoint,
        calibrations: Map<String, com.example.model.KmzManualCalibration>,
        travelDirection: TravelChainageDirection = TravelChainageDirection.FORWARD,
        gpsAccuracy: Float = 3.0f
    ): ChainageMatchResult {
        val baseMatch = ChainageMatcher.match(
            gpsPoint = gpsPoint,
            gpsAccuracy = gpsAccuracy,
            routeData = route,
            previousResult = null
        )
        val rawCh = baseMatch.rawUncorrectedChainage ?: baseMatch.chainage!!
        val rawMm = baseMatch.effectiveRawPreciseMillimetres ?: rawCh.totalMillimetres
        val eval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = rawCh,
            distanceAlongAlignmentMetres = baseMatch.distanceAlongAlignmentMetres,
            routeData = route,
            calibrations = calibrations,
            matchedAlignmentId = baseMatch.matchedAlignmentId,
            matchedAlignmentName = baseMatch.matchedAlignmentName,
            rawChainageMillimetres = rawMm,
            gpsAccuracyMetres = gpsAccuracy
        )
        return baseMatch.copy(
            chainage = eval.outputChainage,
            rawUncorrectedChainage = rawCh,
            preciseChainageMillimetres = eval.outputChainageMillimetres,
            rawPreciseChainageMillimetres = rawMm,
            travelDirection = travelDirection,
            source = if (eval.isCalibratedOutputActive) ChainageSource.CUSTOM_CORRECTION else ChainageSource.KMZ
        )
    }

    /**
     * Test A – Screenshot Reference Scenario:
     * Partial polyline (163+500..209+500) + full marker corridor (130+000..209+500).
     * Live GPS at 132+189 -> CAL-01 (ref 132+000, +53 m, ±2.5 km) -> live calibrated 132+242.
     * Both Map stones/anchor/vehicle AND Before/After Table MUST show 130+000..134+500 (NEVER 163+500..169K).
     */
    @Test
    fun testA_screenshotReference_partialPolylineMarkerCorridor_mapAndTableShowActual132RangeNot163to169() {
        val route = buildPartialPolylineFullMarkersRoute()
        val nominalAlign = route.alignments.first()

        // Create CAL-01 at original 131+947 -> manual ref 132+000 (+53 m), ±2.5 km coverage
        val calAnchorGps = pointForChainage(131_947L, lateralWestMetres = 16.4)
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = nominalAlign,
            originalKmzMetres = 131_947L,
            manualReferenceMetres = 132_000L,
            anchorPoint = calAnchorGps,
            calibrationCode = "CAL-01",
            gpsAccuracyMetres = 3.0f
        )
        assertEquals(53L, cal01.offsetMetres)
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        // Live vehicle GPS at original 132+189, L 16.4 m, FWD -> calibrated 132+242
        val liveGps = pointForChainage(132_189L, lateralWestMetres = 16.4)
        val liveMatch = matchAt(route, liveGps, calMap, TravelChainageDirection.FORWARD, 3.0f)

        assertEquals(KmzCalibrationEngine.MARKER_CORRIDOR_ALIGNMENT_ID, liveMatch.matchedAlignmentId)
        assertTrue(
            "Expected live calibrated chainage near 132+242, got ${liveMatch.chainage?.format()}",
            abs((liveMatch.chainage?.metres ?: 0L) - 132_242L) <= 2L
        )

        // 1. Shared live sync state
        val liveSync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(
            routeData = route,
            matchResult = liveMatch,
            currentGpsPoint = liveGps,
            currentGpsAccuracy = 3.0f,
            calibrations = calMap
        )
        assertTrue(liveSync.isGpsLiveAndValid)
        assertFalse(liveSync.isGpsStaleOrUnavailable)
        assertTrue("Expected full marker-corridor geometry for 132+xxx position", liveSync.isUsingMarkerCorridorGeometry)
        assertNotNull(liveSync.geometryAlignment)
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, liveSync.liveEvaluation?.status)
        assertEquals(cal01.id, liveSync.activeCalibrationAtCurrentPosition?.id)

        // 2. Map alignment stones + anchor + vehicle position along shared geometryAlignment
        val stones = KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = route,
            targetAlignment = liveSync.nominalAlignment,
            calibrations = calMap,
            currentDistanceAlongMetres = liveSync.distanceAlongGeometryMetres,
            isTravelDecreasingAlongAlignment = false,
            includeHalfKmMarkers = true,
            focusOriginalChainageMetres = liveSync.currentOriginalKmzMetres,
            matchedAlignmentId = liveMatch.matchedAlignmentId,
            geometryAlignmentOverride = liveSync.geometryAlignment
        )
        val kmStones = stones.filter { it.isKmStone }
        assertTrue("Expected full 80 KM stones across corridor, got ${kmStones.size}", kmStones.size >= 79)
        assertEquals(130_000L, kmStones.first().chainageMetres)

        val currentStone = kmStones.firstOrNull { it.state == AlignmentStoneState.CURRENT }
        assertNotNull("Expected a CURRENT KM stone near 132K", currentStone)
        assertEquals("Current stone must be 132K, NOT 165K", 132_000L, currentStone!!.chainageMetres)
        assertEquals("Current stone inside CAL-01 must reflect +53 m", 132_053L, currentStone.correctedChainageMetres)

        // CAL-01 anchor on geometryAlignment must sit near 1,947 m (131+947), NOT near 165K
        val anchorDistOnGeom = KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(
            calibration = cal01,
            routeData = route,
            targetAlignment = liveSync.geometryAlignment
        )
        assertTrue(
            "Expected CAL-01 anchor distance near 1,947 m along 130+000 corridor, got $anchorDistOnGeom",
            abs(anchorDistOnGeom - 1_947.0) <= 5.0
        )
        assertTrue(
            "Vehicle distance (~2,189 m) must be ~242 m ahead of CAL-01 anchor (~1,947 m)",
            abs((liveSync.distanceAlongGeometryMetres!! - anchorDistOnGeom) - 242.0) <= 5.0
        )

        // 3. Before / After 500 m Table MUST show 130+000..134+500 with +53 m and ZERO 163+500..165+500 rows
        val rows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = liveSync.nominalAlignment,
            calibrations = calMap,
            activeCalibration = liveSync.activeCalibrationAtCurrentPosition,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = liveSync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = liveSync.distanceAlongGeometryMetres,
            matchedAlignmentId = liveMatch.matchedAlignmentId,
            geometryAlignmentOverride = liveSync.geometryAlignment,
            isGpsUnavailableOrStale = liveSync.isGpsStaleOrUnavailable
        )
        assertTrue("Expected rows in active 132+xxx calibration range", rows.isNotEmpty())
        assertTrue(
            "ZERO stale 163+xxx..169+xxx rows may appear in table: ${rows.map { it.originalFormatted }}",
            rows.none { it.originalKmzMetres >= 160_000L }
        )
        assertTrue("Table must include 132+000", rows.any { it.originalKmzMetres == 132_000L })
        assertTrue("Table must include verified ref 131+947", rows.any { it.originalKmzMetres == 131_947L && it.isVerifiedReference })
        rows.forEach { row ->
            assertTrue("Row ${row.originalFormatted} must be calibrated with +53 m", row.isCalibrated)
            assertEquals(53L, row.offsetMetres)
            assertEquals(row.originalKmzMetres + 53L, row.correctedMetres)
        }
        val currentRow = rows.singleOrNull { it.isCurrentVehicleRow }
        assertNotNull("Expected single highlighted current vehicle row near 132+189", currentRow)
        assertEquals(132_000L, currentRow!!.originalKmzMetres)
    }

    /**
     * Test B – Map Movement Test:
     * Moving GPS along the corridor (131+000 -> 132+242 -> 133+500 -> 165+000) updates vehicle
     * distance and current KM stone continuously without getting stuck at stale coordinates.
     */
    @Test
    fun testB_mapMovement_vehicleMarkerAndCurrentStoneFollowLiveGpsContinuously() {
        val route = buildPartialPolylineFullMarkersRoute()
        val calMap = emptyMap<String, com.example.model.KmzManualCalibration>()
        val checkpoints = listOf(131_000L, 132_000L, 133_500L, 165_000L)
        var prevDist = -1.0

        checkpoints.forEach { targetCh ->
            val gps = pointForChainage(targetCh)
            val match = matchAt(route, gps, calMap, TravelChainageDirection.FORWARD)
            val sync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(
                routeData = route,
                matchResult = match,
                currentGpsPoint = gps,
                currentGpsAccuracy = 3.0f,
                calibrations = calMap
            )
            assertTrue(sync.isGpsLiveAndValid)
            assertEquals(targetCh, sync.currentOriginalKmzMetres)
            val cached = ChainageMatcher.getOrCreateCachedGeometry(sync.geometryAlignment!!, route.markers)
            val vehicleGeo = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(
                cached,
                sync.distanceAlongGeometryMetres!!
            )
            assertTrue(
                "Projected map vehicle point must match GPS within 10 m at $targetCh",
                com.example.geo.GeoUtils.distanceMetres(vehicleGeo, gps) <= 10.0
            )
            // When staying in marker corridor, distance strictly increases
            if (sync.isUsingMarkerCorridorGeometry) {
                assertTrue("Expected monotonic distance increase along corridor", sync.distanceAlongGeometryMetres!! > prevDist)
                prevDist = sync.distanceAlongGeometryMetres!!
            }
        }
    }

    /**
     * Test C – Table Movement Test:
     * Starting at 165+500 (on partial polyline) and moving to 132+242 (marker corridor) immediately
     * refreshes the Before/After Table to 132+xxx with ZERO leftover 163+500..165+500 rows.
     */
    @Test
    fun testC_tableMovement_movingFrom165500To132242ClearsOld165RowsImmediately() {
        val route = buildPartialPolylineFullMarkersRoute()
        val calMap = emptyMap<String, com.example.model.KmzManualCalibration>()

        // Position 1: 165+500 (inside partial polyline)
        val gps1 = pointForChainage(165_500L)
        val match1 = matchAt(route, gps1, calMap)
        val sync1 = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(route, match1, gps1, 3.0f, calMap)
        val rows1 = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = sync1.nominalAlignment,
            calibrations = calMap,
            activeCalibration = sync1.activeCalibrationAtCurrentPosition,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = sync1.currentOriginalKmzMetres,
            currentDistanceAlongMetres = sync1.distanceAlongGeometryMetres,
            matchedAlignmentId = match1.matchedAlignmentId,
            geometryAlignmentOverride = sync1.geometryAlignment
        )
        assertTrue(rows1.any { it.originalKmzMetres == 165_500L && it.isCurrentVehicleRow })

        // Position 2: 132+242 (outside partial polyline, inside full marker corridor)
        val gps2 = pointForChainage(132_242L)
        val match2 = matchAt(route, gps2, calMap)
        val sync2 = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(route, match2, gps2, 3.0f, calMap)
        val rows2 = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = sync2.nominalAlignment,
            calibrations = calMap,
            activeCalibration = sync2.activeCalibrationAtCurrentPosition,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = sync2.currentOriginalKmzMetres,
            currentDistanceAlongMetres = sync2.distanceAlongGeometryMetres,
            matchedAlignmentId = match2.matchedAlignmentId,
            geometryAlignmentOverride = sync2.geometryAlignment
        )
        assertTrue("Expected rows around 132+000..134+500", rows2.any { it.originalKmzMetres == 132_000L && it.isCurrentVehicleRow })
        assertTrue("ZERO stale 163+500..165+500 rows may remain after moving to 132+242", rows2.none { it.originalKmzMetres >= 160_000L })
    }

    /**
     * Test D – 500 m Interval Test:
     * Preserves strict 500 m spacing across ACTIVE_RANGE, CUSTOM_RANGE, and FULL_ALIGNMENT.
     */
    @Test
    fun testD_500mIntervalPreservedAcrossAllScopes() {
        val route = buildPartialPolylineFullMarkersRoute()
        val gps = pointForChainage(132_000L)
        val match = matchAt(route, gps, emptyMap())
        val sync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(route, match, gps, 3.0f, emptyMap())

        val activeRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = sync.nominalAlignment,
            calibrations = emptyMap(),
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = sync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = sync.distanceAlongGeometryMetres,
            matchedAlignmentId = match.matchedAlignmentId,
            geometryAlignmentOverride = sync.geometryAlignment
        )
        assertTrue(activeRows.size >= 8)
        for (i in 1 until activeRows.size) {
            assertEquals(500L, activeRows[i].originalKmzMetres - activeRows[i - 1].originalKmzMetres)
        }

        val customRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = sync.nominalAlignment,
            calibrations = emptyMap(),
            scope = CalibrationComparisonScope.CUSTOM_RANGE,
            customStartMetres = 131_000L,
            customEndMetres = 133_500L,
            currentOriginalKmzMetres = sync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = sync.distanceAlongGeometryMetres,
            matchedAlignmentId = match.matchedAlignmentId,
            geometryAlignmentOverride = sync.geometryAlignment
        )
        assertEquals(listOf(131_000L, 131_500L, 132_000L, 132_500L, 133_000L, 133_500L), customRows.map { it.originalKmzMetres })

        val fullRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = sync.nominalAlignment,
            calibrations = emptyMap(),
            scope = CalibrationComparisonScope.FULL_ALIGNMENT,
            currentOriginalKmzMetres = sync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = sync.distanceAlongGeometryMetres,
            matchedAlignmentId = match.matchedAlignmentId,
            geometryAlignmentOverride = sync.geometryAlignment
        )
        assertEquals(130_000L, fullRows.first().originalKmzMetres)
        assertEquals(209_500L, fullRows.last().originalKmzMetres)
        for (i in 1 until fullRows.size) {
            assertEquals(500L, fullRows[i].originalKmzMetres - fullRows[i - 1].originalKmzMetres)
        }
    }

    /**
     * Test E – Forward & Reverse Direction Test:
     * Both FORWARD (increasing) and REVERSE (decreasing) travel classify stones accurately,
     * never invert calibration boundaries, and keep table rows synchronized.
     */
    @Test
    fun testE_forwardAndReverseTravel_nonInvertedBoundariesAndConsistentStonesAndTable() {
        val route = buildPartialPolylineFullMarkersRoute()
        val nominalAlign = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = nominalAlign,
            originalKmzMetres = 132_000L,
            manualReferenceMetres = 132_053L,
            calibrationCode = "CAL-01"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)
        val liveGps = pointForChainage(132_000L)

        // Forward travel: 131K is PASSED, 132K is CURRENT, 133K is UPCOMING
        val fwdMatch = matchAt(route, liveGps, calMap, TravelChainageDirection.FORWARD)
        val fwdSync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(route, fwdMatch, liveGps, 3.0f, calMap)
        val fwdStones = KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = route,
            targetAlignment = fwdSync.nominalAlignment,
            calibrations = calMap,
            currentDistanceAlongMetres = fwdSync.distanceAlongGeometryMetres,
            isTravelDecreasingAlongAlignment = false,
            focusOriginalChainageMetres = fwdSync.currentOriginalKmzMetres,
            matchedAlignmentId = fwdMatch.matchedAlignmentId,
            geometryAlignmentOverride = fwdSync.geometryAlignment
        ).filter { it.isKmStone }
        assertEquals(AlignmentStoneState.PASSED, fwdStones.first { it.chainageMetres == 131_000L }.state)
        assertEquals(AlignmentStoneState.CURRENT, fwdStones.first { it.chainageMetres == 132_000L }.state)
        assertEquals(AlignmentStoneState.UPCOMING, fwdStones.first { it.chainageMetres == 133_000L }.state)

        // Reverse travel: 133K is PASSED, 132K is CURRENT, 131K is UPCOMING; calibration range still active!
        val revMatch = matchAt(route, liveGps, calMap, TravelChainageDirection.REVERSE)
        val revSync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(route, revMatch, liveGps, 3.0f, calMap)
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, revSync.liveEvaluation?.status)
        val revStones = KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = route,
            targetAlignment = revSync.nominalAlignment,
            calibrations = calMap,
            currentDistanceAlongMetres = revSync.distanceAlongGeometryMetres,
            isTravelDecreasingAlongAlignment = true,
            focusOriginalChainageMetres = revSync.currentOriginalKmzMetres,
            matchedAlignmentId = revMatch.matchedAlignmentId,
            geometryAlignmentOverride = revSync.geometryAlignment
        ).filter { it.isKmStone }
        assertEquals(AlignmentStoneState.UPCOMING, revStones.first { it.chainageMetres == 131_000L }.state)
        assertEquals(AlignmentStoneState.CURRENT, revStones.first { it.chainageMetres == 132_000L }.state)
        assertEquals(AlignmentStoneState.PASSED, revStones.first { it.chainageMetres == 133_000L }.state)

        val revRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = revSync.nominalAlignment,
            calibrations = calMap,
            activeCalibration = revSync.activeCalibrationAtCurrentPosition,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = revSync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = revSync.distanceAlongGeometryMetres,
            matchedAlignmentId = revMatch.matchedAlignmentId,
            geometryAlignmentOverride = revSync.geometryAlignment
        )
        assertEquals(130_000L, revRows.first().originalKmzMetres)
        assertEquals(134_500L, revRows.last().originalKmzMetres)
        assertTrue(revRows.all { it.isCalibrated && it.offsetMetres == 53L })
    }

    /**
     * Test F – Alignment Change Test:
     * Switching to a completely different KMZ/KML alignment clears all previous corridor state
     * so zero chainage or markers from the old alignment remain in Map or Table.
     */
    @Test
    fun testF_alignmentChange_switchingRoutesRetainsZeroPreviousCorridorData() {
        val routeA = buildPartialPolylineFullMarkersRoute(routeId = "route-nh58")
        val gpsA = pointForChainage(132_242L)
        val matchA = matchAt(routeA, gpsA, emptyMap())
        val syncA = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(routeA, matchA, gpsA, 3.0f, emptyMap())
        assertEquals(132_242L, syncA.currentOriginalKmzMetres)

        // Load Route B on a completely different highway (10+000..20+000)
        val routeB = buildPartialPolylineFullMarkersRoute(
            routeId = "route-nh24",
            markerStartM = 10_000L,
            markerEndM = 20_000L,
            polylineStartM = 10_000L
        )
        val gpsB = pointForChainage(14_250L, corridorStartM = 10_000L)
        val matchB = matchAt(routeB, gpsB, emptyMap())
        val syncB = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(routeB, matchB, gpsB, 3.0f, emptyMap())
        val stonesB = KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = routeB,
            targetAlignment = syncB.nominalAlignment,
            currentDistanceAlongMetres = syncB.distanceAlongGeometryMetres,
            focusOriginalChainageMetres = syncB.currentOriginalKmzMetres,
            matchedAlignmentId = matchB.matchedAlignmentId,
            geometryAlignmentOverride = syncB.geometryAlignment
        )
        val rowsB = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = routeB,
            targetAlignment = syncB.nominalAlignment,
            calibrations = emptyMap(),
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = syncB.currentOriginalKmzMetres,
            currentDistanceAlongMetres = syncB.distanceAlongGeometryMetres,
            matchedAlignmentId = matchB.matchedAlignmentId,
            geometryAlignmentOverride = syncB.geometryAlignment
        )

        assertEquals(14_250L, syncB.currentOriginalKmzMetres)
        assertTrue(stonesB.all { it.chainageMetres in 10_000L..20_000L })
        assertTrue(rowsB.all { it.originalKmzMetres in 10_000L..20_000L })
        assertTrue(rowsB.none { it.originalKmzMetres >= 130_000L })
    }

    /**
     * Test G – GPS Unavailable / Stale Test:
     * When GPS is null or marked stale, shared state marks GPS unavailable and neither Map nor
     * ACTIVE_RANGE Table presents stale data as a validated current position.
     */
    @Test
    fun testG_gpsUnavailableOrStale_doesNotPresentStalePositionAsCurrent() {
        val route = buildPartialPolylineFullMarkersRoute()
        val gps = pointForChainage(132_242L)
        val staleMatch = matchAt(route, gps, emptyMap()).copy(isGpsStaleOrUnavailable = true)

        val staleSync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(
            routeData = route,
            matchResult = staleMatch,
            currentGpsPoint = gps,
            currentGpsAccuracy = 3.0f,
            calibrations = emptyMap()
        )
        assertFalse(staleSync.isGpsLiveAndValid)
        assertTrue(staleSync.isGpsStaleOrUnavailable)
        assertNull(staleSync.currentOriginalKmzMetres)
        assertNull(staleSync.distanceAlongGeometryMetres)
        assertNull(staleSync.activeCalibrationAtCurrentPosition)

        val rows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = staleSync.nominalAlignment,
            calibrations = emptyMap(),
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = staleSync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = staleSync.distanceAlongGeometryMetres,
            isGpsUnavailableOrStale = staleSync.isGpsStaleOrUnavailable
        )
        assertTrue("ACTIVE_RANGE table must not show stale rows when GPS is stale/unavailable", rows.isEmpty())

        val noGpsSync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(
            routeData = route,
            matchResult = matchAt(route, gps, emptyMap()),
            currentGpsPoint = null,
            currentGpsAccuracy = 0f,
            calibrations = emptyMap()
        )
        assertFalse(noGpsSync.isGpsLiveAndValid)
        assertTrue(noGpsSync.isGpsStaleOrUnavailable)
    }

    /**
     * Test H – Calibration Range Integrity Test:
     * Moving outside CAL-01's selected range (129+500..134+500) to 136+500 or 165+000 ensures
     * neither Map stones nor Table rows apply the +53 m offset outside range.
     */
    @Test
    fun testH_calibrationRangeIntegrity_offsetStrictlyRestrictedToSelectedRange() {
        val route = buildPartialPolylineFullMarkersRoute()
        val nominalAlign = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = nominalAlign,
            originalKmzMetres = 131_947L,
            manualReferenceMetres = 132_000L,
            calibrationCode = "CAL-01"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        // Vehicle moved outside CAL-01 range to 137+000
        val outsideGps = pointForChainage(137_000L)
        val outsideMatch = matchAt(route, outsideGps, calMap)
        val sync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(route, outsideMatch, outsideGps, 3.0f, calMap)

        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, sync.liveEvaluation?.status)
        assertNull(sync.activeCalibrationAtCurrentPosition)
        assertEquals(137_000L, sync.liveEvaluation?.outputChainage?.metres)

        val rows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = sync.nominalAlignment,
            calibrations = calMap,
            activeCalibration = sync.activeCalibrationAtCurrentPosition,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = sync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = sync.distanceAlongGeometryMetres,
            matchedAlignmentId = outsideMatch.matchedAlignmentId,
            geometryAlignmentOverride = sync.geometryAlignment
        )
        assertTrue(rows.any { it.originalKmzMetres == 137_000L && it.isCurrentVehicleRow })
        rows.forEach { row ->
            if (row.originalKmzMetres > cal01.normalizedEndChainageMetres || row.originalKmzMetres < cal01.normalizedStartChainageMetres) {
                assertFalse("Row ${row.originalFormatted} outside CAL-01 must NOT be calibrated", row.isCalibrated)
                assertEquals(0L, row.offsetMetres)
                assertEquals(row.originalKmzMetres, row.correctedMetres)
            }
        }

        val stones = KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = route,
            targetAlignment = sync.nominalAlignment,
            calibrations = calMap,
            currentDistanceAlongMetres = sync.distanceAlongGeometryMetres,
            focusOriginalChainageMetres = sync.currentOriginalKmzMetres,
            matchedAlignmentId = outsideMatch.matchedAlignmentId,
            geometryAlignmentOverride = sync.geometryAlignment
        )
        val stone137 = stones.first { it.isKmStone && it.chainageMetres == 137_000L }
        assertEquals("Stone outside range must stay uncalibrated", 137_000L, stone137.correctedChainageMetres)
        val stone132 = stones.first { it.isKmStone && it.chainageMetres == 132_000L }
        assertEquals("Stone inside range must stay calibrated", 132_053L, stone132.correctedChainageMetres)
    }

    /**
     * Test I – Lifecycle Reopen & Stale Async Response Protection:
     * Verifies MainViewModel's monotonic sequence guard drops slower out-of-order async match
     * results so an older GPS/alignment calculation can never overwrite newer live state.
     */
    @Test
    fun testI_monotonicAsyncSequenceGuard_dropsOutOfOrderStaleMatchResults() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = MainViewModel(app)

        val seqOld = vm.nextAlignmentMatchSequence()
        val seqNew = vm.nextAlignmentMatchSequence()
        assertTrue(seqNew > seqOld)

        val newerMatch = ChainageMatchResult(
            chainage = Chainage(132_242L),
            rawUncorrectedChainage = Chainage(132_189L),
            offsetMetres = 16.4,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.CUSTOM_CORRECTION,
            matchedAlignmentId = KmzCalibrationEngine.MARKER_CORRIDOR_ALIGNMENT_ID,
            matchedAlignmentName = "Marker Corridor"
        )
        val staleOlderMatch = ChainageMatchResult(
            chainage = Chainage(165_000L),
            rawUncorrectedChainage = Chainage(165_000L),
            offsetMetres = 5.0,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ,
            matchedAlignmentId = "align-nh58-cl",
            matchedAlignmentName = "Old Segment"
        )

        // Newer task finishes first and commits
        assertTrue(vm.commitAutoMatchIfLatest(seqNew, newerMatch, syncDerived = false))
        assertEquals(132_242L, vm.currentAutoMatchSnapshot.chainage?.metres)

        // Older slow async task finishes later and MUST be dropped!
        assertFalse(vm.commitAutoMatchIfLatest(seqOld, staleOlderMatch, syncDerived = false))
        assertEquals(
            "Stale async result must NEVER overwrite newer live chainage",
            132_242L,
            vm.currentAutoMatchSnapshot.chainage?.metres
        )

        // Reopening calibration view with latest committed snapshot restores actual 132+xxx state
        val route = buildPartialPolylineFullMarkersRoute()
        val liveGps = pointForChainage(132_189L, lateralWestMetres = 16.4)
        val reopenedMatch = vm.currentAutoMatchSnapshot.copy(
            projectedPoint = liveGps,
            distanceAlongAlignmentMetres = 2_189.0
        )
        val reopenedSync = KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(
            routeData = route,
            matchResult = reopenedMatch,
            currentGpsPoint = liveGps,
            currentGpsAccuracy = 3.0f,
            calibrations = emptyMap()
        )
        assertTrue(reopenedSync.isGpsLiveAndValid)
        assertEquals(132_189L, reopenedSync.currentOriginalKmzMetres)
        val reopenedRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = reopenedSync.nominalAlignment,
            calibrations = emptyMap(),
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = reopenedSync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = reopenedSync.distanceAlongGeometryMetres,
            matchedAlignmentId = reopenedMatch.matchedAlignmentId,
            geometryAlignmentOverride = reopenedSync.geometryAlignment
        )
        assertTrue(reopenedRows.any { it.originalKmzMetres == 132_000L && it.isCurrentVehicleRow })
        assertTrue(reopenedRows.none { it.originalKmzMetres >= 160_000L })
    }
}
