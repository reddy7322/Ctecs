package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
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
        val body: String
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
            recorded.add(RecordedRequest(req.method, req.url.toString(), bodyStr))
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

    @Test
    fun workerConfig_centralizedBaseUrlAndEndpoints_areValidHttpsWithoutDoubleSlashes() {
        assertEquals("https://app.ctecs.workers.dev/", CtecsWorkerConfig.BASE_URL)
        assertEquals("https://app.ctecs.workers.dev/api/track/install", CtecsWorkerConfig.TRACK_INSTALL_URL)
        assertEquals("https://app.ctecs.workers.dev/api/track/device", CtecsWorkerConfig.TRACK_DEVICE_URL)
        assertEquals("https://app.ctecs.workers.dev/api/ping", CtecsWorkerConfig.PING_URL)
        assertEquals("https://app.ctecs.workers.dev/api/stats", CtecsWorkerConfig.STATS_URL)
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
            CtecsWorkerConfig.STABLE_DOWNLOAD_URL,
            CtecsWorkerConfig.DOWNLOAD_URL,
            CtecsWorkerConfig.RELEASES_API_URL,
            CtecsWorkerConfig.WHATS_NEW_API_URL
        )
        allUrls.forEach { url ->
            assertTrue("Expected official Worker URL: $url", CtecsWorkerConfig.isOfficialWorkerUrl(url))
            assertFalse("Unexpected double slash in path: $url", url.removePrefix("https://").contains("//"))
        }

        // Reject old domain, insecure HTTP, lookalike hosts, and userinfo tricks
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("https://ctecs.tvtel.workers.dev/"))
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("http://app.ctecs.workers.dev/"))
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("https://app.ctecs.workers.dev.evil.example/"))
        assertFalse(CtecsWorkerConfig.isOfficialWorkerUrl("https://user@app.ctecs.workers.dev/"))
        assertTrue(CtecsWorkerConfig.matchesOfficialPath("https://app.ctecs.workers.dev/stable/", "stable"))
        assertEquals("https://app.ctecs.workers.dev/api/ping", CtecsWorkerConfig.resolveUrl("/api/ping"))
        val rejected = runCatching { CtecsWorkerConfig.resolveUrl("//evil.example/api") }.isFailure
        assertTrue("Protocol-relative override must be rejected", rejected)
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
    fun firstInstall_registersOnceWithRandomUuid_andRepeatLaunchDoesNotDuplicate() = runBlocking {
        var nowMs = 1_700_000_000_000L
        val recorded = mutableListOf<RecordedRequest>()
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ -> jsonResponse(req, 200, """{"ok":true}""") },
            deviceInfoProvider = {
                WorkerTrackingDeviceInfo("1.0.50", 1050, "stable", "15", 35, "TestOEM", "TestPhone")
            },
            clockMs = { nowMs }
        )

        val firstId = client.getOrCreateDeviceId()
        assertEquals(firstId, UUID.fromString(firstId).toString())
        assertEquals(firstId, client.getOrCreateDeviceId())

        // First launch: install + ping (device signature saved with install)
        val firstResult = client.syncOnForeground()
        assertTrue(firstResult.installSent)
        assertFalse(firstResult.deviceSent)
        assertTrue(firstResult.pingSent)
        assertFalse(firstResult.hadNetworkFailure)
        assertEquals(listOf(
            "POST ${CtecsWorkerConfig.TRACK_INSTALL_URL}",
            "POST ${CtecsWorkerConfig.PING_URL}"
        ), recorded.map { "${it.method} ${it.url}" })

        val installJson = JSONObject(recorded.first().body)
        assertEquals(firstId, installJson.getString("deviceId"))
        assertEquals("1.0.50", installJson.getString("versionName"))
        assertEquals(1050, installJson.getInt("versionCode"))
        assertEquals("android", installJson.getString("platform"))

        // Immediate repeat launch: zero requests sent
        recorded.clear()
        nowMs += 60_000L
        val secondResult = client.syncOnForeground()
        assertFalse(secondResult.installSent)
        assertFalse(secondResult.deviceSent)
        assertFalse(secondResult.pingSent)
        assertTrue(recorded.isEmpty())

        // After 6+ hours: ping only (still no duplicate install or device event)
        nowMs += WorkerTrackingClient.MIN_PING_INTERVAL_MS
        val thirdResult = client.syncOnForeground()
        assertFalse(thirdResult.installSent)
        assertFalse(thirdResult.deviceSent)
        assertTrue(thirdResult.pingSent)
        assertEquals(listOf("POST ${CtecsWorkerConfig.PING_URL}"), recorded.map { "${it.method} ${it.url}" })
    }

    @Test
    fun appVersionUpgrade_sendsDeviceUpdateOnly_neverRecountsInstall() = runBlocking {
        var nowMs = 1_700_000_000_000L
        var currentInfo = WorkerTrackingDeviceInfo("1.0.50", 1050, "stable", "15", 35, "TestOEM", "TestPhone")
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

        // Simulate app upgrade to 1.0.51 within same 6h window
        recorded.clear()
        nowMs += 10 * 60_000L
        currentInfo = currentInfo.copy(appVersionName = "1.0.51", appVersionCode = 1051)
        val upgradeResult = client.syncOnForeground()
        assertFalse(upgradeResult.installSent)
        assertTrue(upgradeResult.deviceSent)
        assertFalse(upgradeResult.pingSent)
        assertEquals(listOf("POST ${CtecsWorkerConfig.TRACK_DEVICE_URL}"), recorded.map { "${it.method} ${it.url}" })

        val deviceJson = JSONObject(recorded.first().body)
        assertEquals(originalId, deviceJson.getString("deviceId"))
        assertEquals("1.0.51", deviceJson.getString("versionName"))
        assertEquals(1051, deviceJson.getInt("versionCode"))

        // Subsequent launch on same upgraded version sends nothing
        recorded.clear()
        nowMs += 10 * 60_000L
        val repeatResult = client.syncOnForeground()
        assertFalse(repeatResult.deviceSent)
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun offlineAndServerErrors_applyExponentialBackoff_andRecoverCleanly() = runBlocking {
        var nowMs = 1_700_000_000_000L
        var shouldFailOffline = true
        val recorded = mutableListOf<RecordedRequest>()
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ ->
                if (shouldFailOffline) {
                    throw IOException("offline")
                }
                jsonResponse(req, 200, """{"ok":true}""")
            },
            deviceInfoProvider = {
                WorkerTrackingDeviceInfo("1.0.50", 1050, "stable", "15", 35, "TestOEM", "TestPhone")
            },
            clockMs = { nowMs }
        )

        val fail1 = client.syncOnForeground()
        assertTrue(fail1.hadNetworkFailure)
        assertFalse(client.isInstallReported())
        assertEquals(1, client.consecutiveFailures())
        val retryAt1 = client.nextRetryAtMs()
        assertEquals(nowMs + WorkerTrackingClient.BASE_RETRY_BACKOFF_MS, retryAt1)

        // Calling again before backoff expires sends zero network calls
        recorded.clear()
        nowMs += 60_000L
        val skipped = client.syncOnForeground()
        assertTrue(skipped.skippedDueToBackoff)
        assertTrue(recorded.isEmpty())

        // Server comes back online after backoff window -> succeeds and clears backoff
        shouldFailOffline = false
        nowMs = retryAt1
        val recovered = client.syncOnForeground()
        assertTrue(recovered.installSent)
        assertTrue(recovered.pingSent)
        assertFalse(recovered.hadNetworkFailure)
        assertEquals(0, client.consecutiveFailures())
        assertEquals(0L, client.nextRetryAtMs())
        assertTrue(client.isInstallReported())
    }

    @Test
    fun fetchStats_parsesSupportedFieldsAndHandlesMissingOrErrorGracefully() = runBlocking {
        var responseCode = 200
        var responseBody = """{"totalInstalls":42,"activeDevices":19,"totalDownloads":105}"""
        val recorded = mutableListOf<RecordedRequest>()
        val client = WorkerTrackingClient(
            context = context,
            httpClient = buildMockClient(recorded) { req, _ -> jsonResponse(req, responseCode, responseBody) }
        )

        val okResult = client.fetchStats()
        assertTrue(okResult.isSuccess)
        val snap = okResult.getOrThrow()
        assertEquals("GET", recorded.first().method)
        assertEquals(CtecsWorkerConfig.STATS_URL, recorded.first().url)
        assertEquals(42L, snap.totalInstalls)
        assertEquals(19L, snap.activeDevices)
        assertEquals(105L, snap.totalDownloads)
        assertNull(snap.totalPings)

        responseCode = 503
        responseBody = """{"error":"unavailable"}"""
        val errResult = client.fetchStats()
        assertTrue(errResult.isFailure)

        // Clear prefs creates a fresh independent UUID (random, not hardware-derived)
        val id1 = client.getOrCreateDeviceId()
        context.getSharedPreferences(WorkerTrackingClient.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val id2 = client.getOrCreateDeviceId()
        assertNotEquals(id1, id2)
    }
}
