package com.example.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilNumeralFontFamily
import com.example.ui.theme.PencilOdometerSeparator
import java.util.Locale
import kotlin.math.ceil

/**
 * Reusable, zero-blink real-time chainage odometer display.
 *
 * Key guarantees across all 5 CTECS themes (System, Light, Dark, Pencil Art Light/Dark):
 * 1. Continuously visible — never dips through an empty/blank frame on updates.
 * 2. Fixed-width tabular digit slots measured once per typography configuration so neighbors
 *    and the '+' separator never shift horizontally when digits change.
 * 3. Only digits that actually change animate with a subtle vertical rolling slide;
 *    unchanged digits remain completely stationary.
 * 4. If a new GPS update arrives mid-transition, the slot smoothly retargets without
 *    restarting from zero or flashing.
 */
@Composable
fun SmoothChainageDisplay(
    chainageText: String,
    mainTextColor: Color,
    digitFontSize: TextUnit = 72.sp,
    fontWeight: FontWeight? = null,
    usePencilSeparator: Boolean = true,
    animationsEnabled: Boolean = true,
    testTagName: String = "home_chainage_digits_row",
    separatorTestTagPrefix: String? = "home_chainage_plus_separator",
    valueTestTag: String? = null,
    exposeMergedText: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isPencilArt = c.isPencilArt
    val activeAccent = c.accent
    val density = LocalDensity.current
    val effectiveWeight = fontWeight ?: if (isPencilArt) FontWeight.Light else FontWeight.Black
    val effectiveSpacing = if (digitFontSize < 34.sp) 0.sp else if (isPencilArt) 0.2.sp else (-0.6).sp
    val tabularStyle = remember(digitFontSize, effectiveSpacing, isPencilArt, effectiveWeight) {
        TextStyle(
            fontFamily = if (isPencilArt) PencilNumeralFontFamily else FontFamily.Default,
            fontSize = digitFontSize,
            lineHeight = digitFontSize * 1.02f,
            fontWeight = effectiveWeight,
            letterSpacing = effectiveSpacing,
            fontFeatureSettings = "tnum",
            textAlign = TextAlign.Center
        )
    }

    // Measure the widest digit ('8') once per style so every digit slot reserves identical width.
    val textMeasurer = rememberTextMeasurer()
    val fixedDigitSlotWidth: Dp = remember(tabularStyle, density) {
        val sampleWidthPx = (0..9).maxOf { d ->
            textMeasurer.measure(text = d.toString(), style = tabularStyle, softWrap = false, maxLines = 1).size.width
        }
        with(density) { (ceil(sampleWidthPx.toDouble()).toFloat()).toDp() }
    }

    val chars = remember(chainageText) { chainageText.toCharArray() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .then(
                if (exposeMergedText) {
                    Modifier.semantics {
                        text = AnnotatedString(chainageText)
                    }
                } else {
                    Modifier
                }
            )
            .then(if (valueTestTag != null) Modifier.testTag(valueTestTag) else Modifier.testTag(testTagName))
    ) {
        chars.forEachIndexed { idx, ch ->
            if (!ch.isDigit()) {
                val sepTag = if (ch == '+' && separatorTestTagPrefix != null) "${separatorTestTagPrefix}_$idx" else null
                val sepModifier = when {
                    exposeMergedText && sepTag != null -> Modifier.clearAndSetSemantics {
                        testTag = sepTag
                    }
                    exposeMergedText -> Modifier.clearAndSetSemantics {}
                    sepTag != null -> Modifier.testTag(sepTag)
                    else -> Modifier
                }
                if (isPencilArt && ch == '+' && usePencilSeparator) {
                    PencilOdometerSeparator(
                        color = activeAccent,
                        fontSize = digitFontSize,
                        modifier = sepModifier
                    )
                } else {
                    Text(
                        text = ch.toString(),
                        color = if (ch == '+') activeAccent else mainTextColor,
                        style = tabularStyle,
                        softWrap = false,
                        maxLines = 1,
                        modifier = sepModifier
                    )
                }
            } else {
                RollingDigitSlot(
                    digit = ch,
                    slotWidth = fixedDigitSlotWidth,
                    textColor = mainTextColor,
                    style = tabularStyle,
                    animationsEnabled = animationsEnabled,
                    modifier = if (exposeMergedText) Modifier.clearAndSetSemantics {} else Modifier
                )
            }
        }
    }
}

