package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.ui.community.WhatsAppCommunityPopup
import com.example.ui.community.WhatsAppCommunitySettingsRow
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class WhatsAppCommunityInvitationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences(WhatsAppCommunityInvitationManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun dailyFrequency_showsOncePerCalendarDay_persistsAcrossRestarts_andResetsNextDay() {
        val prefs = app.getSharedPreferences("test_whatsapp_daily_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        var simulatedDate = "2026-12-08"
        val firstLaunchManager = WhatsAppCommunityInvitationManager(prefs) { simulatedDate }

        assertTrue(firstLaunchManager.isDailyInvitationEnabled())
        assertNull(firstLaunchManager.getLastShownDate())
        assertTrue(firstLaunchManager.shouldShowToday())

        firstLaunchManager.markShownToday()
        assertEquals("2026-12-08", firstLaunchManager.getLastShownDate())
        assertFalse(firstLaunchManager.shouldShowToday())

        // Simulate full app restart on the same calendar day
        val sameDayRestartManager = WhatsAppCommunityInvitationManager(prefs) { simulatedDate }
        assertFalse(sameDayRestartManager.shouldShowToday())

        // Advance to next calendar day -> automatically resets
        simulatedDate = "2026-12-09"
        val nextDayManager = WhatsAppCommunityInvitationManager(prefs) { simulatedDate }
        assertTrue(nextDayManager.shouldShowToday())

        nextDayManager.markShownToday()
        assertEquals("2026-12-09", nextDayManager.getLastShownDate())
        assertFalse(nextDayManager.shouldShowToday())
    }

    @Test
    fun settingsToggle_disablingSuppressesInvitationAcrossAllDays() {
        val prefs = app.getSharedPreferences("test_whatsapp_toggle_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        var simulatedDate = "2026-12-08"
        val manager = WhatsAppCommunityInvitationManager(prefs) { simulatedDate }

        assertTrue(manager.shouldShowToday())
        manager.setDailyInvitationEnabled(false)
        assertFalse(manager.isDailyInvitationEnabled())
        assertFalse(manager.shouldShowToday())

        // Still suppressed on subsequent days while disabled
        simulatedDate = "2026-12-10"
        assertFalse(manager.shouldShowToday())

        // Re-enabling makes it eligible again
        manager.setDailyInvitationEnabled(true)
        assertTrue(manager.isDailyInvitationEnabled())
        assertTrue(manager.shouldShowToday())
    }

    @Test
    fun inviteIntent_usesExactWhatsAppGroupUrlAndActionView() {
        val intent = WhatsAppCommunityInvitationManager.createInviteIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(
            Uri.parse("https://chat.whatsapp.com/EJf6SqAjuBMEIs3cuNyrVY?s=cl&p=a&iam=2"),
            intent.data
        )
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun popupUi_displaysExactCopyAndTriggersActions_inDarkAndLightThemes() {
        var joinClicked = 0
        var dismissClicked = 0
        var themeMode by mutableStateOf("dark")

        composeRule.setContent {
            MyApplicationTheme(themeMode = themeMode) {
                WhatsAppCommunityPopup(
                    onJoinGroup = { joinClicked++ },
                    onDismiss = { dismissClicked++ }
                )
            }
        }

        composeRule.onNodeWithTag("whatsapp_community_popup").assertIsDisplayed()
        composeRule.onNodeWithText("Join CTECS WhatsApp Group").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Stay connected for app updates, new features, announcements and support."
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Join Group").assertIsDisplayed()
        composeRule.onNodeWithText("Maybe Later").assertIsDisplayed()

        composeRule.onNodeWithTag("whatsapp_join_group_button").performClick()
        assertEquals(1, joinClicked)

        // Verify in light theme as well
        themeMode = "light"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("whatsapp_maybe_later_button").performClick()
        assertEquals(1, dismissClicked)
    }

    @Test
    fun settingsRow_togglesDailyInvitationState() {
        var enabled by mutableStateOf(true)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WhatsAppCommunitySettingsRow(
                    enabled = enabled,
                    onToggle = { enabled = it }
                )
            }
        }

        composeRule.onNodeWithText("WhatsApp Community Invitation").assertIsDisplayed()
        composeRule.onNodeWithText("Show Daily Invitation").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_whatsapp_daily_invitation_switch").assertIsOn()

        composeRule.onNodeWithTag("settings_whatsapp_daily_invitation_switch").performClick()
        composeRule.waitForIdle()
        assertFalse(enabled)
        composeRule.onNodeWithTag("settings_whatsapp_daily_invitation_switch").assertIsOff()
    }
}
