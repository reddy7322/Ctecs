package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.Chainage
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.network.CtecsHttpClient
import com.example.parser.KmzParser
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.update.WhatsNewDialog
import com.example.update.AppReleaseChannel
import com.example.update.ReleaseNotesSanitizer
import com.example.update.WhatsNewFeature
import com.example.update.WhatsNewManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StableReleaseAuditRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun findProjectRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile
        }
        return File(".")
    }

    @Test
    fun whatsNewDialog_honorsDynamicFeatures_channelHeader_date_andPreviousReleasesHistory() {
        val dynamicFeatures = listOf(
            WhatsNewFeature(
                title = "Binary-Search Alignment Lookup",
                description = "Fast O(log N) chainage interpolation on long highway corridors.",
                category = "PERFORMANCE"
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                WhatsNewDialog(
                    versionName = "1.0.17",
                    features = dynamicFeatures,
                    channel = AppReleaseChannel.STABLE,
                    releaseDate = "29 Nov 2026",
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's New – Stable Update").assertIsDisplayed()
        composeRule.onNodeWithText("CTECS Stable – Latest Release").assertIsDisplayed()
        composeRule.onNodeWithText("Version 1.0.17 • 29 Nov 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Binary-Search Alignment Lookup").performScrollTo().assertIsDisplayed()

        // Expand Previous Releases changelog history
        composeRule.onNodeWithTag("whats_new_previous_releases_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("whats_new_previous_releases_list").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.0.16 • 30 Oct 2026").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun whatsNewChangelogsAndSanitizer_neverExposeGitHubOrBackendProviderNames() {
        val allEntries = WhatsNewManager.STABLE_CHANGELOG_HISTORY + WhatsNewManager.BETA_CHANGELOG_HISTORY
        assertTrue(allEntries.size >= 4)
        allEntries.forEach { entry ->
            entry.highlights.forEach { h ->
                assertFalse(ReleaseNotesSanitizer.containsGitHubLink(h.title))
                assertFalse(ReleaseNotesSanitizer.containsGitHubLink(h.description))
                assertFalse("Title must not mention Supabase", h.title.contains("supabase", ignoreCase = true))
                assertFalse("Desc must not mention Supabase", h.description.contains("supabase", ignoreCase = true))
            }
        }

        val sanitized = ReleaseNotesSanitizer.sanitize(
            "- Connected to Supabase backend https://github.com/reddy7322/Ctecs/pull/99\n**Full Changelog**: https://github.com/reddy7322/Ctecs/compare/v1...v2"
        )
        assertFalse(sanitized.contains("supabase", ignoreCase = true))
        assertFalse(sanitized.contains("github.com", ignoreCase = true))
        assertFalse(sanitized.contains("https://", ignoreCase = true))
    }

    @Test
    fun chainageMatcher_binarySearchAndCacheTrimPreserveExactAccuracyAndKmzSource() {
        ChainageMatcher.clearGeometryCache()
        KmzCalibrationEngine.clearFingerprintCache()

        val baseLat = 28.5000
        val baseLng = 77.2000
        val degPerMetre = 1.0 / 111_132.0
        val points = (0..100).map { step ->
            GeoPoint(baseLat + step * 100.0 * degPerMetre, baseLng)
        }
        val markers = (0..10).map { km ->
            val pt = GeoPoint(baseLat + km * 1000.0 * degPerMetre, baseLng)
            val ch = Chainage(100_000L + km * 1000L)
            RouteMarker("m-$km", ch.format(), ch, pt)
        }
        val alignment = RouteAlignment(
            id = "mainline-10km",
            name = "Mainline",
            points = points,
            direction = "INCREASING"
        )
        val routeData = RouteData(
            id = "route-10km",
            name = "Test 10km",
            fileName = "test_10km.kml",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds(baseLat, baseLat + 10_000.0 * degPerMetre, baseLng, baseLng),
            startChainage = Chainage(100_000L),
            endChainage = Chainage(110_000L)
        )

        val queryPt = GeoPoint(baseLat + 5450.0 * degPerMetre, baseLng)
        val match = ChainageMatcher.match(
            gpsPoint = queryPt,
            gpsAccuracy = 3.0f,
            routeData = routeData,
            fixTimeMs = System.currentTimeMillis()
        )
        assertEquals(ChainageSource.KMZ, match.source)
        assertTrue(kotlin.math.abs(match.chainage!!.metres - 105_450L) <= 3L)

        val cached = ChainageMatcher.getOrCreateCachedGeometry(alignment, markers)
        val interp = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, 5450.0)
        assertEquals(queryPt.latitude, interp.latitude, 1e-4)

        val fp1 = KmzCalibrationEngine.computeAlignmentFingerprint(routeData, alignment)
        val fp2 = KmzCalibrationEngine.computeAlignmentFingerprint(routeData, alignment)
        assertEquals(fp1, fp2)

        ChainageMatcher.trimGeometryCache(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        KmzCalibrationEngine.clearFingerprintCache()
    }

    @Test
    fun kmzParser_handlesLeadingWhitespaceBeforeXmlProlog() {
        val kmlWithLeadingSpaces = """
                <?xml version="1.0" encoding="UTF-8"?>
                <kml xmlns="http://www.opengis.net/kml/2.2">
                  <Document>
                    <name>Whitespace Safe Route</name>
                    <Placemark><name>Mainline</name><LineString><coordinates>77.2000,28.5000,0 77.2000,28.5090,0</coordinates></LineString></Placemark>
                    <Placemark><name>10+000</name><Point><coordinates>77.2000,28.5000,0</coordinates></Point></Placemark>
                    <Placemark><name>11+000</name><Point><coordinates>77.2000,28.5090,0</coordinates></Point></Placemark>
                  </Document>
                </kml>
        """.replaceFirst("<?xml", "      \n  <?xml")

        val route = KmzParser.parseKmlStream(
            ByteArrayInputStream(kmlWithLeadingSpaces.toByteArray(Charsets.UTF_8)),
            "whitespace_safe.kml"
        )
        assertEquals("Whitespace Safe Route", route.name)
        assertEquals(2, route.markers.size)
    }

    @Test
    fun ctecsHttpClient_sharesConnectionPoolAcrossClients() {
        val c1 = CtecsHttpClient.newBuilder().build()
        val c2 = CtecsHttpClient.newBuilder().build()
        assertSame(CtecsHttpClient.shared.connectionPool, c1.connectionPool)
        assertSame(c1.connectionPool, c2.connectionPool)
        CtecsHttpClient.evictIdleConnections()
    }

    @Test
    fun securityPlayPolicyAndReleaseCiAuditChecks() {
        val root = findProjectRoot()

        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        assertFalse("READ_MEDIA_IMAGES violates Play policy and is unused", manifest.contains("READ_MEDIA_IMAGES"))
        assertFalse("READ_MEDIA_VIDEO violates Play policy and is unused", manifest.contains("READ_MEDIA_VIDEO"))
        assertTrue("RECORD_AUDIO must remain for video recording", manifest.contains("android.permission.RECORD_AUDIO"))

        val releaseYml = File(root, ".github/workflows/release.yml").readText()
        assertFalse("release.yml must not contain hardcoded fallback keystore password", releaseYml.contains("ctecs123456"))
        val testStepIdx = releaseYml.indexOf("gradle :app:testDebugUnitTest")
        val buildStepIdx = releaseYml.indexOf("assembleRelease")
        assertTrue("release.yml must run unit tests before assembling release", testStepIdx in 1 until buildStepIdx)

        listOf(
            "supabase/functions/ctecs-admin/index.ts",
            "supabase/functions/ctecs-chat/index.ts",
            "supabase/functions/ctecs-telemetry/index.ts",
            "supabase/functions/ctecs-sharing-code/index.ts"
        ).forEach { relPath ->
            val f = File(root, relPath)
            assertTrue("Missing edge function $relPath", f.exists())
            val src = f.readText()
            assertTrue("$relPath must cap in-memory rate-limit map", src.contains("MAX_RATE_LIMIT_ENTRIES"))
            assertFalse("$relPath must not return raw String(err) in HTTP response", src.contains("error: String(err)"))
        }
    }
}
