package com.example.admin

/**
 * Navigation sections of the standalone CTECS Production Admin Dashboard.
 */
enum class AdminSection(val label: String) {
  OVERVIEW("Overview"),
  INSTALLATIONS("Installations"),
  DEVICES("Devices"),
  LOCATIONS("Location"),
  STABLE_RELEASES("Stable"),
  BETA_RELEASES("Beta"),
  USAGE_ANALYTICS("Analytics"),
  ERRORS_CRASHES("Errors"),
  ADMIN_SETTINGS("Settings"),
}

/**
 * Permission-based device location analytics statuses.
 */
enum class LocationAnalyticsStatus(val apiValue: String, val displayLabel: String) {
  LOCATION_ENABLED("LOCATION_ENABLED", "Enabled"),
  LOCATION_PERMISSION_DENIED("LOCATION_PERMISSION_DENIED", "Permission Denied"),
  LOCATION_UNAVAILABLE("LOCATION_UNAVAILABLE", "Unavailable"),
  LOCATION_NOT_UPDATED("LOCATION_NOT_UPDATED", "Not Updated");

  companion object {
    fun fromApi(raw: String?): LocationAnalyticsStatus =
      entries.firstOrNull { it.apiValue.equals(raw?.trim(), ignoreCase = true) }
        ?: LOCATION_NOT_UPDATED
  }
}

/**
 * Honest installation activity status — never falsely claims uninstall is confirmed.
 */
enum class InstallationStatus(val apiValue: String, val displayLabel: String) {
  ACTIVE("ACTIVE", "Active"),
  INACTIVE("INACTIVE", "Inactive"),
  POTENTIALLY_UNINSTALLED("POTENTIALLY_UNINSTALLED", "Potentially Uninstalled"),
  SYNC_PENDING("SYNC_PENDING", "Sync Pending");

  companion object {
    fun fromApi(raw: String?): InstallationStatus =
      entries.firstOrNull { it.apiValue.equals(raw?.trim(), ignoreCase = true) }
        ?: INACTIVE
  }
}

data class LabeledCount(
  val label: String,
  val count: Int,
)

data class DeviceHardwareSnapshot(
  val manufacturer: String,
  val brand: String,
  val model: String,
  val androidVersion: String,
  val androidApiLevel: Int,
  val cpuArchitecture: String,
  val screenResolutionCategory: String,
  val appChannel: String,
  val appVersion: String,
  val buildNumber: Int,
)

data class QueuedAnalyticsEvent(
  val eventName: String,
  val featureArea: String,
  val metadata: Map<String, Any>,
  val clientTimestamp: String,
)

/**
 * Strictly in-memory admin session — never persisted to SharedPreferences or SQLite.
 */
data class AdminSessionState(
  val sessionToken: String,
  val expiresAtMs: Long,
  val absoluteExpiresAtMs: Long,
  val inactivityTimeoutMs: Long,
  val lastActivityMs: Long,
) {
  fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
    if (sessionToken.length < 32) return true
    if (nowMs >= expiresAtMs || nowMs >= absoluteExpiresAtMs) return true
    if (inactivityTimeoutMs > 0 && nowMs - lastActivityMs >= inactivityTimeoutMs) return true
    return false
  }
}

sealed class AdminLoginResult {
  data class Success(val session: AdminSessionState) : AdminLoginResult()
  data class InvalidPasscode(
    val message: String,
    val remainingAttempts: Int? = null,
  ) : AdminLoginResult()
  data class LockedOut(
    val message: String,
    val retryAfterSeconds: Int,
  ) : AdminLoginResult()
  data class Error(val message: String) : AdminLoginResult()
}

data class AdminApiResult<T>(
  val ok: Boolean,
  val data: T? = null,
  val error: String? = null,
  val unauthorized: Boolean = false,
  val backendUnconfigured: Boolean = false,
)

data class InstallationRecord(
  val installationId: String,
  val appChannel: String,
  val appVersion: String,
  val buildNumber: Int,
  val firstInstalledAt: String,
  val lastActiveAt: String,
  val lastSyncAt: String,
  val status: InstallationStatus,
  val androidVersion: String,
  val androidApiLevel: Int,
  val deviceManufacturer: String,
  val deviceBrand: String,
  val deviceModel: String,
  val cpuArchitecture: String,
  val screenCategory: String,
  val updateAvailable: Boolean,
  val locationStatus: LocationAnalyticsStatus,
  val approxCountry: String?,
  val approxState: String?,
  val approxCity: String?,
  val lastLocationUpdatedAt: String?,
  val sessionCount: Int,
) {
  val shortId: String
    get() = if (installationId.length > 10) "${installationId.take(8)}…" else installationId

  val deviceSummary: String
    get() = listOf(deviceManufacturer, deviceModel)
      .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
      .distinct()
      .joinToString(" ")
      .ifBlank { deviceModel.ifBlank { "Unknown Device" } }

  val regionSummary: String
    get() = listOfNotNull(approxCity, approxState, approxCountry)
      .filter { it.isNotBlank() }
      .joinToString(", ")
      .ifBlank { locationStatus.displayLabel }
}

