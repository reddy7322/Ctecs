package com.example.admin

import android.os.Build
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

data class RawHttpResponse(
  val code: Int,
  val body: String,
)

/**
 * Injectable transport for Admin Auth & Dashboard API calls (enables deterministic unit tests).
 */
interface AdminApiTransport {
  val isConfigured: Boolean
  suspend fun post(
    functionName: String,
    payload: JSONObject,
    bearerToken: String? = null,
  ): RawHttpResponse
}

/**
 * Default OkHttp transport using ONLY client-safe SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY.
 * Privileged secrets (CTECS_ADMIN_PASSCODE, SUPABASE_SECRET_KEY) never exist on the client.
 */
class OkHttpAdminApiTransport(
  private val supabaseUrl: String = BuildConfig.SUPABASE_URL.trim(),
  private val publishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim(),
) : AdminApiTransport {

  private val client by lazy {
    OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .build()
  }

  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

  override val isConfigured: Boolean
    get() = supabaseUrl.isNotBlank() && publishableKey.isNotBlank()

  override suspend fun post(
    functionName: String,
    payload: JSONObject,
    bearerToken: String?,
  ): RawHttpResponse = withContext(Dispatchers.IO) {
    if (!isConfigured) {
      return@withContext RawHttpResponse(
        code = 503,
        body = """{"ok":false,"error":"Supabase backend is not configured in this build."}""",
      )
    }
    val endpoint = "${supabaseUrl.trimEnd('/')}/functions/v1/$functionName"
    val builder = Request.Builder()
      .url(endpoint)
      .addHeader("apikey", publishableKey)
      .addHeader("Content-Type", "application/json")
    if (!bearerToken.isNullOrBlank()) {
      builder.addHeader("Authorization", "Bearer $bearerToken")
    }
    val request = builder
      .post(payload.toString().toRequestBody(jsonMediaType))
      .build()

    runCatching {
      client.newCall(request).execute().use { resp ->
        RawHttpResponse(resp.code, resp.body?.string().orEmpty())
      }
    }.getOrElse {
      RawHttpResponse(
        code = 0,
        body = """{"ok":false,"error":"Network unavailable. Check internet connection and retry."}""",
      )
    }
  }
}

/**
 * Production Admin Dashboard API client backed strictly by Supabase Edge Functions:
 * - ctecs-admin-auth (passcode-only validation against CTECS_ADMIN_PASSCODE secret)
 * - ctecs-admin-api  (live real-data queries gated by hashed Bearer session token)
 *
 * Security notes:
 * - Passcodes and session tokens are NEVER logged or stored on disk.
 */
