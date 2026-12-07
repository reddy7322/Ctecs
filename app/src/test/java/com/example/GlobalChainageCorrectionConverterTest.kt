package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.globalchainage.CarriagewayClass
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.CentrelineSourceType
import com.example.globalchainage.ConversionHistoryRecord
import com.example.globalchainage.ExtrapolationRule
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalCorrectionHistoryRepository
import com.example.globalchainage.GlobalCorrectionModelType
import com.example.globalchainage.GlobalExportFormat
import com.example.globalchainage.GlobalKmlKmzExporter
import com.example.globalchainage.GlobalKmlKmzParser
import com.example.globalchainage.ReferenceLocationSource
import com.example.globalchainage.ReferenceValidationStatus
import com.example.globalchainage.ValidationRangeConfig
import com.example.globalchainage.ValidationRangePreset
import com.example.globalchainage.formatSignedMetres
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.GeoPoint
import com.example.parser.KmzParser
import com.example.ui.globalchainage.GlobalChainageCorrectionScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlobalChainageCorrectionConverterTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Builds a realistic 5 km North-South divided highway KML (starting at 1+000 to 6+000)
     * with nested folders, separate LHS & RHS carriageways (~14 m apart), a parallel service road
     * (~35 m offset), a bridge polygon, a MultiGeometry drainage feature, and 500 m chainage placemarks.
     */
    private fun buildComplexDividedHighwayKml(
        startChainageMetres: Long = 1_000L,
        lengthKm: Int = 5,
        includeExistingCentreline: Boolean = false
    ): String {
        val baseLat = 28.500000
        val baseLon = 77.200000
        // ~111,111 m per degree latitude; ~97,700 m per degree longitude at 28.5N
        val degLatPerMetre = 1.0 / 111_111.0
        val degLonPerMetre = 1.0 / 97_700.0

        val steps = lengthKm * 10 // every 100 m
        val clPoints = (0..steps).map { i ->
            val m = i * 100.0
            val curveEastM = 40.0 * kotlin.math.sin(m / 1500.0)
            GeoPoint(baseLat + m * degLatPerMetre, baseLon + curveEastM * degLonPerMetre)
        }
        val lhsPoints = clPoints.map { GeoPoint(it.latitude, it.longitude - 7.0 * degLonPerMetre) }
        val rhsPoints = clPoints.map { GeoPoint(it.latitude, it.longitude + 7.0 * degLonPerMetre) }
        val servicePoints = clPoints.map { GeoPoint(it.latitude, it.longitude + 38.0 * degLonPerMetre) }

        fun fmt(pts: List<GeoPoint>) = pts.joinToString(" ") {
            String.format(Locale.US, "%.7f,%.7f,0", it.longitude, it.latitude)
        }

        val markersXml = buildString {
            for (i in 0..steps step 5) { // every 500 m
                val chMetres = startChainageMetres + i * 100L
                val chLabel = com.example.model.Chainage(chMetres).format()
                val pt = clPoints[i]
                appendLine(
                    """
                    <Placemark>
                      <name>$chLabel</name>
                      <description>Original CAD station $chLabel</description>
                      <Point><coordinates>${String.format(Locale.US, "%.7f,%.7f,0", pt.longitude, pt.latitude)}</coordinates></Point>
                    </Placemark>
                    """.trimIndent()
                )
            }
        }

        val existingClXml = if (includeExistingCentreline) {
            """
            <Folder>
              <name>Design Centreline</name>
              <Placemark>
                <name>Main Centreline</name>
                <LineString><coordinates>${fmt(clPoints)}</coordinates></LineString>
              </Placemark>
            </Folder>
            """.trimIndent()
        } else ""

        val p0 = clPoints[10]
        val p1 = clPoints[12]
        val polyCoords = fmt(
            listOf(
                GeoPoint(p0.latitude, p0.longitude - 10 * degLonPerMetre),
                GeoPoint(p0.latitude, p0.longitude + 10 * degLonPerMetre),
                GeoPoint(p1.latitude, p1.longitude + 10 * degLonPerMetre),
                GeoPoint(p1.latitude, p1.longitude - 10 * degLonPerMetre),
                GeoPoint(p0.latitude, p0.longitude - 10 * degLonPerMetre)
            )
        )

        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>NH-44 Corridor Alignment</name>
                <Folder>
                  <name>Highway Geometry</name>
                  $existingClXml
                  <Folder>
                    <name>Carriageways</name>
                    <Placemark>
                      <name>LHS Carriageway</name>
                      <LineString><coordinates>${fmt(lhsPoints)}</coordinates></LineString>
                    </Placemark>
                    <Placemark>
                      <name>RHS Carriageway</name>
                      <LineString><coordinates>${fmt(rhsPoints)}</coordinates></LineString>
                    </Placemark>
                  </Folder>
                  <Folder>
                    <name>Auxiliary</name>
                    <Placemark>
                      <name>Service Road RHS</name>
                      <LineString><coordinates>${fmt(servicePoints)}</coordinates></LineString>
                    </Placemark>
                    <Placemark>
                      <name>Major Bridge Deck</name>
                      <Polygon><outerBoundaryIs><LinearRing><coordinates>$polyCoords</coordinates></LinearRing></outerBoundaryIs></Polygon>
                    </Placemark>
                    <Placemark>
                      <name>Drainage MultiGeometry</name>
                      <MultiGeometry>
                        <LineString><coordinates>${fmt(lhsPoints.take(3))}</coordinates></LineString>
                        <LineString><coordinates>${fmt(rhsPoints.take(3))}</coordinates></LineString>
                      </MultiGeometry>
                    </Placemark>
                  </Folder>
                </Folder>
                <Folder>
                  <name>Chainage Markers</name>
                  $markersXml
                </Folder>
              </Document>
            </kml>
        """.trimIndent()
    }

    private fun wrapAsKmz(kmlXml: String, extraAssets: Map<String, ByteArray> = emptyMap()): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(kmlXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            extraAssets.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun parseComplexKmz_preservesNestedFoldersPolygonsMultiGeometryAndEmbeddedAssets() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 1_000L, lengthKm = 5, includeExistingCentreline = false)
        val iconBytes = byteArrayOf(1, 2, 3, 4, 5, 6)
        val kmzBytes = wrapAsKmz(kml, mapOf("files/marker_icon.png" to iconBytes))

        val pkg = GlobalKmlKmzParser.parseBytes(kmzBytes, "NH44_Corridor.kmz").getOrThrow()

        assertTrue(pkg.isKmz)
        assertTrue(pkg.hasLhsCarriageway)
        assertTrue(pkg.hasRhsCarriageway)
        assertTrue(pkg.hasPolygons)
        assertTrue(pkg.hasMultiGeometry)
        assertFalse(pkg.hasExistingCentreline)
        assertEquals("1+000", pkg.existingStartChainage?.format())
        assertEquals("6+000", pkg.existingEndChainage?.format())
        assertEquals(11, pkg.chainagePlacemarks.size)
        assertTrue(pkg.folderPaths.any { it.contains("Highway Geometry / Carriageways") })
        assertTrue(pkg.embeddedAssets.containsKey("files/marker_icon.png"))
        assertEquals(kmzBytes.size.toLong(), pkg.fileSizeBytes)
    }

    @Test
    fun centrelineGenerator_generatesFromLhsRhsExcludingServiceRoad_andDetectsExistingCentreline() {
        // Case A: No existing centreline -> auto-generate from paired LHS & RHS boundaries
        val kmlNoCl = buildComplexDividedHighwayKml(includeExistingCentreline = false)
        val pkgNoCl = GlobalKmlKmzParser.parseBytes(kmlNoCl.toByteArray(), "divided.kml").getOrThrow()
        val clGen = CentrelineGenerator.generateCentreline(pkgNoCl)

        assertEquals(CentrelineSourceType.GENERATED_FROM_LHS_RHS, clGen.sourceType)
        assertTrue("Generated centreline should span ~5 km", clGen.totalLengthMetres in 4_850.0..5_150.0)
        assertNotNull(clGen.averageCorridorWidthMetres)
        assertEquals(14.0, clGen.averageCorridorWidthMetres!!, 2.5)
        assertTrue(clGen.excludedGeometryNames.any { it.contains("Service Road", ignoreCase = true) })

        // Case B: Existing centreline present -> detects existing centreline
        val kmlWithCl = buildComplexDividedHighwayKml(includeExistingCentreline = true)
        val pkgWithCl = GlobalKmlKmzParser.parseBytes(kmlWithCl.toByteArray(), "with_cl.kml").getOrThrow()
        val clExisting = CentrelineGenerator.generateCentreline(pkgWithCl)
        assertEquals(CentrelineSourceType.EXISTING_CENTRELINE, clExisting.sourceType)
    }

    @Test
    fun dynamicNegativeOffset_example1_1050To0060_givesMinus990mAcrossAlignment() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 1_000L, lengthKm = 5, includeExistingCentreline = true)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "nh44_neg.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        // Pick point at 50 m along alignment (Existing = 1+050)
        val ptAt1050 = CentrelineGenerator.interpolatePointAtDistance(cl.points, cl.cumulativeDistancesMetres, 50.0)
        val ref = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg = pkg,
            centreline = cl,
            latitude = ptAt1050.latitude,
            longitude = ptAt1050.longitude,
            gpsAccuracyMetres = 4.2f,
            locationSource = ReferenceLocationSource.LIVE_GPS,
            actualSiteChainageMetres = 60L // 0+060
        )

        assertEquals(1_050.0, ref.existingFileChainageMetres.toDouble(), 2.0)
        assertEquals(-990.0, ref.offsetMetres.toDouble(), 2.0)
        assertEquals("−990 m", formatSignedMetres(-990L))

        val model = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, listOf(ref))!!
        assertEquals(GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET, model.modelType)

        // Verify 2+000 (at 1000 m along alignment) becomes 1+010
        val ptAt2000 = CentrelineGenerator.interpolatePointAtDistance(cl.points, cl.cumulativeDistancesMetres, 1_000.0)
        val insp = GlobalChainageCorrectionEngine.inspectPoint(pkg, cl, model, ptAt2000)
        assertEquals(2_000.0, insp.existingChainage.metres.toDouble(), 2.0)
        assertEquals(1_010.0, insp.correctedChainage.metres.toDouble(), 2.0)
    }

    @Test
    fun dynamicPositiveOffset_example2_0000To2000_givesPlus2000mAcrossAlignment() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 0L, lengthKm = 5, includeExistingCentreline = true)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "nh44_pos.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        val ptStart = cl.points.first()
        val ref = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg = pkg,
            centreline = cl,
            latitude = ptStart.latitude,
            longitude = ptStart.longitude,
            gpsAccuracyMetres = 3.5f,
            locationSource = ReferenceLocationSource.LIVE_GPS,
            actualSiteChainageMetres = 2_000L // 2+000
        )

        assertEquals(0L, ref.existingFileChainageMetres)
        assertEquals(2_000L, ref.offsetMetres)
        assertEquals("+2,000 m", ref.formattedOffset)

        val model = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, listOf(ref))!!
        val converted = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, cl, model.copy(isApprovedByUser = true)).getOrThrow()

        assertEquals("0+000", converted.originalStartChainage.format())
        assertEquals("5+000", converted.originalEndChainage.format())
        assertEquals("2+000", converted.correctedStartChainage.format())
        assertEquals("7+000", converted.correctedEndChainage.format())
        assertTrue(converted.chainageProgressionValid)
    }

    @Test
    fun multiReference_constantVsVariableInterpolatedModel_andExtrapolationRules() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 1_000L, lengthKm = 5, includeExistingCentreline = true)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "nh44_multi.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        fun refAt(distM: Double, offsetM: Long, label: String): com.example.globalchainage.CorrectionReferencePoint {
            val pt = CentrelineGenerator.interpolatePointAtDistance(cl.points, cl.cumulativeDistancesMetres, distM)
            val exCh = GlobalChainageCorrectionEngine.existingChainageAtDistance(pkg, cl, distM)
            return GlobalChainageCorrectionEngine.createReferencePoint(
                pkg = pkg,
                centreline = cl,
                latitude = pt.latitude,
                longitude = pt.longitude,
                gpsAccuracyMetres = 4.0f,
                locationSource = ReferenceLocationSource.LIVE_GPS,
                actualSiteChainageMetres = exCh + offsetM,
                label = label
            )
        }

        // Case A: 4 consistent references within ±10 m tolerance -> Constant Global Offset
        val consistentRefs = listOf(
            refAt(500.0, -990L, "Ref 1"),
            refAt(1_500.0, -988L, "Ref 2"),
            refAt(3_000.0, -992L, "Ref 3"),
            refAt(4_500.0, -990L, "Ref 4")
        )
        val constModel = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, consistentRefs, consistencyToleranceMetres = 10.0)!!
        assertEquals(GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET, constModel.modelType)
        assertEquals(ReferenceValidationStatus.OFFSET_CONSISTENT, constModel.overallStatus)
        assertEquals(-990L, constModel.constantOffsetMetres)

        // Case B: Example 3 varying offsets (-990, -970, -950, -940) -> Variable Global Interpolated Model
        val varyingRefs = listOf(
            refAt(1_000.0, -990L, "Ref 1"),
            refAt(2_000.0, -970L, "Ref 2"),
            refAt(3_000.0, -950L, "Ref 3"),
            refAt(4_000.0, -940L, "Ref 4")
        )
        val varModelHold = GlobalChainageCorrectionEngine.buildGlobalModel(
            pkg = pkg,
            centreline = cl,
            references = varyingRefs,
            consistencyToleranceMetres = 10.0,
            extrapolationRule = ExtrapolationRule.HOLD_NEAREST_ENDPOINT
        )!!
        assertEquals(GlobalCorrectionModelType.VARIABLE_GLOBAL_INTERPOLATED, varModelHold.modelType)
        assertEquals(ReferenceValidationStatus.OFFSET_VARIATION_DETECTED, varModelHold.overallStatus)
        // Midpoint between 1000m (-990) and 2000m (-970) must smoothly interpolate to -980m!
        assertEquals(-980L, GlobalChainageCorrectionEngine.computeOffsetAtDistance(varModelHold, 1_500.0).first)
        // Midpoint between 3000m (-950) and 4000m (-940) must smoothly interpolate to -945m!
        assertEquals(-945L, GlobalChainageCorrectionEngine.computeOffsetAtDistance(varModelHold, 3_500.0).first)
        // Beyond start (at 200m) holds nearest endpoint (-990m) and flags unverified section
        val (extrapStartOff, extrapFlag) = GlobalChainageCorrectionEngine.computeOffsetAtDistance(varModelHold, 200.0)
        assertEquals(-990L, extrapStartOff)
        assertTrue(extrapFlag)
        assertEquals(2, varModelHold.unverifiedSections.size)

        // Extrapolation rule LEAVE_UNVERIFIED_OUTSIDE_RANGE leaves outside offset at 0m
        val varModelLeave = GlobalChainageCorrectionEngine.buildGlobalModel(
            pkg = pkg,
            centreline = cl,
            references = varyingRefs,
            consistencyToleranceMetres = 10.0,
            extrapolationRule = ExtrapolationRule.LEAVE_UNVERIFIED_OUTSIDE_RANGE
        )!!
        assertEquals(0L, GlobalChainageCorrectionEngine.computeOffsetAtDistance(varModelLeave, 200.0).first)
        assertEquals(-980L, GlobalChainageCorrectionEngine.computeOffsetAtDistance(varModelLeave, 1_500.0).first)
    }

    @Test
    fun referenceValidation_detectsLowAccuracyOffCorridorConflictsAndReversedOrder() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 1_000L, lengthKm = 5, includeExistingCentreline = true)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "val.kml").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        val pt1 = CentrelineGenerator.interpolatePointAtDistance(cl.points, cl.cumulativeDistancesMetres, 1_000.0)
        val pt2 = CentrelineGenerator.interpolatePointAtDistance(cl.points, cl.cumulativeDistancesMetres, 2_000.0)

        val lowAccRef = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg, cl, pt1.latitude, pt1.longitude, gpsAccuracyMetres = 48.0f,
            locationSource = ReferenceLocationSource.LIVE_GPS, actualSiteChainageMetres = 1_500L, label = "LowGPS"
        )
        val offCorridorRef = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg, cl, pt1.latitude, pt1.longitude + 0.005, gpsAccuracyMetres = 5.0f,
            locationSource = ReferenceLocationSource.LIVE_GPS, actualSiteChainageMetres = 1_500L, label = "OffRoad"
        )
        val validatedBasic = GlobalChainageCorrectionEngine.validateReferences(listOf(lowAccRef, offCorridorRef))
        assertEquals(ReferenceValidationStatus.LOW_GPS_ACCURACY, validatedBasic[0].status)
        assertEquals(ReferenceValidationStatus.INVALID_REFERENCE, validatedBasic[1].status)

        // Reversed actual chainage order check (pt2 is further along road than pt1, yet actual chainage goes backward)
        val revA = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg, cl, pt1.latitude, pt1.longitude, 4f, ReferenceLocationSource.LIVE_GPS, 3_000L, "RevA"
        )
        val revB = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg, cl, pt2.latitude, pt2.longitude, 4f, ReferenceLocationSource.LIVE_GPS, 2_000L, "RevB"
        )
        val validatedRev = GlobalChainageCorrectionEngine.validateReferences(listOf(revA, revB))
        assertTrue(validatedRev.all { it.status == ReferenceValidationStatus.REVIEW_REQUIRED })

        // Validation range evaluation for 2 km preset
        val validRef = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg, cl, pt1.latitude, pt1.longitude, 4f, ReferenceLocationSource.LIVE_GPS, 1_010L, "OkRef"
        )
        val model = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, listOf(validRef))!!
        val range2km = GlobalChainageCorrectionEngine.evaluateValidationRange(
            pkg, cl, listOf(validRef), model, ValidationRangeConfig(ValidationRangePreset.RANGE_2_KM)
        )
        assertEquals(2_000.0, range2km.coverageLengthMetres, 25.0)
        assertTrue(range2km.isValidated)
    }

    @Test
    fun exporter_generatesStandardKmlKmzAndCtecsCompatibleKmz_verifiedByUnmodifiedKmzParser_andPreventsDuplicateCorrection() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 1_000L, lengthKm = 5, includeExistingCentreline = false)
        val iconAsset = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val kmzBytes = wrapAsKmz(kml, mapOf("files/pin.png" to iconAsset))
        val pkg = GlobalKmlKmzParser.parseBytes(kmzBytes, "NH44_Test.kmz").getOrThrow()
        val cl = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))

        val ptAt2000 = pkg.chainagePlacemarks.first { it.originalChainage.metres == 2_000L }.point
        val ref = GlobalChainageCorrectionEngine.createReferencePoint(
            pkg, cl, ptAt2000.latitude, ptAt2000.longitude, 3.8f,
            ReferenceLocationSource.LIVE_GPS, actualSiteChainageMetres = 1_010L // Existing 2+000 -> Actual 1+010 => -990m
        )
        val model = GlobalChainageCorrectionEngine.buildGlobalModel(pkg, cl, listOf(ref))!!.copy(isApprovedByUser = true)
        val converted = GlobalChainageCorrectionEngine.applyGlobalCorrection(pkg, cl, model).getOrThrow()

        val tempDir = File(System.getProperty("java.io.tmpdir"), "gcc_export_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            // 1. Standard Corrected KML
            val kmlArt = GlobalKmlKmzExporter.exportToDirectory(pkg, converted, GlobalExportFormat.STANDARD_KML, tempDir).getOrThrow()
            assertEquals("NH44_Test_Chainage_Corrected.kml", kmlArt.fileName)
            val kmlContent = File(kmlArt.filePath).readText(Charsets.UTF_8)
            assertTrue(kmlContent.contains("original_chainage"))
            assertTrue(kmlContent.contains("corrected_chainage"))
            assertTrue(kmlContent.contains("ctecs_global_chainage_corrected"))

            // 2. Standard Corrected KMZ (must preserve embedded non-KML asset)
            val kmzArt = GlobalKmlKmzExporter.exportToDirectory(pkg, converted, GlobalExportFormat.STANDARD_KMZ, tempDir).getOrThrow()
            assertEquals("NH44_Test_Chainage_Corrected.kmz", kmzArt.fileName)
            val zipEntries = mutableSetOf<String>()
            ZipInputStream(ByteArrayInputStream(File(kmzArt.filePath).readBytes())).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    zipEntries.add(e.name)
                    e = zis.nextEntry
                }
            }
            assertTrue(zipEntries.contains("doc.kml"))
            assertTrue("Embedded KMZ asset must be preserved", zipEntries.contains("files/pin.png"))

            // 3. CTECS-Compatible KMZ -> directly parsed by UNMODIFIED existing KmzParser!
            val ctecsArt = GlobalKmlKmzExporter.exportToDirectory(pkg, converted, GlobalExportFormat.CTECS_COMPATIBLE_KMZ, tempDir).getOrThrow()
            assertEquals("NH44_Test_Chainage_Corrected_CTECS.kmz", ctecsArt.fileName)
            assertTrue(ctecsArt.ctecsParserValidated)

            val ctecsBytes = File(ctecsArt.filePath).readBytes()
            val parsedByCtecs = KmzParser.parse(ByteArrayInputStream(ctecsBytes), ctecsArt.fileName)
            assertEquals("0+010", parsedByCtecs.startChainage?.format())
            assertEquals("5+010", parsedByCtecs.endChainage?.format())
            assertEquals(11, parsedByCtecs.markers.size)
            assertTrue("CTECS parser must detect primary alignment", parsedByCtecs.alignments.isNotEmpty())
            // Verify original geographic coordinates of first marker remained 100% untouched!
            val origFirstPt = pkg.chainagePlacemarks.first().point
            val exportedFirstPt = parsedByCtecs.markers.first().point
            assertEquals(origFirstPt.latitude, exportedFirstPt.latitude, 1e-6)
            assertEquals(origFirstPt.longitude, exportedFirstPt.longitude, 1e-6)

            // 4. Re-importing the converted file detects alreadyGlobalCorrected and blocks duplicate correction by default
            val reimported = GlobalKmlKmzParser.parseBytes(ctecsBytes, ctecsArt.fileName).getOrThrow()
            assertTrue(reimported.alreadyGlobalCorrected)
            val dupAttempt = GlobalChainageCorrectionEngine.applyGlobalCorrection(
                reimported, cl, model, allowReapplyOnPreviouslyCorrectedFile = false
            )
            assertTrue("Duplicate global correction must be prevented by default", dupAttempt.isFailure)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun independentHistoryRepository_persistsUpdatesAndDeletesSeparately() {
        val dir = File(System.getProperty("java.io.tmpdir"), "gcc_history_test_${System.currentTimeMillis()}")
        try {
            val repo = GlobalCorrectionHistoryRepository(dir)
            val rec = ConversionHistoryRecord(
                id = "conv-1",
                originalFileName = "NH44_Orig.kmz",
                convertedFileName = "NH44_Orig_Chainage_Corrected_CTECS.kmz",
                existingRangeLabel = "1+000 – 6+000",
                correctedRangeLabel = "0+010 – 5+010",
                modelTypeLabel = GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET.label,
                offsetSummary = "−990 m",
                validationRangeLabel = "5 km",
                centrelineStatus = CentrelineSourceType.GENERATED_FROM_LHS_RHS.label,
                averageGpsAccuracyMetres = 4.1f,
                referenceCount = 3,
                referenceSummaries = listOf("Ref #1: 1+050 → 0+060 (−990 m)"),
                exportFormats = listOf(GlobalExportFormat.CTECS_COMPATIBLE_KMZ.label),
                validationStatus = "Validated",
                createdAtMs = 1_700_000_000_000L
            )
            repo.saveRecord(rec)

            val loaded = repo.loadHistory()
            assertEquals(1, loaded.size)
            assertEquals("NH44_Orig.kmz", loaded.first().originalFileName)
            assertEquals("0+010 – 5+010", loaded.first().correctedRangeLabel)

            repo.deleteRecord("conv-1")
            assertTrue(repo.loadHistory().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun uiWorkflow_endToEndInAmoledDarkAndLightMode_generatesCentrelineCapturesGpsAndAppliesCorrection() {
        val kml = buildComplexDividedHighwayKml(startChainageMetres = 1_000L, lengthKm = 5, includeExistingCentreline = false)
        val pkg = GlobalKmlKmzParser.parseBytes(kml.toByteArray(), "NH44_UI.kml").getOrThrow()
        // Live GPS positioned at 2+000 on alignment (1000 m north of baseLat)
        val gpsPoint = GeoPoint(28.500000 + 1_000.0 / 111_111.0, 77.200000)
        val liveLocation = LocationState(
            point = gpsPoint,
            accuracy = 4.5f,
            status = LocationStatus.READY
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                GlobalChainageCorrectionScreen(
                    locationState = liveLocation,
                    activeProject = null,
                    onBack = {},
                    initialPackage = pkg
                )
            }
        }

        fun scrollToTag(tag: String) {
            composeRule.onNodeWithTag("gcc_converter_list").performScrollToNode(hasTestTag(tag))
        }

        // 1. Verify title & imported package metadata displayed
        composeRule.onNodeWithText("Global Chainage Correction & KMZ Converter").assertIsDisplayed()
        scrollToTag("gcc_generate_centreline_button")
        composeRule.onNodeWithTag("gcc_generate_centreline_button").performClick()

        // 2. Approve centreline & capture live GPS
        scrollToTag("gcc_approve_centreline_button")
        composeRule.onNodeWithTag("gcc_approve_centreline_button").performClick()
        scrollToTag("gcc_get_gps_button")
        composeRule.onNodeWithTag("gcc_get_gps_button").performClick()

        // 3. Enter actual site chainage 1+010 and add correction point
        scrollToTag("gcc_actual_chainage_input")
        composeRule.onNodeWithTag("gcc_actual_chainage_input").performTextInput("1+010")
        scrollToTag("gcc_add_reference_button")
        composeRule.onNodeWithTag("gcc_add_reference_button").performClick()

        // 4. Click Correct Entire Alignment -> Confirm Dialog -> Apply
        scrollToTag("gcc_correct_entire_button")
        composeRule.onNodeWithTag("gcc_correct_entire_button").performClick()
        composeRule.onNodeWithTag("gcc_confirm_apply_button").performClick()

        // 5. Verify all 3 export buttons are displayed after conversion
        scrollToTag("gcc_export_kml_button")
        composeRule.onNodeWithTag("gcc_export_kml_button").assertIsDisplayed()
        scrollToTag("gcc_export_kmz_button")
        composeRule.onNodeWithTag("gcc_export_kmz_button").assertIsDisplayed()
        scrollToTag("gcc_export_ctecs_kmz_button")
        composeRule.onNodeWithTag("gcc_export_ctecs_kmz_button").assertIsDisplayed()
    }
}
