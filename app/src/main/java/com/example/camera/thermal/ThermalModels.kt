package com.example.camera.thermal

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.abs

/**
 * Temperature display unit for live thermal crosshair readouts and metadata stamps.
 */
enum class ThermalUnit(val symbol: String, val label: String) {
    CELSIUS("°C", "Celsius"),
    FAHRENHEIT("°F", "Fahrenheit");

    fun convertFromCelsius(tempC: Float): Float = when (this) {
        CELSIUS -> tempC
        FAHRENHEIT -> (tempC * 9f / 5f) + 32f
    }

    fun format(tempC: Float, decimals: Int = 1): String {
        if (!tempC.isFinite()) return "--$symbol"
        val converted = convertFromCelsius(tempC)
        return String.format(Locale.US, "%.${decimals}f%s", converted, symbol)
    }

    fun toggle(): ThermalUnit = if (this == CELSIUS) FAHRENHEIT else CELSIUS
}

/**
 * Supported radiometric thermal false-color palettes.
 */
enum class ThermalPalette(val label: String, val shortLabel: String) {
    IRONBOW("Ironbow", "Iron"),
    WHITE_HOT("White Hot", "W-Hot"),
    BLACK_HOT("Black Hot", "B-Hot"),
    RAINBOW("Rainbow", "Rain"),
    LAVA("Lava", "Lava");

