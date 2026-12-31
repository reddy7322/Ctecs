package com.example.ui.tools

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmLifecycleState
import com.example.ui.theme.pencilDraftingSheetBackground
import com.example.model.ChainageAlarmSettings
import com.example.navigation.ChainageAlarmLivePhase
import com.example.navigation.ChainageAlarmLiveStatus
import com.example.navigation.KmStoneMonitoringForegroundService
import com.example.ui.MainViewModel
import com.example.ui.ToastType
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.pencilPaperBackground

private sealed interface AlarmPopupTarget {
    data object Add : AlarmPopupTarget
    data class Edit(val alarm: ChainageAlarmItem) : AlarmPopupTarget
}

/**
 * Minimalist CTECS Chainage Alarm main screen.
 * Shows header ("CHAINAGE ALARM", live Current Chainage, "+ Add Alarm", Settings icon)
 * and a compact list of all saved alarms immediately below.
 * Add Alarm and Global Alarm Settings open separate compact popups.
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
    val isServiceRunning by viewModel.isKmStoneServiceRunning.collectAsStateWithLifecycle()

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

    var alarmPopupTarget by remember { mutableStateOf<AlarmPopupTarget?>(null) }
    var showGlobalSettings by remember { mutableStateOf(false) }
    var saveErrorMessage by remember { mutableStateOf<String?>(null) }
    var pendingBgCallback by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }

    val displayAlarms = remember(settings.alarms) { settings.alarms.distinctBy { it.id } }
    val focusedAlarmId by viewModel.focusedChainageAlarmId.collectAsStateWithLifecycle()

    LaunchedEffect(focusedAlarmId, displayAlarms) {
        val targetId = focusedAlarmId ?: return@LaunchedEffect
        val match = displayAlarms.firstOrNull { it.id == targetId }
        if (match != null) {
            alarmPopupTarget = AlarmPopupTarget.Edit(match)
        } else {
            viewModel.showToast("That chainage alarm is no longer available.", ToastType.WARNING)
        }
        viewModel.consumeFocusedChainageAlarm()
    }
    val currentChText = matchResult.chainage?.format() ?: "--+---"
    val hasLocPerm = KmStoneMonitoringForegroundService.hasLocationPermission(context)
    val hasNotifPerm = KmStoneMonitoringForegroundService.hasNotificationPermission(context)

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val cb = pendingBgCallback
        pendingBgCallback = null
        if (!granted) {
            viewModel.showToast("Notification permission needed for background alerts", ToastType.ERROR)
        }
        cb?.invoke(granted)
    }

    val requestNotificationOrComplete: ((Boolean) -> Unit) -> Unit = { callback ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingBgCallback = callback
            runCatching {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }.onFailure {
                pendingBgCallback = null
                callback(false)
            }
        } else {
            callback(true)
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val cb = pendingBgCallback
        pendingBgCallback = null
        if (!granted) {
            viewModel.showToast("Location permission required for chainage monitoring", ToastType.ERROR)
            cb?.invoke(false)
        } else if (cb != null) {
            requestNotificationOrComplete(cb)
        }
    }

    val requestBackgroundPermission: (Boolean, (Boolean) -> Unit) -> Unit = { desired, callback ->
        if (!desired) {
            callback(false)
        } else if (!KmStoneMonitoringForegroundService.hasLocationPermission(context)) {
            pendingBgCallback = callback
            runCatching {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }.onFailure {
                pendingBgCallback = null
                callback(false)
            }
        } else {
            requestNotificationOrComplete(callback)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilDraftingSheetBackground(enabled = true, isDarkGraphite = c.isDark)
                } else {
                    Modifier.background(c.background)
                }
            )
            .testTag("chainage_alarm_screen")
    ) {
        // Minimalist Header
        Surface(
            color = c.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CHAINAGE ALARM",
                        color = c.textPrimary,
                        fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilHeadingFontFamily else null,
                        fontSize = 15.sp,
                        fontWeight = if (c.isPencilArt) FontWeight.Normal else FontWeight.Bold,
                        letterSpacing = 0.9.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Current Chainage: $currentChText",
                        color = c.accent,
                        fontSize = 13.sp,
                        fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilNumeralFontFamily else FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("chainage_alarm_current_chainage")
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            saveErrorMessage = null
                            alarmPopupTarget = AlarmPopupTarget.Add
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = c.accent),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_add_button")
                    ) {
                        Icon(
                            imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.Add else Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Add Alarm",
                            fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilHandFontFamily else null,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    IconButton(
                        onClick = { showGlobalSettings = true },
                        modifier = Modifier.testTag("chainage_alarm_settings_button")
                    ) {
                        Icon(
                            imageVector = if (c.isPencilArt) com.example.ui.theme.pencilIconForMaterial(Icons.Default.Settings) else Icons.Default.Settings,
                            contentDescription = "Global Alarm Settings",
                            tint = c.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = c.subtleSeparator)

        // Compact global distance-interval summary bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (c.isPencilArt) Color.Transparent else c.background)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Alert Interval: Every ${ChainageAlarmSettings.formatIntervalLabel(settings.effectiveAlertIntervalMetres)}",
                color = c.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.testTag("chainage_alarm_interval_summary")
            )
            val serviceLabel = if (isServiceRunning) "Monitor Running" else "Monitor Stopped"
            Text(
                text = serviceLabel,
                color = if (isServiceRunning) c.success else c.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("chainage_alarm_service_status")
            )
        }
        HorizontalDivider(color = c.subtleSeparator)

        // Compact Alarm List
        if (displayAlarms.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp)
                    .testTag("chainage_alarm_empty_state"),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtToolIcons.ChainageAlarm else Icons.Default.NotificationsNone,
                        contentDescription = null,
                        tint = if (c.isPencilArt) c.textPrimary.copy(alpha = 0.72f) else c.textSecondary.copy(alpha = 0.5f),
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "No chainage alarms yet",
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tap + Add Alarm to set a target chainage",
                        color = c.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chainage_alarm_list"),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(displayAlarms, key = { it.id }) { alarm ->
                    CompactChainageAlarmRow(
                        alarm = alarm,
                        liveStatus = liveStatuses[alarm.id],
                        isServiceRunning = isServiceRunning,
                        hasRoute = activeRoute != null,
                        hasPermissions = hasLocPerm && hasNotifPerm,
                        onToggleEnabled = { enabled ->
                            viewModel.toggleChainageAlarmEnabled(alarm.id, enabled)
                        },
                        onEdit = {
                            saveErrorMessage = null
                            alarmPopupTarget = AlarmPopupTarget.Edit(alarm)
                        },
                        onDelete = {
                            viewModel.deleteChainageAlarm(alarm.id)
                        }
                    )
                    HorizontalDivider(
                        color = c.subtleSeparator,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }

    // Add / Edit Alarm compact popup
    alarmPopupTarget?.let { target ->
        val editingAlarm = (target as? AlarmPopupTarget.Edit)?.alarm
        ChainageAlarmEditorDialog(
            existingAlarm = editingAlarm,
            currentChainageFallback = currentChText,
            externalError = saveErrorMessage,
            onRequestBackgroundPermission = requestBackgroundPermission,
            onDismiss = {
                alarmPopupTarget = null
                saveErrorMessage = null
            },
            onSave = { targetMetres, bgEnabled ->
                val err = viewModel.saveSimpleChainageAlarm(
                    alarmId = editingAlarm?.id,
                    targetChainageMetres = targetMetres,
                    backgroundMonitoringEnabled = bgEnabled
                )
                if (err != null) {
                    saveErrorMessage = err
                } else {
                    saveErrorMessage = null
                    alarmPopupTarget = null
                }
            }
        )
    }

    // Global Alarm Settings compact popup
    if (showGlobalSettings) {
        val globalVoiceSettings by viewModel.globalVoiceSettings.collectAsStateWithLifecycle()
        val voiceEngineState by viewModel.voiceEngineState.collectAsStateWithLifecycle()
        GlobalChainageAlarmSettingsDialog(
            initialSettings = settings,
            isMonitoringServiceRunning = isServiceRunning,
            currentChainageText = currentChText,
            sampleTargetText = displayAlarms.firstOrNull { it.enabled }?.formattedTargetChainage
                ?: displayAlarms.firstOrNull()?.formattedTargetChainage
                ?: "168+400",
            globalVoiceSettings = globalVoiceSettings,
            voiceEngineState = voiceEngineState,
            onUpdateGlobalVoiceSettings = { transform -> viewModel.updateGlobalVoiceSettings(transform) },
            onRetryVoiceEngine = { viewModel.retryVoiceEngine() },
            onDismiss = { showGlobalSettings = false },
            onSave = { intervalM, voiceOn, src, uri, title, vol, vibrate ->
                val err = viewModel.saveGlobalChainageAlarmSettings(
                    alertIntervalMetres = intervalM,
                    voiceEnabled = voiceOn,
                    soundSource = src,
                    soundUri = uri,
                    soundTitle = title,
                    volumePercent = vol,
                    vibrateEnabled = vibrate
                )
                if (err != null) {
                    viewModel.showToast(err, ToastType.ERROR)
                } else {
                    showGlobalSettings = false
                    viewModel.showToast("Global alarm settings saved", ToastType.SUCCESS)
                }
            }
        )
    }
}

@Composable
private fun CompactChainageAlarmRow(
    alarm: ChainageAlarmItem,
    liveStatus: ChainageAlarmLiveStatus?,
    isServiceRunning: Boolean,
    hasRoute: Boolean,
    hasPermissions: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CtecsTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val effectiveState = alarm.effectiveLifecycleState()
    val statusBadgeLabel = when {
        effectiveState == ChainageAlarmLifecycleState.COMPLETED -> "DONE"
        effectiveState == ChainageAlarmLifecycleState.DISMISSED -> "DISMISSED"
        effectiveState == ChainageAlarmLifecycleState.TRIGGERED || alarm.targetReached -> "REACHED"
        !alarm.enabled || effectiveState == ChainageAlarmLifecycleState.DISABLED -> "PAUSED"
        else -> "ACTIVE"
    }
    val statusColor = when (statusBadgeLabel) {
        "ACTIVE" -> c.success
        "REACHED" -> c.warning
        "DONE", "DISMISSED" -> c.textSecondary
        else -> c.textSecondary
    }

    // Honest Background Monitoring status: NEVER report Active unless the FGS is actually running!
    val bgStatusText = when {
        !alarm.enabled || effectiveState.isTerminalOrInactive -> null
        !alarm.backgroundMonitoringEnabled -> "Background Monitoring: Off"
        !hasPermissions -> "Background Monitoring: Permission needed"
        !hasRoute -> "Background Monitoring: Waiting for route"
        isServiceRunning -> "Background Monitoring: Active"
        else -> "Background Monitoring: Stopped"
    }
    val bgStatusColor = when {
        bgStatusText == "Background Monitoring: Active" -> c.success
        bgStatusText?.contains("Permission") == true -> c.warning
        else -> c.textSecondary
    }

    val liveDetail = liveStatus?.takeIf {
        alarm.enabled &&
            it.phase != ChainageAlarmLivePhase.DISABLED &&
            it.phase != ChainageAlarmLivePhase.NO_ROUTE
    }?.statusDetail

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 10.dp)
            .testTag("chainage_alarm_row_${alarm.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = alarm.formattedTargetChainage,
                color = if (alarm.enabled) c.textPrimary else c.textSecondary,
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = statusColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
            ) {
                Text(
                    text = statusBadgeLabel,
                    color = statusColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (c.isPencilArt) {
                com.example.ui.theme.PencilSwitch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("chainage_alarm_toggle_${alarm.id}")
                )
            } else {
                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = c.accent
                    ),
                    modifier = Modifier.testTag("chainage_alarm_toggle_${alarm.id}")
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("chainage_alarm_menu_${alarm.id}")
                ) {
                    Icon(
                        imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.MoreVert else Icons.Default.MoreVert,
                        contentDescription = "Alarm options",
                        tint = c.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Edit") },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        },
                        modifier = Modifier.testTag("chainage_alarm_edit_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = c.error) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                        modifier = Modifier.testTag("chainage_alarm_delete_${alarm.id}")
                    )
                }
            }
        }

        if (bgStatusText != null || liveDetail != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (bgStatusText != null) {
                    Text(
                        text = bgStatusText,
                        color = bgStatusColor,
                        fontSize = 11.sp
                    )
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                if (liveDetail != null) {
                    Text(
                        text = liveDetail,
                        color = c.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
