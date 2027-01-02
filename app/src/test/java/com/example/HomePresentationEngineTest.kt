package com.example

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.sp
import com.example.model.GeoPoint
import com.example.ui.home.AuthoritativeChainageMeasurement
import com.example.ui.home.ContinuousAngularState
import com.example.ui.home.ContinuousChainagePresentationEngine
import com.example.ui.home.ContinuousDigitDrumMath
import com.example.ui.home.ContinuousGeoMotionState
import com.example.ui.home.CriticallyDampedDoubleState
import com.example.ui.home.HomeMotionProfile
import com.example.ui.home.SmoothChainageDisplay
import com.example.ui.home.SmoothDistanceReadout
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class HomePresentationEngineTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun criticallyDampedSpring_isFrameRateIndependent_andNeverOvershoots() {
        val ratesHz = listOf(60, 90, 120, 144)
        val positionsAfterHalfSecond = ratesHz.map { hz ->
            val spring = CriticallyDampedDoubleState(initialValue = 167_924.0, omega = 8.4)
            spring.setTarget(167_934.0)
            val dt = 1.0 / hz
            var prev = spring.value
            repeat(hz / 2) {
                spring.step(dt)
                assertTrue("Must remain monotonic ascending without overshoot at ${hz}Hz", spring.value >= prev - 1e-6)
                assertTrue("Must never exceed target 167934 at ${hz}Hz", spring.value <= 167_934.0 + 1e-6)
                prev = spring.value
            }
            spring.value
        }
        val baseline = positionsAfterHalfSecond.first()
        positionsAfterHalfSecond.forEach { sample ->
            assertEquals("Response at 0.5s must match across 60/90/120/144 Hz", baseline, sample, 0.05)
        }
    }

    @Test
    fun criticallyDampedSpring_retargetingMidFlightPreservesPositionAndVelocity() {
        val spring = CriticallyDampedDoubleState(initialValue = 100.0, omega = 8.0)
        spring.setTarget(120.0)
        repeat(10) { spring.step(1.0 / 60.0) }

        val valueBeforeRetarget = spring.value
        val velBeforeRetarget = spring.velocity
        assertTrue(valueBeforeRetarget > 102.0 && valueBeforeRetarget < 120.0)
        assertTrue(velBeforeRetarget > 0.0)

        // New GPS update arrives mid-flight — must NOT reset value or velocity.
        spring.setTarget(140.0)
        assertEquals(valueBeforeRetarget, spring.value, 0.0)
        assertEquals(velBeforeRetarget, spring.velocity, 0.0)

        spring.step(1.0 / 60.0)
        assertTrue("Must continue forward seamlessly after retarget", spring.value > valueBeforeRetarget)
    }

    @Test
    fun digitDrumMath_isolatesUnchangedDigits_andCarriesSmoothlyAtKmBoundary() {
        // 167+924.6: only place 0 (ones metre) rotates; 1,6,7,9,2 remain locked.
        assertEquals(4.0 + ContinuousDigitDrumMath.smoothCarryCurve(0.6), ContinuousDigitDrumMath.wheelPositionForPlace(167_924.6, 0), 0.001)
        assertEquals(2.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_924.6, 1), 0.001)
        assertEquals(9.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_924.6, 2), 0.001)
        assertEquals(7.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_924.6, 3), 0.001)
        assertEquals(6.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_924.6, 4), 0.001)
        assertEquals(1.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_924.6, 5), 0.001)

        // 167+999.7: simultaneous carry wave on places 0, 1, 2, 3 while 1 and 6 stay locked!
        val expectedCarry = ContinuousDigitDrumMath.smoothCarryCurve(0.7)
        assertEquals(ContinuousDigitDrumMath.normalizeWheel(9.0 + expectedCarry), ContinuousDigitDrumMath.wheelPositionForPlace(167_999.7, 0), 0.001)
        assertEquals(ContinuousDigitDrumMath.normalizeWheel(9.0 + expectedCarry), ContinuousDigitDrumMath.wheelPositionForPlace(167_999.7, 1), 0.001)
        assertEquals(ContinuousDigitDrumMath.normalizeWheel(9.0 + expectedCarry), ContinuousDigitDrumMath.wheelPositionForPlace(167_999.7, 2), 0.001)
        assertEquals(ContinuousDigitDrumMath.normalizeWheel(7.0 + expectedCarry), ContinuousDigitDrumMath.wheelPositionForPlace(167_999.7, 3), 0.001)
        assertEquals(6.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_999.7, 4), 0.001)
        assertEquals(1.0, ContinuousDigitDrumMath.wheelPositionForPlace(167_999.7, 5), 0.001)

        assertEquals("168+000", ContinuousDigitDrumMath.formatMetresAsChainage(168_000.0))
        assertEquals("167+924", ContinuousDigitDrumMath.formatMetresAsChainage(167_924.0))
    }

    @Test
    fun recordedGpsPlayback_handlesFrequentIrregularStaleStationaryAndReverseMovement() {
        val engine = ContinuousChainagePresentationEngine()
        var nowMs = 10_000L

        // Initial lock at 167+995 moving 10 m/s forward.
        engine.onMeasurement(
            AuthoritativeChainageMeasurement(
                metres = 167_995.0,
                speedMps = 10f,
                timestampMs = nowMs,
                accuracyMetres = 5f,
                isGpsStaleOrUnavailable = false
            )
        )
        assertEquals(167_995.0, engine.authoritativeMetres!!, 0.001)

        // Advance 0.5 s smoothly at 60 Hz between fixes: presentation glides forward while authoritative stays 167995.0.
        repeat(30) {
            nowMs += 16L
            engine.step(dtSeconds = 1.0 / 60.0, nowMs = nowMs, animationsEnabled = true)
        }
        assertEquals(167_995.0, engine.authoritativeMetres!!, 0.001)
        assertTrue("Display should smoothly advance between fixes", engine.displayMetres!! > 167_997.0)
        assertTrue("Presentation extrapolation flag must be active", engine.isExtrapolating)

        // Irregular next GPS fix arrives across the km boundary (168+001).
        val midDisplay = engine.displayMetres!!
        engine.onMeasurement(
            AuthoritativeChainageMeasurement(
                metres = 168_001.0,
                speedMps = 10f,
                timestampMs = nowMs,
                accuracyMetres = 5f,
                isGpsStaleOrUnavailable = false
            )
        )
        assertEquals("New fix must never jump/restart display", midDisplay, engine.displayMetres!!, 0.001)
        assertEquals(168_001.0, engine.authoritativeMetres!!, 0.001)

        // Stale GPS must immediately stop extrapolation and return to authoritative reading.
        engine.onMeasurement(
            AuthoritativeChainageMeasurement(
                metres = 168_001.0,
                speedMps = 10f,
                timestampMs = nowMs,
                accuracyMetres = 5f,
                isGpsStaleOrUnavailable = true
            )
        )
        engine.step(dtSeconds = 1.0 / 60.0, nowMs = nowMs + 1000L, animationsEnabled = true)
        assertFalse("Extrapolation must stop when GPS is stale", engine.isExtrapolating)

        // Genuine reverse movement (168+001 -> 167+992).
        engine.onMeasurement(
            AuthoritativeChainageMeasurement(
                metres = 167_992.0,
                speedMps = 4f,
                timestampMs = nowMs + 1500L,
                accuracyMetres = 5f,
                isGpsStaleOrUnavailable = false,
                isExplicitReverse = true
            )
        )
        assertTrue(engine.isReverseMovement)
        repeat(60) {
            engine.step(dtSeconds = 1.0 / 60.0, nowMs = nowMs + 1500L, animationsEnabled = true)
        }
        assertTrue("Display should glide smoothly backward in reverse", engine.displayMetres!! < 167_996.0)
    }

    @Test
    fun continuousAngularState_crossesNorthBoundaryShortestPath() {
        val heading = ContinuousAngularState(initialAngleDeg = 0f, omega = 8.0)
        heading.updateTargetDegrees(359f, shouldAnimate = true)
        assertEquals(359f, heading.angleDeg, 0.001f)

        heading.updateTargetDegrees(1f, shouldAnimate = true)
        repeat(15) { heading.step(1.0 / 60.0) }
        assertTrue("359 -> 1 must advance forward through 360/361", heading.angleDeg > 359.5f && heading.angleDeg <= 361.05f)

        heading.updateTargetDegrees(358f, shouldAnimate = true)
        repeat(15) { heading.step(1.0 / 60.0) }
        assertTrue("1 -> 358 must rotate backward smoothly", heading.angleDeg < 360.5f && heading.angleDeg >= 357.95f)
    }

    @Test
    fun continuousGeoMotionState_holdsStationaryAndPoorAccuracySafely() {
        val motion = ContinuousGeoMotionState(initialRouteId = "route_1", positionOmega = 6.0, stationaryDeadbandMetres = 1.5)
        val base = GeoPoint(28.600000, 77.200000)
        motion.updateTarget(base, isStationary = false, shouldAnimate = true)

        // Sub-1.5 m jitter while stationary must be ignored.
        val tinyJitter = GeoPoint(28.600005, 77.200005)
        motion.updateTarget(tinyJitter, isStationary = true, shouldAnimate = true)
        assertEquals(base.latitude, motion.resolveDrawGeo(base)!!.latitude, 1e-6)

        // Poor-accuracy safety hold suppresses noisy < 12 m jump.
        val noisyJump = GeoPoint(28.600060, 77.200060)
        motion.updateTarget(noisyJump, isStationary = false, shouldAnimate = true, isPoorAccuracySafetyHold = true)
        repeat(20) { motion.step(1.0 / 60.0) }
        assertTrue("Safety hold must keep position calm", abs(motion.resolveDrawGeo(base)!!.latitude - base.latitude) < 1e-5)

        // Route switch resets anchor cleanly.
        motion.resetIfRouteChanged("route_2")
        val newRoutePoint = GeoPoint(19.0760, 72.8777)
        motion.updateTarget(newRoutePoint, isStationary = false, shouldAnimate = true)
        assertEquals(newRoutePoint.latitude, motion.resolveDrawGeo(newRoutePoint)!!.latitude, 1e-5)
    }

    @Test
    fun homeMotionProfile_respectsReducedMotionAndLifecycle() {
        assertTrue(HomeMotionProfile(true, true, true, systemReducedMotion = false, displayRefreshRateHz = 120f).shouldAnimate)
        assertTrue(HomeMotionProfile(true, true, true, systemReducedMotion = false, displayRefreshRateHz = 120f).isHighRefreshDisplay)
        assertFalse(HomeMotionProfile(true, true, true, systemReducedMotion = true, displayRefreshRateHz = 120f).shouldAnimate)
        assertFalse(HomeMotionProfile(false, true, true, systemReducedMotion = false, displayRefreshRateHz = 60f).shouldAnimate)
        assertFalse(HomeMotionProfile(true, false, true, systemReducedMotion = false, displayRefreshRateHz = 60f).shouldAnimate)
    }

    @Test
    fun smoothChainageDisplayAndDistance_renderAcrossAllThemes() {
        var continuousVal by mutableDoubleStateOf(167_999.4)
        var distanceVal by mutableLongStateOf(428L)
        var theme by mutableStateOf("pencil_art_dark")

        composeRule.setContent {
            MyApplicationTheme(themeMode = theme) {
                val state = remember { derivedStateOf<Double?> { continuousVal } }
                SmoothChainageDisplay(
                    chainageText = "167+999",
                    mainTextColor = CtecsTheme.colors.textPrimary,
                    digitFontSize = 48.sp,
                    animationsEnabled = true,
                    continuousMetresState = state
                )
                SmoothDistanceReadout(
                    distanceMetres = distanceVal,
                    fallbackLabel = "428 m",
                    isReliable = true,
                    textColor = Color.White,
                    animationsEnabled = false
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_chainage_digits_row").assertIsDisplayed()
        composeRule.onNodeWithText("428 m").assertIsDisplayed()

        listOf("light", "dark", "pencil_art").forEach { nextTheme ->
            composeRule.runOnIdle {
                theme = nextTheme
                continuousVal = 168_000.2
                distanceVal = 399L
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("home_chainage_digits_row").assertIsDisplayed()
            composeRule.onNodeWithText("399 m").assertIsDisplayed()
        }
    }
}
