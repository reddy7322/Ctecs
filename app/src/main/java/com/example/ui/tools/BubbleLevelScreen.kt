package com.example.ui.tools

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.theme.CtecsTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * Pure math, low-pass filtering, and hysteresis helpers for the physical Bubble Level tool.
 */
object BubbleLevelMath {
    const val LEVEL_ENTER_THRESHOLD_DEG = 0.8f
    const val LEVEL_EXIT_THRESHOLD_DEG = 1.2f
    const val MAX_BUBBLE_DEFLECTION_DEG = 35f
    private const val MIN_GRAVITY_NORM = 1.5

    data class TiltReading(
        val xDeg: Float,
        val yDeg: Float
    )

    /**
     * Converts raw 3-axis gravity or accelerometer values (m/s^2) into device X (roll) and Y (pitch)
     * tilt angles in degrees where (0, 0) corresponds to lying flat face-up.
     * Returns null for invalid / free-fall / NaN vectors.
     */
    fun computeTiltDegrees(ax: Float, ay: Float, az: Float): TiltReading? {
        if (!ax.isFinite() || !ay.isFinite() || !az.isFinite()) return null
        val x = ax.toDouble()
        val y = ay.toDouble()
        val z = az.toDouble()
        val norm = hypot(hypot(x, y), z)
        if (norm < MIN_GRAVITY_NORM) return null

        // Lifting the right side yields ax < 0 -> positive +xDeg (bubble moves right/uphill).
        // Lifting the top edge yields ay < 0 -> positive +yDeg (bubble moves up/uphill).
        val xDeg = Math.toDegrees(atan2(-x, hypot(y, z))).toFloat().coerceIn(-90f, 90f)
        val yDeg = Math.toDegrees(atan2(-y, hypot(x, z))).toFloat().coerceIn(-90f, 90f)
        return TiltReading(xDeg = xDeg, yDeg = yDeg)
    }

    /**
     * Exponential low-pass filter with micro-deadband to eliminate jitter while remaining responsive.
     */
    fun lowPassStep(
        previousDeg: Float,
        rawDeg: Float,
        alpha: Float
    ): Float {
        if (!previousDeg.isFinite() || !rawDeg.isFinite()) return 0f
        val safeAlpha = alpha.coerceIn(0.05f, 1.0f)
        val filtered = previousDeg + safeAlpha * (rawDeg - previousDeg)
        return if (abs(filtered) < 0.04f) 0f else filtered
    }

    /**
     * Hysteresis check so the LEVEL badge never flickers near the boundary.
     */
    fun evaluateIsLevel(
        xDeg: Float,
        yDeg: Float,
        wasLevel: Boolean
    ): Boolean {
        val threshold = if (wasLevel) LEVEL_EXIT_THRESHOLD_DEG else LEVEL_ENTER_THRESHOLD_DEG
        return abs(xDeg) <= threshold && abs(yDeg) <= threshold
    }

    /**
     * Maps X/Y tilt degrees to normalized circular bubble offset fractions inside [-1, 1] radius.
     * Uses gentle non-linear response near 0° for high sensitivity around level, clamped safely inside the dial.
     */
    fun computeNormalizedBubbleOffset(
        xDeg: Float,
        yDeg: Float,
        maxTravelRadiusFraction: Float = 0.76f
    ): Pair<Float, Float> {
        val radialDeg = hypot(xDeg, yDeg)
        if (radialDeg <= 0.0001f) return 0f to 0f

        val clampedNorm = (radialDeg / MAX_BUBBLE_DEFLECTION_DEG).coerceIn(0f, 1f)
        // Smooth sqrt/linear blend so 0°..10° movements are crisp & clear while larger tilts stay inside rim
        val curvedMagnitude = (0.45f * clampedNorm + 0.55f * kotlin.math.sqrt(clampedNorm)) *
            maxTravelRadiusFraction
        val ux = xDeg / radialDeg
        val uy = yDeg / radialDeg
        return (ux * curvedMagnitude) to (-uy * curvedMagnitude)
    }

    fun formatAxisDegrees(deg: Float): String {
        val clean = if (abs(deg) < 0.05f) 0f else deg
        return if (clean == 0f) {
            "0.0°"
        } else {
            String.format(Locale.US, "%+.1f°", clean)
        }
    }
}

/**
 * Simple spirit-level vector icon for the Quick Access Bubble Level card.
 */
