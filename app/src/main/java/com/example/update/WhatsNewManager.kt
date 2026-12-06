package com.example.update

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val Context.updateDataStore by preferencesDataStore(name = "ctecs_update_prefs")

class WhatsNewManager(private val context: Context) {

    companion object {
        private val KEY_LAST_SEEN_VERSION = stringPreferencesKey("last_seen_version")
        private val KEY_SEEN_VERSIONS_JSON = stringPreferencesKey("seen_whats_new_versions_json")
        private val KEY_STABLE_RELEASE_HISTORY_JSON = stringPreferencesKey("stable_release_history_json")
        private val KEY_LAST_HISTORY_SYNC_MS = longPreferencesKey("stable_release_history_sync_ms")
        private val KEY_LAST_FETCHED_LATEST_TAG = stringPreferencesKey("last_fetched_latest_stable_tag")

        const val HISTORY_REFRESH_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours
        const val UNAVAILABLE_NOTES_FALLBACK_MESSAGE =
            "Release notes are currently unavailable. Check your internet connection or tap Refresh to load the latest changelog."

        private val SEEN_VERSION_LOCK = Mutex()
        private val IN_MEMORY_SESSION_POPPED_VERSIONS = mutableSetOf<String>()

        private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)\]\(([^)]+)\)""")
        private val NUMBERED_LIST_PREFIX_REGEX = Regex("""^\d+[.)]\s+""")
        private val BOLD_COLON_REGEX = Regex("""^\*\*(.+?)\*\*\s*:\s*(.*)$""")
        private val BOLD_DASH_REGEX = Regex("""^\*\*(.+?)\*\*\s+[–—-]\s+(.*)$""")

        /**
         * Dynamically parses GitHub release notes markdown into structured
         * New Features, Improvements, and Bug Fixes without any hardcoded items.
         */
        fun parseStructuredReleaseNotes(notes: String): StructuredReleaseNotes {
            val trimmed = notes.trim()
            if (trimmed.isBlank()) return StructuredReleaseNotes()

            val newFeatures = mutableListOf<WhatsNewFeature>()
            val improvements = mutableListOf<WhatsNewFeature>()
            val bugFixes = mutableListOf<WhatsNewFeature>()

            var currentSection: ReleaseChangeCategory? = null
            val proseLines = mutableListOf<Pair<ReleaseChangeCategory?, String>>()
            var foundAnyBullet = false

            for (rawLine in trimmed.lines()) {
                val line = rawLine.trim()
                if (line.isBlank()) continue
                if (line == "---" || line == "***" || line == "___") continue
                if (line.startsWith("![")) continue // Markdown image/badge

                // Skip GitHub auto-footer diff links (e.g. "**Full Changelog**: https://github.com/...")
                val lowerLine = line.lowercase(Locale.ROOT)
                if (lowerLine.contains("full changelog") && lowerLine.contains("http")) continue
                if (lowerLine.startsWith("http://") || lowerLine.startsWith("https://")) continue

                val detectedSection = detectSectionHeading(line)
                if (detectedSection != null) {
                    currentSection = detectedSection
                    continue
                }

                // Skip non-categorized markdown headings such as "## CTECS v1.2.0"
                if (line.startsWith("#")) {
                    continue
                }

                val bulletContent = extractBulletContent(line)
                if (bulletContent != null) {
                    foundAnyBullet = true
                    if (isNoiseBullet(bulletContent)) continue
                    val feature = buildFeatureFromLine(bulletContent, currentSection)
                    when (feature.category) {
                        ReleaseChangeCategory.BUG_FIXES.key -> bugFixes.add(feature)
                        ReleaseChangeCategory.IMPROVEMENTS.key -> improvements.add(feature)
                        else -> newFeatures.add(feature)
                    }
                } else {
                    proseLines.add(currentSection to line)
                }
            }

            // If the release body uses prose sentences without markdown bullet points, preserve them cleanly
            if (!foundAnyBullet && proseLines.isNotEmpty()) {
                for ((section, prose) in proseLines) {
                    if (isNoiseBullet(prose)) continue
                    val feature = buildFeatureFromLine(prose, section)
                    when (feature.category) {
                        ReleaseChangeCategory.BUG_FIXES.key -> bugFixes.add(feature)
                        ReleaseChangeCategory.IMPROVEMENTS.key -> improvements.add(feature)
                        else -> newFeatures.add(feature)
                    }
                }
            }

            return StructuredReleaseNotes(
                newFeatures = newFeatures,
                improvements = improvements,
                bugFixes = bugFixes
            )
        }

        /**
         * Preserves chronological parse ordering for callers consuming flat list of features.
         * Returns emptyList() when notes are unavailable (never fabricates hardcoded notes).
         */
        fun parseReleaseNotesToFeatures(notes: String): List<WhatsNewFeature> {
            val trimmed = notes.trim()
            if (trimmed.isBlank()) return emptyList()

            val ordered = mutableListOf<WhatsNewFeature>()
            var currentSection: ReleaseChangeCategory? = null
            val proseLines = mutableListOf<Pair<ReleaseChangeCategory?, String>>()
            var foundAnyBullet = false

            for (rawLine in trimmed.lines()) {
                val line = rawLine.trim()
                if (line.isBlank()) continue
                if (line == "---" || line == "***" || line == "___") continue
                if (line.startsWith("![")) continue

                val lowerLine = line.lowercase(Locale.ROOT)
                if (lowerLine.contains("full changelog") && lowerLine.contains("http")) continue
                if (lowerLine.startsWith("http://") || lowerLine.startsWith("https://")) continue

                val detectedSection = detectSectionHeading(line)
                if (detectedSection != null) {
                    currentSection = detectedSection
                    continue
                }
                if (line.startsWith("#")) continue

                val bulletContent = extractBulletContent(line)
                if (bulletContent != null) {
                    foundAnyBullet = true
                    if (isNoiseBullet(bulletContent)) continue
                    ordered.add(buildFeatureFromLine(bulletContent, currentSection))
                } else {
                    proseLines.add(currentSection to line)
                }
            }

            if (!foundAnyBullet && proseLines.isNotEmpty()) {
                for ((section, prose) in proseLines) {
                    if (isNoiseBullet(prose)) continue
                    ordered.add(buildFeatureFromLine(prose, section))
                }
            }

            return ordered
        }

        private fun detectSectionHeading(line: String): ReleaseChangeCategory? {
            val isHeadingSyntax = line.startsWith("#") ||
                (line.endsWith(":") && line.length <= 45) ||
                (line.startsWith("**") && line.endsWith("**") && line.length <= 48)
            if (!isHeadingSyntax) return null

            val normalized = line
                .trimStart('#', ' ')
                .replace("*", "")
                .trimEnd(':', ' ')
                .trim()
                .lowercase(Locale.ROOT)

            return when {
                normalized.contains("bug fix") ||
                    normalized.contains("bugfix") ||
                    normalized == "fixes" ||
                    normalized == "bug fixes" ||
                    normalized == "fixed" ||
                    normalized.contains("known issue") -> ReleaseChangeCategory.BUG_FIXES

                normalized.contains("improv") ||
                    normalized.contains("enhanc") ||
                    normalized.contains("optim") ||
                    normalized.contains("performance") ||
                    normalized == "changes" ||
                    normalized == "changed" ||
                    normalized == "updates" ||
                    normalized == "updated" -> ReleaseChangeCategory.IMPROVEMENTS

                normalized.contains("new feature") ||
                    normalized == "features" ||
                    normalized == "added" ||
                    normalized.contains("what's new") ||
                    normalized.contains("highlights") -> ReleaseChangeCategory.NEW_FEATURES

                else -> null
            }
        }

        private fun extractBulletContent(line: String): String? {
            return when {
                line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") || line.startsWith("+ ") ->
                    line.substring(2).trim()
                line.startsWith("-") && line.length > 1 && line[1] != '-' ->
                    line.substring(1).trim()
                line.startsWith("*") && !line.startsWith("**") && line.length > 1 ->
                    line.substring(1).trim()
                NUMBERED_LIST_PREFIX_REGEX.containsMatchIn(line) ->
                    line.replaceFirst(NUMBERED_LIST_PREFIX_REGEX, "").trim()
                else -> null
            }
        }

        private fun isNoiseBullet(content: String): Boolean {
            val lower = content.lowercase(Locale.ROOT)
            return lower.contains("full changelog") && lower.contains("http")
        }

        private fun cleanMarkdownInline(raw: String): String {
            return raw
                .replace(MARKDOWN_LINK_REGEX, "$1")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .trim()
        }

        private fun buildFeatureFromLine(
            rawContent: String,
            section: ReleaseChangeCategory?
        ): WhatsNewFeature {
            val cleanedFull = cleanMarkdownInline(
                rawContent.replace(MARKDOWN_LINK_REGEX, "$1")
            )
            var title: String
            var desc: String

            val boldColonMatch = BOLD_COLON_REGEX.find(rawContent)
            val boldDashMatch = BOLD_DASH_REGEX.find(rawContent)
            when {
                boldColonMatch != null -> {
                    title = cleanMarkdownInline(boldColonMatch.groupValues[1])
                    desc = cleanMarkdownInline(boldColonMatch.groupValues[2])
                }
                boldDashMatch != null -> {
                    title = cleanMarkdownInline(boldDashMatch.groupValues[1])
                    desc = cleanMarkdownInline(boldDashMatch.groupValues[2])
                }
                else -> {
                    val colonIdx = findTitleColonIndex(cleanedFull)
                    if (colonIdx in 1..70) {
                        title = cleanedFull.substring(0, colonIdx).trim()
                        desc = cleanedFull.substring(colonIdx + 1).trim()
                    } else {
                        title = cleanedFull
                        desc = ""
                    }
                }
            }

            val category = classifyCategory(
                section = section,
                title = title,
                description = desc
            )

            return WhatsNewFeature(
                title = title,
                description = desc,
                category = category.key
            )
        }

        private fun findTitleColonIndex(text: String): Int {
            var idx = text.indexOf(':')
            while (idx != -1) {
                val after = text.substring(idx + 1)
                // Skip URL schemes like https:// or http://
                if (!after.startsWith("//")) {
                    return idx
                }
                idx = text.indexOf(':', idx + 1)
            }
            return -1
        }

        private fun classifyCategory(
            section: ReleaseChangeCategory?,
            title: String,
            description: String
        ): ReleaseChangeCategory {
            val combined = "$title $description".lowercase(Locale.ROOT)
            val explicitFixPrefix = title.lowercase(Locale.ROOT).let {
                it.startsWith("fix") || it.startsWith("bug") || it.startsWith("resolved") || it.startsWith("patch")
            }
            if (section != null) {
                // Allow explicit "Bug fix:" lines inside generic feature lists to be grouped accurately under Bug Fixes
                if (section == ReleaseChangeCategory.NEW_FEATURES && explicitFixPrefix) {
                    return ReleaseChangeCategory.BUG_FIXES
                }
                return section
            }
            return when {
                explicitFixPrefix ||
                    combined.contains("bug fix") ||
                    combined.contains("bugfix") ||
                    combined.contains("fixed ") ||
                    combined.contains("crash") ||
                    combined.contains("resolved ") ||
                    combined.contains("issue ") -> ReleaseChangeCategory.BUG_FIXES

                combined.contains("improv") ||
                    combined.contains("enhanc") ||
                    combined.contains("optim") ||
                    combined.contains("performance") ||
                    combined.contains("faster") ||
                    combined.contains("cleaner") ||
                    combined.contains("polish") ||
                    combined.contains("streamlin") ||
                    combined.contains("simplif") -> ReleaseChangeCategory.IMPROVEMENTS

                else -> ReleaseChangeCategory.NEW_FEATURES
            }
        }

        fun serializeHistory(entries: List<StableReleaseNoteEntry>): String {
            val arr = JSONArray()
            for (entry in entries) {
                arr.put(
                    JSONObject().apply {
                        put("versionName", entry.versionName)
                        put("tagName", entry.tagName)
                        put("releaseName", entry.releaseName)
                        put("publishedAt", entry.publishedAt)
                        put("formattedDate", entry.formattedDate)
                        put("rawNotes", entry.rawNotes)
                        put("htmlUrl", entry.htmlUrl)
                        put("fetchedAtMs", entry.fetchedAtMs)
                        put("newFeatures", serializeFeatureList(entry.newFeatures))
                        put("improvements", serializeFeatureList(entry.improvements))
                        put("bugFixes", serializeFeatureList(entry.bugFixes))
                    }
                )
            }
            return arr.toString()
        }

        private fun serializeFeatureList(features: List<WhatsNewFeature>): JSONArray {
            return JSONArray().apply {
                for (f in features) {
                    put(
                        JSONObject().apply {
                            put("title", f.title)
                            put("description", f.description)
                            put("category", f.category)
                        }
                    )
                }
            }
        }

        fun deserializeHistory(rawJson: String?): List<StableReleaseNoteEntry> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(rawJson)
                val list = mutableListOf<StableReleaseNoteEntry>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val versionName = obj.optString("versionName", "").trim()
                    if (versionName.isBlank()) continue
                    val rawNotes = obj.optString("rawNotes", "")
                    val newFeatures = deserializeFeatureList(obj.optJSONArray("newFeatures"))
                    val improvements = deserializeFeatureList(obj.optJSONArray("improvements"))
                    val bugFixes = deserializeFeatureList(obj.optJSONArray("bugFixes"))
                    val publishedAt = obj.optString("publishedAt", "")
                    val formattedDate = obj.optString("formattedDate", "").ifBlank {
                        AppUpdateManager.formatReleaseDate(publishedAt)
                    }
                    list.add(
                        StableReleaseNoteEntry(
                            versionName = versionName,
                            tagName = obj.optString("tagName", "v$versionName"),
                            releaseName = obj.optString("releaseName", "CTECS v$versionName"),
                            publishedAt = publishedAt,
                            formattedDate = formattedDate,
                            rawNotes = rawNotes,
                            newFeatures = newFeatures,
                            improvements = improvements,
                            bugFixes = bugFixes,
                            htmlUrl = obj.optString("htmlUrl", ""),
                            fetchedAtMs = obj.optLong("fetchedAtMs", 0L)
                        )
                    )
                }
                sortAndDeduplicateHistory(list)
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun deserializeFeatureList(arr: JSONArray?): List<WhatsNewFeature> {
            if (arr == null) return emptyList()
            val list = mutableListOf<WhatsNewFeature>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title", "").trim()
                val desc = obj.optString("description", "").trim()
                val category = obj.optString("category", ReleaseChangeCategory.NEW_FEATURES.key)
                if (title.isNotBlank() || desc.isNotBlank()) {
                    list.add(WhatsNewFeature(title = title, description = desc, category = category))
                }
            }
            return list
        }

        fun sortAndDeduplicateHistory(entries: List<StableReleaseNoteEntry>): List<StableReleaseNoteEntry> {
            val map = linkedMapOf<String, StableReleaseNoteEntry>()
            for (entry in entries) {
                val key = AppUpdateManager.canonicalVersionKey(entry.versionName).ifBlank {
                    entry.versionName.lowercase(Locale.ROOT)
                }
                val existing = map[key]
                if (existing == null || entry.fetchedAtMs >= existing.fetchedAtMs) {
                    map[key] = entry
                }
            }
            return map.values.sortedWith { a, b ->
                val cmp = AppUpdateManager.parseVersion(b.versionName)
                    .compareTo(AppUpdateManager.parseVersion(a.versionName))
                if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
            }
        }

        internal fun resetSessionPoppedCacheForTesting() {
            IN_MEMORY_SESSION_POPPED_VERSIONS.clear()
        }
    }

    private val appUpdateManager by lazy { AppUpdateManager(context.applicationContext) }

    val lastSeenVersionFlow: Flow<String?> = context.updateDataStore.data.map { prefs ->
        prefs[KEY_LAST_SEEN_VERSION]
    }

    val releaseHistoryFlow: Flow<List<StableReleaseNoteEntry>> = context.updateDataStore.data.map { prefs ->
        deserializeHistory(prefs[KEY_STABLE_RELEASE_HISTORY_JSON])
    }

    val lastHistorySyncMsFlow: Flow<Long> = context.updateDataStore.data.map { prefs ->
        prefs[KEY_LAST_HISTORY_SYNC_MS] ?: 0L
    }

    val lastFetchedLatestStableTagFlow: Flow<String?> = context.updateDataStore.data.map { prefs ->
        prefs[KEY_LAST_FETCHED_LATEST_TAG]
    }

    suspend fun getCachedReleaseHistory(): List<StableReleaseNoteEntry> {
        return releaseHistoryFlow.first()
    }

    suspend fun getReleaseNotesForVersion(
        versionName: String = BuildConfig.VERSION_NAME
    ): StableReleaseNoteEntry? {
        val history = getCachedReleaseHistory()
        return history.firstOrNull { entry ->
            AppUpdateManager.versionsMatch(entry.versionName, versionName) ||
                AppUpdateManager.versionsMatch(entry.tagName, versionName)
        }
    }

    suspend fun isHistoryStale(nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastSync = lastHistorySyncMsFlow.first()
        val cached = getCachedReleaseHistory()
        return cached.isEmpty() || lastSync <= 0L || (nowMs - lastSync) >= HISTORY_REFRESH_INTERVAL_MS
    }

    suspend fun upsertStableReleases(entries: List<StableReleaseNoteEntry>) {
        if (entries.isEmpty()) return
        context.updateDataStore.edit { prefs ->
            val current = deserializeHistory(prefs[KEY_STABLE_RELEASE_HISTORY_JSON])
            val merged = sortAndDeduplicateHistory(entries + current)
            prefs[KEY_STABLE_RELEASE_HISTORY_JSON] = serializeHistory(merged)
            prefs[KEY_LAST_HISTORY_SYNC_MS] = System.currentTimeMillis()
            val latestTag = merged.firstOrNull()?.tagName
            if (!latestTag.isNullOrBlank()) {
                prefs[KEY_LAST_FETCHED_LATEST_TAG] = latestTag
            }
        }
    }

    suspend fun recordStableReleaseInfo(releaseInfo: AppReleaseInfo) {
        if (releaseInfo.publishedAt.isBlank() &&
            releaseInfo.apkDownloadUrl == null &&
            releaseInfo.releaseNotes.startsWith("No new ", ignoreCase = true)
        ) {
            return
        }
        val entry = AppUpdateManager.toStableReleaseNoteEntry(releaseInfo) ?: return
        upsertStableReleases(listOf(entry))
    }

    /**
     * Fetches the latest Stable releases from the official source and merges them into
     * the persisted version-wise release history.
     */
    suspend fun syncStableReleaseHistory(
        forceRefresh: Boolean = false,
        fetcher: (suspend () -> Result<List<StableReleaseNoteEntry>>)? = null
    ): Result<List<StableReleaseNoteEntry>> {
        val cached = getCachedReleaseHistory()
        if (!forceRefresh && cached.isNotEmpty() && !isHistoryStale()) {
            return Result.success(cached)
        }

        val fetchResult = fetcher?.invoke() ?: appUpdateManager.fetchStableReleaseHistory()
        return if (fetchResult.isSuccess) {
            val fetched = fetchResult.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                upsertStableReleases(fetched)
            } else {
                context.updateDataStore.edit { prefs ->
                    prefs[KEY_LAST_HISTORY_SYNC_MS] = System.currentTimeMillis()
                }
            }
            Result.success(getCachedReleaseHistory())
        } else {
            fetchResult
        }
    }

    private suspend fun readSeenVersionsSet(): Set<String> {
        val prefs = context.updateDataStore.data.first()
        val result = mutableSetOf<String>()
        prefs[KEY_LAST_SEEN_VERSION]?.takeIf { it.isNotBlank() }?.let { raw ->
            result.add(AppUpdateManager.canonicalVersionKey(raw).ifBlank { raw })
        }
        val rawArr = prefs[KEY_SEEN_VERSIONS_JSON]
        if (!rawArr.isNullOrBlank()) {
            try {
                val arr = JSONArray(rawArr)
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotBlank()) {
                        result.add(AppUpdateManager.canonicalVersionKey(item).ifBlank { item })
                    }
                }
            } catch (_: Exception) {}
        }
        return result
    }

    suspend fun shouldShowWhatsNewOnLaunch(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): Boolean {
        val canonicalCurrent = AppUpdateManager.canonicalVersionKey(currentVersion).ifBlank { currentVersion }
        if (canonicalCurrent in IN_MEMORY_SESSION_POPPED_VERSIONS) return false
        val seenVersions = readSeenVersionsSet()
        return canonicalCurrent !in seenVersions
    }

    /**
     * Atomically checks whether What's New should appear for [currentVersion] and marks it shown
     * immediately so duplicate popups can never fire for the same version across launches, rotations,
     * or concurrent update checks.
     */
    suspend fun tryConsumeAutoPopupForVersion(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): Boolean {
        return SEEN_VERSION_LOCK.withLock {
            val canonicalCurrent = AppUpdateManager.canonicalVersionKey(currentVersion).ifBlank { currentVersion }
            if (canonicalCurrent in IN_MEMORY_SESSION_POPPED_VERSIONS) {
                return@withLock false
            }
            val seenVersions = readSeenVersionsSet()
            if (canonicalCurrent in seenVersions) {
                IN_MEMORY_SESSION_POPPED_VERSIONS.add(canonicalCurrent)
                return@withLock false
            }
            IN_MEMORY_SESSION_POPPED_VERSIONS.add(canonicalCurrent)
            persistVersionAsSeen(currentVersion)
            true
        }
    }

    private suspend fun persistVersionAsSeen(version: String) {
        val canonical = AppUpdateManager.canonicalVersionKey(version).ifBlank { version }
        context.updateDataStore.edit { prefs ->
            prefs[KEY_LAST_SEEN_VERSION] = version
            val existing = mutableSetOf<String>()
            val rawArr = prefs[KEY_SEEN_VERSIONS_JSON]
            if (!rawArr.isNullOrBlank()) {
                try {
                    val arr = JSONArray(rawArr)
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i, "").trim()
                        if (v.isNotBlank()) existing.add(v)
                    }
                } catch (_: Exception) {}
            }
            existing.add(canonical)
            val updatedArr = JSONArray()
            existing.forEach { updatedArr.put(it) }
            prefs[KEY_SEEN_VERSIONS_JSON] = updatedArr.toString()
        }
    }

    suspend fun markVersionAsSeen(version: String = BuildConfig.VERSION_NAME) {
        SEEN_VERSION_LOCK.withLock {
            val canonical = AppUpdateManager.canonicalVersionKey(version).ifBlank { version }
            IN_MEMORY_SESSION_POPPED_VERSIONS.add(canonical)
            persistVersionAsSeen(version)
        }
    }

    suspend fun markCurrentVersionAsSeen() {
        markVersionAsSeen(BuildConfig.VERSION_NAME)
    }

    internal suspend fun clearForTesting() {
        SEEN_VERSION_LOCK.withLock {
            IN_MEMORY_SESSION_POPPED_VERSIONS.clear()
            context.updateDataStore.edit { it.clear() }
        }
    }

    fun parseReleaseNotes(notes: String): List<WhatsNewFeature> = parseReleaseNotesToFeatures(notes)
    fun parseReleaseNotesToFeatures(notes: String): List<WhatsNewFeature> =
        Companion.parseReleaseNotesToFeatures(notes)
}
