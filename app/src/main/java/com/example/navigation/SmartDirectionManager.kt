package com.example.navigation

import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.geo.SegmentProjection
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.AlignmentDirectionConvention
import com.example.model.ChainageMatchResult
import com.example.model.ChainageProgressionTrend
import com.example.model.DirectionAutoReactivationReason
import com.example.model.DirectionControlMode
import com.example.model.DirectionDetectionState
import com.example.model.GeoPoint
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.SmartDirectionPreferences
import com.example.model.SmartDirectionState
import com.example.model.TravelChainageDirection
import com.example.parser.KmzParser
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Single Centralized Global LHS/RHS Direction Control Engine for CTECS.
 *
 * Strict Priority & Geometric Accuracy:
 * 1. Manual Override Priority: User manually selects LHS (or RHS, BHS, MEDIAN, NONE) ->
 *    stays strictly locked indefinitely ("MANUAL_LHS" / "MANUAL_RHS") until user selects AUTO.
 * 2. Automatic KMZ/KML Detection (AUTO mode):
 *    - Uses actual KMZ/KML centreline geometry, local curve/bend tangent, carriageway & lane metadata,
 *      AND actual GPS travel direction (displacement vector + GPS bearing across all speeds from
 *      ~1 km/h walking to highway speeds).
 *    - Determines Left (LHS) and Right (RHS) strictly relative to the active direction of travel
 *      along the route geometry — NEVER screen orientation or north-up direction.
 *    - When travel direction reverses, LHS and RHS flip cleanly relative to the new travel direction.
 *    - Scores parallel carriageways & closely spaced parallel roads using perpendicular distance +
 *      heading alignment + continuity hysteresis so nearby roads and GPS jitter never cause false flips.
 *    - Classifies inner/outer/service lanes wherever source KMZ/KML data provides sufficient info.
 *    - Never guesses when alignment is missing, GPS is weak/lost, or lateral position is ambiguous.
 */
class SmartDirectionManager {

    private data class CandidateAlignmentMatch(
        val alignment: RouteAlignment,
        val cached: ChainageMatcher.CachedAlignmentGeometry,
        val projection: SegmentProjection,
        val segmentIndex: Int,
        val polylineTangentBearingDeg: Double,
        val forwardTangentBearingDeg: Double,
        val headingPenaltyMetres: Double,
        val continuityPenaltyMetres: Double,
        val totalScoreMetres: Double
    )

    private data class TravelDirectionResolution(
        val travelSignAlongAlignment: Int, // +1 = forward along alignment increasing dir, -1 = reverse, 0 = unknown/stationary
        val travelBearingDeg: Double?,
        val justReversed: Boolean
    )

    private data class KmzOffsetSample(
        val side: String?, // "LHS", "RHS", or null when within deadband / ambiguous / off-corridor
        val signedOffsetMetres: Double,
        val distanceToAlignmentMetres: Double,
        val alignmentId: String?,
        val isOffCorridor: Boolean = false,
        val laneLabel: String? = null,
        val carriagewayLabel: String? = null,
        val travelDirectionRelativeToRoute: String? = null, // "FORWARD", "REVERSE", or null
        val travelJustReversed: Boolean = false,
        val isAmbiguousParallel: Boolean = false
    )

    // Active route & alignment context
    private var activeRouteId: String? = null
    private var activeSelectedAlignmentId: String? = null
    private var activeAlignmentId: String? = null
    private var activeConvention: AlignmentDirectionConvention = AlignmentDirectionConvention.INCREASING_IS_LHS

    // AUTO KMZ/KML detection state (single centralized state)
    private var confirmedAutoSide: String? = null
    private var confirmedAlignmentId: String? = null
    private var confirmedLaneLabel: String? = null
    private var confirmedCarriagewayLabel: String? = null
    private var confirmedTravelDirLabel: String? = null
    private var lastConfirmedTimestampMs: Long = 0L
    private var lastReliableFixTimestampMs: Long = 0L
    private var lastDirectionChangeTimestampMs: Long = 0L
    private var pendingOppositeSide: String? = null
    private var pendingOppositeCount: Int = 0
    private var lastOffsetEvaluatedFixTimeMs: Long = Long.MIN_VALUE

    // Travel-direction tracking (works from ~1 km/h slow walking to highway speeds)
    private var lastTravelAnchorPoint: GeoPoint? = null
    private var lastTravelAnchorTimeMs: Long = Long.MIN_VALUE
    private var confirmedTravelSign: Int = 0 // +1 forward along alignment, -1 reverse, 0 unknown
    private var pendingTravelSign: Int = 0
    private var pendingTravelSignCount: Int = 0
    private var lastTravelBearingDeg: Double? = null

    // Speed >= 10 km/h consecutive GPS-matched chainage progression direction tracking:
    // Increasing chainage = LHS ↑, Decreasing chainage = RHS ↓.
    private var lastTrendChainageMetres: Double? = null
    private var lastTrendFixTimeMs: Long = Long.MIN_VALUE
    private var confirmedSpeedDirectionSide: String? = null // "LHS" or "RHS"
    private var confirmedSpeedTrend: ChainageProgressionTrend = ChainageProgressionTrend.UNKNOWN
    private var pendingSpeedTrend: ChainageProgressionTrend = ChainageProgressionTrend.UNKNOWN
    private var pendingSpeedTrendCount: Int = 0
    private var lastSpeedConfirmedTimestampMs: Long = 0L

    // Manual override tracking
    private var activeManualKey: String? = null
    private var manualActivityAnchorMs: Long = Long.MIN_VALUE
    private var manualExpiredToAuto: Boolean = false
    private var isVideoRecordingActive: Boolean = false

    // Reliable consecutive >= 5 km/h speed trigger tracking (preserved for API compatibility)
    private var consecutiveHighSpeedSamples: Int = 0
    private var lastHighSpeedFixTimeMs: Long = Long.MIN_VALUE
    private var lastHighSpeedEvalMs: Long = 0L

    @Volatile
    private var latestState: SmartDirectionState = SmartDirectionState.alignmentUnavailable()

    fun currentState(): SmartDirectionState = latestState

    /**
     * Resets all automatic offset & travel direction detection state (e.g. route unload or explicit reset).
     */
    @Synchronized
    fun reset() {
        clearAutoTrackingState()
        consecutiveHighSpeedSamples = 0
        lastHighSpeedFixTimeMs = Long.MIN_VALUE
        lastHighSpeedEvalMs = 0L
        latestState = SmartDirectionState.alignmentUnavailable(activeRouteId, activeAlignmentId)
    }

    private fun clearAutoTrackingState() {
        confirmedAutoSide = null
        confirmedAlignmentId = null
        confirmedLaneLabel = null
        confirmedCarriagewayLabel = null
        confirmedTravelDirLabel = null
        lastConfirmedTimestampMs = 0L
        lastReliableFixTimestampMs = 0L
        lastDirectionChangeTimestampMs = 0L
        pendingOppositeSide = null
        pendingOppositeCount = 0
        lastOffsetEvaluatedFixTimeMs = Long.MIN_VALUE
        lastTravelAnchorPoint = null
        lastTravelAnchorTimeMs = Long.MIN_VALUE
        confirmedTravelSign = 0
        pendingTravelSign = 0
        pendingTravelSignCount = 0
        lastTravelBearingDeg = null
        lastTrendChainageMetres = null
        lastTrendFixTimeMs = Long.MIN_VALUE
        confirmedSpeedDirectionSide = null
        confirmedSpeedTrend = ChainageProgressionTrend.UNKNOWN
        pendingSpeedTrend = ChainageProgressionTrend.UNKNOWN
        pendingSpeedTrendCount = 0
        lastSpeedConfirmedTimestampMs = 0L
    }

    /**
     * Clears stale route-bound AUTO direction immediately whenever route or explicit alignment changes.
     * Does NOT erase an active valid manual selection.
     */
    @Synchronized
    fun onAlignmentChanged(routeId: String?, alignmentId: String?) {
        val routeChanged = routeId != activeRouteId
        val alignChanged = alignmentId != activeAlignmentId
        activeRouteId = routeId
        activeAlignmentId = alignmentId
        if (routeChanged || alignChanged) {
            clearAutoTrackingState()
            if (!latestState.isManualOverride) {
                latestState = SmartDirectionState.alignmentUnavailable(routeId, alignmentId)
            }
        }
    }

    /**
     * Records a new user manual direction selection (LHS, RHS, BOTH/BHS, MEDIAN, NONE).
     */
    @Synchronized
    fun onManualDirectionSelected(side: String, nowMs: Long = System.currentTimeMillis()) {
        val normalized = normalizeManualSide(side) ?: return
        manualActivityAnchorMs = nowMs
        manualExpiredToAuto = false
        activeManualKey = "$normalized@$nowMs"
        consecutiveHighSpeedSamples = 0
        lastHighSpeedFixTimeMs = Long.MIN_VALUE
        lastHighSpeedEvalMs = 0L
    }

    /**
     * Explicitly returns control to AUTO mode and clears manual override tracking.
     */
    @Synchronized
    fun onAutoModeSelected() {
        activeManualKey = null
        manualActivityAnchorMs = Long.MIN_VALUE
        manualExpiredToAuto = false
        consecutiveHighSpeedSamples = 0
        lastHighSpeedFixTimeMs = Long.MIN_VALUE
        lastHighSpeedEvalMs = 0L
    }

    /**
     * Preserved hook for camera capture notifications.
     */
    @Synchronized
    fun onPhotoCaptured(nowMs: Long = System.currentTimeMillis()) {
        if (!manualExpiredToAuto && (activeManualKey != null || latestState.isManualOverride)) {
            manualActivityAnchorMs = if (manualActivityAnchorMs == Long.MIN_VALUE) {
                nowMs
            } else {
                max(manualActivityAnchorMs, nowMs)
            }
        }
    }

