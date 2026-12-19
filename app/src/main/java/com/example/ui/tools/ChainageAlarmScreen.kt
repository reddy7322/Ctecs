package com.example.ui.tools

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.ChainageAlarmAlertMode
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmLifecycleState
import com.example.model.ChainageAlarmSoundSource
import com.example.navigation.ChainageAlarmEngine
import com.example.navigation.ChainageAlarmLivePhase
import com.example.navigation.ChainageAlarmLiveStatus
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme

private val AlarmBg = Color(0xFF0B0D12)
private val AlarmCardBg = Color(0xFF131822)
private val AlarmBorder = Color(0x1EFFFFFF)
private val AlarmAmber = Color(0xFFF59E0B)

/**
 * Ultra-minimalist, dark glass-inspired Chainage Alarm screen.
 * Preserves 100% of existing GPS/KMZ chainage engine, background monitoring service,
 * notifications, TTS voice announcements, and duplicate-trigger prevention.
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

    val upcomingAlarmPair = remember(settings.alarms, liveStatuses) {
        settings.alarms
            .filter { it.enabled }
            .mapNotNull { alarm ->
                val status = liveStatuses[alarm.id] ?: return@mapNotNull null
                if (status.phase == ChainageAlarmLivePhase.APPROACHING ||
                    status.phase == ChainageAlarmLivePhase.ARRIVED
                ) {
                    alarm to status
                } else null
            }
            .minByOrNull { it.second.distanceMetres ?: Long.MAX_VALUE }
    }

    var editingAlarm by remember { mutableStateOf<ChainageAlarmItem?>(null) }
    var showEditorDialog by remember { mutableStateOf(false) }
    var showSoundPickerSheet by remember { mutableStateOf(false) }
    var showCustomDistanceDialog by remember { mutableStateOf(false) }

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
            .background(AlarmBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("chainage_alarm_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Live Chainage Hero + Master ON/OFF + Compact Actions
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = AlarmCardBg,
            border = BorderStroke(1.dp, AlarmBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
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
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(
                                        color = when {
                                            !settings.masterEnabled -> Color(0xFF475569)
                                            activeRoute != null -> c.accent
                                            else -> AlarmAmber
                                        },
                                        shape = CircleShape
                                    )
                            )
                            Text(
                                text = if (activeRoute != null) "LIVE" else "NO ROUTE",
                                color = if (activeRoute != null) Color(0xFF94A3B8) else AlarmAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = currentChText,
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .alignByBaseline()
                                    .testTag("chainage_alarm_live_chainage")
                            )
                            Text(
                                text = "$sideText · $dirLabel",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.alignByBaseline()
                            )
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            editingAlarm = null
                            showEditorDialog = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1.15f)
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_add_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add Alarm",
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Add Alarm", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }

                    OutlinedButton(
                        onClick = { viewModel.triggerTestChainageAlarm() },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0x2AFFFFFF)),
                        modifier = Modifier
                            .weight(0.75f)
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_test_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Test Alarm",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Test", color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    }
                }
            }
        }

        // 2. Smart Upcoming Alarm Compact Amber Card (live distance updates)
        AnimatedVisibility(visible = upcomingAlarmPair != null) {
            upcomingAlarmPair?.let { (alarm, status) ->
                val isArrived = status.phase == ChainageAlarmLivePhase.ARRIVED
                val badgeColor = if (isArrived) c.success else AlarmAmber
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = badgeColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.42f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chainage_alarm_upcoming_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .background(badgeColor.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = "Upcoming alarm",
                                tint = badgeColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            val remainLabel = status.distanceMetres?.let {
                                if (isArrived) "Target reached" else "${ChainageAlarmEngine.formatDistanceShort(it)} remaining"
                            } ?: status.statusDetail
                            Text(
                                text = "$remainLabel · ${alarm.formattedTargetChainage}",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${alarm.formattedTargetChainage} | ${alarm.sideFilter.label} | ${alarm.directionFilter.label}",
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Last Triggered / Test Event Banner
        lastEvent?.let { evt ->
            val evtColor = if (evt.isArrival) c.success else AlarmAmber
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = evtColor.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, evtColor.copy(alpha = 0.38f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chainage_alarm_last_event_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = evtColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = evt.voiceAnnouncementText,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${evt.alarm.formattedTargetChainage} · ${evt.directionSide} · ${evt.travelDirectionLabel}",
                            color = Color(0xFF94A3B8),
                            fontSize = 10.5.sp
                        )
                    }
                }
            }
        }

        // 3. Smart Alert Mode + Alarm Sound + Announcement Distance + Background Monitoring
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = AlarmCardBg,
            border = BorderStroke(1.dp, AlarmBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Compact 3-option animated Alert Mode selector: Sound | Voice | Both
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0C1018))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    ChainageAlarmAlertMode.entries.forEach { mode ->
                        val selected = settings.alertMode == mode
                        val bgColor by animateColorAsState(
                            targetValue = if (selected) c.accent.copy(alpha = 0.22f) else Color.Transparent,
                            animationSpec = tween(160),
                            label = "alert_mode_bg"
                        )
                        val shortLabel = when (mode) {
                            ChainageAlarmAlertMode.SOUND_ONLY -> "Sound"
                            ChainageAlarmAlertMode.VOICE_ONLY -> "Voice"
                            ChainageAlarmAlertMode.SOUND_AND_VOICE -> "Both"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(bgColor)
                                .clickable {
                                    viewModel.updateChainageAlarmSettings { it.copy(alertMode = mode) }
                                }
                                .testTag("chainage_alarm_mode_${mode.storageKey}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = shortLabel,
                                    color = if (selected) Color.White else Color(0xFF94A3B8),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(width = if (selected) 16.dp else 0.dp, height = 2.dp)
                                        .background(c.accent, RoundedCornerShape(1.dp))
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF1D2432))

                // Compact Alarm Sound selector row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSoundPickerSheet = true }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("chainage_alarm_sound_row"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .background(c.accent.copy(alpha = 0.16f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (settings.soundSource == ChainageAlarmSoundSource.SILENT) {
                                    Icons.Default.VolumeOff
                                } else {
                                    Icons.Default.MusicNote
                                },
                                contentDescription = "Alarm Sound",
                                tint = c.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Alarm Sound",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Selected: ${settings.resolvedSoundDisplayName}",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Change",
                            color = c.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = Color(0xFF1D2432))

                // Compact Announcement Distance Selector: 100 m, 250 m, 500 m, 1 km, 2 km, Custom
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Alert Distance",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = ChainageAlarmItem.formatStageLabel(settings.defaultAnnouncementDistanceMetres),
                            color = c.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ChainageAlarmItem.ANNOUNCEMENT_PRESET_DISTANCES_METRES.forEach { dist ->
                            val selected = settings.defaultAnnouncementDistanceMetres == dist
                            CompactDistanceChip(
                                label = ChainageAlarmItem.formatStageLabel(dist),
                                selected = selected,
                                accent = c.accent,
                                onClick = {
                                    viewModel.updateChainageAlarmSettings {
                                        it.withDefaultAnnouncementDistance(dist)
                                    }
                                },
                                modifier = Modifier.testTag("alarm_distance_preset_$dist")
                            )
                        }
                        val isCustom = settings.defaultAnnouncementDistanceMetres !in
                            ChainageAlarmItem.ANNOUNCEMENT_PRESET_DISTANCES_METRES
                        CompactDistanceChip(
                            label = if (isCustom) {
                                "${settings.defaultAnnouncementDistanceMetres} m"
                            } else {
                                "Custom"
                            },
                            selected = isCustom,
                            accent = c.accent,
                            onClick = { showCustomDistanceDialog = true },
                            modifier = Modifier.testTag("alarm_distance_preset_custom")
                        )
                    }
                }

                HorizontalDivider(color = Color(0xFF1D2432))

                // Background Monitoring switch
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
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Screen-off & minimized alerts",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = settings.backgroundMonitoringEnabled,
                        onCheckedChange = toggleBackgroundMonitoring,
                        modifier = Modifier.testTag("chainage_alarm_background_switch")
                    )
                }
            }
        }

        // 4. Saved Alarms Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Saved Alarms (${settings.alarms.size})",
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (settings.alarms.isNotEmpty()) {
                TextButton(
                    onClick = { viewModel.resetChainageAlarmTriggers() },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Re-arm", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (settings.alarms.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = AlarmCardBg,
                border = BorderStroke(1.dp, AlarmBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chainage_alarm_empty_state")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Alarm,
                        contentDescription = null,
                        tint = Color(0xFF475569),
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = "No alarms yet",
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        } else {
            settings.alarms.forEach { alarm ->
                ChainageAlarmRowCard(
                    alarm = alarm,
                    status = liveStatuses[alarm.id],
                    snoozeMinutes = settings.snoozeDurationMinutes,
                    onToggleEnabled = { enabled ->
                        viewModel.toggleChainageAlarmEnabled(alarm.id, enabled)
                    },
                    onDismiss = { viewModel.dismissChainageAlarm(alarm.id) },
                    onSnooze = { viewModel.snoozeChainageAlarm(alarm.id) },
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
            defaultAnnouncementDistanceMetres = settings.defaultAnnouncementDistanceMetres,
            onDismiss = { showEditorDialog = false },
            onSave = { savedAlarm ->
                viewModel.saveChainageAlarm(savedAlarm)
                showEditorDialog = false
            }
        )
    }

    if (showSoundPickerSheet) {
        ChainageAlarmSoundPickerSheet(
            settings = settings,
            onUpdateSettings = { transform ->
                viewModel.updateChainageAlarmSettings(transform)
            },
            onDismiss = { showSoundPickerSheet = false }
        )
    }

    if (showCustomDistanceDialog) {
        CustomAnnouncementDistanceDialog(
            initialDistanceMetres = settings.defaultAnnouncementDistanceMetres,
            onDismiss = { showCustomDistanceDialog = false },
            onApply = { metres ->
                viewModel.updateChainageAlarmSettings {
                    it.withDefaultAnnouncementDistance(metres)
                }
                showCustomDistanceDialog = false
            }
        )
    }
}

@Composable
private fun CompactDistanceChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.2f) else Color(0xFF1A202D),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accent else Color(0x16FFFFFF)
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFFCBD5E1),
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ChainageAlarmRowCard(
    alarm: ChainageAlarmItem,
    status: ChainageAlarmLiveStatus?,
    snoozeMinutes: Int,
    onToggleEnabled: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSnooze: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CtecsTheme.colors
    var showMenu by remember { mutableStateOf(false) }
    val effectiveState = alarm.effectiveLifecycleState()
    val badgeInfo = remember(effectiveState, status?.phase, alarm.enabled) {
        when {
            effectiveState == ChainageAlarmLifecycleState.DISMISSED ->
                "Dismissed" to Color(0xFF94A3B8)
            effectiveState == ChainageAlarmLifecycleState.COMPLETED ->
                "Completed" to Color(0xFF64748B)
            !alarm.enabled || effectiveState == ChainageAlarmLifecycleState.DISABLED ->
                "Paused" to Color(0xFF64748B)
            effectiveState == ChainageAlarmLifecycleState.SNOOZED ->
                "Snoozed" to Color(0xFF38BDF8)
            effectiveState == ChainageAlarmLifecycleState.TRIGGERED ->
                "Triggered" to Color(0xFFF97316)
            status?.phase == ChainageAlarmLivePhase.APPROACHING ||
                status?.phase == ChainageAlarmLivePhase.ARRIVED ->
                "Approaching" to AlarmAmber
            else ->
                "Active" to Color(0xFF10B981)
        }
    }
    val phaseColor = when (status?.phase) {
        ChainageAlarmLivePhase.ARRIVED -> c.success
        ChainageAlarmLivePhase.TRIGGERED -> Color(0xFFF97316)
        ChainageAlarmLivePhase.SNOOZED -> Color(0xFF38BDF8)
        ChainageAlarmLivePhase.APPROACHING,
        ChainageAlarmLivePhase.SIDE_MISMATCH,
        ChainageAlarmLivePhase.DIRECTION_MISMATCH,
        ChainageAlarmLivePhase.GPS_WEAK -> AlarmAmber
        ChainageAlarmLivePhase.DISMISSED -> Color(0xFF94A3B8)
        else -> Color(0xFF64748B)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AlarmCardBg,
        border = BorderStroke(
            1.dp,
            when {
                effectiveState == ChainageAlarmLifecycleState.TRIGGERED -> Color(0x66F97316)
                effectiveState == ChainageAlarmLifecycleState.SNOOZED -> Color(0x4438BDF8)
                alarm.enabled -> AlarmBorder
                else -> Color(0x10FFFFFF)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chainage_alarm_card_${alarm.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = alarm.formattedTargetChainage,
                            color = if (alarm.enabled) Color.White else Color(0xFF64748B),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeInfo.second.copy(alpha = 0.16f),
                            border = BorderStroke(0.5.dp, badgeInfo.second.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("chainage_alarm_badge_${alarm.id}")
                        ) {
                            Text(
                                text = badgeInfo.first,
                                color = badgeInfo.second,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (alarm.label.isNotBlank()) {
                            Text(
                                text = alarm.label,
                                color = Color(0xFF94A3B8),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    val stageText = alarm.normalizedStagesDescending.joinToString(", ") {
                        ChainageAlarmItem.formatStageLabel(it)
                    }
                    Text(
                        text = "${alarm.sideFilter.label} · ${alarm.directionFilter.label} · $stageText",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (status != null) {
                        Text(
                            text = status.statusDetail,
                            color = phaseColor,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("chainage_alarm_toggle_${alarm.id}")
                )

                Box {
                IconButton(
                    onClick = { showMenu = true },
                    modifier = Modifier.testTag("chainage_alarm_menu_${alarm.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Alarm options",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(19.dp)
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Test", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.VolumeUp, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            onTest()
                        },
                        modifier = Modifier.testTag("chainage_alarm_test_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Edit", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            onEdit()
                        },
                        modifier = Modifier.testTag("chainage_alarm_edit_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", fontSize = 13.sp, color = c.error) },
                        leadingIcon = {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = c.error)
                        },
                        onClick = {
                            showMenu = false
                            onDelete()
                        },
                        modifier = Modifier.testTag("chainage_alarm_delete_${alarm.id}")
                    )
                }
            }
            }

            AnimatedVisibility(
                visible = effectiveState == ChainageAlarmLifecycleState.TRIGGERED ||
                    effectiveState == ChainageAlarmLifecycleState.SNOOZED
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (effectiveState == ChainageAlarmLifecycleState.TRIGGERED) {
                        OutlinedButton(
                            onClick = onSnooze,
                            border = BorderStroke(1.dp, Color(0x6638BDF8)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("chainage_alarm_snooze_${alarm.id}")
                        ) {
                            Text(
                                text = "Snooze ${snoozeMinutes.coerceIn(1, 60)}m",
                                color = Color(0xFF38BDF8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_dismiss_${alarm.id}")
                    ) {
                        Text(
                            text = "Dismiss",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomAnnouncementDistanceDialog(
    initialDistanceMetres: Int,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    val c = CtecsTheme.colors
    var input by remember { mutableStateOf(initialDistanceMetres.toString()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131822),
        title = {
            Text("Custom Distance", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { ch ->
                    input = ch.filter { it.isDigit() }.take(5)
                    error = null
                },
                label = { Text("Metres (50–10000)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = error != null,
                supportingText = error?.let { { Text(it, color = c.error) } },
                modifier = Modifier.testTag("custom_distance_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val value = input.toIntOrNull()
                    if (value == null || value !in 50..10_000) {
                        error = "Enter 50 to 10000 m"
                    } else {
                        onApply(value)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = c.accent),
                modifier = Modifier.testTag("custom_distance_apply_button")
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color(0xFF94A3B8))
            }
        }
    )
}
