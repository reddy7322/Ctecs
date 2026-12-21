package com.example.overlay

import com.example.geo.GeoUtils
import com.example.model.CaptureSnapshot
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.TravelChainageDirection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Result of sampling the smoother at a video frame timestamp.
 * All fields are primitive/immutable so frame sampling produces minimal allocations.
 */
data class SmoothedVideoSample(
    val location: GeoPoint?,
    val chainageMillimetres: Long?,
    val isGpsRetained: Boolean,
    val bearingDegrees: Float?,
    val didChainageChange: Boolean
)

/**
 * Thread-safe, timestamp-based GPS & chainage smoother for real-time video overlays.
 *
 * Design guarantees:
 * 1. Separates GPS ingestion ([ingestSnapshot]) from frame rendering ([sampleForFrame]).
 * 2. Smooths minor GPS fluctuations (±1–2.5 m) using adaptive velocity-aware damping and
 *    a stationary dead-band so chainage never flickers or bounces backward.
 * 3. Uses bounded timestamp-based interpolation between reliable GPS updates (never exceeding
 *    [MAX_EXTRAPOLATION_MS]) so moving highway recordings progress smoothly without fabricating
 *    chainage during GPS loss or tunnel outages.
 * 4. Detects real chainage discontinuities (alignment switch, manual override, calibration offset
 *    change, equation point jump, or physically impossible jump) and snaps immediately to preserve
 *    authentic highway chainage corrections.
 */
class VideoChainageSmoother {

    companion object {
        /** Maximum time window to smoothly interpolate/extrapolate forward after the last live GPS fix. */
        const val MAX_EXTRAPOLATION_MS = 1_800L

        /** Speed below which the vehicle is considered stationary for GPS jitter dead-banding (m/s). */
        const val STATIONARY_SPEED_MPS = 0.45f

        /** Minor position bounce ignored while stationary (millimetres). */
        const val STATIONARY_DEADBAND_MM = 1_500L

        /** Minor backward noise ignored during confident forward/reverse travel (millimetres). */
        const val MONOTONIC_JITTER_TOLERANCE_MM = 2_500L

        /** Minimum jump threshold to treat as a real chainage correction/equation change (millimetres). */
        const val DISCONTINUITY_MIN_JUMP_MM = 15_000L

        /** Tolerance for matching physical displacement before snapping (millimetres). */
        const val DISCONTINUITY_ERROR_FLOOR_MM = 12_000L

        /** Maximum physically plausible highway speed for sanity checks (m/s ≈ 180 km/h). */
        const val MAX_PLAUSIBLE_SPEED_MPS = 50.0

        /**
         * Returns true when transitioning from [prev] to [next] represents a genuine chainage
         * correction, equation jump, alignment switch, or calibration override rather than
         * smooth physical travel along the same alignment.
         */
        fun isChainageDiscontinuity(
            prev: ChainageMatchResult,
            next: ChainageMatchResult,
            dtMs: Long,
            speedMps: Float?
        ): Boolean {
            if (prev.source != next.source) return true
            if (prev.isManual != next.isManual) return true
            if (prev.manualChainageMode != next.manualChainageMode) return true
            if (prev.matchedAlignmentId != next.matchedAlignmentId) return true
            if (prev.correctionPointInfo != next.correctionPointInfo) return true
            if (prev.calibrationOffsetMillimetres != next.calibrationOffsetMillimetres) return true
            if (prev.calibrationReferenceMillimetres != next.calibrationReferenceMillimetres) return true

            val prevMm = prev.effectivePreciseMillimetres ?: return true
            val nextMm = next.effectivePreciseMillimetres ?: return true
            val deltaMm = abs(nextMm - prevMm)
            if (deltaMm < DISCONTINUITY_MIN_JUMP_MM) return false

            val elapsedSec = (dtMs.coerceAtLeast(1L)) / 1000.0
            val estSpeed = (speedMps?.toDouble() ?: 0.0).coerceIn(0.0, MAX_PLAUSIBLE_SPEED_MPS)
            // Allow generous envelope when speed is momentarily unreported on a moving vehicle.
            val effectiveSpeed = if (estSpeed > 0.5) estSpeed else 33.3 // ~120 km/h
            val expectedDeltaMm = effectiveSpeed * elapsedSec * 1000.0
            val allowedErrorMm = max(DISCONTINUITY_ERROR_FLOOR_MM.toDouble(), expectedDeltaMm * 1.6)
            return abs(deltaMm - expectedDeltaMm) > allowedErrorMm
        }
    }

