package com.example.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ChainageSource
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.MatchConfidence
import com.example.ui.theme.CtecsTheme
import java.util.Locale

/**
 * Dynamic alignment/calibration source classification for the Home Page Chainage Card.
 */
enum class HomeChainageSourceKind(val label: String) {
    CALIBRATED("Calibrated"),
    KMZ("KMZ"),
    MANUAL("Manual"),
    GPS_ONLY("GPS"),
    NO_ROUTE("No Route")
}

/**
 * Visual quality level encoded by the Home Page Chainage Card animated status bulb.
 */
enum class HomeChainageBulbQuality(val semanticLabel: String) {
    GOOD("Good"),
    AVERAGE("Average"),
    POOR("Poor"),
    UNAVAILABLE("Unavailable")
}

/**
 * Resolves the Home Page Chainage Card's dynamic source status purely from existing
 * route, match confidence, and calibration state without modifying calculations or displaying "Outside".
 */
internal fun resolveHomeChainageSourceKind(
    source: ChainageSource,
    hasActiveRoute: Boolean,
    confidence: MatchConfidence,
    calibrationValidationStatus: String?
): HomeChainageSourceKind {
    if (source == ChainageSource.MANUAL) return HomeChainageSourceKind.MANUAL
    if (!hasActiveRoute) return HomeChainageSourceKind.NO_ROUTE
    if (confidence == MatchConfidence.NO_MATCH) return HomeChainageSourceKind.GPS_ONLY

    val isCalibratedActive = source == ChainageSource.CUSTOM_CORRECTION &&
        calibrationValidationStatus != KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name &&
        calibrationValidationStatus != KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name

    return when {
        isCalibratedActive -> HomeChainageSourceKind.CALIBRATED
        source == ChainageSource.KMZ -> HomeChainageSourceKind.KMZ
        else -> HomeChainageSourceKind.GPS_ONLY
    }
}

/**
 * Maps existing chainage confidence, GPS availability, and alignment state to the status bulb color state.
 * Never invents or overrides underlying chainage thresholds.
 */
internal fun resolveHomeChainageBulbQuality(
    confidence: MatchConfidence,
    hasActiveRoute: Boolean,
    hasGpsFix: Boolean,
    isGpsStaleOrUnavailable: Boolean,
    isAwaitingReliableFix: Boolean,
    calibrationValidationStatus: String?
): HomeChainageBulbQuality {
    if (!hasActiveRoute ||
        !hasGpsFix ||
        isGpsStaleOrUnavailable ||
        isAwaitingReliableFix ||
        confidence == MatchConfidence.NO_MATCH
    ) {
        return HomeChainageBulbQuality.UNAVAILABLE
    }

    if (calibrationValidationStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name) {
        return HomeChainageBulbQuality.AVERAGE
    }

    return when (confidence) {
        MatchConfidence.HIGH -> HomeChainageBulbQuality.GOOD
        MatchConfidence.MEDIUM -> HomeChainageBulbQuality.AVERAGE
        MatchConfidence.LOW -> HomeChainageBulbQuality.POOR
        MatchConfidence.NO_MATCH -> HomeChainageBulbQuality.UNAVAILABLE
    }
}

internal fun resolveHomeBulbColor(
    quality: HomeChainageBulbQuality,
    isDark: Boolean
): Color = when (quality) {
    HomeChainageBulbQuality.GOOD -> if (isDark) Color(0xFF00E65E) else Color(0xFF16A34A)
    HomeChainageBulbQuality.AVERAGE -> Color(0xFFF59E0B)
    HomeChainageBulbQuality.POOR -> Color(0xFFEF4444)
    HomeChainageBulbQuality.UNAVAILABLE -> if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
}

/**
 * Compact, draw-phase isolated animated status bulb.
 * Smoothly transitions color on status changes and maintains a gentle breathing glow
 * without restarting animations on frequent GPS coordinate updates.
 */
