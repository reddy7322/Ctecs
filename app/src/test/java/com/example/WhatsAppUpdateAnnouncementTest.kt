package com.example

import com.example.update.AppReleaseInfo
import com.example.update.ChangelogCategoryGroup
import com.example.update.WhatsAppUpdateAnnouncementBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppUpdateAnnouncementTest {

    @Test
    fun buildAnnouncement_matchesExactTemplateWithAllSections() {
        val message = WhatsAppUpdateAnnouncementBuilder.buildAnnouncement(
            versionName = "v1.0.46",
            newFeatures = listOf("Ultra-compact Projects layout"),
            improvements = listOf("Faster highway alignment loading"),
            fixes = listOf("Resolved calibration popup refresh issue")
        )

        val expected = """
            New Update Available! 🎉

            CTECS V. 1.0.46

            What's New
            • Ultra-compact Projects layout

            Improvements
            • Faster highway alignment loading

            Fixes
            • Resolved calibration popup refresh issue

            💡 Smart Suggestion

            Go to Settings → Check Update → Download and Install to get the latest version.

            Enjoy the improved CTECS experience!
        """.trimIndent()

        assertEquals(expected, message)
    }

    @Test
    fun buildAnnouncement_omitsEmptySections() {
        val message = WhatsAppUpdateAnnouncementBuilder.buildAnnouncement(
            versionName = "1.2.0",
            newFeatures = listOf("New survey project lock"),
            improvements = emptyList(),
            fixes = emptyList()
        )

        assertTrue(message.contains("CTECS V. 1.2.0"))
        assertTrue(message.contains("What's New\n• New survey project lock"))
        assertFalse(message.contains("Improvements"))
        assertFalse(message.contains("Fixes"))
        assertTrue(message.endsWith("Enjoy the improved CTECS experience!"))
    }

    @Test
    fun buildAnnouncement_stripsTechnicalLinksHashesAndDevNoise() {
        val message = WhatsAppUpdateAnnouncementBuilder.buildAnnouncement(
            versionName = "V. 1.0.48",
            newFeatures = listOf(
                "feat(projects): compact project dashboard (abc1234)",
                "Download CTECS-1.0.48.apk from https://example.com/ctecs.apk",
                "chore(ci): bump version code to 100480",
                "SHA-256: 0123456789abcdef0123456789abcdef",
                "Merge pull request #128 from main"
            ),
            improvements = listOf(
                "Workflow log: https://github.com/org/repo/actions/runs/999"
            ),
            fixes = listOf(
                "fix(alarm): Prevent duplicate alerts (#129) by @dev in #129"
            )
        )

        assertTrue(message.contains("• Compact project dashboard"))
        assertTrue(message.contains("• Prevent duplicate alerts"))
        assertFalse(message.contains("http"))
        assertFalse(message.contains(".apk"))
        assertFalse(message.contains("SHA-256"))
        assertFalse(message.contains("0123456789abcdef"))
        assertFalse(message.contains("chore"))
        assertFalse(message.contains("100480"))
        assertFalse(message.contains("Merge pull request"))
        assertFalse(message.contains("abc1234"))
        assertFalse(message.contains("#129"))
        assertFalse(message.contains("@dev"))
        assertFalse(message.contains("Improvements"))
    }

    @Test
    fun buildFromReleaseInfo_blocksBetaDevAndPrereleaseBuilds() {
        val beta = AppReleaseInfo(
            tagName = "v1.0.50-beta.1",
            versionName = "1.0.50-beta.1",
            releaseName = "Beta Release",
            releaseNotes = "- Test feature",
            publishedAt = "2026-12-26T00:00:00Z",
            apkDownloadUrl = "https://example.com/beta.apk",
            htmlUrl = "https://example.com/releases/beta",
            isUpdateAvailable = true,
            channel = "beta",
            isBeta = true,
            isPrerelease = true
        )
        val dev = beta.copy(
            tagName = "v1.0.50-dev",
            versionName = "1.0.50-dev",
            channel = "stable",
            isBeta = false,
            isPrerelease = false
        )
        val prerelease = beta.copy(
            tagName = "v1.0.50",
            versionName = "1.0.50",
            channel = "stable",
            isBeta = false,
            isPrerelease = true
        )

        assertNull(WhatsAppUpdateAnnouncementBuilder.buildFromReleaseInfo(beta))
        assertNull(WhatsAppUpdateAnnouncementBuilder.buildFromReleaseInfo(dev))
        assertNull(WhatsAppUpdateAnnouncementBuilder.buildFromReleaseInfo(prerelease))
    }

    @Test
    fun buildFromReleaseInfo_mapsChangelogCategoriesAndKeepsSmartSuggestionAtBottom() {
        val stable = AppReleaseInfo(
            tagName = "v1.0.46",
            versionName = "1.0.46",
            releaseName = "CTECS v1.0.46",
            releaseNotes = "",
            publishedAt = "2026-12-26T00:00:00Z",
            apkDownloadUrl = "https://example.com/ctecs-1.0.46.apk",
            htmlUrl = "https://example.com/releases/v1.0.46",
            isUpdateAvailable = true,
            channel = "stable",
            isBeta = false,
            isPrerelease = false,
            changelogCategories = listOf(
                ChangelogCategoryGroup("New Features", listOf("Added GPS-guided project survey creation")),
                ChangelogCategoryGroup("Enhancements", listOf("Compact minimalist Projects UI")),
                ChangelogCategoryGroup("Bug Fixes", listOf("Fixed chainage calibration apply flow"))
            )
        )

        val message = WhatsAppUpdateAnnouncementBuilder.buildFromReleaseInfo(stable)
        assertNotNull(message)
        val text = message!!
        val smartIdx = text.indexOf("💡 Smart Suggestion")
        val fixesIdx = text.indexOf("Fixes")
        assertTrue(fixesIdx in 0 until smartIdx)
        assertTrue(text.contains("• Added GPS-guided project survey creation"))
        assertTrue(text.contains("• Compact minimalist Projects UI"))
        assertTrue(text.contains("• Fixed chainage calibration apply flow"))
        assertFalse(text.contains(".apk"))
    }
}
