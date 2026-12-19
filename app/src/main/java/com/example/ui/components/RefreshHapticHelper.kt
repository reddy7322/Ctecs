package com.example.ui.components

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.settings.isSystemReducedMotionEnabled
import java.util.concurrent.atomic.AtomicLong

/**
 * Centralized native Android haptic feedback helper for user-initiated Refresh actions
 * across CTECS (Calibration, GPS/Home, Projects, Survey, Camera, Weather, Settings).
 *
 * Guarantees:
 * - Uses native Android lightweight UI haptic APIs (HapticFeedbackConstants / EFFECT_TICK).
 * - Respects Android system vibration & haptic settings.
 * - Debounces repeated taps within [MIN_COOLDOWN_MS] to prevent excessive vibration or overlap.
 * - Never triggered on background/automatic refreshes; only explicit user tap/gesture.
 * - Non-blocking and exception-safe so camera capture, video recording, and GPS are never affected.
 */
object RefreshHapticHelper {

    internal const val MIN_COOLDOWN_MS = 320L
    private const val FALLBACK_TICK_MS = 12L
    private const val FALLBACK_TICK_AMPLITUDE = 90

    private val lastRefreshHapticElapsedMs = AtomicLong(-1L)

    fun isSystemHapticAllowed(context: Context): Boolean {
        return try {
            val resolver = context.contentResolver ?: return true
            @Suppress("DEPRECATION")
            val touchEnabled = Settings.System.getInt(
                resolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1
            )
            if (touchEnabled == 0) return false

            val intensity = Settings.System.getInt(
                resolver,
                "haptic_feedback_intensity",
                1
            )
            intensity > 0
        } catch (_: Throwable) {
            true
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveVibrator(context: Context): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Triggers a short, subtle native UI haptic tick for an explicit user refresh action.
     * Returns `true` if feedback was dispatched, `false` if debounced, disabled by system settings,
     * or unavailable on the device.
     */
    @Suppress("DEPRECATION")
    fun triggerRefreshHaptic(
        context: Context,
        view: View? = null,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (!isSystemHapticAllowed(context)) return false

        while (true) {
            val prev = lastRefreshHapticElapsedMs.get()
            if (prev >= 0L && nowElapsedMs - prev in 0L until MIN_COOLDOWN_MS) {
                return false
            }
            if (lastRefreshHapticElapsedMs.compareAndSet(prev, nowElapsedMs)) {
                break
            }
        }

        // Prefer lightweight native Android View UI haptic tick when a View is attached
        if (view != null) {
            try {
                val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    HapticFeedbackConstants.CONTEXT_CLICK
                } else {
                    HapticFeedbackConstants.CLOCK_TICK
                }
                if (view.performHapticFeedback(constant)) {
                    return true
                }
            } catch (_: Throwable) {
                // Fall back to lightweight Vibrator tick below
            }
        }

        val vibrator = resolveVibrator(context) ?: return false
        if (!vibrator.hasVibrator()) return false

        return try {
            val effect = createSubtleTickEffect(vibrator)
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && effect != null -> {
                    val attrs = VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_TOUCH)
                        .build()
                    vibrator.vibrate(effect, attrs)
                }
                effect != null -> {
                    vibrator.vibrate(effect)
                }
                else -> {
                    vibrator.vibrate(FALLBACK_TICK_MS)
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun createSubtleTickEffect(vibrator: Vibrator): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            } catch (_: Throwable) {
                // Fall back to gentle short one-shot
            }
        }
        val amp = if (vibrator.hasAmplitudeControl()) {
            FALLBACK_TICK_AMPLITUDE
        } else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }
        return VibrationEffect.createOneShot(FALLBACK_TICK_MS, amp)
    }

    internal fun resetCooldownForTesting() {
        lastRefreshHapticElapsedMs.set(-1L)
    }
}

/**
 * Wraps a user-initiated refresh click with native haptic feedback and overlap protection.
 */
@Composable
fun rememberRefreshHapticAction(
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit
): () -> Unit {
    val context = LocalContext.current
    val view = LocalView.current
    return remember(isRefreshing, onRefresh, context, view) {
        {
            if (!isRefreshing) {
                RefreshHapticHelper.triggerRefreshHaptic(context, view)
                onRefresh()
            }
        }
    }
}

/**
 * Compact refresh icon that rotates smoothly while [isRefreshing] is true
 * and respects system reduced-motion preferences.
 */
@Composable
fun AnimatedRefreshIcon(
    isRefreshing: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    contentDescription: String? = "Refresh",
    imageVector: ImageVector = Icons.Rounded.Refresh
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) { isSystemReducedMotionEnabled(context) }
    val rotationState = if (isRefreshing && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "refresh_icon_spin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "refresh_icon_rotation_deg"
        )
    } else {
        null
    }

    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = rotationState?.value ?: 0f
            }
    )
}
