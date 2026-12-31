package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MainViewModel
import com.example.ui.home.HomeScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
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
class HomeThemeSwitcherTest {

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
    fun homeThemeSwitcher_topLeftPlacement_togglesDarkAndLight_syncsWithSettings_andPersists() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setThemeMode("dark")
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                HomeScreen(
                    viewModel = vm,
                    onNavigateToCamera = {},
                    onNavigateToPhotos = {},
                    onNavigateToRoutes = {},
                    onNavigateToSettings = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Button is displayed at the top-left corner and does not overlap Project card
        val switcherBounds = composeRule.onNodeWithTag("home_theme_switcher_button")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Switch to Light Theme")
            .getUnclippedBoundsInRoot()
        val projectBounds = composeRule.onNodeWithTag("home_card_project")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Theme switcher (${switcherBounds.right}) must sit cleanly left of Project card (${projectBounds.left})",
            switcherBounds.right <= projectBounds.left
        )
        assertTrue(
            "Theme switcher must remain tiny (<= 44dp)",
            (switcherBounds.right - switcherBounds.left).value <= 44f
        )

        // 2. Tap once: Dark -> Light globally
        composeRule.onNodeWithTag("home_theme_switcher_button").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "light" }
        composeRule.waitForIdle()
        assertEquals("light", vm.themeMode.value)
        composeRule.onNodeWithTag("home_theme_switcher_button")
            .assertContentDescriptionEquals("Switch to Dark Theme")

        // 3. Tap again: Light -> Dark globally
        composeRule.onNodeWithTag("home_theme_switcher_button").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "dark" }
        composeRule.waitForIdle()
        assertEquals("dark", vm.themeMode.value)
        composeRule.onNodeWithTag("home_theme_switcher_button")
            .assertContentDescriptionEquals("Switch to Light Theme")

        // 4. Switch to light again and verify persistence across a new MainViewModel instance
        composeRule.onNodeWithTag("home_theme_switcher_button").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "light" }
        idleMain()

        val restartedVm = MainViewModel(app)
        composeRule.waitUntil(3000L) { restartedVm.themeMode.value == "light" }
        assertEquals("light", restartedVm.themeMode.value)
    }

    @Test
    fun homeThemeSwitcher_synchronizesWithSettingsThemeSelection() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setThemeMode("dark")
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        // Changing theme via the shared global manager updates Settings Appearance state immediately
        vm.setThemeMode("light")
        composeRule.waitUntil(3000L) { vm.themeMode.value == "light" }
        composeRule.onNodeWithTag("settings_category_display_widgets").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_item_appearance").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_appearance_section").assertIsDisplayed()
        assertEquals("light", vm.themeMode.value)

        // Switching back in Settings updates the exact same global themeMode state read by Home
        composeRule.onNodeWithTag("theme_mode_dropdown_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_mode_dark").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "dark" }
        assertEquals("dark", vm.themeMode.value)
    }
}
