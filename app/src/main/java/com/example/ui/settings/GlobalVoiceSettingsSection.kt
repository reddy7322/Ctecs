package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GlobalVoiceSettings
import com.example.model.VoiceEngineState
import com.example.model.VoiceEngineStatus
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.voice.CtecsVoiceManager
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full Global Voice Settings page inside Settings -> Navigation & Alerts -> Voice Announcements.
 * One shared configuration applied immediately across Home, Camera, GPS/Chainage, Survey Mode,
 * Chainage Alarm, Navigation, and Project notifications.
 */
@Composable
fun GlobalVoiceSettingsSectionContent(
    settings: GlobalVoiceSettings,
    engineState: VoiceEngineState,
    accentColor: Color,
    onUpdateSettings: ((GlobalVoiceSettings) -> GlobalVoiceSettings) -> Unit,
    onPreview: () -> Unit,
    onStopPreview: () -> Unit,
    onRetryEngine: () -> Unit,
    onResetDefaults: () -> Unit
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("global_voice_settings_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Master Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Voice Announcements",
                    color = c.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Applies globally to alarms, navigation, milestones, survey & camera",
                    color = c.textSecondary,
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = settings.enabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(enabled = enabled) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = accentColor
                ),
                modifier = Modifier.testTag("global_voice_master_switch")
            )
        }

        SmartFadeDivider()

        // Critical Safety Policy
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Allow Critical Alerts When Voice is Off",
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Keeps safety & chainage alarm speech active even if ordinary voice is muted",
                    color = c.textSecondary,
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = settings.criticalAlertsBypassVoiceOff,
                onCheckedChange = { allow ->
                    onUpdateSettings { it.copy(criticalAlertsBypassVoiceOff = allow) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = accentColor
                ),
                modifier = Modifier.testTag("global_voice_critical_bypass_switch")
            )
        }

        SmartFadeDivider()

        // Shared Language, Voice, Rate, Pitch, Volume Controls
        GlobalVoiceTunerControls(
            settings = settings,
            engineState = engineState,
            accentColor = accentColor,
            onUpdateSettings = onUpdateSettings,
            onPreview = onPreview,
            onStopPreview = onStopPreview,
            onRetryEngine = onRetryEngine,
            onInstallVoiceData = { CtecsVoiceManager.openInstallTtsData(context) },
            onOpenSystemTtsSettings = { CtecsVoiceManager.openSystemTtsSettings(context) }
        )

        SmartFadeDivider()

        // Reset Action
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = onResetDefaults,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_reset_button")
            ) {
                Icon(
                    imageVector = Icons.Default.RestartAlt,
                    contentDescription = "Reset voice settings",
                    tint = c.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Reset to Default",
                    color = c.textSecondary,
                    fontSize = 12.sp
                )
            }
        }
    }
}

/**
 * Reusable compact voice configuration controls used by both the Global Settings screen
 * and the expandable Global Chainage Alarm Settings popup.
 */
