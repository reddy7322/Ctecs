package com.example.admin

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.update.AppReleaseChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

data class TelemetryHttpResult(
    val statusCode: Int,
    val body: String
) {
    val isSuccess: Boolean get() = statusCode in 200..299
}

interface TelemetryTransport {
    suspend fun post(url: String, publishableKey: String, jsonBody: String): TelemetryHttpResult
}

class OkHttpTelemetryTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) : TelemetryTransport {
    override suspend fun post(
        url: String,
        publishableKey: String,
        jsonBody: String
    ): TelemetryHttpResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("apikey", publishableKey)
            .build()

        client.newCall(request).execute().use { response ->
            TelemetryHttpResult(
                statusCode = response.code,
                body = response.body?.string().orEmpty()
            )
        }
    }
}

data class ForegroundLocationSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
    val approximateLocation: String? = null,
    val capturedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Privacy-preserving CTECS installation & transparent permission-based location telemetry manager.
 *
 * Privacy & Security Guarantees:
 * - Uses only a randomly generated per-install UUID and per-install secret write token.
 * - Never reads or transmits IMEI, phone number, SIM serial, Android ID, or advertising IDs.
 * - Never performs continuous background location tracking or fabricates/infers location.
 * - Only captures and transmits foreground/on-demand coordinates when the user explicitly opts in
 *   AND OS location permission is granted; supports one-tap local + server deletion.
 * - Queues payloads offline and retries safely with idempotent event_id deduplication.
 */
