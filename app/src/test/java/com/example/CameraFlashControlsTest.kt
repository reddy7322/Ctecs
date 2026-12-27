package com.example

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.model.CameraFlashHardwareState
import com.example.model.CameraFlashLogic
import com.example.model.CameraFlashMode
import com.example.ui.camera.CameraFlashControlAnchor
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraFlashControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hardwareMapping_photoCaptureModesAndTorchConflictPrevention() {
        // OFF disables both photo flash and torch
        assertEquals(
            CameraFlashLogic.FLASH_MODE_OFF,
            CameraFlashLogic.resolveImageCaptureFlashMode(CameraFlashMode.OFF, hasFlashUnit = true, isVideoRecording = false)
        )
        assertFalse(CameraFlashLogic.resolveShouldEnableTorch(CameraFlashMode.OFF, hasFlashUnit = true))

        // AUTO uses hardware auto-flash with torch OFF
        assertEquals(
            CameraFlashLogic.FLASH_MODE_AUTO,
            CameraFlashLogic.resolveImageCaptureFlashMode(CameraFlashMode.AUTO, hasFlashUnit = true, isVideoRecording = false)
        )
        assertFalse(CameraFlashLogic.resolveShouldEnableTorch(CameraFlashMode.AUTO, hasFlashUnit = true))

        // ON uses forced photo flash with torch OFF (prevents conflict)
        assertEquals(
            CameraFlashLogic.FLASH_MODE_ON,
            CameraFlashLogic.resolveImageCaptureFlashMode(CameraFlashMode.ON, hasFlashUnit = true, isVideoRecording = false)
        )
        assertFalse(CameraFlashLogic.resolveShouldEnableTorch(CameraFlashMode.ON, hasFlashUnit = true))

        // TORCH keeps continuous torch ON and photo flash OFF (no conflicting preflash)
        assertEquals(
            CameraFlashLogic.FLASH_MODE_OFF,
            CameraFlashLogic.resolveImageCaptureFlashMode(CameraFlashMode.TORCH, hasFlashUnit = true, isVideoRecording = false)
        )
        assertTrue(CameraFlashLogic.resolveShouldEnableTorch(CameraFlashMode.TORCH, hasFlashUnit = true))
    }

    @Test
    fun hardwareMapping_unavailableFlashAndVideoRecordingRules() {
        // No flash unit forces everything OFF
        CameraFlashMode.entries.forEach { mode ->
            assertEquals(
                CameraFlashLogic.FLASH_MODE_OFF,
                CameraFlashLogic.resolveImageCaptureFlashMode(mode, hasFlashUnit = false, isVideoRecording = false)
            )
            assertFalse(CameraFlashLogic.resolveShouldEnableTorch(mode, hasFlashUnit = false))
            assertNotNull(CameraFlashLogic.resolveVideoModeUnsupportedReason(mode, hasFlashUnit = false, isVideoRecording = false))
        }

        // During video recording, OFF and TORCH are allowed; AUTO and ON explain limitation clearly
        assertNull(CameraFlashLogic.resolveVideoModeUnsupportedReason(CameraFlashMode.OFF, hasFlashUnit = true, isVideoRecording = true))
        assertNull(CameraFlashLogic.resolveVideoModeUnsupportedReason(CameraFlashMode.TORCH, hasFlashUnit = true, isVideoRecording = true))
        assertNotNull(CameraFlashLogic.resolveVideoModeUnsupportedReason(CameraFlashMode.AUTO, hasFlashUnit = true, isVideoRecording = true))
        assertNotNull(CameraFlashLogic.resolveVideoModeUnsupportedReason(CameraFlashMode.ON, hasFlashUnit = true, isVideoRecording = true))
    }

    @Test
    fun enumParsing_supportsLegacyBooleanAndUnknownValues() {
        assertEquals(CameraFlashMode.ON, CameraFlashMode.fromLegacyBoolean(true))
        assertEquals(CameraFlashMode.OFF, CameraFlashMode.fromLegacyBoolean(false))
        assertEquals(CameraFlashMode.AUTO, CameraFlashMode.fromString("auto"))
        assertEquals(CameraFlashMode.TORCH, CameraFlashMode.fromString("TORCH"))
        assertEquals(CameraFlashMode.OFF, CameraFlashMode.fromString("invalid_value"))
        assertEquals(CameraFlashMode.OFF, CameraFlashMode.fromString(null))
    }

    @Test
    fun popupUi_showsAllFourOptions_updatesDynamicState_andClosesAfterSelection() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                var selectedMode by remember { mutableStateOf(CameraFlashMode.OFF) }
                var expanded by remember { mutableStateOf(false) }
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraFlashControlAnchor(
                        selectedMode = selectedMode,
                        hardwareState = CameraFlashHardwareState(
                            hasFlashUnit = true,
                            selectedMode = selectedMode,
                            appliedMode = selectedMode,
                            isTorchPhysicallyOn = selectedMode == CameraFlashMode.TORCH
                        ),
                        isVideoRecording = false,
                        expanded = expanded,
                        onExpandedChange = { expanded = it },
                        onSelectMode = { selectedMode = it },
                        onUnavailableTap = {}
                    )
                }
            }
        }

        val btn = composeRule.onNodeWithTag("flash_toggle_button")
        btn.assertIsDisplayed()
        assertEquals("OFF", btn.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        // Open popup and confirm all 4 options exist
        btn.performClick()
        composeRule.onNodeWithTag("flash_option_off").assertIsDisplayed()
        composeRule.onNodeWithTag("flash_option_auto").assertIsDisplayed()
        composeRule.onNodeWithTag("flash_option_on").assertIsDisplayed()
        composeRule.onNodeWithTag("flash_option_torch").assertIsDisplayed()

        // Select AUTO -> closes popup and shows AUTO state & badge
        composeRule.onNodeWithTag("flash_option_auto").performClick()
        composeRule.onNodeWithTag("flash_option_auto").assertDoesNotExist()
        assertEquals("AUTO", btn.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        composeRule.onNodeWithTag("flash_toggle_button_badge", useUnmergedTree = true).assertIsDisplayed()

        // Select ON -> highlights ON
        btn.performClick()
        composeRule.onNodeWithTag("flash_option_on").performClick()
        assertEquals("ON", btn.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        // Select TORCH -> confirms TORCH_ON and badge
        btn.performClick()
        composeRule.onNodeWithTag("flash_option_torch").performClick()
        assertEquals("TORCH_ON", btn.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        composeRule.onNodeWithTag("flash_toggle_button_badge", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun unavailableHardware_andFailedTorchActivation_neverShowFalseOnState() {
        var unavailableTapped = false
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraFlashControlAnchor(
                        selectedMode = CameraFlashMode.TORCH,
                        hardwareState = CameraFlashHardwareState(
                            hasFlashUnit = false,
                            selectedMode = CameraFlashMode.TORCH,
                            appliedMode = CameraFlashMode.OFF,
                            isTorchPhysicallyOn = false
                        ),
                        isVideoRecording = false,
                        expanded = false,
                        onExpandedChange = {},
                        onSelectMode = {},
                        onUnavailableTap = { unavailableTapped = true }
                    )
                }
            }
        }

        val btn = composeRule.onNodeWithTag("flash_toggle_button")
        btn.assertIsDisplayed()
        assertEquals("UNAVAILABLE", btn.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        btn.performClick()
        assertTrue(unavailableTapped)
    }

    @Test
    fun failedTorchActivation_reportsOffInsteadOfFalseTorchOn() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraFlashControlAnchor(
                        selectedMode = CameraFlashMode.TORCH,
                        hardwareState = CameraFlashHardwareState(
                            hasFlashUnit = true,
                            selectedMode = CameraFlashMode.TORCH,
                            appliedMode = CameraFlashMode.TORCH,
                            isTorchPhysicallyOn = false,
                            errorMessage = "Hardware rejected torch"
                        ),
                        isVideoRecording = false,
                        expanded = false,
                        onExpandedChange = {},
                        onSelectMode = {},
                        onUnavailableTap = {}
                    )
                }
            }
        }

        val btn = composeRule.onNodeWithTag("flash_toggle_button")
        btn.assertIsDisplayed()
        assertEquals("OFF", btn.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }
}
