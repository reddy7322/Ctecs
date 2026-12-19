package com.example.geo

import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.LastReliableChainageSnapshot
import com.example.model.ManualChainageCalibrationState
import com.example.model.ManualChainageMode
import com.example.model.MatchConfidence
import com.example.model.RouteData
import com.example.model.TravelChainageDirection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Resolution output from the centralized direction-aware manual chainage engine.
 */
data class ManualCalibrationResolution(
    val matchResult: ChainageMatchResult,
    val updatedCalibration: ManualChainageCalibrationState,
    val calibrationChangedSignificantly: Boolean
)

/**
 * Intelligent Chainage Progression, Direction Detection & Manual Calibration Engine.
 *
 * Single centralized source of truth for:
 * - Automatic KMZ / Custom Correction chainage smoothing with GPS quality control.
 * - Multi-sample forward/reverse travel direction detection (strictly separate from LHS/RHS).
 * - Mode 1 ([ManualChainageMode.CONTINUE_STABLE]): direction-aware continuous progression from
 *   manual reference without automatic GPS-to-KMZ recalibration or jump resets.
 * - Mode 2 ([ManualChainageMode.DYNAMIC_CORRECTION]): immutable GPS-anchored calibration with
 *   exact non-cumulative signed offset along road geometry & carriageways.
 * - Seamless mode switching preserving current displayed chainage with zero jumps.
 */
class ChainageProgressionTracker {

    private var currentRouteId: String? = null
    private var lastValidChainage: Chainage? = null
    private var lastValidRawChainage: Chainage? = null
    private var lastValidPreciseMm: Long? = null
    private var lastValidRawPreciseMm: Long? = null
    private var isPersistedColdSeed: Boolean = false
    private var lastCalibrationOffsetMm: Long? = null
    private var lastCalibrationStatus: String? = null
    private var lastCalibrationAnchorMm: Long? = null
    private var lastChainageSource: ChainageSource? = null
    private var lastProjectedPoint: GeoPoint? = null
    private var smoothedMillimetres: Double? = null
    private var lastAcceptedAutoFixTimeMs: Long = 0L

    // Side stabilization state (LHS / RHS / BHS — completely separate from forward/reverse travel)
    private var currentDetectedSide: String = "RHS"
    private var hasInitialSide: Boolean = false
    private var candidateSide: String? = null
    private var candidateSideCount: Int = 0
    private var manualSideOverride: String? = null

    // Multi-sample travel direction state (Forward / Reverse along road alignment)
    private var lastChainageDelta: Long = 0L
    private var confirmedTravelDirection: TravelChainageDirection = TravelChainageDirection.UNKNOWN
    private var lastMovingDirectionSign: Int = 1
    private var pendingDirectionSign: Int = 0
    private var pendingDirectionSamples: Int = 0
    private var pendingDirectionAccumMetres: Double = 0.0
    private var initialDirectionSign: Int = 0
    private var initialDirectionAccumMetres: Double = 0.0

    // Adaptive all-speed drift vs genuine movement state (supports ~1 km/h slow walking & 1 mm precision without stationary jitter)
    private var stationaryAnchorMm: Long? = null
    private var recentStepSign: Int = 0
    private var consecutiveSameSignSteps: Int = 0
    private var manualRecentStepSign: Int = 0
    private var manualConsecutiveSameSignSteps: Int = 0

    // Manual Stable & Dynamic progression state
    private var lastManualSessionKey: String? = null
    private var stableContinuousMillimetres: Double? = null
    private var lastReliableManualMillimetres: Long? = null
    private var lastAcceptedGpsPoint: GeoPoint? = null
    private var lastAcceptedGpsTimeMs: Long = 0L
    private var lastAcceptedAlignedRawMillimetres: Long? = null
    private var lastAcceptedDistAlongMetres: Double? = null
    private var lastAcceptedAlignmentName: String? = null
    private var offRouteRefUnitEast: Double? = null
    private var offRouteRefUnitNorth: Double? = null
    private var consecutiveSpikeCount: Int = 0
    private var lastSpikeCandidatePoint: GeoPoint? = null

    // Secondary raw-chainage jump guard inside progression tracker (blocks calibrated/KMZ backdrops even if matcher had no previousResult)
    private var pendingAutoJumpRawMetres: Long? = null
    private var pendingAutoJumpFixTimeMs: Long = 0L
    private var pendingAutoJumpCount: Int = 0
    private var pendingDynJumpRawMetres: Long? = null
    private var pendingDynJumpFixTimeMs: Long = 0L
    private var pendingDynJumpCount: Int = 0

    companion object {
        private const val SIDE_CONFIRMATION_COUNT = 2
        private const val STATIONARY_JITTER_METRES = 1.2
        private const val MANUAL_STATIONARY_DEADBAND_METRES = 0.85
        private const val STATIONARY_SENSOR_SPEED_MPS = 0.16f // ~0.58 km/h — never blocks 1 km/h (~0.28 m/s) walking
        private const val WALKING_ACTIVE_SPEED_MPS = 0.20f // ~0.72 km/h
        private const val EMA_ALPHA_MODERATE = 0.72
        private const val EMA_ALPHA_WEAK = 0.55
        private const val EMA_ALPHA_HIGH_ACCURACY = 0.85
        private const val SNAP_THRESHOLD_METRES = 25L

        // GPS quality & spike filtering thresholds
        const val MAX_TRACKING_GPS_ACCURACY_M = 35.0f
        const val MAX_ANCHOR_GPS_ACCURACY_M = 25.0f
        const val MAX_GPS_FIX_AGE_MS = 20_000L
        const val MAX_PLAUSIBLE_SPEED_MPS = 55.0 // ~198 km/h upper highway sanity bound
        const val MAX_SHORT_DROPOUT_BRIDGE_MS = 15_000L
        private const val INITIAL_DIRECTION_MIN_ACCUM_M = 0.45
        private const val DIRECTION_FLIP_MIN_SAMPLES = 2
        private const val DIRECTION_FLIP_MIN_ACCUM_M = 1.2
        private const val DIRECTION_FLIP_INSTANT_M = 6.0
        private const val OFF_ROUTE_MIN_STEP_METRES = 0.20
    }

    @Synchronized
    fun reset() {
        lastValidChainage = null
        lastValidRawChainage = null
        lastValidPreciseMm = null
        lastValidRawPreciseMm = null
        isPersistedColdSeed = false
        lastCalibrationOffsetMm = null
        lastCalibrationStatus = null
        lastCalibrationAnchorMm = null
        lastChainageSource = null
        lastProjectedPoint = null
        smoothedMillimetres = null
        lastAcceptedAutoFixTimeMs = 0L
        hasInitialSide = false
        candidateSide = null
        candidateSideCount = 0
        lastChainageDelta = 0L
        resetDirectionAndManualTracking()
    }

    /**
     * Resets ONLY the automatic smoothing filter state (e.g., during Force Refresh or Alignment switch)
     * WITHOUT wiping out travel direction history, manual LHS/RHS lock, or manual calibration session.
     */
    @Synchronized
    fun resetAutoChainageFilterOnly() {
        lastValidChainage = null
        lastValidRawChainage = null
        lastValidPreciseMm = null
        lastValidRawPreciseMm = null
        isPersistedColdSeed = false
        lastCalibrationOffsetMm = null
        lastCalibrationStatus = null
        lastCalibrationAnchorMm = null
        lastChainageSource = null
        lastProjectedPoint = null
        smoothedMillimetres = null
        lastAcceptedAutoFixTimeMs = 0L
        lastChainageDelta = 0L
        stationaryAnchorMm = null
        recentStepSign = 0
        consecutiveSameSignSteps = 0
        pendingAutoJumpRawMetres = null
        pendingAutoJumpFixTimeMs = 0L
        pendingAutoJumpCount = 0
    }

    @Synchronized
    fun resetChainageFilter() {
        resetAutoChainageFilterOnly()
    }

    /**
     * Seeds the tracker with a persisted last-reliable chainage snapshot on cold app startup
     * before the first live GPS fix arrives, without overriding an already active live chainage.
     */
    @Synchronized
    fun seedPersistedLastReliableChainage(routeId: String, snapshot: LastReliableChainageSnapshot) {
        if (lastValidChainage != null && currentRouteId == routeId) return
        currentRouteId = routeId
        val preciseMm = snapshot.preciseChainageMillimetres ?: (snapshot.chainageMetres * Chainage.MILLIMETRES_PER_METRE)
        val rawPreciseMm = snapshot.rawPreciseChainageMillimetres
            ?: ((snapshot.rawChainageMetres ?: snapshot.chainageMetres) * Chainage.MILLIMETRES_PER_METRE)
        val ch = Chainage.fromMillimetres(preciseMm)
        val rawCh = Chainage.fromMillimetres(rawPreciseMm)
        lastValidChainage = ch
        lastValidRawChainage = rawCh
        lastValidPreciseMm = preciseMm
        lastValidRawPreciseMm = rawPreciseMm
        isPersistedColdSeed = true
        lastCalibrationOffsetMm = preciseMm - rawPreciseMm
        lastChainageSource = runCatching { ChainageSource.valueOf(snapshot.sourceName) }
            .getOrDefault(ChainageSource.KMZ)
        smoothedMillimetres = preciseMm.toDouble()
        lastAcceptedAutoFixTimeMs = snapshot.timestampMs
        if (manualSideOverride == null && snapshot.detectedSide.isNotBlank()) {
            currentDetectedSide = snapshot.detectedSide
            hasInitialSide = true
        }
    }

