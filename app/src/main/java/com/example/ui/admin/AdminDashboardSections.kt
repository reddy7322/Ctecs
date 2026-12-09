package com.example.ui.admin

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.admin.AdminOverviewData
import com.example.admin.AdminSettingsData
import com.example.admin.ChannelAnalyticsData
import com.example.admin.DeviceAnalyticsData
import com.example.admin.ErrorLogRecord
import com.example.admin.ErrorsAnalyticsData
import com.example.admin.InstallationDetailData
import com.example.admin.InstallationRecord
import com.example.admin.InstallationsPage
import com.example.admin.LabeledCount
import com.example.admin.LocationAnalyticsData
import com.example.admin.LocationClusterPoint
import com.example.admin.RetentionPolicyConfig
import com.example.admin.UsageAnalyticsData
import com.example.ui.theme.CtecsTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================================
// 1. OVERVIEW SECTION
// ============================================================================
@Composable
fun OverviewSection(
  data: AdminOverviewData?,
  isLoading: Boolean,
  onInspectInstallation: (String) -> Unit,
) {
  if (data == null) {
    EmptyDataState(if (isLoading) "Loading overview…" else "No analytics data available yet.")
    return
  }

  val kpis = listOf(
    "Total Installs" to data.totalInstallations,
    "Active Installs" to data.activeInstallations,
    "Stable Installs" to data.stableInstallations,
    "Beta Installs" to data.betaInstallations,
    "Active Devices" to data.activeDevices,
    "New Today" to data.newInstallationsToday,
    "Active Today" to data.activeToday,
    "Active 7d" to data.activeThisWeek,
    "Active 30d" to data.activeThisMonth,
    "Location Enabled" to data.locationEnabledInstallations,
    "Unique Models" to data.uniqueDeviceModels,
  )

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_overview"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // 2-column compact KPI grid
    items(kpis.chunked(2)) { pair ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        pair.forEach { (label, value) ->
          AnimatedKpiCard(
            label = label,
            value = value,
            modifier = Modifier.weight(1f),
          )
        }
        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
      }
    }

    // Stable & Beta Release versions
    item {
      MinimalAdminCard(title = "Release Versions") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          ReleaseBadgeColumn("Stable", data.stableVersion, data.stableBuild)
          ReleaseBadgeColumn("Beta", data.betaVersion, data.betaBuild)
        }
        Spacer(modifier = Modifier.height(8.dp))
        StableBetaComparisonBar(
          stableCount = data.stableInstallations,
          betaCount = data.betaInstallations,
        )
      }
    }

    // Recent installations
    item {
      MinimalAdminCard(title = "Recent Installations") {
        if (data.recentInstallations.isEmpty()) {
          MutedNote("No installations recorded yet.")
        } else {
          data.recentInstallations.take(6).forEachIndexed { idx, rec ->
            if (idx > 0) MinimalDivider()
            InstallationCompactRow(rec, onClick = { onInspectInstallation(rec.installationId) })
          }
        }
      }
    }

    // Recent errors
    item {
      MinimalAdminCard(title = "Recent Errors") {
        if (data.recentErrors.isEmpty()) {
          MutedNote("No errors logged.")
        } else {
          data.recentErrors.take(5).forEachIndexed { idx, err ->
            if (idx > 0) MinimalDivider()
            ErrorCompactRow(err)
          }
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// 2. INSTALLATIONS SECTION
// ============================================================================
@Composable
fun InstallationsSection(
  page: InstallationsPage?,
  search: String,
  channelFilter: String,
  statusFilter: String,
  sortBy: String,
  isExportingCsv: Boolean,
  onUpdateFilters: (String, String, String, String, Int) -> Unit,
  onInspect: (String) -> Unit,
  onExportCsv: () -> Unit,
) {
  val c = CtecsTheme.colors
  var searchDraft by remember(search) { mutableStateOf(search) }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_installations"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedTextField(
          value = searchDraft,
          onValueChange = { searchDraft = it },
          modifier = Modifier
            .weight(1f)
            .testTag("admin_install_search"),
          placeholder = { Text("ID, model, version, city", fontSize = 11.sp) },
          singleLine = true,
          trailingIcon = {
            IconButton(
              onClick = { onUpdateFilters(searchDraft, channelFilter, statusFilter, sortBy, 0) },
              modifier = Modifier.size(28.dp),
            ) {
              Icon(Icons.Outlined.Search, contentDescription = "Search", tint = c.accent, modifier = Modifier.size(16.dp))
            }
          },
          shape = RoundedCornerShape(8.dp),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.subtleSeparator,
            focusedTextColor = c.textPrimary,
            unfocusedTextColor = c.textPrimary,
          ),
        )
        OutlinedButton(
          onClick = onExportCsv,
          enabled = !isExportingCsv,
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, c.subtleSeparator),
          modifier = Modifier
            .height(48.dp)
            .testTag("admin_export_csv_button"),
        ) {
          Icon(Icons.Outlined.Download, contentDescription = "Export CSV", tint = c.accent, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text(if (isExportingCsv) "…" else "CSV", color = c.textPrimary, fontSize = 11.sp)
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FilterChipButton("All", channelFilter.isEmpty()) {
          onUpdateFilters(searchDraft, "", statusFilter, sortBy, 0)
        }
        FilterChipButton("Stable", channelFilter == "stable") {
          onUpdateFilters(searchDraft, "stable", statusFilter, sortBy, 0)
        }
        FilterChipButton("Beta", channelFilter == "beta") {
          onUpdateFilters(searchDraft, "beta", statusFilter, sortBy, 0)
        }
        FilterChipButton("Active", statusFilter == "ACTIVE") {
          onUpdateFilters(searchDraft, channelFilter, if (statusFilter == "ACTIVE") "" else "ACTIVE", sortBy, 0)
        }
        FilterChipButton(
          label = if (sortBy == "first_installed_at") "Sort: Install" else "Sort: Active",
          selected = false,
        ) {
          val nextSort = if (sortBy == "last_active_at") "first_installed_at" else "last_active_at"
          onUpdateFilters(searchDraft, channelFilter, statusFilter, nextSort, 0)
        }
      }
    }

    if (page == null || page.items.isEmpty()) {
      item { EmptyDataState("No matching installations.") }
    } else {
      item {
        Text(
          text = "Showing ${page.items.size} of ${page.totalCount} • Page ${page.page + 1}",
          color = c.textMuted,
          fontSize = 10.sp,
        )
      }
      items(page.items, key = { it.installationId }) { rec ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = c.surface,
          border = BorderStroke(1.dp, c.subtleSeparator),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onInspect(rec.installationId) },
        ) {
          Box(modifier = Modifier.padding(10.dp)) {
            InstallationCompactRow(rec, onClick = { onInspect(rec.installationId) })
          }
        }
      }
      item {
        val hasNext = (page.page + 1) * page.pageSize < page.totalCount
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          OutlinedButton(
            onClick = { onUpdateFilters(searchDraft, channelFilter, statusFilter, sortBy, (page.page - 1).coerceAtLeast(0)) },
            enabled = page.page > 0,
            border = BorderStroke(1.dp, c.subtleSeparator),
          ) {
            Text("Prev", fontSize = 11.sp, color = c.textPrimary)
          }
          OutlinedButton(
            onClick = { onUpdateFilters(searchDraft, channelFilter, statusFilter, sortBy, page.page + 1) },
            enabled = hasNext,
            border = BorderStroke(1.dp, c.subtleSeparator),
          ) {
            Text("Next", fontSize = 11.sp, color = c.textPrimary)
          }
        }
      }
    }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// 3. DEVICES SECTION
