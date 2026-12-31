package com.example.ui.home

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilHandFontFamily
import kotlin.math.PI
import kotlin.math.sin

private val SwipeCueWaveEasing = CubicBezierEasing(0.35f, 0.0f, 0.2f, 1.0f)

/**
 * Discoverable, compact animated bottom swipe-up cue for opening the Tools drawer from Home.
 *
 * - Idle: gently rising staggered double chevrons, breathing drag pill handle, and crisp
 *   "Swipe up for Tools" label inside a subtle theme-matched pill.
 * - Dragging: reacts immediately to [swipeProgress], widens & brightens the handle, lifts
 *   the chevrons, and swaps the label to "Release for Tools" past [commitThreshold].
 * - Accessibility & fallback: supports tapping to open Tools directly and respects both
 *   in-app [animationsEnabled] and Android's global animator duration scale.
 */
@Composable
fun HomeSwipeUpToolsCue(
    swipeProgress: Float,
    animationsEnabled: Boolean,
    isDark: Boolean,
    isCompact: Boolean,
    subTextColor: Color,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier,
    commitThreshold: Float = 0.18f
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val systemAnimEnabled = remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Throwable) {
            true
        }
    }
    val shouldAnimate = animationsEnabled && systemAnimEnabled
    val clampedProgress = swipeProgress.coerceIn(0f, 1f)
    val isDragging = clampedProgress > 0.005f
    val isCommitReady = clampedProgress >= commitThreshold

    // Ambient idle cycle (0f -> 1f looping smoothly every 2.1s)
    val cycle = if (shouldAnimate && !isDragging) {
        val transition = rememberInfiniteTransition(label = "home_swipe_tools_cue")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "home_swipe_tools_cycle"
        )
        value
    } else {
        0.35f
    }

    // Gentle upward float & staggered alpha wave for the two chevrons
    val waveSine = if (shouldAnimate && !isDragging) {
        ((sin(cycle * 2.0 * PI) + 1.0) * 0.5).toFloat()
    } else {
        0.65f
    }

    val accentColor = when {
        c.isPencilArt -> c.accent // Sketch Orange
        isDark -> Color(0xFF60A5FA)
        else -> c.accent
    }

    val activeTint by animateColorAsState(
        targetValue = when {
            isCommitReady -> accentColor
            isDragging -> accentColor.copy(alpha = 0.92f)
            c.isPencilArt -> c.accent.copy(alpha = 0.88f)
            isDark -> Color(0xFF93C5FD).copy(alpha = 0.88f)
            else -> c.accent.copy(alpha = 0.90f)
        },
        animationSpec = tween(durationMillis = 180),
        label = "home_swipe_cue_tint"
    )

    val labelColor by animateColorAsState(
        targetValue = when {
            isCommitReady -> accentColor
            isDragging -> c.textPrimary
            else -> subTextColor.copy(alpha = if (isDark) 0.90f else 0.88f)
        },
        animationSpec = tween(durationMillis = 180),
        label = "home_swipe_cue_label_color"
    )

    val pillShape = if (c.isPencilArt) RoundedCornerShape(10.dp) else CircleShape
    val pillBgColor = when {
        isCommitReady -> accentColor.copy(alpha = if (isDark) 0.20f else 0.14f)
        isDragging -> accentColor.copy(alpha = if (isDark) 0.13f else 0.09f)
        c.isPencilArt -> c.surface.copy(alpha = if (isDark) 0.80f else 0.88f)
        isDark -> Color(0xFF1E293B).copy(alpha = 0.55f)
        else -> c.surface.copy(alpha = 0.85f)
    }
    val pillBorderColor = when {
        isCommitReady -> accentColor.copy(alpha = 0.65f)
        c.isPencilArt -> c.outline.copy(alpha = 0.65f)
        isDark -> accentColor.copy(alpha = 0.24f + waveSine * 0.18f)
        else -> accentColor.copy(alpha = 0.20f + waveSine * 0.18f)
    }

    val dragLiftPx = clampedProgress * 18f
    val cueAlpha = (1f - ((clampedProgress - 0.55f) / 0.45f).coerceIn(0f, 1f))
    val handleWidthDp = when {
        isCommitReady -> 54.dp
        isDragging -> (38f + clampedProgress * 40f).coerceAtMost(54f).dp
        shouldAnimate -> (34f + waveSine * 6f).dp
        else -> 38.dp
    }
    val handleColor = when {
        isCommitReady -> accentColor
        isDragging -> accentColor.copy(alpha = 0.85f)
        else -> activeTint.copy(alpha = 0.48f + waveSine * 0.34f)
    }

    val actionCd = stringResource(R.string.home_swipe_up_tools_cd)
    val cueLabel = if (isCommitReady) {
        stringResource(R.string.home_release_for_tools)
    } else {
        stringResource(R.string.home_swipe_up_for_tools)
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (isCompact) 3.dp else 4.dp, bottom = if (isCompact) 4.dp else 6.dp)
            .graphicsLayer {
                translationY = -dragLiftPx
                alpha = cueAlpha
            }
            .testTag("home_bottom_swipe_zone"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(pillShape)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            pillBgColor.copy(alpha = (pillBgColor.alpha * 1.05f).coerceAtMost(1f)),
                            pillBgColor
                        )
                    )
                )
                .border(
                    width = if (isCommitReady) 1.2.dp else 0.9.dp,
                    color = pillBorderColor,
                    shape = pillShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = if (isCompact) 14.dp else 18.dp,
                    vertical = if (isCompact) 5.dp else 6.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // Breathing drag handle pill (preserves existing test tag)
                Box(
                    modifier = Modifier
                        .width(handleWidthDp)
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(handleColor)
                        .testTag("home_tools_swipe_handle")
                )

                Spacer(modifier = Modifier.height(if (isCompact) 3.dp else 3.5.dp))

                // Compact rising double-chevron wave + crisp label
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    RisingDoubleChevronIcon(
                        cycle = cycle,
                        dragProgress = clampedProgress,
                        isAnimating = shouldAnimate && !isDragging,
                        tint = activeTint,
                        strokeDp = if (c.isPencilArt) 1.7f else 1.9f,
                        modifier = Modifier
                            .size(if (isCompact) 13.dp else 14.dp)
                            .testTag("home_swipe_up_chevrons")
                    )

                    Spacer(modifier = Modifier.width(5.dp))

                    Text(
                        text = cueLabel,
                        color = labelColor,
                        style = TextStyle(
                            fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                            fontSize = if (isCompact) 10.5.sp else 11.sp,
                            fontWeight = if (isCommitReady) FontWeight.Bold else FontWeight.SemiBold,
                            letterSpacing = if (c.isPencilArt) 0.2.sp else 0.4.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("home_swipe_up_tools_label")
                    )
                }
            }

            // Full-pill clickable touch surface kept separate so child semantics tags remain unmerged
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = true, color = accentColor),
                        role = Role.Button,
                        onClick = onOpenTools
                    )
                    .semantics {
                        contentDescription = actionCd
                    }
                    .testTag("home_swipe_up_tools_pill")
            )
        }
    }
}

