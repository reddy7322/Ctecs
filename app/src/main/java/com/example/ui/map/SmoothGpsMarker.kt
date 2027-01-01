package com.example.ui.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Reusable zero-allocation GPS marker renderer for the Home mini-map.
 *
 * - Keeps the blue/amber GPS puck continuously visible (never blinks or hides during weak GPS).
 * - Communicates poor GPS accuracy smoothly via subtle ring color and opacity rather than flashing.
 * - Reads the independent pulse phase purely inside DrawScope so GPS fixes never restart the pulse.
 * - Reuses a caller-owned [Path] for the heading arrow to avoid per-frame allocations at 60/120 Hz.
 */
fun DrawScope.drawSmoothGpsMarker(
    center: Offset,
    latitude: Double,
    liveZoom: Float,
    gpsAccuracyMetres: Float,
    isWeakGps: Boolean,
    isUnavailable: Boolean,
    accentColor: Color,
    pulsePhase: Float,
    effectiveScreenBearingDeg: Float?,
    reusableArrowPath: Path
) {
    val w = size.width
    val h = size.height
    val cosLat = cos(Math.toRadians(latitude.coerceIn(-85.0, 85.0))).coerceAtLeast(0.05)
    val metresPerPx = (MiniMapViewportMath.EARTH_EQUATORIAL_CIRCUMFERENCE_METRES * cosLat) /
        (MiniMapViewportMath.TILE_SIZE * 2.0.pow(liveZoom.toDouble()))

    val scaledAccRadius = if (gpsAccuracyMetres.isFinite() && gpsAccuracyMetres > 0f && metresPerPx > 0.0) {
        (gpsAccuracyMetres / metresPerPx).toFloat().coerceIn(10.dp.toPx(), min(w, h) * 0.28f)
    } else {
        12.dp.toPx()
    }

    val stateOpacity = when {
        isUnavailable -> 0.52f
        isWeakGps -> 0.86f
        else -> 1f
    }

    // Accuracy halo circle
    drawCircle(
        color = accentColor.copy(alpha = (if (isWeakGps) 0.20f else 0.16f) * stateOpacity),
        radius = scaledAccRadius,
        center = center
    )
    drawCircle(
        color = accentColor.copy(alpha = (if (isWeakGps) 0.48f else 0.36f) * stateOpacity),
        radius = scaledAccRadius,
        center = center,
        style = Stroke(width = 1.2.dp.toPx())
    )

    // Independent continuous gentle pulse ring (suppressed calmly if GPS is completely unavailable)
    if (!isUnavailable) {
        val clampedPhase = pulsePhase.coerceIn(0f, 1f)
        val ringRadius = (9f + 13f * clampedPhase).dp.toPx()
        val ringAlpha = (1f - clampedPhase) * (if (isWeakGps) 0.26f else 0.40f)
        drawCircle(
            color = accentColor.copy(alpha = ringAlpha),
            radius = ringRadius,
            center = center
        )
    }

    // Directional heading cone & crisp arrow (reuses Path for zero per-frame allocation)
    if (effectiveScreenBearingDeg != null && !isWeakGps && !isUnavailable) {
        val coneRadius = 24.dp.toPx()
        val startAngleDeg = effectiveScreenBearingDeg - 90f - 28f
        drawArc(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.45f),
                    accentColor.copy(alpha = 0.0f)
                ),
                center = center,
                radius = coneRadius
            ),
            startAngle = startAngleDeg,
            sweepAngle = 56f,
            useCenter = true,
            topLeft = Offset(center.x - coneRadius, center.y - coneRadius),
            size = Size(coneRadius * 2f, coneRadius * 2f)
        )

        val rad = Math.toRadians((effectiveScreenBearingDeg - 90f).toDouble())
        val tipDist = 13.5.dp.toPx()
        val wingDist = 6.5.dp.toPx()
        val wingSpread = Math.toRadians(136.0)
        val tipX = center.x + (cos(rad) * tipDist).toFloat()
        val tipY = center.y + (sin(rad) * tipDist).toFloat()
        val leftX = center.x + (cos(rad + wingSpread) * wingDist).toFloat()
        val leftY = center.y + (sin(rad + wingSpread) * wingDist).toFloat()
        val rightX = center.x + (cos(rad - wingSpread) * wingDist).toFloat()
        val rightY = center.y + (sin(rad - wingSpread) * wingDist).toFloat()

        reusableArrowPath.reset()
        reusableArrowPath.moveTo(tipX, tipY)
        reusableArrowPath.lineTo(leftX, leftY)
        reusableArrowPath.lineTo(center.x, center.y)
        reusableArrowPath.lineTo(rightX, rightY)
        reusableArrowPath.close()

        drawPath(path = reusableArrowPath, color = Color.White)
        drawPath(
            path = reusableArrowPath,
            color = accentColor,
            style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    // Crisp drop shadow + white puck ring + luminous blue (or amber/muted) core
    drawCircle(
        color = Color(0x52000000).copy(alpha = 0.32f * stateOpacity),
        radius = 7.6.dp.toPx(),
        center = Offset(center.x, center.y + 1.dp.toPx())
    )
    drawCircle(
        color = Color.White.copy(alpha = stateOpacity),
        radius = 6.8.dp.toPx(),
        center = center
    )
    drawCircle(
        color = accentColor.copy(alpha = stateOpacity),
        radius = 4.7.dp.toPx(),
        center = center
    )
}
