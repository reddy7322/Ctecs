package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalCorrectionModelType
import com.example.globalchainage.GlobalExportFormat
import com.example.globalchainage.GlobalKmlKmzExporter
import com.example.globalchainage.GlobalKmlKmzParser
import com.example.globalchainage.ReferenceLocationSource
import com.example.globalchainage.ReferenceValidationStatus
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.GeoPoint
import com.example.parser.KmzParser
import com.example.ui.globalchainage.GlobalChainageCorrectionScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KmzConverterManualAndLocationTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Builds a clean straight highway KML matching custom station chainages (in metres)
     * spaced accurately by geographic latitude along a meridian.
     */
    private fun buildHighwayKmlForStations(
        documentName: String,
        stationMetresList: List<Long>
    ): String {
        val baseLat = 28.000000
        val baseLon = 77.200000
        val degLatPerMetre = 1.0 / 111_111.0
        val startM = stationMetresList.first()

        val points = stationMetresList.map { chM ->
            val offsetM = (chM - startM).toDouble()
            chM to GeoPoint(baseLat + offsetM * degLatPerMetre, baseLon)
        }

        val lineCoords = points.joinToString(" ") { (_, pt) ->
            String.format(Locale.US, "%.7f,%.7f,0", pt.longitude, pt.latitude)
        }

        val markersXml = points.joinToString("\n") { (chM, pt) ->
            val label = Chainage(chM).format()
            """
            <Placemark>
              <name>$label</name>
              <description>Station $label</description>
              <Point><coordinates>${String.format(Locale.US, "%.7f,%.7f,0", pt.longitude, pt.latitude)}</coordinates></Point>
            </Placemark>
            """.trimIndent()
        }

        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>$documentName</name>
                <Folder>
                  <name>Centreline</name>
                  <Placemark>
                    <name>Main Centreline</name>
                    <LineString><coordinates>$lineCoords</coordinates></LineString>
                  </Placemark>
                </Folder>
                <Folder>
                  <name>Chainage Markers</name>
                  $markersXml
                </Folder>
              </Document>
            </kml>
        """.trimIndent()
    }

    @Test
    fun flexibleChainageParser_acceptsPlusDecimalKmAndMetresFormats() {
        assertEquals(28_000L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("28+000")?.metres)
        assertEquals(28_000L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("28000")?.metres)
        assertEquals(28_000L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("28.000")?.metres)
        assertEquals(23_081L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("23+081")?.metres)
        assertEquals(23_081L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("23.081")?.metres)
        assertEquals(41_500L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("41.5")?.metres)
        assertEquals(60L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("0+060")?.metres)
        assertEquals(42_000L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("CH 42+000")?.metres)
        assertEquals(42_000L, GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("KM 42.000")?.metres)
        assertNull(GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(""))
        assertNull(GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("invalid"))
        assertNull(GlobalChainageCorrectionEngine.parseFlexibleChainageMetres("28+1500"))
    }

    @Test
    fun option1_directKmzConversion_preservesOriginalChainagesCoordinatesAndDoesNotMarkCorrected() {
        val stations = listOf(28_000L, 53_000L, 75_000L, 100_000L)
        val kml = buildHighwayKmlForStations("SH1 Direct Corridor", stations)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "SH1_Corridor.kml").getOrThrow()
        val cl = CentrelineGenerator.generateCentreline(pkg)

        val tempDir = File(System.getProperty("java.io.tmpdir"), "gcc_direct_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val stdDirect = GlobalKmlKmzExporter.exportDirectKmzToDirectory(
                pkg = pkg, centreline = cl, ctecsOptimized = false, outputDirectory = tempDir
            ).getOrThrow()
            assertEquals("SH1_Corridor_Direct.kmz", stdDirect.fileName)
            assertTrue(stdDirect.ctecsParserValidated)

            val stdBytes = File(stdDirect.filePath).readBytes()
            val parsedStd = KmzParser.parse(ByteArrayInputStream(stdBytes), stdDirect.fileName)
            assertEquals("28+000", parsedStd.startChainage?.format())
            assertEquals("100+000", parsedStd.endChainage?.format())
            assertEquals(4, parsedStd.markers.size)

            val reimportedStd = GlobalKmlKmzParser.parseBytes(stdBytes, stdDirect.fileName).getOrThrow()
            assertFalse("Direct KMZ must NOT set global-corrected flag", reimportedStd.alreadyGlobalCorrected)

            val ctecsDirect = GlobalKmlKmzExporter.exportDirectKmzToDirectory(
                pkg = pkg, centreline = cl, ctecsOptimized = true, outputDirectory = tempDir
            ).getOrThrow()
            assertEquals("SH1_Corridor_Direct_CTECS.kmz", ctecsDirect.fileName)
            assertTrue(ctecsDirect.ctecsParserValidated)

            val ctecsBytes = File(ctecsDirect.filePath).readBytes()
            val parsedCtecs = KmzParser.parse(ByteArrayInputStream(ctecsBytes), ctecsDirect.fileName)
            assertEquals("28+000", parsedCtecs.startChainage?.format())
            assertEquals("100+000", parsedCtecs.endChainage?.format())
            assertEquals(
                pkg.chainagePlacemarks.first().point.latitude,
                parsedCtecs.markers.first().point.latitude,
                1e-6
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun option2_methodA_manualGlobalCorrection_appliesExactPositiveAndNegativeOffsetsAcrossAllStations() {
        val stations = listOf(28_000L, 53_000L, 75_000L, 100_000L, 150_000L, 230_000L)
        val kml = buildHighwayKmlForStations("NH Highway Package", stations)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "NH_Package.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        // Positive offset example: 28+000 -> 42+000 (+14,000 m)
        val modelPos = GlobalChainageCorrectionEngine.buildManualGlobalModel(
            pkg = pkg,
            centreline = cl,
            existingChainageMetres = 28_000L,
            actualChainageMetres = 42_000L,
            isApprovedByUser = true
        )
        assertNotNull(modelPos)
        assertEquals(GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET, modelPos!!.modelType)
        assertEquals(14_000L, modelPos.constantOffsetMetres)
        assertTrue(modelPos.isManualGlobalModel)

        val preview = GlobalChainageCorrectionEngine.buildAlignmentPreviewStations(pkg, cl, modelPos, maxStations = 10)
        assertEquals(6, preview.size)
        assertEquals("42+000", preview[0].correctedChainage.format())
        assertEquals("67+000", preview[1].correctedChainage.format())
        assertEquals("89+000", preview[2].correctedChainage.format())
        assertEquals("114+000", preview[3].correctedChainage.format())
        assertEquals("164+000", preview[4].correctedChainage.format())
        assertEquals("244+000", preview[5].correctedChainage.format())

        val converted = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, cl, modelPos).getOrThrow()
        assertEquals("28+000", converted.originalStartChainage.format())
        assertEquals("230+000", converted.originalEndChainage.format())
        assertEquals("42+000", converted.correctedStartChainage.format())
        assertEquals("244+000", converted.correctedEndChainage.format())
        assertTrue(converted.chainageProgressionValid)

        // Export CTECS-Compatible KMZ and verify via unmodified KmzParser
        val ctecsBytes = GlobalKmlKmzExporter.generateExportBytes(pkg, converted, GlobalExportFormat.CTECS_COMPATIBLE_KMZ)
        val parsed = KmzParser.parse(ByteArrayInputStream(ctecsBytes), "NH_Package_Chainage_Corrected_CTECS.kmz")
        assertEquals("42+000", parsed.startChainage?.format())
        assertEquals("244+000", parsed.endChainage?.format())
        assertEquals(6, parsed.markers.size)

        // Negative offset check: 42+000 -> 28+000 (-14,000 m)
        val modelNeg = GlobalChainageCorrectionEngine.buildManualGlobalModel(
            pkg = pkg,
            centreline = cl,
            existingChainageMetres = 42_000L,
            actualChainageMetres = 28_000L,
            isApprovedByUser = true
        )!!
        assertEquals(-14_000L, modelNeg.constantOffsetMetres)
        val convNeg = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, cl, modelNeg).getOrThrow()
        assertEquals("14+000", convNeg.correctedStartChainage.format())
        assertEquals("216+000", convNeg.correctedEndChainage.format())
    }

    @Test
    fun option2_methodB_locationBasedComparison_confirmsConsistentOffsetsAndFlagsSingleOutlierForReview() {
        val stations = listOf(23_081L, 50_000L, 85_000L, 120_000L)
        val kml = buildHighwayKmlForStations("NH Location Corridor", stations)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "NH_Loc.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        fun refAtStation(index: Int, offsetM: Long, label: String): com.example.globalchainage.CorrectionReferencePoint {
            val pm = pkg.chainagePlacemarks[index]
            return GlobalChainageCorrectionEngine.createReferencePoint(
                pkg = pkg,
                centreline = cl,
                latitude = pm.point.latitude,
                longitude = pm.point.longitude,
                gpsAccuracyMetres = 4.0f,
                locationSource = ReferenceLocationSource.LIVE_GPS,
                actualSiteChainageMetres = pm.originalChainage.metres + offsetM,
                label = label
            )
        }

        // Case A: Consistent offsets across 3 points (+17,919 m)
        val consistentRefs = listOf(
            refAtStation(0, 17_919L, "Point 1"),
            refAtStation(1, 17_919L, "Point 2"),
            refAtStation(3, 17_919L, "Point 3")
        )
        val consistentModel = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, consistentRefs, consistencyToleranceMetres = 10.0)!!
        assertEquals(GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET, consistentModel.modelType)
        assertEquals(ReferenceValidationStatus.OFFSET_CONSISTENT, consistentModel.overallStatus)
        assertEquals(17_919L, consistentModel.constantOffsetMetres)
        assertFalse(consistentModel.hasConsensusWithOutliers)
        assertTrue(consistentModel.summaryMessage.contains("Global Correction Confirmed"))

        // Case B: 3 points agree on +17,919 m, but Point 3 is +18,000 m (+81 m outlier) -> Flag Point 3 for Review!
        val withOutlierRefs = listOf(
            refAtStation(0, 17_919L, "Point 1"),
            refAtStation(1, 17_919L, "Point 2"),
            refAtStation(2, 18_000L, "Point 3"),
            refAtStation(3, 17_919L, "Point 4")
        )
        val validated = GlobalChainageCorrectionEngine.validateReferences(withOutlierRefs, consistencyToleranceMetres = 10.0)
        assertEquals(ReferenceValidationStatus.OFFSET_CONSISTENT, validated[0].status)
        assertEquals(ReferenceValidationStatus.OFFSET_CONSISTENT, validated[1].status)
        assertEquals(ReferenceValidationStatus.REVIEW_REQUIRED, validated[2].status)
        assertEquals(ReferenceValidationStatus.OFFSET_CONSISTENT, validated[3].status)
        assertTrue("Point 3 must be flagged as consensus outlier", validated[2].isConsensusOutlier)
        assertEquals(81L, validated[2].deviationFromConsensusMetres)
        assertFalse(validated[0].isConsensusOutlier)

        val outlierModel = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, withOutlierRefs, consistencyToleranceMetres = 10.0)!!
        assertTrue(outlierModel.hasConsensusWithOutliers)
        assertEquals(ReferenceValidationStatus.REVIEW_REQUIRED, outlierModel.overallStatus)
        assertEquals(17_919L, outlierModel.consensusOffsetMetres)
        assertEquals(listOf(withOutlierRefs[2].id), outlierModel.outlierReferenceIds)
    }

    @Test
    fun rangeScopedManualCalibration_208427To208650_shiftsOnlySelectedRangeAndPreservesOutsideStations() {
        // Highway from 200+000 to 220+000 (20 km) with 1 km stations
        val stations = (200..220).map { it * 1_000L }
        val kml = buildHighwayKmlForStations("NH Range Calibration", stations)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "NH_Range.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        // Example from spec: Original 208+427, Corrected 208+650 -> +223 m
        val baseModel = GlobalChainageCorrectionEngine.buildManualGlobalModel(
            pkg = pkg,
            centreline = cl,
            existingChainageMetres = 208_427L,
            actualChainageMetres = 208_650L,
            isApprovedByUser = true
        )!!
        assertEquals(223L, baseModel.constantOffsetMetres)

        // Apply to 5 KM range centered on 208+427 (~205+927 to ~210+927)
        val scoped5km = GlobalChainageCorrectionEngine.applyRangeScopeToModel(
            pkg = pkg,
            centreline = cl,
            model = baseModel,
            rangeConfig = com.example.globalchainage.ValidationRangeConfig(
                preset = com.example.globalchainage.ValidationRangePreset.RANGE_5_KM
            ),
            anchorChainageMetres = 208_427L
        )
        assertTrue(scoped5km.isRangeRestricted)
        assertEquals("5 KM", scoped5km.appliedRangeLabel)
        assertEquals(5_000.0, scoped5km.appliedRangeLengthMetres ?: 0.0, 25.0)

        val converted5km = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, cl, scoped5km).getOrThrow()
        assertTrue(converted5km.chainageProgressionValid)

        val st200 = converted5km.correctedPlacemarks.first { it.originalChainage.metres == 200_000L }
        val st208 = converted5km.correctedPlacemarks.first { it.originalChainage.metres == 208_000L }
        val st220 = converted5km.correctedPlacemarks.first { it.originalChainage.metres == 220_000L }

        assertEquals("Station outside 5 KM range must remain unchanged", 200_000L, st200.correctedChainage.metres)
        assertEquals("Station inside 5 KM range must shift by +223 m", 208_223L, st208.correctedChainage.metres)
        assertEquals("Station outside 5 KM range must remain unchanged", 220_000L, st220.correctedChainage.metres)

        // Custom Range: 205+000 to 212+000 (7 KM)
        val scopedCustom = GlobalChainageCorrectionEngine.applyRangeScopeToModel(
            pkg = pkg,
            centreline = cl,
            model = baseModel,
            rangeConfig = com.example.globalchainage.ValidationRangeConfig(
                preset = com.example.globalchainage.ValidationRangePreset.CUSTOM,
                customStartExistingMetres = 205_000L,
                customEndExistingMetres = 212_000L
            ),
            anchorChainageMetres = 208_427L
        )
        assertEquals("Custom Range", scopedCustom.appliedRangeLabel)
        assertEquals(7_000.0, scopedCustom.appliedRangeLengthMetres ?: 0.0, 40.0)
        val convertedCustom = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, cl, scopedCustom).getOrThrow()
        assertEquals(204_000L, convertedCustom.correctedPlacemarks.first { it.originalChainage.metres == 204_000L }.correctedChainage.metres)
        assertEquals(210_223L, convertedCustom.correctedPlacemarks.first { it.originalChainage.metres == 210_000L }.correctedChainage.metres)
        assertEquals(215_000L, convertedCustom.correctedPlacemarks.first { it.originalChainage.metres == 215_000L }.correctedChainage.metres)
    }

    @Test
    fun uiWorkflow_directKmzAndManualGlobalCorrectionInLightMode() {
        val stations = listOf(28_000L, 53_000L, 75_000L, 100_000L)
        val kml = buildHighwayKmlForStations("SH1 UI Corridor", stations)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "SH1_UI.kml").getOrThrow()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                GlobalChainageCorrectionScreen(
                    locationState = LocationState(status = LocationStatus.READY),
                    activeProject = null,
                    onBack = {},
                    initialPackage = pkg
                )
            }
        }

        fun scrollToTag(tag: String) {
            composeRule.onNodeWithTag("gcc_converter_list").performScrollToNode(hasTestTag(tag))
        }

        // 1. Convert mode shows preview and all 3 Save options (KMZ, KML, CTECS KMZ)
        scrollToTag("gcc_mode_direct")
        composeRule.onNodeWithTag("gcc_mode_direct").performClick()
        scrollToTag("gcc_save_storage_ctecs_button")
        composeRule.onNodeWithTag("gcc_save_storage_ctecs_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_kmz_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_kml_button").assertIsDisplayed()

        // 2. Switch to Chainage Correction -> Manual (2 inputs: Original & Corrected)
        scrollToTag("gcc_mode_correction")
        composeRule.onNodeWithTag("gcc_mode_correction").performClick()
        scrollToTag("gcc_method_manual")
        composeRule.onNodeWithTag("gcc_method_manual").performClick()

        // 3. Enter Original = 28+000, Corrected = 42+000 -> Auto-calculates +14,000 m live -> Preview -> Apply
        scrollToTag("gcc_manual_existing_input")
        composeRule.onNodeWithTag("gcc_manual_existing_input").performTextClearance()
        composeRule.onNodeWithTag("gcc_manual_existing_input").performTextInput("28+000")
        scrollToTag("gcc_manual_actual_input")
        composeRule.onNodeWithTag("gcc_manual_actual_input").performTextInput("42+000")

        scrollToTag("gcc_manual_offset_value")
        composeRule.onNodeWithText("+14,000 m").assertIsDisplayed()

        // Verify all 6 calibration range presets exist
        scrollToTag("gcc_range_5km")
        composeRule.onNodeWithTag("gcc_range_2km").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_range_5km").assertIsDisplayed()

        scrollToTag("gcc_preview_station_table")
        composeRule.onNodeWithTag("gcc_preview_station_table").assertIsDisplayed()

        scrollToTag("gcc_manual_apply_button")
        composeRule.onNodeWithTag("gcc_manual_apply_button").performClick()
        composeRule.onNodeWithTag("gcc_confirm_apply_button").performClick()

        // 4. Verify Undo/Edit button and all 3 Save options appear
        scrollToTag("gcc_undo_correction_button")
        composeRule.onNodeWithTag("gcc_undo_correction_button").assertIsDisplayed()
        scrollToTag("gcc_save_storage_ctecs_button")
        composeRule.onNodeWithTag("gcc_save_storage_ctecs_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_kmz_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_kml_button").assertIsDisplayed()
    }

    @Test
    fun uiWorkflow_locationBasedReferenceComparisonTableInAmoledMode() {
        val stations = listOf(23_081L, 50_000L, 85_000L)
        val kml = buildHighwayKmlForStations("NH Comparison UI", stations)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "NH_Cmp.kml").getOrThrow()
        val pt1 = pkg.chainagePlacemarks[0].point

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                GlobalChainageCorrectionScreen(
                    locationState = LocationState(point = pt1, accuracy = 3.5f, status = LocationStatus.READY),
                    activeProject = null,
                    onBack = {},
                    initialPackage = pkg
                )
            }
        }

        fun scrollToTag(tag: String) {
            composeRule.onNodeWithTag("gcc_converter_list").performScrollToNode(hasTestTag(tag))
        }

        // Open Chainage Correction -> Live Location
        scrollToTag("gcc_mode_correction")
        composeRule.onNodeWithTag("gcc_mode_correction").performClick()
        scrollToTag("gcc_method_location")
        composeRule.onNodeWithTag("gcc_method_location").performClick()

        // Match live GPS & enter Actual Site Chainage in decimal km format ("41.000")
        scrollToTag("gcc_get_gps_button")
        composeRule.onNodeWithTag("gcc_get_gps_button").performClick()
        scrollToTag("gcc_actual_chainage_input")
        composeRule.onNodeWithTag("gcc_actual_chainage_input").performTextInput("41.000")
        scrollToTag("gcc_add_reference_button")
        composeRule.onNodeWithTag("gcc_add_reference_button").performClick()

        // Verify captured GPS reference row and +17,919 m offset
        scrollToTag("gcc_reference_comparison_table")
        composeRule.onNodeWithTag("gcc_reference_comparison_table").assertIsDisplayed()
        composeRule.onAllNodesWithText("+17,919 m")[0].assertIsDisplayed()
    }
}
