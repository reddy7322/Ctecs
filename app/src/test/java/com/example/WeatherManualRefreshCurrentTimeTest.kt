package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.model.GeoPoint
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherObservation
import com.example.model.WeatherUiState
import com.example.ui.home.HomeLiveWeatherCard
import com.example.weather.OpenMeteoWeatherFetcher
import com.example.weather.SharedWeatherRepository
import com.example.weather.WeatherForecastFetcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Targeted Robolectric verification suite for the Home Page Weather Section
 * manual refresh current-time data fix.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WeatherManualRefreshCurrentTimeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun makeBundle(
        tempC: Double,
        feelsLikeC: Double = tempC + 1.5,
        humidity: Int = 60,
        windKmh: Double = 12.0,
        windDirDeg: Int = 90,
        condition: WeatherConditionType = WeatherConditionType.SUNNY,
        conditionLabel: String = "Sunny",
        lat: Double = 29.4727,
        lng: Double = 77.7085,
        observedAtMs: Long,
        fetchedAtMs: Long = observedAtMs,
        locationName: String = "",
        hasProviderObsTime: Boolean = true,
        rainProb: Int? = 15
    ): WeatherForecastBundle {
        val obs = WeatherObservation(
            temperatureC = tempC,
            feelsLikeC = feelsLikeC,
            humidityPercent = humidity,
            windSpeedKmh = windKmh,
            windDirectionDegrees = windDirDeg,
            condition = condition,
            conditionLabel = conditionLabel,
            wmoCode = if (condition == WeatherConditionType.RAINY) 61 else 0,
            isDay = true,
            latitude = lat,
            longitude = lng,
            locationName = locationName,
            observedAtMs = observedAtMs,
            fetchedAtMs = fetchedAtMs,
            source = WeatherObservation.DEFAULT_SOURCE,
            rainProbabilityPercent = rainProb,
            hasProviderObservationTime = hasProviderObsTime
        )
        val hourlyPoint = com.example.model.HourlyWeatherPoint(
            epochMs = observedAtMs,
            localHourOfDay = 12,
            temperatureC = tempC,
            feelsLikeC = feelsLikeC,
            rainProbabilityPercent = rainProb ?: 0,
            windSpeedKmh = windKmh,
            windDirectionDegrees = windDirDeg,
            humidityPercent = humidity,
            condition = condition,
            conditionLabel = conditionLabel
        )
        return WeatherForecastBundle(
            current = obs,
            hourly = listOf(hourlyPoint),
            fetchedAtMs = fetchedAtMs,
            source = WeatherObservation.DEFAULT_SOURCE
        )
    }

    @Test
    fun `manual refresh builds current-conditions request with strict HTTP cache bypass headers`() {
        val manualReq = OpenMeteoWeatherFetcher.buildForecastRequest(
            latitude = 29.4727,
            longitude = 77.7085,
            bypassCache = true
        )
        val url = manualReq.url.toString()
        assertTrue("URL must request current conditions: $url", url.contains("current=temperature_2m"))
        assertTrue("URL must include humidity, apparent_temperature, wind, precipitation, rain: $url",
            url.contains("relative_humidity_2m") &&
                url.contains("apparent_temperature") &&
                url.contains("precipitation") &&
                url.contains("rain") &&
                url.contains("wind_speed_10m") &&
                url.contains("wind_direction_10m")
        )
        assertTrue("Manual request must bypass HTTP cache", manualReq.cacheControl.noCache)
        assertEquals("no-cache, no-store, max-age=0", manualReq.header("Cache-Control"))
        assertEquals("no-cache", manualReq.header("Pragma"))

        val autoReq = OpenMeteoWeatherFetcher.buildForecastRequest(
            latitude = 29.4727,
            longitude = 77.7085,
            bypassCache = false
        )
        assertNull("Auto request should not force Pragma no-cache", autoReq.header("Pragma"))
        assertNull("Auto request should not force Cache-Control no-store", autoReq.header("Cache-Control"))
    }

    @Test
    fun `manual refresh bypasses in-app cache and updates all current-time weather fields`(): Unit = runBlocking {
        var fakeNowMs = 1_795_146_600_000L
        val fetchCount = AtomicInteger(0)
        val lastBypassCache = AtomicBoolean(false)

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
            ): WeatherForecastBundle {
                val n = fetchCount.incrementAndGet()
                lastBypassCache.set(bypassCache)
                return if (n == 1) {
                    makeBundle(
                        tempC = 27.0,
                        feelsLikeC = 28.0,
                        humidity = 55,
                        windKmh = 8.0,
                        windDirDeg = 0,
                        condition = WeatherConditionType.PARTLY_CLOUDY,
                        conditionLabel = "Partly Cloudy",
                        lat = latitude,
                        lng = longitude,
                        observedAtMs = nowMs - 30_000L,
                        fetchedAtMs = nowMs,
                        rainProb = 10
                    )
                } else {
                    makeBundle(
                        tempC = 31.4,
                        feelsLikeC = 34.2,
                        humidity = 68,
                        windKmh = 16.5,
                        windDirDeg = 225,
                        condition = WeatherConditionType.RAINY,
                        conditionLabel = "Light Rain",
                        lat = latitude,
                        lng = longitude,
                        observedAtMs = nowMs,
                        fetchedAtMs = nowMs,
                        rainProb = 75
                    )
                }
            }
        }

        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { fakeNowMs })
        val point = GeoPoint(29.4727, 77.7085)

        // Initial fetch
        val initial = repo.refreshForLocation(point, resolvedLocationName = "Muzaffarnagar, Barla", forceRefresh = false)
        assertNotNull(initial)
        assertEquals(1, fetchCount.get())
        assertFalse(lastBypassCache.get())
        assertEquals(27, initial!!.roundedTempC)

        // Advance 1 minute (<10 min TTL) and run automatic refresh: must reuse cache
        fakeNowMs += 60_000L
        repo.refreshForLocation(point, resolvedLocationName = "Muzaffarnagar, Barla", forceRefresh = false)
        assertEquals(1, fetchCount.get())

        // Manual refresh at the exact same location within TTL: must bypass cache & fetch fresh current weather
        val refreshed = repo.refreshForLocation(point, resolvedLocationName = "Muzaffarnagar, Barla", forceRefresh = true)
        assertNotNull(refreshed)
        assertEquals(2, fetchCount.get())
        assertTrue("Manual refresh must pass bypassCache=true", lastBypassCache.get())
        assertEquals(31, refreshed!!.roundedTempC)
        assertEquals(34, refreshed.roundedFeelsLikeC)
        assertEquals(68, refreshed.humidityPercent)
        assertEquals("SW", refreshed.windDirectionCompass)
        assertEquals("Light Rain", refreshed.conditionLabel)
        assertEquals(75, refreshed.rainProbabilityPercent)
        assertEquals(fakeNowMs, refreshed.observedAtMs)

        val uiState = repo.weatherUiState.value as WeatherUiState.Available
        assertFalse(uiState.isRefreshing)
        assertFalse(uiState.isCachedOrStale)
        assertNull(uiState.refreshErrorMessage)
    }

    @Test
    fun `provider observation timestamp vs fetch-only fallback is parsed accurately and displayed distinctly`() {
        val providerSec = 1_795_146_600L
        val fetchedMs = 1_795_146_780_000L

        val withProviderTimeJson = """
            {
              "current": {
                "time": $providerSec,
                "temperature_2m": 30.2,
                "relative_humidity_2m": 61,
                "apparent_temperature": 32.0,
                "is_day": 1,
                "precipitation": 0.4,
                "weather_code": 61,
                "wind_speed_10m": 15.0,
                "wind_direction_10m": 180
              }
            }
        """.trimIndent()

        val parsedWithTime = OpenMeteoWeatherFetcher.parseOpenMeteoForecastResponse(
            jsonBody = withProviderTimeJson,
            latitude = 29.4727,
            longitude = 77.7085,
            fetchedAtMs = fetchedMs
        )
        assertNotNull(parsedWithTime)
        assertTrue(parsedWithTime!!.current.hasProviderObservationTime)
        assertEquals(providerSec * 1000L, parsedWithTime.current.observedAtMs)
        assertEquals(0.4, parsedWithTime.current.precipitationMm ?: -1.0, 0.001)

        // When provider omits current.time, parser falls back to fetchedAtMs and flags hasProviderObservationTime = false
        val withoutProviderTimeJson = """
            {
              "current": {
                "temperature_2m": 29.0,
                "relative_humidity_2m": 52,
                "weather_code": 0,
                "wind_speed_10m": 10.0,
                "wind_direction_10m": 90
              }
            }
        """.trimIndent()
        val parsedFetchOnly = OpenMeteoWeatherFetcher.parseOpenMeteoForecastResponse(
            jsonBody = withoutProviderTimeJson,
            latitude = 29.4727,
            longitude = 77.7085,
            fetchedAtMs = fetchedMs
        )
        assertNotNull(parsedFetchOnly)
        assertFalse(parsedFetchOnly!!.current.hasProviderObservationTime)
        assertEquals(fetchedMs, parsedFetchOnly.current.observedAtMs)

        // Missing temperature_2m must return null (never fabricate weather)
        val invalidJson = """{"current": {"time": $providerSec, "relative_humidity_2m": 50}}"""
        assertNull(
            OpenMeteoWeatherFetcher.parseOpenMeteoForecastResponse(
                jsonBody = invalidJson,
                latitude = 29.4727,
                longitude = 77.7085,
                fetchedAtMs = fetchedMs
            )
        )

        // Render fetch-only observation in HomeLiveWeatherCard and verify "Fetched " prefix appears
        val calMs = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.NOVEMBER, 20, 14, 20, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val fetchOnlyObs = parsedFetchOnly.current.copy(observedAtMs = calMs, locationName = "Muzaffarnagar, Barla")

        composeRule.setContent {
            MaterialTheme {
                HomeLiveWeatherCard(
                    weatherUiState = WeatherUiState.Available(fetchOnlyObs, isRefreshing = false, isCachedOrStale = false),
                    resolvedLocationName = "Muzaffarnagar, Barla",
                    is24HourFormat = true,
                    isDark = true,
                    mainTextColor = ComposeColor.White,
                    subTextColor = ComposeColor.LightGray,
                    isCompact = false,
                    isVisible = false,
                    onRefresh = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_updated_text").assertTextContains("Fetched 14:20")
    }

    @Test
    fun `moving to a new GPS location fetches new coordinates without reusing old locality name`(): Unit = runBlocking {
        var fakeNowMs = 1_795_146_600_000L
        var capturedLat = 0.0
        var capturedLng = 0.0

        val fetcher = object : WeatherForecastFetcher {
            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long
            ): WeatherForecastBundle = fetchForecastBundle(latitude, longitude, nowMs, false)

            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long,
                bypassCache: Boolean
            ): WeatherForecastBundle {
                capturedLat = latitude
                capturedLng = longitude
                return makeBundle(
                    tempC = if (latitude > 29.7) 24.0 else 30.0,
                    lat = latitude,
                    lng = longitude,
                    observedAtMs = nowMs
                )
            }
        }

        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { fakeNowMs })
        val locA = GeoPoint(29.4727, 77.7085)
        val locB = GeoPoint(29.8543, 77.8880) // >40 km north

        val obsA = repo.refreshForLocation(locA, resolvedLocationName = "Muzaffarnagar, Barla", forceRefresh = true)
        assertNotNull(obsA)
        assertEquals("Muzaffarnagar, Barla", obsA!!.locationName)
        assertEquals(30, obsA.roundedTempC)

        // User moves to Location B and refreshes before reverse-geocode completes (empty resolvedLocationName)
        fakeNowMs += 30_000L
        val obsB = repo.refreshForLocation(locB, resolvedLocationName = "", forceRefresh = true)
        assertNotNull(obsB)
        assertEquals(29.8543, capturedLat, 0.0001)
        assertEquals(77.8880, capturedLng, 0.0001)
        assertEquals(24, obsB!!.roundedTempC)
        assertEquals("Must not reuse previous locality name after moving >2 km", "", obsB.locationName)

        // When Location B name resolves, manual refresh stamps the new locality name
        fakeNowMs += 10_000L
        val obsBWithName = repo.refreshForLocation(locB, resolvedLocationName = "Roorkee, Uttarakhand", forceRefresh = true)
        assertEquals("Roorkee, Uttarakhand", obsBWithName?.locationName)
    }

    @Test
    fun `seeded persisted cache shows cached indicator and manual refresh replaces it with fresh data`(): Unit = runBlocking {
        var fakeNowMs = 1_795_146_600_000L
        val cachedCalMs = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.NOVEMBER, 20, 9, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val persisted = makeBundle(
            tempC = 25.0,
            observedAtMs = cachedCalMs,
            fetchedAtMs = fakeNowMs - 60_000L, // only 1 min old, within TTL
            locationName = "Haridwar"
        )

        val fetcher = object : WeatherForecastFetcher {
            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long
            ): WeatherForecastBundle = fetchForecastBundle(latitude, longitude, nowMs, false)

            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long,
                bypassCache: Boolean
            ): WeatherForecastBundle = makeBundle(
                tempC = 29.0,
                lat = latitude,
                lng = longitude,
                observedAtMs = nowMs,
                fetchedAtMs = nowMs
            )
        }

        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { fakeNowMs })
        repo.seedFromPersistedForecast(persisted)

        val seededState = repo.weatherUiState.value as WeatherUiState.Available
        assertTrue("Persisted cache must be marked cached/stale until fresh fetch", seededState.isCachedOrStale)

        composeRule.setContent {
            MaterialTheme {
                HomeLiveWeatherCard(
                    weatherUiState = seededState,
                    resolvedLocationName = "Haridwar",
                    is24HourFormat = true,
                    isDark = true,
                    mainTextColor = ComposeColor.White,
                    subTextColor = ComposeColor.LightGray,
                    isCompact = false,
                    isVisible = false,
                    onRefresh = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_updated_text").assertTextContains("Cached · 09:15")

        // Manual refresh fetches fresh data and clears cached flag
        fakeNowMs += 5_000L
        val fresh = repo.refreshForLocation(GeoPoint(29.4727, 77.7085), resolvedLocationName = "Haridwar", forceRefresh = true)
        assertNotNull(fresh)
        assertEquals(29, fresh!!.roundedTempC)
        val freshState = repo.weatherUiState.value as WeatherUiState.Available
        assertFalse(freshState.isCachedOrStale)
        assertNull(freshState.refreshErrorMessage)
    }

    @Test
    fun `failed manual refresh preserves previous valid data, stops loading, and shows compact error`(): Unit = runBlocking {
        val calMs = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.NOVEMBER, 20, 10, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        var fakeNowMs = calMs
        var failNetwork = false

        val fetcher = object : WeatherForecastFetcher {
            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long
            ): WeatherForecastBundle? = fetchForecastBundle(latitude, longitude, nowMs, false)

            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long,
                bypassCache: Boolean
            ): WeatherForecastBundle? {
                if (failNetwork) return null
                return makeBundle(
                    tempC = 28.0,
                    humidity = 64,
                    windKmh = 12.0,
                    windDirDeg = 90,
                    lat = latitude,
                    lng = longitude,
                    observedAtMs = nowMs
                )
            }
        }

        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { fakeNowMs })
        val point = GeoPoint(29.4727, 77.7085)

        val initial = repo.refreshForLocation(point, resolvedLocationName = "Muzaffarnagar, Barla", forceRefresh = true)
        assertNotNull(initial)

        // Trigger manual refresh while offline/failing
        failNetwork = true
        fakeNowMs += 120_000L
        val afterFailure = repo.refreshForLocation(point, resolvedLocationName = "Muzaffarnagar, Barla", forceRefresh = true)
        assertNotNull(afterFailure)
        assertEquals("Previous temperature must remain intact on failure", 28, afterFailure!!.roundedTempC)

        val failedUiState = repo.weatherUiState.value as WeatherUiState.Available
        assertFalse("Loading state must stop after failure", failedUiState.isRefreshing)
        assertTrue("Preserved data must be marked cached/stale after failure", failedUiState.isCachedOrStale)
        assertEquals("Refresh failed", failedUiState.refreshErrorMessage)

        composeRule.setContent {
            MaterialTheme {
                HomeLiveWeatherCard(
                    weatherUiState = failedUiState,
                    resolvedLocationName = "Muzaffarnagar, Barla",
                    is24HourFormat = true,
                    isDark = true,
                    mainTextColor = ComposeColor.White,
                    subTextColor = ComposeColor.LightGray,
                    isCompact = false,
                    isVisible = false,
                    onRefresh = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_temp_text").assertTextContains("28°C")
        composeRule.onNodeWithText("64%").assertIsDisplayed()
        composeRule.onNodeWithText("12 km/h E").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_updated_text").assertTextContains("Refresh failed · 10:30")
    }

    @Test
    fun `rapid simultaneous manual refreshes execute only one request and keep previous data visible while loading`(): Unit = runBlocking {
        var fakeNowMs = 1_795_146_600_000L
        val fetchCount = AtomicInteger(0)
        val secondFetchStarted = CompletableDeferred<Unit>()
        val releaseSecondFetch = CompletableDeferred<Unit>()

        val fetcher = object : WeatherForecastFetcher {
            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long
            ): WeatherForecastBundle = fetchForecastBundle(latitude, longitude, nowMs, false)

            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long,
                bypassCache: Boolean
            ): WeatherForecastBundle {
                val n = fetchCount.incrementAndGet()
                if (n == 1) {
                    return makeBundle(tempC = 26.0, lat = latitude, lng = longitude, observedAtMs = nowMs)
                }
                secondFetchStarted.complete(Unit)
                releaseSecondFetch.await()
                return makeBundle(tempC = 32.0, lat = latitude, lng = longitude, observedAtMs = nowMs)
            }
        }

        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { fakeNowMs })
        val point = GeoPoint(29.4727, 77.7085)

        // Seed initial weather
        repo.refreshForLocation(point, resolvedLocationName = "Barla", forceRefresh = true)
        assertEquals(1, fetchCount.get())

        fakeNowMs += 30_000L
        val firstTap = async(Dispatchers.Default) {
            repo.refreshForLocation(point, resolvedLocationName = "Barla", forceRefresh = true)
        }
        secondFetchStarted.await()

        // While refresh is in flight, previous weather must stay visible with isRefreshing = true
        val loadingState = repo.weatherUiState.value as WeatherUiState.Available
        assertTrue(loadingState.isRefreshing)
        assertEquals(26, loadingState.observation.roundedTempC)

        // Simulate 3 rapid extra taps while the first manual refresh is still in flight
        val rapidTaps = (1..3).map {
            async(Dispatchers.Default) {
                repo.refreshForLocation(point, resolvedLocationName = "Barla", forceRefresh = true)
            }
        }
        rapidTaps.awaitAll()
        delay(20)

        // Release in-flight fetch
        releaseSecondFetch.complete(Unit)
        val result = firstTap.await()

        assertEquals("Rapid taps must not trigger duplicate network requests", 2, fetchCount.get())
        assertEquals(32, result?.roundedTempC)
        val settled = repo.weatherUiState.value as WeatherUiState.Available
        assertFalse(settled.isRefreshing)
        assertFalse(settled.isCachedOrStale)
        assertEquals(32, settled.observation.roundedTempC)
    }

    @Test
    fun `manual refresh without valid GPS preserves cached weather with Waiting for GPS message`(): Unit = runBlocking {
        val fetchCount = AtomicInteger(0)
        val fetcher = object : WeatherForecastFetcher {
            override suspend fun fetchForecastBundle(
                latitude: Double,
                longitude: Double,
                nowMs: Long
            ): WeatherForecastBundle? {
                fetchCount.incrementAndGet()
                return null
            }
        }
        val repo = SharedWeatherRepository(fetcher = fetcher, clockMs = { 1_795_146_600_000L })
        repo.seedFromPersistedCache(
            makeBundle(tempC = 27.0, observedAtMs = 1_795_146_000_000L, locationName = "Barla").current
        )

        val kept = repo.refreshForLocation(point = null, forceRefresh = true)
        assertNotNull(kept)
        assertEquals(27, kept!!.roundedTempC)
        assertEquals(0, fetchCount.get())

        val ui = repo.weatherUiState.value as WeatherUiState.Available
        assertFalse(ui.isRefreshing)
        assertTrue(ui.isCachedOrStale)
        assertEquals("Waiting for GPS", ui.refreshErrorMessage)
    }
}
