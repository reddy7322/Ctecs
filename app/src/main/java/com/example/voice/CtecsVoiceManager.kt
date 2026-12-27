package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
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
import com.example.model.VoiceAnnouncementRequest
import com.example.model.VoiceEnqueueResult
import com.example.model.VoiceEngineState
import com.example.model.VoiceEngineStatus
import com.example.model.VoiceLanguageOption
import com.example.model.VoiceOption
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
            activeVoiceName: String
        )
        fun onEngineWarning(
            status: VoiceEngineStatus,
            message: String,
            missingLanguageTag: String? = null
        )
        fun onEngineError(message: String)
        fun onUtteranceStarted(utteranceId: String)
        fun onUtteranceCompleted(utteranceId: String)
        fun onUtteranceError(utteranceId: String, message: String)
    }

    fun initialize(context: Context, settings: GlobalVoiceSettings, listener: Listener)
    fun applySettings(settings: GlobalVoiceSettings): VoiceEngineStatus
    fun speak(text: String, utteranceId: String, flushQueue: Boolean, settings: GlobalVoiceSettings): Boolean
    fun stop()
    fun shutdown()
    fun isInitialized(): Boolean
}

/**
 * Production Android [TextToSpeech] backend used exclusively by [CtecsVoiceManager].
 * Ensures only ONE TTS instance ever exists across the entire CTECS process.
 */
private class AndroidTtsSpeechBackend : VoiceSpeechBackend {

    private var tts: TextToSpeech? = null
    private var listener: VoiceSpeechBackend.Listener? = null
    @Volatile
    private var ready: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentSettings: GlobalVoiceSettings = GlobalVoiceSettings()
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
        lastStatus = VoiceEngineStatus.INITIALIZING
        lastWarningMessage = null
        lastMissingLangTag = null

