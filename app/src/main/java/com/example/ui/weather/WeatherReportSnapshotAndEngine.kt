package com.example.ui.weather

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.model.ActivitySuitabilityAssessment
import com.example.model.ActualSiteMeasurements
import com.example.model.DailyWeatherPoint
import com.example.model.DelayRiskSummary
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
import com.example.morth.MorthWorkActivity
import com.example.morth.ProjectMorthSpecProfile
import com.example.morth.RainAdvisorySummary
import com.example.morth.WeatherActivityCaution
import com.example.morth.WorkCautionStatus
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Immutable point-in-time snapshot captured at the exact moment the user taps Share
 * on the Weather Page. Guarantees 100% consistency across all exported pages, tables, and charts.
 */
data class WeatherReportSnapshot(
    val generatedAtMs: Long,
    val observation: WeatherObservation?,
    val weatherUiState: WeatherUiState,
    val forecastBundle: WeatherForecastBundle?,
    val is24HourFormat: Boolean,
    val settings: WeatherIntelligenceSettings,
    val liveHighwayLocation: LiveHighwayLocationSnapshot,
    val resolvedLocationName: String,
    val activeProjectName: String,
    val activeProjectId: String,
    val siteMeasurements: ActualSiteMeasurements,
    val rainAdvisory: RainAdvisorySummary?,
    val activityWorkCautions: List<WeatherActivityCaution>,
    val assessments: List<ActivitySuitabilityAssessment>,
    val delayRiskSummary: DelayRiskSummary,
    val actionableAlerts: List<WeatherAlertItem>,
    val projectMorthProfile: ProjectMorthSpecProfile
)

enum class ReportAdvisoryStatus(val label: String) {
    SUITABLE("Suitable"),
    CAUTION("Caution"),
    NOT_RECOMMENDED("Not Recommended"),
    UNAVAILABLE("N/A")
}

data class WeatherReportHighwayAdvisoryItem(
    val key: String,
    val title: String,
    val status: ReportAdvisoryStatus,
    val reason: String
)

data class WeatherReportProjectInfo(
    val projectName: String,
    val projectId: String,
    val gpsLocationText: String,
    val locationName: String,
    val chainageText: String,
    val sideText: String,
    val reportDateTimeText: String,
    val observationLocationText: String,
    val dataSourceText: String,
    val observationTimeText: String,
    val lastUpdatedText: String,
    val forecastPeriodText: String,
    val statusBadge: String,
    val morthRevisionLabel: String,
    val bituminousProfileLabel: String,
    val siteSurfaceTempText: String
)

data class WeatherReportCurrentDetails(
    val hasObservation: Boolean,
    val statusHeadline: String,
    val temperatureText: String,
    val condition: WeatherConditionType,
    val conditionLabel: String,
    val isDay: Boolean,
    val isHeavyRain: Boolean,
    val feelsLikeText: String,
    val todayMinMaxText: String,
    val humidityText: String,
    val windSpeedDirText: String,
    val windGustsText: String,
    val pressureText: String,
    val visibilityText: String,
    val cloudCoverText: String,
    val uvIndexText: String,
    val uvRiskLevel: String,
    val dewPointText: String,
    val rainProbText: String,
    val expectedRainfallText: String,
    val alerts: List<WeatherAlertItem>
)

data class WeatherReportRainSummary(
    val statusBadge: String,
    val currentRainfallStatus: String,
    val rainProbabilityText: String,
    val expectedRainfallText: String,
    val startStopEstimateText: String,
    val recentRainfallText: String,
    val dailyRainfallSummaryText: String,
    val rainAlertText: String?,
    val isSevereOrActive: Boolean
)

data class WeatherReportSunAtmosphere(
    val sunriseText: String,
    val sunsetText: String,
    val moonriseText: String,
    val moonsetText: String,
    val daylightDurationText: String,
    val uvIndexText: String,
    val uvRiskLevel: String,
    val dewPointText: String,
    val pressureText: String,
    val visibilityText: String,
    val cloudCoverText: String,
    val sunProgressFraction: Float?
)

data class WeatherReportHourlyRow(
    val epochMs: Long,
    val timeLabel: String,
    val condition: WeatherConditionType,
    val conditionLabel: String,
    val isDay: Boolean,
    val isHeavyRain: Boolean,
    val tempC: Double,
    val feelsLikeC: Double,
    val tempText: String,
    val feelsLikeText: String,
    val rainProbPercent: Int,
    val rainfallMm: Double,
    val rainfallText: String,
    val windSpeedKmh: Double,
    val windGustsKmh: Double,
    val windText: String,
    val humidityPercent: Int,
    val humidityText: String,
    val cloudCoverPercent: Int?,
    val cloudCoverText: String
)

data class WeatherReportDailyRow(
    val dateEpochMs: Long,
    val dayIndexFromToday: Int,
    val dateDayLabel: String,
    val condition: WeatherConditionType,
    val conditionLabel: String,
    val minTempC: Double,
    val maxTempC: Double,
    val minTempText: String,
    val maxTempText: String,
    val rainProbPercent: Int,
    val rainfallMm: Double,
    val rainfallText: String,
    val windText: String,
    val humidityText: String,
    val warningText: String,
    val confidenceLabel: String
)

data class WeatherReportSummarySection(
    val overallWeatherCondition: String,
    val expectedWeatherChanges: String,
    val rainAndTemperatureRisks: String,
    val highwayActivityImpact: String,
    val recommendedPrecautions: List<String>
)

data class WeatherReportDataModel(
    val snapshot: WeatherReportSnapshot,
    val projectInfo: WeatherReportProjectInfo,
    val currentDetails: WeatherReportCurrentDetails,
    val rainSummary: WeatherReportRainSummary,
    val sunAtmosphere: WeatherReportSunAtmosphere,
    val hourlyRows: List<WeatherReportHourlyRow>,
    val chartHours: List<WeatherReportHourlyRow>,
    val dailyRows: List<WeatherReportDailyRow>,
    val highwayAdvisories: List<WeatherReportHighwayAdvisoryItem>,
    val pdfHighwayAdvisories: List<WeatherReportHighwayAdvisoryItem>,
    val screenshotHighwayAdvisory: WeatherReportHighwayAdvisoryItem,
    val summarySection: WeatherReportSummarySection,
    val reportId: String,
    val engineeringDisclaimer: String,
    val pageCount: Int
)

/**
 * Transforms an immutable [WeatherReportSnapshot] into a verified, null-safe [WeatherReportDataModel].
 * Strictly enforces:
 * - Never fabricates missing telemetry (displays "N/A").
 * - Uses consistent units from active Weather settings.
 * - Clearly distinguishes current observations from forecast projections.
 * - Grounds Highway Maintenance Weather Advisory in actual conditions & configured project specs.
 */
object WeatherReportDataBuilder {

    const val ENGINEERING_DISCLAIMER =
        "Advisory Notice: Weather assessments are engineering decision-support based on current telemetry and configured project settings. They do not constitute official MoRTH/IRC or project acceptance criteria; verify actual pavement temperature, dryness, and obtain Engineer-in-Charge approval on site."

