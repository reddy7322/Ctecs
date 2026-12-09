package com.example

import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationDynamicStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Mandatory regression tests for CTECS KMZ Chainage Calibration Priority,
 * ±2.5 km (5 km total) inclusive centreline coverage, automatic dynamic next-range shifting,
 * seamless overlapping transitions, GPS loss preservation, project isolation,
 * curved alignments, LHS/RHS carriageways, and decreasing-chainage alignments.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzCalibrationPriorityAndRangeShiftTest {

    private val baseLat = 17.500000
    private val baseLng = 78.400000
    // Match GeoMath.haversineDistance Earth radius (6,371,000 m) for exact metre-accurate test polylines
    private val degLatPerMetre = 180.0 / (Math.PI * 6_371_000.0)
    private val degLngPerMetre = 180.0 / (Math.PI * 6_371_000.0 * kotlin.math.cos(Math.toRadians(baseLat)))

    @Before
    fun setUp() {
        KmzCalibrationEngine.clearAnchorCache()
    }

    private fun buildStraightRoute(
        routeId: String = "route-nh65",
        startChainageM: Long = 160_000L,
        lengthM: Long = 20_000L,
        decreasing: Boolean = false,
        parallelSides: Boolean = false
    ): RouteData {
        val allMarkers = mutableListOf<RouteMarker>()
        fun buildAlignment(
            id: String,
            name: String,
            side: String,
            lngOffsetMetres: Double,
            includeMarkers: Boolean
        ): RouteAlignment {
            val steps = (lengthM / 500L).toInt()
            val pts = mutableListOf<GeoPoint>()
            for (i in 0..steps) {
                val dist = i * 500.0
                val pt = GeoPoint(
                    latitude = baseLat + dist * degLatPerMetre,
                    longitude = baseLng + lngOffsetMetres * degLngPerMetre
                )
                pts.add(pt)
                if (includeMarkers) {
                    val chM = if (decreasing) startChainageM - (i * 500L) else startChainageM + (i * 500L)
                    allMarkers.add(
                        RouteMarker(
                            id = "m-$id-$i",
                            label = Chainage(chM).format(),
                            chainage = Chainage(chM),
                            point = pt
                        )
                    )
                }
            }
            return RouteAlignment(
                id = id,
                name = name,
                points = pts,
                direction = if (decreasing) "DECREASING" else "INCREASING"
            )
        }

        val alignments = if (parallelSides) {
            listOf(
                buildAlignment("align-lhs", "LHS Mainline", "LHS", -15.0, true),
                buildAlignment("align-rhs", "RHS Mainline", "RHS", +15.0, false)
            )
        } else {
            listOf(buildAlignment("align-main", "Mainline Centreline", "RHS", 0.0, true))
        }
        val endChainageM = if (decreasing) startChainageM - lengthM else startChainageM + lengthM
        return RouteData(
            id = routeId,
            name = "NH-65 Test Corridor",
            fileName = "$routeId.kmz",
            markers = allMarkers,
            alignments = alignments,
            bounds = GeoBounds(baseLat, baseLat + lengthM * degLatPerMetre, baseLng - 0.01, baseLng + 0.01),
            startChainage = Chainage(minOf(startChainageM, endChainageM)),
            endChainage = Chainage(maxOf(startChainageM, endChainageM)),
            selectedAlignmentId = alignments.first().id
        )
    }

    private fun buildUTurnCurvedRoute(): RouteData {
        // Leg 1: 1,500 m North (0..1500m)
        // Leg 2: 200 m East (1500..1700m)
        // Leg 3: 1,500 m South (1700..3200m) -> straight-line distance from start (0m) to 3000m is only ~283 m!
        val pts = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        val baseCh = 166_000L

        for (d in 0..1500 step 100) {
            val pt = GeoPoint(baseLat + d * degLatPerMetre, baseLng)
            pts.add(pt)
            val ch = Chainage(baseCh + d.toLong())
            markers.add(RouteMarker("c-$d", ch.format(), ch, pt))
        }
        for (e in 100..200 step 100) {
            val d = 1500 + e
            val pt = GeoPoint(baseLat + 1500.0 * degLatPerMetre, baseLng + e * degLngPerMetre)
            pts.add(pt)
            val ch = Chainage(baseCh + d.toLong())
            markers.add(RouteMarker("c-$d", ch.format(), ch, pt))
        }
        for (s in 100..1500 step 100) {
            val d = 1700 + s
            val pt = GeoPoint(baseLat + (1500.0 - s) * degLatPerMetre, baseLng + 200.0 * degLngPerMetre)
            pts.add(pt)
            val ch = Chainage(baseCh + d.toLong())
            markers.add(RouteMarker("c-$d", ch.format(), ch, pt))
        }
        val align = RouteAlignment(
            id = "align-curved",
            name = "Curved Ghat Centreline",
            points = pts,
            direction = "INCREASING"
        )
        return RouteData(
            id = "route-curved",
            name = "Curved Ghat Highway",
            fileName = "curved_ghat.kmz",
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds(baseLat, baseLat + 1500.0 * degLatPerMetre, baseLng, baseLng + 200.0 * degLngPerMetre),
            startChainage = Chainage(baseCh),
            endChainage = Chainage(baseCh + 3_200L),
            selectedAlignmentId = align.id
        )
    }

    // 1. Reported Critical Bug: Reference 166+000, current 168+348 -> WITHIN RANGE (remaining 152 m)
    @Test
    fun `ref 166+000 at current 168+348 is WITHIN RANGE with 152m remaining including legacy 2km json and compound lane`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        val created = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 166_000L,
            manualReferenceMetres = 166_045L, // +45 m verified offset
            anchorDistanceAlongMetres = 6_000.0,
            calibrationCode = "CAL-01",
            projectId = "PROJ-NH65",
            laneOrDirection = "RHS LANE 1"
        )

        // Simulate legacy persisted record that had 2000m default radius + zero stale anchorDistanceAlongMetres
        val legacyJson = created.toJson().apply {
            put("coverageRadiusMetres", 2000.0)
            put("coverageBeforeMetres", 2000.0)
            put("coverageAfterMetres", 2000.0)
            put("anchorDistanceAlongMetres", 0.0)
            put("isManuallyAdjusted", false)
        }
        val restored = KmzManualCalibration.fromJson(legacyJson)!!
        assertEquals(2500.0, restored.coverageRadiusMetres, 0.001)
        assertEquals(2500.0, restored.coverageBeforeMetres, 0.001)
        assertEquals(2500.0, restored.coverageAfterMetres, 0.001)

        // Co-exist with a stale mismatched-fingerprint record so it must NEVER hide our valid verified calibration
        val staleRecord = created.copy(
            id = "stale-bad-fp",
            calibrationCode = "CAL-OLD",
            alignmentFingerprint = "stale_mismatched_fp_12345"
        )
        val calMap = mapOf(
            "stale" to staleRecord,
            KmzCalibrationEngine.recordStorageKey(restored) to restored
        )

        // Current position: 168+348 => 2,348 m past 166+000 along centreline (8,348 m from route start)
        val eval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_348L),
            distanceAlongAlignmentMetres = 8_348.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            activeLaneOrDirection = "RHS",
            activeProjectId = "PROJ-NH65"
        )

        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, eval.status)
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, eval.dynamicStatus)
        assertTrue(eval.isCalibratedOutputActive)
        assertEquals(168_348L + 45L, eval.outputChainage.metres)
        assertEquals(45L, eval.appliedOffsetMetres)
        assertEquals(2_348.0, eval.distanceFromAnchorMetres ?: -1.0, 1.0)
        assertEquals(152.0, eval.remainingCoverageMetres ?: -1.0, 1.0)
    }

    // 2. Exact ±2,500 m inclusive boundaries & outside >2,500 m (168+500 with anchor offset & 168+501)
    @Test
    fun `exact plus minus 2500m boundaries are inclusive WITHIN RANGE while beyond 2500m is OUTSIDE VERIFIED RANGE`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        // Case A: Anchor at exact 166+000 (dist 6,000 m), +30 m offset
        val calExact = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 166_000L,
            manualReferenceMetres = 166_030L,
            anchorDistanceAlongMetres = 6_000.0,
            calibrationCode = "CAL-01"
        )
        val mapExact = mapOf(KmzCalibrationEngine.recordStorageKey(calExact) to calExact)

        // Exact -2,500 m (dist 3,500 m -> 163+500)
        val evalMinusBoundary = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(163_500L),
            distanceAlongAlignmentMetres = 3_500.0,
            routeData = route,
            calibrations = mapExact,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, evalMinusBoundary.status)
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, evalMinusBoundary.dynamicStatus)
        assertEquals(163_530L, evalMinusBoundary.outputChainage.metres)
        assertEquals(0.0, evalMinusBoundary.remainingCoverageMetres ?: -1.0, 0.5)

        // Exact +2,500 m (dist 8,500 m -> 168+500)
        val evalPlusBoundary = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_500L),
            distanceAlongAlignmentMetres = 8_500.0,
            routeData = route,
            calibrations = mapExact,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, evalPlusBoundary.status)
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, evalPlusBoundary.dynamicStatus)
        assertEquals(168_530L, evalPlusBoundary.outputChainage.metres)

        // 1 m past boundary (+2,501 m -> 168+501, clean GPS accuracy 3m, not previously active) -> OUTSIDE VERIFIED RANGE
        val evalOutside1m = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_501L),
            distanceAlongAlignmentMetres = 8_501.0,
            routeData = route,
            calibrations = mapExact,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            gpsAccuracyMetres = 3.0f
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, evalOutside1m.status)
        assertEquals(CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE, evalOutside1m.dynamicStatus)
        assertFalse(evalOutside1m.isCalibratedOutputActive)
        assertEquals(168_501L, evalOutside1m.outputChainage.metres)
        assertEquals(0L, evalOutside1m.appliedOffsetMetres)

        // Case B: Verified ref 166+000 anchored at raw KMZ 165+950 (dist 5,950 m):
        // At raw 168+500 (dist 8,500 m), distance from anchor along centreline is 2,550 m > 2,500 m -> OUTSIDE VERIFIED RANGE
        val calOffsetAnchor = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 165_950L,
            manualReferenceMetres = 166_000L,
            anchorDistanceAlongMetres = 5_950.0,
            calibrationCode = "CAL-01B"
        )
        val mapOffsetAnchor = mapOf(KmzCalibrationEngine.recordStorageKey(calOffsetAnchor) to calOffsetAnchor)
        val evalAt168500BeyondAnchor = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_500L),
            distanceAlongAlignmentMetres = 8_500.0,
            routeData = route,
            calibrations = mapOffsetAnchor,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            gpsAccuracyMetres = 3.0f
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, evalAt168500BeyondAnchor.status)
        assertEquals(CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE, evalAt168500BeyondAnchor.dynamicStatus)
        assertEquals(168_500L, evalAt168500BeyondAnchor.outputChainage.metres)
    }

    // 3 & 4. Approaching next verified reference -> APPROACHING NEXT RANGE -> NEXT RANGE ACTIVE automatically
    @Test
    fun `vehicle approaching next verified reference emits APPROACHING NEXT RANGE then automatically shifts to NEXT RANGE ACTIVE`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        // Adjacent contiguous ranges: CAL-01 at 166+000 (163+500..168+500) and CAL-02 at 171+000 (168+500..173+500)
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_040L,
            anchorDistanceAlongMetres = 6_000.0, calibrationCode = "CAL-01"
        )
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 171_000L, manualReferenceMetres = 171_060L,
            anchorDistanceAlongMetres = 11_000.0, calibrationCode = "CAL-02"
        )
        val calMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )

        // Step 1: Deep inside CAL-01 at 166+800 (dist 6,800 m, remaining 1,700 m) -> WITHIN RANGE
        val evalInside1 = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(166_800L),
            distanceAlongAlignmentMetres = 6_800.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            previousActiveCalibrationId = null
        )
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, evalInside1.dynamicStatus)
        assertEquals("CAL-01", evalInside1.calibration?.displayCode)
        assertEquals("CAL-02", evalInside1.nextAvailableCalibration?.displayCode)

        // Step 2: Within 500 m of CAL-01 exit / CAL-02 entry at 168+200 (dist 8,200 m, remaining 300 m) -> APPROACHING NEXT RANGE
        val evalApproaching = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_200L),
            distanceAlongAlignmentMetres = 8_200.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, evalApproaching.status)
        assertEquals(CalibrationDynamicStatus.APPROACHING_NEXT_RANGE, evalApproaching.dynamicStatus)
        assertEquals("CAL-01", evalApproaching.calibration?.displayCode)
        assertEquals("CAL-02", evalApproaching.nextAvailableCalibration?.displayCode)
        assertEquals(300.0, evalApproaching.remainingCoverageMetres ?: -1.0, 1.0)
        assertEquals(168_240L, evalApproaching.outputChainage.metres)

        // Step 3: Cross into CAL-02 at 168+650 (dist 8,650 m, outside CAL-01 and inside CAL-02) -> NEXT RANGE ACTIVE
        val evalShifted = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_650L),
            distanceAlongAlignmentMetres = 8_650.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, evalShifted.status)
        assertEquals(CalibrationDynamicStatus.NEXT_RANGE_ACTIVE, evalShifted.dynamicStatus)
        assertTrue(evalShifted.isShiftedToNextRange)
        assertEquals("CAL-02", evalShifted.calibration?.displayCode)
        assertEquals(168_710L, evalShifted.outputChainage.metres)
    }

    // 5. Overlapping verified ranges -> seamless monotonic transition without jump or duplicate offset
    @Test
    fun `overlapping verified ranges transition smoothly with monotonic continuous chainage and zero duplicate offset`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        // Overlap zone: CAL-01 at 166+000 (+40m) covers 163+500..168+500;
        //               CAL-02 at 169+000 (+100m) covers 166+500..171+500; midpoint at 167+500 (dist 7,500m)
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_040L,
            anchorDistanceAlongMetres = 6_000.0, calibrationCode = "CAL-01"
        )
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 169_000L, manualReferenceMetres = 169_100L,
            anchorDistanceAlongMetres = 9_000.0, calibrationCode = "CAL-02"
        )
        val calMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )

        var prevActiveId: String? = null
        var prevOutputMetres: Long? = null
        var sawNextRangeActive = false
        var sawCal2Active = false

        for (dist in 6_000..9_500 step 20) {
            val rawM = 160_000L + dist.toLong()
            val eval = KmzCalibrationEngine.evaluateAndApply(
                rawChainage = Chainage(rawM),
                distanceAlongAlignmentMetres = dist.toDouble(),
                routeData = route,
                calibrations = calMap,
                matchedAlignmentId = align.id,
                matchedAlignmentName = align.name,
                previousActiveCalibrationId = prevActiveId
            )

            assertEquals("Must stay ACTIVE_WITHIN_RANGE at dist=$dist", KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, eval.status)
            assertTrue("Applied offset must never stack/duplicate (>100m) at dist=$dist", eval.appliedOffsetMetres in 40L..100L)

            if (prevOutputMetres != null) {
                val stepDelta = eval.outputChainage.metres - prevOutputMetres
                assertTrue("Corrected chainage must remain strictly monotonic at dist=$dist (delta=$stepDelta)", stepDelta > 0L)
                assertTrue("Corrected chainage step must not suffer sudden jump at dist=$dist (delta=$stepDelta)", stepDelta <= 55L)
            }

            if (eval.dynamicStatus == CalibrationDynamicStatus.NEXT_RANGE_ACTIVE) {
                sawNextRangeActive = true
            }
            if (eval.calibration?.id == cal2.id) {
                sawCal2Active = true
            }
            prevOutputMetres = eval.outputChainage.metres
            prevActiveId = eval.calibration?.id
        }

        assertTrue("Must emit NEXT RANGE ACTIVE when shifting to overlapping CAL-02", sawNextRangeActive)
        assertTrue("Must automatically activate CAL-02", sawCal2Active)
    }

    // 6. No next reference available -> no invented offset/reference, clean fallback outside verified coverage
    @Test
    fun `no next reference available never invents offset and reverts cleanly to original KMZ outside coverage`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_075L,
            anchorDistanceAlongMetres = 6_000.0, calibrationCode = "CAL-01"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal1) to cal1)

        // Near end of CAL-01 with NO next reference ahead -> stays WITHIN RANGE (NOT APPROACHING_NEXT_RANGE)
        val nearEnd = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_300L),
            distanceAlongAlignmentMetres = 8_300.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, nearEnd.dynamicStatus)
        assertNull(nearEnd.nextAvailableCalibration)

        // Past CAL-01 coverage (169+200 -> 3,200 m from anchor) -> OUTSIDE VERIFIED RANGE, reverts to original KMZ
        val outside = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(169_200L),
            distanceAlongAlignmentMetres = 9_200.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            previousActiveCalibrationId = cal1.id,
            gpsAccuracyMetres = 3.0f
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, outside.status)
        assertEquals(CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE, outside.dynamicStatus)
        assertNull(outside.nextAvailableCalibration)
        assertFalse(outside.isCalibratedOutputActive)
        assertEquals(169_200L, outside.outputChainage.metres)
        assertEquals(0L, outside.appliedOffsetMetres)
    }

    // 7. GPS temporarily lost -> preserves last valid state safely
    @Test
    fun `temporary GPS loss preserves last valid calibration state safely with WAITING FOR GPS`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_050L,
            anchorDistanceAlongMetres = 6_000.0, calibrationCode = "CAL-01"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal1) to cal1)

        val validMatch = ChainageMatchResult(
            chainage = Chainage(167_050L),
            rawUncorrectedChainage = Chainage(167_000L),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.2f,
            source = ChainageSource.CUSTOM_CORRECTION,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            distanceAlongAlignmentMetres = 7_000.0
        )

        val validSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(
            routeData = route,
            calibrations = calMap,
            matchResult = validMatch,
            gpsAccuracyMetres = 3.2f
        )
        assertTrue(validSummary.isSmartCalibrationActive)
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, validSummary.dynamicStatus)
        assertEquals("CAL-01", validSummary.activeCalibration?.displayCode)

        // Now GPS drops temporarily (NO_MATCH / null chainage)
        val lostGpsMatch = ChainageMatchResult(
            chainage = null,
            rawUncorrectedChainage = null,
            confidence = MatchConfidence.NO_MATCH,
            gpsAccuracy = 0f,
            source = ChainageSource.KMZ
        )
        val preservedSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(
            routeData = route,
            calibrations = calMap,
            matchResult = lostGpsMatch,
            previousActiveCalibrationId = cal1.id,
            gpsAccuracyMetres = 0f,
            lastValidSummary = validSummary
        )

        assertEquals(CalibrationDynamicStatus.WAITING_FOR_GPS, preservedSummary.dynamicStatus)
        assertEquals(KmzCalibrationCoverageStatus.GPS_UNAVAILABLE, preservedSummary.coverageStatus)
        assertTrue(preservedSummary.isGpsTemporarilyLostPreserved)
        assertEquals("CAL-01", preservedSummary.activeCalibration?.displayCode)
        assertEquals(validSummary.currentChainageFormatted, preservedSummary.currentChainageFormatted)
        assertEquals(validSummary.remainingCoverageMetres, preservedSummary.remainingCoverageMetres)
    }

    // 8. Project switching strict isolation -> loads ONLY active project's verified references
    @Test
    fun `project switch strictly isolates verified calibrations per project with zero cross project bleed`() {
        val route = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L)
        val align = route.alignments.first()

        val calProjA = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_030L,
            anchorDistanceAlongMetres = 6_000.0,
            idOverride = "cal-proj-a-166000",
            calibrationCode = "CAL-A1",
            projectId = "PROJ-A"
        )
        val calProjB = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_120L,
            anchorDistanceAlongMetres = 6_000.0,
            idOverride = "cal-proj-b-166000",
            calibrationCode = "CAL-B1",
            projectId = "PROJ-B"
        )
        val mixedMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(calProjA) to calProjA,
            KmzCalibrationEngine.recordStorageKey(calProjB) to calProjB
        )

        val evalProjA = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(167_000L),
            distanceAlongAlignmentMetres = 7_000.0,
            routeData = route,
            calibrations = mixedMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            activeProjectId = "PROJ-A"
        )
        assertEquals("CAL-A1", evalProjA.calibration?.displayCode)
        assertEquals(167_030L, evalProjA.outputChainage.metres)

        // Switch to PROJ-B -> must ONLY apply CAL-B1
        val evalProjB = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(167_000L),
            distanceAlongAlignmentMetres = 7_000.0,
            routeData = route,
            calibrations = mixedMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            activeProjectId = "PROJ-B"
        )
        assertEquals("CAL-B1", evalProjB.calibration?.displayCode)
        assertEquals(167_120L, evalProjB.outputChainage.metres)

        // Switch to PROJ-C (no verified calibrations) -> MATCHED, raw KMZ, zero bleed
        val evalProjC = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(167_000L),
            distanceAlongAlignmentMetres = 7_000.0,
            routeData = route,
            calibrations = mixedMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            activeProjectId = "PROJ-C"
        )
        assertNull(evalProjC.calibration)
        assertEquals(KmzCalibrationCoverageStatus.NOT_CALIBRATED, evalProjC.status)
        assertEquals(CalibrationDynamicStatus.MATCHED, evalProjC.dynamicStatus)
        assertEquals(167_000L, evalProjC.outputChainage.metres)
    }

    // 9. Curved U-turn alignment uses distance along centreline, NEVER straight-line GPS distance
    @Test
    fun `curved U-turn alignment evaluates 2500m coverage strictly along centreline rather than straight-line GPS`() {
        val curvedRoute = buildUTurnCurvedRoute()
        val align = curvedRoute.alignments.first()

        val cal = KmzCalibrationEngine.createCalibration(
            routeData = curvedRoute, alignment = align,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_055L,
            anchorDistanceAlongMetres = 0.0,
            calibrationCode = "CAL-CURVE"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal)

        // At 2,348 m along U-turn centreline -> WITHIN RANGE (152 m left)
        val withinCurved = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(168_348L),
            distanceAlongAlignmentMetres = 2_348.0,
            routeData = curvedRoute,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, withinCurved.status)
        assertEquals(CalibrationDynamicStatus.WITHIN_RANGE, withinCurved.dynamicStatus)
        assertEquals(168_403L, withinCurved.outputChainage.metres)
        assertEquals(152.0, withinCurved.remainingCoverageMetres ?: -1.0, 1.0)

        // At 3,000 m along U-turn centreline: straight-line GPS distance to anchor is only ~283 m,
        // but centreline distance is 3,000 m > 2,500 m -> MUST be OUTSIDE VERIFIED RANGE!
        val outsideCurved = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(169_000L),
            distanceAlongAlignmentMetres = 3_000.0,
            routeData = curvedRoute,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            gpsAccuracyMetres = 3.0f
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, outsideCurved.status)
        assertEquals(CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE, outsideCurved.dynamicStatus)
        assertEquals(169_000L, outsideCurved.outputChainage.metres)
    }

    // 10. Independent LHS/RHS carriageways & decreasing-chainage (opposite direction) alignment
    @Test
    fun `independent LHS RHS carriageways and decreasing chainage alignment handle coverage and shifting accurately`() {
        // Part A: Parallel LHS & RHS carriageways
        val dualRoute = buildStraightRoute(startChainageM = 160_000L, lengthM = 20_000L, parallelSides = true)
        val lhsAlign = dualRoute.alignments.first { it.id == "align-lhs" }
        val rhsAlign = dualRoute.alignments.first { it.id == "align-rhs" }

        val calLhs = KmzCalibrationEngine.createCalibration(
            routeData = dualRoute, alignment = lhsAlign,
            originalKmzMetres = 166_000L, manualReferenceMetres = 166_035L,
            anchorDistanceAlongMetres = 6_000.0, calibrationCode = "CAL-LHS",
            laneOrDirection = "LHS LANE 1"
        )
        val calRhs = KmzCalibrationEngine.createCalibration(
            routeData = dualRoute, alignment = rhsAlign,
            originalKmzMetres = 166_000L, manualReferenceMetres = 165_975L,
            anchorDistanceAlongMetres = 6_000.0, calibrationCode = "CAL-RHS",
            laneOrDirection = "RHS LANE 2"
        )
        val dualMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(calLhs) to calLhs,
            KmzCalibrationEngine.recordStorageKey(calRhs) to calRhs
        )

        val evalLhs = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(167_500L),
            distanceAlongAlignmentMetres = 7_500.0,
            routeData = dualRoute,
            calibrations = dualMap,
            matchedAlignmentId = lhsAlign.id,
            matchedAlignmentName = lhsAlign.name,
            activeLaneOrDirection = "LHS"
        )
        val evalRhs = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(167_500L),
            distanceAlongAlignmentMetres = 7_500.0,
            routeData = dualRoute,
            calibrations = dualMap,
            matchedAlignmentId = rhsAlign.id,
            matchedAlignmentName = rhsAlign.name,
            activeLaneOrDirection = "RHS"
        )
        assertEquals("CAL-LHS", evalLhs.calibration?.displayCode)
        assertEquals(167_535L, evalLhs.outputChainage.metres)
        assertEquals("CAL-RHS", evalRhs.calibration?.displayCode)
        assertEquals(167_475L, evalRhs.outputChainage.metres)

        // Part B: Decreasing chainage alignment (180+000 down to 160+000)
        val decRoute = buildStraightRoute(startChainageM = 180_000L, lengthM = 20_000L, decreasing = true)
        val decAlign = decRoute.alignments.first()

        // Dist 5,000 m => 175+000; Dist 10,000 m => 170+000
        val decCal1 = KmzCalibrationEngine.createCalibration(
            routeData = decRoute, alignment = decAlign,
            originalKmzMetres = 175_000L, manualReferenceMetres = 175_025L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-D1"
        )
        val decCal2 = KmzCalibrationEngine.createCalibration(
            routeData = decRoute, alignment = decAlign,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_045L,
            anchorDistanceAlongMetres = 10_000.0, calibrationCode = "CAL-D2"
        )
        val decMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(decCal1) to decCal1,
            KmzCalibrationEngine.recordStorageKey(decCal2) to decCal2
        )

        // Moving forward along alignment (dist increasing from 5,000 -> 7,300 m, chainage decreasing 175+000 -> 172+700)
        val decApproaching = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(172_700L),
            distanceAlongAlignmentMetres = 7_300.0,
            routeData = decRoute,
            calibrations = decMap,
            matchedAlignmentId = decAlign.id,
            matchedAlignmentName = decAlign.name,
            previousActiveCalibrationId = decCal1.id,
            isTravelDecreasingAlongAlignment = false
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, decApproaching.status)
        assertEquals(CalibrationDynamicStatus.APPROACHING_NEXT_RANGE, decApproaching.dynamicStatus)
        assertEquals("CAL-D1", decApproaching.calibration?.displayCode)
        assertEquals("CAL-D2", decApproaching.nextAvailableCalibration?.displayCode)
        assertEquals(172_725L, decApproaching.outputChainage.metres)

        // Enter CAL-D2 at dist 7,650 m (chainage 172+350) -> NEXT RANGE ACTIVE
        val decShifted = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(172_350L),
            distanceAlongAlignmentMetres = 7_650.0,
            routeData = decRoute,
            calibrations = decMap,
            matchedAlignmentId = decAlign.id,
            matchedAlignmentName = decAlign.name,
            previousActiveCalibrationId = decCal1.id,
            isTravelDecreasingAlongAlignment = false
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, decShifted.status)
        assertEquals(CalibrationDynamicStatus.NEXT_RANGE_ACTIVE, decShifted.dynamicStatus)
        assertEquals("CAL-D2", decShifted.calibration?.displayCode)
        assertEquals(172_395L, decShifted.outputChainage.metres)
    }
}
