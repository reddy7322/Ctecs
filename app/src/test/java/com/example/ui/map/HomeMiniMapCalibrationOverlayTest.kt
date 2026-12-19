package com.example.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import com.example.geo.GeoUtils
import com.example.geo.KmzCalibrationEngine
import com.example.model.CenterlineOffsetZone
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.HomeScreensaverSettings
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.ParallelCenterlineOffset
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartCalibrationNavSummary
import com.example.ui.home.ExpandedHomeCalibrationMapDialog
import com.example.ui.home.InteractiveSmartMap
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomeMiniMapCalibrationOverlayTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun buildHighwayRoute(): RouteData {
        // ~20 km straight north-south highway (~1 km per 0.009 deg latitude)
        val pts = (0..20).map { km ->
            GeoPoint(latitude = 29.4000 + km * 0.009, longitude = 77.7000)
        }
        val markers = (0..20).map { km ->
            val chM = 170_000L + km * 1_000L
            RouteMarker("m-$km", Chainage(chM).format(), Chainage(chM), pts[km])
        }
        val align = RouteAlignment(
            id = "align_main",
            name = "Primary KMZ Alignment",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = "route_nh334",
            name = "NH-334 Corridor",
            fileName = "NH334.kmz",
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage(170_000L),
            endChainage = Chainage(190_000L),
            selectedAlignmentId = align.id
        )
    }

    private fun buildMultipleCalibrations(route: RouteData): List<KmzManualCalibration> {
        val cal1 = KmzManualCalibration(
            id = "cal_1",
            calibrationCode = "CAL-01",
            routeId = route.id,
            routeFileName = route.fileName,
            alignmentId = "align_main",
            alignmentName = "Primary KMZ Alignment",
            originalKmzMetres = 175_055L,
            manualReferenceMetres = 175_000L,
            anchorDistanceAlongMetres = 5_000.0,
            gpsAccuracyAtCalibrationMetres = 3.0f,
            signedLateralOffsetMetres = 12.4,
            centerlineOffsetZone = CenterlineOffsetZone.LEFT,
            coverageRadiusMetres = 2_500.0,
            coverageBeforeMetres = 2_500.0,
            coverageAfterMetres = 2_500.0,
            isEnabled = true
        )
        val cal2 = KmzManualCalibration(
            id = "cal_2",
            calibrationCode = "CAL-02",
            routeId = route.id,
            routeFileName = route.fileName,
            alignmentId = "align_main",
            alignmentName = "Primary KMZ Alignment",
            originalKmzMetres = 181_970L,
            manualReferenceMetres = 182_000L,
            anchorDistanceAlongMetres = 12_000.0,
            gpsAccuracyAtCalibrationMetres = 2.8f,
            signedLateralOffsetMetres = -6.5,
            centerlineOffsetZone = CenterlineOffsetZone.RIGHT,
            coverageRadiusMetres = 2_500.0,
            coverageBeforeMetres = 2_500.0,
            coverageAfterMetres = 2_500.0,
            isEnabled = true
        )
        val cal3 = KmzManualCalibration(
            id = "cal_3",
            calibrationCode = "CAL-03",
            routeId = route.id,
            routeFileName = route.fileName,
            alignmentId = "align_main",
            alignmentName = "Primary KMZ Alignment",
            originalKmzMetres = 187_020L,
            manualReferenceMetres = 187_000L,
            anchorDistanceAlongMetres = 17_000.0,
            gpsAccuracyAtCalibrationMetres = 3.2f,
            signedLateralOffsetMetres = 0.2,
            centerlineOffsetZone = CenterlineOffsetZone.ON_LINE,
            coverageRadiusMetres = 2_500.0,
            coverageBeforeMetres = 2_500.0,
            coverageAfterMetres = 2_500.0,
            isEnabled = true
        )
        return listOf(cal1, cal2, cal3)
    }

    @Test
    fun buildRangeGeometries_buildsIndependent5KmCoverageAlongActualKmzAlignment() {
        val route = buildHighwayRoute()
        val cals = buildMultipleCalibrations(route)

        val ranges = HomeMiniMapCalibrationEngine.buildRangeGeometries(route, cals)
        assertEquals(3, ranges.size)

        val r1 = ranges[0]
        assertEquals("CAL-01", r1.calibration.displayCode)
        assertEquals(2_500.0, r1.startDistanceAlongM, 1.0)
        assertEquals(5_000.0, r1.anchorDistanceAlongM, 1.0)
        assertEquals(7_500.0, r1.endDistanceAlongM, 1.0)
        assertTrue("Coverage sub-polyline must span multiple route points", r1.coveragePoints.size >= 5)

        val spanMetres = GeoUtils.distanceMetres(r1.startBoundaryPoint, r1.endBoundaryPoint)
        assertTrue("5 km straight coverage should measure ~5000m (was $spanMetres)", spanMetres in 4_700.0..5_300.0)
    }

    @Test
    fun resolveSnapshot_transitionsAcrossActiveApproachingOutsideAndGpsUnavailable_andAutoSwitches() {
        val route = buildHighwayRoute()
        val cals = buildMultipleCalibrations(route)
        val calMap = cals.associateBy { KmzCalibrationEngine.recordStorageKey(it) }

        // 1. Active inside CAL-01 (distance = 5,400 m -> 400 m past anchor, 2,100 m remaining)
        val activeMatchRaw = ChainageMatchResult(
            chainage = Chainage(175_455L),
            rawUncorrectedChainage = Chainage(175_455L),
            distanceAlongAlignmentMetres = 5_400.0,
            offsetMetres = 12.4,
            signedLateralOffsetMetres = 12.4,
            centerlineOffsetZone = CenterlineOffsetZone.LEFT,
            parallelCenterlineOffset = ParallelCenterlineOffset(
                zone = CenterlineOffsetZone.LEFT,
                perpendicularDistanceMetres = 12.4,
                signedLateralOffsetMetres = 12.4
            ),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            source = ChainageSource.KMZ,
            matchedAlignmentId = "align_main",
            matchedAlignmentName = "Primary KMZ Alignment"
        )
        val activeMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(activeMatchRaw, route, calMap)
        val activeSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(route, calMap, activeMatch)

        val activeSnap = HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = route,
            matchResult = activeMatch,
            location = GeoPoint(29.4486, 77.7000),
            gpsAccuracy = 3.0f,
            calibrations = cals,
            activeCalibration = activeSummary.activeCalibration,
            navSummary = activeSummary
        )
        assertEquals(HomeMiniMapCalibrationStatus.ACTIVE, activeSnap.status)
        assertEquals(HomeMiniMapCalibrationBulbState.GREEN, activeSnap.bulbState)
        assertTrue(activeSnap.isCorrectedOutputActive)
        assertEquals("CAL-01", activeSnap.activeCalibrationCode)
        assertEquals("175+455", activeSnap.originalChainageText)
        assertEquals("175+400", activeSnap.correctedChainageText)
        assertEquals("-55 m", activeSnap.correctionOffsetText)
        assertEquals("175+000", activeSnap.verifiedReferenceText)
        assertEquals(400.0, activeSnap.distanceFromReferenceMetres ?: -1.0, 2.0)
        assertEquals(2_100.0, activeSnap.remainingCoverageMetres ?: -1.0, 2.0)
        assertEquals("L 12.4 m", activeSnap.lateralOffsetBadge)
        assertEquals("CAL-02", activeSnap.nextCalibration?.displayCode)
        assertNull(activeSnap.previousCalibration)

        // 2. Approaching CAL-02 (distance = 8,700 m -> CAL-02 coverage starts at 9,500 m -> 800 m away)
        val approachRaw = activeMatchRaw.copy(
            chainage = Chainage(178_700L),
            rawUncorrectedChainage = Chainage(178_700L),
            distanceAlongAlignmentMetres = 8_700.0
        )
        val approachMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(approachRaw, route, calMap)
        val approachSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(route, calMap, approachMatch)
        val approachSnap = HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = route,
            matchResult = approachMatch,
            location = GeoPoint(29.4783, 77.7000),
            gpsAccuracy = 3.5f,
            calibrations = cals,
            activeCalibration = approachSummary.activeCalibration,
            navSummary = approachSummary
        )
        assertEquals(HomeMiniMapCalibrationStatus.APPROACHING, approachSnap.status)
        assertEquals(HomeMiniMapCalibrationBulbState.AMBER, approachSnap.bulbState)
        assertFalse(approachSnap.isCorrectedOutputActive)
        assertEquals("CAL-02", approachSnap.approachingCalibration?.displayCode)
        assertEquals(800.0, approachSnap.distanceToApproachingBoundaryMetres ?: -1.0, 2.0)
        assertEquals("178+700", approachSnap.correctedChainageText)

        // 3. Auto-switched into CAL-02 (distance = 12,000 m -> +30 m offset)
        val cal2Raw = activeMatchRaw.copy(
            chainage = Chainage(181_970L),
            rawUncorrectedChainage = Chainage(181_970L),
            distanceAlongAlignmentMetres = 12_000.0
        )
        val cal2Match = KmzCalibrationEngine.applyCalibrationToMatchResult(cal2Raw, route, calMap)
        val cal2Summary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(route, calMap, cal2Match)
        val cal2Snap = HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = route,
            matchResult = cal2Match,
            location = GeoPoint(29.5080, 77.7000),
            gpsAccuracy = 2.8f,
            calibrations = cals,
            activeCalibration = cal2Summary.activeCalibration,
            navSummary = cal2Summary
        )
        assertEquals(HomeMiniMapCalibrationStatus.ACTIVE, cal2Snap.status)
        assertEquals(HomeMiniMapCalibrationBulbState.GREEN, cal2Snap.bulbState)
        assertEquals("CAL-02", cal2Snap.activeCalibrationCode)
        assertEquals("+30 m", cal2Snap.correctionOffsetText)
        assertEquals("182+000", cal2Snap.correctedChainageText)
        assertEquals("CAL-01", cal2Snap.previousCalibration?.displayCode)
        assertEquals("CAL-03", cal2Snap.nextCalibration?.displayCode)

        // 4. Outside coverage (distance = 500 m -> 2,000 m before CAL-01 boundary, beyond 1.5 km approach window)
        val outsideRaw = activeMatchRaw.copy(
            chainage = Chainage(170_500L),
            rawUncorrectedChainage = Chainage(170_500L),
            distanceAlongAlignmentMetres = 500.0
        )
        val outsideMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(outsideRaw, route, calMap)
        val outsideSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(route, calMap, outsideMatch)
        val outsideSnap = HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = route,
            matchResult = outsideMatch,
            location = GeoPoint(29.4045, 77.7000),
            gpsAccuracy = 3.0f,
            calibrations = cals,
            activeCalibration = outsideSummary.activeCalibration,
            navSummary = outsideSummary
        )
        assertEquals(HomeMiniMapCalibrationStatus.OUTSIDE_COVERAGE, outsideSnap.status)
        assertEquals(HomeMiniMapCalibrationBulbState.GREY, outsideSnap.bulbState)
        assertFalse(outsideSnap.isCorrectedOutputActive)

        // 5. Calibration unavailable on route when GPS is good -> RED bulb
        val noCalSnap = HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = route,
            matchResult = activeMatchRaw,
            location = GeoPoint(29.4486, 77.7000),
            gpsAccuracy = 3.0f,
            calibrations = emptyList(),
            activeCalibration = null,
            navSummary = null
        )
        assertEquals(HomeMiniMapCalibrationBulbState.RED, noCalSnap.bulbState)

        // 6. GPS Unavailable when location is null or accuracy > 35 m -> GREY bulb
        val noGpsSnap = HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = route,
            matchResult = activeMatch,
            location = null,
            gpsAccuracy = 0f,
            calibrations = cals,
            activeCalibration = activeSummary.activeCalibration,
            navSummary = activeSummary
        )
        assertEquals(HomeMiniMapCalibrationStatus.GPS_UNAVAILABLE, noGpsSnap.status)
        assertEquals(HomeMiniMapCalibrationBulbState.GREY, noGpsSnap.bulbState)
        assertFalse(noGpsSnap.isCorrectedOutputActive)
        assertNotNull(noGpsSnap.gpsQualityNote)
    }

    @Test
    fun unrotateTapOffset_invertsDirectionUpRotationAccurately() {
        val tap = Offset(200f, 100f)
        val pivotX = 100f
        val pivotY = 100f
        val unrotated = HomeMiniMapCalibrationEngine.unrotateTapOffset(
            tapOffset = tap,
            pivotX = pivotX,
            pivotY = pivotY,
            mapRotationDeg = 90f
        )
        assertTrue(abs(unrotated.x - 100f) < 0.05f)
        assertTrue(abs(unrotated.y - 0f) < 0.05f)
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun interactiveSmartMap_displaysLiveCalibrationIndicatorTelemetryInspection_andPreservesControls() {
        val route = buildHighwayRoute()
        val cals = buildMultipleCalibrations(route)
        val calMap = cals.associateBy { KmzCalibrationEngine.recordStorageKey(it) }
        val rawMatch = ChainageMatchResult(
            chainage = Chainage(175_455L),
            rawUncorrectedChainage = Chainage(175_455L),
            distanceAlongAlignmentMetres = 5_400.0,
            offsetMetres = 12.4,
            signedLateralOffsetMetres = 12.4,
            centerlineOffsetZone = CenterlineOffsetZone.LEFT,
            parallelCenterlineOffset = ParallelCenterlineOffset(
                zone = CenterlineOffsetZone.LEFT,
                perpendicularDistanceMetres = 12.4,
                signedLateralOffsetMetres = 12.4
            ),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            source = ChainageSource.KMZ,
            projectedPoint = GeoPoint(29.4486, 77.7000),
            matchedAlignmentId = "align_main",
            matchedAlignmentName = "Primary KMZ Alignment"
        )
        val appliedMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(rawMatch, route, calMap)
        val summary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(route, calMap, appliedMatch)
        var expandClicked = false

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.size(width = 340.dp, height = 260.dp)) {
                    InteractiveSmartMap(
                        location = GeoPoint(29.4486, 77.7000),
                        gpsAccuracy = 3.0f,
                        bearing = 0f,
                        compassHeading = 0f,
                        compassHeadingStr = "0° N",
                        routeData = route,
                        matchedProjectedPoint = appliedMatch.projectedPoint,
                        screensaverSettings = HomeScreensaverSettings(),
                        matchResult = appliedMatch,
                        calibrations = cals,
                        activeCalibration = summary.activeCalibration,
                        smartCalibrationNavSummary = summary,
                        onExpandMapClick = { expandClicked = true },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // LEVEL 1 (Initial): Only the animated calibration status bulb is shown; cards are collapsed
        composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_minimap_calibration_mini_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertDoesNotExist()

        // Verify zero overlap between bulb and left/right map controls
        val bulbBounds = composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").getUnclippedBoundsInRoot()
        val mapTypeBounds = composeTestRule.onNodeWithTag("map_type_btn").getUnclippedBoundsInRoot()
        val expandBounds = composeTestRule.onNodeWithTag("map_expand_btn").getUnclippedBoundsInRoot()
        assertTrue(
            "Bulb (${bulbBounds.left}) must sit strictly right of left map buttons (${mapTypeBounds.right})",
            bulbBounds.left >= mapTypeBounds.right
        )
        assertTrue(
            "Bulb (${bulbBounds.right}) must sit strictly left of Expand button (${expandBounds.left})",
            bulbBounds.right <= expandBounds.left
        )

        // Existing mini-map controls & Expand Map button remain intact
        composeTestRule.onNodeWithTag("map_type_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_theme_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_follow_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_zoom_in").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_zoom_out").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_compass_widget").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_expand_btn").assertIsDisplayed().performClick()
        assertTrue(expandClicked)

        // LEVEL 2 (1st tap on bulb): Compact mini card with Active ID, Corrected, Original, Offset & Progress
        composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_mini_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_minimap_mini_id_text", useUnmergedTree = true)
            .assertTextContains("CAL-01", substring = true)
        composeTestRule.onNodeWithTag("home_minimap_mini_offset_text", useUnmergedTree = true)
            .assertTextContains("-55 m", substring = true)
        composeTestRule.onNodeWithTag("home_minimap_corrected_chainage_text", useUnmergedTree = true)
            .assertTextContains("175+400", substring = true)
        composeTestRule.onNodeWithTag("home_minimap_original_chainage_text", useUnmergedTree = true)
            .assertTextContains("175+455", substring = true)
        composeTestRule.onNodeWithTag("home_minimap_coverage_progress", useUnmergedTree = true).assertIsDisplayed()

        // Verify Level 2 mini card stays clear of left map controls
        val miniBounds = composeTestRule.onNodeWithTag("home_minimap_calibration_mini_card").getUnclippedBoundsInRoot()
        assertTrue(
            "Mini card (${miniBounds.left}) must not overlap left map buttons (${mapTypeBounds.right})",
            miniBounds.left >= mapTypeBounds.right
        )

        // Tap outside on scrim from Level 2 -> immediately collapses back to Level 1 (bulb only)
        composeTestRule.onNodeWithTag("home_minimap_calibration_dismiss_scrim").performTouchInput {
            click(Offset(width * 0.92f, height * 0.85f))
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_minimap_calibration_mini_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertDoesNotExist()

        // Re-open Level 2, then 2nd tap on bulb -> LEVEL 3 Detailed Card with all live telemetry
        composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_mini_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("telemetry_original_chainage").assertTextContains("175+455", substring = true)
        composeTestRule.onNodeWithTag("telemetry_corrected_chainage").assertTextContains("175+400", substring = true)
        composeTestRule.onNodeWithTag("telemetry_active_ref").assertTextContains("CAL-01", substring = true)
        composeTestRule.onNodeWithTag("telemetry_offset").assertTextContains("-55 m", substring = true)
        composeTestRule.onNodeWithTag("telemetry_remaining_coverage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("telemetry_gps_accuracy").assertTextContains("3.0", substring = true)
        composeTestRule.onNodeWithTag("telemetry_centerline_offset").assertTextContains("L 12.4 m", substring = true)

        // Tap outside on scrim from Level 3 -> immediately collapses back to Level 1
        composeTestRule.onNodeWithTag("home_minimap_calibration_dismiss_scrim").performTouchInput {
            click(Offset(width * 0.92f, height * 0.85f))
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertDoesNotExist()

        // Tap bulb -> tap mini card directly -> Level 3 -> tap Next Reference chip inspects CAL-02 & collapses Level 3
        composeTestRule.onNodeWithTag("home_minimap_calibration_bulb").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_mini_card").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("telemetry_next_ref_chip").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_minimap_calibration_detail_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_minimap_inspected_marker_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_minimap_inspected_marker_close").performClick()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun expandedHomeCalibrationMapDialog_displaysTelemetryReferenceChipsAndActions() {
        val route = buildHighwayRoute()
        val cals = buildMultipleCalibrations(route)
        val calMap = cals.associateBy { KmzCalibrationEngine.recordStorageKey(it) }
        val rawMatch = ChainageMatchResult(
            chainage = Chainage(175_455L),
            rawUncorrectedChainage = Chainage(175_455L),
            distanceAlongAlignmentMetres = 5_400.0,
            offsetMetres = 12.4,
            signedLateralOffsetMetres = 12.4,
            centerlineOffsetZone = CenterlineOffsetZone.LEFT,
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            source = ChainageSource.KMZ,
            matchedAlignmentId = "align_main",
            matchedAlignmentName = "Primary KMZ Alignment"
        )
        val appliedMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(rawMatch, route, calMap)
        val summary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(route, calMap, appliedMatch)
        var managedClicked = false
        var dismissed = false

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ExpandedHomeCalibrationMapDialog(
                    location = GeoPoint(29.4486, 77.7000),
                    gpsAccuracy = 3.0f,
                    bearing = 0f,
                    compassHeading = 0f,
                    compassHeadingStr = "0° N",
                    routeData = route,
                    matchResult = appliedMatch,
                    calibrations = cals,
                    activeCalibration = summary.activeCalibration,
                    smartCalibrationNavSummary = summary,
                    mapThemePreference = "dark",
                    mapTypePreference = "standard",
                    onToggleMapTheme = {},
                    onToggleMapType = {},
                    onRefreshLocation = {},
                    sharedZoomLevel = null,
                    sharedRecenterEpoch = 0L,
                    onSharedZoomIn = {},
                    onSharedZoomOut = {},
                    onSharedRecenter = {},
                    screensaverSettings = HomeScreensaverSettings(),
                    mapHeadingState = null,
                    viewDistancePreference = MiniMapViewDistancePreference(),
                    speedMps = 12.0f,
                    onOpenCalibrationManager = { managedClicked = true },
                    onDismiss = { dismissed = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("expanded_home_calibration_map_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("expanded_map_live_telemetry").assertIsDisplayed()
        composeTestRule.onNodeWithTag("expanded_map_ref_chip_cal_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("expanded_map_ref_chip_cal_2").performClick()
        composeTestRule.onNodeWithTag("home_minimap_inspected_marker_card").assertIsDisplayed()

        composeTestRule.onNodeWithTag("expanded_map_manage_calibrations_btn").performClick()
        assertTrue(managedClicked)

        composeTestRule.onNodeWithTag("expanded_calibration_map_close").performClick()
        assertTrue(dismissed)
    }
}
