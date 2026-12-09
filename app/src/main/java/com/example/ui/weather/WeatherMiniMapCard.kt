package com.example.ui.weather

import android.graphics.Paint
import android.graphics.Typeface
import com.example.ui.guide.guideAnchor
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GeoPoint
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.ui.theme.CtecsTheme
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private data class ProjectedVertex(
    val xMetres: Double,
    val yMetres: Double
)

private data class MiniMapKmTick(
    val xMetres: Double,
    val yMetres: Double,
    val label: String
)

/**
 * Compact Live 2D Highway Centreline Mini Map for the CTECS Weather Page.
 *
 * Strictly renders ONLY:
 * - Selected project KMZ/KML centreline in CTECS blue accent
 * - Smoothly animated live GPS vehicle position & travel direction indicator
 * - Minimal KM stone markers & tiny chainage labels
 * - Project chainage & LHS/RHS compact strip
 * - Compact Zoom (+/-) & Recenter controls
 *
 * ZERO satellite imagery, ZERO 3D maps, ZERO terrain/buildings/traffic/POIs/heavy map tiles.
 */
@Composable
fun WeatherLiveMiniMapCard(
    activeRoute: RouteData?,
    liveHighwayLocation: LiveHighwayLocationSnapshot,
    vehicleBearingDegrees: Float?,
    shouldAnimate: Boolean,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val cardBg = if (isDark) Color(0xFF000000) else c.surface
    val mapCanvasBg = if (isDark) Color(0xFF05070A) else Color(0xFFF4F7FB)
    val blueAccent = c.accent
    val subtleBorder = if (isDark) Color(0xFF1A2230) else c.subtleSeparator

    val alignment = activeRoute?.activeAlignment
    val routePoints = remember(alignment) { alignment?.points.orEmpty() }
    val kmMarkers = remember(activeRoute) { selectMinimalKmMarkers(activeRoute) }

    // Reference origin for local equirectangular metre projection (fast, zero-tile, high precision locally)
    val origin = remember(routePoints, liveHighwayLocation.latitude, liveHighwayLocation.longitude) {
        when {
            liveHighwayLocation.latitude != null && liveHighwayLocation.longitude != null ->
                GeoPoint(liveHighwayLocation.latitude, liveHighwayLocation.longitude)
            routePoints.isNotEmpty() -> routePoints[routePoints.size / 2]
            else -> null
        }
    }

    val cosLat = remember(origin) {
        origin?.let { cos(Math.toRadians(it.latitude)).coerceAtLeast(0.1) } ?: 1.0
    }

    fun projectToMetres(pt: GeoPoint): ProjectedVertex {
        val o = origin ?: return ProjectedVertex(0.0, 0.0)
        val dx = (pt.longitude - o.longitude) * 111_320.0 * cosLat
        val dy = -(pt.latitude - o.latitude) * 110_540.0 // Canvas Y increases downward (North = -Y)
        return ProjectedVertex(dx, dy)
    }

    // Decimate very dense KMZ polylines cleanly for 60fps lightweight canvas drawing
    val projectedPolyline = remember(routePoints, origin) {
        if (origin == null || routePoints.isEmpty()) return@remember emptyList<ProjectedVertex>()
        val stride = max(1, routePoints.size / 360)
        buildList {
            for (i in routePoints.indices step stride) {
                add(projectToMetres(routePoints[i]))
            }
            if (routePoints.size > 1 && (routePoints.size - 1) % stride != 0) {
                add(projectToMetres(routePoints.last()))
            }
        }
    }

    val projectedKmTicks = remember(kmMarkers, origin) {
        if (origin == null) return@remember emptyList<MiniMapKmTick>()
        kmMarkers.map { m ->
            val v = projectToMetres(m.point)
            val kmText = formatCompactKmLabel(m)
            MiniMapKmTick(v.xMetres, v.yMetres, kmText)
        }
    }

    val vehicleMetres = remember(liveHighwayLocation.latitude, liveHighwayLocation.longitude, origin) {
        val lat = liveHighwayLocation.latitude
        val lng = liveHighwayLocation.longitude
        if (lat != null && lng != null && origin != null) {
            projectToMetres(GeoPoint(lat, lng))
        } else null
    }

    // Estimate heading from route tangent when GPS bearing is absent
    val effectiveBearingDeg = remember(vehicleBearingDegrees, vehicleMetres, projectedPolyline) {
        if (vehicleBearingDegrees != null && vehicleBearingDegrees.isFinite()) {
            vehicleBearingDegrees
        } else if (vehicleMetres != null && projectedPolyline.size >= 2) {
            estimateTangentBearingDeg(vehicleMetres, projectedPolyline)
        } else {
            0f
        }
    }

    // Interactive compact zoom & pan state (defaults to ~1.2 km viewport centered on vehicle or route)
    var zoomLevel by remember { mutableFloatStateOf(1.0f) } // 0.35x (wide) .. 4.0x (close)
    var manualPanPx by remember { mutableStateOf(Offset.Zero) }

    val animZoom by animateFloatAsState(
        targetValue = zoomLevel,
        animationSpec = tween(if (shouldAnimate) 180 else 0),
        label = "weather_minimap_zoom"
    )
    val animVehicleX by animateFloatAsState(
        targetValue = (vehicleMetres?.xMetres ?: 0.0).toFloat(),
        animationSpec = tween(if (shouldAnimate) 260 else 0),
        label = "weather_minimap_vx"
    )
    val animVehicleY by animateFloatAsState(
        targetValue = (vehicleMetres?.yMetres ?: 0.0).toFloat(),
        animationSpec = tween(if (shouldAnimate) 260 else 0),
        label = "weather_minimap_vy"
    )
    val animBearing by animateFloatAsState(
        targetValue = effectiveBearingDeg,
        animationSpec = tween(if (shouldAnimate) 220 else 0),
        label = "weather_minimap_bearing"
    )

    val labelPaint = remember(isDark) {
        Paint().apply {
            isAntiAlias = true
            textSize = 23f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark) Color(0xFF94A3B8).toArgb() else Color(0xFF475569).toArgb()
        }
    }

    val hasAlignment = projectedPolyline.size >= 2
    val hasGps = vehicleMetres != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(0.75.dp, subtleBorder, RoundedCornerShape(14.dp))
            .testTag("weather_live_mini_map_card")
            .guideAnchor("weather_minimap_card")
    ) {
        // Minimal top strip: Route icon + chainage/LHS-RHS + alignment badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Route,
                    contentDescription = null,
                    tint = blueAccent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = when {
                        liveHighwayLocation.currentChainageText.isNotBlank() -> {
                            val side = liveHighwayLocation.sideOfRoad.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            "CH ${liveHighwayLocation.currentChainageText}$side"
                        }
                        !activeRoute?.name.isNullOrBlank() -> activeRoute!!.name
                        else -> "Live Highway Line Map"
                    },
                    color = c.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("weather_minimap_chainage_header")
                )
            }

            Text(
                text = when {
                    hasAlignment && hasGps -> "2D LIVE"
                    hasAlignment -> "KMZ LINE"
                    hasGps -> "GPS ONLY"
                    else -> "NO KMZ"
                },
                color = if (hasAlignment && hasGps) blueAccent else c.textMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background((if (hasAlignment && hasGps) blueAccent else c.textMuted).copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        // Compact 2D Line Map Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(142.dp)
                .background(mapCanvasBg)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        manualPanPx = Offset(
                            x = (manualPanPx.x + dragAmount.x).coerceIn(-600f, 600f),
                            y = (manualPanPx.y + dragAmount.y).coerceIn(-600f, 600f)
                        )
                    }
                }
                .testTag("weather_live_mini_map_canvas")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                // Subtle minimalist CAD reference crosshair grid (ultra-faint, non-cluttering)
                val gridColor = if (isDark) Color(0xFF0E1520) else Color(0xFFE5ECF4)
                val gridStep = 44.dp.toPx()
                var gx = (w / 2f) % gridStep
                while (gx < w) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 0.8f)
                    gx += gridStep
                }
                var gy = (h / 2f) % gridStep
                while (gy < h) {
                    drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 0.8f)
                    gy += gridStep
                }

                if (!hasAlignment && !hasGps) {
                    // Clean empty-state schematic centreline
                    val midY = h * 0.52f
                    drawLine(
                        color = blueAccent.copy(alpha = 0.35f),
                        start = Offset(w * 0.12f, midY),
                        end = Offset(w * 0.88f, midY),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                    )
                    return@Canvas
                }

                // Determine camera center & metre-to-pixel scale
                val (centerX, centerY, baseSpanMetres) = computeViewportTransform(
                    polyline = projectedPolyline,
                    vehicleX = if (hasGps) animVehicleX.toDouble() else null,
                    vehicleY = if (hasGps) animVehicleY.toDouble() else null
                )
                val effectiveSpan = (baseSpanMetres / animZoom.toDouble()).coerceIn(180.0, 40_000.0)
                val pxPerMetre = (min(w, h) * 0.78f / effectiveSpan).toFloat()

                fun toScreen(mx: Double, my: Double): Offset {
                    val sx = (w * 0.5f) + ((mx - centerX) * pxPerMetre).toFloat() + manualPanPx.x
                    val sy = (h * 0.5f) + ((my - centerY) * pxPerMetre).toFloat() + manualPanPx.y
                    return Offset(sx, sy)
                }

                // 1. Selected KMZ/KML Highway Centreline (CTECS blue accent + faint glow)
                if (projectedPolyline.size >= 2) {
                    val linePath = Path()
                    projectedPolyline.forEachIndexed { idx, v ->
                        val p = toScreen(v.xMetres, v.yMetres)
                        if (idx == 0) linePath.moveTo(p.x, p.y) else linePath.lineTo(p.x, p.y)
                    }
                    // Subtle outer halo
                    drawPath(
                        path = linePath,
                        color = blueAccent.copy(alpha = if (isDark) 0.22f else 0.16f),
                        style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Primary crisp highway centreline
                    drawPath(
                        path = linePath,
                        color = blueAccent,
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 2. Minimal KM stone ticks + tiny chainage labels (density-culled to prevent overlap)
                var lastLabelPos: Offset? = null
                val minLabelDistPx = 54.dp.toPx()
                for (tick in projectedKmTicks) {
                    val pos = toScreen(tick.xMetres, tick.yMetres)
                    if (pos.x < -16f || pos.x > w + 16f || pos.y < -16f || pos.y > h + 16f) continue

                    drawCircle(
                        color = if (isDark) Color(0xFF0A0F18) else Color.White,
                        radius = 3.2.dp.toPx(),
                        center = pos
                    )
                    drawCircle(
                        color = blueAccent.copy(alpha = 0.85f),
                        radius = 2.dp.toPx(),
                        center = pos
                    )

                    val prev = lastLabelPos
                    if (prev == null || hypot(pos.x - prev.x, pos.y - prev.y) >= minLabelDistPx) {
                        if (pos.x in 14f..(w - 58f) && pos.y in 18f..(h - 10f)) {
                            drawContext.canvas.nativeCanvas.drawText(
                                tick.label,
                                pos.x + 6.dp.toPx(),
                                pos.y - 4.dp.toPx(),
                                labelPaint
                            )
                            lastLabelPos = pos
                        }
                    }
                }

                // 3. Live GPS Vehicle Position + Travel Direction Indicator
                if (hasGps) {
                    val vPos = toScreen(animVehicleX.toDouble(), animVehicleY.toDouble())
                    // Soft GPS lock ring
                    drawCircle(
                        color = blueAccent.copy(alpha = 0.22f),
                        radius = 12.dp.toPx(),
                        center = vPos
                    )
                    // Directional heading arrow triangle
                    val rad = Math.toRadians((animBearing - 90f).toDouble())
                    val tipDist = 11.dp.toPx()
                    val tailDist = 5.5.dp.toPx()
                    val wingAngle = Math.toRadians(138.0)
                    val tip = Offset(
                        vPos.x + (cos(rad) * tipDist).toFloat(),
                        vPos.y + (sin(rad) * tipDist).toFloat()
                    )
                    val leftWing = Offset(
                        vPos.x + (cos(rad + wingAngle) * tailDist).toFloat(),
                        vPos.y + (sin(rad + wingAngle) * tailDist).toFloat()
                    )
                    val rightWing = Offset(
                        vPos.x + (cos(rad - wingAngle) * tailDist).toFloat(),
                        vPos.y + (sin(rad - wingAngle) * tailDist).toFloat()
                    )
                    val arrowPath = Path().apply {
                        moveTo(tip.x, tip.y)
                        lineTo(leftWing.x, leftWing.y)
                        lineTo(vPos.x, vPos.y)
                        lineTo(rightWing.x, rightWing.y)
                        close()
                    }
                    drawPath(path = arrowPath, color = Color.White)
                    drawCircle(
                        color = Color.White,
                        radius = 4.5.dp.toPx(),
                        center = vPos
                    )
                    drawCircle(
                        color = if (liveHighwayLocation.isGpsLive) Color(0xFF22C55E) else blueAccent,
                        radius = 2.8.dp.toPx(),
                        center = vPos
                    )
                }
            }

            // Empty-state caption when neither KMZ nor GPS fix is loaded yet
            if (!hasAlignment && !hasGps) {
                Text(
                    text = "Load project KMZ/KML to view live 2D centreline",
                    color = c.textMuted,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            } else if (!hasAlignment && hasGps) {
                Text(
                    text = "GPS active · Select project KMZ/KML for centreline",
                    color = c.textMuted,
                    fontSize = 9.5.sp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            // Compact Zoom (+/-) & Recenter controls (bottom-right)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniMapControlButton(
                    icon = Icons.Rounded.Remove,
                    contentDescription = "Zoom out mini map",
                    isDark = isDark,
                    accent = c.textPrimary,
                    onClick = { zoomLevel = (zoomLevel / 1.45f).coerceIn(0.35f, 4.5f) },
                    modifier = Modifier.testTag("weather_minimap_zoom_out")
                )
                MiniMapControlButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "Zoom in mini map",
                    isDark = isDark,
                    accent = c.textPrimary,
                    onClick = { zoomLevel = (zoomLevel * 1.45f).coerceIn(0.35f, 4.5f) },
                    modifier = Modifier.testTag("weather_minimap_zoom_in")
                )
                MiniMapControlButton(
                    icon = Icons.Rounded.MyLocation,
                    contentDescription = "Recenter mini map",
                    isDark = isDark,
                    accent = blueAccent,
                    onClick = {
                        zoomLevel = 1.0f
                        manualPanPx = Offset.Zero
                    },
                    modifier = Modifier.testTag("weather_minimap_recenter")
                )
            }
        }
    }
}

