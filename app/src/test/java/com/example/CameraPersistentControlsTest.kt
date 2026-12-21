package com.example

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.model.CaptureMode
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI tests for Feature C:
 * Ensures ALL Highway Functions (side, lane, activity, chainage, comment) and the
 * PHOTO | VIDEO | SCAN mode selector remain ALWAYS visible and accessible in both
 * portrait and landscape even when secondary controls auto-hide (initialControlsVisible = false).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraPersistentControlsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 250L) {
        composeTestRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitMinimalMode_alwaysShowsHighwayFunctionsAndModeSwitch() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("168+400")

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = false
                    )
                }
            }
        }
        advanceAndIdle()

        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("side_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("lane_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chainage_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("custom_comment_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mode_selector_video").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed()

        // Switching mode from the always-visible pill works
        composeTestRule.onNodeWithTag("mode_selector_video").performClick()
        advanceAndIdle()
        assertEquals(CaptureMode.VIDEO, viewModel.captureMode.value)
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeMinimalMode_alwaysShowsHighwayFunctionsAndModeSwitch() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("168+400")

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = false
                    )
                }
            }
        }
        advanceAndIdle()

        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_side_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_lane_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_activity_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_chainage_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_comment_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mode_selector_video").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed()

        // Switching mode works in landscape without opening expanded controls
        composeTestRule.onNodeWithTag("mode_selector_video").performClick()
        advanceAndIdle()
        assertEquals(CaptureMode.VIDEO, viewModel.captureMode.value)

        // Controls stay visible even while recording
        viewModel.onVideoRecordingStarted()
        advanceAndIdle()
        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        // Tapping mode switch while recording must not interrupt/switch mode
        composeTestRule.onNodeWithTag("mode_selector_photo").performClick()
        advanceAndIdle()
        assertEquals(CaptureMode.VIDEO, viewModel.captureMode.value)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape_keepsHighwayFunctionsAndModeSwitchAccessible() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = false
                    )
                }
            }
        }
        advanceAndIdle()

        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_side_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
    }
}