    /**
     * Preserved hook for video recording state notifications.
     */
    @Synchronized
    fun onVideoRecordingStateChanged(isRecording: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val wasRecording = isVideoRecordingActive
        isVideoRecordingActive = isRecording
        if (wasRecording && !isRecording && !manualExpiredToAuto && (activeManualKey != null || latestState.isManualOverride)) {
            manualActivityAnchorMs = if (manualActivityAnchorMs == Long.MIN_VALUE) {
                nowMs
            } else {
                max(manualActivityAnchorMs, nowMs)
            }
        }
    }

    /**
     * Manual direction lock NEVER expires automatically due to inactivity or GPS movement.
     */
    @Synchronized
    fun remainingManualInactivityMs(
        preferences: SmartDirectionPreferences,
        nowMs: Long = System.currentTimeMillis()
    ): Long? = null

    /**
     * Centralized evaluation entry point shared across Camera, Home, Survey, Routes,
     * Weather, Calibration, DPR/Notes, Overlays, Foreground Services, and Widgets.
     */
    @Synchronized
    fun evaluate(
        locationState: LocationState?,
        matchResult: ChainageMatchResult?,
        routeData: RouteData?,
        preferences: SmartDirectionPreferences = SmartDirectionPreferences(),
        nowMs: Long = System.currentTimeMillis()
    ): SmartDirectionState {
        val activeAlignment = resolveMatchedOrActiveAlignment(routeData, matchResult)
        val routeId = routeData?.id
        val selectedAlignId = routeData?.selectedAlignmentId
        val alignmentId = activeAlignment?.id
        val effectiveConvention = resolveEffectiveConvention(
            routeData = routeData,
            activeAlignment = activeAlignment,
            requested = preferences.alignmentConvention
        )
        activeConvention = effectiveConvention

        // Clear stale route-bound AUTO direction immediately when switching/unloading routes
        // or when the user explicitly switches selectedAlignmentId.
        // For multi-alignment routes with selectedAlignmentId == null, keep continuity state
        // across carriageway/lane switches so hysteresis works cleanly.
        val routeChanged = routeId != activeRouteId
        val explicitSelectionChanged = selectedAlignId != activeSelectedAlignmentId
        val singleAlignSwitched = (routeData?.alignments?.size ?: 0) <= 1 && alignmentId != activeAlignmentId
        if (routeChanged || explicitSelectionChanged || singleAlignSwitched) {
            activeSelectedAlignmentId = selectedAlignId
            onAlignmentChanged(routeId, alignmentId)
        } else {
            activeRouteId = routeId
            activeSelectedAlignmentId = selectedAlignId
            activeAlignmentId = alignmentId
        }

        // Track manual preference transitions cleanly
        val requestedManualSide = if (preferences.controlMode == DirectionControlMode.MANUAL_OVERRIDE) {
            preferences.normalizedManualSide
        } else {
            null
        }

        if (requestedManualSide == null) {
            activeManualKey = null
            manualActivityAnchorMs = Long.MIN_VALUE
            manualExpiredToAuto = false
        } else {
            val prefKey = buildManualPreferenceKey(requestedManualSide, preferences.manualSelectedAtMs)
            if (activeManualKey == null) {
                activeManualKey = prefKey
                manualActivityAnchorMs = if (preferences.manualSelectedAtMs > 0L) preferences.manualSelectedAtMs else nowMs
                manualExpiredToAuto = false
                consecutiveHighSpeedSamples = 0
                lastHighSpeedFixTimeMs = Long.MIN_VALUE
                lastHighSpeedEvalMs = 0L
            } else if (!activeManualKey!!.startsWith("$requestedManualSide@") ||
                (preferences.manualSelectedAtMs > 0L && activeManualKey != prefKey)
            ) {
                activeManualKey = prefKey
                manualActivityAnchorMs = if (preferences.manualSelectedAtMs > 0L) preferences.manualSelectedAtMs else nowMs
                manualExpiredToAuto = false
                consecutiveHighSpeedSamples = 0
                lastHighSpeedFixTimeMs = Long.MIN_VALUE
                lastHighSpeedEvalMs = 0L
            }
        }

        // Priority 1 (Strict Lock): Manual selection ALWAYS takes priority until user selects AUTO
        if (requestedManualSide != null) {
            manualExpiredToAuto = false
            val manualState = buildManualState(
                manualSide = requestedManualSide,
                routeId = routeId,
                alignmentId = alignmentId,
                convention = effectiveConvention,
                nowMs = nowMs
            )
            latestState = manualState
            return manualState
        }

        // Priority 2 (Explicit AUTO Mode): KMZ/KML geometry + travel direction LHS/RHS detection
        val autoState = evaluateKmzAutoDirection(
            locationState = locationState,
            matchResult = matchResult,
            routeData = routeData,
            activeAlignment = activeAlignment,
            convention = effectiveConvention,
            nowMs = nowMs,
            autoReactivatedReason = null
        )
        latestState = autoState
        return autoState
    }

    private fun buildManualPreferenceKey(normalizedSide: String, selectedAtMs: Long): String {
        return "$normalizedSide@$selectedAtMs"
    }

