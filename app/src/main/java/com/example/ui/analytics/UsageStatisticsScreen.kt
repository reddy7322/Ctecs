package com.example.ui.analytics

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.analytics.CtecsFeatureModule
import com.example.analytics.DailyTrendPoint
import com.example.analytics.FeatureUsageSummary
import com.example.analytics.LocalUsageAnalyticsStore
import com.example.analytics.UsageDashboardSnapshot
import com.example.analytics.UsageDateRange
import com.example.analytics.UsageFormatters
import com.example.analytics.UsageSessionRecord
import com.example.analytics.WeeklyComparisonSummary
import com.example.system.DeviceBatteryPerformanceSnapshot
import com.example.system.DevicePerformanceInspector
import com.example.system.SystemAodInspector
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilArtActionIcons
import com.example.ui.theme.PencilArtSpacing
import com.example.ui.theme.PencilArtToolbar
import com.example.ui.theme.PencilHandFontFamily
import com.example.ui.theme.pencilNotebookSurface
import com.example.ui.theme.pencilOutline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Dynamic, battery-conscious, local-only CTECS Usage Statistics dashboard.
 *
 * Design & Performance Guarantees:
 * - True AMOLED `#000000` dark theme + clean light theme parity via `CtecsTheme.colors`.
 * - Borderless translucent tonal cards with smooth fades and CTECS blue accents.
 * - One-shot lifecycle-aware chart draw animations (zero continuous background animation loops).
 * - Displays ONLY actual recorded local data (`N/A` when unavailable) and explicitly separates
 *   actual device measurements from labeled estimates.
 * - Explicit user-approval dialogs before opening Android AOD or Battery Optimization settings.
 */
