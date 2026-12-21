package com.example.ui.tools

import android.app.Activity
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.Chainage
import com.example.model.ChainageAlarmAlertMode
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSideFilter
import com.example.model.ChainageAlarmSoundSource
import com.example.navigation.ChainageAlarmEngine
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.ChainageAlarmSoundManager
import com.example.ui.theme.CtecsTheme
import java.util.UUID
import kotlin.math.roundToInt

private val EditorSurfaceBg = Color(0xFF10151F)
private val EditorInputBg = Color(0xFF0A0E16)
private val EditorDivider = Color(0x16FFFFFF)
private val EditorBorder = Color(0x22FFFFFF)
private val EditorMuted = Color(0xFF94A3B8)

internal data class ChainageAlarmDraftResult(
    val alarm: ChainageAlarmItem,
    val alertMode: ChainageAlarmAlertMode,
    val soundSource: ChainageAlarmSoundSource,
    val soundUri: String,
    val soundTitle: String,
    val volumePercent: Int,
    val vibrateEnabled: Boolean,
    val alertDistanceMetres: Int,
    val backgroundMonitoringEnabled: Boolean
)

/**
 * Ultra-compact expandable configuration panel reused for both Add and Edit flows.
 * Only one instance is ever expanded inside ChainageAlarmScreen at a time.
 */
