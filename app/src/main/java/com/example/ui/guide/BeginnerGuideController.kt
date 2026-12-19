package com.example.ui.guide

import com.example.guide.ActiveWalkthroughSession
import com.example.guide.BeginnerGuideCatalog
import com.example.guide.BeginnerGuideManager
import com.example.guide.BeginnerGuideProgressState
import com.example.guide.GuideCategoryId
import com.example.guide.GuideModule
import com.example.guide.GuideScreenId
import com.example.guide.GuideStep
import com.example.guide.VersionDeltaReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BeginnerGuideUiState(
  val catalog: BeginnerGuideCatalog,
  val progress: BeginnerGuideProgressState,
  val deltaReport: VersionDeltaReport? = null,
  val showWelcomePrompt: Boolean = false,
  val showWhatsNewPrompt: Boolean = false,
  val showGuideHub: Boolean = false,
  val contextualHelpScreen: GuideScreenId? = null,
  val activeWalkthrough: ActiveWalkthroughSession? = null,
  val completedTourBannerTitle: String? = null,
  val isSyncingRemote: Boolean = false,
  val syncStatusMessage: String? = null,
  val pendingNavigationScreen: GuideScreenId? = null,
) {
  val totalStepCount: Int
    get() = catalog.allSteps.size

  val completedStepCount: Int
    get() = catalog.allSteps.count { it.stepId in progress.completedStepIds }

  val overallCompletionFraction: Float
    get() = if (totalStepCount == 0) 0f else completedStepCount.toFloat() / totalStepCount.toFloat()
}

/**
 * Central state controller for CTECS Dynamic Beginner Guide, Contextual Help,
 * First-Launch Welcome, and Version-Aware "What's New" walkthroughs.
 */
