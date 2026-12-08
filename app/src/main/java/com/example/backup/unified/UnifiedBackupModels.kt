package com.example.backup.unified

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/**
 * Scheduled automatic backup intervals supported by CTECS WorkManager engine.
 */
enum class BackupScheduleFrequency(
    val key: String,
    val label: String,
    val defaultIntervalHours: Long
) {
    EVERY_6_HOURS("every_6_hours", "Every 6 Hours", 6L),
    EVERY_12_HOURS("every_12_hours", "Every 12 Hours", 12L),
    DAILY("daily", "Daily", 24L),
    EVERY_2_DAYS("every_2_days", "Every 2 Days", 48L),
    WEEKLY("weekly", "Weekly", 168L),
    MONTHLY("monthly", "Monthly", 720L),
    CUSTOM("custom", "Custom Schedule", 24L);

    companion object {
        fun fromKey(raw: String?): BackupScheduleFrequency {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == clean } ?: DAILY
        }
    }
}

enum class BackupDestination(val key: String, val label: String) {
    LOCAL("local", "Local"),
    CLOUD("cloud", "Cloud"),
    BOTH("both", "Both (Local + Cloud)");

    companion object {
        fun fromKey(raw: String?): BackupDestination {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == clean } ?: LOCAL
        }
    }
}

enum class CloudProviderType(
    val key: String,
    val displayName: String,
    val subtitle: String,
    val supportsOAuth: Boolean
) {
    GOOGLE_DRIVE(
        key = "google_drive",
        displayName = "Google Drive",
        subtitle = "Your personal Google Drive (OAuth 2.0 • CTECS Backups)",
        supportsOAuth = true
    ),
    ONEDRIVE(
        key = "onedrive",
        displayName = "Microsoft OneDrive",
        subtitle = "Your personal OneDrive (OAuth 2.0 • CTECS Backups)",
        supportsOAuth = true
    ),
    DROPBOX(
        key = "dropbox",
        displayName = "Dropbox",
        subtitle = "Your personal Dropbox (OAuth 2.0 PKCE • CTECS Backups)",
        supportsOAuth = true
    ),
    WEBDAV(
        key = "webdav",
        displayName = "WebDAV Server",
        subtitle = "Your private Nextcloud, ownCloud, Synology or HTTPS WebDAV",
        supportsOAuth = false
    ),
    CUSTOM(
        key = "custom",
        displayName = "Custom Cloud Provider",
        subtitle = "Extensible personal or private cloud endpoint",
        supportsOAuth = false
    );

    companion object {
        fun fromKey(raw: String?): CloudProviderType {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == clean } ?: GOOGLE_DRIVE
        }
    }
}

enum class BackupSnapshotSource(val key: String, val label: String) {
    LOCAL("local", "Local"),
    CLOUD("cloud", "Cloud");

    companion object {
        fun fromKey(raw: String?): BackupSnapshotSource =
            if (raw.equals("cloud", ignoreCase = true)) CLOUD else LOCAL
    }
}

enum class BackupSnapshotType(val key: String, val label: String) {
    FULL("full", "Full Snapshot"),
    INCREMENTAL("incremental", "Incremental");

    companion object {
        fun fromKey(raw: String?): BackupSnapshotType =
            if (raw.equals("incremental", ignoreCase = true)) INCREMENTAL else FULL
    }
}

enum class BackupSnapshotStatus(val key: String, val label: String) {
    STAGING("staging", "In Progress"),
    VERIFIED("verified", "Verified"),
    ENCRYPTED_LOCKED("encrypted_locked", "Encrypted"),
    CORRUPTED("corrupted", "Corrupted"),
    FAILED("failed", "Failed");

    companion object {
        fun fromKey(raw: String?): BackupSnapshotStatus {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == clean } ?: CORRUPTED
        }
    }
}

/**
 * Complete user configuration for CTECS Automatic Backup, Scheduling, Retention,
 * Local Storage, Cloud Destination, and Encryption preference.
 * Strictly contains NO passwords or OAuth secrets.
 */
