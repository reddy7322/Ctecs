package com.example.navigation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles Dismiss and Snooze notification actions for individual Chainage Alarms even when
 * the CTECS UI is closed, minimized, or removed from Recent Apps.
 */
class ChainageAlarmActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val alarmId = intent.getStringExtra(ChainageAlarmFeedbackManager.EXTRA_ALARM_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return

        val appCtx = context.applicationContext
        // Silence audio/TTS and clear notification immediately before async persistence completes
        ChainageAlarmFeedbackManager.stopActiveAlertPlayback()
        ChainageAlarmFeedbackManager.cancelAlarmNotification(appCtx, alarmId)

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (action) {
                    ChainageAlarmFeedbackManager.ACTION_DISMISS_ALARM -> {
                        ChainageAlarmFeedbackManager.dismissAlarm(appCtx, alarmId)
                    }
                    ChainageAlarmFeedbackManager.ACTION_SNOOZE_ALARM -> {
                        ChainageAlarmFeedbackManager.snoozeAlarm(appCtx, alarmId)
                    }
                }
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }
}

/**
 * Restores persistent background Chainage Alarm / KM Stone monitoring after device restart or
 * app update ONLY when active, non-dismissed alarms exist and Android permits FGS start.
 * Dismissed one-shot alarms are never auto-reactivated.
 */
class ChainageAlarmBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                CtecsNavigationTelemetryHub.ensureInitialized(appCtx, forceReload = true)
                val prefs = PreferencesManager(appCtx)
                val alarmSettings = prefs.getInitialChainageAlarmSettings()
                val kmStoneSettings = prefs.getInitialKmStoneAlertSettings()

                val hasEligibleAlarm = alarmSettings.hasActiveEnabledAlarms &&
                    alarmSettings.backgroundMonitoringEnabled
                val hasKmMonitoring = kmStoneSettings.enabled &&
                    kmStoneSettings.backgroundMonitoringEnabled &&
                    kmStoneSettings.persistentNotificationEnabled

                if (shouldResumeAfterBoot(hasEligibleAlarm, hasKmMonitoring)) {
                    KmStoneMonitoringForegroundService.syncBootRecovery(appCtx)
                }
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }

    companion object {
        fun shouldResumeAfterBoot(
            hasEligibleActiveAlarm: Boolean,
            hasKmStoneMonitoring: Boolean
        ): Boolean = hasEligibleActiveAlarm || hasKmStoneMonitoring
    }
}
