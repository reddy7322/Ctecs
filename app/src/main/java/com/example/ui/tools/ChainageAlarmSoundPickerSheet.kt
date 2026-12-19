package com.example.ui.tools

import android.app.Activity
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSoundSource
import com.example.navigation.ChainageAlarmSoundManager
import com.example.ui.theme.CtecsTheme
import kotlin.math.roundToInt

/**
 * Dark glass-inspired Alarm Sound Picker sheet supporting:
 * - Default System Alarm
 * - Device Alarm Tones (native RingtoneManager picker)
 * - Notification Tones (native RingtoneManager picker)
 * - Available Ringtones (native RingtoneManager picker)
 * - Custom Audio via SAF OpenDocument (audio MIME types, persistable URI permission, zero broad permissions)
 * - Silent
 * - Live Preview / Stop playback, vibration toggle, and volume slider
 */
@Composable
fun ChainageAlarmSoundPickerSheet(
    settings: ChainageAlarmSettings,
    onUpdateSettings: ((ChainageAlarmSettings) -> ChainageAlarmSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val isPreviewPlaying by ChainageAlarmSoundManager.isPreviewPlaying.collectAsStateWithLifecycle()

    var pendingToneSource by remember { mutableStateOf<ChainageAlarmSoundSource?>(null) }

    DisposableEffect(Unit) {
        onDispose { ChainageAlarmSoundManager.stopPlayback() }
    }

    // Native Android RingtoneManager picker (zero permissions required)
    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        val pickedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        val source = pendingToneSource ?: ChainageAlarmSoundSource.DEVICE_ALARM
        pendingToneSource = null
        if (pickedUri == null) {
            onUpdateSettings {
                it.copy(
                    soundSource = ChainageAlarmSoundSource.SILENT,
                    soundUri = "",
                    soundTitle = "Silent"
                )
            }
        } else {
            val title = ChainageAlarmSoundManager.resolveUriDisplayTitle(
                context = context,
                uri = pickedUri,
                fallback = source.label
            )
            onUpdateSettings {
                it.copy(
                    soundSource = source,
                    soundUri = pickedUri.toString(),
                    soundTitle = title
                )
            }
        }
    }

    // Zero-permission Storage Access Framework custom audio picker (MP3, WAV, OGG, etc.)
    val customAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ChainageAlarmSoundManager.persistCustomAudioPermission(context, uri)
        val title = ChainageAlarmSoundManager.resolveUriDisplayTitle(
            context = context,
            uri = uri,
            fallback = "Custom Audio"
        )
        onUpdateSettings {
            it.copy(
                soundSource = ChainageAlarmSoundSource.CUSTOM_AUDIO,
                soundUri = uri.toString(),
                soundTitle = title
            )
        }
    }

    val selectedSoundStatus = remember(settings.soundSource, settings.soundUri, settings.soundTitle) {
        ChainageAlarmSoundManager.resolveEffectiveAlarmSound(context, settings)
    }

    Dialog(
        onDismissRequest = {
            ChainageAlarmSoundManager.stopPlayback()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable {
                    ChainageAlarmSoundManager.stopPlayback()
                    onDismiss()
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = Color(0xFF111620),
                border = BorderStroke(1.dp, Color(0x28FFFFFF)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
                    .clickable(enabled = false) {}
                    .testTag("alarm_sound_picker_sheet")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Alarm Sound",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (selectedSoundStatus.usedFallback) {
                                    "File missing · Using ${selectedSoundStatus.displayTitle}"
                                } else {
                                    "Selected: ${settings.resolvedSoundDisplayName}"
                                },
                                color = if (selectedSoundStatus.usedFallback) c.warning else c.accent,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("alarm_sound_selected_subtitle")
                            )
                        }
                        IconButton(
                            onClick = {
                                ChainageAlarmSoundManager.stopPlayback()
                                onDismiss()
                            },
                            modifier = Modifier.testTag("alarm_sound_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close sound picker",
                                tint = Color(0xFF94A3B8)
                            )
                        }
                    }

                    // Sound Sources list
                    SoundSourceRow(
                        icon = Icons.Default.Alarm,
                        title = "Default System Alarm",
                        subtitle = "Follow device default alarm tone",
                        selected = settings.soundSource == ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM,
                        accent = c.accent,
                        onClick = {
                            ChainageAlarmSoundManager.stopPlayback()
                            onUpdateSettings {
                                it.copy(
                                    soundSource = ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM,
                                    soundUri = "",
                                    soundTitle = "Default System Alarm"
                                )
                            }
                        },
                        testTag = "alarm_sound_source_default"
                    )
                    SoundSourceRow(
                        icon = Icons.Default.Alarm,
                        title = "Device Alarm Tones",
                        subtitle = "Browse system alarm tones",
                        selected = settings.soundSource == ChainageAlarmSoundSource.DEVICE_ALARM,
                        accent = c.accent,
                        showChevron = true,
                        onClick = {
                            ChainageAlarmSoundManager.stopPlayback()
                            pendingToneSource = ChainageAlarmSoundSource.DEVICE_ALARM
                            ringtonePickerLauncher.launch(
                                ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                    source = ChainageAlarmSoundSource.DEVICE_ALARM,
                                    existingUriString = settings.soundUri
                                )
                            )
                        },
                        testTag = "alarm_sound_source_device_alarm"
                    )
                    SoundSourceRow(
                        icon = Icons.Default.Notifications,
                        title = "Notification Tones",
                        subtitle = "Pick a short alert chime",
                        selected = settings.soundSource == ChainageAlarmSoundSource.NOTIFICATION_TONE,
                        accent = c.accent,
                        showChevron = true,
                        onClick = {
                            ChainageAlarmSoundManager.stopPlayback()
                            pendingToneSource = ChainageAlarmSoundSource.NOTIFICATION_TONE
                            ringtonePickerLauncher.launch(
                                ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                    source = ChainageAlarmSoundSource.NOTIFICATION_TONE,
                                    existingUriString = settings.soundUri
                                )
                            )
                        },
                        testTag = "alarm_sound_source_notification"
                    )
                    SoundSourceRow(
                        icon = Icons.Default.MusicNote,
                        title = "Available Ringtones",
                        subtitle = "Browse device ringtones",
                        selected = settings.soundSource == ChainageAlarmSoundSource.RINGTONE,
                        accent = c.accent,
                        showChevron = true,
                        onClick = {
                            ChainageAlarmSoundManager.stopPlayback()
                            pendingToneSource = ChainageAlarmSoundSource.RINGTONE
                            ringtonePickerLauncher.launch(
                                ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                    source = ChainageAlarmSoundSource.RINGTONE,
                                    existingUriString = settings.soundUri
                                )
                            )
                        },
                        testTag = "alarm_sound_source_ringtone"
                    )
                    SoundSourceRow(
                        icon = Icons.Default.AudioFile,
                        title = "Custom Audio",
                        subtitle = "MP3, WAV, OGG via file picker",
                        selected = settings.soundSource == ChainageAlarmSoundSource.CUSTOM_AUDIO,
                        accent = c.accent,
                        showChevron = true,
                        onClick = {
                            ChainageAlarmSoundManager.stopPlayback()
                            customAudioLauncher.launch(arrayOf("audio/*"))
                        },
                        testTag = "alarm_sound_source_custom"
                    )
                    SoundSourceRow(
                        icon = Icons.Default.VolumeOff,
                        title = "Silent",
                        subtitle = "No tone (voice & vibration still follow settings)",
                        selected = settings.soundSource == ChainageAlarmSoundSource.SILENT,
                        accent = c.accent,
                        onClick = {
                            ChainageAlarmSoundManager.stopPlayback()
                            onUpdateSettings {
                                it.copy(
                                    soundSource = ChainageAlarmSoundSource.SILENT,
                                    soundUri = "",
                                    soundTitle = "Silent"
                                )
                            }
                        },
                        testTag = "alarm_sound_source_silent"
                    )

                    HorizontalDivider(color = Color(0xFF1F2633))

                    // Compact Volume + Vibration controls
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Vibration Alert",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Switch(
                            checked = settings.vibrateEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(vibrateEnabled = enabled) }
                            },
                            modifier = Modifier.testTag("chainage_alarm_vibrate_switch")
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Alarm Volume", color = Color(0xFF94A3B8), fontSize = 11.5.sp)
                            Text(
                                text = "${settings.volumePercent}%",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Slider(
                            value = settings.volumePercent.toFloat(),
                            onValueChange = { value ->
                                onUpdateSettings {
                                    it.copy(volumePercent = value.roundToInt().coerceIn(0, 100))
                                }
                            },
                            valueRange = 10f..100f
                        )
                    }

                    // Preview / Stop & Done actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            enabled = settings.soundSource != ChainageAlarmSoundSource.SILENT,
                            onClick = {
                                if (isPreviewPlaying) {
                                    ChainageAlarmSoundManager.stopPlayback()
                                } else {
                                    ChainageAlarmSoundManager.playAlarmSound(
                                        context = context,
                                        settings = settings,
                                        isPreview = true
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("alarm_sound_preview_button")
                        ) {
                            Icon(
                                imageVector = if (isPreviewPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = if (isPreviewPlaying) "Stop preview" else "Preview sound",
                                tint = if (settings.soundSource == ChainageAlarmSoundSource.SILENT) {
                                    Color(0xFF475569)
                                } else {
                                    Color.White
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isPreviewPlaying) "Stop" else "Preview",
                                color = if (settings.soundSource == ChainageAlarmSoundSource.SILENT) {
                                    Color(0xFF475569)
                                } else {
                                    Color.White
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Button(
                            onClick = {
                                ChainageAlarmSoundManager.stopPlayback()
                                onDismiss()
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("alarm_sound_done_button")
                        ) {
                            Text("Done", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun SoundSourceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    accent: Color,
    showChevron: Boolean = false,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = if (selected) accent.copy(alpha = 0.14f) else Color(0xFF171D28),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accent.copy(alpha = 0.7f) else Color(0x16FFFFFF)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .background(
                        if (selected) accent.copy(alpha = 0.22f) else Color(0xFF212938),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = if (selected) accent else Color(0xFF94A3B8),
                    modifier = Modifier.size(17.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Selected",
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            } else if (showChevron) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
