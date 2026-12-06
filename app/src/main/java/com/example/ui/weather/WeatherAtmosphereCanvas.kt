package com.example.ui.weather

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.model.WeatherConditionType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fluid, battery-conscious ambient weather animation inspired by Google Weather.
 *
 * Dynamically adapts sky gradients and motion to the active [condition], [isDay], [isHeavyRain],
 * and light/AMOLED dark theme. Instantiates zero infinite animation clocks when [isAnimating] is
 * false (lifecycle paused, off-screen, or disabled in Weather Settings).
 */
@Composable
fun WeatherAtmosphereCanvas(
    condition: WeatherConditionType,
    isDay: Boolean,
    isDark: Boolean,
    isAnimating: Boolean,
    modifier: Modifier = Modifier,
    isHeavyRain: Boolean = false
) {
    val effectiveCondition = when {
        !isDay && condition == WeatherConditionType.SUNNY -> WeatherConditionType.NIGHT
        !isDay && (condition == WeatherConditionType.PARTLY_CLOUDY || condition == WeatherConditionType.CLOUDY) ->
            WeatherConditionType.CLOUDY_NIGHT
        else -> condition
    }

    AnimatedContent(
        targetState = Triple(effectiveCondition, isDay, isHeavyRain),
        transitionSpec = {
            fadeIn(tween(420)) togetherWith fadeOut(tween(320))
        },
        label = "weather_atmosphere_scene_transition",
        modifier = modifier
    ) { (sceneCondition, sceneIsDay, heavyRain) ->
        val needsFastClock = sceneCondition == WeatherConditionType.RAINY ||
            sceneCondition == WeatherConditionType.THUNDERSTORM ||
            sceneCondition == WeatherConditionType.SNOWY ||
            sceneCondition == WeatherConditionType.WINDY

        val slowPhase: Float
        val driftPhase: Float
        val precipPhase: Float

        if (isAnimating) {
            val transition = rememberInfiniteTransition(label = "atmosphere_${sceneCondition.name}")
            val s by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 18_000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "atmosphere_slow"
            )
            val d by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 4_800, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "atmosphere_drift"
            )
            slowPhase = s
            driftPhase = d
            precipPhase = if (needsFastClock) {
                val duration = when (sceneCondition) {
                    WeatherConditionType.RAINY -> if (heavyRain) 1_100 else 1_650
                    WeatherConditionType.THUNDERSTORM -> 1_250
                    WeatherConditionType.SNOWY -> 3_400
                    WeatherConditionType.WINDY -> 2_400
                    else -> 2_000
                }
                val p by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = duration, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "atmosphere_precip"
                )
                p
            } else {
                0.35f
            }
        } else {
            slowPhase = 0.22f
            driftPhase = 0.50f
            precipPhase = 0.35f
        }

        val sceneDesc = weatherAtmosphereDescription(sceneCondition, heavyRain)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = sceneDesc }
                .testTag("weather_atmosphere_animation")
        ) {
            drawSkyBackdrop(sceneCondition, sceneIsDay, isDark)
            when (sceneCondition) {
                WeatherConditionType.SUNNY -> drawSunnyAtmosphere(slowPhase, driftPhase, isDark)
                WeatherConditionType.PARTLY_CLOUDY -> drawPartlyCloudyAtmosphere(slowPhase, driftPhase, isDark)
                WeatherConditionType.CLOUDY -> drawCloudyAtmosphere(driftPhase, isDark)
                WeatherConditionType.RAINY -> drawRainAtmosphere(precipPhase, driftPhase, isDark, heavyRain)
                WeatherConditionType.THUNDERSTORM -> drawThunderstormAtmosphere(precipPhase, slowPhase, driftPhase, isDark)
                WeatherConditionType.SNOWY -> drawSnowAtmosphere(precipPhase, driftPhase, isDark)
                WeatherConditionType.FOGGY -> drawFogAtmosphere(driftPhase, isDark)
                WeatherConditionType.NIGHT -> drawNightSkyAtmosphere(slowPhase, driftPhase, isDark)
                WeatherConditionType.CLOUDY_NIGHT -> drawCloudyNightAtmosphere(slowPhase, driftPhase, isDark)
                WeatherConditionType.WINDY -> drawWindyAtmosphere(precipPhase, driftPhase, isDark)
            }
        }
    }
}

