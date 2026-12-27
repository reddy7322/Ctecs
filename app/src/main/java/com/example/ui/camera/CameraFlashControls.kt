package com.example.ui.camera

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.CameraFlashHardwareState
import com.example.model.CameraFlashMode
import com.example.ui.theme.HighlightYellow

private val CtecsFlashBlue = Color(0xFF2563EB)
private val CtecsFlashBlueSoft = Color(0x382563EB)
private val CtecsFlashMenuBg = Color(0xF40B0F16)
private val CtecsFlashMenuBorder = Color(0xFF293548)
private val CtecsFlashOffGrey = Color(0xFFB8C2D1)

/**
 * Always-visible dynamic camera flashlight button with compact anchored popup selector:
 * OFF | AUTO | ON | TORCH.
 *
 * Visually reflects the actual hardware-confirmed state so a failed activation
 * never shows a false ON indicator.
 */
@Composable
fun CameraFlashControlAnchor(
    selectedMode: CameraFlashMode,
    hardwareState: CameraFlashHardwareState,
    isVideoRecording: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelectMode: (CameraFlashMode) -> Unit,
    onUnavailableTap: () -> Unit,
    rotationDegrees: Float = 0f,
    visualDiameter: Dp = 36.dp,
    pillBackgroundColor: Color = Color(0x5A0A0E16),
    buttonTestTag: String = "flash_toggle_button",
    popupTestTag: String = "flash_mode_popup",
    modifier: Modifier = Modifier
) {
    val hasFlash = hardwareState.hasFlashUnit
    // Never show a false ON/TORCH state when hardware lacks flash or rejected activation
    val displayMode = when {
        !hasFlash -> CameraFlashMode.OFF
        hardwareState.appliedMode == CameraFlashMode.TORCH && !hardwareState.isTorchPhysicallyOn &&
            hardwareState.errorMessage != null -> CameraFlashMode.OFF
        else -> hardwareState.appliedMode
    }
    val isTorchConfirmedActive = hasFlash &&
        displayMode == CameraFlashMode.TORCH &&
        (hardwareState.isTorchPhysicallyOn || hardwareState.errorMessage == null)

    val iconVector: ImageVector = when {
        !hasFlash -> Icons.Default.FlashOff
        displayMode == CameraFlashMode.OFF -> Icons.Default.FlashOff
        displayMode == CameraFlashMode.AUTO -> Icons.Default.FlashAuto
        displayMode == CameraFlashMode.ON -> Icons.Default.FlashOn
        displayMode == CameraFlashMode.TORCH ->
            if (isTorchConfirmedActive) Icons.Default.FlashlightOn else Icons.Default.FlashOff
        else -> Icons.Default.FlashOff
    }

    val iconTint by animateColorAsState(
        targetValue = when {
            !hasFlash -> Color.White.copy(alpha = 0.35f)
            displayMode == CameraFlashMode.OFF -> CtecsFlashOffGrey
            displayMode == CameraFlashMode.AUTO -> Color(0xFF93C5FD)
            displayMode == CameraFlashMode.ON -> HighlightYellow
            displayMode == CameraFlashMode.TORCH && isTorchConfirmedActive -> HighlightYellow
            else -> CtecsFlashOffGrey
        },
        animationSpec = tween(160),
        label = "flash_icon_tint"
    )

    val circleBg by animateColorAsState(
        targetValue = when {
            !hasFlash -> pillBackgroundColor.copy(alpha = 0.45f)
            displayMode == CameraFlashMode.ON -> CtecsFlashBlue.copy(alpha = 0.42f)
            displayMode == CameraFlashMode.TORCH && isTorchConfirmedActive -> CtecsFlashBlue.copy(alpha = 0.50f)
            displayMode == CameraFlashMode.AUTO -> CtecsFlashBlue.copy(alpha = 0.28f)
            else -> pillBackgroundColor
        },
        animationSpec = tween(160),
        label = "flash_circle_bg"
    )

    val badgeLabel = when {
        !hasFlash -> ""
        displayMode == CameraFlashMode.AUTO -> "AUTO"
        displayMode == CameraFlashMode.TORCH && isTorchConfirmedActive -> "ON"
        else -> ""
    }

    val accessibilityState = when {
        !hasFlash -> "UNAVAILABLE"
        displayMode == CameraFlashMode.TORCH && isTorchConfirmedActive -> "TORCH_ON"
        displayMode == CameraFlashMode.TORCH -> "OFF"
        else -> displayMode.name
    }

    Box(modifier = modifier) {
        // Accessible 48.dp touch target; only the inner visual circle is compactly sized.
        IconButton(
            onClick = {
                if (hasFlash) {
                    onExpandedChange(!expanded)
                } else {
                    onUnavailableTap()
                }
            },
            modifier = Modifier
                .semantics {
                    contentDescription = if (hasFlash) {
                        "Flashlight mode: ${displayMode.label}"
                    } else {
                        "Flashlight unavailable on this camera"
                    }
                    stateDescription = accessibilityState
                }
                .testTag(buttonTestTag)
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer { rotationZ = -rotationDegrees },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(visualDiameter)
                        .clip(CircleShape)
                        .background(circleBg)
                        .then(
                            if (hasFlash && displayMode != CameraFlashMode.OFF) {
                                Modifier.border(
                                    width = 1.dp,
                                    color = if (displayMode == CameraFlashMode.ON || isTorchConfirmedActive) {
                                        CtecsFlashBlue.copy(alpha = 0.9f)
                                    } else {
                                        Color(0xFF60A5FA).copy(alpha = 0.65f)
                                    },
                                    shape = CircleShape
                                )
                            } else {
                                Modifier.border(
                                    width = 0.75.dp,
                                    color = Color.White.copy(alpha = if (hasFlash) 0.24f else 0.12f),
                                    shape = CircleShape
                                )
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(19.dp)
                    )
                }

                if (badgeLabel.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = 5.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (displayMode == CameraFlashMode.TORCH) CtecsFlashBlue else Color(0xE61E3A8A)
                            )
                            .border(0.5.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                            .testTag("${buttonTestTag}_badge")
                    ) {
                        Text(
                            text = badgeLabel,
                            color = if (displayMode == CameraFlashMode.TORCH) HighlightYellow else Color.White,
                            fontSize = 6.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 7.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        DropdownMenu(
            expanded = expanded && hasFlash,
            onDismissRequest = { onExpandedChange(false) },
            containerColor = CtecsFlashMenuBg,
            shape = RoundedCornerShape(12.dp),
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, CtecsFlashMenuBorder),
            modifier = Modifier
                .width(156.dp)
                .testTag(popupTestTag)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                CameraFlashMode.entries.forEach { mode ->
                    val isSelected = displayMode == mode || (selectedMode == mode && hardwareState.errorMessage == null)
                    val isPhotoOnlyDuringRec = isVideoRecording &&
                        (mode == CameraFlashMode.AUTO || mode == CameraFlashMode.ON)

                    FlashPopupOptionRow(
                        mode = mode,
                        isSelected = isSelected,
                        isDimmed = isPhotoOnlyDuringRec,
                        subtitle = if (isPhotoOnlyDuringRec) "Photo only" else null,
                        onClick = {
                            onSelectMode(mode)
                            onExpandedChange(false)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FlashPopupOptionRow(
    mode: CameraFlashMode,
    isSelected: Boolean,
    isDimmed: Boolean,
    subtitle: String?,
    onClick: () -> Unit
) {
    val rowBg = if (isSelected) CtecsFlashBlueSoft else Color.Transparent
    val icon = when (mode) {
        CameraFlashMode.OFF -> Icons.Default.FlashOff
        CameraFlashMode.AUTO -> Icons.Default.FlashAuto
        CameraFlashMode.ON -> Icons.Default.FlashOn
        CameraFlashMode.TORCH -> Icons.Default.FlashlightOn
    }
    val iconTint = when {
        isDimmed -> Color.White.copy(alpha = 0.38f)
        isSelected && (mode == CameraFlashMode.ON || mode == CameraFlashMode.TORCH) -> HighlightYellow
        isSelected -> Color(0xFF93C5FD)
        mode == CameraFlashMode.OFF -> CtecsFlashOffGrey
        else -> Color.White.copy(alpha = 0.85f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(rowBg)
            .then(
                if (isSelected) {
                    Modifier.border(0.8.dp, CtecsFlashBlue.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .testTag("flash_option_${mode.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = mode.label,
                color = when {
                    isDimmed -> Color.White.copy(alpha = 0.45f)
                    isSelected -> Color.White
                    else -> Color.White.copy(alpha = 0.88f)
                },
                fontSize = 12.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.38f),
                    fontSize = 9.5.sp,
                    maxLines = 1
                )
            }
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected",
                tint = Color(0xFF60A5FA),
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

/**
 * Compact 4-option segmented selector for Camera Quick Settings so Quick Settings
 * stays 100% synchronized with the always-visible flashlight button.
 */
@Composable
fun FlashModeCompactSelectorRow(
    activeMode: CameraFlashMode,
    hasFlashUnit: Boolean,
    isVideoRecording: Boolean,
    textColor: Color,
    onSelectMode: (CameraFlashMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Camera Flashlight",
                color = textColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = if (!hasFlashUnit) "Unavailable" else activeMode.label,
                color = if (!hasFlashUnit) Color(0xFF94A3B8) else CtecsFlashBlue,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CameraFlashMode.entries.forEach { mode ->
                val selected = hasFlashUnit && activeMode == mode
                val disabledInRec = isVideoRecording && (mode == CameraFlashMode.AUTO || mode == CameraFlashMode.ON)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = when {
                        selected -> CtecsFlashBlue
                        else -> Color(0x18FFFFFF)
                    },
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = if (selected) CtecsFlashBlue else Color(0x3394A3B8)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelectMode(mode) }
                        .testTag("quick_settings_flash_${mode.name.lowercase()}")
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = when {
                                !hasFlashUnit -> textColor.copy(alpha = 0.35f)
                                selected -> Color.White
                                disabledInRec -> textColor.copy(alpha = 0.45f)
                                else -> textColor.copy(alpha = 0.85f)
                            },
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
