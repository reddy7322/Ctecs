package com.example

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MainViewModel
import com.example.ui.settings.SettingsCategory
import com.example.ui.settings.SettingsDestination
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.AmoledCtecsColorTokens
import com.example.ui.theme.LightCtecsColorTokens
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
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
class SettingsRedesignAndDonationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun themeTokens_darkModeIsTrueBlackAndLightModeIsCleanWhite() {
        assertEquals(Color(0xFF000000), AmoledCtecsColorTokens.background)
        assertTrue(AmoledCtecsColorTokens.isDark)
        assertEquals(Color(0xFFFFFFFF), LightCtecsColorTokens.background)
        assertFalse(LightCtecsColorTokens.isDark)
    }

    @Test
    fun settingsCategories_coverAllUniqueSettingsWithZeroDuplicates() {
        assertEquals(5, SettingsCategory.entries.size)
        val mapped = SettingsCategory.entries.flatMap { it.destinations }
        assertEquals(12, SettingsDestination.entries.size)
        assertEquals(SettingsDestination.entries.size, mapped.size)
        assertEquals(SettingsDestination.entries.toSet(), mapped.toSet())
    }

    @Test
    fun settingsScreen_simplifiedExpandableCategories_detailNavigation_andThemeSwitch() {
        val vm = MainViewModel(app)
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        // 1. Clean index renders 5 compact categories, no duplicate top-bar restore/preview clutter, items collapsed
        composeRule.onNodeWithTag("settings_category_index").assertIsDisplayed()
        composeRule.onNodeWithTag("restore_defaults_button").assertDoesNotExist()
        composeRule.onNodeWithTag("top_timestamp_preview_button").assertDoesNotExist()
        SettingsCategory.entries.forEach { cat ->
            composeRule.onNodeWithTag("settings_category_${cat.name.lowercase()}").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("settings_item_appearance").assertDoesNotExist()

        // 2. Open Display & Widgets -> Appearance -> verify instant AMOLED Dark / Light switching
        composeRule.onNodeWithTag("settings_category_display_widgets").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_item_appearance").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_appearance_section").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_dropdown_trigger").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_mode_light").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "light" }
        assertEquals("light", vm.themeMode.value)

        composeRule.onNodeWithTag("theme_mode_dropdown_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_mode_dark").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "dark" }
        assertEquals("dark", vm.themeMode.value)

        // Return to category list
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_category_index").assertIsDisplayed()

        // 3. Open GPS & Mini-Map -> Mini-Map Overlay -> opens directly without nested collapse header
        composeRule.onNodeWithTag("settings_category_gps_map").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_item_mini_map").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_map_settings_section").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_map_settings_header").assertDoesNotExist()

        // Return to category list -> App Info is permanently visible directly on Settings page with no "App information" heading
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("App information", substring = true, ignoreCase = true).assertCountEquals(0)
        composeRule.onNodeWithTag("settings_app_info_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_name").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_version").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToKey("settings_developer_credit_footer")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("app_info_developer_credit")
            .assertIsDisplayed()
            .assertTextContains("Made with ❤️ madhureddyainala")
        composeRule.onAllNodesWithTag("buy_me_a_coffee_button").assertCountEquals(0)

        // 4. Instant Search surfaces unified Global Voice Settings and keeps legacy voice assistant absent
        composeRule.onNodeWithTag("settings_search_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_input").assertIsDisplayed().performTextInput("voice")
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("settings_item_voice_assistant").assertCountEquals(0)
        composeRule.onNodeWithTag("settings_item_global_voice").assertIsDisplayed()
    }

    @Test
    fun appInfo_shareAppButton_opensSinglePopup_dismissesAndLaunchesNativeShareSheet() {
        val vm = MainViewModel(app)
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        // App Info and Share App button are permanently visible on Settings page without opening any dropdown
        composeRule.onAllNodesWithText("App information", substring = true, ignoreCase = true).assertCountEquals(0)
        composeRule.onAllNodesWithTag("app_info_share_app_btn").assertCountEquals(1)
        composeRule.onNodeWithTag("app_info_share_app_btn").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithTag("share_app_popup").assertCountEquals(0)

        // Open Share App popup
        composeRule.onNodeWithTag("app_info_share_app_btn").performClick()
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("share_app_popup").assertCountEquals(1)
        composeRule.onNodeWithTag("share_app_popup").assertIsDisplayed()
        composeRule.onNodeWithTag("share_app_popup_logo").assertIsDisplayed()
        composeRule.onNodeWithTag("share_app_popup_title")
            .assertIsDisplayed()
            .assertTextContains("Share CTECS with Friends")
        composeRule.onNodeWithTag("share_app_popup_message")
            .assertIsDisplayed()
            .assertTextContains("Share the app with friends and colleagues.")
        composeRule.onNodeWithTag("share_app_popup_url")
            .assertIsDisplayed()
            .assertTextContains("https://app.ctecs.workers.dev/")
        composeRule.onNodeWithTag("share_app_now_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("share_app_close_btn").assertIsDisplayed()

        // Tapping Close (×) smoothly dismisses popup
        composeRule.onNodeWithTag("share_app_close_btn").performClick()
        composeRule.waitUntil(3000L) {
            composeRule.onAllNodesWithTag("share_app_popup").fetchSemanticsNodes().isEmpty()
        }

        // Re-open in Light mode and verify Share Now closes popup & launches native Android Share Sheet
        vm.setThemeMode("light")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("app_info_share_app_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("share_app_popup").assertIsDisplayed()

        composeRule.onNodeWithTag("share_app_now_btn").performClick()
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("share_app_popup").assertCountEquals(0)

        val startedIntent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, startedIntent?.action)
        @Suppress("DEPRECATION")
        val targetSendIntent = startedIntent?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_SEND, targetSendIntent?.action)
        assertEquals("text/plain", targetSendIntent?.type)
        val sharedText = targetSendIntent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(sharedText.contains("CTECS – Highway Timestamp Camera Pro"))
        assertTrue(sharedText.contains("Explore and download the official CTECS app:"))
        assertTrue(sharedText.contains("https://app.ctecs.workers.dev/"))
        assertFalse(sharedText.contains("ctecs.tvtel.workers.dev"))
        // Existing App Info elements remain intact
        composeRule.onNodeWithTag("app_info_check_updates_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_reset_defaults_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("app_info_developer_credit").performScrollTo().assertIsDisplayed()
    }
}
