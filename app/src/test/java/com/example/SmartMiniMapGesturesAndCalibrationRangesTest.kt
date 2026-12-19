package com.example

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.CalibrationVerificationStatus
import com.example.model.CenterlineOffsetZone
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.DirectionControlMode
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.MiniMapOrientationMode
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartCalibrationNavSummary
import com.example.model.SmartDirectionPreferences
import com.example.navigation.SmartDirectionManager
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.map.HomeMiniMapCalibrationEngine
import com.example.ui.map.HomeMiniMapCalibrationStatus
import com.example.ui.map.KmzCentrelineMiniMapEngine
import com.example.ui.map.MiniMapViewportMath
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartMiniMapGesturesAndCalibrationRangesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildHighwayRoute(kmCount: Int = 20): RouteData {
        val pts = (0..kmCount).map { km ->
            GeoPoint(latitude = 28.5000 + km * 0.009, longitude = 77.2000 + km * 0.0012)
        }
        val markers = (0..kmCount).map { km ->
            val chM = 100_000L + km * 1_000L
            RouteMarker("m-$km", Chainage(chM).format(), Chainage(chM), pts[km])
        }
        val align = RouteAlignment(
            id = "align_main",
            name = "Primary NH Alignment",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = "route_smart_minimap_test",
            name = "NH-9 Corridor",
            fileName = "NH9_Main.kmz",
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage(100_000L),
            endChainage = Chainage(100_000L + kmCount * 1_000L),
            selectedAlignmentId = align.id
        )
    }

    private fun makeVerifiedCal(
        id: String,
        code: String,
        route: RouteData,
        refMetres: Long,
        origMetres: Long,
        anchorDistAlongM: Double,
        status: CalibrationVerificationStatus = CalibrationVerificationStatus.VERIFIED,
        enabled: Boolean = true
    ): KmzManualCalibration = KmzManualCalibration(
        id = id,
        calibrationCode = code,
        routeId = route.id,
        routeFileName = route.fileName,
        alignmentId = "align_main",
        alignmentName = "Primary NH Alignment",
        originalKmzMetres = origMetres,
        manualReferenceMetres = refMetres,
        anchorDistanceAlongMetres = anchorDistAlongM,
        gpsAccuracyAtCalibrationMetres = 3.0f,
        signedLateralOffsetMetres = (refMetres - origMetres).toDouble(),
        centerlineOffsetZone = CenterlineOffsetZone.ON_LINE,
        coverageRadiusMetres = 2_500.0,
        coverageBeforeMetres = 2_500.0,
        coverageAfterMetres = 2_500.0,
        isEnabled = enabled,
        verificationStatus = status
    )

    private fun parseCanvasSemantics(): String {
        return composeRule.onNodeWithTag("home_kmz_centreline_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .first()
    }

    private fun parseCenterLatLng(desc: String): Pair<Double, Double> {
        val m = Regex("""center=(-?\d+\.\d+),(-?\d+\.\d+)""").find(desc)
        assertNotNull("Missing center in semantics: $desc", m)
        return m!!.groupValues[1].toDouble() to m.groupValues[2].toDouble()
    }

    private fun parseZoom(desc: String): Float {
        val m = Regex("""zoom=(\d+\.\d+)""").find(desc)
        assertNotNull("Missing zoom in semantics: $desc", m)
        return m!!.groupValues[1].toFloat()
    }

    // =========================================================================
    // Scenario 1: Map displays zero LHS/RHS/AUTO labels or controls while engine detects direction
    // =========================================================================
    @Test
    fun scenario01_mapHidesLhsRhsControls_whileUnderlyingDirectionDetectionContinues() {
        val route = buildHighwayRoute()
        val gps = route.alignments.first().points[5]

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 4f,
                    bearing = 10f,
                    showSideSelector = true,
                    selectedSideMode = "AUTO",
                    resolvedAutoSide = "RHS",
                    sideLabel = "RHS",
                    animationsEnabled = false,
                    modifier = Modifier.size(340.dp, 210.dp)
                )
            }
        }

        composeRule.onNodeWithTag("home_side_selector_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("home_side_selector_lhs").assertDoesNotExist()
        composeRule.onNodeWithTag("home_side_selector_rhs").assertDoesNotExist()
        composeRule.onNodeWithTag("home_side_selector_auto").assertDoesNotExist()
        composeRule.onNodeWithText("LHS", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("RHS", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("AUTO", substring = true).assertDoesNotExist()

        // Compass text is clean ("DIR" or "N"), never "DIR·RHS"
        composeRule.onNodeWithTag("home_minimap_compass_toggle").assertIsDisplayed()
        composeRule.onNodeWithText("DIR").assertIsDisplayed()

        // Underlying central direction detection remains completely operational
        val mgr = SmartDirectionManager()
        val state = mgr.evaluate(
            locationState = LocationState(
                point = gps,
                accuracy = 4f,
                bearing = 10f,
                speed = 8f,
                status = LocationStatus.READY,
                lastFixTime = 1000L
            ),
            matchResult = ChainageMatcher.match(gps, 4f, bearing = 10f, routeData = route),
            routeData = route,
            preferences = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO),
            nowMs = 1000L
        )
        assertNotNull(state)
    }

    // =========================================================================
    // Scenario 2 & 3: Google Maps-style Single-Finger H/V/Diagonal Pan + Held During GPS Updates + Recenter
    // =========================================================================
    @Test
    fun scenario02And03_singleFingerDragMovesFreely_holdsPositionOnGpsUpdate_andRecenterRestoresTracking() {
        val route = buildHighwayRoute()
        var currentGps by mutableStateOf(route.alignments.first().points[6])

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = currentGps,
                    gpsAccuracy = 4f,
                    bearing = 0f,
                    orientationMode = MiniMapOrientationMode.NORTH_UP,
                    animationsEnabled = false,
                    modifier = Modifier.size(340.dp, 220.dp)
                )
            }
        }

        val (startLat, startLng) = parseCenterLatLng(parseCanvasSemantics())

        // Drag diagonally (left + down) with single finger
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            swipe(
                start = center,
                end = Offset(centerX - 110f, centerY + 80f),
                durationMillis = 120L
            )
        }
        composeRule.waitForIdle()

        val afterPanDesc = parseCanvasSemantics()
        val (pannedLat, pannedLng) = parseCenterLatLng(afterPanDesc)
        assertTrue("Expected tracking=false after manual drag: $afterPanDesc", afterPanDesc.contains("tracking=false"))
        assertTrue("Latitude must shift on vertical drag ($startLat -> $pannedLat)", kotlin.math.abs(pannedLat - startLat) > 0.0001)
        assertTrue("Longitude must shift on horizontal drag ($startLng -> $pannedLng)", kotlin.math.abs(pannedLng - startLng) > 0.0001)
        composeRule.onNodeWithTag("home_minimap_recenter_button").assertIsDisplayed()

        // Subsequent live GPS update must NOT snap camera back while user is browsing
        currentGps = route.alignments.first().points[8]
        composeRule.waitForIdle()
        val descAfterGpsMove = parseCanvasSemantics()
        val (latAfterGpsMove, lngAfterGpsMove) = parseCenterLatLng(descAfterGpsMove)
        assertTrue(descAfterGpsMove.contains("tracking=false"))
        assertEquals(pannedLat, latAfterGpsMove, 0.00002)
        assertEquals(pannedLng, lngAfterGpsMove, 0.00002)

        // Tap Recenter button -> smoothly returns to current live GPS and hides button
        composeRule.onNodeWithTag("home_minimap_recenter_button").performClick()
        composeRule.waitForIdle()
        val recDesc = parseCanvasSemantics()
        val (recLat, recLng) = parseCenterLatLng(recDesc)
        assertTrue(recDesc.contains("tracking=true"))
        assertEquals(currentGps.latitude, recLat, 0.0002)
        assertEquals(currentGps.longitude, recLng, 0.0002)
        composeRule.onNodeWithTag("home_minimap_recenter_button").assertDoesNotExist()
    }

    // =========================================================================
    // Scenario 4 & 5: Two-Finger Pinch Zoom + Recenter + Layer Switch + Offline Fallback Attribution
    // =========================================================================
    @Test
    fun scenario04And05_pinchZoomAfterPanPlusOsmSatelliteSwitchPreserveAlignment() {
        val route = buildHighwayRoute()
        val gps = route.alignments.first().points[5]
        var layer by mutableStateOf("standard")

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    mapType = layer,
                    onToggleMapLayer = { layer = it },
                    animationsEnabled = false,
                    modifier = Modifier.size(340.dp, 210.dp)
                )
            }
        }

        val zoom0 = parseZoom(parseCanvasSemantics())
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            swipeRight()
            pinch(
                start0 = Offset(centerX - 30f, centerY),
                end0 = Offset(centerX - 110f, centerY),
                start1 = Offset(centerX + 30f, centerY),
                end1 = Offset(centerX + 110f, centerY)
            )
        }
        composeRule.waitForIdle()

        val zoomedDesc = parseCanvasSemantics()
        assertTrue("Expected zoom increase after pinch out", parseZoom(zoomedDesc) > zoom0 + 0.15f)
        composeRule.onNodeWithTag("home_minimap_recenter_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(parseCanvasSemantics().contains("tracking=true"))

        // Switch OSM <-> Satellite cleanly
        composeRule.onNodeWithTag("home_minimap_layer_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("satellite", layer)
        assertTrue(parseCanvasSemantics().contains("layer=satellite"))
        composeRule.onNodeWithTag("home_minimap_attribution").assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 7, 8, 9, 10, 11: Multiple Verified Calibration Ranges, Glowing Active vs Inactive,
    //                           Overlapping Ranges, Boundary Transition & Unverified Rejection
    // =========================================================================
    @Test
    fun scenario07To11_multipleVerifiedRangesAndActiveTransitionAndUnverifiedFiltering() {
        val route = buildHighwayRoute(kmCount = 22)
        val cal1 = makeVerifiedCal("c1", "CAL-01", route, 105_000L, 105_040L, 5_000.0)
        val cal2 = makeVerifiedCal("c2", "CAL-02", route, 109_000L, 108_980L, 9_000.0) // Overlaps cal1 at 6.5..7.5 km
        val calUnverified = makeVerifiedCal(
            "c_unv",
            "CAL-UNV",
            route,
            115_000L,
            115_010L,
            15_000.0,
            status = CalibrationVerificationStatus.UNVERIFIED
        )
        val calDisabled = makeVerifiedCal(
            "c_dis",
            "CAL-DIS",
            route,
            118_000L,
            118_010L,
            18_000.0,
            enabled = false
        )
        val allCals = listOf(cal1, cal2, calUnverified, calDisabled)

        var currentGps by mutableStateOf(route.alignments.first().points[5]) // Inside CAL-01 (5 km)
        var activeCalState by mutableStateOf<KmzManualCalibration?>(cal1)
        var summaryState by mutableStateOf(
            SmartCalibrationNavSummary(
                isSmartCalibrationActive = true,
                activeCalibration = cal1,
                allRouteCalibrations = allCals,
                distanceFromActiveAnchorMetres = 0.0,
                remainingCoverageMetres = 2_500.0,
                coverageProgressFraction = 0.5f,
                currentChainageFormatted = "105+000"
            )
        )
        var matchState by mutableStateOf(
            ChainageMatchResult(
                chainage = Chainage(105_000L),
                rawUncorrectedChainage = Chainage(105_040L),
                confidence = MatchConfidence.HIGH,
                source = ChainageSource.CUSTOM_CORRECTION,
                matchedAlignmentId = "align_main",
                distanceAlongAlignmentMetres = 5_000.0,
                distanceFromCalibrationAnchorMetres = 0.0
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = currentGps,
                    gpsAccuracy = 3.5f,
                    bearing = 0f,
                    calibrations = allCals,
                    matchResult = matchState,
                    activeCalibration = activeCalState,
                    smartCalibrationSummary = summaryState,
                    animationsEnabled = false,
                    modifier = Modifier.size(340.dp, 220.dp)
                )
            }
        }

        val initialDesc = parseCanvasSemantics()
        assertTrue("Only 2 verified+enabled calibrations must be plotted: $initialDesc", initialDesc.contains("verifiedCalCount=2"))
        assertTrue("CAL-01 must be active: $initialDesc", initialDesc.contains("activeCal=CAL-01"))
        composeRule.onNodeWithTag("home_minimap_calibration_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_calibration_info").assertIsDisplayed()

        // Move GPS smoothly into CAL-02 range (9 km)
        currentGps = route.alignments.first().points[9]
        activeCalState = cal2
        summaryState = SmartCalibrationNavSummary(
            isSmartCalibrationActive = true,
            activeCalibration = cal2,
            allRouteCalibrations = allCals,
            distanceFromActiveAnchorMetres = 120.0,
            remainingCoverageMetres = 2_380.0,
            coverageProgressFraction = 0.52f,
            currentChainageFormatted = "109+000"
        )
        matchState = matchState.copy(
            chainage = Chainage(109_000L),
            preciseChainageMillimetres = 109_000L * Chainage.MILLIMETRES_PER_METRE,
            distanceAlongAlignmentMetres = 9_000.0,
            distanceFromCalibrationAnchorMetres = 120.0
        )
        composeRule.waitForIdle()

        val transitionedDesc = parseCanvasSemantics()
        assertTrue("Active range must automatically transition to CAL-02: $transitionedDesc", transitionedDesc.contains("activeCal=CAL-02"))
        composeRule.onNodeWithTag("home_minimap_calibration_info").assertIsDisplayed()

        // Toggle CAL overlay off & back on -> visual-only toggle works without changing calibration state
        composeRule.onNodeWithTag("home_minimap_calibration_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(parseCanvasSemantics().contains("calVisible=false"))
        composeRule.onNodeWithTag("home_minimap_calibration_info").assertDoesNotExist()

        composeRule.onNodeWithTag("home_minimap_calibration_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(parseCanvasSemantics().contains("calVisible=true"))
        composeRule.onNodeWithTag("home_minimap_calibration_info").assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 12 & 13: Zero Side-Effect on Chainage Engine & Large KMZ Smooth Performance
    // =========================================================================
    @Test
    fun scenario12And13_gesturesNeverMutateCentralChainage_andLargeKmzBuildsFast() {
        // Large 5,000-point KMZ alignment + 12 calibrations
        val pts = (0 until 5_000).map { idx ->
            GeoPoint(28.0 + idx * 0.00018, 77.0 + kotlin.math.sin(idx * 0.01) * 0.002)
        }
        val align = RouteAlignment("big_align", "Big Highway", pts, direction = "INCREASING")
        val bigRoute = RouteData(
            id = "big_route",
            name = "Big Route",
            fileName = "big.kmz",
            markers = emptyList(),
            alignments = listOf(align),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage(0L),
            endChainage = Chainage(100_000L),
            selectedAlignmentId = align.id
        )
        val manyCals = (1..12).map { k ->
            makeVerifiedCal("cal_$k", "CAL-%02d".format(k), bigRoute, k * 7_000L, k * 7_000L, k * 7_000.0)
        }

        val startTime = System.nanoTime()
        val model = KmzCentrelineMiniMapEngine.buildModel(bigRoute)
        val rangeGeoms = HomeMiniMapCalibrationEngine.buildRangeGeometries(bigRoute, manyCals)
        val elapsedMs = (System.nanoTime() - startTime) / 1_000_000L

        assertTrue(model.hasCentreline)
        assertEquals(12, rangeGeoms.size)
        assertTrue("Expected fast precomputation on 5,000 points + 12 ranges (took ${elapsedMs}ms)", elapsedMs < 2500L)

        // Verify GPS chainage calculation before & after map drag is identical
        val gps = pts[2500]
        val matchBefore = ChainageMatcher.match(gps, 4f, bearing = 0f, routeData = bigRoute)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                HomeKmzCentrelineMiniMap(
                    routeData = bigRoute,
                    location = gps,
                    gpsAccuracy = 4f,
                    bearing = 0f,
                    calibrations = manyCals,
                    matchResult = matchBefore,
                    animationsEnabled = false,
                    modifier = Modifier.size(340.dp, 210.dp)
                )
            }
        }
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            swipeUp()
            swipeLeft()
            pinch(
                start0 = Offset(centerX - 25f, centerY),
                end0 = Offset(centerX - 85f, centerY),
                start1 = Offset(centerX + 25f, centerY),
                end1 = Offset(centerX + 85f, centerY)
            )
        }
        composeRule.waitForIdle()

        val matchAfter = ChainageMatcher.match(gps, 4f, bearing = 0f, routeData = bigRoute)
        assertEquals(matchBefore.effectivePreciseMillimetres, matchAfter.effectivePreciseMillimetres)
        assertEquals(matchBefore.chainage?.metres, matchAfter.chainage?.metres)
    }
}
