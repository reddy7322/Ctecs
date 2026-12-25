package com.example.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ChainageAlarmSideFilter(val storageKey: String, val label: String) {
    ANY("ANY", "Both Sides"),
    LHS("LHS", "LHS"),
    RHS("RHS", "RHS");

    companion object {
        fun fromStorageKey(raw: String?): ChainageAlarmSideFilter {
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: ANY
        }
    }
}

enum class ChainageAlarmDirectionFilter(val storageKey: String, val label: String) {
    ANY("ANY", "Both (FWD/REV)"),
    FWD("FWD", "FWD"),
    REV("REV", "REV");

    companion object {
        fun fromStorageKey(raw: String?): ChainageAlarmDirectionFilter {
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: ANY
        }
    }
}

enum class ChainageAlarmAlertMode(val storageKey: String, val label: String) {
    SOUND_ONLY("SOUND_ONLY", "Sound only"),
    VOICE_ONLY("VOICE_ONLY", "Voice only (TTS)"),
    SOUND_AND_VOICE("SOUND_AND_VOICE", "Sound + Voice");

    val playsSound: Boolean
        get() = this == SOUND_ONLY || this == SOUND_AND_VOICE

    val speaksVoice: Boolean
        get() = this == VOICE_ONLY || this == SOUND_AND_VOICE

    companion object {
        fun fromStorageKey(raw: String?): ChainageAlarmAlertMode {
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: SOUND_AND_VOICE
        }
    }
}

enum class ChainageAlarmSoundSource(val storageKey: String, val label: String) {
    DEFAULT_SYSTEM_ALARM("DEFAULT_SYSTEM_ALARM", "Default System Alarm"),
    DEVICE_ALARM("DEVICE_ALARM", "Device Alarm Tones"),
    NOTIFICATION_TONE("NOTIFICATION_TONE", "Notification Tones"),
    RINGTONE("RINGTONE", "Available Ringtones"),
    CUSTOM_AUDIO("CUSTOM_AUDIO", "Custom Audio"),
    SILENT("SILENT", "Silent");

    companion object {
        fun fromStorageKey(raw: String?): ChainageAlarmSoundSource {
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: DEFAULT_SYSTEM_ALARM
        }
    }
}

enum class ChainageAlarmLifecycleState(val storageKey: String, val label: String) {
    ENABLED("ENABLED", "Active"),
    APPROACHING("APPROACHING", "Approaching"),
    TRIGGERED("TRIGGERED", "Triggered"),
    SNOOZED("SNOOZED", "Snoozed"),
    DISMISSED("DISMISSED", "Dismissed"),
    COMPLETED("COMPLETED", "Completed"),
    DISABLED("DISABLED", "Paused");

    val isTerminalOrInactive: Boolean
        get() = this == DISMISSED || this == COMPLETED || this == DISABLED

    companion object {
        fun fromStorageKey(raw: String?, fallbackEnabled: Boolean): ChainageAlarmLifecycleState {
            val matched = entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            }
            if (matched != null) return matched
            return if (fallbackEnabled) ENABLED else DISABLED
        }
    }
}

