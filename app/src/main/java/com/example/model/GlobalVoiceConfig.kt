package com.example.model

import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Global announcement priorities enforced by [com.example.voice.CtecsVoiceManager].
 * Lower [level] values represent higher urgency.
 */
enum class VoicePriority(val level: Int, val label: String) {
    CRITICAL(1, "Critical Alarm & Safety"),
    NAVIGATION(2, "Navigation Instruction"),
    MILESTONE(3, "Chainage Milestone"),
    SURVEY_CAMERA(4, "Survey & Camera"),
    INFO(5, "General Info")
}

/**
 * Current runtime health state of the central TTS engine.
 */
enum class VoiceEngineStatus {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    LANGUAGE_MISSING,
    VOICE_UNSUPPORTED,
    ERROR
}

/**
 * Language choice discovered from the active Android TTS engine.
 */
data class VoiceLanguageOption(
    val languageTag: String,
    val displayLabel: String
)

/**
 * Installed voice choice discovered from the active Android TTS engine.
 */
data class VoiceOption(
    val name: String,
    val displayLabel: String,
    val languageTag: String,
    val isNetworkRequired: Boolean = false
)

/**
 * Single persisted voice configuration shared across every CTECS module, screen,
 * and background foreground service.
 */
data class GlobalVoiceSettings(
    val enabled: Boolean = true,
    val criticalAlertsBypassVoiceOff: Boolean = true,
    val languageTag: String = "",
    val voiceName: String = "",
    val speechRate: Float = DEFAULT_SPEECH_RATE,
    val pitch: Float = DEFAULT_PITCH,
    val volumePercent: Int = DEFAULT_VOLUME_PERCENT
) {
    fun normalized(): GlobalVoiceSettings = copy(
        languageTag = languageTag.trim(),
        voiceName = voiceName.trim(),
        speechRate = speechRate.takeIf { it.isFinite() }?.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE) ?: DEFAULT_SPEECH_RATE,
        pitch = pitch.takeIf { it.isFinite() }?.coerceIn(MIN_PITCH, MAX_PITCH) ?: DEFAULT_PITCH,
        volumePercent = volumePercent.coerceIn(0, 100)
    )

    fun toJsonString(): String {
        val clean = normalized()
        return JSONObject().apply {
            put("enabled", clean.enabled)
            put("criticalAlertsBypassVoiceOff", clean.criticalAlertsBypassVoiceOff)
            put("languageTag", clean.languageTag)
            put("voiceName", clean.voiceName)
            put("speechRate", clean.speechRate.toDouble())
            put("pitch", clean.pitch.toDouble())
            put("volumePercent", clean.volumePercent)
        }.toString()
    }

    companion object {
        const val MIN_SPEECH_RATE = 0.5f
        const val MAX_SPEECH_RATE = 2.0f
        const val DEFAULT_SPEECH_RATE = 1.0f

        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
        const val DEFAULT_PITCH = 1.0f

        const val DEFAULT_VOLUME_PERCENT = 100

        fun defaultSettings(): GlobalVoiceSettings = GlobalVoiceSettings()

        fun fromJsonString(raw: String?): GlobalVoiceSettings {
            if (raw.isNullOrBlank()) return defaultSettings()
            return try {
                val obj = JSONObject(raw)
                val defaults = defaultSettings()
                GlobalVoiceSettings(
                    enabled = obj.optBoolean("enabled", defaults.enabled),
                    criticalAlertsBypassVoiceOff = obj.optBoolean(
                        "criticalAlertsBypassVoiceOff",
                        defaults.criticalAlertsBypassVoiceOff
                    ),
                    languageTag = obj.optString("languageTag", defaults.languageTag),
                    voiceName = obj.optString("voiceName", defaults.voiceName),
                    speechRate = obj.optDouble("speechRate", defaults.speechRate.toDouble()).toFloat(),
                    pitch = obj.optDouble("pitch", defaults.pitch.toDouble()).toFloat(),
                    volumePercent = obj.optInt("volumePercent", defaults.volumePercent)
                ).normalized()
            } catch (_: Exception) {
                defaultSettings()
            }
        }
    }
}

/**
 * Observable diagnostic state emitted by [com.example.voice.CtecsVoiceManager].
 * Never reports fake speech success when initialization or playback fails.
 */
data class VoiceEngineState(
    val status: VoiceEngineStatus = VoiceEngineStatus.UNINITIALIZED,
    val activeLanguageTag: String = "",
    val activeVoiceName: String = "",
    val availableLanguages: List<VoiceLanguageOption> = emptyList(),
    val availableVoices: List<VoiceOption> = emptyList(),
    val isSpeaking: Boolean = false,
    val queuedCount: Int = 0,
    val lastSpokenText: String? = null,
    val lastSpokenAtMs: Long = 0L,
    val lastError: String? = null,
    val missingLanguageTag: String? = null,
    val recoveryAttempts: Int = 0
)

/**
 * Structured announcement submitted by any CTECS module to the central voice queue.
 */
