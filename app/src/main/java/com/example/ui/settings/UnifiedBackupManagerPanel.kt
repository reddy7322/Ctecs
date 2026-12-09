package com.example.ui.settings

import android.content.Intent
import com.example.ui.components.rememberRefreshHapticAction
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.backup.unified.BackupDestination
import com.example.backup.unified.BackupScheduleFrequency
import com.example.backup.unified.BackupSnapshotSource
import com.example.backup.unified.BackupSnapshotSummary
import com.example.backup.unified.CloudProviderStatus
import com.example.backup.unified.CloudProviderType
import com.example.backup.unified.UnifiedRestoreReport
import com.example.backup.unified.UnifiedRestoreSelection
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Minimalist, compact Unified Backup & Restore Settings interface.
 * Organized into four clean sections: Backup, Storage, Cloud Backup, and Restore.
 * All scheduling, local 3-backup retention, individual user-owned cloud OAuth, encryption,
 * and restore logic remain unchanged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedBackupManagerPanel(
    viewModel: MainViewModel,
    accentColor: Color,
    accentContentColor: Color
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors

    val config by viewModel.unifiedBackupConfig.collectAsStateWithLifecycle()
    val progress by viewModel.unifiedBackupProgress.collectAsStateWithLifecycle()
    val snapshots by viewModel.unifiedSnapshots.collectAsStateWithLifecycle()
    val cloudStatuses by viewModel.cloudProviderStatuses.collectAsStateWithLifecycle()
    val logs by viewModel.unifiedBackupLogs.collectAsStateWithLifecycle()
    val lastSuccessEpochMs by viewModel.unifiedLastBackupEpochMs.collectAsStateWithLifecycle()
    val lastSuccessSizeBytes by viewModel.unifiedLastBackupSizeBytes.collectAsStateWithLifecycle()
    val nextScheduledEpochMs by viewModel.unifiedNextScheduledEpochMs.collectAsStateWithLifecycle()
    val lastStatusMessage by viewModel.unifiedLastStatusMessage.collectAsStateWithLifecycle()
    val lastBackupResult by viewModel.lastUnifiedBackupResult.collectAsStateWithLifecycle()
    val lastRestoreReport by viewModel.lastUnifiedRestoreReport.collectAsStateWithLifecycle()
    val pendingOAuthUrl by viewModel.pendingOAuthLaunchUrl.collectAsStateWithLifecycle()

    var scheduleExpanded by remember { mutableStateOf(false) }
    var conditionsExpanded by remember { mutableStateOf(false) }
    var historyExpanded by remember { mutableStateOf(false) }
    var historyFilter by remember { mutableStateOf("ALL") } // ALL, LOCAL, CLOUD
    var logsExpanded by remember { mutableStateOf(false) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showEncryptionBackupDialog by remember { mutableStateOf(false) }
    var snapshotPendingRestore by remember { mutableStateOf<BackupSnapshotSummary?>(null) }
    var snapshotPendingDelete by remember { mutableStateOf<BackupSnapshotSummary?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshUnifiedBackupState(includeCloud = true)
    }

    // Launch official browser/Custom Tab OAuth 2.0 PKCE flow for individual user-owned cloud accounts
    LaunchedEffect(pendingOAuthUrl) {
        val url = pendingOAuthUrl ?: return@LaunchedEffect
        viewModel.consumePendingOAuthLaunchUrl()
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    // SAF folder picker for custom Local Storage Location
    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val label = treeUri.lastPathSegment?.substringAfter(':')?.ifBlank { "Custom Folder" } ?: "Custom Folder"
            viewModel.setLocalBackupSafFolder(treeUri, label)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ============================================================
        // 1. BACKUP
        // ============================================================
        MinimalSectionHeader("Backup")
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unified_backup_overview_card")
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                // Auto Backup [Toggle]
                MinimalSwitchRow(
                    icon = Icons.Outlined.Autorenew,
                    title = "Auto Backup",
                    subtitle = if (config.autoBackupEnabled && nextScheduledEpochMs > 0L) {
                        "Next: ${formatCompactTimestamp(nextScheduledEpochMs)}"
                    } else null,
                    checked = config.autoBackupEnabled,
                    accentColor = accentColor,
                    accentContentColor = accentContentColor,
                    switchTestTag = "unified_auto_backup_switch",
                    onCheckedChange = { enabled ->
                        viewModel.updateUnifiedBackupConfig { it.copy(autoBackupEnabled = enabled) }
                    }
                )

                SmartFadeDivider()

                // Schedule (expandable inline)
                val scheduleSummary = remember(config) {
                    val freqText = if (config.frequency == BackupScheduleFrequency.CUSTOM) {
                        "Every ${config.customIntervalHours}h"
                    } else {
                        config.frequency.label
                    }
                    "$freqText • ${config.formattedPreferredTime()} • ${config.destination.label.substringBefore(' ')}"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable { scheduleExpanded = !scheduleExpanded }
                        .padding(vertical = 6.dp)
                        .testTag("unified_schedule_card"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Schedule",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = scheduleSummary,
                            color = c.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (scheduleExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }

                if (scheduleExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Frequency chips
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            BackupScheduleFrequency.entries.forEach { freq ->
                                val selected = config.frequency == freq
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.updateUnifiedBackupConfig { it.copy(frequency = freq) } },
                                    border = null,
                                    label = { Text(compactFrequencyLabel(freq), fontSize = 10.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = c.secondarySurface,
                                        selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                        selectedLabelColor = accentColor
                                    ),
                                    modifier = Modifier
                                        .height(28.dp)
                                        .testTag("schedule_freq_${freq.key}")
                                )
                            }
                        }

                        if (config.frequency == BackupScheduleFrequency.WEEKLY) {
                            val days = listOf(
                                Calendar.SUNDAY to "Sun",
                                Calendar.MONDAY to "Mon",
                                Calendar.TUESDAY to "Tue",
                                Calendar.WEDNESDAY to "Wed",
                                Calendar.THURSDAY to "Thu",
                                Calendar.FRIDAY to "Fri",
                                Calendar.SATURDAY to "Sat"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                days.forEach { (calDay, label) ->
                                    val active = calDay in config.weeklyDays
                                    FilterChip(
                                        selected = active,
                                        onClick = {
                                            viewModel.updateUnifiedBackupConfig { current ->
                                                val next = if (active && current.weeklyDays.size > 1) {
                                                    current.weeklyDays - calDay
                                                } else {
                                                    current.weeklyDays + calDay
                                                }
                                                current.copy(weeklyDays = next)
                                            }
                                        },
                                        border = null,
                                        label = { Text(label, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = c.secondarySurface,
                                            selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                            selectedLabelColor = accentColor
                                        ),
                                        modifier = Modifier.height(26.dp)
                                    )
                                }
                            }
                        }

                        if (config.frequency == BackupScheduleFrequency.CUSTOM) {
                            CompactStepperRow(
                                label = "Interval",
                                valueText = "${config.customIntervalHours}h",
                                accentColor = accentColor,
                                onDecrement = {
                                    viewModel.updateUnifiedBackupConfig {
                                        it.copy(customIntervalHours = (it.customIntervalHours - 6L).coerceAtLeast(6L))
                                    }
                                },
                                onIncrement = {
                                    viewModel.updateUnifiedBackupConfig {
                                        it.copy(customIntervalHours = (it.customIntervalHours + 6L).coerceAtMost(720L))
                                    }
                                }
                            )
                        }

                        // Preferred time
                        CompactStepperRow(
                            label = "Time",
                            valueText = config.formattedPreferredTime(),
                            accentColor = accentColor,
                            onDecrement = {
                                viewModel.updateUnifiedBackupConfig { it.copy(preferredHour = (it.preferredHour + 23) % 24) }
                            },
                            onIncrement = {
                                viewModel.updateUnifiedBackupConfig { it.copy(preferredHour = (it.preferredHour + 1) % 24) }
                            }
                        )

                        // Destination (Local / Cloud / Both)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Destination", color = c.textSecondary, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                BackupDestination.entries.forEach { dest ->
                                    val selected = config.destination == dest
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.updateUnifiedBackupConfig { it.copy(destination = dest) } },
                                        border = null,
                                        label = {
                                            Text(
                                                text = if (dest == BackupDestination.BOTH) "Both" else dest.label,
                                                fontSize = 10.sp
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = c.secondarySurface,
                                            selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                            selectedLabelColor = accentColor
                                        ),
                                        modifier = Modifier
                                            .height(26.dp)
                                            .testTag("backup_dest_${dest.key}")
                                    )
                                }
                            }
                        }

                        // Collapsible network & charging conditions
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { conditionsExpanded = !conditionsExpanded }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Conditions & Alerts", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Icon(
                                imageVector = if (conditionsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(15.dp)
                            )
                        }

                        if (conditionsExpanded) {
                            CompactConditionToggle("Wi-Fi only", config.wifiOnly, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(wifiOnly = v, allowMobileData = if (v) false else it.allowMobileData) }
                            }
                            CompactConditionToggle("Mobile data", config.allowMobileData, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(allowMobileData = v, wifiOnly = if (v) false else it.wifiOnly) }
                            }
                            CompactConditionToggle("Charging only", config.requireCharging, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(requireCharging = v) }
                            }
                            CompactConditionToggle("Device idle", config.requireDeviceIdle, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(requireDeviceIdle = v) }
                            }
                            CompactConditionToggle("Auto retry", config.autoRetryOnFailure, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(autoRetryOnFailure = v) }
                            }
                            CompactConditionToggle("Success alerts", config.notifyOnSuccess, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(notifyOnSuccess = v) }
                            }
                            CompactConditionToggle("Failure alerts", config.notifyOnFailure, accentColor, accentContentColor) { v ->
                                viewModel.updateUnifiedBackupConfig { it.copy(notifyOnFailure = v) }
                            }
                        }
                    }
                }

                SmartFadeDivider()

                // Backup Now row
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clickable(enabled = !progress.isRunning) {
                                if (config.encryptionEnabled) {
                                    showEncryptionBackupDialog = true
                                } else {
                                    viewModel.runUnifiedBackupNow()
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudUpload,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Backup Now",
                                color = c.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            if (progress.isRunning) {
                                Text(
                                    text = progress.phase.ifBlank { "Backing up..." },
                                    color = accentColor,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        TextButton(
                            onClick = {
                                if (config.encryptionEnabled) {
                                    showEncryptionBackupDialog = true
                                } else {
                                    viewModel.runUnifiedBackupNow()
                                }
                            },
                            enabled = !progress.isRunning,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("unified_backup_now_button")
                        ) {
                            Text(
                                text = if (progress.isRunning) "Running" else "Run",
                                color = accentColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (progress.isRunning) {
                        LinearProgressIndicator(
                            progress = { progress.progressFraction.coerceIn(0.05f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .height(3.dp),
                            color = accentColor,
                            trackColor = c.secondarySurface
                        )
                    }
                }
            }
        }

        // ============================================================
        // 2. STORAGE
        // ============================================================
        MinimalSectionHeader("Storage")
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unified_retention_card")
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                // Local Storage
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable { safFolderLauncher.launch(null) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Local Storage", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = config.localFolderDisplayPath,
                            color = c.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = { safFolderLauncher.launch(null) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("change_local_backup_folder_button")
                    ) {
                        Text("Change", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                SmartFadeDivider()

                // Keep Last 3 Backups (Local retention)
                MinimalSwitchRow(
                    icon = Icons.Outlined.Storage,
                    title = "Keep Last ${config.localRetentionCount} Backups",
                    subtitle = "Local auto-cleanup",
                    checked = config.localAutoCleanupEnabled,
                    accentColor = accentColor,
                    accentContentColor = accentContentColor,
                    switchTestTag = "local_retention_toggle",
                    onCheckedChange = { enabled ->
                        viewModel.updateUnifiedBackupConfig { it.copy(localAutoCleanupEnabled = enabled) }
                    }
                )

                SmartFadeDivider()

                // Cloud Retention
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudQueue,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Cloud Retention", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Keep latest ${config.cloudRetentionCount}", color = c.textMuted, fontSize = 11.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(
                            onClick = {
                                viewModel.updateUnifiedBackupConfig {
                                    it.copy(cloudRetentionCount = (it.cloudRetentionCount - 1).coerceAtLeast(1))
                                }
                            },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.size(28.dp)
                        ) { Text("-", color = c.textSecondary, fontSize = 13.sp) }
                        Text("${config.cloudRetentionCount}", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        TextButton(
                            onClick = {
                                viewModel.updateUnifiedBackupConfig {
                                    it.copy(cloudRetentionCount = (it.cloudRetentionCount + 1).coerceAtMost(20))
                                }
                            },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.size(28.dp)
                        ) { Text("+", color = c.textSecondary, fontSize = 13.sp) }
                        Switch(
                            checked = config.cloudAutoCleanupEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.updateUnifiedBackupConfig { it.copy(cloudAutoCleanupEnabled = enabled) }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = accentContentColor, checkedTrackColor = accentColor),
                            modifier = Modifier
                                .scale(0.82f)
                                .testTag("cloud_retention_toggle")
                        )
                    }
                }

                SmartFadeDivider()

                // Encryption
                MinimalSwitchRow(
                    icon = Icons.Outlined.Lock,
                    title = "Encrypt Backups",
                    subtitle = "AES-256",
                    checked = config.encryptionEnabled,
                    accentColor = accentColor,
                    accentContentColor = accentContentColor,
                    switchTestTag = "backup_encryption_toggle",
                    onCheckedChange = { enabled ->
                        viewModel.updateUnifiedBackupConfig { it.copy(encryptionEnabled = enabled) }
                    }
                )

                SmartFadeDivider()

                // Backup History (collapsible compact list)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable { historyExpanded = !historyExpanded }
                        .padding(vertical = 4.dp)
                        .testTag("unified_backup_history_card"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.History,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Backup History", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (snapshots.isEmpty()) "No backups" else "${snapshots.size} saved",
                            color = c.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    Icon(
                        imageVector = if (historyExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }

                if (historyExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("ALL" to "All", "LOCAL" to "Local", "CLOUD" to "Cloud").forEach { (key, label) ->
                                FilterChip(
                                    selected = historyFilter == key,
                                    onClick = { historyFilter = key },
                                    border = null,
                                    label = { Text(label, fontSize = 10.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = c.secondarySurface,
                                        selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                        selectedLabelColor = accentColor
                                    ),
                                    modifier = Modifier.height(26.dp)
                                )
                            }
                        }

                        val filtered = snapshots.filter {
                            when (historyFilter) {
                                "LOCAL" -> it.source == BackupSnapshotSource.LOCAL
                                "CLOUD" -> it.source == BackupSnapshotSource.CLOUD
                                else -> true
                            }
                        }

                        if (filtered.isEmpty()) {
                            Text("No backups yet", color = c.textMuted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
                        } else {
                            filtered.forEachIndexed { idx, snap ->
                                if (idx > 0) SmartFadeDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (snap.encrypted) Icons.Outlined.Lock else Icons.Outlined.VerifiedUser,
                                        contentDescription = null,
                                        tint = if (snap.integrityValid) c.success else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = formatCompactTimestamp(snap.completedAtEpochMs),
                                            color = c.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val origin = if (snap.source == BackupSnapshotSource.CLOUD) {
                                            val pName = snap.providerType?.displayName ?: "Cloud"
                                            snap.ownerAccountLabel?.let { "$pName • $it" } ?: pName
                                        } else {
                                            "Local"
                                        }
                                        Text(
                                            text = "${snap.projectCount} proj • ${formatUnifiedBytes(snap.totalBytes)} • $origin",
                                            color = c.textMuted,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    TextButton(
                                        onClick = { snapshotPendingRestore = snap },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("Restore", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    IconButton(
                                        onClick = { snapshotPendingDelete = snap },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = c.textMuted, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }

                        if (logs.isNotEmpty()) {
                            SmartFadeDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { logsExpanded = !logsExpanded }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Logs (${logs.size})", color = c.textMuted, fontSize = 11.sp)
                                Icon(
                                    imageVector = if (logsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                    tint = c.textMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            if (logsExpanded) {
                                logs.take(8).forEach { log ->
                                    Text(
                                        text = "${if (log.success) "✓" else "✕"} ${log.summary}",
                                        color = if (log.success) c.textSecondary else MaterialTheme.colorScheme.error,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ============================================================
        // 3. CLOUD BACKUP
        // ============================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Cloud Backup",
                color = c.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp
            )
            val triggerCloudBackupRefresh = rememberRefreshHapticAction(
                isRefreshing = false,
                onRefresh = { viewModel.refreshUnifiedBackupState(includeCloud = true) }
            )
            IconButton(
                onClick = triggerCloudBackupRefresh,
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Refresh",
                    tint = c.textMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cloud_providers_card")
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                val cloudErr = lastBackupResult?.errorMessage
                if (!cloudErr.isNullOrBlank() && lastBackupResult?.cloudUploaded == false) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .testTag("cloud_backup_error_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = cloudErr,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    SmartFadeDivider()
                }

                val displayStatuses = cloudStatuses.ifEmpty {
                    listOf(
                        CloudProviderType.GOOGLE_DRIVE,
                        CloudProviderType.ONEDRIVE,
                        CloudProviderType.DROPBOX,
                        CloudProviderType.WEBDAV
                    ).map { CloudProviderStatus(it, isConnected = false, isConfigured = !it.supportsOAuth) }
                }

                displayStatuses.forEachIndexed { idx, st ->
                    if (idx > 0) SmartFadeDivider()
                    val isSelectedProvider = config.selectedCloudProvider == st.providerType
                    val providerLabel = when (st.providerType) {
                        CloudProviderType.GOOGLE_DRIVE -> "Google Drive"
                        CloudProviderType.ONEDRIVE -> "OneDrive"
                        CloudProviderType.DROPBOX -> "Dropbox"
                        CloudProviderType.WEBDAV -> "Other Providers"
                        CloudProviderType.CUSTOM -> "Other Providers"
                    }
                    val secondaryText = when {
                        st.authExpired -> "Expired"
                        st.isConnected -> {
                            val acct = st.accountInfo?.accountEmail?.ifBlank { st.accountInfo.displayName } ?: "Connected"
                            val quotaPart = st.quota?.takeIf { it.totalBytes > 0L }?.let {
                                " • ${formatUnifiedBytes(it.availableBytes)} free"
                            }.orEmpty()
                            "$acct$quotaPart"
                        }
                        st.providerType == CloudProviderType.WEBDAV -> "WebDAV"
                        else -> "Not connected"
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .clickable {
                                viewModel.updateUnifiedBackupConfig { it.copy(selectedCloudProvider = st.providerType) }
                            }
                            .padding(vertical = 4.dp)
                            .testTag("cloud_provider_row_${st.providerType.key}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                st.authExpired -> Icons.Outlined.WarningAmber
                                st.isConnected -> Icons.Outlined.CloudDone
                                st.providerType == CloudProviderType.WEBDAV -> Icons.Outlined.Cloud
                                else -> Icons.Outlined.CloudOff
                            },
                            contentDescription = null,
                            tint = when {
                                st.authExpired -> c.warning
                                st.isConnected -> accentColor
                                else -> c.textMuted
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = providerLabel,
                                    color = c.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isSelectedProvider && st.isConnected) {
                                    Text(
                                        text = "• Active",
                                        color = accentColor,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Text(
                                text = secondaryText,
                                color = if (st.authExpired) c.warning else c.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (st.isConnected && !st.authExpired) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = {
                                        if (st.providerType == CloudProviderType.WEBDAV) {
                                            viewModel.disconnectCloudProvider(st.providerType)
                                            showWebDavDialog = true
                                        } else {
                                            viewModel.switchCloudProviderAccount(st.providerType)
                                        }
                                    },
                                    enabled = !progress.isRunning,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("switch_provider_${st.providerType.key}")
                                ) {
                                    Text("Switch", color = c.textSecondary, fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = { viewModel.disconnectCloudProvider(st.providerType) },
                                    enabled = !progress.isRunning,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("disconnect_provider_${st.providerType.key}")
                                ) {
                                    Text("Disconnect", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                                }
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    if (st.providerType == CloudProviderType.WEBDAV) {
                                        showWebDavDialog = true
                                    } else {
                                        viewModel.startCloudProviderOAuth(st.providerType)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("connect_provider_${st.providerType.key}")
                            ) {
                                Text(
                                    text = if (st.authExpired) "Reconnect" else "Connect",
                                    color = accentColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        // ============================================================
        // 4. RESTORE
        // ============================================================
        MinimalSectionHeader("Restore")
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                // Restore Backup
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable(enabled = !progress.isRunning) {
                            val latest = snapshots.firstOrNull()
                            if (latest != null) {
                                snapshotPendingRestore = latest
                            } else {
                                viewModel.refreshUnifiedBackupState(includeCloud = true)
                            }
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Restore,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Restore Backup", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = snapshots.firstOrNull()?.let { formatCompactTimestamp(it.completedAtEpochMs) } ?: "No backups",
                            color = c.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = {
                            val latest = snapshots.firstOrNull()
                            if (latest != null) {
                                snapshotPendingRestore = latest
                            } else {
                                viewModel.refreshUnifiedBackupState(includeCloud = true)
                            }
                        },
                        enabled = !progress.isRunning,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("unified_restore_backup_button")
                    ) {
                        Text("Restore", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                SmartFadeDivider()

                // Last Backup
                val lastBackupValue = if (lastSuccessEpochMs > 0L) {
                    val sizePart = if (lastSuccessSizeBytes > 0L) " • ${formatUnifiedBytes(lastSuccessSizeBytes)}" else ""
                    "${formatCompactTimestamp(lastSuccessEpochMs)}$sizePart"
                } else {
                    "Never"
                }
                MinimalKeyValueRow(
                    icon = Icons.Outlined.Schedule,
                    label = "Last Backup",
                    value = lastBackupValue
                )

                SmartFadeDivider()

                // Backup Status
                MinimalKeyValueRow(
                    icon = Icons.Outlined.CheckCircle,
                    label = "Backup Status",
                    value = if (progress.isRunning) progress.phase.ifBlank { "Running" } else lastStatusMessage,
                    valueColor = if (progress.isRunning) accentColor else c.textSecondary
                )
            }
        }
    }

    // WebDAV HTTPS Connection Dialog
    if (showWebDavDialog) {
        var serverUrl by remember { mutableStateOf("https://") }
        var username by remember { mutableStateOf("") }
        var appToken by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showWebDavDialog = false },
            containerColor = c.surface,
            title = { Text("Connect WebDAV", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("HTTPS URL", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = appToken,
                        onValueChange = { appToken = it },
                        label = { Text("App Password / Token", fontSize = 12.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.connectWebDavProvider(serverUrl, username, appToken)
                        showWebDavDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = accentContentColor)
                ) { Text("Connect", fontSize = 12.sp) }
            },
            dismissButton = {
                TextButton(onClick = { showWebDavDialog = false }) { Text("Cancel", color = c.textSecondary, fontSize = 12.sp) }
            }
        )
    }

    // Encrypted Backup Password Prompt Dialog
    if (showEncryptionBackupDialog) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEncryptionBackupDialog = false },
            containerColor = c.surface,
            title = { Text("Backup Password", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Minimum 6 characters.", color = c.textMuted, fontSize = 11.sp)
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        label = { Text("Password", fontSize = 12.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEncryptionBackupDialog = false
                        viewModel.runUnifiedBackupNow(encryptionPassword = pwd)
                    },
                    enabled = pwd.length >= 6,
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = accentContentColor)
                ) { Text("Backup", fontSize = 12.sp) }
            },
            dismissButton = {
                TextButton(onClick = { showEncryptionBackupDialog = false }) { Text("Cancel", color = c.textSecondary, fontSize = 12.sp) }
            }
        )
    }

    // Restore Snapshot Dialog (Full or Specific Projects)
    snapshotPendingRestore?.let { snap ->
        var restoreAll by remember(snap) { mutableStateOf(true) }
        var chosenProjectIds by remember(snap) { mutableStateOf(snap.projects.map { it.projectId }.toSet()) }
        var restorePassword by remember(snap) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { snapshotPendingRestore = null },
            containerColor = c.surface,
            title = { Text("Restore Backup", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${formatCompactTimestamp(snap.completedAtEpochMs)} • ${snap.projectCount} proj • ${snap.galleryCount} media",
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { restoreAll = !restoreAll }
                    ) {
                        Checkbox(checked = restoreAll, onCheckedChange = { restoreAll = it })
                        Text("Restore All", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    if (!restoreAll && snap.projects.isNotEmpty()) {
                        snap.projects.forEach { proj ->
                            val checked = proj.projectId in chosenProjectIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 8.dp)
                                    .clickable {
                                        chosenProjectIds = if (checked) chosenProjectIds - proj.projectId else chosenProjectIds + proj.projectId
                                    }
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { now ->
                                        chosenProjectIds = if (now) chosenProjectIds + proj.projectId else chosenProjectIds - proj.projectId
                                    }
                                )
                                Column {
                                    Text(proj.projectName, color = c.textPrimary, fontSize = 12.sp)
                                    Text("${proj.originalKmzCount} KMZ • ${proj.calibrationPointCount} cal", color = c.textMuted, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    if (snap.encrypted) {
                        OutlinedTextField(
                            value = restorePassword,
                            onValueChange = { restorePassword = it },
                            label = { Text("Decryption Password", fontSize = 12.sp) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val sel = if (restoreAll) {
                            UnifiedRestoreSelection(restoreAll = true)
                        } else {
                            UnifiedRestoreSelection(restoreAll = false, selectedProjectIds = chosenProjectIds)
                        }
                        snapshotPendingRestore = null
                        viewModel.restoreUnifiedSnapshot(snap, sel, restorePassword.takeIf { it.isNotBlank() })
                    },
                    enabled = (!snap.encrypted || restorePassword.length >= 6) && (restoreAll || chosenProjectIds.isNotEmpty()),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = accentContentColor)
                ) { Text("Restore", fontSize = 12.sp) }
            },
            dismissButton = {
                TextButton(onClick = { snapshotPendingRestore = null }) { Text("Cancel", color = c.textSecondary, fontSize = 12.sp) }
            }
        )
    }

    // Delete Snapshot Confirmation Dialog
    snapshotPendingDelete?.let { snap ->
        AlertDialog(
            onDismissRequest = { snapshotPendingDelete = null },
            containerColor = c.surface,
            title = { Text("Delete Backup?", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Remove snapshot (${formatCompactTimestamp(snap.completedAtEpochMs)})? Active data stays untouched.",
                    color = c.textSecondary,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        snapshotPendingDelete = null
                        viewModel.deleteUnifiedSnapshot(snap)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete", fontSize = 12.sp) }
            },
            dismissButton = {
                TextButton(onClick = { snapshotPendingDelete = null }) { Text("Cancel", color = c.textSecondary, fontSize = 12.sp) }
            }
        )
    }

    // Unified Restore Report Summary Dialog
    lastRestoreReport?.let { report ->
        UnifiedRestoreSummaryDialog(
            report = report,
            accentColor = accentColor,
            onDismiss = { viewModel.clearLastUnifiedRestoreReport() }
        )
    }
}

@Composable
internal fun MinimalSectionHeader(title: String) {
    val c = CtecsTheme.colors
    Text(
        text = title,
        color = c.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp,
        modifier = Modifier.padding(start = 2.dp, top = 2.dp)
    )
}

@Composable
private fun MinimalSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    accentColor: Color,
    accentContentColor: Color,
    switchTestTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = c.textMuted,
            modifier = Modifier.size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = c.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = accentContentColor, checkedTrackColor = accentColor),
            modifier = Modifier
                .scale(0.84f)
                .let { if (switchTestTag != null) it.testTag(switchTestTag) else it }
        )
    }
}

@Composable
private fun MinimalKeyValueRow(
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color? = null
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = c.textMuted,
            modifier = Modifier.size(16.dp)
        )
        Text(label, color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = valueColor ?: c.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

@Composable
private fun CompactStepperRow(
    label: String,
    valueText: String,
    accentColor: Color,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = c.textSecondary, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onDecrement, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(28.dp)) {
                Text("-", color = c.textSecondary, fontSize = 13.sp)
            }
            Text(valueText, color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onIncrement, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(28.dp)) {
                Text("+", color = c.textSecondary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun CompactConditionToggle(
    label: String,
    checked: Boolean,
    accentColor: Color,
    accentContentColor: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = c.textSecondary, fontSize = 11.sp)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = accentContentColor, checkedTrackColor = accentColor),
            modifier = Modifier.scale(0.76f)
        )
    }
}

@Composable
private fun UnifiedRestoreSummaryDialog(
    report: UnifiedRestoreReport,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = {
            Text(
                text = if (report.success) "Restore Complete" else "Restore Failed",
                color = if (report.success) c.textPrimary else MaterialTheme.colorScheme.error,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (report.success) {
                    Text("Projects: ${report.restoredProjectIds.size} • KMZ: ${report.restoredRoutesCount} • Calibrations: ${report.restoredCalibrationsCount}", color = c.textPrimary, fontSize = 12.sp)
                    Text("Gallery: ${report.restoredGalleryCount} • Survey: ${report.restoredSurveySessionsCount} • DPR: ${report.restoredDprReportsCount}", color = c.textSecondary, fontSize = 11.sp)
                    Text("Settings: ${report.restoredSettingsCount} • Channel: ${report.restoredUpdateChannel ?: "preserved"}", color = c.textMuted, fontSize = 11.sp)
                } else {
                    Text(report.errorMessage ?: "Restore failed.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
            ) { Text("Done", fontSize = 12.sp) }
        }
    )
}

private fun compactFrequencyLabel(freq: BackupScheduleFrequency): String = when (freq) {
    BackupScheduleFrequency.EVERY_6_HOURS -> "6h"
    BackupScheduleFrequency.EVERY_12_HOURS -> "12h"
    BackupScheduleFrequency.DAILY -> "Daily"
    BackupScheduleFrequency.EVERY_2_DAYS -> "2 Days"
    BackupScheduleFrequency.WEEKLY -> "Weekly"
    BackupScheduleFrequency.MONTHLY -> "Monthly"
    BackupScheduleFrequency.CUSTOM -> "Custom"
}

private fun formatCompactTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "Never"
    return SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))
}

private fun formatUnifiedBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
