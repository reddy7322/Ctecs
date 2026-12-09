package com.example.ui.admin

import android.content.Context
import android.os.Environment
import com.example.admin.AdminApiResult
import com.example.admin.AdminLoginResult
import com.example.admin.AdminOverviewData
import com.example.admin.AdminSection
import com.example.admin.AdminSessionState
import com.example.admin.AdminSettingsData
import com.example.admin.AdminSupabaseClient
import com.example.admin.ChannelAnalyticsData
import com.example.admin.DeviceAnalyticsData
import com.example.admin.ErrorsAnalyticsData
import com.example.admin.InstallationDetailData
import com.example.admin.InstallationsPage
import com.example.admin.LocationAnalyticsData
import com.example.admin.RetentionPolicyConfig
import com.example.admin.UsageAnalyticsData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AdminDashboardUiState(
  val isAuthenticated: Boolean = false,
  val isBackendConfigured: Boolean = false,
  val isLoggingIn: Boolean = false,
  val loginError: String? = null,
  val lockoutRemainingSeconds: Int? = null,
  val sessionExpiresAtMs: Long = 0L,
  val activeSection: AdminSection = AdminSection.OVERVIEW,
  val isRefreshing: Boolean = false,
  val statusMessage: String? = null,
  val errorMessage: String? = null,
  val lastSyncedAt: String? = null,
  // Real Supabase datasets
  val overview: AdminOverviewData? = null,
  val installationsPage: InstallationsPage? = null,
  val selectedInstallationDetail: InstallationDetailData? = null,
  val isLoadingDetail: Boolean = false,
  val deviceAnalytics: DeviceAnalyticsData? = null,
  val locationAnalytics: LocationAnalyticsData? = null,
  val stableAnalytics: ChannelAnalyticsData? = null,
  val betaAnalytics: ChannelAnalyticsData? = null,
  val usageAnalytics: UsageAnalyticsData? = null,
  val errorsAnalytics: ErrorsAnalyticsData? = null,
  val adminSettings: AdminSettingsData? = null,
  // Filters & Pagination
  val installSearch: String = "",
  val installChannelFilter: String = "",
  val installStatusFilter: String = "",
  val installSortBy: String = "last_active_at",
  val installPage: Int = 0,
  val deviceChannelFilter: String = "",
  val deviceStatusFilter: String = "",
  val locationChannelFilter: String = "",
  val errorChannelFilter: String = "",
  val errorSeverityFilter: String = "",
  val isExportingCsv: Boolean = false,
  val isSavingSettings: Boolean = false,
)

/**
 * Stateful controller for the standalone CTECS Admin Portal.
 *
 * Security guarantees:
 * - Session token is held strictly in memory (`currentSession`) and NEVER persisted to disk.
 * - Passcode is NEVER stored in state, preferences, or logs.
 * - Automatic inactivity & absolute session expiry clears all memory immediately.
 * - Prevents overlapping concurrent refreshes.
 */
