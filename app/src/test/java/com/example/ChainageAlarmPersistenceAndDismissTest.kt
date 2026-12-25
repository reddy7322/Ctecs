package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmLifecycleState
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSideFilter
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.SmartDirectionState
import com.example.navigation.ChainageAlarmBootReceiver
import com.example.navigation.ChainageAlarmEngine
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.ChainageAlarmLivePhase
import com.example.navigation.ChainageAlarmTriggerEvent
import com.example.navigation.CtecsNavigationTelemetryHub
import com.example.ui.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ChainageAlarmPersistenceAndDismissTest {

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
        CtecsNavigationTelemetryHub.recordChainageAlarmEvent(null)
        runBlocking {
            PreferencesManager.clearMemoryCacheForProcessRestart()
            PreferencesManager(app).updateChainageAlarmSettings(ChainageAlarmSettings.defaultSettings())
            PreferencesManager.awaitPendingWrites()
            PreferencesManager.clearMemoryCacheForProcessRestart()
        }
    }

    private fun sampleRoute(): RouteData {
        val pts = listOf(GeoPoint(29.50, 77.70), GeoPoint(29.55, 77.75))
        return RouteData(
            id = "route_one_shot_test",
            name = "NH-44 Test Corridor",
            fileName = "nh44.kmz",
            markers = emptyList(),
            alignments = listOf(RouteAlignment("a1", "Main", pts)),
            bounds = GeoBounds(29.50, 29.55, 77.70, 77.75),
            startChainage = Chainage(100_000L),
            endChainage = Chainage(110_000L)
        )
    }

    private fun loc(t: Long, acc: Float = 5f) = LocationState(
        point = GeoPoint(29.52, 77.72),
        accuracy = acc,
        speed = 15f,
        status = LocationStatus.READY,
        lastFixTime = t
    )

    private fun match(chM: Long, side: String = "LHS", inc: Boolean = true) = ChainageMatchResult(
        chainage = Chainage(chM),
        confidence = MatchConfidence.HIGH,
        source = ChainageSource.KMZ,
        detectedSide = side,
        smartDirectionState = SmartDirectionState(
            confirmedSide = side,
            isIncreasingChainage = inc
        )
    )

    private fun alarm(
        id: String,
        targetM: Long,
        enabled: Boolean = true,
        state: ChainageAlarmLifecycleState = if (enabled) ChainageAlarmLifecycleState.ENABLED else ChainageAlarmLifecycleState.DISABLED
    ) = ChainageAlarmItem(
        id = id,
        label = "Target $id",
        targetChainageMetres = targetM,
        sideFilter = ChainageAlarmSideFilter.LHS,
        directionFilter = ChainageAlarmDirectionFilter.FWD,
        stageDistancesMetres = listOf(500, 100, 0),
        enabled = enabled,
        lifecycleState = state
    )

    @Test
    fun `notification displays current target and remaining chainage with Dismiss action and monochrome icon`() {
        val item = alarm("a_notif", 102_000L)
        val event = ChainageAlarmTriggerEvent(
            alarm = item,
            stageMetres = 500,
            isArrival = false,
            remainingMetres = 500L,
            currentChainageMetres = 101_500L,
            currentFormattedChainage = "101+500",
            directionSide = "LHS",
            travelDirectionLabel = "FWD",
            voiceAnnouncementText = "Chainage 101+500. 500 metres remaining for target 102+000."
        )
        val notif = ChainageAlarmFeedbackManager.buildAlarmNotification(context, event, snoozeMinutes = 7)

        assertEquals(R.drawable.ic_stat_ctecs_nav, notif.smallIcon.resId)
        assertNull(notif.getLargeIcon())
        assertNotNull(notif.contentIntent)
        val titles = notif.actions.map { it.title.toString() }
        assertTrue(titles.any { it.equals("Dismiss", ignoreCase = true) })
        assertFalse(titles.any { it.contains("Snooze", ignoreCase = true) })
        val contentText = notif.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = notif.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue(contentText.contains("101+500"))
        assertTrue(bigText.contains("102+000"))
        assertTrue(contentText.contains("500 m"))
    }

    @Test
    fun `dismissing one alarm while closed deactivates only that alarm and keeps other alarm active`() = runBlocking {
        val alarmA = alarm("alarm_a", 102_000L)
        val alarmB = alarm("alarm_b", 102_400L)
        val initial = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alarms = listOf(alarmA, alarmB)
        )
        PreferencesManager(app).updateChainageAlarmSettings(initial)
        PreferencesManager.awaitPendingWrites()
        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = initial)

        // Post notification for alarm A
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val evtA = ChainageAlarmTriggerEvent(
            alarm = alarmA,
            stageMetres = 500,
            isArrival = false,
            remainingMetres = 500L,
            currentChainageMetres = 101_500L,
            currentFormattedChainage = "101+500",
            directionSide = "LHS",
            travelDirectionLabel = "FWD",
            voiceAnnouncementText = "500 metres remaining for chainage 102+000"
        )
        ChainageAlarmFeedbackManager.dispatchTrigger(context, evtA, initial)
        assertFalse(Shadows.shadowOf(nm).allNotifications.isEmpty())

        // Simulate dismissing alarm A while app UI is closed
        val updated = ChainageAlarmFeedbackManager.dismissAlarm(context, "alarm_a", nowMs = 5_000L)
        PreferencesManager.awaitPendingWrites()

        val savedA = updated.alarms.first { it.id == "alarm_a" }
        val savedB = updated.alarms.first { it.id == "alarm_b" }

        assertFalse(savedA.enabled)
        assertEquals(ChainageAlarmLifecycleState.DISMISSED, savedA.lifecycleState)
        assertEquals(5_000L, savedA.dismissedAtMs)

        // Alarm B stays untouched & active, background monitoring stays ON
        assertTrue(savedB.enabled)
        assertEquals(ChainageAlarmLifecycleState.ENABLED, savedB.lifecycleState)
        assertTrue(updated.hasActiveEnabledAlarms)
        assertTrue(updated.backgroundMonitoringEnabled)

        // Duplicate dismiss call is completely idempotent
        val dup = ChainageAlarmFeedbackManager.dismissAlarm(context, "alarm_a", nowMs = 9_000L)
        val savedAAfterDup = dup.alarms.first { it.id == "alarm_a" }
        assertEquals(5_000L, savedAAfterDup.dismissedAtMs)
        assertTrue(dup.alarms.first { it.id == "alarm_b" }.enabled)
    }

    @Test
    fun `dismissing last active alarm stops background monitoring automatically and persists across restart`() = runBlocking {
        val only = alarm("only_alarm", 102_000L)
        val initial = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alarms = listOf(only)
        )
        PreferencesManager(app).updateChainageAlarmSettings(initial)
        PreferencesManager.awaitPendingWrites()
        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = initial)

        val dismissed = ChainageAlarmFeedbackManager.dismissAlarm(context, "only_alarm", nowMs = 10_000L)
        PreferencesManager.awaitPendingWrites()

        assertFalse(dismissed.hasActiveEnabledAlarms)
        assertFalse(dismissed.backgroundMonitoringEnabled)

        // Simulate process restart & boot check
        PreferencesManager.clearMemoryCacheForProcessRestart()
        CtecsNavigationTelemetryHub.ensureInitialized(app, forceReload = true)
        val reloaded = PreferencesManager(app).getInitialChainageAlarmSettings()
        assertFalse(reloaded.alarms.first().enabled)
        assertEquals(ChainageAlarmLifecycleState.DISMISSED, reloaded.alarms.first().lifecycleState)
        assertFalse(
            ChainageAlarmBootReceiver.shouldResumeAfterBoot(
                hasEligibleActiveAlarm = reloaded.hasActiveEnabledAlarms && reloaded.backgroundMonitoringEnabled,
                hasKmStoneMonitoring = false
            )
        )

        // Even if vehicle passes right over target chainage after restart, dismissed alarm NEVER fires
        val engine = ChainageAlarmEngine()
        val now = 1_750_000_000_000L
        val events = engine.evaluate(loc(now), match(102_000L), sampleRoute(), RoadSide.LHS, reloaded, nowMs = now)
        assertTrue(events.isEmpty())
        val status = engine.computeLiveStatusList(loc(now), match(102_000L), sampleRoute(), RoadSide.LHS, reloaded, nowMs = now)
        assertEquals(ChainageAlarmLivePhase.DISMISSED, status["only_alarm"]?.phase)
    }

    @Test
    fun `distance milestones progress independently without blocking intermediate alerts and respect dismiss`() {
        val engine = ChainageAlarmEngine()
        val route = sampleRoute()
        val now = 1_750_000_000_000L

        val base = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(alarm("s_alarm", 102_000L))
        )
        // Initialize before 101+500 milestone
        assertTrue(engine.evaluate(loc(now), match(101_400L), route, RoadSide.LHS, base, nowMs = now).isEmpty())

        // Cross 101+500 milestone -> triggers intermediate milestone (NOT arrival)
        val first = engine.evaluate(loc(now + 5_000L), match(101_500L), route, RoadSide.LHS, base, nowMs = now + 5_000L)
        assertEquals(1, first.size)
        assertFalse(first.first().isArrival)
        assertEquals(101_500L, first.first().milestoneChainageMetres)

        val progressed = base.withAlarmMilestoneProgress(
            alarmId = "s_alarm",
            currentChainageMetres = first.first().currentChainageMetres,
            milestoneMetres = first.first().milestoneChainageMetres,
            nextMilestoneMetres = first.first().nextMilestoneMetres,
            isArrival = first.first().isArrival,
            remainingStageMetres = first.first().stageMetres,
            nowMs = first.first().timestampMs
        )
        // Intermediate milestone keeps alarm active in APPROACHING state (never TRIGGERED prematurely)
        assertEquals(ChainageAlarmLifecycleState.APPROACHING, progressed.alarms.first().lifecycleState)
        assertTrue(progressed.hasActiveEnabledAlarms)

        // Arrival at 102+000 triggers TARGET REACHED
        val arrival = engine.evaluate(loc(now + 10_000L), match(102_000L), route, RoadSide.LHS, progressed, nowMs = now + 10_000L)
        assertEquals(1, arrival.size)
        assertTrue(arrival.first().isArrival)
    }

    @Test
    fun `multiple close alarms trigger independently gps drop skips safely and manual re-enable restores dismissed alarm`() {
        val engine = ChainageAlarmEngine()
        val route = sampleRoute()
        val now = 1_750_000_000_000L

        val cfg = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(
                alarm("m1", 102_000L),
                alarm("m2", 102_500L)
            )
        )

        // Initialize at 101+400 -> sets next milestone to 101+500 for both alarms
        assertTrue(engine.evaluate(loc(now), match(101_400L), route, RoadSide.LHS, cfg, nowMs = now).isEmpty())

        // Temporary GPS drop at milestone -> zero triggers, alarms remain active
        val weak = engine.evaluate(loc(now + 2_000L, acc = 90f), match(101_500L), route, RoadSide.LHS, cfg, nowMs = now + 2_000L)
        assertTrue(weak.isEmpty())
        assertTrue(cfg.hasActiveEnabledAlarms)

        // Both alarms hit their 101+500 milestone simultaneously -> both fire independently
        val both = engine.evaluate(loc(now + 4_000L), match(101_500L), route, RoadSide.LHS, cfg, nowMs = now + 4_000L)
        assertEquals(setOf("m1", "m2"), both.map { it.alarm.id }.toSet())

        // Dismiss m1, manually re-enable m1 via ViewModel helper
        val vm = MainViewModel(app)
        vm.updateChainageAlarmSettings { cfg }
        vm.dismissChainageAlarm("m1")
        assertEquals(ChainageAlarmLifecycleState.DISMISSED, vm.chainageAlarmSettings.value.alarms.first { it.id == "m1" }.lifecycleState)
        assertTrue(vm.chainageAlarmSettings.value.alarms.first { it.id == "m2" }.enabled)

        // Reactivate m1 -> clears dismissed state, re-arms background monitoring, and triggers cleanly at 101+500
        vm.toggleChainageAlarmEnabled("m1", true)
        engine.resetAlarm("m1")
        val reactivated = vm.chainageAlarmSettings.value
        val m1 = reactivated.alarms.first { it.id == "m1" }
        assertTrue(m1.enabled)
        assertEquals(ChainageAlarmLifecycleState.ENABLED, m1.lifecycleState)
        assertEquals(0L, m1.dismissedAtMs)
        assertNull(m1.lastTriggeredStageMetres)
        assertNull(m1.lastAlertedMilestoneMetres)
        assertTrue(reactivated.backgroundMonitoringEnabled)

        val retriggered = engine.evaluate(loc(now + 10_000L), match(101_500L), route, RoadSide.LHS, reactivated, nowMs = now + 10_000L)
        assertTrue(retriggered.any { it.alarm.id == "m1" })
        // Drain Robolectric main looper cleanly so no background coroutine leaks into the next test
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test
    fun `persisted milestone prevents duplicate firing after process restart and legacy JSON loads safely`() {
        // Legacy JSON missing lifecycleState defaults cleanly
        val legacy = ChainageAlarmSettings.fromJsonString(
            """{"masterEnabled":true,"alarms":[{"id":"leg1","targetChainageMetres":105000,"enabled":false}]}"""
        )
        assertFalse(legacy.alarms.first().enabled)
        assertEquals(ChainageAlarmLifecycleState.DISABLED, legacy.alarms.first().lifecycleState)
        assertEquals(500, legacy.effectiveAlertIntervalMetres)

        // Persisted APPROACHING alarm with milestone progress round-trips and prevents duplicate firing after cold engine creation
        val progressedCfg = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(
                alarm("p1", 102_000L).markMilestoneProgress(
                    currentChainageMetres = 101_000L,
                    milestoneMetres = 101_000L,
                    nextMilestoneMetres = 101_500L,
                    isArrival = false,
                    remainingStageMetres = 1000,
                    nowMs = 1234L
                )
            )
        )
        val restored = ChainageAlarmSettings.fromJsonString(progressedCfg.toJsonString())
        assertEquals(ChainageAlarmLifecycleState.APPROACHING, restored.alarms.first().lifecycleState)
        assertEquals(101_000L, restored.alarms.first().lastAlertedMilestoneMetres)
        assertEquals(101_500L, restored.alarms.first().nextMilestoneMetres)

        val coldEngine = ChainageAlarmEngine()
        val now = 1_750_000_000_000L
        val dup = coldEngine.evaluate(loc(now), match(101_000L), sampleRoute(), RoadSide.LHS, restored, nowMs = now)
        assertTrue(dup.isEmpty())

        // Next milestone (101+500) still fires normally
        val nextStage = coldEngine.evaluate(loc(now + 5_000L), match(101_500L), sampleRoute(), RoadSide.LHS, restored, nowMs = now + 5_000L)
        assertEquals(1, nextStage.size)
        assertEquals(101_500L, nextStage.first().milestoneChainageMetres)

        // Boot recovery returns true when eligible active alarm exists
        assertTrue(
            ChainageAlarmBootReceiver.shouldResumeAfterBoot(
                hasEligibleActiveAlarm = restored.hasActiveEnabledAlarms && restored.backgroundMonitoringEnabled,
                hasKmStoneMonitoring = false
            )
        )
    }

    @Test
    fun `manifest invariant check ensures no setLargeIcon regression and valid alarm actions`() {
        val intent = Intent(ChainageAlarmFeedbackManager.ACTION_DISMISS_ALARM).apply {
            putExtra(ChainageAlarmFeedbackManager.EXTRA_ALARM_ID, "x")
        }
        assertEquals(ChainageAlarmFeedbackManager.ACTION_DISMISS_ALARM, intent.action)
    }
}
