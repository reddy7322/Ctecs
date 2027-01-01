package com.example.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.location.LocationStatus
import com.example.model.GeoPoint
import com.example.ui.map.KmzCentrelineMiniMapEngine
import com.example.ui.map.MiniMapViewportMath
import com.example.geo.GeoUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Unified GPS visual signal state used to show calm status transitions
 * instead of blinking or hiding the marker during temporary signal dips.
 */
enum class HomeGpsVisualState {
    ACQUIRING,
    AVAILABLE,
    WEAK,
    UNAVAILABLE
}

/**
 * Resolves a calm, non-flashing visual GPS state from raw location telemetry.
 */
fun resolveHomeGpsVisualState(
    hasFix: Boolean,
    accuracyMetres: Float,
    isStaleOrUnavailable: Boolean,
    status: LocationStatus? = null
): HomeGpsVisualState = when {
    status == LocationStatus.DISABLED || (isStaleOrUnavailable && !hasFix) -> HomeGpsVisualState.UNAVAILABLE
    !hasFix -> HomeGpsVisualState.ACQUIRING
    isStaleOrUnavailable ||
        status == LocationStatus.STALE ||
        status == LocationStatus.POOR_ACCURACY ||
        (accuracyMetres.isFinite() && accuracyMetres > 25f) -> HomeGpsVisualState.WEAK
    else -> HomeGpsVisualState.AVAILABLE
}

/**
 * Tracks whether the host Lifecycle is currently resumed and the target UI surface is visible.
 * Ensures animation loops pause cleanly in background, AOD, or when hidden behind another screen.
 */
@Composable
fun rememberHomeLifecycleActive(isVisible: Boolean): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isVisible && isResumed
}

/**
 * Shared immutable ambient draw-phase animation state streams.
 * Reading these values strictly inside Canvas / graphicsLayer avoids 60 FPS recompositions
 * across Home screen composables.
 */
@Stable
class HomeAmbientAnimationController(
    val gpsPulsePhase: State<Float>?,
    val statusBulbAlpha: State<Float>?,
    val milestoneGlowPhase: State<Float>?
)

/**
 * Creates a single lifecycle-aware infinite animation transition shared by calm ambient
 * Home indicators. Never restarts when GPS fixes, chainage values, or weather updates arrive.
 */
@Composable
fun rememberHomeAmbientAnimationController(
    active: Boolean,
    includeMilestoneGlow: Boolean = false
): HomeAmbientAnimationController {
    val transition = if (active) {
        rememberInfiniteTransition(label = "home_shared_ambient_controller")
    } else {
        null
    }
    val gpsPulsePhase = transition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ambient_gps_pulse_phase"
    )
    // Calm instrument breathing (0.68..1.0) rather than aggressive flashing (0.28..1.0).
    val statusBulbAlpha = transition?.animateFloat(
        initialValue = 0.68f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ambient_status_bulb_alpha"
    )
    val milestoneGlowPhase = if (transition != null && includeMilestoneGlow) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "ambient_milestone_glow_phase"
        )
    } else {
        null
    }
    return remember(gpsPulsePhase, statusBulbAlpha, milestoneGlowPhase) {
        HomeAmbientAnimationController(
            gpsPulsePhase = gpsPulsePhase,
            statusBulbAlpha = statusBulbAlpha,
            milestoneGlowPhase = milestoneGlowPhase
        )
    }
}

/**
 * Presentation-only chainage display state separating authoritative GPS measurements
 * from smoothed visual interpolation.
 */
@Immutable
data class DisplayChainageState(
    val authoritativeText: String,
    val displayText: String,
    val isExtrapolating: Boolean,
    val isReverseMovement: Boolean
)

/**
 * Independent controller for smooth, bounded chainage display reconciliation.
 * Never fabricates authoritative GPS data or modifies engineering chainage calculations;
 * only stabilizes visual display transitions between valid fixes and stops immediately
 * when GPS becomes stale.
 */
@Stable
class ChainageAnimationController {
    private var lastAuthoritativeMetres: Double? = null
    private var lastFixTimestampMs: Long = 0L
    private var lastDirectionSign: Int = 1

