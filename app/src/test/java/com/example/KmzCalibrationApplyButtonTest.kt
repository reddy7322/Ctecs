package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.PreferencesManager
import com.example.data.RouteEntity
import com.example.geo.KmzCalibrationEngine
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.location.LocationTracker
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.navigation.CtecsNavigationTelemetryHub
import com.example.ui.MainViewModel
import com.example.ui.dialogs.KmzCalibrationDialogContent
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzCalibrationApplyButtonTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var application: Application

    private val baseLat = 17.4000
    private val baseLng = 78.4000

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        application = context as Application
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val prefs = PreferencesManager(context)
        runBlocking {
            prefs.saveAllKmzCalibrations(emptyMap())
        }
        PreferencesManager.clearMemoryCacheForProcessRestart()
    }

    private fun pointForMetres(startMetres: Long, targetMetres: Long): GeoPoint {
        val metersPerDegLat = 111_320.0
        val lat = baseLat + (targetMetres - startMetres) / metersPerDegLat
        return GeoPoint(lat, baseLng)
    }

    private fun buildRoute(
        routeId: String = "route-apply-test",
        alignmentId: String = "align-lhs",
        alignmentName: String = "LHS Mainline",
        startMetres: Long = 140_000L,
        endMetres: Long = 150_000L
    ): RouteData {
        val pts = listOf(
            pointForMetres(startMetres, startMetres),
            pointForMetres(startMetres, endMetres)
        )
        val markers = (startMetres..endMetres step 1000L).map { m ->
            RouteMarker(
                id = "${routeId}_$m",
                label = Chainage(m).format(),
                chainage = Chainage(m),
                point = pointForMetres(startMetres, m)
            )
        }
        val alignment = RouteAlignment(
            id = alignmentId,
            name = alignmentName,
            points = pts,
            direction = "INCREASING",
            carriagewayType = "LHS"
        )
        return RouteData(
            id = routeId,
            name = "NH-44 Apply Test",
            fileName = "nh44_apply.kml",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds(
                minLat = pts.minOf { it.latitude },
                maxLat = pts.maxOf { it.latitude },
                minLng = pts.minOf { it.longitude },
                maxLng = pts.maxOf { it.longitude }
            ),
            startChainage = Chainage(startMetres),
            endChainage = Chainage(endMetres),
            selectedAlignmentId = alignmentId
        )
    }

    private suspend fun seedRouteInDbAndPrefs(routeId: String = "route-apply-test"): RouteData {
        val startM = 140_000L
        val endM = 150_000L
        val kmlFile = File(context.filesDir, "$routeId.kml")
        val placemarks = (startM..endM step 1000L).joinToString("\n") { m ->
            val p = pointForMetres(startM, m)
            val km = m / 1000L
            """
            <Placemark>
              <name>$km+000</name>
              <Point><coordinates>${p.longitude},${p.latitude},0</coordinates></Point>
            </Placemark>
            """.trimIndent()
        }
        val pStart = pointForMetres(startM, startM)
        val pEnd = pointForMetres(startM, endM)
        kmlFile.writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>NH-44 Apply Test</name>
                <Placemark>
                  <name>LHS Mainline</name>
                  <LineString><coordinates>${pStart.longitude},${pStart.latitude},0 ${pEnd.longitude},${pEnd.latitude},0</coordinates></LineString>
                </Placemark>
                $placemarks
              </Document>
            </kml>
            """.trimIndent()
        )
        val db = AppDatabase.getDatabase(context)
        db.routeDao().insertRoute(
            RouteEntity(
                id = routeId,
                name = "NH-44 Apply Test",
                fileName = "$routeId.kml",
                markerCount = 11,
                startChainageMetres = startM,
                endChainageMetres = endM,
                minLat = pStart.latitude,
                maxLat = pEnd.latitude,
                minLng = pStart.longitude,
                maxLng = pEnd.longitude,
                importedAt = System.currentTimeMillis(),
                isActive = true,
                localFilePath = kmlFile.absolutePath
            )
        )
        val prefs = PreferencesManager(context)
        prefs.setActiveRouteId(routeId)
        return buildRoute(routeId = routeId)
    }

    private fun pushFreshGps(tracker: LocationTracker, point: GeoPoint, fixTimeMs: Long = 1_700_300_000_000L) {
        val field = LocationTracker::class.java.getDeclaredField("_locationState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(tracker) as kotlinx.coroutines.flow.MutableStateFlow<LocationState>
        stateFlow.value = LocationState(
            point = point,
            accuracy = 3.0f,
            speed = 0.0f,
            bearing = 0.0f,
            altitude = 500.0,
            lastFixTime = fixTimeMs,
            status = LocationStatus.READY
        )
    }

    @Test
    fun `applyManualKmzCalibrationAndAwait persists, refreshes live match and telemetry, and survives restart`() = runBlocking {
        seedRouteInDbAndPrefs("route-apply-vm")
        val vm1 = MainViewModel(application)
        vm1.routeRepository.loadRouteById("route-apply-vm")
        delay(80)
        val route = vm1.activeRouteData.value
        assertNotNull("Active route must be loaded", route)
        val alignId = route!!.alignments.firstOrNull()?.id

        val gpsAt144800 = pointForMetres(140_000L, 144_800L)
        pushFreshGps(vm1.locationTracker, gpsAt144800)
        delay(80)

        val result = vm1.applyManualKmzCalibrationAndAwait(
            manualReferenceInput = "144+825",
            originalKmzMetresOverride = 144_800L,
            gpsPointOverride = gpsAt144800,
            alignmentIdOverride = alignId
        )

        assertTrue("Expected Success but got $result", result is MainViewModel.KmzCalibrationApplyResult.Success)
        val success = result as MainViewModel.KmzCalibrationApplyResult.Success
        assertEquals("✓ Chainage Calibration Applied Successfully", success.title)
        assertTrue(success.details.contains("144+825"))
        assertTrue(success.details.contains("+25 m"))
        assertTrue(success.alignmentName.isNotBlank())
        assertEquals(25L, vm1.activeKmzCalibration.value?.offsetMetres)
        assertEquals(144_825L, vm1.liveMatchResult.value.chainage?.metres)
        assertEquals(ChainageSource.CUSTOM_CORRECTION, vm1.liveMatchResult.value.source)
        assertEquals(
            144_825L,
            CtecsNavigationTelemetryHub.matchResult.value.chainage?.metres
        )

        // Simulate app restart and verify persistence + route scoping
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val freshPrefs = PreferencesManager(context)
        val restored = freshPrefs.getInitialKmzCalibrations()
        assertEquals(1, restored.size)
        val savedCal = restored.values.first()
        assertEquals("route-apply-vm", savedCal.routeId)
        assertEquals(25L, savedCal.offsetMetres)

        val unrelatedEval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(144_800L),
            distanceAlongAlignmentMetres = 4_800.0,
            routeData = buildRoute(routeId = "other-route", alignmentId = "other-align"),
            calibrations = restored
        )
        assertEquals(0L, unrelatedEval.appliedOffsetMetres)
        assertEquals(144_800L, unrelatedEval.outputChainage.metres)
    }

    @Test
    fun `applyManualKmzCalibrationAndAwait rejects invalid input, missing alignment, bad range, and duplicates without mutating state`() = runBlocking {
        seedRouteInDbAndPrefs("route-apply-errors")
        val vm = MainViewModel(application)
        vm.routeRepository.loadRouteById("route-apply-errors")
        delay(80)
        val gpsAt144800 = pointForMetres(140_000L, 144_800L)
        pushFreshGps(vm.locationTracker, gpsAt144800)
        delay(80)

        val invalidRef = vm.applyManualKmzCalibrationAndAwait(
            manualReferenceInput = "invalid-text",
            originalKmzMetresOverride = 144_800L,
            gpsPointOverride = gpsAt144800
        )
        assertTrue(invalidRef is MainViewModel.KmzCalibrationApplyResult.Failure)

        val missingAlign = vm.applyManualKmzCalibrationAndAwait(
            manualReferenceInput = "144+825",
            originalKmzMetresOverride = 144_800L,
            gpsPointOverride = gpsAt144800,
            alignmentIdOverride = "non-existent-alignment-id"
        )
        assertTrue(missingAlign is MainViewModel.KmzCalibrationApplyResult.Failure)
        assertTrue(
            (missingAlign as MainViewModel.KmzCalibrationApplyResult.Failure).reason
                .contains("alignment", ignoreCase = true)
        )

        val badRange = vm.applyManualKmzCalibrationAndAwait(
            manualReferenceInput = "144+825",
            originalKmzMetresOverride = 144_800L,
            gpsPointOverride = gpsAt144800,
            startChainageMetresOverride = 145_000L,
            endChainageMetresOverride = 146_000L
        )
        assertTrue(badRange is MainViewModel.KmzCalibrationApplyResult.Failure)

        assertTrue("No calibration should be saved after failed validations", vm.kmzCalibrationsMap.value.isEmpty())

        // Apply once cleanly, then reject exact duplicate
        val first = vm.applyManualKmzCalibrationAndAwait(
            manualReferenceInput = "144+825",
            originalKmzMetresOverride = 144_800L,
            gpsPointOverride = gpsAt144800
        )
        assertTrue(first is MainViewModel.KmzCalibrationApplyResult.Success)

        val dup = vm.applyManualKmzCalibrationAndAwait(
            manualReferenceInput = "144+825",
            originalKmzMetresOverride = 144_800L,
            gpsPointOverride = gpsAt144800
        )
        assertTrue(dup is MainViewModel.KmzCalibrationApplyResult.Failure)
        assertTrue(
            (dup as MainViewModel.KmzCalibrationApplyResult.Failure).reason
                .contains("Duplicate", ignoreCase = true)
        )
    }

    @Test
    fun `dialog Apply button shows loading, blocks duplicate taps, stays open on failure, then closes before success feedback`() {
        val route = buildRoute()
        val gpsPt = pointForMetres(140_000L, 144_800L)
        val match = ChainageMatchResult(
            chainage = Chainage(144_800L),
            rawUncorrectedChainage = Chainage(144_800L),
            projectedPoint = gpsPt,
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            detectedSide = "LHS",
            source = ChainageSource.KMZ,
            matchedAlignmentId = "align-lhs",
            matchedAlignmentName = "LHS Mainline",
            distanceAlongAlignmentMetres = 4_800.0
        )

        var deferred = CompletableDeferred<MainViewModel.KmzCalibrationApplyResult>()
        var callCount = 0
        val events = mutableListOf<String>()
        var successPayload: MainViewModel.KmzCalibrationApplyResult.Success? = null

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                KmzCalibrationDialogContent(
                    matchResult = match,
                    activeRoute = route,
                    currentGpsPoint = gpsPt,
                    currentGpsAccuracy = 3.0f,
                    activeCalibration = null,
                    onApplyCalibration = { _, _, _, _ -> },
                    onApplyCalibrationWithResult = { _, _, _, _, _, _, _, _, _, _, _, _, _ ->
                        callCount++
                        deferred.await()
                    },
                    onCalibrationAppliedSuccess = { result ->
                        events.add("success_toast")
                        successPayload = result
                    },
                    onResetCalibration = {},
                    onDismiss = {
                        events.add("dismiss")
                    }
                )
            }
        }

        // Enter verified reference chainage
        composeTestRule.onNodeWithTag("calibration_manual_reference_input")
            .performScrollTo()
            .performTextReplacement("144+825")
        composeTestRule.waitForIdle()

        // Tap Apply -> loading state disables button and prevents duplicate saves
        composeTestRule.onNodeWithTag("calibration_apply_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, callCount)
        composeTestRule.onNodeWithTag("calibration_apply_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("calibration_apply_button").assertTextContains("Applying...", substring = true)

        // Complete with Failure -> popup stays open, entered value preserved, error shown, Apply re-enabled
        deferred.complete(MainViewModel.KmzCalibrationApplyResult.Failure("Failed to save calibration: disk full."))
        composeTestRule.waitForIdle()

        assertTrue("Popup must NOT dismiss on failure", events.isEmpty())
        composeTestRule.onNodeWithTag("calibration_apply_error_text")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("disk full", substring = true)
        composeTestRule.onNodeWithTag("calibration_manual_reference_input")
            .assertTextContains("144+825", substring = true)
        composeTestRule.onNodeWithTag("calibration_apply_button").assertIsEnabled()

        // Retry with Success -> popup closes FIRST, then success feedback emitted with details
        val cal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = route.alignments.first(),
            originalKmzMetres = 144_800L,
            manualReferenceMetres = 144_825L,
            anchorDistanceAlongMetres = 4_800.0
        )
        deferred = CompletableDeferred()
        composeTestRule.onNodeWithTag("calibration_apply_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(2, callCount)

        deferred.complete(
            MainViewModel.KmzCalibrationApplyResult.Success(
                calibration = cal,
                referenceChainage = "144+825",
                correctedChainage = "144+825",
                offsetText = "+25 m",
                alignmentName = "LHS Mainline",
                details = "Reference: 144+825 • Corrected: 144+825 • Offset: +25 m • LHS Mainline"
            )
        )
        composeTestRule.waitForIdle()

        assertEquals(listOf("dismiss", "success_toast"), events)
        assertNotNull(successPayload)
        assertEquals("✓ Chainage Calibration Applied Successfully", successPayload?.title)
        assertFalse(successPayload?.details.isNullOrBlank())
    }
}
