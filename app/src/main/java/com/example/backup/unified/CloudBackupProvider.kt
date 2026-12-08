package com.example.backup.unified

import java.io.File

/**
 * Thrown when a cloud provider's OAuth token has expired or been revoked by the user,
 * signalling the UI to prompt safe re-authorization without losing local data.
 */
class CloudAuthExpiredException(
    val providerType: CloudProviderType,
    message: String = "${providerType.displayName} authorization expired or revoked. Please reconnect."
) : Exception(message)

/**
 * Thrown when remote cloud storage has insufficient available quota for the backup upload.
 */
class CloudQuotaExceededException(
    val providerType: CloudProviderType,
    message: String = "Insufficient storage space on ${providerType.displayName}."
) : Exception(message)

data class CloudUploadResult(
    val success: Boolean,
    val remoteIdOrPath: String = "",
    val snapshotId: String = "",
    val uploadedBytes: Long = 0L,
    val skippedAsUnchanged: Boolean = false,
    val verifiedSha256: String = "",
    val prunedRemoteCount: Int = 0,
    val errorMessage: String? = null
)

data class OAuthAuthorizationRequest(
    val providerType: CloudProviderType,
    val authorizationUrl: String,
    val state: String,
    val redirectUri: String
)

/**
 * Pluggable Cloud Backup Provider contract.
 *
 * Implementations (Google Drive, Microsoft OneDrive, Dropbox, WebDAV, or custom future providers)
 * store verified CTECS backup archives in the dedicated `CTECS Backups/` folder, support resumable
 * chunked uploads, incremental duplicate skipping, SHA-256 verification, and independent cloud retention.
 */
interface CloudBackupProvider {
    val providerType: CloudProviderType
    val cloudFolderName: String
        get() = "CTECS Backups"

    /** True if required OAuth Client ID or endpoint configuration is available. */
    fun isConfigured(): Boolean

    /** True if the user currently has a linked session in encrypted app-private storage. */
    fun isConnected(): Boolean

    /** Non-secret connected account metadata for display in Settings. */
    fun getAccountInfo(): CloudAccountInfo?

    /** Returns live connection, quota, and sync summary for Settings UI. */
    suspend fun getStatus(): CloudProviderStatus

    /** Queries remote storage quota if connected and supported by provider. */
    suspend fun getStorageQuota(): CloudStorageQuota?

    /** Safely clears local encrypted tokens and disconnects this provider without deleting remote backups. */
    suspend fun disconnect()

    /**
     * Uploads a verified local snapshot into `CTECS Backups/`, supporting:
     * - Incremental skip when an identical SHA-256 archive already exists remotely
     * - Chunked resumable upload with persisted resume state
     * - SHA-256 verification before marking upload complete
     */
    suspend fun uploadSnapshot(
        snapshotDir: File,
        manifest: UnifiedBackupManifest,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): CloudUploadResult

    /** Lists verified CTECS backup snapshots available in `CTECS Backups/`, newest-first. */
    suspend fun listRemoteSnapshots(): List<BackupSnapshotSummary>

    /** Downloads and verifies a remote cloud snapshot into [destinationDir]. */
    suspend fun downloadSnapshot(
        snapshotSummary: BackupSnapshotSummary,
        destinationDir: File,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): File

    /** Deletes a single remote snapshot by remote ID or path. */
    suspend fun deleteRemoteSnapshot(remoteIdOrPath: String): Boolean

    /**
     * Independent Cloud Backup Retention:
     * Runs ONLY AFTER verifying newer remote backups exist; keeps the latest [keepCount]
     * verified remote snapshots and removes older ones. Never touches local backups.
     */
    suspend fun enforceCloudRetention(
        keepCount: Int,
        autoCleanupEnabled: Boolean
    ): Int
}
