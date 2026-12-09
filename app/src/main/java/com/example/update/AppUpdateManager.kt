package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class AppReleaseChannel(val key: String, val label: String) {
    STABLE("stable", "Stable"),
    BETA("beta", "Beta");

    companion object {
        fun current(): AppReleaseChannel {
            val buildChannel = try {
                BuildConfig.BUILD_CHANNEL
            } catch (e: Throwable) {
                "stable"
            }
            val versionName = BuildConfig.VERSION_NAME
            return if (buildChannel.equals("beta", ignoreCase = true) ||
                versionName.contains("beta", ignoreCase = true)
            ) {
                BETA
            } else {
                STABLE
            }
        }
    }
}

data class ParsedVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val isBeta: Boolean,
    val betaRev: Int
) : Comparable<ParsedVersion> {
    override fun compareTo(other: ParsedVersion): Int {
        if (this.major != other.major) return this.major.compareTo(other.major)
        if (this.minor != other.minor) return this.minor.compareTo(other.minor)
        if (this.patch != other.patch) return this.patch.compareTo(other.patch)
        if (this.isBeta && other.isBeta) {
            return this.betaRev.compareTo(other.betaRev)
        }
        if (!this.isBeta && !other.isBeta) {
            return 0
        }
        // If base versions are identical, stable release is newer than a beta of the same version
        return if (this.isBeta) -1 else 1
    }
}

class AppUpdateManager(private val context: Context) {

    companion object {
        const val GITHUB_REPO = "reddy7322/Ctecs"
        const val CHANGELOG_RAW_URL = "https://raw.githubusercontent.com/$GITHUB_REPO/main/changelog.json"
        const val RELEASES_LIST_URL = "https://api.github.com/repos/$GITHUB_REPO/releases?per_page=30"
        const val LATEST_STABLE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
        const val REPO_URL = "https://github.com/$GITHUB_REPO"
        const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L // 12 hours
        private const val UPDATE_PREFS_NAME = "ctecs_update_check_prefs"
        private const val KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
        private const val KEY_RELEASES_ETAG = "releases_etag"
        private const val KEY_ACKNOWLEDGED_UPDATE_KEY = "acknowledged_update_version_key"
        private val SEMVER_VALIDATION_REGEX = Regex("""^\d+\.\d+(?:\.\d+)?(?:-[0-9A-Za-z.-]+)?$""")

        fun parseVersion(raw: String): ParsedVersion {
            val clean = raw.trim().removePrefix("v").removePrefix("V")
            val isBeta = clean.contains("beta", ignoreCase = true)

            val basePart = clean.substringBefore("-").trim()
            val digits = basePart.split(".").mapNotNull { part ->
                part.takeWhile { it.isDigit() }.toIntOrNull()
            }
            val major = digits.getOrElse(0) { 0 }
            val minor = digits.getOrElse(1) { 0 }
            val patch = digits.getOrElse(2) { 0 }

            var betaRev = 0
            if (isBeta) {
                val betaIdx = clean.indexOf("beta", ignoreCase = true)
                if (betaIdx != -1) {
                    val afterBeta = clean.substring(betaIdx + 4).trimStart('.', '-', '_')
                    val numStr = afterBeta.takeWhile { it.isDigit() }
                    betaRev = numStr.toIntOrNull() ?: 1
                } else {
                    betaRev = 1
                }
            }

            return ParsedVersion(major, minor, patch, isBeta, betaRev)
        }

        /**
         * Semantic version comparator supporting standard semver and beta increments.
         * Returns true if remoteVersion > currentVersion.
         * e.g. "1.0.1" > "1.0.0", "1.0.1-beta.2" > "1.0.1-beta.1"
         */
        fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
            return try {
                val remote = parseVersion(remoteVersion)
                val current = parseVersion(currentVersion)
                remote > current
            } catch (e: Exception) {
                false
            }
        }

        fun normalizeVersion(raw: String): String {
            return raw.trim().removePrefix("v").removePrefix("V").trim()
        }

        fun canonicalVersionKey(raw: String): String {
            val cleaned = normalizeVersion(raw)
            if (cleaned.isBlank()) return ""
            return try {
                val parsed = parseVersion(cleaned)
                if (parsed.isBeta) {
                    "${parsed.major}.${parsed.minor}.${parsed.patch}-beta.${parsed.betaRev}"
                } else {
                    "${parsed.major}.${parsed.minor}.${parsed.patch}"
                }
            } catch (_: Exception) {
                cleaned.lowercase(Locale.ROOT)
            }
        }

