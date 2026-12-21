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
    val lastTriggeredStageMetres: Int? = null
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

    fun markCompleted(nowMs: Long = System.currentTimeMillis()): ChainageAlarmItem {
        return copy(
            enabled = false,
            lifecycleState = ChainageAlarmLifecycleState.COMPLETED,
            snoozedUntilMs = 0L,
            dismissedAtMs = nowMs
        )
    }

    fun markReactivated(): ChainageAlarmItem {
        return copy(
            enabled = true,
            lifecycleState = ChainageAlarmLifecycleState.ENABLED,
            snoozedUntilMs = 0L,
            dismissedAtMs = 0L,
            triggeredAtMs = 0L,
            lastTriggeredStageMetres = null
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
            put("rearmDistanceMetres", rearmDistanceMetres)
            put("createdAtMs", createdAtMs)
            put("lifecycleState", lifecycleState.storageKey)
            put("snoozedUntilMs", snoozedUntilMs)
            put("dismissedAtMs", dismissedAtMs)
            put("triggeredAtMs", triggeredAtMs)
            if (lastTriggeredStageMetres != null) {
                put("lastTriggeredStageMetres", lastTriggeredStageMetres)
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
                ChainageAlarmItem(
                    id = id,
                    label = obj.optString("label", "").trim(),
                    targetChainageMetres = targetMetres,
                    sideFilter = ChainageAlarmSideFilter.fromStorageKey(obj.optString("sideFilter", "")),
                    directionFilter = ChainageAlarmDirectionFilter.fromStorageKey(obj.optString("directionFilter", "")),
                    stageDistancesMetres = parsedStages.ifEmpty { listOf(500, 0) },
                    enabled = normalizedEnabled,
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
                    lastTriggeredStageMetres = normalizedLastStage
                )
            } catch (_: Exception) {
                null
            }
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
    val defaultAnnouncementDistanceMetres: Int = 500,
    val snoozeDurationMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    val volumePercent: Int = 90,
    val vibrateEnabled: Boolean = true,
    val vibrationPattern: KmVibrationPattern = KmVibrationPattern.DOUBLE_PULSE,
    val maxGpsAccuracyMetres: Float = 35f,
    val alarms: List<ChainageAlarmItem> = emptyList()
) {
    val hasActiveEnabledAlarms: Boolean
        get() = masterEnabled && alarms.any { it.isEligibleForMonitoring() }

    val resolvedSoundDisplayName: String
        get() = when (soundSource) {
            ChainageAlarmSoundSource.SILENT -> "Silent"
            ChainageAlarmSoundSource.DEFAULT_SYSTEM_ALARM -> soundTitle.ifBlank { "Default System Alarm" }
            else -> soundTitle.ifBlank { soundSource.label }
        }

    fun shouldRunBackgroundMonitoring(hasRoute: Boolean): Boolean {
        return hasActiveEnabledAlarms && backgroundMonitoringEnabled && hasRoute
    }

    fun withAddedOrUpdatedAlarm(item: ChainageAlarmItem): ChainageAlarmSettings {
        val deduplicated = alarms.distinctBy { it.id }
        val index = deduplicated.indexOfFirst { it.id == item.id }
        val updatedList = if (index >= 0) {
            deduplicated.toMutableList().apply { set(index, item) }
        } else {
            listOf(item) + deduplicated
        }
        val anyEligible = masterEnabled && updatedList.any { it.isEligibleForMonitoring() }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = if (item.isEligibleForMonitoring() && masterEnabled) {
                true
            } else {
                backgroundMonitoringEnabled && anyEligible
            }
        )
    }

    fun withoutAlarm(alarmId: String): ChainageAlarmSettings {
        val updatedList = alarms.filterNot { it.id == alarmId }
        val anyEligible = masterEnabled && updatedList.any { it.isEligibleForMonitoring() }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = backgroundMonitoringEnabled && anyEligible
        )
    }

    fun withDismissedAlarm(
        alarmId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageAlarmSettings {
        var changed = false
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) {
                if (item.lifecycleState == ChainageAlarmLifecycleState.DISMISSED && !item.enabled) {
                    item
                } else {
                    changed = true
                    item.markDismissed(nowMs)
                }
            } else {
                item
            }
        }
        if (!changed) return this
        val anyEligible = masterEnabled && updatedList.any { it.isEligibleForMonitoring() }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = backgroundMonitoringEnabled && anyEligible
        )
    }

    fun withDisabledAlarm(alarmId: String): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) item.markDisabled() else item
        }
        val anyEligible = masterEnabled && updatedList.any { it.isEligibleForMonitoring() }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = backgroundMonitoringEnabled && anyEligible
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

    fun withReactivatedAlarm(alarmId: String): ChainageAlarmSettings {
        val updatedList = alarms.map { item ->
            if (item.id == alarmId) item.markReactivated() else item
        }
        val targetNowEligible = updatedList.any { it.id == alarmId && it.isEligibleForMonitoring() }
        return copy(
            alarms = updatedList,
            backgroundMonitoringEnabled = if (targetNowEligible && masterEnabled) true else backgroundMonitoringEnabled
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
        val safe = distanceMetres.coerceIn(50, 10_000)
        return copy(defaultAnnouncementDistanceMetres = safe)
    }

    fun toJsonString(): String {
        val safeAccuracy = if (maxGpsAccuracyMetres.isFinite()) {
            maxGpsAccuracyMetres.coerceIn(5f, 100f)
        } else {
            35f
        }
        val root = JSONObject().apply {
            put("masterEnabled", masterEnabled)
            put("backgroundMonitoringEnabled", backgroundMonitoringEnabled)
            put("alertMode", alertMode.storageKey)
            put("soundOption", soundOption.name)
            put("soundSource", soundSource.storageKey)
            put("soundUri", soundUri)
            put("soundTitle", soundTitle)
            put("defaultAnnouncementDistanceMetres", defaultAnnouncementDistanceMetres.coerceIn(50, 10_000))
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
                    defaultAnnouncementDistanceMetres = obj.optInt(
                        "defaultAnnouncementDistanceMetres",
                        defaults.defaultAnnouncementDistanceMetres
                    ).coerceIn(50, 10_000),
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
