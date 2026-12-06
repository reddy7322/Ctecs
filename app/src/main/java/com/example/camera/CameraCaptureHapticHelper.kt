package com.example.camera

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import java.util.concurrent.atomic.AtomicLong

/**
 * Smart haptic feedback helper for photo capture completion.
 *
 * - Fires a short, crisp vibration strictly when photo capture succeeds.
 * - Respects the in-app camera haptic setting and Android system haptic preferences.
 * - Debounces consecutive calls within [MIN_COOLDOWN_MS] to prevent repeated/excessive vibration.
 * - Non-blocking and exception-safe so shutter response and capture quality are never affected.
 */
object CameraCaptureHapticHelper {

    internal const val MIN_COOLDOWN_MS = 120L
    internal const val FALLBACK_ONE_SHOT_MS = 18L
    internal const val FALLBACK_AMPLITUDE = 130

    private val lastHapticElapsedMs = AtomicLong(-1L)

    fun isSystemHapticAllowed(context: Context): Boolean {
        return try {
            val resolver = context.contentResolver ?: return true
            val touchFeedbackEnabled = Settings.System.getInt(
                resolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1
            )
            if (touchFeedbackEnabled == 0) return false

            val hapticIntensity = Settings.System.getInt(
                resolver,
                "haptic_feedback_intensity",
                1
            )
            if (hapticIntensity <= 0) return false

            val hwIntensity = Settings.System.getInt(
                resolver,
                "hardware_haptic_feedback_intensity",
                1
            )
            hwIntensity > 0
        } catch (_: Throwable) {
            true
        }
    }

    @Suppress("DEPRECATION")
    fun resolveVibrator(context: Context): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Throwable) {
            null
        }
    }

    @Suppress("DEPRECATION")
    fun triggerPhotoCaptureSuccessHaptic(
        context: Context,
        enabledInApp: Boolean,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (!enabledInApp) return false
        if (!isSystemHapticAllowed(context)) return false

        val vibrator = resolveVibrator(context) ?: return false
        if (!vibrator.hasVibrator()) return false

        while (true) {
            val prev = lastHapticElapsedMs.get()
            if (prev >= 0L && nowElapsedMs - prev in 0L until MIN_COOLDOWN_MS) {
                return false
            }
            if (lastHapticElapsedMs.compareAndSet(prev, nowElapsedMs)) {
                break
            }
        }

        return try {
            val effect = createCrispCaptureEffect(vibrator)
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
                    vibrator.vibrate(FALLBACK_ONE_SHOT_MS)
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun createCrispCaptureEffect(vibrator: Vibrator): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            } catch (_: Throwable) {
                // Fall back to calibrated short one-shot if predefined effect is unsupported
            }
        }
        val amplitude = if (vibrator.hasAmplitudeControl()) {
            FALLBACK_AMPLITUDE
        } else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }
        return VibrationEffect.createOneShot(FALLBACK_ONE_SHOT_MS, amplitude)
    }

    internal fun resetCooldownForTesting() {
        lastHapticElapsedMs.set(-1L)
    }
}
