package com.example.ui.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Target export mode initiated from the Weather Page header.
 */
enum class WeatherExportType {
    SCREENSHOT,
    PDF_REPORT
}

/**
 * Origin of a site photograph attached to a Weather export.
 */
enum class WeatherSitePhotoSource {
    CAMERA,
    GALLERY
}

/**
 * Optional site/surface photograph attached to a Weather Screenshot or Official PDF Report.
 *
 * Strictly preserves original image files and metadata:
 * - Captions are stored in memory only and never overwrite source image files.
 * - Missing GPS, chainage, side, or capture timestamps remain null and are never invented.
 */
data class WeatherSitePhoto(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val source: WeatherSitePhotoSource,
    val localTempFilePath: String? = null,
    val caption: String = "",
    val capturedAtMs: Long? = null,
    val gpsLocationText: String? = null,
    val locationName: String? = null,
    val projectName: String? = null,
    val chainageText: String? = null,
    val sideText: String? = null,
    val widthPx: Int = 0,
    val heightPx: Int = 0
) {
    val aspectRatio: Float
        get() = if (widthPx > 0 && heightPx > 0) widthPx.toFloat() / heightPx.toFloat() else 4f / 3f

    val isWidePanoramic: Boolean
        get() = aspectRatio >= 1.62f
}

/**
 * Local-only on-device photograph capture, EXIF metadata extraction, and memory-safe bitmap decoding
 * utility for CTECS Weather Page exports. Never uploads images or modifies original gallery files.
 */
object WeatherSitePhotoProcessor {

    private const val TEMP_CAPTURE_SUBDIR = "weather_site_photos"
    const val MAX_ATTACHED_PHOTOS = 12

    val QUICK_CAPTION_SUGGESTIONS = listOf(
        "Existing road surface condition",
        "DBM / BC laying activity",
        "Milling surface",
        "Tack coat application",
        "Glass Grid application",
        "Rainwater accumulation / wet surface",
        "Site weather conditions",
        "Highway construction activity"
    )

