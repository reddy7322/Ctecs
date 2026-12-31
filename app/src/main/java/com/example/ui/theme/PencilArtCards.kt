package com.example.ui.theme

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Hand-drafted civil engineering cards & panels for Pencil Art mode.
 * Features double-stroke graphite borders, corner registration ticks,
 * subtle 45° drafting hatch shading, and tactile pressure feedback.
 */

@Composable
fun PencilEngineeringCard(
    modifier: Modifier = Modifier,
    containerColor: Color = CtecsTheme.colors.surface,
    outlineColor: Color = CtecsTheme.colors.outline,
    cornerRadius: Dp = 6.dp,
    doubleStroke: Boolean = false,
    showCornerTicks: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = CtecsSpacing.CardPaddingHorizontal, vertical = CtecsSpacing.CardPaddingVertical),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (showCornerTicks) {
                    Modifier.pencilCornerTicks(color = outlineColor.copy(alpha = 0.55f), tickLength = 4.5.dp)
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(containerColor.copy(alpha = (containerColor.alpha * 0.92f).coerceIn(0f, 1f)))
            .pencilScaleBorder(
                enabled = true,
                style = if (doubleStroke) PencilStrokeStyle.DOUBLE_PENCIL_STROKE else PencilStrokeStyle.MEDIUM_GRAPHITE,
                cornerRadius = cornerRadius,
                topTicks = showCornerTicks,
                bottomTicks = false,
                startTicks = false,
                endTicks = false,
                showCornerMarks = showCornerTicks,
                tickStep = 18.dp
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun PencilSectionPanel(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = CtecsTheme.colors
    PencilEngineeringCard(
        modifier = modifier,
        doubleStroke = true,
        showCornerTicks = true
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .pencilGuideLines(enabled = true, lineSpacing = 14.dp, showBaselineAccent = false, seed = title.hashCode())
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.secondarySurface.copy(alpha = 0.8f))
                        .pencilHatchShading(c.outline.copy(alpha = 0.14f), spacing = 5.dp, cornerOnly = true)
                        .pencilOutline(c.accent.copy(alpha = 0.8f), strokeWidth = 1.15.dp, cornerRadius = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = pencilIconForMaterial(icon),
                        contentDescription = null,
                        tint = c.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = c.textPrimary,
                    fontFamily = PencilHeadingFontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = c.textSecondary,
                        fontFamily = PencilHandFontFamily,
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(CtecsSpacing.SM))
        PencilDivider(color = c.subtleSeparator)
        Spacer(modifier = Modifier.height(CtecsSpacing.SM))
        content()
    }
}

/**
 * Hand-drawn Quick Access engineering tile card (used on Tools page for KMZ, Survey, Notes,
 * Calculator, Scientific Calculator, Compass, Camera Tools, Chainage Alarm).
 */
@Composable
fun PencilQuickToolCard(
    title: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shift by animateDpAsState(if (pressed) 1.5.dp else 0.dp, tween(90), label = "pq_shift")
    val shape = RoundedCornerShape(7.dp)

    Box(
        modifier = modifier
            .heightIn(min = 94.dp)
            .drawBehind {
                val off = (1.8.dp - shift).toPx().coerceAtLeast(0.3f)
                drawLine(c.outline.copy(alpha = 0.25f), Offset(off + 4f, size.height + off), Offset(size.width + off, size.height + off), 1.3.dp.toPx(), StrokeCap.Round)
            }
            .offset(x = shift, y = shift)
            .clip(shape)
            .background(if (pressed) c.secondarySurface else c.surface)
            .pencilHatchShading(accentColor.copy(alpha = if (c.isDark) 0.14f else 0.10f), spacing = 5.5.dp, cornerOnly = true)
            .pencilScaleBorder(
                enabled = true,
                style = if (pressed) PencilStrokeStyle.HEAVY_GRAPHITE else PencilStrokeStyle.DOUBLE_PENCIL_STROKE,
                cornerRadius = 7.dp,
                topTicks = true,
                bottomTicks = false,
                startTicks = true,
                endTicks = false,
                showCornerMarks = true,
                tickStep = 16.dp,
                seed = title.hashCode()
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = accentColor),
                onClick = onClick
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(accentColor.copy(alpha = if (c.isDark) 0.16f else 0.11f))
                    .pencilOutline(
                        color = accentColor.copy(alpha = 0.85f),
                        strokeWidth = 1.25.dp,
                        cornerRadius = 7.dp,
                        doubleStroke = true
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = c.textPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = title,
                color = c.textPrimary,
                fontFamily = PencilHandFontFamily,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Hand-drawn Highway Engineering Tool card for the main Tools grid.
 */
@Composable
fun PencilToolCard(
    title: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shift by animateDpAsState(if (pressed) 1.5.dp else 0.dp, tween(90), label = "pt_shift")
    val shape = RoundedCornerShape(6.dp)

    Box(
        modifier = modifier
            .heightIn(min = 94.dp)
            .pencilCornerTicks(color = c.outline.copy(alpha = 0.45f), tickLength = 4.dp)
            .offset(x = shift, y = shift)
            .clip(shape)
            .background(if (pressed) c.secondarySurface else c.surface)
            .pencilHatchShading(c.outline.copy(alpha = if (c.isDark) 0.10f else 0.08f), spacing = 6.dp, cornerOnly = true)
            .pencilScaleBorder(
                enabled = true,
                style = if (pressed) PencilStrokeStyle.HEAVY_GRAPHITE else PencilStrokeStyle.DOUBLE_PENCIL_STROKE,
                cornerRadius = 6.dp,
                topTicks = true,
                bottomTicks = false,
                startTicks = false,
                endTicks = true,
                showCornerMarks = true,
                tickStep = 16.dp,
                seed = title.hashCode() + 11
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = accentColor),
                onClick = onClick
            )
            .padding(10.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(accentColor.copy(alpha = if (c.isDark) 0.15f else 0.10f))
                        .pencilOutline(
                            color = accentColor.copy(alpha = 0.82f),
                            strokeWidth = 1.2.dp,
                            cornerRadius = 6.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = c.textPrimary,
                        modifier = Modifier.size(23.dp)
                    )
                }

                Icon(
                    imageVector = PencilArtActionIcons.ChevronRight,
                    contentDescription = null,
                    tint = c.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            PencilScaleDivider(
                style = PencilStrokeStyle.LIGHT_SKETCH,
                showTicks = true,
                showEndArrows = false,
                seed = title.hashCode() + 3,
                modifier = Modifier.height(6.dp)
            )
            Spacer(modifier = Modifier.height(3.dp))

            Text(
                text = title,
                color = c.textPrimary,
                fontFamily = PencilHandFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PencilResultCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val c = CtecsTheme.colors
    PencilEngineeringCard(
        modifier = modifier.pencilHatchShading(c.accent.copy(alpha = 0.06f), spacing = 7.dp, cornerOnly = true),
        containerColor = c.secondarySurface,
        outlineColor = c.accent.copy(alpha = 0.65f),
        cornerRadius = 5.dp,
        doubleStroke = true,
        showCornerTicks = true,
        contentPadding = contentPadding,
        content = content
    )
}

@Composable
fun PencilInformationCard(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null
) = PencilStatusCard(title, text, PencilArtActionIcons.InfoCircle, CtecsTheme.colors.accentSecondary, modifier)

@Composable
fun PencilWarningCard(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null
) = PencilStatusCard(title, text, PencilArtActionIcons.WarningTriangle, CtecsTheme.colors.warning, modifier)

@Composable
fun PencilSuccessCard(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null
) = PencilStatusCard(title, text, PencilArtActionIcons.SuccessCircle, CtecsTheme.colors.success, modifier)

@Composable
private fun PencilStatusCard(
    title: String?,
    text: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    PencilEngineeringCard(
        modifier = modifier,
        containerColor = accent.copy(alpha = if (c.isDark) 0.14f else 0.09f),
        outlineColor = accent.copy(alpha = 0.65f),
        cornerRadius = 5.dp,
        doubleStroke = false,
        showCornerTicks = false,
        contentPadding = PaddingValues(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!title.isNullOrBlank()) {
                    Text(
                        text = title,
                        color = c.textPrimary,
                        fontFamily = PencilHeadingFontFamily,
                        fontSize = 13.5.sp
                    )
                }
                Text(
                    text = text,
                    color = c.textPrimary,
                    fontFamily = PencilHandFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
fun PencilMeasurementCard(
    label: String,
    value: String,
    unit: String = "",
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    PencilEngineeringCard(
        modifier = modifier.pencilScaleBorder(
            enabled = true,
            style = PencilStrokeStyle.FINE_GRAPHITE,
            cornerRadius = 5.dp,
            topTicks = true,
            bottomTicks = true,
            showCornerMarks = true,
            tickStep = 12.dp,
            seed = label.hashCode()
        ),
        containerColor = c.surface,
        outlineColor = c.outline,
        cornerRadius = 5.dp,
        showCornerTicks = false,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            label,
            color = c.textSecondary,
            fontFamily = PencilHandFontFamily,
            fontSize = 11.sp,
            modifier = Modifier.pencilGuideLines(enabled = true, lineSpacing = 12.dp, showBaselineAccent = false)
        )
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, color = c.textPrimary, fontFamily = PencilNumeralFontFamily, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            if (unit.isNotBlank()) {
                Text(unit, color = c.accent, fontFamily = PencilHandFontFamily, fontSize = 11.5.sp)
            }
        }
    }
}

@Composable
fun PencilCalculationCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) = PencilEngineeringCard(
    modifier = modifier,
    doubleStroke = true,
    showCornerTicks = true,
    content = content
)

@Composable
fun PencilNavigationCard(
    title: String,
    subtitle: String? = null,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(c.surface)
            .pencilOutline(c.outline, strokeWidth = 1.dp, cornerRadius = 6.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(pencilIconForMaterial(icon), contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = c.textPrimary, fontFamily = PencilHandFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, color = c.textSecondary, fontFamily = PencilHandFontFamily, fontSize = 11.5.sp)
                }
            }
            Icon(PencilArtActionIcons.ChevronRight, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
        }
    }
}