data class BackupScheduleConfig(
    val autoBackupEnabled: Boolean = false,
    val frequency: BackupScheduleFrequency = BackupScheduleFrequency.DAILY,
    val customIntervalHours: Long = 24L,
    val preferredHour: Int = 2,
    val preferredMinute: Int = 0,
    val weeklyDays: Set<Int> = setOf(Calendar.SUNDAY),
    val requireCharging: Boolean = false,
    val wifiOnly: Boolean = true,
    val allowMobileData: Boolean = false,
    val requireDeviceIdle: Boolean = false,
    val autoRetryOnFailure: Boolean = true,
    val notifyOnSuccess: Boolean = true,
    val notifyOnFailure: Boolean = true,
    val destination: BackupDestination = BackupDestination.LOCAL,
    val localFolderUri: String? = null,
    val localFolderDisplayPath: String = "Documents/CTECS/Backup",
    val localAutoCleanupEnabled: Boolean = true,
    val localRetentionCount: Int = DEFAULT_LOCAL_RETENTION_COUNT,
    val cloudAutoCleanupEnabled: Boolean = true,
    val cloudRetentionCount: Int = DEFAULT_CLOUD_RETENTION_COUNT,
    val selectedCloudProvider: CloudProviderType = CloudProviderType.GOOGLE_DRIVE,
    val encryptionEnabled: Boolean = false,
    val fullSnapshotEveryN: Int = 5,
    val preferredUpdateChannel: String = "stable"
) {
    fun effectiveIntervalHours(): Long = when (frequency) {
        BackupScheduleFrequency.CUSTOM -> customIntervalHours.coerceIn(1L, 720L)
        else -> frequency.defaultIntervalHours
    }

    fun formattedPreferredTime(): String =
        String.format("%02d:%02d", preferredHour.coerceIn(0, 23), preferredMinute.coerceIn(0, 59))

    fun toJson(): JSONObject = JSONObject().apply {
        put("autoBackupEnabled", autoBackupEnabled)
        put("frequency", frequency.key)
        put("customIntervalHours", customIntervalHours)
        put("preferredHour", preferredHour)
        put("preferredMinute", preferredMinute)
        put("weeklyDays", JSONArray(weeklyDays.sorted()))
        put("requireCharging", requireCharging)
        put("wifiOnly", wifiOnly)
        put("allowMobileData", allowMobileData)
        put("requireDeviceIdle", requireDeviceIdle)
        put("autoRetryOnFailure", autoRetryOnFailure)
        put("notifyOnSuccess", notifyOnSuccess)
        put("notifyOnFailure", notifyOnFailure)
        put("destination", destination.key)
        put("localFolderUri", localFolderUri ?: "")
        put("localFolderDisplayPath", localFolderDisplayPath)
        put("localAutoCleanupEnabled", localAutoCleanupEnabled)
        put("localRetentionCount", localRetentionCount)
        put("cloudAutoCleanupEnabled", cloudAutoCleanupEnabled)
        put("cloudRetentionCount", cloudRetentionCount)
        put("selectedCloudProvider", selectedCloudProvider.key)
        put("encryptionEnabled", encryptionEnabled)
        put("fullSnapshotEveryN", fullSnapshotEveryN)
        put("preferredUpdateChannel", preferredUpdateChannel)
    }

    companion object {
        const val DEFAULT_LOCAL_RETENTION_COUNT = 3
        const val DEFAULT_CLOUD_RETENTION_COUNT = 5

        fun fromJson(obj: JSONObject?): BackupScheduleConfig {
            if (obj == null) return BackupScheduleConfig()
            val daysArr = obj.optJSONArray("weeklyDays")
            val parsedDays = mutableSetOf<Int>()
            if (daysArr != null) {
                for (i in 0 until daysArr.length()) {
                    val d = daysArr.optInt(i, -1)
                    if (d in Calendar.SUNDAY..Calendar.SATURDAY) parsedDays += d
                }
            }
            return BackupScheduleConfig(
                autoBackupEnabled = obj.optBoolean("autoBackupEnabled", false),
                frequency = BackupScheduleFrequency.fromKey(obj.optString("frequency", "daily")),
                customIntervalHours = obj.optLong("customIntervalHours", 24L).coerceIn(1L, 720L),
                preferredHour = obj.optInt("preferredHour", 2).coerceIn(0, 23),
                preferredMinute = obj.optInt("preferredMinute", 0).coerceIn(0, 59),
                weeklyDays = if (parsedDays.isEmpty()) setOf(Calendar.SUNDAY) else parsedDays,
                requireCharging = obj.optBoolean("requireCharging", false),
                wifiOnly = obj.optBoolean("wifiOnly", true),
                allowMobileData = obj.optBoolean("allowMobileData", false),
                requireDeviceIdle = obj.optBoolean("requireDeviceIdle", false),
                autoRetryOnFailure = obj.optBoolean("autoRetryOnFailure", true),
                notifyOnSuccess = obj.optBoolean("notifyOnSuccess", true),
                notifyOnFailure = obj.optBoolean("notifyOnFailure", true),
                destination = BackupDestination.fromKey(obj.optString("destination", "local")),
                localFolderUri = obj.optString("localFolderUri", "").ifBlank { null },
                localFolderDisplayPath = obj.optString("localFolderDisplayPath", "Documents/CTECS/Backup")
                    .ifBlank { "Documents/CTECS/Backup" },
                localAutoCleanupEnabled = obj.optBoolean("localAutoCleanupEnabled", true),
                localRetentionCount = obj.optInt("localRetentionCount", DEFAULT_LOCAL_RETENTION_COUNT).coerceIn(1, 20),
                cloudAutoCleanupEnabled = obj.optBoolean("cloudAutoCleanupEnabled", true),
                cloudRetentionCount = obj.optInt("cloudRetentionCount", DEFAULT_CLOUD_RETENTION_COUNT).coerceIn(1, 50),
                selectedCloudProvider = CloudProviderType.fromKey(obj.optString("selectedCloudProvider", "google_drive")),
                encryptionEnabled = obj.optBoolean("encryptionEnabled", false),
                fullSnapshotEveryN = obj.optInt("fullSnapshotEveryN", 5).coerceIn(1, 30),
                preferredUpdateChannel = obj.optString("preferredUpdateChannel", "stable").ifBlank { "stable" }
            )
        }
    }
}

