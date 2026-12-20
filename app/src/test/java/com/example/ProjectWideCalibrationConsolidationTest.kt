package com.example

import com.example.geo.KmzCalibrationEngine
import com.example.geo.ProjectCalibrationConsolidator
import com.example.model.AlignmentDiagnostics
import com.example.model.CalibrationSourceOrigin
import com.example.model.Chainage
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.ProjectCalibrationSnapshot
import com.example.model.ProjectCalibrationStatus
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ProjectWideCalibrationConsolidationTest {

    private fun buildCorridorRoute(
        id: String,
        fileName: String,
        name: String,
        alignmentId: String,
        alignmentName: String,
        carriagewayType: String = "MAIN",
        baseLat: Double = 19.0760,
        baseLng: Double = 72.8777,
        startKm: Int = 100,
        endKm: Int = 110,
        embeddedCalibrations: List<KmzManualCalibration> = emptyList(),
        chainageEquations: List<String> = emptyList()
    ): RouteData {
        val points = (0..(endKm - startKm)).map { step ->
            GeoPoint(baseLat, baseLng + step * 0.009)
        }
        val markers = (0..(endKm - startKm)).map { step ->
            val chM = (startKm + step) * 1000L
            RouteMarker(
                id = "${id}_m_$chM",
                label = "${startKm + step}+000",
                chainage = Chainage(chM),
                point = points[step]
            )
        }
        val alignment = RouteAlignment(
            id = alignmentId,
            name = alignmentName,
            points = points,
            direction = "INCREASING",
            carriagewayType = carriagewayType
        )
        return RouteData(
            id = id,
            name = name,
            fileName = fileName,
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds(
                minLat = points.minOf { it.latitude },
                maxLat = points.maxOf { it.latitude },
                minLng = points.minOf { it.longitude },
                maxLng = points.maxOf { it.longitude }
            ),
            startChainage = markers.first().chainage,
            endChainage = markers.last().chainage,
            diagnostics = AlignmentDiagnostics(
                totalMarkersCount = markers.size,
                chainageEquations = chainageEquations
            ),
            embeddedCalibrations = embeddedCalibrations
        )
    }

    private fun buildEmbeddedCal(
        route: RouteData,
        origKm: Long,
        refMetresOffset: Long,
        projectId: String = "PRJ-MH",
        laneOrDirection: String = "",
        updatedAtMs: Long = 1000L
    ): KmzManualCalibration {
        val origM = origKm * 1000L
        return KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = route.activeAlignment,
            originalKmzMetres = origM,
            manualReferenceMetres = origM + refMetresOffset,
            nowMs = updatedAtMs,
            projectId = projectId,
            laneOrDirection = laneOrDirection,
            sourceOrigin = CalibrationSourceOrigin.KML_KMZ_EMBEDDED,
            appendedToKmlKmz = true
        )
    }

    @Test
    fun allThreeProjectFilesContributeRegardlessOfPrimarySelection() {
        val base1 = buildCorridorRoute(
            id = "r_primary",
            fileName = "MH_Primary.kmz",
            name = "MH Primary",
            alignmentId = "a_primary",
            alignmentName = "MH Primary Alignment"
        )
        val cal1 = buildEmbeddedCal(base1, origKm = 102, refMetresOffset = 25L, projectId = "MH")
        val route1 = base1.copy(embeddedCalibrations = listOf(cal1))

        val base2 = buildCorridorRoute(
            id = "r_centre",
            fileName = "CTECS_Centreline.kmz",
            name = "CTECS Centreline",
            alignmentId = "a_centre",
            alignmentName = "CTECS Centreline",
            chainageEquations = listOf("Eq 104+000 = 104+050")
        )
        val cal2 = buildEmbeddedCal(base2, origKm = 105, refMetresOffset = -18L, projectId = "MH")
        val route2 = base2.copy(embeddedCalibrations = listOf(cal2))

        val base3 = buildCorridorRoute(
            id = "r_extra",
            fileName = "MH_Additional.kml",
            name = "MH Additional",
            alignmentId = "a_extra",
            alignmentName = "MH Additional LHS",
            carriagewayType = "LHS"
        )
        val cal3 = buildEmbeddedCal(base3, origKm = 108, refMetresOffset = 40L, projectId = "MH", laneOrDirection = "LHS")
        val route3 = base3.copy(embeddedCalibrations = listOf(cal3))

        val project = ManagedProject(
            id = "PRJ-MH",
            projectCode = "MH",
            name = "MH",
            associatedRouteIds = listOf(route1.id, route2.id, route3.id),
            primaryRouteId = route1.id
        )

        val snapPrimary1 = ProjectCalibrationConsolidator.consolidate(
            project = project,
            attachedRoutes = listOf(route1, route2, route3)
        )
        assertEquals(ProjectCalibrationStatus.ACTIVE, snapPrimary1.status)
        assertEquals(3, snapPrimary1.fileCount)
        assertEquals(3, snapPrimary1.totalValidCalibrationCount)
        assertEquals(0, snapPrimary1.duplicateCount)
        assertEquals(0, snapPrimary1.conflicts.size)
        assertTrue(snapPrimary1.totalEquationCount >= 1)
        assertEquals("3 Files • 3 Calibrations", snapPrimary1.summaryLine)
        assertEquals(
            setOf("MH_Primary.kmz", "CTECS_Centreline.kmz", "MH_Additional.kml"),
            snapPrimary1.consolidatedCalibrations.values.map { it.routeFileName }.toSet()
        )

        // Switching primary to file 2 preserves all 3 contributions
        val snapPrimary2 = ProjectCalibrationConsolidator.consolidate(
            project = project.copy(primaryRouteId = route2.id),
            attachedRoutes = listOf(route1, route2, route3)
        )
        assertEquals(3, snapPrimary2.fileCount)
        assertEquals(3, snapPrimary2.totalValidCalibrationCount)
        assertEquals(ProjectCalibrationStatus.ACTIVE, snapPrimary2.status)
    }

    @Test
    fun duplicatesAreDeduplicatedAndConflictsAreBlockedWithoutOverwriting() {
        val base1 = buildCorridorRoute(
            id = "r1",
            fileName = "File1.kmz",
            name = "File 1",
            alignmentId = "a1",
            alignmentName = "NH Main"
        )
        val cal1Dup = buildEmbeddedCal(base1, origKm = 102, refMetresOffset = 30L, projectId = "PRJ-MH", updatedAtMs = 100L)
        val cal1Conflict = buildEmbeddedCal(base1, origKm = 106, refMetresOffset = 20L, projectId = "PRJ-MH", updatedAtMs = 100L)
        val route1 = base1.copy(embeddedCalibrations = listOf(cal1Dup, cal1Conflict))

        val base2 = buildCorridorRoute(
            id = "r2",
            fileName = "File2.kmz",
            name = "File 2",
            alignmentId = "a2",
            alignmentName = "NH Main"
        )
        val cal2Dup = buildEmbeddedCal(base2, origKm = 102, refMetresOffset = 31L, projectId = "PRJ-MH", updatedAtMs = 200L)
        val cal2Conflict = buildEmbeddedCal(base2, origKm = 106, refMetresOffset = 75L, projectId = "PRJ-MH", updatedAtMs = 200L)
        val route2 = base2.copy(embeddedCalibrations = listOf(cal2Dup, cal2Conflict))

        val project = ManagedProject(
            id = "PRJ-MH",
            projectCode = "MH",
            name = "MH",
            associatedRouteIds = listOf(route1.id, route2.id),
            primaryRouteId = route1.id
        )

        val snap = ProjectCalibrationConsolidator.consolidate(
            project = project,
            attachedRoutes = listOf(route1, route2)
        )

        assertEquals(ProjectCalibrationStatus.CONFLICT, snap.status)
        assertEquals(1, snap.duplicateCount)
        assertEquals(1, snap.totalValidCalibrationCount) // Only 102+000 non-conflicting record
        assertEquals(1, snap.conflicts.size)
        val conflict = snap.conflicts.first()
        assertEquals(106_000L, conflict.chainageMetres)
        assertEquals(2, conflict.records.size)
        assertEquals(
            setOf("File1.kmz", "File2.kmz"),
            conflict.records.map { it.sourceFileName }.toSet()
        )

        val runtimeMap = snap.toRuntimeCalibrationMap()
        assertEquals(1, runtimeMap.size)
        assertEquals(102_000L, runtimeMap.values.first().originalKmzMetres)
    }

    @Test
    fun oppositeCarriagewayParallelReferencesDoNotConflict() {
        val baseLhs = buildCorridorRoute(
            id = "r_lhs",
            fileName = "MH_LHS.kmz",
            name = "MH LHS",
            alignmentId = "a_lhs",
            alignmentName = "LHS",
            carriagewayType = "LHS"
        )
        val calLhs = buildEmbeddedCal(baseLhs, origKm = 104, refMetresOffset = 15L, projectId = "PRJ-MH", laneOrDirection = "LHS")
        val routeLhs = baseLhs.copy(embeddedCalibrations = listOf(calLhs))

        val baseRhs = buildCorridorRoute(
            id = "r_rhs",
            fileName = "MH_RHS.kmz",
            name = "MH RHS",
            alignmentId = "a_rhs",
            alignmentName = "RHS",
            carriagewayType = "RHS"
        )
        val calRhs = buildEmbeddedCal(baseRhs, origKm = 104, refMetresOffset = 65L, projectId = "PRJ-MH", laneOrDirection = "RHS")
        val routeRhs = baseRhs.copy(embeddedCalibrations = listOf(calRhs))

        val project = ManagedProject(
            id = "PRJ-MH",
            name = "MH",
            associatedRouteIds = listOf(routeLhs.id, routeRhs.id),
            primaryRouteId = routeLhs.id
        )

        val snap = ProjectCalibrationConsolidator.consolidate(project, listOf(routeLhs, routeRhs))
        assertEquals(ProjectCalibrationStatus.ACTIVE, snap.status)
        assertEquals(2, snap.totalValidCalibrationCount)
        assertTrue(snap.conflicts.isEmpty())
    }

    @Test
    fun strictProjectIsolationAndCrossFileMatchingWorkCorrectly() {
        val primaryRoute = buildCorridorRoute(
            id = "r_mh_1",
            fileName = "MH_Primary.kmz",
            name = "MH Primary",
            alignmentId = "a_mh_1",
            alignmentName = "MH Main"
        )
        val centreBase = buildCorridorRoute(
            id = "r_mh_cl",
            fileName = "CTECS_Centreline.kmz",
            name = "CTECS Centreline",
            alignmentId = "a_mh_cl",
            alignmentName = "CTECS Centreline"
        )
        val centreCal = buildEmbeddedCal(centreBase, origKm = 105, refMetresOffset = 50L, projectId = "PRJ-MH")
        val centreRoute = centreBase.copy(embeddedCalibrations = listOf(centreCal))

        // Foreign route from a different project — must be ignored
        val otherBase = buildCorridorRoute(
            id = "r_other",
            fileName = "Other_Project.kmz",
            name = "Other",
            alignmentId = "a_other",
            alignmentName = "Other Align",
            baseLat = 28.6139,
            baseLng = 77.2090
        )
        val otherCal = buildEmbeddedCal(otherBase, origKm = 105, refMetresOffset = 200L, projectId = "PRJ-OTHER")
        val otherRoute = otherBase.copy(embeddedCalibrations = listOf(otherCal))

        val project = ManagedProject(
            id = "PRJ-MH",
            name = "MH",
            associatedRouteIds = listOf(primaryRoute.id, centreRoute.id),
            primaryRouteId = primaryRoute.id
        )

        val snap = ProjectCalibrationConsolidator.consolidate(
            project = project,
            attachedRoutes = listOf(primaryRoute, centreRoute, otherRoute)
        )
        assertEquals(2, snap.fileCount)
        assertEquals(1, snap.totalValidCalibrationCount)
        assertEquals("CTECS_Centreline.kmz", snap.consolidatedCalibrations.values.first().routeFileName)

        // Verify cross-file centreline calibration applies on primary alignment within same project
        val eval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(105_000L),
            distanceAlongAlignmentMetres = 5_000.0,
            routeData = primaryRoute,
            calibrations = snap.toRuntimeCalibrationMap(),
            activeProjectId = "PRJ-MH"
        )
        assertTrue(eval.isCalibratedOutputActive)
        assertEquals(105_050L, eval.outputChainage.metres)

        // Verify another project NEVER inherits PRJ-MH's calibration
        val evalOtherProject = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(105_000L),
            distanceAlongAlignmentMetres = 5_000.0,
            routeData = primaryRoute,
            calibrations = snap.toRuntimeCalibrationMap(),
            activeProjectId = "PRJ-OTHER"
        )
        assertFalse(evalOtherProject.isCalibratedOutputActive)
        assertEquals(105_000L, evalOtherProject.outputChainage.metres)

        // Verify distant unrelated geometry NEVER inherits calibration even in same project
        val evalDistantRoute = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(105_000L),
            distanceAlongAlignmentMetres = 5_000.0,
            routeData = otherRoute.copy(embeddedCalibrations = emptyList()),
            calibrations = snap.toRuntimeCalibrationMap(),
            activeProjectId = "PRJ-MH"
        )
        assertFalse(evalDistantRoute.isCalibratedOutputActive)
    }

    @Test
    fun persistedSnapshotRoundTripsCleanlyAndDropsRemovedFiles() {
        val base1 = buildCorridorRoute(
            id = "r1",
            fileName = "Primary.kmz",
            name = "Primary",
            alignmentId = "a1",
            alignmentName = "Main"
        )
        val route1 = base1.copy(embeddedCalibrations = listOf(buildEmbeddedCal(base1, 102, 20L, "PRJ-MH")))
        val base2 = buildCorridorRoute(
            id = "r2",
            fileName = "Secondary.kmz",
            name = "Secondary",
            alignmentId = "a2",
            alignmentName = "Main"
        )
        val route2 = base2.copy(embeddedCalibrations = listOf(buildEmbeddedCal(base2, 108, -10L, "PRJ-MH")))

        val project = ManagedProject(
            id = "PRJ-MH",
            name = "MH",
            associatedRouteIds = listOf(route1.id, route2.id),
            primaryRouteId = route1.id
        )
        val snap = ProjectCalibrationConsolidator.consolidate(project, listOf(route1, route2))
        val withSnap = project.copy(
            calibrations = snap.consolidatedCalibrations,
            projectCalibration = snap
        )

        val restored = ManagedProject.fromJson(JSONObject(withSnap.toJson().toString()))
        assertNotNull(restored)
        assertNotNull(restored!!.projectCalibration)
        assertEquals(2, restored.projectCalibration!!.fileCount)
        assertEquals(2, restored.projectCalibration!!.totalValidCalibrationCount)
        assertEquals(ProjectCalibrationStatus.ACTIVE, restored.projectCalibration!!.status)
        assertTrue(restored.projectCalibration!!.consolidatedCalibrations.values.all { it.isFromProjectConsolidation })

        // Removing route2 automatically drops route2's calibration on recalibration
        val afterDelete = restored.copy(associatedRouteIds = listOf(route1.id))
        val snapAfterDelete = ProjectCalibrationConsolidator.consolidate(
            project = afterDelete,
            attachedRoutes = listOf(route1, route2),
            existingCalibrations = afterDelete.calibrations
        )
        assertEquals(1, snapAfterDelete.fileCount)
        assertEquals(1, snapAfterDelete.totalValidCalibrationCount)
        assertEquals("Primary.kmz", snapAfterDelete.consolidatedCalibrations.values.first().routeFileName)
    }
}
