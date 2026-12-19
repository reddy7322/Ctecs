package com.example.ui.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.example.model.WeatherAlertSeverity
import com.example.model.WindSpeedUnit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Result of generating an official multi-page A4 CTECS Weather Monitoring Report PDF.
 */
data class GeneratedWeatherPdfReport(
    val file: File,
    val pageCount: Int,
    val fileSizeBytes: Long,
    val model: WeatherReportDataModel,
    val timeZone: TimeZone,
    val sitePhotos: List<WeatherSitePhoto> = emptyList(),
    val embeddedPhotoCount: Int = 0
)

/**
 * Official multi-page A4 engineering PDF generator for CTECS Weather Monitoring Reports.
 *
 * Uses native Android [PdfDocument] at true physical A4 dimensions (595 x 842 pt) with crisp
 * vector typography, clean light editorial styling, CTECS blue accents, structured tables,
 * high-resolution vector charts, and consistent headers/footers across all 6 pages.
 *
 * Strictly contains NO fake signatures, approvals, seals, or official certifications.
 */
object WeatherPdfReportGenerator {

    const val A4_WIDTH_PT = 595
    const val A4_HEIGHT_PT = 842
    const val TOTAL_PAGES = 6

    private const val MARGIN_L = 36f
    private const val MARGIN_R = 559f
    private const val CONTENT_W = MARGIN_R - MARGIN_L // 523 pt
    private const val CONTENT_TOP = 68f
    private const val CONTENT_BOTTOM = 796f

    // Crisp Light Engineering Report Palette
    private val COLOR_PAGE_BG = Color.WHITE
    private val COLOR_SURFACE = Color.parseColor("#F8FAFC")
    private val COLOR_SURFACE_ALT = Color.parseColor("#F1F5F9")
    private val COLOR_BORDER = Color.parseColor("#CBD5E1")
    private val COLOR_BORDER_LIGHT = Color.parseColor("#E2E8F0")

    private val COLOR_CTECS_BLUE = Color.parseColor("#1D4ED8")
    private val COLOR_CTECS_BLUE_BRIGHT = Color.parseColor("#2563EB")
    private val COLOR_CTECS_BLUE_SOFT = Color.parseColor("#EFF6FF")
    private val COLOR_CTECS_CYAN = Color.parseColor("#0284C7")

    private val COLOR_INK_PRIMARY = Color.parseColor("#0F172A")
    private val COLOR_INK_SECONDARY = Color.parseColor("#334155")
    private val COLOR_INK_MUTED = Color.parseColor("#64748B")

    private val COLOR_GREEN = Color.parseColor("#15803D")
    private val COLOR_GREEN_BG = Color.parseColor("#DCFCE7")
    private val COLOR_AMBER = Color.parseColor("#B45309")
    private val COLOR_AMBER_BG = Color.parseColor("#FEF3C7")
    private val COLOR_RED = Color.parseColor("#B91C1C")
    private val COLOR_RED_BG = Color.parseColor("#FEE2E2")
    private val COLOR_SLATE = Color.parseColor("#475569")
    private val COLOR_SLATE_BG = Color.parseColor("#F1F5F9")
    private val COLOR_TEAL = Color.parseColor("#0D9488")

    private val TF_REGULAR = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val TF_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val TF_BOLD = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    private data class IndexedSitePhoto(
        val numberOneBased: Int,
        val photo: WeatherSitePhoto
    )

    private sealed class PdfPhotoRow {
        data class SingleWide(val item: IndexedSitePhoto) : PdfPhotoRow()
        data class PairRow(val left: IndexedSitePhoto, val right: IndexedSitePhoto) : PdfPhotoRow()
    }

    /**
     * Computes the total A4 page count: 6 base pages + automatic Site Photographic Documentation pages.
     */
    fun computeTotalPages(sitePhotos: List<WeatherSitePhoto>): Int =
        TOTAL_PAGES + planPhotoPages(sitePhotos).size

    /**
     * Plans adaptive 1-per-row (for wide/panoramic or standalone photos) and 2-per-row (for standard
     * 4:3/3:2/portrait photos) rows, grouped cleanly at 2 rows per A4 page.
     */
    private fun planPhotoPages(sitePhotos: List<WeatherSitePhoto>): List<List<PdfPhotoRow>> {
        if (sitePhotos.isEmpty()) return emptyList()
        val indexed = sitePhotos.mapIndexed { idx, p -> IndexedSitePhoto(idx + 1, p) }
        val rows = mutableListOf<PdfPhotoRow>()
        var i = 0
        while (i < indexed.size) {
            val current = indexed[i]
            val next = indexed.getOrNull(i + 1)
            if (current.photo.isWidePanoramic || next == null || next.photo.isWidePanoramic) {
                rows.add(PdfPhotoRow.SingleWide(current))
                i += 1
            } else {
                rows.add(PdfPhotoRow.PairRow(current, next))
                i += 2
            }
        }
        return rows.chunked(2)
    }

    /**
     * Generates the complete A4 PDF report from already-prepared, validated site photographs
     * produced by the shared [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline.
     *
     * Decodes each prepared photograph one at a time directly from disk during PDF drawing and
     * recycles it immediately, keeping peak RAM low even for multi-photo reports.
     */
    fun generatePdfReportFromPrepared(
        context: Context,
        model: WeatherReportDataModel,
        preparedPhotos: List<PreparedSitePhoto> = emptyList(),
        timeZone: TimeZone = model.snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault(),
        onStageChange: ((WeatherExportStage) -> Unit)? = null
    ): GeneratedWeatherPdfReport {
        onStageChange?.invoke(WeatherExportStage.GENERATING_REPORT)
        val outputFile = WeatherReportFileHelper.preparePdfCacheFile(
            context = context,
            projectName = model.projectInfo.projectName,
            generatedAtMs = model.snapshot.generatedAtMs,
            timeZone = timeZone
        )
        val sitePhotos = preparedPhotos.map { it.photo }
        val preparedById = preparedPhotos.associateBy { it.photo.id }
        val totalPages = computeTotalPages(sitePhotos)

        val embeddedCount = writePdfToFileInternal(
            model = model,
            outputFile = outputFile,
            context = context,
            sitePhotos = sitePhotos,
            preparedById = preparedById,
            timeZone = timeZone
        )

        onStageChange?.invoke(WeatherExportStage.VERIFYING_OUTPUT)
        if (!validateGeneratedPdfFile(outputFile, expectedPageCount = totalPages)) {
            throw IllegalStateException("Generated PDF report failed integrity validation.")
        }
        if (preparedPhotos.isNotEmpty() && embeddedCount < preparedPhotos.size) {
            throw IllegalStateException(
                "Only $embeddedCount of ${preparedPhotos.size} selected photographs could be embedded in the PDF."
            )
        }

        runCatching {
            val analytics = com.example.analytics.LocalUsageAnalyticsStore.getInstance(context)
            analytics.recordWeatherReportGenerated()
            analytics.recordScreenshotOrPdfExport()
        }

        return GeneratedWeatherPdfReport(
            file = outputFile,
            pageCount = totalPages,
            fileSizeBytes = outputFile.length(),
            model = model,
            timeZone = timeZone,
            sitePhotos = sitePhotos,
            embeddedPhotoCount = embeddedCount
        )
    }

    /**
     * Generates the complete A4 PDF report (6 base pages + optional SITE PHOTOGRAPHIC DOCUMENTATION
     * pages) using the shared [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline.
     */
    fun generatePdfReport(
        context: Context,
        model: WeatherReportDataModel,
        timeZone: TimeZone = model.snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault(),
        sitePhotos: List<WeatherSitePhoto> = emptyList()
    ): GeneratedWeatherPdfReport {
        if (sitePhotos.isEmpty()) {
            return generatePdfReportFromPrepared(
                context = context,
                model = model,
                preparedPhotos = emptyList(),
                timeZone = timeZone
            )
        }
        val prep = WeatherSitePhotoProcessor.preparePhotosForExport(
            context = context,
            photos = sitePhotos,
            maxLongEdgePx = 1600
        )
        try {
            if (prep.prepared.isEmpty()) {
                val firstErr = prep.failed.firstOrNull()?.detailMessage
                    ?: "Selected site photographs could not be read for PDF report."
                throw IllegalStateException(firstErr)
            }
            return generatePdfReportFromPrepared(
                context = context,
                model = model,
                preparedPhotos = prep.prepared,
                timeZone = timeZone
            )
        } finally {
            WeatherSitePhotoProcessor.cleanupPreparedFiles(prep.prepared)
        }
    }

    /**
     * Writes the multi-page A4 vector PDF directly into [outputFile].
     */
    fun writePdfToFile(
        model: WeatherReportDataModel,
        outputFile: File,
        context: Context? = null,
        sitePhotos: List<WeatherSitePhoto> = emptyList(),
        timeZone: TimeZone = model.snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault()
    ) {
        if (sitePhotos.isNotEmpty() && context != null) {
            val prep = WeatherSitePhotoProcessor.preparePhotosForExport(
                context = context,
                photos = sitePhotos,
                maxLongEdgePx = 1600
            )
            try {
                if (prep.prepared.isEmpty()) {
                    val firstErr = prep.failed.firstOrNull()?.detailMessage
                        ?: "Selected site photographs could not be read for PDF report."
                    throw IllegalStateException(firstErr)
                }
                writePdfToFileInternal(
                    model = model,
                    outputFile = outputFile,
                    context = context,
                    sitePhotos = prep.prepared.map { it.photo },
                    preparedById = prep.prepared.associateBy { it.photo.id },
                    timeZone = timeZone
                )
            } finally {
                WeatherSitePhotoProcessor.cleanupPreparedFiles(prep.prepared)
            }
        } else {
            writePdfToFileInternal(
                model = model,
                outputFile = outputFile,
                context = context,
                sitePhotos = sitePhotos,
                preparedById = emptyMap(),
                timeZone = timeZone
            )
        }
    }

    private fun writePdfToFileInternal(
        model: WeatherReportDataModel,
        outputFile: File,
        context: Context?,
        sitePhotos: List<WeatherSitePhoto>,
        preparedById: Map<String, PreparedSitePhoto>,
        timeZone: TimeZone
    ): Int {
        outputFile.parentFile?.mkdirs()
        val photoPages = planPhotoPages(sitePhotos)
        val totalPages = TOTAL_PAGES + photoPages.size

        var embeddedCounter = 0
        val nativeWritten = runCatching {
            val document = PdfDocument()
            try {
                for (pageIdx in 0 until totalPages) {
                    val pageInfo = PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageIdx + 1).create()
                    val page = document.startPage(pageInfo)
                    embeddedCounter += renderPage(
                        pageIndex = pageIdx,
                        canvas = page.canvas,
                        model = model,
                        context = context,
                        sitePhotos = sitePhotos,
                        preparedById = preparedById,
                        photoPages = photoPages,
                        totalPages = totalPages,
                        timeZone = timeZone
                    )
                    document.finishPage(page)
                }
                FileOutputStream(outputFile).use { out ->
                    document.writeTo(out)
                    out.flush()
                }
            } finally {
                runCatching { document.close() }
            }
            outputFile.exists() && outputFile.length() > 0L
        }.getOrDefault(false)