internal val SpiritLevelIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "SpiritLevel",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Horizontal spirit level body outline
        path(
            fill = SolidColor(Color.Transparent),
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(3f, 8.5f)
            lineTo(21f, 8.5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 22.5f, 10f)
            lineTo(22.5f, 14f)
            arcTo(1.5f, 1.5f, 0f, false, true, 21f, 15.5f)
            lineTo(3f, 15.5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 1.5f, 14f)
            lineTo(1.5f, 10f)
            arcTo(1.5f, 1.5f, 0f, false, true, 3f, 8.5f)
            close()
        }
        // Vial tick lines
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(8.5f, 8.8f)
            lineTo(8.5f, 15.2f)
            moveTo(15.5f, 8.8f)
            lineTo(15.5f, 15.2f)
        }
        // Centered spirit bubble
        path(fill = SolidColor(Color.White)) {
            moveTo(12f, 10.2f)
            arcTo(1.8f, 1.8f, 0f, true, false, 12f, 13.8f)
            arcTo(1.8f, 1.8f, 0f, true, false, 12f, 10.2f)
            close()
        }
    }.build()
}

/**
 * Minimalist Animated Bubble Level utility screen.
 * Uses a single lifecycle-aware gravity/accelerometer listener with low-pass filtering,
 * large circular bubble dial, subtle crosshairs, live X/Y degree readouts, and LEVEL status.
 */
@Composable
fun BubbleLevelToolScreen(
    context: Context,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isLifecycleResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var filteredXDeg by remember { mutableFloatStateOf(0f) }
    var filteredYDeg by remember { mutableFloatStateOf(0f) }
    var isLevel by remember { mutableStateOf(false) }
    var hasSensorAvailable by remember { mutableStateOf(true) }
    var sensorAccuracy by remember { mutableIntStateOf(SensorManager.SENSOR_STATUS_ACCURACY_HIGH) }

    // Single active sensor listener tied strictly to screen presence & ON_RESUME
    DisposableEffect(context, isLifecycleResumed) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val chosenSensor = gravitySensor ?: accelSensor
        hasSensorAvailable = sensorManager != null && chosenSensor != null

        val filterAlpha = if (gravitySensor != null) 0.34f else 0.18f

        val listener = object : SensorEventListener {
            private var seeded = false
            private var smoothX = 0f
            private var smoothY = 0f

            override fun onSensorChanged(event: SensorEvent?) {
                val vals = event?.values ?: return
                if (vals.size < 3) return
                val tilt = BubbleLevelMath.computeTiltDegrees(vals[0], vals[1], vals[2]) ?: return
                if (!seeded) {
                    smoothX = tilt.xDeg
                    smoothY = tilt.yDeg
                    seeded = true
                } else {
                    smoothX = BubbleLevelMath.lowPassStep(smoothX, tilt.xDeg, filterAlpha)
                    smoothY = BubbleLevelMath.lowPassStep(smoothY, tilt.yDeg, filterAlpha)
                }
                filteredXDeg = smoothX
                filteredYDeg = smoothY
                isLevel = BubbleLevelMath.evaluateIsLevel(smoothX, smoothY, wasLevel = isLevel)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                sensorAccuracy = accuracy
            }
        }

        if (isLifecycleResumed && sensorManager != null && chosenSensor != null) {
            try {
                sensorManager.registerListener(listener, chosenSensor, SensorManager.SENSOR_DELAY_UI)
            } catch (_: Throwable) {
                hasSensorAvailable = false
            }
        }

        onDispose {
            try {
                sensorManager?.unregisterListener(listener)
            } catch (_: Throwable) {}
        }
    }

    val (targetNormX, targetNormY) = BubbleLevelMath.computeNormalizedBubbleOffset(
        xDeg = filteredXDeg,
        yDeg = filteredYDeg
    )

    val animatedBubbleX by animateFloatAsState(
        targetValue = targetNormX,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "bubble_level_pos_x"
    )
    val animatedBubbleY by animateFloatAsState(
        targetValue = targetNormY,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "bubble_level_pos_y"
    )

    val levelAccentColor = c.success
    val tiltedAccentColor = c.accent
    val activeDialColor by animateColorAsState(
        targetValue = if (isLevel) levelAccentColor else tiltedAccentColor,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "bubble_level_accent_color"
    )

    val shouldGlowPulse = isLifecycleResumed && isLevel
    val glowPulseState: State<Float>? = if (shouldGlowPulse) {
        val infiniteTransition = rememberInfiniteTransition(label = "bubble_level_glow_pulse")
        infiniteTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bubble_level_glow_alpha"
        )
    } else {
        null
    }

    val statusText = when {
        !hasSensorAvailable -> "SENSOR UNAVAILABLE"
        isLevel -> "LEVEL"
        else -> "TILTED"
    }

    val isLowAccuracy = hasSensorAvailable &&
        (sensorAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
            sensorAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("bubble_level_screen")
    ) {
        val boxWidth = maxWidth
        val boxHeight = maxHeight
        val isWideLandscape = boxWidth > boxHeight && boxHeight < 480.dp

        if (isWideLandscape) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight(0.88f)
                        .aspectRatio(1f),
                    contentAlignment = Alignment.Center
                ) {
                    BubbleLevelDial(
                        bubbleNormX = animatedBubbleX,
                        bubbleNormY = animatedBubbleY,
                        activeColor = activeDialColor,
                        isLevel = isLevel,
                        glowPulseState = glowPulseState,
                        isDark = c.isDark,
                        surfaceColor = c.surface,
                        subtleSeparator = c.subtleSeparator
                    )
                }

                Column(
                    modifier = Modifier.widthIn(min = 180.dp, max = 260.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    BubbleLevelStatusPill(
                        statusText = statusText,
                        isLevel = isLevel,
                        hasSensorAvailable = hasSensorAvailable,
                        isLowAccuracy = isLowAccuracy,
                        activeColor = activeDialColor
                    )
                    BubbleLevelAngleReadouts(
                        xDeg = filteredXDeg,
                        yDeg = filteredYDeg,
                        isLevel = isLevel,
                        activeColor = activeDialColor
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly
            ) {
                BubbleLevelStatusPill(
                    statusText = statusText,
                    isLevel = isLevel,
                    hasSensorAvailable = hasSensorAvailable,
                    isLowAccuracy = isLowAccuracy,
                    activeColor = activeDialColor
                )

                val dialMaxSize = min(boxWidth.value * 0.84f, boxHeight.value * 0.56f)
                    .coerceAtLeast(180f)
                    .coerceAtMost(330f)
                    .dp

                BubbleLevelDial(
                    bubbleNormX = animatedBubbleX,
                    bubbleNormY = animatedBubbleY,
                    activeColor = activeDialColor,
                    isLevel = isLevel,
                    glowPulseState = glowPulseState,
                    isDark = c.isDark,
                    surfaceColor = c.surface,
                    subtleSeparator = c.subtleSeparator,
                    modifier = Modifier.size(dialMaxSize)
                )

                BubbleLevelAngleReadouts(
                    xDeg = filteredXDeg,
                    yDeg = filteredYDeg,
                    isLevel = isLevel,
                    activeColor = activeDialColor,
                    modifier = Modifier.widthIn(max = 340.dp)
                )
            }
        }
    }
}

