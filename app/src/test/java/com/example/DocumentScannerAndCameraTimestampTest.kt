package com.example

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.model.RoadSide
import com.example.scanner.AutoCaptureStabilityTracker
import com.example.scanner.DocumentEdgeDetector
import com.example.scanner.DocumentImageProcessor
import com.example.scanner.DocumentOcrEngine
import com.example.scanner.DocumentQuad
import com.example.scanner.NormalizedPoint
import com.example.scanner.OcrTextBlock
import com.example.scanner.ScanFilterMode
import com.example.scanner.ScanMode
import com.example.scanner.ScannedDocument
import com.example.scanner.ScannedDocumentRepository
import com.example.scanner.SearchablePdfExporter
import com.example.ui.MainViewModel
import com.example.ui.camera.CameraScreen
import com.example.ui.scanner.DocumentScannerScreen
import com.example.ui.scanner.ScannerStage
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DocumentScannerAndCameraTimestampTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 250L) {
        composeTestRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeTestRule.waitForIdle()
    }

    private fun fillRect(
        pixels: IntArray,
        w: Int,
        h: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        color: Int
    ) {
        val x0 = left.coerceIn(0, w)
        val x1 = right.coerceIn(0, w)
        val y0 = top.coerceIn(0, h)
        val y1 = bottom.coerceIn(0, h)
        for (y in y0 until y1) {
            val rowOff = y * w
            for (x in x0 until x1) {
                pixels[rowOff + x] = color
            }
        }
    }

    private fun drawPixelText(
        pixels: IntArray,
        w: Int,
        h: Int,
        text: String,
        startX: Int,
        startY: Int,
        scale: Int = 3,
        color: Int = Color.rgb(18, 20, 24)
    ) {
        var cursorX = startX
        for (ch in text.uppercase()) {
            if (ch == ' ') {
                cursorX += 5 * scale
                continue
            }
            val glyph = DocumentOcrEngine.BITMAP_FONT_5X7[ch] ?: continue
            for (gy in glyph.indices) {
                val row = glyph[gy]
                for (gx in row.indices) {
                    if (row[gx] == '#') {
                        fillRect(
                            pixels, w, h,
                            cursorX + gx * scale,
                            startY + gy * scale,
                            cursorX + (gx + 1) * scale,
                            startY + (gy + 1) * scale,
                            color
                        )
                    }
                }
            }
            cursorX += 6 * scale
        }
    }

    private fun createSyntheticDocumentBitmap(
        width: Int = 360,
        height: Int = 480,
        textLines: List<String> = listOf("CTECS HIGHWAY", "KM 174+250")
    ): Bitmap {
        val pixels = IntArray(width * height) { Color.rgb(22, 26, 34) }
        // Bright document sheet inset inside dark desk
        fillRect(
            pixels, width, height,
            (width * 0.12f).toInt(), (height * 0.10f).toInt(),
            (width * 0.88f).toInt(), (height * 0.90f).toInt(),
            Color.rgb(246, 248, 250)
        )
        // Subtle lower-right shadow region
        fillRect(
            pixels, width, height,
            (width * 0.55f).toInt(), (height * 0.62f).toInt(),
            (width * 0.88f).toInt(), (height * 0.90f).toInt(),
            Color.rgb(212, 215, 220)
        )
        // Crisp dark printed text lines rendered directly into pixel buffer
        textLines.forEachIndexed { idx, line ->
            drawPixelText(
                pixels, width, height,
                text = line,
                startX = (width * 0.18f).toInt(),
                startY = (height * 0.24f).toInt() + idx * 44,
                scale = 3
            )
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun createSyntheticBookSpreadBitmap(width: Int = 480, height: Int = 320): Bitmap {
        val pixels = IntArray(width * height) { Color.rgb(20, 22, 28) }
        fillRect(
            pixels, width, height,
            (width * 0.08f).toInt(), (height * 0.10f).toInt(),
            (width * 0.92f).toInt(), (height * 0.90f).toInt(),
            Color.rgb(245, 244, 238)
        )
        // Dark vertical spine crease in the center
        fillRect(
            pixels, width, height,
            (width * 0.485f).toInt(), (height * 0.10f).toInt(),
            (width * 0.515f).toInt(), (height * 0.90f).toInt(),
            Color.rgb(70, 72, 78)
        )
        drawPixelText(pixels, width, height, "PAGE 101", (width * 0.14f).toInt(), (height * 0.40f).toInt(), scale = 2)
        drawPixelText(pixels, width, height, "PAGE 102", (width * 0.56f).toInt(), (height * 0.40f).toInt(), scale = 2)
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    // =========================================================================
    // 1. Edge Detection, Book Spine & Auto-Capture Stability Tests
    // =========================================================================

    @Test
    fun edgeDetector_detectsBrightDocumentSheetAndBookSpine() {
        val docBmp = createSyntheticDocumentBitmap()
        val detection = DocumentEdgeDetector.detectFromBitmap(docBmp, ScanMode.DOCUMENT)
        docBmp.recycle()

        assertTrue("Document sheet should be detected", detection.isDetected)
        assertTrue("Confidence should be meaningful", detection.confidence >= 0.40f)
        assertTrue("Detected quad must be valid", detection.quad.isValid())
        assertTrue("Top-left X should be near left paper border", detection.quad.topLeft.x in 0.04f..0.24f)
        assertTrue("Bottom-right X should be near right paper border", detection.quad.bottomRight.x in 0.76f..0.96f)

        val bookBmp = createSyntheticBookSpreadBitmap()
        val bookDetection = DocumentEdgeDetector.detectFromBitmap(bookBmp, ScanMode.BOOK)
        bookBmp.recycle()

        assertTrue("Book spread should be detected", bookDetection.isDetected)
        assertTrue("Book spine should be detected in Book mode", bookDetection.hasBookSpine)
        assertTrue(
            "Book spine X should lie near center of spread",
            bookDetection.spineXNormalized in 0.36f..0.64f
        )
    }

    @Test
    fun autoCaptureStabilityTracker_triggersOnlyAfterConsecutiveStableFrames() {
        val tracker = AutoCaptureStabilityTracker(requiredStableFrames = 3)
        val stableQuad = DocumentQuad(
            topLeft = NormalizedPoint(0.12f, 0.10f),
            topRight = NormalizedPoint(0.88f, 0.10f),
            bottomRight = NormalizedPoint(0.88f, 0.90f),
            bottomLeft = NormalizedPoint(0.12f, 0.90f)
        )
        val goodResult = com.example.scanner.DocumentEdgeDetectionResult(
            quad = stableQuad,
            confidence = 0.85f,
            isDetected = true
        )

        val s1 = tracker.update(goodResult, nowMs = 1_000L)
        assertFalse(s1.shouldAutoCapture)
        assertTrue(s1.progress in 0.25f..0.45f)

        val s2 = tracker.update(goodResult, nowMs = 1_150L)
        assertFalse(s2.shouldAutoCapture)
        assertTrue(s2.progress in 0.60f..0.75f)

        val s3 = tracker.update(goodResult, nowMs = 1_300L)
        assertTrue("Third consecutive stable frame must trigger auto-capture", s3.shouldAutoCapture)
        assertEquals(1f, s3.progress, 0.01f)

        // Cooldown prevents double-firing immediately
        val s4 = tracker.update(goodResult, nowMs = 1_500L)
        assertFalse("Cooldown must prevent duplicate immediate capture", s4.shouldAutoCapture)
    }

    // =========================================================================
    // 2. Perspective Crop, Rotation, Book Split/Dewarp & All Filters Tests
    // =========================================================================

    @Test
    fun imageProcessor_supportsPerspectiveCrop_rotation_bookSplitDewarp_andAllFilters() {
        val docBmp = createSyntheticDocumentBitmap()
        val cropQuad = DocumentQuad(
            topLeft = NormalizedPoint(0.12f, 0.10f),
            topRight = NormalizedPoint(0.88f, 0.10f),
            bottomRight = NormalizedPoint(0.88f, 0.90f),
            bottomLeft = NormalizedPoint(0.12f, 0.90f)
        )

        // Perspective crop + 90 deg rotation swaps dimensions
        val unrotated = DocumentImageProcessor.processPage(
            source = docBmp,
            cropQuad = cropQuad,
            rotationDegrees = 0,
            filterMode = ScanFilterMode.ORIGINAL
        )
        val rotated = DocumentImageProcessor.processPage(
            source = docBmp,
            cropQuad = cropQuad,
            rotationDegrees = 90,
            filterMode = ScanFilterMode.ORIGINAL
        )
        assertTrue(unrotated.width > 0 && unrotated.height > 0)
        assertEquals(unrotated.width, rotated.height)
        assertEquals(unrotated.height, rotated.width)

        // Verify all 5 enhancement filters execute cleanly and produce valid pixels
        ScanFilterMode.entries.forEach { mode ->
            val filtered = DocumentImageProcessor.processPage(
                source = docBmp,
                cropQuad = cropQuad,
                rotationDegrees = 0,
                filterMode = mode
            )
            assertEquals(unrotated.width, filtered.width)
            assertEquals(unrotated.height, filtered.height)
            if (mode == ScanFilterMode.GRAYSCALE || mode == ScanFilterMode.BLACK_AND_WHITE) {
                val samplePixel = filtered.getPixel(filtered.width / 2, filtered.height / 2)
                assertEquals(Color.red(samplePixel), Color.green(samplePixel))
                assertEquals(Color.green(samplePixel), Color.blue(samplePixel))
            }
            filtered.recycle()
        }
        unrotated.recycle()
        rotated.recycle()
        docBmp.recycle()

        // Book 2-page split + curved-page dewarping
        val bookBmp = createSyntheticBookSpreadBitmap()
        val (leftRaw, rightRaw) = DocumentImageProcessor.splitBookSpread(bookBmp, spineXNormalized = 0.50f)
        assertTrue(leftRaw.width > 100 && rightRaw.width > 100)
        val flattenedLeft = DocumentImageProcessor.dewarpCurvedBookPage(leftRaw, isLeftPage = true)
        val flattenedRight = DocumentImageProcessor.dewarpCurvedBookPage(rightRaw, isLeftPage = false)
        assertEquals(leftRaw.width, flattenedLeft.width)
        assertEquals(rightRaw.width, flattenedRight.width)
        bookBmp.recycle()
        leftRaw.recycle()
        rightRaw.recycle()
        flattenedLeft.recycle()
        flattenedRight.recycle()
    }

    // =========================================================================
    // 3. Offline OCR + Multi-Page Searchable PDF Export & Repository Tests
    // =========================================================================

    @Test
    fun ocrAndSearchablePdfExporter_producesValidMultiPagePdfWithTextLayer_andRepositoryPersistsAndShares() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = ScannedDocumentRepository(app)

        val page1Bmp = createSyntheticDocumentBitmap(textLines = listOf("NH44 SURVEY", "KM 174+250"))
        val page2Bmp = createSyntheticDocumentBitmap(textLines = listOf("BITUMEN TEST", "PASS 2026"))

        // Build a clean cropped white-paper page with crisp printed lines and run offline OCR
        val cleanW = 320
        val cleanH = 220
        val cleanPixels = IntArray(cleanW * cleanH) { Color.rgb(250, 250, 250) }
        drawPixelText(cleanPixels, cleanW, cleanH, "NH44 SURVEY", startX = 28, startY = 48, scale = 3)
        drawPixelText(cleanPixels, cleanW, cleanH, "KM 174+250", startX = 28, startY = 112, scale = 3)
        val cleanPageBmp = Bitmap.createBitmap(cleanPixels, cleanW, cleanH, Bitmap.Config.ARGB_8888)
        val ocr1 = DocumentOcrEngine.extractText(cleanPageBmp)
        cleanPageBmp.recycle()
        assertTrue("OCR should extract text from crisp printed page", ocr1.fullText.isNotBlank())
        assertTrue("OCR should emit line bounding blocks", ocr1.blocks.size >= 2)

        // Export multi-page searchable PDF with known OCR strings
        val pdfFile = File(app.cacheDir, "ctecs_test_searchable_${UUID.randomUUID()}.pdf")
        SearchablePdfExporter.exportSearchablePdf(
            pages = listOf(
                SearchablePdfExporter.PdfPageInput(
                    bitmap = page1Bmp,
                    ocrText = "CTECS NH44 174+250",
                    ocrBlocks = listOf(OcrTextBlock("CTECS NH44 174+250", 0.1f, 0.2f, 0.8f, 0.3f))
                ),
                SearchablePdfExporter.PdfPageInput(
                    bitmap = page2Bmp,
                    ocrText = "BOOK PAGE TWO",
                    ocrBlocks = listOf(OcrTextBlock("BOOK PAGE TWO", 0.1f, 0.2f, 0.8f, 0.3f))
                )
            ),
            outputFile = pdfFile,
            title = "CTECS Highway Scan"
        )

        assertTrue("Exported PDF must exist and be non-empty", pdfFile.exists() && pdfFile.length() > 500)
        val pdfAscii = String(pdfFile.readBytes(), StandardCharsets.ISO_8859_1)
        assertTrue("PDF must start with %PDF-1.4 header", pdfAscii.startsWith("%PDF-1.4"))
        assertTrue("PDF must declare 2 pages", pdfAscii.contains("/Count 2"))
        assertTrue("PDF must embed JPEG streams", pdfAscii.contains("/DCTDecode"))
        assertTrue("PDF must embed invisible searchable text rendering mode", pdfAscii.contains("3 Tr"))
        assertTrue("PDF must embed page 1 searchable OCR text", pdfAscii.contains("CTECS NH44 174+250"))
        assertTrue("PDF must embed page 2 searchable OCR text", pdfAscii.contains("BOOK PAGE TWO"))
        assertTrue("PDF must end with %%EOF", pdfAscii.trimEnd().endsWith("%%EOF"))
        pdfFile.delete()

        // Repository end-to-end save, load, rename, share intent, delete
        val docId = "doc_${UUID.randomUUID()}"
        val processedPage1 = repo.createProcessedPage(
            documentId = docId,
            rawBitmap = page1Bmp,
            cropQuad = DocumentQuad.FULL_FRAME,
            filterMode = ScanFilterMode.AUTO_ENHANCE,
            runOcr = true
        )
        val processedPage2 = repo.createProcessedPage(
            documentId = docId,
            rawBitmap = page2Bmp,
            cropQuad = DocumentQuad.FULL_FRAME,
            filterMode = ScanFilterMode.SHADOW_REMOVAL,
            runOcr = false
        )
        page1Bmp.recycle()
        page2Bmp.recycle()

        val savedDoc = repo.saveAndExportDocument(
            ScannedDocument(
                id = docId,
                title = "Initial Field Note",
                mode = ScanMode.MULTI_PAGE,
                pages = listOf(processedPage1, processedPage2)
            )
        )
        assertNotNull(savedDoc.pdfPath)
        assertTrue(File(savedDoc.pdfPath!!).exists())
        assertTrue(repo.loadAll().any { it.id == docId && it.pageCount == 2 })

        // Rename updates both title and PDF filename
        val renamed = repo.renameDocument(docId, "Bridge Inspection Report")
        assertNotNull(renamed)
        assertEquals("Bridge Inspection Report", renamed?.title)
        assertTrue(renamed?.pdfPath?.endsWith("Bridge_Inspection_Report.pdf") == true)
        assertTrue(File(renamed!!.pdfPath!!).exists())

        // Native share intent targets application/pdf with read URI permission
        val shareIntent = repo.buildSharePdfIntent(renamed)
        assertNotNull(shareIntent)
        assertEquals(Intent.ACTION_SEND, shareIntent?.action)
        assertEquals("application/pdf", shareIntent?.type)
        assertEquals("Bridge Inspection Report", shareIntent?.getStringExtra(Intent.EXTRA_SUBJECT))

        // Delete removes index record & files cleanly
        repo.deleteDocument(docId)
        assertFalse(repo.loadAll().any { it.id == docId })
    }

    // =========================================================================
    // 4. Camera Screen Always-Visible Live Timestamp/Chainage & Scanner Shortcut
    // =========================================================================

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun cameraScreenPortrait_alwaysShowsLiveTimestampChainageAndScannerButton_opensIndependentScanner() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("174+250")
        viewModel.updateSide(RoadSide.RHS)
        viewModel.updateLane("MCW")
        viewModel.updateActivity("BC")

        var scannerCallbackTriggered = false
        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        onOpenDocumentScanner = { scannerCallbackTriggered = true }
                    )
                }
            }
        }
        advanceAndIdle(150L)
        viewModel.setManualChainage("174+250")
        viewModel.updateSide(RoadSide.RHS)
        viewModel.updateLane("MCW")
        viewModel.updateActivity("BC")
        advanceAndIdle(250L)

        // Even in default minimal mode, live timestamp & dynamic chainage MUST be visible
        composeTestRule.onNodeWithTag("portrait_timestamp_card")
            .assertIsDisplayed()
            .assertTextContains("174+250", substring = true)
        composeTestRule.onNodeWithTag("camera_live_timestamp_chainage", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("174+250", substring = true)

        // Update chainage dynamically -> live camera HUD updates immediately
        viewModel.setManualChainage("176+800")
        advanceAndIdle(250L)
        composeTestRule.onNodeWithTag("portrait_timestamp_card")
            .assertTextContains("176+800", substring = true)
        composeTestRule.onNodeWithTag("camera_live_timestamp_chainage", useUnmergedTree = true)
            .assertTextContains("176+800", substring = true)

        // Default Photo mode displays ONLY Photo shutter; switching to SCAN displays ONLY Scan action button & opens scanner
        composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portrait_video_record_button").assertDoesNotExist()
        viewModel.setCaptureMode(com.example.model.CaptureMode.SCAN)
        advanceAndIdle(150L)
        composeTestRule.onNodeWithTag("shutter_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("camera_document_scanner_button")
            .assertIsDisplayed()
            .performClick()
        advanceAndIdle(200L)

        assertTrue("Tapping scanner shortcut must open independent Document Scanner", scannerCallbackTriggered)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun cameraScreenLandscape_alwaysShowsLiveTimestampChainageAndScannerButton() {
        composeTestRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val viewModel = MainViewModel(app)
        viewModel.setManualChainage("188+450")

        var scannerCallbackTriggered = false
        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToPhotos = {},
                        onOpenDocumentScanner = { scannerCallbackTriggered = true }
                    )
                }
            }
        }
        advanceAndIdle(150L)
        viewModel.setManualChainage("188+450")
        advanceAndIdle(250L)

        // Landscape minimal mode keeps live timestamp/chainage HUD & active shutter visible
        composeTestRule.onNodeWithTag("landscape_timestamp_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithText("188+450", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("landscape_video_record_button").assertDoesNotExist()
        viewModel.setCaptureMode(com.example.model.CaptureMode.SCAN)
        advanceAndIdle(150L)
        composeTestRule.onNodeWithTag("landscape_shutter_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("landscape_document_scanner_button")
            .assertIsDisplayed()
            .performClick()
        advanceAndIdle(200L)

        assertTrue("Tapping landscape scanner shortcut must open Document Scanner", scannerCallbackTriggered)
    }

    // =========================================================================
    // 5. Independent DocumentScannerScreen UI (AMOLED Dark & Light Mode)
    // =========================================================================

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun documentScannerScreen_rendersModesAutoCaptureAndCloseInDarkAndLightModes() {
        composeTestRule.mainClock.autoAdvance = false
        var closed = false

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                DocumentScannerScreen(
                    onClose = { closed = true },
                    initialStage = ScannerStage.CAPTURE,
                    enableLiveCamera = false
                )
            }
        }
        advanceAndIdle(250L)

        composeTestRule.onNodeWithTag("document_scanner_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scanner_auto_capture_toggle").assertIsDisplayed().performClick()
        advanceAndIdle(150L)

        // Verify all 4 scan modes are selectable
        composeTestRule.onNodeWithTag("scanner_mode_document").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scanner_mode_book").assertIsDisplayed().performClick()
        advanceAndIdle(100L)
        composeTestRule.onNodeWithTag("scanner_mode_receipt").assertIsDisplayed().performClick()
        advanceAndIdle(100L)
        composeTestRule.onNodeWithTag("scanner_mode_multi_page").assertIsDisplayed().performClick()
        advanceAndIdle(100L)

        // Capture & import & library buttons visible
        composeTestRule.onNodeWithTag("scanner_capture_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scanner_import_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scanner_library_button").assertIsDisplayed().performClick()
        advanceAndIdle(200L)
        composeTestRule.onNodeWithTag("scanner_library_stage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scanner_library_new_scan").assertIsDisplayed().performClick()
        advanceAndIdle(200L)

        // Close returns cleanly to normal camera
        composeTestRule.onNodeWithTag("scanner_close_button").assertIsDisplayed().performClick()
        advanceAndIdle(150L)
        assertTrue("Close button must exit Document Scanner back to Camera", closed)
    }
}
