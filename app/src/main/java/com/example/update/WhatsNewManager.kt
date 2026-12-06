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
        const val MAX_STABLE_RELEASES = 2
        const val UNAVAILABLE_NOTES_FALLBACK_MESSAGE =
            "Release notes are currently unavailable. Tap Refresh to check again."

        private val SEEN_VERSION_LOCK = Mutex()
        private val IN_MEMORY_SESSION_POPPED_VERSIONS = mutableSetOf<String>()

        private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]*)\]\(([^)]*)\)""")
        private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val NUMBERED_LIST_PREFIX_REGEX = Regex("""^\d+[.)]\s+""")
        private val BOLD_COLON_REGEX = Regex("""^\*\*(.+?)\*\*\s*:\s*(.*)$""")
        private val BOLD_DASH_REGEX = Regex("""^\*\*(.+?)\*\*\s+[–—-]\s+(.*)$""")
        private val RELEASE_HEADER_ECHO_REGEX = Regex(
            """^(?:#+\s*)?(?:ctecs\s*)?(?:release\s*)?v?\d+(?:\.\d+)+(?:[.\-_a-z0-9]*)?(?:\s+release)?\s*$""",
            RegexOption.IGNORE_CASE
        )
        private val DEV_NOISE_LINE_REGEX = Regex(
            """^(?:chore|ci|build|style|test|tests|docs|merge\s+pull\s+request|merge\s+branch|revert\s+|bump\s+|co-authored-by:|signed-off-by:)\b.*""",
            RegexOption.IGNORE_CASE
        )
        private val CONVENTIONAL_COMMIT_PREFIX_REGEX = Regex(
            """^(feat|feature|fix|fixed|bugfix|hotfix|perf|improve|improved|enhancement|refactor|ui|ux|update)(?:\([^)]*\))?:\s+""",
            RegexOption.IGNORE_CASE
        )
        private val AUTHOR_AND_PR_REGEX = Regex(
            """\s+by\s+@[A-Za-z0-9_\-]+(?:\s+in\s+\S*)?""",
            RegexOption.IGNORE_CASE
        )
        private val IN_PR_REGEX = Regex("""\s+in\s+#\d+\b""", RegexOption.IGNORE_CASE)
        private val PAREN_PR_OR_HASH_REGEX = Regex("""\s*\((?:#\d+|[0-9a-fA-F]{7,40})\)""")
        private val BRACKET_PR_OR_HASH_REGEX = Regex("""\s*\[(?:#\d+|[0-9a-fA-F]{6,40})\]""")
        private val MENTION_REGEX = Regex("""@[A-Za-z0-9_\-]+""")
        private val SHORT_HEX_HASH_REGEX = Regex("""\b[0-9a-fA-F]{7,40}\b""")
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

        /**
         * Dynamically parses release notes into two clean, user-friendly sections:
         * - New Features (newly added capabilities)
         * - Bug Fixes (minor bugs fixed and improvements)
         * Strips GitHub links, commit URLs, developer details, technical logs, and raw Markdown.
         */
        fun parseStructuredReleaseNotes(notes: String): StructuredReleaseNotes {
            val trimmed = notes.trim()
            if (trimmed.isBlank()) return StructuredReleaseNotes()

            val newFeatures = mutableListOf<WhatsNewFeature>()
            val bugFixes = mutableListOf<WhatsNewFeature>()

            var currentSection: ReleaseChangeCategory? = null
            val proseLines = mutableListOf<Pair<ReleaseChangeCategory?, String>>()
            var foundAnyBullet = false

            for (rawLine in trimmed.lines()) {
                val line = rawLine.trim()
                if (isNoiseOrTechnicalLine(line)) continue

                val detectedSection = detectSectionHeading(line)
                if (detectedSection != null) {
                    currentSection = detectedSection
                    continue
                }

                // Skip remaining non-categorized markdown headings (e.g. "## CTECS v1.2.0")
                if (line.startsWith("#")) continue

                val bulletContent = extractBulletContent(line)
                if (bulletContent != null) {
                    foundAnyBullet = true
                    buildFeatureFromLine(bulletContent, currentSection)?.let { feature ->
                        if (feature.category == ReleaseChangeCategory.BUG_FIXES.key) {
                            bugFixes.add(feature)
                        } else {
                            newFeatures.add(feature)
                        }
                    }
                } else {
                    proseLines.add(currentSection to line)
                }
            }

            if (!foundAnyBullet && proseLines.isNotEmpty()) {
                for ((section, prose) in proseLines) {
                    buildFeatureFromLine(prose, section)?.let { feature ->
                        if (feature.category == ReleaseChangeCategory.BUG_FIXES.key) {
                            bugFixes.add(feature)
                        } else {
                            newFeatures.add(feature)
                        }
                    }
                }
            }

            return StructuredReleaseNotes(
                newFeatures = deduplicateFeatures(newFeatures),
                improvements = emptyList(),
                bugFixes = deduplicateFeatures(bugFixes)
            )
        }

        /**
         * Preserves chronological parse ordering for callers consuming a flat list of features.
         * Returns emptyList() when notes are unavailable or contain only links/boilerplate.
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
                if (isNoiseOrTechnicalLine(line)) continue

                val detectedSection = detectSectionHeading(line)
                if (detectedSection != null) {
                    currentSection = detectedSection
                    continue
                }
                if (line.startsWith("#")) continue

                val bulletContent = extractBulletContent(line)
                if (bulletContent != null) {
                    foundAnyBullet = true
                    buildFeatureFromLine(bulletContent, currentSection)?.let { ordered.add(it) }
                } else {
                    proseLines.add(currentSection to line)
                }
            }

            if (!foundAnyBullet && proseLines.isNotEmpty()) {
                for ((section, prose) in proseLines) {
                    buildFeatureFromLine(prose, section)?.let { ordered.add(it) }
                }
            }

            return deduplicateFeatures(ordered)
        }

        private fun deduplicateFeatures(items: List<WhatsNewFeature>): List<WhatsNewFeature> {
            val seen = mutableSetOf<String>()
            val out = mutableListOf<WhatsNewFeature>()
            for (item in items) {
                val key = "${item.title.lowercase(Locale.ROOT)}|${item.description.lowercase(Locale.ROOT)}"
                if (seen.add(key)) {
                    out.add(item)
                }
            }
            return out
        }

        private fun isNoiseOrTechnicalLine(line: String): Boolean {
            if (line.isBlank()) return true
            if (line == "---" || line == "***" || line == "___") return true
            if (line.startsWith("![")) return true

            val lower = line.lowercase(Locale.ROOT)
            if (lower.startsWith("http://") || lower.startsWith("https://")) return true
            if (lower.contains("full changelog") ||
                lower.contains("new contributors") ||
                lower.contains("generated by") ||
                lower.contains("made their first contribution")
            ) {
                return true
            }
            // Drop standalone compare/commits links (even wrapped in bullet/bold), but allow feature bullets that include an inline commit link
            val strippedCheck = sanitizeInlineText(
                line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
            )
            if (strippedCheck.isBlank()) return true
            if (lower.contains("/compare/") || lower.contains("/commits/")) {
                return strippedCheck.split(' ').size <= 3
            }
            if (RELEASE_HEADER_ECHO_REGEX.matches(line.replace("*", "").trim())) return true
            if (DEV_NOISE_LINE_REGEX.matches(line.removePrefix("- ").removePrefix("* ").trim())) return true
            if (lower.startsWith("at com.") ||
                lower.startsWith("java.") ||
                lower.startsWith("sha256") ||
                lower.startsWith("[debug]") ||
                lower.startsWith("[info]")
            ) {
                return true
            }
            return false
        }

        private fun detectSectionHeading(line: String): ReleaseChangeCategory? {
            val isHeadingSyntax = line.startsWith("#") ||
                (line.endsWith(":") && line.length <= 48) ||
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
                    normalized.contains("improv") ||
                    normalized.contains("enhanc") ||
                    normalized.contains("optim") ||
                    normalized.contains("performance") ||
                    normalized == "changes" ||
                    normalized == "changed" ||
                    normalized == "updates" ||
                    normalized == "updated" ||
                    normalized.contains("known issue") -> ReleaseChangeCategory.BUG_FIXES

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

        private fun sanitizeInlineText(raw: String): String {
            var text = raw.replace(MARKDOWN_LINK_REGEX) { match ->
                val label = match.groupValues[1].trim()
                when {
                    label.isBlank() -> ""
                    label.startsWith("http://", ignoreCase = true) ||
                        label.startsWith("https://", ignoreCase = true) -> ""
                    label.startsWith("#") && label.drop(1).all { it.isDigit() } -> ""
                    Regex("""^[0-9a-fA-F]{6,40}$""").matches(label) -> ""
                    else -> label
                }
            }
            text = text
                .replace(URL_REGEX, "")
                .replace(AUTHOR_AND_PR_REGEX, "")
                .replace(IN_PR_REGEX, "")
                .replace(PAREN_PR_OR_HASH_REGEX, "")
                .replace(BRACKET_PR_OR_HASH_REGEX, "")
                .replace(MENTION_REGEX, "")
                .replace(SHORT_HEX_HASH_REGEX, "")
                .replace(HTML_TAG_REGEX, " ")
                .replace("**", "")
                .replace("__", "")
                .replace("~~", "")
                .replace("`", "")
                .replace(Regex("""^\s*#+\s*"""), "")
                .replace(Regex("""^\s*>\s*"""), "")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .trimEnd('-', '–', '—', ':')
                .trim()

            return if (text.isNotEmpty()) {
                text.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            } else {
                ""
            }
        }

        private fun extractConventionalCommitCategory(rawContent: String): Pair<ReleaseChangeCategory?, String> {
            val match = CONVENTIONAL_COMMIT_PREFIX_REGEX.find(rawContent.trim()) ?: return null to rawContent
            val prefixToken = match.groupValues[1].lowercase(Locale.ROOT)
            val hint = when (prefixToken) {
                "feat", "feature" -> ReleaseChangeCategory.NEW_FEATURES
                "fix", "fixed", "bugfix", "hotfix", "perf", "improve", "improved", "enhancement", "refactor", "ui", "ux", "update" ->
                    ReleaseChangeCategory.BUG_FIXES
                else -> null
            }
            val stripped = rawContent.trim().substring(match.range.last + 1).trim()
            return hint to stripped
        }

        private fun isDiscardableSanitizedChange(title: String, desc: String): Boolean {
            val combined = "$title $desc".trim()
            if (combined.length < 4) return true
            if (RELEASE_HEADER_ECHO_REGEX.matches(combined)) return true
            if (DEV_NOISE_LINE_REGEX.matches(combined)) return true
            return false
        }

        private fun buildFeatureFromLine(
            rawContent: String,
            section: ReleaseChangeCategory?
        ): WhatsNewFeature? {
            if (isNoiseOrTechnicalLine(rawContent)) return null

            val (commitHint, dePrefixedRaw) = extractConventionalCommitCategory(rawContent)
            if (dePrefixedRaw.isBlank()) return null

            var title: String
            var desc: String

            val boldColonMatch = BOLD_COLON_REGEX.find(dePrefixedRaw)
            val boldDashMatch = BOLD_DASH_REGEX.find(dePrefixedRaw)
            when {
                boldColonMatch != null -> {
                    title = sanitizeInlineText(boldColonMatch.groupValues[1])
                    desc = sanitizeInlineText(boldColonMatch.groupValues[2])
                }
                boldDashMatch != null -> {
                    title = sanitizeInlineText(boldDashMatch.groupValues[1])
                    desc = sanitizeInlineText(boldDashMatch.groupValues[2])
                }
                else -> {
                    val cleanedFull = sanitizeInlineText(dePrefixedRaw)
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

            if (title.isBlank() && desc.isNotBlank()) {
                title = desc
                desc = ""
            }
            if (isDiscardableSanitizedChange(title, desc)) return null

            val effectiveSection = commitHint ?: section
            val category = classifyCategory(
                section = effectiveSection,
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
            val explicitFixOrImprovePrefix = title.lowercase(Locale.ROOT).let {
                it.startsWith("fix") ||
                    it.startsWith("bug") ||
                    it.startsWith("resolved") ||
                    it.startsWith("patch") ||
                    it.startsWith("improv") ||
                    it.startsWith("enhanc") ||
                    it.startsWith("optim") ||
                    it.startsWith("faster") ||
                    it.startsWith("cleaner") ||
                    it.startsWith("simplif")
            }
            if (section != null) {
                if (section == ReleaseChangeCategory.NEW_FEATURES && explicitFixOrImprovePrefix) {
                    return ReleaseChangeCategory.BUG_FIXES
                }
                return if (section == ReleaseChangeCategory.IMPROVEMENTS) {
                    ReleaseChangeCategory.BUG_FIXES
                } else {
                    section
                }
            }
            return when {
                explicitFixOrImprovePrefix ||
                    combined.contains("bug fix") ||
                    combined.contains("bugfix") ||
                    combined.contains("fixed ") ||
                    combined.contains("crash") ||
                    combined.contains("resolved ") ||
                    combined.contains("issue ") ||
                    combined.contains("improv") ||
                    combined.contains("enhanc") ||
                    combined.contains("optim") ||
                    combined.contains("performance") ||
                    combined.contains("faster") ||
                    combined.contains("cleaner") ||
                    combined.contains("polish") ||
                    combined.contains("streamlin") ||
                    combined.contains("simplif") -> ReleaseChangeCategory.BUG_FIXES

                else -> ReleaseChangeCategory.NEW_FEATURES
            }
        }

        fun serializeHistory(entries: List<StableReleaseNoteEntry>): String {
            val arr = JSONArray()
            for (entry in entries.take(MAX_STABLE_RELEASES)) {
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
                    val structuredFromRaw = if (rawNotes.isNotBlank()) {
                        parseStructuredReleaseNotes(rawNotes)
                    } else {
                        null
                    }
                    val newFeatures = structuredFromRaw?.newFeatures ?: deserializeSanitizedFeatureList(
                        obj.optJSONArray("newFeatures"),
                        ReleaseChangeCategory.NEW_FEATURES.key
                    )
                    val bugFixes = structuredFromRaw?.bugFixes ?: (
                        deserializeSanitizedFeatureList(
                            obj.optJSONArray("bugFixes"),
                            ReleaseChangeCategory.BUG_FIXES.key
                        ) + deserializeSanitizedFeatureList(
                            obj.optJSONArray("improvements"),
                            ReleaseChangeCategory.BUG_FIXES.key
                        )
                    )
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
                            improvements = emptyList(),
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

        private fun deserializeSanitizedFeatureList(
            arr: JSONArray?,
            targetCategoryKey: String
        ): List<WhatsNewFeature> {
            if (arr == null) return emptyList()
            val list = mutableListOf<WhatsNewFeature>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = sanitizeInlineText(obj.optString("title", "").trim())
                val desc = sanitizeInlineText(obj.optString("description", "").trim())
                if (!isDiscardableSanitizedChange(title, desc)) {
                    list.add(
                        WhatsNewFeature(
                            title = title,
                            description = desc,
                            category = targetCategoryKey
                        )
                    )
                }
            }
            return deduplicateFeatures(list)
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
            return map.values
                .sortedWith { a, b ->
                    val cmp = AppUpdateManager.parseVersion(b.versionName)
                        .compareTo(AppUpdateManager.parseVersion(a.versionName))
                    if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
                }
                .take(MAX_STABLE_RELEASES)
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
