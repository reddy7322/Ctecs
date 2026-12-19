package com.example.update

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User-configurable preferences for CTECS built-in app updates.
 * Automatic downloading never auto-installs an APK without explicit user consent.
 */
data class UpdatePreferences(
    val autoCheckEnabled: Boolean = true,
    val autoDownloadEnabled: Boolean = false,
    val wifiOnlyDownload: Boolean = false,
    val allowMobileDataDownload: Boolean = true,
    val backgroundNotificationsEnabled: Boolean = true,
    val lastCheckedAtMs: Long = 0L
)

enum class UpdateDownloadStatus(val label: String) {
    IDLE("Idle"),
    QUEUED("Queued"),
    DOWNLOADING("Downloading"),
    PAUSED("Paused"),
    VERIFYING("Verifying"),
    COMPLETED("Ready to install"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
    VERIFICATION_FAILED("Verification failed")
}

data class UpdateDownloadProgress(
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val resumedFromBytes: Long = 0L
)

data class UpdateDownloadSnapshot(
    val status: UpdateDownloadStatus = UpdateDownloadStatus.IDLE,
    val releaseTag: String = "",
    val versionName: String = "",
    val channel: String = "stable",
    val apkFileName: String = "",
    val apkFilePath: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val errorMessage: String? = null,
    val signatureVerified: Boolean = false,
    val sha256Verified: Boolean? = null,
    val canRetry: Boolean = false,
    val updatedAtMs: Long = 0L
)

data class UpdateDownloadHistoryEntry(
    val id: String,
    val versionName: String,
    val tagName: String,
    val channel: String,
    val apkFileName: String,
    val sizeBytes: Long,
    val status: UpdateDownloadStatus,
    val timestampMs: Long,
    val signatureVerified: Boolean = false,
    val sha256Verified: Boolean? = null,
    val errorMessage: String? = null
)

/**
 * Shared persistence store for update preferences, download history, and notification deduplication.
 * Uses the existing `ctecs_update_check_prefs` SharedPreferences file cleanly.
 */
object UpdatePreferencesStore {
    private const val PREFS_NAME = "ctecs_update_check_prefs"

    private const val KEY_AUTO_CHECK_ENABLED = "update_auto_check_enabled"
    private const val KEY_AUTO_DOWNLOAD_ENABLED = "update_auto_download_enabled"
    private const val KEY_WIFI_ONLY_DOWNLOAD = "update_wifi_only_download"
    private const val KEY_ALLOW_MOBILE_DATA = "update_allow_mobile_data"
    private const val KEY_BACKGROUND_NOTIFS_ENABLED = "update_bg_notifications_enabled"
    private const val KEY_LAST_CHECK_DISPLAY_MS = "update_last_check_display_ms"
    private const val KEY_DOWNLOAD_HISTORY_JSON = "update_download_history_v1"
    private const val KEY_LAST_NOTIFIED_RELEASE_KEY = "update_last_notified_release_key_v1"
    private const val KEY_DISMISSED_NOTIF_RELEASE_KEY = "update_dismissed_notif_release_key_v1"
    private const val KEY_LAST_SEEN_INSTALLED_VC = "update_last_seen_installed_vc_v1"
    private const val MAX_HISTORY_ITEMS = 30

    private val _preferencesFlow = MutableStateFlow(UpdatePreferences())
    val preferencesFlow: StateFlow<UpdatePreferences> = _preferencesFlow.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): UpdatePreferences {
        val loaded = try {
            val p = prefs(context)
            val wifiOnly = p.getBoolean(KEY_WIFI_ONLY_DOWNLOAD, false)
            val allowMobile = p.getBoolean(KEY_ALLOW_MOBILE_DATA, !wifiOnly)
            UpdatePreferences(
                autoCheckEnabled = p.getBoolean(KEY_AUTO_CHECK_ENABLED, true),
                autoDownloadEnabled = p.getBoolean(KEY_AUTO_DOWNLOAD_ENABLED, false),
                wifiOnlyDownload = wifiOnly,
                allowMobileDataDownload = allowMobile,
                backgroundNotificationsEnabled = p.getBoolean(KEY_BACKGROUND_NOTIFS_ENABLED, true),
                lastCheckedAtMs = p.getLong(KEY_LAST_CHECK_DISPLAY_MS, 0L)
            )
        } catch (_: Exception) {
            UpdatePreferences()
        }
        _preferencesFlow.value = loaded
        return loaded
    }