@Composable
private fun RisingDoubleChevronIcon(
    cycle: Float,
    dragProgress: Float,
    isAnimating: Boolean,
    tint: Color,
    strokeDp: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokePx = strokeDp.dp.toPx()
        val halfSpan = w * 0.34f
        val cx = w * 0.5f
        val chevronHeight = h * 0.26f

        fun drawChevron(centerY: Float, alpha: Float) {
            if (alpha <= 0.02f) return
            val path = Path().apply {
                moveTo(cx - halfSpan, centerY + chevronHeight * 0.5f)
                lineTo(cx, centerY - chevronHeight * 0.5f)
                lineTo(cx + halfSpan, centerY + chevronHeight * 0.5f)
            }
            drawPath(
                path = path,
                color = tint.copy(alpha = alpha.coerceIn(0f, 1f)),
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        if (isAnimating) {
            // Smooth staggered upward flow: bottom chevron leads into top chevron
            val p1 = SwipeCueWaveEasing.transform(cycle)
            val p2 = SwipeCueWaveEasing.transform((cycle + 0.38f) % 1f)

            val y1 = h * (0.82f - p1 * 0.62f)
            val a1 = sin(p1 * PI).toFloat().coerceIn(0f, 1f)

            val y2 = h * (0.82f - p2 * 0.62f)
            val a2 = sin(p2 * PI).toFloat().coerceIn(0f, 1f) * 0.92f

            drawChevron(y1, a1)
            drawChevron(y2, a2)
        } else {
            // Crisp static / drag-reactive double chevron
            val lift = (dragProgress * h * 0.14f)
            drawChevron(centerY = h * 0.34f - lift, alpha = 0.60f + dragProgress * 0.40f)
            drawChevron(centerY = h * 0.68f - lift, alpha = 0.95f)
        }
    }
}
