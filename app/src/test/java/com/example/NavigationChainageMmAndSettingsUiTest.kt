package com.example

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.geo.ChainageProgressionTracker
import com.example.model.CameraMode
import com.example.model.CameraOutputFormat
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.CoordinateFormat
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.OverlayConfig
import com.example.model.ProjectDashboardSection
import com.example.model.ProjectProfile
import com.example.model.WeatherIntelligenceSettings
import com.example.model.resolveHomeChainageDisplayParts
import com.example.overlay.OverlayTextGenerator
import com.example.overlay.SmartTimestampComposer
import com.example.ui.AppTab
import com.example.ui.MainViewModel
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.map.MiniMapViewDistanceMode
import com.example.ui.map.MiniMapViewDistancePreference
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.update.WhatsNewDialog
import com.example.ui.weather.WeatherIntelligenceSettingsSectionContent
import com.example.update.WhatsNewManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class NavigationChainageMmAndSettingsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "ctecs_centralized_projects_v1.json").delete()
        File(app.filesDir, "ctecs_centralized_projects_v1.json.bak").delete()
    }

    // =========================================================================
    // 1. PROJECT MANAGEMENT – BACK NAVIGATION
    // =========================================================================

    @Test
    fun projectManagementBackNavigation_returnsToActualPreviousPage_neverForcedToHome() {
        val vm = MainViewModel(app)
        val origins = listOf(
            AppTab.CAMERA,
            AppTab.SETTINGS,
            AppTab.PHOTOS,
            AppTab.HIGHWAY_TOOLS,
            AppTab.HOME
        )

        origins.forEach { origin ->
            vm.setTab(origin)
            assertEquals(origin, vm.currentTab.value)

            // Open Project Management via setTab(PROJECTS)
            vm.setTab(AppTab.PROJECTS)
            assertEquals(AppTab.PROJECTS, vm.currentTab.value)
            assertEquals(origin, vm.projectManagementOriginTab.value)

            // Navigate deep: List -> Create -> Back -> List -> Dashboard -> Alignment -> Calibration
            vm.openCreateProject()
            assertTrue(vm.isCreateProjectOpen.value)
            assertTrue(vm.navigateBackInProjectManagement())
            assertFalse(vm.isCreateProjectOpen.value)
            assertEquals(AppTab.PROJECTS, vm.currentTab.value)

            vm.openProjectDashboard("proj-101")
            assertEquals("proj-101", vm.selectedProjectDashboardId.value)
            assertNull(vm.selectedProjectDashboardSection.value)

            vm.selectProjectDashboardSection(ProjectDashboardSection.HIGHWAY_ALIGNMENT)
            assertEquals(ProjectDashboardSection.HIGHWAY_ALIGNMENT, vm.selectedProjectDashboardSection.value)

            vm.selectProjectDashboardSection(ProjectDashboardSection.CHAINAGE_CALIBRATION)
            assertEquals(ProjectDashboardSection.CHAINAGE_CALIBRATION, vm.selectedProjectDashboardSection.value)

            // Step-by-step back pops: Calibration -> Highway Alignment -> Dashboard -> List -> Origin
            assertTrue(vm.navigateBackInProjectManagement())
            assertEquals(ProjectDashboardSection.HIGHWAY_ALIGNMENT, vm.selectedProjectDashboardSection.value)
            assertEquals("proj-101", vm.selectedProjectDashboardId.value)
            assertEquals(AppTab.PROJECTS, vm.currentTab.value)

            assertTrue(vm.navigateBackInProjectManagement())
            assertNull(vm.selectedProjectDashboardSection.value)
            assertEquals("proj-101", vm.selectedProjectDashboardId.value)
            assertEquals(AppTab.PROJECTS, vm.currentTab.value)

            assertTrue(vm.navigateBackInProjectManagement())
            assertNull(vm.selectedProjectDashboardId.value)
            assertEquals(AppTab.PROJECTS, vm.currentTab.value)

            assertTrue(vm.navigateBackInProjectManagement())
            assertEquals(origin, vm.currentTab.value)
        }
    }

    @Test
    fun projectManagementRoutesEntryFromCamera_backReturnsToCamera() {
        val vm = MainViewModel(app)
        vm.setTab(AppTab.CAMERA)
        assertEquals(AppTab.CAMERA, vm.currentTab.value)

        vm.setTab(AppTab.ROUTES)
        assertEquals(AppTab.ROUTES, vm.currentTab.value)
        assertEquals(AppTab.CAMERA, vm.projectManagementOriginTab.value)

        vm.navigateBackInProjectManagement()
        assertEquals(AppTab.CAMERA, vm.currentTab.value)
    }

    // =========================================================================
    // 2. HOME PAGE CHAINAGE CARD – MILLIMETRE CALCULATION & RENDERING
    // =========================================================================

    @Test
    fun resolveHomeChainageDisplayParts_synchronizesFractionalWholeZeroAndUnavailableValues() {
        // 168100.456 m -> "168+100" + "456 mm"
        val res456 = ChainageMatchResult(
            chainage = Chainage(168_100L),
            preciseChainageMillimetres = 168_100_456L,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ
        )
        val parts456 = resolveHomeChainageDisplayParts(res456, hasActiveRoute = true, hasLocationFix = true)
        assertEquals("168+100", parts456.mainChainage)
        assertEquals("456 mm", parts456.millimetreText)
        assertTrue(parts456.hasNumericMillimetres)

        // 168100.789 m -> "168+100" + "789 mm" (no rounding-up mismatch to 168+101)
        val res789 = ChainageMatchResult(
            chainage = Chainage(168_101L),
            preciseChainageMillimetres = 168_100_789L,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ
        )
        val parts789 = resolveHomeChainageDisplayParts(res789, hasActiveRoute = true, hasLocationFix = true)
        assertEquals("168+100", parts789.mainChainage)
        assertEquals("789 mm", parts789.millimetreText)
        assertTrue(parts789.hasNumericMillimetres)

        // Exact whole metre 168100.000 m -> "168+100" + "000 mm"
        val resWhole = ChainageMatchResult(
            chainage = Chainage(168_100L),
            preciseChainageMillimetres = 168_100_000L,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ
        )
        val partsWhole = resolveHomeChainageDisplayParts(resWhole, hasActiveRoute = true, hasLocationFix = true)
        assertEquals("168+100", partsWhole.mainChainage)
        assertEquals("000 mm", partsWhole.millimetreText)
        assertTrue(partsWhole.hasNumericMillimetres)

        // Zero chainage 0.000 m -> "0+000" + "000 mm"
        val resZero = ChainageMatchResult(
            chainage = Chainage(0L),
            preciseChainageMillimetres = 0L,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ
        )
        val partsZero = resolveHomeChainageDisplayParts(resZero, hasActiveRoute = true, hasLocationFix = true)
        assertEquals("0+000", partsZero.mainChainage)
        assertEquals("000 mm", partsZero.millimetreText)
        assertTrue(partsZero.hasNumericMillimetres)

        // Unavailable / NO KMZ -> "NO KMZ" + "--- mm"
        val partsNoKmz = resolveHomeChainageDisplayParts(
            ChainageMatchResult.noRoute(),
            hasActiveRoute = false,
            hasLocationFix = false
        )
        assertEquals("NO KMZ", partsNoKmz.mainChainage)
        assertEquals("--- mm", partsNoKmz.millimetreText)
        assertFalse(partsNoKmz.hasNumericMillimetres)

        // Custom non-numeric manual chainage -> "--- mm"
        val partsCustom = resolveHomeChainageDisplayParts(
            ChainageMatchResult.manual(chainage = null, customText = "Toll Plaza Entry"),
            hasActiveRoute = false,
            hasLocationFix = false
        )
        assertEquals("Toll Plaza Entry", partsCustom.mainChainage)
        assertEquals("--- mm", partsCustom.millimetreText)
        assertFalse(partsCustom.hasNumericMillimetres)
    }

    @Test
    fun chainageProgressionTracker_preservesMillimetrePrecisionAcrossUpdatesAndUncertainHold() {
        val tracker = ChainageProgressionTracker()
        val firstRaw = ChainageMatchResult(
            chainage = Chainage(192_230L),
            preciseChainageMillimetres = 192_230_456L,
            gpsAccuracy = 5.0f,
            offsetMetres = 2.0,
            confidence = MatchConfidence.HIGH,
            detectedSide = "RHS",
            source = ChainageSource.KMZ,
            timestamp = 10_000L
        )
        val firstProcessed = tracker.processResult(firstRaw, routeId = "route-nh48", nowMs = 10_000L)
        assertEquals(192_230_456L, firstProcessed.preciseChainageMillimetres)

        // Poor-GPS accuracy reading should hold previous reliable precise mm instead of jumping or zeroing to 000 mm
        val poorGpsRaw = ChainageMatchResult(
            chainage = Chainage(192_245L),
            preciseChainageMillimetres = 192_245_000L,
            gpsAccuracy = 95.0f,
            offsetMetres = 18.0,
            confidence = MatchConfidence.LOW,
            isUncertain = true,
            source = ChainageSource.KMZ,
            timestamp = 12_000L
        )
        val held = tracker.processResult(poorGpsRaw, routeId = "route-nh48", nowMs = 12_000L)
        assertNotNull(held.preciseChainageMillimetres)
        assertEquals(192_230_456L, held.preciseChainageMillimetres)
    }

    @Test
    fun homeChainageCard_rendersLiveMillimetreValue_andOverlaysNeverIncludeMillimetres() {
        var displayedChainage by mutableStateOf("168+100")
        var displayedMm by mutableStateOf("456 mm")

        composeRule.setContent {
            MyApplicationTheme {
                CentralChainageDisplay(
                    chainageText = displayedChainage,
                    detectedSide = "RHS",
                    confidence = MatchConfidence.HIGH,
                    offsetMetres = 2.1,
                    hasActiveRoute = true,
                    source = ChainageSource.KMZ,
                    millimetreText = displayedMm,
                    cardBgColor = Color.White,
                    cardBorderColor = Color.LightGray,
                    mainTextColor = Color.Black,
                    subTextColor = Color.Gray
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("central_chainage_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_card_mm_indicator", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("456 mm")

        // Live update synchronization
        composeRule.runOnUiThread {
            displayedChainage = "168+101"
            displayedMm = "025 mm"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_chainage_card_mm_indicator", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("025 mm")

        // Verify Camera/Photo/Video timestamp overlays NEVER show millimetres
        val project = ProjectProfile(highwayId = "NH-48", packageSection = "Pune-Satara", projectId = "MH")
        val overlayLines = OverlayTextGenerator.generateLines(
            config = OverlayConfig(),
            project = project,
            location = GeoPoint(18.5204, 73.8567),
            accuracy = 4f,
            compassHeading = "N",
            speedMps = null,
            bearing = null,
            chainageStr = "168+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            authoritativeSideOverride = "RHS",
            useAuthoritativeSide = true
        )
        assertTrue(overlayLines.none { it.contains(" mm", ignoreCase = true) })

        val composedLines = SmartTimestampComposer.composeLines(
            config = OverlayConfig(showWeatherInfo = true),
            project = project,
            location = GeoPoint(18.5204, 73.8567),
            chainageStr = "168+100",
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            timestampMs = System.currentTimeMillis(),
            locationName = "Pune",
            weatherObservation = null,
            authoritativeSideOverride = "RHS",
            useAuthoritativeSide = true
        )
        assertTrue(composedLines.none { it.contains(" mm", ignoreCase = true) })
    }

    // =========================================================================
    // 3. SIMPLIFIED SETTINGS UI & PROMOTIONAL WORD CLEANUP
    // =========================================================================

    @Test
    fun settingsScreen_removesUnnecessarySubheadings_andPreservesControls() {
        val vm = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        // Removed redundant headings & promotional phrases
        composeRule.onAllNodesWithText("CATEGORIES").assertCountEquals(0)
        composeRule.onAllNodesWithText("APP INFORMATION").assertCountEquals(0)
        composeRule.onAllNodesWithText("Smart Timestamp Live Preview", substring = true).assertCountEquals(0)

        // Core controls & App Info remain present and functional
        composeRule.onNodeWithText("Camera, Photo & Video Settings").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_auto_output_status").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_app_info_section").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun weatherSettingsAndModelLabels_removeSubheadingsAndPromotionalWords() {
        // Verify promotional words removed from model labels while keeping internal keys/enums intact
        assertEquals("Auto", MiniMapViewDistanceMode.SMART_AUTO.label)
        assertEquals("smart_auto", MiniMapViewDistanceMode.SMART_AUTO.storageKey)
        assertEquals(
            "Auto",
            MiniMapViewDistancePreference(mode = MiniMapViewDistanceMode.SMART_AUTO).summaryLabel()
        )
        assertEquals("1:1 square framing", CameraOutputFormat.SQUARE.subtitle)
        assertEquals("4:3 / 3:4 orientation crop", CameraOutputFormat.RECTANGULAR_CROP.subtitle)

        // Verify WeatherIntelligenceSettingsSectionContent omits numbered subheadings & "Animated"
        composeRule.setContent {
            MyApplicationTheme {
                WeatherIntelligenceSettingsSectionContent(
                    settings = WeatherIntelligenceSettings(animationsEnabled = true),
                    accentColor = Color(0xFF0EA5E9),
                    onUpdateSettings = {},
                    onOpenWeatherDashboard = {},
                    onResetDefaults = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("1. WEATHER DISPLAY").assertCountEquals(0)
        composeRule.onAllNodesWithText("Animated Weather Icons").assertCountEquals(0)
        composeRule.onNodeWithText("Weather Icons").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_weather_animations_switch").assertIsDisplayed()
    }

    // =========================================================================
    // 4. WHAT'S NEW – STABLE UPDATE
    // =========================================================================

    @Test
    fun whatsNewDialog_displaysStableUpdateTitleAndExactFiveHighlights() {
        val expectedHighlights = listOf(
            "Improved app stability and performance.",
            "Fixed chainage display issues.",
            "Improved Project Management and navigation.",
            "Simplified Settings interface.",
            "General bug fixes and optimizations."
        )
        assertEquals(expectedHighlights, WhatsNewManager.SIMPLIFIED_FEATURES.map { it.title })

        composeRule.setContent {
            MyApplicationTheme {
                WhatsNewDialog(
                    versionName = "2.5.0",
                    features = WhatsNewManager.SIMPLIFIED_FEATURES,
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's New – Stable Update").assertIsDisplayed()
        expectedHighlights.forEach { bullet ->
            composeRule.onNodeWithText(bullet).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("whats_new_got_it_button").assertIsDisplayed()
    }
}
