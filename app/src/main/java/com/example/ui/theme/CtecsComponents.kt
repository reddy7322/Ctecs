package com.example.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Smart Fade Margin modifier: renders a completely borderless tonal wash that blends
 * softly at horizontal/vertical margins into the parent background without hard edges.
 */
fun Modifier.smartFadeSurface(
    surfaceColor: Color,
    accentGlowColor: Color = Color.Transparent,
    cornerRadius: Dp = 18.dp,
    edgeAlpha: Float = 0.28f,
    centerAlpha: Float = 0.96f
): Modifier = this
    .clip(RoundedCornerShape(cornerRadius))
    .drawBehind {
        drawRect(
            brush = Brush.horizontalGradient(
                0.0f to surfaceColor.copy(alpha = edgeAlpha),
                0.12f to surfaceColor.copy(alpha = centerAlpha),
                0.88f to surfaceColor.copy(alpha = centerAlpha),
                1.0f to surfaceColor.copy(alpha = edgeAlpha)
            )
        )
        // Soft vertical margin feathering so top and bottom edges blend seamlessly
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color.Transparent,
                0.14f to surfaceColor.copy(alpha = centerAlpha * 0.22f),
                0.86f to surfaceColor.copy(alpha = centerAlpha * 0.22f),
                1.0f to Color.Transparent
            )
        )
        if (accentGlowColor != Color.Transparent) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentGlowColor.copy(alpha = 0.14f),
                        accentGlowColor.copy(alpha = 0.03f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.35f),
                    radius = size.maxDimension * 0.72f
                )
            )
        }
    }

/**
 * Smart Faded Outline Border modifier for Mini Maps and visual panels:
 * - Softly feathers the perimeter edges into [fadeToColor] (pure dark / crisp light surface)
 *   without darkening/clipping inner map content or causing muddy corners.
 * - Adds a subtle, minimalist translucent outline around the rounded container bounds so the
 *   Mini Map blends harmoniously into Light, Dark, and Screensaver themes.
 */
fun Modifier.smartMapEdgeFade(
    fadeToColor: Color,
    edgeSize: Dp = 12.dp,
    cornerRadius: Dp = 16.dp,
    outlineColor: Color? = null,
    showSubtleOutline: Boolean = true
): Modifier = this.drawWithContent {
    drawContent()
    val px = edgeSize.toPx().coerceAtMost(size.minDimension * 0.14f)
    if (px > 0.5f) {
        val peakAlpha = 0.54f
        val midAlpha = 0.16f

        // Top & Bottom vertical peripheral fade
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to fadeToColor.copy(alpha = peakAlpha),
                0.42f to fadeToColor.copy(alpha = midAlpha),
                1.0f to Color.Transparent,
                startY = 0f,
                endY = px
            ),
            topLeft = Offset.Zero,
            size = Size(size.width, px)
        )
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color.Transparent,
                0.58f to fadeToColor.copy(alpha = midAlpha),
                1.0f to fadeToColor.copy(alpha = peakAlpha + 0.04f),
                startY = size.height - px,
                endY = size.height
            ),
            topLeft = Offset(0f, size.height - px),
            size = Size(size.width, px)
        )

        // Left & Right horizontal peripheral fade (inset between top/bottom fades? No, soft low-alpha overlap keeps corners natural)
        val sideW = px * 0.78f
        val sideAlpha = 0.40f
        drawRect(
            brush = Brush.horizontalGradient(
                0.0f to fadeToColor.copy(alpha = sideAlpha),
                0.45f to fadeToColor.copy(alpha = sideAlpha * 0.28f),
                1.0f to Color.Transparent,
                startX = 0f,
                endX = sideW
            ),
            topLeft = Offset.Zero,
            size = Size(sideW, size.height)
        )
        drawRect(
            brush = Brush.horizontalGradient(
                0.0f to Color.Transparent,
                0.55f to fadeToColor.copy(alpha = sideAlpha * 0.28f),
                1.0f to fadeToColor.copy(alpha = sideAlpha),
                startX = size.width - sideW,
                endX = size.width
            ),
            topLeft = Offset(size.width - sideW, 0f),
            size = Size(sideW, size.height)
        )
    }

    if (showSubtleOutline) {
        val isDarkBg = (fadeToColor.red * 0.299f + fadeToColor.green * 0.587f + fadeToColor.blue * 0.114f) < 0.5f
        val resolvedOutline = outlineColor ?: if (isDarkBg) {
            Color(0xFF94A3B8).copy(alpha = 0.26f)
        } else {
            Color(0xFF0F172A).copy(alpha = 0.14f)
        }
        val strokePx = 1.dp.toPx()
        val halfStroke = strokePx * 0.5f
        val radPx = cornerRadius.toPx().coerceAtLeast(0f)
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    resolvedOutline,
                    resolvedOutline.copy(alpha = resolvedOutline.alpha * 0.45f),
                    resolvedOutline.copy(alpha = resolvedOutline.alpha * 0.85f)
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            topLeft = Offset(halfStroke, halfStroke),
            size = Size((size.width - strokePx).coerceAtLeast(1f), (size.height - strokePx).coerceAtLeast(1f)),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radPx, radPx),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx)
        )
    }
}

