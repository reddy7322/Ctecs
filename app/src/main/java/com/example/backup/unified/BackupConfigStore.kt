package com.example.backup.unified

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent app-private configuration and telemetry store for CTECS Unified Backup & Restore.
 * Stores schedule settings, retention policy, destination preferences, last/next backup timestamps,
 * non-secret cloud account display metadata, and operation logs.
 *
 * Strictly NEVER stores passwords or OAuth tokens (those live exclusively in [SecureCloudTokenStore]).
 */
class BackupConfigStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "ctecs_unified_backup_config_v1"
        private const val KEY_CONFIG_JSON = "schedule_config_json"
        private const val KEY_LAST_SUCCESS_EPOCH = "last_success_epoch_ms"
        private const val KEY_LAST_SUCCESS_SIZE = "last_success_size_bytes"
        private const val KEY_LAST_SUCCESS_SNAPSHOT_ID = "last_success_snapshot_id"
        private const val KEY_NEXT_SCHEDULED_EPOCH = "next_scheduled_epoch_ms"
        private const val KEY_LAST_STATUS_MESSAGE = "last_status_message"
        private const val KEY_SNAPSHOT_COUNTER = "incremental_snapshot_counter"
        private const val KEY_OPERATION_LOGS_JSON = "operation_logs_json"
        private const val KEY_RECOVERY_PROMPT_DISMISSED = "fresh_install_recovery_dismissed"
        private const val KEY_CLOUD_LAST_SYNC_PREFIX = "cloud_last_sync_"
        private const val MAX_LOG_ENTRIES = 60
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<BackupScheduleConfig> = _config.asStateFlow()

    private val _logs = MutableStateFlow(loadLogs())
    val logs: StateFlow<List<BackupOperationLogEntry>> = _logs.asStateFlow()

    private val _lastSuccessEpochMs = MutableStateFlow(prefs.getLong(KEY_LAST_SUCCESS_EPOCH, 0L))
    val lastSuccessEpochMs: StateFlow<Long> = _lastSuccessEpochMs.asStateFlow()

    private val _lastSuccessSizeBytes = MutableStateFlow(prefs.getLong(KEY_LAST_SUCCESS_SIZE, 0L))
    val lastSuccessSizeBytes: StateFlow<Long> = _lastSuccessSizeBytes.asStateFlow()

    private val _nextScheduledEpochMs = MutableStateFlow(prefs.getLong(KEY_NEXT_SCHEDULED_EPOCH, 0L))
    val nextScheduledEpochMs: StateFlow<Long> = _nextScheduledEpochMs.asStateFlow()

    private val _lastStatusMessage = MutableStateFlow(
        prefs.getString(KEY_LAST_STATUS_MESSAGE, "Ready for backup") ?: "Ready for backup"
    )
    val lastStatusMessage: StateFlow<String> = _lastStatusMessage.asStateFlow()

    private fun loadConfig(): BackupScheduleConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null) ?: return BackupScheduleConfig()
        return try {
            BackupScheduleConfig.fromJson(JSONObject(raw))
        } catch (_: Throwable) {
            BackupScheduleConfig()
        }
    }

    fun getConfig(): BackupScheduleConfig = _config.value

    fun updateConfig(transform: (BackupScheduleConfig) -> BackupScheduleConfig): BackupScheduleConfig {
        val updated = transform(_config.value)
        saveConfig(updated)
        return updated
    }

    fun saveConfig(config: BackupScheduleConfig) {
        prefs.edit().putString(KEY_CONFIG_JSON, config.toJson().toString()).apply()
        _config.value = config
    }

    fun recordBackupSuccess(
        snapshotId: String,
        completedAtEpochMs: Long,
        sizeBytes: Long,
        statusMessage: String
    ) {
        val nextCounter = prefs.getInt(KEY_SNAPSHOT_COUNTER, 0) + 1
        prefs.edit()
            .putLong(KEY_LAST_SUCCESS_EPOCH, completedAtEpochMs)
            .putLong(KEY_LAST_SUCCESS_SIZE, sizeBytes)
            .putString(KEY_LAST_SUCCESS_SNAPSHOT_ID, snapshotId)
            .putString(KEY_LAST_STATUS_MESSAGE, statusMessage)
            .putInt(KEY_SNAPSHOT_COUNTER, nextCounter)
            .apply()
        _lastSuccessEpochMs.value = completedAtEpochMs
        _lastSuccessSizeBytes.value = sizeBytes
        _lastStatusMessage.value = statusMessage
    }

    fun recordStatusMessage(message: String) {
        prefs.edit().putString(KEY_LAST_STATUS_MESSAGE, message).apply()
        _lastStatusMessage.value = message
    }

    fun setNextScheduledEpochMs(epochMs: Long) {
        prefs.edit().putLong(KEY_NEXT_SCHEDULED_EPOCH, epochMs).apply()
        _nextScheduledEpochMs.value = epochMs
    }

    fun getSnapshotCounter(): Int = prefs.getInt(KEY_SNAPSHOT_COUNTER, 0)

    fun getLastSuccessSnapshotId(): String? =
        prefs.getString(KEY_LAST_SUCCESS_SNAPSHOT_ID, null)?.takeIf { it.isNotBlank() }

    fun setCloudLastSyncEpochMs(providerType: CloudProviderType, epochMs: Long) {
        prefs.edit().putLong("${KEY_CLOUD_LAST_SYNC_PREFIX}${providerType.key}", epochMs).apply()
    }

    fun getCloudLastSyncEpochMs(providerType: CloudProviderType): Long? {
        val value = prefs.getLong("${KEY_CLOUD_LAST_SYNC_PREFIX}${providerType.key}", 0L)
        return value.takeIf { it > 0L }
    }

    fun clearCloudLastSyncEpochMs(providerType: CloudProviderType) {
        prefs.edit().remove("${KEY_CLOUD_LAST_SYNC_PREFIX}${providerType.key}").apply()
    }

    fun isFreshInstallRecoveryDismissed(): Boolean =
        prefs.getBoolean(KEY_RECOVERY_PROMPT_DISMISSED, false)

    fun setFreshInstallRecoveryDismissed(dismissed: Boolean) {
        prefs.edit().putBoolean(KEY_RECOVERY_PROMPT_DISMISSED, dismissed).apply()
    }

    fun appendLog(entry: BackupOperationLogEntry) {
        val updated = (listOf(entry) + _logs.value).take(MAX_LOG_ENTRIES)
        val arr = JSONArray().apply { updated.forEach { put(it.toJson()) } }
        prefs.edit().putString(KEY_OPERATION_LOGS_JSON, arr.toString()).apply()
        _logs.value = updated
    }

    fun clearLogs() {
        prefs.edit().remove(KEY_OPERATION_LOGS_JSON).apply()
        _logs.value = emptyList()
    }

    private fun loadLogs(): List<BackupOperationLogEntry> {
        val raw = prefs.getString(KEY_OPERATION_LOGS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(BackupOperationLogEntry.fromJson(it)) }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
