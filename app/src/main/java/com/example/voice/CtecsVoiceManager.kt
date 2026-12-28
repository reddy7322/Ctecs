package com.example.voice

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.model.GlobalVoiceSettings
import com.example.model.VoiceAnnouncementFormatter
import com.example.model.VoiceAnnouncementRequest
import com.example.model.VoiceAudioFocusStatus
import com.example.model.VoiceDeviceDiagnostics
import com.example.model.VoiceEnqueueResult
import com.example.model.VoiceEngineOption
import com.example.model.VoiceEngineState
import com.example.model.VoiceEngineStatus
import com.example.model.VoiceLanguageOption
import com.example.model.VoiceOption
import com.example.model.VoicePlaybackOutcome
import com.example.model.VoicePriority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Abstraction over the single underlying speech engine so [CtecsVoiceManager] can be
 * verified deterministically in JVM/Robolectric tests without requiring emulator audio.
 */
interface VoiceSpeechBackend {
    interface Listener {
        fun onEngineReady(
            languages: List<VoiceLanguageOption>,
            voices: List<VoiceOption>,
            activeLanguageTag: String,
            activeVoiceName: String,
            activeEnginePackage: String = ""
        )
        fun onEngineWarning(
            status: VoiceEngineStatus,
            message: String,
            missingLanguageTag: String? = null
        )
        fun onEngineError(message: String, status: VoiceEngineStatus = VoiceEngineStatus.ERROR)
        fun onUtteranceStarted(utteranceId: String)
        fun onUtteranceCompleted(utteranceId: String)
        fun onUtteranceInterrupted(utteranceId: String) {
            onUtteranceCompleted(utteranceId)
        }
        fun onUtteranceError(
            utteranceId: String,
            message: String,
            status: VoiceEngineStatus = VoiceEngineStatus.ERROR
        )
    }

    fun initialize(context: Context, settings: GlobalVoiceSettings, listener: Listener)
    fun applySettings(settings: GlobalVoiceSettings): VoiceEngineStatus
    fun speak(text: String, utteranceId: String, flushQueue: Boolean, settings: GlobalVoiceSettings): Boolean
    fun stop()
    fun shutdown()
    fun isInitialized(): Boolean
    fun getActiveEnginePackage(): String = ""
    fun getInstalledEngines(context: Context): List<VoiceEngineOption> = emptyList()
}

/**
 * Helper to detect installed TTS engines (including Samsung TTS & Google Speech Services),
 * One UI version, and current Android media volume / audio output routing safely across all APIs.
 */
internal object VoiceSystemInspector {

    private const val TAG = "VoiceSystemInspector"

    fun discoverInstalledEngines(
        context: Context,
        activeTtsEngines: List<TextToSpeech.EngineInfo> = emptyList(),
        systemDefaultPackage: String = ""
    ): List<VoiceEngineOption> {
        val pm = context.packageManager
        val discovered = linkedMapOf<String, VoiceEngineOption>()

        // 1. Engines reported directly by TextToSpeech API (includes user-facing labels)
        activeTtsEngines.forEach { info ->
            val pkg = info.name?.trim().orEmpty()
            if (pkg.isNotEmpty()) {
                val enabled = isPackageEnabled(pm, pkg)
                val label = friendlyEngineLabel(pkg, info.label)
                discovered[pkg] = VoiceEngineOption(
                    packageName = pkg,
                    label = label,
                    isInstalled = true,
                    isEnabled = enabled,
                    isSystemDefault = pkg.equals(systemDefaultPackage, ignoreCase = true)
                )
            }
        }

        // 2. Engines discovered via PackageManager intent query (catches engines before bind completes)
        runCatching {
            val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PackageManager.MATCH_DISABLED_COMPONENTS
            } else {
                0
            }
            val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, flags)
            }
            services.forEach { resolveInfo ->
                val svc = resolveInfo.serviceInfo ?: return@forEach
                val pkg = svc.packageName?.trim().orEmpty()
                if (pkg.isNotEmpty() && !discovered.containsKey(pkg)) {
                    val rawLabel = runCatching { resolveInfo.loadLabel(pm)?.toString() }.getOrNull()
                    val enabled = svc.enabled && svc.applicationInfo.enabled
                    discovered[pkg] = VoiceEngineOption(
                        packageName = pkg,
                        label = friendlyEngineLabel(pkg, rawLabel),
                        isInstalled = true,
                        isEnabled = enabled,
                        isSystemDefault = pkg.equals(systemDefaultPackage, ignoreCase = true)
                    )
                }
            }
        }.onFailure {
            Log.w(TAG, "Unable to query TTS services via PackageManager", it)
        }

        // 3. Explicitly probe Samsung TTS & Google Speech Services in case they are disabled
        for (knownPkg in listOf(VoiceEngineOption.SAMSUNG_TTS_PACKAGE, VoiceEngineOption.GOOGLE_TTS_PACKAGE)) {
            if (!discovered.containsKey(knownPkg)) {
                val appInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(knownPkg, PackageManager.ApplicationInfoFlags.of(0L))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(knownPkg, 0)
                    }
                }.getOrNull()
                if (appInfo != null) {
                    discovered[knownPkg] = VoiceEngineOption(
                        packageName = knownPkg,
                        label = friendlyEngineLabel(knownPkg, null),
                        isInstalled = true,
                        isEnabled = appInfo.enabled,
                        isSystemDefault = knownPkg.equals(systemDefaultPackage, ignoreCase = true)
                    )
                }
            }
        }

        return discovered.values.sortedWith(
            compareByDescending<VoiceEngineOption> { it.isEnabled }
                .thenByDescending { it.isSystemDefault }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }

    fun friendlyEngineLabel(packageName: String, rawLabel: String?): String {
        val trimmed = rawLabel?.trim().orEmpty()
        return when {
            packageName.equals(VoiceEngineOption.SAMSUNG_TTS_PACKAGE, ignoreCase = true) ->
                if (trimmed.contains("samsung", ignoreCase = true)) trimmed else "Samsung Text-to-Speech"
            packageName.equals(VoiceEngineOption.GOOGLE_TTS_PACKAGE, ignoreCase = true) ->
                if (trimmed.contains("google", ignoreCase = true) || trimmed.contains("speech", ignoreCase = true)) {
                    trimmed
                } else {
                    "Google Speech Services"
                }
            trimmed.isNotBlank() -> trimmed
            else -> packageName
        }
    }

    private fun isPackageEnabled(pm: PackageManager, packageName: String): Boolean {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            info.enabled
        }.getOrDefault(true)
    }

    fun detectDeviceDiagnostics(context: Context): VoiceDeviceDiagnostics {
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        val androidVersion = Build.VERSION.RELEASE.orEmpty()
        val sdkInt = Build.VERSION.SDK_INT
        val oneUiVersion = detectOneUiVersion(manufacturer)

        var mediaVolume = -1
        var mediaMaxVolume = -1
        var isMuted = false
        var routeLabel = "Speaker"

        runCatching {
            val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching
            mediaVolume = audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC)
            mediaMaxVolume = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            isMuted = mediaVolume <= 0 || if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                audioMgr.isStreamMute(AudioManager.STREAM_MUSIC)
            } else {
                false
            }
            routeLabel = detectAudioRouteLabel(audioMgr)
        }

        return VoiceDeviceDiagnostics(
            manufacturer = manufacturer,
            model = model,
            androidVersion = androidVersion,
            sdkInt = sdkInt,
            oneUiVersion = oneUiVersion,
            mediaVolume = mediaVolume,
            mediaMaxVolume = mediaMaxVolume,
            isMediaMuted = isMuted,
            audioRouteLabel = routeLabel
        )
    }

    private fun detectAudioRouteLabel(audioMgr: AudioManager): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val outputs = runCatching { audioMgr.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            if (!outputs.isNullOrEmpty()) {
                val hasBt = outputs.any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
                }
                if (hasBt) return "Bluetooth"
                val hasWired = outputs.any {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                }
                if (hasWired) return "Wired Headset"
                val hasUsb = outputs.any {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                if (hasUsb) return "USB Audio"
            }
        }
        return "Speaker"
    }

    private fun detectOneUiVersion(manufacturer: String): String {
        if (!manufacturer.contains("samsung", ignoreCase = true)) return ""
        return runCatching {
            val field = Build.VERSION::class.java.getField("SEM_PLATFORM_INT")
            val semInt = field.getInt(null)
            if (semInt >= 90000) {
                val major = (semInt - 90000) / 10000
                val minor = ((semInt - 90000) % 10000) / 100
                "$major.$minor"
            } else {
                ""
            }
        }.getOrDefault("")
    }
}

