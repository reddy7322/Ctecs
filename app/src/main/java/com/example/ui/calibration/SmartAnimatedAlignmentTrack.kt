package com.example.ui.calibration

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.AlignmentStoneState
import com.example.model.CalibrationVerificationStatus
import com.example.model.CenterlineOffsetZone
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.ParallelCenterlineOffset
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.TravelChainageDirection
import com.example.ui.settings.isSystemReducedMotionEnabled
import com.example.ui.theme.CtecsTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Minimalist 2D Schematic Highway Alignment Line Map.
 *
 * Displays ONLY essential chainage-monitoring geometry:
 * - Thin continuous highway centreline (remaining alignment in subtle grey).
 * - Active ±2.5 KM calibration range highlighted in CTECS blue.
 * - Verified reference marker(s) with distinct diamond/ring geometry & tap-to-inspect.
 * - Every 1 KM stone with compact chainage labels (distinguishing passed / current / upcoming).
 * - Subtle 500 m intermediate ticks along the centreline.
 * - Smoothly animated directional vehicle arrow + lightweight GPS pulse.
 * - Minimal zoom-in, zoom-out, and recenter controls.
 *
 * Strictly flat 2D schematic — zero satellite tiles, 3D terrain, buildings, POIs, or street clutter.
 */
@Composable
fun SmartAnimatedAlignmentTrack(
    activeRoute: RouteData?,
    effectiveAlignment: RouteAlignment?,
    matchResult: ChainageMatchResult,
    currentGpsPoint: GeoPoint?,
    currentGpsAccuracy: Float,
    speedMps: Float? = null,
    calibrations: List<KmzManualCalibration> = emptyList(),
    activeCalibration: KmzManualCalibration? = null,
    modifier: Modifier = Modifier,
    activeLaneOrDirection: String? = null,
    activeProjectId: String? = null,
    geometryAlignmentOverride: RouteAlignment? = null,
    liveOriginalChainageMillimetres: Long? = null,
    distanceAlongGeometryOverride: Double? = null,
    isCalibrationActiveAtCurrentPosition: Boolean? = null
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val reducedMotion = remember(context) { isSystemReducedMotionEnabled(context) }

    val isGpsStaleOrUnavailable = currentGpsPoint == null || matchResult.isGpsStaleOrUnavailable
    val resolvedLiveOrigMm: Long? = remember(
        isGpsStaleOrUnavailable,
        liveOriginalChainageMillimetres,
        matchResult.effectiveRawPreciseMillimetres,
        matchResult.effectivePreciseMillimetres,
        matchResult.confidence
    ) {
        if (isGpsStaleOrUnavailable) {
            null
        } else {
            liveOriginalChainageMillimetres
                ?: matchResult.effectiveRawPreciseMillimetres?.takeIf { matchResult.confidence != MatchConfidence.NO_MATCH }
                ?: matchResult.effectivePreciseMillimetres?.takeIf { matchResult.confidence != MatchConfidence.NO_MATCH }
        }
    }
    val resolvedLiveOrigM = resolvedLiveOrigMm?.let { Chainage.millimetresToRoundedMetres(it) }

    val geometryAlignment = remember(
        activeRoute?.id,
        activeRoute?.markers?.size,
        effectiveAlignment?.id,
        geometryAlignmentOverride?.id,
        resolvedLiveOrigM,
        matchResult.matchedAlignmentId,
        isGpsStaleOrUnavailable
    ) {
        geometryAlignmentOverride ?: KmzCalibrationEngine.resolveGeometryAlignmentForLivePosition(
            routeData = activeRoute,
            nominalAlignment = effectiveAlignment,
            targetOriginalChainageMetres = resolvedLiveOrigM,
            matchedAlignmentId = if (isGpsStaleOrUnavailable) null else matchResult.matchedAlignmentId
        )
    }

    val cachedGeometry = remember(
        activeRoute?.id,
        activeRoute?.markers?.size,
        geometryAlignment?.id,
        geometryAlignment?.direction,
        geometryAlignment?.points?.size,
        geometryAlignment?.points?.firstOrNull(),
        geometryAlignment?.points?.lastOrNull()
    ) {
        if (activeRoute != null && geometryAlignment != null && geometryAlignment.points.size >= 2) {
            ChainageMatcher.getOrCreateCachedGeometry(geometryAlignment, activeRoute.markers)
        } else {
            null
        }
    }

    val hasValidAlignment = cachedGeometry != null && cachedGeometry.points.size >= 2 && cachedGeometry.totalLengthM > 0.0
    val hasValidGpsOnAlignment = hasValidAlignment &&
        !isGpsStaleOrUnavailable &&
        matchResult.confidence != MatchConfidence.NO_MATCH &&
        matchResult.projectedPoint != null

    val resolvedCurrentDistAlongM: Double? = remember(
        hasValidGpsOnAlignment,
        distanceAlongGeometryOverride,
        activeRoute?.id,
        geometryAlignment?.id,
        resolvedLiveOrigMm,
        matchResult.distanceAlongAlignmentMetres,
        matchResult.matchedAlignmentId,
        cachedGeometry?.totalLengthM
    ) {
        if (!hasValidGpsOnAlignment || cachedGeometry == null) {
            null
        } else if (distanceAlongGeometryOverride != null && distanceAlongGeometryOverride.isFinite()) {
            distanceAlongGeometryOverride.coerceIn(0.0, cachedGeometry.totalLengthM)
        } else {
            val usingMarkerCorridor = geometryAlignment?.id?.endsWith(KmzCalibrationEngine.MARKER_CORRIDOR_SUFFIX) == true
            val matchAlignsWithGeom = (usingMarkerCorridor &&
                matchResult.matchedAlignmentId.equals(KmzCalibrationEngine.MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)) ||
                (!usingMarkerCorridor && (
                    matchResult.matchedAlignmentId.isBlank() ||
                        matchResult.matchedAlignmentId == geometryAlignment?.id
                    ))
            val candidateDist = matchResult.distanceAlongAlignmentMetres.takeIf {
                matchAlignsWithGeom && it.isFinite()
            }
            KmzCalibrationEngine.resolveConsistentDistanceAlongAlignment(
                routeData = activeRoute,
                targetAlignment = geometryAlignment,
                originalChainageMillimetres = resolvedLiveOrigMm,
                candidateDistanceAlongMetres = candidateDist
            )?.coerceIn(0.0, cachedGeometry.totalLengthM)
        }
    }

    // Track real movement direction from actual centreline progress
    var previousDistanceAlongM by remember(activeRoute?.id, effectiveAlignment?.id, geometryAlignment?.id) {
        mutableDoubleStateOf(Double.NaN)
    }
    var lastMovementTimestampMs by remember(activeRoute?.id, effectiveAlignment?.id, geometryAlignment?.id) {
        mutableLongStateOf(0L)
    }
    var detectedMovementDir by remember(activeRoute?.id, effectiveAlignment?.id, geometryAlignment?.id) {
        mutableStateOf(TravelChainageDirection.UNKNOWN)
    }

    LaunchedEffect(resolvedCurrentDistAlongM, matchResult.timestamp, hasValidGpsOnAlignment) {
        if (hasValidGpsOnAlignment && resolvedCurrentDistAlongM != null && resolvedCurrentDistAlongM.isFinite()) {
            val currDist = resolvedCurrentDistAlongM
            if (previousDistanceAlongM.isFinite()) {
                val delta = currDist - previousDistanceAlongM
                if (abs(delta) >= 0.6) {
                    lastMovementTimestampMs = System.currentTimeMillis()
                    val isIncreasingAlign = cachedGeometry?.direction != "DECREASING"
                    detectedMovementDir = when {
                        (delta > 0.0 && isIncreasingAlign) || (delta < 0.0 && !isIncreasingAlign) ->
                            TravelChainageDirection.FORWARD
                        else ->
                            TravelChainageDirection.REVERSE
                    }
                }
            }
            previousDistanceAlongM = currDist
        }
    }

    val effectiveTravelDir = when {
        matchResult.travelDirection != TravelChainageDirection.UNKNOWN -> matchResult.travelDirection
        detectedMovementDir != TravelChainageDirection.UNKNOWN -> detectedMovementDir
        else -> TravelChainageDirection.STATIONARY
    }

    val isTravelDecreasingAlongAlignment = remember(cachedGeometry?.direction, effectiveTravelDir) {
        val isAlignDecreasing = cachedGeometry?.direction == "DECREASING"
        val isReverse = effectiveTravelDir == TravelChainageDirection.REVERSE
        if (isAlignDecreasing) !isReverse else isReverse
    }

    // Smoothly animate projected distance along the real alignment polyline
    val targetDistFloat = if (hasValidGpsOnAlignment && cachedGeometry != null && resolvedCurrentDistAlongM != null) {
        resolvedCurrentDistAlongM.coerceIn(0.0, cachedGeometry.totalLengthM).toFloat()
    } else {
        0f
    }
    val animatedDistanceAlongM by animateFloatAsState(
        targetValue = targetDistFloat,
        animationSpec = if (reducedMotion) tween(0) else tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "animated_alignment_distance"
    )

    // Lightweight GPS pulse (read deferred to Canvas draw phase to prevent per-frame recomposition)
    val gpsPulseFractionState = if (hasValidGpsOnAlignment && !reducedMotion) {
        val infinite = rememberInfiniteTransition(label = "gps_pulse_transition")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "gps_pulse_fraction"
        )
    } else {
        null
    }

    var zoomFactor by remember(activeRoute?.id, effectiveAlignment?.id, geometryAlignment?.id) { mutableFloatStateOf(1.0f) }
    var panOffset by remember(activeRoute?.id, effectiveAlignment?.id, geometryAlignment?.id) { mutableStateOf(Offset.Zero) }
    var inspectedCalibration by remember(activeRoute?.id, effectiveAlignment?.id, geometryAlignment?.id) {
        mutableStateOf<KmzManualCalibration?>(null)
    }

    val parallelOffset = remember(matchResult, currentGpsPoint, hasValidGpsOnAlignment) {
        matchResult.parallelCenterlineOffset?.takeIf { hasValidGpsOnAlignment } ?: ParallelCenterlineOffset(
            zone = if (!hasValidGpsOnAlignment) CenterlineOffsetZone.OUTSIDE else matchResult.centerlineOffsetZone,
            perpendicularDistanceMetres = if (hasValidGpsOnAlignment) matchResult.offsetMetres else Double.POSITIVE_INFINITY,
            signedLateralOffsetMetres = if (hasValidGpsOnAlignment) matchResult.signedLateralOffsetMetres else 0.0,
            localTangentBearingDegrees = matchResult.localTangentBearingDegrees,
            projectedPoint = matchResult.projectedPoint.takeIf { hasValidGpsOnAlignment },
            gpsPoint = currentGpsPoint.takeIf { hasValidGpsOnAlignment },
            matchedAlignmentId = matchResult.matchedAlignmentId,
            matchedAlignmentName = matchResult.matchedAlignmentName
        )
    }

    val nominalAlignId = effectiveAlignment?.id?.removeSuffix(KmzCalibrationEngine.MARKER_CORRIDOR_SUFFIX)
    val alignmentCalibrations = remember(calibrations, activeRoute?.id, nominalAlignId) {
        if (activeRoute == null) emptyList()
        else calibrations.filter { cal ->
            cal.routeId == activeRoute.id && (
                nominalAlignId == null ||
                    cal.alignmentId == nominalAlignId ||
                    cal.alignmentId == activeRoute.id ||
                    cal.alignmentId.isBlank()
                )
        }
    }

    val calMapForStones = remember(alignmentCalibrations) {
        alignmentCalibrations.associateBy { KmzCalibrationEngine.recordStorageKey(it) }
    }

    val stoneDistBucket50m = resolvedCurrentDistAlongM?.let { (it / 50.0).roundToLong() }
    val stoneMarkers = remember(
        activeRoute?.id,
        activeRoute?.markers?.size,
        effectiveAlignment?.id,
        geometryAlignment?.id,
        calMapForStones,
        activeCalibration?.id,
        activeCalibration?.updatedAtMs,
        stoneDistBucket50m,
        hasValidGpsOnAlignment,
        isTravelDecreasingAlongAlignment,
        activeLaneOrDirection,
        activeProjectId
    ) {
        if (!hasValidAlignment) emptyList()
        else KmzCalibrationEngine.generateAlignmentStoneMarkers(
            routeData = activeRoute,
            targetAlignment = effectiveAlignment,
            calibrations = calMapForStones,
            currentDistanceAlongMetres = resolvedCurrentDistAlongM.takeIf { hasValidGpsOnAlignment },
            isTravelDecreasingAlongAlignment = isTravelDecreasingAlongAlignment,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId,
            includeHalfKmMarkers = true,
            focusOriginalChainageMetres = resolvedLiveOrigM,
            matchedAlignmentId = if (isGpsStaleOrUnavailable) null else matchResult.matchedAlignmentId,
            geometryAlignmentOverride = geometryAlignment
        )
    }

    val orderedCalibrations = remember(alignmentCalibrations) {
        alignmentCalibrations.sortedBy { it.manualReferenceMetres }
    }
    val focusedCalibration = inspectedCalibration ?: activeCalibration
    val focusedIndex = remember(orderedCalibrations, focusedCalibration?.id) {
        orderedCalibrations.indexOfFirst { it.id == focusedCalibration?.id }
    }
    val previousReferenceCal = if (focusedIndex > 0) orderedCalibrations[focusedIndex - 1] else null
    val nextReferenceCal = if (focusedIndex in 0 until orderedCalibrations.lastIndex) {
        orderedCalibrations[focusedIndex + 1]
    } else if (focusedIndex == -1 && orderedCalibrations.isNotEmpty()) {
        orderedCalibrations.first()
    } else null

    val isDark = c.isDark
    val mapCanvasBg = if (isDark) Color(0xFF000000) else Color(0xFFF6F8FA)
    val baseLineColor = if (isDark) Color(0xFF4B5563) else Color(0xFF9CA3AF)
    val passedStoneColor = if (isDark) Color(0xFF6B7280) else Color(0xFF9CA3AF)
    val upcomingStoneColor = if (isDark) Color(0xFFE5E7EB) else Color(0xFF1F2937)
    val labelTextColor = if (isDark) Color(0xFFD1D5DB) else Color(0xFF374151)
    val refMarkerColor = SmartCalibrationColors.ReferenceOrange
    val ctecsBlue = c.accent

    val stoneLabelPaint = remember(density, labelTextColor) {
        Paint().apply {
            isAntiAlias = true
            textSize = with(density) { 9.5.sp.toPx() }
            typeface = Typeface.MONOSPACE
            color = labelTextColor.toArgb()
        }
    }
    val currentStoneLabelPaint = remember(density, ctecsBlue) {
        Paint().apply {
            isAntiAlias = true
            textSize = with(density) { 10.sp.toPx() }
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = ctecsBlue.toArgb()
        }
    }
    val refLabelPaint = remember(density, refMarkerColor) {
        Paint().apply {
            isAntiAlias = true
            textSize = with(density) { 9.5.sp.toPx() }
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = refMarkerColor.toArgb()
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isDark) Color(0xFF07090D) else c.secondarySurface,
        border = BorderStroke(0.8.dp, c.subtleSeparator.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_animated_alignment_track_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Minimal single-line header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Timeline,
                    contentDescription = null,
                    tint = ctecsBlue,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (hasValidAlignment) {
                        effectiveAlignment?.name?.ifBlank { activeRoute?.name.orEmpty() } ?: "2D Line Map"
                    } else {
                        "2D Line Map"
                    },
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                val offsetBadgeColor by animateColorAsState(
                    targetValue = when (parallelOffset.zone) {
                        CenterlineOffsetZone.ON_LINE -> c.success
                        CenterlineOffsetZone.LEFT -> ctecsBlue
                        CenterlineOffsetZone.RIGHT -> c.accentSecondary
                        CenterlineOffsetZone.OUTSIDE -> c.warning
                    },
                    animationSpec = tween(180),
                    label = "parallel_offset_badge_color"
                )
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = offsetBadgeColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = parallelOffset.formattedBadge,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = offsetBadgeColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                            .testTag("parallel_centerline_offset_badge")
                    )
                }
            }

            // Flat 2D Schematic Line Map Canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(mapCanvasBg)
                    .testTag("smart_animated_alignment_canvas_box")
            ) {
                if (!hasValidAlignment || cachedGeometry == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Load KMZ/KML alignment",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = c.textSecondary,
                            modifier = Modifier.testTag("alignment_track_empty_state")
                        )
                    }
                } else {
                    val markerHitPositions = remember { mutableListOf<Pair<KmzManualCalibration, Offset>>() }

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(cachedGeometry.alignmentId) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    zoomFactor = (zoomFactor * zoom).coerceIn(0.65f, 8.0f)
                                    panOffset += pan
                                }
                            }
                            .pointerInput(alignmentCalibrations) {
                                detectTapGestures { tapOffset ->
                                    val hit = markerHitPositions.minByOrNull { (_, pos) ->
                                        (pos - tapOffset).getDistance()
                                    }
                                    if (hit != null && (hit.second - tapOffset).getDistance() <= 40f) {
                                        inspectedCalibration = if (inspectedCalibration?.id == hit.first.id) {
                                            null
                                        } else {
                                            hit.first
                                        }
                                    }
                                }
                            }
                    ) {
                        val pts = cachedGeometry.points
                        val decreasing = KmzCalibrationEngine.isDecreasingAlignment(activeRoute, geometryAlignment)
                        val activeCalForDisplay = activeCalibration?.takeIf {
                            it.isEnabled &&
                                it.verificationStatus == CalibrationVerificationStatus.VERIFIED &&
                                isCalibrationActiveAtCurrentPosition != false
                        }

                        // Determine viewport framing: prioritize actual live vehicle position first;
                        // include active ±2.5 km range when active at the current position.
                        val viewPoints: List<GeoPoint> = run {
                            if (hasValidGpsOnAlignment) {
                                val vehDist = animatedDistanceAlongM.toDouble().coerceIn(0.0, cachedGeometry.totalLengthM)
                                var lo = (vehDist - 2_800.0).coerceIn(0.0, cachedGeometry.totalLengthM)
                                var hi = (vehDist + 2_800.0).coerceIn(0.0, cachedGeometry.totalLengthM)
                                if (activeCalForDisplay != null) {
                                    val effAnchor = KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(
                                        activeCalForDisplay,
                                        activeRoute,
                                        geometryAlignment
                                    )
                                    val (calStart, calEnd) = KmzCalibrationEngine.resolveRangeDistanceWindowAlongAlignment(
                                        calibration = activeCalForDisplay,
                                        routeData = activeRoute,
                                        targetAlignment = geometryAlignment,
                                        effectiveAnchorDist = effAnchor,
                                        isDecreasingAlignment = decreasing
                                    )
                                    if (vehDist in (calStart - 1_500.0)..(calEnd + 1_500.0)) {
                                        lo = minOf(lo, (calStart - 400.0).coerceIn(0.0, cachedGeometry.totalLengthM))
                                        hi = maxOf(hi, (calEnd + 400.0).coerceIn(0.0, cachedGeometry.totalLengthM))
                                    }
                                }
                                samplePointsInRange(cachedGeometry, lo, hi)
                            } else if (activeCalForDisplay != null) {
                                val effAnchor = KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(
                                    activeCalForDisplay,
                                    activeRoute,
                                    geometryAlignment
                                )
                                val (calStart, calEnd) = KmzCalibrationEngine.resolveRangeDistanceWindowAlongAlignment(
                                    calibration = activeCalForDisplay,
                                    routeData = activeRoute,
                                    targetAlignment = geometryAlignment,
                                    effectiveAnchorDist = effAnchor,
                                    isDecreasingAlignment = decreasing
                                )
                                val lo = (calStart - 400.0).coerceIn(0.0, cachedGeometry.totalLengthM)
                                val hi = (calEnd + 400.0).coerceIn(0.0, cachedGeometry.totalLengthM)
                                samplePointsInRange(cachedGeometry, lo, hi)
                            } else {
                                pts
                            }
                        }.ifEmpty { pts }

                        val minLat = viewPoints.minOf { it.latitude }
                        val maxLat = viewPoints.maxOf { it.latitude }
                        val minLng = viewPoints.minOf { it.longitude }
                        val maxLng = viewPoints.maxOf { it.longitude }
                        val midLatRad = Math.toRadians((minLat + maxLat) * 0.5)
                        val cosLat = cos(midLatRad).coerceAtLeast(0.1)

                        val spanX = ((maxLng - minLng) * cosLat).coerceAtLeast(1e-4)
                        val spanY = (maxLat - minLat).coerceAtLeast(1e-4)
                        val padH = 26.dp.toPx()
                        val padV = 28.dp.toPx()
                        val availW = (size.width - padH * 2f).coerceAtLeast(10f)
                        val availH = (size.height - padV * 2f).coerceAtLeast(10f)
                        val baseScale = min(availW / spanX.toFloat(), availH / spanY.toFloat()) * zoomFactor

                        // Center viewport on live vehicle position (or active range midpoint) smoothly
                        val focusGeo = if (hasValidGpsOnAlignment) {
                            ChainageMatcher.interpolatePointAtDistanceAlongAlignment(
                                cachedGeometry,
                                animatedDistanceAlongM.toDouble()
                            )
                        } else {
                            GeoPoint((minLat + maxLat) * 0.5, (minLng + maxLng) * 0.5)
                        }
                        val cx = size.width * 0.5f + panOffset.x
                        val cy = (size.height - 20.dp.toPx()) * 0.5f + panOffset.y

                        fun geoToCanvas(pt: GeoPoint): Offset {
                            val dx = ((pt.longitude - focusGeo.longitude) * cosLat).toFloat() * baseScale
                            val dy = -(pt.latitude - focusGeo.latitude).toFloat() * baseScale
                            return Offset(cx + dx, cy + dy)
                        }

                        // 1. Subtle grey continuous highway centreline (remaining uncalibrated alignment)
                        val fullPath = Path()
                        pts.forEachIndexed { idx, pt ->
                            val pos = geoToCanvas(pt)
                            if (idx == 0) fullPath.moveTo(pos.x, pos.y)
                            else fullPath.lineTo(pos.x, pos.y)
                        }
                        drawPath(
                            path = fullPath,
                            color = baseLineColor,
                            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )

                        // 2. Highlight active ±2.5 KM range in CTECS Blue (other saved verified ranges in muted blue)
                        alignmentCalibrations.forEach { cal ->
                            val isVerifiedEnabled = cal.isEnabled &&
                                cal.verificationStatus == CalibrationVerificationStatus.VERIFIED
                            val isThisActive = activeCalForDisplay?.id == cal.id && isVerifiedEnabled
                            val effAnchor = KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(
                                cal,
                                activeRoute,
                                geometryAlignment
                            )
                            val (rawCovStart, rawCovEnd) = KmzCalibrationEngine.resolveRangeDistanceWindowAlongAlignment(
                                calibration = cal,
                                routeData = activeRoute,
                                targetAlignment = geometryAlignment,
                                effectiveAnchorDist = effAnchor,
                                isDecreasingAlignment = decreasing
                            )
                            val covStart = rawCovStart.coerceIn(0.0, cachedGeometry.totalLengthM)
                            val covEnd = rawCovEnd.coerceIn(0.0, cachedGeometry.totalLengthM)
                            if (covEnd > covStart + 1.0) {
                                val covPath = buildSubPolylinePath(
                                    cached = cachedGeometry,
                                    startDistM = covStart,
                                    endDistM = covEnd,
                                    geoToCanvas = ::geoToCanvas
                                )
                                val rangeColor = when {
                                    !isVerifiedEnabled -> SmartCalibrationColors.DisabledGrey.copy(alpha = 0.45f)
                                    isThisActive -> ctecsBlue
                                    else -> ctecsBlue.copy(alpha = 0.42f)
                                }
                                if (isThisActive) {
                                    drawPath(
                                        path = covPath,
                                        color = ctecsBlue.copy(alpha = 0.22f),
                                        style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )
                                }
                                drawPath(
                                    path = covPath,
                                    color = rangeColor,
                                    style = Stroke(
                                        width = if (isThisActive) 3.8.dp.toPx() else 2.6.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )

                                // Clean start & end boundary ticks for the active ±2.5 KM range
                                if (isThisActive) {
                                    listOf(covStart, covEnd).forEach { edgeDist ->
                                        val edgePt = geoToCanvas(
                                            ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedGeometry, edgeDist)
                                        )
                                        val tangentAngle = computeCanvasTangentAngle(cachedGeometry, edgeDist, ::geoToCanvas)
                                        val perpAngle = tangentAngle + (PI / 2.0).toFloat()
                                        val tickHalf = 5.5.dp.toPx()
                                        drawLine(
                                            color = ctecsBlue,
                                            start = Offset(
                                                edgePt.x - cos(perpAngle) * tickHalf,
                                                edgePt.y - sin(perpAngle) * tickHalf
                                            ),
                                            end = Offset(
                                                edgePt.x + cos(perpAngle) * tickHalf,
                                                edgePt.y + sin(perpAngle) * tickHalf
                                            ),
                                            strokeWidth = 1.6.dp.toPx(),
                                            cap = StrokeCap.Round
                                        )
                                    }
                                }
                            }
                        }

                        // 3. Draw 500 m intermediate markers (subtle ticks) and 1 KM stones with compact labels
                        val drawnLabelRects = mutableListOf<Offset>()
                        val minLabelDistPx = 44.dp.toPx()

                        stoneMarkers.forEach { stone ->
                            val pos = geoToCanvas(stone.point)
                            if (pos.x < -24f || pos.x > size.width + 24f || pos.y < -24f || pos.y > size.height + 24f) {
                                return@forEach
                            }
                            val tangentAngle = computeCanvasTangentAngle(cachedGeometry, stone.distanceAlongMetres, ::geoToCanvas)
                            val perpAngle = tangentAngle + (PI / 2.0).toFloat()

                            if (!stone.isKmStone) {
                                // Subtle 500 m intermediate perpendicular tick
                                val halfTick = 3.2.dp.toPx()
                                drawLine(
                                    color = passedStoneColor.copy(alpha = 0.65f),
                                    start = Offset(pos.x - cos(perpAngle) * halfTick, pos.y - sin(perpAngle) * halfTick),
                                    end = Offset(pos.x + cos(perpAngle) * halfTick, pos.y + sin(perpAngle) * halfTick),
                                    strokeWidth = 1.1.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                            } else {
                                // 1 KM stone: passed / current / upcoming distinction
                                val stoneColor = when (stone.state) {
                                    AlignmentStoneState.CURRENT -> ctecsBlue
                                    AlignmentStoneState.PASSED -> passedStoneColor
                                    AlignmentStoneState.UPCOMING -> upcomingStoneColor
                                }
                                if (stone.state == AlignmentStoneState.CURRENT) {
                                    drawCircle(
                                        color = ctecsBlue.copy(alpha = 0.28f),
                                        radius = 7.5.dp.toPx(),
                                        center = pos
                                    )
                                }
                                drawCircle(
                                    color = mapCanvasBg,
                                    radius = if (stone.state == AlignmentStoneState.CURRENT) 4.4.dp.toPx() else 3.4.dp.toPx(),
                                    center = pos
                                )
                                drawCircle(
                                    color = stoneColor,
                                    radius = if (stone.state == AlignmentStoneState.CURRENT) 3.2.dp.toPx() else 2.4.dp.toPx(),
                                    center = pos
                                )

                                // Compact kilometre label beside the stone (with collision avoidance)
                                val labelOffset = Offset(
                                    pos.x + cos(perpAngle) * 11.dp.toPx(),
                                    pos.y + sin(perpAngle) * 11.dp.toPx()
                                )
                                val canDrawLabel = stone.state == AlignmentStoneState.CURRENT ||
                                    drawnLabelRects.none { (it - labelOffset).getDistance() < minLabelDistPx }
                                if (canDrawLabel &&
                                    labelOffset.x in 4f..(size.width - 42.dp.toPx()) &&
                                    labelOffset.y in 12.dp.toPx()..(size.height - 24.dp.toPx())
                                ) {
                                    drawnLabelRects.add(labelOffset)
                                    val kmLabel = stone.label.substringBefore("+") + "K"
                                    val paint = if (stone.state == AlignmentStoneState.CURRENT) {
                                        currentStoneLabelPaint
                                    } else {
                                        stoneLabelPaint
                                    }
                                    drawContext.canvas.nativeCanvas.drawText(
                                        if (zoomFactor >= 1.5f || stone.state == AlignmentStoneState.CURRENT) stone.label else kmLabel,
                                        labelOffset.x,
                                        labelOffset.y + 3.dp.toPx(),
                                        paint
                                    )
                                }
                            }
                        }

                        // 4. Verified calibration reference markers (distinct diamond + code label)
                        markerHitPositions.clear()
                        alignmentCalibrations.forEach { cal ->
                            val effAnchor = KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(
                                cal,
                                activeRoute,
                                geometryAlignment
                            )
                            val refGeo = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(
                                cachedGeometry,
                                effAnchor.coerceIn(0.0, cachedGeometry.totalLengthM)
                            )
                            val refCanvasPos = geoToCanvas(refGeo)
                            markerHitPositions.add(cal to refCanvasPos)

                            val isVerifiedEnabled = cal.isEnabled &&
                                cal.verificationStatus == CalibrationVerificationStatus.VERIFIED
                            val isThisActive = activeCalForDisplay?.id == cal.id && isVerifiedEnabled
                            val isThisInspected = inspectedCalibration?.id == cal.id
                            val markerColor = if (!isVerifiedEnabled) {
                                SmartCalibrationColors.DisabledGrey
                            } else {
                                refMarkerColor
                            }

                            val r = if (isThisActive || isThisInspected) 6.dp.toPx() else 4.8.dp.toPx()
                            val diamond = Path().apply {
                                moveTo(refCanvasPos.x, refCanvasPos.y - r)
                                lineTo(refCanvasPos.x + r, refCanvasPos.y)
                                lineTo(refCanvasPos.x, refCanvasPos.y + r)
                                lineTo(refCanvasPos.x - r, refCanvasPos.y)
                                close()
                            }
                            if (isThisActive || isThisInspected) {
                                drawCircle(
                                    color = markerColor.copy(alpha = 0.25f),
                                    radius = 10.dp.toPx(),
                                    center = refCanvasPos
                                )
                            }
                            drawPath(path = diamond, color = markerColor)
                            drawPath(
                                path = diamond,
                                color = mapCanvasBg,
                                style = Stroke(width = 1.2.dp.toPx())
                            )

                            if (refCanvasPos.x in 4f..(size.width - 36.dp.toPx()) &&
                                refCanvasPos.y in 16.dp.toPx()..(size.height - 24.dp.toPx())
                            ) {
                                drawContext.canvas.nativeCanvas.drawText(
                                    cal.displayCode,
                                    refCanvasPos.x + 8.dp.toPx(),
                                    refCanvasPos.y - 4.dp.toPx(),
                                    refLabelPaint
                                )
                            }
                        }

                        // 5. Current vehicle directional arrow + lightweight GPS pulse on centreline
                        if (hasValidGpsOnAlignment && currentGpsPoint != null) {
                            val vehDist = animatedDistanceAlongM.toDouble().coerceIn(0.0, cachedGeometry.totalLengthM)
                            val vehGeo = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedGeometry, vehDist)
                            val vehPos = geoToCanvas(vehGeo)
                            var headingAngle = computeCanvasTangentAngle(cachedGeometry, vehDist, ::geoToCanvas)
                            if (isTravelDecreasingAlongAlignment) {
                                headingAngle += PI.toFloat()
                            }

                            // Lightweight GPS pulse ring
                            if (!reducedMotion && gpsPulseFractionState != null) {
                                val pulseFraction = gpsPulseFractionState.value
                                val pulseRadius = (6.dp.toPx() + pulseFraction * 12.dp.toPx())
                                drawCircle(
                                    color = ctecsBlue.copy(alpha = (1f - pulseFraction) * 0.45f),
                                    radius = pulseRadius,
                                    center = vehPos,
                                    style = Stroke(width = 1.4.dp.toPx())
                                )
                            }

                            // Crisp directional vehicle arrow aligned to centreline heading
                            val tipLen = 8.5.dp.toPx()
                            val wingLen = 6.dp.toPx()
                            val wingSpread = 2.35f // ~135 deg
                            val tip = Offset(
                                vehPos.x + cos(headingAngle) * tipLen,
                                vehPos.y + sin(headingAngle) * tipLen
                            )
                            val leftWing = Offset(
                                vehPos.x + cos(headingAngle + wingSpread) * wingLen,
                                vehPos.y + sin(headingAngle + wingSpread) * wingLen
                            )
                            val tailNotch = Offset(
                                vehPos.x - cos(headingAngle) * (tipLen * 0.28f),
                                vehPos.y - sin(headingAngle) * (tipLen * 0.28f)
                            )
                            val rightWing = Offset(
                                vehPos.x + cos(headingAngle - wingSpread) * wingLen,
                                vehPos.y + sin(headingAngle - wingSpread) * wingLen
                            )
                            val arrowPath = Path().apply {
                                moveTo(tip.x, tip.y)
                                lineTo(leftWing.x, leftWing.y)
                                lineTo(tailNotch.x, tailNotch.y)
                                lineTo(rightWing.x, rightWing.y)
                                close()
                            }
                            drawPath(path = arrowPath, color = Color.White)
                            drawPath(
                                path = arrowPath,
                                color = ctecsBlue,
                                style = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round)
                            )
                        }
                    }

                    // Minimal Zoom & Recenter Controls (top-right)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        SmallCanvasControlIcon(
                            icon = Icons.Default.Add,
                            contentDescription = "Zoom in alignment track",
                            testTag = "alignment_track_zoom_in_button",
                            onClick = { zoomFactor = (zoomFactor * 1.35f).coerceAtMost(8.0f) }
                        )
                        SmallCanvasControlIcon(
                            icon = Icons.Default.Remove,
                            contentDescription = "Zoom out alignment track",
                            testTag = "alignment_track_zoom_out_button",
                            onClick = { zoomFactor = (zoomFactor / 1.35f).coerceAtLeast(0.65f) }
                        )
                        SmallCanvasControlIcon(
                            icon = Icons.Default.CenterFocusStrong,
                            contentDescription = "Recenter alignment track",
                            testTag = "alignment_track_recenter_button",
                            onClick = {
                                zoomFactor = 1.0f
                                panOffset = Offset.Zero
                            }
                        )
                    }

                    // Minimal bottom telemetry strip
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(mapCanvasBg.copy(alpha = 0.85f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isGpsStaleOrUnavailable) "CH —" else "CH ${matchResult.displayChainage}",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = if (isGpsStaleOrUnavailable) c.warning else c.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("alignment_track_chainage_text")
                        )
                        val dirText = when (effectiveTravelDir) {
                            TravelChainageDirection.FORWARD -> "▲ FWD"
                            TravelChainageDirection.REVERSE -> "▼ REV"
                            else -> "• IDLE"
                        }
                        Text(
                            text = dirText,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ctecsBlue,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("alignment_track_direction_text")
                        )
                        val gpsUncertaintyText = when {
                            currentGpsPoint == null -> "No GPS"
                            matchResult.isGpsStaleOrUnavailable -> "Stale GPS"
                            matchResult.isUncertain -> "±${currentGpsAccuracy.toInt()}m"
                            else -> "GPS ±${String.format(Locale.US, "%.1f", currentGpsAccuracy)}m"
                        }
                        Text(
                            text = gpsUncertaintyText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                            color = if (isGpsStaleOrUnavailable || matchResult.isUncertain) c.warning else c.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("alignment_track_gps_uncertainty_text")
                        )
                    }
                }
            }

            // Compact Lateral Position Row (preserves existing tags)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("parallel_centerline_offset_detail_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = parallelOffset.formattedPositionLabel,
                    fontSize = 10.sp,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("parallel_centerline_position_label")
                )
                Text(
                    text = "${stoneMarkers.count { it.isKmStone }} KM stones",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = c.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            // Compact Reference Switcher Strip
            if (orderedCalibrations.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (orderedCalibrations.size > 1) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = mapCanvasBg,
                            border = BorderStroke(0.8.dp, c.subtleSeparator),
                            modifier = Modifier
                                .size(26.dp)
                                .clickable(enabled = previousReferenceCal != null) {
                                    previousReferenceCal?.let { inspectedCalibration = it }
                                }
                                .testTag("alignment_track_prev_ref_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = "Previous calibration reference",
                                    tint = if (previousReferenceCal != null) c.textPrimary else c.textSecondary.copy(alpha = 0.35f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        orderedCalibrations.forEach { cal ->
                            val isSelected = inspectedCalibration?.id == cal.id
                            val isActive = activeCalibration?.id == cal.id
                            val chipColor = if (isActive) ctecsBlue else refMarkerColor
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (isSelected || isActive) chipColor.copy(alpha = 0.16f) else mapCanvasBg,
                                border = BorderStroke(
                                    0.8.dp,
                                    if (isSelected || isActive) chipColor else c.subtleSeparator
                                ),
                                modifier = Modifier
                                    .clickable {
                                        inspectedCalibration = if (isSelected) null else cal
                                    }
                                    .testTag("alignment_track_marker_chip_${cal.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Place,
                                        contentDescription = null,
                                        tint = chipColor,
                                        modifier = Modifier.size(10.dp)
                                    )
                                    Text(
                                        text = "${cal.displayCode} ${cal.manualReferenceChainage.format()} (${cal.formattedOffset})",
                                        fontSize = 9.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = c.textPrimary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    if (orderedCalibrations.size > 1) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = mapCanvasBg,
                            border = BorderStroke(0.8.dp, c.subtleSeparator),
                            modifier = Modifier
                                .size(26.dp)
                                .clickable(enabled = nextReferenceCal != null) {
                                    nextReferenceCal?.let { inspectedCalibration = it }
                                }
                                .testTag("alignment_track_next_ref_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Next calibration reference",
                                    tint = if (nextReferenceCal != null) c.textPrimary else c.textSecondary.copy(alpha = 0.35f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Compact Reference Inspection Strip (only shown on tap)
            AnimatedVisibility(visible = inspectedCalibration != null) {
                inspectedCalibration?.let { inspected ->
                    val sdf = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = mapCanvasBg,
                        border = BorderStroke(0.8.dp, ctecsBlue.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inspected_calibration_marker_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = "${inspected.displayCode} · Ref ${inspected.manualReferenceChainage.format()} (${inspected.formattedOffset})",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = ctecsBlue,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${inspected.formattedBoundarySpan} · Orig ${inspected.originalKmzChainage.format()} · ${sdf.format(Date(inspected.updatedAtMs))}",
                                    fontSize = 9.5.sp,
                                    color = c.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close marker inspection",
                                tint = c.textSecondary,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { inspectedCalibration = null }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallCanvasControlIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit
) {
    val c = CtecsTheme.colors
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (c.isDark) Color(0xCC0D1117) else c.surface.copy(alpha = 0.90f),
        border = BorderStroke(0.8.dp, c.subtleSeparator),
        modifier = Modifier
            .size(26.dp)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = c.textPrimary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

private fun samplePointsInRange(
    cached: ChainageMatcher.CachedAlignmentGeometry,
    startDistM: Double,
    endDistM: Double
): List<GeoPoint> {
    if (endDistM <= startDistM || cached.points.size < 2) return cached.points
    val out = mutableListOf<GeoPoint>()
    val steps = 24
    for (i in 0..steps) {
        val d = startDistM + (endDistM - startDistM) * (i.toDouble() / steps)
        out.add(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, d))
    }
    return out
}

private fun computeCanvasTangentAngle(
    cached: ChainageMatcher.CachedAlignmentGeometry,
    distM: Double,
    geoToCanvas: (GeoPoint) -> Offset
): Float {
    val eps = 15.0
    val d0 = (distM - eps).coerceIn(0.0, cached.totalLengthM)
    val d1 = (distM + eps).coerceIn(0.0, cached.totalLengthM)
    val p0 = geoToCanvas(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, d0))
    val p1 = geoToCanvas(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, d1))
    val dx = p1.x - p0.x
    val dy = p1.y - p0.y
    return if (dx == 0f && dy == 0f) 0f else atan2(dy, dx)
}

private fun buildSubPolylinePath(
    cached: ChainageMatcher.CachedAlignmentGeometry,
    startDistM: Double,
    endDistM: Double,
    geoToCanvas: (GeoPoint) -> Offset
): Path {
    val path = Path()
    if (endDistM <= startDistM || cached.points.size < 2) return path

    val startPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, startDistM)
    val startCanvas = geoToCanvas(startPt)
    path.moveTo(startCanvas.x, startCanvas.y)

    for (i in cached.points.indices) {
        val d = cached.cumulativeDistances[i]
        if (d > startDistM && d < endDistM) {
            val ptCanvas = geoToCanvas(cached.points[i])
            path.lineTo(ptCanvas.x, ptCanvas.y)
        }
    }

    val endPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, endDistM)
    val endCanvas = geoToCanvas(endPt)
    path.lineTo(endCanvas.x, endCanvas.y)
    return path
}