internal fun weatherAtmosphereDescription(
    condition: WeatherConditionType,
    isHeavyRain: Boolean = false
): String = when (condition) {
    WeatherConditionType.SUNNY -> "Sunny sky animation"
    WeatherConditionType.PARTLY_CLOUDY -> "Partly cloudy sky animation"
    WeatherConditionType.CLOUDY -> "Cloudy sky animation"
    WeatherConditionType.RAINY -> if (isHeavyRain) "Heavy rain animation" else "Rainy sky animation"
    WeatherConditionType.THUNDERSTORM -> "Thunderstorm animation"
    WeatherConditionType.SNOWY -> "Snowfall animation"
    WeatherConditionType.FOGGY -> "Fog and mist animation"
    WeatherConditionType.NIGHT -> "Clear night sky animation"
    WeatherConditionType.CLOUDY_NIGHT -> "Cloudy night sky animation"
    WeatherConditionType.WINDY -> "Windy sky animation"
}

private fun DrawScope.drawSkyBackdrop(
    condition: WeatherConditionType,
    isDay: Boolean,
    isDark: Boolean
) {
    val colors = when (condition) {
        WeatherConditionType.SUNNY -> if (isDark) {
            listOf(Color(0xFF452A06).copy(alpha = 0.42f), Color(0xFF1A140B).copy(alpha = 0.16f), Color.Transparent)
        } else {
            listOf(Color(0xFFFFE082).copy(alpha = 0.28f), Color(0xFFBAE6FD).copy(alpha = 0.14f), Color.Transparent)
        }
        WeatherConditionType.PARTLY_CLOUDY -> if (isDark) {
            listOf(Color(0xFF1E3A5F).copy(alpha = 0.36f), Color(0xFF2B2412).copy(alpha = 0.14f), Color.Transparent)
        } else {
            listOf(Color(0xFF93C5FD).copy(alpha = 0.24f), Color(0xFFFEF3C7).copy(alpha = 0.16f), Color.Transparent)
        }
        WeatherConditionType.CLOUDY -> if (isDark) {
            listOf(Color(0xFF334155).copy(alpha = 0.36f), Color(0xFF1E293B).copy(alpha = 0.14f), Color.Transparent)
        } else {
            listOf(Color(0xFFCBD5E1).copy(alpha = 0.32f), Color(0xFFE2E8F0).copy(alpha = 0.12f), Color.Transparent)
        }
        WeatherConditionType.RAINY -> if (isDark) {
            listOf(Color(0xFF0C4A6E).copy(alpha = 0.40f), Color(0xFF0F172A).copy(alpha = 0.18f), Color.Transparent)
        } else {
            listOf(Color(0xFF7DD3FC).copy(alpha = 0.26f), Color(0xFFCBD5E1).copy(alpha = 0.16f), Color.Transparent)
        }
        WeatherConditionType.THUNDERSTORM -> if (isDark) {
            listOf(Color(0xFF312E81).copy(alpha = 0.44f), Color(0xFF1E1B4B).copy(alpha = 0.20f), Color.Transparent)
        } else {
            listOf(Color(0xFF818CF8).copy(alpha = 0.26f), Color(0xFF94A3B8).copy(alpha = 0.18f), Color.Transparent)
        }
        WeatherConditionType.SNOWY -> if (isDark) {
            listOf(Color(0xFF1E3A5F).copy(alpha = 0.38f), Color(0xFF0F172A).copy(alpha = 0.14f), Color.Transparent)
        } else {
            listOf(Color(0xFFE0F2FE).copy(alpha = 0.48f), Color(0xFFBAE6FD).copy(alpha = 0.18f), Color.Transparent)
        }
        WeatherConditionType.FOGGY -> if (isDark) {
            listOf(Color(0xFF475569).copy(alpha = 0.32f), Color(0xFF1E293B).copy(alpha = 0.14f), Color.Transparent)
        } else {
            listOf(Color(0xFFCBD5E1).copy(alpha = 0.36f), Color(0xFFF1F5F9).copy(alpha = 0.18f), Color.Transparent)
        }
        WeatherConditionType.NIGHT, WeatherConditionType.CLOUDY_NIGHT -> if (isDark) {
            listOf(Color(0xFF1E1B4B).copy(alpha = 0.50f), Color(0xFF0F172A).copy(alpha = 0.20f), Color.Transparent)
        } else {
            listOf(Color(0xFF6366F1).copy(alpha = 0.18f), Color(0xFF94A3B8).copy(alpha = 0.10f), Color.Transparent)
        }
        WeatherConditionType.WINDY -> if (isDark) {
            listOf(Color(0xFF064E3B).copy(alpha = 0.34f), Color(0xFF0F2942).copy(alpha = 0.16f), Color.Transparent)
        } else {
            listOf(Color(0xFFA7F3D0).copy(alpha = 0.28f), Color(0xFFBAE6FD).copy(alpha = 0.14f), Color.Transparent)
        }
    }

    drawRect(
        brush = Brush.linearGradient(
            colors = colors,
            start = Offset(size.width * if (isDay) 0.85f else 0.9f, 0f),
            end = Offset(size.width * 0.1f, size.height)
        )
    )
}

