package com.example

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ui.settings.AlwaysVisibleAppInfoSection
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.update.ReleaseHistoryDialog
import com.example.ui.update.UpdateAvailableDialog
import com.example.update.ApkCompatibilityValidator
import com.example.update.ApkValidationResult
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.ChangelogSourceStatus
import com.example.update.StableReleaseNoteEntry
import com.example.update.UpdateCheckOutcome
import com.example.update.UpdateHttpResponse
import com.example.update.UpdateHttpTransport
import com.example.update.UpdateStateKind
import com.example.update.UpdateUiState
import com.example.update.WhatsNewManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class UpdateSystemAuditAndUpgradeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun releaseJson(
        tag: String,
        prerelease: Boolean,
        draft: Boolean = false,
        publishedAt: String = "2026-06-15T12:00:00Z",
        versionCode: Int? = null,
        assets: List<JSONObject> = listOf(officialApkAsset(tag)),
        body: String = "### New Features\n- Improved highway chainage accuracy"
    ): JSONObject {
        val effectiveBody = if (versionCode != null) {
            "$body\n\nVersion Code: $versionCode"
        } else {
            body
        }
        return JSONObject().apply {
            put("tag_name", tag)
            put("name", "CTECS $tag")
            put("prerelease", prerelease)
            put("draft", draft)
            put("published_at", publishedAt)
            put("html_url", "https://github.com/reddy7322/Ctecs/releases/tag/$tag")
            put("body", effectiveBody)
            if (versionCode != null) {
                put("version_code", versionCode)
            }
            val arr = JSONArray()
            assets.forEach { arr.put(it) }
            put("assets", arr)
        }
    }

    private fun officialApkAsset(
        tag: String,
        fileName: String = "Ctecs-$tag.apk",
        sizeBytes: Long = 28_500_000L,
        state: String = "uploaded",
        downloadUrl: String = "https://github.com/reddy7322/Ctecs/releases/download/$tag/$fileName"
    ): JSONObject = JSONObject().apply {
        put("name", fileName)
        put("size", sizeBytes)
        put("state", state)
        put("content_type", "application/vnd.android.package-archive")
        put("browser_download_url", downloadUrl)
    }

    private fun releasesArrayString(vararg items: JSONObject): String {
        return JSONArray().apply { items.forEach { put(it) } }.toString()
    }

    private fun createManager(
        installedVersionName: String,
        installedVersionCode: Int,
        installedChannel: AppReleaseChannel,
        transport: UpdateHttpTransport,
        supportedAbis: Array<String> = arrayOf("arm64-v8a", "armeabi-v7a"),
        clockMs: () -> Long = { 1_750_000_000_000L },
        maxNetworkRetries: Int = 1,
        maxAssetRetries: Int = 2,
        apkValidatorOverride: ApkCompatibilityValidator? = null,
        apkArchiveInfoProvider: ((File, Int) -> PackageInfo?)? = null
    ): AppUpdateManager {
        return AppUpdateManager(
            context = context,
            httpTransportOverride = transport,
            installedVersionNameProvider = { installedVersionName },
            installedVersionCodeProvider = { installedVersionCode },
            installedBuildChannelProvider = { installedChannel },
            supportedAbisProvider = { supportedAbis },
            clockMs = clockMs,
            retryDelayMs = 0L,
            maxNetworkRetries = maxNetworkRetries,
            maxAssetRetries = maxAssetRetries,
            apkValidatorOverride = apkValidatorOverride,
            apkArchiveInfoProvider = apkArchiveInfoProvider
        )
    }

    // -------------------------------------------------------------------------
    // SemVer 2.0 & Eligibility Unit Verification
    // -------------------------------------------------------------------------

    @Test
    fun semverComparison_handlesNumericBetaTokensStablePrecedenceAndPrefixes() {
        assertTrue(AppUpdateManager.isNewerVersion("1.0.40-beta.10", "1.0.40-beta.9"))
        assertTrue(AppUpdateManager.isNewerVersion("1.0.40-beta.11", "1.0.40-beta.10"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.40-beta.11", "1.0.40-beta.9"))
        assertTrue(AppUpdateManager.isNewerVersion("1.0.40", "1.0.40-beta.11"))
        assertTrue(AppUpdateManager.isNewerVersion("1.0.41-beta.1", "1.0.40"))
        assertTrue(AppUpdateManager.isNewerVersion("1.0.40-rc.1", "1.0.40-beta.11"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.40-beta.9", "1.0.40-beta.10"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.40-beta.11", "v1.0.40-beta.11"))
        // Future/non-standard formats must not crash
        assertTrue(AppUpdateManager.isNewerVersion("2.0.0-alpha.2+build.45", "2.0.0-alpha.1+build.99"))
    }

    // -------------------------------------------------------------------------
    // Scenario 1: Installed Beta 1.0.40-beta.9 -> Beta 1.0.40-beta.11 available
    // -------------------------------------------------------------------------

    @Test
    fun scenario1_installedBeta9_detectsBeta11Available() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411, publishedAt = "2026-06-16T10:00:00Z"),
            releaseJson("v1.0.40-beta.10", prerelease = true, versionCode = 100410, publishedAt = "2026-06-15T10:00:00Z"),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409, publishedAt = "2026-06-14T10:00:00Z"),
            releaseJson("v1.0.40", prerelease = false, versionCode = 100400, publishedAt = "2026-06-13T10:00:00Z")
        )
        val requestedUrls = mutableListOf<String>()
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                UpdateHttpResponse(200, body, mapOf("ETag" to "\"etag-b11\""))
            }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)

        assertTrue("Expected official releases list endpoint with per_page=100", requestedUrls.first().contains("/repos/reddy7322/Ctecs/releases?per_page=100"))
        assertTrue("Expected UpdateAvailable, got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        val available = outcome as UpdateCheckOutcome.UpdateAvailable
        assertEquals("v1.0.40-beta.11", available.release.tagName)
        assertEquals("1.0.40-beta.11", available.release.versionName)
        assertEquals("beta", available.release.channel)
        assertTrue(available.release.isBeta)
        assertTrue(available.release.hasValidApk)
        assertEquals("Ctecs-v1.0.40-beta.11.apk", available.release.apkFileName)
    }

    // -------------------------------------------------------------------------
    // Scenario 2: Installed Beta 1.0.40-beta.10 -> Beta 1.0.40-beta.11 available
    // -------------------------------------------------------------------------

    @Test
    fun scenario2_installedBeta10_detectsBeta11Available() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40-beta.10", prerelease = true, versionCode = 100410)
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.10",
            installedVersionCode = 100410,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected UpdateAvailable, got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.40-beta.11", (outcome as UpdateCheckOutcome.UpdateAvailable).release.tagName)
    }

    // -------------------------------------------------------------------------
    // Scenario 3: Installed Beta 1.0.40-beta.11 -> No newer Beta available
    // -------------------------------------------------------------------------

    @Test
    fun scenario3_installedBeta11_reportsUpToDate() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40-beta.10", prerelease = true, versionCode = 100410)
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.11",
            installedVersionCode = 100411,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected UpToDate, got $outcome", outcome is UpdateCheckOutcome.UpToDate)
    }

    // -------------------------------------------------------------------------
    // Scenario 4: Installed Stable 1.0.40 -> New Beta published -> Stable MUST NOT fetch or offer it
    // -------------------------------------------------------------------------

    @Test
    fun scenario4_installedStable1040_doesNotFetchOrOfferBetaPrereleases() = runBlocking {
        val latestStableBody = releaseJson("v1.0.40", prerelease = false, versionCode = 100400).toString()
        val requestedUrls = mutableListOf<String>()
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                UpdateHttpResponse(200, latestStableBody)
            }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.STABLE, isManual = true)
        assertTrue("Stable channel must NEVER offer Beta prereleases; got $outcome", outcome is UpdateCheckOutcome.UpToDate)
        assertTrue(
            "Stable must query ONLY /releases/latest (got $requestedUrls)",
            requestedUrls.isNotEmpty() && requestedUrls.all { it == AppUpdateManager.LATEST_STABLE_API_URL }
        )
        assertFalse(
            "Stable must NEVER call /releases?per_page=100",
            requestedUrls.any { it.contains("per_page=100") }
        )
    }

    // -------------------------------------------------------------------------
    // Scenario 5: Installed Stable 1.0.40 -> New Stable 1.0.41 published -> Detected via /releases/latest
    // -------------------------------------------------------------------------

    @Test
    fun scenario5_installedStable1040_detectsStable1041() = runBlocking {
        val latestStableBody = releaseJson("v1.0.41", prerelease = false, versionCode = 100410).toString()
        val requestedUrls = mutableListOf<String>()
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                UpdateHttpResponse(200, latestStableBody)
            }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.STABLE, isManual = true)
        assertTrue("Expected UpdateAvailable for Stable 1.0.41, got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        val available = outcome as UpdateCheckOutcome.UpdateAvailable
        assertEquals("v1.0.41", available.release.tagName)
        assertFalse(available.release.isBeta)
        assertEquals("stable", available.release.channel)
        assertTrue(
            "Stable check must hit ONLY /releases/latest",
            requestedUrls.all { it == AppUpdateManager.LATEST_STABLE_API_URL }
        )
    }

    // -------------------------------------------------------------------------
    // Scenario 6: Installed Beta 1.0.40-beta.9 -> New Stable 1.0.40 / 1.0.41 published
    // Verifies Beta channel never silently switches to Stable; explicit switch works safely
    // -------------------------------------------------------------------------

    @Test
    fun scenario6_installedBeta9_neverSilentlySwitchesToStable_explicitSwitchRespectsVersionCode() = runBlocking {
        val betaListWithStable1041 = releasesArrayString(
            releaseJson("v1.0.41", prerelease = false, versionCode = 100410),
            releaseJson("v1.0.40", prerelease = false, versionCode = 100400),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        val latestStable1040 = releaseJson("v1.0.40", prerelease = false, versionCode = 100400).toString()
        val latestStable1041 = releaseJson("v1.0.41", prerelease = false, versionCode = 100410).toString()

        var currentLatestStable = latestStable1040
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { url, _ ->
                if (url == AppUpdateManager.LATEST_STABLE_API_URL) {
                    UpdateHttpResponse(200, currentLatestStable)
                } else {
                    UpdateHttpResponse(200, betaListWithStable1041)
                }
            }
        )

        // Default channel remains Beta and MUST NOT silently offer Stable 1.0.40 or 1.0.41
        assertEquals(AppReleaseChannel.BETA, manager.getSelectedUpdateChannel())
        val betaOutcome = manager.checkForUpdateDetailed(isManual = true)
        assertTrue("Beta channel must not silently switch to Stable 1.0.41; got $betaOutcome", betaOutcome is UpdateCheckOutcome.UpToDate)
        assertEquals(AppReleaseChannel.BETA, manager.getSelectedUpdateChannel())

        // User explicitly switches to Stable channel (allowed on Beta builds):
        manager.setSelectedUpdateChannel(AppReleaseChannel.STABLE)
        assertEquals(AppReleaseChannel.STABLE, manager.getSelectedUpdateChannel())

        // If only Stable 1.0.40 (versionCode 100400 < 100409) exists, Android downgrade is safely blocked as IncompatibleUpdate
        currentLatestStable = latestStable1040
        val downgradeBlocked = manager.checkForUpdateDetailed(isManual = true)
        assertTrue(
            "Expected IncompatibleUpdate when Stable 1.0.40 has lower versionCode than Beta 1.0.40-beta.9, got $downgradeBlocked",
            downgradeBlocked is UpdateCheckOutcome.IncompatibleUpdate
        )

        // When Stable 1.0.41 (versionCode 100410 > 100409) is published, explicit Stable channel offers it cleanly
        currentLatestStable = latestStable1041
        val stableUpgrade = manager.checkForUpdateDetailed(isManual = true)
        assertTrue("Expected UpdateAvailable for Stable 1.0.41 after explicit channel switch, got $stableUpgrade", stableUpgrade is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.41", (stableUpgrade as UpdateCheckOutcome.UpdateAvailable).release.tagName)
    }

    // -------------------------------------------------------------------------
    // Scenario 7: Scrambled API order + multi-page pagination + draft ignored
    // -------------------------------------------------------------------------

    @Test
    fun scenario7_outOfOrderAndPaginatedReleases_skipsDraftsAndSelectsHighestBeta11() = runBlocking {
        val page1Body = releasesArrayString(
            releaseJson("v1.0.40-beta.12", prerelease = true, draft = true, versionCode = 100412), // Draft MUST be ignored
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409, publishedAt = "2026-06-18T12:00:00Z"),
            releaseJson("v1.0.40-beta.10", prerelease = true, versionCode = 100410, publishedAt = "2026-06-17T12:00:00Z")
        )
        val page2Body = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411, publishedAt = "2026-06-16T12:00:00Z"),
            releaseJson("v1.0.40-beta.8", prerelease = true, versionCode = 100408, publishedAt = "2026-06-15T12:00:00Z")
        )
        val page2Url = "https://api.github.com/repos/reddy7322/Ctecs/releases?per_page=100&page=2"

        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { url, _ ->
                if (url.contains("page=2")) {
                    UpdateHttpResponse(200, page2Body)
                } else {
                    UpdateHttpResponse(
                        code = 200,
                        body = page1Body,
                        headers = mapOf("Link" to "<$page2Url>; rel=\"next\", <$page2Url>; rel=\"last\"")
                    )
                }
            }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected UpdateAvailable from page 2, got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        val available = outcome as UpdateCheckOutcome.UpdateAvailable
        assertEquals("v1.0.40-beta.11", available.release.tagName)
        assertEquals(2, available.diagnostics.pagesFetched)
        assertEquals(1, available.diagnostics.draftReleasesSkipped)
    }

    // -------------------------------------------------------------------------
    // Scenario 8: Newly published release missing APK initially -> retries & succeeds or reports ApkUnavailable
    // -------------------------------------------------------------------------

    @Test
    fun scenario8_releaseWithoutApkInitially_retriesAndDetectsApkOnceUploaded() = runBlocking {
        val attempts = AtomicInteger(0)
        val missingAssetBody = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411, assets = emptyList()),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        val readyAssetBody = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )

        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            maxAssetRetries = 2,
            transport = UpdateHttpTransport { _, _ ->
                val call = attempts.incrementAndGet()
                UpdateHttpResponse(200, if (call == 1) missingAssetBody else readyAssetBody)
            }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected UpdateAvailable after asset retry, got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.40-beta.11", (outcome as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        assertEquals(2, attempts.get())
    }

    @Test
    fun scenario8b_releaseStillMissingApkAfterRetries_reportsApkUnavailableAndNeverUpToDate() = runBlocking {
        val missingAssetBody = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411, assets = emptyList()),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            maxAssetRetries = 1,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, missingAssetBody) }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected ApkUnavailable, got $outcome", outcome is UpdateCheckOutcome.ApkUnavailable)
        assertEquals("v1.0.40-beta.11", (outcome as UpdateCheckOutcome.ApkUnavailable).release.tagName)
        assertTrue("Failed APK availability should mark last check failed so it retries", manager.wasLastCheckFailed())
    }

    // -------------------------------------------------------------------------
    // Scenario 9: GitHub API temporarily unavailable -> NetworkError + retains last known release
    // -------------------------------------------------------------------------

    @Test
    fun scenario9_githubApiUnavailable_returnsNetworkErrorRetainsLastKnownReleaseNeverFalseUpToDate() = runBlocking {
        val goodBody = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        var shouldFail = false
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            maxNetworkRetries = 1,
            transport = UpdateHttpTransport { _, _ ->
                if (shouldFail) throw IOException("Simulated DNS/network outage")
                UpdateHttpResponse(200, goodBody)
            }
        )

        // First check succeeds and saves last known valid release
        val initial = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue(initial is UpdateCheckOutcome.UpdateAvailable)

        // Next check encounters network failure
        shouldFail = true
        val failed = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected NetworkError, got $failed", failed is UpdateCheckOutcome.NetworkError)
        val err = failed as UpdateCheckOutcome.NetworkError
        assertNotNull("Must retain last known valid release on failure", err.lastKnownValidRelease)
        assertEquals("v1.0.40-beta.11", err.lastKnownValidRelease?.tagName)
        assertTrue("Should flag last check failed for automatic retry on network recovery", manager.shouldRunAutomaticCheck())
    }

    // -------------------------------------------------------------------------
    // Scenario 10: Cached older release + ETag 304 revalidation & manual bypass
    // -------------------------------------------------------------------------

    @Test
    fun scenario10_cachedOlderReleaseRefreshesOnManualCheck_andHttp304ReEvaluatesProperly() = runBlocking {
        val olderCachedBody = releasesArrayString(
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        val newerLiveBody = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        val receivedIfNoneMatch = mutableListOf<String?>()
        var return304 = false

        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, headers ->
                receivedIfNoneMatch.add(headers["If-None-Match"])
                if (return304 && headers["If-None-Match"] == "\"etag-v11\"") {
                    UpdateHttpResponse(304, "")
                } else {
                    UpdateHttpResponse(200, newerLiveBody, mapOf("ETag" to "\"etag-v11\""))
                }
            }
        )

        // Seed stale cache with older beta.9
        manager.seedCachedReleasesForTesting(releasesJson = olderCachedBody, etag = "\"etag-old-b9\"")

        // Manual check MUST bypass stale ETag/cache and immediately detect beta.11
        val manualOutcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Manual check must bypass stale cache and detect beta.11; got $manualOutcome", manualOutcome is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.40-beta.11", (manualOutcome as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        assertNull("Manual check should not send stale If-None-Match", receivedIfNoneMatch.first())

        // Subsequent automatic check sends ETag and receives HTTP 304 Not Modified:
        // Previously this returned hardcoded isUpdateAvailable=false! Now it MUST re-evaluate cached JSON and still detect beta.11!
        return304 = true
        val autoOutcome304 = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = false)
        assertTrue("HTTP 304 with cached beta.11 MUST still return UpdateAvailable, got $autoOutcome304", autoOutcome304 is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.40-beta.11", (autoOutcome304 as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        assertTrue(autoOutcome304.fromCache)
        assertEquals("\"etag-v11\"", receivedIfNoneMatch.last())
    }

    // -------------------------------------------------------------------------
    // Scenario 11: GitHub API rate limit (HTTP 403 remaining=0 & HTTP 429)
    // -------------------------------------------------------------------------

    @Test
    fun scenario11_githubRateLimit_returnsRateLimitedWithRetryInfoAndRetainedRelease() = runBlocking {
        val goodBody = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411)
        )
        var mode = "ok"
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            clockMs = { 1_750_000_000_000L },
            transport = UpdateHttpTransport { _, _ ->
                when (mode) {
                    "403" -> UpdateHttpResponse(
                        code = 403,
                        body = """{"message":"API rate limit exceeded"}""",
                        headers = mapOf(
                            "X-RateLimit-Remaining" to "0",
                            "X-RateLimit-Reset" to "1750001800"
                        )
                    )
                    "429" -> UpdateHttpResponse(
                        code = 429,
                        body = """{"message":"Secondary rate limit"}""",
                        headers = mapOf("Retry-After" to "120")
                    )
                    else -> UpdateHttpResponse(200, goodBody)
                }
            }
        )

        // Seed a known valid release first
        assertTrue(manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true) is UpdateCheckOutcome.UpdateAvailable)

        // HTTP 403 primary rate limit
        mode = "403"
        val rate403 = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected RateLimited on HTTP 403 remaining=0, got $rate403", rate403 is UpdateCheckOutcome.RateLimited)
        val r403 = rate403 as UpdateCheckOutcome.RateLimited
        assertNotNull(r403.retryAfterMs)
        assertEquals("v1.0.40-beta.11", r403.lastKnownValidRelease?.tagName)

        // HTTP 429 secondary rate limit
        mode = "429"
        val rate429 = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected RateLimited on HTTP 429, got $rate429", rate429 is UpdateCheckOutcome.RateLimited)
        assertEquals(120_000L, (rate429 as UpdateCheckOutcome.RateLimited).retryAfterMs)
    }

    // -------------------------------------------------------------------------
    // Scenario 12: APK package/signature/repo URL/ABI compatibility enforcement
    // -------------------------------------------------------------------------

    @Test
    fun scenario12_apkValidationBlocksWrongPackageWrongSignatureUntrustedUrlAndWrongAbi() {
        // 1. Official repo URL verification
        assertTrue(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "https://github.com/reddy7322/Ctecs/releases/download/v1.0.40-beta.11/Ctecs-v1.0.40-beta.11.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "http://github.com/reddy7322/Ctecs/releases/download/v1.0.40-beta.11/Ctecs-v1.0.40-beta.11.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isValidOfficialApkDownloadUrl(
                "https://github.com/otheruser/OtherRepo/releases/download/v1.0.40-beta.11/Ctecs-v1.0.40-beta.11.apk"
            )
        )

        // 2. ABI & naming asset selection rejects incompatible ABI and untrusted URLs
        val releaseWithMixedAssets = releaseJson(
            tag = "v1.0.40-beta.11",
            prerelease = true,
            assets = listOf(
                officialApkAsset(
                    tag = "v1.0.40-beta.11",
                    fileName = "Ctecs-v1.0.40-beta.11-x86_64.apk"
                ),
                officialApkAsset(
                    tag = "v1.0.40-beta.11",
                    fileName = "Ctecs-v1.0.40-beta.11.apk",
                    downloadUrl = "https://evil.example.com/Ctecs-v1.0.40-beta.11.apk"
                )
            )
        )
        val noCompatibleAsset = AppUpdateManager.selectBestCompatibleApkAsset(
            rel = releaseWithMixedAssets,
            targetChannel = AppReleaseChannel.BETA,
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNull("Incompatible ABI and untrusted domain assets must both be rejected", noCompatibleAsset)

        // 3. Pre-install package name & signing certificate mismatch returns incompatible result
        val dummyApk = File.createTempFile("ctecs_test_invalid_", ".apk", context.cacheDir).apply {
            writeBytes(ByteArray(1024) { 1 })
        }
        try {
            val managerWrongSig = createManager(
                installedVersionName = "1.0.40-beta.9",
                installedVersionCode = 100409,
                installedChannel = AppReleaseChannel.BETA,
                transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, "[]") },
                apkValidatorOverride = ApkCompatibilityValidator { _, _, _ ->
                    ApkValidationResult(
                        isCompatible = false,
                        packageName = "com.wrong.package",
                        signatureVerified = false,
                        errorReason = "Incompatible update signature: certificate mismatch."
                    )
                }
            )
            val result = managerWrongSig.validateDownloadedApk(dummyApk, expectedApkSize = 1024L)
            assertFalse(result.isCompatible)
            assertFalse(result.signatureVerified)
            assertTrue(result.errorReason.orEmpty().contains("Incompatible", ignoreCase = true))

            // Real validator also rejects non-APK corrupt bytes cleanly
            val realManager = createManager(
                installedVersionName = "1.0.40-beta.9",
                installedVersionCode = 100409,
                installedChannel = AppReleaseChannel.BETA,
                transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, "[]") }
            )
            val corruptResult = realManager.validateDownloadedApk(dummyApk, expectedApkSize = 1024L)
            assertFalse("Corrupt/non-APK file must be rejected before installer launch", corruptResult.isCompatible)
        } finally {
            dummyApk.delete()
        }
    }

    // -------------------------------------------------------------------------
    // Concurrency Deduplication Verification
    // -------------------------------------------------------------------------

    @Test
    fun concurrentChecks_areDeduplicatedIntoSingleNetworkFetch() = runBlocking {
        val networkCalls = AtomicInteger(0)
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411)
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ ->
                networkCalls.incrementAndGet()
                Thread.sleep(80)
                UpdateHttpResponse(200, body)
            }
        )

        val results = listOf(
            async { manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true) },
            async { manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true) },
            async { manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true) }
        ).awaitAll()

        assertEquals("Simultaneous duplicate checks must coalesce to 1 HTTP request", 1, networkCalls.get())
        results.forEach { outcome ->
            assertTrue(outcome is UpdateCheckOutcome.UpdateAvailable)
            assertEquals("v1.0.40-beta.11", (outcome as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        }
    }

    // -------------------------------------------------------------------------
    // UI State Verification (Settings Update Section)
    // -------------------------------------------------------------------------

    @Test
    fun uiStates_displayNetworkErrorWithRetainedReleaseAndNeverFalseUpToDate() {
        val retainedRelease = AppReleaseInfo(
            tagName = "v1.0.40-beta.11",
            versionName = "1.0.40-beta.11",
            releaseName = "CTECS v1.0.40-beta.11",
            releaseNotes = "Beta fixes",
            publishedAt = "2026-06-16T10:00:00Z",
            apkDownloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.40-beta.11/Ctecs-v1.0.40-beta.11.apk",
            apkSize = 28_500_000L,
            htmlUrl = "https://github.com/reddy7322/Ctecs/releases/tag/v1.0.40-beta.11",
            isUpdateAvailable = true,
            channel = "beta",
            isBeta = true
        )
        var switchedTo: AppReleaseChannel? = null

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AlwaysVisibleAppInfoSection(
                    isCheckingUpdate = false,
                    availableUpdate = null,
                    isDownloadingUpdate = false,
                    updateDownloadProgress = 0f,
                    onCheckForUpdate = {},
                    onDownloadAndInstallUpdate = {},
                    onRequestResetDefaults = {},
                    updateUiState = UpdateUiState(
                        status = UpdateStateKind.NETWORK_ERROR,
                        selectedChannel = AppReleaseChannel.BETA,
                        installedVersionName = "1.0.40-beta.9",
                        installedVersionCode = 100409,
                        lastKnownValidRelease = retainedRelease,
                        statusMessage = "Network Error",
                        detailMessage = "Unable to reach GitHub Releases.",
                        canRetry = true
                    ),
                    selectedUpdateChannel = AppReleaseChannel.BETA,
                    onSelectUpdateChannel = { switchedTo = it },
                    onOpenUpdateDetails = {},
                    allowChannelSwitching = true
                )
            }
        }

        composeTestRule.onNodeWithTag("app_info_update_status_network_error").assertIsDisplayed()
        composeTestRule.onNodeWithTag("app_info_update_retry_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("app_info_retained_release_row").assertIsDisplayed()
        composeTestRule.onNodeWithText("You're up to date", substring = true).assertDoesNotExist()
        // GitHub branding must NEVER leak into user-facing error text
        assertTrue(composeTestRule.onAllNodesWithText("GitHub", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())

        // Channel selector switches cleanly on Beta builds
        composeTestRule.onNodeWithTag("app_info_channel_stable").performClick()
        assertEquals(AppReleaseChannel.STABLE, switchedTo)
    }

    @Test
    fun uiStates_displayRateLimitAndSanitizesGithubBrandingClearly() {
        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AlwaysVisibleAppInfoSection(
                    isCheckingUpdate = false,
                    availableUpdate = null,
                    isDownloadingUpdate = false,
                    updateDownloadProgress = 0f,
                    onCheckForUpdate = {},
                    onDownloadAndInstallUpdate = {},
                    onRequestResetDefaults = {},
                    updateUiState = UpdateUiState(
                        status = UpdateStateKind.RATE_LIMITED,
                        selectedChannel = AppReleaseChannel.BETA,
                        statusMessage = "GitHub Rate Limit Reached",
                        detailMessage = "Please try again in ~15 min.",
                        canRetry = true
                    ),
                    selectedUpdateChannel = AppReleaseChannel.BETA,
                    onSelectUpdateChannel = {},
                    allowChannelSwitching = true
                )
            }
        }

        composeTestRule.onNodeWithTag("app_info_update_status_rate_limited").assertIsDisplayed()
        composeTestRule.onNodeWithText("Update service busy", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("You're up to date", substring = true).assertDoesNotExist()
        assertTrue(composeTestRule.onAllNodesWithText("GitHub", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    // -------------------------------------------------------------------------
    // Strict Stable Channel Isolation & Branding Removal Acceptance Suite
    // -------------------------------------------------------------------------

    @Test
    fun stableIsolation_lockedChannelIgnoresStoredBetaPreferenceAndBetaCache() = runBlocking {
        // Pre-seed stale Beta preference and Beta release cache before Stable manager starts
        context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("preferred_update_channel", "beta")
            .putString(
                "cached_releases_json",
                releasesArrayString(releaseJson("v1.0.99-beta.1", prerelease = true, versionCode = 109901))
            )
            .commit()

        val requestedUrls = mutableListOf<String>()
        val latestStable = releaseJson("v1.0.40", prerelease = false, versionCode = 100400).toString()
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                UpdateHttpResponse(200, latestStable)
            }
        )

        // Stable build must ignore stored "beta" preference and refuse channel switching
        assertTrue(manager.isStableBuild())
        assertEquals(AppReleaseChannel.STABLE, manager.getSelectedUpdateChannel())
        manager.setSelectedUpdateChannel(AppReleaseChannel.BETA)
        assertEquals(AppReleaseChannel.STABLE, manager.getSelectedUpdateChannel())

        // Even if caller passes targetChannel = BETA, Stable build must force STABLE and query ONLY /releases/latest
        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.BETA, isManual = true)
        assertTrue("Expected UpToDate on Stable, got $outcome", outcome is UpdateCheckOutcome.UpToDate)
        assertEquals(listOf(AppUpdateManager.LATEST_STABLE_API_URL), requestedUrls)
    }

    @Test
    fun stableIsolation_defensivelyRejectsPrereleasePayloadAndHandlesHttp404Cleanly() = runBlocking {
        var mode = "prerelease"
        val requestedUrls = mutableListOf<String>()
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                when (mode) {
                    "prerelease" -> UpdateHttpResponse(
                        200,
                        releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = 100411).toString()
                    )
                    "404" -> UpdateHttpResponse(404, """{"message":"Not Found"}""")
                    else -> UpdateHttpResponse(200, releaseJson("v1.0.40", prerelease = false, versionCode = 100400).toString())
                }
            }
        )

        // Defensive check: if /releases/latest ever returned a prerelease, Stable rejects it cleanly
        val outcomePrerelease = manager.checkForUpdateDetailed(isManual = true)
        assertTrue("Stable must reject prerelease payload; got $outcomePrerelease", outcomePrerelease is UpdateCheckOutcome.UpToDate)

        // HTTP 404 (no published Stable release yet) -> UpToDate with zero fallback to /releases list
        mode = "404"
        val outcome404 = manager.checkForUpdateDetailed(isManual = true)
        assertTrue("HTTP 404 on /releases/latest should return UpToDate, got $outcome404", outcome404 is UpdateCheckOutcome.UpToDate)
        assertTrue("Must NEVER touch /releases?per_page=100", requestedUrls.all { it == AppUpdateManager.LATEST_STABLE_API_URL })
    }

    @Test
    fun stableIsolation_dedicatedStableCacheAndHttp304Revalidation() = runBlocking {
        val stable1041 = releaseJson("v1.0.41", prerelease = false, versionCode = 100410).toString()
        val receivedIfNoneMatch = mutableListOf<String?>()
        var return304 = false

        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, headers ->
                assertEquals(AppUpdateManager.LATEST_STABLE_API_URL, url)
                receivedIfNoneMatch.add(headers["If-None-Match"])
                if (return304 && headers["If-None-Match"] == "\"stable-etag-41\"") {
                    UpdateHttpResponse(304, "")
                } else {
                    UpdateHttpResponse(200, stable1041, mapOf("ETag" to "\"stable-etag-41\""))
                }
            }
        )

        // Seed older Stable cache
        manager.seedCachedStableReleaseForTesting(
            releaseJson = releaseJson("v1.0.40", prerelease = false, versionCode = 100400).toString(),
            etag = "\"stable-etag-40\""
        )

        // Manual check bypasses stale Stable cache and fetches v1.0.41
        val manual = manager.checkForUpdateDetailed(isManual = true)
        assertTrue("Expected UpdateAvailable v1.0.41, got $manual", manual is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.41", (manual as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        assertNull(receivedIfNoneMatch.first())

        // Automatic check receives HTTP 304 and re-evaluates dedicated Stable cache cleanly
        return304 = true
        val cached304 = manager.checkForUpdateDetailed(isManual = false)
        assertTrue("Expected UpdateAvailable from Stable 304 cache, got $cached304", cached304 is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.41", (cached304 as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        assertTrue(cached304.fromCache)
        assertEquals("\"stable-etag-41\"", receivedIfNoneMatch.last())
    }

    @Test
    fun stableIsolation_fetchRemoteChangelogAndWhatsNewNeverParseOrCacheBetaEntries() = runBlocking {
        val dualChangelogJson = """
            {
              "stable": [
                { "version": "1.0.40", "date": "2026-06-15", "notes": ["Improved GPS accuracy"] }
              ],
              "beta": [
                { "version": "1.0.41-beta.2", "date": "2026-06-16", "notes": ["Experimental Beta feature"] }
              ]
            }
        """.trimIndent()

        val requestedUrls = mutableListOf<String>()
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                UpdateHttpResponse(200, dualChangelogJson)
            }
        )

        val whatsNew = WhatsNewManager(context)
        val result = whatsNew.syncDynamicChangelog(
            forceRefresh = true,
            channel = AppReleaseChannel.STABLE,
            installedVersion = "1.0.40",
            remoteFetcher = { manager.fetchRemoteChangelog(channel = AppReleaseChannel.STABLE) }
        )

        assertTrue("Stable changelog must contain Stable entry", result.visibleReleases.any { it.versionName == "1.0.40" })
        assertTrue(
            "Stable changelog must contain ZERO Beta entries",
            result.allReleases.none { it.isBeta || it.versionName.contains("beta", ignoreCase = true) }
        )
        assertTrue(
            "Stable cached changelog must contain ZERO Beta entries",
            whatsNew.getCachedDynamicChangelog(AppReleaseChannel.STABLE).none { it.isBeta }
        )
        assertFalse("Must never request /releases?per_page=100", requestedUrls.any { it.contains("per_page=100") })
    }

    @Test
    fun brandingRemoval_errorMessagesContainZeroGithubOrExternalReferences() = runBlocking {
        var mode = "429"
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            maxNetworkRetries = 0,
            transport = UpdateHttpTransport { _, _ ->
                when (mode) {
                    "429" -> UpdateHttpResponse(429, """{"message":"GitHub API rate limit"}""", mapOf("Retry-After" to "60"))
                    "500" -> UpdateHttpResponse(500, """{"message":"GitHub internal error"}""")
                    else -> throw IOException("Unable to resolve host api.github.com")
                }
            }
        )

        val outcomes = listOf("429", "500", "io").map { m ->
            mode = m
            manager.checkForUpdateDetailed(isManual = true)
        }

        outcomes.forEach { outcome ->
            val msg = when (outcome) {
                is UpdateCheckOutcome.RateLimited -> outcome.message
                is UpdateCheckOutcome.NetworkError -> outcome.message
                else -> ""
            }
            assertTrue("Expected non-blank error message for $outcome", msg.isNotBlank())
            assertFalse("Error message leaked 'GitHub': $msg", msg.contains("github", ignoreCase = true))
            assertFalse("Error message leaked 'reddy7322': $msg", msg.contains("reddy7322", ignoreCase = true))
            assertFalse("Error message leaked 'repository': $msg", msg.contains("repository", ignoreCase = true))
            assertFalse("Error message leaked 'HTTP ': $msg", msg.contains("HTTP ", ignoreCase = true))
            assertFalse("Stable error message leaked 'Beta': $msg", msg.contains("beta", ignoreCase = true))
        }
    }

    @Test
    fun stableUi_upToDateShowsExactMessageZeroBetaZeroGithubAndNoChannelSelector() {
        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AlwaysVisibleAppInfoSection(
                    isCheckingUpdate = false,
                    availableUpdate = null,
                    isDownloadingUpdate = false,
                    updateDownloadProgress = 0f,
                    onCheckForUpdate = {},
                    onDownloadAndInstallUpdate = {},
                    onRequestResetDefaults = {},
                    updateUiState = UpdateUiState(
                        status = UpdateStateKind.UP_TO_DATE,
                        selectedChannel = AppReleaseChannel.STABLE,
                        installedVersionName = "1.0.40",
                        installedVersionCode = 100400,
                        statusMessage = "You're using the latest version.",
                        lastCheckSucceeded = true
                    ),
                    selectedUpdateChannel = AppReleaseChannel.STABLE,
                    onSelectUpdateChannel = null,
                    allowChannelSwitching = false
                )
            }
        }

        composeTestRule.onNodeWithText("You're using the latest version.").assertIsDisplayed()
        composeTestRule.onNodeWithText("What's New", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("app_info_channel_selector").assertDoesNotExist()
        composeTestRule.onNodeWithText("Release Notes", substring = true, ignoreCase = true).assertDoesNotExist()
        assertTrue(composeTestRule.onAllNodesWithText("Beta", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Pre-release", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("GitHub", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun stableUi_releaseHistoryDialogStrictlyFiltersOutBetaEntriesAndShowsZeroBetaText() {
        val mixedHistory = listOf(
            StableReleaseNoteEntry(
                versionName = "1.0.41-beta.2",
                tagName = "v1.0.41-beta.2",
                releaseName = "CTECS v1.0.41-beta.2",
                publishedAt = "2026-06-16T10:00:00Z",
                formattedDate = "16 Jun 2026",
                rawNotes = "- Beta feature",
                releaseType = "beta",
                sourceStatus = ChangelogSourceStatus.LIVE
            ),
            StableReleaseNoteEntry(
                versionName = "1.0.40",
                tagName = "v1.0.40",
                releaseName = "CTECS v1.0.40",
                publishedAt = "2026-06-15T10:00:00Z",
                formattedDate = "15 Jun 2026",
                rawNotes = "- Improved chainage precision",
                releaseType = "stable",
                sourceStatus = ChangelogSourceStatus.LIVE
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ReleaseHistoryDialog(
                    history = mixedHistory,
                    isLoading = false,
                    errorMessage = null,
                    sourceStatus = ChangelogSourceStatus.LIVE,
                    onRefresh = {},
                    onDismiss = {},
                    isBetaBuild = false
                )
            }
        }

        composeTestRule.onNodeWithText("v1.0.40", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("1.0.41-beta.2", substring = true).assertDoesNotExist()
        assertTrue(composeTestRule.onAllNodesWithText("Beta", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("GitHub", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun stableUi_updateAvailableDialogNeverShowsBetaOrGithubText() {
        val stableRelease = AppReleaseInfo(
            tagName = "v1.0.41",
            versionName = "1.0.41",
            releaseName = "CTECS v1.0.41",
            releaseNotes = "### New Features\n- Improved survey speed",
            publishedAt = "2026-06-16T10:00:00Z",
            apkDownloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v1.0.41/Ctecs-v1.0.41.apk",
            apkSize = 28_500_000L,
            htmlUrl = "https://github.com/reddy7322/Ctecs/releases/tag/v1.0.41",
            isUpdateAvailable = true,
            channel = "stable",
            isBeta = false
        )

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                UpdateAvailableDialog(
                    releaseInfo = stableRelease,
                    isDownloading = false,
                    downloadProgress = 0f,
                    onDownloadAndInstall = {},
                    onDismiss = {},
                    isBetaBuild = false
                )
            }
        }

        composeTestRule.onNodeWithText("Update Available").assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("Beta", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("GitHub", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("reddy7322", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    // -------------------------------------------------------------------------
    // Incompatible Beta Update Detection, VersionCode Enforcement & Cache Safety
    // (12-Scenario Verification Suite for 1.0.40-beta.14 / 100414 Bug Fix)
    // -------------------------------------------------------------------------

    @Test
    fun compatScenario1_installed100414Remote100411_rejectedCleanlyAsUpToDateWithoutBlockedError() = runBlocking {
        // Exact reported bug: installed 1.0.40-beta.14 (100414), remote candidate has versionCode 100411
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411, publishedAt = "2026-06-15T12:00:00Z"),
            releaseJson("v1.0.40-beta.10", prerelease = true, versionCode = 100410, publishedAt = "2026-06-14T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue(
            "Lower versionCode (100411 < 100414) must NEVER trigger UpdateAvailable or persistent IncompatibleUpdate; got $outcome",
            outcome is UpdateCheckOutcome.UpToDate
        )
        assertNull(manager.getLastKnownValidRelease(AppReleaseChannel.BETA))
    }

    @Test
    fun compatScenario2_installed100414Remote100414_noUpdate() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.14", prerelease = true, versionCode = 100414, publishedAt = "2026-06-16T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Equal versionCode (100414 == 100414) must return UpToDate; got $outcome", outcome is UpdateCheckOutcome.UpToDate)
    }

    @Test
    fun compatScenario3_installed100414Remote100415_acceptedAsUpdateAvailable() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.40-beta.15", prerelease = true, versionCode = 100415, publishedAt = "2026-06-17T12:00:00Z"),
            releaseJson("v1.0.40-beta.14", prerelease = true, versionCode = 100414, publishedAt = "2026-06-16T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Strictly higher versionCode (100415 > 100414) must be accepted; got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        val release = (outcome as UpdateCheckOutcome.UpdateAvailable).release
        assertEquals("v1.0.40-beta.15", release.tagName)
        assertEquals("1.0.40-beta.15", release.versionName)
        assertEquals(100415, release.remoteVersionCode)
    }

    @Test
    fun compatScenario4_olderOrLowerCodeReleaseFirstInApiList_skipsItAndSelectsEligibleNewerBeta() = runBlocking {
        // First API item has higher versionName (1.0.41-beta.1) but lower versionCode (100411),
        // followed by older 1.0.40-beta.11 (100411), and eligible 1.0.40-beta.15 (100415) later in the list.
        val body = releasesArrayString(
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = 100411, publishedAt = "2026-06-18T12:00:00Z"),
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411, publishedAt = "2026-06-14T12:00:00Z"),
            releaseJson("v1.0.40-beta.15", prerelease = true, versionCode = 100415, publishedAt = "2026-06-17T12:00:00Z"),
            releaseJson("v1.0.40-beta.14", prerelease = true, versionCode = 100414, publishedAt = "2026-06-16T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Updater must skip lower-versionCode first item and select 100415; got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        val update = outcome as UpdateCheckOutcome.UpdateAvailable
        assertEquals("v1.0.40-beta.15", update.release.tagName)
        assertEquals(100415, update.release.remoteVersionCode)
        assertTrue("Should record skipped incompatible candidates in diagnostics", update.diagnostics.skippedIncompatibleCount >= 1)
    }

    @Test
    fun compatScenario5_betaReleaseListContainsNewerStableRelease_ignoresStable() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.41", prerelease = false, versionCode = 100420, publishedAt = "2026-06-18T12:00:00Z"),
            releaseJson("v1.0.40-beta.14", prerelease = true, versionCode = 100414, publishedAt = "2026-06-16T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Beta channel must ignore Stable releases (v1.0.41 / 100420); got $outcome", outcome is UpdateCheckOutcome.UpToDate)
    }

    @Test
    fun compatScenario6_stableChannelIgnoresBetaReleasesStrictly() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val betaPayload = releaseJson("v1.0.40-beta.15", prerelease = true, versionCode = 100415).toString()
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { url, _ ->
                requestedUrls.add(url)
                UpdateHttpResponse(200, betaPayload)
            }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.STABLE, isManual = true)
        assertTrue("Stable channel must ignore Beta release payloads; got $outcome", outcome is UpdateCheckOutcome.UpToDate)
        assertEquals(listOf(AppUpdateManager.LATEST_STABLE_API_URL), requestedUrls)
    }

    @Test
    fun compatScenario7_staleCacheEtagAndFailedNetworkNeverResurfaceIncompatibleCandidate() = runBlocking {
        val staleIncompatibleBody = releasesArrayString(
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = 100411, publishedAt = "2026-06-17T12:00:00Z")
        )
        val freshEligibleBody = releasesArrayString(
            releaseJson("v1.0.40-beta.15", prerelease = true, versionCode = 100415, publishedAt = "2026-06-18T12:00:00Z"),
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = 100411, publishedAt = "2026-06-17T12:00:00Z")
        )

        var networkMode = "304_then_fresh"
        val receivedIfNoneMatch = mutableListOf<String?>()
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            maxNetworkRetries = 0,
            transport = UpdateHttpTransport { _, headers ->
                val inm = headers["If-None-Match"]
                receivedIfNoneMatch.add(inm)
                when (networkMode) {
                    "304_then_fresh" -> {
                        if (inm == "\"stale-etag-100411\"") {
                            UpdateHttpResponse(304, "")
                        } else {
                            UpdateHttpResponse(200, freshEligibleBody, mapOf("ETag" to "\"fresh-etag-100415\""))
                        }
                    }
                    else -> throw IOException("Offline")
                }
            }
        )

        // Seed stale cache with incompatible 100411 AND stale persisted lastKnownValidRelease with 100411
        manager.seedCachedReleasesForTesting(staleIncompatibleBody, etag = "\"stale-etag-100411\"")
        context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(
                "last_valid_release_v2_beta",
                JSONObject().apply {
                    put("tagName", "v1.0.41-beta.1")
                    put("versionName", "1.0.41-beta.1")
                    put("releaseName", "CTECS v1.0.41-beta.1")
                    put("releaseNotes", "Old build")
                    put("publishedAt", "2026-06-17T12:00:00Z")
                    put("apkDownloadUrl", "https://github.com/reddy7322/Ctecs/releases/download/v1.0.41-beta.1/Ctecs-v1.0.41-beta.1.apk")
                    put("apkSize", 28_500_000L)
                    put("htmlUrl", "https://github.com/reddy7322/Ctecs/releases/tag/v1.0.41-beta.1")
                    put("isUpdateAvailable", true)
                    put("channel", "beta")
                    put("isBeta", true)
                    put("apkFileName", "Ctecs-v1.0.41-beta.1.apk")
                    put("remoteVersionCode", 100411)
                    put("isPrerelease", true)
                    put("hasValidApk", true)
                }.toString()
            )
            .commit()
        // Incompatible cached release (100411 <= 100414) must be evicted immediately
        assertNull("Incompatible cached release must be evicted", manager.getLastKnownValidRelease(AppReleaseChannel.BETA))

        // Automatic check receives HTTP 304 on stale cache containing only skipped incompatible 100411:
        // must automatically invalidate stale cache and re-fetch fresh list finding 100415!
        val autoOutcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = false)
        assertTrue("Stale 304 cache with incompatible candidate must auto-refresh to 100415; got $autoOutcome", autoOutcome is UpdateCheckOutcome.UpdateAvailable)
        assertEquals(100415, (autoOutcome as UpdateCheckOutcome.UpdateAvailable).release.remoteVersionCode)
        assertEquals(listOf("\"stale-etag-100411\"", null), receivedIfNoneMatch)

        // Now simulate a failed network request on an installed build where stored lastKnownValidRelease is <= installed (100415)
        val managerAtBeta15 = createManager(
            installedVersionName = "1.0.40-beta.15",
            installedVersionCode = 100415,
            installedChannel = AppReleaseChannel.BETA,
            maxNetworkRetries = 0,
            transport = UpdateHttpTransport { _, _ -> throw IOException("No network") }
        )
        val offlineOutcome = managerAtBeta15.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue(offlineOutcome is UpdateCheckOutcome.NetworkError)
        assertNull(
            "Failed network check must NEVER resurface a cached release with versionCode <= installedVersionCode",
            (offlineOutcome as UpdateCheckOutcome.NetworkError).lastKnownValidRelease
        )
    }

    @Test
    fun compatScenario8_duplicateVersionCode_rejectedInBothMetadataAndApkValidation() = runBlocking {
        val dummyApk = File.createTempFile("ctecs_dup_code_", ".apk", context.cacheDir).apply {
            writeBytes(ByteArray(2048) { 7 })
        }
        try {
            val sharedSig = Signature(byteArrayOf(0x11, 0x22, 0x33, 0x44))
            val shadowPm = Shadows.shadowOf(context.packageManager)
            val installedInfo = PackageInfo().apply {
                packageName = context.packageName
                versionName = "1.0.40-beta.14"
                longVersionCode = 100414L
                @Suppress("DEPRECATION")
                signatures = arrayOf(sharedSig)
            }
            shadowPm.installPackage(installedInfo)

            val duplicateArchiveInfo = PackageInfo().apply {
                packageName = context.packageName
                versionName = "1.0.40-beta.15"
                longVersionCode = 100414L // Duplicate versionCode!
                @Suppress("DEPRECATION")
                signatures = arrayOf(sharedSig)
            }
            shadowPm.setPackageArchiveInfo(dummyApk.absolutePath, duplicateArchiveInfo)

            // 1. Metadata check rejects duplicate 100414 even with higher versionName 1.0.40-beta.15
            val decision = AppUpdateManager.evaluateUpdateEligibility(
                installedVersionName = "1.0.40-beta.14",
                installedVersionCode = 100414,
                installedChannel = AppReleaseChannel.BETA,
                targetChannel = AppReleaseChannel.BETA,
                remoteVersionName = "1.0.40-beta.15",
                remoteIsPrerelease = true,
                remoteVersionCode = 100414
            )
            assertFalse("Duplicate versionCode must NOT be eligible", decision.isEligible)
            assertFalse("Duplicate versionCode is not a downgrade error; it is not an update", decision.isIncompatibleVersionCode)

            // 2. Real APK archive validation rejects duplicate versionCode (<= installedVersionCode)
            val manager = createManager(
                installedVersionName = "1.0.40-beta.14",
                installedVersionCode = 100414,
                installedChannel = AppReleaseChannel.BETA,
                transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, "[]") },
                apkArchiveInfoProvider = { _, _ -> duplicateArchiveInfo }
            )
            val apkValidation = manager.validateDownloadedApk(
                apkFile = dummyApk,
                expectedApkSize = 2048L,
                installedVersionCode = 100414,
                expectedVersionCode = null,
                expectedVersionName = "1.0.40-beta.15"
            )
            assertFalse("Downloaded APK with duplicate versionCode 100414 must be rejected", apkValidation.isCompatible)
            assertTrue("Duplicate versionCode must set isDowngradeOrSameVersion=true", apkValidation.isDowngradeOrSameVersion)
        } finally {
            dummyApk.delete()
        }
    }

    @Test
    fun compatScenario9_higherVersionNameWithLowerVersionCode_rejectedAndNeverOverridesVersionCode() = runBlocking {
        // Higher SemVer (1.0.41-beta.1 > 1.0.40-beta.14) MUST NEVER override lower versionCode (100411 < 100414)
        val decision = AppUpdateManager.evaluateUpdateEligibility(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            targetChannel = AppReleaseChannel.BETA,
            remoteVersionName = "1.0.41-beta.1",
            remoteIsPrerelease = true,
            remoteVersionCode = 100411
        )
        assertFalse("Higher versionName must never override lower versionCode", decision.isEligible)
        assertTrue(decision.isIncompatibleVersionCode)

        val body = releasesArrayString(
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = 100411, publishedAt = "2026-06-18T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Only candidate has lower versionCode; must return clean UpToDate, got $outcome", outcome is UpdateCheckOutcome.UpToDate)
        assertEquals(1, (outcome as UpdateCheckOutcome.UpToDate).diagnostics.skippedIncompatibleCount)
    }

    @Test
    fun compatScenario10_wrongApkSigningCertificate_rejectedWithGenuineSecurityError() {
        val dummyApk = File.createTempFile("ctecs_wrong_sig_", ".apk", context.cacheDir).apply {
            writeBytes(ByteArray(2048) { 3 })
        }
        try {
            val shadowPm = Shadows.shadowOf(context.packageManager)
            shadowPm.installPackage(
                PackageInfo().apply {
                    packageName = context.packageName
                    versionName = "1.0.40-beta.14"
                    longVersionCode = 100414L
                    @Suppress("DEPRECATION")
                    signatures = arrayOf(Signature(byteArrayOf(0x01, 0x02, 0x03, 0x04)))
                }
            )
            val wrongSigArchive = PackageInfo().apply {
                packageName = context.packageName
                versionName = "1.0.40-beta.15"
                longVersionCode = 100415L
                @Suppress("DEPRECATION")
                signatures = arrayOf(Signature(byteArrayOf(0x09, 0x08, 0x07, 0x06)))
            }

            val manager = createManager(
                installedVersionName = "1.0.40-beta.14",
                installedVersionCode = 100414,
                installedChannel = AppReleaseChannel.BETA,
                transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, "[]") },
                apkArchiveInfoProvider = { _, _ -> wrongSigArchive }
            )
            val result = manager.validateDownloadedApk(
                apkFile = dummyApk,
                expectedApkSize = 2048L,
                installedVersionCode = 100414,
                expectedVersionCode = 100415,
                expectedVersionName = "1.0.40-beta.15"
            )
            assertFalse("Wrong signing certificate must be rejected", result.isCompatible)
            assertFalse("Wrong signing certificate must NOT be masked as downgrade", result.isDowngradeOrSameVersion)
            assertFalse(result.signatureVerified)
            assertTrue(result.errorReason.orEmpty().contains("signature", ignoreCase = true))
        } finally {
            dummyApk.delete()
        }
    }

    @Test
    fun compatScenario11_wrongPackageId_rejectedWithGenuineErrorAndValidBeta15Accepted() {
        val dummyApk = File.createTempFile("ctecs_pkg_check_", ".apk", context.cacheDir).apply {
            writeBytes(ByteArray(2048) { 5 })
        }
        try {
            val sharedSig = Signature(byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D))
            val shadowPm = Shadows.shadowOf(context.packageManager)
            shadowPm.installPackage(
                PackageInfo().apply {
                    packageName = context.packageName
                    versionName = "1.0.40-beta.14"
                    longVersionCode = 100414L
                    @Suppress("DEPRECATION")
                    signatures = arrayOf(sharedSig)
                }
            )

            var currentArchive: PackageInfo? = null
            val manager = createManager(
                installedVersionName = "1.0.40-beta.14",
                installedVersionCode = 100414,
                installedChannel = AppReleaseChannel.BETA,
                transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, "[]") },
                apkArchiveInfoProvider = { _, _ -> currentArchive }
            )

            // 1. Wrong package ID rejected
            currentArchive = PackageInfo().apply {
                packageName = "com.untrusted.wrongpkg"
                versionName = "1.0.40-beta.15"
                longVersionCode = 100415L
                @Suppress("DEPRECATION")
                signatures = arrayOf(sharedSig)
            }
            val wrongPkgResult = manager.validateDownloadedApk(
                apkFile = dummyApk,
                expectedApkSize = 2048L,
                installedVersionCode = 100414,
                expectedVersionCode = 100415,
                expectedVersionName = "1.0.40-beta.15"
            )
            assertFalse("Wrong package ID must be rejected", wrongPkgResult.isCompatible)
            assertFalse("Wrong package ID must NOT be masked as downgrade", wrongPkgResult.isDowngradeOrSameVersion)
            assertTrue(wrongPkgResult.errorReason.orEmpty().contains("package ID", ignoreCase = true))

            // 2. Metadata mismatch (downloaded APK versionCode differs from selected release metadata) rejected
            currentArchive = PackageInfo().apply {
                packageName = context.packageName
                versionName = "1.0.40-beta.15"
                longVersionCode = 100416L
                @Suppress("DEPRECATION")
                signatures = arrayOf(sharedSig)
            }
            val mismatchResult = manager.validateDownloadedApk(
                apkFile = dummyApk,
                expectedApkSize = 2048L,
                installedVersionCode = 100414,
                expectedVersionCode = 100415,
                expectedVersionName = "1.0.40-beta.15"
            )
            assertFalse("Metadata versionCode mismatch must be rejected", mismatchResult.isCompatible)
            assertFalse(mismatchResult.isDowngradeOrSameVersion)

            // 3. Valid Beta 15 APK passes all checks
            currentArchive = PackageInfo().apply {
                packageName = context.packageName
                versionName = "1.0.40-beta.15"
                longVersionCode = 100415L
                @Suppress("DEPRECATION")
                signatures = arrayOf(sharedSig)
            }
            val validResult = manager.validateDownloadedApk(
                apkFile = dummyApk,
                expectedApkSize = 2048L,
                installedVersionCode = 100414,
                expectedVersionCode = 100415,
                expectedVersionName = "1.0.40-beta.15"
            )
            assertTrue("Valid Beta 15 APK should pass all compatibility checks", validResult.isCompatible)
            assertTrue(validResult.signatureVerified)
            assertEquals(100415L, validResult.versionCode)
        } finally {
            dummyApk.delete()
        }
    }

    @Test
    fun compatScenario12_missingVersionCodeMetadata_requiresApkVerificationAndRemembersRejectedTag() = runBlocking {
        // Release has NO versionCode in release JSON/body
        val eligibility = AppUpdateManager.evaluateUpdateEligibility(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            targetChannel = AppReleaseChannel.BETA,
            remoteVersionName = "1.0.41-beta.1",
            remoteIsPrerelease = true,
            remoteVersionCode = null
        )
        assertTrue("Newer SemVer with missing versionCode requires APK verification", eligibility.requiresApkVersionVerification)

        val body = releasesArrayString(
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = null, publishedAt = "2026-06-18T12:00:00Z"),
            releaseJson("v1.0.40-beta.15", prerelease = true, versionCode = 100415, publishedAt = "2026-06-17T12:00:00Z")
        )
        val manager = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        // Verified higher versionCode (100415) is preferred over unverified missing-versionCode candidate!
        val firstOutcome = manager.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Verified versionCode 100415 should be preferred over missing-versionCode candidate; got $firstOutcome", firstOutcome is UpdateCheckOutcome.UpdateAvailable)
        assertEquals("v1.0.40-beta.15", (firstOutcome as UpdateCheckOutcome.UpdateAvailable).release.tagName)
        assertEquals(100415, firstOutcome.release.remoteVersionCode)

        // When only the missing-versionCode release exists and APK validation discovers versionCode 100411 <= 100414,
        // marking that tag incompatible ensures future checks cleanly ignore it and return UpToDate.
        val onlyMissingCodeBody = releasesArrayString(
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = null, publishedAt = "2026-06-18T12:00:00Z")
        )
        val managerSingle = createManager(
            installedVersionName = "1.0.40-beta.14",
            installedVersionCode = 100414,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, onlyMissingCodeBody) }
        )
        managerSingle.markReleaseTagIncompatible("v1.0.41-beta.1")
        assertTrue(managerSingle.isReleaseTagMarkedIncompatible("v1.0.41-beta.1"))
        val afterRejection = managerSingle.checkForUpdateDetailed(AppReleaseChannel.BETA, isManual = true)
        assertTrue("Previously discovered lower-versionCode tag must be skipped cleanly; got $afterRejection", afterRejection is UpdateCheckOutcome.UpToDate)
    }

    @Test
    fun betaUi_upToDateDisplaysLatestAvailableMessageWithoutBlockedWarning() {
        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AlwaysVisibleAppInfoSection(
                    isCheckingUpdate = false,
                    availableUpdate = null,
                    isDownloadingUpdate = false,
                    updateDownloadProgress = 0f,
                    onCheckForUpdate = {},
                    onDownloadAndInstallUpdate = {},
                    onRequestResetDefaults = {},
                    updateUiState = UpdateUiState(
                        status = UpdateStateKind.UP_TO_DATE,
                        selectedChannel = AppReleaseChannel.BETA,
                        installedVersionName = "1.0.40-beta.14",
                        installedVersionCode = 100414,
                        statusMessage = "You're using the latest available version.",
                        lastCheckSucceeded = true
                    ),
                    selectedUpdateChannel = AppReleaseChannel.BETA,
                    onSelectUpdateChannel = {},
                    allowChannelSwitching = true
                )
            }
        }

        composeTestRule.onNodeWithText("You're using the latest available version.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Incompatible update blocked", substring = true, ignoreCase = true).assertDoesNotExist()
        assertTrue(composeTestRule.onAllNodesWithText("GitHub", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }
}
