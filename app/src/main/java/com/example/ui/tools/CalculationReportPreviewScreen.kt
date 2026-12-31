package com.example.ui.tools

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.pencilPaperBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen responsive preview overlay for an individual calculator's generated report image.
 * Rendered over the active calculator so returning preserves 100% of entered inputs.
 */
@Composable
fun CalculationReportPreviewScreen(
    request: CalculationReportRequest,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = CtecsTheme.colors

    var regenTick by remember { mutableIntStateOf(0) }
    var currentData by remember(request) { mutableStateOf(request.initialData) }
    var reportBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isGenerating by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }

    BackHandler(onBack = onDismiss)

    LaunchedEffect(request, regenTick) {
        isGenerating = true
        val freshData = if (regenTick > 0) {
            request.regenerateProvider?.invoke()?.copy(timestampMs = System.currentTimeMillis())
                ?: request.initialData.copy(timestampMs = System.currentTimeMillis())
        } else {
            request.initialData
        }
        currentData = freshData
        val generated = withContext(Dispatchers.Default) {
            CalculationReportImageGenerator.render(context, freshData)
        }
        val old = reportBitmap
        reportBitmap = generated
        if (old != null && old !== generated && !old.isRecycled) {
            old.recycle()
        }
        isGenerating = false
    }

    DisposableEffect(Unit) {
        onDispose {
            reportBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            reportBitmap = null
        }
    }

    val caption = remember(currentData) { currentData.buildCaption() }

    val handleShareImage: () -> Unit = {
        val bmp = reportBitmap
        if (bmp != null && !bmp.isRecycled && !isBusy) {
            isBusy = true
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    CalculationReportShareHelper.saveToCache(context, bmp, currentData.buildShareFilename())
                }
                isBusy = false
                res.onSuccess { file ->
                    val uri = CalculationReportShareHelper.getShareUri(context, file)
                    val dispatch = CalculationReportShareHelper.shareImageViaNativeSheet(
                        context = context,
                        uri = uri,
                        caption = caption,
                        subject = currentData.calculatorName
                    )
                    val msg = when (dispatch) {
                        ShareDispatchResult.OPENED_NATIVE_CHOOSER -> "Opening share sheet…"
                        else -> "No compatible share app found."
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Unable to prepare report image.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val handleWhatsAppShare: () -> Unit = {
        val bmp = reportBitmap
        if (bmp != null && !bmp.isRecycled && !isBusy) {
            isBusy = true
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    CalculationReportShareHelper.saveToCache(context, bmp, currentData.buildShareFilename())
                }
                isBusy = false
                res.onSuccess { file ->
                    val uri = CalculationReportShareHelper.getShareUri(context, file)
                    val dispatch = CalculationReportShareHelper.shareImageViaWhatsAppOrFallback(
                        context = context,
                        uri = uri,
                        caption = caption,
                        subject = currentData.calculatorName
                    )
                    val msg = when (dispatch) {
                        ShareDispatchResult.OPENED_WHATSAPP -> "Opening WhatsApp…"
                        ShareDispatchResult.OPENED_WHATSAPP_BUSINESS -> "Opening WhatsApp Business…"
                        ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK -> "WhatsApp not found. Opening share sheet…"
                        else -> "No compatible share app found."
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Unable to prepare report image.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val handleSaveImage: () -> Unit = {
        val bmp = reportBitmap
        if (bmp != null && !bmp.isRecycled && !isBusy) {
            isBusy = true
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    CalculationReportShareHelper.saveToGallery(context, bmp, currentData.buildShareFilename())
                }
                isBusy = false
                res.onSuccess {
                    Toast.makeText(context, "Report image saved to Pictures/CTECS Reports", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Unable to save image.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (com.example.ui.theme.CtecsTheme.colors.isPencilArt) {
                    Modifier.pencilPaperBackground()
                } else {
                    Modifier.background(com.example.ui.theme.CtecsTheme.colors.background)
                }
            )
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .testTag("calc_report_preview_screen")
    ) {
        val isPencil = CtecsTheme.colors.isPencilArt
        val topInk = if (isPencil) c.textPrimary else Color(0xFFF8FAFC)
        val topSub = if (isPencil) c.textSecondary else Color(0xFF94A3B8)
        val barBg = if (isPencil) c.surface else Color(0xFF0E1729)
        val barBorder = if (isPencil) c.outline else Color(0xFF223352)
        val actionInk = if (isPencil) c.textPrimary else Color(0xFFE2E8F0)
        val actionAccent = if (isPencil) c.accent else Color(0xFF38BDF8)

        // Compact Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("calc_report_back_button")
            ) {
                Icon(
                    imageVector = if (isPencil) com.example.ui.theme.PencilArtActionIcons.ArrowBack else Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Calculator",
                    tint = topInk
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Calculation Report Preview",
                    color = topInk,
                    fontFamily = if (isPencil) com.example.ui.theme.PencilHeadingFontFamily else null,
                    fontSize = 17.sp,
                    fontWeight = if (isPencil) FontWeight.Normal else FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = caption,
                    color = topSub,
                    fontFamily = if (isPencil) com.example.ui.theme.PencilHandFontFamily else null,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("calc_report_caption")
                )
            }
            IconButton(
                onClick = { if (!isGenerating && !isBusy) regenTick += 1 },
                modifier = Modifier.testTag("calc_report_regenerate_icon")
            ) {
                Icon(
                    imageVector = if (isPencil) com.example.ui.theme.PencilArtActionIcons.Refresh else Icons.Default.Refresh,
                    contentDescription = "Regenerate Report Image",
                    tint = actionAccent
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val isWide = maxWidth >= 680.dp
            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    ReportPreviewImagePane(
                        bitmap = reportBitmap,
                        isGenerating = isGenerating,
                        contentDescription = currentData.calculatorName,
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight()
                    )
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ReportCaptionCard(caption = caption, reportData = currentData)
                        ReportActionButtonsColumn(
                            enabled = reportBitmap != null && !isGenerating && !isBusy,
                            onShareImage = handleShareImage,
                            onWhatsApp = handleWhatsAppShare,
                            onSaveImage = handleSaveImage,
                            onRegenerate = { regenTick += 1 }
                        )
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    ReportPreviewImagePane(
                        bitmap = reportBitmap,
                        isGenerating = isGenerating,
                        contentDescription = currentData.calculatorName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    Surface(
                        color = barBg,
                        border = BorderStroke(1.dp, barBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isPencil) {
                                    com.example.ui.theme.PencilPrimaryButton(
                                        text = "Share Image",
                                        icon = com.example.ui.theme.PencilArtActionIcons.Share,
                                        enabled = reportBitmap != null && !isGenerating && !isBusy,
                                        onClick = handleShareImage,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calc_report_share_button")
                                    )
                                    com.example.ui.theme.PencilPrimaryButton(
                                        text = "WhatsApp",
                                        icon = Icons.Default.Chat,
                                        accentColor = c.success,
                                        enabled = reportBitmap != null && !isGenerating && !isBusy,
                                        onClick = handleWhatsAppShare,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calc_report_whatsapp_button")
                                    )
                                } else {
                                    Button(
                                        onClick = handleShareImage,
                                        enabled = reportBitmap != null && !isGenerating && !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = c.accent,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("calc_report_share_button")
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Share Image", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }
                                    Button(
                                        onClick = handleWhatsAppShare,
                                        enabled = reportBitmap != null && !isGenerating && !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF16A34A),
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("calc_report_whatsapp_button")
                                    ) {
                                        Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("WhatsApp", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isPencil) {
                                    com.example.ui.theme.PencilOutlinedButton(
                                        text = "Save Image",
                                        icon = com.example.ui.theme.PencilArtActionIcons.Download,
                                        enabled = reportBitmap != null && !isGenerating && !isBusy,
                                        onClick = handleSaveImage,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calc_report_save_button")
                                    )
                                    com.example.ui.theme.PencilOutlinedButton(
                                        text = "Regenerate",
                                        icon = com.example.ui.theme.PencilArtActionIcons.Refresh,
                                        enabled = !isGenerating && !isBusy,
                                        strokeColor = actionAccent,
                                        contentColor = actionAccent,
                                        onClick = { if (!isGenerating && !isBusy) regenTick += 1 },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calc_report_regenerate_button")
                                    )
                                } else {
                                    OutlinedButton(
                                        onClick = handleSaveImage,
                                        enabled = reportBitmap != null && !isGenerating && !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color(0xFF334E73)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("calc_report_save_button")
                                    ) {
                                        Icon(
                                            Icons.Default.Download,
                                            contentDescription = null,
                                            tint = actionInk,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Save Image", color = actionInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { if (!isGenerating && !isBusy) regenTick += 1 },
                                        enabled = !isGenerating && !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color(0xFF334E73)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("calc_report_regenerate_button")
                                    ) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = null,
                                            tint = actionAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Regenerate", color = actionAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportPreviewImagePane(
    bitmap: Bitmap?,
    isGenerating: Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val c = com.example.ui.theme.CtecsTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(if (c.isPencilArt) 8.dp else 16.dp))
            .background(c.surface)
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center
    ) {
        if (isGenerating || bitmap == null || bitmap.isRecycled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 72.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (c.isPencilArt) {
                    com.example.ui.theme.PencilLoadingIndicator(size = 34.dp, color = c.textPrimary, accentColor = c.accent)
                } else {
                    CircularProgressIndicator(color = c.accent, modifier = Modifier.size(32.dp))
                }
                Text("Generating report image…", color = c.textSecondary, fontSize = 13.sp)
            }
        } else {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "$contentDescription Report Image",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("calc_report_preview_image")
            )
        }
    }
}

@Composable
private fun ReportCaptionCard(
    caption: String,
    reportData: CalculationReportData
) {
    val c = CtecsTheme.colors
    if (c.isPencilArt) {
        com.example.ui.theme.PencilEngineeringCard(doubleStroke = true) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("REPORT CAPTION", color = c.accent, fontFamily = com.example.ui.theme.PencilHeadingFontFamily, fontSize = 11.sp)
                Text(caption, color = c.textPrimary, fontFamily = com.example.ui.theme.PencilHandFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Includes latest inputs, results & active project details (${reportData.formattedDateTime()}).",
                    color = c.textSecondary,
                    fontFamily = com.example.ui.theme.PencilHandFontFamily,
                    fontSize = 11.5.sp
                )
            }
        }
        return
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF131F35),
        border = BorderStroke(1.dp, Color(0xFF283C5E)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("REPORT CAPTION", color = Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(caption, color = Color(0xFFF8FAFC), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Includes latest inputs, results & active project details (${reportData.formattedDateTime()}).",
                color = Color(0xFF94A3B8),
                fontSize = 11.5.sp
            )
        }
    }
}

@Composable
private fun ReportActionButtonsColumn(
    enabled: Boolean,
    onShareImage: () -> Unit,
    onWhatsApp: () -> Unit,
    onSaveImage: () -> Unit,
    onRegenerate: () -> Unit
) {
    val c = CtecsTheme.colors
    if (c.isPencilArt) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.example.ui.theme.PencilPrimaryButton(
                text = "Share Image",
                icon = com.example.ui.theme.PencilArtActionIcons.Share,
                enabled = enabled,
                onClick = onShareImage,
                modifier = Modifier.fillMaxWidth().testTag("calc_report_share_button")
            )
            com.example.ui.theme.PencilPrimaryButton(
                text = "WhatsApp",
                icon = Icons.Default.Chat,
                accentColor = c.success,
                enabled = enabled,
                onClick = onWhatsApp,
                modifier = Modifier.fillMaxWidth().testTag("calc_report_whatsapp_button")
            )
            com.example.ui.theme.PencilOutlinedButton(
                text = "Save Image",
                icon = com.example.ui.theme.PencilArtActionIcons.Download,
                enabled = enabled,
                onClick = onSaveImage,
                modifier = Modifier.fillMaxWidth().testTag("calc_report_save_button")
            )
            com.example.ui.theme.PencilOutlinedButton(
                text = "Regenerate",
                icon = com.example.ui.theme.PencilArtActionIcons.Refresh,
                strokeColor = c.accent,
                contentColor = c.accent,
                onClick = onRegenerate,
                modifier = Modifier.fillMaxWidth().testTag("calc_report_regenerate_button")
            )
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onShareImage,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("calc_report_share_button")
        ) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Share Image", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = onWhatsApp,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("calc_report_whatsapp_button")
        ) {
            Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("WhatsApp", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
            onClick = onSaveImage,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color(0xFF334E73)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("calc_report_save_button")
        ) {
            Icon(Icons.Default.Download, contentDescription = null, tint = Color(0xFFE2E8F0), modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Save Image", color = Color(0xFFE2E8F0), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
        OutlinedButton(
            onClick = onRegenerate,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color(0xFF334E73)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("calc_report_regenerate_button")
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Regenerate", color = Color(0xFF38BDF8), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
