package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MainViewModel
import com.example.ui.projects.ProjectsHubScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.SmartHighwayToolsScreen
import com.example.ui.update.ReleaseHistoryDialog
import com.example.ui.update.UpdateAvailableDialog
import com.example.ui.update.WhatsNewDialog
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.ChangelogCategoryGroup
import com.example.update.ChangelogSourceStatus
import com.example.update.WhatsNewManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class ToolsConverterAndDynamicChangelogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        WhatsNewManager.resetSessionPoppedCacheForTesting()
        WhatsNewManager(app).clearForTesting()
        AppUpdateManager(app).clearAcknowledgedUpdateVersion()
    }

    @Test
    fun projectsHub_doesNotExposeKmzConverterEntry_andKeepsNewProjectButton() {
        val viewModel = MainViewModel(app)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectsHubScreen(
                    viewModel = viewModel,
                    onNavigateBack = {},
                    onNavigateToSurvey = {},
                    onNavigateToNotes = {},
                    onNavigateToPhotos = {}
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onAllNodesWithTag("open_global_chainage_converter_entry").assertCountEquals(0)
        composeRule.onAllNodes(hasText("KMZ / KML Converter", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(hasText("Global Chainage Correction & KMZ Converter", substring = true)).assertCountEquals(0)
        composeRule.onNodeWithTag("add_project_button").assertIsDisplayed()
    }

    @Test
    fun toolsScreen_showsKmzKmlConverterButton_opensStandaloneConverter_andBackReturnsToTools() {
        val viewModel = MainViewModel(app)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(
                    viewModel = viewModel,
                    onNavigateBack = {}
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Button exists in Tools grid and opens standalone KMZ / KML Converter screen
        composeRule.onNodeWithTag("tool_card_kmz_kml_converter").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onNodeWithTag("global_chainage_correction_screen").assertIsDisplayed()
        composeRule.onNodeWithText("KMZ / KML Converter").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_import_button").assertIsDisplayed()

        // Navigating Back returns cleanly to Tools screen without exiting Tools
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.onAllNodesWithTag("global_chainage_correction_screen").assertCountEquals(0)
        composeRule.onNodeWithTag("tool_card_kmz_kml_converter").assertIsDisplayed()
    }

    @Test
    fun parseChangelogJson_validatesRepoRootSchemaAndSupportsAllFiveCategories() {
        val sampleJson = """
            {
              "app": "CTECS",
              "latest_version": "1.0.37",
              "last_updated": "2026-12-08T10:00:00Z",
              "releases": [
                {
                  "version": "1.0.37-beta.4",
                  "release_date": "2026-12-08",
                  "release_type": "beta",
                  "changes": [
                    { "category": "New Features", "items": ["Added Tools KMZ Converter shortcut."] },
                    { "category": "UI/UX Improvements", "items": ["Refined changelog status badge."] }
                  ]
                },
                {
                  "version": "1.0.36",
                  "release_date": "2026-12-07",
                  "release_type": "stable",
                  "changes": [
                    { "category": "Bug Fixes", "items": ["Fixed heavy KMZ alignment import crash."] },
                    { "category": "Enhancements", "items": ["Improved centreline generation accuracy."] },
                    { "category": "Performance Improvements", "items": ["Faster streaming XML parser."] }
                  ]
                },
                {
                  "version": "1.0.35",
                  "release_date": "2026-12-06",
                  "release_type": "stable",
                  "changes": [
                    { "category": "Bug Fixes", "items": ["Minor Bugs Fixed."] }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseChangelogJson(sampleJson)
        assertEquals(3, parsed.size)
        assertEquals("1.0.37-beta.4", parsed[0].versionName)
        assertTrue(parsed[0].isBeta)
        assertEquals(ChangelogSourceStatus.LIVE, parsed[0].sourceStatus)
        assertEquals("1.0.36", parsed[1].versionName)
        assertFalse(parsed[1].isBeta)
        assertEquals(3, parsed[1].categories.size)
        assertEquals("Performance Improvements", parsed[1].categories[2].category)

        // Stable channel policy hides beta and caps at 2 stable releases
        val stableVisible = WhatsNewManager.filterReleasesForChannelPolicy(
            entries = parsed,
            channel = AppReleaseChannel.STABLE,
            installedVersion = "1.0.36"
        )
        assertEquals(listOf("1.0.36", "1.0.35"), stableVisible.map { it.versionName })

        // Beta channel policy includes matching beta release alongside latest 2 stable releases
        val betaVisible = WhatsNewManager.filterReleasesForChannelPolicy(
            entries = parsed,
            channel = AppReleaseChannel.BETA,
            installedVersion = "1.0.37-beta.4"
        )
        assertEquals(listOf("1.0.37-beta.4", "1.0.36", "1.0.35"), betaVisible.map { it.versionName })

        // Validate actual repository root changelog.json if present on test working dir
        val repoRootChangelog = listOf(File("changelog.json"), File("../changelog.json"))
            .firstOrNull { it.exists() }
        if (repoRootChangelog != null) {
            val repoEntries = AppUpdateManager.parseChangelogJson(repoRootChangelog.readText())
            assertTrue(repoEntries.isNotEmpty())
            assertTrue(repoEntries.all { it.hasNotesContent })
        }
    }

    @Test
    fun syncDynamicChangelog_followsStrictLiveCachedDefaultPriority() = runBlocking {
        val manager = WhatsNewManager(app)

        // 1. Offline with no cache -> Default Changelog (never empty/unavailable)
        val defaultSync = manager.syncDynamicChangelog(
            forceRefresh = true,
            channel = AppReleaseChannel.STABLE,
            installedVersion = "1.0.37",
            remoteFetcher = { Result.failure(RuntimeException("Offline")) }
        )
        assertEquals(ChangelogSourceStatus.DEFAULT, defaultSync.sourceStatus)
        assertTrue(defaultSync.currentVersionEntry.resolvedCategoryGroups().flatMap { it.items }
            .contains(WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM))
        assertTrue(defaultSync.currentVersionEntry.resolvedCategoryGroups().flatMap { it.items }
            .contains(WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM))

        // 2. Live remote fetch succeeds -> Live Changelog + cached on disk
        val liveJson = """
            {
              "app": "CTECS",
              "latest_version": "1.0.37",
              "last_updated": "2026-12-08T10:00:00Z",
              "releases": [
                {
                  "version": "1.0.37",
                  "release_date": "2026-12-08",
                  "release_type": "stable",
                  "changes": [
                    { "category": "New Features", "items": ["Dynamic GitHub changelog sync."] }
                  ]
                }
              ]
            }
        """.trimIndent()
        val liveSync = manager.syncDynamicChangelog(
            forceRefresh = true,
            channel = AppReleaseChannel.STABLE,
            installedVersion = "1.0.37",
            remoteFetcher = { Result.success(AppUpdateManager.parseChangelogJson(liveJson)) }
        )
        assertEquals(ChangelogSourceStatus.LIVE, liveSync.sourceStatus)
        assertEquals("1.0.37", liveSync.currentVersionEntry.versionName)
        assertTrue(liveSync.currentVersionEntry.resolvedCategoryGroups().flatMap { it.items }
            .contains("Dynamic GitHub changelog sync."))

        // 3. Subsequent network failure / malformed JSON -> falls back to Cached Changelog
        val cachedSync = manager.syncDynamicChangelog(
            forceRefresh = true,
            channel = AppReleaseChannel.STABLE,
            installedVersion = "1.0.37",
            remoteFetcher = { Result.failure(IllegalArgumentException("Malformed JSON")) }
        )
        assertEquals(ChangelogSourceStatus.CACHED, cachedSync.sourceStatus)
        assertEquals("1.0.37", cachedSync.currentVersionEntry.versionName)
        assertTrue(cachedSync.currentVersionEntry.resolvedCategoryGroups().flatMap { it.items }
            .contains("Dynamic GitHub changelog sync."))
    }

    @Test
    fun updateEnrichmentAndAcknowledgment_shareUnifiedChangelogAndPreventRepeatedAutoAlerts() {
        val manager = AppUpdateManager(app)
        val entries = AppUpdateManager.parseChangelogJson(
            """
            {
              "app": "CTECS",
              "latest_version": "2.1.0",
              "last_updated": "2026-12-08T10:00:00Z",
              "releases": [
                {
                  "version": "2.1.0",
                  "release_date": "2026-12-08",
                  "release_type": "stable",
                  "changes": [
                    { "category": "New Features", "items": ["Added KMZ / KML Converter under Tools."] },
                    { "category": "Bug Fixes", "items": ["Fixed release notes fallback screen."] }
                  ]
                }
              ]
            }
            """.trimIndent()
        )
        val rawUpdate = AppReleaseInfo(
            tagName = "v2.1.0",
            versionName = "2.1.0",
            releaseName = "CTECS v2.1.0",
            releaseNotes = "",
            publishedAt = "",
            apkDownloadUrl = "https://example.com/CTECS-2.1.0.apk",
            apkSize = 18_000_000L,
            htmlUrl = AppUpdateManager.REPO_URL,
            isUpdateAvailable = true
        )

        val enriched = AppUpdateManager.enrichReleaseInfoWithChangelog(
            releaseInfo = rawUpdate,
            changelogEntries = entries,
            sourceStatus = ChangelogSourceStatus.LIVE
        )
        assertEquals(ChangelogSourceStatus.LIVE, enriched.changelogSourceStatus)
        assertEquals("2026-12-08", enriched.publishedAt)
        assertEquals(2, enriched.changelogCategories.size)
        assertTrue(enriched.releaseNotes.contains("Added KMZ / KML Converter under Tools."))

        // Unmatched release with empty body gets Default Changelog (never "No release notes provided.")
        val fallbackEnriched = AppUpdateManager.enrichReleaseInfoWithChangelog(
            releaseInfo = rawUpdate.copy(tagName = "v2.2.0", versionName = "2.2.0", releaseNotes = ""),
            changelogEntries = entries,
            sourceStatus = ChangelogSourceStatus.LIVE
        )
        assertEquals(ChangelogSourceStatus.DEFAULT, fallbackEnriched.changelogSourceStatus)
        assertTrue(fallbackEnriched.releaseNotes.contains(WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM))
        assertTrue(fallbackEnriched.releaseNotes.contains(WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM))

        // Acknowledging v2.1.0 suppresses duplicate auto-alert for v2.1.0, but NOT for v2.2.0
        assertFalse(manager.isUpdateVersionAcknowledged("v2.1.0"))
        manager.acknowledgeUpdateVersion("v2.1.0")
        assertTrue(manager.isUpdateVersionAcknowledged("2.1.0"))
        assertFalse(manager.isUpdateVersionAcknowledged("v2.2.0"))
    }

    @Test
    fun updateAvailableDialog_andDialogs_renderStatusBadgeAndCategorizedItems() {
        val updateInfo = AppReleaseInfo(
            tagName = "v2.1.0",
            versionName = "2.1.0",
            releaseName = "CTECS v2.1.0",
            releaseNotes = "",
            publishedAt = "2026-12-08",
            apkDownloadUrl = "https://example.com/CTECS-2.1.0.apk",
            apkSize = 20_000_000L,
            htmlUrl = AppUpdateManager.REPO_URL,
            isUpdateAvailable = true,
            changelogCategories = listOf(
                ChangelogCategoryGroup("New Features", listOf("Tools KMZ Converter shortcut.")),
                ChangelogCategoryGroup("Performance Improvements", listOf("Reduced memory usage on KMZ load."))
            ),
            changelogSourceStatus = ChangelogSourceStatus.LIVE
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                UpdateAvailableDialog(
                    releaseInfo = updateInfo,
                    isDownloading = false,
                    downloadProgress = 0f,
                    onDownloadAndInstall = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("update_available_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("changelog_source_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Live Changelog").assertIsDisplayed()
        composeRule.onNodeWithText("Tools KMZ Converter shortcut.").assertIsDisplayed()
        composeRule.onNodeWithText("Performance Improvements").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun whatsNewAndHistoryDialogs_neverDisplayReleaseNotesUnavailable() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WhatsNewDialog(
                    versionName = "1.0.37-beta.4",
                    releaseEntry = WhatsNewManager.buildDefaultReleaseEntry("1.0.37-beta.4", "beta"),
                    sourceStatus = ChangelogSourceStatus.DEFAULT,
                    onRefresh = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("v1.0.37-beta.4").assertIsDisplayed()
        composeRule.onNodeWithText("Default Changelog").assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM).assertIsDisplayed()
        composeRule.onNodeWithText(WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM).assertIsDisplayed()
        composeRule.onAllNodes(hasText("Release Notes Unavailable", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(hasText("Release notes are unavailable", substring = true)).assertCountEquals(0)
    }

    @Test
    fun releaseHistoryDialog_displaysCachedStatusBadgeCorrectly() {
        val entries = AppUpdateManager.parseChangelogJson(
            """
            {
              "app": "CTECS",
              "latest_version": "1.0.36",
              "last_updated": "2026-12-07T12:00:00Z",
              "releases": [
                {
                  "version": "1.0.36",
                  "release_date": "2026-12-07",
                  "release_type": "stable",
                  "changes": [
                    { "category": "UI/UX Improvements", "items": ["Added live/cached status badge."] }
                  ]
                }
              ]
            }
            """.trimIndent(),
            sourceStatus = ChangelogSourceStatus.CACHED
        )
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ReleaseHistoryDialog(
                    history = entries,
                    isLoading = false,
                    errorMessage = null,
                    sourceStatus = ChangelogSourceStatus.CACHED,
                    onRefresh = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("Cached Changelog").assertIsDisplayed()
        composeRule.onNodeWithText("UI/UX Improvements").assertIsDisplayed()
        composeRule.onNodeWithText("Added live/cached status badge.").assertIsDisplayed()
    }
}
