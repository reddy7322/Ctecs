package com.example.backup.unified

import android.content.Context
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Unified facade coordinating local backups, pluggable cloud uploads/downloads,
 * independent local & cloud retention policies, and complete/selective restores.
 */
class UnifiedBackupCoordinator(
    private val context: Context,
    val database: AppDatabase,
    val preferencesManager: PreferencesManager,
    val projectRepository: CentralizedProjectRepository,
    val configStore: BackupConfigStore = BackupConfigStore(context),
    val localStorage: LocalBackupStorageAdapter = LocalBackupStorageAdapter(context),
    val tokenStore: SecureCloudTokenStore = SecureCloudTokenStore(context),
    val oauthManager: CloudOAuthPkceManager = CloudOAuthPkceManager(tokenStore),
    val cloudRegistry: CloudProviderRegistry = CloudProviderRegistry(context, tokenStore, oauthManager, configStore),
    val engine: UnifiedBackupRestoreEngine = UnifiedBackupRestoreEngine(
        context = context,
        database = database,
        preferencesManager = preferencesManager,
        projectRepository = projectRepository,
        localStorage = localStorage,
        configStore = configStore
    )
) {

    /**
     * Executes a full or incremental backup according to [BackupScheduleConfig.destination]
     * (`LOCAL`, `CLOUD`, or `BOTH`), strictly keeping local and cloud retention policies independent.
     */
    suspend fun runBackupNow(
        destinationOverride: BackupDestination? = null,
        cloudProviderOverride: CloudProviderType? = null,
        forceFullSnapshot: Boolean = false,
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedBackupResult = withContext(Dispatchers.IO) {
        val config = configStore.getConfig()
        val destination = destinationOverride ?: config.destination
        val providerType = cloudProviderOverride ?: config.selectedCloudProvider

        val needsLocal = destination == BackupDestination.LOCAL || destination == BackupDestination.BOTH
        val needsCloud = destination == BackupDestination.CLOUD || destination == BackupDestination.BOTH

        // Always build a verified local snapshot first (for CLOUD-only we clean up the temporary local copy after cloud upload succeeds)
        val localResult = engine.createLocalBackup(
            forceFullSnapshot = forceFullSnapshot,
            encryptionPassword = encryptionPassword,
            onProgress = onProgress
        )
        if (!localResult.success || localResult.localSnapshotPath.isNullOrBlank()) {
            return@withContext localResult
        }

        if (!needsCloud) {
            return@withContext localResult
        }

        val provider = cloudRegistry.getProvider(providerType)
        if (provider == null || !provider.isConnected()) {
            val errMsg = "${providerType.displayName} is not connected. Local backup was preserved safely."
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "BACKUP_CLOUD",
                    success = false,
                    summary = "Cloud backup skipped: provider not connected",
                    details = errMsg
                )
            )
            return@withContext if (needsLocal) {
                localResult.copy(
                    cloudUploaded = false,
                    errorMessage = errMsg
                )
            } else {
                UnifiedBackupResult(
                    success = false,
                    snapshotSummary = localResult.snapshotSummary,
                    localSnapshotPath = localResult.localSnapshotPath,
                    cloudUploaded = false,
                    errorMessage = errMsg
                )
            }
        }

        val snapshotDir = File(localResult.localSnapshotPath)
        val manifest = localStorage.readManifest(snapshotDir)
            ?: return@withContext localResult.copy(
                cloudUploaded = false,
                errorMessage = "Unable to read local snapshot manifest for cloud upload."
            )

        return@withContext try {
            onProgress(UnifiedBackupProgress(true, "Uploading to ${providerType.displayName}", "Syncing to CTECS Backups/...", 0.72f))
            val uploadRes = provider.uploadSnapshot(snapshotDir, manifest, localStorage, onProgress)
            if (!uploadRes.success) {
                throw IllegalStateException(uploadRes.errorMessage ?: "Cloud upload failed.")
            }

            // Independent Cloud Retention: runs ONLY AFTER verified cloud upload!
            val prunedCloud = provider.enforceCloudRetention(
                keepCount = config.cloudRetentionCount,
                autoCleanupEnabled = config.cloudAutoCleanupEnabled
            )
            if (prunedCloud > 0) {
                configStore.appendLog(
                    BackupOperationLogEntry(
                        operation = "RETENTION_CLOUD",
                        success = true,
                        summary = "Cloud retention kept latest ${config.cloudRetentionCount} backups on ${providerType.displayName}",
                        details = "Removed $prunedCloud older remote snapshot(s)."
                    )
                )
            }

            // If destination was strictly CLOUD-only, remove the temporary local snapshot copy (never touching previously saved local backups)
            if (!needsLocal) {
                localStorage.deleteLocalSnapshot(manifest.snapshotId)
            }

            val cloudMsg = if (uploadRes.skippedAsUnchanged) {
                "Cloud backup up to date on ${providerType.displayName} (unchanged archive skipped)"
            } else {
                "Uploaded verified backup to ${providerType.displayName}/CTECS Backups"
            }
            configStore.recordStatusMessage(cloudMsg)
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "BACKUP_CLOUD",
                    success = true,
                    summary = cloudMsg,
                    details = "Snapshot ${manifest.snapshotId} | Pruned $prunedCloud old remote snapshot(s)",
                    sizeBytes = uploadRes.uploadedBytes
                )
            )
            onProgress(UnifiedBackupProgress(false, "Backup Complete", cloudMsg, 1f))

            localResult.copy(
                success = true,
                cloudUploaded = true,
                cloudPrunedCount = prunedCloud,
                errorMessage = null
            )
        } catch (e: Throwable) {
            val err = e.message ?: "Cloud upload to ${providerType.displayName} failed."
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "BACKUP_CLOUD",
                    success = false,
                    summary = "${providerType.displayName} upload failed",
                    details = err
                )
            )
            onProgress(UnifiedBackupProgress(false, "Cloud Upload Failed", err, 0f))
            localResult.copy(
                success = needsLocal, // Local backup still succeeded if BOTH was selected!
                cloudUploaded = false,
                errorMessage = if (needsLocal) "Local backup saved, but cloud upload failed: $err" else err
            )
        }
    }

    /**
     * Lists all available snapshots from Local storage (plus SAF if configured) and connected Cloud providers.
     */
    suspend fun listAllSnapshots(includeCloud: Boolean = true): List<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        val result = mutableListOf<BackupSnapshotSummary>()
        result += localStorage.listLocalSnapshots(includeAllRecoveryRoots = true)

        val safUri = configStore.getConfig().localFolderUri
        if (!safUri.isNullOrBlank()) {
            val existingIds = result.map { it.snapshotId }.toSet()
            localStorage.discoverSnapshotsFromSafFolder(safUri)
                .filter { it.snapshotId !in existingIds }
                .forEach { result += it }
        }

        if (includeCloud) {
            cloudRegistry.getConnectedProviders().forEach { provider ->
                runCatching {
                    result += provider.listRemoteSnapshots()
                }
            }
        }
        result.sortedByDescending { it.completedAtEpochMs }
    }

    /**
     * Restores a local or cloud snapshot (complete or selective by project IDs).
     */
    suspend fun restoreSnapshot(
        summary: BackupSnapshotSummary,
        selection: UnifiedRestoreSelection = UnifiedRestoreSelection(restoreAll = true),
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedRestoreReport = withContext(Dispatchers.IO) {
        if (summary.source == BackupSnapshotSource.LOCAL) {
            return@withContext engine.restoreFromSnapshotDirectory(
                snapshotDir = File(summary.locationPathOrId),
                selection = selection,
                encryptionPassword = encryptionPassword,
                onProgress = onProgress
            )
        }

        val providerType = summary.providerType
            ?: return@withContext UnifiedRestoreReport(
                success = false,
                snapshotId = summary.snapshotId,
                errorMessage = "Cloud provider metadata missing for snapshot."
            )
        val provider = cloudRegistry.getProvider(providerType)
            ?: return@withContext UnifiedRestoreReport(
                success = false,
                snapshotId = summary.snapshotId,
                errorMessage = "${providerType.displayName} provider is not registered."
            )

        val downloadDir = File(context.cacheDir, "cloud_restore_${BackupSecurityUtils.sanitizeFolderSegment(summary.snapshotId)}")
        return@withContext try {
            val unpackedDir = provider.downloadSnapshot(summary, downloadDir, localStorage, onProgress)
            engine.restoreFromSnapshotDirectory(
                snapshotDir = unpackedDir,
                selection = selection,
                encryptionPassword = encryptionPassword,
                onProgress = onProgress
            )
        } catch (e: Throwable) {
            UnifiedRestoreReport(
                success = false,
                snapshotId = summary.snapshotId,
                errorMessage = "Cloud restore failed: ${e.message ?: "unable to download backup"}"
            )
        } finally {
            downloadDir.deleteRecursively()
        }
    }

    suspend fun deleteSnapshot(summary: BackupSnapshotSummary): Boolean = withContext(Dispatchers.IO) {
        if (summary.source == BackupSnapshotSource.LOCAL) {
            localStorage.deleteLocalSnapshot(summary.snapshotId)
        } else {
            val provider = summary.providerType?.let { cloudRegistry.getProvider(it) } ?: return@withContext false
            runCatching { provider.deleteRemoteSnapshot(summary.locationPathOrId) }.getOrDefault(false)
        }
    }

    suspend fun getAllCloudProviderStatuses(): List<CloudProviderStatus> = withContext(Dispatchers.IO) {
        cloudRegistry.getAllProviders().map { provider ->
            runCatching { provider.getStatus() }.getOrElse {
                CloudProviderStatus(
                    providerType = provider.providerType,
                    isConnected = provider.isConnected(),
                    isConfigured = provider.isConfigured(),
                    accountInfo = provider.getAccountInfo(),
                    statusMessage = "Status unavailable"
                )
            }
        }
    }
}
