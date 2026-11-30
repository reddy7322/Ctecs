package com.example

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MainViewModel
import com.example.ui.settings.AlwaysVisibleAppInfoSection
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.util.AppShareHelper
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
@Config(sdk = [33])
class AppShareLinkFeatureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun buildShareMessage_usesPermanentOfficialWorkerUrl_andExactRequiredMessage() {
        val message = AppShareHelper.buildShareMessage()

        val expectedExactMessage = """
            CTECS – Highway Timestamp Camera & Survey App

            Explore CTECS, a highway timestamp camera and survey application.

            Download the application using the official link:

            https://ctecs.tvtel.workers.dev/
        """.trimIndent()

        assertEquals(expectedExactMessage, message)
        assertTrue(message.contains("https://ctecs.tvtel.workers.dev/"))

        // Strict verification: never generate temporary, direct APK, GitHub, or version-specific links
        assertFalse(message.contains("github.com", ignoreCase = true))
        assertFalse(message.contains(".apk", ignoreCase = true))
        assertFalse(message.contains("releases/download", ignoreCase = true))
    }

    @Test
    fun shareCtecsCard_displaysTitleDescriptionAndButton_andLaunchesNativeAndroidShareSheet() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        while (shadowOf(app).nextStartedActivity != null) {
            // Drain any previously started activities
        }

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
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

        composeRule.onNodeWithTag("share_ctecs_card").assertIsDisplayed()
        composeRule.onNodeWithTag("share_ctecs_title").assertIsDisplayed()
        composeRule.onNodeWithText("Share CTECS").assertIsDisplayed()
        composeRule.onNodeWithTag("share_ctecs_description").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Help others discover CTECS. Share the official app link with friends and colleagues."
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("share_app_button").assertIsDisplayed()
        composeRule.onNodeWithText("Share App").assertIsDisplayed()

        // Tap Share App button
        composeRule.onNodeWithTag("share_app_button").performClick()
        composeRule.waitForIdle()

        val startedIntent = shadowOf(app).nextStartedActivity
        assertNotNull("Expected native Android Share Sheet chooser intent to be launched", startedIntent)
        assertEquals(Intent.ACTION_CHOOSER, startedIntent.action)
        assertEquals("Share CTECS", startedIntent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString())

        @Suppress("DEPRECATION")
        val targetIntent = startedIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("Chooser must wrap an ACTION_SEND intent", targetIntent)
        assertEquals(Intent.ACTION_SEND, targetIntent!!.action)
        assertEquals("text/plain", targetIntent.type)
        assertEquals(
            "CTECS – Highway Timestamp Camera & Survey App",
            targetIntent.getStringExtra(Intent.EXTRA_SUBJECT)
        )
        assertEquals(
            AppShareHelper.buildShareMessage(),
            targetIntent.getStringExtra(Intent.EXTRA_TEXT)
        )
    }

    @Test
    fun settingsScreen_integratesShareCtecsInBothAmoledDarkAndLightThemes() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = MainViewModel(app)

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("share_ctecs_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("share_app_button").performScrollTo().assertIsDisplayed()

        // Switch to Light mode and verify Share CTECS remains clean and visible
        composeRule.onNodeWithTag("theme_mode_light").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("share_ctecs_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Share CTECS").assertIsDisplayed()
        composeRule.onNodeWithText("Share App").assertIsDisplayed()
    }
}
