package com.example.ui.tools

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.Chainage
import com.example.model.ChainageAlarmAlertMode
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmSideFilter
import com.example.model.KmAlertSoundOption
import com.example.navigation.ChainageAlarmLivePhase
import com.example.navigation.ChainageAlarmLiveStatus
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import kotlin.math.roundToInt

/**
 * Chainage Alarm screen accessible from Tools -> Quick Access -> Chainage Alarm.
 * Configures single/multi-stage distance alerts (sound, vibration, voice TTS) for target highway chainages.
 */
@Composable
fun ChainageAlarmScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val settings by viewModel.chainageAlarmSettings.collectAsStateWithLifecycle()
    val lastEvent by viewModel.lastChainageAlarmEvent.collectAsStateWithLifecycle()
    val matchResult by viewModel.liveMatchResult.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val activeRoute by viewModel.activeRouteData.collectAsStateWithLifecycle()
    val projectProfile by viewModel.projectProfile.collectAsStateWithLifecycle()

    val liveStatuses = remember(
        settings,
        matchResult,
        locationState,
        activeRoute,
        projectProfile,
        lastEvent
    ) {
        viewModel.computeChainageAlarmStatuses()
    }

    var editingAlarm by remember { mutableStateOf<ChainageAlarmItem?>(null) }
    var showEditorDialog by remember { mutableStateOf(false) }
    var showAudioSettings by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.updateChainageAlarmSettings { it.copy(backgroundMonitoringEnabled = true) }
        }
    }

    val toggleBackgroundMonitoring: (Boolean) -> Unit = { desired ->
        if (!desired) {
            viewModel.updateChainageAlarmSettings { it.copy(backgroundMonitoringEnabled = false) }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.updateChainageAlarmSettings { it.copy(backgroundMonitoringEnabled = true) }
        }
    }

    val currentChText = matchResult.chainage?.format() ?: "--+---"
    val sideText = matchResult.smartDirectionState?.confirmedBinarySide
        ?: matchResult.detectedSide.takeIf { it.equals("LHS", true) || it.equals("RHS", true) }
        ?: "--"
    val dirLabel = when (sideText.uppercase()) {
        "LHS" -> "FWD"
        "RHS" -> "REV"
        else -> if (matchResult.smartDirectionState?.isIncreasingChainage == false) "REV" else "FWD"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("chainage_alarm_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Chainage & Alert Status Strip
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (activeRoute != null) "LIVE CHAINAGE" else "NO ROUTE LOADED",
                            color = if (activeRoute != null) c.accent else c.warning,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = currentChText,
                                color = c.textPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.testTag("chainage_alarm_live_chainage")
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = c.secondarySurface
                            ) {
                                Text(
                                    text = "$sideText · $dirLabel",
                                    color = c.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Switch(
                        checked = settings.masterEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateChainageAlarmSettings { it.copy(masterEnabled = enabled) }
                        },
                        modifier = Modifier.testTag("chainage_alarm_master_switch")
                    )
                }

                // Quick actions row: + Add Alarm & Test Alarm
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            editingAlarm = null
                            showEditorDialog = true
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_add_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddAlarm,
                            contentDescription = "Add Chainage Alarm",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Alarm", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }

                    OutlinedButton(
                        onClick = { viewModel.triggerTestChainageAlarm() },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, c.subtleSeparator),
                        modifier = Modifier
                            .weight(0.85f)
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_test_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Test Alarm",
                            tint = c.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test Alarm", color = c.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    }
                }
            }
        }

        // Last Triggered / Test Preview Banner
        lastEvent?.let { evt ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = (if (evt.isArrival) c.success else c.warning).copy(alpha = 0.14f),
                border = BorderStroke(
                    1.dp,
                    (if (evt.isArrival) c.success else c.warning).copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chainage_alarm_last_event_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = if (evt.isArrival) c.success else c.warning,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = evt.voiceAnnouncementText,
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${evt.alarm.formattedTargetChainage} · ${evt.directionSide} · ${evt.travelDirectionLabel}",
                            color = c.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        }

        // Voice & Background Preferences Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Alert Delivery",
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(
                        onClick = { showAudioSettings = !showAudioSettings },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chainage_alarm_audio_expand_button")
                    ) {
                        Text(
                            text = if (showAudioSettings) "Hide Sound Options" else "Sound & Vibration",
                            color = c.accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Alert Mode Selector: Sound only | Voice only | Sound + Voice
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChainageAlarmAlertMode.entries.forEach { mode ->
                        val selected = settings.alertMode == mode
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) c.accent.copy(alpha = 0.18f) else c.secondarySurface,
                            border = BorderStroke(
                                1.dp,
                                if (selected) c.accent else c.subtleSeparator.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    viewModel.updateChainageAlarmSettings { it.copy(alertMode = mode) }
                                }
                                .testTag("chainage_alarm_mode_${mode.storageKey}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (selected) c.accent else c.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Background Monitoring",
                            color = c.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Keep monitoring when screen is off or app is minimized",
                            color = c.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    Switch(
                        checked = settings.backgroundMonitoringEnabled,
                        onCheckedChange = toggleBackgroundMonitoring,
                        modifier = Modifier.testTag("chainage_alarm_background_switch")
                    )
                }

                AnimatedVisibility(visible = showAudioSettings) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        HorizontalDivider(color = c.subtleSeparator.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Vibration Alert",
                                color = c.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Switch(
                                checked = settings.vibrateEnabled,
                                onCheckedChange = { enabled ->
                                    viewModel.updateChainageAlarmSettings { it.copy(vibrateEnabled = enabled) }
                                },
                                modifier = Modifier.testTag("chainage_alarm_vibrate_switch")
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Chime Volume",
                                    color = c.textSecondary,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "${settings.volumePercent}%",
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Slider(
                                value = settings.volumePercent.toFloat(),
                                onValueChange = { value ->
                                    viewModel.updateChainageAlarmSettings {
                                        it.copy(volumePercent = value.roundToInt().coerceIn(0, 100))
                                    }
                                },
                                valueRange = 10f..100f
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                KmAlertSoundOption.DEFAULT_BEEP,
                                KmAlertSoundOption.DOUBLE_BEEP,
                                KmAlertSoundOption.DIGITAL_CHIME,
                                KmAlertSoundOption.SOFT_ALERT
                            ).forEach { sound ->
                                val selected = settings.soundOption == sound
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        viewModel.updateChainageAlarmSettings { it.copy(soundOption = sound) }
                                    },
                                    label = {
                                        Text(sound.label, fontSize = 11.5.sp)
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Saved Alarms Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Saved Chainage Alarms (${settings.alarms.size})",
                color = c.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            if (settings.alarms.isNotEmpty()) {
                TextButton(
                    onClick = { viewModel.resetChainageAlarmTriggers() },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Re-arm All", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (settings.alarms.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chainage_alarm_empty_state")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(c.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Alarm,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        text = "No chainage alarms set",
                        color = c.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap Add Alarm to get notified before reaching target highway chainages.",
                        color = c.textSecondary,
                        fontSize = 12.5.sp
                    )
                }
            }
        } else {
            settings.alarms.forEach { alarm ->
                ChainageAlarmCard(
                    alarm = alarm,
                    status = liveStatuses[alarm.id],
                    onToggleEnabled = { enabled ->
                        viewModel.toggleChainageAlarmEnabled(alarm.id, enabled)
                    },
                    onTest = { viewModel.triggerTestChainageAlarm(alarm) },
                    onEdit = {
                        editingAlarm = alarm
                        showEditorDialog = true
                    },
                    onDelete = { viewModel.deleteChainageAlarm(alarm.id) }
                )
            }
        }

        Spacer(modifier = Modifier.height(76.dp))
    }

    if (showEditorDialog) {
        ChainageAlarmEditorDialog(
            initialAlarm = editingAlarm,
            suggestedChainageMetres = matchResult.chainage?.metres ?: 145_000L,
            onDismiss = { showEditorDialog = false },
            onSave = { savedAlarm ->
                viewModel.saveChainageAlarm(savedAlarm)
                showEditorDialog = false
            }
        )
    }
}

@Composable
private fun ChainageAlarmCard(
    alarm: ChainageAlarmItem,
    status: ChainageAlarmLiveStatus?,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CtecsTheme.colors
    val phaseColor = when (status?.phase) {
        ChainageAlarmLivePhase.ARRIVED -> c.success
        ChainageAlarmLivePhase.APPROACHING -> c.accent
        ChainageAlarmLivePhase.SIDE_MISMATCH,
        ChainageAlarmLivePhase.DIRECTION_MISMATCH,
        ChainageAlarmLivePhase.GPS_WEAK -> c.warning
        else -> c.textSecondary
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.surface,
        border = BorderStroke(
            1.dp,
            if (alarm.enabled) c.subtleSeparator.copy(alpha = 0.8f) else c.subtleSeparator.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chainage_alarm_card_${alarm.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = alarm.formattedTargetChainage,
                            color = if (alarm.enabled) c.textPrimary else c.textSecondary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        if (alarm.label.isNotBlank()) {
                            Text(
                                text = alarm.label,
                                color = c.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    val sideBadge = alarm.sideFilter.label
                    val dirBadge = alarm.directionFilter.label
                    val stageText = alarm.normalizedStagesDescending.joinToString(", ") { dist ->
                        if (dist == 0) "Arrival" else "${dist} m"
                    }
                    Text(
                        text = "$sideBadge · $dirBadge · Alert: $stageText",
                        color = c.textSecondary,
                        fontSize = 12.sp
                    )

                    if (status != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = status.statusDetail,
                            color = phaseColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("chainage_alarm_toggle_${alarm.id}")
                )
            }

            HorizontalDivider(color = c.subtleSeparator.copy(alpha = 0.45f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onTest,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chainage_alarm_test_${alarm.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = "Test ${alarm.formattedTargetChainage}",
                        tint = c.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Test", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }

                TextButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chainage_alarm_edit_${alarm.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit ${alarm.formattedTargetChainage}",
                        tint = c.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Edit", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }

                TextButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chainage_alarm_delete_${alarm.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete ${alarm.formattedTargetChainage}",
                        tint = c.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete", color = c.error, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ChainageAlarmEditorDialog(
    initialAlarm: ChainageAlarmItem?,
    suggestedChainageMetres: Long,
    onDismiss: () -> Unit,
    onSave: (ChainageAlarmItem) -> Unit
) {
    val c = CtecsTheme.colors
    var chainageInput by remember(initialAlarm) {
        mutableStateOf(
            initialAlarm?.formattedTargetChainage
                ?: Chainage(suggestedChainageMetres.coerceAtLeast(0L)).format()
        )
    }
    var labelInput by remember(initialAlarm) { mutableStateOf(initialAlarm?.label.orEmpty()) }
    var sideFilter by remember(initialAlarm) {
        mutableStateOf(initialAlarm?.sideFilter ?: ChainageAlarmSideFilter.ANY)
    }
    var directionFilter by remember(initialAlarm) {
        mutableStateOf(initialAlarm?.directionFilter ?: ChainageAlarmDirectionFilter.ANY)
    }
    var selectedStages by remember(initialAlarm) {
        mutableStateOf(
            initialAlarm?.normalizedStagesDescending?.toSet() ?: setOf(500, 100, 0)
        )
    }
    var customStageInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.8f)),
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 720.dp)
                    .clickable(enabled = false) {}
                    .testTag("chainage_alarm_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                Text(
                    text = if (initialAlarm == null) "New Chainage Alarm" else "Edit Chainage Alarm",
                    color = c.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )

                OutlinedTextField(
                    value = chainageInput,
                    onValueChange = {
                        chainageInput = it
                        errorMessage = null
                    },
                    label = { Text("Target Chainage (e.g. 145+000)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next
                    ),
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { msg ->
                        { Text(msg, color = c.error) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chainage_alarm_target_input")
                )

                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = { Text("Label (Optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chainage_alarm_label_input")
                )

                // Road Side Selector
                Text("Side", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChainageAlarmSideFilter.entries.forEach { option ->
                        val active = sideFilter == option
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) c.accent.copy(alpha = 0.2f) else c.secondarySurface,
                            border = BorderStroke(
                                1.dp,
                                if (active) c.accent else c.subtleSeparator.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { sideFilter = option }
                                .testTag("chainage_alarm_side_${option.storageKey}")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                                Text(
                                    text = option.label,
                                    color = if (active) c.accent else c.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Travel Direction Selector
                Text("Travel Direction", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChainageAlarmDirectionFilter.entries.forEach { option ->
                        val active = directionFilter == option
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) c.accent.copy(alpha = 0.2f) else c.secondarySurface,
                            border = BorderStroke(
                                1.dp,
                                if (active) c.accent else c.subtleSeparator.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { directionFilter = option }
                                .testTag("chainage_alarm_dir_${option.storageKey}")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                                Text(
                                    text = option.label,
                                    color = if (active) c.accent else c.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Alert Distances Before Target
                Text("Alert Before Target", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                val allStagesToShow = remember(selectedStages) {
                    (ChainageAlarmItem.PRESET_STAGE_DISTANCES_METRES + selectedStages)
                        .distinct()
                        .sortedDescending()
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    allStagesToShow.chunked(3).forEach { stageRow ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            stageRow.forEach { stageM ->
                                val active = stageM in selectedStages
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) c.accent.copy(alpha = 0.2f) else c.secondarySurface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) c.accent else c.subtleSeparator.copy(alpha = 0.6f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            val next = if (active) selectedStages - stageM else selectedStages + stageM
                                            if (next.isNotEmpty()) selectedStages = next
                                        }
                                        .testTag("chainage_alarm_stage_$stageM")
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                                        Text(
                                            text = if (stageM == 0) "Arrival" else "$stageM m",
                                            color = if (active) c.accent else c.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            repeat(3 - stageRow.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customStageInput,
                        onValueChange = { ch -> customStageInput = ch.filter { it.isDigit() }.take(5) },
                        label = { Text("Custom (m)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chainage_alarm_custom_stage_input")
                    )
                    OutlinedButton(
                        onClick = {
                            val parsed = customStageInput.toIntOrNull()
                            if (parsed != null && parsed in 0..10_000) {
                                selectedStages = selectedStages + parsed
                                customStageInput = ""
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_add_custom_stage_button")
                    ) {
                        Text("Add")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_cancel_button")
                    ) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val parsedChainage = parseForgivingChainage(chainageInput)
                            if (parsedChainage == null) {
                                errorMessage = "Enter a valid chainage such as 145+000"
                                return@Button
                            }
                            val item = ChainageAlarmItem(
                                id = initialAlarm?.id ?: java.util.UUID.randomUUID().toString(),
                                label = labelInput.trim(),
                                targetChainageMetres = parsedChainage.metres,
                                sideFilter = sideFilter,
                                directionFilter = directionFilter,
                                stageDistancesMetres = selectedStages.toList().sortedDescending(),
                                enabled = initialAlarm?.enabled ?: true,
                                createdAtMs = initialAlarm?.createdAtMs ?: System.currentTimeMillis()
                            )
                            onSave(item)
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_save_button")
                    ) {
                        Text("Save Alarm")
                    }
                    }
                }
            }
        }
    }
}

internal fun parseForgivingChainage(rawInput: String): Chainage? {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return null
    Chainage.parse(trimmed)?.let { return it }
    val normalized = trimmed.replace(",", "").replace("CH", "", ignoreCase = true).trim()
    if (normalized.all { it.isDigit() }) {
        val metres = normalized.toLongOrNull() ?: return null
        return if (metres >= 0L) Chainage(metres) else null
    }
    normalized.toDoubleOrNull()?.let { kmDecimal ->
        if (kmDecimal >= 0.0) {
            return Chainage((kmDecimal * 1000.0).toLong())
        }
    }
    return null
}
