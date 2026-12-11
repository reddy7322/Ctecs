package com.example.ui.map

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationVerificationStatus
import com.example.model.CenterlineOffsetZone
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.ParallelCenterlineOffset
import com.example.model.RouteData
import com.example.model.SmartCalibrationNavSummary
import com.example.ui.calibration.SmartCalibrationColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Calibration state displayed on the Home Page Mini-Map.
 */
enum class HomeMiniMapCalibrationStatus(val label: String) {
    ACTIVE("Active"),
    APPROACHING("Approaching"),
    OUTSIDE_COVERAGE("Inactive"),
    GPS_UNAVAILABLE("GPS Off")
}

/**
 * Animated calibration status bulb color state on the Home Page Mini-Map:
 * - GREEN: Active and valid calibration.
 * - AMBER: Approaching calibration range or transition.
 * - RED: Calibration unavailable or invalid.
 * - GREY: GPS unavailable or calibration inactive.
 */
enum class HomeMiniMapCalibrationBulbState(val label: String) {
    GREEN("Active"),
    AMBER("Approaching"),
    RED("Unavailable"),
    GREY("Inactive")
}

/**
 * 3-level tap interaction states for the Home Page Mini-Map Smart Calibration control:
 * - COLLAPSED (Level 1): Animated status bulb only.
 * - MINI (Level 2): Compact mini card (ID, corrected/original chainage, offset, progress).
 * - DETAILED (Level 3): Compact detailed card with full live metrics and Prev/Next chips.
 */
enum class CalibrationMiniMapLevel {
    COLLAPSED,
    MINI,
    DETAILED
}

/**
 * Pure presentation snapshot for the Home Page Mini-Map derived strictly from the
 * centralized authoritative calibration engine state (`liveMatchResult` + `smartCalibrationNavSummary`).
 * Never recalculates or overrides calibrated chainages.
 */
data class HomeMiniMapCalibrationSnapshot(
    val status: HomeMiniMapCalibrationStatus = HomeMiniMapCalibrationStatus.OUTSIDE_COVERAGE,
    val bulbState: HomeMiniMapCalibrationBulbState = HomeMiniMapCalibrationBulbState.GREY,
    val statusLabel: String = HomeMiniMapCalibrationStatus.OUTSIDE_COVERAGE.label,
    val gpsQualityNote: String? = null,
    val originalChainageText: String = "--+---",
    val correctedChainageText: String = "--+---",
    val isCorrectedOutputActive: Boolean = false,
    val activeCalibration: KmzManualCalibration? = null,
    val approachingCalibration: KmzManualCalibration? = null,
    val previousCalibration: KmzManualCalibration? = null,
    val nextCalibration: KmzManualCalibration? = null,
    val activeCalibrationCode: String? = null,
    val verifiedReferenceText: String? = null,
    val correctionOffsetText: String? = null,
    val distanceFromReferenceMetres: Double? = null,
    val remainingCoverageMetres: Double? = null,
    val distanceToApproachingBoundaryMetres: Double? = null,
    val coverageProgressFraction: Float = 0f,
    val gpsAccuracyMetres: Float = 0f,
    val isGpsReliable: Boolean = false,
    val lateralOffsetBadge: String = "OUTSIDE",
    val totalRouteCalibrationsCount: Int = 0,
    val enabledRouteCalibrationsCount: Int = 0
)

/**
 * Precomputed alignment geometry for a single calibration's ±2.5 km (5 km total) coverage corridor
 * along the actual KMZ/KML route polyline. Built outside the Canvas draw loop for smooth performance.
 */
data class CalibrationMapRangeGeometry(
    val calibration: KmzManualCalibration,
    val alignmentId: String,
    val cachedGeometry: ChainageMatcher.CachedAlignmentGeometry,
    val anchorDistanceAlongM: Double,
    val startDistanceAlongM: Double,
    val endDistanceAlongM: Double,
    val coveragePoints: List<GeoPoint>,
    val startBoundaryPoint: GeoPoint,
    val endBoundaryPoint: GeoPoint,
    val referencePoint: GeoPoint,
    val isDisabledOrUnverified: Boolean
)

/**
 * Pure, JVM-testable helper for resolving Home Page Mini-Map calibration visualization state,
 * precomputing alignment coverage geometry, unrotating tap gestures, and formatting distances.
 */
object HomeMiniMapCalibrationEngine {

    const val APPROACHING_THRESHOLD_METRES = 1_500.0
    const val POOR_GPS_ACCURACY_METRES = 25.0f
    const val UNAVAILABLE_GPS_ACCURACY_METRES = 35.0f

    fun resolveSnapshot(
        routeData: RouteData?,
        matchResult: ChainageMatchResult?,
        location: GeoPoint?,
        gpsAccuracy: Float,
        calibrations: List<KmzManualCalibration>,
        activeCalibration: KmzManualCalibration?,
        navSummary: SmartCalibrationNavSummary?
    ): HomeMiniMapCalibrationSnapshot {
        val routeCals = rememberOrderedRouteCalibrations(routeData, calibrations, navSummary)
        val enabledVerifiedCals = routeCals.filter {
            it.isEnabled && it.verificationStatus == CalibrationVerificationStatus.VERIFIED
        }

        val hasLocation = location != null
        val validAcc = gpsAccuracy.isFinite() && gpsAccuracy > 0f
        val isPoorGps = hasLocation && (!validAcc || gpsAccuracy > POOR_GPS_ACCURACY_METRES)
        val isGpsUnavailable = !hasLocation ||
            (validAcc && gpsAccuracy > UNAVAILABLE_GPS_ACCURACY_METRES) ||
            (matchResult != null && matchResult.confidence == MatchConfidence.NO_MATCH && matchResult.chainage == null)

        val isGpsReliable = hasLocation &&
            validAcc &&
            gpsAccuracy <= POOR_GPS_ACCURACY_METRES &&
            matchResult != null &&
            matchResult.confidence != MatchConfidence.NO_MATCH &&
            !matchResult.isUncertain

        val gpsQualityNote = when {
            !hasLocation -> "Waiting for GPS signal"
            validAcc && gpsAccuracy > UNAVAILABLE_GPS_ACCURACY_METRES ->
                String.format(Locale.US, "GPS ±%.0f m · unreliable fix", gpsAccuracy)
            isPoorGps && validAcc ->
                String.format(Locale.US, "Poor GPS (±%.0f m) · switching held", gpsAccuracy)
            matchResult?.isUncertain == true ->
                "Stabilizing GPS fix"
            else -> null
        }

        val rawChainage = matchResult?.rawUncorrectedChainage ?: matchResult?.chainage
        val displayChainage = matchResult?.chainage

        val summaryActiveCal = navSummary?.activeCalibration?.takeIf { navSummary.isSmartCalibrationActive }
        val authoritativeActiveCal = if (!isGpsUnavailable) {
            summaryActiveCal ?: activeCalibration?.takeIf {
                matchResult?.source == ChainageSource.CUSTOM_CORRECTION
            }
        } else null

        val isCorrectedActive = authoritativeActiveCal != null && !isGpsUnavailable

        val currentDistAlong = matchResult?.distanceAlongAlignmentMetres?.takeIf {
            it.isFinite() && matchResult.confidence != MatchConfidence.NO_MATCH
        }

        val targetAlign = if (routeData != null) {
            KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = matchResult?.matchedAlignmentId?.takeIf { it.isNotBlank() },
                alignmentName = matchResult?.matchedAlignmentName?.takeIf { it.isNotBlank() }
            )
        } else null
        val isDecreasing = KmzCalibrationEngine.isDecreasingAlignment(routeData, targetAlign)