// ============================================================================
@Composable
fun DevicesSection(
  data: DeviceAnalyticsData?,
  channelFilter: String,
  statusFilter: String,
  onUpdateFilters: (String, String) -> Unit,
) {
  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_devices"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChipButton("All", channelFilter.isEmpty()) { onUpdateFilters("", statusFilter) }
        FilterChipButton("Stable", channelFilter == "stable") { onUpdateFilters("stable", statusFilter) }
        FilterChipButton("Beta", channelFilter == "beta") { onUpdateFilters("beta", statusFilter) }
        FilterChipButton("Active", statusFilter == "ACTIVE") {
          onUpdateFilters(channelFilter, if (statusFilter == "ACTIVE") "" else "ACTIVE")
        }
      }
    }
    if (data == null) {
      item { EmptyDataState("No device analytics available yet.") }
    } else {
      item {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          AnimatedKpiCard("Devices", data.totalUniqueInstallations, Modifier.weight(1f))
          AnimatedKpiCard("Active", data.activeCount, Modifier.weight(1f))
          AnimatedKpiCard("Inactive", data.inactiveCount, Modifier.weight(1f))
        }
      }
      item { DistributionCard("Top Device Models", data.byModel) }
      item { DistributionCard("Manufacturers", data.byManufacturer) }
      item { DistributionCard("Android Versions", data.byAndroidVersion) }
      item { DistributionCard("App Versions", data.byAppVersion) }
      item { DistributionCard("CPU Architectures", data.byArchitecture) }
    }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// 4. LOCATION ANALYTICS SECTION (Coarse Clustered Reporting Only)
