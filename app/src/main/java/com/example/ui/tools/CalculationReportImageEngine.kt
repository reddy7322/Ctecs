package com.example.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.example.R
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max

/**
 * Generates high-resolution, dynamically sized portrait engineering calculation report images
 * for WhatsApp and Android sharing using the live calculator state and active project info.
 */
object CalculationReportImageGenerator {

    private const val WIDTH_PX = 1080
    private const val OUTER_PAD = 44f
    private const val CARD_PAD = 28f
    private const val CARD_RADIUS = 24f
    private const val SECTION_GAP = 22f

    // Dark / Glass CTECS Engineering Report palette
    private val BG_TOP = Color.parseColor("#070D19")
    private val BG_BOTTOM = Color.parseColor("#0F1A2E")
    private val CARD_BG = Color.parseColor("#131F35")
    private val CARD_ELEVATED = Color.parseColor("#182742")
    private val CARD_BORDER = Color.parseColor("#283C5E")
    private val GRID_LINE = Color.parseColor("#14233C")

    private val TEXT_PRIMARY = Color.parseColor("#F8FAFC")
    private val TEXT_SECONDARY = Color.parseColor("#94A3B8")
    private val TEXT_MUTED = Color.parseColor("#64748B")

    private val ACCENT_BLUE = Color.parseColor("#38BDF8")
    private val ACCENT_BLUE_BG = Color.parseColor("#142B47")
    private val ACCENT_BLUE_BORDER = Color.parseColor("#2A5E8C")

    private val ACCENT_GREEN = Color.parseColor("#4ADE80")
    private val ACCENT_GREEN_BG = Color.parseColor("#0F2D25")
    private val ACCENT_GREEN_BORDER = Color.parseColor("#1E6F4B")

    fun render(context: Context, data: CalculationReportData): Bitmap {
        val logoBitmap = loadLogoBitmap(context)
        val contentWidth = WIDTH_PX - OUTER_PAD * 2f

        // Two-pass layout: measure exact total height so nothing ever clips or overlaps
        val measuredHeight = drawReport(
            canvas = null,
            data = data,
            logo = logoBitmap,
            contentWidth = contentWidth
        )
        val totalHeight = max(measuredHeight, 640)

        val output = Bitmap.createBitmap(WIDTH_PX, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        drawBackground(canvas, WIDTH_PX.toFloat(), totalHeight.toFloat())
        drawReport(
            canvas = canvas,
            data = data,
            logo = logoBitmap,
            contentWidth = contentWidth
        )
        logoBitmap?.recycle()
        return output
    }

    private fun loadLogoBitmap(context: Context): Bitmap? {
        return try {
            BitmapFactory.decodeResource(context.resources, R.drawable.ctecs_logo_dark)
                ?: BitmapFactory.decodeResource(context.resources, R.drawable.app_logo)
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawBackground(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h, BG_TOP, BG_BOTTOM, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Subtle engineering blueprint grid
        val gridPaint = Paint().apply {
            color = GRID_LINE
            strokeWidth = 1f
            alpha = 95
        }
        val step = 64f
        var x = step
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += step
        }
        var y = step
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += step
        }

        // Top subtle glow strip
        val accentStrip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(ACCENT_BLUE, Color.parseColor("#2563EB"), ACCENT_GREEN),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, 10f, accentStrip)
    }

    private fun makeTextPaint(
        color: Int,
        sizePx: Float,
        bold: Boolean = false
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = sizePx
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun buildLayout(text: String, paint: TextPaint, widthPx: Float): StaticLayout {
        val safeWidth = max(16, widthPx.toInt())
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, safeWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.12f)
            .setIncludePad(false)
            .build()
    }