        fun versionsMatch(v1: String, v2: String): Boolean {
            val k1 = canonicalVersionKey(v1)
            val k2 = canonicalVersionKey(v2)
            return k1.isNotBlank() && k1 == k2
        }

        fun formatReleaseDate(publishedAtIso: String): String {
            val raw = publishedAtIso.trim()
            if (raw.isBlank()) return ""
            val formatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
            return try {
                OffsetDateTime.parse(raw)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDate()
                    .format(formatter)
            } catch (_: Exception) {
                try {
                    Instant.parse(raw)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDate()
                        .format(formatter)
                } catch (_: Exception) {
                    try {
                        LocalDate.parse(raw.take(10)).format(formatter)
                    } catch (_: Exception) {
                        raw.take(10)
                    }
                }
            }
        }

        fun isStableGitHubRelease(rel: JSONObject): Boolean {
            val isDraft = rel.optBoolean("draft", false)
            if (isDraft) return false
            val isPrerelease = rel.optBoolean("prerelease", false)
            if (isPrerelease) return false
            val tag = rel.optString("tag_name", "")
            val name = rel.optString("name", "")
            if (tag.contains("beta", ignoreCase = true) || name.contains("beta", ignoreCase = true)) {
                return false
            }
            return tag.isNotBlank() || name.isNotBlank()
        }

        fun parseSingleStableReleaseJsonObject(
            rel: JSONObject,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): StableReleaseNoteEntry? {
            if (!isStableGitHubRelease(rel)) return null
            val tagName = if (rel.isNull("tag_name")) "" else rel.optString("tag_name", "").trim()
            val versionName = normalizeVersion(tagName)
            if (versionName.isBlank()) return null
            val rawName = if (rel.isNull("name")) "" else rel.optString("name", "").trim()
            val releaseName = rawName.ifBlank { "CTECS v$versionName" }
            val rawBody = if (rel.isNull("body")) "" else rel.optString("body", "").trim()
            val publishedAt = if (rel.isNull("published_at")) "" else rel.optString("published_at", "").trim()
            val htmlUrl = if (rel.isNull("html_url")) REPO_URL else rel.optString("html_url", REPO_URL).trim()
            val structured = WhatsNewManager.parseStructuredReleaseNotes(rawBody)

            return StableReleaseNoteEntry(
                versionName = versionName,
                tagName = tagName.ifBlank { "v$versionName" },
                releaseName = releaseName,
                publishedAt = publishedAt,
                formattedDate = formatReleaseDate(publishedAt),
                rawNotes = rawBody,
                newFeatures = structured.newFeatures,
                improvements = structured.improvements,
                bugFixes = structured.bugFixes,
                htmlUrl = htmlUrl,
                fetchedAtMs = fetchedAtMs
            )
        }

        fun parseStableReleasesJson(
            bodyStr: String,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): List<StableReleaseNoteEntry> {
            val releasesArray = JSONArray(bodyStr)
            val result = mutableListOf<StableReleaseNoteEntry>()
            val seenKeys = mutableSetOf<String>()
            for (i in 0 until releasesArray.length()) {
                val rel = releasesArray.optJSONObject(i) ?: continue
                val entry = parseSingleStableReleaseJsonObject(rel, fetchedAtMs) ?: continue
                val key = canonicalVersionKey(entry.versionName).ifBlank { entry.versionName.lowercase(Locale.ROOT) }
                if (seenKeys.add(key)) {
                    result.add(entry)
                }
            }
            return result
                .sortedWith { a, b ->
                    val cmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
                    if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
                }
                .take(WhatsNewManager.MAX_STABLE_RELEASES)
        }

        fun parseSingleStableReleaseJson(
            bodyStr: String,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): StableReleaseNoteEntry? {
            return parseSingleStableReleaseJsonObject(JSONObject(bodyStr), fetchedAtMs)
        }

        fun toStableReleaseNoteEntry(
            releaseInfo: AppReleaseInfo,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): StableReleaseNoteEntry? {
            if (releaseInfo.isBeta || !releaseInfo.channel.equals("stable", ignoreCase = true)) {
                return null
            }
            val versionName = normalizeVersion(
                releaseInfo.versionName.ifBlank { releaseInfo.tagName }
            )
            if (versionName.isBlank()) return null
            val rawNotes = releaseInfo.releaseNotes.trim()
            val structured = WhatsNewManager.parseStructuredReleaseNotes(rawNotes)
            return StableReleaseNoteEntry(
                versionName = versionName,
                tagName = releaseInfo.tagName.ifBlank { "v$versionName" },
                releaseName = releaseInfo.releaseName.ifBlank { "CTECS v$versionName" },
                publishedAt = releaseInfo.publishedAt,
                formattedDate = formatReleaseDate(releaseInfo.publishedAt),
                rawNotes = rawNotes,
                newFeatures = structured.newFeatures,
                improvements = structured.improvements,
                bugFixes = structured.bugFixes,
                htmlUrl = releaseInfo.htmlUrl,
                fetchedAtMs = fetchedAtMs,
                releaseType = if (releaseInfo.isBeta) "beta" else "stable",
                categories = releaseInfo.changelogCategories,
                sourceStatus = releaseInfo.changelogSourceStatus
            )
        }

