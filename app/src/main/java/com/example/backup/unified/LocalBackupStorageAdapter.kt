package com.example.backup.unified

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Manages local shared storage (`Documents/CTECS/Backup/`) and custom SAF folders
 * (`OpenDocumentTree`) for CTECS Unified Backup snapshots.
 *
 * Key guarantees:
 * - Default directory lives in shared external storage (`Documents/CTECS/Backup/`) so verified
 *   backups survive app uninstallation and remain discoverable after reinstallation.
 * - Uses atomic staging (`staging_<id>` -> verify -> atomic rename to `<id>`) so an interrupted
 *   or failed backup NEVER overwrites or corrupts the last valid backup.
 * - Implements Automatic Local Retention (Keep Latest 3 by default):
 *   - Runs ONLY AFTER a new backup is verified.
 *   - Promotes any incremental blob referenced by retained snapshots BEFORE deleting older snapshots.
 *   - NEVER deletes original Gallery/KMZ/project files and NEVER touches cloud backups.
 */
class LocalBackupStorageAdapter(
    private val context: Context,
    private val overrideRootDir: File? = null
) {
    companion object {
        const val DEFAULT_DISPLAY_PATH = "Documents/CTECS/Backup"
        const val STAGING_PREFIX = "staging_"
        private const val ZIP_ARCHIVE_EXTENSION = ".ctecsbak.zip"
    }

    /**
     * Resolves the writable local backup root directory.
     * Prefers `Documents/CTECS/Backup` (survives uninstall). Falls back gracefully to external
     * app documents directory if scoped storage blocks direct write to public Documents.
     */
    fun resolveLocalBackupRoot(): File {
        if (overrideRootDir != null) {
            overrideRootDir.mkdirs()
            return overrideRootDir
        }
        val publicDocs = try {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        } catch (_: Throwable) {
            null
        }
        if (publicDocs != null) {
            val sharedDir = File(publicDocs, "CTECS/Backup")
            if (ensureWritableDirectory(sharedDir)) {
                return sharedDir
            }
        }
        val externalAppDocs = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
        if (externalAppDocs != null) {
            val fallbackDir = File(externalAppDocs, "CTECS/Backup")
            if (ensureWritableDirectory(fallbackDir)) {
                return fallbackDir
            }
        }
        return File(context.filesDir, "CTECS_Backup_Local").apply { mkdirs() }
    }

    /**
     * Returns all candidate local directories to scan during fresh-install recovery.
     */
    fun resolveRecoveryScanRoots(): List<File> {
        val roots = linkedSetOf<File>()
        if (overrideRootDir != null) {
            roots += overrideRootDir
            return roots.toList()
        }
        try {
            val publicDocs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            if (publicDocs != null) {
                roots += File(publicDocs, "CTECS/Backup")
            }
        } catch (_: Throwable) {}
        context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let {
            roots += File(it, "CTECS/Backup")
        }
        roots += File(context.filesDir, "CTECS_Backup_Local")
        return roots.filter { it.exists() && it.isDirectory }
    }

    fun createStagingDirectory(snapshotId: String): File {
        val root = resolveLocalBackupRoot()
        val safeId = BackupSecurityUtils.sanitizeFolderSegment(snapshotId, "snapshot")
        val staging = File(root, "$STAGING_PREFIX$safeId")
        if (staging.exists()) {
            staging.deleteRecursively()
        }
        staging.mkdirs()
        return staging
    }

    /**
     * Atomically promotes a verified staging directory into its final snapshot location.
     */
    fun commitStagingDirectory(stagingDir: File, snapshotId: String): File {
        val root = resolveLocalBackupRoot()
        val safeId = BackupSecurityUtils.sanitizeFolderSegment(snapshotId, "snapshot")
        val finalDir = File(root, safeId)
        if (finalDir.exists()) {
            finalDir.deleteRecursively()
        }
        if (!stagingDir.renameTo(finalDir)) {
            stagingDir.copyRecursively(finalDir, overwrite = true)
            stagingDir.deleteRecursively()
        }
        return finalDir
    }

    fun discardStagingDirectory(stagingDir: File) {
        runCatching {
            if (stagingDir.exists() && stagingDir.name.startsWith(STAGING_PREFIX)) {
                stagingDir.deleteRecursively()
            }
        }
    }

    /**
     * Reads the [UnifiedBackupManifest] from a snapshot directory if present and valid JSON.
     */
    fun readManifest(snapshotDir: File): UnifiedBackupManifest? {
        val manifestFile = File(
            File(snapshotDir, UnifiedBackupManifest.ROOT_DIR_NAME),
            UnifiedBackupManifest.MANIFEST_RELATIVE_PATH
        )
        if (!manifestFile.exists() || !manifestFile.isFile) return null
        return runCatching {
            UnifiedBackupManifest.fromJson(JSONObject(manifestFile.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    /**
     * Lists all local snapshots across the active backup root (or all scan roots during recovery),
     * sorted newest-first by completion timestamp.
     */
    fun listLocalSnapshots(includeAllRecoveryRoots: Boolean = false): List<BackupSnapshotSummary> {
        val roots = if (includeAllRecoveryRoots) {
            resolveRecoveryScanRoots()
        } else {
            listOf(resolveLocalBackupRoot())
        }
        val seenIds = mutableSetOf<String>()
        val results = mutableListOf<BackupSnapshotSummary>()
        roots.forEach { root ->
            val children = root.listFiles()?.filter {
                it.isDirectory && !it.name.startsWith(STAGING_PREFIX)
            }.orEmpty()
            children.forEach { dir ->
                val manifest = readManifest(dir) ?: return@forEach
                if (manifest.snapshotId.isBlank() || !seenIds.add(manifest.snapshotId)) return@forEach
                val integrity = ProjectBackupIntegrityValidator.validateSnapshotDirectory(
                    snapshotRoot = dir,
                    manifest = manifest,
                    encryptionPassword = null,
                    resolveIncrementalFile = { refId, relPath ->
                        resolveIncrementalBlob(refId, relPath, root)
                    }
                )
                val effectiveStatus = when {
                    manifest.status == BackupSnapshotStatus.VERIFIED && integrity.isValid && manifest.encrypted ->
                        BackupSnapshotStatus.ENCRYPTED_LOCKED
                    manifest.status == BackupSnapshotStatus.VERIFIED && integrity.isValid ->
                        BackupSnapshotStatus.VERIFIED
                    else -> BackupSnapshotStatus.CORRUPTED
                }
                results += BackupSnapshotSummary(
                    snapshotId = manifest.snapshotId,
                    source = BackupSnapshotSource.LOCAL,
                    providerType = null,
                    locationPathOrId = dir.absolutePath,
                    createdAtEpochMs = manifest.createdAtEpochMs,
                    completedAtEpochMs = manifest.completedAtEpochMs.takeIf { it > 0L } ?: manifest.createdAtEpochMs,
                    appVersionName = manifest.appVersionName,
                    updateChannel = manifest.updateChannel,
                    snapshotType = manifest.snapshotType,
                    encrypted = manifest.encrypted,
                    totalBytes = manifest.totalBytes,
                    projectCount = manifest.projects.size,
                    galleryCount = manifest.galleryMediaCount,
                    projects = manifest.projects,
                    status = effectiveStatus,
                    integrityValid = integrity.isValid
                )
            }
        }
        return results.sortedByDescending { it.completedAtEpochMs }
    }

    fun resolveIncrementalBlob(refSnapshotId: String, relativePath: String, rootDir: File = resolveLocalBackupRoot()): File? {
        val safeId = BackupSecurityUtils.sanitizeFolderSegment(refSnapshotId, "")
        if (safeId.isBlank()) return null
        val refSnapDir = File(rootDir, safeId)
        val contentRoot = File(refSnapDir, UnifiedBackupManifest.ROOT_DIR_NAME)
        if (!contentRoot.exists()) return null
        return runCatching {
            BackupSecurityUtils.resolveSafelyUnder(contentRoot, relativePath).takeIf { it.exists() && it.isFile }
        }.getOrNull()
    }

    /**
     * Automatic Local Backup Cleanup – Keep Latest [keepCount] (default 3).
     *
     * Safety rules enforced:
     * 1. Only runs AFTER a newly verified backup exists.
     * 2. Only deletes older snapshots beyond the newest [keepCount] verified snapshots.
     * 3. Before deleting an older snapshot, materializes any incremental file referenced by
     *    a retained snapshot into that retained snapshot so recovery is never broken.
     * 4. Never touches original Gallery photos/videos, KMZ/KML files, projects, or cloud backups.
     */
    fun enforceLocalRetentionPolicy(
        keepCount: Int = BackupScheduleConfig.DEFAULT_LOCAL_RETENTION_COUNT,
        autoCleanupEnabled: Boolean = true
    ): Int {
        if (!autoCleanupEnabled) return 0
        val effectiveKeep = keepCount.coerceAtLeast(1)
        val root = resolveLocalBackupRoot()

        // Clean up any stale abandoned staging directories older than 1 hour
        val now = System.currentTimeMillis()
        root.listFiles()?.filter { it.isDirectory && it.name.startsWith(STAGING_PREFIX) }?.forEach { stale ->
            if (now - stale.lastModified() > 60L * 60L * 1000L) {
                stale.deleteRecursively()
            }
        }

        val allVerified = listLocalSnapshots(includeAllRecoveryRoots = false)
            .filter { it.integrityValid && (it.status == BackupSnapshotStatus.VERIFIED || it.status == BackupSnapshotStatus.ENCRYPTED_LOCKED) }
            .sortedByDescending { it.completedAtEpochMs }

        if (allVerified.size <= effectiveKeep) {
            return 0
        }

        val toKeep = allVerified.take(effectiveKeep)
        val toDelete = allVerified.drop(effectiveKeep)

        // Materialize any incremental blobs in retained snapshots that point to soon-to-be-deleted snapshots
        val deleteIds = toDelete.map { it.snapshotId }.toSet()
        toKeep.forEach { keptSummary ->
            val keptDir = File(keptSummary.locationPathOrId)
            val keptManifest = readManifest(keptDir) ?: return@forEach
            val keptContentRoot = File(keptDir, UnifiedBackupManifest.ROOT_DIR_NAME)
            var manifestChanged = false
            val updatedFiles = keptManifest.files.map { entry ->
                if (!entry.incrementalRefSnapshotId.isNullOrBlank() && entry.incrementalRefSnapshotId in deleteIds) {
                    val sourceBlob = resolveIncrementalBlob(entry.incrementalRefSnapshotId, entry.relativePath, root)
                    if (sourceBlob != null && sourceBlob.exists()) {
                        val destFile = BackupSecurityUtils.resolveSafelyUnder(keptContentRoot, entry.relativePath)
                        destFile.parentFile?.mkdirs()
                        if (!destFile.exists()) {
                            sourceBlob.copyTo(destFile, overwrite = true)
                        }
                        manifestChanged = true
                        entry.copy(incrementalRefSnapshotId = null)
                    } else {
                        entry
                    }
                } else {
                    entry
                }
            }
            if (manifestChanged) {
                val baseUpdated = keptManifest.copy(files = updatedFiles)
                val newChecksum = BackupSecurityUtils.sha256Hex(
                    baseUpdated.toCanonicalJsonWithoutChecksum().toString().toByteArray(Charsets.UTF_8)
                )
                val finalManifest = baseUpdated.copy(manifestChecksumSha256 = newChecksum)
                val manifestFile = File(keptContentRoot, UnifiedBackupManifest.MANIFEST_RELATIVE_PATH)
                manifestFile.writeText(finalManifest.toJson().toString(2), Charsets.UTF_8)
            }
        }

        var deletedCount = 0
        toDelete.forEach { old ->
            val dir = File(old.locationPathOrId)
            // Strict guard: only delete directories strictly inside the local backup root
            val canonicalRoot = root.canonicalFile
            val canonicalTarget = dir.canonicalFile
            if (canonicalTarget.parentFile == canonicalRoot && canonicalTarget.isDirectory) {
                if (canonicalTarget.deleteRecursively()) {
                    deletedCount++
                }
            }
        }
        return deletedCount
    }

    fun deleteLocalSnapshot(snapshotId: String): Boolean {
        val root = resolveLocalBackupRoot()
        val safeId = BackupSecurityUtils.sanitizeFolderSegment(snapshotId, "")
        if (safeId.isBlank()) return false
        val target = File(root, safeId)
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (canonicalTarget.parentFile != canonicalRoot || !canonicalTarget.exists()) return false
        return canonicalTarget.deleteRecursively()
    }

    /**
     * Packages a verified local snapshot directory into a self-contained portable `.zip` archive
     * (materializing any incremental references so the archive is 100% standalone for Cloud or SAF).
     */
    fun packageSnapshotToZip(snapshotDir: File, outputZipFile: File): File {
        val manifest = readManifest(snapshotDir)
            ?: throw IllegalStateException("Cannot package snapshot without a valid manifest.")
        val contentRoot = File(snapshotDir, UnifiedBackupManifest.ROOT_DIR_NAME)
        val localRoot = snapshotDir.parentFile ?: resolveLocalBackupRoot()

        outputZipFile.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZipFile))).use { zos ->
            // Write manifest with self-contained entries (no external incremental refs inside portable zip)
            val selfContainedFiles = manifest.files.map { it.copy(incrementalRefSnapshotId = null) }
            val portableBase = manifest.copy(
                snapshotType = BackupSnapshotType.FULL,
                baseSnapshotId = null,
                files = selfContainedFiles
            )
            val portableChecksum = BackupSecurityUtils.sha256Hex(
                portableBase.toCanonicalJsonWithoutChecksum().toString().toByteArray(Charsets.UTF_8)
            )
            val portableManifest = portableBase.copy(manifestChecksumSha256 = portableChecksum)
            val manifestBytes = portableManifest.toJson().toString(2).toByteArray(Charsets.UTF_8)
            val deterministicTime = manifest.completedAtEpochMs.takeIf { it > 0L } ?: manifest.createdAtEpochMs
            zos.putNextEntry(ZipEntry("${UnifiedBackupManifest.ROOT_DIR_NAME}/${UnifiedBackupManifest.MANIFEST_RELATIVE_PATH}").apply {
                time = deterministicTime
            })
            zos.write(manifestBytes)
            zos.closeEntry()

            // Write every file in manifest in deterministic sorted order
            manifest.files.sortedBy { it.relativePath }.forEach { entry ->
                val directFile = BackupSecurityUtils.resolveSafelyUnder(contentRoot, entry.relativePath)
                val sourceFile = when {
                    directFile.exists() -> directFile
                    !entry.incrementalRefSnapshotId.isNullOrBlank() ->
                        resolveIncrementalBlob(entry.incrementalRefSnapshotId, entry.relativePath, localRoot)
                    else -> null
                } ?: throw IllegalStateException("Missing file while packaging snapshot: ${entry.relativePath}")

                val zipPath = "${UnifiedBackupManifest.ROOT_DIR_NAME}/${entry.relativePath.replace('\\', '/').trimStart('/')}"
                zos.putNextEntry(ZipEntry(zipPath).apply { time = deterministicTime })
                BufferedInputStream(FileInputStream(sourceFile)).use { input ->
                    input.copyTo(zos)
                }
                zos.closeEntry()
            }
        }
        return outputZipFile
    }

    /**
     * Safely unpacks a portable `.zip` backup archive into [targetSnapshotDir] with strict Zip Slip protection.
     */
    fun unpackZipToSnapshotDirectory(zipFile: File, targetSnapshotDir: File): File {
        if (targetSnapshotDir.exists()) targetSnapshotDir.deleteRecursively()
        targetSnapshotDir.mkdirs()

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val outFile = BackupSecurityUtils.resolveSafelyUnder(targetSnapshotDir, entry.name)
                    outFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                        zis.copyTo(out)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return targetSnapshotDir
    }

    /**
     * Mirrors a verified snapshot zip into a user-selected Android SAF folder (`content://...`)
     * so backups persist safely in custom user storage across uninstall/reinstall.
     */
    fun mirrorSnapshotToSafFolder(snapshotDir: File, treeUriString: String): Boolean {
        val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return false
        val rootDoc = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull() ?: return false
        if (!rootDoc.exists() || !rootDoc.canWrite()) return false

        val manifest = readManifest(snapshotDir) ?: return false
        val tempZip = File(context.cacheDir, "${manifest.snapshotId}$ZIP_ARCHIVE_EXTENSION")
        return try {
            packageSnapshotToZip(snapshotDir, tempZip)
            val fileName = "${manifest.snapshotId}$ZIP_ARCHIVE_EXTENSION"
            rootDoc.findFile(fileName)?.delete()
            val targetDoc = rootDoc.createFile("application/zip", fileName) ?: return false
            context.contentResolver.openOutputStream(targetDoc.uri)?.use { out ->
                FileInputStream(tempZip).use { input -> input.copyTo(out) }
            } ?: return false
            true
        } catch (_: Throwable) {
            false
        } finally {
            tempZip.delete()
        }
    }

    /**
     * Scans a user-granted SAF folder for portable `.ctecsbak.zip` backups and unpacks any newly
     * discovered snapshots into local recovery cache so they can be inspected and restored.
     */
    fun discoverSnapshotsFromSafFolder(treeUriString: String): List<BackupSnapshotSummary> {
        val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return emptyList()
        val rootDoc = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull() ?: return emptyList()
        if (!rootDoc.exists() || !rootDoc.canRead()) return emptyList()

        val cacheRoot = File(context.cacheDir, "saf_discovered_snapshots").apply { mkdirs() }
        val discovered = mutableListOf<BackupSnapshotSummary>()
        rootDoc.listFiles().filter { it.isFile && (it.name?.endsWith(ZIP_ARCHIVE_EXTENSION) == true) }.forEach { doc ->
            runCatching {
                val safeName = BackupSecurityUtils.sanitizeFolderSegment(
                    doc.name?.removeSuffix(ZIP_ARCHIVE_EXTENSION).orEmpty(),
                    "saf_snap"
                )
                val tempZip = File(cacheRoot, "$safeName.zip")
                context.contentResolver.openInputStream(doc.uri)?.use { input ->
                    FileOutputStream(tempZip).use { out -> input.copyTo(out) }
                }
                val unpackDir = File(cacheRoot, safeName)
                unpackZipToSnapshotDirectory(tempZip, unpackDir)
                tempZip.delete()
                val manifest = readManifest(unpackDir) ?: return@runCatching
                val integrity = ProjectBackupIntegrityValidator.validateSnapshotDirectory(unpackDir, manifest)
                discovered += BackupSnapshotSummary(
                    snapshotId = manifest.snapshotId,
                    source = BackupSnapshotSource.LOCAL,
                    providerType = null,
                    locationPathOrId = unpackDir.absolutePath,
                    createdAtEpochMs = manifest.createdAtEpochMs,
                    completedAtEpochMs = manifest.completedAtEpochMs,
                    appVersionName = manifest.appVersionName,
                    updateChannel = manifest.updateChannel,
                    snapshotType = manifest.snapshotType,
                    encrypted = manifest.encrypted,
                    totalBytes = manifest.totalBytes,
                    projectCount = manifest.projects.size,
                    galleryCount = manifest.galleryMediaCount,
                    projects = manifest.projects,
                    status = if (integrity.isValid) {
                        if (manifest.encrypted) BackupSnapshotStatus.ENCRYPTED_LOCKED else BackupSnapshotStatus.VERIFIED
                    } else {
                        BackupSnapshotStatus.CORRUPTED
                    },
                    integrityValid = integrity.isValid
                )
            }
        }
        return discovered.sortedByDescending { it.completedAtEpochMs }
    }

    private fun ensureWritableDirectory(dir: File): Boolean {
        return try {
            if (!dir.exists() && !dir.mkdirs()) return false
            val probe = File(dir, ".ctecs_write_probe")
            probe.writeText("ok")
            val deleted = probe.delete()
            deleted || !probe.exists()
        } catch (_: Throwable) {
            false
        }
    }
}
