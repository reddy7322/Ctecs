package com.example.ui.globalchainage

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalchainage.AlignmentSampleInspection
import com.example.globalchainage.CarriagewayClass
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.CentrelineResult
import com.example.globalchainage.CorrectionReferencePoint
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalCorrectionModel
import com.example.globalchainage.ImportedAlignmentPackage
import com.example.globalchainage.ReferenceValidationStatus
import com.example.globalchainage.ValidationRangeSummary
import com.example.model.GeoPoint
import com.example.ui.theme.CtecsTheme
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive Before-and-After Highway Alignment Preview Canvas.
 *
 * Displays:
 * - Original alignment & road boundaries (LHS, RHS, polygons, service roads)
 * - Generated / approved centreline
 * - Verified global coverage vs unverified / extrapolated sections
 * - Active validation range highlight
 * - Original vs corrected chainage labels
 * - Live GPS position and all calibration reference pins
 * - Pan / zoom / tap inspection or map-based reference point picking
 */
@Composable
fun GlobalAlignmentMapCanvas(
    pkg: ImportedAlignmentPackage,
    centreline: CentrelineResult?,
    references: List<CorrectionReferencePoint>,
    model: GlobalCorrectionModel?,
    validationRange: ValidationRangeSummary?,
    liveGpsPoint: GeoPoint?,
    selectedInspection: AlignmentSampleInspection?,
    mapPickMode: Boolean,
    showCorrectedLabels: Boolean,
    onMapTapped: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CtecsTheme.colors
    var zoom by remember(pkg.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(pkg.id) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val bounds = pkg.bounds
    val midLatRad = Math.toRadians((bounds.minLat + bounds.maxLat) / 2.0)
    val cosMidLat = cos(midLatRad).coerceAtLeast(0.1)

    val rawWidthDeg = (bounds.maxLng - bounds.minLng) * cosMidLat
    val rawHeightDeg = (bounds.maxLat - bounds.minLat)
    val spanDeg = max(max(rawWidthDeg, rawHeightDeg), 0.0005)
    val centerLat = (bounds.minLat + bounds.maxLat) / 2.0
    val centerLng = (bounds.minLng + bounds.maxLng) / 2.0

    fun geoToScreen(pt: GeoPoint, width: Float, height: Float): Offset {
        val pad = min(width, height) * 0.12f
        val drawW = (width - pad * 2f).coerceAtLeast(10f)
        val drawH = (height - pad * 2f).coerceAtLeast(10f)
        val baseScale = min(drawW, drawH) / spanDeg.toFloat()
        val scale = baseScale * zoom
        val dx = ((pt.longitude - centerLng) * cosMidLat).toFloat() * scale
        val dy = -((pt.latitude - centerLat)).toFloat() * scale
        return Offset(width / 2f + dx + panOffset.x, height / 2f + dy + panOffset.y)
    }

    fun screenToGeo(screen: Offset, width: Float, height: Float): GeoPoint {
        val pad = min(width, height) * 0.12f
        val drawW = (width - pad * 2f).coerceAtLeast(10f)
        val drawH = (height - pad * 2f).coerceAtLeast(10f)
        val baseScale = min(drawW, drawH) / spanDeg.toFloat()
        val scale = (baseScale * zoom).coerceAtLeast(1e-6f)
        val dx = (screen.x - width / 2f - panOffset.x) / scale
        val dy = -(screen.y - height / 2f - panOffset.y) / scale
        val lng = centerLng + dx / cosMidLat
        val lat = centerLat + dy
        return GeoPoint(lat.coerceIn(-90.0, 90.0), lng.coerceIn(-180.0, 180.0))
    }

    val canvasBg = if (colors.isDark) Color(0xFF070A0F) else Color(0xFFF3F6FA)
    val gridColor = if (colors.isDark) Color(0xFF161D29) else Color(0xFFE1E8F0)
    val lhsColor = Color(0xFF38BDF8)
    val rhsColor = Color(0xFFFB923C)
    val boundaryColor = if (colors.isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
    val serviceColor = if (colors.isDark) Color(0xFF475569) else Color(0xFFCBD5E1)
    val centrelineColor = if (colors.isDark) Color(0xFF22D3EE) else Color(0xFF0284C7)
    val verifiedSpanColor = Color(0xFF22C55E)
    val unverifiedSpanColor = Color(0xFFF59E0B)
    val rangeHighlightColor = Color(0xFF6366F1)
    val labelTextColor = if (colors.isDark) Color(0xFFE2E8F0) else Color(0xFF0F172A)

    // Pre-select a smooth rendering budget for heavy CAD alignments so UI never stalls
    val previewGeometries = remember(pkg.id) {
        if (pkg.geometries.size <= 350) {
            pkg.geometries
        } else {
            val priority = pkg.geometries.filter {
                it.carriagewayClass == CarriagewayClass.CENTRELINE ||
                    it.carriagewayClass == CarriagewayClass.LHS ||
                    it.carriagewayClass == CarriagewayClass.RHS ||
                    it.carriagewayClass == CarriagewayClass.MAIN
            }.sortedByDescending { it.lengthMetres }
            val others = pkg.geometries.filter {
                it.carriagewayClass != CarriagewayClass.CENTRELINE &&
                    it.carriagewayClass != CarriagewayClass.LHS &&
                    it.carriagewayClass != CarriagewayClass.RHS &&
                    it.carriagewayClass != CarriagewayClass.MAIN
            }.sortedByDescending { it.lengthMetres }
            (priority.take(220) + others.take(130))
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(14.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .background(canvasBg)
                .testTag("global_alignment_map_canvas")
                .onSizeChanged { canvasSize = it }
                .pointerInput(pkg.id) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        zoom = (zoom * gestureZoom).coerceIn(0.6f, 12f)
                        panOffset += pan
                    }
                }
                .pointerInput(pkg.id, zoom, panOffset, mapPickMode) {
                    detectTapGestures { tapOffset ->
                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                            val tappedGeo = screenToGeo(
                                tapOffset,
                                canvasSize.width.toFloat(),
                                canvasSize.height.toFloat()
                            )
                            onMapTapped(tappedGeo)
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                // Subtle metric grid
                val gridStep = 48f
                var gx = 0f
                while (gx < w) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
                    gx += gridStep
                }
                var gy = 0f
                while (gy < h) {
                    drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    gy += gridStep
                }

                // 1. Original Road Geometry (Polygons, LHS/RHS, Boundaries, Service Roads — GPU-budgeted)
                var drawnPolygons = 0
                for (geom in previewGeometries) {
                    val strokeCol = when (geom.carriagewayClass) {
                        CarriagewayClass.LHS -> lhsColor
                        CarriagewayClass.RHS -> rhsColor
                        CarriagewayClass.SERVICE_ROAD -> serviceColor
                        CarriagewayClass.CENTRELINE -> centrelineColor.copy(alpha = 0.6f)
                        else -> boundaryColor
                    }
                    val dashEffect = if (geom.carriagewayClass == CarriagewayClass.SERVICE_ROAD) {
                        PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    } else null

                    for (ring in geom.polygonRings) {
                        if (ring.size < 3 || drawnPolygons >= 120) continue
                        drawnPolygons++
                        val stride = max(1, ring.size / 250)
                        val path = Path()
                        var first = true
                        var idx = 0
                        while (idx < ring.size) {
                            val o = geoToScreen(ring[idx], w, h)
                            if (first) {
                                path.moveTo(o.x, o.y)
                                first = false
                            } else {
                                path.lineTo(o.x, o.y)
                            }
                            idx += stride
                        }
                        path.close()
                        drawPath(path, color = strokeCol.copy(alpha = 0.14f))
                        drawPath(path, color = strokeCol.copy(alpha = 0.65f), style = Stroke(width = 1.6f))
                    }

                    for (line in geom.linePaths) {
                        if (line.size < 2) continue
                        val stride = max(1, line.size / 350)
                        val path = Path()
                        var first = true
                        var idx = 0
                        while (idx < line.size) {
                            val o = geoToScreen(line[idx], w, h)
                            if (first) {
                                path.moveTo(o.x, o.y)
                                first = false
                            } else {
                                path.lineTo(o.x, o.y)
                            }
                            idx += stride
                        }
                        if ((line.size - 1) % stride != 0) {
                            val lastO = geoToScreen(line.last(), w, h)
                            path.lineTo(lastO.x, lastO.y)
                        }
                        drawPath(
                            path = path,
                            color = strokeCol.copy(alpha = 0.85f),
                            style = Stroke(
                                width = if (geom.carriagewayClass == CarriagewayClass.SERVICE_ROAD) 1.5f else 2.2f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                                pathEffect = dashEffect
                            )
                        )
                    }
                }

                // 2. Generated / Approved Centreline
                if (centreline != null && centreline.points.size >= 2) {
                    val clPath = Path()
                    centreline.points.forEachIndexed { idx, pt ->
                        val o = geoToScreen(pt, w, h)
                        if (idx == 0) clPath.moveTo(o.x, o.y) else clPath.lineTo(o.x, o.y)
                    }
                    drawPath(
                        path = clPath,
                        color = centrelineColor,
                        style = Stroke(width = 3.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    // 3. Validation Range Highlight Band
                    if (validationRange != null && validationRange.coverageLengthMetres > 5.0) {
                        val rangePts = sampleSubPolyline(
                            centreline,
                            validationRange.rangeStartDistanceMetres,
                            validationRange.rangeEndDistanceMetres
                        )
                        if (rangePts.size >= 2) {
                            val rp = Path()
                            rangePts.forEachIndexed { i, pt ->
                                val o = geoToScreen(pt, w, h)
                                if (i == 0) rp.moveTo(o.x, o.y) else rp.lineTo(o.x, o.y)
                            }
                            drawPath(
                                path = rp,
                                color = rangeHighlightColor.copy(alpha = 0.35f),
                                style = Stroke(width = 12f, cap = StrokeCap.Round)
                            )
                        }
                    }

                    // 4. Verified Coverage Span (Green) & Unverified/Extrapolated Sections (Amber Dashed)
                    if (model != null) {
                        val verPts = sampleSubPolyline(
                            centreline,
                            model.verifiedCoverageStartDistMetres,
                            model.verifiedCoverageEndDistMetres
                        )
                        if (verPts.size >= 2) {
                            val vp = Path()
                            verPts.forEachIndexed { i, pt ->
                                val o = geoToScreen(pt, w, h)
                                if (i == 0) vp.moveTo(o.x, o.y) else vp.lineTo(o.x, o.y)
                            }
                            drawPath(
                                path = vp,
                                color = verifiedSpanColor,
                                style = Stroke(width = 4.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                        for (unv in model.unverifiedSections) {
                            val uPts = sampleSubPolyline(centreline, unv.startDistanceMetres, unv.endDistanceMetres)
                            if (uPts.size >= 2) {
                                val up = Path()
                                uPts.forEachIndexed { i, pt ->
                                    val o = geoToScreen(pt, w, h)
                                    if (i == 0) up.moveTo(o.x, o.y) else up.lineTo(o.x, o.y)
                                }
                                drawPath(
                                    path = up,
                                    color = unverifiedSpanColor,
                                    style = Stroke(
                                        width = 3.5f,
                                        cap = StrokeCap.Round,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                                    )
                                )
                            }
                        }
                    }

                    // 5. Chainage Station Labels along alignment (evenly decimated up to 6 labels)
                    val paint = Paint().apply {
                        isAntiAlias = true
                        color = labelTextColor.toArgb()
                        textSize = 24f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    }
                    val totalLen = centreline.totalLengthMetres
                    val stationCount = 5
                    for (s in 0..stationCount) {
                        val dist = totalLen * (s.toDouble() / stationCount.toDouble())
                        val pt = CentrelineGenerator.interpolatePointAtDistance(
                            centreline.points,
                            centreline.cumulativeDistancesMetres,
                            dist
                        )
                        val o = geoToScreen(pt, w, h)
                        val exCh = GlobalChainageCorrectionEngine.existingChainageAtDistance(pkg, centreline, dist)
                        val corrOff = model?.let { GlobalChainageCorrectionEngine.computeOffsetAtDistance(it, dist).first } ?: 0L
                        val label = if (showCorrectedLabels && model != null) {
                            com.example.model.Chainage(exCh + corrOff).format()
                        } else {
                            com.example.model.Chainage(exCh).format()
                        }
                        drawCircle(
                            color = if (showCorrectedLabels && model != null) verifiedSpanColor else centrelineColor,
                            radius = 4.5f,
                            center = o
                        )
                        drawContext.canvas.nativeCanvas.drawText(label, o.x + 8f, o.y - 8f, paint)
                    }

                    // 5b. Clear Start (Green) & End (Red) Endpoint Pins
                    val startScreen = geoToScreen(centreline.points.first(), w, h)
                    val endScreen = geoToScreen(centreline.points.last(), w, h)
                    drawCircle(color = Color(0xFF10B981), radius = 8f, center = startScreen)
                    drawCircle(color = Color.White, radius = 3f, center = startScreen)
                    drawCircle(color = Color(0xFFEF4444), radius = 8f, center = endScreen)
                    drawCircle(color = Color.White, radius = 3f, center = endScreen)
                    val endPaint = Paint().apply {
                        isAntiAlias = true
                        color = Color(0xFF10B981).toArgb()
                        textSize = 22f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    drawContext.canvas.nativeCanvas.drawText("START", startScreen.x - 24f, startScreen.y + 24f, endPaint)
                    endPaint.color = Color(0xFFEF4444).toArgb()
                    drawContext.canvas.nativeCanvas.drawText("END", endScreen.x - 16f, endScreen.y + 24f, endPaint)
                }

                // 6. Calibration Reference Pins
                for (ref in references) {
                    val o = geoToScreen(ref.snappedPoint, w, h)
                    val pinColor = when (ref.status) {
                        ReferenceValidationStatus.VERIFIED,
                        ReferenceValidationStatus.OFFSET_CONSISTENT -> verifiedSpanColor
                        ReferenceValidationStatus.OFFSET_VARIATION_DETECTED -> Color(0xFF38BDF8)
                        ReferenceValidationStatus.LOW_GPS_ACCURACY,
                        ReferenceValidationStatus.REVIEW_REQUIRED -> unverifiedSpanColor
                        ReferenceValidationStatus.INVALID_REFERENCE -> Color(0xFFEF4444)
                        ReferenceValidationStatus.GPS_MATCH_PENDING -> Color(0xFF94A3B8)
                    }
                    drawCircle(color = pinColor.copy(alpha = 0.25f), radius = 15f, center = o)
                    drawCircle(color = pinColor, radius = 7.5f, center = o)
                    drawCircle(color = Color.White, radius = 3f, center = o)
                }

                // 7. Live GPS Position Dot
                if (liveGpsPoint != null) {
                    val gpsO = geoToScreen(liveGpsPoint, w, h)
                    drawCircle(color = Color(0xFF3B82F6).copy(alpha = 0.25f), radius = 16f, center = gpsO)
                    drawCircle(color = Color(0xFF3B82F6), radius = 7f, center = gpsO)
                    drawCircle(color = Color.White, radius = 2.8f, center = gpsO)
                }

                // 8. Selected Inspection Crosshair
                if (selectedInspection != null) {
                    val selO = geoToScreen(selectedInspection.point, w, h)
                    drawCircle(
                        color = Color(0xFFEC4899),
                        radius = 12f,
                        center = selO,
                        style = Stroke(width = 2.5f)
                    )
                    drawCircle(color = Color(0xFFEC4899), radius = 4f, center = selO)
                }
            }

            // Mode badge (top-left)
            Surface(
                color = (if (mapPickMode) colors.accent else colors.surface).copy(alpha = 0.92f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            ) {
                Text(
                    text = if (mapPickMode) "Tap alignment to pick reference location" else "Pan / zoom • Tap to inspect chainage",
                    color = if (mapPickMode) colors.onAccent else colors.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Zoom / Fit Controls (top-right)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MapMiniButton(icon = Icons.Default.Add, desc = "Zoom in") {
                    zoom = (zoom * 1.35f).coerceAtMost(12f)
                }
                MapMiniButton(icon = Icons.Default.Remove, desc = "Zoom out") {
                    zoom = (zoom / 1.35f).coerceAtLeast(0.6f)
                }
                MapMiniButton(icon = Icons.Default.CenterFocusStrong, desc = "Fit alignment") {
                    zoom = 1f
                    panOffset = Offset.Zero
                }
            }
        }

        // Compact Legend Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendDot(centrelineColor, "Centreline")
            LegendDot(lhsColor, "LHS")
            LegendDot(rhsColor, "RHS")
            LegendDot(verifiedSpanColor, "Verified")
            LegendDot(unverifiedSpanColor, "Extrap/Unver.")
        }
    }
}

@Composable
private fun MapMiniButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit
) {
    val colors = CtecsTheme.colors
    Surface(
        color = colors.surface.copy(alpha = 0.92f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .size(30.dp)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(8.dp))
    ) {
        IconButton(onClick = onClick, modifier = Modifier.fillMaxSize()) {
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = colors.textPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val colors = CtecsTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 10.sp
        )
    }
}

private fun sampleSubPolyline(
    centreline: CentrelineResult,
    startDist: Double,
    endDist: Double
): List<GeoPoint> {
    if (centreline.points.size < 2 || endDist <= startDist + 1.0) return emptyList()
    val safeStart = startDist.coerceIn(0.0, centreline.totalLengthMetres)
    val safeEnd = endDist.coerceIn(safeStart, centreline.totalLengthMetres)
    val steps = 28
    val result = ArrayList<GeoPoint>(steps + 1)
    for (i in 0..steps) {
        val d = safeStart + (safeEnd - safeStart) * (i.toDouble() / steps.toDouble())
        result.add(
            CentrelineGenerator.interpolatePointAtDistance(
                centreline.points,
                centreline.cumulativeDistancesMetres,
                d
            )
        )
    }
    return result
}
