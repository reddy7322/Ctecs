package com.example.update

enum class ChangelogSourceStatus(val label: String) {
    LIVE("Live Changelog"),
    CACHED("Cached Changelog"),
    DEFAULT("Default Changelog")
}

data class ChangelogCategoryGroup(
    val category: String,
    val items: List<String>
)

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val publishedAt: String,
    val apkDownloadUrl: String?,
    val apkSize: Long = 0L,
    val htmlUrl: String,
    val isUpdateAvailable: Boolean,
    val channel: String = "stable",
    val isBeta: Boolean = false,
    val changelogCategories: List<ChangelogCategoryGroup> = emptyList(),
    val changelogSourceStatus: ChangelogSourceStatus = ChangelogSourceStatus.LIVE,
    val apkFileName: String = "",
    val remoteVersionCode: Int? = null,
    val isPrerelease: Boolean = isBeta,
    val hasValidApk: Boolean = !apkDownloadUrl.isNullOrBlank(),
    val compatibilityError: String? = null,
    val expectedSha256: String? = null,
    val sha256AssetUrl: String? = null
)

enum class UpdateStateKind {
    IDLE,
    CHECKING,
    UPDATE_AVAILABLE,
    UP_TO_DATE,
    DOWNLOADING,
    DOWNLOAD_COMPLETED,
    INSTALLATION_PENDING,
    NETWORK_ERROR,
    RATE_LIMITED,
    APK_UNAVAILABLE,
    INCOMPATIBLE_UPDATE
}

data class UpdateCheckDiagnostics(
    val selectedChannel: String = "stable",
    val installedVersionName: String = "",
    val installedVersionCode: Int = 0,
    val httpStatusCode: Int? = null,
    val pagesFetched: Int = 0,
    val totalReleasesFetched: Int = 0,
    val draftReleasesSkipped: Int = 0,
    val betaReleaseCount: Int = 0,
    val stableReleaseCount: Int = 0,
    val selectedTag: String? = null,
    val versionComparisonSummary: String = "",
    val apkAssetSelectionSummary: String = "",
    val cacheStatus: String = "miss",
    val errorSummary: String? = null,
    val skippedIncompatibleCount: Int = 0
)

data class ApkAssetCandidate(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val state: String = "uploaded",
    val contentType: String = "",
    val score: Int = 0,
    val digestSha256: String? = null
)

data class ApkValidationResult(
    val isCompatible: Boolean,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val signatureVerified: Boolean = false,
    val errorReason: String? = null,
    val isDowngradeOrSameVersion: Boolean = false,
    val sha256Verified: Boolean? = null,
    val actualSha256: String? = null
)

sealed class UpdateCheckOutcome {
    abstract val diagnostics: UpdateCheckDiagnostics

    data class UpdateAvailable(
        val release: AppReleaseInfo,
        override val diagnostics: UpdateCheckDiagnostics,
        val fromCache: Boolean = false
    ) : UpdateCheckOutcome()

    data class UpToDate(
        val latestCheckedRelease: AppReleaseInfo?,
        override val diagnostics: UpdateCheckDiagnostics,
        val fromCache: Boolean = false
    ) : UpdateCheckOutcome()

    data class ApkUnavailable(
        val release: AppReleaseInfo,
        val message: String,
        override val diagnostics: UpdateCheckDiagnostics
    ) : UpdateCheckOutcome()

    data class IncompatibleUpdate(
        val release: AppReleaseInfo,
        val reason: String,
        override val diagnostics: UpdateCheckDiagnostics
    ) : UpdateCheckOutcome()

    data class RateLimited(
        val message: String,
        val retryAfterMs: Long? = null,
        val resetAtMs: Long? = null,
        val lastKnownValidRelease: AppReleaseInfo? = null,
        override val diagnostics: UpdateCheckDiagnostics
    ) : UpdateCheckOutcome()

    data class NetworkError(
        val message: String,
        val httpCode: Int? = null,
        val lastKnownValidRelease: AppReleaseInfo? = null,
        override val diagnostics: UpdateCheckDiagnostics
    ) : UpdateCheckOutcome()
}

data class UpdateUiState(
    val status: UpdateStateKind = UpdateStateKind.IDLE,
    val selectedChannel: AppReleaseChannel = AppReleaseChannel.current(),
    val installedVersionName: String = "",
    val installedVersionCode: Int = 0,
    val availableRelease: AppReleaseInfo? = null,
    val lastKnownValidRelease: AppReleaseInfo? = null,
    val statusMessage: String = "",
    val detailMessage: String = "",
    val downloadProgress: Float = 0f,
    val downloadedApkPath: String? = null,
    val lastCheckedAtMs: Long? = null,
    val lastCheckSucceeded: Boolean = false,
    val rateLimitResetAtMs: Long? = null,
    val canRetry: Boolean = false,
    val isFromCache: Boolean = false,
    val diagnostics: UpdateCheckDiagnostics? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadSpeedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val isDownloadPaused: Boolean = false,
    val apkFileName: String = "",
    val signatureVerified: Boolean = false,
    val sha256Verified: Boolean? = null
)

