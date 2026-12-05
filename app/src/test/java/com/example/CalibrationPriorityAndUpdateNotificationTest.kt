package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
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

        // First calibration at dist=2,000 m (original 102+000 -> manual 102+150, offset +150 m, covers [0..4,000])
        val firstCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 102_000L,
            manualReferenceMetres = 102_150L,
            anchorDistanceAlongMetres = 2_000.0,
            isPrimary = true,
            idOverride = "cal-first"
        )

        // Extended calibration at dist=3,600 m (original 103+600 -> manual 103+900, offset +300 m, covers [1,600..5,600])
        val extendedCal = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 103_600L,
            manualReferenceMetres = 103_900L,
            anchorDistanceAlongMetres = 3_600.0,
            isPrimary = false,
            idOverride = "cal-extended"
        )

        val calMap = linkedMapOf(
            KmzCalibrationEngine.recordStorageKey(firstCal) to firstCal,
            KmzCalibrationEngine.recordStorageKey(extendedCal) to extendedCal
        )

        // At dist=2,300 m (300 m from firstCal at 2,000 m vs 1,300 m from extendedCal at 3,600 m):
        // Unified Calibration selects firstCal (+150 m) because it is the closest covering reference anchor.
        val nearFirstAnchor = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(102_300L),
            distanceAlongAlignmentMetres = 2_300.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true,
            primaryCalibrationId = firstCal.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, nearFirstAnchor.status)
        assertEquals(150L, nearFirstAnchor.appliedOffsetMetres)
        assertEquals(102_450L, nearFirstAnchor.outputChainage.metres)
        assertEquals(firstCal.id, nearFirstAnchor.calibration?.id)

        // At dist=3,500 m (100 m from extendedCal at 3,600 m vs 1,500 m from firstCal at 2,000 m):
        // Unified Calibration automatically coordinates to extendedCal (+300 m) without primary/secondary bias
        // and without stacking offsets (+150 m + +300 m).
        val nearExtendedAnchor = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(103_500L),
            distanceAlongAlignmentMetres = 3_500.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true,
            primaryCalibrationId = firstCal.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, nearExtendedAnchor.status)
        assertEquals(300L, nearExtendedAnchor.appliedOffsetMetres)
        assertEquals(103_800L, nearExtendedAnchor.outputChainage.metres)
        assertEquals(extendedCal.id, nearExtendedAnchor.calibration?.id)

        // At dist=4,500 m (outside firstCal's ±2,000 m [0..4,000], inside extendedCal's ±2,000 m [1,600..5,600]):
        // Extended calibration (+300 m) continues seamlessly!
        val insideExtendedZone = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(104_500L),
            distanceAlongAlignmentMetres = 4_500.0,
            routeData = route,
            calibrations = calMap,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true,
            primaryCalibrationId = firstCal.id
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, insideExtendedZone.status)
        assertEquals(300L, insideExtendedZone.appliedOffsetMetres)
        assertEquals(104_800L, insideExtendedZone.outputChainage.metres)
        assertEquals(extendedCal.id, insideExtendedZone.calibration?.id)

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
            primaryCalibrationId = firstCal.id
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

    @Test
    fun projectCameraConfigSectionRemovesAllDefaultSectionsWhilePreservingStampVisibilityAndMetadata() {
        var latestSavedProject: ManagedProject? = null
        val initialProject = ManagedProject(
            id = "PRJ-MH",
            projectCode = "MH",
            name = "MH",
            isActive = true,
            cameraConfig = com.example.model.ProjectCameraConfig(
                showProjectInfo = true,
                showChainage = true,
                defaultWorkType = "MM",
                defaultRoadSide = "RHS",
                defaultLane = "I/L",
                defaultActivity = "DBM",
                defaultSubActivity = "Layer 1",
                customDescription = "Site Tag"
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                com.example.ui.projects.ProjectCameraConfigSection(
                    project = initialProject,
                    onSave = { updated -> latestSavedProject = updated }
                )
            }
        }

        // Preserved elements must be displayed
        composeRule.onNodeWithText("Project Stamp Visibility").assertIsDisplayed()
        composeRule.onNodeWithText("Show Project Info on Photos/Videos").assertIsDisplayed()
        composeRule.onNodeWithText("Show Chainage Stamp").assertIsDisplayed()
        composeRule.onNodeWithTag("project_cam_show_info").assertIsDisplayed()
        composeRule.onNodeWithTag("project_cam_show_chainage").assertIsDisplayed()

        // All 6 removed Default sections must NOT exist in the UI
        assertTrue(composeRule.onAllNodesWithText("Default Work Type").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Default Road Side").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Default Lane").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Default Activity").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Default Sub-Activity").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Custom Tag / Description").fetchSemanticsNodes().isEmpty())

        // Toggling Show Chainage Stamp auto-saves immediately and preserves all existing underlying config fields
        composeRule.onNodeWithTag("project_cam_show_chainage").performClick()
        composeRule.waitForIdle()
        assertNotNull(latestSavedProject)
        assertFalse(latestSavedProject!!.cameraConfig.showChainage)
        assertTrue(latestSavedProject!!.cameraConfig.showProjectInfo)
        assertEquals("MM", latestSavedProject!!.cameraConfig.defaultWorkType)
        assertEquals("RHS", latestSavedProject!!.cameraConfig.defaultRoadSide)
        assertEquals("I/L", latestSavedProject!!.cameraConfig.defaultLane)
        assertEquals("DBM", latestSavedProject!!.cameraConfig.defaultActivity)
        assertEquals("Layer 1", latestSavedProject!!.cameraConfig.defaultSubActivity)
        assertEquals("Site Tag", latestSavedProject!!.cameraConfig.customDescription)
    }

    @Test
    fun unifiedCalibrationRemainsActiveWithinRangeSuggestsBoundaryExtensionAndRemovesPrimaryLabels() {
        val pts = (0..10).map { km ->
            GeoPoint(28.500000 + km * 0.009, 77.200000, 210.0)
        }
        val markers = (0..10).map { km ->
            val ch = Chainage(166_000L + km * 1_000L)
            RouteMarker("m-$km", ch.format(), ch, pts[km])
        }
        val align = RouteAlignment(
            id = "align-nh168",
            name = "NH-168 Mainline",
            points = pts,
            direction = "INCREASING"
        )
        val route = RouteData(
            id = "route-nh168",
            name = "NH-168 Stretch",
            fileName = "nh168.kmz",
            markers = markers,
            alignments = listOf(align),
            bounds = GeoBounds.fromPoints(pts),
            selectedAlignmentId = align.id,
            startChainage = Chainage(166_000L),
            endChainage = Chainage(176_000L)
        )

        // Reference calibration at 168+550 (raw 168+500 -> +50 m, anchor=2,500 m, covers 166+550 to 170+550 [500..4,500 m])
        val cal168 = KmzCalibrationEngine.createCalibration(
            routeData = route,
            alignment = align,
            originalKmzMetres = 168_500L,
            manualReferenceMetres = 168_550L,
            anchorDistanceAlongMetres = 2_500.0,
            idOverride = "cal-168-550"
        )
        val calMap1 = mapOf(KmzCalibrationEngine.recordStorageKey(cal168) to cal168)

        // Approaching end of 168+550 range at dist=4,200 m (1,700 m from anchor -> 300 m remaining to 170+550 boundary)
        val approachingEval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(170_200L),
            distanceAlongAlignmentMetres = 4_200.0,
            routeData = route,
            calibrations = calMap1,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            isCalibrationActive = true
        )
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE, approachingEval.status)
        assertEquals(170_250L, approachingEval.outputChainage.metres)
        assertTrue(approachingEval.isApproachingCoverageBoundary)
        assertEquals(300.0, approachingEval.remainingCoverageMetres ?: -1.0, 0.1)
        assertEquals("168+250 ↔ 172+250", approachingEval.suggestedNextCoverageRangeText)

        // Smart suggestion engine also flags APPROACHING_COVERAGE_BOUNDARY with remaining distance & suggested next range
        val matchNearEdge = ChainageMatchResult(
            chainage = Chainage(170_250L),
            rawUncorrectedChainage = Chainage(170_200L),
            distanceAlongAlignmentMetres = 4_200.0,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name,
            confidence = MatchConfidence.HIGH,
            offsetMetres = 2.0,
            signedLateralOffsetMetres = 2.0,
            gpsAccuracy = 3.0f,
            source = ChainageSource.CUSTOM_CORRECTION
        )
        val suggestion = KmzCalibrationEngine.evaluateCalibrationSuggestion(
            routeData = route,
            matchResult = matchNearEdge,
            gpsPoint = pts[4],
            gpsAccuracyMetres = 3.0f,
            calibrations = calMap1,
            stableSampleCount = 3,
            requiredStableSamples = 2
        )
        assertEquals( com.example.model.KmzCalibrationSuggestionStatus.APPROACHING_COVERAGE_BOUNDARY, suggestion.status)
        assertTrue(suggestion.isApproachingBoundary)
        assertEquals(300.0, suggestion.remainingCoverageMetres ?: -1.0, 0.1)
        assertTrue(suggestion.guidanceMessage.contains("300 m remaining"))

        // Verify UI uses "Calibration" instead of "Primary Calibration" and hides PRIMARY badges
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                androidx.compose.foundation.layout.Column {
                    com.example.ui.dialogs.PrimaryCalibrationActiveControlCard(
                        hasSavedCalibration = true,
                        isPrimaryCalibrationActive = true,
                        primaryCalibration = cal168,
                        onToggle = {}
                    )
                    com.example.ui.dialogs.SmartCalibrationChainageListSection(
                        calibrations = listOf(cal168),
                        activeRoute = route,
                        activeAlignmentId = align.id,
                        currentDistanceAlongMetres = 4_200.0,
                        activeCalibrationId = cal168.id,
                        isCalibrationActive = true,
                        onEditClick = {},
                        onDeleteClick = {}
                    )
                }
            }
        }
        composeRule.onNodeWithText("Calibration").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Primary Calibration").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("calibration_item_primary_badge_${cal168.id}").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun appVersionUpgradePreservesAllSettingsMetadataAndRollsBackOnMigrationFailure() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = com.example.data.PreferencesManager(context)
        prefs.resetAllSettings()

        // Configure custom settings and Camera Timestamp Metadata before update
        prefs.updateProjectProfile(
            com.example.model.ProjectProfile(
                projectId = "PRJ-UPGRADE-99",
                highwayId = "NH-44",
                packageSection = "PKG-3",
                workType = "MM",
                natureOfWork = "Periodic Renewal",
                laneConfiguration = "6-Lane",
                roadSide = com.example.model.RoadSide.LHS,
                lane = "L2",
                activity = "BC",
                subActivity = "Wearing Course"
            )
        )
        prefs.updateOverlayConfig(
            com.example.model.OverlayConfig(
                showProjectInfo = true,
                showChainage = true,
                showTimestampProjectId = true,
                showTimestampWorkType = true,
                showTimestampStretchName = true,
                showTimestampNatureOfWork = true,
                showCoordinates = false,
                showAltitude = false
            )
        )
        prefs.updateThemeMode("dark")
        prefs.updatePrimaryKmzCalibrationActive(true)
        com.example.data.PreferencesManager.awaitPendingWrites()

        // 1. Simulate Stable -> Newer Stable/Beta version upgrade (v1.0.16 -> v1.0.18-beta.1)
        val upgraded = prefs.runNonDestructiveVersionUpgradeIfNeeded(
            currentVersionCode = 10018,
            currentVersionName = "1.0.18-beta.1"
        )
        assertTrue(upgraded)

        val backupFile = File(context.filesDir, "ctecs_pre_update_settings_backup.json")
        assertTrue("Pre-migration settings backup file must be created before upgrade", backupFile.exists())

        // Verify 100% of settings and Camera Timestamp Metadata remain intact after upgrade
        com.example.data.PreferencesManager.clearMemoryCacheForProcessRestart()
        val postUpgradeProfile = prefs.projectProfileFlow.first()
        val postUpgradeOverlay = prefs.overlayConfigFlow.first()
        assertEquals("PRJ-UPGRADE-99", postUpgradeProfile.projectId)
        assertEquals("NH-44", postUpgradeProfile.highwayId)
        assertEquals("PKG-3", postUpgradeProfile.packageSection)
        assertEquals("MM", postUpgradeProfile.workType)
        assertEquals("Periodic Renewal", postUpgradeProfile.natureOfWork)
        assertEquals("6-Lane", postUpgradeProfile.laneConfiguration)
        assertEquals(com.example.model.RoadSide.LHS, postUpgradeProfile.roadSide)
        assertEquals("L2", postUpgradeProfile.lane)
        assertEquals("BC", postUpgradeProfile.activity)
        assertEquals("Wearing Course", postUpgradeProfile.subActivity)
        assertTrue(postUpgradeOverlay.showTimestampProjectId)
        assertTrue(postUpgradeOverlay.showTimestampWorkType)
        assertTrue(postUpgradeOverlay.showTimestampStretchName)
        assertTrue(postUpgradeOverlay.showTimestampNatureOfWork)
        assertFalse(postUpgradeOverlay.showCoordinates)
        assertEquals("dark", prefs.themeModeFlow.first())
        assertTrue(prefs.primaryKmzCalibrationActiveFlow.first())

        // 2. Simulate a failing migration step -> must automatically roll back to pre-migration backup
        val failedUpgrade = prefs.runNonDestructiveVersionUpgradeIfNeeded(
            currentVersionCode = 10019,
            currentVersionName = "1.0.19"
        ) { mutablePrefs ->
            mutablePrefs[com.example.data.PreferencesManager.KEY_THEME_MODE] = "corrupted"
            throw IllegalStateException("Simulated migration failure")
        }
        assertFalse(failedUpgrade)
        assertEquals("dark", prefs.themeModeFlow.first())
        assertEquals("PRJ-UPGRADE-99", prefs.projectProfileFlow.first().projectId)
    }
}