    @Synchronized
    fun resetManualProgressionSession() {
        lastManualSessionKey = null
        stableContinuousMillimetres = null
        lastReliableManualMillimetres = null
        lastAcceptedGpsPoint = null
        lastAcceptedGpsTimeMs = 0L
        lastAcceptedAlignedRawMillimetres = null
        lastAcceptedDistAlongMetres = null
        lastAcceptedAlignmentName = null
        offRouteRefUnitEast = null
        offRouteRefUnitNorth = null
        consecutiveSpikeCount = 0
        lastSpikeCandidatePoint = null
        pendingDynJumpRawMetres = null
        pendingDynJumpFixTimeMs = 0L
        pendingDynJumpCount = 0
        manualRecentStepSign = 0
        manualConsecutiveSameSignSteps = 0
    }

    private fun resetDirectionAndManualTracking() {
        confirmedTravelDirection = TravelChainageDirection.UNKNOWN
        lastMovingDirectionSign = 1
        pendingDirectionSign = 0
        pendingDirectionSamples = 0
        pendingDirectionAccumMetres = 0.0
        initialDirectionSign = 0
        initialDirectionAccumMetres = 0.0
        stationaryAnchorMm = null
        recentStepSign = 0
        consecutiveSameSignSteps = 0
        resetManualProgressionSession()
    }

    @Synchronized
    fun setManualSide(side: String) {
        manualSideOverride = side
        currentDetectedSide = side
    }

    @Synchronized
    fun clearManualSide() {
        manualSideOverride = null
    }

    @Synchronized
    fun isManualOverride(): Boolean = manualSideOverride != null

    @Synchronized
    fun getCurrentSide(): String = manualSideOverride ?: currentDetectedSide

    @Synchronized
    fun getCurrentTravelDirection(): TravelChainageDirection = confirmedTravelDirection

    /**
     * Establishes a fresh manual calibration state from an explicit user chainage entry
     * (Apply / Calibrate / Recalibrate).
     */
    @Synchronized
    fun establishManualCalibration(
        enteredChainage: Chainage,
        mode: ManualChainageMode,
        currentAutoResult: ChainageMatchResult?,
        locationState: LocationState?,
        routeId: String?,
        nowMs: Long = System.currentTimeMillis(),
        enteredMillimetres: Long = enteredChainage.totalMillimetres
    ): ManualChainageCalibrationState {
        val formatted = Chainage.formatStandardFromMillimetres(enteredMillimetres)
        val effectiveSide = resolveSide(currentAutoResult)
        val hasReliableAnchorGps = mode == ManualChainageMode.DYNAMIC_CORRECTION &&
            isReliableAnchorFix(locationState, currentAutoResult, nowMs)

        val rawAlignedMm = if (hasReliableAnchorGps) {
            currentAutoResult?.effectiveRawPreciseMillimetres
                ?: currentAutoResult?.effectivePreciseMillimetres
        } else null
        val rawAlignedM = rawAlignedMm?.let { Chainage.millimetresToRoundedMetres(it) }
        val computedOffsetMm = if (rawAlignedMm != null) enteredMillimetres - rawAlignedMm else null
        val computedOffset = computedOffsetMm?.let { Chainage.millimetresToRoundedMetres(it) }

        resetManualProgressionSession()
        stableContinuousMillimetres = enteredMillimetres.toDouble()
        lastReliableManualMillimetres = enteredMillimetres
        if (locationState?.point != null && isValidPoint(locationState.point) &&
            locationState.accuracy <= MAX_TRACKING_GPS_ACCURACY_M
        ) {
            lastAcceptedGpsPoint = locationState.point
            lastAcceptedGpsTimeMs = if (locationState.lastFixTime > 0L) locationState.lastFixTime else nowMs
        }
        if (currentAutoResult != null && isReliableAlignmentMatch(currentAutoResult)) {
            lastAcceptedAlignedRawMillimetres = currentAutoResult.effectiveRawPreciseMillimetres
                ?: currentAutoResult.effectivePreciseMillimetres
            lastAcceptedDistAlongMetres = currentAutoResult.distanceAlongAlignmentMetres
            lastAcceptedAlignmentName = currentAutoResult.matchedAlignmentName
        }

        val state = ManualChainageCalibrationState(
            isActive = true,
            mode = mode,
            routeId = routeId,
            anchorChainageMetres = Chainage.millimetresToRoundedMetres(enteredMillimetres),
            anchorFormattedText = formatted,
            currentChainageMetres = Chainage.millimetresToRoundedMetres(enteredMillimetres),
            anchorRawAlignmentChainageMetres = rawAlignedM,
            anchorDistanceAlongMetres = if (hasReliableAnchorGps) currentAutoResult?.distanceAlongAlignmentMetres else null,
            anchorAlignmentName = if (hasReliableAnchorGps) currentAutoResult?.matchedAlignmentName else null,
            anchorCarriagewaySide = effectiveSide,
            anchorLatitude = locationState?.point?.latitude,
            anchorLongitude = locationState?.point?.longitude,
            anchorTimestampMs = nowMs,
            isDynamicAnchorCalibrated = hasReliableAnchorGps,
            travelDirection = confirmedTravelDirection,
            computedOffsetMetres = computedOffset,
            lastUpdatedTimestampMs = nowMs,
            currentChainageMillimetres = enteredMillimetres,
            anchorChainageMillimetres = enteredMillimetres,
            anchorRawAlignmentChainageMillimetres = rawAlignedMm,
            computedOffsetMillimetres = computedOffsetMm
        )
        lastManualSessionKey = buildSessionKey(state)
        return state
    }

    /**
     * Switches cleanly between [ManualChainageMode.CONTINUE_STABLE] and
     * [ManualChainageMode.DYNAMIC_CORRECTION] while strictly preserving the current
     * displayed chainage without unexpected jumps.
     */
    @Synchronized
    fun switchManualMode(
        currentCalibration: ManualChainageCalibrationState,
        targetMode: ManualChainageMode,
        currentAutoResult: ChainageMatchResult?,
        locationState: LocationState?,
        routeId: String?,
        nowMs: Long = System.currentTimeMillis()
    ): ManualChainageCalibrationState {
        if (!currentCalibration.isActive) {
            return currentCalibration.copy(mode = targetMode, lastUpdatedTimestampMs = nowMs)
        }
        if (currentCalibration.mode == targetMode) {
            return currentCalibration
        }

        val preservedMm = currentCalibration.effectiveCurrentMillimetres
            ?: lastReliableManualMillimetres
            ?: currentAutoResult?.effectivePreciseMillimetres
            ?: 0L
        val preservedChainage = Chainage.fromMillimetres(preservedMm)

        return if (targetMode == ManualChainageMode.DYNAMIC_CORRECTION) {
            establishManualCalibration(
                enteredChainage = preservedChainage,
                mode = ManualChainageMode.DYNAMIC_CORRECTION,
                currentAutoResult = currentAutoResult,
                locationState = locationState,
                routeId = routeId ?: currentCalibration.routeId,
                nowMs = nowMs,
                enteredMillimetres = preservedMm
            )
        } else {
            stableContinuousMillimetres = preservedMm.toDouble()
            lastReliableManualMillimetres = preservedMm
            if (locationState?.point != null && isValidPoint(locationState.point) &&
                locationState.accuracy <= MAX_TRACKING_GPS_ACCURACY_M
            ) {
                lastAcceptedGpsPoint = locationState.point
                lastAcceptedGpsTimeMs = if (locationState.lastFixTime > 0L) locationState.lastFixTime else nowMs
            }
            if (currentAutoResult != null && isReliableAlignmentMatch(currentAutoResult)) {
                lastAcceptedAlignedRawMillimetres = currentAutoResult.effectiveRawPreciseMillimetres
                    ?: currentAutoResult.effectivePreciseMillimetres
                lastAcceptedDistAlongMetres = currentAutoResult.distanceAlongAlignmentMetres
                lastAcceptedAlignmentName = currentAutoResult.matchedAlignmentName
            }
            val preservedMetres = Chainage.millimetresToRoundedMetres(preservedMm)
            val switched = currentCalibration.copy(
                mode = ManualChainageMode.CONTINUE_STABLE,
                anchorChainageMetres = preservedMetres,
                anchorFormattedText = Chainage.formatStandardFromMillimetres(preservedMm),
                currentChainageMetres = preservedMetres,
                isDynamicAnchorCalibrated = false,
                computedOffsetMetres = null,
                anchorTimestampMs = nowMs,
                lastUpdatedTimestampMs = nowMs,
                currentChainageMillimetres = preservedMm,
                anchorChainageMillimetres = preservedMm,
                computedOffsetMillimetres = null
            )
            lastManualSessionKey = buildSessionKey(switched)
            switched
        }
    }

