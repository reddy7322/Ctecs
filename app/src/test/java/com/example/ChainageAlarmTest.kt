package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSideFilter
import com.example.model.ChainageAlarmSoundSource
import com.example.navigation.ChainageAlarmSoundManager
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
import com.example.navigation.ChainageAlarmFeedbackManager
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
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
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
            startChainage = Chainage(144_000L),
            endChainage = Chainage(146_000L)
        )
    }

    @Test
    fun `tools Quick Access displays Chainage Alarm card and CRUD persists alarms`() {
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

        // 1. BIG Quick Access card named "Chainage Alarm" is visible and opens screen
        composeRule.onNodeWithTag("quick_access_chainage_alarm")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chainage_alarm_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_empty_state").assertIsDisplayed()
        // Settings controls must NOT be shown initially
        composeRule.onNodeWithTag("chainage_alarm_editor_panel").assertDoesNotExist()
        composeRule.onNodeWithTag("chainage_alarm_background_switch").assertDoesNotExist()

        // 2. Add Chainage Alarm for 145+000 via inline expandable panel
        composeRule.onNodeWithTag("chainage_alarm_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_editor_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_target_input").performScrollTo().performTextReplacement("145+000")
        composeRule.onNodeWithTag("chainage_alarm_side_LHS").performScrollTo().performClick()
        composeRule.onNodeWithTag("chainage_alarm_dir_FWD").performScrollTo().performClick()
        composeRule.onNodeWithTag("chainage_alarm_mode_VOICE_ONLY").performScrollTo().performClick()
        composeRule.onNodeWithTag("alarm_distance_preset_250").performScrollTo().performClick()
        composeRule.onNodeWithTag("chainage_alarm_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Editor collapses automatically after Save
        composeRule.onNodeWithTag("chainage_alarm_editor_panel").assertDoesNotExist()
        assertEquals(1, vm.chainageAlarmSettings.value.alarms.size)
        val saved = vm.chainageAlarmSettings.value.alarms.first()
        assertEquals(145_000L, saved.targetChainageMetres)
        assertEquals(ChainageAlarmSideFilter.LHS, saved.sideFilter)
        assertEquals(ChainageAlarmDirectionFilter.FWD, saved.directionFilter)
        assertEquals(250, saved.normalizedStagesDescending.first())
        assertEquals(ChainageAlarmAlertMode.VOICE_ONLY, vm.chainageAlarmSettings.value.alertMode)
        composeRule.onNodeWithText("145+000").assertIsDisplayed()

        // 3. Edit existing alarm in place without creating duplicates
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_edit_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_target_input").performScrollTo().performTextReplacement("146+500")
        composeRule.onNodeWithTag("chainage_alarm_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, vm.chainageAlarmSettings.value.alarms.size)
        assertEquals(146_500L, vm.chainageAlarmSettings.value.alarms.first().targetChainageMetres)

        // 4. Cold persistence check
        runBlocking { PreferencesManager.awaitPendingWrites() }
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val reloadedVm = MainViewModel(app)
        assertEquals(ChainageAlarmAlertMode.VOICE_ONLY, reloadedVm.chainageAlarmSettings.value.alertMode)
        assertEquals(1, reloadedVm.chainageAlarmSettings.value.alarms.size)

        // 5. Duplicate alarm via three-dot menu creates independent copy
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_duplicate_${saved.id}").performClick()
        composeRule.waitForIdle()
        assertEquals(2, vm.chainageAlarmSettings.value.alarms.size)
        val duplicate = vm.chainageAlarmSettings.value.alarms.first { it.id != saved.id }

        // 6. Pause / Resume via three-dot menu affects only target alarm
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_pause_resume_${saved.id}").performClick()
        composeRule.waitForIdle()
        assertFalse(vm.chainageAlarmSettings.value.alarms.first { it.id == saved.id }.enabled)
        assertTrue(vm.chainageAlarmSettings.value.alarms.first { it.id == duplicate.id }.enabled)

        // 7. Re-arm via three-dot menu reactivates paused alarm
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_rearm_${saved.id}").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.chainageAlarmSettings.value.alarms.first { it.id == saved.id }.enabled)

        // 8. Switch toggle & delete both alarms
        composeRule.onNodeWithTag("chainage_alarm_toggle_${saved.id}").performClick()
        composeRule.waitForIdle()
        assertFalse(vm.chainageAlarmSettings.value.alarms.first { it.id == saved.id }.enabled)
        composeRule.onNodeWithTag("chainage_alarm_menu_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_delete_${saved.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_menu_${duplicate.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_delete_${duplicate.id}").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.chainageAlarmSettings.value.alarms.isEmpty())
    }

    @Test
    fun `sound source persistence distance presets and missing custom audio fallback work cleanly`() {
        // Legacy JSON missing new fields defaults gracefully
        val legacy = ChainageAlarmSettings.fromJsonString("""{"masterEnabled":true,"alertMode":"SOUND_ONLY","alarms":[]}""")
        assertEquals(ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM, legacy.soundSource)
        assertEquals(500, legacy.defaultAnnouncementDistanceMetres)
        assertEquals(ChainageAlarmAlertMode.SOUND_ONLY, legacy.alertMode)

        // Custom audio & 2 km announcement distance round-trip
        val customSettings = ChainageAlarmSettings(
            soundSource = ChainageAlarmSoundSource.CUSTOM_AUDIO,
            soundUri = "content://com.android.providers.downloads.documents/document/999999",
            soundTitle = "SiteHorn",
            defaultAnnouncementDistanceMetres = 2000
        )
        val restored = ChainageAlarmSettings.fromJsonString(customSettings.toJsonString())
        assertEquals(ChainageAlarmSoundSource.CUSTOM_AUDIO, restored.soundSource)
        assertEquals("SiteHorn", restored.resolvedSoundDisplayName)
        assertEquals(2000, restored.defaultAnnouncementDistanceMetres)
        assertEquals("2 km", ChainageAlarmItem.formatStageLabel(2000))
        assertEquals("1 km", ChainageAlarmItem.formatStageLabel(1000))
        assertEquals("250 m", ChainageAlarmItem.formatStageLabel(250))

        // Silent mode resolves without fallback
        val silentResolved = ChainageAlarmSoundManager.resolveEffectiveAlarmSound(
            context,
            customSettings.copy(soundSource = ChainageAlarmSoundSource.SILENT)
        )
        assertEquals("Silent", silentResolved.displayTitle)
        assertFalse(silentResolved.usedFallback)

        // Unavailable custom URI falls back safely to default system alarm
        val missingResolved = ChainageAlarmSoundManager.resolveEffectiveAlarmSound(
            context,
            customSettings
        )
        assertTrue(missingResolved.usedFallback)
    }

    @Test
    fun `engine fires multi-stage alerts avoids duplicates rearms after passing and handles filters`() {
        val engine = ChainageAlarmEngine()
        val route = sampleRoute()
        val targetAlarm = ChainageAlarmItem(
            id = "alarm_145",
            label = "Major Bridge",
            targetChainageMetres = 145_000L,
            sideFilter = ChainageAlarmSideFilter.LHS,
            directionFilter = ChainageAlarmDirectionFilter.FWD,
            stageDistancesMetres = listOf(500, 100, 0),
            rearmDistanceMetres = 200
        )
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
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

        // Far away (800 m) -> zero triggers
        assertTrue(engine.evaluate(loc(now), match(144_200L), route, RoadSide.LHS, settings, nowMs = now).isEmpty())

        // Weak GPS accuracy -> skipped safely
        assertTrue(engine.evaluate(loc(now + 1_000L, acc = 80f), match(144_550L), route, RoadSide.LHS, settings, nowMs = now + 1_000L).isEmpty())

        // Wrong road side (RHS) -> skipped safely
        assertTrue(engine.evaluate(loc(now + 2_000L), match(144_550L, side = "RHS", inc = false), route, RoadSide.RHS, settings, nowMs = now + 2_000L).isEmpty())

        // Enters 500 m zone -> triggers 500 m stage with exact TTS text
        val t500 = engine.evaluate(loc(now + 3_000L), match(144_550L), route, RoadSide.LHS, settings, nowMs = now + 3_000L)
        assertEquals(1, t500.size)
        assertEquals(500, t500.first().stageMetres)
        assertEquals("500 metres remaining for chainage 145+000", t500.first().voiceAnnouncementText)

        // Repeated reading inside 500 m zone -> zero duplicate trigger
        assertTrue(engine.evaluate(loc(now + 4_000L), match(144_620L), route, RoadSide.LHS, settings, nowMs = now + 4_000L).isEmpty())

        // Enters 100 m zone -> triggers 100 m stage
        val t100 = engine.evaluate(loc(now + 5_000L), match(144_910L), route, RoadSide.LHS, settings, nowMs = now + 5_000L)
        assertEquals(1, t100.size)
        assertEquals(100, t100.first().stageMetres)

        // Arrives at target -> triggers 0 m arrival
        val tArr = engine.evaluate(loc(now + 6_000L), match(145_010L), route, RoadSide.LHS, settings, nowMs = now + 6_000L)
        assertEquals(1, tArr.size)
        assertTrue(tArr.first().isArrival)
        assertEquals("Arriving at chainage 145+000", tArr.first().voiceAnnouncementText)

        // Move cleanly past (> 500 + 200 = 700 m away) in gradual steps -> re-arms without false jump rejection
        assertTrue(engine.evaluate(loc(now + 9_000L), match(145_400L), route, RoadSide.LHS, settings, nowMs = now + 9_000L).isEmpty())
        assertTrue(engine.evaluate(loc(now + 12_000L), match(145_800L), route, RoadSide.LHS, settings, nowMs = now + 12_000L).isEmpty())
    }
}
