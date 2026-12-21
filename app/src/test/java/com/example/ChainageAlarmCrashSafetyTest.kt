package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.example.model.ChainageMatchResult
import com.example.model.RoadSide
import com.example.navigation.ChainageAlarmActionReceiver
import com.example.navigation.ChainageAlarmBootReceiver
import com.example.navigation.ChainageAlarmEngine
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.ChainageAlarmLivePhase
import com.example.navigation.ChainageAlarmSoundManager
import com.example.navigation.CtecsNavigationTelemetryHub
import com.example.navigation.KmStoneMonitoringForegroundService
import com.example.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.ChainageAlarmScreen
import com.example.ui.tools.parseForgivingChainage
import com.example.update.WhatsNewManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class ChainageAlarmCrashSafetyTest {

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

    @Test
    fun `parseForgivingChainage rejects overflow NaN Infinity and malformed input without crashing`() {
        assertNull(parseForgivingChainage(""))
        assertNull(parseForgivingChainage("   "))
        assertNull(parseForgivingChainage("abc+def"))
        assertNull(parseForgivingChainage("NaN"))
        assertNull(parseForgivingChainage("Infinity"))
        assertNull(parseForgivingChainage("1e500"))
        assertNull(parseForgivingChainage("-10+500"))
        assertNull(parseForgivingChainage("99999999999999999999999"))
        assertNull(parseForgivingChainage("CH ---"))

        assertEquals(145_000L, parseForgivingChainage("145+000")?.metres)
        assertEquals(145_250L, parseForgivingChainage("CH 145+250")?.metres)
        assertEquals(500_000L, parseForgivingChainage("500")?.metres)
        assertEquals(500L, parseForgivingChainage("500 m")?.metres)
        assertEquals(145_500L, parseForgivingChainage("145.5")?.metres)
    }

    @Test
    fun `corrupted JSON isolates bad entries deduplicates IDs and serializes non-finite accuracy safely`() {
        val rawCorruptWithGood = """
            {
              "masterEnabled": true,
              "maxGpsAccuracyMetres": 999999,
              "alarms": [
                {"id": "dup_1", "targetChainageMetres": 145000, "enabled": true},
                {"id": "bad_1", "targetChainageMetres": "not_a_number", "enabled": true},
                {"id": "dup_1", "targetChainageMetres": 146000, "enabled": true},
                {"id": "neg_1", "targetChainageMetres": -500, "enabled": true},
                {"id": "huge_1", "targetChainageMetres": 999999999999, "enabled": true},
                {"id": "good_2", "targetChainageMetres": "147500", "enabled": true, "stages": [-10, 500, 999999, 0]}
              ]
            }
        """.trimIndent()

        val restored = ChainageAlarmSettings.fromJsonString(rawCorruptWithGood)
        assertEquals(3, restored.alarms.size)
        // All IDs must be strictly unique so Compose LazyColumn never crashes on duplicate keys
        assertEquals(restored.alarms.size, restored.alarms.map { it.id }.toSet().size)
        assertTrue(restored.alarms.any { it.targetChainageMetres == 145_000L })
        assertTrue(restored.alarms.any { it.targetChainageMetres == 146_000L })
        val good2 = restored.alarms.first { it.targetChainageMetres == 147_500L }
        assertEquals(listOf(500, 0), good2.normalizedStagesDescending)

        // NaN maxGpsAccuracyMetres must never throw JSONException
        val nanSettings = restored.copy(maxGpsAccuracyMetres = Float.NaN)
        val roundTripped = ChainageAlarmSettings.fromJsonString(nanSettings.toJsonString())
        assertTrue(roundTripped.maxGpsAccuracyMetres.isFinite())
        assertEquals(3, roundTripped.alarms.size)

        // Completely garbled JSON falls back safely
        assertTrue(ChainageAlarmSettings.fromJsonString("{{{corrupt").alarms.isEmpty())
    }

    @Test
    fun `saveChainageAlarmDraft prevents duplicate IDs validates range and preserves unrelated alarms`() {
        val vm = MainViewModel(app)
        val a1 = ChainageAlarmItem(
            id = "same_id",
            label = "First",
            targetChainageMetres = 120_000L,
            sideFilter = ChainageAlarmSideFilter.LHS,
            directionFilter = ChainageAlarmDirectionFilter.FWD,
            stageDistancesMetres = listOf(500, 0)
        )
        assertNull(vm.saveChainageAlarmDraft(a1, isNewAlarm = true))
        // Saving a NEW alarm with a colliding ID must auto-generate a fresh unique ID instead of overwriting or crashing
        val a2 = a1.copy(label = "Second", targetChainageMetres = 121_000L)
        assertNull(vm.saveChainageAlarmDraft(a2, isNewAlarm = true))
        assertEquals(2, vm.chainageAlarmSettings.value.alarms.size)
        assertEquals(2, vm.chainageAlarmSettings.value.alarms.map { it.id }.toSet().size)

        // Invalid out-of-range chainage returns error and leaves existing alarms untouched
        val bad = a1.copy(id = "bad_ch", targetChainageMetres = -100L)
        assertNotNull(vm.saveChainageAlarmDraft(bad, isNewAlarm = true))
        assertEquals(2, vm.chainageAlarmSettings.value.alarms.size)

        // Editing existing alarm updates only that alarm
        val edited = a1.copy(label = "First Updated", targetChainageMetres = 120_500L)
        assertNull(vm.saveChainageAlarmDraft(edited, isNewAlarm = false))
        assertEquals(2, vm.chainageAlarmSettings.value.alarms.size)
        assertEquals("First Updated", vm.chainageAlarmSettings.value.alarms.first { it.id == "same_id" }.label)
    }

    @Test
    fun `denied location and notification permissions never crash service sync or boot recovery`() {
        Shadows.shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )
        KmStoneMonitoringForegroundService.syncServiceState(app, enabled = true)
        assertFalse(CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value)

        KmStoneMonitoringForegroundService.syncBootRecovery(app)
        assertFalse(CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value)

        val vm = MainViewModel(app)
        val alarm = ChainageAlarmItem(id = "perm_alarm", targetChainageMetres = 140_000L)
        assertNull(
            vm.saveChainageAlarmDraft(
                alarm = alarm,
                alertMode = ChainageAlarmAlertMode.SOUND_AND_VOICE,
                backgroundMonitoringEnabled = false,
                isNewAlarm = true
            )
        )
        assertEquals(1, vm.chainageAlarmSettings.value.alarms.size)
    }

    @Test
    fun `disabled GPS missing route malformed audio URI and TTS calls never crash`() {
        val engine = ChainageAlarmEngine()
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
            soundSource = ChainageAlarmSoundSource.CUSTOM_AUDIO,
            soundUri = "content://nonexistent.provider/deleted/audio.mp3",
            soundTitle = "DeletedTone",
            alarms = listOf(ChainageAlarmItem(id = "gps_off", targetChainageMetres = 150_000L))
        )
        val disabledLoc = LocationState(status = LocationStatus.DISABLED)
        assertTrue(
            engine.evaluate(
                locationState = disabledLoc,
                matchResult = ChainageMatchResult(),
                routeData = null,
                projectRoadSide = RoadSide.LHS,
                settings = settings
            ).isEmpty()
        )
        val statuses = engine.computeLiveStatusList(
            locationState = disabledLoc,
            matchResult = ChainageMatchResult(),
            routeData = null,
            projectRoadSide = RoadSide.LHS,
            settings = settings
        )
        assertEquals(ChainageAlarmLivePhase.NO_ROUTE, statuses["gps_off"]?.phase)

        // Missing custom audio URI falls back safely without throwing
        val resolved = ChainageAlarmSoundManager.resolveEffectiveAlarmSound(context, settings)
        assertTrue(resolved.usedFallback)
        ChainageAlarmSoundManager.playAlarmSound(context, settings, isPreview = true)
        ChainageAlarmSoundManager.stopPlayback()

        // Voice announcement safe no-op / guarded init
        ChainageAlarmFeedbackManager.speakAnnouncement(context, "")
        ChainageAlarmFeedbackManager.speakAnnouncement(context, "500 metres remaining for chainage 150+000")
        ChainageAlarmFeedbackManager.stopActiveAlertPlayback()

        // BroadcastReceivers handle blank/malformed intents cleanly
        ChainageAlarmActionReceiver().onReceive(context, Intent())
        ChainageAlarmBootReceiver().onReceive(context, Intent("com.example.UNRELATED"))
    }

    @Test
    fun `UI preserves entered fields on invalid chainage and handles denied permissions without crashing`() {
        Shadows.shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val vm = MainViewModel(app)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ChainageAlarmScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("chainage_alarm_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chainage_alarm_target_input").performScrollTo().performTextReplacement("bad_input")
        composeRule.onNodeWithTag("chainage_alarm_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Editor stays open with inline error displayed
        composeRule.onNodeWithTag("chainage_alarm_editor_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chainage_alarm_error_text").assertIsDisplayed()
        assertTrue(vm.chainageAlarmSettings.value.alarms.isEmpty())

        // Correcting input saves cleanly even with permissions denied
        composeRule.onNodeWithTag("chainage_alarm_target_input").performScrollTo().performTextReplacement("152+000")
        composeRule.onNodeWithTag("chainage_alarm_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, vm.chainageAlarmSettings.value.alarms.size)
        assertEquals(152_000L, vm.chainageAlarmSettings.value.alarms.first().targetChainageMetres)
        assertFalse(vm.chainageAlarmSettings.value.backgroundMonitoringEnabled)
    }
}
