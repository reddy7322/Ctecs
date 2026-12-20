package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.CtecsPackageReplacedReceiver
import com.example.update.UpdateDownloadBus
import com.example.update.UpdateDownloadHistoryEntry
import com.example.update.UpdateDownloadProgress
import com.example.update.UpdateDownloadStatus
import com.example.update.UpdateFormatUtils
import com.example.update.UpdateNotificationManager
import com.example.update.UpdatePreferences
import com.example.update.UpdatePreferencesStore
import com.example.update.UpdateWorkScheduler
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmartAppUpdaterTest {

    private lateinit var context: Context
    private lateinit var manager: AppUpdateManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        UpdateDownloadBus.reset()
        manager = AppUpdateManager(context)
        manager.getUpdateDownloadDir().listFiles()?.forEach { it.delete() }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build()
        )
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun mockClient(handler: (Interceptor.Chain) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain) }
            .build()

    private fun byteResponse(
        chain: Interceptor.Chain,
        code: Int,
        data: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ): Response {
        val builder = Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "ERR")
            .body(data.toResponseBody("application/vnd.android.package-archive".toMediaType()))
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private fun sampleRelease(
        tag: String = "v1.0.50",
        version: String = "1.0.50",
        channel: String = "stable",
        apkSize: Long = 100L,
        url: String = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.50/Ctecs-v1.0.50.apk",
        sha: String? = null
    ) = AppReleaseInfo(
        tagName = tag,
        versionName = version,
        releaseName = "Ctecs $tag",
        releaseNotes = "Bug fixes",
        publishedAt = "2026-12-19T00:00:00Z",
        apkDownloadUrl = url,
        apkSize = apkSize,
        htmlUrl = AppUpdateManager.REPO_URL,
        isUpdateAvailable = true,
        channel = channel,
        isBeta = channel == "beta",
        apkFileName = "Ctecs-$tag.apk",
        remoteVersionCode = 100500,
        isPrerelease = channel == "beta",
        hasValidApk = true,
        expectedSha256 = sha
    )

    @Test
    fun `resumable download sends Range header and appends 206 partial content`() = runBlocking {
        val payload = "CTECS-RESUMABLE-APK-CONTENT-0123456789ABCDEF".toByteArray()
        val fileName = "Ctecs-v1.0.50.apk"
        val partialFile = manager.getPartialApkFile(fileName)
        partialFile.writeBytes(payload.copyOfRange(0, 16))

        var capturedRange: String? = null
        val client = mockClient { chain ->
            capturedRange = chain.request().header("Range")
            val rest = payload.copyOfRange(16, payload.size)
            byteResponse(
                chain,
                206,
                rest,
                mapOf("Content-Range" to "bytes 16-${payload.size - 1}/${payload.size}")
            )
        }

        val result = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.50/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = payload.size.toLong(),
            clientOverride = client
        )

        assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("bytes=16-", capturedRange)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
        assertFalse(partialFile.exists())
    }

    @Test
    fun `resumable download restarts cleanly when server replies 200 OK instead of 206`() = runBlocking {
        val payload = "FRESH-FULL-APK-BODY-9876543210".toByteArray()
        val fileName = "Ctecs-v1.0.51.apk"
        manager.getPartialApkFile(fileName).writeBytes("STALE".toByteArray())

        val client = mockClient { chain ->
            byteResponse(chain, 200, payload, mapOf("Content-Length" to payload.size.toString()))
        }

        val result = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.51/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = payload.size.toLong(),
            clientOverride = client
        )

        assertTrue(result.isSuccess)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
    }

    @Test
    fun `resumable download recovers from HTTP 416 range error by restarting`() = runBlocking {
        val payload = "RECOVERED-AFTER-416-DATA".toByteArray()
        val fileName = "Ctecs-v1.0.52.apk"
        manager.getPartialApkFile(fileName).writeBytes(ByteArray(payload.size - 1) { 0x01 })

        val calls = AtomicInteger(0)
        val client = mockClient { chain ->
            if (calls.getAndIncrement() == 0) {
                byteResponse(chain, 416, ByteArray(0))
            } else {
                byteResponse(chain, 200, payload, mapOf("Content-Length" to payload.size.toString()))
            }
        }

        val result = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.52/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = payload.size.toLong(),
            clientOverride = client
        )

        assertTrue(result.isSuccess)
        assertEquals(2, calls.get())
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
    }

    @Test
    fun `resumable download refreshes expired signed URL on HTTP 403`() = runBlocking {
        val payload = "SIGNED-URL-REFRESHED-OK".toByteArray()
        val fileName = "Ctecs-v1.0.53.apk"
        val refreshedUrl = "https://objects.githubusercontent.com/fresh/Ctecs-v1.0.53.apk"
        var sawRefreshed = false

        val client = mockClient { chain ->
            val reqUrl = chain.request().url.toString()
            if (reqUrl == refreshedUrl) {
                sawRefreshed = true
                byteResponse(chain, 200, payload, mapOf("Content-Length" to payload.size.toString()))
            } else {
                byteResponse(chain, 403, ByteArray(0))
            }
        }

        val result = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.53/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = payload.size.toLong(),
            onRefreshDownloadUrl = { refreshedUrl },
            clientOverride = client
        )

        assertTrue(result.isSuccess)
        assertTrue(sawRefreshed)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
    }

    @Test
    fun `resumable download retries transient IOException preserving partial progress`() = runBlocking {
        val payload = "TRANSIENT-RETRY-PRESERVED-APK".toByteArray()
        val fileName = "Ctecs-v1.0.54.apk"
        manager.getPartialApkFile(fileName).writeBytes(payload.copyOfRange(0, 10))
        val attempts = AtomicInteger(0)

        val client = mockClient { chain ->
            if (attempts.getAndIncrement() == 0) {
                throw IOException("Connection reset by peer")
            }
            val rest = payload.copyOfRange(10, payload.size)
            byteResponse(
                chain,
                206,
                rest,
                mapOf("Content-Range" to "bytes 10-${payload.size - 1}/${payload.size}")
            )
        }

        val result = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.54/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = payload.size.toLong(),
            maxRetries = 2,
            clientOverride = client
        )

        assertTrue(result.isSuccess)
        assertEquals(2, attempts.get())
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
    }

    @Test
    fun `pause retains partial file and cancel deletes partial file`() = runBlocking {
        val fileName = "Ctecs-v1.0.55.apk"
        val partial = manager.getPartialApkFile(fileName)
        partial.writeBytes("PARTIAL".toByteArray())

        val pausedRes = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.55/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = 100L,
            shouldPause = { true },
            clientOverride = mockClient { throw AssertionError("Should not hit network when paused") }
        )
        assertTrue(pausedRes.exceptionOrNull() is AppUpdateManager.DownloadPausedException)
        assertTrue("Partial file must stay on pause", partial.exists())

        val cancelledRes = manager.downloadApkResumable(
            downloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.55/$fileName",
            targetFileName = fileName,
            expectedSizeBytes = 100L,
            shouldCancel = { true },
            clientOverride = mockClient { throw AssertionError("Should not hit network when cancelled") }
        )
        assertTrue(cancelledRes.exceptionOrNull() is AppUpdateManager.DownloadCancelledException)
        assertFalse("Partial file must be deleted on cancel", partial.exists())
    }

    @Test
    fun `download rejects unverified third-party source URLs`() = runBlocking {
        val result = manager.downloadApkResumable(
            downloadUrl = "https://evil.example.com/fake-ctecs.apk",
            targetFileName = "evil.apk",
            expectedSizeBytes = 10L
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
    }

    @Test
    fun `SHA-256 verification rejects tampered APK and extracts digests from release body and sidecar`() {
        val content = "REAL-APK-BYTES".toByteArray()
        val expectedHash = sha256Hex(content)
        val file = manager.getCompletedApkFile("Ctecs-v1.0.56.apk")
        file.writeBytes("TAMPERED-BYTES".toByteArray())

        val mismatch = manager.validateDownloadedApk(
            apkFile = file,
            expectedApkSize = file.length(),
            expectedSha256 = expectedHash
        )
        assertFalse(mismatch.isCompatible)
        assertEquals(false, mismatch.sha256Verified)
        assertTrue(mismatch.errorReason.orEmpty().contains("SHA-256", ignoreCase = true))

        val parsedFromBody = AppUpdateManager.extractSha256FromReleaseBody(
            "Version: 1.0.56\nSHA-256: $expectedHash\nChannel: stable"
        )
        assertEquals(expectedHash, parsedFromBody)

        val relJson = JSONObject().apply {
            put(
                "assets",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("name", "Ctecs-v1.0.56.apk.sha256")
                            put("browser_download_url", "https://github.com/reddy7322/Ctecs/releases/download/v1.0.56/Ctecs-v1.0.56.apk.sha256")
                        }
                    )
                }
            )
        }
        assertNotNull(AppUpdateManager.selectSha256AssetUrl(relJson, "Ctecs-v1.0.56.apk"))
    }

    @Test
    fun `update preferences persist and enforce wifi-only exclusivity`() {
        val updated = UpdatePreferencesStore.update(context) {
            it.copy(
                autoCheckEnabled = false,
                autoDownloadEnabled = true,
                wifiOnlyDownload = true,
                allowMobileDataDownload = true,
                backgroundNotificationsEnabled = false
            )
        }
        assertFalse(updated.autoCheckEnabled)
        assertTrue(updated.autoDownloadEnabled)
        assertTrue(updated.wifiOnlyDownload)
        assertFalse("Wi-Fi only must disable mobile data", updated.allowMobileDataDownload)
        assertFalse(updated.backgroundNotificationsEnabled)

        val reloaded = UpdatePreferencesStore.load(context)
        assertEquals(updated, reloaded)
    }

    @Test
    fun `download history persists latest entries and caps size at 30`() {
        repeat(35) { i ->
            UpdatePreferencesStore.appendHistory(
                context,
                UpdateDownloadHistoryEntry(
                    id = "rel_$i",
                    versionName = "1.0.$i",
                    tagName = "v1.0.$i",
                    channel = "stable",
                    apkFileName = "Ctecs-v1.0.$i.apk",
                    sizeBytes = 1000L + i,
                    status = UpdateDownloadStatus.COMPLETED,
                    timestampMs = 1_000L + i,
                    signatureVerified = true,
                    sha256Verified = true
                )
            )
        }
        val history = UpdatePreferencesStore.loadHistory(context)
        assertEquals(30, history.size)
        assertEquals("v1.0.34", history.first().tagName)

        UpdatePreferencesStore.clearHistory(context)
        assertTrue(UpdatePreferencesStore.loadHistory(context).isEmpty())
    }

    @Test
    fun `update notifications deduplicate per channel and version and use monochrome small icon`() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)
        val release = sampleRelease(tag = "v1.0.60", channel = "stable")

        assertTrue(UpdateNotificationManager.showUpdateAvailableNotification(context, release))
        assertFalse(
            "Duplicate notification for same channel|version must be suppressed",
            UpdateNotificationManager.showUpdateAvailableNotification(context, release)
        )
        assertTrue(
            "Different channel should not collide with stable dedup key",
            UpdateNotificationManager.showUpdateAvailableNotification(
                context,
                sampleRelease(tag = "v1.0.60-beta.1", channel = "beta")
            )
        )

        val progressNotif = UpdateNotificationManager.buildDownloadProgressNotification(
            context = context,
            releaseTag = "v1.0.60",
            channel = "stable",
            apkFileName = "Ctecs-v1.0.60.apk",
            progress = UpdateDownloadProgress(
                downloadedBytes = 18_400_000L,
                totalBytes = 28_200_000L,
                progress = 0.65f,
                speedBytesPerSec = 2_100_000L,
                etaSeconds = 5L
            )
        )
        assertEquals(R.drawable.ic_stat_ctecs_nav, progressNotif.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on update progress notification", progressNotif.getLargeIcon())
        assertEquals(2, progressNotif.actions?.size)
        assertEquals("Pause", progressNotif.actions?.get(0)?.title)
        assertEquals("Cancel", progressNotif.actions?.get(1)?.title)
        assertTrue(shadowNm.allNotifications.isNotEmpty())
    }

    @Test
    fun `dismissed update notification stays muted until cleared or upgraded`() {
        val release = sampleRelease(tag = "v1.0.61", channel = "stable")
        UpdatePreferencesStore.markUpdateNotificationDismissed(context, "stable", "v1.0.61")
        assertFalse(UpdateNotificationManager.showUpdateAvailableNotification(context, release))

        UpdatePreferencesStore.clearNotificationDedup(context)
        assertTrue(UpdatePreferencesStore.showAvailableAllowedForTest(context, release))
    }

    private fun UpdatePreferencesStore.showAvailableAllowedForTest(ctx: Context, rel: AppReleaseInfo): Boolean =
        shouldPostUpdateAvailableNotification(ctx, rel.channel, rel.tagName, forceManual = false)

    @Test
    fun `WorkManager schedules unique periodic check and cancels when auto-check disabled`() {
        val wm = WorkManager.getInstance(context)
        UpdatePreferencesStore.save(context, UpdatePreferences(autoCheckEnabled = true))
        UpdateWorkScheduler.syncPeriodicCheck(context)

        val infos = wm.getWorkInfosForUniqueWork(UpdateWorkScheduler.PERIODIC_CHECK_WORK_NAME).get()
        assertEquals(1, infos.size)
        assertTrue(infos.first().state == WorkInfo.State.ENQUEUED || infos.first().state == WorkInfo.State.RUNNING)

        UpdatePreferencesStore.save(context, UpdatePreferences(autoCheckEnabled = false))
        UpdateWorkScheduler.syncPeriodicCheck(context)
        val cancelled = wm.getWorkInfosForUniqueWork(UpdateWorkScheduler.PERIODIC_CHECK_WORK_NAME).get()
        assertTrue(cancelled.isEmpty() || cancelled.first().state == WorkInfo.State.CANCELLED)
    }

    @Test
    fun `WorkManager download uses UNMETERED constraint when wifi-only enabled`() {
        UpdatePreferencesStore.save(context, UpdatePreferences(wifiOnlyDownload = true))
        val queued = UpdateWorkScheduler.enqueueBackgroundDownload(context, sampleRelease())
        assertTrue(queued)
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(UpdateWorkScheduler.DOWNLOAD_WORK_NAME)
            .get()
        assertEquals(1, infos.size)
        assertEquals(NetworkType.UNMETERED, infos.first().constraints.requiredNetworkType)
    }

    @Test
    fun `MY_PACKAGE_REPLACED receiver cleans APKs clears dedup and records upgrade`() {
        val apk = manager.getCompletedApkFile("Ctecs-old.apk").apply { writeBytes("OLD".toByteArray()) }
        val part = manager.getPartialApkFile("Ctecs-old.apk").apply { writeBytes("PART".toByteArray()) }
        UpdatePreferencesStore.detectAndRecordAppUpgrade(context, currentVersionCode = 100400)
        UpdatePreferencesStore.markUpdateAvailableNotified(context, "stable", "v1.0.41")

        CtecsPackageReplacedReceiver.handlePackageReplaced(context, currentVersionCode = 100430)

        assertFalse(apk.exists())
        assertFalse(part.exists())
        assertTrue(
            UpdatePreferencesStore.shouldPostUpdateAvailableNotification(context, "stable", "v1.0.41")
        )
        assertFalse(UpdatePreferencesStore.detectAndRecordAppUpgrade(context, currentVersionCode = 100430))
    }

    @Test
    fun `format utils produce readable size speed and ETA strings`() {
        assertEquals("1.0 MB", UpdateFormatUtils.formatBytes(1024L * 1024L))
        assertEquals("2.0 MB/s", UpdateFormatUtils.formatSpeed(2L * 1024L * 1024L))
        assertEquals("45s left", UpdateFormatUtils.formatEta(45L))
        assertEquals("2m 5s left", UpdateFormatUtils.formatEta(125L))
        assertEquals(
            "1.0 MB / 2.0 MB · 1.0 MB/s · 1s left",
            UpdateFormatUtils.formatProgressLine(1024L * 1024L, 2L * 1024L * 1024L, 1024L * 1024L, 1L)
        )
    }

    @Test
    fun `canonical download URL validation allows only official CTECS release hosts`() {
        assertTrue(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "https://github.com/reddy7322/Ctecs/releases/download/v1.0.43/Ctecs-v1.0.43.apk"
            )
        )
        assertTrue(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/12345/abc"
            )
        )
        assertFalse(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "http://github.com/reddy7322/Ctecs/releases/download/v1.0.43/Ctecs-v1.0.43.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "https://untrusted.example.com/Ctecs-v1.0.43.apk"
            )
        )
    }

    @Test
    fun `UpdateDownloadBus pause and cancel flags toggle and reset deterministically`() {
        assertFalse(UpdateDownloadBus.isPauseRequested())
        assertFalse(UpdateDownloadBus.isCancelRequested())

        UpdateDownloadBus.requestPause()
        assertTrue(UpdateDownloadBus.isPauseRequested())
        UpdateDownloadBus.requestCancel()
        assertTrue(UpdateDownloadBus.isCancelRequested())

        UpdateDownloadBus.resetControlFlags()
        assertFalse(UpdateDownloadBus.isPauseRequested())
        assertFalse(UpdateDownloadBus.isCancelRequested())
    }
}