        val effectiveActiveAnchorDist = authoritativeActiveCal?.let { cal ->
            KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(cal, routeData, targetAlign)
        }

        val distanceFromRef: Double? = when {
            authoritativeActiveCal == null -> null
            navSummary?.distanceFromActiveAnchorMetres != null &&
                navSummary.activeCalibration?.id == authoritativeActiveCal.id ->
                navSummary.distanceFromActiveAnchorMetres
            matchResult?.distanceFromCalibrationAnchorMetres != null ->
                matchResult.distanceFromCalibrationAnchorMetres
            currentDistAlong != null && effectiveActiveAnchorDist != null ->
                abs(currentDistAlong - effectiveActiveAnchorDist)
            else -> null
        }

        val remainingCoverageM: Double? = if (authoritativeActiveCal != null) {
            if (navSummary?.remainingCoverageMetres != null &&
                navSummary.activeCalibration?.id == authoritativeActiveCal.id
            ) {
                navSummary.remainingCoverageMetres
            } else if (currentDistAlong != null && effectiveActiveAnchorDist != null) {
                authoritativeActiveCal.computeRemainingCoverageMetres(
                    currentDistanceAlongMetres = currentDistAlong,
                    effectiveAnchorDistanceAlongMetres = effectiveActiveAnchorDist,
                    isDecreasingAlignment = isDecreasing
                )
            } else if (distanceFromRef != null) {
                max(0.0, authoritativeActiveCal.coverageRadiusMetres - distanceFromRef)
            } else {
                authoritativeActiveCal.coverageRadiusMetres
            }
        } else null

        val coverageProgress: Float = if (authoritativeActiveCal != null) {
            if (currentDistAlong != null && effectiveActiveAnchorDist != null) {
                authoritativeActiveCal.computeCoverageProgress(
                    currentDistanceAlongMetres = currentDistAlong,
                    isDecreasingAlignment = isDecreasing,
                    effectiveAnchorDistanceAlongMetres = effectiveActiveAnchorDist
                )
            } else {
                (navSummary?.coverageProgressFraction ?: 0.5f).coerceIn(0f, 1f)
            }
        } else 0f

        // Detect approaching calibration when outside active coverage OR approaching next verified range ahead
        var approachingCal: KmzManualCalibration? = null
        var distToApproachM: Double? = null
        if (!isGpsUnavailable && authoritativeActiveCal != null &&
            navSummary?.dynamicStatus == com.example.model.CalibrationDynamicStatus.APPROACHING_NEXT_RANGE &&
            navSummary.nextCalibration != null
        ) {
            approachingCal = navSummary.nextCalibration
            distToApproachM = navSummary.distanceToNextRangeMetres ?: remainingCoverageM
        } else if (!isGpsUnavailable && authoritativeActiveCal == null && currentDistAlong != null && enabledVerifiedCals.isNotEmpty()) {
            val activeAlignId = targetAlign?.id ?: routeData?.id
            val sameAlignCals = enabledVerifiedCals.filter { cal ->
                activeAlignId == null ||
                    cal.alignmentId.isBlank() ||
                    cal.alignmentId == activeAlignId ||
                    (routeData != null && routeData.alignments.size <= 1 && cal.alignmentId == routeData.id)
            }
            var bestDist = Double.MAX_VALUE
            var bestCal: KmzManualCalibration? = null
            for (cal in sameAlignCals) {
                val anchorDist = KmzCalibrationEngine.resolveEffectiveAnchorDistanceAlongMetres(cal, routeData, targetAlign)
                val covStart = anchorDist - cal.coverageBeforeMetres
                val covEnd = anchorDist + cal.coverageAfterMetres
                val distToBoundary = when {
                    currentDistAlong < covStart -> covStart - currentDistAlong
                    currentDistAlong > covEnd -> currentDistAlong - covEnd
                    else -> 0.0
                }
                if (distToBoundary > 0.0 && distToBoundary <= APPROACHING_THRESHOLD_METRES && distToBoundary < bestDist) {
                    bestDist = distToBoundary
                    bestCal = cal
                }
            }
            if (bestCal != null) {
                approachingCal = bestCal
                distToApproachM = bestDist
            }
        }

        val status = when {
            isGpsUnavailable -> HomeMiniMapCalibrationStatus.GPS_UNAVAILABLE
            isCorrectedActive -> HomeMiniMapCalibrationStatus.ACTIVE
            approachingCal != null -> HomeMiniMapCalibrationStatus.APPROACHING
            else -> HomeMiniMapCalibrationStatus.OUTSIDE_COVERAGE
        }

        val isAlignmentMismatch =
            navSummary?.coverageStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH ||
                matchResult?.calibrationValidationStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name
        val isInvalidActiveCalibration =
            activeCalibration != null &&
                (!activeCalibration.isEnabled || activeCalibration.verificationStatus != CalibrationVerificationStatus.VERIFIED)
        val isCalibrationUnavailableOnRoute = routeData != null && enabledVerifiedCals.isEmpty()

        val bulbState = when {
            isGpsUnavailable -> HomeMiniMapCalibrationBulbState.GREY
            isAlignmentMismatch || isInvalidActiveCalibration || isCalibrationUnavailableOnRoute ->
                HomeMiniMapCalibrationBulbState.RED
            isCorrectedActive -> HomeMiniMapCalibrationBulbState.GREEN
            approachingCal != null -> HomeMiniMapCalibrationBulbState.AMBER
            else -> HomeMiniMapCalibrationBulbState.GREY
        }

