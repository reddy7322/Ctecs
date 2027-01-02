package com.example.ui.home

import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.Channel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import com.example.ui.map.KmzCentrelineMiniMapEngine
import com.example.ui.map.MiniMapViewportMath
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Layer 1 — Measurement Layer (authoritative, immutable, never modified by animation).
 */
@Immutable
data class AuthoritativeChainageMeasurement(
    val metres: Double?,
    val speedMps: Float?,
    val timestampMs: Long,
    val accuracyMetres: Float?,
    val isGpsStaleOrUnavailable: Boolean,
    val isExplicitReverse: Boolean = false,
    val isManualOverride: Boolean = false,
    val isStationary: Boolean = false
)

/**
 * Layer 2 — Presentation Layer snapshot (strictly for visual rendering, never used for survey records).
 */
@Immutable
data class PresentationChainageSnapshot(
    val authoritativeMetres: Double?,
    val displayMetres: Double?,
    val authoritativeText: String,
    val isExtrapolating: Boolean,
    val isReverseMovement: Boolean,
    val isSettled: Boolean
)

/**
 * Adaptive motion quality profile respecting system reduced-motion accessibility settings,
 * device refresh rate (60/90/120/144 Hz), and host lifecycle state.
 * Never claims a guaranteed frame rate — adapts animation responsiveness and pauses cleanly when inactive.
 */
@Immutable
data class HomeMotionProfile(
    val isLifecycleResumed: Boolean,
    val isVisible: Boolean,
    val animationsSettingEnabled: Boolean,
    val systemReducedMotion: Boolean,
    val displayRefreshRateHz: Float
) {
    val shouldAnimate: Boolean
        get() = isLifecycleResumed && isVisible && animationsSettingEnabled && !systemReducedMotion

    val isHighRefreshDisplay: Boolean
        get() = displayRefreshRateHz >= 85f
}

/**
 * Observes host lifecycle, visibility, app preference, system ANIMATOR_DURATION_SCALE,
 * and active display refresh rate via [DisplayManager] (API 24–37+ safe).
 */
