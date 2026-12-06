package com.example

import android.app.Application
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraCaptureHapticHelper
import com.example.data.PreferencesManager
import com.example.model.CameraSettings
import com.example.ui.MainViewModel
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class PhotoCaptureHapticFeedbackTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        CameraCaptureHapticHelper.resetCooldownForTesting()
        Settings.System.putInt(app.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        Settings.System.putInt(app.contentResolver, "haptic_feedback_intensity", 2)
        Settings.System.putInt(app.contentResolver, "hardware_haptic_feedback_intensity", 2)
        PreferencesManager(app).resetAllSettings()
    }

    @After
    fun tearDown() = runBlocking {
        CameraCaptureHapticHelper.resetCooldownForTesting()
        PreferencesManager(app).resetAllSettings()
    }

    @Test
    fun hapticHelper_triggersCrispVibrationOnCaptureSuccess_andRespectsPreferencesAndCooldown() {
        val vibrator = CameraCaptureHapticHelper.resolveVibrator(app)!!
        val shadowVibrator = shadowOf(vibrator)
        shadowVibrator.setHasVibrator(true)

        // Disabled in app -> must not vibrate
        assertFalse(
            CameraCaptureHapticHelper.triggerPhotoCaptureSuccessHaptic(
                context = app,
                enabledInApp = false,
                nowElapsedMs = 1000L
            )
        )
        assertFalse(shadowVibrator.isVibrating)

        // Enabled in app & system -> triggers vibration
        assertTrue(
            CameraCaptureHapticHelper.triggerPhotoCaptureSuccessHaptic(
                context = app,
                enabledInApp = true,
                nowElapsedMs = 1000L
            )
        )
        assertTrue(shadowVibrator.isVibrating)

        // Immediate rapid re-trigger within 120ms cooldown -> blocked cleanly
        assertFalse(
            CameraCaptureHapticHelper.triggerPhotoCaptureSuccessHaptic(
                context = app,
                enabledInApp = true,
                nowElapsedMs = 1050L
            )
        )

        // Next capture after cooldown >= 120ms -> succeeds
        assertTrue(
            CameraCaptureHapticHelper.triggerPhotoCaptureSuccessHaptic(
                context = app,
                enabledInApp = true,
                nowElapsedMs = 1200L
            )
        )

        // System haptic feedback disabled -> respected (blocked cleanly)
        Settings.System.putInt(app.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        assertFalse(
            CameraCaptureHapticHelper.triggerPhotoCaptureSuccessHaptic(
                context = app,
                enabledInApp = true,
                nowElapsedMs = 2000L
            )
        )

        // Restoring system haptic enabled, but intensity = 0 -> blocked cleanly
        Settings.System.putInt(app.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        Settings.System.putInt(app.contentResolver, "haptic_feedback_intensity", 0)
        assertFalse(
            CameraCaptureHapticHelper.triggerPhotoCaptureSuccessHaptic(
                context = app,
                enabledInApp = true,
                nowElapsedMs = 2500L
            )
        )
    }

    @Test
    fun preferencesManager_persistsCaptureHapticFeedbackToggle() = runBlocking {
        val prefs = PreferencesManager(app)
        assertTrue(prefs.cameraSettingsFlow.first().captureHapticFeedback)

        prefs.updateCameraSettings(CameraSettings(captureHapticFeedback = false))
        assertFalse(prefs.cameraSettingsFlow.first().captureHapticFeedback)

        prefs.updateCameraSettings(CameraSettings(captureHapticFeedback = true))
        assertTrue(prefs.cameraSettingsFlow.first().captureHapticFeedback)
    }

    @Test
    fun settingsScreen_cameraAndVideo_togglesCaptureHapticFeedback() {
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

        assertTrue(vm.cameraSettings.value.captureHapticFeedback)

        composeRule.onNodeWithTag("switch_capture_haptic").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(vm.cameraSettings.value.captureHapticFeedback)

        composeRule.onNodeWithTag("switch_capture_haptic").performClick()
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(vm.cameraSettings.value.captureHapticFeedback)
    }
}