@Composable
private fun BubbleLevelStatusPill(
    statusText: String,
    isLevel: Boolean,
    hasSensorAvailable: Boolean,
    isLowAccuracy: Boolean,
    activeColor: Color
) {
    val c = CtecsTheme.colors
    val pillColor by animateColorAsState(
        targetValue = when {
            !hasSensorAvailable -> c.error.copy(alpha = if (c.isDark) 0.18f else 0.12f)
            isLevel -> activeColor.copy(alpha = if (c.isDark) 0.22f else 0.14f)
            else -> c.surface
        },
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "bubble_status_pill_bg"
    )
    val pillTextColor by animateColorAsState(
        targetValue = when {
            !hasSensorAvailable -> c.error
            isLevel -> activeColor
            else -> c.textSecondary
        },
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "bubble_status_pill_text"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !hasSensorAvailable -> c.error.copy(alpha = 0.45f)
            isLevel -> activeColor.copy(alpha = 0.55f)
            else -> c.subtleSeparator.copy(alpha = 0.7f)
        },
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "bubble_status_pill_border"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = pillColor,
            border = BorderStroke(1.dp, borderColor),
            shadowElevation = 0.dp,
            modifier = Modifier.testTag("bubble_level_status_pill")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(pillTextColor)
                )
                AnimatedContent(
                    targetState = statusText,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "bubble_level_status_text_anim"
                ) { targetStatus ->
                    Text(
                        text = targetStatus,
                        color = pillTextColor,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.1.sp,
                        modifier = Modifier.testTag("bubble_level_status_text")
                    )
                }
            }
        }

        if (isLowAccuracy) {
            Text(
                text = "Low sensor accuracy",
                color = c.warning,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("bubble_level_low_accuracy_text")
            )
        }
    }
}

