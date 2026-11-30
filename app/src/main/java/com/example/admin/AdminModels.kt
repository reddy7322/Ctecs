package com.example.admin

/**
 * Domain models for the CTECS Installation Tracking, Installation Source Attribution,
 * Update History, Testing Device Exclusion, Transparent Location Privacy, and
 * Backend-Verified Admin Dashboard.
 */

enum class TelemetrySyncStatus {
    IDLE,
    SYNCING,
    SYNCED,
    QUEUED_OFFLINE,
    EXCLUDED_TESTING_DEVICE,
    REVOKED_BY_ADMIN,
    DISABLED
}

data class ForegroundLocationSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
    val approximateLocation: String? = null,
    val capturedAtEpochMs: Long = System.currentTimeMillis()
)

data class LocationTrackingPrivacyState(
    val isOptedIn: Boolean = false,
    val hasOsPermission: Boolean = false,
    val retentionDays: Int = 30,
    val lastCapturedAtIso: String? = null,
    val lastApproximateLocation: String? = null,
    val hasStoredServerLocation: Boolean = false,
    val isSyncing: Boolean = false,
    val statusMessage: String? = null
)

enum class AdminDateFilter(val apiValue: String, val label: String) {
    TODAY("today", "Today"),
    LAST_7D("7d", "Last 7 Days"),
    LAST_30D("30d", "Last 30 Days"),
    ALL("all", "All Time")
}

enum class AdminChannelFilter(val apiValue: String, val label: String) {
    ALL("all", "All Channels"),
    STABLE("stable", "Stable"),
    BETA("beta", "Beta")
}

/**
 * Supported installation source categories for genuine physical-device installations.
 * If Android does not provide a reliable source, defaults to [UNKNOWN_SIDELOADED]
 * ("Unknown / Sideloaded"), never a fabricated source.
 */
enum class InstallationSourceCategory(val apiValue: String, val displayLabel: String) {
    GOOGLE_PLAY_STORE("Google Play Store", "Google Play Store"),
    GITHUB_DIRECT_APK("GitHub / Direct APK", "GitHub / Direct APK"),
    CTECS_BUILTIN_UPDATER("CTECS Built-in Updater", "CTECS Built-in Updater"),
    SHARED_APK("Shared APK", "Shared APK"),
    OTHER_INSTALLER("Other Installer", "Other Installer"),
    UNKNOWN_SIDELOADED("Unknown / Sideloaded", "Unknown / Sideloaded");

    companion object {
        fun fromRawSource(raw: String?): InstallationSourceCategory {
            val clean = raw?.trim().orEmpty()
            entries.firstOrNull { it.apiValue.equals(clean, ignoreCase = true) }?.let { return it }
            val lower = clean.lowercase()
            return when {
                lower.contains("play store") || lower == "com.android.vending" -> GOOGLE_PLAY_STORE
                lower.contains("built-in updater") || lower.contains("ctecs updater") -> CTECS_BUILTIN_UPDATER
                lower.contains("github") || lower.contains("direct apk") -> GITHUB_DIRECT_APK
                lower.contains("shared apk") || lower.contains("whatsapp") ||
                    lower.contains("telegram") || lower.contains("bluetooth") -> SHARED_APK
                lower.contains("other installer") -> OTHER_INSTALLER
                else -> UNKNOWN_SIDELOADED
            }
        }
    }
}

enum class AdminSourceFilter(val apiValue: String, val label: String) {
    ALL("all", "All Sources"),
    PLAY_STORE(InstallationSourceCategory.GOOGLE_PLAY_STORE.apiValue, "Play Store"),
    GITHUB_DIRECT(InstallationSourceCategory.GITHUB_DIRECT_APK.apiValue, "GitHub / Direct APK"),
    BUILTIN_UPDATER(InstallationSourceCategory.CTECS_BUILTIN_UPDATER.apiValue, "CTECS Updater"),
    SHARED_APK(InstallationSourceCategory.SHARED_APK.apiValue, "Shared APK"),
    OTHER(InstallationSourceCategory.OTHER_INSTALLER.apiValue, "Other Installer"),
    UNKNOWN(InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue, "Unknown / Sideloaded")
}

data class AdminSession(
    val sessionToken: String,
    val expiresAtIso: String,
    val expiresAtEpochMs: Long,
    val mustChangePasscode: Boolean = false
) {
    fun isExpired(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        return nowEpochMs >= expiresAtEpochMs
    }
}

data class AdminOverviewStats(
    val totalInstallations: Int = 0,
    val activeDevices: Int = 0,
    val stableInstallations: Int = 0,
    val betaInstallations: Int = 0,
    val newInstallations: Int = 0,
    val recentlyActiveDevices: Int = 0,
    val devicesWithAvailableLocation: Int = 0
)

