package com.example.parser

import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationSourceOrigin
import com.example.model.CalibrationVerificationStatus
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.RouteAlignment
import com.example.model.RouteData
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Lossless KML/KMZ Smart Calibration Codec.
 *
 * Responsibilities:
 * 1. Appends, updates, or deletes structured, versioned Smart Calibration metadata and color-coded
 *    visual geometry inside existing `.kml` and `.kmz` files without modifying original route geometry,
 *    original styles, folder structures, or other KMZ archive resources.
 * 2. Performs safe atomic writes with automatic backup and round-trip parse validation, restoring
 *    the original file untouched if any error occurs.
 * 3. Extracts embedded CTECS calibration metadata cleanly on future visits for automatic reuse.
 *
 * Distinct KML Colors (AABBGGRR format — never touches original route styles):
 * - Saved Calibration Coverage : Cyan / Turquoise (#00D0EB -> ffebd000)
 * - Active Calibration Coverage: Bright Green     (#00E65E -> ff5ee600)
 * - Reference Point Marker     : Orange           (#FF8C00 -> ff008cff)
 * - Upcoming Coverage          : Blue             (#2988FF -> ffff8829)
 * - Disabled / Unverified      : Grey             (#9E9E9E -> ff9e9e9e)
 */
object KmlKmzCalibrationCodec {

    const val CALIBRATION_FOLDER_ID = "ctecs_smart_calibrations_folder"
    const val CALIBRATION_FOLDER_NAME = "CTECS Smart Calibrations"
    const val BLOCK_START_MARKER = "<!-- CTECS_SMART_CALIBRATION_START -->"
    const val BLOCK_END_MARKER = "<!-- CTECS_SMART_CALIBRATION_END -->"
    const val SCHEMA_VERSION = KmzManualCalibration.CURRENT_METADATA_VERSION

    // KML AABBGGRR color strings (strictly distinct from typical red/yellow highway alignments)
    const val KML_COLOR_SAVED_CYAN = "ffebd000"
    const val KML_COLOR_ACTIVE_GREEN = "ff5ee600"
    const val KML_COLOR_REFERENCE_ORANGE = "ff008cff"
    const val KML_COLOR_UPCOMING_BLUE = "ffff8829"
    const val KML_COLOR_DISABLED_GREY = "ff9e9e9e"

    const val STYLE_SAVED_COVERAGE = "ctecs_cal_saved_coverage"
    const val STYLE_ACTIVE_COVERAGE = "ctecs_cal_active_coverage"
    const val STYLE_UPCOMING_COVERAGE = "ctecs_cal_upcoming_coverage"
    const val STYLE_DISABLED_COVERAGE = "ctecs_cal_disabled_coverage"
    const val STYLE_REFERENCE_POINT = "ctecs_cal_reference_point"

    data class KmlCalibrationWriteResult(
        val success: Boolean,
        val message: String,
        val writtenCount: Int = 0,
        val backupFile: File? = null
    )

    /**
     * Safely appends, updates, or deletes Smart Calibration entries inside an existing `.kml` or `.kmz` file.
     * - Creates a backup before modifying.
     * - Preserves 100% of original KML elements/styles/folders AND all non-KML KMZ archive assets.
     * - Validates the modified output with [KmzParser.parse] before atomically committing.
     * - Restores the original file automatically if validation or I/O fails.
     */
    fun writeCalibrationsToRouteFile(
        targetFile: File,
        routeData: RouteData,
        calibrations: List<KmzManualCalibration>,
        activeCalibrationId: String? = null,
        upcomingCalibrationId: String? = null
    ): KmlCalibrationWriteResult {
        if (!targetFile.exists() || !targetFile.isFile) {
            return KmlCalibrationWriteResult(
                success = false,
                message = "Route KML/KMZ file not found: ${targetFile.name}"
            )
        }

        val deduplicated = deduplicateCalibrations(calibrations)
        val isKmz = targetFile.name.endsWith(".kmz", ignoreCase = true) || isZipFile(targetFile)
        val backupFile = File(targetFile.parentFile, "${targetFile.name}.ctecs.bak")
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.ctecs.tmp")

        return try {
            // 1. Parse baseline original file so we can verify 100% original geometry & marker preservation
            val baselineParsed = FileInputStream(targetFile).use { fis ->
                KmzParser.parse(fis, targetFile.name)
            }

            // 2. Create backup of original file
            targetFile.copyTo(backupFile, overwrite = true)

            val originalNonKmlEntries = mutableSetOf<String>()

            if (isKmz) {
                ZipFile(targetFile).use { zip ->
                    val entryNames = mutableListOf<String>()
                    val entriesEnum = zip.entries()
                    while (entriesEnum.hasMoreElements()) {
                        entryNames.add(entriesEnum.nextElement().name)
                    }
                    val primaryKmlName = KmzParser.findBestKmlEntryName(entryNames)
                        ?: return KmlCalibrationWriteResult(
                            success = false,
                            message = "No KML entry found inside KMZ archive.",
                            backupFile = backupFile
                        )

                    ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                        val copyEnum = zip.entries()
                        while (copyEnum.hasMoreElements()) {
                            val entry = copyEnum.nextElement()
                            val entryName = entry.name
                            if (entry.isDirectory) {
                                zos.putNextEntry(ZipEntry(entryName))
                                zos.closeEntry()
                                continue
                            }

                            val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                            if (entryName == primaryKmlName) {
                                val originalXml = rawBytes.toString(Charsets.UTF_8)
                                val updatedXml = upsertCalibrationsInKmlXml(
                                    originalKmlXml = originalXml,
                                    routeData = routeData,
                                    calibrations = deduplicated,
                                    activeCalibrationId = activeCalibrationId,
                                    upcomingCalibrationId = upcomingCalibrationId
                                )
                                val outEntry = ZipEntry(entryName)
                                zos.putNextEntry(outEntry)
                                zos.write(updatedXml.toByteArray(Charsets.UTF_8))
                                zos.closeEntry()
                            } else {
                                originalNonKmlEntries.add(entryName)
                                val outEntry = ZipEntry(entryName)
                                zos.putNextEntry(outEntry)
                                zos.write(rawBytes)
                                zos.closeEntry()
                            }
                        }
                    }
                }
            } else {
                val originalXml = targetFile.readText(Charsets.UTF_8)
                val updatedXml = upsertCalibrationsInKmlXml(
                    originalKmlXml = originalXml,
                    routeData = routeData,
                    calibrations = deduplicated,
                    activeCalibrationId = activeCalibrationId,
                    upcomingCalibrationId = upcomingCalibrationId
                )
                tempFile.writeText(updatedXml, Charsets.UTF_8)
            }

            // 3. Validate temp file via full KmzParser round-trip
            val verifiedParsed = FileInputStream(tempFile).use { fis ->
                KmzParser.parse(fis, targetFile.name)
            }

            if (verifiedParsed.alignments.size != baselineParsed.alignments.size ||
                verifiedParsed.markers.size != baselineParsed.markers.size
            ) {
                tempFile.delete()
                return KmlCalibrationWriteResult(
                    success = false,
                    message = "Validation failed: original route geometry changed unexpectedly. Original file preserved.",
                    backupFile = backupFile
                )
            }

            if (verifiedParsed.embeddedCalibrations.size != deduplicated.size) {
                tempFile.delete()
                return KmlCalibrationWriteResult(
                    success = false,
                    message = "Validation failed: calibration metadata count mismatch (${verifiedParsed.embeddedCalibrations.size} vs ${deduplicated.size}). Original file preserved.",
                    backupFile = backupFile
                )
            }

            if (isKmz && originalNonKmlEntries.isNotEmpty()) {
                val tempEntries = mutableSetOf<String>()
                ZipFile(tempFile).use { z ->
                    val e = z.entries()
                    while (e.hasMoreElements()) {
                        tempEntries.add(e.nextElement().name)
                    }
                }
                if (!tempEntries.containsAll(originalNonKmlEntries)) {
                    tempFile.delete()
                    return KmlCalibrationWriteResult(
                        success = false,
                        message = "Validation failed: KMZ archive resources were not fully preserved.",
                        backupFile = backupFile
                    )
                }
            }

            // 4. Atomic commit to target file
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            KmlCalibrationWriteResult(
                success = true,
                message = if (deduplicated.isEmpty()) {
                    "Removed CTECS calibration layer from ${targetFile.name}. Original route preserved."
                } else {
                    "Saved ${deduplicated.size} calibration(s) inside ${targetFile.name}."
                },
                writtenCount = deduplicated.size,
                backupFile = backupFile
            )
        } catch (e: Exception) {
            try {
                tempFile.delete()
                if (backupFile.exists() && (!targetFile.exists() || targetFile.length() == 0L)) {
                    backupFile.copyTo(targetFile, overwrite = true)
                }
            } catch (_: Exception) {
            }
            KmlCalibrationWriteResult(
                success = false,
                message = "Failed to update ${targetFile.name}: ${e.message ?: "Unexpected error"}. Original file preserved.",
                backupFile = backupFile
            )
        }
    }

    /**
     * Pure XML transformation: upserts (or removes, when [calibrations] is empty) the dedicated
     * CTECS Smart Calibration `<Folder>` block inside [originalKmlXml] without touching any
     * original KML elements, styles, folders, or placemarks.
     */
    fun upsertCalibrationsInKmlXml(
        originalKmlXml: String,
        routeData: RouteData,
        calibrations: List<KmzManualCalibration>,
        activeCalibrationId: String? = null,
        upcomingCalibrationId: String? = null
    ): String {
        val cleaned = stripCalibrationBlock(originalKmlXml)
        val deduped = deduplicateCalibrations(calibrations)
        if (deduped.isEmpty()) {
            return cleaned
        }

        val block = buildCalibrationFolderXml(
            routeData = routeData,
            calibrations = deduped,
            activeCalibrationId = activeCalibrationId,
            upcomingCalibrationId = upcomingCalibrationId
        )

        val closeDocumentIdx = cleaned.lastIndexOf("</Document>", ignoreCase = true)
        if (closeDocumentIdx >= 0) {
            return cleaned.substring(0, closeDocumentIdx) + "\n" + block + "\n" + cleaned.substring(closeDocumentIdx)
        }
        val closeKmlIdx = cleaned.lastIndexOf("</kml>", ignoreCase = true)
        if (closeKmlIdx >= 0) {
            return cleaned.substring(0, closeKmlIdx) + "\n" + block + "\n" + cleaned.substring(closeKmlIdx)
        }
        return "$cleaned\n$block"
    }

    /**
     * Removes ONLY the CTECS Smart Calibration block from KML XML, leaving all original route
     * elements untouched.
     */
    fun stripCalibrationBlock(kmlXml: String): String {
        var result = kmlXml
        // 1. Remove delimited marker block if present
        while (true) {
            val startIdx = result.indexOf(BLOCK_START_MARKER)
            if (startIdx < 0) break
            val endIdx = result.indexOf(BLOCK_END_MARKER, startIdx)
            if (endIdx < 0) break
            val afterEnd = endIdx + BLOCK_END_MARKER.length
            val trimBefore = if (startIdx > 0 && result[startIdx - 1] == '\n') startIdx - 1 else startIdx
            result = result.removeRange(trimBefore, afterEnd)
        }
        // 2. Fallback: remove any standalone <Folder id="ctecs_smart_calibrations_folder">...</Folder>
        val folderRegex = Regex(
            """\s*<Folder\b[^>]*\bid\s*=\s*["']${Regex.escape(CALIBRATION_FOLDER_ID)}["'][^>]*>[\s\S]*?</Folder>""",
            RegexOption.IGNORE_CASE
        )
        result = folderRegex.replace(result, "")
        return result
    }

    /**
     * Extracts all CTECS Smart Calibration entries embedded in [kmlXml].
     * Safely ignores unrelated KML `<ExtendedData>` elements.
     */
    fun extractEmbeddedCalibrationsFromKmlXml(kmlXml: String): List<KmzManualCalibration> {
        if (!kmlXml.contains(CALIBRATION_FOLDER_ID, ignoreCase = true) &&
            !kmlXml.contains("ctecs_schema_version", ignoreCase = true)
        ) {
            return emptyList()
        }
        val parsedList = mutableListOf<KmzManualCalibration>()
        try {
            val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
            val parser = factory.newPullParser()
            parser.setInput(StringReader(kmlXml))

            var inPlacemark = false
            var inExtendedData = false
            var currentDataName: String? = null
            var inValueTag = false
            val currentValueText = StringBuilder()
            val dataMap = LinkedHashMap<String, String>()

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name?.substringAfter(':').orEmpty()
                        when {
                            tag.equals("Placemark", ignoreCase = true) -> {
                                inPlacemark = true
                                dataMap.clear()
                            }
                            inPlacemark && tag.equals("ExtendedData", ignoreCase = true) -> {
                                inExtendedData = true
                            }
                            inExtendedData && tag.equals("Data", ignoreCase = true) -> {
                                currentDataName = parser.getAttributeValue(null, "name")?.trim()
                            }
                            inExtendedData && currentDataName != null && tag.equals("value", ignoreCase = true) -> {
                                inValueTag = true
                                currentValueText.setLength(0)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inValueTag) {
                            currentValueText.append(parser.text.orEmpty())
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name?.substringAfter(':').orEmpty()
                        when {
                            inValueTag && tag.equals("value", ignoreCase = true) -> {
                                currentDataName?.let { key ->
                                    dataMap[key] = currentValueText.toString().trim()
                                }
                                inValueTag = false
                            }
                            tag.equals("Data", ignoreCase = true) -> {
                                currentDataName = null
                                inValueTag = false
                            }
                            tag.equals("ExtendedData", ignoreCase = true) -> {
                                inExtendedData = false
                            }
                            tag.equals("Placemark", ignoreCase = true) -> {
                                if (dataMap.containsKey("ctecs_schema_version") ||
                                    dataMap.containsKey("ctecs_record_json")
                                ) {
                                    buildCalibrationFromExtendedData(dataMap)?.let { parsedList.add(it) }
                                }
                                inPlacemark = false
                                inExtendedData = false
                                dataMap.clear()
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (_: Exception) {
            // Never break KML route parsing if embedded calibration block is malformed
        }
        return deduplicateCalibrations(parsedList)
    }

    private fun buildCalibrationFromExtendedData(data: Map<String, String>): KmzManualCalibration? {
        // Prefer structured Data fields, supplemented with JSON snapshot for full editHistory fidelity
        val jsonBase = data["ctecs_record_json"]?.takeIf { it.isNotBlank() }?.let { raw ->
            try {
                KmzManualCalibration.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }

        val routeId = data["route_id"]?.ifBlank { null } ?: jsonBase?.routeId ?: "embedded_route"
        val origMetres = data["original_kmz_metres"]?.toLongOrNull() ?: jsonBase?.originalKmzMetres ?: return null
        val refMetres = data["reference_chainage_metres"]?.toLongOrNull() ?: jsonBase?.manualReferenceMetres ?: return null
        val beforeM = data["coverage_before_metres"]?.toDoubleOrNull()
            ?: jsonBase?.coverageBeforeMetres
            ?: KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
        val afterM = data["coverage_after_metres"]?.toDoubleOrNull()
            ?: jsonBase?.coverageAfterMetres
            ?: KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
        val startCh = data["start_chainage_metres"]?.toLongOrNull()
            ?: jsonBase?.startChainageMetres
            ?: (refMetres - beforeM.roundToLong()).coerceAtLeast(0L)
        val endCh = data["end_chainage_metres"]?.toLongOrNull()
            ?: jsonBase?.endChainageMetres
            ?: (refMetres + afterM.roundToLong())

        val verification = data["verification_status"]?.let { raw ->
            try {
                CalibrationVerificationStatus.valueOf(raw.trim().uppercase(Locale.US))
            } catch (_: Exception) {
                jsonBase?.verificationStatus ?: CalibrationVerificationStatus.VERIFIED
            }
        } ?: jsonBase?.verificationStatus ?: CalibrationVerificationStatus.VERIFIED

        val recordId = data["record_id"]?.ifBlank { null }
            ?: jsonBase?.id
            ?: KmzManualCalibration.buildCalibrationId(routeId, data["alignment_id"], origMetres)

        val calCode = data["calibration_id"]?.ifBlank { null }
            ?: jsonBase?.calibrationCode
            ?: ""

        val schemaVer = data["ctecs_schema_version"]?.toIntOrNull()
            ?: jsonBase?.metadataVersion
            ?: SCHEMA_VERSION

        return KmzManualCalibration(
            id = recordId,
            calibrationCode = calCode,
            routeId = routeId,
            routeFileName = data["route_file_name"] ?: jsonBase?.routeFileName.orEmpty(),
            alignmentId = data["alignment_id"] ?: jsonBase?.alignmentId.orEmpty(),
            alignmentName = data["alignment_name"] ?: jsonBase?.alignmentName.orEmpty(),
            alignmentFingerprint = data["alignment_fingerprint"] ?: jsonBase?.alignmentFingerprint.orEmpty(),
            projectId = data["project_id"] ?: jsonBase?.projectId.orEmpty(),
            highwayId = data["highway_id"] ?: jsonBase?.highwayId.orEmpty(),
            laneOrDirection = data["lane_or_direction"] ?: jsonBase?.laneOrDirection.orEmpty(),
            originalKmzMetres = origMetres,
            manualReferenceMetres = refMetres,
            anchorDistanceAlongMetres = data["anchor_distance_along_metres"]?.toDoubleOrNull()
                ?: jsonBase?.anchorDistanceAlongMetres
                ?: 0.0,
            anchorLatitude = data["anchor_latitude"]?.toDoubleOrNull() ?: jsonBase?.anchorLatitude,
            anchorLongitude = data["anchor_longitude"]?.toDoubleOrNull() ?: jsonBase?.anchorLongitude,
            coverageRadiusMetres = data["coverage_radius_metres"]?.toDoubleOrNull()
                ?: maxOf(beforeM, afterM),
            coverageBeforeMetres = beforeM,
            coverageAfterMetres = afterM,
            startChainageMetres = startCh,
            endChainageMetres = endCh,
            verificationStatus = verification,
            isManuallyAdjusted = data["is_manually_adjusted"]?.toBooleanStrictOrNull()
                ?: jsonBase?.isManuallyAdjusted
                ?: false,
            manuallyAdjustedFields = jsonBase?.manuallyAdjustedFields ?: emptySet(),
            metadataVersion = schemaVer,
            crs = data["crs"]?.ifBlank { null } ?: jsonBase?.crs ?: KmzManualCalibration.DEFAULT_CRS,
            units = data["units"]?.ifBlank { null } ?: jsonBase?.units ?: KmzManualCalibration.DEFAULT_UNITS,
            appendedToKmlKmz = true,
            sourceOrigin = CalibrationSourceOrigin.KML_KMZ_EMBEDDED,
            updatedAtMs = data["updated_at_ms"]?.toLongOrNull() ?: jsonBase?.updatedAtMs ?: System.currentTimeMillis(),
            createdAtMs = data["created_at_ms"]?.toLongOrNull() ?: jsonBase?.createdAtMs ?: System.currentTimeMillis(),
            gpsAccuracyAtCalibrationMetres = data["gps_accuracy_metres"]?.toFloatOrNull()
                ?: jsonBase?.gpsAccuracyAtCalibrationMetres
                ?: 3.5f,
            signedLateralOffsetMetres = data["signed_lateral_offset_metres"]?.toDoubleOrNull()
                ?: jsonBase?.signedLateralOffsetMetres
                ?: 0.0,
            isEnabled = data["is_enabled"]?.toBooleanStrictOrNull() ?: jsonBase?.isEnabled ?: true,
            editHistory = jsonBase?.editHistory ?: emptyList()
        )
    }

    private fun buildCalibrationFolderXml(
        routeData: RouteData,
        calibrations: List<KmzManualCalibration>,
        activeCalibrationId: String?,
        upcomingCalibrationId: String?
    ): String {
        val sb = StringBuilder()
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        sb.appendLine(BLOCK_START_MARKER)
        sb.appendLine("""  <Folder id="$CALIBRATION_FOLDER_ID">""")
        sb.appendLine("""    <name>${escapeXml(CALIBRATION_FOLDER_NAME)}</name>""")
        sb.appendLine("""    <description>CTECS Smart Chainage Correction Calibrations (Schema v$SCHEMA_VERSION). Original highway alignment geometry and styles are preserved untouched.</description>""")

        // Dedicated CTECS KML styles (never alter original route styles)
        appendLineStyleXml(sb, STYLE_SAVED_COVERAGE, KML_COLOR_SAVED_CYAN, 4.5f)
        appendLineStyleXml(sb, STYLE_ACTIVE_COVERAGE, KML_COLOR_ACTIVE_GREEN, 5.5f)
        appendLineStyleXml(sb, STYLE_UPCOMING_COVERAGE, KML_COLOR_UPCOMING_BLUE, 4.0f)
        appendLineStyleXml(sb, STYLE_DISABLED_COVERAGE, KML_COLOR_DISABLED_GREY, 3.5f)
        appendReferencePointStyleXml(sb, STYLE_REFERENCE_POINT, KML_COLOR_REFERENCE_ORANGE)

        for (cal in calibrations) {
            val safeId = cal.displayCode.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val targetAlign = KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = cal.alignmentId.takeIf { it.isNotBlank() },
                alignmentName = cal.alignmentName.takeIf { it.isNotBlank() }
            )

            val coverageStyleId = when {
                !cal.isEnabled || !cal.isVerified -> STYLE_DISABLED_COVERAGE
                activeCalibrationId != null && cal.id == activeCalibrationId -> STYLE_ACTIVE_COVERAGE
                upcomingCalibrationId != null && cal.id == upcomingCalibrationId -> STYLE_UPCOMING_COVERAGE
                else -> STYLE_SAVED_COVERAGE
            }

            val coveragePoints = sampleCoveragePolylinePoints(routeData, targetAlign, cal)
            val refPoint = resolveReferencePoint(routeData, targetAlign, cal)
            val isoDate = isoFormatter.format(Date(cal.updatedAtMs))

            // 1. Coverage Range Placemark with full versioned ExtendedData
            sb.appendLine("""    <Placemark id="ctecs_cal_cov_$safeId">""")
            sb.appendLine("""      <name>${escapeXml("${cal.displayCode} Coverage (${cal.formattedBoundarySpan})")}</name>""")
            sb.appendLine(
                """      <description>${
                    escapeXml(
                        "${cal.displayCode} | REF: ${cal.manualReferenceChainage.format()} | " +
                            "Range: ${cal.formattedBoundarySpan} | Offset: ${cal.formattedOffset} | " +
                            "Status: ${cal.verificationStatus.label} | Date: $isoDate"
                    )
                }</description>"""
            )
            sb.appendLine("""      <styleUrl>#$coverageStyleId</styleUrl>""")
            sb.appendLine("""      <ExtendedData>""")
            appendDataElement(sb, "ctecs_schema_version", SCHEMA_VERSION.toString())
            appendDataElement(sb, "calibration_id", cal.displayCode)
            appendDataElement(sb, "record_id", cal.id)
            appendDataElement(sb, "project_id", cal.projectId)
            appendDataElement(sb, "highway_id", cal.highwayId)
            appendDataElement(sb, "route_id", cal.routeId)
            appendDataElement(sb, "route_file_name", cal.routeFileName.ifBlank { routeData.fileName })
            appendDataElement(sb, "alignment_id", cal.alignmentId.ifBlank { targetAlign?.id.orEmpty() })
            appendDataElement(sb, "alignment_name", cal.alignmentName.ifBlank { targetAlign?.name.orEmpty() })
            appendDataElement(sb, "alignment_fingerprint", cal.alignmentFingerprint)
            appendDataElement(sb, "reference_chainage_metres", cal.manualReferenceMetres.toString())
            appendDataElement(sb, "reference_chainage_formatted", cal.manualReferenceChainage.format())
            appendDataElement(sb, "original_kmz_metres", cal.originalKmzMetres.toString())
            appendDataElement(sb, "offset_metres", cal.offsetMetres.toString())
            appendDataElement(sb, "start_chainage_metres", cal.startChainageMetres.toString())
            appendDataElement(sb, "start_chainage_formatted", cal.startChainage.format())
            appendDataElement(sb, "end_chainage_metres", cal.endChainageMetres.toString())
            appendDataElement(sb, "end_chainage_formatted", cal.endChainage.format())
            appendDataElement(sb, "coverage_before_metres", String.format(Locale.US, "%.1f", cal.coverageBeforeMetres))
            appendDataElement(sb, "coverage_after_metres", String.format(Locale.US, "%.1f", cal.coverageAfterMetres))
            appendDataElement(sb, "coverage_radius_metres", String.format(Locale.US, "%.1f", cal.coverageRadiusMetres))
            appendDataElement(sb, "anchor_distance_along_metres", String.format(Locale.US, "%.3f", cal.anchorDistanceAlongMetres))
            appendDataElement(sb, "anchor_latitude", String.format(Locale.US, "%.7f", refPoint.latitude))
            appendDataElement(sb, "anchor_longitude", String.format(Locale.US, "%.7f", refPoint.longitude))
            appendDataElement(sb, "gps_accuracy_metres", String.format(Locale.US, "%.2f", cal.gpsAccuracyAtCalibrationMetres))
            appendDataElement(sb, "signed_lateral_offset_metres", String.format(Locale.US, "%.2f", cal.signedLateralOffsetMetres))
            appendDataElement(sb, "lane_or_direction", cal.laneOrDirection)
            appendDataElement(sb, "verification_status", cal.verificationStatus.name)
            appendDataElement(sb, "is_enabled", cal.isEnabled.toString())
            appendDataElement(sb, "is_manually_adjusted", cal.isManuallyAdjusted.toString())
            appendDataElement(sb, "created_at_ms", cal.createdAtMs.toString())
            appendDataElement(sb, "updated_at_ms", cal.updatedAtMs.toString())
            appendDataElement(sb, "calibration_date_utc", isoDate)
            appendDataElement(sb, "crs", cal.crs)
            appendDataElement(sb, "units", cal.units)
            appendDataElement(sb, "ctecs_record_json", cal.copy(appendedToKmlKmz = true).toJson().toString())
            sb.appendLine("""      </ExtendedData>""")

            if (coveragePoints.size >= 2) {
                sb.appendLine("""      <LineString>""")
                sb.appendLine("""        <tessellate>1</tessellate>""")
                val coordStr = coveragePoints.joinToString(" ") { pt ->
                    String.format(Locale.US, "%.7f,%.7f,0", pt.longitude, pt.latitude)
                }
                sb.appendLine("""        <coordinates>$coordStr</coordinates>""")
                sb.appendLine("""      </LineString>""")
            } else {
                sb.appendLine("""      <Point>""")
                sb.appendLine("""        <coordinates>${String.format(Locale.US, "%.7f,%.7f,0", refPoint.longitude, refPoint.latitude)}</coordinates>""")
                sb.appendLine("""      </Point>""")
            }
            sb.appendLine("""    </Placemark>""")

            // 2. Reference Point Marker Placemark (Distinct Orange Style)
            sb.appendLine("""    <Placemark id="ctecs_cal_ref_$safeId">""")
            sb.appendLine("""      <name>${escapeXml("${cal.displayCode} | REF: ${cal.manualReferenceChainage.format()}")}</name>""")
            sb.appendLine(
                """      <description>${
                    escapeXml(
                        "Verified Reference ${cal.manualReferenceChainage.format()} | " +
                            "Start ${cal.startChainage.format()} – End ${cal.endChainage.format()} | " +
                            "Offset ${cal.formattedOffset}"
                    )
                }</description>"""
            )
            sb.appendLine("""      <styleUrl>#$STYLE_REFERENCE_POINT</styleUrl>""")
            sb.appendLine("""      <Point>""")
            sb.appendLine("""        <coordinates>${String.format(Locale.US, "%.7f,%.7f,0", refPoint.longitude, refPoint.latitude)}</coordinates>""")
            sb.appendLine("""      </Point>""")
            sb.appendLine("""    </Placemark>""")
        }

        sb.appendLine("""  </Folder>""")
        sb.append(BLOCK_END_MARKER)
        return sb.toString()
    }

    private fun sampleCoveragePolylinePoints(
        routeData: RouteData,
        alignment: RouteAlignment?,
        cal: KmzManualCalibration
    ): List<GeoPoint> {
        if (alignment == null || alignment.points.size < 2) return emptyList()
        val cached = ChainageMatcher.getOrCreateCachedGeometry(alignment, routeData.markers)
        if (cached.totalLengthM <= 1.0) return emptyList()

        val decreasing = KmzCalibrationEngine.isDecreasingAlignment(routeData, alignment)
        val loDist = if (!decreasing) {
            (cal.anchorDistanceAlongMetres - cal.coverageBeforeMetres).coerceIn(0.0, cached.totalLengthM)
        } else {
            (cal.anchorDistanceAlongMetres - cal.coverageAfterMetres).coerceIn(0.0, cached.totalLengthM)
        }
        val hiDist = if (!decreasing) {
            (cal.anchorDistanceAlongMetres + cal.coverageAfterMetres).coerceIn(0.0, cached.totalLengthM)
        } else {
            (cal.anchorDistanceAlongMetres + cal.coverageBeforeMetres).coerceIn(0.0, cached.totalLengthM)
        }
        if (abs(hiDist - loDist) < 1.0) return emptyList()

        val sampleStepM = 100.0
        val points = mutableListOf<GeoPoint>()
        var d = loDist
        while (d < hiDist) {
            points.add(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, d))
            d += sampleStepM
        }
        points.add(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, hiDist))
        return points
    }

    private fun resolveReferencePoint(
        routeData: RouteData,
        alignment: RouteAlignment?,
        cal: KmzManualCalibration
    ): GeoPoint {
        if (cal.anchorLatitude != null && cal.anchorLongitude != null) {
            return GeoPoint(cal.anchorLatitude, cal.anchorLongitude)
        }
        if (alignment != null && alignment.points.size >= 2) {
            val cached = ChainageMatcher.getOrCreateCachedGeometry(alignment, routeData.markers)
            return ChainageMatcher.interpolatePointAtDistanceAlongAlignment(
                cached,
                cal.anchorDistanceAlongMetres.coerceIn(0.0, cached.totalLengthM)
            )
        }
        return routeData.bounds.center
    }

    private fun appendLineStyleXml(sb: StringBuilder, styleId: String, kmlColor: String, width: Float) {
        sb.appendLine("""    <Style id="$styleId">""")
        sb.appendLine("""      <LineStyle>""")
        sb.appendLine("""        <color>$kmlColor</color>""")
        sb.appendLine("""        <width>${String.format(Locale.US, "%.1f", width)}</width>""")
        sb.appendLine("""      </LineStyle>""")
        sb.appendLine("""    </Style>""")
    }

    private fun appendReferencePointStyleXml(sb: StringBuilder, styleId: String, kmlColor: String) {
        sb.appendLine("""    <Style id="$styleId">""")
        sb.appendLine("""      <IconStyle>""")
        sb.appendLine("""        <color>$kmlColor</color>""")
        sb.appendLine("""        <scale>1.2</scale>""")
        sb.appendLine("""        <Icon><href>http://maps.google.com/mapfiles/kml/paddle/orange-circle.png</href></Icon>""")
        sb.appendLine("""      </IconStyle>""")
        sb.appendLine("""      <LabelStyle>""")
        sb.appendLine("""        <color>$kmlColor</color>""")
        sb.appendLine("""        <scale>0.9</scale>""")
        sb.appendLine("""      </LabelStyle>""")
        sb.appendLine("""    </Style>""")
    }

    private fun appendDataElement(sb: StringBuilder, name: String, value: String) {
        sb.appendLine("""        <Data name="${escapeXml(name)}"><value>${escapeXml(value)}</value></Data>""")
    }

    private fun deduplicateCalibrations(calibrations: List<KmzManualCalibration>): List<KmzManualCalibration> {
        val byId = LinkedHashMap<String, KmzManualCalibration>()
        val usedCodes = mutableSetOf<String>()
        calibrations.sortedByDescending { it.updatedAtMs }.forEach { cal ->
            val existingByCode = byId.values.firstOrNull {
                it.displayCode.equals(cal.displayCode, ignoreCase = true)
            }
            if (existingByCode == null && !byId.containsKey(cal.id)) {
                val cleanCode = cal.displayCode.uppercase(Locale.US)
                if (cleanCode !in usedCodes) {
                    usedCodes.add(cleanCode)
                    byId[cal.id] = cal
                }
            }
        }
        return byId.values.sortedBy { it.manualReferenceMetres }
    }

    private fun isZipFile(file: File): Boolean {
        return try {
            val header = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(header) < 2) return false
            }
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        } catch (_: Exception) {
            false
        }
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
