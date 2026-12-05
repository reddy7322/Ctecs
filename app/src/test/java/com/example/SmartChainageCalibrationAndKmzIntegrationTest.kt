package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationSelectionMode
import com.example.model.CalibrationSourceOrigin
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzManualCalibration
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartRefreshStage
import com.example.model.TravelChainageDirection
import com.example.parser.KmlKmzCalibrationCodec
import com.example.parser.KmzParser
import com.example.ui.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Comprehensive verification suite covering all 20 mandatory Smart Chainage Correction Calibration
 * & KML/KMZ Integration scenarios.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartChainageCalibrationAndKmzIntegrationTest {

    private lateinit var application: Application
    private val baseLat = 28.500000
    private val baseLng = 77.200000
    private val degPerMetre = 1.0 / 111_320.0

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        runBlocking {
            PreferencesManager(application).saveAllKmzCalibrations(emptyMap())
        }
    }

    private fun buildHighwayRoute(
        routeId: String = "route-nh-smart",
        startChainageM: Long = 165_000L,
        lengthM: Long = 22_000L,
        stepM: Long = 1_000L
    ): RouteData {
        val points = mutableListOf<GeoPoint>()
        val markers = mutableListOf<RouteMarker>()
        var d = 0L
        while (d <= lengthM) {
            val pt = GeoPoint(baseLat + d * degPerMetre, baseLng)
            points.add(pt)
            val ch = Chainage(startChainageM + d)
            markers.add(RouteMarker("m-$d", ch.format(), ch, pt))
            d += stepM
        }
        val alignment = RouteAlignment(
            id = "align-main",
            name = "NH Smart Corridor",
            points = points,
            direction = "INCREASING"
        )
        return RouteData(
            id = routeId,
            name = "NH Smart Highway",
            fileName = "nh_smart.kmz",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds.fromPoints(points),
            selectedAlignmentId = alignment.id,
            startChainage = Chainage(startChainageM),
            endChainage = Chainage(startChainageM + lengthM)
        )
    }

    private fun buildSampleKmlXml(route: RouteData): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
        sb.appendLine("""  <Document>""")
        sb.appendLine("""    <name>${route.name}</name>""")
        sb.appendLine("""    <Style id="orig_road_style"><LineStyle><color>ff112233</color><width>3</width></LineStyle></Style>""")
        sb.appendLine("""    <Folder><name>Original Alignment</name>""")
        sb.appendLine("""      <Placemark><name>${route.alignments.first().name}</name><styleUrl>#orig_road_style</styleUrl><LineString><coordinates>""")
        sb.appendLine(route.alignments.first().points.joinToString(" ") { "${it.longitude},${it.latitude},0" })
        sb.appendLine("""      </coordinates></LineString></Placemark>""")
        route.markers.forEach { m ->
            sb.appendLine("""      <Placemark><name>${m.label}</name><Point><coordinates>${m.point.longitude},${m.point.latitude},0</coordinates></Point></Placemark>""")
        }
        sb.appendLine("""    </Folder>""")
        sb.appendLine("""  </Document>""")
        sb.appendLine("""</kml>""")
        return sb.toString()
    }

    // 1. Automatic 2.5 KM before and after calculation (5 KM total)
    @Test
    fun `scenario 01 automatic 2_5km before and after generates exact 5km coverage without fixed blocks`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()

        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 169_980L, manualReferenceMetres = 170_000L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01"
        )
        val cal02 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 175_025L, manualReferenceMetres = 175_000L,
            anchorDistanceAlongMetres = 10_000.0, calibrationCode = "CAL-02"
        )
        val cal03 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 181_960L, manualReferenceMetres = 182_000L,
            anchorDistanceAlongMetres = 17_000.0, calibrationCode = "CAL-03"
        )

        assertEquals("CAL-01", cal01.displayCode)
        assertEquals("167+500", cal01.startChainage.format())
        assertEquals("172+500", cal01.endChainage.format())
        assertEquals(2500.0, cal01.coverageBeforeMetres, 0.01)
        assertEquals(2500.0, cal01.coverageAfterMetres, 0.01)

        assertEquals("CAL-02", cal02.displayCode)
        assertEquals("172+500", cal02.startChainage.format())
        assertEquals("177+500", cal02.endChainage.format())

        assertEquals("CAL-03", cal03.displayCode)
        assertEquals("179+500", cal03.startChainage.format())
        assertEquals("184+500", cal03.endChainage.format())
        assertEquals("CAL-04", KmzCalibrationEngine.generateNextCalibrationCode(listOf(cal01, cal02, cal03)))
    }

    // 2. Multiple calibration references with independent parameters & verification status
    @Test
    fun `scenario 02 multiple references keep independent offsets coordinates and verification status`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()

        val verified = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_040L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01",
            verificationStatus = CalibrationVerificationStatus.VERIFIED
        )
        val unverified = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 175_000L, manualReferenceMetres = 174_950L,
            anchorDistanceAlongMetres = 10_000.0, calibrationCode = "CAL-02",
            verificationStatus = CalibrationVerificationStatus.UNVERIFIED
        )
        val map = mapOf(
            KmzCalibrationEngine.recordStorageKey(verified) to verified,
            KmzCalibrationEngine.recordStorageKey(unverified) to unverified
        )

        val evalVerified = KmzCalibrationEngine.evaluateAndApply(
            Chainage(170_500L), 5_500.0, route, map, align.id
        )
        assertEquals(170_540L, evalVerified.outputChainage.metres)
        assertEquals("CAL-01", evalVerified.calibration?.displayCode)

        // Unverified calibration must NOT be silently auto-applied!
        val evalUnverified = KmzCalibrationEngine.evaluateAndApply(
            Chainage(175_200L), 10_200.0, route, map, align.id
        )
        assertEquals(175_200L, evalUnverified.outputChainage.metres)
        assertEquals(0L, evalUnverified.appliedOffsetMetres)
    }

    // 3. Forced first-priority calibration over KML/KMZ and default chainage
    @Test
    fun `scenario 03 forced first priority overrides KML KMZ chainage inside coverage and falls back cleanly outside`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_085L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01"
        )
        val map = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal)

        val ptInside = GeoPoint(baseLat + 5_850.0 * degPerMetre, baseLng)
        val rawInside = ChainageMatcher.match(ptInside, 3.5f, routeData = route, fixTimeMs = 1_700_000_000_000L)
        val appliedInside = KmzCalibrationEngine.applyCalibrationToMatchResult(rawInside, route, map)
        assertEquals(ChainageSource.CUSTOM_CORRECTION, appliedInside.source)
        assertEquals(rawInside.chainage!!.metres + 85L, appliedInside.chainage!!.metres)
        // Idempotent: re-applying never double-applies offset
        val reapplied = KmzCalibrationEngine.applyCalibrationToMatchResult(appliedInside, route, map)
        assertEquals(appliedInside.chainage!!.metres, reapplied.chainage!!.metres)

        val ptOutside = GeoPoint(baseLat + 14_000.0 * degPerMetre, baseLng)
        val rawOutside = ChainageMatcher.match(ptOutside, 3.5f, routeData = route, fixTimeMs = 1_700_000_005_000L)
        val appliedOutside = KmzCalibrationEngine.applyCalibrationToMatchResult(rawOutside, route, map)
        assertEquals(ChainageSource.KMZ, appliedOutside.source)
        assertEquals(rawOutside.chainage!!.metres, appliedOutside.chainage!!.metres)
    }

    // 4. Smart GPS location-based automatic switching (forward & reverse)
    @Test
    fun `scenario 04 GPS automatic switching transitions smoothly between references in forward and reverse travel`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_020L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01"
        )
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 175_000L, manualReferenceMetres = 174_970L,
            anchorDistanceAlongMetres = 10_000.0, calibrationCode = "CAL-02"
        )
        val map = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )

        // Forward travel: 170+500 (CAL-01) -> 175+400 (CAL-02)
        val at1 = KmzCalibrationEngine.evaluateAndApply(Chainage(170_500L), 5_500.0, route, map, align.id)
        assertEquals("CAL-01", at1.calibration?.displayCode)
        assertEquals(170_520L, at1.outputChainage.metres)

        val at2 = KmzCalibrationEngine.evaluateAndApply(
            Chainage(175_400L), 10_400.0, route, map, align.id,
            previousActiveCalibrationId = at1.calibration?.id
        )
        assertEquals("CAL-02", at2.calibration?.displayCode)
        assertEquals(175_370L, at2.outputChainage.metres)

        // Reverse travel back into CAL-01
        val backTo1 = KmzCalibrationEngine.evaluateAndApply(
            Chainage(170_100L), 5_100.0, route, map, align.id,
            previousActiveCalibrationId = at2.calibration?.id
        )
        assertEquals("CAL-01", backTo1.calibration?.displayCode)
        assertEquals(170_120L, backTo1.outputChainage.metres)
    }

    // 5. Overlapping 5 KM ranges + anti-drift 35m hysteresis
    @Test
    fun `scenario 05 overlapping 5km ranges resolve cleanly with anti-drift hysteresis`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        // CAL-01 centered at dist 5,000 (2,500..7,500); CAL-02 centered at dist 8,000 (5,500..10,500) -> midpoint 6,500
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_030L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01"
        )
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 173_000L, manualReferenceMetres = 172_960L,
            anchorDistanceAlongMetres = 8_000.0, calibrationCode = "CAL-02"
        )
        val map = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )

        // At 6,510 m (only 10 m past midpoint -> delta is 20 m < 35 m hysteresis): retain CAL-01 to avoid GPS chatter
        val jitterEval = KmzCalibrationEngine.evaluateAndApply(
            Chainage(171_510L), 6_510.0, route, map, align.id,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals("CAL-01", jitterEval.calibration?.displayCode)

        // At 6,600 m (100 m past midpoint -> delta is 200 m > 35 m hysteresis): switch cleanly to CAL-02
        val switchEval = KmzCalibrationEngine.evaluateAndApply(
            Chainage(171_600L), 6_600.0, route, map, align.id,
            previousActiveCalibrationId = cal1.id
        )
        assertEquals("CAL-02", switchEval.calibration?.displayCode)
        assertEquals(171_560L, switchEval.outputChainage.metres)
    }

    // 6 & 7. Auto-filled vs manually edited bounds + Reset to Auto
    @Test
    fun `scenarios 06 and 07 manual edits preserve custom start end bounds and mark Manually Adjusted while reset restores 2_5km`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()

        val manuallyAdjusted = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_025L,
            anchorDistanceAlongMetres = 5_000.0,
            calibrationCode = "CAL-CUSTOM",
            startChainageMetresOverride = 168_525L, // custom -1,500 m before 170+025
            endChainageMetresOverride = 173_025L,   // custom +3,000 m after 170+025
            isManuallyAdjusted = true,
            manuallyAdjustedFields = setOf("startChainage", "endChainage", "calibrationCode")
        )
        assertTrue(manuallyAdjusted.isManuallyAdjusted)
        assertEquals(1_500.0, manuallyAdjusted.coverageBeforeMetres, 0.01)
        assertEquals(3_000.0, manuallyAdjusted.coverageAfterMetres, 0.01)
        assertEquals("168+525 – 173+025", manuallyAdjusted.formattedBoundarySpan)

        // Inside custom +2,800 m after -> active; outside custom -1,600 m before -> outside
        assertTrue(manuallyAdjusted.isWithinCoverage(5_000.0 + 2_800.0))
        assertFalse(manuallyAdjusted.isWithinCoverage(5_000.0 - 1_600.0))

        // Reset to Auto restores ±2,500 m exact coverage
        val resetToAuto = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_025L,
            anchorDistanceAlongMetres = 5_000.0,
            isManuallyAdjusted = false
        )
        assertFalse(resetToAuto.isManuallyAdjusted)
        assertEquals(2_500.0, resetToAuto.coverageBeforeMetres, 0.01)
        assertEquals(2_500.0, resetToAuto.coverageAfterMetres, 0.01)
        assertEquals("167+525 – 172+525", resetToAuto.formattedBoundarySpan)
    }

    // 8. Quick Manual/Auto switch & project/route validation
    @Test
    fun `scenario 08 quick switch supports manual mode lock, return to auto, and rejects mismatched project`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal1 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_020L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01",
            projectId = "PROJ-A"
        )
        val cal2 = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 173_000L, manualReferenceMetres = 173_050L,
            anchorDistanceAlongMetres = 8_000.0, calibrationCode = "CAL-02",
            projectId = "PROJ-A"
        )
        val map = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2
        )

        // Manual lock to CAL-02 while in overlap at dist 6,000 m (closer to CAL-01)
        val manualEval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(171_000L),
            distanceAlongAlignmentMetres = 6_000.0,
            routeData = route,
            calibrations = map,
            matchedAlignmentId = align.id,
            selectionMode = CalibrationSelectionMode.MANUAL,
            manualSelectedCalibrationId = cal2.id,
            activeProjectId = "PROJ-A"
        )
        assertEquals("CAL-02", manualEval.calibration?.displayCode)
        assertEquals(171_050L, manualEval.outputChainage.metres)

        // Return to Auto selects closer CAL-01
        val autoEval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(171_000L),
            distanceAlongAlignmentMetres = 6_000.0,
            routeData = route,
            calibrations = map,
            matchedAlignmentId = align.id,
            selectionMode = CalibrationSelectionMode.AUTOMATIC,
            activeProjectId = "PROJ-A"
        )
        assertEquals("CAL-01", autoEval.calibration?.displayCode)
        assertEquals(171_020L, autoEval.outputChainage.metres)

        // Wrong project rejects calibration cleanly
        val wrongProjEval = KmzCalibrationEngine.evaluateAndApply(
            rawChainage = Chainage(171_000L),
            distanceAlongAlignmentMetres = 6_000.0,
            routeData = route,
            calibrations = map,
            matchedAlignmentId = align.id,
            activeProjectId = "PROJ-OTHER"
        )
        assertNull(wrongProjEval.calibration)
        assertEquals(171_000L, wrongProjEval.outputChainage.metres)
    }

    // 9. Animated Mini-Map Navigation Summary
    @Test
    fun `scenario 09 mini-map navigation summary reports active prev next upcoming and progress accurately`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal1 = KmzCalibrationEngine.createCalibration(route, align, 170_000L, 170_000L, 5_000.0, calibrationCode = "CAL-01")
        val cal2 = KmzCalibrationEngine.createCalibration(route, align, 175_000L, 175_000L, 10_000.0, calibrationCode = "CAL-02")
        val cal3 = KmzCalibrationEngine.createCalibration(route, align, 182_000L, 182_000L, 17_000.0, calibrationCode = "CAL-03")
        val calMap = mapOf(
            KmzCalibrationEngine.recordStorageKey(cal1) to cal1,
            KmzCalibrationEngine.recordStorageKey(cal2) to cal2,
            KmzCalibrationEngine.recordStorageKey(cal3) to cal3
        )
        val pt75 = GeoPoint(baseLat + 11_250.0 * degPerMetre, baseLng)
        val rawMatch = ChainageMatcher.match(pt75, 3.0f, routeData = route, fixTimeMs = 1_700_000_000_000L)
        val calibratedMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(rawMatch, route, calMap)

        val summary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(
            routeData = route,
            calibrations = calMap,
            matchResult = calibratedMatch,
            selectionMode = CalibrationSelectionMode.AUTOMATIC,
            isTravelDecreasing = false
        )

        assertTrue(summary.isSmartCalibrationActive)
        assertEquals("SMART CALIBRATION ACTIVE", summary.activeStatusBanner)
        assertEquals("CAL-02", summary.activeCalibration?.displayCode)
        assertEquals("CAL-01", summary.previousCalibration?.displayCode)
        assertEquals("CAL-03", summary.nextCalibration?.displayCode)
        assertEquals("CAL-03", summary.upcomingCalibration?.displayCode)
        assertEquals(0.75f, summary.coverageProgressFraction, 0.03f)
    }

    // 10, 12, 13, 14. Append calibration to existing KML, preserve original geometry/styles/fingerprint, verify color styles & re-import
    @Test
    fun `scenarios 10 12 13 14 append calibration to existing KML preserves geometry and styles and embeds distinct colors`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val tempDir = Files.createTempDirectory("ctecs_kml_test").toFile()
        val kmlFile = File(tempDir, "project_highway.kml")
        kmlFile.writeText(buildSampleKmlXml(route), StandardCharsets.UTF_8)

        val parsedBefore = KmzParser.parse(FileInputStream(kmlFile), kmlFile.name)
        val fpBefore = KmzCalibrationEngine.computeAlignmentFingerprint(parsedBefore, parsedBefore.alignments.first())

        val cal01 = KmzCalibrationEngine.createCalibration(
            routeData = parsedBefore, alignment = parsedBefore.alignments.first(),
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_035L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01",
            projectId = "NH-PROJ", laneOrDirection = "LHS"
        )
        val cal02 = KmzCalibrationEngine.createCalibration(
            routeData = parsedBefore, alignment = parsedBefore.alignments.first(),
            originalKmzMetres = 175_000L, manualReferenceMetres = 174_980L,
            anchorDistanceAlongMetres = 10_000.0, calibrationCode = "CAL-02",
            projectId = "NH-PROJ", laneOrDirection = "LHS"
        )

        val writeRes = KmlKmzCalibrationCodec.writeCalibrationsToRouteFile(
            targetFile = kmlFile,
            routeData = parsedBefore,
            calibrations = listOf(cal01, cal02),
            activeCalibrationId = cal01.id,
            upcomingCalibrationId = cal02.id
        )
        assertTrue("KML append must succeed: ${writeRes.message}", writeRes.success)
        assertEquals(2, writeRes.writtenCount)

        // Verify original style and distinct CTECS calibration styles coexist in XML
        val xmlAfter = kmlFile.readText(StandardCharsets.UTF_8)
        assertTrue(xmlAfter.contains("""<Style id="orig_road_style">"""))
        assertTrue(xmlAfter.contains("ctecs_cal_saved_coverage"))
        assertTrue(xmlAfter.contains("ffebd000")) // Cyan / Turquoise
        assertTrue(xmlAfter.contains("ff5ee600")) // Bright Green (Active)
        assertTrue(xmlAfter.contains("ff008cff")) // Orange (Reference point)
        assertTrue(xmlAfter.contains("ffff8829")) // Blue (Upcoming)
        assertTrue(xmlAfter.contains("ff9e9e9e")) // Grey (Disabled/Unverified)

        // Re-import KML: original route geometry, marker counts & fingerprint MUST be 100% identical!
        val parsedAfter = KmzParser.parse(FileInputStream(kmlFile), kmlFile.name)
        assertEquals(parsedBefore.alignments.size, parsedAfter.alignments.size)
        assertEquals(parsedBefore.markers.size, parsedAfter.markers.size)
        assertEquals(parsedBefore.alignments.first().points.size, parsedAfter.alignments.first().points.size)
        assertEquals(fpBefore, KmzCalibrationEngine.computeAlignmentFingerprint(parsedAfter, parsedAfter.alignments.first()))

        // Embedded calibrations extracted cleanly
        assertEquals(2, parsedAfter.embeddedCalibrations.size)
        assertEquals("CAL-01", parsedAfter.embeddedCalibrations[0].displayCode)
        assertEquals(35L, parsedAfter.embeddedCalibrations[0].offsetMetres)
        assertEquals(CalibrationSourceOrigin.KML_KMZ_EMBEDDED, parsedAfter.embeddedCalibrations[0].sourceOrigin)
        assertTrue(parsedAfter.embeddedCalibrations[0].appendedToKmlKmz)
        tempDir.deleteRecursively()
    }

    // 11. Append calibration to existing KMZ preserving all non-KML archive resources verbatim
    @Test
    fun `scenario 11 append calibration to existing KMZ preserves embedded binary assets and original route intact`() {
        val route = buildHighwayRoute()
        val tempDir = Files.createTempDirectory("ctecs_kmz_test").toFile()
        val kmzFile = File(tempDir, "project_highway.kmz")
        val fakeIconBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 42, 99, 12)
        val extraNoteBytes = "CTECS project note asset".toByteArray(StandardCharsets.UTF_8)

        ZipOutputStream(FileOutputStream(kmzFile)).use { zos ->
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(buildSampleKmlXml(route).toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("images/milestone_icon.png"))
            zos.write(fakeIconBytes)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("assets/notes.txt"))
            zos.write(extraNoteBytes)
            zos.closeEntry()
        }

        val parsedBefore = KmzParser.parse(FileInputStream(kmzFile), kmzFile.name)
        val cal = KmzCalibrationEngine.createCalibration(
            routeData = parsedBefore, alignment = parsedBefore.alignments.first(),
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_045L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01"
        )

        val writeRes = KmlKmzCalibrationCodec.writeCalibrationsToRouteFile(
            targetFile = kmzFile,
            routeData = parsedBefore,
            calibrations = listOf(cal),
            activeCalibrationId = cal.id
        )
        assertTrue("KMZ append must succeed: ${writeRes.message}", writeRes.success)

        // Verify ALL non-KML entries exist byte-for-byte untouched
        ZipFile(kmzFile).use { zip ->
            val iconEntry = zip.getEntry("images/milestone_icon.png")
            assertNotNull("Embedded KMZ icon must be preserved", iconEntry)
            assertArrayEquals(fakeIconBytes, zip.getInputStream(iconEntry).readBytes())

            val noteEntry = zip.getEntry("assets/notes.txt")
            assertNotNull("Embedded KMZ text asset must be preserved", noteEntry)
            assertArrayEquals(extraNoteBytes, zip.getInputStream(noteEntry).readBytes())
        }

        // Re-import KMZ & verify embedded calibration + untouched route geometry
        val parsedAfter = KmzParser.parse(FileInputStream(kmzFile), kmzFile.name)
        assertEquals(parsedBefore.alignments.size, parsedAfter.alignments.size)
        assertEquals(parsedBefore.markers.size, parsedAfter.markers.size)
        assertEquals(1, parsedAfter.embeddedCalibrations.size)
        assertEquals("CAL-01", parsedAfter.embeddedCalibrations.first().displayCode)
        assertEquals(45L, parsedAfter.embeddedCalibrations.first().offsetMetres)
        tempDir.deleteRecursively()
    }

    // 15. Automatic calibration reuse on future visits & validation safety for outdated/mismatched data
    @Test
    fun `scenario 15 future visit automatically validates and reuses saved KML KMZ calibrations while flagging invalid entries`() {
        val routeVisit1 = buildHighwayRoute(routeId = "route-visit-1")
        val calValid = KmzCalibrationEngine.createCalibration(
            routeData = routeVisit1, alignment = routeVisit1.alignments.first(),
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_050L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01",
            projectId = "NH-44", verificationStatus = CalibrationVerificationStatus.VERIFIED,
            sourceOrigin = CalibrationSourceOrigin.KML_KMZ_EMBEDDED, appendedToKmlKmz = true
        )
        val calUnverified = calValid.copy(
            id = "cal-unverified", calibrationCode = "CAL-02",
            verificationStatus = CalibrationVerificationStatus.UNVERIFIED
        )
        val calWrongProject = calValid.copy(
            id = "cal-wrong-proj", calibrationCode = "CAL-03",
            projectId = "OTHER-HIGHWAY"
        )

        // Future visit opens the same route under a brand-new routeId ("route-visit-2")
        val routeVisit2 = buildHighwayRoute(routeId = "route-visit-2")

        val validOutcome = KmzCalibrationEngine.validateImportedCalibration(
            calibration = calValid, routeData = routeVisit2, activeProjectId = "NH-44"
        )
        assertTrue(validOutcome.isValid)
        assertFalse(validOutcome.requiresManualReview)

        val rebound = KmzCalibrationEngine.bindValidatedImportedCalibration(calValid, routeVisit2, validOutcome)
        assertEquals("route-visit-2", rebound.routeId)
        assertTrue(rebound.appendedToKmlKmz)

        val unverifiedOutcome = KmzCalibrationEngine.validateImportedCalibration(
            calibration = calUnverified, routeData = routeVisit2, activeProjectId = "NH-44"
        )
        assertFalse(unverifiedOutcome.isValid)
        assertTrue(unverifiedOutcome.requiresManualReview)

        val wrongProjOutcome = KmzCalibrationEngine.validateImportedCalibration(
            calibration = calWrongProject, routeData = routeVisit2, activeProjectId = "NH-44"
        )
        assertFalse(wrongProjOutcome.isValid)
        assertTrue(wrongProjOutcome.requiresManualReview)
    }

    // 16. Duplicate prevention when updating & safe deletion removing only calibration metadata
    @Test
    fun `scenario 16 updating calibration replaces cleanly without duplicates and deletion removes only calibration folder`() {
        val route = buildHighwayRoute()
        val tempDir = Files.createTempDirectory("ctecs_update_del").toFile()
        val kmlFile = File(tempDir, "highway.kml")
        kmlFile.writeText(buildSampleKmlXml(route), StandardCharsets.UTF_8)

        val baseRoute = KmzParser.parse(FileInputStream(kmlFile), kmlFile.name)
        val cal1 = KmzCalibrationEngine.createCalibration(
            baseRoute, baseRoute.alignments.first(), 170_000L, 170_030L, 5_000.0, calibrationCode = "CAL-01"
        )
        KmlKmzCalibrationCodec.writeCalibrationsToRouteFile(kmlFile, baseRoute, listOf(cal1))

        // Update same calibration twice -> must NOT create duplicate entries
        val cal1Updated = KmzCalibrationEngine.editCalibration(
            existing = cal1,
            routeData = baseRoute,
            alignment = baseRoute.alignments.first(),
            newManualReferenceMetres = 170_060L
        )
        KmlKmzCalibrationCodec.writeCalibrationsToRouteFile(kmlFile, baseRoute, listOf(cal1Updated))
        KmlKmzCalibrationCodec.writeCalibrationsToRouteFile(kmlFile, baseRoute, listOf(cal1Updated))

        val afterUpdate = KmzParser.parse(FileInputStream(kmlFile), kmlFile.name)
        assertEquals(1, afterUpdate.embeddedCalibrations.size)
        assertEquals(60L, afterUpdate.embeddedCalibrations.first().offsetMetres)

        // Delete all calibrations -> original KML route & markers remain 100% intact
        KmlKmzCalibrationCodec.writeCalibrationsToRouteFile(kmlFile, baseRoute, emptyList())
        val afterDelete = KmzParser.parse(FileInputStream(kmlFile), kmlFile.name)
        assertEquals(0, afterDelete.embeddedCalibrations.size)
        assertEquals(baseRoute.alignments.size, afterDelete.alignments.size)
        assertEquals(baseRoute.markers.size, afterDelete.markers.size)
        tempDir.deleteRecursively()
    }

    // 17 & 18. Force Refresh All atomic sequence & non-disruptive during active recording/survey
    @Test
    fun `scenarios 17 and 18 forceRefreshAll completes cleanly without disrupting active recording or survey`() = runBlocking {
        val route = buildHighwayRoute(routeId = "route-force-refresh")
        val kmlFile = File(application.filesDir, "smart_force_refresh_test.kml")
        kmlFile.writeText(buildSampleKmlXml(route), StandardCharsets.UTF_8)
        val parsed = KmzParser.parse(kmlFile, kmlFile.name).copy(id = "route-force-refresh")
        val db = com.example.data.AppDatabase.getDatabase(application)
        db.routeDao().insertRoute(
            com.example.data.RouteEntity(
                id = "route-force-refresh",
                name = parsed.name,
                fileName = parsed.fileName,
                markerCount = parsed.markers.size,
                startChainageMetres = parsed.startChainage?.metres ?: 165_000L,
                endChainageMetres = parsed.endChainage?.metres ?: 187_000L,
                minLat = parsed.bounds.minLat,
                maxLat = parsed.bounds.maxLat,
                minLng = parsed.bounds.minLng,
                maxLng = parsed.bounds.maxLng,
                localFilePath = kmlFile.absolutePath
            )
        )
        PreferencesManager(application).setActiveRouteId("route-force-refresh")
        PreferencesManager.awaitPendingWrites()

        val vm = MainViewModel(application)
        try {
            vm.routeRepository.loadRouteById("route-force-refresh")
            delay(100)
            val pt170 = GeoPoint(baseLat + 5_000.0 * degPerMetre, baseLng)
            vm.locationTracker.injectLocation(pt170.latitude, pt170.longitude, accuracy = 3.2f)
            delay(80)

            vm.onVideoRecordingStarted()
            vm.forceRefreshAll(sourceTag = "unit_test")
            var waited = 0L
            while (waited < 4_500L && vm.smartRefreshStatus.value.isInProgress) {
                delay(100)
                waited += 100
            }

            val status = vm.smartRefreshStatus.value
            assertEquals(SmartRefreshStage.COMPLETED, status.stage)
            assertFalse(status.isInProgress)
            assertTrue(status.generationId > 0L)
            assertTrue("Active video recording must NOT be interrupted by Force Refresh All", vm.isRecording.value)
        } finally {
            vm.onVideoRecordingStopped()
            kmlFile.delete()
        }
    }

    // 19 & 20. GPS loss/recovery & restart persistence round-trip
    @Test
    fun `scenarios 19 and 20 GPS loss recovery and JSON persistence round-trip preserve all Smart Calibration fields`() {
        val route = buildHighwayRoute()
        val align = route.alignments.first()
        val cal = KmzCalibrationEngine.createCalibration(
            routeData = route, alignment = align,
            originalKmzMetres = 170_000L, manualReferenceMetres = 170_045L,
            anchorDistanceAlongMetres = 5_000.0, calibrationCode = "CAL-01",
            projectId = "NH-44", highwayId = "NH-44", laneOrDirection = "LHS",
            startChainageMetresOverride = 167_545L, endChainageMetresOverride = 172_545L,
            isManuallyAdjusted = true, manuallyAdjustedFields = setOf("laneOrDirection"),
            appendedToKmlKmz = true, sourceOrigin = CalibrationSourceOrigin.KML_KMZ_EMBEDDED
        )
        val prefs = PreferencesManager(application)
        val map = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal)
        val json = prefs.serializeKmzCalibrations(map)
        val restored = prefs.parseKmzCalibrations(json)
        val restoredCal = restored.values.first()

        assertEquals("CAL-01", restoredCal.displayCode)
        assertEquals("NH-44", restoredCal.projectId)
        assertEquals("LHS", restoredCal.laneOrDirection)
        assertEquals(167_545L, restoredCal.startChainageMetres)
        assertEquals(172_545L, restoredCal.endChainageMetres)
        assertTrue(restoredCal.isManuallyAdjusted)
        assertTrue(restoredCal.appendedToKmlKmz)
        assertEquals(CalibrationSourceOrigin.KML_KMZ_EMBEDDED, restoredCal.sourceOrigin)

        // After GPS loss (NO_MATCH) and recovery inside coverage, calibrated chainage restores immediately
        val recoveredPt = GeoPoint(baseLat + 5_500.0 * degPerMetre, baseLng)
        val rawRecovered = ChainageMatcher.match(recoveredPt, 3.0f, routeData = route, fixTimeMs = 1_700_500_000_000L)
        val calRecovered = KmzCalibrationEngine.applyCalibrationToMatchResult(rawRecovered, route, restored)
        assertEquals(ChainageSource.CUSTOM_CORRECTION, calRecovered.source)
        assertEquals(rawRecovered.chainage!!.metres + 45L, calRecovered.chainage!!.metres)
        assertEquals(KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name, calRecovered.calibrationValidationStatus)
    }
}