    /**
     * KMZ/KML geometry + travel-direction-aware AUTO LHS/RHS detection.
     */
    private fun evaluateKmzAutoDirection(
        locationState: LocationState?,
        matchResult: ChainageMatchResult?,
        routeData: RouteData?,
        activeAlignment: RouteAlignment?,
        convention: AlignmentDirectionConvention,
        nowMs: Long,
        autoReactivatedReason: DirectionAutoReactivationReason?
    ): SmartDirectionState {
        val routeId = routeData?.id
        val alignmentId = activeAlignment?.id

        // 1. Require loaded KMZ/KML alignment geometry with at least 2 points
        val validAlignments = routeData?.alignments?.filter { it.points.size >= 2 }.orEmpty()
        if (routeData == null || validAlignments.isEmpty()) {
            clearAutoTrackingState()
            return SmartDirectionState.alignmentUnavailable(routeId, alignmentId).copy(
                effectiveConvention = convention,
                autoReactivatedReason = autoReactivatedReason
            )
        }

        // 2. Validate GPS availability & accuracy
        val gpsPoint = locationState?.point
        val gpsReliable = locationState != null && gpsPoint != null && isReliableGpsForOffset(locationState, nowMs)
        if (!gpsReliable || gpsPoint == null) {
            pendingOppositeSide = null
            pendingOppositeCount = 0
            pendingTravelSign = 0
            pendingTravelSignCount = 0

            val retained = confirmedAutoSide
            val elapsedSinceReliableMs = if (lastReliableFixTimestampMs > 0L && nowMs >= lastReliableFixTimestampMs) {
                nowMs - lastReliableFixTimestampMs
            } else {
                Long.MAX_VALUE
            }
            if (retained != null && elapsedSinceReliableMs <= MAX_RETAIN_SIDE_ON_WEAK_GPS_MS) {
                return buildConfirmedAutoState(
                    side = retained,
                    routeId = routeId,
                    alignmentId = confirmedAlignmentId ?: alignmentId,
                    convention = convention,
                    nowMs = nowMs,
                    signedOffsetMetres = latestState.signedLateralOffsetMetres,
                    confidence = 0.55f,
                    detailReason = formatAutoDetailReason(
                        base = "Retaining $retained (GPS accuracy weak)",
                        reactivation = autoReactivatedReason
                    ),
                    changedFrom = null,
                    autoReactivatedReason = autoReactivatedReason,
                    laneLabel = confirmedLaneLabel,
                    carriagewayLabel = confirmedCarriagewayLabel,
                    travelDirectionRelativeToRoute = confirmedTravelDirLabel
                )
            }
            // Prolonged GPS loss or cold start with weak GPS -> report GPS_SIGNAL_WEAK rather than guessing
            if (retained != null && elapsedSinceReliableMs > MAX_RETAIN_SIDE_ON_WEAK_GPS_MS) {
                confirmedAutoSide = null
                confirmedTravelSign = 0
                confirmedTravelDirLabel = null
            }
            if (confirmedSpeedDirectionSide != null && elapsedSinceReliableMs <= MAX_RETAIN_SIDE_ON_WEAK_GPS_MS) {
                return buildSpeedChainageDirectionState(
                    side = confirmedSpeedDirectionSide!!,
                    trend = confirmedSpeedTrend,
                    routeId = routeId,
                    alignmentId = alignmentId,
                    convention = convention,
                    nowMs = nowMs,
                    signedOffsetMetres = matchResult?.signedLateralOffsetMetres ?: latestState.signedLateralOffsetMetres,
                    confidence = 0.55f,
                    detailReason = formatAutoDetailReason(
                        base = "Retaining ${confirmedSpeedDirectionSide} (GPS signal weak)",
                        reactivation = autoReactivatedReason
                    ),
                    changedFrom = null,
                    autoReactivatedReason = autoReactivatedReason,
                    carriagewayLabel = confirmedCarriagewayLabel
                )
            }
            if (confirmedSpeedDirectionSide != null && elapsedSinceReliableMs > MAX_RETAIN_SIDE_ON_WEAK_GPS_MS) {
                confirmedSpeedDirectionSide = null
                confirmedSpeedTrend = ChainageProgressionTrend.UNKNOWN
                pendingSpeedTrend = ChainageProgressionTrend.UNKNOWN
                pendingSpeedTrendCount = 0
                lastTrendChainageMetres = null
            }
            return SmartDirectionState(
                detectionState = DirectionDetectionState.GPS_SIGNAL_WEAK,
                confirmedSide = null,
                chainageTrend = ChainageProgressionTrend.UNKNOWN,
                isIncreasingChainage = null,
                directionArrow = "",
                isManualOverride = false,
                confidenceScore = 0f,
                routeId = routeId,
                alignmentId = alignmentId,
                effectiveConvention = convention,
                statusLabel = DirectionDetectionState.GPS_SIGNAL_WEAK.displayLabel,
                detailReason = formatAutoDetailReason(
                    base = "Waiting for reliable GPS fix for KMZ/KML LHS/RHS detection",
                    reactivation = autoReactivatedReason
                ),
                autoReactivatedReason = autoReactivatedReason
            )
        }

        val fixTime = locationState.lastFixTime
        val isNewFix = fixTime <= 0L || fixTime != lastOffsetEvaluatedFixTimeMs
        lastOffsetEvaluatedFixTimeMs = fixTime
        lastReliableFixTimestampMs = nowMs

        // 2b. Speed >= 10 km/h consecutive GPS-matched chainage progression rule:
        // Increasing chainage = LHS ↑, Decreasing chainage = RHS ↓.
        // Below 10 km/h or stationary: retain last confirmed speed-based direction without flipping.
        val speedBasedState = evaluateSpeedChainageDirection(
            locationState = locationState,
            matchResult = matchResult,
            routeId = routeId,
            alignmentId = alignmentId,
            convention = convention,
            isNewFix = isNewFix,
            nowMs = nowMs,
            autoReactivatedReason = autoReactivatedReason
        )
        if (speedBasedState != null) {
            return speedBasedState
        }

        // 3. Compute travel-direction-aware KMZ/KML offset, carriageway & lane sample
        val offsetSample = computeKmzOffsetSample(
            gpsPoint = gpsPoint,
            locationState = locationState,
            routeData = routeData,
            activeAlignment = activeAlignment,
            matchResult = matchResult,
            isNewFix = isNewFix,
            nowMs = nowMs
        )

        if (offsetSample == null || offsetSample.isOffCorridor) {
            pendingOppositeSide = null
            pendingOppositeCount = 0
            val retained = confirmedAutoSide
            val elapsedSinceConfirmedMs = if (lastConfirmedTimestampMs > 0L && nowMs >= lastConfirmedTimestampMs) {
                nowMs - lastConfirmedTimestampMs
            } else {
                Long.MAX_VALUE
            }
            if (retained != null && elapsedSinceConfirmedMs <= MAX_RETAIN_SIDE_ON_WEAK_GPS_MS) {
                return buildConfirmedAutoState(
                    side = retained,
                    routeId = routeId,
                    alignmentId = confirmedAlignmentId ?: alignmentId,
                    convention = convention,
                    nowMs = nowMs,
                    signedOffsetMetres = offsetSample?.signedOffsetMetres,
                    confidence = 0.50f,
                    detailReason = formatAutoDetailReason(
                        base = "Retaining $retained (outside route corridor)",
                        reactivation = autoReactivatedReason
                    ),
                    changedFrom = null,
                    autoReactivatedReason = autoReactivatedReason,
                    laneLabel = confirmedLaneLabel,
                    carriagewayLabel = confirmedCarriagewayLabel,
                    travelDirectionRelativeToRoute = confirmedTravelDirLabel
                )
            }
            return SmartDirectionState(
                detectionState = DirectionDetectionState.DIRECTION_UNCERTAIN,
                confirmedSide = null,
                chainageTrend = ChainageProgressionTrend.UNKNOWN,
                isIncreasingChainage = null,
                directionArrow = "",
                isManualOverride = false,
                confidenceScore = 0f,
                routeId = routeId,
                alignmentId = alignmentId,
                effectiveConvention = convention,
                statusLabel = DirectionDetectionState.DIRECTION_UNCERTAIN.displayLabel,
                detailReason = formatAutoDetailReason(
                    base = "Outside KMZ/KML route corridor — direction unavailable",
                    reactivation = autoReactivatedReason
                ),
                autoReactivatedReason = autoReactivatedReason,
                signedLateralOffsetMetres = offsetSample?.signedOffsetMetres
            )
        }

        val gpsAccuracy = locationState.accuracy.coerceAtLeast(1f)
        val absOffset = abs(offsetSample.signedOffsetMetres)
        val initialDeadband = CENTERLINE_DEADBAND_M
        val switchHysteresis = max(SWITCH_HYSTERESIS_OFFSET_M, gpsAccuracy * ACCURACY_HYSTERESIS_FACTOR)

        // 4. Handle centerline deadband or ambiguous equidistant parallel roads without guessing
        val detectedSide = offsetSample.side
        if (detectedSide == null || absOffset < initialDeadband || offsetSample.isAmbiguousParallel) {
            pendingOppositeSide = null
            pendingOppositeCount = 0
            val retained = confirmedAutoSide
            if (retained != null && !offsetSample.isAmbiguousParallel) {
                return buildConfirmedAutoState(
                    side = retained,
                    routeId = routeId,
                    alignmentId = offsetSample.alignmentId ?: confirmedAlignmentId ?: alignmentId,
                    convention = convention,
                    nowMs = nowMs,
                    signedOffsetMetres = offsetSample.signedOffsetMetres,
                    confidence = 0.72f,
                    detailReason = formatAutoDetailReason(
                        base = String.format(
                            Locale.US,
                            "AUTO %s (near centerline %.1fm)",
                            retained,
                            offsetSample.signedOffsetMetres
                        ),
                        reactivation = autoReactivatedReason
                    ),
                    changedFrom = null,
                    autoReactivatedReason = autoReactivatedReason,
                    laneLabel = offsetSample.laneLabel ?: confirmedLaneLabel,
                    carriagewayLabel = offsetSample.carriagewayLabel ?: confirmedCarriagewayLabel,
                    travelDirectionRelativeToRoute = offsetSample.travelDirectionRelativeToRoute ?: confirmedTravelDirLabel
                )
            }
            val reasonText = if (offsetSample.isAmbiguousParallel) {
                "Between parallel carriageways — waiting for movement direction"
            } else {
                String.format(
                    Locale.US,
                    "On KMZ/KML centerline (%.1fm) — waiting for clear lateral offset",
                    offsetSample.signedOffsetMetres
                )
            }
            return SmartDirectionState(
                detectionState = DirectionDetectionState.DIRECTION_UNCERTAIN,
                confirmedSide = null,
                chainageTrend = ChainageProgressionTrend.UNKNOWN,
                isIncreasingChainage = null,
                directionArrow = "",
                isManualOverride = false,
                confidenceScore = 0.2f,
                routeId = routeId,
                alignmentId = offsetSample.alignmentId ?: alignmentId,
                effectiveConvention = convention,
                statusLabel = DirectionDetectionState.DIRECTION_UNCERTAIN.displayLabel,
                detailReason = formatAutoDetailReason(reasonText, autoReactivatedReason),
                autoReactivatedReason = autoReactivatedReason,
                signedLateralOffsetMetres = offsetSample.signedOffsetMetres,
                laneLabel = offsetSample.laneLabel,
                carriagewayLabel = offsetSample.carriagewayLabel,
                travelDirectionRelativeToRoute = offsetSample.travelDirectionRelativeToRoute
            )
        }

        // 5. Initial confirmation vs hysteresis-filtered opposite-side transition
        val currentConfirmed = confirmedAutoSide
        var changedFrom: String? = null

        if (currentConfirmed == null) {
            confirmedAutoSide = detectedSide
            confirmedAlignmentId = offsetSample.alignmentId
            confirmedLaneLabel = offsetSample.laneLabel
            confirmedCarriagewayLabel = offsetSample.carriagewayLabel
            confirmedTravelDirLabel = offsetSample.travelDirectionRelativeToRoute
            lastConfirmedTimestampMs = nowMs
            pendingOppositeSide = null
            pendingOppositeCount = 0
        } else if (detectedSide == currentConfirmed) {
            confirmedAlignmentId = offsetSample.alignmentId ?: confirmedAlignmentId
            confirmedLaneLabel = offsetSample.laneLabel
            confirmedCarriagewayLabel = offsetSample.carriagewayLabel
            confirmedTravelDirLabel = offsetSample.travelDirectionRelativeToRoute ?: confirmedTravelDirLabel
            lastConfirmedTimestampMs = nowMs
            pendingOppositeSide = null
            pendingOppositeCount = 0
        } else {
            // Opposite side detected:
            // If travel direction just completed its own 2-sample reversal confirmation, commit immediately
            // when lateral offset clears switch hysteresis. Otherwise require SWITCH_CONFIRM_SAMPLES consecutive
            // reliable fixes clearing adaptive hysteresis so GPS jitter never causes false switches.
            if (absOffset >= switchHysteresis) {
                if (offsetSample.travelJustReversed) {
                    changedFrom = currentConfirmed
                    confirmedAutoSide = detectedSide
                    confirmedAlignmentId = offsetSample.alignmentId
                    confirmedLaneLabel = offsetSample.laneLabel
                    confirmedCarriagewayLabel = offsetSample.carriagewayLabel
                    confirmedTravelDirLabel = offsetSample.travelDirectionRelativeToRoute
                    lastConfirmedTimestampMs = nowMs
                    lastDirectionChangeTimestampMs = nowMs
                    pendingOppositeSide = null
                    pendingOppositeCount = 0
                } else {
                    if (pendingOppositeSide == detectedSide) {
                        if (isNewFix) {
                            pendingOppositeCount += 1
                        }
                    } else {
                        pendingOppositeSide = detectedSide
                        pendingOppositeCount = 1
                    }

                    if (pendingOppositeCount >= SWITCH_CONFIRM_SAMPLES) {
                        changedFrom = currentConfirmed
                        confirmedAutoSide = detectedSide
                        confirmedAlignmentId = offsetSample.alignmentId
                        confirmedLaneLabel = offsetSample.laneLabel
                        confirmedCarriagewayLabel = offsetSample.carriagewayLabel
                        confirmedTravelDirLabel = offsetSample.travelDirectionRelativeToRoute
                        lastConfirmedTimestampMs = nowMs
                        lastDirectionChangeTimestampMs = nowMs
                        pendingOppositeSide = null
                        pendingOppositeCount = 0
                    }
                }
            } else {
                // Opposite offset still within hysteresis margin — hold current confirmed side steadily
                pendingOppositeSide = null
                pendingOppositeCount = 0
            }
        }

        val finalSide = confirmedAutoSide ?: detectedSide
        val confidence = ((absOffset / (absOffset + gpsAccuracy * 0.5)).toFloat()).coerceIn(0.60f, 0.99f)
        val laneSuffix = confirmedLaneLabel?.let { " · $it" }.orEmpty()
        val detailBase = if (pendingOppositeSide != null && pendingOppositeSide != finalSide) {
            String.format(
                Locale.US,
                "AUTO %s%s (KMZ offset %+.1fm, verifying %s)",
                finalSide,
                laneSuffix,
                offsetSample.signedOffsetMetres,
                pendingOppositeSide
            )
        } else {
            String.format(
                Locale.US,
                "AUTO %s%s from KMZ/KML (%+.1fm)",
                finalSide,
                laneSuffix,
                offsetSample.signedOffsetMetres
            )
        }

        return buildConfirmedAutoState(
            side = finalSide,
            routeId = routeId,
            alignmentId = confirmedAlignmentId ?: offsetSample.alignmentId ?: alignmentId,
            convention = convention,
            nowMs = nowMs,
            signedOffsetMetres = offsetSample.signedOffsetMetres,
            confidence = confidence,
            detailReason = formatAutoDetailReason(detailBase, autoReactivatedReason),
            changedFrom = changedFrom,
            autoReactivatedReason = autoReactivatedReason,
            pendingSide = pendingOppositeSide,
            laneLabel = confirmedLaneLabel,
            carriagewayLabel = confirmedCarriagewayLabel,
            travelDirectionRelativeToRoute = confirmedTravelDirLabel
        )
    }

