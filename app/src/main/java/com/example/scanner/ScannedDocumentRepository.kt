package com.example.scanner

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Local persistent storage & sharing repository for CTECS Smart Document & Book Scanner.
 * Completely independent of the highway camera photo/video store so scanning never affects
 * normal camera captures or gallery records.
 */
class ScannedDocumentRepository(private val context: Context) {

    private val rootDir: File
        get() = File(context.filesDir, "scanned_documents").apply { mkdirs() }

    private val indexFile: File
        get() = File(rootDir, "documents_index.json")

    fun defaultTitleForMode(mode: ScanMode, nowMs: Long = System.currentTimeMillis()): String {
        val prefix = when (mode) {
            ScanMode.BOOK -> "Book_Scan"
            ScanMode.RECEIPT -> "Receipt"
            ScanMode.MULTI_PAGE -> "MultiPage_Scan"
            ScanMode.DOCUMENT -> "Document"
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMs))
        return "${prefix}_$stamp"
    }

    fun loadAll(): List<ScannedDocument> {
        val file = indexFile
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(ScannedDocument.fromJson(it)) }
                }
            }.sortedByDescending { it.updatedAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistIndex(documents: List<ScannedDocument>) {
        val arr = JSONArray()
        documents.forEach { arr.put(it.toJson()) }
        val tmp = File(rootDir, "documents_index.json.tmp")
        tmp.writeText(arr.toString())
        if (indexFile.exists()) indexFile.delete()
        tmp.renameTo(indexFile)
    }

    fun saveBitmapToDocDir(documentId: String, fileName: String, bitmap: Bitmap, quality: Int = 92): File {
        val docDir = File(rootDir, documentId).apply { mkdirs() }
        val outFile = File(docDir, fileName)
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            fos.flush()
        }
        return outFile
    }

    /**
     * Creates a [ScannedPage] from a freshly captured or imported [rawBitmap], running automatic
     * perspective correction, optional curved-book flattening, filter enhancement, and OCR.
     */
    fun createProcessedPage(
        documentId: String,
        rawBitmap: Bitmap,
        cropQuad: DocumentQuad,
        filterMode: ScanFilterMode,
        rotationDegrees: Int = 0,
        bookDewarpEnabled: Boolean = false,
        isLeftBookPage: Boolean = true,
        runOcr: Boolean = true
    ): ScannedPage {
        val pageId = UUID.randomUUID().toString()
        val rawFile = saveBitmapToDocDir(documentId, "raw_$pageId.jpg", rawBitmap, quality = 94)
        val processedBitmap = DocumentImageProcessor.processPage(
            source = rawBitmap,
            cropQuad = cropQuad,
            rotationDegrees = rotationDegrees,
            filterMode = filterMode,
            bookDewarpEnabled = bookDewarpEnabled,
            isLeftBookPage = isLeftBookPage
        )
        val procFile = saveBitmapToDocDir(documentId, "proc_$pageId.jpg", processedBitmap, quality = 90)
        val ocrResult = if (runOcr) {
            DocumentOcrEngine.extractText(processedBitmap)
        } else {
            DocumentOcrEngine.OcrPageResult("", emptyList())
        }
        if (processedBitmap !== rawBitmap) {
            processedBitmap.recycle()
        }
        return ScannedPage(
            id = pageId,
            rawImagePath = rawFile.absolutePath,
            processedImagePath = procFile.absolutePath,
            cropQuad = cropQuad,
            rotationDegrees = rotationDegrees,
            filterMode = filterMode,
            bookDewarpEnabled = bookDewarpEnabled,
            isLeftBookPage = isLeftBookPage,
            ocrText = ocrResult.fullText,
            ocrBlocks = ocrResult.blocks
        )
    }

    /**
     * Re-processes an existing [page] after crop, rotation, filter, or curved-book dewarp changes.
     */
    fun reprocessPage(
        documentId: String,
        page: ScannedPage,
        cropQuad: DocumentQuad = page.cropQuad,
        rotationDegrees: Int = page.rotationDegrees,
        filterMode: ScanFilterMode = page.filterMode,
        bookDewarpEnabled: Boolean = page.bookDewarpEnabled,
        reRunOcr: Boolean = false
    ): ScannedPage {
        val rawFile = File(page.rawImagePath)
        val rawBitmap = if (rawFile.exists()) BitmapFactory.decodeFile(rawFile.absolutePath) else null
        if (rawBitmap == null) {
            return page.copy(
                cropQuad = cropQuad,
                rotationDegrees = rotationDegrees,
                filterMode = filterMode,
                bookDewarpEnabled = bookDewarpEnabled
            )
        }
        val processedBitmap = DocumentImageProcessor.processPage(
            source = rawBitmap,
            cropQuad = cropQuad,
            rotationDegrees = rotationDegrees,
            filterMode = filterMode,
            bookDewarpEnabled = bookDewarpEnabled,
            isLeftBookPage = page.isLeftBookPage
        )
        val outName = "proc_${page.id}_${System.currentTimeMillis()}.jpg"
        val outFile = saveBitmapToDocDir(documentId, outName, processedBitmap, quality = 90)
        val oldProc = File(page.processedImagePath)
        if (oldProc.exists() && oldProc.absolutePath != outFile.absolutePath && oldProc.absolutePath != rawFile.absolutePath) {
            oldProc.delete()
        }
        val ocr = if (reRunOcr) DocumentOcrEngine.extractText(processedBitmap) else null
        if (processedBitmap !== rawBitmap) processedBitmap.recycle()
        rawBitmap.recycle()

        return page.copy(
            processedImagePath = outFile.absolutePath,
            cropQuad = cropQuad,
            rotationDegrees = ((rotationDegrees % 360) + 360) % 360,
            filterMode = filterMode,
            bookDewarpEnabled = bookDewarpEnabled,
            ocrText = ocr?.fullText ?: page.ocrText,
            ocrBlocks = ocr?.blocks ?: page.ocrBlocks
        )
    }

    /**
     * Saves the document and exports a fresh searchable PDF file.
     */
    fun saveAndExportDocument(document: ScannedDocument): ScannedDocument {
        val docDir = File(rootDir, document.id).apply { mkdirs() }
        val safeFileName = sanitizeFileName(document.title) + ".pdf"
        val pdfFile = File(docDir, safeFileName)

        val pdfInputs = document.pages.mapNotNull { page ->
            val path = page.processedImagePath.takeIf { File(it).exists() }
                ?: page.rawImagePath.takeIf { File(it).exists() }
                ?: return@mapNotNull null
            val bmp = BitmapFactory.decodeFile(path) ?: return@mapNotNull null
            SearchablePdfExporter.PdfPageInput(
                bitmap = bmp,
                ocrText = page.ocrText,
                ocrBlocks = page.ocrBlocks
            )
        }

        val exportedPdfPath = if (pdfInputs.isNotEmpty()) {
            try {
                SearchablePdfExporter.exportSearchablePdf(
                    pages = pdfInputs,
                    outputFile = pdfFile,
                    title = document.title
                ).absolutePath
            } finally {
                pdfInputs.forEach { it.bitmap.recycle() }
            }
        } else {
            document.pdfPath
        }

        val updated = document.copy(
            pdfPath = exportedPdfPath,
            updatedAtMs = System.currentTimeMillis()
        )
        val existing = loadAll().filterNot { it.id == updated.id }
        persistIndex(listOf(updated) + existing)
        return updated
    }

    fun renameDocument(documentId: String, newTitle: String): ScannedDocument? {
        val cleanTitle = newTitle.trim().ifBlank { return null }
        val all = loadAll().toMutableList()
        val idx = all.indexOfFirst { it.id == documentId }
        if (idx < 0) return null
        val target = all[idx]
        var newPdfPath = target.pdfPath
        if (!target.pdfPath.isNullOrBlank()) {
            val oldPdf = File(target.pdfPath)
            if (oldPdf.exists()) {
                val renamedPdf = File(oldPdf.parentFile, "${sanitizeFileName(cleanTitle)}.pdf")
                if (oldPdf.renameTo(renamedPdf)) {
                    newPdfPath = renamedPdf.absolutePath
                }
            }
        }
        val updated = target.copy(
            title = cleanTitle,
            pdfPath = newPdfPath,
            updatedAtMs = System.currentTimeMillis()
        )
        all[idx] = updated
        persistIndex(all)
        return updated
    }

    fun deleteDocument(documentId: String) {
        val remaining = loadAll().filterNot { it.id == documentId }
        persistIndex(remaining)
        File(rootDir, documentId).deleteRecursively()
    }

    fun buildSharePdfIntent(document: ScannedDocument): Intent? {
        val savedDoc = if (document.pdfPath.isNullOrBlank() || !File(document.pdfPath).exists()) {
            saveAndExportDocument(document)
        } else {
            document
        }
        val pdfFile = savedDoc.pdfPath?.let { File(it) }?.takeIf { it.exists() } ?: return null
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, savedDoc.title)
            putExtra(Intent.EXTRA_TEXT, "Scanned document: ${savedDoc.title} (${savedDoc.pageCount} page${if (savedDoc.pageCount == 1) "" else "s"})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._\\- ]"), "_").replace(Regex("\\s+"), "_")
        return cleaned.take(64).ifBlank { "CTECS_Scan" }
    }
}
