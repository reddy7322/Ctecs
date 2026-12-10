package com.example.ui.map

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GeoPoint
import com.example.model.RouteData
import com.example.ui.theme.CtecsTheme
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Display-Only Offline KMZ/KML Centreline Mini Map for the CTECS Home Page.
 *
 * Strictly enforces:
 * - 100% Display-Only: ZERO clicks, ZERO gestures, ZERO buttons, ZERO callbacks, ZERO state mutations.
 * - Offline vector rendering from locally imported KMZ/KML geometry (ZERO map tiles, satellite imagery,
 *   POIs, 3D elements, or unnecessary clutter).
 * - AMOLED pure black (#000000) theme with CTECS blue accent (#00A8FF).
 * - Actual KMZ/KML centreline geometry with geodesic 500 m (subtle animated) and 1 km (glowing milestone)
 *   calculated markers strictly along route distance.
 * - Distinct visual styling for genuine source physical kilometre stones and mile stones when present
 *   in the imported KMZ/KML file (never invented if absent).
 * - Prominent CTECS blue live GPS location indicator.
 */
@Composable
fun HomeKmzCentrelineMiniMap(
    routeData: RouteData?,
    location: GeoPoint?,
    gpsAccuracy: Float,
    bearing: Float?,
    isVisible: Boolean = true,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val canvasBg = if (isDark) Color(0xFF000000) else Color(0xFFF5F8FC)
    val borderColor = if (isDark) Color(0xFF141C26) else c.subtleSeparator
    val ctecsBlue = if (isDark) Color(0xFF00A8FF) else c.accent
    val sourceKmColor = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val sourceMileColor = Color(0xFFF59E0B)

    // Pure read-only geometry & distance-marker derivation from imported KMZ/KML
    val mapModel = remember(
        routeData?.id,
        routeData?.selectedAlignmentId,
        routeData?.alignments?.size,
        routeData?.markers?.size
    ) {
        KmzCentrelineMiniMapEngine.buildModel(routeData)
    }

    val origin = remember(
        mapModel.routeId,
        mapModel.primaryCentrelinePoints.size,
        location?.latitude,
        location?.longitude
    ) {
        when {
            location != null -> location
            mapModel.primaryCentrelinePoints.isNotEmpty() ->
                mapModel.primaryCentrelinePoints[mapModel.primaryCentrelinePoints.size / 2]
            else -> null
        }
    }

    // Preserve exact centreline geometry (cap vertex drawing stride only for extreme 50k+ CAD files)
    val projectedPrimary = remember(mapModel, origin) {
        val o = origin ?: return@remember emptyList<LocalMetricPoint>()
        val pts = mapModel.primaryCentrelinePoints
        if (pts.isEmpty()) return@remember emptyList<LocalMetricPoint>()
        val stride = max(1, pts.size / 2000)
        buildList {
            for (i in pts.indices step stride) {
                add(KmzCentrelineMiniMapEngine.projectToLocalMetres(pts[i], o))
            }
            if (pts.size > 1 && (pts.size - 1) % stride != 0) {
                add(KmzCentrelineMiniMapEngine.projectToLocalMetres(pts.last(), o))
            }
        }
    }

    val projectedSecondary = remember(mapModel, origin) {
        val o = origin ?: return@remember emptyList<List<LocalMetricPoint>>()
        mapModel.secondaryAlignments.map { poly ->
            val stride = max(1, poly.size / 1200)
            buildList {
                for (i in poly.indices step stride) {
                    add(KmzCentrelineMiniMapEngine.projectToLocalMetres(poly[i], o))
                }
                if (poly.size > 1 && (poly.size - 1) % stride != 0) {
                    add(KmzCentrelineMiniMapEngine.projectToLocalMetres(poly.last(), o))
                }
            }
        }
    }

    val projected500m = remember(mapModel, origin) {
        val o = origin ?: return@remember emptyList<Pair<LocalMetricPoint, CentrelineMiniMapMarker>>()
        mapModel.calculated500mMarkers.map { m ->
            KmzCentrelineMiniMapEngine.projectToLocalMetres(m.point, o) to m
        }
    }

    val projected1km = remember(mapModel, origin) {
        val o = origin ?: return@remember emptyList<Pair<LocalMetricPoint, CentrelineMiniMapMarker>>()
        mapModel.calculated1kmMarkers.map { m ->
            KmzCentrelineMiniMapEngine.projectToLocalMetres(m.point, o) to m
        }
    }

    val projectedSourceStones = remember(mapModel, origin) {
        val o = origin ?: return@remember emptyList<Pair<LocalMetricPoint, CentrelineMiniMapMarker>>()
        mapModel.sourcePhysicalStones.map { m ->
            KmzCentrelineMiniMapEngine.projectToLocalMetres(m.point, o) to m
        }
    }

    val projectedGps = remember(location?.latitude, location?.longitude, origin) {
        val o = origin ?: return@remember null
        val loc = location ?: return@remember null
        KmzCentrelineMiniMapEngine.projectToLocalMetres(loc, o)
    }

    // Purely visual animations (zero interaction or functional side effects)
    val shouldAnimate = isVisible && animationsEnabled
    val pulsePhase = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "home_kmz_minimap_visual_pulse")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "milestone_glow_phase"
        ).value
    } else {
        0.5f
    }

    val gpsPulsePhase = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "home_kmz_gps_pulse")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "gps_ring_phase"
        ).value
    } else {
        0.35f
    }

    val animGpsX by animateFloatAsState(
        targetValue = (projectedGps?.xMetres ?: 0.0).toFloat(),
        animationSpec = tween(durationMillis = if (shouldAnimate) 240 else 0),
        label = "home_minimap_gps_x"
    )
    val animGpsY by animateFloatAsState(
        targetValue = (projectedGps?.yMetres ?: 0.0).toFloat(),
        animationSpec = tween(durationMillis = if (shouldAnimate) 240 else 0),
        label = "home_minimap_gps_y"
    )

    val milestoneLabelPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark) Color(0xFF7DD3FC).toArgb() else Color(0xFF0369A1).toArgb()
        }
    }
    val stoneLabelPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            textSize = 23f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark) Color(0xFFF1F5F9).toArgb() else Color(0xFF0F172A).toArgb()
        }
    }

    val hasCentreline = projectedPrimary.size >= 2
    val hasGps = projectedGps != null

    // Strictly display-only container: zero clickable, zero pointerInput, zero interactive controls
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(canvasBg)
            .border(0.75.dp, borderColor, RoundedCornerShape(16.dp))
            .testTag("home_kmz_centreline_mini_map")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("home_kmz_centreline_canvas")
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            drawRect(color = canvasBg)

            if (!hasCentreline && !hasGps) {
                // Minimalist dashed centreline placeholder when no KMZ/KML or GPS is available
                val midY = h * 0.5f
                drawLine(
                    color = ctecsBlue.copy(alpha = 0.28f),
                    start = Offset(w * 0.14f, midY),
                    end = Offset(w * 0.86f, midY),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                )
                return@Canvas
            }

            val gpsMetric = if (hasGps) {
                LocalMetricPoint(animGpsX.toDouble(), animGpsY.toDouble())
            } else {
                null
            }
            val (centerX, centerY, spanMetres) = KmzCentrelineMiniMapEngine.computeViewportFrame(
                projectedCentreline = projectedPrimary,
                projectedGps = gpsMetric
            )
            val pxPerMetre = (min(w, h) * 0.80f / spanMetres).toFloat()

            fun toScreen(pt: LocalMetricPoint): Offset {
                val sx = (w * 0.5f) + ((pt.xMetres - centerX) * pxPerMetre).toFloat()
                val sy = (h * 0.5f) + ((pt.yMetres - centerY) * pxPerMetre).toFloat()
                return Offset(sx, sy)
            }

            // 1. Secondary parallel alignments (e.g., dual carriageway / service road) if present
            for (poly in projectedSecondary) {
                if (poly.size < 2) continue
                val secPath = Path()
                poly.forEachIndexed { idx, pt ->
                    val p = toScreen(pt)
                    if (idx == 0) secPath.moveTo(p.x, p.y) else secPath.lineTo(p.x, p.y)
                }
                drawPath(
                    path = secPath,
                    color = ctecsBlue.copy(alpha = if (isDark) 0.28f else 0.24f),
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // 2. Actual imported KMZ/KML primary road centreline (original geometry)
            if (hasCentreline) {
                val clPath = Path()
                projectedPrimary.forEachIndexed { idx, pt ->
                    val p = toScreen(pt)
                    if (idx == 0) clPath.moveTo(p.x, p.y) else clPath.lineTo(p.x, p.y)
                }
                // Soft CTECS blue glow
                drawPath(
                    path = clPath,
                    color = ctecsBlue.copy(alpha = if (isDark) 0.20f else 0.14f),
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // Crisp primary centreline
                drawPath(
                    path = clPath,
                    color = ctecsBlue,
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            val marginPx = 20f

            // 3. Calculated 500 m markers along actual centreline geometry (subtle animated visual)
            val subtleHaloRadius = (3.4f + 1.4f * pulsePhase).dp.toPx()
            val subtleHaloAlpha = 0.16f + 0.14f * pulsePhase
            for ((pt, _) in projected500m) {
                val pos = toScreen(pt)
                if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue
                drawCircle(
                    color = ctecsBlue.copy(alpha = subtleHaloAlpha),
                    radius = subtleHaloRadius,
                    center = pos
                )
                drawCircle(
                    color = canvasBg,
                    radius = 2.3.dp.toPx(),
                    center = pos
                )
                drawCircle(
                    color = ctecsBlue.copy(alpha = 0.82f),
                    radius = 1.6.dp.toPx(),
                    center = pos
                )
            }

            // 4. Calculated 1 km milestone markers along actual centreline geometry (glowing pulse animation)
            val kmGlowRadius = (6.5f + 3.0f * pulsePhase).dp.toPx()
            val kmGlowAlpha = 0.14f + 0.20f * pulsePhase
            var lastLabelPos: Offset? = null
            val minLabelDistPx = 62.dp.toPx()

            for ((pt, marker) in projected1km) {
                val pos = toScreen(pt)
                if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue
                // Gentle pulse/glow halo
                drawCircle(
                    color = ctecsBlue.copy(alpha = kmGlowAlpha),
                    radius = kmGlowRadius,
                    center = pos
                )
                // Crisp milestone ring & core
                drawCircle(
                    color = if (isDark) Color.White.copy(alpha = 0.92f) else canvasBg,
                    radius = 3.8.dp.toPx(),
                    center = pos
                )
                drawCircle(
                    color = ctecsBlue,
                    radius = 2.7.dp.toPx(),
                    center = pos
                )

                val prev = lastLabelPos
                if (prev == null || hypot(pos.x - prev.x, pos.y - prev.y) >= minLabelDistPx) {
                    if (pos.x in 12f..(w - 52f) && pos.y in 18f..(h - 10f)) {
                        drawContext.canvas.nativeCanvas.drawText(
                            marker.label,
                            pos.x + 6.dp.toPx(),
                            pos.y - 5.dp.toPx(),
                            milestoneLabelPaint
                        )
                        lastLabelPos = pos
                    }
                }
            }

            // 5. Physical source kilometre stones & mile stones (ONLY when present in source KMZ/KML)
            // Rendered as distinct rotated diamond pillars so they are immediately distinguishable
            // from calculated circular 500 m / 1 km distance markers.
            var lastStoneLabelPos: Offset? = null
            for ((pt, stone) in projectedSourceStones) {
                val pos = toScreen(pt)
                if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue

                val isMile = stone.kind == CentrelineMarkerKind.SOURCE_MILE_STONE
                val fill = if (isMile) sourceMileColor else sourceKmColor
                val r = (if (isMile) 4.8f else 4.3f).dp.toPx()

                val diamond = Path().apply {
                    moveTo(pos.x, pos.y - r)
                    lineTo(pos.x + r, pos.y)
                    lineTo(pos.x, pos.y + r)
                    lineTo(pos.x - r, pos.y)
                    close()
                }
                drawPath(path = diamond, color = fill)
                drawPath(
                    path = diamond,
                    color = if (isMile) Color(0xFF78350F) else ctecsBlue,
                    style = Stroke(width = 1.2.dp.toPx())
                )

                val prevStone = lastStoneLabelPos
                val prevKm = lastLabelPos
                val clearOfPrevStone = prevStone == null || hypot(pos.x - prevStone.x, pos.y - prevStone.y) >= 58.dp.toPx()
                val clearOfPrevKm = prevKm == null || hypot(pos.x - prevKm.x, pos.y - prevKm.y) >= 42.dp.toPx()
                if (clearOfPrevStone && clearOfPrevKm && pos.x in 12f..(w - 60f) && pos.y in 20f..(h - 10f)) {
                    drawContext.canvas.nativeCanvas.drawText(
                        stone.label,
                        pos.x + 7.dp.toPx(),
                        pos.y + 4.dp.toPx(),
                        stoneLabelPaint
                    )
                    lastStoneLabelPos = pos
                }
            }

            // 6. Prominent CTECS Blue Current GPS Location Indicator
            if (gpsMetric != null) {
                val gPos = toScreen(gpsMetric)
                // Expanding soft CTECS blue pulse ring
                val ringRadius = (10f + 12f * gpsPulsePhase).dp.toPx()
                val ringAlpha = (1f - gpsPulsePhase) * 0.42f
                drawCircle(
                    color = ctecsBlue.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = gPos
                )
                // Subtle static accuracy/presence halo
                val haloR = if (gpsAccuracy > 0f && gpsAccuracy.isFinite()) {
                    (gpsAccuracy * 0.4f).coerceIn(9f, 18f).dp.toPx()
                } else {
                    11.dp.toPx()
                }
                drawCircle(
                    color = ctecsBlue.copy(alpha = 0.22f),
                    radius = haloR,
                    center = gPos
                )

                // Subtle directional heading chevron when bearing is available
                if (bearing != null && bearing.isFinite()) {
                    val rad = Math.toRadians((bearing - 90f).toDouble())
                    val tipDist = 12.5.dp.toPx()
                    val wingDist = 6.2.dp.toPx()
                    val wingSpread = Math.toRadians(136.0)
                    val tip = Offset(
                        gPos.x + (cos(rad) * tipDist).toFloat(),
                        gPos.y + (sin(rad) * tipDist).toFloat()
                    )
                    val leftWing = Offset(
                        gPos.x + (cos(rad + wingSpread) * wingDist).toFloat(),
                        gPos.y + (sin(rad + wingSpread) * wingDist).toFloat()
                    )
                    val rightWing = Offset(
                        gPos.x + (cos(rad - wingSpread) * wingDist).toFloat(),
                        gPos.y + (sin(rad - wingSpread) * wingDist).toFloat()
                    )
                    val arrow = Path().apply {
                        moveTo(tip.x, tip.y)
                        lineTo(leftWing.x, leftWing.y)
                        lineTo(gPos.x, gPos.y)
                        lineTo(rightWing.x, rightWing.y)
                        close()
                    }
                    drawPath(path = arrow, color = ctecsBlue)
                }

                // Crisp high-contrast outer ring + prominent CTECS blue core
                drawCircle(
                    color = Color.White,
                    radius = 6.2.dp.toPx(),
                    center = gPos
                )
                drawCircle(
                    color = ctecsBlue,
                    radius = 4.4.dp.toPx(),
                    center = gPos
                )
            }
        }

        // Minimalist non-interactive status caption ONLY when no KMZ centreline is loaded
        if (!hasCentreline) {
            Text(
                text = if (hasGps) "Import KMZ/KML to display centreline" else "No KMZ/KML centreline loaded",
                color = c.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
            )
        }
    }
}