// ============================================================================
@Composable
fun LocationAnalyticsSection(
  data: LocationAnalyticsData?,
  channelFilter: String,
  onUpdateChannel: (String) -> Unit,
) {
  val c = CtecsTheme.colors
  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_locations"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChipButton("All", channelFilter.isEmpty()) { onUpdateChannel("") }
        FilterChipButton("Stable", channelFilter == "stable") { onUpdateChannel("stable") }
        FilterChipButton("Beta", channelFilter == "beta") { onUpdateChannel("beta") }
      }
    }
    if (data == null) {
      item { EmptyDataState("No location analytics available yet.") }
    } else {
      item {
        MinimalAdminCard(title = "Approximate Regional Clusters") {
          CoarseClusterMapCanvas(clusters = data.clusters)
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "Coarse ~11 km clusters • Exact GPS coordinates hidden • Last: ${data.lastLocationUpdate?.take(16) ?: "None"}",
            color = c.textMuted,
            fontSize = 10.sp,
          )
        }
      }
      item { DistributionCard("Permission Status", data.permissionBreakdown) }
      item { DistributionCard("By Country", data.byCountry) }
      item { DistributionCard("By State / Region", data.byState) }
      item { DistributionCard("By City / District", data.byCity) }
    }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

@Composable
private fun CoarseClusterMapCanvas(clusters: List<LocationClusterPoint>) {
  val c = CtecsTheme.colors
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(140.dp)
      .clip(RoundedCornerShape(8.dp))
      .background(c.background),
    contentAlignment = Alignment.Center,
  ) {
    if (clusters.isEmpty()) {
      Text("No consented regional clusters yet", color = c.textMuted, fontSize = 11.sp)
    } else {
      val minLat = clusters.minOf { it.approxLat } - 1.0
      val maxLat = clusters.maxOf { it.approxLat } + 1.0
      val minLng = clusters.minOf { it.approxLng } - 1.0
      val maxLng = clusters.maxOf { it.approxLng } + 1.0
      val maxCount = clusters.maxOf { it.count }.coerceAtLeast(1)

      Canvas(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        // Subtle minimalist grid
        val gridColor = c.subtleSeparator.copy(alpha = 0.45f)
        for (i in 1..3) {
          val y = size.height * i / 4f
          val x = size.width * i / 4f
          drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
          drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        }
        val latSpan = (maxLat - minLat).coerceAtLeast(0.5)
        val lngSpan = (maxLng - minLng).coerceAtLeast(0.5)
        clusters.forEach { pt ->
          val nx = ((pt.approxLng - minLng) / lngSpan).toFloat().coerceIn(0.05f, 0.95f)
          val ny = (1.0 - (pt.approxLat - minLat) / latSpan).toFloat().coerceIn(0.08f, 0.92f)
          val center = Offset(nx * size.width, ny * size.height)
          val radius = 6f + 12f * (pt.count.toFloat() / maxCount.toFloat())
          val color = if (pt.betaCount > pt.stableCount) c.warning else c.accent
          drawCircle(color.copy(alpha = 0.24f), radius = radius * 1.6f, center = center)
          drawCircle(color, radius = radius, center = center)
        }
      }
    }
  }
}

