package com.example.ui.admin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.admin.AdminChannelFilter
import com.example.admin.AdminDashboardUiState
import com.example.admin.AdminDateFilter
import com.example.admin.AdminInstallationRecord
import com.example.admin.AdminSession
import com.example.admin.AdminSourceFilter
import com.example.admin.ChannelTrackingSummary
import com.example.chat.AdminChatFilter
import com.example.chat.AdminChatTab
import com.example.chat.AdminChatUiState
import com.example.chat.ChatPrivateConversation
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminDashboardScreen(
    session: AdminSession,
    uiState: AdminDashboardUiState,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    onDateFilterSelected: (AdminDateFilter) -> Unit,
    onChannelFilterSelected: (AdminChannelFilter) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSelectDevice: (AdminInstallationRecord) -> Unit,
    onDismissDeviceDetail: () -> Unit,
    onDeleteDeviceLocation: (String) -> Unit,
    onChangePasscode: (currentPasscode: String, newPasscode: String) -> Unit,
    onClearPasscodeStatus: () -> Unit,
    onSourceFilterSelected: (AdminSourceFilter) -> Unit = {},
    onToggleDeviceSelection: (String) -> Unit = {},
    onSelectAllDevices: () -> Unit = {},
    onClearDeviceSelection: () -> Unit = {},
    onRequestDeleteDevice: (AdminInstallationRecord) -> Unit = {},
    onDismissDeleteDeviceConfirm: () -> Unit = {},
    onConfirmDeleteDevice: (String) -> Unit = {},
    onRequestBulkDeleteDevices: () -> Unit = {},
    onDismissBulkDeleteConfirm: () -> Unit = {},
    onConfirmBulkDeleteDevices: () -> Unit = {},
    onRequestClearAllStats: () -> Unit = {},
    onDismissClearAllStatsConfirm: () -> Unit = {},
    onConfirmClearAllStats: () -> Unit = {},
    initialChatMode: Boolean = false,
    adminChatUiState: AdminChatUiState = AdminChatUiState(),
    onRefreshAdminChat: () -> Unit = {},
    onSelectAdminChatTab: (AdminChatTab) -> Unit = {},
    onSelectAdminChatFilter: (AdminChatFilter) -> Unit = {},
    onAdminChatSearchChanged: (String) -> Unit = {},
    onOpenAdminChatConversation: (ChatPrivateConversation) -> Unit = {},
    onCloseAdminChatConversation: () -> Unit = {},
    onAdminSendPrivateReply: (String) -> Unit = {},
    onAdminSendPublicAnnouncement: (String, Boolean, Boolean) -> Unit = { _, _, _ -> },
    onAdminEditChatMessage: (String, String, String) -> Unit = { _, _, _ -> },
    onAdminDeleteChatMessage: (String, String) -> Unit = { _, _ -> },
    onAdminTogglePinChatMessage: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onAdminUpdateConversation: (String, Boolean?, String?) -> Unit = { _, _, _ -> },
    onAdminDeleteConversation: (String) -> Unit = {},
    onAdminClearEligibleChats: (String) -> Unit = {},
    onAdminResolveChatReport: (String, String, Boolean, Boolean) -> Unit = { _, _, _, _ -> }
) {
    val p = rememberAdminPalette()
    var showChangePasscodeDialog by remember { mutableStateOf(false) }
    var isChatMode by remember(initialChatMode) { mutableStateOf(initialChatMode) }

    BackHandler {
        when {
            isChatMode && adminChatUiState.selectedConversation != null -> onCloseAdminChatConversation()
            uiState.isSelectionMode -> onClearDeviceSelection()
            else -> onClose()
        }
    }

    LaunchedEffect(isChatMode, adminChatUiState.activeTab, adminChatUiState.selectedConversation?.id) {
        if (isChatMode) {
            onRefreshAdminChat()
            while (true) {
                delay(5000L)
                onRefreshAdminChat()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .testTag("admin_dashboard_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 820.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("admin_dashboard_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Exit Admin Dashboard",
                            tint = p.textPrimary
                        )
                    }
                    Column {
                        Text(
                            text = "Admin Dashboard",
                            color = p.textPrimary,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = uiState.snapshot.syncedAtIso?.let {
                                "Synced ${formatAdminTimestamp(it)}"
                            } ?: "Live Sync",
                            color = p.textMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.testTag("admin_last_sync_status")
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (isChatMode) onRefreshAdminChat() else onRefresh()
                        },
                        enabled = if (isChatMode) !adminChatUiState.isLoading else (!uiState.isLoading && !uiState.isRefreshing),
                        modifier = Modifier.testTag("admin_refresh_button")
                    ) {
                        if (uiState.isRefreshing || (isChatMode && adminChatUiState.isLoading)) {
                            CircularProgressIndicator(
                                color = p.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh dashboard",
                                tint = p.textPrimary
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            onClearPasscodeStatus()
                            showChangePasscodeDialog = true
                        },
                        modifier = Modifier.testTag("admin_open_change_passcode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = "Change administrator passcode",
                            tint = p.textSecondary
                        )
                    }
                    IconButton(
                        onClick = onLogout,
                        modifier = Modifier.testTag("admin_logout_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Logout,
                            contentDescription = "Sign out of Admin Dashboard",
                            tint = p.error
                        )
                    }
                }
            }

            // Compact Overview | Chat Mode Switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(p.card)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val chatAttentionCount = adminChatUiState.overview.unreadPrivateMessages +
                    adminChatUiState.overview.openReports
                listOf(false to "Overview", true to "Chat").forEach { (modeChat, label) ->
                    val selected = isChatMode == modeChat
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) p.accent.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { isChatMode = modeChat }
                            .testTag(if (modeChat) "admin_mode_chat" else "admin_mode_overview"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (selected) p.accent else p.textSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                            if (modeChat && chatAttentionCount > 0) {
                                Surface(shape = CircleShape, color = p.error) {
                                    Text(
                                        text = if (chatAttentionCount > 99) "99+" else chatAttentionCount.toString(),
                                        color = Color.White,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = p.border)

            if (isChatMode) {
                AdminChatManagementSection(
                    uiState = adminChatUiState,
                    palette = p,
                    onSelectTab = onSelectAdminChatTab,
                    onSelectFilter = onSelectAdminChatFilter,
                    onSearchChanged = onAdminChatSearchChanged,
                    onOpenConversation = onOpenAdminChatConversation,
                    onCloseConversation = onCloseAdminChatConversation,
                    onSendPrivateReply = onAdminSendPrivateReply,
                    onSendPublicAnnouncement = onAdminSendPublicAnnouncement,
                    onEditMessage = onAdminEditChatMessage,
                    onDeleteMessage = onAdminDeleteChatMessage,
                    onTogglePinMessage = onAdminTogglePinChatMessage,
                    onUpdateConversation = onAdminUpdateConversation,
                    onDeleteConversation = onAdminDeleteConversation,
                    onClearEligibleChats = onAdminClearEligibleChats,
                    onResolveReport = onAdminResolveChatReport
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("admin_dashboard_list"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (session.mustChangePasscode) {
                        item(key = "bootstrap_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = p.warning.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, p.warning.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_bootstrap_passcode_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Shield,
                                            contentDescription = null,
                                            tint = p.warning,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Using initial bootstrap passcode. Change it for security.",
                                            color = p.textPrimary,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            onClearPasscodeStatus()
                                            showChangePasscodeDialog = true
                                        }
                                    ) {
                                        Text(
                                            "Change",
                                            color = p.warning,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!uiState.errorMessage.isNullOrBlank()) {
                        item(key = "error_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = p.error.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, p.error.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_error_banner")
                            ) {
                                Text(
                                    text = uiState.errorMessage,
                                    color = p.error,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }

                    if (!uiState.deleteStatusMessage.isNullOrBlank()) {
                        item(key = "delete_status_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = p.success.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, p.success.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_delete_status_banner")
                            ) {
                                Text(
                                    text = uiState.deleteStatusMessage,
                                    color = p.success,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

                    item(key = "filters") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AdminDateFilter.entries.forEach { filter ->
                                    AdminFilterChip(
                                        label = filter.label,
                                        selected = uiState.dateFilter == filter,
                                        accentColor = p.accent,
                                        palette = p,
                                        tag = "admin_date_filter_${filter.apiValue}",
                                        onClick = { onDateFilterSelected(filter) }
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                AdminChannelFilter.entries.forEach { ch ->
                                    val chipAccent = when (ch) {
                                        AdminChannelFilter.STABLE -> p.stableColor
                                        AdminChannelFilter.BETA -> p.betaColor
                                        AdminChannelFilter.ALL -> p.accent
                                    }
                                    AdminFilterChip(
                                        label = ch.label,
                                        selected = uiState.channelFilter == ch,
                                        accentColor = chipAccent,
                                        palette = p,
                                        tag = "admin_channel_filter_${ch.apiValue}",
                                        onClick = { onChannelFilterSelected(ch) }
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AdminSourceFilter.entries.forEach { src ->
                                    AdminFilterChip(
                                        label = src.label,
                                        selected = uiState.sourceFilter == src,
                                        accentColor = p.accent,
                                        palette = p,
                                        tag = "admin_source_filter_${src.name.lowercase(Locale.US)}",
                                        onClick = { onSourceFilterSelected(src) }
                                    )
                                }
                            }
                        }
                    }

                    if (uiState.isLoading && uiState.snapshot.syncedAtIso == null) {
                        item(key = "initial_loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = p.accent, strokeWidth = 2.5.dp)
                            }
                        }
                    }

                    item(key = "overview_stats") {
                        val stats = uiState.snapshot.stats
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "Overview",
                                        color = p.textSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    uiState.snapshot.statsResetAtIso?.takeIf { it.isNotBlank() }?.let { resetIso ->
                                        Text(
                                            text = "Tracking since ${formatAdminTimestamp(resetIso)}",
                                            color = p.textMuted,
                                            fontSize = 10.5.sp,
                                            modifier = Modifier.testTag("admin_stats_reset_since_label")
                                        )
                                    }
                                }
                                TextButton(
                                    onClick = onRequestClearAllStats,
                                    enabled = !uiState.isDeletingDevices,
                                    modifier = Modifier.testTag("admin_clear_all_stats_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Clear all installation statistics",
                                        tint = p.error,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Clear All Stats",
                                        color = p.error,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StatCompactCard(
                                    label = "Total Installations",
                                    value = stats.totalInstallations.toString(),
                                    accent = p.accent,
                                    palette = p,
                                    tag = "stat_total_installations",
                                    modifier = Modifier.weight(1f)
                                )
                                StatCompactCard(
                                    label = "Active Devices",
                                    value = stats.activeDevices.toString(),
                                    accent = p.success,
                                    palette = p,
                                    tag = "stat_active_devices",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StatCompactCard(
                                    label = "Stable Installs",
                                    value = stats.stableInstallations.toString(),
                                    accent = p.stableColor,
                                    palette = p,
                                    tag = "stat_stable_installations",
                                    modifier = Modifier.weight(1f)
                                )
                                StatCompactCard(
                                    label = "Beta Installs",
                                    value = stats.betaInstallations.toString(),
                                    accent = p.betaColor,
                                    palette = p,
                                    tag = "stat_beta_installations",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StatCompactCard(
                                    label = "New Installs",
                                    value = stats.newInstallations.toString(),
                                    accent = p.accent,
                                    palette = p,
                                    tag = "stat_new_installations",
                                    modifier = Modifier.weight(1f)
                                )
                                StatCompactCard(
                                    label = "Active (24h)",
                                    value = stats.recentlyActiveDevices.toString(),
                                    accent = p.success,
                                    palette = p,
                                    tag = "stat_recently_active",
                                    modifier = Modifier.weight(1f)
                                )
                                StatCompactCard(
                                    label = "With Location",
                                    value = stats.devicesWithAvailableLocation.toString(),
                                    accent = p.textPrimary,
                                    palette = p,
                                    tag = "stat_devices_with_location",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    item(key = "channel_tracking") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Release Channels",
                                color = p.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ChannelTrackingCard(
                                    title = "Stable",
                                    summary = uiState.snapshot.stableTracking,
                                    accent = p.stableColor,
                                    palette = p,
                                    tag = "admin_stable_tracking_card",
                                    modifier = Modifier.weight(1f)
                                )
                                ChannelTrackingCard(
                                    title = "Beta",
                                    summary = uiState.snapshot.betaTracking,
                                    accent = p.betaColor,
                                    palette = p,
                                    tag = "admin_beta_tracking_card",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    item(key = "installations_search") {
                        val visibleDevices = uiState.snapshot.installations
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Installed Devices (${visibleDevices.size})",
                                    color = p.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (visibleDevices.isNotEmpty()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        TextButton(
                                            onClick = {
                                                if (uiState.selectedInstallationIds.size == visibleDevices.size) {
                                                    onClearDeviceSelection()
                                                } else {
                                                    onSelectAllDevices()
                                                }
                                            },
                                            modifier = Modifier.testTag("admin_select_all_devices_button")
                                        ) {
                                            Text(
                                                text = if (uiState.selectedInstallationIds.size == visibleDevices.size) {
                                                    "Clear Selection"
                                                } else {
                                                    "Select All"
                                                },
                                                color = p.accent,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "Session expires ${formatAdminTimestamp(session.expiresAtIso)}",
                                        color = p.textMuted,
                                        fontSize = 10.5.sp
                                    )
                                }
                            }

                            if (uiState.isSelectionMode) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = p.cardElevated,
                                    border = BorderStroke(1.dp, p.error.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("admin_bulk_selection_bar")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${uiState.selectedCount} selected",
                                            color = p.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.testTag("admin_selected_count_label")
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            TextButton(
                                                onClick = onClearDeviceSelection,
                                                modifier = Modifier.testTag("admin_clear_selection_button")
                                            ) {
                                                Text("Cancel", color = p.textSecondary, fontSize = 12.sp)
                                            }
                                            Button(
                                                onClick = onRequestBulkDeleteDevices,
                                                enabled = !uiState.isDeletingDevices,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = p.error,
                                                    contentColor = Color.White
                                                ),
                                                shape = RoundedCornerShape(9.dp),
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 38.dp)
                                                    .testTag("admin_bulk_delete_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "Delete selected devices",
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete Selected (${uiState.selectedCount})",
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = uiState.searchQuery,
                                onValueChange = onSearchQueryChanged,
                                placeholder = {
                                    Text(
                                        text = "Search model, manufacturer, source, version, ID...",
                                        color = p.textMuted,
                                        fontSize = 12.5.sp
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = "Search devices",
                                        tint = p.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (uiState.searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { onSearchQueryChanged("") },
                                            modifier = Modifier.testTag("admin_search_clear")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Clear search",
                                                tint = p.textMuted,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = p.accent,
                                    unfocusedBorderColor = p.border,
                                    focusedContainerColor = p.card,
                                    unfocusedContainerColor = p.card,
                                    focusedTextColor = p.textPrimary,
                                    unfocusedTextColor = p.textPrimary
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_device_search_input")
                            )
                        }
                    }

                    val visibleDevices = uiState.snapshot.installations
                    if (visibleDevices.isEmpty() && !uiState.isLoading) {
                        item(key = "empty_devices") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = p.card,
                                border = BorderStroke(1.dp, p.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_empty_devices_state")
                            ) {
                                Text(
                                    text = "No matching installations found.",
                                    color = p.textMuted,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.padding(18.dp)
                                )
                            }
                        }
                    } else {
                        items(
                            items = visibleDevices,
                            key = { it.installationId }
                        ) { record ->
                            val isSelected = uiState.selectedInstallationIds.contains(record.installationId)
                            DeviceInstallationCard(
                                record = record,
                                isSelected = isSelected,
                                palette = p,
                                onClick = { onSelectDevice(record) },
                                onToggleSelect = { onToggleDeviceSelection(record.installationId) },
                                onDeleteClick = { onRequestDeleteDevice(record) }
                            )
                        }
                    }

                    item(key = "bottom_spacer") {
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    uiState.selectedDeviceDetail?.let { selected ->
        AdminDeviceDetailDialog(
            record = selected,
            isLoading = uiState.isLoadingDeviceDetail,
            errorMessage = uiState.deviceDetailError,
            onDismiss = onDismissDeviceDetail,
            onDeleteDeviceLocation = onDeleteDeviceLocation,
            onRequestDeleteDevice = onRequestDeleteDevice
        )
    }

    uiState.devicePendingDeletion?.let { pendingRecord ->
        AdminDeleteDeviceConfirmDialog(
            record = pendingRecord,
            isDeleting = uiState.isDeletingDevices,
            onDismiss = onDismissDeleteDeviceConfirm,
            onConfirmDelete = onConfirmDeleteDevice
        )
    }

    if (uiState.showBulkDeleteConfirm && uiState.selectedCount > 0) {
        AdminBulkDeleteConfirmDialog(
            selectedCount = uiState.selectedCount,
            isDeleting = uiState.isDeletingDevices,
            onDismiss = onDismissBulkDeleteConfirm,
            onConfirmBulkDelete = onConfirmBulkDeleteDevices
        )
    }

    if (uiState.showClearAllStatsConfirm) {
        AdminClearAllStatsConfirmDialog(
            isClearing = uiState.isDeletingDevices,
            onDismiss = onDismissClearAllStatsConfirm,
            onConfirmClearAll = onConfirmClearAllStats
        )
    }

    if (showChangePasscodeDialog) {
        AdminChangePasscodeDialog(
            isLoading = uiState.isChangingPasscode,
            errorMessage = uiState.passcodeChangeError,
            successMessage = uiState.passcodeChangeSuccess,
            onDismiss = {
                showChangePasscodeDialog = false
                onClearPasscodeStatus()
            },
            onSubmit = onChangePasscode
        )
    }
}

@Composable
private fun AdminFilterChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    palette: AdminPalette,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) accentColor.copy(alpha = 0.16f) else palette.card,
        border = BorderStroke(1.dp, if (selected) accentColor else palette.border),
        modifier = Modifier
            .defaultMinSize(minHeight = 36.dp)
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        ) {
            Text(
                text = label,
                color = if (selected) accentColor else palette.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun StatCompactCard(
    label: String,
    value: String,
    accent: Color,
    palette: AdminPalette,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier.testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = value,
                color = accent,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = label,
                color = palette.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChannelTrackingCard(
    title: String,
    summary: ChannelTrackingSummary,
    accent: Color,
    palette: AdminPalette,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier.testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = "Latest: ${summary.latestPublishedVersion?.let { "v$it" } ?: "—"}",
                color = accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )

            MiniMetricRow("Installed", summary.totalInstallations.toString(), palette)
            MiniMetricRow("New", summary.newInstallations.toString(), palette)
            MiniMetricRow("Active", summary.activeDevices.toString(), palette)
            MiniMetricRow("Up to Date", summary.upToDateCount.toString(), palette)
            MiniMetricRow("Outdated", summary.updateAvailableCount.toString(), palette)

            if (summary.versionBreakdown.isNotEmpty()) {
                HorizontalDivider(color = palette.border)
                summary.versionBreakdown.take(3).forEach { vb ->
                    MiniMetricRow("v${vb.version}", "${vb.count}", palette)
                }
            }
        }
    }
}

@Composable
private fun MiniMetricRow(label: String, value: String, palette: AdminPalette) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = palette.textMuted, fontSize = 11.sp)
        Text(
            text = value,
            color = palette.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DeviceInstallationCard(
    record: AdminInstallationRecord,
    isSelected: Boolean,
    palette: AdminPalette,
    onClick: () -> Unit,
    onToggleSelect: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val channelColor = if (record.releaseChannel.equals("beta", ignoreCase = true)) {
        palette.betaColor
    } else {
        palette.stableColor
    }
    val shortId = record.installationId.take(8)

    Surface(
        shape = RoundedCornerShape(13.dp),
        color = if (isSelected) palette.cardElevated else palette.card,
        border = BorderStroke(1.dp, if (isSelected) palette.accent else palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("admin_device_item_$shortId")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    IconButton(
                        onClick = onToggleSelect,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("admin_device_select_$shortId")
                    ) {
                        Icon(
                            imageVector = if (isSelected) {
                                Icons.Rounded.CheckBox
                            } else {
                                Icons.Rounded.CheckBoxOutlineBlank
                            },
                            contentDescription = if (isSelected) "Deselect device" else "Select device",
                            tint = if (isSelected) palette.accent else palette.textMuted,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Column {
                        Text(
                            text = "${record.deviceManufacturer} ${record.deviceModel}",
                            color = palette.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Android ${record.androidVersion} • v${record.appVersion}" +
                                (record.previousAppVersion?.takeIf { it.isNotBlank() }?.let { " (from v$it)" } ?: ""),
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (record.hasLocation) Icons.Rounded.LocationOn else Icons.Rounded.LocationOff,
                        contentDescription = if (record.hasLocation) "Location available" else "Location unavailable",
                        tint = if (record.hasLocation) palette.success else palette.textMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = channelColor.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = record.releaseChannel.uppercase(Locale.US),
                            color = channelColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    IconButton(
                        onClick = onDeleteClick,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("admin_device_delete_$shortId")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete device installation",
                            tint = palette.error,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = palette.accent.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = record.installationSource,
                        color = palette.accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = formatUpdateStatusLabel(record.updateStatus),
                    color = if (record.updateStatus == "update_available") palette.warning else palette.textSecondary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "ID: $shortId…",
                    color = palette.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                if (record.updateCount > 0) {
                    Text(
                        text = "${record.updateCount} ${if (record.updateCount == 1) "update" else "updates"}",
                        color = palette.textSecondary,
                        fontSize = 10.5.sp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Installed: ${formatAdminTimestamp(record.installedAtIso)}",
                    color = palette.textMuted,
                    fontSize = 10.5.sp
                )
                Text(
                    text = "Active: ${formatAdminTimestamp(record.lastActiveAtIso)}",
                    color = palette.textMuted,
                    fontSize = 10.5.sp
                )
            }
        }
    }
}
