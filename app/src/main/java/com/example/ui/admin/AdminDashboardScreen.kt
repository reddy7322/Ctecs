package com.example.ui.admin

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.admin.AdminSection
import com.example.ui.theme.CtecsTheme
import kotlinx.coroutines.delay

/**
 * Isolated Admin Portal entry composable (separate from regular CTECS navigation).
 * Renders passcode-only login until authenticated, then the 9-section Admin Dashboard.
 */
@Composable
fun AdminPortalOverlay(
  controller: AdminDashboardController,
  onExit: () -> Unit,
) {
  val uiState by controller.uiState.collectAsState()

  // Periodic background check for automatic inactivity session expiry while dashboard is open
  LaunchedEffect(uiState.isAuthenticated) {
    while (uiState.isAuthenticated) {
      delay(30_000L)
      controller.checkSessionExpiry()
    }
  }

  if (!uiState.isAuthenticated) {
    AdminLoginScreen(
      uiState = uiState,
      onLogin = controller::loginWithPasscode,
      onClearError = controller::clearLoginError,
      onBack = onExit,
    )
  } else {
    AdminDashboardScreen(
      uiState = uiState,
      onSelectSection = controller::selectSection,
      onRefresh = controller::refreshActiveSection,
      onLogout = { controller.logout() },
      onExit = {
        controller.logout()
        onExit()
      },
      onUpdateInstallFilters = controller::updateInstallFilters,
      onOpenInstallationDetail = controller::openInstallationDetail,
      onCloseInstallationDetail = controller::closeInstallationDetail,
      onExportCsv = controller::exportInstallationsCsv,
      onUpdateDeviceFilters = controller::updateDeviceFilters,
      onUpdateLocationChannel = controller::updateLocationChannelFilter,
      onUpdateErrorFilters = controller::updateErrorFilters,
      onSaveRetention = controller::saveRetentionPolicy,
      onRunRetentionCleanup = controller::triggerRetentionCleanup,
    )
  }
}

