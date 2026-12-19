package com.example.ui.calibration

import androidx.compose.animation.AnimatedVisibility
import com.example.ui.components.AnimatedRefreshIcon
import com.example.ui.components.rememberRefreshHapticAction
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.CalibrationSelectionMode
import com.example.model.CalibrationVerificationStatus
import com.example.model.KmzManualCalibration
import com.example.model.SavedCalibrationAutoReuseNotice
import com.example.model.SmartCalibrationNavSummary
import com.example.model.SmartRefreshStage
import com.example.model.SmartRefreshStatus
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.rememberDialogColors

/**
 * Standard CTECS Smart Calibration Color Palette (shared across Mini-Maps, Alignment Track,
 * Quick Switcher, and KML/KMZ styles):
 * - Active Calibration: Bright Green (#00E65E)
 * - Saved Calibration: Cyan / Turquoise (#00D0EB)
 * - Upcoming Calibration: Blue (#2988FF)
 * - Reference Point: Orange (#FF8C00)
 * - Disabled / Unverified: Grey (#9E9E9E)
 */
object SmartCalibrationColors {
    val ActiveGreen = Color(0xFF00E65E)
    val SavedCyan = Color(0xFF00D0EB)
    val UpcomingBlue = Color(0xFF2988FF)
    val ReferenceOrange = Color(0xFFFF8C00)
    val DisabledGrey = Color(0xFF9E9E9E)
}

/**
 * Compact Quick Calibration Switch trigger pill for Camera & Survey screens.
 */
@Composable
fun SmartCalibrationQuickSwitchPill(
    summary: SmartCalibrationNavSummary,
    hasActiveRoute: Boolean,
    isDarkSurface: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = summary.activeCalibration
    val isActive = summary.isSmartCalibrationActive && active != null
    val accent = when {
        isActive && summary.selectionMode == CalibrationSelectionMode.MANUAL -> SmartCalibrationColors.ReferenceOrange
        isActive -> SmartCalibrationColors.ActiveGreen
        summary.allRouteCalibrations.isNotEmpty() -> SmartCalibrationColors.SavedCyan
        else -> Color(0xFF94A3B8)
    }

    val pulseAlpha = if (isActive) {
        val infinite = rememberInfiniteTransition(label = "cal_pill_pulse")
        val anim by infinite.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cal_pill_dot"
        )
        anim
    } else {
        1f
    }

    val labelText = when {
        active != null && isActive -> {
            val modeTag = if (summary.selectionMode == CalibrationSelectionMode.MANUAL) "MAN" else "AUTO"
            "${active.displayCode} • $modeTag"
        }
        summary.allRouteCalibrations.isNotEmpty() -> "CAL (${summary.allRouteCalibrations.size})"
        hasActiveRoute -> "CALIBRATE"
        else -> "CAL"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isDarkSurface) Color(0xCC0D1422) else Color(0xF0FFFFFF),
        border = BorderStroke(1.dp, accent.copy(alpha = if (isActive) 0.72f else 0.40f)),
        modifier = modifier.testTag("smart_calibration_quick_switch_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = labelText,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                color = if (isDarkSurface) Color.White else Color(0xFF0F172A),
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = "Quick Calibration Switch",
                tint = accent,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

/**
 * Compact Animated Mini-Map Calibration HUD displaying active calibration details:
 * - CAL-01 | REF: 170+000
 * - 167+500 – 172+500
 * - CURRENT: 170+850
 * - SMART CALIBRATION ACTIVE
 * - Dynamic range progress & Prev/Next hints
 */
@Composable
fun SmartMiniMapCalibrationHud(
    summary: SmartCalibrationNavSummary,
    currentChainageLabel: String,
    isDarkSurface: Boolean = true,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val active = summary.activeCalibration ?: return
    if (!summary.isSmartCalibrationActive) return

    val accent = if (summary.selectionMode == CalibrationSelectionMode.MANUAL) {
        SmartCalibrationColors.ReferenceOrange
    } else {
        SmartCalibrationColors.ActiveGreen
    }

    val infinite = rememberInfiniteTransition(label = "minimap_cal_pulse")
    val pulseAlpha by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "minimap_cal_pulse_alpha"
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isDarkSurface) Color(0xD80B1220) else Color(0xEEFFFFFF),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
        modifier = modifier
            .widthIn(min = 158.dp, max = 230.dp)
            .testTag("smart_minimap_calibration_hud")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(pulseAlpha)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = summary.activeStatusBanner.ifBlank { "CALIBRATION ACTIVE" },
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.4.sp,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = "${active.displayCode} | REF: ${active.manualReferenceChainage.format()}",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 10.5.sp,
                color = if (isDarkSurface) Color.White else Color(0xFF0F172A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = active.formattedBoundarySpan,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                color = if (isDarkSurface) Color(0xFFCBD5E1) else Color(0xFF475569),
                maxLines = 1
            )

            if (currentChainageLabel.isNotBlank()) {
                Text(
                    text = "CURRENT: $currentChainageLabel",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = SmartCalibrationColors.SavedCyan,
                    maxLines = 1
                )
            }

            LinearProgressIndicator(
                progress = { summary.coverageProgressFraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = accent,
                trackColor = accent.copy(alpha = 0.20f)
            )

            if (summary.previousCalibration != null || summary.nextCalibration != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = summary.previousCalibration?.let { "◀ ${it.displayCode}" } ?: "",
                        fontSize = 8.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SmartCalibrationColors.SavedCyan
                    )
                    Text(
                        text = summary.nextCalibration?.let { "${it.displayCode} ▶" } ?: "",
                        fontSize = 8.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SmartCalibrationColors.UpcomingBlue
                    )
                }
            }
        }
    }
}

