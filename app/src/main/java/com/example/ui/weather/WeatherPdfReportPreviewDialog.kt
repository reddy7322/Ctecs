package com.example.ui.weather

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val PDF_PAGE_LABELS = listOf(
    "1. Cover",
    "2. Current & Hourly",
    "3. Daily & Rain",
    "4. Site Advisory",
    "5. Weather Charts",
    "6. Project & Summary"
)

/**
 * Document preview & export dialog for the Official Multi-Page A4 CTECS PDF Weather Report.
 *
 * - Runs the shared [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline with staged progress.
 * - Generates and validates the complete A4 PDF with embedded site photographs off the main thread.
 * - Renders preview pages directly from the actual generated PDF via native Android [PdfRenderer].
 * - Provides per-photo recovery (Retry, Remove Failed Photo, Edit Photos, Continue Without Photos)
 *   without discarding healthy photographs or captions.
 */
@Composable
fun WeatherPdfReportPreviewDialog(
    snapshot: WeatherReportSnapshot,
    onDismiss: () -> Unit,
    sitePhotos: List<WeatherSitePhoto> = emptyList(),
    onEditPhotos: ((List<WeatherSitePhoto>) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeSitePhotos by remember(snapshot, sitePhotos) { mutableStateOf(sitePhotos) }
    var retryCounter by remember { mutableIntStateOf(0) }
    var currentStage by remember { mutableStateOf(WeatherExportStage.GENERATING_REPORT) }
    var generatedReport by remember { mutableStateOf<GeneratedWeatherPdfReport?>(null) }
    var failedPhotos by remember { mutableStateOf<List<FailedSitePhoto>>(emptyList()) }
    var activePageIndex by remember { mutableIntStateOf(0) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isGenerating by remember { mutableStateOf(true) }
    var isExporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    // 1. Run shared photo preparation + official A4 PDF generation & validation + Page 1 preview off main thread
    LaunchedEffect(snapshot, activeSitePhotos, retryCounter) {
        isGenerating = true
        errorMessage = null
        failedPhotos = emptyList()
        statusBanner = null
        activePageIndex = 0
        zoomScale = 1f
        panX = 0f
        panY = 0f
        currentStage = if (activeSitePhotos.isNotEmpty()) {
            WeatherExportStage.PREPARING_PHOTOGRAPHS
        } else {
            WeatherExportStage.GENERATING_REPORT
        }

        val updateStageOnMain: (WeatherExportStage) -> Unit = { stage ->
            scope.launch(Dispatchers.Main.immediate) {
                currentStage = stage
            }
        }

        val outcome = withContext(Dispatchers.Default) {
            var prepResult: SitePhotoPreparationResult? = null
            try {
                if (activeSitePhotos.isNotEmpty()) {
                    val prep = WeatherSitePhotoProcessor.preparePhotosForExport(
                        context = context,
                        photos = activeSitePhotos,
                        maxLongEdgePx = 1600,
                        onStageChange = updateStageOnMain
                    )
                    prepResult = prep
                    if (prep.failed.isNotEmpty()) {
                        WeatherSitePhotoProcessor.cleanupPreparedFiles(prep.prepared)
                        return@withContext PdfGenerationOutcome(failed = prep.failed)
                    }
                }

                val model = WeatherReportDataBuilder.build(snapshot)
                val report = WeatherPdfReportGenerator.generatePdfReportFromPrepared(
                    context = context,
                    model = model,
                    preparedPhotos = prepResult?.prepared.orEmpty(),
                    onStageChange = updateStageOnMain
                )
                updateStageOnMain(WeatherExportStage.OPENING_PREVIEW)
                val initialPageBitmap = renderPdfPageForPreview(
                    context = context,
                    pdfFile = report.file,
                    model = report.model,
                    sitePhotos = report.sitePhotos,
                    pageIndex = 0
                )
                PdfGenerationOutcome(report = report, initialPreview = initialPageBitmap)
            } catch (t: Throwable) {
                PdfGenerationOutcome(
                    error = t.message?.takeIf { it.isNotBlank() }
                        ?: "Unable to generate Official PDF Weather Report."
                )
            } finally {
                prepResult?.let { WeatherSitePhotoProcessor.cleanupPreparedFiles(it.prepared) }
            }
        }

        isGenerating = false
        if (outcome.failed.isNotEmpty()) {
            generatedReport = null
            failedPhotos = outcome.failed
        } else if (outcome.report != null) {
            val oldBmp = previewBitmap
            generatedReport = outcome.report
            previewBitmap = outcome.initialPreview
            if (oldBmp != null && oldBmp != outcome.initialPreview && !oldBmp.isRecycled) {
                runCatching { oldBmp.recycle() }
            }
        } else {
            generatedReport = null
            errorMessage = outcome.error ?: "Unable to generate Official PDF Weather Report."
        }
    }

    // 2. Render subsequent page preview bitmaps directly from the actual generated PDF file on page switch
    LaunchedEffect(generatedReport, activePageIndex) {
        val report = generatedReport ?: return@LaunchedEffect
        if (activePageIndex == 0 && previewBitmap != null && previewBitmap?.isRecycled == false) {
            return@LaunchedEffect
        }
        zoomScale = 1f
        panX = 0f
        panY = 0f
        val rendered = withContext(Dispatchers.Default) {
            renderPdfPageForPreview(context, report.file, report.model, report.sitePhotos, activePageIndex)
        }
        val oldBmp = previewBitmap
        previewBitmap = rendered
        if (oldBmp != null && oldBmp != rendered && !oldBmp.isRecycled) {
            runCatching { oldBmp.recycle() }
        }
    }

    // Clean up last preview bitmap when leaving composition
    val currentBmpRef = previewBitmap
    DisposableEffect(currentBmpRef) {
        onDispose {
            if (currentBmpRef != null && !currentBmpRef.isRecycled) {
                runCatching { currentBmpRef.recycle() }
            }
        }
    }

    // Android Storage Access Framework (SAF) launcher for Save PDF
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destinationUri ->
        val report = generatedReport ?: return@rememberLauncherForActivityResult
        if (destinationUri == null) return@rememberLauncherForActivityResult
        isExporting = true
        statusBanner = null
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                WeatherReportFileHelper.copyFileToUri(context, report.file, destinationUri)
            }
            isExporting = false
            statusBanner = if (saved) {
                false to "Saved official PDF report (${report.pageCount} A4 pages)."
            } else {
                true to "Failed to save PDF. Please check storage space or select another folder."
            }
        }
    }

    val fileName = remember(generatedReport, snapshot) {
        generatedReport?.file?.name ?: WeatherReportFileHelper.generatePdfFilename(
            projectName = snapshot.activeProjectName.ifBlank { snapshot.liveHighwayLocation.roadOrProjectName },
            generatedAtMs = snapshot.generatedAtMs
        )
    }

    val fileSizeLabel = remember(generatedReport) {
        val bytes = generatedReport?.fileSizeBytes ?: 0L
        when {
            bytes <= 0L -> ""
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xDC02050A))
                .padding(horizontal = 12.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val pdfColors = com.example.ui.theme.CtecsTheme.colors
            val pdfShape = RoundedCornerShape(if (pdfColors.isPencilArt) 8.dp else 20.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .clip(pdfShape)
                    .background(if (pdfColors.isPencilArt) pdfColors.surface else Color(0xFF070D18))
                    .border(1.dp, if (pdfColors.isPencilArt) pdfColors.outline else Color(0xFF1E3252), pdfShape)
                    .padding(14.dp)
                    .testTag("weather_pdf_preview_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF1D4ED8))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PictureAsPdf,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = "A4 PDF",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Text(
                                text = "Official Weather Report",
                                color = Color(0xFFF8FAFC),
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = fileName,
                            color = Color(0xFF94A3B8),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("weather_pdf_filename")
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (previewBitmap != null && failedPhotos.isEmpty()) {
                            IconButton(
                                onClick = {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        zoomScale = 2.0f
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = if (zoomScale > 1.05f) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                                    contentDescription = if (zoomScale > 1.05f) "Reset PDF zoom" else "Zoom PDF page",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("weather_pdf_header_close")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close PDF preview",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                // Report Details & Page Count Summary Strip
                generatedReport?.let { rep ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0D1729))
                            .border(1.dp, Color(0xFF1B2E4C), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rep.model.projectInfo.projectName.takeIf { it != "N/A" }
                                    ?: rep.model.projectInfo.locationName,
                                color = Color(0xFFF8FAFC),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val photoNote = if (rep.embeddedPhotoCount > 0) {
                                "  •  ${rep.embeddedPhotoCount} Photo${if (rep.embeddedPhotoCount == 1) "" else "s"} Embedded"
                            } else ""
                            Text(
                                text = "${rep.model.reportId}  •  ${rep.model.projectInfo.reportDateTimeText}$photoNote",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF132A4F))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            val meta = if (fileSizeLabel.isNotBlank()) {
                                "${rep.pageCount} Pages · $fileSizeLabel"
                            } else {
                                "${rep.pageCount} Pages"
                            }
                            Text(
                                text = meta,
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("weather_pdf_page_count_badge")
                            )
                        }
                    }

                    // Page Selector Chips
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items((0 until rep.pageCount).toList()) { idx ->
                            val selected = idx == activePageIndex
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Color(0xFF1D4ED8) else Color(0xFF0E1728))
                                    .border(
                                        1.dp,
                                        if (selected) Color(0xFF60A5FA) else Color(0xFF1E2F4D),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { activePageIndex = idx }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("weather_pdf_page_tab_$idx")
                            ) {
                                val pageLabel = PDF_PAGE_LABELS.getOrElse(idx) {
                                    val photoPageNum = idx - WeatherPdfReportGenerator.TOTAL_PAGES + 1
                                    if (photoPageNum == 1) {
                                        "${idx + 1}. Site Photos"
                                    } else {
                                        "${idx + 1}. Site Photos ($photoPageNum)"
                                    }
                                }
                                Text(
                                    text = pageLabel,
                                    color = if (selected) Color.White else Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // A4 Document Preview Frame / Per-Photo Failure Recovery Panel
                if (failedPhotos.isNotEmpty()) {
                    SitePhotoFailureRecoveryPanel(
                        exportLabel = "PDF Report",
                        totalSelectedCount = activeSitePhotos.size,
                        failedPhotos = failedPhotos,
                        onRetry = { retryCounter++ },
                        onRemoveFailedPhotos = {
                            val failedIds = failedPhotos.map { it.photo.id }.toSet()
                            activeSitePhotos = activeSitePhotos.filterNot { it.id in failedIds }
                        },
                        onEditPhotos = onEditPhotos?.let { callback -> { callback(activeSitePhotos) } },
                        onContinueWithoutPhotos = { activeSitePhotos = emptyList() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 160.dp, max = 440.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0E1524))
                            .border(1.dp, Color(0xFF1E3252), RoundedCornerShape(14.dp))
                            .clipToBounds()
                            .pointerInput(activePageIndex) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (zoomScale * zoom).coerceIn(1f, 3.2f)
                                    zoomScale = nextScale
                                    if (nextScale <= 1.02f) {
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        val maxX = size.width * (nextScale - 1f) * 0.5f
                                        val maxY = size.height * (nextScale - 1f) * 0.5f
                                        panX = (panX + pan.x).coerceIn(-maxX, maxX)
                                        panY = (panY + pan.y).coerceIn(-maxY, maxY)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = previewBitmap
                        when {
                            errorMessage != null -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(20.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = Color(0xFFEF4444),
                                        modifier = Modifier.size(30.dp)
                                    )
                                    Text(
                                        text = errorMessage ?: "Unable to generate PDF report.",
                                        color = Color(0xFFFCA5A5),
                                        fontSize = 13.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { retryCounter++ },
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF38BDF8))
                                        ) {
                                            Text("Retry", fontSize = 12.sp)
                                        }
                                        if (activeSitePhotos.isNotEmpty()) {
                                            Button(
                                                onClick = { activeSitePhotos = emptyList() },
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                                            ) {
                                                Text("Continue Without Photos", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }

                            isGenerating || bmp == null || bmp.isRecycled -> {
                                val expectedPages = WeatherPdfReportGenerator.computeTotalPages(activeSitePhotos)
                                ExportProcessingStatusView(
                                    stage = currentStage,
                                    selectedPhotoCount = activeSitePhotos.size,
                                    exportTargetLabel = "Official $expectedPages-page A4 PDF Report"
                                )
                            }

                            else -> {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "PDF Weather Report Page ${activePageIndex + 1}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(vertical = 8.dp, horizontal = 10.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .graphicsLayer(
                                            scaleX = zoomScale,
                                            scaleY = zoomScale,
                                            translationX = panX,
                                            translationY = panY
                                        )
                                        .testTag("weather_pdf_preview_image")
                                )

                                // Prev / Next Floating Controls
                                val total = generatedReport?.pageCount ?: WeatherPdfReportGenerator.TOTAL_PAGES
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 8.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xCC040812))
                                        .border(0.75.dp, Color(0xFF284166), RoundedCornerShape(20.dp))
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    IconButton(
                                        onClick = { if (activePageIndex > 0) activePageIndex-- },
                                        enabled = activePageIndex > 0,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                            contentDescription = "Previous page",
                                            tint = if (activePageIndex > 0) Color.White else Color(0xFF475569),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Text(
                                        text = "Page ${activePageIndex + 1} / $total",
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    IconButton(
                                        onClick = { if (activePageIndex < total - 1) activePageIndex++ },
                                        enabled = activePageIndex < total - 1,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = "Next page",
                                            tint = if (activePageIndex < total - 1) Color.White else Color(0xFF475569),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Inline Status Feedback Banner
                statusBanner?.let { (isErr, msg) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isErr) Color(0xFF38151A) else Color(0xFF103122))
                            .border(
                                1.dp,
                                if (isErr) Color(0xFFEF4444) else Color(0xFF22C55E),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("weather_pdf_status_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isErr) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (isErr) Color(0xFFEF4444) else Color(0xFF22C55E),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = msg,
                            color = Color(0xFFF8FAFC),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Action Bar: Share PDF, Save PDF (SAF), Close — enabled strictly after generation & validation
                val canExport = generatedReport != null && !isGenerating && !isExporting &&
                    errorMessage == null && failedPhotos.isEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val rep = generatedReport ?: return@Button
                            if (isExporting) return@Button
                            isExporting = true
                            statusBanner = null
                            scope.launch {
                                val res = runCatching {
                                    val intent = WeatherReportFileHelper.buildPdfShareIntent(
                                        context = context,
                                        pdfFile = rep.file,
                                        model = rep.model
                                    ) ?: error("PDF file unavailable for sharing.")
                                    context.startActivity(intent)
                                }
                                isExporting = false
                                res.onFailure {
                                    statusBanner = true to "Unable to open Android Share Sheet."
                                }
                            }
                        },
                        enabled = canExport,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF1A2D4A),
                            disabledContentColor = Color(0xFF64748B)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(44.dp)
                            .testTag("weather_pdf_share_action")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Share PDF",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (!isExporting) savePdfLauncher.launch(fileName)
                        },
                        enabled = canExport,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF2A4A7A)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFF0E1B30),
                            contentColor = Color(0xFF38BDF8),
                            disabledContentColor = Color(0xFF64748B)
                        ),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(44.dp)
                            .testTag("weather_pdf_save_action")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Save PDF",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF26354F)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFF0B1220),
                            contentColor = Color(0xFFCBD5E1)
                        ),
                        modifier = Modifier
                            .weight(0.85f)
                            .height(44.dp)
                            .testTag("weather_pdf_close_action")
                    ) {
                        Text(
                            text = "Close",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private data class PdfGenerationOutcome(
    val report: GeneratedWeatherPdfReport? = null,
    val initialPreview: Bitmap? = null,
    val failed: List<FailedSitePhoto> = emptyList(),
    val error: String? = null
)

/**
 * Renders a crisp page bitmap from the actual generated PDF using Android's native [PdfRenderer],
 * falling back cleanly to direct vector rendering if native PdfRenderer is unavailable (e.g. Robolectric).
 */
private fun renderPdfPageForPreview(
    context: android.content.Context,
    pdfFile: File,
    model: WeatherReportDataModel,
    sitePhotos: List<WeatherSitePhoto>,
    pageIndex: Int
): Bitmap {
    val nativeResult = runCatching {
        if (!pdfFile.exists() || pdfFile.length() <= 0L) return@runCatching null
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
                renderer.openPage(pageIndex).use { page ->
                    val width = 1080
                    val height = ((page.height.toFloat() / page.width.toFloat()) * width).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }
    }.getOrNull()

    return nativeResult ?: WeatherPdfReportGenerator.renderPreviewPageBitmap(
        model = model,
        pageIndex = pageIndex,
        context = context,
        sitePhotos = sitePhotos
    )
}