// ============================================================================
// 5 & 6. STABLE & BETA CHANNEL SECTIONS
// ============================================================================
@Composable
fun ChannelReleasesSection(
  title: String,
  data: ChannelAnalyticsData?,
  overviewComparison: AdminOverviewData?,
) {
  val c = CtecsTheme.colors
  if (data == null) {
    EmptyDataState("No $title data available yet.")
    return
  }

  val adoptionAnim by animateFloatAsState(
    targetValue = (data.updateAdoptionPercent / 100f).coerceIn(0f, 1f),
    animationSpec = tween(350),
    label = "adoption_bar",
  )

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_${data.channel}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedKpiCard("Total", data.totalInstallations, Modifier.weight(1f))
        AnimatedKpiCard("Active", data.activeInstallations, Modifier.weight(1f))
        AnimatedKpiCard("New Today", data.newToday, Modifier.weight(1f))
      }
    }
    item {
      MinimalAdminCard(title = "$title Release") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text(data.currentVersion, color = c.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Build ${data.latestBuild}", color = c.textSecondary, fontSize = 11.sp)
          }
          Column(horizontalAlignment = Alignment.End) {
            Text("${data.updateAdoptionPercent}%", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text("Latest adoption", color = c.textMuted, fontSize = 10.sp)
          }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(c.subtleSeparator),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(adoptionAnim)
              .height(5.dp)
              .background(c.accent),
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = "Errors: ${data.errorCount}  •  Crashes: ${data.crashCount}",
          color = c.textSecondary,
          fontSize = 11.sp,
        )
      }
    }
    if (overviewComparison != null) {
      item {
        MinimalAdminCard(title = "Stable vs Beta Share") {
          StableBetaComparisonBar(
            stableCount = overviewComparison.stableInstallations,
            betaCount = overviewComparison.betaInstallations,
          )
        }
      }
    }
    item { DistributionCard("Versions", data.byVersion) }
    item { DistributionCard("Builds", data.byBuild) }
    item { DistributionCard("Top Devices", data.byDeviceModel) }
    item { DistributionCard("Android Versions", data.byAndroidVersion) }
    item { DistributionCard("Regional Distribution", data.byRegion) }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// 7. USAGE ANALYTICS SECTION