@Composable
fun UsageStatisticsScreen(
    analyticsStore: LocalUsageAnalyticsStore,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onNavigateBack)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val c = CtecsTheme.colors
    val isDark = c.isDark

    var selectedRange by remember { mutableStateOf(UsageDateRange.SEVEN_DAYS) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var isPageResumed by remember { mutableStateOf(true) }
    var showAllModules by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showBatterySettingsConfirmDialog by remember { mutableStateOf(false) }
    var showAodSettingsConfirmDialog by remember { mutableStateOf(false) }

    val collectionEnabled by analyticsStore.collectionEnabled.collectAsStateWithLifecycle()
    val dataRevision by analyticsStore.dataRevision.collectAsStateWithLifecycle()

    // Pause/simplify animations when screen is inactive to avoid unnecessary battery draw
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isPageResumed = true
                    analyticsStore.checkpointActiveDurations()
                    refreshNonce++
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isPageResumed = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snapshot: UsageDashboardSnapshot = remember(selectedRange, dataRevision, refreshNonce) {
        analyticsStore.getDashboardSnapshot(
            dateRange = selectedRange,
            forceRefresh = false
        )
    }

    val devicePerf: DeviceBatteryPerformanceSnapshot = remember(context, refreshNonce) {
        DevicePerformanceInspector.inspect(context)
    }

    val estimatedConsumptionPct = remember(
        snapshot.screenOnDurationMs,
        snapshot.totalActiveTrackingMs,
        snapshot.cameraUsageMs
    ) {
        DevicePerformanceInspector.estimateCtecsActivityConsumptionPercent(
            screenOnDurationMs = snapshot.screenOnDurationMs,
            gpsTrackingDurationMs = snapshot.totalActiveTrackingMs,
            cameraUsageDurationMs = snapshot.cameraUsageMs
        )
    }

    // One-shot smooth draw progress whenever date range changes (instant when inactive)
    val chartProgress = remember { Animatable(0f) }
    LaunchedEffect(selectedRange, refreshNonce, isPageResumed) {
        if (!isPageResumed) {
            chartProgress.snapTo(1f)
        } else {
            chartProgress.snapTo(0f)
            chartProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
            )
        }
    }

    val cardBg = when {
        c.isPencilArt -> c.surface.copy(alpha = 0.92f)
        isDark -> Color(0xFF0C1018)
        else -> Color(0xFFF4F7FB)
    }
    val cardElevatedBg = when {
        c.isPencilArt -> c.secondarySurface
        isDark -> Color(0xFF121826)
        else -> Color(0xFFEAF0F8)
    }
    val lastUpdatedFormatted = remember(snapshot.lastUpdatedMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(snapshot.lastUpdatedMs))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilNotebookSurface(enabled = true, isDark = isDark)
                } else {
                    Modifier.background(c.background)
                }
            )
            .testTag("usage_statistics_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (c.isPencilArt) Modifier else Modifier.statusBarsPadding())
                .navigationBarsPadding()
        ) {
            // ============================================================
            // HEADER: Back + Title + Reporting Period + Last Updated + Refresh
            // ============================================================
            if (c.isPencilArt) {
                PencilArtToolbar(
                    title = "Usage Statistics",
                    subtitle = "${snapshot.reportingPeriodLabel} • Updated $lastUpdatedFormatted",
                    onNavigateBack = onNavigateBack,
                    backTestTag = "usage_stats_back_button",
                    titleTestTag = "usage_stats_title",
                    subtitleTestTag = "usage_stats_reporting_period",
                    applyStatusBarsPadding = true,
                    showBottomRule = true,
                    actions = {
                        IconButton(
                            onClick = {
                                analyticsStore.checkpointActiveDurations()
                                refreshNonce++
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .testTag("usage_stats_refresh_button")
                        ) {
                            Icon(
                                imageVector = PencilArtActionIcons.Refresh,
                                contentDescription = "Refresh Statistics",
                                tint = c.accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("usage_stats_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = c.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = "Usage Statistics",
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary,
                            maxLines = 1,
                            modifier = Modifier.testTag("usage_stats_title")
                        )
                        Text(
                            text = "${snapshot.reportingPeriodLabel} • Updated $lastUpdatedFormatted",
                            fontSize = 11.sp,
                            color = c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("usage_stats_reporting_period")
                        )
                    }

                    IconButton(
                        onClick = {
                            analyticsStore.checkpointActiveDurations()
                            refreshNonce++
                        },
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("usage_stats_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh Statistics",
                            tint = c.accent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            // ============================================================
            // COMPACT DATE RANGE SELECTOR: Today | 7 Days | 30 Days | All Time
            // ============================================================
            val rangeShape = RoundedCornerShape(if (c.isPencilArt) PencilArtSpacing.CardCornerRadius else 11.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (c.isPencilArt) PencilArtSpacing.ContentHorizontalPadding else 14.dp,
                        vertical = if (c.isPencilArt) 6.dp else 4.dp
                    )
                    .height(36.dp)
                    .clip(rangeShape)
                    .background(cardBg)
                    .then(
                        if (c.isPencilArt) {
                            Modifier.pencilOutline(
                                color = c.outline.copy(alpha = 0.55f),
                                strokeWidth = 0.9.dp,
                                cornerRadius = PencilArtSpacing.CardCornerRadius
                            )
                        } else {
                            Modifier
                        }
                    )
                    .padding(3.dp)
                    .testTag("usage_stats_date_range_selector"),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                UsageDateRange.entries.forEach { range ->
                    val selected = selectedRange == range
                    val pillBg by animateColorAsState(
                        targetValue = if (selected) c.accent else Color.Transparent,
                        animationSpec = tween(160),
                        label = "range_bg_${range.name}"
                    )
                    val pillText by animateColorAsState(
                        targetValue = if (selected) c.onAccent else c.textSecondary,
                        animationSpec = tween(160),
                        label = "range_fg_${range.name}"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(8.dp))
                            .background(pillBg)
                            .clickable(role = Role.RadioButton) { selectedRange = range }
                            .testTag("usage_stats_range_${range.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = range.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = pillText,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // ============================================================
            // SCROLLABLE DYNAMIC DASHBOARD CONTENT
            // ============================================================
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("usage_stats_scroll_list"),
                    contentPadding = PaddingValues(
                        horizontal = if (c.isPencilArt) PencilArtSpacing.ContentHorizontalPadding else 14.dp,
                        vertical = if (c.isPencilArt) 8.dp else 10.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (c.isPencilArt) 10.dp else 12.dp)
                ) {
                    // A. OVERVIEW STATISTICS (2x3 Compact Animated Cards)
                    item(key = "overview_section") {
                        AnimatedContent(
                            targetState = snapshot,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                            label = "overview_range_transition"
                        ) { snap ->
                            OverviewStatisticsGrid(
                                snapshot = snap,
                                progress = chartProgress.value,
                                cardBg = cardBg
                            )
                        }
                    }

                    // B. FEATURE-WISE USAGE ANALYTICS (All 12 Modules)
                    item(key = "feature_wise_section") {
                        FeatureWiseUsageSection(
                            features = snapshot.featureSummaries,
                            progress = chartProgress.value,
                            showAllModules = showAllModules,
                            onToggleShowAll = { showAllModules = !showAllModules },
                            cardBg = cardBg,
                            trackBg = cardElevatedBg
                        )
                    }

                    // C1. DAILY USAGE TREND CHART
                    item(key = "daily_trend_chart") {
                        DailyUsageTrendCard(
                            points = snapshot.dailyTrend,
                            progress = chartProgress.value,
                            cardBg = cardBg,
                            highlightBg = cardElevatedBg
                        )
                    }

                    // C2. HOURLY ACTIVITY DISTRIBUTION
                    item(key = "hourly_activity_chart") {
                        HourlyActivityCard(
                            hourlyMs = snapshot.hourlyActivityMs,
                            peakHour = snapshot.peakHour,
                            progress = chartProgress.value,
                            cardBg = cardBg
                        )
                    }

                    // C3. FEATURE USAGE DISTRIBUTION (Interactive Animated Donut Chart)
                    item(key = "feature_donut_chart") {
                        FeatureDistributionDonutCard(
                            features = snapshot.featureSummaries,
                            progress = chartProgress.value,
                            cardBg = cardBg,
                            chipBg = cardElevatedBg
                        )
                    }

                    // C4. WEEKLY COMPARISON
                    item(key = "weekly_comparison_card") {
                        WeeklyComparisonCard(
                            comparison = snapshot.weeklyComparison,
                            progress = chartProgress.value,
                            cardBg = cardBg,
                            trackBg = cardElevatedBg
                        )
                    }

                    // C5. SESSION ANALYTICS & RECENT SESSION HISTORY
                    item(key = "session_analytics_card") {
                        SessionAnalyticsCard(
                            snapshot = snapshot,
                            cardBg = cardBg,
                            rowBg = cardElevatedBg
                        )
                    }

                    // D. GPS & FIELD ACTIVITY STATISTICS (Operational Metrics)
                    item(key = "gps_field_activity_card") {
                        FieldActivityStatisticsCard(
                            snapshot = snapshot,
                            cardBg = cardBg,
                            tileBg = cardElevatedBg
                        )
                    }

                    // E. BATTERY, AOD & PERFORMANCE STATISTICS
                    item(key = "battery_performance_card") {
                        BatteryAndPerformanceCard(
                            devicePerf = devicePerf,
                            gpsDurationMs = snapshot.totalActiveTrackingMs,
                            screenOnDurationMs = snapshot.screenOnDurationMs,
                            estimatedConsumptionPct = estimatedConsumptionPct,
                            onRequestBatterySettings = { showBatterySettingsConfirmDialog = true },
                            onRequestAodSettings = { showAodSettingsConfirmDialog = true },
                            cardBg = cardBg,
                            tileBg = cardElevatedBg
                        )
                    }

                    // F. LOCAL PRIVACY, COLLECTION TOGGLE & CLEAR USAGE HISTORY
                    item(key = "privacy_and_controls_card") {
                        PrivacyAndHistoryControlsCard(
                            collectionEnabled = collectionEnabled,
                            onToggleCollection = { enabled ->
                                analyticsStore.setCollectionEnabled(enabled)
                            },
                            onRequestClearHistory = { showClearConfirmDialog = true },
                            cardBg = cardBg,
                            actionBg = cardElevatedBg
                        )
                    }

                    item(key = "bottom_spacer") {
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                // Subtle top & bottom fade margins (skipped in Pencil Art to preserve notebook ruling)
                if (!c.isPencilArt) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(c.background, Color.Transparent)))
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, c.background)))
                    )
                }
            }
        }
    }

    // Confirmation Dialog: Clear Local Usage History ONLY
    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            containerColor = if (isDark) Color(0xFF0E131E) else c.surface,
            title = {
                Text(
                    text = "Clear Usage History?",
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
            },
            text = {
                Text(
                    text = "This removes only local app usage analytics and session history on this device.\n\nYour project data, photographs, videos, GPS calibration, KMZ/KML files, survey records, DPR documents, weather reports, and application settings will NOT be deleted.",
                    fontSize = 12.5.sp,
                    color = c.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        analyticsStore.clearUsageHistory()
                        refreshNonce++
                    },
                    modifier = Modifier.testTag("usage_stats_confirm_clear_button")
                ) {
                    Text("Clear History", fontWeight = FontWeight.Bold, color = c.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text("Cancel", color = c.textSecondary)
                }
            },
            modifier = Modifier.testTag("usage_stats_clear_confirm_dialog")
        )
    }

    // Explicit User-Approval Dialog: Android Battery Optimization Settings
    if (showBatterySettingsConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showBatterySettingsConfirmDialog = false },
            containerColor = if (isDark) Color(0xFF0E131E) else c.surface,
            title = {
                Text(
                    text = "Android Battery Optimization",
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
            },
            text = {
                Text(
                    text = "Current status: ${devicePerf.batteryOptimizationLabel}.\n\nOnly adjust battery optimization if you require uninterrupted background GPS or KM Stone arrival alerts while the screen is off. CTECS never requests exemption silently—if you keep Android's default optimization, CTECS continues normal battery-friendly operation.",
                    fontSize = 12.5.sp,
                    color = c.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBatterySettingsConfirmDialog = false
                        try {
                            context.startActivity(
                                DevicePerformanceInspector.buildUserApprovedBatterySettingsIntent(context)
                            )
                        } catch (_: Throwable) {}
                    },
                    modifier = Modifier.testTag("usage_stats_confirm_battery_settings_btn")
                ) {
                    Text("Open Android Settings", fontWeight = FontWeight.Bold, color = c.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatterySettingsConfirmDialog = false }) {
                    Text("Keep Current", color = c.textSecondary)
                }
            },
            modifier = Modifier.testTag("usage_stats_battery_confirm_dialog")
        )
    }

    // Explicit User-Approval Dialog: Android Device AOD Settings
    if (showAodSettingsConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAodSettingsConfirmDialog = false },
            containerColor = if (isDark) Color(0xFF0E131E) else c.surface,
            title = {
                Text(
                    text = "Android Always-On Display (AOD)",
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
            },
            text = {
                Text(
                    text = "Detected Device AOD: ${devicePerf.deviceAodSnapshot.status.label} (${devicePerf.deviceAodSnapshot.manufacturer}).\n\nCTECS strictly respects your device's AOD setting and never changes it automatically. Android Device AOD, CTECS Chainage Screensaver, and normal screen timeout operate independently. Open Android Display Settings only if you want to change AOD manually.",
                    fontSize = 12.5.sp,
                    color = c.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAodSettingsConfirmDialog = false
                        try {
                            context.startActivity(
                                SystemAodInspector.buildUserApprovedAodSettingsIntent(context)
                            )
                        } catch (_: Throwable) {}
                    },
                    modifier = Modifier.testTag("usage_stats_confirm_aod_settings_btn")
                ) {
                    Text("Open Display Settings", fontWeight = FontWeight.Bold, color = c.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAodSettingsConfirmDialog = false }) {
                    Text("Keep Current", color = c.textSecondary)
                }
            },
            modifier = Modifier.testTag("usage_stats_aod_confirm_dialog")
        )
    }
}