    /**
     * Processes automatic (KMZ / Custom Correction) match results with GPS accuracy protection,
     * adaptive smoothing, stationary jitter filtering, travel direction tracking, and side hysteresis.
     */
    @Synchronized
    fun processResult(
        rawResult: ChainageMatchResult,
        routeId: String?,
        nowMs: Long = 0L,
        speedMps: Float? = null
    ): ChainageMatchResult {
        if (routeId != currentRouteId) {
            currentRouteId = routeId
            reset()
        }

        // Preserve backwards compatibility if caller passes an explicit manual result directly
        if (rawResult.isManual) {
            val side = manualSideOverride ?: rawResult.detectedSide.ifBlank { currentDetectedSide }
            lastChainageSource = rawResult.source
            return rawResult.copy(
                detectedSide = side,
                travelDirection = if (rawResult.travelDirection != TravelChainageDirection.UNKNOWN) {
                    rawResult.travelDirection
                } else {
                    confirmedTravelDirection
                }
            )
        }

        val effectiveSide = if (manualSideOverride != null) {
            manualSideOverride!!
        } else {
            stabilizeSide(rawResult.detectedSide, rawResult.confidence)
        }

        if (rawResult.confidence == MatchConfidence.NO_MATCH || rawResult.chainage == null) {
            return rawResult.copy(
                detectedSide = effectiveSide,
                lastReliableChainage = lastValidChainage,
                travelDirection = confirmedTravelDirection
            )
        }

        val rawChainage = rawResult.chainage
        val rawUncorrected = rawResult.rawUncorrectedChainage ?: rawChainage
        val rawPreciseMm = rawResult.effectivePreciseMillimetres ?: rawChainage.totalMillimetres
        val rawUncorrectedMm = rawResult.effectiveRawPreciseMillimetres ?: rawUncorrected.totalMillimetres
        val projPt = rawResult.projectedPoint
        val bypassColdSeed = isPersistedColdSeed &&
            !rawResult.isUncertain &&
            rawResult.confidence != MatchConfidence.NO_MATCH &&
            rawResult.gpsAccuracy.isFinite() &&
            rawResult.gpsAccuracy in 0f..MAX_TRACKING_GPS_ACCURACY_M

        // Stale fix age guard when caller provides wall-clock reference timestamp
        if (nowMs > 0L && rawResult.timestamp > 0L && (nowMs - rawResult.timestamp) > MAX_GPS_FIX_AGE_MS) {
            return rawResult.copy(
                chainage = lastValidChainage ?: rawChainage,
                preciseChainageMillimetres = lastValidPreciseMm ?: rawPreciseMm,
                rawUncorrectedChainage = lastValidRawChainage ?: rawUncorrected,
                rawPreciseChainageMillimetres = lastValidRawPreciseMm ?: rawUncorrectedMm,
                confidence = MatchConfidence.LOW,
                isUncertain = true,
                detectedSide = effectiveSide,
                source = if (lastValidChainage != null) (lastChainageSource ?: rawResult.source) else rawResult.source,
                lastReliableChainage = lastValidChainage,
                travelDirection = confirmedTravelDirection
            )
        }

        // Strict monotonic fix timestamp guard: older delayed callbacks must never regress chainage
        if (rawResult.timestamp > 0L &&
            lastAcceptedAutoFixTimeMs > 0L &&
            rawResult.timestamp + 500L < lastAcceptedAutoFixTimeMs &&
            lastValidChainage != null
        ) {
            return rawResult.copy(
                chainage = lastValidChainage,
                preciseChainageMillimetres = lastValidPreciseMm ?: lastValidChainage!!.totalMillimetres,
                rawUncorrectedChainage = lastValidRawChainage ?: rawUncorrected,
                rawPreciseChainageMillimetres = lastValidRawPreciseMm ?: rawUncorrectedMm,
                confidence = MatchConfidence.LOW,
                isUncertain = true,
                detectedSide = effectiveSide,
                source = lastChainageSource ?: rawResult.source,
                lastReliableChainage = lastValidChainage,
                travelDirection = confirmedTravelDirection
            )
        }

        // Poor GPS accuracy gate: reject severely degraded GPS cleanly (even on first fix) without polluting baseline
        val isPoorGpsAccuracy = !rawResult.gpsAccuracy.isFinite() ||
            rawResult.gpsAccuracy < 0f ||
            rawResult.gpsAccuracy > MAX_TRACKING_GPS_ACCURACY_M
        if (isPoorGpsAccuracy) {
            return if (lastValidChainage != null) {
                rawResult.copy(
                    chainage = lastValidChainage,
                    preciseChainageMillimetres = lastValidPreciseMm ?: lastValidChainage!!.totalMillimetres,
                    rawUncorrectedChainage = lastValidRawChainage ?: rawUncorrected,
                    rawPreciseChainageMillimetres = lastValidRawPreciseMm ?: rawUncorrectedMm,
                    confidence = MatchConfidence.LOW,
                    isUncertain = true,
                    detectedSide = effectiveSide,
                    source = lastChainageSource ?: rawResult.source,
                    lastReliableChainage = lastValidChainage,
                    travelDirection = confirmedTravelDirection
                )
            } else {
                rawResult.copy(
                    chainage = rawUncorrected,
                    rawUncorrectedChainage = rawUncorrected,
                    preciseChainageMillimetres = rawUncorrectedMm,
                    rawPreciseChainageMillimetres = rawUncorrectedMm,
                    confidence = MatchConfidence.LOW,
                    isUncertain = true,
                    detectedSide = effectiveSide,
                    source = ChainageSource.KMZ,
                    manualCalibrationOffsetMetres = 0L,
                    lastReliableChainage = null,
                    travelDirection = confirmedTravelDirection
                )
            }
        }

        // Independent raw-chainage jump guard: prevents calibrated/uncalibrated chainage from dropping
        // (e.g. 171+000 -> 130+000) even if ChainageMatcher was called with previousResult = null.
        // Bypassed once on a cold-start persisted seed so opening at a different KM snaps immediately.
        val prevRawCh = lastValidRawChainage
        val prevRawMm = lastValidRawPreciseMm
        if (!bypassColdSeed && !rawResult.isUncertain && prevRawCh != null && lastValidChainage != null) {
            val rawJump = abs(rawUncorrected.metres - prevRawCh.metres)
            val elapsedMs = if (lastAcceptedAutoFixTimeMs > 0L && rawResult.timestamp > 0L) {
                (rawResult.timestamp - lastAcceptedAutoFixTimeMs).coerceAtLeast(0L)
            } else 0L
            val dtSec = elapsedMs / 1000.0
            val maxPlausibleRawJump = maxOf(250.0, dtSec * 85.0 + 150.0)
            val isImplausibleRawDropOrJump = rawJump > maxPlausibleRawJump ||
                (elapsedMs > 0L && dtSec <= 6.0 && rawJump > maxOf(250.0, dtSec * 55.0 + 100.0))

            if (isImplausibleRawDropOrJump) {
                val candTime = if (rawResult.timestamp > 0L) rawResult.timestamp else System.currentTimeMillis()
                val sameCandTime = pendingAutoJumpRawMetres != null && candTime == pendingAutoJumpFixTimeMs
                val candDeltaMs = if (pendingAutoJumpRawMetres != null) candTime - pendingAutoJumpFixTimeMs else -1L
                val candMaxStep = maxOf(120L, ((candDeltaMs.coerceAtLeast(0L) / 1000.0) * 55.0 + 60.0).roundToLong())
                val matchesPending = !sameCandTime &&
                    pendingAutoJumpRawMetres != null &&
                    candDeltaMs in 1L..15_000L &&
                    abs(rawUncorrected.metres - pendingAutoJumpRawMetres!!) <= candMaxStep &&
                    rawResult.gpsAccuracy <= 25.0f

                val nextCount = when {
                    sameCandTime -> pendingAutoJumpCount
                    matchesPending -> pendingAutoJumpCount + 1
                    rawResult.gpsAccuracy <= 25.0f -> 1
                    else -> 0
                }
                if (nextCount < 3) {
                    if (!sameCandTime) {
                        pendingAutoJumpRawMetres = if (nextCount > 0) rawUncorrected.metres else null
                        pendingAutoJumpFixTimeMs = if (nextCount > 0) candTime else 0L
                        pendingAutoJumpCount = nextCount
                    }
                    return rawResult.copy(
                        chainage = lastValidChainage,
                        preciseChainageMillimetres = lastValidPreciseMm ?: lastValidChainage!!.totalMillimetres,
                        rawUncorrectedChainage = prevRawCh,
                        rawPreciseChainageMillimetres = prevRawMm ?: prevRawCh.totalMillimetres,
                        confidence = MatchConfidence.LOW,
                        isUncertain = true,
                        detectedSide = effectiveSide,
                        source = lastChainageSource ?: rawResult.source,
                        lastReliableChainage = lastValidChainage,
                        travelDirection = confirmedTravelDirection
                    )
                }
                pendingAutoJumpRawMetres = null
                pendingAutoJumpFixTimeMs = 0L
                pendingAutoJumpCount = 0
            } else {
                pendingAutoJumpRawMetres = null
                pendingAutoJumpFixTimeMs = 0L
                pendingAutoJumpCount = 0
            }
        } else if (!rawResult.isUncertain) {
            pendingAutoJumpRawMetres = null
            pendingAutoJumpFixTimeMs = 0L
            pendingAutoJumpCount = 0
        }

        val prevOffsetMm = lastCalibrationOffsetMm
        val currOffsetMm = rawPreciseMm - rawUncorrectedMm
        val calibrationStatusChanged = lastCalibrationStatus != null &&
            rawResult.calibrationValidationStatus != null &&
            lastCalibrationStatus != rawResult.calibrationValidationStatus
        val currCalRefMm = rawResult.calibrationReferenceMillimetres
            ?: rawResult.manualCalibrationAnchorMetres?.times(Chainage.MILLIMETRES_PER_METRE)
        val calibrationAnchorChanged = lastCalibrationAnchorMm != null &&
            currCalRefMm != null &&
            lastCalibrationAnchorMm != currCalRefMm
        val calibrationChanged = !rawResult.isUncertain && (
            bypassColdSeed ||
                (lastChainageSource != null && lastChainageSource != rawResult.source) ||
                (prevOffsetMm != null && currOffsetMm != prevOffsetMm) ||
                calibrationStatusChanged ||
                calibrationAnchorChanged
            )

        if (calibrationChanged) {
            if (!bypassColdSeed && prevRawMm != null) {
                val rawDeltaM = (rawUncorrectedMm - prevRawMm) / 1000.0
                if (abs(rawDeltaM) >= 0.05) {
                    updateTravelDirection(rawDeltaM, rawResult.gpsAccuracy)
                }
            }
            isPersistedColdSeed = false
            lastValidChainage = rawChainage
            lastValidRawChainage = rawUncorrected
            lastValidPreciseMm = rawPreciseMm
            lastValidRawPreciseMm = rawUncorrectedMm
            stationaryAnchorMm = rawPreciseMm
            recentStepSign = 0
            consecutiveSameSignSteps = 0
            lastCalibrationOffsetMm = currOffsetMm
            lastCalibrationStatus = rawResult.calibrationValidationStatus
            lastCalibrationAnchorMm = currCalRefMm
            lastChainageSource = rawResult.source
            lastProjectedPoint = projPt
            smoothedMillimetres = rawPreciseMm.toDouble()
            if (rawResult.timestamp > 0L) {
                lastAcceptedAutoFixTimeMs = rawResult.timestamp
            }
            return rawResult.copy(
                chainage = rawChainage,
                preciseChainageMillimetres = rawPreciseMm,
                rawUncorrectedChainage = rawUncorrected,
                rawPreciseChainageMillimetres = rawUncorrectedMm,
                detectedSide = effectiveSide,
                lastReliableChainage = rawChainage,
                travelDirection = confirmedTravelDirection
            )
        }

        val smoothedPreciseMm: Long
        val smoothedChainage: Chainage
        val lastMm = lastValidPreciseMm
        val lastCh = lastValidChainage
        val lastProj = lastProjectedPoint

        if (rawResult.isUncertain && lastCh != null && lastMm != null) {
            smoothedPreciseMm = lastMm
            smoothedChainage = lastCh
        } else if (lastProj != null && lastCh != null && lastMm != null && projPt != null) {
            val movedDist = GeoUtils.distanceMetres(projPt, lastProj)
            val deltaMm = rawPreciseMm - lastMm
            val deltaMetresDouble = deltaMm / 1000.0
            val stepSign = when {
                deltaMm > 0L -> 1
                deltaMm < 0L -> -1
                else -> 0
            }

            // Track directional consistency across fixes to distinguish genuine slow walking (~1 km/h)
            // from random back-and-forth GPS oscillation while standing still.
            val anchorMm = stationaryAnchorMm ?: lastMm
            val netFromAnchorMm = abs(rawPreciseMm - anchorMm)
            val isSignReversal = stepSign != 0 && recentStepSign != 0 && stepSign != recentStepSign
            if (stepSign != 0) {
                if (stepSign == recentStepSign) {
                    consecutiveSameSignSteps = (consecutiveSameSignSteps + 1).coerceAtMost(20)
                } else {
                    recentStepSign = stepSign
                    consecutiveSameSignSteps = 1
                }
            }

            val validSpeed = speedMps?.takeIf { it.isFinite() && it >= 0f }
            val isActivelyMovingBySpeed = validSpeed != null && validSpeed >= WALKING_ACTIVE_SPEED_MPS
            val isSensorStationary = validSpeed != null && validSpeed < STATIONARY_SENSOR_SPEED_MPS
            val adaptiveDriftRadiusMm = if (rawResult.gpsAccuracy > 5.0f) {
                minOf(3_500L, (rawResult.gpsAccuracy * 250.0).roundToLong())
            } else {
                0L
            }

            // Consistent unidirectional progression (>= 0.6 m over >= 2 consecutive same-sign fixes, or
            // already established >= 3 consecutive same-sign fixes moving >= 0.15 m) is genuine slow walking
            // (~1-5 km/h), NEVER stationary drift — even when Android reports speed=0.0f.
            val isConsistentSlowWalking =
                (consecutiveSameSignSteps >= 2 && netFromAnchorMm >= 600L) ||
                    (consecutiveSameSignSteps >= 3 && abs(deltaMm) >= 150L)

            // Stationary GPS drift suppression applies ONLY under noisy GPS (> 5.0 m) when not moving:
            // - Never suppresses clean/high-precision fixes (<= 5.0 m), preserving +0.001 m / -0.001 m & 1 km/h walking.
            // - Never suppresses genuine slow walking once fixes progress consistently or exceed drift envelope.
            val isNoisyStationaryDrift = rawResult.gpsAccuracy > 5.0f &&
                !isActivelyMovingBySpeed &&
                !isConsistentSlowWalking &&
                netFromAnchorMm < adaptiveDriftRadiusMm &&
                (isSensorStationary || (isSignReversal && consecutiveSameSignSteps < 2))

            if (movedDist < 0.0005 && abs(deltaMm) == 0L) {
                // Exact duplicate point / zero movement along alignment: hold sub-mm precision without drift
                smoothedPreciseMm = lastMm
                smoothedChainage = lastCh
                if (confirmedTravelDirection != TravelChainageDirection.UNKNOWN) {
                    confirmedTravelDirection = TravelChainageDirection.STATIONARY
                }
            } else if (isNoisyStationaryDrift) {
                // Oscillating GPS drift around fixed spot under noisy GPS accuracy: hold stable anchor without bounce
                smoothedPreciseMm = lastMm
                smoothedChainage = lastCh
                if (confirmedTravelDirection != TravelChainageDirection.UNKNOWN) {
                    confirmedTravelDirection = TravelChainageDirection.STATIONARY
                }
            } else if (abs(deltaMm) >= SNAP_THRESHOLD_METRES * Chainage.MILLIMETRES_PER_METRE ||
                rawResult.gpsAccuracy in 0.0f..10.0f ||
                consecutiveSameSignSteps >= 2 ||
                isActivelyMovingBySpeed
            ) {
                // All-speed genuine movement (1 km/h slow walking -> high-speed highway, and ±0.001 m sub-mm steps):
                // reflect exact route-geometry projection with zero minimum-speed blocking or dead-zone lag.
                smoothedMillimetres = rawPreciseMm.toDouble()
                smoothedPreciseMm = rawPreciseMm
                smoothedChainage = Chainage.fromMillimetres(smoothedPreciseMm)
                lastChainageDelta = Chainage.millimetresToRoundedMetres(deltaMm)
                lastProjectedPoint = projPt
                stationaryAnchorMm = smoothedPreciseMm
                updateTravelDirection(deltaMetresDouble, rawResult.gpsAccuracy)
            } else {
                // Adaptive mild EMA smoothing in native millimetres for single moderate/weak GPS steps (10m..35m)
                val alpha = when {
                    rawResult.gpsAccuracy <= 15.0f -> EMA_ALPHA_HIGH_ACCURACY
                    rawResult.gpsAccuracy <= 25.0f -> EMA_ALPHA_MODERATE
                    else -> EMA_ALPHA_WEAK
                }
                val prevSmoothMm = smoothedMillimetres ?: lastMm.toDouble()
                val nextSmoothMm = alpha * rawPreciseMm.toDouble() + (1.0 - alpha) * prevSmoothMm
                smoothedMillimetres = nextSmoothMm
                smoothedPreciseMm = nextSmoothMm.roundToLong().coerceAtLeast(0L)
                smoothedChainage = Chainage.fromMillimetres(smoothedPreciseMm)
                lastChainageDelta = smoothedChainage.metres - lastCh.metres
                lastProjectedPoint = projPt
                stationaryAnchorMm = smoothedPreciseMm
                updateTravelDirection((smoothedPreciseMm - lastMm) / 1000.0, rawResult.gpsAccuracy)
            }
        } else {
            smoothedPreciseMm = rawPreciseMm
            smoothedChainage = Chainage.fromMillimetres(smoothedPreciseMm)
            smoothedMillimetres = smoothedPreciseMm.toDouble()
            lastProjectedPoint = projPt
            stationaryAnchorMm = smoothedPreciseMm
        }

        if (!rawResult.isUncertain) {
            isPersistedColdSeed = false
        }
        lastValidChainage = smoothedChainage
        lastValidRawChainage = rawUncorrected
        lastValidPreciseMm = smoothedPreciseMm
        lastValidRawPreciseMm = rawUncorrectedMm
        lastCalibrationOffsetMm = currOffsetMm
        lastCalibrationStatus = rawResult.calibrationValidationStatus
        lastCalibrationAnchorMm = currCalRefMm
        lastChainageSource = rawResult.source
        if (!rawResult.isUncertain && rawResult.timestamp > lastAcceptedAutoFixTimeMs) {
            lastAcceptedAutoFixTimeMs = rawResult.timestamp
        }

        return rawResult.copy(
            chainage = smoothedChainage,
            preciseChainageMillimetres = smoothedPreciseMm,
            rawUncorrectedChainage = rawUncorrected,
            rawPreciseChainageMillimetres = rawUncorrectedMm,
            detectedSide = effectiveSide,
            lastReliableChainage = lastValidChainage,
            travelDirection = confirmedTravelDirection
        )
    }

