package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.CentralizedProjectRepository
import com.example.geo.KmzCalibrationEngine
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzCalibrationEditHistoryEntry
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.update.UpdateAvailableDialog
import com.example.ui.update.WhatsNewDialog
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.ReleaseNotesSanitizer
import com.example.update.UpdateNotificationManager
import com.example.update.WhatsNewManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CalibrationPriorityAndUpdateNotificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildLinearTestRoute(routeId: String = "route-nh48"): RouteData {
        // 10 km straight north-south alignment along meridian (~0.009 deg ≈ 1,000 m)
        val pts = (0..10).map { km ->
            GeoPoint(latitude = 19.0 + km * 0.009, longitude = 73.0)
        }
        val markers = (0..10).map { km ->
            val ch = Chainage(100_000L + km * 1_000L)
            RouteMarker("m-$km", ch.format(), ch, pts[km])
        }
        val alignment = RouteAlignment(
            id = "align-main",
            name = "Main Carriageway",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = routeId,
            name = "NH-48 Test Stretch",
            fileName = "nh48_test.kmz",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds.fromPoints(pts),
            selectedAlignmentId = alignment.id,
            startChainage = Chainage(100_000L),
            endChainage = Chainage(110_000L)
        )
    }

    @Test
    fun primaryCalibrationStrictlyPrioritizedOverSecondaryAndNeverSilentlySwitches() {
        val route = buildLinearTestRoute()
        val align = route.alignments.first()

        // Primary calibration at dist=2,000 m (original 102+000 -> manual 102+150, offset +150 m)
        val primaryCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 102_000L,
            manualReferenceMetres = 102_150L,
            anchorDistanceAlongMetres = 2_000.0,
            isPrimary = true,
            idOverride = "cal-primary"
        )

        // Secondary calibration at dist=3,600 m (original 103+600 -> manual 103+900, offset +300 m)
        val secondaryCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 103_600L,
            manualReferenceMetres = 103_900L,
            anchorDistanceAlongMetres = 3_600.0,
            isPrimary = false,
            idOverride = "cal-secondary"
        )

        val calMap = linkedMapOf(
            KmzCalibrationEngine.recordStorageKey(primaryCal) to primaryCal,
            KmzCalibrationEngine.recordStorageKey(secondaryCal) to secondaryCal
        )

        // At dist=3,500 m (closer to secondary 3,600 m than primary 2,000 m, still within primary's ±2,000 m):
        // Primary (+150 m) MUST strictly win over secondary (+300 m)!
        val withinPrimary = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(103_500L),
            distanceAlongAlignmentMetres = 3_500.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, withinPrimary.status)
        assertEquals(150L, withinPrimary.appliedOffsetMetres)
        assertEquals(103_650L, withinPrimary.outputChainage.metres)
        assertEquals(primaryCal.id, withinPrimary.calibration?.id)

        // At dist=4,500 m (outside primary's ±2,000 m [0..4,000], inside secondary's ±2,000 m [1,600..5,600]):
        // Primary's unrelated zone does not block secondary; secondary (+300 m) cleanly applies!
        val insideSecondaryZone = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(104_500L),
            distanceAlongAlignmentMetres = 4_500.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, insideSecondaryZone.status)
        assertEquals(300L, insideSecondaryZone.appliedOffsetMetres)
        assertEquals(104_800L, insideSecondaryZone.outputChainage.metres)
        assertEquals(secondaryCal.id, insideSecondaryZone.calibration?.id)

        // At dist=6,500 m (outside ALL saved ±2,000 m calibration coverages):
        // Reverts to original KMZ chainage cleanly without inventing any offset.
        val outsideAll = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(106_500L),
            distanceAlongAlignmentMetres = 6_500.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE, outsideAll.status)
        assertEquals(0L, outsideAll.appliedOffsetMetres)
        assertEquals(106_500L, outsideAll.outputChainage.metres)
    }

    @Test
    fun manualInactiveRestoresOriginalKmzPreservesHistoryAndReactivatesWithoutDuplicateOffset() {
        val route = buildLinearTestRoute()
        val align = route.alignments.first()

        val primaryCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 102_000L,
            manualReferenceMetres = 102_250L,
            anchorDistanceAlongMetres = 2_000.0,
            isPrimary = true,
            idOverride = "cal-primary-history"
        ).copy(
            editHistory = listOf(
                KmzCalibrationEditHistoryEntry(
                    previousManualReferenceMetres = 102_100L,
                    previousOriginalKmzMetres = 102_000L,
                    previousOffsetMetres = 100L,
                    previousAnchorDistanceAlongMetres = 2_000.0
                )
            )
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(primaryCal) to primaryCal)

        val rawMatch = ChainageMatchResult(
            chainage = Chainage(102_500L),
            rawUncorrectedChainage = Chainage(102_500L),
            preciseChainageMillimetres = 102_500_456L,
            distanceAlongAlignmentMetres = 2_500.0,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 3.0f,
            source = ChainageSource.KMZ
        )

        // 1. Active: applies +250 m once and preserves fractional 456 mm
        val activeMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = rawMatch,
            routeData = route,
            calibrations = calMap,
            isCalibrationActive = true,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(ChainageSource.CUSTOM_CORRECTION, activeMatch.source)
        assertEquals(102_750L, activeMatch.chainage?.metres)
        assertEquals(102_750_456L, activeMatch.preciseChainageMillimetres)
        assertEquals(250L, activeMatch.manualCalibrationOffsetMetres)

        // Applying again to already-calibrated result must NOT double-apply offset
        val reapplied = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = activeMatch,
            routeData = route,
            calibrations = calMap,
            isCalibrationActive = true,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(102_750L, reapplied.chainage?.metres)
        assertEquals(102_750_456L, reapplied.preciseChainageMillimetres)
        assertEquals(250L, reapplied.manualCalibrationOffsetMetres)

        // 2. Inactive: reverts cleanly to original KMZ/KML chainage while preserving all calibration history
        val inactiveMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = activeMatch,
            routeData = route,
            calibrations = calMap,
            isCalibrationActive = false,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(ChainageSource.KMZ, inactiveMatch.source)
        assertEquals(102_500L, inactiveMatch.chainage?.metres)
        assertEquals(102_500_456L, inactiveMatch.preciseChainageMillimetres)
        assertEquals(KmzCalibrationCoverageStatus.MANUALLY_INACTIVE.name, inactiveMatch.calibrationValidationStatus)
        assertEquals(1, calMap.values.first().editHistory.size)

        // 3. Reactivating restores exact +250 m correction immediately without recalibration
        val reactivatedMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = inactiveMatch,
            routeData = route,
            calibrations = calMap,
            isCalibrationActive = true,
            primaryCalibrationId = primaryCal.id
        )
        assertEquals(ChainageSource.CUSTOM_CORRECTION, reactivatedMatch.source)
        assertEquals(102_750L, reactivatedMatch.chainage?.metres)
        assertEquals(102_750_456L, reactivatedMatch.preciseChainageMillimetres)
    }

    @Test
    fun calibrationActiveStatusSavedSeparatelyPerProjectId() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = CentralizedProjectRepository(context.filesDir)
        repo.restoreSnapshot(emptyList())

        val projA = repo.createProject(
            ManagedProject(
                id = "PRJ-A",
                projectCode = "MH-A",
                name = "Stretch Alpha",
                primaryCalibrationActive = true,
                primaryCalibrationId = "cal-a"
            ),
            activateImmediately = true
        )
        val projB = repo.createProject(
            ManagedProject(
                id = "PRJ-B",
                projectCode = "MH-B",
                name = "Stretch Beta",
                primaryCalibrationActive = true,
                primaryCalibrationId = "cal-b"
            ),
            activateImmediately = false
        )

        // Deactivate only Project A
        repo.updateCalibrationState(projectId = projA.id, primaryCalibrationActive = false)

        val reloadedA = repo.getProjectById(projA.id)
        val reloadedB = repo.getProjectById(projB.id)
        assertNotNull(reloadedA)
        assertNotNull(reloadedB)
        assertFalse(reloadedA!!.primaryCalibrationActive)
        assertEquals("cal-a", reloadedA.primaryCalibrationId)
        assertTrue(reloadedB!!.primaryCalibrationActive)
        assertEquals("cal-b", reloadedB.primaryCalibrationId)

        // JSON serialization round-trip preserves both per-project fields
        val roundTripA = ManagedProject.fromJson(reloadedA.toJson())
        assertNotNull(roundTripA)
        assertFalse(roundTripA!!.primaryCalibrationActive)
        assertEquals("cal-a", roundTripA.primaryCalibrationId)
    }

    @Test
    fun homeChainageCardRendersBottomRightCalibrationToggleAlongsideUntouchedMmIndicator() {
        var calActive by mutableStateOf(true)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                CentralChainageDisplay(
                    chainageText = "168+100",
                    millimetreText = "456 mm",
                    detectedSide = "RHS",
                    confidence = MatchConfidence.HIGH,
                    offsetMetres = 1.4,
                    hasActiveRoute = true,
                    source = if (calActive) ChainageSource.CUSTOM_CORRECTION else ChainageSource.KMZ,
                    hasSavedCalibration = true,
                    isPrimaryCalibrationActive = calActive,
                    onTogglePrimaryCalibration = { calActive = !calActive },
                    cardBgColor = Color.Black,
                    cardBorderColor = Color.DarkGray,
                    mainTextColor = Color.White,
                    subTextColor = Color.LightGray,
                    isDark = true
                )
            }
        }

        // Millimetre indicator remains intact alongside the compact bottom-right toggle
        composeRule.onNodeWithTag("home_chainage_card_mm_indicator", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("456 mm")

        composeRule.onNodeWithTag("home_chainage_card_calibration_toggle", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains("Active", substring = true)
            .performClick()

        composeRule.waitForIdle()
        assertFalse(calActive)
        composeRule.onNodeWithTag("home_chainage_card_calibration_toggle", useUnmergedTree = true)
            .assertContentDescriptionContains("Inactive", substring = true)
    }

    @Test
    fun releaseNotesSanitizerAndWhatsNewCompletelyHideGitHubLinks() {
        val rawGitHubBody = """
            ## What's Changed
            - **Chainage Calibration**: Added primary calibration Active/Inactive toggle by @reddy7322 in https://github.com/reddy7322/Ctecs/pull/42
            - Improved GPS stability [See PR #43](https://github.com/reddy7322/Ctecs/pull/43)
            - Fixed edge-case crash (https://github.com/reddy7322/Ctecs/issues/18)

            **Full Changelog**: https://github.com/reddy7322/Ctecs/compare/v1.0.0...v1.1.0
        """.trimIndent()

        val sanitized = ReleaseNotesSanitizer.sanitize(rawGitHubBody)
        assertFalse("Sanitized notes must not contain github.com", sanitized.contains("github.com", ignoreCase = true))
        assertFalse("Sanitized notes must not contain https://", sanitized.contains("https://", ignoreCase = true))
        assertFalse("Sanitized notes must not contain Full Changelog compare line", sanitized.contains("Full Changelog", ignoreCase = true))
        assertTrue(sanitized.contains("Chainage Calibration"))
        assertTrue(sanitized.contains("Improved GPS stability"))

        val features = WhatsNewManager.parseReleaseNotesToFeatures(rawGitHubBody)
        assertTrue(features.isNotEmpty())
        features.forEach { feature ->
            assertFalse(ReleaseNotesSanitizer.containsGitHubLink(feature.title))
            assertFalse(ReleaseNotesSanitizer.containsGitHubLink(feature.description))
        }
    }

    @Test
    fun updateNotificationManagerHandlesDynamicStableBetaDeduplicationAndDismissal() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val notifManager = UpdateNotificationManager(context)
        notifManager.clearNotificationHistory()

        val stableRelease = AppReleaseInfo(
            tagName = "v2.4.0",
            versionName = "2.4.0",
            releaseName = "CTECS Stable v2.4.0",
            releaseNotes = "- Improved chainage precision\n**Full Changelog**: https://github.com/reddy7322/Ctecs/compare/v2.3.0...v2.4.0",
            publishedAt = "2026-11-29T10:00:00Z",
            apkDownloadUrl = "https://github.com/reddy7322/Ctecs/releases/download/v2.4.0/Ctecs-v2.4.0.apk",
            apkSize = 18_500_000L,
            htmlUrl = "https://github.com/reddy7322/Ctecs/releases/tag/v2.4.0",
            isUpdateAvailable = true,
            channel = "stable",
            isBeta = false
        )
        val betaRelease = stableRelease.copy(
            tagName = "v2.5.0-beta.1",
            versionName = "2.5.0-beta.1",
            releaseName = "CTECS Beta v2.5.0-beta.1",
            channel = "beta",
            isBeta = true
        )

        assertEquals("CTECS Stable Update v2.4.0", UpdateNotificationManager.formatNotificationTitle(stableRelease))
        assertEquals("CTECS Beta Update v2.5.0-beta.1", UpdateNotificationManager.formatNotificationTitle(betaRelease))
        val body = UpdateNotificationManager.formatNotificationBody(stableRelease)
        assertFalse(ReleaseNotesSanitizer.containsGitHubLink(body))
        assertTrue(body.contains("Improved chainage precision"))

        // Initially eligible; after marking dismissed ("Later"), duplicate notification is suppressed
        assertTrue(notifManager.shouldNotifyForRelease(stableRelease))
        notifManager.markTagDismissed(stableRelease.tagName)
        assertFalse(notifManager.shouldNotifyForRelease(stableRelease))

        // A newer distinct release tag is immediately eligible again
        assertTrue(notifManager.shouldNotifyForRelease(betaRelease))
    }

    @Test
    fun updateAndWhatsNewDialogsDisplayCleanNotesUpdateNowLaterAndDynamicChannelTitle() {
        val release = AppReleaseInfo(
            tagName = "v3.0.0-beta.2",
            versionName = "3.0.0-beta.2",
            releaseName = "Ctecs Beta v3.0.0-beta.2",
            releaseNotes = "- Faster KMZ alignment loading\n**Full Changelog**: https://github.com/reddy7322/Ctecs/compare/v3.0.0-beta.1...v3.0.0-beta.2",
            publishedAt = "2026-11-29T10:00:00Z",
            apkDownloadUrl = "https://example.com/app.apk",
            apkSize = 12_000_000L,
            htmlUrl = "https://github.com/reddy7322/Ctecs/releases/tag/v3.0.0-beta.2",
            isUpdateAvailable = true,
            channel = "beta",
            isBeta = true
        )

        var showWhatsNew by mutableStateOf(false)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                if (!showWhatsNew) {
                    UpdateAvailableDialog(
                        releaseInfo = release,
                        isDownloading = false,
                        downloadProgress = 0f,
                        onDownloadAndInstall = {},
                        onDismiss = {}
                    )
                } else {
                    WhatsNewDialog(
                        versionName = "3.0.0-beta.2",
                        features = emptyList(),
                        channel = AppReleaseChannel.BETA,
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.onNodeWithText("Update Now").assertIsDisplayed()
        composeRule.onNodeWithText("Later").assertIsDisplayed()
        composeRule.onNodeWithTag("update_dialog_release_notes").assertTextEquals("- Faster KMZ alignment loading")

        showWhatsNew = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("What's New – Beta Update").assertIsDisplayed()
    }

    @Test
    fun githubReleaseWorkflowRetainsLatestFiveStableAndFiveBetaReleases() {
        val candidates = listOf(
            File("../.github/workflows/release.yml"),
            File(".github/workflows/release.yml")
        )
        val workflowFile = candidates.firstOrNull { it.exists() }
        assertNotNull("release.yml workflow file must exist", workflowFile)
        val yaml = workflowFile!!.readText()

        assertTrue(yaml.contains("Cleanup Old Releases (Keep Latest 5 Stable & 5 Beta)"))
        assertTrue(yaml.contains("MAX_RETAIN_PER_CHANNEL: '5'"))
        assertTrue(yaml.contains("stableReleases"))
        assertTrue(yaml.contains("betaReleases"))
        assertTrue(yaml.contains("deleteReleaseAsset"))
        assertTrue(yaml.contains("deleteRelease"))
    }
}