    private val lock = Any()

    // Anchor state (always updated from real GPS fixes only)
    private var hasAnchor = false
    private var anchorWallMs = 0L
    private var anchorRawChainageMm: Long? = null
    private var anchorSmoothedChainageMm: Long? = null
    private var anchorLocation: GeoPoint? = null
    private var anchorBearingDeg: Float? = null
    private var anchorSpeedMps: Float = 0f
    private var anchorDirection: TravelChainageDirection = TravelChainageDirection.UNKNOWN
    private var anchorMatchResult: ChainageMatchResult? = null
    private var anchorIsLiveReliable = false

    // Velocity estimate in mm/s for smooth inter-fix interpolation
    private var smoothedVelocityMmPerSec: Double = 0.0

    // Last emitted sample for duplicate suppression
    private var lastSampledChainageMetres: Long = Long.MIN_VALUE

    // Lightweight diagnostic counters
    @Volatile
    var totalIngestedFixes: Long = 0L
        private set
    @Volatile
    var totalSnappedCorrections: Long = 0L
        private set

    fun reset() {
        synchronized(lock) {
            hasAnchor = false
            anchorWallMs = 0L
            anchorRawChainageMm = null
            anchorSmoothedChainageMm = null
            anchorLocation = null
            anchorBearingDeg = null
            anchorSpeedMps = 0f
            anchorDirection = TravelChainageDirection.UNKNOWN
            anchorMatchResult = null
            anchorIsLiveReliable = false
            smoothedVelocityMmPerSec = 0.0
            lastSampledChainageMetres = Long.MIN_VALUE
            totalIngestedFixes = 0L
            totalSnappedCorrections = 0L
        }
    }