    fun build(snapshot: WeatherReportSnapshot): WeatherReportDataModel {
        val obs = snapshot.observation
        val bundle = snapshot.forecastBundle
        val tempUnit = snapshot.settings.temperatureUnit
        val windUnit = snapshot.settings.windSpeedUnit
        val tz = bundle?.resolvedTimeZone() ?: TimeZone.getDefault()

        val timeFmt = SimpleDateFormat(if (snapshot.is24HourFormat) "HH:mm" else "h:mm a", Locale.US).apply {
            timeZone = tz
        }
        val dateTimeFmt = SimpleDateFormat(
            if (snapshot.is24HourFormat) "dd MMM yyyy, HH:mm" else "dd MMM yyyy, h:mm a",
            Locale.US
        ).apply {
            timeZone = tz
        }
        val dayDateFmt = SimpleDateFormat("EEE, dd MMM", Locale.US).apply {
            timeZone = tz
        }

        val upcoming24h = bundle?.next24Hours(snapshot.generatedAtMs).orEmpty()
        val allDays = bundle?.daily.orEmpty().take(10)

        // Status badge matching WeatherDashboardScreen logic
        val isOffline = snapshot.weatherUiState is WeatherUiState.Unavailable
        val staleMs = snapshot.settings.staleDataThresholdMinutes.toLong() * 60_000L
        val isStale = obs != null && !obs.isFreshAt(snapshot.generatedAtMs, staleMs)
        val statusBadge = when {
            obs == null && snapshot.weatherUiState is WeatherUiState.WaitingForGps -> "WAITING FOR GPS"
            obs == null -> "OFFLINE"
            isOffline -> "CACHED"
            isStale -> "STALE"
            else -> "LIVE"
        }

        val projectInfo = buildProjectInfo(
            snapshot = snapshot,
            obs = obs,
            bundle = bundle,
            allDays = allDays,
            upcoming24h = upcoming24h,
            dateTimeFmt = dateTimeFmt,
            timeFmt = timeFmt,
            statusBadge = statusBadge
        )

        val currentDetails = buildCurrentDetails(
            snapshot = snapshot,
            obs = obs,
            bundle = bundle,
            upcoming24h = upcoming24h,
            tempUnit = tempUnit,
            windUnit = windUnit
        )

        val rainSummary = buildRainSummary(
            snapshot = snapshot,
            obs = obs,
            bundle = bundle,
            upcoming24h = upcoming24h,
            allDays = allDays,
            timeFmt = timeFmt
        )

        val sunAtmosphere = buildSunAtmosphere(
            obs = obs,
            todayDaily = allDays.firstOrNull(),
            nowMs = snapshot.generatedAtMs,
            tempUnit = tempUnit,
            timeFmt = timeFmt
        )

        val chartHours = upcoming24h.take(24).map { pt ->
            mapHourlyRow(pt, tempUnit, windUnit, snapshot.is24HourFormat)
        }
        val hourlyRows = chartHours.take(12)

        val dailyRows = buildDailyRows(
            allDays = allDays,
            allHourly = bundle?.hourly.orEmpty(),
            tz = tz,
            tempUnit = tempUnit,
            windUnit = windUnit,
            dayDateFmt = dayDateFmt
        )

        val advisories = buildHighwayAdvisories(
            snapshot = snapshot,
            obs = obs,
            upcoming24h = upcoming24h,
            rainSummary = rainSummary
        )

        val pdfAdvisories = buildPdfSectionFiveAdvisories(
            advisories = advisories,
            obs = obs,
            upcoming24h = upcoming24h,
            site = snapshot.siteMeasurements,
            windUnit = windUnit
        )

        val screenshotAdvisory = buildScreenshotHighwayAdvisory(
            obs = obs,
            rainSummary = rainSummary,
            advisories = advisories
        )

        val summarySection = buildSummarySection(
            obs = obs,
            currentDetails = currentDetails,
            rainSummary = rainSummary,
            upcoming24h = upcoming24h,
            dailyRows = dailyRows,
            pdfAdvisories = pdfAdvisories,
            tempUnit = tempUnit,
            timeFmt = timeFmt
        )

        val reportIdFmt = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).apply { timeZone = tz }
        val reportId = "CTECS-WMR-${reportIdFmt.format(Date(snapshot.generatedAtMs))}"

        // Share Screenshot is always a single minimal, high-clarity 16:9 landscape visual summary.
        val pageCount = 1

