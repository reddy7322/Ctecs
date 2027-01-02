package com.example.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Reusable, zero-blink, continuous odometer chainage display across all 5 CTECS themes
 * (System, Light, Dark, Pencil Art Light, Pencil Art Dark).
 *
 * Supports two seamless modes:
 * - String mode: pass [chainageText] — each digit slot maintains its own critically-damped
 *   drum wheel (`RollingDigitSlot`) driven by a single frame-clock loop without restarting.
 * - Continuous engine mode: pass [continuousMetresState] from [ContinuousChainagePresentationEngine]
 *   so digits glide smoothly between validated GPS fixes with authentic km-boundary carry waves
 *   (`167+999.7 -> 168+000.0`). Unchanged digits remain 100% locked.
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
    continuousMetresState: State<Double?>? = null,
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

    // Measure the widest digit once per typography configuration so every digit slot reserves
    // identical width and the '+' separator never shifts horizontally.
    val textMeasurer = rememberTextMeasurer()
    val fixedDigitSlotWidth: Dp = remember(tabularStyle, density) {
        val sampleWidthPx = (0..9).maxOf { d ->
            textMeasurer.measure(text = d.toString(), style = tabularStyle, softWrap = false, maxLines = 1).size.width
        }
        with(density) { ceil(sampleWidthPx.toDouble()).toFloat().toDp() }
    }

    val continuousMetres = continuousMetresState?.value
    val isNumericFormatted = continuousMetres != null &&
        continuousMetres.isFinite() &&
        chainageText.contains('+') &&
        chainageText.none { it.isLetter() }

    val chars = remember(chainageText) { chainageText.toCharArray() }
    val digitCount = remember(chars) { chars.count { it.isDigit() } }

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
        var digitOrdinal = 0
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
                val placeIndex = (digitCount - 1) - digitOrdinal
                digitOrdinal++
                val slotModifier = if (exposeMergedText) Modifier.clearAndSetSemantics {} else Modifier
                if (isNumericFormatted && continuousMetresState != null && animationsEnabled && placeIndex in 0..6) {
                    ContinuousDigitDrumSlot(
                        continuousMetresState = continuousMetresState,
                        placeIndex = placeIndex,
                        fallbackDigit = ch,
                        slotWidth = fixedDigitSlotWidth,
                        textColor = mainTextColor,
                        style = tabularStyle,
                        modifier = slotModifier
                    )
                } else {
                    RollingDigitSlot(
                        digit = ch,
                        slotWidth = fixedDigitSlotWidth,
                        textColor = mainTextColor,
                        style = tabularStyle,
                        animationsEnabled = animationsEnabled,
                        modifier = slotModifier
                    )
                }
            }
        }
    }
}

/**
 * True continuous mechanical odometer drum driven by [continuousMetresState] in the GPU draw/layer phase.
 *
 * - Reads [continuousMetresState.value] strictly inside `graphicsLayer` (and minimal integer pair derivation),
 *   so frame-clock ticks never recompose parent Home cards!
 * - Zero overshoot, zero blank frames, smooth km-boundary carry waves (`9 -> 0`).
 */
@Composable
internal fun ContinuousDigitDrumSlot(
    continuousMetresState: State<Double?>,
    placeIndex: Int,
    fallbackDigit: Char,
    slotWidth: Dp,
    textColor: Color,
    style: TextStyle,
    modifier: Modifier = Modifier
) {
    val wheelPosState = remember(continuousMetresState, placeIndex, fallbackDigit) {
        androidx.compose.runtime.derivedStateOf {
            val m = continuousMetresState.value
            if (m != null && m.isFinite()) {
                ContinuousDigitDrumMath.wheelPositionForPlace(m, placeIndex)
            } else {
                (fallbackDigit - '0').coerceIn(0, 9).toDouble()
            }
        }
    }
    val baseDigitState = remember(wheelPosState) {
        androidx.compose.runtime.derivedStateOf {
            val pos = ContinuousDigitDrumMath.normalizeWheel(wheelPosState.value)
            floor(pos).toInt().coerceIn(0, 9)
        }
    }
    val isRollingState = remember(wheelPosState) {
        androidx.compose.runtime.derivedStateOf {
            val pos = ContinuousDigitDrumMath.normalizeWheel(wheelPosState.value)
            val frac = pos - floor(pos)
            frac > 0.002 && frac < 0.998
        }
    }

    val baseDigit = baseDigitState.value
    val nextDigit = (baseDigit + 1) % 10
    val isRolling = isRollingState.value

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(slotWidth)
            .clipToBounds()
    ) {
        Text(
            text = baseDigit.toString(),
            color = textColor,
            style = style,
            softWrap = false,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                val pos = ContinuousDigitDrumMath.normalizeWheel(wheelPosState.value)
                val frac = (pos - floor(pos)).toFloat().coerceIn(0f, 1f)
                translationY = -size.height * 0.92f * frac
                alpha = (1f - frac * 0.30f).coerceIn(0.65f, 1f)
            }
        )

        if (isRolling) {
            Text(
                text = nextDigit.toString(),
                color = textColor,
                style = style,
                softWrap = false,
                maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val pos = ContinuousDigitDrumMath.normalizeWheel(wheelPosState.value)
                    val frac = (pos - floor(pos)).toFloat().coerceIn(0f, 1f)
                    translationY = size.height * 0.92f * (1f - frac)
                    alpha = (0.70f + frac * 0.30f).coerceIn(0.65f, 1f)
                }
            )
        }
    }
}