data class BackupFileEntry(
    val relativePath: String,
    val sha256: String,
    val sizeBytes: Long,
    val mimeType: String = "application/octet-stream",
    val projectId: String? = null,
    val incrementalRefSnapshotId: String? = null,
    val encrypted: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("relativePath", relativePath)
        put("sha256", sha256)
        put("sizeBytes", sizeBytes)
        put("mimeType", mimeType)
        if (!projectId.isNullOrBlank()) put("projectId", projectId)
        if (!incrementalRefSnapshotId.isNullOrBlank()) put("incrementalRefSnapshotId", incrementalRefSnapshotId)
        put("encrypted", encrypted)
    }

    companion object {
        fun fromJson(obj: JSONObject): BackupFileEntry = BackupFileEntry(
            relativePath = obj.optString("relativePath", ""),
            sha256 = obj.optString("sha256", ""),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            mimeType = obj.optString("mimeType", "application/octet-stream"),
            projectId = obj.optString("projectId", "").ifBlank { null },
            incrementalRefSnapshotId = obj.optString("incrementalRefSnapshotId", "").ifBlank { null },
            encrypted = obj.optBoolean("encrypted", false)
        )
    }
}

data class BackupProjectIndexEntry(
    val projectId: String,
    val projectFolderName: String,
    val projectName: String,
    val projectCode: String = "",
    val isActive: Boolean = false,
    val primaryRouteId: String? = null,
    val selectedAlignmentId: String? = null,
    val associatedRouteIds: List<String> = emptyList(),
    val originalKmzCount: Int = 0,
    val originalChainageCount: Int = 0,
    val correctedChainageCount: Int = 0,
    val calibrationPointCount: Int = 0,
    val galleryPhotoCount: Int = 0,
    val galleryVideoCount: Int = 0,
    val surveySessionCount: Int = 0,
    val dprReportCount: Int = 0,
    val activityCount: Int = 0,
    val qcRecordCount: Int = 0,
    val attachmentCount: Int = 0,
    val projectIntegrityHash: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("projectId", projectId)
        put("projectFolderName", projectFolderName)
        put("projectName", projectName)
        put("projectCode", projectCode)
        put("isActive", isActive)
        put("primaryRouteId", primaryRouteId ?: "")
        put("selectedAlignmentId", selectedAlignmentId ?: "")
        put("associatedRouteIds", JSONArray(associatedRouteIds))
        put("originalKmzCount", originalKmzCount)
        put("originalChainageCount", originalChainageCount)
        put("correctedChainageCount", correctedChainageCount)
        put("calibrationPointCount", calibrationPointCount)
        put("galleryPhotoCount", galleryPhotoCount)
        put("galleryVideoCount", galleryVideoCount)
        put("surveySessionCount", surveySessionCount)
        put("dprReportCount", dprReportCount)
        put("activityCount", activityCount)
        put("qcRecordCount", qcRecordCount)
        put("attachmentCount", attachmentCount)
        put("projectIntegrityHash", projectIntegrityHash)
    }

    companion object {
        fun fromJson(obj: JSONObject): BackupProjectIndexEntry {
            val routeArr = obj.optJSONArray("associatedRouteIds")
            val routeIds = buildList {
                if (routeArr != null) {
                    for (i in 0 until routeArr.length()) {
                        val id = routeArr.optString(i, "")
                        if (id.isNotBlank()) add(id)
                    }
                }
            }
            return BackupProjectIndexEntry(
                projectId = obj.optString("projectId", ""),
                projectFolderName = obj.optString("projectFolderName", ""),
                projectName = obj.optString("projectName", ""),
                projectCode = obj.optString("projectCode", ""),
                isActive = obj.optBoolean("isActive", false),
                primaryRouteId = obj.optString("primaryRouteId", "").ifBlank { null },
                selectedAlignmentId = obj.optString("selectedAlignmentId", "").ifBlank { null },
                associatedRouteIds = routeIds,
                originalKmzCount = obj.optInt("originalKmzCount", 0),
                originalChainageCount = obj.optInt("originalChainageCount", 0),
                correctedChainageCount = obj.optInt("correctedChainageCount", 0),
                calibrationPointCount = obj.optInt("calibrationPointCount", 0),
                galleryPhotoCount = obj.optInt("galleryPhotoCount", 0),
                galleryVideoCount = obj.optInt("galleryVideoCount", 0),
                surveySessionCount = obj.optInt("surveySessionCount", 0),
                dprReportCount = obj.optInt("dprReportCount", 0),
                activityCount = obj.optInt("activityCount", 0),
                qcRecordCount = obj.optInt("qcRecordCount", 0),
                attachmentCount = obj.optInt("attachmentCount", 0),
                projectIntegrityHash = obj.optString("projectIntegrityHash", "")
            )
        }
    }
}

