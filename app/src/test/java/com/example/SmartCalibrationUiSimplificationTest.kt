package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.model.CenterlineOffsetZone
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationSuggestion
import com.example.model.KmzCalibrationSuggestionStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.ParallelCenterlineOffset
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.ui.dialogs.KmzCalibrationDialogContent
import com.example.ui.dialogs.SmartCalibrationChainageListSection
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartCalibrationUiSimplificationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun buildSampleRoute(): RouteData {
        val pts = (0..10).map { i ->
            GeoPoint(latitude = 29.4700 + i * 0.009, longitude = 77.7000 + i * 0.0002)
        }
        val markers = (0..10).map { i ->
            val ch = 178_000L + i * 1_000L
            RouteMarker("m-$i", Chainage(ch).format(), Chainage(ch), pts[i])
        }
        val primary = RouteAlignment(
            id = "align_primary",
            name = "Primary KMZ Alignment",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        val secondary = RouteAlignment(
            id = "align_secondary",
            name = "Polyline [71CD]:0",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "LHS"
        )
        return RouteData(
            id = "route_mz_hdw",
            name = "Muzzafarnagar-Haridwar Highway",
            fileName = "Muzzafarnagar-Haridwar.kmz",
            markers = markers,
            alignments = listOf(primary, secondary),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage(178_000L),
            endChainage = Chainage(188_000L),
            selectedAlignmentId = primary.id
        )
    }

    private fun buildSevenCalibrations(route: RouteData): List<KmzManualCalibration> {
        return (1..7).map { idx ->
            val refM = 180_000L + idx * 1_000L
            val origM = refM + 55L
            KmzManualCalibration(
                id = "cal_$idx",
                calibrationCode = "CAL-${60 + idx}",
                routeId = route.id,
                routeFileName = route.fileName,
                alignmentId = "align_primary",
                alignmentName = "Primary KMZ Alignment",
                originalKmzMetres = origM,
                manualReferenceMetres = refM,
                anchorDistanceAlongMetres = 1000.0 + idx * 500.0,
                gpsAccuracyAtCalibrationMetres = 3.0f,
                signedLateralOffsetMetres = 14.4,
                centerlineOffsetZone = CenterlineOffsetZone.LEFT,
                coverageRadiusMetres = 2500.0,
                coverageBeforeMetres = 2500.0,
                coverageAfterMetres = 2500.0,
                isEnabled = idx != 2,
                appendedToKmlKmz = idx == 1
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun smartCalibrationList_rendersHorizontalStatusBadgesCompactCards_andAllSevenRecordsOnNarrowPhone() {
        val route = buildSampleRoute()
        val calibrations = buildSevenCalibrations(route)
        var editedId: String? = null
        var deletedId: String? = null
        var toggledPair: Pair<String, Boolean>? = null

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    SmartCalibrationChainageListSection(
                        calibrations = calibrations,
                        activeRoute = route,
                        activeAlignmentId = "align_primary",
                        currentDistanceAlongMetres = 1500.0,
                        activeCalibrationId = "cal_1",
                        onEditClick = { editedId = it.id },
                        onDeleteClick = { deletedId = it.id },
                        onToggleEnabled = { id, enabled -> toggledPair = id to enabled }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Verify list header reflects all 7 records
        composeTestRule.onNodeWithTag("smart_calibration_list_header")
            .assertIsDisplayed()
            .assertTextContains("Smart Calibration Chainage List (7)", substring = true)

        // Verify Active badge on CAL-61 is strictly single-line horizontal (never wrapped vertically into 6 lines!)
        val activeStatusBounds = composeTestRule.onNodeWithTag("calibration_item_status_cal_1").getBoundsInRoot()
        assertTrue(
            "Active status badge must be single-line horizontal (width=${activeStatusBounds.width}, height=${activeStatusBounds.height})",
            activeStatusBounds.height <= 22.dp && activeStatusBounds.width > 0.dp
        )

        // Verify Inactive badge on CAL-62 is also strictly single-line horizontal (never wrapped vertically into 8 lines!)
        composeTestRule.onNodeWithTag("calibration_item_status_cal_2").performScrollTo()
        val inactiveStatusBounds = composeTestRule.onNodeWithTag("calibration_item_status_cal_2").getBoundsInRoot()
        assertTrue(
            "Inactive status badge must be single-line horizontal (width=${inactiveStatusBounds.width}, height=${inactiveStatusBounds.height})",
            inactiveStatusBounds.height <= 22.dp && inactiveStatusBounds.width > 0.dp
        )

        // Verify card height is compact (not stretched to 240dp+ like before)
        composeTestRule.onNodeWithTag("calibration_list_item_cal_1").performScrollTo()
        val cardBounds = composeTestRule.onNodeWithTag("calibration_list_item_cal_1").getBoundsInRoot()
        assertTrue(
            "Compact calibration card height (${cardBounds.height}) should be <= 170dp",
            cardBounds.height <= 170.dp
        )

        // Verify non-duplicated coverage range format
        composeTestRule.onNodeWithTag("calibration_item_coverage_cal_1")
            .assertTextContains("Range: 178+500 – 183+500 (5.0 km)", substring = true)

        // Verify Edit, Delete, and Switch controls are properly aligned and functional
        val editBounds = composeTestRule.onNodeWithTag("calibration_item_edit_button_cal_1").getBoundsInRoot()
        val deleteBounds = composeTestRule.onNodeWithTag("calibration_item_delete_button_cal_1").getBoundsInRoot()
        assertTrue("Edit and Delete buttons must not overlap", editBounds.right <= deleteBounds.left)

        composeTestRule.onNodeWithTag("calibration_item_edit_button_cal_1").performClick()
        assertEquals("cal_1", editedId)

        composeTestRule.onNodeWithTag("calibration_item_delete_button_cal_1").performClick()
        assertEquals("cal_1", deletedId)

        composeTestRule.onNodeWithTag("calibration_item_enable_switch_cal_1").performClick()
        assertEquals("cal_1" to false, toggledPair)

        // Verify all 7 records exist and the 7th is reachable by scrolling
        composeTestRule.onNodeWithTag("calibration_list_item_cal_7").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("calibration_item_manual_ref_cal_7")
            .assertTextContains("CAL-67 · Ref 187+000", substring = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun kmzChainageCalibrationDialog_preventsStatusCollision_andPreservesAllWorkflowActions() {
        val route = buildSampleRoute()
        val calibrations = buildSevenCalibrations(route)
        val activeCal = calibrations.first()
        val gpsPt = GeoPoint(29.4800, 77.7005)
        val matchResult = ChainageMatchResult(
            chainage = Chainage(181_313L),
            rawUncorrectedChainage = Chainage(181_368L),
            distanceAlongAlignmentMetres = 1813.0,
            offsetMetres = 17.0,
            signedLateralOffsetMetres = 17.0,
            centerlineOffsetZone = CenterlineOffsetZone.LEFT,
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            source = ChainageSource.KMZ,
            projectedPoint = gpsPt,
            matchedAlignmentId = "align_primary",
            matchedAlignmentName = "Primary KMZ Alignment"
        )
        val suggestion = KmzCalibrationSuggestion(
            status = KmzCalibrationSuggestionStatus.ELIGIBLE_SUGGEST_CALIBRATION,
            originalKmzChainage = Chainage(181_368L),
            gpsAccuracyMetres = 3.0f,
            parallelOffset = ParallelCenterlineOffset(
                zone = CenterlineOffsetZone.LEFT,
                perpendicularDistanceMetres = 17.0,
                signedLateralOffsetMetres = 17.0
            ),
            matchedAlignmentId = "align_primary",
            matchedAlignmentName = "Primary KMZ Alignment",
            stableSampleCount = 3,
            requiredStableSamples = 3,
            telemetryLine = "GPS ±3 m · Left offset 17.0 m (L 17.0 m)",
            guidanceMessage = "Enter a verified KM stone or site chainage."
        )

        var appliedRef: String? = null
        var resetCalled = false
        var forceRefreshCalled = false
        var saveKmlCalled = false
        var exportKmlCalled = false
        var selectedAlignmentId: String? = null
        var gpsCaptured = false
        var dismissed = false

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                KmzCalibrationDialogContent(
                    matchResult = matchResult,
                    activeRoute = route,
                    currentGpsPoint = gpsPt,
                    currentGpsAccuracy = 3.0f,
                    activeCalibration = activeCal,
                    calibrationList = calibrations,
                    calibrationSuggestion = suggestion,
                    onSelectAlignment = { selectedAlignmentId = it },
                    onImportKmzClick = {},
                    onCaptureGpsClick = { gpsCaptured = true },
                    onApplyCalibration = { ref, _, _, _ -> appliedRef = ref },
                    onResetCalibration = { resetCalled = true },
                    onForceRefreshAll = { forceRefreshCalled = true },
                    onAppendAllToKmlKmz = { saveKmlCalled = true },
                    onExportCalibratedRouteClick = { exportKmlCalled = true },
                    onDismiss = { dismissed = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Section B: Alignment selection chip works
        composeTestRule.onNodeWithText("Polyline [71CD]:0").performScrollTo().performClick()
        assertEquals("align_secondary", selectedAlignmentId)

        // Section C: Prefill suggestion populates Verified Reference input
        composeTestRule.onNodeWithTag("suggestion_prefill_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("calibration_manual_reference_input")
            .assertTextContains("181+368", substring = true)

        // Section D: Refresh GPS works
        composeTestRule.onNodeWithTag("calibration_gps_capture_button").performScrollTo().performClick()
        assertTrue(gpsCaptured)

        // Section E & F: Verified reference entry + Apply Calibration + Reset
        composeTestRule.onNodeWithTag("calibration_manual_reference_input").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("calibration_manual_reference_input").performTextInput("181+000")
        composeTestRule.onNodeWithTag("calibration_apply_button").performScrollTo().performClick()
        assertEquals("181+000", appliedRef)

        // Secondary actions: Edit Fields reveals editable auto-filled fields
        composeTestRule.onNodeWithTag("calibration_toggle_editable_fields_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("calibration_code_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("calibration_start_chainage_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("calibration_end_chainage_input").performScrollTo().assertIsDisplayed()
        // Hide fields again
        composeTestRule.onNodeWithTag("calibration_toggle_editable_fields_button").performScrollTo().performClick()

        // Force Refresh, Save KML/KMZ, Export & Reset all invoke real handlers
        composeTestRule.onNodeWithTag("calibration_force_refresh_all_button").performScrollTo().performClick()
        assertTrue(forceRefreshCalled)

        composeTestRule.onNodeWithTag("calibration_save_kml_button").performScrollTo().performClick()
        assertTrue(saveKmlCalled)

        composeTestRule.onNodeWithTag("calibration_export_kml_button").performScrollTo().performClick()
        assertTrue(exportKmlCalled)

        // Section G: Status card has ZERO overlap between status label and Offset pill
        composeTestRule.onNodeWithTag("calibration_status_card").performScrollTo().assertIsDisplayed()
        val statusTextBounds = composeTestRule.onNodeWithTag("calibration_coverage_status_text").getBoundsInRoot()
        val offsetBadgeBounds = composeTestRule.onNodeWithTag("calibration_offset_text").getBoundsInRoot()
        assertTrue(
            "Status label (${statusTextBounds.right}) must not overlap Offset badge (${offsetBadgeBounds.left})",
            statusTextBounds.right <= offsetBadgeBounds.left
        )
        composeTestRule.onNodeWithTag("calibration_remaining_coverage_text").assertIsDisplayed()

        // Section H: Animated Centerline Map controls & Next reference navigation work
        composeTestRule.onNodeWithTag("smart_animated_alignment_track_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("alignment_track_zoom_in_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("alignment_track_zoom_out_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("alignment_track_recenter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("alignment_track_next_ref_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("inspected_calibration_marker_card").performScrollTo().assertIsDisplayed()

        // Reset & sticky Close button always work
        composeTestRule.onNodeWithTag("calibration_reset_button").performScrollTo().performClick()
        assertTrue(resetCalled)

        assertFalse(dismissed)
        composeTestRule.onNodeWithTag("calibration_close_button").performClick()
        assertTrue(dismissed)
    }

    @Test
    @Config(qualifiers = "w812dp-h375dp-land-xxhdpi")
    fun kmzChainageCalibrationDialog_supportsLandscapeOrientationWithoutClipping() {
        val route = buildSampleRoute()
        val calibrations = buildSevenCalibrations(route)

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                KmzCalibrationDialogContent(
                    matchResult = ChainageMatchResult(
                        chainage = Chainage(181_000L),
                        rawUncorrectedChainage = Chainage(181_055L),
                        distanceAlongAlignmentMetres = 1500.0,
                        confidence = MatchConfidence.HIGH,
                        source = ChainageSource.KMZ,
                        matchedAlignmentId = "align_primary",
                        matchedAlignmentName = "Primary KMZ Alignment"
                    ),
                    activeRoute = route,
                    currentGpsPoint = GeoPoint(29.4800, 77.7005),
                    currentGpsAccuracy = 3.0f,
                    activeCalibration = calibrations.first(),
                    calibrationList = calibrations,
                    onSelectAlignment = {},
                    onImportKmzClick = {},
                    onCaptureGpsClick = {},
                    onApplyCalibration = { _, _, _, _ -> },
                    onResetCalibration = {},
                    onDismiss = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Sticky header stays visible and scrollable bottom list items remain reachable in Landscape
        composeTestRule.onNodeWithTag("calibration_close_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("calibration_list_item_cal_7").performScrollTo().assertIsDisplayed()
    }
}
