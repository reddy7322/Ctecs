package com.example.navigation

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSoundSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Result of resolving the active alarm sound URI, including fallback status
 * when a previously selected custom audio file has been deleted or revoked.
 */
data class ResolvedAlarmSound(
    val uri: Uri?,
    val displayTitle: String,
    val usedFallback: Boolean = false
)

/**
 * Device-native alarm tone & custom audio manager for Chainage Alarms.
 * - Uses Android RingtoneManager pickers (alarm, notification, ringtone) and SAF audio URIs.
 * - Zero broad storage permissions required.
 * - Respects AudioFocus, prevents overlapping playback, supports preview/stop, and falls back
 *   gracefully to the default system alarm tone if a custom audio URI becomes unavailable.
 */
object ChainageAlarmSoundManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playbackLock = Any()

    private var activeRingtone: Ringtone? = null
    private var activeAudioManager: AudioManager? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private var autoStopJob: Job? = null

    private val _isPreviewPlaying = MutableStateFlow(false)
    val isPreviewPlaying: StateFlow<Boolean> = _isPreviewPlaying.asStateFlow()

    /**
     * Builds an Android native RingtoneManager picker intent for the requested tone category.
     */
    fun buildSystemTonePickerIntent(
        source: ChainageAlarmSoundSource,
        existingUriString: String
    ): Intent {
        val ringtoneType = when (source) {
            ChainageAlarmSoundSource.DEVICE_ALARM -> RingtoneManager.TYPE_ALARM
            ChainageAlarmSoundSource.NOTIFICATION_TONE -> RingtoneManager.TYPE_NOTIFICATION
            ChainageAlarmSoundSource.RINGTONE -> RingtoneManager.TYPE_RINGTONE
            else -> RingtoneManager.TYPE_ALARM
        }
        val title = when (source) {
            ChainageAlarmSoundSource.DEVICE_ALARM -> "Select Alarm Tone"
            ChainageAlarmSoundSource.NOTIFICATION_TONE -> "Select Notification Tone"
            ChainageAlarmSoundSource.RINGTONE -> "Select Ringtone"
            else -> "Select Alarm Sound"
        }
        val existingUri = existingUriString.takeIf { it.isNotBlank() }?.let {
            runCatching { Uri.parse(it) }.getOrNull()
        }
        return Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, ringtoneType)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, title)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            if (existingUri != null) {
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri)
            }
        }
    }

    /**
     * Attempts to persist read permission for a SAF-picked custom audio URI.
     */
    fun persistCustomAudioPermission(context: Context, uri: Uri) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Provider may not offer persistable grants; playback falls back safely if revoked later.
        } catch (_: Exception) {
        }
    }

    /**
     * Resolves a human-readable tone/file title from RingtoneManager or OpenableColumns without
     * hardcoding any device ringtone filenames.
     */
    fun resolveUriDisplayTitle(context: Context, uri: Uri?, fallback: String): String {
        if (uri == null) return fallback
        try {
            if (uri.scheme == "content") {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)?.trim()
                        if (!name.isNullOrBlank()) {
                            return name.substringBeforeLast('.').ifBlank { name }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return try {
            val title = RingtoneManager.getRingtone(context, uri)?.getTitle(context)?.trim()
            if (!title.isNullOrBlank()) title else fallback
        } catch (_: Exception) {
            fallback
        }
    }

    /**
     * Verifies whether a selected content/file URI is still readable on this device.
     */
    fun isUriAccessible(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            try {
                RingtoneManager.getRingtone(context, uri) != null
            } catch (_: Exception) {
                false
            }
        }
    }

    /**
     * Resolves the effective alarm sound URI for playback, automatically falling back to the
     * device default system alarm if a custom or removed URI is no longer accessible.
     */
    fun resolveEffectiveAlarmSound(
        context: Context,
        settings: ChainageAlarmSettings
    ): ResolvedAlarmSound {
        if (settings.soundSource == ChainageAlarmSoundSource.SILENT) {
            return ResolvedAlarmSound(uri = null, displayTitle = "Silent", usedFallback = false)
        }

        val defaultAlarmUri = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        }.getOrNull()

        if (settings.soundSource == ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM ||
            settings.soundUri.isBlank()
        ) {
            val label = settings.soundTitle.ifBlank {
                resolveUriDisplayTitle(context, defaultAlarmUri, "Default System Alarm")
            }
            return ResolvedAlarmSound(uri = defaultAlarmUri, displayTitle = label, usedFallback = false)
        }

        val parsed = runCatching { Uri.parse(settings.soundUri) }.getOrNull()
        if (parsed != null && isUriAccessible(context, parsed)) {
            val label = settings.soundTitle.ifBlank {
                resolveUriDisplayTitle(context, parsed, settings.soundSource.label)
            }
            return ResolvedAlarmSound(uri = parsed, displayTitle = label, usedFallback = false)
        }

        // Deleted / revoked custom audio or missing system tone -> safe fallback to system default
        val fallbackLabel = resolveUriDisplayTitle(context, defaultAlarmUri, "Default System Alarm")
        return ResolvedAlarmSound(
            uri = defaultAlarmUri,
            displayTitle = fallbackLabel,
            usedFallback = true
        )
    }

    /**
     * Plays the configured alarm tone with AudioFocus management and overlap prevention.
     * Returns true if playback started via Android RingtoneManager, false if caller should fall
     * back to synthesized chime (or if Silent).
     */
    fun playAlarmSound(
        context: Context,
        settings: ChainageAlarmSettings,
        isPreview: Boolean = false,
        maxDurationMs: Long = if (isPreview) 4_500L else 6_000L
    ): Boolean {
        if (settings.soundSource == ChainageAlarmSoundSource.SILENT) {
            stopPlayback()
            return true
        }
        val gain = (settings.volumePercent.coerceIn(0, 100) / 100f).coerceIn(0f, 1f)
        if (gain <= 0.01f) {
            stopPlayback()
            return true
        }

        val resolved = try {
            resolveEffectiveAlarmSound(context, settings)
        } catch (t: Throwable) {
            android.util.Log.w("ChainageAlarmSound", "Failed to resolve alarm sound URI", t)
            return false
        }
        val uri = resolved.uri ?: return false

        stopPlayback()
        return try {
            val appCtx = context.applicationContext
            val audioMgr = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val ringtone = RingtoneManager.getRingtone(appCtx, uri) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                ringtone.audioAttributes = attrs
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.volume = gain
                ringtone.isLooping = false
            }

            requestTransientAudioFocus(audioMgr, attrs)
            synchronized(playbackLock) {
                activeRingtone = ringtone
                activeAudioManager = audioMgr
                if (isPreview) _isPreviewPlaying.value = true
                ringtone.play()
                autoStopJob?.cancel()
                autoStopJob = scope.launch {
                    delay(maxDurationMs)
                    stopPlayback()
                }
            }
            true
        } catch (t: Throwable) {
            android.util.Log.w("ChainageAlarmSound", "Alarm sound playback failed for $uri", t)
            stopPlayback()
            false
        }
    }

    fun stopPlayback() {
        synchronized(playbackLock) {
            autoStopJob?.cancel()
            autoStopJob = null
            runCatching {
                activeRingtone?.let {
                    if (it.isPlaying) it.stop()
                }
            }
            activeRingtone = null
            abandonAudioFocus()
            _isPreviewPlaying.value = false
        }
    }

    private fun requestTransientAudioFocus(audioMgr: AudioManager?, attrs: AudioAttributes) {
        if (audioMgr == null) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                audioMgr.requestAudioFocus(req)
                activeFocusRequest = req
            } else {
                @Suppress("DEPRECATION")
                audioMgr.requestAudioFocus(
                    null,
                    AudioManager.STREAM_ALARM,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun abandonAudioFocus() {
        val audioMgr = activeAudioManager
        val req = activeFocusRequest
        activeFocusRequest = null
        activeAudioManager = null
        if (audioMgr == null) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && req != null) {
                audioMgr.abandonAudioFocusRequest(req)
            } else {
                @Suppress("DEPRECATION")
                audioMgr.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }
}