private fun DrawScope.drawSunnyAtmosphere(slowPhase: Float, driftPhase: Float, isDark: Boolean) {
    val sunCenter = Offset(size.width * 0.84f, size.height * 0.28f)
    val baseR = size.minDimension * 0.52f

    // Warm breathing solar corona
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFD54F).copy(alpha = (if (isDark) 0.22f else 0.26f) + 0.08f * driftPhase),
                Color(0xFFFFB300).copy(alpha = if (isDark) 0.08f else 0.10f),
                Color.Transparent
            ),
            center = sunCenter,
            radius = baseR * (1.28f + 0.12f * driftPhase)
        ),
        radius = baseR * (1.28f + 0.12f * driftPhase),
        center = sunCenter
    )

    // Soft rotating sunbeams
    rotate(degrees = slowPhase * 360f, pivot = sunCenter) {
        val beamColor = Color(0xFFFFCA28).copy(alpha = if (isDark) 0.11f else 0.14f)
        for (i in 0 until 6) {
            val angle = (i * 60.0) * PI / 180.0
            val start = Offset(
                sunCenter.x + (cos(angle) * baseR * 0.42f).toFloat(),
                sunCenter.y + (sin(angle) * baseR * 0.42f).toFloat()
            )
            val end = Offset(
                sunCenter.x + (cos(angle) * baseR * 1.15f).toFloat(),
                sunCenter.y + (sin(angle) * baseR * 1.15f).toFloat()
            )
            drawLine(
                color = beamColor,
                start = start,
                end = end,
                strokeWidth = size.minDimension * 0.055f,
                cap = StrokeCap.Round
            )
        }
    }

    // Subtle floating sunlight glints
    val glintColor = Color(0xFFFFF3C4)
    val glints = listOf(0.58f to 0.24f, 0.72f to 0.66f, 0.44f to 0.44f)
    glints.forEachIndexed { idx, (fx, fy) ->
        val wave = sin((slowPhase * 2.0 * PI) + idx * 1.9).toFloat()
        val alpha = (0.14f + 0.14f * ((wave + 1f) * 0.5f)) * (if (isDark) 0.9f else 1.0f)
        drawCircle(
            color = glintColor.copy(alpha = alpha),
            radius = size.minDimension * (0.018f + 0.008f * idx),
            center = Offset(size.width * fx + wave * 6f, size.height * fy - driftPhase * 4f)
        )
    }
}

private fun DrawScope.drawPartlyCloudyAtmosphere(slowPhase: Float, driftPhase: Float, isDark: Boolean) {
    val sunCenter = Offset(size.width * 0.84f, size.height * 0.26f)
    val r = size.minDimension * 0.46f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFD54F).copy(alpha = (if (isDark) 0.18f else 0.22f) + 0.06f * driftPhase),
                Color.Transparent
            ),
            center = sunCenter,
            radius = r * 1.3f
        ),
        radius = r * 1.3f,
        center = sunCenter
    )
    drawAmbientCloudBand(
        centerX = size.width * 0.72f + (driftPhase - 0.5f) * size.width * 0.08f,
        centerY = size.height * 0.48f,
        width = size.width * 0.42f,
        alpha = if (isDark) 0.10f else 0.28f,
        tint = if (isDark) Color(0xFFCBD5E1) else Color.White
    )
    drawAmbientCloudBand(
        centerX = size.width * 0.52f - (driftPhase - 0.5f) * size.width * 0.06f,
        centerY = size.height * 0.22f,
        width = size.width * 0.30f,
        alpha = if (isDark) 0.08f else 0.22f,
        tint = if (isDark) Color(0xFF94A3B8) else Color.White
    )
    // Gentle sun glint
    val glint = 0.5f + 0.5f * sin(slowPhase * 2.0 * PI).toFloat()
    drawCircle(
        color = Color(0xFFFFE082).copy(alpha = 0.08f + 0.06f * glint),
        radius = r * 0.35f,
        center = sunCenter
    )
}

