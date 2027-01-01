package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.sp
import com.example.location.LocationStatus
import com.example.ui.home.ChainageAnimationController
import com.example.ui.home.CompassAnimationController
import com.example.ui.home.HomeGpsVisualState
import com.example.ui.home.SmoothChainageDisplay
import com.example.ui.home.SmoothSpeedReadout
import com.example.ui.home.SpeedAnimationController
import com.example.ui.home.resolveHomeGpsVisualState
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class HomeAnimationRepairTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chainageController_suppressesMicroBackwardJitter_andHonorsGenuineReverse() {
        val controller = ChainageAnimationController()

        val initial = controller.reconcileAuthoritativeMetres(
            authoritativeMetres = 167_924.0,
            timestampMs = 1_000L,
            isGpsStaleOrUnavailable = false
        )
        assertEquals(167_924.0, initial!!, 0.001)

        // Sub-1.5 m backward GPS jitter should be visually suppressed while moving forward.
        val jitter = controller.reconcileAuthoritativeMetres(
            authoritativeMetres = 167_922.8,
            timestampMs = 1_500L,
            isGpsStaleOrUnavailable = false
        )
        assertEquals(167_924.0, jitter!!, 0.001)

        // Genuine reverse movement (>= 2.0 m) must be honored immediately.
        val genuineReverse = controller.reconcileAuthoritativeMetres(
            authoritativeMetres = 167_920.5,
            timestampMs = 2_000L,
            isGpsStaleOrUnavailable = false
        )
        assertEquals(167_920.5, genuineReverse!!, 0.001)

        // Explicit reverse flag also honors small backward deltas.
        val explicitReverse = controller.reconcileAuthoritativeMetres(
            authoritativeMetres = 167_919.8,
            timestampMs = 2_500L,
            isGpsStaleOrUnavailable = false,
            isExplicitReverse = true
        )
        assertEquals(167_919.8, explicitReverse!!, 0.001)

        // Null / non-finite input clears cleanly without crashing.
        assertNull(
            controller.reconcileAuthoritativeMetres(
                authoritativeMetres = Double.NaN,
                timestampMs = 3_000L,
                isGpsStaleOrUnavailable = false
            )
        )
    }

    @Test
    fun chainageController_stopsExtrapolationWhenStale_andClampsLeadTo18Metres() {
        val controller = ChainageAnimationController()
        controller.reconcileAuthoritativeMetres(
            authoritativeMetres = 167_924.0,
            timestampMs = 10_000L,
            isGpsStaleOrUnavailable = false
        )

        // Fresh high-speed fix extrapolates smoothly but caps at 18 m ahead.
        val cappedLead = controller.computeBoundedDisplayMetres(
            validatedMetres = 167_924.0,
            speedMps = 30.0f,
            nowMs = 12_000L, // 2.0 s * 30 m/s = 60 m -> clamped to 18 m
            isGpsStale = false
        )
        assertEquals(167_942.0, cappedLead, 0.001)

        // Fix older than MAX_EXTRAPOLATION_AGE_MS (2500 ms) stops extrapolation completely.
        val expired = controller.computeBoundedDisplayMetres(
            validatedMetres = 167_924.0,
            speedMps = 20.0f,
            nowMs = 12_501L,
            isGpsStale = false
        )
        assertEquals(167_924.0, expired, 0.001)

        // Stale flag stops extrapolation immediately even when fix age is small.
        val stale = controller.computeBoundedDisplayMetres(
            validatedMetres = 167_924.0,
            speedMps = 20.0f,
            nowMs = 10_500L,
            isGpsStale = true
        )
        assertEquals(167_924.0, stale, 0.001)
    }

    @Test
    fun speedController_suppressesJitter_snapsStationary_andClampsSpikes() {
        val controller = SpeedAnimationController()

        assertEquals(0f, controller.filterForDisplay(0.8f), 0.001f)
        assertEquals(60.0f, controller.filterForDisplay(60.0f), 0.001f)

        // Sub-0.6 km/h jitter holds steady.
        assertEquals(60.0f, controller.filterForDisplay(60.4f), 0.001f)
        assertEquals(60.0f, controller.filterForDisplay(59.6f), 0.001f)

        // Real jump > 40 km/h clamps delta to +40 km/h.
        assertEquals(100.0f, controller.filterForDisplay(135.0f), 0.001f)

        // Dropping below stationary threshold snaps back cleanly to zero.
        assertEquals(0f, controller.filterForDisplay(0.4f), 0.001f)
    }

    @Test
    fun compassController_unwrapsShortestPath_appliesDeadband_andHoldsWhenStationary() {
        val controller = CompassAnimationController()

        assertEquals(359f, controller.updateBearing(359f, isMovingForBearing = true)!!, 0.001f)
        // Small jitter below 1.2° deadband holds previous bearing.
        assertEquals(359f, controller.updateBearing(359.8f, isMovingForBearing = true)!!, 0.001f)
        // Stationary ignores incoming bearing noise.
        assertEquals(359f, controller.updateBearing(45f, isMovingForBearing = false)!!, 0.001f)
        // 360° normalizes to 0° (only 1.0° from 359°), so deadband keeps 359° steady.
        assertEquals(359f, controller.updateBearing(360f, isMovingForBearing = true)!!, 0.001f)
        // Moving across north beyond the 1.2° deadband updates cleanly.
        assertEquals(1.5f, controller.updateBearing(1.5f, isMovingForBearing = true)!!, 0.001f)

        val rotationController = CompassAnimationController()
        assertEquals(359f, rotationController.unwrapRotation(359f), 0.001f)
        assertEquals(360f, rotationController.unwrapRotation(0f), 0.001f)
        assertEquals(358f, rotationController.unwrapRotation(358f), 0.001f)
    }

    @Test
    fun gpsVisualState_resolvesAllStatesCalmly() {
        assertEquals(
            HomeGpsVisualState.ACQUIRING,
            resolveHomeGpsVisualState(hasFix = false, accuracyMetres = Float.NaN, isStaleOrUnavailable = false)
        )
        assertEquals(
            HomeGpsVisualState.AVAILABLE,
            resolveHomeGpsVisualState(hasFix = true, accuracyMetres = 6f, isStaleOrUnavailable = false, status = LocationStatus.READY)
        )
        assertEquals(
            HomeGpsVisualState.WEAK,
            resolveHomeGpsVisualState(hasFix = true, accuracyMetres = 32f, isStaleOrUnavailable = false, status = LocationStatus.READY)
        )
        assertEquals(
            HomeGpsVisualState.WEAK,
            resolveHomeGpsVisualState(hasFix = true, accuracyMetres = 8f, isStaleOrUnavailable = true, status = LocationStatus.STALE)
        )
        assertEquals(
            HomeGpsVisualState.UNAVAILABLE,
            resolveHomeGpsVisualState(hasFix = false, accuracyMetres = Float.NaN, isStaleOrUnavailable = false, status = LocationStatus.DISABLED)
        )
    }

    @Test
    fun smoothChainageDisplay_updatesContinuouslyAcrossThemes_andExposesMergedText() {
        var chainage by mutableStateOf("167+924")
        var themeMode by mutableStateOf("light")

        composeRule.setContent {
            MyApplicationTheme(themeMode = themeMode) {
                SmoothChainageDisplay(
                    chainageText = chainage,
                    mainTextColor = CtecsTheme.colors.textPrimary,
                    digitFontSize = 48.sp,
                    animationsEnabled = true,
                    valueTestTag = "next_km_stone_value",
                    separatorTestTagPrefix = "test_plus",
                    exposeMergedText = true
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("next_km_stone_value").assertIsDisplayed().assertTextEquals("167+924")
        composeRule.onNodeWithTag("test_plus_3", useUnmergedTree = true).assertExists()

        val sequence = listOf(
            "167+968" to "dark",
            "168+014" to "pencil_art",
            "168+014" to "pencil_art_dark"
        )
        sequence.forEach { (nextChainage, nextTheme) ->
            composeRule.runOnIdle {
                chainage = nextChainage
                themeMode = nextTheme
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("next_km_stone_value").assertIsDisplayed().assertTextEquals(nextChainage)
            composeRule.onNodeWithTag("test_plus_3", useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun smoothSpeedReadout_stabilizesStationaryAndMovingValues() {
        var speed by mutableFloatStateOf(0.5f)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                SmoothSpeedReadout(
                    speedKmh = speed,
                    mainTextColor = Color.Black,
                    animationsEnabled = false
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("0").assertIsDisplayed()

        composeRule.runOnIdle { speed = 64.2f }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("64").assertIsDisplayed()

        // Sub-0.6 km/h jitter stays visually locked at 64.
        composeRule.runOnIdle { speed = 64.6f }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("64").assertIsDisplayed()
    }
}
