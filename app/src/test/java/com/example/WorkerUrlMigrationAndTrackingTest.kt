package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.analytics.DeviceActivityCategory
import com.example.analytics.WorkerTrackingClient
import com.example.analytics.WorkerTrackingDeviceInfo
import com.example.network.CtecsWorkerConfig
import com.example.ui.settings.CTECS_OFFICIAL_WEBSITE_URL
import com.example.ui.settings.CTECS_SHARE_MESSAGE
import com.example.ui.settings.buildCtecsShareChooserIntent
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WorkerUrlMigrationAndTrackingTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(WorkerTrackingClient.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private data class RecordedRequest(
        val method: String,
        val url: String,
        val body: String,
        val authHeader: String?
    )

    private fun buildMockClient(
        recorded: MutableList<RecordedRequest>,
        handler: (Request, String) -> Response
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request()
            val bodyStr = req.body?.let { body ->
                val buffer = Buffer()
                body.writeTo(buffer)
                buffer.readUtf8()
            }.orEmpty()
            recorded.add(
                RecordedRequest(
                    method = req.method,
                    url = req.url.toString(),
                    body = bodyStr,
                    authHeader = req.header("Authorization")
                )
            )
            handler(req, bodyStr)
        }
        .build()

    private fun jsonResponse(request: Request, code: Int, json: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "ERR")
            .body(json.toResponseBody("application/json".toMediaType()))
            .build()

    private fun sampleDeviceInfo(
        appVersionName: String = "2.0",
        appVersionCode: Int = 2000
    ) = WorkerTrackingDeviceInfo(
        deviceName = "Samsung SM-S928B",
        manufacturer = "Samsung",
        brand = "samsung",
        model = "SM-S928B",
        androidVersion = "16",
        androidApiLevel = 36,
        appVersionName = appVersionName,
        appVersionCode = appVersionCode,
        architecture = "arm64-v8a",
        releaseChannel = "stable",
        os = "Android"
    )

    @Test
    fun workerConfig_centralizedBaseUrlAndEndpoints_areValidHttpsWithoutDoubleSlashes() {
        assertEquals("https://app.ctecs.workers.dev/", CtecsWorkerConfig.BASE_URL)
        assertEquals("https://app.ctecs.workers.dev/api/track/install", CtecsWorkerConfig.TRACK_INSTALL_URL)
        assertEquals("https://app.ctecs.workers.dev/api/track/device", CtecsWorkerConfig.TRACK_DEVICE_URL)
        assertEquals("https://app.ctecs.workers.dev/api/ping", CtecsWorkerConfig.PING_URL)
        assertEquals("https://app.ctecs.workers.dev/api/stats", CtecsWorkerConfig.STATS_URL)
        assertEquals("https://app.ctecs.workers.dev/api/devices", CtecsWorkerConfig.DEVICES_API_URL)
        assertEquals("https://app.ctecs.workers.dev/stable", CtecsWorkerConfig.STABLE_DOWNLOAD_URL)
        assertEquals("https://app.ctecs.workers.dev/download", CtecsWorkerConfig.DOWNLOAD_URL)
        assertEquals("https://app.ctecs.workers.dev/api/releases", CtecsWorkerConfig.RELEASES_API_URL)
        assertEquals("https://app.ctecs.workers.dev/api/whats-new", CtecsWorkerConfig.WHATS_NEW_API_URL)

        val allUrls = listOf(
            CtecsWorkerConfig.BASE_URL,
            CtecsWorkerConfig.TRACK_INSTALL_URL,
            CtecsWorkerConfig.TRACK_DEVICE_URL,
            CtecsWorkerConfig.PING_URL,
            CtecsWorkerConfig.STATS_URL,
            CtecsWorkerConfig.DEVICES_API_URL,
            CtecsWorkerConfig.STABLE_DOWNLOAD_URL,
            CtecsWorkerConfig.DOWNLOAD_URL,
            CtecsWorkerConfig.RELEASES_API_URL,
            CtecsWorkerConfig.WHATS_NEW_API_URL
        )
        allUrls.forEach { url ->
            assertTrue("Expected official Worker URL: $url", CtecsWorkerConfig.isOfficialWorkerUrl(url))
            assertFalse("Unexpected double slash in path: $url", url.removePrefix("https://").contains("//"))
        }

        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("https://ctecs.tvtel.workers.dev/"))
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("http://app.ctecs.workers.dev/"))
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("https://app.ctecs.workers.dev.evil.example/"))
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("https://user@app.ctecs.workers.dev/"))
        assertTrue(CtecsWorkerConfig.matchesOfficialPath("https://app.ctecs.workers.dev/stable/", "stable"))
        assertEquals("https://app.ctecs.workers.dev/api/ping", CtecsWorkerConfig.resolveUrl("/api/ping"))
        assertTrue(runCatching { CtecsWorkerConfig.resolveUrl("//evil.example/api") }.isFailure)
    }

    @Test
    fun deviceNameResolutionAndSanitization_avoidDuplicationAndControlChars() {
        assertEquals(
            "Samsung SM-S928B",
            WorkerTrackingDeviceInfo.resolveDeviceDisplayName("samsung", "samsung", "SM-S928B")
        )
        assertEquals(
            "Google Pixel 9 Pro",
            WorkerTrackingDeviceInfo.resolveDeviceDisplayName("Google", "google", "Pixel 9 Pro")
        )
        assertEquals(
            "Samsung Galaxy S24",
            WorkerTrackingDeviceInfo.resolveDeviceDisplayName("Samsung", "samsung", "Samsung Galaxy S24")
        )
        assertEquals(
            "OnePlus CPH2573",
            WorkerTrackingDeviceInfo.resolveDeviceDisplayName("OnePlus\u0000\n", "oneplus", "CPH2573\t\u0007")
        )
        val longRaw = "A".repeat(200)
        assertEquals(96, WorkerTrackingDeviceInfo.sanitizeField(longRaw, 96).length)
    }

    @Test
    fun settingsShareConstantsAndIntent_useNewWorkerUrlAndExcludeOldDomain() {
        assertEquals("https://app.ctecs.workers.dev/", CTECS_OFFICIAL_WEBSITE_URL)
        assertTrue(CTECS_SHARE_MESSAGE.contains("https://app.ctecs.workers.dev/"))
        assertFalse(CTECS_SHARE_MESSAGE.contains("ctecs.tvtel.workers.dev"))

        val chooser = buildCtecsShareChooserIntent(context)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val target = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_SEND, target?.action)
        assertEquals("text/plain", target?.type)
        val sharedText = target?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(sharedText.contains("https://app.ctecs.workers.dev/"))
        assertFalse(sharedText.contains("ctecs.tvtel.workers.dev"))
    }

    @Test
    fun firstInstall_registersOnceWithFullDevicePayload_andRepeatLaunchDoesNotDuplicate() = runBlocking {
        var nowMs = 1_700_000_000_000L
        val recorded = mutableListOf<RecordedRequest>()
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ -> jsonResponse(req, 200, """{"ok":true}""") },
            deviceInfoProvider = { sampleDeviceInfo() },
            clockMs = { nowMs }
        )

        val firstId = client.getOrCreateDeviceId()
        assertEquals(firstId, UUID.fromString(firstId).toString())
        assertEquals(firstId, client.getOrCreateDeviceId())

        val firstResult = client.syncOnForeground()
        assertTrue(firstResult.installSent)
        assertFalse(firstResult.deviceSent)
        assertTrue(firstResult.pingSent)
        assertFalse(firstResult.hadNetworkFailure)
        assertEquals(
            listOf(
                "POST ${CtecsWorkerConfig.TRACK_INSTALL_URL}",
                "POST ${CtecsWorkerConfig.PING_URL}"
            ),
            recorded.map { "${it.method} ${it.url}" }
        )

        val installJson = JSONObject(recorded.first().body)
        assertEquals(firstId, installJson.getString("device_id"))
        assertEquals("Samsung SM-S928B", installJson.getString("device_name"))
        assertEquals("Samsung", installJson.getString("manufacturer"))
        assertEquals("samsung", installJson.getString("brand"))
        assertEquals("SM-S928B", installJson.getString("model"))
        assertEquals("16", installJson.getString("android_version"))
        assertEquals(36, installJson.getInt("android_api_level"))
        assertEquals("2.0", installJson.getString("app_version"))
        assertEquals(2000, installJson.getInt("app_version_code"))
        assertEquals("arm64-v8a", installJson.getString("architecture"))
        assertEquals("Android", installJson.getString("os"))
        assertTrue(installJson.getBoolean("is_new_install"))
        assertEquals(Instant.ofEpochMilli(nowMs).toString(), installJson.getString("first_seen"))

        val pingJson = JSONObject(recorded[1].body)
        assertFalse(pingJson.getBoolean("is_new_install"))
        assertEquals("ping", pingJson.getString("event"))
        assertEquals("SM-S928B", pingJson.getString("model"))

        // Repeat launch immediately sends zero requests
        recorded.clear()
        nowMs += 60_000L
        val repeatResult = client.syncOnForeground()
        assertFalse(repeatResult.installSent)
        assertFalse(repeatResult.deviceSent)
        assertFalse(repeatResult.pingSent)
        assertTrue(recorded.isEmpty())

        // After 6+ hours: ping only with is_new_install = false
        nowMs += WorkerTrackingClient.MIN_PING_INTERVAL_MS
        val returningResult = client.syncOnForeground()
        assertFalse(returningResult.installSent)
        assertFalse(returningResult.deviceSent)
        assertTrue(returningResult.pingSent)
        assertEquals(listOf("POST ${CtecsWorkerConfig.PING_URL}"), recorded.map { "${it.method} ${it.url}" })
        assertFalse(JSONObject(recorded.first().body).getBoolean("is_new_install"))
    }

    @Test
    fun appVersionUpgrade_sendsDeviceUpdateWithIsNewInstallFalse_andPreservesFirstSeen() = runBlocking {
        var nowMs = 1_700_000_000_000L
        val installTime = nowMs
        var currentInfo = sampleDeviceInfo(appVersionName = "1.9", appVersionCode = 1900)
        val recorded = mutableListOf<RecordedRequest>()
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ -> jsonResponse(req, 200, """{"ok":true}""") },
            deviceInfoProvider = { currentInfo },
            clockMs = { nowMs }
        )

        val originalId = client.getOrCreateDeviceId()
        client.syncOnForeground()
        assertTrue(client.isInstallReported())

        // Upgrade app to 2.0 within 6h ping interval
        recorded.clear()
        nowMs += 15 * 60_000L
        currentInfo = sampleDeviceInfo(appVersionName = "2.0", appVersionCode = 2000)
        val upgradeResult = client.syncOnForeground()
        assertFalse(upgradeResult.installSent)
        assertTrue(upgradeResult.deviceSent)
        assertFalse(upgradeResult.pingSent)
        assertEquals(listOf("POST ${CtecsWorkerConfig.TRACK_DEVICE_URL}"), recorded.map { "${it.method} ${it.url}" })

        val deviceJson = JSONObject(recorded.first().body)
        assertEquals(originalId, deviceJson.getString("device_id"))
        assertEquals("2.0", deviceJson.getString("app_version"))
        assertEquals(2000, deviceJson.getInt("app_version_code"))
        assertFalse(deviceJson.getBoolean("is_new_install"))
        assertEquals("update", deviceJson.getString("app_status"))
        assertEquals(Instant.ofEpochMilli(installTime).toString(), deviceJson.getString("first_seen"))
        assertEquals(Instant.ofEpochMilli(nowMs).toString(), deviceJson.getString("last_seen"))
    }

    @Test
    fun offlineAndServerErrors_applyExponentialBackoff_andRecoverCleanly() = runBlocking {
        var nowMs = 1_700_000_000_000L
        var shouldFailOffline = true
        val recorded = mutableListOf<RecordedRequest>()
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ ->
                if (shouldFailOffline) throw IOException("offline")
                jsonResponse(req, 200, """{"ok":true}""")
            },
            deviceInfoProvider = { sampleDeviceInfo() },
            clockMs = { nowMs }
        )

        val fail = client.syncOnForeground()
        assertTrue(fail.hadNetworkFailure)
        assertFalse(client.isInstallReported())
        assertEquals(1, client.consecutiveFailures())
        val retryAt = client.nextRetryAtMs()
        assertEquals(nowMs + WorkerTrackingClient.BASE_RETRY_BACKOFF_MS, retryAt)

        recorded.clear()
        nowMs += 60_000L
        assertTrue(client.syncOnForeground().skippedDueToBackoff)
        assertTrue(recorded.isEmpty())

        shouldFailOffline = false
        nowMs = retryAt
        val recovered = client.syncOnForeground()
        assertTrue(recovered.installSent)
        assertTrue(recovered.pingSent)
        assertFalse(recovered.hadNetworkFailure)
        assertEquals(0, client.consecutiveFailures())
        assertTrue(client.isInstallReported())
    }

    @Test
    fun fetchStats_andFetchDevices_parseSnakeCaseLegacyRecords_authAndActivityThresholds() = runBlocking {
        val nowMs = 1_700_000_000_000L
        val activeIso = Instant.ofEpochMilli(nowMs - 2 * 60_000L).toString()
        val recentIso = Instant.ofEpochMilli(nowMs - 3 * 60 * 60_000L).toString()
        val inactiveIso = Instant.ofEpochMilli(nowMs - 48 * 60 * 60_000L).toString()
        val recorded = mutableListOf<RecordedRequest>()

        var nextResponse: (Request) -> Response = { req ->
            jsonResponse(
                req,
                200,
                """{
                    "total_downloads": 250,
                    "total_installs": 120,
                    "unique_devices": 95,
                    "device_names": ["Samsung SM-S928B", "OnePlus CPH2573"],
                    "by_version": {"2.0": 70, "1.9": 25},
                    "updated_at": "$activeIso"
                }"""
            )
        }
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ -> nextResponse(req) },
            clockMs = { nowMs }
        )

        val stats = client.fetchStats().getOrThrow()
        assertEquals(250L, stats.totalDownloads)
        assertEquals(120L, stats.totalInstalls)
        assertEquals(95L, stats.uniqueDevices)
        assertEquals(listOf("Samsung SM-S928B", "OnePlus CPH2573"), stats.deviceNames)
        assertEquals(70L, stats.byVersion["2.0"])
        assertEquals(activeIso, stats.updatedAt)

        // Admin-protected /api/devices rejects unauthorized callers cleanly
        nextResponse = { req -> jsonResponse(req, 401, """{"error":"unauthorized"}""") }
        assertTrue(client.fetchDevices(adminToken = null).isFailure)
        assertNull(recorded.last().authHeader)

        // Authorized request passes filters + Bearer header and parses both rich & legacy records
        nextResponse = { req ->
            jsonResponse(
                req,
                200,
                """{
                    "total": 3,
                    "has_more": false,
                    "updated_at": "$activeIso",
                    "devices": [
                        {
                            "device_name": "Samsung SM-S928B",
                            "manufacturer": "Samsung",
                            "brand": "samsung",
                            "model": "SM-S928B",
                            "android_version": "16",
                            "android_api_level": 36,
                            "app_version": "2.0",
                            "app_version_code": 2000,
                            "architecture": "arm64-v8a",
                            "os": "Android",
                            "first_seen": "$inactiveIso",
                            "last_seen": "$activeIso",
                            "pings": 14
                        },
                        {
                            "model": "LegacyModelX",
                            "os": "Android",
                            "version": "1.8",
                            "first_seen": "$inactiveIso",
                            "last_seen": "$recentIso",
                            "pings": 3
                        },
                        {
                            "manufacturer": "Google",
                            "model": "Pixel 9 Pro",
                            "android_version": "16",
                            "app_version": "1.9",
                            "last_seen": "$inactiveIso",
                            "pings": 1
                        }
                    ]
                }"""
            )
        }
        val page = client.fetchDevices(
            adminToken = "test-runtime-token",
            searchQuery = "Samsung",
            manufacturer = "Samsung",
            androidVersion = "16",
            appVersion = "2.0",
            limit = 25,
            offset = 0
        ).getOrThrow()

        val lastReq = recorded.last()
        assertEquals("Bearer test-runtime-token", lastReq.authHeader)
        assertTrue(lastReq.url.contains("q=Samsung"))
        assertTrue(lastReq.url.contains("manufacturer=Samsung"))
        assertTrue(lastReq.url.contains("android_version=16"))
        assertTrue(lastReq.url.contains("app_version=2.0"))
        assertTrue(lastReq.url.contains("limit=25"))
        assertEquals(3L, page.totalCount)
        assertFalse(page.hasMore)
        assertEquals(3, page.devices.size)

        assertEquals(DeviceActivityCategory.ACTIVE, page.devices[0].activityCategory(nowMs))
        assertEquals(DeviceActivityCategory.RECENTLY_ACTIVE, page.devices[1].activityCategory(nowMs))
        assertEquals("LegacyModelX", page.devices[1].deviceName)
        assertEquals("1.8", page.devices[1].appVersion)
        assertEquals(DeviceActivityCategory.INACTIVE, page.devices[2].activityCategory(nowMs))

        // Clearing prefs produces a fresh random UUID
        val id1 = client.getOrCreateDeviceId()
        context.getSharedPreferences(WorkerTrackingClient.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val id2 = client.getOrCreateDeviceId()
        assertNotEquals(id1, id2)
    }
}