    private fun drawStaticText(canvas: Canvas?, layout: StaticLayout, x: Float, y: Float) {
        if (canvas == null) return
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawGlassCard(
        canvas: Canvas?,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        fillColor: Int = CARD_BG,
        borderColor: Int = CARD_BORDER,
        radius: Float = CARD_RADIUS
    ) {
        if (canvas == null) return
        val rect = RectF(left, top, right, bottom)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = borderColor
            strokeWidth = 2f
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    private fun drawReport(
        canvas: Canvas?,
        data: CalculationReportData,
        logo: Bitmap?,
        contentWidth: Float
    ): Int {
        var cursorY = OUTER_PAD + 8f
        val left = OUTER_PAD
        val right = WIDTH_PX - OUTER_PAD

        // 1. HEADER CARD
        cursorY = drawHeaderSection(canvas, data, logo, left, right, cursorY, contentWidth)
        cursorY += SECTION_GAP

        // 2. PROJECT INFORMATION (only if valid non-NONE fields exist)
        val projectFields = data.validProjectFields()
        if (projectFields.isNotEmpty()) {
            cursorY = drawFieldGridCard(
                canvas = canvas,
                sectionTitle = "PROJECT INFORMATION",
                titleColor = ACCENT_BLUE,
                fields = projectFields,
                valueColor = TEXT_PRIMARY,
                left = left,
                right = right,
                top = cursorY,
                contentWidth = contentWidth
            )
            cursorY += SECTION_GAP
        }

        // 3. CHAINAGE INFORMATION (only if supplied / valid)
        val chainageFields = data.validChainageFields()
        if (chainageFields.isNotEmpty()) {
            cursorY = drawChainageHighlightCard(
                canvas = canvas,
                fields = chainageFields,
                left = left,
                right = right,
                top = cursorY,
                contentWidth = contentWidth
            )
            cursorY += SECTION_GAP
        }

        // 4. CALCULATION INPUTS (blue highlights)
        val inputFields = data.validInputFields()
        if (inputFields.isNotEmpty()) {
            cursorY = drawFieldGridCard(
                canvas = canvas,
                sectionTitle = "CALCULATION INPUTS",
                titleColor = ACCENT_BLUE,
                fields = inputFields,
                valueColor = ACCENT_BLUE,
                left = left,
                right = right,
                top = cursorY,
                contentWidth = contentWidth
            )
            cursorY += SECTION_GAP
        }

        // 5. CALCULATED RESULTS (green hero highlight + detail rows)
        cursorY = drawResultsCard(
            canvas = canvas,
            data = data,
            left = left,
            right = right,
            top = cursorY,
            contentWidth = contentWidth
        )

        // 6. OPTIONAL NOTES / SPECIFICATION STATUS
        val cleanNotes = SmartActivityShareGenerator.cleanText(data.notes)
        if (cleanNotes != null) {
            cursorY += SECTION_GAP
            cursorY = drawNotesCard(canvas, cleanNotes, left, right, cursorY, contentWidth)
        }

        // 7. FOOTER
        cursorY += 28f
        if (canvas != null) {
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = CARD_BORDER
                strokeWidth = 2f
            }
            canvas.drawLine(left, cursorY, right, cursorY, linePaint)
        }
        cursorY += 18f
        val footerLeftPaint = makeTextPaint(TEXT_MUTED, 22f, bold = false)
        val footerBrandPaint = makeTextPaint(TEXT_SECONDARY, 23f, bold = true)
        val footerBrand = buildLayout("CTECS • Highway Engineering Suite", footerBrandPaint, contentWidth)
        drawStaticText(canvas, footerBrand, left, cursorY)
        cursorY += footerBrand.height + 6f
        val footerSub = buildLayout(
            "Engineering Calculation Report • Generated ${data.formattedDateTime()}",
            footerLeftPaint,
            contentWidth
        )
        drawStaticText(canvas, footerSub, left, cursorY)
        cursorY += footerSub.height + OUTER_PAD

        return ceil(cursorY).toInt()
    }

    private fun drawHeaderSection(
        canvas: Canvas?,
        data: CalculationReportData,
        logo: Bitmap?,
        left: Float,
        right: Float,
        top: Float,
        contentWidth: Float
    ): Float {
        val innerWidth = contentWidth - CARD_PAD * 2f
        val brandRowHeight = 58f
        val titlePaint = makeTextPaint(TEXT_PRIMARY, 40f, bold = true)
        val titleLayout = buildLayout(data.calculatorName, titlePaint, innerWidth)

        val clauseText = SmartActivityShareGenerator.cleanText(data.morthClause)
        val clausePaint = makeTextPaint(ACCENT_BLUE, 23f, bold = true)
        val clauseLayout = clauseText?.let { buildLayout(it, clausePaint, innerWidth - 28f) }

        val datePaint = makeTextPaint(TEXT_SECONDARY, 22f, bold = false)
        val dateLayout = buildLayout(data.formattedDateTime(), datePaint, innerWidth)

        val totalH = CARD_PAD + brandRowHeight + 16f + titleLayout.height +
            (if (clauseLayout != null) 14f + clauseLayout.height + 16f else 0f) +
            14f + dateLayout.height + CARD_PAD

        drawGlassCard(canvas, left, top, right, top + totalH, fillColor = CARD_ELEVATED, borderColor = ACCENT_BLUE_BORDER)

        var y = top + CARD_PAD
        val innerLeft = left + CARD_PAD

        // Brand row: Logo + CTECS wordmark + REPORT pill
        if (canvas != null) {
            var brandTextX = innerLeft
            if (logo != null && !logo.isRecycled) {
                val logoBox = 48f
                val aspect = logo.width.toFloat() / max(1, logo.height).toFloat()
                val drawW = if (aspect >= 1f) logoBox else logoBox * aspect
                val drawH = if (aspect >= 1f) logoBox / aspect else logoBox
                val dst = RectF(
                    innerLeft,
                    y + (brandRowHeight - drawH) / 2f,
                    innerLeft + drawW,
                    y + (brandRowHeight - drawH) / 2f + drawH
                )
                canvas.drawBitmap(logo, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                brandTextX = innerLeft + drawW + 14f
            } else {
                val badgeRect = RectF(innerLeft, y + 4f, innerLeft + 48f, y + 52f)
                canvas.drawRoundRect(
                    badgeRect, 12f, 12f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT_BLUE }
                )
                val letterPaint = makeTextPaint(BG_TOP, 30f, bold = true)
                val cLayout = buildLayout("C", letterPaint, 48f)
                drawStaticText(canvas, cLayout, innerLeft + 13f, y + 10f)
                brandTextX = innerLeft + 62f
            }

            val wordmarkPaint = makeTextPaint(TEXT_PRIMARY, 28f, bold = true)
            val wordmark = buildLayout("CTECS", wordmarkPaint, 240f)
            drawStaticText(canvas, wordmark, brandTextX, y + 4f)
            val subBrandPaint = makeTextPaint(TEXT_SECONDARY, 19f, bold = false)
            val subBrand = buildLayout("Highway Calculation Report", subBrandPaint, 380f)
            drawStaticText(canvas, subBrand, brandTextX, y + 34f)

            val pillText = "REPORT"
            val pillPaint = makeTextPaint(ACCENT_GREEN, 20f, bold = true)
            val pillW = pillPaint.measureText(pillText) + 30f
            val pillRect = RectF(right - CARD_PAD - pillW, y + 9f, right - CARD_PAD, y + 47f)
            canvas.drawRoundRect(
                pillRect, 19f, 19f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT_GREEN_BG }
            )
            canvas.drawRoundRect(
                pillRect, 19f, 19f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                    color = ACCENT_GREEN_BORDER
                }
            )
            val pLayout = buildLayout(pillText, pillPaint, pillW)
            drawStaticText(canvas, pLayout, pillRect.left + 15f, pillRect.top + 8f)
        }
        y += brandRowHeight + 16f