/**
 * Borderless horizontal smart fade divider (soft tonal center fading out to edges).
 */
@Composable
fun SmartFadeDivider(
    modifier: Modifier = Modifier,
    color: Color = CtecsTheme.colors.subtleSeparator
) {
    if (CtecsTheme.colors.isPencilArt) {
        PencilDivider(modifier = modifier, color = color)
        return
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    0.0f to Color.Transparent,
                    0.15f to color.copy(alpha = 0.7f),
                    0.85f to color.copy(alpha = 0.7f),
                    1.0f to Color.Transparent
                )
            )
    )
}

/**
 * Unified flat borderless section container with tonal separation and smart fading margins.
 */
@Composable
fun CtecsFlatContainer(
    modifier: Modifier = Modifier,
    containerColor: Color = CtecsTheme.colors.surface,
    cornerRadius: Dp = 16.dp,
    useFadeEdges: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = CtecsSpacing.CardPaddingHorizontal, vertical = CtecsSpacing.CardPaddingVertical),
    content: @Composable BoxScope.() -> Unit
) {
    val c = CtecsTheme.colors
    if (c.isPencilArt) {
        val sketchRadius = cornerRadius.coerceAtMost(8.dp)
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(sketchRadius))
                .background(containerColor)
                .pencilScaleBorder(
                    enabled = true,
                    style = PencilStrokeStyle.MEDIUM_GRAPHITE,
                    cornerRadius = sketchRadius,
                    topTicks = true,
                    bottomTicks = false,
                    showCornerMarks = true,
                    tickStep = 18.dp
                )
                .padding(contentPadding),
            content = content
        )
        return
    }
    val bgModifier = if (useFadeEdges) {
        Modifier.smartFadeSurface(
            surfaceColor = containerColor,
            cornerRadius = cornerRadius,
            edgeAlpha = 0.78f,
            centerAlpha = 1f
        )
    } else {
        Modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerColor)
    }
    Box(
        modifier = modifier
            .then(bgModifier)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Unified flat borderless top app bar used consistently across all secondary screens.
 */
@Composable
fun CtecsFlatTopBar(
    title: String,
    subtitle: String? = null,
    onNavigateBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilDraftingSheetBackground(enabled = true, isDarkGraphite = c.isDark, showMarginTicks = false)
                } else {
                    Modifier.background(c.background)
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CtecsSpacing.HeaderPaddingHorizontal, vertical = CtecsSpacing.HeaderPaddingVertical),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onNavigateBack != null) {
                if (c.isPencilArt) {
                    PencilIconButton(
                        icon = PencilArtActionIcons.ArrowBack,
                        contentDescription = "Back",
                        onClick = onNavigateBack,
                        tint = c.textPrimary
                    )
                } else {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = c.textPrimary
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (c.isPencilArt) {
                            Modifier.pencilGuideLines(enabled = true, lineSpacing = 16.dp, showBaselineAccent = false)
                        } else {
                            Modifier
                        }
                    )
            ) {
                Text(
                    text = title,
                    color = c.textPrimary,
                    style = MaterialTheme.typography.titleLarge.let {
                        if (c.isPencilArt) it.copy(fontFamily = PencilHeadingFontFamily, fontWeight = FontWeight.Normal) else it
                    },
                    fontWeight = if (c.isPencilArt) FontWeight.Normal else FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall.let {
                            if (c.isPencilArt) it.copy(fontFamily = PencilHandFontFamily) else it
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                content = actions
            )
        }
        if (c.isPencilArt) {
            PencilScaleRuler(
                orientation = PencilRulerOrientation.HORIZONTAL,
                showLabels = false,
                tickStep = 12.dp,
                style = PencilStrokeStyle.FINE_GRAPHITE,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }
}

/**
 * Unified flat primary action button (electric blue, borderless, 48dp accessible touch target).
 */
@Composable
fun CtecsPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    containerColor: Color = CtecsTheme.colors.accent,
    contentColor: Color = CtecsTheme.colors.onAccent,
    shape: Shape = RoundedCornerShape(14.dp)
) {
    val c = CtecsTheme.colors
    if (c.isPencilArt) {
        PencilPrimaryButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            icon = icon,
            accentColor = containerColor,
            contentColor = contentColor
        )
        return
    }
    val resolvedShape = shape
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = resolvedShape,
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        border = if (c.isPencilArt) androidx.compose.foundation.BorderStroke(1.dp, c.textPrimary.copy(alpha = if (enabled) 0.48f else 0.2f)) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor.copy(alpha = 0.35f),
            disabledContentColor = contentColor.copy(alpha = 0.6f)
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Unified flat secondary tonal button (no borders, subtle tonal surface).
 */
