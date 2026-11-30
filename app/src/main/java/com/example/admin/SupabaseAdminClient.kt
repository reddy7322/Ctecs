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
) {
    val isSuccess: Boolean get() = statusCode in 200..299
}

interface AdminTransport {
    suspend fun post(
        url: String,
        publishableKey: String,
        sessionToken: String?,
        jsonBody: String
    ): AdminHttpResult
}

class OkHttpAdminTransport(
    private val client: OkHttpClient = com.example.network.CtecsHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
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
            builder.header("x-admin-session", sessionToken)
        } else {
            builder.header("Authorization", "Bearer $publishableKey")
        }

        client.newCall(builder.build()).execute().use { resp ->
            AdminHttpResult(
                statusCode = resp.code,
                body = resp.body?.string().orEmpty()
            )
        }
    }
}

class SupabaseAdminClient(
    private val transport: AdminTransport = OkHttpAdminTransport(),
    private val endpointUrlProvider: () -> String = { SupabaseConfig.adminFunctionUrl },
    private val publishableKeyProvider: () -> String = { SupabaseConfig.publishableKey },
    private val clockProvider: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        /**
         * Defense-in-depth client-side filter ensuring Robolectric,
         * "Google sdk_gphone64_arm64", and Android SDK emulator devices are
         * never displayed or counted in the Admin Dashboard.
         */
        fun isTestingOrEmulatorRecord(record: AdminInstallationRecord): Boolean {
            if (!record.isPhysicalDevice) return true
            val mfg = record.deviceManufacturer.trim().lowercase(Locale.US)
            val model = record.deviceModel.trim().lowercase(Locale.US)
            if (mfg.contains("robolectric") || model.contains("robolectric")) return true
            if (
                model.contains("sdk_gphone") ||
                model.contains("google_sdk") ||
                model.contains("sdk_pc") ||
                model.contains("android sdk built for") ||
                model == "emulator" ||
                model == "simulator" ||
                mfg == "genymotion"
            ) {
                return true
            }
            return false
        }
    }

    private val _session = MutableStateFlow<AdminSession?>(null)
    val session: StateFlow<AdminSession?> = _session.asStateFlow()

    fun currentActiveSession(): AdminSession? {
        val active = _session.value ?: return null
        if (active.isExpired(clockProvider())) {
            _session.value = null
            return null
        }
        return active
    }

    fun clearSessionLocally() {
        _session.value = null
    }

    suspend fun login(passcode: String): AdminResult<AdminSession> {
        val clean = passcode.trim()
        if (clean.isEmpty()) {
            return AdminResult.Failure("Enter your administrator passcode.")
        }

        val req = JSONObject().apply {
            put("action", "login")
            put("passcode", clean)
        }

        return when (val res = executeRequest(req, requiresSession = false)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> {
                val obj = res.data
                val token = obj.optString("session_token", "")
                val expiresIso = obj.optString("expires_at", "")
                val mustChange = obj.optBoolean("must_change_passcode", false)
                if (token.isBlank()) {
                    AdminResult.Failure("Server did not return a valid session token.")
                } else {
                    val expiresMs = parseIsoToEpochMs(expiresIso)
                        ?: (clockProvider() + 12 * 3600 * 1000L)
                    val newSession = AdminSession(
                        sessionToken = token,
                        expiresAtIso = expiresIso,
                        expiresAtEpochMs = expiresMs,
                        mustChangePasscode = mustChange
                    )
                    _session.value = newSession
                    AdminResult.Success(newSession)
                }
            }
        }
    }

    suspend fun logout() {
        val active = _session.value
        _session.value = null
        if (active != null) {
            val req = JSONObject().apply {
                put("action", "logout")
                put("session_token", active.sessionToken)
            }
            runCatching {
                transport.post(
                    url = endpointUrlProvider(),
                    publishableKey = publishableKeyProvider(),
                    sessionToken = active.sessionToken,
                    jsonBody = req.toString()
                )
            }
        }
    }

    suspend fun changePasscode(
        currentPasscode: String,
        newPasscode: String
    ): AdminResult<Boolean> {
        val req = JSONObject().apply {
            put("action", "change_passcode")
            put("current_passcode", currentPasscode.trim())
            put("new_passcode", newPasscode.trim())
        }

        return when (val res = executeRequest(req, requiresSession = true)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> {
                _session.value = _session.value?.copy(mustChangePasscode = false)
                AdminResult.Success(true)
            }
        }
    }

    suspend fun fetchDashboardSnapshot(
        dateFilter: AdminDateFilter,
        channelFilter: AdminChannelFilter,
        searchQuery: String,
        sourceFilter: AdminSourceFilter = AdminSourceFilter.ALL
    ): AdminResult<AdminDashboardSnapshot> {
        val overviewReq = JSONObject().apply {
            put("action", "dashboard_overview")
            put("date_filter", dateFilter.apiValue)
            put("channel", channelFilter.apiValue)
            put("source", sourceFilter.apiValue)
        }

        val overviewRes = executeRequest(overviewReq, requiresSession = true)
        val overviewJson = when (overviewRes) {
            is AdminResult.Unauthorized -> return overviewRes
            is AdminResult.Failure -> return overviewRes
            is AdminResult.Success -> overviewRes.data
        }

        val listReq = JSONObject().apply {
            put("action", "installations")
            put("date_filter", dateFilter.apiValue)
            put("channel", channelFilter.apiValue)
            put("source", sourceFilter.apiValue)
            put("search", searchQuery.trim())
        }

        val listRes = executeRequest(listReq, requiresSession = true)
        val listJson = when (listRes) {
            is AdminResult.Unauthorized -> return listRes
            is AdminResult.Failure -> return listRes
            is AdminResult.Success -> listRes.data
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
            defaultChannel = "stable"
        )
        val betaTracking = parseChannelSummary(
            overviewJson.optJSONObject("beta_tracking"),
            defaultChannel = "beta"
        )

        val installsArr = listJson.optJSONArray("installations") ?: JSONArray()
        val installations = buildList {
            for (i in 0 until installsArr.length()) {
                val item = installsArr.optJSONObject(i) ?: continue
                val record = parseInstallationRecord(item)
                if (!isTestingOrEmulatorRecord(record)) {
                    add(record)
                }
            }
        }

        val statsResetAtIso = if (overviewJson.isNull("stats_reset_at")) {
            null
        } else {
            overviewJson.optString("stats_reset_at", "").takeIf { it.isNotBlank() }
        }

        return AdminResult.Success(
            AdminDashboardSnapshot(
                stats = stats,
                stableTracking = stableTracking,
                betaTracking = betaTracking,
                installations = installations,
                syncedAtIso = overviewJson.optString("synced_at", null),
                statsResetAtIso = statsResetAtIso
            )
        )
    }

    suspend fun fetchDeviceDetail(installationId: String): AdminResult<AdminInstallationRecord> {
        val req = JSONObject().apply {
            put("action", "device_detail")
            put("installation_id", installationId)
        }
        return when (val res = executeRequest(req, requiresSession = true)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> {
                val deviceObj = res.data.optJSONObject("device")
                    ?: res.data.optJSONObject("installation")
                    ?: return AdminResult.Failure("Device details missing in response.")
                AdminResult.Success(parseInstallationRecord(deviceObj))
            }
        }
    }

    suspend fun deleteDeviceLocation(installationId: String): AdminResult<Boolean> {
        val req = JSONObject().apply {
            put("action", "delete_device_location")
            put("installation_id", installationId)
        }
        return when (val res = executeRequest(req, requiresSession = true)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> AdminResult.Success(true)
        }
    }

    /**
     * Permanently deletes a single device installation record and records a tombstone
     * in `deleted_installations` so it never automatically reappears via background sync.
     */
    suspend fun deleteDevice(installationId: String): AdminResult<Int> {
        val cleanId = installationId.trim()
        if (cleanId.isEmpty()) {
            return AdminResult.Failure("Invalid installation ID.")
        }
        val req = JSONObject().apply {
            put("action", "delete_device")
            put("installation_id", cleanId)
        }
        return when (val res = executeRequest(req, requiresSession = true)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> AdminResult.Success(
                res.data.optInt("deleted_count", 1).coerceAtLeast(1)
            )
        }
    }

    /**
     * Permanently deletes multiple selected device installation records in bulk and
     * records tombstones in `deleted_installations` so they never reappear via background sync.
     */
    suspend fun deleteDevicesBulk(installationIds: Collection<String>): AdminResult<Int> {
        val cleanIds = installationIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanIds.isEmpty()) {
            return AdminResult.Failure("No devices selected for deletion.")
        }
        val arr = JSONArray()
        cleanIds.forEach { arr.put(it) }

        val req = JSONObject().apply {
            put("action", "delete_devices_bulk")
            put("installation_ids", arr)
        }
        return when (val res = executeRequest(req, requiresSession = true)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> AdminResult.Success(
                res.data.optInt("deleted_count", cleanIds.size).coerceAtLeast(1)
            )
        }
    }

    /**
     * Permanently clears all historical installation statistics and device records so
     * installation tracking starts fresh from now only.
     */
    suspend fun resetAllInstallations(): AdminResult<String?> {
        val req = JSONObject().apply {
            put("action", "reset_all_installations")
        }
        return when (val res = executeRequest(req, requiresSession = true)) {
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
            is AdminResult.Success -> {
                val resetIso = res.data.optString(
                    "reset_at",
                    res.data.optString("synced_at", "")
                ).takeIf { it.isNotBlank() }
                AdminResult.Success(resetIso)
            }
        }
    }

    private suspend fun executeRequest(
        payload: JSONObject,
        requiresSession: Boolean
    ): AdminResult<JSONObject> {
        val endpoint = endpointUrlProvider().trim()
        val pubKey = publishableKeyProvider().trim()
        if (!endpoint.startsWith("https://") || pubKey.isBlank()) {
            return AdminResult.Failure("Supabase endpoint is not configured.")
        }

        val sessionToken = if (requiresSession) {
            val active = currentActiveSession()
            if (active == null) {
                return AdminResult.Unauthorized("Session expired. Please re-enter passcode.")
            }
            active.sessionToken
        } else {
            null
        }

        return try {
            val httpRes = transport.post(
                url = endpoint,
                publishableKey = pubKey,
                sessionToken = sessionToken,
                jsonBody = payload.toString()
            )
            val json = runCatching { JSONObject(httpRes.body) }.getOrDefault(JSONObject())

            when {
                httpRes.statusCode == 401 || httpRes.statusCode == 403 -> {
                    if (requiresSession) _session.value = null
                    val err = json.optString("error", "Unauthorized administrator access.")
                    AdminResult.Unauthorized(err)
                }
                httpRes.isSuccess && json.optBoolean("ok", true) -> {
                    AdminResult.Success(json)
                }
                else -> {
                    val err = json.optString("error", "Request failed (HTTP ${httpRes.statusCode}).")
                    AdminResult.Failure(err)
                }
            }
        } catch (e: Exception) {
            AdminResult.Failure(e.message ?: "Network error contacting Admin server.")
        }
    }

    private fun parseChannelSummary(
        obj: JSONObject?,
        defaultChannel: String
    ): ChannelTrackingSummary {
        if (obj == null) return ChannelTrackingSummary(channel = defaultChannel)
        val breakdownArr = obj.optJSONArray("version_breakdown") ?: JSONArray()
        val breakdown = buildList {
            for (i in 0 until breakdownArr.length()) {
                val vb = breakdownArr.optJSONObject(i) ?: continue
                add(
                    VersionBreakdownItem(
                        version = vb.optString("version", "unknown"),
                        count = vb.optInt("count", 0)
                    )
                )
            }
        }
        val latest = if (obj.isNull("latest_published_version")) {
            null
        } else {
            obj.optString("latest_published_version", "").takeIf { it.isNotBlank() }
        }
        return ChannelTrackingSummary(
            channel = obj.optString("channel", defaultChannel),
            latestPublishedVersion = latest,
            totalInstallations = obj.optInt("total_installations", 0),
            newInstallations = obj.optInt("new_installations", 0),
            activeDevices = obj.optInt("active_devices", 0),
            upToDateCount = obj.optInt("up_to_date_count", 0),
            updateAvailableCount = obj.optInt("update_available_count", 0),
            versionBreakdown = breakdown
        )
    }

    private fun parseInstallationRecord(item: JSONObject): AdminInstallationRecord {
        val locObj = item.optJSONObject("location")
        val hasLoc = item.optBoolean("has_location", locObj != null)
        val location = if (hasLoc && locObj != null && !locObj.isNull("latitude") && !locObj.isNull("longitude")) {
            AdminDeviceLocation(
                latitude = locObj.optDouble("latitude", 0.0),
                longitude = locObj.optDouble("longitude", 0.0),
                approximateLocation = if (locObj.isNull("approximate_location")) null else locObj.optString("approximate_location"),
                accuracyMeters = if (locObj.isNull("accuracy_meters")) null else locObj.optDouble("accuracy_meters").toFloat(),
                capturedAtIso = locObj.optString("location_captured_at", locObj.optString("captured_at", "")),
                retentionDays = locObj.optInt("retention_days", 30)
            )
        } else {
            null
        }

        val activityArr = item.optJSONArray("recent_activity") ?: JSONArray()
        val recentActivity = buildList {
            for (i in 0 until activityArr.length()) {
                val ev = activityArr.optJSONObject(i) ?: continue
                add(
                    AdminActivityEvent(
                        eventType = ev.optString("event_type", "active"),
                        appVersion = ev.optString("app_version", ""),
                        releaseChannel = ev.optString("release_channel", "stable"),
                        occurredAtIso = ev.optString("occurred_at", ev.optString("recorded_at", "")),
                        installationSource = ev.optString("installation_source", "").takeIf { it.isNotBlank() },
                        previousAppVersion = ev.optString("previous_app_version", "").takeIf { it.isNotBlank() }
                    )
                )
            }
        }

        val historyArr = item.optJSONArray("update_history") ?: JSONArray()
        val updateHistory = buildList {
            for (i in 0 until historyArr.length()) {
                val h = historyArr.optJSONObject(i) ?: continue
                add(
                    AdminUpdateHistoryEntry(
                        previousVersion = h.optString("previous_version", ""),
                        previousVersionCode = h.optInt("previous_version_code", -1).takeIf { it > 0 },
                        newVersion = h.optString("new_version", ""),
                        newVersionCode = h.optInt("new_version_code", -1).takeIf { it > 0 },
                        releaseChannel = h.optString("release_channel", "stable"),
                        installationSource = h.optString(
                            "installation_source",
                            InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue
                        ),
                        previousInstallationSource = h.optString("previous_installation_source", "")
                            .takeIf { it.isNotBlank() },
                        updatedAtIso = h.optString("updated_at", "")
                    )
                )
            }
        }

        val prevVersion = if (item.isNull("previous_app_version")) {
            null
        } else {
            item.optString("previous_app_version", "").takeIf { it.isNotBlank() }
        }
        val prevVersionCode = if (item.isNull("previous_app_version_code")) {
            null
        } else {
            item.optInt("previous_app_version_code", -1).takeIf { it > 0 }
        }
        val lastUpdated = if (item.isNull("last_updated_at")) {
            null
        } else {
            item.optString("last_updated_at", "").takeIf { it.isNotBlank() }
        }
        val sdkInt = if (item.isNull("android_sdk_int")) {
            null
        } else {
            item.optInt("android_sdk_int", 0).takeIf { it > 0 }
        }

        val rawSource = if (item.isNull("installation_source")) {
            InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue
        } else {
            item.optString(
                "installation_source",
                InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue
            ).ifBlank { InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue }
        }

        val prevSource = if (item.isNull("previous_installation_source")) {
            null
        } else {
            item.optString("previous_installation_source", "").takeIf { it.isNotBlank() }
        }

        val installerPkg = if (item.isNull("installer_package")) {
            null
        } else {
            item.optString("installer_package", "").takeIf { it.isNotBlank() }
        }

        return AdminInstallationRecord(
            installationId = item.optString("installation_id", ""),
            appVersion = item.optString("app_version", "unknown"),
            appVersionCode = item.optInt("app_version_code", 0),
            releaseChannel = item.optString("release_channel", "stable"),
            previousAppVersion = prevVersion,
            previousAppVersionCode = prevVersionCode,
            updateStatus = item.optString("update_status", "up_to_date"),
            installationSource = InstallationSourceCategory.fromRawSource(rawSource).apiValue,
            previousInstallationSource = prevSource,
            installerPackage = installerPkg,
            updateCount = item.optInt("update_count", updateHistory.size),
            updateHistory = updateHistory,
            installedAtIso = item.optString("installed_at", ""),
            lastActiveAtIso = item.optString("last_active_at", ""),
            lastUpdatedAtIso = lastUpdated,
            deviceManufacturer = item.optString("device_manufacturer", "Unknown"),
            deviceModel = item.optString("device_model", "Unknown"),
            androidVersion = item.optString("android_version", "Unknown"),
            androidSdkInt = sdkInt,
            isPhysicalDevice = item.optBoolean("is_physical_device", true),
            hasLocation = location != null,
            location = location,
            recentActivity = recentActivity
        )
    }

    private fun parseIsoToEpochMs(iso: String): Long? {
        if (iso.isBlank()) return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            "yyyy-MM-dd'T'HH:mm:ssX"
        )
        for (p in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(p, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(iso)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
