package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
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
 * Unified Automatic Backup, Cloud Storage & Uninstall Recovery Manager panel inside CTECS Settings.
 * Covers all required Backup & Restore capabilities while preserving CTECS Settings design language.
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
    val lastRestoreReport by viewModel.lastUnifiedRestoreReport.collectAsStateWithLifecycle()
    val pendingOAuthUrl by viewModel.pendingOAuthLaunchUrl.collectAsStateWithLifecycle()

    var historyFilter by remember { mutableStateOf("ALL") } // ALL, LOCAL, CLOUD
    var showLogsExpanded by remember { mutableStateOf(false) }
    var showScheduleConstraintsExpanded by remember { mutableStateOf(false) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showEncryptionBackupDialog by remember { mutableStateOf(false) }
    var snapshotPendingRestore by remember { mutableStateOf<BackupSnapshotSummary?>(null) }
    var snapshotPendingDelete by remember { mutableStateOf<BackupSnapshotSummary?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshUnifiedBackupState(includeCloud = true)
    }

    // Launch official browser/Custom Tab OAuth 2.0 PKCE flow when user taps Connect on Google Drive/OneDrive/Dropbox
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
        // 1. Unified Backup & Recovery Overview Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unified_backup_overview_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Automatic Backup & Uninstall Recovery",
                            color = c.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Preserves projects, KMZ/KML, chainages, Gallery & settings",
                            color = c.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = config.autoBackupEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateUnifiedBackupConfig { it.copy(autoBackupEnabled = enabled) }
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = accentContentColor, checkedTrackColor = accentColor),
                        modifier = Modifier.testTag("unified_auto_backup_switch")
                    )
                }

                SmartFadeDivider()

                // Key status metrics: Last Successful, Next Scheduled, Backup Size, Status
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusMetricRow("Last Successful Backup", formatUnifiedTimestamp(lastSuccessEpochMs))
                    StatusMetricRow(
                        "Next Scheduled Backup",
                        if (config.autoBackupEnabled && nextScheduledEpochMs > 0L) {
                            formatUnifiedTimestamp(nextScheduledEpochMs)
                        } else {
                            "Disabled"
                        }
                    )
                    StatusMetricRow(
                        "Backup Size",
                        if (lastSuccessSizeBytes > 0L) formatUnifiedBytes(lastSuccessSizeBytes) else "No snapshot yet"
                    )
                    StatusMetricRow("Status", lastStatusMessage, highlightColor = accentColor)
                }

                if (progress.isRunning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${progress.phase}: ${progress.detail}",
                            color = accentColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        LinearProgressIndicator(
                            progress = { progress.progressFraction.coerceIn(0.05f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = accentColor,
                            trackColor = c.secondarySurface
                        )
                    }
                }

                // Primary Actions: Backup Now & Restore Backup
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (config.encryptionEnabled) {
                                showEncryptionBackupDialog = true
                            } else {
                                viewModel.runUnifiedBackupNow()
                            }
                        },
                        enabled = !progress.isRunning,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = accentContentColor
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("unified_backup_now_button")
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Backup Now", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            val latest = snapshots.firstOrNull()
                            if (latest != null) {
                                snapshotPendingRestore = latest
                            } else {
                                viewModel.refreshUnifiedBackupState(includeCloud = true)
                            }
                        },
                        enabled = !progress.isRunning,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("unified_restore_backup_button")
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(17.dp), tint = accentColor)
                        Spacer(Modifier.width(6.dp))
                        Text("Restore Backup", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                    }
                }

                // Transparent Android uninstall behavior notice
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.secondarySurface
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Uninstalling removes app-private data on Android. CTECS stores backups in shared storage (${config.localFolderDisplayPath}) or your connected cloud so everything can be restored automatically on reinstall.",
                            color = c.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
            }
        }

        // 2. Destination & Local Storage Location Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Storage, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
                    Text("Backup Destination & Storage", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BackupDestination.entries.forEach { dest ->
                        val selected = config.destination == dest
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.updateUnifiedBackupConfig { it.copy(destination = dest) } },
                            label = { Text(dest.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                selectedLabelColor = accentColor
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("backup_dest_${dest.key}")
                        )
                    }
                }

                SmartFadeDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Local Storage Location", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                        modifier = Modifier.testTag("change_local_backup_folder_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Choose Folder", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 3. Automatic Backup Schedule & Constraints Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unified_schedule_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
                    Text("Backup Schedule", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    BackupScheduleFrequency.entries.forEach { freq ->
                        val selected = config.frequency == freq
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.updateUnifiedBackupConfig { it.copy(frequency = freq) } },
                            label = { Text(freq.label, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                selectedLabelColor = accentColor
                            ),
                            modifier = Modifier.testTag("schedule_freq_${freq.key}")
                        )
                    }
                }

                // Weekly day selector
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
                                label = { Text(label, fontSize = 10.sp) }
                            )
                        }
                    }
                }

                // Custom interval hours stepper
                if (config.frequency == BackupScheduleFrequency.CUSTOM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Custom Interval", color = c.textPrimary, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.updateUnifiedBackupConfig {
                                        it.copy(customIntervalHours = (it.customIntervalHours - 6L).coerceAtLeast(6L))
                                    }
                                }
                            ) { Text("-6h", fontSize = 11.sp) }
                            Text("${config.customIntervalHours}h", color = accentColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            OutlinedButton(
                                onClick = {
                                    viewModel.updateUnifiedBackupConfig {
                                        it.copy(customIntervalHours = (it.customIntervalHours + 6L).coerceAtMost(720L))
                                    }
                                }
                            ) { Text("+6h", fontSize = 11.sp) }
                        }
                    }
                }

                // Preferred Backup Time quick selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Preferred Backup Time", color = c.textPrimary, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.updateUnifiedBackupConfig {
                                    it.copy(preferredHour = (it.preferredHour + 23) % 24)
                                }
                            }
                        ) { Text("-", fontSize = 12.sp) }
                        Text(config.formattedPreferredTime(), color = accentColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        OutlinedButton(
                            onClick = {
                                viewModel.updateUnifiedBackupConfig {
                                    it.copy(preferredHour = (it.preferredHour + 1) % 24)
                                }
                            }
                        ) { Text("+", fontSize = 12.sp) }
                    }
                }

                TextButton(
                    onClick = { showScheduleConstraintsExpanded = !showScheduleConstraintsExpanded }
                ) {
                    Text(
                        text = if (showScheduleConstraintsExpanded) "Hide Backup Conditions & Alerts" else "Configure Backup Conditions & Alerts",
                        color = accentColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (showScheduleConstraintsExpanded) {
                    SmartFadeDivider()
                    ToggleRow("Backup only when charging", config.requireCharging, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(requireCharging = v) }
                    }
                    ToggleRow("Wi-Fi only (cloud uploads)", config.wifiOnly, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(wifiOnly = v, allowMobileData = if (v) false else it.allowMobileData) }
                    }
                    ToggleRow("Allow mobile data", config.allowMobileData, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(allowMobileData = v, wifiOnly = if (v) false else it.wifiOnly) }
                    }
                    ToggleRow("Backup when device is idle", config.requireDeviceIdle, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(requireDeviceIdle = v) }
                    }
                    ToggleRow("Automatic retry after failure", config.autoRetryOnFailure, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(autoRetryOnFailure = v) }
                    }
                    ToggleRow("Notify on backup success", config.notifyOnSuccess, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(notifyOnSuccess = v) }
                    }
                    ToggleRow("Notify on backup failure", config.notifyOnFailure, accentColor) { v ->
                        viewModel.updateUnifiedBackupConfig { it.copy(notifyOnFailure = v) }
                    }
                }
            }
        }

        // 4. Retention Policy & Optional Encryption Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unified_retention_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Automatic Retention & Security", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)

                ToggleRow(
                    label = "Local Auto-Cleanup (Keep latest ${config.localRetentionCount} backups)",
                    checked = config.localAutoCleanupEnabled,
                    accentColor = accentColor,
                    testTag = "local_retention_toggle"
                ) { enabled ->
                    viewModel.updateUnifiedBackupConfig { it.copy(localAutoCleanupEnabled = enabled) }
                }
                Text(
                    text = "After verifying a new local backup, CTECS keeps the latest ${config.localRetentionCount} snapshots and removes older ones. Original Gallery photos, KMZ files, projects, and cloud backups are never touched.",
                    color = c.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )

                SmartFadeDivider()

                ToggleRow(
                    label = "Independent Cloud Retention (Keep latest ${config.cloudRetentionCount})",
                    checked = config.cloudAutoCleanupEnabled,
                    accentColor = accentColor,
                    testTag = "cloud_retention_toggle"
                ) { enabled ->
                    viewModel.updateUnifiedBackupConfig { it.copy(cloudAutoCleanupEnabled = enabled) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Cloud Snapshots to Keep", color = c.textSecondary, fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            viewModel.updateUnifiedBackupConfig {
                                it.copy(cloudRetentionCount = (it.cloudRetentionCount - 1).coerceAtLeast(1))
                            }
                        }) { Text("-", fontSize = 11.sp) }
                        Text("${config.cloudRetentionCount}", color = accentColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        OutlinedButton(onClick = {
                            viewModel.updateUnifiedBackupConfig {
                                it.copy(cloudRetentionCount = (it.cloudRetentionCount + 1).coerceAtMost(20))
                            }
                        }) { Text("+", fontSize = 11.sp) }
                    }
                }

                SmartFadeDivider()

                ToggleRow(
                    label = "Optional AES-256 Backup Encryption",
                    checked = config.encryptionEnabled,
                    accentColor = accentColor,
                    testTag = "backup_encryption_toggle"
                ) { enabled ->
                    viewModel.updateUnifiedBackupConfig { it.copy(encryptionEnabled = enabled) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (config.encryptionEnabled) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = if (config.encryptionEnabled) c.warning else c.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (config.encryptionEnabled) {
                            "Password is requested on each encrypted backup/restore and never stored in plaintext."
                        } else {
                            "Enable to protect backups with a user-controlled AES-256-GCM password."
                        },
                        color = c.textMuted,
                        fontSize = 10.sp
                    )
                }
            }
        }

        // 5. Cloud Backup Providers Card (Google Drive, Microsoft OneDrive, Dropbox, WebDAV)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cloud_providers_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Cloud, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Cloud Backup Providers", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Syncs verified archives into CTECS Backups/", color = c.textMuted, fontSize = 10.sp)
                        }
                    }
                    IconButton(onClick = { viewModel.refreshUnifiedBackupState(includeCloud = true) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh cloud status", tint = accentColor, modifier = Modifier.size(18.dp))
                    }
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.updateUnifiedBackupConfig { it.copy(selectedCloudProvider = st.providerType) }
                            }
                            .padding(vertical = 4.dp)
                            .testTag("cloud_provider_row_${st.providerType.key}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                st.authExpired -> Icons.Default.WarningAmber
                                st.isConnected -> Icons.Default.CloudDone
                                else -> Icons.Default.CloudOff
                            },
                            contentDescription = null,
                            tint = when {
                                st.authExpired -> c.warning
                                st.isConnected -> c.success
                                else -> c.textMuted
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = st.providerType.displayName,
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (isSelectedProvider) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = accentColor.copy(alpha = 0.16f)) {
                                        Text(
                                            text = "Active",
                                            color = accentColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = when {
                                    st.authExpired -> "Session expired — reconnect required"
                                    st.isConnected -> st.accountInfo?.displayName?.ifBlank { "Connected" } ?: "Connected"
                                    else -> st.providerType.subtitle
                                },
                                color = if (st.authExpired) c.warning else c.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            st.quota?.let { q ->
                                if (q.totalBytes > 0L) {
                                    Text(
                                        text = "Available: ${formatUnifiedBytes(q.availableBytes)} of ${formatUnifiedBytes(q.totalBytes)}",
                                        color = c.textMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }

                        if (st.isConnected && !st.authExpired) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = {
                                        viewModel.runUnifiedBackupNow(
                                            destinationOverride = BackupDestination.CLOUD,
                                            cloudProviderOverride = st.providerType
                                        )
                                    },
                                    enabled = !progress.isRunning
                                ) {
                                    Text("Sync", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                TextButton(
                                    onClick = { viewModel.disconnectCloudProvider(st.providerType) },
                                    modifier = Modifier.testTag("disconnect_provider_${st.providerType.key}")
                                ) {
                                    Text("Disconnect", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    if (st.providerType == CloudProviderType.WEBDAV) {
                                        showWebDavDialog = true
                                    } else {
                                        viewModel.startCloudProviderOAuth(st.providerType)
                                    }
                                },
                                modifier = Modifier.testTag("connect_provider_${st.providerType.key}")
                            ) {
                                Text(
                                    text = if (st.authExpired) "Reconnect" else "Connect",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentColor
                                )
                            }
                        }
                    }
                }
            }
        }

        // 6. Unified Backup History (Local & Cloud) + Operation Logs Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unified_backup_history_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.History, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
                        Text("Backup History (${snapshots.size})", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("ALL" to "All", "LOCAL" to "Local", "CLOUD" to "Cloud").forEach { (key, label) ->
                            FilterChip(
                                selected = historyFilter == key,
                                onClick = { historyFilter = key },
                                label = { Text(label, fontSize = 10.sp) }
                            )
                        }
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
                    Text(
                        text = "No full CTECS backups yet. Tap 'Backup Now' to create your first verified local or cloud snapshot.",
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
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
                                imageVector = if (snap.encrypted) Icons.Default.Lock else Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = if (snap.integrityValid) c.success else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = formatUnifiedTimestamp(snap.completedAtEpochMs),
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${snap.projectCount} proj • ${snap.galleryCount} media • ${formatUnifiedBytes(snap.totalBytes)} • ${snap.snapshotType.label}",
                                    color = c.textSecondary,
                                    fontSize = 11.sp
                                )
                                Text(
                                    text = "${if (snap.source == BackupSnapshotSource.CLOUD) snap.providerType?.displayName ?: "Cloud" else "Local"} • v${snap.appVersionName} (${snap.updateChannel.uppercase(Locale.US)})",
                                    color = c.textMuted,
                                    fontSize = 10.sp
                                )
                            }
                            TextButton(onClick = { snapshotPendingRestore = snap }) {
                                Text("Restore", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = { snapshotPendingDelete = snap }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete backup", tint = c.textMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                // Activity Logs Toggle
                if (logs.isNotEmpty()) {
                    SmartFadeDivider()
                    TextButton(onClick = { showLogsExpanded = !showLogsExpanded }) {
                        Text(
                            text = if (showLogsExpanded) "Hide Backup & Restore Logs" else "View Backup & Restore Logs (${logs.size})",
                            color = accentColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (showLogsExpanded) {
                        logs.take(10).forEach { log ->
                            Column(modifier = Modifier.padding(vertical = 2.dp)) {
                                Text(
                                    text = "${if (log.success) "✓" else "✕"} [${log.operation}] ${log.summary}",
                                    color = if (log.success) c.textPrimary else MaterialTheme.colorScheme.error,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (log.details.isNotBlank()) {
                                    Text(
                                        text = "${formatUnifiedTimestamp(log.timestampEpochMs)} — ${log.details}",
                                        color = c.textMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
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
            title = { Text("Connect WebDAV Cloud Server", color = c.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter your HTTPS WebDAV endpoint (e.g. Nextcloud, ownCloud, Synology). Credentials are encrypted in Android Keystore and never included in backup files.",
                        color = c.textSecondary,
                        fontSize = 11.sp
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("HTTPS Server URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = appToken,
                        onValueChange = { appToken = it },
                        label = { Text("App Password / Token") },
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
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showWebDavDialog = false }) { Text("Cancel", color = c.textSecondary) }
            }
        )
    }

    // Encrypted Backup Password Prompt Dialog
    if (showEncryptionBackupDialog) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEncryptionBackupDialog = false },
            containerColor = c.surface,
            title = { Text("Enter Backup Encryption Password", color = c.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Minimum 6 characters. Keep this password safe — CTECS never stores your password and cannot recover encrypted backups without it.",
                        color = c.textSecondary,
                        fontSize = 11.sp
                    )
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        label = { Text("Encryption Password") },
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
                ) { Text("Start Encrypted Backup") }
            },
            dismissButton = {
                TextButton(onClick = { showEncryptionBackupDialog = false }) { Text("Cancel", color = c.textSecondary) }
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
            title = { Text("Restore CTECS Backup", color = c.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${formatUnifiedTimestamp(snap.completedAtEpochMs)} • ${snap.projectCount} project(s), ${snap.galleryCount} media",
                        color = c.textSecondary,
                        fontSize = 12.sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { restoreAll = !restoreAll }
                    ) {
                        Checkbox(checked = restoreAll, onCheckedChange = { restoreAll = it })
                        Text("Restore Complete App Data (Recommended)", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (!restoreAll && snap.projects.isNotEmpty()) {
                        snap.projects.forEach { proj ->
                            val checked = proj.projectId in chosenProjectIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp)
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
                                    Text(proj.projectName, color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Text("${proj.originalKmzCount} KMZ • ${proj.calibrationPointCount} calibrations", color = c.textMuted, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    if (snap.encrypted) {
                        OutlinedTextField(
                            value = restorePassword,
                            onValueChange = { restorePassword = it },
                            label = { Text("Backup Decryption Password") },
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
                ) { Text("Restore Now", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { snapshotPendingRestore = null }) { Text("Cancel", color = c.textSecondary) }
            }
        )
    }

    // Delete Snapshot Confirmation Dialog
    snapshotPendingDelete?.let { snap ->
        AlertDialog(
            onDismissRequest = { snapshotPendingDelete = null },
            containerColor = c.surface,
            title = { Text("Delete Backup Snapshot?", color = c.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "This removes only this backup snapshot (${formatUnifiedTimestamp(snap.completedAtEpochMs)}). Your active projects, Gallery photos, and KMZ files will not be affected.",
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
                ) { Text("Delete Snapshot") }
            },
            dismissButton = {
                TextButton(onClick = { snapshotPendingDelete = null }) { Text("Cancel", color = c.textSecondary) }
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
private fun StatusMetricRow(
    label: String,
    value: String,
    highlightColor: Color? = null
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = c.textSecondary, fontSize = 11.sp)
        Text(
            text = value,
            color = highlightColor ?: c.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    accentColor: Color,
    testTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = c.textPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = accentColor),
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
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
                text = if (report.success) "Full CTECS Restore Complete" else "Restore Failed",
                color = c.textPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (report.success) {
                    Text("Projects Restored: ${report.restoredProjectIds.size}", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("KMZ/KML Routes Restored: ${report.restoredRoutesCount}", color = c.textSecondary, fontSize = 11.sp)
                    Text("Calibrations Restored: ${report.restoredCalibrationsCount}", color = c.textSecondary, fontSize = 11.sp)
                    Text("Gallery Media Restored: ${report.restoredGalleryCount}", color = c.textSecondary, fontSize = 11.sp)
                    Text("Surveys / DPR / Activities / QC: ${report.restoredSurveySessionsCount} / ${report.restoredDprReportsCount} / ${report.restoredActivitiesCount} / ${report.restoredQcRecordsCount}", color = c.textSecondary, fontSize = 11.sp)
                    report.restoredUpdateChannel?.let {
                        Text("Update Channel Restored: ${it.uppercase(Locale.US)}", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (report.postRestoreIntegrity?.isValid == true) {
                        Text("✓ Post-restore project & chainage integrity verified.", color = c.success, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Text(report.errorMessage ?: "Restore failed.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor)
            ) { Text("Done", fontWeight = FontWeight.Bold) }
        }
    )
}

private fun formatUnifiedTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "Never"
    return SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(epochMs))
}

private fun formatUnifiedBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