    fun save(context: Context, updated: UpdatePreferences): UpdatePreferences {
        val normalized = if (updated.wifiOnlyDownload) {
            updated.copy(allowMobileDataDownload = false)
        } else {
            updated
        }
        try {
            prefs(context).edit()
                .putBoolean(KEY_AUTO_CHECK_ENABLED, normalized.autoCheckEnabled)
                .putBoolean(KEY_AUTO_DOWNLOAD_ENABLED, normalized.autoDownloadEnabled)
                .putBoolean(KEY_WIFI_ONLY_DOWNLOAD, normalized.wifiOnlyDownload)
                .putBoolean(KEY_ALLOW_MOBILE_DATA, normalized.allowMobileDataDownload)
                .putBoolean(KEY_BACKGROUND_NOTIFS_ENABLED, normalized.backgroundNotificationsEnabled)
                .putLong(KEY_LAST_CHECK_DISPLAY_MS, normalized.lastCheckedAtMs)
                .apply()
        } catch (_: Exception) {}
        _preferencesFlow.value = normalized
        return normalized
    }

    fun update(context: Context, transform: (UpdatePreferences) -> UpdatePreferences): UpdatePreferences {
        val next = transform(load(context))
        return save(context, next)
    }

    fun recordLastCheckTimestamp(context: Context, timestampMs: Long = System.currentTimeMillis()) {
        try {
            prefs(context).edit().putLong(KEY_LAST_CHECK_DISPLAY_MS, timestampMs).apply()
        } catch (_: Exception) {}
        _preferencesFlow.value = _preferencesFlow.value.copy(lastCheckedAtMs = timestampMs)
    }

    fun releaseNotificationKey(channel: String, tagName: String): String {
        val ch = channel.trim().lowercase(Locale.ROOT).ifBlank { "stable" }
        val ver = AppUpdateManager.canonicalVersionKey(tagName).ifBlank {
            tagName.trim().lowercase(Locale.ROOT)
        }
        return "$ch|$ver"
    }

    fun shouldPostUpdateAvailableNotification(
        context: Context,
        channel: String,
        tagName: String,
        forceManual: Boolean = false
    ): Boolean {
        if (!forceManual && !load(context).backgroundNotificationsEnabled) return false
        val key = releaseNotificationKey(channel, tagName)
        if (key.endsWith("|")) return false
        if (forceManual) return true
        return try {
            val p = prefs(context)
            val lastNotified = p.getString(KEY_LAST_NOTIFIED_RELEASE_KEY, null)
            val dismissed = p.getString(KEY_DISMISSED_NOTIF_RELEASE_KEY, null)
            lastNotified != key && dismissed != key
        } catch (_: Exception) {
            true
        }
    }

    fun markUpdateAvailableNotified(context: Context, channel: String, tagName: String) {
        val key = releaseNotificationKey(channel, tagName)
        try {
            prefs(context).edit().putString(KEY_LAST_NOTIFIED_RELEASE_KEY, key).apply()
        } catch (_: Exception) {}
    }

    fun markUpdateNotificationDismissed(context: Context, channel: String, tagName: String) {
        val key = releaseNotificationKey(channel, tagName)
        try {
            prefs(context).edit().putString(KEY_DISMISSED_NOTIF_RELEASE_KEY, key).apply()
        } catch (_: Exception) {}
    }

    fun clearNotificationDedup(context: Context) {
        try {
            prefs(context).edit()
                .remove(KEY_LAST_NOTIFIED_RELEASE_KEY)
                .remove(KEY_DISMISSED_NOTIF_RELEASE_KEY)
                .apply()
        } catch (_: Exception) {}
    }

    fun detectAndRecordAppUpgrade(context: Context, currentVersionCode: Int): Boolean {
        if (currentVersionCode <= 0) return false
        return try {
            val p = prefs(context)
            val lastSeen = p.getInt(KEY_LAST_SEEN_INSTALLED_VC, -1)
            p.edit().putInt(KEY_LAST_SEEN_INSTALLED_VC, currentVersionCode).apply()
            lastSeen in 1 until currentVersionCode
        } catch (_: Exception) {
            false
        }
    }