    /**
     * Centralized direction-aware resolution for active Manual Chainage
     * ([ManualChainageMode.CONTINUE_STABLE] or [ManualChainageMode.DYNAMIC_CORRECTION]).
     *
     * Reuses the already-computed [autoResult] from [ChainageMatcher] + [SmartDirectionManager]
     * without duplicating matching logic.
     */
    @Synchronized
    fun processWithManualCalibration(
        autoResult: ChainageMatchResult,
        locationState: LocationState?,
        routeData: RouteData?,
        calibration: ManualChainageCalibrationState,
        nowMs: Long = System.currentTimeMillis()
    ): ManualCalibrationResolution {
        if (!calibration.isActive || calibration.effectiveCurrentMillimetres == null) {
            return ManualCalibrationResolution(
                matchResult = autoResult,
                updatedCalibration = calibration,
                calibrationChangedSignificantly = false
            )
        }

        // Sync session baseline if restored from persistence or re-anchored externally
        val sessionKey = buildSessionKey(calibration)
        if (lastManualSessionKey != sessionKey) {
            lastManualSessionKey = sessionKey
            val startMm = calibration.effectiveCurrentMillimetres!!
            stableContinuousMillimetres = startMm.toDouble()
            lastReliableManualMillimetres = startMm
            confirmedTravelDirection = calibration.travelDirection
            if (calibration.travelDirection == TravelChainageDirection.REVERSE) {
                lastMovingDirectionSign = -1
            } else if (calibration.travelDirection == TravelChainageDirection.FORWARD) {
                lastMovingDirectionSign = 1
            }
            lastAcceptedGpsPoint = if (calibration.anchorLatitude != null && calibration.anchorLongitude != null) {
                GeoPoint(calibration.anchorLatitude, calibration.anchorLongitude)
            } else {
                locationState?.point?.takeIf { isValidPoint(it) }
            }
            lastAcceptedGpsTimeMs = calibration.lastUpdatedTimestampMs.takeIf { it > 0L }
                ?: locationState?.lastFixTime?.takeIf { it > 0L }
                ?: nowMs
            lastAcceptedAlignedRawMillimetres = calibration.effectiveAnchorRawMillimetres
                ?: autoResult.takeIf { isReliableAlignmentMatch(it) }?.let { it.effectiveRawPreciseMillimetres ?: it.effectivePreciseMillimetres }
            lastAcceptedDistAlongMetres = calibration.anchorDistanceAlongMetres
                ?: autoResult.distanceAlongAlignmentMetres.takeIf { isReliableAlignmentMatch(autoResult) }
            lastAcceptedAlignmentName = calibration.anchorAlignmentName
                ?: autoResult.matchedAlignmentName.takeIf { it.isNotBlank() }
            consecutiveSpikeCount = 0
            lastSpikeCandidatePoint = null
        }

        val effectiveSide = resolveSide(autoResult)
        val anchorMm = calibration.effectiveAnchorMillimetres ?: calibration.effectiveCurrentMillimetres!!
        val anchorMetres = Chainage.millimetresToRoundedMetres(anchorMm)
        val previousMm = lastReliableManualMillimetres ?: calibration.effectiveCurrentMillimetres!!
        val gpsPoint = locationState?.point
        val fixTimeMs = locationState?.lastFixTime?.takeIf { it > 0L } ?: nowMs
        val gpsReliableForTracking = isReliableTrackingFix(locationState, nowMs)

        // 1. Reject missing / invalid / stale / severely poor-accuracy GPS cleanly: hold last reliable chainage!
        if (!gpsReliableForTracking || gpsPoint == null) {
            val heldChainage = Chainage.fromMillimetres(previousMm)
            val heldFormatted = Chainage.formatStandardFromMillimetres(previousMm)
            val isPendingDynamic = calibration.mode == ManualChainageMode.DYNAMIC_CORRECTION &&
                !calibration.isDynamicAnchorCalibrated
            val heldStatus = when {
                isPendingDynamic -> "Dynamic Calibration: Waiting for reliable GPS"
                calibration.mode == ManualChainageMode.CONTINUE_STABLE ->
                    "Stable Chainage Retained ($heldFormatted, GPS weak)"
                else -> "Dynamic Chainage Retained ($heldFormatted, GPS weak)"
            }
            val result = autoResult.copy(
                chainage = heldChainage,
                preciseChainageMillimetres = previousMm,
                customChainageText = heldFormatted,
                confidence = if (isPendingDynamic) MatchConfidence.MEDIUM else MatchConfidence.HIGH,
                isManual = true,
                isUncertain = true,
                detectedSide = effectiveSide,
                source = ChainageSource.MANUAL,
                lastReliableChainage = heldChainage,
                rawUncorrectedChainage = autoResult.rawUncorrectedChainage ?: autoResult.chainage,
                rawPreciseChainageMillimetres = autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres,
                statusMessage = heldStatus,
                manualChainageMode = calibration.mode,
                travelDirection = confirmedTravelDirection,
                manualCalibrationAnchorMetres = anchorMetres,
                manualCalibrationOffsetMetres = calibration.computedOffsetMetres,
                isManualCalibrationPendingGps = isPendingDynamic
            )
            return ManualCalibrationResolution(result, calibration, false)
        }

        // 2. Implausible GPS jump spike rejection (without ever freezing permanently)
        val prevPt = lastAcceptedGpsPoint
        val elapsedMs = if (lastAcceptedGpsTimeMs > 0L) abs(fixTimeMs - lastAcceptedGpsTimeMs) else 0L
        val dtSec = elapsedMs / 1000.0
        val physicalMovedM = if (prevPt != null) GeoUtils.distanceMetres(prevPt, gpsPoint) else 0.0
        val isImplausibleSpike = prevPt != null && dtSec in 0.1..10.0 &&
            physicalMovedM > max(55.0, dtSec * MAX_PLAUSIBLE_SPEED_MPS + 30.0)

        if (isImplausibleSpike) {
            val consistentWithLastSpike = lastSpikeCandidatePoint?.let {
                GeoUtils.distanceMetres(it, gpsPoint) <= 35.0
            } ?: false
            if (consistentWithLastSpike) {
                consecutiveSpikeCount++
            } else {
                consecutiveSpikeCount = 1
                lastSpikeCandidatePoint = gpsPoint
            }
            if (consecutiveSpikeCount < 2) {
                val heldChainage = Chainage.fromMillimetres(previousMm)
                val heldFormatted = Chainage.formatStandardFromMillimetres(previousMm)
                val result = autoResult.copy(
                    chainage = heldChainage,
                    preciseChainageMillimetres = previousMm,
                    customChainageText = heldFormatted,
                    confidence = MatchConfidence.LOW,
                    isManual = true,
                    isUncertain = true,
                    detectedSide = effectiveSide,
                    source = ChainageSource.MANUAL,
                    lastReliableChainage = heldChainage,
                    rawUncorrectedChainage = autoResult.rawUncorrectedChainage ?: autoResult.chainage,
                    rawPreciseChainageMillimetres = autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres,
                    statusMessage = "GPS Jump Filtered (Holding $heldFormatted)",
                    manualChainageMode = calibration.mode,
                    travelDirection = confirmedTravelDirection,
                    manualCalibrationAnchorMetres = anchorMetres,
                    manualCalibrationOffsetMetres = calibration.computedOffsetMetres,
                    isManualCalibrationPendingGps = calibration.mode == ManualChainageMode.DYNAMIC_CORRECTION &&
                        !calibration.isDynamicAnchorCalibrated
                )
                return ManualCalibrationResolution(result, calibration, false)
            }
            consecutiveSpikeCount = 0
            lastSpikeCandidatePoint = null
        } else {
            consecutiveSpikeCount = 0
            lastSpikeCandidatePoint = null
        }

        // 3. Branch cleanly by active mode
        return when (calibration.mode) {
            ManualChainageMode.CONTINUE_STABLE -> processContinueStableMode(
                autoResult = autoResult,
                locationState = locationState,
                gpsPoint = gpsPoint,
                fixTimeMs = fixTimeMs,
                elapsedMs = elapsedMs,
                physicalMovedM = physicalMovedM,
                effectiveSide = effectiveSide,
                calibration = calibration,
                nowMs = nowMs
            )
            ManualChainageMode.DYNAMIC_CORRECTION -> processDynamicCorrectionMode(
                autoResult = autoResult,
                locationState = locationState,
                gpsPoint = gpsPoint,
                fixTimeMs = fixTimeMs,
                physicalMovedM = physicalMovedM,
                effectiveSide = effectiveSide,
                calibration = calibration,
                nowMs = nowMs
            )
        }
    }

