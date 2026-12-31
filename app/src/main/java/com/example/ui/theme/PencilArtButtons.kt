package com.example.ui.theme

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 100% custom hand-drawn graphite button family for CTECS Pencil Art mode.
 * Every button renders authentic multi-stroke pencil outlines, subtle 2B pressure shading,
 * offset drafting shadows that compress when pressed, and custom PencilArt icons.
 */

@Composable
fun PencilPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accentColor: Color = CtecsTheme.colors.accent,
    contentColor: Color = CtecsTheme.colors.onAccent,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 11.dp)
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shift by animateDpAsState(if (pressed) 1.5.dp else 0.dp, tween(90), label = "pb_shift")
    val inkColor = if (enabled) c.textPrimary else c.textMuted
    val fillColor = if (enabled) accentColor else c.secondarySurface
    val labelColor = if (enabled) contentColor else c.textMuted
    val shape = RoundedCornerShape(5.dp)

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .drawBehind {
                // Subtle offset graphite shadow under the drafted button
                if (enabled) {
                    val off = (2.2.dp - shift).toPx().coerceAtLeast(0.4f)
                    drawLine(
                        color = inkColor.copy(alpha = 0.28f),
                        start = Offset(off + 3f, size.height - 0.5f + off),
                        end = Offset(size.width + off - 1f, size.height - 0.5f + off),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = inkColor.copy(alpha = 0.22f),
                        start = Offset(size.width + off - 0.5f, off + 3f),
                        end = Offset(size.width + off - 0.5f, size.height + off - 1f),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
            .offset(x = shift, y = shift)
            .clip(shape)
            .background(fillColor)
            .pencilHatchShading(
                color = if (enabled) Color.Black.copy(alpha = 0.08f) else Color.Transparent,
                spacing = 6.dp,
                cornerOnly = true
            )
            .pencilOutline(
                color = inkColor.copy(alpha = if (enabled) 0.72f else 0.35f),
                strokeWidth = 1.25.dp,
                cornerRadius = 5.dp,
                doubleStroke = true
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = contentColor),
                role = Role.Button,
                onClick = onClick
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = pencilIconForMaterial(icon),
                    contentDescription = null,
                    tint = labelColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(7.dp))
            }
            Text(
                text = text,
                color = labelColor,
                fontFamily = PencilHeadingFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Normal,
                letterSpacing = 0.3.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PencilSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentColor: Color = CtecsTheme.colors.textPrimary,
    containerColor: Color = CtecsTheme.colors.surface,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shift by animateDpAsState(if (pressed) 1.dp else 0.dp, tween(90), label = "sb_shift")
    val ink = if (enabled) contentColor else c.textMuted
    val shape = RoundedCornerShape(5.dp)

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .offset(x = shift, y = shift)
            .clip(shape)
            .background(if (pressed) c.secondarySurface else containerColor)
            .pencilOutline(
                color = if (enabled) c.outline else c.subtleSeparator,
                strokeWidth = 1.05.dp,
                cornerRadius = 5.dp,
                doubleStroke = false
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = c.accent),
                role = Role.Button,
                onClick = onClick
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = pencilIconForMaterial(icon),
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = ink,
                fontFamily = PencilHandFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PencilOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    strokeColor: Color = CtecsTheme.colors.textPrimary,
    contentColor: Color = CtecsTheme.colors.textPrimary
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val alpha by animateFloatAsState(if (pressed) 0.72f else 1f, tween(90), label = "ob_alpha")
    val ink = if (enabled) contentColor else c.textMuted
    val shape = RoundedCornerShape(4.dp)

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .alpha(alpha)
            .clip(shape)
            .pencilOutline(
                color = if (enabled) strokeColor.copy(alpha = 0.65f) else c.subtleSeparator,
                strokeWidth = 1.1.dp,
                cornerRadius = 4.dp,
                doubleStroke = true
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = strokeColor),
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = pencilIconForMaterial(icon),
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = ink,
                fontFamily = PencilHandFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PencilTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = CtecsTheme.colors.accent
) {
    val c = CtecsTheme.colors
    val ink = if (enabled) color else c.textMuted
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp, minWidth = 48.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = ink,
            fontFamily = PencilHandFontFamily,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.pencilUnderline(
                color = ink.copy(alpha = 0.72f),
                strokeWidth = 1.2.dp,
                horizontalInset = 0.dp,
                verticalOffset = 2.dp
            )
        )
    }
}

