package com.example.ui.map

import android.graphics.Paint
import android.graphics.RectF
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GeoPoint
import com.example.model.MiniMapOrientationMode
import com.example.model.RouteData
import com.example.ui.theme.CtecsTheme
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Smart Google Maps-Inspired Display-Only Offline KMZ/KML Centreline Mini Map for CTECS.
 *
 * Strictly enforces:
 * - 100% Display-Only: ZERO clicks, ZERO gestures, ZERO buttons, ZERO callbacks, ZERO state mutations.
 * - Offline vector rendering from locally imported KMZ/KML geometry (ZERO map tiles, satellite imagery,
 *   POIs, 3D clutter, or network dependencies).
 * - AMOLED pure black (#000000) theme with layered road casing, carriageway differentiation, and
 *   luminous CTECS blue (#00A8FF) centreline & navigation indicator.
 * - Smooth adaptive zoom (walking -> highway), Direction-Up & North-Up orientation with forward
 *   look-ahead framing, upright de-cluttered labels, geodesic 500 m subtle animated markers,
 *   glowing 1 km milestones with approach highlight, and distinct genuine source physical km/mile stones.
 * - Prominent Google Maps-style CTECS blue live GPS puck with scaled accuracy circle, directional
 *   heading cone, smooth motion, and clear weak/unavailable GPS visual state.
 */
@Composable
fun HomeKmzCentrelineMiniMap(
    routeData: RouteData?,
    location: GeoPoint?,
    gpsAccuracy: Float,
    bearing: Float?,
    isVisible: Boolean = true,
    animationsEnabled: Boolean = true,
    speedMps: Float? = null,
    isGpsWeakOrUnavailable: Boolean = false,
    gpsStatusLabel: String? = null,
    orientationMode: MiniMapOrientationMode = MiniMapOrientationMode.DIRECTION_UP,
    sideLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val canvasBg = if (isDark) Color(0xFF000000) else Color(0xFFF3F6FA)
    val borderColor = if (isDark) Color(0xFF152030) else c.subtleSeparator
    val ctecsBlue = if (isDark) Color(0xFF00A8FF) else c.accent
    val roadCasingOuter = if (isDark) Color(0xFF1B2B40) else Color(0xFFB8C7D9)
    val roadCasingFill = if (isDark) Color(0xFF0C1420) else Color(0xFFE3ECF5)
    val secondaryRoadColor = if (isDark) Color(0xFF284361) else Color(0xFF8AA4BF)
    val serviceRoadColor = if (isDark) Color(0xFF1E3044) else Color(0xFFA7B8C9)
    val sourceKmColor = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val sourceMileColor = Color(0xFFF59E0B)
    val gpsWarningAmber = Color(0xFFF59E0B)

    val isWeakGps = isGpsWeakOrUnavailable || (gpsAccuracy.isFinite() && gpsAccuracy > 25f)
    val gpsAccentColor = if (isWeakGps) gpsWarningAmber else ctecsBlue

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
        val o = origin ?: return@remember emptyList<Pair<String, List<LocalMetricPoint>>>()
        val geoms = mapModel.secondaryAlignmentGeometries
        if (geoms.isNotEmpty()) {
            geoms.map { g ->
                val poly = g.points
                val stride = max(1, poly.size / 1200)
                val pts = buildList {
                    for (i in poly.indices step stride) {
                        add(KmzCentrelineMiniMapEngine.projectToLocalMetres(poly[i], o))
                    }
                    if (poly.size > 1 && (poly.size - 1) % stride != 0) {
                        add(KmzCentrelineMiniMapEngine.projectToLocalMetres(poly.last(), o))
                    }
                }
                g.carriagewayType to pts
            }
        } else {
            mapModel.secondaryAlignments.map { poly ->
                val stride = max(1, poly.size / 1200)
                val pts = buildList {
                    for (i in poly.indices step stride) {
                        add(KmzCentrelineMiniMapEngine.projectToLocalMetres(poly[i], o))
                    }
                    if (poly.size > 1 && (poly.size - 1) % stride != 0) {
                        add(KmzCentrelineMiniMapEngine.projectToLocalMetres(poly.last(), o))
                    }
                }
                "SECONDARY" to pts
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
        animationSpec = tween(durationMillis = if (shouldAnimate) 260 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_gps_x"
    )
    val animGpsY by animateFloatAsState(
        targetValue = (projectedGps?.yMetres ?: 0.0).toFloat(),
        animationSpec = tween(durationMillis = if (shouldAnimate) 260 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_gps_y"
    )

    val gpsMetricForFrame = if (projectedGps != null) {
        LocalMetricPoint(animGpsX.toDouble(), animGpsY.toDouble())
    } else {
        null
    }

    val smartViewport = remember(
        projectedPrimary,
        projectedGps?.xMetres,
        projectedGps?.yMetres,
        speedMps,
        gpsAccuracy,
        bearing,
        orientationMode
    ) {
        KmzCentrelineMiniMapEngine.computeSmartViewport(
            projectedCentreline = projectedPrimary,
            projectedGps = projectedGps,
            speedMps = speedMps,
            gpsAccuracyMetres = gpsAccuracy,
            bearingDegrees = bearing,
            orientationMode = orientationMode
        )
    }

    // Smooth shortest-angle map rotation & adaptive zoom transitions
    var unwrappedRotation by remember { mutableFloatStateOf(smartViewport.rotationDegrees) }
    LaunchedEffect(smartViewport.rotationDegrees) {
        unwrappedRotation = MiniMapViewportMath.unwrapShortestAngle(
            unwrappedRotation,
            smartViewport.rotationDegrees
        )
    }
    val animatedRotationDeg by animateFloatAsState(
        targetValue = unwrappedRotation,
        animationSpec = tween(durationMillis = if (shouldAnimate) 280 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_rotation"
    )
    val animatedSpanMetres by animateFloatAsState(
        targetValue = smartViewport.spanMetres.toFloat(),
        animationSpec = tween(durationMillis = if (shouldAnimate) 420 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_span"
    )

    val milestoneLabelPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            textSize = 23f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark) Color(0xFFE0F2FE).toArgb() else Color(0xFF0C4A6E).toArgb()
        }
    }
    val milestonePillBgPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            color = if (isDark) Color(0xD907111C).toArgb() else Color(0xE6FFFFFF).toArgb()
            style = Paint.Style.FILL
        }
    }
    val milestonePillBorderPaint = remember(isDark, ctecsBlue) {
        Paint().apply {
            isAntiAlias = true
            color = ctecsBlue.copy(alpha = if (isDark) 0.55f else 0.45f).toArgb()
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
    }
    val stoneLabelPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark) Color(0xFFF8FAFC).toArgb() else Color(0xFF0F172A).toArgb()
        }
    }
    val label500mPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            textSize = 19f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            color = if (isDark) Color(0xFF7DD3FC).copy(alpha = 0.78f).toArgb() else Color(0xFF0369A1).toArgb()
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
                val midY = h * 0.5f
                drawLine(
                    color = roadCasingOuter.copy(alpha = 0.35f),
                    start = Offset(w * 0.14f, midY),
                    end = Offset(w * 0.86f, midY),
                    strokeWidth = 9.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = ctecsBlue.copy(alpha = 0.40f),
                    start = Offset(w * 0.14f, midY),
                    end = Offset(w * 0.86f, midY),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                )
                return@Canvas
            }

            // Recompute look-ahead camera center smoothly synced with animated GPS position
            val activeCenterX: Double
            val activeCenterY: Double
            if (gpsMetricForFrame != null && smartViewport.isDirectionUpActive && smartViewport.effectiveBearingDegrees != null) {
                val lookAheadM = animatedSpanMetres.toDouble() * 0.14
                val bRad = Math.toRadians(smartViewport.effectiveBearingDegrees.toDouble())
                activeCenterX = gpsMetricForFrame.xMetres + sin(bRad) * lookAheadM
                activeCenterY = gpsMetricForFrame.yMetres - cos(bRad) * lookAheadM
            } else if (gpsMetricForFrame != null && (!hasCentreline || smartViewport.spanMetres <= 3_500.0)) {
                activeCenterX = gpsMetricForFrame.xMetres
                activeCenterY = gpsMetricForFrame.yMetres
            } else {
                activeCenterX = smartViewport.centerXMetres
                activeCenterY = smartViewport.centerYMetres
            }

            val pxPerMetre = (min(w, h) * 0.84f / animatedSpanMetres.coerceAtLeast(180f))
            val rotRad = Math.toRadians(animatedRotationDeg.toDouble())
            val cosR = cos(rotRad)
            val sinR = sin(rotRad)
            val halfW = w * 0.5f
            val halfH = h * 0.5f

            fun toScreen(pt: LocalMetricPoint): Offset {
                val rx = (pt.xMetres - activeCenterX) * pxPerMetre
                val ry = (pt.yMetres - activeCenterY) * pxPerMetre
                val sx = halfW + (rx * cosR - ry * sinR).toFloat()
                val sy = halfH + (rx * sinR + ry * cosR).toFloat()
                return Offset(sx, sy)
            }

            val detailLevel = smartViewport.detailLevel

            // 1. Secondary parallel alignments (dual carriageway / service roads) with carriageway differentiation
            for ((cwType, poly) in projectedSecondary) {
                if (poly.size < 2) continue
                val secPath = Path()
                poly.forEachIndexed { idx, pt ->
                    val p = toScreen(pt)
                    if (idx == 0) secPath.moveTo(p.x, p.y) else secPath.lineTo(p.x, p.y)
                }
                val isService = cwType.contains("SERVICE", ignoreCase = true)
                val secStrokeWidth = if (isService) 4.0.dp.toPx() else 6.0.dp.toPx()
                drawPath(
                    path = secPath,
                    color = roadCasingFill.copy(alpha = 0.85f),
                    style = Stroke(width = secStrokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = secPath,
                    color = if (isService) serviceRoadColor else secondaryRoadColor,
                    style = Stroke(
                        width = if (isService) 1.5.dp.toPx() else 2.0.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            // 2. Actual imported KMZ/KML primary road corridor (Google Maps-inspired layered road casing + centreline)
            if (hasCentreline) {
                val clPath = Path()
                projectedPrimary.forEachIndexed { idx, pt ->
                    val p = toScreen(pt)
                    if (idx == 0) clPath.moveTo(p.x, p.y) else clPath.lineTo(p.x, p.y)
                }
                val roadWidthPx = when (detailLevel) {
                    MiniMapDetailLevel.CLOSE -> 13.dp.toPx()
                    MiniMapDetailLevel.MEDIUM -> 10.dp.toPx()
                    MiniMapDetailLevel.OVERVIEW -> 7.5.dp.toPx()
                }
                // Soft ambient route aura
                drawPath(
                    path = clPath,
                    color = ctecsBlue.copy(alpha = if (isDark) 0.14f else 0.10f),
                    style = Stroke(width = roadWidthPx + 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // Crisp outer road shoulders
                drawPath(
                    path = clPath,
                    color = roadCasingOuter,
                    style = Stroke(width = roadWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // Dark asphalt carriageway surface
                drawPath(
                    path = clPath,
                    color = roadCasingFill,
                    style = Stroke(width = (roadWidthPx - 2.4.dp.toPx()).coerceAtLeast(3f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // Subtle dashed lane divider on close zoom
                if (detailLevel == MiniMapDetailLevel.CLOSE) {
                    drawPath(
                        path = clPath,
                        color = ctecsBlue.copy(alpha = if (isDark) 0.30f else 0.22f),
                        style = Stroke(
                            width = 4.2.dp.toPx(),
                            cap = StrokeCap.Butt,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 14f), 0f)
                        )
                    )
                }
                // Luminous CTECS blue active road centreline
                drawPath(
                    path = clPath,
                    color = ctecsBlue,
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            val marginPx = 22f
            val placedLabels = ArrayList<Offset>(16)

            fun canPlaceLabel(pos: Offset, minDistPx: Float): Boolean {
                if (pos.x !in 14f..(w - 58f) || pos.y !in 22f..(h - 12f)) return false
                for (prev in placedLabels) {
                    if (hypot(pos.x - prev.x, pos.y - prev.y) < minDistPx) return false
                }
                return true
            }

            // 3. Calculated 500 m markers along actual geodesic centreline (decluttered at OVERVIEW zoom)
            if (detailLevel != MiniMapDetailLevel.OVERVIEW) {
                val subtleHaloRadius = (3.4f + 1.3f * pulsePhase).dp.toPx()
                val subtleHaloAlpha = 0.15f + 0.14f * pulsePhase
                val min500mLabelDist = 66.dp.toPx()
                for ((pt, marker) in projected500m) {
                    val pos = toScreen(pt)
                    if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue
                    drawCircle(
                        color = ctecsBlue.copy(alpha = subtleHaloAlpha),
                        radius = subtleHaloRadius,
                        center = pos
                    )
                    drawCircle(
                        color = canvasBg,
                        radius = 2.4.dp.toPx(),
                        center = pos
                    )
                    drawCircle(
                        color = ctecsBlue.copy(alpha = 0.85f),
                        radius = 1.6.dp.toPx(),
                        center = pos
                    )
                    if (detailLevel == MiniMapDetailLevel.CLOSE && canPlaceLabel(pos, min500mLabelDist)) {
                        drawContext.canvas.nativeCanvas.drawText(
                            marker.label,
                            pos.x + 6.dp.toPx(),
                            pos.y + 4.dp.toPx(),
                            label500mPaint
                        )
                        placedLabels.add(pos)
                    }
                }
            }

            // 4. Calculated 1 km milestone markers (glowing pulse + subtle approach highlight + upright pill label)
            val baseKmGlowRadius = (6.5f + 2.8f * pulsePhase).dp.toPx()
            val baseKmGlowAlpha = 0.15f + 0.20f * pulsePhase
            val minKmLabelDist = 64.dp.toPx()
            val padH = 5.dp.toPx()
            val padV = 2.5.dp.toPx()
            val pillCorner = 5.dp.toPx()

            for ((pt, marker) in projected1km) {
                val pos = toScreen(pt)
                if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue

                val isApproaching = KmzCentrelineMiniMapEngine.isApproachingMilestone(gpsMetricForFrame, pt)
                val glowR = if (isApproaching) baseKmGlowRadius * 1.45f else baseKmGlowRadius
                val glowA = if (isApproaching) (baseKmGlowAlpha + 0.18f).coerceAtMost(0.55f) else baseKmGlowAlpha

                drawCircle(
                    color = ctecsBlue.copy(alpha = glowA),
                    radius = glowR,
                    center = pos
                )
                drawCircle(
                    color = if (isDark) Color.White.copy(alpha = 0.94f) else canvasBg,
                    radius = if (isApproaching) 4.4.dp.toPx() else 3.8.dp.toPx(),
                    center = pos
                )
                drawCircle(
                    color = ctecsBlue,
                    radius = if (isApproaching) 3.1.dp.toPx() else 2.6.dp.toPx(),
                    center = pos
                )

                if (canPlaceLabel(pos, minKmLabelDist)) {
                    val label = marker.label
                    val tw = milestoneLabelPaint.measureText(label)
                    val th = milestoneLabelPaint.textSize
                    val lx = pos.x + 7.dp.toPx()
                    val ly = pos.y - 4.dp.toPx()
                    val rect = RectF(
                        lx - padH,
                        ly - th + 2f - padV,
                        lx + tw + padH,
                        ly + padV + 2f
                    )
                    drawContext.canvas.nativeCanvas.drawRoundRect(rect, pillCorner, pillCorner, milestonePillBgPaint)
                    drawContext.canvas.nativeCanvas.drawRoundRect(rect, pillCorner, pillCorner, milestonePillBorderPaint)
                    drawContext.canvas.nativeCanvas.drawText(label, lx, ly, milestoneLabelPaint)
                    placedLabels.add(pos)
                }
            }

            // 5. Genuine physical source kilometre stones & mile stones (ONLY when present in source KMZ/KML)
            val minStoneLabelDist = 56.dp.toPx()
            for ((pt, stone) in projectedSourceStones) {
                val pos = toScreen(pt)
                if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue

                val isMile = stone.kind == CentrelineMarkerKind.SOURCE_MILE_STONE
                val fill = if (isMile) sourceMileColor else sourceKmColor
                val r = (if (isMile) 5.0f else 4.5f).dp.toPx()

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
                    style = Stroke(width = 1.3.dp.toPx())
                )

                if (canPlaceLabel(pos, minStoneLabelDist)) {
                    drawContext.canvas.nativeCanvas.drawText(
                        stone.label,
                        pos.x + 7.dp.toPx(),
                        pos.y + 4.dp.toPx(),
                        stoneLabelPaint
                    )
                    placedLabels.add(pos)
                }
            }

            // 6. Prominent Google Maps-Style CTECS Blue Live GPS Puck + Accuracy Circle + Heading Cone
            if (gpsMetricForFrame != null) {
                val gPos = toScreen(gpsMetricForFrame)

                // True ground-scaled GPS accuracy circle (clamped cleanly so it never overwhelms the mini map)
                val scaledAccRadius = if (gpsAccuracy.isFinite() && gpsAccuracy > 0f) {
                    (gpsAccuracy * pxPerMetre).coerceIn(10.dp.toPx(), min(w, h) * 0.28f)
                } else {
                    12.dp.toPx()
                }
                drawCircle(
                    color = gpsAccentColor.copy(alpha = if (isWeakGps) 0.16f else 0.14f),
                    radius = scaledAccRadius,
                    center = gPos
                )
                drawCircle(
                    color = gpsAccentColor.copy(alpha = if (isWeakGps) 0.45f else 0.34f),
                    radius = scaledAccRadius,
                    center = gPos,
                    style = Stroke(width = 1.1.dp.toPx())
                )

                // Expanding gentle presence pulse ring
                val ringRadius = (9f + 13f * gpsPulsePhase).dp.toPx()
                val ringAlpha = (1f - gpsPulsePhase) * 0.42f
                drawCircle(
                    color = gpsAccentColor.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = gPos
                )

                // Google Maps-style directional heading beam & crisp arrow when bearing is available
                val effectiveScreenBearingDeg = smartViewport.effectiveBearingDegrees?.let { rawB ->
                    rawB + animatedRotationDeg
                }
                if (effectiveScreenBearingDeg != null && !isWeakGps) {
                    // Soft translucent directional beam cone
                    val coneRadius = 24.dp.toPx()
                    val startAngleDeg = effectiveScreenBearingDeg - 90f - 28f
                    drawArc(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                gpsAccentColor.copy(alpha = 0.42f),
                                gpsAccentColor.copy(alpha = 0.0f)
                            ),
                            center = gPos,
                            radius = coneRadius
                        ),
                        startAngle = startAngleDeg,
                        sweepAngle = 56f,
                        useCenter = true,
                        topLeft = Offset(gPos.x - coneRadius, gPos.y - coneRadius),
                        size = Size(coneRadius * 2f, coneRadius * 2f)
                    )

                    // Crisp heading chevron pointer
                    val rad = Math.toRadians((effectiveScreenBearingDeg - 90f).toDouble())
                    val tipDist = 13.5.dp.toPx()
                    val wingDist = 6.5.dp.toPx()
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
                    drawPath(path = arrow, color = Color.White)
                    drawPath(
                        path = arrow,
                        color = gpsAccentColor,
                        style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
                    )
                }

                // Crisp white navigation puck ring + luminous CTECS blue (or amber when weak) core
                drawCircle(
                    color = Color.White,
                    radius = 6.6.dp.toPx(),
                    center = gPos
                )
                drawCircle(
                    color = gpsAccentColor,
                    radius = 4.6.dp.toPx(),
                    center = gPos
                )
            }
        }

        // Read-only top-right orientation / carriageway micro indicator (strictly non-interactive)
        if (hasCentreline || hasGps) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isDark) Color(0xCC060C14) else Color(0xE6FFFFFF))
                    .border(0.6.dp, borderColor, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.5.dp)
                        .clip(CircleShape)
                        .background(if (!hasGps || isWeakGps) gpsWarningAmber else ctecsBlue)
                )
                val badgeText = buildString {
                    append(if (smartViewport.isDirectionUpActive) "DIR" else "N")
                    val cleanSide = sideLabel?.takeIf {
                        it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true)
                    }
                    if (!cleanSide.isNullOrBlank()) {
                        append(" · ")
                        append(cleanSide.uppercase())
                    }
                }
                Text(
                    text = badgeText,
                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Read-only GPS weak / unavailable visual status badge (NEVER fakes or invents location)
        if (!hasGps || isWeakGps) {
            val statusText = when {
                !hasGps -> gpsStatusLabel?.takeIf { it.isNotBlank() } ?: "GPS Unavailable"
                gpsAccuracy.isFinite() && gpsAccuracy > 25f -> "Weak GPS · ±${gpsAccuracy.toInt()}m"
                else -> gpsStatusLabel?.takeIf { it.isNotBlank() } ?: "Weak GPS Signal"
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isDark) Color(0xD91A1205) else Color(0xF0FEF3C7))
                    .border(0.6.dp, gpsWarningAmber.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.5.dp)
                    .testTag("home_minimap_gps_status_badge"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.5.dp)
                        .clip(CircleShape)
                        .background(gpsWarningAmber)
                )
                Text(
                    text = statusText,
                    color = if (isDark) Color(0xFFFDE68A) else Color(0xFF92400E),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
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
