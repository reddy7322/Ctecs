package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.model.CameraSettings
import com.example.model.CaptureAnimationStyle
import com.example.ui.camera.SmartCaptureConfirmationBadge
import com.example.ui.camera.SmartCaptureEffectsState
import com.example.ui.camera.SmartShutterFlashOverlay
import com.example.ui.camera.isReducedMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraCapturePreviewAndTransactionAnimationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 200L) {
        composeTestRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()
    }

    @Test
    fun testReducedMotionDetectionDoesNotCrash() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val reduced = isReducedMotion(context)
        assertNotNull(reduced)
    }

    @Test
    fun testCaptureEffectsStateConfirmationTokenOnlyIncrementsOnSuccess() {
        val state = SmartCaptureEffectsState()
        assertEquals(0L, state.captureSuccessConfirmationToken)

        val settings = CameraSettings(
            photoPreviewEnabled = true,
            galleryAddAnimationEnabled = true,
            galleryIconAnimationEnabled = true,
            captureAnimationStyle = CaptureAnimationStyle.SMOOTH
        )

        // Capture succeeded increments confirmation token
        state.onCaptureSucceeded(
            thumbnail = null,
            filePath = null,
            settings = settings
        )
        assertEquals(1L, state.captureSuccessConfirmationToken)

        // Second capture succeeded increments again
        state.onCaptureSucceeded(
            thumbnail = null,
            filePath = null,
            settings = settings
        )
        assertEquals(2L, state.captureSuccessConfirmationToken)

        // Dismissing preview or fly animation completion does NOT increment confirmation token
        state.dismissPreview()
        assertEquals(2L, state.captureSuccessConfirmationToken)
    }

    @Test
    fun testSmartShutterFlashOverlayRendersAndFadesOut() {
        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            SmartShutterFlashOverlay(
                flashToken = 1L,
                enabled = true,
                animationStyle = CaptureAnimationStyle.SMOOTH
            )
        }

        // Advance 1 frame for LaunchedEffect to initialize
        advanceAndIdle(16L)
        composeTestRule.onNodeWithTag("smart_shutter_flash_overlay").assertIsDisplayed()

        // Advance past flash duration: overlay gracefully disappears
        advanceAndIdle(300L)
        composeTestRule.onNodeWithTag("smart_shutter_flash_overlay").assertDoesNotExist()
    }

    @Test
    fun testSmartCaptureConfirmationBadgeRendersAndAutoDismisses() {
        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            SmartCaptureConfirmationBadge(
                confirmationToken = 1L,
                isLandscape = false,
                animationStyle = CaptureAnimationStyle.SMOOTH
            )
        }

        // Advance 1 frame so LaunchedEffect sets visible = true
        advanceAndIdle(16L)
        composeTestRule.onNodeWithTag("capture_confirmation_indicator").assertIsDisplayed()

        // Advance past badge display duration (750ms + 200ms exit): auto-dismisses
        advanceAndIdle(1200L)
        composeTestRule.onNodeWithTag("capture_confirmation_indicator").assertDoesNotExist()
    }
}