class AdminDashboardController(
  private val client: AdminSupabaseClient = AdminSupabaseClient(),
  private val scope: CoroutineScope,
  private val clock: () -> Long = { System.currentTimeMillis() },
) {
  // Strictly in-memory session token — never persisted
  private var currentSession: AdminSessionState? = null
  private var activeRefreshJob: Job? = null

  private val _uiState = MutableStateFlow(
    AdminDashboardUiState(isBackendConfigured = client.isConfigured)
  )
  val uiState: StateFlow<AdminDashboardUiState> = _uiState.asStateFlow()

  fun loginWithPasscode(passcode: String) {
    if (_uiState.value.isLoggingIn) return
    val trimmed = passcode.trim()
    if (trimmed.isEmpty()) {
      _uiState.update { it.copy(loginError = "Enter the admin passcode.") }
      return
    }
    scope.launch {
      _uiState.update {
        it.copy(isLoggingIn = true, loginError = null, lockoutRemainingSeconds = null)
      }
      when (val result = client.loginWithPasscode(trimmed)) {
        is AdminLoginResult.Success -> {
          currentSession = result.session
          _uiState.update {
            it.copy(
              isAuthenticated = true,
              isLoggingIn = false,
              loginError = null,
              lockoutRemainingSeconds = null,
              sessionExpiresAtMs = result.session.expiresAtMs,
              activeSection = AdminSection.OVERVIEW,
              errorMessage = null,
              statusMessage = null,
            )
          }
          loadSection(AdminSection.OVERVIEW, force = true)
        }
        is AdminLoginResult.InvalidPasscode -> {
          val suffix = result.remainingAttempts?.let { " ($it attempts left)" }.orEmpty()
          _uiState.update {
            it.copy(
              isAuthenticated = false,
              isLoggingIn = false,
              loginError = "${result.message}$suffix",
            )
          }
        }
        is AdminLoginResult.LockedOut -> {
          _uiState.update {
            it.copy(
              isAuthenticated = false,
              isLoggingIn = false,
              loginError = result.message,
              lockoutRemainingSeconds = result.retryAfterSeconds,
            )
          }
        }
        is AdminLoginResult.Error -> {
          _uiState.update {
            it.copy(
              isAuthenticated = false,
              isLoggingIn = false,
              loginError = result.message,
            )
          }
        }
      }
    }
  }

  fun logout(reason: String? = null) {
    val tokenToRevoke = currentSession?.sessionToken
    currentSession = null
    activeRefreshJob?.cancel()
    activeRefreshJob = null
    _uiState.value = AdminDashboardUiState(
      isAuthenticated = false,
      isBackendConfigured = client.isConfigured,
      loginError = reason,
    )
    if (!tokenToRevoke.isNullOrBlank()) {
      scope.launch { client.logout(tokenToRevoke) }
    }
  }

  fun checkSessionExpiry(): Boolean {
    val session = currentSession ?: return false
    if (session.isExpired(clock())) {
      logout("Session expired due to inactivity. Sign in again.")
      return true
    }
    return false
  }

  fun selectSection(section: AdminSection) {
    if (checkSessionExpiry()) return
    touchSessionActivity()
    _uiState.update {
      it.copy(activeSection = section, errorMessage = null, statusMessage = null)
    }
    loadSection(section, force = false)
  }

  fun refreshActiveSection() {
    if (checkSessionExpiry()) return
    touchSessionActivity()
    loadSection(_uiState.value.activeSection, force = true)
  }

  fun updateInstallFilters(
    search: String = _uiState.value.installSearch,
    channel: String = _uiState.value.installChannelFilter,
    status: String = _uiState.value.installStatusFilter,
    sortBy: String = _uiState.value.installSortBy,
    page: Int = 0,
  ) {
    if (checkSessionExpiry()) return
    touchSessionActivity()
    _uiState.update {
      it.copy(
        installSearch = search,
        installChannelFilter = channel,
        installStatusFilter = status,
        installSortBy = sortBy,
        installPage = page.coerceAtLeast(0),
      )
    }
    loadSection(AdminSection.INSTALLATIONS, force = true)
  }

  fun updateDeviceFilters(channel: String, status: String) {
    if (checkSessionExpiry()) return
    touchSessionActivity()
    _uiState.update { it.copy(deviceChannelFilter = channel, deviceStatusFilter = status) }
    loadSection(AdminSection.DEVICES, force = true)
  }

  fun updateLocationChannelFilter(channel: String) {
    if (checkSessionExpiry()) return
    touchSessionActivity()
    _uiState.update { it.copy(locationChannelFilter = channel) }
    loadSection(AdminSection.LOCATIONS, force = true)
  }

  fun updateErrorFilters(channel: String, severity: String) {
    if (checkSessionExpiry()) return
    touchSessionActivity()
    _uiState.update { it.copy(errorChannelFilter = channel, errorSeverityFilter = severity) }
    loadSection(AdminSection.ERRORS_CRASHES, force = true)
  }

  fun openInstallationDetail(installationId: String) {
    val token = requireValidToken() ?: return
    scope.launch {
      _uiState.update { it.copy(isLoadingDetail = true, selectedInstallationDetail = null, errorMessage = null) }
      val res = client.fetchInstallationDetail(token, installationId)
      handleApiResult(res) { detail ->
        _uiState.update { it.copy(isLoadingDetail = false, selectedInstallationDetail = detail) }
      }
      if (!res.ok) {
        _uiState.update { it.copy(isLoadingDetail = false) }
      }
    }
  }

  fun closeInstallationDetail() {
    _uiState.update { it.copy(selectedInstallationDetail = null, isLoadingDetail = false) }
  }

  fun exportInstallationsCsv(context: Context) {
    val token = requireValidToken() ?: return
    if (_uiState.value.isExportingCsv) return
    scope.launch {
      _uiState.update { it.copy(isExportingCsv = true, statusMessage = null, errorMessage = null) }
      val res = client.exportInstallationsCsv(token, _uiState.value.installChannelFilter)
      handleApiResult(res) { export ->
        val savedFile = withContext(Dispatchers.IO) {
          val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
          val exportsDir = File(dir, "ctecs_admin_exports").apply { mkdirs() }
          val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
          val file = File(exportsDir, "ctecs_installations_$stamp.csv")
          file.writeText(export.csvContent)
          file
        }
        _uiState.update {
          it.copy(
            isExportingCsv = false,
            statusMessage = "Exported ${export.rowCount} records to ${savedFile.name}",
          )
        }
      }
      if (!res.ok) {
        _uiState.update { it.copy(isExportingCsv = false) }
      }
    }
  }

  fun saveRetentionPolicy(policy: RetentionPolicyConfig) {
    val token = requireValidToken() ?: return
    if (_uiState.value.isSavingSettings) return
    scope.launch {
      _uiState.update { it.copy(isSavingSettings = true, statusMessage = null, errorMessage = null) }
      val res = client.updateRetention(token, policy)
      handleApiResult(res) { updated ->
        _uiState.update { state ->
          state.copy(
            isSavingSettings = false,
            adminSettings = state.adminSettings?.copy(retention = updated),
            statusMessage = "Retention policy updated.",
          )
        }
        loadSection(AdminSection.ADMIN_SETTINGS, force = true)
      }
      if (!res.ok) {
        _uiState.update { it.copy(isSavingSettings = false) }
      }
    }
  }

  fun triggerRetentionCleanup() {
    val token = requireValidToken() ?: return
    if (_uiState.value.isSavingSettings) return
    scope.launch {
      _uiState.update { it.copy(isSavingSettings = true, statusMessage = null, errorMessage = null) }
      val res = client.runRetentionPurge(token)
      handleApiResult(res) {
        _uiState.update {
          it.copy(isSavingSettings = false, statusMessage = "Retention cleanup executed.")
        }
        loadSection(AdminSection.ADMIN_SETTINGS, force = true)
      }
      if (!res.ok) {
        _uiState.update { it.copy(isSavingSettings = false) }
      }
    }
  }

  fun clearLoginError() {
    _uiState.update { it.copy(loginError = null) }
  }

  private fun loadSection(section: AdminSection, force: Boolean) {
    val token = requireValidToken() ?: return
    val state = _uiState.value
    if (!force && hasCachedData(section, state)) return

    activeRefreshJob?.cancel()
    activeRefreshJob = scope.launch {
      _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
      when (section) {
        AdminSection.OVERVIEW -> {
          handleApiResult(client.fetchOverview(token)) { data ->
            _uiState.update { it.copy(overview = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.INSTALLATIONS -> {
          val s = _uiState.value
          handleApiResult(
            client.fetchInstallations(
              token = token,
              page = s.installPage,
              search = s.installSearch,
              channel = s.installChannelFilter,
              status = s.installStatusFilter,
              sortBy = s.installSortBy,
            )
          ) { data ->
            _uiState.update { it.copy(installationsPage = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.DEVICES -> {
          val s = _uiState.value
          handleApiResult(
            client.fetchDeviceAnalytics(token, s.deviceChannelFilter, s.deviceStatusFilter)
          ) { data ->
            _uiState.update { it.copy(deviceAnalytics = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.LOCATIONS -> {
          val s = _uiState.value
          handleApiResult(client.fetchLocationAnalytics(token, s.locationChannelFilter)) { data ->
            _uiState.update { it.copy(locationAnalytics = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.STABLE_RELEASES -> {
          handleApiResult(client.fetchChannelAnalytics(token, "stable")) { data ->
            _uiState.update { it.copy(stableAnalytics = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.BETA_RELEASES -> {
          handleApiResult(client.fetchChannelAnalytics(token, "beta")) { data ->
            _uiState.update { it.copy(betaAnalytics = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.USAGE_ANALYTICS -> {
          handleApiResult(client.fetchUsageAnalytics(token)) { data ->
            _uiState.update { it.copy(usageAnalytics = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.ERRORS_CRASHES -> {
          val s = _uiState.value
          handleApiResult(client.fetchErrors(token, s.errorChannelFilter, s.errorSeverityFilter)) { data ->
            _uiState.update { it.copy(errorsAnalytics = data, lastSyncedAt = data.syncedAt) }
          }
        }
        AdminSection.ADMIN_SETTINGS -> {
          handleApiResult(client.fetchSettings(token)) { data ->
            _uiState.update { it.copy(adminSettings = data, lastSyncedAt = data.syncedAt) }
          }
        }
      }
      _uiState.update { it.copy(isRefreshing = false) }
    }
  }

  private fun hasCachedData(section: AdminSection, s: AdminDashboardUiState): Boolean = when (section) {
    AdminSection.OVERVIEW -> s.overview != null
    AdminSection.INSTALLATIONS -> s.installationsPage != null
    AdminSection.DEVICES -> s.deviceAnalytics != null
    AdminSection.LOCATIONS -> s.locationAnalytics != null
    AdminSection.STABLE_RELEASES -> s.stableAnalytics != null
    AdminSection.BETA_RELEASES -> s.betaAnalytics != null
    AdminSection.USAGE_ANALYTICS -> s.usageAnalytics != null
    AdminSection.ERRORS_CRASHES -> s.errorsAnalytics != null
    AdminSection.ADMIN_SETTINGS -> s.adminSettings != null
  }

  private fun requireValidToken(): String? {
    val session = currentSession
    if (session == null || session.isExpired(clock())) {
      logout("Admin session expired. Sign in again.")
      return null
    }
    touchSessionActivity()
    return session.sessionToken
  }

  private fun touchSessionActivity() {
    val s = currentSession ?: return
    val now = clock()
    val nextExpiry = minOf(now + s.inactivityTimeoutMs, s.absoluteExpiresAtMs)
    currentSession = s.copy(lastActivityMs = now, expiresAtMs = nextExpiry)
    _uiState.update { it.copy(sessionExpiresAtMs = nextExpiry) }
  }

  private inline fun <T> handleApiResult(result: AdminApiResult<T>, onSuccess: (T) -> Unit) {
    if (result.unauthorized) {
      logout(result.error ?: "Admin session expired. Sign in again.")
      return
    }
    if (result.ok && result.data != null) {
      onSuccess(result.data)
    } else {
      _uiState.update {
        it.copy(errorMessage = result.error ?: "Unable to fetch live analytics.")
      }
    }
  }
}