    /**
     * Resolves active ground travel bearing using consecutive GPS displacement (works at 1 km/h slow walking
     * even when GPS sensor bearing is missing) and GPS bearing (with displacement overriding faulty compasses).
     */
    private fun resolveEffectiveTravelBearing(
        gpsPoint: GeoPoint,
        locationState: LocationState,
        isNewFix: Boolean,
        nowMs: Long
    ): Double? {
        val prevAnchor = lastTravelAnchorPoint
        var displacementBearing: Double? = null
        var displacementDistM = 0.0

        if (prevAnchor != null) {
            displacementDistM = GeoUtils.distanceMetres(prevAnchor, gpsPoint)
            val anchorAgeMs = if (lastTravelAnchorTimeMs != Long.MIN_VALUE && nowMs >= lastTravelAnchorTimeMs) {
                nowMs - lastTravelAnchorTimeMs
            } else {
                0L
            }
            if (displacementDistM > MAX_TELEPORT_DISPLACEMENT_M || anchorAgeMs > MAX_TRAVEL_ANCHOR_AGE_MS) {
                // Large jump or stale anchor -> reset anchor cleanly
                lastTravelAnchorPoint = gpsPoint
                lastTravelAnchorTimeMs = nowMs
                displacementDistM = 0.0
            } else if (displacementDistM >= MIN_DISPLACEMENT_FOR_HEADING_M) {
                displacementBearing = GeoUtils.bearingDegrees(prevAnchor, gpsPoint)
                if (isNewFix) {
                    // Advance anchor smoothly once we have a crisp movement vector
                    lastTravelAnchorPoint = gpsPoint
                    lastTravelAnchorTimeMs = nowMs
                }
            }
        } else {
            lastTravelAnchorPoint = gpsPoint
            lastTravelAnchorTimeMs = nowMs
        }

        val speedMps = locationState.speed?.takeIf { it.isFinite() && it >= 0f && it <= MAX_SANE_SPEED_MPS }
        val sensorBearing = locationState.bearing?.takeIf { it.isFinite() }?.let { normalizeBearing(it.toDouble()) }

        // If genuine ground displacement >= 3.5m was observed, trust true ground movement over a potentially
        // noisy/inverted sensor bearing (e.g., phone held backward or faulty magnetometer).
        if (displacementBearing != null && displacementDistM >= STRONG_DISPLACEMENT_OVERRIDE_M) {
            lastTravelBearingDeg = displacementBearing
            return displacementBearing
        }

        // If moving (including slow walking >= 0.22 m/s ~ 0.8 km/h) with valid GPS bearing:
        if (sensorBearing != null && (speedMps == null || speedMps >= MIN_MOVING_SPEED_FOR_BEARING_MPS)) {
            if (displacementBearing != null) {
                // Both displacement and sensor bearing exist: prefer displacement when they strongly disagree
                val diff = shortestAngleDiffDeg(displacementBearing, sensorBearing)
                val chosen = if (diff >= 100.0) displacementBearing else sensorBearing
                lastTravelBearingDeg = chosen
                return chosen
            }
            lastTravelBearingDeg = sensorBearing
            return sensorBearing
        }

        // Slow walking without GPS bearing -> displacement vector gives exact travel heading
        if (displacementBearing != null) {
            lastTravelBearingDeg = displacementBearing
            return displacementBearing
        }

        // Stationary (speed < 0.22 m/s and displacement < 1.8 m): do not emit new heading
        return null
    }

    /**
     * Updates and returns confirmed travel sign (+1 = forward along [forwardTangentBearingDeg],
     * -1 = reverse, 0 = unknown/stationary) with 2-sample consecutive confirmation on reversal.
     */
    private fun resolveTravelSignAlongTangent(
        travelBearingDeg: Double?,
        forwardTangentBearingDeg: Double,
        matchResult: ChainageMatchResult?,
        isNewFix: Boolean
    ): TravelDirectionResolution {
        val candidateSign = when {
            travelBearingDeg != null -> {
                val diff = shortestAngleDiffDeg(travelBearingDeg, forwardTangentBearingDeg)
                when {
                    diff <= FORWARD_HEADING_TOLERANCE_DEG -> +1
                    diff >= REVERSE_HEADING_TOLERANCE_DEG -> -1
                    else -> 0
                }
            }
            confirmedTravelSign == 0 && matchResult?.travelDirection == TravelChainageDirection.FORWARD -> +1
            confirmedTravelSign == 0 && matchResult?.travelDirection == TravelChainageDirection.REVERSE -> -1
            else -> 0
        }

        if (candidateSign == 0) {
            // Stationary or crossing perpendicular: retain confirmed travel direction steadily
            pendingTravelSign = 0
            pendingTravelSignCount = 0
            return TravelDirectionResolution(
                travelSignAlongAlignment = confirmedTravelSign,
                travelBearingDeg = travelBearingDeg ?: lastTravelBearingDeg,
                justReversed = false
            )
        }

        if (confirmedTravelSign == 0) {
            // Cold start with clear movement along alignment -> accept immediately
            confirmedTravelSign = candidateSign
            pendingTravelSign = 0
            pendingTravelSignCount = 0
            return TravelDirectionResolution(
                travelSignAlongAlignment = confirmedTravelSign,
                travelBearingDeg = travelBearingDeg,
                justReversed = false
            )
        }

        if (candidateSign == confirmedTravelSign) {
            pendingTravelSign = 0
            pendingTravelSignCount = 0
            return TravelDirectionResolution(
                travelSignAlongAlignment = confirmedTravelSign,
                travelBearingDeg = travelBearingDeg,
                justReversed = false
            )
        }

        // Opposite travel direction detected -> confirm across TRAVEL_REVERSAL_CONFIRM_SAMPLES fixes
        if (pendingTravelSign == candidateSign) {
            if (isNewFix) {
                pendingTravelSignCount += 1
            }
        } else {
            pendingTravelSign = candidateSign
            pendingTravelSignCount = 1
        }

        if (pendingTravelSignCount >= TRAVEL_REVERSAL_CONFIRM_SAMPLES) {
            confirmedTravelSign = candidateSign
            pendingTravelSign = 0
            pendingTravelSignCount = 0
            return TravelDirectionResolution(
                travelSignAlongAlignment = confirmedTravelSign,
                travelBearingDeg = travelBearingDeg,
                justReversed = true
            )
        }

        return TravelDirectionResolution(
            travelSignAlongAlignment = confirmedTravelSign,
            travelBearingDeg = travelBearingDeg,
            justReversed = false
        )
    }

