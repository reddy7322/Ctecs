package com.example.backup.unified

import android.content.Context
import com.example.update.AppReleaseChannel
import com.example.update.AppUpdateManager
import com.example.update.WhatsNewManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Automatic Uninstall/Reinstall Local Recovery Manager for CTECS.
 *
 * Platform behavior note:
 * Android removes app-private data upon uninstall; this manager automatically detects local backups
 * previously stored in shared device storage (`Documents/CTECS/Backup/`) on fresh launch and guides
 * seamless restoration.
 */
class FreshInstallRecoveryManager(
    private val context: Context,
    private val coordinator: UnifiedBackupCoordinator
) {

    /**
     * Checks whether this launch is a fresh installation with empty local app data and
     * scans local shared storage for valid recoverable CTECS backups.
     */
    suspend fun checkForFreshInstallRecovery(
        forceScanEvenIfNotEmpty: Boolean = false
    ): FreshInstallRecoveryOffer? = withContext(Dispatchers.IO) {
        if (!forceScanEvenIfNotEmpty && coordinator.configStore.isFreshInstallRecoveryDismissed()) {
            return@withContext null
        }

        if (!forceScanEvenIfNotEmpty) {
            val existingProjects = coordinator.projectRepository.snapshotAll()
            val existingRoutes = coordinator.database.routeDao().getAllRoutes().first()
            val existingPhotos = coordinator.database.photoRecordDao().getAllPhotosList()
            val existingSurveys = coordinator.database.surveyDao().getAllSessions().first()
            val hasExistingData = existingProjects.isNotEmpty() ||
                existingRoutes.isNotEmpty() ||
                existingPhotos.isNotEmpty() ||
                existingSurveys.isNotEmpty()
            if (hasExistingData) {
                return@withContext null
            }
        }

        val discovered = coordinator.listAllSnapshots()
            .filter {
                it.integrityValid &&
                    (it.status == BackupSnapshotStatus.VERIFIED || it.status == BackupSnapshotStatus.ENCRYPTED_LOCKED)
            }
            .sortedByDescending { it.completedAtEpochMs }

        if (discovered.isEmpty()) {
            return@withContext null
        }

        FreshInstallRecoveryOffer(
            detectedSnapshots = discovered,
            latestRecommended = discovered.firstOrNull(),
            hasLocalBackups = discovered.isNotEmpty()
        )
    }

    /**
     * Restores from a selected backup in the recovery offer and synchronizes dynamic update
     * metadata (`changelog.json`) for the restored Stable/Beta channel without downgrading
     * a newer installed APK.
     */
    suspend fun restoreFromOffer(
        snapshot: BackupSnapshotSummary,
        selection: UnifiedRestoreSelection = UnifiedRestoreSelection(restoreAll = true),
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedRestoreReport = withContext(Dispatchers.IO) {
        val report = coordinator.restoreSnapshot(
            summary = snapshot,
            selection = selection,
            encryptionPassword = encryptionPassword,
            onProgress = onProgress
        )
        if (report.success) {
            coordinator.configStore.setFreshInstallRecoveryDismissed(true)
            // Refresh live dynamic changelog for the restored Stable/Beta preference without altering installed APK
            runCatching {
                val whatsNewManager = WhatsNewManager(context)
                val restoredChannel = when (report.restoredUpdateChannel?.lowercase()) {
                    "beta" -> AppReleaseChannel.BETA
                    "stable" -> AppReleaseChannel.STABLE
                    else -> AppReleaseChannel.current()
                }
                whatsNewManager.syncDynamicChangelog(
                    forceRefresh = true,
                    channel = restoredChannel
                )
            }
        }
        report
    }

    fun dismissAndStartFresh() {
        coordinator.configStore.setFreshInstallRecoveryDismissed(true)
        coordinator.configStore.appendLog(
            BackupOperationLogEntry(
                operation = "RECOVERY",
                success = true,
                summary = "User chose Start Fresh on first launch",
                details = "Existing backups remain safely available in Settings -> Backup & Restore."
            )
        )
    }
}