private fun DrawScope.drawCloudyAtmosphere(driftPhase: Float, isDark: Boolean) {
    val backTint = if (isDark) Color(0xFF94A3B8) else Color(0xFF94A3B8)
    val frontTint = if (isDark) Color(0xFFCBD5E1) else Color.White
    drawAmbientCloudBand(
        centerX = size.width * 0.76f + (driftPhase - 0.5f) * size.width * 0.09f,
        centerY = size.height * 0.28f,
        width = size.width * 0.48f,
        alpha = if (isDark) 0.11f else 0.20f,
        tint = backTint
    )
    drawAmbientCloudBand(
        centerX = size.width * 0.54f - (driftPhase - 0.5f) * size.width * 0.07f,
        centerY = size.height * 0.58f,
        width = size.width * 0.44f,
        alpha = if (isDark) 0.09f else 0.26f,
        tint = frontTint
    )
}

private fun DrawScope.drawRainAtmosphere(
    precipPhase: Float,
    driftPhase: Float,
    isDark: Boolean,
    isHeavy: Boolean
) {
    drawAmbientCloudBand(
        centerX = size.width * 0.72f + (driftPhase - 0.5f) * size.width * 0.05f,
        centerY = size.height * 0.16f,
        width = size.width * 0.56f,
        alpha = if (isDark) 0.12f else 0.20f,
        tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    )

    val dropColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val columns = if (isHeavy) {
        listOf(0.42f, 0.50f, 0.58f, 0.65f, 0.72f, 0.79f, 0.86f, 0.93f)
    } else {
        listOf(0.48f, 0.58f, 0.68f, 0.78f, 0.88f, 0.95f)
    }
    val phaseOffsets = listOf(0.0f, 0.37f, 0.71f, 0.19f, 0.56f, 0.83f, 0.29f, 0.64f)

    columns.forEachIndexed { idx, xFrac ->
        val progress = (precipPhase + phaseOffsets[idx % phaseOffsets.size]) % 1f
        val startX = size.width * xFrac - progress * size.width * (if (isHeavy) 0.07f else 0.05f)
        val startY = size.height * (-0.08f + progress * 1.06f)
        val len = size.height * (if (isHeavy) 0.19f else 0.14f)
        val fade = (1f - abs(progress - 0.5f) * 1.85f).coerceIn(0.08f, 1f)
        val alpha = fade * (if (isHeavy) 0.42f else 0.32f)
        drawLine(
            color = dropColor.copy(alpha = alpha),
            start = Offset(startX, startY),
            end = Offset(startX - len * 0.24f, startY + len),
            strokeWidth = if (isHeavy) 2.2f else 1.7f,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawThunderstormAtmosphere(
    precipPhase: Float,
    slowPhase: Float,
    driftPhase: Float,
    isDark: Boolean
) {
    // Subtle intermittent cloud-flash glow (smooth curve, never harsh flashing)
    val flashWindow = (slowPhase * 3f) % 1f
    val flashStrength = when {
        flashWindow in 0.84f..0.90f -> sin(((flashWindow - 0.84f) / 0.06f) * PI).toFloat()
        flashWindow in 0.92f..0.96f -> sin(((flashWindow - 0.92f) / 0.04f) * PI).toFloat() * 0.65f
        else -> 0f
    }

    if (flashStrength > 0.01f) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFFEF08A).copy(alpha = flashStrength * (if (isDark) 0.20f else 0.24f)),
                    Color(0xFF93C5FD).copy(alpha = flashStrength * 0.08f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.78f, size.height * 0.25f),
                radius = size.width * 0.45f
            ),
            radius = size.width * 0.45f,
            center = Offset(size.width * 0.78f, size.height * 0.25f)
        )
    }

    drawAmbientCloudBand(
        centerX = size.width * 0.74f + (driftPhase - 0.5f) * size.width * 0.05f,
        centerY = size.height * 0.18f,
        width = size.width * 0.58f,
        alpha = if (isDark) 0.16f else 0.22f,
        tint = Color(0xFF64748B)
    )
    drawRainAtmosphere(precipPhase, driftPhase, isDark, isHeavy = true)
}