@Composable
internal fun ChainageAlarmInlineEditor(
    initialAlarm: ChainageAlarmItem?,
    currentSettings: ChainageAlarmSettings,
    suggestedChainageMetres: Long?,
    externalErrorMessage: String? = null,
    onRequestBackgroundMonitoring: (Boolean, (Boolean) -> Unit) -> Unit,
    onCancel: () -> Unit,
    onSave: (ChainageAlarmDraftResult) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val isPreviewPlaying by ChainageAlarmSoundManager.isPreviewPlaying.collectAsStateWithLifecycle()

    val seedDistance = remember(initialAlarm?.id, currentSettings.defaultAnnouncementDistanceMetres) {
        val alarmPrimary = initialAlarm?.normalizedStagesDescending?.firstOrNull { it > 0 }
        (alarmPrimary ?: currentSettings.defaultAnnouncementDistanceMetres).coerceIn(50, 10_000)
    }

    var chainageInput by remember(initialAlarm?.id) {
        mutableStateOf(
            initialAlarm?.formattedTargetChainage
                ?: suggestedChainageMetres?.takeIf { it >= 0L }?.let { Chainage(it).format() }
                ?: ""
        )
    }
    var labelInput by remember(initialAlarm?.id) { mutableStateOf(initialAlarm?.label.orEmpty()) }
    var sideFilter by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.sideFilter ?: ChainageAlarmSideFilter.ANY)
    }
    var directionFilter by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.directionFilter ?: ChainageAlarmDirectionFilter.ANY)
    }
    var alertMode by remember(initialAlarm?.id) { mutableStateOf(currentSettings.alertMode) }
    var soundSource by remember(initialAlarm?.id) { mutableStateOf(currentSettings.soundSource) }
    var soundUri by remember(initialAlarm?.id) { mutableStateOf(currentSettings.soundUri) }
    var soundTitle by remember(initialAlarm?.id) { mutableStateOf(currentSettings.soundTitle) }
    var volumePercent by remember(initialAlarm?.id) { mutableIntStateOf(currentSettings.volumePercent) }
    var vibrateEnabled by remember(initialAlarm?.id) { mutableStateOf(currentSettings.vibrateEnabled) }
    var alertDistanceMetres by remember(initialAlarm?.id) { mutableIntStateOf(seedDistance) }
    var showCustomDistanceInput by remember(initialAlarm?.id) {
        mutableStateOf(seedDistance !in ChainageAlarmItem.ANNOUNCEMENT_PRESET_DISTANCES_METRES)
    }
    var customDistanceInput by remember(initialAlarm?.id) {
        mutableStateOf(if (showCustomDistanceInput) seedDistance.toString() else "")
    }
    val hasMonitoringPermissions = remember(context) {
        com.example.navigation.KmStoneMonitoringForegroundService.hasLocationPermission(context) &&
            com.example.navigation.KmStoneMonitoringForegroundService.hasNotificationPermission(context)
    }
    var backgroundMonitoring by remember(initialAlarm?.id) {
        mutableStateOf(
            if (initialAlarm == null) {
                currentSettings.backgroundMonitoringEnabled || hasMonitoringPermissions
            } else {
                currentSettings.backgroundMonitoringEnabled
            }
        )
    }
    var showSoundDropdown by remember { mutableStateOf(false) }
    var pendingToneSource by remember { mutableStateOf<ChainageAlarmSoundSource?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val visibleErrorMessage = errorMessage ?: externalErrorMessage

    DisposableEffect(Unit) {
        onDispose { ChainageAlarmSoundManager.stopPlayback() }
    }

    val draftSettingsSnapshot = remember(
        currentSettings,
        alertMode,
        soundSource,
        soundUri,
        soundTitle,
        volumePercent,
        vibrateEnabled,
        alertDistanceMetres,
        backgroundMonitoring
    ) {
        currentSettings.copy(
            alertMode = alertMode,
            soundSource = soundSource,
            soundUri = soundUri,
            soundTitle = soundTitle,
            volumePercent = volumePercent,
            vibrateEnabled = vibrateEnabled,
            defaultAnnouncementDistanceMetres = alertDistanceMetres,
            backgroundMonitoringEnabled = backgroundMonitoring
        )
    }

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
            soundSource = ChainageAlarmSoundSource.SILENT
            soundUri = ""
            soundTitle = "Silent"
        } else {
            soundSource = source
            soundUri = pickedUri.toString()
            soundTitle = ChainageAlarmSoundManager.resolveUriDisplayTitle(
                context = context,
                uri = pickedUri,
                fallback = source.label
            )
        }
    }

    val customAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ChainageAlarmSoundManager.persistCustomAudioPermission(context, uri)
        soundSource = ChainageAlarmSoundSource.CUSTOM_AUDIO
        soundUri = uri.toString()
        soundTitle = ChainageAlarmSoundManager.resolveUriDisplayTitle(
            context = context,
            uri = uri,
            fallback = "Custom Audio"
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = EditorSurfaceBg,
        border = BorderStroke(1.dp, EditorBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("chainage_alarm_editor_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Chainage & optional label
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = chainageInput,
                    onValueChange = {
                        chainageInput = it
                        errorMessage = null
                    },
                    label = { Text("Chainage", fontSize = 11.sp) },
                    placeholder = { Text("145+000", fontSize = 12.sp, color = Color(0xFF475569)) },
                    singleLine = true,
                    isError = visibleErrorMessage != null,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 13.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = EditorBorder,
                        focusedContainerColor = EditorInputBg,
                        unfocusedContainerColor = EditorInputBg
                    ),
                    modifier = Modifier
                        .weight(1.1f)
                        .testTag("chainage_alarm_target_input")
                )
                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = { Text("Label", fontSize = 11.sp) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.5.sp,
                        color = Color.White
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = EditorBorder,
                        focusedContainerColor = EditorInputBg,
                        unfocusedContainerColor = EditorInputBg
                    ),
                    modifier = Modifier
                        .weight(0.9f)
                        .testTag("chainage_alarm_label_input")
                )
            }
            if (visibleErrorMessage != null) {
                Text(
                    text = visibleErrorMessage,
                    color = c.error,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .testTag("chainage_alarm_error_text")
                )
            }

            // Row 2: Side (LHS | RHS | Both)
            CompactLabeledSegmentRow(label = "Side") {
                ChainageAlarmSideFilter.entries.forEach { option ->
                    CompactSegmentPill(
                        label = when (option) {
                            ChainageAlarmSideFilter.LHS -> "LHS"
                            ChainageAlarmSideFilter.RHS -> "RHS"
                            ChainageAlarmSideFilter.ANY -> "Both"
                        },
                        selected = sideFilter == option,
                        accent = c.accent,
                        onClick = { sideFilter = option },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chainage_alarm_side_${option.storageKey}")
                    )
                }
            }

            // Row 3: Direction (FWD | REV | Both)
            CompactLabeledSegmentRow(label = "Dir") {
                ChainageAlarmDirectionFilter.entries.forEach { option ->
                    CompactSegmentPill(
                        label = when (option) {
                            ChainageAlarmDirectionFilter.FWD -> "FWD"
                            ChainageAlarmDirectionFilter.REV -> "REV"
                            ChainageAlarmDirectionFilter.ANY -> "Both"
                        },
                        selected = directionFilter == option,
                        accent = c.accent,
                        onClick = { directionFilter = option },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chainage_alarm_dir_${option.storageKey}")
                    )
                }
            }

            // Row 4: Alert Mode (Sound | Voice | Both)
            CompactLabeledSegmentRow(label = "Alert") {
                ChainageAlarmAlertMode.entries.forEach { mode ->
                    CompactSegmentPill(
                        label = when (mode) {
                            ChainageAlarmAlertMode.SOUND_ONLY -> "Sound"
                            ChainageAlarmAlertMode.VOICE_ONLY -> "Voice"
                            ChainageAlarmAlertMode.SOUND_AND_VOICE -> "Both"
                        },
                        selected = alertMode == mode,
                        accent = c.accent,
                        onClick = { alertMode = mode },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chainage_alarm_mode_${mode.storageKey}")
                    )
                }
            }

            // Row 5: Alert Distance presets (100 m, 250 m, 500 m, 1 km, 2 km, Custom)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Distance",
                    color = EditorMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    ChainageAlarmItem.ANNOUNCEMENT_PRESET_DISTANCES_METRES.forEach { dist ->
                        val selected = !showCustomDistanceInput && alertDistanceMetres == dist
                        CompactChoiceChip(
                            label = ChainageAlarmItem.formatStageLabel(dist),
                            selected = selected,
                            accent = c.accent,
                            onClick = {
                                showCustomDistanceInput = false
                                alertDistanceMetres = dist
                            },
                            modifier = Modifier.testTag("alarm_distance_preset_$dist")
                        )
                    }
                    CompactChoiceChip(
                        label = "Custom",
                        selected = showCustomDistanceInput,
                        accent = c.accent,
                        onClick = {
                            showCustomDistanceInput = true
                            if (customDistanceInput.isBlank()) {
                                customDistanceInput = alertDistanceMetres.toString()
                            }
                        },
                        modifier = Modifier.testTag("alarm_distance_preset_custom")
                    )
                }
                AnimatedVisibility(
                    visible = showCustomDistanceInput,
                    enter = expandVertically(tween(150)) + fadeIn(tween(120)),
                    exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
                ) {
                    OutlinedTextField(
                        value = customDistanceInput,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(5)
                            customDistanceInput = digits
                            digits.toIntOrNull()?.takeIf { it in 50..10_000 }?.let {
                                alertDistanceMetres = it
                            }
                        },
                        label = { Text("Metres (50–10000)", fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = c.accent,
                            unfocusedBorderColor = EditorBorder,
                            focusedContainerColor = EditorInputBg,
                            unfocusedContainerColor = EditorInputBg
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .testTag("chainage_alarm_custom_distance_input")
                    )
                }
            }

            HorizontalDivider(color = EditorDivider)

            // Row 6: Sound dropdown + preview + custom audio
            AnimatedVisibility(
                visible = alertMode.playsSound,
                enter = expandVertically(tween(160)) + fadeIn(tween(120)),
                exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = EditorInputBg,
                                border = BorderStroke(1.dp, EditorBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable { showSoundDropdown = true }
                                    .testTag("chainage_alarm_sound_dropdown")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = draftSettingsSnapshot.resolvedSoundDisplayName,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "Select sound",
                                        tint = EditorMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showSoundDropdown,
                                onDismissRequest = { showSoundDropdown = false }
                            ) {
                                SoundDropdownItem("Default System Alarm", "chainage_alarm_sound_default") {
                                    showSoundDropdown = false
                                    ChainageAlarmSoundManager.stopPlayback()
                                    soundSource = ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM
                                    soundUri = ""
                                    soundTitle = "Default System Alarm"
                                }
                                SoundDropdownItem("Device Alarm Tones", "chainage_alarm_sound_device_alarm") {
                                    showSoundDropdown = false
                                    ChainageAlarmSoundManager.stopPlayback()
                                    pendingToneSource = ChainageAlarmSoundSource.DEVICE_ALARM
                                    try {
                                        ringtonePickerLauncher.launch(
                                            ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                                source = ChainageAlarmSoundSource.DEVICE_ALARM,
                                                existingUriString = soundUri
                                            )
                                        )
                                    } catch (e: Exception) {
                                        android.util.Log.w("ChainageAlarmEditor", "Ringtone picker unavailable", e)
                                        pendingToneSource = null
                                        errorMessage = "Device alarm tone picker unavailable"
                                    }
                                }
                                SoundDropdownItem("Notification Tones", "chainage_alarm_sound_notification") {
                                    showSoundDropdown = false
                                    ChainageAlarmSoundManager.stopPlayback()
                                    pendingToneSource = ChainageAlarmSoundSource.NOTIFICATION_TONE
                                    try {
                                        ringtonePickerLauncher.launch(
                                            ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                                source = ChainageAlarmSoundSource.NOTIFICATION_TONE,
                                                existingUriString = soundUri
                                            )
                                        )
                                    } catch (e: Exception) {
                                        android.util.Log.w("ChainageAlarmEditor", "Notification tone picker unavailable", e)
                                        pendingToneSource = null
                                        errorMessage = "Notification tone picker unavailable"
                                    }
                                }
                                SoundDropdownItem("Ringtones", "chainage_alarm_sound_ringtone") {
                                    showSoundDropdown = false
                                    ChainageAlarmSoundManager.stopPlayback()
                                    pendingToneSource = ChainageAlarmSoundSource.RINGTONE
                                    try {
                                        ringtonePickerLauncher.launch(
                                            ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                                source = ChainageAlarmSoundSource.RINGTONE,
                                                existingUriString = soundUri
                                            )
                                        )
                                    } catch (e: Exception) {
                                        android.util.Log.w("ChainageAlarmEditor", "Ringtone picker unavailable", e)
                                        pendingToneSource = null
                                        errorMessage = "Ringtone picker unavailable"
                                    }
                                }
                                SoundDropdownItem("Custom Audio…", "chainage_alarm_sound_custom") {
                                    showSoundDropdown = false
                                    ChainageAlarmSoundManager.stopPlayback()
                                    try {
                                        customAudioLauncher.launch(arrayOf("audio/*"))
                                    } catch (e: Exception) {
                                        android.util.Log.w("ChainageAlarmEditor", "Audio document picker unavailable", e)
                                        errorMessage = "Audio file picker unavailable on this device"
                                    }
                                }
                                SoundDropdownItem("Silent", "chainage_alarm_sound_silent") {
                                    showSoundDropdown = false
                                    ChainageAlarmSoundManager.stopPlayback()
                                    soundSource = ChainageAlarmSoundSource.SILENT
                                    soundUri = ""
                                    soundTitle = "Silent"
                                }
                            }
                        }

                        IconButton(
                            enabled = soundSource != ChainageAlarmSoundSource.SILENT,
                            onClick = {
                                if (isPreviewPlaying) {
                                    ChainageAlarmSoundManager.stopPlayback()
                                } else {
                                    ChainageAlarmSoundManager.playAlarmSound(
                                        context = context,
                                        settings = draftSettingsSnapshot,
                                        isPreview = true
                                    )
                                }
                            },
                            modifier = Modifier.testTag("chainage_alarm_sound_preview_button")
                        ) {
                            Icon(
                                imageVector = if (isPreviewPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = if (isPreviewPlaying) "Stop preview" else "Preview sound",
                                tint = if (soundSource == ChainageAlarmSoundSource.SILENT) Color(0xFF475569) else c.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Compact volume slider + vibrate switch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Vol $volumePercent%",
                            color = EditorMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.width(52.dp)
                        )
                        Slider(
                            value = volumePercent.toFloat(),
                            onValueChange = { volumePercent = it.roundToInt().coerceIn(10, 100) },
                            valueRange = 10f..100f,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 36.dp)
                        )
                        Text("Vibrate", color = EditorMuted, fontSize = 11.sp)
                        Switch(
                            checked = vibrateEnabled,
                            onCheckedChange = { vibrateEnabled = it },
                            modifier = Modifier
                                .scale(0.76f)
                                .testTag("chainage_alarm_vibrate_switch")
                        )
                    }
                }
            }

            // Row 7: Voice preview control
            AnimatedVisibility(
                visible = alertMode.speaksVoice,
                enter = expandVertically(tween(160)) + fadeIn(tween(120)),
                exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Voice",
                        color = EditorMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    TextButton(
                        onClick = {
                            val targetText = parseForgivingChainage(chainageInput)?.format()
                                ?: initialAlarm?.formattedTargetChainage
                                ?: "145+000"
                            val speech = ChainageAlarmEngine.formatVoiceAnnouncement(
                                targetFormatted = targetText,
                                stageMetres = alertDistanceMetres,
                                isArrival = false
                            )
                            ChainageAlarmFeedbackManager.speakAnnouncement(context, speech)
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chainage_alarm_voice_preview_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = "Preview voice",
                            tint = c.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Preview Voice", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Row 8: Background monitoring toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Background Monitoring",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Switch(
                    checked = backgroundMonitoring,
                    onCheckedChange = { desired ->
                        if (!desired) {
                            backgroundMonitoring = false
                        } else {
                            onRequestBackgroundMonitoring(true) { granted ->
                                backgroundMonitoring = granted
                            }
                        }
                    },
                    modifier = Modifier
                        .scale(0.8f)
                        .testTag("chainage_alarm_background_switch")
                )
            }

            HorizontalDivider(color = EditorDivider)

            // Bottom Actions: Save | Cancel
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        try {
                            val parsed = parseForgivingChainage(chainageInput)
                            if (parsed == null) {
                                errorMessage = "Invalid chainage (e.g. 145+000)"
                                return@Button
                            }
                            val effectiveDistance = if (showCustomDistanceInput) {
                                val parsedDist = customDistanceInput.trim().toIntOrNull()
                                if (parsedDist == null || parsedDist !in 50..10_000) {
                                    errorMessage = "Distance must be 50–10000 m"
                                    return@Button
                                }
                                parsedDist
                            } else {
                                alertDistanceMetres.coerceIn(50, 10_000)
                            }
                            alertDistanceMetres = effectiveDistance
                            errorMessage = null
                            val stages = listOf(effectiveDistance, 0).distinct().sortedDescending()
                            val alarm = ChainageAlarmItem(
                                id = initialAlarm?.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                                label = labelInput.trim(),
                                targetChainageMetres = parsed.metres,
                                sideFilter = sideFilter,
                                directionFilter = directionFilter,
                                stageDistancesMetres = stages,
                                enabled = initialAlarm?.enabled ?: true,
                                rearmDistanceMetres = initialAlarm?.rearmDistanceMetres
                                    ?: ChainageAlarmItem.DEFAULT_REARM_DISTANCE_METRES,
                                createdAtMs = initialAlarm?.createdAtMs ?: System.currentTimeMillis()
                            )
                            ChainageAlarmSoundManager.stopPlayback()
                            onSave(
                                ChainageAlarmDraftResult(
                                    alarm = alarm,
                                    alertMode = alertMode,
                                    soundSource = soundSource,
                                    soundUri = soundUri,
                                    soundTitle = soundTitle,
                                    volumePercent = volumePercent.coerceIn(10, 100),
                                    vibrateEnabled = vibrateEnabled,
                                    alertDistanceMetres = effectiveDistance,
                                    backgroundMonitoringEnabled = backgroundMonitoring
                                )
                            )
                        } catch (t: Throwable) {
                            android.util.Log.e("ChainageAlarmEditor", "Failed saving alarm from inline editor", t)
                            errorMessage = "Could not save alarm. Please check inputs."
                        }
                    },
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("chainage_alarm_save_button")
                ) {
                    Text("Save", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }

                TextButton(
                    onClick = {
                        ChainageAlarmSoundManager.stopPlayback()
                        onCancel()
                    },
                    modifier = Modifier
                        .weight(0.75f)
                        .heightIn(min = 48.dp)
                        .testTag("chainage_alarm_cancel_button")
                ) {
                    Text("Cancel", color = EditorMuted, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun SoundDropdownItem(
    title: String,
    testTag: String,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(title, fontSize = 12.5.sp) },
        onClick = onClick,
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun CompactLabeledSegmentRow(
    label: String,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = EditorMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(34.dp)
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(9.dp))
                .background(EditorInputBg)
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = content
        )
    }
}

@Composable
private fun CompactSegmentPill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.22f) else Color.Transparent,
        animationSpec = tween(140),
        label = "seg_bg"
    )
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else EditorMuted,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun CompactChoiceChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) accent.copy(alpha = 0.2f) else EditorInputBg,
        border = BorderStroke(1.dp, if (selected) accent else EditorBorder),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFFCBD5E1),
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
