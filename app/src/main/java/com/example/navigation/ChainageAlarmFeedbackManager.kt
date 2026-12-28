package com.example.navigation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.PreferencesManager
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSoundSource
import com.example.model.VoiceAnnouncementRequest
import com.example.model.VoicePriority
import com.example.voice.CtecsVoiceManager

/**
 * Handles sound, vibration, TextToSpeech voice announcements, and Android notifications
 * for CTECS Chainage Alarms. Safely skips audible playback when device audio recording is active.
 */
object ChainageAlarmFeedbackManager {

    const val CHANNEL_ID = "ctecs_chainage_alarm_alerts"
    const val NOTIFICATION_ID_BASE = 4150

    const val ACTION_DISMISS_ALARM = "com.example.action.CHAINAGE_ALARM_DISMISS"
    const val ACTION_SNOOZE_ALARM = "com.example.action.CHAINAGE_ALARM_SNOOZE"
    const val EXTRA_ALARM_ID = "extra_chainage_alarm_id"
    const val EXTRA_ALARM_STAGE = "extra_chainage_alarm_stage"
    const val EXTRA_OPEN_CHAINAGE_ALARM = "extra_open_chainage_alarm"

    private const val REQUEST_SALT_OPEN = 1
    private const val REQUEST_SALT_DISMISS = 2
    private const val REQUEST_SALT_SNOOZE = 3
    private const val VOICE_MODULE = "chainage_alarm"

    fun notificationIdForAlarm(alarmId: String): Int {
        return NOTIFICATION_ID_BASE + (alarmId.hashCode() and 0x7F)
    }

