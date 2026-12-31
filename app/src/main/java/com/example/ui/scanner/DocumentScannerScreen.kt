package com.example.ui.scanner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.scanner.AutoCaptureStabilityTracker
import com.example.scanner.DocumentEdgeDetectionResult
import com.example.scanner.DocumentEdgeDetector
import com.example.scanner.DocumentImageProcessor
import com.example.scanner.DocumentOcrEngine
import com.example.scanner.DocumentQuad
import com.example.scanner.OcrLanguage
import com.example.ui.theme.pencilNotebookSurface
import com.example.scanner.ScanAlignmentGuidance
import com.example.scanner.ScanFilterMode
import com.example.scanner.ScanMode
import com.example.scanner.ScannedDocument
import com.example.scanner.ScannedDocumentRepository
import com.example.scanner.ScannedPage
import com.example.ui.theme.CtecsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

enum class ScannerStage {
    CAPTURE,
    REVIEW,
    LIBRARY
}

/**
 * Independent CTECS Smart Document & Book Scanner (inspired by Google Drive Scan).
 *
 * Completely isolated from the normal Highway Timestamp Camera: uses its own CameraX controller,
 * separate local storage, automatic edge detection & auto-capture, 4-corner perspective crop,
 * book 2-page split & curved-page flattening, shadow removal/grayscale/B&W filters, on-device OCR,
 * searchable multi-page PDF export, reorder, rename, and native Android sharing.
 */
