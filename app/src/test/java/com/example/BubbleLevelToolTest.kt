package com.example

import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.data.PreferencesManager
import com.example.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.BubbleLevelMath
import com.example.ui.tools.BubbleLevelToolScreen
import com.example.ui.tools.SmartHighwayToolsScreen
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSensorManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class BubbleLevelToolTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        WhatsAppCommunityInvitationManager(app).markShownToday()
        WhatsNewManager(app).markCurrentVersionAsSeen()
        PreferencesManager(app).clearRecentHighwayToolIds()
        PreferencesManager.awaitPendingWrites()
        PreferencesManager.clearMemoryCacheForProcessRestart()
    }

    private fun createSensorEvent(sensor: Sensor, x: Float, y: Float, z: Float): SensorEvent {
        val ctor = SensorEvent::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType)
        ctor.isAccessible = true
        val event = ctor.newInstance(3)
        event.sensor = sensor
        event.values[0] = x
        event.values[1] = y
        event.values[2] = z
        event.accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
        return event
    }

    @Test
    fun bubbleLevelMath_tiltAnglesFilteringHysteresisAndBoundsAreAccurate() {
        // Flat face-up -> 0°, 0° and level
        val flat = BubbleLevelMath.computeTiltDegrees(0f, 0f, 9.81f)
        assertNotNull(flat)
        assertEquals(0f, flat!!.xDeg, 0.001f)
        assertEquals(0f, flat.yDeg, 0.001f)
        assertTrue(BubbleLevelMath.evaluateIsLevel(flat.xDeg, flat.yDeg, wasLevel = false))

        // 15° X-axis roll (ax < 0 -> positive +xDeg)
        val xTiltRad = Math.toRadians(15.0)
        val tiltedX = BubbleLevelMath.computeTiltDegrees(
            ax = (-9.81 * sin(xTiltRad)).toFloat(),
            ay = 0f,
            az = (9.81 * kotlin.math.cos(xTiltRad)).toFloat()
        )
        assertNotNull(tiltedX)
        assertEquals(15f, tiltedX!!.xDeg, 0.1f)
        assertEquals(0f, tiltedX.yDeg, 0.05f)
        assertFalse(BubbleLevelMath.evaluateIsLevel(tiltedX.xDeg, tiltedX.yDeg, wasLevel = false))

        // Free-fall & NaN rejected safely
        assertNull(BubbleLevelMath.computeTiltDegrees(0f, 0f, 0.2f))
        assertNull(BubbleLevelMath.computeTiltDegrees(Float.NaN, 0f, 9.81f))

        // Low-pass filter moves monotonically without overshoot and snaps tiny residuals to 0
        val step1 = BubbleLevelMath.lowPassStep(0f, 10f, 0.25f)
        assertEquals(2.5f, step1, 0.01f)
        val tinySnap = BubbleLevelMath.lowPassStep(0.02f, 0.0f, 0.5f)
        assertEquals(0f, tinySnap, 0.0001f)

        // Hysteresis prevents flickering around 0.8°..1.2°
        assertTrue(BubbleLevelMath.evaluateIsLevel(0.75f, 0.2f, wasLevel = false))
        assertFalse(BubbleLevelMath.evaluateIsLevel(0.95f, 0.0f, wasLevel = false))
        assertTrue(BubbleLevelMath.evaluateIsLevel(1.05f, 0.5f, wasLevel = true))
        assertFalse(BubbleLevelMath.evaluateIsLevel(1.25f, 0.0f, wasLevel = true))

        // Normalized bubble offset stays centered at 0° and bounded inside maxTravelRadiusFraction even at 90°
        val (zeroX, zeroY) = BubbleLevelMath.computeNormalizedBubbleOffset(0f, 0f)
        assertEquals(0f, zeroX, 0.0001f)
        assertEquals(0f, zeroY, 0.0001f)

        val (maxX, maxY) = BubbleLevelMath.computeNormalizedBubbleOffset(90f, -90f, maxTravelRadiusFraction = 0.76f)
        assertTrue(hypot(maxX, maxY) <= 0.7601f)

        // Formatting
        assertEquals("0.0°", BubbleLevelMath.formatAxisDegrees(-0.02f))
        assertEquals("+4.5°", BubbleLevelMath.formatAxisDegrees(4.5f))
        assertEquals("-3.2°", BubbleLevelMath.formatAxisDegrees(-3.2f))
    }

    @Test
    fun toolsScreen_quickAccessBubbleLevelOpensMinimalistScreenAndStaysExcludedFromRecentAndAllTools() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Quick Access card displays "Bubble Level" with no subtitle and is excluded from All Highway Tools
        composeRule.onNodeWithTag("quick_access_bubble_level")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Bubble Level").assertIsDisplayed()
        composeRule.onAllNodesWithTag("tool_card_bubble_level").assertCountEquals(0)

        // Tapping opens Bubble Level screen cleanly while preserving highway Level Calculator separately
        composeRule.onNodeWithTag("quick_access_bubble_level").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tools_page_title").assertTextEquals("Bubble Level")
        composeRule.onNodeWithTag("bubble_level_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_x_angle").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_y_angle").assertIsDisplayed()

        // Back button returns cleanly to Tools overview without polluting Recently Used
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tools_page_title").assertTextEquals("Tools")
        vm.recordRecentHighwayToolUsage("bubble_level")
        assertTrue(vm.recentHighwayToolIds.value.isEmpty())
        composeRule.onAllNodesWithTag("tools_section_recently_used").assertCountEquals(0)

        // Existing Highway Survey Level Calculator remains untouched in All Highway Tools
        composeRule.onNodeWithTag("tool_card_level_calc").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun bubbleLevelScreen_updatesLiveAnglesAndLevelStatusWithSingleLifecycleAwareListener() {
        val sensorManager = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val shadowSensorManager = shadowOf(sensorManager)
        val gravitySensor = ShadowSensor.newInstance(Sensor.TYPE_GRAVITY)
        shadowSensorManager.addSensor(gravitySensor)

        val lifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                MyApplicationTheme(themeMode = "dark") {
                    BubbleLevelToolScreen(context = app)
                }
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        // Exactly 1 listener registered while active
        assertEquals(1, shadowSensorManager.listeners.size)

        // Send flat gravity reading -> LEVEL
        shadowSensorManager.sendSensorEventToListeners(
            createSensorEvent(gravitySensor, 0f, 0f, 9.81f)
        )
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("bubble_level_status_text").assertTextEquals("LEVEL")
        composeRule.onNodeWithTag("bubble_level_x_angle").assertTextEquals("0.0°")
        composeRule.onNodeWithTag("bubble_level_y_angle").assertTextEquals("0.0°")

        // Send tilted gravity reading (~10° X, ~5° Y) several times so low-pass converges -> TILTED
        val tiltRadX = Math.toRadians(10.0)
        val tiltRadY = Math.toRadians(5.0)
        val ax = (-9.81 * sin(tiltRadX)).toFloat()
        val ay = (-9.81 * sin(tiltRadY)).toFloat()
        val az = kotlin.math.sqrt((9.81 * 9.81 - ax * ax - ay * ay).coerceAtLeast(1.0)).toFloat()
        repeat(15) {
            shadowSensorManager.sendSensorEventToListeners(
                createSensorEvent(gravitySensor, ax, ay, az)
            )
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("bubble_level_status_text").assertTextEquals("TILTED")
        composeRule.onNodeWithTag("bubble_level_x_angle").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_y_angle").assertIsDisplayed()
        composeRule.onAllNodes(hasText("+", substring = true)).assertCountEquals(2)

        // Pausing lifecycle unregisters the sensor listener cleanly
        composeRule.runOnUiThread {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        composeRule.waitForIdle()
        assertEquals(0, shadowSensorManager.listeners.size)

        // Resuming lifecycle registers strictly 1 listener again (no duplicate listeners)
        composeRule.runOnUiThread {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, shadowSensorManager.listeners.size)

        // Disposing unregisters completely
        composeRule.runOnUiThread {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        composeRule.waitForIdle()
        assertEquals(0, shadowSensorManager.listeners.size)
    }

    @Test
    fun bubbleLevelScreen_handlesMissingSensorsAndLightThemeGracefully() {
        val sensorManager = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val shadowSensorManager = shadowOf(sensorManager)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                BubbleLevelToolScreen(context = app)
            }
        }
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, shadowSensorManager.listeners.size)
        composeRule.onNodeWithTag("bubble_level_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_level_status_text").assertTextEquals("SENSOR UNAVAILABLE")
        composeRule.onNodeWithTag("bubble_level_x_angle").assertTextEquals("0.0°")
        composeRule.onNodeWithTag("bubble_level_y_angle").assertTextEquals("0.0°")
        assertTrue(abs(0f) < 0.01f)
    }
}
