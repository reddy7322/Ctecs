package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.morth.ModuleComplianceBanner
import com.example.ui.theme.CtecsTheme
import java.util.Locale

/**
 * Lightweight, non-cluttering MoRTH compliance strip shared across CTECS modules
 * (Home, Projects, Camera, Survey, DPR, Notes, Quality Inspection / Tools).
 *
 * Displays a compact 1-line summary by default and expands on tap to reveal
 * exact guidance, clause citation, and any verification flag.
 */
@Composable
fun MorthComplianceHintStrip(
    banner: ModuleComplianceBanner,
    modifier: Modifier = Modifier,
    onActionClick: (() -> Unit)? = null,
    actionLabel: String? = null
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val tone = if (banner.isAlert) c.warning else c.accent
    val bg = if (isDark) Color(0xFF06090F) else c.surface
    val border = tone.copy(alpha = if (isDark) 0.28f else 0.24f)
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(0.7.dp, border, RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag("morth_compliance_strip_${banner.moduleKey.lowercase(Locale.US)}"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (banner.isAlert) Icons.Rounded.GppMaybe else Icons.Rounded.VerifiedUser,
                contentDescription = null,
                tint = tone,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = banner.title,
                color = c.textPrimary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = banner.revisionLabel,
                color = tone,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(tone.copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp)
            )
        }

        AnimatedVisibility(visible = expanded || banner.isAlert) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = banner.guidance,
                    color = c.textSecondary,
                    fontSize = 10.sp,
                    lineHeight = 13.5.sp,
                    maxLines = if (expanded) 4 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = banner.clauseCitation,
                        color = c.textMuted,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (onActionClick != null && !actionLabel.isNullOrBlank()) {
                        Text(
                            text = actionLabel,
                            color = c.accent,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable(onClick = onActionClick)
                                .padding(start = 8.dp)
                        )
                    }
                }
                banner.verificationFlag?.let { flag ->
                    Text(
                        text = flag,
                        color = c.warning,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
