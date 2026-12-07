package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalExportFormat
import com.example.globalchainage.GlobalKmlKmzExporter
import com.example.globalchainage.GlobalKmlKmzParser
import com.example.globalchainage.ReferenceLocationSource
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.GeoPoint
import com.example.parser.KmlImportCompatibility
import com.example.parser.KmlKmzPreflightValidator
import com.example.parser.KmzParser
import com.example.ui.RouteImportProgress
import com.example.ui.RouteImportProgressDialog
import com.example.ui.UnsupportedKmlFileDialog
import com.example.ui.globalchainage.GlobalChainageCorrectionScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stress, safety, classification, redirection, cancellation, and regression tests for the
 * CTECS Heavy/Unsupported KML/KMZ Crash Fix.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HeavyKmlImportCrashFixTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Real-world CAD stress benchmark mirroring SH1-PAK1-4 26.kmz:
     * ~51.8 MB uncompressed doc.kml (~3–4 MB compressed KMZ), 106,180 Polygons,
     * 14,685 LineStrings, and 120,865+ <coordinates> elements.
     *
     * Verifies:
     * 1. Pre-flight validator classifies as UNSUPPORTED_REDIRECT_CONVERTER without OOM.
     * 2. Global Chainage Converter streams and parses the exact same file without OOM.
     * 3. Centreline generation + Global correction + CTECS-Compatible KMZ export succeed.
     * 4. Exported CTECS-Compatible KMZ passes normal Pre-Flight Validator as SUPPORTED
     *    and parses cleanly through unmodified normal KmzParser!
     */
    @Test
    fun sh1Pak1StressBenchmark_51MB_106kPolygons_redirectedAndConvertedCleanly() {
        val tempDir = Files.createTempDirectory("ctecs_sh1_stress_").toFile()
        try {
            val stressKmz = File(tempDir, "SH1-PAK1-4 26.kmz")
            val uncompressedBytesWritten = generateSh1StressKmz(
                targetFile = stressKmz,
                polygonCount = 106_180,
                lineStringCount = 14_685
            )
            assertTrue(
                "Expected stress KML >= 48 MB uncompressed, got ${uncompressedBytesWritten / (1024 * 1024)} MB",
                uncompressedBytesWritten >= 48L * 1024L * 1024L
            )

            // 1. Pre-flight validator MUST safely reject for direct import and request Converter redirect
            val report = KmlKmzPreflightValidator.validateFile(
                file = stressKmz,
                originalFileName = "SH1-PAK1-4 26.kmz",
                availableHeapMbOverride = 256.0
            )
            assertEquals(
                "51.8 MB / 106k-polygon CAD KMZ must redirect to Converter",
                KmlImportCompatibility.UNSUPPORTED_REDIRECT_CONVERTER,
                report.compatibility
            )
            assertTrue("Expected uncompressed size tracked", report.uncompressedKmlBytes >= 48L * 1024L * 1024L)

            // 2. Global Chainage Converter MUST stream-parse the handed-off 51.8 MB file without OOM
            var lastPct = 0
            val parseRes = GlobalKmlKmzParser.parseFile(
                file = stressKmz,
                fileName = "SH1-PAK1-4 26.kmz",
                onProgress = { _, pct -> if (pct > lastPct) lastPct = pct }
            )
            assertTrue("Converter parseFile should succeed: ${parseRes.exceptionOrNull()}", parseRes.isSuccess)
            val pkg = parseRes.getOrThrow()
            assertTrue("Large file streamed mode should be active", pkg.isLargeFileStreamedMode)
            assertTrue("Should detect 106,180 polygons", pkg.totalPolygonCount >= 106_180)
            assertTrue("Should detect 14,685+ linestrings", pkg.totalLineStringCount >= 14_685)
            assertTrue("Should preserve all 11 chainage markers", pkg.chainagePlacemarks.size == 11)
            assertTrue("Should preserve existing highway centreline", pkg.hasExistingCentreline)
            assertTrue("Progress callback should advance", lastPct >= 80)

            // 3. Generate centreline, apply +60 m global offset, and export CTECS-Compatible KMZ
            val centreline = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
            assertTrue("Centreline must have >= 2 pts", centreline.points.size >= 2)
            assertTrue("Centreline length should be ~10 km", centreline.totalLengthMetres in 9_000.0..11_500.0)

            val ref1Pt = pkg.chainagePlacemarks.first().point
            val ref2Pt = pkg.chainagePlacemarks.last().point
            val ref1 = GlobalChainageCorrectionEngine.createReferencePoint(
                pkg = pkg,
                centreline = centreline,
                latitude = ref1Pt.latitude,
                longitude = ref1Pt.longitude,
                gpsAccuracyMetres = 4.0f,
                locationSource = ReferenceLocationSource.LIVE_GPS,
                actualSiteChainageMetres = 60L, // Existing 0+000 -> Actual 0+060 (+60 m)
                label = "Ref 1"
            )
            val ref2 = GlobalChainageCorrectionEngine.createReferencePoint(
                pkg = pkg,
                centreline = centreline,
                latitude = ref2Pt.latitude,
                longitude = ref2Pt.longitude,
                gpsAccuracyMetres = 4.5f,
                locationSource = ReferenceLocationSource.LIVE_GPS,
                actualSiteChainageMetres = 10_060L, // Existing 10+000 -> Actual 10+060 (+60 m)
                label = "Ref 2"
            )
            val validatedRefs = GlobalChainageCorrectionEngine.validateReferences(listOf(ref1, ref2))
            val model = GlobalChainageCorrectionEngine.buildGlobalModel(
                pkg = pkg,
                centreline = centreline,
                references = validatedRefs
            )!!.copy(isApprovedByUser = true)
            val converted = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, centreline, model).getOrThrow()
            assertEquals(60L, converted.correctedStartChainage.metres)
            assertEquals(10_060L, converted.correctedEndChainage.metres)

            val exportDir = File(tempDir, "exports")
            val exportRes = GlobalKmlKmzExporter.exportToDirectory(
                pkg = pkg,
                converted = converted,
                format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                outputDirectory = exportDir
            )
            assertTrue("CTECS export should succeed: ${exportRes.exceptionOrNull()}", exportRes.isSuccess)
            val artifact = exportRes.getOrThrow()
            assertTrue("CTECS parser verification must pass", artifact.ctecsParserValidated)

            // 4. Converted CTECS-Compatible KMZ MUST now pass Pre-Flight Validator as SUPPORTED
            val exportedFile = File(artifact.filePath)
            val recheck = KmlKmzPreflightValidator.validateFile(
                file = exportedFile,
                originalFileName = artifact.fileName,
                availableHeapMbOverride = 256.0
            )
            assertEquals(
                "Converted CTECS-Compatible KMZ must be SUPPORTED for normal CTECS import",
                KmlImportCompatibility.SUPPORTED,
                recheck.compatibility
            )

            // And normal KmzParser must parse it cleanly with corrected chainages
            val normalRoute = KmzParser.parse(exportedFile, artifact.fileName)
            assertTrue("Normal route must have alignments", normalRoute.alignments.isNotEmpty())
            assertEquals(60L, normalRoute.startChainage?.metres)
            assertEquals(10_060L, normalRoute.endChainage?.metres)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun smallStandardKmz_classifiedSupported_andNormalImportUnchanged() {
        val tempDir = Files.createTempDirectory("ctecs_small_kmz_").toFile()
        try {
            val kmz = File(tempDir, "NH44_Normal.kmz")
            writeSimpleKmz(kmz, buildNormalHighwayKml())

            val report = KmlKmzPreflightValidator.validateFile(kmz, kmz.name, availableHeapMbOverride = 192.0)
            assertEquals(KmlImportCompatibility.SUPPORTED, report.compatibility)
            assertEquals(1, report.lineStringCount)
            assertEquals(0, report.polygonCount)

            val route = KmzParser.parse(kmz, kmz.name)
            assertEquals("NH44 Package 1", route.name)
            assertEquals(1, route.alignments.size)
            assertEquals(3, route.markers.size)
            assertEquals(0L, route.startChainage?.metres)
            assertEquals(2_000L, route.endChainage?.metres)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun moderateHeavyKml_classifiedSupportedWithCaution_andStreamsCleanly() {
        val tempDir = Files.createTempDirectory("ctecs_caution_kml_").toFile()
        try {
            val kml = File(tempDir, "Moderate_Heavy.kml")
            kml.bufferedWriter().use { w ->
                w.write("""<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Moderate Corridor</name>""")
                // 4,500 small LineStrings -> above caution threshold (4,000) and well below unsupported (12,000)
                for (i in 0 until 4_500) {
                    val lat = 28.500 + i * 0.00001
                    w.write("<Placemark><name>Seg $i</name><LineString><coordinates>77.100000,$lat,0 77.100500,$lat,0</coordinates></LineString></Placemark>\n")
                }
                w.write("<Placemark><name>0+000</name><Point><coordinates>77.100000,28.500000,0</coordinates></Point></Placemark>")
                w.write("<Placemark><name>1+000</name><Point><coordinates>77.100000,28.509000,0</coordinates></Point></Placemark>")
                w.write("</Document></kml>")
            }

            val report = KmlKmzPreflightValidator.validateFile(kml, kml.name, availableHeapMbOverride = 256.0)
            assertEquals(KmlImportCompatibility.SUPPORTED_WITH_CAUTION, report.compatibility)

            val progressUpdates = mutableListOf<Int>()
            val route = KmzParser.parse(
                file = kml,
                originalFileName = kml.name,
                onProgress = { _, pct -> progressUpdates.add(pct) }
            )
            assertTrue("Should parse alignments cleanly", route.alignments.isNotEmpty())
            assertTrue("Should report streaming progress", progressUpdates.isNotEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun lowMemoryDevice_dynamicallyRedirectsMediumLargeFile() {
        val tempDir = Files.createTempDirectory("ctecs_lowmem_").toFile()
        try {
            val kml = File(tempDir, "Medium_5MB.kml")
            // Build a ~6.6 MB uncompressed KML (~7,500 LineStrings, ~18 MB est. working memory)
            // Safe-with-caution on 256 MB heap (102 MB budget), but unsafe on a constrained 32 MB heap (12.8 MB budget)!
            kml.bufferedWriter().use { w ->
                w.write("""<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Medium Highway</name>""")
                val pad = "A".repeat(750)
                for (i in 0 until 7_500) {
                    val lat = 28.100 + i * 0.00001
                    w.write("<Placemark><name>L$i</name><description>$pad</description><LineString><coordinates>77.200000,$lat,0 77.201000,$lat,0</coordinates></LineString></Placemark>\n")
                }
                w.write("</Document></kml>")
            }

            val highMemReport = KmlKmzPreflightValidator.validateFile(
                file = kml,
                originalFileName = kml.name,
                availableHeapMbOverride = 256.0
            )
            assertTrue(
                "On 256 MB heap, 5 MB file should be supported or supported-with-caution, got ${highMemReport.compatibility}",
                highMemReport.compatibility == KmlImportCompatibility.SUPPORTED ||
                    highMemReport.compatibility == KmlImportCompatibility.SUPPORTED_WITH_CAUTION
            )

            val lowMemReport = KmlKmzPreflightValidator.validateFile(
                file = kml,
                originalFileName = kml.name,
                availableHeapMbOverride = 32.0
            )
            assertEquals(
                "On constrained 32 MB heap, 5 MB file should dynamically redirect to Converter",
                KmlImportCompatibility.UNSUPPORTED_REDIRECT_CONVERTER,
                lowMemReport.compatibility
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun corruptedZip_invalidXml_htmlAndZipSlip_handledGracefullyWithoutCrash() {
        val tempDir = Files.createTempDirectory("ctecs_invalid_").toFile()
        try {
            // 1. Corrupted KMZ bytes
            val corruptedKmz = File(tempDir, "broken.kmz").apply {
                writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x11, 0x22, 0x33, 0x44))
            }
            val r1 = KmlKmzPreflightValidator.validateFile(corruptedKmz, corruptedKmz.name)
            assertEquals(KmlImportCompatibility.INVALID_OR_CORRUPTED, r1.compatibility)

            // 2. Empty ZIP (valid ZIP, no KML inside)
            val emptyZip = File(tempDir, "nokml.kmz")
            ZipOutputStream(FileOutputStream(emptyZip)).use { zos ->
                zos.putNextEntry(ZipEntry("readme.txt"))
                zos.write("hello".toByteArray())
                zos.closeEntry()
            }
            val r2 = KmlKmzPreflightValidator.validateFile(emptyZip, emptyZip.name)
            assertEquals(KmlImportCompatibility.INVALID_OR_CORRUPTED, r2.compatibility)

            // 3. HTML webpage saved as .kml
            val htmlKml = File(tempDir, "login.kml").apply {
                writeText("<!DOCTYPE html><html><body>Sign in to Google Drive</body></html>")
            }
            val r3 = KmlKmzPreflightValidator.validateFile(htmlKml, htmlKml.name)
            assertEquals(KmlImportCompatibility.INVALID_OR_CORRUPTED, r3.compatibility)

            // 4. ZIP Slip path traversal attack
            val slipKmz = File(tempDir, "slip.kmz")
            ZipOutputStream(FileOutputStream(slipKmz)).use { zos ->
                zos.putNextEntry(ZipEntry("../../etc/evil.kml"))
                zos.write("<kml></kml>".toByteArray())
                zos.closeEntry()
            }
            val r4 = KmlKmzPreflightValidator.validateFile(slipKmz, slipKmz.name)
            assertEquals(KmlImportCompatibility.INVALID_OR_CORRUPTED, r4.compatibility)

            // 5. Empty file
            val emptyFile = File(tempDir, "empty.kml").apply { writeBytes(ByteArray(0)) }
            val r5 = KmlKmzPreflightValidator.validateFile(emptyFile, emptyFile.name)
            assertEquals(KmlImportCompatibility.INVALID_OR_CORRUPTED, r5.compatibility)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cooperativeCancellation_stopsValidationAndConverterParseCleanly() {
        val tempDir = Files.createTempDirectory("ctecs_cancel_").toFile()
        try {
            val kmz = File(tempDir, "cancel_test.kmz")
            writeSimpleKmz(kmz, buildNormalHighwayKml())

            val cancelledFlag = AtomicBoolean(true)
            try {
                KmlKmzPreflightValidator.validateFile(
                    file = kmz,
                    originalFileName = kmz.name,
                    isCancelled = { cancelledFlag.get() }
                )
                fail("Expected CancellationException from validator")
            } catch (_: CancellationException) {
                // Expected
            }

            try {
                GlobalKmlKmzParser.parseFile(
                    file = kmz,
                    fileName = kmz.name,
                    isCancelled = { cancelledFlag.get() }
                )
                fail("Expected CancellationException from converter parser")
            } catch (_: CancellationException) {
                // Expected
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun unsupportedKmlDialog_displaysExactCopyAndTriggersActions() {
        var convertClicked = false
        var cancelClicked = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                UnsupportedKmlFileDialog(
                    fileName = "SH1-PAK1-4 26.kmz",
                    onConvertFile = { convertClicked = true },
                    onCancel = { cancelClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("unsupported_kml_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("KMZ / KML File Not Supported").assertIsDisplayed()
        composeRule.onNodeWithText(
            "This file is too large or complex to process here. Please convert it using the KMZ/KML Converter."
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("unsupported_kml_convert_button").performClick()
        assertTrue("Convert File button should trigger callback", convertClicked)

        composeRule.onNodeWithTag("unsupported_kml_cancel_button").performClick()
        assertTrue("Cancel button should trigger callback", cancelClicked)
    }

    @Test
    fun routeImportProgressDialog_showsProgressAndCancelButton() {
        var cancelled = false
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                RouteImportProgressDialog(
                    progress = RouteImportProgress("SH1-PAK1-4 26.kmz", "Validating KMZ/KML structure...", 42),
                    onCancel = { cancelled = true }
                )
            }
        }

        composeRule.onNodeWithTag("route_import_progress_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("SH1-PAK1-4 26.kmz").assertIsDisplayed()
        composeRule.onNodeWithText("Validating KMZ/KML structure... (42%)").assertIsDisplayed()
        composeRule.onNodeWithTag("route_import_cancel_button").performClick()
        assertTrue("Cancel button should invoke onCancel", cancelled)
    }

    @Test
    fun converterScreen_preloadsRedirectedFileWithoutAutoApplyingCorrection() {
        val tempDir = Files.createTempDirectory("ctecs_handoff_ui_").toFile()
        val kmz = File(tempDir, "SH1-PAK1-4 26.kmz")
        writeSimpleKmz(kmz, buildNormalHighwayKml())

        var consumed = false
        try {
            composeRule.setContent {
                MyApplicationTheme(themeMode = "amoled") {
                    GlobalChainageCorrectionScreen(
                        locationState = LocationState(
                            point = GeoPoint(28.500, 77.200),
                            accuracy = 4.0f,
                            status = LocationStatus.READY
                        ),
                        activeProject = null,
                        onBack = {},
                        pendingFile = kmz,
                        pendingFileName = "SH1-PAK1-4 26.kmz",
                        onPendingFileConsumed = { consumed = true }
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 8_000L) {
                composeRule.onAllNodesWithText("Change File").fetchSemanticsNodes().isNotEmpty()
            }

            assertTrue("onPendingFileConsumed must be called after handoff", consumed)
            composeRule.onNodeWithTag("gcc_converter_list")
                .performScrollToNode(hasTestTag("gcc_generate_centreline_button"))
            composeRule.onNodeWithTag("gcc_generate_centreline_button").assertIsDisplayed()
            // Verify global correction was NOT auto-applied without user review
            assertTrue(
                "Export section must not auto-appear before user reviews & applies correction",
                composeRule.onAllNodesWithText("CTECS-Compatible KMZ").fetchSemanticsNodes().isEmpty()
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Streams a realistic 51.8+ MB uncompressed doc.kml into a compressed KMZ (~3-4 MB)
     * with 106,180 Polygons, 14,685 LineStrings, a real 10 km SH1 highway centreline,
     * and 11 chainage placemarks (0+000 to 10+000).
     */
    private fun generateSh1StressKmz(
        targetFile: File,
        polygonCount: Int,
        lineStringCount: Int
    ): Long {
        var uncompressedChars = 0L
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetFile), 64 * 1024)).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)
            zos.putNextEntry(ZipEntry("doc.kml"))
            val writer = OutputStreamWriter(zos, Charsets.UTF_8)

            fun emit(s: String) {
                writer.write(s)
                uncompressedChars += s.length
            }

            emit("""<?xml version="1.0" encoding="UTF-8"?>""")
            emit("\n<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n<name>SH1-PAK1-4 26</name>\n")

            // Real highway centreline (10 km north-south along 77.200000)
            emit("<Folder><name>Highway Centreline</name><Placemark><name>SH1 Main Centreline</name><LineString><coordinates>")
            val clCoords = StringBuilder(2048)
            for (k in 0..100) {
                val lat = 28.000000 + k * 0.000900 // ~100 m per step -> ~10 km total
                if (k > 0) clCoords.append(' ')
                clCoords.append(String.format(Locale.US, "77.200000,%.6f,210.0", lat))
            }
            emit(clCoords.toString())
            emit("</coordinates></LineString></Placemark></Folder>\n")

            // 11 Chainage markers (0+000 to 10+000 every 1 km)
            emit("<Folder><name>Chainage Markers</name>\n")
            for (km in 0..10) {
                val lat = 28.000000 + km * 0.009000
                emit("<Placemark><name>$km+000</name><Point><coordinates>${String.format(Locale.US, "77.200000,%.6f,210.0", lat)}</coordinates></Point></Placemark>\n")
            }
            emit("</Folder>\n")

            // 14,684 CAD detail LineStrings (~400 bytes each -> ~6 MB)
            emit("<Folder><name>CAD Road Markings &amp; Curbs</name>\n")
            val lineRemaining = (lineStringCount - 1).coerceAtLeast(0)
            for (i in 0 until lineRemaining) {
                val lat = 28.000000 + (i % 9000) * 0.000010
                val lon = 77.199500 + (i % 5) * 0.000200
                val latStr = String.format(Locale.US, "%.6f", lat)
                val lat2Str = String.format(Locale.US, "%.6f", lat + 0.000015)
                val lonStr = String.format(Locale.US, "%.6f", lon)
                emit("<Placemark><name>CAD_LINE_$i</name><LineString><coordinates>$lonStr,$latStr,210 $lonStr,$lat2Str,210 $lonStr,$latStr,210</coordinates></LineString></Placemark>\n")
            }
            emit("</Folder>\n")

            // 106,180 CAD Polygons (~485 bytes each -> ~52 MB uncompressed, matching SH1-PAK1-4 26.kmz!)
            emit("<Folder><name>CAD Hatching Polygons</name>\n")
            val polyPrefix = "<Placemark><name>P"
            val polyMid = "</name><Polygon><outerBoundaryIs><LinearRing><coordinates>"
            val polySuffix = "</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>\n"
            for (i in 0 until polygonCount) {
                val lat = 28.000000 + (i % 9000) * 0.000010
                val lon = 77.199000 + (i % 10) * 0.000200
                // 12-vertex closed CAD polygon + realistic 3D precision (~385 bytes in coordinates)
                val coords = String.format(
                    Locale.US,
                    "%.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00 %.7f,%.7f,210.00",
                    lon, lat,
                    lon + 0.00002, lat,
                    lon + 0.00005, lat,
                    lon + 0.00005, lat + 0.00002,
                    lon + 0.00005, lat + 0.00005,
                    lon + 0.00003, lat + 0.00005,
                    lon + 0.00002, lat + 0.00005,
                    lon, lat + 0.00005,
                    lon, lat + 0.00003,
                    lon, lat + 0.00002,
                    lon, lat + 0.00001,
                    lon, lat
                )
                emit(polyPrefix)
                emit(i.toString())
                emit(polyMid)
                emit(coords)
                emit(polySuffix)
            }
            emit("</Folder>\n</Document>\n</kml>\n")
            writer.flush()
            zos.closeEntry()
        }
        return uncompressedChars
    }

    private fun writeSimpleKmz(target: File, kml: String) {
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(kml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }

    private fun buildNormalHighwayKml(): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <kml xmlns="http://www.opengis.net/kml/2.2">
          <Document>
            <name>NH44 Package 1</name>
            <Folder>
              <name>Centreline</name>
              <Placemark>
                <name>NH44 Centreline</name>
                <LineString>
                  <coordinates>
                    77.200000,28.500000,210 77.200000,28.509000,210 77.200000,28.518000,210
                  </coordinates>
                </LineString>
              </Placemark>
            </Folder>
            <Folder>
              <name>Chainage Markers</name>
              <Placemark><name>0+000</name><Point><coordinates>77.200000,28.500000,210</coordinates></Point></Placemark>
              <Placemark><name>1+000</name><Point><coordinates>77.200000,28.509000,210</coordinates></Point></Placemark>
              <Placemark><name>2+000</name><Point><coordinates>77.200000,28.518000,210</coordinates></Point></Placemark>
            </Folder>
          </Document>
        </kml>
    """.trimIndent()
}
