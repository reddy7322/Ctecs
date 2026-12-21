package com.example.parser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.data.RouteEntity
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

enum class ExternalImportFileStatus {
    VALID,
    DUPLICATE_IN_BATCH,
    EMPTY,
    PERMISSION_UNAVAILABLE,
    INVALID_OR_CORRUPTED,
    UNSUPPORTED
}

data class ExternalStagedImportFile(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: Uri,
    val displayName: String,
    val extension: String,
    val sizeBytes: Long,
    val sha256Hex: String?,
    val stagedFile: File?,
    val status: ExternalImportFileStatus,
    val statusMessage: String? = null
) {
    val isImportable: Boolean
        get() = status == ExternalImportFileStatus.VALID && stagedFile != null && stagedFile.exists()
}

enum class ExternalImportStep {
    CHOICE,
    CREATE_PROJECT,
    SELECT_PROJECT,
    IMPORTING
}

data class ExternalImportUiState(
    val files: List<ExternalStagedImportFile>,
    val step: ExternalImportStep = ExternalImportStep.CHOICE,
    val suggestedProjectName: String = "",
    val errorMessage: String? = null,
    val progressText: String? = null,
    val currentFileIndex: Int = 0,
    val totalToImport: Int = 0
) {
    val importableFiles: List<ExternalStagedImportFile>
        get() = files.filter { it.isImportable }
}

/**
 * Safely receives, stages, validates, and deduplicates external KMZ/KML files delivered via
 * Android ACTION_VIEW, ACTION_SEND, and ACTION_SEND_MULTIPLE intents without modifying or
 * deleting original external files.
 */
object ExternalKmzKmlImportHandler {

    private const val STAGING_DIR_NAME = "external_kmz_import"
    private const val MAX_STAGED_FILE_BYTES = 200L * 1024L * 1024L // 200 MB safety ceiling
    private const val MAX_ZIP_ENTRIES = 5_000
    private const val STALE_TEMP_AGE_MS = 24L * 60L * 60L * 1000L

    private val SUPPORTED_MIME_TYPES = setOf(
        "application/vnd.google-earth.kmz",
        "application/vnd.google-earth.kml+xml",
        "application/zip",
        "application/x-zip-compressed",
        "application/octet-stream",
        "text/xml",
        "application/xml"
    )

    private val EXPLICIT_KMZ_KML_MIMES = setOf(
        "application/vnd.google-earth.kmz",
        "application/vnd.google-earth.kml+xml"
    )