/**
 * Recovery manifest stored at CTECS_Backup/Recovery_Manifest/manifest.json.
 */
data class UnifiedBackupManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val snapshotId: String = "CTECS_SNAP_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}",
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val completedAtEpochMs: Long = 0L,
    val appVersionName: String = "1.0",
    val appVersionCode: Int = 1,
    val updateChannel: String = "stable",
    val snapshotType: BackupSnapshotType = BackupSnapshotType.FULL,
    val baseSnapshotId: String? = null,
    val encrypted: Boolean = false,
    val deviceModel: String = "",
    val totalFilesCount: Int = 0,
    val totalBytes: Long = 0L,
    val incrementalReusedFilesCount: Int = 0,
    val galleryMediaCount: Int = 0,
    val globalCorrectionCount: Int = 0,
    val scannedDocumentCount: Int = 0,
    val projects: List<BackupProjectIndexEntry> = emptyList(),
    val files: List<BackupFileEntry> = emptyList(),
    val status: BackupSnapshotStatus = BackupSnapshotStatus.STAGING,
    val manifestChecksumSha256: String = ""
) {
    fun toCanonicalJsonWithoutChecksum(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("snapshotId", snapshotId)
        put("createdAtEpochMs", createdAtEpochMs)
        put("completedAtEpochMs", completedAtEpochMs)
        put("appVersionName", appVersionName)
        put("appVersionCode", appVersionCode)
        put("updateChannel", updateChannel)
        put("snapshotType", snapshotType.key)
        put("baseSnapshotId", baseSnapshotId ?: "")
        put("encrypted", encrypted)
        put("deviceModel", deviceModel)
        put("totalFilesCount", totalFilesCount)
        put("totalBytes", totalBytes)
        put("incrementalReusedFilesCount", incrementalReusedFilesCount)
        put("galleryMediaCount", galleryMediaCount)
        put("globalCorrectionCount", globalCorrectionCount)
        put("scannedDocumentCount", scannedDocumentCount)
        put("projects", JSONArray().apply { projects.forEach { put(it.toJson()) } })
        put("files", JSONArray().apply { files.forEach { put(it.toJson()) } })
        put("status", status.key)
    }

    fun toJson(): JSONObject = toCanonicalJsonWithoutChecksum().apply {
        put("manifestChecksumSha256", manifestChecksumSha256)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val ROOT_DIR_NAME = "CTECS_Backup"
        const val MANIFEST_RELATIVE_PATH = "Recovery_Manifest/manifest.json"

        fun fromJson(obj: JSONObject): UnifiedBackupManifest {
            val projArr = obj.optJSONArray("projects")
            val projects = buildList {
                if (projArr != null) {
                    for (i in 0 until projArr.length()) {
                        projArr.optJSONObject(i)?.let { add(BackupProjectIndexEntry.fromJson(it)) }
                    }
                }
            }
            val filesArr = obj.optJSONArray("files")
            val files = buildList {
                if (filesArr != null) {
                    for (i in 0 until filesArr.length()) {
                        filesArr.optJSONObject(i)?.let { add(BackupFileEntry.fromJson(it)) }
                    }
                }
            }
            return UnifiedBackupManifest(
                schemaVersion = obj.optInt("schemaVersion", 1),
                snapshotId = obj.optString("snapshotId", ""),
                createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
                completedAtEpochMs = obj.optLong("completedAtEpochMs", 0L),
                appVersionName = obj.optString("appVersionName", "1.0"),
                appVersionCode = obj.optInt("appVersionCode", 1),
                updateChannel = obj.optString("updateChannel", "stable"),
                snapshotType = BackupSnapshotType.fromKey(obj.optString("snapshotType", "full")),
                baseSnapshotId = obj.optString("baseSnapshotId", "").ifBlank { null },
                encrypted = obj.optBoolean("encrypted", false),
                deviceModel = obj.optString("deviceModel", ""),
                totalFilesCount = obj.optInt("totalFilesCount", files.size),
                totalBytes = obj.optLong("totalBytes", files.sumOf { it.sizeBytes }),
                incrementalReusedFilesCount = obj.optInt("incrementalReusedFilesCount", 0),
                galleryMediaCount = obj.optInt("galleryMediaCount", 0),
                globalCorrectionCount = obj.optInt("globalCorrectionCount", 0),
                scannedDocumentCount = obj.optInt("scannedDocumentCount", 0),
                projects = projects,
                files = files,
                status = BackupSnapshotStatus.fromKey(obj.optString("status", "corrupted")),
                manifestChecksumSha256 = obj.optString("manifestChecksumSha256", "")
            )
        }
    }
}

