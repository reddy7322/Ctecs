package com.example

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.model.CaptureMode
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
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
@Config(sdk = [33])
class CameraSmartGesturesAndDynamicShutterTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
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

    private fun swipeUpFromMiddlePreview() {
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeUp(
                startY = centerY + 130f,
                endY = centerY - 130f
            )
        }
        advanceAndIdle(220L)
    }

    private fun swipeDownFromMiddlePreview() {
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeDown(
                startY = centerY - 130f,
                endY = centerY + 130f
            )
        }
        advanceAndIdle(220L)
    }

    // =========================================================================
    // Scenario 1 & 2: Portrait & Landscape Timestamp Tap -> Camera Focus Only
    //                 (ZERO manual chainage popup / settings opened)
    // =========================================================================
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitTimestampTap_focusesCameraDirectlyWithoutOpeningAnyPopup() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setManualChainage("142+350")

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

        composeRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_focus_indicator").assertDoesNotExist()

        // Tap directly on the timestamp overlay card
        composeRule.onNodeWithTag("portrait_timestamp_card").performTouchInput {
            click(center)
        }
        advanceAndIdle(120L)

        // Autofocus reticle appears at tapped point & NO chainage/settings modal opens
        composeRule.onNodeWithTag("camera_focus_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_management_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("portrait_timestamp_card").assertIsDisplayed()
        assertFalse(vm.showManualChainageDialog.value)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeTimestampTap_focusesCameraDirectlyWithoutOpeningAnyPopup() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setManualChainage("155+900")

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

        composeRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_focus_indicator").assertDoesNotExist()

        // Tap directly on Landscape timestamp overlay
        composeRule.onNodeWithTag("landscape_timestamp_overlay").performTouchInput {
            click(center)
        }
        advanceAndIdle(120L)

        // Focus indicator triggers cleanly with zero popups
        composeRule.onNodeWithTag("camera_focus_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_management_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()
        assertFalse(vm.showManualChainageDialog.value)
    }

    // =========================================================================
    // Scenario 3, 4, 5, 6: Swipe-Up Reveal, 10s Auto-Hide, Swipe-Down Immediate Hide,
    //                      Zero Double-Tap Anywhere
    // =========================================================================
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun middleSwipeUpAndDown_andZeroDoubleTapAnywhere() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        val initialFront = vm.isFrontCamera.value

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

        // Rapid double-tap on middle preview triggers ONLY focus, NEVER controls & NEVER switches camera
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            down(Offset(centerX * 0.55f, centerY))
            advanceEventTime(20L)
            up()
            advanceEventTime(80L)
            down(Offset(centerX * 0.55f, centerY))
            advanceEventTime(20L)
            up()
        }
        advanceAndIdle(250L)
        assertEquals(initialFront, vm.isFrontCamera.value)
        composeRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_button").assertDoesNotExist()

        // Middle swipe-up reveals expanded controls + mode selector
        swipeUpFromMiddlePreview()
        composeRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom_preset_1").assertIsDisplayed()

        // Right-edge swipe does not fight or trigger photo shutter capture
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipe(
                start = Offset(width * 0.90f, centerY + 120f),
                end = Offset(width * 0.90f, centerY - 120f),
                durationMillis = 160L
            )
        }
        advanceAndIdle(120L)
        assertFalse(vm.isCapturing.value)

        // Middle swipe-down hides controls immediately without waiting 10s
        swipeDownFromMiddlePreview()
        composeRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 7, 8, 9, 10, 11, 12: Default Photo Launch, Dynamic Single Shutter
    //                               (PHOTO | VIDEO | SCAN), Persist Across 10s Auto-Hide,
    //                               Scanner Launch & Active Recording Safety
    // =========================================================================
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitDynamicModeSelector_switchesSingleShutter_persistsAcrossAutoHide_andLaunchesScan() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        var scannerOpened = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {},
                        onOpenDocumentScanner = { scannerOpened = true }
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Opens in PHOTO mode by default showing ONLY Photo shutter
        assertEquals(CaptureMode.PHOTO, vm.captureMode.value)
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()
        composeRule.onNodeWithTag("camera_document_scanner_button").assertDoesNotExist()

        // Swipe up -> select VIDEO -> only Video button appears -> wait 10.5s auto-hide -> Video stays active
        swipeUpFromMiddlePreview()
        composeRule.onNodeWithTag("mode_selector_video").performClick()
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("camera_document_scanner_button").assertDoesNotExist()

        advanceAndIdle(10_500L)
        composeRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertDoesNotExist()

        // Swipe up -> select SCAN -> only Scan action button appears -> persists after auto-hide & launches scanner
        swipeUpFromMiddlePreview()
        composeRule.onNodeWithTag("mode_selector_scan").performClick()
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("camera_document_scanner_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()

        advanceAndIdle(10_500L)
        composeRule.onNodeWithTag("camera_document_scanner_button").assertIsDisplayed().performClick()
        advanceAndIdle(150L)
        assertTrue("Scan mode button must open Document Scanner workflow", scannerOpened)

        // Active recording controls are never hidden by swipe-down or auto-hide
        vm.setCaptureMode(CaptureMode.VIDEO)
        vm.onVideoRecordingStarted()
        advanceAndIdle(150L)
        swipeUpFromMiddlePreview()
        swipeDownFromMiddlePreview()
        assertTrue(vm.isRecording.value)
        composeRule.onNodeWithTag("stop_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("pause_resume_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_photo_capture_button").assertIsDisplayed()
        vm.onVideoRecordingStopped()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeDynamicModeSelector_switchesSingleShutter_andPersistsAcrossAutoHide() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        var scannerOpened = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = {},
                        onOpenDocumentScanner = { scannerOpened = true }
                    )
                }
            }
        }
        advanceAndIdle(250L)

        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_document_scanner_button").assertDoesNotExist()

        // Swipe up -> select SCAN in Landscape -> only Scan button shown -> launch scanner cleanly
        swipeUpFromMiddlePreview()
        composeRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_selector_scan").performClick()
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("landscape_document_scanner_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_shutter_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()

        // Persists through 10s auto-hide
        advanceAndIdle(10_500L)
        composeRule.onNodeWithTag("capture_mode_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_document_scanner_button").assertIsDisplayed().performClick()
        advanceAndIdle(150L)
        assertTrue(scannerOpened)
    }
}