// ============================================================================
// A. OVERVIEW STATISTICS GRID
// ============================================================================
@Composable
private fun OverviewStatisticsGrid(
    snapshot: UsageDashboardSnapshot,
    progress: Float,
    cardBg: Color
) {
    val c = CtecsTheme.colors
    val animatedTotalMs = (snapshot.totalAppUsageMs * progress).toLong()
    val animatedSessions = (snapshot.appSessionCount * progress).roundToInt()
    val animatedAvgDailyMs = snapshot.averageDailyUsageMs?.let { (it * progress).toLong() }
    val animatedTrackingMs = (snapshot.totalActiveTrackingMs * progress).toLong()
    val animatedCameraMs = (snapshot.cameraUsageMs * progress).toLong()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("usage_stats_overview_grid"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SectionHeading(title = "Overview", badge = "Recorded")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OverviewMetricTile(
                icon = Icons.Rounded.AccessTime,
                label = "Total App Usage",
                value = if (snapshot.totalAppUsageMs > 0L) UsageFormatters.formatDuration(animatedTotalMs.coerceAtLeast(1_000L)) else "N/A",
                accent = c.accent,
                bg = cardBg,
                tag = "overview_total_usage",
                modifier = Modifier.weight(1f)
            )
            OverviewMetricTile(
                icon = Icons.Rounded.History,
                label = "App Sessions",
                value = if (snapshot.appSessionCount > 0) animatedSessions.coerceAtLeast(1).toString() else "N/A",
                accent = Color(0xFF818CF8),
                bg = cardBg,
                tag = "overview_sessions",
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OverviewMetricTile(
                icon = Icons.Rounded.Schedule,
                label = "Avg Daily Usage",
                value = if (animatedAvgDailyMs != null && snapshot.averageDailyUsageMs != null) {
                    UsageFormatters.formatDuration(animatedAvgDailyMs.coerceAtLeast(1_000L))
                } else "N/A",
                accent = Color(0xFF2DD4BF),
                bg = cardBg,
                tag = "overview_avg_daily",
                modifier = Modifier.weight(1f)
            )
            OverviewMetricTile(
                icon = Icons.Rounded.Star,
                label = "Most Used Feature",
                value = snapshot.mostUsedFeature?.displayName ?: "N/A",
                accent = Color(0xFFF59E0B),
                bg = cardBg,
                tag = "overview_most_used",
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OverviewMetricTile(
                icon = Icons.Rounded.GpsFixed,
                label = "Active Tracking",
                value = if (snapshot.totalActiveTrackingMs > 0L) UsageFormatters.formatDuration(animatedTrackingMs.coerceAtLeast(1_000L)) else "N/A",
                accent = Color(0xFF34D399),
                bg = cardBg,
                tag = "overview_active_tracking",
                modifier = Modifier.weight(1f)
            )
            OverviewMetricTile(
                icon = Icons.Rounded.CameraAlt,
                label = "Camera Usage",
                value = if (snapshot.cameraUsageMs > 0L) UsageFormatters.formatDuration(animatedCameraMs.coerceAtLeast(1_000L)) else "N/A",
                accent = Color(0xFF60A5FA),
                bg = cardBg,
                tag = "overview_camera_usage",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun OverviewMetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    bg: Color,
    tag: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = c.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ============================================================================
// B. FEATURE-WISE USAGE ANALYTICS (ALL 12 MODULES)
// ============================================================================
@Composable
private fun FeatureWiseUsageSection(
    features: List<FeatureUsageSummary>,
    progress: Float,
    showAllModules: Boolean,
    onToggleShowAll: () -> Unit,
    cardBg: Color,
    trackBg: Color
) {
    val c = CtecsTheme.colors
    val activeCount = features.count { it.visits > 0 || it.activeDurationMs > 0L }
    val displayed = if (showAllModules) features else features.take(6)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_feature_wise_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Feature-Wise Analytics",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
                Text(
                    text = "$activeCount of ${CtecsFeatureModule.entries.size} modules used in period",
                    fontSize = 10.5.sp,
                    color = c.textSecondary
                )
            }
            Text(
                text = if (showAllModules) "Top 6" else "All 12",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.accent.copy(alpha = 0.12f))
                    .clickable(onClick = onToggleShowAll)
                    .padding(horizontal = 9.dp, vertical = 4.dp)
                    .testTag("usage_stats_toggle_all_modules")
            )
        }

        displayed.forEach { item ->
            val modColor = Color(item.module.colorHex)
            val barFraction = ((item.percentage / 100f).coerceIn(0f, 1f)) * progress
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("usage_feature_row_${item.module.id}"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(modColor)
                        )
                        Text(
                            text = item.module.displayName,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (item.activeDurationMs > 0L) {
                            "${UsageFormatters.formatDurationCompact(item.activeDurationMs)} • ${item.percentage.roundToInt()}%"
                        } else if (item.visits > 0) {
                            "${item.visits} visit${if (item.visits == 1) "" else "s"}"
                        } else {
                            "0m"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.activeDurationMs > 0L || item.visits > 0) c.textPrimary else c.textMuted
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(trackBg)
                ) {
                    if (barFraction > 0.005f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(barFraction.coerceAtLeast(0.02f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(modColor.copy(alpha = 0.75f), modColor)
                                    )
                                )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${item.visits} visit${if (item.visits == 1) "" else "s"}",
                        fontSize = 10.sp,
                        color = c.textMuted
                    )
                    Text(
                        text = "Last: ${UsageFormatters.formatLastAccessed(item.lastAccessedMs)}",
                        fontSize = 10.sp,
                        color = c.textMuted
                    )
                }
            }
        }
    }
}

