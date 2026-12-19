package com.example.ui.map

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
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
import com.example.model.CalibrationVerificationStatus
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MiniMapOrientationMode
import com.example.model.RouteData
import com.example.model.SmartCalibrationNavSummary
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
    @Suppress("UNUSED_PARAMETER") sideLabel: String? = null,
    mapType: String = "standard",
    onToggleMapLayer: ((String) -> Unit)? = null,
    onToggleOrientation: (() -> Unit)? = null,
    isTravelIncreasing: Boolean = true,
    defaultGroundRangeMetres: Double = MiniMapViewportMath.DEFAULT_TOP_VIEW_GROUND_RANGE_METRES,
    enablePinchZoom: Boolean = true,
    enableSingleFingerPan: Boolean = true,
    showLayerSwitch: Boolean = true,
    showCompassSwitch: Boolean = true,
    showCalibrationToggle: Boolean = true,
    isStationary: Boolean = false,
    @Suppress("UNUSED_PARAMETER") showSideSelector: Boolean = false,
    @Suppress("UNUSED_PARAMETER") selectedSideMode: String = "AUTO",
    @Suppress("UNUSED_PARAMETER") resolvedAutoSide: String? = null,
    @Suppress("UNUSED_PARAMETER") isDirectionUncertain: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onSelectSideAuto: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onSelectSideLhs: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onSelectSideRhs: (() -> Unit)? = null,
    calibrations: List<KmzManualCalibration> = emptyList(),
    matchResult: ChainageMatchResult? = null,
    activeCalibration: KmzManualCalibration? = null,
    smartCalibrationSummary: SmartCalibrationNavSummary? = null,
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

    // Strict verified-only calibration corridors derived read-only from centralized engine state
    val verifiedCalibrations = remember(calibrations, smartCalibrationSummary?.allRouteCalibrations) {
        val raw = if (calibrations.isNotEmpty()) {
            calibrations
        } else {
            smartCalibrationSummary?.allRouteCalibrations.orEmpty()
        }
        raw.filter { it.isEnabled && it.verificationStatus == CalibrationVerificationStatus.VERIFIED }
    }
    val verifiedRangeGeometries = remember(
        routeData?.id,
        routeData?.selectedAlignmentId,
        verifiedCalibrations
    ) {
        HomeMiniMapCalibrationEngine.buildRangeGeometries(routeData, verifiedCalibrations)
    }
    val calSnapshot = remember(
        routeData?.id,
        matchResult,
        location,
        gpsAccuracy,
        verifiedCalibrations,
        activeCalibration,
        smartCalibrationSummary
    ) {
        HomeMiniMapCalibrationEngine.resolveSnapshot(
            routeData = routeData,
            matchResult = matchResult,
            location = location,
            gpsAccuracy = gpsAccuracy,
            calibrations = verifiedCalibrations,
            activeCalibration = activeCalibration?.takeIf {
                it.isEnabled && it.verificationStatus == CalibrationVerificationStatus.VERIFIED
            },
            navSummary = smartCalibrationSummary
        )
    }
    var showCalibrationRanges by remember(mapModel.routeId) { mutableStateOf(true) }

    val hasCentreline = mapModel.hasCentreline
    val hasGps = location != null

    // High-precision GPS position smoothing using local metre delta relative to an anchor GeoPoint
    // (avoids Float lat/lng precision loss while preventing sudden marker jumps or stationary jitter;
    // strictly display-only and never alters real GPS coordinates or chainage calculations).
    var gpsAnchor by remember(mapModel.routeId) { mutableStateOf(location) }
    var visualDeltaTargetX by remember(mapModel.routeId) { mutableFloatStateOf(0f) }
    var visualDeltaTargetY by remember(mapModel.routeId) { mutableFloatStateOf(0f) }
    LaunchedEffect(location?.latitude, location?.longitude, isStationary) {
        val loc = location ?: return@LaunchedEffect
        val anchor = gpsAnchor
        if (anchor == null || GeoUtils.distanceMetres(anchor, loc) > 25_000.0) {
            gpsAnchor = loc
            visualDeltaTargetX = 0f
            visualDeltaTargetY = 0f
        } else {
            val projected = KmzCentrelineMiniMapEngine.projectToLocalMetres(loc, anchor)
            val nextX = projected.xMetres.toFloat()
            val nextY = projected.yMetres.toFloat()
            val deltaMetres = hypot((nextX - visualDeltaTargetX).toDouble(), (nextY - visualDeltaTargetY).toDouble())
            // Visual-only micro-jitter deadband when stationary so GPS marker stays calm and steady
            if (!isStationary || deltaMetres >= 1.5 || (visualDeltaTargetX == 0f && visualDeltaTargetY == 0f)) {
                visualDeltaTargetX = nextX
                visualDeltaTargetY = nextY
            }
        }
    }

    val shouldAnimate = isVisible && animationsEnabled

    // Velocity-preserving critically damped springs kept as State<Float> so draw phase reads them
    // directly with zero 60fps composition recompositions.
    val animGpsDxState = animateFloatAsState(
        targetValue = visualDeltaTargetX,
        animationSpec = if (shouldAnimate) {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)
        } else {
            snap()
        },
        label = "home_minimap_gps_dx_spring"
    )
    val animGpsDyState = animateFloatAsState(
        targetValue = visualDeltaTargetY,
        animationSpec = if (shouldAnimate) {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)
        } else {
            snap()
        },
        label = "home_minimap_gps_dy_spring"
    )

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
    val animatedRotationDegState = animateFloatAsState(
        targetValue = unwrappedRotation,
        animationSpec = if (shouldAnimate) {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)
        } else {
            snap()
        },
        label = "home_minimap_rotation_spring"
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

    // Purely visual infinite animations merged into ONE shared transition and kept as State<Float>
    // read exclusively inside Canvas draw phase (eliminating 60fps composable recomposition).
    val sharedInfiniteTransition = if (shouldAnimate) {
        rememberInfiniteTransition(label = "home_kmz_minimap_shared_visual")
    } else {
        null
    }
    val pulsePhaseState: State<Float>? = sharedInfiniteTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "milestone_glow_phase"
    )
    val gpsPulsePhaseState: State<Float>? = sharedInfiniteTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gps_ring_phase"
    )
    val flowingLightPhaseState: State<Float>? = if (sharedInfiniteTransition != null && showCalibrationRanges && calSnapshot.activeCalibration != null) {
        sharedInfiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "flowing_light_phase"
        )
    } else {
        null
    }
    val activeHighlightStrengthState = animateFloatAsState(
        targetValue = if (calSnapshot.activeCalibration != null) 1f else 0f,
        animationSpec = if (shouldAnimate) tween(durationMillis = 420, easing = FastOutSlowInEasing) else snap(),
        label = "home_minimap_cal_active_highlight"
    )
    val animatedCoverageProgressState = animateFloatAsState(
        targetValue = calSnapshot.coverageProgressFraction.coerceIn(0f, 1f),
        animationSpec = if (shouldAnimate) {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)
        } else {
            snap()
        },
        label = "home_minimap_cal_progress"
    )
    val calMarkerHits = remember { mutableListOf<Pair<KmzManualCalibration, Offset>>() }

    // Smooth visual crossfade flash when switching Normal <-> Satellite
    var layerSwitchSeq by remember { mutableStateOf(0) }
    LaunchedEffect(activeMapType) { layerSwitchSeq++ }
    val layerFadeAlphaState = animateFloatAsState(
        targetValue = 1f,
        animationSpec = if (shouldAnimate) tween(durationMillis = 240) else snap(),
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

        // Visual-only Google Maps-style pan & zoom state (strictly local to mini map display)
        var userPinchZoom by remember(mapModel.routeId) { mutableStateOf<Float?>(null) }
        var isTrackingGps by remember(mapModel.routeId) { mutableStateOf(true) }
        var manualCameraCenter by remember(mapModel.routeId) { mutableStateOf<GeoPoint?>(null) }
        var recenterFromCenter by remember(mapModel.routeId) { mutableStateOf<GeoPoint?>(null) }
        var recenterTrigger by remember(mapModel.routeId) { mutableStateOf(0) }
        val recenterAnimFraction = remember(mapModel.routeId) { Animatable(1f) }
        LaunchedEffect(recenterTrigger) {
            if (recenterTrigger > 0 && recenterFromCenter != null) {
                if (shouldAnimate) {
                    recenterAnimFraction.snapTo(0f)
                    recenterAnimFraction.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
                    )
                } else {
                    recenterAnimFraction.snapTo(1f)
                }
                manualCameraCenter = null
                recenterFromCenter = null
            }
        }

        val targetContinuousZoom = (userPinchZoom ?: defaultCamera.second).coerceIn(
            MiniMapViewportMath.MIN_MINI_MAP_PINCH_ZOOM,
            MiniMapViewportMath.MAX_MINI_MAP_PINCH_ZOOM
        )
        val animatedZoomState = animateFloatAsState(
            targetValue = targetContinuousZoom,
            animationSpec = if (shouldAnimate) {
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
            } else {
                snap()
            },
            label = "home_minimap_zoom_spring"
        )

        // Discrete (non-animated) camera center used for tile bitmap anchoring & accessibility semantics,
        // avoiding 60fps recompositions and main-thread Bitmap allocations during smooth spring frames.
        val discreteBaseCenter = remember(
            location?.latitude,
            location?.longitude,
            defaultCamera.first,
            targetContinuousZoom,
            viewportHeightPx,
            unwrappedRotation,
            isDirectionUpActive
        ) {
            if (location != null) {
                if (isDirectionUpActive) {
                    MiniMapViewportMath.computeFollowCameraCenter(
                        vehicleGeo = location,
                        continuousZoom = targetContinuousZoom,
                        viewportHeightPx = viewportHeightPx,
                        mapRotationDeg = unwrappedRotation,
                        isDirectionUpActive = true,
                        followYFraction = 0.56f
                    )
                } else {
                    location
                }
            } else {
                defaultCamera.first
            }
        }
        val discreteCameraCenter = remember(discreteBaseCenter, isTrackingGps, manualCameraCenter) {
            if (!isTrackingGps && manualCameraCenter != null) manualCameraCenter!! else discreteBaseCenter
        }

        // Helper evaluated only inside Canvas draw phase and discrete touch gesture callbacks
        fun resolveLiveGpsGeo(): GeoPoint? {
            val anchor = gpsAnchor
            if (location == null || anchor == null) return null
            val cosLat = cos(Math.toRadians(anchor.latitude)).coerceAtLeast(0.1)
            return GeoPoint(
                latitude = (anchor.latitude - animGpsDyState.value.toDouble() / 110_540.0).coerceIn(-85.05, 85.05),
                longitude = anchor.longitude + animGpsDxState.value.toDouble() / (111_320.0 * cosLat)
            )
        }

        fun resolveLiveCameraCenter(
            liveGpsGeo: GeoPoint? = resolveLiveGpsGeo(),
            liveZoom: Float = animatedZoomState.value,
            liveRotationDeg: Float = animatedRotationDegState.value
        ): GeoPoint {
            val baseFollow = if (liveGpsGeo != null) {
                if (isDirectionUpActive) {
                    MiniMapViewportMath.computeFollowCameraCenter(
                        vehicleGeo = liveGpsGeo,
                        continuousZoom = liveZoom,
                        viewportHeightPx = viewportHeightPx,
                        mapRotationDeg = liveRotationDeg,
                        isDirectionUpActive = true,
                        followYFraction = 0.56f
                    )
                } else {
                    liveGpsGeo
                }
            } else {
                defaultCamera.first
            }
            val recStart = recenterFromCenter
            val manual = manualCameraCenter
            val recFrac = recenterAnimFraction.value
            return when {
                !isTrackingGps && manual != null -> manual
                isTrackingGps && recStart != null && recFrac < 0.999f -> {
                    val t = recFrac.toDouble().coerceIn(0.0, 1.0)
                    GeoPoint(
                        latitude = (recStart.latitude + (baseFollow.latitude - recStart.latitude) * t)
                            .coerceIn(-85.0, 85.0),
                        longitude = recStart.longitude + (baseFollow.longitude - recStart.longitude) * t
                    )
                }
                else -> baseFollow
            }
        }

        val currentGroundRangeMetres = remember(discreteCameraCenter.latitude, viewportWidthPx, viewportHeightPx, targetContinuousZoom) {
            MiniMapViewportMath.computeGroundRangeMetres(
                continuousZoom = targetContinuousZoom,
                latitude = discreteCameraCenter.latitude,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx
            )
        }
        val detailLevel = remember(currentGroundRangeMetres) {
            KmzCentrelineMiniMapEngine.resolveDetailLevel(currentGroundRangeMetres)
        }

        // OpenStreetMap / Esri Satellite tile rendering plan with overscan padding (+128px) so
        // smooth GPU sub-pixel Mercator translation handles camera glide without 60fps Bitmap allocations.
        val renderPlan = remember(viewportWidthPx, viewportHeightPx, targetContinuousZoom) {
            MiniMapViewportMath.resolveTileRenderPlan(
                widthPx = viewportWidthPx + 128f,
                heightPx = viewportHeightPx + 128f,
                continuousZoom = targetContinuousZoom
            )
        }
        var tileAnchorCenter by remember(mapModel.routeId, renderPlan.renderBaseZoom, renderPlan.renderSizePx, activeMapType, isDark) {
            mutableStateOf(discreteCameraCenter)
        }
        // Only re-anchor & re-composite the Android tile Bitmap when the camera drifts > 44 px
        // at base zoom (well within the >=64 px overscan buffer), preventing per-frame Bitmap thrashing.
        val driftFromTileAnchor = remember(discreteCameraCenter, tileAnchorCenter, renderPlan.renderBaseZoom) {
            val offset = MiniMapViewportMath.geoToUnrotatedScreen(
                pt = tileAnchorCenter,
                center = discreteCameraCenter,
                viewportWidthPx = 0f,
                viewportHeightPx = 0f,
                continuousZoom = renderPlan.renderBaseZoom.toFloat()
            )
            hypot(offset.x, offset.y)
        }
        if (driftFromTileAnchor > 44f) {
            tileAnchorCenter = discreteCameraCenter
        }
        val tileResult = remember(
            tileAnchorCenter.latitude,
            tileAnchorCenter.longitude,
            renderPlan.renderBaseZoom,
            renderPlan.renderSizePx,
            isDark,
            activeMapType,
            tileUpdate
        ) {
            OsmTileManager.renderMapBitmapWithCoverage(
                context = context,
                center = tileAnchorCenter,
                widthPx = renderPlan.renderSizePx,
                heightPx = renderPlan.renderSizePx,
                zoom = renderPlan.renderBaseZoom,
                panOffsetX = 0f,
                panOffsetY = 0f,
                darkTheme = isDark && !isSatellite,
                mapType = activeMapType
            )
        }
        // Cache ImageBitmap wrapper once per rendered Bitmap instance (never re-wrap every Canvas frame)
        val cachedTileImageBitmap = remember(tileResult.bitmap) {
            tileResult.bitmap?.asImageBitmap()
        }

        // Google Maps-style single-finger pan (H/V/diagonal) + two-finger pinch zoom (strictly visual)
        val navGestureModifier = Modifier.miniMapNavigationGestures(
            enabled = enablePinchZoom || enableSingleFingerPan,
            onTransform = { centroid, pan, zoom ->
                val currentZ = userPinchZoom ?: defaultCamera.second
                val effectiveZoom = if (enablePinchZoom) zoom else 1f
                val effectivePanX = if (enableSingleFingerPan || !isTrackingGps) pan.x else 0f
                val effectivePanY = if (enableSingleFingerPan || !isTrackingGps) pan.y else 0f
                val liveRot = animatedRotationDegState.value
                val liveCenter = resolveLiveCameraCenter(liveRotationDeg = liveRot)
                val (candidateCenter, candidateZoom) = MiniMapViewportMath.applyFocalPinchAndPan(
                    currentCenter = liveCenter,
                    currentZoom = currentZ,
                    focalX = centroid.x,
                    focalY = centroid.y,
                    viewportWidthPx = viewportWidthPx,
                    viewportHeightPx = viewportHeightPx,
                    panX = effectivePanX,
                    panY = effectivePanY,
                    zoomChange = effectiveZoom,
                    mapRotationDeg = liveRot
                )
                val clampedZoom = candidateZoom.coerceIn(
                    MiniMapViewportMath.MIN_MINI_MAP_PINCH_ZOOM,
                    MiniMapViewportMath.MAX_MINI_MAP_PINCH_ZOOM
                )
                if (enablePinchZoom && zoom != 1f) {
                    userPinchZoom = clampedZoom
                }
                val didPan = hypot(effectivePanX, effectivePanY) > 0.25f
                if (didPan) {
                    isTrackingGps = false
                    recenterFromCenter = null
                    manualCameraCenter = candidateCenter
                } else if (!isTrackingGps) {
                    manualCameraCenter = candidateCenter
                }
            }
        )

        val calActiveCode = calSnapshot.activeCalibrationCode ?: "none"

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(navGestureModifier)
                .smartMapEdgeFade(
                    fadeToColor = containerFadeColor,
                    edgeSize = 10.dp,
                    cornerRadius = 18.dp,
                    showSubtleOutline = false
                )
                .semantics {
                    contentDescription =
                        "MiniMap layer=$activeMapType zoom=${"%.2f".format(Locale.US, targetContinuousZoom)} " +
                            "rangeM=${currentGroundRangeMetres.toInt()} tracking=$isTrackingGps " +
                            "center=${"%.5f,%.5f".format(Locale.US, discreteCameraCenter.latitude, discreteCameraCenter.longitude)} " +
                            "verifiedCalCount=${verifiedRangeGeometries.size} activeCal=$calActiveCode calVisible=$showCalibrationRanges"
                }
                .testTag("home_kmz_centreline_canvas")
        ) {
            val _t = tileUpdate
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val cx = w * 0.5f
            val cy = h * 0.5f

            // Read all animated State values exclusively inside the DrawScope so animations run
            // continuously on the render thread without triggering Compose recomposition.
            val liveZoom = animatedZoomState.value
            val liveRotationDeg = animatedRotationDegState.value
            val animatedGpsGeo = resolveLiveGpsGeo()
            val activeCameraCenter = resolveLiveCameraCenter(
                liveGpsGeo = animatedGpsGeo,
                liveZoom = liveZoom,
                liveRotationDeg = liveRotationDeg
            )
            val pulsePhase = pulsePhaseState?.value ?: 0.5f
            val gpsPulsePhase = gpsPulsePhaseState?.value ?: 0.35f
            val flowingLightPhase = flowingLightPhaseState?.value ?: 0f
            val activeHighlightStrength = activeHighlightStrengthState.value
            val animatedCoverageProgress = animatedCoverageProgressState.value
            val layerFadeAlpha = layerFadeAlphaState.value

            drawRect(color = canvasBg)

            // 1. Real OpenStreetMap or Satellite tile layer with smooth GPU sub-pixel Mercator translation
            rotate(degrees = liveRotationDeg, pivot = Offset(cx, cy)) {
                if (cachedTileImageBitmap != null) {
                    val anchorUnrotatedOffset = MiniMapViewportMath.geoToUnrotatedScreen(
                        pt = tileAnchorCenter,
                        center = activeCameraCenter,
                        viewportWidthPx = w,
                        viewportHeightPx = h,
                        continuousZoom = liveZoom
                    )
                    val effectiveTileScale = 2.0.pow((liveZoom - renderPlan.renderBaseZoom).toDouble()).toFloat()
                        .coerceIn(0.25f, 8.0f)
                    translate(
                        left = anchorUnrotatedOffset.x - cx,
                        top = anchorUnrotatedOffset.y - cy
                    ) {
                        scale(scale = effectiveTileScale, pivot = Offset(cx, cy)) {
                            drawImage(
                                image = cachedTileImageBitmap,
                                dstOffset = IntOffset(
                                    x = (cx - renderPlan.renderSizePx / 2f).toInt(),
                                    y = (cy - renderPlan.renderSizePx / 2f).toInt()
                                ),
                                dstSize = IntSize(renderPlan.renderSizePx, renderPlan.renderSizePx),
                                alpha = layerFadeAlpha
                            )
                        }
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
                    continuousZoom = liveZoom
                )
                return MiniMapViewportMath.unrotatedToScreenPoint(
                    unrotated = unrot,
                    viewportWidthPx = w,
                    viewportHeightPx = h,
                    mapRotationDeg = liveRotationDeg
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

            // 3c. Verified Chainage Correction Calibration Coverage Ranges (active glowing CTECS cyan + flowing wave; others soft verified green-teal)
            if (showCalibrationRanges && verifiedRangeGeometries.isNotEmpty()) {
                drawCalibrationCoverageOverlays(
                    rangeGeometries = verifiedRangeGeometries,
                    snapshot = calSnapshot,
                    inspectedCalibrationId = null,
                    activeHighlightStrength = activeHighlightStrength,
                    transitionPulseFraction = pulsePhase,
                    animatedCoverageProgress = animatedCoverageProgress,
                    mapRotationDeg = liveRotationDeg,
                    isDark = isDark || isSatellite,
                    isExpandedMode = false,
                    toScreen = ::toScreen,
                    outMarkerHits = calMarkerHits,
                    flowingLightPhase = flowingLightPhase,
                    useCtecsCyanActiveStyle = true,
                    onlyVerified = true
                )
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
                    (MiniMapViewportMath.TILE_SIZE * 2.0.pow(liveZoom.toDouble()))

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
                val effectiveScreenBearingDeg = effectiveBearing?.let { rawB -> rawB + liveRotationDeg }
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
        // Top-right visual-only control cluster: Optional Verified Ranges toggle + Tiny Animated Compass (N / DIR) + Normal/Satellite Switch
        val hasCalToggle = showCalibrationToggle && verifiedRangeGeometries.isNotEmpty()
        if (showLayerSwitch || showCompassSwitch || hasCalToggle) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (hasCalToggle) {
                    val calToggleBg by animateColorAsState(
                        targetValue = if (showCalibrationRanges) {
                            Color(0xDC082238)
                        } else {
                            if (isDark || isSatellite) Color(0xCC060C14) else Color(0xEBFFFFFF)
                        },
                        animationSpec = tween(200),
                        label = "cal_toggle_bg"
                    )
                    val calToggleFg = if (showCalibrationRanges) {
                        Color(0xFF22D3EE)
                    } else {
                        if (isDark || isSatellite) Color(0xFF94A3B8) else Color(0xFF475569)
                    }
                    val calToggleInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(calToggleBg)
                            .clickable(
                                interactionSource = calToggleInteraction,
                                indication = null
                            ) {
                                showCalibrationRanges = !showCalibrationRanges
                            }
                            .padding(horizontal = 6.5.dp, vertical = 4.5.dp)
                            .testTag("home_minimap_calibration_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timeline,
                            contentDescription = if (showCalibrationRanges) "Hide calibration ranges" else "Show calibration ranges",
                            tint = calToggleFg,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "CAL",
                            color = calToggleFg,
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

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
                                .graphicsLayer { rotationZ = animatedRotationDegState.value }
                        )
                        Text(
                            text = if (isDirectionUpActive) "DIR" else "N",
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

        // Top-left read-only status badges (Weak/Unavailable GPS + compact active verified calibration pill; NO LHS/RHS direction overlays)
        val hasWeakOrMissingGpsBadge = !hasGps || isWeakGps
        val activeVerifiedCal = if (showCalibrationRanges) calSnapshot.activeCalibration else null
        val showActiveCalPill = activeVerifiedCal != null && maxHeight >= 150.dp
        if (hasWeakOrMissingGpsBadge || showActiveCalPill) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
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

                if (showActiveCalPill && activeVerifiedCal != null) {
                    val distFromRefStr = calSnapshot.distanceFromReferenceMetres?.let {
                        HomeMiniMapCalibrationEngine.formatDistanceCompact(it)
                    } ?: "0 m"
                    val calPillBg = if (isDark || isSatellite) Color(0xDC06182A) else Color(0xF2FFFFFF)
                    val calPillText = if (isDark || isSatellite) Color(0xFFE0F7FA) else Color(0xFF0F172A)
                    val calPillSub = if (isDark || isSatellite) Color(0xFF7DD3FC) else Color(0xFF0369A1)
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(calPillBg)
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                            .testTag("home_minimap_calibration_info"),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.5.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF22D3EE))
                            )
                            Text(
                                text = "${activeVerifiedCal.displayCode} · Ref ${activeVerifiedCal.formattedManualReference}",
                                color = calPillText,
                                fontSize = 8.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!isTightMiniMapWidth) {
                            Text(
                                text = "${activeVerifiedCal.startChainage.format()}–${activeVerifiedCal.endChainage.format()} · $distFromRefStr · Verified",
                                color = calPillSub,
                                fontSize = 7.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Tiny animated Recenter button (visible ONLY when map was panned away from live GPS)
        AnimatedVisibility(
            visible = !isTrackingGps && hasGps,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.78f, animationSpec = tween(200)),
            exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.78f, animationSpec = tween(150)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 7.dp, bottom = 22.dp)
        ) {
            val recenterInteraction = remember { MutableInteractionSource() }
            val recenterBg = if (isDark || isSatellite) Color(0xE60B2239) else Color(0xF5FFFFFF)
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(recenterBg)
                    .clickable(
                        interactionSource = recenterInteraction,
                        indication = null
                    ) {
                        recenterFromCenter = resolveLiveCameraCenter()
                        isTrackingGps = true
                        recenterTrigger++
                    }
                    .testTag("home_minimap_recenter_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = "Recenter on live GPS location",
                    tint = ctecsBlue,
                    modifier = Modifier.size(16.dp)
                )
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
