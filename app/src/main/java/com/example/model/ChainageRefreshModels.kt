package com.example.model

import org.json.JSONObject

enum class ChainageCardRefreshState {
    IDLE,
    REFRESHING,
    SUCCESS,
    WARNING
}

enum class SmartRefreshStage(val label: String) {
    IDLE(""),
    REFRESHING("Refreshing..."),
    MATCHING_GPS("Matching GPS..."),
    LOADING_SAVED_CALIBRATION("Loading Saved Calibration..."),
    APPLYING_CORRECTION("Applying Correction..."),
    SYNCHRONISING("Synchronising..."),
    COMPLETED("Refresh Completed."),
    FAILED_RETAINED("Refresh Failed – Previous Valid State Retained.")
}

data class SmartRefreshStatus(
    val stage: SmartRefreshStage = SmartRefreshStage.IDLE,
    val detail: String = "",
    val generationId: Long = 0L,
    val updatedAtMs: Long = 0L,
    val isInProgress: Boolean = false
) {
    val displayLabel: String
        get() = stage.label
}

enum class HomeGlobalRefreshPhase {
    IDLE,
    REFRESHING,
    COMPLETED,
    PARTIAL_FAILURE,
    FAILED
}

data class HomeGlobalRefreshState(
    val phase: HomeGlobalRefreshPhase = HomeGlobalRefreshPhase.IDLE,
    val statusLabel: String = "",
    val detailLabel: String = "",
    val generationId: Long = 0L,
    val gpsRefreshed: Boolean = false,
    val locationNameRefreshed: Boolean = false,
    val chainageRefreshed: Boolean = false,
    val weatherRefreshed: Boolean = false,
    val isWeatherStaleOrFailed: Boolean = false,
    val isInProgress: Boolean = false,
    val completedAtMs: Long = 0L
)

/**
 * Lightweight persisted snapshot of the last validated reliable chainage for cold-start
 * and background/foreground restoration. Intentionally omits raw GPS coordinates.
 */
data class LastReliableChainageSnapshot(
    val routeId: String,
    val chainageMetres: Long,
    val rawChainageMetres: Long? = null,
    val alignmentName: String = "",
    val distanceAlongMetres: Double = 0.0,
    val detectedSide: String = "RHS",
    val sourceName: String = ChainageSource.KMZ.name,
    val timestampMs: Long = System.currentTimeMillis(),
    val preciseChainageMillimetres: Long = chainageMetres * Chainage.MILLIMETRES_PER_METRE,
    val rawPreciseChainageMillimetres: Long? = rawChainageMetres?.let { it * Chainage.MILLIMETRES_PER_METRE }
) {
    fun toJsonString(): String {
        return JSONObject().apply {
            put("routeId", routeId)
            put("chainageMetres", chainageMetres)
            put("preciseChainageMillimetres", preciseChainageMillimetres)
            if (rawChainageMetres != null) put("rawChainageMetres", rawChainageMetres)
            if (rawPreciseChainageMillimetres != null) put("rawPreciseChainageMillimetres", rawPreciseChainageMillimetres)
            put("alignmentName", alignmentName)
            put("distanceAlongMetres", distanceAlongMetres)
            put("detectedSide", detectedSide)
            put("sourceName", sourceName)
            put("timestampMs", timestampMs)
        }.toString()
    }

    companion object {
        fun fromJsonString(json: String?): LastReliableChainageSnapshot? {
            if (json.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(json)
                val routeId = obj.optString("routeId", "").trim()
                if (routeId.isEmpty() || !obj.has("chainageMetres")) return null
                val chMetres = obj.getLong("chainageMetres").coerceAtLeast(0L)
                val rawChMetres = if (obj.has("rawChainageMetres") && !obj.isNull("rawChainageMetres")) {
                    obj.getLong("rawChainageMetres").coerceAtLeast(0L)
                } else null
                val preciseMm = if (obj.has("preciseChainageMillimetres") && !obj.isNull("preciseChainageMillimetres")) {
                    obj.getLong("preciseChainageMillimetres").coerceAtLeast(0L)
                } else {
                    chMetres * Chainage.MILLIMETRES_PER_METRE
                }
                val rawPreciseMm = if (obj.has("rawPreciseChainageMillimetres") && !obj.isNull("rawPreciseChainageMillimetres")) {
                    obj.getLong("rawPreciseChainageMillimetres").coerceAtLeast(0L)
                } else {
                    rawChMetres?.let { it * Chainage.MILLIMETRES_PER_METRE }
                }
                LastReliableChainageSnapshot(
                    routeId = routeId,
                    chainageMetres = chMetres,
                    rawChainageMetres = rawChMetres,
                    alignmentName = obj.optString("alignmentName", ""),
                    distanceAlongMetres = obj.optDouble("distanceAlongMetres", 0.0).takeIf { it.isFinite() } ?: 0.0,
                    detectedSide = obj.optString("detectedSide", "RHS").ifBlank { "RHS" },
                    sourceName = obj.optString("sourceName", ChainageSource.KMZ.name),
                    timestampMs = obj.optLong("timestampMs", 0L),
                    preciseChainageMillimetres = preciseMm,
                    rawPreciseChainageMillimetres = rawPreciseMm
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

