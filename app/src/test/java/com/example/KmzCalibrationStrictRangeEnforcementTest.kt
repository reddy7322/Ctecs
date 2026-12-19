package com.example

import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationComparisonScope
import com.example.model.CalibrationDynamicStatus
import com.example.model.CalibrationSelectionMode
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzCalibrationStrictRangeEnforcementTest {

    private val baseLat = 17.3000
    private val baseLng = 78.5000
    private val degLatPerMetre = 1.0 / 111_194.9266

    @Before
    fun setUp() {
        KmzCalibrationEngine.clearAnchorCache()
        ChainageMatcher.resetJumpValidationState()
    }

    private fun buildRoute(
        routeId: String = "route-nh-cal-range",
        startChainageM: Long = 130_000L,
        lengthM: Long = 45_000L,
        decreasing: Boolean = false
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
            id = "align-main",
            name = "Main Highway CL",
            points = points,
            direction = if (decreasing) "DECREASING" else "INCREASING"
        )
        val endChainageM = if (decreasing) startChainageM - lengthM else startChainageM + lengthM
        return RouteData(
            id = routeId,
            name = "NH Test Corridor",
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
    fun cal01_exactScreenshotBoundaries_strictlyEnforces131500To136500() {
        val route = buildRoute(startChainageM = 130_000L, lengthM = 45_000L) // 130+000 .. 175+000
        val align = route.alignments.first()

        // Exact screenshot configuration:
        // CAL-01 | Ref 134+000 | Original 133+963 | Offset +37 m | ±2.5 km | 131+500 – 136+500
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01",
            gpsAccuracyMetres = 3.0f
        )
        assertEquals(37L, cal01.offsetMetres)
        assertEquals(131_500L, cal01.startChainageMetres)
        assertEquals(136_500L, cal01.endChainageMetres)

        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        // Expected NO CORRECTION outside [131+500, 136+500]
        val outOfRangeChainages = listOf(
            130_000L, 131_000L, 131_499L,
            136_501L, 137_000L,
            165_000L, 165_500L, 166_000L, 166_500L, 167_000L, 167_500L
        )
        for (origM in outOfRangeChainages) {
            val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, origM, align)
            val eval = KmzCalibrationEngine.evaluateAndApply(
                rawChainage = Chainage(origM),
                distanceAlongAlignmentMetres = pos.distanceAlongAlignmentMetres,
                routeData = route,
                calibrations = calMap,
                matchedAlignmentId = align.id,
                matchedAlignmentName = align.name,
                gpsAccuracyMetres = 8.0f // even with noisy GPS, must NEVER extend beyond boundary
            )
            assertFalse("Original ${Chainage(origM).format()} MUST NOT be calibrated", eval.isCalibratedOutputActive)
            assertEquals("Offset must be 0 at ${Chainage(origM).format()}", 0L, eval.appliedOffsetMetres)
            assertEquals("Output must remain original at ${Chainage(origM).format()}", origM, eval.outputChainage.metres)
            assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, eval.status)
        }

        // Expected CORRECTION PERMITTED inside [131+500, 136+500] (inclusive at both boundaries)
        val inRangeChainages = listOf(
            131_500L, 132_000L, 133_000L, 133_963L, 134_000L, 135_000L, 136_000L, 136_500L
        )
        for (origM in inRangeChainages) {
            val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, origM, align)
            val eval = KmzCalibrationEngine.evaluateAndApply(
                rawChainage = Chainage(origM),
                distanceAlongAlignmentMetres = pos.distanceAlongAlignmentMetres,
                routeData = route,
                calibrations = calMap,
                matchedAlignmentId = align.id,
                matchedAlignmentName = align.name
            )
            assertTrue("Original ${Chainage(origM).format()} MUST be calibrated", eval.isCalibratedOutputActive)
            assertEquals("Offset must be +37 at ${Chainage(origM).format()}", 37L, eval.appliedOffsetMetres)
            assertEquals("Corrected must be +37 at ${Chainage(origM).format()}", origM + 37L, eval.outputChainage.metres)
            assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, eval.status)
        }
    }

    @Test
    fun manualSelectionMode_neverAppliesCalibrationOutsideSelectedRange() {
        val route = buildRoute(startChainageM = 130_000L, lengthM = 45_000L)
        val align = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        // Outside range at 165+500 even in MANUAL mode -> MUST NOT apply +37 m
        val pos165500 = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, 165_500L, align)
        val manualOutside = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(165_500L),
            distanceAlongAlignmentMetres = pos165500.distanceAlongAlignmentMetres,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            selectionMode = CalibrationSelectionMode.MANUAL,
            manualSelectedCalibrationId = cal01.id
        )
        assertFalse(manualOutside.isCalibratedOutputActive)
        assertEquals(0L, manualOutside.appliedOffsetMetres)
        assertEquals(165_500L, manualOutside.outputChainage.metres)

        // Navigation summary in MANUAL mode outside range must NOT report active
        val rawMatch = ChainageMatchResult(
            chainage = Chainage(165_500L),
            rawUncorrectedChainage = Chainage(165_500L),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            source = ChainageSource.KMZ,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            distanceAlongAlignmentMetres = pos165500.distanceAlongAlignmentMetres
        )
        val navSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(
            routeData = route,
            calibrations = calMap,
            matchResult = rawMatch,
            selectionMode = CalibrationSelectionMode.MANUAL,
            manualSelectedCalibrationId = cal01.id
        )
        assertFalse(navSummary.isSmartCalibrationActive)
        assertEquals(CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE, navSummary.dynamicStatus)
        assertEquals(null, navSummary.activeCalibration)

        // Record status at 165+500 must be OUTSIDE_COVERAGE, never ACTIVE
        val recStatus = KmzCalibrationEngine.evaluateRecordStatus(
            calibration = cal01,
            routeData = route,
            activeAlignmentId = align.id,
            currentDistanceAlongMetres = pos165500.distanceAlongAlignmentMetres,
            activeCalibrationId = cal01.id,
            currentOriginalChainageMillimetres = 165_500_000L
        )
        assertEquals(KmzCalibrationRecordStatus.OUTSIDE_COVERAGE, recStatus)
    }

    @Test
    fun beforeAfterTable_andOutOfRangeAlignmentClamp_neverApplyOffsetTo165000To167500() {
        // Case 1: Full alignment 130+000..175+000 with CAL-01 (131+500..136+500)
        val fullRoute = buildRoute(startChainageM = 130_000L, lengthM = 45_000L)
        val fullAlign = fullRoute.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = fullRoute,
            alignment = fullAlign,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01"
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal01) to cal01)

        // ACTIVE_RANGE shows exact 131+500..136+500 (including both boundary endpoints!)
        val activeRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = fullRoute,
            targetAlignment = fullAlign,
            calibrations = calMap,
            activeCalibration = cal01,
            scope = CalibrationComparisonScope.ACTIVE_RANGE
        )
        assertEquals(131_500L, activeRows.first().originalKmzMetres)
        assertEquals(136_500L, activeRows.last().originalKmzMetres)
        assertTrue(activeRows.all { it.isCalibrated && it.offsetMetres == 37L })

        // CUSTOM_RANGE 165+000..167+500 must have ZERO offset on all rows
        val customOutRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = fullRoute,
            targetAlignment = fullAlign,
            calibrations = calMap,
            activeCalibration = cal01,
            scope = CalibrationComparisonScope.CUSTOM_RANGE,
            customStartMetres = 165_000L,
            customEndMetres = 167_500L
        )
        assertEquals(6, customOutRows.size)
        customOutRows.forEach { row ->
            assertFalse("Row ${row.originalFormatted} must NOT be calibrated", row.isCalibrated)
            assertEquals(0L, row.offsetMetres)
            assertEquals(row.originalKmzMetres, row.correctedMetres)
        }

        // Case 2: Alignment ONLY covering 165+000..180+000 (clamped anchor regression from screenshots!)
        val highRoute = buildRoute(routeId = "route-high-only", startChainageM = 165_000L, lengthM = 15_000L)
        val highAlign = highRoute.alignments.first()
        val calOnHigh = KmzCalibrationEngine.createCalibration(
            routeData = highRoute,
            alignment = highAlign,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01"
        )
        val highMap = mapOf(KmzCalibrationEngine.recordStorageKey(calOnHigh) to calOnHigh)
        val highActiveRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = highRoute,
            targetAlignment = highAlign,
            calibrations = highMap,
            activeCalibration = calOnHigh,
            scope = CalibrationComparisonScope.ACTIVE_RANGE
        )
        assertTrue(highActiveRows.isNotEmpty())
        highActiveRows.forEach { row ->
            assertFalse("Out-of-range clamped row ${row.originalFormatted} must NOT be calibrated", row.isCalibrated)
            assertEquals(0L, row.offsetMetres)
            assertEquals(row.originalKmzMetres, row.correctedMetres)
        }
    }

    @Test
    fun reverseDirection_customRange_fullAlignment_multipleCalibrations_andPersistence() {
        // 1. Reverse/Decreasing alignment: 180+000 down to 120+000 with reverse-ordered bounds
        val decRoute = buildRoute(routeId = "route-dec", startChainageM = 180_000L, lengthM = 60_000L, decreasing = true)
        val decAlign = decRoute.alignments.first()
        val decCal = KmzCalibrationEngine.createCalibration(
            routeData = decRoute,
            alignment = decAlign,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            startChainageMetresOverride = 136_500L, // reversed input
            endChainageMetresOverride = 131_500L,   // reversed input
            calibrationCode = "CAL-REV"
        )
        assertEquals(131_500L, decCal.normalizedStartChainageMetres)
        assertEquals(136_500L, decCal.normalizedEndChainageMetres)
        val decMap = mapOf(KmzCalibrationEngine.recordStorageKey(decCal) to decCal)

        for (chM in listOf(131_500L, 134_000L, 136_500L)) {
            val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(decRoute, chM, decAlign)
            val eval = KmzCalibrationEngine.evaluateAndApply(Chainage(chM), pos.distanceAlongAlignmentMetres, decRoute, decMap, decAlign.id)
            assertTrue("Reverse in-range $chM must calibrate", eval.isCalibratedOutputActive)
            assertEquals(chM + 37L, eval.outputChainage.metres)
        }
        for (chM in listOf(131_499L, 136_501L, 165_500L)) {
            val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(decRoute, chM, decAlign)
            val eval = KmzCalibrationEngine.evaluateAndApply(Chainage(chM), pos.distanceAlongAlignmentMetres, decRoute, decMap, decAlign.id)
            assertFalse("Reverse out-of-range $chM must NOT calibrate", eval.isCalibratedOutputActive)
            assertEquals(chM, eval.outputChainage.metres)
        }

        // 2. Custom range (132+500..135+000) & JSON persistence round-trip (must NOT expand to ±2.5 km)
        val fwdRoute = buildRoute(routeId = "route-fwd", startChainageM = 130_000L, lengthM = 45_000L)
        val fwdAlign = fwdRoute.alignments.first()
        val customCal = KmzCalibrationEngine.createCalibration(
            routeData = fwdRoute,
            alignment = fwdAlign,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            startChainageMetresOverride = 132_000L, // ±2.0 km custom range!
            endChainageMetresOverride = 136_000L,
            calibrationCode = "CAL-CUST"
        )
        val restored = KmzManualCalibration.fromJson(customCal.toJson())!!
        assertEquals(132_000L, restored.startChainageMetres)
        assertEquals(136_000L, restored.endChainageMetres)
        val custMap = mapOf(KmzCalibrationEngine.recordStorageKey(restored) to restored)
        assertFalse(
            KmzCalibrationEngine.evaluateAndApply(
                Chainage(131_999L),
                KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(fwdRoute, 131_999L, fwdAlign).distanceAlongAlignmentMetres,
                fwdRoute, custMap, fwdAlign.id
            ).isCalibratedOutputActive
        )
        assertTrue(
            KmzCalibrationEngine.evaluateAndApply(
                Chainage(132_000L),
                KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(fwdRoute, 132_000L, fwdAlign).distanceAlongAlignmentMetres,
                fwdRoute, custMap, fwdAlign.id
            ).isCalibratedOutputActive
        )

        // 3. Full Alignment range (130+000..175+000)
        val fullRangeCal = KmzCalibrationEngine.createCalibration(
            routeData = fwdRoute,
            alignment = fwdAlign,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            startChainageMetresOverride = 130_000L,
            endChainageMetresOverride = 175_000L,
            calibrationCode = "CAL-FULL"
        )
        val fullRangeMap = mapOf(KmzCalibrationEngine.recordStorageKey(fullRangeCal) to fullRangeCal)
        val fullAt165500 = KmzCalibrationEngine.evaluateAndApply(
            Chainage(165_500L),
            KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(fwdRoute, 165_500L, fwdAlign).distanceAlongAlignmentMetres,
            fwdRoute, fullRangeMap, fwdAlign.id
        )
        assertTrue("Full Alignment range must permit calibration at 165+500", fullAt165500.isCalibratedOutputActive)
        assertEquals(165_537L, fullAt165500.outputChainage.metres)

        // 4. Multiple calibration records: CAL-01 (131+500..136+500, +37 m) & CAL-02 (164+000..169+000, -15 m)
        val cal1 = KmzCalibrationEngine.createCalibration(fwdRoute, fwdAlign, 133_963L, 134_000L, calibrationCode = "CAL-01")
        val cal2 = KmzCalibrationEngine.createCalibration(fwdRoute, fwdAlign, 166_515L, 166_500L, calibrationCode = "CAL-02")
        val multiMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )
        val at134 = KmzCalibrationEngine.evaluateAndApply(
            Chainage(134_000L),
            KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(fwdRoute, 134_000L, fwdAlign).distanceAlongAlignmentMetres,
            fwdRoute, multiMap, fwdAlign.id
        )
        assertEquals("CAL-01", at134.calibration?.displayCode)
        assertEquals(134_037L, at134.outputChainage.metres)

        val atGap = KmzCalibrationEngine.evaluateAndApply(
            Chainage(150_000L),
            KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(fwdRoute, 150_000L, fwdAlign).distanceAlongAlignmentMetres,
            fwdRoute, multiMap, fwdAlign.id
        )
        assertFalse("Uncalibrated gap 150+000 must not be calibrated", atGap.isCalibratedOutputActive)
        assertEquals(150_000L, atGap.outputChainage.metres)

        val at166500 = KmzCalibrationEngine.evaluateAndApply(
            Chainage(166_500L),
            KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(fwdRoute, 166_500L, fwdAlign).distanceAlongAlignmentMetres,
            fwdRoute, multiMap, fwdAlign.id
        )
        assertEquals("CAL-02", at166500.calibration?.displayCode)
        assertEquals(166_485L, at166500.outputChainage.metres)
    }

    @Test
    fun cumulativeKmlExport_andEmbeddedRoundTrip_strictlyRespectCalibrationRange() {
        val route = buildRoute(routeId = "route-export", startChainageM = 130_000L, lengthM = 40_000L) // 130+000..170+000
        val align = route.alignments.first()
        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 133_963L,
            manualReferenceMetres = 134_000L,
            calibrationCode = "CAL-01"
        )
        val baseKml = buildMinimalKml(route)

        val (cumulativeXml, calibratedCount, uncalibratedCount) = KmlKmzCalibrationCodec.buildCumulativeCalibratedKmlXml(
            originalKmlXml = baseKml,
            routeData = route,
            calibrations = listOf(cal01),
            activeCalibrationId = cal01.id
        )

        // 131+500..136+500 at 500 m steps = 11 stations + 1 off-grid ref (133+963) = 12 calibrated stations
        assertEquals(12, calibratedCount)
        assertTrue(uncalibratedCount > 60)

        // Confirm 165+000..167+500 appear as UNCALIBRATED with 0 m offset in exported KML
        assertTrue(cumulativeXml.contains("Original: 165+000 | Corrected: 165+000 | Offset: 0 m | Status: UNCALIBRATED"))
        assertTrue(cumulativeXml.contains("Original: 167+500 | Corrected: 167+500 | Offset: 0 m | Status: UNCALIBRATED"))
        assertFalse(cumulativeXml.contains("165+037"))
        assertFalse(cumulativeXml.contains("167+537"))

        // Confirm 131+500 and 136+500 appear as CALIBRATED with +37 m
        assertTrue(cumulativeXml.contains("Original: 131+500 | Corrected: 131+537 | Offset: +37 m | Status: CALIBRATED"))
        assertTrue(cumulativeXml.contains("Original: 136+500 | Corrected: 136+537 | Offset: +37 m | Status: CALIBRATED"))

        // Confirm embedded KML calibration round-trip preserves exact start/end bounds
        val embeddedParsed = KmlKmzCalibrationCodec.extractEmbeddedCalibrationsFromKmlXml(cumulativeXml)
        assertEquals(1, embeddedParsed.size)
        assertEquals(131_500L, embeddedParsed.first().startChainageMetres)
        assertEquals(136_500L, embeddedParsed.first().endChainageMetres)
    }
}
