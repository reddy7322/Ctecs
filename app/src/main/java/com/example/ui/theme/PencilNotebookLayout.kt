package com.example.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Dedicated compact spacing tokens for Pencil Art Light and Pencil Art Dark themes only.
 * Never alters normal System, Light, or Dark theme geometry.
 */
@Immutable
object PencilArtSpacing {
    val ToolbarHeight: Dp = 46.dp
    val ToolbarHorizontalPadding: Dp = 4.dp
    val ContentHorizontalPadding: Dp = 12.dp
    val HeaderToContentGap: Dp = 6.dp
    val SectionGap: Dp = 8.dp
    val CardGap: Dp = 6.dp
    val CardPaddingHorizontal: Dp = 11.dp
    val CardPaddingVertical: Dp = 9.dp
    val CardCornerRadius: Dp = 8.dp
    val RulerFooterHeight: Dp = 10.dp
    val FooterTopGap: Dp = 6.dp
    val FooterBottomGap: Dp = 8.dp
    val ChipSpacing: Dp = 6.dp
    val ControlRowMinHeight: Dp = 44.dp
}

/**
 * Thin hand-drawn graphite section divider used consistently across Pencil Art screens.
 */
@Composable
fun PencilArtSectionDivider(
    modifier: Modifier = Modifier,
    showTicks: Boolean = false,
    seed: Int = 29
) {
    PencilScaleDivider(
        modifier = modifier,
        style = PencilStrokeStyle.FINE_GRAPHITE,
        showTicks = showTicks,
        showEndArrows = false,
        showCenterMark = false,
        seed = seed
    )
}

/**
 * Compact engineering notebook toolbar strictly for Pencil Art Light & Dark.
 * Features a single 46.dp row, optional single status-bar inset owner, hand-drawn
 * back arrow, handwritten title/subtitle with clean baseline alignment, right-aligned
 * actions, and a subtle horizontal ruled line underneath.
 *
 * Background is intentionally transparent so the parent screen's continuous
 * PencilNotebookBackground/pencilDraftingSheetBackground flows seamlessly beneath it
 * without creating duplicate paper bands or pushing content downward.
 */
