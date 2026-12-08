package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.UploadFile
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.backup.BackupCategory
import com.example.backup.BackupHistoryItem
import com.example.backup.BackupPreviewInfo
import com.example.backup.BackupRestoreReport
import com.example.backup.BackupValidationStatus
import com.example.backup.RestoreMode
import com.example.ui.MainViewModel
import com.example.ui.ToastType
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.rememberDialogColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRestoreContent(
    viewModel: MainViewModel,
    accentColor: Color,
    accentContentColor: Color
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val history by viewModel.backupHistory.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
    val progress by viewModel.backupProgress.collectAsStateWithLifecycle()
    val progressMessage by viewModel.backupProgressMessage.collectAsStateWithLifecycle()
    val lastExportResult by viewModel.lastBackupExportResult.collectAsStateWithLifecycle()
    val pendingPreview by viewModel.pendingBackupPreview.collectAsStateWithLifecycle()
    val lastRestoreReport by viewModel.lastRestoreReport.collectAsStateWithLifecycle()

    var defaultRestoreMode by remember { mutableStateOf(RestoreMode.COMPLETE) }
    var itemPendingDelete by remember { mutableStateOf<BackupHistoryItem?>(null) }
    var fileHistoryExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshBackupHistory()
    }

    val exportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportSettingsBackup(uri)
        }
    }

    val importSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            viewModel.inspectBackupUriForRestore(uri)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact Quick Settings File Export / Import Section
        MinimalSectionHeader("Settings File")
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                // Export & Import compact action row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val fileName = viewModel.settingsBackupManager.generateDefaultBackupFileName()
                            exportSafLauncher.launch(fileName)
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = accentContentColor
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                            .testTag("backup_export_button")
                    ) {
                        Icon(Icons.Outlined.Backup, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    Button(
                        onClick = {
                            importSafLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor.copy(alpha = 0.12f),
                            contentColor = accentColor
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                            .testTag("backup_import_button")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }

                if (isBusy) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = progressMessage ?: "Processing...",
                        fontSize = 11.sp,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = accentColor,
                        trackColor = c.secondarySurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                SmartFadeDivider()

                // Last Backup Info (compact single row)
                val latestItem = history.firstOrNull()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Last Backup Info",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary
                        )
                        Text(
                            text = if (latestItem != null) {
                                "${formatBackupDate(latestItem.createdAtEpochMs)} • ${formatBytes(latestItem.sizeBytes)}"
                            } else {
                                "None"
                            },
                            fontSize = 11.sp,
                            color = c.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (latestItem != null) {
                        ValidationStatusBadge(status = latestItem.validationStatus)
                    } else if (lastExportResult != null && !lastExportResult!!.success) {
                        ValidationStatusBadge(status = BackupValidationStatus.MALFORMED_ARCHIVE)
                    }
                }

                SmartFadeDivider()

                // Restore Options (compact inline chips)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Restore Options",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = defaultRestoreMode == RestoreMode.COMPLETE,
                            onClick = { defaultRestoreMode = RestoreMode.COMPLETE },
                            border = null,
                            label = { Text("Complete", fontSize = 10.sp, fontWeight = FontWeight.Medium) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = c.secondarySurface,
                                selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                selectedLabelColor = accentColor
                            ),
                            modifier = Modifier
                                .height(28.dp)
                                .testTag("restore_mode_complete_chip")
                        )
                        FilterChip(
                            selected = defaultRestoreMode == RestoreMode.SELECTIVE,
                            onClick = { defaultRestoreMode = RestoreMode.SELECTIVE },
                            border = null,
                            label = { Text("Selective", fontSize = 10.sp, fontWeight = FontWeight.Medium) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = c.secondarySurface,
                                selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                selectedLabelColor = accentColor
                            ),
                            modifier = Modifier
                                .height(28.dp)
                                .testTag("restore_mode_selective_chip")
                        )
                    }
                }
            }
        }

        // Minimalist Unified Backup, Storage, Cloud Backup & Restore Sections
        UnifiedBackupManagerPanel(
            viewModel = viewModel,
            accentColor = accentColor,
            accentContentColor = accentContentColor
        )

        // Compact Exported Settings File History (collapsible)
        if (history.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.surface,
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 42.dp)
                            .clickable { fileHistoryExpanded = !fileHistoryExpanded }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Outlined.History, contentDescription = null, tint = c.textMuted, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Exported Files (${history.size})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (fileHistoryExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            tint = c.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    if (fileHistoryExpanded) {
                        history.forEachIndexed { idx, item ->
                            SmartFadeDivider()
                            BackupHistoryRow(
                                item = item,
                                accentColor = accentColor,
                                isBusy = isBusy,
                                onRestoreClick = { viewModel.inspectHistoryItemForRestore(item) },
                                onShareClick = {
                                    val shareUri = viewModel.getShareBackupUri(item)
                                    if (shareUri != null) {
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/zip"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
                                            putExtra(Intent.EXTRA_SUBJECT, item.fileName)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(sendIntent, "Share CTECS Settings Backup"))
                                    } else {
                                        viewModel.showToast("Unable to share backup file", ToastType.ERROR)
                                    }
                                },
                                onDeleteClick = { itemPendingDelete = item }
                            )
                        }
                    }
                }
            }
        }
    }

    // Preview & Selective/Complete Confirmation Dialog
    pendingPreview?.let { preview ->
        BackupPreviewConfirmationDialog(
            preview = preview,
            initialMode = defaultRestoreMode,
            accentColor = accentColor,
            accentContentColor = accentContentColor,
            onConfirmRestore = { mode, selectedCategories ->
                viewModel.confirmRestoreFromPreview(mode, selectedCategories)
            },
            onDismiss = { viewModel.dismissBackupPreview() }
        )
    }

    // Detailed Restore Summary Dialog
    lastRestoreReport?.let { report ->
        BackupRestoreSummaryDialog(
            report = report,
            accentColor = accentColor,
            onDismiss = { viewModel.dismissRestoreReport() }
        )
    }

    // Delete Backup Confirmation Dialog
    itemPendingDelete?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { itemPendingDelete = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            tonalElevation = 0.dp,
            title = { Text("Delete File?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = dialogColors.titleColor) },
            text = {
                Text(
                    "Remove '${target.fileName}'? Current app settings and media remain untouched.",
                    fontSize = 12.sp,
                    color = dialogColors.textSecondaryColor
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteBackupHistoryItem(target)
                        itemPendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Delete", fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { itemPendingDelete = null }) {
                    Text("Cancel", fontSize = 12.sp, color = dialogColors.textSecondaryColor)
                }
            }
        )
    }
}