data class BackupSnapshotSummary(
    val snapshotId: String,
    val source: BackupSnapshotSource,
    val providerType: CloudProviderType? = null,
    val locationPathOrId: String,
    val createdAtEpochMs: Long,
    val completedAtEpochMs: Long,
    val appVersionName: String,
    val updateChannel: String,
    val snapshotType: BackupSnapshotType,
    val encrypted: Boolean,
    val totalBytes: Long,
    val projectCount: Int,
    val galleryCount: Int,
    val projects: List<BackupProjectIndexEntry>,
    val status: BackupSnapshotStatus,
    val integrityValid: Boolean,
    val ownerAccountLabel: String? = null
)

data class BackupIntegrityIssue(
    val code: String,
    val projectId: String?,
    val message: String,
    val fatal: Boolean = true
)

data class BackupIntegrityReport(
    val isValid: Boolean,
    val verifiedFilesCount: Int,
    val verifiedProjectsCount: Int,
    val issues: List<BackupIntegrityIssue> = emptyList()
)

data class BackupOperationLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampEpochMs: Long = System.currentTimeMillis(),
    val operation: String, // BACKUP_LOCAL, BACKUP_CLOUD, RESTORE, RETENTION, RECOVERY
    val success: Boolean,
    val summary: String,
    val details: String = "",
    val sizeBytes: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampEpochMs", timestampEpochMs)
        put("operation", operation)
        put("success", success)
        put("summary", summary)
        put("details", details)
        put("sizeBytes", sizeBytes)
    }

    companion object {
        fun fromJson(obj: JSONObject): BackupOperationLogEntry = BackupOperationLogEntry(
            id = obj.optString("id", UUID.randomUUID().toString()),
            timestampEpochMs = obj.optLong("timestampEpochMs", 0L),
            operation = obj.optString("operation", "BACKUP"),
            success = obj.optBoolean("success", false),
            summary = obj.optString("summary", ""),
            details = obj.optString("details", ""),
            sizeBytes = obj.optLong("sizeBytes", 0L)
        )
    }
}

