package com.example.model

import org.json.JSONObject
import java.util.Locale

/**
 * User-configurable settings for automatic KMZ/KML project detection & switching.
 */
data class AutoProjectSwitchingSettings(
    val enabled: Boolean = true,
    val detectionRadiusMetres: Double = DEFAULT_DETECTION_RADIUS_METRES,
    val stabilityRequiredSamples: Int = DEFAULT_STABILITY_SAMPLES,
    val switchingMarginMetres: Double = DEFAULT_SWITCHING_MARGIN_METRES,
    val maxGpsAccuracyMetres: Float = DEFAULT_MAX_GPS_ACCURACY_METRES,
    val minimumRecalcMovementMetres: Double = DEFAULT_MIN_MOVEMENT_METRES
) {
    val sanitizedRadiusMetres: Double
        get() = detectionRadiusMetres.takeIf { it.isFinite() && it >= MIN_DETECTION_RADIUS_METRES }
            ?.coerceAtMost(MAX_DETECTION_RADIUS_METRES)
            ?: DEFAULT_DETECTION_RADIUS_METRES

    val sanitizedStabilitySamples: Int
        get() = stabilityRequiredSamples.coerceIn(1, MAX_STABILITY_SAMPLES)

    val sanitizedSwitchingMarginMetres: Double
        get() = switchingMarginMetres.takeIf { it.isFinite() && it >= 0.0 }
            ?.coerceAtMost(MAX_SWITCHING_MARGIN_METRES)
            ?: DEFAULT_SWITCHING_MARGIN_METRES

    val detectionRadiusKmLabel: String
        get() = if (sanitizedRadiusMetres % 1000.0 == 0.0) {
            "${(sanitizedRadiusMetres / 1000.0).toInt()} km"
        } else {
            String.format(Locale.US, "%.1f km", sanitizedRadiusMetres / 1000.0)
        }

    fun toJsonString(): String = JSONObject().apply {
        put("enabled", enabled)
        put("detectionRadiusMetres", sanitizedRadiusMetres)
        put("stabilityRequiredSamples", sanitizedStabilitySamples)
        put("switchingMarginMetres", sanitizedSwitchingMarginMetres)
        put("maxGpsAccuracyMetres", maxGpsAccuracyMetres.toDouble())
        put("minimumRecalcMovementMetres", minimumRecalcMovementMetres)
    }.toString()

    companion object {
        const val DEFAULT_DETECTION_RADIUS_METRES = 10_000.0 // 10 KM default
        const val MIN_DETECTION_RADIUS_METRES = 500.0
        const val MAX_DETECTION_RADIUS_METRES = 50_000.0
        const val DEFAULT_STABILITY_SAMPLES = 3
        const val MAX_STABILITY_SAMPLES = 6
        const val DEFAULT_SWITCHING_MARGIN_METRES = 150.0
        const val MAX_SWITCHING_MARGIN_METRES = 2_000.0
        const val DEFAULT_MAX_GPS_ACCURACY_METRES = 50.0f
        const val DEFAULT_MIN_MOVEMENT_METRES = 10.0

        val RADIUS_PRESET_METRES = listOf(5_000.0, 10_000.0, 15_000.0, 25_000.0)
        val STABILITY_PRESETS = listOf(2, 3, 4)
        val MARGIN_PRESET_METRES = listOf(100.0, 150.0, 300.0)

        fun fromJsonString(raw: String?): AutoProjectSwitchingSettings {
            if (raw.isNullOrBlank()) return AutoProjectSwitchingSettings()
            return try {
                val obj = JSONObject(raw)
                AutoProjectSwitchingSettings(
                    enabled = obj.optBoolean("enabled", true),
                    detectionRadiusMetres = obj.optDouble("detectionRadiusMetres", DEFAULT_DETECTION_RADIUS_METRES),
                    stabilityRequiredSamples = obj.optInt("stabilityRequiredSamples", DEFAULT_STABILITY_SAMPLES),
                    switchingMarginMetres = obj.optDouble("switchingMarginMetres", DEFAULT_SWITCHING_MARGIN_METRES),
                    maxGpsAccuracyMetres = obj.optDouble(
                        "maxGpsAccuracyMetres",
                        DEFAULT_MAX_GPS_ACCURACY_METRES.toDouble()
                    ).toFloat().takeIf { it.isFinite() && it > 0f } ?: DEFAULT_MAX_GPS_ACCURACY_METRES,
                    minimumRecalcMovementMetres = obj.optDouble(
                        "minimumRecalcMovementMetres",
                        DEFAULT_MIN_MOVEMENT_METRES
                    ).takeIf { it.isFinite() && it >= 0.0 } ?: DEFAULT_MIN_MOVEMENT_METRES
                )
            } catch (_: Exception) {
                AutoProjectSwitchingSettings()
            }
        }
    }
}

enum class AutoProjectMatchStatus {
    IDLE,
    GPS_SEARCHING,
    ACTIVE,
    NEARBY_DETECTED,
    SWITCHED,
    NO_NEARBY_ALIGNMENT,
    MANUAL_OVERRIDE,
    DISABLED
}

/**
 * Immutable evaluation snapshot produced by [com.example.geo.AutoProjectDetector].
 */
data class AutoProjectEvaluationState(
    val status: AutoProjectMatchStatus = AutoProjectMatchStatus.IDLE,
    val activeProjectId: String? = null,
    val activeProjectName: String? = null,
    val nearestProjectId: String? = null,
    val nearestProjectName: String? = null,
    val nearestDistanceMetres: Double? = null,
    val activeProjectDistanceMetres: Double? = null,
    val pendingCandidateProjectId: String? = null,
    val pendingCandidateCount: Int = 0,
    val shouldSwitchToProjectId: String? = null,
    val lastSwitchTimestampMs: Long = 0L,
    val compactStatusText: String = ""
)