enum class ReleaseChangeCategory(val key: String, val label: String) {
    NEW_FEATURES("FEATURE", "New Features"),
    IMPROVEMENTS("IMPROVEMENT", "Improvements"),
    BUG_FIXES("FIX", "Bug Fixes")
}

data class WhatsNewFeature(
    val title: String,
    val description: String,
    val category: String = ReleaseChangeCategory.NEW_FEATURES.key // FEATURE, IMPROVEMENT, FIX
)

data class StructuredReleaseNotes(
    val newFeatures: List<WhatsNewFeature> = emptyList(),
    val improvements: List<WhatsNewFeature> = emptyList(),
    val bugFixes: List<WhatsNewFeature> = emptyList()
) {
    val allItems: List<WhatsNewFeature>
        get() = newFeatures + improvements + bugFixes

    val isEmpty: Boolean
        get() = newFeatures.isEmpty() && improvements.isEmpty() && bugFixes.isEmpty()
}

data class StableReleaseNoteEntry(
    val versionName: String,
    val tagName: String,
    val releaseName: String,
    val publishedAt: String,
    val formattedDate: String,
    val rawNotes: String,
    val newFeatures: List<WhatsNewFeature> = emptyList(),
    val improvements: List<WhatsNewFeature> = emptyList(),
    val bugFixes: List<WhatsNewFeature> = emptyList(),
    val htmlUrl: String = "",
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val releaseType: String = "stable",
    val categories: List<ChangelogCategoryGroup> = emptyList(),
    val sourceStatus: ChangelogSourceStatus = ChangelogSourceStatus.LIVE,
    val buildNumber: String = "",
    val previousVersion: String = "",
    val previousBuild: String = ""
) {
    val isBeta: Boolean
        get() = releaseType.equals("beta", ignoreCase = true) ||
            versionName.contains("beta", ignoreCase = true) ||
            tagName.contains("beta", ignoreCase = true)

    val allItems: List<WhatsNewFeature>
        get() {
            val legacy = newFeatures + improvements + bugFixes
            if (legacy.isNotEmpty()) return legacy
            return categories.flatMap { group ->
                val catKey = when {
                    group.category.contains("fix", ignoreCase = true) -> ReleaseChangeCategory.BUG_FIXES.key
                    group.category.contains("enhanc", ignoreCase = true) ||
                        group.category.contains("improv", ignoreCase = true) ||
                        group.category.contains("perf", ignoreCase = true) -> ReleaseChangeCategory.IMPROVEMENTS.key
                    else -> ReleaseChangeCategory.NEW_FEATURES.key
                }
                group.items.map { item ->
                    WhatsNewFeature(title = item, description = "", category = catKey)
                }
            }
        }

    val hasNotesContent: Boolean
        get() = categories.any { it.items.isNotEmpty() } ||
            newFeatures.isNotEmpty() ||
            improvements.isNotEmpty() ||
            bugFixes.isNotEmpty()

    fun resolvedCategoryGroups(): List<ChangelogCategoryGroup> {
        val nonEmptyExplicit = categories
            .map { group ->
                group.copy(items = group.items.map { it.trim() }.filter { it.isNotBlank() })
            }
            .filter { it.items.isNotEmpty() }
        if (nonEmptyExplicit.isNotEmpty()) return nonEmptyExplicit

        val groups = mutableListOf<ChangelogCategoryGroup>()
        if (newFeatures.isNotEmpty()) {
            groups.add(
                ChangelogCategoryGroup(
                    category = "New Features",
                    items = newFeatures.map { formatFeatureLine(it) }
                )
            )
        }
        val mergedFixes = bugFixes + improvements
        if (mergedFixes.isNotEmpty()) {
            groups.add(
                ChangelogCategoryGroup(
                    category = "Bug Fixes",
                    items = mergedFixes.map { formatFeatureLine(it) }
                )
            )
        }
        return groups
    }

    private fun formatFeatureLine(feature: WhatsNewFeature): String {
        return when {
            feature.title.isNotBlank() && feature.description.isNotBlank() ->
                "${feature.title}: ${feature.description}"
            feature.title.isNotBlank() -> feature.title
            else -> feature.description
        }
    }
}