data class VersionBreakdownItem(
    val version: String,
    val count: Int
)

data class ChannelTrackingSummary(
    val channel: String,
    val latestPublishedVersion: String? = null,
    val totalInstallations: Int = 0,
    val newInstallations: Int = 0,
    val activeDevices: Int = 0,
    val upToDateCount: Int = 0,
    val updateAvailableCount: Int = 0,
    val versionBreakdown: List<VersionBreakdownItem> = emptyList()
)

data class AdminDeviceLocation(
    val latitude: Double,
    val longitude: Double,
    val approximateLocation: String? = null,
    val accuracyMeters: Float? = null,
    val capturedAtIso: String,
    val retentionDays: Int = 30
)

data class AdminActivityEvent(
    val eventType: String,
    val appVersion: String,
    val releaseChannel: String,
    val occurredAtIso: String,
    val installationSource: String? = null,
    val previousAppVersion: String? = null
)

data class AdminUpdateHistoryEntry(
    val previousVersion: String,
    val previousVersionCode: Int? = null,
    val newVersion: String,
    val newVersionCode: Int? = null,
    val releaseChannel: String = "stable",
    val installationSource: String = InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue,
    val previousInstallationSource: String? = null,
    val updatedAtIso: String = ""
)

data class AdminInstallationRecord(
    val installationId: String,
    val appVersion: String,
    val appVersionCode: Int,
    val releaseChannel: String,
    val previousAppVersion: String? = null,
    val previousAppVersionCode: Int? = null,
    val updateStatus: String,
    val installationSource: String = InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue,
    val previousInstallationSource: String? = null,
    val installerPackage: String? = null,
    val updateCount: Int = 0,
    val updateHistory: List<AdminUpdateHistoryEntry> = emptyList(),
    val installedAtIso: String,
    val lastActiveAtIso: String,
    val lastUpdatedAtIso: String? = null,
    val deviceManufacturer: String,
    val deviceModel: String,
    val androidVersion: String,
    val androidSdkInt: Int? = null,
    val isPhysicalDevice: Boolean = true,
    val hasLocation: Boolean = false,
    val location: AdminDeviceLocation? = null,
    val recentActivity: List<AdminActivityEvent> = emptyList()
) {
    val sourceCategory: InstallationSourceCategory
        get() = InstallationSourceCategory.fromRawSource(installationSource)

    val displayDeviceName: String
        get() {
            val mfg = deviceManufacturer.trim()
            val mdl = deviceModel.trim()
            return when {
                mfg.isBlank() && mdl.isBlank() -> "Android Device"
                mdl.startsWith(mfg, ignoreCase = true) -> mdl
                else -> "$mfg $mdl".trim()
            }
        }
}

data class AdminDashboardSnapshot(
    val stats: AdminOverviewStats = AdminOverviewStats(),
    val stableTracking: ChannelTrackingSummary = ChannelTrackingSummary(channel = "stable"),
    val betaTracking: ChannelTrackingSummary = ChannelTrackingSummary(channel = "beta"),
    val installations: List<AdminInstallationRecord> = emptyList(),
    val syncedAtIso: String? = null,
    val statsResetAtIso: String? = null
)

data class AdminDashboardUiState(
    val isAuthenticating: Boolean = false,
    val authError: String? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val sessionNotice: String? = null,
    val dateFilter: AdminDateFilter = AdminDateFilter.LAST_30D,
    val channelFilter: AdminChannelFilter = AdminChannelFilter.ALL,
    val sourceFilter: AdminSourceFilter = AdminSourceFilter.ALL,
    val searchQuery: String = "",
    val snapshot: AdminDashboardSnapshot = AdminDashboardSnapshot(),
    val selectedDeviceDetail: AdminInstallationRecord? = null,
    val isLoadingDeviceDetail: Boolean = false,
    val deviceDetailError: String? = null,
    val selectedInstallationIds: Set<String> = emptySet(),
    val devicePendingDeletion: AdminInstallationRecord? = null,
    val showBulkDeleteConfirm: Boolean = false,
    val showClearAllStatsConfirm: Boolean = false,
    val isDeletingDevices: Boolean = false,
    val deleteStatusMessage: String? = null,
    val isChangingPasscode: Boolean = false,
    val passcodeChangeError: String? = null,
    val passcodeChangeSuccess: String? = null
) {
    val isSelectionMode: Boolean
        get() = selectedInstallationIds.isNotEmpty()

    val selectedCount: Int
        get() = selectedInstallationIds.size
}

sealed class AdminResult<out T> {
    data class Success<T>(val data: T) : AdminResult<T>()
    data class Unauthorized(val message: String) : AdminResult<Nothing>()
    data class Failure(val message: String) : AdminResult<Nothing>()
}
