package com.example.ui.camera

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.CaptureMode

private val MinimalShutterWhite = Color(0xFFFFFFFF)
private val MinimalShutterDarkInk = Color(0xFF0E131D)
private val MinimalVideoCrimson = Color(0xFFEF4444)
private val MinimalVideoDarkFill = Color(0x880B0E14)

/**
 * Tiny, elegant, minimalist Photo Shutter control.
 * Keeps a comfortable 52.dp touch target around a crisp 44.dp circular visual control,
 * with hairline outer ring, zero shadows/clutter, and subtle spring press feedback.
 */
@Composable
fun MinimalistPhotoShutterButton(
    isPhotoPrimary: Boolean,
    isCapturing: Boolean,
    enabled: Boolean,
    externalScale: Float,
    iconRotationDegrees: Float,
    testTagName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    touchTargetSize: Dp = 52.dp,
    visualSize: Dp = 44.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "minimal_shutter_press_scale"
    )
    val combinedScale = externalScale * pressScale

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTagName),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer {
                    scaleX = combinedScale
                    scaleY = combinedScale
                }
                .clip(CircleShape)
                .border(
                    width = 1.4.dp,
                    color = if (isPhotoPrimary) {
                        MinimalShutterWhite.copy(alpha = 0.92f)
                    } else {
                        MinimalVideoCrimson.copy(alpha = 0.92f)
                    },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            val innerSize = visualSize - 8.dp
            Box(
                modifier = Modifier
                    .size(innerSize)
                    .clip(CircleShape)
                    .background(
                        when {
                            !isPhotoPrimary -> MinimalVideoCrimson
                            isCapturing -> MinimalShutterWhite.copy(alpha = 0.78f)
                            else -> MinimalShutterWhite
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    !isPhotoPrimary -> {
                        // Crisp inner dot distinguishing video mode
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.92f))
                        )
                    }
                    isCapturing -> {
                        CircularProgressIndicator(
                            color = MinimalShutterDarkInk,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 1.8.dp
                        )
                    }
                    else -> {
                        // Ultra-minimal clean center micro-ring
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .graphicsLayer { rotationZ = -iconRotationDegrees }
                                .clip(CircleShape)
                                .border(1.1.dp, MinimalShutterDarkInk.copy(alpha = 0.28f), CircleShape)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Tiny, elegant, minimalist Video Record button clearly differentiated from Photo Shutter.
 * Keeps a comfortable 48.dp touch target around a clean 36.dp circular control with a crisp crimson dot.
 */
@Composable
fun MinimalistVideoRecordButton(
    isVideoModeActive: Boolean,
    enabled: Boolean,
    testTagName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    touchTargetSize: Dp = 48.dp,
    visualSize: Dp = 36.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "minimal_video_press_scale"
    )

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTagName),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(CircleShape)
                .background(
                    if (isVideoModeActive) {
                        MinimalVideoCrimson.copy(alpha = 0.22f)
                    } else {
                        MinimalVideoDarkFill
                    }
                )
                .border(
                    width = 1.2.dp,
                    color = if (isVideoModeActive) {
                        MinimalVideoCrimson
                    } else {
                        MinimalShutterWhite.copy(alpha = 0.72f)
                    },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(MinimalVideoCrimson)
            )
        }
    }
}

/**
 * Tiny, minimalist Stop Video button while recording is active.
 * Keeps a comfortable 52.dp touch target around a crisp 44.dp circle with rounded stop square.
 */
@Composable
fun MinimalistStopVideoButton(
    testTagName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryTestTagName: String? = null,
    touchTargetSize: Dp = 52.dp,
    visualSize: Dp = 44.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "minimal_stop_press_scale"
    )

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTagName),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(CircleShape)
                .background(MinimalVideoCrimson.copy(alpha = 0.16f))
                .border(1.4.dp, MinimalVideoCrimson, CircleShape)
                .then(if (secondaryTestTagName != null) Modifier.testTag(secondaryTestTagName) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(3.5.dp))
                    .background(MinimalVideoCrimson)
            )
        }
    }
}

