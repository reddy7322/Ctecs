package com.example.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Offline on-device OCR Engine + Standards-Compliant Searchable PDF 1.4 Exporter.
 *
 * - [extractText]: Segments text lines, words, and character glyphs from a scanned page bitmap,
 *   classifying printed Latin characters & digits against dynamically rendered Android sans-serif
 *   reference templates so scanned documents can be indexed and searched immediately without
 *   external cloud calls.
 * - [exportSearchablePdf]: Produces a true multi-page PDF 1.4 file containing high-resolution
 *   embedded JPEG page images AND an invisible selectable/searchable PDF text layer (`3 Tr`)
 *   at the exact normalized OCR line coordinates.
 */
object DocumentOcrEngine {

    private const val GLYPH_W = 10
    private const val GLYPH_H = 14
    private const val OCR_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdefghijklmnopqrstuvwxyz-+/:.,#()"

    private data class GlyphTemplate(
        val ch: Char,
        val grid: FloatArray,
        val aspectRatio: Float
    )

    private val templates: List<GlyphTemplate> by lazy { buildTemplates() }

    data class OcrPageResult(
        val fullText: String,
        val blocks: List<OcrTextBlock>
    )

    fun extractText(bitmap: Bitmap): OcrPageResult {
        val srcW = bitmap.width
        val srcH = bitmap.height
        if (srcW < 24 || srcH < 24) return OcrPageResult("", emptyList())

        // Downscale oversized pages to a crisp OCR working width (~900px max) for speed
        val targetMax = 960
        val scale = if (max(srcW, srcH) > targetMax) targetMax.toFloat() / max(srcW, srcH).toFloat() else 1f
        val w = max(24, (srcW * scale).roundToInt())
        val h = max(24, (srcH * scale).roundToInt())
        val work = if (w == srcW && h == srcH) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)

        val pixels = IntArray(w * h)
        work.getPixels(pixels, 0, w, 0, 0, w, h)
        if (work !== bitmap) work.recycle()

        // Adaptive binarization (dark ink = true)
        val luma = IntArray(w * h)
        var sumLuma = 0L
        for (i in pixels.indices) {
            val p = pixels[i]
            val yVal = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
            luma[i] = yVal
            sumLuma += yVal
        }
        val globalMean = (sumLuma / max(1, pixels.size)).toInt()
        val inkThreshold = min(190, max(70, (globalMean * 0.78f).toInt()))
        val ink = BooleanArray(w * h) { luma[it] < inkThreshold }

        // 1. Horizontal projection -> detect text lines (ignoring outer 2% dark border & solid bars)
        val marginX = max(1, (w * 0.02f).toInt())
        val innerW = max(1, w - marginX * 2)
        val rowCounts = IntArray(h)
        for (y in 0 until h) {
            var count = 0
            val rowOff = y * w
            for (x in marginX until (w - marginX)) {
                if (ink[rowOff + x]) count++
            }
            rowCounts[y] = count
        }

        val minRowInk = max(2, innerW / 220)
        val maxRowInk = (innerW * 0.72f).toInt()
        val lineRanges = mutableListOf<IntRange>()
        var y = 0
        while (y < h) {
            if (rowCounts[y] in minRowInk..maxRowInk) {
                val startY = y
                while (y < h && rowCounts[y] in minRowInk..maxRowInk) y++
                val endY = y - 1
                val lineH = endY - startY + 1
                if (lineH in 6..(h / 3)) {
                    lineRanges.add(startY..endY)
                }
            } else {
                y++
            }
        }

        if (lineRanges.isEmpty()) return OcrPageResult("", emptyList())

        val blocks = mutableListOf<OcrTextBlock>()
        val fullLines = mutableListOf<String>()