    /**
     * Ingests a fresh metadata snapshot (typically off the GL thread).
     * Duplicate timestamps with identical raw coordinates/chainage are ignored so velocity
     * estimates and monotonic guards remain clean and accurate.
     */
    fun ingestSnapshot(snapshot: CaptureSnapshot, wallNowMs: Long = snapshot.timestamp) {
        val match = snapshot.matchResult
        val incomingLoc = snapshot.location
        val incomingBearing = snapshot.bearing
        val incomingSpeed = (snapshot.speedMps ?: 0f).coerceAtLeast(0f)
        val incomingRawMm = match.effectivePreciseMillimetres
        val isReliableLive = incomingLoc != null &&
            !snapshot.isGpsRetained &&
            !match.isUncertain &&
            !match.isGpsStaleOrUnavailable &&
            incomingRawMm != null

        synchronized(lock) {
            if (!hasAnchor) {
                if (incomingLoc != null || incomingRawMm != null) {
                    hasAnchor = true
                    anchorWallMs = wallNowMs
                    anchorRawChainageMm = incomingRawMm
                    anchorSmoothedChainageMm = incomingRawMm
                    anchorLocation = incomingLoc ?: snapshot.lastValidLocation
                    anchorBearingDeg = incomingBearing ?: snapshot.lastValidBearing
                    anchorSpeedMps = incomingSpeed
                    anchorDirection = match.travelDirection
                    anchorMatchResult = match
                    anchorIsLiveReliable = isReliableLive
                    smoothedVelocityMmPerSec = computeSeedVelocityMmPerSec(incomingSpeed, match.travelDirection)
                    totalIngestedFixes++
                }
                return
            }

            // GPS loss or uncertain fix: retain last reliable chainage/location cleanly (never fabricate)
            if (!isReliableLive) {
                anchorIsLiveReliable = false
                if (incomingBearing != null) {
                    anchorBearingDeg = incomingBearing
                }
                anchorSpeedMps = 0f
                smoothedVelocityMmPerSec = 0.0
                return
            }

            val prevMatch = anchorMatchResult
            val prevRawMm = anchorRawChainageMm
            val prevSmoothedMm = anchorSmoothedChainageMm
            val dtMs = (wallNowMs - anchorWallMs).coerceAtLeast(0L)

            // Ignore duplicate fix payloads that carry no new GPS/chainage information
            val sameCoords = anchorLocation != null &&
                incomingLoc != null &&
                abs(anchorLocation!!.latitude - incomingLoc.latitude) < 1e-7 &&
                abs(anchorLocation!!.longitude - incomingLoc.longitude) < 1e-7
            if (dtMs < 80L && sameCoords && incomingRawMm == prevRawMm && prevMatch?.source == match.source) {
                return
            }

            // Update location & bearing when live fix arrives
            anchorLocation = incomingLoc
            if (incomingBearing != null) {
                anchorBearingDeg = incomingBearing
            }
            anchorSpeedMps = incomingSpeed
            anchorDirection = match.travelDirection
            anchorIsLiveReliable = true
            totalIngestedFixes++

            // If we did not have a previous chainage or this is a real correction/equation jump -> SNAP immediately!
            if (prevMatch == null || prevRawMm == null || prevSmoothedMm == null ||
                isChainageDiscontinuity(prevMatch, match, dtMs.coerceAtLeast(1L), incomingSpeed)
            ) {
                anchorWallMs = wallNowMs
                anchorRawChainageMm = incomingRawMm
                anchorSmoothedChainageMm = incomingRawMm
                anchorMatchResult = match
                smoothedVelocityMmPerSec = computeSeedVelocityMmPerSec(incomingSpeed, match.travelDirection)
                if (prevRawMm != null && prevRawMm != incomingRawMm) {
                    totalSnappedCorrections++
                }
                return
            }

            // Current extrapolated position right at arrival time for seamless handoff (zero visual jump)
            val predictedAtNowMm = computeExtrapolatedMmLocked(wallNowMs) ?: prevSmoothedMm
            val targetMm = incomingRawMm!!
            val deltaFromPrevRaw = targetMm - prevRawMm

            // 1. Stationary dead-band: absorb minor GPS drift while stopped
            if (incomingSpeed < STATIONARY_SPEED_MPS && abs(targetMm - prevSmoothedMm) <= STATIONARY_DEADBAND_MM) {
                anchorWallMs = wallNowMs
                anchorRawChainageMm = targetMm
                anchorMatchResult = match
                smoothedVelocityMmPerSec = 0.0
                return
            }

            // 2. Monotonic jitter guard during confident directional movement
            val dirSign = directionSign(match.travelDirection)
            val isBackwardNoise = when (dirSign) {
                1L -> targetMm < prevSmoothedMm && (prevSmoothedMm - targetMm) <= MONOTONIC_JITTER_TOLERANCE_MM
                -1L -> targetMm > prevSmoothedMm && (targetMm - prevSmoothedMm) <= MONOTONIC_JITTER_TOLERANCE_MM
                else -> false
            }

            val nextSmoothedMm = if (isBackwardNoise) {
                // Hold steady instead of flickering backward on minor GPS noise
                prevSmoothedMm
            } else {
                // Adaptive blending: higher alpha at highway speed for minimal latency,
                // smoother damping at low speed where GPS noise is more noticeable.
                val alpha = when {
                    incomingSpeed >= 12f -> 0.82 // >= ~43 km/h: crisp, near-zero lag
                    incomingSpeed >= 4f -> 0.68  // ~14–43 km/h: balanced smooth tracking
                    else -> 0.50                 // slow/walking: stronger jitter suppression
                }
                val blended = (predictedAtNowMm + alpha * (targetMm - predictedAtNowMm)).roundToLong()
                // Enforce monotonic guard if direction is certain so blending never steps backward
                when (dirSign) {
                    1L -> max(prevSmoothedMm, blended)
                    -1L -> min(prevSmoothedMm, blended)
                    else -> blended
                }
            }

            // Update smoothed velocity estimate (bounded by reported GPS speed when reliable)
            if (dtMs in 150L..5_000L) {
                val measuredVel = (deltaFromPrevRaw.toDouble() / (dtMs / 1000.0))
                val maxVel = max(incomingSpeed.toDouble() * 1000.0 * 1.35, 3_000.0)
                val clampedVel = measuredVel.coerceIn(-maxVel, maxVel)
                smoothedVelocityMmPerSec = if (incomingSpeed < STATIONARY_SPEED_MPS) {
                    0.0
                } else {
                    0.6 * smoothedVelocityMmPerSec + 0.4 * clampedVel
                }
            } else {
                smoothedVelocityMmPerSec = computeSeedVelocityMmPerSec(incomingSpeed, match.travelDirection)
            }

            anchorWallMs = wallNowMs
            anchorRawChainageMm = targetMm
            anchorSmoothedChainageMm = nextSmoothedMm.coerceAtLeast(0L)
            anchorMatchResult = match
        }
    }