/**
 * Tiny, minimalist Quick Photo Capture button while video recording is active.
 */
@Composable
fun MinimalistQuickPhotoButton(
    enabled: Boolean,
    externalScale: Float,
    iconRotationDegrees: Float,
    testTagName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryTestTagName: String? = null,
    touchTargetSize: Dp = 44.dp,
    visualSize: Dp = 36.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "minimal_quick_photo_press_scale"
    )
    val combinedScale = externalScale * pressScale

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTagName),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer {
                    scaleX = combinedScale
                    scaleY = combinedScale
                }
                .clip(CircleShape)
                .background(MinimalVideoDarkFill)
                .border(1.2.dp, MinimalShutterWhite.copy(alpha = 0.82f), CircleShape)
                .then(if (secondaryTestTagName != null) Modifier.testTag(secondaryTestTagName) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.CameraAlt,
                contentDescription = "Quick Photo Capture",
                tint = MinimalShutterWhite,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = iconRotationDegrees }
            )
        }
    }
}

private val MinimalScanCyan = Color(0xFF60A5FA)
private val MinimalScanFill = Color(0xCC0B182E)
private val MinimalScanIconTint = Color(0xFF93C5FD)

/**
 * Primary circular Document & Book Scanner action button shown exclusively when [CaptureMode.SCAN] is active.
 */
@Composable
fun MinimalistScanActionButton(
    enabled: Boolean,
    iconRotationDegrees: Float,
    testTagName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    touchTargetSize: Dp = 52.dp,
    visualSize: Dp = 44.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "minimal_scan_press_scale"
    )

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTagName),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    rotationZ = -iconRotationDegrees
                }
                .clip(CircleShape)
                .background(MinimalScanFill)
                .border(1.4.dp, MinimalScanCyan.copy(alpha = 0.9f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.DocumentScanner,
                contentDescription = "Document & Book Scanner",
                tint = MinimalScanIconTint,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Clean glass mode selector pill shared by Portrait & Landscape expanded controls:
 * `PHOTO | VIDEO | SCAN`.
 */
@Composable
fun CameraCaptureModeSelectorPill(
    selectedMode: CaptureMode,
    onSelectMode: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onDisabledClick: (() -> Unit)? = null
) {
    val activeYellow = Color(0xFFFFB52E)
    val activeRed = Color(0xFFFF5263)
    val activeBlue = Color(0xFF60A5FA)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0x99101726),
        modifier = modifier.testTag("capture_mode_selector")
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val options = listOf(
                Triple(CaptureMode.PHOTO, "PHOTO", "mode_selector_photo"),
                Triple(CaptureMode.VIDEO, "VIDEO", "mode_selector_video"),
                Triple(CaptureMode.SCAN, "SCAN", "mode_selector_scan")
            )
            for ((mode, label, tag) in options) {
                val isSelected = selectedMode == mode
                val activeColor = when (mode) {
                    CaptureMode.PHOTO -> activeYellow
                    CaptureMode.VIDEO -> activeRed
                    CaptureMode.SCAN -> activeBlue
                }
                val bg = when {
                    !isSelected -> Color.Transparent
                    mode == CaptureMode.PHOTO -> Color(0x38FFB52E)
                    mode == CaptureMode.VIDEO -> Color(0x38FF5263)
                    else -> Color(0x3860A5FA)
                }
                val fg = when {
                    isSelected -> activeColor
                    enabled -> Color.White.copy(alpha = 0.82f)
                    else -> Color.White.copy(alpha = 0.42f)
                }
                val icon = when (mode) {
                    CaptureMode.PHOTO -> Icons.Default.CameraAlt
                    CaptureMode.VIDEO -> Icons.Default.Videocam
                    CaptureMode.SCAN -> Icons.Rounded.DocumentScanner
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(13.dp))
                        .background(bg)
                        .clickable {
                            if (enabled) {
                                onSelectMode(mode)
                            } else {
                                onDisabledClick?.invoke()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                        .testTag(tag)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(13.5.dp)
                        )
                        Text(
                            text = label,
                            color = fg,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

