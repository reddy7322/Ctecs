package com.example.ui.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.model.WeatherConditionType
import java.io.File
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Minimal, stylish, dynamic 16:9 landscape weather summary screenshot renderer (1920x1080).
 *
 * Intentionally distinct from the official multi-page A4 PDF report:
 * - Generous AMOLED negative space, subtle CTECS blue accents, and weather-reactive atmospheric graphics.
 * - Large, sharp temperature typography with a prominent vector weather icon.
 * - Refined compact cards for Rain, Wind, Humidity, and Sunrise/Sunset.
 * - Compact next-hours forecast strip (up to 8 hours) and one concise Highway Site Advisory.
 * - Zero dense tables, unnecessary charts, or overcrowding.
 */
object WeatherReportImageRenderer {

    const val REPORT_WIDTH = 1920
    const val REPORT_HEIGHT = 1080
    const val REPORT_HEIGHT_WITH_INLINE_PHOTOS = 1480
    const val MAX_PHOTOS_PER_GALLERY_PAGE = 4

    private data class DecodedSitePhoto(
        val indexOneBased: Int,
        val photo: WeatherSitePhoto,
        val bitmap: Bitmap
    )

    private val COLOR_BG = Color.parseColor("#03060C")
    private val COLOR_CARD = Color.parseColor("#0A1220")
    private val COLOR_CARD_BORDER = Color.parseColor("#1D2E4A")
    private val COLOR_CTECS_BLUE = Color.parseColor("#2589FF")
    private val COLOR_CTECS_CYAN = Color.parseColor("#38BDF8")
    private val COLOR_TEXT_PRIMARY = Color.parseColor("#F8FAFC")
    private val COLOR_TEXT_SECONDARY = Color.parseColor("#CBD5E1")
    private val COLOR_TEXT_MUTED = Color.parseColor("#8FA3BF")

    private val COLOR_GREEN = Color.parseColor("#22C55E")
    private val COLOR_GREEN_BG = Color.parseColor("#103021")
    private val COLOR_AMBER = Color.parseColor("#F59E0B")
    private val COLOR_AMBER_BG = Color.parseColor("#33240B")
    private val COLOR_RED = Color.parseColor("#EF4444")
    private val COLOR_RED_BG = Color.parseColor("#361419")
    private val COLOR_SLATE = Color.parseColor("#94A3B8")
    private val COLOR_SLATE_BG = Color.parseColor("#182233")
    private val COLOR_BLUE_BG = Color.parseColor("#102442")

    private val TYPEFACE_REGULAR = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val TYPEFACE_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val TYPEFACE_BOLD = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    /**
     * Validated output of generating high-resolution Weather Summary PNG file(s).
     */
    data class GeneratedWeatherScreenshotResult(
        val model: WeatherReportDataModel,
        val pngFiles: List<File>,
        val embeddedPhotoCount: Int,
        val timeZone: TimeZone
    )

    /**
     * Renders the single minimal, stylish 16:9 weather summary screenshot (no site photos).
     */
    fun renderReportPages(model: WeatherReportDataModel): List<Bitmap> =
        listOf(renderStylishSummary(model))