        // Calculator title
        drawStaticText(canvas, titleLayout, innerLeft, y)
        y += titleLayout.height

        // MoRTH / IRC Clause badge
        if (clauseLayout != null) {
            y += 14f
            val badgeH = clauseLayout.height + 16f
            val badgeW = (clausePaint.measureText(clauseText!!) + 28f).coerceAtMost(innerWidth)
            drawGlassCard(
                canvas,
                innerLeft,
                y,
                innerLeft + badgeW,
                y + badgeH,
                fillColor = ACCENT_BLUE_BG,
                borderColor = ACCENT_BLUE_BORDER,
                radius = 12f
            )
            drawStaticText(canvas, clauseLayout, innerLeft + 14f, y + 8f)
            y += badgeH
        }

        y += 14f
        drawStaticText(canvas, dateLayout, innerLeft, y)
        return top + totalH
    }

    private fun drawChainageHighlightCard(
        canvas: Canvas?,
        fields: List<ReportField>,
        left: Float,
        right: Float,
        top: Float,
        contentWidth: Float
    ): Float {
        val innerWidth = contentWidth - CARD_PAD * 2f
        val colGap = 18f
        val colCount = fields.size.coerceIn(1, 3)
        val colWidth = (innerWidth - colGap * (colCount - 1)) / colCount

        val sectionPaint = makeTextPaint(ACCENT_BLUE, 21f, bold = true)
        val sectionLayout = buildLayout("CHAINAGE DETAILS", sectionPaint, innerWidth)
        val labelPaint = makeTextPaint(TEXT_SECONDARY, 21f, bold = false)
        val valuePaint = makeTextPaint(TEXT_PRIMARY, 31f, bold = true)

        val measuredCols = fields.take(3).map { field ->
            val l = buildLayout(field.label, labelPaint, colWidth)
            val vPaint = if (field.label.startsWith("Stretch Length")) {
                makeTextPaint(ACCENT_GREEN, 31f, bold = true)
            } else {
                valuePaint
            }
            val v = buildLayout(field.value, vPaint, colWidth)
            Triple(l, v, l.height + 6f + v.height)
        }
        val rowH = measuredCols.maxOfOrNull { it.third } ?: 0f
        val totalH = CARD_PAD + sectionLayout.height + 16f + rowH + CARD_PAD

        drawGlassCard(canvas, left, top, right, top + totalH, fillColor = ACCENT_BLUE_BG, borderColor = ACCENT_BLUE_BORDER)
        val innerLeft = left + CARD_PAD
        var y = top + CARD_PAD
        drawStaticText(canvas, sectionLayout, innerLeft, y)
        y += sectionLayout.height + 16f

        measuredCols.forEachIndexed { index, (labelLayout, valueLayout, _) ->
            val colX = innerLeft + index * (colWidth + colGap)
            drawStaticText(canvas, labelLayout, colX, y)
            drawStaticText(canvas, valueLayout, colX, y + labelLayout.height + 6f)
        }
        return top + totalH
    }

    private fun drawFieldGridCard(
        canvas: Canvas?,
        sectionTitle: String,
        titleColor: Int,
        fields: List<ReportField>,
        valueColor: Int,
        left: Float,
        right: Float,
        top: Float,
        contentWidth: Float
    ): Float {
        val innerWidth = contentWidth - CARD_PAD * 2f
        val colGap = 24f
        val colWidth = (innerWidth - colGap) / 2f

        val sectionPaint = makeTextPaint(titleColor, 21f, bold = true)
        val sectionLayout = buildLayout(sectionTitle, sectionPaint, innerWidth)
        val labelPaint = makeTextPaint(TEXT_SECONDARY, 21f, bold = false)
        val valuePaint = makeTextPaint(valueColor, 27f, bold = true)

        val rows = fields.chunked(2)
        val measuredRows = rows.map { pair ->
            val cells = pair.map { field ->
                val l = buildLayout(field.label, labelPaint, colWidth)
                val v = buildLayout(field.value, valuePaint, colWidth)
                Triple(l, v, l.height + 5f + v.height)
            }
            cells to (cells.maxOfOrNull { it.third } ?: 0f)
        }
        val rowGap = 18f
        val rowsTotalH = measuredRows.sumOf { it.second.toDouble() }.toFloat() +
            (max(0, measuredRows.size - 1) * rowGap)
        val totalH = CARD_PAD + sectionLayout.height + 16f + rowsTotalH + CARD_PAD

        drawGlassCard(canvas, left, top, right, top + totalH)
        val innerLeft = left + CARD_PAD
        var y = top + CARD_PAD
        drawStaticText(canvas, sectionLayout, innerLeft, y)
        y += sectionLayout.height + 16f

        measuredRows.forEachIndexed { rowIdx, (cells, rowH) ->
            cells.forEachIndexed { colIdx, (l, v, _) ->
                val colX = innerLeft + colIdx * (colWidth + colGap)
                drawStaticText(canvas, l, colX, y)
                drawStaticText(canvas, v, colX, y + l.height + 5f)
            }
            y += rowH
            if (rowIdx < measuredRows.lastIndex) {
                if (canvas != null) {
                    val divPaint = Paint().apply {
                        color = CARD_BORDER
                        strokeWidth = 1f
                        alpha = 140
                    }
                    canvas.drawLine(innerLeft, y + rowGap / 2f, right - CARD_PAD, y + rowGap / 2f, divPaint)
                }
                y += rowGap
            }
        }
        return top + totalH
    }

    private fun drawResultsCard(
        canvas: Canvas?,
        data: CalculationReportData,
        left: Float,
        right: Float,
        top: Float,
        contentWidth: Float
    ): Float {
        val innerWidth = contentWidth - CARD_PAD * 2f
        val innerLeft = left + CARD_PAD
        val innerRight = right - CARD_PAD

        val sectionPaint = makeTextPaint(ACCENT_GREEN, 21f, bold = true)
        val sectionLayout = buildLayout("CALCULATED RESULTS", sectionPaint, innerWidth)

        val heroItems = buildList {
            val pLabel = SmartActivityShareGenerator.cleanText(data.primaryResultLabel)
            val pVal = SmartActivityShareGenerator.cleanText(data.primaryResultValue)
            if (pLabel != null && pVal != null) add(ReportField(pLabel, pVal))
            val sLabel = SmartActivityShareGenerator.cleanText(data.secondaryResultLabel)
            val sVal = SmartActivityShareGenerator.cleanText(data.secondaryResultValue)
            if (sLabel != null && sVal != null) add(ReportField(sLabel, sVal))
        }

        val heroColGap = 18f
        val heroCols = heroItems.size.coerceAtLeast(1)
        val heroColW = (innerWidth - heroColGap * (heroCols - 1)) / heroCols
        val heroLabelPaint = makeTextPaint(TEXT_SECONDARY, 21f, bold = false)
        val heroValuePaint = makeTextPaint(ACCENT_GREEN, 38f, bold = true)
        val heroLayouts = heroItems.map { item ->
            val l = buildLayout(item.label, heroLabelPaint, heroColW - 32f)
            val v = buildLayout(item.value, heroValuePaint, heroColW - 32f)
            Triple(l, v, 20f + l.height + 6f + v.height + 20f)
        }
        val heroH = heroLayouts.maxOfOrNull { it.third } ?: 0f

        val detailRows = data.validResultFields()
        val labelPaint = makeTextPaint(TEXT_SECONDARY, 24f, bold = false)
        val valuePaint = makeTextPaint(TEXT_PRIMARY, 26f, bold = true)
        val rowGap = 16f
        val measuredRows = detailRows.map { field ->
            val l = buildLayout(field.label, labelPaint, innerWidth * 0.52f)
            val vWidth = max(16, (innerWidth * 0.44f).toInt())
            val v = StaticLayout.Builder.obtain(field.value, 0, field.value.length, valuePaint, vWidth)
                .setAlignment(Layout.Alignment.ALIGN_OPPOSITE)
                .setLineSpacing(2f, 1.12f)
                .setIncludePad(false)
                .build()
            val h = max(l.height, v.height)
            Triple(l, v, h.toFloat())
        }
        val detailTotalH = measuredRows.sumOf { it.third.toDouble() }.toFloat() +
            max(0, measuredRows.size - 1) * rowGap

        val totalH = CARD_PAD + sectionLayout.height + 16f +
            (if (heroItems.isNotEmpty()) heroH + (if (measuredRows.isNotEmpty()) 20f else 0f) else 0f) +
            detailTotalH + CARD_PAD

        drawGlassCard(canvas, left, top, right, top + totalH, fillColor = CARD_BG, borderColor = ACCENT_GREEN_BORDER)

        var y = top + CARD_PAD
        drawStaticText(canvas, sectionLayout, innerLeft, y)
        y += sectionLayout.height + 16f

        if (heroItems.isNotEmpty()) {
            heroLayouts.forEachIndexed { idx, (l, v, _) ->
                val x = innerLeft + idx * (heroColW + heroColGap)
                drawGlassCard(
                    canvas = canvas,
                    left = x,
                    top = y,
                    right = x + heroColW,
                    bottom = y + heroH,
                    fillColor = ACCENT_GREEN_BG,
                    borderColor = ACCENT_GREEN_BORDER,
                    radius = 18f
                )
                drawStaticText(canvas, l, x + 16f, y + 20f)
                drawStaticText(canvas, v, x + 16f, y + 20f + l.height + 6f)
            }
            y += heroH
            if (measuredRows.isNotEmpty()) y += 20f
        }

        val valueColLeft = innerRight - innerWidth * 0.44f
        measuredRows.forEachIndexed { idx, (l, v, rowH) ->
            drawStaticText(canvas, l, innerLeft, y + (rowH - l.height) / 2f)
            drawStaticText(canvas, v, valueColLeft, y + (rowH - v.height) / 2f)
            y += rowH
            if (idx < measuredRows.lastIndex) {
                if (canvas != null) {
                    val divPaint = Paint().apply {
                        color = CARD_BORDER
                        strokeWidth = 1f
                        alpha = 160
                    }
                    canvas.drawLine(innerLeft, y + rowGap / 2f, innerRight, y + rowGap / 2f, divPaint)
                }
                y += rowGap
            }
        }
        return top + totalH
    }

    private fun drawNotesCard(
        canvas: Canvas?,
        notes: String,
        left: Float,
        right: Float,
        top: Float,
        contentWidth: Float
    ): Float {
        val innerWidth = contentWidth - CARD_PAD * 2f
        val titlePaint = makeTextPaint(TEXT_SECONDARY, 20f, bold = true)
        val bodyPaint = makeTextPaint(TEXT_PRIMARY, 23f, bold = false)
        val t = buildLayout("REMARKS / SPECIFICATION", titlePaint, innerWidth)
        val b = buildLayout(notes, bodyPaint, innerWidth)
        val totalH = CARD_PAD + t.height + 10f + b.height + CARD_PAD
        drawGlassCard(canvas, left, top, right, top + totalH)
        drawStaticText(canvas, t, left + CARD_PAD, top + CARD_PAD)
        drawStaticText(canvas, b, left + CARD_PAD, top + CARD_PAD + t.height + 10f)
        return top + totalH
    }
}

