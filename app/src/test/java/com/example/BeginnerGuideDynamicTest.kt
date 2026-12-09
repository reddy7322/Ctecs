package com.example

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.guide.ActiveWalkthroughSession
import com.example.guide.BeginnerGuideCatalog
import com.example.guide.BeginnerGuideManager
import com.example.guide.BeginnerGuideProgressState
import com.example.guide.BundledBeginnerGuideCatalog
import com.example.guide.GuideCategoryId
import com.example.guide.GuideChangeType
import com.example.guide.GuideChannel
import com.example.guide.GuideContentSource
import com.example.guide.GuideModule
import com.example.guide.GuideScreenId
import com.example.guide.GuideStep
import com.example.guide.RemoteGuideFetcher
import com.example.ui.guide.BeginnerGuideController
import com.example.ui.guide.BeginnerGuideHubScreen
import com.example.ui.guide.BeginnerGuideUiState
import com.example.ui.guide.FirstLaunchWelcomeDialog
import com.example.ui.guide.GuideAnchorRegistry
import com.example.ui.guide.GuideSpotlightOverlay
import com.example.ui.guide.WhatsNewGuideDialog
import com.example.ui.theme.MyApplicationTheme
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BeginnerGuideDynamicTest {

  @get:Rule
  val composeRule = createComposeRule()

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.getSharedPreferences("ctecs_beginner_guide_prefs", Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
  }

  // ============================================================================
  // 1. VERSION COMPARISON, CHANNEL FILTERING & AUTOMATIC FEATURE PRUNING
  // ============================================================================
  @Test
  fun versionComparisonAndCompatibilityFilteringPrunesRemovedOrMismatchedFeatures() {
    assertTrue(BeginnerGuideManager.compareVersions("1.0", "1.2.1-beta.2") < 0)
    assertTrue(BeginnerGuideManager.compareVersions("1.2.1-beta.2", "1.2.1") < 0)
    assertTrue(BeginnerGuideManager.compareVersions("1.2.1", "2.2.0") < 0)
    assertEquals(0, BeginnerGuideManager.compareVersions("v2.2.0", "2.2.0"))

    val manager = BeginnerGuideManager(
      context = context,
      installedVersion = "2.2.0",
      installedBuildCode = 12,
      installedChannel = "stable",
      activeFeatureIds = setOf("feat_active_stable", "feat_future_only", "feat_beta_only"),
    )

    val customCatalog = BeginnerGuideCatalog(
      catalogVersion = "2.2.0",
      modules = listOf(
        GuideModule(
          moduleId = "mod_test",
          categoryId = GuideCategoryId.GETTING_STARTED,
          title = "Test Module",
          subtitle = "Subtitle",
          screenId = GuideScreenId.HOME,
          iconKey = "home",
          steps = listOf(
            sampleStep("s_ok", "feat_active_stable", minVer = "1.0", channel = GuideChannel.STABLE),
            sampleStep("s_removed", "feat_removed_from_app", minVer = "1.0", channel = GuideChannel.ALL),
            sampleStep("s_future", "feat_future_only", minVer = "3.0.0", channel = GuideChannel.ALL),
            sampleStep("s_beta", "feat_beta_only", minVer = "1.0", channel = GuideChannel.BETA),
          ),
        )
      ),
    )

    val (filtered, pruned) = manager.filterForInstalledBuild(customCatalog)
    assertEquals(1, filtered.allSteps.size)
    assertEquals("s_ok", filtered.allSteps.first().stepId)
    assertEquals(3, pruned)
  }

  // ============================================================================
  // 2. FIRST-LAUNCH WELCOME vs DYNAMIC APP UPDATE "WHAT'S NEW" DELTA
  // ============================================================================
  @Test
  fun firstLaunchShowsWelcomeAndSubsequentAppUpdateShowsOnlyChangedFeatures() {
    // Launch 1: Fresh install on v1.0 (build 1)
    val v1Manager = BeginnerGuideManager(
      context = context,
      installedVersion = "1.0",
      installedBuildCode = 1,
      installedChannel = "stable",
      activeFeatureIds = setOf("feat_home", "feat_calibration", "feat_weather"),
    )
    val v1Catalog = BeginnerGuideCatalog(
      catalogVersion = "1.0.0",
      modules = listOf(
        GuideModule(
          moduleId = "mod_core",
          categoryId = GuideCategoryId.GETTING_STARTED,
          title = "Core",
          subtitle = "Core features",
          screenId = GuideScreenId.HOME,
          iconKey = "home",
          steps = listOf(
            sampleStep("s_home", "feat_home", contentVer = 1),
            sampleStep("s_cal", "feat_calibration", contentVer = 1),
          ),
        )
      ),
    )

    val firstDelta = v1Manager.evaluateVersionDelta(v1Catalog, prunedCount = 0)
    assertTrue(firstDelta.shouldShowWelcome)
    assertFalse(firstDelta.shouldShowWhatsNew)

    // User acknowledges welcome (e.g., taps Skip or Start Guide)
    v1Manager.acknowledgeWelcome(v1Catalog)

    // Re-launch on same version: neither Welcome nor What's New should repeat
    val repeatSameVer = v1Manager.evaluateVersionDelta(v1Catalog, prunedCount = 0)
    assertFalse(repeatSameVer.shouldShowWelcome)
    assertFalse(repeatSameVer.shouldShowWhatsNew)

    // App updates to v2.2.0 (build 12):
    // - feat_home stays contentVersion 1 (unchanged -> must NOT reappear)
    // - feat_calibration updated to contentVersion 2 -> MUST appear
    // - feat_weather newly added with changeType ADDED -> MUST appear
    val v2Manager = BeginnerGuideManager(
      context = context,
      installedVersion = "2.2.0",
      installedBuildCode = 12,
      installedChannel = "stable",
      activeFeatureIds = setOf("feat_home", "feat_calibration", "feat_weather"),
    )
    val v2Catalog = BeginnerGuideCatalog(
      catalogVersion = "2.2.0",
      modules = listOf(
        GuideModule(
          moduleId = "mod_core",
          categoryId = GuideCategoryId.GETTING_STARTED,
          title = "Core",
          subtitle = "Core features",
          screenId = GuideScreenId.HOME,
          iconKey = "home",
          steps = listOf(
            sampleStep("s_home", "feat_home", contentVer = 1),
            sampleStep("s_cal", "feat_calibration", contentVer = 2, changeType = GuideChangeType.MODIFIED),
            sampleStep("s_weather", "feat_weather", contentVer = 1, changeType = GuideChangeType.ADDED),
          ),
        )
      ),
    )

    val updateDelta = v2Manager.evaluateVersionDelta(v2Catalog, prunedCount = 0)
    assertFalse(updateDelta.shouldShowWelcome)
    assertTrue(updateDelta.shouldShowWhatsNew)
    assertEquals(listOf("s_cal", "s_weather"), updateDelta.newOrModifiedSteps.map { it.stepId })

    // Acknowledge What's New -> must not show again on next launch
    v2Manager.acknowledgeUpdateIntro(v2Catalog, updateDelta.newOrModifiedSteps)
    val postAckDelta = v2Manager.evaluateVersionDelta(v2Catalog, prunedCount = 0)
    assertFalse(postAckDelta.shouldShowWhatsNew)
  }

  // ============================================================================
  // 3. REMOTE JSON STRICT VALIDATION, INCREMENTAL MERGE & OFFLINE FALLBACK
  // ============================================================================
  @Test
  fun remoteJsonValidatesSanitizesMergesIncrementallyAndFallsBackOffline() = runBlocking {
    // Malformed / invalid schema version must be rejected safely
    val badSchema = """{"schema_version":99,"catalog_version":"9.9.9","modules":[]}"""
    assertNull(BeginnerGuideManager.parseAndValidateRemoteCatalogJson(badSchema, GuideContentSource.LIVE_REMOTE))

    // Valid schema-v1 remote JSON with HTML markup gets sanitized strictly to plain text
    val validIncrementalRemoteJson = """
      {
        "schema_version": 1,
        "catalog_version": "2.3.0",
        "updated_at": "2026-12-10",
        "modules": [
          {
            "module_id": "mod_calibration",
            "category_id": "CHAINAGE_CALIBRATION",
            "title": "<b>Smart Calibration</b>",
            "subtitle": "Updated ±2.5 KM range guidance",
            "screen_id": "CALIBRATION",
            "icon_key": "tune",
            "min_app_version": "1.0",
            "channel": "all",
            "tutorial_version": 3,
            "steps": [
              {
                "step_id": "cal_range_overview",
                "feature_id": "calibration_verified_coverage",
                "content_version": 3,
                "title": "<script>x</script>±2.5 KM Live Range",
                "description": "Automatic calibrated chainage over 5 KM per reference.",
                "how_to_use": ["Open Calibration from Projects", "Save verified milestone"],
                "screen_id": "CALIBRATION",
                "target_anchor_id": "calibration_range_card",
                "icon_key": "tune",
                "change_type": "MODIFIED"
              }
            ]
          }
        ]
      }
    """.trimIndent()

    val managerWithRemote = BeginnerGuideManager(
      context = context,
      installedVersion = "2.3.0",
      installedBuildCode = 15,
      installedChannel = "stable",
      remoteFetcher = RemoteGuideFetcher { validIncrementalRemoteJson },
    )

    val (synced, didUpdate) = managerWithRemote.syncRemoteCatalogIfAvailable()
    assertTrue(didUpdate)
    assertEquals("2.3.0", synced.catalogVersion)
    // Untouched bundled modules (like Home & Weather) are preserved via incremental merge
    assertTrue(synced.modules.any { it.moduleId == "mod_getting_started" })
    val calMod = synced.modules.first { it.moduleId == "mod_calibration" }
    assertEquals("Smart Calibration", calMod.title)
    assertFalse(calMod.steps.first().title.contains("<script>"))

    // Subsequent offline instance reads locally cached validated remote catalog
    val offlineManager = BeginnerGuideManager(
      context = context,
      installedVersion = "2.3.0",
      installedBuildCode = 15,
      installedChannel = "stable",
      remoteFetcher = RemoteGuideFetcher { null },
    )
    val (offlineCatalog, offlineUpdated) = offlineManager.syncRemoteCatalogIfAvailable()
    assertFalse(offlineUpdated)
    assertEquals("2.3.0", offlineCatalog.catalogVersion)
    assertEquals(GuideContentSource.CACHED_REMOTE, offlineCatalog.source)
  }

  // ============================================================================
  // 4. LOCAL PROGRESS PERSISTENCE, SINGLE-MODULE REPLAY & FULL RESET
  // ============================================================================
  @Test
  fun localProgressSupportsCompletionSkipSingleReplayAndResetWithoutAccounts() {
    val manager = BeginnerGuideManager(
      context = context,
      installedVersion = "2.2.0",
      installedBuildCode = 12,
    )
    val catalog = manager.loadActiveCompatibleCatalog().first
    assertTrue(GuideCategoryId.entries.all { cat -> catalog.modules.any { it.categoryId == cat } })

    val firstModule = catalog.modules[0]
    val secondModule = catalog.modules[1]
    val stepA = firstModule.steps.first()
    val stepB = secondModule.steps.first()

    manager.markStepCompleted(stepA)
    manager.markStepCompleted(stepB)
    manager.setAutoHintsEnabled(false)
    manager.setUpdateIntroEnabled(false)

    val saved = manager.loadProgress()
    assertTrue(stepA.stepId in saved.completedStepIds)
    assertTrue(stepB.stepId in saved.completedStepIds)
    assertFalse(saved.autoHintsEnabled)
    assertFalse(saved.updateIntroEnabled)

    // Replay only firstModule -> secondModule progress stays intact
    val afterReplay = manager.clearModuleProgress(firstModule)
    assertFalse(stepA.stepId in afterReplay.completedStepIds)
    assertTrue(stepB.stepId in afterReplay.completedStepIds)

    // Reset all -> clears completed steps but keeps preferences intact
    val afterReset = manager.resetAllProgress()
    assertTrue(afterReset.completedStepIds.isEmpty())
    assertTrue(afterReset.welcomeAcknowledged)
    assertFalse(afterReset.autoHintsEnabled)
    assertFalse(afterReset.updateIntroEnabled)
  }

  // ============================================================================
  // 5. COMPOSE UI TESTS: WELCOME, WHAT'S NEW, HUB & SPOTLIGHT WALKTHROUGH
  // ============================================================================
  @Test
  fun firstLaunchWelcomeDialogRendersAndInvokesStartAndSkip() {
    var started = false
    var skipped = false
    composeRule.setContent {
      MyApplicationTheme(themeMode = "amoled") {
        FirstLaunchWelcomeDialog(
          onStartGuide = { started = true },
          onSkip = { skipped = true },
        )
      }
    }

    composeRule.onNodeWithTag("guide_welcome_dialog").assertIsDisplayed()
    composeRule.onNodeWithText("Welcome to CTECS").assertIsDisplayed()
    composeRule.onNodeWithTag("guide_welcome_start").performClick()
    composeRule.onNodeWithTag("guide_welcome_skip").performClick()
    assertTrue(started)
    assertTrue(skipped)
  }

  @Test
  fun whatsNewGuideDialogShowsOnlyChangedFeaturesAndSupportsShowMeAndExplore() {
    var shownStepId: String? = null
    var explored = false
    var dismissed = false
    val changed = listOf(
      sampleStep("s_cal", "calibration_range_2_5km", contentVer = 2, changeType = GuideChangeType.MODIFIED)
        .copy(title = "±2.5 KM Calibration"),
      sampleStep("s_weather", "weather_live_minimap", contentVer = 2, changeType = GuideChangeType.ADDED)
        .copy(title = "Weather Live Mini Map"),
    )

    composeRule.setContent {
      MyApplicationTheme(themeMode = "amoled") {
        WhatsNewGuideDialog(
          installedVersion = "2.2.0",
          installedChannel = "stable",
          changedSteps = changed,
          onShowMe = { shownStepId = it.stepId },
          onExploreUpdates = { explored = true },
          onMaybeLater = { dismissed = true },
        )
      }
    }

    composeRule.onNodeWithText("What's New in This Version").assertIsDisplayed()
    composeRule.onNodeWithText("±2.5 KM Calibration").assertIsDisplayed()
    composeRule.onNodeWithTag("guide_whats_new_show_s_cal").performClick()
    composeRule.onNodeWithTag("guide_whats_new_explore").performClick()
    composeRule.onNodeWithTag("guide_whats_new_later").performClick()

    assertEquals("s_cal", shownStepId)
    assertTrue(explored)
    assertTrue(dismissed)
  }

  @Test
  fun beginnerGuideHubScreenRendersCategoriesProgressAndReplayActions() {
    val catalog = BundledBeginnerGuideCatalog.buildDefaultCatalog()
    val uiState = BeginnerGuideUiState(
      catalog = catalog,
      progress = BeginnerGuideProgressState(
        completedStepIds = setOf(catalog.allSteps.first().stepId),
      ),
    )
    var startedCategory: GuideCategoryId? = null
    var restartedAll = false

    composeRule.setContent {
      MyApplicationTheme(themeMode = "amoled") {
        BeginnerGuideHubScreen(
          uiState = uiState,
          categoryCompletion = { cat ->
            val steps = catalog.modules.filter { it.categoryId == cat }.flatMap { it.steps }
            steps.count { it.stepId in uiState.progress.completedStepIds } to steps.size
          },
          onStartCategory = { cat, _ -> startedCategory = cat },
          onRestartAll = { restartedAll = true },
          onResetProgress = {},
          onToggleAutoHints = {},
          onToggleUpdateIntro = {},
          onCheckUpdates = {},
          onClose = {},
        )
      }
    }

    composeRule.onNodeWithTag("beginner_guide_hub_screen").assertIsDisplayed()
    composeRule.onNodeWithText("Beginner Guide").assertIsDisplayed()
    composeRule.onNodeWithTag("guide_category_getting_started").assertIsDisplayed()
    composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("guide_category_chainage_calibration"))
    composeRule.onNodeWithTag("guide_category_chainage_calibration").performClick()
    composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("guide_restart_all_button"))
    composeRule.onNodeWithTag("guide_restart_all_button").performClick()

    assertEquals(GuideCategoryId.CHAINAGE_CALIBRATION, startedCategory)
    assertTrue(restartedAll)
  }

  @Test
  fun guideSpotlightOverlayNavigatesNextBackAndSkipWithRegisteredAnchor() {
    val registry = GuideAnchorRegistry().apply {
      register("home_chainage_card", Rect(40f, 140f, 680f, 300f))
    }
    val step1 = sampleStep("s1", "home_live_chainage").copy(
      title = "Live Project Chainage",
      targetAnchorId = "home_chainage_card",
    )
    val step2 = sampleStep("s2", "home_gps_badge").copy(
      title = "GPS Accuracy",
      targetAnchorId = "home_gps_badge",
    )

    var nextClicks = 0
    var backClicks = 0
    var skipClicks = 0

    composeRule.setContent {
      MyApplicationTheme(themeMode = "amoled") {
        Box(modifier = Modifier.fillMaxSize()) {
          GuideSpotlightOverlay(
            session = ActiveWalkthroughSession(
              title = "Getting Started",
              moduleId = "mod_home",
              steps = listOf(step1, step2),
              currentIndex = 0,
            ),
            anchorRegistry = registry,
            onNext = { nextClicks++ },
            onBack = { backClicks++ },
            onSkip = { skipClicks++ },
          )
        }
      }
    }

    composeRule.onNodeWithTag("guide_spotlight_overlay").assertIsDisplayed()
    composeRule.onNodeWithTag("guide_step_card").assertIsDisplayed()
    composeRule.onNodeWithText("Live Project Chainage").assertIsDisplayed()
    composeRule.onNodeWithTag("guide_next_button").performClick()
    composeRule.onNodeWithTag("guide_skip_button").performClick()

    assertEquals(1, nextClicks)
    assertEquals(0, backClicks) // Disabled on step 0
    assertEquals(1, skipClicks)
    assertNotNull(registry.getBounds("home_chainage_card"))
  }

  private fun sampleStep(
    stepId: String,
    featureId: String,
    contentVer: Int = 1,
    minVer: String = "1.0",
    channel: GuideChannel = GuideChannel.ALL,
    changeType: GuideChangeType? = null,
  ) = GuideStep(
    stepId = stepId,
    featureId = featureId,
    contentVersion = contentVer,
    title = "Title $stepId",
    description = "Short explanation for $stepId.",
    howToUse = listOf("Open the section", "Use the highlighted control"),
    screenId = GuideScreenId.HOME,
    minAppVersion = minVer,
    channel = channel,
    changeType = changeType,
  )
}
