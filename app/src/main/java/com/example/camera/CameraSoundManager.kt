package com.example.camera

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.SystemClock
import com.example.model.CameraSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Metadata representation of an available system or device sound.
 */
data class DeviceSoundItem(
    val title: String,
    val uriString: String,
    val isDefault: Boolean = false,
    val isNone: Boolean = false
)

/**
 * Centralized Device Sounds Manager for CTECS Camera.
 *
 * Provides:
 * - Configurable sounds for Photo Capture, Video Start, Video Stop, Focus, and UI Feedback.
 * - Device sound discovery via [RingtoneManager].
 * - Pre-selection sound preview.
 * - Respect for device ringer mode (Silent/Vibrate), Do Not Disturb, and platform camera shutter requirements.
 * - Non-overlapping and debounced sound playback.
 */
object CameraSoundManager {

    const val OPTION_DEFAULT = "Default"
    const val OPTION_NONE = "None"
    const val OPTION_DEVICE = "Device"

    const val DEFAULT_OPTION_DEFAULT = "Default"
    const val DEFAULT_OPTION_MUTE = "None"
    const val DEFAULT_OPTION_DEVICE = "Device"

    private val soundScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var mediaActionSound: MediaActionSound? = null

    @Volatile
    private var lastPhotoSoundMs = 0L
    @Volatile
    private var lastVideoStartSoundMs = 0L
    @Volatile
    private var lastVideoStopSoundMs = 0L
    @Volatile
    private var lastFocusSoundMs = 0L
    @Volatile
    private var lastUiSoundMs = 0L

    @Volatile
    private var activePreviewRingtone: Ringtone? = null

    private fun getMediaActionSound(): MediaActionSound {
        return mediaActionSound ?: synchronized(this) {
            mediaActionSound ?: MediaActionSound().also {
                try {
                    it.load(MediaActionSound.SHUTTER_CLICK)
                    it.load(MediaActionSound.START_VIDEO_RECORDING)
                    it.load(MediaActionSound.STOP_VIDEO_RECORDING)
                    it.load(MediaActionSound.FOCUS_COMPLETE)
                } catch (_: Throwable) {}
                mediaActionSound = it
            }
        }
    }

