package com.example.ui.weather

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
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
import java.util.TimeZone

private data class RenderedWeatherReportState(
    val model: WeatherReportDataModel,
    val pages: List<Bitmap>,
    val timeZone: TimeZone
)

/**
 * Preview & export dialog for the CTECS Comprehensive Weather Report Screenshot.
 *
 * - Builds and renders high-resolution 16:9 bitmap page(s) off the main UI thread.
 * - Displays an exact interactive preview (with pinch/toggle zoom and page switcher).
 * - Provides Share (Android native Share Sheet via FileProvider), Save Image (Android SAF), and Close.
 */
@Composable
fun WeatherReportShareDialog(
    snapshot: WeatherReportSnapshot,
    onDismiss: () -> Unit,
    sitePhotos: List<WeatherSitePhoto> = emptyList()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeSitePhotos by remember(snapshot, sitePhotos) { mutableStateOf(sitePhotos) }
    var retryCounter by remember { mutableIntStateOf(0) }
    var reportState by remember { mutableStateOf<RenderedWeatherReportState?>(null) }
    var renderError by remember { mutableStateOf<String?>(null) }
    var selectedPageIndex by remember { mutableIntStateOf(0) }
    var isExporting by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) } // isError to message

    // Interactive zoom state for inspecting forecast & site photograph details
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    // Clean up temporary camera capture files when exiting dialog
    DisposableEffect(sitePhotos) {
        onDispose {
            WeatherSitePhotoProcessor.cleanupTempFiles(sitePhotos)
        }
    }

    // Generate report bitmaps off the main thread from the immutable snapshot
    LaunchedEffect(snapshot, activeSitePhotos, retryCounter) {
        renderError = null
        statusBanner = null
        selectedPageIndex = 0
        zoomScale = 1f
        panX = 0f
        panY = 0f

        val result = runCatching {
            withContext(Dispatchers.Default) {
                val model = WeatherReportDataBuilder.build(snapshot)
                val pages = WeatherReportImageRenderer.renderReportPages(model, context, activeSitePhotos)
                val tz = snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault()
                RenderedWeatherReportState(model = model, pages = pages, timeZone = tz)
            }
        }
        result.onSuccess { rendered ->
            reportState = rendered
        }.onFailure { err ->
            renderError = err.message?.takeIf { it.isNotBlank() } ?: "Unable to generate weather report image."
        }
    }

    // Recycle generated bitmaps cleanly once dialog exits composition
    val latestReportState = reportState
    DisposableEffect(latestReportState) {
        onDispose {
            latestReportState?.pages?.forEach { bmp ->
                if (!bmp.isRecycled) {
                    runCatching { bmp.recycle() }
                }
            }
        }
    }

    // Android Storage Access Framework (SAF) launcher — zero storage permissions required
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { destinationUri ->
        val state = reportState ?: return@rememberLauncherForActivityResult
        if (destinationUri == null) return@rememberLauncherForActivityResult
        val pageBmp = state.pages.getOrNull(selectedPageIndex) ?: return@rememberLauncherForActivityResult
        isExporting = true
        statusBanner = null
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                WeatherReportFileHelper.saveBitmapToUri(context, pageBmp, destinationUri)
            }
            isExporting = false
            statusBanner = if (saved) {
                val pageNote = if (state.pages.size > 1) " (Page ${selectedPageIndex + 1} of ${state.pages.size})" else ""
                false to "Saved weather report image$pageNote."
            } else {
                true to "Failed to save image. Please try another folder."
            }
        }
    }

    val activeFileName = remember(reportState, selectedPageIndex) {
        val state = reportState
        if (state == null) {
            WeatherReportFileHelper.generateFilename(snapshot.generatedAtMs)
        } else {
            WeatherReportFileHelper.generateFilename(
                generatedAtMs = snapshot.generatedAtMs,
                pageIndex = selectedPageIndex,
                totalPages = state.pages.size,
                timeZone = state.timeZone
            )
        }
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 980.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF070D18))
                    .border(1.dp, Color(0xFF1E3252), RoundedCornerShape(20.dp))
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

                // Multi-Page Switcher (only displayed when 2+ coordinated images are generated)
                val pages = reportState?.pages.orEmpty()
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

                // High-Resolution Landscape Report Preview Frame
                val currentBitmap = pages.getOrNull(selectedPageIndex)
                val previewRatio = if (currentBitmap != null && !currentBitmap.isRecycled && currentBitmap.height > 0) {
                    (currentBitmap.width.toFloat() / currentBitmap.height.toFloat()).coerceIn(1.1f, 2.0f)
                } else {
                    16f / 9f
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 150.dp, max = 420.dp)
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
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF38BDF8)),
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

                        currentBitmap == null || currentBitmap.isRecycled -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = Color(0xFF38BDF8),
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = "Rendering 16:9 high-resolution weather report…",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 12.5.sp
                                )
                            }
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

                            // Resolution & zoom hint badge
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
                                    text = "${currentBitmap.width}×${currentBitmap.height} PNG · Pinch or tap zoom",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.sp
                                )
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

                // Action Bar: Share, Save Image (SAF), Close
                val canExport = reportState != null && !isExporting && renderError == null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val state = reportState ?: return@Button
                            isExporting = true
                            statusBanner = null
                            scope.launch {
                                val shareResult = runCatching {
                                    val files = withContext(Dispatchers.IO) {
                                        WeatherReportFileHelper.writeBitmapsToShareCache(
                                            context = context,
                                            bitmaps = state.pages,
                                            generatedAtMs = snapshot.generatedAtMs,
                                            timeZone = state.timeZone
                                        )
                                    }
                                    val intent = WeatherReportFileHelper.buildShareIntent(
                                        context = context,
                                        files = files,
                                        model = state.model
                                    ) ?: error("Unable to prepare share files.")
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
                            text = if (pages.size > 1) "Share (${pages.size})" else "Share Image",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            saveDocumentLauncher.launch(activeFileName)
                        },
                        enabled = canExport,
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2A4A7A)),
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
                            text = "Save Image",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF26354F)),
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
