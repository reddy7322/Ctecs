package com.example.camera.thermal

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Scale behavior matching how the thermal preview bitmap is drawn inside the viewport.
 */
enum class ThermalScaleType {
    FIT_CENTER,
    FILL_CENTER
}

/**
 * Pure Kotlin coordinate mapper converting between preview viewport touch/crosshair coordinates
 * and thermal sensor matrix pixel indices, accounting for aspect ratio scaling/cropping,
 * sensor rotation (0/90/180/270), and horizontal mirroring.
 */
object ThermalCoordinateMapper {

    /**
     * Converts a touch coordinate `(viewX, viewY)` inside a viewport of `(viewWidth, viewHeight)`
     * into a normalized `[0f, 1f]` point on the *displayed* (post-rotation) thermal image.
     */
    fun viewToDisplayedNormalized(
        viewX: Float,
        viewY: Float,
        viewWidth: Float,
        viewHeight: Float,
        frameWidth: Int,
        frameHeight: Int,
        rotationDegrees: Int = 0,
        scaleType: ThermalScaleType = ThermalScaleType.FIT_CENTER
    ): ThermalPoint {
        if (viewWidth <= 0f || viewHeight <= 0f || frameWidth <= 0 || frameHeight <= 0) {
            return ThermalPoint(
                x = if (viewWidth > 0f) (viewX / viewWidth).coerceIn(0f, 1f) else 0.5f,
                y = if (viewHeight > 0f) (viewY / viewHeight).coerceIn(0f, 1f) else 0.5f
            )
        }
        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        val dispW = if (normalizedRot == 90 || normalizedRot == 270) frameHeight.toFloat() else frameWidth.toFloat()
        val dispH = if (normalizedRot == 90 || normalizedRot == 270) frameWidth.toFloat() else frameHeight.toFloat()

        val scale = when (scaleType) {
            ThermalScaleType.FIT_CENTER -> min(viewWidth / dispW, viewHeight / dispH)
            ThermalScaleType.FILL_CENTER -> max(viewWidth / dispW, viewHeight / dispH)
        }
        val renderedW = dispW * scale
        val renderedH = dispH * scale
        val offsetX = (viewWidth - renderedW) * 0.5f
        val offsetY = (viewHeight - renderedH) * 0.5f

        val u = if (renderedW > 0f) ((viewX - offsetX) / renderedW).coerceIn(0f, 1f) else 0.5f
        val v = if (renderedH > 0f) ((viewY - offsetY) / renderedH).coerceIn(0f, 1f) else 0.5f
        return ThermalPoint(x = u, y = v)
    }

    /**
     * Converts a normalized displayed image point `[0f, 1f]` back to raw sensor matrix `(col, row)`,
     * reversing rotation and mirroring so the sampled temperature matches the exact crosshair spot.
     */
    fun displayedNormalizedToSensorPixel(
        point: ThermalPoint,
        frameWidth: Int,
        frameHeight: Int,
        rotationDegrees: Int = 0,
        isMirrored: Boolean = false
    ): Pair<Int, Int> {
        if (frameWidth <= 0 || frameHeight <= 0) return 0 to 0
        val u = point.x.coerceIn(0f, 1f)
        val v = point.y.coerceIn(0f, 1f)

        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        var (sx, sy) = when (normalizedRot) {
            90 -> v to (1f - u)
            180 -> (1f - u) to (1f - v)
            270 -> (1f - v) to u
            else -> u to v
        }
        if (isMirrored) {
            sx = 1f - sx
        }

        val col = floor(sx * frameWidth).toInt().coerceIn(0, frameWidth - 1)
        val row = floor(sy * frameHeight).toInt().coerceIn(0, frameHeight - 1)
        return col to row
    }

    /**
     * Converts a raw sensor pixel `(col, row)` forward into normalized displayed image coordinates
     * `[0f, 1f]` so hot/cold spot markers stay aligned with the rotated preview.
     */
    fun sensorPixelToDisplayedNormalized(
        col: Int,
        row: Int,
        frameWidth: Int,
        frameHeight: Int,
        rotationDegrees: Int = 0,
        isMirrored: Boolean = false
    ): ThermalPoint {
        if (frameWidth <= 0 || frameHeight <= 0) return ThermalPoint(0.5f, 0.5f)
        var sx = ((col.coerceIn(0, frameWidth - 1) + 0.5f) / frameWidth).coerceIn(0f, 1f)
        val sy = ((row.coerceIn(0, frameHeight - 1) + 0.5f) / frameHeight).coerceIn(0f, 1f)
        if (isMirrored) {
            sx = 1f - sx
        }
        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        val (u, v) = when (normalizedRot) {
            90 -> (1f - sy) to sx
            180 -> (1f - sx) to (1f - sy)
            270 -> sy to (1f - sx)
            else -> sx to sy
        }
        return ThermalPoint(x = u.coerceIn(0f, 1f), y = v.coerceIn(0f, 1f))
    }

    /**
     * Samples the displayed crosshair coordinate directly from a raw radiometric temperature array.
     */
    fun sampleTemperatureAt(
        frame: ThermalRawFrame,
        displayedTarget: ThermalPoint
    ): Float? {
        if (!frame.isValid) return null
        val (col, row) = displayedNormalizedToSensorPixel(
            point = displayedTarget,
            frameWidth = frame.width,
            frameHeight = frame.height,
            rotationDegrees = frame.sensorRotationDegrees,
            isMirrored = frame.isMirrored
        )
        val idx = row * frame.width + col
        val temp = frame.temperaturesCelsius.getOrNull(idx) ?: return null
        return temp.takeIf { it.isFinite() }
    }
}
