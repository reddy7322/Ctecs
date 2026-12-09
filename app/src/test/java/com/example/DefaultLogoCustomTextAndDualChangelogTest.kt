package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.model.CaptureSnapshot
import com.example.model.LogoPosition
import com.example.model.OverlayConfig
import com.example.overlay.LogoProvider
import com.example.overlay.OverlayRenderer
import com.example.ui.settings.LogoCustomTextWatermarkSection
import com.example.ui.theme.MyApplicationTheme
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.ChangelogSourceStatus
import com.example.update.WhatsNewManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class DefaultLogoCustomTextAndDualChangelogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        LogoProvider.clearCache()
        WhatsNewManager.resetSessionPoppedCacheForTesting()
        WhatsNewManager(app).clearForTesting()
        AppUpdateManager(app).clearAcknowledgedUpdateVersion()
    }

    // -------------------------------------------------------------------------
    // PART 1: Default Transparent CTECS Logo & Custom Text Watermark
    // -------------------------------------------------------------------------

    @Test
    fun defaultCtecsLogo_displaysAutomatically_respectsCustomLogo_andRestoresDefaultWhenRemoved() {
        // 1. No custom logo uploaded -> default transparent CTECS logo is returned
        val defaultCfg = OverlayConfig(
            showLogo = true,
            logoPreset = "custom",
            logoUri = null
        )
        val defaultBmp = LogoProvider.getProcessedLogo(app, defaultCfg, 160)
        assertNotNull("Default transparent CTECS logo must be loaded when no custom logo is set", defaultBmp)
        assertTrue(defaultBmp!!.width > 0 && defaultBmp.height > 0)

        // 2. Custom logo uploaded -> custom bitmap is loaded instead of default
        val customFile = File(app.cacheDir, "test_custom_logo_override.png")
        val customSrc = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.MAGENTA)
        }
        FileOutputStream(customFile).use { out ->
            customSrc.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        LogoProvider.clearCache()

        val customCfg = defaultCfg.copy(logoUri = customFile.absolutePath)
        val loadedCustom = LogoProvider.getProcessedLogo(app, customCfg, 120)
        assertNotNull("Uploaded custom logo must be loaded", loadedCustom)
        assertEquals(AndroidColor.MAGENTA, loadedCustom!!.getPixel(loadedCustom.width / 2, loadedCustom.height / 2))

        // 3. Custom logo removed -> restores default CTECS logo without disabling showLogo
        LogoProvider.clearCache()
        val restoredCfg = customCfg.copy(logoUri = null)
        assertTrue(restoredCfg.showLogo)
        val restoredBmp = LogoProvider.getProcessedLogo(app, restoredCfg, 160)
        assertNotNull("Removing custom logo must restore default CTECS logo", restoredBmp)

        // 4. Logo explicitly disabled -> returns null
        val disabledBmp = LogoProvider.getProcessedLogo(app, defaultCfg.copy(showLogo = false), 160)
        assertNull("Disabled logo must return null", disabledBmp)

        customFile.delete()
    }

    @Test
    fun resolvedLogoCustomText_defaultsToCtecsWhenBlank_andUsesCustomTextWhenEntered() {
        assertEquals("CTECS", OverlayConfig().resolvedLogoCustomText())
        assertEquals("CTECS", OverlayConfig(logoCustomText = "").resolvedLogoCustomText())
        assertEquals("CTECS", OverlayConfig(logoCustomText = "   ").resolvedLogoCustomText())
        assertEquals("NH-48 PKG-2", OverlayConfig(logoCustomText = "  NH-48 PKG-2  ").resolvedLogoCustomText())
    }

    @Test
    fun preferencesManager_persistsAndRestoresLogoAndCustomTextWatermarkSettings() = runBlocking {
        val prefs = PreferencesManager(app)
        val updated = OverlayConfig(
            showLogo = true,
            logoPosition = LogoPosition.TOP_LEFT,
            logoSizeDp = 72,
            logoOpacity = 0.85f,
            logoCustomTextEnabled = true,
            logoCustomText = "HIGHWAY QA",
            logoCustomTextFontFamily = "Monospace",
            logoCustomTextSizeSp = 18f,
            logoCustomTextColorHex = "#FACC15",
            logoCustomTextOpacity = 0.80f,
            logoCustomTextAlignment = "Right",
            logoCustomTextSpacingDp = 10
        )

        prefs.updateOverlayConfig(updated)
        val restored = prefs.overlayConfigFlow.first()

        assertTrue(restored.showLogo)
        assertEquals(LogoPosition.TOP_LEFT, restored.logoPosition)
        assertEquals(72, restored.logoSizeDp)
        assertEquals(0.85f, restored.logoOpacity, 0.01f)
        assertTrue(restored.logoCustomTextEnabled)
        assertEquals("HIGHWAY QA", restored.logoCustomText)
        assertEquals("Monospace", restored.logoCustomTextFontFamily)
        assertEquals(18f, restored.logoCustomTextSizeSp, 0.01f)
        assertEquals("#FACC15", restored.logoCustomTextColorHex)
        assertEquals(0.80f, restored.logoCustomTextOpacity, 0.01f)
        assertEquals("Right", restored.logoCustomTextAlignment)
        assertEquals(10, restored.logoCustomTextSpacingDp)
    }

    @Test
    fun overlayRenderer_rendersLogoAndIndependentCustomText_consistentlyOnPhotoAndVideoFrames() {
        val base = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(24, 34, 48))
        }
        val baseConfig = OverlayConfig(
            showCoordinates = false,
            showChainage = false,
            showProjectInfo = false,
            showTimestamp = false,
            showMapInset = false,
            showCompass = false,
            showLogo = true,
            logoPosition = LogoPosition.TOP_RIGHT,
            logoCustomTextEnabled = true,
            logoCustomText = "CTECS"
        )

        val combinations = listOf(
            // Default logo + default CTECS text
            baseConfig,
            // Default logo + custom text
            baseConfig.copy(logoCustomText = "SITE TEAM A", logoCustomTextColorHex = "#FACC15", logoCustomTextAlignment = "Left"),
            // Text disabled -> logo only
            baseConfig.copy(logoCustomTextEnabled = false),
            // Logo disabled + text enabled -> independent custom text only
            baseConfig.copy(showLogo = false, logoCustomTextEnabled = true, logoCustomText = "CTECS"),
            // Both disabled
            baseConfig.copy(showLogo = false, logoCustomTextEnabled = false)
        )

        combinations.forEach { cfg ->
            val snapshot = CaptureSnapshot(
                timestamp = 1_765_000_000_000L,
                overlayConfig = cfg
            )
            val photoOut = OverlayRenderer.renderOverlay(app, base, snapshot, isVideoFrame = false)
            val videoOut = OverlayRenderer.renderOverlay(app, base, snapshot, isVideoFrame = true)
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
    fun logoCustomTextSettingsUi_showsLivePreviewDefaultText_supportsToggleAndCustomisation() {
        var currentConfig by mutableStateOf(
            OverlayConfig(
                showLogo = true,
                logoCustomTextEnabled = true,
                logoCustomText = OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                LogoCustomTextWatermarkSection(
                    config = currentConfig,
                    primaryAccent = Color(0xFF38BDF8),
                    primaryAccentContent = Color.Black,
                    onUpdateConfig = { currentConfig = it }
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Live preview shows both default logo and default "CTECS" text
        composeRule.onNodeWithTag("logo_custom_text_live_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("logo_custom_text_preview_logo").assertIsDisplayed()
        composeRule.onNodeWithTag("logo_custom_text_preview_text").assertIsDisplayed().assertTextEquals("CTECS")

        // Entering custom text updates preview; clearing falls back automatically to "CTECS"
        composeRule.onNodeWithTag("input_logo_custom_text").performTextClearance()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("logo_custom_text_preview_text").assertTextEquals("CTECS")

        composeRule.onNodeWithTag("input_logo_custom_text").performTextInput("NH-66")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("logo_custom_text_preview_text").assertTextEquals("NH-66")

        // Selecting font family & alignment updates config
        composeRule.onNodeWithTag("logo_custom_text_font_monospace").performClick()
        composeRule.onNodeWithTag("logo_custom_text_align_left").performClick()
        composeRule.waitForIdle()
        assertEquals("Monospace", currentConfig.logoCustomTextFontFamily)
        assertEquals("Left", currentConfig.logoCustomTextAlignment)

        // Disabling custom text hides preview text while preserving logo
        composeRule.onNodeWithTag("switch_logo_custom_text_enabled").performClick()
        composeRule.waitForIdle()
        assertFalse(currentConfig.logoCustomTextEnabled)
        assertTrue(currentConfig.showLogo)
        composeRule.onNodeWithTag("logo_custom_text_preview_logo").assertIsDisplayed()
        composeRule.onAllNodesWithTag("logo_custom_text_preview_text").assertCountEquals(0)
    }

    // -------------------------------------------------------------------------
    // PART 2: Single Release YAML & Dual-Channel (Stable + Beta) Changelog
    // -------------------------------------------------------------------------

    @Test
    fun parseDualChannelChangelogJson_isolatesStableAndBetaChannels_andParsesBuildMetadata() {
        val dualJson = """
            {
              "app": "CTECS",
              "last_updated": "2026-12-09T01:00:00Z",
              "stable": {
                "latest_version": "1.2.0",
                "latest_build": 120,
                "releases": [
                  {
                    "version": "1.2.0",
                    "build": 120,
                    "previous_version": "1.1.0",
                    "previous_build": 110,
                    "date": "2026-12-09",
                    "channel": "stable",
                    "changes": [
                      { "category": "New Features", "items": ["Added custom text watermark below default CTECS logo."] },
                      { "category": "Bug Fixes", "items": ["Fixed chainage range shifting near coverage edge."] }
                    ]
                  },
                  {
                    "version": "1.1.0",
                    "build": 110,
                    "previous_version": "1.0.0",
                    "previous_build": 100,
                    "date": "2026-12-01",
                    "channel": "stable",
                    "changes": [
                      { "category": "Bug Fixes", "items": ["Minor Bugs Fixed."] },
                      { "category": "Enhancements", "items": ["New features and enhancement added."] }
                    ]
                  }
                ]
              },
              "beta": {
                "latest_version": "1.2.0-beta.2",
                "latest_build": 122,
                "releases": [
                  {
                    "version": "1.2.0-beta.2",
                    "build": 122,
                    "previous_version": "1.2.0-beta.1",
                    "previous_build": 121,
                    "date": "2026-12-09",
                    "channel": "beta",
                    "changes": [
                      { "category": "Enhancements", "items": ["Beta calibration line animation polish."] }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseChangelogJson(dualJson)
        assertEquals(3, parsed.size)

        val stableEntry = parsed.first { !it.isBeta && it.versionName == "1.2.0" }
        assertEquals("120", stableEntry.buildNumber)
        assertEquals("1.1.0", stableEntry.previousVersion)
        assertEquals("110", stableEntry.previousBuild)
        assertEquals("2026-12-09", stableEntry.publishedAt)
        assertEquals(ChangelogSourceStatus.LIVE, stableEntry.sourceStatus)

        val betaEntry = parsed.first { it.isBeta && it.versionName == "1.2.0-beta.2" }
        assertEquals("122", betaEntry.buildNumber)
        assertEquals("1.2.0-beta.1", betaEntry.previousVersion)
        assertEquals("121", betaEntry.previousBuild)

        // Channel isolation: Stable users see ONLY stable releases
        val stableVisible = WhatsNewManager.filterReleasesForChannelPolicy(
            entries = parsed,
            channel = AppReleaseChannel.STABLE,
            installedVersion = "1.2.0"
        )
        assertEquals(listOf("1.2.0", "1.1.0"), stableVisible.map { it.versionName })
        assertTrue(stableVisible.none { it.isBeta })

        // Update enrichment isolates channel strictly (never leaks beta notes into stable update or vice versa)
        val stableReleaseInfo = AppReleaseInfo(
            tagName = "v1.2.0",
            versionName = "1.2.0",
            releaseName = "CTECS v1.2.0",
            releaseNotes = "",
            publishedAt = "2026-12-09T01:00:00Z",
            apkDownloadUrl = null,
            htmlUrl = "https://github.com/example/ctecs/releases/tag/v1.2.0",
            isUpdateAvailable = true,
            channel = "stable",
            isBeta = false
        )
        val enrichedStable = AppUpdateManager.enrichReleaseInfoWithChangelog(
            releaseInfo = stableReleaseInfo,
            changelogEntries = parsed,
            sourceStatus = ChangelogSourceStatus.LIVE
        )
        assertTrue(enrichedStable.releaseNotes.contains("custom text watermark"))
        assertFalse(enrichedStable.releaseNotes.contains("Beta calibration"))

        val betaReleaseInfo = stableReleaseInfo.copy(
            tagName = "v1.2.0-beta.2",
            versionName = "1.2.0-beta.2",
            releaseName = "CTECS v1.2.0-beta.2",
            channel = "beta",
            isBeta = true
        )
        val enrichedBeta = AppUpdateManager.enrichReleaseInfoWithChangelog(
            releaseInfo = betaReleaseInfo,
            changelogEntries = parsed,
            sourceStatus = ChangelogSourceStatus.LIVE
        )
        assertTrue(enrichedBeta.releaseNotes.contains("Beta calibration line animation polish."))
        assertFalse(enrichedBeta.releaseNotes.contains("custom text watermark"))
    }

    @Test
    fun repositoryFiles_haveDualChannelRootChangelog_andSingleConsolidatedReleaseWorkflow() {
        val rootDir = listOf(File("."), File("..")).firstOrNull { File(it, "changelog.json").exists() }
        assertNotNull("Repository root with changelog.json must be accessible", rootDir)

        val changelogFile = File(rootDir!!, "changelog.json")
        val rawText = changelogFile.readText()
        assertTrue("Root changelog.json must contain stable section", rawText.contains("\"stable\""))
        assertTrue("Root changelog.json must contain beta section", rawText.contains("\"beta\""))

        val entries = AppUpdateManager.parseChangelogJson(rawText)
        assertTrue("Parsed root changelog.json must contain entries", entries.isNotEmpty())
        assertTrue("Every entry must contain non-empty release notes", entries.all { it.hasNotesContent })

        val workflowsDir = File(rootDir, ".github/workflows")
        assertTrue("Single release.yml workflow must exist", File(workflowsDir, "release.yml").exists())
        assertFalse("Duplicate update-changelog.yml must be removed", File(workflowsDir, "update-changelog.yml").exists())
    }
}