@Composable
fun DocumentScannerScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialStage: ScannerStage = ScannerStage.CAPTURE,
    enableLiveCamera: Boolean = true,
    initialPages: List<ScannedPage> = emptyList()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val c = CtecsTheme.colors
    val repository = remember(context) { ScannedDocumentRepository(context.applicationContext) }

    var stage by remember { mutableStateOf(initialStage) }
    var scanMode by remember { mutableStateOf(ScanMode.DOCUMENT) }
    var autoCaptureEnabled by remember { mutableStateOf(true) }
    var isFlashOn by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }

    // Active document draft state
    var activeDocId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var activeDocTitle by remember { mutableStateOf(repository.defaultTitleForMode(ScanMode.DOCUMENT)) }
    var activePages by remember { mutableStateOf(initialPages) }
    var selectedPageIndex by remember { mutableIntStateOf(0) }
    var savedDocuments by remember { mutableStateOf<List<ScannedDocument>>(emptyList()) }
    var recapturePageIndex by remember { mutableStateOf<Int?>(null) }
    var preferredOcrLanguage by remember { mutableStateOf(OcrLanguage.AUTO_LATIN) }

    // Editor tool toggles
    var isCroppingMode by remember { mutableStateOf(false) }
    var cropDraftQuad by remember { mutableStateOf(DocumentQuad.DEFAULT_MARGIN) }
    var showBeforeAfter by remember { mutableStateOf(false) }
    var showQualityDetails by remember { mutableStateOf(false) }
    var showOcrDialog by remember { mutableStateOf(false) }
    var isRunningOcr by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameTargetDocId by remember { mutableStateOf<String?>(null) }

    // Live edge detection & guidance state
    var liveDetection by remember {
        mutableStateOf(
            DocumentEdgeDetectionResult(
                quad = DocumentQuad.DEFAULT_MARGIN,
                confidence = 0.2f,
                isDetected = false
            )
        )
    }
    var liveGuidance by remember { mutableStateOf(ScanAlignmentGuidance.FIND_DOCUMENT) }
    var stabilityProgress by remember { mutableFloatStateOf(0f) }
    val stabilityTracker = remember { AutoCaptureStabilityTracker() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    LaunchedEffect(Unit) {
        savedDocuments = withContext(Dispatchers.IO) { repository.loadAll() }
    }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdownNow() }
    }

    // Independent CameraX controller strictly owned by DocumentScannerScreen
    val scannerController = remember(enableLiveCamera) {
        if (!enableLiveCamera) null
        else try {
            LifecycleCameraController(context).apply {
                cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                setEnabledUseCases(
                    LifecycleCameraController.IMAGE_CAPTURE or LifecycleCameraController.IMAGE_ANALYSIS
                )
                imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                isTapToFocusEnabled = true
            }
        } catch (_: Exception) {
            null
        }
    }

    // Ingest a captured or imported bitmap cleanly through edge detection, book split/dewarp, filter & OCR
    fun ingestBitmap(rawBitmap: Bitmap, detectedResult: DocumentEdgeDetectionResult? = null) {
        if (isBusy) return
        val replacingIdx = recapturePageIndex
        isBusy = true
        busyLabel = if (scanMode == ScanMode.BOOK && replacingIdx == null) "Flattening book pages..." else "Enhancing scan..."
        scope.launch {
            try {
                val newPages = withContext(Dispatchers.Default) {
                    val edge = detectedResult ?: DocumentEdgeDetector.detectFromBitmap(rawBitmap, scanMode)
                    val defaultFilter = when (scanMode) {
                        ScanMode.RECEIPT -> ScanFilterMode.BLACK_AND_WHITE
                        ScanMode.BOOK -> ScanFilterMode.SHADOW_REMOVAL
                        else -> ScanFilterMode.AUTO_ENHANCE
                    }

                    if (scanMode == ScanMode.BOOK && replacingIdx == null && rawBitmap.width >= rawBitmap.height) {
                        // 2-page book spread: perspective-straighten spread -> split left/right -> curved dewarp both
                        val straightened = DocumentImageProcessor.applyPerspectiveCrop(rawBitmap, edge.quad, 0)
                        val (leftBmp, rightBmp) = DocumentImageProcessor.splitBookSpread(
                            spread = straightened,
                            spineXNormalized = edge.spineXNormalized
                        )
                        if (straightened !== rawBitmap) straightened.recycle()
                        val leftPage = repository.createProcessedPage(
                            documentId = activeDocId,
                            rawBitmap = leftBmp,
                            cropQuad = DocumentQuad.FULL_FRAME,
                            filterMode = defaultFilter,
                            bookDewarpEnabled = true,
                            isLeftBookPage = true,
                            runOcr = true,
                            ocrLanguage = preferredOcrLanguage,
                            autoDetectOrientation = true
                        )
                        val rightPage = repository.createProcessedPage(
                            documentId = activeDocId,
                            rawBitmap = rightBmp,
                            cropQuad = DocumentQuad.FULL_FRAME,
                            filterMode = defaultFilter,
                            bookDewarpEnabled = true,
                            isLeftBookPage = false,
                            runOcr = true,
                            ocrLanguage = preferredOcrLanguage,
                            autoDetectOrientation = true
                        )
                        leftBmp.recycle()
                        rightBmp.recycle()
                        listOf(leftPage, rightPage)
                    } else {
                        val page = repository.createProcessedPage(
                            documentId = activeDocId,
                            rawBitmap = rawBitmap,
                            cropQuad = edge.quad,
                            filterMode = defaultFilter,
                            bookDewarpEnabled = scanMode == ScanMode.BOOK,
                            isLeftBookPage = true,
                            runOcr = true,
                            ocrLanguage = preferredOcrLanguage,
                            autoDetectOrientation = true,
                            qualityOverride = edge.quality.takeIf { edge.isDetected }
                        )
                        listOf(page)
                    }
                }
                rawBitmap.recycle()

                if (replacingIdx != null && replacingIdx in activePages.indices && newPages.isNotEmpty()) {
                    activePages = activePages.toMutableList().apply { set(replacingIdx, newPages.first()) }
                    selectedPageIndex = replacingIdx
                    recapturePageIndex = null
                    showBeforeAfter = false
                    showQualityDetails = false
                    stage = ScannerStage.REVIEW
                    Toast.makeText(context, "Replaced page ${replacingIdx + 1}", Toast.LENGTH_SHORT).show()
                } else {
                    activePages = activePages + newPages
                    selectedPageIndex = (activePages.size - 1).coerceAtLeast(0)
                    showBeforeAfter = false
                    showQualityDetails = false
                    if (scanMode != ScanMode.MULTI_PAGE) {
                        stage = ScannerStage.REVIEW
                    } else {
                        Toast.makeText(
                            context,
                            "Added ${newPages.size} page${if (newPages.size == 1) "" else "s"} (${activePages.size} total)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (_: Exception) {
                Toast.makeText(context, "Could not process scan page", Toast.LENGTH_SHORT).show()
            } finally {
                isBusy = false
                busyLabel = ""
                stabilityProgress = 0f
                stabilityTracker.reset(clearDuplicateGuard = false)
            }
        }
    }

    fun triggerScannerCapture(isManual: Boolean = true) {
        val ctrl = scannerController ?: return
        if (isBusy) return
        isBusy = true
        busyLabel = "Capturing..."
        val capturedEdge = liveDetection
        if (isManual) {
            stabilityTracker.markManualCapture(capturedEdge.frameSignature)
        }
        try {
            ctrl.takePicture(
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bmp = imageProxyToUprightBitmap(image)
                        image.close()
                        isBusy = false
                        if (bmp != null) {
                            ingestBitmap(bmp, capturedEdge.takeIf { it.isDetected })
                        } else {
                            Toast.makeText(context, "Capture failed. Try again.", Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        isBusy = false
                        busyLabel = ""
                        Toast.makeText(context, "Scanner capture failed", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        } catch (_: Exception) {
            isBusy = false
            busyLabel = ""
        }
    }

    // Bind & unbind independent scanner camera cleanly ONLY while in CAPTURE stage
    DisposableEffect(scannerController, stage, lifecycleOwner) {
        if (scannerController != null && stage == ScannerStage.CAPTURE) {
            try {
                scannerController.bindToLifecycle(lifecycleOwner)
                scannerController.enableTorch(isFlashOn)
                var lastAnalysisMs = 0L
                // Adaptive throttling keeps low-end Android devices cool & battery-friendly
                var dynamicIntervalMs = 170L
                scannerController.setImageAnalysisAnalyzer(analysisExecutor) { proxy ->
                    val now = System.currentTimeMillis()
                    if (now - lastAnalysisMs >= dynamicIntervalMs && !isBusy) {
                        lastAnalysisMs = now
                        val startNs = System.nanoTime()
                        val detected = try {
                            DocumentEdgeDetector.detectFromImageProxy(proxy, scanMode)
                        } catch (_: Exception) {
                            null
                        }
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        dynamicIntervalMs = if (elapsedMs > 32L) 270L else 170L

                        if (detected != null) {
                            val stability = if (autoCaptureEnabled) {
                                stabilityTracker.update(detected, now)
                            } else {
                                AutoCaptureStabilityTracker.StabilityUpdate(0f, false, detected.guidance)
                            }
                            ContextCompat.getMainExecutor(context).execute {
                                liveDetection = if (detected.isDetected && liveDetection.isDetected) {
                                    detected.copy(quad = liveDetection.quad.lerpTo(detected.quad, 0.35f))
                                } else {
                                    detected
                                }
                                liveGuidance = stability.guidance
                                stabilityProgress = stability.progress
                                if (stability.shouldAutoCapture && stage == ScannerStage.CAPTURE && !isBusy) {
                                    triggerScannerCapture(isManual = false)
                                }
                            }
                        }
                    }
                    proxy.close()
                }
            } catch (_: Exception) {
            }
        }
        onDispose {
            try {
                scannerController?.clearImageAnalysisAnalyzer()
                scannerController?.enableTorch(false)
                scannerController?.unbind()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(isFlashOn, scannerController, stage) {
        if (stage == ScannerStage.CAPTURE) {
            try {
                scannerController?.enableTorch(isFlashOn)
            } catch (_: Exception) {
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (bmp != null) {
                    ingestBitmap(bmp)
                } else {
                    Toast.makeText(context, "Unable to read image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun startFreshSession(mode: ScanMode = scanMode) {
        scanMode = mode
        activeDocId = UUID.randomUUID().toString()
        activeDocTitle = repository.defaultTitleForMode(mode)
        activePages = emptyList()
        selectedPageIndex = 0
        recapturePageIndex = null
        isCroppingMode = false
        showBeforeAfter = false
        showQualityDetails = false
        stabilityTracker.reset(clearDuplicateGuard = true)
        stage = ScannerStage.CAPTURE
    }

    fun saveActiveDocument(andShare: Boolean = false) {
        if (activePages.isEmpty() || isBusy) return
        isBusy = true
        busyLabel = "Exporting searchable PDF..."
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val doc = ScannedDocument(
                    id = activeDocId,
                    title = activeDocTitle.trim().ifBlank { repository.defaultTitleForMode(scanMode) },
                    mode = scanMode,
                    pages = activePages
                )
                repository.saveAndExportDocument(doc)
            }
            savedDocuments = withContext(Dispatchers.IO) { repository.loadAll() }
            isBusy = false
            busyLabel = ""
            Toast.makeText(context, "Saved searchable PDF: ${saved.title}", Toast.LENGTH_SHORT).show()
            if (andShare) {
                val intent = withContext(Dispatchers.IO) { repository.buildSharePdfIntent(saved) }
                if (intent != null) {
                    context.startActivity(Intent.createChooser(intent, "Share Scanned PDF"))
                }
            }
        }
    }

    fun updateSelectedPage(
        cropQuad: DocumentQuad? = null,
        rotateDelta: Int = 0,
        filterMode: ScanFilterMode? = null,
        bookDewarpEnabled: Boolean? = null,
        reRunOcr: Boolean = false,
        ocrLanguage: OcrLanguage? = null
    ) {
        val current = activePages.getOrNull(selectedPageIndex) ?: return
        if (isBusy) return
        isBusy = true
        busyLabel = if (reRunOcr) "Running OCR..." else "Updating page..."
        scope.launch {
            val updated = withContext(Dispatchers.Default) {
                repository.reprocessPage(
                    documentId = activeDocId,
                    page = current,
                    cropQuad = cropQuad ?: current.cropQuad,
                    rotationDegrees = (current.rotationDegrees + rotateDelta + 360) % 360,
                    filterMode = filterMode ?: current.filterMode,
                    bookDewarpEnabled = bookDewarpEnabled ?: current.bookDewarpEnabled,
                    reRunOcr = reRunOcr,
                    ocrLanguage = ocrLanguage ?: current.ocrLanguage
                )
            }
            activePages = activePages.toMutableList().apply {
                if (selectedPageIndex in indices) set(selectedPageIndex, updated)
            }
            isBusy = false
            busyLabel = ""
        }
    }

    fun restoreSelectedPageOriginal() {
        val current = activePages.getOrNull(selectedPageIndex) ?: return
        if (isBusy) return
        isBusy = true
        busyLabel = "Restoring original..."
        scope.launch {
            val restored = withContext(Dispatchers.Default) {
                repository.restoreOriginalPage(activeDocId, current)
            }
            activePages = activePages.toMutableList().apply {
                if (selectedPageIndex in indices) set(selectedPageIndex, restored)
            }
            showBeforeAfter = false
            isBusy = false
            busyLabel = ""
            Toast.makeText(context, "Restored untouched original scan", Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler {
        when {
            isCroppingMode -> isCroppingMode = false
            showBeforeAfter -> showBeforeAfter = false
            stage == ScannerStage.REVIEW -> {
                recapturePageIndex = null
                stage = ScannerStage.CAPTURE
            }
            stage == ScannerStage.LIBRARY -> stage = if (activePages.isNotEmpty()) ScannerStage.REVIEW else ScannerStage.CAPTURE
            else -> onClose()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (stage == ScannerStage.CAPTURE) Color.Black else c.background)
            .testTag("document_scanner_screen")
    ) {
        when (stage) {
            ScannerStage.CAPTURE -> {
                ScannerCaptureStage(
                    scannerController = scannerController,
                    scanMode = scanMode,
                    autoCaptureEnabled = autoCaptureEnabled,
                    isFlashOn = isFlashOn,
                    liveDetection = liveDetection,
                    liveGuidance = liveGuidance,
                    stabilityProgress = stabilityProgress,
                    activePages = activePages,
                    recapturePageNumber = recapturePageIndex?.plus(1),
                    savedCount = savedDocuments.size,
                    isBusy = isBusy,
                    onClose = {
                        if (recapturePageIndex != null && activePages.isNotEmpty()) {
                            recapturePageIndex = null
                            stage = ScannerStage.REVIEW
                        } else {
                            onClose()
                        }
                    },
                    onSelectMode = { newMode ->
                        scanMode = newMode
                        if (activePages.isEmpty()) {
                            activeDocTitle = repository.defaultTitleForMode(newMode)
                        }
                        stabilityTracker.reset(clearDuplicateGuard = true)
                    },
                    onToggleAutoCapture = {
                        autoCaptureEnabled = !autoCaptureEnabled
                        stabilityProgress = 0f
                        stabilityTracker.reset(clearDuplicateGuard = true)
                    },
                    onToggleFlash = { isFlashOn = !isFlashOn },
                    onCapture = { triggerScannerCapture(isManual = true) },
                    onImportPhoto = { importLauncher.launch("image/*") },
                    onOpenReview = {
                        if (activePages.isNotEmpty()) {
                            recapturePageIndex = null
                            selectedPageIndex = (activePages.size - 1).coerceAtLeast(0)
                            stage = ScannerStage.REVIEW
                        }
                    },
                    onOpenLibrary = { stage = ScannerStage.LIBRARY }
                )
            }

            ScannerStage.REVIEW -> {
                val activePage = activePages.getOrNull(selectedPageIndex)
                ScannerReviewStage(
                    documentTitle = activeDocTitle,
                    pages = activePages,
                    selectedIndex = selectedPageIndex,
                    isCroppingMode = isCroppingMode,
                    cropDraftQuad = cropDraftQuad,
                    showBeforeAfter = showBeforeAfter,
                    showQualityDetails = showQualityDetails,
                    isBusy = isBusy,
                    onBackToCapture = {
                        isCroppingMode = false
                        showBeforeAfter = false
                        recapturePageIndex = null
                        stage = ScannerStage.CAPTURE
                    },
                    onRenameClick = {
                        renameTargetDocId = null
                        showRenameDialog = true
                    },
                    onSavePdf = { saveActiveDocument(andShare = false) },
                    onSharePdf = { saveActiveDocument(andShare = true) },
                    onSelectPage = { idx ->
                        isCroppingMode = false
                        showBeforeAfter = false
                        showQualityDetails = false
                        selectedPageIndex = idx.coerceIn(0, (activePages.size - 1).coerceAtLeast(0))
                    },
                    onMovePage = { from, to ->
                        if (from in activePages.indices && to in activePages.indices && from != to) {
                            val list = activePages.toMutableList()
                            val item = list.removeAt(from)
                            list.add(to, item)
                            activePages = list
                            selectedPageIndex = to
                        }
                    },
                    onDeletePage = { idx ->
                        if (idx in activePages.indices) {
                            val list = activePages.toMutableList()
                            list.removeAt(idx)
                            activePages = list
                            showBeforeAfter = false
                            showQualityDetails = false
                            if (list.isEmpty()) {
                                stage = ScannerStage.CAPTURE
                            } else {
                                selectedPageIndex = idx.coerceAtMost(list.lastIndex)
                            }
                        }
                    },
                    onAddMorePages = {
                        isCroppingMode = false
                        showBeforeAfter = false
                        recapturePageIndex = null
                        stage = ScannerStage.CAPTURE
                    },
                    onRecapturePage = {
                        isCroppingMode = false
                        showBeforeAfter = false
                        showQualityDetails = false
                        recapturePageIndex = selectedPageIndex
                        stabilityTracker.reset(clearDuplicateGuard = true)
                        stage = ScannerStage.CAPTURE
                    },
                    onToggleBeforeAfter = {
                        isCroppingMode = false
                        showBeforeAfter = !showBeforeAfter
                    },
                    onToggleQualityDetails = { showQualityDetails = !showQualityDetails },
                    onRestoreOriginal = { restoreSelectedPageOriginal() },
                    onToggleCrop = {
                        if (activePage != null) {
                            showBeforeAfter = false
                            if (!isCroppingMode) {
                                cropDraftQuad = activePage.cropQuad
                                isCroppingMode = true
                            } else {
                                isCroppingMode = false
                                updateSelectedPage(cropQuad = cropDraftQuad)
                            }
                        }
                    },
                    onCropQuadChange = { cropDraftQuad = it },
                    onAutoFitCrop = {
                        if (activePage != null) {
                            scope.launch {
                                val detectedQuad = withContext(Dispatchers.Default) {
                                    val bmp = BitmapFactory.decodeFile(activePage.rawImagePath)
                                    if (bmp != null) {
                                        val res = DocumentEdgeDetector.detectFromBitmap(bmp, scanMode)
                                        bmp.recycle()
                                        if (res.isDetected) res.quad else DocumentQuad.DEFAULT_MARGIN
                                    } else {
                                        DocumentQuad.DEFAULT_MARGIN
                                    }
                                }
                                cropDraftQuad = detectedQuad
                            }
                        } else {
                            cropDraftQuad = DocumentQuad.DEFAULT_MARGIN
                        }
                    },
                    onRotate90 = { updateSelectedPage(rotateDelta = 90) },
                    onSelectFilter = { filter -> updateSelectedPage(filterMode = filter) },
                    onToggleBookDewarp = {
                        if (activePage != null) {
                            updateSelectedPage(bookDewarpEnabled = !activePage.bookDewarpEnabled)
                        }
                    },
                    onOpenOcr = { showOcrDialog = true }
                )
            }

            ScannerStage.LIBRARY -> {
                ScannerLibraryStage(
                    documents = savedDocuments,
                    onBack = {
                        stage = if (activePages.isNotEmpty()) ScannerStage.REVIEW else ScannerStage.CAPTURE
                    },
                    onNewScan = { startFreshSession(ScanMode.DOCUMENT) },
                    onOpenDocument = { doc ->
                        activeDocId = doc.id
                        activeDocTitle = doc.title
                        scanMode = doc.mode
                        activePages = doc.pages
                        selectedPageIndex = 0
                        isCroppingMode = false
                        stage = if (doc.pages.isNotEmpty()) ScannerStage.REVIEW else ScannerStage.CAPTURE
                    },
                    onRenameDocument = { doc ->
                        renameTargetDocId = doc.id
                        showRenameDialog = true
                    },
                    onShareDocument = { doc ->
                        scope.launch {
                            val intent = withContext(Dispatchers.IO) { repository.buildSharePdfIntent(doc) }
                            if (intent != null) {
                                context.startActivity(Intent.createChooser(intent, "Share Scanned PDF"))
                            } else {
                                Toast.makeText(context, "PDF file unavailable", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onDeleteDocument = { doc ->
                        scope.launch {
                            withContext(Dispatchers.IO) { repository.deleteDocument(doc.id) }
                            savedDocuments = withContext(Dispatchers.IO) { repository.loadAll() }
                        }
                    }
                )
            }
        }

        // Non-blocking processing indicator overlay
        if (isBusy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.surface,
                    tonalElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.2.dp,
                            color = c.accent
                        )
                        Text(
                            text = busyLabel.ifBlank { "Processing..." },
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // OCR inspection, multi-language re-scan & manual edit dialog
        if (showOcrDialog) {
            val activePage = activePages.getOrNull(selectedPageIndex)
            if (activePage != null) {
                ScannerOcrTextDialog(
                    initialText = activePage.ocrText,
                    pageNumber = selectedPageIndex + 1,
                    selectedLanguage = activePage.ocrLanguage,
                    ocrConfidence = activePage.ocrConfidence,
                    isRunningOcr = isRunningOcr,
                    onSelectLanguage = { lang ->
                        preferredOcrLanguage = lang
                        activePages = activePages.toMutableList().apply {
                            if (selectedPageIndex in indices) {
                                set(selectedPageIndex, activePage.copy(ocrLanguage = lang))
                            }
                        }
                    },
                    onRunOcr = { lang ->
                        preferredOcrLanguage = lang
                        isRunningOcr = true
                        scope.launch {
                            val ocrRes = withContext(Dispatchers.Default) {
                                val bmp = BitmapFactory.decodeFile(activePage.processedImagePath)
                                    ?: BitmapFactory.decodeFile(activePage.rawImagePath)
                                if (bmp != null) {
                                    val r = DocumentOcrEngine.extractText(
                                        bitmap = bmp,
                                        language = lang,
                                        autoDetectOrientation = true
                                    )
                                    bmp.recycle()
                                    r
                                } else {
                                    DocumentOcrEngine.OcrPageResult("", emptyList(), 0f, 0, lang)
                                }
                            }
                            activePages = activePages.toMutableList().apply {
                                if (selectedPageIndex in indices) {
                                    set(
                                        selectedPageIndex,
                                        activePage.copy(
                                            ocrText = ocrRes.fullText,
                                            ocrBlocks = ocrRes.blocks,
                                            ocrLanguage = lang,
                                            ocrConfidence = ocrRes.confidence,
                                            ocrOrientationDegrees = ocrRes.detectedOrientationDegrees,
                                            ocrManuallyEdited = false
                                        )
                                    )
                                }
                            }
                            isRunningOcr = false
                        }
                    },
                    onCopyText = { text ->
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Scanned OCR Text", text))
                        Toast.makeText(context, "OCR text copied", Toast.LENGTH_SHORT).show()
                    },
                    onSaveText = { edited ->
                        activePages = activePages.toMutableList().apply {
                            if (selectedPageIndex in indices) {
                                set(
                                    selectedPageIndex,
                                    activePage.copy(
                                        ocrText = edited,
                                        ocrManuallyEdited = true
                                    )
                                )
                            }
                        }
                    },
                    onDismiss = { showOcrDialog = false }
                )
            }
        }

        // Rename dialog (works for active draft or saved document)
        if (showRenameDialog) {
            val targetDoc = renameTargetDocId?.let { id -> savedDocuments.firstOrNull { it.id == id } }
            val currentName = targetDoc?.title ?: activeDocTitle
            ScannerRenameDialog(
                initialTitle = currentName,
                onConfirm = { newName ->
                    if (targetDoc != null) {
                        scope.launch {
                            withContext(Dispatchers.IO) { repository.renameDocument(targetDoc.id, newName) }
                            savedDocuments = withContext(Dispatchers.IO) { repository.loadAll() }
                            if (activeDocId == targetDoc.id) activeDocTitle = newName
                        }
                    } else {
                        activeDocTitle = newName
                    }
                },
                onDismiss = { showRenameDialog = false }
            )
        }
    }
}

@Composable
private fun ScannerCaptureStage(
    scannerController: LifecycleCameraController?,
    scanMode: ScanMode,
    autoCaptureEnabled: Boolean,
    isFlashOn: Boolean,
    liveDetection: DocumentEdgeDetectionResult,
    liveGuidance: ScanAlignmentGuidance,
    stabilityProgress: Float,
    activePages: List<ScannedPage>,
    recapturePageNumber: Int?,
    savedCount: Int,
    isBusy: Boolean,
    onClose: () -> Unit,
    onSelectMode: (ScanMode) -> Unit,
    onToggleAutoCapture: () -> Unit,
    onToggleFlash: () -> Unit,
    onCapture: () -> Unit,
    onImportPhoto: () -> Unit,
    onOpenReview: () -> Unit,
    onOpenLibrary: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Live independent CameraX viewfinder
        if (scannerController != null) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        controller = scannerController
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Preview placeholder when live camera is disabled (e.g. unit tests)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0D14)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Position document inside frame",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp
                )
            }
        }

        // Live document edge quadrilateral & book spine overlay
        LiveDocumentEdgeOverlay(
            detection = liveDetection,
            mode = scanMode,
            stabilityProgress = stabilityProgress,
            guidance = liveGuidance
        )

        // Top Scanner Control Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0x880B101B))
                    .testTag("scanner_close_button")
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Close Scanner", tint = Color.White, modifier = Modifier.size(20.dp))
            }

            // Auto-Capture Toggle Pill (Google Drive Scan style)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (autoCaptureEnabled) Color(0xCC2563EB) else Color(0x880B101B),
                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.3f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onToggleAutoCapture)
                    .testTag("scanner_auto_capture_toggle")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (autoCaptureEnabled) "Auto Capture" else "Manual",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = onToggleFlash,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0x880B101B))
                        .testTag("scanner_flash_button")
                ) {
                    Icon(
                        imageVector = if (isFlashOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                        contentDescription = "Scanner Flash",
                        tint = if (isFlashOn) Color(0xFFFACC15) else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Saved Scans Library Shortcut
                Box {
                    IconButton(
                        onClick = onOpenLibrary,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0x880B101B))
                            .testTag("scanner_library_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "Saved Scans",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (savedCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF3B82F6)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = savedCount.coerceAtMost(99).toString(),
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // Live Alignment & Quality Guidance Pill
        val hintText = when {
            recapturePageNumber != null && !liveDetection.isDetected -> "Recapturing Page $recapturePageNumber · Align edges"
            liveGuidance.isWarning -> liveGuidance.message
            stabilityProgress >= 0.40f -> ScanAlignmentGuidance.HOLD_STEADY.message
            liveGuidance == ScanAlignmentGuidance.DUPLICATE_PAGE -> liveGuidance.message
            liveDetection.isDetected && scanMode == ScanMode.BOOK ->
                if (liveDetection.detectedPageCount >= 2) "2-page book spread detected · Ready" else "Book page detected · Ready"
            liveDetection.isDetected -> "${scanMode.displayName} detected · ${liveDetection.quality.grade.label}"
            else -> scanMode.shortHint
        }
        val pillBg = when {
            liveGuidance.isWarning -> Color(0xCC78350F)
            stabilityProgress >= 0.40f -> Color(0xCC065F46)
            else -> Color(0x990B101B)
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = pillBg,
            border = if (liveGuidance.isWarning) BorderStroke(0.8.dp, Color(0xFFF59E0B)) else null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 58.dp)
                .testTag("scanner_guidance_pill")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (liveGuidance.isWarning) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = Color(0xFFFDE68A),
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = hintText,
                    color = Color.White.copy(alpha = 0.95f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Bottom Scanner Dock: Mode Strip + Import / Capture / Multi-Page Review
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xCC06090F))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 10.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Mode Selector: Document | Book | Receipt | Multi-Page
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                ScanMode.entries.forEach { mode ->
                    val selected = mode == scanMode
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) Color(0xFF2563EB) else Color(0x28FFFFFF),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelectMode(mode) }
                            .testTag("scanner_mode_${mode.name.lowercase(Locale.US)}")
                    ) {
                        Text(
                            text = mode.displayName,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Bottom Action Row: Import | Scanner Shutter | Multi-Page Done/Review
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Import image from gallery/files
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onImportPhoto)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("scanner_import_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = "Import Image",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                    Text("Import", color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp)
                }

                // Scanner Capture Button with Auto-Capture progress ring
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clickable(enabled = !isBusy, onClick = onCapture)
                        .testTag("scanner_capture_button")
                ) {
                    if (stabilityProgress > 0.05f) {
                        CircularProgressIndicator(
                            progress = { stabilityProgress },
                            modifier = Modifier.size(72.dp),
                            color = Color(0xFF10B981),
                            trackColor = Color.White.copy(alpha = 0.25f),
                            strokeWidth = 3.5.dp
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .border(2.5.dp, Color.White, CircleShape)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DocumentScanner,
                            contentDescription = "Capture Scan",
                            tint = Color(0xFF0F172A),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Multi-page stack / Review CTA
                if (activePages.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF2563EB),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onOpenReview)
                            .testTag("scanner_review_done_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "Done (${activePages.size})",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Review pages",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.width(56.dp))
                }
            }
        }
    }
}

@Composable
private fun ScannerReviewStage(
    documentTitle: String,
    pages: List<ScannedPage>,
    selectedIndex: Int,
    isCroppingMode: Boolean,
    cropDraftQuad: DocumentQuad,
    showBeforeAfter: Boolean,
    showQualityDetails: Boolean,
    isBusy: Boolean,
    onBackToCapture: () -> Unit,
    onRenameClick: () -> Unit,
    onSavePdf: () -> Unit,
    onSharePdf: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onDeletePage: (Int) -> Unit,
    onAddMorePages: () -> Unit,
    onRecapturePage: () -> Unit,
    onToggleBeforeAfter: () -> Unit,
    onToggleQualityDetails: () -> Unit,
    onRestoreOriginal: () -> Unit,
    onToggleCrop: () -> Unit,
    onCropQuadChange: (DocumentQuad) -> Unit,
    onAutoFitCrop: () -> Unit,
    onRotate90: () -> Unit,
    onSelectFilter: (ScanFilterMode) -> Unit,
    onToggleBookDewarp: () -> Unit,
    onOpenOcr: () -> Unit
) {
    val c = CtecsTheme.colors
    val activePage = pages.getOrNull(selectedIndex)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilNotebookSurface(enabled = true, isDark = c.isDark)
                } else {
                    Modifier.background(c.background)
                }
            )
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("scanner_review_stage")
    ) {
        // Top Header: Back | Editable Document Title | Save PDF | Share
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onBackToCapture,
                modifier = Modifier.size(38.dp).testTag("scanner_review_back_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = c.textPrimary)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onRenameClick)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("scanner_title_rename_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = documentTitle,
                    color = c.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = Icons.Rounded.DriveFileRenameOutline,
                    contentDescription = "Rename",
                    tint = c.accent,
                    modifier = Modifier.size(15.dp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onSharePdf,
                    enabled = pages.isNotEmpty() && !isBusy,
                    modifier = Modifier.size(38.dp).testTag("scanner_share_pdf_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Share Searchable PDF", tint = c.textPrimary, modifier = Modifier.size(20.dp))
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = pages.isNotEmpty() && !isBusy, onClick = onSavePdf)
                        .testTag("scanner_save_pdf_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Text("Save PDF", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Main Preview Canvas (Processed, Interactive 4-Corner Crop, OR Before/After Split Comparison)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.surface),
            contentAlignment = Alignment.Center
        ) {
            if (activePage != null) {
                val rawBitmap = remember(activePage.rawImagePath) {
                    val f = File(activePage.rawImagePath)
                    if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                }
                val procBitmap = remember(activePage.processedImagePath) {
                    val f = File(activePage.processedImagePath)
                    if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                }
                val primaryBitmap = if (isCroppingMode) rawBitmap ?: procBitmap else procBitmap ?: rawBitmap

                if (primaryBitmap != null) {
                    val imgAspect = (primaryBitmap.width.toFloat() / primaryBitmap.height.toFloat().coerceAtLeast(1f))
                        .coerceIn(0.4f, 2.2f)
                    Box(
                        modifier = Modifier
                            .aspectRatio(imgAspect)
                            .fillMaxSize()
                    ) {
                        if (showBeforeAfter && !isCroppingMode && (rawBitmap != null || procBitmap != null)) {
                            BeforeAfterComparisonPreview(
                                beforeBitmap = rawBitmap ?: procBitmap!!,
                                afterBitmap = procBitmap ?: rawBitmap!!
                            )
                        } else {
                            Image(
                                bitmap = primaryBitmap.asImageBitmap(),
                                contentDescription = "Scanned page ${selectedIndex + 1}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (isCroppingMode) {
                                InteractiveCropQuadOverlay(
                                    quad = cropDraftQuad,
                                    onQuadChange = onCropQuadChange
                                )
                            }
                        }
                    }
                }

                // Top-left Page badge
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xAA0B101B),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "Page ${selectedIndex + 1} / ${pages.size}" +
                            if (activePage.bookDewarpEnabled) " · Book Flattened" else "",
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                // Top-right Scan Quality Indicator Badge & Breakdown
                if (!isCroppingMode) {
                    ScanQualityIndicatorChip(
                        quality = activePage.qualityMetrics,
                        expanded = showQualityDetails,
                        onToggleExpand = onToggleQualityDetails,
                        onRecapture = onRecapturePage,
                        onRestoreOriginal = onRestoreOriginal,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )
                }

                // Bottom-left Before / After Toggle + Unclear Recapture quick pill
                if (!isCroppingMode) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (showBeforeAfter) c.accent else Color(0xBA0B101B),
                            border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onToggleBeforeAfter)
                                .testTag("scanner_before_after_toggle")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Compare,
                                    contentDescription = "Before and After comparison",
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (showBeforeAfter) "Comparing" else "Before / After",
                                    color = Color.White,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (activePage.qualityMetrics.needsRecapture && !showBeforeAfter) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xD9B45309),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onRecapturePage)
                                    .testTag("scanner_recapture_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "Unclear · Recapture",
                                        color = Color.White,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                if (isCroppingMode) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xCC0F172A),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onAutoFitCrop)
                        ) {
                            Text(
                                text = "Auto Edges",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onToggleCrop)
                                .testTag("scanner_apply_crop_button")
                        ) {
                            Text(
                                text = "Apply Crop",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            } else {
                Text("No pages scanned yet", color = c.textSecondary, fontSize = 13.sp)
            }
        }

        // Filter Strip: Auto | Clean | Gray | B&W | Original
        if (activePage != null && !isCroppingMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ScanFilterMode.entries.forEach { filter ->
                    val isSel = activePage.filterMode == filter
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSel) c.accent.copy(alpha = if (c.isDark) 0.25f else 0.14f) else c.surface,
                        border = BorderStroke(
                            width = if (isSel) 1.dp else 0.5.dp,
                            color = if (isSel) c.accent else c.subtleSeparator
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isBusy) { onSelectFilter(filter) }
                            .testTag("scanner_filter_${filter.name.lowercase(Locale.US)}")
                    ) {
                        Text(
                            text = filter.displayName,
                            color = if (isSel) c.accent else c.textSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // Multi-Page Thumbnail Strip with Reorder Left/Right + Add Page + Delete Page
        if (pages.isNotEmpty() && !isCroppingMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(end = 6.dp)
                ) {
                    itemsIndexed(pages, key = { _, p -> p.id }) { idx, page ->
                        val isSel = idx == selectedIndex
                        Box(
                            modifier = Modifier
                                .size(width = 44.dp, height = 56.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    width = if (isSel) 2.dp else 0.6.dp,
                                    color = if (isSel) c.accent else c.subtleSeparator,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { onSelectPage(idx) }
                                .testTag("scanner_page_thumb_$idx")
                        ) {
                            AsyncImage(
                                model = File(page.processedImagePath),
                                contentDescription = "Page ${idx + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .background(Color(0xBB000000), RoundedCornerShape(topStart = 5.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text("${idx + 1}", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    item(key = "add_page_btn") {
                        Box(
                            modifier = Modifier
                                .size(width = 44.dp, height = 56.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.surface)
                                .border(1.dp, c.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .clickable(onClick = onAddMorePages)
                                .testTag("scanner_add_page_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add Page", tint = c.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Quick Reorder Controls for Multi-Page Documents
                if (pages.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = { onMovePage(selectedIndex, selectedIndex - 1) },
                            enabled = selectedIndex > 0,
                            modifier = Modifier.size(32.dp).testTag("scanner_move_left_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = "Move page earlier",
                                tint = if (selectedIndex > 0) c.textPrimary else c.textMuted
                            )
                        }
                        IconButton(
                            onClick = { onMovePage(selectedIndex, selectedIndex + 1) },
                            enabled = selectedIndex < pages.lastIndex,
                            modifier = Modifier.size(32.dp).testTag("scanner_move_right_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Move page later",
                                tint = if (selectedIndex < pages.lastIndex) c.textPrimary else c.textMuted
                            )
                        }
                    }
                }
            }
        }

        // Bottom Compact Tool Bar: Crop | Rotate | Flatten | OCR | Recapture | Delete
        if (activePage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScannerToolAction(
                    icon = Icons.Rounded.Crop,
                    label = if (isCroppingMode) "Done" else "Crop",
                    isActive = isCroppingMode,
                    tag = "scanner_tool_crop",
                    onClick = onToggleCrop
                )
                ScannerToolAction(
                    icon = Icons.Rounded.RotateRight,
                    label = "Rotate",
                    isActive = false,
                    tag = "scanner_tool_rotate",
                    onClick = onRotate90
                )
                ScannerToolAction(
                    icon = Icons.AutoMirrored.Rounded.MenuBook,
                    label = "Flatten",
                    isActive = activePage.bookDewarpEnabled,
                    tag = "scanner_tool_flatten",
                    onClick = onToggleBookDewarp
                )
                ScannerToolAction(
                    icon = Icons.Rounded.TextFields,
                    label = "OCR",
                    isActive = activePage.ocrText.isNotBlank(),
                    tag = "scanner_tool_ocr",
                    onClick = onOpenOcr
                )
                ScannerToolAction(
                    icon = Icons.Rounded.CameraAlt,
                    label = "Retake",
                    isActive = activePage.qualityMetrics.needsRecapture,
                    tag = "scanner_tool_recapture",
                    onClick = onRecapturePage
                )
                ScannerToolAction(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "Delete",
                    isActive = false,
                    tintOverride = c.error,
                    tag = "scanner_tool_delete",
                    onClick = { onDeletePage(selectedIndex) }
                )
            }
        }
    }
}

@Composable
private fun ScannerToolAction(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    tag: String,
    tintOverride: Color? = null,
    onClick: () -> Unit
) {
    val c = CtecsTheme.colors
    val tint = tintOverride ?: if (isActive) c.accent else c.textPrimary
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag(tag)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 10.5.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun ScannerLibraryStage(
    documents: List<ScannedDocument>,
    onBack: () -> Unit,
    onNewScan: () -> Unit,
    onOpenDocument: (ScannedDocument) -> Unit,
    onRenameDocument: (ScannedDocument) -> Unit,
    onShareDocument: (ScannedDocument) -> Unit,
    onDeleteDocument: (ScannedDocument) -> Unit
) {
    val c = CtecsTheme.colors
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilNotebookSurface(enabled = true, isDark = c.isDark)
                } else {
                    Modifier.background(c.background)
                }
            )
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("scanner_library_stage")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = c.textPrimary)
                }
                Text(
                    text = "Scanned Documents",
                    color = c.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onNewScan)
                    .testTag("scanner_library_new_scan")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text("New Scan", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (documents.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(44.dp)
                    )
                    Text("No scanned documents yet", color = c.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Scan documents, books, or receipts as searchable PDFs", color = c.textMuted, fontSize = 11.5.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(documents, key = { it.id }) { doc ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenDocument(doc) }
                            .testTag("scanner_saved_doc_${doc.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val coverPath = doc.pages.firstOrNull()?.processedImagePath
                            Box(
                                modifier = Modifier
                                    .size(width = 46.dp, height = 58.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(c.secondarySurface),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!coverPath.isNullOrBlank() && File(coverPath).exists()) {
                                    AsyncImage(
                                        model = File(coverPath),
                                        contentDescription = doc.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = c.accent, modifier = Modifier.size(22.dp))
                                }
                            }

                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = doc.title,
                                    color = c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${doc.pageCount} page${if (doc.pageCount == 1) "" else "s"} · ${doc.mode.displayName} · Searchable PDF",
                                    color = c.accent,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = dateFmt.format(Date(doc.updatedAtMs)),
                                    color = c.textMuted,
                                    fontSize = 10.sp
                                )
                            }

                            Row {
                                IconButton(onClick = { onRenameDocument(doc) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = "Rename", tint = c.textSecondary, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onShareDocument(doc) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share PDF", tint = c.accent, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onDeleteDocument(doc) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = c.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun imageProxyToUprightBitmap(image: ImageProxy): Bitmap? {
    return try {
        val raw = image.toBitmap()
        val rot = image.imageInfo.rotationDegrees
        if (rot == 0) {
            raw
        } else {
            val matrix = Matrix().apply { postRotate(rot.toFloat()) }
            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (rotated !== raw) raw.recycle()
            rotated
        }
    } catch (_: Exception) {
        null
    }
}