        for (lineRange in lineRanges) {
            val topY = lineRange.first
            val botY = lineRange.last
            val lineH = botY - topY + 1

            // 2. Vertical projection within this line -> detect character boxes & word spaces
            val colCounts = IntArray(w)
            for (x in 0 until w) {
                var c = 0
                for (ly in topY..botY) {
                    if (ink[ly * w + x]) c++
                }
                colCounts[x] = c
            }

            val charCols = mutableListOf<IntRange>()
            var x = 0
            while (x < w) {
                if (colCounts[x] > 0) {
                    val sx = x
                    while (x < w && colCounts[x] > 0) x++
                    val ex = x - 1
                    val cw = ex - sx + 1
                    if (cw in 2..(lineH * 3)) {
                        charCols.add(sx..ex)
                    }
                } else {
                    x++
                }
            }

            if (charCols.isEmpty()) continue

            val spaceGapThreshold = max(3, (lineH * 0.34f).roundToInt())
            val lineBuilder = StringBuilder()
            var prevEnd = -1

            for (colRange in charCols) {
                if (prevEnd >= 0 && (colRange.first - prevEnd) > spaceGapThreshold) {
                    lineBuilder.append(' ')
                }
                prevEnd = colRange.last

                // Tighten glyph vertical bounds inside the line
                var gTop = botY
                var gBot = topY
                for (gy in topY..botY) {
                    for (gx in colRange) {
                        if (ink[gy * w + gx]) {
                            if (gy < gTop) gTop = gy
                            if (gy > gBot) gBot = gy
                        }
                    }
                }
                if (gBot < gTop) continue
                val gW = colRange.last - colRange.first + 1
                val gH = gBot - gTop + 1
                if (gW < 2 && gH < 4) continue

                val ch = recognizeGlyph(ink, w, colRange.first, gTop, gW, gH, lineH)
                if (ch != null) {
                    lineBuilder.append(ch)
                }
            }

            val recognized = lineBuilder.toString().trim().replace(Regex("\\s+"), " ")
            if (recognized.isNotEmpty()) {
                val leftNorm = (charCols.first().first.toFloat() / w).coerceIn(0f, 1f)
                val rightNorm = ((charCols.last().last + 1).toFloat() / w).coerceIn(leftNorm, 1f)
                val topNorm = (topY.toFloat() / h).coerceIn(0f, 1f)
                val botNorm = ((botY + 1).toFloat() / h).coerceIn(topNorm, 1f)
                blocks.add(
                    OcrTextBlock(
                        text = recognized,
                        left = leftNorm,
                        top = topNorm,
                        right = rightNorm,
                        bottom = botNorm
                    )
                )
                fullLines.add(recognized)
            }
        }