    /**
     * Computes travel-direction-aware signed lateral offset, carriageway match, and lane classification
     * relative to the actual loaded KMZ/KML route geometry.
     */
    private fun computeKmzOffsetSample(
        gpsPoint: GeoPoint,
        locationState: LocationState,
        routeData: RouteData,
        activeAlignment: RouteAlignment?,
        matchResult: ChainageMatchResult?,
        isNewFix: Boolean,
        nowMs: Long
    ): KmzOffsetSample? {
        val validAlignments = routeData.alignments.filter { it.points.size >= 2 }
        if (validAlignments.isEmpty()) return null

        val liveTravelBearing = resolveEffectiveTravelBearing(
            gpsPoint = gpsPoint,
            locationState = locationState,
            isNewFix = isNewFix,
            nowMs = nowMs
        )

        val candidateAlignments = when {
            routeData.selectedAlignmentId != null -> {
                val selected = validAlignments.filter { it.id == routeData.selectedAlignmentId }
                if (selected.isNotEmpty()) selected else validAlignments
            }
            else -> validAlignments
        }

        // Project onto every candidate alignment and score by perpendicular distance +
        // heading alignment + active-carriageway continuity hysteresis.
        val scoredCandidates = scoreCandidateAlignments(
            gpsPoint = gpsPoint,
            alignments = candidateAlignments,
            routeData = routeData,
            travelBearingDeg = liveTravelBearing
        )
        if (scoredCandidates.isEmpty()) return null

        val best = scoredCandidates.first()
        if (best.projection.perpendicularDistance > MAX_ALIGNMENT_CORRIDOR_OFFSET_M) {
            return KmzOffsetSample(
                side = null,
                signedOffsetMetres = 0.0,
                distanceToAlignmentMetres = best.projection.perpendicularDistance,
                alignmentId = best.alignment.id,
                isOffCorridor = true
            )
        }

        val travelResolution = resolveTravelSignAlongTangent(
            travelBearingDeg = liveTravelBearing,
            forwardTangentBearingDeg = best.forwardTangentBearingDeg,
            matchResult = matchResult,
            isNewFix = isNewFix
        )
        val travelDirLabel = when (travelResolution.travelSignAlongAlignment) {
            +1 -> "FORWARD"
            -1 -> "REVERSE"
            else -> null
        }

        // Case A: Explicit Dual-Carriageway KMZ/KML (separate LHS and RHS polylines present)
        if (routeData.selectedAlignmentId == null) {
            val lhsCandidates = scoredCandidates.filter { isExplicitCarriageway(it.alignment, "LHS") }
            val rhsCandidates = scoredCandidates.filter { isExplicitCarriageway(it.alignment, "RHS") }
            if (lhsCandidates.isNotEmpty() && rhsCandidates.isNotEmpty()) {
                val bestLhs = lhsCandidates.first()
                val bestRhs = rhsCandidates.first()
                val bestDual = if (bestLhs.totalScoreMetres <= bestRhs.totalScoreMetres) bestLhs else bestRhs
                val otherDual = if (bestDual === bestLhs) bestRhs else bestLhs
                val minDist = bestDual.projection.perpendicularDistance

                if (minDist > MAX_ALIGNMENT_CORRIDOR_OFFSET_M) {
                    return KmzOffsetSample(
                        side = null,
                        signedOffsetMetres = 0.0,
                        distanceToAlignmentMetres = minDist,
                        alignmentId = bestDual.alignment.id,
                        isOffCorridor = true
                    )
                }

                // Signed score margin (>0 favors LHS, <0 favors RHS)
                val rawScoreMargin = bestRhs.totalScoreMetres - bestLhs.totalScoreMetres
                val isBestExplicitLhs = isExplicitCarriageway(bestDual.alignment, "LHS")
                val taggedSide = if (isBestExplicitLhs) "LHS" else "RHS"

                // Check whether the vehicle is moving opposite to the matched carriageway's own digitized direction.
                // - On opposite-direction dual carriageways (LHS northbound 0°, RHS southbound 180°):
                //   normal traffic is aligned (0° diff) with its matched carriageway -> keeps LHS / RHS.
                // - On same-direction dual carriageways (both digitized North) OR wrong-way travel:
                //   reversing travel direction (180° opposite to the carriageway's forward tangent)
                //   inverts Left/Right relative to the new travel direction!
                val isReverseRelativeToMatchedPolyline = when {
                    liveTravelBearing != null -> {
                        val diffToPolyline = shortestAngleDiffDeg(liveTravelBearing, bestDual.polylineTangentBearingDeg)
                        diffToPolyline >= REVERSE_HEADING_TOLERANCE_DEG
                    }
                    travelResolution.travelSignAlongAlignment < 0 &&
                        !bestDual.alignment.direction.equals("DECREASING", ignoreCase = true) -> true
                    else -> false
                }

                // Check equidistant ambiguity when stationary / no heading separator
                val scoreGap = abs(otherDual.totalScoreMetres - bestDual.totalScoreMetres)
                if (scoreGap < CENTERLINE_DEADBAND_M && liveTravelBearing == null) {
                    return KmzOffsetSample(
                        side = null,
                        signedOffsetMetres = rawScoreMargin,
                        distanceToAlignmentMetres = minDist,
                        alignmentId = bestDual.alignment.id,
                        isOffCorridor = false,
                        laneLabel = resolveLaneLabel(bestDual, scoredCandidates),
                        carriagewayLabel = resolveCarriagewayLabel(bestDual.alignment),
                        travelDirectionRelativeToRoute = travelDirLabel,
                        isAmbiguousParallel = true
                    )
                }

                val effectiveSide = if (isReverseRelativeToMatchedPolyline) {
                    if (taggedSide == "LHS") "RHS" else "LHS"
                } else {
                    taggedSide
                }
                val signedMagnitude = max(abs(rawScoreMargin), abs(bestRhs.projection.perpendicularDistance - bestLhs.projection.perpendicularDistance))
                    .coerceAtLeast(if (bestDual.headingPenaltyMetres + 3.0 < otherDual.headingPenaltyMetres) 5.0 else 0.0)
                val signedOffset = if (effectiveSide == "LHS") signedMagnitude else -signedMagnitude

                return KmzOffsetSample(
                    side = effectiveSide,
                    signedOffsetMetres = signedOffset,
                    distanceToAlignmentMetres = minDist,
                    alignmentId = bestDual.alignment.id,
                    isOffCorridor = false,
                    laneLabel = resolveLaneLabel(bestDual, scoredCandidates),
                    carriagewayLabel = resolveCarriagewayLabel(bestDual.alignment),
                    travelDirectionRelativeToRoute = travelDirLabel,
                    travelJustReversed = travelResolution.justReversed
                )
            }
        }

        // Case B: Single-centerline or non-dual-carriageway alignment — exact curve-aware signed lateral offset
        // oriented relative to the active direction of travel!
        val rawSignedOffset = computeCurveAwareSignedLateralOffset(
            gpsPoint = gpsPoint,
            cached = best.cached,
            segIdx = best.segmentIndex,
            proj = best.projection
        )

        val isDecreasingGeometry = best.cached.direction.equals("DECREASING", ignoreCase = true)
        val forwardSignedOffset = if (isDecreasingGeometry) -rawSignedOffset else rawSignedOffset

        // Orient Left/Right relative to the active direction of travel:
        // - Moving FORWARD along alignment (or stationary on cold start): +1 -> Left of forward = LHS, Right = RHS
        // - Moving REVERSE along alignment: -1 -> Left & Right invert relative to the new travel direction!
        val effectiveTravelMultiplier = if (travelResolution.travelSignAlongAlignment < 0) -1.0 else 1.0
        val travelRelativeOffset = forwardSignedOffset * effectiveTravelMultiplier

        val side = when {
            abs(travelRelativeOffset) < CENTERLINE_DEADBAND_M -> null
            travelRelativeOffset > 0.0 -> "LHS"
            else -> "RHS"
        }

        return KmzOffsetSample(
            side = side,
            signedOffsetMetres = travelRelativeOffset,
            distanceToAlignmentMetres = best.projection.perpendicularDistance,
            alignmentId = best.alignment.id,
            isOffCorridor = false,
            laneLabel = resolveLaneLabel(best, scoredCandidates),
            carriagewayLabel = resolveCarriagewayLabel(best.alignment),
            travelDirectionRelativeToRoute = travelDirLabel,
            travelJustReversed = travelResolution.justReversed
        )
    }

    /**
     * Scores all candidate alignments using:
     * 1) Exact perpendicular distance to nearest segment
     * 2) Heading alignment penalty (prevents jumping to opposite-direction or diverging parallel roads)
     * 3) Active-alignment continuity hysteresis (prevents flickering between closely spaced parallel roads)
     */
    private fun scoreCandidateAlignments(
        gpsPoint: GeoPoint,
        alignments: List<RouteAlignment>,
        routeData: RouteData,
        travelBearingDeg: Double?
    ): List<CandidateAlignmentMatch> {
        val results = mutableListOf<CandidateAlignmentMatch>()

        for (align in alignments) {
            if (align.points.size < 2) continue
            val cached = ChainageMatcher.getOrCreateCachedGeometry(align, routeData.markers)
            val projPair = findNearestSegmentOnAlignment(gpsPoint, cached) ?: continue
            val (proj, segIdx) = projPair

            val polylineTangent = computeLocalTangentBearingDeg(cached, segIdx, proj)
            val forwardTangent = if (cached.direction.equals("DECREASING", ignoreCase = true)) {
                normalizeBearing(polylineTangent + 180.0)
            } else {
                polylineTangent
            }

            val isDirectionalCarriageway = isExplicitCarriageway(align, "LHS") || isExplicitCarriageway(align, "RHS")
            val headingPenalty = if (travelBearingDeg != null) {
                val diffToPolyline = shortestAngleDiffDeg(travelBearingDeg, polylineTangent)
                if (isDirectionalCarriageway) {
                    // Strong heading preference for directional carriageways (LHS vs RHS)
                    when {
                        diffToPolyline <= 45.0 -> 0.0
                        diffToPolyline >= 135.0 -> OPPOSITE_CARRIAGEWAY_HEADING_PENALTY_M
                        else -> ((diffToPolyline - 45.0) / 90.0) * OPPOSITE_CARRIAGEWAY_HEADING_PENALTY_M
                    }
                } else {
                    // Bidirectional / general parallel roads: prefer roads running parallel to vehicle motion
                    val bidirectionalDiff = min(diffToPolyline, abs(180.0 - diffToPolyline))
                    when {
                        bidirectionalDiff <= 35.0 -> 0.0
                        bidirectionalDiff >= 85.0 -> PARALLEL_ROAD_MISALIGNMENT_PENALTY_M
                        else -> ((bidirectionalDiff - 35.0) / 50.0) * PARALLEL_ROAD_MISALIGNMENT_PENALTY_M
                    }
                }
            } else {
                0.0
            }

            val continuityPenalty = if (confirmedAlignmentId != null && align.id != confirmedAlignmentId) {
                PARALLEL_ROAD_CONTINUITY_HYSTERESIS_M
            } else {
                0.0
            }

            results.add(
                CandidateAlignmentMatch(
                    alignment = align,
                    cached = cached,
                    projection = proj,
                    segmentIndex = segIdx,
                    polylineTangentBearingDeg = polylineTangent,
                    forwardTangentBearingDeg = forwardTangent,
                    headingPenaltyMetres = headingPenalty,
                    continuityPenaltyMetres = continuityPenalty,
                    totalScoreMetres = proj.perpendicularDistance + headingPenalty + continuityPenalty
                )
            )
        }

        return results.sortedBy { it.totalScoreMetres }
    }

    private fun findNearestSegmentOnAlignment(
        gpsPoint: GeoPoint,
        cached: ChainageMatcher.CachedAlignmentGeometry
    ): Pair<SegmentProjection, Int>? {
        var bestProj: SegmentProjection? = null
        var bestSegIdx = -1
        var minDist = Double.MAX_VALUE

        val pts = cached.points
        val useFastCull = cached.segmentCount > 500
        for (i in 0 until cached.segmentCount) {
            val p1 = pts[i]
            val p2 = pts[i + 1]
            if (useFastCull) {
                val minLat = min(p1.latitude, p2.latitude) - 0.004
                val maxLat = max(p1.latitude, p2.latitude) + 0.004
                val minLng = min(p1.longitude, p2.longitude) - 0.004
                val maxLng = max(p1.longitude, p2.longitude) + 0.004
                if (gpsPoint.latitude !in minLat..maxLat || gpsPoint.longitude !in minLng..maxLng) {
                    continue
                }
            }
            val proj = GeoUtils.projectPointToSegment(gpsPoint, p1, p2)
            if (proj.perpendicularDistance < minDist) {
                minDist = proj.perpendicularDistance
                bestProj = proj
                bestSegIdx = i
            }
        }

        val chosen = bestProj ?: return null
        return chosen to bestSegIdx
    }

