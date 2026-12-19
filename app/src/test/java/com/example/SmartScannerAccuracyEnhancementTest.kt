package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.scanner.AutoCaptureStabilityTracker
import com.example.scanner.DocumentEdgeDetectionResult
import com.example.scanner.DocumentEdgeDetector
import com.example.scanner.DocumentImageProcessor
import com.example.scanner.DocumentOcrEngine
import com.example.scanner.DocumentQuad
import com.example.scanner.NormalizedPoint
import com.example.scanner.OcrLanguage
import com.example.scanner.OcrTextBlock
import com.example.scanner.ScanAlignmentGuidance
import com.example.scanner.ScanFilterMode
import com.example.scanner.ScanMode
import com.example.scanner.ScanQualityGrade
import com.example.scanner.ScanQualityMetrics
import com.example.scanner.ScannedDocumentRepository
import com.example.scanner.SearchablePdfExporter
import com.example.ui.scanner.DocumentScannerScreen
import com.example.ui.scanner.ScannerStage
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartScannerAccuracyEnhancementTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun advanceAndIdle(ms: Long = 250L) {
        composeRule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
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
        color: Int = Color.rgb(16, 18, 22)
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

    // =========================================================================
    // 1. Smart Detection: Tilted Document + Shadow + Background Clutter
    // =========================================================================

    @Test
    fun edgeDetector_accuratelyDetectsTiltedShadedDocument_ignoringDeskClutter() {
        val w = 360
        val h = 480
        val pixels = IntArray(w * h) { Color.rgb(26, 30, 38) }

        // Add bright background clutter spot in upper-left desk corner (must be ignored by dominant component!)
        fillRect(pixels, w, h, 8, 8, 34, 34, Color.rgb(235, 235, 235))

        // Draw a tilted (+15°) document sheet centered on the desk with uneven right-side shadow
        val cx = w * 0.5f
        val cy = h * 0.5f
        val halfW = w * 0.30f
        val halfH = h * 0.32f
        val angleRad = Math.toRadians(15.0)
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()

        for (y in 0 until h) {
            val dy = y - cy
            val rowOff = y * w
            for (x in 0 until w) {
                val dx = x - cx
                val rx = dx * cosA + dy * sinA
                val ry = -dx * sinA + dy * cosA
                if (abs(rx) <= halfW && abs(ry) <= halfH) {
                    // Cast a realistic shadow across the right half of the page
                    val shade = if (rx > 0f) 182 else 242
                    pixels[rowOff + x] = Color.rgb(shade, shade, shade)
                }
            }
        }
        drawPixelText(pixels, w, h, "NH44 ROAD", 108, 190, scale = 3)
        drawPixelText(pixels, w, h, "KM 182+500", 105, 235, scale = 3)

        val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val result = DocumentEdgeDetector.detectFromBitmap(bmp, ScanMode.DOCUMENT)
        bmp.recycle()

        assertTrue("Tilted shaded document must be detected", result.isDetected)
        assertTrue("Detected quad must be valid & convex", result.quad.isValid() && result.quad.isConvex())
        assertTrue(
            "Top-left corner must ignore upper-left desk clutter (x > 0.10f)",
            result.quad.topLeft.x > 0.10f && result.quad.topLeft.y > 0.08f
        )
        assertTrue(
            "Estimated tilt should reflect ~15° rotation",
            abs(result.quad.estimatedTiltDegrees()) >= 6f
        )
        assertTrue("Non-zero perceptual signature must be generated", result.frameSignature != 0L)
    }

    // =========================================================================
    // 2. Smart Capture Gating: Blur, Clipped Page, Motion & Duplicate Prevention
    // =========================================================================

    @Test
    fun autoCaptureTracker_blocksBlurClippedMotionAndDuplicates_untilNewSteadyPage() {
        val tracker = AutoCaptureStabilityTracker(requiredStableFrames = 2, cooldownMs = 500L)
        val quad = DocumentQuad(
            topLeft = NormalizedPoint(0.12f, 0.10f),
            topRight = NormalizedPoint(0.88f, 0.10f),
            bottomRight = NormalizedPoint(0.88f, 0.90f),
            bottomLeft = NormalizedPoint(0.12f, 0.90f)
        )

        // 1. Blurry frame must be rejected with FOCUS_BLURRY guidance
        val blurry = DocumentEdgeDetectionResult(
            quad = quad,
            confidence = 0.88f,
            isDetected = true,
            quality = ScanQualityMetrics(sharpnessScore = 0.12f, lightingScore = 0.85f, grade = ScanQualityGrade.POOR),
            guidance = ScanAlignmentGuidance.FOCUS_BLURRY,
            frameSignature = 0x1111_2222_3333_4444L
        )
        val blurUpd = tracker.update(blurry, nowMs = 1_000L)
        assertFalse("Blurry page must not auto-capture", blurUpd.shouldAutoCapture)
        assertEquals(ScanAlignmentGuidance.FOCUS_BLURRY, blurUpd.guidance)

        // 2. Clipped / incomplete page must be rejected with MOVE_BACK_CLIPPED
        val clipped = blurry.copy(
            quality = ScanQualityMetrics(sharpnessScore = 0.85f, lightingScore = 0.85f, isPageClipped = true),
            guidance = ScanAlignmentGuidance.MOVE_BACK_CLIPPED
        )
        val clipUpd = tracker.update(clipped, nowMs = 1_200L)
        assertFalse("Clipped page must not auto-capture", clipUpd.shouldAutoCapture)
        assertEquals(ScanAlignmentGuidance.MOVE_BACK_CLIPPED, clipUpd.guidance)

        // 3. Sharp steady page captures on 2nd consecutive frame
        val sharpPageA = DocumentEdgeDetectionResult(
            quad = quad,
            confidence = 0.90f,
            isDetected = true,
            quality = ScanQualityMetrics(sharpnessScore = 0.84f, lightingScore = 0.88f, grade = ScanQualityGrade.EXCELLENT),
            guidance = ScanAlignmentGuidance.READY,
            frameSignature = 0x0F0F_0F0F_F0F0_F0F0L
        )
        assertFalse(tracker.update(sharpPageA, nowMs = 1_500L).shouldAutoCapture)
        assertTrue(tracker.update(sharpPageA, nowMs = 1_700L).shouldAutoCapture)

        // 4. Even AFTER cooldown expires, holding over the EXACT SAME page must NOT duplicate-capture
        val dupAfterCooldown = tracker.update(sharpPageA, nowMs = 5_000L)
        assertFalse("Same page signature must not auto-capture twice", dupAfterCooldown.shouldAutoCapture)
        assertEquals(ScanAlignmentGuidance.DUPLICATE_PAGE, dupAfterCooldown.guidance)

        // 5. Turning to a genuinely different page (high Hamming distance) arms & captures cleanly
        val sharpPageB = sharpPageA.copy(frameSignature = 0x5A5A_5555_FFFF_0000L)
        assertFalse(tracker.update(sharpPageB, nowMs = 5_200L).shouldAutoCapture)
        assertTrue("New distinct page should auto-capture cleanly", tracker.update(sharpPageB, nowMs = 5_400L).shouldAutoCapture)
    }

    // =========================================================================
    // 3. Image Processing: Shadow Removal, Border Cleanup, Quality Scoring & Dewarp
    // =========================================================================

    @Test
    fun imageProcessor_removesShadowsAndDarkBorders_andGradesSharpVsBlurryPages() {
        val w = 320
        val h = 240
        val pixels = IntArray(w * h) { Color.rgb(245, 245, 245) }
        // Dark desk border sliver along top 2 rows
        fillRect(pixels, w, h, 0, 0, w, 2, Color.rgb(24, 24, 28))
        // Heavy shadow cast across right half of paper
        fillRect(pixels, w, h, w / 2, 2, w, h, Color.rgb(125, 125, 130))
        // Crisp dark text inside both lit and shadowed areas
        drawPixelText(pixels, w, h, "LIT SIDE", 20, 80, scale = 3)
        drawPixelText(pixels, w, h, "SHADOW", 176, 80, scale = 3)

        val src = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val cleaned = DocumentImageProcessor.applyScanFilter(src, ScanFilterMode.SHADOW_REMOVAL)

        // Top residual dark border should be neutralized toward white paper
        val topBorderPixel = cleaned.getPixel(w / 2, 0)
        assertTrue(
            "Residual dark top border should be cleaned to bright paper",
            Color.red(topBorderPixel) > 200
        )
        // Shadowed blank paper pixel should be lifted close to white paper
        val shadowedPaperPixel = cleaned.getPixel(w - 20, h - 20)
        assertTrue(
            "Shadowed paper region should be normalized bright (was 125, got ${Color.red(shadowedPaperPixel)})",
            Color.red(shadowedPaperPixel) > 210
        )

        // Quality check: crisp page scores higher sharpness than flat uniform blurred image
        val sharpQuality = DocumentImageProcessor.assessBitmapQuality(cleaned)
        val flatBlur = Bitmap.createBitmap(IntArray(w * h) { Color.rgb(128, 128, 128) }, w, h, Bitmap.Config.ARGB_8888)
        val blurQuality = DocumentImageProcessor.assessBitmapQuality(flatBlur)
        assertTrue(
            "Sharp text page (${sharpQuality.sharpnessScore}) must outscore flat blurry image (${blurQuality.sharpnessScore})",
            sharpQuality.sharpnessScore > blurQuality.sharpnessScore + 0.15f
        )

        src.recycle()
        cleaned.recycle()
        flatBlur.recycle()
    }

    // =========================================================================
    // 4. OCR Accuracy: Orientation Detection, Table Layout, Multi-Language & PDF
    // =========================================================================

    @Test
    fun ocrEngine_detectsOrientation_preservesTableColumns_andExportsSelectableWidthMatchedPdf() {
        // Build a 2-column tabular document
        val w = 440
        val h = 240
        val px = IntArray(w * h) { Color.rgb(252, 252, 252) }
        // Row 1: Column 1 + wide gap + Column 2
        drawPixelText(px, w, h, "KM 170", startX = 24, startY = 48, scale = 3)
        drawPixelText(px, w, h, "PASS", startX = 270, startY = 48, scale = 3)
        // Row 2: Column 1 + wide gap + Column 2
        drawPixelText(px, w, h, "KM 175", startX = 24, startY = 128, scale = 3)
        drawPixelText(px, w, h, "PASS", startX = 270, startY = 128, scale = 3)
        val tableBmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)

        // Upright orientation should detect 0°
        assertEquals(0, DocumentOcrEngine.detectOrientationDegrees(tableBmp))

        // Sideways 90°-rotated document should be detected as sideways (90° or 270°)
        val rotMatrix = Matrix().apply { postRotate(90f) }
        val sidewaysBmp = Bitmap.createBitmap(tableBmp, 0, 0, w, h, rotMatrix, true)
        val detectedRot = DocumentOcrEngine.detectOrientationDegrees(sidewaysBmp)
        assertTrue("Sideways text must detect 90° or 270° (got $detectedRot)", detectedRot == 90 || detectedRot == 270)
        sidewaysBmp.recycle()

        // Extract text with table column preservation
        val ocrRes = DocumentOcrEngine.extractText(tableBmp, language = OcrLanguage.NUMERIC_HIGHWAY)
        assertTrue("Tabular layout should be recognized", ocrRes.hasTabularLayout)
        assertTrue("Should emit at least 4 table cell blocks", ocrRes.blocks.size >= 4)
        assertTrue("Should contain tab-separated table rows", ocrRes.fullText.contains("\t"))
        assertTrue("OCR confidence should be populated", ocrRes.confidence > 0.35f)

        // Export width-aligned searchable PDF and verify Tz + 3 Tr operators
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pdfFile = File(app.cacheDir, "ctecs_table_searchable_${UUID.randomUUID()}.pdf")
        SearchablePdfExporter.exportSearchablePdf(
            pages = listOf(
                SearchablePdfExporter.PdfPageInput(
                    bitmap = tableBmp,
                    ocrText = "KM 170\tPASS\nKM 175\tPASS",
                    ocrBlocks = listOf(
                        OcrTextBlock("KM 170", 0.05f, 0.20f, 0.35f, 0.32f, columnIndex = 0),
                        OcrTextBlock("PASS", 0.60f, 0.20f, 0.85f, 0.32f, columnIndex = 1),
                        OcrTextBlock("KM 175", 0.05f, 0.50f, 0.35f, 0.62f, columnIndex = 0),
                        OcrTextBlock("PASS", 0.60f, 0.50f, 0.85f, 0.62f, columnIndex = 1)
                    )
                )
            ),
            outputFile = pdfFile,
            title = "Table Survey"
        )
        val pdfText = String(pdfFile.readBytes(), StandardCharsets.ISO_8859_1)
        assertTrue("Searchable PDF must contain invisible text mode", pdfText.contains("3 Tr"))
        assertTrue("Searchable PDF must include horizontal width scaling (Tz)", pdfText.contains(" Tz"))
        assertTrue("Searchable PDF must preserve table cell text", pdfText.contains("KM 170") && pdfText.contains("PASS"))
        pdfFile.delete()
        tableBmp.recycle()
    }

    // =========================================================================
    // 5. Quality Control UI: Before/After Preview, Quality Badge, Recapture,
    //    Original Scan Recovery & Multi-Language OCR Dialog
    // =========================================================================

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun reviewUi_supportsBeforeAfterPreview_qualityIndicator_restoreOriginal_recapture_andMultiLangOcr() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = ScannedDocumentRepository(app)
        val docId = "qc_doc_${UUID.randomUUID()}"

        val rawPixels = IntArray(240 * 320) { Color.rgb(235, 235, 235) }
        drawPixelText(rawPixels, 240, 320, "NH44", 36, 90, scale = 3)
        val rawBmp = Bitmap.createBitmap(rawPixels, 240, 320, Bitmap.Config.ARGB_8888)

        val unclearPage = repo.createProcessedPage(
            documentId = docId,
            rawBitmap = rawBmp,
            cropQuad = DocumentQuad.DEFAULT_MARGIN,
            filterMode = ScanFilterMode.AUTO_ENHANCE,
            runOcr = false,
            qualityOverride = ScanQualityMetrics(
                sharpnessScore = 0.22f,
                lightingScore = 0.72f,
                overallScore = 38,
                grade = ScanQualityGrade.POOR,
                summaryWarning = "Scan appears blurry"
            )
        )
        rawBmp.recycle()

        // Verify untouched original scan exists
        assertTrue("Untouched original scan file must be preserved", File(unclearPage.rawImagePath).exists())
        assertTrue("Processed scan file must exist", File(unclearPage.processedImagePath).exists())

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.fillMaxSize()) {
                    DocumentScannerScreen(
                        onClose = {},
                        initialStage = ScannerStage.REVIEW,
                        enableLiveCamera = false,
                        initialPages = listOf(unclearPage)
                    )
                }
            }
        }
        advanceAndIdle(250L)

        // 1. Quality indicator badge & Unclear recapture banner are displayed
        composeRule.onNodeWithTag("scanner_quality_badge").assertIsDisplayed().performClick()
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("scanner_quality_breakdown").assertIsDisplayed()
        composeRule.onNodeWithTag("scanner_restore_original_button").assertIsDisplayed()
        composeRule.onNodeWithTag("scanner_quality_recapture_button").assertIsDisplayed()
        composeRule.onNodeWithTag("scanner_quality_badge").performClick()
        advanceAndIdle(150L)

        // 2. Before / After split preview toggles cleanly
        composeRule.onNodeWithTag("scanner_before_after_toggle").assertIsDisplayed().performClick()
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("scanner_before_after_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("scanner_before_after_toggle").performClick()
        advanceAndIdle(150L)

        // 3. Multi-language OCR dialog opens with language selector chips
        composeRule.onNodeWithTag("scanner_tool_ocr").performClick()
        advanceAndIdle(150L)
        composeRule.onNodeWithTag("scanner_ocr_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("scanner_ocr_lang_english").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("scanner_ocr_lang_hindi_devanagari").assertIsDisplayed()
        composeRule.onNodeWithTag("scanner_ocr_save_button").performClick()
        advanceAndIdle(150L)

        // 4. Recapture button returns straight to Capture stage for replacing unclear page
        composeRule.onNodeWithTag("scanner_tool_recapture").assertIsDisplayed().performClick()
        advanceAndIdle(200L)
        composeRule.onNodeWithTag("scanner_guidance_pill").assertIsDisplayed()

        // 5. Repository restore recovers FULL_FRAME + ORIGINAL while keeping raw file intact
        val restored = repo.restoreOriginalPage(docId, unclearPage)
        assertEquals(ScanFilterMode.ORIGINAL, restored.filterMode)
        assertEquals(DocumentQuad.FULL_FRAME, restored.cropQuad)
        assertEquals(0, restored.rotationDegrees)
        assertTrue("Original raw file remains intact after restore", File(restored.rawImagePath).exists())

        repo.deleteDocument(docId)
    }
}
