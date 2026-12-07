package com.example.globalchainage

import com.example.geo.GeoUtils
import com.example.model.Chainage
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.parser.KmlKmzCalibrationCodec
import kotlinx.coroutines.CancellationException
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackReader
import java.io.Reader
import java.io.StringReader
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Independent, streaming-safe KML/KMZ parser for the Global Chainage Correction & KMZ Converter.
 *
 * - Supports both small files ([parseBytes]) and massive multi-megabyte CAD KMZ/KML archives
 *   ([parseFile]) such as 50+ MB uncompressed KMLs with 100,000+ Polygons / 15,000+ LineStrings.
 * - Streams XML directly from [ZipFile] or [FileInputStream] via [AmpersandSanitizingReader]
 *   with zero full-file ByteArray/String buffering on large files.
 * - Bounds retained geometry lists cleanly while computing exact [GeoBounds], feature counts,
 *   all chainage placemarks, and preserving key highway carriageways (Centreline/LHS/RHS/Main).
 * - Supports cooperative cancellation and progress callbacks.
 * - Does not touch or modify existing KmzParser or Local Chainage Calibration state.
 */
object GlobalKmlKmzParser {

    const val GLOBAL_CORRECTION_METADATA_KEY = "ctecs_global_chainage_corrected"

    private const val LARGE_FILE_UNCOMPRESSED_THRESHOLD = 4L * 1024L * 1024L // 4 MB
    private const val MAX_INLINE_EMBEDDED_ASSETS_BYTES = 4L * 1024L * 1024L // 4 MB
    private const val MAX_RETAINED_LINE_GEOMETRIES = 1_200
    private const val MAX_RETAINED_POLYGON_GEOMETRIES = 250
    private const val MAX_RETAINED_NON_CHAINAGE_POINTS = 1_500
    private const val MAX_RETAINED_CHAINAGE_PLACEMARKS = 25_000
    private const val MAX_VERTICES_PER_RETAINED_LINE = 2_000