    fun next(): ThermalPalette {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Temperature scale range strategy for thermal frame rendering.
 */
enum class ThermalRangeMode(val label: String) {
    AUTO("Auto"),
    MANUAL("Manual")
}

/**
 * Genuine connection & streaming state of thermal imaging hardware/SDK.
 * Never reports STREAMING unless real radiometric or sensor frames are actively arriving.
 */
enum class ThermalSensorStatus(val badgeText: String) {
    OFFLINE("THERMAL SENSOR OFFLINE"),
    DETECTED("THERMAL USB DETECTED"),
    PERMISSION_REQUIRED("USB PERMISSION REQUIRED"),
    CONNECTING("CONNECTING SENSOR…"),
    SDK_REQUIRED("THERMAL SDK REQUIRED"),
    STREAMING("THERMAL LIVE"),
    ERROR("THERMAL SENSOR ERROR")
}

/**
 * Metadata describing the detected physical thermal camera sensor.
 */
data class ThermalSensorInfo(
    val vendorId: Int,
    val productId: Int,
    val deviceName: String,
    val manufacturer: String = "",
    val model: String = "",
    val sensorWidth: Int = 0,
    val sensorHeight: Int = 0,
    val supportsVideo: Boolean = false,
    val adapterName: String = "",
    val isUvcCompatible: Boolean = false
) {
    val displayLabel: String
        get() = listOf(manufacturer, model)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { deviceName.ifBlank { "USB Thermal" } }

    val resolutionLabel: String
        get() = if (sensorWidth > 0 && sensorHeight > 0) "${sensorWidth}×${sensorHeight}" else ""
}

/**
 * Normalized point `[0f, 1f]` in sensor frame space.
 */
data class ThermalPoint(
    val x: Float,
    val y: Float
)

/**
 * Authoritative radiometric temperature measurement captured directly from a real thermal sensor frame.
 * Never fabricated, simulated, randomized, or estimated from RGB pixels.
 */
data class ThermalMeasurement(
    val spotTempC: Float? = null,
    val minTempC: Float? = null,
    val maxTempC: Float? = null,
    val avgTempC: Float? = null,
    val spotPoint: ThermalPoint = ThermalPoint(0.5f, 0.5f),
    val minPoint: ThermalPoint? = null,
    val maxPoint: ThermalPoint? = null,
    val unit: ThermalUnit = ThermalUnit.CELSIUS,
    val timestampMs: Long = 0L,
    val sensorInfo: ThermalSensorInfo? = null,
    val palette: ThermalPalette = ThermalPalette.IRONBOW,
    val rangeMode: ThermalRangeMode = ThermalRangeMode.AUTO
) {
    /**
     * True only when at least one finite temperature value from a real sensor is present.
     */
    val isValid: Boolean
        get() = (spotTempC != null && spotTempC.isFinite()) ||
            (maxTempC != null && maxTempC.isFinite()) ||
            (minTempC != null && minTempC.isFinite()) ||
            (avgTempC != null && avgTempC.isFinite())

    /**
     * Checks whether this reading is still fresh relative to [nowMs] to prevent stale values
     * from masquerading as live measurements.
     */
    fun isFresh(nowMs: Long, maxAgeMs: Long = DEFAULT_STALE_TIMEOUT_MS): Boolean {
        if (!isValid || timestampMs <= 0L) return false
        return abs(nowMs - timestampMs) <= maxAgeMs
    }

    /**
     * Compact single-line summary suitable for existing timestamp/metadata overlays.
     */
    fun formatOverlayLine(displayUnit: ThermalUnit = unit): String {
        val parts = mutableListOf<String>()
        spotTempC?.takeIf { it.isFinite() }?.let { parts.add("T:${displayUnit.format(it)}") }
        maxTempC?.takeIf { it.isFinite() }?.let { parts.add("MAX:${displayUnit.format(it)}") }
        minTempC?.takeIf { it.isFinite() }?.let { parts.add("MIN:${displayUnit.format(it)}") }
        avgTempC?.takeIf { it.isFinite() && parts.size < 3 }?.let { parts.add("AVG:${displayUnit.format(it)}") }
        return parts.joinToString("  ")
    }

    /**
     * Compact EXIF description summary for captured thermal photographs.
     */
    fun formatExifSummary(): String {
        if (!isValid) return ""
        val parts = mutableListOf<String>()
        spotTempC?.takeIf { it.isFinite() }?.let { parts.add("Spot=${unit.format(it)}") }
        minTempC?.takeIf { it.isFinite() }?.let { parts.add("Min=${unit.format(it)}") }
        maxTempC?.takeIf { it.isFinite() }?.let { parts.add("Max=${unit.format(it)}") }
        avgTempC?.takeIf { it.isFinite() }?.let { parts.add("Avg=${unit.format(it)}") }
        sensorInfo?.displayLabel?.takeIf { it.isNotBlank() }?.let { parts.add("Sensor=$it") }
        return "Thermal: ${parts.joinToString(", ")}"
    }

    companion object {
        const val DEFAULT_STALE_TIMEOUT_MS: Long = 2_500L
    }
}

/**
 * Raw radiometric frame delivered by a pluggable hardware/SDK thermal adapter.
 * [temperaturesCelsius] has length `width * height` in row-major order.
 */
data class ThermalRawFrame(
    val width: Int,
    val height: Int,
    val temperaturesCelsius: FloatArray,
    val timestampMs: Long = System.currentTimeMillis(),
    val sensorRotationDegrees: Int = 0,
    val isMirrored: Boolean = false
) {
    val isValid: Boolean
        get() = width > 0 && height > 0 && temperaturesCelsius.size >= width * height
}

/**
 * Rendered frame + synchronized radiometric measurements for live preview and still capture.
 */
data class ThermalRenderedFrame(
    val bitmap: Bitmap,
    val measurement: ThermalMeasurement,
    val frameSequence: Long
)

/**
 * Complete reactive UI state exposed to the Camera screen's Thermal mode overlay.
 */
data class ThermalUiState(
    val status: ThermalSensorStatus = ThermalSensorStatus.OFFLINE,
    val statusDetail: String? = null,
    val sensorInfo: ThermalSensorInfo? = null,
    val measurement: ThermalMeasurement? = null,
    val targetPoint: ThermalPoint = ThermalPoint(0.5f, 0.5f),
    val unit: ThermalUnit = ThermalUnit.CELSIUS,
    val palette: ThermalPalette = ThermalPalette.IRONBOW,
    val rangeMode: ThermalRangeMode = ThermalRangeMode.AUTO,
    val manualMinTempC: Float = 0f,
    val manualMaxTempC: Float = 100f,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val frameRotationDegrees: Int = 0,
    val isMirrored: Boolean = false,
    val latestBitmap: Bitmap? = null,
    val frameSequence: Long = 0L,
    val canCapturePhoto: Boolean = false,
    val canRecordVideo: Boolean = false,
    val lastUpdatedMs: Long = 0L
) {
    val isStreaming: Boolean
        get() = status == ThermalSensorStatus.STREAMING && latestBitmap != null && !latestBitmap.isRecycled

    /**
     * Single authoritative readiness gate controlling Thermal Camera icon and feature visibility.
     * True ONLY when compatible built-in or external USB-C thermal hardware is initialized and
     * actively providing valid radiometric image & temperature data.
     */
    val isThermalModeAvailable: Boolean
        get() = isStreaming && measurement?.isValid == true

    /**
     * Returns the current measurement only if it is valid and not stale relative to [nowMs].
     */
    fun getFreshMeasurement(nowMs: Long = System.currentTimeMillis()): ThermalMeasurement? {
        val m = measurement ?: return null
        return if (m.isFresh(nowMs)) m else null
    }
}
