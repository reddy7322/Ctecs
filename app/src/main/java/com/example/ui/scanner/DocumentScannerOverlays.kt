package com.example.ui.scanner

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.scanner.DocumentEdgeDetectionResult
import com.example.scanner.DocumentQuad
import com.example.scanner.NormalizedPoint
import com.example.scanner.OcrLanguage
import com.example.scanner.ScanAlignmentGuidance
import com.example.scanner.ScanMode
import com.example.scanner.ScanQualityGrade
import com.example.scanner.ScanQualityMetrics
import com.example.ui.theme.CtecsTheme
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Live Google-Drive-Scan-style translucent quadrilateral edge overlay on the scanner viewfinder.
 * Color-codes alignment & focus quality (Emerald = Ready/Locked, Amber = Adjustment Needed,
 * Blue = Searching) and renders a subtle center spine guide in Book mode.
 */
@Composable
internal fun LiveDocumentEdgeOverlay(
    detection: DocumentEdgeDetectionResult,
    mode: ScanMode,
    stabilityProgress: Float,
    guidance: ScanAlignmentGuidance = detection.guidance,
    modifier: Modifier = Modifier
) {
    val accentBlue = Color(0xFF3B82F6)
    val lockedEmerald = Color(0xFF10B981)
    val warnAmber = Color(0xFFF59E0B)
    val strokeColor = when {
        guidance.isWarning && detection.isDetected -> warnAmber
        stabilityProgress >= 0.35f || (detection.isDetected && guidance == ScanAlignmentGuidance.READY) -> lockedEmerald
        else -> accentBlue
    }
    val fillAlpha = if (detection.isDetected) 0.14f + stabilityProgress * 0.10f else 0.07f

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("scanner_live_edge_overlay")
    ) {
        val w = size.width
        val h = size.height
        val q = detection.quad
        val tl = Offset(q.topLeft.x * w, q.topLeft.y * h)
        val tr = Offset(q.topRight.x * w, q.topRight.y * h)
        val br = Offset(q.bottomRight.x * w, q.bottomRight.y * h)
        val bl = Offset(q.bottomLeft.x * w, q.bottomLeft.y * h)

        val quadPath = Path().apply {
            moveTo(tl.x, tl.y)
            lineTo(tr.x, tr.y)
            lineTo(br.x, br.y)
            lineTo(bl.x, bl.y)
            close()
        }

        drawPath(path = quadPath, color = strokeColor.copy(alpha = fillAlpha))
        drawPath(
            path = quadPath,
            color = strokeColor.copy(alpha = if (detection.isDetected) 0.95f else 0.62f),
            style = Stroke(
                width = if (detection.isDetected) 3.dp.toPx() else 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = if (detection.isDetected && !guidance.isWarning) {
                    null
                } else {
                    PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                }
            )
        )

        // Subtle level alignment center ticks when tilting or framing
        val cx = w * 0.5f
        val cy = h * 0.5f
        val tickLen = 10.dp.toPx()
        val tickColor = Color.White.copy(alpha = if (detection.isDetected) 0.35f else 0.50f)
        drawLine(tickColor, Offset(cx - tickLen, cy), Offset(cx + tickLen, cy), strokeWidth = 1.2.dp.toPx())
        drawLine(tickColor, Offset(cx, cy - tickLen), Offset(cx, cy + tickLen), strokeWidth = 1.2.dp.toPx())

        // Corner anchor circles
        val cornerRadius = 6.dp.toPx()
        listOf(tl, tr, br, bl).forEach { pt ->
            drawCircle(color = Color.White, radius = cornerRadius, center = pt)
            drawCircle(color = strokeColor, radius = cornerRadius * 0.65f, center = pt)
        }

        // Book Mode: show dashed vertical center spine guide between left and right pages
        if (mode == ScanMode.BOOK) {
            val spineFrac = detection.spineXNormalized.coerceIn(0.38f, 0.62f)
            val topSpine = Offset(
                tl.x + (tr.x - tl.x) * spineFrac,
                tl.y + (tr.y - tl.y) * spineFrac
            )
            val botSpine = Offset(
                bl.x + (br.x - bl.x) * spineFrac,
                bl.y + (br.y - bl.y) * spineFrac
            )
            drawLine(
                color = Color(0xFFFACC15).copy(alpha = 0.92f),
                start = topSpine,
                end = botSpine,
                strokeWidth = 2.2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
            )
        }
    }
}

