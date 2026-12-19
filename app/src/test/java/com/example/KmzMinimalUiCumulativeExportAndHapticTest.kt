package com.example

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.geo.KmzCalibrationEngine
import com.example.model.AlignmentStoneState
import com.example.model.CalibrationComparisonScope
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.CumulativeExportFormat
import com.example.model.CumulativeExportUiState
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.parser.KmlKmzCalibrationCodec
import com.example.parser.KmzParser
import com.example.ui.components.RefreshHapticHelper
import com.example.ui.dialogs.KmzCalibrationDialogContent
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KmzMinimalUiCumulativeExportAndHapticTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val baseLat = 17.400000
    private val baseLng = 77.500000
    private val degLatPerMetre = 180.0 / (Math.PI * 6_371_000.0)

    @Before
    fun setUp() {
        KmzCalibrationEngine.clearAnchorCache()
        RefreshHapticHelper.resetCooldownForTesting()
    }

    /**
     * Builds a straight 15 km highway alignment from 160+000 to 175+000 (every 100 m)
     * moving due North along longitude 77.5000 so distance-along-alignment matches geometry 1:1.
     */
    private fun buildHighwayRoute(
        routeId: String = "route_nh65_test",
        startChainageM: Long = 160_000L,
        lengthMetres: Long = 15_000L,
        stepMetres: Long = 100L
    ): RouteData {
        val points = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        var d = 0L
        while (d <= lengthMetres) {
            val pt = GeoPoint(baseLat + d * degLatPerMetre, baseLng)
            points.add(pt)
            if (d % 500L == 0L) {
                val ch = Chainage(startChainageM + d)
                markers.add(
                    RouteMarker(
                        id = "m-$d",
                        label = ch.format(),
                        chainage = ch,
                        point = pt
                    )
                )
            }
            d += stepMetres
        }

        val alignment = RouteAlignment(
            id = "align_lhs",
            name = "LHS Mainline",
            points = points,
            direction = "INCREASING"
        )
        return RouteData(
            id = routeId,
            name = "NH-65 Corridor",
            fileName = "NH65_Corridor.kmz",
            alignments = listOf(alignment),
            markers = markers,
            bounds = GeoBounds(baseLat, baseLat + lengthMetres * degLatPerMetre, baseLng - 0.01, baseLng + 0.01),
            startChainage = Chainage(startChainageM),
            endChainage = Chainage(startChainageM + lengthMetres),
            selectedAlignmentId = alignment.id
        )
    }

    private fun buildKmlForRoute(route: RouteData): String {
        val align = route.alignments.first()
        val coordsText = align.points.joinToString(" ") { "${it.longitude},${it.latitude},0" }
        val markerPlacemarks = route.markers.joinToString("\n") { m ->
            """
            <Placemark>
                <name>${m.label}</name>
                <Point><coordinates>${m.point.longitude},${m.point.latitude},0</coordinates></Point>
            </Placemark>
            """.trimIndent()
        }
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>${route.name}</name>
                <Placemark>
                  <name>${align.name}</name>
                  <LineString>
                    <coordinates>$coordsText</coordinates>
                  </LineString>
                </Placemark>
                <Folder>
                  <name>Chainages</name>
                  $markerPlacemarks
                </Folder>
              </Document>
            </kml>
        """.trimIndent()
    }

    private fun buildKmzBytes(kmlXml: String, extraAssetBytes: ByteArray = byteArrayOf(1, 2, 3, 4)): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(kmlXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("files/marker_icon.png"))
            zos.write(extraAssetBytes)
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun createVerifiedCalibration(
        route: RouteData,
        id: String,
        code: String,
        originalMetres: Long,
        manualMetres: Long
    ): KmzManualCalibration {
        val align = route.alignments.first()
        val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(
            routeData = route,
            originalKmzMetres = originalMetres,
            targetAlignment = align
        )
        return KmzManualCalibration(
            id = id,
            calibrationCode = code,
            projectId = "PRJ-NH65",
            routeId = route.id,
            routeFileName = route.fileName,
            alignmentId = align.id,
            alignmentName = align.name,
            laneOrDirection = "LHS",
            originalKmzMetres = originalMetres,
            manualReferenceMetres = manualMetres,
            startChainageMetres = (manualMetres - 2500L).coerceAtLeast(0L),
            endChainageMetres = manualMetres + 2500L,
            anchorDistanceAlongMetres = pos.distanceAlongAlignmentMetres,
            anchorLatitude = pos.point.latitude,
            anchorLongitude = pos.point.longitude,
            coverageRadiusMetres = 2500.0,
            verificationStatus = CalibrationVerificationStatus.VERIFIED,
            isEnabled = true
        )
    }

    @Test
    fun beforeAfterComparisonRows_generates500mIntervals_includesOffGridReference_andHighlightsLiveRow() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        // Off-500m-grid reference: Original 166+023 -> Verified 166+246 (+223 m)
        val cal = createVerifiedCalibration(
            route = route,
            id = "cal_1",
            code = "CAL-01",
            originalMetres = 166_023L,
            manualMetres = 166_246L
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal)
        val currentDistM = 6_510.0 // ~166+510 original (within 500 m of 166+500 row)

        // 1. Active ±2.5 km range scope
        val activeRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = align,
            calibrations = calMap,
            activeCalibration = cal,
            scope = CalibrationComparisonScope.ACTIVE_RANGE,
            currentOriginalKmzMetres = 166_510L,
            currentDistanceAlongMetres = currentDistM
        )

        assertTrue("Active ±2.5 km scope should produce 500 m interval rows", activeRows.size >= 11)
        // Must include exact verified reference point even though 166+023 is not a multiple of 500 m
        val refRow = activeRows.firstOrNull { it.isVerifiedReference }
        assertNotNull("Verified reference row must be explicitly included", refRow)
        assertEquals(166_023L, refRow!!.originalKmzMetres)
        assertEquals(166_246L, refRow.correctedMetres)
        assertEquals(223L, refRow.offsetMetres)
        assertTrue(refRow.isCalibrated)

        // All non-reference rows must be exact 500 m intervals
        val regularRows = activeRows.filterNot { it.isVerifiedReference }
        assertTrue(regularRows.all { it.originalKmzMetres % 500L == 0L })

        // Exactly one live current vehicle row highlighted near 166+500
        val currentRows = activeRows.filter { it.isCurrentVehicleRow }
        assertEquals("Exactly one current vehicle row should be highlighted", 1, currentRows.size)
        assertEquals(166_500L, currentRows.first().originalKmzMetres)
        assertEquals(166_723L, currentRows.first().correctedMetres)

        // 2. Custom range scope (164+000 to 166+000 -> 5 rows)
        val customRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = align,
            calibrations = calMap,
            activeCalibration = cal,
            scope = CalibrationComparisonScope.CUSTOM_RANGE,
            customStartMetres = 164_000L,
            customEndMetres = 166_000L
        )
        assertEquals(5, customRows.size)
        assertEquals(164_000L, customRows.first().originalKmzMetres)
        assertEquals(166_000L, customRows.last().originalKmzMetres)
        assertTrue(customRows.all { it.offsetMetres == 223L })

        // 3. Full alignment scope includes both calibrated and uncalibrated sections without fabricating offsets
        val fullRows = KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = route,
            targetAlignment = align,
            calibrations = calMap,
            activeCalibration = cal,
            scope = CalibrationComparisonScope.FULL_ALIGNMENT
        )
        assertTrue("Full alignment should span 160+000..175+000", fullRows.size >= 31)
        val uncalibratedRow = fullRows.first { it.originalKmzMetres == 160_500L }
        assertFalse("Section outside ±2.5 km must remain uncalibrated", uncalibratedRow.isCalibrated)
        assertEquals(0L, uncalibratedRow.offsetMetres)
        assertEquals(uncalibratedRow.originalKmzMetres, uncalibratedRow.correctedMetres)
    }

    @Test
    fun alignmentStoneMarkers_generates1KmStonesAnd500mTicks_withPassedCurrentUpcomingStates() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal = createVerifiedCalibration(
            route = route,
            id = "cal_1",
            code = "CAL-01",
            originalMetres = 166_000L,
            manualMetres = 166_100L
        )
        val calMap = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal)

        // Vehicle positioned at 166+020 (distanceAlong = 6020 m)
        val stones = KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = route,
            targetAlignment = align,
            calibrations = calMap,
            currentDistanceAlongMetres = 6_020.0,
            includeHalfKmMarkers = true
        )

        val majorKmStones = stones.filter { it.isKmStone }
        val halfKmTicks = stones.filterNot { it.isKmStone }
        assertEquals("160 km through 175 km inclusive = 16 major 1 km stones", 16, majorKmStones.size)
        assertEquals("15 intermediate 500 m ticks", 15, halfKmTicks.size)

        // Verify zero duplicate original chainages
        assertEquals(stones.size, stones.map { it.chainageMetres }.distinct().size)

        // 166+000 stone is within ±2.5 km calibration (+100 m) and is the CURRENT stone
        val currentStone = majorKmStones.first { it.chainageMetres == 166_000L }
        assertEquals(AlignmentStoneState.CURRENT, currentStone.state)
        assertEquals(166_100L, currentStone.correctedChainageMetres)

        // 162+000 is PASSED and outside calibration
        val passedStone = majorKmStones.first { it.chainageMetres == 162_000L }
        assertEquals(AlignmentStoneState.PASSED, passedStone.state)
        assertEquals(162_000L, passedStone.correctedChainageMetres)

        // 171+000 is UPCOMING and outside calibration
        val upcomingStone = majorKmStones.first { it.chainageMetres == 171_000L }
        assertEquals(AlignmentStoneState.UPCOMING, upcomingStone.state)
        assertEquals(171_000L, upcomingStone.correctedChainageMetres)
    }

    @Test
    fun cumulativeExport_kmzAndKml_preservesOriginalBytes_appliesMultipleRangesCumulatively_andRoundTripsCleanly() {
        val route = buildHighwayRoute()
        val kmlXml = buildKmlForRoute(route)
        val extraAsset = byteArrayOf(9, 8, 7, 6, 5)
        val originalKmzBytes = buildKmzBytes(kmlXml, extraAsset)
        val originalKmzSnapshot = originalKmzBytes.copyOf()

        // Two non-overlapping verified calibrations:
        // Range 1: 163+000 (±2.5 km -> 160+500..165+500) with +150 m
        // Range 2: 171+000 (±2.5 km -> 168+500..173+500) with -80 m
        // Uncalibrated gap in between: 166+000..168+000
        val cal1 = createVerifiedCalibration(route, "cal_1", "CAL-01", 163_000L, 163_150L)
        val cal2 = createVerifiedCalibration(route, "cal_2", "CAL-02", 171_000L, 170_920L)
        val calibrations = listOf(cal1, cal2)

        // 1. Export as Cumulative KMZ
        val kmzPayload = KmlKmzCalibrationCodec.generateCumulativeExportBytes(
            originalFileBytes = originalKmzBytes,
            originalFileName = "NH65_Corridor.kmz",
            routeData = route,
            calibrations = calibrations,
            format = CumulativeExportFormat.KMZ,
            activeCalibrationId = cal2.id,
            projectId = "PRJ-NH65",
            laneOrDirection = "LHS"
        ).getOrThrow()

        // Original byte array must be strictly untouched
        assertArrayEquals("Original KMZ bytes must never be mutated", originalKmzSnapshot, originalKmzBytes)
        assertEquals(2, kmzPayload.calibratedSectionCount)
        assertTrue("Calibrated 500 m points must exist", kmzPayload.calibratedStationCount >= 20)
        assertTrue("Uncalibrated gap points must be clearly distinguished", kmzPayload.uncalibratedStationCount >= 4)

        // Verify KMZ ZIP structure preserves non-KML assets and embeds both calibration & cumulative folders
        var foundExtraAsset = false
        var exportedDocKml = ""
        ZipInputStream(ByteArrayInputStream(kmzPayload.bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "files/marker_icon.png") {
                    foundExtraAsset = zis.readBytes().contentEquals(extraAsset)
                } else if (entry.name.endsWith(".kml", ignoreCase = true)) {
                    exportedDocKml = zis.readBytes().toString(Charsets.UTF_8)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        assertTrue("Non-KML asset inside original KMZ must be preserved", foundExtraAsset)
        assertTrue(exportedDocKml.contains(KmlKmzCalibrationCodec.CALIBRATION_FOLDER_ID))
        assertTrue(exportedDocKml.contains(KmlKmzCalibrationCodec.CUMULATIVE_FOLDER_ID))
        assertTrue(exportedDocKml.contains("CALIBRATED"))
        assertTrue(exportedDocKml.contains("UNCALIBRATED"))
        assertTrue(exportedDocKml.contains("PRJ-NH65"))

        // Verify round-trip parse does NOT pollute original route markers or duplicate calibrations
        val reparsed = KmzParser.parse(ByteArrayInputStream(kmzPayload.bytes), "NH65_cumulative.kmz")
        assertEquals(route.alignments.size, reparsed.alignments.size)
        assertEquals(route.markers.size, reparsed.markers.size)

        // 2. Repeated cumulative export from already-exported KMZ must NOT duplicate folders or double-apply offsets
        val reExportedKmlPayload = KmlKmzCalibrationCodec.generateCumulativeExportBytes(
            originalFileBytes = kmzPayload.bytes,
            originalFileName = "NH65_cumulative.kmz",
            routeData = reparsed,
            calibrations = calibrations,
            format = CumulativeExportFormat.KML,
            activeCalibrationId = cal2.id,
            projectId = "PRJ-NH65",
            laneOrDirection = "LHS"
        ).getOrThrow()

        val reExportedXml = reExportedKmlPayload.bytes.toString(Charsets.UTF_8)
        val calFolderCount = Regex(KmlKmzCalibrationCodec.CALIBRATION_FOLDER_ID).findAll(reExportedXml).count()
        val cumFolderCount = Regex(KmlKmzCalibrationCodec.CUMULATIVE_FOLDER_ID).findAll(reExportedXml).count()
        assertEquals("Calibration folder must appear exactly once after repeated exports", 1, calFolderCount)
        assertEquals("Cumulative folder must appear exactly once after repeated exports", 1, cumFolderCount)
        assertTrue("Re-exported KML must still contain exact +150 m corrected chainage 163+150", reExportedXml.contains("163+150"))
        assertTrue("Re-exported KML must still contain exact -80 m corrected chainage 170+920", reExportedXml.contains("170+920"))
        assertFalse("Offsets must never be double-applied (+300 m must not appear)", reExportedXml.contains("163+300"))
    }

    @Test
    fun refreshHapticHelper_respectsSystemSettingAndDebounceCooldown() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // System haptic disabled -> strictly returns false
        @Suppress("DEPRECATION")
        Settings.System.putInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        assertFalse(RefreshHapticHelper.isSystemHapticAllowed(context))
        assertFalse(RefreshHapticHelper.triggerRefreshHaptic(context, view = null, nowElapsedMs = 1_000L))

        // Re-enable system haptic
        @Suppress("DEPRECATION")
        Settings.System.putInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        assertTrue(RefreshHapticHelper.isSystemHapticAllowed(context))

        // Cooldown guard: rapid duplicate tap within 320 ms is safely rejected without crashing
        RefreshHapticHelper.resetCooldownForTesting()
        RefreshHapticHelper.triggerRefreshHaptic(context, view = null, nowElapsedMs = 5_000L)
        val duplicateBlocked = RefreshHapticHelper.triggerRefreshHaptic(context, view = null, nowElapsedMs = 5_100L)
        assertFalse("Duplicate tap within 320 ms cooldown must be debounced", duplicateBlocked)
    }

    @Test
    fun minimalCalibrationDialog_displays2DMap_rangeBar_beforeAfterComparison_andCumulativeExport() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal = createVerifiedCalibration(route, "cal_1", "CAL-01", 166_000L, 166_120L)
        val pos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(route, 166_500L, align)

        val matchResult = ChainageMatchResult(
            chainage = Chainage(166_620L),
            rawUncorrectedChainage = Chainage(166_500L),
            offsetMetres = 1.5,
            distanceAlongAlignmentMetres = pos.distanceAlongAlignmentMetres,
            projectedPoint = pos.point,
            confidence = MatchConfidence.HIGH,
            source = ChainageSource.CUSTOM_CORRECTION,
            matchedAlignmentId = align.id,
            matchedAlignmentName = align.name
        )

        var kmzClicked = false
        var kmlClicked = false

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                KmzCalibrationDialogContent(
                    matchResult = matchResult,
                    activeRoute = route,
                    currentGpsPoint = pos.point,
                    currentGpsAccuracy = 3.2f,
                    activeCalibration = cal,
                    calibrationList = listOf(cal),
                    cumulativeExportState = CumulativeExportUiState(
                        lastSavedLocation = "NH65_cumulative_calibrated.kmz",
                        lastSavedFormat = CumulativeExportFormat.KMZ,
                        lastMessage = "Saved NH65_cumulative_calibrated.kmz · 1 cal"
                    ),
                    onExportCumulativeKmz = { kmzClicked = true },
                    onExportCumulativeKml = { kmlClicked = true },
                    onApplyCalibration = { _, _, _, _ -> },
                    onResetCalibration = {},
                    onDismiss = {}
                )
            }
        }

        // Essential values & animated ±2.5 km range indicator
        composeTestRule.onNodeWithTag("calibration_original_chainage_text").assertTextContains("166+500")
        composeTestRule.onNodeWithTag("calibration_corrected_live_chainage_text").assertTextContains("166+620")
        composeTestRule.onNodeWithTag("calibration_range_indicator").performScrollTo().assertIsDisplayed()

        // Minimalist 2D schematic line map
        composeTestRule.onNodeWithTag("smart_animated_alignment_track_card").performScrollTo().assertIsDisplayed()

        // Before/After 500 m comparison table + live row + scope switch
        composeTestRule.onNodeWithTag("calibration_before_after_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("comparison_row_current").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("comparison_scope_custom_range").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("comparison_custom_start_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("comparison_scope_full_alignment").performScrollTo().performClick()

        // Cumulative KMZ & KML export section + saved location status
        composeTestRule.onNodeWithTag("calibration_cumulative_export_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("calibration_export_status_text")
            .performScrollTo()
            .assertTextContains("NH65_cumulative_calibrated.kmz", substring = true)
        composeTestRule.onNodeWithTag("calibration_export_kmz_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("calibration_export_kml_button").performScrollTo().performClick()

        assertTrue("Cumulative KMZ export callback should fire", kmzClicked)
        assertTrue("Cumulative KML export callback should fire", kmlClicked)
    }
}