    /**
     * MODE 1: Continue Stable Chainage.
     * - Starts from manually entered reference and progresses continuously via filtered signed delta.
     * - NEVER snaps to raw KMZ chainage or auto-recalibrates from GPS jumps.
     * - Forward movement increases chainage; reverse movement decreases chainage.
     */
    private fun processContinueStableMode(
        autoResult: ChainageMatchResult,
        locationState: LocationState,
        gpsPoint: GeoPoint,
        fixTimeMs: Long,
        elapsedMs: Long,
        physicalMovedM: Double,
        effectiveSide: String,
        calibration: ManualChainageCalibrationState,
        nowMs: Long
    ): ManualCalibrationResolution {
        val currentBaseMm = stableContinuousMillimetres
            ?: (calibration.effectiveCurrentMillimetres ?: 0L).toDouble()
        val alignedOk = isReliableAlignmentMatch(autoResult)
        val rawAlignedMm = if (alignedOk) (autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres) else null
        val distAlongM = if (alignedOk) autoResult.distanceAlongAlignmentMetres else null
        val alignName = if (alignedOk) autoResult.matchedAlignmentName else null

        val speedMps = locationState.speed
        val isStationaryFix = physicalMovedM < MANUAL_STATIONARY_DEADBAND_METRES &&
            (speedMps != null && speedMps < STATIONARY_SENSOR_SPEED_MPS)

        var signedDeltaMm = 0.0
        var acceptNewBaseline = true

        if (lastAcceptedGpsPoint == null) {
            signedDeltaMm = 0.0
        } else if (elapsedMs > MAX_SHORT_DROPOUT_BRIDGE_MS && physicalMovedM > 80.0) {
            signedDeltaMm = 0.0
        } else if (!isStationaryFix) {
            val prevAlignedRawMm = lastAcceptedAlignedRawMillimetres
            val prevDistAlong = lastAcceptedDistAlongMetres
            val sameAlignment = alignName != null && lastAcceptedAlignmentName != null &&
                alignName == lastAcceptedAlignmentName

            signedDeltaMm = when {
                alignedOk && rawAlignedMm != null && prevAlignedRawMm != null &&
                    (sameAlignment || abs(rawAlignedMm - prevAlignedRawMm) <= 120_000L) -> {
                    (rawAlignedMm - prevAlignedRawMm).toDouble()
                }
                alignedOk && distAlongM != null && prevDistAlong != null && sameAlignment -> {
                    val alignSign = if (autoResult.alignmentDirection.equals("DECREASING", ignoreCase = true)) -1.0 else 1.0
                    alignSign * (distAlongM - prevDistAlong) * Chainage.MILLIMETRES_PER_METRE
                }
                else -> computeOffRouteSignedDelta(lastAcceptedGpsPoint!!, gpsPoint, physicalMovedM) * Chainage.MILLIMETRES_PER_METRE
            }
        } else {
            acceptNewBaseline = false
            if (confirmedTravelDirection != TravelChainageDirection.UNKNOWN) {
                confirmedTravelDirection = TravelChainageDirection.STATIONARY
            }
        }

        val signedDeltaM = signedDeltaMm / Chainage.MILLIMETRES_PER_METRE
        if (abs(signedDeltaM) > 0.0) {
            updateTravelDirection(signedDeltaM, locationState.accuracy)
        }

        val updatedContinuousMm = (currentBaseMm + signedDeltaMm).coerceAtLeast(0.0)
        stableContinuousMillimetres = updatedContinuousMm
        val finalMm = updatedContinuousMm.roundToLong().coerceAtLeast(0L)
        val roundedMetres = Chainage.millimetresToRoundedMetres(finalMm)
        val prevDisplayedMm = lastReliableManualMillimetres ?: calibration.effectiveCurrentMillimetres ?: finalMm
        lastReliableManualMillimetres = finalMm

        if (acceptNewBaseline || lastAcceptedGpsPoint == null) {
            lastAcceptedGpsPoint = gpsPoint
            lastAcceptedGpsTimeMs = fixTimeMs
            if (alignedOk) {
                lastAcceptedAlignedRawMillimetres = rawAlignedMm
                lastAcceptedDistAlongMetres = distAlongM
                lastAcceptedAlignmentName = alignName
            }
        }

        val finalChainage = Chainage.fromMillimetres(finalMm)
        val formattedDisplay = Chainage.formatStandardFromMillimetres(finalMm)
        val updatedCalibration = calibration.copy(
            currentChainageMetres = roundedMetres,
            currentChainageMillimetres = finalMm,
            travelDirection = confirmedTravelDirection,
            lastUpdatedTimestampMs = nowMs
        )
        val changedSignificantly = abs(roundedMetres - (calibration.currentChainageMetres ?: roundedMetres)) >= 5L ||
            calibration.travelDirection != confirmedTravelDirection

        val dirTag = if (confirmedTravelDirection.arrow == "↑" || confirmedTravelDirection.arrow == "↓") {
            " ${confirmedTravelDirection.arrow}"
        } else ""
        val matchResult = autoResult.copy(
            chainage = finalChainage,
            preciseChainageMillimetres = finalMm,
            customChainageText = formattedDisplay,
            confidence = MatchConfidence.HIGH,
            isManual = true,
            isUncertain = false,
            detectedSide = effectiveSide,
            source = ChainageSource.MANUAL,
            lastReliableChainage = finalChainage,
            rawUncorrectedChainage = autoResult.rawUncorrectedChainage ?: autoResult.chainage,
            rawPreciseChainageMillimetres = autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres,
            statusMessage = "Stable Chainage ($formattedDisplay$dirTag)",
            manualChainageMode = ManualChainageMode.CONTINUE_STABLE,
            travelDirection = confirmedTravelDirection,
            manualCalibrationAnchorMetres = calibration.anchorChainageMetres ?: Chainage.millimetresToRoundedMetres(prevDisplayedMm),
            manualCalibrationOffsetMetres = null,
            isManualCalibrationPendingGps = false
        )

        return ManualCalibrationResolution(
            matchResult = matchResult,
            updatedCalibration = updatedCalibration,
            calibrationChangedSignificantly = changedSignificantly
        )
    }