    /**
     * Queries available device notification and system sounds.
     */
    fun queryAvailableDeviceSounds(context: Context): List<DeviceSoundItem> {
        val soundList = mutableListOf<DeviceSoundItem>()

        try {
            val ringtoneMgr = RingtoneManager(context.applicationContext).apply {
                setType(RingtoneManager.TYPE_NOTIFICATION)
            }
            val cursor = ringtoneMgr.cursor
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                    val uri = ringtoneMgr.getRingtoneUri(cursor.position)
                    if (!title.isNullOrBlank() && uri != null) {
                        soundList.add(DeviceSoundItem(title = title, uriString = uri.toString()))
                    }
                }
            }
        } catch (_: Throwable) {}

        // Fallback or additional system ringtones if notification list was empty
        if (soundList.isEmpty()) {
            try {
                val ringtoneMgr = RingtoneManager(context.applicationContext).apply {
                    setType(RingtoneManager.TYPE_RINGTONE)
                }
                val cursor = ringtoneMgr.cursor
                if (cursor != null) {
                    var count = 0
                    while (cursor.moveToNext() && count < 10) {
                        val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                        val uri = ringtoneMgr.getRingtoneUri(cursor.position)
                        if (!title.isNullOrBlank() && uri != null) {
                            soundList.add(DeviceSoundItem(title = title, uriString = uri.toString()))
                            count++
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        return soundList
    }

    /**
     * Plays an immediate preview of a sound item before saving.
     */
    fun previewSound(context: Context, soundItem: DeviceSoundItem, category: String) {
        stopPreview()
        if (soundItem.isNone) return

        soundScope.launch {
            try {
                if (soundItem.isDefault) {
                    when (category.lowercase()) {
                        "photo", "shutter" -> getMediaActionSound().play(MediaActionSound.SHUTTER_CLICK)
                        "video_start" -> getMediaActionSound().play(MediaActionSound.START_VIDEO_RECORDING)
                        "video_stop" -> getMediaActionSound().play(MediaActionSound.STOP_VIDEO_RECORDING)
                        "focus" -> getMediaActionSound().play(MediaActionSound.FOCUS_COMPLETE)
                        "ui", "feedback" -> {
                            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                            audioManager?.playSoundEffect(AudioManager.FX_KEY_CLICK)
                        }
                        else -> getMediaActionSound().play(MediaActionSound.SHUTTER_CLICK)
                    }
                } else if (soundItem.uriString.isNotBlank()) {
                    val uri = Uri.parse(soundItem.uriString)
                    val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                    if (ringtone != null) {
                        ringtone.audioAttributes = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        activePreviewRingtone = ringtone
                        ringtone.play()
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Stops any currently playing preview sound.
     */
    fun stopPreview() {
        try {
            activePreviewRingtone?.let {
                if (it.isPlaying) it.stop()
            }
            activePreviewRingtone = null
        } catch (_: Throwable) {}
    }

    /**
     * Smart playback for Photo Capture Sound.
     * Called strictly after successful capture callback.
     */
    fun playPhotoCaptureSound(context: Context, settings: CameraSettings?) {
        val effectiveSettings = settings ?: CameraSettings()
        if (!effectiveSettings.captureSound || effectiveSettings.photoCaptureSoundOption.equals("None", ignoreCase = true)) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastPhotoSoundMs < 120L) return
        lastPhotoSoundMs = now

        soundScope.launch {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val isSilentOrVibrate = audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT ||
                    audioManager?.ringerMode == AudioManager.RINGER_MODE_VIBRATE

                if (effectiveSettings.photoCaptureSoundOption.equals("Default", ignoreCase = true) ||
                    effectiveSettings.photoCaptureSoundUri.isBlank()
                ) {
                    getMediaActionSound().play(MediaActionSound.SHUTTER_CLICK)
                } else {
                    if (isSilentOrVibrate) return@launch
                    val uri = Uri.parse(effectiveSettings.photoCaptureSoundUri)
                    val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                    ringtone?.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone?.play()
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Smart playback for Video Start Sound.
     */
    fun playVideoStartSound(context: Context, settings: CameraSettings?) {
        val effectiveSettings = settings ?: CameraSettings()
        if (effectiveSettings.videoStartSoundOption.equals("None", ignoreCase = true)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVideoStartSoundMs < 200L) return
        lastVideoStartSoundMs = now

        soundScope.launch {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT) return@launch

                if (effectiveSettings.videoStartSoundOption.equals("Default", ignoreCase = true) ||
                    effectiveSettings.videoStartSoundUri.isBlank()
                ) {
                    getMediaActionSound().play(MediaActionSound.START_VIDEO_RECORDING)
                } else {
                    val uri = Uri.parse(effectiveSettings.videoStartSoundUri)
                    val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                    ringtone?.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone?.play()
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Smart playback for Video Stop Sound.
     */
    fun playVideoStopSound(context: Context, settings: CameraSettings?) {
        val effectiveSettings = settings ?: CameraSettings()
        if (effectiveSettings.videoStopSoundOption.equals("None", ignoreCase = true)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVideoStopSoundMs < 200L) return
        lastVideoStopSoundMs = now

        soundScope.launch {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT) return@launch

                if (effectiveSettings.videoStopSoundOption.equals("Default", ignoreCase = true) ||
                    effectiveSettings.videoStopSoundUri.isBlank()
                ) {
                    getMediaActionSound().play(MediaActionSound.STOP_VIDEO_RECORDING)
                } else {
                    val uri = Uri.parse(effectiveSettings.videoStopSoundUri)
                    val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                    ringtone?.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone?.play()
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Smart playback for Focus Sound.
     */
    fun playFocusSound(context: Context, settings: CameraSettings?) {
        val effectiveSettings = settings ?: CameraSettings()
        if (effectiveSettings.focusSoundOption.equals("None", ignoreCase = true)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastFocusSoundMs < 250L) return
        lastFocusSoundMs = now

        soundScope.launch {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT ||
                    audioManager?.ringerMode == AudioManager.RINGER_MODE_VIBRATE
                ) return@launch

                if (effectiveSettings.focusSoundOption.equals("Default", ignoreCase = true) ||
                    effectiveSettings.focusSoundUri.isBlank()
                ) {
                    getMediaActionSound().play(MediaActionSound.FOCUS_COMPLETE)
                } else {
                    val uri = Uri.parse(effectiveSettings.focusSoundUri)
                    val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                    ringtone?.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone?.play()
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Smart playback for Camera UI Feedback Sound.
     */
    fun playUiFeedbackSound(context: Context, settings: CameraSettings?) {
        val effectiveSettings = settings ?: CameraSettings()
        if (effectiveSettings.uiFeedbackSoundOption.equals("None", ignoreCase = true)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastUiSoundMs < 80L) return
        lastUiSoundMs = now

        soundScope.launch {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT) return@launch

                if (effectiveSettings.uiFeedbackSoundOption.equals("Default", ignoreCase = true) ||
                    effectiveSettings.uiFeedbackSoundUri.isBlank()
                ) {
                    audioManager?.playSoundEffect(AudioManager.FX_KEY_CLICK)
                } else {
                    val uri = Uri.parse(effectiveSettings.uiFeedbackSoundUri)
                    val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                    ringtone?.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone?.play()
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Releases system sound resources.
     */
    fun release() {
        stopPreview()
        synchronized(this) {
            try {
                mediaActionSound?.release()
            } catch (_: Throwable) {}
            mediaActionSound = null
        }
    }
}
