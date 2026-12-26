package com.example

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import com.example.survey.engine.ExistingSurveyTrack
import com.example.survey.engine.SmartDynamicSurveyJointEngine
import com.example.survey.engine.SurveyGeometryEngine
import com.example.survey.export.KmzSurveyExporter
import com.example.survey.model.DynamicJointMetadata
import com.example.survey.model.DynamicJointStatus
import com.example.survey.model.JointConnectionMode
import com.example.survey.model.OffsetSide
import com.example.survey.model.RoadSide
import com.example.survey.model.SurveyCalibrationPoint
import com.example.survey.model.SurveyDirection
import com.example.survey.model.SurveyLane
import com.example.survey.model.SurveyPoint
import com.example.survey.model.SurveySession
import com.example.survey.model.SurveyStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Regression & verification suite for:
 * 1. Survey Mode Isolation & Project Lock (strict same-project isolation, zero calibration applied)
 * 2. Smart Dynamic Survey Joint (200 m search window, forward/backward/start-side/mid-alignment,
 *    parallel carriageway rejection, poor GPS accuracy gating, accuracy-weighted overlap reconciliation)
 * 3. KMZ Export metadata & single continuous centreline guarantee.
 */
class SurveyModeIsolationAndDynamicJointTest {

    private val baseLat = 17.4000
    private val baseLng = 78.4000

    private fun northPt(distM: Double, eastOffsetM: Double = 0.0, alt: Double = 500.0): GeoPoint {
        val north = SurveyGeometryEngine.destinationPoint(GeoPoint(baseLat, baseLng, alt), distM, 0.0)
        return if (eastOffsetM == 0.0) north
        else SurveyGeometryEngine.destinationPoint(north, abs(eastOffsetM), if (eastOffsetM >= 0.0) 90.0 else 270.0)
    }

    private fun buildPoints(
        sessionId: String,
        startDistM: Double,
        endDistM: Double,
        stepM: Double = 10.0,
        eastOffsetM: Double = 0.0,
        accuracyM: Float = 4.0f,
        bearingDeg: Float = 0f,
        startChainageM: Long = 100_000L,
        decreasing: Boolean = false
    ): List<SurveyPoint> {
        val pts = mutableListOf<SurveyPoint>()
        var ts = 1_700_000_000_000L
        var id = 1L
        val dists = mutableListOf<Double>()
        if (endDistM >= startDistM) {
            var d = startDistM
            while (d <= endDistM + 0.001) {
                dists.add(d)
                d += stepM
            }
        } else {
            var d = startDistM
            while (d >= endDistM - 0.001) {
                dists.add(d)
                d -= stepM
            }
        }
        for (d in dists) {
            val p = northPt(d, eastOffsetM)
            val ch = if (decreasing) {
                startChainageM - abs(d - startDistM).toLong()
            } else {
                startChainageM + abs(d - startDistM).toLong()
            }
            pts.add(
                SurveyPoint(
                    id = id++,
                    sessionId = sessionId,
                    segmentIndex = 0,
                    latitude = p.latitude,
                    longitude = p.longitude,
                    altitude = p.altitude,
                    accuracy = accuracyM,
                    speedMps = 12f,
                    bearing = bearingDeg,
                    calculatedChainageMetres = ch,
                    offsetMetres = 0.0,
                    offsetSide = "CENTRE",
                    roadSide = "RHS",
                    lane = "Fast Lane",
                    timestamp = ts
                )
            )
            ts += 1_000L
        }
        return pts
    }

