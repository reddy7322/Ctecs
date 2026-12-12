package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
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
import com.example.ui.weather.SitePhotoFailureReason
import com.example.ui.weather.WeatherDashboardScreen
import com.example.ui.weather.WeatherExportOptionsDialog
import com.example.ui.weather.WeatherExportType
import com.example.ui.weather.WeatherPdfReportGenerator
import com.example.ui.weather.WeatherReportDataBuilder
import com.example.ui.weather.WeatherReportFileHelper
import com.example.ui.weather.WeatherReportImageRenderer
import com.example.ui.weather.WeatherReportShareDialog
import com.example.ui.weather.WeatherReportSnapshot
import com.example.ui.weather.WeatherSitePhoto
import com.example.ui.weather.WeatherSitePhotoProcessor
import com.example.ui.weather.WeatherSitePhotoSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone

/**
 * Comprehensive verification suite for CTECS Weather Page dual export options:
 * 1. Minimal, stylish, dynamic 16:9 Weather Summary Screenshot (preview, PNG share, SAF save)
 * 2. Official 6-page A4 PDF Weather Monitoring Report (cover, Sections 1–8, charts, preview, PDF share, SAF save)
 * 3. Data accuracy, consistent snapshot usage, offline N/A safety, and Weather Page header UI
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WeatherReportShareTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun resetFileProviderCache() {
        runCatching {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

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
    fun dataBuilderPopulatesScreenshotAndOfficialPdfSectionsAccurately() {
        val model = WeatherReportDataBuilder.build(buildRichSnapshot())

        // Minimal screenshot is always a single 16:9 visual summary
        assertEquals(1, model.pageCount)
        assertTrue(model.reportId.startsWith("CTECS-WMR-"))
        assertEquals("NH-44 6-Laning Pkg-II", model.projectInfo.projectName)
        assertEquals("NH44-PKG-02", model.projectInfo.projectId)
        assertEquals("12+450", model.projectInfo.chainageText)
        assertEquals("LHS", model.projectInfo.sideText)
        assertEquals("LIVE", model.projectInfo.statusBadge)

        // Current weather & sun fields
        assertTrue(model.currentDetails.hasObservation)
        assertEquals("31°C", model.currentDetails.temperatureText)
        assertEquals("33°C", model.currentDetails.feelsLikeText)
        assertEquals("23°C / 35°C", model.currentDetails.todayMinMaxText)
        assertEquals("54%", model.currentDetails.humidityText)
        assertEquals("1011 hPa", model.currentDetails.pressureText)
        assertEquals("10.0 km", model.currentDetails.visibilityText)
        assertEquals("12h 30m", model.sunAtmosphere.daylightDurationText)
        assertEquals("N/A", model.sunAtmosphere.moonriseText)
        assertEquals("N/A", model.sunAtmosphere.moonsetText)
        assertTrue(model.rainSummary.recentRainfallText.contains("1.6 mm"))

        // Hourly and daily rows
        assertEquals(12, model.hourlyRows.size)
        assertEquals(7, model.dailyRows.size)
        assertNotEquals("N/A", model.dailyRows[0].humidityText)
        assertEquals("N/A", model.dailyRows[6].humidityText)

        // Screenshot has one crisp concise highway advisory
        assertTrue(model.screenshotHighwayAdvisory.reason.isNotBlank())

        // PDF Section 5 covers all 9 required highway construction categories
        assertEquals(9, model.pdfHighwayAdvisories.size)
        val pdfKeys = model.pdfHighwayAdvisories.map { it.key }.toSet()
        assertTrue(
            pdfKeys.containsAll(
                listOf(
                    "dbm_laying",
                    "bc_laying",
                    "rap_laying",
                    "milling",
                    "tack_coat",
                    "glass_grid",
                    "night_shift",
                    "fog_cold_wind_vis",
                    "rain_wet_risk"
                )
            )
        )

        // PDF Section 8 Summary & Precautions
        assertTrue(model.summarySection.overallWeatherCondition.contains("31°C"))
        assertTrue(model.summarySection.expectedWeatherChanges.isNotBlank())
        assertTrue(model.summarySection.rainAndTemperatureRisks.isNotBlank())
        assertTrue(model.summarySection.highwayActivityImpact.isNotBlank())
        assertTrue(model.summarySection.recommendedPrecautions.isNotEmpty())
        assertTrue(model.engineeringDisclaimer.contains("do not constitute official MoRTH"))
    }

    @Test
    fun dataBuilderRespectsFahrenheitAndMphAndFlagsSevereConditions() {
        val settings = WeatherIntelligenceSettings(
            temperatureUnit = TemperatureUnit.FAHRENHEIT,
            windSpeedUnit = WindSpeedUnit.MPH
        )
        val model = WeatherReportDataBuilder.build(
            buildRichSnapshot(settings = settings, rainActive = true, highWind = true, wetSite = true)
        )

        assertTrue(model.currentDetails.temperatureText.endsWith("°F"))
        assertTrue(model.currentDetails.windSpeedDirText.contains("mph"))
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, model.screenshotHighwayAdvisory.status)

        val pdfByKey = model.pdfHighwayAdvisories.associateBy { it.key }
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["dbm_laying"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["bc_laying"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["rap_laying"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["tack_coat"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["glass_grid"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["fog_cold_wind_vis"]?.status)
        assertEquals(ReportAdvisoryStatus.NOT_RECOMMENDED, pdfByKey["rain_wet_risk"]?.status)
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
        assertEquals(ReportAdvisoryStatus.UNAVAILABLE, model.screenshotHighwayAdvisory.status)
        assertTrue(model.pdfHighwayAdvisories.all { it.status == ReportAdvisoryStatus.UNAVAILABLE })
    }

    @Test
    fun stylishScreenshotRendererCreatesSingle16By9PngAndShareIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ts = makeTimeMs(2026, Calendar.APRIL, 15, 14, 5)
        val model = WeatherReportDataBuilder.build(buildRichSnapshot(nowMs = ts))

        val pages = WeatherReportImageRenderer.renderReportPages(model)
        assertEquals(1, pages.size)
        val bmp = pages.first()
        assertEquals(1920, bmp.width)
        assertEquals(1080, bmp.height)
        assertEquals(Bitmap.Config.ARGB_8888, bmp.config)

        val pngBytes = ByteArrayOutputStream().use { out ->
            assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        assertTrue(pngBytes.isNotEmpty())

        val files = WeatherReportFileHelper.writeBitmapsToShareCache(context, pages, ts, istTz)
        assertEquals(1, files.size)
        assertEquals("CTECS_Weather_Report_2026-04-15_14-05.png", files.first().name)

        val shareChooser = WeatherReportFileHelper.buildShareIntent(context, files, model)
        assertNotNull(shareChooser)
        @Suppress("DEPRECATION")
        val target = shareChooser!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        assertEquals(Intent.ACTION_SEND, target!!.action)
        assertEquals("image/png", target.type)
        @Suppress("DEPRECATION")
        val uri = target.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        assertNotNull(uri)
        assertEquals("content", uri!!.scheme)

        bmp.recycle()
        files.forEach { it.delete() }
    }

    @Test
    fun officialPdfReportGeneratorProducesSixPageA4PdfAndShareIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ts = makeTimeMs(2026, Calendar.APRIL, 15, 14, 5)
        val model = WeatherReportDataBuilder.build(buildRichSnapshot(nowMs = ts))

        // Verify standardized PDF filename format CTECS_Weather_Report_YYYY-MM-DD_HH-MM.pdf
        val expectedName = WeatherReportFileHelper.generatePdfFilename("NH-44 6-Laning Pkg-II", ts, istTz)
        assertEquals("CTECS_Weather_Report_2026-04-15_14-05.pdf", expectedName)
        val fallbackName = WeatherReportFileHelper.generatePdfFilename("", ts, istTz)
        assertEquals("CTECS_Weather_Report_2026-04-15_14-05.pdf", fallbackName)

        // Generate 6-page A4 PDF
        val report = WeatherPdfReportGenerator.generatePdfReport(context, model, istTz)
        assertEquals(WeatherPdfReportGenerator.TOTAL_PAGES, report.pageCount)
        assertTrue(report.file.exists())
        assertTrue(report.file.name.endsWith(".pdf"))
        assertTrue(report.fileSizeBytes > 0L)
        val pdfBytes = report.file.readBytes()
        val header = String(pdfBytes.copyOfRange(0, minOf(5, pdfBytes.size)), Charsets.US_ASCII)
        val tail = String(pdfBytes.copyOfRange(maxOf(0, pdfBytes.size - 16), pdfBytes.size), Charsets.US_ASCII)
        assertEquals("%PDF-", header)
        assertTrue("PDF should terminate with %%EOF", tail.contains("%%EOF"))

        // Verify all 6 A4 preview bitmaps render cleanly without error
        for (pageIdx in 0 until report.pageCount) {
            val previewBmp = WeatherPdfReportGenerator.renderPreviewPageBitmap(model, pageIdx, targetWidthPx = 595)
            assertEquals(595, previewBmp.width)
            assertEquals(842, previewBmp.height)
            previewBmp.recycle()
        }

        // Verify FileProvider-backed PDF share chooser intent
        val pdfShareChooser = WeatherReportFileHelper.buildPdfShareIntent(context, report.file, model)
        assertNotNull(pdfShareChooser)
        assertEquals(Intent.ACTION_CHOOSER, pdfShareChooser!!.action)
        @Suppress("DEPRECATION")
        val target = pdfShareChooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        assertEquals(Intent.ACTION_SEND, target!!.action)
        assertEquals("application/pdf", target.type)
        @Suppress("DEPRECATION")
        val uri = target.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        assertNotNull(uri)
        assertEquals("content", uri!!.scheme)

        report.file.delete()
    }

    @Test
    fun weatherDashboardHeaderDisplaysBothExportActionsAndOpensDistinctPreviews() {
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

        // Unified single Share button (duplicate top-bar PDF button removed) + existing Weather controls
        composeRule.onNodeWithTag("weather_share_button").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_pdf_report_button").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_dashboard_refresh_button").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_settings_button").assertIsDisplayed()

        // 1. Tap unified Share -> compact 2-option menu -> Screenshot -> Export Options -> Screenshot Preview
        composeRule.onNodeWithTag("weather_share_button").performClick()
        composeRule.onNodeWithTag("weather_share_menu_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_share_option_screenshot").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_share_option_pdf").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_share_option_screenshot").performClick()

        composeRule.onNodeWithTag("weather_export_options_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_include_site_photos_switch").assertIsOff()
        composeRule.onNodeWithTag("weather_export_options_generate").performClick()

        composeRule.waitUntil(timeoutMillis = 8_000L) {
            runCatching {
                composeRule.onNodeWithTag("weather_report_preview_image").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("weather_report_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_filename").assertTextContains(".png", substring = true)
        composeRule.onNodeWithTag("weather_report_share_action").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_save_action").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_close_action").performClick()
        composeRule.onNodeWithTag("weather_report_preview_dialog").assertDoesNotExist()

        // 2. Tap unified Share -> compact 2-option menu -> PDF Report -> Export Options -> 6-page A4 PDF Preview
        composeRule.onNodeWithTag("weather_share_button").performClick()
        composeRule.onNodeWithTag("weather_share_menu_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_share_option_pdf").performClick()

        composeRule.onNodeWithTag("weather_export_options_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_include_site_photos_switch").assertIsOff()
        composeRule.onNodeWithTag("weather_export_options_generate").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            runCatching {
                composeRule.onNodeWithTag("weather_pdf_preview_image").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("weather_pdf_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_pdf_filename").assertTextContains(".pdf", substring = true)
        composeRule.onNodeWithTag("weather_pdf_page_count_badge").assertTextContains("6 Pages", substring = true)
        composeRule.onNodeWithTag("weather_pdf_share_action").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_pdf_save_action").assertIsDisplayed()

        // Navigate PDF pages cleanly and close
        composeRule.onNodeWithTag("weather_pdf_page_tab_3").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_pdf_close_action").performClick()
        composeRule.onNodeWithTag("weather_pdf_preview_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_dashboard_screen").assertIsDisplayed()
    }

    private fun createTempSitePhotoFile(
        context: Context,
        name: String,
        width: Int,
        height: Int,
        fillColor: Int
    ): Pair<File, Uri> {
        val dir = File(context.cacheDir, "test_site_photos").apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(fillColor)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.flush()
        }
        bmp.recycle()
        return file to Uri.fromFile(file)
    }

    @Test
    fun sitePhotoMetadataExtractionPopulatesCameraContextAndNeverInventsGalleryFields() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snapshot = buildRichSnapshot()
        val (camFile, camUri) = createTempSitePhotoFile(context, "cam_surface.jpg", 800, 600, Color.DKGRAY)
        val (galFile, galUri) = createTempSitePhotoFile(context, "gal_plain.jpg", 640, 480, Color.GRAY)

        val camPhoto = WeatherSitePhotoProcessor.extractPhotoMetadata(
            context = context,
            uri = camUri,
            source = WeatherSitePhotoSource.CAMERA,
            snapshot = snapshot,
            localTempFilePath = camFile.absolutePath,
            existingCaption = "DBM laying surface check"
        )
        assertNotNull(camPhoto.capturedAtMs)
        assertEquals("NH-44 6-Laning Pkg-II", camPhoto.projectName)
        assertEquals("12+450", camPhoto.chainageText)
        assertEquals("LHS", camPhoto.sideText)
        assertEquals("28.61390, 77.20900", camPhoto.gpsLocationText)
        assertEquals(800, camPhoto.widthPx)
        assertEquals(600, camPhoto.heightPx)

        // Gallery image with no EXIF date/GPS must NOT invent timestamp, GPS, chainage, or side
        val galPhoto = WeatherSitePhotoProcessor.extractPhotoMetadata(
            context = context,
            uri = galUri,
            source = WeatherSitePhotoSource.GALLERY,
            snapshot = snapshot
        )
        assertNull(galPhoto.capturedAtMs)
        assertNull(galPhoto.gpsLocationText)
        assertNull(galPhoto.chainageText)
        assertNull(galPhoto.sideText)
        assertEquals("NH-44 6-Laning Pkg-II", galPhoto.projectName)

        camFile.delete()
        galFile.delete()
    }

    @Test
    fun screenshotRendererSupportsInlinePhotosAndMultiImageCoordinatedReport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ts = makeTimeMs(2026, Calendar.APRIL, 15, 14, 5)
        val snapshot = buildRichSnapshot(nowMs = ts)
        val model = WeatherReportDataBuilder.build(snapshot)

        val tempFiles = mutableListOf<File>()
        val photos = (1..5).map { idx ->
            val (f, uri) = createTempSitePhotoFile(context, "shot_$idx.jpg", 640, 480, Color.rgb(40 * idx, 80, 120))
            tempFiles.add(f)
            WeatherSitePhoto(
                uri = uri,
                source = WeatherSitePhotoSource.CAMERA,
                caption = "Site check #$idx - Tack coat & dry base",
                capturedAtMs = ts,
                gpsLocationText = "28.45950, 77.02660",
                projectName = "NH-44 6-Laning Pkg-II",
                chainageText = "142+450",
                sideText = "LHS",
                widthPx = 640,
                heightPx = 480
            )
        }

        // 2 photos -> single wide landscape report (1920x1480) with inline Site Photographs section
        val inlinePages = WeatherReportImageRenderer.renderReportPages(model, context, photos.take(2))
        assertEquals(1, inlinePages.size)
        assertEquals(WeatherReportImageRenderer.REPORT_WIDTH, inlinePages.first().width)
        assertEquals(WeatherReportImageRenderer.REPORT_HEIGHT_WITH_INLINE_PHOTOS, inlinePages.first().height)
        inlinePages.forEach { it.recycle() }

        // 5 photos -> coordinated multi-image 16:9 report (Page 1 summary + 2 gallery pages = 3 pages)
        val multiPages = WeatherReportImageRenderer.renderReportPages(model, context, photos)
        assertEquals(3, multiPages.size)
        multiPages.forEach { page ->
            assertEquals(WeatherReportImageRenderer.REPORT_WIDTH, page.width)
            assertEquals(WeatherReportImageRenderer.REPORT_HEIGHT, page.height)
        }

        // Multi-image share intent uses ACTION_SEND_MULTIPLE with all 3 FileProvider content URIs
        val cachedFiles = WeatherReportFileHelper.writeBitmapsToShareCache(context, multiPages, ts, istTz)
        assertEquals(3, cachedFiles.size)
        val shareChooser = WeatherReportFileHelper.buildShareIntent(context, cachedFiles, model)
        assertNotNull(shareChooser)
        @Suppress("DEPRECATION")
        val target = shareChooser!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        assertEquals(Intent.ACTION_SEND_MULTIPLE, target!!.action)
        @Suppress("DEPRECATION")
        val uris = target.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        assertEquals(3, uris?.size)

        multiPages.forEach { it.recycle() }
        cachedFiles.forEach { it.delete() }
        tempFiles.forEach { it.delete() }
    }

    @Test
    fun officialPdfReportAppendsSection9SitePhotoDocumentationWithSmartPagination() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ts = makeTimeMs(2026, Calendar.APRIL, 15, 14, 5)
        val snapshot = buildRichSnapshot(nowMs = ts)
        val model = WeatherReportDataBuilder.build(snapshot)

        val tempFiles = mutableListOf<File>()
        // 1 panoramic photo (16:9 -> 1 per row) + 4 standard 4:3 photos (2 pairs -> 2 rows) = 3 rows -> 2 photo pages (6 + 2 = 8 pages)
        val (wideFile, wideUri) = createTempSitePhotoFile(context, "wide_pano.jpg", 960, 500, Color.rgb(30, 90, 160))
        tempFiles.add(wideFile)
        val sitePhotos = mutableListOf(
            WeatherSitePhoto(
                uri = wideUri,
                source = WeatherSitePhotoSource.CAMERA,
                caption = "Wide carriageway overview before BC laying",
                capturedAtMs = ts,
                gpsLocationText = "28.45950, 77.02660",
                projectName = "NH-44 6-Laning Pkg-II",
                chainageText = "142+450",
                sideText = "LHS",
                widthPx = 960,
                heightPx = 500
            )
        )
        for (i in 1..4) {
            val (f, uri) = createTempSitePhotoFile(context, "std_$i.jpg", 640, 480, Color.rgb(60, 40 * i, 90))
            tempFiles.add(f)
            sitePhotos.add(
                WeatherSitePhoto(
                    uri = uri,
                    source = WeatherSitePhotoSource.GALLERY,
                    caption = "Surface condition check #$i",
                    capturedAtMs = ts,
                    projectName = "NH-44 6-Laning Pkg-II",
                    widthPx = 640,
                    heightPx = 480
                )
            )
        }

        assertEquals(8, WeatherPdfReportGenerator.computeTotalPages(sitePhotos))
        val report = WeatherPdfReportGenerator.generatePdfReport(
            context = context,
            model = model,
            timeZone = istTz,
            sitePhotos = sitePhotos
        )
        assertEquals(8, report.pageCount)
        assertEquals(5, report.sitePhotos.size)
        assertTrue(report.file.exists())
        assertTrue(report.fileSizeBytes > 0L)
        val bytes = report.file.readBytes()
        assertEquals("%PDF-", String(bytes.copyOfRange(0, 5), Charsets.US_ASCII))
        assertTrue(String(bytes.copyOfRange(maxOf(0, bytes.size - 16), bytes.size), Charsets.US_ASCII).contains("%%EOF"))

        // Render Section 9 photo pages directly for preview verification
        for (photoPageIdx in 6 until report.pageCount) {
            val bmp = WeatherPdfReportGenerator.renderPreviewPageBitmap(
                model = model,
                pageIndex = photoPageIdx,
                targetWidthPx = 595,
                context = context,
                sitePhotos = sitePhotos,
                timeZone = istTz
            )
            assertEquals(595, bmp.width)
            assertEquals(842, bmp.height)
            bmp.recycle()
        }

        report.file.delete()
        tempFiles.forEach { it.delete() }
    }

    @Test
    fun weatherExportOptionsManagesToggleCaptionsReorderAndRemoval() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snapshot = buildRichSnapshot()
        val (f1, u1) = createTempSitePhotoFile(context, "ui_1.jpg", 400, 300, Color.BLUE)
        val (f2, u2) = createTempSitePhotoFile(context, "ui_2.jpg", 400, 300, Color.GREEN)
        val initial = listOf(
            WeatherSitePhoto(id = "p1", uri = u1, source = WeatherSitePhotoSource.CAMERA, caption = "First", widthPx = 400, heightPx = 300),
            WeatherSitePhoto(id = "p2", uri = u2, source = WeatherSitePhotoSource.GALLERY, caption = "Second", widthPx = 400, heightPx = 300)
        )
        var proceededWith: List<WeatherSitePhoto>? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WeatherExportOptionsDialog(
                    exportType = WeatherExportType.PDF_REPORT,
                    snapshot = snapshot,
                    onDismiss = {},
                    onProceed = { proceededWith = it },
                    initialIncludeSitePhotos = false,
                    initialSitePhotos = initial
                )
            }
        }

        // OFF by default
        composeRule.onNodeWithTag("weather_include_site_photos_switch").assertIsOff()

        // Turn ON -> reveals Take Photo, Choose from Gallery, count badge, and selected photos list
        composeRule.onNodeWithTag("weather_include_site_photos_switch").performClick()
        composeRule.onNodeWithTag("weather_include_site_photos_switch").assertIsOn()
        composeRule.onNodeWithTag("weather_take_site_photo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_pick_gallery_photos_button").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_site_photos_count_badge", useUnmergedTree = true).assertTextContains("2 Selected", substring = true)

        // Scroll to second photo, move it up (swap order), then remove the second item -> 1 Selected remaining
        composeRule.onNodeWithTag("weather_site_photos_list").performScrollToIndex(1)
        composeRule.onNodeWithTag("weather_photo_up_1").performClick()
        composeRule.onNodeWithTag("weather_site_photos_list").performScrollToIndex(1)
        composeRule.onNodeWithTag("weather_photo_remove_1").performClick()
        composeRule.onNodeWithTag("weather_site_photos_count_badge", useUnmergedTree = true).assertTextContains("1 Selected", substring = true)

        // Edit caption on remaining photo and proceed
        composeRule.onNodeWithTag("weather_site_photos_list").performScrollToIndex(0)
        composeRule.onNodeWithTag("weather_photo_caption_input_0").performTextInput(" Checked")
        composeRule.onNodeWithTag("weather_export_options_generate").performClick()

        assertNotNull(proceededWith)
        assertEquals(1, proceededWith!!.size)
        assertEquals("p2", proceededWith!!.first().id)
        assertTrue(proceededWith!!.first().caption.contains("Checked"))

        f1.delete()
        f2.delete()
    }

    @Test
    fun sharedPhotoPipelineStagesMultipleFormatsAndClassifiesIndividualFailuresWithoutDiscardingHealthyPhotos() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snapshot = buildRichSnapshot()
        val dir = File(context.cacheDir, "test_multi_format").apply { mkdirs() }

        // Create genuine JPEG & PNG files + 1 corrupt file + 1 missing file
        val (jpgFile, jpgUri) = createTempSitePhotoFile(context, "surface_check.jpg", 720, 540, Color.rgb(40, 120, 200))
        val pngFile = File(dir, "tack_coat.png")
        val pngBmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        Canvas(pngBmp).drawColor(Color.rgb(20, 160, 90))
        FileOutputStream(pngFile).use { out ->
            pngBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
        }
        pngBmp.recycle()
        val pngUri = Uri.fromFile(pngFile)

        val corruptFile = File(dir, "corrupt_photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)) }
        val missingFile = File(dir, "deleted_photo.jpg")

        val stagedJpg = WeatherSitePhotoProcessor.stageAndExtractPhotoMetadata(
            context = context,
            uri = jpgUri,
            source = WeatherSitePhotoSource.GALLERY,
            snapshot = snapshot,
            existingCaption = "Existing road surface"
        )
        val stagedPng = WeatherSitePhotoProcessor.stageAndExtractPhotoMetadata(
            context = context,
            uri = pngUri,
            source = WeatherSitePhotoSource.GALLERY,
            snapshot = snapshot,
            existingCaption = "Tack coat verification"
        )
        // Verify original gallery files are staged into private cache and never altered
        assertNotNull(stagedJpg.stagedLocalPath)
        assertNotNull(stagedPng.stagedLocalPath)
        assertTrue(jpgFile.exists())
        assertTrue(pngFile.exists())

        val corruptPhoto = WeatherSitePhoto(
            id = "bad_corrupt",
            uri = Uri.fromFile(corruptFile),
            source = WeatherSitePhotoSource.GALLERY,
            displayName = "corrupt_photo.jpg"
        )
        val missingPhoto = WeatherSitePhoto(
            id = "bad_missing",
            uri = Uri.fromFile(missingFile),
            source = WeatherSitePhotoSource.GALLERY,
            displayName = "deleted_photo.jpg"
        )

        val prep = WeatherSitePhotoProcessor.preparePhotosForExport(
            context = context,
            photos = listOf(stagedJpg, corruptPhoto, stagedPng, missingPhoto)
        )
        // Both healthy photos must succeed while both bad photos are individually classified
        assertEquals(2, prep.prepared.size)
        assertEquals(2, prep.failed.size)
        assertEquals(SitePhotoFailureReason.CORRUPT_IMAGE, prep.failed.first { it.photo.id == "bad_corrupt" }.reason)
        assertEquals(SitePhotoFailureReason.FILE_NOT_FOUND, prep.failed.first { it.photo.id == "bad_missing" }.reason)

        // Generate & validate BOTH Screenshot PNG and Official PDF from the shared prepared photos
        val model = WeatherReportDataBuilder.build(snapshot)
        val screenshotResult = WeatherReportImageRenderer.generateAndValidateScreenshotFiles(
            context = context,
            model = model,
            preparedPhotos = prep.prepared
        )
        assertEquals(1, screenshotResult.pngFiles.size)
        assertEquals(2, screenshotResult.embeddedPhotoCount)
        assertTrue(WeatherReportFileHelper.validatePngFile(screenshotResult.pngFiles.first()))

        val pdfResult = WeatherPdfReportGenerator.generatePdfReportFromPrepared(
            context = context,
            model = model,
            preparedPhotos = prep.prepared,
            timeZone = istTz
        )
        assertEquals(7, pdfResult.pageCount)
        assertEquals(2, pdfResult.embeddedPhotoCount)
        assertTrue(WeatherPdfReportGenerator.validateGeneratedPdfFile(pdfResult.file, expectedPageCount = 7))

        // Cleanup
        WeatherSitePhotoProcessor.cleanupPreparedFiles(prep.prepared)
        WeatherSitePhotoProcessor.cleanupTempFiles(listOf(stagedJpg, stagedPng))
        screenshotResult.pngFiles.forEach { it.delete() }
        pdfResult.file.delete()
        jpgFile.delete()
        pngFile.delete()
        corruptFile.delete()
    }

    @Test
    fun perPhotoRecoveryPanelPreservesHealthyPhotosAndRecoversWhenRemovingFailedPhoto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snapshot = buildRichSnapshot()
        val (goodFile, goodUri) = createTempSitePhotoFile(context, "good_surface.jpg", 640, 480, Color.rgb(30, 140, 210))
        val missingFile = File(context.cacheDir, "missing_nonexistent_photo.jpg")

        val goodPhoto = WeatherSitePhotoProcessor.stageAndExtractPhotoMetadata(
            context = context,
            uri = goodUri,
            source = WeatherSitePhotoSource.CAMERA,
            snapshot = snapshot,
            localTempFilePath = goodFile.absolutePath,
            existingCaption = "Dry DBM base verified"
        )
        val brokenPhoto = WeatherSitePhoto(
            id = "broken_1",
            uri = Uri.fromFile(missingFile),
            source = WeatherSitePhotoSource.GALLERY,
            displayName = "missing_nonexistent_photo.jpg",
            caption = "Missing shot"
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WeatherReportShareDialog(
                    snapshot = snapshot,
                    sitePhotos = listOf(goodPhoto, brokenPhoto),
                    onDismiss = {}
                )
            }
        }

        // Wait for per-photo recovery panel identifying the failed photo without discarding the good photo
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            runCatching {
                composeRule.onNodeWithTag("weather_photo_failure_recovery_panel").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("weather_failed_photo_item_2").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_photo_recovery_retry").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_photo_recovery_remove_failed").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_photo_recovery_continue_without").assertIsDisplayed()

        // Tap Remove Failed -> keeps the 1 healthy photo and renders the validated Screenshot PNG!
        composeRule.onNodeWithTag("weather_photo_recovery_remove_failed").performClick()

        composeRule.waitUntil(timeoutMillis = 8_000L) {
            runCatching {
                composeRule.onNodeWithTag("weather_report_preview_image").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("weather_report_share_action").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_report_save_action").assertIsDisplayed()

        WeatherSitePhotoProcessor.cleanupTempFiles(listOf(goodPhoto))
        goodFile.delete()
    }
}