        return WeatherReportDataModel(
            snapshot = snapshot,
            projectInfo = projectInfo,
            currentDetails = currentDetails,
            rainSummary = rainSummary,
            sunAtmosphere = sunAtmosphere,
            hourlyRows = hourlyRows,
            chartHours = chartHours,
            dailyRows = dailyRows,
            highwayAdvisories = advisories,
            pdfHighwayAdvisories = pdfAdvisories,
            screenshotHighwayAdvisory = screenshotAdvisory,
            summarySection = summarySection,
            reportId = reportId,
            engineeringDisclaimer = ENGINEERING_DISCLAIMER,
            pageCount = pageCount
        )
    }

    fun formatUvRiskLevel(uvIndex: Double?): String {
        val uv = uvIndex?.takeIf { it.isFinite() && it >= 0.0 } ?: return "N/A"
        return when {
            uv < 3.0 -> "Low"
            uv < 6.0 -> "Moderate"
            uv < 8.0 -> "High"
            uv < 11.0 -> "Very High"
            else -> "Extreme"
        }
    }

    fun formatDaylightDuration(sunriseMs: Long?, sunsetMs: Long?): String {
        if (sunriseMs == null || sunsetMs == null || sunsetMs <= sunriseMs) return "N/A"
        val totalMinutes = ((sunsetMs - sunriseMs) / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return "${hours}h ${mins}m"
    }

    fun formatRainfallMm(mm: Double?): String {
        val v = mm?.takeIf { it.isFinite() && it >= 0.0 } ?: return "N/A"
        return when {
            v < 0.05 -> "0.0 mm"
            v < 10.0 -> String.format(Locale.US, "%.1f mm", v)
            else -> String.format(Locale.US, "%.0f mm", v)
        }
    }

    fun formatTempPrecise(tempC: Double?, unit: TemperatureUnit): String {
        val v = tempC?.takeIf { it.isFinite() } ?: return "N/A"
        val converted = if (unit == TemperatureUnit.FAHRENHEIT) (v * 9.0 / 5.0) + 32.0 else v
        return String.format(Locale.US, "%.1f%s", converted, unit.symbol)
    }

    private fun buildProjectInfo(
        snapshot: WeatherReportSnapshot,
        obs: WeatherObservation?,
        bundle: WeatherForecastBundle?,
        allDays: List<DailyWeatherPoint>,
        upcoming24h: List<HourlyWeatherPoint>,
        dateTimeFmt: SimpleDateFormat,
        timeFmt: SimpleDateFormat,
        statusBadge: String
    ): WeatherReportProjectInfo {
        val hw = snapshot.liveHighwayLocation
        val projectName = snapshot.activeProjectName.trim()
            .ifBlank { hw.roadOrProjectName.trim() }
            .ifBlank { "N/A" }
        val projectId = snapshot.activeProjectId.trim().ifBlank { "N/A" }

        val locName = snapshot.resolvedLocationName.trim()
            .ifBlank { hw.gpsLocationName.trim() }
            .ifBlank { obs?.locationName?.trim().orEmpty() }
            .ifBlank { "N/A" }

        val gpsText = when {
            hw.latitude != null && hw.longitude != null -> {
                val base = String.format(Locale.US, "%.5f, %.5f", hw.latitude, hw.longitude)
                if (hw.isGpsLive) base else "$base (Last Known)"
            }
            else -> "N/A"
        }

        val chainageText = when {
            hw.currentChainageText.isNotBlank() && hw.isChainageStale -> "${hw.currentChainageText} (Stale)"
            hw.currentChainageText.isNotBlank() -> hw.currentChainageText
            else -> "N/A"
        }

        // Only display LHS/RHS when reliable (non-blank and not stale/unverified)
        val sideText = when {
            hw.sideOfRoad.isNotBlank() && !hw.isChainageStale -> hw.sideOfRoad
            hw.sideOfRoad.isNotBlank() && hw.isChainageStale -> "${hw.sideOfRoad} (Unverified)"
            else -> "N/A"
        }

        val obsLocText = when {
            obs != null && (abs(obs.latitude) > 0.0001 || abs(obs.longitude) > 0.0001) -> {
                val coords = String.format(Locale.US, "%.4f, %.4f", obs.latitude, obs.longitude)
                if (obs.locationName.isNotBlank()) "${obs.locationName} ($coords)"
                else if (locName != "N/A") "$locName ($coords)"
                else coords
            }
            locName != "N/A" -> locName
            else -> "N/A"
        }

        val dataSource = obs?.source?.ifBlank { null } ?: bundle?.source?.ifBlank { null } ?: "N/A"
        val obsTime = obs?.observedAtMs?.takeIf { it > 0L }?.let { dateTimeFmt.format(Date(it)) } ?: "N/A"
        val lastUpdated = (bundle?.fetchedAtMs ?: obs?.fetchedAtMs)?.takeIf { it > 0L }
            ?.let { "${timeFmt.format(Date(it))} (${obs?.freshnessDescription(snapshot.generatedAtMs) ?: ""})".trim().removeSuffix("()") }
            ?: "N/A"

        val forecastPeriod = when {
            allDays.isNotEmpty() && upcoming24h.isNotEmpty() ->
                "Next ${upcoming24h.size}h hourly · ${allDays.size}-day extended"
            upcoming24h.isNotEmpty() -> "Next ${upcoming24h.size}h hourly"
            allDays.isNotEmpty() -> "${allDays.size}-day extended"
            else -> "N/A"
        }

        val morthRev = snapshot.projectMorthProfile.selectedRevision.shortLabel
        val bitCfg = snapshot.settings.bituminousConfig
        val bitLabel = "${bitCfg.resolvedWorkCategoryShortLabel} · ${bitCfg.resolvedBinderLabel}"
        val siteSurfTemp = snapshot.siteMeasurements.pavementSurfaceTempC
            ?.takeIf { it.isFinite() }
            ?.let { String.format(Locale.US, "%.1f°C (Measured)", it) }
            ?: "Not Verified on Site"

        return WeatherReportProjectInfo(
            projectName = projectName,
            projectId = projectId,
            gpsLocationText = gpsText,
            locationName = locName,
            chainageText = chainageText,
            sideText = sideText,
            reportDateTimeText = dateTimeFmt.format(Date(snapshot.generatedAtMs)),
            observationLocationText = obsLocText,
            dataSourceText = dataSource,
            observationTimeText = obsTime,
            lastUpdatedText = lastUpdated,
            forecastPeriodText = forecastPeriod,
            statusBadge = statusBadge,
            morthRevisionLabel = morthRev,
            bituminousProfileLabel = bitLabel,
            siteSurfaceTempText = siteSurfTemp
        )
    }

    private fun buildCurrentDetails(
        snapshot: WeatherReportSnapshot,
        obs: WeatherObservation?,
        bundle: WeatherForecastBundle?,
        upcoming24h: List<HourlyWeatherPoint>,
        tempUnit: TemperatureUnit,
        windUnit: WindSpeedUnit
    ): WeatherReportCurrentDetails {
        val alerts = buildList {
            if (snapshot.settings.weatherAlertsEnabled) {
                val combined = snapshot.actionableAlerts + bundle?.alerts.orEmpty()
                val seen = LinkedHashSet<String>()
                combined.filter { a ->
                    val k = "${a.category.lowercase(Locale.US)}|${a.title.lowercase(Locale.US)}"
                    a.title.isNotBlank() && seen.add(k)
                }.sortedByDescending { it.severity.ordinal }.forEach(::add)
            }
        }

        if (obs == null) {
            val headline = when (snapshot.weatherUiState) {
                WeatherUiState.WaitingForGps -> "Waiting for GPS lock — live weather unavailable"
                is WeatherUiState.Unavailable -> snapshot.weatherUiState.reason.ifBlank { "Offline — weather data unavailable" }
                is WeatherUiState.Loading -> "Updating live weather…"
                is WeatherUiState.Available -> "Weather unavailable"
            }
            return WeatherReportCurrentDetails(
                hasObservation = false,
                statusHeadline = headline,
                temperatureText = "N/A",
                condition = WeatherConditionType.PARTLY_CLOUDY,
                conditionLabel = "Unavailable",
                isDay = true,
                isHeavyRain = false,
                feelsLikeText = "N/A",
                todayMinMaxText = "N/A",
                humidityText = "N/A",
                windSpeedDirText = "N/A",
                windGustsText = "N/A",
                pressureText = "N/A",
                visibilityText = "N/A",
                cloudCoverText = "N/A",
                uvIndexText = "N/A",
                uvRiskLevel = "N/A",
                dewPointText = "N/A",
                rainProbText = "N/A",
                expectedRainfallText = "N/A",
                alerts = alerts
            )
        }

        val todayDaily = bundle?.daily?.firstOrNull()
        val minC = obs.todayMinTempC ?: todayDaily?.minTempC
        val maxC = obs.todayMaxTempC ?: todayDaily?.maxTempC
        val minMaxText = if (minC != null && maxC != null) {
            "${tempUnit.format(minC)} / ${tempUnit.format(maxC)}"
        } else "N/A"

        val rainProb = obs.rainProbabilityPercent ?: upcoming24h.firstOrNull()?.rainProbabilityPercent
        val rainProbText = rainProb?.let { "${it.coerceIn(0, 100)}%" } ?: "N/A"
        val expectedRainMm = obs.precipitationMm ?: upcoming24h.firstOrNull()?.precipitationMm

        val uvRisk = formatUvRiskLevel(obs.uvIndex)
        val uvText = obs.uvIndex?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { String.format(Locale.US, "%.1f (%s)", it, uvRisk) } ?: "N/A"

        return WeatherReportCurrentDetails(
            hasObservation = true,
            statusHeadline = "Live Observation",
            temperatureText = obs.formatTemperature(tempUnit),
            condition = obs.visualCondition,
            conditionLabel = obs.conditionLabel,
            isDay = obs.isDay,
            isHeavyRain = obs.isHeavyRain,
            feelsLikeText = obs.formatFeelsLike(tempUnit),
            todayMinMaxText = minMaxText,
            humidityText = if (obs.humidityPercent in 0..100) "${obs.humidityPercent}%" else "N/A",
            windSpeedDirText = if (obs.windSpeedKmh.isFinite() && obs.windSpeedKmh >= 0.0) {
                "${windUnit.format(obs.windSpeedKmh)} ${obs.windDirectionCompass} (${obs.windDirectionDegrees}°)"
            } else "N/A",
            windGustsText = obs.windGustsKmh?.takeIf { it.isFinite() && it >= 0.0 }?.let { windUnit.format(it) } ?: "N/A",
            pressureText = obs.pressureHpa?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { String.format(Locale.US, "%.0f hPa", it) } ?: "N/A",
            visibilityText = obs.visibilityKm?.takeIf { it.isFinite() && it >= 0.0 }
                ?.let { String.format(Locale.US, "%.1f km", it) } ?: "N/A",
            cloudCoverText = obs.cloudCoverPercent?.let { "${it.coerceIn(0, 100)}%" } ?: "N/A",
            uvIndexText = uvText,
            uvRiskLevel = uvRisk,
            dewPointText = formatTempPrecise(obs.dewPointC, tempUnit),
            rainProbText = rainProbText,
            expectedRainfallText = formatRainfallMm(expectedRainMm),
            alerts = alerts
        )
    }

    private fun buildRainSummary(
        snapshot: WeatherReportSnapshot,
        obs: WeatherObservation?,
        bundle: WeatherForecastBundle?,
        upcoming24h: List<HourlyWeatherPoint>,
        allDays: List<DailyWeatherPoint>,
        timeFmt: SimpleDateFormat
    ): WeatherReportRainSummary {
        if (obs == null && upcoming24h.isEmpty()) {
            return WeatherReportRainSummary(
                statusBadge = "N/A",
                currentRainfallStatus = "Unavailable — no active weather telemetry",
                rainProbabilityText = "N/A",
                expectedRainfallText = "N/A",
                startStopEstimateText = "N/A",
                recentRainfallText = "N/A",
                dailyRainfallSummaryText = "N/A",
                rainAlertText = null,
                isSevereOrActive = false
            )
        }

        val advisory = snapshot.rainAdvisory
        val currentRainMm = obs?.precipitationMm ?: 0.0
        val activeRain = obs != null && (
            obs.condition == WeatherConditionType.RAINY ||
                obs.condition == WeatherConditionType.THUNDERSTORM ||
                currentRainMm >= 0.2
            )
        val heavyRain = (obs?.isHeavyRain == true) || upcoming24h.take(12).any { it.isHeavyRain }

        val next12h = upcoming24h.take(12)
        val next24hRainSum = upcoming24h.sumOf { it.precipitationMm.coerceAtLeast(0.0) }
        val peakProb = maxOf(
            obs?.rainProbabilityPercent ?: 0,
            next12h.maxOfOrNull { it.rainProbabilityPercent } ?: 0
        ).coerceIn(0, 100)

        val rainHours = next12h.filter {
            it.rainProbabilityPercent >= 35 ||
                it.precipitationMm >= 0.2 ||
                it.condition == WeatherConditionType.RAINY ||
                it.condition == WeatherConditionType.THUNDERSTORM
        }

        val statusBadge = when {
            heavyRain -> "HEAVY RAIN RISK"
            activeRain -> "ACTIVE RAIN"
            advisory != null || peakProb >= 40 -> "RAIN EXPECTED"
            peakProb >= 20 -> "LOW RAIN CHANCE"
            else -> "DRY / CLEAR"
        }

        val currentStatus = when {
            heavyRain && activeRain -> String.format(Locale.US, "Heavy rain active (%.1f mm/h)", currentRainMm)
            activeRain -> String.format(Locale.US, "Rain active now (%.1f mm/h)", currentRainMm)
            advisory != null -> advisory.headline
            peakProb >= 20 -> "Dry now · Up to $peakProb% chance in next 12h"
            else -> "Dry conditions observed · No immediate rain"
        }

        val startStopText = when {
            advisory?.durationLabel != null -> "${advisory.expectedTimeLabel} (${advisory.durationLabel})"
            activeRain -> {
                val endHour = next12h.firstOrNull {
                    it.precipitationMm < 0.1 && it.rainProbabilityPercent < 30
                }
                if (endHour != null) "Ongoing · Est. clearing around ${timeFmt.format(Date(endHour.epochMs))}"
                else "Ongoing · Monitor radar for clearing"
            }
            rainHours.isNotEmpty() -> {
                val start = timeFmt.format(Date(rainHours.first().epochMs))
                val end = timeFmt.format(Date(rainHours.last().epochMs + 3_600_000L))
                "Est. $start – $end (${rainHours.size}h window)"
            }
            upcoming24h.isNotEmpty() -> "No significant rain window in next 12h"
            else -> "N/A"
        }

        // Recent rainfall ONLY from real past hours already present in existing fetched bundle (never fabricated)
        val refMs = obs?.observedAtMs ?: snapshot.generatedAtMs
        val pastTodayHours = bundle?.hourly.orEmpty().filter { pt ->
            pt.epochMs < refMs && (refMs - pt.epochMs) <= 24L * 3_600_000L
        }
        val recentRainfallText = if (pastTodayHours.isNotEmpty()) {
            val pastSum = pastTodayHours.sumOf { it.precipitationMm.coerceAtLeast(0.0) }
            String.format(Locale.US, "%.1f mm (past %dh in feed)", pastSum, pastTodayHours.size)
        } else {
            "N/A"
        }

        val dailyRainSummary = if (allDays.isNotEmpty()) {
            val todayMm = allDays.first().precipitationSumMm
            val weekMm = allDays.sumOf { it.precipitationSumMm }
            val wetDays = allDays.count { it.rainProbabilityPercent >= 40 || it.precipitationSumMm >= 1.0 }
            String.format(Locale.US, "Today %.1f mm · %d-day total %.1f mm (%d wet days)", todayMm, allDays.size, weekMm, wetDays)
        } else {
            "N/A"
        }

        val rainAlert = when {
            heavyRain -> "Heavy rain warning: Halt bituminous laying, tack/prime coat & road marking; protect milled box drainage."
            obs?.condition == WeatherConditionType.THUNDERSTORM -> "Thunderstorm alert: Suspend exposed highway works immediately."
            advisory != null -> advisory.workCaution
            else -> null
        }

        return WeatherReportRainSummary(
            statusBadge = statusBadge,
            currentRainfallStatus = currentStatus,
            rainProbabilityText = "$peakProb% (peak 12h)",
            expectedRainfallText = String.format(Locale.US, "%.1f mm (next 24h)", maxOf(currentRainMm, next24hRainSum)),
            startStopEstimateText = startStopText,
            recentRainfallText = recentRainfallText,
            dailyRainfallSummaryText = dailyRainSummary,
            rainAlertText = rainAlert,
            isSevereOrActive = activeRain || heavyRain || advisory != null
        )
    }

    private fun buildSunAtmosphere(
        obs: WeatherObservation?,
        todayDaily: DailyWeatherPoint?,
        nowMs: Long,
        tempUnit: TemperatureUnit,
        timeFmt: SimpleDateFormat
    ): WeatherReportSunAtmosphere {
        val sunriseMs = obs?.sunriseMs ?: todayDaily?.sunriseMs
        val sunsetMs = obs?.sunsetMs ?: todayDaily?.sunsetMs
        val sunriseText = sunriseMs?.let { timeFmt.format(Date(it)) } ?: "N/A"
        val sunsetText = sunsetMs?.let { timeFmt.format(Date(it)) } ?: "N/A"
        val daylightText = formatDaylightDuration(sunriseMs, sunsetMs)

        val sunProgress = if (sunriseMs != null && sunsetMs != null && sunsetMs > sunriseMs) {
            ((nowMs - sunriseMs).toFloat() / (sunsetMs - sunriseMs).toFloat()).coerceIn(0f, 1f)
        } else null

        val uv = obs?.uvIndex ?: todayDaily?.uvIndexMax
        val uvRisk = formatUvRiskLevel(uv)
        val uvText = uv?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A"

        return WeatherReportSunAtmosphere(
            sunriseText = sunriseText,
            sunsetText = sunsetText,
            moonriseText = "N/A", // Not provided by Open-Meteo feed — never fabricated
            moonsetText = "N/A",
            daylightDurationText = daylightText,
            uvIndexText = uvText,
            uvRiskLevel = uvRisk,
            dewPointText = formatTempPrecise(obs?.dewPointC, tempUnit),
            pressureText = obs?.pressureHpa?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { String.format(Locale.US, "%.0f hPa", it) } ?: "N/A",
            visibilityText = obs?.visibilityKm?.takeIf { it.isFinite() && it >= 0.0 }
                ?.let { String.format(Locale.US, "%.1f km", it) } ?: "N/A",
            cloudCoverText = obs?.cloudCoverPercent?.let { "${it.coerceIn(0, 100)}%" } ?: "N/A",
            sunProgressFraction = sunProgress
        )
    }

    private fun mapHourlyRow(
        pt: HourlyWeatherPoint,
        tempUnit: TemperatureUnit,
        windUnit: WindSpeedUnit,
        is24HourFormat: Boolean
    ): WeatherReportHourlyRow {
        val h = ((pt.localHourOfDay % 24) + 24) % 24
        val timeLabel = if (is24HourFormat) {
            String.format(Locale.US, "%02d:00", h)
        } else {
            pt.formatCompactHourAmPm()
        }
        return WeatherReportHourlyRow(
            epochMs = pt.epochMs,
            timeLabel = timeLabel,
            condition = pt.visualCondition,
            conditionLabel = pt.conditionLabel,
            isDay = pt.isDay,
            isHeavyRain = pt.isHeavyRain,
            tempC = pt.temperatureC,
            feelsLikeC = pt.feelsLikeC,
            tempText = tempUnit.format(pt.temperatureC),
            feelsLikeText = tempUnit.format(pt.feelsLikeC),
            rainProbPercent = pt.rainProbabilityPercent.coerceIn(0, 100),
            rainfallMm = pt.precipitationMm.coerceAtLeast(0.0),
            rainfallText = formatRainfallMm(pt.precipitationMm),
            windSpeedKmh = pt.windSpeedKmh.coerceAtLeast(0.0),
            windGustsKmh = pt.windGustsKmh.coerceAtLeast(pt.windSpeedKmh),
            windText = "${windUnit.format(pt.windSpeedKmh)} ${pt.windDirectionCompass}",
            humidityPercent = pt.humidityPercent.coerceIn(0, 100),
            humidityText = if (pt.humidityPercent in 0..100) "${pt.humidityPercent}%" else "N/A",
            cloudCoverPercent = pt.cloudCoverPercent?.coerceIn(0, 100),
            cloudCoverText = pt.cloudCoverPercent?.let { "${it.coerceIn(0, 100)}%" } ?: "N/A"
        )
    }

    private fun buildDailyRows(
        allDays: List<DailyWeatherPoint>,
        allHourly: List<HourlyWeatherPoint>,
        tz: TimeZone,
        tempUnit: TemperatureUnit,
        windUnit: WindSpeedUnit,
        dayDateFmt: SimpleDateFormat
    ): List<WeatherReportDailyRow> {
        // Compute genuine per-day average humidity strictly where hourly data covers that calendar date
        val humidityByDayKey = HashMap<Int, List<Int>>()
        val cal = Calendar.getInstance(tz)
        allHourly.forEach { pt ->
            cal.timeInMillis = pt.epochMs
            val key = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
            if (pt.humidityPercent in 0..100) {
                humidityByDayKey[key] = (humidityByDayKey[key] ?: emptyList()) + pt.humidityPercent
            }
        }

        return allDays.map { day ->
            cal.timeInMillis = day.dateEpochMs
            val key = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
            val humValues = humidityByDayKey[key]
            val humText = if (!humValues.isNullOrEmpty()) {
                "${humValues.average().roundToInt()}%"
            } else {
                "N/A"
            }

            val warning = when {
                day.condition == WeatherConditionType.THUNDERSTORM -> "Storm Warning"
                day.precipitationSumMm >= 20.0 -> "Heavy Rain"
                day.windSpeedMaxKmh >= 40.0 || day.windGustsMaxKmh >= 55.0 -> "Strong Wind"
                day.maxTempC >= 42.0 -> "Extreme Heat"
                day.minTempC <= 8.0 -> "Cold Alert"
                day.rainProbabilityPercent >= 65 -> "High Rain Risk"
                else -> "Normal"
            }

            WeatherReportDailyRow(
                dateEpochMs = day.dateEpochMs,
                dayIndexFromToday = day.dayIndexFromToday,
                dateDayLabel = if (day.dayIndexFromToday == 0) {
                    "Today (${dayDateFmt.format(Date(day.dateEpochMs))})"
                } else {
                    dayDateFmt.format(Date(day.dateEpochMs))
                },
                condition = day.condition,
                conditionLabel = day.conditionLabel,
                minTempC = day.minTempC,
                maxTempC = day.maxTempC,
                minTempText = tempUnit.format(day.minTempC),
                maxTempText = tempUnit.format(day.maxTempC),
                rainProbPercent = day.rainProbabilityPercent.coerceIn(0, 100),
                rainfallMm = day.precipitationSumMm.coerceAtLeast(0.0),
                rainfallText = formatRainfallMm(day.precipitationSumMm),
                windText = "${windUnit.format(day.windSpeedMaxKmh)} ${day.windDirectionCompass}",
                humidityText = humText,
                warningText = warning,
                confidenceLabel = day.forecastConfidence.label
            )
        }
    }

    private fun buildHighwayAdvisories(
        snapshot: WeatherReportSnapshot,
        obs: WeatherObservation?,
        upcoming24h: List<HourlyWeatherPoint>,
        rainSummary: WeatherReportRainSummary
    ): List<WeatherReportHighwayAdvisoryItem> {
        val cautionMap = snapshot.activityWorkCautions.associateBy { it.activity }
        val next3h = upcoming24h.take(3)
        val site = snapshot.siteMeasurements

        fun mapCautionStatus(status: WorkCautionStatus?): ReportAdvisoryStatus = when (status) {
            WorkCautionStatus.RECOMMENDED -> ReportAdvisoryStatus.SUITABLE
            WorkCautionStatus.CAUTION -> ReportAdvisoryStatus.CAUTION
            WorkCautionStatus.NOT_RECOMMENDED -> ReportAdvisoryStatus.NOT_RECOMMENDED
            null -> ReportAdvisoryStatus.UNAVAILABLE
        }

        fun evaluateOrLookup(activity: MorthWorkActivity): WeatherActivityCaution {
            return cautionMap[activity] ?: MorthComplianceEngine.evaluateSingleActivityCaution(
                activity = activity,
                observation = obs,
                upcomingHours = next3h,
                siteMeasurements = site,
                profile = snapshot.projectMorthProfile,
                projectName = snapshot.activeProjectName,
                bituminousConfig = snapshot.settings.bituminousConfig
            )
        }

        val dbm = evaluateOrLookup(MorthWorkActivity.DBM_LAYING)
        val bc = evaluateOrLookup(MorthWorkActivity.BC_LAYING)
        val milling = evaluateOrLookup(MorthWorkActivity.MILLING)
        val tack = evaluateOrLookup(MorthWorkActivity.TACK_COAT)
        val glassGrid = evaluateOrLookup(MorthWorkActivity.GLASS_GRID)

        // RAP Material Laying Suitability (moisture & thermal cooling sensitive; requires JMF check)
        val rapItem = evaluateRapSuitability(obs, next3h, site)

        // Rain & Wet-Surface Risk
        val rainRiskItem = evaluateRainAndWetSurfaceRisk(obs, next3h, site, rainSummary)

        // Ambient Temperature Monitoring
        val tempItem = evaluateAmbientTempMonitoring(obs, site, snapshot.settings.temperatureUnit)

        // Wind & Visibility Conditions
        val windVisItem = evaluateWindAndVisibility(obs, snapshot.settings.windSpeedUnit)

        // Fog, Cold-Weather & Night-Work Warnings
        val fogColdNightItem = evaluateFogColdNightWarnings(obs, next3h)

        // Weather-Related Work Precautions
        val precautionsItem = evaluateWorkPrecautions(obs, rainSummary, windVisItem, fogColdNightItem, site)

        return listOf(
            WeatherReportHighwayAdvisoryItem(
                key = "dbm_laying",
                title = "DBM Laying Suitability",
                status = if (obs == null) ReportAdvisoryStatus.UNAVAILABLE else mapCautionStatus(dbm.status),
                reason = if (obs == null) "Weather data unavailable; verify site conditions." else dbm.shortCaution
            ),
            WeatherReportHighwayAdvisoryItem(
                key = "bc_laying",
                title = "BC Laying Suitability",
                status = if (obs == null) ReportAdvisoryStatus.UNAVAILABLE else mapCautionStatus(bc.status),
                reason = if (obs == null) "Weather data unavailable; verify site conditions." else bc.shortCaution
            ),
            rapItem,
            WeatherReportHighwayAdvisoryItem(
                key = "milling",
                title = "Milling Work Conditions",
                status = if (obs == null) ReportAdvisoryStatus.UNAVAILABLE else mapCautionStatus(milling.status),
                reason = if (obs == null) "Weather data unavailable; verify visibility & drainage." else milling.shortCaution
            ),
            WeatherReportHighwayAdvisoryItem(
                key = "tack_coat",
                title = "Tack Coat Application",
                status = if (obs == null) ReportAdvisoryStatus.UNAVAILABLE else mapCautionStatus(tack.status),
                reason = if (obs == null) "Weather data unavailable; confirm dry clean base." else tack.shortCaution
            ),
            WeatherReportHighwayAdvisoryItem(
                key = "glass_grid",
                title = "Glass Grid Application",
                status = if (obs == null) ReportAdvisoryStatus.UNAVAILABLE else mapCautionStatus(glassGrid.status),
                reason = if (obs == null) "Weather data unavailable; verify dry base & wind." else glassGrid.shortCaution
            ),
            rainRiskItem,
            tempItem,
            windVisItem,
            fogColdNightItem,
            precautionsItem
        )
    }

    private fun evaluateRapSuitability(
        obs: WeatherObservation?,
        next3h: List<HourlyWeatherPoint>,
        site: ActualSiteMeasurements
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "rap_laying",
                title = "RAP Material Laying",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Telemetry unavailable; verify stockpile moisture, base dryness & approved JMF."
            )
        }
        val activeRain = obs.condition == WeatherConditionType.RAINY ||
            obs.condition == WeatherConditionType.THUNDERSTORM ||
            (obs.precipitationMm ?: 0.0) >= 0.2
        val wetSite = site.hasStandingWater ||
            site.baseMoistureCondition == SurfaceMoistureCondition.STANDING_WATER ||
            site.baseMoistureCondition == SurfaceMoistureCondition.WET_NO_STANDING_WATER ||
            site.baseMoistureCondition == SurfaceMoistureCondition.DAMP
        val rainProb = maxOf(obs.rainProbabilityPercent ?: 0, next3h.maxOfOrNull { it.rainProbabilityPercent } ?: 0)
        val surfTemp = site.pavementSurfaceTempC

        return when {
            activeRain || wetSite -> WeatherReportHighwayAdvisoryItem(
                key = "rap_laying",
                title = "RAP Material Laying",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = "Active rain or wet/damp base increases RAP moisture & cooling loss; keep stockpiles covered."
            )
            obs.windSpeedKmh > 40.0 -> WeatherReportHighwayAdvisoryItem(
                key = "rap_laying",
                title = "RAP Material Laying",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = "Wind ${obs.windSpeedKmh.roundToInt()} km/h accelerates RAP mat cooling before compaction."
            )
            surfTemp != null && surfTemp < 15.0 -> WeatherReportHighwayAdvisoryItem(
                key = "rap_laying",
                title = "RAP Material Laying",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = String.format(Locale.US, "Measured surface %.1f°C is too cool for stiff RAP binder compaction.", surfTemp)
            )
            rainProb >= 35 || obs.humidityPercent >= 80 || obs.temperatureC < 15.0 || surfTemp == null -> WeatherReportHighwayAdvisoryItem(
                key = "rap_laying",
                title = "RAP Material Laying",
                status = ReportAdvisoryStatus.CAUTION,
                reason = "Check RAP stockpile moisture, verify surface temp & maintain tighter rolling window per JMF."
            )
            else -> WeatherReportHighwayAdvisoryItem(
                key = "rap_laying",
                title = "RAP Material Laying",
                status = ReportAdvisoryStatus.SUITABLE,
                reason = "Dry weather & moderate wind; verify RAP mix temp & base dryness per approved JMF."
            )
        }
    }

    private fun evaluateRainAndWetSurfaceRisk(
        obs: WeatherObservation?,
        next3h: List<HourlyWeatherPoint>,
        site: ActualSiteMeasurements,
        rainSummary: WeatherReportRainSummary
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "rain_wet_risk",
                title = "Rain & Wet-Surface Risk",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "No live weather telemetry; visually inspect pavement surface dryness on site."
            )
        }
        val activeRain = obs.condition == WeatherConditionType.RAINY ||
            obs.condition == WeatherConditionType.THUNDERSTORM ||
            (obs.precipitationMm ?: 0.0) >= 0.2
        val wetSite = site.hasStandingWater ||
            site.baseMoistureCondition == SurfaceMoistureCondition.STANDING_WATER ||
            site.baseMoistureCondition == SurfaceMoistureCondition.WET_NO_STANDING_WATER
        val peakProb = maxOf(obs.rainProbabilityPercent ?: 0, next3h.maxOfOrNull { it.rainProbabilityPercent } ?: 0)
        val dewSpread = obs.dewPointC?.let { obs.temperatureC - it }

        return when {
            activeRain || wetSite -> WeatherReportHighwayAdvisoryItem(
                key = "rain_wet_risk",
                title = "Rain & Wet-Surface Risk",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = if (wetSite) "Standing water / wet base logged on site; allow full drying."
                else "Active rainfall (${formatRainfallMm(obs.precipitationMm)}); high moisture & stripping risk."
            )
            peakProb >= 35 || (dewSpread != null && dewSpread <= 2.5) || obs.humidityPercent >= 85 -> WeatherReportHighwayAdvisoryItem(
                key = "rain_wet_risk",
                title = "Rain & Wet-Surface Risk",
                status = ReportAdvisoryStatus.CAUTION,
                reason = "Forecast rain $peakProb% or high humidity (${obs.humidityPercent}%); watch for dew & passing showers."
            )
            else -> WeatherReportHighwayAdvisoryItem(
                key = "rain_wet_risk",
                title = "Rain & Wet-Surface Risk",
                status = ReportAdvisoryStatus.SUITABLE,
                reason = "Dry forecast (${rainSummary.rainProbabilityText}); confirm zero standing moisture before work."
            )
        }
    }

    private fun evaluateAmbientTempMonitoring(
        obs: WeatherObservation?,
        site: ActualSiteMeasurements,
        tempUnit: TemperatureUnit
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "ambient_temp",
                title = "Ambient Temp Monitoring",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Air & surface temps unavailable; log IR pavement thermometer readings on site."
            )
        }
        val air = obs.temperatureC
        val surf = site.pavementSurfaceTempC
        val airStr = tempUnit.format(air)
        return when {
            air < 10.0 || (surf != null && surf < 10.0) -> WeatherReportHighwayAdvisoryItem(
                key = "ambient_temp",
                title = "Ambient Temp Monitoring",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = "Cold ambient ($airStr) risks rapid mix cooling & poor compaction; verify surface temp."
            )
            air >= 42.0 -> WeatherReportHighwayAdvisoryItem(
                key = "ambient_temp",
                title = "Ambient Temp Monitoring",
                status = ReportAdvisoryStatus.CAUTION,
                reason = "Extreme heat ($airStr); enforce crew hydration, concrete curing & binder bleeding checks."
            )
            surf == null || air < 15.0 -> WeatherReportHighwayAdvisoryItem(
                key = "ambient_temp",
                title = "Ambient Temp Monitoring",
                status = ReportAdvisoryStatus.CAUTION,
                reason = "Air $airStr (forecast only) — measure actual pavement surface temp with IR thermometer."
            )
            else -> WeatherReportHighwayAdvisoryItem(
                key = "ambient_temp",
                title = "Ambient Temp Monitoring",
                status = ReportAdvisoryStatus.SUITABLE,
                reason = String.format(Locale.US, "Air %s · Measured surface %.1f°C within normal work band.", airStr, surf)
            )
        }
    }

    private fun evaluateWindAndVisibility(
        obs: WeatherObservation?,
        windUnit: WindSpeedUnit
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "wind_visibility",
                title = "Wind & Visibility",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Wind & visibility telemetry unavailable; verify anemometer & sight distance on site."
            )
        }
        val wind = obs.windSpeedKmh
        val gusts = obs.windGustsKmh ?: wind
        val vis = obs.visibilityKm
        val windStr = "${windUnit.format(wind)} ${obs.windDirectionCompass}"
        val visStr = vis?.let { String.format(Locale.US, "%.1f km", it) } ?: "N/A"
        return when {
            wind > 40.0 || gusts >= 55.0 || (vis != null && vis < 0.8) -> WeatherReportHighwayAdvisoryItem(
                key = "wind_visibility",
                title = "Wind & Visibility",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = "High wind ($windStr, gusts ${windUnit.format(gusts)}) or low visibility ($visStr) hazard."
            )
            wind >= 28.0 || gusts >= 40.0 || (vis != null && vis < 3.0) -> WeatherReportHighwayAdvisoryItem(
                key = "wind_visibility",
                title = "Wind & Visibility",
                status = ReportAdvisoryStatus.CAUTION,
                reason = "Brisk wind ($windStr) / visibility $visStr; monitor spray drift, dust & mat cooling."
            )
            else -> WeatherReportHighwayAdvisoryItem(
                key = "wind_visibility",
                title = "Wind & Visibility",
                status = ReportAdvisoryStatus.SUITABLE,
                reason = "Calm wind ($windStr) and clear visibility ($visStr) for highway work-zone safety."
            )
        }
    }

    private fun evaluateFogColdNightWarnings(
        obs: WeatherObservation?,
        next3h: List<HourlyWeatherPoint>
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "fog_cold_night",
                title = "Fog, Cold & Night-Work",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Check local fog, lighting towers, and nighttime surface dew before shift start."
            )
        }
        val isFog = obs.condition == WeatherConditionType.FOGGY ||
            (obs.visibilityKm != null && obs.visibilityKm < 1.0) ||
            next3h.any { it.condition == WeatherConditionType.FOGGY || (it.visibilityKm != null && it.visibilityKm < 1.0) }
        val isCold = obs.temperatureC < 12.0 || next3h.any { it.temperatureC < 10.0 }
        val isNight = !obs.isDay

        return when {
            isFog -> WeatherReportHighwayAdvisoryItem(
                key = "fog_cold_night",
                title = "Fog, Cold & Night-Work",
                status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                reason = "Fog / poor visibility detected; suspend non-emergency lane closures & bituminous laying."
            )
            isCold || isNight -> WeatherReportHighwayAdvisoryItem(
                key = "fog_cold_night",
                title = "Fog, Cold & Night-Work",
                status = ReportAdvisoryStatus.CAUTION,
                reason = buildString {
                    if (isNight) append("Night-work window: deploy tower lights, reflective cones & dew checks. ")
                    if (isCold) append("Cool air (<12°C): monitor rapid mat cooling & verify surface temp.")
                }.trim()
            )
            else -> WeatherReportHighwayAdvisoryItem(
                key = "fog_cold_night",
                title = "Fog, Cold & Night-Work",
                status = ReportAdvisoryStatus.SUITABLE,
                reason = "Daylight conditions with no fog or cold-weather alerts in immediate 3h horizon."
            )
        }
    }

    private fun evaluateWorkPrecautions(
        obs: WeatherObservation?,
        rainSummary: WeatherReportRainSummary,
        windVis: WeatherReportHighwayAdvisoryItem,
        fogColdNight: WeatherReportHighwayAdvisoryItem,
        site: ActualSiteMeasurements
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "work_precautions",
                title = "Site Work Precautions",
                status = ReportAdvisoryStatus.CAUTION,
                reason = "Offline weather: verify sky, wind, drainage & pavement temp manually before dispatching mix."
            )
        }
        val precautions = mutableListOf<String>()
        if (rainSummary.isSevereOrActive) {
            precautions += "Keep tarpaulins, transverse joint plan & box drainage ready"
        }
        if (site.pavementSurfaceTempC == null) {
            precautions += "Record IR surface temp before hot-mix dispatch"
        }
        if (windVis.status != ReportAdvisoryStatus.SUITABLE) {
            precautions += "Shield tack spray & control dust/cooling"
        }
        if (fogColdNight.status != ReportAdvisoryStatus.SUITABLE) {
            precautions += "Enforce high-vis PPE & illuminated traffic marshals"
        }
        if ((obs.uvIndex ?: 0.0) >= 8.0 || obs.temperatureC >= 38.0) {
            precautions += "Schedule hydration breaks & UV/heat protection"
        }

        return if (precautions.isEmpty()) {
            WeatherReportHighwayAdvisoryItem(
                key = "work_precautions",
                title = "Site Work Precautions",
                status = ReportAdvisoryStatus.SUITABLE,
                reason = "Standard work-zone signage, PPE, routine QC temperature & dry-base verification."
            )
        } else {
            val worst = when {
                rainSummary.isSevereOrActive || windVis.status == ReportAdvisoryStatus.NOT_RECOMMENDED ||
                    fogColdNight.status == ReportAdvisoryStatus.NOT_RECOMMENDED -> ReportAdvisoryStatus.NOT_RECOMMENDED
                else -> ReportAdvisoryStatus.CAUTION
            }
            WeatherReportHighwayAdvisoryItem(
                key = "work_precautions",
                title = "Site Work Precautions",
                status = worst,
                reason = precautions.take(2).joinToString("; ") + "."
            )
        }
    }

    private fun buildPdfSectionFiveAdvisories(
        advisories: List<WeatherReportHighwayAdvisoryItem>,
        obs: WeatherObservation?,
        upcoming24h: List<HourlyWeatherPoint>,
        site: ActualSiteMeasurements,
        windUnit: WindSpeedUnit
    ): List<WeatherReportHighwayAdvisoryItem> {
        val byKey = advisories.associateBy { it.key }
        val next6h = upcoming24h.take(6)

        val nightShiftItem = if (obs == null) {
            WeatherReportHighwayAdvisoryItem(
                key = "night_shift",
                title = "Night-Shift Operations",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Telemetry unavailable; verify lighting towers, dew condensation, and pavement temp before night work."
            )
        } else {
            val nightHours = next6h.filter { !it.isDay }
            val minNightTemp = nightHours.minOfOrNull { it.temperatureC } ?: obs.temperatureC
            val maxNightHumidity = nightHours.maxOfOrNull { it.humidityPercent } ?: obs.humidityPercent
            val nightRain = nightHours.any { it.rainProbabilityPercent >= 40 || it.precipitationMm >= 0.2 }
            val nightFog = nightHours.any { it.condition == WeatherConditionType.FOGGY || (it.visibilityKm != null && it.visibilityKm < 1.5) }
            when {
                nightFog || nightRain || minNightTemp < 10.0 -> WeatherReportHighwayAdvisoryItem(
                    key = "night_shift",
                    title = "Night-Shift Operations",
                    status = ReportAdvisoryStatus.NOT_RECOMMENDED,
                    reason = "Night rain, fog, or low air temp (<10°C) compromises visibility, mix cooling, and work-zone safety."
                )
                !obs.isDay || maxNightHumidity >= 82 || minNightTemp < 15.0 || site.pavementSurfaceTempC == null -> WeatherReportHighwayAdvisoryItem(
                    key = "night_shift",
                    title = "Night-Shift Operations",
                    status = ReportAdvisoryStatus.CAUTION,
                    reason = "Deploy tower lights, retro-reflective cones, dew checks (RH $maxNightHumidity%), and IR pavement temp logging."
                )
                else -> WeatherReportHighwayAdvisoryItem(
                    key = "night_shift",
                    title = "Night-Shift Operations",
                    status = ReportAdvisoryStatus.SUITABLE,
                    reason = "Stable dry visibility and mild temperature expected; maintain standard illuminated traffic management."
                )
            }
        }

        val fogColdWindVisItem = if (obs == null) {
            WeatherReportHighwayAdvisoryItem(
                key = "fog_cold_wind_vis",
                title = "Fog, Cold Weather, Wind & Visibility",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Telemetry unavailable; inspect sight distance, ambient temperature, and site gusts manually."
            )
        } else {
            val windItem = byKey["wind_visibility"]
            val fogColdItem = byKey["fog_cold_night"]
            val statuses = listOfNotNull(windItem?.status, fogColdItem?.status)
            val worst = when {
                ReportAdvisoryStatus.NOT_RECOMMENDED in statuses -> ReportAdvisoryStatus.NOT_RECOMMENDED
                ReportAdvisoryStatus.CAUTION in statuses -> ReportAdvisoryStatus.CAUTION
                statuses.isEmpty() -> ReportAdvisoryStatus.UNAVAILABLE
                else -> ReportAdvisoryStatus.SUITABLE
            }
            val windTxt = "${windUnit.format(obs.windSpeedKmh)} ${obs.windDirectionCompass}"
            val visTxt = obs.visibilityKm?.let { String.format(Locale.US, "%.1f km", it) } ?: "N/A"
            val summaryReason = when (worst) {
                ReportAdvisoryStatus.NOT_RECOMMENDED ->
                    "Hazardous wind ($windTxt), low visibility ($visTxt), or fog/cold limit detected; restrict exposed paving & spraying."
                ReportAdvisoryStatus.CAUTION ->
                    "Monitor wind ($windTxt), visibility ($visTxt), and surface cooling rate; protect tack spray against drift."
                else ->
                    "Clear visibility ($visTxt), calm wind ($windTxt), and no immediate fog or cold-weather hazard."
            }
            WeatherReportHighwayAdvisoryItem(
                key = "fog_cold_wind_vis",
                title = "Fog, Cold Weather, Wind & Visibility",
                status = worst,
                reason = summaryReason
            )
        }

        return listOf(
            byKey["dbm_laying"] ?: WeatherReportHighwayAdvisoryItem("dbm_laying", "DBM Laying", ReportAdvisoryStatus.UNAVAILABLE, "N/A"),
            byKey["bc_laying"] ?: WeatherReportHighwayAdvisoryItem("bc_laying", "BC Laying", ReportAdvisoryStatus.UNAVAILABLE, "N/A"),
            byKey["rap_laying"] ?: WeatherReportHighwayAdvisoryItem("rap_laying", "RAP Material Laying", ReportAdvisoryStatus.UNAVAILABLE, "N/A"),
            byKey["milling"] ?: WeatherReportHighwayAdvisoryItem("milling", "Milling Operations", ReportAdvisoryStatus.UNAVAILABLE, "N/A"),
            byKey["tack_coat"] ?: WeatherReportHighwayAdvisoryItem("tack_coat", "Tack Coat Application", ReportAdvisoryStatus.UNAVAILABLE, "N/A"),
            byKey["glass_grid"] ?: WeatherReportHighwayAdvisoryItem("glass_grid", "Glass Grid Application", ReportAdvisoryStatus.UNAVAILABLE, "N/A"),
            nightShiftItem,
            fogColdWindVisItem,
            byKey["rain_wet_risk"] ?: WeatherReportHighwayAdvisoryItem("rain_wet_risk", "Rain & Wet-Surface Risks", ReportAdvisoryStatus.UNAVAILABLE, "N/A")
        )
    }

    private fun buildScreenshotHighwayAdvisory(
        obs: WeatherObservation?,
        rainSummary: WeatherReportRainSummary,
        advisories: List<WeatherReportHighwayAdvisoryItem>
    ): WeatherReportHighwayAdvisoryItem {
        if (obs == null) {
            return WeatherReportHighwayAdvisoryItem(
                key = "site_summary",
                title = "Site Weather Advisory",
                status = ReportAdvisoryStatus.UNAVAILABLE,
                reason = "Live weather unavailable — inspect pavement dryness, temperature, and sky conditions on site."
            )
        }
        val byKey = advisories.associateBy { it.key }
        val pavingKeys = listOf("dbm_laying", "bc_laying", "tack_coat", "glass_grid")
        val pavingStatuses = pavingKeys.mapNotNull { byKey[it]?.status }
        val worst = when {
            rainSummary.isSevereOrActive || ReportAdvisoryStatus.NOT_RECOMMENDED in pavingStatuses -> ReportAdvisoryStatus.NOT_RECOMMENDED
            ReportAdvisoryStatus.CAUTION in pavingStatuses -> ReportAdvisoryStatus.CAUTION
            else -> ReportAdvisoryStatus.SUITABLE
        }
        val shortNote = when (worst) {
            ReportAdvisoryStatus.NOT_RECOMMENDED -> when {
                rainSummary.isSevereOrActive ->
                    "Rain / wet-surface risk active — hold DBM, BC, tack coat & glass grid; keep milled box drainage clear."
                obs.windSpeedKmh > 40.0 ->
                    "High wind (${obs.windSpeedKmh.roundToInt()} km/h) — pause tack spray, glass grid & rapid-cooling bituminous paving."
                else ->
                    "Unfavorable site weather — verify surface temperature & moisture before starting bituminous works."
            }
            ReportAdvisoryStatus.CAUTION ->
                "Proceed with caution — verify dry base & IR pavement temp before DBM/BC, tack coat, or RAP laying."
            ReportAdvisoryStatus.SUITABLE ->
                "Favorable dry conditions for ongoing highway works — confirm dry surface & mix temperature per project spec."
            ReportAdvisoryStatus.UNAVAILABLE ->
                "Weather telemetry unavailable — verify site conditions manually."
        }
        return WeatherReportHighwayAdvisoryItem(
            key = "site_summary",
            title = "Highway Site Advisory",
            status = worst,
            reason = shortNote
        )
    }

    private fun buildSummarySection(
        obs: WeatherObservation?,
        currentDetails: WeatherReportCurrentDetails,
        rainSummary: WeatherReportRainSummary,
        upcoming24h: List<HourlyWeatherPoint>,
        dailyRows: List<WeatherReportDailyRow>,
        pdfAdvisories: List<WeatherReportHighwayAdvisoryItem>,
        tempUnit: com.example.model.TemperatureUnit,
        timeFmt: SimpleDateFormat
    ): WeatherReportSummarySection {
        if (obs == null) {
            return WeatherReportSummarySection(
                overallWeatherCondition = "Live weather observations are currently unavailable (${currentDetails.statusHeadline}). No telemetry values were fabricated.",
                expectedWeatherChanges = if (upcoming24h.isEmpty()) "Forecast data unavailable while offline or awaiting GPS lock." else "Forecast projections loaded from last cached schedule; refresh when online.",
                rainAndTemperatureRisks = "Unable to evaluate automated rain or thermal risks without active telemetry.",
                highwayActivityImpact = "All weather-sensitive bituminous, tack coat, glass grid, and RAP activities require direct on-site inspection prior to dispatch.",
                recommendedPrecautions = listOf(
                    "Refresh weather telemetry once network connectivity and GPS fix are restored.",
                    "Measure actual pavement surface temperature with calibrated IR thermometer before hot-mix dispatch.",
                    "Visually verify zero standing water or dampness across milled and tack-coated stretches."
                )
            )
        }

        val overall = "Observed conditions show ${currentDetails.conditionLabel.lowercase(Locale.US)} skies at ${currentDetails.temperatureText} (feels like ${currentDetails.feelsLikeText}), relative humidity ${currentDetails.humidityText}, wind ${currentDetails.windSpeedDirText}, and visibility ${currentDetails.visibilityText}."

        val next12h = upcoming24h.take(12)
        val expectedChanges = if (next12h.isNotEmpty()) {
            val minNext = next12h.minOf { it.temperatureC }
            val maxNext = next12h.maxOf { it.temperatureC }
            val peakRainPt = next12h.maxByOrNull { it.rainProbabilityPercent }
            val rainWindowNote = if (peakRainPt != null && peakRainPt.rainProbabilityPercent >= 35) {
                " Peak rain chance of ${peakRainPt.rainProbabilityPercent}% is projected around ${timeFmt.format(Date(peakRainPt.epochMs))}."
            } else {
                " No major precipitation surge is projected over the immediate 12-hour forecast horizon."
            }
            "Over the next 12 hours, air temperature is forecast between ${tempUnit.format(minNext)} and ${tempUnit.format(maxNext)}.$rainWindowNote"
        } else {
            "Short-range hourly forecast projections are currently unavailable."
        }

        val wetDays = dailyRows.count { it.rainProbPercent >= 40 || it.rainfallMm >= 1.0 }
        val rainTempRisks = buildString {
            append("Rain risk: ${rainSummary.statusBadge} (${rainSummary.rainProbabilityText}; expected ${rainSummary.expectedRainfallText}). ")
            if (dailyRows.isNotEmpty()) {
                append("$wetDays of the next ${dailyRows.size} forecast days indicate measurable rain risk. ")
            }
            when {
                obs.temperatureC < 12.0 -> append("Low ambient temperature (${currentDetails.temperatureText}) presents rapid hot-mix cooling risk.")
                obs.temperatureC >= 40.0 -> append("High ambient temperature (${currentDetails.temperatureText}) poses heat-stress and bleeding/curing risks.")
                else -> append("Ambient thermal range (${currentDetails.todayMinMaxText}) remains within standard operational band; verify actual surface temperature on site.")
            }
        }

        val blocked = pdfAdvisories.filter { it.status == ReportAdvisoryStatus.NOT_RECOMMENDED }.map { it.title }
        val cautioned = pdfAdvisories.filter { it.status == ReportAdvisoryStatus.CAUTION }.map { it.title }
        val impact = when {
            blocked.isNotEmpty() ->
                "High operational impact: ${blocked.joinToString(", ")} are currently Not Recommended due to active weather or site constraints. Schedule non-weather-sensitive maintenance or standby drainage crews."
            cautioned.isNotEmpty() ->
                "Moderate impact: ${cautioned.take(4).joinToString(", ")} carry Caution flags. Maintain tight rolling windows, continuous moisture checks, and batching plant coordination."
            else ->
                "Low weather disruption risk: Ongoing paving, milling, tack coat, and glass grid operations show favorable advisory conditions subject to routine on-site QC checks."
        }

        val precautions = buildList {
            if (rainSummary.isSevereOrActive) {
                add("Keep tarpaulins, transverse joint closure tools, and longitudinal box-cut drainage pumps mobilized.")
            }
            add("Record calibrated IR pavement surface temperature and base dryness before dispatching DBM, BC, or RAP loads.")
            if (obs.windSpeedKmh >= 28.0) {
                add("Shield bitumen emulsion tack coat spray bars against wind drift and monitor mat cooling rate behind the paver.")
            }
            if ((obs.uvIndex ?: 0.0) >= 8.0 || obs.temperatureC >= 38.0) {
                add("Enforce crew hydration breaks, shade rotation, and prompt curing of cementitious repairs under high UV/heat.")
            }
            if (!obs.isDay || (obs.visibilityKm ?: 10.0) < 3.0) {
                add("Deploy full night/low-visibility traffic management: lighting towers, high-vis PPE, and illuminated flagmen.")
            }
            add("Verify updated radar/forecast before committing long haulage cycles; obtain Engineer-in-Charge sign-off for marginal windows.")
        }.take(5)

        return WeatherReportSummarySection(
            overallWeatherCondition = overall,
            expectedWeatherChanges = expectedChanges,
            rainAndTemperatureRisks = rainTempRisks,
            highwayActivityImpact = impact,
            recommendedPrecautions = precautions
        )
    }
}