@Composable
fun CtecsSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    containerColor: Color = CtecsTheme.colors.secondarySurface,
    contentColor: Color = CtecsTheme.colors.textPrimary,
    shape: Shape = RoundedCornerShape(14.dp)
) {
    val c = CtecsTheme.colors
    if (c.isPencilArt) {
        PencilSecondaryButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            icon = icon,
            containerColor = containerColor,
            contentColor = contentColor
        )
        return
    }
    val resolvedShape = shape
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = resolvedShape,
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        border = if (c.isPencilArt) androidx.compose.foundation.BorderStroke(1.dp, c.outline) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor.copy(alpha = 0.45f),
            disabledContentColor = contentColor.copy(alpha = 0.45f)
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Borderless tonal text field colors (no harsh rectangular outlines; subtle electric-blue focus indicator).
 */
@Composable
fun ctecsBorderlessInputColors(
    containerColor: Color = CtecsTheme.colors.surface,
    accentColor: Color = CtecsTheme.colors.accent
): TextFieldColors {
    val c = CtecsTheme.colors
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = containerColor,
        unfocusedContainerColor = containerColor,
        disabledContainerColor = containerColor.copy(alpha = 0.5f),
        focusedBorderColor = accentColor.copy(alpha = if (c.isPencilArt) 0.90f else 0.70f),
        unfocusedBorderColor = if (c.isPencilArt) c.outline else Color.Transparent,
        disabledBorderColor = if (c.isPencilArt) c.subtleSeparator else Color.Transparent,
        errorBorderColor = c.error,
        focusedTextColor = c.textPrimary,
        unfocusedTextColor = c.textPrimary,
        focusedLabelColor = accentColor,
        unfocusedLabelColor = c.textSecondary,
        cursorColor = accentColor,
        focusedPlaceholderColor = c.textMuted,
        unfocusedPlaceholderColor = c.textMuted
    )
}

