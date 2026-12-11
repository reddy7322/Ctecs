package com.example

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.model.CameraSettings
import com.example.model.CaptureAnimationStyle
import com.example.model.CaptureMode
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraScreen
import com.example.ui.camera.SmartCaptureEffectsState
import com.example.ui.camera.createCapturePreviewThumbnail
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-port")
class SmartPhotoCaptureAndMinimalShutterTest {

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
        composeRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    // =========================================================================
    // 1. Capture & Gallery Effects Settings Persistence
    // =========================================================================

    @Test
    fun preferencesManager_persistsAllCaptureAndGalleryEffectPreferences() = runBlocking {
        val prefs = PreferencesManager(app)
        val initial = prefs.cameraSettingsFlow.first()
        assertTrue(initial.photoPreviewEnabled)
        assertTrue(initial.shutterAnimationEnabled)
        assertTrue(initial.galleryAddAnimationEnabled)
        assertTrue(initial.galleryIconAnimationEnabled)
        assertTrue(initial.captureHapticFeedback)
        assertEquals(1500, initial.capturePreviewDurationMs)
        assertEquals(CaptureAnimationStyle.SMOOTH, initial.captureAnimationStyle)

        prefs.updateCameraSettings(
            initial.copy(
                photoPreviewEnabled = false,
                shutterAnimationEnabled = false,
                galleryAddAnimationEnabled = false,
                galleryIconAnimationEnabled = false,
                captureHapticFeedback = false,
                capturePreviewDurationMs = 2400,
                captureAnimationStyle = CaptureAnimationStyle.MINIMAL
            )
        )

        val updated = prefs.cameraSettingsFlow.first()
        assertFalse(updated.photoPreviewEnabled)
        assertFalse(updated.shutterAnimationEnabled)
        assertFalse(updated.galleryAddAnimationEnabled)
        assertFalse(updated.galleryIconAnimationEnabled)
        assertFalse(updated.captureHapticFeedback)
        assertEquals(2400, updated.capturePreviewDurationMs)
        assertEquals(CaptureAnimationStyle.MINIMAL, updated.captureAnimationStyle)
    }

    // =========================================================================
    // 2. Rapid Consecutive Capture Queue & Thumbnail Creation
    // =========================================================================

    @Test
    fun smartCaptureEffectsState_supportsRapidConsecutiveCaptures_andRespectsToggles() {
        val effects = SmartCaptureEffectsState()
        val settingsAllOn = CameraSettings(
            photoPreviewEnabled = true,
            shutterAnimationEnabled = true,
            galleryAddAnimationEnabled = true,
            galleryIconAnimationEnabled = true
        )

        // Rapid burst of 6 captures should cap concurrent fly tokens at 4 without crashing or losing newest
        val bitmaps = (1..6).map {
            Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        }
        bitmaps.forEachIndexed { idx, src ->
            effects.triggerShutterFlash(settingsAllOn.shutterAnimationEnabled)
            val thumb = createCapturePreviewThumbnail(src, maxEdgePx = 160)
            assertNotNull(thumb)
            assertTrue(thumb!!.width <= 160 && thumb.height <= 160)
            effects.onCaptureSucceeded(thumb, "/tmp/photo_$idx.jpg", settingsAllOn)
            src.recycle()
        }

        assertEquals(6L, effects.shutterFlashToken)
        assertEquals(4, effects.flyingTokens.size)
        assertEquals("/tmp/photo_5.jpg", effects.activePreviewToken?.filePath)

        // Completing a fly token pulses the Gallery icon and removes that token
        val firstFlyId = effects.flyingTokens.first().id
        effects.onFlyAnimationCompleted(firstFlyId, galleryIconAnimationEnabled = true)
        assertEquals(3, effects.flyingTokens.size)
        assertEquals(1L, effects.galleryIconPulseToken)

        // When preview & fly animation are OFF, no preview/fly tokens are added, but icon pulse still fires if ON
        effects.releaseAll()
        val iconOnlySettings = CameraSettings(
            photoPreviewEnabled = false,
            shutterAnimationEnabled = false,
            galleryAddAnimationEnabled = false,
            galleryIconAnimationEnabled = true
        )
        effects.triggerShutterFlash(iconOnlySettings.shutterAnimationEnabled)
        assertEquals(6L, effects.shutterFlashToken) // unchanged
        effects.onCaptureSucceeded(null, "/tmp/silent.jpg", iconOnlySettings)
        assertNull(effects.activePreviewToken)
        assertTrue(effects.flyingTokens.isEmpty())
        assertEquals(2L, effects.galleryIconPulseToken)
    }

