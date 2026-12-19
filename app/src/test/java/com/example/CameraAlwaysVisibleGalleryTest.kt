package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpRect
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.data.PreferencesManager
import com.example.model.CaptureMode
import com.example.ui.AppTab
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraAlwaysVisibleGalleryTest {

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
        WhatsAppCommunityInvitationManager(app).setDailyInvitationEnabled(false)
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

    private fun performPreviewSwipeUp() {
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeUp(startY = centerY + 90f, endY = centerY - 70f)
        }
        advanceAndIdle(300L)
    }

    private fun performPreviewSwipeDown() {
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            swipeDown(startY = centerY - 50f, endY = centerY + 110f)
        }
        advanceAndIdle(300L)
    }

    private fun performPreviewSingleTap() {
        composeRule.onNodeWithTag("camera_preview_gesture_layer").performTouchInput {
            down(Offset(centerX * 0.6f, centerY))
            advanceEventTime(30L)
            up()
        }
        advanceAndIdle(250L)
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        return a.left.value < b.right.value &&
            a.right.value > b.left.value &&
            a.top.value < b.bottom.value &&
            a.bottom.value > b.top.value
    }

    // 1. Portrait: Always visible initially, after focus tap, during expanded controls, after 10s auto-hide, and after swipe-down
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portrait_galleryButton_alwaysVisibleWithoutTouch_throughFocusTap_10sAutoHide_andSwipeDown() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setManualChainage("140+000")

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(viewModel = vm, onNavigateToPhotos = {})
                }
            }
        }
        advanceAndIdle(250L)

        // Immediately visible in minimal mode without touching screen
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_button").assertDoesNotExist()
        val initialGalleryBounds = composeRule.onNodeWithTag("recent_thumbnail_button").getBoundsInRoot()
        val initialShutterBounds = composeRule.onNodeWithTag("shutter_button").getBoundsInRoot()

        // Single-tap focus event does not hide or shift Gallery
        performPreviewSingleTap()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()

        // Swipe-up reveals expanded controls; Gallery and Shutter stay fixed at exact same coordinates
        performPreviewSwipeUp()
        composeRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gps_sim_button").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
        val expandedGalleryBounds = composeRule.onNodeWithTag("recent_thumbnail_button").getBoundsInRoot()
        val expandedShutterBounds = composeRule.onNodeWithTag("shutter_button").getBoundsInRoot()
        assertTrue(abs(expandedGalleryBounds.left.value - initialGalleryBounds.left.value) <= 1f)
        assertTrue(abs(expandedGalleryBounds.top.value - initialGalleryBounds.top.value) <= 1f)
        assertTrue(abs(expandedShutterBounds.left.value - initialShutterBounds.left.value) <= 1f)
        assertTrue(abs(expandedShutterBounds.top.value - initialShutterBounds.top.value) <= 1f)

        // Advance well past 10s auto-hide -> secondary controls hide, Gallery remains visible
        advanceAndIdle(12_000L)
        composeRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeRule.onNodeWithTag("gps_sim_button").assertDoesNotExist()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()

        // Swipe-up then immediate swipe-down -> secondary controls hide, Gallery remains visible
        performPreviewSwipeUp()
        composeRule.onNodeWithTag("settings_button").assertIsDisplayed()
        performPreviewSwipeDown()
        composeRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
    }

    // 2. Landscape: Always visible initially, after focus tap, during expanded controls, after 10s auto-hide, and after swipe-down
    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscape_galleryButton_alwaysVisibleWithoutTouch_throughFocusTap_10sAutoHide_andSwipeDown() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setManualChainage("140+500")

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(viewModel = vm, onNavigateToPhotos = {})
                }
            }
        }
        advanceAndIdle(250L)

        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        val initialGalleryBounds = composeRule.onNodeWithTag("landscape_gallery_button").getBoundsInRoot()
        val initialShutterBounds = composeRule.onNodeWithTag("landscape_shutter_button").getBoundsInRoot()

        performPreviewSingleTap()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()

        performPreviewSwipeUp()
        composeRule.onNodeWithTag("landscape_settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_camera_flip_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
        val expandedGalleryBounds = composeRule.onNodeWithTag("landscape_gallery_button").getBoundsInRoot()
        val expandedShutterBounds = composeRule.onNodeWithTag("landscape_shutter_button").getBoundsInRoot()
        assertTrue(abs(expandedGalleryBounds.left.value - initialGalleryBounds.left.value) <= 1f)
        assertTrue(abs(expandedGalleryBounds.top.value - initialGalleryBounds.top.value) <= 1f)
        assertTrue(abs(expandedShutterBounds.top.value - initialShutterBounds.top.value) <= 1f)

        advanceAndIdle(12_000L)
        composeRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_camera_flip_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()

        performPreviewSwipeUp()
        composeRule.onNodeWithTag("landscape_settings_button").assertIsDisplayed()
        performPreviewSwipeDown()
        composeRule.onNodeWithTag("landscape_settings_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
    }

    // 3. Portrait: Non-overlap with Shutter, Timestamp Overlay, and GPS button + 48dp touch target
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portrait_galleryButton_nonOverlappingAndAccessibleTouchTarget() {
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

        val gallery = composeRule.onNodeWithTag("recent_thumbnail_button").getBoundsInRoot()
        val shutter = composeRule.onNodeWithTag("shutter_button").getBoundsInRoot()
        val gps = composeRule.onNodeWithTag("gps_sim_button").getBoundsInRoot()
        val timestamp = composeRule.onNodeWithTag("portrait_timestamp_card").getBoundsInRoot()

        assertTrue((gallery.right.value - gallery.left.value) >= 47.9f)
        assertTrue((gallery.bottom.value - gallery.top.value) >= 47.9f)
        assertTrue("Gallery (${gallery.right}) must sit strictly left of Shutter (${shutter.left})", gallery.right.value <= shutter.left.value)
        assertTrue("Shutter (${shutter.right}) must sit strictly left of GPS (${gps.left})", shutter.right.value <= gps.left.value)
        assertTrue("Gallery must not overlap Timestamp overlay", !rectsOverlap(gallery, timestamp))
    }

    // 4. Portrait compact width: Non-overlap verified on narrow 320dp screen
    @Test
    @Config(qualifiers = "w320dp-h640dp-port")
    fun portraitCompactScreen_galleryButton_remainsVisibleAndNonOverlapping() {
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

        val gallery = composeRule.onNodeWithTag("recent_thumbnail_button").getBoundsInRoot()
        val shutter = composeRule.onNodeWithTag("shutter_button").getBoundsInRoot()
        val gps = composeRule.onNodeWithTag("gps_sim_button").getBoundsInRoot()

        assertTrue(gallery.left.value >= 0f)
        assertTrue(!rectsOverlap(gallery, shutter))
        assertTrue(!rectsOverlap(gallery, gps))
    }

    // 5. Landscape: Non-overlap with Shutter, Flip, Tune, and Timestamp Overlay + 48dp touch target
    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscape_galleryButton_nonOverlappingAndAccessibleTouchTarget() {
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

        val gallery = composeRule.onNodeWithTag("landscape_gallery_button").getBoundsInRoot()
        val shutter = composeRule.onNodeWithTag("landscape_shutter_button").getBoundsInRoot()
        val flip = composeRule.onNodeWithTag("landscape_camera_flip_button").getBoundsInRoot()
        val tune = composeRule.onNodeWithTag("landscape_tune_button").getBoundsInRoot()
        val timestamp = composeRule.onNodeWithTag("landscape_timestamp_overlay").getBoundsInRoot()

        assertTrue((gallery.right.value - gallery.left.value) >= 47.9f)
        assertTrue((gallery.bottom.value - gallery.top.value) >= 47.9f)
        assertTrue("Gallery (${gallery.bottom}) must sit above Flip (${flip.top})", gallery.bottom.value <= flip.top.value)
        assertTrue("Flip (${flip.bottom}) must not overlap Shutter (${shutter.top})", !rectsOverlap(flip, shutter))
        assertTrue("Gallery must not overlap Shutter", !rectsOverlap(gallery, shutter))
        assertTrue("Gallery must not overlap Tune", !rectsOverlap(gallery, tune))
        assertTrue("Gallery must not overlap Timestamp overlay", !rectsOverlap(gallery, timestamp))
    }

    // 6. Visible across Photo, Video standby, and Scan modes in both orientations
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portrait_galleryButton_visibleAcrossPhotoVideoStandbyAndScanModes() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(viewModel = vm, onNavigateToPhotos = {})
                }
            }
        }
        advanceAndIdle(250L)

        assertEquals(CaptureMode.PHOTO, vm.captureMode.value)
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()

        vm.setCaptureMode(CaptureMode.VIDEO)
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()

        vm.setCaptureMode(CaptureMode.SCAN)
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("camera_document_scanner_button").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
    }

    // 7. Portrait MainScreen flow: Camera -> Gallery -> Back arrow returns to Camera
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun mainScreen_portraitCameraGallery_opensExistingGalleryAndBackArrowReturnsToCamera() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setTab(AppTab.CAMERA)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                MainScreen(viewModel = vm)
            }
        }
        advanceAndIdle(300L)

        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        assertEquals(AppTab.PHOTOS, vm.currentTab.value)
        composeRule.onNodeWithText("Photos").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Back to Camera").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        assertEquals(AppTab.CAMERA, vm.currentTab.value)
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_thumbnail_button").assertIsDisplayed()
    }

    // 8. Landscape MainScreen flow: Camera -> Gallery -> System Back returns to Camera
    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun mainScreen_landscapeCameraGallery_opensExistingGalleryAndSystemBackReturnsToCamera() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setTab(AppTab.CAMERA)
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MyApplicationTheme(themeMode = "dark") {
                MainScreen(viewModel = vm)
            }
        }
        advanceAndIdle(300L)

        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        assertEquals(AppTab.PHOTOS, vm.currentTab.value)
        composeRule.onNodeWithText("Photos").assertIsDisplayed()

        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        advanceAndIdle(300L)

        assertEquals(AppTab.CAMERA, vm.currentTab.value)
        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_gallery_button").assertIsDisplayed()
    }

    // 9. Home -> Gallery -> Back still returns to Home
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun mainScreen_homeToGallery_backArrowReturnsToHome() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setTab(AppTab.HOME)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                MainScreen(viewModel = vm)
            }
        }
        advanceAndIdle(300L)

        composeRule.onNodeWithTag("nav_item_photos").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        assertEquals(AppTab.PHOTOS, vm.currentTab.value)
        composeRule.onNodeWithContentDescription("Back to Camera").assertIsDisplayed().performClick()
        advanceAndIdle(300L)

        assertEquals(AppTab.HOME, vm.currentTab.value)
    }
}
