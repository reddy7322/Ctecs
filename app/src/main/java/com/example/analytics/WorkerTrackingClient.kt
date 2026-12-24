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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

data class WorkerTrackingDeviceInfo(
    val appVersionName: String,
    val appVersionCode: Int,
    val releaseChannel: String,
    val androidVersion: String,
    val sdkInt: Int,
    val manufacturer: String,
    val model: String
) {
    fun signature(): String =
        "$appVersionCode|$appVersionName|$releaseChannel|$androidVersion|$sdkInt"

    companion object {
        fun fromCurrentBuild(): WorkerTrackingDeviceInfo = WorkerTrackingDeviceInfo(
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            releaseChannel = AppReleaseChannel.current().key,
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty()
        )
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
    val totalInstalls: Long? = null,
    val activeDevices: Long? = null,
    val totalDownloads: Long? = null,
    val totalPings: Long? = null
)

/**
 * Privacy-safe, non-blocking client for the CTECS Cloudflare Worker tracking endpoints:
 * - POST /api/track/install (once per random app-private UUID)
 * - POST /api/track/device  (only when version/channel/OS signature changes)
 * - POST /api/ping          (rate-limited to at most once every 6 hours)
 * - GET  /api/stats         (read-only, parses only fields actually returned by server)
 *
 * Never reads IMEI, IMSI, phone number, Android ID, advertising ID, or hardware serial.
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
     * Generated once using [UUID.randomUUID] and never derived from hardware identifiers.
     */
    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty() && isValidUuid(existing)) {
            return existing
        }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun isInstallReported(): Boolean = prefs.getBoolean(KEY_INSTALL_REPORTED, false)

    fun lastSyncedDeviceSignature(): String? = prefs.getString(KEY_LAST_DEVICE_SIGNATURE, null)

    fun lastPingSuccessMs(): Long = prefs.getLong(KEY_LAST_PING_SUCCESS_MS, 0L)

    fun nextRetryAtMs(): Long = prefs.getLong(KEY_NEXT_RETRY_AT_MS, 0L)

    fun consecutiveFailures(): Int = prefs.getInt(KEY_CONSECUTIVE_FAILURES, 0)

    /**
     * Performs deduplicated, lifecycle-aware tracking sync on [Dispatchers.IO].
     * - Registers first install at most once (updates never re-trigger install tracking).
     * - Sends device/version info only when the app version, channel, or OS changes.
     * - Sends periodic ping at most once every [MIN_PING_INTERVAL_MS].
     * - Applies exponential backoff on network/server errors without spamming retries.
     */
    suspend fun syncOnForeground(forceBypassPingInterval: Boolean = false): WorkerTrackingSyncResult =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                val now = clockMs()
                val nextAllowedAt = prefs.getLong(KEY_NEXT_RETRY_AT_MS, 0L)
                if (!forceBypassPingInterval && now < nextAllowedAt) {
                    return@withLock WorkerTrackingSyncResult(skippedDueToBackoff = true)
                }

                val deviceId = getOrCreateDeviceId()
                val info = deviceInfoProvider()
                val currentSignature = info.signature()

                var installSent = false
                var deviceSent = false
                var pingSent = false
                var hadFailure = false

                // 1. Register genuine first installation once per UUID
                if (!prefs.getBoolean(KEY_INSTALL_REPORTED, false)) {
                    val installPayload = buildBasePayload(deviceId, info, now).apply {
                        put("event", "install")
                    }
                    if (postJsonSafely(CtecsWorkerConfig.TRACK_INSTALL_URL, installPayload)) {
                        prefs.edit()
                            .putBoolean(KEY_INSTALL_REPORTED, true)
                            .putLong(KEY_FIRST_INSTALL_REPORTED_AT_MS, now)
                            .putString(KEY_LAST_DEVICE_SIGNATURE, currentSignature)
                            .apply()
                        installSent = true
                    } else {
                        hadFailure = true
                    }
                }

                // 2. Report device/version changes without counting app updates as new installs
                if (!hadFailure && prefs.getString(KEY_LAST_DEVICE_SIGNATURE, null) != currentSignature) {
                    val devicePayload = buildBasePayload(deviceId, info, now).apply {
                        put("event", "device_update")
                    }
                    if (postJsonSafely(CtecsWorkerConfig.TRACK_DEVICE_URL, devicePayload)) {
                        prefs.edit()
                            .putString(KEY_LAST_DEVICE_SIGNATURE, currentSignature)
                            .apply()
                        deviceSent = true
                    } else {
                        hadFailure = true
                    }
                }

                // 3. Lightweight activity ping at sensible intervals
                val lastPing = prefs.getLong(KEY_LAST_PING_SUCCESS_MS, 0L)
                val pingDue = forceBypassPingInterval || lastPing <= 0L || (now - lastPing) >= MIN_PING_INTERVAL_MS
                if (!hadFailure && pingDue) {
                    val pingPayload = JSONObject().apply {
                        put("deviceId", deviceId)
                        put("versionName", info.appVersionName)
                        put("versionCode", info.appVersionCode)
                        put("channel", info.releaseChannel)
                        put("platform", PLATFORM_ANDROID)
                        put("timestamp", now)
                    }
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
                Result.success(
                    WorkerStatsSnapshot(
                        rawJson = body,
                        totalInstalls = optLongAny(json, "totalInstalls", "installs", "total_installs"),
                        activeDevices = optLongAny(json, "activeDevices", "devices", "active_devices", "totalDevices"),
                        totalDownloads = optLongAny(json, "totalDownloads", "downloads", "total_downloads"),
                        totalPings = optLongAny(json, "totalPings", "pings", "total_pings")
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

    private fun buildBasePayload(
        deviceId: String,
        info: WorkerTrackingDeviceInfo,
        timestampMs: Long
    ): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("versionName", info.appVersionName)
        put("versionCode", info.appVersionCode)
        put("channel", info.releaseChannel)
        put("platform", PLATFORM_ANDROID)
        put("androidVersion", info.androidVersion)
        put("sdkInt", info.sdkInt)
        put("manufacturer", info.manufacturer)
        put("model", info.model)
        put("timestamp", timestampMs)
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

    private fun isValidUuid(value: String): Boolean = runCatching {
        UUID.fromString(value)
        true
    }.getOrDefault(false)

    companion object {
        const val PREFS_NAME = "ctecs_worker_tracking_v1"
        const val UNIQUE_RETRY_WORK_NAME = "ctecs_worker_tracking_retry"

        private const val KEY_DEVICE_ID = "worker_device_uuid"
        private const val KEY_INSTALL_REPORTED = "worker_install_reported"
        private const val KEY_FIRST_INSTALL_REPORTED_AT_MS = "worker_first_install_reported_at_ms"
        private const val KEY_LAST_DEVICE_SIGNATURE = "worker_last_device_signature"
        private const val KEY_LAST_PING_SUCCESS_MS = "worker_last_ping_success_ms"
        private const val KEY_CONSECUTIVE_FAILURES = "worker_consecutive_failures"
        private const val KEY_NEXT_RETRY_AT_MS = "worker_next_retry_at_ms"

        private const val PLATFORM_ANDROID = "android"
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