/**
 * Single fixed-width rolling digit slot.
 * Renders both outgoing and incoming glyphs in the GPU layer during the short 190ms roll
 * so there is zero blank frame, zero opacity flash, and zero layout shift.
 */
@Composable
internal fun RollingDigitSlot(
    digit: Char,
    slotWidth: Dp,
    textColor: Color,
    style: TextStyle,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    var displayedDigit by remember { mutableStateOf(digit) }
    var previousDigit by remember { mutableStateOf(digit) }
    var rollUp by remember { mutableStateOf(true) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(digit, animationsEnabled) {
        if (digit == displayedDigit) return@LaunchedEffect
        rollUp = digit >= displayedDigit
        previousDigit = displayedDigit
        displayedDigit = digit
        if (!animationsEnabled) {
            progress.snapTo(1f)
            previousDigit = digit
            return@LaunchedEffect
        }
        // If already transitioning, start slightly forward to avoid stuttered restart-from-zero.
        val startFraction = if (progress.value < 0.85f) 0.15f else 0f
        progress.snapTo(startFraction)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 190,
                easing = FastOutSlowInEasing
            )
        )
        previousDigit = digit
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(slotWidth)
            .clipToBounds()
    ) {
        val currentProgress = progress.value
        val showOutgoing = previousDigit != displayedDigit && currentProgress < 0.999f
        val direction = if (rollUp) 1f else -1f

        if (showOutgoing) {
            Text(
                text = previousDigit.toString(),
                color = textColor,
                style = style,
                softWrap = false,
                maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val t = LinearOutSlowInEasing.transform(currentProgress)
                    translationY = -direction * size.height * 0.62f * t
                    alpha = (1f - t * 0.88f).coerceIn(0f, 1f)
                }
            )
        }

        Text(
            text = displayedDigit.toString(),
            color = textColor,
            style = style,
            softWrap = false,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                if (showOutgoing) {
                    val t = FastOutSlowInEasing.transform(currentProgress)
                    translationY = direction * size.height * 0.62f * (1f - t)
                    // Floor incoming opacity softly so the slot never flashes blank.
                    alpha = (0.35f + 0.65f * t).coerceIn(0f, 1f)
                } else {
                    translationY = 0f
                    alpha = 1f
                }
            }
        )
    }
}

/**
 * Stable fixed-width live speed numeral driven by [SpeedAnimationController].
 * Prevents ±1 km/h jitter flashing and eliminates horizontal width shifting next to "km/h".
 */
@Composable
fun SmoothSpeedReadout(
    speedKmh: Float,
    mainTextColor: Color,
    fontSize: TextUnit = 11.5.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    minWidth: Dp = 20.dp,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val smoothedSpeed by rememberSmoothDisplaySpeed(
        rawSpeedKmh = speedKmh,
        animationsEnabled = animationsEnabled
    )
    val text = String.format(Locale.US, "%.0f", smoothedSpeed.coerceAtLeast(0f))
    Text(
        text = text,
        color = mainTextColor,
        fontSize = fontSize,
        fontWeight = fontWeight,
        textAlign = TextAlign.End,
        style = TextStyle(fontFeatureSettings = "tnum"),
        maxLines = 1,
        softWrap = false,
        modifier = modifier.widthIn(min = minWidth)
    )
}

/**
 * Calm GPS status indicator badge with smooth color & opacity transitions
 * across Acquiring, Available, Weak, and Unavailable states.
 */
@Composable
fun SmoothGpsStatusLabel(
    visualState: HomeGpsVisualState,
    text: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val targetColor = when (visualState) {
        HomeGpsVisualState.AVAILABLE -> c.success
        HomeGpsVisualState.ACQUIRING -> c.accentSecondary
        HomeGpsVisualState.WEAK -> c.warning
        HomeGpsVisualState.UNAVAILABLE -> c.error
    }
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "smooth_gps_status_color"
    )
    Text(
        text = text,
        color = animatedColor,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
    )
}