        // Previous & Next calibration references along route
        val prevCal = navSummary?.previousCalibration ?: resolveAdjacentCalibration(
            ordered = enabledVerifiedCals,
            active = authoritativeActiveCal,
            currentDistAlong = currentDistAlong,
            isPrevious = true
        )
        val nextCal = navSummary?.nextCalibration ?: resolveAdjacentCalibration(
            ordered = enabledVerifiedCals,
            active = authoritativeActiveCal,
            currentDistAlong = currentDistAlong,
            isPrevious = false
        )

        val lateralBadge = when {
            isGpsUnavailable || matchResult == null || matchResult.confidence == MatchConfidence.NO_MATCH ->
                CenterlineOffsetZone.OUTSIDE.shortBadgeLabel
            matchResult.parallelCenterlineOffset != null ->
                matchResult.parallelCenterlineOffset.formattedBadge
            else ->
                ParallelCenterlineOffset.formatLateralOffsetBadge(
                    matchResult.centerlineOffsetZone,
                    matchResult.offsetMetres
                )
        }

        val origText = matchResult?.displayRawChainage?.takeIf { it != "---" }
            ?: rawChainage?.format()
            ?: "--+---"
        val corrText = matchResult?.displayChainage?.takeIf { it != "---" }
            ?: displayChainage?.format()
            ?: navSummary?.currentChainageFormatted?.takeIf { it.isNotBlank() }
            ?: origText

        return HomeMiniMapCalibrationSnapshot(
            status = status,
            bulbState = bulbState,
            statusLabel = status.label,
            gpsQualityNote = gpsQualityNote,
            originalChainageText = origText,
            correctedChainageText = corrText,
            isCorrectedOutputActive = isCorrectedActive,
            activeCalibration = authoritativeActiveCal,
            approachingCalibration = approachingCal,
            previousCalibration = prevCal,
            nextCalibration = nextCal,
            activeCalibrationCode = authoritativeActiveCal?.displayCode,
            verifiedReferenceText = authoritativeActiveCal?.formattedManualReference,
            correctionOffsetText = authoritativeActiveCal?.formattedOffset,
            distanceFromReferenceMetres = distanceFromRef,
            remainingCoverageMetres = remainingCoverageM,
            distanceToApproachingBoundaryMetres = distToApproachM,
            coverageProgressFraction = coverageProgress,
            gpsAccuracyMetres = if (validAcc) gpsAccuracy else 0f,
            isGpsReliable = isGpsReliable,
            lateralOffsetBadge = lateralBadge,
            totalRouteCalibrationsCount = routeCals.size,
            enabledRouteCalibrationsCount = enabledVerifiedCals.size
        )
    }

    private fun rememberOrderedRouteCalibrations(
        routeData: RouteData?,
        calibrations: List<KmzManualCalibration>,
        navSummary: SmartCalibrationNavSummary?
    ): List<KmzManualCalibration> {
        val source = if (calibrations.isNotEmpty()) {
            calibrations
        } else {
            navSummary?.allRouteCalibrations.orEmpty()
        }
        val filtered = if (routeData != null) {
            source.filter { it.routeId == routeData.id }
        } else {
            source
        }
        return filtered.distinctBy { it.id }.sortedBy { it.manualReferenceMetres }
    }

    private fun resolveAdjacentCalibration(
        ordered: List<KmzManualCalibration>,
        active: KmzManualCalibration?,
        currentDistAlong: Double?,
        isPrevious: Boolean
    ): KmzManualCalibration? {
        if (ordered.isEmpty()) return null
        if (active != null) {
            val idx = ordered.indexOfFirst { it.id == active.id }
            if (idx >= 0) {
                return if (isPrevious) ordered.getOrNull(idx - 1) else ordered.getOrNull(idx + 1)
            }
        }
        if (currentDistAlong != null) {
            return if (isPrevious) {
                ordered.filter { it.anchorDistanceAlongMetres <= currentDistAlong }.lastOrNull()
            } else {
                ordered.filter { it.anchorDistanceAlongMetres > currentDistAlong }.firstOrNull()
            }
        }
        return if (isPrevious) null else ordered.firstOrNull()
    }

    /**
     * Precomputes exact KMZ/KML sub-polyline geometry for every saved calibration on [routeData].
     * Each calibration independently spans [coverageBeforeMetres] before and [coverageAfterMetres]
     * after its reference point (default ±2.5 km = 5 km total).
     */
    fun buildRangeGeometries(
        routeData: RouteData?,
        calibrations: List<KmzManualCalibration>
    ): List<CalibrationMapRangeGeometry> {
        if (routeData == null || routeData.alignments.isEmpty() || calibrations.isEmpty()) {
            return emptyList()
        }
        val routeCals = calibrations
            .filter { it.routeId == routeData.id }
            .distinctBy { it.id }
            .sortedBy { it.manualReferenceMetres }
        if (routeCals.isEmpty()) return emptyList()

        val result = ArrayList<CalibrationMapRangeGeometry>(routeCals.size)
        for (cal in routeCals) {
            val align = KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = cal.alignmentId.takeIf { it.isNotBlank() },
                alignmentName = cal.alignmentName.takeIf { it.isNotBlank() }
            ) ?: continue
            if (align.points.size < 2) continue

            val cached = ChainageMatcher.getOrCreateCachedGeometry(align, routeData.markers)
            if (cached.totalLengthM <= 0.0 || cached.points.size < 2) continue

            val rawAnchorDist = if (cal.anchorDistanceAlongMetres.isFinite() && cal.anchorDistanceAlongMetres > 0.0) {
                cal.anchorDistanceAlongMetres
            } else {
                KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(
                    routeData = routeData,
                    originalKmzMetres = cal.originalKmzMetres,
                    targetAlignment = align
                ).distanceAlongAlignmentMetres
            }

            val anchorDist = rawAnchorDist.coerceIn(0.0, cached.totalLengthM)
            val startDist = (anchorDist - cal.coverageBeforeMetres).coerceIn(0.0, cached.totalLengthM)
            val endDist = (anchorDist + cal.coverageAfterMetres).coerceIn(0.0, cached.totalLengthM)
            if (endDist <= startDist + 1.0) continue

            val pts = extractSubPolylineGeoPoints(cached, startDist, endDist)
            if (pts.size < 2) continue

            val refPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, anchorDist)
            val disabled = !cal.isEnabled || cal.verificationStatus != CalibrationVerificationStatus.VERIFIED

            result.add(
                CalibrationMapRangeGeometry(
                    calibration = cal,
                    alignmentId = align.id,
                    cachedGeometry = cached,
                    anchorDistanceAlongM = anchorDist,
                    startDistanceAlongM = startDist,
                    endDistanceAlongM = endDist,
                    coveragePoints = pts,
                    startBoundaryPoint = pts.first(),
                    endBoundaryPoint = pts.last(),
                    referencePoint = refPt,
                    isDisabledOrUnverified = disabled
                )
            )
        }
        return result
    }

    /**
     * Extracts exact [GeoPoint] sub-polyline along [cached] from [startDistM] to [endDistM].
     */
    fun extractSubPolylineGeoPoints(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        startDistM: Double,
        endDistM: Double
    ): List<GeoPoint> {
        if (endDistM <= startDistM || cached.points.size < 2) return emptyList()
        val clampedStart = startDistM.coerceIn(0.0, cached.totalLengthM)
        val clampedEnd = endDistM.coerceIn(clampedStart, cached.totalLengthM)
        if (clampedEnd <= clampedStart + 0.1) return emptyList()

        val points = ArrayList<GeoPoint>()
        points.add(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, clampedStart))
        for (i in 1 until cached.points.size - 1) {
            val d = cached.cumulativeDistances[i]
            if (d > clampedStart && d < clampedEnd) {
                points.add(cached.points[i])
            }
        }
        points.add(ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, clampedEnd))
        return points
    }

    /**
     * Transforms a screen-space tap offset back into unrotated map canvas coordinates
     * so calibration marker hit-testing stays exact in Direction-Up rotated maps.
     */
    fun unrotateTapOffset(
        tapOffset: Offset,
        pivotX: Float,
        pivotY: Float,
        mapRotationDeg: Float
    ): Offset {
        if (abs(mapRotationDeg % 360f) < 0.01f) return tapOffset
        val rad = Math.toRadians((-mapRotationDeg).toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val dx = tapOffset.x - pivotX
        val dy = tapOffset.y - pivotY
        return Offset(
            x = pivotX + dx * cosR - dy * sinR,
            y = pivotY + dx * sinR + dy * cosR
        )
    }

    /**
     * Formats short distance readouts cleanly (e.g. "313 m", "2.19 km").
     */
    fun formatDistanceCompact(metres: Double?): String {
        if (metres == null || !metres.isFinite()) return "--"
        val clean = max(0.0, metres)
        return if (clean >= 1000.0) {
            String.format(Locale.US, "%.2f km", clean / 1000.0)
        } else {
            "${clean.roundToLong()} m"
        }
    }
}

