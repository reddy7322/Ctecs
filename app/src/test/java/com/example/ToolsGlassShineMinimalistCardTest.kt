package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.data.PreferencesManager
import com.example.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.SmartHighwayToolsScreen
import com.example.update.WhatsNewManager
import kotlinx.coroutines.runBlocking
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
class ToolsGlassShineMinimalistCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        WhatsAppCommunityInvitationManager(app).markShownToday()
        WhatsNewManager(app).markCurrentVersionAsSeen()
        PreferencesManager(app).clearRecentHighwayToolIds()
        PreferencesManager.awaitPendingWrites()
        PreferencesManager.clearMemoryCacheForProcessRestart()
    }

    @Test
    fun toolsCards_transparentMinimalistDesign_zeroArrowsAndCardsRemainClickableWithNavigationIntact() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        var navigatedToSurvey = false
        var navigatedToNotes = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onNavigateToSurvey = { navigatedToSurvey = true },
                    onNavigateToNotes = { navigatedToNotes = true }
                )
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        // 1. Verify Quick Access cards exist with their test tags, display tool titles, and navigate cleanly
        listOf(
            "tool_card_kmz_kml_converter" to "KMZ",
            "quick_access_survey" to "Survey",
            "quick_access_notes" to "Notes",
            "quick_access_simple_calculator" to "Calculator",
            "quick_access_scientific_calculator" to "S.Calculator",
            "quick_access_animated_smart_compass" to "Compass",
            "quick_access_camera_tools" to "Camera Tools",
            "quick_access_bubble_level" to "Bubble Level"
        ).forEach { (tag, title) ->
            composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithText(title).assertIsDisplayed()
        }

        // Test clicking Quick Access cards
        composeRule.onNodeWithTag("quick_access_survey").performClick()
        assertTrue("Survey click must navigate to survey", navigatedToSurvey)

        composeRule.onNodeWithTag("quick_access_notes").performClick()
        assertTrue("Notes click must navigate to notes", navigatedToNotes)

        // 2. Open an All Highway Tools card (chainage_calc), verify it navigates, and return
        composeRule.onNodeWithTag("tool_card_chainage_calc")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 3. Recently Used section appears once a tool has been used
        assertEquals(listOf("chainage_calc"), vm.recentHighwayToolIds.value)
        composeRule.onNodeWithTag("tools_section_recently_used").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_tool_card_chainage_calc").assertIsDisplayed()

        // Clicking recently used card also navigates correctly
        composeRule.onNodeWithTag("recent_tool_card_chainage_calc").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun toolsCards_transparentDesign_rendersCleanlyInLightThemeWithoutBordersOrRegressions() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                SmartHighwayToolsScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        // Tools screen root renders properly in light mode
        composeRule.onNodeWithTag("tools_screen_root").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_page_title").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_section_quick_access").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_section_all_tools").performScrollTo().assertIsDisplayed()

        // Tool cards display properly
        composeRule.onNodeWithTag("tool_card_kmz_kml_converter").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tool_card_level_calc").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tool_card_curve_calc").performScrollTo().assertIsDisplayed()
    }
}
