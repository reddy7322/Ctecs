package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.example.model.ActualSiteMeasurements
import com.example.model.ContractSpecificationConfig
import com.example.model.DailyWeatherPoint
import com.example.model.HighwayWorkActivity
import com.example.model.HourlyWeatherPoint
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherIntelligenceSettings
import com.example.model.WeatherObservation
import com.example.model.WeatherUiState
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.weather.WeatherAtmosphereCanvas
import com.example.ui.weather.WeatherDashboardScreen
import com.example.weather.IrcMorthWeatherRuleEngine
import com.example.weather.WeatherDelayRiskAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * Verifies CTECS Smart Compact Weather UI layout and Google-Weather-inspired
 * dynamic atmospheric animations across all weather conditions, day/night transitions,
 * animation pause mode, and AMOLED Dark / Light themes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CompactWeatherAndAnimationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun makeTimeMs(hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("GMT+05:30")).apply {
            set(2026, Calendar.DECEMBER, 7, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun makeHour(
        hour: Int,
        tempC: Double = 26.0,
        rainProb: Int = 10,
        precipMm: Double = 0.0,
        windKmh: Double = 11.0,
        humidity: Int = 54,
        condition: WeatherConditionType = WeatherConditionType.SUNNY
    ): HourlyWeatherPoint {
        return HourlyWeatherPoint(
            epochMs = makeTimeMs(hour),
            localHourOfDay = hour,
            temperatureC = tempC,
            feelsLikeC = tempC + 1.0,
            rainProbabilityPercent = rainProb,
            precipitationMm = precipMm,
            windSpeedKmh = windKmh,
            windGustsKmh = windKmh + 5.0,
            windDirectionDegrees = 225,
            humidityPercent = humidity,
            condition = condition,
            conditionLabel = condition.defaultLabel,
            wmoCode = when (condition) {
                WeatherConditionType.THUNDERSTORM -> 95
                WeatherConditionType.RAINY -> 63
                WeatherConditionType.SNOWY -> 73
                WeatherConditionType.FOGGY -> 45
                else -> 0
            },
            isDay = hour in 6..18,
            visibilityKm = 9.5,
            cloudCoverPercent = 20,
            pressureHpa = 1013.0,
            uvIndex = if (hour in 9..16) 5.5 else 0.0,
            dewPointC = 14.0
        )
    }

    private fun buildForecastBundle(
        condition: WeatherConditionType = WeatherConditionType.SUNNY,
        isDay: Boolean = true,
        precipitationMm: Double = 0.0
    ): WeatherForecastBundle {
        val baseHour = if (isDay) 10 else 22
        val observedAtMs = makeTimeMs(baseHour)
        val hours = (0 until 12).map { offset ->
            val h = (baseHour + offset) % 24
            makeHour(
                hour = h,
                tempC = 24.0 + (offset % 5),
                rainProb = if (offset >= 6) 45 else 10,
                precipMm = if (offset == 0) precipitationMm else 0.0,
                condition = if (offset == 0) condition else WeatherConditionType.PARTLY_CLOUDY
            )
        }
        val obs = WeatherObservation(
            temperatureC = 26.0,
            feelsLikeC = 27.0,
            humidityPercent = 56,
            windSpeedKmh = 12.0,
            windDirectionDegrees = 225,
            condition = condition,
            conditionLabel = condition.defaultLabel,
            wmoCode = if (condition == WeatherConditionType.THUNDERSTORM) 95 else 0,
            isDay = isDay,
            latitude = 28.6139,
            longitude = 77.2090,
            locationName = "NH-44 Corridor",
            observedAtMs = observedAtMs,
            fetchedAtMs = observedAtMs,
            rainProbabilityPercent = 15,
            precipitationMm = precipitationMm,
            windGustsKmh = 18.0,
            visibilityKm = 8.4,
            uvIndex = if (isDay) 5.2 else 0.0,
            sunriseMs = makeTimeMs(6, 55),
            sunsetMs = makeTimeMs(17, 24)
        )
        val daily = (0..6).map { idx ->
            DailyWeatherPoint(
                dateEpochMs = makeTimeMs(0) + idx * 86_400_000L,
                dayIndexFromToday = idx,
                minTempC = 12.0 + idx,
                maxTempC = 23.0 + (idx % 3),
                condition = if (idx % 2 == 0) WeatherConditionType.SUNNY else WeatherConditionType.RAINY,
                conditionLabel = if (idx % 2 == 0) "Sunny" else "Rain",
                wmoCode = if (idx % 2 == 0) 0 else 63,
                rainProbabilityPercent = if (idx % 2 == 0) 5 else 42,
                precipitationSumMm = if (idx % 2 == 0) 0.0 else 4.2,
                windSpeedMaxKmh = 15.0,
                windGustsMaxKmh = 21.0,
                dominantWindDirectionDegrees = 225,
                uvIndexMax = 6.0,
                sunriseMs = makeTimeMs(6, 55) + idx * 86_400_000L,
                sunsetMs = makeTimeMs(17, 24) + idx * 86_400_000L
            )
        }
        return WeatherForecastBundle(
            current = obs,
            hourly = hours,
            daily = daily,
            alerts = emptyList(),
            fetchedAtMs = observedAtMs
        )
    }

    @Test
    fun `WeatherAtmosphereCanvas adapts dynamically to all conditions, day-night transitions, and static mode`() {
        var activeCondition by mutableStateOf(WeatherConditionType.SUNNY)
        var isDay by mutableStateOf(true)
        var isDark by mutableStateOf(true)
        var isAnimating by mutableStateOf(false)
        var isHeavyRain by mutableStateOf(false)

        composeRule.setContent {
            MyApplicationTheme(themeMode = if (isDark) "dark" else "light") {
                Box(modifier = Modifier.size(width = 320.dp, height = 140.dp)) {
                    WeatherAtmosphereCanvas(
                        condition = activeCondition,
                        isDay = isDay,
                        isDark = isDark,
                        isAnimating = isAnimating,
                        isHeavyRain = isHeavyRain
                    )
                }
            }
        }

        // Sunny day (AMOLED Dark, static)
        composeRule.onNodeWithTag("weather_atmosphere_animation")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Sunny sky animation")

        // Automatic day -> night transition for SUNNY -> Clear night sky
        composeRule.runOnIdle { isDay = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_atmosphere_animation")
            .assertContentDescriptionEquals("Clear night sky animation")

        // Automatic night transition for CLOUDY -> Cloudy night sky
        composeRule.runOnIdle { activeCondition = WeatherConditionType.CLOUDY }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_atmosphere_animation")
            .assertContentDescriptionEquals("Cloudy night sky animation")

        // Verify all remaining weather scenes including Light mode and heavy rain
        val sceneExpectations = listOf(
            Triple(WeatherConditionType.PARTLY_CLOUDY, true, "Partly cloudy sky animation"),
            Triple(WeatherConditionType.CLOUDY, true, "Cloudy sky animation"),
            Triple(WeatherConditionType.RAINY, true, "Rainy sky animation"),
            Triple(WeatherConditionType.THUNDERSTORM, true, "Thunderstorm animation"),
            Triple(WeatherConditionType.SNOWY, true, "Snowfall animation"),
            Triple(WeatherConditionType.FOGGY, true, "Fog and mist animation"),
            Triple(WeatherConditionType.WINDY, true, "Windy sky animation"),
            Triple(WeatherConditionType.NIGHT, false, "Clear night sky animation"),
            Triple(WeatherConditionType.CLOUDY_NIGHT, false, "Cloudy night sky animation")
        )

        sceneExpectations.forEachIndexed { index, (cond, dayFlag, expectedDesc) ->
            composeRule.runOnIdle {
                activeCondition = cond
                isDay = dayFlag
                isDark = index % 2 == 0
                isHeavyRain = false
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("weather_atmosphere_animation")
                .assertIsDisplayed()
                .assertContentDescriptionEquals(expectedDesc)
        }

        // Heavy rain scene
        composeRule.runOnIdle {
            activeCondition = WeatherConditionType.RAINY
            isDay = true
            isHeavyRain = true
            isDark = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_atmosphere_animation")
            .assertContentDescriptionEquals("Heavy rain animation")
    }

    @Test
    fun `Compact WeatherDashboardScreen displays compact hero, highway work cards, 3-col metrics, tiny hourly cards, and 7-day rows`() {
        val bundle = buildForecastBundle(condition = WeatherConditionType.SUNNY, isDay = true)
        val settings = WeatherIntelligenceSettings(animationsEnabled = false)
        var selectedActivity by mutableStateOf(HighwayWorkActivity.BC_LAYING)
        var isDark by mutableStateOf(true)
        val siteMeasurements = ActualSiteMeasurements()
        val contractSpec = ContractSpecificationConfig()

        composeRule.setContent {
            MyApplicationTheme(themeMode = if (isDark) "dark" else "light") {
                val assessments = IrcMorthWeatherRuleEngine.evaluateAllActivities(
                    bundle.current, contractSpec, siteMeasurements, referenceTimeMs = bundle.fetchedAtMs
                )
                val hourlyTimeline = IrcMorthWeatherRuleEngine.generateHourlyWorkTimeline(
                    selectedActivity, bundle.hourly, contractSpec, siteMeasurements
                )
                val delayRisk = WeatherDelayRiskAnalyzer.analyzeDelayRisks(selectedActivity, hourlyTimeline)

                WeatherDashboardScreen(
                    weatherUiState = WeatherUiState.Available(bundle.current),
                    forecastBundle = bundle,
                    resolvedLocationName = "NH-44 Corridor",
                    is24HourFormat = false,
                    settings = settings,
                    assessments = assessments,
                    selectedActivity = selectedActivity,
                    hourlyWorkTimeline = hourlyTimeline,
                    siteMeasurements = siteMeasurements,
                    delayRiskSummary = delayRisk,
                    actionableAlerts = emptyList(),
                    onSelectActivity = { selectedActivity = it },
                    onUpdateContractSpec = {},
                    onUpdateSiteMeasurements = {},
                    onRefreshWeather = {},
                    onNavigateBack = {},
                    nowMs = bundle.fetchedAtMs
                )
            }
        }

        // 1. Compact Hero Card with live atmospheric animation
        composeRule.onNodeWithTag("weather_dashboard_hero_card").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_atmosphere_animation")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Sunny sky animation")
        composeRule.onNodeWithTag("weather_dashboard_temp").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_condition_label").assertIsDisplayed()

        // 2. Highlighted BC / DBM / Tack Coat highway work prediction section (below Live Mini Map & Work Cautions)
        composeRule.onNodeWithTag("weather_forecast_tab_list")
            .performScrollToNode(hasTestTag("highway_work_suitability_section"))
        composeRule.onNodeWithTag("highway_work_suitability_section").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_chip_bc_laying").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_chip_dbm_laying").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_chip_tack_coat_application").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_best_working_window").assertIsDisplayed()
        composeRule.onNodeWithTag("hourly_prediction_card_0").assertIsDisplayed()

        // Switch to Tack Coat directly from highlighted compact chip
        composeRule.onNodeWithTag("activity_chip_tack_coat_application").performClick()
        composeRule.waitForIdle()
        assertEquals(HighwayWorkActivity.TACK_COAT_APPLICATION, selectedActivity)

        // 3. Compact 3-column metrics grid
        composeRule.onNodeWithTag("weather_forecast_tab_list")
            .performScrollToNode(hasTestTag("weather_details_grid_card"))
        composeRule.onNodeWithTag("weather_details_grid_card").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_detail_rain").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_detail_wind").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_detail_humidity").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_detail_uv").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_detail_visibility").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_detail_sun").assertIsDisplayed()

        // 4. Tiny horizontally scrollable hourly cards
        composeRule.onNodeWithTag("weather_forecast_tab_list")
            .performScrollToNode(hasTestTag("weather_dashboard_24h_section"))
        composeRule.onNodeWithTag("weather_dashboard_24h_section").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_hourly_card_0").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_hourly_card_1").assertIsDisplayed()

        // 5. Compact 7-day forecast rows
        composeRule.onNodeWithTag("weather_forecast_tab_list")
            .performScrollToNode(hasTestTag("weather_dashboard_7day_section"))
        composeRule.onNodeWithTag("weather_dashboard_7day_section").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_daily_row_0").assertIsDisplayed()
        composeRule.onNodeWithText("Today").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_daily_row_6").assertIsDisplayed()

        // 6. Clean Light Mode toggle verification
        composeRule.runOnIdle { isDark = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_dashboard_7day_section").assertIsDisplayed()
    }
}
