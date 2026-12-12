package com.example.ui.weather

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Target export mode initiated from the Weather Page unified Share menu.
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
 * Clear processing stages displayed during Weather Screenshot & Official PDF exports.
 */
enum class WeatherExportStage(val label: String) {
    PREPARING_PHOTOGRAPHS("Preparing photographs…"),
    CHECKING_IMAGE_ACCESS("Checking image access…"),
    PROCESSING_PHOTOGRAPHS("Processing photographs…"),
    GENERATING_REPORT("Generating report…"),
    VERIFYING_OUTPUT("Verifying output…"),
    OPENING_PREVIEW("Opening preview…")
}

/**
 * Specific, actionable failure categories for individual site photographs.
 */
enum class SitePhotoFailureReason(val title: String, val detail: String) {
    PERMISSION_EXPIRED(
        "Photo access permission expired",
        "Android revoked temporary access to this photo. Retry or re-select it from Gallery."
    ),
    FILE_NOT_FOUND(
        "Photo file not found",
        "This image could not be located on device storage or was moved/deleted."
    ),
    UNSUPPORTED_FORMAT(
        "Unsupported image format",
        "This file format could not be decoded as a supported image (JPEG, PNG, WebP, or HEIF)."
    ),
    CORRUPT_IMAGE(
        "Corrupt or empty image",
        "The selected photograph appears empty or damaged and could not be decoded."
    ),
    INSUFFICIENT_STORAGE(
        "Insufficient device storage",
        "Not enough free temporary storage is available on this device to process the photograph."
    ),
    OUT_OF_MEMORY(
        "Image too large for available memory",
        "Device memory was exhausted while decoding this high-resolution photograph."
    ),
    READ_ERROR(
        "Unable to read photograph",
        "An unexpected I/O error occurred while reading this photograph."
    )
}

/**
 * Optional site/surface photograph attached to a Weather Screenshot or Official PDF Report.
 *
 * Strictly preserves original image files and metadata:
 * - Original Gallery files are NEVER modified or overwritten.
 * - [stagedLocalPath] points to an app-controlled private cache copy created at selection/preparation
 *   time so Android 13/14/15 Photo Picker & Google Photos transient URI grants never expire mid-export.
 * - Captions are stored in memory only and never overwrite source image files.
 * - Missing GPS, chainage, side, or capture timestamps remain null and are never invented.
 */
data class WeatherSitePhoto(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val source: WeatherSitePhotoSource,
    val localTempFilePath: String? = null,
    val stagedLocalPath: String? = null,
    val displayName: String? = null,
    val mimeType: String? = null,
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

    val effectiveLocalFilePath: String?
        get() = stagedLocalPath?.takeIf { it.isNotBlank() }
            ?: localTempFilePath?.takeIf { it.isNotBlank() }

    val labelForUser: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: caption.trim().takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: if (source == WeatherSitePhotoSource.CAMERA) "Captured Site Photo" else "Selected Gallery Photo"
}

/**
 * Validated, orientation-corrected photograph ready for embedding into both Screenshot and PDF
 * export engines. Backed by an app-controlled local JPEG file on disk so multiple photos never
 * need to stay in RAM simultaneously.
 */
data class PreparedSitePhoto(
    val indexOneBased: Int,
    val photo: WeatherSitePhoto,
    val preparedFile: File,
    val widthPx: Int,
    val heightPx: Int
)

/**
 * Detailed diagnostic record for an individual photograph that failed access or decoding.
 */
data class FailedSitePhoto(
    val indexOneBased: Int,
    val photo: WeatherSitePhoto,
    val reason: SitePhotoFailureReason,
    val detailMessage: String,
    val thumbnail: Bitmap? = null
)

/**
 * Output of the shared [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline.
 */
data class SitePhotoPreparationResult(
    val prepared: List<PreparedSitePhoto>,
    val failed: List<FailedSitePhoto>
) {
    val allSucceeded: Boolean
        get() = failed.isEmpty()
}

/**
 * Shared local-only on-device photograph staging, Android 13/14/15 ContentResolver URI access,
 * EXIF metadata extraction, orientation correction, and memory-safe image preparation pipeline
 * used by BOTH Weather Screenshot and Official PDF Report exporters.
 *
 * Never uploads images, never modifies original user files, and never exposes private image data in logs.
 */
object WeatherSitePhotoProcessor {

    private const val TEMP_CAPTURE_SUBDIR = "weather_site_photos"
    private const val PREPARED_SUBDIR = "weather_site_photos_prepared"
    private const val MIN_FREE_CACHE_BYTES = 12L * 1024L * 1024L // 12 MB safety margin
    const val MAX_ATTACHED_PHOTOS = 12

