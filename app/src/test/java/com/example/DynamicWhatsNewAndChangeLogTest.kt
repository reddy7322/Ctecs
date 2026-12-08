package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.ui.settings.AlwaysVisibleAppInfoSection
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.update.WhatsNewDialog
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.ReleaseChangeCategory
import com.example.update.StableReleaseNoteEntry
import com.example.update.WhatsNewManager
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class DynamicWhatsNewAndChangeLogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        WhatsNewManager.resetSessionPoppedCacheForTesting()
        WhatsNewManager(app).clearForTesting()
    }

    @Test
    fun parseStableReleasesJson_filtersOnlyStableAndCategorizesDynamicNotes() {
        val sampleGitHubJson = """
            [
              {
                "tag_name": "v2.1.0-beta.1",
                "name": "CTECS v2.1.0 Beta 1",
                "draft": false,
                "prerelease": true,
                "published_at": "2026-12-05T10:00:00Z",
                "body": "### New Features\n- Beta experimental test"
              },
              {
                "tag_name": "v2.0.1",
                "name": "CTECS v2.0.1 Stable",
                "draft": true,
                "prerelease": false,
                "published_at": "2026-12-05T09:00:00Z",
                "body": "Draft notes"
              },
              {
                "tag_name": "v2.0.0",
                "name": "CTECS Highway Pro v2.0.0",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-01T14:30:00Z",
                "html_url": "https://github.com/reddy7322/Ctecs/releases/tag/v2.0.0",
                "body": "## CTECS v2.0.0\n### New Features\n- **Dynamic Chainage Calibration**: Live coverage halo on home mini-map.\n- Automated KMZ Boundary Markers\n### Improvements\n- **Faster GPS Lock**: Reduced cold start delay.\n### Bug Fixes\n- Fixed video audio sync on 60fps capture.\n**Full Changelog**: https://github.com/reddy7322/Ctecs/compare/v1.9.0...v2.0.0"
              },
              {
                "tag_name": "v1.9.0",
                "name": "CTECS v1.9.0",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-11-10T08:15:00Z",
                "html_url": "https://github.com/reddy7322/Ctecs/releases/tag/v1.9.0",
                "body": "- **AMOLED Mode**: Pure black Settings redesign.\n- Improved battery usage in standby."
              },
              {
                "tag_name": "v1.8.0",
                "name": "CTECS v1.8.0",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-10-05T08:15:00Z",
                "html_url": "https://github.com/reddy7322/Ctecs/releases/tag/v1.8.0",
                "body": "- Older third release should be excluded beyond latest 2"
              }
            ]
        """.trimIndent()

        val stableEntries = AppUpdateManager.parseStableReleasesJson(sampleGitHubJson)
        assertEquals(2, stableEntries.size)
        assertEquals("2.0.0", stableEntries[0].versionName)
        assertEquals("1.9.0", stableEntries[1].versionName)

        val v2 = stableEntries[0]
        assertTrue(v2.formattedDate.contains("2026"))
        assertEquals(2, v2.newFeatures.size)
        assertEquals("Dynamic Chainage Calibration", v2.newFeatures[0].title)
        assertEquals("Live coverage halo on home mini-map.", v2.newFeatures[0].description)
        assertEquals("Automated KMZ Boundary Markers", v2.newFeatures[1].title)

        assertTrue(v2.improvements.isEmpty())
        assertEquals(2, v2.bugFixes.size)
        assertEquals("Faster GPS Lock", v2.bugFixes[0].title)
        assertEquals("Fixed video audio sync on 60fps capture.", v2.bugFixes[1].title)

        // No hardcoded defaults when release body is empty
        val emptyStructured = WhatsNewManager.parseStructuredReleaseNotes("")
        assertTrue(emptyStructured.isEmpty)
        assertTrue(WhatsNewManager.parseReleaseNotesToFeatures("").isEmpty())
    }

    @Test
    fun parseReleaseNotes_stripsMarkdownUrlsCommitHashesAndDeveloperNoise() {
        val rawBody = """
            Ctecs Release 1.0.34
            ## What's Changed
            * feat(camera): **Smart Haptic Feedback** on photo capture by @reddy7322 in https://github.com/reddy7322/Ctecs/pull/42
            * fix(gps): [Chainage Drift](https://github.com/reddy7322/Ctecs/commit/abcdef123456) resolved smooth recovery (#43) (abcdef1)
            * perf: Faster launch startup by @contributor1 in #44
            * chore: Bump dependencies and CI workflow
            * ci: Update GitHub Actions runner
            **Full Changelog**: https://github.com/reddy7322/Ctecs/commits/v1.0.34
        """.trimIndent()

        val structured = WhatsNewManager.parseStructuredReleaseNotes(rawBody)
        assertEquals(1, structured.newFeatures.size)
        assertEquals(2, structured.bugFixes.size)
        assertTrue(structured.improvements.isEmpty())

        val allRendered = (structured.newFeatures + structured.bugFixes).joinToString(" ") {
            "${it.title} ${it.description}"
        }
        assertFalse(allRendered.contains("github.com", ignoreCase = true))
        assertFalse(allRendered.contains("http", ignoreCase = true))
        assertFalse(allRendered.contains("Full Changelog", ignoreCase = true))
        assertFalse(allRendered.contains("@"))
        assertFalse(allRendered.contains("#42"))
        assertFalse(allRendered.contains("abcdef1"))
        assertFalse(allRendered.contains("**"))
        assertFalse(allRendered.contains("feat(", ignoreCase = true))
        assertFalse(allRendered.contains("fix(", ignoreCase = true))
        assertFalse(allRendered.contains("chore", ignoreCase = true))
        assertFalse(allRendered.contains("Ctecs Release 1.0.34", ignoreCase = true))

        assertTrue(structured.newFeatures[0].title.contains("Smart Haptic Feedback on photo capture"))
        assertTrue(structured.bugFixes[0].title.contains("Chainage Drift resolved smooth recovery"))
        assertTrue(structured.bugFixes[1].title.contains("Faster launch startup"))

        // Release with only title + Full Changelog link yields empty notes -> shows clean fallback instead of raw link
        val changelogOnly = WhatsNewManager.parseStructuredReleaseNotes(
            "Ctecs Release 1.0.34\n\n**Full Changelog**: https://github.com/reddy7322/Ctecs/commits/v1.0.34"
        )
        assertTrue(changelogOnly.isEmpty)
    }

    @Test
    fun whatsNewManager_maintainsVersionWiseHistoryAndPreventsDuplicatePopups() = runBlocking {
        val manager = WhatsNewManager(app)

        // Version 1.0 launches first time -> triggers once, never duplicates
        assertTrue(manager.tryConsumeAutoPopupForVersion("1.0"))
        assertFalse(manager.tryConsumeAutoPopupForVersion("1.0"))
        assertFalse(manager.shouldShowWhatsNewOnLaunch("1.0"))

        // Upgrade to 1.2.0 -> triggers once for 1.2.0, never repeats for 1.2.0
        assertTrue(manager.shouldShowWhatsNewOnLaunch("1.2.0"))
        assertTrue(manager.tryConsumeAutoPopupForVersion("1.2.0"))
        assertFalse(manager.tryConsumeAutoPopupForVersion("1.2.0"))
        assertFalse(manager.shouldShowWhatsNewOnLaunch("1.2.0"))

        // Even after clearing in-memory cache (simulating app restart), persisted seen set blocks duplicate
        WhatsNewManager.resetSessionPoppedCacheForTesting()
        assertFalse(manager.shouldShowWhatsNewOnLaunch("1.2.0"))
        assertFalse(manager.tryConsumeAutoPopupForVersion("1.2.0"))

        // Sync dynamic stable history twice with overlapping versions -> deduplicates cleanly & sorts newest first
        val batch1 = listOf(
            AppUpdateManager.toStableReleaseNoteEntry(
                AppReleaseInfo(
                    tagName = "v1.1.0",
                    versionName = "1.1.0",
                    releaseName = "CTECS v1.1.0",
                    releaseNotes = "### New Features\n- Offline KMZ Viewer",
                    publishedAt = "2026-10-01T10:00:00Z",
                    apkDownloadUrl = null,
                    htmlUrl = "",
                    isUpdateAvailable = false
                )
            )!!
        )
        val sync1 = manager.syncStableReleaseHistory(forceRefresh = true) { Result.success(batch1) }
        assertTrue(sync1.isSuccess)

        val batch2 = listOf(
            AppUpdateManager.toStableReleaseNoteEntry(
                AppReleaseInfo(
                    tagName = "v1.2.0",
                    versionName = "1.2.0",
                    releaseName = "CTECS v1.2.0",
                    releaseNotes = "### Improvements\n- Faster Startup\n### Bug Fixes\n- Fixed map zoom",
                    publishedAt = "2026-12-01T10:00:00Z",
                    apkDownloadUrl = null,
                    htmlUrl = "",
                    isUpdateAvailable = false
                )
            )!!,
            AppUpdateManager.toStableReleaseNoteEntry(
                AppReleaseInfo(
                    tagName = "v1.1.0",
                    versionName = "1.1.0",
                    releaseName = "CTECS v1.1.0 Updated",
                    releaseNotes = "### New Features\n- Offline KMZ Viewer\n- Added Route Stats",
                    publishedAt = "2026-10-01T10:00:00Z",
                    apkDownloadUrl = null,
                    htmlUrl = "",
                    isUpdateAvailable = false
                )
            )!!
        )
        val sync2 = manager.syncStableReleaseHistory(forceRefresh = true) { Result.success(batch2) }
        assertTrue(sync2.isSuccess)

        val history = manager.getCachedReleaseHistory()
        assertEquals(2, history.size)
        assertEquals("1.2.0", history[0].versionName)
        assertEquals("1.1.0", history[1].versionName)
        assertEquals(2, history[1].newFeatures.size)

        val currentMatch = manager.getReleaseNotesForVersion("v1.2.0")
        assertNotNull(currentMatch)
        assertTrue(currentMatch?.improvements?.isEmpty() == true)
        assertEquals(2, currentMatch?.bugFixes?.size)

        // Newer stable release replaces the older entry, strictly keeping latest 2 releases
        val batch3 = listOf(
            AppUpdateManager.toStableReleaseNoteEntry(
                AppReleaseInfo(
                    tagName = "v1.3.0",
                    versionName = "1.3.0",
                    releaseName = "CTECS v1.3.0",
                    releaseNotes = "### New Features\n- Photo capture haptics",
                    publishedAt = "2026-12-06T10:00:00Z",
                    apkDownloadUrl = null,
                    htmlUrl = "",
                    isUpdateAvailable = false
                )
            )!!
        )
        manager.syncStableReleaseHistory(forceRefresh = true) { Result.success(batch3) }
        val updatedHistory = manager.getCachedReleaseHistory()
        assertEquals(2, updatedHistory.size)
        assertEquals("1.3.0", updatedHistory[0].versionName)
        assertEquals("1.2.0", updatedHistory[1].versionName)
        assertNull(manager.getReleaseNotesForVersion("1.1.0"))

        // Beta release info must never pollute stable release history
        manager.recordStableReleaseInfo(
            AppReleaseInfo(
                tagName = "v1.4.0-beta.1",
                versionName = "1.4.0-beta.1",
                releaseName = "Beta 1",
                releaseNotes = "- Beta item",
                publishedAt = "2026-12-07T10:00:00Z",
                apkDownloadUrl = null,
                htmlUrl = "",
                isUpdateAvailable = true,
                channel = "beta",
                isBeta = true
            )
        )
        assertNull(manager.getReleaseNotesForVersion("1.4.0-beta.1"))
    }

    @Test
    fun whatsNewDialog_displaysDynamicSectionsAndFallbackWhenUnavailable() {
        val dynamicEntry = StableReleaseNoteEntry(
            versionName = "2.4.0",
            tagName = "v2.4.0",
            releaseName = "CTECS Stable v2.4.0",
            publishedAt = "2026-12-05T12:00:00Z",
            formattedDate = "Dec 5, 2026",
            rawNotes = "",
            newFeatures = listOf(
                com.example.update.WhatsNewFeature("Smart Calibration Range", "Live ±2.5 km halo.", ReleaseChangeCategory.NEW_FEATURES.key)
            ),
            improvements = listOf(
                com.example.update.WhatsNewFeature("AMOLED Settings Layout", "Cleaner hierarchy.", ReleaseChangeCategory.IMPROVEMENTS.key)
            ),
            bugFixes = listOf(
                com.example.update.WhatsNewFeature("GPS Reconnect Fix", "Smooth recovery.", ReleaseChangeCategory.BUG_FIXES.key)
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WhatsNewDialog(
                    versionName = "2.4.0",
                    releaseEntry = dynamicEntry,
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("whats_new_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("whats_new_version_badge").assertTextContains("v2.4.0")
        composeRule.onNodeWithTag("whats_new_release_date").assertTextContains("Dec 5, 2026")
        composeRule.onNodeWithTag("whats_new_section_features").assertIsDisplayed()
        composeRule.onAllNodesWithTag("whats_new_section_improvements").assertCountEquals(0)
        composeRule.onNodeWithTag("whats_new_section_bug_fixes").assertIsDisplayed()
        composeRule.onNodeWithText("Smart Calibration Range").assertIsDisplayed()
        composeRule.onNodeWithText("AMOLED Settings Layout").assertIsDisplayed()
        composeRule.onNodeWithText("GPS Reconnect Fix").assertIsDisplayed()
        composeRule.onAllNodesWithTag("whats_new_default_fallback").assertCountEquals(0)
    }

    @Test
    fun whatsNewDialog_showsDefaultChangelogWhenNotesUnavailable() {
        var retryClicks = 0
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                WhatsNewDialog(
                    versionName = "2.5.0",
                    releaseEntry = null,
                    features = emptyList(),
                    isLoading = false,
                    unavailableMessage = WhatsNewManager.UNAVAILABLE_NOTES_FALLBACK_MESSAGE,
                    onRefresh = { retryClicks++ },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("whats_new_default_fallback").assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM).assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM).assertIsDisplayed()
        composeRule.onNodeWithText("Default Changelog").assertIsDisplayed()
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("Release Notes Unavailable", substring = true)).assertCountEquals(0)
        composeRule.onNodeWithTag("whats_new_retry_btn").assertIsDisplayed().performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun appInfo_opensDynamicReleaseHistoryDialogAndShowsPreviousVersionsAndFallback() {
        val sampleHistory = listOf(
            StableReleaseNoteEntry(
                versionName = "2.0.0",
                tagName = "v2.0.0",
                releaseName = "CTECS v2.0.0",
                publishedAt = "2026-12-01T10:00:00Z",
                formattedDate = "Dec 1, 2026",
                rawNotes = "",
                newFeatures = listOf(
                    com.example.update.WhatsNewFeature("Live Route Sync", "Auto alignment loading.", ReleaseChangeCategory.NEW_FEATURES.key)
                )
            ),
            StableReleaseNoteEntry(
                versionName = "1.9.0",
                tagName = "v1.9.0",
                releaseName = "CTECS v1.9.0",
                publishedAt = "2026-11-01T10:00:00Z",
                formattedDate = "Nov 1, 2026",
                rawNotes = "",
                bugFixes = listOf(
                    com.example.update.WhatsNewFeature("Fixed camera crash", "", ReleaseChangeCategory.BUG_FIXES.key)
                )
            )
        )
        var refreshCount = 0

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AlwaysVisibleAppInfoSection(
                        isCheckingUpdate = false,
                        availableUpdate = null,
                        isDownloadingUpdate = false,
                        updateDownloadProgress = 0f,
                        onCheckForUpdate = {},
                        onDownloadAndInstallUpdate = {},
                        onRequestResetDefaults = {},
                        releaseHistory = sampleHistory,
                        isLoadingReleaseNotes = false,
                        releaseNotesError = null,
                        onRefreshReleaseNotes = { refreshCount++ }
                    )
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("app_info_changelog_btn").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(refreshCount >= 1)

        composeRule.onNodeWithTag("release_history_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("release_history_item_2.0.0").assertIsDisplayed()
        composeRule.onNodeWithText("Live Route Sync").assertIsDisplayed()

        // Previous version row can be expanded to inspect earlier release notes
        composeRule.onNodeWithTag("release_history_item_1.9.0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Fixed camera crash").assertIsDisplayed()

        composeRule.onNodeWithTag("release_history_close_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("release_history_dialog").assertCountEquals(0)
    }

    @Test
    fun releaseHistoryDialog_limitsToTwoReleases_showsVersionAndDateOnlyHeaders_andFallbackWhenEmpty() {
        val entries = listOf(
            StableReleaseNoteEntry(
                versionName = "1.0.35",
                tagName = "v1.0.35",
                releaseName = "Ctecs Release 1.0.35",
                publishedAt = "2026-12-06T12:00:00Z",
                formattedDate = "Dec 6, 2026",
                rawNotes = "",
                newFeatures = listOf(
                    com.example.update.WhatsNewFeature("Photo capture haptics", "Crisp feedback on capture.", ReleaseChangeCategory.NEW_FEATURES.key)
                ),
                bugFixes = listOf(
                    com.example.update.WhatsNewFeature("Fixed GPS reconnect delay", "", ReleaseChangeCategory.BUG_FIXES.key)
                )
            ),
            StableReleaseNoteEntry(
                versionName = "1.0.34",
                tagName = "v1.0.34",
                releaseName = "Ctecs Release 1.0.34",
                publishedAt = "2026-12-05T12:00:00Z",
                formattedDate = "Dec 5, 2026",
                rawNotes = "**Full Changelog**: https://github.com/reddy7322/Ctecs/commits/v1.0.34"
            ),
            StableReleaseNoteEntry(
                versionName = "1.0.33",
                tagName = "v1.0.33",
                releaseName = "Ctecs Release 1.0.33",
                publishedAt = "2026-11-28T12:00:00Z",
                formattedDate = "Nov 28, 2026",
                rawNotes = "",
                newFeatures = listOf(
                    com.example.update.WhatsNewFeature("Older third release", "", ReleaseChangeCategory.NEW_FEATURES.key)
                )
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                com.example.ui.update.ReleaseHistoryDialog(
                    history = entries,
                    isLoading = false,
                    errorMessage = null,
                    onRefresh = {},
                    onDismiss = {}
                )
            }
        }

        // Shows latest 2 releases only
        composeRule.onNodeWithTag("release_history_item_1.0.35").assertIsDisplayed()
        composeRule.onNodeWithTag("release_history_item_1.0.34").assertIsDisplayed()
        composeRule.onAllNodesWithTag("release_history_item_1.0.33").assertCountEquals(0)

        // Header shows version + date only (no LATEST/CURRENT badges, no raw links or release title echoes)
        composeRule.onNodeWithText("v1.0.35").assertIsDisplayed()
        composeRule.onNodeWithText("Dec 6, 2026").assertIsDisplayed()
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("LATEST", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("github.com", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("Full Changelog", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("Ctecs Release 1.0.35", substring = true)).assertCountEquals(0)

        // Expanding 1.0.34 with no parsed features shows automatic default changelog, not unavailable text
        composeRule.onNodeWithTag("release_history_item_1.0.34").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("release_history_entry_fallback_1.0.34").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM).assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM).assertIsDisplayed()
    }

    @Test
    fun releaseHistoryDialog_showsDefaultChangelogAndRefreshWhenEmpty() {
        var retried = 0
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                com.example.ui.update.ReleaseHistoryDialog(
                    history = emptyList(),
                    isLoading = false,
                    errorMessage = WhatsNewManager.UNAVAILABLE_NOTES_FALLBACK_MESSAGE,
                    onRefresh = { retried++ },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("release_history_default_fallback").assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM).assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM).assertIsDisplayed()
        composeRule.onNodeWithText("Default Changelog").assertIsDisplayed()
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("Release Notes Unavailable", substring = true)).assertCountEquals(0)
        composeRule.onNodeWithTag("release_history_retry_btn").assertIsDisplayed().performClick()
        assertEquals(1, retried)
    }
}
