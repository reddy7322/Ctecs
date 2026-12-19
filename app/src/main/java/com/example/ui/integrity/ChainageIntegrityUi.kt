package com.example.ui.integrity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.Chainage
import com.example.model.ChainageIntegrityDiagnosticEvent
import com.example.model.ChainageIntegrityResult
import com.example.model.IntegrityStatus
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.rememberDialogColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

private val IntegrityNormalGreen = Color(0xFF10B981)
private val IntegrityWarningAmber = Color(0xFFF59E0B)
private val IntegrityCriticalRed = Color(0xFFEF4444)
private val IntegrityUnavailableGrey = Color(0xFF94A3B8)

internal fun integrityStatusColor(status: IntegrityStatus): Color = when (status) {
    IntegrityStatus.NORMAL -> IntegrityNormalGreen
    IntegrityStatus.WARNING -> IntegrityWarningAmber
    IntegrityStatus.CRITICAL -> IntegrityCriticalRed
    IntegrityStatus.UNAVAILABLE -> IntegrityUnavailableGrey
}

/**
 * Tiny non-intrusive Chainage Integrity status capsule placed next to the existing GPS status pill.
 * Green = Normal, Amber = Warning, Red = Critical, Grey = Unavailable.
 */
@Composable
fun ChainageIntegrityStatusIndicator(
    result: ChainageIntegrityResult,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotColor = integrityStatusColor(result.status)
    val shortLabel = when (result.status) {
        IntegrityStatus.NORMAL -> "OK"
        IntegrityStatus.WARNING -> "WARN"
        IntegrityStatus.CRITICAL -> "CRIT"
        IntegrityStatus.UNAVAILABLE -> "N/A"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = Color(0x1A101726),
        border = BorderStroke(
            width = if (result.status == IntegrityStatus.CRITICAL) 1.dp else 0.75.dp,
            color = if (result.status == IntegrityStatus.CRITICAL || result.status == IntegrityStatus.WARNING) {
                dotColor.copy(alpha = 0.75f)
            } else {
                Color(0x35FFFFFF)
            }
        ),
        modifier = modifier
            .wrapContentWidth()
            .wrapContentHeight()
            .semantics {
                contentDescription = "Chainage integrity status: ${result.status.label}"
            }
            .testTag("chainage_integrity_indicator")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = shortLabel,
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

/**
 * Compact diagnostic panel shown only when the user taps the tiny integrity status indicator.
 * Strictly read-only diagnostic view with bounded local warning history and a Clear option.
 */
@Composable
fun ChainageIntegrityDiagnosticDialog(
    result: ChainageIntegrityResult,
    history: List<ChainageIntegrityDiagnosticEvent>,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    val accent = integrityStatusColor(result.status)
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val dateTimeFormatter = remember { SimpleDateFormat("dd MMM HH:mm:ss", Locale.US) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 400.dp)
                .padding(horizontal = 16.dp, vertical = 18.dp)
                .testTag("chainage_integrity_dialog"),
            shape = RoundedCornerShape(18.dp),
            color = dialogColors.containerColor,
            border = BorderStroke(1.dp, dialogColors.borderColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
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
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Chainage Integrity Monitor",
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Chainage Integrity",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = dialogColors.titleColor
                            )
                            Text(
                                text = "Read-only diagnostic monitor",
                                fontSize = 11.sp,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("chainage_integrity_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close integrity panel",
                            tint = dialogColors.textSecondaryColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Current Status Banner
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Text(
                                text = result.status.label.uppercase(Locale.US),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = accent
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = timeFormatter.format(Date(result.timestamp)),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                        Text(
                            text = result.issue ?: "All available chainage checks are consistent",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = dialogColors.titleColor
                        )
                    }
                }

                // Key Telemetry Rows
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.secondarySurface,
                    border = BorderStroke(0.75.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IntegrityDetailRow(
                            label = "Original Chainage",
                            value = result.originalChainage?.let { Chainage(it).format() } ?: "—",
                            labelColor = dialogColors.textSecondaryColor,
                            valueColor = dialogColors.titleColor,
                            monospace = true
                        )
                        IntegrityDetailRow(
                            label = "Displayed Chainage",
                            value = result.displayedChainage?.let { Chainage(it).format() } ?: "—",
                            labelColor = dialogColors.textSecondaryColor,
                            valueColor = dialogColors.titleColor,
                            monospace = true
                        )
                        IntegrityDetailRow(
                            label = "GPS Accuracy",
                            value = result.gpsAccuracy?.let {
                                "±${it.roundToLong()} m (${result.gpsAccuracyLevel.label})"
                            } ?: result.gpsAccuracyLevel.label,
                            labelColor = dialogColors.textSecondaryColor,
                            valueColor = dialogColors.titleColor
                        )
                        IntegrityDetailRow(
                            label = "Travel Direction",
                            value = result.travelDirection,
                            labelColor = dialogColors.textSecondaryColor,
                            valueColor = dialogColors.titleColor
                        )
                        if (!result.calibrationId.isNullOrBlank()) {
                            IntegrityDetailRow(
                                label = "Active Calibration",
                                value = result.calibrationId,
                                labelColor = dialogColors.textSecondaryColor,
                                valueColor = dialogColors.titleColor,
                                monospace = true
                            )
                        }
                        if (!result.selectedRange.isNullOrBlank()) {
                            IntegrityDetailRow(
                                label = "Selected Range",
                                value = result.selectedRange,
                                labelColor = dialogColors.textSecondaryColor,
                                valueColor = dialogColors.titleColor,
                                monospace = true
                            )
                        }
                        IntegrityDetailRow(
                            label = "Last Evaluated",
                            value = dateTimeFormatter.format(Date(result.timestamp)),
                            labelColor = dialogColors.textSecondaryColor,
                            valueColor = dialogColors.textSecondaryColor,
                            monospace = true
                        )
                    }
                }

                // Compact Recent Diagnostic History (meaningful WARNING/CRITICAL events only)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent Warnings (${history.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = dialogColors.titleColor
                    )
                    if (history.isNotEmpty()) {
                        TextButton(
                            onClick = onClearHistory,
                            modifier = Modifier.testTag("chainage_integrity_clear_history_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Clear diagnostic history",
                                tint = dialogColors.textSecondaryColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = " Clear",
                                fontSize = 11.5.sp,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                    }
                }

                if (history.isEmpty()) {
                    Text(
                        text = "No integrity warnings recorded.",
                        fontSize = 11.5.sp,
                        color = dialogColors.textSecondaryColor,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.secondarySurface,
                        border = BorderStroke(0.75.dp, c.subtleSeparator),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            val visibleEvents = history.take(8)
                            visibleEvents.forEachIndexed { idx, event ->
                                val evColor = integrityStatusColor(event.severity)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(evColor)
                                        )
                                        Text(
                                            text = event.category.label,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = evColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = timeFormatter.format(Date(event.timestamp)),
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = dialogColors.textSecondaryColor
                                        )
                                    }
                                    Text(
                                        text = event.explanation,
                                        fontSize = 11.sp,
                                        color = dialogColors.titleColor
                                    )
                                }
                                if (idx < visibleEvents.lastIndex) {
                                    HorizontalDivider(
                                        color = c.subtleSeparator.copy(alpha = 0.6f),
                                        thickness = 0.5.dp
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntegrityDetailRow(
    label: String,
    value: String,
    labelColor: Color,
    valueColor: Color,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = labelColor
        )
        Text(
            text = value,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
