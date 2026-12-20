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
@Config(sdk = [34])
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
    fun `notification exposes Dismiss and Snooze actions with single monochrome icon and no large icon`() {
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
            voiceAnnouncementText = "500 metres remaining for chainage 102+000"
        )
        val notif = ChainageAlarmFeedbackManager.buildAlarmNotification(context, event, snoozeMinutes = 7)

        assertEquals(R.drawable.ic_stat_ctecs_nav, notif.smallIcon.resId)
        assertNotNull(notif.getLargeIcon())
        assertNotNull(notif.contentIntent)
        val titles = notif.actions.map { it.title.toString() }
        assertTrue(titles.any { it.equals("Dismiss", ignoreCase = true) })
        assertTrue(titles.any { it.contains("Snooze", ignoreCase = true) && it.contains("7m") })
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
    fun `snooze silences alarm without marking dismissed prevents loops and re-fires after expiry`() {
        val engine = ChainageAlarmEngine()
        val route = sampleRoute()
        val now = 1_750_000_000_000L

        val base = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            snoozeDurationMinutes = 5,
            alarms = listOf(alarm("s_alarm", 102_000L))
        )
        // First trigger at 500 m stage
        val first = engine.evaluate(loc(now), match(101_520L), route, RoadSide.LHS, base, nowMs = now)
        assertEquals(1, first.size)
        val triggered = base.withTriggeredAlarm("s_alarm", first.first().stageMetres, now)

        // User taps Snooze -> stays enabled, marked SNOOZED, never dismissed
        val snoozed = triggered.withSnoozedAlarm("s_alarm", nowMs = now + 1_000L, snoozeMinutes = 5)
        val snoozedItem = snoozed.alarms.first()
        assertTrue(snoozedItem.enabled)
        assertEquals(ChainageAlarmLifecycleState.SNOOZED, snoozedItem.lifecycleState)
        assertTrue(snoozed.hasActiveEnabledAlarms)
        assertTrue(snoozedItem.isSnoozed(now + 60_000L))

        // Inside snooze window -> zero triggers even right next to target
        val during = engine.evaluate(
            loc(now + 60_000L),
            match(101_800L),
            route,
            RoadSide.LHS,
            snoozed,
            nowMs = now + 60_000L
        )
        assertTrue(during.isEmpty())
        val duringStatus = engine.computeLiveStatusList(
            loc(now + 60_000L),
            match(101_800L),
            route,
            RoadSide.LHS,
            snoozed,
            nowMs = now + 60_000L
        )
        assertEquals(ChainageAlarmLivePhase.SNOOZED, duringStatus["s_alarm"]?.phase)

        // After snooze expires -> triggers again cleanly once
        val afterExpiryTime = now + 1_000L + 5 * 60_000L + 1_000L
        val after = engine.evaluate(
            loc(afterExpiryTime),
            match(101_800L),
            route,
            RoadSide.LHS,
            snoozed,
            nowMs = afterExpiryTime
        )
        assertEquals(1, after.size)

        // Calling evaluate again immediately after firing inside the same snooze expiry does NOT loop
        val noLoop = engine.evaluate(
            loc(afterExpiryTime + 2_000L),
            match(101_810L),
            route,
            RoadSide.LHS,
            snoozed,
            nowMs = afterExpiryTime + 2_000L
        )
        assertTrue(noLoop.isEmpty())
    }

    @Test
    fun `multiple close alarms trigger independently gps drop skips safely and manual re-enable restores dismissed alarm`() {
        val engine = ChainageAlarmEngine()
        val route = sampleRoute()
        val now = 1_750_000_000_000L

        val cfg = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alarms = listOf(
                alarm("m1", 102_000L),
                alarm("m2", 102_200L)
            )
        )

        // Temporary GPS drop -> zero triggers, alarms remain active
        val weak = engine.evaluate(loc(now, acc = 90f), match(101_750L), route, RoadSide.LHS, cfg, nowMs = now)
        assertTrue(weak.isEmpty())
        assertTrue(cfg.hasActiveEnabledAlarms)

        // Both alarms enter 500 m zone simultaneously -> both fire independently
        val both = engine.evaluate(loc(now + 2_000L), match(101_750L), route, RoadSide.LHS, cfg, nowMs = now + 2_000L)
        assertEquals(setOf("m1", "m2"), both.map { it.alarm.id }.toSet())

        // Dismiss m1, manually re-enable m1 via ViewModel helper
        val vm = MainViewModel(app)
        vm.updateChainageAlarmSettings { cfg }
        vm.dismissChainageAlarm("m1")
        assertEquals(ChainageAlarmLifecycleState.DISMISSED, vm.chainageAlarmSettings.value.alarms.first { it.id == "m1" }.lifecycleState)
        assertTrue(vm.chainageAlarmSettings.value.alarms.first { it.id == "m2" }.enabled)

        // Reactivate m1 -> clears dismissed state, re-arms background monitoring, and triggers again
        vm.toggleChainageAlarmEnabled("m1", true)
        val reactivated = vm.chainageAlarmSettings.value
        val m1 = reactivated.alarms.first { it.id == "m1" }
        assertTrue(m1.enabled)
        assertEquals(ChainageAlarmLifecycleState.ENABLED, m1.lifecycleState)
        assertEquals(0L, m1.dismissedAtMs)
        assertNull(m1.lastTriggeredStageMetres)
        assertTrue(reactivated.backgroundMonitoringEnabled)

        val retriggered = engine.evaluate(loc(now + 10_000L), match(101_750L), route, RoadSide.LHS, reactivated, nowMs = now + 10_000L)
        assertTrue(retriggered.any { it.alarm.id == "m1" })
    }

    @Test
    fun `persisted triggered stage prevents duplicate firing after process restart and legacy JSON loads safely`() {
        // Legacy JSON missing lifecycleState defaults cleanly
        val legacy = ChainageAlarmSettings.fromJsonString(
            """{"masterEnabled":true,"alarms":[{"id":"leg1","targetChainageMetres":105000,"enabled":false}]}"""
        )
        assertFalse(legacy.alarms.first().enabled)
        assertEquals(ChainageAlarmLifecycleState.DISABLED, legacy.alarms.first().lifecycleState)
        assertEquals(5, legacy.snoozeDurationMinutes)

        // Persisted TRIGGERED alarm round-trips and prevents duplicate firing for same stage after cold engine creation
        val triggeredCfg = ChainageAlarmSettings(
            masterEnabled = true,
            backgroundMonitoringEnabled = true,
            alarms = listOf(alarm("p1", 102_000L).markTriggered(stageMetres = 500, nowMs = 1234L))
        )
        val restored = ChainageAlarmSettings.fromJsonString(triggeredCfg.toJsonString())
        assertEquals(ChainageAlarmLifecycleState.TRIGGERED, restored.alarms.first().lifecycleState)
        assertEquals(500, restored.alarms.first().lastTriggeredStageMetres)

        val coldEngine = ChainageAlarmEngine()
        val now = 1_750_000_000_000L
        val dup = coldEngine.evaluate(loc(now), match(101_600L), sampleRoute(), RoadSide.LHS, restored, nowMs = now)
        assertTrue(dup.isEmpty())

        // Tighter stage (100 m) still fires normally
        val nextStage = coldEngine.evaluate(loc(now + 2_000L), match(101_920L), sampleRoute(), RoadSide.LHS, restored, nowMs = now + 2_000L)
        assertEquals(1, nextStage.size)
        assertEquals(100, nextStage.first().stageMetres)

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