    /**
     * Resolves inner/outer/middle/service lane classification ONLY when source KMZ/KML
     * metadata or parallel multi-lane geometry provides clear evidence. Returns null otherwise.
     */
    private fun resolveLaneLabel(
        matched: CandidateAlignmentMatch,
        allCandidates: List<CandidateAlignmentMatch>
    ): String? {
        val explicitLane = matched.alignment.laneType
            .ifBlank { KmzParser.detectLaneType(matched.alignment.name) }
            .trim()
            .uppercase(Locale.ROOT)
        when (explicitLane) {
            "INNER" -> return "Inner Lane"
            "OUTER" -> return "Outer Lane"
            "MIDDLE" -> return "Middle Lane"
            "SERVICE" -> return "Service Lane"
        }
        if (matched.alignment.carriagewayType.equals("SERVICE", ignoreCase = true)) {
            return "Service Lane"
        }

        // Geometric inner/outer lane inference when multiple parallel alignments exist on the same carriageway side
        val matchedSide = when {
            isExplicitCarriageway(matched.alignment, "LHS") -> "LHS"
            isExplicitCarriageway(matched.alignment, "RHS") -> "RHS"
            else -> return null
        }
        val sameSideSiblings = allCandidates.filter {
            isExplicitCarriageway(it.alignment, matchedSide) &&
                !it.alignment.carriagewayType.equals("SERVICE", ignoreCase = true)
        }
        if (sameSideSiblings.size < 2) return null

        // Measure each sibling's projected point distance to median/centreline or opposite carriageway
        val referenceCandidate = allCandidates.firstOrNull {
            it.alignment.carriagewayType.equals("BHS", ignoreCase = true) ||
                it.alignment.carriagewayType.equals("MAIN", ignoreCase = true) ||
                isExplicitCarriageway(it.alignment, if (matchedSide == "LHS") "RHS" else "LHS")
        } ?: return null

        val siblingDistancesToMedian = sameSideSiblings.map { cand ->
            cand.alignment.id to GeoUtils.distanceMetres(cand.projection.projectedPoint, referenceCandidate.projection.projectedPoint)
        }.sortedBy { it.second }

        val minDist = siblingDistancesToMedian.first().second
        val maxDist = siblingDistancesToMedian.last().second
        if (maxDist - minDist < 1.5) return null

        val rank = siblingDistancesToMedian.indexOfFirst { it.first == matched.alignment.id }
        return when {
            rank == 0 -> "Inner Lane"
            rank == siblingDistancesToMedian.lastIndex -> "Outer Lane"
            rank > 0 -> "Middle Lane"
            else -> null
        }
    }

    private fun resolveCarriagewayLabel(alignment: RouteAlignment): String {
        val cw = alignment.carriagewayType.trim().uppercase(Locale.ROOT)
        return when {
            cw == "SERVICE" || alignment.name.lowercase(Locale.ROOT).contains("service") -> "Service Road"
            isExplicitCarriageway(alignment, "LHS") -> "LHS Carriageway"
            isExplicitCarriageway(alignment, "RHS") -> "RHS Carriageway"
            cw == "BHS" -> "Median / Centreline"
            else -> "Mainline"
        }
    }

    private fun computeLocalTangentBearingDeg(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        segIdx: Int,
        proj: SegmentProjection
    ): Double {
        val pts = cached.points
        if (segIdx !in 0 until cached.segmentCount) return 0.0
        val p1 = pts[segIdx]
        val p2 = pts[segIdx + 1]
        if (proj.t > VERTEX_EPSILON && proj.t < 1.0 - VERTEX_EPSILON) {
            return GeoUtils.bearingDegrees(p1, p2)
        }
        val vertexIdx = if (proj.t <= VERTEX_EPSILON) segIdx else segIdx + 1
        if (vertexIdx in 1 until pts.lastIndex) {
            val prev = pts[vertexIdx - 1]
            val next = pts[vertexIdx + 1]
            if (GeoUtils.distanceMetres(prev, next) > 0.1) {
                return GeoUtils.bearingDegrees(prev, next)
            }
        }
        return GeoUtils.bearingDegrees(p1, p2)
    }

    /**
     * Computes signed lateral offset in metres relative to the local polyline tangent.
     * - Positive => Left of segment direction (`p1 -> p2`)
     * - Negative => Right of segment direction (`p1 -> p2`)
     * At shared bend vertices (`t == 0` or `t == 1`), uses the unit bisector tangent of the
     * incoming and outgoing segments so sharp 90°/S-bend outer & inner corners never invert sign.
     */
    private fun computeCurveAwareSignedLateralOffset(
        gpsPoint: GeoPoint,
        cached: ChainageMatcher.CachedAlignmentGeometry,
        segIdx: Int,
        proj: SegmentProjection
    ): Double {
        val pts = cached.points
        if (segIdx !in 0 until cached.segmentCount) return 0.0
        val p1 = pts[segIdx]
        val p2 = pts[segIdx + 1]

        // Interior of segment: direct exact perpendicular signed offset
        if (proj.t > VERTEX_EPSILON && proj.t < 1.0 - VERTEX_EPSILON) {
            return ChainageMatcher.calculateSignedLateralOffsetMetres(gpsPoint, p1, p2)
        }

        // At a shared vertex between two adjacent segments: use local bisector tangent
        val vertexIdx = if (proj.t <= VERTEX_EPSILON) segIdx else segIdx + 1
        if (vertexIdx in 1 until pts.lastIndex) {
            val prev = pts[vertexIdx - 1]
            val vertex = pts[vertexIdx]
            val next = pts[vertexIdx + 1]

            val midLatRad = Math.toRadians((prev.latitude + vertex.latitude + next.latitude + gpsPoint.latitude) / 4.0)
            val cosLat = cos(midLatRad)

            val ax = Math.toRadians(vertex.longitude - prev.longitude) * GeoUtils.EARTH_RADIUS_METRES * cosLat
            val ay = Math.toRadians(vertex.latitude - prev.latitude) * GeoUtils.EARTH_RADIUS_METRES
            val aLen = sqrt(ax * ax + ay * ay)

            val bx = Math.toRadians(next.longitude - vertex.longitude) * GeoUtils.EARTH_RADIUS_METRES * cosLat
            val by = Math.toRadians(next.latitude - vertex.latitude) * GeoUtils.EARTH_RADIUS_METRES
            val bLen = sqrt(bx * bx + by * by)

            if (aLen > 1e-4 && bLen > 1e-4) {
                val tx = (ax / aLen) + (bx / bLen)
                val ty = (ay / aLen) + (by / bLen)
                val tLen = sqrt(tx * tx + ty * ty)
                if (tLen > 1e-3) {
                    val px = Math.toRadians(gpsPoint.longitude - vertex.longitude) * GeoUtils.EARTH_RADIUS_METRES * cosLat
                    val py = Math.toRadians(gpsPoint.latitude - vertex.latitude) * GeoUtils.EARTH_RADIUS_METRES
                    val cross = (tx / tLen) * py - (ty / tLen) * px
                    val sign = if (cross >= 0.0) 1.0 else -1.0
                    return sign * proj.perpendicularDistance
                }
            }
        }

        return ChainageMatcher.calculateSignedLateralOffsetMetres(gpsPoint, p1, p2)
    }

    private fun isExplicitCarriageway(alignment: RouteAlignment, side: String): Boolean {
        val cw = alignment.carriagewayType.trim().uppercase(Locale.ROOT)
        if (cw == side) return true
        val lower = alignment.name.lowercase(Locale.ROOT)
        return when (side) {
            "LHS" -> lower.contains("lhs") || lower.contains("left carriageway") || lower.contains("left side")
            "RHS" -> lower.contains("rhs") || lower.contains("right carriageway") || lower.contains("right side")
            else -> false
        }
    }

    private fun isReliableGpsForOffset(locationState: LocationState, nowMs: Long): Boolean {
        if (!locationState.isUsable || locationState.point == null) return false
        if (locationState.status == LocationStatus.POOR_ACCURACY ||
            locationState.status == LocationStatus.DISABLED ||
            locationState.status == LocationStatus.PERMISSION_DENIED ||
            locationState.status == LocationStatus.STALE
        ) {
            return false
        }
        val acc = locationState.accuracy
        if (acc.isNaN() || acc <= 0f || acc > MAX_RELIABLE_GPS_ACCURACY_M) return false
        if (locationState.lastFixTime > 0L && nowMs > 0L) {
            val age = nowMs - locationState.lastFixTime
            if (age > MAX_GPS_FIX_AGE_MS) return false
        }
        return true
    }

    private fun buildManualState(
        manualSide: String,
        routeId: String?,
        alignmentId: String?,
        convention: AlignmentDirectionConvention,
        nowMs: Long
    ): SmartDirectionState {
        val isBinary = manualSide == "LHS" || manualSide == "RHS"
        val isInc = if (isBinary) isIncreasingForSide(manualSide, convention) else null
        val detState = when (manualSide) {
            "LHS" -> DirectionDetectionState.LHS_CONFIRMED
            "RHS" -> DirectionDetectionState.RHS_CONFIRMED
            else -> DirectionDetectionState.DIRECTION_UNCERTAIN
        }
        val trend = when (isInc) {
            true -> ChainageProgressionTrend.INCREASING
            false -> ChainageProgressionTrend.DECREASING
            null -> ChainageProgressionTrend.UNKNOWN
        }
        val arrow = when (isInc) {
            true -> "↑"
            false -> "↓"
            null -> ""
        }
        val detail = "Manual direction locked: $manualSide (stays active until AUTO selected)"
        return SmartDirectionState(
            detectionState = detState,
            confirmedSide = manualSide,
            pendingCandidateSide = null,
            chainageTrend = trend,
            isIncreasingChainage = isInc,
            directionArrow = arrow,
            isManualOverride = true,
            confidenceScore = 1f,
            routeId = routeId,
            alignmentId = alignmentId,
            effectiveConvention = convention,
            statusLabel = "Manual $manualSide",
            detailReason = detail,
            lastConfirmedTimestampMs = nowMs,
            lastDirectionChangeTimestampMs = lastDirectionChangeTimestampMs,
            directionChangedFrom = null,
            autoReactivatedReason = null
        )
    }

