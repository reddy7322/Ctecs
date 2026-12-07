package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.globalchainage.AlignmentDirection
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.ChainageGenerationConfig
import com.example.globalchainage.ChainageIntervalPreset
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalExportFormat
import com.example.globalchainage.GlobalKmlKmzExporter
import com.example.globalchainage.GlobalKmlKmzParser
import com.example.location.LocationState
import com.example.parser.KmzParser
import com.example.ui.globalchainage.GlobalChainageCorrectionScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EnhancedKmzConverterTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildSplitCurvedCentrelineKml(): String {
        // 3 split centreline segments forming a smooth curved corridor with redundant collinear CAD points
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>NH48_Split_Corridor</name>
                <Folder>
                  <name>Centreline</name>
                  <Placemark>
                    <name>CL Part 1</name>
                    <LineString>
                      <coordinates>
                        77.00000,28.50000,0 77.00250,28.50000,0 77.00500,28.50000,0 77.00750,28.50000,0 77.01000,28.50000,0
                      </coordinates>
                    </LineString>
                  </Placemark>
                  <Placemark>
                    <name>CL Part 2</name>
                    <LineString>
                      <coordinates>
                        77.01000,28.50000,0 77.01400,28.50200,0 77.01800,28.50500,0
                      </coordinates>
                    </LineString>
                  </Placemark>
                  <Placemark>
                    <name>CL Part 3</name>
                    <LineString>
                      <coordinates>
                        77.01800,28.50500,0 77.02200,28.50500,0 77.02600,28.50500,0 77.03000,28.50500,0
                      </coordinates>
                    </LineString>
                  </Placemark>
                </Folder>
              </Document>
            </kml>
        """.trimIndent()
    }

    private fun buildDividedCarriagewayWithPolygonsKml(): String {
        // Highway KML with LHS & RHS carriageways + CAD boundary polygon + NO centreline + NO chainage markers
        val lhsCoords = (0..10).joinToString(" ") { i ->
            val lon = 77.10000 + i * 0.00200 // ~2 km total corridor
            String.format(java.util.Locale.US, "%.6f,%.6f,0", lon, 28.60012)
        }
        val rhsCoords = (0..10).joinToString(" ") { i ->
            val lon = 77.10000 + i * 0.00200
            String.format(java.util.Locale.US, "%.6f,%.6f,0", lon, 28.59988)
        }
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>NH48_Corridor</name>
                <Folder>
                  <name>Carriageways</name>
                  <Placemark>
                    <name>LHS Main Carriageway</name>
                    <LineString><coordinates>$lhsCoords</coordinates></LineString>
                  </Placemark>
                  <Placemark>
                    <name>RHS Main Carriageway</name>
                    <LineString><coordinates>$rhsCoords</coordinates></LineString>
                  </Placemark>
                </Folder>
                <Folder>
                  <name>ROW Polygons</name>
                  <Placemark>
                    <name>CAD Boundary Polygon</name>
                    <Polygon>
                      <outerBoundaryIs>
                        <LinearRing>
                          <coordinates>
                            77.10000,28.60030,0 77.12000,28.60030,0 77.12000,28.59970,0 77.10000,28.59970,0 77.10000,28.60030,0
                          </coordinates>
                        </LinearRing>
                      </outerBoundaryIs>
                    </Polygon>
                  </Placemark>
                </Folder>
              </Document>
            </kml>
        """.trimIndent()
    }

    @Test
    fun splitCentrelineIsStitchedIntoSingleContinuousPolylineAndCleaned() {
        val pkg = GlobalKmlKmzParser.parseBytes(
            buildSplitCurvedCentrelineKml().toByteArray(Charsets.UTF_8),
            "NH48_Split.kml"
        ).getOrThrow()

        val cl = CentrelineGenerator.generateCentreline(pkg)
        assertTrue("Stitched centreline should cover full > 2.5 km corridor", cl.totalLengthMetres > 2_500.0)
        assertEquals(77.00000, cl.points.first().longitude, 0.0001)
        assertEquals(77.03000, cl.points.last().longitude, 0.0001)
        assertEquals(28.50500, cl.points.last().latitude, 0.0001)
        // Redundant collinear points in Part 1 and Part 3 should be simplified while keeping the curved bends
        assertTrue("Expected collinear simplification (< 10 pts), got ${cl.points.size}", cl.points.size < 10)
        assertTrue("Expected curved bend vertices preserved (>= 4 pts), got ${cl.points.size}", cl.points.size >= 4)
    }

    @Test
    fun automaticChainageGenerationSupportsAllIntervalsManualStartAndDirection() {
        val pkg = GlobalKmlKmzParser.parseBytes(
            buildDividedCarriagewayWithPolygonsKml().toByteArray(Charsets.UTF_8),
            "NH48_Corridor.kml"
        ).getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
        val identity = GlobalChainageCorrectionEngine.buildIdentitySingleCentrelineModel(cl)!!

        // 1. 250 m interval with manual start 28+000 increasing
        val res250 = GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = identity,
            chainageConfig = ChainageGenerationConfig(
                intervalPreset = ChainageIntervalPreset.INTERVAL_250M,
                manualStartChainageMetres = 28_000L,
                direction = AlignmentDirection.INCREASING
            )
        ).getOrThrow()

        assertTrue("Chainage progression must be valid", res250.chainageProgressionValid)
        assertEquals("28+000", res250.correctedStartChainage.format())
        assertTrue("End chainage should exceed 29+500", res250.correctedEndChainage.metres > 29_500L)
        assertTrue("Expected >= 8 stations at 250 m interval", res250.correctedPlacemarks.size >= 8)
        // Strictly monotonic increasing without duplicates
        for (i in 0 until res250.correctedPlacemarks.size - 1) {
            assertTrue(
                "Stations must strictly increase",
                res250.correctedPlacemarks[i + 1].correctedChainage.metres > res250.correctedPlacemarks[i].correctedChainage.metres
            )
        }

        // 2. Custom 200 m interval with manual start 125+500 decreasing
        val resCustomDec = GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = identity,
            chainageConfig = ChainageGenerationConfig(
                intervalPreset = ChainageIntervalPreset.CUSTOM,
                customIntervalMetres = 200.0,
                manualStartChainageMetres = 125_500L,
                direction = AlignmentDirection.DECREASING
            )
        ).getOrThrow()

        assertTrue("Decreasing chainage progression must be valid", resCustomDec.chainageProgressionValid)
        assertEquals("125+500", resCustomDec.correctedStartChainage.format())
        assertTrue("End chainage must decrease below 124+000", resCustomDec.correctedEndChainage.metres < 124_000L)
        for (i in 0 until resCustomDec.correctedPlacemarks.size - 1) {
            assertTrue(
                "Stations must strictly decrease",
                resCustomDec.correctedPlacemarks[i + 1].correctedChainage.metres < resCustomDec.correctedPlacemarks[i].correctedChainage.metres
            )
        }
    }

    @Test
    fun singleCentrelineExportsRemoveRedundantPolygonsPassFullValidationAndParseInCtecs() {
        val pkg = GlobalKmlKmzParser.parseBytes(
            buildDividedCarriagewayWithPolygonsKml().toByteArray(Charsets.UTF_8),
            "NH48_Corridor.kml"
        ).getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
        val identity = GlobalChainageCorrectionEngine.buildIdentitySingleCentrelineModel(cl)!!
        val converted = GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = identity,
            chainageConfig = ChainageGenerationConfig(
                intervalPreset = ChainageIntervalPreset.INTERVAL_500M,
                manualStartChainageMetres = 10_000L
            )
        ).getOrThrow()

        assertEquals(
            "NH48_Corridor_Centreline_Chainage.kml",
            GlobalKmlKmzExporter.buildSingleCentrelineFileName("NH48_Corridor", GlobalExportFormat.STANDARD_KML)
        )
        assertEquals(
            "NH48_Corridor_Centreline_Chainage.kmz",
            GlobalKmlKmzExporter.buildSingleCentrelineFileName("NH48_Corridor", GlobalExportFormat.STANDARD_KMZ)
        )
        assertEquals(
            "NH48_Corridor_CTECS_Compatible.kmz",
            GlobalKmlKmzExporter.buildSingleCentrelineFileName("NH48_Corridor", GlobalExportFormat.CTECS_COMPATIBLE_KMZ)
        )

        val tempDir = File(System.getProperty("java.io.tmpdir"), "ctecs_enhanced_kmz_${System.nanoTime()}").apply { mkdirs() }
        try {
            // 1. Export Single Centreline KML
            val kmlArt = GlobalKmlKmzExporter.exportToDirectory(
                pkg = pkg,
                converted = converted,
                format = GlobalExportFormat.STANDARD_KML,
                outputDirectory = tempDir,
                customFileName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.STANDARD_KML),
                singleCentrelineOnly = true
            ).getOrThrow()
            assertTrue("KML validation report should pass", kmlArt.validationReport?.isValid == true)
            val kmlText = File(kmlArt.filePath).readText(Charsets.UTF_8)
            assertTrue("KML must include clampToGround", kmlText.contains("<altitudeMode>clampToGround</altitudeMode>"))
            assertTrue("KML must include Start & End folder", kmlText.contains("Start &amp; End Points"))
            assertFalse("Clean Single Centreline KML must omit redundant CAD polygons", kmlText.contains("<Polygon>"))
            assertEquals("Clean Single Centreline KML must have exactly 1 LineString", 1, Regex("<LineString>").findAll(kmlText).count())

            // 2. Export Single Centreline KMZ
            val kmzArt = GlobalKmlKmzExporter.exportToDirectory(
                pkg = pkg,
                converted = converted,
                format = GlobalExportFormat.STANDARD_KMZ,
                outputDirectory = tempDir,
                customFileName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.STANDARD_KMZ),
                singleCentrelineOnly = true
            ).getOrThrow()
            assertTrue("KMZ validation report should pass", kmzArt.validationReport?.isValid == true)
            val kmzEntries = mutableListOf<String>()
            ZipInputStream(ByteArrayInputStream(File(kmzArt.filePath).readBytes())).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    kmzEntries.add(e.name)
                    e = zis.nextEntry
                }
            }
            assertTrue("KMZ must contain root doc.kml", kmzEntries.contains("doc.kml"))

            // 3. Export CTECS-Compatible KMZ and round-trip through unmodified CTECS KmzParser
            val ctecsArt = GlobalKmlKmzExporter.exportToDirectory(
                pkg = pkg,
                converted = converted,
                format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                outputDirectory = tempDir,
                customFileName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ),
                singleCentrelineOnly = true
            ).getOrThrow()
            assertTrue("CTECS KMZ validation report should pass", ctecsArt.validationReport?.isValid == true)
            val parsed = KmzParser.parse(ByteArrayInputStream(File(ctecsArt.filePath).readBytes()), ctecsArt.fileName)
            assertEquals("CTECS KMZ must have exactly 1 clean alignment", 1, parsed.alignments.size)
            assertEquals("10+000", parsed.startChainage?.format())
            assertTrue("CTECS KMZ should load all generated chainage markers", parsed.markers.size == converted.correctedPlacemarks.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun exportValidationRejectsCorruptXmlAndCorruptZip() {
        val pkg = GlobalKmlKmzParser.parseBytes(
            buildDividedCarriagewayWithPolygonsKml().toByteArray(Charsets.UTF_8),
            "NH48_Corridor.kml"
        ).getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
        val converted = GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = GlobalChainageCorrectionEngine.buildIdentitySingleCentrelineModel(cl)!!
        ).getOrThrow()

        val badXmlReport = GlobalKmlKmzExporter.validateExportBytes(
            bytes = "<kml><Document><broken".toByteArray(Charsets.UTF_8),
            fileName = "broken.kml",
            format = GlobalExportFormat.STANDARD_KML,
            converted = converted
        )
        assertFalse("Corrupt XML must fail validation", badXmlReport.isValid)

        val badZipReport = GlobalKmlKmzExporter.validateExportBytes(
            bytes = "NOT_A_ZIP_FILE".toByteArray(Charsets.UTF_8),
            fileName = "broken.kmz",
            format = GlobalExportFormat.STANDARD_KMZ,
            converted = converted
        )
        assertFalse("Corrupt KMZ archive must fail validation", badZipReport.isValid)
    }

    @Test
    fun minimalistTwoOptionUiSingleCentrelineWorkflowAndLightModeRenderCleanly() {
        val pkg = GlobalKmlKmzParser.parseBytes(
            buildDividedCarriagewayWithPolygonsKml().toByteArray(Charsets.UTF_8),
            "NH48_Corridor.kml"
        ).getOrThrow()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                GlobalChainageCorrectionScreen(
                    locationState = LocationState(),
                    activeProject = null,
                    onBack = {},
                    initialPackage = pkg
                )
            }
        }

        // Verify minimalist 2 primary options & uploaded file metadata + Remove button
        composeRule.onNodeWithText("KMZ / KML Converter").assertIsDisplayed()
        composeRule.onNodeWithText("Upload KMZ / KML").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_remove_file_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_mode_correction"))
        composeRule.onNodeWithText("Convert KMZ – Global Chainage Correction & Calibration").assertIsDisplayed()

        // Generate centreline
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_generate_centreline_button"))
        composeRule.onNodeWithTag("gcc_generate_centreline_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Approve").fetchSemanticsNodes().isNotEmpty()
        }

        // Select 250 m interval, enter manual start chainage 28+000, and convert single centreline with 0 offset
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_chainage_config_card"))
        composeRule.onNodeWithTag("gcc_interval_250m").performClick()
        composeRule.onNodeWithTag("gcc_manual_start_chainage_input").performTextInput("28+000")
        composeRule.onNodeWithTag("gcc_convert_single_centreline_button").performClick()

        // Verify all 3 validated export + SAF Save-to-Storage buttons appear
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_export_kml_button"))
        composeRule.onNodeWithTag("gcc_export_kml_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_kml_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_export_kmz_button"))
        composeRule.onNodeWithTag("gcc_export_kmz_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_kmz_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_export_ctecs_kmz_button"))
        composeRule.onNodeWithTag("gcc_export_ctecs_kmz_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gcc_save_storage_ctecs_button").assertIsDisplayed()

        // Export CTECS-Compatible KMZ and verify Export Validation checklist appears
        composeRule.onNodeWithTag("gcc_export_ctecs_kmz_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Share").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_export_validation_card"))
        composeRule.onNodeWithTag("gcc_export_validation_card").assertIsDisplayed()

        // Test Remove File resets cleanly to empty minimalist state
        composeRule.onNodeWithTag("gcc_converter_list")
            .performScrollToNode(hasTestTag("gcc_remove_file_button"))
        composeRule.onNodeWithTag("gcc_remove_file_button").performClick()
        composeRule.onNodeWithText("Select KML / KMZ").assertIsDisplayed()
    }

    @Test
    fun converterScreenSupportsLightModeWhenEmpty() {
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                GlobalChainageCorrectionScreen(
                    locationState = LocationState(),
                    activeProject = null,
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("KMZ / KML Converter").assertIsDisplayed()
        composeRule.onNodeWithText("Upload KMZ / KML").assertIsDisplayed()
        composeRule.onNodeWithText("Convert KMZ – Global Chainage Correction & Calibration").assertIsDisplayed()
    }
}
