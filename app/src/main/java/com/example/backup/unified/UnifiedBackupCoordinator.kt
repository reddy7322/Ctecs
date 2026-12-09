package com.example.backup.unified

import android.content.Context
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Local-only facade coordinating scheduled & manual local backups (including SAF folders),
 * local retention policies, and complete/selective local restores.
 */
class UnifiedBackupCoordinator(
    private val context: Context,
    val database: AppDatabase,
    val preferencesManager: PreferencesManager,
    val projectRepository: CentralizedProjectRepository,
    val configStore: BackupConfigStore = BackupConfigStore(context),
    val localStorage: LocalBackupStorageAdapter = LocalBackupStorageAdapter(context),
    val engine: UnifiedBackupRestoreEngine = UnifiedBackupRestoreEngine(
        context = context,
        database = database,
        preferencesManager = preferencesManager,
        projectRepository = projectRepository,
        localStorage = localStorage,
        configStore = configStore
    )
) {

    init {
        LegacyCloudCredentialCleaner.purgeLegacyCloudCredentials(context)
    }

    /**
     * Executes a full or incremental local backup to device storage (plus SAF folder if configured),
     * preserving existing local backups and honoring local retention policy.
     */
    suspend fun runBackupNow(
        forceFullSnapshot: Boolean = false,
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedBackupResult = withContext(Dispatchers.IO) {
        engine.createLocalBackup(
            forceFullSnapshot = forceFullSnapshot,
            encryptionPassword = encryptionPassword,
            onProgress = onProgress
        )
    }

    /**
     * Lists all available snapshots from Local storage (plus SAF folder if configured).
     */
    suspend fun listAllSnapshots(): List<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        val result = mutableListOf<BackupSnapshotSummary>()
        result += localStorage.listLocalSnapshots(includeAllRecoveryRoots = true)

        val safUri = configStore.getConfig().localFolderUri
        if (!safUri.isNullOrBlank()) {
            val existingIds = result.map { it.snapshotId }.toSet()
            localStorage.discoverSnapshotsFromSafFolder(safUri)
                .filter { it.snapshotId !in existingIds }
                .forEach { result += it }
        }
        result.sortedByDescending { it.completedAtEpochMs }
    }

    /**
     * Restores a local snapshot (complete or selective by project IDs).
     */
    suspend fun restoreSnapshot(
        summary: BackupSnapshotSummary,
        selection: UnifiedRestoreSelection = UnifiedRestoreSelection(restoreAll = true),
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedRestoreReport = withContext(Dispatchers.IO) {
        engine.restoreFromSnapshotDirectory(
            snapshotDir = File(summary.locationPathOrId),
            selection = selection,
            encryptionPassword = encryptionPassword,
            onProgress = onProgress
        )
    }

    suspend fun deleteSnapshot(summary: BackupSnapshotSummary): Boolean = withContext(Dispatchers.IO) {
        localStorage.deleteLocalSnapshot(summary.snapshotId)
    }
}
