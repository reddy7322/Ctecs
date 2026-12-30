package com.example.ui.weather

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import java.util.TimeZone

private data class RenderedWeatherReportState(
    val model: WeatherReportDataModel,
    val pngFiles: List<File>,
    val previewBitmaps: List<Bitmap>,
    val embeddedPhotoCount: Int,
    val timeZone: TimeZone
)

/**
 * Preview & export dialog for the CTECS Minimalist Weather Summary Screenshot.
 *
 * - Runs the shared [WeatherSitePhotoProcessor.preparePhotosForExport] pipeline with staged progress.
 * - Generates and validates the actual high-resolution PNG file(s) before opening preview.
 * - Displays per-photo recovery actions (Retry, Remove Failed Photo, Edit Photos, Continue Without Photos)
 *   if any individual photograph fails access or decoding, without discarding healthy photographs.
 * - Shares and saves the exact validated PNG file(s) via Android Share Sheet and SAF.
 */
@Composable
fun WeatherReportShareDialog(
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
    var isGenerating by remember { mutableStateOf(true) }
    var reportState by remember { mutableStateOf<RenderedWeatherReportState?>(null) }
    var failedPhotos by remember { mutableStateOf<List<FailedSitePhoto>>(emptyList()) }
    var renderError by remember { mutableStateOf<String?>(null) }
    var selectedPageIndex by remember { mutableIntStateOf(0) }
    var isExporting by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) } // isError to message

    // Interactive zoom state for inspecting forecast & site photograph details
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    // Run shared photo preparation + actual PNG generation & validation off the main thread
    LaunchedEffect(snapshot, activeSitePhotos, retryCounter) {
        isGenerating = true
        renderError = null
        failedPhotos = emptyList()
        statusBanner = null
        selectedPageIndex = 0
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
                        maxLongEdgePx = 1500,
                        onStageChange = updateStageOnMain
                    )
                    prepResult = prep
                    if (prep.failed.isNotEmpty()) {
                        WeatherSitePhotoProcessor.cleanupPreparedFiles(prep.prepared)
                        return@withContext Triple<RenderedWeatherReportState?, List<FailedSitePhoto>, String?>(
                            null,
                            prep.failed,
                            null
                        )
                    }
                }

                val model = WeatherReportDataBuilder.build(snapshot)
                val generated = WeatherReportImageRenderer.generateAndValidateScreenshotFiles(
                    context = context,
                    model = model,
                    preparedPhotos = prepResult?.prepared.orEmpty(),
                    onStageChange = updateStageOnMain
                )

                updateStageOnMain(WeatherExportStage.OPENING_PREVIEW)
                val previews = generated.pngFiles.map { pngFile ->
                    BitmapFactory.decodeFile(pngFile.absolutePath)
                        ?: throw IllegalStateException("Validated PNG could not be opened for preview.")
                }

                Triple(
                    RenderedWeatherReportState(
                        model = generated.model,
                        pngFiles = generated.pngFiles,
                        previewBitmaps = previews,
                        embeddedPhotoCount = generated.embeddedPhotoCount,
                        timeZone = generated.timeZone
                    ),
                    emptyList(),
                    null
                )
            } catch (t: Throwable) {
                Triple(
                    null,
                    emptyList(),
                    t.message?.takeIf { it.isNotBlank() } ?: "Unable to generate weather summary screenshot."
                )
            } finally {
                prepResult?.let { WeatherSitePhotoProcessor.cleanupPreparedFiles(it.prepared) }
            }
        }

        isGenerating = false
        val (rendered, failed, err) = outcome
        if (failed.isNotEmpty()) {
            reportState = null
            failedPhotos = failed
        } else if (rendered != null) {
            reportState = rendered
        } else {
            reportState = null
            renderError = err ?: "Unable to generate weather summary screenshot."
        }
    }

    // Recycle preview bitmaps cleanly when state changes or dialog leaves composition
    val latestReportState = reportState
    DisposableEffect(latestReportState) {
        onDispose {
            latestReportState?.previewBitmaps?.forEach { bmp ->
                if (!bmp.isRecycled) {
                    runCatching { bmp.recycle() }
                }
            }
        }
    }

    // Android Storage Access Framework (SAF) launcher — copies the ACTUAL validated PNG file
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { destinationUri ->
        val state = reportState ?: return@rememberLauncherForActivityResult
        if (destinationUri == null) return@rememberLauncherForActivityResult
        val pngFile = state.pngFiles.getOrNull(selectedPageIndex) ?: return@rememberLauncherForActivityResult
        isExporting = true
        statusBanner = null
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                WeatherReportFileHelper.copyFileToUri(context, pngFile, destinationUri)
            }
            isExporting = false
            statusBanner = if (saved) {
                val pageNote = if (state.pngFiles.size > 1) {
                    " (Page ${selectedPageIndex + 1} of ${state.pngFiles.size})"
                } else ""
                false to "Saved weather report PNG$pageNote."
            } else {
                true to "Failed to save image. Please check available storage or select another folder."
            }
        }
    }

    val activeFileName = remember(reportState, selectedPageIndex) {
        val state = reportState
        state?.pngFiles?.getOrNull(selectedPageIndex)?.name
            ?: WeatherReportFileHelper.generateFilename(snapshot.generatedAtMs)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD902050A))
                .padding(horizontal = 12.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            val shareColors = com.example.ui.theme.CtecsTheme.colors
            val shareShape = RoundedCornerShape(if (shareColors.isPencilArt) 8.dp else 20.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 980.dp)
                    .clip(shareShape)
                    .background(if (shareColors.isPencilArt) shareColors.surface else Color(0xFF070D18))
                    .border(1.dp, if (shareColors.isPencilArt) shareColors.outline else Color(0xFF1E3252), shareShape)
                    .padding(14.dp)
                    .testTag("weather_report_preview_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Top Header Bar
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
                                    .background(Color(0xFF2589FF))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "CTECS",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "Weather Summary Preview",
                                color = Color(0xFFF8FAFC),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = activeFileName,
                            color = Color(0xFF94A3B8),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("weather_report_filename")
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (reportState != null) {
                            IconButton(
                                onClick = {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        zoomScale = 2.1f
                                    }
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (zoomScale > 1.05f) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                                    contentDescription = if (zoomScale > 1.05f) "Reset preview zoom" else "Zoom preview",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("weather_report_header_close")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close report preview",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Multi-Page Switcher (only displayed when 2+ coordinated PNGs are generated)
                val pages = reportState?.previewBitmaps.orEmpty()
                if (pages.size > 1) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(pages.indices.toList()) { idx ->
                            val selected = idx == selectedPageIndex
                            val tabLabel = when {
                                idx == 0 -> "Page 1: Weather Summary"
                                pages.size == 2 -> "Page 2: Site Photos"
                                else -> "Page ${idx + 1}: Site Photos"
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(0xFF14315C) else Color(0xFF0E1728))
                                    .border(
                                        1.dp,
                                        if (selected) Color(0xFF38BDF8) else Color(0xFF1F304D),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        selectedPageIndex = idx
                                        zoomScale = 1f
                                        panX = 0f
                                        panY = 0f
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                                    .testTag("weather_report_page_tab_$idx"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tabLabel,
                                    color = if (selected) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // High-Resolution Landscape Report Preview / Processing / Per-Photo Recovery Area
                val currentBitmap = pages.getOrNull(selectedPageIndex)
                val previewRatio = if (currentBitmap != null && !currentBitmap.isRecycled && currentBitmap.height > 0) {
                    (currentBitmap.width.toFloat() / currentBitmap.height.toFloat()).coerceIn(1.1f, 2.0f)
                } else {
                    16f / 9f
                }

                if (failedPhotos.isNotEmpty()) {
                    SitePhotoFailureRecoveryPanel(
                        exportLabel = "Screenshot",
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
                            .heightIn(min = 160.dp, max = 420.dp)
                            .aspectRatio(previewRatio, matchHeightConstraintsFirst = false)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF03060C))
                            .border(1.dp, Color(0xFF1E3252), RoundedCornerShape(14.dp))
                            .clipToBounds()
                            .pointerInput(selectedPageIndex) {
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
                        when {
                            renderError != null -> {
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
                                        text = renderError ?: "Error generating report",
                                        color = Color(0xFFFCA5A5),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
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
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2589FF))
                                            ) {
                                                Text("Continue Without Photos", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }

                            isGenerating || currentBitmap == null || currentBitmap.isRecycled -> {
                                ExportProcessingStatusView(
                                    stage = currentStage,
                                    selectedPhotoCount = activeSitePhotos.size,
                                    exportTargetLabel = "Weather Summary PNG"
                                )
                            }

                            else -> {
                                Image(
                                    bitmap = currentBitmap.asImageBitmap(),
                                    contentDescription = "Weather Report Page ${selectedPageIndex + 1} Preview",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer(
                                            scaleX = zoomScale,
                                            scaleY = zoomScale,
                                            translationX = panX,
                                            translationY = panY
                                        )
                                        .testTag("weather_report_preview_image")
                                )

                                // Resolution & validated photo badge
                                val photoNote = reportState?.embeddedPhotoCount?.takeIf { it > 0 }?.let {
                                    " · $it Photo${if (it == 1) "" else "s"}"
                                }.orEmpty()
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(8.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xB804070D))
                                        .border(0.75.dp, Color(0xFF263F66), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "${currentBitmap.width}×${currentBitmap.height} PNG$photoNote · Verified",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Inline Export Status Feedback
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
                            .testTag("weather_report_status_banner"),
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

                // Action Bar: Share, Save Image (SAF), Close — enabled strictly after generation & validation
                val canExport = reportState != null && !isGenerating && !isExporting &&
                    renderError == null && failedPhotos.isEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val state = reportState ?: return@Button
                            if (isExporting) return@Button
                            isExporting = true
                            statusBanner = null
                            scope.launch {
                                val shareResult = runCatching {
                                    val intent = WeatherReportFileHelper.buildShareIntent(
                                        context = context,
                                        files = state.pngFiles,
                                        model = state.model
                                    ) ?: error("Validated PNG file(s) unavailable for sharing.")
                                    context.startActivity(intent)
                                }
                                isExporting = false
                                shareResult.onFailure {
                                    statusBanner = true to "Unable to open Android Share Sheet."
                                }
                            }
                        },
                        enabled = canExport,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2589FF),
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF1A2D4A),
                            disabledContentColor = Color(0xFF64748B)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(44.dp)
                            .testTag("weather_report_share_action")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (pages.size > 1) "Share (${pages.size})" else "Share",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (!isExporting) saveDocumentLauncher.launch(activeFileName)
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
                            .testTag("weather_report_save_action")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Save",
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
                            .testTag("weather_report_close_action")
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

/**
 * Shared staged processing indicator used by both Weather Screenshot and Official PDF Report dialogs.
 */
@Composable
internal fun ExportProcessingStatusView(
    stage: WeatherExportStage,
    selectedPhotoCount: Int,
    exportTargetLabel: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp),
        modifier = Modifier
            .padding(20.dp)
            .testTag("weather_export_processing_indicator")
    ) {
        CircularProgressIndicator(
            color = Color(0xFF38BDF8),
            strokeWidth = 2.6.dp,
            modifier = Modifier.size(30.dp)
        )
        Text(
            text = stage.label,
            color = Color(0xFFF8FAFC),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        val detail = if (selectedPhotoCount > 0) {
            "$exportTargetLabel  •  $selectedPhotoCount site photo${if (selectedPhotoCount == 1) "" else "s"} selected"
        } else {
            exportTargetLabel
        }
        Text(
            text = detail,
            color = Color(0xFF94A3B8),
            fontSize = 11.5.sp
        )
    }
}

/**
 * Shared per-photo error recovery panel used by BOTH Weather Screenshot and Official PDF Report
 * workflows.
 *
 * Identifies each failed photograph individually (photo #, filename/label, thumbnail if available,
 * and concrete error reason) and gives clear user-controlled choices:
 * - Retry
 * - Remove Failed Photo (preserves all remaining healthy photos & captions)
 * - Edit Photos (returns to photo list with selections & captions intact)
 * - Continue Without Photos (explicit opt-in only)
 */
@Composable
internal fun SitePhotoFailureRecoveryPanel(
    exportLabel: String,
    totalSelectedCount: Int,
    failedPhotos: List<FailedSitePhoto>,
    onRetry: () -> Unit,
    onRemoveFailedPhotos: () -> Unit,
    onEditPhotos: (() -> Unit)?,
    onContinueWithoutPhotos: () -> Unit,
    modifier: Modifier = Modifier
) {
    val healthyCount = (totalSelectedCount - failedPhotos.size).coerceAtLeast(0)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0A111F))
            .border(1.dp, Color(0xFF5B232B), RoundedCornerShape(14.dp))
            .padding(14.dp)
            .testTag("weather_photo_failure_recovery_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = Color(0xFFF87171),
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${failedPhotos.size} of $totalSelectedCount Site Photo${if (totalSelectedCount == 1) "" else "s"} Could Not Be Loaded",
                    color = Color(0xFFFEE2E2),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (healthyCount > 0) {
                        "$healthyCount other photo${if (healthyCount == 1) "" else "s"} are valid and preserved for your $exportLabel."
                    } else {
                        "Your selection and captions are preserved. Retry, edit photos, or continue without photos."
                    },
                    color = Color(0xFFCBD5E1),
                    fontSize = 11.sp
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 190.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(failedPhotos, key = { it.photo.id }) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF151C2C))
                        .border(0.75.dp, Color(0xFF3A2430), RoundedCornerShape(10.dp))
                        .padding(9.dp)
                        .testTag("weather_failed_photo_item_${item.indexOneBased}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0xFF09101D))
                            .border(0.75.dp, Color(0xFF47252E), RoundedCornerShape(7.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val thumb = item.thumbnail
                        if (thumb != null && !thumb.isRecycled) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = item.photo.labelForUser,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.BrokenImage,
                                contentDescription = null,
                                tint = Color(0xFFF87171),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Photo #${item.indexOneBased} · ${item.photo.labelForUser}",
                            color = Color(0xFFF8FAFC),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.reason.title,
                            color = Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = item.detailMessage,
                            color = Color(0xFF94A3B8),
                            fontSize = 10.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Recovery Action Row 1: Retry & Remove Failed Photo (preserving healthy photos!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFF0C1D36),
                    contentColor = Color(0xFF38BDF8)
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("weather_photo_recovery_retry")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Retry", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }

            if (healthyCount > 0) {
                Button(
                    onClick = onRemoveFailedPhotos,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2589FF),
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1.35f)
                        .testTag("weather_photo_recovery_remove_failed")
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Remove Failed ($healthyCount Kept)",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Recovery Action Row 2: Edit Photos (preserve selection) & Explicit Continue Without Photos
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onEditPhotos != null) {
                OutlinedButton(
                    onClick = onEditPhotos,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF2A4066)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF0D1729),
                        contentColor = Color(0xFFCBD5E1)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("weather_photo_recovery_edit")
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Edit Photos", fontSize = 11.5.sp, maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = onContinueWithoutPhotos,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF26354F)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFF0A111F),
                    contentColor = Color(0xFF94A3B8)
                ),
                modifier = Modifier
                    .weight(1.15f)
                    .testTag("weather_photo_recovery_continue_without")
            ) {
                Text(
                    text = "Continue Without Photos",
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