        return OcrPageResult(
            fullText = fullLines.joinToString("\n"),
            blocks = blocks
        )
    }

    private fun recognizeGlyph(
        ink: BooleanArray,
        imgW: Int,
        gx: Int,
        gy: Int,
        gw: Int,
        gh: Int,
        lineH: Int
    ): Char? {
        // Quick punctuation heuristics for tiny marks
        if (gh <= max(3, lineH / 4) && gw <= max(3, lineH / 4)) {
            return if (gy > lineH / 2) '.' else null
        }
        if (gh <= max(3, lineH / 4) && gw >= max(4, gh * 2)) {
            return '-'
        }

        val sample = sampleGrid(ink, imgW, gx, gy, gw, gh)
        val aspect = gw.toFloat() / max(1, gh).toFloat()

        var bestChar = '?'
        var bestScore = Float.NEGATIVE_INFINITY
        for (tpl in templates) {
            val aspectPenalty = kotlin.math.abs(tpl.aspectRatio - aspect) * 0.25f
            var dot = 0f
            var normA = 0f
            var normB = 0f
            for (i in sample.indices) {
                val a = sample[i]
                val b = tpl.grid[i]
                dot += a * b
                normA += a * a
                normB += b * b
            }
            val denom = kotlin.math.sqrt((normA * normB).toDouble()).toFloat().coerceAtLeast(1e-4f)
            val score = (dot / denom) - aspectPenalty
            if (score > bestScore) {
                bestScore = score
                bestChar = tpl.ch
            }
        }
        return if (bestScore >= 0.42f) bestChar else null
    }

    private fun sampleGrid(
        ink: BooleanArray,
        imgW: Int,
        gx: Int,
        gy: Int,
        gw: Int,
        gh: Int
    ): FloatArray {
        val grid = FloatArray(GLYPH_W * GLYPH_H)
        for (cy in 0 until GLYPH_H) {
            val y0 = gy + (cy * gh) / GLYPH_H
            val y1 = max(y0 + 1, gy + ((cy + 1) * gh) / GLYPH_H)
            for (cx in 0 until GLYPH_W) {
                val x0 = gx + (cx * gw) / GLYPH_W
                val x1 = max(x0 + 1, gx + ((cx + 1) * gw) / GLYPH_W)
                var hits = 0
                var total = 0
                for (yy in y0 until y1) {
                    val rowOff = yy * imgW
                    for (xx in x0 until x1) {
                        total++
                        if (ink[rowOff + xx]) hits++
                    }
                }
                grid[cy * GLYPH_W + cx] = if (total > 0) hits.toFloat() / total.toFloat() else 0f
            }
        }
        return grid
    }

    private fun buildTemplates(): List<GlyphTemplate> {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val size = 56
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val px = IntArray(size * size)
        val result = mutableListOf<GlyphTemplate>()

        val whiteBg = IntArray(size * size) { Color.WHITE }
        for (ch in OCR_CHARSET) {
            bmp.setPixels(whiteBg, 0, size, 0, 0, size, size)
            canvas.drawText(ch.toString(), 8f, 42f, paint)
            bmp.getPixels(px, 0, size, 0, 0, size, size)
            val ink = BooleanArray(size * size) { i ->
                val p = px[i]
                (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3 < 180
            }
            var minX = size
            var maxX = -1
            var minY = size
            var maxY = -1
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (ink[y * size + x]) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX >= minX && maxY >= minY) {
                val gw = maxX - minX + 1
                val gh = maxY - minY + 1
                result.add(
                    GlyphTemplate(
                        ch = ch,
                        grid = sampleGrid(ink, size, minX, minY, gw, gh),
                        aspectRatio = gw.toFloat() / max(1, gh).toFloat()
                    )
                )
            }
        }
        bmp.recycle()
        return if (result.isNotEmpty()) result else buildBitmapFallbackTemplates()
    }

    private fun buildBitmapFallbackTemplates(): List<GlyphTemplate> {
        return BITMAP_FONT_5X7.map { (ch, rows) ->
            val w = 5
            val h = 7
            val ink = BooleanArray(w * h)
            for (y in 0 until h) {
                val row = rows[y]
                for (x in 0 until w) {
                    ink[y * w + x] = row[x] == '#'
                }
            }
            GlyphTemplate(
                ch = ch,
                grid = sampleGrid(ink, w, 0, 0, w, h),
                aspectRatio = w.toFloat() / h.toFloat()
            )
        }
    }

    internal val BITMAP_FONT_5X7: Map<Char, List<String>> = mapOf(
        'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'B' to listOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
        'C' to listOf(".####", "#....", "#....", "#....", "#....", "#....", ".####"),
        'D' to listOf("####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."),
        'E' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
        'F' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
        'G' to listOf(".####", "#....", "#....", "#..##", "#...#", "#...#", ".####"),
        'H' to listOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'I' to listOf(".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."),
        'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
        'L' to listOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
        'M' to listOf("#...#", "##.##", "#.#.#", "#...#", "#...#", "#...#", "#...#"),
        'N' to listOf("#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#"),
        'O' to listOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'P' to listOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
        'R' to listOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
        'S' to listOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
        'T' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
        'U' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'V' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
        'W' to listOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "##.##", "#...#"),
        'Y' to listOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
        '0' to listOf(".###.", "#..##", "#.#.#", "#.#.#", "##..#", "#...#", ".###."),
        '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to listOf(".###.", "#...#", "....#", "..##.", ".#...", "#....", "#####"),
        '3' to listOf("####.", "....#", "....#", ".###.", "....#", "....#", "####."),
        '4' to listOf("#...#", "#...#", "#...#", "#####", "....#", "....#", "....#"),
        '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to listOf(".###.", "#....", "####.", "#...#", "#...#", "#...#", ".###."),
        '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."),
        '+' to listOf(".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."),
        '-' to listOf(".....", ".....", ".....", "#####", ".....", ".....", ".....")
    )
}

