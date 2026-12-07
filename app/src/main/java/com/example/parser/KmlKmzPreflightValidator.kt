package com.example.parser

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min

/**
 * Adaptive compatibility verdict produced by [KmlKmzPreflightValidator] before running the
 * standard CTECS route importer.
 */
enum class KmlImportCompatibility {
    /** Standard KML/KMZ safely handled directly by the existing CTECS importer. */
    SUPPORTED,

    /** Heavier supported file that should use staged background processing, progress & memory guards. */
    SUPPORTED_WITH_CAUTION,

    /** Too large or geometrically complex for direct import; redirect safely to Global Chainage Converter. */
    UNSUPPORTED_REDIRECT_CONVERTER,

    /** Empty, corrupted ZIP, HTML response, or invalid XML that cannot be imported. */
    INVALID_OR_CORRUPTED
}

data class KmlValidationReport(
    val fileName: String,
    val isKmz: Boolean,
    val compatibility: KmlImportCompatibility,
    val originalFileSizeBytes: Long,
    val compressedSizeBytes: Long,
    val uncompressedKmlBytes: Long,
    val zipEntryCount: Int = 0,
    val embeddedResourceCount: Int = 0,
    val primaryKmlEntryName: String = "",
    val folderCount: Int = 0,
    val placemarkCount: Int = 0,
    val pointCount: Int = 0,
    val lineStringCount: Int = 0,
    val polygonCount: Int = 0,
    val multiGeometryCount: Int = 0,
    val coordinateElementCount: Int = 0,
    val estimatedCoordinateTuples: Long = 0L,
    val estimatedMemoryMb: Double = 0.0,
    val availableHeapMb: Double = 0.0,
    val validationDurationMs: Long = 0L,
    val wasShortCircuited: Boolean = false,
    val hasDetectedCentreline: Boolean = false,
    val detectedCentrelineName: String = "",
    val userMessage: String = "",
    val internalReason: String = ""
)

/**
 * Thrown when pre-flight validation determines an uploaded KML/KMZ is genuinely unsupported for the
 * standard direct importer and should be redirected to the Global Chainage Correction & KMZ Converter.
 */
class UnsupportedKmlRouteException(
    val report: KmlValidationReport,
    val stagedFile: File,
    val originalFileName: String
) : Exception(
    "This file is too large or complex to process here. Please convert it using the KMZ/KML Converter."
)

/**
 * Lightweight, zero-DOM, zero-full-buffer streaming pre-flight validator for KML/KMZ files.
 *
 * Inspects ZIP Central Directory metadata BEFORE decompressing large entries, then streams the
 * KML in tiny 32 KB chunks to measure actual decompressed size, geometry counts, coordinate
 * volume, XML structural validity, and live JVM memory headroom — short-circuiting immediately
 * if a file exceeds safe direct-import bounds so OOM errors and UI freezes cannot occur.
 */
object KmlKmzPreflightValidator {

    private const val LOG_TAG = "CTECS_KMZ_VALIDATOR"

    // Adaptive thresholds (dynamically combined with live available JVM heap!)
    const val CAUTION_UNCOMPRESSED_KML_BYTES = 8L * 1024L * 1024L          // 8 MB
    const val UNSUPPORTED_UNCOMPRESSED_KML_BYTES = 20L * 1024L * 1024L     // 20 MB
    const val HARD_SCAN_ABORT_KML_BYTES = 24L * 1024L * 1024L              // Stop scanning stream past 24 MB

    const val CAUTION_POLYGON_COUNT = 500
    const val UNSUPPORTED_POLYGON_COUNT = 5_000

    const val CAUTION_LINESTRING_COUNT = 4_000
    const val UNSUPPORTED_TOTAL_VECTOR_GEOMETRIES = 12_000                 // Standalone LineString + Polygon + retained MultiGeometry vectors
    const val MAX_STREAMABLE_MULTIGEOMETRY_LINESTRINGS = 60_000            // Upper bound for streamed supplementary MultiGeometry LineStrings
    const val MAX_RETAINED_MULTIGEOM_LINESTRINGS = 16                      // Bounded in-memory cap per MultiGeometry container in KmzParser

    const val CAUTION_COORDINATE_ELEMENTS = 6_000
    const val UNSUPPORTED_COORDINATE_ELEMENTS = 20_000

    const val CAUTION_COORDINATE_TUPLES = 60_000L
    const val UNSUPPORTED_COORDINATE_TUPLES = 180_000L
    const val UNSUPPORTED_CENTRELINE_TOTAL_TUPLES = 250_000L

    const val MAX_SAFE_ZIP_ENTRIES = 5_000

    /**
     * Dynamically validates [file] without loading the uncompressed KML into memory.
     */
    fun validateFile(
        file: File,
        originalFileName: String = file.name,
        availableHeapMbOverride: Double? = null,
        onProgress: ((stage: String, percent: Int) -> Unit)? = null,
        isCancelled: () -> Boolean = { false }
    ): KmlValidationReport {
        val startMs = System.currentTimeMillis()
        val availHeapMb = availableHeapMbOverride ?: measureAvailableHeapMb()

        if (isCancelled()) throw CancellationException("Validation cancelled by user")

        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return invalidReport(
                fileName = originalFileName,
                isKmz = originalFileName.endsWith(".kmz", ignoreCase = true),
                fileSize = if (file.exists()) file.length() else 0L,
                availHeapMb = availHeapMb,
                startMs = startMs,
                userMessage = "The selected file is empty or could not be read. Please choose another file.",
                internalReason = "Empty or missing file"
            )
        }