// ============================================================================
// C1. DAILY USAGE TREND CHART
// ============================================================================
@Composable
private fun DailyUsageTrendCard(
    points: List<DailyTrendPoint>,
    progress: Float,
    cardBg: Color,
    highlightBg: Color
) {
    val c = CtecsTheme.colors
    var selectedIdx by remember(points) { mutableIntStateOf(points.lastIndex.coerceAtLeast(0)) }
    val selectedPoint = points.getOrNull(selectedIdx)
    val maxDuration = (points.maxOfOrNull { it.activeDurationMs } ?: 0L).coerceAtLeast(1L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_chart_daily_trend"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Daily Usage Trend",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
                Text(
                    text = if (selectedPoint != null) {
                        "${selectedPoint.shortLabel}: ${UsageFormatters.formatDurationCompact(selectedPoint.activeDurationMs)} • ${selectedPoint.sessionCount} session${if (selectedPoint.sessionCount == 1) "" else "s"}"
                    } else "No recorded daily activity",
                    fontSize = 11.sp,
                    color = c.accent,
                    fontWeight = FontWeight.Medium
                )
            }
            Icon(
                imageVector = Icons.Rounded.Timeline,
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(18.dp)
            )
        }

        if (points.isEmpty() || points.all { it.activeDurationMs == 0L }) {
            EmptyChartNote(text = "Active daily durations will appear here as you use CTECS.")
        } else {
            val accentColor = c.accent
            val barIdleColor = c.accent.copy(alpha = 0.32f)
            val trackColor = highlightBg
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            if (points.isNotEmpty() && size.width > 0) {
                                val slotW = size.width.toFloat() / points.size
                                val tapped = (offset.x / slotW).toInt().coerceIn(0, points.lastIndex)
                                selectedIdx = tapped
                            }
                        }
                    }
            ) {
                val count = points.size
                val slotW = size.width / count
                val barW = (slotW * 0.56f).coerceIn(8f, 34f)
                val maxBarH = size.height - 8f

                points.forEachIndexed { idx, pt ->
                    val left = idx * slotW + (slotW - barW) / 2f
                    // Subtle background track
                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset(left, 4f),
                        size = Size(barW, maxBarH),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                    val ratio = (pt.activeDurationMs.toFloat() / maxDuration.toFloat()).coerceIn(0f, 1f) * progress
                    val barH = (maxBarH * ratio).coerceAtLeast(if (pt.activeDurationMs > 0L) 6f else 0f)
                    if (barH > 0f) {
                        drawRoundRect(
                            color = if (idx == selectedIdx) accentColor else barIdleColor,
                            topLeft = Offset(left, 4f + (maxBarH - barH)),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                    }
                }
            }

            // Compact X-axis labels
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val step = if (points.size > 7) 2 else 1
                points.forEachIndexed { idx, pt ->
                    if (idx % step == 0 || idx == points.lastIndex) {
                        Text(
                            text = pt.shortLabel,
                            fontSize = 9.5.sp,
                            fontWeight = if (idx == selectedIdx) FontWeight.Bold else FontWeight.Normal,
                            color = if (idx == selectedIdx) c.accent else c.textMuted,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// C2. HOURLY ACTIVITY DISTRIBUTION (24-HOUR BAR CHART)
// ============================================================================
@Composable
private fun HourlyActivityCard(
    hourlyMs: List<Long>,
    peakHour: Int?,
    progress: Float,
    cardBg: Color
) {
    val c = CtecsTheme.colors
    val maxMs = (hourlyMs.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val hasData = hourlyMs.any { it > 0L }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_chart_hourly"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Hourly Activity",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
                Text(
                    text = if (peakHour != null) "Peak window: ${UsageFormatters.formatHourRange(peakHour)}" else "Most active period: N/A",
                    fontSize = 11.sp,
                    color = c.textSecondary
                )
            }
            Icon(
                imageVector = Icons.Rounded.BarChart,
                contentDescription = null,
                tint = Color(0xFF2DD4BF),
                modifier = Modifier.size(18.dp)
            )
        }

        if (!hasData) {
            EmptyChartNote(text = "24-hour distribution appears once active usage is recorded.")
        } else {
            val peakColor = Color(0xFF2DD4BF)
            val normalColor = c.accent.copy(alpha = 0.50f)
            val emptyBar = c.textMuted.copy(alpha = 0.14f)

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
            ) {
                val count = 24
                val slotW = size.width / count
                val barW = (slotW * 0.62f).coerceAtLeast(3f)
                val maxH = size.height - 6f
                for (h in 0 until count) {
                    val value = hourlyMs.getOrElse(h) { 0L }
                    val ratio = (value.toFloat() / maxMs.toFloat()).coerceIn(0f, 1f) * progress
                    val hPx = if (value > 0L) (maxH * ratio).coerceAtLeast(5f) else 4f
                    val left = h * slotW + (slotW - barW) / 2f
                    drawRoundRect(
                        color = when {
                            value == 0L -> emptyBar
                            h == peakHour -> peakColor
                            else -> normalColor
                        },
                        topLeft = Offset(left, size.height - hPx),
                        size = Size(barW, hPx),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("00:00", "06:00", "12:00", "18:00", "23:00").forEach { label ->
                    Text(text = label, fontSize = 9.5.sp, color = c.textMuted)
                }
            }
        }
    }
}

// ============================================================================
// C3. FEATURE USAGE DISTRIBUTION (INTERACTIVE ANIMATED DONUT CHART)
// ============================================================================
@Composable
private fun FeatureDistributionDonutCard(
    features: List<FeatureUsageSummary>,
    progress: Float,
    cardBg: Color,
    chipBg: Color
) {
    val c = CtecsTheme.colors
    val activeFeatures = remember(features) {
        features.filter { it.activeDurationMs > 0L }
    }
    var selectedModule by remember(activeFeatures) {
        mutableStateOf(activeFeatures.firstOrNull()?.module)
    }
    val selectedSummary = activeFeatures.firstOrNull { it.module == selectedModule } ?: activeFeatures.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_chart_donut"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Feature Usage Distribution",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = c.textPrimary
        )

        if (activeFeatures.isEmpty()) {
            EmptyChartNote(text = "Tap-to-inspect feature distribution will appear once features are used.")
        } else {
            val totalDurationMs = activeFeatures.sumOf { it.activeDurationMs }.coerceAtLeast(1L)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier.size(134.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val trackColor = chipBg
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(activeFeatures) {
                                detectTapGestures { tap ->
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val dx = tap.x - cx
                                    val dy = tap.y - cy
                                    val dist = hypot(dx, dy)
                                    val outerR = minOf(cx, cy)
                                    if (dist in (outerR * 0.35f)..outerR) {
                                        var angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f
                                        if (angleDeg < 0f) angleDeg += 360f
                                        var acc = 0f
                                        for (item in activeFeatures) {
                                            val sweep = (item.activeDurationMs.toFloat() / totalDurationMs.toFloat()) * 360f
                                            if (angleDeg in acc..(acc + sweep)) {
                                                selectedModule = item.module
                                                break
                                            }
                                            acc += sweep
                                        }
                                    }
                                }
                            }
                    ) {
                        val strokeWidth = 22.dp.toPx()
                        val inset = strokeWidth / 2f + 4f
                        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokeWidth)
                        )
                        var startAngle = -90f
                        activeFeatures.forEach { item ->
                            val rawSweep = (item.activeDurationMs.toFloat() / totalDurationMs.toFloat()) * 360f
                            val sweep = rawSweep * progress
                            val isSelected = item.module == selectedSummary?.module
                            drawArc(
                                color = Color(item.module.colorHex),
                                startAngle = startAngle,
                                sweepAngle = (sweep - 1.5f).coerceAtLeast(1f),
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(
                                    width = if (isSelected) strokeWidth + 4.dp.toPx() else strokeWidth,
                                    cap = StrokeCap.Butt
                                )
                            )
                            startAngle += sweep
                        }
                    }

                    // Center readout for selected slice
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = selectedSummary?.let { "${it.percentage.roundToInt()}%" } ?: "0%",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary
                        )
                        Text(
                            text = selectedSummary?.module?.displayName ?: "",
                            fontSize = 9.5.sp,
                            color = c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                }

                // Tappable Segment Legend + Details
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    activeFeatures.take(6).forEach { item ->
                        val isSel = item.module == selectedSummary?.module
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSel) chipBg else Color.Transparent)
                                .clickable { selectedModule = item.module }
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                                .testTag("donut_segment_${item.module.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(item.module.colorHex))
                                )
                                Text(
                                    text = item.module.displayName,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    color = c.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${item.percentage.roundToInt()}%",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSel) c.accent else c.textSecondary
                            )
                        }
                    }
                }
            }

            if (selectedSummary != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(chipBg)
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                        .semantics(mergeDescendants = true) {}
                        .testTag("donut_selected_detail"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${selectedSummary.module.displayName}: ${UsageFormatters.formatDurationCompact(selectedSummary.activeDurationMs)}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary
                    )
                    Text(
                        text = "${selectedSummary.visits} visits",
                        fontSize = 10.5.sp,
                        color = c.accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// ============================================================================
// C4. WEEKLY COMPARISON
// ============================================================================
@Composable
private fun WeeklyComparisonCard(
    comparison: WeeklyComparisonSummary,
    progress: Float,
    cardBg: Color,
    trackBg: Color
) {
    val c = CtecsTheme.colors
    val maxVal = maxOf(comparison.currentWeekDurationMs, comparison.previousWeekDurationMs, 1L)
    val deltaText = when {
        !comparison.hasPreviousWeekData && comparison.currentWeekDurationMs == 0L -> "N/A"
        !comparison.hasPreviousWeekData -> "First week recorded"
        comparison.percentChange != null -> {
            val sign = if (comparison.differenceMs >= 0L) "+" else "-"
            val absDiff = UsageFormatters.formatDurationCompact(kotlin.math.abs(comparison.differenceMs))
            val pct = String.format(Locale.US, "%+.0f%%", comparison.percentChange)
            "$sign$absDiff ($pct vs previous week)"
        }
        else -> "N/A"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_chart_weekly"),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Weekly Comparison",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )
            Text(
                text = deltaText,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    !comparison.hasPreviousWeekData -> c.textSecondary
                    comparison.differenceMs >= 0L -> c.accent
                    else -> Color(0xFF34D399)
                }
            )
        }

        ComparisonBarRow(
            label = "Current 7 Days",
            valueText = UsageFormatters.formatDuration(comparison.currentWeekDurationMs.takeIf { it > 0L }),
            fraction = (comparison.currentWeekDurationMs.toFloat() / maxVal.toFloat()) * progress,
            barColor = c.accent,
            trackBg = trackBg
        )
        ComparisonBarRow(
            label = "Previous 7 Days",
            valueText = UsageFormatters.formatDuration(comparison.previousWeekDurationMs.takeIf { it > 0L }),
            fraction = (comparison.previousWeekDurationMs.toFloat() / maxVal.toFloat()) * progress,
            barColor = Color(0xFF64748B),
            trackBg = trackBg
        )
    }
}