    val QUICK_CAPTION_SUGGESTIONS = listOf(
        "Existing road surface condition",
        "DBM / BC laying activity",
        "Milling surface",
        "Tack coat application",
        "Glass Grid application",
        "Rainwater accumulation / wet surface",
        "Fog / low visibility conditions",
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
     * Stages a user-selected Gallery or Camera photograph into an app-controlled local cache copy
     * while the Android URI permission is freshly active, extracts authentic EXIF/MediaStore
     * metadata, and validates that the photograph is readable.
     *
     * Never modifies the original source image and never fabricates missing metadata.
     */
    fun stageAndExtractPhotoMetadata(
        context: Context,
        uri: Uri,
        source: WeatherSitePhotoSource,
        snapshot: WeatherReportSnapshot,
        localTempFilePath: String? = null,
        existingCaption: String = ""
    ): WeatherSitePhoto {
        // Best-effort persistable grant for document-provider URIs (quiet no-op for Photo Picker URIs)
        if (source == WeatherSitePhotoSource.GALLERY && uri.scheme.equals("content", ignoreCase = true)) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        val displayName = queryDisplayName(context, uri, localTempFilePath)
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()

        // Stage into an app-controlled private file immediately so Android 13–15 Photo Picker /
        // Google Photos transient read grants cannot expire before Screenshot or PDF generation.
        val stagedFile: File? = when {
            !localTempFilePath.isNullOrBlank() && File(localTempFilePath).let { it.exists() && it.length() > 0L } -> {
                File(localTempFilePath)
            }
            else -> runCatching { stageUriToLocalCache(context, uri, mimeType) }.getOrNull()
        }

        val exifInfo = if (stagedFile != null && stagedFile.exists() && stagedFile.length() > 0L) {
            readExifAndBoundsFromFile(stagedFile)
        } else {
            readExifAndBounds(context, uri)
        }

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
            stagedLocalPath = stagedFile?.absolutePath,
            displayName = displayName,
            mimeType = mimeType,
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
     * Backwards-compatible entry point delegating to [stageAndExtractPhotoMetadata].
     */
    fun extractPhotoMetadata(
        context: Context,
        uri: Uri,
        source: WeatherSitePhotoSource,
        snapshot: WeatherReportSnapshot,
        localTempFilePath: String? = null,
        existingCaption: String = ""
    ): WeatherSitePhoto = stageAndExtractPhotoMetadata(
        context = context,
        uri = uri,
        source = source,
        snapshot = snapshot,
        localTempFilePath = localTempFilePath,
        existingCaption = existingCaption
    )

    /**
     * Single shared photo preparation pipeline used by BOTH Weather Screenshot and Official PDF
     * export engines.
     *
     * Workflow:
     * 1. Preparing photographs & checking storage availability.
     * 2. Checking URI / staged file access (re-staging safely via ContentResolver if needed).
     * 3. Decoding each photo individually (ImageDecoder software allocator on API 28+ with
     *    BitmapFactory + EXIF matrix fallback) so JPEG, PNG, WebP, HEIC/HEIF, and large photos
     *    decode reliably without OOM or hardware-bitmap errors.
     * 4. Writing each verified, orientation-corrected photo into an app-controlled normalized JPEG
     *    file on disk, recycling the bitmap immediately so peak RAM stays minimal.
     * 5. Reporting individual per-photo failures without discarding healthy photos.
     */
    fun preparePhotosForExport(
        context: Context,
        photos: List<WeatherSitePhoto>,
        maxLongEdgePx: Int = 1800,
        onStageChange: ((WeatherExportStage) -> Unit)? = null
    ): SitePhotoPreparationResult {
        if (photos.isEmpty()) {
            return SitePhotoPreparationResult(emptyList(), emptyList())
        }

        onStageChange?.invoke(WeatherExportStage.PREPARING_PHOTOGRAPHS)
        val prepDir = File(context.cacheDir, PREPARED_SUBDIR).apply { mkdirs() }
        pruneOldPreparedFiles(prepDir)

        val prepared = mutableListOf<PreparedSitePhoto>()
        val failed = mutableListOf<FailedSitePhoto>()

        onStageChange?.invoke(WeatherExportStage.CHECKING_IMAGE_ACCESS)
        val stagedEntries = photos.mapIndexed { idx, photo ->
            val numberOneBased = idx + 1
            val accessOutcome = resolveAccessibleSourceFile(context, photo)
            Triple(numberOneBased, photo, accessOutcome)
        }

        onStageChange?.invoke(WeatherExportStage.PROCESSING_PHOTOGRAPHS)
        stagedEntries.forEach { (numberOneBased, photo, accessOutcome) ->
            val sourceFile = accessOutcome.file
            if (sourceFile == null) {
                failed.add(
                    FailedSitePhoto(
                        indexOneBased = numberOneBased,
                        photo = photo,
                        reason = accessOutcome.failureReason ?: SitePhotoFailureReason.READ_ERROR,
                        detailMessage = accessOutcome.detailMessage
                            ?: SitePhotoFailureReason.READ_ERROR.detail,
                        thumbnail = null
                    )
                )
                return@forEach
            }

            if (!hasSufficientCacheSpace(context.cacheDir)) {
                failed.add(
                    FailedSitePhoto(
                        indexOneBased = numberOneBased,
                        photo = photo,
                        reason = SitePhotoFailureReason.INSUFFICIENT_STORAGE,
                        detailMessage = SitePhotoFailureReason.INSUFFICIENT_STORAGE.detail,
                        thumbnail = null
                    )
                )
                return@forEach
            }

            val decodeOutcome = decodeSoftwareOrientedBitmapFromFile(
                file = sourceFile,
                maxLongEdgePx = maxLongEdgePx
            )
            val bitmap = decodeOutcome.bitmap
            if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
                // For content:// URIs only, try one final direct ContentResolver ImageDecoder pass
                val uriFallback = if (photo.uri.scheme.equals("content", ignoreCase = true) &&
                    decodeOutcome.failureReason != SitePhotoFailureReason.CORRUPT_IMAGE &&
                    decodeOutcome.failureReason != SitePhotoFailureReason.UNSUPPORTED_FORMAT
                ) {
                    decodeDirectFromUriSoftware(context, photo.uri, maxLongEdgePx)
                } else {
                    null
                }
                if (uriFallback != null && !uriFallback.isRecycled && uriFallback.width > 0 && uriFallback.height > 0) {
                    val saved = writeNormalizedPreparedPhoto(
                        prepDir = prepDir,
                        indexOneBased = numberOneBased,
                        photo = photo.copy(
                            stagedLocalPath = sourceFile.absolutePath,
                            widthPx = uriFallback.width,
                            heightPx = uriFallback.height
                        ),
                        bitmap = uriFallback
                    )
                    runCatching { uriFallback.recycle() }
                    if (saved != null) {
                        prepared.add(saved)
                    } else {
                        failed.add(
                            FailedSitePhoto(
                                indexOneBased = numberOneBased,
                                photo = photo,
                                reason = SitePhotoFailureReason.INSUFFICIENT_STORAGE,
                                detailMessage = "Unable to save processed photograph to temporary storage.",
                                thumbnail = null
                            )
                        )
                    }
                } else {
                    failed.add(
                        FailedSitePhoto(
                            indexOneBased = numberOneBased,
                            photo = photo,
                            reason = decodeOutcome.failureReason ?: SitePhotoFailureReason.CORRUPT_IMAGE,
                            detailMessage = decodeOutcome.detailMessage
                                ?: SitePhotoFailureReason.CORRUPT_IMAGE.detail,
                            thumbnail = null
                        )
                    )
                }
                return@forEach
            }

            val updatedPhoto = photo.copy(
                stagedLocalPath = sourceFile.absolutePath,
                widthPx = bitmap.width,
                heightPx = bitmap.height
            )
            val saved = writeNormalizedPreparedPhoto(
                prepDir = prepDir,
                indexOneBased = numberOneBased,
                photo = updatedPhoto,
                bitmap = bitmap
            )
            runCatching { bitmap.recycle() }

            if (saved != null) {
                prepared.add(saved)
            } else {
                failed.add(
                    FailedSitePhoto(
                        indexOneBased = numberOneBased,
                        photo = photo,
                        reason = SitePhotoFailureReason.INSUFFICIENT_STORAGE,
                        detailMessage = "Unable to save processed photograph to temporary storage.",
                        thumbnail = null
                    )
                )
            }
        }

        return SitePhotoPreparationResult(prepared = prepared, failed = failed)
    }

    /**
     * Decodes an already-prepared, orientation-corrected photograph from disk into a software
     * ARGB_8888 [Bitmap] bounded by [maxLongEdgePx]. Designed for one-photo-at-a-time streaming
     * during Screenshot composition and PDF page rendering.
     */
    fun decodePreparedPhoto(
        prepared: PreparedSitePhoto,
        maxLongEdgePx: Int = 1600
    ): Bitmap? {
        if (!prepared.preparedFile.exists() || prepared.preparedFile.length() <= 0L) return null
        return decodeSoftwareOrientedBitmapFromFile(
            file = prepared.preparedFile,
            maxLongEdgePx = maxLongEdgePx.coerceIn(128, 2200),
            applyExif = false // Already normalized & orientation-corrected during preparation
        ).bitmap
    }

    /**
     * Memory-safe, EXIF-orientation-preserving software bitmap decoder for previews, screenshots,
     * and PDF embedding. Uses app-staged local file first when available, then ContentResolver
     * with ImageDecoder (API 28+) and BitmapFactory fallback.
     */
    fun decodeOrientedBitmap(
        context: Context,
        photo: WeatherSitePhoto,
        maxLongEdgePx: Int = 1600
    ): Bitmap? {
        val safeMax = maxLongEdgePx.coerceIn(128, 2400)
        val localPath = photo.effectiveLocalFilePath
        if (!localPath.isNullOrBlank()) {
            val f = File(localPath)
            if (f.exists() && f.length() > 0L) {
                val fromFile = decodeSoftwareOrientedBitmapFromFile(f, safeMax).bitmap
                if (fromFile != null && !fromFile.isRecycled) return fromFile
            }
        }
        return decodeOrientedBitmap(context, photo.uri, safeMax)
    }

    /**
     * Memory-safe, EXIF-orientation-preserving software bitmap decoder from a [Uri].
     */
    fun decodeOrientedBitmap(
        context: Context,
        uri: Uri,
        maxLongEdgePx: Int = 1600
    ): Bitmap? {
        val safeMax = maxLongEdgePx.coerceIn(128, 2400)
        // Direct file:// URI shortcut
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists() && f.length() > 0L) {
                    val bmp = decodeSoftwareOrientedBitmapFromFile(f, safeMax).bitmap
                    if (bmp != null && !bmp.isRecycled) return bmp
                }
            }
        }
        // Try ImageDecoder software path on API 28+ first (handles HEIC/HEIF/WebP/PNG/JPEG + EXIF)
        val direct = decodeDirectFromUriSoftware(context, uri, safeMax)
        if (direct != null && !direct.isRecycled) return direct

        // Fallback to stream-based BitmapFactory + EXIF matrix rotation
        return try {
            decodeAtTargetLongEdgeViaStreams(context, uri, safeMax)
        } catch (_: OutOfMemoryError) {
            runCatching { decodeAtTargetLongEdgeViaStreams(context, uri, (safeMax / 2).coerceAtLeast(256)) }.getOrNull()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lightweight thumbnail decoder for the photo manager UI and error-recovery cards.
     */
    fun decodeThumbnail(context: Context, photo: WeatherSitePhoto, maxEdgePx: Int = 360): Bitmap? =
        decodeOrientedBitmap(context, photo, maxLongEdgePx = maxEdgePx)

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
     * Deletes ONLY private app cache copies created inside [TEMP_CAPTURE_SUBDIR] or [PREPARED_SUBDIR].
     * Never deletes or modifies user Gallery images.
     */
    fun cleanupTempFiles(photos: List<WeatherSitePhoto>) {
        photos.forEach { photo ->
            listOfNotNull(photo.localTempFilePath, photo.stagedLocalPath).distinct().forEach { path ->
                runCatching {
                    val f = File(path)
                    if (f.exists() && (
                            f.absolutePath.contains(TEMP_CAPTURE_SUBDIR) ||
                                f.absolutePath.contains(PREPARED_SUBDIR)
                            )
                    ) {
                        f.delete()
                    }
                }
            }
        }
    }

    /**
     * Cleans up temporary normalized files produced by [preparePhotosForExport].
     */
    fun cleanupPreparedFiles(prepared: List<PreparedSitePhoto>) {
        prepared.forEach { item ->
            runCatching {
                if (item.preparedFile.exists() && item.preparedFile.absolutePath.contains(PREPARED_SUBDIR)) {
                    item.preparedFile.delete()
                }
            }
        }
    }

    /**
     * Computes a center-fitted destination rectangle preserving exact aspect ratio without
     * cropping or stretching inside [container].
     */
    fun computeAspectFitRect(srcWidth: Int, srcHeight: Int, container: RectF): RectF {
        if (srcWidth <= 0 || srcHeight <= 0 || container.width() <= 0f || container.height() <= 0f) {
            return RectF(container)
        }
        val scale = min(container.width() / srcWidth.toFloat(), container.height() / srcHeight.toFloat())
        val drawW = srcWidth * scale
        val drawH = srcHeight * scale
        val left = container.centerX() - drawW / 2f
        val top = container.centerY() - drawH / 2f
        return RectF(left, top, left + drawW, top + drawH)
    }

    // -------------------------------------------------------------------------
    // INTERNAL ACCESS, STAGING & MULTI-ENGINE SOFTWARE DECODING
    // -------------------------------------------------------------------------

    private data class AccessOutcome(
        val file: File?,
        val failureReason: SitePhotoFailureReason? = null,
        val detailMessage: String? = null
    )

    private data class DecodeOutcome(
        val bitmap: Bitmap?,
        val failureReason: SitePhotoFailureReason? = null,
        val detailMessage: String? = null
    )

    private fun resolveAccessibleSourceFile(context: Context, photo: WeatherSitePhoto): AccessOutcome {
        // 1. Prefer already-staged private local copy if intact
        val existingPath = photo.effectiveLocalFilePath
        if (!existingPath.isNullOrBlank()) {
            val f = File(existingPath)
            if (f.exists() && f.canRead() && f.length() > 0L) {
                return AccessOutcome(file = f)
            }
        }

        // 2. Direct file:// URI support
        if (photo.uri.scheme.equals("file", ignoreCase = true)) {
            val path = photo.uri.path
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists() && f.canRead() && f.length() > 0L) {
                    return AccessOutcome(file = f)
                }
                return AccessOutcome(
                    file = null,
                    failureReason = SitePhotoFailureReason.FILE_NOT_FOUND,
                    detailMessage = SitePhotoFailureReason.FILE_NOT_FOUND.detail
                )
            }
        }

        // 3. Stage content:// URI once into app cache with detailed exception classification
        if (!hasSufficientCacheSpace(context.cacheDir)) {
            return AccessOutcome(
                file = null,
                failureReason = SitePhotoFailureReason.INSUFFICIENT_STORAGE,
                detailMessage = SitePhotoFailureReason.INSUFFICIENT_STORAGE.detail
            )
        }

        return try {
            val staged = stageUriToLocalCache(context, photo.uri, photo.mimeType)
            if (staged != null && staged.exists() && staged.length() > 0L) {
                AccessOutcome(file = staged)
            } else {
                AccessOutcome(
                    file = null,
                    failureReason = SitePhotoFailureReason.CORRUPT_IMAGE,
                    detailMessage = "Selected image returned empty content from provider."
                )
            }
        } catch (_: SecurityException) {
            AccessOutcome(
                file = null,
                failureReason = SitePhotoFailureReason.PERMISSION_EXPIRED,
                detailMessage = SitePhotoFailureReason.PERMISSION_EXPIRED.detail
            )
        } catch (_: FileNotFoundException) {
            AccessOutcome(
                file = null,
                failureReason = SitePhotoFailureReason.FILE_NOT_FOUND,
                detailMessage = SitePhotoFailureReason.FILE_NOT_FOUND.detail
            )
        } catch (ioe: IOException) {
            val msg = ioe.message.orEmpty()
            val reason = if (msg.contains("ENOSPC", ignoreCase = true) || msg.contains("No space", ignoreCase = true)) {
                SitePhotoFailureReason.INSUFFICIENT_STORAGE
            } else {
                SitePhotoFailureReason.READ_ERROR
            }
            AccessOutcome(file = null, failureReason = reason, detailMessage = reason.detail)
        } catch (_: Exception) {
            AccessOutcome(
                file = null,
                failureReason = SitePhotoFailureReason.READ_ERROR,
                detailMessage = SitePhotoFailureReason.READ_ERROR.detail
            )
        }
    }

    /**
     * Copies a [Uri] stream ONCE into an app-controlled local staging file under `cacheDir/weather_site_photos/`.
     * Tries `openInputStream`, then `openAssetFileDescriptor`, then `openFileDescriptor` so Gallery,
     * Android 13–15 Photo Picker, Google Photos, and Document Providers all work seamlessly.
     */
    private fun stageUriToLocalCache(context: Context, uri: Uri, mimeType: String?): File? {
        val dir = File(context.cacheDir, TEMP_CAPTURE_SUBDIR).apply { mkdirs() }
        val ext = extensionForMime(mimeType)
        val outFile = File(dir, "staged_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.$ext")

        var copiedBytes = 0L
        val stream = openResilientInputStream(context, uri) ?: throw FileNotFoundException("Unable to open image stream.")
        try {
            stream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        copiedBytes += read
                    }
                    output.flush()
                }
            }
        } catch (t: Throwable) {
            runCatching { if (outFile.exists()) outFile.delete() }
            throw t
        }

        if (copiedBytes <= 0L || !outFile.exists() || outFile.length() <= 0L) {
            runCatching { outFile.delete() }
            return null
        }
        return outFile
    }

    private fun openResilientInputStream(context: Context, uri: Uri): InputStream? {
        val cr = context.contentResolver
        // 1. Standard ContentResolver input stream
        val direct = try {
            cr.openInputStream(uri)
        } catch (se: SecurityException) {
            throw se
        } catch (_: Exception) {
            null
        }
        if (direct != null) return direct

        // 2. AssetFileDescriptor fallback (handles some Google Photos / cloud / virtual providers)
        val afdStream = try {
            cr.openAssetFileDescriptor(uri, "r")?.createInputStream()
        } catch (se: SecurityException) {
            throw se
        } catch (_: Exception) {
            null
        }
        if (afdStream != null) return afdStream

        // 3. ParcelFileDescriptor fallback
        val pfd = try {
            cr.openFileDescriptor(uri, "r")
        } catch (se: SecurityException) {
            throw se
        } catch (_: Exception) {
            null
        }
        if (pfd != null) {
            return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)
        }

        // 4. Direct local file path fallback if file://
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val p = uri.path
            if (!p.isNullOrBlank()) {
                val f = File(p)
                if (f.exists() && f.canRead()) return f.inputStream()
            }
        }
        return null
    }

    /**
     * Decodes a local file into an orientation-corrected **software** ARGB_8888 [Bitmap] bounded by
     * [maxLongEdgePx].
     *
     * Uses `ImageDecoder` on API 28+ (Android 9–15) with `ALLOCATOR_SOFTWARE` (natively supports
     * JPEG, PNG, WebP, HEIC/HEIF, AVIF, UltraHDR, and EXIF rotation), with automatic fallback to
     * `BitmapFactory.decodeFile` + `ExifInterface` matrix rotation.
     */
    private fun decodeSoftwareOrientedBitmapFromFile(
        file: File,
        maxLongEdgePx: Int,
        applyExif: Boolean = true
    ): DecodeOutcome {
        if (!file.exists() || !file.canRead()) {
            return DecodeOutcome(null, SitePhotoFailureReason.FILE_NOT_FOUND, SitePhotoFailureReason.FILE_NOT_FOUND.detail)
        }
        if (file.length() <= 0L) {
            return DecodeOutcome(null, SitePhotoFailureReason.CORRUPT_IMAGE, SitePhotoFailureReason.CORRUPT_IMAGE.detail)
        }
        val headerFailure = validateImageHeaderSignature(file)
        if (headerFailure != null) {
            return DecodeOutcome(null, headerFailure, headerFailure.detail)
        }

        val safeMax = maxLongEdgePx.coerceIn(128, 2400)

        // Engine 1 (API 28+): Android ImageDecoder with explicit SOFTWARE allocator (never HARDWARE!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val imageDecoderResult = try {
                val src = ImageDecoder.createSource(file)
                val decoded = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val longEdge = max(srcW, srcH)
                    if (longEdge > safeMax && srcW > 0 && srcH > 0) {
                        val scale = safeMax.toFloat() / longEdge.toFloat()
                        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(dstW, dstH)
                    }
                }
                ensureSoftwareArgbBitmap(decoded)
            } catch (_: OutOfMemoryError) {
                return decodeWithHalfResolutionFallback(file, safeMax, applyExif)
            } catch (_: Throwable) {
                null
            }
            if (imageDecoderResult != null && !imageDecoderResult.isRecycled &&
                imageDecoderResult.width > 0 && imageDecoderResult.height > 0
            ) {
                return DecodeOutcome(bitmap = imageDecoderResult)
            }
        }

        // Engine 2: BitmapFactory.decodeFile + explicit ExifInterface rotation
        return decodeViaBitmapFactoryFromFile(file, safeMax, applyExif)
    }

    /**
     * Checks magic-byte signatures for standard image formats (JPEG, PNG, WebP, HEIF/HEIC/AVIF,
     * GIF, BMP, TIFF/DNG, ICO) so truncated or non-image files are rejected and classified accurately.
     * Returns null when the file matches a supported image header.
     */
    private fun validateImageHeaderSignature(file: File): SitePhotoFailureReason? {
        val length = file.length()
        if (length < 12L) return SitePhotoFailureReason.CORRUPT_IMAGE
        val header = ByteArray(16)
        val read = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(0)
        if (read < 12) return SitePhotoFailureReason.CORRUPT_IMAGE

        fun b(i: Int): Int = header[i].toInt() and 0xFF

        val isJpeg = b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF
        val isPng = b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 &&
            b(4) == 0x0D && b(5) == 0x0A && b(6) == 0x1A && b(7) == 0x0A
        val isWebp = b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
            b(8) == 0x57 && b(9) == 0x45 && b(10) == 0x42 && b(11) == 0x50
        val isGif = b(0) == 0x47 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x38
        val isBmp = b(0) == 0x42 && b(1) == 0x4D
        // ISO BMFF container (HEIC / HEIF / AVIF): bytes 4..7 == "ftyp"
        val isIsoBmffImage = b(4) == 0x66 && b(5) == 0x74 && b(6) == 0x79 && b(7) == 0x70
        val isTiff = (b(0) == 0x49 && b(1) == 0x49 && b(2) == 0x2A && b(3) == 0x00) ||
            (b(0) == 0x4D && b(1) == 0x4D && b(2) == 0x00 && b(3) == 0x2A)
        val isIco = b(0) == 0x00 && b(1) == 0x00 && b(2) == 0x01 && b(3) == 0x00

        if (isJpeg || isPng || isWebp || isGif || isBmp || isIsoBmffImage || isTiff || isIco) {
            return null
        }
        return if (length < 64L) SitePhotoFailureReason.CORRUPT_IMAGE else SitePhotoFailureReason.UNSUPPORTED_FORMAT
    }

    private fun decodeWithHalfResolutionFallback(
        file: File,
        maxLongEdgePx: Int,
        applyExif: Boolean
    ): DecodeOutcome {
        val half = (maxLongEdgePx / 2).coerceAtLeast(320)
        return try {
            val res = decodeViaBitmapFactoryFromFile(file, half, applyExif)
            if (res.bitmap != null) res
            else DecodeOutcome(null, SitePhotoFailureReason.OUT_OF_MEMORY, SitePhotoFailureReason.OUT_OF_MEMORY.detail)
        } catch (_: OutOfMemoryError) {
            DecodeOutcome(null, SitePhotoFailureReason.OUT_OF_MEMORY, SitePhotoFailureReason.OUT_OF_MEMORY.detail)
        }
    }

    private fun decodeViaBitmapFactoryFromFile(
        file: File,
        maxLongEdgePx: Int,
        applyExif: Boolean
    ): DecodeOutcome {
        val exifOrientation = if (applyExif) {
            runCatching {
                ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) {
            val isUnsupported = boundsOpts.outMimeType == null && file.length() > 16L
            val reason = if (isUnsupported) SitePhotoFailureReason.UNSUPPORTED_FORMAT else SitePhotoFailureReason.CORRUPT_IMAGE
            return DecodeOutcome(null, reason, reason.detail)
        }

        var sampleSize = 1
        val rawLong = max(rawW, rawH)
        while ((rawLong / (sampleSize * 2)) >= maxLongEdgePx) {
            sampleSize *= 2
        }

        return try {
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                ?: return DecodeOutcome(
                    null,
                    SitePhotoFailureReason.CORRUPT_IMAGE,
                    SitePhotoFailureReason.CORRUPT_IMAGE.detail
                )

            val oriented = if (applyExif) applyExifOrientation(decoded, exifOrientation) else decoded
            if (oriented !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }

            val curLong = max(oriented.width, oriented.height)
            val finalBmp = if (curLong <= maxLongEdgePx) {
                oriented
            } else {
                val scale = maxLongEdgePx.toFloat() / curLong.toFloat()
                val dstW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
                val dstH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(oriented, dstW, dstH, true)
                if (scaled !== oriented && !oriented.isRecycled) {
                    oriented.recycle()
                }
                scaled
            }
            DecodeOutcome(bitmap = ensureSoftwareArgbBitmap(finalBmp))
        } catch (_: OutOfMemoryError) {
            DecodeOutcome(null, SitePhotoFailureReason.OUT_OF_MEMORY, SitePhotoFailureReason.OUT_OF_MEMORY.detail)
        } catch (_: Exception) {
            DecodeOutcome(null, SitePhotoFailureReason.CORRUPT_IMAGE, SitePhotoFailureReason.CORRUPT_IMAGE.detail)
        }
    }

    private fun decodeDirectFromUriSoftware(
        context: Context,
        uri: Uri,
        maxLongEdgePx: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val src = ImageDecoder.createSource(context.contentResolver, uri)
            val decoded = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val srcW = info.size.width
                val srcH = info.size.height
                val longEdge = max(srcW, srcH)
                if (longEdge > maxLongEdgePx && srcW > 0 && srcH > 0) {
                    val scale = maxLongEdgePx.toFloat() / longEdge.toFloat()
                    val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                    val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                    decoder.setTargetSize(dstW, dstH)
                }
            }
            ensureSoftwareArgbBitmap(decoded)
        }.getOrNull()
    }

    private fun ensureSoftwareArgbBitmap(bitmap: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        if (!isHardware && bitmap.config == Bitmap.Config.ARGB_8888) {
            return bitmap
        }
        val copy = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        if (copy != null && copy !== bitmap) {
            runCatching { bitmap.recycle() }
            return copy
        }
        return bitmap
    }

    private fun writeNormalizedPreparedPhoto(
        prepDir: File,
        indexOneBased: Int,
        photo: WeatherSitePhoto,
        bitmap: Bitmap
    ): PreparedSitePhoto? {
        val outFile = File(
            prepDir,
            "prep_${indexOneBased}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg"
        )
        return try {
            FileOutputStream(outFile).use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                out.flush()
                if (!ok) {
                    runCatching { outFile.delete() }
                    return null
                }
            }
            if (!outFile.exists() || outFile.length() <= 0L) {
                runCatching { outFile.delete() }
                return null
            }
            PreparedSitePhoto(
                indexOneBased = indexOneBased,
                photo = photo,
                preparedFile = outFile,
                widthPx = bitmap.width,
                heightPx = bitmap.height
            )
        } catch (_: Exception) {
            runCatching { if (outFile.exists()) outFile.delete() }
            null
        }
    }

    private data class ExifBoundsInfo(
        val orientedWidth: Int,
        val orientedHeight: Int,
        val orientation: Int,
        val dateTakenMs: Long?,
        val gpsLatLon: Pair<Double, Double>?
    )

    private fun readExifAndBoundsFromFile(file: File): ExifBoundsInfo {
        var orientation = ExifInterface.ORIENTATION_NORMAL
        var dateTakenMs: Long? = null
        var gpsLatLon: Pair<Double, Double>? = null

        runCatching {
            val exif = ExifInterface(file.absolutePath)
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

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }

        var rawW = bounds.outWidth.coerceAtLeast(0)
        var rawH = bounds.outHeight.coerceAtLeast(0)

        // Fallback to ImageDecoder header inspection on API 28+ for HEIF/HEIC/AVIF files
        if ((rawW <= 0 || rawH <= 0) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val src = ImageDecoder.createSource(file)
                val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    rawW = info.size.width
                    rawH = info.size.height
                    decoder.setTargetSize(16, 16)
                }
                if (!bmp.isRecycled) bmp.recycle()
                // ImageDecoder already returns post-EXIF dimensions
                return ExifBoundsInfo(
                    orientedWidth = rawW,
                    orientedHeight = rawH,
                    orientation = orientation,
                    dateTakenMs = dateTakenMs,
                    gpsLatLon = gpsLatLon
                )
            }
        }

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

    private fun decodeAtTargetLongEdgeViaStreams(context: Context, uri: Uri, maxLongEdgePx: Int): Bitmap? {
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

    private fun queryDisplayName(context: Context, uri: Uri, localTempFilePath: String?): String? {
        if (!localTempFilePath.isNullOrBlank()) {
            val name = File(localTempFilePath).name
            if (name.isNotBlank()) return name
        }
        if (uri.scheme.equals("content", ignoreCase = true)) {
            val fromCursor = runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
                    } else null
                }
            }.getOrNull()
            if (!fromCursor.isNullOrBlank()) return fromCursor
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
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

    private fun extensionForMime(mimeType: String?): String = when (mimeType?.lowercase(Locale.US)) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic", "image/heif" -> "heic"
        "image/avif" -> "avif"
        else -> "jpg"
    }

    private fun hasSufficientCacheSpace(dir: File): Boolean {
        return runCatching {
            val usable = dir.usableSpace
            if (usable > 0L) {
                usable >= MIN_FREE_CACHE_BYTES
            } else {
                val stat = StatFs(dir.absolutePath)
                stat.availableBytes >= MIN_FREE_CACHE_BYTES
            }
        }.getOrDefault(true)
    }

    private fun pruneOldPreparedFiles(dir: File) {
        val existing = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        if (existing.size > 24) {
            existing.drop(24).forEach { runCatching { it.delete() } }
        }
    }
}