@Composable
internal fun HomeChainageStatusBulb(
    quality: HomeChainageBulbQuality,
    isDark: Boolean,
    animationsEnabled: Boolean,
    bulbSize: Dp = 14.dp,
    ambientPulseState: State<Float>? = null,
    modifier: Modifier = Modifier
) {
    val animatedColor by animateColorAsState(
        targetValue = resolveHomeBulbColor(quality, isDark),
        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        label = "home_chainage_bulb_color"
    )

    val shouldPulse = animationsEnabled && quality != HomeChainageBulbQuality.UNAVAILABLE
    val pulseFractionState: State<Float>? = when {
        !shouldPulse -> null
        ambientPulseState != null -> ambientPulseState
        else -> {
            val infiniteTransition = rememberInfiniteTransition(label = "home_chainage_bulb_pulse")
            infiniteTransition.animateFloat(
                initialValue = 0.68f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "home_chainage_bulb_alpha"
            )
        }
    }

    Canvas(
        modifier = modifier
            .size(bulbSize)
            .semantics {
                contentDescription = "Alignment status ${quality.semanticLabel}"
            }
            .testTag("home_chainage_status_bulb")
    ) {
        val baseColor = animatedColor
        val pulse = pulseFractionState?.value ?: if (quality == HomeChainageBulbQuality.UNAVAILABLE) 0.15f else 0.55f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val coreRadius = size.minDimension * 0.27f

        if (quality != HomeChainageBulbQuality.UNAVAILABLE) {
            val haloRadius = size.minDimension * (0.44f + 0.06f * pulse)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        baseColor.copy(alpha = 0.36f * (0.45f + 0.55f * pulse)),
                        baseColor.copy(alpha = 0.12f * pulse),
                        Color.Transparent
                    ),
                    center = center,
                    radius = haloRadius
                ),
                radius = haloRadius,
                center = center
            )
        }

        drawCircle(
            color = baseColor.copy(alpha = if (quality == HomeChainageBulbQuality.UNAVAILABLE) 0.72f else 0.96f),
            radius = coreRadius,
            center = center
        )

        // Subtle glass specular highlight inside the LED bulb
        if (quality != HomeChainageBulbQuality.UNAVAILABLE) {
            drawCircle(
                color = Color.White.copy(alpha = 0.58f),
                radius = coreRadius * 0.32f,
                center = Offset(center.x - coreRadius * 0.26f, center.y - coreRadius * 0.26f)
            )
        }
    }
}

/**
 * Single-line compact status footer for the Home Page Chainage Card:
 * [KMZ / Calibrated]  [Animated Status Bulb] [Offset Value]  [GPS Accuracy]
 */
@Composable
internal fun HomeChainageSingleLineStatusRow(
    sourceKind: HomeChainageSourceKind,
    bulbQuality: HomeChainageBulbQuality,
    offsetText: String,
    gpsAccuracyText: String,
    isDark: Boolean,
    mainTextColor: Color,
    subTextColor: Color,
    isCompactLayout: Boolean,
    hasBottomRightPrecision: Boolean,
    endPaddingForPrecision: Dp,
    centerStatusRow: Boolean,
    animationsEnabled: Boolean,
    speedText: String? = null,
    isOffsetStale: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors

    val targetSourceColor = when (sourceKind) {
        HomeChainageSourceKind.CALIBRATED -> c.accentSecondary
        HomeChainageSourceKind.KMZ -> c.success
        HomeChainageSourceKind.MANUAL -> c.error
        HomeChainageSourceKind.GPS_ONLY, HomeChainageSourceKind.NO_ROUTE -> subTextColor
    }
    val animatedSourceColor by animateColorAsState(
        targetValue = targetSourceColor,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "home_chainage_source_color"
    )
    val animatedBulbColor by animateColorAsState(
        targetValue = resolveHomeBulbColor(bulbQuality, isDark),
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "home_chainage_gps_icon_color"
    )

    val textSize = if (isCompactLayout) 10.sp else 11.sp
    val badgeTextSize = if (isCompactLayout) 9.5.sp else 10.5.sp
    val horizontalGap = if (isCompactLayout) 6.dp else 9.dp
    val dividerColor = subTextColor.copy(alpha = if (isDark) 0.28f else 0.24f)

    val rowPaddingModifier = if (hasBottomRightPrecision) {
        if (centerStatusRow) {
            Modifier.padding(horizontal = endPaddingForPrecision)
        } else {
            Modifier.padding(start = 4.dp, end = endPaddingForPrecision)
        }
    } else {
        Modifier
    }

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .then(rowPaddingModifier)
            .testTag("home_chainage_status_row")
    ) {
        // 1. Dynamic KMZ / Calibrated Status Badge
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(animatedSourceColor.copy(alpha = if (isDark) 0.18f else 0.12f))
                .padding(
                    horizontal = if (isCompactLayout) 6.dp else 7.dp,
                    vertical = if (isCompactLayout) 2.dp else 2.5.dp
                )
                .testTag("home_chainage_source_badge")
        ) {
            AnimatedContent(
                targetState = sourceKind.label,
                transitionSpec = {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                },
                label = "home_chainage_source_text_anim"
            ) { label ->
                Text(
                    text = label,
                    color = animatedSourceColor,
                    fontSize = badgeTextSize,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Spacer(modifier = Modifier.width(horizontalGap))

        // 2. Animated Status Bulb immediately before Offset Value ("↔ 12 m" / "↔ 1.2 km" / "↔ --")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactLayout) 3.dp else 4.dp)
        ) {
            HomeChainageStatusBulb(
                quality = bulbQuality,
                isDark = isDark,
                animationsEnabled = animationsEnabled,
                bulbSize = if (isCompactLayout) 12.dp else 13.dp
            )
            Text(
                text = offsetText,
                color = if (isOffsetStale) {
                    subTextColor.copy(alpha = if (isDark) 0.72f else 0.70f)
                } else {
                    mainTextColor
                },
                fontSize = textSize,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.testTag("home_chainage_offset_text")
            )
        }

        if (!speedText.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(if (isCompactLayout) 4.dp else 6.dp))
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(10.dp)
                    .background(dividerColor)
            )
            Spacer(modifier = Modifier.width(if (isCompactLayout) 4.dp else 6.dp))
            Text(
                text = speedText,
                color = subTextColor.copy(alpha = if (isDark) 0.90f else 0.88f),
                fontSize = textSize,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.testTag("home_chainage_speed_text")
            )
        }

        Spacer(modifier = Modifier.width(horizontalGap))
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(10.dp)
                .background(dividerColor)
        )
        Spacer(modifier = Modifier.width(horizontalGap))

        // 3. Compact Live GPS Accuracy
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.weight(1f, fill = false)
        ) {
            Icon(
                imageVector = Icons.Default.GpsFixed,
                contentDescription = "GPS Accuracy",
                tint = animatedBulbColor.copy(alpha = 0.90f),
                modifier = Modifier.size(if (isCompactLayout) 10.dp else 11.dp)
            )
            Text(
                text = gpsAccuracyText,
                color = subTextColor.copy(alpha = if (isDark) 0.92f else 0.90f),
                fontSize = textSize,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("home_chainage_gps_accuracy")
            )
        }
    }
}

