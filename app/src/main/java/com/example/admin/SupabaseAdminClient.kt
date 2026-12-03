package com.example.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class AdminHttpResult(
    val statusCode: Int,
    val body: String
)

interface AdminTransport {
    suspend fun post(
        url: String,
        publishableKey: String,
        sessionToken: String?,
        jsonBody: String
    ): AdminHttpResult
}

class OkHttpAdminTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) : AdminTransport {
    override suspend fun post(
        url: String,
        publishableKey: String,
        sessionToken: String?,
        jsonBody: String
    ): AdminHttpResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("apikey", publishableKey)

        if (!sessionToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $sessionToken")
        }

        client.newCall(builder.build()).execute().use { response ->
            AdminHttpResult(
                statusCode = response.code,
                body = response.body?.string().orEmpty()
            )
        }
    }
}

sealed class AdminResult<out T> {
    data class Success<T>(val data: T) : AdminResult<T>()
    data class Unauthorized(val message: String) : AdminResult<Nothing>()
    data class Failure(val message: String) : AdminResult<Nothing>()
}

/**
 * Authenticated Supabase Admin Dashboard client.
 *
 * Security invariants:
 * - Never validates or stores passcodes locally on the device.
 * - Sends only the public Publishable Key + ephemeral server-issued Bearer session token.
 * - Keeps AdminSession strictly in volatile memory and automatically clears it on 401 or expiry.
 */