@Composable
fun PencilIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = CtecsTheme.colors.textPrimary,
    iconSize: Dp = 21.dp,
    showRing: Boolean = false
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val resolvedTint = if (enabled) tint else c.textMuted

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .clip(CircleShape)
            .background(if (pressed) c.secondarySurface.copy(alpha = 0.85f) else Color.Transparent)
            .then(
                if (showRing || pressed) {
                    Modifier.pencilOutline(
                        color = if (pressed) c.accent.copy(alpha = 0.75f) else c.outline.copy(alpha = 0.55f),
                        strokeWidth = 1.dp,
                        cornerRadius = 24.dp
                    )
                } else {
                    Modifier
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true, radius = 22.dp, color = c.accent),
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = pencilIconForMaterial(icon),
            contentDescription = contentDescription,
            tint = resolvedTint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
fun PencilFloatingActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = CtecsTheme.colors.accent
) {
    val c = CtecsTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(56.dp)
            .drawBehind {
                val off = 2.5.dp.toPx()
                drawLine(c.textPrimary.copy(alpha = 0.3f), Offset(off + 4f, size.height + off), Offset(size.width + off, size.height + off), 2.dp.toPx(), StrokeCap.Round)
                drawLine(c.textPrimary.copy(alpha = 0.25f), Offset(size.width + off, off + 4f), Offset(size.width + off, size.height + off), 1.8.dp.toPx(), StrokeCap.Round)
            }
            .clip(shape)
            .background(accentColor)
            .pencilOutline(
                color = c.textPrimary.copy(alpha = 0.78f),
                strokeWidth = 1.3.dp,
                cornerRadius = 10.dp,
                doubleStroke = true
            )
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = pencilIconForMaterial(icon),
            contentDescription = contentDescription,
            tint = c.onAccent,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
fun PencilActionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accentColor: Color = CtecsTheme.colors.accent
) {
    val c = CtecsTheme.colors
    val shape = RoundedCornerShape(4.dp)
    val bg = if (selected) accentColor.copy(alpha = if (c.isDark) 0.24f else 0.14f) else c.surface
    val fg = if (selected) accentColor else c.textPrimary

    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (selected) {
                    Modifier.pencilHatchShading(accentColor.copy(alpha = 0.12f), spacing = 5.dp, cornerOnly = true)
                } else {
                    Modifier
                }
            )
            .pencilOutline(
                color = if (selected) accentColor else c.outline,
                strokeWidth = if (selected) 1.25.dp else 0.95.dp,
                cornerRadius = 4.dp,
                doubleStroke = selected
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = pencilIconForMaterial(icon),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = label,
                color = fg,
                fontFamily = PencilHandFontFamily,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PencilToggleButton(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    PencilActionChip(
        label = label,
        selected = checked,
        onClick = { onCheckedChange(!checked) },
        icon = icon,
        modifier = modifier
    )
}

@Composable
fun PencilSegmentedButton(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEachIndexed { idx, label ->
            PencilActionChip(
                label = label,
                selected = idx == selectedIndex,
                onClick = { onSelect(idx) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun PencilToolButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color = CtecsTheme.colors.accent
) {
    PencilPrimaryButton(
        text = label,
        icon = icon,
        onClick = onClick,
        enabled = enabled,
        accentColor = accentColor,
        modifier = modifier
    )
}
