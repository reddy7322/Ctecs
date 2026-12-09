package com.example.admin

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.round

/**
 * Transport abstraction for anonymous telemetry ingestion (allows clean unit testing).
 */
fun interface TelemetryTransport {
  suspend fun postTelemetry(payload: JSONObject): Boolean
}

/**
 * Privacy-first anonymous CTECS installation, device model, and permission-based coarse
 * location analytics tracker.
 *
 * Guarantees:
 * - Zero user registration or accounts for normal CTECS users.
 * - Generates ONE random UUID on first launch, stored in app-private storage, reused across launches.
 * - Never collects IMEI, hardware serials, contacts, camera media, gallery items, GPS route
 *   histories, survey/DPR data, or private project contents.
 * - Foreground-only coarse location (~1.1 km rounded) gated by explicit user consent AND OS
 *   location permission; never blocks normal app functionality if denied.
 * - Supports revoking consent and deleting saved analytics location records.
 */
class AnonymousInstallationTracker(
  private val context: Context,
  private val supabaseUrl: String = BuildConfig.SUPABASE_URL.trim(),
  private val publishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim(),
  private val transportOverride: TelemetryTransport? = null,
) {
  companion object {
    private const val PREFS_NAME = "ctecs_anon_install_prefs"
    private const val KEY_INSTALLATION_ID = "installation_id"
    private const val KEY_LOCATION_CONSENT = "analytics_location_consent"
    private const val KEY_LAST_LOCATION_SYNC_MS = "last_location_sync_ms"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_QUEUED_EVENTS = "queued_events_json"
    private const val MAX_QUEUED_EVENTS = 50
    private const val LOCATION_SYNC_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours foreground throttle

    val ALLOWED_EVENT_NAMES: Set<String> = setOf(
      "app_launch",
      "session_start",
      "session_end",
      "tab_home",
      "tab_camera",
      "tab_photos",
      "tab_routes",
      "tab_survey",
      "tab_tools",
      "tab_notes",
      "tab_weather",
      "tab_settings",
      "tab_projects",
      "update_checked",
      "update_available",
      "location_permission_granted",
      "location_permission_denied",
      "location_permission_revoked",
    )

    val FORBIDDEN_METADATA_KEYS: Set<String> = setOf(
      "imei", "serial", "phone", "email", "contacts", "passcode", "password", "token",
      "project_data", "route_points", "kmz", "dpr", "survey_points", "photo", "video", "gallery",
    )

    /**
     * Rounds coordinates to 2 decimal places (~1.1 km coarse grid) before leaving the device.
     */
    fun coarsenCoordinate(value: Double): Double = round(value * 100.0) / 100.0

    fun sanitizeMetadata(raw: Map<String, Any>): JSONObject {
      val json = JSONObject()
      raw.entries.take(10).forEach { (k, v) ->
        val key = k.trim().lowercase(Locale.US).take(32)
        if (key.isNotEmpty() && key !in FORBIDDEN_METADATA_KEYS) {
          when (v) {
            is String -> json.put(key, v.trim().take(100))
            is Number -> json.put(key, v)
            is Boolean -> json.put(key, v)
          }
        }
      }
      return json
    }

    fun normalizeChannel(raw: String?): String =
      if (raw?.trim()?.equals("beta", ignoreCase = true) == true) "beta" else "stable"
  }

  private val prefs by lazy {
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  }

  private val httpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(12, TimeUnit.SECONDS)
      .writeTimeout(12, TimeUnit.SECONDS)
      .build()
  }

  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

  val isBackendConfigured: Boolean
    get() = transportOverride != null || (supabaseUrl.isNotBlank() && publishableKey.isNotBlank())

  /**
   * Returns the persistent random anonymous installation UUID, generating it once on first launch.
   */
  @Synchronized
  fun getOrCreateInstallationId(): String {
    val existing = prefs.getString(KEY_INSTALLATION_ID, null)?.trim().orEmpty()
    if (existing.length in 16..64) return existing
    val generated = UUID.randomUUID().toString()
    prefs.edit().putString(KEY_INSTALLATION_ID, generated).apply()
    return generated
  }

  fun isLocationAnalyticsConsentGranted(): Boolean =
    prefs.getBoolean(KEY_LOCATION_CONSENT, false)

  fun setLocationAnalyticsConsent(granted: Boolean) {
    prefs.edit().putBoolean(KEY_LOCATION_CONSENT, granted).apply()
    if (!granted) {
      prefs.edit().remove(KEY_LAST_LOCATION_SYNC_MS).apply()
    }
  }

  fun hasOsLocationPermission(): Boolean {
    val coarse = ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    val fine = ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    return coarse || fine
  }

  fun resolveLocationStatus(locationObtained: Boolean = false): LocationAnalyticsStatus {
    if (!isLocationAnalyticsConsentGranted() || !hasOsLocationPermission()) {
      return LocationAnalyticsStatus.LOCATION_PERMISSION_DENIED
    }
    return if (locationObtained) {
      LocationAnalyticsStatus.LOCATION_ENABLED
    } else {
      val lastSync = prefs.getLong(KEY_LAST_LOCATION_SYNC_MS, 0L)
      if (lastSync > 0L) LocationAnalyticsStatus.LOCATION_ENABLED else LocationAnalyticsStatus.LOCATION_NOT_UPDATED
    }
  }

  fun collectDeviceSnapshot(): DeviceHardwareSnapshot {
    val metrics = context.resources.displayMetrics
    val minDp = (minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density.coerceAtLeast(1f)).toInt()
    val screenCategory = when {
      minDp >= 600 -> "Tablet"
      minDp >= 410 -> "Large Phone"
      minDp >= 360 -> "Standard Phone"
      else -> "Compact Phone"
    }
    val cpuArch = Build.SUPPORTED_ABIS.firstOrNull()?.take(32) ?: "Unknown"
    return DeviceHardwareSnapshot(
      manufacturer = (Build.MANUFACTURER ?: "Unknown").trim().take(64).ifBlank { "Unknown" },
      brand = (Build.BRAND ?: "Unknown").trim().take(64).ifBlank { "Unknown" },
      model = (Build.MODEL ?: "Unknown").trim().take(64).ifBlank { "Unknown" },
      androidVersion = (Build.VERSION.RELEASE ?: "Unknown").trim().take(32).ifBlank { "Unknown" },
      androidApiLevel = Build.VERSION.SDK_INT,
      cpuArchitecture = cpuArch,
      screenResolutionCategory = screenCategory,
      appChannel = normalizeChannel(BuildConfig.BUILD_CHANNEL),
      appVersion = BuildConfig.VERSION_NAME.ifBlank { "1.0" },
      buildNumber = BuildConfig.VERSION_CODE,
    )
  }

  /**
   * Registers or refreshes the anonymous installation heartbeat on foreground app launch
   * and flushes any queued offline privacy-safe usage events.
   */
  suspend fun syncForegroundLaunch(updateAvailable: Boolean = false): Boolean {
    val installId = getOrCreateInstallationId()
    val snap = collectDeviceSnapshot()
    val locStatus = resolveLocationStatus()

    val payload = JSONObject().apply {
      put("action", "register_heartbeat")
      put("installation_id", installId)
      put("app_channel", snap.appChannel)
      put("app_version", snap.appVersion)
      put("build_number", snap.buildNumber)
      put("android_version", snap.androidVersion)
      put("android_api_level", snap.androidApiLevel)
      put("device_manufacturer", snap.manufacturer)
      put("device_brand", snap.brand)
      put("device_model", snap.model)
      put("cpu_architecture", snap.cpuArchitecture)
      put("screen_resolution_category", snap.screenResolutionCategory)
      put("update_available", updateAvailable)
      put("location_permission_status", locStatus.apiValue)
      put("is_new_session", true)
    }

    val ok = sendPayload(payload)
    if (ok) {
      prefs.edit().putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis()).apply()
      flushQueuedEvents()
    }
    return ok
  }

  /**
   * Captures a single foreground coarse location snapshot when BOTH user consent and OS
   * location permission are granted, respecting the 6-hour minimum interval.
   */
  @SuppressLint("MissingPermission")
  suspend fun syncForegroundCoarseLocationIfPermitted(force: Boolean = false): LocationAnalyticsStatus {
    val installId = getOrCreateInstallationId()
    val snap = collectDeviceSnapshot()

    if (!isLocationAnalyticsConsentGranted() || !hasOsLocationPermission()) {
      sendLocationStatusOnly(installId, snap, LocationAnalyticsStatus.LOCATION_PERMISSION_DENIED)
      return LocationAnalyticsStatus.LOCATION_PERMISSION_DENIED
    }

    val now = System.currentTimeMillis()
    val lastSync = prefs.getLong(KEY_LAST_LOCATION_SYNC_MS, 0L)
    if (!force && lastSync > 0L && now - lastSync < LOCATION_SYNC_INTERVAL_MS) {
      return LocationAnalyticsStatus.LOCATION_ENABLED
    }

    val lastLoc = fetchLastKnownLocationSafely()
    if (lastLoc == null) {
      sendLocationStatusOnly(installId, snap, LocationAnalyticsStatus.LOCATION_UNAVAILABLE)
      return LocationAnalyticsStatus.LOCATION_UNAVAILABLE
    }

    val coarseLat = coarsenCoordinate(lastLoc.latitude)
    val coarseLng = coarsenCoordinate(lastLoc.longitude)
    val geo = reverseGeocodeCoarseRegion(coarseLat, coarseLng)

    val payload = JSONObject().apply {
      put("action", "log_location")
      put("installation_id", installId)
      put("app_channel", snap.appChannel)
      put("app_version", snap.appVersion)
      put("build_number", snap.buildNumber)
      put("permission_status", LocationAnalyticsStatus.LOCATION_ENABLED.apiValue)
      if (!geo.country.isNullOrBlank()) put("country", geo.country)
      if (!geo.stateRegion.isNullOrBlank()) put("state_region", geo.stateRegion)
      if (!geo.cityDistrict.isNullOrBlank()) put("city_district", geo.cityDistrict)
      put("approx_latitude", coarseLat)
      put("approx_longitude", coarseLng)
      put("location_accuracy_meters", maxOf(lastLoc.accuracy.toDouble(), 1000.0))
    }

    val ok = sendPayload(payload)
    if (ok) {
      prefs.edit().putLong(KEY_LAST_LOCATION_SYNC_MS, now).apply()
      return LocationAnalyticsStatus.LOCATION_ENABLED
    }
    return LocationAnalyticsStatus.LOCATION_NOT_UPDATED
  }

  /**
   * Revokes analytics location consent and requests immediate deletion of stored location records
   * for this anonymous installation ID.
   */
  suspend fun revokeLocationConsentAndDeleteRecords(): Boolean {
    setLocationAnalyticsConsent(false)
    val installId = getOrCreateInstallationId()
    val snap = collectDeviceSnapshot()
    val payload = JSONObject().apply {
      put("action", "delete_installation_location")
      put("installation_id", installId)
      put("app_channel", snap.appChannel)
      put("app_version", snap.appVersion)
      put("build_number", snap.buildNumber)
    }
    return sendPayload(payload)
  }

  /**
   * Queues a privacy-safe event (strictly allowlisted, forbidden keys stripped) and attempts flush.
   */
  suspend fun trackSafeEvent(
    eventName: String,
    featureArea: String = "general",
    metadata: Map<String, Any> = emptyMap(),
  ): Boolean {
    val cleanName = eventName.trim().lowercase(Locale.US)
    if (cleanName !in ALLOWED_EVENT_NAMES) return false

    val eventObj = JSONObject().apply {
      put("event_name", cleanName)
      put("feature_area", featureArea.trim().lowercase(Locale.US).take(32).ifBlank { "general" })
      put("metadata", sanitizeMetadata(metadata))
      put("client_timestamp", Instant.now().toString())
    }
    enqueueEvent(eventObj)
    return flushQueuedEvents()
  }

  fun getQueuedEventCount(): Int {
    val raw = prefs.getString(KEY_QUEUED_EVENTS, null) ?: return 0
    return runCatching { JSONArray(raw).length() }.getOrDefault(0)
  }

  suspend fun flushQueuedEvents(): Boolean {
    val raw = prefs.getString(KEY_QUEUED_EVENTS, null) ?: return true
    val queue = runCatching { JSONArray(raw) }.getOrNull() ?: return true
    if (queue.length() == 0) return true

    val installId = getOrCreateInstallationId()
    val snap = collectDeviceSnapshot()
    val batch = JSONArray()
    val sendCount = minOf(queue.length(), 30)
    for (i in 0 until sendCount) {
      batch.put(queue.getJSONObject(i))
    }

    val payload = JSONObject().apply {
      put("action", "log_events")
      put("installation_id", installId)
      put("app_channel", snap.appChannel)
      put("app_version", snap.appVersion)
      put("build_number", snap.buildNumber)
      put("events", batch)
    }

    val ok = sendPayload(payload)
    if (ok) {
      val remaining = JSONArray()
      for (i in sendCount until queue.length()) {
        remaining.put(queue.getJSONObject(i))
      }
      prefs.edit().putString(KEY_QUEUED_EVENTS, remaining.toString()).apply()
    }
    return ok
  }

  /**
   * Logs sanitized, non-PII application errors/crashes for release health monitoring.
   */
  suspend fun logSanitizedError(
    severity: String,
    errorType: String,
    errorMessage: String,
    stackSummary: String? = null,
  ): Boolean {
    val installId = getOrCreateInstallationId()
    val snap = collectDeviceSnapshot()
    val cleanSeverity = when (severity.trim().uppercase(Locale.US)) {
      "WARNING", "ERROR", "CRASH" -> severity.trim().uppercase(Locale.US)
      else -> "ERROR"
    }
    val payload = JSONObject().apply {
      put("action", "log_error")
      put("installation_id", installId)
      put("app_channel", snap.appChannel)
      put("app_version", snap.appVersion)
      put("build_number", snap.buildNumber)
      put("severity", cleanSeverity)
      put("error_type", errorType.trim().take(80).ifBlank { "RuntimeException" })
      put("error_message", errorMessage.trim().take(240).ifBlank { "Application error" })
      if (!stackSummary.isNullOrBlank()) {
        put("stack_summary", stackSummary.trim().take(600))
      }
      put("device_model", snap.model)
      put("android_version", snap.androidVersion)
    }
    return sendPayload(payload)
  }

  private suspend fun sendLocationStatusOnly(
    installId: String,
    snap: DeviceHardwareSnapshot,
    status: LocationAnalyticsStatus,
  ) {
    val payload = JSONObject().apply {
      put("action", "log_location")
      put("installation_id", installId)
      put("app_channel", snap.appChannel)
      put("app_version", snap.appVersion)
      put("build_number", snap.buildNumber)
      put("permission_status", status.apiValue)
    }
    sendPayload(payload)
  }

  @Synchronized
  private fun enqueueEvent(event: JSONObject) {
    val raw = prefs.getString(KEY_QUEUED_EVENTS, null)
    val existing = if (raw.isNullOrBlank()) JSONArray() else runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    existing.put(event)
    val trimmed = JSONArray()
    val start = maxOf(0, existing.length() - MAX_QUEUED_EVENTS)
    for (i in start until existing.length()) {
      trimmed.put(existing.getJSONObject(i))
    }
    prefs.edit().putString(KEY_QUEUED_EVENTS, trimmed.toString()).apply()
  }

  private data class CoarseRegion(
    val country: String? = null,
    val stateRegion: String? = null,
    val cityDistrict: String? = null,
  )

  @Suppress("DEPRECATION")
  private suspend fun reverseGeocodeCoarseRegion(lat: Double, lng: Double): CoarseRegion =
    withContext(Dispatchers.IO) {
      runCatching {
        if (!Geocoder.isPresent()) return@runCatching CoarseRegion()
        val geocoder = Geocoder(context, Locale.getDefault())
        val addresses = geocoder.getFromLocation(lat, lng, 1)
        val addr = addresses?.firstOrNull() ?: return@runCatching CoarseRegion()
        CoarseRegion(
          country = addr.countryName?.trim()?.take(64),
          stateRegion = addr.adminArea?.trim()?.take(64),
          cityDistrict = (addr.locality ?: addr.subAdminArea)?.trim()?.take(64),
        )
      }.getOrDefault(CoarseRegion())
    }

  @SuppressLint("MissingPermission")
  private suspend fun fetchLastKnownLocationSafely(): android.location.Location? =
    withContext(Dispatchers.IO) {
      runCatching {
        val fused = LocationServices.getFusedLocationProviderClient(context)
        suspendCancellableCoroutine { cont ->
          fused.lastLocation
            .addOnSuccessListener { loc ->
              if (cont.isActive) cont.resume(loc)
            }
            .addOnFailureListener {
              if (cont.isActive) cont.resume(null)
            }
        }
      }.getOrNull()
    }

  private suspend fun sendPayload(payload: JSONObject): Boolean {
    transportOverride?.let { return runCatching { it.postTelemetry(payload) }.getOrDefault(false) }
    if (supabaseUrl.isBlank() || publishableKey.isBlank()) return false

    return withContext(Dispatchers.IO) {
      runCatching {
        val endpoint = "${supabaseUrl.trimEnd('/')}/functions/v1/ctecs-telemetry-ingest"
        val request = Request.Builder()
          .url(endpoint)
          .addHeader("apikey", publishableKey)
          .addHeader("Content-Type", "application/json")
          .post(payload.toString().toRequestBody(jsonMediaType))
          .build()
        httpClient.newCall(request).execute().use { response ->
          response.isSuccessful
        }
      }.getOrDefault(false)
    }
  }
}
