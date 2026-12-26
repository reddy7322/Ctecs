package com.example.survey.engine

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class GpsSignalQuality(val label: String) {
    ACQUIRING("ACQUIRING"),
    STABLE("STABLE"),
    UNSTABLE("UNSTABLE"),
    LOST("LOST")
}

enum class VehicleMovementState(val label: String) {
    STATIONARY("STATIONARY"),
    MOVING_STABLE("STABLE"),
    OSCILLATING("OSCILLATING"),
    REVERSED_WARNING("REVERSED")
}

enum class CentrelineRecordingState(val label: String) {
    STOPPED("STOPPED"),
    RECORDING("RECORDING"),
    PAUSED("PAUSED")
}

enum class AlignmentLockState(val label: String) {
    FREE_SURVEY("FREE"),
    LOCKED("LOCKED"),
    HOLDING("HOLDING"),
    UNCERTAIN("UNCERTAIN")
}

enum class GpsFilterRejectReason {
    NONE,
    INVALID_COORDINATE,
    NON_MONOTONIC_TIMESTAMP,
    POOR_ACCURACY,
    STATIONARY_JITTER,
    OUTLIER_JUMP,
    IMPLAUSIBLE_SPEED,
    HEADING_SPIKE,
    SHORT_OSCILLATION,
    REVERSED_DIRECTION,
    BELOW_MIN_DISPLACEMENT
}

data class GpsFilterDecision(
    val accepted: Boolean,
    val filteredPoint: GeoPoint,
    val stepDistanceMetres: Double,
    val signedForwardMetres: Double,
    val rejectReason: GpsFilterRejectReason,
    val movementState: VehicleMovementState,
    val signalQuality: GpsSignalQuality,
    val recordingState: CentrelineRecordingState,
    val triggerDirectionReversalAlert: Boolean = false,
    val reversalDistanceMetres: Double = 0.0,
    val message: String = ""
)

data class SurveyTrackingTelemetry(
    val gpsQuality: GpsSignalQuality = GpsSignalQuality.ACQUIRING,
    val movementState: VehicleMovementState = VehicleMovementState.STATIONARY,
    val centrelineState: CentrelineRecordingState = CentrelineRecordingState.STOPPED,
    val alignmentLockState: AlignmentLockState = AlignmentLockState.FREE_SURVEY,
    val lastAccuracyMetres: Float = 0f,
    val acceptedPointCount: Int = 0,
    val rejectedPointCount: Int = 0,
    val stationaryRejectedCount: Int = 0,
    val oscillationRejectedCount: Int = 0,
    val accuracyRejectedCount: Int = 0,
    val outlierRejectedCount: Int = 0,
    val lastRejectReason: GpsFilterRejectReason = GpsFilterRejectReason.NONE,
    val statusNote: String = ""
)

/**
 * Stateful, highway-engineering GNSS quality filter and vehicle movement validator.
 *
 * Responsibilities:
 * - Adaptive horizontal accuracy gating tuned to vehicle speed (strict while stationary/slow,
 *   balanced at highway cruise).
 * - Kinematic plausibility & outlier/teleport rejection using timestamp deltas and reported speed.
 * - Stationary vehicle detection with wake hysteresis (zero clusters, zero drift accumulation).
 * - Short forward/backward oscillation rejection using a high-water-mark progression projection
 *   along the established road tangent (zero loops, zero extra lines, zero false chainage).
 * - Genuine sustained reversal detection (flags user rather than silently corrupting centreline).
 * - Accuracy-weighted lightweight Kalman-style position smoothing preserving true highway curves.
 */
class HighwayGpsQualityFilter {

    private val lock = Any()

    // Accepted state (high-water mark along survey direction)
    private var lastAcceptedRaw: GeoPoint? = null
    private var lastAcceptedFiltered: GeoPoint? = null
    private var lastAcceptedTimestampMs: Long = 0L
    private var lastAcceptedAccuracyM: Float = 5.0f
    private var lastAcceptedSpeedMps: Float = 0f
    private var establishedBearingDeg: Double? = null

    // Stationary detection & hysteresis
    private var stationaryAnchor: GeoPoint? = null
    private var isStationary: Boolean = false
    private var consecutiveMovingConfirmations: Int = 0

