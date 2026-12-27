package com.example.update

import java.util.Locale

/**
 * Pure-Kotlin builder for dynamic CTECS **stable** release WhatsApp announcements.
 *
 * Strictly enforces:
 * - Only stable releases are eligible (beta, dev, prerelease return null).
 * - Uses genuine user-facing release notes only (never invents features/fixes).
 * - Omits empty sections (`What's New`, `Improvements`, `Fixes`).
 * - Strips APK links, download URLs, hashes, build numbers, commit SHAs, PR refs,
 *   workflow logs, and internal developer lines.
 * - Always places the `💡 Smart Suggestion` block at the bottom.
 */
object WhatsAppUpdateAnnouncementBuilder {

    const val SMART_SUGGESTION_INSTRUCTION =
        "Go to Settings → Check Update → Download and Install to get the latest version."
    const val CLOSING_LINE = "Enjoy the improved CTECS experience!"

    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val APK_REF_REGEX = Regex("""\b[\w.\-]+\.apk\b""", RegexOption.IGNORE_CASE)
    private val SHA_LABEL_REGEX = Regex("""\bsha-?256\b\s*[:=]?\s*[0-9a-fA-F]{8,}""", RegexOption.IGNORE_CASE)
    private val HEX_HASH_REGEX = Regex("""\b[0-9a-fA-F]{16,64}\b""")
    private val SHORT_COMMIT_PAREN_REGEX = Regex("""\s*[\(\[]\s*(?:#\d+|[0-9a-fA-F]{7,40})\s*[\)\]]""")
    private val COMMIT_REF_REGEX = Regex("""\b(?:commit|sha|build(?:\s+number|\s+code)?|version\s*code)\s*[:=#]?\s*[0-9a-fA-F]{5,40}\b""", RegexOption.IGNORE_CASE)
    private val PR_SUFFIX_REGEX = Regex("""\s+(?:in\s+#\d+|by\s+@[A-Za-z0-9_\-]+(?:\s+in\s+\S*)?)""", RegexOption.IGNORE_CASE)
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)\]\([^)]+\)""")
    private val CONVENTIONAL_PREFIX_REGEX = Regex(
        """^(?:feat|feature|fix|fixed|bugfix|hotfix|perf|improve|improved|enhancement|refactor|ui|ux|update)(?:\([^)]*\))?:\s*""",
        RegexOption.IGNORE_CASE
    )
    private val BULLET_PREFIX_REGEX = Regex("""^(?:[-*•]+|\d+[.)])\s+""")
    private val INTERNAL_NOISE_REGEX = Regex(
        """^(?:chore|ci|build|style|test|tests|docs|workflow|release-please|merge\s+pull\s+request|merge\s+branch|revert|bump|co-authored-by:|signed-off-by:|github\s+actions)\b.*""",
        RegexOption.IGNORE_CASE
    )
    private val TECHNICAL_LINE_REGEX = Regex(
        """(?:\bsha-?256\b|\.github/workflows|\bgradlew\b|\bkeystore\b|\bapk\s+(?:size|hash|url|checksum|file)\b|\bdownload\s+link\b|\bversion\s*code\b|\bcommit\s+id\b|\bworkflow\s+log\b|\bactions/runs\b)""",
        RegexOption.IGNORE_CASE
    )
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    data class AnnouncementNotes(
        val newFeatures: List<String> = emptyList(),
        val improvements: List<String> = emptyList(),
        val fixes: List<String> = emptyList()
    )

    /**
     * Builds the dynamic announcement for an [AppReleaseInfo], returning `null`
     * if the release is not a verified stable release (e.g., beta, dev, or prerelease).
     */
    fun buildFromReleaseInfo(releaseInfo: AppReleaseInfo): String? {
        if (!isStableRelease(releaseInfo)) return null
        val version = normalizeDisplayVersion(releaseInfo.versionName.ifBlank { releaseInfo.tagName })
        if (version.isBlank()) return null

        val notes = extractNotes(releaseInfo.changelogCategories, releaseInfo.releaseNotes)
        return buildAnnouncement(
            versionName = version,
            newFeatures = notes.newFeatures,
            improvements = notes.improvements,
            fixes = notes.fixes
        )
    }

    /**
     * Returns true strictly for stable, non-prerelease releases.
     */
    fun isStableRelease(releaseInfo: AppReleaseInfo): Boolean {
        val channel = releaseInfo.channel.trim().lowercase(Locale.ROOT)
        val versionLower = releaseInfo.versionName.lowercase(Locale.ROOT)
        val tagLower = releaseInfo.tagName.lowercase(Locale.ROOT)
        return !releaseInfo.isBeta &&
            !releaseInfo.isPrerelease &&
            channel == "stable" &&
            !versionLower.contains("beta") &&
            !versionLower.contains("alpha") &&
            !versionLower.contains("dev") &&
            !versionLower.contains("rc") &&
            !tagLower.contains("beta") &&
            !tagLower.contains("alpha") &&
            !tagLower.contains("dev")
    }

    /**
     * Generates the exact requested WhatsApp announcement string.
     * Omits empty sections automatically.
     */
    fun buildAnnouncement(
        versionName: String,
        newFeatures: List<String>,
        improvements: List<String>,
        fixes: List<String>
    ): String {
        val cleanVersion = normalizeDisplayVersion(versionName)
        val cleanFeatures = sanitizeItems(newFeatures)
        val cleanImprovements = sanitizeItems(improvements)
        val cleanFixes = sanitizeItems(fixes)

        return buildString {
            append("New Update Available! 🎉\n\n")
            append("CTECS V. ")
            append(cleanVersion)

            if (cleanFeatures.isNotEmpty()) {
                append("\n\nWhat's New\n")
                cleanFeatures.forEach { item ->
                    append("• ").append(item).append('\n')
                }
                trimTrailingNewline(this)
            }

            if (cleanImprovements.isNotEmpty()) {
                append("\n\nImprovements\n")
                cleanImprovements.forEach { item ->
                    append("• ").append(item).append('\n')
                }
                trimTrailingNewline(this)
            }

            if (cleanFixes.isNotEmpty()) {
                append("\n\nFixes\n")
                cleanFixes.forEach { item ->
                    append("• ").append(item).append('\n')
                }
                trimTrailingNewline(this)
            }

            append("\n\n💡 Smart Suggestion\n\n")
            append(SMART_SUGGESTION_INSTRUCTION)
            append("\n\n")
            append(CLOSING_LINE)
        }
    }

    /**
     * Extracts categorized user-facing items from changelog categories first,
     * falling back to raw release note lines when structured categories are absent.
     */
    fun extractNotes(
        categories: List<ChangelogCategoryGroup>,
        rawReleaseNotes: String = ""
    ): AnnouncementNotes {
        val features = mutableListOf<String>()
        val improvements = mutableListOf<String>()
        val fixes = mutableListOf<String>()

        if (categories.isNotEmpty()) {
            for (group in categories) {
                val target = classifyCategoryHeading(group.category)
                group.items.forEach { rawItem ->
                    val cleaned = sanitizeSingleLine(rawItem) ?: return@forEach
                    when (target) {
                        SectionKind.FEATURES -> features.add(cleaned)
                        SectionKind.IMPROVEMENTS -> improvements.add(cleaned)
                        SectionKind.FIXES -> fixes.add(cleaned)
                        SectionKind.SKIP -> return@forEach
                        null -> classifyItemLine(cleaned, features, improvements, fixes)
                    }
                }
            }
        } else if (rawReleaseNotes.isNotBlank()) {
            var currentSection: SectionKind? = null
            rawReleaseNotes.lines().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isBlank()) return@forEach
                val strippedHeading = trimmed.removePrefix("#").trim('#', '*', ':', ' ')
                if (trimmed.startsWith("#") || (trimmed.endsWith(":") && trimmed.length < 40)) {
                    val headingKind = classifyCategoryHeading(strippedHeading)
                    if (headingKind != null) {
                        currentSection = headingKind
                        return@forEach
                    }
                    if (strippedHeading.contains("download", ignoreCase = true) ||
                        strippedHeading.contains("checksum", ignoreCase = true) ||
                        strippedHeading.contains("metadata", ignoreCase = true) ||
                        strippedHeading.contains("artifact", ignoreCase = true) ||
                        strippedHeading.contains("build info", ignoreCase = true)
                    ) {
                        currentSection = SectionKind.SKIP
                        return@forEach
                    }
                }
                if (currentSection == SectionKind.SKIP) return@forEach
                val cleaned = sanitizeSingleLine(trimmed) ?: return@forEach
                when (currentSection) {
                    SectionKind.FEATURES -> features.add(cleaned)
                    SectionKind.IMPROVEMENTS -> improvements.add(cleaned)
                    SectionKind.FIXES -> fixes.add(cleaned)
                    else -> classifyItemLine(cleaned, features, improvements, fixes)
                }
            }
        }

        return AnnouncementNotes(
            newFeatures = features.distinct(),
            improvements = improvements.distinct(),
            fixes = fixes.distinct()
        )
    }

    internal fun normalizeDisplayVersion(raw: String): String {
        return raw.trim()
            .removePrefix("CTECS")
            .removePrefix("ctecs")
            .trim()
            .removePrefix("V.")
            .removePrefix("v.")
            .removePrefix("V")
            .removePrefix("v")
            .trim()
    }

    private enum class SectionKind {
        FEATURES,
        IMPROVEMENTS,
        FIXES,
        SKIP
    }

    private fun classifyCategoryHeading(heading: String): SectionKind? {
        val lower = heading.trim().lowercase(Locale.ROOT)
        return when {
            lower.contains("fix") || lower.contains("bug") || lower.contains("patch") -> SectionKind.FIXES
            lower.contains("improv") || lower.contains("enhanc") || lower.contains("optim") ||
                lower.contains("ui/ux") || lower.contains("ui ") || lower.contains("perf") -> SectionKind.IMPROVEMENTS
            lower.contains("new feature") || lower.contains("feature") || lower.contains("added") ||
                lower.contains("what's new") || lower.contains("whats new") -> SectionKind.FEATURES
            else -> null
        }
    }

    private fun classifyItemLine(
        cleaned: String,
        features: MutableList<String>,
        improvements: MutableList<String>,
        fixes: MutableList<String>
    ) {
        val lower = cleaned.lowercase(Locale.ROOT)
        when {
            lower.startsWith("fix") || lower.contains("fixed ") || lower.contains("resolved ") ||
                lower.contains("bug") || lower.contains("crash") -> fixes.add(cleaned)
            lower.startsWith("improv") || lower.startsWith("enhanc") || lower.startsWith("optim") ||
                lower.startsWith("refin") || lower.startsWith("updat") || lower.startsWith("redesign") ||
                lower.startsWith("compact") || lower.startsWith("streamlin") || lower.startsWith("better ") -> improvements.add(cleaned)
            else -> features.add(cleaned)
        }
    }

    private fun sanitizeItems(items: List<String>): List<String> {
        return items.mapNotNull { sanitizeSingleLine(it) }.distinct()
    }

    internal fun sanitizeSingleLine(raw: String): String? {
        var text = raw.trim()
        if (text.isBlank()) return null

        // Drop obvious internal/technical/CI lines before stripping tokens
        if (INTERNAL_NOISE_REGEX.containsMatchIn(text)) return null
        if (TECHNICAL_LINE_REGEX.containsMatchIn(text)) return null

        // Replace markdown links with readable label only (drops URLs)
        text = MARKDOWN_LINK_REGEX.replace(text, "$1")
        // Remove raw URLs, APK filenames, SHA/hash strings, PR/commit markers
        text = URL_REGEX.replace(text, "")
        text = APK_REF_REGEX.replace(text, "")
        text = SHA_LABEL_REGEX.replace(text, "")
        text = HEX_HASH_REGEX.replace(text, "")
        text = SHORT_COMMIT_PAREN_REGEX.replace(text, "")
        text = COMMIT_REF_REGEX.replace(text, "")
        text = PR_SUFFIX_REGEX.replace(text, "")

        // Remove leading bullets / markdown emphasis / conventional commit prefixes
        text = BULLET_PREFIX_REGEX.replace(text, "")
        text = text.replace("**", "").replace("__", "").replace("`", "")
        text = CONVENTIONAL_PREFIX_REGEX.replace(text, "")
        text = MULTI_SPACE_REGEX.replace(text, " ").trim().trim('-', '–', '—', ':', ';', ',')

        // Reject lines that became empty, too short, or still resemble build metadata
        if (text.length < 4) return null
        if (INTERNAL_NOISE_REGEX.containsMatchIn(text)) return null
        if (text.matches(Regex("""^v?\d+(?:\.\d+)+(?:\s*\(\d+\))?$""", RegexOption.IGNORE_CASE))) return null
        if (text.equals("Full Changelog", ignoreCase = true)) return null
        if (text.startsWith("Full Changelog", ignoreCase = true)) return null

        // Capitalize first character cleanly for user-facing readability
        return text.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
        }
    }

    private fun trimTrailingNewline(sb: StringBuilder) {
        if (sb.isNotEmpty() && sb[sb.length - 1] == '\n') {
            sb.deleteCharAt(sb.length - 1)
        }
    }
}