@Composable
private fun ComparisonBarRow(
    label: String,
    valueText: String,
    fraction: Float,
    barColor: Color,
    trackBg: Color
) {
    val c = CtecsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, fontSize = 11.5.sp, color = c.textSecondary)
            Text(text = valueText, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(trackBg)
        ) {
            if (fraction > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(barColor)
                )
            }
        }
    }
}

// ============================================================================
// C5. SESSION ANALYTICS & RECENT SESSION HISTORY
// ============================================================================
@Composable
private fun SessionAnalyticsCard(
    snapshot: UsageDashboardSnapshot,
    cardBg: Color,
    rowBg: Color
) {
    val c = CtecsTheme.colors
    val sa = snapshot.sessionAnalytics
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_session_analytics"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Session Analytics",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = c.textPrimary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactStatSubTile(
                label = "Total Sessions",
                value = if (sa.totalSessions > 0) sa.totalSessions.toString() else "N/A",
                bg = rowBg,
                modifier = Modifier.weight(1f)
            )
            CompactStatSubTile(
                label = "Avg Duration",
                value = UsageFormatters.formatDuration(sa.averageSessionMs),
                bg = rowBg,
                modifier = Modifier.weight(1f)
            )
            CompactStatSubTile(
                label = "Longest",
                value = UsageFormatters.formatDuration(sa.longestSessionMs),
                bg = rowBg,
                modifier = Modifier.weight(1f)
            )
        }

        if (sa.recentSessions.isEmpty()) {
            EmptyChartNote(text = "Completed session history will appear here automatically.")
        } else {
            Text(
                text = "Recent Sessions",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textSecondary
            )
            sa.recentSessions.take(5).forEach { session: UsageSessionRecord ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(rowBg)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.primaryFeature.displayName,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary
                        )
                        Text(
                            text = fmt.format(Date(session.startMs)),
                            fontSize = 10.sp,
                            color = c.textMuted
                        )
                    }
                    Text(
                        text = UsageFormatters.formatDurationCompact(session.durationMs),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.accent
                    )
                }
            }
        }
    }
}

