package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.data.PreferencesManager
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageAlarmAlertMode
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmLifecycleState
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSideFilter
import com.example.model.ChainageAlarmSoundSource
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.SmartDirectionState
import com.example.navigation.ChainageAlarmEngine
import com.example.navigation.ChainageAlarmSoundManager
import com.example.navigation.CtecsNavigationTelemetryHub
import com.example.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.SmartHighwayToolsScreen
import com.example.update.WhatsNewManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class ChainageAlarmTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.reset()
        CtecsNavigationTelemetryHub.setKmStoneServiceRunning(false, null)
        WhatsAppCommunityInvitationManager(app).markShownToday()
        runBlocking {
            WhatsNewManager(app).markCurrentVersionAsSeen()
            PreferencesManager.clearMemoryCacheForProcessRestart()
            PreferencesManager(app).updateChainageAlarmSettings(ChainageAlarmSettings.defaultSettings())
            PreferencesManager.awaitPendingWrites()
            PreferencesManager.clearMemoryCacheForProcessRestart()
        }
    }

    private fun sampleRoute(): RouteData {
        val pts = listOf(GeoPoint(29.50, 77.70), GeoPoint(29.55, 77.75))
        return RouteData(
            id = "route_alarm_test",
            name = "NH-58 Alarm Route",
            fileName = "nh58.kmz",
            markers = emptyList(),
            alignments = listOf(RouteAlignment("a1", "Main", pts)),
            bounds = GeoBounds(29.50, 29.55, 77.70, 77.75),
            startChainage = Chainage(164_000L),
            endChainage = Chainage(172_000L)
        )
    }

    @Test
    fun `tools Quick Access opens minimalist Chainage Alarm screen with separate Add and Global Settings popups`() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        // 1. Open Chainage Alarm
        composeRule.onNodeWithTag("quick_access_chainage_alarm")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chainage_alarm_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_add_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_settings_button").assertIsDisplayed()

        // 2. Open compact Add Alarm popup — verify ONLY target chainage + background monitoring exist
        composeRule.onNodeWithTag("chainage_alarm_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_add_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_target_input").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_bg_switch").assertIsDisplayed()
        // Forbidden fields must NOT exist in Add Alarm popup
        composeRule.onNodeWithTag("chainage_alarm_side_LHS").assertDoesNotExist()
        composeRule.onNodeWithTag("chainage_alarm_dir_FWD").assertDoesNotExist()
        composeRule.onNodeWithTag("global_volume_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("global_voice_switch").assertDoesNotExist()

        composeRule.onNodeWithTag("chainage_alarm_target_input").performTextReplacement("168+400")
        composeRule.onNodeWithTag("chainage_alarm_save_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chainage_alarm_add_dialog").assertDoesNotExist()
        assertEquals(1, vm.chainageAlarmSettings.value.alarms.size)
        val saved = vm.chainageAlarmSettings.value.alarms.first()
        assertEquals(168_400L, saved.targetChainageMetres)
        composeRule.onNodeWithText("168+400").assertIsDisplayed()

        // Honest monitoring status: service is NOT running so row must NOT show "Background Monitoring: Active"
        assertTrue(composeRule.onAllNodesWithTextSafe("Background Monitoring: Active") == 0)

        // 3. Edit existing alarm in place via three-dot menu
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_edit_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_target_input").performTextReplacement("169+500")
        composeRule.onNodeWithTag("chainage_alarm_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, vm.chainageAlarmSettings.value.alarms.size)
        assertEquals(169_500L, vm.chainageAlarmSettings.value.alarms.first().targetChainageMetres)

        // 4. Open Global Alarm Settings popup — confirm distance presets & ZERO time-based options
        composeRule.onNodeWithTag("chainage_alarm_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("global_alarm_settings_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("global_sound_dropdown").assertIsDisplayed()
        composeRule.onNodeWithTag("global_voice_switch").assertIsDisplayed()
        composeRule.onNodeWithTag("global_interval_preset_100").assertIsDisplayed()
        composeRule.onNodeWithTag("global_interval_preset_250").assertIsDisplayed()
        composeRule.onNodeWithTag("global_interval_preset_500").assertIsDisplayed()
        composeRule.onNodeWithTag("global_interval_preset_1000").assertIsDisplayed()
        composeRule.onNodeWithTag("global_interval_preset_2000").assertIsDisplayed()
        composeRule.onNodeWithTag("global_interval_preset_custom").assertIsDisplayed()

        // Zero time-based options anywhere in Global Alarm Settings
        assertEquals(0, composeRule.onAllNodesWithTextSafe("10 seconds"))
        assertEquals(0, composeRule.onAllNodesWithTextSafe("30 seconds"))
        assertEquals(0, composeRule.onAllNodesWithTextSafe("1 minute"))
        assertEquals(0, composeRule.onAllNodesWithTextSafe("2 minutes"))
        assertEquals(0, composeRule.onAllNodesWithTextSafe("5 minutes"))

        // Select custom 750 m interval and save globally
        composeRule.onNodeWithTag("global_interval_preset_custom").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("global_interval_custom_input").performScrollTo().performTextReplacement("750")
        composeRule.onNodeWithTag("global_settings_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals(750, vm.chainageAlarmSettings.value.effectiveAlertIntervalMetres)
        composeRule.onNodeWithText("Alert Interval: Every 750 m").assertIsDisplayed()

        // 5. Cold persistence check
        runBlocking { PreferencesManager.awaitPendingWrites() }
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val reloadedVm = MainViewModel(app)
        assertEquals(750, reloadedVm.chainageAlarmSettings.value.effectiveAlertIntervalMetres)
        assertEquals(1, reloadedVm.chainageAlarmSettings.value.alarms.size)
        assertEquals(169_500L, reloadedVm.chainageAlarmSettings.value.alarms.first().targetChainageMetres)

        // 6. Toggle & delete alarm
        composeRule.onNodeWithTag("chainage_alarm_toggle_${saved.id}").performClick()
        composeRule.waitForIdle()
        assertFalse(vm.chainageAlarmSettings.value.alarms.first().enabled)
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_delete_${saved.id}").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.chainageAlarmSettings.value.alarms.isEmpty())
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextSafe(text: String): Int {
        return onAllNodes(androidx.compose.ui.test.hasText(text, substring = true, ignoreCase = true))
            .fetchSemanticsNodes()
            .size
    }

    @Test
    fun `sound source persistence distance presets and missing custom audio fallback work cleanly`() {
        val legacy = ChainageAlarmSettings.fromJsonString("""{"masterEnabled":true,"alertMode":"SOUND_ONLY","alarms":[]}""")
        assertEquals(ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM, legacy.soundSource)
        assertEquals(500, legacy.defaultAnnouncementDistanceMetres)
        assertEquals(500, legacy.effectiveAlertIntervalMetres)
        assertEquals(ChainageAlarmAlertMode.SOUND_ONLY, legacy.alertMode)

        val customSettings = ChainageAlarmSettings(
            soundSource = ChainageAlarmSoundSource.CUSTOM_AUDIO,
            soundUri = "content://com.android.providers.downloads.documents/document/999999",
            soundTitle = "SiteHorn",
            defaultAnnouncementDistanceMetres = 2000,
            alertIntervalMetres = 2000
        )
        val restored = ChainageAlarmSettings.fromJsonString(customSettings.toJsonString())
        assertEquals(ChainageAlarmSoundSource.CUSTOM_AUDIO, restored.soundSource)
        assertEquals("SiteHorn", restored.resolvedSoundDisplayName)
        assertEquals(2000, restored.effectiveAlertIntervalMetres)
        assertEquals("2 km", ChainageAlarmSettings.formatIntervalLabel(2000))
        assertEquals("1 km", ChainageAlarmSettings.formatIntervalLabel(1000))
        assertEquals("250 m", ChainageAlarmSettings.formatIntervalLabel(250))

        val silentResolved = ChainageAlarmSoundManager.resolveEffectiveAlarmSound(
            context,
            customSettings.copy(soundSource = ChainageAlarmSoundSource.SILENT)
        )
        assertEquals("Silent", silentResolved.displayTitle)
        assertFalse(silentResolved.usedFallback)

        val missingResolved = ChainageAlarmSoundManager.resolveEffectiveAlarmSound(
            context,
            customSettings
        )
        assertTrue(missingResolved.usedFallback)
    }

    @Test
    fun `engine fires distance-based milestones at exact 500m intervals up to target reached`() {
        val engine = ChainageAlarmEngine()
        val route = sampleRoute()
        val targetAlarm = ChainageAlarmItem(
            id = "alarm_168400",
            label = "Major Bridge",
            targetChainageMetres = 168_400L,
            sideFilter = ChainageAlarmSideFilter.ANY,
            directionFilter = ChainageAlarmDirectionFilter.ANY,
            enabled = true,
            lifecycleState = ChainageAlarmLifecycleState.ENABLED
        )
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(targetAlarm)
        )

        val now = 1_750_000_000_000L
        fun loc(t: Long, acc: Float = 4f) = LocationState(
            point = GeoPoint(29.52, 77.72),
            accuracy = acc,
            speed = 12f,
            status = LocationStatus.READY,
            lastFixTime = t
        )
        fun match(chM: Long, side: String = "LHS", inc: Boolean = true) = ChainageMatchResult(
            chainage = Chainage(chM),
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.KMZ,
            detectedSide = side,
            smartDirectionState = SmartDirectionState(
                confirmedSide = side,
                isIncreasingChainage = inc
            )
        )

        // Start before 165+900 -> initializes next milestone without firing
        assertTrue(engine.evaluate(loc(now), match(165_800L), route, RoadSide.LHS, settings, nowMs = now).isEmpty())

        // Weak GPS fix -> ignored
        assertTrue(engine.evaluate(loc(now + 1_000L, acc = 80f), match(165_900L), route, RoadSide.LHS, settings, nowMs = now + 1_000L).isEmpty())

        val expectedMilestones = listOf(165_900L, 166_400L, 166_900L, 167_400L, 167_900L)
        var t = now + 3_000L
        for (expected in expectedMilestones) {
            val evts = engine.evaluate(loc(t), match(expected), route, RoadSide.LHS, settings, nowMs = t)
            assertEquals("Expected trigger at $expected", 1, evts.size)
            assertEquals(expected, evts.first().milestoneChainageMetres)
            assertFalse(evts.first().isArrival)
            // GPS jitter backward produces zero duplicate
            assertTrue(engine.evaluate(loc(t + 1_000L), match(expected - 25L), route, RoadSide.LHS, settings, nowMs = t + 1_000L).isEmpty())
            t += 5_000L
        }

        // Arrival at 168+400
        val arrival = engine.evaluate(loc(t), match(168_400L), route, RoadSide.LHS, settings, nowMs = t)
        assertEquals(1, arrival.size)
        assertTrue(arrival.first().isArrival)
        assertEquals(168_400L, arrival.first().milestoneChainageMetres)
        assertTrue(arrival.first().voiceAnnouncementText.contains("Target reached"))

        // Duplicate fix at target produces zero extra trigger
        assertTrue(engine.evaluate(loc(t + 1_000L), match(168_405L), route, RoadSide.LHS, settings, nowMs = t + 1_000L).isEmpty())
    }
}