/**
 * Production Android [TextToSpeech] backend used exclusively by [CtecsVoiceManager].
 * Ensures only ONE TTS instance ever exists across the entire CTECS process while
 * supporting explicit Samsung TTS (`com.samsung.SMT`), Google Speech Services
 * (`com.google.android.tts`), and reliable `USAGE_MEDIA` / `STREAM_MUSIC` routing.
 */
private class AndroidTtsSpeechBackend : VoiceSpeechBackend {

    private var tts: TextToSpeech? = null
    private var listener: VoiceSpeechBackend.Listener? = null
    @Volatile
    private var ready: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentSettings: GlobalVoiceSettings = GlobalVoiceSettings()
    private var boundEnginePackage: String = ""
    private var lastMissingLangTag: String? = null
    private var lastWarningMessage: String? = null
    private var lastStatus: VoiceEngineStatus = VoiceEngineStatus.UNINITIALIZED

    override fun initialize(
        context: Context,
        settings: GlobalVoiceSettings,
        listener: VoiceSpeechBackend.Listener
    ) {
        this.listener = listener
        this.currentSettings = settings.normalized()
        shutdown()
        ready = false
        boundEnginePackage = ""
        lastStatus = VoiceEngineStatus.INITIALIZING
        lastWarningMessage = null
        lastMissingLangTag = null

        val appCtx = context.applicationContext
        val targetEngine = currentSettings.preferredEnginePackage.trim()
        try {
            val initListener = TextToSpeech.OnInitListener { status ->
                mainHandler.post {
                    handleInitResult(status, targetEngine)
                }
            }
            val engine = if (targetEngine.isNotEmpty()) {
                boundEnginePackage = targetEngine
                TextToSpeech(appCtx, initListener, targetEngine)
            } else {
                TextToSpeech(appCtx, initListener)
            }
            tts = engine
        } catch (t: Throwable) {
            ready = false
            boundEnginePackage = ""
            lastStatus = VoiceEngineStatus.ENGINE_UNAVAILABLE
            Log.e(TAG, "Failed creating TextToSpeech engine ($targetEngine)", t)
            val name = if (targetEngine.isNotEmpty()) {
                VoiceSystemInspector.friendlyEngineLabel(targetEngine, null)
            } else {
                "Text-to-Speech engine"
            }
            listener.onEngineError(
                "Unable to start $name: ${t.message ?: "engine unavailable"}",
                VoiceEngineStatus.ENGINE_UNAVAILABLE
            )
        }
    }

    private fun handleInitResult(status: Int, requestedEnginePkg: String) {
        val engine = tts ?: return
        val cb = listener ?: return
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            lastStatus = VoiceEngineStatus.ENGINE_UNAVAILABLE
            val engineLabel = if (requestedEnginePkg.isNotEmpty()) {
                VoiceSystemInspector.friendlyEngineLabel(requestedEnginePkg, null)
            } else {
                "Default speech engine"
            }
            Log.w(TAG, "TextToSpeech init failed status=$status engine=$requestedEnginePkg")
            cb.onEngineError(
                "$engineLabel failed to initialize (code $status).",
                VoiceEngineStatus.ENGINE_UNAVAILABLE
            )
            return
        }

