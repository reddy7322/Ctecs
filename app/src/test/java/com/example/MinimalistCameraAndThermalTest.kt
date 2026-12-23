package com.example

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.camera.thermal.ThermalCoordinateMapper
import com.example.camera.thermal.ThermalMeasurement
import com.example.camera.thermal.ThermalPalette
import com.example.camera.thermal.ThermalPaletteMapper
import com.example.camera.thermal.ThermalPoint
import com.example.camera.thermal.ThermalRawFrame
import com.example.camera.thermal.ThermalScaleType
import com.example.camera.thermal.ThermalSensorInfo
import com.example.camera.thermal.ThermalSensorStatus
import com.example.camera.thermal.ThermalUiState
import com.example.camera.thermal.ThermalUnit
import com.example.model.CameraMode
import com.example.model.CaptureMode
import com.example.model.CoordinateFormat
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.overlay.OverlayTextGenerator
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraCaptureModeSelectorPill
import com.example.ui.camera.CameraScreen
import com.example.ui.camera.THERMAL_CAUTION_MESSAGE
import com.example.ui.camera.ThermalCameraOverlay
import com.example.ui.camera.shouldShowThermalHardwareCaution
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MinimalistCameraAndThermalTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 250L) {
        composeRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    private fun DpRect.intersects(other: DpRect): Boolean {
        val tol = 0.5f
        return left.value + tol < other.right.value &&
            right.value - tol > other.left.value &&
            top.value + tol < other.bottom.value &&
            bottom.value - tol > other.top.value
    }

    @Test
    fun thermalCoordinateMapper_mapsRotationMirroringAndFitCenterCorrectly() {
        // 160x120 frame in 320x320 viewport (FIT_CENTER -> renderedW=320, renderedH=240, offsetY=40)
        val topLeftDisplayed = ThermalCoordinateMapper.viewToDisplayedNormalized(
            viewX = 0f,
            viewY = 40f,
            viewWidth = 320f,
            viewHeight = 320f,
            frameWidth = 160,
            frameHeight = 120,
            rotationDegrees = 0,
            scaleType = ThermalScaleType.FIT_CENTER
        )
        assertEquals(0f, topLeftDisplayed.x, 0.001f)
        assertEquals(0f, topLeftDisplayed.y, 0.001f)

        // Outside letterbox bar clamps cleanly to 0f
        val clampedAbove = ThermalCoordinateMapper.viewToDisplayedNormalized(
            viewX = 160f,
            viewY = 5f,
            viewWidth = 320f,
            viewHeight = 320f,
            frameWidth = 160,
            frameHeight = 120,
            rotationDegrees = 0,
            scaleType = ThermalScaleType.FIT_CENTER
        )
        assertEquals(0.5f, clampedAbove.x, 0.001f)
        assertEquals(0f, clampedAbove.y, 0.001f)

        // Round-trip sensor pixel -> displayed -> sensor pixel for all 4 orientations + mirroring
        for (rot in listOf(0, 90, 180, 270)) {
            for (mirror in listOf(false, true)) {
                val displayed = ThermalCoordinateMapper.sensorPixelToDisplayedNormalized(
                    col = 40,
                    row = 25,
                    frameWidth = 160,
                    frameHeight = 120,
                    rotationDegrees = rot,
                    isMirrored = mirror
                )
                val (col, row) = ThermalCoordinateMapper.displayedNormalizedToSensorPixel(
                    point = displayed,
                    frameWidth = 160,
                    frameHeight = 120,
                    rotationDegrees = rot,
                    isMirrored = mirror
                )
                assertEquals("col mismatch for rot=$rot mirror=$mirror", 40, col)
                assertEquals("row mismatch for rot=$rot mirror=$mirror", 25, row)
            }
        }
    }

    @Test
    fun thermalUnitsAndMeasurements_validateFreshnessAndRejectInvalidValues() {
        assertEquals("0.0°C", ThermalUnit.CELSIUS.format(0f))
        assertEquals("32.0°F", ThermalUnit.FAHRENHEIT.format(0f))
        assertEquals("--°C", ThermalUnit.CELSIUS.format(Float.NaN))
        assertEquals(ThermalUnit.FAHRENHEIT, ThermalUnit.CELSIUS.toggle())

        val now = 100_000L
        val validFresh = ThermalMeasurement(
            spotTempC = 42.5f,
            minTempC = 28.0f,
            maxTempC = 64.2f,
            avgTempC = 39.1f,
            unit = ThermalUnit.CELSIUS,
            timestampMs = now - 500L
        )
        assertTrue(validFresh.isValid)
        assertTrue(validFresh.isFresh(now))
        assertTrue(validFresh.formatOverlayLine().contains("42.5°C"))

        val stale = validFresh.copy(timestampMs = now - 10_000L)
        assertFalse(stale.isFresh(now))

        val invalid = ThermalMeasurement(
            spotTempC = Float.NaN,
            minTempC = null,
            maxTempC = null,
            timestampMs = now
        )
        assertFalse(invalid.isValid)
        assertFalse(invalid.isFresh(now))
    }

    @Test
    fun thermalPaletteMapper_rendersReusableBitmapAcrossAllPalettes() {
        val temps = FloatArray(16) { idx -> 20f + idx * 5f }
        val frame = ThermalRawFrame(width = 4, height = 4, temperaturesCelsius = temps)
        var reusableBmp: Bitmap? = null
        var reusablePx: IntArray? = null

        for (palette in ThermalPalette.entries) {
            val (bmp, px) = ThermalPaletteMapper.renderBitmap(
                frame = frame,
                palette = palette,
                minTempC = 20f,
                maxTempC = 95f,
                reusableBitmap = reusableBmp,
                reusablePixels = reusablePx
            )
            assertEquals(4, bmp.width)
            assertEquals(4, bmp.height)
            assertNotNull(px)
            if (reusableBmp != null) {
                assertTrue("Bitmap buffer should be reused", bmp === reusableBmp)
            }
            if (reusablePx != null) {
                assertTrue("Pixel array should be reused", px === reusablePx)
            }
            // Min pixel differs from max pixel across every palette
            assertTrue(
                "Palette $palette should map distinct min/max colors",
                bmp.getPixel(0, 0) != bmp.getPixel(3, 3)
            )
            reusableBmp = bmp
            reusablePx = px
        }
        assertEquals(Color.rgb(0, 0, 0), ThermalPaletteMapper.getLut(ThermalPalette.WHITE_HOT)[0])
        assertEquals(Color.rgb(255, 255, 255), ThermalPaletteMapper.getLut(ThermalPalette.BLACK_HOT)[0])
    }

    @Test
    fun overlayTextGenerator_appendsFreshThermalOnlyAndOmitsStaleOrNull() {
        val now = 200_000L
        val config = OverlayConfig(showTimestamp = true, showWeatherInfo = false)
        val project = ProjectProfile()

        val baseLines = OverlayTextGenerator.generateLines(
            config = config,
            project = project,
            location = null,
            accuracy = 0f,
            compassHeading = "",
            speedMps = null,
            bearing = null,
            chainageStr = "142+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = true,
            timestamp = now,
            thermalMetadata = null
        )

        val staleLines = OverlayTextGenerator.generateLines(
            config = config,
            project = project,
            location = null,
            accuracy = 0f,
            compassHeading = "",
            speedMps = null,
            bearing = null,
            chainageStr = "142+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = true,
            timestamp = now,
            thermalMetadata = ThermalMeasurement(
                spotTempC = 55.0f,
                timestampMs = now - 30_000L
            )
        )
        assertEquals(baseLines, staleLines)

        val freshLines = OverlayTextGenerator.generateLines(
            config = config,
            project = project,
            location = null,
            accuracy = 0f,
            compassHeading = "",
            speedMps = null,
            bearing = null,
            chainageStr = "142+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = true,
            timestamp = now,
            thermalMetadata = ThermalMeasurement(
                spotTempC = 48.3f,
                maxTempC = 62.1f,
                minTempC = 30.4f,
                unit = ThermalUnit.CELSIUS,
                timestampMs = now - 200L,
                sensorInfo = ThermalSensorInfo(0x09CB, 0x1996, "/dev/usb", "FLIR", "ONE")
            )
        )
        assertEquals(baseLines.size + 1, freshLines.size)
        assertTrue(freshLines.last().contains("T:48.3°C"))
        assertTrue(freshLines.last().contains("MAX:62.1°C"))
        assertTrue(freshLines.last().contains("MIN:30.4°C"))
    }

    @Test
    fun thermalUiState_isThermalModeAvailable_followsStrictHardwareReadinessTruthTable() {
        val liveBmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val validMeasurement = ThermalMeasurement(
            spotTempC = 39.2f,
            minTempC = 24.0f,
            maxTempC = 51.5f,
            timestampMs = System.currentTimeMillis()
        )

        val unavailableStatuses = listOf(
            ThermalSensorStatus.OFFLINE,
            ThermalSensorStatus.DETECTED,
            ThermalSensorStatus.PERMISSION_REQUIRED,
            ThermalSensorStatus.CONNECTING,
            ThermalSensorStatus.SDK_REQUIRED,
            ThermalSensorStatus.ERROR
        )
        for (status in unavailableStatuses) {
            assertFalse(
                "Status $status must not expose Thermal mode",
                ThermalUiState(
                    status = status,
                    latestBitmap = liveBmp,
                    measurement = validMeasurement
                ).isThermalModeAvailable
            )
        }

        // STREAMING without bitmap or with invalid measurement must remain hidden
        assertFalse(
            ThermalUiState(
                status = ThermalSensorStatus.STREAMING,
                latestBitmap = null,
                measurement = validMeasurement
            ).isThermalModeAvailable
        )
        assertFalse(
            ThermalUiState(
                status = ThermalSensorStatus.STREAMING,
                latestBitmap = liveBmp,
                measurement = null
            ).isThermalModeAvailable
        )
        assertFalse(
            ThermalUiState(
                status = ThermalSensorStatus.STREAMING,
                latestBitmap = liveBmp,
                measurement = ThermalMeasurement(
                    spotTempC = Float.NaN,
                    minTempC = null,
                    maxTempC = null,
                    avgTempC = null,
                    timestampMs = validMeasurement.timestampMs
                )
            ).isThermalModeAvailable
        )

        // STREAMING with live non-recycled bitmap AND valid measurement exposes Thermal mode
        assertTrue(
            ThermalUiState(
                status = ThermalSensorStatus.STREAMING,
                latestBitmap = liveBmp,
                measurement = validMeasurement
            ).isThermalModeAvailable
        )

        // Recycled bitmap must immediately make Thermal mode unavailable
        val recycledBmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        recycledBmp.recycle()
        assertFalse(
            ThermalUiState(
                status = ThermalSensorStatus.STREAMING,
                latestBitmap = recycledBmp,
                measurement = validMeasurement
            ).isThermalModeAvailable
        )
    }

    @Test
    fun modeSelector_showsFourIconOnlyModesWhenThermalAvailable_andZeroLabels() {
        var selected = CaptureMode.PHOTO
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                CameraCaptureModeSelectorPill(
                    selectedMode = selected,
                    onSelectMode = { selected = it },
                    showThermalMode = true
                )
            }
        }

        composeRule.onNodeWithTag("capture_mode_selector").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed().assertContentDescriptionEquals("Photo Mode")
        composeRule.onNodeWithTag("mode_selector_video").assertIsDisplayed().assertContentDescriptionEquals("Video Mode")
        composeRule.onNodeWithTag("mode_selector_thermal").assertIsDisplayed().assertContentDescriptionEquals("Thermal Camera Mode")
        composeRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed().assertContentDescriptionEquals("Document Scan Mode")

        // Strictly zero visible text labels inside the 4-icon mode selector
        assertTrue(composeRule.onAllNodesWithText("PHOTO", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("VIDEO", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("THERMAL", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("SCAN", ignoreCase = true).fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("mode_selector_thermal").performClick()
        assertEquals(CaptureMode.THERMAL, selected)
    }

    @Test
    fun modeSelector_hidesThermalIconAndRemovesEmptySlotWhenUnavailable() {
        val showThermal = mutableStateOf(true)
        var selected = CaptureMode.PHOTO
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                CameraCaptureModeSelectorPill(
                    selectedMode = selected,
                    onSelectMode = { selected = it },
                    showThermalMode = showThermal.value
                )
            }
        }

        val boundsWithThermal = composeRule.onNodeWithTag("capture_mode_selector").getBoundsInRoot()
        val widthWithThermal = boundsWithThermal.right.value - boundsWithThermal.left.value

        showThermal.value = false
        advanceAndIdle()

        composeRule.onNodeWithTag("mode_selector_thermal").assertDoesNotExist()
        val photoBounds = composeRule.onNodeWithTag("mode_selector_photo").getBoundsInRoot()
        val videoBounds = composeRule.onNodeWithTag("mode_selector_video").getBoundsInRoot()
        val scanBounds = composeRule.onNodeWithTag("mode_selector_scan").getBoundsInRoot()
        val boundsWithoutThermal = composeRule.onNodeWithTag("capture_mode_selector").getBoundsInRoot()
        val widthWithoutThermal = boundsWithoutThermal.right.value - boundsWithoutThermal.left.value

        assertTrue(
            "Pill must shrink cleanly with no reserved empty slot when Thermal is hidden",
            widthWithoutThermal + 10f < widthWithThermal
        )
        val gapPhotoToVideo = videoBounds.left.value - photoBounds.right.value
        val gapVideoToScan = scanBounds.left.value - videoBounds.right.value
        assertEquals("Remaining modes must be equally spaced", gapPhotoToVideo, gapVideoToScan, 1.0f)

        composeRule.onNodeWithTag("mode_selector_scan").performClick()
        assertEquals(CaptureMode.SCAN, selected)
    }

    @Test
    fun thermalOverlay_showsOfflineBadgeAndNoFabricatedTemperatureWhenDisconnected() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ThermalCameraOverlay(
                    thermalState = ThermalUiState(status = ThermalSensorStatus.OFFLINE),
                    onMoveTarget = { _, _ -> },
                    onToggleUnit = {},
                    onCyclePalette = {},
                    onToggleRangeMode = {},
                    onRequestPermissionOrScan = {}
                )
            }
        }
        composeRule.onNodeWithTag("thermal_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("THERMAL SENSOR OFFLINE").assertIsDisplayed()
        composeRule.onNodeWithTag("thermal_hardware_caution_indicator").assertIsDisplayed()
        composeRule.onNodeWithText(THERMAL_CAUTION_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithTag("thermal_spot_temp_value").assertDoesNotExist()
        composeRule.onNodeWithTag("thermal_live_preview_surface").assertDoesNotExist()
        assertNull(ThermalUiState(status = ThermalSensorStatus.OFFLINE).getFreshMeasurement())
    }

    @Test
    fun thermalCautionIndicator_hidesForValidReadingsAndConnecting_showsForOfflineOrInvalidOrStale() {
        val now = 500_000L
        val fakeBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

        val offlineState = ThermalUiState(status = ThermalSensorStatus.OFFLINE)
        assertTrue(shouldShowThermalHardwareCaution(offlineState, now))

        val permissionState = ThermalUiState(status = ThermalSensorStatus.PERMISSION_REQUIRED)
        assertTrue(shouldShowThermalHardwareCaution(permissionState, now))

        val sdkRequiredState = ThermalUiState(status = ThermalSensorStatus.SDK_REQUIRED)
        assertTrue(shouldShowThermalHardwareCaution(sdkRequiredState, now))

        val errorState = ThermalUiState(status = ThermalSensorStatus.ERROR)
        assertTrue(shouldShowThermalHardwareCaution(errorState, now))

        val connectingState = ThermalUiState(status = ThermalSensorStatus.CONNECTING)
        assertFalse(shouldShowThermalHardwareCaution(connectingState, now))

        val validStreaming = ThermalUiState(
            status = ThermalSensorStatus.STREAMING,
            latestBitmap = fakeBitmap,
            measurement = ThermalMeasurement(
                spotTempC = 37.4f,
                minTempC = 25.0f,
                maxTempC = 48.2f,
                timestampMs = now - 300L
            )
        )
        assertFalse(shouldShowThermalHardwareCaution(validStreaming, now))

        val staleStreaming = validStreaming.copy(
            measurement = validStreaming.measurement?.copy(timestampMs = now - 10_000L)
        )
        assertTrue(shouldShowThermalHardwareCaution(staleStreaming, now))

        val invalidStreaming = validStreaming.copy(
            measurement = ThermalMeasurement(
                spotTempC = Float.NaN,
                minTempC = null,
                maxTempC = null,
                timestampMs = now - 100L
            )
        )
        assertTrue(shouldShowThermalHardwareCaution(invalidStreaming, now))
    }

    @Test
    fun thermalOverlay_connectingShowsCompactStatusInsteadOfCaution() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ThermalCameraOverlay(
                    thermalState = ThermalUiState(
                        status = ThermalSensorStatus.CONNECTING,
                        statusDetail = "Initializing sensor…"
                    ),
                    onMoveTarget = { _, _ -> },
                    onToggleUnit = {},
                    onCyclePalette = {},
                    onToggleRangeMode = {},
                    onRequestPermissionOrScan = {}
                )
            }
        }
        composeRule.onNodeWithTag("thermal_connecting_status_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("thermal_hardware_caution_indicator").assertDoesNotExist()
    }

    @Test
    fun thermalOverlay_hidesCautionWhenStreamingValidFreshTemperature() {
        val now = System.currentTimeMillis()
        val liveBmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ThermalCameraOverlay(
                    thermalState = ThermalUiState(
                        status = ThermalSensorStatus.STREAMING,
                        frameWidth = 4,
                        frameHeight = 4,
                        latestBitmap = liveBmp,
                        measurement = ThermalMeasurement(
                            spotTempC = 41.2f,
                            minTempC = 29.0f,
                            maxTempC = 55.8f,
                            timestampMs = now
                        )
                    ),
                    onMoveTarget = { _, _ -> },
                    onToggleUnit = {},
                    onCyclePalette = {},
                    onToggleRangeMode = {},
                    onRequestPermissionOrScan = {}
                )
            }
        }
        composeRule.onNodeWithTag("thermal_live_readout").assertIsDisplayed()
        composeRule.onNodeWithTag("thermal_hardware_caution_indicator").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitCamera_hidesThermalWhenUnavailableAndRevertsSafelyWithoutOverlap() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setCaptureMode(CaptureMode.PHOTO)
        viewModel.setManualChainage("142+500")

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = true
                    )
                }
            }
        }
        advanceAndIdle()

        val modeBounds = composeRule.onNodeWithTag("capture_mode_selector").getBoundsInRoot()
        val highwayBounds = composeRule.onNodeWithTag("portrait_highway_functions_bar").getBoundsInRoot()
        val tsBounds = composeRule.onNodeWithTag("portrait_timestamp_card").getBoundsInRoot()
        val shutterBounds = composeRule.onNodeWithTag("shutter_button").getBoundsInRoot()

        assertFalse("Timestamp must not overlap Highway chips", tsBounds.intersects(highwayBounds))
        assertFalse("Highway chips must not overlap Mode selector", highwayBounds.intersects(modeBounds))
        assertFalse("Mode selector must not overlap Shutter button", modeBounds.intersects(shutterBounds))

        // Without genuine thermal hardware, Thermal icon and all Thermal UI are completely hidden
        composeRule.onNodeWithTag("mode_selector_thermal").assertDoesNotExist()
        composeRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_selector_video").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed()
        composeRule.onNodeWithTag("thermal_hardware_caution_indicator").assertDoesNotExist()
        composeRule.onNodeWithTag("thermal_status_badge").assertDoesNotExist()

        // If Thermal mode is active/requested when hardware is unavailable, safely revert to Photo
        viewModel.setCaptureMode(CaptureMode.THERMAL)
        advanceAndIdle()
        assertEquals(CaptureMode.PHOTO, viewModel.captureMode.value)
        assertEquals("142+500", viewModel.manualChainageText.value)
        composeRule.onNodeWithTag("camera_thermal_capture_button").assertDoesNotExist()
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeCamera_hidesThermalWhenUnavailableAndRegionsNeverOverlap() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setCaptureMode(CaptureMode.PHOTO)
        viewModel.setManualChainage("142+500")

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = true
                    )
                }
            }
        }
        advanceAndIdle()

        val modeBounds = composeRule.onNodeWithTag("capture_mode_selector").getBoundsInRoot()
        val highwayBounds = composeRule.onNodeWithTag("landscape_highway_functions_column").getBoundsInRoot()
        val tsBounds = composeRule.onNodeWithTag("landscape_timestamp_overlay").getBoundsInRoot()
        val shutterBounds = composeRule.onNodeWithTag("landscape_shutter_button").getBoundsInRoot()
        val galleryBounds = composeRule.onNodeWithTag("landscape_gallery_button").getBoundsInRoot()

        assertFalse("Highway column must not overlap Mode selector", highwayBounds.intersects(modeBounds))
        assertFalse("Timestamp must not overlap Mode selector", tsBounds.intersects(modeBounds))
        assertFalse("Timestamp must not overlap Shutter button", tsBounds.intersects(shutterBounds))
        assertFalse("Mode selector must not overlap Shutter button", modeBounds.intersects(shutterBounds))
        assertFalse("Mode selector must not overlap Gallery button", modeBounds.intersects(galleryBounds))
        assertFalse("Highway column must not overlap Timestamp", highwayBounds.intersects(tsBounds))

        // Without genuine thermal hardware, Thermal icon and all Thermal UI are completely hidden
        composeRule.onNodeWithTag("mode_selector_thermal").assertDoesNotExist()
        composeRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_selector_video").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed()
        composeRule.onNodeWithTag("thermal_hardware_caution_indicator").assertDoesNotExist()
        composeRule.onNodeWithTag("thermal_status_badge").assertDoesNotExist()

        // Safe fallback to Photo preserving state
        viewModel.setCaptureMode(CaptureMode.THERMAL)
        advanceAndIdle()
        assertEquals(CaptureMode.PHOTO, viewModel.captureMode.value)
        assertEquals("142+500", viewModel.manualChainageText.value)
        composeRule.onNodeWithTag("landscape_thermal_capture_button").assertDoesNotExist()
        composeRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscapeCamera_hidesThermalAndKeepsThreeModesEvenlySpaced() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setCaptureMode(CaptureMode.PHOTO)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = false
                    )
                }
            }
        }
        advanceAndIdle()

        val photoBounds = composeRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed().getBoundsInRoot()
        val videoBounds = composeRule.onNodeWithTag("mode_selector_video").assertIsDisplayed().getBoundsInRoot()
        composeRule.onNodeWithTag("mode_selector_thermal").assertDoesNotExist()
        val scanBounds = composeRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed().getBoundsInRoot()
        val modeBounds = composeRule.onNodeWithTag("capture_mode_selector").getBoundsInRoot()
        val shutterBounds = composeRule.onNodeWithTag("landscape_shutter_button").getBoundsInRoot()
        assertFalse("Compact landscape mode selector must not overlap shutter", modeBounds.intersects(shutterBounds))
        assertEquals(
            "Compact landscape modes must be equally spaced",
            videoBounds.left.value - photoBounds.right.value,
            scanBounds.left.value - videoBounds.right.value,
            1.0f
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-port")
    fun smallPortraitCamera_hidesThermalAndKeepsThreeModesEvenlySpaced() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        initialControlsVisible = false
                    )
                }
            }
        }
        advanceAndIdle()

        val photoBounds = composeRule.onNodeWithTag("mode_selector_photo").assertIsDisplayed().getBoundsInRoot()
        val videoBounds = composeRule.onNodeWithTag("mode_selector_video").assertIsDisplayed().getBoundsInRoot()
        composeRule.onNodeWithTag("mode_selector_thermal").assertDoesNotExist()
        val scanBounds = composeRule.onNodeWithTag("mode_selector_scan").assertIsDisplayed().getBoundsInRoot()
        assertEquals(
            "Small portrait modes must be equally spaced",
            videoBounds.left.value - photoBounds.right.value,
            scanBounds.left.value - videoBounds.right.value,
            1.0f
        )
    }
}