        fun isValidSemanticVersion(raw: String): Boolean {
            val normalized = normalizeVersion(raw)
            return normalized.isNotBlank() && SEMVER_VALIDATION_REGEX.matches(normalized)
        }

        /**
         * Parses and validates repository root `changelog.json` into structured release entries.
         * Supports the dual-channel schema (`stable.releases` + `beta.releases`) as well as
         * legacy root-level `releases`, preserving all 5 categories
         * (`New Features`, `Bug Fixes`, `Enhancements`, `Performance Improvements`, `UI/UX Improvements`).
         */
        fun parseChangelogJson(
            bodyStr: String,
            fetchedAtMs: Long = System.currentTimeMillis(),
            sourceStatus: ChangelogSourceStatus = ChangelogSourceStatus.LIVE
        ): List<StableReleaseNoteEntry> {
            val trimmed = bodyStr.trim()
            if (trimmed.isBlank()) throw IllegalArgumentException("Empty changelog JSON")
            val root = JSONObject(trimmed)
            val appName = root.optString("app", "").trim()
            if (appName.isNotBlank() && !appName.equals("CTECS", ignoreCase = true)) {
                throw IllegalArgumentException("Unexpected changelog app identifier: $appName")
            }

            val buckets = mutableListOf<Pair<String?, JSONArray>>()
            root.optJSONObject("stable")?.optJSONArray("releases")?.let { buckets.add("stable" to it) }
            root.optJSONObject("beta")?.optJSONArray("releases")?.let { buckets.add("beta" to it) }
            if (buckets.isEmpty()) {
                val legacyReleases = root.optJSONArray("releases")
                    ?: throw IllegalArgumentException("Missing 'stable'/'beta' or 'releases' array in changelog.json")
                buckets.add(null to legacyReleases)
            }

            val result = mutableListOf<StableReleaseNoteEntry>()
            val seenKeys = mutableSetOf<String>()

            for ((forcedChannel, releasesArray) in buckets) {
                for (i in 0 until releasesArray.length()) {
                    val relObj = releasesArray.optJSONObject(i) ?: continue
                    val rawVersion = relObj.optString("version", "").trim()
                    val versionName = normalizeVersion(rawVersion)
                    if (!isValidSemanticVersion(versionName)) continue

                    val rawType = forcedChannel
                        ?: relObj.optString("channel", "").trim().ifBlank {
                            relObj.optString("release_type", "").trim()
                        }.lowercase(Locale.ROOT)
                    val releaseType = when {
                        rawType == "beta" || rawType == "stable" -> rawType
                        versionName.contains("beta", ignoreCase = true) -> "beta"
                        else -> "stable"
                    }

                    val canonicalVer = canonicalVersionKey(versionName).ifBlank { versionName.lowercase(Locale.ROOT) }
                    val key = "$releaseType|$canonicalVer"
                    if (!seenKeys.add(key)) continue

                    val releaseDate = relObj.optString("date", "").trim().ifBlank {
                        relObj.optString("release_date", "").trim()
                    }
                    val buildNumber = relObj.optString("build", "").trim()
                    val previousVersion = normalizeVersion(relObj.optString("previous_version", "").trim())
                    val previousBuild = relObj.optString("previous_build", "").trim()

                    val changesArr = relObj.optJSONArray("changes")
                    val categoryGroups = mutableListOf<ChangelogCategoryGroup>()
                    val newFeatures = mutableListOf<WhatsNewFeature>()
                    val bugFixes = mutableListOf<WhatsNewFeature>()
                    val seenItemKeys = mutableSetOf<String>()

                    if (changesArr != null) {
                        for (cIdx in 0 until changesArr.length()) {
                            val groupObj = changesArr.optJSONObject(cIdx) ?: continue
                            val categoryName = groupObj.optString("category", "").trim().ifBlank { "Enhancements" }
                            val itemsArr = groupObj.optJSONArray("items") ?: continue
                            val cleanedItems = mutableListOf<String>()
                            for (itemIdx in 0 until itemsArr.length()) {
                                val rawItem = itemsArr.optString(itemIdx, "").trim()
                                if (rawItem.isBlank()) continue
                                val itemDedupe = rawItem.lowercase(Locale.ROOT).trimEnd('.')
                                if (!seenItemKeys.add(itemDedupe)) continue
                                cleanedItems.add(rawItem)

                                val lowerCat = categoryName.lowercase(Locale.ROOT)
                                val mappedCat = if (
                                    lowerCat.contains("fix") ||
                                    lowerCat.contains("perf") ||
                                    lowerCat.contains("enhanc") ||
                                    lowerCat.contains("improv") ||
                                    lowerCat.contains("ui") ||
                                    lowerCat.contains("ux")
                                ) {
                                    ReleaseChangeCategory.BUG_FIXES.key
                                } else {
                                    ReleaseChangeCategory.NEW_FEATURES.key
                                }
                                val feature = WhatsNewFeature(
                                    title = rawItem,
                                    description = "",
                                    category = mappedCat
                                )
                                if (mappedCat == ReleaseChangeCategory.BUG_FIXES.key) {
                                    bugFixes.add(feature)
                                } else {
                                    newFeatures.add(feature)
                                }
                            }
                            if (cleanedItems.isNotEmpty()) {
                                categoryGroups.add(
                                    ChangelogCategoryGroup(
                                        category = categoryName,
                                        items = cleanedItems
                                    )
                                )
                            }
                        }
                    }

                    val effectiveCategories = if (categoryGroups.isNotEmpty()) {
                        categoryGroups
                    } else {
                        WhatsNewManager.buildDefaultCategoryGroups()
                    }
                    val effectiveSource = if (categoryGroups.isNotEmpty()) {
                        sourceStatus
                    } else {
                        ChangelogSourceStatus.DEFAULT
                    }

                    result.add(
                        StableReleaseNoteEntry(
                            versionName = versionName,
                            tagName = "v$versionName",
                            releaseName = "CTECS v$versionName",
                            publishedAt = releaseDate,
                            formattedDate = formatReleaseDate(releaseDate),
                            rawNotes = "",
                            newFeatures = newFeatures,
                            improvements = emptyList(),
                            bugFixes = bugFixes,
                            htmlUrl = "$REPO_URL/releases/tag/v$versionName",
                            fetchedAtMs = fetchedAtMs,
                            releaseType = releaseType,
                            categories = effectiveCategories,
                            sourceStatus = effectiveSource,
                            buildNumber = buildNumber,
                            previousVersion = previousVersion,
                            previousBuild = previousBuild
                        )
                    )
                }
            }

            if (result.isEmpty()) {
                throw IllegalArgumentException("No valid release entries in changelog.json")
            }

            return result.sortedWith { a, b ->
                val cmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
                if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
            }
        }