@Composable
private fun MiniMapControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    isDark: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(if (isDark) Color(0xCC0D131D) else Color(0xE6FFFFFF))
            .border(
                0.75.dp,
                if (isDark) Color(0xFF233044) else Color(0xFFD2DCE8),
                CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = accent,
            modifier = Modifier.size(14.dp)
        )
    }
}

private fun selectMinimalKmMarkers(route: RouteData?): List<RouteMarker> {
    val markers = route?.markers.orEmpty()
    if (markers.isEmpty()) return emptyList()
    // Prefer whole-kilometre stones (e.g. 164+000, 165+000); fallback to evenly spaced subset
    val wholeKm = markers.filter { m ->
        val mod = ((m.chainage.metres % 1000L) + 1000L) % 1000L
        mod <= 15L || mod >= 985L
    }
    val chosen = if (wholeKm.size >= 2) wholeKm else markers
    if (chosen.size <= 32) return chosen
    val step = max(1, chosen.size / 32)
    return chosen.filterIndexed { idx, _ -> idx % step == 0 }
}

private fun formatCompactKmLabel(marker: RouteMarker): String {
    val km = marker.chainage.metres.toDouble() / 1000.0
    val rounded = km.roundToInt()
    return if (kotlin.math.abs(km - rounded) < 0.03) {
        "KM $rounded"
    } else {
        marker.chainage.format()
    }
}

