package com.example.backup

import android.content.Context
import android.net.Uri
import com.example.BuildConfig
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.RouteEntity
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.parser.KmzParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class ProjectImportConflictMode {
    IMPORT_AS_NEW,
    UPDATE_EXISTING
}

data class ProjectPackageCounts(
    val alignments: Int = 0,
    val routes: Int = 0,
    val calibrations: Int = 0,
    val surveys: Int = 0,
    val dprReports: Int = 0,
    val activities: Int = 0,
    val qcRecords: Int = 0,
    val photos: Int = 0,
    val links: Int = 0,
    val attachments: Int = 0
) {
    val totalRecords: Int get() = surveys + dprReports + activities + qcRecords + photos
}

data class ProjectExportReport(
    val projectId: String,
    val projectName: String,
    val exportVersion: String,
    val exportedAtMs: Long,
    val fileName: String,
    val totalBytes: Long,
    val counts: ProjectPackageCounts,
    val entryChecksumsCount: Int,
    val warnings: List<String> = emptyList()
)

data class ProjectImportPreview(
    val sourceLabel: String,
    val formatVersion: String,
    val exportedAtMs: Long,
    val projectId: String,
    val projectCode: String,
    val projectName: String,
    val highwayName: String,
    val location: String,
    val counts: ProjectPackageCounts,
    val isValidFormat: Boolean,
    val checksumsVerified: Boolean,
    val kmzFilesValidated: Boolean,
    val hasProjectIdConflict: Boolean,
    val existingConflictingProjectName: String? = null,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    internal val rawPackageBytes: ByteArray = ByteArray(0)
) {
    val canImport: Boolean get() = isValidFormat && checksumsVerified && kmzFilesValidated && errors.isEmpty()
}

data class ProjectImportReport(
    val success: Boolean,
    val restoredProjectId: String,
    val restoredProjectName: String,
    val conflictModeUsed: ProjectImportConflictMode,
    val restoredCounts: ProjectPackageCounts,
    val skippedDuplicates: Int = 0,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null
)

/**
 * Handles complete ZIP-based project backup & restore strictly scoped to a single [ManagedProject].
 */
class ProjectPackageBackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val projectRepository: CentralizedProjectRepository
) {
    companion object {
        const val FORMAT_VERSION = "2.0"
        private const val ENTRY_MANIFEST = "manifest.json"
        private const val ENTRY_PROJECT = "project.json"
        private const val ENTRY_ROUTES_META = "alignments/routes_meta.json"
        private const val ENTRY_ACTIVITIES = "records/activities.json"
        private const val ENTRY_DPR = "records/dpr_reports.json"
        private const val ENTRY_QC = "records/qc_records.json"
        private const val ENTRY_SURVEYS = "records/surveys.json"
        private const val ENTRY_PHOTOS = "records/photos.json"
    }

    fun buildDefaultExportFileName(project: ManagedProject): String {
        val safeName = project.name.trim()
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .ifBlank { project.id }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return "CTECS_Project_${safeName}_$stamp.zip"
    }

    suspend fun exportProjectToUri(
        projectId: String,
        outputUri: Uri,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<ProjectExportReport> = withContext(Dispatchers.IO) {
        runCatching {
            val out = context.contentResolver.openOutputStream(outputUri)
                ?: throw IllegalStateException("Cannot open destination file for writing")
            out.use { stream ->
                val project = projectRepository.getProjectById(projectId)
                    ?: throw IllegalArgumentException("Project not found: $projectId")
                val fileName = buildDefaultExportFileName(project)
                exportProjectToStream(projectId, stream, fileName, onProgress).getOrThrow()
            }
        }
    }

    suspend fun exportProjectToFile(
        projectId: String,
        targetFile: File,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<ProjectExportReport> = withContext(Dispatchers.IO) {
        runCatching {
            targetFile.parentFile?.mkdirs()
            FileOutputStream(targetFile).use { fos ->
                exportProjectToStream(projectId, fos, targetFile.name, onProgress).getOrThrow()
            }
        }
    }

    suspend fun exportProjectToStream(
        projectId: String,
        outputStream: OutputStream,
        fileName: String,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<ProjectExportReport> = withContext(Dispatchers.IO) {
        runCatching {
            val project = projectRepository.getProjectById(projectId)
                ?: throw IllegalArgumentException("Selected project does not exist.")

            val now = System.currentTimeMillis()
            val warnings = mutableListOf<String>()
            val entries = linkedMapOf<String, ByteArray>()

            onProgress(0.10f, "Collecting project configuration & calibrations...")
            entries[ENTRY_PROJECT] = project.copy(lastExportedAtMs = now).toJson().toString(2).toByteArray(Charsets.UTF_8)

            // 1. Alignments & original KMZ/KML files
            onProgress(0.25f, "Packaging KMZ/KML alignment files...")
            val allRoutes = db.routeDao().getAllRoutes().first()
            val projectRoutes = allRoutes.filter { it.id in project.associatedRouteIds }
            val routesMetaArr = JSONArray()
            var alignmentFilesCount = 0
            projectRoutes.forEach { entity ->
                val sourceFile = entity.localFilePath?.let { File(it) }
                if (sourceFile != null && sourceFile.exists() && sourceFile.isFile && sourceFile.canRead()) {
                    val safeFile = entity.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "alignment.kmz" }
                    val zipPath = "alignments/files/${entity.id}__$safeFile"
                    entries[zipPath] = sourceFile.readBytes()
                    routesMetaArr.put(ProjectPackageRecordCodec.routeEntityToJson(entity, zipPath))
                    alignmentFilesCount++
                } else {
                    warnings.add("KMZ/KML source file missing for alignment '${entity.name}' (${entity.fileName}).")
                    routesMetaArr.put(ProjectPackageRecordCodec.routeEntityToJson(entity, null))
                }
            }
            entries[ENTRY_ROUTES_META] = routesMetaArr.toString(2).toByteArray(Charsets.UTF_8)

            // 2. Site Progress / Smart Activities
            onProgress(0.40f, "Exporting site progress & activities...")
            val activities = db.smartActivityDao().getAllActivities().first().filter {
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                    ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
            }
            val actArr = JSONArray()
            activities.forEach { actArr.put(ProjectPackageRecordCodec.activityToJson(it)) }
            entries[ENTRY_ACTIVITIES] = actArr.toString(2).toByteArray(Charsets.UTF_8)

            // 3. DPR Reports & PDF attachments
            onProgress(0.52f, "Exporting DPR reports & attachments...")
            val dprReports = db.dailyReportRecordDao().getAllReports().first().filter {
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                    ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
            }
            val dprArr = JSONArray()
            var attachmentCount = 0
            dprReports.forEachIndexed { idx, rep ->
                var zipPath: String? = null
                if (rep.pdfFilePath.isNotBlank()) {
                    val pdf = File(rep.pdfFilePath)
                    if (pdf.exists() && pdf.isFile && pdf.canRead()) {
                        val safePdf = pdf.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        zipPath = "attachments/dpr/${idx}_$safePdf"
                        entries[zipPath] = pdf.readBytes()
                        attachmentCount++
                    } else {
                        warnings.add("DPR PDF attachment missing on device: ${rep.reportDate} (${pdf.name}).")
                    }
                }
                dprArr.put(ProjectPackageRecordCodec.dprToJson(rep, zipPath))
            }
            entries[ENTRY_DPR] = dprArr.toString(2).toByteArray(Charsets.UTF_8)

            // 4. Quality Control records
            onProgress(0.64f, "Exporting quality control records...")
            val qcRecords = db.qcRecordDao().getAllQcRecords().first().filter {
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId)
            }
            val qcArr = JSONArray()
            qcRecords.forEach { qcArr.put(ProjectPackageRecordCodec.qcToJson(it)) }
            entries[ENTRY_QC] = qcArr.toString(2).toByteArray(Charsets.UTF_8)

            // 5. Survey sessions (+ points, markers, calibrations)
            onProgress(0.75f, "Exporting survey sessions...")
            val surveySessions = db.surveyDao().getAllSessions().first().filter {
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName) ||
                    ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayName)
            }
            val surveysArr = JSONArray()
            surveySessions.forEach { session ->
                val pts = db.surveyDao().getPointsForSessionSync(session.id)
                val mks = db.surveyDao().getMarkersForSessionSync(session.id)
                val cals = db.surveyDao().getCalibrationsForSession(session.id)
                surveysArr.put(ProjectPackageRecordCodec.surveyBundleToJson(session, pts, mks, cals))
            }
            entries[ENTRY_SURVEYS] = surveysArr.toString(2).toByteArray(Charsets.UTF_8)

            // 6. Project Photos & media files
            onProgress(0.86f, "Packaging project photos & media...")
            val photos = db.photoRecordDao().getAllPhotosList().filter {
                ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayId)
            }
            val photosArr = JSONArray()
            photos.forEachIndexed { idx, photo ->
                var mediaZipPath: String? = null
                if (photo.filePath.isNotBlank() && !photo.filePath.startsWith("content://")) {
                    val imgFile = File(photo.filePath)
                    if (imgFile.exists() && imgFile.isFile && imgFile.canRead()) {
                        val safePhoto = photo.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "photo_$idx.jpg" }
                        mediaZipPath = "media/photos/${idx}_$safePhoto"
                        entries[mediaZipPath] = imgFile.readBytes()
                        attachmentCount++
                    } else {
                        warnings.add("Photo media file unreadable or deleted externally: ${photo.fileName}")
                    }
                } else if (photo.filePath.startsWith("content://")) {
                    val uriBytes = runCatching {
                        context.contentResolver.openInputStream(Uri.parse(photo.filePath))?.use { it.readBytes() }
                    }.getOrNull()
                    if (uriBytes != null && uriBytes.isNotEmpty()) {
                        val safePhoto = photo.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "photo_$idx.jpg" }
                        mediaZipPath = "media/photos/${idx}_$safePhoto"
                        entries[mediaZipPath] = uriBytes
                        attachmentCount++
                    } else {
                        warnings.add("Photo content URI inaccessible during export: ${photo.fileName}")
                    }
                }
                photosArr.put(ProjectPackageRecordCodec.photoToJson(photo, mediaZipPath))
            }
            entries[ENTRY_PHOTOS] = photosArr.toString(2).toByteArray(Charsets.UTF_8)

            // 7. Build Manifest with SHA-256 Checksums for EVERY entry
            onProgress(0.94f, "Computing SHA-256 integrity checksums...")
            val counts = ProjectPackageCounts(
                alignments = alignmentFilesCount,
                routes = project.savedRoutes.size,
                calibrations = project.calibrations.size,
                surveys = surveySessions.size,
                dprReports = dprReports.size,
                activities = activities.size,
                qcRecords = qcRecords.size,
                photos = photos.size,
                links = project.relatedLinks.size,
                attachments = attachmentCount
            )
            val checksumsObj = JSONObject()
            entries.forEach { (path, bytes) ->
                checksumsObj.put(path, ProjectPackageRecordCodec.sha256Hex(bytes))
            }
            val manifest = JSONObject().apply {
                put("packageType", "CTECS_PROJECT_BACKUP")
                put("formatVersion", FORMAT_VERSION)
                put("appVersion", BuildConfig.VERSION_NAME)
                put("exportedAtMs", now)
                put("projectId", project.id)
                put("projectCode", project.projectCode)
                put("projectName", project.name)
                put("counts", JSONObject().apply {
                    put("alignments", counts.alignments)
                    put("routes", counts.routes)
                    put("calibrations", counts.calibrations)
                    put("surveys", counts.surveys)
                    put("dprReports", counts.dprReports)
                    put("activities", counts.activities)
                    put("qcRecords", counts.qcRecords)
                    put("photos", counts.photos)
                    put("links", counts.links)
                    put("attachments", counts.attachments)
                })
                put("checksums", checksumsObj)
                put("warnings", JSONArray(warnings))
            }
            val manifestBytes = manifest.toString(2).toByteArray(Charsets.UTF_8)

            // 8. Write ZIP archive cleanly
            val countingOut = ByteArrayOutputStream()
            ZipOutputStream(countingOut).use { zos ->
                zos.putNextEntry(ZipEntry(ENTRY_MANIFEST))
                zos.write(manifestBytes)
                zos.closeEntry()
                entries.forEach { (path, bytes) ->
                    zos.putNextEntry(ZipEntry(path))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
            val zipBytes = countingOut.toByteArray()
            outputStream.write(zipBytes)
            outputStream.flush()

            // Stamp lastExportedAtMs in centralized project repository
            projectRepository.updateProject(project.copy(lastExportedAtMs = now))
            onProgress(1.0f, "Export complete")

            ProjectExportReport(
                projectId = project.id,
                projectName = project.name,
                exportVersion = FORMAT_VERSION,
                exportedAtMs = now,
                fileName = fileName,
                totalBytes = zipBytes.size.toLong(),
                counts = counts,
                entryChecksumsCount = entries.size,
                warnings = warnings
            )
        }
    }

    suspend fun inspectProjectUri(uri: Uri, sourceLabel: String = "Selected Backup"): ProjectImportPreview =
        withContext(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                return@withContext ProjectImportPreview(
                    sourceLabel = sourceLabel,
                    formatVersion = "",
                    exportedAtMs = 0L,
                    projectId = "",
                    projectCode = "",
                    projectName = "",
                    highwayName = "",
                    location = "",
                    counts = ProjectPackageCounts(),
                    isValidFormat = false,
                    checksumsVerified = false,
                    kmzFilesValidated = false,
                    hasProjectIdConflict = false,
                    errors = listOf("Unable to read backup file or file is empty.")
                )
            }
            inspectProjectZipBytes(bytes, sourceLabel)
        }

    suspend fun inspectProjectZipBytes(bytes: ByteArray, sourceLabel: String): ProjectImportPreview =
        withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            val zipEntries = readAllZipEntries(bytes)

            if (zipEntries == null || zipEntries.isEmpty()) {
                return@withContext ProjectImportPreview(
                    sourceLabel = sourceLabel,
                    formatVersion = "",
                    exportedAtMs = 0L,
                    projectId = "",
                    projectCode = "",
                    projectName = "",
                    highwayName = "",
                    location = "",
                    counts = ProjectPackageCounts(),
                    isValidFormat = false,
                    checksumsVerified = false,
                    kmzFilesValidated = false,
                    hasProjectIdConflict = false,
                    errors = listOf("Invalid backup format: expected a CTECS Project ZIP package.")
                )
            }

            val manifestRaw = zipEntries[ENTRY_MANIFEST]?.toString(Charsets.UTF_8)
            val projectRaw = zipEntries[ENTRY_PROJECT]?.toString(Charsets.UTF_8)
            if (manifestRaw.isNullOrBlank() || projectRaw.isNullOrBlank()) {
                errors.add("Missing manifest.json or project.json inside backup package.")
                return@withContext ProjectImportPreview(
                    sourceLabel = sourceLabel,
                    formatVersion = "",
                    exportedAtMs = 0L,
                    projectId = "",
                    projectCode = "",
                    projectName = "",
                    highwayName = "",
                    location = "",
                    counts = ProjectPackageCounts(),
                    isValidFormat = false,
                    checksumsVerified = false,
                    kmzFilesValidated = false,
                    hasProjectIdConflict = false,
                    errors = errors
                )
            }

            val manifest = runCatching { JSONObject(manifestRaw) }.getOrNull()
            val project = runCatching { ManagedProject.fromJson(JSONObject(projectRaw)) }.getOrNull()
            if (manifest == null || project == null || manifest.optString("packageType") != "CTECS_PROJECT_BACKUP") {
                errors.add("Backup manifest or project structure is corrupted or unsupported.")
                return@withContext ProjectImportPreview(
                    sourceLabel = sourceLabel,
                    formatVersion = manifest?.optString("formatVersion").orEmpty(),
                    exportedAtMs = manifest?.optLong("exportedAtMs", 0L) ?: 0L,
                    projectId = project?.id.orEmpty(),
                    projectCode = project?.projectCode.orEmpty(),
                    projectName = project?.name.orEmpty(),
                    highwayName = project?.highwayName.orEmpty(),
                    location = project?.location.orEmpty(),
                    counts = ProjectPackageCounts(),
                    isValidFormat = false,
                    checksumsVerified = false,
                    kmzFilesValidated = false,
                    hasProjectIdConflict = false,
                    errors = errors
                )
            }

            // Verify SHA-256 checksums for every manifest entry
            var checksumsOk = true
            val checksumsObj = manifest.optJSONObject("checksums")
            if (checksumsObj == null || checksumsObj.length() == 0) {
                checksumsOk = false
                errors.add("Manifest is missing file integrity checksums.")
            } else {
                val keys = checksumsObj.keys()
                while (keys.hasNext()) {
                    val path = keys.next()
                    val expected = checksumsObj.optString(path, "")
                    val actualBytes = zipEntries[path]
                    if (actualBytes == null) {
                        checksumsOk = false
                        errors.add("Missing packaged file: $path")
                    } else {
                        val actual = ProjectPackageRecordCodec.sha256Hex(actualBytes)
                        if (!actual.equals(expected, ignoreCase = true)) {
                            checksumsOk = false
                            errors.add("Checksum mismatch for $path (file corrupted or modified).")
                        }
                    }
                }
            }

            // Validate bundled KMZ/KML files using KmzParser before allowing restore
            var kmzValid = true
            val routesMetaArr = zipEntries[ENTRY_ROUTES_META]?.let {
                runCatching { JSONArray(it.toString(Charsets.UTF_8)) }.getOrNull()
            } ?: JSONArray()
            var validAlignmentCount = 0
            val tempDir = File(context.cacheDir, "project_import_validate_${System.nanoTime()}").apply { mkdirs() }
            try {
                for (i in 0 until routesMetaArr.length()) {
                    val meta = routesMetaArr.optJSONObject(i) ?: continue
                    val zipPath = meta.optString("zipEntryPath", "")
                    val fileName = meta.optString("fileName", "alignment.kmz")
                    if (zipPath.isBlank()) {
                        warnings.add("Alignment '${meta.optString("name")}' has no embedded KMZ/KML binary.")
                        continue
                    }
                    val kmzBytes = zipEntries[zipPath]
                    if (kmzBytes == null || kmzBytes.isEmpty()) {
                        kmzValid = false
                        errors.add("Embedded alignment file missing: $fileName")
                        continue
                    }
                    val staging = File(tempDir, "${i}_${fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
                    staging.writeBytes(kmzBytes)
                    val parseResult = runCatching { KmzParser.parse(staging, fileName) }
                    if (parseResult.isFailure) {
                        kmzValid = false
                        errors.add("Invalid KMZ/KML file '$fileName': ${parseResult.exceptionOrNull()?.message}")
                    } else {
                        validAlignmentCount++
                    }
                }
            } finally {
                tempDir.deleteRecursively()
            }

            // Collect warnings recorded at export time
            manifest.optJSONArray("warnings")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").takeIf { it.isNotBlank() }?.let { warnings.add(it) }
                }
            }

            val countsObj = manifest.optJSONObject("counts")
            val counts = ProjectPackageCounts(
                alignments = validAlignmentCount,
                routes = countsObj?.optInt("routes", project.savedRoutes.size) ?: project.savedRoutes.size,
                calibrations = countsObj?.optInt("calibrations", project.calibrations.size) ?: project.calibrations.size,
                surveys = countsObj?.optInt("surveys", 0) ?: 0,
                dprReports = countsObj?.optInt("dprReports", 0) ?: 0,
                activities = countsObj?.optInt("activities", 0) ?: 0,
                qcRecords = countsObj?.optInt("qcRecords", 0) ?: 0,
                photos = countsObj?.optInt("photos", 0) ?: 0,
                links = countsObj?.optInt("links", project.relatedLinks.size) ?: project.relatedLinks.size,
                attachments = countsObj?.optInt("attachments", 0) ?: 0
            )

            val existingConflict = projectRepository.getProjectById(project.id)

            ProjectImportPreview(
                sourceLabel = sourceLabel,
                formatVersion = manifest.optString("formatVersion", "1.0"),
                exportedAtMs = manifest.optLong("exportedAtMs", 0L),
                projectId = project.id,
                projectCode = project.projectCode,
                projectName = project.name,
                highwayName = project.highwayName,
                location = project.location,
                counts = counts,
                isValidFormat = true,
                checksumsVerified = checksumsOk,
                kmzFilesValidated = kmzValid,
                hasProjectIdConflict = existingConflict != null,
                existingConflictingProjectName = existingConflict?.name,
                errors = errors,
                warnings = warnings,
                rawPackageBytes = bytes
            )
        }

    suspend fun importProjectFromPreview(
        preview: ProjectImportPreview,
        conflictMode: ProjectImportConflictMode,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): ProjectImportReport = withContext(Dispatchers.IO) {
        if (!preview.canImport || preview.rawPackageBytes.isEmpty()) {
            return@withContext ProjectImportReport(
                success = false,
                restoredProjectId = "",
                restoredProjectName = preview.projectName,
                conflictModeUsed = conflictMode,
                restoredCounts = ProjectPackageCounts(),
                errorMessage = preview.errors.firstOrNull() ?: "Backup failed validation and cannot be imported."
            )
        }

        val repoSnapshot = projectRepository.snapshotAll()
        val createdFiles = mutableListOf<File>()
        val warnings = mutableListOf<String>()
        var skippedDuplicates = 0

        try {
            onProgress(0.10f, "Extracting validated project backup...")
            val zipEntries = readAllZipEntries(preview.rawPackageBytes)
                ?: throw IllegalStateException("Could not extract ZIP entries.")
            val rawProject = ManagedProject.fromJson(JSONObject(zipEntries[ENTRY_PROJECT]!!.toString(Charsets.UTF_8)))
                ?: throw IllegalStateException("Project metadata invalid.")

            val isNewCopy = conflictMode == ProjectImportConflictMode.IMPORT_AS_NEW
            val idSuffix = if (isNewCopy) UUID.randomUUID().toString().take(6).uppercase() else ""
            val targetProjectId = if (isNewCopy && projectRepository.getProjectById(rawProject.id) != null) {
                ManagedProject.generateProjectId()
            } else if (isNewCopy) {
                if (projectRepository.getProjectById(rawProject.id) != null) ManagedProject.generateProjectId() else rawProject.id
            } else {
                rawProject.id
            }
            val targetProjectName = if (isNewCopy && projectRepository.getProjectById(rawProject.id) != null) {
                "${rawProject.name} (Imported)"
            } else {
                rawProject.name
            }

            // 1. Restore KMZ/KML alignment files & RouteEntity rows
            onProgress(0.28f, "Restoring KMZ/KML alignment files...")
            val routesDir = File(context.filesDir, "imported_routes").apply { mkdirs() }
            val routesMetaArr = zipEntries[ENTRY_ROUTES_META]?.let {
                runCatching { JSONArray(it.toString(Charsets.UTF_8)) }.getOrNull()
            } ?: JSONArray()

            val routeIdRemap = mutableMapOf<String, String>()
            val restoredRouteIds = mutableListOf<String>()
            var restoredAlignmentsCount = 0

            for (i in 0 until routesMetaArr.length()) {
                val meta = routesMetaArr.optJSONObject(i) ?: continue
                val origRouteId = meta.optString("id", "").ifBlank { continue }
                val fileName = meta.optString("fileName", "alignment.kmz")
                val zipPath = meta.optString("zipEntryPath", "")
                val kmzBytes = if (zipPath.isNotBlank()) zipEntries[zipPath] else null
                if (kmzBytes == null || kmzBytes.isEmpty()) {
                    warnings.add("Skipped alignment '${meta.optString("name")}' (no binary file in backup).")
                    continue
                }
                val newRouteId = if (isNewCopy) "${origRouteId}_$idSuffix" else origRouteId
                routeIdRemap[origRouteId] = newRouteId

                val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val targetFile = File(routesDir, "restored_${System.currentTimeMillis()}_${i}_$safeName")
                targetFile.writeBytes(kmzBytes)
                createdFiles.add(targetFile)

                val parsed = KmzParser.parse(targetFile, fileName)
                val entity = RouteEntity(
                    id = newRouteId,
                    name = meta.optString("name", parsed.name).ifBlank { parsed.name },
                    fileName = fileName,
                    markerCount = parsed.markers.size,
                    startChainageMetres = parsed.startChainage?.metres,
                    endChainageMetres = parsed.endChainage?.metres,
                    minLat = parsed.bounds.minLat,
                    maxLat = parsed.bounds.maxLat,
                    minLng = parsed.bounds.minLng,
                    maxLng = parsed.bounds.maxLng,
                    importedAt = meta.optLong("importedAt", System.currentTimeMillis()),
                    isActive = false,
                    localFilePath = targetFile.absolutePath
                )
                db.routeDao().insertRoute(entity)
                restoredRouteIds.add(newRouteId)
                restoredAlignmentsCount++
            }

            // 2. Remap calibrations & saved routes to target project & remapped route IDs
            onProgress(0.45f, "Restoring chainage calibration references & routes...")
            val remappedCalibrations = linkedMapOf<String, KmzManualCalibration>()
            rawProject.calibrations.forEach { (_, cal) ->
                val mappedRouteId = routeIdRemap[cal.routeId] ?: cal.routeId
                val updatedCal = cal.copy(routeId = mappedRouteId)
                val newKey = com.example.geo.KmzCalibrationEngine.recordStorageKey(updatedCal)
                remappedCalibrations[newKey] = updatedCal
            }

            val remappedSavedRoutes = rawProject.savedRoutes.map { sr ->
                sr.copy(
                    id = if (isNewCopy) "${sr.id}_$idSuffix" else sr.id,
                    projectId = targetProjectId,
                    associatedKmzRouteId = sr.associatedKmzRouteId?.let { routeIdRemap[it] ?: it }
                )
            }

            val remappedPrimaryRouteId = rawProject.primaryRouteId?.let { routeIdRemap[it] }
                ?: restoredRouteIds.firstOrNull()

            // 3. Restore Site Progress / Activities (deduplicated)
            onProgress(0.58f, "Restoring site progress & activities...")
            val existingActivities = db.smartActivityDao().getAllActivities().first()
                .filter { it.projectId == targetProjectId }
                .map { "${it.dateString}|${it.timestamp}|${it.activityLayer}|${it.fromChainage}|${it.toChainage}" }
                .toMutableSet()
            var restoredActivities = 0
            zipEntries[ENTRY_ACTIVITIES]?.let { bytes ->
                val arr = JSONArray(bytes.toString(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val entity = ProjectPackageRecordCodec.activityFromJson(item, targetProjectId, targetProjectName)
                    val key = "${entity.dateString}|${entity.timestamp}|${entity.activityLayer}|${entity.fromChainage}|${entity.toChainage}"
                    if (existingActivities.add(key)) {
                        db.smartActivityDao().insertActivity(entity)
                        restoredActivities++
                    } else {
                        skippedDuplicates++
                    }
                }
            }

            // 4. Restore DPR Reports & PDF attachments (deduplicated)
            onProgress(0.68f, "Restoring DPR reports & attachments...")
            val dprDir = File(context.filesDir, "restored_dpr_reports/$targetProjectId").apply { mkdirs() }
            val existingDprs = db.dailyReportRecordDao().getAllReports().first()
                .filter { it.projectId == targetProjectId }
                .map { "${it.reportDate}|${it.generatedTimestamp}" }
                .toMutableSet()
            var restoredDprs = 0
            var restoredAttachments = 0
            zipEntries[ENTRY_DPR]?.let { bytes ->
                val arr = JSONArray(bytes.toString(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val attZipPath = item.optString("attachmentZipPath", "")
                    var restoredPdfPath = ""
                    if (attZipPath.isNotBlank()) {
                        zipEntries[attZipPath]?.let { pdfBytes ->
                            val outPdf = File(dprDir, File(attZipPath).name)
                            outPdf.writeBytes(pdfBytes)
                            createdFiles.add(outPdf)
                            restoredPdfPath = outPdf.absolutePath
                            restoredAttachments++
                        }
                    }
                    val entity = ProjectPackageRecordCodec.dprFromJson(item, targetProjectId, targetProjectName, restoredPdfPath)
                    val key = "${entity.reportDate}|${entity.generatedTimestamp}"
                    if (existingDprs.add(key)) {
                        db.dailyReportRecordDao().insertReport(entity)
                        restoredDprs++
                    } else {
                        skippedDuplicates++
                    }
                }
            }

            // 5. Restore QC Records (deduplicated)
            onProgress(0.76f, "Restoring quality control records...")
            val existingQc = db.qcRecordDao().getAllQcRecords().first()
                .filter { it.projectId == targetProjectId }
                .map { "${it.type}|${it.timestamp}|${it.chainage}|${it.title}" }
                .toMutableSet()
            var restoredQc = 0
            zipEntries[ENTRY_QC]?.let { bytes ->
                val arr = JSONArray(bytes.toString(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val entity = ProjectPackageRecordCodec.qcFromJson(item, targetProjectId)
                    val key = "${entity.type}|${entity.timestamp}|${entity.chainage}|${entity.title}"
                    if (existingQc.add(key)) {
                        db.qcRecordDao().insertQcRecord(entity)
                        restoredQc++
                    } else {
                        skippedDuplicates++
                    }
                }
            }

            // 6. Restore Survey Sessions (deduplicated)
            onProgress(0.84f, "Restoring survey sessions...")
            var restoredSurveys = 0
            zipEntries[ENTRY_SURVEYS]?.let { bytes ->
                val arr = JSONArray(bytes.toString(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val decoded = ProjectPackageRecordCodec.surveyBundleFromJson(
                        obj = item,
                        targetProjectName = targetProjectName,
                        sessionIdSuffix = if (isNewCopy) idSuffix else ""
                    ) ?: continue
                    val existing = db.surveyDao().getSessionById(decoded.session.id)
                    if (existing != null && conflictMode == ProjectImportConflictMode.IMPORT_AS_NEW) {
                        skippedDuplicates++
                        continue
                    }
                    db.surveyDao().insertSession(decoded.session)
                    db.surveyDao().deletePointsForSession(decoded.session.id)
                    if (decoded.points.isNotEmpty()) db.surveyDao().insertPoints(decoded.points)
                    db.surveyDao().deleteMarkersForSession(decoded.session.id)
                    decoded.markers.forEach { db.surveyDao().insertMarker(it) }
                    db.surveyDao().deleteCalibrationsForSession(decoded.session.id)
                    decoded.calibrations.forEach { db.surveyDao().insertCalibration(it) }
                    restoredSurveys++
                }
            }

            // 7. Restore Photos & media files (deduplicated)
            onProgress(0.92f, "Restoring project photos & media...")
            val mediaDir = File(context.filesDir, "restored_project_media/$targetProjectId").apply { mkdirs() }
            val existingPhotos = db.photoRecordDao().getAllPhotosList()
                .filter { it.highwayId.equals(targetProjectName, ignoreCase = true) }
                .map { "${it.fileName}|${it.timestamp}" }
                .toMutableSet()
            var restoredPhotos = 0
            zipEntries[ENTRY_PHOTOS]?.let { bytes ->
                val arr = JSONArray(bytes.toString(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val mediaZipPath = item.optString("mediaZipPath", "")
                    var restoredFilePath = item.optString("filePath", "")
                    if (mediaZipPath.isNotBlank()) {
                        zipEntries[mediaZipPath]?.let { imgBytes ->
                            val outFile = File(mediaDir, File(mediaZipPath).name)
                            outFile.writeBytes(imgBytes)
                            createdFiles.add(outFile)
                            restoredFilePath = outFile.absolutePath
                            restoredAttachments++
                        }
                    }
                    val entity = ProjectPackageRecordCodec.photoFromJson(
                        obj = item,
                        targetProjectName = targetProjectName,
                        targetLocation = rawProject.location,
                        restoredFilePath = restoredFilePath
                    )
                    val key = "${entity.fileName}|${entity.timestamp}"
                    if (existingPhotos.add(key)) {
                        db.photoRecordDao().insertPhoto(entity)
                        restoredPhotos++
                    } else {
                        skippedDuplicates++
                    }
                }
            }

            // 8. Save restored ManagedProject (never auto-activating during import!)
            onProgress(0.98f, "Finalizing project registration...")
            val existingProject = projectRepository.getProjectById(targetProjectId)
            val finalProject = rawProject.copy(
                id = targetProjectId,
                name = targetProjectName,
                isActive = existingProject?.isActive ?: false,
                isArchived = false,
                associatedRouteIds = restoredRouteIds,
                primaryRouteId = remappedPrimaryRouteId,
                calibrations = remappedCalibrations,
                savedRoutes = remappedSavedRoutes,
                lastImportedAtMs = System.currentTimeMillis(),
                lastAccessedAtMs = System.currentTimeMillis()
            )
            if (existingProject != null && conflictMode == ProjectImportConflictMode.UPDATE_EXISTING) {
                projectRepository.updateProject(finalProject)
            } else {
                projectRepository.createProject(finalProject, activateImmediately = false)
            }

            onProgress(1.0f, "Import complete")
            ProjectImportReport(
                success = true,
                restoredProjectId = finalProject.id,
                restoredProjectName = finalProject.name,
                conflictModeUsed = conflictMode,
                restoredCounts = ProjectPackageCounts(
                    alignments = restoredAlignmentsCount,
                    routes = remappedSavedRoutes.size,
                    calibrations = remappedCalibrations.size,
                    surveys = restoredSurveys,
                    dprReports = restoredDprs,
                    activities = restoredActivities,
                    qcRecords = restoredQc,
                    photos = restoredPhotos,
                    links = finalProject.relatedLinks.size,
                    attachments = restoredAttachments
                ),
                skippedDuplicates = skippedDuplicates,
                warnings = warnings
            )
        } catch (e: Exception) {
            // Rollback on failure: restore repository snapshot & delete staged files
            projectRepository.restoreSnapshot(repoSnapshot)
            createdFiles.forEach { runCatching { it.delete() } }
            ProjectImportReport(
                success = false,
                restoredProjectId = "",
                restoredProjectName = preview.projectName,
                conflictModeUsed = conflictMode,
                restoredCounts = ProjectPackageCounts(),
                errorMessage = "Import failed and rolled back safely: ${e.message}"
            )
        }
    }

    private fun readAllZipEntries(bytes: ByteArray): Map<String, ByteArray>? {
        return runCatching {
            val map = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.replace("\\", "/").trimStart('/')
                        if (!name.contains("..")) {
                            map[name] = zis.readBytes()
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            map
        }.getOrNull()
    }
}