// ============================================================================
// D. GPS & FIELD ACTIVITY STATISTICS (SEPARATE OPERATIONAL SECTION)
// ============================================================================
@Composable
private fun FieldActivityStatisticsCard(
    snapshot: UsageDashboardSnapshot,
    cardBg: Color,
    tileBg: Color
) {
    val c = CtecsTheme.colors
    val field = snapshot.fieldActivity

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_field_activity"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionHeading(title = "GPS & Field Activity", badge = "Recorded")

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldStatTile(
                icon = Icons.Rounded.GpsFixed,
                label = "GPS Tracking",
                value = UsageFormatters.formatDuration(field.totalGpsTrackingMs.takeIf { it > 0L }),
                accent = Color(0xFF34D399),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
            FieldStatTile(
                icon = Icons.Rounded.Route,
                label = "Tracking Sessions",
                value = if (field.activeTrackingSessions > 0) field.activeTrackingSessions.toString() else "N/A",
                accent = c.accent,
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldStatTile(
                icon = Icons.Rounded.Straighten,
                label = "Distance Travelled",
                value = UsageFormatters.formatDistance(field.distanceTravelledMetres),
                accent = Color(0xFF2DD4BF),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
            FieldStatTile(
                icon = Icons.Rounded.Explore,
                label = "Survey Duration",
                value = UsageFormatters.formatDuration(field.surveySessionDurationMs.takeIf { it > 0L }),
                accent = Color(0xFFF59E0B),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldStatTile(
                icon = Icons.Rounded.PhotoCamera,
                label = "Camera Captures",
                value = field.cameraCaptureCount.toString(),
                accent = Color(0xFF60A5FA),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
            FieldStatTile(
                icon = Icons.Rounded.Videocam,
                label = "Video Recording",
                value = UsageFormatters.formatDuration(field.videoRecordingDurationMs.takeIf { it > 0L }),
                accent = Color(0xFFF472B6),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldStatTile(
                icon = Icons.Rounded.WbSunny,
                label = "Weather Reports",
                value = field.weatherReportCount.toString(),
                accent = Color(0xFF0EA5E9),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
            FieldStatTile(
                icon = Icons.Rounded.Description,
                label = "PDF & Screenshots",
                value = field.screenshotPdfExportCount.toString(),
                accent = Color(0xFFA78BFA),
                bg = tileBg,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun FieldStatTile(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    bg: Color,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 10.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary,
                maxLines = 1
            )
        }
    }
}

// ============================================================================
// E. BATTERY, AOD & PERFORMANCE STATISTICS
// ============================================================================
@Composable
private fun BatteryAndPerformanceCard(
    devicePerf: DeviceBatteryPerformanceSnapshot,
    gpsDurationMs: Long,
    screenOnDurationMs: Long,
    estimatedConsumptionPct: Double?,
    onRequestBatterySettings: () -> Unit,
    onRequestAodSettings: () -> Unit,
    cardBg: Color,
    tileBg: Color
) {
    val c = CtecsTheme.colors
    val batteryIcon = if (devicePerf.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd
    val tempText = devicePerf.temperatureCelsius?.let { String.format(Locale.US, "%.1f °C", it) } ?: "N/A"
    val memText = if (devicePerf.appMemoryUsedMb != null && devicePerf.appMemoryMaxMb != null) {
        "${devicePerf.appMemoryUsedMb} / ${devicePerf.appMemoryMaxMb} MB"
    } else "N/A"
    val estimateText = estimatedConsumptionPct?.let {
        String.format(Locale.US, "~%.1f%% (Est.)", it)
    } ?: "N/A"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_battery_performance"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SectionHeading(title = "Battery, AOD & Performance", badge = "Live Device")

        PerformanceDetailRow(
            icon = batteryIcon,
            label = "Battery Level & Status",
            value = "${devicePerf.batteryPercent?.let { "$it%" } ?: "N/A"} • ${devicePerf.chargingStatusLabel}",
            sourceTag = "Actual",
            bg = tileBg
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.BatteryStd,
            label = "Battery Temperature",
            value = tempText,
            sourceTag = "Actual",
            bg = tileBg
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.Shield,
            label = "Battery Optimization",
            value = devicePerf.batteryOptimizationLabel,
            sourceTag = "Actual",
            bg = tileBg,
            actionLabel = "Manage",
            actionTag = "usage_stats_manage_battery_btn",
            onActionClick = onRequestBatterySettings
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.NightlightRound,
            label = "Android Device AOD",
            value = devicePerf.deviceAodSnapshot.status.label,
            sourceTag = "Actual",
            bg = tileBg,
            actionLabel = "System",
            actionTag = "usage_stats_manage_aod_btn",
            onActionClick = onRequestAodSettings
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.GpsFixed,
            label = "GPS Activity Duration",
            value = UsageFormatters.formatDuration(gpsDurationMs.takeIf { it > 0L }),
            sourceTag = "Recorded",
            bg = tileBg
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.Route,
            label = "Background Services",
            value = devicePerf.backgroundServiceStatusLabel,
            sourceTag = "Actual",
            bg = tileBg
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.Memory,
            label = "App Memory Usage",
            value = memText,
            sourceTag = "Actual",
            bg = tileBg
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.AccessTime,
            label = "Screen-On Usage",
            value = UsageFormatters.formatDuration(screenOnDurationMs.takeIf { it > 0L }),
            sourceTag = "Recorded",
            bg = tileBg
        )
        PerformanceDetailRow(
            icon = Icons.Rounded.BarChart,
            label = "Est. CTECS Activity Consumption",
            value = estimateText,
            sourceTag = "Estimate",
            bg = tileBg,
            highlightEstimate = true
        )

        Text(
            text = "Note: Android restricts per-feature hardware battery telemetry for third-party apps. Consumption figures labeled 'Estimate' are conservative approximations from recorded screen, GPS, and camera durations.",
            fontSize = 10.sp,
            lineHeight = 13.5.sp,
            color = c.textMuted,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

@Composable
private fun PerformanceDetailRow(
    icon: ImageVector,
    label: String,
    value: String,
    sourceTag: String,
    bg: Color,
    highlightEstimate: Boolean = false,
    actionLabel: String? = null,
    actionTag: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlightEstimate) Color(0xFFF59E0B) else c.accent,
            modifier = Modifier.size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = sourceTag,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (highlightEstimate) Color(0xFFF59E0B) else c.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            (if (highlightEstimate) Color(0xFFF59E0B) else c.accent).copy(alpha = 0.13f)
                        )
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Text(
                text = value,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = c.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(c.accent.copy(alpha = 0.12f))
                    .clickable(onClick = onActionClick)
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .let { if (actionTag != null) it.testTag(actionTag) else it }
            )
        }
    }
}

// ============================================================================
// F. LOCAL PRIVACY, ANALYTICS TOGGLE & CLEAR USAGE HISTORY
// ============================================================================
@Composable
private fun PrivacyAndHistoryControlsCard(
    collectionEnabled: Boolean,
    onToggleCollection: (Boolean) -> Unit,
    onRequestClearHistory: () -> Unit,
    cardBg: Color,
    actionBg: Color
) {
    val c = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp)
            .testTag("usage_stats_privacy_controls"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionHeading(title = "Privacy & Local Storage", badge = "On-Device Only")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .background(actionBg)
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "Local Usage Analytics",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary
                )
                Text(
                    text = "Records CTECS screen visits, session times, and feature counts locally.",
                    fontSize = 10.5.sp,
                    color = c.textSecondary
                )
            }
            Switch(
                checked = collectionEnabled,
                onCheckedChange = onToggleCollection,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = c.onAccent,
                    checkedTrackColor = c.accent
                ),
                modifier = Modifier
                    .scale(0.86f)
                    .testTag("usage_stats_collection_toggle")
            )
        }

        Text(
            text = "All statistics remain strictly on this device with zero cloud upload or Android Usage Access permission. CTECS never inspects private photos, videos, documents, passwords, or other installed apps.",
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            color = c.textSecondary
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(c.error.copy(alpha = 0.12f))
                .clickable(role = Role.Button, onClick = onRequestClearHistory)
                .padding(horizontal = 12.dp)
                .testTag("usage_stats_clear_history_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = c.error,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Clear Usage History",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = c.error
            )
        }
    }
}

@Composable
private fun SectionHeading(title: String, badge: String) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = c.textPrimary
        )
        Text(
            text = badge,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = c.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(c.accent.copy(alpha = 0.12f))
                .padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun CompactStatSubTile(
    label: String,
    value: String,
    bg: Color,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(text = value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 1)
        Text(text = label, fontSize = 9.5.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EmptyChartNote(text: String) {
    val c = CtecsTheme.colors
    Text(
        text = text,
        fontSize = 11.5.sp,
        color = c.textMuted,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    )
}
