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
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MainViewModel
import com.example.ui.camera.CAMERA_CONTROLS_AUTO_HIDE_TIMEOUT_MS
import com.example.ui.camera.CameraScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraMinimalUiAndAutoHideTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 200L) {
        composeTestRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()
    }

    private fun performPreviewDoubleTap() {
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            down(center)
            advanceEventTime(30L)
            up()
            advanceEventTime(110L)
            down(center)
            advanceEventTime(30L)
            up()
        }
        advanceAndIdle(350L)
    }

    private fun performPreviewSingleTap() {
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            down(center)
            advanceEventTime(30L)
            up()
        }
        advanceAndIdle(450L)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitDefaultMinimalMode_hidesSecondaryControlsAndCalibrationCards_keepsShutterAndRecordVisible() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("170+000")

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Default timeout must be exactly 10 seconds
        assertEquals(10_000L, CAMERA_CONTROLS_AUTO_HIDE_TIMEOUT_MS)

        // Essential minimal mode controls must be visible on initial launch
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()

        // Smart Calibration Active cards & banners must be completely removed
        composeTestRule.onNodeWithTag("smart_minimap_calibration_hud").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_calibration_auto_reuse_banner").assertDoesNotExist()

        // Live timestamp & chainage HUD and compact Document Scanner shortcut stay visible in minimal mode
        composeTestRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("camera_document_scanner_button").assertIsDisplayed()

        // Secondary UI controls must be hidden initially in minimal mode
        composeTestRule.onNodeWithTag("flash_toggle_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("recent_thumbnail_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("gps_sim_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("portrait_minimap_preview").assertDoesNotExist()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertDoesNotExist()

        // Single tap must NOT reveal controls
        performPreviewSingleTap()
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()

        // Underlying calibration / chainage engine continues working in the background
        assertEquals("170+000", viewModel.createCurrentSnapshot().matchResult.chainage?.format())
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitDoubleTap_revealsAllControls_resets10sTimerOnInteraction_andAutoHidesAfterInactivity() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("170+000")
        val initialFrontCamera = viewModel.isFrontCamera.value

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Double-tap preview reveals all existing controls without flipping camera
        performPreviewDoubleTap()
        assertEquals(initialFrontCamera, viewModel.isFrontCamera.value)

        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("gps_sim_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertIsDisplayed()

        // Smart Calibration Active cards must remain removed even when expanded
        composeTestRule.onNodeWithTag("smart_minimap_calibration_hud").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_calibration_auto_reuse_banner").assertDoesNotExist()

        // Advance 6 seconds (below 10s timeout) -> controls still visible
        advanceAndIdle(6_000L)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()

        // Interact with a visible control -> resets 10s inactivity timer
        composeTestRule.onNodeWithTag("flash_toggle_button").performClick()
        advanceAndIdle(200L)

        // Advance 6 seconds after interaction (12.2s total since double-tap, only 6.2s since click) -> still visible
        advanceAndIdle(6_000L)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()

        // Advance past remaining 4 seconds + exit animation -> auto-hides secondary controls
        advanceAndIdle(4_500L)
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("recent_thumbnail_button").assertDoesNotExist()

        // Capture buttons, scanner shortcut & live timestamp/chainage HUD remain visible after auto-hide
        composeTestRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("camera_document_scanner_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitAutoHide_pausesWhileSettingsPanelIsOpen() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("175+000")

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Reveal controls and open the Quick Settings panel
        performPreviewDoubleTap()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        // Advance well beyond 10 seconds while settings popup is open -> must NOT auto-hide
        advanceAndIdle(15_000L)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeMinimalMode_doubleTapReveal_and10sAutoHide_preservesEssentialCaptureControls() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("182+000")

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Minimal mode in Landscape shows preview, Shutter, Video Record, Scanner shortcut & live Timestamp/Chainage HUD
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_document_scanner_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()

        // Secondary landscape controls & calibration cards hidden
        composeTestRule.onNodeWithTag("smart_minimap_calibration_hud").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_calibration_auto_reuse_banner").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_toolbar_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_gallery_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_camera_flip_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_tune_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertDoesNotExist()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertDoesNotExist()

        // Double-tap reveals all landscape controls
        performPreviewDoubleTap()
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_toolbar_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_camera_flip_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_tune_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertIsDisplayed()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("smart_minimap_calibration_hud").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_calibration_auto_reuse_banner").assertDoesNotExist()

        // Auto-hide after 10 seconds of inactivity
        advanceAndIdle(10_500L)
        composeTestRule.onNodeWithTag("landscape_toolbar_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_gallery_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_camera_flip_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_tune_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertDoesNotExist()

        // Shutter and Video Record remain visible
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun activeVideoRecording_keepsRecordingIndicatorAndControlsVisibleThroughAutoHide() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("170+500")
        viewModel.onVideoRecordingStarted()

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // In minimal mode while recording: REC indicator, Stop, Pause/Resume & Quick Photo stay visible
        assertTrue(viewModel.isRecording.value)
        composeTestRule.onNodeWithTag("portrait_recording_indicator").assertIsDisplayed()
        composeTestRule.onNodeWithTag("stop_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pause_resume_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_photo_capture_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()

        // Double-tap reveals secondary controls without interrupting recording
        performPreviewDoubleTap()
        assertTrue(viewModel.isRecording.value)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_recording_indicator").assertIsDisplayed()

        // After 10s auto-hide: secondary controls hide, recording continues uninterrupted & controls stay visible
        advanceAndIdle(10_500L)
        assertTrue(viewModel.isRecording.value)
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("portrait_recording_indicator").assertIsDisplayed()
        composeTestRule.onNodeWithTag("stop_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pause_resume_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_photo_capture_button").assertIsDisplayed()

        viewModel.onVideoRecordingStopped()
        assertFalse(viewModel.isRecording.value)
    }
}