        try {
            // Use USAGE_MEDIA + CONTENT_TYPE_SPEECH so Samsung One UI (Galaxy S21 Ultra / SM-G998)
            // routes speech cleanly through Media volume, Bluetooth A2DP, wired headsets, or speaker
            // without being dropped by navigation/guidance channel quirks.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                runCatching {
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                }
            }

            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    val id = utteranceId ?: return
                    listener?.onUtteranceStarted(id)
                }

                override fun onDone(utteranceId: String?) {
                    val id = utteranceId ?: return
                    listener?.onUtteranceCompleted(id)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    val id = utteranceId ?: return
                    listener?.onUtteranceError(id, "Text-to-Speech playback failed.", VoiceEngineStatus.ERROR)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    val id = utteranceId ?: return
                    val mappedStatus = if (errorCode == TextToSpeech.ERROR_OUTPUT) {
                        VoiceEngineStatus.AUDIO_OUTPUT_ERROR
                    } else if (errorCode == TextToSpeech.ERROR_SERVICE) {
                        VoiceEngineStatus.ENGINE_UNAVAILABLE
                    } else {
                        VoiceEngineStatus.ERROR
                    }
                    listener?.onUtteranceError(id, mapErrorCode(errorCode), mappedStatus)
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    val id = utteranceId ?: return
                    if (interrupted) {
                        listener?.onUtteranceInterrupted(id)
                    } else {
                        listener?.onUtteranceCompleted(id)
                    }
                }
            })

            val resolvedPkg = runCatching { engine.defaultEngine }.getOrNull().orEmpty()
            if (boundEnginePackage.isBlank()) {
                boundEnginePackage = resolvedPkg
            }

            ready = true
            val appliedStatus = applySettingsInternal(engine, currentSettings)
            val languages = discoverLanguages(engine)
            val voices = discoverVoices(engine)
            val activeLangTag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                runCatching { engine.voice?.locale?.toLanguageTag() }.getOrNull().orEmpty()
            } else {
                ""
            }.ifBlank {
                currentSettings.languageTag.ifBlank { Locale.getDefault().toLanguageTag() }
            }
            val activeVoiceName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                runCatching { engine.voice?.name.orEmpty() }.getOrDefault("")
            } else {
                ""
            }

            cb.onEngineReady(languages, voices, activeLangTag, activeVoiceName, boundEnginePackage)
            if (appliedStatus != VoiceEngineStatus.READY && !lastWarningMessage.isNullOrBlank()) {
                cb.onEngineWarning(appliedStatus, lastWarningMessage!!, lastMissingLangTag)
            }
        } catch (t: Throwable) {
            ready = false
            lastStatus = VoiceEngineStatus.ERROR
            Log.e(TAG, "Error configuring TextToSpeech engine", t)
            cb.onEngineError("Voice engine setup error: ${t.message ?: "unknown error"}", VoiceEngineStatus.ERROR)
        }
    }

    override fun applySettings(settings: GlobalVoiceSettings): VoiceEngineStatus {
        currentSettings = settings.normalized()
        val engine = tts
        if (engine == null || !ready) return lastStatus
        return applySettingsInternal(engine, currentSettings)
    }

    private fun applySettingsInternal(
        engine: TextToSpeech,
        settings: GlobalVoiceSettings
    ): VoiceEngineStatus {
        lastWarningMessage = null
        lastMissingLangTag = null
        var resolvedStatus = VoiceEngineStatus.READY

        runCatching { engine.setSpeechRate(settings.speechRate) }
        runCatching { engine.setPitch(settings.pitch) }

        val targetLocale = if (settings.languageTag.isNotBlank()) {
            Locale.forLanguageTag(settings.languageTag)
        } else {
            Locale.getDefault()
        }

        val langRc = runCatching { engine.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langRc == TextToSpeech.LANG_MISSING_DATA || langRc == TextToSpeech.LANG_NOT_SUPPORTED) {
            val missingLabel = targetLocale.getDisplayName(Locale.getDefault()).ifBlank { settings.languageTag }
            lastMissingLangTag = targetLocale.toLanguageTag()
            lastWarningMessage = if (langRc == TextToSpeech.LANG_MISSING_DATA) {
                "Voice data missing for $missingLabel on this engine."
            } else {
                "Language $missingLabel is not supported by this voice engine."
            }
            resolvedStatus = VoiceEngineStatus.LANGUAGE_MISSING
            // Fallback internally only so critical speech remains audible; UI stays explicitly warned
            val fallbackRc = runCatching { engine.setLanguage(Locale.getDefault()) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (fallbackRc == TextToSpeech.LANG_MISSING_DATA || fallbackRc == TextToSpeech.LANG_NOT_SUPPORTED) {
                runCatching { engine.setLanguage(Locale.US) }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && settings.voiceName.isNotBlank()) {
            val matchingVoice = runCatching {
                engine.voices?.firstOrNull { it.name == settings.voiceName }
            }.getOrNull()
            if (matchingVoice != null) {
                val voiceRc = runCatching { engine.setVoice(matchingVoice) }.getOrDefault(TextToSpeech.ERROR)
                if (voiceRc != TextToSpeech.SUCCESS) {
                    lastWarningMessage = "Selected voice '${settings.voiceName}' could not be loaded."
                    resolvedStatus = VoiceEngineStatus.VOICE_UNSUPPORTED
                }
            } else {
                lastWarningMessage = "Selected voice is unavailable on this speech engine."
                resolvedStatus = VoiceEngineStatus.VOICE_UNSUPPORTED
            }
        }

        lastStatus = resolvedStatus
        return resolvedStatus
    }

    override fun speak(
        text: String,
        utteranceId: String,
        flushQueue: Boolean,
        settings: GlobalVoiceSettings
    ): Boolean {
        val engine = tts ?: return false
        if (!ready) return false
        currentSettings = settings.normalized()
        return try {
            runCatching { engine.setSpeechRate(currentSettings.speechRate) }
            runCatching { engine.setPitch(currentSettings.pitch) }
            val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val volume = (currentSettings.volumePercent / 100f).coerceIn(0f, 1f)
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume)
                // Explicit STREAM_MUSIC ensures Samsung One UI respects Media volume & BT/wired route
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val rc = engine.speak(text, queueMode, params, utteranceId)
            rc == TextToSpeech.SUCCESS
        } catch (t: Throwable) {
            Log.e(TAG, "TextToSpeech.speak failed", t)
            false
        }
    }

    override fun stop() {
        runCatching { tts?.stop() }
    }

    override fun shutdown() {
        ready = false
        val old = tts
        tts = null
        boundEnginePackage = ""
        if (old != null) {
            runCatching { old.setOnUtteranceProgressListener(null) }
            runCatching { old.stop() }
            runCatching { old.shutdown() }
        }
        lastStatus = VoiceEngineStatus.UNINITIALIZED
    }

    override fun isInitialized(): Boolean = ready && tts != null

    override fun getActiveEnginePackage(): String = boundEnginePackage

    override fun getInstalledEngines(context: Context): List<VoiceEngineOption> {
        val activeEngine = tts
        val defaultPkg = runCatching { activeEngine?.defaultEngine }.getOrNull().orEmpty()
        val ttsEngines = runCatching { activeEngine?.engines }.getOrNull().orEmpty()
        return VoiceSystemInspector.discoverInstalledEngines(context, ttsEngines, defaultPkg)
    }

    private fun discoverLanguages(engine: TextToSpeech): List<VoiceLanguageOption> {
        val locales = linkedMapOf<String, Locale>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            runCatching {
                engine.availableLanguages?.forEach { loc ->
                    val tag = loc.toLanguageTag()
                    if (tag.isNotBlank() && tag != "und") {
                        locales[tag] = loc
                    }
                }
            }
            // Samsung TTS sometimes exposes voices before populating availableLanguages
            if (locales.isEmpty()) {
                runCatching {
                    engine.voices?.forEach { v ->
                        val loc = v.locale ?: return@forEach
                        val tag = loc.toLanguageTag()
                        if (tag.isNotBlank() && tag != "und") {
                            locales[tag] = loc
                        }
                    }
                }
            }
        }
        if (locales.isEmpty()) {
            val sys = Locale.getDefault()
            locales[sys.toLanguageTag()] = sys
            locales[Locale.US.toLanguageTag()] = Locale.US
        }
        return locales.entries
            .map { (tag, loc) ->
                VoiceLanguageOption(
                    languageTag = tag,
                    displayLabel = loc.getDisplayName(Locale.getDefault())
                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
                )
            }
            .sortedBy { it.displayLabel.lowercase(Locale.ROOT) }
    }

    private fun discoverVoices(engine: TextToSpeech): List<VoiceOption> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return emptyList()
        return runCatching {
            val allVoices: Set<Voice> = engine.voices ?: return@runCatching emptyList()
            allVoices
                .filter { v ->
                    v.locale != null &&
                        v.name.isNotBlank() &&
                        !(v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true)
                }
                .map { v ->
                    val langLabel = v.locale.getDisplayName(Locale.getDefault())
                    val netSuffix = if (v.isNetworkConnectionRequired) " (Online)" else ""
                    val shortName = v.name
                        .substringAfterLast('-')
                        .replace('_', ' ')
                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
                    VoiceOption(
                        name = v.name,
                        displayLabel = "$langLabel · $shortName$netSuffix",
                        languageTag = v.locale.toLanguageTag(),
                        isNetworkRequired = v.isNetworkConnectionRequired
                    )
                }
                .sortedWith(compareBy({ it.languageTag.lowercase(Locale.ROOT) }, { it.displayLabel.lowercase(Locale.ROOT) }))
        }.getOrDefault(emptyList())
    }

    private fun mapErrorCode(errorCode: Int): String = when (errorCode) {
        TextToSpeech.ERROR_NETWORK -> "Voice network error."
        TextToSpeech.ERROR_NETWORK_TIMEOUT -> "Voice network timed out."
        TextToSpeech.ERROR_OUTPUT -> "Audio output error during speech."
        TextToSpeech.ERROR_SERVICE -> "Voice service disconnected."
        TextToSpeech.ERROR_SYNTHESIS -> "Voice synthesis failed."
        TextToSpeech.ERROR_INVALID_REQUEST -> "Invalid voice request."
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "Selected voice data is not installed yet."
        else -> "Text-to-Speech error (code $errorCode)."
    }

    companion object {
        private const val TAG = "CtecsVoiceBackend"
    }
}

