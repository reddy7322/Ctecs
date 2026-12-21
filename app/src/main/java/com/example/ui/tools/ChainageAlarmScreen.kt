package com.example.ui.tools

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.ChainageAlarmAlertMode
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmLifecycleState
import com.example.model.ChainageAlarmSideFilter
import com.example.navigation.ChainageAlarmLivePhase
import com.example.navigation.ChainageAlarmLiveStatus
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import java.util.UUID

private val AlarmBg = Color(0xFF0A0E17)
private val AlarmHairline = Color(0x14FFFFFF)
private val AlarmMuted = Color(0xFF94A3B8)
private val AlarmSuccess = Color(0xFF10B981)
private val AlarmAmber = Color(0xFFF59E0B)
private val AlarmTriggered = Color(0xFFF97316)

private sealed interface AlarmEditorTarget {
    data object Add : AlarmEditorTarget
    data class Edit(val alarmId: String) : AlarmEditorTarget
}

/**
 * Ultra-minimalist Chainage Alarm screen.
 * Initial view displays only live chainage indicator, "+ Add Alarm", and compact alarm rows.
 * All configuration controls live inside a single expandable inline panel.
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

    val listState = rememberLazyListState()
    var editorTarget by remember { mutableStateOf<AlarmEditorTarget?>(null) }
    var saveErrorMessage by remember { mutableStateOf<String?>(null) }
    var pendingBgCallback by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val displayAlarms = remember(settings.alarms) { settings.alarms.distinctBy { it.id } }

    // Android Back collapses any expanded editor panel before navigating back to Tools
    BackHandler(enabled = editorTarget != null) {
        editorTarget = null
        saveErrorMessage = null
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val cb = pendingBgCallback
        pendingBgCallback = null
        if (!granted) {
            viewModel.showToast("Notification permission needed for background alerts", com.example.ui.ToastType.ERROR)
        }
        cb?.invoke(granted)
    }

    val requestNotificationOrComplete: ((Boolean) -> Unit) -> Unit = { callback ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingBgCallback = callback
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (e: Exception) {
                android.util.Log.e("ChainageAlarmScreen", "Unable to launch notification permission request", e)
                pendingBgCallback = null
                viewModel.showToast("Unable to request notification permission", com.example.ui.ToastType.ERROR)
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
        if (!granted) {
            val cb = pendingBgCallback
            pendingBgCallback = null
            viewModel.showToast("Location permission required for chainage monitoring", com.example.ui.ToastType.ERROR)
            cb?.invoke(false)
        } else {
            val cb = pendingBgCallback
            pendingBgCallback = null
            if (cb != null) {
                requestNotificationOrComplete(cb)
            }
        }
    }

    val requestBackgroundPermission: (Boolean, (Boolean) -> Unit) -> Unit = { desired, callback ->
        if (!desired) {
            callback(false)
        } else if (!com.example.navigation.KmStoneMonitoringForegroundService.hasLocationPermission(context)) {
            pendingBgCallback = callback
            try {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            } catch (e: Exception) {
                android.util.Log.e("ChainageAlarmScreen", "Unable to launch location permission request", e)
                pendingBgCallback = null
                viewModel.showToast("Unable to request location permission", com.example.ui.ToastType.ERROR)
                callback(false)
            }
        } else {
            requestNotificationOrComplete(callback)
        }
    }

    val currentChText = matchResult.chainage?.format() ?: "--+---"
    val sideText = matchResult.smartDirectionState?.confirmedBinarySide
        ?: matchResult.detectedSide.takeIf { it.equals("LHS", true) || it.equals("RHS", true) }
        ?: ""
    val dirArrow = when {
        matchResult.chainage == null -> ""
        matchResult.smartDirectionState?.isIncreasingChainage == false -> "↓"
        sideText.equals("RHS", ignoreCase = true) -> "↓"
        else -> "↑"
    }
    val statusDotColor = when {
        settings.hasActiveEnabledAlarms && settings.backgroundMonitoringEnabled && activeRoute != null -> AlarmSuccess
        settings.hasActiveEnabledAlarms && activeRoute != null -> c.accent
        activeRoute != null -> AlarmMuted
        else -> AlarmAmber
    }

    val alertModeShortLabel = when (settings.alertMode) {
        ChainageAlarmAlertMode.SOUND_ONLY -> "Sound"
        ChainageAlarmAlertMode.VOICE_ONLY -> "Voice"
        ChainageAlarmAlertMode.SOUND_AND_VOICE -> "Sound + Voice"
    }

    val applyDraftSave: (ChainageAlarmDraftResult) -> Unit = { draft ->
        val isNew = editorTarget == AlarmEditorTarget.Add
        val hasLocPerm = com.example.navigation.KmStoneMonitoringForegroundService.hasLocationPermission(context)
        val hasNotifPerm = com.example.navigation.KmStoneMonitoringForegroundService.hasNotificationPermission(context)
        val effectiveBg = draft.backgroundMonitoringEnabled && hasLocPerm && hasNotifPerm
        val err = viewModel.saveChainageAlarmDraft(
            alarm = draft.alarm,
            alertMode = draft.alertMode,
            soundSource = draft.soundSource,
            soundUri = draft.soundUri,
            soundTitle = draft.soundTitle,
            volumePercent = draft.volumePercent,
            vibrateEnabled = draft.vibrateEnabled,
            defaultAnnouncementDistanceMetres = draft.alertDistanceMetres,
            backgroundMonitoringEnabled = effectiveBg,
            isNewAlarm = isNew
        )
        if (err != null) {
            saveErrorMessage = err
            viewModel.showToast(err, com.example.ui.ToastType.ERROR)
        } else {
            saveErrorMessage = null
            editorTarget = null
            if (draft.backgroundMonitoringEnabled && (!hasLocPerm || !hasNotifPerm)) {
                val needed = when {
                    !hasLocPerm -> "Alarm saved. Grant Location permission to activate monitoring."
                    else -> "Alarm saved. Grant Notification permission for background alerts."
                }
                viewModel.showToast(needed, com.example.ui.ToastType.INFO)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AlarmBg)
            .testTag("chainage_alarm_screen")
    ) {
        // Ultra-compact top strip: live chainage indicator + "+ Add Alarm"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(statusDotColor, CircleShape)
                        .testTag("chainage_alarm_status_dot")
                )
                Text(
                    text = currentChText,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    modifier = Modifier.testTag("chainage_alarm_live_chainage")
                )
                if (sideText.isNotEmpty() || dirArrow.isNotEmpty()) {
                    Text(
                        text = listOfNotNull(
                            sideText.takeIf { it.isNotEmpty() },
                            dirArrow.takeIf { it.isNotEmpty() }
                        ).joinToString(" "),
                        color = AlarmMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = c.accent.copy(alpha = 0.16f),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        saveErrorMessage = null
                        editorTarget = if (editorTarget == AlarmEditorTarget.Add) null else AlarmEditorTarget.Add
                    }
                    .testTag("chainage_alarm_add_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add Alarm",
                        tint = c.accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Add Alarm",
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }

        HorizontalDivider(color = AlarmHairline)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 84.dp)
        ) {
            // Single expandable panel slot for Add Alarm
            item(key = "add_editor_slot") {
                AnimatedVisibility(
                    visible = editorTarget == AlarmEditorTarget.Add,
                    enter = expandVertically(tween(200)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                ) {
                    ChainageAlarmInlineEditor(
                        initialAlarm = null,
                        currentSettings = settings,
                        suggestedChainageMetres = matchResult.chainage?.metres,
                        externalErrorMessage = saveErrorMessage,
                        onRequestBackgroundMonitoring = requestBackgroundPermission,
                        onCancel = {
                            saveErrorMessage = null
                            editorTarget = null
                        },
                        onSave = applyDraftSave,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }

            if (displayAlarms.isEmpty() && editorTarget != AlarmEditorTarget.Add) {
                item(key = "empty_state") {
                    Text(
                        text = "No alarms",
                        color = Color(0xFF64748B),
                        fontSize = 12.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp)
                            .testTag("chainage_alarm_empty_state")
                    )
                }
            } else {
                items(
                    items = displayAlarms,
                    key = { it.id }
                ) { alarm ->
                    val isEditingThis = editorTarget == AlarmEditorTarget.Edit(alarm.id)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MinimalChainageAlarmRow(
                            alarm = alarm,
                            status = liveStatuses[alarm.id],
                            alertModeLabel = alertModeShortLabel,
                            snoozeMinutes = settings.snoozeDurationMinutes,
                            accent = c.accent,
                            errorColor = c.error,
                            onRowClick = {
                                saveErrorMessage = null
                                editorTarget = if (isEditingThis) null else AlarmEditorTarget.Edit(alarm.id)
                            },
                            onToggleEnabled = { enabled ->
                                viewModel.toggleChainageAlarmEnabled(alarm.id, enabled)
                            },
                            onEdit = {
                                saveErrorMessage = null
                                editorTarget = AlarmEditorTarget.Edit(alarm.id)
                            },
                            onDuplicate = {
                                val duplicate = alarm.copy(
                                    id = UUID.randomUUID().toString(),
                                    createdAtMs = System.currentTimeMillis()
                                ).markReactivated()
                                val err = viewModel.saveChainageAlarmDraft(duplicate, isNewAlarm = true)
                                if (err != null) {
                                    viewModel.showToast(err, com.example.ui.ToastType.ERROR)
                                }
                            },
                            onRearm = {
                                viewModel.resetChainageAlarmTriggers(alarm.id)
                            },
                            onSnooze = { viewModel.snoozeChainageAlarm(alarm.id) },
                            onDismiss = { viewModel.dismissChainageAlarm(alarm.id) },
                            onDelete = {
                                if (isEditingThis) {
                                    saveErrorMessage = null
                                    editorTarget = null
                                }
                                viewModel.deleteChainageAlarm(alarm.id)
                            }
                        )

                        AnimatedVisibility(
                            visible = isEditingThis,
                            enter = expandVertically(tween(200)) + fadeIn(tween(150)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                        ) {
                            ChainageAlarmInlineEditor(
                                initialAlarm = alarm,
                                currentSettings = settings,
                                suggestedChainageMetres = matchResult.chainage?.metres,
                                externalErrorMessage = saveErrorMessage,
                                onRequestBackgroundMonitoring = requestBackgroundPermission,
                                onCancel = {
                                    saveErrorMessage = null
                                    editorTarget = null
                                },
                                onSave = applyDraftSave,
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }

                        HorizontalDivider(color = AlarmHairline)
                    }
                }
            }
        }
    }
}

@Composable
private fun MinimalChainageAlarmRow(
    alarm: ChainageAlarmItem,
    status: ChainageAlarmLiveStatus?,
    alertModeLabel: String,
    snoozeMinutes: Int,
    accent: Color,
    errorColor: Color,
    onRowClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onRearm: () -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val effectiveState = alarm.effectiveLifecycleState()
    val (badgeText, badgeColor) = remember(effectiveState, status?.phase, alarm.enabled) {
        when {
            effectiveState == ChainageAlarmLifecycleState.DISMISSED ->
                "Dismissed" to Color(0xFF94A3B8)
            effectiveState == ChainageAlarmLifecycleState.COMPLETED ->
                "Completed" to Color(0xFF64748B)
            !alarm.enabled || effectiveState == ChainageAlarmLifecycleState.DISABLED ->
                "Paused" to Color(0xFF64748B)
            effectiveState == ChainageAlarmLifecycleState.SNOOZED ->
                "Snoozed" to accent
            effectiveState == ChainageAlarmLifecycleState.TRIGGERED ->
                "Triggered" to AlarmTriggered
            status?.phase == ChainageAlarmLivePhase.APPROACHING ||
                status?.phase == ChainageAlarmLivePhase.ARRIVED ->
                "Approaching" to AlarmAmber
            else ->
                "Active" to AlarmSuccess
        }
    }

    val primaryDistance = alarm.normalizedStagesDescending.firstOrNull { it > 0 }
        ?.let { ChainageAlarmItem.formatStageLabel(it) }
        ?: "Arrival"
    val sideLabel = when (alarm.sideFilter) {
        ChainageAlarmSideFilter.ANY -> "Both Sides"
        ChainageAlarmSideFilter.LHS -> "LHS"
        ChainageAlarmSideFilter.RHS -> "RHS"
    }
    val summaryLine = "$primaryDistance · $sideLabel · $alertModeLabel"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRowClick)
            .testTag("chainage_alarm_card_${alarm.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = alarm.formattedTargetChainage,
                        color = if (alarm.enabled) Color.White else Color(0xFF64748B),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = badgeColor.copy(alpha = 0.16f),
                        modifier = Modifier.testTag("chainage_alarm_badge_${alarm.id}")
                    ) {
                        Text(
                            text = badgeText,
                            color = badgeColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                        )
                    }
                    if (alarm.label.isNotBlank()) {
                        Text(
                            text = alarm.label,
                            color = AlarmMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = summaryLine,
                    color = AlarmMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Switch(
                checked = alarm.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier
                    .scale(0.8f)
                    .testTag("chainage_alarm_toggle_${alarm.id}")
            )

            Box {
                IconButton(
                    onClick = { showMenu = true },
                    modifier = Modifier.testTag("chainage_alarm_menu_${alarm.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Alarm menu",
                        tint = AlarmMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Edit", fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            onEdit()
                        },
                        modifier = Modifier.testTag("chainage_alarm_edit_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate", fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            onDuplicate()
                        },
                        modifier = Modifier.testTag("chainage_alarm_duplicate_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text(if (alarm.enabled) "Pause" else "Resume", fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            onToggleEnabled(!alarm.enabled)
                        },
                        modifier = Modifier.testTag("chainage_alarm_pause_resume_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Re-arm", fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            onRearm()
                        },
                        modifier = Modifier.testTag("chainage_alarm_rearm_${alarm.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", fontSize = 13.sp, color = errorColor) },
                        onClick = {
                            showMenu = false
                            onDelete()
                        },
                        modifier = Modifier.testTag("chainage_alarm_delete_${alarm.id}")
                    )
                }
            }
        }

        // Inline compact Snooze / Dismiss controls appear only while actively triggered/snoozed
        AnimatedVisibility(
            visible = effectiveState == ChainageAlarmLifecycleState.TRIGGERED ||
                effectiveState == ChainageAlarmLifecycleState.SNOOZED,
            enter = expandVertically(tween(150)) + fadeIn(tween(120)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (effectiveState == ChainageAlarmLifecycleState.TRIGGERED) {
                    TextButton(
                        onClick = onSnooze,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chainage_alarm_snooze_${alarm.id}")
                    ) {
                        Text(
                            text = "Snooze ${snoozeMinutes.coerceIn(1, 60)}m",
                            color = accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chainage_alarm_dismiss_${alarm.id}")
                ) {
                    Text(
                        text = "Dismiss",
                        color = AlarmTriggered,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
            }
        }
    }
}
