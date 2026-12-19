package com.example.ui.photos

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.PhotoRecordEntity
import java.io.File
import java.util.Locale

private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "3gp", "m4v")

fun isVideoRecord(photo: PhotoRecordEntity): Boolean {
    val ext = recordExtension(photo)
    return ext in VIDEO_EXTENSIONS
}

fun recordExtension(photo: PhotoRecordEntity): String {
    val nameExt = photo.fileName.substringAfterLast('.', "").lowercase(Locale.US)
    if (nameExt.isNotBlank() && nameExt != photo.fileName.lowercase(Locale.US)) return nameExt
    val pathExt = photo.filePath.substringAfterLast('.', "").substringBefore('?').lowercase(Locale.US)
    return if (pathExt != photo.filePath.lowercase(Locale.US)) pathExt else ""
}

fun mimeTypeForRecord(photo: PhotoRecordEntity, context: Context? = null): String {
    if (photo.filePath.startsWith("content://") && context != null) {
        val resolved = runCatching {
            context.contentResolver.getType(Uri.parse(photo.filePath))
        }.getOrNull()
        if (!resolved.isNullOrBlank() && resolved != "*/*") return resolved
    }
    val ext = recordExtension(photo)
    return when (ext) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> {
            val mapped = if (ext.isNotBlank()) {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            } else null
            mapped ?: if (isVideoRecord(photo)) "video/mp4" else "image/jpeg"
        }
    }
}

fun resolveExistingMediaFile(context: Context, photo: PhotoRecordEntity): File? {
    val rawPath = photo.filePath.trim()
    if (rawPath.isNotBlank() && !rawPath.startsWith("content://")) {
        val direct = File(rawPath)
        if (direct.exists() && direct.isFile) return direct
        if (!direct.isAbsolute) {
            val rel = File(context.filesDir, rawPath)
            if (rel.exists() && rel.isFile) return rel
        }
    }

    val targetName = photo.fileName.ifBlank {
        if (rawPath.isNotBlank() && !rawPath.startsWith("content://")) File(rawPath).name else ""
    }
    if (targetName.isNotBlank()) {
        val fallbackDirs = listOfNotNull(
            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.let { File(it, "HighwayCamera") },
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let { File(it, "HighwayCamera") },
            File(context.filesDir, "HighwayCamera"),
            File(context.filesDir, "pictures"),
            runCatching {
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "HighwayCamera")
            }.getOrNull(),
            runCatching {
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "HighwayCamera")
            }.getOrNull()
        )
        for (dir in fallbackDirs) {
            val candidate = File(dir, targetName)
            if (candidate.exists() && candidate.isFile) return candidate
        }
    }
    return null
}

