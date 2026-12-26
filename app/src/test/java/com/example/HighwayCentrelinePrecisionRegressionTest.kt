package com.example

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import com.example.survey.engine.CentrelineRecordingState
import com.example.survey.engine.GpsFilterRejectReason
import com.example.survey.engine.GpsSignalQuality
import com.example.survey.engine.HighwayGpsQualityFilter
import com.example.survey.engine.SurveyGeometryEngine
import com.example.survey.engine.VehicleMovementState
import com.example.survey.export.KmzSurveyExporter
import com.example.survey.model.KmMarkerType
import com.example.survey.model.OffsetSide
import com.example.survey.model.RoadSide
import com.example.survey.model.SurveyCalibrationPoint
import com.example.survey.model.SurveyDirection
import com.example.survey.model.SurveyLane
import com.example.survey.model.SurveyMarker
import com.example.survey.model.SurveyPoint
import com.example.survey.model.SurveySession
import com.example.survey.model.SurveyStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Comprehensive regression test suite modeling the Survey 197 KMZ defects and
 * all 15 highway surveying engineering requirements:
 * 1. Normal continuous highway travel
 * 2. Vehicle stopped at traffic (zero drift / zero clusters)
 * 3. Short forward/backward movements (no loops / no false chainage)
 * 4. GPS jitter while stationary
 * 5. GPS accuracy degradation (adaptive thresholds)
 * 6. Temporary GPS loss & recovery
 * 7. Genuine highway curves preserved (never cut)
 * 8. Duplicate vertex elimination
 * 9. Closed mini-loop / roundabout cluster collapse
 * 10. Genuine sustained direction reversal alert (pauses centreline)
 * 11. Single continuous centreline on KMZ export (exactly 1 Placemark)
 * 12. Lane alignment never cloned identically to raw GPS track
 * 13. Calibration points exported with real coordinates & drift consistency check
 * 14. Multi-session / disconnected data gap flagged (never silently bridged)
 * 15. Long continuous survey (~9 km, 750+ points, Survey 197 profile)
 */
class HighwayCentrelinePrecisionRegressionTest {

    private val baseLat = 17.4000
    private val baseLng = 78.4000

    private fun northPt(distM: Double, eastOffsetM: Double = 0.0, alt: Double = 500.0): GeoPoint {
        val north = SurveyGeometryEngine.destinationPoint(GeoPoint(baseLat, baseLng, alt), distM, 0.0)
        return if (eastOffsetM == 0.0) north
        else SurveyGeometryEngine.destinationPoint(north, abs(eastOffsetM), if (eastOffsetM >= 0.0) 90.0 else 270.0)
    }

