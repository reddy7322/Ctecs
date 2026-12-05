package com.example.update

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.updateDataStore by preferencesDataStore(name = "ctecs_update_prefs")

class WhatsNewManager(private val context: Context) {

    companion object {
        private val KEY_LAST_SEEN_VERSION = stringPreferencesKey("last_seen_version")

        data class ReleaseChangelogEntry(
            val versionName: String,
            val releaseDate: String,
            val channel: AppReleaseChannel,
            val highlights: List<WhatsNewFeature>
        )

        val SIMPLIFIED_FEATURES = listOf(
            WhatsNewFeature(
                title = "Improved app stability and performance.",
                description = "",
                category = "IMPROVEMENT"
            ),
            WhatsNewFeature(
                title = "Fixed chainage display issues.",
                description = "",
                category = "FIX"
            ),
            WhatsNewFeature(
                title = "Improved Project Management and navigation.",
                description = "",
                category = "IMPROVEMENT"
            ),
            WhatsNewFeature(
                title = "Simplified Settings interface.",
                description = "",
                category = "IMPROVEMENT"
            ),
            WhatsNewFeature(
                title = "General bug fixes and optimizations.",
                description = "",
                category = "FIX"
            )
        )

        val DEFAULT_FEATURES = listOf(
            WhatsNewFeature(
                title = "Automatic Highway Chainage",
                description = "Real-time live chainage calculation with high precision interpolation.",
                category = "FEATURE"
            ),
            WhatsNewFeature(
                title = "Offline Highway Alignment",
                description = "Full offline support for KML, GeoJSON, and CSV survey alignments.",
                category = "FEATURE"
            )
        )

        val STABLE_CHANGELOG_HISTORY = listOf(
            ReleaseChangelogEntry(
                versionName = "1.0.17",
                releaseDate = "29 Nov 2026",
                channel = AppReleaseChannel.STABLE,
                highlights = listOf(
                    WhatsNewFeature(
                        title = "Smart Chainage Priority & Calibration",
                        description = "Prioritizes verified calibrations cleanly over source KMZ/KML alignments with strict project isolation.",
                        category = "ACCURACY"
                    ),
                    WhatsNewFeature(
                        title = "Faster Alignment Matching & Lower Memory Use",
                        description = "Upgraded polyline lookup to binary search, memoized alignment fingerprints, and shared network pooling.",
                        category = "PERFORMANCE"
                    ),
                    WhatsNewFeature(
                        title = "Telegram-Style Public & Private Chat",
                        description = "Streamlined entry, replies, attachments, message management, and dynamic Admin controls.",
                        category = "FEATURE"
                    ),
                    WhatsNewFeature(
                        title = "Video Audio Preservation & Reliability Fixes",
                        description = "Removed unused voice modules while preserving camera video audio, XML whitespace tolerance, and offline stability.",
                        category = "FIX"
                    )
                )
            ),
            ReleaseChangelogEntry(
                versionName = "1.0.16",
                releaseDate = "30 Oct 2026",
                channel = AppReleaseChannel.STABLE,
                highlights = listOf(
                    WhatsNewFeature(
                        title = "Validated Survey Camera & Metadata Overlay",
                        description = "Accurate GPS, chainage, side lock, and project metadata burn-in across photos and videos.",
                        category = "FEATURE"
                    ),
                    WhatsNewFeature(
                        title = "Centralized Project Management",
                        description = "Unified project switching, route locking, and backup/restore settings.",
                        category = "IMPROVEMENT"
                    )
                )
            )
        )

        val BETA_CHANGELOG_HISTORY = listOf(
            ReleaseChangelogEntry(
                versionName = "1.0.17-beta.1",
                releaseDate = "29 Nov 2026",
                channel = AppReleaseChannel.BETA,
                highlights = listOf(
                    WhatsNewFeature(
                        title = "Pre-Release Chainage Coordination Engine",
                        description = "Strict Priority 1 verified calibration coordination with fast binary-search KMZ/KML interpolation.",
                        category = "ACCURACY"
                    ),
                    WhatsNewFeature(
                        title = "Shared Network Pooling & Cache Controls",
                        description = "Consolidated HTTP connection pooling and automatic memory trimming under background pressure.",
                        category = "PERFORMANCE"
                    ),
                    WhatsNewFeature(
                        title = "Security & Privacy Hardening",
                        description = "Zero-permission media picking, strict server error sanitization, and rate-limit protections.",
                        category = "FIX"
                    )
                )
            ),
            ReleaseChangelogEntry(
                versionName = "1.0.16-beta.5",
                releaseDate = "30 Oct 2026",
                channel = AppReleaseChannel.BETA,
                highlights = listOf(
                    WhatsNewFeature(
                        title = "Real-Time Video Overlay & Custom Branding",
                        description = "Dynamic chainage interpolation, custom project logo placement, and camera video audio toggle.",
                        category = "FEATURE"
                    )
                )
            )
        )

        fun getChangelogHistoryForChannel(channel: AppReleaseChannel): List<ReleaseChangelogEntry> =
            if (channel == AppReleaseChannel.BETA) BETA_CHANGELOG_HISTORY else STABLE_CHANGELOG_HISTORY

        fun getLatestFeaturesForChannel(channel: AppReleaseChannel): List<WhatsNewFeature> =
            getChangelogHistoryForChannel(channel).firstOrNull()?.highlights ?: SIMPLIFIED_FEATURES

        fun getLatestReleaseDateForChannel(channel: AppReleaseChannel): String =
            getChangelogHistoryForChannel(channel).firstOrNull()?.releaseDate ?: "Latest"

        fun getPreviousReleasesForChannel(
            channel: AppReleaseChannel,
            excludeVersionName: String? = null
        ): List<ReleaseChangelogEntry> {
            val history = getChangelogHistoryForChannel(channel)
            val cleanExclude = excludeVersionName?.trim()?.removePrefix("v")
            val filtered = if (!cleanExclude.isNullOrBlank()) {
                history.filterNot { it.versionName.equals(cleanExclude, ignoreCase = true) }
            } else {
                history.drop(1)
            }
            return if (filtered.isNotEmpty()) filtered else history.drop(1)
        }

        /**
         * Parses release notes markdown into structured features with graceful fallback.
         */
        fun parseReleaseNotesToFeatures(notes: String): List<WhatsNewFeature> {
            val sanitized = ReleaseNotesSanitizer.sanitize(notes, fallback = "")
            if (sanitized.isBlank()) return DEFAULT_FEATURES

            val lines = sanitized.lines()
            val parsed = mutableListOf<WhatsNewFeature>()

            for (rawLine in lines) {
                val line = rawLine.trim()
                if (!line.startsWith("-") && !line.startsWith("*") && !line.startsWith("•")) continue
                val content = line.removePrefix("-").removePrefix("*").removePrefix("•").trim()
                if (content.isBlank() || ReleaseNotesSanitizer.containsGitHubLink(content)) continue

                val boldRegex = Regex("""\*\*(.+?)\*\*:\s*(.*)""")
                val boldMatch = boldRegex.find(content)

                if (boldMatch != null) {
                    val title = boldMatch.groupValues[1].trim()
                    val desc = boldMatch.groupValues[2].trim()
                    if (title.isNotBlank()) {
                        parsed.add(
                            WhatsNewFeature(
                                title = title,
                                description = desc,
                                category = if (title.contains("Fix", ignoreCase = true) || title.contains("Bug", ignoreCase = true)) "FIX" else "FEATURE"
                            )
                        )
                    }
                } else if (content.contains(":")) {
                    val idx = content.indexOf(":")
                    val title = content.substring(0, idx).replace("*", "").trim()
                    val desc = content.substring(idx + 1).trim()
                    if (title.isNotBlank()) {
                        parsed.add(
                            WhatsNewFeature(
                                title = title,
                                description = desc,
                                category = if (title.contains("Fix", ignoreCase = true) || title.contains("Bug", ignoreCase = true)) "FIX" else "FEATURE"
                            )
                        )
                    }
                } else {
                    val cleanText = content.replace("**", "").replace("*", "").trim()
                    if (cleanText.isNotBlank()) {
                        parsed.add(
                            WhatsNewFeature(
                                title = cleanText,
                                description = "",
                                category = if (cleanText.contains("Fix", ignoreCase = true) || cleanText.contains("Bug", ignoreCase = true)) "FIX" else "IMPROVEMENT"
                            )
                        )
                    }
                }
            }

            return if (parsed.isNotEmpty()) parsed else DEFAULT_FEATURES
        }
    }

    val lastSeenVersionFlow: Flow<String?> = context.updateDataStore.data.map { prefs ->
        prefs[KEY_LAST_SEEN_VERSION]
    }

    suspend fun shouldShowWhatsNewOnLaunch(): Boolean {
        val lastSeen = lastSeenVersionFlow.first()
        val currentVersion = BuildConfig.VERSION_NAME
        return lastSeen == null || lastSeen != currentVersion
    }

    suspend fun markCurrentVersionAsSeen() {
        context.updateDataStore.edit { prefs ->
            prefs[KEY_LAST_SEEN_VERSION] = BuildConfig.VERSION_NAME
        }
    }

    fun parseReleaseNotes(notes: String): List<WhatsNewFeature> = parseReleaseNotesToFeatures(notes)
    fun parseReleaseNotesToFeatures(notes: String): List<WhatsNewFeature> = Companion.parseReleaseNotesToFeatures(notes)
}
