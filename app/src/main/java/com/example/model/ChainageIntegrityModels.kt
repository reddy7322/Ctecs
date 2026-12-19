package com.example.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Lightweight diagnostic severity level for the Smart Chainage Integrity Monitor.
 * Strictly read-only — never modifies chainage, GPS, direction, or calibration calculations.
 */
enum class IntegrityStatus(val label: String) {
    NORMAL("Normal"),
    WARNING("Warning"),
    CRITICAL("Critical"),
    UNAVAILABLE("Unavailable");

    companion object {
        fun fromName(raw: String?): IntegrityStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNAVAILABLE
    }
}

/**
 * Classification of integrity observations emitted by the Smart Chainage Integrity Monitor.
 */
enum class IntegrityEventCategory(val label: String) {
    GPS_ACCURACY("GPS Accuracy"),
    CHAINAGE_JUMP("Chainage Jump"),
    GPS_CHAINAGE_MISMATCH("GPS / Chainage Mismatch"),
    CALIBRATION_RANGE_VIOLATION("Calibration Range Violation"),
    DIRECTION_MISMATCH("Direction Mismatch"),
    ALIGNMENT_MATCH("Alignment Match"),
    MANUAL_OVERRIDE("Manual Override"),
    INSUFFICIENT_DATA("Insufficient Data");

    companion object {
        fun fromName(raw: String?): IntegrityEventCategory =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: INSUFFICIENT_DATA
    }
}

/**
 * GPS accuracy assessment derived from existing application accuracy thresholds.
 */
enum class GpsAccuracyLevel(val label: String) {
    GOOD("Good"),
    DEGRADED("Degraded"),
    POOR("Poor"),
    UNAVAILABLE("Unavailable")
}

/**
 * Snapshot of the latest read-only chainage integrity evaluation.
 */
data class ChainageIntegrityResult(
    val status: IntegrityStatus,
    val issue: String?,
    val originalChainage: Long?,
    val displayedChainage: Long?,
    val gpsAccuracy: Float?,
    val calibrationId: String?,
    val timestamp: Long,
    val category: IntegrityEventCategory? = null,
    val gpsAccuracyLevel: GpsAccuracyLevel = GpsAccuracyLevel.UNAVAILABLE,
    val travelDirection: String = TravelChainageDirection.UNKNOWN.label,
    val selectedRange: String? = null,
    val isManualModeActive: Boolean = false
) {
    companion object {
        fun initial(timestamp: Long = System.currentTimeMillis()): ChainageIntegrityResult =
            ChainageIntegrityResult(
                status = IntegrityStatus.UNAVAILABLE,
                issue = "Chainage integrity unavailable – GPS signal insufficient",
                originalChainage = null,
                displayedChainage = null,
                gpsAccuracy = null,
                calibrationId = null,
                timestamp = timestamp,
                category = IntegrityEventCategory.INSUFFICIENT_DATA,
                gpsAccuracyLevel = GpsAccuracyLevel.UNAVAILABLE,
                travelDirection = TravelChainageDirection.UNKNOWN.label,
                selectedRange = null,
                isManualModeActive = false
            )
    }
}

/**
 * Lightweight persisted diagnostic history record for meaningful WARNING and CRITICAL events.
 * Strictly local — never transmitted externally and bounded in storage size.
 */
data class ChainageIntegrityDiagnosticEvent(
    val eventId: String = UUID.randomUUID().toString(),
    val timestamp: Long,
    val severity: IntegrityStatus,
    val category: IntegrityEventCategory,
    val originalChainageMetres: Long?,
    val correctedChainageMetres: Long?,
    val gpsAccuracyMetres: Float?,
    val direction: String,
    val calibrationId: String?,
    val selectedRange: String?,
    val explanation: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("eventId", eventId)
        put("timestamp", timestamp)
        put("severity", severity.name)
        put("category", category.name)
        if (originalChainageMetres != null) put("originalChainageMetres", originalChainageMetres)
        if (correctedChainageMetres != null) put("correctedChainageMetres", correctedChainageMetres)
        if (gpsAccuracyMetres != null && gpsAccuracyMetres.isFinite()) {
            put("gpsAccuracyMetres", gpsAccuracyMetres.toDouble())
        }
        put("direction", direction)
        if (!calibrationId.isNullOrBlank()) put("calibrationId", calibrationId)
        if (!selectedRange.isNullOrBlank()) put("selectedRange", selectedRange)
        put("explanation", explanation)
    }

    companion object {
        const val MAX_HISTORY_ENTRIES = 50

        fun fromJson(obj: JSONObject): ChainageIntegrityDiagnosticEvent? {
            return try {
                val explanation = obj.optString("explanation", "").trim()
                if (explanation.isEmpty()) return null
                ChainageIntegrityDiagnosticEvent(
                    eventId = obj.optString("eventId", "").ifBlank { UUID.randomUUID().toString() },
                    timestamp = obj.optLong("timestamp", 0L),
                    severity = IntegrityStatus.fromName(obj.optString("severity", "")),
                    category = IntegrityEventCategory.fromName(obj.optString("category", "")),
                    originalChainageMetres = if (obj.has("originalChainageMetres") && !obj.isNull("originalChainageMetres")) {
                        obj.optLong("originalChainageMetres")
                    } else null,
                    correctedChainageMetres = if (obj.has("correctedChainageMetres") && !obj.isNull("correctedChainageMetres")) {
                        obj.optLong("correctedChainageMetres")
                    } else null,
                    gpsAccuracyMetres = if (obj.has("gpsAccuracyMetres") && !obj.isNull("gpsAccuracyMetres")) {
                        obj.optDouble("gpsAccuracyMetres").toFloat().takeIf { it.isFinite() }
                    } else null,
                    direction = obj.optString("direction", TravelChainageDirection.UNKNOWN.label),
                    calibrationId = obj.optString("calibrationId", "").takeIf { it.isNotBlank() },
                    selectedRange = obj.optString("selectedRange", "").takeIf { it.isNotBlank() },
                    explanation = explanation
                )
            } catch (_: Exception) {
                null
            }
        }

        fun serializeList(events: List<ChainageIntegrityDiagnosticEvent>): String {
            val arr = JSONArray()
            events.take(MAX_HISTORY_ENTRIES).forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun parseList(rawJson: String?): List<ChainageIntegrityDiagnosticEvent> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(rawJson)
                buildList {
                    for (i in 0 until minOf(arr.length(), MAX_HISTORY_ENTRIES)) {
                        val obj = arr.optJSONObject(i) ?: continue
                        fromJson(obj)?.let { add(it) }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