    private fun makeSession(
        id: String,
        projectId: String = "proj-nh44",
        projectName: String = "NH-44 Hyd",
        routeId: String = "route-nh44",
        kmzFileName: String = "NH44_Master.kmz",
        startCh: Long = 100_000L,
        origRef: Long = startCh,
        direction: SurveyDirection = SurveyDirection.INCREASING,
        status: SurveyStatus = SurveyStatus.COMPLETED
    ): SurveySession = SurveySession(
        id = id,
        name = "Survey_$id",
        projectName = projectName,
        highwayName = "NH-44",
        startChainageMetres = startCh,
        currentChainageMetres = startCh,
        direction = direction,
        roadSide = RoadSide.RHS,
        lane = SurveyLane.FAST,
        centrelineOffsetMetres = 0.0,
        offsetSide = OffsetSide.CENTRE,
        status = status,
        lockedProjectId = projectId,
        lockedProjectName = projectName,
        lockedRouteId = routeId,
        lockedKmzFileName = kmzFileName,
        originalChainageRefMetres = origRef,
        isProjectLocked = status == SurveyStatus.RECORDING || status == SurveyStatus.PAUSED
    )

    private fun makeParentTrack(
        id: String = "parent-1",
        projectId: String = "proj-nh44",
        routeId: String = "route-nh44",
        startDistM: Double = 0.0,
        endDistM: Double = 1_000.0,
        eastOffsetM: Double = 0.0,
        accuracyM: Float = 5.0f,
        startCh: Long = 100_000L
    ): ExistingSurveyTrack {
        val session = makeSession(id = id, projectId = projectId, routeId = routeId, startCh = startCh)
        val pts = buildPoints(
            sessionId = id,
            startDistM = startDistM,
            endDistM = endDistM,
            stepM = 20.0,
            eastOffsetM = eastOffsetM,
            accuracyM = accuracyM,
            bearingDeg = 0f,
            startChainageM = startCh
        )
        return ExistingSurveyTrack(session = session, points = pts)
    }

    @Test
    fun `same project lock check strictly forbids cross-project and mismatched route matches`() {
        val same = makeSession("s1", projectId = "proj-A", routeId = "route-A")
        val diffProj = makeSession("s2", projectId = "proj-B", routeId = "route-A")
        val diffRoute = makeSession("s3", projectId = "proj-A", routeId = "route-B")
        val legacyUnlinked = makeSession("s4", projectId = "", routeId = "route-A")

        assertTrue(SmartDynamicSurveyJointEngine.belongsToSameLockedProject("proj-A", "route-A", same))
        assertFalse(SmartDynamicSurveyJointEngine.belongsToSameLockedProject("proj-A", "route-A", diffProj))
        assertFalse(SmartDynamicSurveyJointEngine.belongsToSameLockedProject("proj-A", "route-A", diffRoute))
        assertFalse(SmartDynamicSurveyJointEngine.belongsToSameLockedProject("proj-A", "route-A", legacyUnlinked))

        // Legacy survey (empty projectId) must never match a named locked project
        assertFalse(SmartDynamicSurveyJointEngine.belongsToSameLockedProject("", "route-A", same))
        assertTrue(SmartDynamicSurveyJointEngine.belongsToSameLockedProject("", "route-A", legacyUnlinked))
    }

    @Test
    fun `cross-project alignment within 10 metres is strictly blocked in detection and merge`() {
        val otherProjectTrack = makeParentTrack(id = "other-proj", projectId = "proj-OTHER", routeId = "route-OTHER")
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(1_008.0),
            currentAccuracyM = 4.0f,
            travelHeadingDeg = 0f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.INCREASING,
            candidateTracks = listOf(otherProjectTrack)
        )
        assertEquals(DynamicJointStatus.PENDING_REVIEW, detection.status)
        assertEquals(JointConnectionMode.SEPARATE_PENDING, detection.mode)
        assertNull(detection.candidate)