    /**
     * Renders the Weather Screenshot from already-prepared, validated site photographs produced by
     * the shared [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline.
     *
     * Decodes each prepared photograph on demand, composites it preserving aspect ratio and
     * orientation, and recycles every source bitmap immediately in `finally`.
     */
    fun renderReportPagesFromPrepared(
        model: WeatherReportDataModel,
        preparedPhotos: List<PreparedSitePhoto>
    ): Pair<List<Bitmap>, Int> {
        if (preparedPhotos.isEmpty()) {
            return renderReportPages(model) to 0
        }

        val tz = model.snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault()
        val decoded = mutableListOf<DecodedSitePhoto>()
        try {
            preparedPhotos.forEach { item ->
                val bmp = WeatherSitePhotoProcessor.decodePreparedPhoto(
                    prepared = item,
                    maxLongEdgePx = 1400
                )
                if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                    decoded.add(
                        DecodedSitePhoto(
                            indexOneBased = item.indexOneBased,
                            photo = item.photo,
                            bitmap = bmp
                        )
                    )
                }
            }
            if (decoded.isEmpty()) {
                throw IllegalStateException("Decoded site photographs could not be composited into the screenshot.")
            }

            val pages = if (decoded.size <= 2) {
                listOf(renderStylishSummaryWithInlinePhotos(model, decoded, tz))
            } else {
                val photoChunks = decoded.chunked(MAX_PHOTOS_PER_GALLERY_PAGE)
                val totalPages = 1 + photoChunks.size
                val out = ArrayList<Bitmap>(totalPages)
                out.add(
                    renderStylishSummary(
                        model = model,
                        footerPageNote = "${decoded.size} Site Photos Attached  •  Page 1 of $totalPages"
                    )
                )
                photoChunks.forEachIndexed { chunkIdx, chunk ->
                    out.add(
                        renderSitePhotoGalleryPage(
                            model = model,
                            photos = chunk,
                            totalPhotos = decoded.size,
                            pageNumber = chunkIdx + 2,
                            totalPages = totalPages,
                            timeZone = tz
                        )
                    )
                }
                out
            }
            return pages to decoded.size
        } finally {
            decoded.forEach { item ->
                if (!item.bitmap.isRecycled) {
                    runCatching { item.bitmap.recycle() }
                }
            }
        }
    }

    /**
     * Renders the Weather Screenshot with optional attached site photographs using the shared
     * [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline:
     * - 0 photos: exact unchanged 1920x1080 dark AMOLED summary image.
     * - 1–2 photos: single wide landscape image (1920x1480) keeping weather info visually dominant
     *   with a stylish compact Site Photographs gallery section directly below.
     * - 3+ photos: coordinated multi-image 16:9 (1920x1080) report — Page 1 is the dominant Weather
     *   Summary and Page 2+ are matching dark AMOLED Site Photographs gallery pages (up to 4 per page).
     */
    fun renderReportPages(
        model: WeatherReportDataModel,
        context: Context,
        sitePhotos: List<WeatherSitePhoto>
    ): List<Bitmap> {
        if (sitePhotos.isEmpty()) {
            return renderReportPages(model)
        }
        val prep = WeatherSitePhotoProcessor.preparePhotosForExport(
            context = context,
            photos = sitePhotos,
            maxLongEdgePx = 1400
        )
        try {
            if (prep.prepared.isEmpty()) {
                val firstErr = prep.failed.firstOrNull()?.detailMessage
                    ?: "Selected site photographs could not be read for screenshot export."
                throw IllegalStateException(firstErr)
            }
            return renderReportPagesFromPrepared(model, prep.prepared).first
        } finally {
            WeatherSitePhotoProcessor.cleanupPreparedFiles(prep.prepared)
        }
    }

    /**
     * Generates, writes to share cache, and validates the actual PNG file(s) from [preparedPhotos],
     * ensuring the preview displays and shares the exact validated PNG artifacts.
     */
    fun generateAndValidateScreenshotFiles(
        context: Context,
        model: WeatherReportDataModel,
        preparedPhotos: List<PreparedSitePhoto> = emptyList(),
        onStageChange: ((WeatherExportStage) -> Unit)? = null
    ): GeneratedWeatherScreenshotResult {
        onStageChange?.invoke(WeatherExportStage.GENERATING_REPORT)
        val tz = model.snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault()
        val (bitmaps, embeddedCount) = renderReportPagesFromPrepared(model, preparedPhotos)
        val pngFiles = try {
            WeatherReportFileHelper.writeBitmapsToShareCache(
                context = context,
                bitmaps = bitmaps,
                generatedAtMs = model.snapshot.generatedAtMs,
                timeZone = tz
            )
        } finally {
            bitmaps.forEach { bmp ->
                if (!bmp.isRecycled) runCatching { bmp.recycle() }
            }
        }

        onStageChange?.invoke(WeatherExportStage.VERIFYING_OUTPUT)
        if (pngFiles.isEmpty() || pngFiles.any { !WeatherReportFileHelper.validatePngFile(it) }) {
            throw IllegalStateException("Generated weather PNG file failed integrity verification.")
        }
        if (preparedPhotos.isNotEmpty() && embeddedCount < preparedPhotos.size) {
            throw IllegalStateException(
                "Only $embeddedCount of ${preparedPhotos.size} selected photographs could be embedded in the screenshot."
            )
        }

        runCatching {
            val analytics = com.example.analytics.LocalUsageAnalyticsStore.getInstance(context)
            analytics.recordWeatherReportGenerated()
            analytics.recordScreenshotOrPdfExport()
        }

        return GeneratedWeatherScreenshotResult(
            model = model,
            pngFiles = pngFiles,
            embeddedPhotoCount = embeddedCount,
            timeZone = tz
        )
    }

    fun renderStylishSummary(
        model: WeatherReportDataModel,
        footerPageNote: String? = null
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(REPORT_WIDTH, REPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        drawDynamicWeatherAtmosphere(canvas, model.currentDetails, REPORT_HEIGHT)
        drawTopHeader(canvas, model)
        drawHeroSection(canvas, model)
        drawRefinedMetricCards(canvas, model)
        drawNextHoursStrip(canvas, model)
        drawHighwayAdvisoryBanner(canvas, model)
        drawMinimalFooter(canvas, model, footerY = 1018f, rightOverride = footerPageNote)

        return bitmap
    }

    private fun renderStylishSummaryWithInlinePhotos(
        model: WeatherReportDataModel,
        photos: List<DecodedSitePhoto>,
        timeZone: TimeZone
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(REPORT_WIDTH, REPORT_HEIGHT_WITH_INLINE_PHOTOS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        drawDynamicWeatherAtmosphere(canvas, model.currentDetails, REPORT_HEIGHT_WITH_INLINE_PHOTOS)
        drawTopHeader(canvas, model)
        drawHeroSection(canvas, model)
        drawRefinedMetricCards(canvas, model)
        drawNextHoursStrip(canvas, model)
        drawHighwayAdvisoryBanner(canvas, model)
        drawInlineSitePhotosSection(canvas, model, photos, timeZone)
        drawMinimalFooter(canvas, model, footerY = 1432f)

        return bitmap
    }

    private fun drawInlineSitePhotosSection(
        canvas: Canvas,
        model: WeatherReportDataModel,
        photos: List<DecodedSitePhoto>,
        timeZone: TimeZone
    ) {
        val container = RectF(64f, 990f, REPORT_WIDTH - 64f, 1392f)
        drawGlassCard(canvas, container)

        canvas.drawText(
            "SITE PHOTOGRAPHS",
            container.left + 28f,
            container.top + 38f,
            textPaint(15f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        )
        val countLabel = if (photos.size == 1) "1 SITE PHOTO ATTACHED" else "${photos.size} SITE PHOTOS ATTACHED"
        drawPillBadge(
            canvas = canvas,
            text = countLabel,
            rightX = container.right - 24f,
            centerY = container.top + 32f,
            bgColor = COLOR_BLUE_BG,
            textColor = COLOR_CTECS_CYAN,
            borderColor = COLOR_CTECS_BLUE,
            fontSize = 12f
        )

        val innerTop = container.top + 56f
        val innerBottom = container.bottom - 20f
        val innerLeft = container.left + 24f
        val innerRight = container.right - 24f

        if (photos.size == 1) {
            val item = photos.first()
            // Horizontal feature card: crisp aspect-fitted photo on left, rich metadata & caption on right
            val cardRect = RectF(innerLeft, innerTop, innerRight, innerBottom)
            drawSubPanel(canvas, cardRect, Color.parseColor("#060D1A"), Color.parseColor("#1D3354"), 16f)

            val photoFrame = RectF(cardRect.left + 16f, cardRect.top + 14f, cardRect.left + 720f, cardRect.bottom - 14f)
            drawFramedSitePhoto(canvas, item, photoFrame)

            val metaX = photoFrame.right + 28f
            val metaMaxW = cardRect.right - metaX - 24f
            canvas.drawText(
                "PHOTO 01  •  ${if (item.photo.source == WeatherSitePhotoSource.CAMERA) "CAPTURED AT SITE" else "SITE ARCHIVE"}",
                metaX,
                cardRect.top + 48f,
                textPaint(14f, COLOR_CTECS_CYAN, TYPEFACE_BOLD)
            )
            val caption = item.photo.caption.trim().ifBlank { "Highway site & surface condition photograph" }
            drawWrappedText(
                canvas = canvas,
                text = caption,
                x = metaX,
                startY = cardRect.top + 88f,
                maxWidth = metaMaxW,
                lineHeight = 32f,
                maxLines = 3,
                paint = textPaint(24f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
            )

            val metaParts = WeatherSitePhotoProcessor.buildMetadataParts(
                photo = item.photo,
                is24HourFormat = model.snapshot.is24HourFormat,
                timeZone = timeZone,
                includeProject = true
            )
            if (metaParts.isNotEmpty()) {
                drawWrappedText(
                    canvas = canvas,
                    text = metaParts.joinToString("   •   "),
                    x = metaX,
                    startY = cardRect.bottom - 56f,
                    maxWidth = metaMaxW,
                    lineHeight = 24f,
                    maxLines = 2,
                    paint = textPaint(16.5f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM)
                )
            }
        } else {
            val gap = 22f
            val cardW = (innerRight - innerLeft - gap) / 2f
            photos.take(2).forEachIndexed { idx, item ->
                val left = innerLeft + idx * (cardW + gap)
                val cardRect = RectF(left, innerTop, left + cardW, innerBottom)
                drawSubPanel(canvas, cardRect, Color.parseColor("#060D1A"), Color.parseColor("#1D3354"), 16f)

                val photoFrame = RectF(cardRect.left + 14f, cardRect.top + 14f, cardRect.left + 388f, cardRect.bottom - 14f)
                drawFramedSitePhoto(canvas, item, photoFrame)

                val metaX = photoFrame.right + 20f
                val metaMaxW = cardRect.right - metaX - 18f
                canvas.drawText(
                    "PHOTO ${String.format(Locale.US, "%02d", item.indexOneBased)}",
                    metaX,
                    cardRect.top + 42f,
                    textPaint(13.5f, COLOR_CTECS_CYAN, TYPEFACE_BOLD)
                )
                val caption = item.photo.caption.trim().ifBlank { "Site condition photograph" }
                drawWrappedText(
                    canvas = canvas,
                    text = caption,
                    x = metaX,
                    startY = cardRect.top + 76f,
                    maxWidth = metaMaxW,
                    lineHeight = 27f,
                    maxLines = 3,
                    paint = textPaint(20f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
                )

                val metaParts = WeatherSitePhotoProcessor.buildMetadataParts(
                    photo = item.photo,
                    is24HourFormat = model.snapshot.is24HourFormat,
                    timeZone = timeZone,
                    includeProject = false
                )
                if (metaParts.isNotEmpty()) {
                    drawWrappedText(
                        canvas = canvas,
                        text = metaParts.joinToString("  •  "),
                        x = metaX,
                        startY = cardRect.bottom - 62f,
                        maxWidth = metaMaxW,
                        lineHeight = 22f,
                        maxLines = 3,
                        paint = textPaint(15f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM)
                    )
                }
            }
        }
    }

    private fun renderSitePhotoGalleryPage(
        model: WeatherReportDataModel,
        photos: List<DecodedSitePhoto>,
        totalPhotos: Int,
        pageNumber: Int,
        totalPages: Int,
        timeZone: TimeZone
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(REPORT_WIDTH, REPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        drawDynamicWeatherAtmosphere(canvas, model.currentDetails, REPORT_HEIGHT)
        drawSitePhotoPageHeader(canvas, model, totalPhotos, pageNumber, totalPages)

        val gridLeft = 64f
        val gridRight = REPORT_WIDTH - 64f
        val gridTop = 156f
        val gridBottom = 978f
        val gap = 24f

        when (photos.size) {
            1 -> {
                drawGalleryPhotoCard(
                    canvas = canvas,
                    item = photos[0],
                    cardRect = RectF(gridLeft + 180f, gridTop + 10f, gridRight - 180f, gridBottom - 10f),
                    model = model,
                    timeZone = timeZone,
                    isLarge = true
                )
            }
            2 -> {
                val cardW = (gridRight - gridLeft - gap) / 2f
                photos.forEachIndexed { idx, item ->
                    val left = gridLeft + idx * (cardW + gap)
                    drawGalleryPhotoCard(
                        canvas = canvas,
                        item = item,
                        cardRect = RectF(left, gridTop + 16f, left + cardW, gridBottom - 16f),
                        model = model,
                        timeZone = timeZone,
                        isLarge = true
                    )
                }
            }
            else -> {
                val cols = 2
                val rows = 2
                val cardW = (gridRight - gridLeft - gap) / cols
                val cardH = (gridBottom - gridTop - gap) / rows
                photos.take(MAX_PHOTOS_PER_GALLERY_PAGE).forEachIndexed { idx, item ->
                    val r = idx / cols
                    val c = idx % cols
                    val left = gridLeft + c * (cardW + gap)
                    val top = gridTop + r * (cardH + gap)
                    drawGalleryPhotoCard(
                        canvas = canvas,
                        item = item,
                        cardRect = RectF(left, top, left + cardW, top + cardH),
                        model = model,
                        timeZone = timeZone,
                        isLarge = false
                    )
                }
            }
        }

        drawMinimalFooter(
            canvas = canvas,
            model = model,
            footerY = 1026f,
            rightOverride = "Site Photographic Evidence  •  Page $pageNumber of $totalPages"
        )
        return bitmap
    }

    private fun drawSitePhotoPageHeader(
        canvas: Canvas,
        model: WeatherReportDataModel,
        totalPhotos: Int,
        pageNumber: Int,
        totalPages: Int
    ) {
        val info = model.projectInfo
        val cur = model.currentDetails
        val left = 64f
        val right = REPORT_WIDTH - 64f
        val top = 50f

        val brandRect = RectF(left, top, left + 124f, top + 46f)
        val brandGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                brandRect.left, brandRect.top, brandRect.right, brandRect.bottom,
                COLOR_CTECS_BLUE, Color.parseColor("#1D4ED8"), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(brandRect, 12f, 12f, brandGrad)
        canvas.drawText("CTECS", brandRect.centerX(), brandRect.centerY() + 7.5f, textPaint(22f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER))

        val titleX = brandRect.right + 24f
        drawTextEllipsized(
            canvas,
            "SITE PHOTOGRAPHS  •  ${if (info.locationName != "N/A") info.locationName else "Highway Weather Report"}",
            titleX,
            top + 28f,
            1060f,
            textPaint(28f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        )

        val subParts = buildList {
            if (info.projectName != "N/A") add(info.projectName)
            if (info.chainageText != "N/A") {
                val side = if (info.sideText != "N/A") " (${info.sideText})" else ""
                add("CH ${info.chainageText}$side")
            }
            if (cur.hasObservation) add("${cur.temperatureText} ${cur.conditionLabel}")
        }
        drawTextEllipsized(
            canvas,
            subParts.joinToString("  •  ").ifBlank { info.reportDateTimeText },
            titleX,
            top + 56f,
            1060f,
            textPaint(16f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM)
        )

        drawPillBadge(
            canvas = canvas,
            text = "PAGE $pageNumber OF $totalPages  •  $totalPhotos PHOTOS",
            rightX = right,
            centerY = top + 20f,
            bgColor = COLOR_BLUE_BG,
            textColor = COLOR_CTECS_CYAN,
            borderColor = COLOR_CTECS_BLUE,
            fontSize = 13.5f
        )
        drawTextEllipsizedRight(
            canvas,
            "Report: ${info.reportDateTimeText}",
            right,
            top + 56f,
            520f,
            textPaint(15f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.RIGHT)
        )

        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, 0f, right, 0f,
                intArrayOf(Color.argb(120, 37, 137, 255), Color.argb(60, 148, 163, 184), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            strokeWidth = 1.25f
        }
        canvas.drawLine(left, 130f, right, 130f, divPaint)
    }

    private fun drawGalleryPhotoCard(
        canvas: Canvas,
        item: DecodedSitePhoto,
        cardRect: RectF,
        model: WeatherReportDataModel,
        timeZone: TimeZone,
        isLarge: Boolean
    ) {
        drawGlassCard(canvas, cardRect)

        val captionBandH = if (isLarge) 128f else 98f
        val photoFrame = RectF(
            cardRect.left + 16f,
            cardRect.top + 16f,
            cardRect.right - 16f,
            cardRect.bottom - captionBandH
        )
        drawFramedSitePhoto(canvas, item, photoFrame)

        val textX = cardRect.left + 22f
        val maxW = cardRect.width() - 44f
        val captionY = photoFrame.bottom + (if (isLarge) 38f else 32f)
        val caption = item.photo.caption.trim().ifBlank { "Site & road surface condition photograph" }
        drawTextEllipsized(
            canvas,
            caption,
            textX,
            captionY,
            maxW,
            textPaint(if (isLarge) 22f else 18.5f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        )

        val metaParts = WeatherSitePhotoProcessor.buildMetadataParts(
            photo = item.photo,
            is24HourFormat = model.snapshot.is24HourFormat,
            timeZone = timeZone,
            includeProject = false
        )
        val metaText = if (metaParts.isNotEmpty()) metaParts.joinToString("  •  ") else "Original capture metadata unavailable"
        drawWrappedText(
            canvas = canvas,
            text = metaText,
            x = textX,
            startY = captionY + (if (isLarge) 30f else 25f),
            maxWidth = maxW,
            lineHeight = if (isLarge) 24f else 21f,
            maxLines = 2,
            paint = textPaint(if (isLarge) 16f else 14.5f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM)
        )
    }

    private fun drawFramedSitePhoto(
        canvas: Canvas,
        item: DecodedSitePhoto,
        frameRect: RectF
    ) {
        // Dark matte backdrop preserves true aspect ratio without stretching or cropping
        canvas.drawRoundRect(frameRect, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#040812")
        })

        val saveCount = canvas.save()
        val clipPath = Path().apply { addRoundRect(frameRect, 14f, 14f, Path.Direction.CW) }
        canvas.clipPath(clipPath)

        val dstRect = WeatherSitePhotoProcessor.computeAspectFitRect(
            srcWidth = item.bitmap.width,
            srcHeight = item.bitmap.height,
            container = frameRect
        )
        val srcRect = Rect(0, 0, item.bitmap.width, item.bitmap.height)
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(item.bitmap, srcRect, dstRect, bmpPaint)
        canvas.restoreToCount(saveCount)

        // Subtle crisp frame border
        canvas.drawRoundRect(frameRect, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f
            color = Color.parseColor("#243A5E")
        })

        // Top-left photo index pill
        val badgeText = "PHOTO ${String.format(Locale.US, "%02d", item.indexOneBased)}"
        val badgeP = textPaint(13f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)
        val badgeW = badgeP.measureText(badgeText) + 22f
        val badgeRect = RectF(frameRect.left + 12f, frameRect.top + 12f, frameRect.left + 12f + badgeW, frameRect.top + 38f)
        canvas.drawRoundRect(badgeRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 29, 78, 216)
        })
        canvas.drawText(badgeText, badgeRect.centerX(), badgeRect.centerY() + 4.5f, badgeP)
    }

    private fun drawWrappedText(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidth: Float,
        lineHeight: Float,
        maxLines: Int,
        paint: Paint
    ) {
        if (text.isBlank() || maxLines <= 0) return
        val words = text.split(Regex("\\s+"))
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotEmpty()) lines.add(current)
                current = word
                if (lines.size >= maxLines - 1) break
            }
        }
        if (current.isNotEmpty() && lines.size < maxLines) {
            lines.add(current)
        }
        lines.forEachIndexed { idx, line ->
            val out = if (idx == maxLines - 1) ellipsize(line, maxWidth, paint) else line
            canvas.drawText(out, x, startY + idx * lineHeight, paint)
        }
    }

    // -------------------------------------------------------------------------
    // DYNAMIC WEATHER-REACTIVE AMOLED BACKGROUND & ATMOSPHERE
    // -------------------------------------------------------------------------
    private fun drawDynamicWeatherAtmosphere(
        canvas: Canvas,
        cur: WeatherReportCurrentDetails,
        canvasHeight: Int = REPORT_HEIGHT
    ) {
        canvas.drawColor(COLOR_BG)

        val (topGlowColor, accentHaloColor, secondaryHaloColor) = when (cur.condition) {
            WeatherConditionType.SUNNY -> Triple(
                Color.parseColor("#121B2E"),
                Color.argb(66, 250, 204, 21),
                Color.argb(50, 37, 137, 255)
            )
            WeatherConditionType.RAINY -> Triple(
                Color.parseColor("#0A1629"),
                Color.argb(62, 56, 189, 248),
                Color.argb(46, 37, 99, 235)
            )
            WeatherConditionType.THUNDERSTORM -> Triple(
                Color.parseColor("#111327"),
                Color.argb(58, 129, 140, 248),
                Color.argb(44, 245, 158, 11)
            )
            WeatherConditionType.NIGHT, WeatherConditionType.CLOUDY_NIGHT -> Triple(
                Color.parseColor("#071024"),
                Color.argb(56, 59, 130, 246),
                Color.argb(42, 99, 102, 241)
            )
            WeatherConditionType.FOGGY -> Triple(
                Color.parseColor("#111A28"),
                Color.argb(48, 148, 163, 184),
                Color.argb(38, 56, 189, 248)
            )
            WeatherConditionType.SNOWY -> Triple(
                Color.parseColor("#0E1D30"),
                Color.argb(52, 186, 230, 253),
                Color.argb(44, 56, 189, 248)
            )
            WeatherConditionType.WINDY -> Triple(
                Color.parseColor("#09192B"),
                Color.argb(56, 45, 212, 191),
                Color.argb(46, 37, 137, 255)
            )
            WeatherConditionType.PARTLY_CLOUDY, WeatherConditionType.CLOUDY -> Triple(
                Color.parseColor("#0B172C"),
                Color.argb(56, 37, 137, 255),
                Color.argb(40, 56, 189, 248)
            )
        }

        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, REPORT_WIDTH.toFloat(), canvasHeight.toFloat(),
                intArrayOf(topGlowColor, COLOR_BG, Color.parseColor("#050B16")),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, REPORT_WIDTH.toFloat(), canvasHeight.toFloat(), gradPaint)

        // Left hero atmospheric aura
        val heroAura = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                260f, 330f, 560f,
                intArrayOf(accentHaloColor, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, 960f, 820f, heroAura)

        // Right CTECS blue glow
        val rightAura = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                1720f, 180f, 540f,
                intArrayOf(secondaryHaloColor, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(1050f, 0f, REPORT_WIDTH.toFloat(), 760f, rightAura)

        // Subtle dynamic condition-specific ambient motif
        when (cur.condition) {
            WeatherConditionType.RAINY, WeatherConditionType.THUNDERSTORM -> {
                val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(26, 56, 189, 248)
                    strokeWidth = 2f
                    strokeCap = Paint.Cap.ROUND
                }
                val coords = listOf(
                    140f to 160f, 310f to 210f, 520f to 150f, 760f to 230f,
                    1180f to 140f, 1480f to 190f, 1740f to 150f, 1620f to 310f
                )
                coords.forEach { (x, y) ->
                    canvas.drawLine(x, y, x - 26f, y + 66f, streakPaint)
                }
            }
            WeatherConditionType.NIGHT, WeatherConditionType.CLOUDY_NIGHT -> {
                val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(75, 226, 232, 240) }
                val stars = listOf(
                    220f to 170f, 440f to 195f, 690f to 155f, 880f to 220f,
                    1240f to 160f, 1510f to 180f, 1780f to 230f
                )
                stars.forEachIndexed { i, (x, y) ->
                    canvas.drawCircle(x, y, if (i % 2 == 0) 2.6f else 1.8f, starPaint)
                }
            }
            WeatherConditionType.WINDY -> {
                val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(32, 45, 212, 191)
                    strokeWidth = 2.5f
                    strokeCap = Paint.Cap.ROUND
                }
                for (i in 0..2) {
                    val y = 210f + i * 38f
                    val path = Path().apply {
                        moveTo(520f + i * 40f, y)
                        quadTo(700f + i * 40f, y - 24f, 860f + i * 30f, y)
                    }
                    canvas.drawPath(path, arcPaint)
                }
            }
            WeatherConditionType.FOGGY -> {
                val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(18, 203, 213, 225)
                    strokeWidth = 18f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(80f, 220f, 780f, 220f, mistPaint)
                canvas.drawLine(140f, 262f, 640f, 262f, mistPaint)
            }
            else -> Unit
        }

        // Subtle outer hairline frame
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = Color.argb(110, 37, 137, 255)
        }
        canvas.drawRoundRect(RectF(22f, 20f, REPORT_WIDTH - 22f, canvasHeight - 20f), 28f, 28f, framePaint)
    }

    // -------------------------------------------------------------------------
    // TOP HEADER: CTECS BRAND + LOCATION + STATUS & TIMESTAMP
    // -------------------------------------------------------------------------
    private fun drawTopHeader(canvas: Canvas, model: WeatherReportDataModel) {
        val info = model.projectInfo
        val left = 64f
        val right = REPORT_WIDTH - 64f
        val top = 52f

        // CTECS Brand Pill
        val brandRect = RectF(left, top, left + 124f, top + 46f)
        val brandGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                brandRect.left, brandRect.top, brandRect.right, brandRect.bottom,
                COLOR_CTECS_BLUE, Color.parseColor("#1D4ED8"), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(brandRect, 12f, 12f, brandGrad)
        val brandText = textPaint(22f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER)
        canvas.drawText("CTECS", brandRect.centerX(), brandRect.centerY() + 7.5f, brandText)

        // Location Name + Current Location / Project / Chainage Subline
        val locX = brandRect.right + 24f
        val locName = if (info.locationName != "N/A") info.locationName else "Location Unavailable"
        val locPaint = textPaint(30f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, locName, locX, top + 28f, 920f, locPaint)

        val locSubParts = buildList {
            if (info.projectName != "N/A") add(info.projectName)
            if (info.chainageText != "N/A") {
                val side = if (info.sideText != "N/A") " (${info.sideText})" else ""
                add("CH ${info.chainageText}$side")
            }
            if (info.gpsLocationText != "N/A") add("GPS ${info.gpsLocationText}")
        }
        val locSubText = if (locSubParts.isNotEmpty()) locSubParts.joinToString("  •  ") else "GPS Location: N/A"
        val subPaint = textPaint(16.5f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM)
        drawTextEllipsized(canvas, locSubText, locX, top + 56f, 1020f, subPaint)

        // Right Status Badge + Report Date / Update Time
        val (statusBg, statusFg) = when (info.statusBadge) {
            "LIVE" -> COLOR_GREEN_BG to COLOR_GREEN
            "CACHED", "STALE" -> COLOR_AMBER_BG to COLOR_AMBER
            else -> COLOR_SLATE_BG to COLOR_SLATE
        }
        drawPillBadge(
            canvas = canvas,
            text = "● ${info.statusBadge}",
            rightX = right,
            centerY = top + 20f,
            bgColor = statusBg,
            textColor = statusFg,
            borderColor = statusFg,
            fontSize = 14f
        )

        val timeMeta = "Report: ${info.reportDateTimeText}   •   Updated: ${info.lastUpdatedText}"
        val timePaint = textPaint(15f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR, Paint.Align.RIGHT)
        drawTextEllipsizedRight(canvas, timeMeta, right, top + 56f, 640f, timePaint)

        // Hairline divider beneath header
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, 0f, right, 0f,
                intArrayOf(Color.argb(120, 37, 137, 255), Color.argb(60, 148, 163, 184), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            strokeWidth = 1.25f
        }
        canvas.drawLine(left, 132f, right, 132f, divPaint)
    }

    // -------------------------------------------------------------------------
    // LEFT HERO: PROMINENT ICON + LARGE TEMPERATURE + CONDITION + FEELS / MIN-MAX
    // -------------------------------------------------------------------------
    private fun drawHeroSection(canvas: Canvas, model: WeatherReportDataModel) {
        val cur = model.currentDetails
        val left = 64f
        val heroTop = 172f

        // Subtle tag distinguishing Observed vs Unavailable
        val tagText = if (cur.hasObservation) "CURRENT WEATHER  •  OBSERVED" else "CURRENT WEATHER  •  UNAVAILABLE"
        val tagPaint = textPaint(14f, COLOR_CTECS_CYAN, TYPEFACE_BOLD)
        canvas.drawText(tagText, left, heroTop + 14f, tagPaint)

        // Prominent Weather Icon inside subtle glow disc
        val iconCx = left + 106f
        val iconCy = heroTop + 150f
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(135, 13, 24, 43)
        }
        canvas.drawCircle(iconCx, iconCy, 94f, discPaint)
        val discRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = Color.argb(95, 56, 189, 248)
        }
        canvas.drawCircle(iconCx, iconCy, 94f, discRing)

        drawWeatherVectorIcon(
            canvas = canvas,
            condition = cur.condition,
            isDay = cur.isDay,
            isHeavyRain = cur.isHeavyRain,
            cx = iconCx,
            cy = iconCy,
            radius = 58f
        )

        // Giant crisp temperature typography
        val tempX = left + 236f
        val tempPaint = textPaint(124f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, cur.temperatureText, tempX, heroTop + 188f, 620f, tempPaint)

        // Condition label
        val condPaint = textPaint(34f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        drawTextEllipsized(canvas, cur.conditionLabel, tempX + 4f, heroTop + 244f, 600f, condPaint)

        // Feels Like & Today Min / Max
        val feelsLine = "Feels like ${cur.feelsLikeText}    •    Today ${cur.todayMinMaxText}"
        val feelsPaint = textPaint(22f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM)
        drawTextEllipsized(canvas, feelsLine, left + 12f, heroTop + 318f, 830f, feelsPaint)

        // Active alert pill only if present or offline headline
        val topAlert = cur.alerts.firstOrNull()
        if (topAlert != null) {
            val alertRect = RectF(left, heroTop + 340f, left + 820f, heroTop + 382f)
            drawSubPanel(canvas, alertRect, COLOR_RED_BG, COLOR_RED, 12f)
            val aPaint = textPaint(15f, Color.parseColor("#FCA5A5"), TYPEFACE_BOLD)
            drawTextEllipsized(
                canvas,
                "⚠ ${topAlert.title} — ${topAlert.description}",
                alertRect.left + 14f,
                alertRect.centerY() + 5.5f,
                alertRect.width() - 28f,
                aPaint
            )
        } else if (!cur.hasObservation) {
            val infoRect = RectF(left, heroTop + 340f, left + 820f, heroTop + 382f)
            drawSubPanel(canvas, infoRect, COLOR_AMBER_BG, COLOR_AMBER, 12f)
            val aPaint = textPaint(15f, COLOR_AMBER, TYPEFACE_MEDIUM)
            drawTextEllipsized(canvas, cur.statusHeadline, infoRect.left + 14f, infoRect.centerY() + 5.5f, infoRect.width() - 28f, aPaint)
        }
    }

    // -------------------------------------------------------------------------
    // RIGHT REFINED 2x2 METRIC CARDS: RAIN, WIND, HUMIDITY, SUNRISE/SUNSET
    // -------------------------------------------------------------------------
    private fun drawRefinedMetricCards(canvas: Canvas, model: WeatherReportDataModel) {
        val cur = model.currentDetails
        val rain = model.rainSummary
        val sun = model.sunAtmosphere

        val gridLeft = 956f
        val gridRight = REPORT_WIDTH - 64f
        val gridTop = 176f
        val gap = 20f
        val cardW = (gridRight - gridLeft - gap) / 2f
        val cardH = 180f

        // Card 1: Rain Probability & Expected Rainfall
        val rainRect = RectF(gridLeft, gridTop, gridLeft + cardW, gridTop + cardH)
        drawGlassCard(canvas, rainRect)
        drawDropletMiniIcon(canvas, rainRect.left + 32f, rainRect.top + 36f, 12f, COLOR_CTECS_CYAN)
        canvas.drawText("RAIN & RAINFALL", rainRect.left + 54f, rainRect.top + 41f, textPaint(13.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD))
        drawTextEllipsized(canvas, cur.rainProbText, rainRect.left + 24f, rainRect.top + 106f, cardW - 48f, textPaint(44f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD))
        val rainSub = "Expected: ${cur.expectedRainfallText}  •  ${rain.statusBadge}"
        drawTextEllipsized(canvas, rainSub, rainRect.left + 24f, rainRect.bottom - 24f, cardW - 48f, textPaint(16f, COLOR_CTECS_CYAN, TYPEFACE_MEDIUM))

        // Card 2: Wind Speed & Direction
        val windRect = RectF(gridLeft + cardW + gap, gridTop, gridRight, gridTop + cardH)
        drawGlassCard(canvas, windRect)
        drawWindMiniIcon(canvas, windRect.left + 34f, windRect.top + 36f, 13f, COLOR_CTECS_BLUE)
        canvas.drawText("WIND SPEED & DIRECTION", windRect.left + 56f, windRect.top + 41f, textPaint(13.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD))
        val windMain = cur.windSpeedDirText.substringBefore(" (")
        drawTextEllipsized(canvas, windMain, windRect.left + 24f, windRect.top + 106f, cardW - 48f, textPaint(38f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD))
        val windSub = "Gusts: ${cur.windGustsText}"
        drawTextEllipsized(canvas, windSub, windRect.left + 24f, windRect.bottom - 24f, cardW - 48f, textPaint(16f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM))

        // Card 3: Humidity
        val humRect = RectF(gridLeft, gridTop + cardH + gap, gridLeft + cardW, gridTop + cardH * 2 + gap)
        drawGlassCard(canvas, humRect)
        drawHumidityMiniIcon(canvas, humRect.left + 32f, humRect.top + 36f, 12f, Color.parseColor("#2DD4BF"))
        canvas.drawText("HUMIDITY", humRect.left + 54f, humRect.top + 41f, textPaint(13.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD))
        drawTextEllipsized(canvas, cur.humidityText, humRect.left + 24f, humRect.top + 106f, cardW - 48f, textPaint(44f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD))
        // Subtle humidity progress bar
        val barRect = RectF(humRect.left + 24f, humRect.bottom - 48f, humRect.right - 24f, humRect.bottom - 40f)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#182842") }
        canvas.drawRoundRect(barRect, 4f, 4f, trackPaint)
        val humPct = model.snapshot.observation?.humidityPercent?.coerceIn(0, 100)
        if (humPct != null) {
            val fillRect = RectF(barRect.left, barRect.top, barRect.left + barRect.width() * (humPct / 100f), barRect.bottom)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    fillRect.left, 0f, fillRect.right, 0f,
                    COLOR_CTECS_BLUE, Color.parseColor("#2DD4BF"), Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(fillRect, 4f, 4f, fillPaint)
        }
        drawTextEllipsized(canvas, "Dew Point: ${cur.dewPointText}", humRect.left + 24f, humRect.bottom - 14f, cardW - 48f, textPaint(15.5f, COLOR_TEXT_SECONDARY, TYPEFACE_MEDIUM))

        // Card 4: Sunrise & Sunset
        val sunRect = RectF(gridLeft + cardW + gap, gridTop + cardH + gap, gridRight, gridTop + cardH * 2 + gap)
        drawGlassCard(canvas, sunRect)
        drawSunMiniIcon(canvas, sunRect.left + 32f, sunRect.top + 36f, 11f, COLOR_AMBER)
        canvas.drawText("SUNRISE & SUNSET", sunRect.left + 54f, sunRect.top + 41f, textPaint(13.5f, COLOR_TEXT_MUTED, TYPEFACE_BOLD))

        // Clean Sunrise / Sunset side-by-side layout
        val halfW = (cardW - 48f) / 2f
        val lblP = textPaint(13f, COLOR_TEXT_MUTED, TYPEFACE_BOLD)
        val valP = textPaint(32f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD)
        canvas.drawText("SUNRISE", sunRect.left + 24f, sunRect.top + 80f, lblP)
        drawTextEllipsized(canvas, sun.sunriseText, sunRect.left + 24f, sunRect.top + 118f, halfW - 8f, valP)

        val rightColX = sunRect.left + 24f + halfW + 8f
        canvas.drawText("SUNSET", rightColX, sunRect.top + 80f, lblP)
        drawTextEllipsized(canvas, sun.sunsetText, rightColX, sunRect.top + 118f, halfW - 8f, valP)

        val dayLine = "Daylight Duration: ${sun.daylightDurationText}"
        drawTextEllipsized(canvas, dayLine, sunRect.left + 24f, sunRect.bottom - 20f, cardW - 48f, textPaint(15.5f, COLOR_AMBER, TYPEFACE_MEDIUM))
    }

    // -------------------------------------------------------------------------
    // COMPACT NEXT-HOURS FORECAST STRIP (UP TO 8 UPCOMING HOURS)
    // -------------------------------------------------------------------------
    private fun drawNextHoursStrip(canvas: Canvas, model: WeatherReportDataModel) {
        val rect = RectF(64f, 594f, REPORT_WIDTH - 64f, 830f)
        drawGlassCard(canvas, rect)

        val hours = model.hourlyRows.take(8)
        canvas.drawText("NEXT HOURS FORECAST", rect.left + 28f, rect.top + 38f, textPaint(15f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD))
        drawPillBadge(
            canvas = canvas,
            text = if (hours.isNotEmpty()) "FORECAST PROJECTION" else "FORECAST UNAVAILABLE",
            rightX = rect.right - 26f,
            centerY = rect.top + 32f,
            bgColor = COLOR_BLUE_BG,
            textColor = COLOR_CTECS_CYAN,
            borderColor = COLOR_CTECS_BLUE,
            fontSize = 12f
        )

        if (hours.isEmpty()) {
            val emptyP = textPaint(20f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM, Paint.Align.CENTER)
            canvas.drawText("Upcoming hourly forecast is unavailable while offline or awaiting GPS lock.", rect.centerX(), rect.centerY() + 18f, emptyP)
            return
        }

        val innerLeft = rect.left + 24f
        val innerRight = rect.right - 24f
        val colW = (innerRight - innerLeft) / hours.size
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#182740")
            strokeWidth = 1f
        }

        hours.forEachIndexed { idx, row ->
            val leftX = innerLeft + idx * colW
            val cx = leftX + colW / 2f
            if (idx > 0) {
                canvas.drawLine(leftX, rect.top + 60f, leftX, rect.bottom - 22f, divPaint)
            }

            // Time
            canvas.drawText(row.timeLabel, cx, rect.top + 82f, textPaint(18f, COLOR_TEXT_SECONDARY, TYPEFACE_BOLD, Paint.Align.CENTER))

            // Crisp Weather Vector Icon
            drawWeatherVectorIcon(
                canvas = canvas,
                condition = row.condition,
                isDay = row.isDay,
                isHeavyRain = row.isHeavyRain,
                cx = cx,
                cy = rect.top + 128f,
                radius = 23f
            )

            // Temp
            canvas.drawText(row.tempText, cx, rect.top + 182f, textPaint(26f, COLOR_TEXT_PRIMARY, TYPEFACE_BOLD, Paint.Align.CENTER))

            // Rain probability
            val rainColor = when {
                row.rainProbPercent >= 65 -> COLOR_AMBER
                row.rainProbPercent >= 30 -> COLOR_CTECS_CYAN
                else -> COLOR_TEXT_MUTED
            }
            val rainLbl = if (row.rainfallMm >= 0.2) {
                "${row.rainProbPercent}% · ${row.rainfallText}"
            } else {
                "Rain ${row.rainProbPercent}%"
            }
            drawTextEllipsizedCenter(canvas, rainLbl, cx, rect.bottom - 18f, colW - 14f, textPaint(14.5f, rainColor, TYPEFACE_MEDIUM, Paint.Align.CENTER))
        }
    }

    // -------------------------------------------------------------------------
    // ONE SHORT HIGHWAY SITE WEATHER ADVISORY BANNER
    // -------------------------------------------------------------------------
    private fun drawHighwayAdvisoryBanner(canvas: Canvas, model: WeatherReportDataModel) {
        val adv = model.screenshotHighwayAdvisory
        val rect = RectF(64f, 858f, REPORT_WIDTH - 64f, 962f)

        val (bgTint, fgColor, borderColor) = when (adv.status) {
            ReportAdvisoryStatus.SUITABLE -> Triple(COLOR_GREEN_BG, COLOR_GREEN, Color.parseColor("#1D593A"))
            ReportAdvisoryStatus.CAUTION -> Triple(COLOR_AMBER_BG, COLOR_AMBER, Color.parseColor("#785216"))
            ReportAdvisoryStatus.NOT_RECOMMENDED -> Triple(COLOR_RED_BG, COLOR_RED, Color.parseColor("#7A252E"))
            ReportAdvisoryStatus.UNAVAILABLE -> Triple(COLOR_SLATE_BG, COLOR_SLATE, COLOR_CARD_BORDER)
        }

        drawSubPanel(canvas, rect, COLOR_CARD, borderColor, 20f)

        // Colored accent bar on left
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fgColor }
        canvas.drawRoundRect(RectF(rect.left + 4f, rect.top + 16f, rect.left + 12f, rect.bottom - 16f), 4f, 4f, barPaint)

        // Status Pill on left-top
        val titleX = rect.left + 32f
        canvas.drawText("HIGHWAY SITE WEATHER ADVISORY", titleX, rect.top + 36f, textPaint(14f, COLOR_TEXT_MUTED, TYPEFACE_BOLD))

        drawPillBadge(
            canvas = canvas,
            text = adv.status.label.uppercase(Locale.US),
            rightX = rect.right - 24f,
            centerY = rect.top + 32f,
            bgColor = bgTint,
            textColor = fgColor,
            borderColor = fgColor,
            fontSize = 13.5f
        )

        // Short practical advisory line
        val bodyPaint = textPaint(21f, COLOR_TEXT_PRIMARY, TYPEFACE_MEDIUM)
        drawTextEllipsized(canvas, adv.reason, titleX, rect.bottom - 24f, rect.width() - 60f, bodyPaint)
    }

    // -------------------------------------------------------------------------
    // MINIMAL FOOTER
    // -------------------------------------------------------------------------
    private fun drawMinimalFooter(
        canvas: Canvas,
        model: WeatherReportDataModel,
        footerY: Float = 1018f,
        rightOverride: String? = null
    ) {
        val info = model.projectInfo
        val left = 64f
        val right = REPORT_WIDTH - 64f
        val y = footerY

        val brandP = textPaint(15f, COLOR_CTECS_CYAN, TYPEFACE_BOLD)
        canvas.drawText("CTECS", left, y, brandP)
        val subP = textPaint(14.5f, COLOR_TEXT_MUTED, TYPEFACE_REGULAR)
        drawTextEllipsized(
            canvas,
            "  |  Highway Weather Summary  •  Source: ${info.dataSourceText}  •  Advisory only (not official MoRTH acceptance criteria)",
            left + 58f,
            y,
            1120f,
            subP
        )

        val rightText = rightOverride ?: "Obs Time: ${info.observationTimeText}"
        drawTextEllipsizedRight(canvas, rightText, right, y, 560f, textPaint(14.5f, COLOR_TEXT_MUTED, TYPEFACE_MEDIUM, Paint.Align.RIGHT))
    }

    // -------------------------------------------------------------------------
    // CRISP VECTOR WEATHER & METRIC ICONS (SHARED FOR PDF & SCREENSHOT)
    // -------------------------------------------------------------------------
    fun drawWeatherVectorIcon(
        canvas: Canvas,
        condition: WeatherConditionType,
        isDay: Boolean,
        isHeavyRain: Boolean,
        cx: Float,
        cy: Float,
        radius: Float,
        moonCutoutColor: Int = COLOR_CARD
    ) {
        when (condition) {
            WeatherConditionType.SUNNY -> drawSunIcon(canvas, cx, cy, radius * 0.56f, rays = true)
            WeatherConditionType.NIGHT -> drawMoonIcon(canvas, cx, cy, radius * 0.58f, moonCutoutColor)
            WeatherConditionType.PARTLY_CLOUDY -> {
                if (isDay) {
                    drawSunIcon(canvas, cx + radius * 0.22f, cy - radius * 0.22f, radius * 0.36f, rays = true)
                } else {
                    drawMoonIcon(canvas, cx + radius * 0.22f, cy - radius * 0.24f, radius * 0.34f, moonCutoutColor)
                }
                drawCloudShape(canvas, cx - radius * 0.08f, cy + radius * 0.16f, radius * 0.78f, Color.parseColor("#E2E8F0"))
            }
            WeatherConditionType.CLOUDY_NIGHT -> {
                drawMoonIcon(canvas, cx + radius * 0.24f, cy - radius * 0.24f, radius * 0.36f, moonCutoutColor)
                drawCloudShape(canvas, cx - radius * 0.08f, cy + radius * 0.16f, radius * 0.78f, Color.parseColor("#94A3B8"))
            }
            WeatherConditionType.CLOUDY -> {
                drawCloudShape(canvas, cx, cy + radius * 0.06f, radius * 0.88f, Color.parseColor("#CBD5E1"))
            }
            WeatherConditionType.RAINY -> {
                drawCloudShape(canvas, cx, cy - radius * 0.12f, radius * 0.80f, Color.parseColor("#94A3B8"))
                drawRainDrops(canvas, cx, cy + radius * 0.32f, radius, if (isHeavyRain) 4 else 3)
            }
            WeatherConditionType.THUNDERSTORM -> {
                drawCloudShape(canvas, cx, cy - radius * 0.14f, radius * 0.82f, Color.parseColor("#64748B"))
                drawLightningBolt(canvas, cx, cy + radius * 0.22f, radius * 0.52f)
            }
            WeatherConditionType.FOGGY -> {
                drawCloudShape(canvas, cx, cy - radius * 0.20f, radius * 0.72f, Color.parseColor("#94A3B8"))
                drawFogLines(canvas, cx, cy + radius * 0.28f, radius * 0.78f)
            }
            WeatherConditionType.SNOWY -> {
                drawCloudShape(canvas, cx, cy - radius * 0.14f, radius * 0.78f, Color.parseColor("#CBD5E1"))
                drawSnowDots(canvas, cx, cy + radius * 0.32f, radius)
            }
            WeatherConditionType.WINDY -> {
                drawWindLines(canvas, cx, cy, radius * 0.82f)
            }
        }
    }

    private fun drawSunIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, rays: Boolean) {
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(64, 250, 204, 21) }
        canvas.drawCircle(cx, cy, r * 1.45f, glow)
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FACC15") }
        canvas.drawCircle(cx, cy, r, core)
        if (rays) {
            val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FDE047")
                strokeWidth = max(1.6f, r * 0.15f)
                strokeCap = Paint.Cap.ROUND
            }
            for (i in 0 until 8) {
                val a = (i * PI / 4.0)
                val x1 = cx + (r * 1.24f * cos(a)).toFloat()
                val y1 = cy + (r * 1.24f * sin(a)).toFloat()
                val x2 = cx + (r * 1.62f * cos(a)).toFloat()
                val y2 = cy + (r * 1.62f * sin(a)).toFloat()
                canvas.drawLine(x1, y1, x2, y2, rayPaint)
            }
        }
    }

    private fun drawMoonIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, cutoutColor: Int) {
        val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CBD5E1") }
        canvas.drawCircle(cx, cy, r, moonPaint)
        val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cutoutColor }
        canvas.drawCircle(cx + r * 0.42f, cy - r * 0.28f, r * 0.86f, cutoutPaint)
    }

    private fun drawCloudShape(canvas: Canvas, cx: Float, cy: Float, size: Float, tint: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
        val rMain = size * 0.40f
        canvas.drawCircle(cx - size * 0.24f, cy + size * 0.06f, rMain * 0.78f, p)
        canvas.drawCircle(cx + size * 0.26f, cy + size * 0.08f, rMain * 0.72f, p)
        canvas.drawCircle(cx - size * 0.02f, cy - size * 0.10f, rMain * 0.94f, p)
        canvas.drawRoundRect(
            RectF(cx - size * 0.56f, cy + size * 0.04f, cx + size * 0.56f, cy + size * 0.36f),
            size * 0.16f, size * 0.16f, p
        )
    }

    private fun drawRainDrops(canvas: Canvas, cx: Float, topY: Float, radius: Float, count: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CTECS_CYAN
            strokeWidth = max(1.8f, radius * 0.11f)
            strokeCap = Paint.Cap.ROUND
        }
        val span = radius * 1.05f
        val startX = cx - span / 2f
        val step = if (count > 1) span / (count - 1) else 0f
        for (i in 0 until count) {
            val x = startX + i * step
            val yOff = if (i % 2 == 1) radius * 0.12f else 0f
            canvas.drawLine(x, topY + yOff, x - radius * 0.14f, topY + yOff + radius * 0.36f, p)
        }
    }

    private fun drawLightningBolt(canvas: Canvas, cx: Float, topY: Float, size: Float) {
        val path = Path().apply {
            moveTo(cx + size * 0.08f, topY - size * 0.12f)
            lineTo(cx - size * 0.28f, topY + size * 0.42f)
            lineTo(cx + size * 0.02f, topY + size * 0.42f)
            lineTo(cx - size * 0.16f, topY + size * 0.96f)
            lineTo(cx + size * 0.32f, topY + size * 0.30f)
            lineTo(cx + size * 0.02f, topY + size * 0.30f)
            close()
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FACC15") }
        canvas.drawPath(path, p)
    }

    private fun drawFogLines(canvas: Canvas, cx: Float, topY: Float, width: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            strokeWidth = max(2f, width * 0.10f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx - width * 0.5f, topY, cx + width * 0.5f, topY, p)
        canvas.drawLine(cx - width * 0.36f, topY + width * 0.22f, cx + width * 0.42f, topY + width * 0.22f, p)
    }

    private fun drawSnowDots(canvas: Canvas, cx: Float, topY: Float, radius: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BAE6FD") }
        val r = max(2f, radius * 0.10f)
        canvas.drawCircle(cx - radius * 0.34f, topY + radius * 0.10f, r, p)
        canvas.drawCircle(cx, topY + radius * 0.22f, r, p)
        canvas.drawCircle(cx + radius * 0.34f, topY + radius * 0.10f, r, p)
    }

    private fun drawWindLines(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CTECS_CYAN
            style = Paint.Style.STROKE
            strokeWidth = max(2f, size * 0.11f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx - size * 0.52f, cy - size * 0.24f, cx + size * 0.38f, cy - size * 0.24f, p)
        canvas.drawLine(cx - size * 0.62f, cy, cx + size * 0.56f, cy, p)
        canvas.drawLine(cx - size * 0.38f, cy + size * 0.24f, cx + size * 0.26f, cy + size * 0.24f, p)
    }

    private fun drawDropletMiniIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val path = Path().apply {
            moveTo(cx, cy - r)
            quadTo(cx + r, cy + r * 0.2f, cx, cy + r)
            quadTo(cx - r, cy + r * 0.2f, cx, cy - r)
            close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun drawWindMiniIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx - r, cy - r * 0.45f, cx + r * 0.7f, cy - r * 0.45f, p)
        canvas.drawLine(cx - r * 0.8f, cy, cx + r, cy, p)
        canvas.drawLine(cx - r * 0.5f, cy + r * 0.45f, cx + r * 0.5f, cy + r * 0.45f, p)
    }

    private fun drawHumidityMiniIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
        }
        canvas.drawCircle(cx, cy, r * 0.85f, p)
        canvas.drawCircle(cx, cy, r * 0.36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun drawSunMiniIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(RectF(cx - r, cy - r * 0.7f, cx + r, cy + r * 1.1f), 180f, 180f, false, p)
        canvas.drawLine(cx - r * 1.25f, cy + r * 0.25f, cx + r * 1.25f, cy + r * 0.25f, p)
    }

    // -------------------------------------------------------------------------
    // GLASS CARD & SAFE TEXT HELPERS
    // -------------------------------------------------------------------------
    private fun drawGlassCard(canvas: Canvas, rect: RectF) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                Color.argb(232, 13, 22, 38), Color.argb(232, 8, 14, 26),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, 22f, 22f, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            color = COLOR_CARD_BORDER
        }
        canvas.drawRoundRect(rect, 22f, 22f, border)
    }

    private fun drawSubPanel(canvas: Canvas, rect: RectF, bgColor: Int, borderColor: Int, radius: Float) {
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f
            color = borderColor
        })
    }

    private fun drawPillBadge(
        canvas: Canvas,
        text: String,
        rightX: Float,
        centerY: Float,
        bgColor: Int,
        textColor: Int,
        borderColor: Int,
        fontSize: Float
    ): Float {
        val p = textPaint(fontSize, textColor, TYPEFACE_BOLD, Paint.Align.CENTER)
        val textW = p.measureText(text)
        val padX = 14f
        val h = fontSize + 14f
        val w = textW + padX * 2f
        val rect = RectF(rightX - w, centerY - h / 2f, rightX, centerY + h / 2f)

        canvas.drawRoundRect(rect, h / 2f, h / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        canvas.drawRoundRect(rect, h / 2f, h / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = Color.argb(145, Color.red(borderColor), Color.green(borderColor), Color.blue(borderColor))
        })
        canvas.drawText(text, rect.centerX(), rect.centerY() + fontSize * 0.34f, p)
        return w
    }

    private fun textPaint(
        sizePx: Float,
        color: Int,
        typeface: Typeface,
        align: Paint.Align = Paint.Align.LEFT
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = sizePx
        this.color = color
        this.typeface = typeface
        textAlign = align
        isLinearText = true
    }

    private fun ellipsize(text: String, maxWidth: Float, paint: Paint): String {
        if (maxWidth <= 8f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellW = paint.measureText(ellipsis)
        val target = (maxWidth - ellW).coerceAtLeast(0f)
        val count = paint.breakText(text, true, target, null)
        return if (count <= 0) ellipsis else text.substring(0, count).trimEnd() + ellipsis
    }

    private fun drawTextEllipsized(canvas: Canvas, text: String, x: Float, y: Float, maxWidth: Float, paint: Paint) {
        canvas.drawText(ellipsize(text, maxWidth, paint), x, y, paint)
    }

    private fun drawTextEllipsizedRight(canvas: Canvas, text: String, rightX: Float, y: Float, maxWidth: Float, paint: Paint) {
        canvas.drawText(ellipsize(text, maxWidth, paint), rightX, y, paint)
    }

    private fun drawTextEllipsizedCenter(canvas: Canvas, text: String, centerX: Float, y: Float, maxWidth: Float, paint: Paint) {
        canvas.drawText(ellipsize(text, maxWidth, paint), centerX, y, paint)
    }
}