@Composable
private fun BackupHistoryRow(
    item: BackupHistoryItem,
    accentColor: Color,
    isBusy: Boolean,
    onRestoreClick: () -> Unit,
    onShareClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.fileName,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${formatBackupDate(item.createdAtEpochMs)} • ${formatBytes(item.sizeBytes)}",
                fontSize = 10.sp,
                color = c.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onRestoreClick,
            enabled = !isBusy && (item.validationStatus == BackupValidationStatus.VALID || item.validationStatus == BackupValidationStatus.VALID_WITH_WARNINGS),
            modifier = Modifier.size(34.dp).testTag("history_restore_${item.fileName}")
        ) {
            Icon(Icons.Outlined.RestorePage, contentDescription = "Restore", tint = accentColor, modifier = Modifier.size(16.dp))
        }
        IconButton(
            onClick = onShareClick,
            enabled = !isBusy,
            modifier = Modifier.size(34.dp).testTag("history_share_${item.fileName}")
        ) {
            Icon(Icons.Outlined.Share, contentDescription = "Share", tint = c.textMuted, modifier = Modifier.size(15.dp))
        }
        IconButton(
            onClick = onDeleteClick,
            enabled = !isBusy,
            modifier = Modifier.size(34.dp).testTag("history_delete_${item.fileName}")
        ) {
            Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun BackupPreviewConfirmationDialog(
    preview: BackupPreviewInfo,
    initialMode: RestoreMode,
    accentColor: Color,
    accentContentColor: Color,
    onConfirmRestore: (RestoreMode, Set<BackupCategory>) -> Unit,
    onDismiss: () -> Unit
) {
    val dialogColors = rememberDialogColors()
    var restoreMode by remember(preview) { mutableStateOf(initialMode) }
    var selectedCategories by remember(preview) {
        mutableStateOf(preview.availableCategories.ifEmpty { BackupCategory.entries.toSet() })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = if (preview.isRestorable) Icons.Outlined.VerifiedUser else Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = if (preview.isRestorable) accentColor else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (preview.isRestorable) "Confirm Restore" else "Invalid File",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = dialogColors.titleColor
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(preview.sourceLabel, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = dialogColors.textColor, modifier = Modifier.weight(1f))
                    ValidationStatusBadge(status = preview.validationStatus)
                }
                preview.manifest?.let { m ->
                    Text(
                        text = "${formatBackupDate(m.createdAtEpochMs)} • v${m.appVersionName} • ${m.totalSettingsCount} settings",
                        fontSize = 11.sp,
                        color = dialogColors.textSecondaryColor
                    )
                }

                if (preview.warnings.isNotEmpty() || preview.adaptedSettingsPreview.isNotEmpty()) {
                    (preview.warnings + preview.adaptedSettingsPreview).forEach { note ->
                        Text("• $note", fontSize = 10.sp, color = Color(0xFFD97706))
                    }
                }

                if (preview.isRestorable) {
                    SmartFadeDivider()
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = restoreMode == RestoreMode.COMPLETE,
                            onClick = { restoreMode = RestoreMode.COMPLETE },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CtecsTheme.colors.secondarySurface,
                                selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                selectedLabelColor = accentColor
                            ),
                            label = { Text("Complete", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = restoreMode == RestoreMode.SELECTIVE,
                            onClick = { restoreMode = RestoreMode.SELECTIVE },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CtecsTheme.colors.secondarySurface,
                                selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                selectedLabelColor = accentColor
                            ),
                            label = { Text("Selective", fontSize = 11.sp) }
                        )
                    }

                    if (restoreMode == RestoreMode.SELECTIVE) {
                        BackupCategory.entries.forEach { cat ->
                            if (cat in preview.availableCategories) {
                                val checked = cat in selectedCategories
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedCategories = if (checked) selectedCategories - cat else selectedCategories + cat
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            selectedCategories = if (isChecked) selectedCategories + cat else selectedCategories - cat
                                        }
                                    )
                                    Text(cat.displayName, fontSize = 12.sp, color = dialogColors.textColor)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (preview.isRestorable) {
                Button(
                    onClick = { onConfirmRestore(restoreMode, selectedCategories) },
                    enabled = restoreMode == RestoreMode.COMPLETE || selectedCategories.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = accentContentColor),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("confirm_backup_restore_button")
                ) {
                    Text("Restore", fontSize = 12.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (preview.isRestorable) "Cancel" else "Close", fontSize = 12.sp, color = dialogColors.textSecondaryColor)
            }
        }
    )
}