    @Test
    fun `survey 197 regression profile removes duplicates, keeps one continuous centreline, flags drift discrepancy, and exports real calibration coordinates`() {
        val session = SurveySession(
            id = "survey-197-reg",
            name = "Survey_-_197",
            highwayName = "NH-197",
            startChainageMetres = 197_000L,
            plannedEndChainageMetres = 210_000L,
            currentChainageMetres = 205_999L,
            direction = SurveyDirection.INCREASING,
            roadSide = RoadSide.RHS,
            lane = SurveyLane.FAST,
            centrelineOffsetMetres = 7.0,
            offsetSide = OffsetSide.RIGHT,
            totalDistanceTravelledMetres = 9_034.5,
            status = SurveyStatus.COMPLETED
        )

        // Build ~9 km highway track with 751 points including near-duplicates & small stationary jitter
        val rawPoints = mutableListOf<SurveyPoint>()
        var ts = 1_700_000_000_000L
        var i = 0
        while (i < 751) {
            val d = when {
                i in 200..210 -> 200 * 12.2 // stationary cluster of 11 near-duplicate fixes
                else -> i * 12.0
            }
            val jitterE = if (i in 200..210) ((i % 3) - 1) * 0.4 else 0.0
            val p = northPt(d, eastOffsetM = jitterE)
            rawPoints.add(
                SurveyPoint(
                    id = i.toLong() + 1L,
                    sessionId = session.id,
                    segmentIndex = 0,
                    latitude = p.latitude,
                    longitude = p.longitude,
                    altitude = p.altitude,
                    accuracy = 4.0f,
                    speedMps = if (i in 200..210) 0f else 14f,
                    bearing = 0f,
                    calculatedChainageMetres = 197_000L + d.toLong(),
                    offsetMetres = 7.0,
                    offsetSide = "RIGHT",
                    roadSide = "RHS",
                    lane = "Fast Lane",
                    timestamp = ts
                )
            )
            ts += 1_000L
            i++
        }

        val markers = listOf(
            SurveyMarker(
                sessionId = session.id,
                chainageMetres = 198_000L,
                displayChainage = "198+000",
                latitude = northPt(1000.0).latitude,
                longitude = northPt(1000.0).longitude,
                markerType = KmMarkerType.FULL_KM
            ),
            SurveyMarker(
                sessionId = session.id,
                chainageMetres = 205_999L,
                displayChainage = "205+999",
                latitude = northPt(8999.0).latitude,
                longitude = northPt(8999.0).longitude,
                markerType = KmMarkerType.FULL_KM
            )
        )

        // Two calibrations with conflicting drift (+5m vs +38m -> spread 33m > 15m tolerance)
        val calibrations = listOf(
            SurveyCalibrationPoint(
                sessionId = session.id,
                checkpointName = "KM 198+000",
                latitude = northPt(1000.0).latitude,
                longitude = northPt(1000.0).longitude,
                measuredDistanceMetres = 1000.0,
                originalChainageMetres = 198_000L,
                knownChainageMetres = 198_005L,
                driftMetres = 5.0,
                timestamp = 1_700_000_100_000L
            ),
            SurveyCalibrationPoint(
                sessionId = session.id,
                checkpointName = "KM 206+000",
                latitude = northPt(9000.0).latitude,
                longitude = northPt(9000.0).longitude,
                measuredDistanceMetres = 9000.0,
                originalChainageMetres = 206_000L,
                knownChainageMetres = 206_038L,
                driftMetres = 38.0,
                timestamp = 1_700_000_900_000L
            )
        )

        val build = SurveyGeometryEngine.buildCentrelinePipelineResult(rawPoints, 7.0, OffsetSide.RIGHT)
        val qc = SurveyGeometryEngine.validateSurveyQuality(session, rawPoints, build, calibrations)
        val kml = KmzSurveyExporter.buildKmlString(session, rawPoints, markers, calibrations)

        // 1. Exactly ONE Highway Centreline Alignment Placemark
        assertEquals(1, Regex("<name>Highway Centreline Alignment</name>").findAll(kml).count())
        // 2. Duplicates removed & ZERO consecutive duplicates in final centreline
        assertTrue("Expected duplicates removed", build.removedDuplicatesCount >= 5)
        assertEquals(0, qc.consecutiveDuplicatesInCentreline)
        // 3. Conflicting calibration drift flagged explicitly (NOT silently averaged!)
        assertFalse(qc.calibrationAnalysis.isConsistent)
        assertTrue(qc.issues.any { it.code == "CALIBRATION_DISCREPANCY" })
        // 4. Calibration points include real <Point><coordinates>
        assertTrue(kml.contains("INCONSISTENT DRIFT - REVIEW"))
        val calFolder = kml.substringAfter("<name>Calibration Points</name>").substringBefore("</Folder>")
        assertEquals(2, Regex("<Point>").findAll(calFolder).count())
        // 5. Offset centreline is shifted 7 m LEFT (West) of RHS lane
        val meanDeltaEast = build.centrelinePoints.first().longitude - rawPoints.first().longitude
        assertTrue("Centreline must lie LEFT (west) of RHS lane", meanDeltaEast < 0.0)
        // 6. Centreline length closely matches ~9,000 m true highway length
        assertTrue("Centreline length=${build.centrelineLengthMetres}", abs(build.centrelineLengthMetres - 9000.0) < 25.0)
    }

    @Test
    fun `stationary jitter and stopped traffic produce zero accepted vertices and zero drift`() {
        val filter = HighwayGpsQualityFilter()
        var ts = 1_700_100_000_000L
        val start = filter.evaluate(northPt(0.0), accuracy = 4.0f, speedMps = 0f, bearingDeg = 0f, timestampMs = ts)
        assertTrue(start.accepted)

        // 20 noisy GPS fixes circling within ±3 m while stopped
        var acceptedWhileStopped = 0
        for (i in 1..20) {
            ts += 1_000L
            val angle = (i * 45.0) % 360.0
            val jitterPt = SurveyGeometryEngine.destinationPoint(northPt(0.0), 2.5, angle)
            val d = filter.evaluate(jitterPt, accuracy = 5.0f, speedMps = 0.08f, bearingDeg = angle.toFloat(), timestampMs = ts)
            if (d.accepted) acceptedWhileStopped++
        }
        assertEquals("Stopped vehicle must record zero drift vertices", 0, acceptedWhileStopped)
        val telemetry = filter.snapshotTelemetry()
        assertEquals(VehicleMovementState.STATIONARY, telemetry.movementState)
        assertEquals(CentrelineRecordingState.PAUSED, telemetry.centrelineState)
        assertTrue(telemetry.stationaryRejectedCount >= 18)
    }

