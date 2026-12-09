package com.example.guide

/**
 * The 7 compact categories displayed on the Beginner Guide overview screen.
 */
enum class GuideCategoryId(
  val title: String,
  val subtitle: String,
  val iconKey: String,
) {
  GETTING_STARTED(
    title = "Getting Started",
    subtitle = "Home dashboard, live chainage, GPS & main navigation",
    iconKey = "home",
  ),
  PROJECTS_KMZ(
    title = "Projects & KMZ/KML",
    subtitle = "Create projects, import alignments & manage settings",
    iconKey = "folder",
  ),
  CHAINAGE_CALIBRATION(
    title = "Chainage Calibration",
    subtitle = "±2.5 KM verified calibration, live line map & export",
    iconKey = "tune",
  ),
  CAMERA_GALLERY(
    title = "Camera & Gallery",
    subtitle = "Geo-tagged photos, video watermarks & media organisation",
    iconKey = "camera",
  ),
  SURVEY_DPR(
    title = "Survey & DPR",
    subtitle = "GPS route surveys, daily progress reports & site notes",
    iconKey = "assignment",
  ),
  WEATHER_QUALITY(
    title = "Weather & Quality",
    subtitle = "Rain forecast, mini map & MoRTH site work cautions",
    iconKey = "weather",
  ),
  TOOLS_SETTINGS(
    title = "Tools & Settings",
    subtitle = "26 highway calculators, MoRTH standards & app preferences",
    iconKey = "build",
  ),
}

/**
 * Maps tutorial modules and steps to actual CTECS screens.
 */
enum class GuideScreenId(val label: String) {
  HOME("Home"),
  PROJECTS("Projects"),
  CALIBRATION("Calibration"),
  CAMERA("Camera"),
  PHOTOS("Gallery"),
  SURVEY("Survey"),
  NOTES("DPR & Notes"),
  WEATHER("Weather"),
  TOOLS("Highway Tools"),
  SETTINGS("Settings"),
}

enum class GuideChannel {
  ALL,
  STABLE,
  BETA;

  fun matches(installedChannel: String): Boolean = when (this) {
    ALL -> true
    STABLE -> !installedChannel.equals("beta", ignoreCase = true)
    BETA -> installedChannel.equals("beta", ignoreCase = true)
  }

  companion object {
    fun fromString(raw: String?): GuideChannel = when (raw?.trim()?.lowercase()) {
      "stable" -> STABLE
      "beta" -> BETA
      else -> ALL
    }
  }
}

enum class GuideChangeType(val badgeLabel: String) {
  ADDED("New"),
  MODIFIED("Updated"),
  NAVIGATION("Changed"),
}

enum class GuideContentSource(val displayLabel: String) {
  BUNDLED("Built-in Offline"),
  CACHED_REMOTE("Cached Update"),
  LIVE_REMOTE("Synced Update"),
}

/**
 * Single beginner-friendly interactive tutorial step.
 */
data class GuideStep(
  val stepId: String,
  val featureId: String,
  val contentVersion: Int,
  val title: String,
  val description: String,
  val howToUse: List<String>,
  val screenId: GuideScreenId,
  val targetAnchorId: String? = null,
  val iconKey: String = "info",
  val minAppVersion: String = "1.0",
  val maxAppVersion: String? = null,
  val channel: GuideChannel = GuideChannel.ALL,
  val lastUpdatedVersion: String = "1.0",
  val allowDirectInteraction: Boolean = false,
  val changeType: GuideChangeType? = null,
  val isSafePreviewOnly: Boolean = false,
)

/**
 * Grouped tutorial module mapped to one of the 7 Beginner Guide categories.
 */
data class GuideModule(
  val moduleId: String,
  val categoryId: GuideCategoryId,
  val title: String,
  val subtitle: String,
  val screenId: GuideScreenId,
  val iconKey: String,
  val minAppVersion: String = "1.0",
  val maxAppVersion: String? = null,
  val channel: GuideChannel = GuideChannel.ALL,
  val tutorialVersion: Int = 1,
  val steps: List<GuideStep>,
)

/**
 * Versioned Beginner Guide catalog (bundled default or validated remote JSON).
 */
data class BeginnerGuideCatalog(
  val catalogVersion: String,
  val schemaVersion: Int = 1,
  val source: GuideContentSource = GuideContentSource.BUNDLED,
  val updatedAt: String = "",
  val modules: List<GuideModule>,
) {
  val allSteps: List<GuideStep>
    get() = modules.flatMap { it.steps }
}

/**
 * Local-only progress & preferences persisted across normal app updates.
 */
data class BeginnerGuideProgressState(
  val completedStepIds: Set<String> = emptySet(),
  val skippedStepIds: Set<String> = emptySet(),
  val completedFeatureVersions: Map<String, Int> = emptyMap(),
  val welcomeAcknowledged: Boolean = false,
  val lastAcknowledgedAppVersion: String = "",
  val lastAcknowledgedBuildCode: Int = 0,
  val lastViewedGuideVersion: String = "",
  val autoHintsEnabled: Boolean = true,
  val updateIntroEnabled: Boolean = true,
  val seenScreenAutoHints: Set<String> = emptySet(),
)

/**
 * Result of comparing installed app version, feature availability, and user progress
 * against the active compatible Beginner Guide catalog.
 */
data class VersionDeltaReport(
  val installedVersion: String,
  val installedBuildCode: Int,
  val installedChannel: String,
  val previousAppVersion: String,
  val isFirstInstall: Boolean,
  val isAppUpdated: Boolean,
  val newOrModifiedSteps: List<GuideStep>,
  val prunedOutdatedFeatureCount: Int,
) {
  val shouldShowWelcome: Boolean
    get() = isFirstInstall

  val shouldShowWhatsNew: Boolean
    get() = isAppUpdated && newOrModifiedSteps.isNotEmpty()
}

/**
 * Active interactive walkthrough session state.
 */
data class ActiveWalkthroughSession(
  val title: String,
  val moduleId: String?,
  val steps: List<GuideStep>,
  val currentIndex: Int = 0,
  val isWhatsNewTour: Boolean = false,
) {
  val currentStep: GuideStep?
    get() = steps.getOrNull(currentIndex)

  val totalSteps: Int
    get() = steps.size

  val hasPrevious: Boolean
    get() = currentIndex > 0

  val hasNext: Boolean
    get() = currentIndex < steps.lastIndex
}