        if (!nativeWritten) {
            embeddedCounter = writeFallbackPdf14ToFile(
                model = model,
                outputFile = outputFile,
                context = context,
                sitePhotos = sitePhotos,
                preparedById = preparedById,
                photoPages = photoPages,
                totalPages = totalPages,
                timeZone = timeZone
            )
        }
        return embeddedCounter
    }

    /**
     * Validates that the generated PDF exists, has valid `%PDF-` / `%%EOF` structure, and
     * matches [expectedPageCount] when Android's native [android.graphics.pdf.PdfRenderer] is available.
     */
    fun validateGeneratedPdfFile(pdfFile: File, expectedPageCount: Int): Boolean {
        if (!pdfFile.exists() || pdfFile.length() < 256L) return false
        val headerAndTailOk = runCatching {
            val bytes = pdfFile.readBytes()
            if (bytes.size < 32) return@runCatching false
            val header = String(bytes.copyOfRange(0, 5), StandardCharsets.US_ASCII)
            val tail = String(bytes.copyOfRange(max(0, bytes.size - 32), bytes.size), StandardCharsets.US_ASCII)
            header == "%PDF-" && tail.contains("%%EOF")
        }.getOrDefault(false)
        if (!headerAndTailOk) return false

        // When running on an actual Android device, confirm native PdfRenderer parses every page cleanly
        val rendererPageCount = runCatching {
            android.os.ParcelFileDescriptor.open(pdfFile, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            }
        }.getOrNull()
        if (rendererPageCount != null && rendererPageCount > 0 && rendererPageCount != expectedPageCount) {
            return false
        }
        return true
    }

    /**
     * Standards-compliant ISO 32000 / PDF 1.4 writer fallback that renders each A4 page
     * using the identical [renderPage] pipeline and packages them as embedded JPEG XObjects.
     */
    private fun writeFallbackPdf14ToFile(
        model: WeatherReportDataModel,
        outputFile: File,
        context: Context?,
        sitePhotos: List<WeatherSitePhoto>,
        preparedById: Map<String, PreparedSitePhoto>,
        photoPages: List<List<PdfPhotoRow>>,
        totalPages: Int,
        timeZone: TimeZone
    ): Int {
        val totalObjects = 2 + totalPages * 3
        val offsets = LongArray(totalObjects + 1)
        var embeddedCount = 0

        FileOutputStream(outputFile).use { fos ->
            var cursor = 0L
            fun writeAscii(text: String) {
                val bytes = text.toByteArray(StandardCharsets.US_ASCII)
                fos.write(bytes)
                cursor += bytes.size
            }
            fun writeBytes(bytes: ByteArray) {
                fos.write(bytes)
                cursor += bytes.size
            }

            // PDF 1.4 header + binary marker
            writeAscii("%PDF-1.4\n")
            writeBytes(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

            // 1 0 obj: Catalog
            offsets[1] = cursor
            writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

            // 2 0 obj: Pages tree
            val kidsRef = (0 until totalPages).joinToString(" ") { idx -> "${3 + idx * 3} 0 R" }
            offsets[2] = cursor
            writeAscii("2 0 obj\n<< /Type /Pages /Kids [ $kidsRef ] /Count $totalPages >>\nendobj\n")

            // Page, Content Stream, and Image XObject triplets for each page
            for (pageIdx in 0 until totalPages) {
                val pageObjId = 3 + pageIdx * 3
                val contentObjId = 4 + pageIdx * 3
                val imageObjId = 5 + pageIdx * 3

                val (bitmap, pageEmbedded) = renderPreviewPageBitmapInternal(
                    model = model,
                    pageIndex = pageIdx,
                    targetWidthPx = 1190,
                    context = context,
                    sitePhotos = sitePhotos,
                    preparedById = preparedById,
                    photoPages = photoPages,
                    totalPages = totalPages,
                    timeZone = timeZone
                )
                embeddedCount += pageEmbedded
                val imgW = bitmap.width
                val imgH = bitmap.height
                val jpegBytes = ByteArrayOutputStream().use { baos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, baos)
                    baos.toByteArray()
                }
                bitmap.recycle()

                offsets[pageObjId] = cursor
                writeAscii(
                    "$pageObjId 0 obj\n" +
                        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $A4_WIDTH_PT $A4_HEIGHT_PT] " +
                        "/Resources << /XObject << /Im0 $imageObjId 0 R >> >> " +
                        "/Contents $contentObjId 0 R >>\n" +
                        "endobj\n"
                )

                val contentStream = "q\n$A4_WIDTH_PT 0 0 $A4_HEIGHT_PT 0 0 cm\n/Im0 Do\nQ\n"
                val contentBytes = contentStream.toByteArray(StandardCharsets.US_ASCII)
                offsets[contentObjId] = cursor
                writeAscii("$contentObjId 0 obj\n<< /Length ${contentBytes.size} >>\nstream\n")
                writeBytes(contentBytes)
                writeAscii("endstream\nendobj\n")

                offsets[imageObjId] = cursor
                writeAscii(
                    "$imageObjId 0 obj\n" +
                        "<< /Type /XObject /Subtype /Image /Width $imgW /Height $imgH " +
                        "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpegBytes.size} >>\n" +
                        "stream\n"
                )
                writeBytes(jpegBytes)
                writeAscii("\nendstream\nendobj\n")
            }

            // Cross-reference table
            val xrefOffset = cursor
            writeAscii("xref\n0 ${totalObjects + 1}\n")
            writeAscii("0000000000 65535 f \n")
            for (objId in 1..totalObjects) {
                writeAscii(String.format(Locale.US, "%010d 00000 n \n", offsets[objId]))
            }

            // Trailer
            writeAscii(
                "trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R >>\n" +
                    "startxref\n$xrefOffset\n%%EOF\n"
            )
            fos.flush()
        }
        return embeddedCount
    }

    /**
     * Renders a crisp high-resolution bitmap preview of a single PDF page (100% identical vector drawing).
     * Used as a universal preview renderer when native PdfRenderer is unavailable or for instant previews.
     */
    fun renderPreviewPageBitmap(
        model: WeatherReportDataModel,
        pageIndex: Int,
        targetWidthPx: Int = 1080,
        context: Context? = null,
        sitePhotos: List<WeatherSitePhoto> = emptyList(),
        timeZone: TimeZone = model.snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault()
    ): Bitmap {
        val photoPages = planPhotoPages(sitePhotos)
        val totalPages = TOTAL_PAGES + photoPages.size
        return renderPreviewPageBitmapInternal(
            model = model,
            pageIndex = pageIndex,
            targetWidthPx = targetWidthPx,
            context = context,
            sitePhotos = sitePhotos,
            preparedById = emptyMap(),
            photoPages = photoPages,
            totalPages = totalPages,
            timeZone = timeZone
        ).first
    }

    private fun renderPreviewPageBitmapInternal(
        model: WeatherReportDataModel,
        pageIndex: Int,
        targetWidthPx: Int,
        context: Context?,
        sitePhotos: List<WeatherSitePhoto>,
        preparedById: Map<String, PreparedSitePhoto>,
        photoPages: List<List<PdfPhotoRow>>,
        totalPages: Int,
        timeZone: TimeZone
    ): Pair<Bitmap, Int> {
        val scale = targetWidthPx.toFloat() / A4_WIDTH_PT.toFloat()
        val targetHeightPx = (A4_HEIGHT_PT * scale).roundToInt()
        val bmp = Bitmap.createBitmap(targetWidthPx, targetHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        val embedded = renderPage(
            pageIndex = pageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0)),
            canvas = canvas,
            model = model,
            context = context,
            sitePhotos = sitePhotos,
            preparedById = preparedById,
            photoPages = photoPages,
            totalPages = totalPages,
            timeZone = timeZone
        )
        return bmp to embedded
    }

    private fun renderPage(
        pageIndex: Int,
        canvas: Canvas,
        model: WeatherReportDataModel,
        context: Context?,
        sitePhotos: List<WeatherSitePhoto>,
        preparedById: Map<String, PreparedSitePhoto>,
        photoPages: List<List<PdfPhotoRow>>,
        totalPages: Int,
        timeZone: TimeZone
    ): Int {
        canvas.drawColor(COLOR_PAGE_BG)
        var embeddedOnPage = 0
        when (pageIndex) {
            0 -> drawCoverPage(canvas, model, sitePhotoCount = sitePhotos.size, totalPages = totalPages)
            1 -> {
                drawRunningHeader(canvas, model)
                drawPageTwoCurrentAndHourly(canvas, model)
            }
            2 -> {
                drawRunningHeader(canvas, model)
                drawPageThreeDailyAndRain(canvas, model)
            }
            3 -> {
                drawRunningHeader(canvas, model)
                drawPageFourHighwayAdvisory(canvas, model)
            }
            4 -> {
                drawRunningHeader(canvas, model)
                drawPageFiveWeatherCharts(canvas, model)
            }
            5 -> {
                drawRunningHeader(canvas, model)
                drawPageSixProjectAndSummary(canvas, model)
            }
            else -> {
                drawRunningHeader(canvas, model)
                val photoPageIdx = pageIndex - TOTAL_PAGES
                val rows = photoPages.getOrNull(photoPageIdx).orEmpty()
                embeddedOnPage = drawPhotoDocumentationPage(
                    canvas = canvas,
                    model = model,
                    context = context,
                    preparedById = preparedById,
                    rows = rows,
                    isContinuation = photoPageIdx > 0,
                    totalPhotoCount = sitePhotos.size,
                    timeZone = timeZone
                )
            }
        }
        drawRunningFooter(canvas, pageNumber = pageIndex + 1, totalPages = totalPages, reportId = model.reportId)
        return embeddedOnPage
    }

    // -------------------------------------------------------------------------
    // SHARED RUNNING HEADER & FOOTER
    // -------------------------------------------------------------------------
    private fun drawRunningHeader(canvas: Canvas, model: WeatherReportDataModel) {
        // Subtle CTECS blue top accent rule
        canvas.drawRect(0f, 0f, A4_WIDTH_PT.toFloat(), 5f, Paint().apply { color = COLOR_CTECS_BLUE })

        // Mini CTECS pill
        val pill = RectF(MARGIN_L, 20f, MARGIN_L + 46f, 38f)
        canvas.drawRoundRect(pill, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE })
        canvas.drawText("CTECS", pill.centerX(), pill.centerY() + 3.2f, paint(8.5f, Color.WHITE, TF_BOLD, Paint.Align.CENTER))

        val title = if (model.projectInfo.projectName != "N/A") {
            "WEATHER MONITORING REPORT  •  ${model.projectInfo.projectName}"
        } else {
            "WEATHER MONITORING REPORT"
        }
        drawEllipsized(canvas, title, pill.right + 10f, 32f, 315f, paint(8.5f, COLOR_INK_PRIMARY, TF_BOLD))

        val rightText = "${model.reportId}  |  ${model.projectInfo.reportDateTimeText}"
        drawEllipsizedRight(canvas, rightText, MARGIN_R, 32f, 185f, paint(7.8f, COLOR_INK_MUTED, TF_REGULAR, Paint.Align.RIGHT))

        canvas.drawLine(MARGIN_L, 48f, MARGIN_R, 48f, Paint().apply { color = COLOR_BORDER; strokeWidth = 0.8f })
    }

    private fun drawRunningFooter(canvas: Canvas, pageNumber: Int, totalPages: Int, reportId: String) {
        canvas.drawLine(MARGIN_L, 806f, MARGIN_R, 806f, Paint().apply { color = COLOR_BORDER; strokeWidth = 0.8f })
        canvas.drawText(
            "CTECS | Weather Monitoring Report | Project Documentation",
            MARGIN_L,
            821f,
            paint(8f, COLOR_INK_MUTED, TF_MEDIUM)
        )
        canvas.drawText(
            "$reportId   •   Page $pageNumber of $totalPages",
            MARGIN_R,
            821f,
            paint(8f, COLOR_INK_MUTED, TF_MEDIUM, Paint.Align.RIGHT)
        )
    }

    // -------------------------------------------------------------------------
    // PAGE 1: OFFICIAL REPORT COVER PAGE
    // -------------------------------------------------------------------------
    private fun drawCoverPage(
        canvas: Canvas,
        model: WeatherReportDataModel,
        sitePhotoCount: Int = 0,
        totalPages: Int = TOTAL_PAGES
    ) {
        val info = model.projectInfo
        val cur = model.currentDetails

        // Architectural CTECS blue top header banner
        val topBanner = RectF(0f, 0f, A4_WIDTH_PT.toFloat(), 146f)
        val bannerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, A4_WIDTH_PT.toFloat(), 146f,
                Color.parseColor("#0F2A5F"), COLOR_CTECS_BLUE, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(topBanner, bannerPaint)

        // Subtle geometric diagonal accent stripes on banner right
        val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(26, 255, 255, 255) }
        val poly = Path().apply {
            moveTo(430f, 0f); lineTo(595f, 0f); lineTo(595f, 146f); lineTo(380f, 146f); close()
        }
        canvas.drawPath(poly, stripePaint)

        // CTECS Brand Mark on cover
        val brandBox = RectF(MARGIN_L, 28f, MARGIN_L + 84f, 58f)
        canvas.drawRoundRect(brandBox, 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawText("CTECS", brandBox.centerX(), brandBox.centerY() + 6f, paint(15f, COLOR_CTECS_BLUE, TF_BOLD, Paint.Align.CENTER))

        canvas.drawText("HIGHWAY ENGINEERING & FIELD INTELLIGENCE", brandBox.right + 14f, 40f, paint(8.5f, Color.parseColor("#BFDBFE"), TF_BOLD))
        canvas.drawText("Official Site Weather Documentation", brandBox.right + 14f, 54f, paint(9.5f, Color.WHITE, TF_REGULAR))

        // Main Cover Title
        canvas.drawText("WEATHER MONITORING REPORT", MARGIN_L, 102f, paint(24f, Color.WHITE, TF_BOLD))
        val subtitle = if (info.projectName != "N/A") info.projectName else "Highway Corridor Weather Assessment"
        drawEllipsized(canvas, subtitle, MARGIN_L, 124f, CONTENT_W - 100f, paint(11.5f, Color.parseColor("#DBEAFE"), TF_MEDIUM))

        // Status Badge on Banner Right
        val (stBg, stFg) = statusColors(info.statusBadge)
        drawPillRight(canvas, "● ${info.statusBadge}", MARGIN_R, 42f, stBg, stFg, 8.5f)

        // Report Identification & Project Metadata Card (y = 166..312)
        val metaRect = RectF(MARGIN_L, 166f, MARGIN_R, 314f)
        drawLightCard(canvas, metaRect, COLOR_SURFACE, COLOR_BORDER)

        canvas.drawText("DOCUMENT & PROJECT OVERVIEW", metaRect.left + 16f, metaRect.top + 20f, paint(9f, COLOR_CTECS_BLUE, TF_BOLD))
        canvas.drawLine(metaRect.left + 16f, metaRect.top + 27f, metaRect.right - 16f, metaRect.top + 27f, Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.8f })

        val metaRows = listOf(
            Triple("Project Name", info.projectName, "Project ID" to info.projectId),
            Triple("Report Location", info.locationName, "GPS Coordinates" to info.gpsLocationText),
            Triple("Current Chainage", if (info.sideText != "N/A") "${info.chainageText} (${info.sideText})" else info.chainageText, "Report ID" to model.reportId),
            Triple("Generated Date & Time", info.reportDateTimeText, "Data Source & Update" to "${info.dataSourceText} · ${info.lastUpdatedText}")
        )
        val col1X = metaRect.left + 16f
        val col2X = metaRect.left + 274f
        metaRows.forEachIndexed { idx, (l1, v1, rightPair) ->
            val y = metaRect.top + 44f + idx * 27f
            canvas.drawText(l1.uppercase(Locale.US), col1X, y, paint(7f, COLOR_INK_MUTED, TF_BOLD))
            drawEllipsized(canvas, v1, col1X, y + 11.5f, 242f, paint(9.2f, COLOR_INK_PRIMARY, TF_BOLD))

            canvas.drawText(rightPair.first.uppercase(Locale.US), col2X, y, paint(7f, COLOR_INK_MUTED, TF_BOLD))
            drawEllipsized(canvas, rightPair.second, col2X, y + 11.5f, 232f, paint(9.2f, COLOR_INK_PRIMARY, TF_BOLD))
        }

        // Executive Current Weather Summary Card (y = 330..502)
        val sumRect = RectF(MARGIN_L, 330f, MARGIN_R, 502f)
        drawLightCard(canvas, sumRect, Color.WHITE, COLOR_BORDER)

        canvas.drawText("EXECUTIVE CURRENT WEATHER SUMMARY", sumRect.left + 16f, sumRect.top + 20f, paint(9f, COLOR_CTECS_BLUE, TF_BOLD))
        drawPillRight(
            canvas,
            if (cur.hasObservation) "OBSERVED CONDITIONS" else "TELEMETRY UNAVAILABLE",
            sumRect.right - 16f,
            sumRect.top + 16f,
            if (cur.hasObservation) COLOR_CTECS_BLUE_SOFT else COLOR_SLATE_BG,
            if (cur.hasObservation) COLOR_CTECS_BLUE else COLOR_SLATE,
            7.5f
        )
        canvas.drawLine(sumRect.left + 16f, sumRect.top + 28f, sumRect.right - 16f, sumRect.top + 28f, Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.8f })

        // Hero Weather Icon + Temp + Condition
        WeatherReportImageRenderer.drawWeatherVectorIcon(
            canvas = canvas,
            condition = cur.condition,
            isDay = cur.isDay,
            isHeavyRain = cur.isHeavyRain,
            cx = sumRect.left + 50f,
            cy = sumRect.top + 74f,
            radius = 24f,
            moonCutoutColor = Color.WHITE
        )
        drawEllipsized(canvas, cur.temperatureText, sumRect.left + 88f, sumRect.top + 84f, 120f, paint(34f, COLOR_INK_PRIMARY, TF_BOLD))
        drawEllipsized(canvas, cur.conditionLabel, sumRect.left + 216f, sumRect.top + 66f, 285f, paint(14f, COLOR_INK_PRIMARY, TF_BOLD))
        drawEllipsized(
            canvas,
            "Feels Like: ${cur.feelsLikeText}   •   Min / Max: ${cur.todayMinMaxText}",
            sumRect.left + 216f,
            sumRect.top + 83f,
            290f,
            paint(9f, COLOR_INK_SECONDARY, TF_MEDIUM)
        )
        drawEllipsized(
            canvas,
            "Rain: ${cur.rainProbText} (${cur.expectedRainfallText})   •   Wind: ${cur.windSpeedDirText}   •   Humidity: ${cur.humidityText}",
            sumRect.left + 216f,
            sumRect.top + 98f,
            290f,
            paint(8.5f, COLOR_INK_MUTED, TF_REGULAR)
        )

        // Site Readiness Executive Strip inside cover summary
        val adv = model.screenshotHighwayAdvisory
        val (advBg, advFg) = advisoryColors(adv.status)
        val advBox = RectF(sumRect.left + 16f, sumRect.top + 114f, sumRect.right - 16f, sumRect.bottom - 14f)
        drawLightCard(canvas, advBox, advBg, advFg, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("SITE OPERATIONS READINESS: ${adv.status.label.uppercase(Locale.US)}", advBox.left + 12f, advBox.top + 16f, paint(8.5f, advFg, TF_BOLD))
        drawWrappedText(canvas, adv.reason, advBox.left + 12f, advBox.top + 30f, advBox.width() - 24f, 11.5f, 2, paint(8.5f, COLOR_INK_PRIMARY, TF_REGULAR))

        // Report Contents Outline (y = 518..702)
        val tocRect = RectF(MARGIN_L, 518f, MARGIN_R, 706f)
        drawLightCard(canvas, tocRect, COLOR_SURFACE, COLOR_BORDER_LIGHT)
        canvas.drawText("REPORT CONTENTS", tocRect.left + 16f, tocRect.top + 20f, paint(9f, COLOR_CTECS_BLUE, TF_BOLD))
        canvas.drawLine(tocRect.left + 16f, tocRect.top + 27f, tocRect.right - 16f, tocRect.top + 27f, Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.8f })

        val sections = buildList {
            add("Section 1" to ("Current Weather Conditions (Observed Telemetry)" to "Page 2"))
            add("Section 2" to ("Hourly Weather Forecast (Next 12 Hours)" to "Page 2"))
            add("Section 3" to ("Daily & Extended Weather Forecast (7–10 Days)" to "Page 3"))
            add("Section 4" to ("Rainfall Monitoring & Precipitation Outlook" to "Page 3"))
            add("Section 5" to ("Highway Construction Weather Advisory" to "Page 4"))
            add("Section 6" to ("Weather Trends & Comparison Charts" to "Page 5"))
            add("Section 7" to ("Project, GPS, Chainage & Telemetry Source Details" to "Page 6"))
            add("Section 8" to ("Executive Summary & Site Team Precautions" to "Page 6"))
            if (sitePhotoCount > 0) {
                val pageSpan = if (totalPages > TOTAL_PAGES + 1) "Pages 7–$totalPages" else "Page 7"
                val noun = if (sitePhotoCount == 1) "Photo" else "Photos"
                add("Section 9" to ("Site Photographic Documentation ($sitePhotoCount $noun)" to pageSpan))
            }
        }
        val rowStep = if (sections.size > 8) 17.2f else 19f
        sections.forEachIndexed { idx, (secNum, pair) ->
            val y = tocRect.top + 42f + idx * rowStep
            canvas.drawText(secNum, tocRect.left + 16f, y, paint(8.5f, COLOR_CTECS_BLUE, TF_BOLD))
            canvas.drawText(pair.first, tocRect.left + 76f, y, paint(8.5f, COLOR_INK_PRIMARY, TF_REGULAR))
            canvas.drawText(pair.second, tocRect.right - 16f, y, paint(8.5f, COLOR_INK_MUTED, TF_BOLD, Paint.Align.RIGHT))
        }

        // Formal Engineering Advisory Notice (y = 720..792) — NO fake signatures or seals
        val discRect = RectF(MARGIN_L, 720f, MARGIN_R, 792f)
        drawLightCard(canvas, discRect, Color.parseColor("#FFFBEB"), Color.parseColor("#F59E0B"), radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("ENGINEERING ADVISORY & DATA INTEGRITY NOTICE", discRect.left + 12f, discRect.top + 16f, paint(8f, COLOR_AMBER, TF_BOLD))
        drawWrappedText(
            canvas,
            "${model.engineeringDisclaimer} Unavailable fields are explicitly marked 'N/A' and are never fabricated.",
            discRect.left + 12f,
            discRect.top + 29f,
            discRect.width() - 24f,
            11.5f,
            4,
            paint(8f, COLOR_INK_SECONDARY, TF_REGULAR)
        )
    }

    // -------------------------------------------------------------------------
    // PAGE 2: SECTION 1 (CURRENT WEATHER) & SECTION 2 (HOURLY FORECAST)
    // -------------------------------------------------------------------------
    private fun drawPageTwoCurrentAndHourly(canvas: Canvas, model: WeatherReportDataModel) {
        val cur = model.currentDetails
        val sun = model.sunAtmosphere

        // SECTION 1: Current Weather Conditions (y = 64..352)
        drawSectionHeading(
            canvas,
            number = "SECTION 1",
            title = "Current Weather Conditions",
            tag = if (cur.hasObservation) "OBSERVED" else "UNAVAILABLE",
            y = 74f
        )

        val metrics = listOf(
            "Temperature" to cur.temperatureText,
            "Feels-Like Temp" to cur.feelsLikeText,
            "Today Min / Max" to cur.todayMinMaxText,
            "Weather Condition" to cur.conditionLabel,
            "Relative Humidity" to cur.humidityText,
            "Dew Point" to cur.dewPointText,
            "Wind Speed & Dir" to cur.windSpeedDirText,
            "Wind Gusts" to cur.windGustsText,
            "Atmospheric Pressure" to cur.pressureText,
            "Visibility" to cur.visibilityText,
            "Cloud Cover" to cur.cloudCoverText,
            "UV Index & Risk" to cur.uvIndexText,
            "Rain Probability" to cur.rainProbText,
            "Expected Rainfall" to cur.expectedRainfallText,
            "Sunrise" to sun.sunriseText,
            "Sunset (Daylight)" to "${sun.sunsetText} (${sun.daylightDurationText})"
        )

        val cols = 4
        val gap = 7f
        val tileW = (CONTENT_W - gap * (cols - 1)) / cols
        val tileH = 44f
        val gridTop = 88f

        metrics.forEachIndexed { idx, (label, value) ->
            val col = idx % cols
            val row = idx / cols
            val l = MARGIN_L + col * (tileW + gap)
            val t = gridTop + row * (tileH + gap)
            val tile = RectF(l, t, l + tileW, t + tileH)
            drawLightCard(canvas, tile, COLOR_SURFACE, COLOR_BORDER_LIGHT, radius = 5f, strokeWidth = 0.7f)
            drawEllipsized(canvas, label.uppercase(Locale.US), tile.left + 8f, tile.top + 14f, tileW - 14f, paint(6.8f, COLOR_INK_MUTED, TF_BOLD))
            val valColor = if (value == "N/A") COLOR_INK_MUTED else COLOR_INK_PRIMARY
            drawEllipsized(canvas, value, tile.left + 8f, tile.bottom - 10f, tileW - 14f, paint(9.6f, valColor, TF_BOLD))
        }

        // Active Weather Alerts Strip (y = 294..332)
        val alertBox = RectF(MARGIN_L, 294f, MARGIN_R, 332f)
        val topAlert = cur.alerts.firstOrNull()
        if (topAlert != null) {
            val isSevere = topAlert.severity == WeatherAlertSeverity.SEVERE
            val bg = if (isSevere) COLOR_RED_BG else COLOR_AMBER_BG
            val fg = if (isSevere) COLOR_RED else COLOR_AMBER
            drawLightCard(canvas, alertBox, bg, fg, radius = 5f, strokeWidth = 0.8f)
            canvas.drawText("ACTIVE WEATHER ALERT (${cur.alerts.size})", alertBox.left + 10f, alertBox.top + 14f, paint(7.8f, fg, TF_BOLD))
            drawEllipsized(canvas, "${topAlert.title}: ${topAlert.description}", alertBox.left + 10f, alertBox.bottom - 9f, alertBox.width() - 20f, paint(8.4f, COLOR_INK_PRIMARY, TF_MEDIUM))
        } else {
            drawLightCard(canvas, alertBox, COLOR_SURFACE, COLOR_BORDER_LIGHT, radius = 5f, strokeWidth = 0.7f)
            val msg = if (cur.hasObservation) {
                "Status: Observed at ${model.projectInfo.observationTimeText} · No active severe weather alerts issued."
            } else {
                "Status: ${cur.statusHeadline} · Unavailable readings are marked 'N/A'."
            }
            drawEllipsized(canvas, msg, alertBox.left + 10f, alertBox.centerY() + 3f, alertBox.width() - 20f, paint(8.5f, COLOR_INK_SECONDARY, TF_MEDIUM))
        }

        // SECTION 2: Hourly Forecast Table (y = 354..792)
        drawSectionHeading(
            canvas,
            number = "SECTION 2",
            title = "Hourly Weather Forecast",
            tag = "FORECAST PROJECTION",
            y = 362f
        )

        val rows = model.hourlyRows
        val tableRect = RectF(MARGIN_L, 376f, MARGIN_R, 790f)
        drawLightCard(canvas, tableRect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)

        if (rows.isEmpty()) {
            canvas.drawText(
                "Hourly weather forecast data is currently unavailable (offline or awaiting GPS lock).",
                tableRect.centerX(),
                tableRect.centerY(),
                paint(9.5f, COLOR_INK_MUTED, TF_MEDIUM, Paint.Align.CENTER)
            )
            return
        }

        // Table Header Bar
        val hdrRect = RectF(tableRect.left, tableRect.top, tableRect.right, tableRect.top + 26f)
        canvas.drawRoundRect(hdrRect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE })
        canvas.drawRect(hdrRect.left, hdrRect.top + 14f, hdrRect.right, hdrRect.bottom, Paint().apply { color = COLOR_CTECS_BLUE })

        val cTime = tableRect.left + 10f
        val cCond = tableRect.left + 64f
        val cTemp = tableRect.left + 190f
        val cFeels = tableRect.left + 238f
        val cRainP = tableRect.left + 288f
        val cRainM = tableRect.left + 338f
        val cWind = tableRect.left + 394f
        val cHum = tableRect.left + 476f

        val thP = paint(7.8f, Color.WHITE, TF_BOLD)
        canvas.drawText("TIME", cTime, hdrRect.centerY() + 3f, thP)
        canvas.drawText("CONDITION", cCond, hdrRect.centerY() + 3f, thP)
        canvas.drawText("TEMP", cTemp, hdrRect.centerY() + 3f, thP)
        canvas.drawText("FEELS", cFeels, hdrRect.centerY() + 3f, thP)
        canvas.drawText("RAIN %", cRainP, hdrRect.centerY() + 3f, thP)
        canvas.drawText("RAIN MM", cRainM, hdrRect.centerY() + 3f, thP)
        canvas.drawText("WIND & DIR", cWind, hdrRect.centerY() + 3f, thP)
        canvas.drawText("HUMID", cHum, hdrRect.centerY() + 3f, thP)

        val bodyTop = hdrRect.bottom
        val rowH = min(31.5f, (tableRect.bottom - bodyTop - 4f) / rows.size)
        val altBg = Paint().apply { color = COLOR_SURFACE }
        val rowDiv = Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.6f }

        rows.forEachIndexed { idx, row ->
            val yTop = bodyTop + idx * rowH
            val cy = yTop + rowH * 0.5f
            if (idx % 2 == 1) {
                canvas.drawRect(tableRect.left + 1f, yTop, tableRect.right - 1f, yTop + rowH, altBg)
            }
            if (idx > 0) {
                canvas.drawLine(tableRect.left, yTop, tableRect.right, yTop, rowDiv)
            }

            canvas.drawText(row.timeLabel, cTime, cy + 3.2f, paint(8.5f, COLOR_INK_PRIMARY, TF_BOLD))
            WeatherReportImageRenderer.drawWeatherVectorIcon(
                canvas, row.condition, row.isDay, row.isHeavyRain, cCond + 8f, cy, 7.5f,
                moonCutoutColor = if (idx % 2 == 1) COLOR_SURFACE else Color.WHITE
            )
            drawEllipsized(canvas, row.conditionLabel, cCond + 22f, cy + 3.2f, 102f, paint(8.3f, COLOR_INK_SECONDARY, TF_REGULAR))
            canvas.drawText(row.tempText, cTemp, cy + 3.2f, paint(8.8f, COLOR_INK_PRIMARY, TF_BOLD))
            canvas.drawText(row.feelsLikeText, cFeels, cy + 3.2f, paint(8.3f, COLOR_INK_SECONDARY, TF_REGULAR))

            val rpColor = when {
                row.rainProbPercent >= 65 -> COLOR_AMBER
                row.rainProbPercent >= 35 -> COLOR_CTECS_BLUE
                else -> COLOR_INK_MUTED
            }
            canvas.drawText("${row.rainProbPercent}%", cRainP, cy + 3.2f, paint(8.5f, rpColor, TF_BOLD))
            canvas.drawText(row.rainfallText, cRainM, cy + 3.2f, paint(8.3f, COLOR_INK_SECONDARY, TF_REGULAR))
            drawEllipsized(canvas, row.windText, cWind, cy + 3.2f, 78f, paint(8.2f, COLOR_INK_SECONDARY, TF_REGULAR))
            canvas.drawText(row.humidityText, cHum, cy + 3.2f, paint(8.3f, COLOR_INK_SECONDARY, TF_REGULAR))
        }
    }

    // -------------------------------------------------------------------------
    // PAGE 3: SECTION 3 (DAILY FORECAST) & SECTION 4 (RAINFALL MONITORING)
    // -------------------------------------------------------------------------
    private fun drawPageThreeDailyAndRain(canvas: Canvas, model: WeatherReportDataModel) {
        // SECTION 3: Daily & Extended Forecast (y = 64..424)
        drawSectionHeading(
            canvas,
            number = "SECTION 3",
            title = "Daily & Extended Weather Forecast (7–10 Days)",
            tag = "MODEL FORECAST",
            y = 74f
        )

        val days = model.dailyRows
        val tableRect = RectF(MARGIN_L, 88f, MARGIN_R, 418f)
        drawLightCard(canvas, tableRect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)

        if (days.isEmpty()) {
            canvas.drawText(
                "Extended 7–10 day forecast is currently unavailable.",
                tableRect.centerX(),
                tableRect.centerY(),
                paint(9.5f, COLOR_INK_MUTED, TF_MEDIUM, Paint.Align.CENTER)
            )
        } else {
            val hdrRect = RectF(tableRect.left, tableRect.top, tableRect.right, tableRect.top + 25f)
            canvas.drawRoundRect(hdrRect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE })
            canvas.drawRect(hdrRect.left, hdrRect.top + 14f, hdrRect.right, hdrRect.bottom, Paint().apply { color = COLOR_CTECS_BLUE })

            val cDate = tableRect.left + 8f
            val cCond = tableRect.left + 100f
            val cTemp = tableRect.left + 212f
            val cRain = tableRect.left + 286f
            val cWind = tableRect.left + 358f
            val cHum = tableRect.left + 422f
            val cWarn = tableRect.left + 458f

            val thP = paint(7.4f, Color.WHITE, TF_BOLD)
            canvas.drawText("DATE / DAY", cDate, hdrRect.centerY() + 2.8f, thP)
            canvas.drawText("CONDITION", cCond, hdrRect.centerY() + 2.8f, thP)
            canvas.drawText("MIN / MAX", cTemp, hdrRect.centerY() + 2.8f, thP)
            canvas.drawText("RAIN % · MM", cRain, hdrRect.centerY() + 2.8f, thP)
            canvas.drawText("WIND", cWind, hdrRect.centerY() + 2.8f, thP)
            canvas.drawText("HUM", cHum, hdrRect.centerY() + 2.8f, thP)
            canvas.drawText("WARNING", cWarn, hdrRect.centerY() + 2.8f, thP)

            val bodyTop = hdrRect.bottom
            val rowH = min(38f, (tableRect.bottom - bodyTop - 4f) / days.size)
            val altBg = Paint().apply { color = COLOR_SURFACE }
            val divP = Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.6f }

            days.forEachIndexed { idx, day ->
                val yTop = bodyTop + idx * rowH
                val cy = yTop + rowH * 0.5f
                if (idx % 2 == 1) canvas.drawRect(tableRect.left + 1f, yTop, tableRect.right - 1f, yTop + rowH, altBg)
                if (idx > 0) canvas.drawLine(tableRect.left, yTop, tableRect.right, yTop, divP)

                drawEllipsized(canvas, day.dateDayLabel, cDate, cy + 3f, 88f, paint(8f, COLOR_INK_PRIMARY, TF_BOLD))
                WeatherReportImageRenderer.drawWeatherVectorIcon(
                    canvas, day.condition, true, day.rainfallMm >= 10.0, cCond + 7f, cy, 7f,
                    moonCutoutColor = if (idx % 2 == 1) COLOR_SURFACE else Color.WHITE
                )
                drawEllipsized(canvas, day.conditionLabel, cCond + 19f, cy + 3f, 88f, paint(8f, COLOR_INK_SECONDARY, TF_REGULAR))
                drawEllipsized(canvas, "${day.minTempText} / ${day.maxTempText}", cTemp, cy + 3f, 70f, paint(8.2f, COLOR_INK_PRIMARY, TF_BOLD))
                drawEllipsized(canvas, "${day.rainProbPercent}% · ${day.rainfallText}", cRain, cy + 3f, 68f, paint(8f, COLOR_CTECS_CYAN, TF_MEDIUM))
                drawEllipsized(canvas, day.windText, cWind, cy + 3f, 60f, paint(7.8f, COLOR_INK_SECONDARY, TF_REGULAR))
                drawEllipsized(canvas, day.humidityText, cHum, cy + 3f, 32f, paint(7.8f, COLOR_INK_SECONDARY, TF_REGULAR))

                val warnColor = when (day.warningText) {
                    "Normal" -> COLOR_GREEN
                    "High Rain Risk", "Extreme Heat", "Cold Alert" -> COLOR_AMBER
                    else -> COLOR_RED
                }
                drawEllipsized(canvas, day.warningText, cWarn, cy + 3f, 60f, paint(7.6f, warnColor, TF_BOLD))
            }
        }

        // SECTION 4: Rainfall Monitoring (y = 438..792)
        drawSectionHeading(
            canvas,
            number = "SECTION 4",
            title = "Rainfall Monitoring & Precipitation Outlook",
            tag = model.rainSummary.statusBadge,
            y = 446f
        )

        val rain = model.rainSummary
        val rainGridTop = 460f
        val rCols = 3
        val rGap = 8f
        val rTileW = (CONTENT_W - rGap * (rCols - 1)) / rCols
        val rTileH = 44f
        val rainItems = listOf(
            "Current Rain Status" to rain.currentRainfallStatus,
            "Rain Probability (Peak 12h)" to rain.rainProbabilityText,
            "Expected Rainfall (24h)" to rain.expectedRainfallText,
            "Rain Window Estimate" to rain.startStopEstimateText,
            "Recent Rainfall (Feed)" to rain.recentRainfallText,
            "Daily Rainfall Summary" to rain.dailyRainfallSummaryText
        )
        rainItems.forEachIndexed { idx, (lbl, valTxt) ->
            val c = idx % rCols
            val r = idx / rCols
            val l = MARGIN_L + c * (rTileW + rGap)
            val t = rainGridTop + r * (rTileH + rGap)
            val tile = RectF(l, t, l + rTileW, t + rTileH)
            drawLightCard(canvas, tile, COLOR_SURFACE, COLOR_BORDER_LIGHT, radius = 5f, strokeWidth = 0.7f)
            drawEllipsized(canvas, lbl.uppercase(Locale.US), tile.left + 8f, tile.top + 13f, rTileW - 14f, paint(6.8f, COLOR_INK_MUTED, TF_BOLD))
            drawEllipsized(canvas, valTxt, tile.left + 8f, tile.bottom - 10f, rTileW - 14f, paint(8.6f, COLOR_INK_PRIMARY, TF_BOLD))
        }

        // Heavy Rain Warning Callout (if active/applicable)
        val warnTop = 566f
        val chartTop = if (!rain.rainAlertText.isNullOrBlank()) {
            val warnRect = RectF(MARGIN_L, warnTop, MARGIN_R, warnTop + 34f)
            drawLightCard(canvas, warnRect, COLOR_RED_BG, COLOR_RED, radius = 5f, strokeWidth = 0.8f)
            canvas.drawText("HEAVY RAIN / PRECIPITATION WARNING", warnRect.left + 10f, warnRect.top + 13f, paint(7.4f, COLOR_RED, TF_BOLD))
            drawEllipsized(canvas, rain.rainAlertText, warnRect.left + 10f, warnRect.bottom - 8f, warnRect.width() - 20f, paint(8.2f, COLOR_INK_PRIMARY, TF_MEDIUM))
            warnTop + 44f
        } else {
            warnTop
        }

        // Compact Rainfall Bar Chart inside Section 4
        val rainChartRect = RectF(MARGIN_L, chartTop, MARGIN_R, 790f)
        drawRainChartPdf(canvas, rainChartRect, model.chartHours.take(16), "HOURLY RAIN PROBABILITY (%) & EXPECTED RAINFALL (mm)")
    }

    // -------------------------------------------------------------------------
    // PAGE 4: SECTION 5 (HIGHWAY CONSTRUCTION WEATHER ADVISORY)
    // -------------------------------------------------------------------------
    private fun drawPageFourHighwayAdvisory(canvas: Canvas, model: WeatherReportDataModel) {
        drawSectionHeading(
            canvas,
            number = "SECTION 5",
            title = "Highway Construction Weather Advisory",
            tag = "ENGINEERING SUPPORT",
            y = 74f
        )

        // Sub-caption showing active bituminous spec & site temp verification status
        val specNote = "Configured Profile: ${model.projectInfo.bituminousProfileLabel} (${model.projectInfo.morthRevisionLabel})   •   Site Surface Temp: ${model.projectInfo.siteSurfaceTempText}"
        drawEllipsized(canvas, specNote, MARGIN_L, 92f, CONTENT_W, paint(8.3f, COLOR_INK_MUTED, TF_MEDIUM))

        val items = model.pdfHighwayAdvisories
        val listTop = 104f
        val listBottom = 716f
        val gap = 7f
        val rowH = (listBottom - listTop - gap * (items.size - 1)) / max(1, items.size)

        items.forEachIndexed { idx, item ->
            val top = listTop + idx * (rowH + gap)
            val card = RectF(MARGIN_L, top, MARGIN_R, top + rowH)
            val (bg, fg) = advisoryColors(item.status)
            drawLightCard(canvas, card, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)

            // Left semantic color bar
            canvas.drawRoundRect(RectF(card.left + 1f, card.top + 6f, card.left + 5f, card.bottom - 6f), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg })

            // Title & Status Pill
            drawEllipsized(canvas, "${idx + 1}. ${item.title}", card.left + 14f, card.top + 18f, 355f, paint(9.8f, COLOR_INK_PRIMARY, TF_BOLD))
            drawPillRight(canvas, item.status.label.uppercase(Locale.US), card.right - 12f, card.top + 15f, bg, fg, 7.6f)

            // Concise technical reasoning (up to 2 lines cleanly wrapped)
            drawWrappedText(
                canvas = canvas,
                text = item.reason,
                x = card.left + 14f,
                startY = card.top + 34f,
                maxWidth = card.width() - 28f,
                lineHeight = 11.5f,
                maxLines = 2,
                paint = paint(8.4f, COLOR_INK_SECONDARY, TF_REGULAR)
            )
        }

        // Formal Non-Acceptance-Criteria Disclaimer Box (y = 728..792)
        val discRect = RectF(MARGIN_L, 728f, MARGIN_R, 792f)
        drawLightCard(canvas, discRect, COLOR_AMBER_BG, COLOR_AMBER, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("SPECIFICATION & COMPLIANCE NOTICE", discRect.left + 12f, discRect.top + 15f, paint(8f, COLOR_AMBER, TF_BOLD))
        drawWrappedText(
            canvas,
            model.engineeringDisclaimer,
            discRect.left + 12f,
            discRect.top + 28f,
            discRect.width() - 24f,
            11f,
            3,
            paint(8f, COLOR_INK_PRIMARY, TF_REGULAR)
        )
    }

    // -------------------------------------------------------------------------
    // PAGE 5: SECTION 6 (WEATHER CHARTS — ALL 5 PROFESSIONAL CHARTS)
    // -------------------------------------------------------------------------
    private fun drawPageFiveWeatherCharts(canvas: Canvas, model: WeatherReportDataModel) {
        drawSectionHeading(
            canvas,
            number = "SECTION 6",
            title = "Weather Trends & Comparison Charts",
            tag = "FORECAST ANALYTICS",
            y = 74f
        )

        val hours = model.chartHours.take(18)
        val colGap = 12f
        val rowGap = 14f
        val halfW = (CONTENT_W - colGap) / 2f
        val chartH = 216f

        // Row 1: Temperature Trend | Rain Probability & Rainfall
        val r1Top = 90f
        drawTempTrendChartPdf(canvas, RectF(MARGIN_L, r1Top, MARGIN_L + halfW, r1Top + chartH), model, hours)
        drawRainChartPdf(canvas, RectF(MARGIN_L + halfW + colGap, r1Top, MARGIN_R, r1Top + chartH), hours.take(12), "RAIN PROBABILITY (%) & RAINFALL (mm)")

        // Row 2: Wind Speed & Gusts | Relative Humidity Trend
        val r2Top = r1Top + chartH + rowGap
        drawWindTrendChartPdf(canvas, RectF(MARGIN_L, r2Top, MARGIN_L + halfW, r2Top + chartH), model, hours)
        drawHumidityTrendChartPdf(canvas, RectF(MARGIN_L + halfW + colGap, r2Top, MARGIN_R, r2Top + chartH), hours)

        // Row 3: Daily Max / Min Temperature Comparison (Full Width)
        val r3Top = r2Top + chartH + rowGap
        drawDailyTempComparisonChartPdf(canvas, RectF(MARGIN_L, r3Top, MARGIN_R, 790f), model)
    }

    // -------------------------------------------------------------------------
    // PAGE 6: SECTION 7 (PROJECT & LOCATION DETAILS) & SECTION 8 (SUMMARY & PRECAUTIONS)
    // -------------------------------------------------------------------------
    private fun drawPageSixProjectAndSummary(canvas: Canvas, model: WeatherReportDataModel) {
        val info = model.projectInfo

        // SECTION 7: Project and Location Details (y = 64..304)
        drawSectionHeading(
            canvas,
            number = "SECTION 7",
            title = "Project & Location Details",
            tag = "TELEMETRY METADATA",
            y = 74f
        )

        val projRect = RectF(MARGIN_L, 88f, MARGIN_R, 294f)
        drawLightCard(canvas, projRect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)

        val projRows = listOf(
            ("Project Name" to info.projectName) to ("Project ID" to info.projectId),
            ("GPS Location" to info.gpsLocationText) to ("Location Name" to info.locationName),
            ("Current Chainage" to info.chainageText) to ("Road Side (LHS / RHS)" to info.sideText),
            ("Weather Observation Location" to info.observationLocationText) to ("Data Source" to info.dataSourceText),
            ("Observation Time" to info.observationTimeText) to ("Last Updated Time" to info.lastUpdatedText),
            ("Forecast Period" to info.forecastPeriodText) to ("Report Generation Time" to info.reportDateTimeText)
        )

        val rH = (projRect.height() - 8f) / projRows.size
        val divP = Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.6f }
        val altP = Paint().apply { color = COLOR_SURFACE }
        val midX = projRect.left + projRect.width() / 2f

        projRows.forEachIndexed { idx, (leftPair, rightPair) ->
            val top = projRect.top + 4f + idx * rH
            if (idx % 2 == 1) canvas.drawRect(projRect.left + 1f, top, projRect.right - 1f, top + rH, altP)
            if (idx > 0) canvas.drawLine(projRect.left, top, projRect.right, top, divP)

            canvas.drawText(leftPair.first.uppercase(Locale.US), projRect.left + 12f, top + 12f, paint(6.8f, COLOR_INK_MUTED, TF_BOLD))
            drawEllipsized(canvas, leftPair.second, projRect.left + 12f, top + 24f, projRect.width() / 2f - 22f, paint(8.8f, COLOR_INK_PRIMARY, TF_BOLD))

            canvas.drawText(rightPair.first.uppercase(Locale.US), midX + 12f, top + 12f, paint(6.8f, COLOR_INK_MUTED, TF_BOLD))
            drawEllipsized(canvas, rightPair.second, midX + 12f, top + 24f, projRect.width() / 2f - 22f, paint(8.8f, COLOR_INK_PRIMARY, TF_BOLD))
        }
        canvas.drawLine(midX, projRect.top + 4f, midX, projRect.bottom - 4f, divP)

        // SECTION 8: Summary and Precautions (y = 316..790)
        drawSectionHeading(
            canvas,
            number = "SECTION 8",
            title = "Executive Summary & Site Precautions",
            tag = "SITE BRIEFING",
            y = 324f
        )

        val sum = model.summarySection
        val blocks = listOf(
            "Overall Weather Condition" to sum.overallWeatherCondition,
            "Expected Weather Changes" to sum.expectedWeatherChanges,
            "Rain & Temperature Risks" to sum.rainAndTemperatureRisks,
            "Potential Impact on Planned Highway Activities" to sum.highwayActivityImpact
        )

        var curY = 338f
        blocks.forEach { (heading, body) ->
            val boxH = 66f
            val box = RectF(MARGIN_L, curY, MARGIN_R, curY + boxH)
            drawLightCard(canvas, box, COLOR_SURFACE, COLOR_BORDER_LIGHT, radius = 5f, strokeWidth = 0.7f)
            canvas.drawRect(box.left + 1f, box.top + 6f, box.left + 4f, box.bottom - 6f, Paint().apply { color = COLOR_CTECS_BLUE })
            canvas.drawText(heading.uppercase(Locale.US), box.left + 12f, box.top + 15f, paint(7.8f, COLOR_CTECS_BLUE, TF_BOLD))
            drawWrappedText(canvas, body, box.left + 12f, box.top + 28f, box.width() - 24f, 11.5f, 3, paint(8.5f, COLOR_INK_PRIMARY, TF_REGULAR))
            curY += boxH + 8f
        }

        // Recommended Precautions Box (fills remainder cleanly to y = 788)
        val precBox = RectF(MARGIN_L, curY, MARGIN_R, 788f)
        drawLightCard(canvas, precBox, COLOR_CTECS_BLUE_SOFT, COLOR_CTECS_BLUE_BRIGHT, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("RECOMMENDED PRECAUTIONS FOR SITE TEAMS", precBox.left + 12f, precBox.top + 17f, paint(8.4f, COLOR_CTECS_BLUE, TF_BOLD))

        var bulletY = precBox.top + 33f
        val bulletPaint = paint(8.4f, COLOR_INK_PRIMARY, TF_REGULAR)
        sum.recommendedPrecautions.forEach { item ->
            if (bulletY < precBox.bottom - 16f) {
                canvas.drawCircle(precBox.left + 16f, bulletY - 3f, 2.2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE })
                val linesDrawn = drawWrappedText(
                    canvas = canvas,
                    text = item,
                    x = precBox.left + 25f,
                    startY = bulletY,
                    maxWidth = precBox.width() - 38f,
                    lineHeight = 11.5f,
                    maxLines = 2,
                    paint = bulletPaint
                )
                bulletY += linesDrawn * 11.5f + 6f
            }
        }
    }

    // -------------------------------------------------------------------------
    // HIGH-RESOLUTION LIGHT-THEME VECTOR CHARTS FOR PDF
    // -------------------------------------------------------------------------
    private fun drawTempTrendChartPdf(
        canvas: Canvas,
        rect: RectF,
        model: WeatherReportDataModel,
        hours: List<WeatherReportHourlyRow>
    ) {
        drawLightCard(canvas, rect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("TEMPERATURE TREND (ACTUAL & FEELS-LIKE)", rect.left + 10f, rect.top + 16f, paint(7.8f, COLOR_INK_PRIMARY, TF_BOLD))
        canvas.drawText("— Temp   -- Feels", rect.right - 10f, rect.top + 16f, paint(7f, COLOR_INK_MUTED, TF_MEDIUM, Paint.Align.RIGHT))

        if (hours.size < 2) {
            drawEmptyChartPdf(canvas, rect, "Temperature trend unavailable")
            return
        }

        val unit = model.snapshot.settings.temperatureUnit
        val plot = RectF(rect.left + 34f, rect.top + 30f, rect.right - 12f, rect.bottom - 22f)
        val temps = hours.map { it.tempC }
        val feels = hours.map { it.feelsLikeC }
        val minV = min(temps.min(), feels.min()) - 2.0
        val maxV = (max(temps.max(), feels.max()) + 2.0).coerceAtLeast(minV + 4.0)

        drawPdfGrid(canvas, plot, 3) { frac -> unit.format(maxV - (maxV - minV) * frac) }
        drawPdfSeriesLine(canvas, plot, feels, minV, maxV, COLOR_CTECS_CYAN, 1.3f, dashed = true, fill = false)
        drawPdfSeriesLine(canvas, plot, temps, minV, maxV, COLOR_CTECS_BLUE, 2.1f, dashed = false, fill = true, areaTopColor = Color.argb(42, 37, 99, 235))
        drawPdfPeakTrough(canvas, plot, temps, minV, maxV, COLOR_CTECS_BLUE) { unit.format(it) }
        drawPdfTimeAxis(canvas, plot, hours)
    }

    private fun drawRainChartPdf(
        canvas: Canvas,
        rect: RectF,
        hours: List<WeatherReportHourlyRow>,
        title: String
    ) {
        drawLightCard(canvas, rect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText(title, rect.left + 10f, rect.top + 16f, paint(7.8f, COLOR_INK_PRIMARY, TF_BOLD))

        if (hours.isEmpty()) {
            drawEmptyChartPdf(canvas, rect, "Hourly rainfall data unavailable")
            return
        }

        val plot = RectF(rect.left + 32f, rect.top + 32f, rect.right - 12f, rect.bottom - 22f)
        drawPdfGrid(canvas, plot, 2) { frac -> "${((1f - frac) * 100f).roundToInt()}%" }

        val slotW = plot.width() / hours.size
        val barW = min(16f, slotW * 0.56f)
        val lblP = paint(6.8f, COLOR_INK_MUTED, TF_REGULAR, Paint.Align.CENTER)
        val valP = paint(6.8f, COLOR_CTECS_BLUE, TF_BOLD, Paint.Align.CENTER)

        hours.forEachIndexed { idx, row ->
            val cx = plot.left + slotW * (idx + 0.5f)
            val frac = (row.rainProbPercent / 100f).coerceIn(0f, 1f)
            val h = max(if (row.rainProbPercent > 0) 3f else 1f, plot.height() * frac)
            val bar = RectF(cx - barW / 2f, plot.bottom - h, cx + barW / 2f, plot.bottom)
            val barColor = when {
                row.rainProbPercent >= 70 || row.rainfallMm >= 3.0 -> COLOR_AMBER
                row.rainProbPercent >= 35 -> COLOR_CTECS_BLUE_BRIGHT
                else -> Color.parseColor("#93C5FD")
            }
            canvas.drawRoundRect(bar, 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColor })

            if (row.rainProbPercent >= 25 || row.rainfallMm >= 0.2) {
                val topTxt = if (row.rainfallMm >= 0.2) String.format(Locale.US, "%.1f", row.rainfallMm) else "${row.rainProbPercent}%"
                canvas.drawText(topTxt, cx, max(plot.top + 6f, bar.top - 2.5f), valP)
            }
            if (idx % 2 == 0 || hours.size <= 8) {
                canvas.drawText(row.timeLabel.replace(":00", ""), cx, rect.bottom - 7f, lblP)
            }
        }
    }

    private fun drawWindTrendChartPdf(
        canvas: Canvas,
        rect: RectF,
        model: WeatherReportDataModel,
        hours: List<WeatherReportHourlyRow>
    ) {
        drawLightCard(canvas, rect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)
        val windUnit = model.snapshot.settings.windSpeedUnit
        canvas.drawText("WIND SPEED & GUSTS (${windUnit.symbol.uppercase(Locale.US)})", rect.left + 10f, rect.top + 16f, paint(7.8f, COLOR_INK_PRIMARY, TF_BOLD))
        canvas.drawText("40 km/h limit", rect.right - 10f, rect.top + 16f, paint(6.8f, COLOR_RED, TF_MEDIUM, Paint.Align.RIGHT))

        if (hours.size < 2) {
            drawEmptyChartPdf(canvas, rect, "Wind speed trend unavailable")
            return
        }

        val plot = RectF(rect.left + 32f, rect.top + 30f, rect.right - 12f, rect.bottom - 22f)
        val speeds = hours.map { it.windSpeedKmh }
        val gusts = hours.map { it.windGustsKmh }
        val minV = 0.0
        val maxV = max(45.0, gusts.max() * 1.15)

        drawPdfGrid(canvas, plot, 3) { frac ->
            val v = maxV - (maxV - minV) * frac
            val conv = when (windUnit) {
                WindSpeedUnit.KMH -> v
                WindSpeedUnit.MS -> v / 3.6
                WindSpeedUnit.MPH -> v * 0.621371
            }
            String.format(Locale.US, "%.0f", conv)
        }

        val limitY = valToY(40.0, minV, maxV, plot)
        canvas.drawLine(plot.left, limitY, plot.right, limitY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 185, 28, 28)
            strokeWidth = 1f
            pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
        })

        drawPdfSeriesLine(canvas, plot, gusts, minV, maxV, COLOR_AMBER, 1.3f, dashed = true, fill = false)
        drawPdfSeriesLine(canvas, plot, speeds, minV, maxV, COLOR_CTECS_CYAN, 2.1f, dashed = false, fill = true, areaTopColor = Color.argb(42, 2, 132, 199))
        drawPdfPeakTrough(canvas, plot, speeds, minV, maxV, COLOR_CTECS_CYAN) { windUnit.format(it) }
        drawPdfTimeAxis(canvas, plot, hours)
    }

    private fun drawHumidityTrendChartPdf(
        canvas: Canvas,
        rect: RectF,
        hours: List<WeatherReportHourlyRow>
    ) {
        drawLightCard(canvas, rect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("RELATIVE HUMIDITY TREND (%)", rect.left + 10f, rect.top + 16f, paint(7.8f, COLOR_INK_PRIMARY, TF_BOLD))

        if (hours.size < 2) {
            drawEmptyChartPdf(canvas, rect, "Humidity trend unavailable")
            return
        }

        val plot = RectF(rect.left + 32f, rect.top + 30f, rect.right - 12f, rect.bottom - 22f)
        val values = hours.map { it.humidityPercent.toDouble() }
        drawPdfGrid(canvas, plot, 2) { frac -> "${((1f - frac) * 100f).roundToInt()}%" }
        drawPdfSeriesLine(canvas, plot, values, 0.0, 100.0, COLOR_TEAL, 2.1f, dashed = false, fill = true, areaTopColor = Color.argb(44, 13, 148, 136))
        drawPdfPeakTrough(canvas, plot, values, 0.0, 100.0, COLOR_TEAL) { "${it.roundToInt()}%" }
        drawPdfTimeAxis(canvas, plot, hours)
    }

    private fun drawDailyTempComparisonChartPdf(
        canvas: Canvas,
        rect: RectF,
        model: WeatherReportDataModel
    ) {
        drawLightCard(canvas, rect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)
        canvas.drawText("DAILY MAXIMUM & MINIMUM TEMPERATURE COMPARISON", rect.left + 10f, rect.top + 16f, paint(7.8f, COLOR_INK_PRIMARY, TF_BOLD))

        val days = model.dailyRows
        if (days.isEmpty()) {
            drawEmptyChartPdf(canvas, rect, "Daily temperature comparison unavailable")
            return
        }

        val unit = model.snapshot.settings.temperatureUnit
        val plot = RectF(rect.left + 38f, rect.top + 34f, rect.right - 14f, rect.bottom - 32f)
        val minV = days.minOf { it.minTempC } - 2.0
        val maxV = (days.maxOf { it.maxTempC } + 2.0).coerceAtLeast(minV + 5.0)
        drawPdfGrid(canvas, plot, 3) { frac -> unit.format(maxV - (maxV - minV) * frac) }

        val slotW = plot.width() / days.size
        val barW = min(22f, slotW * 0.34f)
        val hiP = paint(7.6f, COLOR_AMBER, TF_BOLD, Paint.Align.CENTER)
        val loP = paint(7.4f, COLOR_CTECS_BLUE, TF_MEDIUM, Paint.Align.CENTER)
        val dayP = paint(7.6f, COLOR_INK_PRIMARY, TF_BOLD, Paint.Align.CENTER)
        val rainP = paint(6.8f, COLOR_CTECS_CYAN, TF_MEDIUM, Paint.Align.CENTER)

        days.forEachIndexed { idx, day ->
            val cx = plot.left + slotW * (idx + 0.5f)
            val yHi = valToY(day.maxTempC, minV, maxV, plot)
            val yLo = valToY(day.minTempC, minV, maxV, plot).coerceAtLeast(yHi + 8f)
            val bar = RectF(cx - barW / 2f, yHi, cx + barW / 2f, yLo)
            val grad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, bar.top, 0f, bar.bottom, COLOR_AMBER, COLOR_CTECS_BLUE_BRIGHT, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(bar, 4f, 4f, grad)
            canvas.drawText(day.maxTempText, cx, max(rect.top + 28f, bar.top - 3.5f), hiP)
            canvas.drawText(day.minTempText, cx, min(plot.bottom + 9f, bar.bottom + 9f), loP)
            val shortDay = day.dateDayLabel.substringBefore(",").removePrefix("Today (").take(6)
            canvas.drawText(shortDay, cx, rect.bottom - 16f, dayP)
            canvas.drawText("Rain ${day.rainProbPercent}%", cx, rect.bottom - 6f, rainP)
        }
    }

    private fun drawPdfGrid(canvas: Canvas, plot: RectF, steps: Int, labelForFrac: (Float) -> String) {
        val gPaint = Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.6f }
        val lblP = paint(6.8f, COLOR_INK_MUTED, TF_REGULAR, Paint.Align.RIGHT)
        for (i in 0..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = plot.top + plot.height() * frac
            canvas.drawLine(plot.left, y, plot.right, y, gPaint)
            canvas.drawText(labelForFrac(frac), plot.left - 4f, y + 2.5f, lblP)
        }
    }

    private fun drawPdfSeriesLine(
        canvas: Canvas,
        plot: RectF,
        values: List<Double>,
        minV: Double,
        maxV: Double,
        strokeColor: Int,
        strokeW: Float,
        dashed: Boolean,
        fill: Boolean,
        areaTopColor: Int = Color.TRANSPARENT
    ) {
        if (values.size < 2) return
        val linePath = Path()
        val fillPath = Path()
        val dx = plot.width() / (values.size - 1)
        values.forEachIndexed { idx, v ->
            val x = plot.left + idx * dx
            val y = valToY(v, minV, maxV, plot)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, plot.bottom)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(plot.right, plot.bottom)
        fillPath.close()

        if (fill) {
            val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, plot.top, 0f, plot.bottom, areaTopColor, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            canvas.drawPath(fillPath, fp)
        }

        val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            if (dashed) pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
        }
        canvas.drawPath(linePath, lp)
    }

    private fun drawPdfPeakTrough(
        canvas: Canvas,
        plot: RectF,
        values: List<Double>,
        minV: Double,
        maxV: Double,
        dotColor: Int,
        formatter: (Double) -> String
    ) {
        val maxIdx = values.indices.maxByOrNull { values[it] } ?: return
        val minIdx = values.indices.minByOrNull { values[it] } ?: return
        val dx = if (values.size > 1) plot.width() / (values.size - 1) else 0f
        val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }
        val lblP = paint(6.8f, COLOR_INK_PRIMARY, TF_BOLD, Paint.Align.CENTER)
        val indices = if (maxIdx == minIdx) listOf(maxIdx) else listOf(maxIdx, minIdx)
        indices.forEach { idx ->
            val dotX = plot.left + idx * dx
            val dotY = valToY(values[idx], minV, maxV, plot)
            canvas.drawCircle(dotX, dotY, 2.8f, dotP)
            val txtX = dotX.coerceIn(plot.left + 14f, plot.right - 14f)
            val txtY = if (idx == maxIdx) max(plot.top + 7f, dotY - 5f) else min(plot.bottom - 2f, dotY + 10f)
            canvas.drawText(formatter(values[idx]), txtX, txtY, lblP)
        }
    }

    private fun drawPdfTimeAxis(canvas: Canvas, plot: RectF, hours: List<WeatherReportHourlyRow>) {
        val lblP = paint(6.8f, COLOR_INK_MUTED, TF_REGULAR, Paint.Align.CENTER)
        val dx = if (hours.size > 1) plot.width() / (hours.size - 1) else 0f
        val step = max(1, hours.size / 5)
        hours.forEachIndexed { idx, row ->
            if (idx == 0 || idx == hours.lastIndex || idx % step == 0) {
                val x = (plot.left + idx * dx).coerceIn(plot.left + 12f, plot.right - 12f)
                canvas.drawText(row.timeLabel.replace(":00", ""), x, plot.bottom + 12f, lblP)
            }
        }
    }

    private fun drawEmptyChartPdf(canvas: Canvas, rect: RectF, msg: String) {
        canvas.drawText(msg, rect.centerX(), rect.centerY() + 6f, paint(8.5f, COLOR_INK_MUTED, TF_REGULAR, Paint.Align.CENTER))
    }

    private fun valToY(value: Double, minV: Double, maxV: Double, plot: RectF): Float {
        val span = (maxV - minV).coerceAtLeast(0.001)
        val norm = ((value - minV) / span).toFloat().coerceIn(0f, 1f)
        return plot.bottom - norm * plot.height()
    }

    // -------------------------------------------------------------------------
    // SHARED PDF TYPOGRAPHY & PRIMITIVES
    // -------------------------------------------------------------------------
    private fun drawSectionHeading(canvas: Canvas, number: String, title: String, tag: String, y: Float) {
        val numP = paint(8.5f, COLOR_CTECS_BLUE, TF_BOLD)
        canvas.drawText(number, MARGIN_L, y, numP)
        val titleP = paint(12.5f, COLOR_INK_PRIMARY, TF_BOLD)
        drawEllipsized(canvas, title, MARGIN_L + 58f, y, 360f, titleP)
        drawPillRight(canvas, tag, MARGIN_R, y - 3.5f, COLOR_CTECS_BLUE_SOFT, COLOR_CTECS_BLUE, 7.2f)
        canvas.drawLine(MARGIN_L, y + 6f, MARGIN_R, y + 6f, Paint().apply { color = COLOR_CTECS_BLUE; strokeWidth = 1.1f })
    }

    private fun drawLightCard(
        canvas: Canvas,
        rect: RectF,
        bgColor: Int,
        borderColor: Int,
        radius: Float = 6f,
        strokeWidth: Float = 0.8f
    ) {
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            color = borderColor
        })
    }

    private fun drawPillRight(
        canvas: Canvas,
        text: String,
        rightX: Float,
        centerY: Float,
        bgColor: Int,
        textColor: Int,
        fontSize: Float
    ): Float {
        val p = paint(fontSize, textColor, TF_BOLD, Paint.Align.CENTER)
        val w = p.measureText(text) + 14f
        val h = fontSize + 7f
        val r = RectF(rightX - w, centerY - h / 2f, rightX, centerY + h / 2f)
        canvas.drawRoundRect(r, h / 2f, h / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        canvas.drawText(text, r.centerX(), r.centerY() + fontSize * 0.34f, p)
        return w
    }

    // -------------------------------------------------------------------------
    // PAGE 7+: SECTION 9 — SITE PHOTOGRAPHIC DOCUMENTATION
    // -------------------------------------------------------------------------
    private fun drawPhotoDocumentationPage(
        canvas: Canvas,
        model: WeatherReportDataModel,
        context: Context?,
        preparedById: Map<String, PreparedSitePhoto>,
        rows: List<PdfPhotoRow>,
        isContinuation: Boolean,
        totalPhotoCount: Int,
        timeZone: TimeZone
    ): Int {
        val headerTitle = if (isContinuation) {
            "SITE PHOTOGRAPHIC DOCUMENTATION (CONT.)"
        } else {
            "SITE PHOTOGRAPHIC DOCUMENTATION"
        }
        val tag = "$totalPhotoCount PHOTO${if (totalPhotoCount == 1) "" else "S"}"
        drawSectionHeading(canvas, "SECTION 9", headerTitle, tag, CONTENT_TOP)
        val startY = CONTENT_TOP + 18f

        val rowHeight = 342f
        val rowGap = 14f
        val colGap = 13f
        val halfW = (CONTENT_W - colGap) / 2f

        var embeddedCount = 0
        rows.forEachIndexed { rowIdx, row ->
            val top = startY + rowIdx * (rowHeight + rowGap)
            val bottom = min(top + rowHeight, CONTENT_BOTTOM)
            when (row) {
                is PdfPhotoRow.SingleWide -> {
                    val cardRect = RectF(MARGIN_L, top, MARGIN_R, bottom)
                    if (drawPdfSitePhotoCard(
                            canvas = canvas,
                            item = row.item,
                            prepared = preparedById[row.item.photo.id],
                            cardRect = cardRect,
                            context = context,
                            is24HourFormat = model.snapshot.is24HourFormat,
                            timeZone = timeZone,
                            isWideCard = true
                        )
                    ) {
                        embeddedCount++
                    }
                }
                is PdfPhotoRow.PairRow -> {
                    val leftRect = RectF(MARGIN_L, top, MARGIN_L + halfW, bottom)
                    val rightRect = RectF(MARGIN_L + halfW + colGap, top, MARGIN_R, bottom)
                    if (drawPdfSitePhotoCard(
                            canvas = canvas,
                            item = row.left,
                            prepared = preparedById[row.left.photo.id],
                            cardRect = leftRect,
                            context = context,
                            is24HourFormat = model.snapshot.is24HourFormat,
                            timeZone = timeZone,
                            isWideCard = false
                        )
                    ) {
                        embeddedCount++
                    }
                    if (drawPdfSitePhotoCard(
                            canvas = canvas,
                            item = row.right,
                            prepared = preparedById[row.right.photo.id],
                            cardRect = rightRect,
                            context = context,
                            is24HourFormat = model.snapshot.is24HourFormat,
                            timeZone = timeZone,
                            isWideCard = false
                        )
                    ) {
                        embeddedCount++
                    }
                }
            }
        }
        return embeddedCount
    }

    private fun drawPdfSitePhotoCard(
        canvas: Canvas,
        item: IndexedSitePhoto,
        prepared: PreparedSitePhoto?,
        cardRect: RectF,
        context: Context?,
        is24HourFormat: Boolean,
        timeZone: TimeZone,
        isWideCard: Boolean
    ): Boolean {
        drawLightCard(canvas, cardRect, Color.WHITE, COLOR_BORDER, radius = 6f, strokeWidth = 0.8f)

        // Top Plate Header Strip
        val headerH = 22f
        val headerRect = RectF(cardRect.left + 0.5f, cardRect.top + 0.5f, cardRect.right - 0.5f, cardRect.top + headerH)
        canvas.drawRoundRect(headerRect, 5.5f, 5.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE_SOFT })
        canvas.drawRect(headerRect.left, headerRect.bottom - 5f, headerRect.right, headerRect.bottom, Paint().apply { color = COLOR_CTECS_BLUE_SOFT })
        canvas.drawLine(cardRect.left, headerRect.bottom, cardRect.right, headerRect.bottom, Paint().apply { color = COLOR_BORDER_LIGHT; strokeWidth = 0.7f })

        // Photo Number Pill
        val numLabel = "PHOTO ${String.format(Locale.US, "%02d", item.numberOneBased)}"
        val badgeRect = RectF(cardRect.left + 8f, cardRect.top + 4f, cardRect.left + 58f, cardRect.top + 18f)
        canvas.drawRoundRect(badgeRect, 3.5f, 3.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CTECS_BLUE })
        canvas.drawText(numLabel, badgeRect.centerX(), badgeRect.centerY() + 2.8f, paint(7.2f, Color.WHITE, TF_BOLD, Paint.Align.CENTER))

        val sourceLabel = if (item.photo.source == WeatherSitePhotoSource.CAMERA) "Site Capture" else "Gallery Image"
        canvas.drawText(sourceLabel, badgeRect.right + 7f, cardRect.top + 14f, paint(7.3f, COLOR_INK_MUTED, TF_MEDIUM))

        // Capture Date/Time (strictly only when available)
        val tsText = WeatherSitePhotoProcessor.formatPhotoTimestamp(item.photo.capturedAtMs, is24HourFormat, timeZone)
        if (!tsText.isNullOrBlank()) {
            drawEllipsizedRight(
                canvas,
                tsText,
                cardRect.right - 8f,
                cardRect.top + 14f,
                cardRect.width() - 125f,
                paint(7.4f, COLOR_INK_SECONDARY, TF_MEDIUM, Paint.Align.RIGHT)
            )
        }

        // Photo Container Frame (high-res aspect-ratio-preserved print rendering)
        val metaBlockH = 82f
        val imgContainer = RectF(
            cardRect.left + 8f,
            headerRect.bottom + 7f,
            cardRect.right - 8f,
            cardRect.bottom - metaBlockH
        )
        canvas.drawRoundRect(imgContainer, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_SURFACE_ALT })

        val maxEdge = if (isWideCard) 1500 else 1180
        val decodedBitmap = when {
            prepared != null -> WeatherSitePhotoProcessor.decodePreparedPhoto(prepared, maxLongEdgePx = maxEdge)
            context != null -> WeatherSitePhotoProcessor.decodeOrientedBitmap(context, item.photo, maxLongEdgePx = maxEdge)
            else -> null
        }

        var embeddedSuccessfully = false
        if (decodedBitmap != null && !decodedBitmap.isRecycled && decodedBitmap.width > 0 && decodedBitmap.height > 0) {
            try {
                val dstRect = WeatherSitePhotoProcessor.computeAspectFitRect(
                    srcWidth = decodedBitmap.width,
                    srcHeight = decodedBitmap.height,
                    container = imgContainer
                )
                val save = canvas.save()
                val clip = Path().apply { addRoundRect(imgContainer, 4f, 4f, Path.Direction.CW) }
                canvas.clipPath(clip)
                val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                canvas.drawBitmap(
                    decodedBitmap,
                    Rect(0, 0, decodedBitmap.width, decodedBitmap.height),
                    dstRect,
                    bmpPaint
                )
                canvas.restoreToCount(save)
                embeddedSuccessfully = true
            } finally {
                runCatching { decodedBitmap.recycle() }
            }
        } else {
            canvas.drawText(
                "Photograph unavailable",
                imgContainer.centerX(),
                imgContainer.centerY() + 3f,
                paint(8.5f, COLOR_INK_MUTED, TF_MEDIUM, Paint.Align.CENTER)
            )
        }

        canvas.drawRoundRect(imgContainer, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.65f
            color = COLOR_BORDER
        })

        // Structured Metadata & Caption Footer Block
        val textX = cardRect.left + 10f
        val maxTextW = cardRect.width() - 20f
        var curY = imgContainer.bottom + 14f

        val caption = item.photo.caption.trim().ifBlank { "Site & surface condition photograph" }
        val linesUsed = drawWrappedText(
            canvas = canvas,
            text = caption,
            x = textX,
            startY = curY,
            maxWidth = maxTextW,
            lineHeight = 10.8f,
            maxLines = 2,
            paint = paint(8.8f, COLOR_INK_PRIMARY, TF_BOLD)
        )
        curY += linesUsed * 11f + 3f

        // Project / Location / Chainage & LHS-RHS line (strictly available fields only)
        val siteLineParts = buildList {
            if (!item.photo.projectName.isNullOrBlank()) add(item.photo.projectName)
            if (!item.photo.chainageText.isNullOrBlank()) {
                val side = if (!item.photo.sideText.isNullOrBlank()) " (${item.photo.sideText})" else ""
                add("CH ${item.photo.chainageText}$side")
            }
            if (!item.photo.locationName.isNullOrBlank()) add(item.photo.locationName)
        }
        if (siteLineParts.isNotEmpty() && curY <= cardRect.bottom - 18f) {
            drawEllipsized(
                canvas,
                siteLineParts.joinToString("  •  "),
                textX,
                curY,
                maxTextW,
                paint(7.6f, COLOR_INK_SECONDARY, TF_MEDIUM)
            )
            curY += 11f
        }

        // GPS & Timestamp confirmation line
        val gpsParts = buildList {
            if (!item.photo.gpsLocationText.isNullOrBlank()) add("GPS: ${item.photo.gpsLocationText}")
            if (!tsText.isNullOrBlank()) add("Captured: $tsText")
        }
        val gpsLine = if (gpsParts.isNotEmpty()) gpsParts.joinToString("   |   ") else "EXIF Date/GPS: N/A"
        if (curY <= cardRect.bottom - 6f) {
            drawEllipsized(
                canvas,
                gpsLine,
                textX,
                curY,
                maxTextW,
                paint(7.2f, COLOR_INK_MUTED, TF_REGULAR)
            )
        }
        return embeddedSuccessfully
    }

    private fun statusColors(status: String): Pair<Int, Int> = when (status) {
        "LIVE" -> COLOR_GREEN_BG to COLOR_GREEN
        "CACHED", "STALE" -> COLOR_AMBER_BG to COLOR_AMBER
        else -> COLOR_SLATE_BG to COLOR_SLATE
    }

    private fun advisoryColors(status: ReportAdvisoryStatus): Pair<Int, Int> = when (status) {
        ReportAdvisoryStatus.SUITABLE -> COLOR_GREEN_BG to COLOR_GREEN
        ReportAdvisoryStatus.CAUTION -> COLOR_AMBER_BG to COLOR_AMBER
        ReportAdvisoryStatus.NOT_RECOMMENDED -> COLOR_RED_BG to COLOR_RED
        ReportAdvisoryStatus.UNAVAILABLE -> COLOR_SLATE_BG to COLOR_SLATE
    }

    private fun paint(
        sizePt: Float,
        color: Int,
        tf: Typeface,
        align: Paint.Align = Paint.Align.LEFT
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = sizePt
        this.color = color
        typeface = tf
        textAlign = align
        isLinearText = true
    }

    private fun ellipsize(text: String, maxWidth: Float, p: Paint): String {
        if (maxWidth <= 6f) return ""
        if (p.measureText(text) <= maxWidth) return text
        val ell = "…"
        val target = (maxWidth - p.measureText(ell)).coerceAtLeast(0f)
        val count = p.breakText(text, true, target, null)
        return if (count <= 0) ell else text.substring(0, count).trimEnd() + ell
    }

    private fun drawEllipsized(canvas: Canvas, text: String, x: Float, y: Float, maxW: Float, p: Paint) {
        canvas.drawText(ellipsize(text, maxW, p), x, y, p)
    }

    private fun drawEllipsizedRight(canvas: Canvas, text: String, rightX: Float, y: Float, maxW: Float, p: Paint) {
        canvas.drawText(ellipsize(text, maxW, p), rightX, y, p)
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
    ): Int {
        if (text.isBlank() || maxLines <= 0 || maxWidth <= 10f) return 0
        val words = text.trim().split(Regex("\\s+"))
        val lines = ArrayList<String>(maxLines)
        var current = StringBuilder()
        var idx = 0
        while (idx < words.size && lines.size < maxLines) {
            val w = words[idx]
            val candidate = if (current.isEmpty()) w else "$current $w"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
                idx++
            } else {
                if (current.isEmpty()) {
                    lines.add(ellipsize(w, maxWidth, paint))
                    idx++
                } else if (lines.size == maxLines - 1) {
                    val rem = (listOf(current.toString()) + words.subList(idx, words.size)).joinToString(" ")
                    lines.add(ellipsize(rem, maxWidth, paint))
                    current = StringBuilder()
                    break
                } else {
                    lines.add(current.toString())
                    current = StringBuilder()
                }
            }
        }
        if (current.isNotEmpty() && lines.size < maxLines) {
            lines.add(ellipsize(current.toString(), maxWidth, paint))
        }
        lines.forEachIndexed { lineIdx, line ->
            canvas.drawText(line, x, startY + lineIdx * lineHeight, paint)
        }
        return lines.size
    }
}