@Composable
fun PencilArtToolbar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onNavigateBack: (() -> Unit)? = null,
    backTestTag: String? = null,
    titleTestTag: String? = null,
    subtitleTestTag: String? = null,
    applyStatusBarsPadding: Boolean = true,
    showBottomRule: Boolean = true,
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val c = CtecsTheme.colors
    val palette = rememberPencilNotebookPalette(isDark = c.isDark)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(PencilArtSpacing.ToolbarHeight)
                .padding(horizontal = PencilArtSpacing.ToolbarHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onNavigateBack != null) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .size(44.dp)
                        .then(if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier)
                ) {
                    Icon(
                        imageVector = PencilArtActionIcons.ArrowBack,
                        contentDescription = "Back",
                        tint = c.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(8.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (titleContent != null) {
                    titleContent()
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        Text(
                            text = title,
                            fontFamily = PencilHeadingFontFamily,
                            fontSize = if (subtitle.isNullOrBlank()) 16.5.sp else 15.5.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Normal,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (titleTestTag != null) Modifier.testTag(titleTestTag) else Modifier)
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                fontFamily = PencilHandFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                color = c.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                content = actions
            )
        }

        if (showBottomRule) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
            ) {
                drawLine(
                    color = palette.ruledLineBlueGrey.copy(
                        alpha = (palette.ruledLineBlueGrey.alpha * 2.2f).coerceAtMost(0.45f)
                    ),
                    start = Offset(0f, size.height * 0.5f),
                    end = Offset(size.width, size.height * 0.5f),
                    strokeWidth = 0.85.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * Dedicated fixed engineering ruler footer strip displayed directly above bottom navigation
 * in Pencil Art Light & Dark. Renders cleanly in its own layout slot so scrolling page content
 * never collides with or hides behind the ruler ticks.
 */
@Composable
fun PencilRulerFooter(
    modifier: Modifier = Modifier,
    tickStep: Dp = 12.dp,
    seed: Int = 73
) {
    val c = CtecsTheme.colors
    val palette = rememberPencilNotebookPalette(isDark = c.isDark)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(PencilArtSpacing.RulerFooterHeight)
            .background(c.surface.copy(alpha = 0.96f))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(PencilArtSpacing.RulerFooterHeight)
                .padding(horizontal = 4.dp)
        ) {
            val topY = 1.dp.toPx()
            val stepPx = tickStep.toPx().coerceAtLeast(8f)
            val swFine = 0.65.dp.toPx()
            val swMajor = 1.0.dp.toPx()

            // Crisp top horizontal ruler edge separating scrolling content from footer nav
            drawLine(
                color = palette.rulerMajorInk.copy(alpha = 0.55f),
                start = Offset(0f, topY),
                end = Offset(size.width, topY),
                strokeWidth = 0.8.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Balanced short/medium/major ticks hanging downward onto the bottom bar surface
            val count = ((size.width - 4f) / stepPx).toInt().coerceAtLeast(0)
            for (i in 0..count) {
                val wobble = pencilNoise(i, seed) * 0.6f
                val x = (2f + i * stepPx + wobble).coerceIn(1f, size.width - 1f)
                val isMajor = i % 8 == 0
                val isMedium = !isMajor && i % 4 == 0
                val len = when {
                    isMajor -> 7.2.dp.toPx()
                    isMedium -> 4.6.dp.toPx()
                    else -> 2.6.dp.toPx()
                }
                val color = if (isMajor && i > 0) c.accent.copy(alpha = 0.72f) else palette.rulerInk.copy(alpha = 0.68f)
                drawLine(
                    color = color,
                    start = Offset(x, topY),
                    end = Offset(x, (topY + len).coerceAtMost(size.height - 0.5f)),
                    strokeWidth = if (isMajor) swMajor else swFine,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * Compact hand-drawn civil engineering drafting slider strictly for Pencil Art Light & Dark.
 * Replaces bulky Material 3 16.dp pill tracks and vertical bar thumbs with a crisp ruler line,
 * optional integer graduation ticks, accent progress fill, and a circular drafting knob thumb.
 */
@Composable
fun PencilDraftingSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    accentColor: Color = CtecsTheme.colors.accent,
    discreteTicks: Int = 0
) {
    val c = CtecsTheme.colors
    val palette = rememberPencilNotebookPalette(isDark = c.isDark)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    fun mapOffsetToValue(x: Float, width: Float): Float {
        val pad = 10f
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        val f = ((x - pad) / usable).coerceIn(0f, 1f)
        return valueRange.start + f * span
    }

    val inferredSteps = if (discreteTicks >= 2) discreteTicks - 2 else 0
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    range = valueRange,
                    steps = inferredSteps.coerceAtLeast(0)
                )
                setProgress { target ->
                    val clamped = target.coerceIn(valueRange.start, valueRange.endInclusive)
                    currentOnValueChange(clamped)
                    true
                }
            }
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    currentOnValueChange(mapOffsetToValue(offset.x, size.width.toFloat()))
                }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    currentOnValueChange(mapOffsetToValue(change.position.x, size.width.toFloat()))
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            val pad = 10.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height * 0.5f
            val thumbX = pad + usable * fraction
            val trackStroke = 2.0.dp.toPx()
            val activeStroke = 2.8.dp.toPx()

            // Base ruler track line
            drawLine(
                color = c.outline.copy(alpha = 0.52f),
                start = Offset(pad, cy),
                end = Offset(size.width - pad, cy),
                strokeWidth = trackStroke,
                cap = StrokeCap.Round
            )

            // Graduation tick marks along the track
            val tickCount = if (discreteTicks >= 2) discreteTicks - 1 else 6
            for (i in 0..tickCount) {
                val tx = pad + usable * (i.toFloat() / tickCount.toFloat())
                val isEndpoint = i == 0 || i == tickCount
                val th = if (isEndpoint) 6.dp.toPx() else 4.dp.toPx()
                drawLine(
                    color = if (tx <= thumbX + 1f) accentColor.copy(alpha = 0.72f) else palette.rulerInk.copy(alpha = 0.75f),
                    start = Offset(tx, cy - th),
                    end = Offset(tx, cy + th),
                    strokeWidth = if (isEndpoint) 1.2.dp.toPx() else 0.9.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Filled graphite/accent active track segment
            if (thumbX > pad) {
                drawLine(
                    color = accentColor,
                    start = Offset(pad, cy),
                    end = Offset(thumbX, cy),
                    strokeWidth = activeStroke,
                    cap = StrokeCap.Round
                )
            }

            // Soft hand-drawn knob thumb with crisp outline ring
            val outerR = 8.5.dp.toPx()
            val innerR = 3.5.dp.toPx()
            drawCircle(
                color = c.surface,
                radius = outerR,
                center = Offset(thumbX, cy)
            )
            drawCircle(
                color = accentColor,
                radius = outerR,
                center = Offset(thumbX, cy),
                style = Stroke(width = 2.0.dp.toPx())
            )
            drawCircle(
                color = accentColor,
                radius = innerR,
                center = Offset(thumbX, cy)
            )
        }
    }
}

/**
 * Convenience helper for computing integer tick count when slider represents whole numbers.
 */
fun computeIntegerSliderTicks(valueRange: ClosedFloatingPointRange<Float>): Int {
    val span = valueRange.endInclusive - valueRange.start
    return if (span in 1f..10f && span == span.roundToInt().toFloat()) {
        span.roundToInt() + 1
    } else {
        0
    }
}
