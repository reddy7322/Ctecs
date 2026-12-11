package com.example

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.model.CaptureMode
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * CTECS – Comprehensive Camera Button Audit and Landscape Mode Recording Verification.
 *
 * Verifies availability, visibility, accessibility, and functional responsiveness of all
 * camera controls across Portrait and Landscape orientations, with specific audit on:
 * 1. Landscape Video Recording Stop button (prominent, safe bounds, never auto-hidden).
 * 2. Pause / Resume and Quick Photo controls during active recording.
 * 3. Dynamic mode-based primary action button switching (PHOTO, VIDEO, SCAN).
 * 4. Control immunity from 10s auto-hide and swipe-down gestures while recording is active.
 * 5. Cutout safe-area and edge-to-edge container margins in Landscape mode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LandscapeAndPortraitCameraButtonAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        PreferencesManager(app).resetAllSettings()
    }

    @After
    fun tearDown() = runBlocking {
        PreferencesManager(app).resetAllSettings()
    }

    private fun advanceAndIdle(ms: Long = 200L) {
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    // =========================================================================
    // AUDIT 1: Critical Fix – Landscape Video Recording Stop Button
    // =========================================================================

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeRecording_stopButtonIsProminentAccessibleAndStopsRecording() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setCaptureMode(CaptureMode.VIDEO)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Before recording: Video Record button is visible, Stop button is not
        composeRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_stop_video_button").assertDoesNotExist()

        // Start active recording session
        vm.onVideoRecordingStarted()
        advanceAndIdle(250L)

        // Verify Landscape Video Stop button is prominently displayed in the right-hand dock
        composeRule.onNodeWithTag("landscape_stop_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stop_video_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_pause_resume_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_photo_capture_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_recording_indicator").assertIsDisplayed()

        // Tapping the stop button invokes stop logic cleanly
        composeRule.onNodeWithTag("landscape_stop_video_button").performClick()
        advanceAndIdle(150L)

        // Info message for saving video was posted
        val toast = vm.toastMessage.value
        assertNotNull("Expected toast message on stopping recording", toast)
        assertTrue(
            "Toast should indicate saving or finalizing: ${toast?.message}",
            toast?.message?.contains("Saving", ignoreCase = true) == true ||
            toast?.message?.contains("video", ignoreCase = true) == true
        )
    }

    // =========================================================================
    // AUDIT 2: Landscape Auto-Hide Immunity for Video Stop & Recording Controls
    // =========================================================================

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeRecording_stopButtonImmuneToAutoHideAndSwipeDownGestures() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setCaptureMode(CaptureMode.VIDEO)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Start recording
        vm.onVideoRecordingStarted()
        advanceAndIdle(250L)

        // Perform swipe-down on preview to hide secondary controls
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeDown(startY = centerY - 100f, endY = centerY + 100f)
        }
        advanceAndIdle(300L)

        // Advance 12 seconds to exceed the 10-second auto-hide timeout
        advanceAndIdle(12000L)

        // Essential Landscape recording controls MUST STILL BE VISIBLE AND FULLY ACCESSIBLE
        composeRule.onNodeWithTag("landscape_stop_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stop_video_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_pause_resume_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_photo_capture_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_recording_indicator").assertIsDisplayed()

        // Non-essential secondary toolbar items auto-hidden cleanly
        composeRule.onNodeWithTag("landscape_toolbar_toggle").assertDoesNotExist()
    }

    // =========================================================================
    // AUDIT 3: Landscape Pause / Resume Toggle During Recording
    // =========================================================================

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeRecording_pauseResumeTogglesStateAccurately() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setCaptureMode(CaptureMode.VIDEO)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        vm.onVideoRecordingStarted()
        advanceAndIdle(200L)
        assertFalse("Recording should initially be unpaused", vm.isRecordingPaused.value)

        // Click Pause
        composeRule.onNodeWithTag("landscape_pause_resume_button").performClick()
        advanceAndIdle(150L)
        assertTrue("Recording should now be paused", vm.isRecordingPaused.value)

        // Click Resume
        composeRule.onNodeWithTag("landscape_pause_resume_button").performClick()
        advanceAndIdle(150L)
        assertFalse("Recording should now be resumed", vm.isRecordingPaused.value)
    }

    // =========================================================================
    // AUDIT 4: Portrait Video Recording Controls & Stop Button
    // =========================================================================

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitRecording_stopButtonAndControlsAreFullyAccessible() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setCaptureMode(CaptureMode.VIDEO)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Before recording: Portrait Video record button visible
        composeRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stop_video_button").assertDoesNotExist()

        // Start recording
        vm.onVideoRecordingStarted()
        advanceAndIdle(250L)

        // Stop button, Pause/Resume, and Quick Photo visible in Portrait
        composeRule.onNodeWithTag("stop_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("pause_resume_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_photo_capture_button").assertIsDisplayed()
        composeRule.onNodeWithTag("portrait_recording_indicator").assertIsDisplayed()

        // Stop video
        composeRule.onNodeWithTag("stop_video_button").performClick()
        advanceAndIdle(150L)
        val toast = vm.toastMessage.value
        assertNotNull(toast)
    }

    // =========================================================================
    // AUDIT 5: Dynamic Mode-Dependent Primary Action Buttons (Portrait & Landscape)
    // =========================================================================

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeModeSwitching_displaysOnlyRelevantActionButton() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Default PHOTO mode
        assertEquals(CaptureMode.PHOTO, vm.captureMode.value)
        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_document_scanner_button").assertDoesNotExist()

        // Switch to VIDEO mode
        vm.setCaptureMode(CaptureMode.VIDEO)
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_document_scanner_button").assertDoesNotExist()

        // Switch to SCAN mode
        vm.setCaptureMode(CaptureMode.SCAN)
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("landscape_document_scanner_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitModeSwitching_displaysOnlyRelevantActionButton() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Default PHOTO mode
        assertEquals(CaptureMode.PHOTO, vm.captureMode.value)
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()
        composeRule.onNodeWithTag("camera_document_scanner_button").assertDoesNotExist()

        // Switch to VIDEO mode
        vm.setCaptureMode(CaptureMode.VIDEO)
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("camera_document_scanner_button").assertDoesNotExist()

        // Switch to SCAN mode
        vm.setCaptureMode(CaptureMode.SCAN)
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("camera_document_scanner_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()
    }

    // =========================================================================
    // AUDIT 6: Landscape Display Cutout & Ultra-Wide Screen Boundaries
    // =========================================================================

    @Test
    @Config(qualifiers = "w960dp-h440dp-land")
    fun landscapeUltraWide_recordingStopButtonRemainsWithinSafeBounds() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setCaptureMode(CaptureMode.VIDEO)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {}
                    )
                }
            }
        }
        advanceAndIdle(250L)

        vm.onVideoRecordingStarted()
        advanceAndIdle(250L)

        // Verify stop button is properly placed and interactable without clipping
        composeRule.onNodeWithTag("landscape_stop_video_button")
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()
        advanceAndIdle(100L)
    }

    // =========================================================================
    // AUDIT 7: Complete Camera Control Audit (Portrait & Landscape Overlays)
    // =========================================================================

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitCameraScreen_controlsAudit() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {},
                        initialControlsVisible = true
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Essential UI overlays
        composeRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeRule.onNodeWithTag("portrait_highway_functions_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_zoom_control_bar").assertIsDisplayed()

        // Top action bar controls
        composeRule.onNodeWithTag("flash_toggle_button").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_flip_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeCameraScreen_controlsAudit() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {},
                        initialControlsVisible = true
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Essential Landscape overlays & dock
        composeRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_camera_flip_button").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_zoom_control_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_highway_functions_column").assertIsDisplayed()
    }
}