/**
 * File naming, cache export, Android Share Sheet intent creation, and SAF saving helpers
 * for CTECS Weather Report screenshots.
 */
object WeatherReportFileHelper {

    private const val CACHE_SUBDIR = "weather_reports"
    private const val MAX_CACHED_REPORTS = 16

    fun generateFilename(
        generatedAtMs: Long,
        pageIndex: Int = 0,
        totalPages: Int = 1,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).apply {
            this.timeZone = timeZone
        }
        val stamp = fmt.format(Date(generatedAtMs))
        return if (totalPages <= 1) {
            "CTECS_Weather_Report_${stamp}.png"
        } else {
            "CTECS_Weather_Report_${stamp}_Page${pageIndex + 1}.png"
        }
    }

    fun writeBitmapsToShareCache(
        context: Context,
        bitmaps: List<Bitmap>,
        generatedAtMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<File> {
        val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        pruneOldCachedReports(dir)

        val total = bitmaps.size
        return bitmaps.mapIndexed { index, bitmap ->
            val fileName = generateFilename(
                generatedAtMs = generatedAtMs,
                pageIndex = index,
                totalPages = total,
                timeZone = timeZone
            )
            val file = File(dir, fileName)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
            }
            file
        }
    }

    fun buildShareIntent(
        context: Context,
        files: List<File>,
        model: WeatherReportDataModel
    ): Intent? {
        if (files.isEmpty()) return null
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(files.size)
        files.forEach { file ->
            if (file.exists() && file.length() > 0L) {
                uris.add(FileProvider.getUriForFile(context, authority, file))
            }
        }
        if (uris.isEmpty()) return null

        val summaryText = buildString {
            append("CTECS Weather Report")
            if (model.projectInfo.projectName != "N/A") {
                append(" | ").append(model.projectInfo.projectName)
            }
            if (model.projectInfo.chainageText != "N/A") {
                append(" (CH ").append(model.projectInfo.chainageText).append(")")
            }
            append("\n")
            append(model.projectInfo.locationName)
            if (model.currentDetails.hasObservation) {
                append(" · ").append(model.currentDetails.temperatureText)
                append(" ").append(model.currentDetails.conditionLabel)
                append(" · Rain ").append(model.currentDetails.rainProbText)
            }
            append("\nGenerated: ").append(model.projectInfo.reportDateTimeText)
        }

        val shareIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                putExtra(Intent.EXTRA_SUBJECT, "CTECS Weather Report - ${model.projectInfo.reportDateTimeText}")
                putExtra(Intent.EXTRA_TEXT, summaryText)
                clipData = ClipData.newUri(context.contentResolver, files.first().name, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/png"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "CTECS Weather Report (${uris.size} Pages) - ${model.projectInfo.reportDateTimeText}")
                putExtra(Intent.EXTRA_TEXT, summaryText)
                val clip = ClipData.newUri(context.contentResolver, files.first().name, uris.first())
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        return Intent.createChooser(shareIntent, "Share CTECS Weather Report").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun validatePngFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 64L) return false
        return runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
            opts.outWidth > 0 && opts.outHeight > 0
        }.getOrDefault(false)
    }

    fun generatePdfFilename(
        projectName: String = "",
        generatedAtMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).apply {
            this.timeZone = timeZone
        }
        val stamp = fmt.format(Date(generatedAtMs))
        return "CTECS_Weather_Report_${stamp}.pdf"
    }

    fun preparePdfCacheFile(
        context: Context,
        projectName: String = "",
        generatedAtMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): File {
        val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        pruneOldCachedReports(dir)
        val fileName = generatePdfFilename(projectName, generatedAtMs, timeZone)
        return File(dir, fileName)
    }

    fun buildPdfShareIntent(
        context: Context,
        pdfFile: File,
        model: WeatherReportDataModel
    ): Intent? {
        if (!pdfFile.exists() || pdfFile.length() <= 0L) return null
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, pdfFile)

        val summaryText = buildString {
            append("CTECS Official Weather Monitoring Report (PDF)")
            if (model.projectInfo.projectName != "N/A") {
                append(" | ").append(model.projectInfo.projectName)
            }
            if (model.projectInfo.chainageText != "N/A") {
                append(" (CH ").append(model.projectInfo.chainageText).append(")")
            }
            append("\nLocation: ").append(model.projectInfo.locationName)
            append("\nReport ID: ").append(model.reportId)
            append("\nGenerated: ").append(model.projectInfo.reportDateTimeText)
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CTECS Weather Monitoring Report - ${model.projectInfo.reportDateTimeText}")
            putExtra(Intent.EXTRA_TEXT, summaryText)
            clipData = ClipData.newUri(context.contentResolver, pdfFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return Intent.createChooser(shareIntent, "Share CTECS Weather PDF Report").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun copyFileToUri(context: Context, sourceFile: File, destinationUri: Uri): Boolean {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) return false
        return try {
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                out.flush()
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun saveBitmapToUri(context: Context, bitmap: Bitmap, destinationUri: Uri): Boolean {
        return try {
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
                ok
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun pruneOldCachedReports(dir: File) {
        val existing = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        if (existing.size > MAX_CACHED_REPORTS) {
            existing.drop(MAX_CACHED_REPORTS).forEach { runCatching { it.delete() } }
        }
    }
}