class SupabaseAdminClient(
    private val transport: AdminTransport = OkHttpAdminTransport(),
    private val endpointUrlProvider: () -> String = { SupabaseConfig.adminFunctionUrl },
    private val publishableKeyProvider: () -> String = { SupabaseConfig.publishableKey },
    private val clockProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val _session = MutableStateFlow<AdminSession?>(null)
    val session: StateFlow<AdminSession?> = _session.asStateFlow()

    fun currentActiveSession(): AdminSession? {
        val current = _session.value ?: return null
        if (current.isExpired(clockProvider())) {
            _session.value = null
            return null
        }
        return current
    }

    fun clearSessionLocally() {
        _session.value = null
    }

    suspend fun login(passcode: String): AdminResult<AdminSession> {
        val trimmed = passcode.trim()
        if (trimmed.isEmpty()) {
            return AdminResult.Failure("Please enter the administrator passcode.")
        }

        val payload = JSONObject().apply {
            put("action", "login")
            put("passcode", trimmed)
        }

        val response = executeCall(payload = payload, requiresSession = false)
        return when (response) {
            is AdminResult.Failure -> response
            is AdminResult.Unauthorized -> response
            is AdminResult.Success -> {
                val json = response.data
                val token = json.optString("session_token", "").trim()
                val expiresAtIso = json.optString("expires_at", "").trim()
                val mustChange = json.optBoolean("must_change_passcode", false)
                if (token.isBlank()) {
                    return AdminResult.Failure("Invalid authentication response from server.")
                }
                val expiresAtMs = parseIsoToEpochMs(expiresAtIso)
                    ?: (clockProvider() + 12L * 60L * 60L * 1000L)
                val created = AdminSession(
                    sessionToken = token,
                    expiresAtIso = expiresAtIso,
                    expiresAtEpochMs = expiresAtMs,
                    mustChangePasscode = mustChange
                )
                _session.value = created
                AdminResult.Success(created)
            }
        }
    }

    suspend fun logout(): AdminResult<Unit> {
        val active = currentActiveSession()
        if (active == null) {
            _session.value = null
            return AdminResult.Success(Unit)
        }
        val payload = JSONObject().apply { put("action", "logout") }
        executeCall(payload = payload, requiresSession = true)
        _session.value = null
        return AdminResult.Success(Unit)
    }

    suspend fun changePasscode(
        currentPasscode: String,
        newPasscode: String
    ): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "change_passcode")
            put("current_passcode", currentPasscode.trim())
            put("new_passcode", newPasscode.trim())
        }
        return when (val result = executeCall(payload = payload, requiresSession = true)) {
            is AdminResult.Failure -> result
            is AdminResult.Unauthorized -> result
            is AdminResult.Success -> {
                _session.value = _session.value?.copy(mustChangePasscode = false)
                AdminResult.Success(Unit)
            }
        }
    }

    suspend fun fetchDashboardSnapshot(
        dateFilter: AdminDateFilter,
        channelFilter: AdminChannelFilter,
        searchQuery: String
    ): AdminResult<AdminDashboardSnapshot> {
        val overviewPayload = JSONObject().apply {
            put("action", "dashboard_overview")
            put("date_range", dateFilter.apiValue)
            put("channel", channelFilter.apiValue)
        }
        val overviewRes = executeCall(payload = overviewPayload, requiresSession = true)
        val overviewJson = when (overviewRes) {
            is AdminResult.Success -> overviewRes.data
            is AdminResult.Unauthorized -> return overviewRes
            is AdminResult.Failure -> return overviewRes
        }

        val listPayload = JSONObject().apply {
            put("action", "installations")
            put("date_range", dateFilter.apiValue)
            put("channel", channelFilter.apiValue)
            put("search", searchQuery.trim())
            put("limit", 150)
        }
        val listRes = executeCall(payload = listPayload, requiresSession = true)
        val listJson = when (listRes) {
            is AdminResult.Success -> listRes.data
            is AdminResult.Unauthorized -> return listRes
            is AdminResult.Failure -> return listRes
        }

        val statsObj = overviewJson.optJSONObject("stats") ?: JSONObject()
        val stats = AdminOverviewStats(
            totalInstallations = statsObj.optInt("total_installations", 0),
            activeDevices = statsObj.optInt("active_devices", 0),
            stableInstallations = statsObj.optInt("stable_installations", 0),
            betaInstallations = statsObj.optInt("beta_installations", 0),
            newInstallations = statsObj.optInt("new_installations", 0),
            recentlyActiveDevices = statsObj.optInt("recently_active_devices", 0),
            devicesWithAvailableLocation = statsObj.optInt("devices_with_available_location", 0)
        )

        val stableTracking = parseChannelSummary(
            overviewJson.optJSONObject("stable_tracking"),
            fallbackChannel = "stable"
        )
        val betaTracking = parseChannelSummary(
            overviewJson.optJSONObject("beta_tracking"),
            fallbackChannel = "beta"
        )

        val installsArray = listJson.optJSONArray("installations") ?: JSONArray()
        val installations = buildList {
            for (i in 0 until installsArray.length()) {
                installsArray.optJSONObject(i)?.let { add(parseInstallationRecord(it)) }
            }
        }

        val syncedAt = listJson.optString("synced_at", "")
            .ifBlank { overviewJson.optString("synced_at", "") }
            .ifBlank { null }

        return AdminResult.Success(
            AdminDashboardSnapshot(
                stats = stats,
                stableTracking = stableTracking,
                betaTracking = betaTracking,
                installations = installations,
                syncedAtIso = syncedAt
            )
        )
    }

    suspend fun fetchDeviceDetail(installationId: String): AdminResult<AdminInstallationRecord> {
        val payload = JSONObject().apply {
            put("action", "device_detail")
            put("installation_id", installationId)
        }
        return when (val result = executeCall(payload = payload, requiresSession = true)) {
            is AdminResult.Failure -> result
            is AdminResult.Unauthorized -> result
            is AdminResult.Success -> {
                val deviceObj = result.data.optJSONObject("device")
                    ?: return AdminResult.Failure("Device details were not returned by the server.")
                AdminResult.Success(parseInstallationRecord(deviceObj))
            }
        }
    }

    suspend fun deleteDeviceLocation(installationId: String): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "delete_device_location")
            put("installation_id", installationId)
        }
        return when (val result = executeCall(payload = payload, requiresSession = true)) {
            is AdminResult.Failure -> result
            is AdminResult.Unauthorized -> result
            is AdminResult.Success -> AdminResult.Success(Unit)
        }
    }

    private suspend fun executeCall(
        payload: JSONObject,
        requiresSession: Boolean
    ): AdminResult<JSONObject> {
        val key = publishableKeyProvider().trim()
        val url = endpointUrlProvider().trim()
        if (key.isBlank() || !url.startsWith("https://")) {
            return AdminResult.Failure(
                "Supabase client configuration is missing. Configure SUPABASE_PUBLISHABLE_KEY in Secrets."
            )
        }

        val token = if (requiresSession) {
            val active = currentActiveSession()
            if (active == null) {
                return AdminResult.Unauthorized("Administrator session expired. Please sign in again.")
            }
            active.sessionToken
        } else {
            null
        }

        val http = runCatching {
            transport.post(url, key, token, payload.toString())
        }.getOrElse { ex ->
            return AdminResult.Failure("Connection error: ${ex.message ?: "Unable to reach Supabase"}")
        }

        val parsed = runCatching { JSONObject(http.body) }.getOrNull()
        val serverError = parsed?.optString("error", "").orEmpty().ifBlank { null }

        if (http.statusCode == 401) {
            if (requiresSession) {
                _session.value = null
            }
            return AdminResult.Unauthorized(
                serverError ?: "Authentication failed or session expired."
            )
        }

        if (http.statusCode !in 200..299 || parsed == null || !parsed.optBoolean("ok", false)) {
            return AdminResult.Failure(
                serverError ?: "Server error (HTTP ${http.statusCode})."
            )
        }

        return AdminResult.Success(parsed)
    }

    private fun parseChannelSummary(
        obj: JSONObject?,
        fallbackChannel: String
    ): ChannelTrackingSummary {
        if (obj == null) return ChannelTrackingSummary(channel = fallbackChannel)
        val breakdownArr = obj.optJSONArray("version_breakdown") ?: JSONArray()
        val breakdown = buildList {
            for (i in 0 until breakdownArr.length()) {
                val item = breakdownArr.optJSONObject(i) ?: continue
                add(
                    VersionBreakdownItem(
                        version = item.optString("version", "Unknown"),
                        count = item.optInt("count", 0)
                    )
                )
            }
        }
        return ChannelTrackingSummary(
            channel = obj.optString("channel", fallbackChannel),
            latestPublishedVersion = obj.optNullableString("latest_published_version"),
            latestPublishedTag = obj.optNullableString("latest_published_tag"),
            latestPublishedAtIso = obj.optNullableString("latest_published_at"),
            totalInstallations = obj.optInt("total_installations", 0),
            newInstallations = obj.optInt("new_installations", 0),
            activeDevices = obj.optInt("active_devices", 0),
            upToDateCount = obj.optInt("up_to_date_count", 0),
            updateAvailableCount = obj.optInt("update_available_count", 0),
            versionBreakdown = breakdown
        )
    }

    private fun parseInstallationRecord(obj: JSONObject): AdminInstallationRecord {
        val locObj = obj.optJSONObject("location")
        val location = if (locObj != null && locObj.has("latitude") && locObj.has("longitude")) {
            AdminDeviceLocation(
                latitude = locObj.optDouble("latitude", Double.NaN),
                longitude = locObj.optDouble("longitude", Double.NaN),
                approximateLocation = locObj.optNullableString("approximate_location"),
                accuracyMeters = if (locObj.isNull("accuracy_meters")) null
                else locObj.optDouble("accuracy_meters", Double.NaN).takeIf { it.isFinite() }?.toFloat(),
                capturedAtIso = locObj.optNullableString("location_captured_at"),
                retentionDays = locObj.optInt("retention_days", 30)
            ).takeIf { it.latitude.isFinite() && it.longitude.isFinite() }
        } else {
            null
        }

        val activityArr = obj.optJSONArray("recent_activity") ?: JSONArray()
        val recentActivity = buildList {
            for (i in 0 until activityArr.length()) {
                val ev = activityArr.optJSONObject(i) ?: continue
                add(
                    AdminActivityEvent(
                        eventType = ev.optString("event_type", "active"),
                        appVersion = ev.optString("app_version", "Unknown"),
                        releaseChannel = ev.optString("release_channel", "stable"),
                        occurredAtIso = ev.optString("occurred_at", "")
                    )
                )
            }
        }

        return AdminInstallationRecord(
            installationId = obj.optString("installation_id", ""),
            appVersion = obj.optString("app_version", "Unknown"),
            appVersionCode = obj.optInt("app_version_code", 0),
            releaseChannel = obj.optString("release_channel", "stable"),
            previousAppVersion = obj.optNullableString("previous_app_version"),
            updateStatus = obj.optString("update_status", "unknown"),
            installedAtIso = obj.optString("installed_at", ""),
            lastActiveAtIso = obj.optString("last_active_at", ""),
            lastUpdatedAtIso = obj.optNullableString("last_updated_at"),
            deviceManufacturer = obj.optString("device_manufacturer", "Unknown"),
            deviceModel = obj.optString("device_model", "Unknown"),
            androidVersion = obj.optString("android_version", "Unknown"),
            androidSdkInt = if (obj.isNull("android_sdk_int")) null else obj.optInt("android_sdk_int"),
            hasLocation = obj.optBoolean("has_location", location != null) && location != null,
            location = location,
            recentActivity = recentActivity
        )
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val s = optString(key, "").trim()
        return if (s.isEmpty() || s.equals("null", ignoreCase = true)) null else s
    }

    private fun parseIsoToEpochMs(iso: String): Long? {
        if (iso.isBlank()) return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            "yyyy-MM-dd'T'HH:mm:ssX"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(iso)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