data class ErrorLogRecord(
  val id: String,
  val installationId: String,
  val appChannel: String,
  val appVersion: String,
  val buildNumber: Int,
  val severity: String,
  val errorType: String,
  val errorMessage: String,
  val stackSummary: String?,
  val deviceModel: String,
  val androidVersion: String,
  val occurredAt: String,
)

data class AdminOverviewData(
  val syncedAt: String,
  val totalInstallations: Int,
  val activeInstallations: Int,
  val stableInstallations: Int,
  val betaInstallations: Int,
  val activeDevices: Int,
  val newInstallationsToday: Int,
  val activeToday: Int,
  val activeThisWeek: Int,
  val activeThisMonth: Int,
  val locationEnabledInstallations: Int,
  val uniqueDeviceModels: Int,
  val stableVersion: String,
  val stableBuild: Int,
  val betaVersion: String,
  val betaBuild: Int,
  val stableActive: Int,
  val betaActive: Int,
  val recentInstallations: List<InstallationRecord>,
  val recentErrors: List<ErrorLogRecord>,
)

data class InstallationsPage(
  val syncedAt: String,
  val totalCount: Int,
  val page: Int,
  val pageSize: Int,
  val items: List<InstallationRecord>,
)

data class InstallationVersionEvent(
  val previousVersion: String?,
  val previousBuild: Int?,
  val newVersion: String,
  val newBuild: Int,
  val detectedAt: String,
)

data class InstallationLocationEvent(
  val permissionStatus: LocationAnalyticsStatus,
  val country: String?,
  val stateRegion: String?,
  val cityDistrict: String?,
  val accuracyMeters: Float?,
  val capturedAt: String,
)

data class InstallationActivityEvent(
  val eventName: String,
  val featureArea: String,
  val createdAt: String,
)

data class InstallationDetailData(
  val syncedAt: String,
  val installation: InstallationRecord?,
  val events: List<InstallationActivityEvent>,
  val versionHistory: List<InstallationVersionEvent>,
  val locations: List<InstallationLocationEvent>,
  val errors: List<ErrorLogRecord>,
)

data class DeviceAnalyticsData(
  val syncedAt: String,
  val totalUniqueInstallations: Int,
  val activeCount: Int,
  val inactiveCount: Int,
  val byModel: List<LabeledCount>,
  val byManufacturer: List<LabeledCount>,
  val byAndroidVersion: List<LabeledCount>,
  val byChannel: List<LabeledCount>,
  val byAppVersion: List<LabeledCount>,
  val byArchitecture: List<LabeledCount>,
)

data class LocationClusterPoint(
  val approxLat: Double,
  val approxLng: Double,
  val count: Int,
  val stableCount: Int,
  val betaCount: Int,
  val label: String,
)

data class LocationAnalyticsData(
  val syncedAt: String,
  val permissionBreakdown: List<LabeledCount>,
  val byCountry: List<LabeledCount>,
  val byState: List<LabeledCount>,
  val byCity: List<LabeledCount>,
  val lastLocationUpdate: String?,
  val clusters: List<LocationClusterPoint>,
)

data class ChannelAnalyticsData(
  val syncedAt: String,
  val channel: String,
  val totalInstallations: Int,
  val activeInstallations: Int,
  val newToday: Int,
  val currentVersion: String,
  val latestBuild: Int,
  val updateAdoptionPercent: Int,
  val byVersion: List<LabeledCount>,
  val byBuild: List<LabeledCount>,
  val byDeviceModel: List<LabeledCount>,
  val byAndroidVersion: List<LabeledCount>,
  val byRegion: List<LabeledCount>,
  val errorCount: Int,
  val crashCount: Int,
)

data class DailyAnalyticsPoint(
  val metricDate: String,
  val channel: String,
  val totalInstallations: Int,
  val activeInstallations: Int,
  val newInstallations: Int,
  val returningInstallations: Int,
  val errorCount: Int,
  val crashCount: Int,
)

data class UsageAnalyticsData(
  val syncedAt: String,
  val dau: Int,
  val wau: Int,
  val mau: Int,
  val newInstallations30d: Int,
  val returningInstallations30d: Int,
  val avgSessionsPerInstallation: Double,
  val featureUsage: List<LabeledCount>,
  val dailySeries: List<DailyAnalyticsPoint>,
)

data class ErrorsAnalyticsData(
  val syncedAt: String,
  val crashCount: Int,
  val errorCount: Int,
  val items: List<ErrorLogRecord>,
)

data class RetentionPolicyConfig(
  val analyticsRetentionDays: Int = 180,
  val locationRetentionDays: Int = 90,
  val errorLogRetentionDays: Int = 90,
)

data class AdminAuditLogRecord(
  val id: String,
  val action: String,
  val targetResource: String?,
  val createdAt: String,
)

data class AdminSettingsData(
  val syncedAt: String,
  val retention: RetentionPolicyConfig,
  val auditLogs: List<AdminAuditLogRecord>,
)

data class CsvExportResult(
  val syncedAt: String,
  val rowCount: Int,
  val csvContent: String,
)