/**
 * Interactive Before / After split-screen comparison preview allowing the user to drag
 * a vertical divider between the untouched Original scan (left) and Enhanced scan (right).
 */
@Composable
internal fun BeforeAfterComparisonPreview(
    beforeBitmap: Bitmap,
    afterBitmap: Bitmap,
    modifier: Modifier = Modifier
) {
    var splitFraction by remember { mutableFloatStateOf(0.5f) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("scanner_before_after_slider")
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dragAmount ->
                    change.consume()
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    splitFraction = (splitFraction + dragAmount / width).coerceIn(0.06f, 0.94f)
                }
            }
    ) {
        val totalWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)

        // Base layer: After (Enhanced)
        Image(
            bitmap = afterBitmap.asImageBitmap(),
            contentDescription = "Enhanced scan",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        // Clipped left layer: Before (Original untouched)
        Image(
            bitmap = beforeBitmap.asImageBitmap(),
            contentDescription = "Original scan",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    clipRect(right = size.width * splitFraction) {
                        this@drawWithContent.drawContent()
                    }
                }
        )

        // Vertical divider line + circular drag handle
        val dividerXPx = (totalWidthPx * splitFraction).roundToInt()
        Box(
            modifier = Modifier
                .offset { IntOffset(dividerXPx - 1, 0) }
                .width(2.dp)
                .fillMaxHeight()
                .background(Color.White)
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(dividerXPx - 16, 0) }
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(0xE60F172A))
                .border(1.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Compare,
                contentDescription = "Drag to compare Before and After",
                tint = Color.White,
                modifier = Modifier.size(16.dp)
            )
        }

        // Compact Before / After labels
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Color(0xBB0B101B),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
        ) {
            Text(
                text = "BEFORE",
                color = Color.White,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Color(0xCC10B981),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
        ) {
            Text(
                text = "AFTER",
                color = Color.White,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * Compact scan quality indicator badge & expandable details card for Review mode.
 */
@Composable
internal fun ScanQualityIndicatorChip(
    quality: ScanQualityMetrics,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRecapture: () -> Unit,
    onRestoreOriginal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gradeColor = when (quality.grade) {
        ScanQualityGrade.EXCELLENT -> Color(0xFF10B981)
        ScanQualityGrade.GOOD -> Color(0xFF3B82F6)
        ScanQualityGrade.FAIR -> Color(0xFFF59E0B)
        ScanQualityGrade.POOR -> Color(0xFFEF4444)
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xC00B101B),
            border = BorderStroke(0.8.dp, gradeColor.copy(alpha = 0.7f)),
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggleExpand)
                .testTag("scanner_quality_badge")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(gradeColor)
                )
                Text(
                    text = "${quality.grade.label} · ${quality.overallScore}%",
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (expanded) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xEA0F172A),
                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.16f)),
                modifier = Modifier
                    .width(216.dp)
                    .testTag("scanner_quality_breakdown")
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "Scan Quality Check",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    QualityMetricRow("Focus / Sharpness", "${(quality.sharpnessScore * 100).roundToInt()}%")
                    QualityMetricRow("Lighting", "${(quality.lightingScore * 100).roundToInt()}%")
                    QualityMetricRow("Shadow Evenness", "${(quality.shadowUniformity * 100).roundToInt()}%")
                    if (!quality.summaryWarning.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = quality.summaryWarning,
                                color = Color(0xFFFDE68A),
                                fontSize = 9.5.sp
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF2563EB),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onToggleExpand()
                                    onRecapture()
                                }
                                .testTag("scanner_quality_recapture_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Text("Recapture", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 3.dp))
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0x33FFFFFF),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onToggleExpand()
                                    onRestoreOriginal()
                                }
                                .testTag("scanner_restore_original_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Restore, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Text("Original", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 3.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp)
        Text(text = value, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Interactive 4-corner perspective crop editor overlaid on the raw page preview.
 */
@Composable
internal fun InteractiveCropQuadOverlay(
    quad: DocumentQuad,
    onQuadChange: (DocumentQuad) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeCornerIndex by remember { mutableIntStateOf(-1) }
    val latestQuad = remember(quad) { mutableStateOf(quad) }
    latestQuad.value = quad

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("scanner_crop_quad_editor")
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val pts = latestQuad.value.orderedPoints().map { Offset(it.x * w, it.y * h) }
                        var bestIdx = -1
                        var bestDist = 92f
                        pts.forEachIndexed { idx, pt ->
                            val d = hypot(pt.x - offset.x, pt.y - offset.y)
                            if (d < bestDist) {
                                bestDist = d
                                bestIdx = idx
                            }
                        }
                        activeCornerIndex = bestIdx
                    },
                    onDragEnd = { activeCornerIndex = -1 },
                    onDragCancel = { activeCornerIndex = -1 },
                    onDrag = { change, dragAmount ->
                        if (activeCornerIndex in 0..3) {
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val dx = dragAmount.x / w
                            val dy = dragAmount.y / h
                            val q = latestQuad.value
                            val updated = when (activeCornerIndex) {
                                0 -> q.copy(topLeft = NormalizedPoint(q.topLeft.x + dx, q.topLeft.y + dy).clamped())
                                1 -> q.copy(topRight = NormalizedPoint(q.topRight.x + dx, q.topRight.y + dy).clamped())
                                2 -> q.copy(bottomRight = NormalizedPoint(q.bottomRight.x + dx, q.bottomRight.y + dy).clamped())
                                else -> q.copy(bottomLeft = NormalizedPoint(q.bottomLeft.x + dx, q.bottomLeft.y + dy).clamped())
                            }
                            if (updated.isValid()) {
                                latestQuad.value = updated
                                onQuadChange(updated)
                            }
                        }
                    }
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val tl = Offset(quad.topLeft.x * w, quad.topLeft.y * h)
        val tr = Offset(quad.topRight.x * w, quad.topRight.y * h)
        val br = Offset(quad.bottomRight.x * w, quad.bottomRight.y * h)
        val bl = Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)

        val accent = Color(0xFF38BDF8)
        val path = Path().apply {
            moveTo(tl.x, tl.y)
            lineTo(tr.x, tr.y)
            lineTo(br.x, br.y)
            lineTo(bl.x, bl.y)
            close()
        }
        drawPath(path = path, color = accent.copy(alpha = 0.14f))
        drawPath(
            path = path,
            color = accent,
            style = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round)
        )

        // Subtle rule-of-thirds interior guide lines
        for (f in listOf(0.333f, 0.667f)) {
            val lPt = Offset(tl.x + (bl.x - tl.x) * f, tl.y + (bl.y - tl.y) * f)
            val rPt = Offset(tr.x + (br.x - tr.x) * f, tr.y + (br.y - tr.y) * f)
            drawLine(color = Color.White.copy(alpha = 0.35f), start = lPt, end = rPt, strokeWidth = 1.dp.toPx())
            val tPt = Offset(tl.x + (tr.x - tl.x) * f, tl.y + (tr.y - tl.y) * f)
            val bPt = Offset(bl.x + (br.x - bl.x) * f, bl.y + (br.y - bl.y) * f)
            drawLine(color = Color.White.copy(alpha = 0.35f), start = tPt, end = bPt, strokeWidth = 1.dp.toPx())
        }

        listOf(tl, tr, br, bl).forEachIndexed { idx, pt ->
            val isDragging = idx == activeCornerIndex
            val outerR = if (isDragging) 14.dp.toPx() else 10.dp.toPx()
            drawCircle(color = Color.White, radius = outerR, center = pt)
            drawCircle(color = accent, radius = outerR * 0.68f, center = pt)
        }
    }
}