    /**
     * Produces a smooth, bounded interpolated metadata sample for the current video frame time.
     * Safe to call from the GL render thread at 30–60 fps (zero heavy work, minimal locking).
     */
    fun sampleForFrame(baseSnapshot: CaptureSnapshot, frameWallMs: Long): CaptureSnapshot {
        val sample: SmoothedVideoSample
        synchronized(lock) {
            if (!hasAnchor) {
                // First-time fallback if pushSnapshot wasn't called yet
                val loc = baseSnapshot.location ?: baseSnapshot.lastValidLocation
                return baseSnapshot.copy(
                    timestamp = frameWallMs,
                    location = loc,
                    isGpsRetained = baseSnapshot.location == null && loc != null
                )
            }

            val isRetained = !anchorIsLiveReliable && anchorLocation != null
            val extrapolatedMm = computeExtrapolatedMmLocked(frameWallMs) ?: anchorSmoothedChainageMm
            val extrapolatedLoc = computeExtrapolatedLocationLocked(frameWallMs) ?: anchorLocation
            val metresNow = extrapolatedMm?.let { it / Chainage.MILLIMETRES_PER_METRE } ?: Long.MIN_VALUE
            val changed = metresNow != lastSampledChainageMetres
            if (changed) {
                lastSampledChainageMetres = metresNow
            }
            sample = SmoothedVideoSample(
                location = extrapolatedLoc,
                chainageMillimetres = extrapolatedMm,
                isGpsRetained = isRetained,
                bearingDegrees = anchorBearingDeg,
                didChainageChange = changed
            )
        }

        val baseMatch = baseSnapshot.matchResult
        val outMm = sample.chainageMillimetres
        val updatedMatch = if (outMm != null &&
            baseMatch.effectivePreciseMillimetres != null &&
            !baseMatch.isManual &&
            baseMatch.effectivePreciseMillimetres != outMm
        ) {
            val clampedMm = outMm.coerceAtLeast(0L)
            baseMatch.copy(
                chainage = Chainage.fromMillimetres(clampedMm),
                preciseChainageMillimetres = clampedMm,
                customChainageText = if (!baseMatch.customChainageText.isNullOrBlank()) {
                    Chainage.formatStandardFromMillimetres(clampedMm)
                } else {
                    baseMatch.customChainageText
                }
            )
        } else {
            baseMatch
        }

        return baseSnapshot.copy(
            timestamp = frameWallMs,
            location = sample.location,
            bearing = sample.bearingDegrees ?: baseSnapshot.bearing,
            lastValidLocation = sample.location ?: baseSnapshot.lastValidLocation,
            lastValidBearing = sample.bearingDegrees ?: baseSnapshot.lastValidBearing,
            isGpsRetained = sample.isGpsRetained,
            matchResult = updatedMatch
        )
    }