data class ChainageAlarmItem(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val targetChainageMetres: Long = 145_000L,
    val sideFilter: ChainageAlarmSideFilter = ChainageAlarmSideFilter.ANY,
    val directionFilter: ChainageAlarmDirectionFilter = ChainageAlarmDirectionFilter.ANY,
    val stageDistancesMetres: List<Int> = listOf(500, 100, 0),
    val enabled: Boolean = true,
    val backgroundMonitoringEnabled: Boolean = true,
    val rearmDistanceMetres: Int = DEFAULT_REARM_DISTANCE_METRES,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lifecycleState: ChainageAlarmLifecycleState = if (enabled) {
        ChainageAlarmLifecycleState.ENABLED
    } else {
        ChainageAlarmLifecycleState.DISABLED
    },
    val snoozedUntilMs: Long = 0L,
    val dismissedAtMs: Long = 0L,
    val triggeredAtMs: Long = 0L,
    val lastTriggeredStageMetres: Int? = null,
    val lastValidChainageMetres: Long? = null,
    val lastAlertedMilestoneMetres: Long? = null,
    val nextMilestoneMetres: Long? = null,
    val targetReached: Boolean = false
) {
    val formattedTargetChainage: String
        get() = Chainage(targetChainageMetres.coerceAtLeast(0L)).format()

    val normalizedStagesDescending: List<Int>
        get() = stageDistancesMetres
            .map { it.coerceIn(0, 10_000) }
            .distinct()
            .sortedDescending()
            .ifEmpty { listOf(500, 0) }

    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean {
        return enabled &&
            lifecycleState == ChainageAlarmLifecycleState.SNOOZED &&
            snoozedUntilMs > nowMs
    }

    fun effectiveLifecycleState(nowMs: Long = System.currentTimeMillis()): ChainageAlarmLifecycleState {
        return when {
            lifecycleState == ChainageAlarmLifecycleState.DISMISSED -> ChainageAlarmLifecycleState.DISMISSED
            lifecycleState == ChainageAlarmLifecycleState.COMPLETED -> ChainageAlarmLifecycleState.COMPLETED
            !enabled || lifecycleState == ChainageAlarmLifecycleState.DISABLED -> ChainageAlarmLifecycleState.DISABLED
            lifecycleState == ChainageAlarmLifecycleState.SNOOZED && snoozedUntilMs > nowMs ->
                ChainageAlarmLifecycleState.SNOOZED
            lifecycleState == ChainageAlarmLifecycleState.SNOOZED ->
                ChainageAlarmLifecycleState.ENABLED
            else -> lifecycleState
        }
    }

    fun isEligibleForMonitoring(): Boolean {
        return enabled && !lifecycleState.isTerminalOrInactive
    }

    fun markDismissed(nowMs: Long = System.currentTimeMillis()): ChainageAlarmItem {
        return copy(
            enabled = false,
            lifecycleState = ChainageAlarmLifecycleState.DISMISSED,
            snoozedUntilMs = 0L,
            dismissedAtMs = nowMs
        )
    }

    fun markDisabled(): ChainageAlarmItem {
        return copy(
            enabled = false,
            lifecycleState = ChainageAlarmLifecycleState.DISABLED,
            snoozedUntilMs = 0L
        )
    }

    fun markSnoozed(untilMs: Long): ChainageAlarmItem {
        if (!enabled || lifecycleState.isTerminalOrInactive) return this
        return copy(
            enabled = true,
            lifecycleState = ChainageAlarmLifecycleState.SNOOZED,
            snoozedUntilMs = untilMs
        )
    }

    fun markTriggered(
        stageMetres: Int,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmItem {
        if (!enabled || lifecycleState.isTerminalOrInactive) return this
        if (isSnoozed(nowMs)) return this
        return copy(
            enabled = true,
            lifecycleState = ChainageAlarmLifecycleState.TRIGGERED,
            triggeredAtMs = nowMs,
            lastTriggeredStageMetres = stageMetres
        )
    }

    /**
     * Records progress for a distance-based milestone alert.
     * Intermediate milestones keep the alarm active in APPROACHING state so subsequent
     * road-chainage milestones continue firing. Only target arrival marks TRIGGERED/targetReached.
     */
    fun markMilestoneProgress(
        currentChainageMetres: Long,
        milestoneMetres: Long,
        nextMilestoneMetres: Long?,
        isArrival: Boolean,
        remainingStageMetres: Int,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmItem {
        if (!enabled || lifecycleState.isTerminalOrInactive) return this
        if (isSnoozed(nowMs)) return this
        return copy(
            enabled = true,
            lifecycleState = if (isArrival) {
                ChainageAlarmLifecycleState.TRIGGERED
            } else {
                ChainageAlarmLifecycleState.APPROACHING
            },
            triggeredAtMs = nowMs,
            lastTriggeredStageMetres = remainingStageMetres.coerceAtLeast(0),
            lastValidChainageMetres = currentChainageMetres,
            lastAlertedMilestoneMetres = milestoneMetres,
            nextMilestoneMetres = nextMilestoneMetres,
            targetReached = isArrival
        )
    }

    fun markCompleted(nowMs: Long = System.currentTimeMillis()): ChainageAlarmItem {
        return copy(
            enabled = false,
            lifecycleState = ChainageAlarmLifecycleState.COMPLETED,
            snoozedUntilMs = 0L,
            dismissedAtMs = nowMs,
            targetReached = true,
            nextMilestoneMetres = null
        )
    }

    fun markReactivated(): ChainageAlarmItem {
        return copy(
            enabled = true,
            lifecycleState = ChainageAlarmLifecycleState.ENABLED,
            snoozedUntilMs = 0L,
            dismissedAtMs = 0L,
            triggeredAtMs = 0L,
            lastTriggeredStageMetres = null,
            lastValidChainageMetres = null,
            lastAlertedMilestoneMetres = null,
            nextMilestoneMetres = null,
            targetReached = false
        )
    }

    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("label", label)
            put("targetChainageMetres", targetChainageMetres)
            put("sideFilter", sideFilter.storageKey)
            put("directionFilter", directionFilter.storageKey)
            put("stages", JSONArray(normalizedStagesDescending))
            put("enabled", enabled)
            put("backgroundMonitoringEnabled", backgroundMonitoringEnabled)
            put("rearmDistanceMetres", rearmDistanceMetres)
            put("createdAtMs", createdAtMs)
            put("lifecycleState", lifecycleState.storageKey)
            put("snoozedUntilMs", snoozedUntilMs)
            put("dismissedAtMs", dismissedAtMs)
            put("triggeredAtMs", triggeredAtMs)
            put("targetReached", targetReached)
            if (lastTriggeredStageMetres != null) {
                put("lastTriggeredStageMetres", lastTriggeredStageMetres)
            }
            if (lastValidChainageMetres != null) {
                put("lastValidChainageMetres", lastValidChainageMetres)
            }
            if (lastAlertedMilestoneMetres != null) {
                put("lastAlertedMilestoneMetres", lastAlertedMilestoneMetres)
            }
            if (nextMilestoneMetres != null) {
                put("nextMilestoneMetres", nextMilestoneMetres)
            }
        }
    }

    companion object {
        const val DEFAULT_REARM_DISTANCE_METRES = 250
        const val MAX_CHAINAGE_METRES = 100_000_000L
        val ANNOUNCEMENT_PRESET_DISTANCES_METRES = listOf(100, 250, 500, 1000, 2000)
        val PRESET_STAGE_DISTANCES_METRES = listOf(2000, 1000, 500, 250, 100, 0)

        fun formatStageLabel(distanceMetres: Int): String = when {
            distanceMetres <= 0 -> "Arrival"
            distanceMetres % 1000 == 0 -> "${distanceMetres / 1000} km"
            else -> "$distanceMetres m"
        }

        fun fromJson(obj: JSONObject?): ChainageAlarmItem? {
            if (obj == null) return null
            return try {
                val id = obj.optString("id", "").trim().ifBlank { UUID.randomUUID().toString() }
                val rawTarget = obj.opt("targetChainageMetres")
                val targetMetres = when (rawTarget) {
                    is Number -> rawTarget.toDouble().takeIf { it.isFinite() }?.toLong() ?: -1L
                    is String -> rawTarget.trim().toLongOrNull() ?: -1L
                    else -> obj.optLong("targetChainageMetres", -1L)
                }
                if (targetMetres < 0L || targetMetres > MAX_CHAINAGE_METRES) return null
                val stagesArray = obj.optJSONArray("stages")
                val parsedStages = mutableListOf<Int>()
                if (stagesArray != null) {
                    for (i in 0 until stagesArray.length()) {
                        val v = stagesArray.optInt(i, -1)
                        if (v in 0..10_000) parsedStages.add(v)
                    }
                }
                val enabledFlag = obj.optBoolean("enabled", true)
                val bgFlag = obj.optBoolean("backgroundMonitoringEnabled", true)
                val parsedState = ChainageAlarmLifecycleState.fromStorageKey(
                    raw = if (obj.has("lifecycleState")) obj.optString("lifecycleState", "") else null,
                    fallbackEnabled = enabledFlag
                )
                // Guarantee invariant: terminal/inactive states are never armed on cold load
                val normalizedEnabled = if (parsedState.isTerminalOrInactive) false else enabledFlag
                val normalizedLastStage = if (obj.has("lastTriggeredStageMetres") && !obj.isNull("lastTriggeredStageMetres")) {
                    obj.optInt("lastTriggeredStageMetres", -1).takeIf { it >= 0 }
                } else {
                    null
                }
                val lastValidCh = obj.optNullableLong("lastValidChainageMetres")
                val lastMilestone = obj.optNullableLong("lastAlertedMilestoneMetres")
                val nextMilestone = obj.optNullableLong("nextMilestoneMetres")
                ChainageAlarmItem(
                    id = id,
                    label = obj.optString("label", "").trim(),
                    targetChainageMetres = targetMetres,
                    sideFilter = ChainageAlarmSideFilter.fromStorageKey(obj.optString("sideFilter", "")),
                    directionFilter = ChainageAlarmDirectionFilter.fromStorageKey(obj.optString("directionFilter", "")),
                    stageDistancesMetres = parsedStages.ifEmpty { listOf(500, 0) },
                    enabled = normalizedEnabled,
                    backgroundMonitoringEnabled = bgFlag,
                    rearmDistanceMetres = obj.optInt("rearmDistanceMetres", DEFAULT_REARM_DISTANCE_METRES)
                        .coerceIn(50, 2000),
                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()).coerceAtLeast(0L),
                    lifecycleState = if (!normalizedEnabled && !parsedState.isTerminalOrInactive) {
                        ChainageAlarmLifecycleState.DISABLED
                    } else {
                        parsedState
                    },
                    snoozedUntilMs = obj.optLong("snoozedUntilMs", 0L).coerceAtLeast(0L),
                    dismissedAtMs = obj.optLong("dismissedAtMs", 0L).coerceAtLeast(0L),
                    triggeredAtMs = obj.optLong("triggeredAtMs", 0L).coerceAtLeast(0L),
                    lastTriggeredStageMetres = normalizedLastStage,
                    lastValidChainageMetres = lastValidCh,
                    lastAlertedMilestoneMetres = lastMilestone,
                    nextMilestoneMetres = nextMilestone,
                    targetReached = obj.optBoolean("targetReached", false)
                )
            } catch (_: Exception) {
                null
            }
        }

        private fun JSONObject.optNullableLong(key: String): Long? {
            if (!has(key) || isNull(key)) return null
            val raw = opt(key)
            val parsed = when (raw) {
                is Number -> raw.toDouble().takeIf { it.isFinite() }?.toLong()
                is String -> raw.trim().toLongOrNull()
                else -> null
            }
            return parsed?.takeIf { it >= 0L && it <= MAX_CHAINAGE_METRES }
        }
    }
}