/**
 * Multi-language OCR inspection, orientation re-scan, manual correction, and copy dialog
 * for searchable PDF export.
 */
@Composable
internal fun ScannerOcrTextDialog(
    initialText: String,
    pageNumber: Int,
    selectedLanguage: OcrLanguage = OcrLanguage.AUTO_LATIN,
    ocrConfidence: Float = 0f,
    isRunningOcr: Boolean,
    onSelectLanguage: (OcrLanguage) -> Unit = {},
    onRunOcr: (OcrLanguage) -> Unit,
    onCopyText: (String) -> Unit,
    onSaveText: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    var textValue by remember(initialText) { mutableStateOf(initialText) }
    var currentLanguage by remember(selectedLanguage) { mutableStateOf(selectedLanguage) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .testTag("scanner_ocr_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "OCR Text · Page $pageNumber",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val confText = if (ocrConfidence > 0.01f) {
                            "Confidence ${(ocrConfidence * 100).roundToInt()}% · Selectable PDF layer"
                        } else {
                            "Embedded automatically in searchable PDF"
                        }
                        Text(
                            text = confText,
                            color = c.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close OCR", tint = c.textSecondary)
                    }
                }

                // Multi-Language OCR Selector Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OcrLanguage.entries.forEach { lang ->
                        val active = lang == currentLanguage
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = if (active) c.accent.copy(alpha = if (c.isDark) 0.25f else 0.14f) else c.secondarySurface,
                            border = BorderStroke(
                                width = if (active) 1.dp else 0.5.dp,
                                color = if (active) c.accent else c.subtleSeparator
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(enabled = !isRunningOcr) {
                                    currentLanguage = lang
                                    onSelectLanguage(lang)
                                }
                                .testTag("scanner_ocr_lang_${lang.name.lowercase(Locale.US)}")
                        ) {
                            Text(
                                text = lang.displayName,
                                color = if (active) c.accent else c.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = textValue,
                    onValueChange = { textValue = it },
                    placeholder = {
                        Text(
                            text = if (isRunningOcr) "Extracting text..." else "Tap Re-scan or manually edit searchable text...",
                            fontSize = 12.sp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 240.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("scanner_ocr_text_field")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { onRunOcr(currentLanguage) },
                            enabled = !isRunningOcr,
                            modifier = Modifier.testTag("scanner_ocr_rerun_button")
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text(
                                text = if (isRunningOcr) "Scanning..." else "Re-scan",
                                fontSize = 12.sp,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                        if (textValue.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onCopyText(textValue) },
                                modifier = Modifier.testTag("scanner_ocr_copy_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                Text("Copy", fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                            }
                        }
                    }

                    Button(
                        onClick = {
                            onSaveText(textValue)
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent),
                        modifier = Modifier.testTag("scanner_ocr_save_button")
                    ) {
                        Text("Apply", fontSize = 12.5.sp, color = Color.White)
                    }
                }
            }
        }
    }
}

/**
 * Clean rename dialog for active or saved scanned documents.
 */
@Composable
internal fun ScannerRenameDialog(
    initialTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    var draft by remember(initialTitle) { mutableStateOf(initialTitle) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("scanner_rename_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Rename Document",
                    color = c.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(64) },
                    singleLine = true,
                    placeholder = { Text("Document name") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scanner_rename_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = c.textSecondary)
                    }
                    Button(
                        onClick = {
                            val clean = draft.trim()
                            if (clean.isNotEmpty()) {
                                onConfirm(clean)
                                onDismiss()
                            }
                        },
                        enabled = draft.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent),
                        modifier = Modifier.testTag("scanner_rename_confirm")
                    ) {
                        Text("Save", color = Color.White)
                    }
                }
            }
        }
    }
}
