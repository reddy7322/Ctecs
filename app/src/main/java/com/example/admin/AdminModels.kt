package com.example.admin

enum class AdminDateFilter(val apiValue: String, val label: String) {
    LAST_24H("24h", "24h"),
    LAST_7D("7d", "7d"),
    LAST_30D("30d", "30d"),
    ALL("all", "All")
}

enum class AdminChannelFilter(val apiValue: String, val label: String) {
    ALL("all", "All"),
    STABLE("stable", "Stable"),
    BETA("beta", "Beta")
}

data class AdminSession(
    val sessionToken: String,
    val expiresAtIso: String,
    val expiresAtEpochMs: Long,
    val mustChangePasscode: Boolean = false
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        return sessionToken.isBlank() || nowMs >= expiresAtEpochMs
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
    val latestPublishedTag: String? = null,
    val latestPublishedAtIso: String? = null,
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
    val capturedAtIso: String? = null,
    val retentionDays: Int = 30
)

data class AdminActivityEvent(
    val eventType: String,
    val appVersion: String,
    val releaseChannel: String,
    val occurredAtIso: String
)

data class AdminInstallationRecord(
    val installationId: String,
    val appVersion: String,
    val appVersionCode: Int,
    val releaseChannel: String,
    val previousAppVersion: String? = null,
    val updateStatus: String = "unknown",
    val installedAtIso: String,
    val lastActiveAtIso: String,
    val lastUpdatedAtIso: String? = null,
    val deviceManufacturer: String = "Unknown",
    val deviceModel: String = "Unknown",
    val androidVersion: String = "Unknown",
    val androidSdkInt: Int? = null,
    val hasLocation: Boolean = false,
    val location: AdminDeviceLocation? = null,
    val recentActivity: List<AdminActivityEvent> = emptyList()
)

data class AdminDashboardSnapshot(
    val stats: AdminOverviewStats = AdminOverviewStats(),
    val stableTracking: ChannelTrackingSummary = ChannelTrackingSummary(channel = "stable"),
    val betaTracking: ChannelTrackingSummary = ChannelTrackingSummary(channel = "beta"),
    val installations: List<AdminInstallationRecord> = emptyList(),
    val syncedAtIso: String? = null
)

data class AdminDashboardUiState(
    val isAuthenticating: Boolean = false,
    val authError: String? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val sessionNotice: String? = null,
    val dateFilter: AdminDateFilter = AdminDateFilter.ALL,
    val channelFilter: AdminChannelFilter = AdminChannelFilter.ALL,
    val searchQuery: String = "",
    val snapshot: AdminDashboardSnapshot = AdminDashboardSnapshot(),
    val selectedDeviceDetail: AdminInstallationRecord? = null,
    val isLoadingDeviceDetail: Boolean = false,
    val deviceDetailError: String? = null,
    val isChangingPasscode: Boolean = false,
    val passcodeChangeError: String? = null,
    val passcodeChangeSuccess: String? = null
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

data class TelemetrySyncStatus(
    val installationId: String = "",
    val pendingOfflineEvents: Int = 0,
    val lastSyncedAtIso: String? = null,
    val lastError: String? = null
)