    /**
     * MODE 2: Dynamic Chainage Correction.
     * - Anchors manually entered chainage ONCE to a reliable GPS alignment match.
     * - Computes calibrated chainage directly from the immutable anchor in millimetres:
     *     calibratedMm = anchorManualMm + (currentAlignedMm - anchorAlignedMm)
     * - NEVER adds the offset cumulatively across repeated GPS updates.
     */
    private fun processDynamicCorrectionMode(
        autoResult: ChainageMatchResult,
        locationState: LocationState,
        gpsPoint: GeoPoint,
        fixTimeMs: Long,
        physicalMovedM: Double,
        effectiveSide: String,
        calibration: ManualChainageCalibrationState,
        nowMs: Long
    ): ManualCalibrationResolution {
        val anchorMm = calibration.effectiveAnchorMillimetres ?: calibration.effectiveCurrentMillimetres ?: 0L
        val anchorMetres = Chainage.millimetresToRoundedMetres(anchorMm)
        val previousMm = lastReliableManualMillimetres ?: calibration.effectiveCurrentMillimetres ?: anchorMm
        val alignedOk = isReliableAlignmentMatch(autoResult)
        val rawAlignedMm = if (alignedOk) (autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres) else null

        var workingCal = calibration
        var anchorJustLocked = false

        // Step A: If Dynamic anchor is not yet calibrated, lock it ONCE on the first reliable aligned GPS fix
        if (!workingCal.isDynamicAnchorCalibrated) {
            if (isReliableAnchorFix(locationState, autoResult, nowMs) && rawAlignedMm != null) {
                val computedOffsetMm = anchorMm - rawAlignedMm
                val computedOffset = Chainage.millimetresToRoundedMetres(computedOffsetMm)
                val rawAlignedMetres = Chainage.millimetresToRoundedMetres(rawAlignedMm)
                workingCal = workingCal.copy(
                    anchorRawAlignmentChainageMetres = rawAlignedMetres,
                    anchorRawAlignmentChainageMillimetres = rawAlignedMm,
                    anchorDistanceAlongMetres = autoResult.distanceAlongAlignmentMetres,
                    anchorAlignmentName = autoResult.matchedAlignmentName,
                    anchorCarriagewaySide = effectiveSide,
                    anchorLatitude = gpsPoint.latitude,
                    anchorLongitude = gpsPoint.longitude,
                    anchorTimestampMs = fixTimeMs,
                    isDynamicAnchorCalibrated = true,
                    computedOffsetMetres = computedOffset,
                    computedOffsetMillimetres = computedOffsetMm,
                    currentChainageMetres = anchorMetres,
                    currentChainageMillimetres = anchorMm,
                    lastUpdatedTimestampMs = nowMs
                )
                lastManualSessionKey = buildSessionKey(workingCal)
                lastAcceptedGpsPoint = gpsPoint
                lastAcceptedGpsTimeMs = fixTimeMs
                lastAcceptedAlignedRawMillimetres = rawAlignedMm
                lastAcceptedDistAlongMetres = autoResult.distanceAlongAlignmentMetres
                lastAcceptedAlignmentName = autoResult.matchedAlignmentName
                lastReliableManualMillimetres = anchorMm
                anchorJustLocked = true
            } else {
                val held = Chainage.fromMillimetres(previousMm)
                val heldFmt = Chainage.formatStandardFromMillimetres(previousMm)
                val result = autoResult.copy(
                    chainage = held,
                    preciseChainageMillimetres = previousMm,
                    customChainageText = heldFmt,
                    confidence = MatchConfidence.MEDIUM,
                    isManual = true,
                    isUncertain = true,
                    detectedSide = effectiveSide,
                    source = ChainageSource.MANUAL,
                    lastReliableChainage = held,
                    rawUncorrectedChainage = autoResult.rawUncorrectedChainage ?: autoResult.chainage,
                    rawPreciseChainageMillimetres = autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres,
                    statusMessage = "Dynamic Calibration: Waiting for aligned GPS",
                    manualChainageMode = ManualChainageMode.DYNAMIC_CORRECTION,
                    travelDirection = confirmedTravelDirection,
                    manualCalibrationAnchorMetres = anchorMetres,
                    manualCalibrationOffsetMetres = null,
                    isManualCalibrationPendingGps = true
                )
                return ManualCalibrationResolution(result, workingCal, false)
            }
        }

        // Step B: If currently off-route or uncertain match, retain last reliable calibrated chainage cleanly
        if (!alignedOk || rawAlignedMm == null) {
            val held = Chainage.fromMillimetres(previousMm)
            val heldFmt = Chainage.formatStandardFromMillimetres(previousMm)
            val result = autoResult.copy(
                chainage = held,
                preciseChainageMillimetres = previousMm,
                customChainageText = heldFmt,
                confidence = MatchConfidence.LOW,
                isManual = true,
                isUncertain = true,
                detectedSide = effectiveSide,
                source = ChainageSource.MANUAL,
                lastReliableChainage = held,
                rawUncorrectedChainage = autoResult.rawUncorrectedChainage ?: autoResult.chainage,
                rawPreciseChainageMillimetres = autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres,
                statusMessage = "Dynamic Chainage Retained ($heldFmt, off-alignment)",
                manualChainageMode = ManualChainageMode.DYNAMIC_CORRECTION,
                travelDirection = confirmedTravelDirection,
                manualCalibrationAnchorMetres = anchorMetres,
                manualCalibrationOffsetMetres = workingCal.computedOffsetMetres,
                isManualCalibrationPendingGps = false
            )
            return ManualCalibrationResolution(result, workingCal, anchorJustLocked)
        }

        // Step B2: Reject implausible raw-alignment drops/jumps (e.g. 171+000 -> 130+000) before applying offset math
        val prevAlignedMm = lastAcceptedAlignedRawMillimetres
        if (!anchorJustLocked && prevAlignedMm != null) {
            val rawAlignedDeltaM = abs(rawAlignedMm - prevAlignedMm) / 1000.0
            val dynElapsedMs = if (lastAcceptedGpsTimeMs > 0L) abs(fixTimeMs - lastAcceptedGpsTimeMs) else 0L
            val dynDtSec = dynElapsedMs / 1000.0
            val maxAllowedRawDelta = maxOf(250.0, maxOf(physicalMovedM * 2.5, dynDtSec * 85.0 + 150.0))
            val rawAlignedMetres = Chainage.millimetresToRoundedMetres(rawAlignedMm)
            if (rawAlignedDeltaM > maxAllowedRawDelta) {
                val candDeltaMs = if (pendingDynJumpRawMetres != null) fixTimeMs - pendingDynJumpFixTimeMs else -1L
                val sameTime = pendingDynJumpRawMetres != null && fixTimeMs == pendingDynJumpFixTimeMs
                val candStepM = maxOf(120L, ((candDeltaMs.coerceAtLeast(0L) / 1000.0) * 55.0 + 60.0).roundToLong())
                val matchesPending = !sameTime &&
                    pendingDynJumpRawMetres != null &&
                    candDeltaMs in 1L..15_000L &&
                    abs(rawAlignedMetres - pendingDynJumpRawMetres!!) <= candStepM &&
                    locationState.accuracy <= 25.0f

                val nextCount = when {
                    sameTime -> pendingDynJumpCount
                    matchesPending -> pendingDynJumpCount + 1
                    locationState.accuracy <= 25.0f -> 1
                    else -> 0
                }
                if (nextCount < 3) {
                    if (!sameTime) {
                        pendingDynJumpRawMetres = if (nextCount > 0) rawAlignedMetres else null
                        pendingDynJumpFixTimeMs = if (nextCount > 0) fixTimeMs else 0L
                        pendingDynJumpCount = nextCount
                    }
                    val held = Chainage.fromMillimetres(previousMm)
                    val heldFmt = Chainage.formatStandardFromMillimetres(previousMm)
                    val result = autoResult.copy(
                        chainage = held,
                        preciseChainageMillimetres = previousMm,
                        customChainageText = heldFmt,
                        confidence = MatchConfidence.LOW,
                        isManual = true,
                        isUncertain = true,
                        detectedSide = effectiveSide,
                        source = ChainageSource.MANUAL,
                        lastReliableChainage = held,
                        rawUncorrectedChainage = Chainage.fromMillimetres(prevAlignedMm),
                        rawPreciseChainageMillimetres = prevAlignedMm,
                        statusMessage = "Alignment Jump Filtered (Holding $heldFmt)",
                        manualChainageMode = ManualChainageMode.DYNAMIC_CORRECTION,
                        travelDirection = confirmedTravelDirection,
                        manualCalibrationAnchorMetres = anchorMetres,
                        manualCalibrationOffsetMetres = workingCal.computedOffsetMetres,
                        isManualCalibrationPendingGps = false
                    )
                    return ManualCalibrationResolution(result, workingCal, false)
                }
                pendingDynJumpRawMetres = null
                pendingDynJumpFixTimeMs = 0L
                pendingDynJumpCount = 0
            } else {
                pendingDynJumpRawMetres = null
                pendingDynJumpFixTimeMs = 0L
                pendingDynJumpCount = 0
            }
        }

        // Step C: Direct NON-CUMULATIVE dynamic calculation from the immutable anchor in millimetres
        val anchorRawMm = workingCal.effectiveAnchorRawMillimetres
        val anchorDistAlong = workingCal.anchorDistanceAlongMetres
        val rawCalibratedMm: Long = when {
            anchorRawMm != null -> (anchorMm + (rawAlignedMm - anchorRawMm)).coerceAtLeast(0L)
            anchorDistAlong != null -> {
                val alignSign = if (autoResult.alignmentDirection.equals("DECREASING", ignoreCase = true)) -1.0 else 1.0
                val deltaMm = Chainage.metresToMillimetres(alignSign * (autoResult.distanceAlongAlignmentMetres - anchorDistAlong))
                (anchorMm + deltaMm).coerceAtLeast(0L)
            }
            else -> anchorMm
        }

        // Step D: Stationary anti-jitter deadband & multi-sample direction detection (supports slow walking >= 1 km/h)
        val dynDeltaMm = rawCalibratedMm - previousMm
        val dynStepSign = when {
            dynDeltaMm > 0L -> 1
            dynDeltaMm < 0L -> -1
            else -> 0
        }
        if (dynStepSign != 0) {
            if (dynStepSign == manualRecentStepSign) {
                manualConsecutiveSameSignSteps = (manualConsecutiveSameSignSteps + 1).coerceAtMost(20)
            } else {
                manualRecentStepSign = dynStepSign
                manualConsecutiveSameSignSteps = 1
            }
        }
        val isConsistentManualWalking = manualConsecutiveSameSignSteps >= 2 && abs(dynDeltaMm) >= 250L
        val speedMps = locationState.speed
        val isStationaryJitter = !anchorJustLocked &&
            !isConsistentManualWalking &&
            physicalMovedM < MANUAL_STATIONARY_DEADBAND_METRES &&
            abs(dynDeltaMm) <= 1_500L &&
            (speedMps != null && speedMps < STATIONARY_SENSOR_SPEED_MPS)

        val finalMm: Long
        if (isStationaryJitter) {
            finalMm = previousMm
            if (confirmedTravelDirection != TravelChainageDirection.UNKNOWN) {
                confirmedTravelDirection = TravelChainageDirection.STATIONARY
            }
        } else {
            val prevAlignedForDir = lastAcceptedAlignedRawMillimetres
            if (!anchorJustLocked && prevAlignedForDir != null) {
                val stepDeltaM = (rawAlignedMm - prevAlignedForDir) / 1000.0
                if (abs(stepDeltaM) > 0.0) {
                    updateTravelDirection(stepDeltaM, locationState.accuracy)
                }
            }
            finalMm = rawCalibratedMm
            lastAcceptedGpsPoint = gpsPoint
            lastAcceptedGpsTimeMs = fixTimeMs
            lastAcceptedAlignedRawMillimetres = rawAlignedMm
            lastAcceptedDistAlongMetres = autoResult.distanceAlongAlignmentMetres
            lastAcceptedAlignmentName = autoResult.matchedAlignmentName
        }

        lastReliableManualMillimetres = finalMm
        val finalMetres = Chainage.millimetresToRoundedMetres(finalMm)
        val finalChainage = Chainage.fromMillimetres(finalMm)
        val formattedDisplay = Chainage.formatStandardFromMillimetres(finalMm)
        val updatedCalibration = workingCal.copy(
            currentChainageMetres = finalMetres,
            currentChainageMillimetres = finalMm,
            travelDirection = confirmedTravelDirection,
            lastUpdatedTimestampMs = nowMs
        )
        val changedSignificantly = anchorJustLocked ||
            abs(finalMetres - (calibration.currentChainageMetres ?: finalMetres)) >= 5L ||
            calibration.travelDirection != confirmedTravelDirection

        val offsetBadge = updatedCalibration.formattedOffsetBadge?.let { " $it" }.orEmpty()
        val dirArrow = if (confirmedTravelDirection.arrow == "↑" || confirmedTravelDirection.arrow == "↓") {
            " ${confirmedTravelDirection.arrow}"
        } else ""
        val matchResult = autoResult.copy(
            chainage = finalChainage,
            preciseChainageMillimetres = finalMm,
            customChainageText = formattedDisplay,
            confidence = autoResult.confidence.coerceAtLeast(MatchConfidence.MEDIUM),
            isManual = true,
            isUncertain = false,
            detectedSide = effectiveSide,
            source = ChainageSource.MANUAL,
            lastReliableChainage = finalChainage,
            rawUncorrectedChainage = Chainage.fromMillimetres(rawAlignedMm),
            rawPreciseChainageMillimetres = rawAlignedMm,
            correctionPointInfo = "Dynamic Cal Ref ${Chainage.formatStandardFromMillimetres(anchorMm)}$offsetBadge",
            statusMessage = "Dynamic Calibrated ($formattedDisplay$offsetBadge$dirArrow)",
            manualChainageMode = ManualChainageMode.DYNAMIC_CORRECTION,
            travelDirection = confirmedTravelDirection,
            manualCalibrationAnchorMetres = anchorMetres,
            manualCalibrationOffsetMetres = updatedCalibration.computedOffsetMetres,
            calibrationReferenceMillimetres = anchorMm,
            isManualCalibrationPendingGps = false
        )

        return ManualCalibrationResolution(
            matchResult = matchResult,
            updatedCalibration = updatedCalibration,
            calibrationChangedSignificantly = changedSignificantly
        )
    }

