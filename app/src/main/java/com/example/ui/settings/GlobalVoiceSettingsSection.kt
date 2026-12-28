package com.example.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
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
import com.example.model.VoicePlaybackOutcome
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.voice.CtecsVoiceManager
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full Global Voice Settings page inside Settings -> Navigation & Alerts -> Voice Announcements.
 * One shared configuration applied immediately across Home, Camera, GPS/Chainage, Survey Mode,
 * Chainage Alarm, Navigation, and Project notifications. Supports explicit Samsung TTS and
 * Google Speech Services selection plus full runtime diagnostics.
 */
@Composable
fun GlobalVoiceSettingsSectionContent(
    settings: GlobalVoiceSettings,
    engineState: VoiceEngineState,
    accentColor: Color,
    onUpdateSettings: ((GlobalVoiceSettings) -> GlobalVoiceSettings) -> Unit,
    onPreview: () -> Unit,
    onRunVoiceTest: () -> Unit = { onPreview() },
    onRefreshVoiceData: () -> Unit = {},
    onAcceptFallbackEngine: (String) -> Unit = { pkg ->
        onUpdateSettings { it.copy(preferredEnginePackage = pkg, voiceName = "") }
    },
    onStopPreview: () -> Unit,
    onRetryEngine: () -> Unit,
    onResetDefaults: () -> Unit
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    var showDiagnostics by remember { mutableStateOf(false) }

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

        // Shared Engine, Language, Voice, Rate, Pitch, Volume & Test Controls
        GlobalVoiceTunerControls(
            settings = settings,
            engineState = engineState,
            accentColor = accentColor,
            onUpdateSettings = onUpdateSettings,
            onPreview = onPreview,
            onRunVoiceTest = onRunVoiceTest,
            onRefreshVoiceData = onRefreshVoiceData,
            onAcceptFallbackEngine = onAcceptFallbackEngine,
            onStopPreview = onStopPreview,
            onRetryEngine = onRetryEngine,
            onInstallVoiceData = { CtecsVoiceManager.openInstallTtsData(context) },
            onOpenSystemTtsSettings = { CtecsVoiceManager.openSystemTtsSettings(context) }
        )

        SmartFadeDivider()

        // Voice Diagnostics Panel (Samsung Galaxy / One UI + Engine & Audio Route)
        VoiceDiagnosticsCard(
            settings = settings,
            engineState = engineState,
            accentColor = accentColor,
            expanded = showDiagnostics,
            onToggleExpanded = { showDiagnostics = !showDiagnostics },
            onRunVoiceTest = onRunVoiceTest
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
    onRunVoiceTest: () -> Unit = onPreview,
    onRetryEngine: () -> Unit = {},
    onRefreshVoiceData: () -> Unit = onRetryEngine,
    onAcceptFallbackEngine: (String) -> Unit = { pkg ->
        onUpdateSettings { it.copy(preferredEnginePackage = pkg, voiceName = "") }
    },
    onStopPreview: () -> Unit = { CtecsVoiceManager.stop() },
    onInstallVoiceData: () -> Unit = {},
    onOpenSystemTtsSettings: () -> Unit = {}
) {
    val c = CtecsTheme.colors
    var showEngineMenu by remember { mutableStateOf(false) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showVoiceMenu by remember { mutableStateOf(false) }

    val selectedEngineLabel = remember(
        settings.preferredEnginePackage,
        engineState.installedEngines,
        engineState.activeEngineLabel
    ) {
        when {
            settings.preferredEnginePackage.isBlank() -> {
                val activeSuffix = engineState.activeEngineLabel.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                "System Default$activeSuffix"
            }
            else -> {
                engineState.installedEngines.firstOrNull {
                    it.packageName.equals(settings.preferredEnginePackage, ignoreCase = true)
                }?.label ?: settings.preferredEnginePackage
            }
        }
    }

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
                ?: "${settings.voiceName} (Unavailable)"
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Engine Status / Recovery Banner
        val statusText = when (engineState.status) {
            VoiceEngineStatus.READY -> if (engineState.isSpeaking) "Speaking announcement…" else "Voice Ready"
            VoiceEngineStatus.INITIALIZING -> "Initializing…"
            VoiceEngineStatus.LANGUAGE_MISSING -> engineState.lastError ?: "Language Data Missing"
            VoiceEngineStatus.VOICE_UNSUPPORTED -> engineState.lastError ?: "Selected voice unsupported"
            VoiceEngineStatus.ENGINE_UNAVAILABLE -> engineState.lastError ?: "Engine Unavailable"
            VoiceEngineStatus.AUDIO_OUTPUT_ERROR -> engineState.lastError ?: "Audio Output Error"
            VoiceEngineStatus.ERROR -> engineState.lastError ?: "Audio Output Error"
            VoiceEngineStatus.UNINITIALIZED -> "Voice engine idle"
        }
        val isWarningOrError = engineState.status == VoiceEngineStatus.ERROR ||
            engineState.status == VoiceEngineStatus.LANGUAGE_MISSING ||
            engineState.status == VoiceEngineStatus.VOICE_UNSUPPORTED ||
            engineState.status == VoiceEngineStatus.ENGINE_UNAVAILABLE ||
            engineState.status == VoiceEngineStatus.AUDIO_OUTPUT_ERROR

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
                    IconButton(
                        onClick = onRefreshVoiceData,
                        modifier = Modifier.testTag("global_voice_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh voice engine and data",
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Warn honestly if device media volume is muted
                if (engineState.deviceDiagnostics.isMediaMuted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.testTag("global_voice_muted_warning")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeOff,
                            contentDescription = "Device media muted",
                            tint = Color(0xFFFFC107),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Device media volume is muted (0%). Turn up media volume to hear voice.",
                            color = Color(0xFFFFDF80),
                            fontSize = 10.sp
                        )
                    }
                }

                // User-confirmed fallback suggestion (never switches silently!)
                val fallback = engineState.suggestedFallbackEngine
                if (fallback != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = engineState.suggestedFallbackReason ?: "Switch to ${fallback.label}?",
                            color = c.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = { onAcceptFallbackEngine(fallback.packageName) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("global_voice_accept_fallback_button")
                        ) {
                            Text("Use ${fallback.label.substringBefore(' ')}", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Latest diagnostic test result (only shows COMPLETED after real onDone callback!)
                val testSummary = engineState.lastTestResultSummary
                if (!testSummary.isNullOrBlank()) {
                    Text(
                        text = testSummary,
                        color = when (engineState.lastPlaybackOutcome) {
                            VoicePlaybackOutcome.COMPLETED -> Color(0xFF7CE89A)
                            VoicePlaybackOutcome.FAILED, VoicePlaybackOutcome.TIMED_OUT -> Color(0xFFFF9B9B)
                            else -> c.textSecondary
                        },
                        fontSize = 10.sp,
                        modifier = Modifier.testTag("global_voice_test_result")
                    )
                }
            }
        }

        // Speech Engine Picker (Samsung TTS / Google Speech Services / System Default)
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                onClick = { showEngineMenu = true },
                color = c.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_engine_picker")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Speech Engine", color = c.textSecondary, fontSize = 10.sp)
                        Text(
                            text = selectedEngineLabel,
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Choose speech engine",
                        tint = c.textSecondary
                    )
                }
            }

            DropdownMenu(
                expanded = showEngineMenu,
                onDismissRequest = { showEngineMenu = false },
                containerColor = c.surface
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "System Default",
                            color = if (settings.preferredEnginePackage.isBlank()) accentColor else c.textPrimary
                        )
                    },
                    onClick = {
                        showEngineMenu = false
                        onUpdateSettings { it.copy(preferredEnginePackage = "", voiceName = "") }
                    }
                )
                engineState.installedEngines.forEach { eng ->
                    val statusTag = when {
                        !eng.isEnabled -> " (Disabled)"
                        eng.isSystemDefault -> " (Default)"
                        else -> ""
                    }
                    DropdownMenuItem(
                        enabled = eng.isEnabled,
                        text = {
                            Text(
                                text = "${eng.label}$statusTag",
                                color = when {
                                    !eng.isEnabled -> c.textSecondary
                                    eng.packageName.equals(settings.preferredEnginePackage, ignoreCase = true) -> accentColor
                                    else -> c.textPrimary
                                }
                            )
                        },
                        onClick = {
                            showEngineMenu = false
                            onUpdateSettings { it.copy(preferredEnginePackage = eng.packageName, voiceName = "") }
                        }
                    )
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
                engineState.availableLanguages.take(30).forEach { lang ->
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
                filteredVoices.take(30).forEach { voice ->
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

        // Primary Actions: Preview Voice / Test Audio / Stop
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
                Text("Preview Voice", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            OutlinedButton(
                onClick = onRunVoiceTest,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_test_audio_button")
            ) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = "Test audio output",
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Test Audio", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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

        // Utility Actions: Refresh Voice Data / Install Data / Android TTS Settings
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = onRefreshVoiceData,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_refresh_data_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh voice data",
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Refresh", color = accentColor, fontSize = 11.sp)
            }
            TextButton(
                onClick = onInstallVoiceData,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_install_data_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = "Install voice data",
                    tint = c.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Install Data", color = c.textSecondary, fontSize = 11.sp)
            }
            TextButton(
                onClick = onOpenSystemTtsSettings,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("global_voice_system_tts_button")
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
        Spacer(modifier = Modifier.height(2.dp))
    }
}

@Composable
private fun VoiceDiagnosticsCard(
    settings: GlobalVoiceSettings,
    engineState: VoiceEngineState,
    accentColor: Color,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRunVoiceTest: () -> Unit
) {
    val c = CtecsTheme.colors
    val diag = engineState.deviceDiagnostics

    Surface(
        color = c.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, c.subtleSeparator),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("global_voice_diagnostics_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("global_voice_diagnostics_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Voice Diagnostics",
                        color = c.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Device, Samsung One UI, engines, audio route & test playback",
                        color = c.textSecondary,
                        fontSize = 10.sp
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse diagnostics" else "Expand diagnostics",
                    tint = c.textSecondary
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val deviceLabel = listOf(diag.manufacturer, diag.model)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                        .ifBlank { "Unknown" }
                    val androidLabel = if (diag.androidVersion.isNotBlank()) {
                        "Android ${diag.androidVersion} (API ${diag.sdkInt})"
                    } else {
                        "API ${diag.sdkInt}"
                    }
                    val oneUiLabel = diag.oneUiVersion.ifBlank { "Not applicable" }
                    val enginesSummary = if (engineState.installedEngines.isEmpty()) {
                        "None detected"
                    } else {
                        engineState.installedEngines.joinToString(", ") {
                            if (it.isEnabled) it.label else "${it.label} [Disabled]"
                        }
                    }
                    val volLabel = if (diag.mediaVolume >= 0 && diag.mediaMaxVolume > 0) {
                        "${diag.mediaVolume}/${diag.mediaMaxVolume}" + if (diag.isMediaMuted) " (Muted)" else ""
                    } else {
                        "Unknown"
                    }
                    val voiceAvail = when {
                        settings.voiceName.isBlank() -> "Engine default (${engineState.availableVoices.size} available)"
                        engineState.availableVoices.any { it.name == settings.voiceName } -> "Available"
                        else -> "Unavailable on active engine"
                    }

                    DiagnosticRow("Device", deviceLabel)
                    DiagnosticRow("OS", androidLabel)
                    DiagnosticRow("One UI", oneUiLabel)
                    DiagnosticRow("Installed Engines", enginesSummary)
                    DiagnosticRow(
                        "Selected Engine",
                        settings.preferredEnginePackage.ifBlank { "System Default" }
                    )
                    DiagnosticRow(
                        "Active Engine",
                        engineState.activeEngineLabel.ifBlank { engineState.activeEnginePackage.ifBlank { "Not bound" } }
                    )
                    DiagnosticRow("Engine Status", engineState.status.name)
                    DiagnosticRow("Language", engineState.activeLanguageTag.ifBlank { settings.languageTag.ifBlank { "Default" } })
                    DiagnosticRow("Voice Availability", voiceAvail)
                    DiagnosticRow("Audio Route", diag.audioRouteLabel)
                    DiagnosticRow("Media Volume", volLabel)
                    DiagnosticRow("Audio Focus", engineState.audioFocusStatus.label)
                    DiagnosticRow("Playback Result", engineState.lastPlaybackOutcome.label)
                    DiagnosticRow("Last TTS Error", engineState.lastError ?: "None")

                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onRunVoiceTest,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, accentColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("global_voice_run_diagnostic_test_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Run voice test",
                            tint = accentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Run Voice Test", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = c.textSecondary,
            fontSize = 11.sp,
            modifier = Modifier.width(118.dp)
        )
        Text(
            text = value,
            color = c.textPrimary,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
