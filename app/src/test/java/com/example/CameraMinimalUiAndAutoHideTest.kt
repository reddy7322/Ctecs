package com.example

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.example.model.CaptureMode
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

    private fun performPreviewSwipeUp() {
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeUp(
                startY = centerY + 120f,
                endY = centerY - 140f
            )
        }
        advanceAndIdle(250L)
    }

    private fun performPreviewSwipeDown() {
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeDown(
                startY = centerY - 120f,
                endY = centerY + 140f
            )
        }
        advanceAndIdle(250L)
    }

    private fun performPreviewDoubleTap() {
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            down(Offset(centerX * 0.6f, centerY))
            advanceEventTime(25L)
            up()
            advanceEventTime(90L)
            down(Offset(centerX * 0.6f, centerY))
            advanceEventTime(25L)
            up()
        }
        advanceAndIdle(300L)
    }

    private fun performPreviewSingleTap() {
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            down(Offset(centerX * 0.6f, centerY))
            advanceEventTime(30L)
            up()
        }
        advanceAndIdle(250L)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitDefaultMinimalMode_hidesSecondaryControls_andShowsSinglePhotoShutter() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("170+000")
        val initialFront = viewModel.isFrontCamera.value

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

        // App opens in Photo mode with ONLY Photo shutter & live timestamp HUD visible
        assertEquals(CaptureMode.PHOTO, viewModel.captureMode.value)
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("camera_document_scanner_button").assertDoesNotExist()

        // Flashlight icon must ALWAYS remain visible even in minimal mode
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
        // Secondary UI controls must be hidden initially in minimal mode
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("gps_sim_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertDoesNotExist()

        // Single tap & double-tap must NOT reveal controls or switch camera
        performPreviewSingleTap()
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("camera_focus_indicator").assertIsDisplayed()

        performPreviewDoubleTap()
        assertEquals(initialFront, viewModel.isFrontCamera.value)
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()

        // Underlying calibration / chainage engine continues working in the background
        assertEquals("170+000", viewModel.createCurrentSnapshot().matchResult.chainage?.format())
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitSwipeUp_revealsAllControls_resets10sTimerOnInteraction_andSwipeDownHidesImmediately() {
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

        // Middle-screen swipe-up reveals all expanded controls including 3-way mode selector
        performPreviewSwipeUp()

        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("gps_sim_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertIsDisplayed()

        // Advance 6 seconds (below 10s timeout) -> controls still visible
        advanceAndIdle(6_000L)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()

        // Interact with a visible control -> resets 10s inactivity timer
        composeTestRule.onNodeWithTag("audio_toggle_button").performClick()
        advanceAndIdle(200L)

        // Advance 6 seconds after interaction -> still visible
        advanceAndIdle(6_000L)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()

        // Advance past remaining 4 seconds -> auto-hides secondary controls cleanly, keeps flashlight always visible
        advanceAndIdle(4_500L)
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_highway_functions_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()

        // Swipe up again -> swipe down hides controls immediately without waiting 10 seconds
        performPreviewSwipeUp()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        performPreviewSwipeDown()
        composeTestRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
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

        // Swipe up to reveal controls and open Quick Settings panel
        performPreviewSwipeUp()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        // Advance well beyond 10 seconds while settings popup is open -> must NOT auto-hide
        advanceAndIdle(15_000L)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeMinimalMode_swipeUpReveal_swipeDownHide_and10sAutoHide_preservesActiveModeButton() {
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

        // Minimal mode in Landscape shows preview, single active Photo Shutter & live Timestamp/Chainage HUD
        composeTestRule.onNodeWithTag("camera_preview_gesture_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_document_scanner_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()

        // Secondary landscape controls hidden initially
        composeTestRule.onNodeWithTag("landscape_toolbar_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()

        // Middle-screen swipe-up reveals all landscape controls & mode selector
        performPreviewSwipeUp()
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_toolbar_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_camera_flip_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_tune_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_highway_functions_column").assertIsDisplayed()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeTestRule.onNodeWithTag("zoom_preset_1").assertIsDisplayed()

        // Select VIDEO mode in landscape -> swaps shutter to Video Record and persists past auto-hide
        composeTestRule.onNodeWithTag("mode_selector_video").performClick()
        advanceAndIdle(150L)
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertDoesNotExist()

        // Auto-hide after 10 seconds of inactivity
        advanceAndIdle(10_500L)
        composeTestRule.onNodeWithTag("landscape_toolbar_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun activeVideoRecording_keepsRecordingIndicatorAndControlsVisibleThroughAutoHideAndSwipeDown() {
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

        // Swipe-up reveals secondary controls without interrupting recording
        performPreviewSwipeUp()
        assertTrue(viewModel.isRecording.value)
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()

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