class BeginnerGuideController(
  private val manager: BeginnerGuideManager,
  private val scope: CoroutineScope,
) {
  private val initialCatalogPair = manager.loadActiveCompatibleCatalog()

  private val _uiState = MutableStateFlow(
    BeginnerGuideUiState(
      catalog = initialCatalogPair.first,
      progress = manager.loadProgress(),
    )
  )
  val uiState: StateFlow<BeginnerGuideUiState> = _uiState.asStateFlow()

  private var startupEvaluated = false

  fun evaluateOnStartup() {
    if (startupEvaluated) return
    startupEvaluated = true
    val (catalog, prunedCount) = manager.loadActiveCompatibleCatalog()
    val delta = manager.evaluateVersionDelta(catalog, prunedCount)
    _uiState.update {
      it.copy(
        catalog = catalog,
        progress = manager.loadProgress(),
        deltaReport = delta,
        showWelcomePrompt = delta.shouldShowWelcome,
        showWhatsNewPrompt = delta.shouldShowWhatsNew,
      )
    }

    // Background optional check for newer validated remote guide definitions
    scope.launch(Dispatchers.IO) {
      val (syncedCatalog, updated) = manager.syncRemoteCatalogIfAvailable()
      if (updated) {
        val refreshedDelta = manager.evaluateVersionDelta(syncedCatalog, 0)
        _uiState.update { state ->
          state.copy(
            catalog = syncedCatalog,
            deltaReport = refreshedDelta,
            showWhatsNewPrompt = state.showWhatsNewPrompt ||
              (!state.showWelcomePrompt && refreshedDelta.shouldShowWhatsNew),
          )
        }
      }
    }
  }

  fun checkForRemoteGuideUpdates() {
    if (_uiState.value.isSyncingRemote) return
    scope.launch {
      _uiState.update { it.copy(isSyncingRemote = true, syncStatusMessage = null) }
      val (syncedCatalog, updated) = manager.syncRemoteCatalogIfAvailable()
      _uiState.update {
        it.copy(
          catalog = syncedCatalog,
          isSyncingRemote = false,
          syncStatusMessage = if (updated) {
            "Guide updated to v${syncedCatalog.catalogVersion}"
          } else {
            "Using latest offline guide (v${syncedCatalog.catalogVersion})"
          },
        )
      }
    }
  }

  // --------------------------------------------------------------------------
  // First-Launch Welcome & What's New Actions
  // --------------------------------------------------------------------------
  fun startGuideFromWelcome() {
    val state = _uiState.value
    val nextProgress = manager.acknowledgeWelcome(state.catalog)
    _uiState.update {
      it.copy(
        progress = nextProgress,
        showWelcomePrompt = false,
        showGuideHub = false,
      )
    }
    startCategoryWalkthrough(GuideCategoryId.GETTING_STARTED)
  }

  fun skipWelcome() {
    val state = _uiState.value
    val nextProgress = manager.acknowledgeWelcome(state.catalog)
    _uiState.update {
      it.copy(
        progress = nextProgress,
        showWelcomePrompt = false,
      )
    }
  }

  fun exploreWhatsNew() {
    val state = _uiState.value
    val steps = state.deltaReport?.newOrModifiedSteps.orEmpty()
    val nextProgress = manager.acknowledgeUpdateIntro(state.catalog, steps)
    _uiState.update {
      it.copy(
        progress = nextProgress,
        showWhatsNewPrompt = false,
      )
    }
    if (steps.isNotEmpty()) {
      launchWalkthrough(
        title = "What's New in v${state.deltaReport?.installedVersion.orEmpty()}",
        moduleId = null,
        steps = steps,
        isWhatsNew = true,
      )
    }
  }

  fun showSingleWhatsNewFeature(step: GuideStep) {
    val state = _uiState.value
    val allNew = state.deltaReport?.newOrModifiedSteps.orEmpty()
    val nextProgress = manager.acknowledgeUpdateIntro(state.catalog, allNew)
    _uiState.update {
      it.copy(
        progress = nextProgress,
        showWhatsNewPrompt = false,
      )
    }
    launchWalkthrough(
      title = step.title,
      moduleId = null,
      steps = listOf(step),
      isWhatsNew = true,
    )
  }

  fun dismissWhatsNewLater() {
    val state = _uiState.value
    val steps = state.deltaReport?.newOrModifiedSteps.orEmpty()
    val nextProgress = manager.acknowledgeUpdateIntro(state.catalog, steps)
    _uiState.update {
      it.copy(
        progress = nextProgress,
        showWhatsNewPrompt = false,
      )
    }
  }

  // --------------------------------------------------------------------------
  // Beginner Guide Hub & Contextual Help
  // --------------------------------------------------------------------------
  fun openGuideHub() {
    _uiState.update {
      it.copy(
        showGuideHub = true,
        contextualHelpScreen = null,
        showWelcomePrompt = false,
        showWhatsNewPrompt = false,
        syncStatusMessage = null,
      )
    }
  }

  fun closeGuideHub() {
    _uiState.update { it.copy(showGuideHub = false) }
  }

  fun openContextualHelp(screenId: GuideScreenId) {
    _uiState.update {
      it.copy(
        contextualHelpScreen = screenId,
        showWelcomePrompt = false,
      )
    }
  }

  fun closeContextualHelp() {
    _uiState.update { it.copy(contextualHelpScreen = null) }
  }

  /**
   * Optional gentle first-visit trigger when automatic beginner hints are enabled.
   * Never triggers while another prompt/walkthrough is open, never duplicates per screen,
   * and never runs on Camera so capture/recording is never interrupted.
   */
  fun onScreenVisited(screenId: GuideScreenId) {
    if (screenId == GuideScreenId.CAMERA) return
    val state = _uiState.value
    if (!state.progress.autoHintsEnabled) return
    if (!state.progress.welcomeAcknowledged) return
    if (state.showWelcomePrompt || state.showWhatsNewPrompt || state.showGuideHub || state.activeWalkthrough != null) return
    if (screenId.name in state.progress.seenScreenAutoHints) return

    val unseenSteps = stepsForScreen(screenId).filter {
      it.stepId !in state.progress.completedStepIds && it.stepId !in state.progress.skippedStepIds
    }
    if (unseenSteps.isEmpty()) return

    val nextProgress = manager.markScreenAutoHintSeen(screenId)
    _uiState.update { it.copy(progress = nextProgress) }
  }

  // --------------------------------------------------------------------------
  // Walkthrough Playback
  // --------------------------------------------------------------------------
  fun startCategoryWalkthrough(categoryId: GuideCategoryId, replay: Boolean = false) {
    val modules = _uiState.value.catalog.modules.filter { it.categoryId == categoryId }
    if (modules.isEmpty()) return
    if (replay) {
      modules.forEach { manager.clearModuleProgress(it) }
    }
    val steps = modules.flatMap { it.steps }
    _uiState.update {
      it.copy(
        progress = manager.loadProgress(),
        showGuideHub = false,
        contextualHelpScreen = null,
      )
    }
    launchWalkthrough(
      title = categoryId.title,
      moduleId = modules.first().moduleId,
      steps = steps,
    )
  }

  fun startModuleWalkthrough(module: GuideModule, replay: Boolean = false) {
    if (replay) {
      manager.clearModuleProgress(module)
    }
    _uiState.update {
      it.copy(
        progress = manager.loadProgress(),
        showGuideHub = false,
        contextualHelpScreen = null,
      )
    }
    launchWalkthrough(
      title = module.title,
      moduleId = module.moduleId,
      steps = module.steps,
    )
  }

  fun startScreenWalkthrough(screenId: GuideScreenId) {
    val steps = stepsForScreen(screenId)
    if (steps.isEmpty()) return
    _uiState.update {
      it.copy(
        showGuideHub = false,
        contextualHelpScreen = null,
      )
    }
    launchWalkthrough(
      title = "${screenId.label} Guide",
      moduleId = null,
      steps = steps,
    )
  }

  fun restartAllTutorials() {
    val nextProgress = manager.resetAllProgress()
    val allSteps = _uiState.value.catalog.allSteps
    _uiState.update {
      it.copy(
        progress = nextProgress,
        showGuideHub = false,
        contextualHelpScreen = null,
      )
    }
    if (allSteps.isNotEmpty()) {
      launchWalkthrough(
        title = "Complete CTECS Guide",
        moduleId = null,
        steps = allSteps,
      )
    }
  }

  fun resetTutorialProgress() {
    val nextProgress = manager.resetAllProgress()
    _uiState.update {
      it.copy(
        progress = nextProgress,
        activeWalkthrough = null,
        completedTourBannerTitle = null,
        syncStatusMessage = "Tutorial progress reset.",
      )
    }
  }

  fun nextWalkthroughStep() {
    val session = _uiState.value.activeWalkthrough ?: return
    val current = session.currentStep ?: return
    val nextProgress = manager.markStepCompleted(current)

    if (session.hasNext) {
      val nextIdx = session.currentIndex + 1
      val nextStep = session.steps[nextIdx]
      _uiState.update {
        it.copy(
          progress = nextProgress,
          activeWalkthrough = session.copy(currentIndex = nextIdx),
          pendingNavigationScreen = nextStep.screenId,
        )
      }
    } else {
      _uiState.update {
        it.copy(
          progress = nextProgress,
          activeWalkthrough = null,
          completedTourBannerTitle = session.title,
        )
      }
    }
  }

  fun previousWalkthroughStep() {
    val session = _uiState.value.activeWalkthrough ?: return
    if (!session.hasPrevious) return
    val prevIdx = session.currentIndex - 1
    val prevStep = session.steps[prevIdx]
    _uiState.update {
      it.copy(
        activeWalkthrough = session.copy(currentIndex = prevIdx),
        pendingNavigationScreen = prevStep.screenId,
      )
    }
  }

  fun skipActiveWalkthrough() {
    val session = _uiState.value.activeWalkthrough ?: return
    session.currentStep?.let { manager.markStepSkipped(it) }
    _uiState.update {
      it.copy(
        progress = manager.loadProgress(),
        activeWalkthrough = null,
      )
    }
  }

  fun consumePendingNavigation() {
    _uiState.update { it.copy(pendingNavigationScreen = null) }
  }

  fun dismissCompletedBanner() {
    _uiState.update { it.copy(completedTourBannerTitle = null) }
  }

  fun setAutoHintsEnabled(enabled: Boolean) {
    _uiState.update { it.copy(progress = manager.setAutoHintsEnabled(enabled)) }
  }

  fun setUpdateIntroEnabled(enabled: Boolean) {
    _uiState.update { it.copy(progress = manager.setUpdateIntroEnabled(enabled)) }
  }

  fun stepsForScreen(screenId: GuideScreenId): List<GuideStep> =
    _uiState.value.catalog.allSteps.filter { it.screenId == screenId }

  fun categoryCompletion(categoryId: GuideCategoryId): Pair<Int, Int> {
    val steps = _uiState.value.catalog.modules
      .filter { it.categoryId == categoryId }
      .flatMap { it.steps }
    val done = steps.count { it.stepId in _uiState.value.progress.completedStepIds }
    return done to steps.size
  }

  private fun launchWalkthrough(
    title: String,
    moduleId: String?,
    steps: List<GuideStep>,
    isWhatsNew: Boolean = false,
  ) {
    if (steps.isEmpty()) return
    _uiState.update {
      it.copy(
        activeWalkthrough = ActiveWalkthroughSession(
          title = title,
          moduleId = moduleId,
          steps = steps,
          currentIndex = 0,
          isWhatsNewTour = isWhatsNew,
        ),
        completedTourBannerTitle = null,
        pendingNavigationScreen = steps.first().screenId,
      )
    }
  }
}