    private fun buildConfirmedAutoState(
        side: String,
        routeId: String?,
        alignmentId: String?,
        convention: AlignmentDirectionConvention,
        nowMs: Long,
        signedOffsetMetres: Double?,
        confidence: Float,
        detailReason: String,
        changedFrom: String?,
        autoReactivatedReason: DirectionAutoReactivationReason?,
        pendingSide: String? = null,
        laneLabel: String? = null,
        carriagewayLabel: String? = null,
        travelDirectionRelativeToRoute: String? = null
    ): SmartDirectionState {
        // When actual travel direction along the route is known, reflect real forward/reverse progression;
        // when stationary/unknown, derive from confirmed side + project alignment convention.
        val isInc = when (travelDirectionRelativeToRoute) {
            "FORWARD" -> true
            "REVERSE" -> false
            else -> isIncreasingForSide(side, convention)
        }
        val detState = if (side == "LHS") {
            DirectionDetectionState.LHS_CONFIRMED
        } else {
            DirectionDetectionState.RHS_CONFIRMED
        }
        val trend = if (isInc) {
            ChainageProgressionTrend.INCREASING
        } else {
            ChainageProgressionTrend.DECREASING
        }
        val arrow = if (isInc) "↑" else "↓"
        return SmartDirectionState(
            detectionState = detState,
            confirmedSide = side,
            pendingCandidateSide = pendingSide,
            chainageTrend = trend,
            isIncreasingChainage = isInc,
            directionArrow = arrow,
            isManualOverride = false,
            confidenceScore = confidence,
            routeId = routeId,
            alignmentId = alignmentId,
            effectiveConvention = convention,
            statusLabel = detState.displayLabel,
            detailReason = detailReason,
            lastConfirmedTimestampMs = lastConfirmedTimestampMs.takeIf { it > 0L } ?: nowMs,
            lastDirectionChangeTimestampMs = lastDirectionChangeTimestampMs,
            directionChangedFrom = changedFrom,
            autoReactivatedReason = autoReactivatedReason,
            signedLateralOffsetMetres = signedOffsetMetres,
            laneLabel = laneLabel,
            carriagewayLabel = carriagewayLabel,
            travelDirectionRelativeToRoute = travelDirectionRelativeToRoute
        )
    }

    private fun formatAutoDetailReason(
        base: String,
        reactivation: DirectionAutoReactivationReason?
    ): String {
        return if (reactivation != null) {
            "$base (${reactivation.label})"
        } else {
            base
        }
    }

    /**
     * Automatic direction detection from consecutive reliable GPS-matched chainage readings:
     * - Active when speed >= 10 km/h (2.7778 m/s).
     * - Increasing chainage => LHS ↑.
     * - Decreasing chainage => RHS ↓.
     * - Requires [CHAINAGE_TREND_CONFIRM_SAMPLES] consecutive reliable deltas >= [CHAINAGE_TREND_MIN_DELTA_M]
     *   to confirm or flip direction so GPS fluctuations never cause direction flipping.
     * - When speed drops below 10 km/h (or stationary), retains the last confirmed speed-based direction
     *   without changing it.
     * - Returns null only if no speed-based direction has been confirmed yet (allowing existing KMZ offset
     *   detection to operate during low-speed / walking scenarios).
     */
    private fun evaluateSpeedChainageDirection(
        locationState: LocationState,
        matchResult: ChainageMatchResult?,
        routeId: String?,
        alignmentId: String?,
        convention: AlignmentDirectionConvention,
        isNewFix: Boolean,
        nowMs: Long,
        autoReactivatedReason: DirectionAutoReactivationReason?
    ): SmartDirectionState? {
        val speedMps = locationState.speed?.takeIf { it.isFinite() && it >= 0f && it <= MAX_SANE_SPEED_MPS }
        val speedKmh = if (speedMps != null) speedMps * 3.6 else 0.0
        val hasValidMatch = matchResult != null &&
            matchResult.chainage != null &&
            !matchResult.isManual &&
            matchResult.confidence != com.example.model.MatchConfidence.NO_MATCH &&
            !matchResult.isGpsStaleOrUnavailable &&
            !matchResult.isUncertain

        val currentChainageMetres = if (hasValidMatch) {
            matchResult!!.effectivePreciseMillimetres?.let { it / 1000.0 }
                ?: matchResult.chainage!!.metres.toDouble()
        } else {
            null
        }

        val currentOffsetSigned = matchResult?.signedLateralOffsetMetres ?: latestState.signedLateralOffsetMetres

        if (speedKmh >= AUTO_DIRECTION_SPEED_THRESHOLD_KMH && currentChainageMetres != null) {
            val prevChainage = lastTrendChainageMetres
            val fixTime = locationState.lastFixTime
            val isFreshTrendFix = isNewFix || fixTime <= 0L || fixTime != lastTrendFixTimeMs

            if (prevChainage != null && isFreshTrendFix) {
                val deltaM = currentChainageMetres - prevChainage
                if (abs(deltaM) >= CHAINAGE_TREND_MIN_DELTA_M && abs(deltaM) <= MAX_CHAINAGE_STEP_METRES) {
                    val candidateTrend = if (deltaM > 0.0) {
                        ChainageProgressionTrend.INCREASING
                    } else {
                        ChainageProgressionTrend.DECREASING
                    }
                    if (candidateTrend == confirmedSpeedTrend && confirmedSpeedDirectionSide != null) {
                        pendingSpeedTrend = ChainageProgressionTrend.UNKNOWN
                        pendingSpeedTrendCount = 0
                        lastSpeedConfirmedTimestampMs = nowMs
                    } else {
                        if (pendingSpeedTrend == candidateTrend) {
                            pendingSpeedTrendCount += 1
                        } else {
                            pendingSpeedTrend = candidateTrend
                            pendingSpeedTrendCount = 1
                        }
                        if (pendingSpeedTrendCount >= CHAINAGE_TREND_CONFIRM_SAMPLES) {
                            val newSide = if (candidateTrend == ChainageProgressionTrend.INCREASING) "LHS" else "RHS"
                            val changedFrom = confirmedSpeedDirectionSide?.takeIf { it != newSide }
                            confirmedSpeedDirectionSide = newSide
                            confirmedSpeedTrend = candidateTrend
                            confirmedAutoSide = newSide
                            lastConfirmedTimestampMs = nowMs
                            lastSpeedConfirmedTimestampMs = nowMs
                            if (changedFrom != null) {
                                lastDirectionChangeTimestampMs = nowMs
                            }
                            pendingSpeedTrend = ChainageProgressionTrend.UNKNOWN
                            pendingSpeedTrendCount = 0
                            lastTrendChainageMetres = currentChainageMetres
                            lastTrendFixTimeMs = fixTime
                            return buildSpeedChainageDirectionState(
                                side = newSide,
                                trend = candidateTrend,
                                routeId = routeId,
                                alignmentId = alignmentId,
                                convention = convention,
                                nowMs = nowMs,
                                signedOffsetMetres = currentOffsetSigned,
                                confidence = 0.94f,
                                detailReason = formatAutoDetailReason(
                                    base = String.format(
                                        Locale.US,
                                        "AUTO %s %s (%.0f km/h, chainage %s)",
                                        newSide,
                                        candidateTrend.arrow,
                                        speedKmh,
                                        candidateTrend.label.lowercase(Locale.ROOT)
                                    ),
                                    reactivation = autoReactivatedReason
                                ),
                                changedFrom = changedFrom,
                                autoReactivatedReason = autoReactivatedReason,
                                carriagewayLabel = confirmedCarriagewayLabel
                            )
                        }
                    }
                    lastTrendChainageMetres = currentChainageMetres
                    lastTrendFixTimeMs = fixTime
                } else if (abs(deltaM) > MAX_CHAINAGE_STEP_METRES) {
                    // Reject sudden chainage jump / teleport spike; re-anchor without flipping
                    lastTrendChainageMetres = currentChainageMetres
                    lastTrendFixTimeMs = fixTime
                    pendingSpeedTrend = ChainageProgressionTrend.UNKNOWN
                    pendingSpeedTrendCount = 0
                }
            } else if (prevChainage == null) {
                lastTrendChainageMetres = currentChainageMetres
                lastTrendFixTimeMs = fixTime
            }
        } else {
            // Below 10 km/h or stationary: never flip direction, clear pending reversal noise
            pendingSpeedTrend = ChainageProgressionTrend.UNKNOWN
            pendingSpeedTrendCount = 0
            if (currentChainageMetres != null && lastTrendChainageMetres == null) {
                lastTrendChainageMetres = currentChainageMetres
                lastTrendFixTimeMs = locationState.lastFixTime
            }
        }

        val retainedSpeedSide = confirmedSpeedDirectionSide ?: return null
        val retainedTrend = confirmedSpeedTrend
        val reason = if (speedKmh >= AUTO_DIRECTION_SPEED_THRESHOLD_KMH) {
            if (pendingSpeedTrend != ChainageProgressionTrend.UNKNOWN && pendingSpeedTrend != retainedTrend) {
                String.format(
                    Locale.US,
                    "AUTO %s %s (%.0f km/h, verifying %s)",
                    retainedSpeedSide,
                    retainedTrend.arrow,
                    speedKmh,
                    pendingSpeedTrend.label.lowercase(Locale.ROOT)
                )
            } else {
                String.format(
                    Locale.US,
                    "AUTO %s %s (%.0f km/h, chainage %s)",
                    retainedSpeedSide,
                    retainedTrend.arrow,
                    speedKmh,
                    retainedTrend.label.lowercase(Locale.ROOT)
                )
            }
        } else {
            String.format(
                Locale.US,
                "Retaining %s %s (speed %.0f km/h < 10 km/h)",
                retainedSpeedSide,
                retainedTrend.arrow,
                speedKmh
            )
        }
        return buildSpeedChainageDirectionState(
            side = retainedSpeedSide,
            trend = retainedTrend,
            routeId = routeId,
            alignmentId = alignmentId,
            convention = convention,
            nowMs = nowMs,
            signedOffsetMetres = currentOffsetSigned,
            confidence = if (speedKmh >= AUTO_DIRECTION_SPEED_THRESHOLD_KMH) 0.90f else 0.78f,
            detailReason = formatAutoDetailReason(reason, autoReactivatedReason),
            changedFrom = null,
            autoReactivatedReason = autoReactivatedReason,
            carriagewayLabel = confirmedCarriagewayLabel,
            pendingSide = when (pendingSpeedTrend) {
                ChainageProgressionTrend.INCREASING -> "LHS"
                ChainageProgressionTrend.DECREASING -> "RHS"
                else -> null
            }
        )
    }