    fun loadHistory(context: Context): List<UpdateDownloadHistoryEntry> {
        return try {
            val raw = prefs(context).getString(KEY_DOWNLOAD_HISTORY_JSON, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val items = mutableListOf<UpdateDownloadHistoryEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val statusName = o.optString("status", UpdateDownloadStatus.FAILED.name)
                val status = runCatching { UpdateDownloadStatus.valueOf(statusName) }
                    .getOrDefault(UpdateDownloadStatus.FAILED)
                val shaVal = if (o.has("sha256Verified") && !o.isNull("sha256Verified")) {
                    o.optBoolean("sha256Verified")
                } else null
                items.add(
                    UpdateDownloadHistoryEntry(
                        id = o.optString("id", ""),
                        versionName = o.optString("versionName", ""),
                        tagName = o.optString("tagName", ""),
                        channel = o.optString("channel", "stable"),
                        apkFileName = o.optString("apkFileName", ""),
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        status = status,
                        timestampMs = o.optLong("timestampMs", 0L),
                        signatureVerified = o.optBoolean("signatureVerified", false),
                        sha256Verified = shaVal,
                        errorMessage = if (o.isNull("errorMessage")) null else o.optString("errorMessage").takeIf { it.isNotBlank() }
                    )
                )
            }
            items.sortedByDescending { it.timestampMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun appendHistory(context: Context, entry: UpdateDownloadHistoryEntry) {
        try {
            val updated = (listOf(entry) + loadHistory(context).filterNot { it.id == entry.id })
                .take(MAX_HISTORY_ITEMS)
            val arr = JSONArray()
            updated.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("versionName", item.versionName)
                        put("tagName", item.tagName)
                        put("channel", item.channel)
                        put("apkFileName", item.apkFileName)
                        put("sizeBytes", item.sizeBytes)
                        put("status", item.status.name)
                        put("timestampMs", item.timestampMs)
                        put("signatureVerified", item.signatureVerified)
                        put("sha256Verified", item.sha256Verified ?: JSONObject.NULL)
                        put("errorMessage", item.errorMessage ?: JSONObject.NULL)
                    }
                )
            }
            prefs(context).edit().putString(KEY_DOWNLOAD_HISTORY_JSON, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    fun clearHistory(context: Context) {
        try {
            prefs(context).edit().remove(KEY_DOWNLOAD_HISTORY_JSON).apply()
        } catch (_: Exception) {}
    }
}

/**
 * In-process coordination bus between background WorkManager download workers,
 * notification action receivers, and the Compose ViewModel UI.
 */
object UpdateDownloadBus {
    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    private val _snapshot = MutableStateFlow(UpdateDownloadSnapshot())
    val snapshot: StateFlow<UpdateDownloadSnapshot> = _snapshot.asStateFlow()

    fun resetControlFlags() {
        pauseRequested.set(false)
        cancelRequested.set(false)
    }

    fun requestPause() {
        pauseRequested.set(true)
    }

    fun requestCancel() {
        cancelRequested.set(true)
    }

    fun isPauseRequested(): Boolean = pauseRequested.get()
    fun isCancelRequested(): Boolean = cancelRequested.get()

    fun emit(snapshot: UpdateDownloadSnapshot) {
        _snapshot.value = snapshot.copy(updatedAtMs = System.currentTimeMillis())
    }

    fun reset() {
        resetControlFlags()
        _snapshot.value = UpdateDownloadSnapshot()
    }
}

/**
 * Formatting helpers for human-readable download size, speed, and ETA across UI and notifications.
 */
object UpdateFormatUtils {
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatEta(etaSeconds: Long?): String {
        if (etaSeconds == null || etaSeconds <= 0L) return ""
        return when {
            etaSeconds < 60L -> "${etaSeconds}s left"
            etaSeconds < 3600L -> {
                val mins = etaSeconds / 60L
                val secs = etaSeconds % 60L
                if (secs == 0L) "${mins}m left" else "${mins}m ${secs}s left"
            }
            else -> "${etaSeconds / 3600L}h ${(etaSeconds % 3600L) / 60L}m left"
        }
    }

    fun formatProgressLine(
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long = 0L,
        etaSeconds: Long? = null
    ): String {
        val sizePart = if (totalBytes > 0L) {
            "${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)}"
        } else {
            formatBytes(downloadedBytes)
        }
        val speedPart = formatSpeed(speedBytesPerSec)
        val etaPart = formatEta(etaSeconds)
        return listOf(sizePart, speedPart, etaPart).filter { it.isNotBlank() }.joinToString(" · ")
    }
}
