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
@Config(sdk = [36])
class HomeSwipeUpToolsCueTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun cue_showsAnimatedHandleChevronsAndLabel_andUpdatesPastCommitThreshold() {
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
        composeRule.onNodeWithTag("home_tools_swipe_handle").assertIsDisplayed()
        composeRule.onNodeWithTag("home_swipe_up_chevrons", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_swipe_up_tools_label", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Swipe up for Tools")

        composeRule.runOnIdle { progress = 0.25f }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_swipe_up_tools_label", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Release for Tools")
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
    fun cue_rendersCleanlyInPencilArtThemes() {
        val themeState = androidx.compose.runtime.mutableStateOf("pencil_art")
        composeRule.setContent {
            val mode = themeState.value
            MyApplicationTheme(themeMode = mode) {
                HomeSwipeUpToolsCue(
                    swipeProgress = 0f,
                    animationsEnabled = true,
                    isDark = mode == "pencil_art_dark",
                    isCompact = false,
                    subTextColor = CtecsTheme.colors.textSecondary,
                    onOpenTools = {}
                )
            }
        }
        for (mode in listOf("pencil_art", "pencil_art_dark")) {
            composeRule.runOnIdle { themeState.value = mode }
            composeRule.onNodeWithTag("home_bottom_swipe_zone").assertIsDisplayed()
            composeRule.onNodeWithTag("home_tools_swipe_handle").assertIsDisplayed()
            composeRule.onNodeWithTag("home_swipe_up_tools_label", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertTextEquals("Swipe up for Tools")
        }
    }
}