/**
 * Single process-wide central Voice Announcement Manager for ALL CTECS modules.
 *
 * Guarantees:
 * - Only ONE Android [TextToSpeech] instance across all screens, services, and receivers.
 * - Full Samsung Galaxy / One UI compatibility (Samsung TTS & Google Speech Services selection,
 *   `USAGE_MEDIA` + `STREAM_MUSIC` routing, Bluetooth/wired headset respect).
 * - One unified [GlobalVoiceSettings] applied immediately everywhere.
 * - Priority arbitration (CRITICAL > NAVIGATION > MILESTONE > SURVEY_CAMERA > INFO).
 * - Duplicate suppression, stale GPS/chainage cancellation, and module fairness.
 * - Honest playback lifecycle reporting (never reports completed merely on `speak()` accept).
 * - Safe failure detection, bounded reinitialization recovery, and user-confirmed engine fallback.
 */
object CtecsVoiceManager : VoiceSpeechBackend.Listener {

    private const val TAG = "CtecsVoiceManager"
    private const val MAX_QUEUE_SIZE = 12
    private const val MAX_CONSECUTIVE_PER_MODULE = 2
    private const val MAX_RECOVERY_ATTEMPTS = 2
    private const val INIT_WATCHDOG_MS = 8_000L
    private const val UTTERANCE_WATCHDOG_MS = 18_000L
    private const val MAX_DEDUP_CACHE_SIZE = 64
    private const val TEST_SOURCE_MODULE = "voice_diagnostic_test"

