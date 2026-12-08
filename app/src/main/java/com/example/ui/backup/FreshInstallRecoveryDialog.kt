package com.example.ui.backup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import com.example.backup.unified.BackupSnapshotSource
import com.example.backup.unified.BackupSnapshotSummary
import com.example.backup.unified.CloudProviderType
import com.example.backup.unified.FreshInstallRecoveryOffer
import com.example.backup.unified.UnifiedBackupProgress
import com.example.backup.unified.UnifiedRestoreSelection
import com.example.ui.theme.CtecsTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatic Uninstall/Reinstall Recovery Dialog shown on first launch after a fresh install
 * when verified CTECS backups are detected in shared local storage (`Documents/CTECS/Backup/`)
 * or an authorized cloud provider (`CTECS Backups/`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FreshInstallRecoveryDialog(
    offer: FreshInstallRecoveryOffer,
    progress: UnifiedBackupProgress,
    onRestore: (BackupSnapshotSummary, UnifiedRestoreSelection, String?) -> Unit,
    onStartFresh: () -> Unit,
    onConnectCloudProvider: ((CloudProviderType) -> Unit)? = null
) {
    val c = CtecsTheme.colors
    var selectedSnapshot by remember(offer) {
        mutableStateOf(offer.latestRecommended ?: offer.detectedSnapshots.firstOrNull())
    }
    var showSelectorMode by remember { mutableStateOf(false) }
    var restoreAllMode by remember { mutableStateOf(true) }
    var selectedProjectIds by remember(selectedSnapshot) {
        mutableStateOf(selectedSnapshot?.projects?.map { it.projectId }?.toSet().orEmpty())
    }
    var password by remember { mutableStateOf("") }

    val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = { if (!progress.isRunning) onStartFresh() },
        containerColor = c.surface,
        titleContentColor = c.textPrimary,
        textContentColor = c.textSecondary,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.testTag("fresh_install_recovery_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Restore,
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(24.dp)
                )
                Column {
                    Text(
                        text = "CTECS Backup Found",
                        color = c.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Restore your projects, KMZ alignments, chainages & Gallery",
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (progress.isRunning) {
                    Text(
                        text = progress.phase.ifBlank { "Restoring Backup..." },
                        color = c.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = progress.detail,
                        color = c.textSecondary,
                        fontSize = 12.sp
                    )
                    LinearProgressIndicator(
                        progress = { progress.progressFraction.coerceIn(0.05f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = c.accent,
                        trackColor = c.secondarySurface
                    )
                } else {
                    Text(
                        text = "We detected ${offer.detectedSnapshots.size} verified CTECS backup(s) saved before reinstall. Choose Restore All for instant recovery or select a specific backup.",
                        color = c.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    val snapshotsToDisplay = if (showSelectorMode) {
                        offer.detectedSnapshots
                    } else {
                        listOfNotNull(selectedSnapshot)
                    }

                    snapshotsToDisplay.forEach { snap ->
                        val isChosen = selectedSnapshot?.snapshotId == snap.snapshotId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isChosen) c.accent.copy(alpha = 0.12f) else c.secondarySurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedSnapshot = snap
                                    selectedProjectIds = snap.projects.map { it.projectId }.toSet()
                                }
                                .testTag("recovery_snapshot_${snap.snapshotId}")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (showSelectorMode) {
                                    RadioButton(
                                        selected = isChosen,
                                        onClick = {
                                            selectedSnapshot = snap
                                            selectedProjectIds = snap.projects.map { it.projectId }.toSet()
                                        }
                                    )
                                }
                                Icon(
                                    imageVector = if (snap.source == BackupSnapshotSource.CLOUD) Icons.Default.CloudDone else Icons.Default.FolderCopy,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = dateFormatter.format(Date(snap.completedAtEpochMs)),
                                            color = c.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (snap.encrypted) {
                                            Icon(Icons.Default.Lock, contentDescription = "Encrypted", tint = c.warning, modifier = Modifier.size(13.dp))
                                        } else {
                                            Icon(Icons.Default.VerifiedUser, contentDescription = "Verified", tint = c.success, modifier = Modifier.size(13.dp))
                                        }
                                    }
                                    Text(
                                        text = "${snap.projectCount} project(s) • ${snap.galleryCount} media • v${snap.appVersionName} (${snap.updateChannel.uppercase(Locale.US)})",
                                        color = c.textSecondary,
                                        fontSize = 11.sp
                                    )
                                    Text(
                                        text = if (snap.source == BackupSnapshotSource.CLOUD) {
                                            val pName = snap.providerType?.displayName ?: "Remote"
                                            val owner = snap.ownerAccountLabel
                                            if (!owner.isNullOrBlank()) {
                                                "Personal Cloud ($pName • $owner)"
                                            } else {
                                                "Personal Cloud ($pName • CTECS Backups)"
                                            }
                                        } else {
                                            "Local Storage (Documents/CTECS/Backup)"
                                        },
                                        color = c.textMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }

                    // Toggle between quick latest recovery and Select Backup / Projects
                    if (offer.detectedSnapshots.size > 1 || (selectedSnapshot?.projects?.isNotEmpty() == true)) {
                        TextButton(
                            onClick = { showSelectorMode = !showSelectorMode },
                            modifier = Modifier.testTag("recovery_select_backup_toggle")
                        ) {
                            Text(
                                text = if (showSelectorMode) "Use Recommended Latest Backup" else "Select Backup or Specific Projects",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (showSelectorMode && selectedSnapshot != null && selectedSnapshot!!.projects.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { restoreAllMode = !restoreAllMode }
                        ) {
                            Checkbox(checked = restoreAllMode, onCheckedChange = { restoreAllMode = it })
                            Text("Restore Complete App Data (All Projects & Settings)", color = c.textPrimary, fontSize = 12.sp)
                        }
                        if (!restoreAllMode) {
                            selectedSnapshot!!.projects.forEach { proj ->
                                val checked = proj.projectId in selectedProjectIds
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp)
                                        .clickable {
                                            selectedProjectIds = if (checked) {
                                                selectedProjectIds - proj.projectId
                                            } else {
                                                selectedProjectIds + proj.projectId
                                            }
                                        }
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isNow ->
                                            selectedProjectIds = if (isNow) selectedProjectIds + proj.projectId else selectedProjectIds - proj.projectId
                                        }
                                    )
                                    Column {
                                        Text(proj.projectName, color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            "${proj.originalKmzCount} KMZ • ${proj.calibrationPointCount} calibrations • ${proj.galleryPhotoCount + proj.galleryVideoCount} media",
                                            color = c.textMuted,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (selectedSnapshot?.encrypted == true) {
                        Spacer(Modifier.height(4.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Backup Encryption Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("recovery_password_input")
                        )
                    }

                    if (onConnectCloudProvider != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.secondarySurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("recovery_cloud_reconnect_section")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Reconnect Your Personal Cloud Account",
                                    color = c.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Sign in to your own Google Drive, OneDrive, or Dropbox to check your personal \"CTECS Backups\" folder.",
                                    color = c.textMuted,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf(
                                        CloudProviderType.GOOGLE_DRIVE,
                                        CloudProviderType.ONEDRIVE,
                                        CloudProviderType.DROPBOX
                                    ).forEach { provider ->
                                        FilterChip(
                                            selected = false,
                                            onClick = { onConnectCloudProvider(provider) },
                                            label = { Text(provider.displayName, fontSize = 10.sp) },
                                            modifier = Modifier.testTag("recovery_connect_${provider.key}")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!progress.isRunning) {
                val chosen = selectedSnapshot
                Button(
                    onClick = {
                        if (chosen != null) {
                            val selection = if (restoreAllMode) {
                                UnifiedRestoreSelection(restoreAll = true)
                            } else {
                                UnifiedRestoreSelection(
                                    restoreAll = false,
                                    selectedProjectIds = selectedProjectIds
                                )
                            }
                            onRestore(chosen, selection, password.takeIf { it.isNotBlank() })
                        }
                    },
                    enabled = chosen != null && (!chosen.encrypted || password.length >= 6) && (restoreAllMode || selectedProjectIds.isNotEmpty()),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = androidx.compose.ui.graphics.Color.White),
                    modifier = Modifier.testTag("recovery_restore_all_button")
                ) {
                    Text(if (restoreAllMode) "Restore All" else "Restore Selected", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            if (!progress.isRunning) {
                OutlinedButton(
                    onClick = onStartFresh,
                    modifier = Modifier.testTag("recovery_start_fresh_button")
                ) {
                    Text("Start Fresh", color = c.textSecondary)
                }
            }
        }
    )
}
