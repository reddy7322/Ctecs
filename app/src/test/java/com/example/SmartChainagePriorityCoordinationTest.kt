package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.PreferencesManager
import com.example.data.RouteEntity
import com.example.geo.ChainageMatcher
import com.example.geo.ChainageProgressionTracker
import com.example.geo.KmzCalibrationEngine
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzCalibrationRecordStatus
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.MatchConfidence
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.navigation.ChainageNavigationResolver
import com.example.navigation.CtecsNavigationTelemetryHub
import com.example.navigation.DestinationResolutionStatus
import com.example.ui.MainViewModel
import com.example.ui.dialogs.SmartCalibrationChainageListSection
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartChainagePriorityCoordinationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var application: Application
    private lateinit var context: Context
    private lateinit var preferencesManager: PreferencesManager

    private val degPerMetre = 1.0 / 111_132.0
    private val baseLat = 29.500000
    private val baseLng = 77.700000

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        context = application
        preferencesManager = PreferencesManager(context)
        ChainageMatcher.clearCache()
        runBlocking {
            preferencesManager.resetAllSettings()
            delay(40)
        }
        PreferencesManager.clearMemoryCacheForProcessRestart()
        CtecsNavigationTelemetryHub.ensureInitialized(context, forceReload = true)
    }

    @After
    fun tearDown() {
        ChainageMatcher.clearCache()
        runBlocking {
            preferencesManager.resetAllSettings()
            delay(40)
        }
        PreferencesManager.clearMemoryCacheForProcessRestart()
    }

    private fun buildRoute(
        id: String = "route-smart-coord",
        startMetres: Long = 188_000L,
        endMetres: Long = 198_000L,
        fileName: String = "NH58_SmartCoord.kmz"
    ): RouteData {
        val spanKm = (abs(endMetres - startMetres) / 1000L).toInt()
        val points = (0..spanKm).map { km ->
            GeoPoint(baseLat + (km * 1000.0) * degPerMetre, baseLng, 250.0)
        }
        val markers = (0..spanKm).map { km ->
            val ch = Chainage(startMetres + km * 1000L)
            RouteMarker("m-$id-$km", ch.format(), ch, points[km])
        }
        val align = RouteAlignment(
            id = "align-main-$id",
            name = "Main Carriageway",
            points = points,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = id,
            name = "NH-58 Smart Coordination",
            fileName = fileName,
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds.fromPoints(points),
            startChainage = Chainage(startMetres),
            endChainage = Chainage(endMetres),
            selectedAlignmentId = align.id
        )
    }

    private fun pointAt(startMetres: Long, chainageMetres: Long): GeoPoint {
        val distM = (chainageMetres - startMetres).toDouble()
        return GeoPoint(baseLat + distM * degPerMetre, baseLng, 250.0)
    }

    private suspend fun seedKmlRoute(routeId: String, fileName: String, startKm: Int, endKm: Int): RouteData {
        val file = File(context.filesDir, fileName)
        val coords = (startKm..endKm).joinToString(" ") { km ->
            val lat = baseLat + ((km - startKm) * 1000.0) * degPerMetre
            "$baseLng,$lat,250"
        }
        val placemarks = (startKm..endKm).joinToString("\n") { km ->
            val lat = baseLat + ((km - startKm) * 1000.0) * degPerMetre
            "<Placemark><name>$km+000</name><Point><coordinates>$baseLng,$lat,250</coordinates></Point></Placemark>"
        }
        file.writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>$routeId</name>
                <Placemark>
                  <name>Mainline Alignment</name>
                  <LineString><coordinates>$coords</coordinates></LineString>
                </Placemark>
                $placemarks
              </Document>
            </kml>
            """.trimIndent()
        )
        val parsed = com.example.parser.KmzParser.parse(file, file.name).copy(id = routeId)
        val db = AppDatabase.getDatabase(context)
        db.routeDao().insertRoute(
            RouteEntity(
                id = routeId,
                name = parsed.name,
                fileName = parsed.fileName,
                markerCount = parsed.markers.size,
                startChainageMetres = parsed.startChainage?.metres ?: 0L,
                endChainageMetres = parsed.endChainage?.metres ?: 0L,
                minLat = parsed.bounds.minLat,
                maxLat = parsed.bounds.maxLat,
                minLng = parsed.bounds.minLng,
                maxLng = parsed.bounds.maxLng,
                localFilePath = file.absolutePath
            )
        )
        return parsed
    }

    @Test
    fun `priority 1 calibrated always beats priority 2 kmz within range and kmz never fabricates offsets outside`() {
        val route = buildRoute()
        val align = route.alignments.first()

        // Validated calibration at 190+000 (dist=2,000m) -> 190+120 (+120 m, covers [0..4,000])
        val verifiedCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 190_000L,
            manualReferenceMetres = 190_120L,
            anchorDistanceAlongMetres = 2_000.0,
            isPrimary = true,
            projectId = "PRJ-1",
            isValidated = true
        )
        // Unvalidated draft must NEVER apply
        val unvalidatedDraft = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 195_000L,
            manualReferenceMetres = 195_999L,
            anchorDistanceAlongMetres = 7_000.0,
            isPrimary = false,
            projectId = "PRJ-1",
            isValidated = false,
            idOverride = "cal-unvalidated"
        )
        val calMap = linkedMapOf(
            KmzCalibrationEngine.recordStorageKey(verifiedCal) to verifiedCal,
            KmzCalibrationEngine.recordStorageKey(unvalidatedDraft) to unvalidatedDraft
        )

        // Priority 1 inside verifiedCal [0..4,000]
        val insideVerified = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(191_400L),
            distanceAlongAlignmentMetres = 3_400.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            activeProjectId = "PRJ-1"
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, insideVerified.status)
        assertEquals(191_520L, insideVerified.outputChainage.metres)
        assertEquals(120L, insideVerified.appliedOffsetMetres)

        // Priority 2 at 195+000 (dist=7,000m): unvalidated calibration ignored, original KMZ returned untouched
        val fallbackKmz = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(195_000L),
            distanceAlongAlignmentMetres = 7_000.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            activeProjectId = "PRJ-1"
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, fallbackKmz.status)
        assertEquals(0L, fallbackKmz.appliedOffsetMetres)
        assertEquals(195_000L, fallbackKmz.outputChainage.metres)
    }

    @Test
    fun `newly saved calibration wins its coverage zone while preserving disjoint zones and edit history in MainViewModel`(): Unit = runBlocking {
        seedKmlRoute("route-zones", "nh58_zones.kml", startKm = 188, endKm = 198)
        preferencesManager.setActiveRouteId("route-zones")
        PreferencesManager.awaitPendingWrites()

        val vm = MainViewModel(application)
        vm.routeRepository.loadRouteById("route-zones")
        delay(80)

        // 1. Save Zone A calibration at 190+000 -> 190+100 (+100 m, covers 188+000..192+000)
        var zoneASaved = false
        vm.applyManualKmzCalibration(
            manualReferenceInput = "190+100",
            originalKmzMetresOverride = 190_000L,
            gpsPointOverride = pointAt(188_000L, 190_000L)
        ) { ok, _ -> zoneASaved = ok }
        delay(80)
        assertTrue(zoneASaved)

        // 2. Save disjoint Zone B calibration at 196+000 -> 196+250 (+250 m, covers 194+000..198+000)
        var zoneBSaved = false
        vm.applyManualKmzCalibration(
            manualReferenceInput = "196+250",
            originalKmzMetresOverride = 196_000L,
            gpsPointOverride = pointAt(188_000L, 196_000L)
        ) { ok, _ -> zoneBSaved = ok }
        delay(80)
        assertTrue(zoneBSaved)

        val savedList = vm.routeKmzCalibrationsList.value
        assertEquals(2, savedList.size)
        val zoneACal = savedList.first { it.originalKmzMetres == 190_000L }
        val zoneBCal = savedList.first { it.originalKmzMetres == 196_000L }
        // Disjoint Zone A retained its primary status rather than being destroyed when Zone B was created!
        assertTrue("Disjoint Zone A should retain isPrimary=true", zoneACal.isPrimary)
        assertTrue("Newly saved Zone B should have isPrimary=true", zoneBCal.isPrimary)

        val route = vm.activeRouteData.value!!
        val map = savedList.associateBy { KmzCalibrationEngine.recordStorageKey(it) }

        // Evaluate inside Zone A -> +100 m (NOT blocked by newer Zone B)
        val evalZoneA = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(190_500L),
            distanceAlongAlignmentMetres = 2_500.0,
            routeData = route,
            calibrations = map,
            primaryCalibrationId = vm.primaryKmzCalibrationId.value
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, evalZoneA.status)
        assertEquals(190_600L, evalZoneA.outputChainage.metres)
        assertEquals(zoneACal.id, evalZoneA.calibration?.id)

        // Evaluate inside Zone B -> +250 m
        val evalZoneB = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(196_100L),
            distanceAlongAlignmentMetres = 8_100.0,
            routeData = route,
            calibrations = map,
            primaryCalibrationId = vm.primaryKmzCalibrationId.value
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, evalZoneB.status)
        assertEquals(196_350L, evalZoneB.outputChainage.metres)
        assertEquals(zoneBCal.id, evalZoneB.calibration?.id)

        // Evaluate in uncovered gap 193+000 -> reverts cleanly to original KMZ (0 m offset)
        val evalGap = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(193_000L),
            distanceAlongAlignmentMetres = 5_000.0,
            routeData = route,
            calibrations = map,
            primaryCalibrationId = vm.primaryKmzCalibrationId.value
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, evalGap.status)
        assertEquals(193_000L, evalGap.outputChainage.metres)
        assertEquals(0L, evalGap.appliedOffsetMetres)

        // 3. Re-calibrate at same Zone A anchor (within 25m) -> updates in-place with editHistory preserved & NO offset stacking
        var zoneAEdited = false
        vm.applyManualKmzCalibration(
            manualReferenceInput = "190+175",
            originalKmzMetresOverride = 190_005L,
            gpsPointOverride = pointAt(188_000L, 190_005L)
        ) { ok, _ -> zoneAEdited = ok }
        delay(80)
        assertTrue(zoneAEdited)

        val updatedList = vm.routeKmzCalibrationsList.value
        assertEquals(2, updatedList.size)
        val updatedZoneA = updatedList.first { abs(it.originalKmzMetres - 190_000L) <= 25L }
        assertEquals(170L, updatedZoneA.offsetMetres)
        assertEquals(1, updatedZoneA.editHistory.size)
        assertEquals(100L, updatedZoneA.editHistory.first().previousOffsetMetres)
        Unit
    }

    @Test
    fun `project isolation filters unrelated project calibrations and prevents cross project leakage on switch`(): Unit = runBlocking {
        val routeA = seedKmlRoute("route-proj-a", "proj_a.kml", startKm = 100, endKm = 110)
        val routeB = seedKmlRoute("route-proj-b", "proj_b.kml", startKm = 200, endKm = 210)
        val alignA = routeA.alignments.first()

        // Engine-level project scoping guard even if records share a route ID
        val calProjA = KmzCalibrationEngine.createCalibration(
            routeData = routeA,
            alignment = alignA,
            originalKmzMetres = 102_000L,
            manualReferenceMetres = 102_080L,
            anchorDistanceAlongMetres = 2_000.0,
            projectId = "PRJ-ALPHA",
            isPrimary = true,
            idOverride = "cal-proj-a"
        )
        val mixedMap = mapOf(KmzCalibrationEngine.recordStorageKey(calProjA) to calProjA)

        // Evaluated under PRJ-BETA -> calProjA must NOT leak into PRJ-BETA
        val betaEval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(102_000L),
            distanceAlongAlignmentMetres = 2_000.0,
            routeData = routeA,
            calibrations = mixedMap,
            matchedAlignmentId = alignA.id,
            activeProjectId = "PRJ-BETA"
        )
        assertEquals(KmzCalibrationCoverageStatus.NOT_CALIBRATED, betaEval.status)
        assertEquals(102_000L, betaEval.outputChainage.metres)

        // End-to-end ManagedProject switch via MainViewModel
        val vm = MainViewModel(application)
        vm.centralizedProjectRepository.restoreSnapshot(emptyList())
        val pAlpha = vm.centralizedProjectRepository.createProject(
            ManagedProject(
                id = "PRJ-ALPHA",
                projectCode = "NH-A",
                name = "Corridor Alpha",
                associatedRouteIds = listOf(routeA.id),
                primaryRouteId = routeA.id,
                calibrations = mixedMap,
                primaryCalibrationActive = true,
                primaryCalibrationId = calProjA.id
            ),
            activateImmediately = true
        )
        val pBeta = vm.centralizedProjectRepository.createProject(
            ManagedProject(
                id = "PRJ-BETA",
                projectCode = "NH-B",
                name = "Corridor Beta",
                associatedRouteIds = listOf(routeB.id),
                primaryRouteId = routeB.id,
                calibrations = emptyMap(),
                primaryCalibrationActive = true,
                primaryCalibrationId = null
            ),
            activateImmediately = false
        )

        vm.activateManagedProject(pAlpha.id)
        delay(120)
        assertEquals("PRJ-ALPHA", vm.activeManagedProject.value?.id)
        assertEquals(1, vm.routeKmzCalibrationsList.value.size)
        assertEquals(80L, vm.routeKmzCalibrationsList.value.first().offsetMetres)

        vm.activateManagedProject(pBeta.id)
        delay(120)
        assertEquals("PRJ-BETA", vm.activeManagedProject.value?.id)
        assertTrue("Switching to PRJ-BETA must isolate calibrations with zero leakage", vm.routeKmzCalibrationsList.value.isEmpty())
        assertTrue(CtecsNavigationTelemetryHub.kmzCalibrations.value.isEmpty())
        Unit
    }

    @Test
    fun `irreconcilable overlapping active calibrations flag CONFLICT_REQUIRES_VALIDATION and resolve cleanly via setPrimaryKmzCalibration`() {
        val route = buildRoute()
        val align = route.alignments.first()

        // Two overlapping primary calibrations within 200 m of each other with divergent offsets (+50 m vs -90 m)
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 191_000L,
            manualReferenceMetres = 191_050L,
            anchorDistanceAlongMetres = 3_000.0,
            isPrimary = true,
            idOverride = "cal-conflict-1",
            nowMs = 10_000L
        )
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 191_200L,
            manualReferenceMetres = 191_110L,
            anchorDistanceAlongMetres = 3_200.0,
            isPrimary = true,
            idOverride = "cal-conflict-2",
            nowMs = 20_000L
        )
        val conflictMap = linkedMapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )

        // Must detect conflict instead of guessing or stacking offsets (+50 + -90 = -40)
        val eval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(191_100L),
            distanceAlongAlignmentMetres = 3_100.0,
            routeData = route,
            calibrations = conflictMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            primaryCalibrationId = null
        )
        assertEquals(KmzCalibrationCoverageStatus.CONFLICT_REQUIRES_VALIDATION, eval.status)
        assertEquals(0L, eval.appliedOffsetMetres)
        assertEquals(191_100L, eval.outputChainage.metres)
        assertEquals(2, eval.conflictingCalibrationIds.size)
        assertTrue(eval.conflictingCalibrationIds.containsAll(listOf("cal-conflict-1", "cal-conflict-2")))

        // Record-level status reports CONFLICT for both conflicting records
        val recStatus1 = KmzCalibrationEngine.evaluateRecordStatus(
            calibration = cal1,
            routeData = route,
            activeAlignmentId = align.id,
            currentDistanceAlongMetres = 3_100.0,
            activeCalibrationId = eval.calibration?.id,
            conflictingCalibrationIds = eval.conflictingCalibrationIds.toSet()
        )
        assertEquals(KmzCalibrationRecordStatus.CONFLICT, recStatus1)

        // Resolving conflict by explicitly designating primaryCalibrationId = "cal-conflict-2" applies -90 m cleanly
        val resolved = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(191_100L),
            distanceAlongAlignmentMetres = 3_100.0,
            routeData = route,
            calibrations = conflictMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            primaryCalibrationId = "cal-conflict-2"
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, resolved.status)
        assertEquals(-90L, resolved.appliedOffsetMetres)
        assertEquals(191_010L, resolved.outputChainage.metres)
        assertTrue(resolved.conflictingCalibrationIds.isEmpty())
    }

    @Test
    fun `progression tracker prevents boundary micro jitter oscillations while snapping cleanly on real boundary crossings and gps recovery`() {
        val route = buildRoute()
        val align = route.alignments.first()
        val cached = ChainageMatcher.getOrCreateCachedGeometry(align, route.markers)
        val cal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 190_000L,
            manualReferenceMetres = 190_060L,
            anchorDistanceAlongMetres = 2_000.0
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal)
        val tracker = ChainageProgressionTracker()

        val t0 = 1_700_500_000_000L
        // 1. Inside exact +2,000.0 m boundary (anchor=2,000m + 2,000m = 4,000m -> 192+000 raw -> 192+060 calibrated)
        val ptAt2000 = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, 4_000.0)
        val mAt2000 = ChainageMatcher.match(ptAt2000, 3.0f, routeData = route, fixTimeMs = t0)
        val cAt2000 = KmzCalibrationEngine.applyCalibrationToMatchResult(mAt2000, route, calMap)
        val tracked0 = tracker.processResult(cAt2000, route.id, nowMs = t0 + 100L)
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name, tracked0.calibrationValidationStatus)
        assertEquals(192_060L, tracked0.chainage?.metres)

        // 2. Micro-jitter +1.2 m across 2,000 m edge (dist=4,001.2 m) must NOT flap to KMZ and back
        val ptJitterOut = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, 4_001.2)
        val mJitterOut = ChainageMatcher.match(ptJitterOut, 3.0f, routeData = route, previousResult = tracked0, fixTimeMs = t0 + 1_000L)
        val cJitterOut = KmzCalibrationEngine.applyCalibrationToMatchResult(mJitterOut, route, calMap)
        val trackedJitter = tracker.processResult(cJitterOut, route.id, nowMs = t0 + 1_100L)
        assertEquals(
            "Tiny 1.2m GPS jitter across 2000m edge must be stabilized instead of oscillating",
            ChainageSource.CUSTOM_CORRECTION,
            trackedJitter.source
        )
        assertEquals(192_060L, trackedJitter.chainage?.metres)

        // 3. Real forward crossing (+12 m beyond edge -> dist=4,012 m) MUST snap cleanly to KMZ (192+012)
        val ptRealOut = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, 4_012.0)
        val mRealOut = ChainageMatcher.match(ptRealOut, 3.0f, routeData = route, previousResult = trackedJitter, fixTimeMs = t0 + 2_000L)
        val cRealOut = KmzCalibrationEngine.applyCalibrationToMatchResult(mRealOut, route, calMap)
        val trackedRealOut = tracker.processResult(cRealOut, route.id, nowMs = t0 + 2_100L)
        assertEquals(ChainageSource.KMZ, trackedRealOut.source)
        assertEquals(192_012L, trackedRealOut.chainage?.metres)

        // 4. Reverse re-entry to +1,988 m (dist=3,988 m) snaps cleanly back to calibrated 192+048
        val ptReEnter = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, 3_988.0)
        val mReEnter = ChainageMatcher.match(ptReEnter, 3.0f, routeData = route, previousResult = trackedRealOut, fixTimeMs = t0 + 3_000L)
        val cReEnter = KmzCalibrationEngine.applyCalibrationToMatchResult(mReEnter, route, calMap)
        val trackedReEnter = tracker.processResult(cReEnter, route.id, nowMs = t0 + 3_100L)
        assertEquals(ChainageSource.CUSTOM_CORRECTION, trackedReEnter.source)
        assertEquals(192_048L, trackedReEnter.chainage?.metres)

        // 5. GPS loss / poor accuracy (75 m) retains 192+048 cleanly, then good GPS recovery restores tracking
        val mPoor = ChainageMatcher.match(ptReEnter, 75.0f, routeData = route, previousResult = trackedReEnter, fixTimeMs = t0 + 4_000L)
        val cPoor = KmzCalibrationEngine.applyCalibrationToMatchResult(mPoor, route, calMap)
        val trackedPoor = tracker.processResult(cPoor, route.id, nowMs = t0 + 4_100L)
        assertTrue(trackedPoor.isUncertain)
        assertEquals(192_048L, trackedPoor.chainage?.metres)

        val ptRecovered = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, 3_960.0)
        val mRecovered = ChainageMatcher.match(ptRecovered, 3.0f, routeData = route, previousResult = trackedPoor, fixTimeMs = t0 + 5_000L)
        val cRecovered = KmzCalibrationEngine.applyCalibrationToMatchResult(mRecovered, route, calMap)
        val trackedRecovered = tracker.processResult(cRecovered, route.id, nowMs = t0 + 5_100L)
        assertFalse(trackedRecovered.isUncertain)
        assertEquals(192_020L, trackedRecovered.chainage?.metres)
    }

    @Test
    fun `navigation resolver coordinates multi zone calibrations and ui displays conflict resolution actions cleanly`() {
        val route = buildRoute(startMetres = 188_000L, endMetres = 198_000L)
        val align = route.alignments.first()

        // Zone A (primary in 0..4km): +100 m; Zone B (disjoint in 6..10km): +250 m
        val calA = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 190_000L,
            manualReferenceMetres = 190_100L,
            anchorDistanceAlongMetres = 2_000.0,
            isPrimary = true,
            idOverride = "nav-cal-a"
        )
        val calB = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 196_000L,
            manualReferenceMetres = 196_250L,
            anchorDistanceAlongMetres = 8_000.0,
            isPrimary = false,
            idOverride = "nav-cal-b"
        )
        val liveMatchInA = ChainageMatchResult(
            chainage = Chainage(190_100L),
            rawUncorrectedChainage = Chainage(190_000L),
            distanceAlongAlignmentMetres = 2_000.0,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.CUSTOM_CORRECTION
        )

        // Navigating from Zone A to destination in Zone B (196+750 calibrated = 196+500 raw -> dist 8,500m)
        val navCalc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "196+750",
            matchResult = liveMatchInA,
            activeRoute = route,
            activeCalibration = calA,
            projectRoadSide = RoadSide.RHS,
            calibrations = listOf(calA, calB),
            isCalibrationActive = true,
            primaryCalibrationId = calA.id
        )
        assertTrue(navCalc.isLocationResolved)
        assertNotNull(navCalc.destinationPoint)
        assertEquals(DestinationResolutionStatus.RESOLVED_INTERPOLATED, navCalc.resolutionStatus)
        assertEquals(8_500.0, navCalc.destinationAlignmentDistanceMetres ?: -1.0, 2.0)

        // UI verification: CentralChainageDisplay shows CONFLICT status + SmartCalibrationChainageListSection triggers Resolve click
        var resolvedId: String? = null
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                androidx.compose.foundation.layout.Column {
                    CentralChainageDisplay(
                        chainageText = "191+100",
                        detectedSide = "RHS",
                        confidence = MatchConfidence.HIGH,
                        offsetMetres = 1.2,
                        hasActiveRoute = true,
                        source = ChainageSource.KMZ,
                        calibrationValidationStatus = KmzCalibrationCoverageStatus.CONFLICT_REQUIRES_VALIDATION.name,
                        cardBgColor = androidx.compose.ui.graphics.Color.White,
                        cardBorderColor = androidx.compose.ui.graphics.Color.LightGray,
                        mainTextColor = androidx.compose.ui.graphics.Color.Black,
                        subTextColor = androidx.compose.ui.graphics.Color.Gray
                    )
                    SmartCalibrationChainageListSection(
                        calibrations = listOf(calA, calB),
                        activeRoute = route,
                        activeAlignmentId = align.id,
                        currentDistanceAlongMetres = 2_000.0,
                        activeCalibrationId = calA.id,
                        isCalibrationActive = true,
                        primaryCalibrationId = calA.id,
                        conflictingCalibrationIds = setOf(calB.id),
                        onSetPrimaryClick = { resolvedId = it },
                        onEditClick = {},
                        onDeleteClick = {}
                    )
                }
            }
        }

        composeRule.onNodeWithText("Resolve Conflict").assertIsDisplayed()
        composeRule.onNodeWithTag("calibration_item_status_${calB.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("calibration_item_set_primary_${calB.id}").performClick()
        assertEquals(calB.id, resolvedId)
    }
}
