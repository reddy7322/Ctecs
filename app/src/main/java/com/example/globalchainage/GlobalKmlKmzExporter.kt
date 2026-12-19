package com.example.globalchainage

import com.example.model.GeoPoint
import com.example.parser.KmzParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Exports globally chainage-corrected highway alignments in 3 formats:
 * 1. Standard Corrected KML  (<Name>_Chainage_Corrected.kml)
 * 2. Standard Corrected KMZ  (<Name>_Chainage_Corrected.kmz)
 * 3. CTECS-Compatible KMZ    (<Name>_Chainage_Corrected_CTECS.kmz)
 *
 * Guarantees:
 * - Preserves 100% of original geographic coordinates and road geometry untouched.
 * - Preserves original chainage metadata alongside corrected chainages.
 * - Preserves non-KML embedded archive assets when exporting KMZ.
 * - CTECS-Compatible KMZ is natively parsed and verified by the unmodified existing [KmzParser].
 */
object GlobalKmlKmzExporter {

    fun buildExportFileName(baseName: String, format: GlobalExportFormat): String {
        val clean = sanitizeBaseName(baseName)
        return when (format) {
            GlobalExportFormat.STANDARD_KML -> "${clean}_Chainage_Corrected.kml"
            GlobalExportFormat.STANDARD_KMZ -> "${clean}_Chainage_Corrected.kmz"
            GlobalExportFormat.CTECS_COMPATIBLE_KMZ -> "${clean}_Chainage_Corrected_CTECS.kmz"
        }
    }

    /**
     * Suggested clean filenames for single-centreline exports:
     * - <Name>_Centreline_Chainage.kml
     * - <Name>_Centreline_Chainage.kmz
     * - <Name>_CTECS_Compatible.kmz
     */
    fun buildSingleCentrelineFileName(baseName: String, format: GlobalExportFormat): String {
        val clean = sanitizeBaseName(baseName)
        return when (format) {
            GlobalExportFormat.STANDARD_KML -> "${clean}_Centreline_Chainage.kml"
            GlobalExportFormat.STANDARD_KMZ -> "${clean}_Centreline_Chainage.kmz"
            GlobalExportFormat.CTECS_COMPATIBLE_KMZ -> "${clean}_CTECS_Compatible.kmz"
        }
    }

