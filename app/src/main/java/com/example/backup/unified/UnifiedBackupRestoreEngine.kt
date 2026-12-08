package com.example.backup.unified

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import com.example.BuildConfig
import com.example.backup.ProjectPackageRecordCodec
import com.example.backup.RestoreMode
import com.example.backup.SettingsBackupManager
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.DailyProjectReportEntity
import com.example.data.HighwayProjectEntity
import com.example.data.PhotoRecordEntity
import com.example.data.PreferencesManager
import com.example.data.QcRecordEntity
import com.example.data.RouteEntity
import com.example.data.SmartActivityEntity
import com.example.globalchainage.GlobalCorrectionHistoryRepository
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.scanner.ScannedDocumentRepository
import com.example.update.AppReleaseChannel
import com.example.update.WhatsNewManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Complete Project-Aware Unified Backup & Restore Engine for CTECS.
 *
 * Preserves and restores:
 * - All ManagedProjects with exact original Project IDs (zero mixing/duplication)
 * - Original KMZ/KML files, active centrelines, alignments, and LHS/RHS route directions
 * - Original chainage baselines AND corrected/calibrated chainages strictly separately
 * - Calibration control points, history, GPS reference coordinates, and Global Chainage Corrections
 * - Complete Gallery (original quality photos & videos preserving EXIF, thumbnails, timestamps, GPS, chainage)
 * - Survey sessions/points/markers/calibrations, DPR reports + PDFs, Smart Activities, QC Records, Scanned Documents
 * - Complete App Settings (PreferencesManager DataStore + custom logos/signatures)
 * - Dynamic Update preferences (Stable/Beta channel, changelog cache, acknowledged What's New versions)
 *
 * Strictly NEVER exports OAuth tokens, cloud credentials, or plaintext encryption passwords.
 */
class UnifiedBackupRestoreEngine(
    private val context: Context,
    private val database: AppDatabase,
    private val preferencesManager: PreferencesManager,
    private val projectRepository: CentralizedProjectRepository,
    private val localStorage: LocalBackupStorageAdapter,
    private val configStore: BackupConfigStore,
    private val settingsBackupManager: SettingsBackupManager = SettingsBackupManager(context, preferencesManager),
    private val globalCorrectionRepo: GlobalCorrectionHistoryRepository = GlobalCorrectionHistoryRepository(context),
    private val scannedDocumentRepo: ScannedDocumentRepository = ScannedDocumentRepository(context)
) {

    companion object {
        private const val UPDATE_CHECK_PREFS = "ctecs_update_check_prefs"
        private const val KEY_PREFERRED_CHANNEL = "preferred_update_channel"
    }

    /**
     * Executes a complete or incremental local backup into shared storage (`Documents/CTECS/Backup/`)
     * following the strict project-wise `CTECS_Backup/` directory layout, validates integrity,
     * atomically commits, mirrors to SAF if configured, and enforces the local retention policy.
     */
    suspend fun createLocalBackup(
        forceFullSnapshot: Boolean = false,
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedBackupResult = withContext(Dispatchers.IO) {
        val config = configStore.getConfig()
        val useEncryption = !encryptionPassword.isNullOrBlank() && config.encryptionEnabled
        if (config.encryptionEnabled && encryptionPassword.isNullOrBlank()) {
            return@withContext UnifiedBackupResult(
                success = false,
                errorMessage = "Backup encryption is enabled. Please enter your encryption password."
            )
        }
        if (useEncryption && (encryptionPassword?.length ?: 0) < 6) {
            return@withContext UnifiedBackupResult(
                success = false,
                errorMessage = "Encryption password must be at least 6 characters."
            )
        }

        val createdAt = System.currentTimeMillis()
        val tsLabel = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(createdAt))
        val snapshotId = "CTECS_Backup_${tsLabel}_${UUID.randomUUID().toString().take(6)}"
        val stagingDir = localStorage.createStagingDirectory(snapshotId)

        try {
            onProgress(UnifiedBackupProgress(true, "Collecting CTECS Data", "Reading projects, routes, gallery, and settings...", 0.08f))

            // Determine incremental baseline from previous verified snapshot if applicable
            val previousSummary = if (!forceFullSnapshot && !useEncryption) {
                localStorage.listLocalSnapshots(includeAllRecoveryRoots = false)
                    .firstOrNull { it.integrityValid && !it.encrypted }
            } else {
                null
            }
            val shouldForceFullByCadence = (configStore.getSnapshotCounter() % config.fullSnapshotEveryN) == 0
            val baseManifest = if (previousSummary != null && !shouldForceFullByCadence) {
                localStorage.readManifest(File(previousSummary.locationPathOrId))
            } else {
                null
            }
            val previousFilesByRelPath: Map<String, BackupFileEntry> =
                baseManifest?.files?.associateBy { it.relativePath }.orEmpty()
            val snapshotType = if (baseManifest != null) BackupSnapshotType.INCREMENTAL else BackupSnapshotType.FULL

            // Load live data
            val projects = projectRepository.snapshotAll()
            val allRoutes = database.routeDao().getAllRoutes().first()
            val allPhotos = database.photoRecordDao().getAllPhotosList()
            val allActivities = database.smartActivityDao().getAllActivities().first()
            val allQcRecords = database.qcRecordDao().getAllQcRecords().first()
            val allDprReports = database.dailyReportRecordDao().getAllReports().first()
            val allSurveySessions = database.surveyDao().getAllSessions().first()
            val allHighwayProjects = database.highwayProjectDao().getAllProjects().first()
            val globalCorrections = globalCorrectionRepo.loadHistory()
            val scannedDocs = scannedDocumentRepo.loadAll()
            val globalCalibrations = preferencesManager.kmzCalibrationsFlow.first()

            val backupRoot = File(stagingDir, UnifiedBackupManifest.ROOT_DIR_NAME).apply { mkdirs() }
            File(backupRoot, "Recovery_Manifest").mkdirs()
            File(backupRoot, "Projects").mkdirs()
            File(backupRoot, "App_Settings").mkdirs()
            File(backupRoot, "Update_Config").mkdirs()
            File(backupRoot, "Database").mkdirs()

            val fileEntries = mutableListOf<BackupFileEntry>()
            var reusedFilesCount = 0
            var totalGalleryBackedUp = 0

            fun writeOrReuseBytes(
                relativePath: String,
                plainBytes: ByteArray,
                mimeType: String = "application/json",
                projectId: String? = null
            ) {
                val finalBytes = if (useEncryption && encryptionPassword != null) {
                    BackupPasswordCipher.encryptBytes(plainBytes, encryptionPassword)
                } else {
                    plainBytes
                }
                val hash = BackupSecurityUtils.sha256Hex(finalBytes)
                val prev = previousFilesByRelPath[relativePath]
                if (baseManifest != null &&
                    !useEncryption &&
                    prev != null &&
                    prev.sha256.equals(hash, ignoreCase = true)
                ) {
                    val refId = prev.incrementalRefSnapshotId ?: baseManifest.snapshotId
                    val refFile = localStorage.resolveIncrementalBlob(refId, relativePath)
                    if (refFile != null && refFile.exists()) {
                        reusedFilesCount++
                        fileEntries += BackupFileEntry(
                            relativePath = relativePath,
                            sha256 = hash,
                            sizeBytes = finalBytes.size.toLong(),
                            mimeType = mimeType,
                            projectId = projectId,
                            incrementalRefSnapshotId = refId,
                            encrypted = false
                        )
                        return
                    }
                }
                val dest = BackupSecurityUtils.resolveSafelyUnder(backupRoot, relativePath)
                dest.parentFile?.mkdirs()
                dest.writeBytes(finalBytes)
                fileEntries += BackupFileEntry(
                    relativePath = relativePath,
                    sha256 = hash,
                    sizeBytes = finalBytes.size.toLong(),
                    mimeType = mimeType,
                    projectId = projectId,
                    incrementalRefSnapshotId = null,
                    encrypted = useEncryption
                )
            }

            fun writeOrReuseFile(
                relativePath: String,
                sourceFile: File,
                mimeType: String = "application/octet-stream",
                projectId: String? = null
            ) {
                if (!sourceFile.exists() || !sourceFile.isFile) return
                if (useEncryption && encryptionPassword != null) {
                    val dest = BackupSecurityUtils.resolveSafelyUnder(backupRoot, relativePath)
                    BackupPasswordCipher.encryptFile(sourceFile, dest, encryptionPassword)
                    val hash = BackupSecurityUtils.sha256Hex(dest)
                    fileEntries += BackupFileEntry(
                        relativePath = relativePath,
                        sha256 = hash,
                        sizeBytes = dest.length(),
                        mimeType = mimeType,
                        projectId = projectId,
                        incrementalRefSnapshotId = null,
                        encrypted = true
                    )
                    return
                }
                val hash = BackupSecurityUtils.sha256Hex(sourceFile)
                val prev = previousFilesByRelPath[relativePath]
                if (baseManifest != null && prev != null && prev.sha256.equals(hash, ignoreCase = true)) {
                    val refId = prev.incrementalRefSnapshotId ?: baseManifest.snapshotId
                    val refFile = localStorage.resolveIncrementalBlob(refId, relativePath)
                    if (refFile != null && refFile.exists()) {
                        reusedFilesCount++
                        fileEntries += BackupFileEntry(
                            relativePath = relativePath,
                            sha256 = hash,
                            sizeBytes = sourceFile.length(),
                            mimeType = mimeType,
                            projectId = projectId,
                            incrementalRefSnapshotId = refId,
                            encrypted = false
                        )
                        return
                    }
                }
                val dest = BackupSecurityUtils.resolveSafelyUnder(backupRoot, relativePath)
                dest.parentFile?.mkdirs()
                sourceFile.copyTo(dest, overwrite = true)
                fileEntries += BackupFileEntry(
                    relativePath = relativePath,
                    sha256 = hash,
                    sizeBytes = dest.length(),
                    mimeType = mimeType,
                    projectId = projectId,
                    incrementalRefSnapshotId = null,
                    encrypted = false
                )
            }

            // 1. Export each project strictly isolated under Projects/<Project_ID>/
            val projectIndexEntries = mutableListOf<BackupProjectIndexEntry>()
            val claimedPhotoIds = mutableSetOf<Long>()
            val claimedRouteIds = mutableSetOf<String>()

            projects.forEachIndexed { idx, project ->
                val fraction = 0.15f + (0.45f * (idx.toFloat() / projects.size.coerceAtLeast(1)))
                onProgress(
                    UnifiedBackupProgress(
                        isRunning = true,
                        phase = "Backing Up Projects",
                        detail = "Project ${idx + 1}/${projects.size}: ${project.name}",
                        progressFraction = fraction
                    )
                )

                val projectFolderName = BackupSecurityUtils.sanitizeFolderSegment(project.id, "project_$idx")
                val pPrefix = "Projects/$projectFolderName"
                listOf(
                    "Project_Metadata",
                    "Original_KMZ_KML",
                    "Active_Centreline",
                    "Original_Chainage",
                    "Corrected_Chainage",
                    "Calibration_History",
                    "GPS_References",
                    "Gallery",
                    "Survey_DPR",
                    "Attachments",
                    "Project_Settings"
                ).forEach { sub ->
                    BackupSecurityUtils.resolveSafelyUnder(backupRoot, "$pPrefix/$sub").mkdirs()
                }

                // 1a. Project_Metadata
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Project_Metadata/project.json",
                    plainBytes = project.toJson().toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1b. Original_KMZ_KML (strictly project-owned routes)
                val projectRoutes = allRoutes.filter { it.id in project.associatedRouteIds || it.id == project.primaryRouteId }
                val routesJsonArr = JSONArray()
                var kmzFilesBackedUp = 0
                projectRoutes.forEachIndexed { rIdx, route ->
                    claimedRouteIds += route.id
                    val localFile = route.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.isFile }
                    var backedUpRelPath: String? = null
                    if (localFile != null) {
                        val safeName = BackupSecurityUtils.sanitizeFolderSegment(
                            route.fileName.ifBlank { localFile.name },
                            "route_$rIdx.kmz"
                        )
                        backedUpRelPath = "$pPrefix/Original_KMZ_KML/${rIdx}_$safeName"
                        writeOrReuseFile(
                            relativePath = backedUpRelPath,
                            sourceFile = localFile,
                            mimeType = if (safeName.endsWith(".kml", true)) "application/vnd.google-earth.kml+xml" else "application/vnd.google-earth.kmz",
                            projectId = project.id
                        )
                        kmzFilesBackedUp++
                    }
                    routesJsonArr.put(ProjectPackageRecordCodec.routeEntityToJson(route, backedUpRelPath))
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Original_KMZ_KML/routes_index.json",
                    plainBytes = JSONObject().apply {
                        put("projectId", project.id)
                        put("routes", routesJsonArr)
                    }.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1c. Active_Centreline
                val activeCentrelineJson = JSONObject().apply {
                    put("projectId", project.id)
                    put("primaryRouteId", project.primaryRouteId ?: "")
                    put("selectedAlignmentId", project.selectedAlignmentId ?: "")
                    put("associatedRouteIds", JSONArray(project.associatedRouteIds.distinct()))
                    put("alignmentUrls", JSONArray(project.alignmentUrls.distinct()))
                    put("gpsDirectionConfig", project.gpsDirectionConfig.toJson())
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Active_Centreline/active_centreline.json",
                    plainBytes = activeCentrelineJson.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // Gather calibrations owned strictly by this project
                val ownedCalibrations = buildMap<String, KmzManualCalibration> {
                    project.calibrations.forEach { (k, cal) ->
                        put(k, cal.copy(projectId = project.id))
                    }
                    globalCalibrations.forEach { (k, cal) ->
                        val belongsToRoute = cal.routeId in project.associatedRouteIds || cal.routeId == project.primaryRouteId
                        val belongsToProject = cal.projectId == project.id
                        if ((belongsToRoute || belongsToProject) && !containsKey(k)) {
                            put(k, cal.copy(projectId = project.id))
                        }
                    }
                }

                // 1d. Original_Chainage (strictly separate from corrected chainage!)
                val originalChainageAnchors = JSONArray()
                projectRoutes.forEach { route ->
                    originalChainageAnchors.put(JSONObject().apply {
                        put("routeId", route.id)
                        put("routeName", route.name)
                        if (route.startChainageMetres != null) put("originalStartChainageMetres", route.startChainageMetres)
                        if (route.endChainageMetres != null) put("originalEndChainageMetres", route.endChainageMetres)
                        put("markerCount", route.markerCount)
                    })
                }
                ownedCalibrations.values.forEach { cal ->
                    originalChainageAnchors.put(JSONObject().apply {
                        put("calibrationId", cal.id)
                        put("routeId", cal.routeId)
                        put("alignmentId", cal.alignmentId)
                        put("originalKmzMetres", cal.originalKmzMetres)
                        put("anchorDistanceAlongMetres", cal.anchorDistanceAlongMetres)
                    })
                }
                val originalChainageJson = JSONObject().apply {
                    put("kind", "ORIGINAL_CHAINAGE")
                    put("projectId", project.id)
                    put("projectStartChainage", project.startChainage)
                    put("projectEndChainage", project.endChainage)
                    put("anchors", originalChainageAnchors)
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Original_Chainage/original_chainage.json",
                    plainBytes = originalChainageJson.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1e. Corrected_Chainage (dynamic positive/negative offsets & calibrated references strictly separated)
                val correctedEntriesArr = JSONArray()
                ownedCalibrations.values.forEach { cal ->
                    correctedEntriesArr.put(JSONObject().apply {
                        put("calibrationId", cal.id)
                        put("routeId", cal.routeId)
                        put("alignmentId", cal.alignmentId)
                        put("originalKmzMetres", cal.originalKmzMetres)
                        put("correctedReferenceMetres", cal.manualReferenceMetres)
                        put("dynamicOffsetMetres", cal.offsetMetres)
                        put("startChainageMetres", cal.startChainageMetres)
                        put("endChainageMetres", cal.endChainageMetres)
                        put("isEnabled", cal.isEnabled)
                        put("verificationStatus", cal.verificationStatus.name)
                    })
                }
                val correctedChainageJson = JSONObject().apply {
                    put("kind", "CORRECTED_CHAINAGE")
                    put("projectId", project.id)
                    put("entries", correctedEntriesArr)
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Corrected_Chainage/corrected_chainage.json",
                    plainBytes = correctedChainageJson.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1f. Calibration_History
                val calHistoryObj = JSONObject().apply {
                    put("projectId", project.id)
                    val calMapJson = JSONObject()
                    ownedCalibrations.forEach { (k, cal) -> calMapJson.put(k, cal.toJson()) }
                    put("calibrations", calMapJson)
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Calibration_History/calibrations.json",
                    plainBytes = calHistoryObj.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1g. GPS_References
                val gpsRefsArr = JSONArray()
                ownedCalibrations.values.forEach { cal ->
                    if (cal.anchorLatitude != null && cal.anchorLongitude != null) {
                        gpsRefsArr.put(JSONObject().apply {
                            put("calibrationId", cal.id)
                            put("routeId", cal.routeId)
                            put("latitude", cal.anchorLatitude)
                            put("longitude", cal.anchorLongitude)
                            put("gpsAccuracyMetres", cal.gpsAccuracyAtCalibrationMetres.toDouble())
                            put("signedLateralOffsetMetres", cal.signedLateralOffsetMetres)
                            put("originalKmzMetres", cal.originalKmzMetres)
                            put("correctedReferenceMetres", cal.manualReferenceMetres)
                        })
                    }
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/GPS_References/gps_references.json",
                    plainBytes = JSONObject().apply {
                        put("projectId", project.id)
                        put("references", gpsRefsArr)
                    }.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1h. Gallery (photos + videos in original quality with EXIF intact)
                val projectPhotos = allPhotos.filter { photo ->
                    photo.id !in claimedPhotoIds &&
                        ProjectPackageRecordCodec.matchesProjectKey(project, photo.highwayId)
                }
                val galleryJsonArr = JSONArray()
                var photoCount = 0
                var videoCount = 0
                projectPhotos.forEachIndexed { pIdx, photo ->
                    claimedPhotoIds += photo.id
                    val mediaFile = File(photo.filePath).takeIf { it.exists() && it.isFile }
                    val isVideo = photo.fileName.endsWith(".mp4", true) || photo.filePath.endsWith(".mp4", true)
                    var mediaRelPath: String? = null
                    if (mediaFile != null) {
                        val safeMediaName = BackupSecurityUtils.sanitizeFolderSegment(
                            photo.fileName.ifBlank { mediaFile.name },
                            if (isVideo) "video_$pIdx.mp4" else "photo_$pIdx.jpg"
                        )
                        mediaRelPath = "$pPrefix/Gallery/media_${photo.id}_$safeMediaName"
                        writeOrReuseFile(
                            relativePath = mediaRelPath,
                            sourceFile = mediaFile,
                            mimeType = if (isVideo) "video/mp4" else "image/jpeg",
                            projectId = project.id
                        )
                    }
                    // Also back up thumbnail if separate file exists
                    val thumbFile = photo.thumbnailPath?.let { File(it) }?.takeIf {
                        it.exists() && it.isFile && it.absolutePath != photo.filePath
                    }
                    var thumbRelPath: String? = null
                    if (thumbFile != null) {
                        thumbRelPath = "$pPrefix/Gallery/thumb_${photo.id}_${BackupSecurityUtils.sanitizeFolderSegment(thumbFile.name, "thumb.jpg")}"
                        writeOrReuseFile(
                            relativePath = thumbRelPath,
                            sourceFile = thumbFile,
                            mimeType = "image/jpeg",
                            projectId = project.id
                        )
                    }
                    val photoObj = ProjectPackageRecordCodec.photoToJson(photo, mediaRelPath).apply {
                        put("projectId", project.id)
                        put("thumbZipPath", thumbRelPath ?: "")
                    }
                    galleryJsonArr.put(photoObj)
                    if (isVideo) videoCount++ else photoCount++
                    totalGalleryBackedUp++
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Gallery/gallery_index.json",
                    plainBytes = JSONObject().apply {
                        put("projectId", project.id)
                        put("items", galleryJsonArr)
                    }.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1i. Survey_DPR (Surveys + DPR + Smart Activities + QC Records)
                val projectSurveys = allSurveySessions.filter {
                    ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName) ||
                        ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayName)
                }
                val surveysArr = JSONArray()
                projectSurveys.forEach { session ->
                    val pts = database.surveyDao().getPointsForSessionSync(session.id)
                    val mks = database.surveyDao().getMarkersForSessionSync(session.id)
                    val cals = database.surveyDao().getCalibrationsForSession(session.id)
                    surveysArr.put(ProjectPackageRecordCodec.surveyBundleToJson(session, pts, mks, cals))
                }
                val projectActivities = allActivities.filter {
                    ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                        ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
                }
                val activitiesArr = JSONArray().apply {
                    projectActivities.forEach { put(ProjectPackageRecordCodec.activityToJson(it)) }
                }
                val projectQc = allQcRecords.filter { ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) }
                val qcArr = JSONArray().apply {
                    projectQc.forEach { put(ProjectPackageRecordCodec.qcToJson(it)) }
                }
                val projectDpr = allDprReports.filter {
                    ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                        ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
                }
                val dprArr = JSONArray()
                var attachmentCount = 0
                projectDpr.forEachIndexed { dIdx, dpr ->
                    val pdfFile = dpr.pdfFilePath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.isFile }
                    var pdfRelPath: String? = null
                    if (pdfFile != null) {
                        pdfRelPath = "$pPrefix/Attachments/dpr_${dIdx}_${BackupSecurityUtils.sanitizeFolderSegment(pdfFile.name, "report.pdf")}"
                        writeOrReuseFile(
                            relativePath = pdfRelPath,
                            sourceFile = pdfFile,
                            mimeType = "application/pdf",
                            projectId = project.id
                        )
                        attachmentCount++
                    }
                    dprArr.put(ProjectPackageRecordCodec.dprToJson(dpr, pdfRelPath))
                }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Survey_DPR/survey_dpr_bundle.json",
                    plainBytes = JSONObject().apply {
                        put("projectId", project.id)
                        put("surveys", surveysArr)
                        put("activities", activitiesArr)
                        put("qcRecords", qcArr)
                        put("dprReports", dprArr)
                    }.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1j. Attachments & Related Links index
                val linksArr = JSONArray().apply { project.relatedLinks.forEach { put(it.toJson()) } }
                val savedRoutesArr = JSONArray().apply { project.savedRoutes.forEach { put(it.toJson()) } }
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Attachments/links_and_routes.json",
                    plainBytes = JSONObject().apply {
                        put("projectId", project.id)
                        put("relatedLinks", linksArr)
                        put("savedRoutes", savedRoutesArr)
                    }.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                // 1k. Project_Settings
                writeOrReuseBytes(
                    relativePath = "$pPrefix/Project_Settings/project_settings.json",
                    plainBytes = JSONObject().apply {
                        put("projectId", project.id)
                        put("gpsDirectionConfig", project.gpsDirectionConfig.toJson())
                        put("cameraConfig", project.cameraConfig.toJson())
                        put("surveyDprConfig", project.surveyDprConfig.toJson())
                    }.toString(2).toByteArray(Charsets.UTF_8),
                    projectId = project.id
                )

                val projectHashInput = "${project.id}|${project.name}|$kmzFilesBackedUp|${ownedCalibrations.size}|$photoCount|$videoCount"
                projectIndexEntries += BackupProjectIndexEntry(
                    projectId = project.id,
                    projectFolderName = projectFolderName,
                    projectName = project.name,
                    projectCode = project.projectCode,
                    isActive = project.isActive,
                    primaryRouteId = project.primaryRouteId,
                    selectedAlignmentId = project.selectedAlignmentId,
                    associatedRouteIds = project.associatedRouteIds.distinct(),
                    originalKmzCount = kmzFilesBackedUp,
                    originalChainageCount = originalChainageAnchors.length(),
                    correctedChainageCount = correctedEntriesArr.length(),
                    calibrationPointCount = ownedCalibrations.size,
                    galleryPhotoCount = photoCount,
                    galleryVideoCount = videoCount,
                    surveySessionCount = projectSurveys.size,
                    dprReportCount = projectDpr.size,
                    activityCount = projectActivities.size,
                    qcRecordCount = projectQc.size,
                    attachmentCount = attachmentCount,
                    projectIntegrityHash = BackupSecurityUtils.sha256Hex(projectHashInput.toByteArray(Charsets.UTF_8))
                )
            }

            // 2. App_Settings (Complete DataStore settings + supporting logos/signatures + unassigned gallery/routes + global corrections + scanned docs)
            onProgress(UnifiedBackupProgress(true, "Backing Up Settings & Tools", "Exporting app settings, global chainages, and documents...", 0.68f))

            val settingsExportResult = settingsBackupManager.exportBackup()
            if (settingsExportResult.success && !settingsExportResult.localBackupFilePath.isNullOrBlank()) {
                val settingsZip = File(settingsExportResult.localBackupFilePath)
                if (settingsZip.exists()) {
                    writeOrReuseFile(
                        relativePath = "App_Settings/settings_package.zip",
                        sourceFile = settingsZip,
                        mimeType = "application/zip"
                    )
                    // Clean up temporary settings export copy in app filesDir/backups so we don't pollute legacy list
                    settingsZip.delete()
                }
            }
            writeOrReuseBytes(
                relativePath = "App_Settings/backup_schedule_config.json",
                plainBytes = config.toJson().toString(2).toByteArray(Charsets.UTF_8)
            )

            // Unassigned/global photos not matched to a specific ManagedProject
            val unassignedPhotos = allPhotos.filter { it.id !in claimedPhotoIds }
            val unassignedPhotosArr = JSONArray()
            unassignedPhotos.forEachIndexed { uIdx, photo ->
                val mediaFile = File(photo.filePath).takeIf { it.exists() && it.isFile }
                val isVideo = photo.fileName.endsWith(".mp4", true) || photo.filePath.endsWith(".mp4", true)
                var mediaRelPath: String? = null
                if (mediaFile != null) {
                    val safeName = BackupSecurityUtils.sanitizeFolderSegment(
                        photo.fileName.ifBlank { mediaFile.name },
                        if (isVideo) "unassigned_video_$uIdx.mp4" else "unassigned_photo_$uIdx.jpg"
                    )
                    mediaRelPath = "App_Settings/Unassigned_Gallery/media_${photo.id}_$safeName"
                    writeOrReuseFile(
                        relativePath = mediaRelPath,
                        sourceFile = mediaFile,
                        mimeType = if (isVideo) "video/mp4" else "image/jpeg"
                    )
                }
                unassignedPhotosArr.put(ProjectPackageRecordCodec.photoToJson(photo, mediaRelPath))
                totalGalleryBackedUp++
            }
            writeOrReuseBytes(
                relativePath = "App_Settings/unassigned_gallery.json",
                plainBytes = JSONObject().apply { put("items", unassignedPhotosArr) }.toString(2).toByteArray(Charsets.UTF_8)
            )

            // Unassigned routes
            val unassignedRoutes = allRoutes.filter { it.id !in claimedRouteIds }
            val unassignedRoutesArr = JSONArray()
            unassignedRoutes.forEachIndexed { rIdx, route ->
                val file = route.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.isFile }
                var relPath: String? = null
                if (file != null) {
                    relPath = "App_Settings/Unassigned_Routes/${rIdx}_${BackupSecurityUtils.sanitizeFolderSegment(route.fileName, "route.kmz")}"
                    writeOrReuseFile(relativePath = relPath, sourceFile = file)
                }
                unassignedRoutesArr.put(ProjectPackageRecordCodec.routeEntityToJson(route, relPath))
            }
            writeOrReuseBytes(
                relativePath = "App_Settings/unassigned_routes.json",
                plainBytes = JSONObject().apply { put("routes", unassignedRoutesArr) }.toString(2).toByteArray(Charsets.UTF_8)
            )

            // Global Chainage Corrections history + exported KMZ/KML files
            val globalCorrFile = File(context.filesDir, "global_chainage_converter/conversion_history.json")
            if (globalCorrFile.exists()) {
                writeOrReuseFile(
                    relativePath = "App_Settings/Global_Chainage/conversion_history.json",
                    sourceFile = globalCorrFile,
                    mimeType = "application/json"
                )
            }
            val globalExportsDir = File(context.filesDir, "global_chainage_converter/exports")
            if (globalExportsDir.exists() && globalExportsDir.isDirectory) {
                globalExportsDir.listFiles()?.filter { it.isFile }?.forEach { exportFile ->
                    val safeName = BackupSecurityUtils.sanitizeFolderSegment(exportFile.name, "export.kmz")
                    writeOrReuseFile(
                        relativePath = "App_Settings/Global_Chainage/exports/$safeName",
                        sourceFile = exportFile
                    )
                }
            }

            // Scanned Documents
            val scannedDocsRoot = File(context.filesDir, "scanned_documents")
            if (scannedDocsRoot.exists() && scannedDocsRoot.isDirectory) {
                scannedDocsRoot.walkTopDown().filter { it.isFile }.forEach { docFile ->
                    val relSub = docFile.relativeTo(scannedDocsRoot).path.replace('\\', '/')
                    val sanitizedSub = relSub.split('/').joinToString("/") { BackupSecurityUtils.sanitizeFolderSegment(it, "doc") }
                    writeOrReuseFile(
                        relativePath = "App_Settings/Scanned_Documents/$sanitizedSub",
                        sourceFile = docFile
                    )
                }
            }

            // 3. Update_Config (Stable/Beta channel + changelog cache + update check metadata, ZERO secrets)
            onProgress(UnifiedBackupProgress(true, "Backing Up Update Preferences", "Saving Stable/Beta channel and release notes metadata...", 0.80f))
            val updatePrefs = context.getSharedPreferences(UPDATE_CHECK_PREFS, Context.MODE_PRIVATE)
            val preferredChannel = updatePrefs.getString(KEY_PREFERRED_CHANNEL, null)
                ?.takeIf { it.isNotBlank() }
                ?: config.preferredUpdateChannel.ifBlank { AppReleaseChannel.current().key }
            val whatsNewManager = WhatsNewManager(context)
            val cachedReleases = runCatching { whatsNewManager.getCachedDynamicChangelog() }.getOrDefault(emptyList())
            val updateConfigJson = JSONObject().apply {
                put("preferredUpdateChannel", preferredChannel)
                put("buildChannelAtBackup", AppReleaseChannel.current().key)
                put("appVersionAtBackup", BuildConfig.VERSION_NAME)
                put("appVersionCodeAtBackup", BuildConfig.VERSION_CODE)
                put("lastAutoCheckMs", updatePrefs.getLong("last_auto_check_ms", 0L))
                put("acknowledgedUpdateVersionKey", updatePrefs.getString("acknowledged_update_version_key", "") ?: "")
                put("cachedReleaseVersions", JSONArray(cachedReleases.map { it.versionName }))
            }
            writeOrReuseBytes(
                relativePath = "Update_Config/update_config.json",
                plainBytes = updateConfigJson.toString(2).toByteArray(Charsets.UTF_8)
            )

            // 4. Database metadata snapshot (HighwayProjectEntity + summary table index)
            val hwProjArr = JSONArray().apply {
                allHighwayProjects.forEach { hp ->
                    put(JSONObject().apply {
                        put("id", hp.id)
                        put("name", hp.name)
                        put("clientName", hp.clientName)
                        put("contractorName", hp.contractorName)
                        put("startChainage", hp.startChainage)
                        put("endChainage", hp.endChainage)
                        put("createdAt", hp.createdAt)
                    })
                }
            }
            writeOrReuseBytes(
                relativePath = "Database/room_records_index.json",
                plainBytes = JSONObject().apply {
                    put("schemaVersion", UnifiedBackupManifest.CURRENT_SCHEMA_VERSION)
                    put("exportedAtMs", createdAt)
                    put("highwayProjects", hwProjArr)
                    put("counts", JSONObject().apply {
                        put("projects", projects.size)
                        put("routes", allRoutes.size)
                        put("photos", allPhotos.size)
                        put("activities", allActivities.size)
                        put("qcRecords", allQcRecords.size)
                        put("dprReports", allDprReports.size)
                        put("surveySessions", allSurveySessions.size)
                    })
                }.toString(2).toByteArray(Charsets.UTF_8)
            )

            // 5. Build and sign Recovery_Manifest/manifest.json
            onProgress(UnifiedBackupProgress(true, "Verifying Integrity", "Validating checksums and project isolation...", 0.90f))
            val completedAt = System.currentTimeMillis()
            val totalBytes = fileEntries.sumOf { it.sizeBytes }
            val unsignedManifest = UnifiedBackupManifest(
                schemaVersion = UnifiedBackupManifest.CURRENT_SCHEMA_VERSION,
                snapshotId = snapshotId,
                createdAtEpochMs = createdAt,
                completedAtEpochMs = completedAt,
                appVersionName = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                updateChannel = preferredChannel,
                snapshotType = snapshotType,
                baseSnapshotId = baseManifest?.snapshotId,
                encrypted = useEncryption,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                totalFilesCount = fileEntries.size,
                totalBytes = totalBytes,
                incrementalReusedFilesCount = reusedFilesCount,
                galleryMediaCount = totalGalleryBackedUp,
                globalCorrectionCount = globalCorrections.size,
                scannedDocumentCount = scannedDocs.size,
                projects = projectIndexEntries,
                files = fileEntries,
                status = BackupSnapshotStatus.VERIFIED,
                manifestChecksumSha256 = ""
            )
            val manifestChecksum = BackupSecurityUtils.sha256Hex(
                unsignedManifest.toCanonicalJsonWithoutChecksum().toString().toByteArray(Charsets.UTF_8)
            )
            val signedManifest = unsignedManifest.copy(manifestChecksumSha256 = manifestChecksum)
            val manifestFile = BackupSecurityUtils.resolveSafelyUnder(backupRoot, UnifiedBackupManifest.MANIFEST_RELATIVE_PATH)
            manifestFile.parentFile?.mkdirs()
            manifestFile.writeText(signedManifest.toJson().toString(2), Charsets.UTF_8)

            // 6. Validate staging directory BEFORE atomic commit!
            val integrity = ProjectBackupIntegrityValidator.validateSnapshotDirectory(
                snapshotRoot = stagingDir,
                manifest = signedManifest,
                encryptionPassword = encryptionPassword,
                resolveIncrementalFile = { refId, relPath ->
                    localStorage.resolveIncrementalBlob(refId, relPath)
                }
            )
            if (!integrity.isValid) {
                localStorage.discardStagingDirectory(stagingDir)
                val firstIssue = integrity.issues.firstOrNull()?.message ?: "Integrity check failed."
                configStore.appendLog(
                    BackupOperationLogEntry(
                        operation = "BACKUP_LOCAL",
                        success = false,
                        summary = "Local backup failed integrity validation",
                        details = firstIssue
                    )
                )
                return@withContext UnifiedBackupResult(
                    success = false,
                    integrityReport = integrity,
                    errorMessage = "Backup integrity check failed: $firstIssue"
                )
            }

            // 7. Atomic commit staging -> final snapshot
            val committedDir = localStorage.commitStagingDirectory(stagingDir, snapshotId)

            // Mirror to user-selected SAF custom folder if configured
            if (!config.localFolderUri.isNullOrBlank()) {
                localStorage.mirrorSnapshotToSafFolder(committedDir, config.localFolderUri)
            }

            // 8. Enforce Automatic Local Retention (Keep Latest 3) ONLY AFTER verified commit
            val prunedLocal = localStorage.enforceLocalRetentionPolicy(
                keepCount = config.localRetentionCount,
                autoCleanupEnabled = config.localAutoCleanupEnabled
            )
            if (prunedLocal > 0) {
                configStore.appendLog(
                    BackupOperationLogEntry(
                        operation = "RETENTION_LOCAL",
                        success = true,
                        summary = "Local retention kept latest ${config.localRetentionCount} backups",
                        details = "Removed $prunedLocal older local backup snapshot(s)."
                    )
                )
            }

            val summary = BackupSnapshotSummary(
                snapshotId = signedManifest.snapshotId,
                source = BackupSnapshotSource.LOCAL,
                providerType = null,
                locationPathOrId = committedDir.absolutePath,
                createdAtEpochMs = signedManifest.createdAtEpochMs,
                completedAtEpochMs = signedManifest.completedAtEpochMs,
                appVersionName = signedManifest.appVersionName,
                updateChannel = signedManifest.updateChannel,
                snapshotType = signedManifest.snapshotType,
                encrypted = signedManifest.encrypted,
                totalBytes = signedManifest.totalBytes,
                projectCount = signedManifest.projects.size,
                galleryCount = signedManifest.galleryMediaCount,
                projects = signedManifest.projects,
                status = if (signedManifest.encrypted) BackupSnapshotStatus.ENCRYPTED_LOCKED else BackupSnapshotStatus.VERIFIED,
                integrityValid = true
            )

            val statusMsg = "Verified ${snapshotType.label.lowercase()} backup (${projectIndexEntries.size} projects, $totalGalleryBackedUp media)"
            configStore.recordBackupSuccess(snapshotId, completedAt, totalBytes, statusMsg)
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "BACKUP_LOCAL",
                    success = true,
                    summary = statusMsg,
                    details = "Snapshot $snapshotId | Reused $reusedFilesCount unchanged files | Pruned $prunedLocal old local snapshots",
                    sizeBytes = totalBytes
                )
            )
            onProgress(UnifiedBackupProgress(false, "Backup Complete", statusMsg, 1f))

            UnifiedBackupResult(
                success = true,
                snapshotSummary = summary,
                localSnapshotPath = committedDir.absolutePath,
                cloudUploaded = false,
                localPrunedCount = prunedLocal,
                incrementalReusedCount = reusedFilesCount,
                integrityReport = integrity
            )
        } catch (e: Throwable) {
            localStorage.discardStagingDirectory(stagingDir)
            val err = e.message ?: "Unexpected error during local backup."
            configStore.recordStatusMessage("Backup failed: $err")
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "BACKUP_LOCAL",
                    success = false,
                    summary = "Local backup failed",
                    details = err
                )
            )
            onProgress(UnifiedBackupProgress(false, "Backup Failed", err, 0f))
            UnifiedBackupResult(success = false, errorMessage = err)
        }
    }

    /**
     * Restores a verified local (or downloaded cloud) snapshot directory completely or selectively
     * by Project ID, rebuilding Room records, Gallery files (preserving EXIF), original KMZ/KML files,
     * separate original/corrected chainages, settings, and Stable/Beta update preferences.
     */
    suspend fun restoreFromSnapshotDirectory(
        snapshotDir: File,
        selection: UnifiedRestoreSelection = UnifiedRestoreSelection(restoreAll = true),
        encryptionPassword: String? = null,
        onProgress: (UnifiedBackupProgress) -> Unit = {}
    ): UnifiedRestoreReport = withContext(Dispatchers.IO) {
        val manifest = localStorage.readManifest(snapshotDir)
            ?: return@withContext UnifiedRestoreReport(
                success = false,
                snapshotId = snapshotDir.name,
                errorMessage = "Backup recovery manifest is missing or unreadable."
            )

        if (manifest.encrypted && encryptionPassword.isNullOrBlank()) {
            return@withContext UnifiedRestoreReport(
                success = false,
                snapshotId = manifest.snapshotId,
                errorMessage = "This backup is encrypted. Please enter the backup password to restore."
            )
        }

        val warnings = mutableListOf<String>()
        try {
            onProgress(UnifiedBackupProgress(true, "Validating Backup", "Verifying manifest and SHA-256 checksums...", 0.10f))
            val localRoot = snapshotDir.parentFile ?: localStorage.resolveLocalBackupRoot()
            val preCheck = ProjectBackupIntegrityValidator.validateSnapshotDirectory(
                snapshotRoot = snapshotDir,
                manifest = manifest,
                encryptionPassword = encryptionPassword,
                resolveIncrementalFile = { refId, relPath ->
                    localStorage.resolveIncrementalBlob(refId, relPath, localRoot)
                }
            )
            if (!preCheck.isValid) {
                val firstErr = preCheck.issues.firstOrNull()?.message ?: "Backup archive integrity failed."
                return@withContext UnifiedRestoreReport(
                    success = false,
                    snapshotId = manifest.snapshotId,
                    errorMessage = "Restore aborted: $firstErr"
                )
            }

            val contentRoot = File(snapshotDir, UnifiedBackupManifest.ROOT_DIR_NAME)
            val fileMap = manifest.files.associateBy { it.relativePath }

            fun resolveBackupFile(relativePath: String): File? {
                val direct = BackupSecurityUtils.resolveSafelyUnder(contentRoot, relativePath)
                if (direct.exists() && direct.isFile) return direct
                val entry = fileMap[relativePath]
                if (entry != null && !entry.incrementalRefSnapshotId.isNullOrBlank()) {
                    return localStorage.resolveIncrementalBlob(entry.incrementalRefSnapshotId, relativePath, localRoot)
                }
                return null
            }

            fun readDecryptedBytes(relativePath: String): ByteArray? {
                val file = resolveBackupFile(relativePath) ?: return null
                val raw = file.readBytes()
                return if (BackupPasswordCipher.isEncryptedBytes(raw)) {
                    BackupPasswordCipher.decryptBytes(raw, encryptionPassword!!)
                } else {
                    raw
                }
            }

            fun copyDecryptedTo(relativePath: String, destFile: File): Boolean {
                val bytes = readDecryptedBytes(relativePath) ?: return false
                destFile.parentFile?.mkdirs()
                destFile.writeBytes(bytes)
                return true
            }

            // Determine which projects to restore
            val targetProjectsIndex = if (selection.restoreAll || selection.selectedProjectIds.isEmpty()) {
                manifest.projects
            } else {
                manifest.projects.filter { it.projectId in selection.selectedProjectIds }
            }

            val existingProjectsById = projectRepository.snapshotAll().associateBy { it.id }.toMutableMap()
            val restoredProjectIds = mutableListOf<String>()
            var restoredRoutesCount = 0
            var restoredCalibrationsCount = 0
            var restoredGalleryCount = 0
            var restoredSurveyCount = 0
            var restoredDprCount = 0
            var restoredActivitiesCount = 0
            var restoredQcCount = 0

            val routesDir = File(context.filesDir, "routes").apply { mkdirs() }
            val restoredGalleryDir = resolveRestoredGalleryDirectory()
            val restoredDprDir = File(context.filesDir, "dpr_reports").apply { mkdirs() }
            val existingPhotosByPath = database.photoRecordDao().getAllPhotosList().associateBy { it.filePath }.toMutableMap()

            // 1. Restore selected Projects preserving exact original Project IDs!
            targetProjectsIndex.forEachIndexed { idx, pIndex ->
                val frac = 0.18f + (0.48f * (idx.toFloat() / targetProjectsIndex.size.coerceAtLeast(1)))
                onProgress(
                    UnifiedBackupProgress(
                        isRunning = true,
                        phase = "Restoring Projects",
                        detail = "Restoring ${pIndex.projectName} (${idx + 1}/${targetProjectsIndex.size})",
                        progressFraction = frac
                    )
                )

                val pPrefix = "Projects/${pIndex.projectFolderName}"
                val projectJsonBytes = readDecryptedBytes("$pPrefix/Project_Metadata/project.json")
                val managedProject = projectJsonBytes?.let {
                    ManagedProject.fromJson(JSONObject(String(it, Charsets.UTF_8)))
                } ?: return@forEachIndexed

                // Restore Original_KMZ_KML files & RouteEntity
                val routesIdxBytes = readDecryptedBytes("$pPrefix/Original_KMZ_KML/routes_index.json")
                if (routesIdxBytes != null) {
                    val routesArr = JSONObject(String(routesIdxBytes, Charsets.UTF_8)).optJSONArray("routes")
                    if (routesArr != null) {
                        for (i in 0 until routesArr.length()) {
                            val rObj = routesArr.optJSONObject(i) ?: continue
                            val routeId = rObj.optString("id", "").ifBlank { continue }
                            val fileName = rObj.optString("fileName", "route_$routeId.kmz")
                            val backedUpPath = rObj.optString("zipEntryPath", "")
                            var restoredLocalPath: String? = null
                            if (backedUpPath.isNotBlank()) {
                                val safeName = BackupSecurityUtils.sanitizeFolderSegment(fileName, "route_$routeId.kmz")
                                val destRouteFile = File(routesDir, "${routeId}_$safeName")
                                if (copyDecryptedTo(backedUpPath, destRouteFile)) {
                                    restoredLocalPath = destRouteFile.absolutePath
                                }
                            }
                            val entity = RouteEntity(
                                id = routeId,
                                name = rObj.optString("name", fileName),
                                fileName = fileName,
                                markerCount = rObj.optInt("markerCount", 0),
                                startChainageMetres = if (rObj.has("startChainageMetres")) rObj.optLong("startChainageMetres") else null,
                                endChainageMetres = if (rObj.has("endChainageMetres")) rObj.optLong("endChainageMetres") else null,
                                minLat = rObj.optDouble("minLat", 0.0),
                                maxLat = rObj.optDouble("maxLat", 0.0),
                                minLng = rObj.optDouble("minLng", 0.0),
                                maxLng = rObj.optDouble("maxLng", 0.0),
                                importedAt = rObj.optLong("importedAt", System.currentTimeMillis()),
                                isActive = routeId == managedProject.primaryRouteId && managedProject.isActive,
                                localFilePath = restoredLocalPath
                            )
                            database.routeDao().insertRoute(entity)
                            restoredRoutesCount++
                        }
                    }
                }

                // Restore Calibrations strictly scoped to this project (preserving original vs corrected values!)
                val restoredProjectCalibrations = linkedMapOf<String, KmzManualCalibration>()
                val calBytes = readDecryptedBytes("$pPrefix/Calibration_History/calibrations.json")
                if (calBytes != null) {
                    val calObj = JSONObject(String(calBytes, Charsets.UTF_8)).optJSONObject("calibrations")
                    if (calObj != null) {
                        val keys = calObj.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val parsed = KmzManualCalibration.fromJson(calObj.optJSONObject(key))
                            if (parsed != null) {
                                val scoped = parsed.copy(projectId = managedProject.id)
                                restoredProjectCalibrations[key] = scoped
                                preferencesManager.saveKmzCalibration(scoped)
                                restoredCalibrationsCount++
                            }
                        }
                    }
                }
                val finalProject = managedProject.copy(
                    calibrations = if (restoredProjectCalibrations.isNotEmpty()) restoredProjectCalibrations else managedProject.calibrations
                )
                existingProjectsById[finalProject.id] = finalProject
                restoredProjectIds += finalProject.id

                // Ensure matching HighwayProjectEntity exists in Room
                database.highwayProjectDao().insertProject(
                    HighwayProjectEntity(
                        id = finalProject.id,
                        name = finalProject.name,
                        clientName = finalProject.client,
                        contractorName = finalProject.contractor,
                        startChainage = finalProject.startChainage,
                        endChainage = finalProject.endChainage,
                        createdAt = finalProject.createdAtMs
                    )
                )

                // Restore Project Gallery (preserving exact original quality & EXIF bytes!)
                if (selection.restoreGallery) {
                    val galleryBytes = readDecryptedBytes("$pPrefix/Gallery/gallery_index.json")
                    if (galleryBytes != null) {
                        val items = JSONObject(String(galleryBytes, Charsets.UTF_8)).optJSONArray("items")
                        if (items != null) {
                            val projMediaDir = File(restoredGalleryDir, BackupSecurityUtils.sanitizeFolderSegment(finalProject.id, "project")).apply { mkdirs() }
                            for (i in 0 until items.length()) {
                                val pObj = items.optJSONObject(i) ?: continue
                                val mediaRelPath = pObj.optString("mediaZipPath", "")
                                val thumbRelPath = pObj.optString("thumbZipPath", "")
                                val fileName = BackupSecurityUtils.sanitizeFolderSegment(
                                    pObj.optString("fileName", "media_$i.jpg"),
                                    "media_$i.jpg"
                                )
                                val destMediaFile = File(projMediaDir, fileName)
                                val restoredPath = if (mediaRelPath.isNotBlank() && copyDecryptedTo(mediaRelPath, destMediaFile)) {
                                    notifyMediaScanner(destMediaFile)
                                    destMediaFile.absolutePath
                                } else {
                                    pObj.optString("filePath", destMediaFile.absolutePath)
                                }
                                var restoredThumbPath: String? = null
                                if (thumbRelPath.isNotBlank()) {
                                    val thumbDest = File(projMediaDir, "thumb_$fileName")
                                    if (copyDecryptedTo(thumbRelPath, thumbDest)) {
                                        restoredThumbPath = thumbDest.absolutePath
                                    }
                                }
                                val entity = ProjectPackageRecordCodec.photoFromJson(
                                    obj = pObj,
                                    targetProjectName = finalProject.name,
                                    targetLocation = finalProject.location,
                                    restoredFilePath = restoredPath
                                ).copy(
                                    thumbnailPath = restoredThumbPath ?: pObj.optString("thumbnailPath", "").ifBlank { null }
                                )
                                if (!existingPhotosByPath.containsKey(entity.filePath)) {
                                    database.photoRecordDao().insertPhoto(entity)
                                    existingPhotosByPath[entity.filePath] = entity
                                    restoredGalleryCount++
                                }
                            }
                        }
                    }
                }

                // Restore Survey_DPR bundle (Surveys, Activities, QC, DPR + PDFs)
                val surveyDprBytes = readDecryptedBytes("$pPrefix/Survey_DPR/survey_dpr_bundle.json")
                if (surveyDprBytes != null) {
                    val bundle = JSONObject(String(surveyDprBytes, Charsets.UTF_8))
                    bundle.optJSONArray("surveys")?.let { sArr ->
                        for (i in 0 until sArr.length()) {
                            val decoded = ProjectPackageRecordCodec.surveyBundleFromJson(
                                obj = sArr.optJSONObject(i) ?: continue,
                                targetProjectName = finalProject.name
                            ) ?: continue
                            database.surveyDao().insertSession(decoded.session)
                            database.surveyDao().deletePointsForSession(decoded.session.id)
                            if (decoded.points.isNotEmpty()) database.surveyDao().insertPoints(decoded.points)
                            decoded.markers.forEach { database.surveyDao().insertMarker(it) }
                            decoded.calibrations.forEach { database.surveyDao().insertCalibration(it) }
                            restoredSurveyCount++
                        }
                    }
                    bundle.optJSONArray("activities")?.let { aArr ->
                        for (i in 0 until aArr.length()) {
                            val aObj = aArr.optJSONObject(i) ?: continue
                            val entity = ProjectPackageRecordCodec.activityFromJson(aObj, finalProject.id, finalProject.name)
                            database.smartActivityDao().insertActivity(entity)
                            restoredActivitiesCount++
                        }
                    }
                    bundle.optJSONArray("qcRecords")?.let { qArr ->
                        for (i in 0 until qArr.length()) {
                            val qObj = qArr.optJSONObject(i) ?: continue
                            val entity = ProjectPackageRecordCodec.qcFromJson(qObj, finalProject.id)
                            database.qcRecordDao().insertQcRecord(entity)
                            restoredQcCount++
                        }
                    }
                    bundle.optJSONArray("dprReports")?.let { dArr ->
                        for (i in 0 until dArr.length()) {
                            val dObj = dArr.optJSONObject(i) ?: continue
                            val attachRel = dObj.optString("attachmentZipPath", "")
                            var restoredPdfPath = dObj.optString("pdfFilePath", "")
                            if (attachRel.isNotBlank()) {
                                val pdfName = BackupSecurityUtils.sanitizeFolderSegment(File(attachRel).name, "dpr_$i.pdf")
                                val pdfDest = File(restoredDprDir, "${finalProject.id}_$pdfName")
                                if (copyDecryptedTo(attachRel, pdfDest)) {
                                    restoredPdfPath = pdfDest.absolutePath
                                }
                            }
                            val entity = ProjectPackageRecordCodec.dprFromJson(dObj, finalProject.id, finalProject.name, restoredPdfPath)
                            database.dailyReportRecordDao().insertReport(entity)
                            restoredDprCount++
                        }
                    }
                }
            }

            // Commit restored projects into CentralizedProjectRepository preserving exact Project IDs
            if (existingProjectsById.isNotEmpty()) {
                projectRepository.restoreSnapshot(existingProjectsById.values.toList())
            }

            // 2. Restore App Settings, Global Chainage Corrections, Scanned Documents, Unassigned Gallery
            var restoredSettingsCount = 0
            if (selection.restoreAppSettings) {
                onProgress(UnifiedBackupProgress(true, "Restoring App Settings", "Applying saved preferences and custom assets...", 0.72f))
                val settingsZipBytes = readDecryptedBytes("App_Settings/settings_package.zip")
                if (settingsZipBytes != null) {
                    val tempSettingsZip = File(context.cacheDir, "restore_settings_${System.currentTimeMillis()}.zip")
                    try {
                        tempSettingsZip.writeBytes(settingsZipBytes)
                        val preview = settingsBackupManager.inspectBackupFile(tempSettingsZip)
                        val settingsReport = settingsBackupManager.restoreFromPreview(preview, RestoreMode.COMPLETE, emptySet())
                        if (settingsReport.success) {
                            restoredSettingsCount = settingsReport.restoredSettingsCount
                        } else {
                            warnings += "Settings restore warning: ${settingsReport.errorMessage ?: "partial"}"
                        }
                    } finally {
                        tempSettingsZip.delete()
                    }
                }
            }

            // Restore Unassigned Gallery if restoreAll & restoreGallery
            if (selection.restoreAll && selection.restoreGallery) {
                val unassignedBytes = readDecryptedBytes("App_Settings/unassigned_gallery.json")
                if (unassignedBytes != null) {
                    val arr = JSONObject(String(unassignedBytes, Charsets.UTF_8)).optJSONArray("items")
                    if (arr != null) {
                        val unassignedDir = File(restoredGalleryDir, "General").apply { mkdirs() }
                        for (i in 0 until arr.length()) {
                            val pObj = arr.optJSONObject(i) ?: continue
                            val mediaRel = pObj.optString("mediaZipPath", "")
                            val fileName = BackupSecurityUtils.sanitizeFolderSegment(pObj.optString("fileName", "photo_$i.jpg"), "photo_$i.jpg")
                            val dest = File(unassignedDir, fileName)
                            val restoredPath = if (mediaRel.isNotBlank() && copyDecryptedTo(mediaRel, dest)) {
                                notifyMediaScanner(dest)
                                dest.absolutePath
                            } else {
                                pObj.optString("filePath", dest.absolutePath)
                            }
                            val entity = ProjectPackageRecordCodec.photoFromJson(
                                obj = pObj,
                                targetProjectName = pObj.optString("highwayId", ""),
                                targetLocation = pObj.optString("packageSection", ""),
                                restoredFilePath = restoredPath
                            )
                            if (!existingPhotosByPath.containsKey(entity.filePath)) {
                                database.photoRecordDao().insertPhoto(entity)
                                existingPhotosByPath[entity.filePath] = entity
                                restoredGalleryCount++
                            }
                        }
                    }
                }
            }

            // Restore Global Chainage Corrections
            var restoredGlobalCorrCount = 0
            if (selection.restoreGlobalCorrections) {
                val corrBytes = readDecryptedBytes("App_Settings/Global_Chainage/conversion_history.json")
                if (corrBytes != null) {
                    val target = File(context.filesDir, "global_chainage_converter/conversion_history.json")
                    target.parentFile?.mkdirs()
                    target.writeBytes(corrBytes)
                    restoredGlobalCorrCount = globalCorrectionRepo.loadHistory().size
                }
                manifest.files.filter { it.relativePath.startsWith("App_Settings/Global_Chainage/exports/") }.forEach { entry ->
                    val name = BackupSecurityUtils.sanitizeFolderSegment(File(entry.relativePath).name, "export.kmz")
                    val dest = File(context.filesDir, "global_chainage_converter/exports/$name")
                    copyDecryptedTo(entry.relativePath, dest)
                }
            }

            // Restore Scanned Documents
            var restoredScannedDocsCount = 0
            if (selection.restoreScannedDocuments) {
                val scannedEntries = manifest.files.filter { it.relativePath.startsWith("App_Settings/Scanned_Documents/") }
                val scannedRoot = File(context.filesDir, "scanned_documents").apply { mkdirs() }
                scannedEntries.forEach { entry ->
                    val sub = entry.relativePath.removePrefix("App_Settings/Scanned_Documents/")
                    val dest = BackupSecurityUtils.resolveSafelyUnder(scannedRoot, sub)
                    copyDecryptedTo(entry.relativePath, dest)
                }
                if (scannedEntries.isNotEmpty()) {
                    restoredScannedDocsCount = scannedDocumentRepo.loadAll().size
                }
            }

            // 3. Restore Dynamic Stable/Beta Update Preferences (NEVER downgrading installed APK!)
            var restoredChannel: String? = null
            if (selection.restoreUpdatePreferences) {
                onProgress(UnifiedBackupProgress(true, "Restoring Update Preferences", "Restoring Stable/Beta channel configuration...", 0.86f))
                val updateBytes = readDecryptedBytes("Update_Config/update_config.json")
                if (updateBytes != null) {
                    val uObj = JSONObject(String(updateBytes, Charsets.UTF_8))
                    val savedChannel = uObj.optString("preferredUpdateChannel", "").trim().lowercase(Locale.US)
                    if (savedChannel == "stable" || savedChannel == "beta") {
                        restoredChannel = savedChannel
                        context.getSharedPreferences(UPDATE_CHECK_PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_PREFERRED_CHANNEL, savedChannel)
                            .apply()
                        configStore.updateConfig { it.copy(preferredUpdateChannel = savedChannel) }
                    }
                }
            }

            // Ensure active project's primary route is synced to PreferencesManager
            projectRepository.activeProject.value?.let { activeProj ->
                activeProj.primaryRouteId?.takeIf { it.isNotBlank() }?.let { rId ->
                    preferencesManager.setActiveRouteId(rId)
                }
            }

            // 4. Post-Restore Integrity Validation
            onProgress(UnifiedBackupProgress(true, "Verifying Restored Data", "Validating project IDs, alignments, and chainage integrity...", 0.94f))
            val liveProjects = projectRepository.snapshotAll()
            val liveRoutes = database.routeDao().getAllRoutes().first()
            val livePhotos = database.photoRecordDao().getAllPhotosList()
            val liveActivities = database.smartActivityDao().getAllActivities().first()
            val liveQc = database.qcRecordDao().getAllQcRecords().first()
            val liveDpr = database.dailyReportRecordDao().getAllReports().first()

            val postIntegrity = ProjectBackupIntegrityValidator.validateLiveProjectIntegrity(
                projects = liveProjects,
                routes = liveRoutes,
                photos = livePhotos,
                activities = liveActivities,
                qcRecords = liveQc,
                reports = liveDpr
            )

            val summaryMsg = "Restored ${restoredProjectIds.size} project(s), $restoredRoutesCount route(s), $restoredGalleryCount media item(s)"
            configStore.recordStatusMessage(summaryMsg)
            configStore.setFreshInstallRecoveryDismissed(true)
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "RESTORE",
                    success = true,
                    summary = summaryMsg,
                    details = "Snapshot ${manifest.snapshotId} | Calibrations: $restoredCalibrationsCount | Integrity valid: ${postIntegrity.isValid}"
                )
            )
            onProgress(UnifiedBackupProgress(false, "Restore Complete", summaryMsg, 1f))

            UnifiedRestoreReport(
                success = true,
                snapshotId = manifest.snapshotId,
                restoredProjectIds = restoredProjectIds,
                restoredRoutesCount = restoredRoutesCount,
                restoredCalibrationsCount = restoredCalibrationsCount,
                restoredGalleryCount = restoredGalleryCount,
                restoredSurveySessionsCount = restoredSurveyCount,
                restoredDprReportsCount = restoredDprCount,
                restoredActivitiesCount = restoredActivitiesCount,
                restoredQcRecordsCount = restoredQcCount,
                restoredScannedDocumentsCount = restoredScannedDocsCount,
                restoredGlobalCorrectionsCount = restoredGlobalCorrCount,
                restoredSettingsCount = restoredSettingsCount,
                restoredUpdateChannel = restoredChannel,
                postRestoreIntegrity = postIntegrity,
                warnings = warnings
            )
        } catch (e: Throwable) {
            val err = e.message ?: "Unexpected error while restoring backup."
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "RESTORE",
                    success = false,
                    summary = "Restore failed",
                    details = err
                )
            )
            onProgress(UnifiedBackupProgress(false, "Restore Failed", err, 0f))
            UnifiedRestoreReport(
                success = false,
                snapshotId = manifest.snapshotId,
                warnings = warnings,
                errorMessage = err
            )
        }
    }

    private fun resolveRestoredGalleryDirectory(): File {
        val extPics = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        if (extPics != null) {
            val dir = File(extPics, "CTECS_Restored")
            if (dir.exists() || dir.mkdirs()) return dir
        }
        return File(context.filesDir, "CTECS_Restored_Gallery").apply { mkdirs() }
    }

    private fun notifyMediaScanner(file: File) {
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
        }
    }
}
