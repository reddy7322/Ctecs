package com.example.guide

import android.content.Context
import com.example.BuildConfig
import com.example.update.AppUpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Injectable remote fetcher for optional tutorial JSON updates (allows offline & unit testing).
 */
fun interface RemoteGuideFetcher {
  suspend fun fetchJson(): String?
}

/**
 * Version-aware Beginner Guide engine, local progress store, and validated remote JSON synchronizer.
 *
 * Security & Reliability Guarantees:
 * - Zero user accounts or registration required; all progress is stored locally in app-private prefs.
 * - Remote updates are optional, read-only, strictly schema-validated JSON; they can NEVER execute
 *   code or modify app behaviour — only approved descriptions, icon keys, anchor IDs & step order.
 * - Offline-first: uses cached validated remote catalog when offline, falling back to bundled catalog.
 * - Automatically prunes tutorials whose `featureId` is no longer in `activeFeatureIds` or whose
 *   `minAppVersion`/`maxAppVersion`/`channel` does not match the installed CTECS version.
 */
class BeginnerGuideManager(
  context: Context,
  private val installedVersion: String = BuildConfig.VERSION_NAME.ifBlank { "1.0" },
  private val installedBuildCode: Int = BuildConfig.VERSION_CODE,
  private val installedChannel: String = BuildConfig.BUILD_CHANNEL.ifBlank { "stable" },
  private val activeFeatureIds: Set<String> = BundledBeginnerGuideCatalog.ACTIVE_APP_FEATURE_IDS,
  private val remoteFetcher: RemoteGuideFetcher? = null,
) {
  companion object {
    private const val PREFS_NAME = "ctecs_beginner_guide_prefs"
    private const val KEY_COMPLETED_STEPS = "completed_step_ids"
    private const val KEY_SKIPPED_STEPS = "skipped_step_ids"
    private const val KEY_FEATURE_VERSIONS = "completed_feature_versions_json"
    private const val KEY_WELCOME_ACK = "welcome_acknowledged"
    private const val KEY_LAST_APP_VERSION = "last_acknowledged_app_version"
    private const val KEY_LAST_BUILD_CODE = "last_acknowledged_build_code"
    private const val KEY_LAST_GUIDE_VERSION = "last_viewed_guide_version"
    private const val KEY_AUTO_HINTS = "auto_hints_enabled"
    private const val KEY_UPDATE_INTRO = "update_intro_enabled"
    private const val KEY_SEEN_SCREEN_HINTS = "seen_screen_auto_hints"
    private const val KEY_CACHED_REMOTE_JSON = "cached_remote_guide_json"
    private const val MAX_REMOTE_BYTES = 256 * 1024

    const val REMOTE_GUIDE_URL =
      "https://raw.githubusercontent.com/${AppUpdateManager.GITHUB_REPO}/main/beginner_guide.json"

    private val SAFE_ID_REGEX = Regex("^[a-zA-Z0-9_.-]{2,64}$")
    private val APPROVED_ICONS = setOf(
      "home", "folder", "tune", "camera", "assignment", "weather", "build",
      "route", "gps", "map", "flag", "apps", "navigation", "add", "upload",
      "check", "settings", "edit", "compare", "download", "videocam", "layers",
      "branding", "photo", "info", "share", "verified", "schedule", "menu_book", "help",
    )

    /**
     * Compares two semantic-style version strings (e.g. "1.0", "1.2.1", "1.2.1-beta.2").
     * Returns negative if a < b, 0 if equal, positive if a > b.
     */
    fun compareVersions(a: String, b: String): Int {
      fun parse(raw: String): Pair<List<Int>, Int?> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val parts = cleaned.split("-", limit = 2)
        val nums = parts[0].split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val betaNum = if (parts.size > 1) {
          parts[1].filter(Char::isDigit).toIntOrNull() ?: 0
        } else {
          null
        }
        return nums to betaNum
      }

      val (aNums, aBeta) = parse(a)
      val (bNums, bBeta) = parse(b)
      val maxLen = maxOf(aNums.size, bNums.size)
      for (i in 0 until maxLen) {
        val av = aNums.getOrElse(i) { 0 }
        val bv = bNums.getOrElse(i) { 0 }
        if (av != bv) return av.compareTo(bv)
      }
      // Stable (beta == null) is newer than beta of the same base version
      return when {
        aBeta == null && bBeta == null -> 0
        aBeta == null -> 1
        bBeta == null -> -1
        else -> aBeta.compareTo(bBeta)
      }
    }

    fun sanitizePlainText(raw: String, maxLen: Int): String = raw
      .replace(Regex("<[^>]*>"), "")
      .replace(Regex("[\\r\\n\\t]+"), " ")
      .trim()
      .take(maxLen)

    /**
     * Strictly validates remote tutorial JSON. Returns null if schema is invalid or unsafe.
     */
    fun parseAndValidateRemoteCatalogJson(
      rawJson: String,
      source: GuideContentSource,
    ): BeginnerGuideCatalog? {
      if (rawJson.isBlank() || rawJson.length > MAX_REMOTE_BYTES) return null
      return runCatching {
        val root = JSONObject(rawJson)
        val schemaVersion = root.optInt("schema_version", -1)
        if (schemaVersion != 1) return null

        val catalogVersion = sanitizePlainText(root.optString("catalog_version"), 32)
        if (catalogVersion.isBlank()) return null

        val updatedAt = sanitizePlainText(root.optString("updated_at"), 32)
        val modulesArr = root.optJSONArray("modules") ?: return null
        if (modulesArr.length() == 0 || modulesArr.length() > 30) return null

        val parsedModules = mutableListOf<GuideModule>()
        for (i in 0 until modulesArr.length()) {
          val m = modulesArr.optJSONObject(i) ?: continue
          val moduleId = m.optString("module_id").trim()
          if (!SAFE_ID_REGEX.matches(moduleId)) continue

          val category = GuideCategoryId.entries.firstOrNull {
            it.name.equals(m.optString("category_id").trim(), ignoreCase = true)
          } ?: continue

          val screen = GuideScreenId.entries.firstOrNull {
            it.name.equals(m.optString("screen_id").trim(), ignoreCase = true)
          } ?: continue

          val title = sanitizePlainText(m.optString("title"), 60)
          val subtitle = sanitizePlainText(m.optString("subtitle"), 120)
          if (title.isBlank()) continue

          val iconKey = m.optString("icon_key").trim().lowercase(Locale.US)
            .takeIf { it in APPROVED_ICONS } ?: "info"
          val minVer = sanitizePlainText(m.optString("min_app_version", "1.0"), 24).ifBlank { "1.0" }
          val maxVer = sanitizePlainText(m.optString("max_app_version", ""), 24).takeIf { it.isNotBlank() }
          val channel = GuideChannel.fromString(m.optString("channel", "all"))
          val tutVer = m.optInt("tutorial_version", 1).coerceIn(1, 9999)

          val stepsArr = m.optJSONArray("steps") ?: continue
          val parsedSteps = mutableListOf<GuideStep>()
          for (j in 0 until minOf(stepsArr.length(), 25)) {
            val s = stepsArr.optJSONObject(j) ?: continue
            val stepId = s.optString("step_id").trim()
            val featureId = s.optString("feature_id").trim()
            if (!SAFE_ID_REGEX.matches(stepId) || !SAFE_ID_REGEX.matches(featureId)) continue

            val sTitle = sanitizePlainText(s.optString("title"), 60)
            val sDesc = sanitizePlainText(s.optString("description"), 220)
            if (sTitle.isBlank() || sDesc.isBlank()) continue

            val howArr = s.optJSONArray("how_to_use") ?: JSONArray()
            val howList = (0 until minOf(howArr.length(), 4))
              .map { idx -> sanitizePlainText(howArr.optString(idx), 160) }
              .filter { it.isNotBlank() }
            if (howList.isEmpty()) continue

            val sScreen = GuideScreenId.entries.firstOrNull {
              it.name.equals(s.optString("screen_id").trim(), ignoreCase = true)
            } ?: screen

            val rawAnchor = s.optString("target_anchor_id").trim()
            val targetAnchor = rawAnchor.takeIf { it.isNotBlank() && SAFE_ID_REGEX.matches(it) }
            val sIcon = s.optString("icon_key").trim().lowercase(Locale.US)
              .takeIf { it in APPROVED_ICONS } ?: iconKey
            val sMinVer = sanitizePlainText(s.optString("min_app_version", minVer), 24).ifBlank { minVer }
            val sMaxVer = sanitizePlainText(s.optString("max_app_version", maxVer.orEmpty()), 24)
              .takeIf { it.isNotBlank() }
            val sChannel = GuideChannel.fromString(s.optString("channel", channel.name))
            val changeType = GuideChangeType.entries.firstOrNull {
              it.name.equals(s.optString("change_type").trim(), ignoreCase = true)
            }

            parsedSteps += GuideStep(
              stepId = stepId,
              featureId = featureId,
              contentVersion = s.optInt("content_version", 1).coerceIn(1, 9999),
              title = sTitle,
              description = sDesc,
              howToUse = howList,
              screenId = sScreen,
              targetAnchorId = targetAnchor,
              iconKey = sIcon,
              minAppVersion = sMinVer,
              maxAppVersion = sMaxVer,
              channel = sChannel,
              lastUpdatedVersion = sanitizePlainText(s.optString("last_updated_version", catalogVersion), 24),
              allowDirectInteraction = s.optBoolean("allow_direct_interaction", false),
              changeType = changeType,
              isSafePreviewOnly = s.optBoolean("is_safe_preview_only", false),
            )
          }

          if (parsedSteps.isNotEmpty()) {
            parsedModules += GuideModule(
              moduleId = moduleId,
              categoryId = category,
              title = title,
              subtitle = subtitle,
              screenId = screen,
              iconKey = iconKey,
              minAppVersion = minVer,
              maxAppVersion = maxVer,
              channel = channel,
              tutorialVersion = tutVer,
              steps = parsedSteps,
            )
          }
        }

        if (parsedModules.isEmpty()) return null
        BeginnerGuideCatalog(
          catalogVersion = catalogVersion,
          schemaVersion = schemaVersion,
          source = source,
          updatedAt = updatedAt,
          modules = parsedModules,
        )
      }.getOrNull()
    }
  }

  private val prefs by lazy {
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  }

  private val httpClient by lazy {
    com.example.network.SharedHttpClient.newClientBuilder()
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .build()
  }

  /**
   * Merges validated remote modules on top of bundled modules by moduleId so incremental
   * remote updates revise changed modules and add new ones while preserving unchanged tutorials.
   */
  private fun mergeCatalogs(
    bundled: BeginnerGuideCatalog,
    remote: BeginnerGuideCatalog,
  ): BeginnerGuideCatalog {
    val remoteById = remote.modules.associateBy { it.moduleId }
    val merged = bundled.modules.map { base ->
      val override = remoteById[base.moduleId] ?: return@map base
      val remoteStepsById = override.steps.associateBy { it.stepId }
      val mergedSteps = base.steps.map { baseStep -> remoteStepsById[baseStep.stepId] ?: baseStep } +
        override.steps.filter { rStep -> base.steps.none { it.stepId == rStep.stepId } }
      override.copy(steps = mergedSteps)
    }.toMutableList()
    val existingIds = merged.map { it.moduleId }.toSet()
    remote.modules.filter { it.moduleId !in existingIds }.forEach { merged += it }
    return remote.copy(modules = merged)
  }

  /**
   * Loads the best locally available catalog (cached validated remote merged over bundled
   * defaults if compatible, otherwise bundled default) and filters strictly to the installed
   * app version, channel, and live feature registry.
   */
  fun loadActiveCompatibleCatalog(): Pair<BeginnerGuideCatalog, Int> {
    val bundled = BundledBeginnerGuideCatalog.buildDefaultCatalog()
    val cachedRaw = prefs.getString(KEY_CACHED_REMOTE_JSON, null)
    val cached = cachedRaw?.let { parseAndValidateRemoteCatalogJson(it, GuideContentSource.CACHED_REMOTE) }

    val preferred = if (cached != null && compareVersions(cached.catalogVersion, bundled.catalogVersion) >= 0) {
      mergeCatalogs(bundled, cached)
    } else {
      bundled
    }
    return filterForInstalledBuild(preferred)
  }

  /**
   * Attempts an optional HTTPS fetch of remote guide definitions. Validates strictly before
   * caching locally; never fails loudly if offline or unavailable.
   */
  suspend fun syncRemoteCatalogIfAvailable(): Pair<BeginnerGuideCatalog, Boolean> {
    val bundled = BundledBeginnerGuideCatalog.buildDefaultCatalog()
    val raw = try {
      if (remoteFetcher != null) {
        remoteFetcher.fetchJson()
      } else {
        fetchRemoteJsonOverHttps()
      }
    } catch (_: Throwable) {
      null
    }

    if (!raw.isNullOrBlank()) {
      val validated = parseAndValidateRemoteCatalogJson(raw, GuideContentSource.LIVE_REMOTE)
      if (validated != null) {
        val merged = mergeCatalogs(bundled, validated)
        val (filtered, _) = filterForInstalledBuild(merged)
        if (filtered.modules.isNotEmpty()) {
          prefs.edit().putString(KEY_CACHED_REMOTE_JSON, raw).apply()
          return filtered to true
        }
      }
    }
    return loadActiveCompatibleCatalog().first to false
  }

  /**
   * Filters a raw catalog to include ONLY modules & steps compatible with the installed
   * version, Stable/Beta channel, and actual active features in this build.
   */
  fun filterForInstalledBuild(catalog: BeginnerGuideCatalog): Pair<BeginnerGuideCatalog, Int> {
    var prunedCount = 0
    val filteredModules = catalog.modules.mapNotNull { module ->
      if (!isCompatible(module.minAppVersion, module.maxAppVersion, module.channel)) {
        prunedCount += module.steps.size
        return@mapNotNull null
      }
      val validSteps = module.steps.filter { step ->
        val ok = step.featureId in activeFeatureIds &&
          isCompatible(step.minAppVersion, step.maxAppVersion, step.channel)
        if (!ok) prunedCount += 1
        ok
      }
      if (validSteps.isEmpty()) null else module.copy(steps = validSteps)
    }
    return catalog.copy(modules = filteredModules) to prunedCount
  }

  private fun isCompatible(
    minAppVersion: String,
    maxAppVersion: String?,
    channel: GuideChannel,
  ): Boolean {
    if (!channel.matches(installedChannel)) return false
    if (compareVersions(installedVersion, minAppVersion) < 0) return false
    if (!maxAppVersion.isNullOrBlank() && compareVersions(installedVersion, maxAppVersion) > 0) return false
    return true
  }

  // --------------------------------------------------------------------------
  // Version Delta Detection (First Install vs Real App Update)
  // --------------------------------------------------------------------------
  fun evaluateVersionDelta(catalog: BeginnerGuideCatalog, prunedCount: Int): VersionDeltaReport {
    val progress = loadProgress()
    val prevVersion = progress.lastAcknowledgedAppVersion
    val prevBuild = progress.lastAcknowledgedBuildCode

    val isFirstInstall = !progress.welcomeAcknowledged && prevVersion.isBlank() && prevBuild == 0
    val isAppUpdated = !isFirstInstall && (
      (prevVersion.isNotBlank() && compareVersions(installedVersion, prevVersion) > 0) ||
        (prevBuild > 0 && installedBuildCode > prevBuild) ||
        (progress.lastViewedGuideVersion.isNotBlank() &&
          compareVersions(catalog.catalogVersion, progress.lastViewedGuideVersion) > 0)
      )

    // Highlight ONLY steps that represent genuinely new or upgraded feature tutorials
    val newOrModifiedSteps = if (isAppUpdated && progress.updateIntroEnabled) {
      catalog.allSteps.filter { step ->
        val seenVer = progress.completedFeatureVersions[step.featureId] ?: 0
        val hasChangeMarker = step.changeType != null
        (seenVer in 1 until step.contentVersion) || (seenVer == 0 && hasChangeMarker)
      }
    } else {
      emptyList()
    }

    return VersionDeltaReport(
      installedVersion = installedVersion,
      installedBuildCode = installedBuildCode,
      installedChannel = installedChannel,
      previousAppVersion = prevVersion,
      isFirstInstall = isFirstInstall,
      isAppUpdated = isAppUpdated,
      newOrModifiedSteps = newOrModifiedSteps,
      prunedOutdatedFeatureCount = prunedCount,
    )
  }

  // --------------------------------------------------------------------------
  // Local Progress Persistence (Zero Account Required)
  // --------------------------------------------------------------------------
  fun loadProgress(): BeginnerGuideProgressState {
    val completed = prefs.getStringSet(KEY_COMPLETED_STEPS, emptySet())?.toSet().orEmpty()
    val skipped = prefs.getStringSet(KEY_SKIPPED_STEPS, emptySet())?.toSet().orEmpty()
    val seenHints = prefs.getStringSet(KEY_SEEN_SCREEN_HINTS, emptySet())?.toSet().orEmpty()
    val featureVersions = parseFeatureVersions(prefs.getString(KEY_FEATURE_VERSIONS, null))
    return BeginnerGuideProgressState(
      completedStepIds = completed,
      skippedStepIds = skipped,
      completedFeatureVersions = featureVersions,
      welcomeAcknowledged = prefs.getBoolean(KEY_WELCOME_ACK, false),
      lastAcknowledgedAppVersion = prefs.getString(KEY_LAST_APP_VERSION, "").orEmpty(),
      lastAcknowledgedBuildCode = prefs.getInt(KEY_LAST_BUILD_CODE, 0),
      lastViewedGuideVersion = prefs.getString(KEY_LAST_GUIDE_VERSION, "").orEmpty(),
      autoHintsEnabled = prefs.getBoolean(KEY_AUTO_HINTS, true),
      updateIntroEnabled = prefs.getBoolean(KEY_UPDATE_INTRO, true),
      seenScreenAutoHints = seenHints,
    )
  }

  fun markStepCompleted(step: GuideStep): BeginnerGuideProgressState {
    val cur = loadProgress()
    val nextCompleted = cur.completedStepIds + step.stepId
    val nextSkipped = cur.skippedStepIds - step.stepId
    val nextVersions = cur.completedFeatureVersions.toMutableMap().apply {
      put(step.featureId, maxOf(this[step.featureId] ?: 0, step.contentVersion))
    }
    saveProgress(
      cur.copy(
        completedStepIds = nextCompleted,
        skippedStepIds = nextSkipped,
        completedFeatureVersions = nextVersions,
      )
    )
    return loadProgress()
  }

  fun markStepSkipped(step: GuideStep): BeginnerGuideProgressState {
    val cur = loadProgress()
    val nextSkipped = cur.skippedStepIds + step.stepId
    val nextVersions = cur.completedFeatureVersions.toMutableMap().apply {
      put(step.featureId, maxOf(this[step.featureId] ?: 0, step.contentVersion))
    }
    saveProgress(
      cur.copy(
        skippedStepIds = nextSkipped,
        completedFeatureVersions = nextVersions,
      )
    )
    return loadProgress()
  }

  fun acknowledgeWelcome(catalog: BeginnerGuideCatalog): BeginnerGuideProgressState {
    val cur = loadProgress()
    // Baseline current feature versions so an immediate next launch does not re-trigger What's New
    val baselineVersions = cur.completedFeatureVersions.toMutableMap()
    catalog.allSteps.forEach { step ->
      baselineVersions.putIfAbsent(step.featureId, step.contentVersion)
    }
    saveProgress(
      cur.copy(
        welcomeAcknowledged = true,
        lastAcknowledgedAppVersion = installedVersion,
        lastAcknowledgedBuildCode = installedBuildCode,
        lastViewedGuideVersion = catalog.catalogVersion,
        completedFeatureVersions = baselineVersions,
      )
    )
    return loadProgress()
  }

  fun acknowledgeUpdateIntro(catalog: BeginnerGuideCatalog, steps: List<GuideStep>): BeginnerGuideProgressState {
    val cur = loadProgress()
    val nextVersions = cur.completedFeatureVersions.toMutableMap()
    steps.forEach { s ->
      nextVersions[s.featureId] = maxOf(nextVersions[s.featureId] ?: 0, s.contentVersion)
    }
    saveProgress(
      cur.copy(
        welcomeAcknowledged = true,
        lastAcknowledgedAppVersion = installedVersion,
        lastAcknowledgedBuildCode = installedBuildCode,
        lastViewedGuideVersion = catalog.catalogVersion,
        completedFeatureVersions = nextVersions,
      )
    )
    return loadProgress()
  }

  fun markScreenAutoHintSeen(screenId: GuideScreenId): BeginnerGuideProgressState {
    val cur = loadProgress()
    saveProgress(cur.copy(seenScreenAutoHints = cur.seenScreenAutoHints + screenId.name))
    return loadProgress()
  }

  fun setAutoHintsEnabled(enabled: Boolean): BeginnerGuideProgressState {
    val cur = loadProgress()
    saveProgress(cur.copy(autoHintsEnabled = enabled))
    return loadProgress()
  }

  fun setUpdateIntroEnabled(enabled: Boolean): BeginnerGuideProgressState {
    val cur = loadProgress()
    saveProgress(cur.copy(updateIntroEnabled = enabled))
    return loadProgress()
  }

  fun clearModuleProgress(module: GuideModule): BeginnerGuideProgressState {
    val cur = loadProgress()
    val stepIds = module.steps.map { it.stepId }.toSet()
    saveProgress(
      cur.copy(
        completedStepIds = cur.completedStepIds - stepIds,
        skippedStepIds = cur.skippedStepIds - stepIds,
      )
    )
    return loadProgress()
  }

  fun resetAllProgress(): BeginnerGuideProgressState {
    val cur = loadProgress()
    saveProgress(
      BeginnerGuideProgressState(
        welcomeAcknowledged = true,
        lastAcknowledgedAppVersion = installedVersion,
        lastAcknowledgedBuildCode = installedBuildCode,
        lastViewedGuideVersion = cur.lastViewedGuideVersion,
        autoHintsEnabled = cur.autoHintsEnabled,
        updateIntroEnabled = cur.updateIntroEnabled,
      )
    )
    return loadProgress()
  }

  private fun saveProgress(state: BeginnerGuideProgressState) {
    val verJson = JSONObject().apply {
      state.completedFeatureVersions.forEach { (k, v) -> put(k, v) }
    }.toString()
    prefs.edit()
      .putStringSet(KEY_COMPLETED_STEPS, state.completedStepIds)
      .putStringSet(KEY_SKIPPED_STEPS, state.skippedStepIds)
      .putString(KEY_FEATURE_VERSIONS, verJson)
      .putBoolean(KEY_WELCOME_ACK, state.welcomeAcknowledged)
      .putString(KEY_LAST_APP_VERSION, state.lastAcknowledgedAppVersion)
      .putInt(KEY_LAST_BUILD_CODE, state.lastAcknowledgedBuildCode)
      .putString(KEY_LAST_GUIDE_VERSION, state.lastViewedGuideVersion)
      .putBoolean(KEY_AUTO_HINTS, state.autoHintsEnabled)
      .putBoolean(KEY_UPDATE_INTRO, state.updateIntroEnabled)
      .putStringSet(KEY_SEEN_SCREEN_HINTS, state.seenScreenAutoHints)
      .apply()
  }

  private fun parseFeatureVersions(raw: String?): Map<String, Int> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
      val obj = JSONObject(raw)
      val out = mutableMapOf<String, Int>()
      val keys = obj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        out[k] = obj.optInt(k, 0)
      }
      out
    }.getOrDefault(emptyMap())
  }

  private suspend fun fetchRemoteJsonOverHttps(): String? = withContext(Dispatchers.IO) {
    if (!REMOTE_GUIDE_URL.startsWith("https://")) return@withContext null
    runCatching {
      val request = Request.Builder()
        .url(REMOTE_GUIDE_URL)
        .addHeader("Accept", "application/json")
        .get()
        .build()
      httpClient.newCall(request).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val body = resp.body?.string().orEmpty()
        body.takeIf { it.isNotBlank() && it.length <= MAX_REMOTE_BYTES }
      }
    }.getOrNull()
  }
}