/**
 * Generates standards-compliant, multi-page searchable PDF 1.4 files containing:
 * - High-resolution JPEG page scans (`/DCTDecode` image XObjects)
 * - An invisible, selectable/searchable text layer (`3 Tr`) mapped to page OCR coordinates
 *   so exported documents are immediately full-text searchable in PDF viewers & Google Drive.
 */
object SearchablePdfExporter {

    private const val PAGE_WIDTH_PT = 595f  // A4 width in PDF points (72 dpi)
    private const val PAGE_HEIGHT_PT = 842f // A4 height in PDF points

    data class PdfPageInput(
        val bitmap: Bitmap,
        val ocrText: String,
        val ocrBlocks: List<OcrTextBlock>
    )

    fun exportSearchablePdf(
        pages: List<PdfPageInput>,
        outputFile: File,
        title: String = "CTECS Scanned Document"
    ): File {
        require(pages.isNotEmpty()) { "Cannot export an empty document to PDF." }
        outputFile.parentFile?.mkdirs()

        val out = ByteArrayOutputStream()
        fun writeAscii(text: String) {
            out.write(text.toByteArray(StandardCharsets.ISO_8859_1))
        }

        // PDF 1.4 Header with binary marker comment
        writeAscii("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")

        // Object numbering plan:
        // 1 = Catalog
        // 2 = Pages root
        // 3 = Helvetica Type1 Font (for searchable text layer)
        // 4 = Document Info metadata
        // For each page i (0-based):
        //   imgObjId     = 5 + i * 3
        //   contentObjId = 5 + i * 3 + 1
        //   pageObjId    = 5 + i * 3 + 2
        val totalObjects = 4 + pages.size * 3
        val offsets = IntArray(totalObjects + 1)

        fun beginObject(id: Int) {
            offsets[id] = out.size()
            writeAscii("$id 0 obj\n")
        }

        fun endObject() {
            writeAscii("\nendobj\n")
        }

        // Object 1: Catalog
        beginObject(1)
        writeAscii("<< /Type /Catalog /Pages 2 0 R >>")
        endObject()

        // Object 2: Pages Tree
        val kidsRefs = pages.indices.joinToString(" ") { i -> "${5 + i * 3 + 2} 0 R" }
        beginObject(2)
        writeAscii("<< /Type /Pages /Count ${pages.size} /Kids [ $kidsRefs ] >>")
        endObject()

        // Object 3: Standard Helvetica Font for searchable text overlay
        beginObject(3)
        writeAscii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        endObject()

        // Object 4: Info dictionary
        beginObject(4)
        writeAscii("<< /Title (${escapePdfString(title)}) /Creator (CTECS Smart Document Scanner) /Producer (CTECS Searchable PDF Engine) >>")
        endObject()

        // Pages
        pages.forEachIndexed { index, page ->
            val imgObjId = 5 + index * 3
            val contentObjId = imgObjId + 1
            val pageObjId = imgObjId + 2

            val bmp = page.bitmap
            val bmpW = max(1, bmp.width)
            val bmpH = max(1, bmp.height)

            // Fit page cleanly into A4 dimensions matching portrait/landscape orientation
            val isLandscape = bmpW > bmpH
            val pageW = if (isLandscape) PAGE_HEIGHT_PT else PAGE_WIDTH_PT
            val pageH = if (isLandscape) PAGE_WIDTH_PT else PAGE_HEIGHT_PT
            val scale = min(pageW / bmpW.toFloat(), pageH / bmpH.toFloat())
            val drawW = bmpW * scale
            val drawH = bmpH * scale
            val offsetX = (pageW - drawW) * 0.5f
            val offsetY = (pageH - drawH) * 0.5f

            val jpegBytes = ByteArrayOutputStream().use { bos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, bos)
                bos.toByteArray()
            }

            // Image XObject
            beginObject(imgObjId)
            writeAscii(
                "<< /Type /XObject /Subtype /Image /Width $bmpW /Height $bmpH " +
                    "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpegBytes.size} >>\nstream\n"
            )
            out.write(jpegBytes)
            writeAscii("\nendstream")
            endObject()

            // Page Content Stream: draw scanned image + invisible searchable OCR text layer (3 Tr)
            val streamText = buildString {
                // 1. Draw full-bleed scanned image
                append("q\n")
                append(formatPdfNum(drawW)).append(" 0 0 ").append(formatPdfNum(drawH)).append(" ")
                append(formatPdfNum(offsetX)).append(" ").append(formatPdfNum(offsetY)).append(" cm\n")
                append("/Im0 Do\n")
                append("Q\n")

                // 2. Invisible Searchable Text Layer (PDF text render mode 3 = neither fill nor stroke)
                val blocksToWrite = buildSearchableBlocks(page)
                if (blocksToWrite.isNotEmpty()) {
                    append("BT\n")
                    append("3 Tr\n")
                    for (blk in blocksToWrite) {
                        val clean = blk.text.trim()
                        if (clean.isEmpty()) continue
                        val xPt = offsetX + blk.left.coerceIn(0f, 0.98f) * drawW
                        val boxHeightPt = ((blk.bottom - blk.top).coerceAtLeast(0.015f) * drawH).coerceIn(7f, 36f)
                        val yPt = offsetY + (1f - blk.bottom.coerceIn(0.01f, 1f)) * drawH
                        val fontSize = (boxHeightPt * 0.85f).coerceIn(7f, 28f)
                        append("/F1 ").append(formatPdfNum(fontSize)).append(" Tf\n")
                        append("1 0 0 1 ").append(formatPdfNum(xPt)).append(" ").append(formatPdfNum(yPt)).append(" Tm\n")
                        append("(").append(escapePdfString(clean)).append(") Tj\n")
                    }
                    append("ET\n")
                }
            }
            val streamBytes = streamText.toByteArray(StandardCharsets.ISO_8859_1)

            beginObject(contentObjId)
            writeAscii("<< /Length ${streamBytes.size} >>\nstream\n")
            out.write(streamBytes)
            writeAscii("\nendstream")
            endObject()

            // Page Object
            beginObject(pageObjId)
            writeAscii(
                "<< /Type /Page /Parent 2 0 R /MediaBox [ 0 0 ${formatPdfNum(pageW)} ${formatPdfNum(pageH)} ] " +
                    "/Resources << /XObject << /Im0 $imgObjId 0 R >> /Font << /F1 3 0 R >> >> " +
                    "/Contents $contentObjId 0 R >>"
            )
            endObject()
        }

