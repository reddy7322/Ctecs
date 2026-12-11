package com.example.ui.map

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.geo.GeoUtils
import com.example.geo.OsmTileManager
import com.example.model.GeoPoint
import com.example.model.MiniMapOrientationMode
import com.example.model.RouteData
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.smartMapEdgeFade
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Shared Google Maps-Inspired Smart Navigation Mini Map for CTECS (Home, Weather, Live Preview).
 *
 * Capabilities:
 * - Real open-source map background via [OsmTileManager]:
 *     * `"standard"` — OpenStreetMap street tiles (`© OpenStreetMap contributors`)
 *     * `"satellite"` — Esri World Imagery tiles (`© Esri, Maxar, Earthstar Geographics`)
 *   with persistent offline caching and clean offline vector fallback when tiles are unavailable.
 * - Default ~1 km top-down navigation view centered around live GPS (auto-fit route when GPS absent).
 * - Tiny animated Normal / Satellite switch button in the top-right corner (strictly visual).
 * - Compact animated North-Up / Direction-Up compass switch (strictly visual, stable when stationary).
 * - Strict two-finger-only pinch-to-zoom around the pinch midpoint; single-finger touches never pan,
 *   zoom, or trigger any application action.
 * - Sub-pixel Web Mercator alignment of imported KMZ/KML route geometry over real map tiles,
 *   visually distinguishing route ahead (luminous CTECS blue) vs route behind (muted slate-blue),
 *   parallel carriageways, geodesic 500 m ticks, 1 km upright milestone badges, and genuine source
 *   kilometre/mile stones.
 * - Strictly display-only wrt application logic: NEVER modifies GPS, chainage, calibration,
 *   KMZ/KML coordinates, LHS/RHS detection, Survey, or project records.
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
    mapType: String = "standard",
    onToggleMapLayer: ((String) -> Unit)? = null,
    onToggleOrientation: (() -> Unit)? = null,
    isTravelIncreasing: Boolean = true,
    defaultGroundRangeMetres: Double = MiniMapViewportMath.DEFAULT_TOP_VIEW_GROUND_RANGE_METRES,
    enablePinchZoom: Boolean = true,
    showLayerSwitch: Boolean = true,
    showCompassSwitch: Boolean = true,
    isStationary: Boolean = false,
    showSideSelector: Boolean = false,
    selectedSideMode: String = "AUTO",
    resolvedAutoSide: String? = null,
    isDirectionUncertain: Boolean = false,
    onSelectSideAuto: (() -> Unit)? = null,
    onSelectSideLhs: (() -> Unit)? = null,
    onSelectSideRhs: (() -> Unit)? = null,
    containerFadeColor: Color = CtecsTheme.colors.background,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val c = CtecsTheme.colors
    val isDark = c.isDark

    // Local visual-only layer & orientation mirrors so controls stay responsive even without external callbacks
    var activeMapType by remember {
        mutableStateOf(if (mapType.equals("satellite", ignoreCase = true)) "satellite" else "standard")
    }
    LaunchedEffect(mapType) {
        activeMapType = if (mapType.equals("satellite", ignoreCase = true)) "satellite" else "standard"
    }
    val isSatellite = activeMapType == "satellite"

    var activeOrientation by remember { mutableStateOf(orientationMode) }
    LaunchedEffect(orientationMode) {
        activeOrientation = orientationMode
    }

    val tileUpdate by OsmTileManager.tileUpdateEvent.collectAsStateWithLifecycle()
    val isTileLoading by OsmTileManager.isLoading.collectAsStateWithLifecycle()

    val canvasBg = when {
        isSatellite -> Color(0xFF0A111A)
        isDark -> Color(0xFF0B111A)
        else -> Color(0xFFEBF0F6)
    }
    val borderColor = if (isDark || isSatellite) Color(0xFF1F2D40) else c.subtleSeparator
    val ctecsBlue = Color(0xFF00A8FF)
    val routeAheadCore = Color(0xFF0EA5E9)
    val routeAheadHighlight = Color(0x99E0F2FE)
    val routeAheadCasing = Color(0xE6051324)
    val routeBehindColor = if (isSatellite || isDark) Color(0xCC64748B) else Color(0xCC475569)
    val routeBehindCasing = Color(0xAA0F172A)
    val secondaryRoadColor = if (isSatellite) Color(0xCC93C5FD) else if (isDark) Color(0xFF38BDF8).copy(alpha = 0.55f) else Color(0xFF3B82F6).copy(alpha = 0.60f)
    val serviceRoadColor = if (isSatellite) Color(0xB3CBD5E1) else Color(0xFF64748B).copy(alpha = 0.55f)
    val sourceKmColor = Color(0xFFF8FAFC)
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

    val hasCentreline = mapModel.hasCentreline
    val hasGps = location != null

    // High-precision GPS position smoothing using local metre delta relative to an anchor GeoPoint
    // (avoids Float lat/lng precision loss while preventing sudden marker jumps)
    var gpsAnchor by remember(mapModel.routeId) { mutableStateOf(location) }
    LaunchedEffect(location?.latitude, location?.longitude) {
        val loc = location ?: return@LaunchedEffect
        val anchor = gpsAnchor
        if (anchor == null || GeoUtils.distanceMetres(anchor, loc) > 25_000.0) {
            gpsAnchor = loc
        }
    }
    val targetDeltaMetric = remember(location?.latitude, location?.longitude, gpsAnchor) {
        val loc = location
        val anchor = gpsAnchor
        if (loc != null && anchor != null) {
            KmzCentrelineMiniMapEngine.projectToLocalMetres(loc, anchor)
        } else {
            null
        }
    }

    val shouldAnimate = isVisible && animationsEnabled

    val animGpsDx by animateFloatAsState(
        targetValue = (targetDeltaMetric?.xMetres ?: 0.0).toFloat(),
        animationSpec = tween(durationMillis = if (shouldAnimate) 260 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_gps_dx"
    )
    val animGpsDy by animateFloatAsState(
        targetValue = (targetDeltaMetric?.yMetres ?: 0.0).toFloat(),
        animationSpec = tween(durationMillis = if (shouldAnimate) 260 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_gps_dy"
    )

    val animatedGpsGeo = remember(gpsAnchor, animGpsDx, animGpsDy, location != null) {
        val anchor = gpsAnchor
        if (location == null || anchor == null) {
            null
        } else {
            val cosLat = cos(Math.toRadians(anchor.latitude)).coerceAtLeast(0.1)
            GeoPoint(
                latitude = (anchor.latitude - animGpsDy.toDouble() / 110_540.0).coerceIn(-85.05, 85.05),
                longitude = anchor.longitude + animGpsDx.toDouble() / (111_320.0 * cosLat)
            )
        }
    }

    // Hold last reliable bearing smoothly so stationary devices do not spin erratically
    var lastStableBearing by remember(mapModel.routeId) { mutableStateOf<Float?>(null) }
    val validIncomingBearing = bearing?.takeIf { it.isFinite() }?.let { ((it % 360f) + 360f) % 360f }
    val movingFastEnoughForBearing = !isStationary && (speedMps == null || speedMps >= 0.35f)
    LaunchedEffect(validIncomingBearing, movingFastEnoughForBearing) {
        if (validIncomingBearing != null && (movingFastEnoughForBearing || lastStableBearing == null)) {
            lastStableBearing = validIncomingBearing
        }
    }
    val effectiveBearing = when {
        validIncomingBearing != null && movingFastEnoughForBearing -> validIncomingBearing
        lastStableBearing != null -> lastStableBearing
        else -> validIncomingBearing
    }

    val isDirectionUpActive = activeOrientation != MiniMapOrientationMode.NORTH_UP && effectiveBearing != null
    val targetRotationDeg = if (isDirectionUpActive && effectiveBearing != null) -effectiveBearing else 0f

    var unwrappedRotation by remember { mutableFloatStateOf(targetRotationDeg) }
    LaunchedEffect(targetRotationDeg) {
        unwrappedRotation = MiniMapViewportMath.unwrapShortestAngle(unwrappedRotation, targetRotationDeg)
    }
    val animatedRotationDeg by animateFloatAsState(
        targetValue = unwrappedRotation,
        animationSpec = tween(durationMillis = if (shouldAnimate) 280 else 0, easing = FastOutSlowInEasing),
        label = "home_minimap_rotation"
    )

    // Split route into behind vs ahead using actual KMZ/KML geometry (never modifies source coordinates)
    val splitRoute = remember(
        mapModel.primaryCentrelinePoints,
        location?.latitude,
        location?.longitude,
        isTravelIncreasing
    ) {
        KmzCentrelineMiniMapEngine.splitCentrelineAheadBehind(
            points = mapModel.primaryCentrelinePoints,
            currentLocation = location,
            isIncreasingTravel = isTravelIncreasing
        )
    }

    // Purely visual animations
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

    // Smooth visual crossfade flash when switching Normal <-> Satellite
    var layerSwitchSeq by remember { mutableStateOf(0) }
    LaunchedEffect(activeMapType) { layerSwitchSeq++ }
    val layerFadeAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = if (shouldAnimate) 240 else 0),
        label = "home_minimap_layer_fade"
    )

    val milestoneLabelPaint = remember(isDark, isSatellite) {
        Paint().apply {
            isAntiAlias = true
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark || isSatellite) Color(0xFFE0F2FE).toArgb() else Color(0xFF0C4A6E).toArgb()
        }
    }
    val milestonePillBgPaint = remember(isDark, isSatellite) {
        Paint().apply {
            isAntiAlias = true
            color = if (isDark || isSatellite) Color(0xE007111C).toArgb() else Color(0xF0FFFFFF).toArgb()
            style = Paint.Style.FILL
        }
    }
    val milestonePillBorderPaint = remember(isDark, isSatellite, ctecsBlue) {
        Paint().apply {
            isAntiAlias = true
            color = ctecsBlue.copy(alpha = if (isDark || isSatellite) 0.65f else 0.55f).toArgb()
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
    }
    val stoneLabelPaint = remember(isDark, isSatellite) {
        Paint().apply {
            isAntiAlias = true
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = Color(0xFFF8FAFC).toArgb()
            setShadowLayer(4f, 0f, 1f, Color(0xCC000000).toArgb())
        }
    }
    val label500mPaint = remember(isDark, isSatellite) {
        Paint().apply {
            isAntiAlias = true
            textSize = 18.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (isDark || isSatellite) Color(0xFFBAE6FD).toArgb() else Color(0xFF0369A1).toArgb()
            if (isDark || isSatellite) {
                setShadowLayer(3f, 0f, 1f, Color(0xCC000000).toArgb())
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(canvasBg)
            .testTag("home_kmz_centreline_mini_map")
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val isTightMiniMapWidth = maxWidth < 290.dp

        // Default ~1 km top-down view around live GPS; fit full route if GPS unavailable
        val defaultCamera = remember(
            mapModel.routeId,
            location != null,
            location?.latitude,
            viewportWidthPx,
            viewportHeightPx,
            defaultGroundRangeMetres
        ) {
            when {
                location != null -> {
                    val zoom = MiniMapViewportMath.computeZoomForGroundRangeMetres(
                        latitude = location.latitude,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        groundRangeMetres = defaultGroundRangeMetres
                    ).coerceIn(
                        MiniMapViewportMath.MIN_MINI_MAP_PINCH_ZOOM,
                        MiniMapViewportMath.MAX_MINI_MAP_PINCH_ZOOM
                    )
                    Pair(location, zoom)
                }
                routeData != null && routeData.alignments.isNotEmpty() -> {
                    MiniMapViewportMath.computeRouteFitCamera(
                        routeData = routeData,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        paddingFraction = 0.14f
                    )
                }
                else -> {
                    val fallbackCenter = GeoPoint(28.6139, 77.2090)
                    val zoom = MiniMapViewportMath.computeZoomForGroundRangeMetres(
                        latitude = fallbackCenter.latitude,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        groundRangeMetres = defaultGroundRangeMetres
                    )
                    Pair(fallbackCenter, zoom)
                }
            }
        }

        // Visual-only two-finger pinch-zoom state (strictly local to mini map display)
        var userPinchZoom by remember(mapModel.routeId) { mutableStateOf<Float?>(null) }
        var pinchOffsetLat by remember(mapModel.routeId) { mutableStateOf(0.0) }
        var pinchOffsetLng by remember(mapModel.routeId) { mutableStateOf(0.0) }

        val targetContinuousZoom = (userPinchZoom ?: defaultCamera.second).coerceIn(
            MiniMapViewportMath.MIN_MINI_MAP_PINCH_ZOOM,
            MiniMapViewportMath.MAX_MINI_MAP_PINCH_ZOOM
        )
        val animatedZoom by animateFloatAsState(
            targetValue = targetContinuousZoom,
            animationSpec = tween(durationMillis = if (shouldAnimate) 140 else 0, easing = FastOutSlowInEasing),
            label = "home_minimap_zoom"
        )

        // Compute smooth camera center (keeps GPS near center with subtle forward look-ahead in Direction-Up)
        val baseFollowCenter = remember(
            animatedGpsGeo,
            defaultCamera.first,
            animatedZoom,
            viewportHeightPx,
            animatedRotationDeg,
            isDirectionUpActive
        ) {
            if (animatedGpsGeo != null) {
                if (isDirectionUpActive) {
                    MiniMapViewportMath.computeFollowCameraCenter(
                        vehicleGeo = animatedGpsGeo,
                        continuousZoom = animatedZoom,
                        viewportHeightPx = viewportHeightPx,
                        mapRotationDeg = animatedRotationDeg,
                        isDirectionUpActive = true,
                        followYFraction = 0.56f
                    )
                } else {
                    animatedGpsGeo
                }
            } else {
                defaultCamera.first
            }
        }

        val activeCameraCenter = remember(baseFollowCenter, pinchOffsetLat, pinchOffsetLng) {
            GeoPoint(
                latitude = (baseFollowCenter.latitude + pinchOffsetLat).coerceIn(-85.0, 85.0),
                longitude = baseFollowCenter.longitude + pinchOffsetLng
            )
        }

        val currentGroundRangeMetres = remember(activeCameraCenter.latitude, viewportWidthPx, viewportHeightPx, animatedZoom) {
            MiniMapViewportMath.computeGroundRangeMetres(
                continuousZoom = animatedZoom,
                latitude = activeCameraCenter.latitude,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx
            )
        }
        val detailLevel = remember(currentGroundRangeMetres) {
            KmzCentrelineMiniMapEngine.resolveDetailLevel(currentGroundRangeMetres)
        }

        // OpenStreetMap / Esri Satellite tile rendering plan
        val renderPlan = remember(viewportWidthPx, viewportHeightPx, animatedZoom) {
            MiniMapViewportMath.resolveTileRenderPlan(
                widthPx = viewportWidthPx,
                heightPx = viewportHeightPx,
                continuousZoom = animatedZoom
            )
        }
        val tileResult = remember(
            activeCameraCenter.latitude,
            activeCameraCenter.longitude,
            renderPlan,
            isDark,
            activeMapType,
            tileUpdate
        ) {
            OsmTileManager.renderMapBitmapWithCoverage(
                context = context,
                center = activeCameraCenter,
                widthPx = renderPlan.renderSizePx,
                heightPx = renderPlan.renderSizePx,
                zoom = renderPlan.renderBaseZoom,
                panOffsetX = 0f,
                panOffsetY = 0f,
                darkTheme = isDark && !isSatellite,
                mapType = activeMapType
            )
        }

        // Strict two-finger-only pinch zoom modifier (single-finger touches do NOTHING)
        val pinchModifier = Modifier.miniMapTwoFingerPinchZoom(
            enabled = enablePinchZoom,
            onPinchZoom = { centroid, zoomFactor ->
                val currentZ = userPinchZoom ?: defaultCamera.second
                val (newCenter, newZoom) = MiniMapViewportMath.applyTwoFingerPinchZoom(
                    currentCenter = activeCameraCenter,
                    currentZoom = currentZ,
                    zoomFactor = zoomFactor,
                    focalX = centroid.x,
                    focalY = centroid.y,
                    viewportWidthPx = viewportWidthPx,
                    viewportHeightPx = viewportHeightPx,
                    mapRotationDeg = animatedRotationDeg,
                    minZoom = MiniMapViewportMath.MIN_MINI_MAP_PINCH_ZOOM,
                    maxZoom = MiniMapViewportMath.MAX_MINI_MAP_PINCH_ZOOM
                )
                userPinchZoom = newZoom
                // Preserve subtle focus shift around pinch midpoint while staying anchored to live GPS
                val dLat = (newCenter.latitude - baseFollowCenter.latitude).coerceIn(-0.08, 0.08)
                val dLng = (newCenter.longitude - baseFollowCenter.longitude).coerceIn(-0.08, 0.08)
                pinchOffsetLat = dLat
                pinchOffsetLng = dLng
            }
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(pinchModifier)
                .smartMapEdgeFade(
                    fadeToColor = containerFadeColor,
                    edgeSize = 10.dp,
                    cornerRadius = 18.dp,
                    showSubtleOutline = false
                )
                .semantics {
                    contentDescription = "MiniMap layer=$activeMapType zoom=${"%.2f".format(animatedZoom)} rangeM=${currentGroundRangeMetres.toInt()}"
                }
                .testTag("home_kmz_centreline_canvas")
        ) {
            val _t = tileUpdate
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val cx = w * 0.5f
            val cy = h * 0.5f

            drawRect(color = canvasBg)

            // 1. Real OpenStreetMap or Satellite tile layer (rotated cleanly with orientation mode)
            val osmBitmap = tileResult.bitmap
            rotate(degrees = animatedRotationDeg, pivot = Offset(cx, cy)) {
                if (osmBitmap != null) {
                    scale(scale = renderPlan.renderScale, pivot = Offset(cx, cy)) {
                        drawImage(
                            image = osmBitmap.asImageBitmap(),
                            dstOffset = IntOffset(
                                x = (cx - renderPlan.renderSizePx / 2f).toInt(),
                                y = (cy - renderPlan.renderSizePx / 2f).toInt()
                            ),
                            dstSize = IntSize(renderPlan.renderSizePx, renderPlan.renderSizePx),
                            alpha = layerFadeAlpha
                        )
                    }
                    // Subtle readability scrim so route & GPS pop crisply over bright OSM/satellite tiles
                    if (isSatellite) {
                        drawRect(color = Color(0x26000000))
                    } else if (isDark) {
                        drawRect(color = Color(0x1F040914))
                    }
                } else {
                    // Clean offline vector reference grid fallback when tiles are uncached
                    val gridColor = if (isDark || isSatellite) Color(0xFF132032) else Color(0xFFDCE5F0)
                    val gridStep = 40.dp.toPx()
                    val extent = max(w, h)
                    var g = -extent
                    while (g <= extent * 1.5f) {
                        drawLine(
                            color = gridColor,
                            start = Offset(cx + g, cy - extent),
                            end = Offset(cx + g, cy + extent),
                            strokeWidth = 1f
                        )
                        drawLine(
                            color = gridColor,
                            start = Offset(cx - extent, cy + g),
                            end = Offset(cx + extent, cy + g),
                            strokeWidth = 1f
                        )
                        g += gridStep
                    }
                }
            }

            if (!hasCentreline && !hasGps) {
                val midY = h * 0.5f
                drawLine(
                    color = ctecsBlue.copy(alpha = 0.45f),
                    start = Offset(w * 0.14f, midY),
                    end = Offset(w * 0.86f, midY),
                    strokeWidth = 2.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                )
                return@Canvas
            }

            fun toScreen(pt: GeoPoint): Offset {
                val unrot = MiniMapViewportMath.geoToUnrotatedScreen(
                    pt = pt,
                    center = activeCameraCenter,
                    viewportWidthPx = w,
                    viewportHeightPx = h,
                    continuousZoom = animatedZoom
                )
                return MiniMapViewportMath.unrotatedToScreenPoint(
                    unrotated = unrot,
                    viewportWidthPx = w,
                    viewportHeightPx = h,
                    mapRotationDeg = animatedRotationDeg
                )
            }

            fun buildDecimatedPath(pts: List<GeoPoint>, maxVertices: Int = 1800): Path {
                val path = Path()
                if (pts.size < 2) return path
                val stride = max(1, pts.size / maxVertices)
                var started = false
                var i = 0
                while (i < pts.size) {
                    val p = toScreen(pts[i])
                    if (!started) {
                        path.moveTo(p.x, p.y)
                        started = true
                    } else {
                        path.lineTo(p.x, p.y)
                    }
                    i += stride
                }
                if ((pts.size - 1) % stride != 0) {
                    val last = toScreen(pts.last())
                    path.lineTo(last.x, last.y)
                }
                return path
            }

            // 2. Secondary parallel carriageways (LHS/RHS/service roads)
            for (sec in mapModel.secondaryAlignmentGeometries) {
                if (sec.points.size < 2) continue
                val secPath = buildDecimatedPath(sec.points, 1200)
                val isService = sec.carriagewayType.contains("SERVICE", ignoreCase = true)
                drawPath(
                    path = secPath,
                    color = routeBehindCasing,
                    style = Stroke(
                        width = if (isService) 4.2.dp.toPx() else 6.0.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                drawPath(
                    path = secPath,
                    color = if (isService) serviceRoadColor else secondaryRoadColor,
                    style = Stroke(
                        width = if (isService) 1.6.dp.toPx() else 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            // 3. Actual imported KMZ/KML centreline — visually distinguishing Route Behind vs Route Ahead
            if (hasCentreline) {
                val aheadCasingW = when (detailLevel) {
                    MiniMapDetailLevel.CLOSE -> 9.0.dp.toPx()
                    MiniMapDetailLevel.MEDIUM -> 7.6.dp.toPx()
                    MiniMapDetailLevel.OVERVIEW -> 6.0.dp.toPx()
                }
                val aheadStrokeW = when (detailLevel) {
                    MiniMapDetailLevel.CLOSE -> 4.6.dp.toPx()
                    MiniMapDetailLevel.MEDIUM -> 3.8.dp.toPx()
                    MiniMapDetailLevel.OVERVIEW -> 3.0.dp.toPx()
                }

                // 3a. Route Behind (already traversed — muted blue-slate)
                if (splitRoute.behindPoints.size >= 2) {
                    val behindPath = buildDecimatedPath(splitRoute.behindPoints, 1400)
                    drawPath(
                        path = behindPath,
                        color = routeBehindCasing,
                        style = Stroke(width = aheadCasingW * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = behindPath,
                        color = routeBehindColor,
                        style = Stroke(width = aheadStrokeW * 0.78f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 3b. Route Ahead (upcoming route — prominent luminous Google Maps/CTECS navigation blue)
                val aheadPts = if (splitRoute.aheadPoints.size >= 2) {
                    splitRoute.aheadPoints
                } else {
                    mapModel.primaryCentrelinePoints
                }
                if (aheadPts.size >= 2) {
                    val aheadPath = buildDecimatedPath(aheadPts, 1800)
                    // Soft navigation aura
                    drawPath(
                        path = aheadPath,
                        color = ctecsBlue.copy(alpha = if (isSatellite) 0.28f else 0.18f),
                        style = Stroke(width = aheadCasingW + 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // High-contrast dark outline casing (ensures crisp legibility on both OSM & Satellite)
                    drawPath(
                        path = aheadPath,
                        color = routeAheadCasing,
                        style = Stroke(width = aheadCasingW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Luminous CTECS navigation blue route line
                    drawPath(
                        path = aheadPath,
                        color = routeAheadCore,
                        style = Stroke(width = aheadStrokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Crisp bright center highlight
                    drawPath(
                        path = aheadPath,
                        color = routeAheadHighlight,
                        style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }

            val marginPx = 24f
            val placedLabels = ArrayList<Offset>(20)
            fun canPlaceLabel(pos: Offset, minDistPx: Float): Boolean {
                if (pos.x !in 14f..(w - 64f) || pos.y !in 32f..(h - 18f)) return false
                for (prev in placedLabels) {
                    if (hypot(pos.x - prev.x, pos.y - prev.y) < minDistPx) return false
                }
                return true
            }

            // 4. Calculated geodesic 500 m markers along centreline
            if (detailLevel != MiniMapDetailLevel.OVERVIEW) {
                val subtleHaloRadius = (3.4f + 1.2f * pulsePhase).dp.toPx()
                val subtleHaloAlpha = 0.16f + 0.14f * pulsePhase
                val min500mLabelDist = 66.dp.toPx()
                for (marker in mapModel.calculated500mMarkers) {
                    val pos = toScreen(marker.point)
                    if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue
                    drawCircle(
                        color = ctecsBlue.copy(alpha = subtleHaloAlpha),
                        radius = subtleHaloRadius,
                        center = pos
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 2.6.dp.toPx(),
                        center = pos
                    )
                    drawCircle(
                        color = ctecsBlue,
                        radius = 1.7.dp.toPx(),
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

            // 5. Calculated geodesic 1 km milestone markers (upright pill labels + subtle approach glow)
            val baseKmGlowRadius = (6.2f + 2.6f * pulsePhase).dp.toPx()
            val baseKmGlowAlpha = 0.18f + 0.20f * pulsePhase
            val minKmLabelDist = 64.dp.toPx()
            val padH = 5.dp.toPx()
            val padV = 2.5.dp.toPx()
            val pillCorner = 5.dp.toPx()

            for (marker in mapModel.calculated1kmMarkers) {
                val pos = toScreen(marker.point)
                if (pos.x < -marginPx || pos.x > w + marginPx || pos.y < -marginPx || pos.y > h + marginPx) continue

                val isApproaching = animatedGpsGeo != null &&
                    GeoUtils.distanceMetres(animatedGpsGeo, marker.point) <= KmzCentrelineMiniMapEngine.MILESTONE_APPROACH_GLOW_METRES
                val glowR = if (isApproaching) baseKmGlowRadius * 1.4f else baseKmGlowRadius
                val glowA = if (isApproaching) (baseKmGlowAlpha + 0.18f).coerceAtMost(0.58f) else baseKmGlowAlpha

                drawCircle(
                    color = ctecsBlue.copy(alpha = glowA),
                    radius = glowR,
                    center = pos
                )
                drawCircle(
                    color = Color.White,
                    radius = if (isApproaching) 4.4.dp.toPx() else 3.8.dp.toPx(),
                    center = pos
                )
                drawCircle(
                    color = ctecsBlue,
                    radius = if (isApproaching) 3.0.dp.toPx() else 2.5.dp.toPx(),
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

            // 6. Genuine physical source kilometre stones & mile stones (ONLY when present in source KMZ/KML)
            val minStoneLabelDist = 56.dp.toPx()
            for (stone in mapModel.sourcePhysicalStones) {
                val pos = toScreen(stone.point)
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
                    color = if (isMile) Color(0xFF78350F) else routeAheadCasing,
                    style = Stroke(width = 1.4.dp.toPx())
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

            // 7. Prominent Google Maps-Style CTECS Blue Live GPS Puck + Accuracy Circle + Heading Cone
            if (animatedGpsGeo != null) {
                val gPos = toScreen(animatedGpsGeo)
                val cosLat = cos(Math.toRadians(animatedGpsGeo.latitude.coerceIn(-85.0, 85.0))).coerceAtLeast(0.05)
                val metresPerPx = (MiniMapViewportMath.EARTH_EQUATORIAL_CIRCUMFERENCE_METRES * cosLat) /
                    (MiniMapViewportMath.TILE_SIZE * 2.0.pow(animatedZoom.toDouble()))

                val scaledAccRadius = if (gpsAccuracy.isFinite() && gpsAccuracy > 0f && metresPerPx > 0.0) {
                    (gpsAccuracy / metresPerPx).toFloat().coerceIn(10.dp.toPx(), min(w, h) * 0.28f)
                } else {
                    12.dp.toPx()
                }
                drawCircle(
                    color = gpsAccentColor.copy(alpha = if (isWeakGps) 0.20f else 0.16f),
                    radius = scaledAccRadius,
                    center = gPos
                )
                drawCircle(
                    color = gpsAccentColor.copy(alpha = if (isWeakGps) 0.50f else 0.38f),
                    radius = scaledAccRadius,
                    center = gPos,
                    style = Stroke(width = 1.2.dp.toPx())
                )

                // Expanding gentle pulse ring
                val ringRadius = (9f + 13f * gpsPulsePhase).dp.toPx()
                val ringAlpha = (1f - gpsPulsePhase) * 0.42f
                drawCircle(
                    color = gpsAccentColor.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = gPos
                )

                // Reliable directional heading cone & crisp arrow
                val effectiveScreenBearingDeg = effectiveBearing?.let { rawB -> rawB + animatedRotationDeg }
                if (effectiveScreenBearingDeg != null && !isWeakGps) {
                    val coneRadius = 24.dp.toPx()
                    val startAngleDeg = effectiveScreenBearingDeg - 90f - 28f
                    drawArc(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                gpsAccentColor.copy(alpha = 0.48f),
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
                    color = Color(0x55000000),
                    radius = 7.6.dp.toPx(),
                    center = Offset(gPos.x, gPos.y + 1.dp.toPx())
                )
                drawCircle(
                    color = Color.White,
                    radius = 6.8.dp.toPx(),
                    center = gPos
                )
                drawCircle(
                    color = gpsAccentColor,
                    radius = 4.7.dp.toPx(),
                    center = gPos
                )
            }
        }

        // Top-right visual-only control cluster: Tiny Animated Compass (N / DIR) + Normal/Satellite Switch
        if (showLayerSwitch || showCompassSwitch) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (showCompassSwitch && (hasCentreline || hasGps)) {
                    val compassBg by animateColorAsState(
                        targetValue = if (isDirectionUpActive) {
                            Color(0xDC0A1C30)
                        } else {
                            if (isDark || isSatellite) Color(0xCC060C14) else Color(0xEBFFFFFF)
                        },
                        animationSpec = tween(200),
                        label = "compass_bg"
                    )
                    val compassFg = if (isDirectionUpActive) {
                        ctecsBlue
                    } else {
                        if (isDark || isSatellite) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                    }
                    val compassInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(compassBg)
                            .clickable(
                                interactionSource = compassInteraction,
                                indication = null
                            ) {
                                activeOrientation = if (activeOrientation == MiniMapOrientationMode.NORTH_UP) {
                                    MiniMapOrientationMode.DIRECTION_UP
                                } else {
                                    MiniMapOrientationMode.NORTH_UP
                                }
                                onToggleOrientation?.invoke()
                            }
                            .padding(horizontal = 7.dp, vertical = 4.5.dp)
                            .testTag("home_minimap_compass_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = if (isDirectionUpActive) "Direction-Up mode" else "North-Up mode",
                            tint = compassFg,
                            modifier = Modifier
                                .size(12.dp)
                                .rotate(animatedRotationDeg)
                        )
                        val sideSuffix = if (showSideSelector) {
                            null
                        } else {
                            sideLabel?.takeIf {
                                it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true)
                            }?.uppercase()
                        }
                        Text(
                            text = buildString {
                                append(if (isDirectionUpActive) "DIR" else "N")
                                if (!sideSuffix.isNullOrBlank()) {
                                    append("·")
                                    append(sideSuffix)
                                }
                            },
                            color = compassFg,
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (showLayerSwitch) {
                    val switchBg by animateColorAsState(
                        targetValue = if (isSatellite) {
                            Color(0xE60B2942)
                        } else {
                            if (isDark) Color(0xCC060C14) else Color(0xF0FFFFFF)
                        },
                        animationSpec = tween(220),
                        label = "layer_switch_bg"
                    )
                    val switchContentColor = if (isSatellite) {
                        Color(0xFF7DD3FC)
                    } else if (isDark) {
                        Color(0xFFE2E8F0)
                    } else {
                        Color(0xFF0F172A)
                    }
                    val layerInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(switchBg)
                            .clickable(
                                interactionSource = layerInteraction,
                                indication = null
                            ) {
                                val nextLayer = if (isSatellite) "standard" else "satellite"
                                activeMapType = nextLayer
                                onToggleMapLayer?.invoke(nextLayer)
                            }
                            .padding(horizontal = 7.dp, vertical = 4.5.dp)
                            .testTag("home_minimap_layer_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                    ) {
                        AnimatedContent(
                            targetState = isSatellite,
                            transitionSpec = {
                                (fadeIn(tween(180)) + scaleIn(initialScale = 0.82f, animationSpec = tween(180)))
                                    .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.82f, animationSpec = tween(140)))
                            },
                            label = "layer_switch_icon"
                        ) { satMode ->
                            Icon(
                                imageVector = if (satMode) Icons.Default.SatelliteAlt else Icons.Default.Layers,
                                contentDescription = if (satMode) "Satellite view active" else "Normal map view active",
                                tint = switchContentColor,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        Text(
                            text = if (isSatellite) "SAT" else "MAP",
                            color = switchContentColor,
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Top-left integrated route-side selector (AUTO | LHS | RHS + status) and weak GPS badge
        val hasWeakOrMissingGpsBadge = !hasGps || isWeakGps
        if (showSideSelector || hasWeakOrMissingGpsBadge) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (showSideSelector) {
                    val normalizedSelected = selectedSideMode.trim().uppercase(Locale.ROOT)
                    val statusColor = when {
                        normalizedSelected == "LHS" -> c.success
                        normalizedSelected == "RHS" -> c.accent
                        isDirectionUncertain -> gpsWarningAmber
                        else -> c.accent
                    }
                    val statusText = when {
                        normalizedSelected == "LHS" -> "LOCKED · LHS"
                        normalizedSelected == "RHS" -> "LOCKED · RHS"
                        isDirectionUncertain -> "Uncertain"
                        !resolvedAutoSide.isNullOrBlank() -> resolvedAutoSide.uppercase(Locale.ROOT)
                        else -> "AUTO"
                    }
                    val selectorSurfaceBg = if (isDark || isSatellite) Color(0xD4060C14) else Color(0xF0FFFFFF)
                    val isTightWidth = isTightMiniMapWidth

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(selectorSurfaceBg)
                            .padding(horizontal = 4.dp, vertical = 3.dp)
                            .testTag("home_side_selector_bar"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val sideOptions = listOf(
                            Triple("AUTO", "home_side_selector_auto", onSelectSideAuto),
                            Triple("LHS", "home_side_selector_lhs", onSelectSideLhs),
                            Triple("RHS", "home_side_selector_rhs", onSelectSideRhs)
                        )
                        for ((label, tag, action) in sideOptions) {
                            val isSelected = normalizedSelected == label
                            val chipBg by animateColorAsState(
                                targetValue = when {
                                    isSelected && label == "LHS" -> c.success
                                    isSelected -> c.accent
                                    else -> Color.Transparent
                                },
                                animationSpec = tween(180),
                                label = "minimap_side_chip_$label"
                            )
                            val chipFg = if (isSelected) {
                                if (label == "LHS") Color.White else c.onAccent
                            } else {
                                if (isDark || isSatellite) Color(0xFFCBD5E1) else Color(0xFF334155)
                            }
                            val chipInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(chipBg)
                                    .then(
                                        if (action != null) {
                                            Modifier.clickable(
                                                interactionSource = chipInteraction,
                                                indication = null,
                                                onClick = action
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = if (isTightWidth) 5.5.dp else 7.dp, vertical = 2.5.dp)
                                    .testTag(tag),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = chipFg,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.3.sp,
                                    maxLines = 1
                                )
                            }
                        }

                        if (!isTightWidth) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.5.dp),
                                modifier = Modifier
                                    .padding(start = 2.dp, end = 3.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Text(
                                    text = statusText,
                                    color = statusColor,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("home_side_selector_status")
                                )
                            }
                        }
                    }
                }

                if (hasWeakOrMissingGpsBadge) {
                    val statusText = when {
                        !hasGps -> gpsStatusLabel?.takeIf { it.isNotBlank() } ?: "GPS Unavailable"
                        gpsAccuracy.isFinite() && gpsAccuracy > 25f -> "Weak GPS · ±${gpsAccuracy.toInt()}m"
                        else -> gpsStatusLabel?.takeIf { it.isNotBlank() } ?: "Weak GPS Signal"
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isDark || isSatellite) Color(0xE01A1205) else Color(0xF0FEF3C7))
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
                            color = if (isDark || isSatellite) Color(0xFFFDE68A) else Color(0xFF92400E),
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Subtle offline tile fallback badge (Bottom-Left) when tiles are unavailable offline
        if (!isTileLoading && !tileResult.hasAnyCoverage) {
            MiniMapOfflineCoverageBadge(
                isDark = isDark || isSatellite,
                hasPartialCoverage = false,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 6.dp, bottom = 5.dp)
            )
        }

        // Provider attribution (Bottom-Right, compliant with OpenStreetMap & Esri imagery policies)
        Text(
            text = if (isSatellite) OsmTileManager.ATTRIBUTION_SATELLITE else OsmTileManager.ATTRIBUTION_STANDARD,
            color = if (isDark || isSatellite) Color(0xCCCBD5E1) else Color(0xCC334155),
            fontSize = 7.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (isDark || isSatellite) Color(0x88050A12) else Color(0xAAFFFFFF))
                .padding(horizontal = 4.dp, vertical = 1.dp)
                .testTag("home_minimap_attribution")
        )

        // Minimalist non-interactive status caption ONLY when no KMZ centreline is loaded
        if (!hasCentreline) {
            Text(
                text = if (hasGps) "Import KMZ/KML to display centreline" else "No KMZ/KML centreline loaded",
                color = if (isDark || isSatellite) Color(0xFFE2E8F0) else c.textPrimary,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isDark || isSatellite) Color(0xB3060C14) else Color(0xD9FFFFFF))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}