        val appCtx = context.applicationContext
        try {
            val engine = TextToSpeech(appCtx) { status ->
                mainHandler.post {
                    handleInitResult(status)
                }
            }
            tts = engine
        } catch (t: Throwable) {
            ready = false
            lastStatus = VoiceEngineStatus.ERROR
            Log.e(TAG, "Failed creating TextToSpeech engine", t)
            listener.onEngineError("Unable to start Text-to-Speech engine: ${t.message ?: "unavailable"}")
        }
    }

    private fun handleInitResult(status: Int) {
        val engine = tts ?: return
        val cb = listener ?: return
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            lastStatus = VoiceEngineStatus.ERROR
            Log.w(TAG, "TextToSpeech init failed status=$status")
            cb.onEngineError("Text-to-Speech engine failed to initialize (code $status).")
            return
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                runCatching {
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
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
                    listener?.onUtteranceError(id, "Text-to-Speech playback failed.")
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    val id = utteranceId ?: return
                    listener?.onUtteranceError(id, mapErrorCode(errorCode))
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    val id = utteranceId ?: return
                    listener?.onUtteranceCompleted(id)
                }
            })

            ready = true
            val appliedStatus = applySettingsInternal(engine, currentSettings)
            val languages = discoverLanguages(engine)
            val voices = discoverVoices(engine)
            val activeLangTag = engine.language?.toLanguageTag().orEmpty()
            val activeVoiceName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                runCatching { engine.voice?.name.orEmpty() }.getOrDefault("")
            } else {
                ""
            }

            cb.onEngineReady(languages, voices, activeLangTag, activeVoiceName)
            if (appliedStatus != VoiceEngineStatus.READY && !lastWarningMessage.isNullOrBlank()) {
                cb.onEngineWarning(appliedStatus, lastWarningMessage!!, lastMissingLangTag)
            }
        } catch (t: Throwable) {
            ready = false
            lastStatus = VoiceEngineStatus.ERROR
            Log.e(TAG, "Error configuring TextToSpeech engine", t)
            cb.onEngineError("Voice engine setup error: ${t.message ?: "unknown error"}")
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
                "Voice data missing for $missingLabel. Falling back to available language."
            } else {
                "Language $missingLabel is not supported by this voice engine. Using default language."
            }
            resolvedStatus = VoiceEngineStatus.LANGUAGE_MISSING
            // Fallback to English or device default so speech stays audible whenever possible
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
                    lastWarningMessage = "Selected voice '${settings.voiceName}' could not be loaded. Using default voice."
                    resolvedStatus = VoiceEngineStatus.VOICE_UNSUPPORTED
                }
            } else {
                lastWarningMessage = "Selected voice is unavailable on this device. Using default voice."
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
        if (old != null) {
            runCatching { old.setOnUtteranceProgressListener(null) }
            runCatching { old.stop() }
            runCatching { old.shutdown() }
        }
        lastStatus = VoiceEngineStatus.UNINITIALIZED
    }

    override fun isInitialized(): Boolean = ready && tts != null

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
 * - One unified [GlobalVoiceSettings] applied immediately everywhere.
 * - Priority arbitration (CRITICAL > NAVIGATION > MILESTONE > SURVEY_CAMERA > INFO).
 * - Duplicate suppression, stale GPS/chainage cancellation, and module fairness.
 * - Proper Android AudioFocus acquisition and abandonment (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`).
 * - Safe failure detection, bounded reinitialization recovery, and honest error reporting.
 */
object CtecsVoiceManager : VoiceSpeechBackend.Listener {

    private const val TAG = "CtecsVoiceManager"
    private const val MAX_QUEUE_SIZE = 12
    private const val MAX_CONSECUTIVE_PER_MODULE = 2
    private const val MAX_RECOVERY_ATTEMPTS = 2
    private const val UTTERANCE_WATCHDOG_MS = 18_000L
    private const val MAX_DEDUP_CACHE_SIZE = 64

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
                    val active = activeRequest
                    if (active != null && active.priority != VoicePriority.CRITICAL) {
                        cancelWatchdogLocked()
                        activeRequest = null
                        backend.stop()
                        abandonAudioFocusLocked()
                        updateStateLocked { it.copy(isSpeaking = false, queuedCount = pendingQueue.size) }
                    }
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
                val clean = initialSettings.normalized()
                _settings.value = clean
            }
            if (!backend.isInitialized() && !isInitializing) {
                startInitializationLocked()
            }
        }
    }

    /**
     * Synchronizes updated [GlobalVoiceSettings] immediately across all future and active speech.
     */
    fun applySettings(newSettings: GlobalVoiceSettings) {
        val clean = newSettings.normalized()
        synchronized(lock) {
            val previous = _settings.value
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
                    stopActiveSpeechLocked()
                }
            }

            if (backend.isInitialized()) {
                val status = backend.applySettings(clean)
                updateStateLocked { current ->
                    val shouldClearError = status == VoiceEngineStatus.READY
                    current.copy(
                        status = status,
                        activeLanguageTag = clean.languageTag.ifBlank { current.activeLanguageTag },
                        activeVoiceName = clean.voiceName.ifBlank { current.activeVoiceName },
                        queuedCount = pendingQueue.size,
                        lastError = if (shouldClearError) null else current.lastError,
                        missingLanguageTag = if (shouldClearError) null else current.missingLanguageTag
                    )
                }
            } else if (clean.enabled && !previous.enabled && appContext != null && !isInitializing) {
                recoveryAttempts = 0
                startInitializationLocked()
            }
        }
    }

    /**
     * Requests a safe voice announcement from any CTECS module.
     * Applies global voice policy, stale GPS rejection, deduplication, priority preemption,
     * audio focus, and engine recovery.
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

            // 2. Reject zero volume (unless user explicitly tapped preview)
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

    /**
     * Convenience wrapper for modules submitting simple text announcements.
     */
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

    /**
     * Speaks an immediate preview sample using [settingsOverride] (if supplied) or current global settings.
     * Bypasses global Voice OFF and duplicate cooldown so users can always test voices before enabling.
     */
    fun preview(
        context: Context,
        sampleText: String,
        settingsOverride: GlobalVoiceSettings? = null
    ): VoiceEnqueueResult {
        if (settingsOverride != null) {
            synchronized(lock) {
                val clean = settingsOverride.normalized()
                _settings.value = clean
                if (backend.isInitialized()) {
                    backend.applySettings(clean)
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
     * Attempts a safe manual reinitialization after TTS engine failures or newly installed voice packs.
     */
    fun retryEngine(context: Context) {
        synchronized(lock) {
            appContext = context.applicationContext
            recoveryAttempts = 0
            _lastErrorEvent.value = null
            cancelWatchdogLocked()
            activeRequest = null
            abandonAudioFocusLocked()
            startInitializationLocked()
        }
    }

    /**
     * Clears any displayed error message without altering speech settings.
     */
    fun clearError() {
        synchronized(lock) {
            _lastErrorEvent.value = null
            updateStateLocked { it.copy(lastError = null) }
        }
    }

    /**
     * Stops currently playing speech and clears pending utterances matching [sourceModule]
     * (or all pending utterances if [sourceModule] is null).
     */
    fun stop(sourceModule: String? = null) {
        synchronized(lock) {
            if (sourceModule == null) {
                pendingQueue.clear()
                stopActiveSpeechLocked()
            } else {
                pendingQueue.removeAll { it.sourceModule == sourceModule }
                if (activeRequest?.sourceModule == sourceModule) {
                    stopActiveSpeechLocked()
                    if (pendingQueue.isNotEmpty() && backend.isInitialized()) {
                        dispatchNextLocked(forceFlush = false)
                    }
                }
            }
            updateStateLocked { it.copy(queuedCount = pendingQueue.size) }
        }
    }

    /**
     * Releases all TTS and AudioFocus resources cleanly when the process is shutting down.
     */
    fun shutdown() {
        synchronized(lock) {
            cancelWatchdogLocked()
            pendingQueue.clear()
            activeRequest = null
            abandonAudioFocusLocked()
            isInitializing = false
            backend.shutdown()
            _engineState.value = VoiceEngineState(status = VoiceEngineStatus.UNINITIALIZED)
        }
    }

    fun openInstallTtsData(context: Context): Boolean {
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
        activeVoiceName: String
    ) {
        synchronized(lock) {
            isInitializing = false
            recoveryAttempts = 0
            _lastErrorEvent.value = null
            updateStateLocked {
                it.copy(
                    status = VoiceEngineStatus.READY,
                    availableLanguages = languages,
                    availableVoices = voices,
                    activeLanguageTag = activeLanguageTag,
                    activeVoiceName = activeVoiceName,
                    lastError = null,
                    missingLanguageTag = null,
                    recoveryAttempts = 0,
                    queuedCount = pendingQueue.size
                )
            }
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
            updateStateLocked {
                it.copy(
                    status = status,
                    lastError = message,
                    missingLanguageTag = missingLanguageTag
                )
            }
            _lastErrorEvent.value = message
        }
    }

    override fun onEngineError(message: String) {
        synchronized(lock) {
            isInitializing = false
            cancelWatchdogLocked()
            activeRequest = null
            abandonAudioFocusLocked()
            updateStateLocked {
                it.copy(
                    status = VoiceEngineStatus.ERROR,
                    isSpeaking = false,
                    lastError = message,
                    recoveryAttempts = recoveryAttempts,
                    queuedCount = pendingQueue.size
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
                updateStateLocked { it.copy(isSpeaking = true) }
            }
        }
    }

    override fun onUtteranceCompleted(utteranceId: String) {
        synchronized(lock) {
            val active = activeRequest
            if (active != null && active.id == utteranceId) {
                cancelWatchdogLocked()
                activeRequest = null
                updateStateLocked {
                    it.copy(
                        isSpeaking = false,
                        lastSpokenText = active.text,
                        lastSpokenAtMs = clockMs(),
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

    override fun onUtteranceError(utteranceId: String, message: String) {
        synchronized(lock) {
            val failed = activeRequest
            cancelWatchdogLocked()
            activeRequest = null
            abandonAudioFocusLocked()
            updateStateLocked {
                it.copy(
                    isSpeaking = false,
                    lastError = message,
                    status = VoiceEngineStatus.ERROR,
                    queuedCount = pendingQueue.size
                )
            }
            _lastErrorEvent.value = message

            if (failed != null && recoveryAttempts < MAX_RECOVERY_ATTEMPTS && appContext != null) {
                recoveryAttempts += 1
                // Re-queue failed utterance only if it is still fresh and important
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

    // --- Internal queue & AudioFocus helpers ---

    private fun startInitializationLocked(): Boolean {
        val ctx = appContext ?: return false
        isInitializing = true
        updateStateLocked { it.copy(status = VoiceEngineStatus.INITIALIZING) }
        return try {
            backend.initialize(ctx, _settings.value, this)
            true
        } catch (t: Throwable) {
            isInitializing = false
            val msg = "Unable to initialize voice engine: ${t.message ?: "error"}"
            updateStateLocked { it.copy(status = VoiceEngineStatus.ERROR, lastError = msg) }
            _lastErrorEvent.value = msg
            false
        }
    }

    private fun dispatchNextLocked(forceFlush: Boolean) {
        val nowMs = clockMs()
        // Drop any expired or stale-GPS items before choosing next announcement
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
            onUtteranceError(next.id, "Unable to speak announcement. Voice engine may need reset.")
            return
        }
        updateStateLocked {
            it.copy(
                isSpeaking = true,
                lastSpokenText = next.text,
                lastSpokenAtMs = nowMs,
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
            // Avoid one module starving another module at the same priority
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
            // Drop lowest-priority oldest announcement first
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

    private fun stopActiveSpeechLocked() {
        cancelWatchdogLocked()
        activeRequest = null
        backend.stop()
        abandonAudioFocusLocked()
        updateStateLocked { it.copy(isSpeaking = false) }
    }

    private fun scheduleWatchdogLocked(utteranceId: String) {
        cancelWatchdogLocked()
        activeWatchdog = scheduler.schedule({
            synchronized(lock) {
                if (activeRequest?.id == utteranceId) {
                    Log.w(TAG, "Utterance watchdog expired for $utteranceId; releasing audio focus")
                    activeRequest = null
                    abandonAudioFocusLocked()
                    updateStateLocked { it.copy(isSpeaking = false, queuedCount = pendingQueue.size) }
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
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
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
        }
    }

    private fun abandonAudioFocusLocked() {
        if (!hasAudioFocus) return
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