    /**
     * Creates a local temporary JPEG target in the app cache directory exposed via existing
     * CTECS [FileProvider] (`<cache-path name="cached_images" path="." />`).
     */
    fun createCameraCaptureTarget(context: Context): Pair<File, Uri> {
        val dir = File(context.cacheDir, TEMP_CAPTURE_SUBDIR).apply { mkdirs() }
        val file = File(dir, "site_photo_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return file to uri
    }

    /**
     * Extracts EXIF dimensions, orientation, timestamp, and GPS metadata from [uri] without
     * modifying the source image, and merges reliable live CTECS context where appropriate.
     *
     * Rules:
     * - For [WeatherSitePhotoSource.CAMERA]: captures current live CTECS timestamp, GPS (when valid),
     *   project name, chainage (when valid), and LHS/RHS (only when reliable).
     * - For [WeatherSitePhotoSource.GALLERY]: extracts timestamp and GPS strictly from the image's
     *   EXIF / MediaStore metadata. Never fabricates missing GPS, chainage, side, or timestamps.
     */
    fun extractPhotoMetadata(
        context: Context,
        uri: Uri,
        source: WeatherSitePhotoSource,
        snapshot: WeatherReportSnapshot,
        localTempFilePath: String? = null,
        existingCaption: String = ""
    ): WeatherSitePhoto {
        val exifInfo = readExifAndBounds(context, uri)
        val liveLoc = snapshot.liveHighwayLocation
        val hasValidLiveGps = liveLoc.latitude != null && liveLoc.longitude != null &&
            !(liveLoc.latitude == 0.0 && liveLoc.longitude == 0.0)
        val hasValidLiveChainage = !liveLoc.isChainageStale &&
            liveLoc.currentChainageText.isNotBlank() &&
            !liveLoc.currentChainageText.equals("N/A", ignoreCase = true)
        val reliableSide = liveLoc.sideOfRoad.trim().uppercase(Locale.US)
            .takeIf { it == "LHS" || it == "RHS" }
        val projectName = snapshot.activeProjectName
            .ifBlank { liveLoc.roadOrProjectName }
            .trim()
            .takeIf { it.isNotBlank() && !it.equals("N/A", ignoreCase = true) }

        val capturedAtMs: Long? = when (source) {
            WeatherSitePhotoSource.CAMERA -> exifInfo.dateTakenMs ?: System.currentTimeMillis()
            WeatherSitePhotoSource.GALLERY -> exifInfo.dateTakenMs ?: queryMediaStoreDateTaken(context, uri)
        }

        val gpsText: String? = when {
            exifInfo.gpsLatLon != null -> {
                val (lat, lon) = exifInfo.gpsLatLon
                String.format(Locale.US, "%.5f, %.5f", lat, lon)
            }
            source == WeatherSitePhotoSource.CAMERA && hasValidLiveGps -> {
                String.format(Locale.US, "%.5f, %.5f", liveLoc.latitude!!, liveLoc.longitude!!)
            }
            else -> null
        }

        val locationName: String? = if (source == WeatherSitePhotoSource.CAMERA) {
            snapshot.resolvedLocationName
                .ifBlank { liveLoc.gpsLocationName }
                .trim()
                .takeIf { it.isNotBlank() && !it.equals("Current Location", ignoreCase = true) }
        } else {
            null
        }

        val chainageText: String? = if (source == WeatherSitePhotoSource.CAMERA && hasValidLiveChainage) {
            liveLoc.currentChainageText.trim()
        } else {
            null
        }

        val sideText: String? = if (source == WeatherSitePhotoSource.CAMERA && hasValidLiveChainage) {
            reliableSide
        } else {
            null
        }

        return WeatherSitePhoto(
            uri = uri,
            source = source,
            localTempFilePath = localTempFilePath,
            caption = existingCaption,
            capturedAtMs = capturedAtMs,
            gpsLocationText = gpsText,
            locationName = locationName,
            projectName = projectName,
            chainageText = chainageText,
            sideText = sideText,
            widthPx = exifInfo.orientedWidth,
            heightPx = exifInfo.orientedHeight
        )
    }

    /**
     * Memory-safe, EXIF-orientation-preserving bitmap decoder for previews, screenshots, and PDF embedding.
     * Downscales cleanly to [maxLongEdgePx] without distorting aspect ratio or modifying the source file.
     * Retries gracefully at half resolution if [OutOfMemoryError] occurs on constrained devices.
     */
    fun decodeOrientedBitmap(
        context: Context,
        uri: Uri,
        maxLongEdgePx: Int = 1600
    ): Bitmap? {
        val safeMax = maxLongEdgePx.coerceIn(128, 2400)
        return try {
            decodeAtTargetLongEdge(context, uri, safeMax)
        } catch (_: OutOfMemoryError) {
            runCatching { decodeAtTargetLongEdge(context, uri, (safeMax / 2).coerceAtLeast(256)) }.getOrNull()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lightweight thumbnail decoder for the photo manager UI.
     */
    fun decodeThumbnail(context: Context, uri: Uri, maxEdgePx: Int = 360): Bitmap? =
        decodeOrientedBitmap(context, uri, maxLongEdgePx = maxEdgePx)

    /**
     * Formats an optional capture timestamp in the active Weather report clock format & timezone.
     * Returns null if [epochMs] is unavailable (never invents a timestamp).
     */
    fun formatPhotoTimestamp(
        epochMs: Long?,
        is24HourFormat: Boolean,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String? {
        if (epochMs == null || epochMs <= 0L) return null
        val pattern = if (is24HourFormat) "dd MMM yyyy, HH:mm" else "dd MMM yyyy, h:mm a"
        return SimpleDateFormat(pattern, Locale.US).apply {
            this.timeZone = timeZone
        }.format(Date(epochMs))
    }

    /**
     * Formats a concise, accurate metadata summary line for UI cards, screenshots, and PDF captions.
     * Includes only genuinely available fields and never invents missing metadata.
     */
    fun buildMetadataParts(
        photo: WeatherSitePhoto,
        is24HourFormat: Boolean,
        timeZone: TimeZone = TimeZone.getDefault(),
        includeProject: Boolean = true
    ): List<String> = buildList {
        formatPhotoTimestamp(photo.capturedAtMs, is24HourFormat, timeZone)?.let { add(it) }
        if (includeProject && !photo.projectName.isNullOrBlank()) {
            add(photo.projectName)
        }
        if (!photo.chainageText.isNullOrBlank()) {
            val sideSuffix = if (!photo.sideText.isNullOrBlank()) " (${photo.sideText})" else ""
            add("CH ${photo.chainageText}$sideSuffix")
        }
        if (!photo.locationName.isNullOrBlank()) {
            add(photo.locationName)
        }
        if (!photo.gpsLocationText.isNullOrBlank()) {
            add("GPS ${photo.gpsLocationText}")
        }
    }

    /**
     * Deletes only local temporary camera files created by the Weather export picker.
     * Never deletes or modifies user Gallery images.
     */
    fun cleanupTempFiles(photos: List<WeatherSitePhoto>) {
        photos.forEach { photo ->
            val path = photo.localTempFilePath
            if (photo.source == WeatherSitePhotoSource.CAMERA && !path.isNullOrBlank()) {
                runCatching {
                    val f = File(path)
                    if (f.exists() && f.absolutePath.contains(TEMP_CAPTURE_SUBDIR)) {
                        f.delete()
                    }
                }
            }
        }
    }

    private data class ExifBoundsInfo(
        val orientedWidth: Int,
        val orientedHeight: Int,
        val orientation: Int,
        val dateTakenMs: Long?,
        val gpsLatLon: Pair<Double, Double>?
    )

    private fun readExifAndBounds(context: Context, uri: Uri): ExifBoundsInfo {
        var orientation = ExifInterface.ORIENTATION_NORMAL
        var dateTakenMs: Long? = null
        var gpsLatLon: Pair<Double, Double>? = null

        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
                val rawDate = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                dateTakenMs = parseExifDate(rawDate)

                val latLong = FloatArray(2)
                @Suppress("DEPRECATION")
                if (exif.getLatLong(latLong)) {
                    val lat = latLong[0].toDouble()
                    val lon = latLong[1].toDouble()
                    if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) {
                        gpsLatLon = lat to lon
                    }
                }
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
        }

        val rawW = bounds.outWidth.coerceAtLeast(0)
        val rawH = bounds.outHeight.coerceAtLeast(0)
        val swap = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

        return ExifBoundsInfo(
            orientedWidth = if (swap) rawH else rawW,
            orientedHeight = if (swap) rawW else rawH,
            orientation = orientation,
            dateTakenMs = dateTakenMs,
            gpsLatLon = gpsLatLon
        )
    }

    private fun decodeAtTargetLongEdge(context: Context, uri: Uri, maxLongEdgePx: Int): Bitmap? {
        val exifOrientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return null

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        val rawLong = max(rawW, rawH)
        while ((rawLong / (sampleSize * 2)) >= maxLongEdgePx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val oriented = applyExifOrientation(decoded, exifOrientation)
        if (oriented !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }

        val curLong = max(oriented.width, oriented.height)
        if (curLong <= maxLongEdgePx) return oriented

        val scale = maxLongEdgePx.toFloat() / curLong.toFloat()
        val dstW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(oriented, dstW, dstH, true)
        if (scaled !== oriented && !oriented.isRecycled) {
            oriented.recycle()
        }
        return scaled
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun parseExifDate(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        val patterns = listOf("yyyy:MM:dd HH:mm:ss", "yyyy-MM-dd HH:mm:ss")
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }

    private fun queryMediaStoreDateTaken(context: Context, uri: Uri): Long? {
        return runCatching {
            val projection = arrayOf(MediaStore.Images.Media.DATE_TAKEN)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                    if (idx >= 0) {
                        val value = cursor.getLong(idx)
                        if (value > 0L) value else null
                    } else null
                } else null
            }
        }.getOrNull()
    }

    /**
     * Computes a center-fitted destination rectangle preserving exact aspect ratio without
     * cropping or stretching inside [container].
     */
    fun computeAspectFitRect(srcWidth: Int, srcHeight: Int, container: android.graphics.RectF): android.graphics.RectF {
        if (srcWidth <= 0 || srcHeight <= 0 || container.width() <= 0f || container.height() <= 0f) {
            return android.graphics.RectF(container)
        }
        val scale = min(container.width() / srcWidth.toFloat(), container.height() / srcHeight.toFloat())
        val drawW = srcWidth * scale
        val drawH = srcHeight * scale
        val left = container.centerX() - drawW / 2f
        val top = container.centerY() - drawH / 2f
        return android.graphics.RectF(left, top, left + drawW, top + drawH)
    }
}