        /**
         * Enriches an available [AppReleaseInfo] using the unified dynamic changelog entries
         * so the Update Dialog displays the exact same categorized notes as What's New,
         * falling back automatically to the default changelog when no specific notes exist.
         */
        fun enrichReleaseInfoWithChangelog(
            releaseInfo: AppReleaseInfo,
            changelogEntries: List<StableReleaseNoteEntry>,
            sourceStatus: ChangelogSourceStatus
        ): AppReleaseInfo {
            val targetIsBeta = releaseInfo.isBeta ||
                releaseInfo.channel.equals("beta", ignoreCase = true) ||
                releaseInfo.versionName.contains("beta", ignoreCase = true) ||
                releaseInfo.tagName.contains("beta", ignoreCase = true)
            val channelPool = changelogEntries.filter { it.isBeta == targetIsBeta }
            val matched = channelPool.firstOrNull { entry ->
                versionsMatch(entry.versionName, releaseInfo.versionName) ||
                    versionsMatch(entry.tagName, releaseInfo.tagName)
            }
            if (matched != null && matched.hasNotesContent) {
                val groups = matched.resolvedCategoryGroups()
                val formattedBody = formatCategoriesToText(groups)
                return releaseInfo.copy(
                    publishedAt = releaseInfo.publishedAt.ifBlank { matched.publishedAt },
                    releaseNotes = formattedBody.ifBlank { releaseInfo.releaseNotes },
                    changelogCategories = groups,
                    changelogSourceStatus = if (matched.sourceStatus == ChangelogSourceStatus.DEFAULT) {
                        ChangelogSourceStatus.DEFAULT
                    } else {
                        sourceStatus
                    }
                )
            }

            // Try parsing the GitHub release body if changelog.json doesn't yet have this tag
            val structured = WhatsNewManager.parseStructuredReleaseNotes(releaseInfo.releaseNotes)
            if (!structured.isEmpty) {
                val groups = mutableListOf<ChangelogCategoryGroup>()
                if (structured.newFeatures.isNotEmpty()) {
                    groups.add(
                        ChangelogCategoryGroup(
                            category = "New Features",
                            items = structured.newFeatures.map { f ->
                                if (f.description.isNotBlank()) "${f.title}: ${f.description}" else f.title
                            }
                        )
                    )
                }
                val fixes = structured.bugFixes + structured.improvements
                if (fixes.isNotEmpty()) {
                    groups.add(
                        ChangelogCategoryGroup(
                            category = "Bug Fixes",
                            items = fixes.map { f ->
                                if (f.description.isNotBlank()) "${f.title}: ${f.description}" else f.title
                            }
                        )
                    )
                }
                return releaseInfo.copy(
                    releaseNotes = formatCategoriesToText(groups),
                    changelogCategories = groups,
                    changelogSourceStatus = ChangelogSourceStatus.LIVE
                )
            }

            // Guarantee default changelog — never empty or "No release notes provided."
            val defaultGroups = WhatsNewManager.buildDefaultCategoryGroups()
            return releaseInfo.copy(
                releaseNotes = formatCategoriesToText(defaultGroups),
                changelogCategories = defaultGroups,
                changelogSourceStatus = ChangelogSourceStatus.DEFAULT
            )
        }