data class UnifiedBackupProgress(
    val isRunning: Boolean = false,
    val phase: String = "",
    val detail: String = "",
    val progressFraction: Float = 0f,
    val currentFile: String = ""
)

data class UnifiedBackupResult(
    val success: Boolean,
    val snapshotSummary: BackupSnapshotSummary? = null,
    val localSnapshotPath: String? = null,
    val cloudUploaded: Boolean = false,
    val localPrunedCount: Int = 0,
    val cloudPrunedCount: Int = 0,
    val incrementalReusedCount: Int = 0,
    val integrityReport: BackupIntegrityReport? = null,
    val errorMessage: String? = null
)

data class UnifiedRestoreSelection(
    val restoreAll: Boolean = true,
    val selectedProjectIds: Set<String> = emptySet(),
    val restoreGallery: Boolean = true,
    val restoreAppSettings: Boolean = true,
    val restoreUpdatePreferences: Boolean = true,
    val restoreGlobalCorrections: Boolean = true,
    val restoreScannedDocuments: Boolean = true
)

data class UnifiedRestoreReport(
    val success: Boolean,
    val snapshotId: String,
    val restoredProjectIds: List<String> = emptyList(),
    val restoredRoutesCount: Int = 0,
    val restoredCalibrationsCount: Int = 0,
    val restoredGalleryCount: Int = 0,
    val restoredSurveySessionsCount: Int = 0,
    val restoredDprReportsCount: Int = 0,
    val restoredActivitiesCount: Int = 0,
    val restoredQcRecordsCount: Int = 0,
    val restoredScannedDocumentsCount: Int = 0,
    val restoredGlobalCorrectionsCount: Int = 0,
    val restoredSettingsCount: Int = 0,
    val restoredUpdateChannel: String? = null,
    val postRestoreIntegrity: BackupIntegrityReport? = null,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null
)

data class FreshInstallRecoveryOffer(
    val detectedSnapshots: List<BackupSnapshotSummary>,
    val latestRecommended: BackupSnapshotSummary?,
    val hasLocalBackups: Boolean,
    val hasCloudBackups: Boolean
)

data class CloudAccountInfo(
    val providerType: CloudProviderType,
    val accountEmail: String,
    val displayName: String,
    val connectedAtEpochMs: Long,
    val endpointUrl: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("providerType", providerType.key)
        put("accountEmail", accountEmail)
        put("displayName", displayName)
        put("connectedAtEpochMs", connectedAtEpochMs)
        put("endpointUrl", endpointUrl)
    }

    companion object {
        fun fromJson(obj: JSONObject?): CloudAccountInfo? {
            if (obj == null) return null
            val email = obj.optString("accountEmail", "")
            val name = obj.optString("displayName", "")
            if (email.isBlank() && name.isBlank()) return null
            return CloudAccountInfo(
                providerType = CloudProviderType.fromKey(obj.optString("providerType")),
                accountEmail = email,
                displayName = name.ifBlank { email },
                connectedAtEpochMs = obj.optLong("connectedAtEpochMs", 0L),
                endpointUrl = obj.optString("endpointUrl", "")
            )
        }
    }
}

data class CloudStorageQuota(
    val totalBytes: Long,
    val usedBytes: Long,
    val availableBytes: Long = (totalBytes - usedBytes).coerceAtLeast(0L)
)

data class CloudProviderStatus(
    val providerType: CloudProviderType,
    val isConnected: Boolean,
    val isConfigured: Boolean,
    val accountInfo: CloudAccountInfo? = null,
    val quota: CloudStorageQuota? = null,
    val remoteBackupCount: Int = 0,
    val lastSyncedEpochMs: Long? = null,
    val authExpired: Boolean = false,
    val statusMessage: String = ""
)