    /**
     * Lightweight check returning the current rounded display chainage metre without allocating
     * a [CaptureSnapshot] or formatted [String] (used by dirty-check on idle frames).
     */
    fun peekDisplayChainageMetres(frameWallMs: Long): Long {
        synchronized(lock) {
            val mm = computeExtrapolatedMmLocked(frameWallMs) ?: anchorSmoothedChainageMm ?: return Long.MIN_VALUE
            return mm / Chainage.MILLIMETRES_PER_METRE
        }
    }

    /**
     * Lightweight coordinate check in E5 units (1e-5 degree ≈ 1.1m) without allocating strings.
     */
    fun peekLocationE5(frameWallMs: Long): Long {
        synchronized(lock) {
            val loc = computeExtrapolatedLocationLocked(frameWallMs) ?: anchorLocation ?: return Long.MIN_VALUE
            val latE5 = (loc.latitude * 100_000.0).roundToLong()
            val lngE5 = (loc.longitude * 100_000.0).roundToLong()
            return (latE5 shl 32) xor (lngE5 and 0xFFFFFFFFL)
        }
    }

    private fun computeExtrapolatedMmLocked(frameWallMs: Long): Long? {
        val baseMm = anchorSmoothedChainageMm ?: return null
        if (!anchorIsLiveReliable) return baseMm
        val dirSign = directionSign(anchorDirection)
        if (dirSign == 0L) return baseMm
        if (anchorSpeedMps <= STATIONARY_SPEED_MPS) return baseMm

        val extraMs = (frameWallMs - anchorWallMs).coerceIn(0L, MAX_EXTRAPOLATION_MS)
        if (extraMs <= 0L) return baseMm

        // Use smoothed velocity when consistent with direction; otherwise fall back to GPS speed * sign
        val effectiveVelMmPerSec = if (smoothedVelocityMmPerSec * dirSign > 200.0) {
            smoothedVelocityMmPerSec
        } else {
            anchorSpeedMps.toDouble() * 1000.0 * dirSign
        }
        val deltaMm = (effectiveVelMmPerSec * (extraMs / 1000.0)).roundToLong()
        return (baseMm + deltaMm).coerceAtLeast(0L)
    }

    private fun computeExtrapolatedLocationLocked(frameWallMs: Long): GeoPoint? {
        val loc = anchorLocation ?: return null
        if (!anchorIsLiveReliable || anchorSpeedMps <= STATIONARY_SPEED_MPS) return loc
        val bearing = anchorBearingDeg ?: return loc
        val extraMs = (frameWallMs - anchorWallMs).coerceIn(0L, MAX_EXTRAPOLATION_MS)
        if (extraMs <= 0L) return loc

        val distMetres = (extraMs / 1000.0) * anchorSpeedMps.toDouble()
        val bRad = Math.toRadians(bearing.toDouble())
        val dLat = (distMetres * cos(bRad)) / GeoUtils.EARTH_RADIUS_METRES
        val cosLat = cos(Math.toRadians(loc.latitude)).let { if (abs(it) < 1e-6) 1e-6 else it }
        val dLng = (distMetres * sin(bRad)) / (GeoUtils.EARTH_RADIUS_METRES * cosLat)
        return GeoPoint(
            latitude = loc.latitude + Math.toDegrees(dLat),
            longitude = loc.longitude + Math.toDegrees(dLng),
            altitude = loc.altitude
        )
    }

    private fun computeSeedVelocityMmPerSec(speedMps: Float, direction: TravelChainageDirection): Double {
        if (speedMps <= STATIONARY_SPEED_MPS) return 0.0
        val sign = directionSign(direction)
        return if (sign == 0L) 0.0 else speedMps.toDouble() * 1000.0 * sign
    }

    private fun directionSign(direction: TravelChainageDirection): Long = when (direction) {
        TravelChainageDirection.FORWARD -> 1L
        TravelChainageDirection.REVERSE -> -1L
        TravelChainageDirection.STATIONARY,
        TravelChainageDirection.UNKNOWN -> 0L
    }
}