        // Cross-reference table
        val xrefOffset = out.size()
        writeAscii("xref\n0 ${totalObjects + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (id in 1..totalObjects) {
            writeAscii(String.format(java.util.Locale.US, "%010d 00000 n \n", offsets[id]))
        }

        // Trailer
        writeAscii(
            "trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R /Info 4 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n"
        )

        FileOutputStream(outputFile).use { fos ->
            fos.write(out.toByteArray())
            fos.flush()
        }
        return outputFile
    }

    private fun buildSearchableBlocks(page: PdfPageInput): List<OcrTextBlock> {
        val editedLines = page.ocrText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (editedLines.isEmpty()) return emptyList()

        // If user hasn't modified line count, keep exact detected coordinates
        if (page.ocrBlocks.size == editedLines.size) {
            return page.ocrBlocks.mapIndexed { idx, block ->
                block.copy(text = editedLines[idx])
            }
        }
        // Distribute edited lines evenly down the page so every word stays searchable
        val count = editedLines.size
        val step = (0.86f / max(1, count)).coerceIn(0.02f, 0.06f)
        return editedLines.mapIndexed { idx, line ->
            val top = (0.06f + idx * step).coerceAtMost(0.93f)
            OcrTextBlock(
                text = line,
                left = 0.05f,
                top = top,
                right = 0.95f,
                bottom = (top + step * 0.85f).coerceAtMost(0.98f)
            )
        }
    }

    private fun formatPdfNum(value: Float): String =
        String.format(java.util.Locale.US, "%.2f", value)

    internal fun escapePdfString(input: String): String {
        val sb = StringBuilder(input.length + 8)
        for (ch in input) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '(' -> sb.append("\\(")
                ')' -> sb.append("\\)")
                '\r', '\n', '\t' -> sb.append(' ')
                else -> if (ch.code in 32..126) sb.append(ch) else sb.append(' ')
            }
        }
        return sb.toString()
    }
}