@Composable
fun rememberHomeMotionProfile(
    isVisible: Boolean,
    animationsEnabled: Boolean
): HomeMotionProfile {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var systemReducedMotion by remember(context) {
        mutableStateOf(readSystemReducedMotion(context))
    }
    var refreshRateHz by remember(context) {
        mutableFloatStateOf(readDefaultDisplayRefreshRateHz(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    systemReducedMotion = readSystemReducedMotion(context)
                    refreshRateHz = readDefaultDisplayRefreshRateHz(context)
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return remember(isResumed, isVisible, animationsEnabled, systemReducedMotion, refreshRateHz) {
        HomeMotionProfile(
            isLifecycleResumed = isResumed,
            isVisible = isVisible,
            animationsSettingEnabled = animationsEnabled,
            systemReducedMotion = systemReducedMotion,
            displayRefreshRateHz = refreshRateHz
        )
    }
}

private fun readSystemReducedMotion(context: Context): Boolean {
    return try {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        scale <= 0.001f
    } catch (_: Throwable) {
        false
    }
}

private fun readDefaultDisplayRefreshRateHz(context: Context): Float {
    return try {
        val dm = context.getSystemService(DisplayManager::class.java)
        val rate = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
        if (rate.isFinite() && rate >= 24f) rate else 60f
    } catch (_: Throwable) {
        60f
    }
}

/**
 * Exact analytical critically-damped harmonic spring (`ζ = 1.0`, zero overshoot).
 *
 * Key engineering guarantees:
 * - Frame-rate independent: identical physical glide at 60 Hz, 90 Hz, 120 Hz, or 144 Hz.
 * - Retargeting NEVER restarts the animation: [setTarget] only updates [target],
 *   continuing seamlessly from the current [value] and [velocity].
 * - Monotonic convergence when moving toward a stationary target — never overshoots chainage or speed.
 */
@Stable
class CriticallyDampedDoubleState(
    initialValue: Double,
    val omega: Double = 9.0,
    val settleEpsilon: Double = 0.0005,
    val velocityEpsilon: Double = 0.001
) {
    var value: Double by mutableDoubleStateOf(initialValue)
        private set
    var target: Double = initialValue
        private set
    var velocity: Double = 0.0
        private set
    private var initialized: Boolean = initialValue.isFinite()
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    fun notifyWake() {
        wakeSignal.trySend(Unit)
    }

    suspend fun awaitWake() {
        wakeSignal.receive()
    }

    fun setTarget(nextTarget: Double, snapImmediately: Boolean = false) {
        if (!nextTarget.isFinite()) return
        if (!initialized || snapImmediately) {
            initialized = true
            value = nextTarget
            target = nextTarget
            velocity = 0.0
            return
        }
        if (target != nextTarget) {
            target = nextTarget
            wakeSignal.trySend(Unit)
        }
    }

    fun snapTo(exactValue: Double) {
        if (!exactValue.isFinite()) return
        initialized = true
        value = exactValue
        target = exactValue
        velocity = 0.0
    }

    val isSettled: Boolean
        get() = abs(target - value) <= settleEpsilon && abs(velocity) <= velocityEpsilon

    /**
     * Advances the spring analytically by [dtSeconds] (monotonic frame delta).
     * Returns true if still in motion.
     */
    fun step(dtSeconds: Double): Boolean {
        if (dtSeconds <= 0.0) return !isSettled
        val dt = dtSeconds.coerceIn(0.0001, 0.05)
        val displacement = value - target
        if (abs(displacement) <= settleEpsilon && abs(velocity) <= velocityEpsilon) {
            value = target
            velocity = 0.0
            return false
        }
        // Closed-form critically damped response: x(t) = target + (c1 + c2*t) * e^(-w*t)
        val w = omega
        val expTerm = exp(-w * dt)
        val c1 = displacement
        val c2 = velocity + w * displacement
        val nextDisp = (c1 + c2 * dt) * expTerm
        val nextVel = (c2 - w * (c1 + c2 * dt)) * expTerm

        val nextValue = target + nextDisp
        // Guard against any sub-epsilon floating overshoot on monotonic targets.
        value = if (
            (displacement > 0.0 && nextValue < target) ||
            (displacement < 0.0 && nextValue > target)
        ) {
            velocity = 0.0
            target
        } else {
            velocity = nextVel
            nextValue
        }
        return !isSettled
    }
}

/**
 * Float-friendly critically-damped wrapper delegating to [CriticallyDampedDoubleState]
 * for speed, rotation, camera offsets, distance pills, and progress bars.
 */
@Stable
class CriticallyDampedFloatState(
    initialValue: Float,
    omega: Double = 9.0,
    settleEpsilon: Double = 0.001,
    velocityEpsilon: Double = 0.005
) {
    private val inner = CriticallyDampedDoubleState(
        initialValue = initialValue.toDouble(),
        omega = omega,
        settleEpsilon = settleEpsilon,
        velocityEpsilon = velocityEpsilon
    )

    var value: Float by mutableFloatStateOf(initialValue)
        private set

    val target: Float
        get() = inner.target.toFloat()

    val isSettled: Boolean
        get() = inner.isSettled

    suspend fun awaitWake() = inner.awaitWake()

    fun setTarget(nextTarget: Float, snapImmediately: Boolean = false) {
        if (!nextTarget.isFinite()) return
        inner.setTarget(nextTarget.toDouble(), snapImmediately)
        if (snapImmediately) {
            value = inner.value.toFloat()
        }
    }

    fun snapTo(exactValue: Float) {
        if (!exactValue.isFinite()) return
        inner.snapTo(exactValue.toDouble())
        value = inner.value.toFloat()
    }

    fun step(dtSeconds: Double): Boolean {
        val moving = inner.step(dtSeconds)
        val next = inner.value.toFloat()
        if (next != value) {
            value = next
        }
        return moving
    }
}

/**
 * Continuous angular presentation state handling the 0°/360° boundary seamlessly
 * with deadband suppression, stationary heading retention, and zero restart on rapid updates.
 */
@Stable
class ContinuousAngularState(
    initialAngleDeg: Float = 0f,
    omega: Double = 7.8
) {
    private val spring = CriticallyDampedFloatState(
        initialValue = initialAngleDeg,
        omega = omega,
        settleEpsilon = 0.03,
        velocityEpsilon = 0.05
    )
    private var initialized: Boolean = false
    private var lastRawTargetDeg: Float = initialAngleDeg

    val angleDeg: Float
        get() = spring.value

    val isSettled: Boolean
        get() = spring.isSettled

    suspend fun awaitWake() = spring.awaitWake()

    fun updateTargetDegrees(
        incomingAngleDeg: Float,
        shouldAnimate: Boolean,
        deadbandDeg: Float = 0.0f
    ) {
        if (!incomingAngleDeg.isFinite()) return
        if (!initialized) {
            initialized = true
            lastRawTargetDeg = incomingAngleDeg
            spring.snapTo(incomingAngleDeg)
            return
        }
        val unwrapped = MiniMapViewportMath.unwrapShortestAngle(lastRawTargetDeg, incomingAngleDeg)
        if (deadbandDeg > 0f && abs(unwrapped - lastRawTargetDeg) < deadbandDeg) {
            return
        }
        lastRawTargetDeg = unwrapped
        spring.setTarget(unwrapped, snapImmediately = !shouldAnimate)
    }

    fun step(dtSeconds: Double): Boolean = spring.step(dtSeconds)
}

/**
 * Continuous 3-layer chainage presentation engine:
 * 1. Stores the authentic [AuthoritativeChainageMeasurement] separately and untouched.
 * 2. Computes a strictly bounded display-only estimate between validated GPS fixes
 *    (stops immediately when stale, stationary, poor accuracy, or manual override).
 * 3. Smoothly interpolates [displayMetres] using a zero-overshoot critically-damped spring
 *    whose target updates in-place without ever restarting the animation loop.
 */
@Stable
class ContinuousChainagePresentationEngine(
    initialMetres: Double? = null
) {
    private val spring = CriticallyDampedDoubleState(
        initialValue = initialMetres ?: 0.0,
        omega = 8.4,
        settleEpsilon = 0.008,
        velocityEpsilon = 0.01
    )
    private val reconciler = ChainageAnimationController()
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    suspend fun awaitWake() = wakeSignal.receive()

    private var latestMeasurement: AuthoritativeChainageMeasurement? = null
    private var validatedMetres: Double? = initialMetres
    private var directionSign: Int = 1
    private var hasInitializedDisplay: Boolean = initialMetres != null

    var displayMetres: Double? by mutableStateOf(initialMetres)
        private set
    var isExtrapolating: Boolean by mutableStateOf(false)
        private set
    var isReverseMovement: Boolean by mutableStateOf(false)
        private set

    val authoritativeMetres: Double?
        get() = latestMeasurement?.metres

    val isSettled: Boolean
        get() = (!hasInitializedDisplay || spring.isSettled) && !isExtrapolating

    companion object {
        const val MAX_EXTRAPOLATION_AGE_MS: Long = ChainageAnimationController.MAX_EXTRAPOLATION_AGE_MS
        const val MAX_EXTRAPOLATION_LEAD_METRES: Double = 18.0
        const val LARGE_TELEPORT_SNAP_METRES: Double = 120.0
    }

    /**
     * Feeds a new authentic measurement into the engine.
     * NEVER resets the active spring interpolation unless a route reset or >120 m jump occurs.
     */
    fun onMeasurement(
        measurement: AuthoritativeChainageMeasurement,
        snapImmediately: Boolean = false
    ) {
        val previousValidated = validatedMetres
        latestMeasurement = measurement

        val rawMetres = measurement.metres
        if (rawMetres == null || !rawMetres.isFinite()) {
            validatedMetres = null
            hasInitializedDisplay = false
            displayMetres = null
            isExtrapolating = false
            reconciler.reconcileAuthoritativeMetres(
                authoritativeMetres = null,
                timestampMs = measurement.timestampMs,
                isGpsStaleOrUnavailable = true
            )
            return
        }

        val reconciled = reconciler.reconcileAuthoritativeMetres(
            authoritativeMetres = rawMetres,
            timestampMs = measurement.timestampMs,
            isGpsStaleOrUnavailable = measurement.isGpsStaleOrUnavailable || measurement.isManualOverride,
            isExplicitReverse = measurement.isExplicitReverse
        ) ?: rawMetres

        if (previousValidated != null) {
            val delta = reconciled - previousValidated
            when {
                measurement.isExplicitReverse -> {
                    directionSign = -1
                    isReverseMovement = true
                }
                delta <= -ChainageAnimationController.REVERSE_CONFIRM_METRES -> {
                    directionSign = -1
                    isReverseMovement = true
                }
                delta >= ChainageAnimationController.REVERSE_CONFIRM_METRES -> {
                    directionSign = 1
                    isReverseMovement = false
                }
            }
        } else {
            directionSign = if (measurement.isExplicitReverse) -1 else 1
            isReverseMovement = measurement.isExplicitReverse
        }

        validatedMetres = reconciled

        val isTeleport = previousValidated != null && abs(reconciled - previousValidated) > LARGE_TELEPORT_SNAP_METRES
        val mustSnap = !hasInitializedDisplay || snapImmediately || measurement.isManualOverride || isTeleport

        if (mustSnap) {
            hasInitializedDisplay = true
            spring.snapTo(reconciled)
            displayMetres = reconciled
            isExtrapolating = false
        } else {
            // Only update the destination — never restart from zero or discard velocity!
            spring.setTarget(reconciled, snapImmediately = false)
            wakeSignal.trySend(Unit)
        }
    }

    /**
     * Advances the presentation engine on a monotonic frame tick (`withFrameNanos`).
     * Uses wall-clock [nowMs] solely for bounded extrapolation expiration against [latestMeasurement].
     */
    fun step(dtSeconds: Double, nowMs: Long, animationsEnabled: Boolean): Boolean {
        val validated = validatedMetres ?: return false
        val meas = latestMeasurement ?: return false

        val canExtrapolate = animationsEnabled &&
            !meas.isGpsStaleOrUnavailable &&
            !meas.isManualOverride &&
            !meas.isStationary &&
            (meas.accuracyMetres == null || !meas.accuracyMetres.isFinite() || meas.accuracyMetres <= 30f) &&
            meas.speedMps != null && meas.speedMps.isFinite() && meas.speedMps >= 0.7f

        val boundedTarget = if (canExtrapolate) {
            val estimated = reconciler.computeBoundedDisplayMetres(
                validatedMetres = validated,
                speedMps = meas.speedMps,
                nowMs = nowMs,
                isGpsStale = false,
                directionSign = directionSign
            )
            // Keep monotonic lead bounded within ±MAX_EXTRAPOLATION_LEAD_METRES.
            val delta = (estimated - validated).coerceIn(-MAX_EXTRAPOLATION_LEAD_METRES, MAX_EXTRAPOLATION_LEAD_METRES)
            val nextEst = validated + delta
            isExtrapolating = abs(delta) >= 0.08
            nextEst
        } else {
            isExtrapolating = false
            validated
        }

        if (!animationsEnabled) {
            spring.snapTo(validated)
            displayMetres = validated
            return false
        }

        spring.setTarget(boundedTarget, snapImmediately = false)
        val moving = spring.step(dtSeconds)
        displayMetres = spring.value
        return moving || isExtrapolating
    }

    /**
     * Returns true when a spring glide or bounded active extrapolation still needs frame ticks.
     */
    fun needsFrames(animationsEnabled: Boolean): Boolean {
        if (!animationsEnabled) return false
        val validated = validatedMetres ?: return false
        val meas = latestMeasurement ?: return false
        val canExtrapolate = !meas.isGpsStaleOrUnavailable &&
            !meas.isManualOverride &&
            !meas.isStationary &&
            (meas.accuracyMetres == null || !meas.accuracyMetres.isFinite() || meas.accuracyMetres <= 30f) &&
            meas.speedMps != null && meas.speedMps.isFinite() && meas.speedMps >= 0.7f
        if (!spring.isSettled) return true
        return canExtrapolate && isExtrapolating
    }
}

/**
 * Pure math helper converting a continuous chainage value (in metres, e.g. `167999.65`)
 * into smooth continuous odometer drum positions (`0.0..10.0`, wrapping modulo 10)
 * for each digit slot of a formatted chainage string like `"167+999"`.
 *
 * Key visual polish:
 * - When crossing `167+924.6 → 167+925.0`, ONLY the ones drum rotates through `4.6 → 5.0`.
 * - When crossing the km boundary `167+999.7 → 168+000.0`, the ones drum drives a smooth
 *   carry wave into tens, hundreds, and km digits simultaneously — unchanged digits (`1`, `6`)
 *   remain 100% locked!
 * - Zero overshoot, zero blank frames, deterministic across any frame rate.
 */
object ContinuousDigitDrumMath {
    private val PLACE_VALUES = doubleArrayOf(
        1.0,
        10.0,
        100.0,
        1_000.0,
        10_000.0,
        100_000.0,
        1_000_000.0
    )

    /**
     * Computes the continuous drum wheel coordinate `[0, 10)` for the digit representing
     * `10^placeIndex` (0 = ones metre, 1 = tens metre, 2 = hundreds metre, 3 = km ones, ...).
     * Carries smoothly during the final `[0.0 .. 1.0)` of the lower place rolling from `9 -> 0`.
     */
    fun wheelPositionForPlace(continuousMetres: Double, placeIndex: Int): Double {
        if (!continuousMetres.isFinite() || placeIndex < 0 || placeIndex >= PLACE_VALUES.size) {
            return 0.0
        }
        val safeMetres = abs(continuousMetres)
        val placeValue = PLACE_VALUES[placeIndex]
        val digitFloat = floor(safeMetres / placeValue) % 10.0
        if (placeIndex == 0) {
            val frac = safeMetres - floor(safeMetres)
            return normalizeWheel(digitFloat + smoothCarryCurve(frac))
        }
        // Carry only happens when all lower places are in their rolling 9->0 transition window.
        val lowerPlaceValue = placeValue
        val remainderInPlace = safeMetres % lowerPlaceValue
        val carryStart = lowerPlaceValue - 1.0
        return if (remainderInPlace >= carryStart) {
            val frac = (remainderInPlace - carryStart).coerceIn(0.0, 1.0)
            normalizeWheel(digitFloat + smoothCarryCurve(frac))
        } else {
            normalizeWheel(digitFloat)
        }
    }

    /**
     * Smooth monotonic carry curve (`smoothstep` clamped to `[0, 1]`) with zero overshoot.
     */
    fun smoothCarryCurve(t: Double): Double {
        val c = t.coerceIn(0.0, 1.0)
        return c * c * (3.0 - 2.0 * c)
    }

    fun normalizeWheel(position: Double): Double {
        val mod = position % 10.0
        return if (mod < 0.0) mod + 10.0 else mod
    }

    /**
     * Formats integer rounded metres into standard highway chainage format (`"167+924"`).
     */
    fun formatMetresAsChainage(metres: Double): String {
        val total = abs(floor(metres + 1e-6)).toLong()
        val km = total / 1_000L
        val m = total % 1_000L
        val sign = if (metres < -0.5) "-" else ""
        return "$sign$km+${m.toString().padStart(3, '0')}"
    }
}

/**
 * Frame-clock-driven GPS marker & optional mini-map camera follow state.
 * Uses persistent critically-damped local-metre springs so rapid GPS updates
 * smoothly retarget velocity inside a single frame loop (ZERO coroutine restarts!).
 */
@Stable
class ContinuousGeoMotionState(
    initialRouteId: String?,
    positionOmega: Double = 6.2,
    val stationaryDeadbandMetres: Double = 1.5
) {
    var routeId: String? = initialRouteId
        private set
    var anchorGeo: GeoPoint? by mutableStateOf(null)
        private set

    private val dxSpring = CriticallyDampedDoubleState(0.0, omega = positionOmega, settleEpsilon = 0.02, velocityEpsilon = 0.02)
    private val dySpring = CriticallyDampedDoubleState(0.0, omega = positionOmega, settleEpsilon = 0.02, velocityEpsilon = 0.02)

    private var lastTargetX: Double = 0.0
    private var lastTargetY: Double = 0.0
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    val isSettled: Boolean
        get() = dxSpring.isSettled && dySpring.isSettled

    suspend fun awaitWake() = wakeSignal.receive()

    fun notifyWake() {
        wakeSignal.trySend(Unit)
    }

    fun resetIfRouteChanged(nextRouteId: String?) {
        if (routeId != nextRouteId) {
            routeId = nextRouteId
            anchorGeo = null
            lastTargetX = 0.0
            lastTargetY = 0.0
            dxSpring.snapTo(0.0)
            dySpring.snapTo(0.0)
        }
    }

    fun updateTarget(
        location: GeoPoint?,
        isStationary: Boolean,
        shouldAnimate: Boolean,
        isPoorAccuracySafetyHold: Boolean = false
    ) {
        val loc = location ?: return
        val currentAnchor = anchorGeo
        if (currentAnchor == null || GeoUtils.distanceMetres(currentAnchor, loc) > 25_000.0) {
            anchorGeo = loc
            lastTargetX = 0.0
            lastTargetY = 0.0
            dxSpring.snapTo(0.0)
            dySpring.snapTo(0.0)
            return
        }

        val projected = KmzCentrelineMiniMapEngine.projectToLocalMetres(loc, currentAnchor)
        val nextX = projected.xMetres
        val nextY = projected.yMetres
        val deltaMetres = hypot(nextX - lastTargetX, nextY - lastTargetY)

        // Calm stationary deadband & safety hold against noisy poor-accuracy jumps.
        if (isStationary && deltaMetres < stationaryDeadbandMetres && (lastTargetX != 0.0 || lastTargetY != 0.0)) {
            return
        }
        if (isPoorAccuracySafetyHold && deltaMetres < 12.0 && (lastTargetX != 0.0 || lastTargetY != 0.0)) {
            return
        }

        lastTargetX = nextX
        lastTargetY = nextY
        val snap = !shouldAnimate || deltaMetres > 1_200.0
        dxSpring.setTarget(nextX, snapImmediately = snap)
        dySpring.setTarget(nextY, snapImmediately = snap)
        if (!snap && (!dxSpring.isSettled || !dySpring.isSettled)) {
            wakeSignal.trySend(Unit)
        }
    }

    fun step(dtSeconds: Double): Boolean {
        val mx = dxSpring.step(dtSeconds)
        val my = dySpring.step(dtSeconds)
        return mx || my
    }

    fun resolveDrawGeo(fallbackLocation: GeoPoint?): GeoPoint? {
        val anchor = anchorGeo ?: return fallbackLocation
        val cosLat = cos(Math.toRadians(anchor.latitude)).coerceAtLeast(0.1)
        return GeoPoint(
            latitude = (anchor.latitude - dySpring.value / 110_540.0).coerceIn(-85.05, 85.05),
            longitude = anchor.longitude + dxSpring.value / (111_320.0 * cosLat)
        )
    }
}

/**
 * Single event-woken monotonic frame-clock loop helper.
 *
 * - Runs `withFrameNanos` continuously ONLY while [hasWork] returns true (60/90/120/144 Hz).
 * - Immediately parks on [awaitWake] once every spring settles so idle CPU/Choreographer usage is 0%
 *   and Compose `waitForIdle()` completes cleanly without hanging.
 * - Never restarts the coroutine when new GPS/speed/compass/chainage targets arrive.
 */
@Composable
fun RunContinuousFrameClock(
    active: Boolean,
    key: Any? = Unit,
    hasWork: () -> Boolean,
    awaitWake: suspend () -> Unit,
    onFrame: (dtSeconds: Double, nowMs: Long) -> Boolean
) {
    val latestHasWork = androidx.compose.runtime.rememberUpdatedState(hasWork)
    val latestAwaitWake = androidx.compose.runtime.rememberUpdatedState(awaitWake)
    val latestOnFrame = androidx.compose.runtime.rememberUpdatedState(onFrame)
    androidx.compose.runtime.LaunchedEffect(active, key) {
        if (!active) return@LaunchedEffect
        while (true) {
            if (!latestHasWork.value()) {
                latestAwaitWake.value()
                continue
            }
            var lastFrameNanos = 0L
            while (latestHasWork.value()) {
                var keepGoing = false
                withFrameNanos { frameNanos ->
                    val dtSeconds = if (lastFrameNanos == 0L) {
                        1.0 / 60.0
                    } else {
                        ((frameNanos - lastFrameNanos) / 1_000_000_000.0).coerceIn(0.001, 0.05)
                    }
                    lastFrameNanos = frameNanos
                    keepGoing = latestOnFrame.value(dtSeconds, System.currentTimeMillis())
                }
                if (!keepGoing) break
            }
        }
    }
}

/**
 * Single-coroutine critically-damped speed presentation state (retargets without restarting).
 */
@Composable
fun rememberContinuousSpeedState(
    rawSpeedKmh: Float,
    animationsEnabled: Boolean = true
): androidx.compose.runtime.State<Float> {
    val filter = remember { SpeedAnimationController() }
    val filteredTarget = remember(rawSpeedKmh) { filter.filterForDisplay(rawSpeedKmh) }
    val spring = remember {
        CriticallyDampedFloatState(
            initialValue = filteredTarget,
            omega = 8.5,
            settleEpsilon = 0.05,
            velocityEpsilon = 0.08
        )
    }
    androidx.compose.runtime.SideEffect {
        spring.setTarget(filteredTarget, snapImmediately = !animationsEnabled)
    }
    RunContinuousFrameClock(
        active = animationsEnabled,
        key = spring,
        hasWork = { !spring.isSettled },
        awaitWake = { spring.awaitWake() }
    ) { dt, _ ->
        spring.step(dt)
    }
    return remember(spring, filteredTarget, animationsEnabled) {
        androidx.compose.runtime.derivedStateOf {
            if (animationsEnabled) spring.value else filteredTarget
        }
    }
}

/**
 * Single-coroutine critically-damped angular compass rotation state.
 * Handles 359°↔0° shortest path cleanly and NEVER restarts on rapid sensor updates.
 */
@Composable
fun rememberContinuousCompassState(
    targetAngleDeg: Float,
    shouldAnimate: Boolean
): androidx.compose.runtime.State<Float> {
    val angular = remember { ContinuousAngularState(initialAngleDeg = targetAngleDeg, omega = 7.4) }
    androidx.compose.runtime.SideEffect {
        angular.updateTargetDegrees(targetAngleDeg, shouldAnimate = shouldAnimate)
    }
    RunContinuousFrameClock(
        active = shouldAnimate,
        key = angular,
        hasWork = { !angular.isSettled },
        awaitWake = { angular.awaitWake() }
    ) { dt, _ ->
        angular.step(dt)
    }
    return remember(angular, targetAngleDeg, shouldAnimate) {
        androidx.compose.runtime.derivedStateOf {
            if (shouldAnimate) angular.angleDeg else targetAngleDeg
        }
    }
}