/**
 * Single fixed-width rolling digit slot driven by a single continuous critically-damped wheel
 * (`0..9` wrap-aware shortest path). Updating [digit] mid-roll smoothly retargets the wheel
 * destination without restarting the animation coroutine, with zero overshoot and zero blank frames.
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
    val targetDigitInt = (digit - '0').coerceIn(0, 9)
    val wheelSpring = remember {
        CriticallyDampedDoubleState(
            initialValue = targetDigitInt.toDouble(),
            omega = 12.5,
            settleEpsilon = 0.004,
            velocityEpsilon = 0.008
        )
    }
    val lastTargetWheel = remember { mutableDoubleStateOf(targetDigitInt.toDouble()) }

    SideEffect {
        val currentTarget = lastTargetWheel.doubleValue
        val currentMod = ((currentTarget % 10.0) + 10.0) % 10.0
        var delta = targetDigitInt.toDouble() - currentMod
        // Shortest circular path around the 0..9 digit drum (9 -> 0 rolls forward +1, 0 -> 9 rolls -1).
        if (delta > 5.0) delta -= 10.0
        if (delta < -5.0) delta += 10.0
        if (abs(delta) > 0.01) {
            val nextWheel = currentTarget + delta
            lastTargetWheel.doubleValue = nextWheel
            wheelSpring.setTarget(nextWheel, snapImmediately = !animationsEnabled)
        } else if (!animationsEnabled) {
            wheelSpring.snapTo(currentTarget)
        }
    }

    RunContinuousFrameClock(
        active = animationsEnabled,
        key = wheelSpring,
        hasWork = { !wheelSpring.isSettled },
        awaitWake = { wheelSpring.awaitWake() }
    ) { dt, _ ->
        wheelSpring.step(dt)
    }

    val baseDigitState = remember(wheelSpring) {
        androidx.compose.runtime.derivedStateOf {
            val pos = ContinuousDigitDrumMath.normalizeWheel(wheelSpring.value)
            floor(pos).toInt().coerceIn(0, 9)
        }
    }
    val isRollingState = remember(wheelSpring) {
        androidx.compose.runtime.derivedStateOf {
            val pos = ContinuousDigitDrumMath.normalizeWheel(wheelSpring.value)
            val frac = pos - floor(pos)
            frac > 0.002 && frac < 0.998
        }
    }

    val baseDigit = baseDigitState.value
    val nextDigit = (baseDigit + 1) % 10
    val isRolling = isRollingState.value

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(slotWidth)
            .clipToBounds()
    ) {
        Text(
            text = baseDigit.toString(),
            color = textColor,
            style = style,
            softWrap = false,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                val pos = ContinuousDigitDrumMath.normalizeWheel(wheelSpring.value)
                val frac = (pos - floor(pos)).toFloat().coerceIn(0f, 1f)
                translationY = -size.height * 0.88f * frac
                alpha = (1f - frac * 0.30f).coerceIn(0.68f, 1f)
            }
        )

        if (isRolling) {
            Text(
                text = nextDigit.toString(),
                color = textColor,
                style = style,
                softWrap = false,
                maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val pos = ContinuousDigitDrumMath.normalizeWheel(wheelSpring.value)
                    val frac = (pos - floor(pos)).toFloat().coerceIn(0f, 1f)
                    translationY = size.height * 0.88f * (1f - frac)
                    alpha = (0.70f + frac * 0.30f).coerceIn(0.68f, 1f)
                }
            )
        }
    }
}

/**
 * Stable fixed-width live speed numeral driven by [rememberContinuousSpeedState].
 * Single frame-clock loop retargets smoothly without restarting, with tabular numerals.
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
    val smoothedSpeed by rememberContinuousSpeedState(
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
 * Fluid critically-damped numeric distance readout for the Next KM pill.
 * Counts down smoothly in sync with the bottom GPU progress bar without resetting animations.
 */
@Composable
fun SmoothDistanceReadout(
    distanceMetres: Long?,
    fallbackLabel: String,
    isReliable: Boolean,
    textColor: Color,
    fontSize: TextUnit = 11.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    minWidth: Dp = 38.dp,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val shouldSmoothMetres = isReliable && distanceMetres != null && distanceMetres in 0L..1000L
    val targetMetres = distanceMetres?.toFloat()?.coerceIn(0f, 1000f) ?: 0f
    val spring = remember {
        CriticallyDampedFloatState(
            initialValue = targetMetres,
            omega = 7.8,
            settleEpsilon = 0.25,
            velocityEpsilon = 0.25
        )
    }
    SideEffect {
        if (shouldSmoothMetres) {
            spring.setTarget(targetMetres, snapImmediately = !animationsEnabled)
        }
    }
    RunContinuousFrameClock(
        active = animationsEnabled && shouldSmoothMetres,
        key = spring,
        hasWork = { !spring.isSettled },
        awaitWake = { spring.awaitWake() }
    ) { dt, _ ->
        spring.step(dt)
    }
    val displayText = if (shouldSmoothMetres) {
        "${spring.value.roundToInt().coerceAtLeast(0)} m"
    } else {
        fallbackLabel
    }
    Text(
        text = displayText,
        color = textColor,
        fontSize = fontSize,
        fontWeight = fontWeight,
        textAlign = TextAlign.Center,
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
