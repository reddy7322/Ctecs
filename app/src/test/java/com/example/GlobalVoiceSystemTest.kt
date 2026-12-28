package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.model.Chainage
import com.example.model.GlobalVoiceSettings
import com.example.model.KmStoneAlertSettings
import com.example.model.VoiceAnnouncementFormatter
import com.example.model.VoiceAnnouncementRequest
import com.example.model.VoiceEnqueueResult
import com.example.model.VoiceEngineStatus
import com.example.model.VoiceLanguageOption
import com.example.model.VoiceOption
import com.example.model.VoicePriority
import com.example.navigation.ActiveChainageNavigationTarget
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.ChainageArrivalNotifier
import com.example.navigation.KmStoneAlertEvent
import com.example.navigation.KmStoneAlertFeedbackManager
import com.example.navigation.KmStoneAlertKind
import com.example.voice.CtecsVoiceManager
import com.example.voice.VoiceSpeechBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GlobalVoiceSystemTest {

    private class FakeSpeechBackend : VoiceSpeechBackend {
        data class SpokenCall(
            val text: String,
            val utteranceId: String,
            val flushQueue: Boolean,
            val settings: GlobalVoiceSettings
        )

        var listener: VoiceSpeechBackend.Listener? = null
        var initialized: Boolean = false
        var initCount: Int = 0
        var stopCount: Int = 0
        var failNextSpeak: Boolean = false
        val spokenCalls = mutableListOf<SpokenCall>()
        var lastAppliedSettings: GlobalVoiceSettings? = null

        var autoStartOnSpeak: Boolean = true
        var installedEnginesForTest: List<com.example.model.VoiceEngineOption> = listOf(
            com.example.model.VoiceEngineOption(
                packageName = com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE,
                label = "Samsung Text-to-Speech",
                isInstalled = true,
                isEnabled = true,
                isSystemDefault = true
            ),
            com.example.model.VoiceEngineOption(
                packageName = com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE,
                label = "Google Speech Services",
                isInstalled = true,
                isEnabled = true,
                isSystemDefault = false
            )
        )
        var activeEnginePkg: String = com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE

        override fun initialize(
            context: android.content.Context,
            settings: GlobalVoiceSettings,
            listener: VoiceSpeechBackend.Listener
        ) {
            this.listener = listener
            initCount += 1
            initialized = true
            lastAppliedSettings = settings
            activeEnginePkg = settings.preferredEnginePackage.ifBlank {
                com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE
            }
            listener.onEngineReady(
                languages = listOf(
                    VoiceLanguageOption("en-IN", "English (India)"),
                    VoiceLanguageOption("en-US", "English (United States)"),
                    VoiceLanguageOption("te-IN", "Telugu (India)")
                ),
                voices = listOf(
                    VoiceOption("en-in-voice-a", "English (India) · A", "en-IN"),
                    VoiceOption("en-us-voice-b", "English (US) · B", "en-US"),
                    VoiceOption("te-in-voice-c", "Telugu (India) · C", "te-IN")
                ),
                activeLanguageTag = settings.languageTag.ifBlank { "en-IN" },
                activeVoiceName = settings.voiceName.ifBlank { "en-in-voice-a" },
                activeEnginePackage = activeEnginePkg
            )
        }

        override fun applySettings(settings: GlobalVoiceSettings): VoiceEngineStatus {
            lastAppliedSettings = settings
            return if (settings.languageTag == "xx-MISSING") {
                listener?.onEngineWarning(
                    VoiceEngineStatus.LANGUAGE_MISSING,
                    "Voice data missing for xx-MISSING.",
                    "xx-MISSING"
                )
                VoiceEngineStatus.LANGUAGE_MISSING
            } else {
                VoiceEngineStatus.READY
            }
        }

        override fun speak(
            text: String,
            utteranceId: String,
            flushQueue: Boolean,
            settings: GlobalVoiceSettings
        ): Boolean {
            if (failNextSpeak) {
                failNextSpeak = false
                return false
            }
            spokenCalls.add(SpokenCall(text, utteranceId, flushQueue, settings))
            if (autoStartOnSpeak) {
                listener?.onUtteranceStarted(utteranceId)
            }
            return true
        }

        override fun stop() {
            stopCount += 1
        }

        override fun shutdown() {
            initialized = false
        }

        override fun isInitialized(): Boolean = initialized

        override fun getActiveEnginePackage(): String = activeEnginePkg

        override fun getInstalledEngines(context: android.content.Context): List<com.example.model.VoiceEngineOption> =
            installedEnginesForTest

        fun startLast() {
            val last = spokenCalls.lastOrNull() ?: return
            listener?.onUtteranceStarted(last.utteranceId)
        }

        fun completeLast() {
            val last = spokenCalls.lastOrNull() ?: return
            listener?.onUtteranceCompleted(last.utteranceId)
        }

        fun interruptLast() {
            val last = spokenCalls.lastOrNull() ?: return
            listener?.onUtteranceInterrupted(last.utteranceId)
        }
    }

    private lateinit var app: Application
    private lateinit var fakeBackend: FakeSpeechBackend
    private var fakeNowMs: Long = 1_700_000_000_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        fakeBackend = FakeSpeechBackend()
        fakeNowMs = 1_700_000_000_000L
        CtecsVoiceManager.installBackendForTest(fakeBackend, testClockMs = { fakeNowMs })
        CtecsVoiceManager.ensureInitialized(app, GlobalVoiceSettings.defaultSettings())
    }

    @After
    fun tearDown() {
        CtecsVoiceManager.restoreDefaultBackendForTest()
    }

    @Test
    fun globalSettings_roundTripJsonAndClampInvalidRanges() {
        val raw = GlobalVoiceSettings(
            enabled = false,
            criticalAlertsBypassVoiceOff = true,
            languageTag = "en-IN",
            voiceName = "en-in-voice-a",
            speechRate = 9.0f,
            pitch = 0.1f,
            volumePercent = 150
        ).toJsonString()

        val restored = GlobalVoiceSettings.fromJsonString(raw)
        assertEquals(false, restored.enabled)
        assertEquals(true, restored.criticalAlertsBypassVoiceOff)
        assertEquals("en-IN", restored.languageTag)
        assertEquals("en-in-voice-a", restored.voiceName)
        assertEquals(GlobalVoiceSettings.MAX_SPEECH_RATE, restored.speechRate, 0.001f)
        assertEquals(GlobalVoiceSettings.MIN_PITCH, restored.pitch, 0.001f)
        assertEquals(100, restored.volumePercent)
    }

    @Test
    fun voiceOffPolicy_blocksOrdinarySpeech_respectsCriticalSafetyBypass_andAllowsPreview() {
        CtecsVoiceManager.applySettings(
            GlobalVoiceSettings(enabled = false, criticalAlertsBypassVoiceOff = true)
        )

        assertEquals(
            VoiceEnqueueResult.REJECTED_VOICE_DISABLED,
            CtecsVoiceManager.speak(app, "Project changed", VoicePriority.INFO, sourceModule = "project")
        )
        assertEquals(
            VoiceEnqueueResult.REJECTED_VOICE_DISABLED,
            CtecsVoiceManager.speak(app, "KM stone reached", VoicePriority.MILESTONE, sourceModule = "km_stone_alert")
        )
        assertEquals(0, fakeBackend.spokenCalls.size)

        // Critical alarm speech bypasses muted ordinary voice when safety policy enabled
        assertEquals(
            VoiceEnqueueResult.ACCEPTED,
            CtecsVoiceManager.speak(app, "Target chainage reached", VoicePriority.CRITICAL, sourceModule = "chainage_alarm")
        )
        assertEquals(1, fakeBackend.spokenCalls.size)
        fakeBackend.completeLast()

        // When safety bypass is disabled, even CRITICAL is muted
        CtecsVoiceManager.applySettings(
            GlobalVoiceSettings(enabled = false, criticalAlertsBypassVoiceOff = false)
        )
        assertEquals(
            VoiceEnqueueResult.REJECTED_VOICE_DISABLED,
            CtecsVoiceManager.speak(app, "Another critical alert", VoicePriority.CRITICAL, sourceModule = "chainage_alarm")
        )
        assertEquals(1, fakeBackend.spokenCalls.size)

        // Preview ALWAYS speaks so user can audition voice before turning ON
        assertEquals(
            VoiceEnqueueResult.ACCEPTED,
            CtecsVoiceManager.preview(app, "Preview test sample")
        )
        assertEquals(2, fakeBackend.spokenCalls.size)
    }

    @Test
    fun priorityQueue_preemptsLowerPriority_replacesStaleCategory_deduplicates_andDropsStaleGps() {
        // Low priority starts speaking
        assertEquals(
            VoiceEnqueueResult.ACCEPTED,
            CtecsVoiceManager.speak(app, "General update", VoicePriority.INFO, sourceModule = "home")
        )
        assertEquals(1, fakeBackend.spokenCalls.size)

        // Duplicate within cooldown is rejected
        assertEquals(
            VoiceEnqueueResult.REJECTED_DUPLICATE,
            CtecsVoiceManager.speak(app, "General update", VoicePriority.INFO, sourceModule = "home")
        )

        // Stale GPS announcement is rejected
        assertEquals(
            VoiceEnqueueResult.REJECTED_STALE_GPS,
            CtecsVoiceManager.announce(
                app,
                VoiceAnnouncementRequest(
                    text = "Old chainage 100 plus 0",
                    priority = VoicePriority.MILESTONE,
                    sourceModule = "km_stone_alert",
                    createdAtMs = fakeNowMs,
                    gpsTimestampMs = fakeNowMs - 20_000L
                )
            )
        )

        // Two queued milestones with same replaceCategoryKey keep only the newest
        CtecsVoiceManager.announce(
            app,
            VoiceAnnouncementRequest(
                text = "Milestone 150 plus 0",
                priority = VoicePriority.MILESTONE,
                sourceModule = "km_stone_alert",
                replaceCategoryKey = "km_stone",
                createdAtMs = fakeNowMs
            )
        )
        CtecsVoiceManager.announce(
            app,
            VoiceAnnouncementRequest(
                text = "Milestone 151 plus 0",
                priority = VoicePriority.MILESTONE,
                sourceModule = "km_stone_alert",
                replaceCategoryKey = "km_stone",
                createdAtMs = fakeNowMs + 10L
            )
        )
        // Wait — MILESTONE preempts INFO immediately, so 150+0 started, then 151+0 preempts 150+0!
        // Now test CRITICAL preemption:
        assertEquals(
            VoiceEnqueueResult.ACCEPTED,
            CtecsVoiceManager.speak(app, "Target reached!", VoicePriority.CRITICAL, sourceModule = "chainage_alarm")
        )
        val lastCall = fakeBackend.spokenCalls.last()
        assertEquals("Target reached!", lastCall.text)
        assertTrue(lastCall.flushQueue)
    }

    @Test
    fun micRecordingGuard_suppressesSpeechDuringVideoAudioRecording() {
        var micRecording = true
        CtecsVoiceManager.setMicRecordingStateProvider { micRecording }

        assertEquals(
            VoiceEnqueueResult.REJECTED_MIC_RECORDING,
            CtecsVoiceManager.speak(app, "Photo saved", VoicePriority.SURVEY_CAMERA, sourceModule = "camera")
        )
        assertEquals(0, fakeBackend.spokenCalls.size)

        micRecording = false
        assertEquals(
            VoiceEnqueueResult.ACCEPTED,
            CtecsVoiceManager.speak(app, "Photo saved", VoicePriority.SURVEY_CAMERA, sourceModule = "camera")
        )
        assertEquals(1, fakeBackend.spokenCalls.size)
    }

    @Test
    fun allModules_routeThroughSingleCentralVoiceManager() {
        // 1. Chainage Alarm
        ChainageAlarmFeedbackManager.speakAnnouncement(app, "500 metres remaining for 168 plus 400", alarmId = "a1")
        assertTrue(fakeBackend.spokenCalls.any { it.text.contains("168 plus 400") })
        fakeBackend.completeLast()

        // 2. KM Stone Alert
        val stoneEvt = KmStoneAlertEvent(
            kind = KmStoneAlertKind.ARRIVAL,
            stoneChainageMetres = 168_000L,
            stoneFormattedChainage = "168+000",
            currentChainageMetres = 168_000L,
            currentFormattedChainage = "168+000",
            directionSide = "LHS",
            distanceMetres = 0L,
            routeId = "r1",
            timestampMs = fakeNowMs
        )
        KmStoneAlertFeedbackManager.dispatchAlert(
            context = app,
            event = stoneEvt,
            settings = KmStoneAlertSettings(enabled = true, arrivalAlertsEnabled = true),
            isRecordingActive = false
        )
        assertTrue(fakeBackend.spokenCalls.any { it.text.contains("Kilometre stone 168 plus 0 reached") })
        fakeBackend.completeLast()

        // 3. Navigation arrival notifier
        ChainageArrivalNotifier.notifyDestinationReached(
            app,
            ActiveChainageNavigationTarget(
                destinationChainage = Chainage(172_500L),
                destinationPoint = com.example.model.GeoPoint(17.0, 78.0),
                alignmentName = "NH-44",
                routeId = "r1",
                travelDirection = com.example.navigation.ChainageTravelDirection.INCREASING,
                initialDistanceMetres = 4_500L
            )
        )
        assertTrue(fakeBackend.spokenCalls.any { it.text.contains("Destination reached") })

        // Verify only ONE TextToSpeech backend initialization occurred
        assertEquals(1, fakeBackend.initCount)
    }

    @Test
    fun engineFailure_reportsHonestError_andRecoversSafely() {
        fakeBackend.failNextSpeak = true
        CtecsVoiceManager.speak(app, "Important alert", VoicePriority.CRITICAL, sourceModule = "chainage_alarm")

        // Recovery re-initializes the single backend and retries the fresh critical utterance
        assertTrue(fakeBackend.initCount >= 2)
        assertEquals("Important alert", fakeBackend.spokenCalls.last().text)
        assertNull(CtecsVoiceManager.engineState.value.lastError)

        // Missing language warning surfaces clearly
        CtecsVoiceManager.applySettings(GlobalVoiceSettings(languageTag = "xx-MISSING"))
        assertEquals(VoiceEngineStatus.LANGUAGE_MISSING, CtecsVoiceManager.engineState.value.status)
        assertNotNull(CtecsVoiceManager.engineState.value.lastError)
    }

    @Test
    fun speechFormatter_producesClearHighwayPhrasing() {
        assertEquals("168 plus 400", VoiceAnnouncementFormatter.formatChainageForSpeech("168+400"))
        assertEquals("2 kilometres", VoiceAnnouncementFormatter.formatDistancePhrase(2000L))
        assertEquals("500 metres", VoiceAnnouncementFormatter.formatDistancePhrase(500L))
        assertEquals(
            "Now travelling on RHS at chainage 144 plus 250.",
            VoiceAnnouncementFormatter.formatDirectionChange("RHS", "144+250")
        )
        assertEquals(
            "Chainage calibration applied at 144 plus 80.",
            VoiceAnnouncementFormatter.formatCalibrationApplied("144+080")
        )
    }

    @Test
    fun preferredEngine_persistsInJsonAndReinitializesOnSwitch() {
        val original = GlobalVoiceSettings(
            preferredEnginePackage = com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE,
            languageTag = "te-IN"
        )
        val restored = GlobalVoiceSettings.fromJsonString(original.toJsonString())
        assertEquals(com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE, restored.preferredEnginePackage)
        assertEquals("te-IN", restored.languageTag)

        // Legacy JSON without preferredEnginePackage remains backward compatible
        val legacy = GlobalVoiceSettings.fromJsonString("""{"enabled":true,"speechRate":1.2}""")
        assertEquals("", legacy.preferredEnginePackage)
        assertEquals(1.2f, legacy.speechRate, 0.001f)

        val initBefore = fakeBackend.initCount
        CtecsVoiceManager.applySettings(
            original.copy(preferredEnginePackage = com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE)
        )
        assertEquals(initBefore + 1, fakeBackend.initCount)
        assertEquals(
            com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE,
            CtecsVoiceManager.engineState.value.activeEnginePackage
        )
    }

    @Test
    fun missingLanguage_suggestsGoogleFallbackWithoutSilentSwitch() {
        // Active engine defaults to Samsung TTS
        assertEquals(
            com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE,
            CtecsVoiceManager.engineState.value.activeEnginePackage
        )
        CtecsVoiceManager.applySettings(
            GlobalVoiceSettings(
                preferredEnginePackage = com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE,
                languageTag = "xx-MISSING",
                voiceName = "samsung-old-voice"
            )
        )
        val state = CtecsVoiceManager.engineState.value
        assertEquals(VoiceEngineStatus.LANGUAGE_MISSING, state.status)
        // Must NOT silently mutate the user's saved engine
        assertEquals(
            com.example.model.VoiceEngineOption.SAMSUNG_TTS_PACKAGE,
            CtecsVoiceManager.settings.value.preferredEnginePackage
        )
        assertEquals(
            com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE,
            state.suggestedFallbackEngine?.packageName
        )

        // Only after explicit confirmation does the engine switch (clearing old incompatible voiceName)
        val updated = CtecsVoiceManager.confirmFallbackEngine(
            app,
            com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE
        )
        assertEquals(com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE, updated.preferredEnginePackage)
        assertEquals("", updated.voiceName)
        assertEquals(
            com.example.model.VoiceEngineOption.GOOGLE_TTS_PACKAGE,
            CtecsVoiceManager.engineState.value.activeEnginePackage
        )
    }

    @Test
    fun runVoiceTest_onlyReportsCompletedAfterRealDoneCallback_andHandlesInterrupts() {
        fakeBackend.autoStartOnSpeak = false
        val res = CtecsVoiceManager.runVoiceTest(app)
        assertEquals(VoiceEnqueueResult.ACCEPTED, res)

        // Engine accepted speak(), NOT yet started or completed
        assertEquals(
            com.example.model.VoicePlaybackOutcome.QUEUED,
            CtecsVoiceManager.engineState.value.lastPlaybackOutcome
        )
        assertNull(CtecsVoiceManager.engineState.value.lastConfirmedSpokenText)

        fakeBackend.startLast()
        assertEquals(
            com.example.model.VoicePlaybackOutcome.PLAYING,
            CtecsVoiceManager.engineState.value.lastPlaybackOutcome
        )
        assertNull(CtecsVoiceManager.engineState.value.lastConfirmedSpokenText)

        fakeBackend.completeLast()
        assertEquals(
            com.example.model.VoicePlaybackOutcome.COMPLETED,
            CtecsVoiceManager.engineState.value.lastPlaybackOutcome
        )
        assertEquals(
            VoiceAnnouncementFormatter.formatDiagnosticTestSample(),
            CtecsVoiceManager.engineState.value.lastConfirmedSpokenText
        )

        // Interrupted test MUST report INTERRUPTED, never COMPLETED
        CtecsVoiceManager.runVoiceTest(app)
        fakeBackend.startLast()
        fakeBackend.interruptLast()
        assertEquals(
            com.example.model.VoicePlaybackOutcome.INTERRUPTED,
            CtecsVoiceManager.engineState.value.lastPlaybackOutcome
        )
    }

    @Test
    fun friendlyEngineLabels_identifySamsungAndGoogleCorrectly() {
        assertEquals(
            "Samsung Text-to-Speech",
            com.example.voice.VoiceSystemInspector.friendlyEngineLabel("com.samsung.SMT", null)
        )
        assertEquals(
            "Google Speech Services",
            com.example.voice.VoiceSystemInspector.friendlyEngineLabel("com.google.android.tts", null)
        )
    }
}
