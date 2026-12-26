package com.example.survey.export

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.RouteEntity
import com.example.data.RouteRepository
import com.example.model.Chainage
import com.example.parser.KmzParser
import com.example.survey.engine.SurveyGeometryEngine
import com.example.survey.model.SurveyCalibrationPoint
import com.example.survey.model.SurveyMarker
import com.example.survey.model.SurveyPoint
import com.example.survey.model.SurveySession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object KmzSurveyExporter {

    private fun formatCoord(lon: Double, lat: Double, alt: Double): String =
        String.format(Locale.US, "%.7f,%.7f,%.2f", lon, lat, alt)

    /**
     * Builds standard, engineering-grade KML XML representation for the complete survey session.
     *
     * Guarantees:
     * - ONE Highway = ONE Centreline = ONE continuous LineString (`Highway Centreline Alignment`).
     * - Exact same geometry pipeline used for map display, 200 m labels, and KMZ export.
     * - Zero consecutive duplicate vertices, zero artificial loops/cusps.
     * - Distinct Lane Alignment ONLY when a real non-zero centreline offset is active (never raw GPS clones).
     * - Original GPS Track retained separately for auditability.
     * - Calibration Points include real <Point><coordinates> and drift consistency diagnostics.
     */
    fun buildKmlString(
        session: SurveySession,
        points: List<SurveyPoint>,
        markers: List<SurveyMarker>,
        calibrations: List<SurveyCalibrationPoint>,
        overrideMasterCentreline: List<com.example.model.GeoPoint>? = null
    ): String {
        val buildResult = SurveyGeometryEngine.buildCentrelinePipelineResult(
            points = points,
            offsetDistanceM = session.centrelineOffsetMetres,
            offsetSide = session.offsetSide
        )
        val qualityReport = SurveyGeometryEngine.validateSurveyQuality(
            session = session,
            rawPoints = points,
            centrelineResult = buildResult,
            calibrations = calibrations
        )
        val centrelinePts = overrideMasterCentreline?.takeIf { it.size >= 2 } ?: buildResult.centrelinePoints
        val effectiveMasterLengthM = SurveyGeometryEngine.calculatePolylineLengthMetres(centrelinePts)
        val cleanedLanePts = buildResult.cleanedLanePoints
        val jointMeta = com.example.survey.model.DynamicJointMetadata.fromJsonString(session.jointMetadataJson)

        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append("\n")
        sb.append("""<kml xmlns="http://www.opengis.net/kml/2.2">""").append("\n")
        sb.append("<Document>\n")

        val docName = session.name.ifBlank { "Highway Survey" }
        sb.append("  <name>${escapeXml(docName)}</name>\n")
        sb.append("  <description>${escapeXml("CTECS Highway Survey - ${session.highwayName} ${session.stretchName}")}</description>\n")

        // Styles
        sb.append("""
  <Style id="centrelineStyle">
    <LineStyle>
      <color>ff00d7ff</color>
      <width>4</width>
    </LineStyle>
  </Style>
  <Style id="laneStyle">
    <LineStyle>
      <color>fff8bd38</color>
      <width>3</width>
    </LineStyle>
  </Style>
  <Style id="gpsTrackStyle">
    <LineStyle>
      <color>ff5ec522</color>
      <width>2.5</width>
    </LineStyle>
  </Style>
  <Style id="kmStoneStyle">
    <IconStyle>
      <scale>1.2</scale>
      <Icon>
        <href>http://maps.google.com/mapfiles/kml/paddle/red-circle.png</href>
      </Icon>
    </IconStyle>
  </Style>
  <Style id="calibrationStyle">
    <IconStyle>
      <scale>1.0</scale>
      <Icon>
        <href>http://maps.google.com/mapfiles/kml/paddle/blu-diamond.png</href>
      </Icon>
    </IconStyle>
  </Style>
""").append("\n")

        // 1. Survey Information Folder (with exact engineering QC metrics)
        sb.append("  <Folder>\n")
        sb.append("    <name>Survey Information</name>\n")
        sb.append("    <description>\n")
        sb.append("      Project: ${escapeXml(session.lockedProjectName.ifBlank { session.projectName })}\n")
        if (session.lockedProjectId.isNotBlank()) {
            sb.append("      Project ID: ${escapeXml(session.lockedProjectId)}\n")
        }
        if (session.lockedKmzFileName.isNotBlank()) {
            sb.append("      Source KMZ/KML: ${escapeXml(session.lockedKmzFileName)}\n")
        }
        val origRef = session.originalChainageRefMetres.takeIf { it != 0L } ?: session.startChainageMetres
        sb.append("      Original Chainage Reference: ${Chainage(origRef).format()}\n")
        sb.append("      Survey Mode Calibration: DISABLED (Original Reference Applied)\n")
        sb.append("      Highway: ${escapeXml(session.highwayName)}\n")
        sb.append("      Road Number: ${escapeXml(session.roadNumber)}\n")
        sb.append("      Stretch: ${escapeXml(session.stretchName)}\n")
        sb.append("      Survey Date: ${escapeXml(session.surveyDate)}\n")
        sb.append("      Road Side: ${escapeXml(session.roadSide.label)}\n")
        sb.append("      Lane: ${escapeXml(session.displayLaneName)}\n")
        sb.append("      Direction: ${escapeXml(session.direction.label)}\n")
        sb.append("      Centreline Offset: ${session.centrelineOffsetMetres}m (${session.offsetSide.label})\n")
        sb.append("      Start Chainage: ${session.displayStartChainage}\n")
        sb.append("      End Chainage: ${session.displayCurrentChainage}\n")
        if (session.hasPlannedEndChainage) {
            sb.append("      Planned End Chainage: ${session.displayPlannedEndChainage}\n")
        }
        sb.append("      Confirmation Interval: ${session.confirmationIntervalMetres?.let { "Every ${it / 1000} KM" } ?: "Off"}\n")
        sb.append("      Distance Travelled (Tracked): ${String.format(Locale.US, "%.1f m", session.totalDistanceTravelledMetres)}\n")
        sb.append("      Calculated Centreline Length: ${String.format(Locale.US, "%.1f m", effectiveMasterLengthM)}\n")
        sb.append("      Raw GPS Track Length: ${String.format(Locale.US, "%.1f m", buildResult.rawTrackLengthMetres)}\n")
        sb.append("      Distance Delta (CL vs Tracked): ${String.format(Locale.US, "%.1f m", qualityReport.distanceMismatchMetres)}\n")
        sb.append("      Total Survey Points (Raw): ${points.size}\n")
        sb.append("      Centreline Vertices (Cleaned Single Line): ${centrelinePts.size}\n")
        sb.append("      Removed Duplicates / Oscillations / Loops: ${buildResult.removedDuplicatesCount} / ${buildResult.removedOscillationsCount} / ${buildResult.removedLoopsCount}\n")
        sb.append("      Total KM Stones: ${markers.size}\n")
        sb.append("      Dynamic Joint Status: ${escapeXml(session.jointStatus)} (${escapeXml(session.jointConnectionMode)})\n")
        if (session.parentSurveyId.isNotBlank()) {
            sb.append("      Connected Parent Survey ID: ${escapeXml(session.parentSurveyId)}\n")
        }
        if (jointMeta != null) {
            sb.append("      Joint Overlap Reconciled Points: ${jointMeta.overlapPointCount}\n")
            sb.append("      Joint Reconciliation Notes: ${escapeXml(jointMeta.reconciliationNotes)}\n")
        }
        sb.append("      Calibration Status: ${if (qualityReport.calibrationAnalysis.isConsistent) "CONSISTENT" else "DRIFT DISCREPANCY - REVIEW REQUIRED"}\n")
        if (buildResult.disconnectedGapCount > 0) {
            sb.append("      Disconnected Data Gaps Flagged: ${buildResult.disconnectedGapCount}\n")
        }
        if (qualityReport.issues.isNotEmpty()) {
            sb.append("      Quality Flags:\n")
            qualityReport.issues.forEach { issue ->
                sb.append("        - [${issue.severity}] ${escapeXml(issue.message)}\n")
            }
        }
        sb.append("    </description>\n")
        sb.append("  </Folder>\n")

        // 2. Highway Centreline — EXACTLY ONE continuous LineString Placemark
        if (centrelinePts.isNotEmpty()) {
            sb.append("  <Folder>\n")
            sb.append("    <name>Highway Centreline</name>\n")
            sb.append("    <Placemark>\n")
            sb.append("      <name>Highway Centreline Alignment</name>\n")
            sb.append("      <description>${escapeXml("Single continuous highway centreline | Length: ${String.format(Locale.US, "%.1f m", effectiveMasterLengthM)} | Vertices: ${centrelinePts.size} | Offset Applied: ${session.centrelineOffsetMetres}m (${session.offsetSide.label})")}</description>\n")
            sb.append("      <styleUrl>#centrelineStyle</styleUrl>\n")
            sb.append("      <LineString>\n")
            sb.append("        <tessellate>1</tessellate>\n")
            sb.append("        <coordinates>\n")
            centrelinePts.forEach { pt ->
                sb.append("          ${formatCoord(pt.longitude, pt.latitude, pt.altitude)}\n")
            }
            sb.append("        </coordinates>\n")
            sb.append("      </LineString>\n")
            sb.append("    </Placemark>\n")
            sb.append("  </Folder>\n")

            // 2b. Centreline Chainage Labels Every 200 Metres (derived from exact same master centreline, ZERO calibration drift)
            val labels200m = SurveyGeometryEngine.generate200mChainageLabels(
                centrelinePts = centrelinePts,
                startChainageMetres = origRef,
                direction = session.direction,
                calibrations = emptyList()
            )
            if (labels200m.isNotEmpty()) {
                sb.append("  <Folder>\n")
                sb.append("    <name>Centreline Chainage (200m)</name>\n")
                labels200m.forEach { lbl ->
                    sb.append("    <Placemark>\n")
                    sb.append("      <name>${escapeXml(lbl.displayChainage)}</name>\n")
                    sb.append("      <description>${escapeXml("Chainage: ${lbl.displayChainage} (Bearing: ${String.format(Locale.US, "%.1f°", lbl.bearingDeg)})")}</description>\n")
                    sb.append("      <Point>\n")
                    sb.append("        <coordinates>${formatCoord(lbl.position.longitude, lbl.position.latitude, lbl.position.altitude)}</coordinates>\n")
                    sb.append("      </Point>\n")
                    sb.append("    </Placemark>\n")
                }
                sb.append("  </Folder>\n")
            }
        }

        // 3. Optional Lane Alignment — ONLY emitted when distinct from centreline (non-zero offset)
        // Uses cleaned non-duplicate lane track, NEVER cloning raw noisy GPS track coordinates.
        if (buildResult.hasOffsetLaneDistinctFromRaw && cleanedLanePts.size >= 2) {
            sb.append("  <Folder>\n")
            sb.append("    <name>Lane Alignment</name>\n")
            sb.append("    <Placemark>\n")
            sb.append("      <name>${escapeXml(session.displayLaneName)} Alignment</name>\n")
            sb.append("      <description>${escapeXml("Cleaned surveyed lane path | Offset: ${session.centrelineOffsetMetres}m ${session.offsetSide.label} from Highway Centreline | Vertices: ${cleanedLanePts.size}")}</description>\n")
            sb.append("      <styleUrl>#laneStyle</styleUrl>\n")
            sb.append("      <LineString>\n")
            sb.append("        <tessellate>1</tessellate>\n")
            sb.append("        <coordinates>\n")
            cleanedLanePts.forEach { p ->
                sb.append("          ${formatCoord(p.longitude, p.latitude, p.altitude)}\n")
            }
            sb.append("        </coordinates>\n")
            sb.append("      </LineString>\n")
            sb.append("    </Placemark>\n")
            sb.append("  </Folder>\n")
        }

        // 4. Original GPS Track (raw observations kept strictly separate from centreline & lane alignment)
        if (points.isNotEmpty()) {
            sb.append("  <Folder>\n")
            sb.append("    <name>Original GPS Track</name>\n")
            val segments = points.groupBy { it.segmentIndex }.toSortedMap()
            segments.forEach { (segIdx, segPoints) ->
                if (segPoints.isNotEmpty()) {
                    sb.append("    <Placemark>\n")
                    sb.append("      <name>GPS Track Segment ${segIdx + 1}</name>\n")
                    sb.append("      <styleUrl>#gpsTrackStyle</styleUrl>\n")
                    sb.append("      <LineString>\n")
                    sb.append("        <tessellate>1</tessellate>\n")
                    sb.append("        <coordinates>\n")
                    segPoints.forEach { p ->
                        sb.append("          ${formatCoord(p.longitude, p.latitude, p.altitude)}\n")
                    }
                    sb.append("        </coordinates>\n")
                    sb.append("      </LineString>\n")
                    sb.append("    </Placemark>\n")
                }
            }
            sb.append("  </Folder>\n")
        }

        // 5. KM Stone Markers
        if (markers.isNotEmpty()) {
            sb.append("  <Folder>\n")
            sb.append("    <name>KM Stone Markers</name>\n")
            markers.forEach { m ->
                sb.append("    <Placemark>\n")
                sb.append("      <name>${escapeXml(m.displayChainage)}</name>\n")
                sb.append("      <description>${escapeXml("${m.markerType.label} | Chainage: ${m.displayChainage} | Lane: ${m.lane} | Accuracy: ±${m.accuracy.toInt()}m ${if (m.notes.isNotBlank()) " | " + m.notes else ""}")}</description>\n")
                sb.append("      <styleUrl>#kmStoneStyle</styleUrl>\n")
                sb.append("      <Point>\n")
                sb.append("        <coordinates>${formatCoord(m.longitude, m.latitude, m.altitude)}</coordinates>\n")
                sb.append("      </Point>\n")
                sb.append("    </Placemark>\n")
            }
            sb.append("  </Folder>\n")
        }

        // 6. Calibration Points (with real geographic Point coordinates & consistency status)
        if (calibrations.isNotEmpty()) {
            val consistencyLabel = if (qualityReport.calibrationAnalysis.isConsistent) "CONSISTENT" else "INCONSISTENT DRIFT - REVIEW"
            sb.append("  <Folder>\n")
            sb.append("    <name>Calibration Points</name>\n")
            calibrations.forEachIndexed { idx, c ->
                val knownLabel = Chainage(c.knownChainageMetres).format()
                val origLabel = Chainage(c.originalChainageMetres).format()
                val name = c.checkpointName.ifBlank { "Calibration #${idx + 1} ($knownLabel)" }
                sb.append("    <Placemark>\n")
                sb.append("      <name>${escapeXml(name)}</name>\n")
                sb.append("      <description>${escapeXml("Original: $origLabel | Known: $knownLabel | Drift: ${String.format(Locale.US, "%+.1f m", c.driftMetres)} | Measured Dist: ${String.format(Locale.US, "%.1f m", c.measuredDistanceMetres)} | Status: $consistencyLabel")}</description>\n")
                sb.append("      <styleUrl>#calibrationStyle</styleUrl>\n")
                if (c.latitude != 0.0 || c.longitude != 0.0) {
                    sb.append("      <Point>\n")
                    sb.append("        <coordinates>${formatCoord(c.longitude, c.latitude, 0.0)}</coordinates>\n")
                    sb.append("      </Point>\n")
                }
                sb.append("    </Placemark>\n")
            }
            sb.append("  </Folder>\n")
        }

        sb.append("</Document>\n")
        sb.append("</kml>\n")
        return sb.toString()
    }

    /**
     * Generates a KMZ (ZIP containing doc.kml) file in app storage.
     */
    suspend fun exportKmzFile(
        context: Context,
        session: SurveySession,
        points: List<SurveyPoint>,
        markers: List<SurveyMarker>,
        calibrations: List<SurveyCalibrationPoint>,
        overrideMasterCentreline: List<com.example.model.GeoPoint>? = null
    ): File = withContext(Dispatchers.IO) {
        val kmlContent = buildKmlString(session, points, markers, calibrations, overrideMasterCentreline)
        val exportDir = File(context.filesDir, "survey_exports").apply { mkdirs() }
        val dateSuffix = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val sanitizedTitle = (session.highwayName.ifBlank { session.name }).replace("[^a-zA-Z0-9._-]".toRegex(), "_")
        val kmzFile = File(exportDir, "${sanitizedTitle}_${dateSuffix}.kmz")

        ZipOutputStream(FileOutputStream(kmzFile)).use { zos ->
            val entry = ZipEntry("doc.kml")
            zos.putNextEntry(entry)
            zos.write(kmlContent.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.flush()
        }
        kmzFile
    }

    /**
     * Generates a plain KML file in app storage.
     */
    suspend fun exportKmlFile(
        context: Context,
        session: SurveySession,
        points: List<SurveyPoint>,
        markers: List<SurveyMarker>,
        calibrations: List<SurveyCalibrationPoint>,
        overrideMasterCentreline: List<com.example.model.GeoPoint>? = null
    ): File = withContext(Dispatchers.IO) {
        val kmlContent = buildKmlString(session, points, markers, calibrations, overrideMasterCentreline)
        val exportDir = File(context.filesDir, "survey_exports").apply { mkdirs() }
        val dateSuffix = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val sanitizedTitle = (session.highwayName.ifBlank { session.name }).replace("[^a-zA-Z0-9._-]".toRegex(), "_")
        val kmlFile = File(exportDir, "${sanitizedTitle}_${dateSuffix}.kml")

        FileOutputStream(kmlFile).use { fos ->
            fos.write(kmlContent.toByteArray(Charsets.UTF_8))
            fos.flush()
        }
        kmlFile
    }

    /**
     * Shares the exported KMZ or KML file via Android's ACTION_SEND intent.
     */
    fun shareSurveyFile(context: Context, file: File, isKmz: Boolean) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val mimeType = if (isKmz) "application/vnd.google-earth.kmz" else "application/vnd.google-earth.kml+xml"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CTECS Highway Survey: ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Survey KMZ / KML"))
    }

    /**
     * Imports the surveyed highway directly into CTECS Routes so it becomes an active route!
     */
    suspend fun importIntoCtecsRoutes(
        context: Context,
        session: SurveySession,
        points: List<SurveyPoint>,
        markers: List<SurveyMarker>,
        calibrations: List<SurveyCalibrationPoint>,
        routeRepository: RouteRepository,
        overrideMasterCentreline: List<com.example.model.GeoPoint>? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val kmzFile = exportKmzFile(context, session, points, markers, calibrations, overrideMasterCentreline)
            val displayName = session.highwayName.ifBlank { session.name }
            val parsedRoute = kmzFile.inputStream().use { input ->
                KmzParser.parse(input, kmzFile.name)
            }

            val routesDir = File(context.filesDir, "imported_routes").apply { mkdirs() }
            val targetFile = File(routesDir, kmzFile.name)
            kmzFile.copyTo(targetFile, overwrite = true)

            val db = com.example.data.AppDatabase.getDatabase(context)
            val entity = RouteEntity(
                id = parsedRoute.id,
                name = displayName,
                fileName = kmzFile.name,
                markerCount = parsedRoute.markers.size,
                startChainageMetres = parsedRoute.startChainage?.metres,
                endChainageMetres = parsedRoute.endChainage?.metres,
                minLat = parsedRoute.bounds.minLat,
                maxLat = parsedRoute.bounds.maxLat,
                minLng = parsedRoute.bounds.minLng,
                maxLng = parsedRoute.bounds.maxLng,
                importedAt = System.currentTimeMillis(),
                isActive = true,
                localFilePath = targetFile.absolutePath
            )

            db.routeDao().deactivateAllRoutes()
            db.routeDao().insertRoute(entity)
            com.example.data.PreferencesManager(context).setActiveRouteId(parsedRoute.id)
            routeRepository.loadRouteById(parsedRoute.id)

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun escapeXml(str: String): String {
        return str
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
