package com.example.ui.community

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.CtecsTheme

private val WhatsAppAccentGreen = Color(0xFF25D366)

/**
 * Compact, minimalist once-daily WhatsApp Community invitation popup.
 * Follows CTECS AMOLED dark and light themes with smooth fade/scale entrance animation.
 */
@Composable
fun WhatsAppCommunityPopup(
    onJoinGroup: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CtecsTheme.colors
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        visible = true
    }

    val animAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
        label = "whatsapp_popup_alpha"
    )
    val animScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "whatsapp_popup_scale"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        )
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .widthIn(max = 330.dp)
                .fillMaxWidth()
                .alpha(animAlpha)
                .scale(animScale)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .border(1.dp, colors.subtleSeparator, RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp, vertical = 16.dp)
                .testTag("whatsapp_community_popup"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(WhatsAppAccentGreen.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    SmallWhatsAppIcon(
                        tint = WhatsAppAccentGreen,
                        size = 18.dp
                    )
                }
                Text(
                    text = "Join CTECS WhatsApp Group",
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "Stay connected for app updates, new features, announcements and support.",
                color = colors.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("whatsapp_maybe_later_button")
                ) {
                    Text(
                        text = "Maybe Later",
                        color = colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Button(
                    onClick = onJoinGroup,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WhatsAppAccentGreen,
                        contentColor = Color.White
                    ),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                    modifier = Modifier
                        .height(36.dp)
                        .testTag("whatsapp_join_group_button")
                ) {
                    Text(
                        text = "Join Group",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * Compact Settings toggle row for enabling/disabling the daily WhatsApp Community invitation.
 */
@Composable
fun WhatsAppCommunitySettingsRow(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .background(if (c.isPencilArt) Color.Transparent else c.background)
            .clickable { onToggle(!enabled) }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("settings_whatsapp_community_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SmallWhatsAppIcon(
            tint = WhatsAppAccentGreen,
            size = 19.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "WhatsApp Community Invitation",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Show Daily Invitation",
                fontSize = 12.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("settings_whatsapp_daily_invitation_switch"),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = WhatsAppAccentGreen,
                uncheckedThumbColor = c.textMuted,
                uncheckedTrackColor = c.secondarySurface,
                uncheckedBorderColor = c.subtleSeparator
            )
        )
    }
}

/**
 * Lightweight, crisp minimalist WhatsApp speech-bubble + handset vector icon.
 */
@Composable
fun SmallWhatsAppIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokeWidth = w * 0.105f

        // Speech bubble with bottom-left tail
        val bubblePath = Path().apply {
            val r = w * 0.42f
            val cx = w * 0.52f
            val cy = h * 0.48f
            moveTo(cx - r * 0.65f, cy + r * 0.72f)
            lineTo(w * 0.10f, h * 0.90f)
            lineTo(cx - r * 0.85f, cy + r * 0.35f)
            cubicTo(
                cx - r * 1.05f, cy - r * 0.25f,
                cx - r * 0.65f, cy - r * 1.02f,
                cx + r * 0.05f, cy - r * 1.00f
            )
            cubicTo(
                cx + r * 0.75f, cy - r * 0.98f,
                cx + r * 1.05f, cy - r * 0.42f,
                cx + r * 0.98f, cy + r * 0.18f
            )
            cubicTo(
                cx + r * 0.90f, cy + r * 0.85f,
                cx + r * 0.15f, cy + r * 1.12f,
                cx - r * 0.65f, cy + r * 0.72f
            )
            close()
        }
        drawPath(
            path = bubblePath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Minimalist handset curve inside bubble
        val phonePath = Path().apply {
            moveTo(w * 0.39f, h * 0.35f)
            quadraticTo(w * 0.44f, h * 0.56f, w * 0.65f, h * 0.61f)
        }
        drawPath(
            path = phonePath,
            color = tint,
            style = Stroke(width = strokeWidth * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawCircle(color = tint, radius = strokeWidth * 0.58f, center = Offset(w * 0.39f, h * 0.35f))
        drawCircle(color = tint, radius = strokeWidth * 0.58f, center = Offset(w * 0.65f, h * 0.61f))
    }
}
