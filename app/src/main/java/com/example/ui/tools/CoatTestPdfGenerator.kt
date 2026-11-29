package com.example.ui.tools

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.model.ProjectProfile
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates a simple offline A4 engineering register PDF for Tack Coat & Prime Coat field tests.
 */
object CoatTestPdfGenerator {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 36f
    private const val CONTENT_WIDTH = PAGE_WIDTH - 2 * MARGIN

    fun generatePdf(
        context: Context,
        record: CoatTestRecord,
        evaluation: CoatTestEvaluation,
        projectProfile: ProjectProfile? = null
    ): Result<File> = runCatching {
        val pdfDocument = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
        val page = pdfDocument.startPage(pageInfo)
        val canvas = page.canvas

        drawReportPage(canvas, record, evaluation, projectProfile)
        pdfDocument.finishPage(page)

        context.cacheDir.mkdirs()
        val outFile = File(context.cacheDir, buildPdfFileName(record))

        try {
            FileOutputStream(outFile).use { fos ->
                pdfDocument.writeTo(fos)
            }
        } finally {
            pdfDocument.close()
        }
        outFile
    }

    internal fun buildPdfFileName(record: CoatTestRecord): String {
        val prefix = if (record.testType == CoatTestType.TACK_COAT) "TackCoat_Test" else "PrimeCoat_Test"
        val safeChainage = record.chainage.trim()
            .replace(Regex("[^A-Za-z0-9_+.-]"), "_")
            .ifBlank { "NoCh" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "${prefix}_${safeChainage}_${stamp}.pdf"
    }

    fun sharePdf(context: Context, pdfFile: File, testType: CoatTestType): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "${testType.title} Report")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${testType.title} PDF").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    internal fun drawReportPage(
        canvas: Canvas,
        record: CoatTestRecord,
        evaluation: CoatTestEvaluation,
        projectProfile: ProjectProfile?
    ) {
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            style = Paint.Style.STROKE
            strokeWidth = 0.7f
        }
        val headerBgPaint = Paint().apply {
            color = Color.parseColor("#F1F5F9")
            style = Paint.Style.FILL
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 9.5f
            textAlign = Paint.Align.CENTER
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 9.5f
        }
        val tableHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val tableCellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 9f
            textAlign = Paint.Align.CENTER
        }
        val boldCellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        // Outer register page border
        canvas.drawRect(MARGIN, MARGIN, PAGE_WIDTH - MARGIN, PAGE_HEIGHT - MARGIN, borderPaint)

        var y = MARGIN

        // Header Banner
        val headerHeight = 56f
        canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + headerHeight, headerBgPaint)
        canvas.drawLine(MARGIN, y + headerHeight, PAGE_WIDTH - MARGIN, y + headerHeight, borderPaint)

        val registerTitle = if (record.testType == CoatTestType.TACK_COAT) {
            "TACK COAT RATE OF SPREAD FIELD TEST REGISTER"
        } else {
            "PRIME COAT APPLICATION RATE FIELD TEST REGISTER"
        }
        canvas.drawText(registerTitle, PAGE_WIDTH / 2f, y + 22f, titlePaint)

        val projectLine = buildProjectHeader(projectProfile)
        canvas.drawText(
            if (projectLine.isNotEmpty()) "$projectLine  |  ${record.testType.morthClauseReference}"
            else "Field Quality Control Register  |  ${record.testType.morthClauseReference}",
            PAGE_WIDTH / 2f,
            y + 40f,
            subtitlePaint
        )
        y += headerHeight

        // Test Details 2-Column Metadata Grid
        val specOption = CoatTestSpecifications.findSpec(record.testType, record.specId)
        val metaRows = listOf(
            Pair("Chainage" to record.chainage.ifBlank { "—" }, "Date" to record.dateString.ifBlank { "—" }),
            Pair("Side / Lane" to "${record.side.ifBlank { "—" }} / ${record.lane.ifBlank { "—" }}", "Temperature" to if (record.temperatureC.isBlank()) "—" else "${record.temperatureC} °C"),
            Pair(record.testType.materialLabel to record.effectiveMaterialType, "Surface / Base" to specOption.shortLabel),
            Pair("Applicable Spec" to evaluation.applicableSpecRangeText, "Valid Trays" to "${evaluation.validTrayCount} / ${record.trays.size}")
        )

        val halfW = CONTENT_WIDTH / 2f
        val metaRowH = 24f
        metaRows.forEach { (left, right) ->
            canvas.drawLine(MARGIN, y + metaRowH, PAGE_WIDTH - MARGIN, y + metaRowH, gridPaint)
            canvas.drawLine(MARGIN + halfW, y, MARGIN + halfW, y + metaRowH, gridPaint)

            canvas.drawText("${left.first}:", MARGIN + 8f, y + 15f, labelPaint)
            canvas.drawText(truncateText(left.second, valuePaint, halfW - 96f), MARGIN + 92f, y + 15f, valuePaint)

            canvas.drawText("${right.first}:", MARGIN + halfW + 8f, y + 15f, labelPaint)
            canvas.drawText(truncateText(right.second, valuePaint, halfW - 88f), MARGIN + halfW + 84f, y + 15f, valuePaint)
            y += metaRowH
        }

        // Section gap
        y += 14f
        canvas.drawText("TRAY OBSERVATIONS & AUTOMATIC CALCULATIONS", MARGIN + 8f, y, labelPaint)
        y += 8f

        // Tray Table
        val colWidths = floatArrayOf(58f, 82f, 96f, 96f, 95f, CONTENT_WIDTH - (58f + 82f + 96f + 96f + 95f))
        val headers = listOf(
            "Tray No.",
            "Tray Area\n(m²)",
            if (record.testType == CoatTestType.TACK_COAT) "Wt. Before\nSpray (kg)" else "Wt. Before\nApp. (kg)",
            if (record.testType == CoatTestType.TACK_COAT) "Wt. After\nSpray (kg)" else "Wt. After\nApp. (kg)",
            "Material Wt.\n(kg)",
            if (record.testType == CoatTestType.TACK_COAT) "Spray Rate\n(kg/m²)" else "App. Rate\n(kg/m²)"
        )

        val tableHeaderH = 32f
        canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + tableHeaderH, headerBgPaint)
        canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + tableHeaderH, borderPaint)

        var colX = MARGIN
        headers.forEachIndexed { idx, hText ->
            if (idx > 0) canvas.drawLine(colX, y, colX, y + tableHeaderH, gridPaint)
            val lines = hText.split("\n")
            if (lines.size == 1) {
                canvas.drawText(lines[0], colX + colWidths[idx] / 2f, y + 19f, tableHeaderPaint)
            } else {
                canvas.drawText(lines[0], colX + colWidths[idx] / 2f, y + 13f, tableHeaderPaint)
                canvas.drawText(lines[1], colX + colWidths[idx] / 2f, y + 25f, tableHeaderPaint)
            }
            colX += colWidths[idx]
        }
        y += tableHeaderH

        // Fit trays cleanly within page height
        val maxRows = 16
        val displayTrays = evaluation.trayResults.take(maxRows)
        val rowH = if (displayTrays.size > 10) 20f else 24f

        displayTrays.forEach { tr ->
            canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + rowH, gridPaint)
            val areaText = tr.trayAreaSqm?.let { CoatTestEvaluator.formatWeight3(it) }
                ?: tr.tray.trayAreaSqmText.ifBlank { "—" }
            val beforeText = tr.weightBeforeKg?.let { CoatTestEvaluator.formatWeight3(it) }
                ?: tr.tray.weightBeforeKgText.ifBlank { "—" }
            val afterText = tr.weightAfterKg?.let { CoatTestEvaluator.formatWeight3(it) }
                ?: tr.tray.weightAfterKgText.ifBlank { "—" }
            val matWtText = tr.materialWeightKg?.let { CoatTestEvaluator.formatWeight3(it) } ?: "—"
            val rateText = tr.rateKgPerSqm?.let { CoatTestEvaluator.formatRate3(it) }
                ?: if (tr.validationError != null) "INVALID" else "—"

            val cells = listOf(tr.tray.trayNumber, areaText, beforeText, afterText, matWtText, rateText)
            var cx = MARGIN
            cells.forEachIndexed { idx, text ->
                if (idx > 0) canvas.drawLine(cx, y, cx, y + rowH, gridPaint)
                val paint = if (idx == 5 && tr.validationError != null) {
                    Paint(tableCellPaint).apply {
                        color = Color.parseColor("#B91C1C")
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                } else {
                    tableCellPaint
                }
                canvas.drawText(text, cx + colWidths[idx] / 2f, y + rowH * 0.65f, paint)
                cx += colWidths[idx]
            }
            y += rowH
        }

        // Average Row
        val avgRowH = 26f
        canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + avgRowH, headerBgPaint)
        canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + avgRowH, borderPaint)
        val rateColStart = MARGIN + colWidths.take(5).sum()
        canvas.drawLine(rateColStart, y, rateColStart, y + avgRowH, borderPaint)
        boldCellPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(
            "${record.testType.averageRateLabel} (kg/m²): ",
            rateColStart - 8f,
            y + 17f,
            boldCellPaint
        )
        boldCellPaint.textAlign = Paint.Align.CENTER
        val avgDisplay = evaluation.averageRateKgPerSqm?.let { CoatTestEvaluator.formatRate3(it) } ?: "—"
        canvas.drawText(avgDisplay, rateColStart + colWidths[5] / 2f, y + 17f, boldCellPaint)
        y += avgRowH + 18f

        // Automatic Result Box (Strictly: Average Rate, Spec Range, Status, Remarks)
        val resultBoxTop = y
        val combinedRemarks = buildString {
            append(evaluation.autoRemark)
            if (record.userRemarks.isNotBlank()) {
                append(" | Site Note: ")
                append(record.userRemarks.trim())
            }
        }
        val wrappedRemarks = wrapLines(combinedRemarks, valuePaint, CONTENT_WIDTH - 108f)
        val resultBoxHeight = 82f + (wrappedRemarks.size.coerceAtLeast(1) - 1) * 14f

        canvas.drawRect(MARGIN, resultBoxTop, PAGE_WIDTH - MARGIN, resultBoxTop + resultBoxHeight, borderPaint)
        canvas.drawRect(MARGIN, resultBoxTop, PAGE_WIDTH - MARGIN, resultBoxTop + 22f, headerBgPaint)
        canvas.drawLine(MARGIN, resultBoxTop + 22f, PAGE_WIDTH - MARGIN, resultBoxTop + 22f, borderPaint)
        canvas.drawText("TEST RESULT SUMMARY", MARGIN + 8f, resultBoxTop + 14.5f, labelPaint)

        // Status badge on right side of summary header
        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            color = when (evaluation.status) {
                CoatTestStatus.PASS -> Color.parseColor("#15803D")
                CoatTestStatus.FAIL -> Color.parseColor("#B91C1C")
                CoatTestStatus.REVIEW -> Color.parseColor("#B45309")
            }
        }
        canvas.drawText("STATUS: ${evaluation.status.label}", PAGE_WIDTH - MARGIN - 10f, resultBoxTop + 15f, statusPaint)

        var ry = resultBoxTop + 38f
        canvas.drawText("${record.testType.averageRateLabel}:", MARGIN + 10f, ry, labelPaint)
        canvas.drawText(
            evaluation.averageRateKgPerSqm?.let { "${CoatTestEvaluator.formatRate3(it)} kg/m²" } ?: "Not available",
            MARGIN + 150f,
            ry,
            valuePaint
        )
        ry += 16f

        canvas.drawText("Applicable Specification:", MARGIN + 10f, ry, labelPaint)
        canvas.drawText(evaluation.applicableSpecRangeText, MARGIN + 150f, ry, valuePaint)
        ry += 16f

        canvas.drawText("Remarks:", MARGIN + 10f, ry, labelPaint)
        wrappedRemarks.forEachIndexed { i, line ->
            canvas.drawText(line, MARGIN + 96f, ry + i * 14f, valuePaint)
        }

        // Formula footnote
        val formulaY = PAGE_HEIGHT - MARGIN - 96f
        val formulaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 8f
        }
        canvas.drawText(
            "Formulas: Material Weight = Weight After - Weight Before  |  Rate = Material Weight / Tray Area  |  Average = Mean of valid tray rates",
            MARGIN + 8f,
            formulaY,
            formulaPaint
        )

        // Signature Block at bottom
        val sigTop = PAGE_HEIGHT - MARGIN - 78f
        val sigH = 60f
        canvas.drawLine(MARGIN, sigTop, PAGE_WIDTH - MARGIN, sigTop, borderPaint)
        val col3 = CONTENT_WIDTH / 3f
        canvas.drawLine(MARGIN + col3, sigTop, MARGIN + col3, sigTop + sigH, gridPaint)
        canvas.drawLine(MARGIN + col3 * 2f, sigTop, MARGIN + col3 * 2f, sigTop + sigH, gridPaint)
        canvas.drawLine(MARGIN, sigTop + sigH, PAGE_WIDTH - MARGIN, sigTop + sigH, borderPaint)

        val sigLabelPaint = Paint(labelPaint).apply { textAlign = Paint.Align.CENTER }
        canvas.drawText("Tested By (Lab / QC)", MARGIN + col3 * 0.5f, sigTop + 48f, sigLabelPaint)
        canvas.drawText("Checked By (Site Engineer)", MARGIN + col3 * 1.5f, sigTop + 48f, sigLabelPaint)
        canvas.drawText("Approved By (RE / AE)", MARGIN + col3 * 2.5f, sigTop + 48f, sigLabelPaint)

        val footerStamp = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.US).format(Date())
        canvas.drawText(
            "Generated offline via CTECS  |  $footerStamp",
            MARGIN + 8f,
            PAGE_HEIGHT - MARGIN - 6f,
            formulaPaint
        )
    }

    private fun buildProjectHeader(profile: ProjectProfile?): String {
        if (profile == null) return ""
        return listOf(profile.highwayId.trim(), profile.packageSection.trim())
            .filter { it.isNotEmpty() && !it.equals("None", ignoreCase = true) }
            .joinToString(" - ")
    }

    private fun truncateText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "...") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "..."
    }

    private fun wrapLines(text: String, paint: Paint, maxWidth: Float): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("—")
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) lines.add(current.toString())
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }
}
