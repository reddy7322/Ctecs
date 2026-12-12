package com.example

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.model.CaptureSnapshot
import com.example.model.LogoPosition
import com.example.model.LogoShape
import com.example.model.OverlayConfig
import com.example.overlay.LogoProvider
import com.example.overlay.OverlayRenderer
import com.example.ui.MainViewModel
import com.example.ui.settings.AlwaysVisibleAppInfoSection
import com.example.ui.settings.LogoCustomTextWatermarkSection
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class HomeSettingsAndWatermarkEnhancementsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun appInfoCard_omitsUpdateChannelAndChannelBadges_whileKeepingVersionAndBuild() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                AlwaysVisibleAppInfoSection(
                    isCheckingUpdate = false,
                    availableUpdate = null,
                    isDownloadingUpdate = false,
                    updateDownloadProgress = 0f,
                    onCheckForUpdate = {},
                    onDownloadAndInstallUpdate = {},
                    onRequestResetDefaults = {}
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("settings_app_info_section").assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_name").assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_version").assertIsDisplayed()
        composeRule.onAllNodesWithText("Update Channel", substring = true, ignoreCase = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("STABLE").assertCountEquals(0)
        composeRule.onAllNodesWithText("BETA").assertCountEquals(0)
    }

    @Test
    fun settingsScreen_positionsAppInfoCardFirstAboveBeginnerGuide() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = MainViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        val appInfoBounds = composeRule.onNodeWithTag("settings_app_info_section")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val guideBounds = composeRule.onNodeWithTag("settings_beginner_guide_card")
            .performScrollTo()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected App Info (${appInfoBounds.top}) to appear above Beginner Guide (${guideBounds.top})",
            appInfoBounds.top < guideBounds.top
        )
    }

    @Test
    fun overlayConfig_fontSizeAndWeightAreIndependent_andResetPreservesLogoSettings() {
        val customized = OverlayConfig(
            showLogo = true,
            logoUri = "file:///custom_logo.png",
            logoPosition = LogoPosition.TOP_LEFT,
            logoSizeDp = 92,
            logoOpacity = 0.72f,
            logoShape = LogoShape.ROUNDED_CORNER,
            logoCornerRadiusDp = 18,
            logoBorderWidthDp = 3,
            logoBorderColorHex = "#38BDF8",
            logoCustomTextEnabled = true,
            logoCustomText = "NH-44 KM 12",
            logoCustomTextFontFamily = "Monospace",
            logoCustomTextSizeSp = 14f,
            logoCustomTextWeight = 500,
            logoCustomTextItalic = true,
            logoCustomTextColorHex = "#FACC15",
            logoCustomTextBorderEnabled = true,
            logoCustomTextBorderStyle = "Thick",
            logoCustomTextBgEnabled = true,
            logoCustomTextPosition = "Above"
        )

        // Changing font size must NEVER change font weight
        val resized = customized.copy(logoCustomTextSizeSp = 32f)
        assertEquals(32f, resized.logoCustomTextSizeSp, 0.001f)
        assertEquals(500, resized.logoCustomTextWeight)
        assertTrue(resized.logoCustomTextItalic)

        // Resetting text style must reset ALL custom text fields while preserving ALL logo fields
        val reset = resized.resetCustomTextWatermarkOnly()
        assertEquals(OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT, reset.logoCustomText)
        assertEquals("Default", reset.logoCustomTextFontFamily)
        assertEquals(14f, reset.logoCustomTextSizeSp, 0.001f)
        assertEquals(700, reset.logoCustomTextWeight)
        assertFalse(reset.logoCustomTextItalic)
        assertFalse(reset.logoCustomTextBorderEnabled)
        assertEquals("None", reset.logoCustomTextBorderStyle)
        assertFalse(reset.logoCustomTextBgEnabled)
        assertEquals("Below", reset.logoCustomTextPosition)
        assertEquals("Auto", reset.logoCustomTextOverallAlignment)

        // Logo settings remain completely untouched
        assertTrue(reset.showLogo)
        assertEquals("file:///custom_logo.png", reset.logoUri)
        assertEquals(LogoPosition.TOP_LEFT, reset.logoPosition)
        assertEquals(92, reset.logoSizeDp)
        assertEquals(0.72f, reset.logoOpacity, 0.001f)
        assertEquals(LogoShape.ROUNDED_CORNER, reset.logoShape)
        assertEquals(18, reset.logoCornerRadiusDp)
        assertEquals(3, reset.logoBorderWidthDp)
        assertEquals("#38BDF8", reset.logoBorderColorHex)
    }

    @Test
    fun deviceFontsAndOverlayRenderer_renderAllCustomTextStylesSafelyForPhotoAndVideo() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fonts = LogoProvider.getAvailableCustomTextFonts()
        assertTrue(fonts.size >= 8)
        assertTrue(fonts.any { it.id == "Default" })
        assertTrue(fonts.any { it.id == "Monospace" })
        assertTrue(fonts.any { it.id == "Serif" })

        listOf(400, 500, 600, 700, 800).forEach { weight ->
            assertNotNull(LogoProvider.resolveCustomTextTypeface("Sans Serif", weight, false))
            assertNotNull(LogoProvider.resolveCustomTextTypeface("Serif", weight, true))
        }

        val base = Bitmap.createBitmap(720, 480, Bitmap.Config.ARGB_8888)
        val positions = listOf("Below", "Above", "Left", "Right")
        positions.forEach { pos ->
            val cfg = OverlayConfig(
                showLogo = true,
                logoCustomTextEnabled = true,
                logoCustomText = "CTECS\nQA TEAM",
                logoCustomTextFontFamily = "Monospace",
                logoCustomTextSizeSp = 18f,
                logoCustomTextWeight = 600,
                logoCustomTextItalic = true,
                logoCustomTextLetterSpacingEm = 0.08f,
                logoCustomTextLineSpacingMultiplier = 1.35f,
                logoCustomTextBorderEnabled = true,
                logoCustomTextBorderStyle = "Custom",
                logoCustomTextBorderWidthDp = 2.5f,
                logoCustomTextBorderColorHex = "#000000",
                logoCustomTextBorderJoinStyle = "Square",
                logoCustomTextBgEnabled = true,
                logoCustomTextBgColorHex = "#0F172A",
                logoCustomTextBgOpacity = 0.70f,
                logoCustomTextBgCornerRadiusDp = 10,
                logoCustomTextShadowEnabled = true,
                logoCustomTextPosition = pos,
                logoCustomTextSpacingDp = 10,
                logoCustomTextOverallAlignment = "Center"
            )
            val snapPhoto = CaptureSnapshot(
                timestamp = System.currentTimeMillis(),
                overlayConfig = cfg,
                isVideoCapture = false
            )
            val snapVideo = snapPhoto.copy(isVideoCapture = true)

            val photoOut = OverlayRenderer.renderOverlay(app, base, snapPhoto, isVideoFrame = false)
            val videoOut = OverlayRenderer.renderOverlay(app, base, snapVideo, isVideoFrame = true)
            assertEquals(base.width, photoOut.width)
            assertEquals(base.height, photoOut.height)
            assertEquals(base.width, videoOut.width)
            assertEquals(base.height, videoOut.height)
            photoOut.recycle()
            videoOut.recycle()
        }
        base.recycle()
    }

    @Test
    fun logoCustomTextSectionUi_supportsIndependentWeightOutlineBackgroundAndIsolatedReset() {
        var currentConfig by mutableStateOf(
            OverlayConfig(
                showLogo = true,
                logoUri = "file:///preserved_logo.png",
                logoSizeDp = 84,
                logoCustomTextEnabled = true,
                logoCustomText = "SITE A",
                logoCustomTextWeight = 700
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState()
                    )
                ) {
                    LogoCustomTextWatermarkSection(
                        config = currentConfig,
                        primaryAccent = Color(0xFF38BDF8),
                        primaryAccentContent = Color.Black,
                        onUpdateConfig = { currentConfig = it }
                    )
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("logo_custom_text_preview_text").assertTextEquals("SITE A")

        // Change weight independently
        composeRule.onNodeWithTag("logo_custom_text_weight_500").performScrollTo().performClick()
        composeRule.onNodeWithTag("switch_logo_custom_text_italic").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(500, currentConfig.logoCustomTextWeight)
        assertTrue(currentConfig.logoCustomTextItalic)

        // Expand Border section and select Medium border
        composeRule.onNodeWithTag("watermark_section_border").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("logo_custom_text_border_medium").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(currentConfig.logoCustomTextBorderEnabled)
        assertEquals("Medium", currentConfig.logoCustomTextBorderStyle)

        // Expand Background & Shadow section and select Solid background
        composeRule.onNodeWithTag("watermark_section_bg_shadow").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("logo_custom_text_bg_solid").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(currentConfig.logoCustomTextBgEnabled)

        // Click Reset Text Style -> resets text style ONLY, preserving custom logo URI & size
        composeRule.onNodeWithTag("reset_logo_custom_text_style_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT, currentConfig.logoCustomText)
        assertEquals(700, currentConfig.logoCustomTextWeight)
        assertFalse(currentConfig.logoCustomTextItalic)
        assertFalse(currentConfig.logoCustomTextBorderEnabled)
        assertFalse(currentConfig.logoCustomTextBgEnabled)
        assertEquals("file:///preserved_logo.png", currentConfig.logoUri)
        assertEquals(84, currentConfig.logoSizeDp)
    }
}