data class ChainageAlarmSettings(
    val masterEnabled: Boolean = true,
    val backgroundMonitoringEnabled: Boolean = false,
    val alertMode: ChainageAlarmAlertMode = ChainageAlarmAlertMode.SOUND_AND_VOICE,
    val soundOption: KmAlertSoundOption = KmAlertSoundOption.DOUBLE_BEEP,
    val soundSource: ChainageAlarmSoundSource = ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM,
    val soundUri: String = "",
    val soundTitle: String = "",
    val defaultAnnouncementDistanceMetres: Int = DEFAULT_ALERT_INTERVAL_METRES,
    val alertIntervalMetres: Int = defaultAnnouncementDistanceMetres,
    val snoozeDurationMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    val volumePercent: Int = 90,
    val vibrateEnabled: Boolean = true,
    val vibrationPattern: KmVibrationPattern = KmVibrationPattern.DOUBLE_PULSE,
    val maxGpsAccuracyMetres: Float = 35f,
    val alarms: List<ChainageAlarmItem> = emptyList()
) {
    val effectiveAlertIntervalMetres: Int
        get() = alertIntervalMetres.coerceIn(MIN_ALERT_INTERVAL_METRES, MAX_ALERT_INTERVAL_METRES)

    val voiceEnabled: Boolean
        get() = alertMode.speaksVoice

    val hasActiveEnabledAlarms: Boolean
        get() = masterEnabled && alarms.any { it.isEligibleForMonitoring() }

    val hasAnyBackgroundEnabledAlarm: Boolean
        get() = masterEnabled && alarms.any { it.isEligibleForMonitoring() && it.backgroundMonitoringEnabled }

    val resolvedSoundDisplayName: String
        get() = when (soundSource) {
            ChainageAlarmSoundSource.SILENT -> "Silent"
            ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM -> soundTitle.ifBlank { "Default System Alarm" }
            else -> soundTitle.ifBlank { soundSource.label }
        }

    fun shouldRunBackgroundMonitoring(hasRoute: Boolean): Boolean {
        return hasActiveEnabledAlarms && backgroundMonitoringEnabled && hasAnyBackgroundEnabledAlarm && hasRoute
    }

    fun withAddedOrUpdatedAlarm(item: ChainageAlarmItem): ChainageAlarmSettings {
        val deduplicated = alarms.distinctBy { it.id }
        val index = deduplicated.indexOfFirst { it.id == item.id }
        val updatedList = if (index >= 0) {
            deduplicated.toMutableList().apply { set(index, item) }
        } else {
            listOf(item) + deduplicated
        }
        val anyBgEligible = masterEnabled && updatedList.any {
            it.isEligibleForMonitoring() && it.backgroundMonitoringEnabled
        }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = if (item.isEligibleForMonitoring() && item.backgroundMonitoringEnabled && masterEnabled) {
                true
            } else {
                backgroundMonitoringEnabled && anyBgEligible
            }
        )
    }

    fun withoutAlarm(alarmId: String): ChainageAlarmSettings {
        val updatedList = alarms.filterNot { it.id == alarmId }
        val anyBgEligible = masterEnabled && updatedList.any {
            it.isEligibleForMonitoring() && it.backgroundMonitoringEnabled
        }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = backgroundMonitoringEnabled && anyBgEligible
        )
    }

    fun withDismissedAlarm(
        alarmId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmSettings {
        var changed = false
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) {
                if ((item.lifecycleState == ChainageAlarmLifecycleState.DISMISSED ||
                        item.lifecycleState == ChainageAlarmLifecycleState.COMPLETED) && !item.enabled
                ) {
                    item
                } else {
                    changed = true
                    if (item.targetReached) item.markCompleted(nowMs) else item.markDismissed(nowMs)
                }
            } else {
                item
            }
        }
        if (!changed) return this
        val anyBgEligible = masterEnabled && updatedList.any {
            it.isEligibleForMonitoring() && it.backgroundMonitoringEnabled
        }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = backgroundMonitoringEnabled && anyBgEligible
        )
    }

    fun withDisabledAlarm(alarmId: String): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) item.markDisabled() else item
        }
        val anyBgEligible = masterEnabled && updatedList.any {
            it.isEligibleForMonitoring() && it.backgroundMonitoringEnabled
        }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = backgroundMonitoringEnabled && anyBgEligible
        )
    }

    fun withSnoozedAlarm(
        alarmId: String,
        nowMs: Long = System.currentTimeMillis(),
        snoozeMinutes: Int = snoozeDurationMinutes
    ): ChainageAlarmSettings {
        val safeMinutes = snoozeMinutes.coerceIn(1, 60)
        val untilMs = nowMs + safeMinutes * 60_000L
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) item.markSnoozed(untilMs) else item
        }
        return copy(alarms = updatedList)
    }

    fun withTriggeredAlarm(
        alarmId: String,
        stageMetres: Int,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) item.markTriggered(stageMetres, nowMs) else item
        }
        return copy(alarms = updatedList)
    }

    fun withAlarmMilestoneProgress(
        alarmId: String,
        currentChainageMetres: Long,
        milestoneMetres: Long,
        nextMilestoneMetres: Long?,
        isArrival: Boolean,
        remainingStageMetres: Int,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) {
                item.markMilestoneProgress(
                    currentChainageMetres = currentChainageMetres,
                    milestoneMetres = milestoneMetres,
                    nextMilestoneMetres = nextMilestoneMetres,
                    isArrival = isArrival,
                    remainingStageMetres = remainingStageMetres,
                    nowMs = nowMs
                )
            } else {
                item
            }
        }
        return copy(alarms = updatedList)
    }

    fun withGlobalSettings(
        alertIntervalMetres: Int,
        voiceEnabled: Boolean,
        soundSource: ChainageAlarmSoundSource,
        soundUri: String,
        soundTitle: String,
        volumePercent: Int,
        vibrateEnabled: Boolean
    ): ChainageAlarmSettings {
        val safeInterval = alertIntervalMetres.coerceIn(MIN_ALERT_INTERVAL_METRES, MAX_ALERT_INTERVAL_METRES)
        val hasSound = soundSource != ChainageAlarmSoundSource.SILENT
        val resolvedMode = when {
            hasSound && voiceEnabled -> ChainageAlarmAlertMode.SOUND_AND_VOICE
            voiceEnabled -> ChainageAlarmAlertMode.VOICE_ONLY
            else -> ChainageAlarmAlertMode.SOUND_ONLY
        }
        // Intentionally preserve existing alarm items & their independent milestone progress.
        return copy(
            alertIntervalMetres = safeInterval,
            defaultAnnouncementDistanceMetres = safeInterval,
            alertMode = resolvedMode,
            soundSource = soundSource,
            soundUri = soundUri,
            soundTitle = soundTitle,
            volumePercent = volumePercent.coerceIn(0, 100),
            vibrateEnabled = vibrateEnabled
        )
    }

    fun withReactivatedAlarm(alarmId: String): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) item.markReactivated() else item
        }
        val targetRequestsBg = updatedList.any {
            it.id == alarmId && it.isEligibleForMonitoring() && it.backgroundMonitoringEnabled
        }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = if (targetRequestsBg && masterEnabled) true else backgroundMonitoringEnabled
        )
    }

    fun withRearmedActiveAlarms(alarmId: String? = null): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            when {
                alarmId != null && item.id == alarmId -> item.markReactivated()
                alarmId == null && item.isEligibleForMonitoring() -> item.markReactivated()
                else -> item
            }
        }
        return copy(alarms = updatedList)
    }

    fun withDefaultAnnouncementDistance(distanceMetres: Int): ChainageAlarmSettings {
        val safe = distanceMetres.coerceIn(MIN_ALERT_INTERVAL_METRES, MAX_ALERT_INTERVAL_METRES)
        return copy(
            defaultAnnouncementDistanceMetres = safe,
            alertIntervalMetres = safe
        )
    }

    fun toJsonString(): String {
        val safeAccuracy = if (maxGpsAccuracyMetres.isFinite()) {
            maxGpsAccuracyMetres.coerceIn(5f, 100f)
        } else {
            35f
        }
        val safeInterval = effectiveAlertIntervalMetres
        val root = JSONObject().apply {
            put("masterEnabled", masterEnabled)
            put("backgroundMonitoringEnabled", backgroundMonitoringEnabled)
            put("alertMode", alertMode.storageKey)
            put("soundOption", soundOption.name)
            put("soundSource", soundSource.storageKey)
            put("soundUri", soundUri)
            put("soundTitle", soundTitle)
            put("alertIntervalMetres", safeInterval)
            put("defaultAnnouncementDistanceMetres", safeInterval)
            put("snoozeDurationMinutes", snoozeDurationMinutes.coerceIn(1, 60))
            put("volumePercent", volumePercent.coerceIn(0, 100))
            put("vibrateEnabled", vibrateEnabled)
            put("vibrationPattern", vibrationPattern.name)
            put("maxGpsAccuracyMetres", safeAccuracy.toDouble())
            put("alarms", JSONArray().apply {
                alarms.distinctBy { it.id }.forEach { put(it.toJson()) }
            })
        }
        return root.toString()
    }

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 5
        const val DEFAULT_ALERT_INTERVAL_METRES = 500
        const val MIN_ALERT_INTERVAL_METRES = 50
        const val MAX_ALERT_INTERVAL_METRES = 10_000
        val ALERT_INTERVAL_PRESETS_METRES = listOf(100, 250, 500, 1000, 2000)

        fun formatIntervalLabel(intervalMetres: Int): String = when {
            intervalMetres >= 1000 && intervalMetres % 1000 == 0 -> "${intervalMetres / 1000} km"
            else -> "$intervalMetres m"
        }

        fun defaultSettings(): ChainageAlarmSettings = ChainageAlarmSettings()

        fun fromJsonString(raw: String?): ChainageAlarmSettings {
            if (raw.isNullOrBlank()) return defaultSettings()
            return try {
                val obj = JSONObject(raw)
                val alarmsArray = obj.optJSONArray("alarms")
                val parsedAlarms = mutableListOf<ChainageAlarmItem>()
                val seenIds = mutableSetOf<String>()
                if (alarmsArray != null) {
                    for (i in 0 until alarmsArray.length()) {
                        val item = runCatching {
                            ChainageAlarmItem.fromJson(alarmsArray.optJSONObject(i))
                        }.getOrNull() ?: continue
                        // Never allow duplicate alarm IDs into Compose LazyColumn or state maps
                        val uniqueItem = if (seenIds.add(item.id)) {
                            item
                        } else {
                            val freshId = UUID.randomUUID().toString()
                            seenIds.add(freshId)
                            item.copy(id = freshId)
                        }
                        parsedAlarms.add(uniqueItem)
                    }
                }
                val defaults = defaultSettings()
                val rawAccuracy = obj.optDouble(
                    "maxGpsAccuracyMetres",
                    defaults.maxGpsAccuracyMetres.toDouble()
                )
                val safeAccuracy = if (rawAccuracy.isFinite()) {
                    rawAccuracy.toFloat().coerceIn(5f, 100f)
                } else {
                    defaults.maxGpsAccuracyMetres
                }
                // Safe migration: ignore any legacy time-based repeat interval keys
                // (repeatIntervalSeconds, repeatIntervalMinutes, intervalSeconds, intervalMinutes, etc.)
                // and NEVER interpret seconds/minutes as metres.
                val migratedIntervalMetres = when {
                    obj.has("alertIntervalMetres") && !obj.isNull("alertIntervalMetres") ->
                        obj.optInt("alertIntervalMetres", -1)
                            .takeIf { it in MIN_ALERT_INTERVAL_METRES..MAX_ALERT_INTERVAL_METRES }
                            ?: DEFAULT_ALERT_INTERVAL_METRES
                    obj.has("defaultAnnouncementDistanceMetres") && !obj.isNull("defaultAnnouncementDistanceMetres") ->
                        obj.optInt("defaultAnnouncementDistanceMetres", -1)
                            .takeIf { it in MIN_ALERT_INTERVAL_METRES..MAX_ALERT_INTERVAL_METRES }
                            ?: DEFAULT_ALERT_INTERVAL_METRES
                    else -> DEFAULT_ALERT_INTERVAL_METRES
                }
                ChainageAlarmSettings(
                    masterEnabled = obj.optBoolean("masterEnabled", defaults.masterEnabled),
                    backgroundMonitoringEnabled = obj.optBoolean(
                        "backgroundMonitoringEnabled",
                        defaults.backgroundMonitoringEnabled
                    ),
                    alertMode = ChainageAlarmAlertMode.fromStorageKey(obj.optString("alertMode", "")),
                    soundOption = KmAlertSoundOption.fromString(obj.optString("soundOption", "")),
                    soundSource = ChainageAlarmSoundSource.fromStorageKey(
                        obj.optString("soundSource", "")
                    ),
                    soundUri = obj.optString("soundUri", ""),
                    soundTitle = obj.optString("soundTitle", ""),
                    defaultAnnouncementDistanceMetres = migratedIntervalMetres,
                    alertIntervalMetres = migratedIntervalMetres,
                    snoozeDurationMinutes = obj.optInt(
                        "snoozeDurationMinutes",
                        defaults.snoozeDurationMinutes
                    ).coerceIn(1, 60),
                    volumePercent = obj.optInt("volumePercent", defaults.volumePercent).coerceIn(0, 100),
                    vibrateEnabled = obj.optBoolean("vibrateEnabled", defaults.vibrateEnabled),
                    vibrationPattern = KmVibrationPattern.fromString(obj.optString("vibrationPattern", "")),
                    maxGpsAccuracyMetres = safeAccuracy,
                    alarms = parsedAlarms
                )
            } catch (_: Exception) {
                defaultSettings()
            }
        }
    }
}