// ============================================================================
@Composable
fun UsageAnalyticsSection(data: UsageAnalyticsData?) {
  val c = CtecsTheme.colors
  if (data == null) {
    EmptyDataState("No usage analytics available yet.")
    return
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_usage"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedKpiCard("DAU", data.dau, Modifier.weight(1f))
        AnimatedKpiCard("WAU", data.wau, Modifier.weight(1f))
        AnimatedKpiCard("MAU", data.mau, Modifier.weight(1f))
      }
    }
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedKpiCard("New (30d)", data.newInstallations30d, Modifier.weight(1f))
        AnimatedKpiCard("Returning", data.returningInstallations30d, Modifier.weight(1f))
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = c.surface,
          border = BorderStroke(1.dp, c.subtleSeparator),
          modifier = Modifier.weight(1f),
        ) {
          Column(modifier = Modifier.padding(10.dp)) {
            Text(
              text = String.format(Locale.US, "%.1f", data.avgSessionsPerInstallation),
              color = c.textPrimary,
              fontSize = 18.sp,
              fontWeight = FontWeight.Bold,
            )
            Text("Avg Sessions", color = c.textMuted, fontSize = 10.sp)
          }
        }
      }
    }
    item { DistributionCard("Feature Usage (30d)", data.featureUsage) }
    item {
      MinimalAdminCard(title = "Daily Active Trend") {
        if (data.dailySeries.isEmpty()) {
          MutedNote("No daily rollups yet.")
        } else {
          val maxActive = data.dailySeries.maxOf { it.activeInstallations }.coerceAtLeast(1)
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(72.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom,
          ) {
            data.dailySeries.takeLast(14).forEach { pt ->
              val frac = (pt.activeInstallations.toFloat() / maxActive.toFloat()).coerceIn(0.08f, 1f)
              Box(
                modifier = Modifier
                  .weight(1f)
                  .height((64 * frac).dp)
                  .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                  .background(if (pt.channel == "beta") c.warning else c.accent),
              )
            }
          }
        }
      }
    }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// 8. ERRORS & CRASHES SECTION
// ============================================================================
@Composable
fun ErrorsCrashesSection(
  data: ErrorsAnalyticsData?,
  channelFilter: String,
  severityFilter: String,
  onUpdateFilters: (String, String) -> Unit,
) {
  val c = CtecsTheme.colors
  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_errors"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChipButton("All", channelFilter.isEmpty()) { onUpdateFilters("", severityFilter) }
        FilterChipButton("Stable", channelFilter == "stable") { onUpdateFilters("stable", severityFilter) }
        FilterChipButton("Beta", channelFilter == "beta") { onUpdateFilters("beta", severityFilter) }
        FilterChipButton("Crash", severityFilter == "CRASH") {
          onUpdateFilters(channelFilter, if (severityFilter == "CRASH") "" else "CRASH")
        }
        FilterChipButton("Error", severityFilter == "ERROR") {
          onUpdateFilters(channelFilter, if (severityFilter == "ERROR") "" else "ERROR")
        }
      }
    }
    if (data == null) {
      item { EmptyDataState("No error logs available.") }
    } else {
      item {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          AnimatedKpiCard("Crashes", data.crashCount, Modifier.weight(1f), valueColor = c.error)
          AnimatedKpiCard("Errors", data.errorCount, Modifier.weight(1f), valueColor = c.warning)
        }
      }
      if (data.items.isEmpty()) {
        item { EmptyDataState("No matching error logs.") }
      } else {
        items(data.items, key = { it.id }) { err ->
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Box(modifier = Modifier.padding(10.dp)) {
              ErrorCompactRow(err)
            }
          }
        }
      }
    }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// 9. ADMIN SETTINGS & AUDIT LOGS SECTION
