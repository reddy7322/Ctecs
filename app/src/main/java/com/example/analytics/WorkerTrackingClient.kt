package com.example.analytics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.BuildConfig
import com.example.network.CtecsWorkerConfig
import com.example.network.SharedHttpClient
import com.example.update.AppReleaseChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Activity category computed strictly from actual `last_seen` timestamps.
 * These are reporting windows, not proof that the app is currently running.
 */
enum class DeviceActivityCategory(val label: String) {
    ACTIVE("Active"),
    RECENTLY_ACTIVE("Recently active"),
    INACTIVE("Inactive"),
    UNKNOWN("Unknown");

    companion object {
        const val ACTIVE_THRESHOLD_MS = 5L * 60L * 1000L // 5 minutes
        const val RECENT_THRESHOLD_MS = 24L * 60L * 60L * 1000L // 24 hours

        fun fromLastSeen(lastSeenEpochMs: Long?, nowMs: Long = System.currentTimeMillis()): DeviceActivityCategory {
            if (lastSeenEpochMs == null || lastSeenEpochMs <= 0L) return UNKNOWN
            val ageMs = (nowMs - lastSeenEpochMs).coerceAtLeast(0L)
            return when {
                ageMs <= ACTIVE_THRESHOLD_MS -> ACTIVE
                ageMs <= RECENT_THRESHOLD_MS -> RECENTLY_ACTIVE
                else -> INACTIVE
            }
        }
    }
}

/**
 * Non-sensitive device metadata collected strictly via supported Android Build APIs.
 *
 * Privacy guarantees:
 * - Never reads IMEI, IMSI, SIM data, phone numbers, advertising IDs, hardware serial numbers,
 *   contacts, or user-defined personal device names.
 * - Uses a best-available manufacturer/brand/model display name without fabricating marketing names.
 */
data class WorkerTrackingDeviceInfo(
    val deviceName: String,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val androidVersion: String,
    val androidApiLevel: Int,
    val appVersionName: String,
    val appVersionCode: Int,
    val architecture: String,
    val releaseChannel: String,
    val os: String = OS_ANDROID
) {
    /**
     * Metadata signature used to detect app updates or OS/device-detail upgrades
     * without counting updates as new installations.
     */
    fun signature(): String =
        "$appVersionCode|$appVersionName|$releaseChannel|$androidVersion|$androidApiLevel|$architecture|$deviceName"

    fun formattedSubtitle(): String = listOf(manufacturer, model)
        .filter { it.isNotBlank() }
        .joinToString(" | ")

    fun formattedRuntimeLine(): String =
        "Android ${androidVersion.ifBlank { "?" }} | CTECS v${appVersionName.ifBlank { "?" }}"

    companion object {
        const val OS_ANDROID = "Android"
        const val MAX_TEXT_FIELD_LEN = 96
        const val MAX_DEVICE_NAME_LEN = 128

        fun sanitizeField(raw: String?, maxLength: Int = MAX_TEXT_FIELD_LEN): String {
            if (raw.isNullOrEmpty()) return ""
            val cleaned = buildString(raw.length.coerceAtMost(maxLength)) {
                for (ch in raw) {
                    if (ch >= ' ' && ch != '\u007F') {
                        append(ch)
                    } else if (ch == '\t' || ch == '\n' || ch == '\r') {
                        append(' ')
                    }
                    if (length >= maxLength) break
                }
            }
            return cleaned.trim().replace(Regex("\\s+"), " ").take(maxLength)
        }

        /**
         * Builds a truthful display name from available manufacturer/brand/model fields
         * without duplicating manufacturer prefixes or inventing marketing names.
         */
        fun resolveDeviceDisplayName(
            manufacturer: String?,
            brand: String?,
            model: String?
        ): String {
            val cleanMfg = sanitizeField(manufacturer, 48)
            val cleanBrand = sanitizeField(brand, 48)
            val cleanModel = sanitizeField(model, 80)
            val primaryVendor = when {
                cleanMfg.isNotBlank() -> cleanMfg.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
                }
                cleanBrand.isNotBlank() -> cleanBrand.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
                }
                else -> ""
            }
            return when {
                cleanModel.isBlank() -> primaryVendor.ifBlank { "Android Device" }
                primaryVendor.isBlank() -> cleanModel
                cleanModel.startsWith(primaryVendor, ignoreCase = true) -> cleanModel
                cleanBrand.isNotBlank() && cleanModel.startsWith(cleanBrand, ignoreCase = true) -> cleanModel
                else -> sanitizeField("$primaryVendor $cleanModel", MAX_DEVICE_NAME_LEN)
            }
        }

        fun fromCurrentBuild(): WorkerTrackingDeviceInfo {
            val manufacturer = sanitizeField(Build.MANUFACTURER, 48)
            val brand = sanitizeField(Build.BRAND, 48)
            val model = sanitizeField(Build.MODEL, 80)
            val architecture = sanitizeField(Build.SUPPORTED_ABIS?.firstOrNull(), 32)
            val androidVersion = sanitizeField(Build.VERSION.RELEASE, 24)
            return WorkerTrackingDeviceInfo(
                deviceName = resolveDeviceDisplayName(manufacturer, brand, model),
                manufacturer = manufacturer,
                brand = brand,
                model = model,
                androidVersion = androidVersion,
                androidApiLevel = Build.VERSION.SDK_INT,
                appVersionName = sanitizeField(BuildConfig.VERSION_NAME, 40),
                appVersionCode = BuildConfig.VERSION_CODE,
                architecture = architecture,
                releaseChannel = sanitizeField(AppReleaseChannel.current().key, 24),
                os = OS_ANDROID
            )
        }
    }
}

