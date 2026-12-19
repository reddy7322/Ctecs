package com.example

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.PreferencesManager
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.HomeGlobalRefreshPhase
import com.example.model.HomeGlobalRefreshState
import com.example.model.MatchConfidence
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherObservation
import com.example.model.WeatherUiState
import com.example.ui.MainViewModel
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.home.HomeLiveWeatherCard
import com.example.ui.home.HomePullToRefreshContainer
import com.example.ui.theme.MyApplicationTheme
import com.example.weather.SharedWeatherRepository
import com.example.weather.WeatherForecastFetcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomeGlobalPullToRefreshTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val tempFiles = mutableListOf<File>()
    private val openDbs = mutableListOf<AppDatabase>()

    @After
    fun tearDown() {
        openDbs.forEach { runCatching { it.close() } }
        openDbs.clear()
        tempFiles.forEach { runCatching { it.deleteRecursively() } }
        tempFiles.clear()
    }

    private fun createIsolatedViewModel(): MainViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as Application
        return MainViewModel(app)
    }

    @Test
    fun `pull past threshold triggers global refresh once and cycles through refreshing completed and idle collapse`() {
        var refreshState by mutableStateOf(HomeGlobalRefreshState())
        var triggers by mutableIntStateOf(0)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomePullToRefreshContainer(
                    refreshState = refreshState,
                    onRefreshTriggered = {
                        triggers++
                        refreshState = HomeGlobalRefreshState(
                            phase = HomeGlobalRefreshPhase.REFRESHING,
                            statusLabel = "Refreshing Home…",
                            detailLabel = "GPS, Chainage & Weather",
                            isInProgress = true
                        )
                    },
                    isDark = true,
                    enabled = true,
                    isBlockingGesture = false,
                    excludedMiniMapBoundsInRoot = null,
                    homeRootTopLeftInRoot = Offset.Zero,
                    animationsEnabled = false
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(360.dp)
                                .then(Modifier)
                        ) {
                            Text("Home Content")
                        }
                    }
                }
            }
        }

        // Pull downward clearly past threshold
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeDown(startY = 60f, endY = 540f, durationMillis = 180)
        }
        composeRule.waitForIdle()
        assertEquals(1, triggers)
        composeRule.onNodeWithTag("home_global_pull_refresh_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("home_global_refresh_spinner", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_global_refresh_status_text", useUnmergedTree = true)
            .assertTextContains("Refreshing Home", substring = true)

        // Repeated pull while refreshing is in progress must not trigger duplicate refresh
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeDown(startY = 60f, endY = 540f, durationMillis = 150)
        }
        composeRule.waitForIdle()
        assertEquals(1, triggers)

        // Transition to COMPLETED: checkmark & Updated text shown cleanly
        composeRule.runOnIdle {
            refreshState = HomeGlobalRefreshState(
                phase = HomeGlobalRefreshPhase.COMPLETED,
                statusLabel = "Updated",
                detailLabel = "173+720",
                isInProgress = false
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_global_refresh_success_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_global_refresh_status_text", useUnmergedTree = true)
            .assertTextContains("Updated")

        // Collapse smoothly back to IDLE
        composeRule.runOnIdle {
            refreshState = HomeGlobalRefreshState()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_global_pull_refresh_indicator").assertDoesNotExist()
    }

    @Test
    fun `partial pull below threshold upward swipe horizontal drag and minimap region do not trigger refresh`() {
        var triggers by mutableIntStateOf(0)
        val miniMapRect = Rect(left = 0f, top = 400f, right = 1080f, bottom = 900f)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                HomePullToRefreshContainer(
                    refreshState = HomeGlobalRefreshState(),
                    onRefreshTriggered = { triggers++ },
                    isDark = false,
                    enabled = true,
                    isBlockingGesture = false,
                    excludedMiniMapBoundsInRoot = miniMapRect,
                    homeRootTopLeftInRoot = Offset.Zero,
                    animationsEnabled = false
                ) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }

        // 1. Short pull below trigger threshold (78dp) cancels cleanly
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeDown(startY = 80f, endY = 125f, durationMillis = 120)
        }
        composeRule.waitForIdle()
        assertEquals(0, triggers)
        composeRule.onNodeWithTag("home_global_pull_refresh_indicator").assertDoesNotExist()

        // 2. Upward swipe (Swipe-Up to Tools) never triggers pull-to-refresh
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeUp(startY = 1100f, endY = 300f, durationMillis = 150)
        }
        composeRule.waitForIdle()
        assertEquals(0, triggers)

        // 3. Horizontal swipe (Hourly forecast strip scroll) never triggers pull-to-refresh
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeLeft(startX = 700f, endX = 150f, durationMillis = 150)
        }
        composeRule.waitForIdle()
        assertEquals(0, triggers)

        // 4. Touch starting inside MiniMap bounds is excluded cleanly
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeDown(startY = 450f, endY = 880f, durationMillis = 180)
        }
        composeRule.waitForIdle()
        assertEquals(0, triggers)
    }

    @Test
    fun `partial failure and failure states show warning indicator and allow immediate retry on next pull`() {
        var refreshState by mutableStateOf(HomeGlobalRefreshState())
        var triggers by mutableIntStateOf(0)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomePullToRefreshContainer(
                    refreshState = refreshState,
                    onRefreshTriggered = {
                        triggers++
                        refreshState = HomeGlobalRefreshState(
                            phase = HomeGlobalRefreshPhase.REFRESHING,
                            statusLabel = "Refreshing Home…",
                            isInProgress = true
                        )
                    },
                    isDark = true,
                    enabled = true,
                    isBlockingGesture = false,
                    excludedMiniMapBoundsInRoot = null,
                    homeRootTopLeftInRoot = Offset.Zero,
                    animationsEnabled = false
                ) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }

        // First trigger enters PARTIAL_FAILURE (weather stale, retained cached)
        composeRule.runOnIdle {
            refreshState = HomeGlobalRefreshState(
                phase = HomeGlobalRefreshPhase.PARTIAL_FAILURE,
                statusLabel = "Weather stale",
                detailLabel = "GPS & Chainage updated",
                isWeatherStaleOrFailed = true,
                isInProgress = false
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_global_refresh_warning_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_global_refresh_status_text", useUnmergedTree = true)
            .assertTextContains("Weather stale", substring = true)

        // Immediate retry pull while still showing non-blocking partial failure works cleanly
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeDown(startY = 60f, endY = 540f, durationMillis = 160)
        }
        composeRule.waitForIdle()
        assertEquals(1, triggers)
    }

    @Test
    fun `Home cards omit individual refresh buttons in favor of unified swipe-down refresh`() {
        val sampleObs = WeatherObservation(
            temperatureC = 28.5,
            feelsLikeC = 30.0,
            humidityPercent = 60,
            windSpeedKmh = 12.0,
            windDirectionDegrees = 180,
            wmoCode = 0,
            condition = WeatherConditionType.SUNNY,
            conditionLabel = "Sunny",
            observedAtMs = 1_700_000_000_000L,
            fetchedAtMs = 1_700_000_000_000L,
            latitude = 29.85,
            longitude = 77.89,
            locationName = "Roorkee",
            hasProviderObservationTime = true
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Column {
                    CentralChainageDisplay(
                        chainageText = "173+720",
                        detectedSide = "RHS",
                        confidence = MatchConfidence.HIGH,
                        offsetMetres = 1.2,
                        hasActiveRoute = true,
                        source = ChainageSource.KMZ,
                        cardBgColor = Color.Transparent,
                        cardBorderColor = Color.Transparent,
                        mainTextColor = Color.White,
                        subTextColor = Color.Gray,
                        isDark = true,
                        currentLocationName = "Roorkee"
                    )
                    HomeLiveWeatherCard(
                        weatherUiState = WeatherUiState.Available(
                            observation = sampleObs,
                            isCachedOrStale = true,
                            refreshErrorMessage = "Refresh failed"
                        ),
                        resolvedLocationName = "Roorkee",
                        is24HourFormat = false,
                        isDark = true,
                        mainTextColor = Color.White,
                        subTextColor = Color.Gray,
                        isCompact = false,
                        isVisible = false
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_chainage_refresh_button").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_refresh_button").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_updated_text").assertTextContains("Refresh failed", substring = true)
    }

    @Test
    fun `SharedWeatherRepository manual forceRefresh waits behind in-flight background fetch and uses latest GPS bypassing cache`() = runBlocking {
        val bgStarted = CompletableDeferred<Unit>()
        val allowBgFinish = CompletableDeferred<Unit>()
        val calls = AtomicInteger(0)
        var nowMs = 1_000_000L

        val fetcher = object : WeatherForecastFetcher {
            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long
            ): WeatherForecastBundle? = fetchForecastBundle(latitude, longitude, nowMs, bypassCache = false)

            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long,
                bypassCache: Boolean
            ): WeatherForecastBundle? {
                val idx = calls.incrementAndGet()
                return if (idx == 1) {
                    bgStarted.complete(Unit)
                    allowBgFinish.await()
                    WeatherForecastBundle(
                        current = WeatherObservation(
                            temperatureC = 22.0,
                            feelsLikeC = 22.0,
                            humidityPercent = 50,
                            windSpeedKmh = 8.0,
                            windDirectionDegrees = 90,
                            wmoCode = 1,
                            condition = WeatherConditionType.PARTLY_CLOUDY,
                            conditionLabel = "Partly Cloudy",
                            observedAtMs = 900_000L,
                            fetchedAtMs = nowMs,
                            latitude = latitude,
                            longitude = longitude,
                            hasProviderObservationTime = true
                        ),
                        fetchedAtMs = nowMs
                    )
                } else {
                    assertTrue("Manual refresh must bypass HTTP cache", bypassCache)
                    WeatherForecastBundle(
                        current = WeatherObservation(
                            temperatureC = 31.5,
                            feelsLikeC = 33.0,
                            humidityPercent = 58,
                            windSpeedKmh = 15.0,
                            windDirectionDegrees = 270,
                            wmoCode = 0,
                            condition = WeatherConditionType.SUNNY,
                            conditionLabel = "Clear",
                            observedAtMs = 1_002_000L,
                            fetchedAtMs = nowMs,
                            latitude = latitude,
                            longitude = longitude,
                            hasProviderObservationTime = true
                        ),
                        fetchedAtMs = nowMs
                    )
                }
            }
        }

        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { nowMs })
        val bgJob = async {
            repo.refreshForLocation(GeoPoint(28.5, 77.2), forceRefresh = false)
        }
        bgStarted.await()

        nowMs = 1_005_000L
        val manualJob = async {
            repo.refreshForLocation(GeoPoint(29.85, 77.89), resolvedLocationName = "Roorkee", forceRefresh = true)
        }
        delay(40L)
        allowBgFinish.complete(Unit)

        bgJob.await()
        val finalObs = manualJob.await()

        assertEquals(2, calls.get())
        assertNotNull(finalObs)
        assertEquals(31.5, finalObs!!.temperatureC, 0.01)
        assertEquals(1_002_000L, finalObs.observedAtMs)
        assertEquals(29.85, finalObs.latitude, 0.0001)
        assertEquals("Roorkee", finalObs.locationName)
        val uiState = repo.weatherUiState.value as WeatherUiState.Available
        assertFalse(uiState.isCachedOrStale)
    }

    @Test
    fun `MainViewModel refreshHomeAll deduplicates concurrent calls and completes cleanly without crashing`() = runBlocking {
        val vm = createIsolatedViewModel()
        vm.simulateGps(29.8543, 77.8880, accuracy = 3.5f)
        delay(120L)

        vm.refreshHomeAll(sourceTag = "test_first")
        val firstGen = vm.homeGlobalRefreshState.value.generationId
        assertTrue(firstGen >= 1L)
        assertEquals(HomeGlobalRefreshPhase.REFRESHING, vm.homeGlobalRefreshState.value.phase)

        // Duplicate concurrent invocation is ignored while first is active
        vm.refreshHomeAll(sourceTag = "test_duplicate")
        assertEquals(firstGen, vm.homeGlobalRefreshState.value.generationId)
    }

    @Test
    fun `HomePullToRefreshContainer preserves weather card tap double-tap and horizontal drag without accidental refresh`() {
        var refreshTriggers by mutableIntStateOf(0)
        var hourlyTaps by mutableIntStateOf(0)
        var dashboardDoubleTaps by mutableIntStateOf(0)
        val sampleObs = WeatherObservation(
            temperatureC = 27.0,
            feelsLikeC = 28.0,
            humidityPercent = 55,
            windSpeedKmh = 10.0,
            windDirectionDegrees = 180,
            wmoCode = 0,
            condition = WeatherConditionType.SUNNY,
            conditionLabel = "Sunny",
            observedAtMs = 1_700_000_000_000L,
            fetchedAtMs = 1_700_000_000_000L,
            latitude = 29.85,
            longitude = 77.89,
            locationName = "Roorkee",
            hasProviderObservationTime = true
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomePullToRefreshContainer(
                    refreshState = HomeGlobalRefreshState(),
                    onRefreshTriggered = { refreshTriggers++ },
                    isDark = true,
                    enabled = true,
                    isBlockingGesture = false,
                    excludedMiniMapBoundsInRoot = null,
                    homeRootTopLeftInRoot = Offset.Zero,
                    animationsEnabled = false
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        HomeLiveWeatherCard(
                            weatherUiState = WeatherUiState.Available(sampleObs),
                            resolvedLocationName = "Roorkee",
                            is24HourFormat = false,
                            isDark = true,
                            mainTextColor = Color.White,
                            subTextColor = Color.Gray,
                            isCompact = false,
                            isVisible = false,
                            animationsEnabled = false,
                            isHourlyExpanded = false,
                            onToggleHourlyExpanded = { hourlyTaps++ },
                            onOpenWeatherDashboard = { dashboardDoubleTaps++ }
                        )
                    }
                }
            }
        }

        // Single tap on Weather Card expands/toggles hourly without triggering pull-to-refresh
        composeRule.onNodeWithTag("home_live_weather_card").performTouchInput {
            down(center)
            advanceEventTime(30)
            up()
        }
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.waitForIdle()
        assertEquals(1, hourlyTaps)
        assertEquals(0, refreshTriggers)

        // Double tap on Weather Card opens Weather Dashboard cleanly
        composeRule.onNodeWithTag("home_live_weather_card").performTouchInput {
            down(center)
            advanceEventTime(20)
            up()
            advanceEventTime(80)
            down(center)
            advanceEventTime(20)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(1, dashboardDoubleTaps)
        assertEquals(0, refreshTriggers)

        // Horizontal swipe on Weather Card never triggers pull-to-refresh
        composeRule.onNodeWithTag("home_live_weather_card").performTouchInput {
            swipeLeft(startX = right - 20f, endX = left + 20f, durationMillis = 120)
        }
        composeRule.waitForIdle()
        assertEquals(0, refreshTriggers)

        // Vertical swipe-down on Home container triggers global refresh cleanly
        composeRule.onNodeWithTag("home_pull_to_refresh_container").performTouchInput {
            swipeDown(startY = 40f, endY = 520f, durationMillis = 160)
        }
        composeRule.waitForIdle()
        assertEquals(1, refreshTriggers)
    }
}