/**
 * Unified minimalist empty state for both AMOLED Dark and Professional Light themes.
 */
@Composable
fun CtecsEmptyState(
    title: String,
    subtitle: String,
    icon: ImageVector = Icons.Rounded.Inbox,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(if (c.isPencilArt) RoundedCornerShape(8.dp) else CircleShape)
                .background(c.surface)
                .then(
                    if (c.isPencilArt) {
                        Modifier.pencilOutline(
                            color = c.outline,
                            strokeWidth = 1.15.dp,
                            cornerRadius = 8.dp,
                            doubleStroke = true
                        )
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (c.isPencilArt) pencilIconForMaterial(icon) else icon,
                contentDescription = title,
                tint = if (c.isPencilArt) c.textPrimary else c.accent,
                modifier = Modifier.size(26.dp)
            )
        }
        Text(
            text = title,
            color = c.textPrimary,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            color = c.textSecondary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(4.dp))
            CtecsPrimaryButton(
                text = actionLabel,
                onClick = onAction
            )
        }
    }
}

/**
 * Unified minimalist loading indicator (subtle blue progress, zero visual clutter).
 */
@Composable
fun CtecsLoadingState(
    message: String = "Loading…",
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (c.isPencilArt) {
            PencilLoadingIndicator(
                size = 34.dp,
                color = c.textPrimary,
                accentColor = c.accent
            )
        } else {
            CircularProgressIndicator(
                color = c.accent,
                trackColor = c.secondarySurface,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(32.dp)
            )
        }
        Text(
            text = message,
            color = c.textSecondary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Unified minimalist error state with clear description and retry action.
 */
@Composable
fun CtecsErrorState(
    title: String,
    description: String,
    retryLabel: String? = "Retry",
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(if (c.isPencilArt) RoundedCornerShape(7.dp) else CircleShape)
                .background(c.error.copy(alpha = 0.14f))
                .then(
                    if (c.isPencilArt) {
                        Modifier.pencilOutline(color = c.error.copy(alpha = 0.72f), strokeWidth = 1.1.dp, cornerRadius = 7.dp)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (c.isPencilArt) PencilArtActionIcons.ErrorCircle else Icons.Rounded.ErrorOutline,
                contentDescription = title,
                tint = c.error,
                modifier = Modifier.size(24.dp)
            )
        }
        Text(
            text = title,
            color = c.textPrimary,
            style = MaterialTheme.typography.titleMedium.let {
                if (c.isPencilArt) it.copy(fontFamily = PencilHeadingFontFamily, fontWeight = FontWeight.Normal) else it
            },
            fontWeight = if (c.isPencilArt) FontWeight.Normal else FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = description,
            color = c.textSecondary,
            style = MaterialTheme.typography.bodySmall.let {
                if (c.isPencilArt) it.copy(fontFamily = PencilHandFontFamily) else it
            },
            textAlign = TextAlign.Center
        )
        if (retryLabel != null && onRetry != null) {
            if (c.isPencilArt) {
                PencilTextButton(
                    text = retryLabel,
                    onClick = onRetry,
                    color = c.accent
                )
            } else {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = retryLabel,
                        color = c.accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * Compact flat pill selector chip (borderless, soft tonal fill, subtle electric-blue selected state).
 */
@Composable
fun CtecsPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = CtecsTheme.colors.accent
) {
    val c = CtecsTheme.colors
    if (c.isPencilArt) {
        PencilActionChip(
            label = label,
            selected = selected,
            onClick = onClick,
            modifier = modifier,
            accentColor = accentColor
        )
        return
    }
    val bg = if (selected) accentColor.copy(alpha = if (c.isDark) 0.22f else 0.14f) else c.surface
    val fg = if (selected) accentColor else c.textSecondary
    val chipShape = RoundedCornerShape(12.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(chipShape)
            .background(bg)
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilOutline(
                        color = if (selected) accentColor else c.outline,
                        strokeWidth = 1.dp,
                        cornerRadius = 5.dp
                    )
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