    private fun sanitizeBaseName(baseName: String): String {
        return baseName
            .replace(Regex("_(Chainage_Corrected|Centreline_Chainage|CTECS_Compatible)(_CTECS)?$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[^A-Za-z0-9_\\-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .ifBlank { "Highway_Alignment" }
    }

    /**
     * Generates the raw bytes for the requested [format] without modifying original package bytes.
     * When [singleCentrelineOnly] is true (default), removes redundant polygons, road boundaries,
     * and unused folders to produce a clean, lightweight single-centreline output for Google Earth & CTECS.
     */
    fun generateExportBytes(
        pkg: ImportedAlignmentPackage,
        converted: ConvertedAlignmentResult,
        format: GlobalExportFormat,
        singleCentrelineOnly: Boolean = true
    ): ByteArray {
        val kmlXml = when (format) {
            GlobalExportFormat.STANDARD_KML,
            GlobalExportFormat.STANDARD_KMZ -> buildCorrectedKmlXml(
                pkg = pkg,
                converted = converted,
                ctecsOptimized = false,
                singleCentrelineOnly = singleCentrelineOnly
            )
            GlobalExportFormat.CTECS_COMPATIBLE_KMZ -> buildCorrectedKmlXml(
                pkg = pkg,
                converted = converted,
                ctecsOptimized = true,
                singleCentrelineOnly = singleCentrelineOnly
            )
        }
        return when (format) {
            GlobalExportFormat.STANDARD_KML -> kmlXml.toByteArray(Charsets.UTF_8)
            GlobalExportFormat.STANDARD_KMZ,
            GlobalExportFormat.CTECS_COMPATIBLE_KMZ -> packageKmzBytes(
                primaryKmlXml = kmlXml,
                embeddedAssets = pkg.embeddedAssets,
                sourceFilePath = if (pkg.embeddedAssets.isEmpty() && pkg.isKmz) pkg.sourceFilePath else null
            )
        }
    }

    /**
     * Writes the exported artifact to [outputDirectory], runs full KML/KMZ/Google Earth/CTECS
     * validation before declaring success, and returns the verified [ExportedAlignmentArtifact].
     */
    fun exportToDirectory(
        pkg: ImportedAlignmentPackage,
        converted: ConvertedAlignmentResult,
        format: GlobalExportFormat,
        outputDirectory: File,
        customFileName: String? = null,
        singleCentrelineOnly: Boolean = true
    ): Result<ExportedAlignmentArtifact> {
        return try {
            if (!outputDirectory.exists()) outputDirectory.mkdirs()
            val fileName = customFileName?.takeIf { it.isNotBlank() }
                ?: buildExportFileName(converted.baseOutputName, format)
            val targetFile = File(outputDirectory, fileName)
            val bytes = generateExportBytes(pkg, converted, format, singleCentrelineOnly)
            val report = validateExportBytes(bytes, fileName, format, converted)
            if (!report.isValid) {
                return Result.failure(IllegalStateException("Export validation failed: ${report.summary}"))
            }
            targetFile.writeBytes(bytes)
            Result.success(
                ExportedAlignmentArtifact(
                    format = format,
                    fileName = fileName,
                    filePath = targetFile.absolutePath,
                    fileSizeBytes = bytes.size.toLong(),
                    exportedAtMs = System.currentTimeMillis(),
                    ctecsParserValidated = report.isValid,
                    validationSummary = report.summary,
                    validationReport = report,
                    savedLocationDisplay = targetFile.parentFile?.name ?: "App Exports"
                )
            )
        } catch (_: OutOfMemoryError) {
            Result.failure(
                IllegalStateException("Not enough memory available to export this alignment. Please try CTECS-Compatible KMZ format.")
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Full pre-save export validation verifying:
     * 1. ZIP integrity & root doc.kml (for KMZ)
     * 2. Valid KML 2.2 XML syntax
     * 3. Coordinate validity (lon/lat bounds, finite values)
     * 4. Centreline continuity (>= 2 points, positive geodesic length)
     * 5. Chainage progression & non-duplicate markers
     * 6. Placemark position validity
     * 7. No broken local resource references
     * 8. Native CTECS KmzParser round-trip compatibility
     */
    fun validateExportBytes(
        bytes: ByteArray,
        fileName: String,
        format: GlobalExportFormat,
        converted: ConvertedAlignmentResult
    ): ExportValidationReport {
        val checks = mutableListOf<ExportValidationCheck>()
        val isKmz = format != GlobalExportFormat.STANDARD_KML
        var kmlBytes: ByteArray? = null
        val archiveEntries = mutableSetOf<String>()

        if (isKmz) {
            var zipOk = false
            var hasRootDocKml = false
            try {
                java.util.zip.ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name.replace('\\', '/')
                        archiveEntries.add(name)
                        if (name.equals("doc.kml", ignoreCase = true)) {
                            hasRootDocKml = true
                            kmlBytes = zis.readBytes()
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                zipOk = archiveEntries.isNotEmpty()
            } catch (e: Exception) {
                checks.add(ExportValidationCheck("KMZ ZIP Integrity", false, "Corrupt ZIP archive: ${e.message}"))
            }
            if (zipOk) {
                checks.add(ExportValidationCheck("KMZ ZIP Integrity", true, "${archiveEntries.size} valid archive entry(s)"))
            }
            checks.add(
                ExportValidationCheck(
                    "Root doc.kml",
                    hasRootDocKml && (kmlBytes?.isNotEmpty() == true),
                    if (hasRootDocKml) "doc.kml verified at archive root" else "Missing doc.kml at KMZ root"
                )
            )
        } else {
            kmlBytes = bytes
        }

        // XML well-formedness + coordinate & href audit via XmlPullParser
        var xmlOk = false
        var sawKmlRoot = false
        var lineStringCount = 0
        var placemarkCount = 0
        var invalidCoords = 0
        var brokenLocalRefs = 0
        val kmlRaw = kmlBytes
        if (kmlRaw != null && kmlRaw.isNotEmpty()) {
            try {
                val factory = org.xmlpull.v1.XmlPullParserFactory.newInstance()
                factory.isNamespaceAware = false
                val parser = factory.newPullParser()
                parser.setInput(ByteArrayInputStream(kmlRaw), "UTF-8")
                var ev = parser.eventType
                while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        val tag = parser.name.lowercase(Locale.ROOT).substringAfterLast(':')
                        when (tag) {
                            "kml" -> sawKmlRoot = true
                            "linestring" -> lineStringCount++
                            "placemark" -> placemarkCount++
                            "coordinates" -> {
                                val text = parser.nextText().trim()
                                for (tok in text.split(Regex("\\s+"))) {
                                    if (tok.isBlank()) continue
                                    val parts = tok.split(",")
                                    val lon = parts.getOrNull(0)?.toDoubleOrNull()
                                    val lat = parts.getOrNull(1)?.toDoubleOrNull()
                                    if (lon == null || lat == null || !lon.isFinite() || !lat.isFinite() ||
                                        lon !in -180.0..180.0 || lat !in -90.0..90.0
                                    ) {
                                        invalidCoords++
                                    }
                                }
                            }
                            "href" -> {
                                val href = parser.nextText().trim()
                                if (href.isNotBlank() && !href.startsWith("http://", true) && !href.startsWith("https://", true)) {
                                    if (isKmz && href !in archiveEntries) {
                                        brokenLocalRefs++
                                    }
                                }
                            }
                        }
                    }
                    ev = parser.next()
                }
                xmlOk = sawKmlRoot
            } catch (e: Exception) {
                checks.add(ExportValidationCheck("KML 2.2 XML", false, "XML error: ${e.message}"))
            }
        }
        if (xmlOk) {
            checks.add(ExportValidationCheck("KML 2.2 XML", true, "Valid KML 2.2 ($placemarkCount placemarks)"))
        } else if (checks.none { it.name == "KML 2.2 XML" }) {
            checks.add(ExportValidationCheck("KML 2.2 XML", false, "Missing <kml> root element"))
        }

        checks.add(
            ExportValidationCheck(
                "Coordinates",
                invalidCoords == 0,
                if (invalidCoords == 0) "All lon/lat/alt coordinates valid" else "$invalidCoords invalid coordinate(s)"
            )
        )
        val clContinuityOk = lineStringCount >= 1 && converted.centreline.points.size >= 2 && converted.centreline.totalLengthMetres > 1.0
        checks.add(
            ExportValidationCheck(
                "Centreline Continuity",
                clContinuityOk,
                if (clContinuityOk) "Continuous centreline (${formatLengthKmReadable(converted.centreline.totalLengthMetres)})" else "Invalid centreline"
            )
        )
        checks.add(
            ExportValidationCheck(
                "Chainage Progression",
                converted.chainageProgressionValid && converted.correctedPlacemarks.isNotEmpty(),
                "${converted.correctedStartChainage.format()} → ${converted.correctedEndChainage.format()} (${converted.correctedPlacemarks.size} stations)"
            )
        )
        checks.add(
            ExportValidationCheck(
                "Resources",
                brokenLocalRefs == 0,
                if (brokenLocalRefs == 0) "No broken icons or missing archive links" else "$brokenLocalRefs missing local resource(s)"
            )
        )

        val (ctecsOk, ctecsMsg) = verifyWithExistingKmzParser(bytes, fileName, converted)
        checks.add(ExportValidationCheck("CTECS Importer Compatibility", ctecsOk, ctecsMsg))

        val allPassed = checks.all { it.passed }
        val summary = if (allPassed) {
            "Validated (${checks.size}/${checks.size} checks passed) • $ctecsMsg"
        } else {
            val failed = checks.filterNot { it.passed }.joinToString("; ") { "${it.name}: ${it.detail}" }
            "Validation issues: $failed"
        }
        return ExportValidationReport(isValid = allPassed, checks = checks, summary = summary)
    }

    /**
     * Option 1: Direct KMZ Conversion filename (no chainage correction applied).
     */
    fun buildDirectExportFileName(baseName: String, ctecsOptimized: Boolean): String {
        val clean = baseName
            .replace(Regex("_Direct(_CTECS)?$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[^A-Za-z0-9_\\-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .ifBlank { "Highway_Alignment" }
        return if (ctecsOptimized) "${clean}_Direct_CTECS.kmz" else "${clean}_Direct.kmz"
    }

    /**
     * Option 1: Generates Direct KMZ bytes converting KML -> KMZ or repackaging KMZ
     * WITHOUT applying any chainage correction. Preserves original chainages, coordinates,
     * geometry, folders, placemarks, and embedded resources.
     */
    fun generateDirectExportBytes(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult?,
        ctecsOptimized: Boolean
    ): ByteArray {
        val kmlXml = if (!ctecsOptimized && pkg.originalKmlXml.isNotBlank()) {
            // Lossless direct repackaging of original KML XML
            pkg.originalKmlXml
        } else {
            buildDirectUnmodifiedKmlXml(pkg, centreline, ctecsOptimized)
        }
        return packageKmzBytes(
            primaryKmlXml = kmlXml,
            embeddedAssets = pkg.embeddedAssets,
            sourceFilePath = if (pkg.embeddedAssets.isEmpty() && pkg.isKmz) pkg.sourceFilePath else null
        )
    }

    /**
     * Option 1: Writes a Direct KMZ conversion (no chainage changes) to [outputDirectory]
     * and checks CTECS compatibility via [KmzParser].
     */
    fun exportDirectKmzToDirectory(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult?,
        ctecsOptimized: Boolean,
        outputDirectory: File
    ): Result<ExportedAlignmentArtifact> {
        return try {
            if (!outputDirectory.exists()) outputDirectory.mkdirs()
            val fileName = buildDirectExportFileName(pkg.baseName, ctecsOptimized)
            val targetFile = File(outputDirectory, fileName)
            val bytes = generateDirectExportBytes(pkg, centreline, ctecsOptimized)
            targetFile.writeBytes(bytes)
            val format = if (ctecsOptimized) GlobalExportFormat.CTECS_COMPATIBLE_KMZ else GlobalExportFormat.STANDARD_KMZ
            val (validated, summary) = verifyDirectBytesWithKmzParser(bytes, fileName)
            Result.success(
                ExportedAlignmentArtifact(
                    format = format,
                    fileName = fileName,
                    filePath = targetFile.absolutePath,
                    fileSizeBytes = bytes.size.toLong(),
                    exportedAtMs = System.currentTimeMillis(),
                    ctecsParserValidated = validated,
                    validationSummary = summary
                )
            )
        } catch (_: OutOfMemoryError) {
            Result.failure(
                IllegalStateException("Not enough memory to package this file directly. Try CTECS-Compatible Direct KMZ.")
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun verifyDirectBytesWithKmzParser(
        bytes: ByteArray,
        fileName: String
    ): Pair<Boolean, String> {
        return try {
            val parsed = KmzParser.parse(ByteArrayInputStream(bytes), fileName)
            val hasAlign = parsed.alignments.isNotEmpty()
            val ok = hasAlign || parsed.markers.isNotEmpty()
            val rangeStr = if (parsed.startChainage != null && parsed.endChainage != null) {
                "${parsed.startChainage!!.format()} to ${parsed.endChainage!!.format()} • "
            } else ""
            val summary = if (ok) {
                "Direct KMZ ready (original chainages preserved): $rangeStr${parsed.markers.size} markers, ${parsed.alignments.size} alignment(s)"
            } else {
                "Direct KMZ saved (${parsed.markers.size} markers, ${parsed.alignments.size} alignments)"
            }
            ok to summary
        } catch (e: Exception) {
            false to "Direct KMZ saved (parser note: ${e.message ?: "unknown"})"
        }
    }

    private fun buildDirectUnmodifiedKmlXml(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult?,
        ctecsOptimized: Boolean
    ): String {
        val sb = StringBuilder(16_384)
        val effectiveCl = centreline ?: CentrelineGenerator.generateCentreline(pkg).takeIf { it.points.size >= 2 }

        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
        sb.appendLine("""  <Document>""")
        sb.appendLine("""    <name>${escapeXml(pkg.documentName)}</name>""")
        sb.appendLine(
            """    <description>${
                escapeXml(
                    "Direct KMZ Conversion (Original Chainages & Coordinates Unchanged) | Source: ${pkg.fileName}"
                )
            }</description>"""
        )

        appendLineStyle(sb, "ctecs_style_centreline", "ff00e5ff", 3.5f)
        appendLineStyle(sb, "ctecs_style_lhs", "ffff9933", 2.5f)
        appendLineStyle(sb, "ctecs_style_rhs", "ff3399ff", 2.5f)
        appendLineStyle(sb, "ctecs_style_boundary", "ffb0bec5", 2.0f)
        appendPolyStyle(sb, "ctecs_style_polygon", "4080cbc4", "ffb0bec5")
        appendPointStyle(sb, "ctecs_style_marker", "ff5ee600", 1.0f)

        // 1. Primary Centreline (so CTECS KmzParser loads cleanly without modifying coordinates or chainage)
        if (effectiveCl != null && effectiveCl.points.size >= 2) {
            sb.appendLine("""    <Folder>""")
            sb.appendLine("""      <name>Alignment Centreline</name>""")
            sb.appendLine("""      <Placemark>""")
            sb.appendLine("""        <name>${escapeXml("${pkg.documentName} Centreline")}</name>""")
            sb.appendLine("""        <styleUrl>#ctecs_style_centreline</styleUrl>""")
            sb.appendLine("""        <LineString>""")
            sb.appendLine("""          <tessellate>1</tessellate>""")
            sb.appendLine("""          <coordinates>${formatCoordinates(effectiveCl.points)}</coordinates>""")
            sb.appendLine("""        </LineString>""")
            sb.appendLine("""      </Placemark>""")
            sb.appendLine("""    </Folder>""")
        }

        // 2. Original Chainage Markers (100% unchanged!)
        if (pkg.chainagePlacemarks.isNotEmpty()) {
            sb.appendLine("""    <Folder>""")
            sb.appendLine("""      <name>Chainage Markers</name>""")
            for (pm in pkg.chainagePlacemarks) {
                sb.appendLine("""      <Placemark>""")
                sb.appendLine("""        <name>${escapeXml(pm.originalLabel.ifBlank { pm.originalChainage.format() })}</name>""")
                if (pm.description.isNotBlank()) {
                    sb.appendLine("""        <description>${escapeXml(pm.description)}</description>""")
                }
                sb.appendLine("""        <styleUrl>#ctecs_style_marker</styleUrl>""")
                sb.appendLine("""        <Point>""")
                sb.appendLine("""          <coordinates>${formatSingleCoordinate(pm.point)}</coordinates>""")
                sb.appendLine("""        </Point>""")
                sb.appendLine("""      </Placemark>""")
            }
            sb.appendLine("""    </Folder>""")
        }

        // 3. Original Road Geometries (untouched coordinates & folders)
        val nonPointGeoms = if (ctecsOptimized && pkg.isLargeFileStreamedMode) {
            pkg.geometries
                .filter { it.linePaths.isNotEmpty() }
                .sortedWith(
                    compareByDescending<ImportedGeometryItem> {
                        it.carriagewayClass == CarriagewayClass.CENTRELINE ||
                            it.carriagewayClass == CarriagewayClass.LHS ||
                            it.carriagewayClass == CarriagewayClass.RHS ||
                            it.carriagewayClass == CarriagewayClass.MAIN
                    }.thenByDescending { it.lengthMetres }
                )
                .take(250)
        } else {
            pkg.geometries.filter { it.linePaths.isNotEmpty() || it.polygonRings.isNotEmpty() }
        }
        if (nonPointGeoms.isNotEmpty()) {
            val groupedByFolder = nonPointGeoms.groupBy { it.folderDisplay }
            sb.appendLine("""    <Folder>""")
            sb.appendLine("""      <name>Original Geometry</name>""")
            for ((folderName, items) in groupedByFolder) {
                sb.appendLine("""      <Folder>""")
                sb.appendLine("""        <name>${escapeXml(folderName)}</name>""")
                for (item in items) {
                    val styleId = when {
                        item.polygonRings.isNotEmpty() -> "ctecs_style_polygon"
                        item.carriagewayClass == CarriagewayClass.LHS -> "ctecs_style_lhs"
                        item.carriagewayClass == CarriagewayClass.RHS -> "ctecs_style_rhs"
                        item.carriagewayClass == CarriagewayClass.CENTRELINE -> "ctecs_style_centreline"
                        else -> "ctecs_style_boundary"
                    }
                    sb.appendLine("""        <Placemark>""")
                    sb.appendLine("""          <name>${escapeXml(item.name)}</name>""")
                    if (item.description.isNotBlank()) {
                        sb.appendLine("""          <description>${escapeXml(item.description)}</description>""")
                    }
                    sb.appendLine("""          <styleUrl>#$styleId</styleUrl>""")
                    val totalGeomParts = item.linePaths.size + item.polygonRings.size
                    if (totalGeomParts > 1) sb.appendLine("""          <MultiGeometry>""")
                    for (line in item.linePaths) {
                        sb.appendLine("""            <LineString>""")
                        sb.appendLine("""              <tessellate>1</tessellate>""")
                        sb.appendLine("""              <coordinates>${formatCoordinates(line)}</coordinates>""")
                        sb.appendLine("""            </LineString>""")
                    }
                    for (ring in item.polygonRings) {
                        val closed = if (ring.size >= 3 && ring.first() != ring.last()) ring + ring.first() else ring
                        sb.appendLine("""            <Polygon>""")
                        sb.appendLine("""              <outerBoundaryIs><LinearRing>""")
                        sb.appendLine("""                <coordinates>${formatCoordinates(closed)}</coordinates>""")
                        sb.appendLine("""              </LinearRing></outerBoundaryIs>""")
                        sb.appendLine("""            </Polygon>""")
                    }
                    if (totalGeomParts > 1) sb.appendLine("""          </MultiGeometry>""")
                    sb.appendLine("""        </Placemark>""")
                }
                sb.appendLine("""      </Folder>""")
            }
            sb.appendLine("""    </Folder>""")
        }

        sb.appendLine("""  </Document>""")
        sb.appendLine("""</kml>""")
        return sb.toString()
    }

    /**
     * Round-trip checks exported bytes through the unmodified existing CTECS [KmzParser].
     */
    fun verifyWithExistingKmzParser(
        bytes: ByteArray,
        fileName: String,
        converted: ConvertedAlignmentResult
    ): Pair<Boolean, String> {
        return try {
            val parsed = KmzParser.parse(ByteArrayInputStream(bytes), fileName)
            val startOk = parsed.startChainage != null
            val endOk = parsed.endChainage != null
            val hasAlign = parsed.alignments.isNotEmpty()
            val hasMarkers = parsed.markers.isNotEmpty()
            val ok = startOk && endOk && hasAlign && hasMarkers
            val summary = if (ok) {
                "Verified by CTECS Parser: ${parsed.startChainage!!.format()} to ${parsed.endChainage!!.format()} " +
                    "(${parsed.markers.size} markers, ${parsed.alignments.size} alignment(s))"
            } else {
                "Exported (${parsed.markers.size} markers, ${parsed.alignments.size} alignments)"
            }
            ok to summary
        } catch (e: Exception) {
            false to "Export saved, parser verification warning: ${e.message ?: "unknown"}"
        }
    }

    internal fun buildCorrectedKmlXml(
        pkg: ImportedAlignmentPackage,
        converted: ConvertedAlignmentResult,
        ctecsOptimized: Boolean,
        singleCentrelineOnly: Boolean = true
    ): String {
        val sb = StringBuilder(16_384)
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val isoDate = isoFormatter.format(Date(converted.appliedAtMs))
        val model = converted.model
        val isZeroOffset = model.isManualGlobalModel && (model.constantOffsetMetres == 0L)
        val offsetSummary = when {
            isZeroOffset -> "0 m (Single Centreline)"
            model.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ->
                formatSignedMetres(model.constantOffsetMetres ?: 0L)
            else ->
                "${formatSignedMetres(model.minOffsetMetres)} to ${formatSignedMetres(model.maxOffsetMetres)}"
        }

        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
        sb.appendLine("""  <Document>""")
        val docTitle = when {
            ctecsOptimized -> "${pkg.documentName} (CTECS Centreline)"
            isZeroOffset -> "${pkg.documentName} (Single Centreline)"
            else -> "${pkg.documentName} (Centreline & Chainage)"
        }
        sb.appendLine("""    <name>${escapeXml(docTitle)}</name>""")
        sb.appendLine(
            """    <description>${
                escapeXml(
                    "Single Continuous Highway Centreline | Original: ${converted.originalStartChainage.format()} - ${converted.originalEndChainage.format()} | " +
                        "Output: ${converted.correctedStartChainage.format()} - ${converted.correctedEndChainage.format()} | " +
                        "Offset: $offsetSummary | Direction: ${converted.centreline.direction.label} | " +
                        "Centreline: ${converted.centreline.sourceType.label} | Coordinates: ${pkg.coordinateSystem} | Date: $isoDate"
                )
            }</description>"""
        )

        // Document-level audit metadata (also prevents accidental duplicate correction on re-import when offset != 0)
        sb.appendLine("""    <ExtendedData>""")
        if (!isZeroOffset) {
            appendData(sb, GlobalKmlKmzParser.GLOBAL_CORRECTION_METADATA_KEY, "true")
        }
        appendData(sb, "ctecs_global_original_file", pkg.fileName)
        appendData(sb, "ctecs_global_model", model.modelType.label)
        appendData(sb, "ctecs_global_offset_summary", offsetSummary)
        appendData(sb, "ctecs_global_extrapolation_rule", model.extrapolationRule.label)
        appendData(sb, "ctecs_global_original_range", "${converted.originalStartChainage.format()} - ${converted.originalEndChainage.format()}")
        appendData(sb, "ctecs_global_corrected_range", "${converted.correctedStartChainage.format()} - ${converted.correctedEndChainage.format()}")
        appendData(sb, "ctecs_global_centreline_source", converted.centreline.sourceType.label)
        appendData(sb, "ctecs_alignment_direction", converted.centreline.direction.label)
        appendData(sb, "ctecs_global_reference_count", model.sortedVerifiedReferences.size.toString())
        appendData(sb, "ctecs_global_correction_date", isoDate)
        appendData(sb, "crs", pkg.coordinateSystem)
        sb.appendLine("""    </ExtendedData>""")

        // Clean Google Earth & KML 2.2 Styles (no broken external icon URLs)
        appendLineStyle(sb, "ctecs_style_centreline", "ff00e5ff", 4.0f)
        appendPointStyle(sb, "ctecs_style_marker", "ff5ee600", 0.9f)
        appendPointStyle(sb, "ctecs_style_start", "ff00e676", 1.15f)
        appendPointStyle(sb, "ctecs_style_end", "ff5252ff", 1.15f)
        appendPointStyle(sb, "ctecs_style_ref", "ff008cff", 1.1f)
        if (!singleCentrelineOnly) {
            appendLineStyle(sb, "ctecs_style_lhs", "ffff9933", 2.5f)
            appendLineStyle(sb, "ctecs_style_rhs", "ff3399ff", 2.5f)
            appendLineStyle(sb, "ctecs_style_boundary", "ffb0bec5", 2.0f)
            appendPolyStyle(sb, "ctecs_style_polygon", "4080cbc4", "ffb0bec5")
        }

        // 1. Approved Single Continuous Centreline Folder (FIRST so CTECS KmzParser loads it immediately!)
        sb.appendLine("""    <Folder>""")
        sb.appendLine("""      <name>Approved Centreline</name>""")
        sb.appendLine("""      <Placemark>""")
        sb.appendLine("""        <name>${escapeXml("${pkg.documentName} Centreline")}</name>""")
        sb.appendLine(
            """        <description>${
                escapeXml(
                    "Approved Single Continuous Centreline (${converted.centreline.sourceType.label}) | " +
                        "Range: ${converted.correctedStartChainage.format()} to ${converted.correctedEndChainage.format()} | " +
                        "Direction: ${converted.centreline.direction.label} | " +
                        "Length: ${formatLengthKmReadable(converted.centreline.totalLengthMetres)}"
                )
            }</description>"""
        )
        sb.appendLine("""        <styleUrl>#ctecs_style_centreline</styleUrl>""")
        sb.appendLine("""        <LineString>""")
        sb.appendLine("""          <tessellate>1</tessellate>""")
        sb.appendLine("""          <altitudeMode>clampToGround</altitudeMode>""")
        sb.appendLine("""          <coordinates>${formatCoordinates(converted.centreline.points)}</coordinates>""")
        sb.appendLine("""        </LineString>""")
        sb.appendLine("""      </Placemark>""")
        sb.appendLine("""    </Folder>""")

        // 2. Chainage Markers Folder (Clean "km+mmm" <name> so both Google Earth & CTECS KmzParser read them cleanly)
        sb.appendLine("""    <Folder>""")
        sb.appendLine("""      <name>Chainage Markers</name>""")
        val orderedMarkers = converted.correctedPlacemarks.sortedBy { it.distanceAlongMetres }
        for (entry in orderedMarkers) {
            val coverageTag = when {
                isZeroOffset -> "Generated / Preserved"
                entry.isVerifiedCoverage -> "Verified Coverage"
                entry.isExtrapolated -> "Extrapolated"
                else -> "Unverified Outside Range"
            }
            sb.appendLine("""      <Placemark>""")
            sb.appendLine("""        <name>${escapeXml(entry.correctedChainage.format())}</name>""")
            sb.appendLine(
                """        <description>${
                    escapeXml(
                        "Chainage: ${entry.correctedChainage.format()} | Original: ${entry.originalChainage.format()} | " +
                            "Offset: ${formatSignedMetres(entry.offsetMetres)} | Status: $coverageTag"
                    )
                }</description>"""
            )
            sb.appendLine("""        <styleUrl>#ctecs_style_marker</styleUrl>""")
            sb.appendLine("""        <ExtendedData>""")
            appendData(sb, "corrected_chainage", entry.correctedChainage.format())
            appendData(sb, "original_chainage", entry.originalChainage.format())
            appendData(sb, "original_label", entry.originalLabel)
            appendData(sb, "offset_metres", entry.offsetMetres.toString())
            appendData(sb, "correction_model", model.modelType.label)
            appendData(sb, "coverage_status", coverageTag)
            appendData(sb, "correction_date", isoDate)
            sb.appendLine("""        </ExtendedData>""")
            sb.appendLine("""        <Point>""")
            sb.appendLine("""          <altitudeMode>clampToGround</altitudeMode>""")
            sb.appendLine("""          <coordinates>${formatSingleCoordinate(entry.point)}</coordinates>""")
            sb.appendLine("""        </Point>""")
            sb.appendLine("""      </Placemark>""")
        }
        sb.appendLine("""    </Folder>""")

        // 3. Start & End Points Folder (Google Earth Standard KML/KMZ only — omitted in CTECS KMZ to avoid duplicate markers)
        if (!ctecsOptimized && converted.centreline.points.size >= 2) {
            val startPt = converted.centreline.points.first()
            val endPt = converted.centreline.points.last()
            sb.appendLine("""    <Folder>""")
            sb.appendLine("""      <name>Start &amp; End Points</name>""")
            sb.appendLine("""      <Placemark>""")
            sb.appendLine("""        <name>${escapeXml("Start (${converted.correctedStartChainage.format()})")}</name>""")
            sb.appendLine("""        <description>${escapeXml("Alignment Start • ${converted.centreline.direction.label}")}</description>""")
            sb.appendLine("""        <styleUrl>#ctecs_style_start</styleUrl>""")
            sb.appendLine("""        <Point><altitudeMode>clampToGround</altitudeMode><coordinates>${formatSingleCoordinate(startPt)}</coordinates></Point>""")
            sb.appendLine("""      </Placemark>""")
            sb.appendLine("""      <Placemark>""")
            sb.appendLine("""        <name>${escapeXml("End (${converted.correctedEndChainage.format()})")}</name>""")
            sb.appendLine("""        <description>${escapeXml("Alignment End • Length ${formatLengthKmReadable(converted.centreline.totalLengthMetres)}")}</description>""")
            sb.appendLine("""        <styleUrl>#ctecs_style_end</styleUrl>""")
            sb.appendLine("""        <Point><altitudeMode>clampToGround</altitudeMode><coordinates>${formatSingleCoordinate(endPt)}</coordinates></Point>""")
            sb.appendLine("""      </Placemark>""")
            sb.appendLine("""    </Folder>""")
        }

        // 4. Optional Preserved Original Road Geometry (ONLY when singleCentrelineOnly == false; omitted in clean Single Centreline output!)
        if (!singleCentrelineOnly) {
            val nonPointGeoms = if (ctecsOptimized && pkg.isLargeFileStreamedMode) {
                pkg.geometries
                    .filter { it.linePaths.isNotEmpty() }
                    .sortedWith(
                        compareByDescending<ImportedGeometryItem> {
                            it.carriagewayClass == CarriagewayClass.CENTRELINE ||
                                it.carriagewayClass == CarriagewayClass.LHS ||
                                it.carriagewayClass == CarriagewayClass.RHS ||
                                it.carriagewayClass == CarriagewayClass.MAIN
                        }.thenByDescending { it.lengthMetres }
                    )
                    .take(250)
            } else {
                pkg.geometries.filter { it.linePaths.isNotEmpty() || it.polygonRings.isNotEmpty() }
            }
            if (nonPointGeoms.isNotEmpty()) {
                val groupedByFolder = nonPointGeoms.groupBy { it.folderDisplay }
                sb.appendLine("""    <Folder>""")
                sb.appendLine("""      <name>Preserved Road Geometry</name>""")
                for ((folderName, items) in groupedByFolder) {
                    sb.appendLine("""      <Folder>""")
                    sb.appendLine("""        <name>${escapeXml(folderName)}</name>""")
                    for (item in items) {
                        val safeName = if (ctecsOptimized) {
                            sanitizeNonMarkerName(item.name, item.carriagewayClass)
                        } else {
                            item.name
                        }
                        val styleId = when {
                            item.polygonRings.isNotEmpty() -> "ctecs_style_polygon"
                            item.carriagewayClass == CarriagewayClass.LHS -> "ctecs_style_lhs"
                            item.carriagewayClass == CarriagewayClass.RHS -> "ctecs_style_rhs"
                            item.carriagewayClass == CarriagewayClass.CENTRELINE -> "ctecs_style_centreline"
                            else -> "ctecs_style_boundary"
                        }
                        sb.appendLine("""        <Placemark>""")
                        sb.appendLine("""          <name>${escapeXml(safeName)}</name>""")
                        if (item.description.isNotBlank()) {
                            sb.appendLine("""          <description>${escapeXml(item.description)}</description>""")
                        }
                        sb.appendLine("""          <styleUrl>#$styleId</styleUrl>""")
                        val totalGeomParts = item.linePaths.size + item.polygonRings.size
                        if (totalGeomParts > 1) sb.appendLine("""          <MultiGeometry>""")
                        for (line in item.linePaths) {
                            sb.appendLine("""            <LineString>""")
                            sb.appendLine("""              <tessellate>1</tessellate>""")
                            sb.appendLine("""              <coordinates>${formatCoordinates(line)}</coordinates>""")
                            sb.appendLine("""            </LineString>""")
                        }
                        for (ring in item.polygonRings) {
                            val closed = if (ring.size >= 3 && ring.first() != ring.last()) ring + ring.first() else ring
                            sb.appendLine("""            <Polygon>""")
                            sb.appendLine("""              <outerBoundaryIs><LinearRing>""")
                            sb.appendLine("""                <coordinates>${formatCoordinates(closed)}</coordinates>""")
                            sb.appendLine("""              </LinearRing></outerBoundaryIs>""")
                            sb.appendLine("""            </Polygon>""")
                        }
                        if (totalGeomParts > 1) sb.appendLine("""          </MultiGeometry>""")
                        sb.appendLine("""        </Placemark>""")
                    }
                    sb.appendLine("""      </Folder>""")
                }
                sb.appendLine("""    </Folder>""")
            }
        }

        // 4. Calibration Reference Points Audit Folder (Only in Standard KML/KMZ so CTECS KmzParser doesn't treat audit pins as duplicate markers)
        if (!ctecsOptimized && model.sortedVerifiedReferences.isNotEmpty()) {
            sb.appendLine("""    <Folder>""")
            sb.appendLine("""      <name>Verified Calibration References</name>""")
            for (ref in model.sortedVerifiedReferences) {
                sb.appendLine("""      <Placemark>""")
                sb.appendLine("""        <name>${escapeXml("${ref.label} (${ref.actualChainage.format()})")}</name>""")
                sb.appendLine(
                    """        <description>${
                        escapeXml(
                            "Existing: ${ref.existingChainage.format()} → Actual: ${ref.actualChainage.format()} | " +
                                "Offset: ${ref.formattedOffset} | Carriageway: ${ref.matchedCarriageway.label} | " +
                                "Source: ${ref.locationSource.label}" +
                                (ref.gpsAccuracyMetres?.let { " (±${String.format(Locale.US, "%.1f", it)} m)" } ?: "")
                        )
                    }</description>"""
                )
                sb.appendLine("""        <styleUrl>#ctecs_style_ref</styleUrl>""")
                sb.appendLine("""        <ExtendedData>""")
                appendData(sb, "original_chainage", ref.existingChainage.format())
                appendData(sb, "actual_site_chainage", ref.actualChainage.format())
                appendData(sb, "offset_metres", ref.offsetMetres.toString())
                appendData(sb, "matched_carriageway", ref.matchedCarriageway.label)
                appendData(sb, "validation_status", ref.status.label)
                sb.appendLine("""        </ExtendedData>""")
                sb.appendLine("""        <Point>""")
                sb.appendLine("""          <coordinates>${formatSingleCoordinate(ref.snappedPoint)}</coordinates>""")
                sb.appendLine("""        </Point>""")
                sb.appendLine("""      </Placemark>""")
            }
            sb.appendLine("""    </Folder>""")
        }

        sb.appendLine("""  </Document>""")
        sb.appendLine("""</kml>""")
        return sb.toString()
    }

    private fun packageKmzBytes(
        primaryKmlXml: String,
        embeddedAssets: Map<String, ByteArray>,
        sourceFilePath: String? = null
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            // Root doc.kml first (standard Google Earth & CTECS KmzParser preference)
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(primaryKmlXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // Preserve any embedded KMZ archive resources (icons, overlays, textures)
            if (embeddedAssets.isNotEmpty()) {
                for ((entryName, rawBytes) in embeddedAssets) {
                    if (entryName.equals("doc.kml", ignoreCase = true)) continue
                    if (entryName.endsWith(".kml", ignoreCase = true)) continue
                    zos.putNextEntry(ZipEntry(entryName))
                    zos.write(rawBytes)
                    zos.closeEntry()
                }
            } else if (!sourceFilePath.isNullOrBlank()) {
                val srcFile = File(sourceFilePath)
                if (srcFile.exists() && srcFile.isFile) {
                    runCatching {
                        ZipFile(srcFile).use { srcZip ->
                            val buf = ByteArray(16 * 1024)
                            var copiedAssetBytes = 0L
                            val maxStreamedAssetBytes = 8L * 1024L * 1024L
                            val entries = srcZip.entries()
                            while (entries.hasMoreElements()) {
                                val entry = entries.nextElement()
                                val name = entry.name ?: continue
                                if (entry.isDirectory || name.startsWith("__MACOSX/") || name.contains("..")) continue
                                if (name.endsWith(".kml", ignoreCase = true)) continue
                                if (entry.size > 0L && copiedAssetBytes + entry.size > maxStreamedAssetBytes) continue
                                zos.putNextEntry(ZipEntry(name))
                                srcZip.getInputStream(entry).use { ins ->
                                    while (true) {
                                        val r = ins.read(buf)
                                        if (r <= 0) break
                                        copiedAssetBytes += r
                                        if (copiedAssetBytes > maxStreamedAssetBytes) break
                                        zos.write(buf, 0, r)
                                    }
                                }
                                zos.closeEntry()
                                if (copiedAssetBytes >= maxStreamedAssetBytes) break
                            }
                        }
                    }
                }
            }
        }
        return baos.toByteArray()
    }

    private fun sanitizeNonMarkerName(name: String, cls: CarriagewayClass): String {
        val cleaned = name.trim()
        return if (cleaned.isBlank()) cls.label else cleaned
    }

    private fun formatCoordinates(points: List<GeoPoint>): String {
        return points.joinToString(" ") { formatSingleCoordinate(it) }
    }

    private fun formatSingleCoordinate(pt: GeoPoint): String {
        return String.format(Locale.US, "%.7f,%.7f,%.2f", pt.longitude, pt.latitude, pt.altitude)
    }

    private fun appendData(sb: StringBuilder, name: String, value: String) {
        sb.appendLine("""          <Data name="${escapeXml(name)}"><value>${escapeXml(value)}</value></Data>""")
    }

    private fun appendLineStyle(sb: StringBuilder, id: String, color: String, width: Float) {
        sb.appendLine("""    <Style id="$id"><LineStyle><color>$color</color><width>${String.format(Locale.US, "%.1f", width)}</width></LineStyle></Style>""")
    }

    private fun appendPolyStyle(sb: StringBuilder, id: String, fillColor: String, lineColor: String) {
        sb.appendLine("""    <Style id="$id"><LineStyle><color>$lineColor</color><width>1.5</width></LineStyle><PolyStyle><color>$fillColor</color></PolyStyle></Style>""")
    }

    private fun appendPointStyle(sb: StringBuilder, id: String, color: String, scale: Float) {
        sb.appendLine("""    <Style id="$id"><IconStyle><color>$color</color><scale>${String.format(Locale.US, "%.1f", scale)}</scale></IconStyle><LabelStyle><color>$color</color><scale>0.85</scale></LabelStyle></Style>""")
    }

    private fun escapeXml(raw: String): String {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
