package com.example.update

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
    val isBeta: Boolean = false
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
    val fetchedAtMs: Long = System.currentTimeMillis()
) {
    val allItems: List<WhatsNewFeature>
        get() = newFeatures + improvements + bugFixes

    val hasNotesContent: Boolean
        get() = newFeatures.isNotEmpty() ||
            improvements.isNotEmpty() ||
            bugFixes.isNotEmpty() ||
            rawNotes.isNotBlank()
}