    fun isExternalImportIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action ?: return false
        return when (action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return false
                val scheme = data.scheme?.lowercase(Locale.ROOT)
                scheme == "content" || scheme == "file"
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val mime = intent.type?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
                val hasStreamOrClip = extractIncomingUris(intent).isNotEmpty()
                if (!hasStreamOrClip) return false
                mime == null || mime in SUPPORTED_MIME_TYPES || mime == "*/*"
            }
            else -> false
        }
    }

    fun extractIncomingUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val collected = LinkedHashMap<String, Uri>()

        fun addUri(uri: Uri?) {
            if (uri == null) return
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme == "content" || scheme == "file") {
                collected.putIfAbsent(uri.toString(), uri)
            }
        }

        when (intent.action) {
            Intent.ACTION_VIEW -> {
                addUri(intent.data)
            }
            Intent.ACTION_SEND -> {
                addUri(getStreamExtra(intent))
                extractClipDataUris(intent).forEach(::addUri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                getStreamListExtra(intent).forEach(::addUri)
                extractClipDataUris(intent).forEach(::addUri)
            }
        }
        return collected.values.toList()
    }

    fun clearHandledIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                intent.action = null
                intent.data = null
                intent.clipData = null
                intent.removeExtra(Intent.EXTRA_STREAM)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getStreamExtra(intent: Intent): Uri? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun getStreamListExtra(intent: Intent): List<Uri> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            } else {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun extractClipDataUris(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        val result = ArrayList<Uri>(clip.itemCount)
        for (i in 0 until clip.itemCount) {
            clip.getItemAt(i)?.uri?.let(result::add)
        }
        return result
    }

    fun stageAndValidateUris(
        context: Context,
        uris: List<Uri>,
        intentMimeType: String? = null
    ): List<ExternalStagedImportFile> {
        val stagingDir = File(context.cacheDir, STAGING_DIR_NAME).apply { mkdirs() }
        pruneStaleStagedFiles(stagingDir)

        val normalizedIntentMime = intentMimeType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        val seenHashes = HashSet<String>()
        val results = ArrayList<ExternalStagedImportFile>(uris.size)

        for (uri in uris) {
            val staged = stageAndValidateSingle(
                context = context,
                stagingDir = stagingDir,
                uri = uri,
                intentMimeType = normalizedIntentMime,
                seenHashes = seenHashes
            )
            results.add(staged)
        }
        return results
    }

    private fun stageAndValidateSingle(
        context: Context,
        stagingDir: File,
        uri: Uri,
        intentMimeType: String?,
        seenHashes: MutableSet<String>
    ): ExternalStagedImportFile {
        if (uri.scheme.equals("content", ignoreCase = true)) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        val resolverMime = runCatching {
            context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        }.getOrNull()
        val resolvedName = resolveDisplayName(context, uri)
        val rawExt = resolvedName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val hasKmzKmlExt = rawExt == "kmz" || rawExt == "kml"
        val isExplicitKmzKmlMime = resolverMime in EXPLICIT_KMZ_KML_MIMES || intentMimeType in EXPLICIT_KMZ_KML_MIMES

        val sanitizedBase = resolvedName
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .take(80)
            .ifBlank { "import_file" }
        val tempFile = File(stagingDir, "ext_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}_$sanitizedBase")

        var totalBytes = 0L
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val copied = copyUriToTempFile(context, uri, tempFile, digest) { bytes ->
                totalBytes = bytes
            }
            if (!copied) {
                safeDelete(tempFile)
                return ExternalStagedImportFile(
                    sourceUri = uri,
                    displayName = resolvedName,
                    extension = rawExt,
                    sizeBytes = 0L,
                    sha256Hex = null,
                    stagedFile = null,
                    status = ExternalImportFileStatus.PERMISSION_UNAVAILABLE,
                    statusMessage = "Permission unavailable"
                )
            }
        } catch (_: SecurityException) {
            safeDelete(tempFile)
            return ExternalStagedImportFile(
                sourceUri = uri,
                displayName = resolvedName,
                extension = rawExt,
                sizeBytes = 0L,
                sha256Hex = null,
                stagedFile = null,
                status = ExternalImportFileStatus.PERMISSION_UNAVAILABLE,
                statusMessage = "Permission unavailable"
            )
        } catch (_: TooLargeException) {
            safeDelete(tempFile)
            return ExternalStagedImportFile(
                sourceUri = uri,
                displayName = resolvedName,
                extension = rawExt,
                sizeBytes = totalBytes,
                sha256Hex = null,
                stagedFile = null,
                status = ExternalImportFileStatus.UNSUPPORTED,
                statusMessage = "File too large"
            )
        } catch (_: Exception) {
            safeDelete(tempFile)
            return ExternalStagedImportFile(
                sourceUri = uri,
                displayName = resolvedName,
                extension = rawExt,
                sizeBytes = 0L,
                sha256Hex = null,
                stagedFile = null,
                status = ExternalImportFileStatus.INVALID_OR_CORRUPTED,
                statusMessage = "Corrupted file"
            )
        }

        if (!tempFile.exists() || totalBytes <= 0L) {
            safeDelete(tempFile)
            return ExternalStagedImportFile(
                sourceUri = uri,
                displayName = resolvedName,
                extension = rawExt,
                sizeBytes = 0L,
                sha256Hex = null,
                stagedFile = null,
                status = ExternalImportFileStatus.EMPTY,
                statusMessage = "Empty file"
            )
        }

        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }

        // Detect actual format by content signature in addition to extension & MIME type
        val detectedFormat = inspectFileSignature(tempFile)
        val effectiveExt = when {
            hasKmzKmlExt -> rawExt
            detectedFormat == DetectedFormat.KMZ -> "kmz"
            detectedFormat == DetectedFormat.KML -> "kml"
            resolverMime == "application/vnd.google-earth.kmz" || intentMimeType == "application/vnd.google-earth.kmz" -> "kmz"
            resolverMime == "application/vnd.google-earth.kml+xml" || intentMimeType == "application/vnd.google-earth.kml+xml" -> "kml"
            else -> rawExt
        }

        val effectiveDisplayName = when {
            hasKmzKmlExt -> resolvedName
            effectiveExt == "kmz" && !resolvedName.endsWith(".kmz", ignoreCase = true) -> "$resolvedName.kmz"
            effectiveExt == "kml" && !resolvedName.endsWith(".kml", ignoreCase = true) -> "$resolvedName.kml"
            else -> resolvedName
        }

        // Validate against both extension and content signature
        when (detectedFormat) {
            DetectedFormat.KMZ -> {
                if (!seenHashes.add(sha256)) {
                    safeDelete(tempFile)
                    return ExternalStagedImportFile(
                        sourceUri = uri,
                        displayName = effectiveDisplayName,
                        extension = "kmz",
                        sizeBytes = totalBytes,
                        sha256Hex = sha256,
                        stagedFile = null,
                        status = ExternalImportFileStatus.DUPLICATE_IN_BATCH,
                        statusMessage = "Duplicate file"
                    )
                }
                return ExternalStagedImportFile(
                    sourceUri = uri,
                    displayName = effectiveDisplayName,
                    extension = "kmz",
                    sizeBytes = totalBytes,
                    sha256Hex = sha256,
                    stagedFile = tempFile,
                    status = ExternalImportFileStatus.VALID
                )
            }
            DetectedFormat.KML -> {
                if (!seenHashes.add(sha256)) {
                    safeDelete(tempFile)
                    return ExternalStagedImportFile(
                        sourceUri = uri,
                        displayName = effectiveDisplayName,
                        extension = "kml",
                        sizeBytes = totalBytes,
                        sha256Hex = sha256,
                        stagedFile = null,
                        status = ExternalImportFileStatus.DUPLICATE_IN_BATCH,
                        statusMessage = "Duplicate file"
                    )
                }
                return ExternalStagedImportFile(
                    sourceUri = uri,
                    displayName = effectiveDisplayName,
                    extension = "kml",
                    sizeBytes = totalBytes,
                    sha256Hex = sha256,
                    stagedFile = tempFile,
                    status = ExternalImportFileStatus.VALID
                )
            }
            DetectedFormat.UNSAFE_ZIP -> {
                safeDelete(tempFile)
                return ExternalStagedImportFile(
                    sourceUri = uri,
                    displayName = effectiveDisplayName,
                    extension = effectiveExt,
                    sizeBytes = totalBytes,
                    sha256Hex = sha256,
                    stagedFile = null,
                    status = ExternalImportFileStatus.INVALID_OR_CORRUPTED,
                    statusMessage = "Invalid KMZ archive"
                )
            }
            DetectedFormat.INVALID_ZIP -> {
                safeDelete(tempFile)
                val status = if (hasKmzKmlExt || isExplicitKmzKmlMime) {
                    ExternalImportFileStatus.INVALID_OR_CORRUPTED
                } else {
                    ExternalImportFileStatus.UNSUPPORTED
                }
                return ExternalStagedImportFile(
                    sourceUri = uri,
                    displayName = effectiveDisplayName,
                    extension = effectiveExt,
                    sizeBytes = totalBytes,
                    sha256Hex = sha256,
                    stagedFile = null,
                    status = status,
                    statusMessage = if (status == ExternalImportFileStatus.UNSUPPORTED) "Unsupported file" else "Invalid KMZ/KML"
                )
            }
            DetectedFormat.OTHER -> {
                safeDelete(tempFile)
                val status = if (hasKmzKmlExt || isExplicitKmzKmlMime) {
                    ExternalImportFileStatus.INVALID_OR_CORRUPTED
                } else {
                    ExternalImportFileStatus.UNSUPPORTED
                }
                return ExternalStagedImportFile(
                    sourceUri = uri,
                    displayName = effectiveDisplayName,
                    extension = effectiveExt,
                    sizeBytes = totalBytes,
                    sha256Hex = sha256,
                    stagedFile = null,
                    status = status,
                    statusMessage = if (status == ExternalImportFileStatus.UNSUPPORTED) "Unsupported file" else "Invalid KMZ/KML"
                )
            }
        }
    }

    private enum class DetectedFormat {
        KMZ,
        KML,
        UNSAFE_ZIP,
        INVALID_ZIP,
        OTHER
    }

    private class TooLargeException : Exception()

    private fun copyUriToTempFile(
        context: Context,
        uri: Uri,
        dest: File,
        digest: MessageDigest,
        onBytesCounted: (Long) -> Unit
    ): Boolean {
        val inputStream = if (uri.scheme.equals("file", ignoreCase = true)) {
            val file = uri.path?.let { File(it) }
            if (file != null && file.exists() && file.isFile && file.canRead()) {
                FileInputStream(file)
            } else {
                null
            }
        } else {
            context.contentResolver.openInputStream(uri)
        } ?: return false

        var total = 0L
        val buffer = ByteArray(32 * 1024)
        inputStream.use { input ->
            FileOutputStream(dest).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_STAGED_FILE_BYTES) {
                        throw TooLargeException()
                    }
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
        onBytesCounted(total)
        return true
    }

    private fun inspectFileSignature(file: File): DetectedFormat {
        val header = ByteArray(8192)
        val headerLen = try {
            FileInputStream(file).use { it.read(header) }.coerceAtLeast(0)
        } catch (_: Exception) {
            return DetectedFormat.OTHER
        }
        if (headerLen == 0) return DetectedFormat.OTHER

        val isZipHeader = headerLen >= 4 &&
            header[0] == 'P'.code.toByte() &&
            header[1] == 'K'.code.toByte() &&
            (
                (header[2] == 3.toByte() && header[3] == 4.toByte()) ||
                    (header[2] == 5.toByte() && header[3] == 6.toByte()) ||
                    (header[2] == 7.toByte() && header[3] == 8.toByte())
                )

        if (isZipHeader) {
            return inspectZipForKml(file)
        }

        val textSample = String(header, 0, headerLen, Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .trimStart()
            .lowercase(Locale.ROOT)
        if (textSample.startsWith("<!doctype html") || textSample.startsWith("<html")) {
            return DetectedFormat.OTHER
        }
        val looksLikeKml = textSample.contains("<kml") ||
            textSample.contains("http://www.opengis.net/kml") ||
            textSample.contains("https://www.opengis.net/kml") ||
            (textSample.contains("<?xml") && (textSample.contains("<document") || textSample.contains("<placemark") || textSample.contains("<folder")))
        return if (looksLikeKml) DetectedFormat.KML else DetectedFormat.OTHER
    }

    private fun inspectZipForKml(file: File): DetectedFormat {
        var sawUnsafeEntry = false
        var hasKmlEntry = false
        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                var count = 0
                val safeNames = mutableListOf<String>()
                while (entries.hasMoreElements()) {
                    count++
                    if (count > MAX_ZIP_ENTRIES) return DetectedFormat.UNSAFE_ZIP
                    val entry = entries.nextElement()
                    val name = entry.name ?: continue
                    if (!KmzParser.isSafeZipEntryName(name)) {
                        sawUnsafeEntry = true
                        continue
                    }
                    if (!entry.isDirectory) {
                        safeNames.add(name.replace('\\', '/'))
                    }
                }
                if (sawUnsafeEntry && safeNames.isEmpty()) return DetectedFormat.UNSAFE_ZIP
                val bestKml = KmzParser.findBestKmlEntryName(safeNames)
                hasKmlEntry = bestKml != null || safeNames.any { it.endsWith(".kml", ignoreCase = true) }
            }
            return when {
                hasKmlEntry -> DetectedFormat.KMZ
                sawUnsafeEntry -> DetectedFormat.UNSAFE_ZIP
                else -> DetectedFormat.INVALID_ZIP
            }
        } catch (_: Exception) {
            // Fallback to ZipInputStream for non-standard central directories
            return try {
                ZipInputStream(BufferedInputStream(FileInputStream(file), 32 * 1024)).use { zis ->
                    var count = 0
                    val safeNames = mutableListOf<String>()
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        count++
                        if (count > MAX_ZIP_ENTRIES) return DetectedFormat.UNSAFE_ZIP
                        val name = entry.name ?: continue
                        if (!KmzParser.isSafeZipEntryName(name)) {
                            sawUnsafeEntry = true
                            continue
                        }
                        if (!entry.isDirectory) {
                            safeNames.add(name.replace('\\', '/'))
                        }
                    }
                    val bestKml = KmzParser.findBestKmlEntryName(safeNames)
                    when {
                        bestKml != null || safeNames.any { it.endsWith(".kml", ignoreCase = true) } -> DetectedFormat.KMZ
                        sawUnsafeEntry -> DetectedFormat.UNSAFE_ZIP
                        else -> DetectedFormat.INVALID_ZIP
                    }
                }
            } catch (_: Exception) {
                DetectedFormat.INVALID_ZIP
            }
        }
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        if (uri.scheme.equals("content", ignoreCase = true)) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val candidate = cursor.getString(idx)
                            if (!candidate.isNullOrBlank()) name = candidate
                        }
                    }
                }
            }
        } else if (uri.scheme.equals("file", ignoreCase = true)) {
            val f = uri.path?.let { File(it) }
            if (f != null && f.name.isNotBlank()) name = f.name
        }

        val fallback = runCatching {
            uri.lastPathSegment?.let { Uri.decode(it) }?.substringAfterLast('/')
        }.getOrNull()

        val chosen = (name ?: fallback ?: "Imported_File")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringAfterLast(':')
            .trim()
        return chosen.ifBlank { "Imported_File" }
    }

    fun detectDuplicateInProject(
        stagedFile: ExternalStagedImportFile,
        projectRoutes: List<RouteEntity>
    ): Boolean {
        if (projectRoutes.isEmpty()) return false
        val targetHash = stagedFile.sha256Hex
        for (route in projectRoutes) {
            val localPath = route.localFilePath
            if (!localPath.isNullOrBlank() && !targetHash.isNullOrBlank()) {
                val existingFile = File(localPath)
                if (existingFile.exists() && existingFile.isFile && existingFile.length() == stagedFile.sizeBytes) {
                    val existingHash = computeSha256(existingFile)
                    if (existingHash != null && existingHash.equals(targetHash, ignoreCase = true)) {
                        return true
                    }
                }
            } else if (route.fileName.equals(stagedFile.displayName, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    fun computeSha256(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(32 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    fun suggestProjectName(files: List<ExternalStagedImportFile>): String {
        val primary = files.firstOrNull { it.isImportable } ?: files.firstOrNull() ?: return "New Project"
        val base = primary.displayName
            .substringBeforeLast('.')
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return base.take(48).ifBlank { "New Project" }
    }

    fun cleanupStagedFiles(files: List<ExternalStagedImportFile>) {
        files.forEach { file ->
            val staged = file.stagedFile ?: return@forEach
            if (staged.absolutePath.contains(STAGING_DIR_NAME)) {
                safeDelete(staged)
            }
        }
    }

    private fun pruneStaleStagedFiles(stagingDir: File) {
        runCatching {
            val cutoff = System.currentTimeMillis() - STALE_TEMP_AGE_MS
            stagingDir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) {
                    f.delete()
                }
            }
        }
    }

    private fun safeDelete(file: File?) {
        if (file == null) return
        runCatching {
            if (file.exists()) file.delete()
        }
    }
}