data class WorkerTrackingSyncResult(
    val installSent: Boolean = false,
    val deviceSent: Boolean = false,
    val pingSent: Boolean = false,
    val skippedDueToBackoff: Boolean = false,
    val hadNetworkFailure: Boolean = false
)

data class WorkerStatsSnapshot(
    val rawJson: String,
    val totalDownloads: Long? = null,
    val totalInstalls: Long? = null,
    val uniqueDevices: Long? = null,
    val activeDevices: Long? = null,
    val totalPings: Long? = null,
    val deviceNames: List<String> = emptyList(),
    val byVersion: Map<String, Long> = emptyMap(),
    val updatedAt: String? = null
)

data class InstalledDeviceRecord(
    val deviceName: String,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val androidVersion: String,
    val androidApiLevel: Int?,
    val appVersion: String,
    val appVersionCode: Int?,
    val architecture: String,
    val os: String,
    val firstSeen: String?,
    val lastSeen: String?,
    val lastSeenEpochMs: Long?,
    val pings: Long,
    val deviceId: String? = null
) {
    fun activityCategory(nowMs: Long = System.currentTimeMillis()): DeviceActivityCategory =
        DeviceActivityCategory.fromLastSeen(lastSeenEpochMs, nowMs)
}

data class DeviceInventoryPage(
    val devices: List<InstalledDeviceRecord>,
    val totalCount: Long,
    val limit: Int,
    val offset: Int,
    val hasMore: Boolean,
    val updatedAt: String? = null
)

/**
 * Privacy-safe, non-blocking client for the CTECS Cloudflare Worker tracking & inventory API:
 * - POST /api/track/install (once per random app-private UUID, `is_new_install = true`)
 * - POST /api/track/device  (only when version/channel/OS/device metadata changes, `is_new_install = false`)
 * - POST /api/ping          (rate-limited to at most once every 6 hours, `is_new_install = false`)
 * - GET  /api/stats         (read-only, parses existing snake_case & legacy fields without inventing values)
 * - GET  /api/devices       (admin-protected inventory fetch with search, filtering, sorting & pagination)
 *
 * Never reads IMEI, IMSI, SIM info, phone numbers, advertising IDs, or hardware serials.
 * Never logs device identifiers or blocks app startup, camera, GPS, or chainage features.
 */