fun resolveShareableUri(context: Context, photo: PhotoRecordEntity): Uri? {
    val authority = "${context.packageName}.fileprovider"
    val rawPath = photo.filePath.trim()
    if (rawPath.startsWith("content://")) {
        return runCatching { Uri.parse(rawPath) }.getOrNull()
    }

    val existingFile = resolveExistingMediaFile(context, photo) ?: return null

    // Prefer FileProvider directly over the original file
    val directUri = runCatching {
        FileProvider.getUriForFile(context, authority, existingFile)
    }.getOrNull()
    if (directUri != null) return directUri

    // Fallback: if path sits outside configured FileProvider roots (e.g., removable storage or test dir),
    // create a temporary read-only share copy inside cacheDir/shared_media WITHOUT modifying original.
    return runCatching {
        val shareCacheDir = File(context.cacheDir, "shared_media").apply { mkdirs() }
        val safeName = existingFile.name.ifBlank {
            if (isVideoRecord(photo)) "ctecs_video_${photo.id}.mp4" else "ctecs_photo_${photo.id}.jpg"
        }
        val cachedCopy = File(shareCacheDir, safeName)
        if (!cachedCopy.exists() || cachedCopy.length() != existingFile.length()) {
            existingFile.inputStream().use { input ->
                cachedCopy.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
        FileProvider.getUriForFile(context, authority, cachedCopy)
    }.getOrNull()
}

fun formatShareCaption(photo: PhotoRecordEntity): String {
    if (photo.formattedOverlayText.isNotBlank()) return photo.formattedOverlayText
    return listOfNotNull(
        photo.cleanHighwayId().takeIf { it.isNotBlank() },
        photo.cleanPackageSection().takeIf { it.isNotBlank() },
        photo.chainageLabel?.trim()?.takeIf { it.isNotBlank() },
        photo.cleanRoadSide().takeIf { it.isNotBlank() },
        photo.cleanLane().takeIf { it.isNotBlank() },
        photo.displayActivityWithSub().takeIf { it.isNotBlank() }
    ).joinToString(" ").ifBlank { photo.fileName }
}

fun buildShareIntent(context: Context, photos: List<PhotoRecordEntity>): Intent? {
    if (photos.isEmpty()) return null

    val resolvedEntries = mutableListOf<Triple<PhotoRecordEntity, Uri, String>>()
    for (photo in photos.distinctBy { if (it.id != 0L) "id:${it.id}" else "path:${it.filePath}" }) {
        val uri = resolveShareableUri(context, photo) ?: continue
        val mime = mimeTypeForRecord(photo, context)
        resolvedEntries += Triple(photo, uri, mime)
    }
    if (resolvedEntries.isEmpty()) return null

    return if (resolvedEntries.size == 1) {
        val (photo, uri, mime) = resolvedEntries.first()
        val caption = formatShareCaption(photo)
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            if (caption.isNotBlank()) {
                putExtra(Intent.EXTRA_TEXT, caption)
            }
            clipData = ClipData.newUri(context.contentResolver, photo.fileName.ifBlank { "CTECS Media" }, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        val uris = ArrayList<Uri>(resolvedEntries.size)
        val captions = mutableListOf<String>()
        var hasVideo = false
        var hasImage = false
        resolvedEntries.forEach { (photo, uri, mime) ->
            uris.add(uri)
            captions.add(formatShareCaption(photo))
            if (mime.startsWith("video/", ignoreCase = true) || isVideoRecord(photo)) {
                hasVideo = true
            } else {
                hasImage = true
            }
        }
        val overallMime = when {
            hasVideo && hasImage -> "*/*"
            hasVideo -> "video/*"
            else -> "image/*"
        }
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = overallMime
            if (hasVideo && hasImage) {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            }
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_TEXT, captions.filter { it.isNotBlank() }.joinToString("\n\n"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val clip = ClipData.newUri(context.contentResolver, "CTECS Media", uris[0])
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            clipData = clip
        }
    }
}

fun shareGalleryMedia(context: Context, photos: List<PhotoRecordEntity>): Boolean {
    return try {
        val shareIntent = buildShareIntent(context, photos)
        if (shareIntent == null) {
            Toast.makeText(context, "Media file is missing or unavailable to share", Toast.LENGTH_SHORT).show()
            return false
        }

        val resolvedCount = photos.size
        val hasAnyVideo = photos.any { isVideoRecord(it) }
        val hasAnyPhoto = photos.any { !isVideoRecord(it) }
        val chooserTitle = when {
            resolvedCount == 1 && hasAnyVideo -> "Share Video"
            resolvedCount == 1 -> "Share Photo"
            hasAnyVideo && hasAnyPhoto -> "Share Media ($resolvedCount)"
            hasAnyVideo -> "Share Videos ($resolvedCount)"
            else -> "Share Photos ($resolvedCount)"
        }

        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        // Proactively grant read permission for target handlers on older OEM Android builds
        val urisToGrant = mutableListOf<Uri>()
        shareIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { urisToGrant.add(it) }
        shareIntent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { urisToGrant.addAll(it) }
        if (urisToGrant.isNotEmpty()) {
            val targets = runCatching {
                context.packageManager.queryIntentActivities(shareIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }.getOrDefault(emptyList())
            targets.forEach { info ->
                val pkg = info.activityInfo?.packageName ?: return@forEach
                urisToGrant.forEach { uri ->
                    runCatching {
                        context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
        }

        context.startActivity(chooser)
        true
    } catch (e: Exception) {
        Toast.makeText(
            context,
            "Unable to share media: ${e.localizedMessage ?: "unknown error"}",
            Toast.LENGTH_SHORT
        ).show()
        false
    }
}

fun resolveMediaFileSizeBytes(context: Context, photo: PhotoRecordEntity): Long {
    val file = resolveExistingMediaFile(context, photo)
    if (file != null) return file.length().coerceAtLeast(0L)
    if (photo.filePath.startsWith("content://")) {
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(photo.filePath), "r")?.use { afd ->
                afd.length.takeIf { it > 0L } ?: 0L
            } ?: 0L
        }.getOrDefault(0L)
    }
    return 0L
}

fun formatMediaFileSize(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

fun resolveMediaResolution(context: Context, photo: PhotoRecordEntity): Pair<Int, Int> {
    val file = resolveExistingMediaFile(context, photo)
    if (isVideoRecord(photo)) {
        val retriever = MediaMetadataRetriever()
        try {
            if (file != null) {
                retriever.setDataSource(file.absolutePath)
            } else if (photo.filePath.startsWith("content://")) {
                retriever.setDataSource(context, Uri.parse(photo.filePath))
            } else {
                return 0 to 0
            }
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            return if (rot == 90 || rot == 270) h to w else w to h
        } catch (_: Throwable) {
            return 0 to 0
        } finally {
            runCatching { retriever.release() }
        }
    }

    return try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (file != null) {
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } else if (photo.filePath.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(photo.filePath))?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }
        opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
    } catch (_: Throwable) {
        0 to 0
    }
}