class AdminSupabaseClient(
  private val transport: AdminApiTransport = OkHttpAdminApiTransport(),
) {
  val isConfigured: Boolean
    get() = transport.isConfigured

  suspend fun loginWithPasscode(passcode: String): AdminLoginResult {
    val trimmed = passcode.trim()
    if (trimmed.isEmpty()) {
      return AdminLoginResult.InvalidPasscode("Enter the admin passcode.")
    }
    if (!transport.isConfigured) {
      return AdminLoginResult.Error(
        "Supabase backend is not configured in this build. Set SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY in GitHub Actions Secrets."
      )
    }

    val payload = JSONObject().apply {
      put("action", "login")
      put("passcode", trimmed)
      put("device_label", "${Build.MANUFACTURER ?: "Android"} ${Build.MODEL ?: "Device"}".take(64))
    }

    val resp = transport.post("ctecs-admin-auth", payload)
    val json = parseJson(resp.body)
    val errMsg = json.optString("error").ifBlank { "Unable to verify passcode." }

    return when {
      resp.code == 200 && json.optBoolean("ok", false) -> {
        val token = json.optString("session_token")
        if (token.length < 32) {
          AdminLoginResult.Error("Invalid session response from server.")
        } else {
          val now = System.currentTimeMillis()
          val timeoutSec = json.optLong("inactivity_timeout_seconds", 1800L).coerceAtLeast(60L)
          val expiresMs = parseIsoMillis(json.optString("expires_at"), now + timeoutSec * 1000L)
          val absExpiresMs = parseIsoMillis(json.optString("absolute_expires_at"), now + 8L * 3600L * 1000L)
          AdminLoginResult.Success(
            AdminSessionState(
              sessionToken = token,
              expiresAtMs = expiresMs,
              absoluteExpiresAtMs = absExpiresMs,
              inactivityTimeoutMs = timeoutSec * 1000L,
              lastActivityMs = now,
            )
          )
        }
      }
      resp.code == 429 || json.optBoolean("locked", false) -> {
        AdminLoginResult.LockedOut(
          message = errMsg,
          retryAfterSeconds = json.optInt("retry_after_seconds", 900),
        )
      }
      resp.code == 401 -> {
        val remaining = if (json.has("remaining_attempts")) json.optInt("remaining_attempts") else null
        AdminLoginResult.InvalidPasscode(message = errMsg, remainingAttempts = remaining)
      }
      else -> AdminLoginResult.Error(errMsg)
    }
  }

  suspend fun logout(sessionToken: String) {
    if (!transport.isConfigured || sessionToken.length < 32) return
    val payload = JSONObject().apply { put("action", "logout") }
    runCatching { transport.post("ctecs-admin-auth", payload, bearerToken = sessionToken) }
  }

  suspend fun fetchOverview(token: String): AdminApiResult<AdminOverviewData> =
    callAdminApi(token, JSONObject().put("action", "overview")) { json ->
      val m = json.optJSONObject("metrics") ?: JSONObject()
      val r = json.optJSONObject("releases") ?: JSONObject()
      val svb = json.optJSONObject("stable_vs_beta") ?: JSONObject()
      AdminOverviewData(
        syncedAt = json.optString("synced_at"),
        totalInstallations = m.optInt("total_installations"),
        activeInstallations = m.optInt("active_installations"),
        stableInstallations = m.optInt("stable_installations"),
        betaInstallations = m.optInt("beta_installations"),
        activeDevices = m.optInt("active_devices"),
        newInstallationsToday = m.optInt("new_installations_today"),
        activeToday = m.optInt("active_today"),
        activeThisWeek = m.optInt("active_this_week"),
        activeThisMonth = m.optInt("active_this_month"),
        locationEnabledInstallations = m.optInt("location_enabled_installations"),
        uniqueDeviceModels = m.optInt("unique_device_models"),
        stableVersion = r.optString("stable_version", "Unavailable"),
        stableBuild = r.optInt("stable_build"),
        betaVersion = r.optString("beta_version", "Unavailable"),
        betaBuild = r.optInt("beta_build"),
        stableActive = svb.optInt("stable_active"),
        betaActive = svb.optInt("beta_active"),
        recentInstallations = parseInstallations(json.optJSONArray("recent_installations")),
        recentErrors = parseErrors(json.optJSONArray("recent_errors")),
      )
    }

  suspend fun fetchInstallations(
    token: String,
    page: Int = 0,
    pageSize: Int = 25,
    search: String = "",
    channel: String = "",
    status: String = "",
    manufacturer: String = "",
    androidVersion: String = "",
    sortBy: String = "last_active_at",
    sortAsc: Boolean = false,
  ): AdminApiResult<InstallationsPage> {
    val payload = JSONObject().apply {
      put("action", "installations")
      put("page", page)
      put("page_size", pageSize)
      if (search.isNotBlank()) put("search", search.trim())
      if (channel.isNotBlank()) put("channel", channel.trim())
      if (status.isNotBlank()) put("status", status.trim())
      if (manufacturer.isNotBlank()) put("manufacturer", manufacturer.trim())
      if (androidVersion.isNotBlank()) put("android_version", androidVersion.trim())
      put("sort_by", sortBy)
      put("sort_asc", sortAsc)
    }
    return callAdminApi(token, payload) { json ->
      InstallationsPage(
        syncedAt = json.optString("synced_at"),
        totalCount = json.optInt("total_count"),
        page = json.optInt("page"),
        pageSize = json.optInt("page_size", pageSize),
        items = parseInstallations(json.optJSONArray("items")),
      )
    }
  }

  suspend fun fetchInstallationDetail(
    token: String,
    installationId: String,
  ): AdminApiResult<InstallationDetailData> {
    val payload = JSONObject().apply {
      put("action", "installation_detail")
      put("installation_id", installationId)
    }
    return callAdminApi(token, payload) { json ->
      val instObj = json.optJSONObject("installation")
      val eventsArr = json.optJSONArray("events") ?: JSONArray()
      val events = (0 until eventsArr.length()).mapNotNull { idx ->
        eventsArr.optJSONObject(idx)?.let { e ->
          InstallationActivityEvent(
            eventName = e.optString("event_name"),
            featureArea = e.optString("feature_area"),
            createdAt = e.optString("created_at"),
          )
        }
      }
      val verArr = json.optJSONArray("version_history") ?: JSONArray()
      val versions = (0 until verArr.length()).mapNotNull { idx ->
        verArr.optJSONObject(idx)?.let { v ->
          InstallationVersionEvent(
            previousVersion = v.optString("previous_version").takeIf { it.isNotBlank() && it != "null" },
            previousBuild = if (v.isNull("previous_build_number")) null else v.optInt("previous_build_number"),
            newVersion = v.optString("new_version"),
            newBuild = v.optInt("new_build_number"),
            detectedAt = v.optString("detected_at"),
          )
        }
      }
      val locArr = json.optJSONArray("locations") ?: JSONArray()
      val locations = (0 until locArr.length()).mapNotNull { idx ->
        locArr.optJSONObject(idx)?.let { l ->
          InstallationLocationEvent(
            permissionStatus = LocationAnalyticsStatus.fromApi(l.optString("permission_status")),
            country = l.optString("country").takeIf { it.isNotBlank() && it != "null" },
            stateRegion = l.optString("state_region").takeIf { it.isNotBlank() && it != "null" },
            cityDistrict = l.optString("city_district").takeIf { it.isNotBlank() && it != "null" },
            accuracyMeters = if (l.isNull("location_accuracy_meters")) null else l.optDouble("location_accuracy_meters").toFloat(),
            capturedAt = l.optString("captured_at"),
          )
        }
      }
      InstallationDetailData(
        syncedAt = json.optString("synced_at"),
        installation = instObj?.let { parseInstallation(it) },
        events = events,
        versionHistory = versions,
        locations = locations,
        errors = parseErrors(json.optJSONArray("errors")),
      )
    }
  }

  suspend fun fetchDeviceAnalytics(
    token: String,
    channel: String = "",
    status: String = "",
  ): AdminApiResult<DeviceAnalyticsData> {
    val payload = JSONObject().apply {
      put("action", "devices")
      if (channel.isNotBlank()) put("channel", channel)
      if (status.isNotBlank()) put("status", status)
    }
    return callAdminApi(token, payload) { json ->
      DeviceAnalyticsData(
        syncedAt = json.optString("synced_at"),
        totalUniqueInstallations = json.optInt("total_unique_installations"),
        activeCount = json.optInt("active_count"),
        inactiveCount = json.optInt("inactive_count"),
        byModel = parseLabeledCounts(json.optJSONArray("by_model")),
        byManufacturer = parseLabeledCounts(json.optJSONArray("by_manufacturer")),
        byAndroidVersion = parseLabeledCounts(json.optJSONArray("by_android_version")),
        byChannel = parseLabeledCounts(json.optJSONArray("by_channel")),
        byAppVersion = parseLabeledCounts(json.optJSONArray("by_app_version")),
        byArchitecture = parseLabeledCounts(json.optJSONArray("by_architecture")),
      )
    }
  }

  suspend fun fetchLocationAnalytics(
    token: String,
    channel: String = "",
  ): AdminApiResult<LocationAnalyticsData> {
    val payload = JSONObject().apply {
      put("action", "locations")
      if (channel.isNotBlank()) put("channel", channel)
    }
    return callAdminApi(token, payload) { json ->
      val clusterArr = json.optJSONArray("clusters") ?: JSONArray()
      val clusters = (0 until clusterArr.length()).mapNotNull { idx ->
        clusterArr.optJSONObject(idx)?.let { c ->
          LocationClusterPoint(
            approxLat = c.optDouble("lat", 0.0),
            approxLng = c.optDouble("lng", 0.0),
            count = c.optInt("count"),
            stableCount = c.optInt("stable"),
            betaCount = c.optInt("beta"),
            label = c.optString("label", "Region"),
          )
        }
      }
      LocationAnalyticsData(
        syncedAt = json.optString("synced_at"),
        permissionBreakdown = parseLabeledCounts(json.optJSONArray("permission_breakdown")),
        byCountry = parseLabeledCounts(json.optJSONArray("by_country")),
        byState = parseLabeledCounts(json.optJSONArray("by_state")),
        byCity = parseLabeledCounts(json.optJSONArray("by_city")),
        lastLocationUpdate = json.optString("last_location_update").takeIf { it.isNotBlank() && it != "null" },
        clusters = clusters,
      )
    }
  }

  suspend fun fetchChannelAnalytics(
    token: String,
    channel: String,
  ): AdminApiResult<ChannelAnalyticsData> {
    val payload = JSONObject().apply {
      put("action", "channel_analytics")
      put("channel", channel)
    }
    return callAdminApi(token, payload) { json ->
      ChannelAnalyticsData(
        syncedAt = json.optString("synced_at"),
        channel = json.optString("channel", channel),
        totalInstallations = json.optInt("total_installations"),
        activeInstallations = json.optInt("active_installations"),
        newToday = json.optInt("new_today"),
        currentVersion = json.optString("current_version", "Unavailable"),
        latestBuild = json.optInt("latest_build"),
        updateAdoptionPercent = json.optInt("update_adoption_percent"),
        byVersion = parseLabeledCounts(json.optJSONArray("by_version")),
        byBuild = parseLabeledCounts(json.optJSONArray("by_build")),
        byDeviceModel = parseLabeledCounts(json.optJSONArray("by_device_model")),
        byAndroidVersion = parseLabeledCounts(json.optJSONArray("by_android_version")),
        byRegion = parseLabeledCounts(json.optJSONArray("by_region")),
        errorCount = json.optInt("error_count"),
        crashCount = json.optInt("crash_count"),
      )
    }
  }

  suspend fun fetchUsageAnalytics(token: String): AdminApiResult<UsageAnalyticsData> =
    callAdminApi(token, JSONObject().put("action", "usage_analytics")) { json ->
      val dailyArr = json.optJSONArray("daily_series") ?: JSONArray()
      val series = (0 until dailyArr.length()).mapNotNull { idx ->
        dailyArr.optJSONObject(idx)?.let { d ->
          DailyAnalyticsPoint(
            metricDate = d.optString("metric_date"),
            channel = d.optString("app_channel"),
            totalInstallations = d.optInt("total_installations"),
            activeInstallations = d.optInt("active_installations"),
            newInstallations = d.optInt("new_installations"),
            returningInstallations = d.optInt("returning_installations"),
            errorCount = d.optInt("error_count"),
            crashCount = d.optInt("crash_count"),
          )
        }
      }
      UsageAnalyticsData(
        syncedAt = json.optString("synced_at"),
        dau = json.optInt("dau"),
        wau = json.optInt("wau"),
        mau = json.optInt("mau"),
        newInstallations30d = json.optInt("new_installations_30d"),
        returningInstallations30d = json.optInt("returning_installations_30d"),
        avgSessionsPerInstallation = json.optDouble("avg_sessions_per_installation", 0.0),
        featureUsage = parseLabeledCounts(json.optJSONArray("feature_usage")),
        dailySeries = series,
      )
    }

  suspend fun fetchErrors(
    token: String,
    channel: String = "",
    severity: String = "",
  ): AdminApiResult<ErrorsAnalyticsData> {
    val payload = JSONObject().apply {
      put("action", "errors")
      if (channel.isNotBlank()) put("channel", channel)
      if (severity.isNotBlank()) put("severity", severity)
    }
    return callAdminApi(token, payload) { json ->
      ErrorsAnalyticsData(
        syncedAt = json.optString("synced_at"),
        crashCount = json.optInt("crash_count"),
        errorCount = json.optInt("error_count"),
        items = parseErrors(json.optJSONArray("items")),
      )
    }
  }

  suspend fun fetchSettings(token: String): AdminApiResult<AdminSettingsData> =
    callAdminApi(token, JSONObject().put("action", "settings_get")) { json ->
      val ret = json.optJSONObject("retention") ?: JSONObject()
      val auditArr = json.optJSONArray("audit_logs") ?: JSONArray()
      val logs = (0 until auditArr.length()).mapNotNull { idx ->
        auditArr.optJSONObject(idx)?.let { a ->
          AdminAuditLogRecord(
            id = a.optString("id"),
            action = a.optString("action"),
            targetResource = a.optString("target_resource").takeIf { it.isNotBlank() && it != "null" },
            createdAt = a.optString("created_at"),
          )
        }
      }
      AdminSettingsData(
        syncedAt = json.optString("synced_at"),
        retention = RetentionPolicyConfig(
          analyticsRetentionDays = ret.optInt("analytics_retention_days", 180),
          locationRetentionDays = ret.optInt("location_retention_days", 90),
          errorLogRetentionDays = ret.optInt("error_log_retention_days", 90),
        ),
        auditLogs = logs,
      )
    }

  suspend fun updateRetention(
    token: String,
    policy: RetentionPolicyConfig,
  ): AdminApiResult<RetentionPolicyConfig> {
    val payload = JSONObject().apply {
      put("action", "settings_update")
      put("analytics_retention_days", policy.analyticsRetentionDays)
      put("location_retention_days", policy.locationRetentionDays)
      put("error_log_retention_days", policy.errorLogRetentionDays)
    }
    return callAdminApi(token, payload) { json ->
      val ret = json.optJSONObject("retention") ?: JSONObject()
      RetentionPolicyConfig(
        analyticsRetentionDays = ret.optInt("analytics_retention_days", policy.analyticsRetentionDays),
        locationRetentionDays = ret.optInt("location_retention_days", policy.locationRetentionDays),
        errorLogRetentionDays = ret.optInt("error_log_retention_days", policy.errorLogRetentionDays),
      )
    }
  }

  suspend fun runRetentionPurge(token: String): AdminApiResult<String> =
    callAdminApi(token, JSONObject().put("action", "purge_retention")) { json ->
      json.optJSONObject("result")?.toString() ?: "Completed"
    }

  suspend fun exportInstallationsCsv(
    token: String,
    channel: String = "",
  ): AdminApiResult<CsvExportResult> {
    val payload = JSONObject().apply {
      put("action", "export_csv")
      if (channel.isNotBlank()) put("channel", channel)
    }
    return callAdminApi(token, payload) { json ->
      CsvExportResult(
        syncedAt = json.optString("synced_at"),
        rowCount = json.optInt("row_count"),
        csvContent = json.optString("csv"),
      )
    }
  }

  private suspend fun <T> callAdminApi(
    token: String,
    payload: JSONObject,
    parser: (JSONObject) -> T,
  ): AdminApiResult<T> {
    if (!transport.isConfigured) {
      return AdminApiResult(
        ok = false,
        error = "Supabase backend is not configured in this build.",
        backendUnconfigured = true,
      )
    }
    val resp = transport.post("ctecs-admin-api", payload, bearerToken = token)
    val json = parseJson(resp.body)
    if (resp.code == 401) {
      return AdminApiResult(
        ok = false,
        error = json.optString("error").ifBlank { "Admin session expired. Sign in again." },
        unauthorized = true,
      )
    }
    if (resp.code !in 200..299 || !json.optBoolean("ok", false)) {
      return AdminApiResult(
        ok = false,
        error = json.optString("error").ifBlank { "Unable to load live admin analytics (HTTP ${resp.code})." },
      )
    }
    return runCatching { AdminApiResult(ok = true, data = parser(json)) }.getOrElse {
      AdminApiResult(ok = false, error = "Unexpected response structure from admin API.")
    }
  }

  private fun parseJson(raw: String): JSONObject =
    runCatching { JSONObject(raw) }.getOrDefault(JSONObject())

  private fun parseIsoMillis(iso: String?, fallback: Long): Long =
    if (iso.isNullOrBlank()) fallback else runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(fallback)

  private fun parseLabeledCounts(arr: JSONArray?): List<LabeledCount> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { idx ->
      arr.optJSONObject(idx)?.let { obj ->
        LabeledCount(
          label = obj.optString("label", "Unknown"),
          count = obj.optInt("count", 0),
        )
      }
    }
  }

  private fun parseInstallations(arr: JSONArray?): List<InstallationRecord> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { idx ->
      arr.optJSONObject(idx)?.let { parseInstallation(it) }
    }
  }

  private fun parseInstallation(o: JSONObject): InstallationRecord = InstallationRecord(
    installationId = o.optString("installation_id"),
    appChannel = o.optString("app_channel", "stable"),
    appVersion = o.optString("app_version", "1.0"),
    buildNumber = o.optInt("build_number", 0),
    firstInstalledAt = o.optString("first_installed_at"),
    lastActiveAt = o.optString("last_active_at"),
    lastSyncAt = o.optString("last_sync_at"),
    status = InstallationStatus.fromApi(o.optString("installation_status")),
    androidVersion = o.optString("android_version", "Unknown"),
    androidApiLevel = o.optInt("android_api_level", 0),
    deviceManufacturer = o.optString("device_manufacturer", "Unknown"),
    deviceBrand = o.optString("device_brand", "Unknown"),
    deviceModel = o.optString("device_model", "Unknown"),
    cpuArchitecture = o.optString("cpu_architecture", "Unknown"),
    screenCategory = o.optString("screen_resolution_category", "Standard"),
    updateAvailable = o.optBoolean("update_available", false),
    locationStatus = LocationAnalyticsStatus.fromApi(o.optString("location_permission_status")),
    approxCountry = o.optString("approx_country").takeIf { it.isNotBlank() && it != "null" },
    approxState = o.optString("approx_state").takeIf { it.isNotBlank() && it != "null" },
    approxCity = o.optString("approx_city").takeIf { it.isNotBlank() && it != "null" },
    lastLocationUpdatedAt = o.optString("last_location_updated_at").takeIf { it.isNotBlank() && it != "null" },
    sessionCount = o.optInt("session_count", 1),
  )

  private fun parseErrors(arr: JSONArray?): List<ErrorLogRecord> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { idx ->
      arr.optJSONObject(idx)?.let { e ->
        ErrorLogRecord(
          id = e.optString("id"),
          installationId = e.optString("installation_id"),
          appChannel = e.optString("app_channel", "stable"),
          appVersion = e.optString("app_version", "1.0"),
          buildNumber = e.optInt("build_number", 0),
          severity = e.optString("severity", "ERROR"),
          errorType = e.optString("error_type", "Error"),
          errorMessage = e.optString("error_message"),
          stackSummary = e.optString("stack_summary").takeIf { it.isNotBlank() && it != "null" },
          deviceModel = e.optString("device_model", "Unknown"),
          androidVersion = e.optString("android_version", "Unknown"),
          occurredAt = e.optString("occurred_at").ifBlank { e.optString("created_at") },
        )
      }
    }
  }
}