@Composable
private fun BackupRestoreSummaryDialog(
    report: BackupRestoreReport,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    val dialogColors = rememberDialogColors()
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = if (report.success) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (report.success) Color(0xFF10B981) else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (report.success) "Restore Complete" else "Restore Failed",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = dialogColors.titleColor
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (report.success) {
                    Text("Restored: ${report.restoredSettingsCount} settings", fontSize = 12.sp, color = dialogColors.textColor)
                    if (report.restoredCalibrationProfilesCount > 0 || report.restoredControlPointsCount > 0) {
                        Text(
                            "Calibration: ${report.restoredCalibrationProfilesCount} profile(s), ${report.restoredControlPointsCount} point(s)",
                            fontSize = 11.sp,
                            color = accentColor
                        )
                    }
                    if (report.adaptedSettings.isNotEmpty()) {
                        report.adaptedSettings.forEach { Text("• $it", fontSize = 10.sp, color = dialogColors.textSecondaryColor) }
                    }
                } else {
                    Text(report.errorMessage ?: "Restore error.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("OK", fontSize = 12.sp)
            }
        }
    )
}

@Composable
private fun ValidationStatusBadge(status: BackupValidationStatus) {
    val (bg, fg) = when (status) {
        BackupValidationStatus.VALID -> Color(0xFF10B981).copy(alpha = 0.14f) to Color(0xFF059669)
        BackupValidationStatus.VALID_WITH_WARNINGS -> Color(0xFFF59E0B).copy(alpha = 0.14f) to Color(0xFFD97706)
        else -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f) to MaterialTheme.colorScheme.error
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg
    ) {
        Text(
            text = status.label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatBackupDate(epochMs: Long): String {
    if (epochMs <= 0L) return "Unknown"
    return SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    return String.format(Locale.US, "%.2f MB", kb / 1024.0)
}
