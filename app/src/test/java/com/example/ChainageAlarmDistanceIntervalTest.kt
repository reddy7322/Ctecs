package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import com.example.navigation.ChainageAlarmEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ChainageAlarmDistanceIntervalTest {

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )
    }

    private fun route(startM: Long = 160_000L, endM: Long = 180_000L): RouteData {
        val pts = listOf(GeoPoint(29.50, 77.70), GeoPoint(29.60, 77.80))
        return RouteData(
            id = "route_dist_test",
            name = "NH-44 Corridor",
            fileName = "nh44.kmz",
            markers = emptyList(),
            alignments = listOf(RouteAlignment("a1", "Main", pts)),
            bounds = GeoBounds(29.50, 29.60, 77.70, 77.80),
            startChainage = Chainage(startM),
            endChainage = Chainage(endM)
        )
    }

    private fun loc(t: Long, acc: Float = 4f) = LocationState(
        point = GeoPoint(29.55, 77.75),
        accuracy = acc,
        speed = 14f,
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

    @Test
    fun `decreasing chainage triggers milestones anchored to target until target reached`() {
        val engine = ChainageAlarmEngine()
        val rt = route()
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(
                ChainageAlarmItem(
                    id = "rev_168400",
                    targetChainageMetres = 168_400L,
                    sideFilter = ChainageAlarmSideFilter.ANY,
                    directionFilter = ChainageAlarmDirectionFilter.ANY
                )
            )
        )
        val base = 1_750_000_000_000L
        assertTrue(engine.evaluate(loc(base), match(171_000L, side = "RHS", inc = false), rt, RoadSide.RHS, settings, nowMs = base).isEmpty())

        val expected = listOf(170_900L, 170_400L, 169_900L, 169_400L, 168_900L)
        var t = base + 5_000L
        for (m in expected) {
            val evts = engine.evaluate(loc(t), match(m, side = "RHS", inc = false), rt, RoadSide.RHS, settings, nowMs = t)
            assertEquals("Expected decreasing milestone $m", 1, evts.size)
            assertEquals(m, evts.first().milestoneChainageMetres)
            assertFalse(evts.first().isArrival)
            t += 5_000L
        }

        val arrival = engine.evaluate(loc(t), match(168_400L, side = "RHS", inc = false), rt, RoadSide.RHS, settings, nowMs = t)
        assertEquals(1, arrival.size)
        assertTrue(arrival.first().isArrival)
    }

    @Test
    fun `mid interval start and tunnel jump never back fire historical milestones`() {
        val engine = ChainageAlarmEngine()
        val rt = route()
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(
                ChainageAlarmItem(
                    id = "mid_test",
                    targetChainageMetres = 168_400L
                )
            )
        )
        val t0 = 1_750_000_000_000L
        // Start mid-interval at 166+100 — must NOT back-fire 165+900
        assertTrue(engine.evaluate(loc(t0), match(166_100L), rt, RoadSide.LHS, settings, nowMs = t0).isEmpty())

        // Tunnel exit jumps cleanly past 166+400 & 166+900 to 167+420 (> 2s elapsed so valid fix)
        val evts = engine.evaluate(loc(t0 + 15_000L), match(167_420L), rt, RoadSide.LHS, settings, nowMs = t0 + 15_000L)
        assertEquals(1, evts.size)
        assertEquals(167_400L, evts.first().milestoneChainageMetres)
        assertEquals(167_900L, evts.first().nextMilestoneMetres)
    }

    @Test
    fun `custom 750m interval and multiple independent alarms track separate milestone state`() {
        val engine = ChainageAlarmEngine()
        val rt = route()
        val alarmA = ChainageAlarmItem(id = "a", targetChainageMetres = 168_400L)
        val alarmB = ChainageAlarmItem(id = "b", targetChainageMetres = 169_150L)
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
            alertIntervalMetres = 750,
            alarms = listOf(alarmA, alarmB)
        )
        val t0 = 1_750_000_000_000L
        // Initialize at 166+800
        assertTrue(engine.evaluate(loc(t0), match(166_800L), rt, RoadSide.LHS, settings, nowMs = t0).isEmpty())

        // Both alarms hit their 750m grid at 166+900 (168400 - 2*750 = 166900, 169150 - 3*750 = 166900)
        val at166900 = engine.evaluate(loc(t0 + 5_000L), match(166_900L), rt, RoadSide.LHS, settings, nowMs = t0 + 5_000L)
        assertEquals(2, at166900.size)

        // Advance to 168+400 -> alarmA arrives while alarmB emits intermediate milestone (750m left)
        val at168400 = engine.evaluate(loc(t0 + 10_000L), match(168_400L), rt, RoadSide.LHS, settings, nowMs = t0 + 10_000L)
        assertEquals(2, at168400.size)
        assertTrue(at168400.first { it.alarm.id == "a" }.isArrival)
        assertFalse(at168400.first { it.alarm.id == "b" }.isArrival)
    }

    @Test
    fun `legacy time based repeat interval keys migrate safely to 500m default without treating seconds as metres`() {
        val legacyJson = """
            {
              "masterEnabled": true,
              "repeatIntervalSeconds": 30,
              "repeatIntervalMinutes": 2,
              "intervalSeconds": 10,
              "alarms": [
                {
                  "id": "legacy_1",
                  "targetChainageMetres": 168400,
                  "enabled": true
                }
              ]
            }
        """.trimIndent()
        val migrated = ChainageAlarmSettings.fromJsonString(legacyJson)
        assertEquals(500, migrated.effectiveAlertIntervalMetres)
        assertEquals(1, migrated.alarms.size)
        assertEquals("legacy_1", migrated.alarms.first().id)
        assertEquals(168_400L, migrated.alarms.first().targetChainageMetres)
    }

    @Test
    fun `persisted milestone progress prevents re-alerting after restart and global update preserves progress`() {
        val engine = ChainageAlarmEngine()
        val rt = route()
        val alarm = ChainageAlarmItem(
            id = "persist_1",
            targetChainageMetres = 168_400L,
            enabled = true,
            lifecycleState = ChainageAlarmLifecycleState.APPROACHING,
            lastValidChainageMetres = 166_900L,
            lastAlertedMilestoneMetres = 166_900L,
            nextMilestoneMetres = 167_400L
        )
        val settings = ChainageAlarmSettings(
            masterEnabled = true,
            alertIntervalMetres = 500,
            alarms = listOf(alarm)
        )
        val restored = ChainageAlarmSettings.fromJsonString(settings.toJsonString())
        val updatedGlobal = restored.withGlobalSettings(
            alertIntervalMetres = 500,
            voiceEnabled = true,
            soundSource = restored.soundSource,
            soundUri = "",
            soundTitle = "",
            volumePercent = 80,
            vibrateEnabled = true
        )
        assertEquals(166_900L, updatedGlobal.alarms.first().lastAlertedMilestoneMetres)
        assertEquals(167_400L, updatedGlobal.alarms.first().nextMilestoneMetres)

        val t0 = 1_750_000_000_000L
        // Reading right at already-alerted 166+900 after restart produces ZERO duplicate alert
        assertTrue(engine.evaluate(loc(t0), match(166_900L), rt, RoadSide.LHS, updatedGlobal, nowMs = t0).isEmpty())
        // Next milestone 167+400 triggers cleanly once
        val evts = engine.evaluate(loc(t0 + 5_000L), match(167_400L), rt, RoadSide.LHS, updatedGlobal, nowMs = t0 + 5_000L)
        assertEquals(1, evts.size)
        assertEquals(167_400L, evts.first().milestoneChainageMetres)
    }
}
