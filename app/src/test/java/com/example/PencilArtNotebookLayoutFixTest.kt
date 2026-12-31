package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ui.AppTab
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.settings.SettingsDestination
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PencilArtSpacing
import org.junit.Assert.assertEquals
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
class PencilArtNotebookLayoutFixTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun assertCompactSettingsLayout(mode: String) {
        val vm = MainViewModel(app)
        vm.setThemeMode(mode)
        idleMain()

        composeRule.setContent {
            val activeMode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = activeMode) {
                SettingsScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_app_info_section").assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_name").assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_version").assertIsDisplayed()

        val titleBounds = composeRule.onNodeWithTag("settings_screen_title").getUnclippedBoundsInRoot()
        val appInfoBounds = composeRule.onNodeWithTag("settings_app_info_section").getUnclippedBoundsInRoot()
        val verticalGap = appInfoBounds.top - titleBounds.bottom

        assertTrue(
            "[$mode] Update card must not overlap Settings title (gap=$verticalGap)",
            verticalGap >= 0.dp
        )
        assertTrue(
            "[$mode] Excessive vertical gap below Settings toolbar (gap=$verticalGap)",
            verticalGap <= 32.dp
        )
    }

    @Test
    fun settingsScreen_pencilArtLight_rendersCompactToolbarAndFullUpdateCardWithoutGap() {
        assertCompactSettingsLayout("pencil_art")
    }

    @Test
    fun settingsScreen_pencilArtDark_rendersCompactToolbarAndFullUpdateCardWithoutGap() {
        assertCompactSettingsLayout("pencil_art_dark")
    }

    @Test
    fun gpsCoordinates_pencilArtDark_showsSwitchAndDraftingSliderCompactly() {
        val vm = MainViewModel(app)
        vm.setThemeMode("pencil_art_dark")
        idleMain()

        composeRule.setContent {
            val activeMode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = activeMode) {
                SettingsScreen(
                    viewModel = vm,
                    initialDestination = SettingsDestination.GPS_COORDINATES
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_show_coordinates").assertIsDisplayed()

        val titleBounds = composeRule.onNodeWithTag("settings_screen_title").getUnclippedBoundsInRoot()
        val switchBounds = composeRule.onNodeWithTag("switch_show_coordinates").getUnclippedBoundsInRoot()
        val gap = switchBounds.top - titleBounds.bottom

        assertTrue("Show GPS Coordinates must sit cleanly below toolbar (gap=$gap)", gap >= 0.dp)
        assertTrue("Excessive blank band above Show GPS Coordinates (gap=$gap)", gap <= 32.dp)

        // Verify PencilDraftingSlider is rendered with its semantic progress range tag
        composeRule
            .onNodeWithTag("slider_gps_coordinate_decimal_precision")
            .assertIsDisplayed()
        assertEquals(46.dp, PencilArtSpacing.ToolbarHeight)
    }

    @Test
    fun usageStatistics_fromSettingsInPencilArtDark_hidesSettingsAndShowsOpaqueOverlay() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setThemeMode("pencil_art_dark")
        vm.setTab(AppTab.SETTINGS)
        idleMain()

        composeRule.setContent {
            val activeMode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = activeMode) {
                MainScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToNode(hasTestTag("settings_usage_statistics_button"))
        composeRule.onNodeWithTag("settings_usage_statistics_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("usage_statistics_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_stats_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_stats_title").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_stats_date_range_selector").assertIsDisplayed()

        // Settings header must NOT remain visible in semantics while Usage Statistics is open
        composeRule.onNodeWithTag("settings_screen_title").assertDoesNotExist()

        // Returning from Usage Statistics restores Settings cleanly
        composeRule.onNodeWithTag("usage_stats_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_statistics_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
    }

    @Test
    fun normalLightAndDarkThemes_remainIsolatedAndRenderSettingsCleanly() {
        val vm = MainViewModel(app)
        vm.setThemeMode("dark")
        idleMain()

        composeRule.setContent {
            val activeMode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = activeMode) {
                SettingsScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_app_info_section").assertIsDisplayed()

        vm.setThemeMode("light")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_app_info_section").assertIsDisplayed()
    }
}
