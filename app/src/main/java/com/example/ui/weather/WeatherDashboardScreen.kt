package com.example.ui.weather

import androidx.compose.animation.AnimatedVisibility
import com.example.ui.components.AnimatedRefreshIcon
import com.example.ui.components.rememberRefreshHapticAction
import com.example.ui.guide.guideAnchor
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.ActivitySuitabilityAssessment
import com.example.model.ActualSiteMeasurements
import com.example.model.ContractSpecificationConfig
import com.example.model.DailyWeatherPoint
import com.example.model.DelayRiskSummary
import com.example.model.HighwayWorkActivity
import com.example.model.HourlyWeatherPoint
import com.example.model.HourlyWorkWindow
import com.example.model.TemperatureUnit
import com.example.model.WeatherAlertItem
import com.example.model.WeatherAlertSeverity
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherIntelligenceSettings
import com.example.model.WeatherObservation
import com.example.model.WeatherUiState
import androidx.compose.foundation.border
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.example.model.RouteData
import com.example.morth.MorthComplianceEngine
import com.example.morth.ProjectMorthSpecProfile
import com.example.ui.home.AnimatedWeatherIcon
import com.example.ui.home.weatherAtmosphereColor
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.weather.IrcMorthWeatherRuleEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class EssentialWeatherMetric(
    val key: String,
    val label: String,
    val value: String,
    val accent: Color? = null
)

/**
 * Minimalist, high-clarity CTECS Weather Page with Smart Hourly Highway Work Prediction.
 *
 * Exact Section Order (zero duplicated metrics or redundant cards):
 * 1. Main Weather Card (Current temperature, weather condition & icon, feels-like, location / chainage,
 *    and one important weather alert inline if applicable — hidden completely when none)
 * 2. Smart Hourly Highway Activity Prediction (immediately below Main Weather Card:
 *    activity selector, best working window, 12–24h prediction cards with MoRTH/IRC engineering reasons)
 * 3. Essential Weather Details (Rain %, Wind, Humidity, UV Index, Visibility, Sunrise/Sunset — only when available)
 * 4. Compact General Hourly Forecast (next 12 important hours)
 * 5. Seven-Day Forecast (one compact row per day)
 *
 * Responsive across portrait and landscape layouts and supports both dark and light CTECS themes.
 */