class WorkerTrackingClient(
    private val context: Context,
    private val httpClient: OkHttpClient = defaultTrackingClient(),
    private val deviceInfoProvider: () -> WorkerTrackingDeviceInfo = { WorkerTrackingDeviceInfo.fromCurrentBuild() },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val syncMutex = Mutex()

    /**
     * Returns the persistent random app-specific UUID stored in app-private storage.
     * Generated once via [UUID.randomUUID] and never derived from hardware identifiers.
     * Persists across app updates so updates never register as new installations.
     */
    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty() && isValidUuid(existing)) {
            return existing
        }
        val generated = UUID.randomUUID().toString()
        val now = clockMs()
        prefs.edit()
            .putString(KEY_DEVICE_ID, generated)
            .apply {
                if (prefs.getLong(KEY_FIRST_INSTALL_LOCAL_MS, 0L) <= 0L) {
                    putLong(KEY_FIRST_INSTALL_LOCAL_MS, now)
                }
            }
            .apply()
        return generated
    }

    fun isInstallReported(): Boolean = prefs.getBoolean(KEY_INSTALL_REPORTED, false)

    fun firstInstallTimestampMs(): Long = prefs.getLong(KEY_FIRST_INSTALL_LOCAL_MS, 0L)
        .takeIf { it > 0L }
        ?: prefs.getLong(KEY_FIRST_INSTALL_REPORTED_AT_MS, 0L)

    fun lastActiveTimestampMs(): Long = prefs.getLong(KEY_LAST_ACTIVE_AT_MS, 0L)

    fun lastSyncedDeviceSignature(): String? = prefs.getString(KEY_LAST_DEVICE_SIGNATURE, null)

    fun lastPingSuccessMs(): Long = prefs.getLong(KEY_LAST_PING_SUCCESS_MS, 0L)

    fun nextRetryAtMs(): Long = prefs.getLong(KEY_NEXT_RETRY_AT_MS, 0L)

    fun consecutiveFailures(): Int = prefs.getInt(KEY_CONSECUTIVE_FAILURES, 0)

    /**
     * Performs deduplicated, lifecycle-aware tracking sync on [Dispatchers.IO].
     * - Registers a genuine first installation at most once (`is_new_install = true`).
     * - Sends device/version updates ONLY when app version, channel, OS, or metadata changes (`is_new_install = false`).
     * - Sends periodic pings at most once every [MIN_PING_INTERVAL_MS] (`is_new_install = false`).
     * - Includes non-empty device details on ping so legacy KV records upgrade progressively.
     * - Applies exponential backoff on network/server errors without spamming retries.
     */
    suspend fun syncOnForeground(forceBypassPingInterval: Boolean = false): WorkerTrackingSyncResult =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                val now = clockMs()
                prefs.edit().putLong(KEY_LAST_ACTIVE_AT_MS, now).apply()

                val nextAllowedAt = prefs.getLong(KEY_NEXT_RETRY_AT_MS, 0L)
                if (!forceBypassPingInterval && now < nextAllowedAt) {
                    return@withLock WorkerTrackingSyncResult(skippedDueToBackoff = true)
                }

                val deviceId = getOrCreateDeviceId()
                val firstInstallMs = firstInstallTimestampMs().takeIf { it > 0L } ?: now
                val info = deviceInfoProvider()
                val currentSignature = info.signature()

                var installSent = false
                var deviceSent = false
                var pingSent = false
                var hadFailure = false

                // 1. Register genuine first installation once per UUID
                if (!prefs.getBoolean(KEY_INSTALL_REPORTED, false)) {
                    val installPayload = buildDevicePayload(
                        deviceId = deviceId,
                        info = info,
                        firstSeenMs = firstInstallMs,
                        lastSeenMs = now,
                        isNewInstall = true,
                        event = EVENT_INSTALL,
                        appStatus = STATUS_INSTALL
                    )
                    if (postJsonSafely(CtecsWorkerConfig.TRACK_INSTALL_URL, installPayload)) {
                        prefs.edit()
                            .putBoolean(KEY_INSTALL_REPORTED, true)
                            .putLong(KEY_FIRST_INSTALL_REPORTED_AT_MS, firstInstallMs)
                            .putString(KEY_LAST_DEVICE_SIGNATURE, currentSignature)
                            .apply()
                        installSent = true
                    } else {
                        hadFailure = true
                    }
                }

                // 2. Report device/version changes without counting app updates as new installs
                if (!hadFailure && prefs.getString(KEY_LAST_DEVICE_SIGNATURE, null) != currentSignature) {
                    val devicePayload = buildDevicePayload(
                        deviceId = deviceId,
                        info = info,
                        firstSeenMs = firstInstallMs,
                        lastSeenMs = now,
                        isNewInstall = false,
                        event = EVENT_DEVICE_UPDATE,
                        appStatus = STATUS_UPDATE
                    )
                    if (postJsonSafely(CtecsWorkerConfig.TRACK_DEVICE_URL, devicePayload)) {
                        prefs.edit()
                            .putString(KEY_LAST_DEVICE_SIGNATURE, currentSignature)
                            .apply()
                        deviceSent = true
                    } else {
                        hadFailure = true
                    }
                }

                // 3. Lightweight activity ping at sensible intervals (carries sanitized metadata for progressive KV upgrade)
                val lastPing = prefs.getLong(KEY_LAST_PING_SUCCESS_MS, 0L)
                val pingDue = forceBypassPingInterval || lastPing <= 0L || (now - lastPing) >= MIN_PING_INTERVAL_MS
                if (!hadFailure && pingDue) {
                    val pingPayload = buildDevicePayload(
                        deviceId = deviceId,
                        info = info,
                        firstSeenMs = firstInstallMs,
                        lastSeenMs = now,
                        isNewInstall = false,
                        event = EVENT_PING,
                        appStatus = STATUS_ACTIVE
                    )
                    if (postJsonSafely(CtecsWorkerConfig.PING_URL, pingPayload)) {
                        prefs.edit()
                            .putLong(KEY_LAST_PING_SUCCESS_MS, now)
                            .apply()
                        pingSent = true
                    } else {
                        hadFailure = true
                    }
                }

                if (hadFailure) {
                    recordFailureBackoff(now)
                } else if (installSent || deviceSent || pingSent) {
                    clearFailureBackoff()
                }

                WorkerTrackingSyncResult(
                    installSent = installSent,
                    deviceSent = deviceSent,
                    pingSent = pingSent,
                    hadNetworkFailure = hadFailure
                )
            }
        }

    /**
     * Fetches aggregate stats from `GET /api/stats`.
     * Extracts only fields that actually exist in the JSON response without inventing values.
     */
    suspend fun fetchStats(): Result<WorkerStatsSnapshot> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(CtecsWorkerConfig.STATS_URL)
                .get()
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP ${response.code}"))
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext Result.failure(IOException("Empty stats response"))
                }
                val json = JSONObject(body)
                val deviceNamesList = mutableListOf<String>()
                json.optJSONArray("device_names")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i).trim()
                        if (name.isNotEmpty()) deviceNamesList.add(name)
                    }
                }
                val versionCounts = linkedMapOf<String, Long>()
                json.optJSONObject("by_version")?.let { obj ->
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val count = obj.opt(key)
                        val parsed = when (count) {
                            is Number -> count.toLong()
                            is String -> count.toLongOrNull()
                            else -> null
                        }
                        if (parsed != null) {
                            versionCounts[key] = parsed
                        }
                    }
                }
                Result.success(
                    WorkerStatsSnapshot(
                        rawJson = body,
                        totalDownloads = optLongAny(json, "total_downloads", "totalDownloads", "downloads"),
                        totalInstalls = optLongAny(json, "total_installs", "totalInstalls", "installs"),
                        uniqueDevices = optLongAny(json, "unique_devices", "uniqueDevices", "totalDevices"),
                        activeDevices = optLongAny(json, "active_devices", "activeDevices", "devices"),
                        totalPings = optLongAny(json, "total_pings", "totalPings", "pings"),
                        deviceNames = deviceNamesList,
                        byVersion = versionCounts,
                        updatedAt = optStringOrNull(json, "updated_at", "updatedAt")
                    )
                )
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Fetches paginated installed device inventory from `GET /api/devices`.
     * Requires an admin bearer token provided at runtime by the caller; never hardcodes secrets.
     * Supports legacy KV device records containing only `model`, `os`, `version`, timestamps, and `pings`.
     */
    suspend fun fetchDevices(
        adminToken: String? = null,
        searchQuery: String? = null,
        manufacturer: String? = null,
        androidVersion: String? = null,
        appVersion: String? = null,
        limit: Int = 50,
        offset: Int = 0
    ): Result<DeviceInventoryPage> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = CtecsWorkerConfig.DEVICES_API_URL.toHttpUrlOrNull()
                ?: return@withContext Result.failure(IllegalStateException("Invalid Worker devices URL"))
            val safeLimit = limit.coerceIn(1, 200)
            val safeOffset = offset.coerceAtLeast(0)
            val urlBuilder = baseUrl.newBuilder()
                .addQueryParameter("limit", safeLimit.toString())
                .addQueryParameter("offset", safeOffset.toString())
            if (!searchQuery.isNullOrBlank()) {
                urlBuilder.addQueryParameter("q", WorkerTrackingDeviceInfo.sanitizeField(searchQuery, 64))
            }
            if (!manufacturer.isNullOrBlank()) {
                urlBuilder.addQueryParameter("manufacturer", WorkerTrackingDeviceInfo.sanitizeField(manufacturer, 48))
            }
            if (!androidVersion.isNullOrBlank()) {
                urlBuilder.addQueryParameter("android_version", WorkerTrackingDeviceInfo.sanitizeField(androidVersion, 24))
            }
            if (!appVersion.isNullOrBlank()) {
                urlBuilder.addQueryParameter("app_version", WorkerTrackingDeviceInfo.sanitizeField(appVersion, 40))
            }

            val reqBuilder = Request.Builder()
                .url(urlBuilder.build())
                .get()
                .header("Accept", "application/json")
            val trimmedToken = adminToken?.trim().orEmpty()
            if (trimmedToken.isNotEmpty()) {
                reqBuilder.header("Authorization", "Bearer $trimmedToken")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP ${response.code}"))
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext Result.failure(IOException("Empty devices response"))
                }
                val json = JSONObject(body)
                val array: JSONArray = json.optJSONArray("devices") ?: JSONArray()
                val items = mutableListOf<InstalledDeviceRecord>()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    items.add(parseDeviceRecord(obj))
                }
                val total = optLongAny(json, "total", "total_devices", "unique_devices") ?: items.size.toLong()
                val hasMore = if (json.has("has_more")) {
                    json.optBoolean("has_more", false)
                } else {
                    (safeOffset + items.size) < total
                }
                Result.success(
                    DeviceInventoryPage(
                        devices = items,
                        totalCount = total,
                        limit = safeLimit,
                        offset = safeOffset,
                        hasMore = hasMore,
                        updatedAt = optStringOrNull(json, "updated_at", "updatedAt")
                    )
                )
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Enqueues a deduplicated background WorkManager retry when network conditions allow.
     */
    fun scheduleDeferredRetry() {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<CtecsWorkerTrackingWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_RETRY_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }

    private fun buildDevicePayload(
        deviceId: String,
        info: WorkerTrackingDeviceInfo,
        firstSeenMs: Long,
        lastSeenMs: Long,
        isNewInstall: Boolean,
        event: String,
        appStatus: String
    ): JSONObject = JSONObject().apply {
        // Primary Worker schema (snake_case)
        put("device_id", deviceId)
        put("device_name", info.deviceName)
        put("manufacturer", info.manufacturer)
        put("brand", info.brand)
        put("model", info.model)
        put("android_version", info.androidVersion)
        put("android_api_level", info.androidApiLevel)
        put("app_version", info.appVersionName)
        put("app_version_code", info.appVersionCode)
        put("architecture", info.architecture)
        put("os", info.os)
        put("is_new_install", isNewInstall)
        put("channel", info.releaseChannel)
        put("event", event)
        put("app_status", appStatus)
        put("first_seen", formatIsoUtc(firstSeenMs))
        put("last_seen", formatIsoUtc(lastSeenMs))
        put("timestamp", lastSeenMs)
    }

    private fun parseDeviceRecord(obj: JSONObject): InstalledDeviceRecord {
        val manufacturer = optStringOrNull(obj, "manufacturer").orEmpty()
        val brand = optStringOrNull(obj, "brand").orEmpty()
        val model = optStringOrNull(obj, "model").orEmpty()
        val explicitName = optStringOrNull(obj, "device_name", "deviceName")
        val resolvedName = explicitName?.takeIf { it.isNotBlank() }
            ?: WorkerTrackingDeviceInfo.resolveDeviceDisplayName(manufacturer, brand, model)
        val os = optStringOrNull(obj, "os") ?: WorkerTrackingDeviceInfo.OS_ANDROID
        val androidVersion = optStringOrNull(obj, "android_version", "androidVersion").orEmpty()
        val apiLevel = optIntAny(obj, "android_api_level", "androidApiLevel", "sdkInt")
        val appVersion = optStringOrNull(obj, "app_version", "version", "appVersion").orEmpty()
        val appVersionCode = optIntAny(obj, "app_version_code", "appVersionCode", "versionCode")
        val architecture = optStringOrNull(obj, "architecture", "arch").orEmpty()
        val firstSeen = optStringOrNull(obj, "first_seen", "firstSeen")
        val lastSeen = optStringOrNull(obj, "last_seen", "lastSeen")
        val lastSeenEpoch = parseEpochMs(lastSeen) ?: optLongAny(obj, "last_seen_ms", "timestamp")
        val pings = optLongAny(obj, "pings", "ping_count") ?: 0L
        val deviceId = optStringOrNull(obj, "device_id", "deviceId")
        return InstalledDeviceRecord(
            deviceName = resolvedName,
            manufacturer = manufacturer,
            brand = brand,
            model = model,
            androidVersion = androidVersion,
            androidApiLevel = apiLevel,
            appVersion = appVersion,
            appVersionCode = appVersionCode,
            architecture = architecture,
            os = os,
            firstSeen = firstSeen,
            lastSeen = lastSeen,
            lastSeenEpochMs = lastSeenEpoch,
            pings = pings,
            deviceId = deviceId
        )
    }

    private fun postJsonSafely(url: String, payload: JSONObject): Boolean {
        if (!CtecsWorkerConfig.isOfficialWorkerUrl(url)) return false
        return try {
            val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(url)
                .post(body)
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun recordFailureBackoff(nowMs: Long) {
        val nextCount = (prefs.getInt(KEY_CONSECUTIVE_FAILURES, 0) + 1).coerceAtMost(MAX_BACKOFF_EXPONENT)
        val shift = (nextCount - 1).coerceIn(0, MAX_BACKOFF_EXPONENT)
        val delayMs = (BASE_RETRY_BACKOFF_MS * (1L shl shift)).coerceAtMost(MAX_RETRY_BACKOFF_MS)
        prefs.edit()
            .putInt(KEY_CONSECUTIVE_FAILURES, nextCount)
            .putLong(KEY_NEXT_RETRY_AT_MS, nowMs + delayMs)
            .apply()
    }

    private fun clearFailureBackoff() {
        prefs.edit()
            .putInt(KEY_CONSECUTIVE_FAILURES, 0)
            .putLong(KEY_NEXT_RETRY_AT_MS, 0L)
            .apply()
    }

    private fun optLongAny(json: JSONObject, vararg keys: String): Long? {
        for (key in keys) {
            if (json.has(key) && !json.isNull(key)) {
                val value = json.opt(key)
                if (value is Number) return value.toLong()
                if (value is String) value.toLongOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun optIntAny(json: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (json.has(key) && !json.isNull(key)) {
                val value = json.opt(key)
                if (value is Number) return value.toInt()
                if (value is String) value.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun optStringOrNull(json: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (json.has(key) && !json.isNull(key)) {
                val value = json.optString(key, "").trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    private fun formatIsoUtc(epochMs: Long): String = runCatching {
        Instant.ofEpochMilli(epochMs).toString()
    }.getOrDefault("")

    private fun parseEpochMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return it }
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun isValidUuid(value: String): Boolean = runCatching {
        UUID.fromString(value)
        true
    }.getOrDefault(false)

    companion object {
        const val PREFS_NAME = "ctecs_worker_tracking_v1"
        const val UNIQUE_RETRY_WORK_NAME = "ctecs_worker_tracking_retry"

        private const val KEY_DEVICE_ID = "worker_device_uuid"
        private const val KEY_INSTALL_REPORTED = "worker_install_reported"
        private const val KEY_FIRST_INSTALL_LOCAL_MS = "worker_first_install_local_ms"
        private const val KEY_FIRST_INSTALL_REPORTED_AT_MS = "worker_first_install_reported_at_ms"
        private const val KEY_LAST_ACTIVE_AT_MS = "worker_last_active_at_ms"
        private const val KEY_LAST_DEVICE_SIGNATURE = "worker_last_device_signature"
        private const val KEY_LAST_PING_SUCCESS_MS = "worker_last_ping_success_ms"
        private const val KEY_CONSECUTIVE_FAILURES = "worker_consecutive_failures"
        private const val KEY_NEXT_RETRY_AT_MS = "worker_next_retry_at_ms"

        private const val EVENT_INSTALL = "install"
        private const val EVENT_DEVICE_UPDATE = "device_update"
        private const val EVENT_PING = "ping"

        private const val STATUS_INSTALL = "install"
        private const val STATUS_UPDATE = "update"
        private const val STATUS_ACTIVE = "active"

        const val MIN_PING_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours
        const val BASE_RETRY_BACKOFF_MS = 5L * 60L * 1000L // 5 minutes
        const val MAX_RETRY_BACKOFF_MS = 6L * 60L * 60L * 1000L // 6 hours
        private const val MAX_BACKOFF_EXPONENT = 7

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var instance: WorkerTrackingClient? = null

        fun getInstance(context: Context): WorkerTrackingClient {
            return instance ?: synchronized(this) {
                instance ?: WorkerTrackingClient(context.applicationContext).also {
                    instance = it
                }
            }
        }

        fun defaultTrackingClient(): OkHttpClient = SharedHttpClient.newClientBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}

/**
 * Background retry worker for deferred CTECS Worker tracking syncs when offline.
 * Never blocks app usage or retries indefinitely.
 */
class CtecsWorkerTrackingWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val result = WorkerTrackingClient.getInstance(applicationContext).syncOnForeground()
        return if (result.hadNetworkFailure && runAttemptCount < 2) {
            Result.retry()
        } else {
            Result.success()
        }
    }
}
