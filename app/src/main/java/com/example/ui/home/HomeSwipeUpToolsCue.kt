package com.example.ui.home

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.CtecsTheme

/**
 * Ultra-minimal animated upward gesture indicator centered above bottom navigation.
 * Shows only a tiny double-chevron-up icon with a gentle ~3.5 dp float and soft fade
 * across all five themes (System, Light, Dark, Pencil Art Light, Pencil Art Dark).
 *
 * No instructional text, no pill container, no border, and no background.
 * Preserves swipe-up gesture detection and tap-to-open fallback.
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
    commitThreshold: Float = 0.18f,
    isToolsExpanded: Boolean = false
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
    val clampedProgress = swipeProgress.coerceIn(0f, 1f)
    val shouldShow = !isToolsExpanded && clampedProgress < 0.88f
    val isDragging = clampedProgress > 0.005f
    val isCommitReady = clampedProgress >= commitThreshold
    val shouldAnimate = animationsEnabled && systemAnimEnabled && shouldShow && !isDragging

    val floatPhase = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "home_swipe_chevron_float")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "home_swipe_chevron_phase"
        )
        value
    } else {
        0.5f
    }

    val accentTint = when {
        isCommitReady -> c.accent
        c.isPencilArt -> c.accent
        isDark -> Color(0xFF7CB4FF)
        else -> c.accent
    }

    val baseAlpha = when {
        isCommitReady -> 0.96f
        isDragging -> 0.82f
        shouldAnimate -> 0.42f + floatPhase * 0.40f
        else -> 0.65f
    }
    val floatOffsetDp = when {
        isDragging -> (clampedProgress * 6f).coerceAtMost(6f)
        shouldAnimate -> floatPhase * 3.5f
        else -> 0f
    }
    val fadeOutFactor = (1f - ((clampedProgress - 0.4f) / 0.48f).coerceIn(0f, 1f))
    val actionCd = stringResource(R.string.home_swipe_up_tools_cd)
    val interactionSource = remember { MutableInteractionSource() }

    AnimatedVisibility(
        visible = shouldShow,
        enter = fadeIn(animationSpec = tween(durationMillis = 180)),
        exit = fadeOut(animationSpec = tween(durationMillis = 140)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isCompact) 22.dp else 24.dp)
                .padding(bottom = 1.dp)
                .testTag("home_bottom_swipe_zone"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .testTag("home_tools_swipe_handle"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .width(48.dp)
                        .height(22.dp)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onOpenTools
                        )
                        .semantics { contentDescription = actionCd }
                        .testTag("home_swipe_up_tools_pill"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 18.dp, height = 16.dp)
                            .graphicsLayer {
                                translationY = -floatOffsetDp.dp.toPx()
                                alpha = (baseAlpha * fadeOutFactor).coerceIn(0f, 1f)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        TinyDoubleChevronUpIcon(
                            tint = accentTint,
                            strokeDp = if (c.isPencilArt) 1.5f else 1.7f,
                            modifier = Modifier
                                .size(width = 16.dp, height = 14.dp)
                                .testTag("home_swipe_up_chevrons")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TinyDoubleChevronUpIcon(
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
        val chevronH = h * 0.28f

        fun drawChevron(centerY: Float, alpha: Float) {
            val path = Path().apply {
                moveTo(cx - halfSpan, centerY + chevronH * 0.5f)
                lineTo(cx, centerY - chevronH * 0.5f)
                lineTo(cx + halfSpan, centerY + chevronH * 0.5f)
            }
            drawPath(
                path = path,
                color = tint.copy(alpha = alpha),
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        // Upper softer chevron + lower sharper chevron
        drawChevron(centerY = h * 0.30f, alpha = 0.62f)
        drawChevron(centerY = h * 0.70f, alpha = 1.0f)
    }
}