@Composable
fun WeatherDashboardScreen(
    weatherUiState: WeatherUiState,
    forecastBundle: WeatherForecastBundle?,
    resolvedLocationName: String,
    is24HourFormat: Boolean,
    settings: WeatherIntelligenceSettings,
    assessments: List<ActivitySuitabilityAssessment>,
    selectedActivity: HighwayWorkActivity,
    hourlyWorkTimeline: List<HourlyWorkWindow>,
    siteMeasurements: ActualSiteMeasurements,
    delayRiskSummary: DelayRiskSummary,
    actionableAlerts: List<WeatherAlertItem>,
    onSelectActivity: (HighwayWorkActivity) -> Unit,
    onUpdateContractSpec: (ContractSpecificationConfig) -> Unit,
    onUpdateSiteMeasurements: (ActualSiteMeasurements) -> Unit,
    onRefreshWeather: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
    liveHighwayLocation: LiveHighwayLocationSnapshot = LiveHighwayLocationSnapshot(),
    expandedSections: Set<String>? = null,
    onToggleSection: ((String) -> Unit)? = null,
    onUpdateWeatherSettings: (((WeatherIntelligenceSettings) -> WeatherIntelligenceSettings) -> Unit)? = null,
    activeRoute: RouteData? = null,
    vehicleBearingDegrees: Float? = null,
    projectMorthProfile: ProjectMorthSpecProfile = ProjectMorthSpecProfile(),
    activeProjectName: String = "",
    activeProjectId: String = "",
    onConfirmSixthRevision: (() -> Unit)? = null,
    onOpenHelp: (() -> Unit)? = null,
    miniMapLayer: String = "standard",
    onToggleMiniMapLayer: ((String) -> Unit)? = null,
    miniMapOrientationMode: com.example.model.MiniMapOrientationMode = com.example.model.MiniMapOrientationMode.DIRECTION_UP,
    onToggleMiniMapOrientation: (() -> Unit)? = null
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isLifecycleResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var localExpanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    val effectiveExpanded = expandedSections ?: localExpanded
    val toggleSection: (String) -> Unit = { key ->
        if (onToggleSection != null) {
            onToggleSection(key)
        } else {
            localExpanded = if (key in localExpanded) localExpanded - key else localExpanded + key
        }
    }

    var showWeatherSettingsPopup by remember { mutableStateOf(false) }
    var pendingExportOptions by remember { mutableStateOf<Pair<WeatherExportType, WeatherReportSnapshot>?>(null) }
    var reportShareRequest by remember { mutableStateOf<Pair<WeatherReportSnapshot, List<WeatherSitePhoto>>?>(null) }
    var pdfReportRequest by remember { mutableStateOf<Pair<WeatherReportSnapshot, List<WeatherSitePhoto>>?>(null) }
    var localWeatherSettingsOverride by remember(settings) { mutableStateOf(settings) }
    val activeSettings = if (onUpdateWeatherSettings != null) settings else localWeatherSettingsOverride
    val handleUpdateWeatherSettings: ((WeatherIntelligenceSettings) -> WeatherIntelligenceSettings) -> Unit = { transform ->
        if (onUpdateWeatherSettings != null) {
            onUpdateWeatherSettings(transform)
        } else {
            localWeatherSettingsOverride = transform(localWeatherSettingsOverride)
        }
    }

    val shouldAnimate = isLifecycleResumed && activeSettings.animationsEnabled
    val unit = activeSettings.temperatureUnit
    val settingsGearRotation by animateFloatAsState(
        targetValue = if (showWeatherSettingsPopup) 90f else 0f,
        animationSpec = tween(if (shouldAnimate) 220 else 0),
        label = "weather_settings_gear_rot"
    )

    val activeObservation: WeatherObservation? = forecastBundle?.current ?: when (weatherUiState) {
        is WeatherUiState.Available -> weatherUiState.observation
        is WeatherUiState.Loading -> weatherUiState.previous
        is WeatherUiState.Unavailable -> weatherUiState.cachedObservation
        WeatherUiState.WaitingForGps -> null
    }
    val isRefreshing = weatherUiState is WeatherUiState.Loading ||
        (weatherUiState is WeatherUiState.Available && weatherUiState.isRefreshing)
    val isOffline = weatherUiState is WeatherUiState.Unavailable
    val staleMs = activeSettings.staleDataThresholdMinutes.toLong() * 60_000L
    val isStale = activeObservation != null && !activeObservation.isFreshAt(nowMs, staleMs)

    val atmosphereColor = weatherAtmosphereColor(
        activeObservation?.visualCondition ?: WeatherConditionType.PARTLY_CLOUDY,
        isDark
    )

    val displayLocation = resolvedLocationName
        .ifBlank { liveHighwayLocation.gpsLocationName }
        .ifBlank { activeObservation?.locationName.orEmpty() }
        .ifBlank { "Current Location" }

    val timeFmt = remember(is24HourFormat) {
        SimpleDateFormat(if (is24HourFormat) "HH:mm" else "h:mm a", Locale.US)
    }

    val updatedLabel = remember(activeObservation?.observedAtMs, is24HourFormat) {
        activeObservation?.let { timeFmt.format(Date(it.observedAtMs)) }.orEmpty()
    }

    // Deduplicated active warnings — strictly hidden when empty or disabled in Weather Settings
    val uniqueAlerts = remember(actionableAlerts, forecastBundle?.alerts, activeSettings.weatherAlertsEnabled) {
        if (!activeSettings.weatherAlertsEnabled) return@remember emptyList()
        val combined = actionableAlerts + forecastBundle?.alerts.orEmpty()
        val seen = LinkedHashSet<String>()
        combined.filter { alert ->
            val key = "${alert.category.trim().lowercase(Locale.US)}|${alert.title.trim().lowercase(Locale.US)}"
            alert.title.isNotBlank() && seen.add(key)
        }.sortedByDescending { it.severity.ordinal }
    }

    val effectiveSelectedActivity = if (onUpdateWeatherSettings == null && localWeatherSettingsOverride != settings) {
        activeSettings.primaryActivity
    } else {
        selectedActivity
    }

    val effectiveHourlyTimeline = remember(
        hourlyWorkTimeline,
        forecastBundle,
        effectiveSelectedActivity,
        activeSettings.contractSpec,
        activeSettings.bituminousConfig,
        siteMeasurements,
        nowMs,
        onUpdateWeatherSettings,
        localWeatherSettingsOverride,
        settings
    ) {
        if (onUpdateWeatherSettings == null && localWeatherSettingsOverride != settings && forecastBundle != null) {
            IrcMorthWeatherRuleEngine.generateHourlyWorkTimeline(
                activity = effectiveSelectedActivity,
                hourlyPoints = forecastBundle.next24Hours(nowMs),
                contractSpec = activeSettings.contractSpec,
                siteMeasurements = siteMeasurements,
                bituminousConfig = activeSettings.bituminousConfig
            )
        } else {
            hourlyWorkTimeline
        }
    }

    val filteredHourlyTimeline = remember(effectiveHourlyTimeline, activeSettings.predictionIntervalHours) {
        val step = activeSettings.predictionIntervalHours.coerceIn(1, 3)
        if (step <= 1) effectiveHourlyTimeline
        else effectiveHourlyTimeline.filterIndexed { idx, _ -> idx % step == 0 }
    }

    val nextHours = remember(forecastBundle, nowMs, activeSettings.compactForecastLayout) {
        val count = if (activeSettings.compactForecastLayout) 12 else 24
        forecastBundle?.next24Hours(nowMs).orEmpty().take(count)
    }

    val sevenDayForecast = remember(forecastBundle, activeSettings.forecastDaysCount) {
        forecastBundle?.daily.orEmpty().take(activeSettings.forecastDaysCount.coerceIn(1, 7))
    }

    val effectiveMorthProfile = remember(projectMorthProfile, activeSettings.contractSpec) {
        if (projectMorthProfile == ProjectMorthSpecProfile() &&
            activeSettings.contractSpec.morthRevision != projectMorthProfile.selectedRevision
        ) {
            projectMorthProfile.copy(
                selectedRevision = activeSettings.contractSpec.morthRevision,
                sixthRevisionConfirmedByAuthority = activeSettings.contractSpec.sixthRevisionContractVerified
            )
        } else {
            projectMorthProfile
        }
    }

    val revisionApplicability = remember(effectiveMorthProfile, nowMs) {
        MorthComplianceEngine.evaluateRevisionApplicability(effectiveMorthProfile, nowMs)
    }

    val rainAdvisory = remember(forecastBundle, effectiveMorthProfile, is24HourFormat, nowMs) {
        MorthComplianceEngine.buildRainAdvisory(
            bundle = forecastBundle,
            profile = effectiveMorthProfile,
            is24HourFormat = is24HourFormat,
            nowMs = nowMs
        )
    }

    val activityWorkCautions = remember(
        activeObservation,
        nextHours,
        siteMeasurements,
        effectiveMorthProfile,
        activeProjectName,
        activeSettings.bituminousConfig
    ) {
        MorthComplianceEngine.evaluateWeatherWorkCautions(
            observation = activeObservation,
            upcomingHours = nextHours,
            siteMeasurements = siteMeasurements,
            profile = effectiveMorthProfile,
            projectName = activeProjectName.ifBlank { liveHighwayLocation.roadOrProjectName },
            bituminousConfig = activeSettings.bituminousConfig
        )
    }

    val statusBadgeText = when {
        activeObservation == null && weatherUiState is WeatherUiState.WaitingForGps -> "GPS"
        activeObservation == null -> "OFFLINE"
        isOffline -> "CACHED"
        isStale -> "STALE"
        else -> "LIVE"
    }
    val statusBadgeColor = when (statusBadgeText) {
        "LIVE" -> c.success
        "CACHED", "STALE" -> c.warning
        else -> c.textMuted
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .testTag("weather_dashboard_screen")
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // Compact Top Bar: Back + Status indicator + Refresh + Settings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("weather_dashboard_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Home",
                            tint = c.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "Weather",
                        color = c.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(statusBadgeColor.copy(alpha = if (isDark) 0.16f else 0.11f))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                            .semantics(mergeDescendants = true) {}
                            .testTag("weather_provider_status_bar")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(statusBadgeColor)
                        )
                        Text(
                            text = if (updatedLabel.isNotBlank()) "$statusBadgeText · $updatedLabel" else statusBadgeText,
                            color = statusBadgeColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    val triggerDashboardWeatherRefresh = rememberRefreshHapticAction(
                        isRefreshing = isRefreshing,
                        onRefresh = onRefreshWeather
                    )
                    IconButton(
                        onClick = triggerDashboardWeatherRefresh,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("weather_dashboard_refresh_button")
                    ) {
                        AnimatedRefreshIcon(
                            isRefreshing = isRefreshing,
                            tint = if (isRefreshing) atmosphereColor else c.textPrimary,
                            size = 19.dp,
                            contentDescription = "Refresh weather"
                        )
                    }

                    val captureWeatherSnapshot: () -> WeatherReportSnapshot = {
                        WeatherReportSnapshot(
                            generatedAtMs = System.currentTimeMillis(),
                            observation = activeObservation,
                            weatherUiState = weatherUiState,
                            forecastBundle = forecastBundle,
                            is24HourFormat = is24HourFormat,
                            settings = activeSettings,
                            liveHighwayLocation = liveHighwayLocation,
                            resolvedLocationName = displayLocation,
                            activeProjectName = activeProjectName,
                            activeProjectId = activeProjectId,
                            siteMeasurements = siteMeasurements,
                            rainAdvisory = rainAdvisory,
                            activityWorkCautions = activityWorkCautions,
                            assessments = assessments,
                            delayRiskSummary = delayRiskSummary,
                            actionableAlerts = uniqueAlerts,
                            projectMorthProfile = effectiveMorthProfile
                        )
                    }

                    // Compact stylish Share Screenshot action
                    IconButton(
                        onClick = { pendingExportOptions = WeatherExportType.SCREENSHOT to captureWeatherSnapshot() },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("weather_share_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share Weather Screenshot",
                            tint = c.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Compact official PDF Report action
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(c.accent.copy(alpha = if (isDark) 0.16f else 0.11f))
                            .border(
                                width = 0.75.dp,
                                color = c.accent.copy(alpha = if (isDark) 0.38f else 0.28f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { pendingExportOptions = WeatherExportType.PDF_REPORT to captureWeatherSnapshot() }
                            .padding(horizontal = 7.dp, vertical = 5.dp)
                            .semantics(mergeDescendants = true) {}
                            .testTag("weather_pdf_report_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PictureAsPdf,
                            contentDescription = "Export PDF Weather Report",
                            tint = c.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "PDF",
                            color = c.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    if (onOpenHelp != null) {
                        com.example.ui.guide.ContextualHelpIconButton(
                            onClick = onOpenHelp,
                            tag = "weather_help_button"
                        )
                    }

                    IconButton(
                        onClick = { showWeatherSettingsPopup = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("weather_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Weather Settings",
                            tint = c.textPrimary,
                            modifier = Modifier
                                .size(19.dp)
                                .rotate(settingsGearRotation)
                        )
                    }
                }
            }

            // Responsive Portrait / Landscape Content
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val isWideLayout = maxWidth >= 640.dp
                val isAlertsExpanded = WeatherSectionKeys.WEATHER_ALERTS in effectiveExpanded

                if (isWideLayout) {
                    // Responsive Landscape / Tablet 2-Column Layout
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 1040.dp)
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .weight(0.94f)
                                .fillMaxHeight()
                                .testTag("weather_left_column_list"),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "hero") {
                                CurrentWeatherMainSection(
                                    observation = activeObservation,
                                    weatherUiState = weatherUiState,
                                    locationLabel = displayLocation,
                                    liveHighwayLocation = liveHighwayLocation,
                                    temperatureUnit = unit,
                                    windSpeedUnit = activeSettings.windSpeedUnit,
                                    fallbackRainProbability = nextHours.firstOrNull()?.rainProbabilityPercent,
                                    updatedLabel = updatedLabel,
                                    atmosphereColor = atmosphereColor,
                                    isDark = isDark,
                                    shouldAnimate = shouldAnimate,
                                    alerts = uniqueAlerts,
                                    isAlertsExpanded = isAlertsExpanded,
                                    onToggleAlerts = { toggleSection(WeatherSectionKeys.WEATHER_ALERTS) }
                                )
                            }
                            if (rainAdvisory != null) {
                                item(key = "rain_advisory") {
                                    WeatherRainAdvisoryCard(advisory = rainAdvisory)
                                }
                            }
                            item(key = "live_mini_map") {
                                WeatherLiveMiniMapCard(
                                    activeRoute = activeRoute,
                                    liveHighwayLocation = liveHighwayLocation,
                                    vehicleBearingDegrees = vehicleBearingDegrees,
                                    shouldAnimate = shouldAnimate,
                                    mapType = miniMapLayer,
                                    onToggleMapLayer = onToggleMiniMapLayer,
                                    orientationMode = miniMapOrientationMode,
                                    onToggleOrientation = onToggleMiniMapOrientation
                                )
                            }
                            if (activeObservation != null) {
                                item(key = "essential_details") {
                                    EssentialWeatherDetailsGrid(
                                        observation = activeObservation,
                                        fallbackRainProbability = nextHours.firstOrNull()?.rainProbabilityPercent,
                                        windSpeedUnit = activeSettings.windSpeedUnit,
                                        timeFmt = timeFmt,
                                        isDark = isDark
                                    )
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1.06f)
                                .fillMaxHeight()
                                .testTag("weather_forecast_tab_list"),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "activity_work_cautions") {
                                WeatherActivityCautionsSection(
                                    cautions = activityWorkCautions,
                                    siteMeasurements = siteMeasurements,
                                    onUpdateSiteMeasurements = onUpdateSiteMeasurements,
                                    revisionApplicability = revisionApplicability,
                                    onConfirmSixthRevision = onConfirmSixthRevision,
                                    shouldAnimate = shouldAnimate
                                )
                            }
                            if (activeSettings.activityPredictionEnabled) {
                                item(key = "smart_hourly_prediction") {
                                    SmartHourlyHighwayPredictionSection(
                                        selectedActivity = effectiveSelectedActivity,
                                        assessments = assessments,
                                        hourlyWorkTimeline = filteredHourlyTimeline,
                                        contractSpec = activeSettings.contractSpec,
                                        temperatureUnit = unit,
                                        is24HourFormat = is24HourFormat,
                                        isDark = isDark,
                                        shouldAnimate = shouldAnimate,
                                        isCachedForecast = isOffline && activeObservation != null,
                                        isStaleForecast = isStale,
                                        lastUpdatedLabel = updatedLabel,
                                        onSelectActivity = onSelectActivity,
                                        bituminousConfig = activeSettings.bituminousConfig,
                                        windSpeedUnit = activeSettings.windSpeedUnit,
                                        showBestWorkingWindow = activeSettings.showBestWorkingWindow,
                                        showSuitabilityIndicators = activeSettings.showSuitabilityIndicators,
                                        siteMeasurements = siteMeasurements
                                    )
                                }
                            }
                            if (activeSettings.showHourlyForecastSection && nextHours.isNotEmpty()) {
                                item(key = "hourly") {
                                    CompactHourlyForecastSection(
                                        hours = nextHours,
                                        temperatureUnit = unit,
                                        is24HourFormat = is24HourFormat,
                                        isDark = isDark,
                                        shouldAnimate = shouldAnimate
                                    )
                                }
                            }
                            if (activeSettings.showDailyForecastSection && sevenDayForecast.isNotEmpty()) {
                                item(key = "daily") {
                                    CompactSevenDayForecastSection(
                                        days = sevenDayForecast,
                                        temperatureUnit = unit,
                                        isDark = isDark
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Compact Portrait Single-Column Layout — Strict Fieldwork Order:
                    // 1. Minimal Weather Header (above)
                    // 2. Larger Project Chainage + 3. Compact Weather Information (Hero Card)
                    // 4. Rain Advisory Card (when relevant)
                    // 5. Compact Live 2D Centreline Mini Map
                    // 6. Activity-based Work Cautions (tap-to-expand MoRTH details)
                    // 7. Hourly Weather & Work Planning
                    // 8. Compact Weather Details & 7-Day Forecast
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 600.dp)
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .testTag("weather_forecast_tab_list"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "hero") {
                            CurrentWeatherMainSection(
                                observation = activeObservation,
                                weatherUiState = weatherUiState,
                                locationLabel = displayLocation,
                                liveHighwayLocation = liveHighwayLocation,
                                temperatureUnit = unit,
                                windSpeedUnit = activeSettings.windSpeedUnit,
                                fallbackRainProbability = nextHours.firstOrNull()?.rainProbabilityPercent,
                                updatedLabel = updatedLabel,
                                atmosphereColor = atmosphereColor,
                                isDark = isDark,
                                shouldAnimate = shouldAnimate,
                                alerts = uniqueAlerts,
                                isAlertsExpanded = isAlertsExpanded,
                                onToggleAlerts = { toggleSection(WeatherSectionKeys.WEATHER_ALERTS) }
                            )
                        }

                        if (rainAdvisory != null) {
                            item(key = "rain_advisory") {
                                WeatherRainAdvisoryCard(advisory = rainAdvisory)
                            }
                        }

                        item(key = "live_mini_map") {
                            WeatherLiveMiniMapCard(
                                activeRoute = activeRoute,
                                liveHighwayLocation = liveHighwayLocation,
                                vehicleBearingDegrees = vehicleBearingDegrees,
                                shouldAnimate = shouldAnimate,
                                mapType = miniMapLayer,
                                onToggleMapLayer = onToggleMiniMapLayer,
                                orientationMode = miniMapOrientationMode,
                                onToggleOrientation = onToggleMiniMapOrientation
                            )
                        }

                        item(key = "activity_work_cautions") {
                            WeatherActivityCautionsSection(
                                cautions = activityWorkCautions,
                                siteMeasurements = siteMeasurements,
                                onUpdateSiteMeasurements = onUpdateSiteMeasurements,
                                revisionApplicability = revisionApplicability,
                                onConfirmSixthRevision = onConfirmSixthRevision,
                                shouldAnimate = shouldAnimate
                            )
                        }

                        if (activeSettings.activityPredictionEnabled) {
                            item(key = "smart_hourly_prediction") {
                                SmartHourlyHighwayPredictionSection(
                                    selectedActivity = effectiveSelectedActivity,
                                    assessments = assessments,
                                    hourlyWorkTimeline = filteredHourlyTimeline,
                                    contractSpec = activeSettings.contractSpec,
                                    temperatureUnit = unit,
                                    is24HourFormat = is24HourFormat,
                                    isDark = isDark,
                                    shouldAnimate = shouldAnimate,
                                    isCachedForecast = isOffline && activeObservation != null,
                                    isStaleForecast = isStale,
                                    lastUpdatedLabel = updatedLabel,
                                    onSelectActivity = onSelectActivity,
                                    bituminousConfig = activeSettings.bituminousConfig,
                                    windSpeedUnit = activeSettings.windSpeedUnit,
                                    showBestWorkingWindow = activeSettings.showBestWorkingWindow,
                                    showSuitabilityIndicators = activeSettings.showSuitabilityIndicators,
                                    siteMeasurements = siteMeasurements
                                )
                            }
                        }

                        if (activeSettings.showHourlyForecastSection && nextHours.isNotEmpty()) {
                            item(key = "hourly") {
                                CompactHourlyForecastSection(
                                    hours = nextHours,
                                    temperatureUnit = unit,
                                    is24HourFormat = is24HourFormat,
                                    isDark = isDark,
                                    shouldAnimate = shouldAnimate
                                )
                            }
                        }

                        if (activeObservation != null) {
                            item(key = "essential_details") {
                                EssentialWeatherDetailsGrid(
                                    observation = activeObservation,
                                    fallbackRainProbability = nextHours.firstOrNull()?.rainProbabilityPercent,
                                    windSpeedUnit = activeSettings.windSpeedUnit,
                                    timeFmt = timeFmt,
                                    isDark = isDark
                                )
                            }
                        }

                        if (activeSettings.showDailyForecastSection && sevenDayForecast.isNotEmpty()) {
                            item(key = "daily") {
                                CompactSevenDayForecastSection(
                                    days = sevenDayForecast,
                                    temperatureUnit = unit,
                                    isDark = isDark
                                )
                            }
                        }

                        item(key = "bottom_space") {
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }

    // Contextual Animated Weather Settings Popup (ONLY Weather Page preferences)
    WeatherSettingsPopup(
        visible = showWeatherSettingsPopup,
        settings = activeSettings,
        lastUpdatedLabel = updatedLabel,
        isOfflineCached = isOffline,
        onUpdateSettings = handleUpdateWeatherSettings,
        onManualRefresh = onRefreshWeather,
        onDismiss = { showWeatherSettingsPopup = false }
    )

    // Export Options & Optional Site Photographs Dialog (Include Site Photos is OFF by default)
    pendingExportOptions?.let { (exportType, snapshot) ->
        WeatherExportOptionsDialog(
            exportType = exportType,
            snapshot = snapshot,
            onDismiss = { pendingExportOptions = null },
            onProceed = { selectedPhotos ->
                pendingExportOptions = null
                when (exportType) {
                    WeatherExportType.SCREENSHOT -> reportShareRequest = snapshot to selectedPhotos
                    WeatherExportType.PDF_REPORT -> pdfReportRequest = snapshot to selectedPhotos
                }
            }
        )
    }

    // Stylish Minimal Landscape Weather Summary Screenshot Preview & Share Dialog
    reportShareRequest?.let { (snapshot, photos) ->
        WeatherReportShareDialog(
            snapshot = snapshot,
            sitePhotos = photos,
            onDismiss = { reportShareRequest = null }
        )
    }

    // Official Multi-Page A4 PDF Weather Monitoring Report Preview & Export Dialog
    pdfReportRequest?.let { (snapshot, photos) ->
        WeatherPdfReportPreviewDialog(
            snapshot = snapshot,
            sitePhotos = photos,
            onDismiss = { pdfReportRequest = null }
        )
    }
}

/**
 * Section 1: Compact Main Weather Card with Google-Weather-inspired live atmosphere animation.
 */
@Composable
private fun CurrentWeatherMainSection(
    observation: WeatherObservation?,
    weatherUiState: WeatherUiState,
    locationLabel: String,
    liveHighwayLocation: LiveHighwayLocationSnapshot,
    temperatureUnit: TemperatureUnit,
    windSpeedUnit: com.example.model.WindSpeedUnit,
    fallbackRainProbability: Int?,
    updatedLabel: String,
    atmosphereColor: Color,
    isDark: Boolean,
    shouldAnimate: Boolean,
    alerts: List<WeatherAlertItem>,
    isAlertsExpanded: Boolean,
    onToggleAlerts: () -> Unit
) {
    val c = CtecsTheme.colors
    val cardBg = if (isDark) Color(0xFF000000) else c.surface
    val subtleBorder = if (isDark) Color(0xFF1A2230) else c.subtleSeparator

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .border(0.75.dp, subtleBorder, RoundedCornerShape(16.dp))
            .guideAnchor("weather_main_card")
            .testTag("weather_dashboard_hero_card")
    ) {
        // Dynamic fluid sky & weather animation layer (sunshine, clouds, rain, storm, snow, fog, night)
        WeatherAtmosphereCanvas(
            condition = observation?.visualCondition ?: WeatherConditionType.PARTLY_CLOUDY,
            isDay = observation?.isDay ?: true,
            isDark = isDark,
            isAnimating = shouldAnimate,
            isHeavyRain = observation?.isHeavyRain ?: false,
            modifier = Modifier.matchParentSize()
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Compact Project Location + Prominent Larger Project Chainage directly below
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = locationLabel,
                        color = c.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("weather_dashboard_location")
                    )
                }

                if (liveHighwayLocation.hasHighwayLine) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("weather_live_highway_location_banner")
                    ) {
                        val projectPart = liveHighwayLocation.roadOrProjectName.trim()
                        val chainagePart = liveHighwayLocation.currentChainageText.trim()
                        val sidePart = liveHighwayLocation.sideOfRoad.trim()
                        val prominentChainageText = buildAnnotatedString {
                            if (projectPart.isNotEmpty()) {
                                withStyle(
                                    SpanStyle(
                                        color = c.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                ) {
                                    append(projectPart)
                                }
                            }
                            if (chainagePart.isNotEmpty()) {
                                if (projectPart.isNotEmpty()) {
                                    withStyle(
                                        SpanStyle(
                                            color = c.textMuted,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Normal
                                        )
                                    ) {
                                        append(" | ")
                                    }
                                }
                                withStyle(
                                    SpanStyle(
                                        color = c.accent,
                                        fontSize = 21.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                ) {
                                    append(chainagePart)
                                }
                            }
                            if (sidePart.isNotEmpty()) {
                                if (projectPart.isNotEmpty() || chainagePart.isNotEmpty()) {
                                    withStyle(
                                        SpanStyle(
                                            color = c.textMuted,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Normal
                                        )
                                    ) {
                                        append(" | ")
                                    }
                                }
                                withStyle(
                                    SpanStyle(
                                        color = c.textPrimary,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                ) {
                                    append(sidePart)
                                }
                            }
                        }

                        Text(
                            text = if (prominentChainageText.text.isNotBlank()) prominentChainageText
                            else buildAnnotatedString { append(liveHighwayLocation.formattedHighwayLine) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .testTag("weather_live_chainage_line")
                        )

                        if (liveHighwayLocation.isChainageStale) {
                            Text(
                                text = "STALE",
                                color = c.warning,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(c.warning.copy(alpha = 0.14f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                    .testTag("weather_live_chainage_status_badge")
                            )
                        }
                    }
                }
            }

            if (observation != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = observation.formatTemperature(temperatureUnit),
                            color = c.textPrimary,
                            fontSize = 38.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.5).sp,
                            lineHeight = 40.sp,
                            modifier = Modifier.testTag("weather_dashboard_temp")
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = observation.conditionLabel,
                                color = c.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("weather_condition_label")
                            )
                            Text(
                                text = "Feels like ${observation.formatFeelsLike(temperatureUnit)}",
                                color = c.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                modifier = Modifier.testTag("weather_feels_like")
                            )
                        }
                    }

                    AnimatedWeatherIcon(
                        condition = observation.visualCondition,
                        isDark = isDark,
                        isAnimating = shouldAnimate,
                        isHeavyRain = observation.isHeavyRain,
                        size = 50.dp
                    )
                }

                // Compact Inline Telemetry Strip inside Main Weather Card (Rain %, Wind & dir, Humidity, Updated)
                val inlineRain = observation.rainProbabilityPercent ?: fallbackRainProbability
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (inlineRain != null) {
                        Text(
                            text = "Rain ${inlineRain.coerceIn(0, 100)}%",
                            color = if (inlineRain >= 35) c.accent else c.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = "Wind ${windSpeedUnit.format(observation.windSpeedKmh)} ${observation.windDirectionCompass}",
                        color = c.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Text(
                        text = "Hum ${observation.formatHumidity()}",
                        color = c.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    if (updatedLabel.isNotBlank()) {
                        Text(
                            text = updatedLabel,
                            color = c.textMuted,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedWeatherIcon(
                        condition = WeatherConditionType.PARTLY_CLOUDY,
                        isDark = isDark,
                        isAnimating = shouldAnimate,
                        size = 40.dp
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        val headline = when (weatherUiState) {
                            WeatherUiState.WaitingForGps -> "Waiting for GPS"
                            is WeatherUiState.Loading -> "Updating weather…"
                            is WeatherUiState.Unavailable -> "Weather unavailable"
                            is WeatherUiState.Available -> "Loading weather…"
                        }
                        val subline = when (weatherUiState) {
                            WeatherUiState.WaitingForGps -> "Move to open sky or refresh once GPS locks."
                            is WeatherUiState.Unavailable -> weatherUiState.reason.ifBlank { "Check network and refresh." }
                            else -> "Fetching live forecast."
                        }
                        Text(
                            text = headline,
                            color = c.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = subline,
                            color = c.textMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            if (alerts.isNotEmpty()) {
                InlineMainWeatherAlertStrip(
                    alerts = alerts,
                    isExpanded = isAlertsExpanded,
                    onToggle = onToggleAlerts
                )
            }
        }
    }
}

/**
 * Section 3: Compact 3-Column Essential Weather Strip (Rain, Wind, Humidity, UV, Visibility, Sun).
 * Displays only metrics backed by reliable non-null data.
 */
@Composable
private fun EssentialWeatherDetailsGrid(
    observation: WeatherObservation,
    fallbackRainProbability: Int?,
    windSpeedUnit: com.example.model.WindSpeedUnit,
    timeFmt: SimpleDateFormat,
    isDark: Boolean
) {
    val c = CtecsTheme.colors
    val rainAccent = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)

    val metrics = remember(observation, fallbackRainProbability, windSpeedUnit, timeFmt, isDark) {
        buildList {
            val rainProb = observation.rainProbabilityPercent ?: fallbackRainProbability
            if (rainProb != null) {
                add(
                    EssentialWeatherMetric(
                        key = "rain",
                        label = "Rain",
                        value = "${rainProb.coerceIn(0, 100)}%",
                        accent = if (rainProb >= 40) rainAccent else null
                    )
                )
            }
            if (observation.windSpeedKmh.isFinite() && observation.windSpeedKmh >= 0.0) {
                add(
                    EssentialWeatherMetric(
                        key = "wind",
                        label = "Wind",
                        value = "${windSpeedUnit.format(observation.windSpeedKmh)} ${observation.windDirectionCompass}"
                    )
                )
            }
            if (observation.humidityPercent in 0..100) {
                add(
                    EssentialWeatherMetric(
                        key = "humidity",
                        label = "Humidity",
                        value = observation.formatHumidity()
                    )
                )
            }
            observation.uvIndex?.takeIf { it.isFinite() && it >= 0.0 }?.let { uv ->
                add(
                    EssentialWeatherMetric(
                        key = "uv",
                        label = "UV",
                        value = String.format(Locale.US, "%.1f", uv)
                    )
                )
            }
            observation.visibilityKm?.takeIf { it.isFinite() && it >= 0.0 }?.let { vis ->
                add(
                    EssentialWeatherMetric(
                        key = "visibility",
                        label = "Visibility",
                        value = String.format(Locale.US, "%.1f km", vis)
                    )
                )
            }
            val sunriseText = observation.sunriseMs?.let { timeFmt.format(Date(it)) }
            val sunsetText = observation.sunsetMs?.let { timeFmt.format(Date(it)) }
            val sunTiming = when {
                sunriseText != null && sunsetText != null -> "$sunriseText / $sunsetText"
                sunriseText != null -> sunriseText
                sunsetText != null -> sunsetText
                else -> null
            }
            if (sunTiming != null) {
                add(
                    EssentialWeatherMetric(
                        key = "sun",
                        label = "Sun",
                        value = sunTiming
                    )
                )
            }
        }
    }

    if (metrics.isEmpty()) return

    val rows = remember(metrics) { metrics.chunked(3) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("weather_details_grid_card")
    ) {
        rows.forEachIndexed { rowIndex, rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { metric ->
                    val colWeight = when (metric.key) {
                        "sun" -> 1.45f
                        "uv" -> 0.70f
                        else -> 1f
                    }
                    Column(
                        modifier = Modifier
                            .weight(colWeight)
                            .testTag("weather_detail_${metric.key}"),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = metric.label,
                            color = c.textMuted,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                        Text(
                            text = metric.value,
                            color = metric.accent ?: c.textPrimary,
                            fontSize = if (metric.key == "sun") 11.sp else 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (rowItems.size < 3) {
                    repeat(3 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (rowIndex < rows.lastIndex) {
                SmartFadeDivider(
                    color = if (c.isDark) c.elevatedSurface else c.subtleSeparator
                )
            }
        }
    }
}

/**
 * Compact inline weather alert inside the Main Weather Card (hidden when empty).
 */
@Composable
private fun InlineMainWeatherAlertStrip(
    alerts: List<WeatherAlertItem>,
    isExpanded: Boolean,
    onToggle: () -> Unit
) {
    if (alerts.isEmpty()) return
    val c = CtecsTheme.colors
    val topAlert = alerts.first()
    val accentColor = when (topAlert.severity) {
        WeatherAlertSeverity.SEVERE -> c.error
        WeatherAlertSeverity.WARNING -> c.warning
        WeatherAlertSeverity.ADVISORY -> c.accent
    }
    val hasExpandableDetail = alerts.size > 1 || topAlert.description.isNotBlank()
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(180),
        label = "weather_alert_chevron"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accentColor.copy(alpha = if (c.isDark) 0.14f else 0.10f))
            .then(
                if (hasExpandableDetail) Modifier.clickable(onClick = onToggle) else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("weather_severe_alerts_section"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = topAlert.severity.label,
                tint = accentColor,
                modifier = Modifier.size(14.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = topAlert.title,
                    color = c.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (alerts.size > 1 && !isExpanded) {
                    Text(
                        text = "+${alerts.size - 1} more",
                        color = accentColor,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            if (hasExpandableDetail) {
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (isExpanded) "Hide alert details" else "Show alert details",
                    tint = accentColor,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevronRotation)
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded && hasExpandableDetail,
            enter = expandVertically(tween(180)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.testTag("weather_alerts_expanded_body")
            ) {
                alerts.forEachIndexed { idx, alert ->
                    if (idx > 0) {
                        SmartFadeDivider(color = accentColor.copy(alpha = 0.22f))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        if (idx > 0) {
                            Text(
                                text = alert.title,
                                color = c.textPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (alert.description.isNotBlank()) {
                            Text(
                                text = alert.description,
                                color = c.textSecondary,
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Section 4: Tiny Compact Horizontally Scrollable Hourly Forecast.
 */
@Composable
private fun CompactHourlyForecastSection(
    hours: List<HourlyWeatherPoint>,
    temperatureUnit: TemperatureUnit,
    is24HourFormat: Boolean,
    isDark: Boolean,
    shouldAnimate: Boolean
) {
    val c = CtecsTheme.colors
    val rainTint = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .padding(vertical = 8.dp)
            .guideAnchor("weather_hourly_section")
            .testTag("weather_dashboard_24h_section"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "HOURLY",
            color = c.textMuted,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(hours, key = { _, pt -> pt.epochMs }) { idx, pt ->
                Column(
                    modifier = Modifier
                        .width(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (idx == 0) c.secondarySurface else Color.Transparent
                        )
                        .padding(horizontal = 3.dp, vertical = 5.dp)
                        .testTag("weather_hourly_card_$idx"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = formatHourlyTimeLabel(pt.localHourOfDay, is24HourFormat),
                        color = if (idx == 0) c.textPrimary else c.textMuted,
                        fontSize = 9.5.sp,
                        fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                    AnimatedWeatherIcon(
                        condition = pt.visualCondition,
                        isDark = isDark,
                        isAnimating = shouldAnimate && idx == 0,
                        isHeavyRain = pt.isHeavyRain,
                        size = 18.dp
                    )
                    Text(
                        text = temperatureUnit.format(pt.temperatureC),
                        color = c.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    if (pt.rainProbabilityPercent >= 15) {
                        Text(
                            text = "${pt.rainProbabilityPercent}%",
                            color = rainTint,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    } else {
                        Spacer(Modifier.height(11.dp))
                    }
                }
            }
        }
    }
}

/**
 * Section 5: Ultra-Compact 7-Day Forecast Rows with subtle temperature range bars.
 */
@Composable
private fun CompactSevenDayForecastSection(
    days: List<DailyWeatherPoint>,
    temperatureUnit: TemperatureUnit,
    isDark: Boolean
) {
    val c = CtecsTheme.colors
    val rainTint = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val dayDateFmt = remember { SimpleDateFormat("EEE, d MMM", Locale.US) }

    val weekMinC = remember(days) { days.minOfOrNull { it.minTempC } ?: 0.0 }
    val weekMaxC = remember(days) { days.maxOfOrNull { it.maxTempC } ?: 40.0 }
    val weekSpanC = (weekMaxC - weekMinC).coerceAtLeast(1.0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("weather_dashboard_7day_section"),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = "7-DAY FORECAST",
            color = c.textMuted,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(bottom = 3.dp)
        )

        days.forEachIndexed { index, day ->
            val startFrac = ((day.minTempC - weekMinC) / weekSpanC).toFloat().coerceIn(0f, 0.85f)
            val endFrac = ((day.maxTempC - weekMinC) / weekSpanC).toFloat().coerceIn(startFrac + 0.12f, 1f)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.5.dp)
                    .testTag("weather_daily_row_${day.dayIndexFromToday}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (day.dayIndexFromToday == 0) "Today" else dayDateFmt.format(Date(day.dateEpochMs)),
                    color = c.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = if (day.dayIndexFromToday == 0) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1.05f)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(0.75f)
                ) {
                    AnimatedWeatherIcon(
                        condition = day.condition,
                        isDark = isDark,
                        isAnimating = false,
                        size = 18.dp
                    )
                    if (day.rainProbabilityPercent >= 15) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WaterDrop,
                                contentDescription = null,
                                tint = rainTint,
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = "${day.rainProbabilityPercent}%",
                                color = rainTint,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = temperatureUnit.format(day.minTempC),
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .width(34.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(if (isDark) c.elevatedSurface else c.subtleSeparator)
                            .drawBehind {
                                val left = size.width * startFrac
                                val right = size.width * endFrac
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(Color(0xFF38BDF8), Color(0xFFF59E0B))
                                    ),
                                    start = Offset(left, size.height * 0.5f),
                                    end = Offset(right, size.height * 0.5f),
                                    strokeWidth = size.height,
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                                )
                            }
                    )
                    Text(
                        text = temperatureUnit.format(day.maxTempC),
                        color = c.textPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            if (index < days.lastIndex) {
                SmartFadeDivider(
                    color = if (c.isDark) c.elevatedSurface else c.subtleSeparator
                )
            }
        }
    }
}