    private val lock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "ctecs-voice-watchdog").apply { isDaemon = true }
    }

    private var appContext: Context? = null
    private var backend: VoiceSpeechBackend = AndroidTtsSpeechBackend()
    private var isInitializing: Boolean = false
    private var pendingQueue = mutableListOf<VoiceAnnouncementRequest>()
    private var activeRequest: VoiceAnnouncementRequest? = null
    private var activeWatchdog: ScheduledFuture<*>? = null
    private var initWatchdog: ScheduledFuture<*>? = null
    private val lastSpokenByDedupKey = LinkedHashMap<String, Long>()
    private var lastSpokenModule: String? = null
    private var consecutiveModuleCount: Int = 0
    private var recoveryAttempts: Int = 0
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false
    private var micRecordingActiveProvider: () -> Boolean = { false }
    private var clockMs: () -> Long = { System.currentTimeMillis() }

    private val _settings = MutableStateFlow(GlobalVoiceSettings.defaultSettings())
    val settings: StateFlow<GlobalVoiceSettings> = _settings.asStateFlow()

    private val _engineState = MutableStateFlow(VoiceEngineState())
    val engineState: StateFlow<VoiceEngineState> = _engineState.asStateFlow()

    private val _lastErrorEvent = MutableStateFlow<String?>(null)
    val lastErrorEvent: StateFlow<String?> = _lastErrorEvent.asStateFlow()

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                synchronized(lock) {
                    updateStateLocked { it.copy(audioFocusStatus = VoiceAudioFocusStatus.LOST) }
                    val active = activeRequest
                    if (active != null && active.priority != VoicePriority.CRITICAL) {
                        cancelWatchdogLocked()
                        activeRequest = null
                        backend.stop()
                        abandonAudioFocusLocked(keepLostStatus = true)
                        updateStateLocked {
                            it.copy(
                                isSpeaking = false,
                                lastPlaybackOutcome = VoicePlaybackOutcome.INTERRUPTED,
                                queuedCount = pendingQueue.size
                            )
                        }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                synchronized(lock) {
                    updateStateLocked { it.copy(audioFocusStatus = VoiceAudioFocusStatus.GRANTED) }
                }
            }
        }
    }

    fun setMicRecordingStateProvider(provider: () -> Boolean) {
        synchronized(lock) {
            micRecordingActiveProvider = provider
        }
    }

    /**
     * Ensures the shared voice manager is bound to [context] and ready to speak.
     * Safe to call repeatedly from Application, Activity, ViewModel, or Foreground Services.
     */
    fun ensureInitialized(context: Context, initialSettings: GlobalVoiceSettings? = null) {
        synchronized(lock) {
            appContext = context.applicationContext
            if (initialSettings != null) {
                _settings.value = initialSettings.normalized()
            }
            refreshDiagnosticsLocked()
            if (!backend.isInitialized() && !isInitializing) {
                startInitializationLocked()
            }
        }
    }

    /**
     * Synchronizes updated [GlobalVoiceSettings] immediately across all future and active speech.
     * Reinitializes cleanly whenever the user switches the preferred TTS engine package.
     */
    fun applySettings(newSettings: GlobalVoiceSettings) {
        val clean = newSettings.normalized()
        synchronized(lock) {
            val previous = _settings.value
            val activePkg = _engineState.value.activeEnginePackage
            val alreadyBoundToTarget = backend.isInitialized() &&
                clean.preferredEnginePackage.isNotBlank() &&
                activePkg.equals(clean.preferredEnginePackage, ignoreCase = true)
            val engineChanged = !previous.preferredEnginePackage.equals(clean.preferredEnginePackage, ignoreCase = true) &&
                !alreadyBoundToTarget
            _settings.value = clean

            // If voice was turned OFF, cancel queued non-critical utterances immediately
            if (!clean.enabled) {
                pendingQueue.removeAll { req ->
                    !req.isPreview && !(req.priority == VoicePriority.CRITICAL && clean.criticalAlertsBypassVoiceOff)
                }
                val active = activeRequest
                if (active != null && !active.isPreview &&
                    !(active.priority == VoicePriority.CRITICAL && clean.criticalAlertsBypassVoiceOff)
                ) {
                    stopActiveSpeechLocked(interrupted = true)
                }
            }

            if (engineChanged && appContext != null) {
                recoveryAttempts = 0
                cancelWatchdogLocked()
                activeRequest = null
                abandonAudioFocusLocked()
                updateStateLocked {
                    it.copy(
                        selectedEnginePackage = clean.preferredEnginePackage,
                        suggestedFallbackEngine = null,
                        suggestedFallbackReason = null,
                        lastError = null,
                        missingLanguageTag = null
                    )
                }
                startInitializationLocked()
                return
            }

            if (backend.isInitialized()) {
                val status = backend.applySettings(clean)
                updateStateLocked { current ->
                    val shouldClearError = status == VoiceEngineStatus.READY
                    val fallback = if (shouldClearError) null else findFallbackEngineLocked(current.installedEngines, current.activeEnginePackage)
                    val fallbackReason = if (fallback != null && status == VoiceEngineStatus.LANGUAGE_MISSING) {
                        "Current engine is missing the selected language. Switch to ${fallback.label}?"
                    } else if (fallback != null && status == VoiceEngineStatus.ENGINE_UNAVAILABLE) {
                        "Current engine is unavailable. Switch to ${fallback.label}?"
                    } else {
                        null
                    }
                    current.copy(
                        status = status,
                        selectedEnginePackage = clean.preferredEnginePackage,
                        activeLanguageTag = clean.languageTag.ifBlank { current.activeLanguageTag },
                        activeVoiceName = clean.voiceName.ifBlank { current.activeVoiceName },
                        queuedCount = pendingQueue.size,
                        lastError = if (shouldClearError) null else current.lastError,
                        missingLanguageTag = if (shouldClearError) null else current.missingLanguageTag,
                        suggestedFallbackEngine = if (fallbackReason != null) fallback else null,
                        suggestedFallbackReason = fallbackReason
                    )
                }
            } else if (clean.enabled && !previous.enabled && appContext != null && !isInitializing) {
                recoveryAttempts = 0
                startInitializationLocked()
            }
        }
    }

    /**
     * Re-scans installed TTS engines (Samsung TTS, Google Speech Services, etc.),
     * device media volume, audio route, and re-binds the selected engine cleanly.
     */
    fun refreshVoiceEnvironment(context: Context) {
        synchronized(lock) {
            appContext = context.applicationContext
            refreshDiagnosticsLocked()
            recoveryAttempts = 0
            startInitializationLocked()
        }
    }

    /**
     * Applies a user-confirmed fallback engine without ever switching engines silently.
     * Clears any stale voice name tied to the previous engine so UI stays consistent.
     */
    fun confirmFallbackEngine(context: Context, enginePackage: String): GlobalVoiceSettings {
        val updated = synchronized(lock) {
            appContext = context.applicationContext
            _settings.value.copy(
                preferredEnginePackage = enginePackage.trim(),
                voiceName = ""
            ).normalized()
        }
        applySettings(updated)
        return updated
    }

    /**
     * Requests a safe voice announcement from any CTECS module.
     */
    fun announce(
        context: Context,
        request: VoiceAnnouncementRequest
    ): VoiceEnqueueResult {
        val cleanText = request.text.trim()
        if (cleanText.isEmpty()) return VoiceEnqueueResult.REJECTED_EMPTY

        val nowMs = clockMs()
        synchronized(lock) {
            appContext = context.applicationContext
            val currentSettings = _settings.value

            // 1. Respect global Voice ON/OFF + critical safety bypass policy
            if (!request.isPreview && !currentSettings.enabled) {
                val criticalAllowed = request.priority == VoicePriority.CRITICAL &&
                    currentSettings.criticalAlertsBypassVoiceOff
                if (!criticalAllowed) {
                    return VoiceEnqueueResult.REJECTED_VOICE_DISABLED
                }
            }

            // 2. Reject zero volume (unless user explicitly tapped preview/test)
            if (!request.isPreview && currentSettings.volumePercent <= 0) {
                return VoiceEnqueueResult.REJECTED_ZERO_VOLUME
            }

            // 3. Reject stale GPS or expired requests
            val gpsTs = request.gpsTimestampMs
            if (!request.isPreview && gpsTs != null && gpsTs > 0L && (nowMs - gpsTs) > request.maxGpsAgeMs) {
                return VoiceEnqueueResult.REJECTED_STALE_GPS
            }
            if (!request.isPreview && (nowMs - request.createdAtMs) > request.maxAgeMs) {
                return VoiceEnqueueResult.REJECTED_EXPIRED
            }

            // 4. Avoid leaking voice announcements into active microphone video recording
            if (!request.isPreview && !request.ignoreMicRecordingGuard && micRecordingActiveProvider()) {
                return VoiceEnqueueResult.REJECTED_MIC_RECORDING
            }

            // 5. Deduplicate identical announcements inside cooldown window
            val normalizedRequest = request.copy(
                text = cleanText,
                dedupKey = request.dedupKey.trim().lowercase(Locale.ROOT).ifEmpty { cleanText.lowercase(Locale.ROOT) }
            )
            if (!normalizedRequest.isPreview && normalizedRequest.cooldownMs > 0L) {
                val lastAt = lastSpokenByDedupKey[normalizedRequest.dedupKey]
                if (lastAt != null && (nowMs - lastAt) < normalizedRequest.cooldownMs) {
                    return VoiceEnqueueResult.REJECTED_DUPLICATE
                }
                val duplicateQueued = pendingQueue.any {
                    it.dedupKey == normalizedRequest.dedupKey &&
                        (nowMs - it.createdAtMs) < normalizedRequest.cooldownMs
                }
                if (duplicateQueued) {
                    return VoiceEnqueueResult.REJECTED_DUPLICATE
                }
            }

            // 6. Cancel outdated queued announcements for the same category (e.g., stale chainage)
            val categoryKey = normalizedRequest.replaceCategoryKey
            if (!categoryKey.isNullOrBlank()) {
                pendingQueue.removeAll { it.replaceCategoryKey == categoryKey }
            }

            // 7. Handle priority preemption: CRITICAL or preview immediately interrupts lower priority
            val currentActive = activeRequest
            val shouldPreemptActive = currentActive != null && (
                normalizedRequest.isPreview ||
                    (normalizedRequest.priority == VoicePriority.CRITICAL && currentActive.priority != VoicePriority.CRITICAL) ||
                    (normalizedRequest.priority.level < currentActive.priority.level)
                )

            if (normalizedRequest.isPreview) {
                pendingQueue.removeAll { it.isPreview }
            }

            pendingQueue.add(normalizedRequest)
            trimQueueIfOversizedLocked()

            if (!backend.isInitialized()) {
                if (!isInitializing) {
                    val started = startInitializationLocked()
                    if (!started) {
                        return VoiceEnqueueResult.REJECTED_ENGINE_ERROR
                    }
                }
                updateStateLocked { it.copy(queuedCount = pendingQueue.size) }
                return VoiceEnqueueResult.ACCEPTED
            }

            if (shouldPreemptActive || currentActive == null) {
                dispatchNextLocked(forceFlush = shouldPreemptActive)
            } else {
                updateStateLocked { it.copy(queuedCount = pendingQueue.size) }
            }
            return VoiceEnqueueResult.ACCEPTED
        }
    }

    fun speak(
        context: Context,
        text: String,
        priority: VoicePriority = VoicePriority.INFO,
        sourceModule: String = "app",
        dedupKey: String = text,
        cooldownMs: Long = VoiceAnnouncementRequest.DEFAULT_COOLDOWN_MS,
        replaceCategoryKey: String? = null,
        gpsTimestampMs: Long? = null
    ): VoiceEnqueueResult {
        return announce(
            context = context,
            request = VoiceAnnouncementRequest(
                text = text,
                priority = priority,
                sourceModule = sourceModule,
                dedupKey = dedupKey,
                cooldownMs = cooldownMs,
                replaceCategoryKey = replaceCategoryKey,
                createdAtMs = clockMs(),
                gpsTimestampMs = gpsTimestampMs
            )
        )
    }

    fun preview(
        context: Context,
        sampleText: String,
        settingsOverride: GlobalVoiceSettings? = null
    ): VoiceEnqueueResult {
        if (settingsOverride != null) {
            val currentPkg = synchronized(lock) { _settings.value.preferredEnginePackage }
            if (!currentPkg.equals(settingsOverride.normalized().preferredEnginePackage, ignoreCase = true)) {
                applySettings(settingsOverride)
            } else {
                synchronized(lock) {
                    val clean = settingsOverride.normalized()
                    _settings.value = clean
                    if (backend.isInitialized()) {
                        backend.applySettings(clean)
                    }
                }
            }
        }
        return announce(
            context = context,
            request = VoiceAnnouncementRequest(
                text = sampleText,
                priority = VoicePriority.CRITICAL,
                sourceModule = "voice_preview",
                dedupKey = "preview_${clockMs()}",
                cooldownMs = 0L,
                replaceCategoryKey = "voice_preview",
                createdAtMs = clockMs(),
                isPreview = true,
                ignoreMicRecordingGuard = true
            )
        )
    }

    /**
     * Runs a real diagnostic voice test and ONLY reports success after the TTS engine
     * actually fires `onDone()` without interruption or error.
     */
    fun runVoiceTest(context: Context): VoiceEnqueueResult {
        synchronized(lock) {
            appContext = context.applicationContext
            refreshDiagnosticsLocked()
            val diag = _engineState.value.deviceDiagnostics
            val muteWarn = if (diag.isMediaMuted) " (Warning: device media volume is muted!)" else ""
            updateStateLocked {
                it.copy(
                    lastPlaybackOutcome = VoicePlaybackOutcome.QUEUED,
                    lastTestResultSummary = "Test queued — waiting for engine playback callback…$muteWarn"
                )
            }
        }
        return announce(
            context = context,
            request = VoiceAnnouncementRequest(
                text = VoiceAnnouncementFormatter.formatDiagnosticTestSample(),
                priority = VoicePriority.CRITICAL,
                sourceModule = TEST_SOURCE_MODULE,
                dedupKey = "voice_test_${clockMs()}",
                cooldownMs = 0L,
                replaceCategoryKey = TEST_SOURCE_MODULE,
                createdAtMs = clockMs(),
                isPreview = true,
                ignoreMicRecordingGuard = true
            )
        )
    }

    fun retryEngine(context: Context) {
        synchronized(lock) {
            appContext = context.applicationContext
            recoveryAttempts = 0
            _lastErrorEvent.value = null
            cancelWatchdogLocked()
            activeRequest = null
            abandonAudioFocusLocked()
            refreshDiagnosticsLocked()
            startInitializationLocked()
        }
    }

    fun clearError() {
        synchronized(lock) {
            _lastErrorEvent.value = null
            updateStateLocked { it.copy(lastError = null) }
        }
    }

    fun stop(sourceModule: String? = null) {
        synchronized(lock) {
            if (sourceModule == null) {
                pendingQueue.clear()
                stopActiveSpeechLocked(interrupted = true)
            } else {
                pendingQueue.removeAll { it.sourceModule == sourceModule }
                if (activeRequest?.sourceModule == sourceModule) {
                    stopActiveSpeechLocked(interrupted = true)
                    if (pendingQueue.isNotEmpty() && backend.isInitialized()) {
                        dispatchNextLocked(forceFlush = false)
                    }
                }
            }
            updateStateLocked { it.copy(queuedCount = pendingQueue.size) }
        }
    }

    fun shutdown() {
        synchronized(lock) {
            cancelWatchdogLocked()
            cancelInitWatchdogLocked()
            pendingQueue.clear()
            activeRequest = null
            abandonAudioFocusLocked()
            isInitializing = false
            backend.shutdown()
            _engineState.value = VoiceEngineState(status = VoiceEngineStatus.UNINITIALIZED)
        }
    }

    fun openInstallTtsData(context: Context): Boolean {
        val targetPkg = synchronized(lock) {
            _settings.value.preferredEnginePackage.ifBlank { _engineState.value.activeEnginePackage }
        }
        if (targetPkg.isNotBlank()) {
            val targetedOk = runCatching {
                val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                    setPackage(targetPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (targetedOk) return true
        }
        return try {
            val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to open TTS voice installer", t)
            false
        }
    }

    fun openSystemTtsSettings(context: Context): Boolean {
        return try {
            val intent = Intent("com.android.settings.TTS_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to open system TTS settings", t)
            false
        }
    }

    // --- VoiceSpeechBackend.Listener ---

    override fun onEngineReady(
        languages: List<VoiceLanguageOption>,
        voices: List<VoiceOption>,
        activeLanguageTag: String,
        activeVoiceName: String,
        activeEnginePackage: String
    ) {
        synchronized(lock) {
            cancelInitWatchdogLocked()
            isInitializing = false
            recoveryAttempts = 0
            _lastErrorEvent.value = null

            val resolvedPkg = activeEnginePackage.ifBlank {
                backend.getActiveEnginePackage().ifBlank { _settings.value.preferredEnginePackage }
            }
            val engines = appContext?.let { backend.getInstalledEngines(it) }.orEmpty()
                .ifEmpty { _engineState.value.installedEngines }
            val label = engines.firstOrNull { it.packageName.equals(resolvedPkg, ignoreCase = true) }?.label
                ?: if (resolvedPkg.isNotBlank()) VoiceSystemInspector.friendlyEngineLabel(resolvedPkg, null) else "System Default"

            updateStateLocked {
                it.copy(
                    status = VoiceEngineStatus.READY,
                    installedEngines = engines,
                    selectedEnginePackage = _settings.value.preferredEnginePackage,
                    activeEnginePackage = resolvedPkg,
                    activeEngineLabel = label,
                    availableLanguages = languages,
                    availableVoices = voices,
                    activeLanguageTag = activeLanguageTag,
                    activeVoiceName = activeVoiceName,
                    suggestedFallbackEngine = null,
                    suggestedFallbackReason = null,
                    lastError = null,
                    missingLanguageTag = null,
                    recoveryAttempts = 0,
                    queuedCount = pendingQueue.size
                )
            }
            refreshDiagnosticsLocked()
            if (activeRequest == null && pendingQueue.isNotEmpty()) {
                dispatchNextLocked(forceFlush = false)
            }
        }
    }

    override fun onEngineWarning(
        status: VoiceEngineStatus,
        message: String,
        missingLanguageTag: String?
    ) {
        synchronized(lock) {
            val engines = _engineState.value.installedEngines
            val fallback = if (status == VoiceEngineStatus.LANGUAGE_MISSING || status == VoiceEngineStatus.ENGINE_UNAVAILABLE) {
                findFallbackEngineLocked(engines, _engineState.value.activeEnginePackage)
            } else {
                null
            }
            val fallbackReason = fallback?.let {
                "Try switching to ${it.label} for better language support?"
            }
            updateStateLocked {
                it.copy(
                    status = status,
                    lastError = message,
                    missingLanguageTag = missingLanguageTag,
                    suggestedFallbackEngine = fallback,
                    suggestedFallbackReason = fallbackReason
                )
            }
            _lastErrorEvent.value = message
        }
    }

    override fun onEngineError(message: String, status: VoiceEngineStatus) {
        synchronized(lock) {
            cancelInitWatchdogLocked()
            isInitializing = false
            cancelWatchdogLocked()
            val wasTest = activeRequest?.sourceModule == TEST_SOURCE_MODULE
            activeRequest = null
            abandonAudioFocusLocked()
            val engines = appContext?.let { backend.getInstalledEngines(it) }.orEmpty()
                .ifEmpty { _engineState.value.installedEngines }
            val fallback = findFallbackEngineLocked(
                engines,
                _settings.value.preferredEnginePackage.ifBlank { _engineState.value.activeEnginePackage }
            )
            updateStateLocked {
                it.copy(
                    status = status,
                    installedEngines = engines,
                    isSpeaking = false,
                    lastPlaybackOutcome = VoicePlaybackOutcome.FAILED,
                    lastTestResultSummary = if (wasTest) "FAILED: $message" else it.lastTestResultSummary,
                    lastError = message,
                    recoveryAttempts = recoveryAttempts,
                    queuedCount = pendingQueue.size,
                    suggestedFallbackEngine = fallback,
                    suggestedFallbackReason = fallback?.let { alt ->
                        "Engine error detected. Switch to ${alt.label}?"
                    }
                )
            }
            _lastErrorEvent.value = message

            // Bounded automatic recovery if pending utterances remain
            if (pendingQueue.isNotEmpty() && recoveryAttempts < MAX_RECOVERY_ATTEMPTS && appContext != null) {
                recoveryAttempts += 1
                updateStateLocked { it.copy(recoveryAttempts = recoveryAttempts) }
                scheduler.schedule({
                    synchronized(lock) {
                        if (!backend.isInitialized() && !isInitializing && pendingQueue.isNotEmpty()) {
                            startInitializationLocked()
                        }
                    }
                }, (recoveryAttempts * 1_000L), TimeUnit.MILLISECONDS)
            }
        }
    }

    override fun onUtteranceStarted(utteranceId: String) {
        synchronized(lock) {
            val active = activeRequest
            if (active != null && active.id == utteranceId) {
                val isTest = active.sourceModule == TEST_SOURCE_MODULE
                updateStateLocked {
                    it.copy(
                        isSpeaking = true,
                        lastPlaybackOutcome = VoicePlaybackOutcome.PLAYING,
                        lastTestResultSummary = if (isTest) "Playing test audio…" else it.lastTestResultSummary
                    )
                }
            }
        }
    }

    override fun onUtteranceCompleted(utteranceId: String) {
        synchronized(lock) {
            val active = activeRequest
            if (active != null && active.id == utteranceId) {
                cancelWatchdogLocked()
                activeRequest = null
                val now = clockMs()
                val isTest = active.sourceModule == TEST_SOURCE_MODULE
                val diag = _engineState.value.deviceDiagnostics
                val testSummary = if (isTest) {
                    if (diag.isMediaMuted) {
                        "Completed on engine (${diag.audioRouteLabel}), but device media volume is muted."
                    } else {
                        "SUCCESS: Completed playback via ${itEngineLabel()} (${diag.audioRouteLabel})."
                    }
                } else {
                    null
                }
                updateStateLocked {
                    it.copy(
                        isSpeaking = false,
                        lastPlaybackOutcome = VoicePlaybackOutcome.COMPLETED,
                        lastSpokenText = active.text,
                        lastSpokenAtMs = now,
                        lastConfirmedSpokenText = active.text,
                        lastConfirmedSpokenAtMs = now,
                        lastTestResultSummary = testSummary ?: it.lastTestResultSummary,
                        queuedCount = pendingQueue.size
                    )
                }
                if (pendingQueue.isNotEmpty() && backend.isInitialized()) {
                    dispatchNextLocked(forceFlush = false)
                } else {
                    abandonAudioFocusLocked()
                }
            }
        }
    }

    override fun onUtteranceInterrupted(utteranceId: String) {
        synchronized(lock) {
            val active = activeRequest
            if (active != null && active.id == utteranceId) {
                cancelWatchdogLocked()
                activeRequest = null
                val isTest = active.sourceModule == TEST_SOURCE_MODULE
                updateStateLocked {
                    it.copy(
                        isSpeaking = false,
                        lastPlaybackOutcome = VoicePlaybackOutcome.INTERRUPTED,
                        lastTestResultSummary = if (isTest) "Test interrupted before completion." else it.lastTestResultSummary,
                        queuedCount = pendingQueue.size
                    )
                }
                if (pendingQueue.isNotEmpty() && backend.isInitialized()) {
                    dispatchNextLocked(forceFlush = false)
                } else {
                    abandonAudioFocusLocked()
                }
            }
        }
    }

    override fun onUtteranceError(utteranceId: String, message: String, status: VoiceEngineStatus) {
        synchronized(lock) {
            val failed = activeRequest
            cancelWatchdogLocked()
            activeRequest = null
            abandonAudioFocusLocked()
            val isTest = failed?.sourceModule == TEST_SOURCE_MODULE
            updateStateLocked {
                it.copy(
                    isSpeaking = false,
                    lastPlaybackOutcome = VoicePlaybackOutcome.FAILED,
                    lastTestResultSummary = if (isTest) "FAILED: $message" else it.lastTestResultSummary,
                    lastError = message,
                    status = status,
                    queuedCount = pendingQueue.size
                )
            }
            _lastErrorEvent.value = message

            if (failed != null && recoveryAttempts < MAX_RECOVERY_ATTEMPTS && appContext != null) {
                recoveryAttempts += 1
                val ageMs = clockMs() - failed.createdAtMs
                if (failed.isPreview || (ageMs < failed.maxAgeMs && failed.priority.level <= VoicePriority.MILESTONE.level)) {
                    pendingQueue.add(0, failed)
                }
                updateStateLocked { it.copy(recoveryAttempts = recoveryAttempts, queuedCount = pendingQueue.size) }
                startInitializationLocked()
            } else if (pendingQueue.isNotEmpty() && backend.isInitialized()) {
                dispatchNextLocked(forceFlush = false)
            }
        }
    }

    // --- Internal queue, watchdog, fallback & AudioFocus helpers ---

    private fun itEngineLabel(): String =
        _engineState.value.activeEngineLabel.ifBlank { "speech engine" }

    private fun refreshDiagnosticsLocked() {
        val ctx = appContext ?: return
        val diagnostics = VoiceSystemInspector.detectDeviceDiagnostics(ctx)
        val engines = backend.getInstalledEngines(ctx)
            .ifEmpty { VoiceSystemInspector.discoverInstalledEngines(ctx) }
        updateStateLocked {
            it.copy(
                installedEngines = engines,
                selectedEnginePackage = _settings.value.preferredEnginePackage,
                deviceDiagnostics = diagnostics
            )
        }
    }

    private fun findFallbackEngineLocked(
        engines: List<VoiceEngineOption>,
        excludePackage: String
    ): VoiceEngineOption? {
        val enabledAlternatives = engines.filter {
            it.isEnabled && !it.packageName.equals(excludePackage, ignoreCase = true)
        }
        return enabledAlternatives.firstOrNull { it.isGoogleEngine }
            ?: enabledAlternatives.firstOrNull { it.isSamsungEngine }
            ?: enabledAlternatives.firstOrNull()
    }

    private fun startInitializationLocked(): Boolean {
        val ctx = appContext ?: return false
        isInitializing = true
        scheduleInitWatchdogLocked()
        updateStateLocked { it.copy(status = VoiceEngineStatus.INITIALIZING) }
        return try {
            backend.initialize(ctx, _settings.value, this)
            true
        } catch (t: Throwable) {
            cancelInitWatchdogLocked()
            isInitializing = false
            val msg = "Unable to initialize voice engine: ${t.message ?: "error"}"
            updateStateLocked { it.copy(status = VoiceEngineStatus.ENGINE_UNAVAILABLE, lastError = msg) }
            _lastErrorEvent.value = msg
            false
        }
    }

    private fun scheduleInitWatchdogLocked() {
        cancelInitWatchdogLocked()
        initWatchdog = scheduler.schedule({
            synchronized(lock) {
                if (isInitializing && !backend.isInitialized()) {
                    Log.w(TAG, "TTS initialization timed out after ${INIT_WATCHDOG_MS}ms")
                    onEngineError(
                        "Voice engine did not respond while starting. Try switching engines or retrying.",
                        VoiceEngineStatus.ENGINE_UNAVAILABLE
                    )
                }
            }
        }, INIT_WATCHDOG_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelInitWatchdogLocked() {
        initWatchdog?.cancel(false)
        initWatchdog = null
    }

    private fun dispatchNextLocked(forceFlush: Boolean) {
        val nowMs = clockMs()
        pendingQueue.removeAll { req ->
            if (req.isPreview) {
                false
            } else {
                val expired = (nowMs - req.createdAtMs) > req.maxAgeMs
                val staleGps = req.gpsTimestampMs != null && req.gpsTimestampMs > 0L &&
                    (nowMs - req.gpsTimestampMs) > req.maxGpsAgeMs
                expired || staleGps
            }
        }

        val next = pickNextRequestLocked() ?: run {
            activeRequest = null
            abandonAudioFocusLocked()
            updateStateLocked { it.copy(isSpeaking = false, queuedCount = 0) }
            return
        }

        refreshDiagnosticsLocked()
        requestAudioFocusLocked()
        activeRequest = next
        if (!next.isPreview) {
            recordSpokenKeyLocked(next.dedupKey, nowMs)
        }
        if (lastSpokenModule == next.sourceModule) {
            consecutiveModuleCount += 1
        } else {
            lastSpokenModule = next.sourceModule
            consecutiveModuleCount = 1
        }

        scheduleWatchdogLocked(next.id)
        val ok = backend.speak(
            text = next.text,
            utteranceId = next.id,
            flushQueue = forceFlush || next.isPreview || next.priority == VoicePriority.CRITICAL,
            settings = _settings.value
        )
        if (!ok) {
            Log.w(TAG, "Backend speak returned false for module=${next.sourceModule}")
            onUtteranceError(
                next.id,
                "Unable to speak announcement. Voice engine may need reset.",
                VoiceEngineStatus.AUDIO_OUTPUT_ERROR
            )
            return
        }
        // Only mark QUEUED until onStart/onDone callbacks confirm actual playback!
        updateStateLocked {
            it.copy(
                lastSpokenText = next.text,
                lastSpokenAtMs = nowMs,
                lastPlaybackOutcome = if (it.isSpeaking) VoicePlaybackOutcome.PLAYING else VoicePlaybackOutcome.QUEUED,
                queuedCount = pendingQueue.size
            )
        }
    }

    private fun pickNextRequestLocked(): VoiceAnnouncementRequest? {
        if (pendingQueue.isEmpty()) return null
        val sorted = pendingQueue.sortedWith(
            compareBy<VoiceAnnouncementRequest> { if (it.isPreview) 0 else it.priority.level }
                .thenBy { it.createdAtMs }
        )
        val top = sorted.first()
        val chosen = if (!top.isPreview &&
            top.priority != VoicePriority.CRITICAL &&
            consecutiveModuleCount >= MAX_CONSECUTIVE_PER_MODULE &&
            lastSpokenModule == top.sourceModule
        ) {
            sorted.firstOrNull {
                it.priority == top.priority && it.sourceModule != lastSpokenModule
            } ?: top
        } else {
            top
        }
        pendingQueue.remove(chosen)
        return chosen
    }

    private fun trimQueueIfOversizedLocked() {
        while (pendingQueue.size > MAX_QUEUE_SIZE) {
            val dropTarget = pendingQueue
                .filterNot { it.isPreview }
                .maxWithOrNull(compareBy<VoiceAnnouncementRequest> { it.priority.level }.thenByDescending { it.createdAtMs })
                ?: break
            pendingQueue.remove(dropTarget)
        }
    }

    private fun recordSpokenKeyLocked(key: String, timestampMs: Long) {
        lastSpokenByDedupKey.remove(key)
        lastSpokenByDedupKey[key] = timestampMs
        while (lastSpokenByDedupKey.size > MAX_DEDUP_CACHE_SIZE) {
            val oldest = lastSpokenByDedupKey.entries.firstOrNull()?.key ?: break
            lastSpokenByDedupKey.remove(oldest)
        }
    }

    private fun stopActiveSpeechLocked(interrupted: Boolean = false) {
        cancelWatchdogLocked()
        val wasTest = activeRequest?.sourceModule == TEST_SOURCE_MODULE
        activeRequest = null
        backend.stop()
        abandonAudioFocusLocked()
        updateStateLocked {
            it.copy(
                isSpeaking = false,
                lastPlaybackOutcome = if (interrupted) VoicePlaybackOutcome.INTERRUPTED else it.lastPlaybackOutcome,
                lastTestResultSummary = if (wasTest && interrupted) "Test stopped by user." else it.lastTestResultSummary
            )
        }
    }

    private fun scheduleWatchdogLocked(utteranceId: String) {
        cancelWatchdogLocked()
        activeWatchdog = scheduler.schedule({
            synchronized(lock) {
                val active = activeRequest
                if (active != null && active.id == utteranceId) {
                    val isTest = active.sourceModule == TEST_SOURCE_MODULE
                    Log.w(TAG, "Utterance watchdog expired for $utteranceId; releasing audio focus")
                    activeRequest = null
                    abandonAudioFocusLocked()
                    updateStateLocked {
                        it.copy(
                            isSpeaking = false,
                            lastPlaybackOutcome = VoicePlaybackOutcome.TIMED_OUT,
                            lastTestResultSummary = if (isTest) {
                                "TIMED OUT: Engine accepted text but never confirmed completion. Try switching TTS engine."
                            } else {
                                it.lastTestResultSummary
                            },
                            queuedCount = pendingQueue.size
                        )
                    }
                    if (pendingQueue.isNotEmpty() && backend.isInitialized()) {
                        dispatchNextLocked(forceFlush = false)
                    }
                }
            }
        }, UTTERANCE_WATCHDOG_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelWatchdogLocked() {
        activeWatchdog?.cancel(false)
        activeWatchdog = null
    }

    private fun requestAudioFocusLocked() {
        val ctx = appContext ?: return
        runCatching {
            val audioMgr = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build()
                    .also { audioFocusRequest = it }
                val res = audioMgr.requestAudioFocus(req)
                hasAudioFocus = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                val res = audioMgr.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                hasAudioFocus = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
            updateStateLocked {
                it.copy(
                    audioFocusStatus = if (hasAudioFocus) VoiceAudioFocusStatus.GRANTED else VoiceAudioFocusStatus.DENIED
                )
            }
        }
    }

    private fun abandonAudioFocusLocked(keepLostStatus: Boolean = false) {
        if (!hasAudioFocus) {
            if (!keepLostStatus) {
                updateStateLocked { it.copy(audioFocusStatus = VoiceAudioFocusStatus.IDLE) }
            }
            return
        }
        val ctx = appContext ?: run {
            hasAudioFocus = false
            return
        }
        runCatching {
            val audioMgr = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioMgr.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                audioMgr.abandonAudioFocus(audioFocusChangeListener)
            }
        }
        hasAudioFocus = false
        if (!keepLostStatus) {
            updateStateLocked { it.copy(audioFocusStatus = VoiceAudioFocusStatus.IDLE) }
        }
    }

    private inline fun updateStateLocked(transform: (VoiceEngineState) -> VoiceEngineState) {
        _engineState.value = transform(_engineState.value)
    }

    // --- Test hooks ---

    internal fun installBackendForTest(
        testBackend: VoiceSpeechBackend,
        testClockMs: () -> Long = { System.currentTimeMillis() }
    ) {
        synchronized(lock) {
            cancelWatchdogLocked()
            cancelInitWatchdogLocked()
            pendingQueue.clear()
            activeRequest = null
            lastSpokenByDedupKey.clear()
            lastSpokenModule = null
            consecutiveModuleCount = 0
            recoveryAttempts = 0
            hasAudioFocus = false
            micRecordingActiveProvider = { false }
            clockMs = testClockMs
            backend = testBackend
            isInitializing = false
            _settings.value = GlobalVoiceSettings.defaultSettings()
            _engineState.value = VoiceEngineState()
            _lastErrorEvent.value = null
        }
    }

    internal fun restoreDefaultBackendForTest() {
        synchronized(lock) {
            cancelWatchdogLocked()
            cancelInitWatchdogLocked()
            pendingQueue.clear()
            activeRequest = null
            lastSpokenByDedupKey.clear()
            lastSpokenModule = null
            consecutiveModuleCount = 0
            recoveryAttempts = 0
            hasAudioFocus = false
            micRecordingActiveProvider = { false }
            clockMs = { System.currentTimeMillis() }
            backend = AndroidTtsSpeechBackend()
            isInitializing = false
            _settings.value = GlobalVoiceSettings.defaultSettings()
            _engineState.value = VoiceEngineState()
            _lastErrorEvent.value = null
        }
    }
}