private fun DrawScope.drawSnowAtmosphere(precipPhase: Float, driftPhase: Float, isDark: Boolean) {
    val flakeColor = if (isDark) Color(0xFFE0F2FE) else Color(0xFF38BDF8)
    val xs = listOf(0.45f, 0.55f, 0.64f, 0.73f, 0.82f, 0.90f, 0.60f, 0.78f)
    val offsets = listOf(0.0f, 0.42f, 0.18f, 0.67f, 0.31f, 0.81f, 0.53f, 0.92f)

    xs.forEachIndexed { idx, xFrac ->
        val progress = (precipPhase + offsets[idx]) % 1f
        val sway = sin((progress * 2.0 * PI) + idx * 1.4).toFloat() * size.width * 0.022f
        val x = size.width * xFrac + sway
        val y = size.height * (-0.05f + progress * 1.05f)
        val fade = (1f - abs(progress - 0.5f) * 1.75f).coerceIn(0.10f, 1f)
        val radius = if (idx % 2 == 0) 2.8f else 1.9f
        drawCircle(
            color = flakeColor.copy(alpha = fade * (if (isDark) 0.55f else 0.45f)),
            radius = radius,
            center = Offset(x, y)
        )
    }
    drawAmbientCloudBand(
        centerX = size.width * 0.76f + (driftPhase - 0.5f) * size.width * 0.04f,
        centerY = size.height * 0.18f,
        width = size.width * 0.45f,
        alpha = if (isDark) 0.10f else 0.24f,
        tint = Color.White
    )
}

private fun DrawScope.drawFogAtmosphere(driftPhase: Float, isDark: Boolean) {
    val mistColor = if (isDark) Color(0xFFCBD5E1) else Color(0xFF64748B)
    val bands = listOf(
        Triple(0.24f, 0.62f, 1f),
        Triple(0.50f, 0.74f, -1f),
        Triple(0.76f, 0.58f, 1f)
    )
    bands.forEachIndexed { idx, (yFrac, widthFrac, dir) ->
        val shift = (driftPhase - 0.5f) * size.width * 0.10f * dir
        val barW = size.width * widthFrac
        val barH = size.height * 0.13f
        val left = size.width * 0.36f + shift
        val top = size.height * yFrac - barH * 0.5f
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    mistColor.copy(alpha = (if (isDark) 0.14f else 0.16f) - idx * 0.02f),
                    Color.Transparent
                ),
                startX = left,
                endX = left + barW
            ),
            topLeft = Offset(left, top),
            size = Size(barW, barH),
            cornerRadius = CornerRadius(barH * 0.5f, barH * 0.5f)
        )
    }
}