@Composable
fun GlobalVoiceTunerControls(
    settings: GlobalVoiceSettings,
    engineState: VoiceEngineState,
    accentColor: Color,
    onUpdateSettings: ((GlobalVoiceSettings) -> GlobalVoiceSettings) -> Unit,
    onPreview: () -> Unit,
    onStopPreview: () -> Unit = { CtecsVoiceManager.stop() },
    onRetryEngine: () -> Unit = {},
    onInstallVoiceData: () -> Unit = {},
    onOpenSystemTtsSettings: () -> Unit = {}
) {
    val c = CtecsTheme.colors
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showVoiceMenu by remember { mutableStateOf(false) }

    val selectedLanguageLabel = remember(settings.languageTag, engineState.availableLanguages) {
        if (settings.languageTag.isBlank()) {
            "Device Default"
        } else {
            engineState.availableLanguages.firstOrNull {
                it.languageTag.equals(settings.languageTag, ignoreCase = true)
            }?.displayLabel ?: Locale.forLanguageTag(settings.languageTag)
                .getDisplayName(Locale.getDefault())
                .ifBlank { settings.languageTag }
        }
    }

    val filteredVoices = remember(settings.languageTag, engineState.availableVoices) {
        if (settings.languageTag.isBlank()) {
            engineState.availableVoices
        } else {
            val exact = engineState.availableVoices.filter {
                it.languageTag.equals(settings.languageTag, ignoreCase = true)
            }
            if (exact.isNotEmpty()) {
                exact
            } else {
                val baseLang = settings.languageTag.substringBefore('-')
                engineState.availableVoices.filter {
                    it.languageTag.substringBefore('-').equals(baseLang, ignoreCase = true)
                }.ifEmpty { engineState.availableVoices }
            }
        }
    }

    val selectedVoiceLabel = remember(settings.voiceName, engineState.availableVoices) {
        if (settings.voiceName.isBlank()) {
            "Engine Default Voice"
        } else {
            engineState.availableVoices.firstOrNull { it.name == settings.voiceName }?.displayLabel
                ?: settings.voiceName
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Engine Status / Recovery Banner
        val statusText = when (engineState.status) {
            VoiceEngineStatus.READY -> if (engineState.isSpeaking) "Speaking announcement…" else "Voice engine ready"
            VoiceEngineStatus.INITIALIZING -> "Initializing voice engine…"
            VoiceEngineStatus.LANGUAGE_MISSING -> engineState.lastError ?: "Selected language data missing"
            VoiceEngineStatus.VOICE_UNSUPPORTED -> engineState.lastError ?: "Selected voice unsupported"
            VoiceEngineStatus.ERROR -> engineState.lastError ?: "Voice engine error"
            VoiceEngineStatus.UNINITIALIZED -> "Voice engine idle"
        }
        val isWarningOrError = engineState.status == VoiceEngineStatus.ERROR ||
            engineState.status == VoiceEngineStatus.LANGUAGE_MISSING ||
            engineState.status == VoiceEngineStatus.VOICE_UNSUPPORTED

        Surface(
            color = if (isWarningOrError) Color(0x28FF5252) else c.surface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                1.dp,
                if (isWarningOrError) Color(0x66FF5252) else c.subtleSeparator
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("global_voice_status_banner")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isWarningOrError) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = "Voice error",
                                tint = Color(0xFFFF6E6E),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = statusText,
                            color = if (isWarningOrError) Color(0xFFFFB3B3) else c.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isWarningOrError || engineState.status == VoiceEngineStatus.UNINITIALIZED) {
                        IconButton(
                            onClick = onRetryEngine,
                            modifier = Modifier.testTag("global_voice_retry_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry voice engine",
                                tint = accentColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                if (engineState.status == VoiceEngineStatus.LANGUAGE_MISSING ||
                    engineState.status == VoiceEngineStatus.ERROR
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onInstallVoiceData,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Install voice data",
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Install Data", color = accentColor, fontSize = 11.sp)
                        }
                        TextButton(
                            onClick = onOpenSystemTtsSettings,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Open Android TTS settings",
                                tint = c.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("TTS Settings", color = c.textSecondary, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Language Picker
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                onClick = { showLanguageMenu = true },
                color = c.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_language_picker")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Language", color = c.textSecondary, fontSize = 10.sp)
                        Text(
                            text = selectedLanguageLabel,
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Choose language",
                        tint = c.textSecondary
                    )
                }
            }

            DropdownMenu(
                expanded = showLanguageMenu,
                onDismissRequest = { showLanguageMenu = false },
                containerColor = c.surface
            ) {
                DropdownMenuItem(
                    text = { Text("Device Default", color = c.textPrimary) },
                    onClick = {
                        showLanguageMenu = false
                        onUpdateSettings { it.copy(languageTag = "", voiceName = "") }
                    }
                )
                engineState.availableLanguages.take(24).forEach { lang ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = lang.displayLabel,
                                color = if (lang.languageTag.equals(settings.languageTag, ignoreCase = true)) {
                                    accentColor
                                } else {
                                    c.textPrimary
                                }
                            )
                        },
                        onClick = {
                            showLanguageMenu = false
                            onUpdateSettings { it.copy(languageTag = lang.languageTag, voiceName = "") }
                        }
                    )
                }
            }
        }

        // Voice Picker
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                onClick = { showVoiceMenu = true },
                color = c.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_voice_picker")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Voice", color = c.textSecondary, fontSize = 10.sp)
                        Text(
                            text = selectedVoiceLabel,
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Choose voice",
                        tint = c.textSecondary
                    )
                }
            }

            DropdownMenu(
                expanded = showVoiceMenu,
                onDismissRequest = { showVoiceMenu = false },
                containerColor = c.surface
            ) {
                DropdownMenuItem(
                    text = { Text("Engine Default Voice", color = c.textPrimary) },
                    onClick = {
                        showVoiceMenu = false
                        onUpdateSettings { it.copy(voiceName = "") }
                    }
                )
                filteredVoices.take(24).forEach { voice ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = voice.displayLabel,
                                color = if (voice.name == settings.voiceName) accentColor else c.textPrimary
                            )
                        },
                        onClick = {
                            showVoiceMenu = false
                            onUpdateSettings {
                                it.copy(
                                    voiceName = voice.name,
                                    languageTag = voice.languageTag.ifBlank { it.languageTag }
                                )
                            }
                        }
                    )
                }
            }
        }

        // Speech Rate
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Speech Rate", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = String.format(Locale.US, "%.2fx", settings.speechRate),
                    color = accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Slider(
                value = settings.speechRate,
                onValueChange = { rate ->
                    onUpdateSettings { it.copy(speechRate = ((rate * 20f).roundToInt() / 20f)) }
                },
                valueRange = GlobalVoiceSettings.MIN_SPEECH_RATE..GlobalVoiceSettings.MAX_SPEECH_RATE,
                colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor),
                modifier = Modifier.testTag("global_voice_rate_slider")
            )
        }

        // Pitch
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Pitch", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = String.format(Locale.US, "%.2fx", settings.pitch),
                    color = accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Slider(
                value = settings.pitch,
                onValueChange = { p ->
                    onUpdateSettings { it.copy(pitch = ((p * 20f).roundToInt() / 20f)) }
                },
                valueRange = GlobalVoiceSettings.MIN_PITCH..GlobalVoiceSettings.MAX_PITCH,
                colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor),
                modifier = Modifier.testTag("global_voice_pitch_slider")
            )
        }

        // Speech Volume
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Speech Volume", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = "${settings.volumePercent}%",
                    color = accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Slider(
                value = settings.volumePercent.toFloat(),
                onValueChange = { vol ->
                    onUpdateSettings { it.copy(volumePercent = vol.roundToInt().coerceIn(0, 100)) }
                },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor),
                modifier = Modifier.testTag("global_voice_volume_slider")
            )
        }

        // Preview / Stop Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onPreview,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_tuner_preview_button")
            ) {
                Icon(
                    imageVector = Icons.Default.RecordVoiceOver,
                    contentDescription = "Preview voice",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Preview Voice", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            if (engineState.isSpeaking) {
                OutlinedButton(
                    onClick = onStopPreview,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("global_voice_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Stop voice",
                        tint = c.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
    }
}