data class VoiceAnnouncementRequest(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val priority: VoicePriority = VoicePriority.INFO,
    val sourceModule: String = "app",
    val dedupKey: String = text.trim().lowercase(Locale.ROOT),
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val replaceCategoryKey: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    val gpsTimestampMs: Long? = null,
    val maxGpsAgeMs: Long = DEFAULT_MAX_GPS_AGE_MS,
    val isPreview: Boolean = false,
    val ignoreMicRecordingGuard: Boolean = false
) {
    companion object {
        const val DEFAULT_COOLDOWN_MS = 4_000L
        const val DEFAULT_MAX_AGE_MS = 20_000L
        const val DEFAULT_MAX_GPS_AGE_MS = 12_000L
    }
}

/**
 * Result returned synchronously when submitting an announcement to [com.example.voice.CtecsVoiceManager].
 */
enum class VoiceEnqueueResult {
    ACCEPTED,
    REJECTED_EMPTY,
    REJECTED_VOICE_DISABLED,
    REJECTED_ZERO_VOLUME,
    REJECTED_DUPLICATE,
    REJECTED_STALE_GPS,
    REJECTED_EXPIRED,
    REJECTED_MIC_RECORDING,
    REJECTED_ENGINE_ERROR
}

/**
 * Pure Kotlin speech text formatter so every CTECS module announces clear, consistent highway phrasing.
 */
object VoiceAnnouncementFormatter {

    fun formatChainageForSpeech(rawChainage: String): String {
        val clean = rawChainage.trim()
        if (clean.isBlank() || clean == "--+---") return "unknown chainage"
        val plusIdx = clean.indexOf('+')
        return if (plusIdx > 0 && plusIdx < clean.lastIndex) {
            val kmPart = clean.substring(0, plusIdx).trimStart('0').ifEmpty { "0" }
            val mPart = clean.substring(plusIdx + 1).trimStart('0').ifEmpty { "0" }
            "$kmPart plus $mPart"
        } else {
            clean
        }
    }

    fun formatDistancePhrase(metres: Long): String {
        val safe = metres.coerceAtLeast(0L)
        return when {
            safe >= 1000L && safe % 1000L == 0L -> {
                val km = safe / 1000L
                "$km kilometre" + if (km > 1L) "s" else ""
            }
            else -> "$safe metre" + if (safe == 1L) "" else "s"
        }
    }

    fun formatKmStoneAnnouncement(
        stoneChainage: String,
        directionSide: String,
        isArrival: Boolean,
        distanceMetres: Long
    ): String {
        val spokenStone = formatChainageForSpeech(stoneChainage)
        val sideSuffix = directionSide.trim().uppercase(Locale.ROOT)
            .takeIf { it == "LHS" || it == "RHS" }
            ?.let { ", $it" }
            .orEmpty()
        return if (isArrival) {
            "Kilometre stone $spokenStone reached$sideSuffix."
        } else {
            "Approaching kilometre stone $spokenStone$sideSuffix, ${formatDistancePhrase(distanceMetres)} remaining."
        }
    }

    fun formatDirectionChange(newSide: String, currentChainage: String? = null): String {
        val side = newSide.trim().uppercase(Locale.ROOT)
        val chPart = currentChainage?.takeIf { it.isNotBlank() && it != "--+---" }
            ?.let { " at chainage ${formatChainageForSpeech(it)}" }
            .orEmpty()
        return "Now travelling on $side$chPart."
    }

    fun formatGpsSignalAlert(acquired: Boolean, accuracyMetres: Int? = null): String {
        return if (acquired) {
            val acc = accuracyMetres?.takeIf { it > 0 }?.let { " Accuracy $it metres." }.orEmpty()
            "GPS signal restored.$acc"
        } else {
            "GPS signal lost. Live chainage paused."
        }
    }

    fun formatSurveyEvent(eventLabel: String, chainage: String? = null): String {
        val ch = chainage?.takeIf { it.isNotBlank() && it != "--+---" }
            ?.let { " at chainage ${formatChainageForSpeech(it)}" }
            .orEmpty()
        return "$eventLabel$ch."
    }

    fun formatCameraEvent(message: String): String = message.trim().let {
        if (it.endsWith(".")) it else "$it."
    }

    fun formatProjectEvent(projectName: String, action: String = "Active project switched to"): String {
        val cleanName = projectName.trim().ifBlank { "selected project" }
        return "$action $cleanName."
    }

    fun formatCalibrationApplied(referenceChainage: String): String {
        return "Chainage calibration applied at ${formatChainageForSpeech(referenceChainage)}."
    }

    fun formatPreviewSample(currentChainage: String? = null, targetChainage: String? = null): String {
        val ch = currentChainage?.takeIf { it.isNotBlank() && it != "--+---" }
        val target = targetChainage?.takeIf { it.isNotBlank() && it != "--+---" }
        return if (ch != null && target != null) {
            "CTECS voice preview. Current chainage ${formatChainageForSpeech(ch)}. Target ${formatChainageForSpeech(target)}."
        } else {
            "CTECS voice announcements are active and ready."
        }
    }
}
