package com.example.navigation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.model.ChainageAlarmAlertMode
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSoundSource
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Handles sound, vibration, TextToSpeech voice announcements, and Android notifications
 * for CTECS Chainage Alarms. Safely skips audible playback when device audio recording is active.
 */
object ChainageAlarmFeedbackManager {

    const val CHANNEL_ID = "ctecs_chainage_alarm_alerts"
    const val NOTIFICATION_ID_BASE = 4150

    private val ttsRef = AtomicReference<TextToSpeech?>(null)
    @Volatile
    private var ttsReady = false
    @Volatile
    private var pendingUtterance: String? = null

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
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
        }
    }

    fun buildAlarmNotification(
        context: Context,
        event: ChainageAlarmTriggerEvent
    ): Notification {
        val title = if (event.isArrival) {
            "Target Reached · ${event.alarm.formattedTargetChainage}"
        } else {
            "Chainage Alert · ${event.alarm.formattedTargetChainage}"
        }
        val labelPrefix = event.alarm.label.trim().takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
        val detailLine = if (event.isArrival) {
            "${labelPrefix}At CH ${event.currentFormattedChainage} · ${event.directionSide}"
        } else {
            "${labelPrefix}${event.remainingMetres} m left · CH ${event.currentFormattedChainage} · ${event.directionSide}"
        }
        val collapsedText = event.voiceAnnouncementText.trim().ifBlank { detailLine }
        val expandedText = if (detailLine.isNotBlank() && !collapsedText.equals(detailLine, ignoreCase = true)) {
            "$collapsedText\n$detailLine"
        } else {
            collapsedText
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_BASE + (event.alarm.id.hashCode() and 0xFF),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val accent = if (event.isArrival) {
            CtecsNotificationBranding.ALERT_ARRIVAL_COLOR
        } else {
            CtecsNotificationBranding.ALERT_WARNING_COLOR
        }

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ctecs_nav)
            .setColor(accent)
            .setLargeIcon(CtecsNotificationBranding.getBrandLargeIcon(context))
            .setContentTitle(title)
            .setContentText(collapsedText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(title)
                    .bigText(expandedText)
            )
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setSilent(true)
            .setShowWhen(true)
            .setWhen(event.timestampMs)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .build()
    }

    fun dispatchTrigger(
        context: Context,
        event: ChainageAlarmTriggerEvent,
        settings: ChainageAlarmSettings,
        isRecordingActive: Boolean = false,
        isTestDispatch: Boolean = false
    ) {
        postNotificationIfPermitted(context, event)

        if (isRecordingActive && !isTestDispatch) return

        if (settings.vibrateEnabled) {
            KmStoneAlertFeedbackManager.triggerVibrationWaveform(
                context = context,
                timings = settings.vibrationPattern.defaultTimingsMs,
                intensity = com.example.model.KmVibrationIntensity.HIGH
            )
        }

        if (settings.alertMode.playsSound && settings.soundSource != ChainageAlarmSoundSource.SILENT) {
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
        }

        if (settings.alertMode.speaksVoice) {
            speakAnnouncement(context, event.voiceAnnouncementText)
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

    fun speakAnnouncement(context: Context, message: String) {
        if (message.isBlank()) return
        try {
            val appCtx = context.applicationContext
            val existing = ttsRef.get()
            if (existing != null && ttsReady) {
                existing.speak(message, TextToSpeech.QUEUE_FLUSH, null, "ctecs_chainage_alarm")
                return
            }
            pendingUtterance = message
            if (existing == null) {
                val created = TextToSpeech(appCtx) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsRef.get()?.let { engine ->
                            engine.language = Locale.US
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                engine.setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build()
                                )
                            }
                            ttsReady = true
                            val pending = pendingUtterance
                            pendingUtterance = null
                            if (!pending.isNullOrBlank()) {
                                engine.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "ctecs_chainage_alarm")
                            }
                        }
                    }
                }
                if (!ttsRef.compareAndSet(null, created)) {
                    created.shutdown()
                }
            }
        } catch (_: Throwable) {
            // Safe no-op in headless/Robolectric environments without TTS service
        }
    }

    fun shutdown() {
        runCatching {
            ChainageAlarmSoundManager.stopPlayback()
            ttsRef.getAndSet(null)?.let {
                it.stop()
                it.shutdown()
            }
            ttsReady = false
            pendingUtterance = null
        }
    }

    private fun postNotificationIfPermitted(
        context: Context,
        event: ChainageAlarmTriggerEvent
    ): Boolean {
        if (!LockScreenNavigationService.hasNotificationPermission(context)) return false
        return try {
            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
            val notifId = NOTIFICATION_ID_BASE + (event.alarm.id.hashCode() and 0x7F)
            nm.notify(notifId, buildAlarmNotification(context, event))
            true
        } catch (_: Throwable) {
            false
        }
    }
}