    private fun updateTravelDirection(signedDeltaMetres: Double, gpsAccuracy: Float) {
        val absDelta = abs(signedDeltaMetres)
        if (absDelta < 0.0005) return
        val stepSign = if (signedDeltaMetres > 0.0) 1 else -1

        if (confirmedTravelDirection == TravelChainageDirection.UNKNOWN) {
            // Accumulate small consistent walking steps (~0.28 m/fix at 1 km/h) so direction resolves quickly
            if (initialDirectionSign == stepSign) {
                initialDirectionAccumMetres += absDelta
            } else {
                initialDirectionSign = stepSign
                initialDirectionAccumMetres = absDelta
            }
            if (initialDirectionAccumMetres >= INITIAL_DIRECTION_MIN_ACCUM_M ||
                (absDelta >= 0.20 && gpsAccuracy <= 5.0f)
            ) {
                confirmedTravelDirection = if (stepSign > 0) TravelChainageDirection.FORWARD else TravelChainageDirection.REVERSE
                lastMovingDirectionSign = stepSign
                pendingDirectionSign = 0
                pendingDirectionSamples = 0
                pendingDirectionAccumMetres = 0.0
                initialDirectionSign = 0
                initialDirectionAccumMetres = 0.0
            }
            return
        }

        if (stepSign == lastMovingDirectionSign) {
            if (absDelta >= 0.15 || gpsAccuracy <= 5.0f) {
                confirmedTravelDirection = if (stepSign > 0) TravelChainageDirection.FORWARD else TravelChainageDirection.REVERSE
            }
            pendingDirectionSign = 0
            pendingDirectionSamples = 0
            pendingDirectionAccumMetres = 0.0
            return
        }

        // Ignore sub-noise tiny opposite flickers under noisy GPS
        if (absDelta < 0.15 && gpsAccuracy > 5.0f) return

        // Opposite sign detected: apply multi-sample hysteresis so GPS noise never flips direction,
        // while real reverse walking (1-5 km/h) and U-turns respond smoothly within 2 fixes.
        if (pendingDirectionSign == stepSign) {
            pendingDirectionSamples += 1
            pendingDirectionAccumMetres += absDelta
        } else {
            pendingDirectionSign = stepSign
            pendingDirectionSamples = 1
            pendingDirectionAccumMetres = absDelta
        }

        val instantCleanFlip = absDelta >= DIRECTION_FLIP_INSTANT_M && gpsAccuracy <= 15.0f
        if (instantCleanFlip ||
            (pendingDirectionSamples >= DIRECTION_FLIP_MIN_SAMPLES &&
                pendingDirectionAccumMetres >= DIRECTION_FLIP_MIN_ACCUM_M)
        ) {
            lastMovingDirectionSign = stepSign
            confirmedTravelDirection = if (stepSign > 0) TravelChainageDirection.FORWARD else TravelChainageDirection.REVERSE
            pendingDirectionSign = 0
            pendingDirectionSamples = 0
            pendingDirectionAccumMetres = 0.0
        }
    }

