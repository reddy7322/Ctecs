package com.example

import android.app.Application
import android.os.Looper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.data.PreferencesManager
import com.example.ui.AppTab
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.SmartHighwayToolsScreen
import com.example.update.WhatsNewManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class ToolsRedesignAndSwipeNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        WhatsAppCommunityInvitationManager(app).markShownToday()
        WhatsNewManager(app).markCurrentVersionAsSeen()
        PreferencesManager(app).clearRecentHighwayToolIds()
        PreferencesManager.awaitPendingWrites()
        PreferencesManager.clearMemoryCacheForProcessRestart()
    }

    private fun advanceAndIdle(ms: Long = 350L) {
        if (ms > 0L) {
            composeRule.mainClock.advanceTimeBy(ms)
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun toolsScreen_titleIsTools_sectionsOrdered_andRecentlyUsedHiddenWhenEmpty() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        var navigatedToSurvey = false
        var navigatedToNotes = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onNavigateToSurvey = { navigatedToSurvey = true },
                    onNavigateToNotes = { navigatedToNotes = true }
                )
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        // 1. Heading renamed cleanly to "Tools" ("Highway Tools" heading removed)
        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()
        composeRule.onNodeWithText("Tools").assertIsDisplayed()
        composeRule.onAllNodesWithText("Highway Tools").assertCountEquals(0)

        // 2. Quick Access + All Highway Tools visible, Recently Used completely hidden when empty
        val quickHeadingBounds = composeRule.onNodeWithTag("tools_section_quick_access")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onAllNodesWithTag("tools_section_recently_used").assertCountEquals(0)
        composeRule.onAllNodesWithText("Recently Used").assertCountEquals(0)

        val allToolsHeadingBounds = composeRule.onNodeWithTag("tools_section_all_tools")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Quick Access must appear above All Highway Tools",
            quickHeadingBounds.top < allToolsHeadingBounds.top
        )

        // 3. Quick Access contains KMZ, Survey, Notes in one row
        val kmzBounds = composeRule.onNodeWithTag("tool_card_kmz_kml_converter")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val surveyBounds = composeRule.onNodeWithTag("quick_access_survey")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val notesBounds = composeRule.onNodeWithTag("quick_access_notes")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(kotlin.math.abs(kmzBounds.top.value - surveyBounds.top.value) < 2f)
        assertTrue(kotlin.math.abs(surveyBounds.top.value - notesBounds.top.value) < 2f)

        // 4. All 25 remaining tools present, KMZ excluded from All Highway Tools, no old subtitles/descriptions
        val expectedToolIds = listOf(
            "chainage_calc", "distance_gradient_calc", "curve_calc", "level_calc",
            "area_calc", "volume_calc", "earthwork_eng", "pavement_layers",
            "tack_coat_test", "prime_coat_test", "concrete_calc", "steel_calc",
            "joint_calc", "drainage_culverts", "soil_lab_tests", "aggregate_tests",
            "bitumen_tests", "asphalt_plant_qc", "safety_inspection", "qc_register",
            "road_furniture", "equipment_prod", "unit_converter", "site_utilities",
            "standards_library"
        )
        expectedToolIds.forEach { toolId ->
            composeRule.onNodeWithTag("tool_card_$toolId")
                .performScrollTo()
                .assertIsDisplayed()
        }

        // Old KMZ card title and subtitles must not be shown anywhere on Tools overview
        composeRule.onAllNodesWithText("KMZ / KML Converter").assertCountEquals(0)
        composeRule.onAllNodes(hasText("Distance, offset & station generator", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(hasText("Single centreline, global chainage", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(hasText("MoRTH 300–800 Clauses", substring = true)).assertCountEquals(0)

        // Quick Access actions open Survey and Notes cleanly without polluting Recently Used
        composeRule.onNodeWithTag("quick_access_survey").performScrollTo().performClick()
        assertTrue(navigatedToSurvey)
        composeRule.onNodeWithTag("quick_access_notes").performScrollTo().performClick()
        assertTrue(navigatedToNotes)
        assertTrue(vm.recentHighwayToolIds.value.isEmpty())
    }

    @Test
    fun toolsScreen_recentlyUsedMruDeduplicatesCapsAtSixAndPersistsAcrossRestart() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        fun openAndReturn(toolId: String) {
            composeRule.onNodeWithTag("tool_card_$toolId")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onNodeWithTag("tools_back_button")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
        }

        // Open 3 tools and verify MRU order
        openAndReturn("chainage_calc")
        openAndReturn("curve_calc")
        openAndReturn("level_calc")
        assertEquals(listOf("level_calc", "curve_calc", "chainage_calc"), vm.recentHighwayToolIds.value)

        // Reopening chainage_calc moves it to front with no duplicate
        openAndReturn("chainage_calc")
        assertEquals(listOf("chainage_calc", "level_calc", "curve_calc"), vm.recentHighwayToolIds.value)

        // Verify section ordering: Quick Access < Recently Used < All Highway Tools
        val quickBounds = composeRule.onNodeWithTag("tools_section_quick_access")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val recentBounds = composeRule.onNodeWithTag("tools_section_recently_used")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val allToolsBounds = composeRule.onNodeWithTag("tools_section_all_tools")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(quickBounds.top < recentBounds.top)
        assertTrue(recentBounds.top < allToolsBounds.top)

        // Open 4 more distinct tools -> total 7 opened -> capped at 6 (curve_calc evicted)
        openAndReturn("area_calc")
        openAndReturn("volume_calc")
        openAndReturn("earthwork_eng")
        openAndReturn("pavement_layers")

        val expectedSix = listOf(
            "pavement_layers",
            "earthwork_eng",
            "volume_calc",
            "area_calc",
            "chainage_calc",
            "level_calc"
        )
        assertEquals(expectedSix, vm.recentHighwayToolIds.value)

        // Opening KMZ quick access must never enter Recently Used
        composeRule.onNodeWithTag("tool_card_kmz_kml_converter").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("global_chainage_correction_screen").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        assertEquals(expectedSix, vm.recentHighwayToolIds.value)

        // Excluded IDs rejected
        vm.recordRecentHighwayToolUsage("kmz_kml_converter")
        vm.recordRecentHighwayToolUsage("survey")
        vm.recordRecentHighwayToolUsage("notes")
        vm.recordRecentHighwayToolUsage("")
        assertEquals(expectedSix, vm.recentHighwayToolIds.value)

        // Flush DataStore writes, clear memory cache, recreate ViewModel to verify process-restart persistence
        runBlocking { PreferencesManager.awaitPendingWrites() }
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val restartedVm = MainViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(expectedSix, restartedVm.recentHighwayToolIds.value)
        assertFalse(restartedVm.recentHighwayToolIds.value.contains("curve_calc"))
    }

    @Test
    fun mainScreen_homeBottomSwipeUp_opensTools_andBackSlidesDownPreservingHome() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.beginnerGuideController.skipWelcome()
        vm.dismissWhatsNew()
        vm.setTab(AppTab.HOME)
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MyApplicationTheme(themeMode = "dark") {
                MainScreen(viewModel = vm)
            }
        }
        advanceAndIdle(600L)

        composeRule.onNodeWithTag("home_card_project").assertIsDisplayed()
        composeRule.onNodeWithTag("home_interactive_map_container").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()

        // 1. Swiping up on upper Home card or MiniMap must NOT trigger Tools
        composeRule.onNodeWithTag("home_interactive_map_container").performTouchInput {
            swipeUp(startY = bottom, endY = top, durationMillis = 120)
        }
        advanceAndIdle(200L)
        assertEquals(AppTab.HOME, vm.currentTab.value)
        composeRule.onAllNodesWithTag("tools_transition_overlay").assertCountEquals(0)

        // 2. Small slow upward drag below commit threshold returns back to Home without opening Tools
        composeRule.onNodeWithTag("home_bottom_swipe_zone").performTouchInput {
            down(center)
            moveBy(Offset(0f, -35f), delayMillis = 250L)
            moveBy(Offset(0f, -15f), delayMillis = 250L)
            up()
        }
        advanceAndIdle(400L)
        assertEquals(AppTab.HOME, vm.currentTab.value)
        composeRule.onAllNodesWithTag("tools_transition_overlay").assertCountEquals(0)

        // 3. Deliberate upward swipe from bottom swipe zone commits to Tools
        composeRule.onNodeWithTag("home_bottom_swipe_zone").performTouchInput {
            swipeUp(
                startY = bottomCenter.y,
                endY = bottomCenter.y - 420f,
                durationMillis = 140
            )
        }
        advanceAndIdle(450L)

        assertEquals(AppTab.HIGHWAY_TOOLS, vm.currentTab.value)
        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()
        composeRule.onNodeWithText("Tools").assertIsDisplayed()

        // 4. System Back animates Tools back down and keeps Home intact
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        advanceAndIdle(450L)

        assertEquals(AppTab.HOME, vm.currentTab.value)
        composeRule.onAllNodesWithTag("tools_transition_overlay").assertCountEquals(0)
        composeRule.onNodeWithTag("home_card_project").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()
    }

    @Test
    fun mainScreen_homeHidesQuickActionCards_andSwipeUpToQuickAccessSurveyNotes_backReturnsCleanlyAndBottomNavWorks() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.beginnerGuideController.skipWelcome()
        vm.dismissWhatsNew()
        vm.setTab(AppTab.HOME)
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MyApplicationTheme(themeMode = "dark") {
                MainScreen(viewModel = vm)
            }
        }
        advanceAndIdle(600L)

        // Verify Survey - Tools - Notes cards are removed from Home Page
        composeRule.onAllNodesWithTag("home_btn_survey").assertCountEquals(0)
        composeRule.onAllNodesWithTag("home_btn_tools").assertCountEquals(0)
        composeRule.onAllNodesWithTag("home_btn_notes").assertCountEquals(0)
        composeRule.onNodeWithTag("home_tools_swipe_handle").assertIsDisplayed()

        // Swipe up from Home bottom edge -> opens Tools
        composeRule.onNodeWithTag("home_bottom_swipe_zone").performTouchInput {
            swipeUp(
                startY = center.y,
                endY = center.y - 420f,
                durationMillis = 140
            )
        }
        advanceAndIdle(450L)
        assertEquals(AppTab.HIGHWAY_TOOLS, vm.currentTab.value)
        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()

        // Quick Access -> Survey -> Back returns to Tools
        composeRule.onNodeWithTag("quick_access_survey").performClick()
        advanceAndIdle(300L)
        assertEquals(AppTab.SURVEY, vm.currentTab.value)

        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        advanceAndIdle(300L)
        assertEquals(AppTab.HIGHWAY_TOOLS, vm.currentTab.value)
        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()

        // Quick Access -> Notes -> Back returns to Tools
        composeRule.onNodeWithTag("quick_access_notes").performClick()
        advanceAndIdle(300L)
        assertEquals(AppTab.SMART_NOTES, vm.currentTab.value)

        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        advanceAndIdle(300L)
        assertEquals(AppTab.HIGHWAY_TOOLS, vm.currentTab.value)
        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()

        // Top Back arrow on Tools slides cleanly back to Home
        composeRule.onNodeWithTag("tools_back_button").performClick()
        advanceAndIdle(450L)
        assertEquals(AppTab.HOME, vm.currentTab.value)
        composeRule.onNodeWithTag("home_card_project").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()

        // Bottom navigation destinations remain unaffected
        composeRule.onNodeWithTag("nav_item_photos").assertIsDisplayed().performClick()
        advanceAndIdle(300L)
        assertEquals(AppTab.PHOTOS, vm.currentTab.value)
    }

    @Test
    fun toolsScreen_quickAccessNewEntriesOpenDedicatedToolsAndAreExcludedFromRecentAndAllTools() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        // 1. All 4 new Quick Access entries appear cleanly inside Quick Access (with icons + names only, no extra descriptions)
        listOf(
            "quick_access_simple_calculator" to "Calculator",
            "quick_access_scientific_calculator" to "S.Calculator",
            "quick_access_animated_smart_compass" to "Compass",
            "quick_access_camera_tools" to "Camera Tools"
        ).forEach { (tag, title) ->
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText(title).assertIsDisplayed()
        }

        // Verify none of the 4 Quick Access IDs exist inside All Highway Tools
        listOf(
            "tool_card_simple_calculator",
            "tool_card_scientific_calculator",
            "tool_card_animated_smart_compass",
            "tool_card_camera_tools"
        ).forEach { missingAllToolsTag ->
            composeRule.onAllNodesWithTag(missingAllToolsTag).assertCountEquals(0)
        }

        // 2. Simple Calculator opens in STANDARD mode and calculates accurately using shared engine
        composeRule.onNodeWithTag("quick_access_simple_calculator").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("simple_calculator_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("calculator_mode_badge").assertIsDisplayed()
        composeRule.onNodeWithText("STANDARD").assertIsDisplayed()
        composeRule.onNodeWithTag("calc_key_7").performClick()
        composeRule.onNodeWithTag("calc_key_add").performClick()
        composeRule.onNodeWithTag("calc_key_5").performClick()
        composeRule.onNodeWithTag("calc_key_eq").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calculator_result_text").assertIsDisplayed()
        assertEquals(
            "12",
            composeRule.onNodeWithTag("calculator_result_text")
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .joinToString("") { it.text }
        )
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()

        // 3. Scientific Calculator opens in SCIENTIFIC mode and evaluates trig/log functions via shared engine
        composeRule.onNodeWithTag("quick_access_scientific_calculator").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("scientific_calculator_screen").assertIsDisplayed()
        composeRule.onNodeWithText("SCIENTIFIC").assertIsDisplayed()
        composeRule.onNodeWithTag("calc_key_sin").performClick()
        composeRule.onNodeWithTag("calc_key_3").performClick()
        composeRule.onNodeWithTag("calc_key_0").performClick()
        composeRule.onNodeWithTag("calc_key_eq").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "0.5",
            composeRule.onNodeWithTag("calculator_result_text")
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .joinToString("") { it.text }
        )
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()

        // 4. Animated Smart Compass opens, displays dial, reuses MainViewModel.compassState, and returns cleanly
        composeRule.onNodeWithTag("quick_access_animated_smart_compass").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("animated_smart_compass_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_compass_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_compass_lock_bearing_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()

        // 5. Camera Tools opens single hub exposing Height Calculator, Distance Calculator & other measurement utilities
        composeRule.onNodeWithTag("quick_access_camera_tools").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_tools_hub_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_height_result_box").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_util_tab_distance").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_distance_result_box").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_util_tab_clinometer").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slope, Grade & Horizon Clinometer").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_util_tab_width_span").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Horizontal Width & Span Sweep").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()

        // 6. None of the 4 Quick Access tools pollute Recently Used
        vm.recordRecentHighwayToolUsage("simple_calculator")
        vm.recordRecentHighwayToolUsage("scientific_calculator")
        vm.recordRecentHighwayToolUsage("animated_smart_compass")
        vm.recordRecentHighwayToolUsage("camera_tools")
        assertTrue(vm.recentHighwayToolIds.value.isEmpty())
        composeRule.onAllNodesWithTag("tools_section_recently_used").assertCountEquals(0)
    }

    @Test
    fun quickAccessEngines_trigonometryAndCalculationsAreAccurate() {
        val trig = com.example.ui.tools.QuickAccessCalculatorEngine.evaluate("2*cos(60)+sqrt(81)", useDegrees = true)
            as com.example.ui.tools.QuickAccessCalculatorEngine.EvalResult.Success
        assertEquals(10.0, trig.value, 1e-6)

        val fact = com.example.ui.tools.QuickAccessCalculatorEngine.evaluate("5!+10%")
            as com.example.ui.tools.QuickAccessCalculatorEngine.EvalResult.Success
        assertEquals(120.1, fact.value, 1e-6)

        val height = com.example.ui.tools.CameraMeasurementEngine.calculateHeightSingleAngle(
            horizontalDistanceM = 20.0,
            cameraHeightM = 1.5,
            topAngleDeg = 45.0
        )
        assertEquals(21.5, height.heightMeters, 1e-4)

        val dist = com.example.ui.tools.CameraMeasurementEngine.calculateDistanceFromDepressionAngle(
            cameraHeightM = 2.0,
            depressionAngleDeg = 45.0
        )
        assertEquals(2.0, dist.horizontalDistanceMeters, 1e-4)

        val deltaWrap = com.example.ui.tools.SmartCompassMath.shortestAngleDelta(355f, 5f)
        assertEquals(10f, deltaWrap, 1e-4f)
    }
}
