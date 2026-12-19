package com.example

import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationComparisonScope
import com.example.model.CalibrationDynamicStatus
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzCalibrationRecordStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.parser.KmlKmzCalibrationCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzCalibrationEligibilityAndTableRefreshTest {

    private val baseLat = 29.4000
    private val baseLng = 77.7000
    private val degLatPerMetre = 1.0 / 111_194.9266

    @Before
    fun setUp() {
        KmzCalibrationEngine.clearAnchorCache()
        ChainageMatcher.resetJumpValidationState()
    }

    private fun buildCorridorRoute(
        routeId: String = "route-nh-334",
        startChainageM: Long = 166_000L,
        lengthM: Long = 36_000L,
        decreasing: Boolean = true,
        carriagewayType: String = "MAIN"
    ): RouteData {
        val points = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        val stepM = 500L
        var d = 0L
        while (d <= lengthM) {
            val pt = GeoPoint(baseLat + d * degLatPerMetre, baseLng)
            points.add(pt)
            val chM = if (decreasing) startChainageM - d else startChainageM + d
            val ch = Chainage(chM)
            markers.add(RouteMarker("m-$d", ch.format(), ch, pt))
            d += stepM
        }
        val align = RouteAlignment(
            id = "align-main-cl",
            name = "Main Highway CL",
            points = points,
            direction = if (decreasing) "DECREASING" else "INCREASING",
            carriagewayType = carriagewayType
        )
        val endChainageM = if (decreasing) startChainageM - lengthM else startChainageM + lengthM
        return RouteData(
            id = routeId,
            name = "NH Corridor",
            fileName = "$routeId.kmz",
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds(baseLat, baseLat + lengthM * degLatPerMetre, baseLng - 0.01, baseLng + 0.01),
            startChainage = Chainage(minOf(startChainageM, endChainageM)),
            endChainage = Chainage(maxOf(startChainageM, endChainageM)),
            selectedAlignmentId = align.id
        )
    }

    private fun buildMinimalKml(route: RouteData): String {
        val align = route.alignments.first()
        val coords = align.points.joinToString(" ") { "${it.longitude},${it.latitude},0" }
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>${route.name}</name>
                <Placemark>
                  <name>${align.name}</name>
                  <LineString>
                    <coordinates>$coords</coordinates>
                  </LineString>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()
    }

    @Test
    fun exactScreenshotScenario_revDirection_rhsOffset_cal01AppliesTo132033AndIsNotOutsideCoverage() {
        // Decreasing alignment 166+000 (d=0) -> 130+000 (d=36,000 m), common centerline (MAIN)
        val route = buildCorridorRoute(startChainageM = 166_000L, lengthM = 36_000L, decreasing = true)
        val align = route.alignments.first()

        // Exact screenshot record: CAL-01 created earlier while FWD/LHS (auto-populated laneOrDirection, NOT manually restricted)
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01",
            gpsAccuracyMetres = 3.0f,
            laneOrDirection = "LHS",
            manuallyAdjustedFields = emptySet()
        )
        assertEquals(37L, cal01.offsetMetres)
        assertEquals(131_500L, cal01.normalizedStartChainageMetres)
        assertEquals(136_500L, cal01.normalizedEndChainageMetres)

        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)
        val exactPos132033 = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, 132_033L, align)

        // Test BOTH with exact alignment distance AND with stale/zero distance (0.0 from marker-corridor / stale match)
        for (candidateDist in listOf(exactPos132033.distanceAlongAlignmentMetres, 0.0, 500.0)) {
            // Bug 1 check: Unified eligibility & record status must be ACTIVE, never OUTSIDE_COVERAGE
            val eligibility = KmzCalibrationEngine.evaluateCalibrationEligibility(
                calibration = cal01,
                routeData = route,
                activeAlignmentId = align.id,
                originalChainageMillimetres = 132_033_000L,
                distanceAlongAlignmentMetres = candidateDist,
                activeLaneOrDirection = "RHS"
            )
            assertTrue("CAL-01 must be eligible at 132+033 (dist=$candidateDist)", eligibility.isEligible)
            assertEquals(KmzCalibrationEngine.CalibrationEligibilityReason.ELIGIBLE, eligibility.reason)

            val recStatus = KmzCalibrationEngine.evaluateRecordStatus(
                calibration = cal01,
                routeData = route,
                activeAlignmentId = align.id,
                currentDistanceAlongMetres = candidateDist,
                activeCalibrationId = cal01.id,
                currentOriginalChainageMillimetres = 132_033_000L,
                activeLaneOrDirection = "RHS"
            )
            assertEquals("Record badge must be ACTIVE (not Outside Coverage) for dist=$candidateDist", KmzCalibrationRecordStatus.ACTIVE, recStatus)

            // Bug 2 check: Live evaluation in REV / RHS (R 13.8 m) must apply +37 m -> 132+070 (NOT No calibration / +0 m)
            val eval = KmzCalibrationEngine.evaluateAndApply(
                rawChainage = Chainage(132_033L),
                distanceAlongAlignmentMetres = candidateDist,
                routeData = route,
                calibrations = calMap,
                matchedAlignmentId = align.id,
                matchedAlignmentName = align.name,
                activeLaneOrDirection = "RHS",
                isTravelDecreasingAlongAlignment = true,
                gpsAccuracyMetres = 3.0f
            )
            assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, eval.status)
            assertTrue(eval.isCalibratedOutputActive)
            assertEquals(37L, eval.appliedOffsetMetres)
            assertEquals(132_070L, eval.outputChainage.metres)
            assertEquals(cal01.id, eval.calibration?.id)

            // Match result application & navigation summary must match identically
            val rawMatch = ChainageMatchResult(
                chainage = Chainage(132_033L),
                rawUncorrectedChainage = Chainage(132_033L),
                confidence = MatchConfidence.HIGH,
                gpsAccuracy = 3.0f,
                source = ChainageSource.KMZ,
                matchedAlignmentId = if (candidateDist == 0.0) "marker-corridor" else align.id,
                matchedAlignmentName = if (candidateDist == 0.0) "Marker Corridor" else align.name,
                distanceAlongAlignmentMetres = candidateDist,
                detectedSide = "RHS",
                offsetMetres = 13.8
            )
            val applied = KmzCalibrationEngine.applyCalibrationToMatchResult(
                kmzMatch = rawMatch,
                routeData = route,
                calibrations = calMap,
                activeLaneOrDirection = "RHS",
                isTravelDecreasingAlongAlignment = true
            )
            assertEquals(132_070L, applied.chainage?.metres)
            assertEquals(37L, applied.manualCalibrationOffsetMetres)
            assertEquals(ChainageSource.CUSTOM_CORRECTION, applied.source)

            val navSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(
                routeData = route,
                calibrations = calMap,
                matchResult = rawMatch,
                activeLaneOrDirection = "RHS",
                isTravelDecreasing = true
            )
            assertTrue(navSummary.isSmartCalibrationActive)
            assertEquals(cal01.id, navSummary.activeCalibration?.id)
            assertEquals("132+070", navSummary.currentChainageFormatted)
            assertEquals("132+033", navSummary.originalChainageFormatted)
        }
    }

    @Test
    fun reverseTraversalAndAllRequiredBoundaryCases_strictlyEnforced() {
        val route = buildCorridorRoute(startChainageM = 170_000L, lengthM = 40_000L, decreasing = true)
        val align = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01",
            laneOrDirection = "LHS"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        val expectedCases = listOf(
            165_500L to false,
            136_501L to false,
            136_500L to true,
            136_000L to true,
            134_000L to true,
            132_033L to true,
            131_500L to true,
            131_499L to false,
            131_000L to false
        )

        var prevActiveId: String? = null
        for ((origM, shouldApply) in expectedCases) {
            val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, origM, align)
            val eval = KmzCalibrationEngine.evaluateAndApply(
                rawChainage = Chainage(origM),
                distanceAlongAlignmentMetres = pos.distanceAlongAlignmentMetres,
                routeData = route,
                calibrations = calMap,
                matchedAlignmentId = align.id,
                matchedAlignmentName = align.name,
                previousActiveCalibrationId = prevActiveId,
                activeLaneOrDirection = "RHS",
                isTravelDecreasingAlongAlignment = true,
                gpsAccuracyMetres = 3.0f
            )
            val recStatus = KmzCalibrationEngine.evaluateRecordStatus(
                calibration = cal01,
                routeData = route,
                activeAlignmentId = align.id,
                currentDistanceAlongMetres = pos.distanceAlongAlignmentMetres,
                activeCalibrationId = eval.calibration?.takeIf { eval.isCalibratedOutputActive }?.id,
                currentOriginalChainageMillimetres = origM * 1000L,
                activeLaneOrDirection = "RHS"
            )

            if (shouldApply) {
                assertTrue("Expected IN-RANGE at ${Chainage(origM).format()}", eval.isCalibratedOutputActive)
                assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, eval.status)
                assertEquals(37L, eval.appliedOffsetMetres)
                assertEquals(origM + 37L, eval.outputChainage.metres)
                assertEquals(KmzCalibrationRecordStatus.ACTIVE, recStatus)
                prevActiveId = eval.calibration?.id
            } else {
                assertFalse("Expected OUTSIDE at ${Chainage(origM).format()}", eval.isCalibratedOutputActive)
                assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, eval.status)
                assertEquals(0L, eval.appliedOffsetMetres)
                assertEquals(origM, eval.outputChainage.metres)
                assertEquals(KmzCalibrationRecordStatus.OUTSIDE_COVERAGE, recStatus)
                prevActiveId = null
            }
        }
    }

    @Test
    fun beforeAfterTable_refreshesFrom165500To132033AndNeverShowsStale163500To166000Rows() {
        val route = buildCorridorRoute(startChainageM = 166_000L, lengthM = 36_000L, decreasing = true)
        val align = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01",
            laneOrDirection = "LHS"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        // Step 1: Vehicle starts at 165+500 (outside CAL-01) -> table shows 163+000..166+000 uncalibrated
        val pos165500 = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, 165_500L, align)
        val rowsAt165500 = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = align,
            calibrations = calMap,
            activeCalibration = null,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = 165_500L,
            currentDistanceAlongMetres = pos165500.distanceAlongAlignmentMetres,
            activeLaneOrDirection = "RHS"
        )
        assertTrue(rowsAt165500.isNotEmpty())
        assertTrue(rowsAt165500.all { !it.isCalibrated && it.offsetMetres == 0L })
        assertTrue(rowsAt165500.any { it.originalKmzMetres == 165_500L && it.isCurrentVehicleRow })

        // Step 2: Vehicle moves to 132+033 (REV / RHS) even with stale distanceAlong = 0.0 ->
        // Table MUST immediately drop stale 163+500..166+000 rows and show 131+500..136+500 with +37 m
        val rowsAt132033 = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = align,
            calibrations = calMap,
            activeCalibration = null, // even if caller didn't pre-supply activeCalibration!
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = 132_033L,
            currentDistanceAlongMetres = 0.0, // stale 0.0 distance that previously produced 163+500..166+000!
            activeLaneOrDirection = "RHS"
        )
        assertTrue(rowsAt132033.isNotEmpty())
        assertTrue(
            "Stale 163+500..166+000 rows must NOT appear at 132+033",
            rowsAt132033.none { it.originalKmzMetres >= 163_000L }
        )
        val minRow = rowsAt132033.minOf { it.originalKmzMetres }
        val maxRow = rowsAt132033.maxOf { it.originalKmzMetres }
        assertEquals(131_500L, minRow)
        assertEquals(136_500L, maxRow)
        assertTrue("Every row in 131+500..136+500 must apply +37 m", rowsAt132033.all { it.isCalibrated && it.offsetMetres == 37L })
        assertTrue("Verified ref 133+963 must be present", rowsAt132033.any { it.originalKmzMetres == 133_963L && it.isVerifiedReference })
        assertTrue("Nearest 500 m row 132+000 must be highlighted as current vehicle row", rowsAt132033.any { it.originalKmzMetres == 132_000L && it.isCurrentVehicleRow })

        // Step 3: Even when CAL-01 is DISABLED at 132+033 with stale distanceAlong = 0.0 ->
        // Table MUST anchor to current chainage 132+033 (±2.5 km -> 130+000..134+500), NEVER stale 163+500..166+000
        val disabledMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01.copy(isEnabled = false))
        val rowsDisabled = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = align,
            calibrations = disabledMap,
            activeCalibration = cal01.copy(isEnabled = false),
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = 132_033L,
            currentDistanceAlongMetres = 0.0,
            activeLaneOrDirection = "RHS"
        )
        assertTrue(rowsDisabled.isNotEmpty())
        assertTrue(rowsDisabled.none { it.originalKmzMetres >= 163_000L })
        assertTrue(rowsDisabled.all { !it.isCalibrated && it.offsetMetres == 0L })
        assertTrue(rowsDisabled.any { it.originalKmzMetres == 132_000L && it.isCurrentVehicleRow })
    }

    @Test
    fun savedCalibrationPersistenceAndCumulativeExport_consistentAcrossReloadAndReverseSide() {
        val route = buildCorridorRoute(startChainageM = 170_000L, lengthM = 40_000L, decreasing = true)
        val align = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01",
            laneOrDirection = "LHS"
        )

        // 1. JSON persistence round-trip
        val restoredJson = KmzManualCalibration.fromJson(cal01.toJson())
        assertNotNull(restoredJson)
        assertEquals(131_500L, restoredJson!!.normalizedStartChainageMetres)
        assertEquals(136_500L, restoredJson.normalizedEndChainageMetres)
        assertEquals(37L, restoredJson.offsetMetres)

        // 2. Cumulative KML export with RHS active side applies +37 m ONLY inside 131+500..136+500
        val kml = buildMinimalKml(route)
        val (cumulativeXml, calibratedCount, uncalibratedCount) = KmlKmzCalibrationCodec.buildCumulativeCalibratedKmlXml(
            originalKmlXml = kml,
            routeData = route,
            calibrations = listOf(restoredJson),
            activeCalibrationId = restoredJson.id,
            laneOrDirection = "RHS"
        )
        assertEquals(12, calibratedCount)
        assertTrue(uncalibratedCount > 60)
        assertTrue(cumulativeXml.contains("Original: 132+000 | Corrected: 132+037 | Offset: +37 m | Status: CALIBRATED"))
        assertTrue(cumulativeXml.contains("Original: 131+500 | Corrected: 131+537 | Offset: +37 m | Status: CALIBRATED"))
        assertTrue(cumulativeXml.contains("Original: 136+500 | Corrected: 136+537 | Offset: +37 m | Status: CALIBRATED"))
        assertTrue(cumulativeXml.contains("Original: 131+000 | Corrected: 131+000 | Offset: 0 m | Status: UNCALIBRATED"))
        assertTrue(cumulativeXml.contains("Original: 165+500 | Corrected: 165+500 | Offset: 0 m | Status: UNCALIBRATED"))
        assertFalse(cumulativeXml.contains("165+537"))

        // 3. Embedded KML persistence round-trip preserves exact start/end bounds and eligibility
        val extracted = KmlKmzCalibrationCodec.extractEmbeddedCalibrationsFromKmlXml(cumulativeXml)
        assertEquals(1, extracted.size)
        val restoredKml = extracted.first()
        assertEquals(131_500L, restoredKml.normalizedStartChainageMetres)
        assertEquals(136_500L, restoredKml.normalizedEndChainageMetres)

        val restoredMap = mapOf(KmzCalibrationEngine.recordStorageKey(restoredKml) to restoredKml)
        val evalAfterReload = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(132_033L),
            distanceAlongAlignmentMetres = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, 132_033L, align).distanceAlongAlignmentMetres,
            routeData = route,
            calibrations = restoredMap,
            matchedAlignmentId = align.id,
            activeLaneOrDirection = "RHS"
        )
        assertTrue(evalAfterReload.isCalibratedOutputActive)
        assertEquals(132_070L, evalAfterReload.outputChainage.metres)
    }

    @Test
    fun multipleCalibrations_dualSidePreference_andExplicitManualLaneRestriction() {
        val route = buildCorridorRoute(startChainageM = 130_000L, lengthM = 40_000L, decreasing = false)
        val align = route.alignments.first()

        // 1. Two non-overlapping calibrations on same centerline: CAL-01 (131+500..136+500, +37 m, auto LHS) and CAL-02 (163+000..168+000, -15 m, auto RHS)
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 133_963L, manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01", laneOrDirection = "LHS"
        )
        val cal02 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 165_515L, manualReferenceMetres = 165_500L,
            calibrationCode = "CAL-02", laneOrDirection = "RHS"
        )
        val multiMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal01) to cal01,
            KmzCalibrationEngine.recordStorageKey(cal02) to cal02
        )

        // At 132+033 driving RHS -> CAL-01 applies (+37 m) even though CAL-02 is RHS!
        val evalAt132 = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(132_033L),
            distanceAlongAlignmentMetres = 2_033.0,
            routeData = route,
            calibrations = multiMap,
            matchedAlignmentId = align.id,
            activeLaneOrDirection = "RHS"
        )
        assertEquals("CAL-01", evalAt132.calibration?.displayCode)
        assertEquals(37L, evalAt132.appliedOffsetMetres)
        assertEquals(132_070L, evalAt132.outputChainage.metres)

        // At 165+500 driving LHS -> CAL-02 applies (-15 m)
        val evalAt165 = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(165_500L),
            distanceAlongAlignmentMetres = 35_500.0,
            routeData = route,
            calibrations = multiMap,
            matchedAlignmentId = align.id,
            activeLaneOrDirection = "LHS"
        )
        assertEquals("CAL-02", evalAt165.calibration?.displayCode)
        assertEquals(-15L, evalAt165.appliedOffsetMetres)
        assertEquals(165_485L, evalAt165.outputChainage.metres)

        // 2. Dual-side calibrations at the SAME station -> exact side always wins without cross-blending
        val calLhs = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 140_000L, manualReferenceMetres = 140_030L,
            calibrationCode = "CAL-L", laneOrDirection = "LHS", idOverride = "cal-lhs-140"
        )
        val calRhs = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 140_000L, manualReferenceMetres = 139_980L,
            calibrationCode = "CAL-R", laneOrDirection = "RHS", idOverride = "cal-rhs-140"
        )
        val dualMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(calLhs) to calLhs,
            KmzCalibrationEngine.recordStorageKey(calRhs) to calRhs
        )
        val evalLhs = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(140_200L), distanceAlongAlignmentMetres = 10_200.0,
            routeData = route, calibrations = dualMap, matchedAlignmentId = align.id, activeLaneOrDirection = "LHS"
        )
        val evalRhs = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(140_200L), distanceAlongAlignmentMetres = 10_200.0,
            routeData = route, calibrations = dualMap, matchedAlignmentId = align.id, activeLaneOrDirection = "RHS"
        )
        assertEquals(30L, evalLhs.appliedOffsetMetres)
        assertEquals(-20L, evalRhs.appliedOffsetMetres)

        // 3. Explicitly user-restricted lane calibration -> INACTIVE (not OUTSIDE_COVERAGE) on opposite side
        val explicitLhsOnly = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 133_963L, manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-EX", laneOrDirection = "LHS",
            isManuallyAdjusted = true,
            manuallyAdjustedFields = setOf("laneOrDirection")
        )
        val explicitStatus = KmzCalibrationEngine.evaluateRecordStatus(
            calibration = explicitLhsOnly,
            routeData = route,
            activeAlignmentId = align.id,
            currentDistanceAlongMetres = 2_033.0,
            currentOriginalChainageMillimetres = 132_033_000L,
            activeLaneOrDirection = "RHS"
        )
        assertEquals(KmzCalibrationRecordStatus.INACTIVE, explicitStatus)
    }
}