        val fileSize = file.length()
        onProgress?.invoke("Inspecting file structure...", 5)

        // Check ZIP magic header (PK)
        val headerBytes = ByteArray(16)
        val headerRead = try {
            FileInputStream(file).use { it.read(headerBytes) }
        } catch (e: Exception) {
            return invalidReport(
                fileName = originalFileName,
                isKmz = originalFileName.endsWith(".kmz", ignoreCase = true),
                fileSize = fileSize,
                availHeapMb = availHeapMb,
                startMs = startMs,
                userMessage = "Unable to read the selected file. Please try again.",
                internalReason = "Header read failed: ${e.message}"
            )
        }

        val isZipHeader = headerRead >= 4 &&
            headerBytes[0] == 0x50.toByte() &&
            headerBytes[1] == 0x4B.toByte()
        val isEmptyZipSignature = isZipHeader &&
            headerBytes[2] == 0x05.toByte() &&
            headerBytes[3] == 0x06.toByte()

        if (isEmptyZipSignature) {
            return invalidReport(
                fileName = originalFileName,
                isKmz = true,
                fileSize = fileSize,
                availHeapMb = availHeapMb,
                startMs = startMs,
                userMessage = "This KMZ archive is empty. Please select a valid KML or KMZ file.",
                internalReason = "Empty ZIP EOCD signature"
            )
        }

        val isKmz = isZipHeader || originalFileName.endsWith(".kmz", ignoreCase = true)