/**
 * Draws all visible calibration coverage corridors, animated active progress highlight,
 * start/end chainage boundaries, and prominent reference points directly on the Home Mini-Map Canvas.
 *
 * Returns hit-testable screen positions (in unrotated canvas coordinates) for tap-to-inspect markers.
 */
internal fun DrawScope.drawCalibrationCoverageOverlays(
    rangeGeometries: List<CalibrationMapRangeGeometry>,
    snapshot: HomeMiniMapCalibrationSnapshot,
    inspectedCalibrationId: String?,
    activeHighlightStrength: Float,
    transitionPulseFraction: Float,
    animatedCoverageProgress: Float,
    mapRotationDeg: Float,
    isDark: Boolean,
    isExpandedMode: Boolean,
    toScreen: (GeoPoint) -> Offset,
    outMarkerHits: MutableList<Pair<KmzManualCalibration, Offset>>,
    flowingLightPhase: Float = 0f,
    useCtecsCyanActiveStyle: Boolean = false,
    onlyVerified: Boolean = false
) {
    outMarkerHits.clear()
    if (rangeGeometries.isEmpty()) return

    val visibleRanges = if (onlyVerified) {
        rangeGeometries.filter { !it.isDisabledOrUnverified }
    } else {
        rangeGeometries
    }
    if (visibleRanges.isEmpty()) return

    val w = size.width
    val h = size.height
    val boundPad = maxOf(w, h) * 0.55f

    val activeId = snapshot.activeCalibration?.id
    val approachingId = snapshot.approachingCalibration?.id

    // Draw order: disabled -> saved -> approaching -> inspected -> active (always on top)
    val ordered = visibleRanges.sortedBy { range ->
        val id = range.calibration.id
        when {
            id == activeId -> 4
            id == inspectedCalibrationId -> 3
            id == approachingId -> 2
            !range.isDisabledOrUnverified -> 1
            else -> 0
        }
    }

    val ctecsActiveBlue = Color(0xFF00B4FF)
    val ctecsActiveCyan = Color(0xFF22D3EE)
    val otherVerifiedGreenTeal = Color(0xFF10B981)

    val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDark) Color(0xE60B1220).toArgb() else Color(0xF2FFFFFF).toArgb()
        style = Paint.Style.FILL
    }
    val labelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.dp.toPx()
    }
    val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = (if (isExpandedMode) 10.sp else 8.8.sp).toPx()
        isFakeBoldText = true
        typeface = android.graphics.Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    val boundaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 8.5.sp.toPx()
        isFakeBoldText = true
        typeface = android.graphics.Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
        color = if (isDark) Color(0xFFE2E8F0).toArgb() else Color(0xFF0F172A).toArgb()
    }

    for ((idx, range) in ordered.withIndex()) {
        val cal = range.calibration
        val isActive = cal.id == activeId && !range.isDisabledOrUnverified
        val isApproaching = cal.id == approachingId && !range.isDisabledOrUnverified && !isActive
        val isInspected = cal.id == inspectedCalibrationId

        // Project coverage polyline and cull quickly if completely outside visible bounds
        val screenPts = ArrayList<Offset>(range.coveragePoints.size)
        var anyVisible = false
        for (pt in range.coveragePoints) {
            val s = toScreen(pt)
            screenPts.add(s)
            if (s.x in -boundPad..(w + boundPad) && s.y in -boundPad..(h + boundPad)) {
                anyVisible = true
            }
        }
        val refScreen = toScreen(range.referencePoint)
        if (!anyVisible && refScreen.x !in -boundPad..(w + boundPad) && refScreen.y !in -boundPad..(h + boundPad)) {
            continue
        }

        val rangeColor = when {
            range.isDisabledOrUnverified -> SmartCalibrationColors.DisabledGrey
            isActive -> if (useCtecsCyanActiveStyle) ctecsActiveCyan else SmartCalibrationColors.ActiveGreen
            isApproaching -> SmartCalibrationColors.UpcomingBlue
            useCtecsCyanActiveStyle -> otherVerifiedGreenTeal
            else -> SmartCalibrationColors.SavedCyan
        }

        // 1. Draw full ±2.5 km coverage corridor along the actual KMZ/KML alignment
        if (screenPts.size >= 2) {
            val covPath = Path().apply {
                moveTo(screenPts[0].x, screenPts[0].y)
                for (i in 1 until screenPts.size) {
                    lineTo(screenPts[i].x, screenPts[i].y)
                }
            }

            if (range.isDisabledOrUnverified) {
                drawPath(
                    path = covPath,
                    color = rangeColor.copy(alpha = 0.45f),
                    style = Stroke(
                        width = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                    )
                )
            } else {
                val glowAlpha = when {
                    isActive -> (0.30f * activeHighlightStrength + 0.18f * transitionPulseFraction).coerceIn(0.14f, 0.52f)
                    isInspected -> 0.28f
                    isApproaching -> 0.22f
                    else -> 0.14f
                }
                val glowWidth = when {
                    isActive -> (18.dp.toPx() + 4.dp.toPx() * transitionPulseFraction)
                    isInspected -> 15.dp.toPx()
                    isApproaching -> 13.dp.toPx()
                    else -> (11.5f + (idx % 2) * 1.5f).dp.toPx()
                }
                drawPath(
                    path = covPath,
                    color = (if (isActive && useCtecsCyanActiveStyle) ctecsActiveBlue else rangeColor).copy(alpha = glowAlpha),
                    style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val coreWidth = when {
                    isActive -> 6.4.dp.toPx()
                    isInspected -> 5.2.dp.toPx()
                    isApproaching -> 4.4.dp.toPx()
                    else -> 3.6.dp.toPx()
                }
                drawPath(
                    path = covPath,
                    color = rangeColor.copy(
                        alpha = when {
                            isActive -> (0.78f + 0.18f * activeHighlightStrength).coerceIn(0.70f, 0.96f)
                            isInspected || isApproaching -> 0.86f
                            else -> 0.62f
                        }
                    ),
                    style = Stroke(width = coreWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Subtle animated flowing light wave along active calibration corridor
                if (isActive && useCtecsCyanActiveStyle) {
                    val dashLenPx = 28.dp.toPx()
                    val gapLenPx = 36.dp.toPx()
                    val periodPx = dashLenPx + gapLenPx
                    val phaseOffset = -(flowingLightPhase.coerceIn(0f, 1f) * periodPx)
                    drawPath(
                        path = covPath,
                        color = Color(0xFFE0F7FA).copy(alpha = 0.68f * activeHighlightStrength.coerceAtLeast(0.45f)),
                        style = Stroke(
                            width = 2.4.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(
                                intervals = floatArrayOf(dashLenPx, gapLenPx),
                                phase = phaseOffset
                            )
                        )
                    )
                }
            }

            // 2. Animated moving progress highlight within active ±2.5 km coverage
            if (isActive && animatedCoverageProgress > 0.01f) {
                val spanM = (range.endDistanceAlongM - range.startDistanceAlongM).coerceAtLeast(1.0)
                val progressDistM = (range.startDistanceAlongM + spanM * animatedCoverageProgress)
                    .coerceIn(range.startDistanceAlongM, range.endDistanceAlongM)
                val progressGeo = HomeMiniMapCalibrationEngine.extractSubPolylineGeoPoints(
                    cached = range.cachedGeometry,
                    startDistM = range.startDistanceAlongM,
                    endDistM = progressDistM
                )
                if (progressGeo.size >= 2) {
                    val progressPath = Path()
                    progressGeo.forEachIndexed { ptIdx, pt ->
                        val off = toScreen(pt)
                        if (ptIdx == 0) progressPath.moveTo(off.x, off.y) else progressPath.lineTo(off.x, off.y)
                    }
                    drawPath(
                        path = progressPath,
                        color = Color.White.copy(alpha = 0.72f),
                        style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }

        // 3. Draw Start & End Chainage Boundary Markers (animated on active, distinct on all verified ranges)
        val startOff = toScreen(range.startBoundaryPoint)
        val endOff = toScreen(range.endBoundaryPoint)
        val boundaryRadius = when {
            isActive || isInspected -> 5.2.dp.toPx()
            isApproaching -> 4.4.dp.toPx()
            else -> 3.8.dp.toPx()
        }
        val boundaryList = listOf(
            startOff to cal.startChainage.format(),
            endOff to cal.endChainage.format()
        )
        for ((bOff, bLabel) in boundaryList) {
            if (bOff.x in -boundPad..(w + boundPad) && bOff.y in -boundPad..(h + boundPad)) {
                if (isActive) {
                    val bPulseR = boundaryRadius + (3.2f + 2.4f * transitionPulseFraction).dp.toPx()
                    drawCircle(
                        color = rangeColor.copy(alpha = (0.34f * (1f - transitionPulseFraction * 0.4f)).coerceIn(0.14f, 0.36f)),
                        radius = bPulseR,
                        center = bOff
                    )
                }
                drawCircle(
                    color = Color.White,
                    radius = boundaryRadius + 1.5.dp.toPx(),
                    center = bOff
                )
                drawCircle(
                    color = rangeColor,
                    radius = boundaryRadius,
                    center = bOff
                )
                if ((isExpandedMode && (isActive || isInspected || isApproaching)) || isInspected || isActive) {
                    drawCounterRotatedMapLabel(
                        text = bLabel,
                        anchor = bOff,
                        offsetY = -boundaryRadius - 10.dp.toPx(),
                        mapRotationDeg = mapRotationDeg,
                        bgPaint = labelBgPaint,
                        borderPaint = labelBorderPaint.apply { color = rangeColor.copy(alpha = 0.7f).toArgb() },
                        textPaint = boundaryTextPaint
                    )
                }
            }
        }

        // 4. Draw Prominent Reference Point Marker (pulsing halo for active & other verified ranges)
        if (refScreen.x in -boundPad..(w + boundPad) && refScreen.y in -boundPad..(h + boundPad)) {
            outMarkerHits.add(cal to refScreen)

            if (isActive) {
                val activeHaloR = 16.dp.toPx() + 8.dp.toPx() * transitionPulseFraction
                drawCircle(
                    color = rangeColor.copy(
                        alpha = (0.28f * activeHighlightStrength + 0.20f * transitionPulseFraction).coerceIn(0.12f, 0.48f)
                    ),
                    radius = activeHaloR,
                    center = refScreen
                )
            } else if (isInspected) {
                drawCircle(
                    color = SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.30f),
                    radius = 15.dp.toPx(),
                    center = refScreen
                )
            } else if (!range.isDisabledOrUnverified) {
                val pulseHaloR = (if (isApproaching) 12.5f else 10.5f + 2.8f * transitionPulseFraction).dp.toPx()
                drawCircle(
                    color = rangeColor.copy(alpha = if (isApproaching) 0.26f else 0.16f + 0.10f * transitionPulseFraction),
                    radius = pulseHaloR,
                    center = refScreen
                )
            }

            val outerPinR = when {
                isActive -> 9.4.dp.toPx()
                isInspected -> 8.5.dp.toPx()
                isApproaching -> 7.8.dp.toPx()
                range.isDisabledOrUnverified -> 5.8.dp.toPx()
                else -> 7.0.dp.toPx()
            }
            val midPinR = outerPinR - 1.9.dp.toPx()
            val corePinR = (midPinR * 0.48f).coerceAtLeast(2.4.dp.toPx())

            drawCircle(color = Color.White, radius = outerPinR, center = refScreen)
            drawCircle(color = rangeColor, radius = midPinR, center = refScreen)
            drawCircle(
                color = if (range.isDisabledOrUnverified) Color.White else if (isActive && useCtecsCyanActiveStyle) Color.White else SmartCalibrationColors.ReferenceOrange,
                radius = corePinR,
                center = refScreen
            )

            val labelText = if (isExpandedMode || isActive || isInspected) {
                "${cal.displayCode} · ${cal.manualReferenceChainage.format()}"
            } else {
                cal.displayCode
            }
            labelTextPaint.color = if (isActive) {
                if (useCtecsCyanActiveStyle) {
                    if (isDark) Color(0xFF67E8F9).toArgb() else Color(0xFF0369A1).toArgb()
                } else {
                    if (isDark) SmartCalibrationColors.ActiveGreen.toArgb() else Color(0xFF047857).toArgb()
                }
            } else if (isDark) {
                Color(0xFFF8FAFC).toArgb()
            } else {
                Color(0xFF0F172A).toArgb()
            }
            labelBorderPaint.color = rangeColor.copy(alpha = if (isActive || isInspected) 0.9f else 0.55f).toArgb()
            drawCounterRotatedMapLabel(
                text = labelText,
                anchor = refScreen,
                offsetY = -outerPinR - 11.dp.toPx(),
                mapRotationDeg = mapRotationDeg,
                bgPaint = labelBgPaint,
                borderPaint = labelBorderPaint,
                textPaint = labelTextPaint
            )
        }
    }
}

private fun DrawScope.drawCounterRotatedMapLabel(
    text: String,
    anchor: Offset,
    offsetY: Float,
    mapRotationDeg: Float,
    bgPaint: Paint,
    borderPaint: Paint,
    textPaint: Paint
) {
    val canvas = drawContext.canvas.nativeCanvas
    canvas.save()
    canvas.translate(anchor.x, anchor.y)
    // Counter-rotate around the marker anchor so text always remains upright
    canvas.rotate(-mapRotationDeg)
    val textW = textPaint.measureText(text)
    val fm = textPaint.fontMetrics
    val textH = fm.descent - fm.ascent
    val padH = 5.dp.toPx()
    val padV = 2.5.dp.toPx()
    val boxCenterY = offsetY
    val rect = RectF(
        -textW / 2f - padH,
        boxCenterY - textH / 2f - padV,
        textW / 2f + padH,
        boxCenterY + textH / 2f + padV
    )
    val corner = 4.dp.toPx()
    canvas.drawRoundRect(rect, corner, corner, bgPaint)
    canvas.drawRoundRect(rect, corner, corner, borderPaint)
    val baselineY = boxCenterY - (fm.ascent + fm.descent) / 2f
    canvas.drawText(text, 0f, baselineY, textPaint)
    canvas.restore()
}

/**
 * Resolves the crisp accent color for the Home Mini-Map animated calibration status bulb.
 */
fun resolveCalibrationBulbColor(
    bulbState: HomeMiniMapCalibrationBulbState,
    isDark: Boolean
): Color = when (bulbState) {
    HomeMiniMapCalibrationBulbState.GREEN -> Color(0xFF00E65E)
    HomeMiniMapCalibrationBulbState.AMBER -> Color(0xFFF59E0B)
    HomeMiniMapCalibrationBulbState.RED -> Color(0xFFEF4444)
    HomeMiniMapCalibrationBulbState.GREY -> if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
}

/**
 * Smart 3-level Calibration Control for the Home Page Mini-Map:
 * - Level 1 (COLLAPSED): Compact animated glowing calibration status bulb only (zero text/clutter).
 * - Level 2 (MINI): 1st tap on bulb opens compact mini card (Active ID, Corrected/Original chainage, Offset, Progress).
 * - Level 3 (DETAILED): 2nd tap on bulb (or tap on Level 2 card) expands compact detailed telemetry panel.
 *
 * Positioned clear of left/right map controls and center route overlay.
 */
@Composable
fun HomeMiniMapCalibrationBulbControl(
    snapshot: HomeMiniMapCalibrationSnapshot,
    level: CalibrationMiniMapLevel,
    onLevelChange: (CalibrationMiniMapLevel) -> Unit,
    onInspectCalibration: (KmzManualCalibration) -> Unit,
    isDark: Boolean,
    isAnimating: Boolean = true,
    modifier: Modifier = Modifier
) {
    val surfaceBg = if (isDark) Color(0xEB0D1320) else Color(0xF5FFFFFF)
    val borderBase = if (isDark) Color(0xFF1F2A3E) else Color(0xFFDCE5F0)
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val textSecondary = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569)

    val bulbColor by animateColorAsState(
        targetValue = resolveCalibrationBulbColor(snapshot.bulbState, isDark),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "home_minimap_bulb_color"
    )

    // Subtle breathing glow active only when visible and state is active/approaching/alert
    val shouldPulse = isAnimating && snapshot.bulbState != HomeMiniMapCalibrationBulbState.GREY
    val breathFraction: Float = if (shouldPulse) {
        val infiniteTransition = rememberInfiniteTransition(label = "cal_bulb_breath")
        val anim by infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = when (snapshot.bulbState) {
                        HomeMiniMapCalibrationBulbState.AMBER -> 950
                        HomeMiniMapCalibrationBulbState.RED -> 1100
                        else -> 1500
                    },
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cal_bulb_breath_fraction"
        )
        anim
    } else {
        0.55f
    }

    val animatedProgress by animateFloatAsState(
        targetValue = snapshot.coverageProgressFraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "home_minimap_bulb_progress"
    )

    Column(
        modifier = modifier.widthIn(max = 224.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        horizontalAlignment = Alignment.Start
    ) {
        // Level 1: Compact Animated Calibration Status Bulb (always visible anchor)
        Surface(
            shape = CircleShape,
            color = surfaceBg,
            border = BorderStroke(
                width = if (level != CalibrationMiniMapLevel.COLLAPSED) 1.4.dp else 1.dp,
                color = bulbColor.copy(alpha = if (level != CalibrationMiniMapLevel.COLLAPSED) 0.85f else 0.45f)
            ),
            shadowElevation = 0.dp,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .semantics {
                    contentDescription = "Calibration status: ${snapshot.bulbState.label}"
                }
                .clickable {
                    val next = when (level) {
                        CalibrationMiniMapLevel.COLLAPSED -> CalibrationMiniMapLevel.MINI
                        CalibrationMiniMapLevel.MINI -> CalibrationMiniMapLevel.DETAILED
                        CalibrationMiniMapLevel.DETAILED -> CalibrationMiniMapLevel.COLLAPSED
                    }
                    onLevelChange(next)
                }
                .testTag("home_minimap_calibration_bulb")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val haloRadius = (10.5.dp + (4.2.dp * breathFraction)).toPx()
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            bulbColor.copy(alpha = (0.42f * breathFraction).coerceIn(0.10f, 0.50f)),
                            bulbColor.copy(alpha = 0f)
                        ),
                        center = center,
                        radius = haloRadius
                    ),
                    radius = haloRadius,
                    center = center
                )
                drawCircle(
                    color = bulbColor.copy(alpha = 0.22f + 0.14f * breathFraction),
                    radius = 7.8.dp.toPx(),
                    center = center
                )
                drawCircle(
                    color = bulbColor,
                    radius = 5.4.dp.toPx(),
                    center = center
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.72f),
                    radius = 1.6.dp.toPx(),
                    center = Offset(center.x - 1.7.dp.toPx(), center.y - 1.7.dp.toPx())
                )
            }
        }

        // Level 2: Compact Mini Card (Active ID, Corrected, Original, Offset, Progress)
        AnimatedVisibility(
            visible = level == CalibrationMiniMapLevel.MINI,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.94f, animationSpec = tween(160)) + expandVertically(tween(170)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.95f, animationSpec = tween(120)) + shrinkVertically(tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = surfaceBg,
                border = BorderStroke(1.dp, bulbColor.copy(alpha = 0.50f)),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onLevelChange(CalibrationMiniMapLevel.DETAILED) }
                    .testTag("home_minimap_calibration_mini_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.5.dp)
                ) {
                    // Row 1: Active Calibration ID + Correction Offset
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(bulbColor)
                            )
                            val miniTitle = when {
                                snapshot.activeCalibrationCode != null -> snapshot.activeCalibrationCode
                                snapshot.approachingCalibration != null -> snapshot.approachingCalibration.displayCode
                                else -> snapshot.bulbState.label
                            }
                            Text(
                                text = miniTitle,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("home_minimap_mini_id_text")
                            )
                        }
                        val miniOffset = snapshot.correctionOffsetText
                            ?: snapshot.approachingCalibration?.formattedOffset
                            ?: "--"
                        Text(
                            text = miniOffset,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            color = bulbColor,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("home_minimap_mini_offset_text")
                        )
                    }

                    // Row 2: Corrected Chainage + Original KMZ/KML Chainage
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = snapshot.correctedChainageText,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (snapshot.isCorrectedOutputActive) bulbColor else textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("home_minimap_corrected_chainage_text")
                        )
                        Text(
                            text = "Orig ${snapshot.originalChainageText}",
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("home_minimap_original_chainage_text")
                        )
                    }

                    // Row 3: Small animated coverage progress indicator
                    LinearProgressIndicator(
                        progress = { if (snapshot.isCorrectedOutputActive) animatedProgress else 0f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .testTag("home_minimap_coverage_progress"),
                        color = bulbColor,
                        trackColor = borderBase
                    )
                }
            }
        }

        // Level 3: Compact Detailed Calibration Card (scrollable safely on compact map heights)
        AnimatedVisibility(
            visible = level == CalibrationMiniMapLevel.DETAILED,
            enter = fadeIn(tween(160)) + expandVertically(tween(190)),
            exit = fadeOut(tween(130)) + shrinkVertically(tween(150))
        ) {
            HomeMiniMapLiveTelemetryPanel(
                snapshot = snapshot,
                isDark = isDark,
                compact = true,
                onInspectCalibration = onInspectCalibration,
                modifier = Modifier
                    .heightIn(max = 178.dp)
                    .verticalScroll(rememberScrollState())
                    .pointerInput(Unit) {
                        // Absorb taps on panel background so they do not trigger the outside dismiss scrim
                        detectTapGestures { }
                    }
                    .testTag("home_minimap_calibration_detail_card")
            )
        }
    }
}