/**
 * Compact banner shown automatically when saved calibrations are detected & reused from
 * an opened KML/KMZ file on future visits, or when imported calibrations require manual verification.
 */
@Composable
fun SavedCalibrationAutoReuseBanner(
    notice: SavedCalibrationAutoReuseNotice?,
    pendingReviewCount: Int = 0,
    onOpenCalibrationManager: () -> Unit = {},
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = notice != null || pendingReviewCount > 0,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        val isReviewOnly = notice == null && pendingReviewCount > 0
        val accent = if (isReviewOnly) SmartCalibrationColors.ReferenceOrange else SmartCalibrationColors.ActiveGreen

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xE80D1524),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
            modifier = Modifier
                .widthIn(max = 360.dp)
                .clickable { onOpenCalibrationManager() }
                .testTag("saved_calibration_auto_reuse_banner")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isReviewOnly) Icons.Default.Warning else Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    if (notice != null) {
                        Text(
                            text = notice.title,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            maxLines = 1
                        )
                        Text(
                            text = "${notice.rangeSummary} • ${notice.subtitle}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = "Saved Calibration Needs Verification ($pendingReviewCount)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            maxLines = 1
                        )
                        Text(
                            text = "Tap to review imported KML/KMZ calibration",
                            fontSize = 10.sp,
                            color = Color(0xFFCBD5E1),
                            maxLines = 1
                        )
                    }
                }
                if (notice != null) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss notification",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact Quick Calibration Switch Dialog for Camera & Survey screens.
 * Supports:
 * - Active calibration summary (CAL-01 | REF | Start–End | Current | Progress)
 * - Automatic Mode vs Manual Mode + one-tap Return to Auto Mode
 * - Previous / Next calibration quick stepping
 * - Force Refresh All with compact live stage indicator
 * - List of all available route calibrations with GPS match status & toggle
 * - Direct save/append to project KML/KMZ & open full calibration editor
 */