@Composable
fun AdminDashboardScreen(
  uiState: AdminDashboardUiState,
  onSelectSection: (AdminSection) -> Unit,
  onRefresh: () -> Unit,
  onLogout: () -> Unit,
  onExit: () -> Unit,
  onUpdateInstallFilters: (String, String, String, String, Int) -> Unit,
  onOpenInstallationDetail: (String) -> Unit,
  onCloseInstallationDetail: () -> Unit,
  onExportCsv: (android.content.Context) -> Unit,
  onUpdateDeviceFilters: (String, String) -> Unit,
  onUpdateLocationChannel: (String) -> Unit,
  onUpdateErrorFilters: (String, String) -> Unit,
  onSaveRetention: (com.example.admin.RetentionPolicyConfig) -> Unit,
  onRunRetentionCleanup: () -> Unit,
) {
  val c = CtecsTheme.colors
  val context = LocalContext.current

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(c.background)
      .statusBarsPadding()
      .navigationBarsPadding()
      .testTag("admin_dashboard_screen"),
  ) {
    // Compact top header
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.weight(1f),
      ) {
        IconButton(
          onClick = onExit,
          modifier = Modifier
            .size(34.dp)
            .testTag("admin_exit_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Exit Admin",
            tint = c.textPrimary,
            modifier = Modifier.size(18.dp),
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (uiState.errorMessage == null) c.success else c.warning),
            )
            Text(
              text = "CTECS Admin",
              color = c.textPrimary,
              fontSize = 15.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            text = formatShortSync(uiState.lastSyncedAt),
            color = c.textMuted,
            fontSize = 10.sp,
            maxLines = 1,
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        RefreshingActionIcon(
          isRefreshing = uiState.isRefreshing,
          onClick = onRefresh,
        )
        IconButton(
          onClick = onLogout,
          modifier = Modifier
            .size(34.dp)
            .testTag("admin_logout_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.Logout,
            contentDescription = "Logout",
            tint = c.textSecondary,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }

    // Compact 9-section horizontal navigation bar
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      AdminSection.entries.forEach { section ->
        val selected = uiState.activeSection == section
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = if (selected) c.accent.copy(alpha = 0.16f) else c.surface,
          border = BorderStroke(
            width = 1.dp,
            color = if (selected) c.accent else c.subtleSeparator,
          ),
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onSelectSection(section) }
            .testTag("admin_nav_${section.name.lowercase()}"),
        ) {
          Text(
            text = section.label,
            color = if (selected) c.accent else c.textSecondary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }
    }

    if (uiState.isRefreshing) {
      LinearProgressIndicator(
        modifier = Modifier
          .fillMaxWidth()
          .height(2.dp),
        color = c.accent,
        trackColor = c.subtleSeparator,
      )
    } else {
      HorizontalDivider(color = c.subtleSeparator, thickness = 0.5.dp)
    }

    // Concise status or error banner
    AnimatedVisibility(visible = !uiState.errorMessage.isNullOrBlank() || !uiState.statusMessage.isNullOrBlank()) {
      val isErr = !uiState.errorMessage.isNullOrBlank()
      val msg = uiState.errorMessage ?: uiState.statusMessage.orEmpty()
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .background(if (isErr) c.error.copy(alpha = 0.12f) else c.accent.copy(alpha = 0.12f))
          .padding(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Text(
          text = msg,
          color = if (isErr) c.error else c.accent,
          fontSize = 11.sp,
          fontWeight = FontWeight.Medium,
        )
      }
    }

    // Active section content with lightweight fade transition
    AnimatedContent(
      targetState = uiState.activeSection,
      transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
      label = "admin_section_switch",
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
    ) { section ->
      when (section) {
        AdminSection.OVERVIEW -> OverviewSection(
          data = uiState.overview,
          isLoading = uiState.isRefreshing,
          onInspectInstallation = onOpenInstallationDetail,
        )
        AdminSection.INSTALLATIONS -> InstallationsSection(
          page = uiState.installationsPage,
          search = uiState.installSearch,
          channelFilter = uiState.installChannelFilter,
          statusFilter = uiState.installStatusFilter,
          sortBy = uiState.installSortBy,
          isExportingCsv = uiState.isExportingCsv,
          onUpdateFilters = onUpdateInstallFilters,
          onInspect = onOpenInstallationDetail,
          onExportCsv = { onExportCsv(context) },
        )
        AdminSection.DEVICES -> DevicesSection(
          data = uiState.deviceAnalytics,
          channelFilter = uiState.deviceChannelFilter,
          statusFilter = uiState.deviceStatusFilter,
          onUpdateFilters = onUpdateDeviceFilters,
        )
        AdminSection.LOCATIONS -> LocationAnalyticsSection(
          data = uiState.locationAnalytics,
          channelFilter = uiState.locationChannelFilter,
          onUpdateChannel = onUpdateLocationChannel,
        )
        AdminSection.STABLE_RELEASES -> ChannelReleasesSection(
          title = "Stable Releases",
          data = uiState.stableAnalytics,
          overviewComparison = uiState.overview,
        )
        AdminSection.BETA_RELEASES -> ChannelReleasesSection(
          title = "Beta Releases",
          data = uiState.betaAnalytics,
          overviewComparison = uiState.overview,
        )
        AdminSection.USAGE_ANALYTICS -> UsageAnalyticsSection(
          data = uiState.usageAnalytics,
        )
        AdminSection.ERRORS_CRASHES -> ErrorsCrashesSection(
          data = uiState.errorsAnalytics,
          channelFilter = uiState.errorChannelFilter,
          severityFilter = uiState.errorSeverityFilter,
          onUpdateFilters = onUpdateErrorFilters,
        )
        AdminSection.ADMIN_SETTINGS -> AdminSettingsSection(
          data = uiState.adminSettings,
          sessionExpiresAtMs = uiState.sessionExpiresAtMs,
          isSaving = uiState.isSavingSettings,
          onSaveRetention = onSaveRetention,
          onRunCleanup = onRunRetentionCleanup,
          onLogout = onLogout,
        )
      }
    }
  }

  // Installation Detail modal overlay
  if (uiState.isLoadingDetail || uiState.selectedInstallationDetail != null) {
    InstallationDetailDialog(
      detail = uiState.selectedInstallationDetail,
      isLoading = uiState.isLoadingDetail,
      onDismiss = onCloseInstallationDetail,
    )
  }
}

@Composable
private fun RefreshingActionIcon(
  isRefreshing: Boolean,
  onClick: () -> Unit,
) {
  val c = CtecsTheme.colors
  val rotationState = if (isRefreshing) {
    val transition = rememberInfiniteTransition(label = "admin_refresh_spin")
    transition.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 800, easing = LinearEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "admin_refresh_deg",
    )
  } else {
    null
  }

  IconButton(
    onClick = onClick,
    modifier = Modifier
      .size(34.dp)
      .testTag("admin_refresh_button"),
  ) {
    Icon(
      imageVector = Icons.Rounded.Refresh,
      contentDescription = "Refresh",
      tint = if (isRefreshing) c.accent else c.textSecondary,
      modifier = Modifier
        .size(18.dp)
        .graphicsLayer {
          rotationZ = rotationState?.value ?: 0f
        },
    )
  }
}

private fun formatShortSync(iso: String?): String {
  if (iso.isNullOrBlank()) return "Live Supabase"
  val trimmed = iso.substringAfter('T', iso).take(8)
  return "Synced $trimmed UTC"
}