private fun DrawScope.drawNightSkyAtmosphere(slowPhase: Float, driftPhase: Float, isDark: Boolean) {
    // Soft moonlit atmospheric glow on upper right
    val moonCenter = Offset(size.width * 0.84f, size.height * 0.34f)
    val glowR = size.minDimension * 0.58f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFF818CF8).copy(alpha = (if (isDark) 0.20f else 0.14f) + 0.06f * driftPhase),
                Color(0xFF6366F1).copy(alpha = if (isDark) 0.06f else 0.04f),
                Color.Transparent
            ),
            center = moonCenter,
            radius = glowR
        ),
        radius = glowR,
        center = moonCenter
    )

    // Twinkling stars across the upper-right sky
    val starColor = if (isDark) Color(0xFFFEF9C3) else Color(0xFF4338CA)
    val stars = listOf(
        Triple(0.52f, 0.20f, 0.0f),
        Triple(0.63f, 0.32f, 0.35f),
        Triple(0.71f, 0.16f, 0.70f),
        Triple(0.91f, 0.22f, 0.20f),
        Triple(0.60f, 0.64f, 0.55f),
        Triple(0.88f, 0.72f, 0.85f),
        Triple(0.45f, 0.42f, 0.45f)
    )
    stars.forEachIndexed { idx, (fx, fy, offset) ->
        val twinkle = 0.5f + 0.5f * sin(((slowPhase * 3.0 + offset) * 2.0 * PI)).toFloat()
        val alpha = (0.18f + 0.52f * twinkle) * (if (isDark) 1.0f else 0.55f)
        val starR = (if (idx % 2 == 0) 2.2f else 1.5f) + twinkle * 0.9f
        val pos = Offset(size.width * fx, size.height * fy)
        drawCircle(color = starColor.copy(alpha = alpha), radius = starR * 0.55f, center = pos)
        if (idx % 2 == 0) {
            drawLine(
                color = starColor.copy(alpha = alpha * 0.8f),
                start = Offset(pos.x - starR * 1.4f, pos.y),
                end = Offset(pos.x + starR * 1.4f, pos.y),
                strokeWidth = 1.1f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = starColor.copy(alpha = alpha * 0.8f),
                start = Offset(pos.x, pos.y - starR * 1.4f),
                end = Offset(pos.x, pos.y + starR * 1.4f),
                strokeWidth = 1.1f,
                cap = StrokeCap.Round
            )
        }
    }

    // Delicate occasional shooting star trail
    if (slowPhase in 0.72f..0.82f) {
        val t = (slowPhase - 0.72f) / 0.10f
        val fade = sin(t * PI).toFloat()
        val sx = size.width * (0.52f + t * 0.26f)
        val sy = size.height * (0.12f + t * 0.24f)
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, starColor.copy(alpha = 0.55f * fade)),
                start = Offset(sx - 24f, sy - 14f),
                end = Offset(sx, sy)
            ),
            start = Offset(sx - 24f, sy - 14f),
            end = Offset(sx, sy),
            strokeWidth = 1.6f,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawCloudyNightAtmosphere(slowPhase: Float, driftPhase: Float, isDark: Boolean) {
    drawNightSkyAtmosphere(slowPhase, driftPhase, isDark)
    drawAmbientCloudBand(
        centerX = size.width * 0.68f + (driftPhase - 0.5f) * size.width * 0.08f,
        centerY = size.height * 0.54f,
        width = size.width * 0.44f,
        alpha = if (isDark) 0.14f else 0.16f,
        tint = if (isDark) Color(0xFF64748B) else Color(0xFF475569)
    )
}

private fun DrawScope.drawWindyAtmosphere(precipPhase: Float, driftPhase: Float, isDark: Boolean) {
    val lineColor = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
    val shift = (precipPhase - 0.5f) * size.width * 0.16f
    val yLevels = listOf(0.28f, 0.52f, 0.74f)
    yLevels.forEachIndexed { idx, yFrac ->
        val y = size.height * yFrac + (driftPhase - 0.5f) * 4f * (if (idx % 2 == 0) 1f else -1f)
        val startX = size.width * (0.42f + idx * 0.06f) + shift * (if (idx == 1) 1.2f else 0.8f)
        val endX = startX + size.width * 0.34f
        val path = Path().apply {
            moveTo(startX, y)
            cubicTo(
                startX + size.width * 0.12f, y - 8f,
                endX - size.width * 0.10f, y + 8f,
                endX, y - 3f
            )
        }
        drawPath(
            path = path,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    lineColor.copy(alpha = if (isDark) 0.24f else 0.22f),
                    Color.Transparent
                ),
                startX = startX,
                endX = endX
            ),
            style = Stroke(width = 2.2f, cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawAmbientCloudBand(
    centerX: Float,
    centerY: Float,
    width: Float,
    alpha: Float,
    tint: Color
) {
    val h = width * 0.28f
    val color = tint.copy(alpha = alpha)
    drawCircle(color = color, radius = h * 0.62f, center = Offset(centerX - width * 0.22f, centerY))
    drawCircle(color = color, radius = h * 0.82f, center = Offset(centerX, centerY - h * 0.16f))
    drawCircle(color = color, radius = h * 0.56f, center = Offset(centerX + width * 0.24f, centerY + h * 0.04f))
}