    @Test
    fun `short forward-backward movements are suppressed without loops or extra chainage`() {
        val filter = HighwayGpsQualityFilter()
        var ts = 1_700_200_000_000L
        // Establish heading due North over 3 clean points
        assertTrue(filter.evaluate(northPt(0.0), 3.0f, 10f, 0f, ts).accepted)
        ts += 1_000L
        assertTrue(filter.evaluate(northPt(12.0), 3.0f, 10f, 0f, ts).accepted)
        ts += 1_000L
        assertTrue(filter.evaluate(northPt(24.0), 3.0f, 10f, 0f, ts).accepted)

        // Short backward move (-4 m) then slight forward (+2 m, still behind high-water mark 24 m)
        ts += 1_000L
        val back = filter.evaluate(northPt(20.0), 3.0f, 1.5f, 180f, ts)
        assertFalse("Short backward move must be rejected", back.accepted)
        assertEquals(GpsFilterRejectReason.SHORT_OSCILLATION, back.rejectReason)

        ts += 1_000L
        val forwardShort = filter.evaluate(northPt(22.0), 3.0f, 1.5f, 0f, ts)
        assertFalse("Return behind high-water mark must not duplicate geometry", forwardShort.accepted)

        // Genuine progression past 24 m resumes cleanly!
        ts += 1_000L
        val resumed = filter.evaluate(northPt(36.0), 3.0f, 10f, 0f, ts)
        assertTrue("Genuine forward travel must resume cleanly", resumed.accepted)
        assertEquals(VehicleMovementState.MOVING_STABLE, resumed.movementState)
    }

    @Test
    fun `genuine sustained direction reversal pauses centreline and triggers user alert`() {
        val filter = HighwayGpsQualityFilter()
        var ts = 1_700_300_000_000L
        assertTrue(filter.evaluate(northPt(0.0), 3.0f, 12f, 0f, ts).accepted)
        ts += 1_000L
        assertTrue(filter.evaluate(northPt(15.0), 3.0f, 12f, 0f, ts).accepted)
        ts += 1_000L
        assertTrue(filter.evaluate(northPt(30.0), 3.0f, 12f, 0f, ts).accepted)

        // Vehicle makes U-turn and drives South > 40 m over 4 fixes
        var triggeredAlert = false
        for (step in 1..4) {
            ts += 1_000L
            val d = filter.evaluate(northPt(30.0 - step * 15.0), 3.0f, 8f, 180f, ts)
            assertFalse("Sustained reverse must not corrupt centreline", d.accepted)
            if (d.triggerDirectionReversalAlert) triggeredAlert = true
        }
        assertTrue("Sustained direction reversal must raise alert", triggeredAlert)
        assertEquals(VehicleMovementState.REVERSED_WARNING, filter.snapshotTelemetry().movementState)
        assertEquals(CentrelineRecordingState.PAUSED, filter.snapshotTelemetry().centrelineState)
    }

    @Test
    fun `adaptive accuracy rejects noisy slow fixes and recovers cleanly when GPS stabilizes`() {
        val filter = HighwayGpsQualityFilter()
        var ts = 1_700_400_000_000L
        assertTrue(filter.evaluate(northPt(0.0), 3.5f, 5f, 0f, ts).accepted)

        // Degraded accuracy (18 m while slow) -> UNSTABLE & rejected
        ts += 1_000L
        val degraded = filter.evaluate(northPt(8.0), 18.0f, 0.8f, 0f, ts)
        assertFalse(degraded.accepted)
        assertEquals(GpsSignalQuality.UNSTABLE, degraded.signalQuality)
        assertEquals(GpsFilterRejectReason.POOR_ACCURACY, degraded.rejectReason)

        // GPS recovers (4 m) -> resumes cleanly
        ts += 2_000L
        val recovered = filter.evaluate(northPt(18.0), 4.0f, 10f, 0f, ts)
        assertTrue(recovered.accepted)
        assertEquals(GpsSignalQuality.STABLE, recovered.signalQuality)
    }

