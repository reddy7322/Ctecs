package com.example.ui.tools

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSoundSource
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.ChainageAlarmSoundManager
import com.example.navigation.KmStoneMonitoringForegroundService
import com.example.ui.theme.CtecsTheme
import kotlin.math.roundToInt

/**
 * Compact centralized Global Alarm Settings popup.
 * All settings here apply globally to every active alarm without resetting individual alarm progress.
 * Chainage Alert Interval is STRICTLY distance-based (metres/km) — zero time-based options.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlobalChainageAlarmSettingsDialog(
    initialSettings: ChainageAlarmSettings,
    isMonitoringServiceRunning: Boolean,
    currentChainageText: String,
    sampleTargetText: String,
    globalVoiceSettings: com.example.model.GlobalVoiceSettings = com.example.voice.CtecsVoiceManager.settings.value,
    voiceEngineState: com.example.model.VoiceEngineState = com.example.voice.CtecsVoiceManager.engineState.value,
    onUpdateGlobalVoiceSettings: ((com.example.model.GlobalVoiceSettings) -> com.example.model.GlobalVoiceSettings) -> Unit = { transform ->
        com.example.voice.CtecsVoiceManager.applySettings(transform(com.example.voice.CtecsVoiceManager.settings.value))
    },
    onRetryVoiceEngine: () -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (
        alertIntervalMetres: Int,
        voiceEnabled: Boolean,
        soundSource: ChainageAlarmSoundSource,
        soundUri: String,
        soundTitle: String,
        volumePercent: Int,
        vibrateEnabled: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val isPreviewPlaying by ChainageAlarmSoundManager.isPreviewPlaying.collectAsStateWithLifecycle()
    var showVoiceTuner by remember { mutableStateOf(false) }

    var soundSource by remember { mutableStateOf(initialSettings.soundSource) }
    var soundUri by remember { mutableStateOf(initialSettings.soundUri) }
    var soundTitle by remember { mutableStateOf(initialSettings.soundTitle) }
    var soundMenuExpanded by remember { mutableStateOf(false) }

    var voiceEnabled by remember { mutableStateOf(initialSettings.voiceEnabled) }
    var volumePercent by remember { mutableFloatStateOf(initialSettings.volumePercent.toFloat()) }
    var vibrateEnabled by remember { mutableStateOf(initialSettings.vibrateEnabled) }

    val initialInterval = initialSettings.effectiveAlertIntervalMetres
    val isPresetInitial = initialInterval in ChainageAlarmSettings.ALERT_INTERVAL_PRESETS_METRES
    var selectedPresetMetres by remember { mutableIntStateOf(if (isPresetInitial) initialInterval else -1) }
    var customIntervalText by remember { mutableStateOf(if (isPresetInitial) "" else initialInterval.toString()) }
    var intervalError by remember { mutableStateOf<String?>(null) }

    var pendingToneSource by remember { mutableStateOf<ChainageAlarmSoundSource?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            ChainageAlarmFeedbackManager.stopActiveAlertPlayback()
        }
    }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val src = pendingToneSource
        pendingToneSource = null
        if (result.resultCode == Activity.RESULT_OK && src != null) {
            @Suppress("DEPRECATION")
            val pickedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            if (pickedUri == null) {
                soundSource = ChainageAlarmSoundSource.SILENT
                soundUri = ""
                soundTitle = "Silent"
            } else {
                soundSource = src
                soundUri = pickedUri.toString()
                soundTitle = ChainageAlarmSoundManager.resolveUriDisplayTitle(context, pickedUri, src.label)
            }
        }
    }

    val customAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ChainageAlarmSoundManager.persistCustomAudioPermission(context, uri)
            soundSource = ChainageAlarmSoundSource.CUSTOM_AUDIO
            soundUri = uri.toString()
            soundTitle = ChainageAlarmSoundManager.resolveUriDisplayTitle(context, uri, "Custom Audio")
        }
    }

    val draftPreviewSettings = remember(soundSource, soundUri, soundTitle, volumePercent, vibrateEnabled, voiceEnabled) {
        initialSettings.withGlobalSettings(
            alertIntervalMetres = initialInterval,
            voiceEnabled = voiceEnabled,
            soundSource = soundSource,
            soundUri = soundUri,
            soundTitle = soundTitle,
            volumePercent = volumePercent.roundToInt(),
            vibrateEnabled = vibrateEnabled
        )
    }

    val displaySoundLabel = when (soundSource) {
        ChainageAlarmSoundSource.SILENT -> "Silent"
        ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM -> soundTitle.ifBlank { "Default System Alarm" }
        else -> soundTitle.ifBlank { soundSource.label }
    }

    val hasLocPerm = KmStoneMonitoringForegroundService.hasLocationPermission(context)
    val hasBgLocPerm = KmStoneMonitoringForegroundService.hasBackgroundLocationPermission(context)
    val hasNotifPerm = KmStoneMonitoringForegroundService.hasNotificationPermission(context)
    val batteryUnrestricted = KmStoneMonitoringForegroundService.isBatteryOptimizationIgnored(context)

    val toggleSoundPreview: () -> Unit = {
        if (isPreviewPlaying) {
            ChainageAlarmSoundManager.stopPlayback()
        } else if (soundSource != ChainageAlarmSoundSource.SILENT) {
            val played = ChainageAlarmSoundManager.playAlarmSound(
                context = context,
                settings = draftPreviewSettings,
                isPreview = true
            )
            if (!played) {
                com.example.navigation.KmStoneAlertFeedbackManager.triggerAlertSound(
                    context = context,
                    soundOption = initialSettings.soundOption,
                    customSoundUri = "",
                    volumePercent = volumePercent.roundToInt(),
                    bypassSilentCheckForPreview = true
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .testTag("global_alarm_settings_dialog"),
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Text(
                    text = "GLOBAL ALARM SETTINGS",
                    color = c.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Applied to all active alarms",
                    color = c.textSecondary,
                    fontSize = 12.sp
                )

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = c.subtleSeparator)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Spacer(modifier = Modifier.height(2.dp))

                    // A. Alarm Sound
                    Column {
                        Text(
                            text = "Alarm Sound",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable { soundMenuExpanded = true }
                                        .testTag("global_sound_dropdown"),
                                    shape = RoundedCornerShape(10.dp),
                                    color = c.background,
                                    border = BorderStroke(1.dp, c.subtleSeparator)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = displaySoundLabel,
                                            color = c.textPrimary,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ArrowDropDown,
                                            contentDescription = "Select sound",
                                            tint = c.textSecondary
                                        )
                                    }
                                }

                                DropdownMenu(
                                    expanded = soundMenuExpanded,
                                    onDismissRequest = { soundMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Default System Alarm") },
                                        onClick = {
                                            soundMenuExpanded = false
                                            soundSource = ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM
                                            soundUri = ""
                                            soundTitle = "Default System Alarm"
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Device Alarm Tones…") },
                                        onClick = {
                                            soundMenuExpanded = false
                                            pendingToneSource = ChainageAlarmSoundSource.DEVICE_ALARM
                                            runCatching {
                                                ringtonePickerLauncher.launch(
                                                    ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                                        ChainageAlarmSoundSource.DEVICE_ALARM,
                                                        soundUri
                                                    )
                                                )
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Notification Tones…") },
                                        onClick = {
                                            soundMenuExpanded = false
                                            pendingToneSource = ChainageAlarmSoundSource.NOTIFICATION_TONE
                                            runCatching {
                                                ringtonePickerLauncher.launch(
                                                    ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                                        ChainageAlarmSoundSource.NOTIFICATION_TONE,
                                                        soundUri
                                                    )
                                                )
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Ringtones…") },
                                        onClick = {
                                            soundMenuExpanded = false
                                            pendingToneSource = ChainageAlarmSoundSource.RINGTONE
                                            runCatching {
                                                ringtonePickerLauncher.launch(
                                                    ChainageAlarmSoundManager.buildSystemTonePickerIntent(
                                                        ChainageAlarmSoundSource.RINGTONE,
                                                        soundUri
                                                    )
                                                )
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Custom Audio File…") },
                                        onClick = {
                                            soundMenuExpanded = false
                                            runCatching {
                                                customAudioLauncher.launch(arrayOf("audio/*"))
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Silent") },
                                        onClick = {
                                            soundMenuExpanded = false
                                            ChainageAlarmSoundManager.stopPlayback()
                                            soundSource = ChainageAlarmSoundSource.SILENT
                                            soundUri = ""
                                            soundTitle = "Silent"
                                        }
                                    )
                                }
                            }

                            IconButton(
                                onClick = toggleSoundPreview,
                                enabled = soundSource != ChainageAlarmSoundSource.SILENT,
                                modifier = Modifier.testTag("global_sound_preview_button")
                            ) {
                                Icon(
                                    imageVector = if (isPreviewPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = if (isPreviewPlaying) "Stop sound preview" else "Preview alarm sound",
                                    tint = if (soundSource == ChainageAlarmSoundSource.SILENT) {
                                        c.textSecondary.copy(alpha = 0.4f)
                                    } else {
                                        c.accent
                                    },
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = c.subtleSeparator)

                    // B. Global Voice Announcement (shared across entire app)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showVoiceTuner = !showVoiceTuner }
                            ) {
                                Text(
                                    text = "Voice Announcement",
                                    color = c.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (showVoiceTuner) "Hide global voice options" else "Tap to tune global language, voice, rate & pitch",
                                    color = c.textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            IconButton(
                                onClick = {
                                    val sampleCurrent = currentChainageText.takeIf { it.isNotBlank() && it != "--+---" }
                                        ?: "167+900"
                                    val sampleTarget = sampleTargetText.takeIf { it.isNotBlank() && it != "--+---" }
                                        ?: "168+400"
                                    val interval = if (selectedPresetMetres > 0) {
                                        selectedPresetMetres.toLong()
                                    } else {
                                        customIntervalText.toLongOrNull() ?: initialInterval.toLong()
                                    }
                                    ChainageAlarmFeedbackManager.previewVoiceAnnouncement(
                                        context = context,
                                        currentChainageFormatted = sampleCurrent,
                                        targetChainageFormatted = sampleTarget,
                                        remainingMetres = interval
                                    )
                                },
                                modifier = Modifier.testTag("global_voice_preview_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.RecordVoiceOver,
                                    contentDescription = "Preview voice announcement",
                                    tint = c.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Switch(
                                checked = voiceEnabled,
                                onCheckedChange = {
                                    voiceEnabled = it
                                    onUpdateGlobalVoiceSettings { current -> current.copy(enabled = it) }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = c.accent
                                ),
                                modifier = Modifier.testTag("global_voice_switch")
                            )
                        }

                        if (showVoiceTuner) {
                            Spacer(modifier = Modifier.height(8.dp))
                            com.example.ui.settings.GlobalVoiceTunerControls(
                                settings = globalVoiceSettings.copy(enabled = voiceEnabled),
                                engineState = voiceEngineState,
                                accentColor = c.accent,
                                onUpdateSettings = { transform ->
                                    val updated = transform(globalVoiceSettings.copy(enabled = voiceEnabled))
                                    voiceEnabled = updated.enabled
                                    onUpdateGlobalVoiceSettings { updated }
                                },
                                onPreview = {
                                    val sampleCurrent = currentChainageText.takeIf { it.isNotBlank() && it != "--+---" }
                                        ?: "167+900"
                                    val sampleTarget = sampleTargetText.takeIf { it.isNotBlank() && it != "--+---" }
                                        ?: "168+400"
                                    val interval = if (selectedPresetMetres > 0) {
                                        selectedPresetMetres.toLong()
                                    } else {
                                        customIntervalText.toLongOrNull() ?: initialInterval.toLong()
                                    }
                                    ChainageAlarmFeedbackManager.previewVoiceAnnouncement(
                                        context = context,
                                        currentChainageFormatted = sampleCurrent,
                                        targetChainageFormatted = sampleTarget,
                                        remainingMetres = interval
                                    )
                                },
                                onRetryEngine = onRetryVoiceEngine,
                                onInstallVoiceData = { com.example.voice.CtecsVoiceManager.openInstallTtsData(context) },
                                onOpenSystemTtsSettings = { com.example.voice.CtecsVoiceManager.openSystemTtsSettings(context) }
                            )
                        }
                    }

                    HorizontalDivider(color = c.subtleSeparator)

                    // C. Chainage Alert Interval (STRICTLY DISTANCE-BASED)
                    Column {
                        Text(
                            text = "Chainage Alert Interval",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Road chainage distance in metres (not time)",
                            color = c.textSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ChainageAlarmSettings.ALERT_INTERVAL_PRESETS_METRES.forEach { presetM ->
                                val label = ChainageAlarmSettings.formatIntervalLabel(presetM)
                                FilterChip(
                                    selected = selectedPresetMetres == presetM,
                                    onClick = {
                                        selectedPresetMetres = presetM
                                        intervalError = null
                                    },
                                    label = { Text(label, fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = c.accent,
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("global_interval_preset_$presetM")
                                )
                            }
                            FilterChip(
                                selected = selectedPresetMetres == -1,
                                onClick = {
                                    selectedPresetMetres = -1
                                    if (customIntervalText.isBlank()) {
                                        customIntervalText = initialInterval.toString()
                                    }
                                    intervalError = null
                                },
                                label = { Text("Custom", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = c.accent,
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("global_interval_preset_custom")
                            )
                        }

                        if (selectedPresetMetres == -1) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = customIntervalText,
                                onValueChange = { raw ->
                                    customIntervalText = raw.filter { it.isDigit() }
                                    intervalError = null
                                },
                                label = { Text("Custom interval (metres)") },
                                placeholder = { Text("750") },
                                suffix = { Text("m", color = c.textSecondary) },
                                singleLine = true,
                                isError = intervalError != null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    color = c.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = c.accent,
                                    unfocusedBorderColor = c.subtleSeparator,
                                    focusedContainerColor = c.background,
                                    unfocusedContainerColor = c.background
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("global_interval_custom_input")
                            )
                        }
                        if (intervalError != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = intervalError!!,
                                color = c.error,
                                fontSize = 11.sp
                            )
                        }
                    }

                    HorizontalDivider(color = c.subtleSeparator)

                    // D. Volume
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Volume",
                                color = c.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${volumePercent.roundToInt()}%",
                                color = c.accent,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Slider(
                            value = volumePercent,
                            onValueChange = { volumePercent = it },
                            valueRange = 0f..100f,
                            colors = SliderDefaults.colors(
                                thumbColor = c.accent,
                                activeTrackColor = c.accent
                            ),
                            modifier = Modifier.testTag("global_volume_slider")
                        )
                    }

                    // E. Vibration
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Vibration",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Switch(
                            checked = vibrateEnabled,
                            onCheckedChange = { vibrateEnabled = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = c.accent
                            ),
                            modifier = Modifier.testTag("global_vibration_switch")
                        )
                    }

                    HorizontalDivider(color = c.subtleSeparator)

                    // F. Background Monitoring live status
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Background Monitoring Status",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        MonitoringStatusRow("Location Permission", hasLocPerm, if (hasLocPerm) "Granted" else "Required")
                        MonitoringStatusRow(
                            "Background Location",
                            hasBgLocPerm,
                            if (hasBgLocPerm) "Granted" else "Needed when minimized"
                        )
                        MonitoringStatusRow(
                            "Notifications",
                            hasNotifPerm,
                            if (hasNotifPerm) "Allowed" else "Required for alerts"
                        )
                        MonitoringStatusRow(
                            "Battery Optimization",
                            batteryUnrestricted,
                            if (batteryUnrestricted) "Unrestricted" else "Restricted"
                        )
                        MonitoringStatusRow(
                            "Monitoring Service",
                            isMonitoringServiceRunning,
                            if (isMonitoringServiceRunning) "Running" else "Stopped"
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { openAppSystemSettings(context) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, c.subtleSeparator),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("global_open_app_settings_button")
                            ) {
                                Text("App Settings", fontSize = 12.sp, color = c.textPrimary)
                            }
                            if (!batteryUnrestricted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                OutlinedButton(
                                    onClick = { openBatterySettings(context) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, c.subtleSeparator),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("global_open_battery_settings_button")
                                ) {
                                    Text("Battery Settings", fontSize = 12.sp, color = c.textPrimary)
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = c.subtleSeparator)
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("global_settings_cancel_button")
                    ) {
                        Text("CANCEL", color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val resolvedInterval = if (selectedPresetMetres > 0) {
                                selectedPresetMetres
                            } else {
                                customIntervalText.trim().toIntOrNull()
                            }
                            if (resolvedInterval == null ||
                                resolvedInterval !in ChainageAlarmSettings.MIN_ALERT_INTERVAL_METRES..ChainageAlarmSettings.MAX_ALERT_INTERVAL_METRES
                            ) {
                                intervalError = "Enter between ${ChainageAlarmSettings.MIN_ALERT_INTERVAL_METRES} m and ${ChainageAlarmSettings.MAX_ALERT_INTERVAL_METRES} m"
                                return@Button
                            }
                            onSave(
                                resolvedInterval,
                                voiceEnabled,
                                soundSource,
                                soundUri,
                                soundTitle,
                                volumePercent.roundToInt(),
                                vibrateEnabled
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("global_settings_save_button")
                    ) {
                        Text("SAVE SETTINGS", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitoringStatusRow(label: String, ok: Boolean, value: String) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = if (ok) "$label ready" else "$label needs attention",
                tint = if (ok) c.success else c.warning,
                modifier = Modifier.size(16.dp)
            )
            Text(text = label, color = c.textSecondary, fontSize = 12.sp)
        }
        Text(
            text = value,
            color = if (ok) c.success else c.warning,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

private fun openAppSystemSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

private fun openBatterySettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        openAppSystemSettings(context)
    }
}
