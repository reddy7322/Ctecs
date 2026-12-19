package com.example.ui.camera

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.camera.CameraSoundManager
import com.example.camera.DeviceSoundItem
import com.example.model.CameraSettings
import com.example.ui.theme.HighlightYellow
import com.example.ui.theme.PrimaryBackground
import com.example.ui.theme.PrimaryText
import com.example.ui.theme.SecondaryBackground
import com.example.ui.theme.SecondaryText

enum class SoundCategoryKey {
    PHOTO_CAPTURE,
    VIDEO_START,
    VIDEO_STOP,
    FOCUS,
    UI_FEEDBACK
}

/**
 * Modern dialog for selecting device/system sounds for camera actions.
 */
@Composable
fun DeviceSoundsDialog(
    cameraSettings: CameraSettings,
    onUpdateCameraSettings: (CameraSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedCategory by remember { mutableStateOf<SoundCategoryKey?>(null) }
    var deviceSounds by remember { mutableStateOf<List<DeviceSoundItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        deviceSounds = CameraSoundManager.queryAvailableDeviceSounds(context)
    }

    DisposableEffect(Unit) {
        onDispose {
            CameraSoundManager.stopPreview()
        }
    }

    Dialog(
        onDismissRequest = {
            CameraSoundManager.stopPreview()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = SecondaryBackground,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 24.dp)
                .testTag("device_sounds_dialog")
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(HighlightYellow.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VolumeUp,
                                contentDescription = null,
                                tint = HighlightYellow,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "Device Sounds",
                                color = PrimaryText,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Select capture and feedback audio",
                                color = SecondaryText,
                                fontSize = 12.sp
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            CameraSoundManager.stopPreview()
                            onDismiss()
                        },
                        modifier = Modifier.size(32.dp).testTag("close_device_sounds_dialog")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = SecondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Divider(color = Color.White.copy(alpha = 0.08f))
                Spacer(modifier = Modifier.height(10.dp))

                // If a category picker is open, show sound selection list
                if (selectedCategory != null) {
                    val category = selectedCategory!!
                    val categoryName = when (category) {
                        SoundCategoryKey.PHOTO_CAPTURE -> "Photo Capture Sound"
                        SoundCategoryKey.VIDEO_START -> "Video Start Sound"
                        SoundCategoryKey.VIDEO_STOP -> "Video Stop Sound"
                        SoundCategoryKey.FOCUS -> "Focus Sound"
                        SoundCategoryKey.UI_FEEDBACK -> "Camera UI Feedback Sound"
                    }
                    val currentOption = when (category) {
                        SoundCategoryKey.PHOTO_CAPTURE -> cameraSettings.photoCaptureSoundOption
                        SoundCategoryKey.VIDEO_START -> cameraSettings.videoStartSoundOption
                        SoundCategoryKey.VIDEO_STOP -> cameraSettings.videoStopSoundOption
                        SoundCategoryKey.FOCUS -> cameraSettings.focusSoundOption
                        SoundCategoryKey.UI_FEEDBACK -> cameraSettings.uiFeedbackSoundOption
                    }
                    val currentUri = when (category) {
                        SoundCategoryKey.PHOTO_CAPTURE -> cameraSettings.photoCaptureSoundUri
                        SoundCategoryKey.VIDEO_START -> cameraSettings.videoStartSoundUri
                        SoundCategoryKey.VIDEO_STOP -> cameraSettings.videoStopSoundUri
                        SoundCategoryKey.FOCUS -> cameraSettings.focusSoundUri
                        SoundCategoryKey.UI_FEEDBACK -> cameraSettings.uiFeedbackSoundUri
                    }

                    Text(
                        text = "Select sound for $categoryName:",
                        color = HighlightYellow,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    val soundOptions = remember(deviceSounds, category) {
                        val list = mutableListOf<DeviceSoundItem>()
                        val defaultTitle = when (category) {
                            SoundCategoryKey.PHOTO_CAPTURE -> "System Shutter (Default)"
                            SoundCategoryKey.VIDEO_START -> "System Record Start (Default)"
                            SoundCategoryKey.VIDEO_STOP -> "System Record Stop (Default)"
                            SoundCategoryKey.FOCUS -> "System Focus Chime (Default)"
                            SoundCategoryKey.UI_FEEDBACK -> "System Key Click (Default)"
                        }
                        list.add(DeviceSoundItem(title = defaultTitle, uriString = "", isDefault = true))
                        list.add(DeviceSoundItem(title = "None (Mute)", uriString = "", isNone = true))
                        list.addAll(deviceSounds)
                        list
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .testTag("sound_picker_list")
                    ) {
                        items(soundOptions) { item ->
                            val isSelected = when {
                                item.isDefault -> currentOption.equals("Default", ignoreCase = true)
                                item.isNone -> currentOption.equals("None", ignoreCase = true)
                                else -> currentUri == item.uriString
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val newOption = when {
                                            item.isDefault -> "Default"
                                            item.isNone -> "None"
                                            else -> "Custom"
                                        }
                                        val newUri = if (item.isDefault || item.isNone) "" else item.uriString
                                        val newTitle = item.title

                                        val updated = when (category) {
                                            SoundCategoryKey.PHOTO_CAPTURE -> cameraSettings.copy(
                                                photoCaptureSoundOption = newOption,
                                                photoCaptureSoundUri = newUri,
                                                photoCaptureSoundTitle = newTitle
                                            )
                                            SoundCategoryKey.VIDEO_START -> cameraSettings.copy(
                                                videoStartSoundOption = newOption,
                                                videoStartSoundUri = newUri,
                                                videoStartSoundTitle = newTitle
                                            )
                                            SoundCategoryKey.VIDEO_STOP -> cameraSettings.copy(
                                                videoStopSoundOption = newOption,
                                                videoStopSoundUri = newUri,
                                                videoStopSoundTitle = newTitle
                                            )
                                            SoundCategoryKey.FOCUS -> cameraSettings.copy(
                                                focusSoundOption = newOption,
                                                focusSoundUri = newUri,
                                                focusSoundTitle = newTitle
                                            )
                                            SoundCategoryKey.UI_FEEDBACK -> cameraSettings.copy(
                                                uiFeedbackSoundOption = newOption,
                                                uiFeedbackSoundUri = newUri,
                                                uiFeedbackSoundTitle = newTitle
                                            )
                                        }
                                        onUpdateCameraSettings(updated)
                                        selectedCategory = null
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = null,
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = HighlightYellow,
                                            unselectedColor = SecondaryText
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = item.title,
                                        color = if (isSelected) PrimaryText else SecondaryText,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }

                                if (!item.isNone) {
                                    IconButton(
                                        onClick = {
                                            val catString = when (category) {
                                                SoundCategoryKey.PHOTO_CAPTURE -> "photo"
                                                SoundCategoryKey.VIDEO_START -> "video_start"
                                                SoundCategoryKey.VIDEO_STOP -> "video_stop"
                                                SoundCategoryKey.FOCUS -> "focus"
                                                SoundCategoryKey.UI_FEEDBACK -> "ui"
                                            }
                                            CameraSoundManager.previewSound(context, item, catString)
                                        },
                                        modifier = Modifier.size(32.dp).testTag("preview_sound_${item.title}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = "Preview sound",
                                            tint = HighlightYellow,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            CameraSoundManager.stopPreview()
                            selectedCategory = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("back_to_categories_button")
                    ) {
                        Text("Back to Categories", fontSize = 13.sp)
                    }
                } else {
                    // Category list
                    SoundCategoryItem(
                        title = "Photo Capture Sound",
                        selectedTitle = cameraSettings.photoCaptureSoundTitle,
                        isMuted = cameraSettings.photoCaptureSoundOption.equals("None", ignoreCase = true) || !cameraSettings.captureSound,
                        testTag = "category_photo_capture_sound",
                        onClick = { selectedCategory = SoundCategoryKey.PHOTO_CAPTURE }
                    )

                    SoundCategoryItem(
                        title = "Video Start Sound",
                        selectedTitle = cameraSettings.videoStartSoundTitle,
                        isMuted = cameraSettings.videoStartSoundOption.equals("None", ignoreCase = true),
                        testTag = "category_video_start_sound",
                        onClick = { selectedCategory = SoundCategoryKey.VIDEO_START }
                    )

                    SoundCategoryItem(
                        title = "Video Stop Sound",
                        selectedTitle = cameraSettings.videoStopSoundTitle,
                        isMuted = cameraSettings.videoStopSoundOption.equals("None", ignoreCase = true),
                        testTag = "category_video_stop_sound",
                        onClick = { selectedCategory = SoundCategoryKey.VIDEO_STOP }
                    )

                    SoundCategoryItem(
                        title = "Focus Sound (Optional)",
                        selectedTitle = cameraSettings.focusSoundTitle,
                        isMuted = cameraSettings.focusSoundOption.equals("None", ignoreCase = true),
                        testTag = "category_focus_sound",
                        onClick = { selectedCategory = SoundCategoryKey.FOCUS }
                    )

                    SoundCategoryItem(
                        title = "Camera UI Feedback (Optional)",
                        selectedTitle = cameraSettings.uiFeedbackSoundTitle,
                        isMuted = cameraSettings.uiFeedbackSoundOption.equals("None", ignoreCase = true),
                        testTag = "category_ui_feedback_sound",
                        onClick = { selectedCategory = SoundCategoryKey.UI_FEEDBACK }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                CameraSoundManager.stopPreview()
                                onUpdateCameraSettings(
                                    cameraSettings.copy(
                                        photoCaptureSoundOption = "Default",
                                        photoCaptureSoundUri = "",
                                        photoCaptureSoundTitle = "System Shutter",
                                        videoStartSoundOption = "Default",
                                        videoStartSoundUri = "",
                                        videoStartSoundTitle = "System Record Start",
                                        videoStopSoundOption = "Default",
                                        videoStopSoundUri = "",
                                        videoStopSoundTitle = "System Record Stop",
                                        focusSoundOption = "None",
                                        focusSoundUri = "",
                                        focusSoundTitle = "None",
                                        uiFeedbackSoundOption = "None",
                                        uiFeedbackSoundUri = "",
                                        uiFeedbackSoundTitle = "None"
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f).testTag("reset_device_sounds_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reset", fontSize = 13.sp)
                        }

                        Button(
                            onClick = {
                                CameraSoundManager.stopPreview()
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = HighlightYellow),
                            modifier = Modifier.weight(1f).testTag("save_device_sounds_button")
                        ) {
                            Text("Done", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundCategoryItem(
    title: String,
    selectedTitle: String,
    isMuted: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = PrimaryText,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = if (isMuted) "None / Muted" else selectedTitle,
                color = if (isMuted) SecondaryText.copy(alpha = 0.7f) else HighlightYellow,
                fontSize = 12.sp
            )
        }
        Icon(
            imageVector = if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
            contentDescription = null,
            tint = if (isMuted) SecondaryText.copy(alpha = 0.6f) else HighlightYellow,
            modifier = Modifier.size(18.dp)
        )
    }
}
