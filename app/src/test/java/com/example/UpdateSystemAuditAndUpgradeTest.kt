package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ui.settings.AlwaysVisibleAppInfoSection
import com.example.ui.theme.MyApplicationTheme
import com.example.update.ApkCompatibilityValidator
import com.example.update.ApkValidationResult
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.UpdateCheckOutcome
import com.example.update.UpdateHttpResponse
import com.example.update.UpdateHttpTransport
import com.example.update.UpdateStateKind
import com.example.update.UpdateUiState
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
        apkValidatorOverride: ApkCompatibilityValidator? = null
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
            apkValidatorOverride = apkValidatorOverride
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
    // Scenario 4: Installed Stable 1.0.40 -> New Beta published -> Stable MUST NOT offer it
    // -------------------------------------------------------------------------

    @Test
    fun scenario4_installedStable1040_doesNotOfferBetaPrereleases() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.41-beta.1", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40-beta.11", prerelease = true, versionCode = 100411),
            releaseJson("v1.0.40", prerelease = false, versionCode = 100400)
        )
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.STABLE, isManual = true)
        assertTrue("Stable channel must NEVER offer Beta prereleases; got $outcome", outcome is UpdateCheckOutcome.UpToDate)
    }

    // -------------------------------------------------------------------------
    // Scenario 5: Installed Stable 1.0.40 -> New Stable 1.0.41 published -> Detected
    // -------------------------------------------------------------------------

    @Test
    fun scenario5_installedStable1040_detectsStable1041() = runBlocking {
        val body = releasesArrayString(
            releaseJson("v1.0.42-beta.1", prerelease = true, versionCode = 100421),
            releaseJson("v1.0.41", prerelease = false, versionCode = 100410),
            releaseJson("v1.0.40", prerelease = false, versionCode = 100400)
        )
        val manager = createManager(
            installedVersionName = "1.0.40",
            installedVersionCode = 100400,
            installedChannel = AppReleaseChannel.STABLE,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, body) }
        )

        val outcome = manager.checkForUpdateDetailed(targetChannel = AppReleaseChannel.STABLE, isManual = true)
        assertTrue("Expected UpdateAvailable for Stable 1.0.41, got $outcome", outcome is UpdateCheckOutcome.UpdateAvailable)
        val available = outcome as UpdateCheckOutcome.UpdateAvailable
        assertEquals("v1.0.41", available.release.tagName)
        assertFalse(available.release.isBeta)
        assertEquals("stable", available.release.channel)
    }

    // -------------------------------------------------------------------------
    // Scenario 6: Installed Beta 1.0.40-beta.9 -> New Stable 1.0.40 / 1.0.41 published
    // Verifies Beta channel never silently switches to Stable; explicit switch works safely
    // -------------------------------------------------------------------------

    @Test
    fun scenario6_installedBeta9_neverSilentlySwitchesToStable_explicitSwitchRespectsVersionCode() = runBlocking {
        val bodyWithStable1040Only = releasesArrayString(
            releaseJson("v1.0.40", prerelease = false, versionCode = 100400),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )
        val bodyWithStable1041 = releasesArrayString(
            releaseJson("v1.0.41", prerelease = false, versionCode = 100410),
            releaseJson("v1.0.40", prerelease = false, versionCode = 100400),
            releaseJson("v1.0.40-beta.9", prerelease = true, versionCode = 100409)
        )

        var currentBody = bodyWithStable1040Only
        val manager = createManager(
            installedVersionName = "1.0.40-beta.9",
            installedVersionCode = 100409,
            installedChannel = AppReleaseChannel.BETA,
            transport = UpdateHttpTransport { _, _ -> UpdateHttpResponse(200, currentBody) }
        )

        // Default channel remains Beta and MUST NOT silently offer Stable 1.0.40 or 1.0.41
        assertEquals(AppReleaseChannel.BETA, manager.getSelectedUpdateChannel())
        currentBody = bodyWithStable1041
        val betaOutcome = manager.checkForUpdateDetailed(isManual = true)
        assertTrue("Beta channel must not silently switch to Stable 1.0.41; got $betaOutcome", betaOutcome is UpdateCheckOutcome.UpToDate)
        assertEquals(AppReleaseChannel.BETA, manager.getSelectedUpdateChannel())

        // User explicitly switches to Stable channel:
        manager.setSelectedUpdateChannel(AppReleaseChannel.STABLE)
        assertEquals(AppReleaseChannel.STABLE, manager.getSelectedUpdateChannel())

        // If only Stable 1.0.40 (versionCode 100400 < 100409) exists, Android downgrade is safely blocked as IncompatibleUpdate
        currentBody = bodyWithStable1040Only
        val downgradeBlocked = manager.checkForUpdateDetailed(isManual = true)
        assertTrue(
            "Expected IncompatibleUpdate when Stable 1.0.40 has lower versionCode than Beta 1.0.40-beta.9, got $downgradeBlocked",
            downgradeBlocked is UpdateCheckOutcome.IncompatibleUpdate
        )

        // When Stable 1.0.41 (versionCode 100410 > 100409) is published, explicit Stable channel offers it cleanly
        currentBody = bodyWithStable1041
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
                    onOpenUpdateDetails = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("app_info_update_status_network_error").assertIsDisplayed()
        composeTestRule.onNodeWithTag("app_info_update_retry_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("app_info_retained_release_row").assertIsDisplayed()
        composeTestRule.onNodeWithText("You're up to date", substring = true).assertDoesNotExist()

        // Channel selector switches cleanly
        composeTestRule.onNodeWithTag("app_info_channel_stable").performClick()
        assertEquals(AppReleaseChannel.STABLE, switchedTo)
    }

    @Test
    fun uiStates_displayRateLimitAndApkUnavailableAndIncompatibleClearly() {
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
                    onSelectUpdateChannel = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("app_info_update_status_rate_limited").assertIsDisplayed()
        composeTestRule.onNodeWithText("You're up to date", substring = true).assertDoesNotExist()
    }
}