    @Test
    fun `genuine highway curve is preserved accurately without aggressive shortcutting`() {
        // 90-degree smooth highway curve of radius 200 m
        val radiusM = 200.0
        val center = SurveyGeometryEngine.destinationPoint(GeoPoint(baseLat, baseLng), radiusM, 90.0)
        val pts = (0..18).map { step ->
            val deg = 270.0 + step * 5.0 // 270° -> 360° (West edge curving North-East)
            val gp = SurveyGeometryEngine.destinationPoint(center, radiusM, deg)
            SurveyPoint(
                id = step.toLong() + 1L,
                sessionId = "curve-test",
                segmentIndex = 0,
                latitude = gp.latitude,
                longitude = gp.longitude,
                accuracy = 2.5f,
                speedMps = 15f,
                bearing = ((deg + 90.0) % 360.0).toFloat(),
                timestamp = 1_700_500_000_000L + step * 1_000L
            )
        }
        val expectedArcLen = (Math.PI / 2.0) * radiusM // ~314.16 m
        val result = SurveyGeometryEngine.buildCentrelinePipelineResult(pts, 0.0, OffsetSide.CENTRE)

        // True arc length preserved within 1.5% (no cutting corner straight shortcut!)
        assertTrue(
            "Curve length ${result.centrelineLengthMetres} vs expected $expectedArcLen",
            abs(result.centrelineLengthMetres - expectedArcLen) < 5.0
        )
        // Multiple curve vertices retained
        assertTrue("Expected curve vertices retained, got ${result.centrelineVertexCount}", result.centrelineVertexCount >= 8)
    }

    @Test
    fun `loop cluster is collapsed and disconnected gap is flagged without inventing a road`() {
        val pts = mutableListOf<SurveyPoint>()
        var ts = 1_700_600_000_000L
        // Straight 0..60 m
        for (d in 0..60 step 15) {
            val p = northPt(d.toDouble())
            pts.add(SurveyPoint(id = pts.size + 1L, sessionId = "gap-loop", segmentIndex = 0, latitude = p.latitude, longitude = p.longitude, accuracy = 4f, timestamp = ts))
            ts += 1_000L
        }
        // Artificial mini-loop near 60 m
        listOf(northPt(65.0, 5.0), northPt(68.0, 0.0), northPt(63.0, -5.0), northPt(60.5, 0.5)).forEach { p ->
            pts.add(SurveyPoint(id = pts.size + 1L, sessionId = "gap-loop", segmentIndex = 0, latitude = p.latitude, longitude = p.longitude, accuracy = 4f, timestamp = ts))
            ts += 1_000L
        }
        // Genuine disconnected data gap jumping to 200 m (new segmentIndex = 1)
        for (d in 200..260 step 15) {
            val p = northPt(d.toDouble())
            pts.add(SurveyPoint(id = pts.size + 1L, sessionId = "gap-loop", segmentIndex = 1, latitude = p.latitude, longitude = p.longitude, accuracy = 4f, timestamp = ts, isRelocationBoundary = (d == 200)))
            ts += 1_000L
        }

        val build = SurveyGeometryEngine.buildCentrelinePipelineResult(pts, 0.0, OffsetSide.CENTRE)
        assertTrue("Mini-loop must be collapsed", build.removedLoopsCount > 0)
        assertTrue("Disconnected gap must be flagged", build.disconnectedGapCount >= 1)
        assertTrue(build.qualityIssues.any { it.code == "DISCONNECTED_GAPS" })
    }

    @Test
    fun `zero offset lane alignment is never cloned identically to original GPS track in KML export`() {
        val session = SurveySession(
            id = "zero-offset",
            name = "Centreline Run",
            highwayName = "NH-1",
            startChainageMetres = 10_000L,
            currentChainageMetres = 10_100L,
            centrelineOffsetMetres = 0.0,
            offsetSide = OffsetSide.CENTRE,
            totalDistanceTravelledMetres = 100.0
        )
        val pts = listOf(
            SurveyPoint(id = 1L, sessionId = session.id, segmentIndex = 0, latitude = northPt(0.0).latitude, longitude = northPt(0.0).longitude, timestamp = 1000L),
            SurveyPoint(id = 2L, sessionId = session.id, segmentIndex = 0, latitude = northPt(100.0).latitude, longitude = northPt(100.0).longitude, timestamp = 8000L)
        )
        val kml = KmzSurveyExporter.buildKmlString(session, pts, emptyList(), emptyList())
        assertTrue(kml.contains("<name>Highway Centreline</name>"))
        assertEquals(1, Regex("<name>Highway Centreline Alignment</name>").findAll(kml).count())
        assertFalse("Zero-offset run must not duplicate Lane Alignment identical to GPS track", kml.contains("<name>Lane Alignment</name>"))
    }
}