/**
 * Compact Live Chainage Correction Telemetry Panel shared by Level 3 of the Home Mini-Map
 * calibration bulb control and the Full-Screen Expanded Calibration Map Dialog.
 */
@Composable
fun HomeMiniMapLiveTelemetryPanel(
    snapshot: HomeMiniMapCalibrationSnapshot,
    isDark: Boolean,
    compact: Boolean = false,
    onInspectCalibration: ((KmzManualCalibration) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val surfaceBg = if (isDark) Color(0xF20D1320) else Color(0xF7FFFFFF)
    val borderCol = if (isDark) Color(0xFF1E293B) else Color(0xFFD6E0EC)
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val textSecondary = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569)

    val statusColor by animateColorAsState(
        targetValue = resolveCalibrationBulbColor(snapshot.bulbState, isDark),
        animationSpec = tween(220),
        label = "telemetry_panel_status_color"
    )
    val animatedProgress by animateFloatAsState(
        targetValue = snapshot.coverageProgressFraction.coerceIn(0f, 1f),
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "telemetry_panel_progress"
    )

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = surfaceBg,
        border = BorderStroke(1.dp, if (snapshot.isCorrectedOutputActive) statusColor.copy(alpha = 0.45f) else borderCol),
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = if (compact) 8.dp else 11.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 3.5.dp else 4.5.dp)
        ) {
            // Row 1: Original vs Corrected Chainage side-by-side
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Orig",
                        fontSize = 8.5.sp,
                        color = textSecondary,
                        maxLines = 1
                    )
                    Text(
                        text = snapshot.originalChainageText,
                        fontSize = if (compact) 11.sp else 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("telemetry_original_chainage")
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = if (snapshot.isCorrectedOutputActive) "Corrected" else "KMZ",
                        fontSize = 8.5.sp,
                        color = if (snapshot.isCorrectedOutputActive) statusColor else textSecondary,
                        maxLines = 1
                    )
                    Text(
                        text = snapshot.correctedChainageText,
                        fontSize = if (compact) 11.5.sp else 13.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (snapshot.isCorrectedOutputActive) statusColor else textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("telemetry_corrected_chainage")
                    )
                }
            }

            // Row 2: Active Calibration ID, Reference Chainage & Correction Offset
            if (snapshot.activeCalibration != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${snapshot.activeCalibrationCode} · ${snapshot.verifiedReferenceText}",
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("telemetry_active_ref")
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = snapshot.correctionOffsetText.orEmpty(),
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        color = statusColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("telemetry_offset")
                    )
                }

                // Row 3: Distance from Ref & Remaining Coverage + Moving Progress Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Ref ${HomeMiniMapCalibrationEngine.formatDistanceCompact(snapshot.distanceFromReferenceMetres)}",
                        fontSize = 9.sp,
                        color = textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("telemetry_dist_from_ref")
                    )
                    Text(
                        text = "Rem ${HomeMiniMapCalibrationEngine.formatDistanceCompact(snapshot.remainingCoverageMetres)}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("telemetry_remaining_coverage")
                    )
                }

                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .testTag("home_minimap_detail_coverage_progress"),
                    color = statusColor,
                    trackColor = borderCol
                )
            } else if (snapshot.approachingCalibration != null) {
                Text(
                    text = "${snapshot.approachingCalibration.displayCode} (${snapshot.approachingCalibration.formattedManualReference}) in ${HomeMiniMapCalibrationEngine.formatDistanceCompact(snapshot.distanceToApproachingBoundaryMetres)}",
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (snapshot.gpsQualityNote != null) {
                Text(
                    text = snapshot.gpsQualityNote,
                    fontSize = 9.sp,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Row 4: GPS Accuracy & Centerline Lateral Offset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val gpsText = if (snapshot.gpsAccuracyMetres > 0f) {
                    String.format(Locale.US, "GPS ±%.1f m", snapshot.gpsAccuracyMetres)
                } else {
                    "GPS --"
                }
                Text(
                    text = gpsText,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (snapshot.isGpsReliable) textSecondary else Color(0xFFF59E0B),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("telemetry_gps_accuracy")
                )
                Text(
                    text = "CL ${snapshot.lateralOffsetBadge}",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("telemetry_centerline_offset")
                )
            }

            // Row 5: Previous & Next Calibration References along route
            if (snapshot.previousCalibration != null || snapshot.nextCalibration != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    snapshot.previousCalibration?.let { prev ->
                        CalibrationReferenceQuickChip(
                            prefix = "Prev",
                            calibration = prev,
                            accentColor = SmartCalibrationColors.SavedCyan,
                            isDark = isDark,
                            onClick = { onInspectCalibration?.invoke(prev) },
                            testTag = "telemetry_prev_ref_chip"
                        )
                    }
                    snapshot.nextCalibration?.let { next ->
                        CalibrationReferenceQuickChip(
                            prefix = "Next",
                            calibration = next,
                            accentColor = SmartCalibrationColors.UpcomingBlue,
                            isDark = isDark,
                            onClick = { onInspectCalibration?.invoke(next) },
                            testTag = "telemetry_next_ref_chip"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalibrationReferenceQuickChip(
    prefix: String,
    calibration: KmzManualCalibration,
    accentColor: Color,
    isDark: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = accentColor.copy(alpha = if (isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.40f)),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = "$prefix: ${calibration.displayCode} ${calibration.formattedManualReference}",
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF0F172A),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Compact Marker Inspection Card displayed when tapping the active calibration marker
 * or any saved calibration reference marker on the Home Mini-Map or Expanded Map.
 */
@Composable
fun HomeMiniMapMarkerInspectionCard(
    calibration: KmzManualCalibration,
    isActive: Boolean,
    isApproaching: Boolean,
    distanceFromVehicleMetres: Double?,
    isDark: Boolean,
    onFocusRange: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val surfaceBg = if (isDark) Color(0xF50D1320) else Color(0xFAFFFFFF)
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val textSecondary = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569)
    val accent = when {
        !calibration.isEnabled || calibration.verificationStatus != CalibrationVerificationStatus.VERIFIED ->
            SmartCalibrationColors.DisabledGrey
        isActive -> SmartCalibrationColors.ActiveGreen
        isApproaching -> SmartCalibrationColors.UpcomingBlue
        else -> SmartCalibrationColors.SavedCyan
    }
    val statusBadge = when {
        !calibration.isEnabled -> "Disabled"
        isActive -> "Active"
        isApproaching -> "Approaching"
        else -> "Saved"
    }
    val totalKm = String.format(Locale.US, "%.1f km", calibration.totalCoverageMetres / 1000.0)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = surfaceBg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_minimap_inspected_marker_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Place,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "${calibration.displayCode} · Ref ${calibration.formattedManualReference} (${calibration.formattedOffset})",
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    color = textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = accent.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = statusBadge,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close marker details",
                    tint = textSecondary,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable(onClick = onDismiss)
                        .testTag("home_minimap_inspected_marker_close")
                )
            }

            Text(
                text = "Range: ${calibration.formattedBoundarySpan} ($totalKm) · Orig: ${calibration.formattedOriginalKmz}",
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                color = textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val distPart = if (distanceFromVehicleMetres != null) {
                    "Dist: ${HomeMiniMapCalibrationEngine.formatDistanceCompact(distanceFromVehicleMetres)} · "
                } else ""
                Text(
                    text = "${distPart}GPS ${calibration.formattedGpsAccuracy} · ${calibration.formattedLateralOffset}",
                    fontSize = 9.sp,
                    color = textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onFocusRange)
                        .testTag("home_minimap_focus_inspected_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusStrong,
                            contentDescription = "Focus coverage range",
                            tint = accent,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Focus",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}
