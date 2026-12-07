package com.example.ui.scanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.scanner.DocumentEdgeDetectionResult
import com.example.scanner.DocumentQuad
import com.example.scanner.NormalizedPoint
import com.example.scanner.ScanMode
import com.example.ui.theme.CtecsTheme
import kotlin.math.hypot

/**
 * Live Google-Drive-Scan-style translucent quadrilateral edge overlay on the scanner viewfinder.
 * Displays detected document corners, stability lock color, and a subtle vertical spine guide in Book mode.
 */
@Composable
internal fun LiveDocumentEdgeOverlay(
    detection: DocumentEdgeDetectionResult,
    mode: ScanMode,
    stabilityProgress: Float,
    modifier: Modifier = Modifier
) {
    val accentBlue = Color(0xFF3B82F6)
    val lockedEmerald = Color(0xFF10B981)
    val strokeColor = if (stabilityProgress >= 0.45f) lockedEmerald else accentBlue
    val fillAlpha = if (detection.isDetected) 0.16f + stabilityProgress * 0.10f else 0.08f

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
            color = strokeColor.copy(alpha = if (detection.isDetected) 0.95f else 0.60f),
            style = Stroke(
                width = if (detection.isDetected) 3.dp.toPx() else 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = if (detection.isDetected) null else PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
            )
        )

        // Corner L-brackets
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
                color = Color(0xFFFACC15).copy(alpha = 0.9f),
                start = topSpine,
                end = botSpine,
                strokeWidth = 2.2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
            )
        }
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
                        var bestDist = 84f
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
 * Compact OCR text inspection, editing, and copy dialog for searchable PDF export.
 */
@Composable
internal fun ScannerOcrTextDialog(
    initialText: String,
    pageNumber: Int,
    isRunningOcr: Boolean,
    onRunOcr: () -> Unit,
    onCopyText: (String) -> Unit,
    onSaveText: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    var textValue by remember(initialText) { mutableStateOf(initialText) }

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
                        Text(
                            text = "Embedded automatically in searchable PDF",
                            color = c.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close OCR", tint = c.textSecondary)
                    }
                }

                OutlinedTextField(
                    value = textValue,
                    onValueChange = { textValue = it },
                    placeholder = {
                        Text(
                            text = if (isRunningOcr) "Extracting text..." else "Tap Re-scan OCR or enter searchable text...",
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
                            onClick = onRunOcr,
                            enabled = !isRunningOcr,
                            modifier = Modifier.testTag("scanner_ocr_rerun_button")
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text(if (isRunningOcr) "Scanning..." else "Re-scan", fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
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