    /**
     * Streaming file-based parser designed for both standard files and heavy CAD KMZ/KML files
     * redirected from normal CTECS import. Uses constant-overhead I/O without loading full XML
     * into memory.
     */
    fun parseFile(
        file: File,
        fileName: String = file.name,
        onProgress: ((stage: String, percent: Int) -> Unit)? = null,
        isCancelled: () -> Boolean = { false }
    ): Result<ImportedAlignmentPackage> {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return Result.failure(IllegalArgumentException("The selected KML/KMZ file is empty or missing."))
        }
        return try {
            if (isCancelled()) throw CancellationException("Import cancelled.")
            onProgress?.invoke("Inspecting archive...", 5)

            val header = ByteArray(4)
            val headerLen = FileInputStream(file).use { it.read(header) }
            val isZip = headerLen >= 4 && isZipSignature(header)

            if (isZip) {
                parseKmzFileStreaming(
                    file = file,
                    fileName = fileName,
                    onProgress = onProgress,
                    isCancelled = isCancelled
                )
            } else {
                val fileSize = file.length()
                val largeMode = fileSize > LARGE_FILE_UNCOMPRESSED_THRESHOLD
                onProgress?.invoke("Streaming KML geometry...", 12)
                FileInputStream(file).use { fis ->
                    val counting = CountingInputStream(fis)
                    val reader = AmpersandSanitizingReader(
                        InputStreamReader(BufferedInputStream(counting, 64 * 1024), Charsets.UTF_8)
                    )
                    val parsed = parseKmlReaderStreaming(
                        reader = reader,
                        fileName = fileName,
                        fileSizeBytes = fileSize,
                        expectedUncompressedBytes = fileSize,
                        bytesReadProvider = { counting.bytesRead },
                        isKmz = false,
                        primaryKmlEntryName = if (fileName.endsWith(".kml", ignoreCase = true)) fileName else "doc.kml",
                        originalBytes = if (largeMode) ByteArray(0) else file.readBytes(),
                        originalKmlXml = if (largeMode) "" else "",
                        embeddedAssets = emptyMap(),
                        sourceFilePath = file.absolutePath,
                        isLargeStreamedMode = largeMode,
                        onProgress = onProgress,
                        isCancelled = isCancelled
                    )
                    Result.success(parsed)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: OutOfMemoryError) {
            Result.failure(
                IllegalStateException(
                    "This file requires more memory than currently available on this device. Please close other apps or use a smaller section."
                )
            )
        } catch (e: Exception) {
            Result.failure(
                IllegalArgumentException(
                    "Unable to read KML/KMZ alignment: ${e.message ?: "Malformed or unsupported file"}",
                    e
                )
            )
        }
    }

    private fun parseKmzFileStreaming(
        file: File,
        fileName: String,
        onProgress: ((stage: String, percent: Int) -> Unit)?,
        isCancelled: () -> Boolean
    ): Result<ImportedAlignmentPackage> {
        ZipFile(file).use { zipFile ->
            val kmlEntryNames = mutableListOf<String>()
            val assetEntryNames = mutableListOf<String>()
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                if (isCancelled()) throw CancellationException("Import cancelled.")
                val entry = entries.nextElement()
                val name = entry.name ?: continue
                if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    return Result.failure(IllegalArgumentException("Archive contains an unsafe file path."))
                }
                if (entry.isDirectory || name.startsWith("__MACOSX/")) continue
                if (name.endsWith(".kml", ignoreCase = true)) {
                    kmlEntryNames.add(name)
                } else {
                    assetEntryNames.add(name)
                }
            }

            if (kmlEntryNames.isEmpty()) {
                return Result.failure(IllegalArgumentException("No KML document found inside KMZ archive '$fileName'."))
            }

            val selectedKmlName = selectPrimaryKmlEntry(kmlEntryNames)
            val primaryEntry = zipFile.getEntry(selectedKmlName)
                ?: return Result.failure(IllegalArgumentException("Unable to open KML entry '$selectedKmlName'."))

            val declaredSize = primaryEntry.size.takeIf { it > 0L } ?: (file.length() * 8L)
            val largeMode = declaredSize > LARGE_FILE_UNCOMPRESSED_THRESHOLD || file.length() > LARGE_FILE_UNCOMPRESSED_THRESHOLD

            // Preserve small non-KML embedded assets in memory only for small archives;
            // large archives stream assets directly from sourceFilePath during export.
            val embeddedAssets = LinkedHashMap<String, ByteArray>()
            if (!largeMode) {
                var totalAssetBytes = 0L
                for (assetName in assetEntryNames) {
                    val ae = zipFile.getEntry(assetName) ?: continue
                    val sz = ae.size
                    if (sz > 0L && totalAssetBytes + sz > MAX_INLINE_EMBEDDED_ASSETS_BYTES) break
                    val data = zipFile.getInputStream(ae).use { it.readBytes() }
                    totalAssetBytes += data.size
                    if (totalAssetBytes <= MAX_INLINE_EMBEDDED_ASSETS_BYTES) {
                        embeddedAssets[assetName] = data
                    } else break
                }
            }

            onProgress?.invoke("Streaming KMZ alignment...", 12)
            zipFile.getInputStream(primaryEntry).use { rawStream ->
                val counting = CountingInputStream(rawStream)
                val reader = AmpersandSanitizingReader(
                    InputStreamReader(BufferedInputStream(counting, 64 * 1024), Charsets.UTF_8)
                )
                val parsed = parseKmlReaderStreaming(
                    reader = reader,
                    fileName = fileName,
                    fileSizeBytes = file.length(),
                    expectedUncompressedBytes = declaredSize,
                    bytesReadProvider = { counting.bytesRead },
                    isKmz = true,
                    primaryKmlEntryName = selectedKmlName,
                    originalBytes = if (largeMode) ByteArray(0) else file.readBytes(),
                    originalKmlXml = "",
                    embeddedAssets = embeddedAssets,
                    sourceFilePath = file.absolutePath,
                    isLargeStreamedMode = largeMode,
                    onProgress = onProgress,
                    isCancelled = isCancelled
                )
                return Result.success(parsed)
            }
        }
    }

    fun parseBytes(
        bytes: ByteArray,
        fileName: String
    ): Result<ImportedAlignmentPackage> {
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("The selected KML/KMZ file is empty."))
        }
        return try {
            val isZip = isZipSignature(bytes)
            val embeddedAssets = LinkedHashMap<String, ByteArray>()
            val kmlEntries = LinkedHashMap<String, ByteArray>()

            if (isZip) {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = entry.name
                            val data = zis.readBytes()
                            if (name.endsWith(".kml", ignoreCase = true) && !name.startsWith("__MACOSX/")) {
                                kmlEntries[name] = data
                            } else if (!name.startsWith("__MACOSX/")) {
                                embeddedAssets[name] = data
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                if (kmlEntries.isEmpty()) {
                    return Result.failure(IllegalArgumentException("No KML document found inside KMZ archive '$fileName'."))
                }
            }

            val selectedKmlName: String
            val rawKmlBytes: ByteArray
            if (isZip) {
                selectedKmlName = selectPrimaryKmlEntry(kmlEntries.keys.toList())
                rawKmlBytes = kmlEntries[selectedKmlName]!!
                kmlEntries.forEach { (k, v) ->
                    if (k != selectedKmlName) embeddedAssets[k] = v
                }
            } else {
                selectedKmlName = if (fileName.endsWith(".kml", ignoreCase = true)) fileName else "doc.kml"
                rawKmlBytes = bytes
            }

            val largeMode = rawKmlBytes.size.toLong() > LARGE_FILE_UNCOMPRESSED_THRESHOLD
            val kmlXmlForPackage = if (largeMode) "" else decodeXmlText(rawKmlBytes)
            val counting = CountingInputStream(ByteArrayInputStream(rawKmlBytes))
            val reader = AmpersandSanitizingReader(InputStreamReader(counting, Charsets.UTF_8))

            val parsed = parseKmlReaderStreaming(
                reader = reader,
                fileName = fileName,
                fileSizeBytes = bytes.size.toLong(),
                expectedUncompressedBytes = rawKmlBytes.size.toLong(),
                bytesReadProvider = { counting.bytesRead },
                isKmz = isZip || fileName.endsWith(".kmz", ignoreCase = true),
                primaryKmlEntryName = selectedKmlName,
                originalBytes = if (largeMode) ByteArray(0) else bytes,
                originalKmlXml = kmlXmlForPackage,
                embeddedAssets = embeddedAssets,
                sourceFilePath = null,
                isLargeStreamedMode = largeMode,
                onProgress = null,
                isCancelled = { false }
            )
            Result.success(parsed)
        } catch (_: OutOfMemoryError) {
            Result.failure(
                IllegalStateException("This file requires more memory than currently available on this device.")
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Unable to read KML/KMZ alignment: ${e.message ?: "Malformed file"}", e))
        }
    }

    private class RunningBounds {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        var hasAny = false

        fun include(lat: Double, lon: Double) {
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lon < minLon) minLon = lon
            if (lon > maxLon) maxLon = lon
            hasAny = true
        }

        fun includePoint(pt: GeoPoint) = include(pt.latitude, pt.longitude)

        fun toGeoBounds(): GeoBounds {
            return if (!hasAny) GeoBounds(0.0, 0.0, 0.0, 0.0)
            else GeoBounds(minLat, maxLat, minLon, maxLon)
        }
    }

    private fun parseKmlReaderStreaming(
        reader: Reader,
        fileName: String,
        fileSizeBytes: Long,
        expectedUncompressedBytes: Long,
        bytesReadProvider: () -> Long,
        isKmz: Boolean,
        primaryKmlEntryName: String,
        originalBytes: ByteArray,
        originalKmlXml: String,
        embeddedAssets: Map<String, ByteArray>,
        sourceFilePath: String?,
        isLargeStreamedMode: Boolean,
        onProgress: ((String, Int) -> Unit)?,
        isCancelled: () -> Boolean
    ): ImportedAlignmentPackage {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
        val parser = factory.newPullParser()
        parser.setInput(reader)

        var documentName: String? = null
        val folderStack = ArrayDeque<String>()
        val discoveredFolders = LinkedHashSet<String>()
        val retainedLineGeometries = ArrayList<ImportedGeometryItem>(256)
        val retainedPolygonGeometries = ArrayList<ImportedGeometryItem>(64)
        val retainedPointGeometries = ArrayList<ImportedGeometryItem>(128)
        val chainagePlacemarks = ArrayList<ChainagePlacemark>(256)
        val warnings = mutableListOf<String>()
        val runningBounds = RunningBounds()

        var sawKmlRootElement = false
        var hasMultiGeometry = false
        var hasPolygons = false
        var hasExistingCentreline = false
        var hasLhs = false
        var hasRhs = false
        var alreadyCorrected = false
        var previousCorrectionNote: String? = null
        var detectedCrs = "WGS84 (EPSG:4326)"
        var skipCalibrationFolderDepth = 0

        var totalPlacemarks = 0
        var totalLineStrings = 0
        var totalPolygons = 0
        var skippedPolygonsForMemory = 0
        var skippedLinesForMemory = 0

        var inDocumentHeader = false
        var lastReportedPercent = 12

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""

                    if (tag == "kml" || tag == "document" || tag == "placemark") {
                        sawKmlRootElement = true
                    }

                    if (skipCalibrationFolderDepth > 0) {
                        skipCalibrationFolderDepth++
                        event = parser.next()
                        continue
                    }

                    when (tag) {
                        "document" -> {
                            inDocumentHeader = true
                        }
                        "folder" -> {
                            inDocumentHeader = false
                            val folderId = parser.getAttributeValue(null, "id").orEmpty()
                            if (folderId.equals(KmlKmzCalibrationCodec.CALIBRATION_FOLDER_ID, ignoreCase = true)) {
                                skipCalibrationFolderDepth = 1
                            } else {
                                folderStack.addLast("Folder")
                            }
                        }
                        "name" -> {
                            val text = safeNextText(parser)
                            if (inDocumentHeader && documentName == null && text.isNotBlank()) {
                                documentName = text
                            } else if (folderStack.isNotEmpty() && folderStack.peekLast() == "Folder") {
                                folderStack.removeLast()
                                val cleanName = text.ifBlank { "Unnamed Folder" }
                                folderStack.addLast(cleanName)
                                if (discoveredFolders.size < 500) {
                                    discoveredFolders.add(folderStack.joinToString(" / "))
                                }
                            }
                        }
                        "extendeddata" -> {
                            if (inDocumentHeader) {
                                val docData = parseExtendedDataMap(parser)
                                if (docData[GLOBAL_CORRECTION_METADATA_KEY].equals("true", ignoreCase = true)) {
                                    alreadyCorrected = true
                                    val modelLabel = docData["ctecs_global_model"].orEmpty()
                                    val offsetLabel = docData["ctecs_global_offset_summary"].orEmpty()
                                    val dateLabel = docData["ctecs_global_correction_date"].orEmpty()
                                    previousCorrectionNote = listOf(modelLabel, offsetLabel, dateLabel)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" • ")
                                        .ifBlank { "Previously converted with Global Chainage Correction" }
                                }
                                docData["crs"]?.takeIf { it.isNotBlank() }?.let { detectedCrs = it }
                            }
                        }
                        "placemark" -> {
                            inDocumentHeader = false
                            totalPlacemarks++

                            if (totalPlacemarks % 250 == 0) {
                                if (isCancelled()) throw CancellationException("Import cancelled.")
                                if (onProgress != null && expectedUncompressedBytes > 0L) {
                                    val pct = (12 + ((bytesReadProvider().toDouble() / expectedUncompressedBytes.toDouble()) * 78.0).toInt())
                                        .coerceIn(12, 90)
                                    if (pct > lastReportedPercent) {
                                        lastReportedPercent = pct
                                        onProgress.invoke(
                                            "Analyzing geometry ($totalPlacemarks features)...",
                                            pct
                                        )
                                    }
                                }
                            }

                            val polygonQuotaFull = retainedPolygonGeometries.size >= MAX_RETAINED_POLYGON_GEOMETRIES
                            val parsedPlacemark = parsePlacemarkStreaming(
                                parser = parser,
                                folderPath = folderStack.toList(),
                                index = totalPlacemarks,
                                runningBounds = runningBounds,
                                skipDetailedPolygonRetention = polygonQuotaFull,
                                compactVertices = isLargeStreamedMode || totalPlacemarks > 1_500
                            )

                            if (parsedPlacemark.hadMultiGeometry) hasMultiGeometry = true
                            if (parsedPlacemark.hadPolygon) hasPolygons = true
                            totalLineStrings += parsedPlacemark.lineStringCount
                            totalPolygons += parsedPlacemark.polygonCount

                            val item = parsedPlacemark.item
                            if (item != null) {
                                // Track carriageway flags globally even if geometry is compacted
                                if (item.carriagewayClass == CarriagewayClass.CENTRELINE && item.primaryPolyline.size >= 2) {
                                    hasExistingCentreline = true
                                }
                                if (item.carriagewayClass == CarriagewayClass.LHS && (item.linePaths.isNotEmpty() || item.polygonRings.isNotEmpty())) {
                                    hasLhs = true
                                }
                                if (item.carriagewayClass == CarriagewayClass.RHS && (item.linePaths.isNotEmpty() || item.polygonRings.isNotEmpty())) {
                                    hasRhs = true
                                }

                                // Always collect chainage placemarks (up to generous 25,000 limit)
                                if (item.point != null && item.parsedChainage != null && chainagePlacemarks.size < MAX_RETAINED_CHAINAGE_PLACEMARKS) {
                                    chainagePlacemarks.add(
                                        ChainagePlacemark(
                                            id = "ch-${chainagePlacemarks.size + 1}-${item.id}",
                                            originalLabel = item.name.ifBlank { item.parsedChainage.format() },
                                            originalChainage = item.parsedChainage,
                                            point = item.point,
                                            folderPath = item.folderPath,
                                            description = item.description,
                                            carriagewayClass = item.carriagewayClass,
                                            extendedData = item.extendedData
                                        )
                                    )
                                }

                                // Retain geometries with priority & strict RAM cap
                                when {
                                    item.linePaths.isNotEmpty() -> {
                                        if (retainedLineGeometries.size < MAX_RETAINED_LINE_GEOMETRIES) {
                                            retainedLineGeometries.add(item)
                                        } else {
                                            // Keep longer / higher-priority corridor lines (never drop the main highway!)
                                            val isPriority = item.carriagewayClass == CarriagewayClass.CENTRELINE ||
                                                item.carriagewayClass == CarriagewayClass.LHS ||
                                                item.carriagewayClass == CarriagewayClass.RHS ||
                                                item.carriagewayClass == CarriagewayClass.MAIN
                                            val replaceIdx = findWeakestRetainedLineIndex(retainedLineGeometries)
                                            if (replaceIdx >= 0) {
                                                val weakest = retainedLineGeometries[replaceIdx]
                                                val weakestPriority = weakest.carriagewayClass == CarriagewayClass.CENTRELINE ||
                                                    weakest.carriagewayClass == CarriagewayClass.LHS ||
                                                    weakest.carriagewayClass == CarriagewayClass.RHS ||
                                                    weakest.carriagewayClass == CarriagewayClass.MAIN
                                                val shouldReplace = (isPriority && !weakestPriority) ||
                                                    (isPriority == weakestPriority && item.lengthMetres > weakest.lengthMetres)
                                                if (shouldReplace) {
                                                    retainedLineGeometries[replaceIdx] = item
                                                }
                                            }
                                            skippedLinesForMemory++
                                        }
                                    }
                                    item.polygonRings.isNotEmpty() -> {
                                        if (retainedPolygonGeometries.size < MAX_RETAINED_POLYGON_GEOMETRIES) {
                                            retainedPolygonGeometries.add(item)
                                        } else {
                                            skippedPolygonsForMemory++
                                        }
                                    }
                                    item.point != null -> {
                                        if (item.parsedChainage != null || retainedPointGeometries.size < MAX_RETAINED_NON_CHAINAGE_POINTS) {
                                            if (retainedPointGeometries.size < MAX_RETAINED_NON_CHAINAGE_POINTS + 5_000) {
                                                retainedPointGeometries.add(item)
                                            }
                                        }
                                    }
                                }
                            } else if (parsedPlacemark.skippedPolygonOnly) {
                                skippedPolygonsForMemory++
                            }

                            parsedPlacemark.extraPoints.forEachIndexed { idx, extraPt ->
                                val ch = item?.parsedChainage
                                if (ch != null && chainagePlacemarks.size < MAX_RETAINED_CHAINAGE_PLACEMARKS) {
                                    chainagePlacemarks.add(
                                        ChainagePlacemark(
                                            id = "ch-mg-$totalPlacemarks-$idx",
                                            originalLabel = item.name.ifBlank { ch.format() },
                                            originalChainage = ch,
                                            point = extraPt,
                                            folderPath = folderStack.toList(),
                                            description = item.description,
                                            carriagewayClass = item.carriagewayClass,
                                            extendedData = item.extendedData
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (skipCalibrationFolderDepth > 0) {
                        skipCalibrationFolderDepth--
                    } else if (tag == "folder" && folderStack.isNotEmpty()) {
                        folderStack.removeLast()
                    } else if (tag == "document") {
                        inDocumentHeader = false
                    }
                }
            }
            event = parser.next()
        }

        if (isCancelled()) throw CancellationException("Import cancelled.")

        if (!sawKmlRootElement) {
            throw IllegalArgumentException("File '$fileName' does not contain valid KML alignment XML.")
        }

        onProgress?.invoke("Finalizing corridor summary...", 94)

        val geometries = ArrayList<ImportedGeometryItem>(
            retainedLineGeometries.size + retainedPolygonGeometries.size + retainedPointGeometries.size
        ).apply {
            addAll(retainedLineGeometries)
            addAll(retainedPolygonGeometries)
            addAll(retainedPointGeometries)
        }

        val sortedPlacemarks = deduplicatePlacemarks(chainagePlacemarks)
        val bounds = runningBounds.toGeoBounds()

        val longestCorridorGeom = retainedLineGeometries
            .filter { it.carriagewayClass != CarriagewayClass.SERVICE_ROAD && it.lengthMetres > 0.0 }
            .maxByOrNull { it.lengthMetres }
            ?: retainedPolygonGeometries
                .filter { it.carriagewayClass != CarriagewayClass.SERVICE_ROAD && it.lengthMetres > 0.0 }
                .maxByOrNull { it.lengthMetres }

        val markerPolylineLength = if (sortedPlacemarks.size >= 2) {
            polylineLengthMetres(sortedPlacemarks.map { it.point })
        } else 0.0
        val estimatedLength = maxOf(longestCorridorGeom?.lengthMetres ?: 0.0, markerPolylineLength)

        val existingStart: Chainage?
        val existingEnd: Chainage?
        if (sortedPlacemarks.size >= 2) {
            existingStart = sortedPlacemarks.first().originalChainage
            existingEnd = sortedPlacemarks.last().originalChainage
        } else if (sortedPlacemarks.size == 1) {
            val s = sortedPlacemarks.first().originalChainage
            existingStart = s
            existingEnd = Chainage(s.metres + estimatedLength.roundToLong())
        } else if (estimatedLength > 0.0) {
            existingStart = Chainage(0L)
            existingEnd = Chainage(estimatedLength.roundToLong())
            warnings.add("No explicit chainage placemarks detected; baseline chainage estimated from geometry length (0+000 to ${existingEnd.format()}).")
        } else {
            existingStart = null
            existingEnd = null
            warnings.add("No line geometry or chainage markers were detected in this file.")
        }

        val direction = determineDirection(
            polyline = longestCorridorGeom?.primaryPolyline.orEmpty(),
            placemarks = sortedPlacemarks
        )

        val cleanBase = fileName.substringBeforeLast(".")
            .replace(Regex("[^A-Za-z0-9_\\- ]"), "_")
            .trim()
            .ifBlank { "Highway_Alignment" }
        val resolvedDocName = documentName?.takeIf {
            it.isNotBlank() && !it.equals("doc", ignoreCase = true) && !it.equals("doc.kml", ignoreCase = true)
        } ?: cleanBase

        if (geometries.isEmpty()) {
            warnings.add("File parsed successfully, but contains no drawable geometries.")
        }
        if (alreadyCorrected) {
            warnings.add("This file already contains CTECS Global Chainage Correction metadata. Avoid applying duplicate offsets.")
        }
        val effectiveLargeMode = isLargeStreamedMode || skippedPolygonsForMemory > 0 || skippedLinesForMemory > 0
        if (skippedPolygonsForMemory > 0 || skippedLinesForMemory > 0) {
            warnings.add(
                "Large CAD file optimized safely ($totalLineStrings LineStrings, $totalPolygons Polygons scanned; primary road alignments & all ${sortedPlacemarks.size} chainage markers preserved)."
            )
        }

        onProgress?.invoke("Ready for conversion", 100)

        return ImportedAlignmentPackage(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            baseName = cleanBase,
            isKmz = isKmz,
            fileSizeBytes = fileSizeBytes,
            originalBytes = originalBytes,
            primaryKmlEntryName = primaryKmlEntryName,
            originalKmlXml = originalKmlXml,
            embeddedAssets = embeddedAssets,
            documentName = resolvedDocName,
            folderPaths = discoveredFolders.toList(),
            geometries = geometries,
            chainagePlacemarks = sortedPlacemarks,
            existingStartChainage = existingStart,
            existingEndChainage = existingEnd,
            estimatedLengthMetres = estimatedLength,
            hasExistingCentreline = hasExistingCentreline,
            hasLhsCarriageway = hasLhs,
            hasRhsCarriageway = hasRhs,
            hasPolygons = hasPolygons,
            hasMultiGeometry = hasMultiGeometry,
            coordinateSystem = detectedCrs,
            alignmentDirection = direction,
            bounds = bounds,
            alreadyGlobalCorrected = alreadyCorrected,
            previousCorrectionNote = previousCorrectionNote,
            parseWarnings = warnings,
            sourceFilePath = sourceFilePath,
            uncompressedKmlBytes = max(expectedUncompressedBytes, bytesReadProvider()),
            totalPolygonCount = totalPolygons,
            totalLineStringCount = totalLineStrings,
            totalPlacemarkCount = totalPlacemarks,
            isLargeFileStreamedMode = effectiveLargeMode
        )
    }

    private fun findWeakestRetainedLineIndex(list: List<ImportedGeometryItem>): Int {
        if (list.isEmpty()) return -1
        var weakestIdx = 0
        var weakestPriority = isPriorityClass(list[0].carriagewayClass)
        var weakestLen = list[0].lengthMetres
        for (i in 1 until list.size) {
            val g = list[i]
            val p = isPriorityClass(g.carriagewayClass)
            if ((!p && weakestPriority) || (p == weakestPriority && g.lengthMetres < weakestLen)) {
                weakestIdx = i
                weakestPriority = p
                weakestLen = g.lengthMetres
            }
        }
        return weakestIdx
    }

    private fun isPriorityClass(cls: CarriagewayClass): Boolean {
        return cls == CarriagewayClass.CENTRELINE ||
            cls == CarriagewayClass.LHS ||
            cls == CarriagewayClass.RHS ||
            cls == CarriagewayClass.MAIN
    }

    private data class ParsedPlacemarkHolder(
        val item: ImportedGeometryItem?,
        val extraPoints: List<GeoPoint>,
        val hadMultiGeometry: Boolean,
        val hadPolygon: Boolean,
        val lineStringCount: Int,
        val polygonCount: Int,
        val skippedPolygonOnly: Boolean = false
    )

    private fun parsePlacemarkStreaming(
        parser: XmlPullParser,
        folderPath: List<String>,
        index: Int,
        runningBounds: RunningBounds,
        skipDetailedPolygonRetention: Boolean,
        compactVertices: Boolean
    ): ParsedPlacemarkHolder {
        var name = ""
        var description = ""
        val extendedData = LinkedHashMap<String, String>()
        val points = mutableListOf<GeoPoint>()
        val linePaths = mutableListOf<List<GeoPoint>>()
        val polygonRings = mutableListOf<List<GeoPoint>>()
        var hadMultiGeometry = false
        var hadPolygon = false
        var polygonCount = 0
        var lineStringCount = 0
        var skippedAnyPolygon = false

        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    when (tag) {
                        "name" -> {
                            val text = safeNextText(parser)
                            if (name.isBlank()) name = text
                            depth--
                        }
                        "description" -> {
                            val text = safeNextText(parser)
                            if (description.isBlank()) description = text
                            depth--
                        }
                        "extendeddata" -> {
                            extendedData.putAll(parseExtendedDataMap(parser))
                            depth--
                        }
                        "multigeometry" -> {
                            hadMultiGeometry = true
                        }
                        "polygon" -> {
                            hadPolygon = true
                            polygonCount++
                            if (skipDetailedPolygonRetention) {
                                scanPolygonBoundsOnly(parser, runningBounds)
                                skippedAnyPolygon = true
                            } else {
                                val rings = parsePolygonTag(parser, runningBounds, compactVertices)
                                polygonRings.addAll(rings)
                            }
                            depth--
                        }
                        "point" -> {
                            val pt = parsePointTag(parser)
                            if (pt != null) {
                                runningBounds.includePoint(pt)
                                points.add(pt)
                            }
                            depth--
                        }
                        "linestring" -> {
                            lineStringCount++
                            val coords = parseCoordinatesContainer(parser, runningBounds)
                            if (coords.size >= 2) {
                                val deduped = dedupPoints(coords)
                                linePaths.add(
                                    if (compactVertices) decimateLine(deduped, MAX_VERTICES_PER_RETAINED_LINE) else deduped
                                )
                            }
                            depth--
                        }
                        "linearring" -> {
                            hadPolygon = true
                            polygonCount++
                            if (skipDetailedPolygonRetention) {
                                scanCoordinatesContainerBoundsOnly(parser, runningBounds)
                                skippedAnyPolygon = true
                            } else {
                                val coords = parseCoordinatesContainer(parser, runningBounds)
                                if (coords.size >= 3) {
                                    val deduped = dedupPoints(coords)
                                    polygonRings.add(
                                        if (compactVertices) decimateLine(deduped, 600) else deduped
                                    )
                                }
                            }
                            depth--
                        }
                        "track" -> {
                            lineStringCount++
                            val coords = parseGxTrack(parser)
                            if (coords.size >= 2) {
                                coords.forEach { runningBounds.includePoint(it) }
                                val deduped = dedupPoints(coords)
                                linePaths.add(
                                    if (compactVertices) decimateLine(deduped, MAX_VERTICES_PER_RETAINED_LINE) else deduped
                                )
                            }
                            depth--
                        }
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }

        if (points.isEmpty() && linePaths.isEmpty() && polygonRings.isEmpty()) {
            return ParsedPlacemarkHolder(
                item = null,
                extraPoints = emptyList(),
                hadMultiGeometry = hadMultiGeometry,
                hadPolygon = hadPolygon,
                lineStringCount = lineStringCount,
                polygonCount = polygonCount,
                skippedPolygonOnly = skippedAnyPolygon
            )
        }

        val geomType = when {
            hadMultiGeometry && polygonCount > 1 -> GlobalGeometryType.MULTI_POLYGON
            hadMultiGeometry -> GlobalGeometryType.MULTI_GEOMETRY
            polygonRings.isNotEmpty() -> GlobalGeometryType.POLYGON
            linePaths.isNotEmpty() -> GlobalGeometryType.LINE_STRING
            else -> GlobalGeometryType.POINT
        }

        val parsedChainage = Chainage.parse(name)
            ?: extractChainageFromExtendedData(extendedData)
            ?: Chainage.parseFromDescription(description)

        val carriagewayClass = classifyCarriageway(
            name = name,
            folderPath = folderPath,
            description = description,
            geomType = geomType
        )

        val lengthMetres = when {
            linePaths.isNotEmpty() -> linePaths.sumOf { polylineLengthMetres(it) }
            polygonRings.isNotEmpty() -> polygonRings.maxOfOrNull { polylineLengthMetres(it) / 2.0 } ?: 0.0
            else -> 0.0
        }

        val item = ImportedGeometryItem(
            id = "geom-$index",
            name = name.ifBlank { folderPath.lastOrNull() ?: "Geometry #$index" },
            description = description,
            folderPath = folderPath,
            geometryType = geomType,
            carriagewayClass = carriagewayClass,
            point = points.firstOrNull(),
            linePaths = linePaths,
            polygonRings = polygonRings,
            lengthMetres = lengthMetres,
            parsedChainage = parsedChainage,
            extendedData = extendedData
        )

        val extraPoints = if (points.size > 1) points.drop(1) else emptyList()
        return ParsedPlacemarkHolder(
            item = item,
            extraPoints = extraPoints,
            hadMultiGeometry = hadMultiGeometry,
            hadPolygon = hadPolygon,
            lineStringCount = lineStringCount,
            polygonCount = polygonCount
        )
    }

    private fun decimateLine(points: List<GeoPoint>, maxPoints: Int): List<GeoPoint> {
        if (points.size <= maxPoints || maxPoints < 4) return points
        val out = ArrayList<GeoPoint>(maxPoints)
        val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints - 1) {
            out.add(points[(i * step).toInt()])
        }
        out.add(points.last())
        return out
    }

    private fun scanPolygonBoundsOnly(parser: XmlPullParser, runningBounds: RunningBounds) {
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "coordinates") {
                        val raw = safeNextText(parser)
                        scanCoordinatesIntoBounds(raw, runningBounds)
                        depth--
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
    }

    private fun scanCoordinatesContainerBoundsOnly(parser: XmlPullParser, runningBounds: RunningBounds) {
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "coordinates") {
                        val raw = safeNextText(parser)
                        scanCoordinatesIntoBounds(raw, runningBounds)
                        depth--
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
    }

    private fun parsePolygonTag(
        parser: XmlPullParser,
        runningBounds: RunningBounds,
        compactVertices: Boolean
    ): List<List<GeoPoint>> {
        val outerRings = mutableListOf<List<GeoPoint>>()
        var inOuterBoundary = true
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    when (tag) {
                        "outerboundaryis" -> inOuterBoundary = true
                        "innerboundaryis" -> inOuterBoundary = false
                        "coordinates" -> {
                            val raw = safeNextText(parser)
                            if (inOuterBoundary) {
                                val pts = parseCoordinatesText(raw)
                                pts.forEach { runningBounds.includePoint(it) }
                                if (pts.size >= 3) {
                                    val deduped = dedupPoints(pts)
                                    outerRings.add(if (compactVertices) decimateLine(deduped, 600) else deduped)
                                }
                            } else {
                                scanCoordinatesIntoBounds(raw, runningBounds)
                            }
                            depth--
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "innerboundaryis") inOuterBoundary = true
                    depth--
                }
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return outerRings
    }

    private fun parsePointTag(parser: XmlPullParser): GeoPoint? {
        var result: GeoPoint? = null
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "coordinates") {
                        val raw = safeNextText(parser)
                        result = parseCoordinatesText(raw).firstOrNull()
                        depth--
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return result
    }

    private fun parseCoordinatesContainer(
        parser: XmlPullParser,
        runningBounds: RunningBounds
    ): List<GeoPoint> {
        val result = mutableListOf<GeoPoint>()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "coordinates") {
                        val raw = safeNextText(parser)
                        val pts = parseCoordinatesText(raw)
                        pts.forEach { runningBounds.includePoint(it) }
                        result.addAll(pts)
                        depth--
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return result
    }

    private fun parseGxTrack(parser: XmlPullParser): List<GeoPoint> {
        val result = mutableListOf<GeoPoint>()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "coord") {
                        val parts = safeNextText(parser).split(Regex("\\s+")).filter { it.isNotBlank() }
                        if (parts.size >= 2) {
                            val lon = parts[0].toDoubleOrNull()
                            val lat = parts[1].toDoubleOrNull()
                            val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                                result.add(GeoPoint(lat, lon, alt))
                            }
                        }
                        depth--
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return result
    }

    private fun parseExtendedDataMap(parser: XmlPullParser): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        var currentKey: String? = null
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    when (tag) {
                        "data" -> {
                            currentKey = parser.getAttributeValue(null, "name")?.trim()
                        }
                        "simpledata" -> {
                            val key = parser.getAttributeValue(null, "name")?.trim()
                            val value = safeNextText(parser)
                            if (!key.isNullOrBlank()) map[key] = value
                            depth--
                        }
                        "value" -> {
                            val value = safeNextText(parser)
                            val key = currentKey
                            if (!key.isNullOrBlank()) map[key] = value
                            depth--
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase(Locale.ROOT)?.substringAfterLast(':') ?: ""
                    if (tag == "data") currentKey = null
                    depth--
                }
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return map
    }

    private fun extractChainageFromExtendedData(data: Map<String, String>): Chainage? {
        val preferredKeys = listOf("corrected_chainage", "chainage", "ch", "station", "km", "sta")
        for (pk in preferredKeys) {
            val match = data.entries.firstOrNull { it.key.equals(pk, ignoreCase = true) }
            if (match != null) {
                val parsed = Chainage.parse(match.value)
                if (parsed != null) return parsed
            }
        }
        for ((k, v) in data) {
            val kl = k.lowercase(Locale.ROOT)
            if ((kl.contains("chainage") || kl.contains("station") || kl == "ch" || kl == "km") &&
                !kl.contains("original")
            ) {
                val parsed = Chainage.parse(v)
                if (parsed != null) return parsed
            }
        }
        return null
    }

    internal fun classifyCarriageway(
        name: String,
        folderPath: List<String>,
        description: String,
        geomType: GlobalGeometryType
    ): CarriagewayClass {
        val combined = (listOf(name) + folderPath + listOf(description))
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        return when {
            combined.contains("service") || combined.contains("slip") || combined.contains("ramp") ||
                combined.contains("toll") || combined.contains("approach") || combined.contains("frontage") ->
                CarriagewayClass.SERVICE_ROAD

            combined.contains("centreline") || combined.contains("centerline") ||
                CENTRELINE_REGEX.containsMatchIn(combined) ->
                CarriagewayClass.CENTRELINE

            LHS_REGEX.containsMatchIn(combined) ->
                CarriagewayClass.LHS

            RHS_REGEX.containsMatchIn(combined) ->
                CarriagewayClass.RHS

            combined.contains("boundary") || combined.contains("row") || combined.contains("edge") ||
                combined.contains("shoulder") || combined.contains("corridor") || geomType == GlobalGeometryType.POLYGON ||
                geomType == GlobalGeometryType.MULTI_POLYGON ->
                CarriagewayClass.BOUNDARY

            combined.contains("main") || combined.contains("mcw") || combined.contains("alignment") ||
                combined.contains("highway") || combined.contains("expressway") ->
                CarriagewayClass.MAIN

            else -> CarriagewayClass.OTHER
        }
    }

    private val CENTRELINE_REGEX = Regex("""\b(cl|c/l|center\s*line|centre\s*line|median\s*cl)\b""")
    private val LHS_REGEX = Regex("""\b(lhs|left\s*carriageway|left\s*edge|left\s*boundary|left\s*side|mcw\s*lhs)\b""")
    private val RHS_REGEX = Regex("""\b(rhs|right\s*carriageway|right\s*edge|right\s*boundary|right\s*side|mcw\s*rhs)\b""")

    /**
     * Zero-regex fast KML `<coordinates>` parser that handles optional spaces around commas,
     * arbitrary whitespace separators, and optional altitude while minimizing allocations.
     */
    internal fun parseCoordinatesText(raw: String): List<GeoPoint> {
        val len = raw.length
        if (len == 0) return emptyList()
        val result = ArrayList<GeoPoint>(max(4, len / 28))
        var i = 0
        while (i < len) {
            while (i < len && raw[i] <= ' ') i++
            if (i >= len) break

            // Read lon up to ',' or whitespace
            val lonStart = i
            while (i < len && raw[i] != ',' && raw[i] > ' ') i++
            val lonEnd = i
            // Skip optional spaces before comma
            while (i < len && raw[i] <= ' ') i++
            if (i >= len || raw[i] != ',') {
                // Skip malformed token
                continue
            }
            i++ // consume ','
            while (i < len && raw[i] <= ' ') i++

            // Read lat up to ',' or whitespace
            val latStart = i
            while (i < len && raw[i] != ',' && raw[i] > ' ') i++
            val latEnd = i

            var alt = 0.0
            val savedPos = i
            while (i < len && raw[i] <= ' ') i++
            if (i < len && raw[i] == ',') {
                i++ // consume second ','
                while (i < len && raw[i] <= ' ') i++
                val altStart = i
                while (i < len && raw[i] != ',' && raw[i] > ' ') i++
                if (i > altStart) {
                    alt = raw.substring(altStart, i).toDoubleOrNull() ?: 0.0
                }
            } else {
                i = savedPos
            }

            if (lonEnd > lonStart && latEnd > latStart) {
                val lon = raw.substring(lonStart, lonEnd).toDoubleOrNull()
                val lat = raw.substring(latStart, latEnd).toDoubleOrNull()
                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    result.add(GeoPoint(lat, lon, alt))
                }
            }
        }
        return result
    }

    /**
     * Allocation-minimal coordinate scanner used for skipped CAD polygons beyond retention cap,
     * keeping exact bounding-box accuracy without creating GeoPoint/List objects.
     */
    private fun scanCoordinatesIntoBounds(raw: String, bounds: RunningBounds) {
        val len = raw.length
        var i = 0
        while (i < len) {
            while (i < len && raw[i] <= ' ') i++
            if (i >= len) break
            val lonStart = i
            while (i < len && raw[i] != ',' && raw[i] > ' ') i++
            val lonEnd = i
            while (i < len && raw[i] <= ' ') i++
            if (i >= len || raw[i] != ',') continue
            i++
            while (i < len && raw[i] <= ' ') i++
            val latStart = i
            while (i < len && raw[i] != ',' && raw[i] > ' ') i++
            val latEnd = i
            val savedPos = i
            while (i < len && raw[i] <= ' ') i++
            if (i < len && raw[i] == ',') {
                i++
                while (i < len && raw[i] <= ' ') i++
                while (i < len && raw[i] != ',' && raw[i] > ' ') i++
            } else {
                i = savedPos
            }
            if (lonEnd > lonStart && latEnd > latStart) {
                val lon = raw.substring(lonStart, lonEnd).toDoubleOrNull()
                val lat = raw.substring(latStart, latEnd).toDoubleOrNull()
                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    bounds.include(lat, lon)
                }
            }
        }
    }

    internal fun polylineLengthMetres(points: List<GeoPoint>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until points.size - 1) {
            total += GeoUtils.distanceMetres(points[i], points[i + 1])
        }
        return total
    }

    internal fun dedupPoints(points: List<GeoPoint>): List<GeoPoint> {
        if (points.size <= 1) return points
        val out = ArrayList<GeoPoint>(points.size)
        out.add(points[0])
        for (i in 1 until points.size) {
            val prev = out.last()
            val curr = points[i]
            if (abs(prev.latitude - curr.latitude) > 1e-8 || abs(prev.longitude - curr.longitude) > 1e-8) {
                out.add(curr)
            }
        }
        return out
    }

    private fun deduplicatePlacemarks(placemarks: List<ChainagePlacemark>): List<ChainagePlacemark> {
        if (placemarks.size <= 1) return placemarks
        val sorted = placemarks.sortedBy { it.originalChainage.metres }
        val out = ArrayList<ChainagePlacemark>(sorted.size)
        out.add(sorted[0])
        for (i in 1 until sorted.size) {
            val prev = out.last()
            val curr = sorted[i]
            val sameCh = prev.originalChainage.metres == curr.originalChainage.metres
            val samePt = abs(prev.point.latitude - curr.point.latitude) < 1e-6 &&
                abs(prev.point.longitude - curr.point.longitude) < 1e-6
            if (!(sameCh && samePt)) out.add(curr)
        }
        return out
    }

    private fun determineDirection(
        polyline: List<GeoPoint>,
        placemarks: List<ChainagePlacemark>
    ): AlignmentDirection {
        if (polyline.size < 2 || placemarks.size < 2) {
            return if (placemarks.size >= 2) AlignmentDirection.INCREASING else AlignmentDirection.UNKNOWN
        }
        val startPt = polyline.first()
        val endPt = polyline.last()
        val nearStart = placemarks.minByOrNull { GeoUtils.distanceMetres(it.point, startPt) }
        val nearEnd = placemarks.minByOrNull { GeoUtils.distanceMetres(it.point, endPt) }
        return if (nearStart != null && nearEnd != null && nearStart.id != nearEnd.id) {
            if (nearEnd.originalChainage.metres >= nearStart.originalChainage.metres) {
                AlignmentDirection.INCREASING
            } else {
                AlignmentDirection.DECREASING
            }
        } else {
            AlignmentDirection.INCREASING
        }
    }

    private fun selectPrimaryKmlEntry(names: List<String>): String {
        val exactRoot = names.firstOrNull { it.equals("doc.kml", ignoreCase = true) }
        if (exactRoot != null) return exactRoot
        return names.minByOrNull { it.count { c -> c == '/' } } ?: names.first()
    }

    private fun isZipSignature(bytes: ByteArray): Boolean {
        return bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    }

    private fun decodeXmlText(bytes: ByteArray): String {
        return bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun safeNextText(parser: XmlPullParser): String {
        return try {
            parser.nextText().trim()
        } catch (_: Exception) {
            ""
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        @Volatile
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b != -1) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }
    }

    /**
     * Constant-memory streaming XML reader that:
     * 1. Strips leading UTF-8 BOM & whitespace before the opening `<` tag.
     * 2. Escapes stray unescaped `&` characters common in CAD-exported KML files into `&amp;`
     *    on the fly, avoiding loading 50+ MB XML strings into JVM heap.
     */
    private class AmpersandSanitizingReader(source: Reader) : Reader() {
        private val pushback = PushbackReader(source, 32)
        private val pending = ArrayDeque<Char>(16)
        private var started = false
        private var eof = false

        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (eof && pending.isEmpty()) return -1

            var count = 0
            while (count < len) {
                if (pending.isNotEmpty()) {
                    cbuf[off + count] = pending.removeFirst()
                    count++
                    continue
                }
                val chInt = readNextCharSkippingLeadingNoise()
                if (chInt == -1) {
                    eof = true
                    break
                }
                val ch = chInt.toChar()
                if (ch == '&') {
                    handleAmpersand()
                    cbuf[off + count] = pending.removeFirst()
                    count++
                } else {
                    cbuf[off + count] = ch
                    count++
                }
            }
            return if (count == 0 && eof) -1 else count
        }

        private fun readNextCharSkippingLeadingNoise(): Int {
            if (started) return pushback.read()
            while (true) {
                val c = pushback.read()
                if (c == -1) return -1
                val ch = c.toChar()
                if (ch == '\uFEFF' || ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                    continue
                }
                started = true
                return c
            }
        }

        private fun handleAmpersand() {
            val lookahead = CharArray(12)
            var readCount = 0
            var foundSemi = false
            while (readCount < lookahead.size) {
                val c = pushback.read()
                if (c == -1) break
                val ch = c.toChar()
                lookahead[readCount++] = ch
                if (ch == ';') {
                    foundSemi = true
                    break
                }
                if (ch == '&' || ch == '<' || ch == '>' || ch <= ' ') {
                    break
                }
            }

            val isValidEntity = foundSemi && isValidXmlEntity(lookahead, readCount)
            if (isValidEntity) {
                pending.addLast('&')
                for (i in 0 until readCount) pending.addLast(lookahead[i])
            } else {
                // Push lookahead back so subsequent '&' or '<' are processed properly
                for (i in readCount - 1 downTo 0) {
                    pushback.unread(lookahead[i].code)
                }
                pending.addLast('&')
                pending.addLast('a')
                pending.addLast('m')
                pending.addLast('p')
                pending.addLast(';')
            }
        }

        private fun isValidXmlEntity(buf: CharArray, len: Int): Boolean {
            if (len < 3 || buf[len - 1] != ';') return false
            val bodyLen = len - 1
            val s = String(buf, 0, bodyLen)
            return when {
                s == "amp" || s == "lt" || s == "gt" || s == "quot" || s == "apos" -> true
                s.startsWith("#x") || s.startsWith("#X") ->
                    s.length > 2 && s.substring(2).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
                s.startsWith("#") ->
                    s.length > 1 && s.substring(1).all { it in '0'..'9' }
                else -> false
            }
        }

        override fun close() {
            pushback.close()
        }
    }
}