        return if (isZipHeader) {
            validateKmzZipFile(file, originalFileName, fileSize, availHeapMb, startMs, onProgress, isCancelled)
        } else {
            // Plain KML (or misnamed .kmz that is actually XML)
            validatePlainKmlFile(file, originalFileName, isKmz, fileSize, availHeapMb, startMs, onProgress, isCancelled)
        }
    }

    private fun validateKmzZipFile(
        file: File,
        originalFileName: String,
        fileSize: Long,
        availHeapMb: Double,
        startMs: Long,
        onProgress: ((String, Int) -> Unit)?,
        isCancelled: () -> Boolean
    ): KmlValidationReport {
        var zipFile: ZipFile? = null
        try {
            zipFile = ZipFile(file)
            val entriesEnum = zipFile.entries()
            val entryNames = mutableListOf<String>()
            val entryByName = LinkedHashMap<String, ZipEntry>()
            var zipCount = 0
            var embeddedCount = 0
            var unsafeCount = 0

            while (entriesEnum.hasMoreElements()) {
                if (isCancelled()) throw CancellationException("Validation cancelled by user")
                val entry = entriesEnum.nextElement()
                zipCount++
                if (zipCount > MAX_SAFE_ZIP_ENTRIES) {
                    val report = unsupportedReport(
                        fileName = originalFileName,
                        isKmz = true,
                        fileSize = fileSize,
                        uncompressedBytes = fileSize,
                        zipEntryCount = zipCount,
                        embeddedResourceCount = embeddedCount,
                        primaryEntry = "",
                        availHeapMb = availHeapMb,
                        startMs = startMs,
                        shortCircuited = true,
                        reason = "Excessive ZIP entries ($zipCount > $MAX_SAFE_ZIP_ENTRIES)"
                    )
                    logReport(report)
                    return report
                }
                val rawName = entry.name ?: continue
                if (!KmzParser.isSafeZipEntryName(rawName)) {
                    unsafeCount++
                    continue
                }
                if (!entry.isDirectory) {
                    val norm = rawName.replace('\\', '/')
                    entryNames.add(norm)
                    entryByName[norm] = entry
                    if (!norm.endsWith(".kml", ignoreCase = true)) {
                        embeddedCount++
                    }
                }
            }

            if (zipCount == 0) {
                return invalidReport(
                    originalFileName, true, fileSize, availHeapMb, startMs,
                    "This KMZ archive is empty. Please choose a valid KML/KMZ file.",
                    "Zero ZIP entries"
                )
            }

            val bestKmlName = KmzParser.findBestKmlEntryName(entryNames)
                ?: entryNames.firstOrNull { it.endsWith(".xml", ignoreCase = true) }

            if (bestKmlName == null) {
                return invalidReport(
                    originalFileName, true, fileSize, availHeapMb, startMs,
                    if (unsafeCount > 0) "This KMZ archive contains unsafe file paths and cannot be opened."
                    else "No KML alignment file was found inside this KMZ archive.",
                    "No KML entry in KMZ (entries=$zipCount, unsafe=$unsafeCount)"
                )
            }

            val targetEntry = entryByName[bestKmlName]!!
            val declaredUncompressedSize = targetEntry.size // -1 if unknown, else exact bytes BEFORE extraction!

            // Dynamic pre-extraction check on declared uncompressed KML size + live device heap!
            if (declaredUncompressedSize > 0L) {
                val quickEstMb = (declaredUncompressedSize.toDouble() / (1024.0 * 1024.0)) * 1.4
                val heapThresholdMb = max(10.0, availHeapMb * 0.40)
                if (declaredUncompressedSize > UNSUPPORTED_UNCOMPRESSED_KML_BYTES || quickEstMb > heapThresholdMb) {
                    onProgress?.invoke("Checking KML header...", 20)
                    // Only verify first 4 KB header to confirm valid KML (not corrupted/HTML) before redirecting!
                    val validHeader = zipFile.getInputStream(targetEntry).use { stream ->
                        verifyKmlHeaderOnly(stream)
                    }
                    if (!validHeader.first) {
                        return invalidReport(
                            originalFileName, true, fileSize, availHeapMb, startMs,
                            validHeader.second,
                            "Invalid KML header inside large KMZ entry '$bestKmlName'"
                        )
                    }
                    val report = unsupportedReport(
                        fileName = originalFileName,
                        isKmz = true,
                        fileSize = fileSize,
                        uncompressedBytes = declaredUncompressedSize,
                        zipEntryCount = zipCount,
                        embeddedResourceCount = embeddedCount,
                        primaryEntry = bestKmlName,
                        availHeapMb = availHeapMb,
                        startMs = startMs,
                        shortCircuited = true,
                        reason = "Declared uncompressed KML '${bestKmlName}' is ${declaredUncompressedSize / (1024 * 1024)} MB (est ${String.format(Locale.US, "%.1f", quickEstMb)} MB vs avail ${String.format(Locale.US, "%.1f", availHeapMb)} MB)"
                    )
                    logReport(report)
                    return report
                }
            }

            // Stream-inspect the KML entry without loading it into memory
            return zipFile.getInputStream(targetEntry).use { kmlStream ->
                streamScanKml(
                    inputStream = kmlStream,
                    fileName = originalFileName,
                    isKmz = true,
                    originalFileSizeBytes = fileSize,
                    expectedUncompressedBytes = declaredUncompressedSize,
                    zipEntryCount = zipCount,
                    embeddedResourceCount = embeddedCount,
                    primaryKmlEntryName = bestKmlName,
                    availHeapMb = availHeapMb,
                    startMs = startMs,
                    onProgress = onProgress,
                    isCancelled = isCancelled
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            // Fallback: try ZipInputStream for slightly non-standard ZIP central directories
            return validateKmzViaZipInputStream(file, originalFileName, fileSize, availHeapMb, startMs, onProgress, isCancelled, e)
        } finally {
            try {
                zipFile?.close()
            } catch (_: Exception) {}
        }
    }

    private fun validateKmzViaZipInputStream(
        file: File,
        originalFileName: String,
        fileSize: Long,
        availHeapMb: Double,
        startMs: Long,
        onProgress: ((String, Int) -> Unit)?,
        isCancelled: () -> Boolean,
        primaryError: Exception
    ): KmlValidationReport {
        return try {
            FileInputStream(file).use { fis ->
                ZipInputStream(BufferedInputStream(fis, 32 * 1024)).use { zis ->
                    var entry = zis.nextEntry
                    var count = 0
                    while (entry != null) {
                        if (isCancelled()) throw CancellationException("Validation cancelled by user")
                        count++
                        val rawName = entry.name.orEmpty()
                        if (!entry.isDirectory && KmzParser.isSafeZipEntryName(rawName) &&
                            rawName.endsWith(".kml", ignoreCase = true)
                        ) {
                            return streamScanKml(
                                inputStream = zis,
                                fileName = originalFileName,
                                isKmz = true,
                                originalFileSizeBytes = fileSize,
                                expectedUncompressedBytes = entry.size,
                                zipEntryCount = count,
                                embeddedResourceCount = max(0, count - 1),
                                primaryKmlEntryName = rawName.replace('\\', '/'),
                                availHeapMb = availHeapMb,
                                startMs = startMs,
                                onProgress = onProgress,
                                isCancelled = isCancelled
                            )
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            invalidReport(
                originalFileName, true, fileSize, availHeapMb, startMs,
                "This KMZ file appears corrupted or invalid. Please select another file.",
                "ZipFile failed (${primaryError.message}) and ZipInputStream found no KML"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            invalidReport(
                originalFileName, true, fileSize, availHeapMb, startMs,
                "This KMZ archive is corrupted and cannot be opened. Please choose another file.",
                "Corrupted ZIP archive: ${e.message}"
            )
        }
    }

    private fun validatePlainKmlFile(
        file: File,
        originalFileName: String,
        isKmzNamed: Boolean,
        fileSize: Long,
        availHeapMb: Double,
        startMs: Long,
        onProgress: ((String, Int) -> Unit)?,
        isCancelled: () -> Boolean
    ): KmlValidationReport {
        val quickEstMb = (fileSize.toDouble() / (1024.0 * 1024.0)) * 1.4
        val heapThresholdMb = max(10.0, availHeapMb * 0.40)

        if (fileSize > UNSUPPORTED_UNCOMPRESSED_KML_BYTES || quickEstMb > heapThresholdMb) {
            val validHeader = FileInputStream(file).use { verifyKmlHeaderOnly(it) }
            if (!validHeader.first) {
                return invalidReport(
                    originalFileName, isKmzNamed, fileSize, availHeapMb, startMs,
                    validHeader.second,
                    "Invalid KML header on large plain file ($fileSize bytes)"
                )
            }
            val report = unsupportedReport(
                fileName = originalFileName,
                isKmz = false,
                fileSize = fileSize,
                uncompressedBytes = fileSize,
                zipEntryCount = 0,
                embeddedResourceCount = 0,
                primaryEntry = originalFileName,
                availHeapMb = availHeapMb,
                startMs = startMs,
                shortCircuited = true,
                reason = "Uncompressed KML file is ${fileSize / (1024 * 1024)} MB (exceeds direct import threshold)"
            )
            logReport(report)
            return report
        }

        return FileInputStream(file).use { fis ->
            streamScanKml(
                inputStream = BufferedInputStream(fis, 32 * 1024),
                fileName = originalFileName,
                isKmz = false,
                originalFileSizeBytes = fileSize,
                expectedUncompressedBytes = fileSize,
                zipEntryCount = 0,
                embeddedResourceCount = 0,
                primaryKmlEntryName = originalFileName,
                availHeapMb = availHeapMb,
                startMs = startMs,
                onProgress = onProgress,
                isCancelled = isCancelled
            )
        }
    }

    /**
     * Single-pass constant-memory (~64 KB RAM) streaming scanner over a KML [InputStream].
     * Counts tags and coordinate tuples directly on byte chunks without allocating Strings per tag.
     */
    private fun streamScanKml(
        inputStream: InputStream,
        fileName: String,
        isKmz: Boolean,
        originalFileSizeBytes: Long,
        expectedUncompressedBytes: Long,
        zipEntryCount: Int,
        embeddedResourceCount: Int,
        primaryKmlEntryName: String,
        availHeapMb: Double,
        startMs: Long,
        onProgress: ((String, Int) -> Unit)?,
        isCancelled: () -> Boolean
    ): KmlValidationReport {
        val buf = ByteArray(32 * 1024)
        var totalBytes = 0L
        var sawKmlOrContainer = false
        var checkedHeader = false
        val headerAccum = StringBuilder(2048)

        var folderCount = 0
        var placemarkCount = 0
        var pointCount = 0
        var lineStringCount = 0
        var polygonCount = 0
        var multiGeometryCount = 0
        var multiGeometryDepth = 0
        var multiGeometryLineStringCount = 0
        var multiGeometryCoordElemCount = 0
        var coordinateElementCount = 0
        var estimatedTuples = 0L

        // Lightweight explicit centreline & folder/placemark name tracking (fixed tiny buffer, zero extra heap)
        var insidePlacemark = false
        var insideName = false
        var pendingFolderName = false
        var currentFolderIsCentreline = false
        var currentPlacemarkHasName = false
        var currentPlacemarkIsCentreline = false
        var currentPlacemarkName = ""
        var insideExplicitCentrelineCoords = false
        var hasDetectedCentreline = false
        var detectedCentrelineName = ""
        var detectedCentrelineTuples = 0L
        val nameBuf = StringBuilder(96)

        // Lightweight streaming state machine for tag names & coordinate tuple counting
        var inTag = false
        var isClosingTag = false
        var tagNameDone = false
        val tagBuf = StringBuilder(48)
        var insideCoordinates = false
        var inCoordToken = false
        var commasInCurrentToken = 0
        var lastReportedPct = 5

        val heapBudgetMb = max(10.0, availHeapMb * 0.45)

        try {
            while (true) {
                if (isCancelled()) throw CancellationException("Validation cancelled by user")
                val read = inputStream.read(buf)
                if (read <= 0) break
                totalBytes += read

                if (!checkedHeader && headerAccum.length < 2048) {
                    val toTake = min(read, 2048 - headerAccum.length)
                    headerAccum.append(String(buf, 0, toTake, Charsets.UTF_8))
                    if (headerAccum.length >= 256 || read < buf.size) {
                        checkedHeader = true
                        val headerCheck = checkHeaderString(headerAccum.toString())
                        if (!headerCheck.first) {
                            return invalidReport(
                                fileName, isKmz, originalFileSizeBytes, availHeapMb, startMs,
                                headerCheck.second,
                                "Invalid header detected during streaming scan"
                            )
                        }
                    }
                }

                // Scan bytes in-place with zero per-tag allocations
                for (i in 0 until read) {
                    val c = (buf[i].toInt() and 0xFF).toChar()
                    if (!inTag) {
                        if (c == '<') {
                            inTag = true
                            isClosingTag = false
                            tagNameDone = false
                            tagBuf.setLength(0)
                            if (insideCoordinates && inCoordToken) {
                                if (commasInCurrentToken >= 1) {
                                    estimatedTuples++
                                    if (insideExplicitCentrelineCoords) detectedCentrelineTuples++
                                }
                                inCoordToken = false
                                commasInCurrentToken = 0
                            }
                        } else if (insideCoordinates) {
                            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                                if (inCoordToken) {
                                    if (commasInCurrentToken >= 1) {
                                        estimatedTuples++
                                        if (insideExplicitCentrelineCoords) detectedCentrelineTuples++
                                    }
                                    inCoordToken = false
                                    commasInCurrentToken = 0
                                }
                            } else {
                                if (!inCoordToken) {
                                    inCoordToken = true
                                    commasInCurrentToken = 0
                                }
                                if (c == ',') commasInCurrentToken++
                            }
                        } else if (insideName && nameBuf.length < 96) {
                            nameBuf.append(c)
                        }
                    } else {
                        if (c == '>') {
                            inTag = false
                            val rawTag = tagBuf.toString()
                            val cleanTag = rawTag.substringAfterLast(':').lowercase(Locale.ROOT)
                            if (!isClosingTag) {
                                when (cleanTag) {
                                    "kml", "document" -> sawKmlOrContainer = true
                                    "folder" -> {
                                        sawKmlOrContainer = true
                                        folderCount++
                                        pendingFolderName = true
                                    }
                                    "placemark" -> {
                                        sawKmlOrContainer = true
                                        placemarkCount++
                                        insidePlacemark = true
                                        pendingFolderName = false
                                        currentPlacemarkHasName = false
                                        currentPlacemarkName = ""
                                        currentPlacemarkIsCentreline = currentFolderIsCentreline
                                    }
                                    "name" -> {
                                        if ((insidePlacemark && !currentPlacemarkHasName) || pendingFolderName) {
                                            insideName = true
                                            nameBuf.setLength(0)
                                        }
                                    }
                                    "point" -> pointCount++
                                    "linestring", "track" -> {
                                        lineStringCount++
                                        if (multiGeometryDepth > 0) {
                                            multiGeometryLineStringCount++
                                        }
                                        if (insidePlacemark && currentPlacemarkIsCentreline) {
                                            hasDetectedCentreline = true
                                            if (detectedCentrelineName.isBlank()) {
                                                detectedCentrelineName = currentPlacemarkName.ifBlank { "Alignment Centreline" }
                                            }
                                            insideExplicitCentrelineCoords = true
                                        }
                                    }
                                    "polygon" -> polygonCount++
                                    "multigeometry" -> {
                                        multiGeometryCount++
                                        multiGeometryDepth++
                                    }
                                    "coordinates" -> {
                                        coordinateElementCount++
                                        if (multiGeometryDepth > 0) {
                                            multiGeometryCoordElemCount++
                                        }
                                        insideCoordinates = true
                                        inCoordToken = false
                                        commasInCurrentToken = 0
                                    }
                                }
                            } else {
                                when (cleanTag) {
                                    "coordinates" -> {
                                        insideCoordinates = false
                                        inCoordToken = false
                                        commasInCurrentToken = 0
                                    }
                                    "linestring", "track" -> {
                                        insideExplicitCentrelineCoords = false
                                    }
                                    "multigeometry" -> {
                                        if (multiGeometryDepth > 0) multiGeometryDepth--
                                    }
                                    "placemark" -> {
                                        insidePlacemark = false
                                        currentPlacemarkHasName = false
                                        currentPlacemarkIsCentreline = false
                                        insideExplicitCentrelineCoords = false
                                    }
                                    "folder" -> {
                                        pendingFolderName = false
                                        currentFolderIsCentreline = false
                                    }
                                    "name" -> {
                                        if (insideName) {
                                            val resolvedName = nameBuf.toString().trim()
                                            insideName = false
                                            if (insidePlacemark && !currentPlacemarkHasName) {
                                                currentPlacemarkHasName = true
                                                currentPlacemarkName = resolvedName
                                                currentPlacemarkIsCentreline = KmzParser.isExplicitCentrelineName(
                                                    placemarkName = resolvedName,
                                                    folderName = if (currentFolderIsCentreline) "Alignment Centreline" else null
                                                )
                                            } else if (pendingFolderName) {
                                                pendingFolderName = false
                                                val fLower = resolvedName.lowercase(Locale.ROOT)
                                                currentFolderIsCentreline =
                                                    (fLower.contains("centreline") || fLower.contains("centerline") ||
                                                        fLower.contains("centre line") || fLower.contains("center line")) &&
                                                        !fLower.contains("supplementary") &&
                                                        !fLower.contains("original")
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (!tagNameDone) {
                            if (tagBuf.isEmpty() && c == '/') {
                                isClosingTag = true
                            } else if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '/') {
                                tagNameDone = true
                            } else if (tagBuf.length < 44) {
                                tagBuf.append(c)
                            }
                        }
                    }
                }

                // Update validation progress smoothly (5%..45%)
                if (expectedUncompressedBytes > 0L) {
                    val pct = (5 + ((totalBytes * 40L) / expectedUncompressedBytes).toInt()).coerceIn(5, 45)
                    if (pct >= lastReportedPct + 4) {
                        lastReportedPct = pct
                        onProgress?.invoke("Validating KML complexity...", pct)
                    }
                }

                // Account for bounded streaming MultiGeometry processing in KmzParser:
                // Supplementary MultiGeometry LineStrings are streamed with a constant memory cap rather than
                // loading all thousands of CAD fragments into memory simultaneously.
                val standaloneLineStrings = (lineStringCount - multiGeometryLineStringCount).coerceAtLeast(0)
                val retainedMultiGeomVectors = min(
                    multiGeometryLineStringCount,
                    multiGeometryCount * MAX_RETAINED_MULTIGEOM_LINESTRINGS
                )
                val effectiveVectorCount = standaloneLineStrings + polygonCount + retainedMultiGeomVectors
                val standaloneCoordElems = (coordinateElementCount - multiGeometryCoordElemCount).coerceAtLeast(0)
                val effectiveCoordElems = standaloneCoordElems + retainedMultiGeomVectors

                val tupleCeiling = if (hasDetectedCentreline) {
                    UNSUPPORTED_CENTRELINE_TOTAL_TUPLES
                } else {
                    UNSUPPORTED_COORDINATE_TUPLES
                }

                val liveEstMb = estimateStreamingMemoryMb(
                    uncompressedKmlBytes = totalBytes,
                    standaloneLineStringCount = standaloneLineStrings,
                    multiGeometryLineStringCount = multiGeometryLineStringCount,
                    retainedMultiGeomVectors = retainedMultiGeomVectors,
                    polygonCount = polygonCount,
                    totalCoordinateTuples = estimatedTuples,
                    hasDetectedCentreline = hasDetectedCentreline,
                    detectedCentrelineTuples = detectedCentrelineTuples
                )

                val exceedsDirectLimits =
                    totalBytes > HARD_SCAN_ABORT_KML_BYTES ||
                        totalBytes > UNSUPPORTED_UNCOMPRESSED_KML_BYTES ||
                        polygonCount > UNSUPPORTED_POLYGON_COUNT ||
                        effectiveVectorCount > UNSUPPORTED_TOTAL_VECTOR_GEOMETRIES ||
                        multiGeometryLineStringCount > MAX_STREAMABLE_MULTIGEOMETRY_LINESTRINGS ||
                        effectiveCoordElems > UNSUPPORTED_COORDINATE_ELEMENTS ||
                        estimatedTuples > tupleCeiling ||
                        liveEstMb > heapBudgetMb

                if (exceedsDirectLimits) {
                    val report = KmlValidationReport(
                        fileName = fileName,
                        isKmz = isKmz,
                        compatibility = KmlImportCompatibility.UNSUPPORTED_REDIRECT_CONVERTER,
                        originalFileSizeBytes = originalFileSizeBytes,
                        compressedSizeBytes = if (isKmz) originalFileSizeBytes else totalBytes,
                        uncompressedKmlBytes = max(totalBytes, expectedUncompressedBytes),
                        zipEntryCount = zipEntryCount,
                        embeddedResourceCount = embeddedResourceCount,
                        primaryKmlEntryName = primaryKmlEntryName,
                        folderCount = folderCount,
                        placemarkCount = placemarkCount,
                        pointCount = pointCount,
                        lineStringCount = lineStringCount,
                        polygonCount = polygonCount,
                        multiGeometryCount = multiGeometryCount,
                        coordinateElementCount = coordinateElementCount,
                        estimatedCoordinateTuples = estimatedTuples,
                        estimatedMemoryMb = liveEstMb,
                        availableHeapMb = availHeapMb,
                        validationDurationMs = System.currentTimeMillis() - startMs,
                        wasShortCircuited = true,
                        hasDetectedCentreline = hasDetectedCentreline,
                        detectedCentrelineName = detectedCentrelineName,
                        userMessage = "This file is too large or complex to process here. Please convert it using the KMZ/KML Converter.",
                        internalReason = buildUnsupportedReason(totalBytes, polygonCount, lineStringCount, coordinateElementCount, estimatedTuples, liveEstMb, availHeapMb)
                    )
                    logReport(report)
                    return report
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return invalidReport(
                fileName, isKmz, originalFileSizeBytes, availHeapMb, startMs,
                "This file appears corrupted or could not be read. Please select a valid KML/KMZ file.",
                "Stream scan exception: ${e.message}"
            )
        }

        if (!checkedHeader && headerAccum.isNotEmpty()) {
            val headerCheck = checkHeaderString(headerAccum.toString())
            if (!headerCheck.first) {
                return invalidReport(
                    fileName, isKmz, originalFileSizeBytes, availHeapMb, startMs,
                    headerCheck.second,
                    "Invalid small KML header"
                )
            }
        }

        if (totalBytes == 0L || !sawKmlOrContainer) {
            return invalidReport(
                fileName, isKmz, originalFileSizeBytes, availHeapMb, startMs,
                "This file does not contain valid KML alignment data. Please select another file.",
                "Missing <kml>/<Document>/<Folder>/<Placemark> tag (bytes=$totalBytes)"
            )
        }

        // Reject files that have valid KML wrapper but ZERO geometries of any kind
        val totalGeometries = pointCount + lineStringCount + polygonCount
        if (totalGeometries == 0 && coordinateElementCount == 0) {
            return invalidReport(
                fileName, isKmz, originalFileSizeBytes, availHeapMb, startMs,
                "No route geometry or chainage markers were found in this KML/KMZ file.",
                "Zero geometry elements in KML"
            )
        }

        val standaloneLineStrings = (lineStringCount - multiGeometryLineStringCount).coerceAtLeast(0)
        val retainedMultiGeomVectors = min(
            multiGeometryLineStringCount,
            multiGeometryCount * MAX_RETAINED_MULTIGEOM_LINESTRINGS
        )
        val finalEstMb = estimateStreamingMemoryMb(
            uncompressedKmlBytes = totalBytes,
            standaloneLineStringCount = standaloneLineStrings,
            multiGeometryLineStringCount = multiGeometryLineStringCount,
            retainedMultiGeomVectors = retainedMultiGeomVectors,
            polygonCount = polygonCount,
            totalCoordinateTuples = estimatedTuples,
            hasDetectedCentreline = hasDetectedCentreline,
            detectedCentrelineTuples = detectedCentrelineTuples
        )

        val isCaution =
            totalBytes > CAUTION_UNCOMPRESSED_KML_BYTES ||
                polygonCount > CAUTION_POLYGON_COUNT ||
                lineStringCount > CAUTION_LINESTRING_COUNT ||
                coordinateElementCount > CAUTION_COORDINATE_ELEMENTS ||
                estimatedTuples > CAUTION_COORDINATE_TUPLES ||
                finalEstMb > (availHeapMb * 0.30)

        val verdict = if (isCaution) {
            KmlImportCompatibility.SUPPORTED_WITH_CAUTION
        } else {
            KmlImportCompatibility.SUPPORTED
        }

        val report = KmlValidationReport(
            fileName = fileName,
            isKmz = isKmz,
            compatibility = verdict,
            originalFileSizeBytes = originalFileSizeBytes,
            compressedSizeBytes = if (isKmz) originalFileSizeBytes else totalBytes,
            uncompressedKmlBytes = totalBytes,
            zipEntryCount = zipEntryCount,
            embeddedResourceCount = embeddedResourceCount,
            primaryKmlEntryName = primaryKmlEntryName,
            folderCount = folderCount,
            placemarkCount = placemarkCount,
            pointCount = pointCount,
            lineStringCount = lineStringCount,
            polygonCount = polygonCount,
            multiGeometryCount = multiGeometryCount,
            coordinateElementCount = coordinateElementCount,
            estimatedCoordinateTuples = estimatedTuples,
            estimatedMemoryMb = finalEstMb,
            availableHeapMb = availHeapMb,
            validationDurationMs = System.currentTimeMillis() - startMs,
            wasShortCircuited = false,
            hasDetectedCentreline = hasDetectedCentreline,
            detectedCentrelineName = detectedCentrelineName,
            userMessage = if (verdict == KmlImportCompatibility.SUPPORTED_WITH_CAUTION) {
                if (hasDetectedCentreline) {
                    "Detected existing centreline '$detectedCentrelineName' — importing safely..."
                } else {
                    "Large alignment detected — processing safely in background..."
                }
            } else {
                "Validated alignment"
            },
            internalReason = if (hasDetectedCentreline) {
                "Compatible (${verdict.name}, centreline='$detectedCentrelineName')"
            } else {
                "Compatible (${verdict.name})"
            }
        )
        logReport(report)
        return report
    }

    private fun verifyKmlHeaderOnly(inputStream: InputStream): Pair<Boolean, String> {
        val probe = ByteArray(4096)
        val read = try { inputStream.read(probe) } catch (_: Exception) { -1 }
        if (read <= 0) return false to "This KML file is empty."
        val text = String(probe, 0, read, Charsets.UTF_8)
        return checkHeaderString(text)
    }

    private fun checkHeaderString(raw: String): Pair<Boolean, String> {
        val clean = raw.removePrefix("\uFEFF").trimStart()
        if (clean.isEmpty()) return false to "The selected file is empty."
        val lower = clean.lowercase(Locale.ROOT)
        if (lower.startsWith("<!doctype html") || lower.startsWith("<html") || lower.startsWith("<head") || lower.startsWith("<body")) {
            return false to "The selected file is a webpage (HTML), not a valid KML/KMZ alignment."
        }
        if (!clean.startsWith("<") && !lower.contains("<kml") && !lower.contains("<?xml")) {
            return false to "Invalid or corrupted XML structure. Please select a valid KML or KMZ file."
        }
        return true to ""
    }

    internal fun estimateRequiredMemoryMb(
        uncompressedKmlBytes: Long,
        lineStringCount: Int,
        polygonCount: Int,
        coordinateTuples: Long
    ): Double {
        // Streaming parser base overhead (~2x KML bytes peak transient) + geometry objects (~120 bytes/tuple + 400 bytes/vector)
        val baseMb = (uncompressedKmlBytes.toDouble() / (1024.0 * 1024.0)) * 2.2
        val geomMb = ((lineStringCount + polygonCount) * 400.0 + coordinateTuples * 120.0) / (1024.0 * 1024.0)
        return baseMb + geomMb
    }

    private fun estimateStreamingMemoryMb(
        uncompressedKmlBytes: Long,
        standaloneLineStringCount: Int,
        multiGeometryLineStringCount: Int,
        retainedMultiGeomVectors: Int,
        polygonCount: Int,
        totalCoordinateTuples: Long,
        hasDetectedCentreline: Boolean,
        detectedCentrelineTuples: Long
    ): Double {
        if (multiGeometryLineStringCount <= 0) {
            return estimateRequiredMemoryMb(
                uncompressedKmlBytes = uncompressedKmlBytes,
                lineStringCount = standaloneLineStringCount,
                polygonCount = polygonCount,
                coordinateTuples = totalCoordinateTuples
            )
        }
        // Bounded MultiGeometry streaming: PullParser uses a small fixed buffer (~64 KB) and only retains
        // the explicit centreline plus a bounded set of longest supplementary MultiGeometry vectors.
        val uncompressedMb = uncompressedKmlBytes.toDouble() / (1024.0 * 1024.0)
        val baseMb = if (hasDetectedCentreline) {
            min(uncompressedMb * 1.15, 7.0)
        } else {
            min(uncompressedMb * 1.45, 10.0)
        }
        val retainedVectors = standaloneLineStringCount + polygonCount + retainedMultiGeomVectors
        val retainedTuples = if (hasDetectedCentreline) {
            max(detectedCentrelineTuples, min(totalCoordinateTuples, 15_000L))
        } else {
            min(totalCoordinateTuples, 25_000L)
        }
        val geomMb = (retainedVectors * 400.0 + retainedTuples * 120.0) / (1024.0 * 1024.0)
        return baseMb + geomMb
    }

    internal fun measureAvailableHeapMb(): Double {
        val rt = Runtime.getRuntime()
        val maxMem = rt.maxMemory()
        val usedMem = rt.totalMemory() - rt.freeMemory()
        val availBytes = (maxMem - usedMem).coerceAtLeast(16L * 1024L * 1024L)
        return availBytes.toDouble() / (1024.0 * 1024.0)
    }

    private fun buildUnsupportedReason(
        bytes: Long,
        polygons: Int,
        lines: Int,
        coordElems: Int,
        tuples: Long,
        estMb: Double,
        availMb: Double
    ): String {
        return "Uncompressed=${bytes / (1024 * 1024)}MB, Polygons=$polygons, LineStrings=$lines, " +
            "CoordElems=$coordElems, Tuples=$tuples, EstMem=${String.format(Locale.US, "%.1f", estMb)}MB, AvailHeap=${String.format(Locale.US, "%.1f", availMb)}MB"
    }

    private fun unsupportedReport(
        fileName: String,
        isKmz: Boolean,
        fileSize: Long,
        uncompressedBytes: Long,
        zipEntryCount: Int,
        embeddedResourceCount: Int,
        primaryEntry: String,
        availHeapMb: Double,
        startMs: Long,
        shortCircuited: Boolean,
        reason: String
    ) = KmlValidationReport(
        fileName = fileName,
        isKmz = isKmz,
        compatibility = KmlImportCompatibility.UNSUPPORTED_REDIRECT_CONVERTER,
        originalFileSizeBytes = fileSize,
        compressedSizeBytes = fileSize,
        uncompressedKmlBytes = uncompressedBytes,
        zipEntryCount = zipEntryCount,
        embeddedResourceCount = embeddedResourceCount,
        primaryKmlEntryName = primaryEntry,
        estimatedMemoryMb = estimateRequiredMemoryMb(uncompressedBytes, 0, 0, 0L),
        availableHeapMb = availHeapMb,
        validationDurationMs = System.currentTimeMillis() - startMs,
        wasShortCircuited = shortCircuited,
        userMessage = "This file is too large or complex to process here. Please convert it using the KMZ/KML Converter.",
        internalReason = reason
    )

    private fun invalidReport(
        fileName: String,
        isKmz: Boolean,
        fileSize: Long,
        availHeapMb: Double,
        startMs: Long,
        userMessage: String,
        internalReason: String
    ): KmlValidationReport {
        val report = KmlValidationReport(
            fileName = fileName,
            isKmz = isKmz,
            compatibility = KmlImportCompatibility.INVALID_OR_CORRUPTED,
            originalFileSizeBytes = fileSize,
            compressedSizeBytes = fileSize,
            uncompressedKmlBytes = 0L,
            availableHeapMb = availHeapMb,
            validationDurationMs = System.currentTimeMillis() - startMs,
            userMessage = userMessage,
            internalReason = internalReason
        )
        logReport(report)
        return report
    }

    private fun logReport(report: KmlValidationReport) {
        try {
            android.util.Log.i(
                LOG_TAG,
                "Preflight verdict=${report.compatibility} | kmz=${report.isKmz} | " +
                    "fileBytes=${report.originalFileSizeBytes} | uncompressedBytes=${report.uncompressedKmlBytes} | " +
                    "zipEntries=${report.zipEntryCount} | folders=${report.folderCount} | placemarks=${report.placemarkCount} | " +
                    "pts=${report.pointCount} | lines=${report.lineStringCount} | polys=${report.polygonCount} | " +
                    "multiGeom=${report.multiGeometryCount} | coordElems=${report.coordinateElementCount} | " +
                    "tuples=${report.estimatedCoordinateTuples} | estMemMb=${String.format(Locale.US, "%.1f", report.estimatedMemoryMb)} | " +
                    "availHeapMb=${String.format(Locale.US, "%.1f", report.availableHeapMb)} | " +
                    "shortCircuit=${report.wasShortCircuited} | durationMs=${report.validationDurationMs} | reason=${report.internalReason}"
            )
        } catch (_: Throwable) {
            // Safe no-op in plain JVM unit test environment
        }
    }
}