object CalculationReportShareHelper {

    fun saveToCache(context: Context, bitmap: Bitmap, filename: String): Result<File> {
        return runCatching {
            val dir = File(context.cacheDir, "shared_media").apply { mkdirs() }
            val outFile = File(dir, filename)
            FileOutputStream(outFile).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    "Unable to encode calculation report image."
                }
            }
            outFile
        }
    }

    fun getShareUri(context: Context, file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    /**
     * Saves PNG report image into Pictures/CTECS Reports using zero-permission MediaStore on API 29+.
     */
    fun saveToGallery(context: Context, bitmap: Bitmap, filename: String): Result<Uri> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CTECS Reports")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Unable to create gallery entry.")
                try {
                    resolver.openOutputStream(uri)?.use { stream ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                            "Failed to write PNG image."
                        }
                    } ?: error("Unable to open gallery output stream.")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            } else {
                val picturesDir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
                    "CTECS Reports"
                ).apply { mkdirs() }
                val outFile = File(picturesDir, filename)
                FileOutputStream(outFile).use { stream ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        "Failed to write PNG image."
                    }
                }
                getShareUri(context, outFile)
            }
        }
    }

    fun buildImageShareIntent(
        uri: Uri,
        caption: String,
        subject: String,
        targetPackage: String? = null
    ): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, caption)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
        }
    }

    fun shareImageViaNativeSheet(
        context: Context,
        uri: Uri,
        caption: String,
        subject: String
    ): ShareDispatchResult {
        return try {
            val baseIntent = buildImageShareIntent(uri, caption, subject)
            val chooser = Intent.createChooser(baseIntent, "Share Calculation Report").apply {
                clipData = ClipData.newRawUri(subject, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            ShareDispatchResult.OPENED_NATIVE_CHOOSER
        } catch (_: ActivityNotFoundException) {
            ShareDispatchResult.FAILED_NO_APP
        } catch (_: Exception) {
            ShareDispatchResult.FAILED_NO_APP
        }
    }

    fun shareImageViaWhatsAppOrFallback(
        context: Context,
        uri: Uri,
        caption: String,
        subject: String
    ): ShareDispatchResult {
        val pkg = SmartActivityShareHelper.findInstalledWhatsAppPackage(context)
        if (pkg != null) {
            try {
                val waIntent = buildImageShareIntent(uri, caption, subject, targetPackage = pkg).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(waIntent)
                return if (pkg == "com.whatsapp.w4b") {
                    ShareDispatchResult.OPENED_WHATSAPP_BUSINESS
                } else {
                    ShareDispatchResult.OPENED_WHATSAPP
                }
            } catch (_: Exception) {
                // Gracefully fall back to native Android Sharesheet
            }
        }
        return when (shareImageViaNativeSheet(context, uri, caption, subject)) {
            ShareDispatchResult.OPENED_NATIVE_CHOOSER -> ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK
            else -> ShareDispatchResult.FAILED_NO_APP
        }
    }
}