// ============================================================================
@Composable
fun AdminSettingsSection(
  data: AdminSettingsData?,
  sessionExpiresAtMs: Long,
  isSaving: Boolean,
  onSaveRetention: (RetentionPolicyConfig) -> Unit,
  onRunCleanup: () -> Unit,
  onLogout: () -> Unit,
) {
  val c = CtecsTheme.colors
  var analyticsDays by remember(data?.retention) {
    mutableStateOf((data?.retention?.analyticsRetentionDays ?: 180).toString())
  }
  var locationDays by remember(data?.retention) {
    mutableStateOf((data?.retention?.locationRetentionDays ?: 90).toString())
  }
  var errorDays by remember(data?.retention) {
    mutableStateOf((data?.retention?.errorLogRetentionDays ?: 90).toString())
  }

  val expiryText = remember(sessionExpiresAtMs) {
    if (sessionExpiresAtMs <= 0L) "Active"
    else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(sessionExpiresAtMs))
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .testTag("admin_section_settings"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      MinimalAdminCard(title = "Data Retention (Days)") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          RetentionField("Analytics", analyticsDays, { analyticsDays = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f))
          RetentionField("Location", locationDays, { locationDays = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f))
          RetentionField("Errors", errorDays, { errorDays = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = {
              onSaveRetention(
                RetentionPolicyConfig(
                  analyticsRetentionDays = (analyticsDays.toIntOrNull() ?: 180).coerceIn(7, 1095),
                  locationRetentionDays = (locationDays.toIntOrNull() ?: 90).coerceIn(7, 365),
                  errorLogRetentionDays = (errorDays.toIntOrNull() ?: 90).coerceIn(7, 365),
                )
              )
            },
            enabled = !isSaving,
            modifier = Modifier.weight(1f).height(38.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
          ) {
            Text("Save Policy", fontSize = 12.sp)
          }
          OutlinedButton(
            onClick = onRunCleanup,
            enabled = !isSaving,
            modifier = Modifier.weight(1f).height(38.dp),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, c.subtleSeparator),
          ) {
            Text("Run Cleanup", fontSize = 12.sp, color = c.textPrimary)
          }
        }
      }
    }

    item {
      MinimalAdminCard(title = "Session Security") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text("In-Memory Token", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text("Auto-expires at $expiryText", color = c.textMuted, fontSize = 10.sp)
          }
          OutlinedButton(
            onClick = onLogout,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, c.error.copy(alpha = 0.6f)),
          ) {
            Text("Logout", color = c.error, fontSize = 11.sp)
          }
        }
      }
    }

    item {
      MinimalAdminCard(title = "Admin Audit Logs") {
        val logs = data?.auditLogs.orEmpty()
        if (logs.isEmpty()) {
          MutedNote("No audit entries yet.")
        } else {
          logs.take(15).forEachIndexed { idx, entry ->
            if (idx > 0) MinimalDivider()
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(entry.action, color = c.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                if (!entry.targetResource.isNullOrBlank()) {
                  Text(entry.targetResource, color = c.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
              }
              Text(entry.createdAt.take(16).replace('T', ' '), color = c.textMuted, fontSize = 10.sp)
            }
          }
        }
      }
    }
    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

// ============================================================================
// INSTALLATION DETAIL DIALOG
// ============================================================================
@Composable
fun InstallationDetailDialog(
  detail: InstallationDetailData?,
  isLoading: Boolean,
  onDismiss: () -> Unit,
) {
  val c = CtecsTheme.colors
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = c.surface,
      border = BorderStroke(1.dp, c.subtleSeparator),
      modifier = Modifier
        .fillMaxWidth(0.94f)
        .padding(vertical = 24.dp),
    ) {
      Column(modifier = Modifier.padding(14.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Installation Detail", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
          IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Outlined.Close, contentDescription = "Close", tint = c.textSecondary, modifier = Modifier.size(16.dp))
          }
        }
        MinimalDivider()
        if (isLoading || detail?.installation == null) {
          Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            if (isLoading) CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            else MutedNote("Installation record unavailable.")
          }
        } else {
          val rec = detail.installation
          LazyColumn(
            modifier = Modifier.fillMaxWidth().height(360.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            item {
              DetailKeyValue("Install ID", rec.installationId)
              DetailKeyValue("Channel / Ver", "${rec.appChannel.uppercase()} • v${rec.appVersion} (${rec.buildNumber})")
              DetailKeyValue("Status", rec.status.displayLabel)
              DetailKeyValue("Device", "${rec.deviceSummary} (${rec.cpuArchitecture})")
              DetailKeyValue("Android", "Android ${rec.androidVersion} (API ${rec.androidApiLevel})")
              DetailKeyValue("Region", rec.regionSummary)
              DetailKeyValue("Sessions", rec.sessionCount.toString())
            }
            if (detail.versionHistory.isNotEmpty()) {
              item {
                MinimalDivider()
                Text("Version History", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
              }
              items(detail.versionHistory.take(5)) { v ->
                Text(
                  text = "${v.previousVersion ?: "Initial"} → v${v.newVersion} (${v.newBuild}) • ${v.detectedAt.take(10)}",
                  color = c.textSecondary,
                  fontSize = 11.sp,
                )
              }
            }
            if (detail.events.isNotEmpty()) {
              item {
                MinimalDivider()
                Text("Recent Activity", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
              }
              items(detail.events.take(8)) { ev ->
                Text(
                  text = "${ev.eventName} (${ev.featureArea}) • ${ev.createdAt.take(16).replace('T', ' ')}",
                  color = c.textSecondary,
                  fontSize = 11.sp,
                )
              }
            }
          }
        }
      }
    }
  }
}