    companion object {
        const val MAX_EXTRAPOLATION_AGE_MS: Long = 2_500L
        const val MICRO_BACKWARD_JITTER_METRES: Double = 1.5
        const val REVERSE_CONFIRM_METRES: Double = 2.0
    }

    /**
     * Reconciles a validated authoritative chainage reading for display purposes only.
     * - Suppresses tiny backward micro-jitter (< 1.5 m) when moving forward so digits don't bounce.
     * - Immediately honors real reverse movement (>= 2.0 m opposite travel or explicit reverse flag).
     * - Clears stale tracking immediately when GPS is unavailable or stale.
     */
    fun reconcileAuthoritativeMetres(
        authoritativeMetres: Double?,
        timestampMs: Long,
        isGpsStaleOrUnavailable: Boolean,
        isExplicitReverse: Boolean = false
    ): Double? {
        if (authoritativeMetres == null || !authoritativeMetres.isFinite()) {
            lastAuthoritativeMetres = null
            lastFixTimestampMs = 0L
            return null
        }
        if (isGpsStaleOrUnavailable) {
            // Stop extrapolating when GPS is stale; display last validated value directly.
            lastFixTimestampMs = 0L
            return authoritativeMetres
        }
        val prev = lastAuthoritativeMetres
        if (prev == null) {
            lastAuthoritativeMetres = authoritativeMetres
            lastFixTimestampMs = timestampMs
            lastDirectionSign = if (isExplicitReverse) -1 else 1
            return authoritativeMetres
        }
        val delta = authoritativeMetres - prev
        val isSmallOppositeJitter = !isExplicitReverse &&
            ((lastDirectionSign >= 0 && delta < 0.0 && abs(delta) < MICRO_BACKWARD_JITTER_METRES) ||
                (lastDirectionSign < 0 && delta > 0.0 && abs(delta) < MICRO_BACKWARD_JITTER_METRES))
        if (isSmallOppositeJitter) {
            lastFixTimestampMs = timestampMs
            return prev
        }
        if (isExplicitReverse || abs(delta) >= REVERSE_CONFIRM_METRES) {
            lastDirectionSign = when {
                isExplicitReverse -> -1
                delta >= 0.0 -> 1
                else -> -1
            }
        }
        lastAuthoritativeMetres = authoritativeMetres
        lastFixTimestampMs = timestampMs
        return authoritativeMetres
    }

    /**
     * Optionally estimates a strictly bounded display-only chainage offset between valid GPS
     * fixes using the latest validated speed and travel direction. Stops automatically when
     * the fix is older than [MAX_EXTRAPOLATION_AGE_MS] or when speed is invalid/stationary.
     */
    fun computeBoundedDisplayMetres(
        validatedMetres: Double,
        speedMps: Float?,
        nowMs: Long,
        isGpsStale: Boolean,
        directionSign: Int = lastDirectionSign
    ): Double {
        if (isGpsStale || lastFixTimestampMs <= 0L || speedMps == null || !speedMps.isFinite() || speedMps < 0.5f) {
            return validatedMetres
        }
        val ageMs = (nowMs - lastFixTimestampMs).coerceAtLeast(0L)
        if (ageMs > MAX_EXTRAPOLATION_AGE_MS) {
            return validatedMetres
        }
        val clampedSec = (ageMs / 1000.0).coerceIn(0.0, MAX_EXTRAPOLATION_AGE_MS / 1000.0)
        val clampedSpeed = speedMps.toDouble().coerceIn(0.0, 55.0)
        // Bound forward visual glide to at most 18 m ahead of the last valid fix.
        val maxLeadMetres = (clampedSpeed * clampedSec).coerceIn(0.0, 18.0)
        val sign = if (directionSign < 0) -1.0 else 1.0
        return validatedMetres + sign * maxLeadMetres
    }
}

/**
 * Pure presentation-only speed smoothing controller.
 * Applies a small deadband to eliminate ±1 km/h GPS quantization flicker while preserving
 * responsiveness to real acceleration and braking. Never alters authoritative telemetry speed.
 */
@Stable
class SpeedAnimationController {
    private var lastDisplayKmh: Float = 0f
    private var initialized: Boolean = false