    // =========================================================================
    // 3. Camera Settings UI: Capture & Gallery Effects Section
    // =========================================================================

    @Test
    fun settingsScreen_cameraAndVideo_exposesAllCaptureAndGalleryEffectsControls() {
        val vm = MainViewModel(app)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SettingsScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToNode(hasTestTag("settings_category_camera_media"))
        composeRule.onNodeWithTag("settings_category_camera_media").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToNode(hasTestTag("settings_item_camera_video"))
        composeRule.onNodeWithTag("settings_item_camera_video").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("section_capture_gallery_effects").performScrollTo().assertIsDisplayed()

        // Toggle Photo Preview, Shutter Animation, Gallery Add Animation, Gallery Icon Animation, Haptic Feedback
        composeRule.onNodeWithTag("switch_photo_preview").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("switch_shutter_animation").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("switch_gallery_add_animation").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("switch_gallery_icon_animation").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("switch_capture_haptic").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("slider_preview_duration").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("label_preview_duration").assertIsDisplayed()
        composeRule.onNodeWithTag("animation_style_minimal").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("animation_style_smooth").performScrollTo().assertIsDisplayed()

        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        val updated = vm.cameraSettings.value
        assertFalse(updated.photoPreviewEnabled)
        assertFalse(updated.shutterAnimationEnabled)
        assertFalse(updated.galleryAddAnimationEnabled)
        assertFalse(updated.galleryIconAnimationEnabled)
        assertFalse(updated.captureHapticFeedback)
        assertEquals(CaptureAnimationStyle.MINIMAL, updated.captureAnimationStyle)
    }

    // =========================================================================
    // 4. CameraScreen Minimalist Shutter UI + Instant Smart Photo Preview
    // =========================================================================

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun cameraScreenPortrait_minimalistShutterButtonsVisible_andSmartPhotoPreviewRespondsToCaptureAndSettings() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setManualChainage("172+400")

        var galleryOpened = false
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = vm,
                        onNavigateToPhotos = { galleryOpened = true }
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // Default Photo mode renders ONLY Photo shutter button (hides Video & Scan buttons)
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()
        composeRule.onNodeWithTag("camera_document_scanner_button").assertDoesNotExist()

        // Switching to VIDEO mode dynamically swaps to the single minimalist Video Record button
        vm.setCaptureMode(CaptureMode.VIDEO)
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("portrait_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shutter_button").assertDoesNotExist()

        vm.setCaptureMode(CaptureMode.PHOTO)
        advanceAndIdle(150L)

        // Simulate successful photo saved -> instant Smart Photo Preview card appears
        vm.notifyPhotoAddedToGallery(photoId = 42L)
        advanceAndIdle(250L)
        composeRule.onNodeWithTag("smart_photo_preview_card").assertIsDisplayed()

        // Tapping the preview card dismisses it and opens Gallery
        composeRule.onNodeWithTag("smart_photo_preview_card").performClick()
        advanceAndIdle(250L)
        assertTrue("Tapping instant photo preview must open Gallery", galleryOpened)

        // When Photo Preview is disabled in settings, subsequent captures do NOT show preview card
        vm.saveCameraSettingsSilent(vm.cameraSettings.value.copy(photoPreviewEnabled = false))
        advanceAndIdle(100L)
        vm.notifyPhotoAddedToGallery(photoId = 43L)
        advanceAndIdle(250L)
        composeRule.onNodeWithTag("smart_photo_preview_card").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun cameraScreenLandscape_minimalistShutterAndVideoControlsVisible() {
        composeRule.mainClock.autoAdvance = false
        val vm = MainViewModel(app)
        vm.setManualChainage("178+900")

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

        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()

        vm.setCaptureMode(CaptureMode.VIDEO)
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("landscape_video_record_button").assertIsDisplayed()
        composeRule.onNodeWithTag("landscape_shutter_button").assertDoesNotExist()
    }
}