// ============================================================================
// SHARED MINIMALIST ATOMS
// ============================================================================
@Composable
private fun AnimatedKpiCard(
  label: String,
  value: Int,
  modifier: Modifier = Modifier,
  valueColor: Color? = null,
) {
  val c = CtecsTheme.colors
  val animatedValue by animateIntAsState(
    targetValue = value,
    animationSpec = tween(durationMillis = 320),
    label = "kpi_$label",
  )
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = c.surface,
    border = BorderStroke(1.dp, c.subtleSeparator),
    modifier = modifier,
  ) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
      Text(
        text = animatedValue.toString(),
        color = valueColor ?: c.textPrimary,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
      )
      Text(
        text = label,
        color = c.textMuted,
        fontSize = 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun MinimalAdminCard(
  title: String,
  content: @Composable () -> Unit,
) {
  val c = CtecsTheme.colors
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = c.surface,
    border = BorderStroke(1.dp, c.subtleSeparator),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = title,
        color = c.textSecondary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
      )
      content()
    }
  }
}

@Composable
private fun DistributionCard(title: String, items: List<LabeledCount>) {
  val c = CtecsTheme.colors
  MinimalAdminCard(title = title) {
    if (items.isEmpty()) {
      MutedNote("No records yet.")
    } else {
      val maxVal = items.maxOf { it.count }.coerceAtLeast(1)
      items.take(8).forEach { entry ->
        val ratio by animateFloatAsState(
          targetValue = (entry.count.toFloat() / maxVal.toFloat()).coerceIn(0.04f, 1f),
          animationSpec = tween(300),
          label = "bar_${entry.label}",
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = entry.label,
              color = c.textPrimary,
              fontSize = 11.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = entry.count.toString(),
              color = c.accent,
              fontSize = 11.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(4.dp)
              .clip(RoundedCornerShape(2.dp))
              .background(c.subtleSeparator),
          ) {
            Box(
              modifier = Modifier
                .fillMaxWidth(ratio)
                .height(4.dp)
                .background(c.accent),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun StableBetaComparisonBar(stableCount: Int, betaCount: Int) {
  val c = CtecsTheme.colors
  val total = (stableCount + betaCount).coerceAtLeast(1)
  val stableRatio by animateFloatAsState(
    targetValue = stableCount.toFloat() / total.toFloat(),
    animationSpec = tween(320),
    label = "stable_share",
  )
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text("Stable: $stableCount", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
      Text("Beta: $betaCount", color = c.warning, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(3.dp))
        .background(c.subtleSeparator),
    ) {
      if (stableCount + betaCount > 0) {
        if (stableRatio > 0f) {
          Box(modifier = Modifier.weight(stableRatio.coerceAtLeast(0.01f)).height(6.dp).background(c.accent))
        }
        val betaRatio = (1f - stableRatio)
        if (betaRatio > 0f) {
          Box(modifier = Modifier.weight(betaRatio.coerceAtLeast(0.01f)).height(6.dp).background(c.warning))
        }
      }
    }
  }
}

@Composable
private fun ReleaseBadgeColumn(label: String, version: String, build: Int) {
  val c = CtecsTheme.colors
  Column {
    Text(label, color = c.textMuted, fontSize = 10.sp)
    Text(version, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Text(if (build > 0) "Build $build" else "—", color = c.textSecondary, fontSize = 10.sp)
  }
}

@Composable
private fun InstallationCompactRow(rec: InstallationRecord, onClick: () -> Unit) {
  val c = CtecsTheme.colors
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(vertical = 4.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(if (rec.status.apiValue == "ACTIVE") c.success else c.textMuted),
        )
        Text(
          text = rec.deviceSummary,
          color = c.textPrimary,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text = "${rec.shortId} • ${rec.appChannel.uppercase()} v${rec.appVersion} • Android ${rec.androidVersion}",
        color = c.textSecondary,
        fontSize = 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "${rec.regionSummary} • ${rec.lastActiveAt.take(16).replace('T', ' ')}",
        color = c.textMuted,
        fontSize = 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Text(
      text = rec.status.displayLabel,
      color = if (rec.status.apiValue == "ACTIVE") c.accent else c.textMuted,
      fontSize = 10.sp,
      fontWeight = FontWeight.SemiBold,
    )
  }
}

@Composable
private fun ErrorCompactRow(err: ErrorLogRecord) {
  val c = CtecsTheme.colors
  val sevColor = if (err.severity == "CRASH") c.error else c.warning
  Column(
    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "${err.severity} • ${err.errorType}",
        color = sevColor,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = "${err.appChannel.uppercase()} v${err.appVersion}",
        color = c.textMuted,
        fontSize = 10.sp,
      )
    }
    Text(
      text = err.errorMessage,
      color = c.textPrimary,
      fontSize = 11.sp,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = "${err.deviceModel} • Android ${err.androidVersion} • ${err.occurredAt.take(16).replace('T', ' ')}",
      color = c.textMuted,
      fontSize = 10.sp,
    )
  }
}

@Composable
private fun FilterChipButton(label: String, selected: Boolean, onClick: () -> Unit) {
  val c = CtecsTheme.colors
  Surface(
    shape = RoundedCornerShape(7.dp),
    color = if (selected) c.accent.copy(alpha = 0.16f) else c.surface,
    border = BorderStroke(1.dp, if (selected) c.accent else c.subtleSeparator),
    modifier = Modifier.clip(RoundedCornerShape(7.dp)).clickable(onClick = onClick),
  ) {
    Text(
      text = label,
      color = if (selected) c.accent else c.textSecondary,
      fontSize = 10.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
    )
  }
}

@Composable
private fun RetentionField(
  label: String,
  value: String,
  onChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val c = CtecsTheme.colors
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label, fontSize = 10.sp) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    modifier = modifier,
    shape = RoundedCornerShape(8.dp),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = c.accent,
      unfocusedBorderColor = c.subtleSeparator,
      focusedTextColor = c.textPrimary,
      unfocusedTextColor = c.textPrimary,
    ),
  )
}

@Composable
private fun DetailKeyValue(label: String, value: String) {
  val c = CtecsTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(label, color = c.textMuted, fontSize = 11.sp)
    Text(
      text = value,
      color = c.textPrimary,
      fontSize = 11.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = 12.dp),
    )
  }
}

@Composable
private fun EmptyDataState(message: String) {
  val c = CtecsTheme.colors
  Box(
    modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(message, color = c.textMuted, fontSize = 12.sp)
  }
}

@Composable
private fun MutedNote(text: String) {
  Text(text, color = CtecsTheme.colors.textMuted, fontSize = 11.sp)
}

@Composable
private fun MinimalDivider() {
  HorizontalDivider(
    color = CtecsTheme.colors.subtleSeparator,
    thickness = 0.5.dp,
    modifier = Modifier.padding(vertical = 4.dp),
  )
}