        fun formatCategoriesToText(groups: List<ChangelogCategoryGroup>): String {
            return groups.joinToString("\n\n") { group ->
                val header = group.category
                val bullets = group.items.joinToString("\n") { "• $it" }
                "$header\n$bullets"
            }.trim()
        }
    }

    private val appContext = context.applicationContext

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun updatePrefs() = appContext.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Returns true if enough time (12 hours) has elapsed since the last automatic startup update check.
     * Manual user-triggered checks always bypass this cooldown.
     */
    fun shouldRunAutomaticCheck(nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastCheck = try {
            updatePrefs().getLong(KEY_LAST_AUTO_CHECK_MS, 0L)
        } catch (_: Exception) {
            0L
        }
        return lastCheck <= 0L || (nowMs - lastCheck) >= AUTO_CHECK_INTERVAL_MS
    }

    fun recordAutomaticCheck(nowMs: Long = System.currentTimeMillis()) {
        try {
            updatePrefs().edit().putLong(KEY_LAST_AUTO_CHECK_MS, nowMs).apply()
        } catch (_: Exception) {}
    }

    fun isUpdateVersionAcknowledged(versionOrTag: String): Boolean {
        val canonical = canonicalVersionKey(versionOrTag)
        if (canonical.isBlank()) return false
        return try {
            val saved = updatePrefs().getString(KEY_ACKNOWLEDGED_UPDATE_KEY, null)
            !saved.isNullOrBlank() && saved.equals(canonical, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    fun acknowledgeUpdateVersion(versionOrTag: String) {
        val canonical = canonicalVersionKey(versionOrTag)
        if (canonical.isBlank()) return
        try {
            updatePrefs().edit().putString(KEY_ACKNOWLEDGED_UPDATE_KEY, canonical).apply()
        } catch (_: Exception) {}
    }

    fun clearAcknowledgedUpdateVersion() {
        try {
            updatePrefs().edit().remove(KEY_ACKNOWLEDGED_UPDATE_KEY).apply()
        } catch (_: Exception) {}
    }

    /**
     * Fetches the unified dynamic `changelog.json` over HTTPS from GitHub raw content.
     * Falls back to GitHub Releases API only if `changelog.json` is unavailable (e.g. HTTP 404).
     */
    suspend fun fetchRemoteChangelog(
        changelogUrl: String = CHANGELOG_RAW_URL,
        fallbackReleasesUrl: String = RELEASES_LIST_URL,
        fallbackLatestStableUrl: String = LATEST_STABLE_API_URL,
        allowGitHubReleasesFallback: Boolean = true
    ): Result<List<StableReleaseNoteEntry>> = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        var primaryError: Exception? = null
        try {
            val request = Request.Builder()
                .url(changelogUrl)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "Ctecs-Android-App")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val bodyStr = response.body?.string().orEmpty()
                    val parsed = parseChangelogJson(
                        bodyStr = bodyStr,
                        fetchedAtMs = nowMs,
                        sourceStatus = ChangelogSourceStatus.LIVE
                    )
                    return@withContext Result.success(parsed)
                } else {
                    primaryError = Exception("Changelog server error: HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            primaryError = e
        }

        if (allowGitHubReleasesFallback) {
            val fallback = fetchStableReleaseHistory(
                maxPages = 1,
                releasesListBaseUrl = fallbackReleasesUrl,
                latestStableUrl = fallbackLatestStableUrl
            )
            if (fallback.isSuccess && fallback.getOrDefault(emptyList()).isNotEmpty()) {
                return@withContext fallback
            }
        }

        Result.failure(primaryError ?: Exception("Unable to fetch remote changelog"))
    }

    /**
     * Checks GitHub API for updates strictly matched to the app's channel:
     * - If Stable installed: queries and receives STABLE updates only.
     * - If Beta installed: queries and receives BETA updates only.
     */
    suspend fun checkForUpdate(
        targetChannel: AppReleaseChannel = AppReleaseChannel.current(),
        isManual: Boolean = true
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        try {
            if (!isManual) {
                recordAutomaticCheck()
            }
            val savedEtag = if (!isManual) {
                try { updatePrefs().getString(KEY_RELEASES_ETAG, null) } catch (_: Exception) { null }
            } else null

            // First attempt: Query releases list to find channel-specific release
            val requestBuilder = Request.Builder()
                .url(RELEASES_LIST_URL)
                .header("Accept", "application/vnd.github.v3+json")
                .header("User-Agent", "Ctecs-Android-App")
            if (!savedEtag.isNullOrBlank()) {
                requestBuilder.header("If-None-Match", savedEtag)
            }

            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (response.code == 304) {
                    val currentVersion = BuildConfig.VERSION_NAME
                    return@withContext Result.success(
                        AppReleaseInfo(
                            tagName = "v$currentVersion",
                            versionName = currentVersion,
                            releaseName = "Ctecs ${targetChannel.label} v$currentVersion",
                            releaseNotes = "No new ${targetChannel.label.lowercase()} updates currently available.",
                            publishedAt = "",
                            apkDownloadUrl = null,
                            apkSize = 0L,
                            htmlUrl = REPO_URL,
                            isUpdateAvailable = false,
                            channel = targetChannel.key,
                            isBeta = targetChannel == AppReleaseChannel.BETA
                        )
                    )
                }

                if (!response.isSuccessful) {
                    // If releases list failed, and target channel is STABLE, try fallback to latest stable endpoint
                    if (targetChannel == AppReleaseChannel.STABLE) {
                        return@withContext fetchLatestStableFallback()
                    }
                    return@withContext Result.failure(Exception("Update server error: HTTP ${response.code}"))
                }

                response.header("ETag")?.takeIf { it.isNotBlank() }?.let { etag ->
                    try { updatePrefs().edit().putString(KEY_RELEASES_ETAG, etag).apply() } catch (_: Exception) {}
                }

                val bodyStr = response.body?.string() ?: return@withContext Result.failure(Exception("Empty response body"))
                val releasesArray = org.json.JSONArray(bodyStr)

                var targetReleaseJson: JSONObject? = null

                for (i in 0 until releasesArray.length()) {
                    val rel = releasesArray.getJSONObject(i)
                    val isDraft = rel.optBoolean("draft", false)
                    if (isDraft) continue

                    val isPrerelease = rel.optBoolean("prerelease", false)
                    val tag = rel.optString("tag_name", "")
                    val name = rel.optString("name", "")
                    val tagOrNameIsBeta = tag.contains("beta", ignoreCase = true) || name.contains("beta", ignoreCase = true)

                    if (targetChannel == AppReleaseChannel.BETA) {
                        // Match Beta releases: prerelease flag or contains "beta"
                        if (isPrerelease || tagOrNameIsBeta) {
                            targetReleaseJson = rel
                            break
                        }
                    } else {
                        // Match Stable releases: strictly NOT prerelease and does NOT contain "beta"
                        if (!isPrerelease && !tagOrNameIsBeta) {
                            targetReleaseJson = rel
                            break
                        }
                    }
                }

                // Fallback for stable if not found in first page of releases
                if (targetReleaseJson == null && targetChannel == AppReleaseChannel.STABLE) {
                    val fallbackResult = fetchLatestStableFallback()
                    if (fallbackResult.isSuccess) {
                        return@withContext fallbackResult
                    }
                }

                if (targetReleaseJson == null) {
                    // No releases yet in this specific channel
                    val currentVersion = BuildConfig.VERSION_NAME
                    return@withContext Result.success(
                        AppReleaseInfo(
                            tagName = "v$currentVersion",
                            versionName = currentVersion,
                            releaseName = "Ctecs ${targetChannel.label} v$currentVersion",
                            releaseNotes = "No new ${targetChannel.label.lowercase()} updates currently available.",
                            publishedAt = "",
                            apkDownloadUrl = null,
                            apkSize = 0L,
                            htmlUrl = REPO_URL,
                            isUpdateAvailable = false,
                            channel = targetChannel.key,
                            isBeta = targetChannel == AppReleaseChannel.BETA
                        )
                    )
                }

                val tagName = targetReleaseJson.optString("tag_name", "")
                val cleanRemoteVersion = tagName.removePrefix("v").trim()
                val releaseName = targetReleaseJson.optString("name", "Ctecs $tagName")
                val releaseNotes = targetReleaseJson.optString("body", "No release notes provided.")
                val publishedAt = targetReleaseJson.optString("published_at", "")
                val htmlUrl = targetReleaseJson.optString("html_url", REPO_URL)

                // Look for matching APK in assets array
                var apkUrl: String? = null
                var apkSize = 0L
                val assetsArray = targetReleaseJson.optJSONArray("assets")
                if (assetsArray != null) {
                    // First try to find APK matching channel name, else first .apk
                    var fallbackApkUrl: String? = null
                    var fallbackApkSize = 0L

                    for (i in 0 until assetsArray.length()) {
                        val asset = assetsArray.getJSONObject(i)
                        val assetName = asset.optString("name", "")
                        if (assetName.endsWith(".apk", ignoreCase = true)) {
                            val isBetaAsset = assetName.contains("beta", ignoreCase = true)
                            if (targetChannel == AppReleaseChannel.BETA && isBetaAsset) {
                                apkUrl = asset.optString("browser_download_url")
                                apkSize = asset.optLong("size", 0L)
                                break
                            } else if (targetChannel == AppReleaseChannel.STABLE && !isBetaAsset) {
                                apkUrl = asset.optString("browser_download_url")
                                apkSize = asset.optLong("size", 0L)
                                break
                            }
                            if (fallbackApkUrl == null) {
                                fallbackApkUrl = asset.optString("browser_download_url")
                                fallbackApkSize = asset.optLong("size", 0L)
                            }
                        }
                    }
                    if (apkUrl == null) {
                        apkUrl = fallbackApkUrl
                        apkSize = fallbackApkSize
                    }
                }

                val currentVersion = BuildConfig.VERSION_NAME
                val isUpdateAvailable = isNewerVersion(cleanRemoteVersion, currentVersion)

                val releaseInfo = AppReleaseInfo(
                    tagName = tagName,
                    versionName = cleanRemoteVersion,
                    releaseName = releaseName,
                    releaseNotes = releaseNotes,
                    publishedAt = publishedAt,
                    apkDownloadUrl = apkUrl,
                    apkSize = apkSize,
                    htmlUrl = htmlUrl,
                    isUpdateAvailable = isUpdateAvailable,
                    channel = targetChannel.key,
                    isBeta = targetChannel == AppReleaseChannel.BETA
                )

                Result.success(releaseInfo)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchLatestStableFallback(): Result<AppReleaseInfo> {
        return try {
            val request = Request.Builder()
                .url(LATEST_STABLE_API_URL)
                .header("Accept", "application/vnd.github.v3+json")
                .header("User-Agent", "Ctecs-Android-App")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return Result.failure(Exception("Update server error: HTTP ${response.code}"))
                }

                val bodyStr = response.body?.string() ?: return Result.failure(Exception("Empty response body"))
                val json = JSONObject(bodyStr)

                val tagName = json.optString("tag_name", "")
                val cleanRemoteVersion = tagName.removePrefix("v").trim()
                val releaseName = json.optString("name", "Ctecs $tagName")
                val releaseNotes = json.optString("body", "No release notes provided.")
                val publishedAt = json.optString("published_at", "")
                val htmlUrl = json.optString("html_url", REPO_URL)

                var apkUrl: String? = null
                var apkSize = 0L
                val assetsArray = json.optJSONArray("assets")
                if (assetsArray != null) {
                    for (i in 0 until assetsArray.length()) {
                        val asset = assetsArray.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url")
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }

                val currentVersion = BuildConfig.VERSION_NAME
                val isUpdateAvailable = isNewerVersion(cleanRemoteVersion, currentVersion)

                Result.success(
                    AppReleaseInfo(
                        tagName = tagName,
                        versionName = cleanRemoteVersion,
                        releaseName = releaseName,
                        releaseNotes = releaseNotes,
                        publishedAt = publishedAt,
                        apkDownloadUrl = apkUrl,
                        apkSize = apkSize,
                        htmlUrl = htmlUrl,
                        isUpdateAvailable = isUpdateAvailable,
                        channel = "stable",
                        isBeta = false
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches version-wise release notes for every Stable release from the official GitHub source.
     * Supports paginated releases list with automatic fallback to the /releases/latest endpoint.
     */
    suspend fun fetchStableReleaseHistory(
        maxPages: Int = 2,
        releasesListBaseUrl: String = RELEASES_LIST_URL,
        latestStableUrl: String = LATEST_STABLE_API_URL
    ): Result<List<StableReleaseNoteEntry>> = withContext(Dispatchers.IO) {
        try {
            val collected = mutableListOf<StableReleaseNoteEntry>()
            val seenKeys = mutableSetOf<String>()
            val nowMs = System.currentTimeMillis()
            var lastError: Exception? = null

            val totalPages = maxPages.coerceIn(1, 5)
            for (page in 1..totalPages) {
                val pagedUrl = if (page == 1 && !releasesListBaseUrl.contains("page=")) {
                    releasesListBaseUrl
                } else {
                    val separator = if (releasesListBaseUrl.contains("?")) "&" else "?"
                    "${releasesListBaseUrl}${separator}page=$page"
                }

                val request = Request.Builder()
                    .url(pagedUrl)
                    .header("Accept", "application/vnd.github.v3+json")
                    .header("User-Agent", "Ctecs-Android-App")
                    .build()

                var shouldStopPaging = false
                try {
                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            lastError = Exception("Release notes server error: HTTP ${response.code}")
                            shouldStopPaging = true
                            return@use
                        }
                        val bodyStr = response.body?.string().orEmpty()
                        if (bodyStr.isBlank()) {
                            shouldStopPaging = true
                            return@use
                        }

                        val arr = JSONArray(bodyStr)
                        if (arr.length() == 0) {
                            shouldStopPaging = true
                            return@use
                        }
                        val pageEntries = parseStableReleasesJson(bodyStr, fetchedAtMs = nowMs)
                        for (entry in pageEntries) {
                            val key = canonicalVersionKey(entry.versionName).ifBlank {
                                entry.versionName.lowercase(Locale.ROOT)
                            }
                            if (seenKeys.add(key)) {
                                collected.add(entry)
                            }
                        }
                        if (arr.length() < 30 || collected.size >= WhatsNewManager.MAX_STABLE_RELEASES) {
                            shouldStopPaging = true
                        }
                    }
                } catch (e: Exception) {
                    lastError = e
                    break
                }
                if (shouldStopPaging) break
            }

            if (collected.isEmpty()) {
                val latestFallback = fetchLatestStableEntryDirect(latestStableUrl, nowMs)
                if (latestFallback != null) {
                    collected.add(latestFallback)
                } else if (lastError != null) {
                    return@withContext Result.failure(lastError!!)
                }
            }

            val sorted = collected
                .sortedWith { a, b ->
                    val cmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
                    if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
                }
                .take(WhatsNewManager.MAX_STABLE_RELEASES)
            Result.success(sorted)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchLatestStableEntryDirect(
        latestStableUrl: String,
        fetchedAtMs: Long = System.currentTimeMillis()
    ): StableReleaseNoteEntry? {
        return try {
            val request = Request.Builder()
                .url(latestStableUrl)
                .header("Accept", "application/vnd.github.v3+json")
                .header("User-Agent", "Ctecs-Android-App")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bodyStr = response.body?.string() ?: return null
                parseSingleStableReleaseJson(bodyStr, fetchedAtMs)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Downloads APK with progress reporting and triggers installation.
     */
    suspend fun downloadApk(
        downloadUrl: String,
        targetFileName: String,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "Ctecs-Android-App")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Download failed: HTTP ${response.code}"))
                }

                val responseBody = response.body ?: return@withContext Result.failure(Exception("Empty download stream"))
                val totalBytes = responseBody.contentLength()

                val downloadDir = File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "updates").apply { mkdirs() }
                val apkFile = File(downloadDir, targetFileName)

                responseBody.byteStream().use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buffer = ByteArray(8 * 1024)
                        var bytesRead: Int
                        var totalRead = 0L

                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            totalRead += bytesRead
                            if (totalBytes > 0) {
                                val progress = (totalRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                onProgress(progress)
                            }
                        }
                        output.flush()
                    }
                }

                Result.success(apkFile)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Triggers package installer intent for the downloaded APK.
     */
    fun installApk(apkFile: File) {
        if (!apkFile.exists()) return

        // On Android 8.0+ check package install permission
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                // Proceed to launch install intent as well
            }
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }


}