    private fun requestCodeFor(alarmId: String, salt: Int): Int {
        return ((alarmId.hashCode() and 0x0FFF) * 10) + salt
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "Chainage Alarm Alerts",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Voice & chime alerts when approaching target highway chainages"
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                        setSound(null, null)
                        enableVibration(false)
                        setShowBadge(true)
                    }
                    nm.createNotificationChannel(channel)
                }
            } catch (t: Throwable) {
                android.util.Log.w("ChainageAlarmFeedback", "Failed to ensure notification channel", t)
            }
        }
    }

    fun buildAlarmNotification(
        context: Context,
        event: ChainageAlarmTriggerEvent,
        snoozeMinutes: Int = ChainageAlarmSettings.DEFAULT_SNOOZE_MINUTES
    ): Notification {
        val title = if (event.isArrival) {
            "Target Reached · ${event.alarm.formattedTargetChainage}"
        } else {
            "Chainage Alert · ${event.alarm.formattedTargetChainage}"
        }
        val detailLine = if (event.isArrival) {
            "Current: ${event.currentFormattedChainage} · Target: ${event.alarm.formattedTargetChainage}"
        } else {
            "Current: ${event.currentFormattedChainage} · Target: ${event.alarm.formattedTargetChainage} · ${ChainageAlarmEngine.formatDistanceShort(event.remainingMetres)} left"
        }
        val collapsedText = if (event.isArrival) {
            "Target reached · Current ${event.currentFormattedChainage}"
        } else {
            "Current ${event.currentFormattedChainage} · ${ChainageAlarmEngine.formatDistanceShort(event.remainingMetres)} left"
        }
        val expandedText = if (event.voiceAnnouncementText.isNotBlank()) {
            "${event.voiceAnnouncementText}\n$detailLine"
        } else {
            detailLine
        }

        val openPending = NotificationNavigationManager.createPendingIntent(
            context = context,
            request = NotificationNavigationRequest(
                notificationId = notificationIdForAlarm(event.alarm.id),
                notificationType = if (event.isArrival) "target_chainage_reached" else "target_chainage_alert",
                destination = NotificationDestination.TARGET_CHAINAGE_ALERT,
                alarmId = event.alarm.id,
                chainageText = event.alarm.formattedTargetChainage,
                actionLabel = "view_alarm"
            ),
            requestCode = requestCodeFor(event.alarm.id, REQUEST_SALT_OPEN)
        )

        val dismissIntent = Intent(context, ChainageAlarmActionReceiver::class.java).apply {
            action = ACTION_DISMISS_ALARM
            putExtra(EXTRA_ALARM_ID, event.alarm.id)
            putExtra(EXTRA_ALARM_STAGE, event.stageMetres)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            requestCodeFor(event.alarm.id, REQUEST_SALT_DISMISS),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val accent = if (event.isArrival) {
            CtecsNotificationBranding.ALERT_ARRIVAL_COLOR
        } else {
            CtecsNotificationBranding.ALERT_WARNING_COLOR
        }

        return CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(context, CHANNEL_ID),
            context,
            accent
        )
            .setContentTitle(title)
            .setContentText(collapsedText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(title)
                    .bigText(expandedText)
            )
            .setContentIntent(openPending)
            .setAutoCancel(false)
            .setSilent(true)
            .setShowWhen(true)
            .setWhen(event.timestampMs)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .addAction(0, "View Alarm", openPending)
            .addAction(0, "Dismiss", dismissPending)
            .build()
    }

    fun dispatchTrigger(
        context: Context,
        event: ChainageAlarmTriggerEvent,
        settings: ChainageAlarmSettings,
        isRecordingActive: Boolean = false,
        isTestDispatch: Boolean = false
    ) {
        if (!isTestDispatch) {
            // Final race-guard against simultaneous dismissal/snooze/disable
            val liveAlarm = CtecsNavigationTelemetryHub.chainageAlarmSettings.value.alarms
                .firstOrNull { it.id == event.alarm.id }
            if (liveAlarm != null && (!liveAlarm.isEligibleForMonitoring() || liveAlarm.isSnoozed(event.timestampMs))) {
                return
            }
        }

        postNotificationIfPermitted(context, event, settings.snoozeDurationMinutes)

        if (isRecordingActive && !isTestDispatch) return

        if (settings.vibrateEnabled) {
            runCatching {
                KmStoneAlertFeedbackManager.triggerVibrationWaveform(
                    context = context,
                    timings = settings.vibrationPattern.defaultTimingsMs,
                    intensity = com.example.model.KmVibrationIntensity.HIGH
                )
            }.onFailure {
                android.util.Log.w("ChainageAlarmFeedback", "Vibration dispatch failed", it)
            }
        }

        if (settings.alertMode.playsSound && settings.soundSource != ChainageAlarmSoundSource.SILENT) {
            runCatching {
                val handledByDeviceSound = ChainageAlarmSoundManager.playAlarmSound(
                    context = context,
                    settings = settings,
                    isPreview = isTestDispatch
                )
                if (!handledByDeviceSound) {
                    KmStoneAlertFeedbackManager.triggerAlertSound(
                        context = context,
                        soundOption = settings.soundOption,
                        customSoundUri = "",
                        volumePercent = settings.volumePercent,
                        bypassSilentCheckForPreview = isTestDispatch
                    )
                }
            }.onFailure {
                android.util.Log.w("ChainageAlarmFeedback", "Sound dispatch failed", it)
            }
        }

        if (settings.alertMode.speaksVoice) {
            speakAnnouncement(
                context = context,
                message = event.voiceAnnouncementText,
                alarmId = event.alarm.id,
                isPreview = isTestDispatch,
                gpsTimestampMs = if (isTestDispatch) null else event.timestampMs
            )
        }
    }

    fun triggerTestAlarm(
        context: Context,
        alarm: ChainageAlarmItem,
        settings: ChainageAlarmSettings,
        previewStageMetres: Int = alarm.normalizedStagesDescending.firstOrNull() ?: 500
    ): ChainageAlarmTriggerEvent {
        val isArrival = previewStageMetres <= 0
        val sampleCurrentM = if (isArrival) {
            alarm.targetChainageMetres
        } else {
            (alarm.targetChainageMetres - previewStageMetres.toLong()).coerceAtLeast(0L)
        }
        val event = ChainageAlarmTriggerEvent(
            alarm = alarm,
            stageMetres = previewStageMetres,
            isArrival = isArrival,
            remainingMetres = previewStageMetres.toLong().coerceAtLeast(0L),
            currentChainageMetres = sampleCurrentM,
            currentFormattedChainage = com.example.model.Chainage(sampleCurrentM).format(),
            directionSide = alarm.sideFilter.label,
            travelDirectionLabel = alarm.directionFilter.label,
            voiceAnnouncementText = ChainageAlarmEngine.formatVoiceAnnouncement(
                targetFormatted = alarm.formattedTargetChainage,
                stageMetres = previewStageMetres,
                isArrival = isArrival
            ),
            timestampMs = System.currentTimeMillis()
        )
        dispatchTrigger(
            context = context,
            event = event,
            settings = settings,
            isRecordingActive = false,
            isTestDispatch = true
        )
        return event
    }

    fun stopActiveAlertPlayback() {
        runCatching {
            ChainageAlarmSoundManager.stopPlayback()
            CtecsVoiceManager.stop(VOICE_MODULE)
        }
    }

    fun cancelAlarmNotification(context: Context, alarmId: String) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(notificationIdForAlarm(alarmId))
        }
    }

    suspend fun markAlarmTriggered(
        context: Context,
        event: ChainageAlarmTriggerEvent
    ): ChainageAlarmSettings {
        val appCtx = context.applicationContext
        val updated = PreferencesManager(appCtx).editChainageAlarmSettings { current ->
            current.withAlarmMilestoneProgress(
                alarmId = event.alarm.id,
                currentChainageMetres = event.currentChainageMetres,
                milestoneMetres = event.milestoneChainageMetres,
                nextMilestoneMetres = event.nextMilestoneMetres,
                isArrival = event.isArrival,
                remainingStageMetres = event.stageMetres,
                nowMs = event.timestampMs
            )
        }
        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = updated)
        return updated
    }

    fun previewVoiceAnnouncement(
        context: Context,
        currentChainageFormatted: String = "167+900",
        targetChainageFormatted: String = "168+400",
        remainingMetres: Long = 500L
    ) {
        val message = ChainageAlarmEngine.formatVoiceAnnouncement(
            targetFormatted = targetChainageFormatted,
            stageMetres = remainingMetres.toInt(),
            remainingMetres = remainingMetres,
            isArrival = remainingMetres <= 0L,
            currentFormatted = currentChainageFormatted
        )
        CtecsVoiceManager.preview(context, message)
    }

    suspend fun dismissAlarm(
        context: Context,
        alarmId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmSettings {
        val appCtx = context.applicationContext
        stopActiveAlertPlayback()
        cancelAlarmNotification(appCtx, alarmId)
        CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(alarmId)
        if (CtecsNavigationTelemetryHub.lastChainageAlarmEvent.value?.alarm?.id == alarmId) {
            CtecsNavigationTelemetryHub.recordChainageAlarmEvent(null)
        }

        val updated = PreferencesManager(appCtx).editChainageAlarmSettings { current ->
            current.withDismissedAlarm(alarmId, nowMs)
        }
        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = updated)

        val shouldKeepService = KmStoneMonitoringForegroundService.shouldServiceStayActive(
            kmStoneSettings = CtecsNavigationTelemetryHub.kmStoneAlertSettings.value,
            chainageAlarmSettings = updated,
            hasActiveRoute = CtecsNavigationTelemetryHub.activeRoute.value != null
        )
        if (!shouldKeepService && !updated.hasActiveEnabledAlarms) {
            KmStoneMonitoringForegroundService.syncServiceState(appCtx, enabled = false)
        }
        return updated
    }

    suspend fun snoozeAlarm(
        context: Context,
        alarmId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmSettings {
        val appCtx = context.applicationContext
        stopActiveAlertPlayback()
        cancelAlarmNotification(appCtx, alarmId)

        val updated = PreferencesManager(appCtx).editChainageAlarmSettings { current ->
            current.withSnoozedAlarm(alarmId, nowMs)
        }
        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = updated)
        return updated
    }

    fun speakAnnouncement(
        context: Context,
        message: String,
        alarmId: String? = null,
        isPreview: Boolean = false,
        gpsTimestampMs: Long? = null
    ) {
        if (message.isBlank()) return
        val categoryKey = if (!alarmId.isNullOrBlank()) "chainage_alarm_$alarmId" else "chainage_alarm"
        CtecsVoiceManager.announce(
            context = context,
            request = VoiceAnnouncementRequest(
                text = message,
                priority = VoicePriority.CRITICAL,
                sourceModule = VOICE_MODULE,
                dedupKey = "${categoryKey}_$message",
                cooldownMs = if (isPreview) 0L else 3_000L,
                replaceCategoryKey = categoryKey,
                gpsTimestampMs = gpsTimestampMs,
                isPreview = isPreview,
                ignoreMicRecordingGuard = isPreview
            )
        )
    }

    fun shutdown() {
        runCatching {
            ChainageAlarmSoundManager.stopPlayback()
            CtecsVoiceManager.stop(VOICE_MODULE)
        }
    }

    private fun postNotificationIfPermitted(
        context: Context,
        event: ChainageAlarmTriggerEvent,
        snoozeMinutes: Int
    ): Boolean {
        if (!LockScreenNavigationService.hasNotificationPermission(context)) return false
        return try {
            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
            val notifId = notificationIdForAlarm(event.alarm.id)
            nm.notify(notifId, buildAlarmNotification(context, event, snoozeMinutes))
            true
        } catch (_: Throwable) {
            false
        }
    }
}