internal fun resolveHeroChainageFontSizeSp(
    containerWidthDp: Float,
    charCount: Int,
    hasLetters: Boolean,
    useStackedBadges: Boolean,
    isCompact: Boolean,
    isLongSideText: Boolean,
    fontScale: Float
): Float {
    val safeCharCount = charCount.coerceAtLeast(6)
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val widthPerCharFactor = if (hasLetters) 0.72f else 0.54f
    return if (useStackedBadges) {
        val availForDigits = (containerWidthDp - 16f).coerceAtLeast(140f)
        val calculatedSp = availForDigits / (safeCharCount * widthPerCharFactor * safeFontScale)
        val maxCap = when {
            containerWidthDp < 330f -> 58f
            isCompact -> 64f
            containerWidthDp < 400f -> 72f
            else -> 80f
        }
        calculatedSp.coerceIn(30f, maxCap)
    } else {
        val kmBadgeW = if (containerWidthDp < 360f) 38f else 44f
        val sideBadgeW = if (isLongSideText) 95f else if (containerWidthDp < 360f) 68f else 80f
        val availForDigits = (containerWidthDp - kmBadgeW - sideBadgeW - 22f).coerceAtLeast(115f)
        val calculatedSp = availForDigits / (safeCharCount * widthPerCharFactor * safeFontScale)
        val maxCap = when {
            containerWidthDp < 360f -> 54f
            containerWidthDp < 400f -> 64f
            containerWidthDp < 460f -> 74f
            else -> 82f
        }
        calculatedSp.coerceIn(28f, maxCap)
    }
}

/**
 * Formats the perpendicular geodesic offset from the nearest valid KMZ/KML alignment segment.
 * - Below 1,000 m: integer metres (e.g. `↔ 8 m`, `↔ 45 m`, `↔ 850 m`).
 * - At or above 1,000 m: kilometres with 1 decimal (e.g. `↔ 1.2 km`, `↔ 2.4 km`).
 * - Unavailable / invalid alignment: `↔ --` (never `0`).
 */
internal fun formatHomeChainageOffset(
    offsetMetres: Double?,
    hasActiveRoute: Boolean,
    confidence: MatchConfidence,
    source: ChainageSource
): String {
    val validOffset = offsetMetres?.takeIf { it.isFinite() && it >= 0.0 }
    if (!hasActiveRoute || source == ChainageSource.MANUAL || validOffset == null) {
        return "↔ --"
    }
    return formatAlignmentOffsetDistance(validOffset, includeSymbol = true)
}

internal fun formatAlignmentOffsetDistance(
    distanceMetres: Double?,
    includeSymbol: Boolean = false
): String {
    val valid = distanceMetres?.takeIf { it.isFinite() && it >= 0.0 }
    val body = when {
        valid == null -> "--"
        valid < 1000.0 -> "${kotlin.math.round(valid).toInt()} m"
        else -> String.format(Locale.US, "%.1f km", valid / 1000.0)
    }
    return if (includeSymbol) "↔ $body" else body
}

internal fun formatHomeGpsAccuracyText(
    gpsAccuracyMetres: Float?,
    hasGpsFix: Boolean,
    isGpsStaleOrUnavailable: Boolean,
    isAwaitingReliableFix: Boolean,
    gpsAvailabilityStatus: String?
): String {
    return when {
        isAwaitingReliableFix -> "Awaiting GPS"
        isGpsStaleOrUnavailable || !hasGpsFix -> {
            gpsAvailabilityStatus
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals("READY", ignoreCase = true) && it.length <= 16 }
                ?: "GPS --"
        }
        gpsAccuracyMetres != null && gpsAccuracyMetres > 0f -> {
            String.format(Locale.US, "±%.0fm", gpsAccuracyMetres)
        }
        else -> "±--m"
    }
}