    private fun buildSpeedChainageDirectionState(
        side: String,
        trend: ChainageProgressionTrend,
        routeId: String?,
        alignmentId: String?,
        convention: AlignmentDirectionConvention,
        nowMs: Long,
        signedOffsetMetres: Double?,
        confidence: Float,
        detailReason: String,
        changedFrom: String?,
        autoReactivatedReason: DirectionAutoReactivationReason?,
        carriagewayLabel: String?,
        pendingSide: String? = null
    ): SmartDirectionState {
        val isInc = trend == ChainageProgressionTrend.INCREASING
        val detState = if (side == "LHS") {
            DirectionDetectionState.LHS_CONFIRMED
        } else {
            DirectionDetectionState.RHS_CONFIRMED
        }
        val arrow = if (isInc) "↑" else "↓"
        return SmartDirectionState(
            detectionState = detState,
            confirmedSide = side,
            pendingCandidateSide = pendingSide,
            chainageTrend = trend,
            isIncreasingChainage = isInc,
            directionArrow = arrow,
            isManualOverride = false,
            confidenceScore = confidence,
            routeId = routeId,
            alignmentId = alignmentId,
            effectiveConvention = convention,
            statusLabel = detState.displayLabel,
            detailReason = detailReason,
            lastConfirmedTimestampMs = lastSpeedConfirmedTimestampMs.takeIf { it > 0L } ?: nowMs,
            lastDirectionChangeTimestampMs = lastDirectionChangeTimestampMs,
            directionChangedFrom = changedFrom,
            autoReactivatedReason = autoReactivatedReason,
            signedLateralOffsetMetres = signedOffsetMetres,
            laneLabel = confirmedLaneLabel,
            carriagewayLabel = carriagewayLabel,
            travelDirectionRelativeToRoute = if (isInc) "FORWARD" else "REVERSE"
        )
    }

    companion object {
        // Preserved constants
        const val MANUAL_INACTIVITY_TIMEOUT_MS = 10L * 60L * 1000L
        const val SPEED_AUTO_TRIGGER_KMH = 5.0
        const val SPEED_AUTO_TRIGGER_MPS = 5.0f / 3.6f
        const val SPEED_CONFIRM_CONSECUTIVE_SAMPLES = 2
        const val AUTO_DIRECTION_SPEED_THRESHOLD_KMH = 10.0
        const val AUTO_DIRECTION_SPEED_THRESHOLD_MPS = 10.0f / 3.6f
        const val CHAINAGE_TREND_MIN_DELTA_M = 1.5
        const val CHAINAGE_TREND_CONFIRM_SAMPLES = 2
        private const val MAX_CHAINAGE_STEP_METRES = 250.0
        private const val MAX_SANE_SPEED_MPS = 70.0f // ~252 km/h sanity upper bound

        // GPS accuracy, freshness & KMZ/KML offset filtering
        const val MAX_RELIABLE_GPS_ACCURACY_M = 25.0f
        const val MAX_GPS_FIX_AGE_MS = 20_000L
        const val MAX_RETAIN_SIDE_ON_WEAK_GPS_MS = 20_000L
        const val MAX_ALIGNMENT_CORRIDOR_OFFSET_M = 120.0
        const val CENTERLINE_DEADBAND_M = 1.5
        const val SWITCH_HYSTERESIS_OFFSET_M = 2.0
        const val SWITCH_CONFIRM_SAMPLES = 2
        private const val ACCURACY_HYSTERESIS_FACTOR = 0.25
        private const val VERTEX_EPSILON = 1e-4

        // Travel direction & parallel carriageway matching constants
        private const val MIN_MOVING_SPEED_FOR_BEARING_MPS = 0.22f // ~0.8 km/h slow walking support
        private const val MIN_DISPLACEMENT_FOR_HEADING_M = 1.8
        private const val STRONG_DISPLACEMENT_OVERRIDE_M = 3.5
        private const val MAX_TELEPORT_DISPLACEMENT_M = 400.0
        private const val MAX_TRAVEL_ANCHOR_AGE_MS = 60_000L
        private const val FORWARD_HEADING_TOLERANCE_DEG = 60.0
        private const val REVERSE_HEADING_TOLERANCE_DEG = 120.0
        private const val TRAVEL_REVERSAL_CONFIRM_SAMPLES = 2
        private const val OPPOSITE_CARRIAGEWAY_HEADING_PENALTY_M = 14.0
        private const val PARALLEL_ROAD_MISALIGNMENT_PENALTY_M = 6.0
        private const val PARALLEL_ROAD_CONTINUITY_HYSTERESIS_M = 3.0

        fun normalizeBearing(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

        fun shortestAngleDiffDeg(a: Double, b: Double): Double {
            val diff = abs(normalizeBearing(a) - normalizeBearing(b))
            return if (diff > 180.0) 360.0 - diff else diff
        }

        fun normalizeManualSide(raw: String?): String? {
            return when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "LHS" -> "LHS"
                "RHS" -> "RHS"
                "BHS", "BOTH" -> "BHS"
                "MEDIAN" -> "MEDIAN"
                "NONE" -> "NONE"
                else -> null
            }
        }

        /**
         * Resolves the active [RouteAlignment] matching the current [ChainageMatchResult] or selected alignment.
         */
        fun resolveMatchedOrActiveAlignment(
            routeData: RouteData?,
            matchResult: ChainageMatchResult?
        ): RouteAlignment? {
            if (routeData == null || routeData.alignments.isEmpty()) return null
            if (routeData.selectedAlignmentId != null) {
                routeData.alignments.firstOrNull { it.id == routeData.selectedAlignmentId }?.let { return it }
            }
            val matchedName = matchResult?.matchedAlignmentName?.trim().orEmpty()
            if (matchedName.isNotEmpty()) {
                routeData.alignments.firstOrNull { it.name.equals(matchedName, ignoreCase = true) }?.let { return it }
            }
            return routeData.activeAlignment ?: routeData.alignments.firstOrNull()
        }

        /**
         * Resolves whether increasing chainage maps to LHS or RHS based on alignment metadata & user convention.
         */
        fun resolveEffectiveConvention(
            routeData: RouteData?,
            activeAlignment: RouteAlignment?,
            requested: AlignmentDirectionConvention
        ): AlignmentDirectionConvention {
            if (requested == AlignmentDirectionConvention.INCREASING_IS_LHS ||
                requested == AlignmentDirectionConvention.INCREASING_IS_RHS
            ) {
                return requested
            }

            val candidates = buildList {
                if (activeAlignment != null) add(activeAlignment)
                routeData?.alignments?.forEach { if (it.id != activeAlignment?.id) add(it) }
            }

            for (align in candidates) {
                val cw = align.carriagewayType.trim().uppercase(Locale.ROOT)
                val dir = align.direction.trim().uppercase(Locale.ROOT)
                val lowerName = align.name.lowercase(Locale.ROOT)

                if ((cw == "RHS" && dir == "INCREASING") ||
                    (cw == "LHS" && dir == "DECREASING") ||
                    lowerName.contains("rhs_inc") ||
                    lowerName.contains("rhs inc") ||
                    lowerName.contains("lhs_dec") ||
                    lowerName.contains("lhs dec")
                ) {
                    return AlignmentDirectionConvention.INCREASING_IS_RHS
                }

                if ((cw == "LHS" && dir == "INCREASING") ||
                    (cw == "RHS" && dir == "DECREASING") ||
                    lowerName.contains("lhs_inc") ||
                    lowerName.contains("lhs inc") ||
                    lowerName.contains("rhs_dec") ||
                    lowerName.contains("rhs dec")
                ) {
                    return AlignmentDirectionConvention.INCREASING_IS_LHS
                }
            }

            return AlignmentDirectionConvention.INCREASING_IS_LHS
        }

        fun sideForProgression(
            isIncreasing: Boolean,
            convention: AlignmentDirectionConvention
        ): String {
            return when (convention) {
                AlignmentDirectionConvention.INCREASING_IS_RHS -> if (isIncreasing) "RHS" else "LHS"
                AlignmentDirectionConvention.INCREASING_IS_LHS,
                AlignmentDirectionConvention.AUTO_FROM_ALIGNMENT -> if (isIncreasing) "LHS" else "RHS"
            }
        }

        fun isIncreasingForSide(
            side: String,
            convention: AlignmentDirectionConvention
        ): Boolean {
            val upper = side.trim().uppercase(Locale.ROOT)
            return when (convention) {
                AlignmentDirectionConvention.INCREASING_IS_RHS -> upper == "RHS"
                AlignmentDirectionConvention.INCREASING_IS_LHS,
                AlignmentDirectionConvention.AUTO_FROM_ALIGNMENT -> upper == "LHS"
            }
        }
    }
}
