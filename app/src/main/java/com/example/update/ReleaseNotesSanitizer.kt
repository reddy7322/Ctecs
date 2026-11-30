package com.example.update

/**
 * Sanitizes GitHub release notes and changelogs for user-facing CTECS UI & notifications.
 * Strictly strips all GitHub repository links, compare URLs, pull request links, commit links,
 * and raw URLs so only clean, user-friendly update notes are ever shown inside the app.
 */
object ReleaseNotesSanitizer {

    const val DEFAULT_CLEAN_NOTES = "New improvements, stability enhancements, and bug fixes are ready."

    private val FULL_CHANGELOG_LINE_REGEX = Regex(
        pattern = """(?i)^\s*[*_#>\-\s]*full\s+changelog[*_:\s].*$"""
    )
    private val MARKDOWN_LINK_REGEX = Regex(
        pattern = """\[([^\]]+)\]\(\s*(https?://[^)\s]+|[^)\s]*github\.com[^)\s]*)\s*\)""",
        option = RegexOption.IGNORE_CASE
    )
    private val RAW_URL_REGEX = Regex(
        pattern = """https?://[^\s)\]>]+""",
        option = RegexOption.IGNORE_CASE
    )
    private val BARE_GITHUB_REGEX = Regex(
        pattern = """(?i)\b(?:www\.)?(?:api\.)?github\.com/[^\s)\]>]+|\braw\.githubusercontent\.com/[^\s)\]>]+"""
    )
    private val BARE_PROVIDER_REGEX = Regex(
        pattern = """(?i)\bsupabase(?:\.co)?\b"""
    )
    private val TRAILING_PR_ATTRIBUTION_REGEX = Regex(
        pattern = """(?i)\s+by\s+@[\w\-]+\s*(?:in\s*)?$"""
    )
    private val TRAILING_IN_REGEX = Regex(
        pattern = """(?i)\s+in\s*$"""
    )
    private val EMPTY_PARENS_REGEX = Regex("""\(\s*\)""")
    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")

    /**
     * Returns clean, user-friendly release notes with all GitHub URLs and raw web links removed.
     */
    fun sanitize(rawNotes: String?, fallback: String = DEFAULT_CLEAN_NOTES): String {
        if (rawNotes.isNullOrBlank()) return fallback

        val cleanedLines = mutableListOf<String>()
        for (rawLine in rawNotes.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                if (cleanedLines.isNotEmpty() && cleanedLines.last().isNotEmpty()) {
                    cleanedLines.add("")
                }
                continue
            }

            // Drop GitHub auto-generated "Full Changelog" compare lines completely
            if (FULL_CHANGELOG_LINE_REGEX.matches(trimmed)) continue

            // Strip markdown links, keeping readable anchor text only when it is not itself a URL or GitHub ref
            var line = MARKDOWN_LINK_REGEX.replace(trimmed) { match ->
                val label = match.groupValues[1].trim()
                val looksLikeUrlOrRef = label.startsWith("http", ignoreCase = true) ||
                    label.contains("github.com", ignoreCase = true) ||
                    label.startsWith("#") ||
                    label.contains("...")
                if (looksLikeUrlOrRef) "" else label
            }

            // Strip all raw URLs and bare github.com references
            line = RAW_URL_REGEX.replace(line, "")
            line = BARE_GITHUB_REGEX.replace(line, "")
            line = BARE_PROVIDER_REGEX.replace(line, "cloud")

            // Clean up dangling GitHub PR attributions like "by @user in " or empty "()"
            line = EMPTY_PARENS_REGEX.replace(line, "")
            line = TRAILING_PR_ATTRIBUTION_REGEX.replace(line, "")
            line = TRAILING_IN_REGEX.replace(line, "")
            line = MULTI_SPACE_REGEX.replace(line, " ").trim()

            // Remove orphan list markers or empty headings after URL stripping
            val strippedCheck = line.trimStart('-', '*', '•', '#', '>').trim()
            if (strippedCheck.isEmpty()) continue
            if (strippedCheck.equals("What's Changed", ignoreCase = true) ||
                strippedCheck.equals("New Contributors", ignoreCase = true)
            ) {
                continue
            }

            cleanedLines.add(line)
        }

        while (cleanedLines.isNotEmpty() && cleanedLines.last().isEmpty()) {
            cleanedLines.removeAt(cleanedLines.lastIndex)
        }

        val joined = cleanedLines.joinToString("\n").trim()
        return joined.ifBlank { fallback }
    }

    /**
     * Produces a short single-line message suitable for Android device update notifications.
     */
    fun shortNotificationSummary(rawNotes: String?, maxChars: Int = 110): String {
        val clean = sanitize(rawNotes)
        val candidate = clean.lines()
            .map { line ->
                line.trim()
                    .trimStart('-', '*', '•', '#', '>')
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "")
                    .trim()
            }
            .firstOrNull { it.length >= 6 }
            ?: DEFAULT_CLEAN_NOTES

        return if (candidate.length <= maxChars) {
            candidate
        } else {
            candidate.take((maxChars - 1).coerceAtLeast(1)).trimEnd() + "…"
        }
    }

    /**
     * Returns true if [text] contains any GitHub URL or raw web link.
     */
    fun containsGitHubLink(text: String): Boolean {
        return RAW_URL_REGEX.containsMatchIn(text) || BARE_GITHUB_REGEX.containsMatchIn(text)
    }
}
