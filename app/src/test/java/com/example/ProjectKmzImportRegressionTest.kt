package com.example

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.PreferencesManager
import com.example.data.RouteRepository
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.parser.KmlImportCompatibility
import com.example.parser.KmlKmzPreflightValidator
import com.example.parser.KmzParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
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
 * End-to-end regression suite for CTECS Project KMZ/KML Import Processing using an exact structural
 * replica of "SH1-PAK1-4_26_Direct_CTECS (1).kmz":
 * - Compressed KMZ (~640 KB) / uncompressed doc.kml (~4.48 MB)
 * - 5 Placemarks
 * - 14,686 LineStrings (1 explicit "SH1-PAK1-4 Centreline" with 1,060 points + 14,685 in 4 MultiGeometries)
 * - 4 MultiGeometry elements
 * - ~93,670 coordinate tuples
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ProjectKmzImportRegressionTest {

    private lateinit var app: Application
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        tempDir = Files.createTempDirectory("ctecs_project_kmz_reg_").toFile()
        File(app.filesDir, "ctecs_centralized_projects_v1.json").delete()
        File(app.filesDir, "ctecs_centralized_projects_v1.json.bak").delete()
        File(app.filesDir, "imported_routes").deleteRecursively()
        ChainageMatcher.clearCache()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
        File(app.filesDir, "imported_routes").deleteRecursively()
        ChainageMatcher.clearCache()
    }

    /**
     * Generates a KMZ matching the exact reported structure of "SH1-PAK1-4_26_Direct_CTECS (1).kmz":
     * - 5 Placemarks (1 explicit "SH1-PAK1-4 Centreline" with exact 1,060 points + 4 MultiGeometry placemarks)
     * - 14,686 LineStrings total
     * - 4 MultiGeometry elements
     * - ~93,670 coordinate tuples
     * - ~4.48 MB uncompressed doc.kml (~640 KB compressed KMZ)
     */
    private fun generateSh1DirectCtecsKmz(
        targetFile: File,
        centrelineFirst: Boolean = true
    ): List<GeoPoint> {
        // Generate exact 1,060 distinct valid coordinate points along a realistic ~21.18 km highway (~20m spacing)
        val centrelinePoints = ArrayList<GeoPoint>(1060)
        val baseLat = 13.050000
        val baseLon = 77.520000
        val dLatPerStep = 0.000180 // ~20.0 m per vertex -> ~21.18 km corridor
        for (i in 0 until 1060) {
            val lat = baseLat + i * dLatPerStep
            val lon = baseLon + kotlin.math.sin(i * 0.015) * 0.00045
            val alt = 850.0 + (i % 40) * 0.25
            centrelinePoints.add(GeoPoint(lat, lon, alt))
        }

        // 4 supplementary MultiGeometry placemarks summing to 14,685 LineStrings:
        // 3672 + 3671 + 3671 + 3671 = 14,685 LineStrings.
        // With 6 tuples each (and a few 7-tuple lines) -> 14,685 * 6 + 4,500 + 1,060 ≈ 93,670 tuples (~4.48 MB KML).
        val mgCounts = intArrayOf(3672, 3671, 3671, 3671)

        fun writeCentrelinePlacemark(w: OutputStreamWriter) {
            w.write("<Folder><name>Alignment Centreline</name>\n")
            w.write("<Placemark><name>SH1-PAK1-4 Centreline</name><LineString><coordinates>")
            for (i in centrelinePoints.indices) {
                val p = centrelinePoints[i]
                if (i > 0) w.write(" ")
                w.write(String.format(Locale.US, "%.6f,%.6f,%.1f", p.longitude, p.latitude, p.altitude))
            }
            w.write("</coordinates></LineString></Placemark>\n")
            w.write("</Folder>\n")
        }

        fun writeSupplementaryMultiGeometries(w: OutputStreamWriter) {
            w.write("<Folder><name>Original CAD Details</name>\n")
            var globalIdx = 0
            for (mgIdx in mgCounts.indices) {
                w.write("<Placemark><name>Supplementary Layer ${mgIdx + 1}</name><MultiGeometry>\n")
                val count = mgCounts[mgIdx]
                for (j in 0 until count) {
                    val anchor = centrelinePoints[globalIdx % centrelinePoints.size]
                    val lateralOffset = 0.00018 * (mgIdx + 1)
                    // 6 or 7 tuples per fragment with full precision + tessellate -> ~93,670 tuples, ~4.48 MB doc.kml
                    val tupleCount = if (globalIdx < 4500) 7 else 6
                    w.write("      <LineString><tessellate>1</tessellate><coordinates>")
                    for (t in 0 until tupleCount) {
                        if (t > 0) w.write(" ")
                        val lon = anchor.longitude + lateralOffset + t * 0.00001234567
                        val lat = anchor.latitude + t * 0.00000987654
                        w.write(String.format(Locale.US, "%.12f,%.12f,0.0", lon, lat))
                    }
                    w.write("</coordinates></LineString>\n")
                    globalIdx++
                }
                w.write("</MultiGeometry></Placemark>\n")
            }
            w.write("</Folder>\n")
        }

        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetFile), 64 * 1024)).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            zos.putNextEntry(ZipEntry("doc.kml"))
            val writer = OutputStreamWriter(zos, Charsets.UTF_8)
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            writer.write("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>SH1-PAK1-4_26_Direct_CTECS</name>\n")
            if (centrelineFirst) {
                writeCentrelinePlacemark(writer)
                writeSupplementaryMultiGeometries(writer)
            } else {
                writeSupplementaryMultiGeometries(writer)
                writeCentrelinePlacemark(writer)
            }
            writer.write("</Document></kml>\n")
            writer.flush()
            zos.closeEntry()
        }

        return centrelinePoints
    }

    @Test
    fun sh1Pak1DirectCtecs_preflightValidatorAcceptsWithoutRedirect() {
        val kmzFile = File(tempDir, "SH1-PAK1-4_26_Direct_CTECS (1).kmz")
        generateSh1DirectCtecsKmz(kmzFile, centrelineFirst = true)

        val report = KmlKmzPreflightValidator.validateFile(
            file = kmzFile,
            originalFileName = "SH1-PAK1-4_26_Direct_CTECS (1).kmz",
            availableHeapMbOverride = 128.0
        )

        assertTrue(
            "Valid SH1-PAK1-4_26_Direct_CTECS KMZ must NOT be rejected or redirected! Got ${report.compatibility} (${report.internalReason})",
            report.compatibility == KmlImportCompatibility.SUPPORTED ||
                report.compatibility == KmlImportCompatibility.SUPPORTED_WITH_CAUTION
        )
        assertTrue("Expected explicit centreline detected in preflight", report.hasDetectedCentreline)
        assertEquals("SH1-PAK1-4 Centreline", report.detectedCentrelineName)
        assertEquals(5, report.placemarkCount)
        assertEquals(14_686, report.lineStringCount)
        assertEquals(4, report.multiGeometryCount)
        assertTrue(
            "Expected ~93,670 coordinate tuples, got ${report.estimatedCoordinateTuples}",
            report.estimatedCoordinateTuples in 90_000L..98_000L
        )
        assertTrue(
            "Expected uncompressed doc.kml around 3.5-5.5 MB, got ${report.uncompressedKmlBytes}",
            report.uncompressedKmlBytes in 3_000_000L..6_000_000L
        )

        // Even under tight 32 MB available heap, centreline-first streaming must remain safely supported
        val lowHeapReport = KmlKmzPreflightValidator.validateFile(
            file = kmzFile,
            originalFileName = "SH1-PAK1-4_26_Direct_CTECS (1).kmz",
            availableHeapMbOverride = 32.0
        )
        assertNotEquals(
            "32 MB heap should still safely stream valid 4.5 MB CTECS Direct KMZ",
            KmlImportCompatibility.UNSUPPORTED_REDIRECT_CONVERTER,
            lowHeapReport.compatibility
        )
    }

    @Test
    fun sh1Pak1DirectCtecs_streamingParsePreservesAll1060CentrelinePointsAndBoundsSupplementary() {
        val kmzFile = File(tempDir, "SH1-PAK1-4_26_Direct_CTECS (1).kmz")
        val expectedPoints = generateSh1DirectCtecsKmz(kmzFile, centrelineFirst = true)

        val progressStages = mutableListOf<Pair<String, Int>>()
        val startMs = System.currentTimeMillis()
        val route = KmzParser.parse(
            file = kmzFile,
            originalFileName = "SH1-PAK1-4_26_Direct_CTECS (1).kmz",
            onProgress = { stage, pct -> progressStages.add(stage to pct) }
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        val active = route.activeAlignment
        assertNotNull("Active alignment must be detected", active)
        assertEquals("SH1-PAK1-4 Centreline", active!!.name)
        assertEquals(
            "ALL 1,060 centreline coordinate points must be preserved without truncation",
            1060,
            active.points.size
        )

        // Verify exact coordinate order preservation (start, quarter, middle, end)
        for (idx in listOf(0, 265, 530, 795, 1059)) {
            assertEquals(expectedPoints[idx].latitude, active.points[idx].latitude, 1e-6)
            assertEquals(expectedPoints[idx].longitude, active.points[idx].longitude, 1e-6)
        }

        // Verify supplementary 14,685 MultiGeometry LineStrings do NOT pollute RouteData.alignments
        assertTrue(
            "Supplementary MultiGeometry LineStrings must remain bounded (got ${route.alignments.size})",
            route.alignments.size <= 5
        )
        assertEquals(active.id, route.alignments.first().id)

        // Verify accurate diagnostics counts from full streaming pass
        assertNotNull(route.diagnostics)
        assertEquals(5, route.diagnostics!!.rawPlacemarkCount)
        assertEquals(14_686, route.diagnostics!!.rawLineStringCount)
        assertEquals(4, route.diagnostics!!.multiGeometryCount)

        // Verify baseline chainage markers generated from the 1,060-point centreline (~21.18 km)
        assertTrue("Expected baseline chainage markers along 21 km centreline", route.markers.size >= 200)
        assertEquals(0L, route.startChainage?.metres)
        assertTrue(
            "Expected end chainage around 21.18 km, got ${route.endChainage?.metres}m",
            (route.endChainage?.metres ?: 0L) in 20_500L..22_000L
        )
        assertTrue("Streaming parse should be fast (< 8000ms), took ${elapsedMs}ms", elapsedMs < 8_000L)
        assertTrue("Expected streaming progress updates", progressStages.isNotEmpty())
    }

    @Test
    fun sh1Pak1DirectCtecs_reversePlacemarkOrder_stillPrioritizesExplicitCentreline() {
        val kmzFile = File(tempDir, "SH1-PAK1-4_26_Direct_CTECS_Reversed.kmz")
        val expectedPoints = generateSh1DirectCtecsKmz(kmzFile, centrelineFirst = false)

        val report = KmlKmzPreflightValidator.validateFile(
            file = kmzFile,
            originalFileName = kmzFile.name,
            availableHeapMbOverride = 128.0
        )
        assertNotEquals(
            "Valid file with Centreline after MultiGeometry must NOT redirect to converter",
            KmlImportCompatibility.UNSUPPORTED_REDIRECT_CONVERTER,
            report.compatibility
        )
        assertTrue("Preflight must still detect Centreline even when last", report.hasDetectedCentreline)

        val route = KmzParser.parse(kmzFile, kmzFile.name)
        val active = route.activeAlignment
        assertNotNull(active)
        assertEquals("SH1-PAK1-4 Centreline", active!!.name)
        assertEquals(1060, active.points.size)
        assertEquals(expectedPoints.first().latitude, active.points.first().latitude, 1e-6)
        assertEquals(expectedPoints.last().latitude, active.points.last().latitude, 1e-6)
        assertTrue("Alignments list must remain cleanly bounded", route.alignments.size <= 5)
    }

    @Test
    fun sh1Pak1DirectCtecs_fullProjectImportPersistenceGpsMatchingCalibrationAndRestart() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = PreferencesManager(app)
        val routeRepo = RouteRepository(app, db.routeDao(), prefs, scope)
        val projectRepo = CentralizedProjectRepository(File(app.filesDir, "ctecs_centralized_projects_v1.json"))

        try {
            // 1. Create an existing active Project A with a small standard route to verify it is NOT overwritten
            val smallKmlA = File(tempDir, "Existing_Project_A.kml").apply {
                writeText(
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Existing Highway A</name>
                    <Placemark><name>Main Alignment A</name><LineString><coordinates>
                    76.000000,12.000000,0 76.010000,12.000000,0 76.020000,12.000000,0
                    </coordinates></LineString></Placemark>
                    </Document></kml>
                    """.trimIndent()
                )
            }
            val importA = routeRepo.importRouteFromUri(
                uri = Uri.fromFile(smallKmlA),
                displayName = smallKmlA.name,
                activateImmediately = true,
                forceNewId = true
            )
            assertTrue("Project A route import should succeed", importA.isSuccess)
            val routeA = importA.getOrThrow()
            assertEquals(routeA.id, routeRepo.activeRouteData.value?.id)

            // 2. Simulate Create New Project -> Project Highway Alignment importing SH1-PAK1-4_26_Direct_CTECS (1).kmz
            val sh1Kmz = File(tempDir, "SH1-PAK1-4_26_Direct_CTECS (1).kmz")
            val expectedPoints = generateSh1DirectCtecsKmz(sh1Kmz, centrelineFirst = true)

            val importSh1 = routeRepo.importRouteFromUri(
                uri = Uri.fromFile(sh1Kmz),
                displayName = "SH1-PAK1-4_26_Direct_CTECS (1).kmz",
                activateImmediately = false, // Create New Project stages without overwriting active Project A
                forceNewId = true
            )
            assertTrue(
                "Project Highway Alignment import must succeed directly without redirect! Error: ${importSh1.exceptionOrNull()}",
                importSh1.isSuccess
            )
            val sh1Route = importSh1.getOrThrow()

            // Verify existing active Project A alignment was NOT overwritten
            assertEquals(
                "Importing for a new project must NOT overwrite currently active Project A alignment",
                routeA.id,
                routeRepo.activeRouteData.value?.id
            )

            // Link imported SH1 route to new Project B via CentralizedProjectRepository
            val projectB = projectRepo.createProject(
                project = com.example.model.ManagedProject(
                    id = "SH1-PAK1-4",
                    projectCode = "SH1-PAK1-4",
                    name = "SH1 Package 1-4 Highway",
                    startChainage = "0+000",
                    endChainage = "21+200",
                    primaryRouteId = sh1Route.id,
                    associatedRouteIds = listOf(sh1Route.id)
                ),
                activateImmediately = true
            )
            assertEquals(sh1Route.id, projectB.primaryRouteId)
            assertTrue(projectB.associatedRouteIds.contains(sh1Route.id))

            // Activate Project B's route
            routeRepo.setActiveRoute(sh1Route.id)
            val loadedActive = routeRepo.activeRouteData.value
            assertNotNull(loadedActive)
            assertEquals(sh1Route.id, loadedActive!!.id)
            assertEquals("SH1-PAK1-4 Centreline", loadedActive.activeAlignment!!.name)
            assertEquals(1060, loadedActive.activeAlignment!!.points.size)

            // 3. Verify GPS matching & original chainage calculation along the 1,060-point centreline
            ChainageMatcher.clearCache()
            val midPt = expectedPoints[530] // Midpoint (~10,600 m along ~21,180 m corridor)
            val matchMid = ChainageMatcher.match(
                gpsPoint = midPt,
                gpsAccuracy = 4.0f,
                routeData = loadedActive
            )
            assertNotEquals(MatchConfidence.NO_MATCH, matchMid.confidence)
            assertNotNull(matchMid.chainage)
            assertTrue(
                "GPS fix at midpoint vertex 530 should match near ~10,600m, got ${matchMid.chainage?.metres}m",
                matchMid.chainage!!.metres in 10_200L..11_000L
            )
            assertTrue("Cross-track offset on centreline vertex should be < 5m", matchMid.offsetMetres < 5.0)
            val originalMidMetres = matchMid.chainage!!.metres

            // 4. Verify Local Smart Calibration (±2.5 km) works without altering original chainage
            val localCal = KmzManualCalibration(
                id = "cal-sh1-local-1",
                routeId = loadedActive.id,
                alignmentId = loadedActive.activeAlignment!!.id,
                alignmentName = loadedActive.activeAlignment!!.name,
                originalKmzMetres = originalMidMetres,
                manualReferenceMetres = originalMidMetres + 350L,
                anchorDistanceAlongMetres = matchMid.distanceAlongAlignmentMetres,
                anchorLatitude = midPt.latitude,
                anchorLongitude = midPt.longitude,
                coverageRadiusMetres = 2_500.0,
                isEnabled = true
            )
            val calibratedMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(
                kmzMatch = matchMid,
                routeData = loadedActive,
                calibrations = mapOf(localCal.id to localCal)
            )
            assertEquals(ChainageSource.CUSTOM_CORRECTION, calibratedMatch.source)
            assertEquals(originalMidMetres + 350L, calibratedMatch.chainage!!.metres)
            assertEquals(
                "Original uncorrected chainage must be preserved",
                originalMidMetres,
                calibratedMatch.rawUncorrectedChainage!!.metres
            )
            // Original route alignment coordinates remain untouched
            assertEquals(1060, loadedActive.activeAlignment!!.points.size)
            assertEquals(expectedPoints[530].latitude, loadedActive.activeAlignment!!.points[530].latitude, 1e-6)

            // 5. Verify Global Calibration (full-corridor coverage across entire 21.18 km) works accurately
            //    without altering original chainages or corrupting the 1,060-point source alignment
            val endPt = expectedPoints[1000]
            val matchEnd = ChainageMatcher.match(
                gpsPoint = endPt,
                gpsAccuracy = 4.0f,
                routeData = loadedActive
            )
            assertNotNull(matchEnd.chainage)
            val originalEndMetres = matchEnd.chainage!!.metres
            val globalCal = KmzManualCalibration(
                id = "cal-sh1-global-1",
                routeId = loadedActive.id,
                alignmentId = loadedActive.activeAlignment!!.id,
                alignmentName = loadedActive.activeAlignment!!.name,
                originalKmzMetres = originalMidMetres,
                manualReferenceMetres = originalMidMetres + 1200L,
                anchorDistanceAlongMetres = matchMid.distanceAlongAlignmentMetres,
                anchorLatitude = midPt.latitude,
                anchorLongitude = midPt.longitude,
                coverageRadiusMetres = 50_000.0,
                isEnabled = true
            )
            val globalCalibratedEnd = KmzCalibrationEngine.applyCalibrationToMatchResult(
                kmzMatch = matchEnd,
                routeData = loadedActive,
                calibrations = mapOf(globalCal.id to globalCal)
            )
            assertEquals(ChainageSource.CUSTOM_CORRECTION, globalCalibratedEnd.source)
            assertEquals(originalEndMetres + 1200L, globalCalibratedEnd.chainage!!.metres)
            assertEquals(originalEndMetres, globalCalibratedEnd.rawUncorrectedChainage!!.metres)
            assertEquals(1060, loadedActive.activeAlignment!!.points.size)

            // 6. Simulate App Restart & Project Reopening with a fresh RouteRepository instance
            val restartedRepo = RouteRepository(app, db.routeDao(), prefs, scope)
            restartedRepo.loadRouteById(projectB.primaryRouteId!!)
            val reopenedRoute = restartedRepo.activeRouteData.value
            assertNotNull("Imported alignment must survive app restart & project reopening", reopenedRoute)
            assertEquals(sh1Route.id, reopenedRoute!!.id)
            assertEquals("SH1-PAK1-4 Centreline", reopenedRoute.activeAlignment!!.name)
            assertEquals(1060, reopenedRoute.activeAlignment!!.points.size)
            assertEquals(expectedPoints.first().latitude, reopenedRoute.activeAlignment!!.points.first().latitude, 1e-6)
            assertEquals(expectedPoints.last().latitude, reopenedRoute.activeAlignment!!.points.last().latitude, 1e-6)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun cooperativeCancellation_smallFiles_andCorruptFiles_behaveSafely() {
        val sh1Kmz = File(tempDir, "SH1-PAK1-4_26_Direct_CTECS_Cancel.kmz")
        generateSh1DirectCtecsKmz(sh1Kmz, centrelineFirst = true)

        // 1. Cooperative cancellation during MultiGeometry streaming aborts cleanly
        val cancelFlag = AtomicBoolean(false)
        var progressCalls = 0
        try {
            KmzParser.parse(
                file = sh1Kmz,
                originalFileName = sh1Kmz.name,
                onProgress = { _, _ ->
                    progressCalls++
                    if (progressCalls >= 2) cancelFlag.set(true)
                },
                isCancelled = { cancelFlag.get() }
            )
            fail("Expected CancellationException when user cancels mid-stream")
        } catch (_: CancellationException) {
            // Expected clean abort
        }

        // 2. Ordinary small KML file still passes as SUPPORTED
        val smallKml = File(tempDir, "small_highway.kml").apply {
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Small Road</name>
                <Placemark><name>0+000</name><Point><coordinates>77.1000,28.5000,0</coordinates></Point></Placemark>
                <Placemark><name>0+500</name><Point><coordinates>77.1050,28.5000,0</coordinates></Point></Placemark>
                <Placemark><name>Road Line</name><LineString><coordinates>77.1000,28.5000,0 77.1050,28.5000,0</coordinates></LineString></Placemark>
                </Document></kml>
                """.trimIndent()
            )
        }
        val smallReport = KmlKmzPreflightValidator.validateFile(smallKml, smallKml.name)
        assertEquals(KmlImportCompatibility.SUPPORTED, smallReport.compatibility)
        val parsedSmall = KmzParser.parse(smallKml, smallKml.name)
        assertEquals(2, parsedSmall.markers.size)
        assertEquals(1, parsedSmall.alignments.size)

        // 3. Corrupt ZIP / broken file is still rejected cleanly as INVALID_OR_CORRUPTED
        val corruptKmz = File(tempDir, "corrupt_file.kmz").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00, 0x7F, 0x7F, 0x01, 0x02))
        }
        val corruptReport = KmlKmzPreflightValidator.validateFile(corruptKmz, corruptKmz.name)
        assertEquals(KmlImportCompatibility.INVALID_OR_CORRUPTED, corruptReport.compatibility)
    }
}