class InstallationTelemetryManager(
    private val context: Context,
    private val transport: TelemetryTransport = OkHttpTelemetryTransport(),
    private val endpointUrlProvider: () -> String = { SupabaseConfig.telemetryFunctionUrl },
    private val publishableKeyProvider: () -> String = { SupabaseConfig.publishableKey },
    private val appVersionProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val appVersionCodeProvider: () -> Int = { BuildConfig.VERSION_CODE },
    private val channelProvider: () -> AppReleaseChannel = { AppReleaseChannel.current() },
    private val clockProvider: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        private const val PREFS_NAME = "ctecs_installation_telemetry"
        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_INSTALL_TOKEN = "install_token"
        private const val KEY_INSTALLED_AT_ISO = "installed_at_iso"
        private const val KEY_LAST_SYNCED_AT_MS = "last_synced_at_ms"
        private const val KEY_LAST_SYNCED_AT_ISO = "last_synced_at_iso"
        private const val KEY_LAST_SYNCED_VERSION = "last_synced_version"
        private const val KEY_LAST_SYNCED_CHANNEL = "last_synced_channel"
        private const val KEY_OFFLINE_QUEUE = "offline_queue_json"
        private const val KEY_LOCATION_OPT_IN = "location_opt_in"
        private const val KEY_LOCATION_RETENTION_DAYS = "location_retention_days"
        private const val KEY_LAST_LOC_CAPTURED_ISO = "last_loc_captured_iso"
        private const val KEY_LAST_LOC_APPROX = "last_loc_approx"
        private const val KEY_HAS_SERVER_LOC = "has_server_loc"

        const val DEFAULT_HEARTBEAT_THROTTLE_MS = 15L * 60L * 1000L // 15 minutes
        private const val MAX_OFFLINE_QUEUE_ITEMS = 20
        const val DEFAULT_RETENTION_DAYS = 30
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val syncMutex = Mutex()

    private val _syncStatus = MutableStateFlow(buildSyncStatus(lastError = null))
    val syncStatus: StateFlow<TelemetrySyncStatus> = _syncStatus.asStateFlow()

    private val _locationPrivacyState = MutableStateFlow(buildLocationPrivacyState())
    val locationPrivacyState: StateFlow<LocationTrackingPrivacyState> =
        _locationPrivacyState.asStateFlow()

    fun getOrCreateInstallationId(): String {
        val existing = prefs.getString(KEY_INSTALLATION_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        val nowIso = formatIsoUtc(clockProvider())
        prefs.edit()
            .putString(KEY_INSTALLATION_ID, created)
            .putString(KEY_INSTALLED_AT_ISO, nowIso)
            .apply()
        return created
    }

    private fun getOrCreateInstallToken(): String {
        val existing = prefs.getString(KEY_INSTALL_TOKEN, null)
        if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val created = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
        prefs.edit().putString(KEY_INSTALL_TOKEN, created).apply()
        return created
    }

    private fun getInstalledAtIso(): String {
        val existing = prefs.getString(KEY_INSTALLED_AT_ISO, null)
        if (!existing.isNullOrBlank()) return existing
        val nowIso = formatIsoUtc(clockProvider())
        prefs.edit().putString(KEY_INSTALLED_AT_ISO, nowIso).apply()
        return nowIso
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun refreshPermissionState() {
        _locationPrivacyState.value = buildLocationPrivacyState(
            isSyncing = _locationPrivacyState.value.isSyncing,
            statusMessage = _locationPrivacyState.value.statusMessage
        )
    }

    fun setLocationOptIn(
        enabled: Boolean,
        retentionDays: Int = prefs.getInt(KEY_LOCATION_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)
    ) {
        val clampedDays = retentionDays.coerceIn(1, 365)
        prefs.edit()
            .putBoolean(KEY_LOCATION_OPT_IN, enabled)
            .putInt(KEY_LOCATION_RETENTION_DAYS, clampedDays)
            .apply()

        _locationPrivacyState.value = buildLocationPrivacyState(
            statusMessage = if (enabled) {
                "Optional foreground location enabled (${clampedDays}d retention)."
            } else {
                "Location sharing disabled. Installation tracking continues without location."
            }
        )
    }

    fun updateRetentionDays(days: Int) {
        val clamped = days.coerceIn(1, 365)
        prefs.edit().putInt(KEY_LOCATION_RETENTION_DAYS, clamped).apply()
        _locationPrivacyState.value = buildLocationPrivacyState(
            statusMessage = "Location retention set to $clamped days."
        )
    }

    suspend fun syncInstallation(
        force: Boolean = false,
        optionalForegroundLocation: ForegroundLocationSample? = null
    ): Boolean = syncMutex.withLock {
        val installId = getOrCreateInstallationId()
        val installToken = getOrCreateInstallToken()
        val installedAtIso = getInstalledAtIso()
        val currentVersion = appVersionProvider().ifBlank { "1.0" }
        val currentVersionCode = appVersionCodeProvider().coerceAtLeast(0)
        val currentChannel = channelProvider().key
        val nowMs = clockProvider()
        val nowIso = formatIsoUtc(nowMs)

        val lastSyncedMs = prefs.getLong(KEY_LAST_SYNCED_AT_MS, 0L)
        val lastSyncedVersion = prefs.getString(KEY_LAST_SYNCED_VERSION, null)
        val lastSyncedChannel = prefs.getString(KEY_LAST_SYNCED_CHANNEL, null)
        val hasNeverSynced = lastSyncedMs == 0L
        val versionOrChannelChanged =
            lastSyncedVersion != currentVersion || lastSyncedChannel != currentChannel
        val hasValidOptInLocation = optionalForegroundLocation != null &&
            prefs.getBoolean(KEY_LOCATION_OPT_IN, false) &&
            hasLocationPermission() &&
            isValidCoordinates(optionalForegroundLocation.latitude, optionalForegroundLocation.longitude)

        val queuedBefore = readQueue()

        val shouldEnqueueNewEvent = force ||
            hasNeverSynced ||
            versionOrChannelChanged ||
            hasValidOptInLocation ||
            (nowMs - lastSyncedMs) >= DEFAULT_HEARTBEAT_THROTTLE_MS

        val queueToProcess = queuedBefore.toMutableList()
        if (shouldEnqueueNewEvent) {
            val payload = buildSyncPayload(
                installationId = installId,
                installToken = installToken,
                installedAtIso = installedAtIso,
                lastActiveAtIso = nowIso,
                appVersion = currentVersion,
                appVersionCode = currentVersionCode,
                releaseChannel = currentChannel,
                locationSample = if (hasValidOptInLocation) optionalForegroundLocation else null
            )
            val existingSyncIdx = queueToProcess.indexOfLast {
                it.optString("action") == "sync_installation" &&
                    it.optString("app_version") == currentVersion &&
                    it.optString("release_channel") == currentChannel &&
                    !it.has("location")
            }
            if (existingSyncIdx >= 0 && !hasValidOptInLocation) {
                val stableEventId = queueToProcess[existingSyncIdx].optString("event_id")
                if (stableEventId.isNotBlank()) {
                    payload.put("event_id", stableEventId)
                }
                queueToProcess[existingSyncIdx] = payload
            } else {
                queueToProcess.add(payload)
            }
            while (queueToProcess.size > MAX_OFFLINE_QUEUE_ITEMS) {
                queueToProcess.removeAt(0)
            }
            saveQueue(queueToProcess)
        }

        if (queueToProcess.isEmpty()) {
            _syncStatus.value = buildSyncStatus(lastError = null)
            return true
        }

        val publishableKey = publishableKeyProvider().trim()
        val endpointUrl = endpointUrlProvider().trim()
        if (publishableKey.isBlank() || !endpointUrl.startsWith("https://")) {
            _syncStatus.value = buildSyncStatus(
                lastError = "Supabase client key not configured; queued offline."
            )
            return false
        }

        return flushQueueLocked(endpointUrl, publishableKey, currentVersion, currentChannel, nowMs)
    }

    suspend fun deleteStoredLocation(): Boolean = syncMutex.withLock {
        _locationPrivacyState.value = _locationPrivacyState.value.copy(
            isSyncing = true,
            statusMessage = "Removing stored location data..."
        )
        val installId = getOrCreateInstallationId()
        val installToken = getOrCreateInstallToken()
        val nowMs = clockProvider()

        prefs.edit()
            .remove(KEY_LAST_LOC_CAPTURED_ISO)
            .remove(KEY_LAST_LOC_APPROX)
            .putBoolean(KEY_HAS_SERVER_LOC, false)
            .apply()

        val deletePayload = JSONObject().apply {
            put("action", "delete_location")
            put("installation_id", installId)
            put("install_token", installToken)
            put("event_id", UUID.randomUUID().toString())
        }

        val queue = readQueue().map { item ->
            if (item.optString("action") == "sync_installation" && item.has("location")) {
                JSONObject(item.toString()).apply { remove("location") }
            } else {
                item
            }
        }.toMutableList()
        queue.add(deletePayload)
        saveQueue(queue)

        val publishableKey = publishableKeyProvider().trim()
        val endpointUrl = endpointUrlProvider().trim()
        val ok = if (publishableKey.isNotBlank() && endpointUrl.startsWith("https://")) {
            flushQueueLocked(
                endpointUrl = endpointUrl,
                publishableKey = publishableKey,
                currentVersion = appVersionProvider().ifBlank { "1.0" },
                currentChannel = channelProvider().key,
                nowMs = nowMs
            )
        } else {
            false
        }

        _locationPrivacyState.value = buildLocationPrivacyState(
            isSyncing = false,
            statusMessage = if (ok) {
                "Stored location deleted from device and server."
            } else {
                "Location cleared locally; server deletion queued for next connection."
            }
        )
        ok
    }

    fun getPendingQueueSize(): Int = readQueue().size

    private suspend fun flushQueueLocked(
        endpointUrl: String,
        publishableKey: String,
        currentVersion: String,
        currentChannel: String,
        nowMs: Long
    ): Boolean {
        val remaining = readQueue().toMutableList()
        var lastError: String? = null
        var anySynced = false

        while (remaining.isNotEmpty()) {
            val item = remaining.first()
            val result = runCatching {
                transport.post(endpointUrl, publishableKey, item.toString())
            }.getOrElse { ex ->
                lastError = ex.message ?: "Network unavailable"
                break
            }

            if (result.isSuccess) {
                remaining.removeAt(0)
                anySynced = true
                if (item.optString("action") == "sync_installation") {
                    val syncedIso = runCatching {
                        JSONObject(result.body).optString("synced_at")
                    }.getOrDefault("").ifBlank { formatIsoUtc(nowMs) }

                    val editor = prefs.edit()
                        .putLong(KEY_LAST_SYNCED_AT_MS, nowMs)
                        .putString(KEY_LAST_SYNCED_AT_ISO, syncedIso)
                        .putString(KEY_LAST_SYNCED_VERSION, item.optString("app_version", currentVersion))
                        .putString(KEY_LAST_SYNCED_CHANNEL, item.optString("release_channel", currentChannel))

                    val locObj = item.optJSONObject("location")
                    if (locObj != null && locObj.optBoolean("consent_granted", false)) {
                        editor.putString(KEY_LAST_LOC_CAPTURED_ISO, locObj.optString("captured_at", syncedIso))
                        val approx = locObj.optString("approximate_location", "")
                        if (approx.isNotBlank()) {
                            editor.putString(KEY_LAST_LOC_APPROX, approx)
                        }
                        editor.putBoolean(KEY_HAS_SERVER_LOC, true)
                    }
                    editor.apply()
                }
            } else if (result.statusCode in 400..499 && result.statusCode != 429) {
                remaining.removeAt(0)
                lastError = "Server rejected telemetry payload (HTTP ${result.statusCode})"
            } else {
                lastError = "Sync deferred (HTTP ${result.statusCode})"
                break
            }
        }

        saveQueue(remaining)
        _syncStatus.value = buildSyncStatus(lastError = lastError)
        _locationPrivacyState.value = buildLocationPrivacyState(
            isSyncing = false,
            statusMessage = _locationPrivacyState.value.statusMessage
        )
        return remaining.isEmpty() && (anySynced || lastError == null)
    }

    private fun buildSyncPayload(
        installationId: String,
        installToken: String,
        installedAtIso: String,
        lastActiveAtIso: String,
        appVersion: String,
        appVersionCode: Int,
        releaseChannel: String,
        locationSample: ForegroundLocationSample?
    ): JSONObject {
        return JSONObject().apply {
            put("action", "sync_installation")
            put("event_id", UUID.randomUUID().toString())
            put("installation_id", installationId)
            put("install_token", installToken)
            put("app_version", appVersion)
            put("app_version_code", appVersionCode)
            put("release_channel", releaseChannel)
            put("installed_at", installedAtIso)
            put("last_active_at", lastActiveAtIso)
            put("device_manufacturer", Build.MANUFACTURER.orEmpty().ifBlank { "Unknown" })
            put("device_model", Build.MODEL.orEmpty().ifBlank { "Unknown" })
            put("android_version", Build.VERSION.RELEASE.orEmpty().ifBlank { "Unknown" })
            put("android_sdk_int", Build.VERSION.SDK_INT)

            if (locationSample != null) {
                val retentionDays = prefs.getInt(KEY_LOCATION_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)
                    .coerceIn(1, 365)
                put("location", JSONObject().apply {
                    put("consent_granted", true)
                    put("latitude", locationSample.latitude)
                    put("longitude", locationSample.longitude)
                    locationSample.accuracyMeters?.takeIf { it.isFinite() && it >= 0f }?.let {
                        put("accuracy_meters", it.toDouble())
                    }
                    locationSample.approximateLocation?.trim()?.takeIf { it.isNotBlank() }?.let {
                        put("approximate_location", it.take(160))
                    }
                    put("captured_at", formatIsoUtc(locationSample.capturedAtEpochMs))
                    put("retention_days", retentionDays)
                })
            }
        }
    }

    private fun isValidCoordinates(lat: Double, lng: Double): Boolean {
        return lat.isFinite() && lng.isFinite() &&
            lat in -90.0..90.0 && lng in -180.0..180.0 &&
            !(lat == 0.0 && lng == 0.0)
    }

    private fun readQueue(): List<JSONObject> {
        val raw = prefs.getString(KEY_OFFLINE_QUEUE, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveQueue(items: List<JSONObject>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        prefs.edit().putString(KEY_OFFLINE_QUEUE, arr.toString()).apply()
    }

    private fun buildSyncStatus(lastError: String?): TelemetrySyncStatus {
        return TelemetrySyncStatus(
            installationId = prefs.getString(KEY_INSTALLATION_ID, "").orEmpty(),
            pendingOfflineEvents = readQueue().size,
            lastSyncedAtIso = prefs.getString(KEY_LAST_SYNCED_AT_ISO, null),
            lastError = lastError
        )
    }

    private fun buildLocationPrivacyState(
        isSyncing: Boolean = false,
        statusMessage: String? = null
    ): LocationTrackingPrivacyState {
        return LocationTrackingPrivacyState(
            isOptedIn = prefs.getBoolean(KEY_LOCATION_OPT_IN, false),
            hasOsPermission = hasLocationPermission(),
            retentionDays = prefs.getInt(KEY_LOCATION_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)
                .coerceIn(1, 365),
            lastCapturedAtIso = prefs.getString(KEY_LAST_LOC_CAPTURED_ISO, null),
            lastApproximateLocation = prefs.getString(KEY_LAST_LOC_APPROX, null),
            hasStoredServerLocation = prefs.getBoolean(KEY_HAS_SERVER_LOC, false),
            isSyncing = isSyncing,
            statusMessage = statusMessage
        )
    }

    private fun formatIsoUtc(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochMs))
    }
}
