package com.example.ui.weather

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ActivitySuitabilityAssessment
import com.example.model.ActualSiteMeasurements
import com.example.model.BitumenBinderType
import com.example.model.BituminousBinderGrade
import com.example.model.BituminousMaterialConfig
import com.example.model.ContractSpecificationConfig
import com.example.model.HighwayWorkActivity
import com.example.model.HourlyWorkWindow
import com.example.model.TemperatureUnit
import com.example.model.WindSpeedUnit
import com.example.model.WorkSuitabilityStatus
import com.example.ui.home.AnimatedWeatherIcon
import com.example.ui.theme.CtecsTheme
import com.example.weather.IrcMorthWeatherRuleEngine
import java.util.Locale

/**
 * Curated display order for the Smart Activity Selector matching highway field workflows.
 */
internal val SMART_PREDICTION_ACTIVITIES: List<HighwayWorkActivity> = listOf(
    HighwayWorkActivity.BC_LAYING,
    HighwayWorkActivity.DBM_LAYING,
    HighwayWorkActivity.TACK_COAT_APPLICATION,
    HighwayWorkActivity.PRIME_COAT_APPLICATION,
    HighwayWorkActivity.MILLING_OPERATIONS,
    HighwayWorkActivity.GLASS_GRID_APPLICATION,
    HighwayWorkActivity.CRACK_SEALING,
    HighwayWorkActivity.GSB_OPERATIONS,
    HighwayWorkActivity.WMM_OPERATIONS,
    HighwayWorkActivity.EARTHWORK,
    HighwayWorkActivity.CONCRETE_WORKS,
    HighwayWorkActivity.ROAD_MARKING,
    HighwayWorkActivity.SURFACE_PREPARATION_CLEANING,
    HighwayWorkActivity.GENERAL_HIGHWAY_MAINTENANCE
)

/**
 * Concise, engineer-friendly display name for chips and hourly prediction cards.
 */
internal fun smartActivityLabel(activity: HighwayWorkActivity): String = when (activity) {
    HighwayWorkActivity.BC_LAYING -> "BC Laying"
    HighwayWorkActivity.DBM_LAYING -> "DBM Laying"
    HighwayWorkActivity.TACK_COAT_APPLICATION -> "Tack Coat"
    HighwayWorkActivity.PRIME_COAT_APPLICATION -> "Prime Coat"
    HighwayWorkActivity.MILLING_OPERATIONS -> "Milling"
    HighwayWorkActivity.GLASS_GRID_APPLICATION -> "Glass Grid"
    HighwayWorkActivity.CRACK_SEALING -> "Crack Sealing"
    HighwayWorkActivity.GSB_OPERATIONS -> "GSB"
    HighwayWorkActivity.WMM_OPERATIONS -> "WMM"
    HighwayWorkActivity.EARTHWORK -> "Earthwork"
    HighwayWorkActivity.CONCRETE_WORKS -> "PQC / DLC"
    HighwayWorkActivity.ROAD_MARKING -> "Road Marking"
    HighwayWorkActivity.SURFACE_PREPARATION_CLEANING -> "Surface Prep"
    HighwayWorkActivity.GENERAL_HIGHWAY_MAINTENANCE -> "Maintenance"
}