private fun computeViewportTransform(
    polyline: List<ProjectedVertex>,
    vehicleX: Double?,
    vehicleY: Double?
): Triple<Double, Double, Double> {
    if (vehicleX != null && vehicleY != null) {
        // Default focused 1.6 km corridor around live vehicle position
        return Triple(vehicleX, vehicleY, 1600.0)
    }
    if (polyline.isEmpty()) return Triple(0.0, 0.0, 1600.0)
    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (v in polyline) {
        if (v.xMetres < minX) minX = v.xMetres
        if (v.xMetres > maxX) maxX = v.xMetres
        if (v.yMetres < minY) minY = v.yMetres
        if (v.yMetres > maxY) maxY = v.yMetres
    }
    val cx = (minX + maxX) / 2.0
    val cy = (minY + maxY) / 2.0
    val span = max(maxX - minX, maxY - minY).coerceIn(400.0, 25_000.0)
    return Triple(cx, cy, span)
}

private fun estimateTangentBearingDeg(
    vehicle: ProjectedVertex,
    polyline: List<ProjectedVertex>
): Float {
    var bestIdx = 0
    var bestDist = Double.MAX_VALUE
    for (i in polyline.indices) {
        val d = hypot(polyline[i].xMetres - vehicle.xMetres, polyline[i].yMetres - vehicle.yMetres)
        if (d < bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    val nextIdx = (bestIdx + 1).coerceAtMost(polyline.lastIndex)
    val prevIdx = if (nextIdx == bestIdx) (bestIdx - 1).coerceAtLeast(0) else bestIdx
    val dx = polyline[nextIdx].xMetres - polyline[prevIdx].xMetres
    val dy = polyline[nextIdx].yMetres - polyline[prevIdx].yMetres
    if (dx == 0.0 && dy == 0.0) return 0f
    // Canvas dy is inverted (-North), convert to compass bearing (0 = North, 90 = East)
    val rad = atan2(dx, -dy)
    return ((Math.toDegrees(rad) + 360.0) % 360.0).toFloat()
}
