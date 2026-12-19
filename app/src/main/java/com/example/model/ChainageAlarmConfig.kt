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

data class ChainageAlarmItem(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val targetChainageMetres: Long = 145_000L,
    val sideFilter: ChainageAlarmSideFilter = ChainageAlarmSideFilter.ANY,
    val directionFilter: ChainageAlarmDirectionFilter = ChainageAlarmDirectionFilter.ANY,
    val stageDistancesMetres: List<Int> = listOf(500, 100, 0),
    val enabled: Boolean = true,
    val rearmDistanceMetres: Int = DEFAULT_REARM_DISTANCE_METRES,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val formattedTargetChainage: String
        get() = Chainage(targetChainageMetres.coerceAtLeast(0L)).format()

    val normalizedStagesDescending: List<Int>
        get() = stageDistancesMetres
            .map { it.coerceIn(0, 10_000) }
            .distinct()
            .sortedDescending()
            .ifEmpty { listOf(500, 0) }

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
        }
    }

    companion object {
        const val DEFAULT_REARM_DISTANCE_METRES = 250
        val ANNOUNCEMENT_PRESET_DISTANCES_METRES = listOf(100, 250, 500, 1000, 2000)
        val PRESET_STAGE_DISTANCES_METRES = listOf(2000, 1000, 500, 250, 100, 0)

        fun formatStageLabel(distanceMetres: Int): String = when {
            distanceMetres <= 0 -> "Arrival"
            distanceMetres % 1000 == 0 -> "${distanceMetres / 1000} km"
            else -> "$distanceMetres m"
        }

        fun fromJson(obj: JSONObject?): ChainageAlarmItem? {
            if (obj == null) return null
            val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
            val targetMetres = obj.optLong("targetChainageMetres", -1L)
            if (targetMetres < 0L) return null
            val stagesArray = obj.optJSONArray("stages")
            val parsedStages = mutableListOf<Int>()
            if (stagesArray != null) {
                for (i in 0 until stagesArray.length()) {
                    val v = stagesArray.optInt(i, -1)
                    if (v >= 0) parsedStages.add(v)
                }
            }
            return ChainageAlarmItem(
                id = id,
                label = obj.optString("label", ""),
                targetChainageMetres = targetMetres,
                sideFilter = ChainageAlarmSideFilter.fromStorageKey(obj.optString("sideFilter", null)),
                directionFilter = ChainageAlarmDirectionFilter.fromStorageKey(obj.optString("directionFilter", null)),
                stageDistancesMetres = parsedStages.ifEmpty { listOf(500, 0) },
                enabled = obj.optBoolean("enabled", true),
                rearmDistanceMetres = obj.optInt("rearmDistanceMetres", DEFAULT_REARM_DISTANCE_METRES)
                    .coerceIn(50, 2000),
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
            )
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
    val volumePercent: Int = 90,
    val vibrateEnabled: Boolean = true,
    val vibrationPattern: KmVibrationPattern = KmVibrationPattern.DOUBLE_PULSE,
    val maxGpsAccuracyMetres: Float = 35f,
    val alarms: List<ChainageAlarmItem> = emptyList()
) {
    val hasActiveEnabledAlarms: Boolean
        get() = masterEnabled && alarms.any { it.enabled }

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
        val index = alarms.indexOfFirst { it.id == item.id }
        val updatedList = if (index >= 0) {
            alarms.toMutableList().apply { set(index, item) }
        } else {
            listOf(item) + alarms
        }
        return copy(alarms = updatedList)
    }

    fun withoutAlarm(alarmId: String): ChainageAlarmSettings {
        return copy(alarms = alarms.filterNot { it.id == alarmId })
    }

    fun withDefaultAnnouncementDistance(distanceMetres: Int): ChainageAlarmSettings {
        val safe = distanceMetres.coerceIn(50, 10_000)
        return copy(defaultAnnouncementDistanceMetres = safe)
    }

    fun toJsonString(): String {
        val root = JSONObject().apply {
            put("masterEnabled", masterEnabled)
            put("backgroundMonitoringEnabled", backgroundMonitoringEnabled)
            put("alertMode", alertMode.storageKey)
            put("soundOption", soundOption.name)
            put("soundSource", soundSource.storageKey)
            put("soundUri", soundUri)
            put("soundTitle", soundTitle)
            put("defaultAnnouncementDistanceMetres", defaultAnnouncementDistanceMetres.coerceIn(50, 10_000))
            put("volumePercent", volumePercent.coerceIn(0, 100))
            put("vibrateEnabled", vibrateEnabled)
            put("vibrationPattern", vibrationPattern.name)
            put("maxGpsAccuracyMetres", maxGpsAccuracyMetres.toDouble())
            put("alarms", JSONArray().apply {
                alarms.forEach { put(it.toJson()) }
            })
        }
        return root.toString()
    }

    companion object {
        fun defaultSettings(): ChainageAlarmSettings = ChainageAlarmSettings()

        fun fromJsonString(raw: String?): ChainageAlarmSettings {
            if (raw.isNullOrBlank()) return defaultSettings()
            return try {
                val obj = JSONObject(raw)
                val alarmsArray = obj.optJSONArray("alarms")
                val parsedAlarms = mutableListOf<ChainageAlarmItem>()
                if (alarmsArray != null) {
                    for (i in 0 until alarmsArray.length()) {
                        ChainageAlarmItem.fromJson(alarmsArray.optJSONObject(i))?.let {
                            parsedAlarms.add(it)
                        }
                    }
                }
                val defaults = defaultSettings()
                ChainageAlarmSettings(
                    masterEnabled = obj.optBoolean("masterEnabled", defaults.masterEnabled),
                    backgroundMonitoringEnabled = obj.optBoolean(
                        "backgroundMonitoringEnabled",
                        defaults.backgroundMonitoringEnabled
                    ),
                    alertMode = ChainageAlarmAlertMode.fromStorageKey(obj.optString("alertMode", null)),
                    soundOption = KmAlertSoundOption.fromString(obj.optString("soundOption", null)),
                    soundSource = ChainageAlarmSoundSource.fromStorageKey(
                        obj.optString("soundSource", null)
                    ),
                    soundUri = obj.optString("soundUri", ""),
                    soundTitle = obj.optString("soundTitle", ""),
                    defaultAnnouncementDistanceMetres = obj.optInt(
                        "defaultAnnouncementDistanceMetres",
                        defaults.defaultAnnouncementDistanceMetres
                    ).coerceIn(50, 10_000),
                    volumePercent = obj.optInt("volumePercent", defaults.volumePercent).coerceIn(0, 100),
                    vibrateEnabled = obj.optBoolean("vibrateEnabled", defaults.vibrateEnabled),
                    vibrationPattern = KmVibrationPattern.fromString(obj.optString("vibrationPattern", null)),
                    maxGpsAccuracyMetres = obj.optDouble(
                        "maxGpsAccuracyMetres",
                        defaults.maxGpsAccuracyMetres.toDouble()
                    ).toFloat().coerceIn(5f, 100f),
                    alarms = parsedAlarms
                )
            } catch (_: Exception) {
                defaultSettings()
            }
        }
    }
}
