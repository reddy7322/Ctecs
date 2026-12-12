package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.model.ActualSiteMeasurements
import com.example.model.DailyWeatherPoint
import com.example.model.DelayRiskSummary
import com.example.model.ForecastConfidence
import com.example.model.HighwayWorkActivity
import com.example.model.HourlyWeatherPoint
import com.example.model.SurfaceMoistureCondition
import com.example.model.TemperatureUnit
import com.example.model.WeatherAlertItem
import com.example.model.WeatherAlertSeverity
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherIntelligenceSettings
import com.example.model.WeatherObservation
import com.example.model.WeatherUiState
import com.example.model.WindSpeedUnit
import com.example.morth.MorthComplianceEngine
import com.example.morth.ProjectMorthSpecProfile
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.weather.LiveHighwayLocationSnapshot
import com.example.ui.weather.ReportAdvisoryStatus
import com.example.ui.weather.WeatherDashboardScreen
import com.example.ui.weather.WeatherReportDataBuilder
import com.example.ui.weather.WeatherReportFileHelper
import com.example.ui.weather.WeatherReportImageRenderer
import com.example.ui.weather.WeatherReportSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * Comprehensive verification suite for the CTECS Weather Page Share Screenshot feature:
 * - Data builder completeness, unit fidelity, offline N/A handling, and 11 Highway Advisories
 * - 1920x1080 (16:9) multi-page dark AMOLED bitmap rendering
 * - Filename convention, FileProvider Share Sheet intent, and SAF PNG export helpers
 * - Weather Page top-right Share button and preview dialog UI workflow
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WeatherReportShareTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val istTz: TimeZone = TimeZone.getTimeZone("GMT+05:30")

    private fun emptyDelayRiskSummary(): DelayRiskSummary = DelayRiskSummary(
        warnings = emptyList(),
        estimatedLostHoursMin = 0.0,
        estimatedLostHoursMax = 0.0,
        expectedDelayRangeLabel = "0h",
        nextSuitableWindowLabel = null,
        weatherImpactSummary = "No weather delay expected",
        overallConfidence = ForecastConfidence.HIGH
    )

    private fun makeTimeMs(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance(istTz).apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun buildRichSnapshot(
        nowMs: Long = makeTimeMs(2026, Calendar.APRIL, 15, 10, 30),
        settings: WeatherIntelligenceSettings = WeatherIntelligenceSettings(),
        rainActive: Boolean = false,
        highWind: Boolean = false,
        wetSite: Boolean = false
    ): WeatherReportSnapshot {
        val dayStartMs = makeTimeMs(2026, Calendar.APRIL, 15, 0, 0)
        val sunriseMs = makeTimeMs(2026, Calendar.APRIL, 15, 6, 12)
        val sunsetMs = makeTimeMs(2026, Calendar.APRIL, 15, 18, 42)

        val obs = WeatherObservation(
            temperatureC = 31.4,
            feelsLikeC = 33.2,
            condition = if (rainActive) WeatherConditionType.RAINY else WeatherConditionType.PARTLY_CLOUDY,
            conditionLabel = if (rainActive) "Heavy Rain" else "Partly Cloudy",
            wmoCode = if (rainActive) 65 else 2,
            isDay = true,
            humidityPercent = if (rainActive) 88 else 54,
            windSpeedKmh = if (highWind) 46.0 else 14.5,
            windDirectionDegrees = 225,
            windGustsKmh = if (highWind) 62.0 else 22.0,
            pressureHpa = 1011.0,
            visibilityKm = if (rainActive) 2.5 else 10.0,
            cloudCoverPercent = if (rainActive) 92 else 35,
            dewPointC = 20.6,
            uvIndex = 7.4,
            precipitationMm = if (rainActive) 8.4 else 0.0,
            rainProbabilityPercent = if (rainActive) 90 else 18,
            todayMinTempC = 23.0,
            todayMaxTempC = 35.0,
            sunriseMs = sunriseMs,
            sunsetMs = sunsetMs,
            latitude = 28.6139,
            longitude = 77.2090,
            locationName = "NH-44 Panipat Corridor",
            observedAtMs = nowMs - 120_000L,
            fetchedAtMs = nowMs - 60_000L,
            source = "Open-Meteo"
        )

        // Include 4 past hours + 36 upcoming hours so recent rainfall & 2-day humidity overlap work from real feed
        val hourly = (6..45).map { offset ->
            val epoch = dayStartMs + offset * 3_600_000L
            val hr = offset % 24
            val isRainHr = rainActive || (hr in 15..17)
            HourlyWeatherPoint(
                epochMs = epoch,
                localHourOfDay = hr,
                temperatureC = 25.0 + (hr % 12) * 0.9,
                feelsLikeC = 26.2 + (hr % 12) * 0.9,
                condition = if (isRainHr) WeatherConditionType.RAINY else WeatherConditionType.PARTLY_CLOUDY,
                conditionLabel = if (isRainHr) "Rain Showers" else "Partly Cloudy",
                wmoCode = if (isRainHr) 80 else 2,
                isDay = hr in 6..18,
                humidityPercent = if (isRainHr) 82 else 55,
                windSpeedKmh = if (highWind) 44.0 else 12.0 + (hr % 6) * 2.0,
                windGustsKmh = if (highWind) 58.0 else 19.0 + (hr % 6) * 2.5,
                windDirectionDegrees = 220,
                rainProbabilityPercent = if (isRainHr) 70 else 15,
                precipitationMm = if (offset < 10) 0.4 else if (isRainHr) 2.2 else 0.0,
                visibilityKm = if (isRainHr) 4.0 else 10.0,
                uvIndex = if (hr in 10..15) 7.0 else 1.5,
                dewPointC = 19.5,
                cloudCoverPercent = if (isRainHr) 85 else 30,
                pressureHpa = 1011.0
            )
        }

        val daily = (0 until 7).map { dayIdx ->
            val dateMs = dayStartMs + dayIdx * 86_400_000L
            DailyWeatherPoint(
                dateEpochMs = dateMs,
                dayIndexFromToday = dayIdx,
                condition = if (dayIdx == 2) WeatherConditionType.RAINY else WeatherConditionType.PARTLY_CLOUDY,
                conditionLabel = if (dayIdx == 2) "Rain Showers" else "Partly Cloudy",
                wmoCode = if (dayIdx == 2) 80 else 2,
                minTempC = 22.0 + dayIdx * 0.4,
                maxTempC = 34.0 + dayIdx * 0.5,
                rainProbabilityPercent = if (dayIdx == 2) 75 else 15 + dayIdx * 5,
                precipitationSumMm = if (dayIdx == 2) 14.5 else 0.5,
                windSpeedMaxKmh = if (highWind) 48.0 else 18.0 + dayIdx,
                windGustsMaxKmh = if (highWind) 64.0 else 26.0 + dayIdx,
                dominantWindDirectionDegrees = 215,
                uvIndexMax = 8.0,
                sunriseMs = sunriseMs + dayIdx * 86_400_000L,
                sunsetMs = sunsetMs + dayIdx * 86_400_000L
            )
        }

        val bundle = WeatherForecastBundle(
            current = obs,
            hourly = hourly,
            daily = daily,
            alerts = if (rainActive) {
                listOf(
                    WeatherAlertItem(
                        id = "rain_warn",
                        title = "Heavy Rain Warning",
                        description = "Active heavy showers detected along corridor. Suspend DBM/BC laying & tack coat.",
                        severity = WeatherAlertSeverity.SEVERE,
                        startEpochMs = nowMs,
                        endEpochMs = nowMs + 7_200_000L,
                        category = "RAIN"
                    )
                )
            } else emptyList(),
            fetchedAtMs = nowMs - 60_000L,
            source = "Open-Meteo",
            utcOffsetSeconds = 19800,
            timezoneId = "Asia/Kolkata"
        )

        val site = ActualSiteMeasurements(
            pavementSurfaceTempC = 36.5,
            baseMoistureCondition = if (wetSite) SurfaceMoistureCondition.WET_NO_STANDING_WATER else SurfaceMoistureCondition.DRY,
            hasStandingWater = wetSite
        )
        val profile = ProjectMorthSpecProfile()
        val rainAdv = MorthComplianceEngine.buildRainAdvisory(bundle, profile, true, nowMs)
        val cautions = MorthComplianceEngine.evaluateWeatherWorkCautions(
            observation = obs,
            upcomingHours = bundle.next24Hours(nowMs),
            siteMeasurements = site,
            profile = profile,
            projectName = "NH-44 6-Laning Pkg-II",
            bituminousConfig = settings.bituminousConfig
        )

        return WeatherReportSnapshot(
            generatedAtMs = nowMs,
            observation = obs,
            weatherUiState = WeatherUiState.Available(obs),
            forecastBundle = bundle,
            is24HourFormat = true,
            settings = settings,
            liveHighwayLocation = LiveHighwayLocationSnapshot(
                roadOrProjectName = "NH-44 6-Laning Pkg-II",
                currentChainageText = "12+450",
                sideOfRoad = "LHS",
                gpsLocationName = "Panipat, Haryana",
                latitude = 28.6139,
                longitude = 77.2090,
                isGpsLive = true,
                isChainageStale = false
            ),
            resolvedLocationName = "Panipat, Haryana",
            activeProjectName = "NH-44 6-Laning Pkg-II",
            activeProjectId = "NH44-PKG-02",
            siteMeasurements = site,
            rainAdvisory = rainAdv,
            activityWorkCautions = cautions,
            assessments = emptyList(),
            delayRiskSummary = emptyDelayRiskSummary(),
            actionableAlerts = bundle.alerts,
            projectMorthProfile = profile
        )
    }

    @Test
    fun dataBuilderPopulatesAllSectionsAndElevenHighwayAdvisories() {
        val snapshot = buildRichSnapshot()
        val model = WeatherReportDataBuilder.build(snapshot)

        assertEquals(2, model.pageCount)
        assertEquals("NH-44 6-Laning Pkg-II", model.projectInfo.projectName)
        assertEquals("NH44-PKG-02", model.projectInfo.projectId)
        assertEquals("12+450", model.projectInfo.chainageText)
        assertEquals("LHS", model.projectInfo.sideText)
        assertEquals("LIVE", model.projectInfo.statusBadge)

        // Current weather fields
        assertTrue(model.currentDetails.hasObservation)
        assertEquals("31°C", model.currentDetails.temperatureText)
        assertEquals("33°C", model.currentDetails.feelsLikeText)
        assertEquals("23°C / 35°C", model.currentDetails.todayMinMaxText)
        assertEquals("54%", model.currentDetails.humidityText)
        assertTrue(model.currentDetails.windSpeedDirText.contains("SW"))
        assertEquals("1011 hPa", model.currentDetails.pressureText)
        assertEquals("10.0 km", model.currentDetails.visibilityText)
        assertEquals("35%", model.currentDetails.cloudCoverText)
        assertEquals("High", model.currentDetails.uvRiskLevel)
        assertEquals("20.6°C", model.currentDetails.dewPointText)

        // Sun & atmosphere — moonrise/moonset strictly N/A (never fabricated)
        assertEquals("12h 30m", model.sunAtmosphere.daylightDurationText)
        assertEquals("N/A", model.sunAtmosphere.moonriseText)
        assertEquals("N/A", model.sunAtmosphere.moonsetText)

        // Recent rainfall computed from genuine past hours in existing feed
        assertTrue(model.rainSummary.recentRainfallText.contains("1.6 mm"))

        // Hourly and daily rows
        assertEquals(12, model.hourlyRows.size)
        assertEquals(7, model.dailyRows.size)
        assertNotEquals("N/A", model.dailyRows[0].humidityText)
        assertEquals("N/A", model.dailyRows[6].humidityText) // beyond 48h hourly coverage -> N/A

        // All 11 required Highway Maintenance Weather Advisory items + engineering disclaimer
        assertEquals(11, model.highwayAdvisories.size)
        val keys = model.highwayAdvisories.map { it.key }.toSet()
        assertTrue(
            keys.containsAll(
                listOf(
                    "dbm_laying",
                    "bc_laying",
                    "rap_laying",
                    "milling",
                    "tack_coat",
                    "glass_grid",
                    "rain_wet_risk",
                    "ambient_temp",
                    "wind_visibility",
                    "fog_cold_night",
                    "work_precautions"
                )
            )
        )
        assertTrue(model.engineeringDisclaimer.contains("do not constitute official MoRTH"))
    }

    @Test
    fun dataBuilderRespectsFahrenheitAndMphSettings() {
        val settings = WeatherIntelligenceSettings(
            temperatureUnit = TemperatureUnit.FAHRENHEIT,
            windSpeedUnit = WindSpeedUnit.MPH
        )
        val model = WeatherReportDataBuilder.build(buildRichSnapshot(settings = settings))

        assertTrue(model.currentDetails.temperatureText.endsWith("°F"))
        assertTrue(model.currentDetails.dewPointText.endsWith("°F"))
        assertTrue(model.currentDetails.windSpeedDirText.contains("mph"))
        assertTrue(model.hourlyRows.first().tempText.endsWith("°F"))
        assertTrue(model.dailyRows.first().maxTempText.endsWith("°F"))
    }

    @Test
    fun dataBuilderFlagsSevereRainAndWindInHighwayAdvisories() {
        val model = WeatherReportDataBuilder.build(
            buildRichSnapshot(rainActive = true, highWind = true, wetSite = true)
        )
        val byKey = model.highwayAdvisories.associateBy { it.key }

        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["dbm_laying"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["bc_laying"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["rap_laying"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["tack_coat"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["glass_grid"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["rain_wet_risk"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, byKey["wind_visibility"]?.status)
    }

    @Test
    fun dataBuilderHandlesOfflineMissingDataGracefullyWithNA() {
        val nowMs = makeTimeMs(2026, Calendar.APRIL, 15, 10, 30)
        val offlineSnapshot = WeatherReportSnapshot(
            generatedAtMs = nowMs,
            observation = null,
            weatherUiState = WeatherUiState.Unavailable(reason = "No internet connection"),
            forecastBundle = null,
            is24HourFormat = true,
            settings = WeatherIntelligenceSettings(),
            liveHighwayLocation = LiveHighwayLocationSnapshot(),
            resolvedLocationName = "",
            activeProjectName = "",
            activeProjectId = "",
            siteMeasurements = ActualSiteMeasurements(),
            rainAdvisory = null,
            activityWorkCautions = emptyList(),
            assessments = emptyList(),
            delayRiskSummary = emptyDelayRiskSummary(),
            actionableAlerts = emptyList(),
            projectMorthProfile = ProjectMorthSpecProfile()
        )
        val model = WeatherReportDataBuilder.build(offlineSnapshot)

        assertEquals(1, model.pageCount)
        assertEquals("OFFLINE", model.projectInfo.statusBadge)
        assertEquals("N/A", model.currentDetails.temperatureText)
        assertEquals("N/A", model.currentDetails.humidityText)
        assertEquals("N/A", model.rainSummary.statusBadge)
        assertEquals("N/A", model.sunAtmosphere.sunriseText)
        assertEquals("N/A", model.projectInfo.gpsLocationText)
        assertEquals("N/A", model.projectInfo.chainageText)
        assertTrue(model.hourlyRows.isEmpty())
        assertTrue(model.dailyRows.isEmpty())
        val byKey = model.highwayAdvisories.associateBy { it.key }
        assertEquals(ReportAdvisoryStatus.CAUTION, byKey["work_precautions"]?.status)
        assertTrue(
            model.highwayAdvisories
                .filter { it.key != "work_precautions" }
                .all { it.status == ReportAdvisoryStatus.UNAVAILABLE }
        )
    }

    @Test
    fun rendererProducesHighResolution16By9BitmapsForLiveAndOfflineReports() {
        val liveModel = WeatherReportDataBuilder.build(buildRichSnapshot())
        val liveBitmaps = WeatherReportImageRenderer.renderReportPages(liveModel)

        assertEquals(2, liveBitmaps.size)
        liveBitmaps.forEach { bmp ->
            assertEquals(1920, bmp.width)
            assertEquals(1080, bmp.height)
            assertEquals(android.graphics.Bitmap.Config.ARGB_8888, bmp.config)
            val pngBytes = java.io.ByteArrayOutputStream().use { out ->
                assertTrue(bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
            assertTrue(pngBytes.isNotEmpty())
            bmp.recycle()
        }

        // Offline 1-page fallback
        val offlineSnapshot = buildRichSnapshot().copy(
            observation = null,
            forecastBundle = null,
            weatherUiState = WeatherUiState.Unavailable("Offline")
        )
        val offlineModel = WeatherReportDataBuilder.build(offlineSnapshot)
        val offlineBitmaps = WeatherReportImageRenderer.renderReportPages(offlineModel)

        assertEquals(1, offlineBitmaps.size)
        assertEquals(1920, offlineBitmaps.first().width)
        assertEquals(1080, offlineBitmaps.first().height)
        offlineBitmaps.first().recycle()
    }

    @Test
    fun fileHelperGeneratesValidFilenamesWritesPngAndBuildsShareSheetIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ts = makeTimeMs(2026, Calendar.APRIL, 15, 14, 5)

        val singleName = WeatherReportFileHelper.generateFilename(ts, 0, 1, istTz)
        assertEquals("CTECS_Weather_Report_2026-04-15_14-05.png", singleName)

        val p1Name = WeatherReportFileHelper.generateFilename(ts, 0, 2, istTz)
        val p2Name = WeatherReportFileHelper.generateFilename(ts, 1, 2, istTz)
        assertEquals("CTECS_Weather_Report_2026-04-15_14-05_Page1.png", p1Name)
        assertEquals("CTECS_Weather_Report_2026-04-15_14-05_Page2.png", p2Name)

        val model = WeatherReportDataBuilder.build(buildRichSnapshot(nowMs = ts))
        val bitmaps = WeatherReportImageRenderer.renderReportPages(model)
        val files = WeatherReportFileHelper.writeBitmapsToShareCache(context, bitmaps, ts, istTz)
        assertEquals(2, files.size)
        files.forEach { file ->
            assertTrue(file.exists())
            assertTrue(file.length() > 0L)
            assertTrue(file.name.endsWith(".png"))
        }

        // Verify FileProvider-backed multi-page share chooser intent
        val shareChooser = WeatherReportFileHelper.buildShareIntent(context, files, model)
        assertNotNull(shareChooser)
        assertEquals(Intent.ACTION_CHOOSER, shareChooser!!.action)
        @Suppress("DEPRECATION")
        val target = shareChooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        assertEquals(Intent.ACTION_SEND_MULTIPLE, target!!.action)
        assertEquals("image/png", target.type)
        @Suppress("DEPRECATION")
        val uris = target.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        assertNotNull(uris)
        assertEquals(2, uris!!.size)
        assertTrue(uris.all { it.scheme == "content" })

        bitmaps.forEach { it.recycle() }
        files.forEach { it.delete() }
    }

    @Test
    fun weatherDashboardTopBarShareButtonOpensPreviewDialogAndClosesCleanly() {
        val snapshot = buildRichSnapshot()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WeatherDashboardScreen(
                    weatherUiState = snapshot.weatherUiState,
                    forecastBundle = snapshot.forecastBundle,
                    resolvedLocationName = snapshot.resolvedLocationName,
                    is24HourFormat = snapshot.is24HourFormat,
                    settings = snapshot.settings,
                    assessments = snapshot.assessments,
                    selectedActivity = HighwayWorkActivity.BC_LAYING,
                    hourlyWorkTimeline = emptyList(),
                    siteMeasurements = snapshot.siteMeasurements,
                    delayRiskSummary = snapshot.delayRiskSummary,
                    actionableAlerts = snapshot.actionableAlerts,
                    onSelectActivity = {},
                    onUpdateContractSpec = {},
                    onUpdateSiteMeasurements = {},
                    onRefreshWeather = {},
                    onNavigateBack = {},
                    nowMs = snapshot.generatedAtMs,
                    liveHighwayLocation = snapshot.liveHighwayLocation,
                    activeProjectName = snapshot.activeProjectName,
                    activeProjectId = snapshot.activeProjectId
                )
            }
        }

        // Top-right Share button is visible alongside existing Weather controls
        composeRule.onNodeWithTag("weather_share_button").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_dashboard_refresh_button").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_settings_button").assertIsDisplayed()

        // Tap Share -> opens Weather Report Preview Dialog
        composeRule.onNodeWithTag("weather_share_button").performClick()

        composeRule.waitUntil(timeoutMillis = 8_000L) {
            runCatching {
                composeRule.onNodeWithTag("weather_report_preview_image").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("weather_report_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_filename").assertTextContains("CTECS_Weather_Report_", substring = true)
        composeRule.onNodeWithTag("weather_report_page_tab_0").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_page_tab_1").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_share_action").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_save_action").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_close_action").assertIsDisplayed()

        // Switch to Page 2 preview
        composeRule.onNodeWithTag("weather_report_page_tab_1").performClick()
        composeRule.onNodeWithTag("weather_report_filename").assertTextContains("_Page2.png", substring = true)

        // Close preview dialog -> Weather Page remains intact
        composeRule.onNodeWithTag("weather_report_close_action").performClick()
        composeRule.onNodeWithTag("weather_report_preview_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_dashboard_screen").assertIsDisplayed()
    }
}