    private fun computeOffRouteSignedDelta(prev: GeoPoint, curr: GeoPoint, movedDist: Double): Double {
        if (movedDist < OFF_ROUTE_MIN_STEP_METRES) return 0.0
        val midLatRad = Math.toRadians((prev.latitude + curr.latitude) / 2.0)
        val dNorth = Math.toRadians(curr.latitude - prev.latitude) * GeoUtils.EARTH_RADIUS_METRES
        val dEast = Math.toRadians(curr.longitude - prev.longitude) * GeoUtils.EARTH_RADIUS_METRES * cos(midLatRad)
        val len = sqrt(dEast * dEast + dNorth * dNorth)
        if (len < OFF_ROUTE_MIN_STEP_METRES) return 0.0
        val uE = dEast / len
        val uN = dNorth / len

        val refE = offRouteRefUnitEast
        val refN = offRouteRefUnitNorth
        if (refE == null || refN == null) {
            offRouteRefUnitEast = uE
            offRouteRefUnitNorth = uN
            return len
        }

        val dot = uE * refE + uN * refN
        return if (dot >= -0.35) {
            // Continuing forward (or rounding a curve): smoothly track road tangent
            if (dot >= 0.25) {
                val blendE = 0.7 * refE + 0.3 * uE
                val blendN = 0.7 * refN + 0.3 * uN
                val bLen = sqrt(blendE * blendE + blendN * blendN)
                if (bLen > 1e-4) {
                    offRouteRefUnitEast = blendE / bLen
                    offRouteRefUnitNorth = blendN / bLen
                }
            }
            len
        } else {
            // Reversing against established forward tangent
            -len
        }
    }

    private fun isValidPoint(pt: GeoPoint): Boolean {
        if (pt.latitude.isNaN() || pt.longitude.isNaN() || pt.latitude.isInfinite() || pt.longitude.isInfinite()) return false
        if (pt.latitude !in -90.0..90.0 || pt.longitude !in -180.0..180.0) return false
        if (pt.latitude == 0.0 && pt.longitude == 0.0) return false
        return true
    }

    private fun isReliableTrackingFix(loc: LocationState?, nowMs: Long): Boolean {
        if (loc == null || loc.point == null || !isValidPoint(loc.point)) return false
        if (loc.status == LocationStatus.DISABLED || loc.status == LocationStatus.PERMISSION_DENIED) return false
        if (loc.accuracy.isNaN() || loc.accuracy < 0f || loc.accuracy > MAX_TRACKING_GPS_ACCURACY_M) return false
        if (loc.lastFixTime > 0L && nowMs > 0L && (nowMs - loc.lastFixTime) > MAX_GPS_FIX_AGE_MS) return false
        return true
    }

    private fun isReliableAnchorFix(
        loc: LocationState?,
        matchResult: ChainageMatchResult?,
        nowMs: Long
    ): Boolean {
        if (loc == null || loc.point == null || !isValidPoint(loc.point)) return false
        if (loc.status == LocationStatus.DISABLED || loc.status == LocationStatus.PERMISSION_DENIED) return false
        if (loc.accuracy.isNaN() || loc.accuracy < 0f || loc.accuracy > MAX_ANCHOR_GPS_ACCURACY_M) return false
        if (loc.lastFixTime > 0L && nowMs > 0L && (nowMs - loc.lastFixTime) > MAX_GPS_FIX_AGE_MS) return false
        return matchResult != null && isReliableAlignmentMatch(matchResult)
    }

    private fun isReliableAlignmentMatch(matchResult: ChainageMatchResult): Boolean {
        val rawCh = matchResult.rawUncorrectedChainage ?: matchResult.chainage
        return rawCh != null &&
            matchResult.confidence != MatchConfidence.NO_MATCH &&
            !matchResult.isUncertain
    }

    private fun resolveSide(matchResult: ChainageMatchResult?): String {
        return manualSideOverride
            ?: matchResult?.smartDirectionState?.confirmedSide?.takeIf { it.isNotBlank() }
            ?: matchResult?.detectedSide?.takeIf { it.isNotBlank() }
            ?: currentDetectedSide
    }

    private fun buildSessionKey(cal: ManualChainageCalibrationState): String {
        return "${cal.mode.storageKey}|${cal.anchorChainageMetres}|${cal.anchorTimestampMs}|${cal.isDynamicAnchorCalibrated}|${cal.anchorRawAlignmentChainageMetres}"
    }

    private fun MatchConfidence.coerceAtLeast(minConfidence: MatchConfidence): MatchConfidence {
        // MatchConfidence order: HIGH(0), MEDIUM(1), LOW(2), NO_MATCH(3)
        return if (this.ordinal <= minConfidence.ordinal) this else minConfidence
    }

    private fun stabilizeSide(newSide: String, confidence: MatchConfidence): String {
        if (newSide.isBlank() || newSide == "Unknown" || newSide == "MAIN") {
            return currentDetectedSide
        }
        if (confidence == MatchConfidence.LOW || confidence == MatchConfidence.NO_MATCH) {
            return currentDetectedSide
        }
        if (!hasInitialSide) {
            currentDetectedSide = newSide
            hasInitialSide = true
            candidateSide = null
            candidateSideCount = 0
            return currentDetectedSide
        }
        if (newSide == currentDetectedSide) {
            candidateSide = null
            candidateSideCount = 0
            return currentDetectedSide
        }
        if (newSide == candidateSide) {
            candidateSideCount++
            if (candidateSideCount >= SIDE_CONFIRMATION_COUNT) {
                currentDetectedSide = newSide
                candidateSide = null
                candidateSideCount = 0
            }
        } else {
            candidateSide = newSide
            candidateSideCount = 1
        }
        return currentDetectedSide
    }
}