@Composable
fun SmartCalibrationQuickSwitchDialog(
    summary: SmartCalibrationNavSummary,
    calibrations: List<KmzManualCalibration>,
    currentChainageLabel: String,
    refreshStatus: SmartRefreshStatus,
    currentDistanceAlongMetres: Double?,
    onSelectAutoMode: () -> Unit,
    onSelectManualCalibration: (String) -> Unit,
    onSelectPrevious: () -> Unit,
    onSelectNext: () -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onForceRefreshAll: () -> Unit,
    onAppendToKmlKmz: () -> Unit,
    onOpenFullCalibrationManager: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 430.dp)
                .padding(horizontal = 16.dp, vertical = 18.dp)
                .testTag("smart_calibration_quick_switch_dialog"),
            shape = RoundedCornerShape(20.dp),
            color = dialogColors.containerColor,
            border = BorderStroke(1.dp, dialogColors.borderColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = SmartCalibrationColors.ActiveGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Quick Calibration Switch",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = dialogColors.titleColor
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close quick calibration switch",
                            tint = dialogColors.textSecondaryColor
                        )
                    }
                }

                // Active Calibration Summary Card
                val active = summary.activeCalibration
                val activeAccent = when {
                    active != null && summary.selectionMode == CalibrationSelectionMode.MANUAL -> SmartCalibrationColors.ReferenceOrange
                    active != null && summary.isSmartCalibrationActive -> SmartCalibrationColors.ActiveGreen
                    else -> SmartCalibrationColors.DisabledGrey
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = activeAccent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, activeAccent.copy(alpha = 0.40f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (active != null && summary.isSmartCalibrationActive) {
                                    summary.activeStatusBanner
                                } else {
                                    "NO ACTIVE CALIBRATION IN RANGE"
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.5.sp,
                                color = activeAccent
                            )
                            if (summary.isReusedFromKmlKmz) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = SmartCalibrationColors.SavedCyan.copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        text = "KML/KMZ REUSED",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SmartCalibrationColors.SavedCyan,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        if (active != null) {
                            Text(
                                text = "${active.displayCode} | REF: ${active.manualReferenceChainage.format()}",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = dialogColors.titleColor
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = active.formattedBoundarySpan,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = dialogColors.textSecondaryColor
                                )
                                Text(
                                    text = "CURRENT: ${currentChainageLabel.ifBlank { "--+---" }}",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp,
                                    color = SmartCalibrationColors.SavedCyan
                                )
                            }
                            LinearProgressIndicator(
                                progress = { summary.coverageProgressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = activeAccent,
                                trackColor = activeAccent.copy(alpha = 0.2f)
                            )
                        } else {
                            Text(
                                text = "Current: ${currentChainageLabel.ifBlank { "--+---" }} • Using KML/KMZ or default chainage",
                                fontSize = 12.sp,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                    }
                }

                // Mode Switch (Automatic / Manual) + One-Tap Return to Auto Mode
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = summary.selectionMode == CalibrationSelectionMode.AUTOMATIC,
                        onClick = onSelectAutoMode,
                        label = { Text("Auto GPS Mode", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SmartCalibrationColors.ActiveGreen.copy(alpha = 0.18f),
                            selectedLabelColor = SmartCalibrationColors.ActiveGreen
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_switch_auto_mode_chip")
                    )
                    FilterChip(
                        selected = summary.selectionMode == CalibrationSelectionMode.MANUAL,
                        onClick = {
                            val target = active ?: calibrations.firstOrNull { it.isEnabled }
                            if (target != null) onSelectManualCalibration(target.id)
                        },
                        enabled = calibrations.any { it.isEnabled },
                        label = { Text("Manual Lock", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.18f),
                            selectedLabelColor = SmartCalibrationColors.ReferenceOrange
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_switch_manual_mode_chip")
                    )
                }

                if (summary.selectionMode == CalibrationSelectionMode.MANUAL) {
                    OutlinedButton(
                        onClick = onSelectAutoMode,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SmartCalibrationColors.ActiveGreen.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("quick_switch_return_to_auto_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = SmartCalibrationColors.ActiveGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Return to Auto Mode",
                            color = SmartCalibrationColors.ActiveGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }

                // Prev / Next Calibration & Force Refresh All Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onSelectPrevious,
                        enabled = calibrations.any { it.isEnabled },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_switch_prev_button")
                    ) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Prev Cal", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = onSelectNext,
                        enabled = calibrations.any { it.isEnabled },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_switch_next_button")
                    ) {
                        Text("Next Cal", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                    }

                    val triggerQuickForceRefresh = rememberRefreshHapticAction(
                        isRefreshing = refreshStatus.isInProgress,
                        onRefresh = onForceRefreshAll
                    )
                    Button(
                        onClick = triggerQuickForceRefresh,
                        enabled = !refreshStatus.isInProgress,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = c.onAccent
                        ),
                        modifier = Modifier
                            .weight(1.25f)
                            .testTag("quick_switch_force_refresh_all_button")
                    ) {
                        AnimatedRefreshIcon(
                            isRefreshing = refreshStatus.isInProgress,
                            tint = c.onAccent,
                            size = 15.dp,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Force Refresh", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }

                // Compact Force Refresh Stage Feedback
                if (refreshStatus.stage != SmartRefreshStage.IDLE) {
                    val stageColor = when (refreshStatus.stage) {
                        SmartRefreshStage.COMPLETED -> SmartCalibrationColors.ActiveGreen
                        SmartRefreshStage.FAILED_RETAINED -> c.error
                        else -> SmartCalibrationColors.SavedCyan
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = stageColor.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("force_refresh_stage_banner")
                    ) {
                        Text(
                            text = refreshStatus.displayLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = stageColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                // Available Calibration References List
                Text(
                    text = "Available Calibrations (${calibrations.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = dialogColors.titleColor
                )

                if (calibrations.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.secondarySurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No calibrations saved for this route yet. Tap Full Calibration Manager to create one.",
                            fontSize = 12.sp,
                            color = dialogColors.textSecondaryColor,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    val parsedCurrentChainageMetres = remember(currentChainageLabel) {
                        com.example.geo.KmzCalibrationEngine
                            .parseManualReferenceChainage(currentChainageLabel).first?.metres
                    }
                    calibrations.forEach { cal ->
                        val isThisActive = active?.id == cal.id && summary.isSmartCalibrationActive
                        val isThisUpcoming = summary.upcomingCalibration?.id == cal.id
                        val isInRange = cal.isEnabled &&
                            cal.isVerified &&
                            (isThisActive ||
                                if (parsedCurrentChainageMetres != null) {
                                    cal.isWithinOriginalChainageRange(parsedCurrentChainageMetres)
                                } else {
                                    currentDistanceAlongMetres != null && cal.isWithinCoverage(currentDistanceAlongMetres)
                                })
                        val dotColor = when {
                            !cal.isEnabled || cal.verificationStatus != CalibrationVerificationStatus.VERIFIED ->
                                SmartCalibrationColors.DisabledGrey
                            isThisActive -> SmartCalibrationColors.ActiveGreen
                            isThisUpcoming -> SmartCalibrationColors.UpcomingBlue
                            else -> SmartCalibrationColors.SavedCyan
                        }
                        val matchStatusText = when {
                            !cal.isEnabled -> "Disabled"
                            cal.verificationStatus != CalibrationVerificationStatus.VERIFIED -> "Needs Review"
                            isThisActive -> "Active"
                            isInRange -> "In GPS Range"
                            isThisUpcoming -> "Upcoming"
                            else -> "Saved"
                        }

                        Surface(
                            onClick = {
                                if (cal.isEnabled) onSelectManualCalibration(cal.id)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isThisActive) dotColor.copy(alpha = 0.10f) else c.secondarySurface,
                            border = BorderStroke(
                                width = if (isThisActive) 1.5.dp else 1.dp,
                                color = if (isThisActive) dotColor.copy(alpha = 0.65f) else c.subtleSeparator
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("quick_switch_item_${cal.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                    Column {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "${cal.displayCode} | ${cal.manualReferenceChainage.format()}",
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.5.sp,
                                                color = dialogColors.titleColor
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(5.dp),
                                                color = dotColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = matchStatusText,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = dotColor,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${cal.formattedBoundarySpan} • ${cal.formattedOffset}" +
                                                if (cal.appendedToKmlKmz) " • KML/KMZ" else "",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.5.sp,
                                            color = dialogColors.textSecondaryColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Switch(
                                    checked = cal.isEnabled,
                                    onCheckedChange = { enabled -> onToggleEnabled(cal.id, enabled) }
                                )
                            }
                        }
                    }
                }

                // Bottom Footer Actions: Append to KML/KMZ + Full Calibration Manager
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (calibrations.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onAppendToKmlKmz,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_switch_append_kml_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save to KML/KMZ", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    Button(
                        onClick = {
                            onDismiss()
                            onOpenFullCalibrationManager()
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = c.onAccent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_switch_open_manager_button")
                    ) {
                        Text("Full Calibration", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}