    fun filterForDisplay(rawSpeedKmh: Float, isStationaryDeadbandKmh: Float = 1.0f): Float {
        if (!rawSpeedKmh.isFinite() || rawSpeedKmh <= 0f || rawSpeedKmh < isStationaryDeadbandKmh) {
            initialized = false
            lastDisplayKmh = 0f
            return 0f
        }
        if (!initialized) {
            initialized = true
            lastDisplayKmh = rawSpeedKmh
            return rawSpeedKmh
        }
        val delta = rawSpeedKmh - lastDisplayKmh
        // Suppress tiny sub-0.6 km/h jitter so the rounded integer readout doesn't flicker back and forth.
        if (abs(delta) < 0.6f) {
            return lastDisplayKmh
        }
        // Guard against impossible single-frame GPS speed spikes (> 40 km/h instantaneous jump while moving).
        val boundedDelta = delta.coerceIn(-40f, 40f)
        val next = (lastDisplayKmh + boundedDelta).coerceAtLeast(0f)
        lastDisplayKmh = next
        return next
    }
}

/**
 * Remembers a smooth, non-flashing presentation speed value driven by [SpeedAnimationController].
 */
@Composable
fun rememberSmoothDisplaySpeed(
    rawSpeedKmh: Float,
    animationsEnabled: Boolean = true
): State<Float> {
    val controller = remember { SpeedAnimationController() }
    val filteredTarget = remember(rawSpeedKmh) {
        controller.filterForDisplay(rawSpeedKmh)
    }
    val anim = remember { Animatable(filteredTarget) }
    LaunchedEffect(filteredTarget, animationsEnabled) {
        if (!animationsEnabled) {
            anim.snapTo(filteredTarget)
        } else {
            anim.animateTo(
                targetValue = filteredTarget,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }
    return anim.asState()
}

/**
 * Independent compass and map bearing controller handling the 0°/360° boundary seamlessly
 * with jitter deadband and stationary heading retention.
 */
@Stable
class CompassAnimationController {
    private var lastStableBearingDeg: Float? = null
    private var unwrappedDegrees: Float = 0f
    private var initialized: Boolean = false

    fun updateBearing(
        incomingBearingDeg: Float?,
        isMovingForBearing: Boolean,
        jitterDeadbandDeg: Float = 1.2f
    ): Float? {
        val normalized = incomingBearingDeg?.takeIf { it.isFinite() }?.let {
            ((it % 360f) + 360f) % 360f
        }
        if (normalized == null) {
            return lastStableBearingDeg
        }
        val prev = lastStableBearingDeg
        if (prev == null) {
            lastStableBearingDeg = normalized
            return normalized
        }
        if (!isMovingForBearing) {
            return prev
        }
        val delta = abs(MiniMapViewportMath.unwrapShortestAngle(prev, normalized) - prev)
        if (delta >= jitterDeadbandDeg) {
            lastStableBearingDeg = normalized
        }
        return lastStableBearingDeg
    }

    fun unwrapRotation(targetAngleDeg: Float): Float {
        if (!initialized) {
            initialized = true
            unwrappedDegrees = targetAngleDeg
            return unwrappedDegrees
        }
        unwrappedDegrees = MiniMapViewportMath.unwrapShortestAngle(unwrappedDegrees, targetAngleDeg)
        return unwrappedDegrees
    }
}

/**
 * Independent, precision-safe GPS marker animation controller using local-metre offsets
 * relative to an anchor [GeoPoint]. Reuses persistent [Animatable] instances so rapid GPS
 * updates smoothly retarget velocity without restarting from zero or recreating animations.
 */
@Stable
class GpsMarkerAnimationController(initialRouteId: String?) {
    var routeId: String? = initialRouteId
        private set
    var anchorGeo: GeoPoint? by mutableStateOf(null)
        private set

    val dxMetres = Animatable(0f)
    val dyMetres = Animatable(0f)

    private var lastTargetX: Float = 0f
    private var lastTargetY: Float = 0f

    fun resetIfRouteChanged(nextRouteId: String?) {
        if (routeId != nextRouteId) {
            routeId = nextRouteId
            anchorGeo = null
            lastTargetX = 0f
            lastTargetY = 0f
        }
    }

    suspend fun updateTarget(
        location: GeoPoint?,
        isStationary: Boolean,
        shouldAnimate: Boolean
    ) {
        val loc = location ?: return
        val currentAnchor = anchorGeo
        if (currentAnchor == null || GeoUtils.distanceMetres(currentAnchor, loc) > 25_000.0) {
            anchorGeo = loc
            lastTargetX = 0f
            lastTargetY = 0f
            coroutineScope {
                launch { dxMetres.snapTo(0f) }
                launch { dyMetres.snapTo(0f) }
            }
            return
        }

        val projected = KmzCentrelineMiniMapEngine.projectToLocalMetres(loc, currentAnchor)
        val nextX = projected.xMetres.toFloat()
        val nextY = projected.yMetres.toFloat()
        val deltaMetres = hypot((nextX - lastTargetX).toDouble(), (nextY - lastTargetY).toDouble())

        // Visual-only micro-jitter deadband when stationary so the marker remains completely calm.
        if (isStationary && deltaMetres < 1.5 && (lastTargetX != 0f || lastTargetY != 0f)) {
            return
        }
        lastTargetX = nextX
        lastTargetY = nextY

        if (!shouldAnimate || deltaMetres > 1_200.0) {
            coroutineScope {
                launch { dxMetres.snapTo(nextX) }
                launch { dyMetres.snapTo(nextY) }
            }
        } else {
            // Smoothly retarget active springs preserving velocity (never resets to 0).
            val spec = spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessLow
            )
            coroutineScope {
                launch { dxMetres.animateTo(nextX, spec) }
                launch { dyMetres.animateTo(nextY, spec) }
            }
        }
    }

    /**
     * Resolves the current interpolated [GeoPoint] strictly for Canvas draw phase.
     * Returns null only when no valid anchor has ever been received.
     */
    fun resolveDrawGeo(fallbackLocation: GeoPoint?): GeoPoint? {
        val anchor = anchorGeo ?: return fallbackLocation
        val cosLat = cos(Math.toRadians(anchor.latitude)).coerceAtLeast(0.1)
        return GeoPoint(
            latitude = (anchor.latitude - dyMetres.value.toDouble() / 110_540.0).coerceIn(-85.05, 85.05),
            longitude = anchor.longitude + dxMetres.value.toDouble() / (111_320.0 * cosLat)
        )
    }
}

/**
 * Computes a shortest-path unwrapped target for compass rotation with smooth spring interpolation.
 */
@Composable
fun rememberSmoothCompassRotation(
    targetAngleDeg: Float,
    shouldAnimate: Boolean
): State<Float> {
    val controller = remember { CompassAnimationController() }
    val anim = remember { Animatable(controller.unwrapRotation(targetAngleDeg)) }
    LaunchedEffect(targetAngleDeg, shouldAnimate) {
        val next = controller.unwrapRotation(targetAngleDeg)
        if (!shouldAnimate) {
            anim.snapTo(next)
        } else {
            anim.animateTo(
                targetValue = next,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }
    return anim.asState()
}

/**
 * Tracks a smooth, stable bearing with stationary hold and jitter deadband.
 */
@Composable
fun rememberStableBearing(
    routeId: String?,
    incomingBearingDeg: Float?,
    isMovingForBearing: Boolean
): Float? {
    val controller = remember(routeId) { CompassAnimationController() }
    var stableBearing by remember(routeId) { mutableStateOf<Float?>(null) }
    LaunchedEffect(incomingBearingDeg, isMovingForBearing) {
        val next = controller.updateBearing(
            incomingBearingDeg = incomingBearingDeg,
            isMovingForBearing = isMovingForBearing
        )
        if (next != stableBearing) {
            stableBearing = next
        }
    }
    return stableBearing ?: incomingBearingDeg?.takeIf { it.isFinite() }?.let { ((it % 360f) + 360f) % 360f }
}

/**
 * Convenience helper exposing a single remembered [mutableFloatStateOf] safely inside Compose.
 */
@Composable
internal fun rememberSmoothOpacityState(
    active: Boolean,
    dimAlpha: Float = 0.72f
): State<Float> {
    val target = if (active) 1f else dimAlpha
    val anim = remember { Animatable(target) }
    LaunchedEffect(target) {
        anim.animateTo(
            targetValue = target,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
        )
    }
    return anim.asState()
}
