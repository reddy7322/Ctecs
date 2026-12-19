package com.example.ui.tools

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure geometry helpers for Animated Smart Compass shortest-arc rotation and bearing delta.
 */
object SmartCompassMath {
    fun normalizeDegrees(deg: Float): Float {
        val m = deg % 360f
        return if (m < 0f) m + 360f else m
    }

    fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float {
        return ((toDeg - fromDeg + 540f) % 360f) - 180f
    }

    fun formatBearingDelta(deltaDeg: Float): String {
        val rounded = deltaDeg.roundToInt()
        return when {
            abs(rounded) <= 1 -> "On Target (0°)"
            rounded > 0 -> "${rounded}° Right"
            else -> "${abs(rounded)}° Left"
        }
    }
}

/**
 * Dedicated Animated Smart Compass screen opened from Quick Access.
 * Reuses the existing [MainViewModel.compassTracker] and [MainViewModel.compassState] sensor stream
 * without creating any duplicate compass tracking service.
 */
@Composable
fun AnimatedSmartCompassScreen(
    viewModel: MainViewModel,
    context: Context
) {
    val c = CtecsTheme.colors
    val compassState by viewModel.compassState.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val locationName by viewModel.currentLocationName.collectAsStateWithLifecycle()

    // Ensure the existing MainViewModel.compassTracker stays active while this screen is visible
    DisposableEffect(viewModel) {
        viewModel.setCompassToolActive(true)
        onDispose {
            viewModel.setCompassToolActive(false)
        }
    }

    // Optional pitch & roll bubble readout using device gravity/accelerometer
    var pitchDeg by remember { mutableFloatStateOf(0f) }
    var rollDeg by remember { mutableFloatStateOf(0f) }
    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val vals = event?.values ?: return
                if (vals.size < 3) return
                val x = vals[0].toDouble()
                val y = vals[1].toDouble()
                val z = vals[2].toDouble()
                val norm = hypot(hypot(x, y), z)
                if (norm < 1.0) return
                rollDeg = Math.toDegrees(atan2(-x, hypot(y, z))).toFloat().coerceIn(-45f, 45f)
                pitchDeg = Math.toDegrees(atan2(y, hypot(x, z))).toFloat().coerceIn(-45f, 45f)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensorManager != null && gravitySensor != null) {
            try {
                sensorManager.registerListener(listener, gravitySensor, SensorManager.SENSOR_DELAY_UI)
            } catch (_: Throwable) {}
        }
        onDispose {
            try {
                sensorManager?.unregisterListener(listener)
            } catch (_: Throwable) {}
        }
    }

    // Continuous shortest-arc rotation so crossing 359° -> 1° animates smoothly (+2°, never 358° spin)
    var continuousAzimuth by remember { mutableFloatStateOf(compassState.azimuthDegrees) }
    LaunchedEffect(compassState.azimuthDegrees) {
        val delta = SmartCompassMath.shortestAngleDelta(
            SmartCompassMath.normalizeDegrees(continuousAzimuth),
            SmartCompassMath.normalizeDegrees(compassState.azimuthDegrees)
        )
        continuousAzimuth += delta
    }
    val animatedAzimuth by animateFloatAsState(
        targetValue = continuousAzimuth,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "smart_compass_azimuth"
    )
    val smoothRoll by animateFloatAsState(
        targetValue = rollDeg,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "smart_compass_roll"
    )
    val smoothPitch by animateFloatAsState(
        targetValue = pitchDeg,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "smart_compass_pitch"
    )

    var lockedTargetBearing by remember { mutableStateOf<Float?>(null) }
    val headingDegrees = SmartCompassMath.normalizeDegrees(compassState.azimuthDegrees).roundToInt() % 360
    val targetDelta = lockedTargetBearing?.let { target ->
        SmartCompassMath.shortestAngleDelta(compassState.azimuthDegrees, target)
    }

    val textMeasurer = rememberTextMeasurer()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("animated_smart_compass_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Digital Heading Summary Header
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (compassState.isAvailable) "${headingDegrees}°" else "---°",
                        color = c.textPrimary,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.testTag("smart_compass_degree_text")
                    )
                    Text(
                        text = if (compassState.isAvailable) {
                            "${compassState.cardinalDirection} • Live Magnetic Azimuth"
                        } else {
                            "Waiting for orientation sensor..."
                        },
                        color = c.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("smart_compass_cardinal_text")
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (lockedTargetBearing != null) {
                            c.accent.copy(alpha = 0.18f)
                        } else {
                            c.secondarySurface
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                lockedTargetBearing = if (lockedTargetBearing == null) {
                                    compassState.azimuthDegrees
                                } else {
                                    null
                                }
                            }
                            .testTag("smart_compass_lock_bearing_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (lockedTargetBearing != null) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = "Lock Bearing",
                                tint = if (lockedTargetBearing != null) c.accent else c.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (lockedTargetBearing != null) "Locked" else "Lock",
                                color = if (lockedTargetBearing != null) c.accent else c.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            val pt = locationState.point
                            val summary = buildString {
                                append("Bearing: ${headingDegrees}° ${compassState.cardinalDirection}")
                                if (pt != null && !(pt.latitude == 0.0 && pt.longitude == 0.0)) {
                                    append(String.format(Locale.US, " | GPS: %.6f, %.6f", pt.latitude, pt.longitude))
                                }
                            }
                            copyToolResult(context, summary)
                        },
                        modifier = Modifier.testTag("smart_compass_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy Bearing",
                            tint = c.accent
                        )
                    }
                }
            }
        }

        // Interactive Animated Compass Rose Dial
        Surface(
            shape = CircleShape,
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.65f)),
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .aspectRatio(1f)
                .testTag("smart_compass_dial")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val outerR = size.minDimension / 2f - 10.dp.toPx()

                    // Fixed Top Lubber Line
                    drawLine(
                        color = c.accent,
                        start = Offset(cx, cy - outerR - 8.dp.toPx()),
                        end = Offset(cx, cy - outerR + 12.dp.toPx()),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    // Outer bezel circles
                    drawCircle(
                        color = c.subtleSeparator.copy(alpha = 0.7f),
                        radius = outerR,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                    drawCircle(
                        color = c.subtleSeparator.copy(alpha = 0.35f),
                        radius = outerR * 0.66f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.dp.toPx())
                    )

                    // Rotating Dial Rose (degree ticks + N/E/S/W + Target Marker)
                    rotate(degrees = -animatedAzimuth, pivot = Offset(cx, cy)) {
                        for (deg in 0 until 360 step 5) {
                            val rad = Math.toRadians(deg.toDouble())
                            val sinA = sin(rad).toFloat()
                            val cosA = cos(rad).toFloat()
                            val isMajor = deg % 30 == 0
                            val isMid = deg % 15 == 0
                            val tickLen = when {
                                isMajor -> 14.dp.toPx()
                                isMid -> 9.dp.toPx()
                                else -> 5.dp.toPx()
                            }
                            val startR = outerR - tickLen
                            val tickColor = when {
                                deg == 0 -> Color(0xFFEF4444)
                                isMajor -> c.textPrimary.copy(alpha = 0.85f)
                                isMid -> c.textSecondary.copy(alpha = 0.65f)
                                else -> c.textMuted.copy(alpha = 0.45f)
                            }
                            drawLine(
                                color = tickColor,
                                start = Offset(cx + sinA * startR, cy - cosA * startR),
                                end = Offset(cx + sinA * outerR, cy - cosA * outerR),
                                strokeWidth = if (isMajor) 2.2.dp.toPx() else 1.1.dp.toPx(),
                                cap = StrokeCap.Round
                            )

                            if (deg % 90 == 0) {
                                val label = when (deg) {
                                    0 -> "N"
                                    90 -> "E"
                                    180 -> "S"
                                    else -> "W"
                                }
                                val labelColor = if (deg == 0) Color(0xFFEF4444) else c.textPrimary
                                val layout = textMeasurer.measure(
                                    text = label,
                                    style = TextStyle(
                                        color = labelColor,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                )
                                val labelR = outerR - 30.dp.toPx()
                                val lx = cx + sinA * labelR - layout.size.width / 2f
                                val ly = cy - cosA * labelR - layout.size.height / 2f
                                drawText(layout, topLeft = Offset(lx, ly))
                            } else if (isMajor) {
                                val layout = textMeasurer.measure(
                                    text = deg.toString(),
                                    style = TextStyle(
                                        color = c.textSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                val labelR = outerR - 26.dp.toPx()
                                val lx = cx + sinA * labelR - layout.size.width / 2f
                                val ly = cy - cosA * labelR - layout.size.height / 2f
                                drawText(layout, topLeft = Offset(lx, ly))
                            }
                        }

                        // North & South Needle
                        val needleOuter = outerR * 0.56f
                        val needleHalfW = 9.dp.toPx()
                        val northNeedle = Path().apply {
                            moveTo(cx, cy - needleOuter)
                            lineTo(cx - needleHalfW, cy)
                            lineTo(cx + needleHalfW, cy)
                            close()
                        }
                        drawPath(northNeedle, color = Color(0xFFEF4444))

                        val southNeedle = Path().apply {
                            moveTo(cx, cy + needleOuter)
                            lineTo(cx - needleHalfW, cy)
                            lineTo(cx + needleHalfW, cy)
                            close()
                        }
                        drawPath(southNeedle, color = c.textMuted.copy(alpha = 0.55f))

                        // Locked target bearing marker on bezel
                        lockedTargetBearing?.let { target ->
                            val tRad = Math.toRadians(target.toDouble())
                            val tx = cx + sin(tRad).toFloat() * (outerR - 6.dp.toPx())
                            val ty = cy - cos(tRad).toFloat() * (outerR - 6.dp.toPx())
                            drawCircle(
                                color = c.accent,
                                radius = 6.dp.toPx(),
                                center = Offset(tx, ty)
                            )
                        }
                    }

                    // Center Bubble Spirit Level Hub
                    val bubbleMaxOffset = 14.dp.toPx()
                    val bx = (cx + (smoothRoll / 45f) * bubbleMaxOffset)
                    val by = (cy + (smoothPitch / 45f) * bubbleMaxOffset)
                    val isLevel = abs(smoothRoll) <= 2f && abs(smoothPitch) <= 2f
                    drawCircle(
                        color = c.surface,
                        radius = 22.dp.toPx(),
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = if (isLevel) c.success else c.subtleSeparator,
                        radius = 22.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                    drawCircle(
                        color = if (isLevel) c.success.copy(alpha = 0.85f) else c.accent.copy(alpha = 0.8f),
                        radius = 7.dp.toPx(),
                        center = Offset(bx, by)
                    )
                }
            }
        }

        // Locked Target Deviation Pill
        if (lockedTargetBearing != null && targetDelta != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.1f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Target: ${SmartCompassMath.normalizeDegrees(lockedTargetBearing!!).roundToInt()}°",
                        color = c.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = SmartCompassMath.formatBearingDelta(targetDelta),
                        color = if (abs(targetDelta) <= 2f) c.success else c.accent,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // GPS Coordinates, Altitude & Level Telemetry Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Position & Level Telemetry",
                            color = c.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.secondarySurface,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.refreshLocation() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = "Refresh GPS",
                                tint = c.accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text("GPS", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                SmartFadeDivider()

                val pt = locationState.point
                val hasFix = pt != null && !(pt.latitude == 0.0 && pt.longitude == 0.0)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Latitude / Longitude", color = c.textSecondary, fontSize = 11.sp)
                        Text(
                            text = if (hasFix) {
                                String.format(Locale.US, "%.5f, %.5f", pt!!.latitude, pt.longitude)
                            } else {
                                "Acquiring GPS..."
                            },
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Tilt (Roll / Pitch)", color = c.textSecondary, fontSize = 11.sp)
                        Text(
                            text = String.format(Locale.US, "%.1f° / %.1f°", smoothRoll, smoothPitch),
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                if (locationName.isNotBlank()) {
                    Text(
                        text = locationName,
                        color = c.textSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Start
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}
