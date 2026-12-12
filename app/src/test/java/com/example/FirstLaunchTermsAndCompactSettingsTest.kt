package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.legal.TermsOfUseManager
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.legal.FirstLaunchTermsGateScreen
import com.example.ui.legal.PermissionsInformationDialog
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class FirstLaunchTermsAndCompactSettingsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        TermsOfUseManager(app).clearAcceptance()
        app.getSharedPreferences(WhatsAppCommunityInvitationManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun firstLaunch_blocksHomeUntilCheckboxCheckedAndAccepted_persistsAcrossRestarts() {
        val vm = MainViewModel(app)
        idleMain()
        var exitInvoked = 0

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                MainScreen(
                    viewModel = vm,
                    onExitApp = { exitInvoked++ }
                )
            }
        }
        composeRule.waitForIdle()

        // 1. First launch displays Welcome & Terms gate BEFORE entering Home Page
        composeRule.onNodeWithTag("first_launch_terms_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("terms_welcome_title")
            .assertIsDisplayed()
            .assertTextContains("Welcome to CTECS")
        composeRule.onNodeWithTag("terms_welcome_subtitle")
            .assertIsDisplayed()
            .assertTextContains("Highway Monitoring & Smart Documentation.")
        composeRule.onNodeWithTag("terms_short_disclaimer")
            .assertIsDisplayed()
            .assertTextContains("Always verify critical information independently", substring = true)

        // Home navigation must NOT be accessible yet
        composeRule.onAllNodesWithTag("nav_item_home").assertCountEquals(0)

        // 2. Accept & Continue is disabled until checkbox is checked
        composeRule.onNodeWithTag("terms_accept_continue_button").assertIsNotEnabled()

        // 3. View Full Terms opens complete scrollable 15-section document
        composeRule.onNodeWithTag("terms_view_full_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("full_terms_document_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("terms_section_1").assertIsDisplayed()
        composeRule.onNodeWithTag("full_terms_scroll_list").performScrollToKey(15)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("terms_section_15").assertIsDisplayed()

        // Close Full Terms returns to welcome gate without accepting
        composeRule.onNodeWithTag("full_terms_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("full_terms_document_dialog").assertCountEquals(0)
        composeRule.onNodeWithTag("first_launch_terms_screen").assertIsDisplayed()
        assertFalse(vm.termsAcceptanceState.value.isAccepted)

        // 4. Exit App triggers exit callback and never accepts silently
        composeRule.onNodeWithTag("terms_exit_app_button").performClick()
        assertEquals(1, exitInvoked)
        assertFalse(vm.termsAcceptanceState.value.isAccepted)
        composeRule.onAllNodesWithTag("nav_item_home").assertCountEquals(0)

        // 5. Check agreement box -> Accept & Continue becomes enabled -> enters main app
        composeRule.onNodeWithTag("terms_agreement_checkbox").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("terms_accept_continue_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertTrue(vm.termsAcceptanceState.value.isAccepted)
        assertEquals(TermsOfUseManager.CURRENT_TERMS_VERSION, vm.termsAcceptanceState.value.acceptedVersion)
        assertTrue((vm.termsAcceptanceState.value.acceptedAtMs ?: 0L) > 0L)
        composeRule.onAllNodesWithTag("first_launch_terms_screen").assertCountEquals(0)
        composeRule.onNodeWithTag("nav_item_home").assertIsDisplayed()

        // 6. Simulated app restart: new TermsOfUseManager instance reads persisted acceptance
        val restartedManager = TermsOfUseManager(app)
        assertFalse(restartedManager.state.value.requiresAcceptance(TermsOfUseManager.CURRENT_TERMS_VERSION))
        assertEquals(TermsOfUseManager.CURRENT_TERMS_VERSION, restartedManager.state.value.acceptedVersion)
    }

    @Test
    fun termsVersionUpgrade_materialUpdateTriggersRePrompt() {
        val manager = TermsOfUseManager(app)
        manager.recordAcceptance(version = "1.0", acceptedAtMs = 1_700_000_000_000L)

        // Same version does NOT re-prompt
        assertFalse(manager.state.value.requiresAcceptance("1.0"))
        assertFalse(manager.state.value.isMaterialUpdateRequired("1.0"))

        // Material version bump DOES re-prompt
        assertTrue(manager.state.value.requiresAcceptance("2.0"))
        assertTrue(manager.state.value.isMaterialUpdateRequired("2.0"))

        var acceptedNewVersion = false
        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                FirstLaunchTermsGateScreen(
                    acceptanceState = manager.state.value,
                    requiredVersion = "2.0",
                    onAcceptAndContinue = { acceptedNewVersion = true },
                    onExitApp = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("terms_updated_notice")
            .assertIsDisplayed()
            .assertTextContains("v2.0", substring = true)
        composeRule.onNodeWithTag("terms_accept_continue_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("terms_agreement_checkbox").performClick()
        composeRule.onNodeWithTag("terms_accept_continue_button").assertIsEnabled().performClick()
        assertTrue(acceptedNewVersion)
    }

    @Test
    fun permissionsInfoDialog_reflectsRevokedPermissionsAndOpensAndroidAppSettings() {
        // Ensure camera and location permissions are revoked
        shadowOf(app).denyPermissions(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                PermissionsInformationDialog(
                    analyticsLocationConsent = false,
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("permissions_info_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Accepting Terms of Use does not grant Android permissions automatically", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("permissions_open_android_settings_btn").performClick()
        idleMain()

        val startedIntent = shadowOf(app).nextStartedActivity
        assertNotNull("Expected Android App Settings intent", startedIntent)
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, startedIntent.action)
    }

    @Test
    fun fullTermsDocument_containsAll15RequiredSections() {
        assertEquals("CTECS – Civil Technologies", TermsOfUseManager.FULL_TERMS_BRAND_NAME)
        assertEquals(15, TermsOfUseManager.FULL_TERMS_SECTIONS.size)
        assertEquals((1..15).toList(), TermsOfUseManager.FULL_TERMS_SECTIONS.map { it.number })
        assertEquals("Acceptance of Terms", TermsOfUseManager.FULL_TERMS_SECTIONS[0].title)
        assertTrue(TermsOfUseManager.FULL_TERMS_SECTIONS[0].paragraphs.first().contains("CTECS – Civil Technologies"))
        assertTrue(TermsOfUseManager.FULL_TERMS_SECTIONS[1].paragraphs.first().contains("CTECS – Civil Technologies"))
        assertEquals("Camera and Photograph Usage", TermsOfUseManager.FULL_TERMS_SECTIONS[2].title)
        assertEquals("Weather Information and Predictions", TermsOfUseManager.FULL_TERMS_SECTIONS[5].title)
        assertEquals("Contact and Support", TermsOfUseManager.FULL_TERMS_SECTIONS[13].title)
        assertEquals("Final Acknowledgement", TermsOfUseManager.FULL_TERMS_SECTIONS[14].title)
    }

    @Test
    fun compactSettings_legalAndPrivacySection_andThreeItemBottomStrip_workEndToEnd() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        idleMain()
        var beginnerGuideOpened = 0

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                SettingsScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onOpenBeginnerGuide = { beginnerGuideOpened++ }
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Compact Header, App Info, Search, and Categories visible
        composeRule.onNodeWithTag("settings_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_screen_title").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_admin_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_app_info_section").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_search_input").assertIsDisplayed()

        // 2. Legal & Privacy section expands and exposes all 5 legal entries
        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToKey("settings_legal_and_privacy")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_category_legal_privacy").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToKey("settings_developer_credit_footer")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_legal_terms_row").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_legal_privacy_row").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_legal_permissions_row").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_legal_third_party_row").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_legal_accepted_version_value")
            .assertIsDisplayed()
            .assertTextContains("v${TermsOfUseManager.CURRENT_TERMS_VERSION}", substring = true)

        // Open Terms of Use review dialog from Settings
        composeRule.onNodeWithTag("settings_legal_terms_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("full_terms_document_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("full_terms_close_button").performClick()
        composeRule.waitForIdle()

        // Open Privacy Notice dialog
        composeRule.onNodeWithTag("settings_legal_privacy_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("privacy_notice_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()

        // Open Third-Party Services dialog
        composeRule.onNodeWithTag("settings_legal_third_party_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("third_party_services_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()

        // Collapse Legal & Privacy again
        composeRule.onNodeWithTag("settings_category_legal_privacy").performClick()
        composeRule.waitForIdle()

        // 3. Compact 3-item bottom info strip appears directly above existing CTECS footer credit
        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToKey("settings_developer_credit_footer")
        composeRule.waitForIdle()

        // No duplicate cards anywhere on Settings
        composeRule.onAllNodesWithTag("settings_beginner_guide_card").assertCountEquals(1)
        composeRule.onAllNodesWithTag("settings_analytics_location_privacy_card").assertCountEquals(1)
        composeRule.onAllNodesWithTag("settings_whatsapp_community_row").assertCountEquals(1)

        val stripBounds = composeRule.onNodeWithTag("settings_compact_bottom_info_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("app_info_developer_credit")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 3-item bottom strip (${stripBounds.bottom}) above footer (${footerBounds.top})",
            stripBounds.bottom <= footerBounds.top
        )

        // All 3 cells sit side-by-side in one single row without overlapping
        val guideBounds = composeRule.onNodeWithTag("settings_beginner_guide_card").getUnclippedBoundsInRoot()
        val approxBounds = composeRule.onNodeWithTag("settings_analytics_location_privacy_card").getUnclippedBoundsInRoot()
        val communityBounds = composeRule.onNodeWithTag("settings_whatsapp_community_row").getUnclippedBoundsInRoot()
        assertTrue("Beginner Guide must be left of Approx. Location", guideBounds.right <= approxBounds.left)
        assertTrue("Approx. Location must be left of Community", approxBounds.right <= communityBounds.left)

        // 4. Beginner Guide cell launches Beginner Guide
        composeRule.onNodeWithTag("settings_beginner_guide_card").performClick()
        assertEquals(1, beginnerGuideOpened)

        // 5. Approx. Location cell opens dialog, OFF by default, toggles ON and revokes OFF
        assertFalse(vm.analyticsLocationConsent.value)
        composeRule.onNodeWithTag("settings_analytics_location_privacy_card").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_approx_location_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_analytics_location_consent").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(vm.analyticsLocationConsent.value)
        composeRule.onNodeWithTag("switch_analytics_location_consent").assertIsOn().performClick()
        composeRule.waitForIdle()
        assertFalse(vm.analyticsLocationConsent.value)
        composeRule.onNodeWithTag("settings_approx_location_dialog").assertIsDisplayed()
        // Dismiss dialog via close icon
        composeRule.onNodeWithText("Approximate Location").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_analytics_location_privacy_card")
    }

    @Test
    @Config(sdk = [33], qualifiers = "w320dp-h640dp")
    fun compactSettings_narrowScreen_bottomStripStaysSingleRowNonOverlapping_andCommunityActionsWork() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        idleMain()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_category_index")
            .performScrollToKey("settings_developer_credit_footer")
        composeRule.waitForIdle()

        val guideBounds = composeRule.onNodeWithTag("settings_beginner_guide_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val approxBounds = composeRule.onNodeWithTag("settings_analytics_location_privacy_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val communityBounds = composeRule.onNodeWithTag("settings_whatsapp_community_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue("Narrow screen: Guide left of Approx", guideBounds.right <= approxBounds.left)
        assertTrue("Narrow screen: Approx left of Community", approxBounds.right <= communityBounds.left)

        // Tap Community cell -> toggles daily invitation & opens WhatsApp invite
        composeRule.onNodeWithTag("settings_whatsapp_community_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_community_invitation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_whatsapp_daily_invitation_switch").assertIsOn().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_whatsapp_daily_invitation_switch").assertIsOff()

        composeRule.onNodeWithTag("settings_community_join_btn").performClick()
        idleMain()
        val inviteIntent = shadowOf(app).nextStartedActivity
        assertNotNull(inviteIntent)
        assertEquals(Intent.ACTION_VIEW, inviteIntent.action)
    }

    @Test
    fun compactSettings_searchFindsLegalAndPrivacy() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        idleMain()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_search_input").performTextInput("privacy")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_legal_terms_row").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_legal_privacy_row").assertIsDisplayed()
    }

    @Test
    fun borderlessSettings_displaysCentered10PercentWatermarkInDarkAndLightThemesWithoutBlockingTouch() {
        assertEquals(0.10f, com.example.ui.settings.SETTINGS_WATERMARK_ALPHA, 0.0001f)

        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.waitForIdle()

        // 1. Dark AMOLED mode: watermark background & square centered CTECS logo visible
        composeRule.onNodeWithTag("settings_watermark_background").assertIsDisplayed()
        val logoBounds = composeRule.onNodeWithTag("settings_watermark_logo")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val logoWidth = (logoBounds.right - logoBounds.left).value
        val logoHeight = (logoBounds.bottom - logoBounds.top).value
        assertTrue("Watermark logo should be large and proportional", logoWidth >= 200f && logoHeight >= 200f)
        assertEquals("Watermark logo must preserve 1:1 proportions without stretching", logoWidth, logoHeight, 2f)

        // 2. Watermark never intercepts touch on foreground categories
        composeRule.onNodeWithTag("settings_category_camera_media").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_item_camera_video").assertIsDisplayed()

        // 3. Light theme: watermark remains displayed and proportional
        vm.setThemeMode("light")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_watermark_background").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_watermark_logo").assertIsDisplayed()
    }
}