        // Even if a caller forcefully fabricates a cross-project candidate, merge refuses it
        val newSession = makeSession("child-x", projectId = "proj-nh44", routeId = "route-nh44", startCh = 101_008L)
        val newPts = buildPoints("child-x", 1_008.0, 1_208.0, stepM = 20.0, startChainageM = 101_008L)
        val forcedProj = SmartDynamicSurveyJointEngine.projectPointOntoPolyline(northPt(1_008.0), otherProjectTrack.centrelinePoints)
        val forgedDetection = com.example.survey.engine.DynamicJointDetectionResult(
            status = DynamicJointStatus.FORWARD_CONNECTION,
            mode = JointConnectionMode.FORWARD_END,
            candidate = com.example.survey.engine.JointCandidate(
                parentTrack = otherProjectTrack,
                segmentIndex = forcedProj.segmentIndex,
                closestPoint = forcedProj.closestPoint,
                distanceMetres = forcedProj.distanceMetres,
                distanceAlongParentMetres = forcedProj.distanceAlongMetres,
                parentTotalLengthMetres = forcedProj.totalLengthMetres,
                parentTangentBearingDeg = 0.0,
                headingDeltaDeg = 0.0,
                mode = JointConnectionMode.FORWARD_END,
                estimatedChainageMetres = 101_000L,
                score = 0.0
            )
        )
        val mergeRes = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(newSession, newPts, forgedDetection)
        assertFalse(mergeRes.mergedSuccessfully)
        assertEquals(JointConnectionMode.SEPARATE_PENDING, mergeRes.connectionMode)
        assertTrue(mergeRes.requiresUserReview)
    }

    @Test
    fun `forward continuation reconnects within 20m, 100m, and 200m into one ordered centreline`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0, startCh = 100_000L)

        for (gapM in listOf(20.0, 100.0, 195.0)) {
            val startD = 1_000.0 + gapM
            val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
                lockedProjectId = "proj-nh44",
                lockedRouteId = "route-nh44",
                currentPoint = northPt(startD),
                currentAccuracyM = 4.0f,
                travelHeadingDeg = 0f,
                hasReliableHeading = true,
                surveyDirection = SurveyDirection.INCREASING,
                candidateTracks = listOf(parent)
            )
            assertEquals("Gap ${gapM}m should yield FORWARD_CONNECTION", DynamicJointStatus.FORWARD_CONNECTION, detection.status)
            assertEquals("Gap ${gapM}m should classify FORWARD_END", JointConnectionMode.FORWARD_END, detection.mode)
            assertNotNull(detection.candidate)

            val childSession = makeSession("child-$gapM", startCh = 101_000L + gapM.toLong())
            val childPts = buildPoints(childSession.id, startD, startD + 300.0, stepM = 20.0, startChainageM = childSession.startChainageMetres)
            val merged = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(childSession, childPts, detection)

            assertTrue("Gap ${gapM}m should merge cleanly", merged.mergedSuccessfully)
            assertEquals(DynamicJointStatus.CONNECTED, merged.status)
            assertTrue("Merged length should exceed parent length", merged.masterLengthMetres > 1_250.0)
            // Verify strictly monotonic north progression (zero loops or reversals)
            for (i in 1 until merged.masterCentrelinePoints.size) {
                assertTrue(
                    "Merged polyline must advance continuously northward at idx $i",
                    merged.masterCentrelinePoints[i].latitude >= merged.masterCentrelinePoints[i - 1].latitude - 1e-6
                )
            }
        }
    }

    @Test
    fun `gap beyond 200 metres is kept separate without artificial straight-line connector`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0, startCh = 100_000L)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(1_240.0), // 240 m beyond end
            currentAccuracyM = 4.0f,
            travelHeadingDeg = 0f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.INCREASING,
            candidateTracks = listOf(parent)
        )
        assertEquals(DynamicJointStatus.PENDING_REVIEW, detection.status)
        assertEquals(JointConnectionMode.SEPARATE_PENDING, detection.mode)
        assertTrue(detection.requiresUserReview)

        val childSession = makeSession("child-far", startCh = 101_240L)
        val childPts = buildPoints(childSession.id, 1_240.0, 1_440.0, stepM = 20.0, startChainageM = 101_240L)
        val merged = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(childSession, childPts, detection)
        assertFalse(merged.mergedSuccessfully)
        // Must contain ONLY the isolated new segment (~200 m), NOT bridged to parent (~1440 m)
        assertTrue(merged.masterLengthMetres < 250.0)
    }

    @Test
    fun `backward resurvey from end within 200m connects as BACKWARD_END without duplicating geometry`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0, startCh = 100_000L)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(980.0),
            currentAccuracyM = 4.0f,
            travelHeadingDeg = 180f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.DECREASING,
            candidateTracks = listOf(parent)
        )
        assertEquals(DynamicJointStatus.BACKWARD_CONNECTION, detection.status)
        assertEquals(JointConnectionMode.BACKWARD_END, detection.mode)

        val childSession = makeSession(
            "child-back",
            startCh = 100_980L,
            direction = SurveyDirection.DECREASING
        )
        val childPts = buildPoints(
            childSession.id,
            startDistM = 980.0,
            endDistM = 600.0,
            stepM = 20.0,
            bearingDeg = 180f,
            startChainageM = 100_980L,
            decreasing = true
        )
        val merged = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(childSession, childPts, detection)
        assertTrue(merged.mergedSuccessfully)
        assertTrue("Overlap points should be reconciled", merged.overlapPointCount > 0)
        // Length must stay ~1000 m, NOT ~1380 m (zero duplicated backward overlay!)
        assertTrue("Expected ~1000 m reconciled length, got ${merged.masterLengthMetres}", merged.masterLengthMetres in 960.0..1_040.0)
        // Master polyline must remain ordered start -> end (northward)
        assertTrue(merged.masterCentrelinePoints.last().latitude > merged.masterCentrelinePoints.first().latitude)
    }

    @Test
    fun `restart near start moving backward extends START_SIDE_BACKWARD with ordered chainage`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0, startCh = 100_000L)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(15.0),
            currentAccuracyM = 4.0f,
            travelHeadingDeg = 180f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.DECREASING,
            candidateTracks = listOf(parent)
        )
        assertEquals(DynamicJointStatus.BACKWARD_CONNECTION, detection.status)
        assertEquals(JointConnectionMode.START_SIDE_BACKWARD, detection.mode)

        val childSession = makeSession("child-start-back", startCh = 100_015L, direction = SurveyDirection.DECREASING)
        val childPts = buildPoints(
            childSession.id,
            startDistM = 15.0,
            endDistM = -250.0,
            stepM = 20.0,
            bearingDeg = 180f,
            startChainageM = 100_015L,
            decreasing = true
        )
        val merged = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(childSession, childPts, detection)
        assertTrue(merged.mergedSuccessfully)
        assertTrue("Master length should expand backward to ~1250 m, got ${merged.masterLengthMetres}", merged.masterLengthMetres in 1_190.0..1_310.0)
        assertTrue("Merged start chainage should shift below 100+000", merged.mergedStartChainageMetres < 99_850L)
        // Still single ordered polyline from south (-250m) to north (+1000m)
        for (i in 1 until merged.masterCentrelinePoints.size) {
            assertTrue(merged.masterCentrelinePoints[i].latitude >= merged.masterCentrelinePoints[i - 1].latitude - 1e-6)
        }
    }

    @Test
    fun `restart in middle of existing alignment detects MID_ALIGNMENT and reconciles single line`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0, startCh = 100_000L)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(500.0, eastOffsetM = 3.0),
            currentAccuracyM = 4.0f,
            travelHeadingDeg = 0f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.INCREASING,
            candidateTracks = listOf(parent)
        )
        assertEquals(DynamicJointStatus.JOINT_FOUND, detection.status)
        assertEquals(JointConnectionMode.MID_ALIGNMENT, detection.mode)

        val childSession = makeSession("child-mid", startCh = 100_500L)
        val childPts = buildPoints(childSession.id, 500.0, 750.0, stepM = 20.0, eastOffsetM = 3.0, accuracyM = 2.0f, startChainageM = 100_500L)
        val merged = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(childSession, childPts, detection)
        assertTrue(merged.mergedSuccessfully)
        assertTrue(merged.overlapPointCount > 0)
        // Length stays ~1000 m with zero duplication
        assertTrue("Expected ~1000 m master length, got ${merged.masterLengthMetres}", merged.masterLengthMetres in 960.0..1_040.0)
    }

    @Test
    fun `parallel carriageway over 18m lateral offset is rejected for review`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0, eastOffsetM = 0.0)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(500.0, eastOffsetM = 28.0), // opposite/parallel carriageway 28 m away
            currentAccuracyM = 4.0f,
            travelHeadingDeg = 0f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.INCREASING,
            candidateTracks = listOf(parent)
        )
        assertEquals(DynamicJointStatus.PENDING_REVIEW, detection.status)
        assertEquals(JointConnectionMode.SEPARATE_PENDING, detection.mode)
        assertTrue(detection.requiresUserReview)
        assertTrue(detection.reason.contains("parallel", ignoreCase = true))
    }

    @Test
    fun `poor GPS accuracy beyond threshold blocks automatic joint connection`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 1_000.0)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(1_010.0),
            currentAccuracyM = 28.0f, // > 20 m joint accuracy limit
            travelHeadingDeg = 0f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.INCREASING,
            candidateTracks = listOf(parent)
        )
        assertEquals(DynamicJointStatus.PENDING_REVIEW, detection.status)
        assertEquals(JointConnectionMode.SEPARATE_PENDING, detection.mode)
        assertTrue(detection.requiresUserReview)
        assertTrue(detection.reason.contains("accuracy", ignoreCase = true))
    }

    @Test
    fun `accuracy-weighted overlap reconciliation pulls master toward higher-accuracy observation`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 400.0, eastOffsetM = 0.0, accuracyM = 10.0f)
        val highAccPts = buildPoints("child-hi", 100.0, 300.0, stepM = 20.0, eastOffsetM = 6.0, accuracyM = 2.0f, startChainageM = 100_100L)
        val childSession = makeSession("child-hi", startCh = 100_100L)
        val detection = SmartDynamicSurveyJointEngine.detectBestJoint(
            lockedProjectId = "proj-nh44",
            lockedRouteId = "route-nh44",
            currentPoint = northPt(100.0, eastOffsetM = 6.0),
            currentAccuracyM = 2.0f,
            travelHeadingDeg = 0f,
            hasReliableHeading = true,
            surveyDirection = SurveyDirection.INCREASING,
            candidateTracks = listOf(parent)
        )
        assertTrue(detection.candidate != null)
        val merged = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(childSession, highAccPts, detection)
        assertTrue(merged.mergedSuccessfully)
        // Check a point at ~200m north: should be shifted east > 3.5 m because 2m accuracy outweighs 10m accuracy
        val midParentPt = northPt(200.0, eastOffsetM = 0.0)
        val nearestMerged = merged.masterCentrelinePoints.minByOrNull { abs(it.latitude - midParentPt.latitude) }!!
        val eastShift = GeoUtils.distanceMetres(midParentPt, nearestMerged)
        assertTrue("Higher-accuracy overlap should pull master > 3.5m east (was $eastShift m)", eastShift > 3.5)
    }

    @Test
    fun `kmz export logs locked project, disabled calibration, joint metadata, and exactly one centreline`() {
        val parent = makeParentTrack(startDistM = 0.0, endDistM = 600.0, startCh = 144_000L)
        val childSession = makeSession(
            id = "child-exp",
            projectId = "proj-nh44",
            projectName = "NH-44 Hyd",
            routeId = "route-nh44",
            kmzFileName = "NH44_Master.kmz",
            startCh = 144_620L,
            origRef = 144_620L
        ).copy(
            parentSurveyId = parent.session.id,
            jointStatus = DynamicJointStatus.CONNECTED.name,
            jointConnectionMode = JointConnectionMode.FORWARD_END.name,
            jointMetadataJson = DynamicJointMetadata(
                parentSessionId = parent.session.id,
                childSessionId = "child-exp",
                lockedProjectId = "proj-nh44",
                connectionMode = JointConnectionMode.FORWARD_END,
                jointStatus = DynamicJointStatus.CONNECTED,
                overlapPointCount = 4,
                reconciliationNotes = "Forward Continuation • 4 overlap pts"
            ).toJsonString()
        )
        val childPts = buildPoints("child-exp", 620.0, 900.0, stepM = 20.0, startChainageM = 144_620L)
        val masterLine = (parent.centrelinePoints + childPts.map { GeoPoint(it.latitude, it.longitude, it.altitude) })
        // Even if a stray calibration point is passed, Survey Mode 200m labels use emptyList() & original reference
        val calibrations = listOf(
            SurveyCalibrationPoint(
                sessionId = "child-exp",
                measuredDistanceMetres = 0.0,
                originalChainageMetres = 144_620L,
                knownChainageMetres = 149_999L,
                driftMetres = 5_379.0,
                latitude = northPt(620.0).latitude,
                longitude = northPt(620.0).longitude
            )
        )

        val kml = KmzSurveyExporter.buildKmlString(
            session = childSession,
            points = childPts,
            markers = emptyList(),
            calibrations = calibrations,
            overrideMasterCentreline = masterLine
        )

        assertTrue(kml.contains("Project ID: proj-nh44"))
        assertTrue(kml.contains("Source KMZ/KML: NH44_Master.kmz"))
        assertTrue(kml.contains("Original Chainage Reference: 144+620"))
        assertTrue(kml.contains("Survey Mode Calibration: DISABLED"))
        assertTrue(kml.contains("Dynamic Joint Status: CONNECTED (FORWARD_END)"))
        assertTrue(kml.contains("Connected Parent Survey ID: parent-1"))
        assertTrue(kml.contains("Joint Overlap Reconciled Points: 4"))

        // Verify EXACTLY ONE Highway Centreline Alignment LineString Placemark
        val clOccurrences = Regex("<name>Highway Centreline Alignment</name>").findAll(kml).count()
        assertEquals(1, clOccurrences)
        // Must NOT emit calibration-shifted 149+xxx labels inside Centreline Chainage (200m)
        val labelsFolderMatch = Regex(
            "<name>Centreline Chainage \\(200m\\)</name>([\\s\\S]*?)</Folder>"
        ).find(kml)
        assertNotNull("Expected Centreline Chainage (200m) folder", labelsFolderMatch)
        val labelsSection = labelsFolderMatch!!.groupValues[1]
        assertTrue("Expected original-ref 144+ chainage label", labelsSection.contains("144+"))
        assertFalse("Must NOT shift 200m centreline labels by calibration", labelsSection.contains("149+"))
    }

    @Test
    fun `dynamic joint metadata JSON round-trips cleanly`() {
        val original = DynamicJointMetadata(
            parentSessionId = "p-123",
            childSessionId = "c-456",
            lockedProjectId = "proj-nh44",
            connectionMode = JointConnectionMode.BACKWARD_END,
            jointStatus = DynamicJointStatus.CONNECTED,
            anchorLatitude = 17.4123,
            anchorLongitude = 78.4567,
            distanceToAnchorMetres = 12.4,
            headingDeltaDeg = 176.5,
            overlapPointCount = 9,
            mergedStartChainageMetres = 100_000L,
            mergedEndChainageMetres = 101_200L,
            masterVertexCount = 64,
            reconciliationNotes = "Backward resurvey merged",
            requiresUserReview = false
        )
        val decoded = DynamicJointMetadata.fromJsonString(original.toJsonString())
        assertNotNull(decoded)
        assertEquals(original.parentSessionId, decoded!!.parentSessionId)
        assertEquals(original.childSessionId, decoded.childSessionId)
        assertEquals(original.lockedProjectId, decoded.lockedProjectId)
        assertEquals(original.connectionMode, decoded.connectionMode)
        assertEquals(original.jointStatus, decoded.jointStatus)
        assertEquals(original.overlapPointCount, decoded.overlapPointCount)
        assertEquals(original.mergedStartChainageMetres, decoded.mergedStartChainageMetres)
        assertEquals(original.mergedEndChainageMetres, decoded.mergedEndChainageMetres)
        assertEquals(original.masterVertexCount, decoded.masterVertexCount)
    }
}