@Composable
private fun BubbleLevelDial(
    bubbleNormX: Float,
    bubbleNormY: Float,
    activeColor: Color,
    isLevel: Boolean,
    glowPulseState: State<Float>?,
    isDark: Boolean,
    surfaceColor: Color,
    subtleSeparator: Color,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .semantics {
                contentDescription = if (isLevel) "Bubble level centered and level" else "Bubble level indicator"
            }
            .testTag("bubble_level_dial")
    ) {
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val radius = size.minDimension * 0.46f
        val pulse = glowPulseState?.value ?: 0.65f

        // Subtle emerald halo around the outer rim when LEVEL
        if (isLevel) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        activeColor.copy(alpha = 0.22f * pulse),
                        activeColor.copy(alpha = 0.06f * pulse),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius * 1.18f
                ),
                radius = radius * 1.18f,
                center = center
            )
        }

        // Translucent dark/glass circular well
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (isDark) {
                    listOf(
                        Color(0xFF131D30),
                        Color(0xFF0A101C)
                    )
                } else {
                    listOf(
                        surfaceColor,
                        Color(0xFFE2E8F0)
                    )
                },
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )

        // Outer glass bezel ring
        drawCircle(
            color = if (isLevel) {
                activeColor.copy(alpha = 0.78f)
            } else {
                subtleSeparator.copy(alpha = if (isDark) 0.90f else 0.85f)
            },
            radius = radius,
            center = center,
            style = Stroke(width = 2.2.dp.toPx())
        )

        // Mid reference ring
        drawCircle(
            color = subtleSeparator.copy(alpha = if (isDark) 0.35f else 0.45f),
            radius = radius * 0.56f,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )

        // Subtle horizontal and vertical crosshair lines
        val crosshairColor = if (isDark) {
            Color.White.copy(alpha = 0.14f)
        } else {
            Color(0xFF334155).copy(alpha = 0.18f)
        }
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()), 0f)
        drawLine(
            color = crosshairColor,
            start = Offset(center.x - radius * 0.92f, center.y),
            end = Offset(center.x + radius * 0.92f, center.y),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dashEffect
        )
        drawLine(
            color = crosshairColor,
            start = Offset(center.x, center.y - radius * 0.92f),
            end = Offset(center.x, center.y + radius * 0.92f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dashEffect
        )

        // Center bullseye target ring
        val targetRingRadius = radius * 0.21f
        drawCircle(
            color = activeColor.copy(alpha = if (isLevel) 0.90f else 0.45f),
            radius = targetRingRadius,
            center = center,
            style = Stroke(width = if (isLevel) 2.2.dp.toPx() else 1.4.dp.toPx())
        )

        // Floating liquid bubble inside circular vial
        val bubbleRadius = radius * 0.165f
        val maxDisplacement = radius - bubbleRadius - 4.dp.toPx()
        val bx = center.x + (bubbleNormX.coerceIn(-1f, 1f) * maxDisplacement)
        val by = center.y + (bubbleNormY.coerceIn(-1f, 1f) * maxDisplacement)
        val bubbleCenter = Offset(bx, by)

        // Soft ambient glow behind the bubble
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    activeColor.copy(alpha = if (isLevel) 0.45f else 0.28f),
                    Color.Transparent
                ),
                center = bubbleCenter,
                radius = bubbleRadius * 1.8f
            ),
            radius = bubbleRadius * 1.8f,
            center = bubbleCenter
        )

        // Main bubble body gradient
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    activeColor.copy(alpha = 0.95f),
                    activeColor.copy(alpha = 0.70f)
                ),
                center = Offset(bubbleCenter.x - bubbleRadius * 0.25f, bubbleCenter.y - bubbleRadius * 0.25f),
                radius = bubbleRadius * 1.2f
            ),
            radius = bubbleRadius,
            center = bubbleCenter
        )

        // Crisp glass rim & top-left specular highlight
        drawCircle(
            color = Color.White.copy(alpha = 0.45f),
            radius = bubbleRadius,
            center = bubbleCenter,
            style = Stroke(width = 1.2.dp.toPx())
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.65f),
            radius = bubbleRadius * 0.28f,
            center = Offset(bubbleCenter.x - bubbleRadius * 0.32f, bubbleCenter.y - bubbleRadius * 0.32f)
        )
    }
}

@Composable
private fun BubbleLevelAngleReadouts(
    xDeg: Float,
    yDeg: Float,
    isLevel: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val angleColor by animateColorAsState(
        targetValue = if (isLevel) activeColor else c.textPrimary,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "bubble_level_angle_text_color"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = c.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isLevel) activeColor.copy(alpha = 0.40f) else c.subtleSeparator.copy(alpha = 0.65f)
        ),
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "X-AXIS",
                    color = c.textSecondary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = BubbleLevelMath.formatAxisDegrees(xDeg),
                    color = angleColor,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = Modifier.testTag("bubble_level_x_angle")
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(36.dp)
                    .background(c.subtleSeparator.copy(alpha = 0.6f))
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "Y-AXIS",
                    color = c.textSecondary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = BubbleLevelMath.formatAxisDegrees(yDeg),
                    color = angleColor,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = Modifier.testTag("bubble_level_y_angle")
                )
            }
        }
    }
}