    // Short backward / reversal tracking
    private var accumulatedBackwardMetres: Double = 0.0
    private var consecutiveReverseFixes: Int = 0
    private var lastReverseStartPoint: GeoPoint? = null
    private var reversalAlertTriggered: Boolean = false

    // Lightweight scalar variance for accuracy-weighted smoothing
    private var positionVarianceM2: Double = 25.0

    // Telemetry counters
    private var acceptedCount: Int = 0
    private var rejectedCount: Int = 0
    private var stationaryRejectedCount: Int = 0
    private var oscillationRejectedCount: Int = 0
    private var accuracyRejectedCount: Int = 0
    private var outlierRejectedCount: Int = 0
    private var lastRejectReason: GpsFilterRejectReason = GpsFilterRejectReason.NONE
    private var currentMovementState: VehicleMovementState = VehicleMovementState.STATIONARY
    private var currentSignalQuality: GpsSignalQuality = GpsSignalQuality.ACQUIRING
    private var currentRecordingState: CentrelineRecordingState = CentrelineRecordingState.STOPPED
    private var currentAlignmentLockState: AlignmentLockState = AlignmentLockState.FREE_SURVEY
    private var lastAccuracyM: Float = 0f
    private var lastStatusNote: String = ""

    companion object {
        const val HARD_MAX_ACCURACY_M = 25.0f
        const val STATIONARY_MAX_ACCURACY_M = 12.0f
        const val SLOW_SPEED_MAX_ACCURACY_M = 16.0f
        const val CRUISE_MAX_ACCURACY_M = 22.0f

        const val STATIONARY_SPEED_MPS = 0.45f
        const val MOVING_WAKE_SPEED_MPS = 0.70f
        const val HIGHWAY_SPEED_MPS = 5.0f

        const val MIN_DISPLACEMENT_FLOOR_M = 1.5
        const val STATIONARY_WAKE_FLOOR_M = 3.5
        const val SHORT_REVERSE_SUPPRESS_M = 25.0
        const val GENUINE_REVERSAL_DISTANCE_M = 35.0
        const val GENUINE_REVERSAL_MIN_FIXES = 3
        const val GENUINE_REVERSAL_SPEED_MPS = 1.5f
        const val GENUINE_REVERSAL_HEADING_DELTA_DEG = 130.0
        const val MAX_HIGHWAY_SPEED_MPS = 45.0 // 162 km/h physical cap

        /**
         * Adaptive horizontal accuracy limit based on current vehicle speed.
         */
        fun adaptiveAccuracyThresholdMetres(speedMps: Float): Float {
            return when {
                speedMps < 1.0f -> STATIONARY_MAX_ACCURACY_M
                speedMps < HIGHWAY_SPEED_MPS -> SLOW_SPEED_MAX_ACCURACY_M
                else -> CRUISE_MAX_ACCURACY_M
            }
        }

        /**
         * Unsigned angular difference in degrees [0, 180].
         */
        fun angleDifferenceDeg(a: Double, b: Double): Double {
            val diff = ((b - a + 540.0) % 360.0) - 180.0
            return abs(diff)
        }

        /**
         * Circular exponential moving average for bearing in degrees [0, 360).
         */
        fun blendBearingDeg(current: Double, incoming: Double, alpha: Double): Double {
            val a = alpha.coerceIn(0.0, 1.0)
            val rad1 = Math.toRadians(current)
            val rad2 = Math.toRadians(incoming)
            val x = (1.0 - a) * cos(rad1) + a * cos(rad2)
            val y = (1.0 - a) * sin(rad1) + a * sin(rad2)
            return (Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0
        }

        fun isCoordinateValid(pt: GeoPoint): Boolean {
            if (pt.latitude.isNaN() || pt.longitude.isNaN() ||
                pt.latitude.isInfinite() || pt.longitude.isInfinite()
            ) return false
            if (pt.latitude !in -90.0..90.0 || pt.longitude !in -180.0..180.0) return false
            if (pt.latitude == 0.0 && pt.longitude == 0.0) return false
            return true
        }
    }

    fun reset(seedPoint: GeoPoint? = null, seedTimestampMs: Long = 0L, seedBearingDeg: Double? = null) {
        synchronized(lock) {
            lastAcceptedRaw = seedPoint
            lastAcceptedFiltered = seedPoint
            lastAcceptedTimestampMs = seedTimestampMs
            lastAcceptedAccuracyM = 5.0f
            lastAcceptedSpeedMps = 0f
            establishedBearingDeg = seedBearingDeg?.takeIf { it.isFinite() }?.let { (it + 360.0) % 360.0 }
            stationaryAnchor = seedPoint
            isStationary = false
            consecutiveMovingConfirmations = 0
            accumulatedBackwardMetres = 0.0
            consecutiveReverseFixes = 0
            lastReverseStartPoint = null
            reversalAlertTriggered = false
            positionVarianceM2 = 25.0
            acceptedCount = if (seedPoint != null) 1 else 0
            rejectedCount = 0
            stationaryRejectedCount = 0
            oscillationRejectedCount = 0
            accuracyRejectedCount = 0
            outlierRejectedCount = 0
            lastRejectReason = GpsFilterRejectReason.NONE
            currentMovementState = VehicleMovementState.STATIONARY
            currentSignalQuality = if (seedPoint != null) GpsSignalQuality.STABLE else GpsSignalQuality.ACQUIRING
            currentRecordingState = CentrelineRecordingState.STOPPED
            currentAlignmentLockState = AlignmentLockState.FREE_SURVEY
            lastAccuracyM = 0f
            lastStatusNote = ""
        }
    }

    fun acknowledgeDirectionReversal(keepOriginalDirection: Boolean, newBearingDeg: Double? = null) {
        synchronized(lock) {
            reversalAlertTriggered = false
            accumulatedBackwardMetres = 0.0
            consecutiveReverseFixes = 0
            lastReverseStartPoint = null
            if (!keepOriginalDirection && newBearingDeg != null && newBearingDeg.isFinite()) {
                establishedBearingDeg = (newBearingDeg + 360.0) % 360.0
            }
            currentMovementState = VehicleMovementState.MOVING_STABLE
            currentRecordingState = CentrelineRecordingState.RECORDING
        }
    }

    fun setRecordingState(state: CentrelineRecordingState) {
        synchronized(lock) {
            currentRecordingState = state
        }
    }

    fun updateAlignmentLockState(state: AlignmentLockState) {
        synchronized(lock) {
            currentAlignmentLockState = state
        }
    }

    fun snapshotTelemetry(): SurveyTrackingTelemetry = synchronized(lock) {
        SurveyTrackingTelemetry(
            gpsQuality = currentSignalQuality,
            movementState = currentMovementState,
            centrelineState = currentRecordingState,
            alignmentLockState = currentAlignmentLockState,
            lastAccuracyMetres = lastAccuracyM,
            acceptedPointCount = acceptedCount,
            rejectedPointCount = rejectedCount,
            stationaryRejectedCount = stationaryRejectedCount,
            oscillationRejectedCount = oscillationRejectedCount,
            accuracyRejectedCount = accuracyRejectedCount,
            outlierRejectedCount = outlierRejectedCount,
            lastRejectReason = lastRejectReason,
            statusNote = lastStatusNote
        )
    }

    fun evaluate(
        rawPoint: GeoPoint,
        accuracy: Float,
        speedMps: Float,
        bearingDeg: Float,
        timestampMs: Long,
        hasBearing: Boolean = bearingDeg.isFinite() && bearingDeg != 0f
    ): GpsFilterDecision = synchronized(lock) {
        val safeAccuracy = if (accuracy.isNaN() || accuracy.isInfinite() || accuracy < 0f) 999f else accuracy
        val safeSpeed = if (speedMps.isNaN() || speedMps.isInfinite() || speedMps < 0f) 0f else speedMps
        lastAccuracyM = safeAccuracy

        // 1. Validate coordinate bounds
        if (!isCoordinateValid(rawPoint)) {
            return reject(
                reason = GpsFilterRejectReason.INVALID_COORDINATE,
                signal = GpsSignalQuality.LOST,
                movement = currentMovementState,
                recording = CentrelineRecordingState.PAUSED,
                note = "Invalid GPS coordinates"
            )
        }

        // 2. Monotonic timestamp guard (prevents duplicate or out-of-order points)
        val prevTs = lastAcceptedTimestampMs
        if (lastAcceptedFiltered != null && prevTs > 0L && timestampMs > 0L && timestampMs <= prevTs) {
            return reject(
                reason = GpsFilterRejectReason.NON_MONOTONIC_TIMESTAMP,
                signal = currentSignalQuality,
                movement = currentMovementState,
                recording = currentRecordingState,
                note = "Duplicate/out-of-order GPS timestamp"
            )
        }

        // 3. Adaptive horizontal accuracy gating
        val adaptiveMaxAcc = adaptiveAccuracyThresholdMetres(safeSpeed)
        val effectiveMaxAcc = if (lastAcceptedFiltered == null) {
            min(HARD_MAX_ACCURACY_M, 20.0f) // Require reasonable lock to start a survey
        } else {
            min(HARD_MAX_ACCURACY_M, adaptiveMaxAcc)
        }
        if (safeAccuracy > effectiveMaxAcc) {
            accuracyRejectedCount++
            return reject(
                reason = GpsFilterRejectReason.POOR_ACCURACY,
                signal = GpsSignalQuality.UNSTABLE,
                movement = currentMovementState,
                recording = CentrelineRecordingState.PAUSED,
                note = "GPS ±${safeAccuracy.toInt()}m exceeds ±${effectiveMaxAcc.toInt()}m limit"
            )
        }

        // 4. First valid point seeds the filter cleanly
        val prevFiltered = lastAcceptedFiltered
        if (prevFiltered == null) {
            lastAcceptedRaw = rawPoint
            lastAcceptedFiltered = rawPoint
            lastAcceptedTimestampMs = timestampMs
            lastAcceptedAccuracyM = safeAccuracy.coerceAtLeast(1.0f)
            lastAcceptedSpeedMps = safeSpeed
            positionVarianceM2 = (safeAccuracy.coerceAtLeast(1.0f) * safeAccuracy.coerceAtLeast(1.0f)).toDouble()
            stationaryAnchor = rawPoint
            isStationary = safeSpeed < STATIONARY_SPEED_MPS
            if (hasBearing && safeSpeed >= MOVING_WAKE_SPEED_MPS) {
                establishedBearingDeg = ((bearingDeg.toDouble() % 360.0) + 360.0) % 360.0
            }
            acceptedCount++
            currentSignalQuality = GpsSignalQuality.STABLE
            currentMovementState = if (isStationary) VehicleMovementState.STATIONARY else VehicleMovementState.MOVING_STABLE
            currentRecordingState = CentrelineRecordingState.RECORDING
            lastRejectReason = GpsFilterRejectReason.NONE
            lastStatusNote = "Survey start locked"
            return GpsFilterDecision(
                accepted = true,
                filteredPoint = rawPoint,
                stepDistanceMetres = 0.0,
                signedForwardMetres = 0.0,
                rejectReason = GpsFilterRejectReason.NONE,
                movementState = currentMovementState,
                signalQuality = currentSignalQuality,
                recordingState = currentRecordingState,
                message = lastStatusNote
            )
        }

        val dtSec = if (prevTs > 0L && timestampMs > prevTs) {
            ((timestampMs - prevTs) / 1000.0).coerceAtLeast(0.1)
        } else {
            1.0
        }
        val rawDist = GeoUtils.distanceMetres(prevFiltered, rawPoint)
        val impliedSpeedMps = rawDist / dtSec

        // 5. Outlier / teleportation / implausible speed spike detection
        if (rawDist > 150.0 && safeSpeed < 35f && dtSec <= 5.0) {
            outlierRejectedCount++
            return reject(
                reason = GpsFilterRejectReason.OUTLIER_JUMP,
                signal = GpsSignalQuality.UNSTABLE,
                movement = currentMovementState,
                recording = CentrelineRecordingState.PAUSED,
                note = "GPS jump ${rawDist.toInt()}m rejected"
            )
        }

        val allowedMaxSpeedMps = max(
            MAX_HIGHWAY_SPEED_MPS,
            max(safeSpeed.toDouble(), lastAcceptedSpeedMps.toDouble()) * 1.8 + 8.0
        )
        if (impliedSpeedMps > allowedMaxSpeedMps && rawDist > max(18.0, safeAccuracy * 2.0)) {
            outlierRejectedCount++
            return reject(
                reason = GpsFilterRejectReason.IMPLAUSIBLE_SPEED,
                signal = GpsSignalQuality.UNSTABLE,
                movement = currentMovementState,
                recording = CentrelineRecordingState.PAUSED,
                note = "Implausible GPS velocity ${(impliedSpeedMps * 3.6).toInt()} km/h"
            )
        }

        // 6. Stationary vehicle detection with hysteresis (zero circles, zero drift!)
        val anchor = stationaryAnchor ?: prevFiltered
        val distFromAnchor = GeoUtils.distanceMetres(anchor, rawPoint)
        val stationaryNoiseRadius = max(2.2, safeAccuracy.toDouble() * 0.65)
        val wakeDisplacement = max(STATIONARY_WAKE_FLOOR_M, safeAccuracy.toDouble() * 0.85)

        if (isStationary) {
            val clearlyMoving = (safeSpeed >= MOVING_WAKE_SPEED_MPS && distFromAnchor >= max(2.0, safeAccuracy * 0.45)) ||
                distFromAnchor >= wakeDisplacement
            if (!clearlyMoving) {
                stationaryRejectedCount++
                return reject(
                    reason = GpsFilterRejectReason.STATIONARY_JITTER,
                    signal = GpsSignalQuality.STABLE,
                    movement = VehicleMovementState.STATIONARY,
                    recording = CentrelineRecordingState.PAUSED,
                    note = "Stationary — GPS drift ignored"
                )
            }
            consecutiveMovingConfirmations++
            if (consecutiveMovingConfirmations < 2 && distFromAnchor < wakeDisplacement * 1.4 && safeSpeed < 2.0f) {
                stationaryRejectedCount++
                return reject(
                    reason = GpsFilterRejectReason.STATIONARY_JITTER,
                    signal = GpsSignalQuality.STABLE,
                    movement = VehicleMovementState.STATIONARY,
                    recording = CentrelineRecordingState.PAUSED,
                    note = "Confirming vehicle movement"
                )
            }
            isStationary = false
            consecutiveMovingConfirmations = 0
        } else {
            if (safeSpeed < STATIONARY_SPEED_MPS && distFromAnchor < stationaryNoiseRadius) {
                isStationary = true
                consecutiveMovingConfirmations = 0
                stationaryAnchor = prevFiltered
                stationaryRejectedCount++
                return reject(
                    reason = GpsFilterRejectReason.STATIONARY_JITTER,
                    signal = GpsSignalQuality.STABLE,
                    movement = VehicleMovementState.STATIONARY,
                    recording = CentrelineRecordingState.PAUSED,
                    note = "Vehicle stopped — centreline paused"
                )
            }
        }

        // 7. Minimum meaningful displacement check (prevents consecutive duplicate vertices)
        val minStepM = when {
            safeSpeed < 2.0f -> max(MIN_DISPLACEMENT_FLOOR_M, safeAccuracy.toDouble() * 0.40)
            safeSpeed < 8.0f -> max(2.0, safeAccuracy.toDouble() * 0.35)
            else -> max(2.5, safeAccuracy.toDouble() * 0.30)
        }
        if (rawDist < minStepM) {
            stationaryRejectedCount++
            return reject(
                reason = GpsFilterRejectReason.BELOW_MIN_DISPLACEMENT,
                signal = GpsSignalQuality.STABLE,
                movement = if (safeSpeed < STATIONARY_SPEED_MPS) VehicleMovementState.STATIONARY else currentMovementState,
                recording = currentRecordingState,
                note = "Below min vertex spacing (${String.format("%.1f", minStepM)}m)"
            )
        }

        // 8. Direction & short forward/backward oscillation suppression
        val stepBearingDeg = GeoUtils.bearingDegrees(prevFiltered, rawPoint)
        val refBearing = establishedBearingDeg
        var signedForwardM = rawDist

        if (refBearing != null) {
            val deltaDeg = angleDifferenceDeg(refBearing, stepBearingDeg)
            val cosDelta = cos(Math.toRadians(deltaDeg))
            signedForwardM = rawDist * cosDelta

            // Reject sudden physically impossible heading spikes at highway speed
            if (safeSpeed >= 8.0f && dtSec <= 2.0 && deltaDeg > 110.0 && rawDist < max(20.0, safeAccuracy * 2.5)) {
                outlierRejectedCount++
                return reject(
                    reason = GpsFilterRejectReason.HEADING_SPIKE,
                    signal = GpsSignalQuality.UNSTABLE,
                    movement = VehicleMovementState.OSCILLATING,
                    recording = CentrelineRecordingState.PAUSED,
                    note = "Heading spike (${deltaDeg.toInt()}°) suppressed"
                )
            }

            // Detect backward / short forward-backward oscillation against established progression
            val isBackward = signedForwardM < -0.5 || deltaDeg >= GENUINE_REVERSAL_HEADING_DELTA_DEG
            if (isBackward) {
                if (lastReverseStartPoint == null) {
                    lastReverseStartPoint = rawPoint
                }
                accumulatedBackwardMetres += abs(signedForwardM).coerceAtLeast(rawDist * 0.5)
                consecutiveReverseFixes++

                val sensorReverseHeading = hasBearing && angleDifferenceDeg(refBearing, bearingDeg.toDouble()) >= GENUINE_REVERSAL_HEADING_DELTA_DEG
                val isGenuineReversal = consecutiveReverseFixes >= GENUINE_REVERSAL_MIN_FIXES &&
                    accumulatedBackwardMetres >= GENUINE_REVERSAL_DISTANCE_M &&
                    (safeSpeed >= GENUINE_REVERSAL_SPEED_MPS || sensorReverseHeading)

                oscillationRejectedCount++
                if (isGenuineReversal && !reversalAlertTriggered) {
                    reversalAlertTriggered = true
                    return reject(
                        reason = GpsFilterRejectReason.REVERSED_DIRECTION,
                        signal = GpsSignalQuality.STABLE,
                        movement = VehicleMovementState.REVERSED_WARNING,
                        recording = CentrelineRecordingState.PAUSED,
                        triggerReversal = true,
                        reversalDistM = accumulatedBackwardMetres,
                        note = "Direction reversal detected (${accumulatedBackwardMetres.toInt()}m)"
                    )
                }

                // Short temporary backward manoeuvre or GPS flip — suppress completely!
                return reject(
                    reason = GpsFilterRejectReason.SHORT_OSCILLATION,
                    signal = GpsSignalQuality.STABLE,
                    movement = VehicleMovementState.OSCILLATING,
                    recording = CentrelineRecordingState.PAUSED,
                    note = "Short backward/oscillation move suppressed"
                )
            }

            // Suppress lateral-only drift with negligible forward progress when slow (prevents circular loops)
            val minForwardAdvanceM = max(1.0, minStepM * 0.45)
            if (signedForwardM < minForwardAdvanceM && deltaDeg > 75.0 && safeSpeed < 4.0f) {
                oscillationRejectedCount++
                return reject(
                    reason = GpsFilterRejectReason.SHORT_OSCILLATION,
                    signal = GpsSignalQuality.STABLE,
                    movement = VehicleMovementState.OSCILLATING,
                    recording = CentrelineRecordingState.PAUSED,
                    note = "Lateral oscillation suppressed"
                )
            }

            // Valid forward move confirmed — decay/clear reverse history
            accumulatedBackwardMetres = 0.0
            consecutiveReverseFixes = 0
            lastReverseStartPoint = null
            reversalAlertTriggered = false
        }

        // 9. Accuracy-weighted Kalman-style smoothing (preserves real road curves!)
        val processNoiseM2 = (max(0.5, safeSpeed.toDouble() * dtSec) * 0.65).let { it * it }
        val predictedVarianceM2 = (positionVarianceM2 + processNoiseM2).coerceAtMost(400.0)
        val measurementVarianceM2 = (safeAccuracy.coerceAtLeast(1.5f).toDouble()).let { it * it }
        var gain = predictedVarianceM2 / (predictedVarianceM2 + measurementVarianceM2)
        // Ensure responsive tracking on genuine highway curves and high-accuracy fixes
        val minResponsiveGain = when {
            safeAccuracy <= 4.0f -> 0.88
            safeAccuracy <= 8.0f -> 0.72
            safeSpeed >= HIGHWAY_SPEED_MPS -> 0.62
            else -> 0.48
        }
        gain = gain.coerceIn(minResponsiveGain, 1.0)

        // Cap cross-track jump correction only slightly so real curves are NEVER cut
        val filteredPt = GeoPoint(
            latitude = prevFiltered.latitude + gain * (rawPoint.latitude - prevFiltered.latitude),
            longitude = prevFiltered.longitude + gain * (rawPoint.longitude - prevFiltered.longitude),
            altitude = prevFiltered.altitude + gain * (rawPoint.altitude - prevFiltered.altitude)
        )
        positionVarianceM2 = (1.0 - gain) * predictedVarianceM2

        val filteredStepDist = GeoUtils.distanceMetres(prevFiltered, filteredPt)
        if (filteredStepDist < 0.75) {
            stationaryRejectedCount++
            return reject(
                reason = GpsFilterRejectReason.BELOW_MIN_DISPLACEMENT,
                signal = GpsSignalQuality.STABLE,
                movement = currentMovementState,
                recording = currentRecordingState,
                note = "Smoothed step below minimum threshold"
            )
        }

        // Update established progression bearing smoothly (never flipped by a single noisy fix)
        val newMoveBearing = GeoUtils.bearingDegrees(prevFiltered, filteredPt)
        val bearingAlpha = when {
            safeSpeed >= HIGHWAY_SPEED_MPS && safeAccuracy <= 6f -> 0.45
            safeSpeed >= 2.0f -> 0.30
            else -> 0.18
        }
        establishedBearingDeg = if (establishedBearingDeg == null) {
            if (rawDist >= 3.0) newMoveBearing else if (hasBearing) ((bearingDeg.toDouble() % 360.0) + 360.0) % 360.0 else null
        } else {
            blendBearingDeg(establishedBearingDeg!!, newMoveBearing, bearingAlpha)
        }

        lastAcceptedRaw = rawPoint
        lastAcceptedFiltered = filteredPt
        lastAcceptedTimestampMs = timestampMs
        lastAcceptedAccuracyM = safeAccuracy
        lastAcceptedSpeedMps = safeSpeed
        stationaryAnchor = filteredPt
        acceptedCount++
        currentSignalQuality = GpsSignalQuality.STABLE
        currentMovementState = VehicleMovementState.MOVING_STABLE
        currentRecordingState = CentrelineRecordingState.RECORDING
        lastRejectReason = GpsFilterRejectReason.NONE
        lastStatusNote = "Recording stable centreline"

        return GpsFilterDecision(
            accepted = true,
            filteredPoint = filteredPt,
            stepDistanceMetres = filteredStepDist,
            signedForwardMetres = signedForwardM.coerceAtLeast(0.0),
            rejectReason = GpsFilterRejectReason.NONE,
            movementState = currentMovementState,
            signalQuality = currentSignalQuality,
            recordingState = currentRecordingState,
            message = lastStatusNote
        )
    }

    private fun reject(
        reason: GpsFilterRejectReason,
        signal: GpsSignalQuality,
        movement: VehicleMovementState,
        recording: CentrelineRecordingState,
        triggerReversal: Boolean = false,
        reversalDistM: Double = 0.0,
        note: String
    ): GpsFilterDecision {
        rejectedCount++
        lastRejectReason = reason
        currentSignalQuality = signal
        currentMovementState = movement
        currentRecordingState = recording
        lastStatusNote = note
        return GpsFilterDecision(
            accepted = false,
            filteredPoint = lastAcceptedFiltered ?: GeoPoint(0.0, 0.0),
            stepDistanceMetres = 0.0,
            signedForwardMetres = 0.0,
            rejectReason = reason,
            movementState = movement,
            signalQuality = signal,
            recordingState = recording,
            triggerDirectionReversalAlert = triggerReversal,
            reversalDistanceMetres = reversalDistM,
            message = note
        )
    }
}
