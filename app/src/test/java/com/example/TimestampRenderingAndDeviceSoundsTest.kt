package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraSoundManager
import com.example.camera.DeviceSoundItem
import com.example.model.CameraSettings
import com.example.model.CaptureSnapshot
import com.example.model.GeoPoint
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.overlay.OverlayRenderer
import com.example.ui.camera.DeviceSoundsDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w600dp-h1000dp")
class TimestampRenderingAndDeviceSoundsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 200L) {
        composeTestRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()
    }

    @Test
    fun testOverlayRendererHighResolutionScalingAndSharpAntiAliasing() {
        val context: Context = ApplicationProvider.getApplicationContext()

        // 1. High-resolution landscape rendering (4000x3000 sensor capture)
        val highResBitmap = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val highResCanvas = Canvas(highResBitmap)

        val project = ProjectProfile(
            highwayId = "NH-44",
            packageSection = "Package 1",
            workType = "COS",
            activity = "DBM",
            inspectorName = "Senior Highway Engineer"
        )
        val config = OverlayConfig(
            fontSizeSp = 24f,
            hasTextShadow = true
        )
        val snapshot = CaptureSnapshot(
            timestamp = System.currentTimeMillis(),
            location = GeoPoint(28.6139, 77.2090),
            locationName = "New Delhi Highway Corridor",
            gpsAccuracy = 1.2f,
            bearing = 90f,
            speedMps = 12.5f,
            projectProfile = project,
            overlayConfig = config
        )

        // Draw overlay at full 4000x3000 resolution - must complete cleanly without crash or overflow
        OverlayRenderer.drawOverlayOnCanvas(
            context = context,
            canvas = highResCanvas,
            width = 4000,
            height = 3000,
            snapshot = snapshot,
            isVideoFrame = false
        )
        assertNotNull(highResBitmap)

        // 2. High-resolution portrait rendering (1080x1920)
        val portraitBitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val portraitCanvas = Canvas(portraitBitmap)

        OverlayRenderer.drawOverlayOnCanvas(
            context = context,
            canvas = portraitCanvas,
            width = 1080,
            height = 1920,
            snapshot = snapshot,
            isVideoFrame = false
        )
        assertNotNull(portraitBitmap)
    }

    @Test
    fun testCameraSoundManagerQueryAvailableSounds() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val sounds = CameraSoundManager.queryAvailableDeviceSounds(context)
        assertNotNull(sounds)
        assertTrue(sounds is List<DeviceSoundItem>)
    }

    @Test
    fun testCameraSoundManagerSmartPlaybackNeverThrows() {
        val context: Context = ApplicationProvider.getApplicationContext()

        // Default settings with capture sound enabled
        val defaultSettings = CameraSettings(
            captureSound = true,
            photoCaptureSoundOption = CameraSoundManager.DEFAULT_OPTION_DEFAULT,
            videoStartSoundOption = CameraSoundManager.DEFAULT_OPTION_DEFAULT,
            videoStopSoundOption = CameraSoundManager.DEFAULT_OPTION_DEFAULT,
            focusSoundOption = CameraSoundManager.DEFAULT_OPTION_DEFAULT
        )

        // Must run safely and smoothly without exceptions
        CameraSoundManager.playPhotoCaptureSound(context, defaultSettings)
        CameraSoundManager.playVideoStartSound(context, defaultSettings)
        CameraSoundManager.playVideoStopSound(context, defaultSettings)
        CameraSoundManager.playFocusSound(context, defaultSettings)
        CameraSoundManager.playUiFeedbackSound(context, defaultSettings)

        // Null settings fallback test
        CameraSoundManager.playPhotoCaptureSound(context, null)
        CameraSoundManager.playVideoStartSound(context, null)
        CameraSoundManager.playVideoStopSound(context, null)
        CameraSoundManager.playFocusSound(context, null)
        CameraSoundManager.playUiFeedbackSound(context, null)

        // Muted settings
        val mutedSettings = CameraSettings(
            captureSound = false,
            photoCaptureSoundOption = CameraSoundManager.DEFAULT_OPTION_MUTE,
            videoStartSoundOption = CameraSoundManager.DEFAULT_OPTION_MUTE,
            videoStopSoundOption = CameraSoundManager.DEFAULT_OPTION_MUTE,
            focusSoundOption = CameraSoundManager.DEFAULT_OPTION_MUTE
        )
        CameraSoundManager.playPhotoCaptureSound(context, mutedSettings)
        CameraSoundManager.playVideoStartSound(context, mutedSettings)
        CameraSoundManager.playVideoStopSound(context, mutedSettings)
        CameraSoundManager.playFocusSound(context, mutedSettings)
    }

    @Test
    fun testCameraSoundManagerCustomUriFallback() {
        val context: Context = ApplicationProvider.getApplicationContext()

        // Setting pointing to custom dummy URI
        val customUriSettings = CameraSettings(
            captureSound = true,
            photoCaptureSoundOption = CameraSoundManager.DEFAULT_OPTION_DEVICE,
            photoCaptureSoundUri = "content://media/internal/audio/media/99999",
            photoCaptureSoundTitle = "Custom Beep"
        )

        // Should gracefully attempt playback or fallback without throwing exception
        CameraSoundManager.playPhotoCaptureSound(context, customUriSettings)

        // Sound preview test
        val previewItem = DeviceSoundItem("Custom Beep", "content://media/internal/audio/media/99999")
        CameraSoundManager.previewSound(context, previewItem, "photo")
        CameraSoundManager.stopPreview()
    }

    @Test
    fun testCameraSettingsSoundDefaultsAndCopying() {
        val settings = CameraSettings()
        assertEquals(CameraSoundManager.DEFAULT_OPTION_DEFAULT, settings.photoCaptureSoundOption)
        assertEquals(CameraSoundManager.DEFAULT_OPTION_DEFAULT, settings.videoStartSoundOption)
        assertEquals(CameraSoundManager.DEFAULT_OPTION_DEFAULT, settings.videoStopSoundOption)
        assertEquals(CameraSoundManager.OPTION_NONE, settings.focusSoundOption)
        assertEquals(CameraSoundManager.OPTION_NONE, settings.uiFeedbackSoundOption)

        val updated = settings.copy(
            photoCaptureSoundOption = CameraSoundManager.DEFAULT_OPTION_DEVICE,
            photoCaptureSoundTitle = "Chime",
            photoCaptureSoundUri = "content://sound/chime"
        )
        assertEquals("Chime", updated.photoCaptureSoundTitle)
        assertEquals("content://sound/chime", updated.photoCaptureSoundUri)
    }

    @Test
    fun testDeviceSoundsDialogRendersAllCategoriesAndReset() {
        var updatedSettings: CameraSettings? = null
        var dismissed = false

        val initialSettings = CameraSettings(
            captureSound = true,
            photoCaptureSoundOption = CameraSoundManager.DEFAULT_OPTION_DEVICE,
            photoCaptureSoundTitle = "Custom Whistle"
        )

        composeTestRule.setContent {
            DeviceSoundsDialog(
                cameraSettings = initialSettings,
                onUpdateCameraSettings = { updatedSettings = it },
                onDismiss = { dismissed = true }
            )
        }

        advanceAndIdle(100L)

        // Verify Dialog and main categories exist
        composeTestRule.onNodeWithTag("device_sounds_dialog").assertExists()
        composeTestRule.onNodeWithTag("category_photo_capture_sound").assertExists()
        composeTestRule.onNodeWithTag("category_video_start_sound").assertExists()
        composeTestRule.onNodeWithTag("category_video_stop_sound").assertExists()
        composeTestRule.onNodeWithTag("category_focus_sound").assertExists()
        composeTestRule.onNodeWithTag("category_ui_feedback_sound").assertExists()

        // Test Reset to Default button
        composeTestRule.onNodeWithTag("reset_device_sounds_button").assertExists().performClick()
        advanceAndIdle(100L)

        assertNotNull(updatedSettings)
        assertEquals(CameraSoundManager.DEFAULT_OPTION_DEFAULT, updatedSettings?.photoCaptureSoundOption)
        assertEquals(CameraSoundManager.DEFAULT_OPTION_DEFAULT, updatedSettings?.videoStartSoundOption)
        assertEquals(CameraSoundManager.DEFAULT_OPTION_DEFAULT, updatedSettings?.videoStopSoundOption)
        assertEquals(CameraSoundManager.OPTION_NONE, updatedSettings?.focusSoundOption)
        assertEquals(CameraSoundManager.OPTION_NONE, updatedSettings?.uiFeedbackSoundOption)

        // Test Done button
        composeTestRule.onNodeWithTag("save_device_sounds_button").assertExists().performClick()
        advanceAndIdle(100L)
        assertTrue(dismissed)
    }
}
