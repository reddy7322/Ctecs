package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.ui.home.HomeSwipeUpToolsCue
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class HomeSwipeUpToolsCueTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun cue_showsTinyChevronIconWithoutInstructionalText_andHidesWhenExpanded() {
        var progress by mutableFloatStateOf(0f)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomeSwipeUpToolsCue(
                    swipeProgress = progress,
                    animationsEnabled = false,
                    isDark = true,
                    isCompact = false,
                    subTextColor = CtecsTheme.colors.textSecondary,
                    onOpenTools = {}
                )
            }
        }

        composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()
        composeRule.onNodeWithTag("home_tools_swipe_handle", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_swipe_up_chevrons", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_swipe_up_tools_label", useUnmergedTree = true).assertDoesNotExist()

        composeRule.runOnIdle { progress = 0.95f }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_bottom_swipe_zone").assertDoesNotExist()

        composeRule.runOnIdle { progress = 0f }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()
    }

    @Test
    fun cue_tapTriggersOpenToolsCallback() {
        var clicks = 0

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                HomeSwipeUpToolsCue(
                    swipeProgress = 0f,
                    animationsEnabled = false,
                    isDark = false,
                    isCompact = true,
                    subTextColor = CtecsTheme.colors.textSecondary,
                    onOpenTools = { clicks++ }
                )
            }
        }

        composeRule.onNodeWithTag("home_swipe_up_tools_pill").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun cue_rendersCleanlyInAllFiveThemes() {
        val themeState = androidx.compose.runtime.mutableStateOf("system")
        composeRule.setContent {
            val mode = themeState.value
            MyApplicationTheme(themeMode = mode) {
                HomeSwipeUpToolsCue(
                    swipeProgress = 0f,
                    animationsEnabled = true,
                    isDark = mode == "dark" || mode == "pencil_art_dark",
                    isCompact = false,
                    subTextColor = CtecsTheme.colors.textSecondary,
                    onOpenTools = {}
                )
            }
        }
        for (mode in listOf("system", "light", "dark", "pencil_art", "pencil_art_dark")) {
            composeRule.runOnIdle { themeState.value = mode }
            composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()
            composeRule.onNodeWithTag("home_tools_swipe_handle", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("home_swipe_up_chevrons", useUnmergedTree = true).assertIsDisplayed()
        }
    }
}