internal fun formatHourlyTimeLabel(localHourOfDay: Int, is24HourFormat: Boolean): String {
    val h = ((localHourOfDay % 24) + 24) % 24
    return if (is24HourFormat) {
        String.format(Locale.US, "%02d:00", h)
    } else {
        when (h) {
            0 -> "12 AM"
            in 1..11 -> "$h AM"
            12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }
}

/**
 * Smart Hourly Highway Activity Prediction section placed immediately below the Main Weather Card.
 */
@Composable
fun SmartHourlyHighwayPredictionSection(
    selectedActivity: HighwayWorkActivity,
    assessments: List<ActivitySuitabilityAssessment>,
    hourlyWorkTimeline: List<HourlyWorkWindow>,
    contractSpec: ContractSpecificationConfig,
    temperatureUnit: TemperatureUnit,
    is24HourFormat: Boolean,
    isDark: Boolean,
    shouldAnimate: Boolean,
    isCachedForecast: Boolean,
    isStaleForecast: Boolean,
    lastUpdatedLabel: String,
    onSelectActivity: (HighwayWorkActivity) -> Unit,
    modifier: Modifier = Modifier,
    bituminousConfig: BituminousMaterialConfig = BituminousMaterialConfig(),
    windSpeedUnit: WindSpeedUnit = WindSpeedUnit.KMH,
    showBestWorkingWindow: Boolean = true,
    showSuitabilityIndicators: Boolean = true,
    siteMeasurements: ActualSiteMeasurements = ActualSiteMeasurements()
) {
    val c = CtecsTheme.colors
    val isExtendedBituminous = bituminousConfig.usesExtendedBituminousProfile
    val activityLabel = remember(selectedActivity, bituminousConfig) {
        if (bituminousConfig.usesExtendedBituminousProfile) {
            bituminousConfig.resolvedWorkCategoryShortLabel
        } else {
            smartActivityLabel(selectedActivity)
        }
    }

    val bestWindow = remember(selectedActivity, hourlyWorkTimeline, is24HourFormat, activityLabel) {
        IrcMorthWeatherRuleEngine.summarizeBestWorkingWindow(
            activity = selectedActivity,
            timeline = hourlyWorkTimeline,
            is24HourFormat = is24HourFormat,
            activityDisplayLabel = activityLabel
        )
    }

    val defaultConfig = remember { BituminousMaterialConfig() }
    val activeBinderDisplay = remember(selectedActivity, bituminousConfig, contractSpec) {
        when {
            bituminousConfig.usesExtendedBituminousProfile -> bituminousConfig.resolvedBinderLabel
            selectedActivity == HighwayWorkActivity.BC_LAYING || selectedActivity == HighwayWorkActivity.DBM_LAYING -> {
                val grade = bituminousConfig.binderForActivity(selectedActivity)
                val legacyBinder = contractSpec.binderFor(selectedActivity)
                if (bituminousConfig == defaultConfig && legacyBinder != BitumenBinderType.CONVENTIONAL_VG30) {
                    legacyBinder.displayName.substringBefore(" ")
                } else if (grade == BituminousBinderGrade.OTHER_CUSTOM) {
                    bituminousConfig.customBinderSpecification.trim().ifBlank { "Custom Spec" }
                } else {
                    grade.shortLabel
                }
            }
            selectedActivity == HighwayWorkActivity.TACK_COAT_APPLICATION ||
                selectedActivity == HighwayWorkActivity.PRIME_COAT_APPLICATION -> {
                val grade = bituminousConfig.binderForActivity(selectedActivity)
                if (grade == BituminousBinderGrade.OTHER_CUSTOM) {
                    bituminousConfig.customBinderSpecification.trim().ifBlank { "Custom Spec" }
                } else {
                    grade.shortLabel
                }
            }
            else -> ""
        }
    }

    val binderHint = remember(selectedActivity, bituminousConfig, contractSpec, activeBinderDisplay) {
        if (activeBinderDisplay.isBlank()) {
            null
        } else {
            val minTemp = when {
                bituminousConfig.usesExtendedBituminousProfile -> bituminousConfig.effectiveMinSurfaceTempC
                selectedActivity == HighwayWorkActivity.BC_LAYING || selectedActivity == HighwayWorkActivity.DBM_LAYING -> {
                    val grade = bituminousConfig.binderForActivity(selectedActivity)
                    val legacyBinder = contractSpec.binderFor(selectedActivity)
                    if (bituminousConfig == defaultConfig && legacyBinder != BitumenBinderType.CONVENTIONAL_VG30) {
                        legacyBinder.minPavementSurfaceTempC
                    } else if (grade == BituminousBinderGrade.OTHER_CUSTOM) {
                        bituminousConfig.customMinSurfaceTempC
                    } else {
                        grade.standardMinSurfaceTempC
                    }
                }
                else -> {
                    val grade = bituminousConfig.binderForActivity(selectedActivity)
                    if (grade == BituminousBinderGrade.OTHER_CUSTOM) bituminousConfig.customMinSurfaceTempC
                    else grade.standardMinSurfaceTempC
                }
            }
            if (minTemp != null) "$activeBinderDisplay · ≥${minTemp.toInt()}°C"
            else "$activeBinderDisplay · Spec Needed"
        }
    }

    val recommendedWindowEpochSet = remember(hourlyWorkTimeline, bestWindow.state) {
        val targetStatus = when (bestWindow.state) {
            IrcMorthWeatherRuleEngine.BestWindowState.SUITABLE_WINDOW -> WorkSuitabilityStatus.SUITABLE
            IrcMorthWeatherRuleEngine.BestWindowState.CAUTION_WINDOW -> WorkSuitabilityStatus.SUITABLE_WITH_CAUTION
            else -> null
        } ?: return@remember emptySet()

        var bestRun: List<Long> = emptyList()
        var currentRun = mutableListOf<Long>()
        hourlyWorkTimeline.forEach { window ->
            if (window.status == targetStatus) {
                currentRun.add(window.hourPoint.epochMs)
                if (currentRun.size > bestRun.size) {
                    bestRun = currentRun.toList()
                }
            } else {
                currentRun = mutableListOf()
            }
        }
        bestRun.toSet()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .padding(vertical = 8.dp)
            .testTag("highway_work_suitability_section"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Single-line Compact Header: Activity Name + Binder/Spec Badge + Cached Badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val activeStatus = hourlyWorkTimeline.firstOrNull()?.status
                if (activeStatus != null) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(suitabilityColor(activeStatus))
                    )
                }
                Text(
                    text = activityLabel,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("weather_suitability_activity_name")
                )
            }

            Spacer(Modifier.width(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (binderHint != null) {
                    val isSpecNeeded = binderHint.contains("Spec Needed")
                    Text(
                        text = binderHint,
                        color = if (isSpecNeeded) c.warning else c.textSecondary,
                        fontSize = 9.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .testTag("weather_prediction_binder_badge")
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isSpecNeeded) c.warning.copy(alpha = if (isDark) 0.16f else 0.11f)
                                else c.secondarySurface
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (isCachedForecast || isStaleForecast) {
                    val badgeLabel = buildString {
                        append(if (isCachedForecast) "Cached" else "Stale")
                        if (lastUpdatedLabel.isNotBlank()) {
                            append(" · ")
                            append(lastUpdatedLabel)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(c.warning.copy(alpha = if (isDark) 0.16f else 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .semantics(mergeDescendants = true) {}
                            .testTag("hourly_prediction_cache_badge")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "Cached forecast timestamp",
                            tint = c.warning,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = badgeLabel,
                            color = c.warning,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Compact Horizontally Scrollable Activity Selector (BC / DBM / Tack Coat first)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("smart_activity_selector_row")
        ) {
            if (isExtendedBituminous) {
                item(key = "configured_extended_bituminous") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.accent.copy(alpha = if (isDark) 0.24f else 0.14f))
                            .border(1.dp, c.accent.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("activity_chip_configured_bituminous")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(
                                    hourlyWorkTimeline.firstOrNull()?.status?.let { suitabilityColor(it) } ?: c.accent
                                )
                        )
                        Text(
                            text = bituminousConfig.resolvedWorkCategoryShortLabel,
                            color = c.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
            items(SMART_PREDICTION_ACTIVITIES, key = { it.name }) { activity ->
                val isSelected = !isExtendedBituminous && activity == selectedActivity
                val itemStatus = assessments.firstOrNull { it.activity == activity }?.status
                val dotColor = itemStatus?.let { suitabilityColor(it) } ?: c.textMuted
                val chipBg = if (isSelected) {
                    c.accent.copy(alpha = if (isDark) 0.22f else 0.14f)
                } else {
                    c.secondarySurface
                }
                val chipBorder = if (isSelected) c.accent.copy(alpha = 0.65f) else Color.Transparent

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(chipBg)
                        .border(1.dp, chipBorder, RoundedCornerShape(8.dp))
                        .clickable { onSelectActivity(activity) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("activity_chip_${activity.name.lowercase()}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = smartActivityLabel(activity),
                        color = if (isSelected) c.accent else c.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        // Highlighted Compact Work Recommendation Strip
        if (showBestWorkingWindow) {
            val windowAccent = when (bestWindow.state) {
                IrcMorthWeatherRuleEngine.BestWindowState.SUITABLE_WINDOW -> c.success
                IrcMorthWeatherRuleEngine.BestWindowState.CAUTION_WINDOW -> c.warning
                IrcMorthWeatherRuleEngine.BestWindowState.NO_SUITABLE_WINDOW -> c.error
                IrcMorthWeatherRuleEngine.BestWindowState.INCOMPLETE_DATA -> c.textMuted
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(windowAccent.copy(alpha = if (isDark) 0.14f else 0.09f))
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .semantics(mergeDescendants = true) {}
                    .testTag("weather_best_working_window"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = "Best working window",
                    tint = windowAccent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = bestWindow.summaryText,
                    color = c.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Tiny Horizontally Scrollable Hourly Work Cards
        if (hourlyWorkTimeline.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.secondarySurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .semantics(mergeDescendants = true) {}
                    .testTag("hourly_prediction_unavailable"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudOff,
                    contentDescription = "Forecast unavailable",
                    tint = c.textMuted,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Hourly forecast unavailable — verify site conditions.",
                    color = c.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
            }
        } else {
            val displayTimeline = remember(hourlyWorkTimeline) {
                hourlyWorkTimeline.take(24)
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_hourly_prediction_row")
            ) {
                itemsIndexed(
                    items = displayTimeline,
                    key = { _, item -> "${item.activity.name}_${item.workCategoryLabel}_${item.binderGradeLabel}_${item.hourPoint.epochMs}" }
                ) { index, window ->
                    val cardSurfaceTemp = window.measuredSurfaceTempC
                        ?: if (index == 0) siteMeasurements.pavementSurfaceTempC else null
                    val compactActivityText = if (isExtendedBituminous) {
                        window.workCategoryLabel.ifBlank { activityLabel }
                    } else {
                        activityLabel
                    }
                    SmartHourlyPredictionCard(
                        index = index,
                        window = window,
                        activityLabel = compactActivityText,
                        binderGradeLabel = window.binderGradeLabel.ifBlank { activeBinderDisplay },
                        measuredSurfaceTempC = cardSurfaceTemp,
                        temperatureUnit = temperatureUnit,
                        windSpeedUnit = windSpeedUnit,
                        is24HourFormat = is24HourFormat,
                        isDark = isDark,
                        shouldAnimate = shouldAnimate && index == 0,
                        showSuitabilityBadge = showSuitabilityIndicators,
                        isInRecommendedWindow = showBestWorkingWindow &&
                            window.hourPoint.epochMs in recommendedWindowEpochSet
                    )
                }
            }
        }

        // Minimal Single-Line Advisory Note
        Text(
            text = "Advisory (MoRTH / IRC) — verify site conditions & JMF.",
            color = c.textMuted,
            fontSize = 9.5.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("weather_engineer_disclaimer")
        )
    }
}

@Composable
private fun SmartHourlyPredictionCard(
    index: Int,
    window: HourlyWorkWindow,
    activityLabel: String,
    binderGradeLabel: String,
    measuredSurfaceTempC: Double?,
    temperatureUnit: TemperatureUnit,
    windSpeedUnit: WindSpeedUnit,
    is24HourFormat: Boolean,
    isDark: Boolean,
    shouldAnimate: Boolean,
    showSuitabilityBadge: Boolean,
    isInRecommendedWindow: Boolean
) {
    val c = CtecsTheme.colors
    val pt = window.hourPoint
    val statusColor = suitabilityColor(window.status)
    val statusLabel = if (window.insufficientSpecData) "Insufficient Spec" else suitabilityStatusLabel(window.status)
    val rainTint = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)

    Surface(
        shape = RoundedCornerShape(11.dp),
        color = c.secondarySurface,
        border = BorderStroke(
            width = 0.85.dp,
            color = statusColor.copy(alpha = if (isDark) 0.34f else 0.28f)
        ),
        modifier = Modifier
            .width(138.dp)
            .testTag("hourly_prediction_card_$index")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.5.dp)
        ) {
            // Row 1: Time + Status Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatHourlyTimeLabel(pt.localHourOfDay, is24HourFormat),
                    color = c.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.testTag("hourly_prediction_time_$index")
                )

                if (showSuitabilityBadge) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(statusColor.copy(alpha = if (isDark) 0.18f else 0.12f))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                            .semantics(mergeDescendants = true) {}
                            .testTag("hourly_prediction_status_$index")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(4.5.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = statusLabel,
                            color = statusColor,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Row 2: Compact Activity + Binder Tag
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = activityLabel,
                    color = c.accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 3.dp)
                        .testTag("hourly_prediction_activity_$index")
                )
                if (binderGradeLabel.isNotBlank()) {
                    Text(
                        text = binderGradeLabel,
                        color = c.textPrimary,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(c.surface.copy(alpha = 0.85f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .testTag("hourly_prediction_binder_$index")
                    )
                }
            }

            // Row 3: Tiny Weather Icon + Temp + optional Surface Temp / Best Tag
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AnimatedWeatherIcon(
                        condition = pt.visualCondition,
                        isDark = isDark,
                        isAnimating = shouldAnimate,
                        isHeavyRain = pt.isHeavyRain,
                        size = 16.dp
                    )
                    Text(
                        text = if (pt.temperatureC.isFinite()) temperatureUnit.format(pt.temperatureC) else "—",
                        color = c.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.testTag("hourly_prediction_temp_$index")
                    )
                }

                if (measuredSurfaceTempC != null && measuredSurfaceTempC.isFinite()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(c.surface.copy(alpha = 0.75f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .testTag("hourly_prediction_surface_temp_$index")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Thermostat,
                            contentDescription = "Measured pavement surface temperature",
                            tint = c.accent,
                            modifier = Modifier.size(9.5.dp)
                        )
                        Text(
                            text = temperatureUnit.format(measuredSurfaceTempC),
                            color = c.textSecondary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                } else if (isInRecommendedWindow) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(statusColor.copy(alpha = if (isDark) 0.14f else 0.09f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .testTag("hourly_prediction_best_window_badge_$index")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Recommended working window",
                            tint = statusColor,
                            modifier = Modifier.size(9.5.dp)
                        )
                        Text(
                            text = "Best",
                            color = statusColor,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            // Row 4: Ultra-Compact Rain %, Wind & Humidity
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WaterDrop,
                        contentDescription = "Rain probability",
                        tint = if (pt.rainProbabilityPercent >= 35) rainTint else c.textMuted,
                        modifier = Modifier.size(9.5.dp)
                    )
                    Text(
                        text = if (pt.rainProbabilityPercent in 0..100) "${pt.rainProbabilityPercent}%" else "—",
                        color = if (pt.rainProbabilityPercent >= 35) rainTint else c.textSecondary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Air,
                        contentDescription = "Wind speed",
                        tint = if (pt.windSpeedKmh > 35.0) c.warning else c.textMuted,
                        modifier = Modifier.size(9.5.dp)
                    )
                    Text(
                        text = if (pt.windSpeedKmh.isFinite() && pt.windSpeedKmh >= 0.0) {
                            windSpeedUnit.format(pt.windSpeedKmh)
                        } else {
                            "—"
                        },
                        color = if (pt.windSpeedKmh > 35.0) c.warning else c.textSecondary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }

                if (pt.humidityPercent in 0..100) {
                    Text(
                        text = "${pt.humidityPercent}% RH",
                        color = if (pt.humidityPercent >= 88) c.warning else c.textMuted,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("hourly_prediction_humidity_$index")
                    )
                }
            }

            // Row 5: Concise 2-line work condition reason
            Text(
                text = window.primaryReason,
                color = c.textSecondary,
                fontSize = 9.5.sp,
                lineHeight = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hourly_prediction_reason_$index")
            )
        }
    }
}

internal fun suitabilityStatusLabel(status: WorkSuitabilityStatus): String = when (status) {
    WorkSuitabilityStatus.SUITABLE -> "Suitable"
    WorkSuitabilityStatus.SUITABLE_WITH_CAUTION -> "Caution"
    WorkSuitabilityStatus.NOT_RECOMMENDED -> "Not Recommended"
    WorkSuitabilityStatus.INSUFFICIENT_DATA -> "Insufficient Data"
}

@Composable
internal fun suitabilityColor(status: WorkSuitabilityStatus): Color {
    val c = CtecsTheme.colors
    return when (status) {
        WorkSuitabilityStatus.SUITABLE -> c.success
        WorkSuitabilityStatus.SUITABLE_WITH_CAUTION -> c.warning
        WorkSuitabilityStatus.NOT_RECOMMENDED -> c.error
        WorkSuitabilityStatus.INSUFFICIENT_DATA -> c.textMuted
    }
}
