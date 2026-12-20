package com.example.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Consolidated status of project-wide chainage calibration across all attached KMZ/KML files.
 */
enum class ProjectCalibrationStatus(val label: String) {
    ACTIVE("Active"),
    UPDATING("Updating"),
    CONFLICT("Conflict")
}

/**
 * Preserved source record participating in a project-wide calibration conflict.
 */
data class ProjectCalibrationConflictEntry(
    val calibrationId: String,
    val sourceRouteId: String,
    val sourceFileName: String,
    val alignmentId: String = "",
    val alignmentName: String = "",
    val originalKmzMetres: Long,
    val manualReferenceMetres: Long,
    val offsetMetres: Long,
    val sourceOrigin: CalibrationSourceOrigin = CalibrationSourceOrigin.LOCAL,
    val isPrimarySource: Boolean = false,
    val updatedAtMs: Long = 0L,
    val validationNote: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("calibrationId", calibrationId)
        put("sourceRouteId", sourceRouteId)
        put("sourceFileName", sourceFileName)
        put("alignmentId", alignmentId)
        put("alignmentName", alignmentName)
        put("originalKmzMetres", originalKmzMetres)
        put("manualReferenceMetres", manualReferenceMetres)
        put("offsetMetres", offsetMetres)
        put("sourceOrigin", sourceOrigin.name)
        put("isPrimarySource", isPrimarySource)
        put("updatedAtMs", updatedAtMs)
        put("validationNote", validationNote)
    }

    companion object {
        fun fromJson(obj: JSONObject): ProjectCalibrationConflictEntry? {
            val calId = obj.optString("calibrationId", "").trim()
            val routeId = obj.optString("sourceRouteId", "").trim()
            if (calId.isEmpty() || routeId.isEmpty()) return null
            val origin = runCatching {
                CalibrationSourceOrigin.valueOf(obj.optString("sourceOrigin", CalibrationSourceOrigin.LOCAL.name))
            }.getOrDefault(CalibrationSourceOrigin.LOCAL)
            return ProjectCalibrationConflictEntry(
                calibrationId = calId,
                sourceRouteId = routeId,
                sourceFileName = obj.optString("sourceFileName", ""),
                alignmentId = obj.optString("alignmentId", ""),
                alignmentName = obj.optString("alignmentName", ""),
                originalKmzMetres = obj.optLong("originalKmzMetres", 0L),
                manualReferenceMetres = obj.optLong("manualReferenceMetres", 0L),
                offsetMetres = obj.optLong("offsetMetres", 0L),
                sourceOrigin = origin,
                isPrimarySource = obj.optBoolean("isPrimarySource", false),
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                validationNote = obj.optString("validationNote", "")
            )
        }
    }
}

/**
 * Conflict detected when multiple KMZ/KML files in the same project provide different
 * chainage corrections for the same alignment/side and chainage location.
 * Conflicting corrections are never arbitrarily overwritten or applied together.
 */
data class ProjectCalibrationConflict(
    val id: String,
    val projectId: String,
    val alignmentKey: String,
    val chainageMetres: Long,
    val records: List<ProjectCalibrationConflictEntry>,
    val reason: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("projectId", projectId)
        put("alignmentKey", alignmentKey)
        put("chainageMetres", chainageMetres)
        val arr = JSONArray()
        records.forEach { arr.put(it.toJson()) }
        put("records", arr)
        put("reason", reason)
    }

    companion object {
        fun fromJson(obj: JSONObject): ProjectCalibrationConflict? {
            val id = obj.optString("id", "").trim()
            val projectId = obj.optString("projectId", "").trim()
            if (id.isEmpty() || projectId.isEmpty()) return null
            val entries = mutableListOf<ProjectCalibrationConflictEntry>()
            obj.optJSONArray("records")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    ProjectCalibrationConflictEntry.fromJson(item)?.let { entries.add(it) }
                }
            }
            return ProjectCalibrationConflict(
                id = id,
                projectId = projectId,
                alignmentKey = obj.optString("alignmentKey", ""),
                chainageMetres = obj.optLong("chainageMetres", 0L),
                records = entries,
                reason = obj.optString("reason", "")
            )
        }
    }
}

/**
 * Chainage equation collected from any KMZ/KML file attached to a project,
 * preserving its original source file reference.
 */
data class ProjectCalibrationEquationRecord(
    val id: String,
    val sourceRouteId: String,
    val sourceFileName: String,
    val alignmentId: String = "",
    val alignmentName: String = "",
    val description: String,
    val fromChainageMetres: Long? = null,
    val toChainageMetres: Long? = null,
    val discrepancyMetres: Double? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("sourceRouteId", sourceRouteId)
        put("sourceFileName", sourceFileName)
        put("alignmentId", alignmentId)
        put("alignmentName", alignmentName)
        put("description", description)
        if (fromChainageMetres != null) put("fromChainageMetres", fromChainageMetres)
        if (toChainageMetres != null) put("toChainageMetres", toChainageMetres)
        if (discrepancyMetres != null && discrepancyMetres.isFinite()) put("discrepancyMetres", discrepancyMetres)
    }

    companion object {
        fun fromJson(obj: JSONObject): ProjectCalibrationEquationRecord? {
            val id = obj.optString("id", "").trim()
            val routeId = obj.optString("sourceRouteId", "").trim()
            val desc = obj.optString("description", "").trim()
            if (id.isEmpty() || routeId.isEmpty() || desc.isEmpty()) return null
            return ProjectCalibrationEquationRecord(
                id = id,
                sourceRouteId = routeId,
                sourceFileName = obj.optString("sourceFileName", ""),
                alignmentId = obj.optString("alignmentId", ""),
                alignmentName = obj.optString("alignmentName", ""),
                description = desc,
                fromChainageMetres = if (obj.has("fromChainageMetres") && !obj.isNull("fromChainageMetres")) {
                    obj.optLong("fromChainageMetres")
                } else null,
                toChainageMetres = if (obj.has("toChainageMetres") && !obj.isNull("toChainageMetres")) {
                    obj.optLong("toChainageMetres")
                } else null,
                discrepancyMetres = if (obj.has("discrepancyMetres") && !obj.isNull("discrepancyMetres")) {
                    obj.optDouble("discrepancyMetres").takeIf { it.isFinite() }
                } else null
            )
        }
    }
}

/**
 * Per-file contribution summary within a project's consolidated calibration dataset.
 */
data class ProjectCalibrationFileContribution(
    val routeId: String,
    val fileName: String,
    val isPrimary: Boolean,
    val isCentreline: Boolean,
    val markerCount: Int,
    val validCalibrationCount: Int,
    val equationCount: Int,
    val conflictCount: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("routeId", routeId)
        put("fileName", fileName)
        put("isPrimary", isPrimary)
        put("isCentreline", isCentreline)
        put("markerCount", markerCount)
        put("validCalibrationCount", validCalibrationCount)
        put("equationCount", equationCount)
        put("conflictCount", conflictCount)
    }

    companion object {
        fun fromJson(obj: JSONObject): ProjectCalibrationFileContribution? {
            val routeId = obj.optString("routeId", "").trim()
            if (routeId.isEmpty()) return null
            return ProjectCalibrationFileContribution(
                routeId = routeId,
                fileName = obj.optString("fileName", ""),
                isPrimary = obj.optBoolean("isPrimary", false),
                isCentreline = obj.optBoolean("isCentreline", false),
                markerCount = obj.optInt("markerCount", 0),
                validCalibrationCount = obj.optInt("validCalibrationCount", 0),
                equationCount = obj.optInt("equationCount", 0),
                conflictCount = obj.optInt("conflictCount", 0)
            )
        }
    }
}

/**
 * Persisted, project-isolated consolidated calibration dataset built from ALL KMZ/KML files
 * attached to a single [ManagedProject].
 */
data class ProjectCalibrationSnapshot(
    val projectId: String,
    val status: ProjectCalibrationStatus = ProjectCalibrationStatus.ACTIVE,
    val fileCount: Int = 0,
    val totalValidCalibrationCount: Int = 0,
    val totalMarkerReferenceCount: Int = 0,
    val totalEquationCount: Int = 0,
    val duplicateCount: Int = 0,
    val conflicts: List<ProjectCalibrationConflict> = emptyList(),
    val equations: List<ProjectCalibrationEquationRecord> = emptyList(),
    val fileContributions: List<ProjectCalibrationFileContribution> = emptyList(),
    val conflictingCalibrationIds: Set<String> = emptySet(),
    val consolidatedCalibrations: Map<String, KmzManualCalibration> = emptyMap(),
    val lastUpdatedAtMs: Long = System.currentTimeMillis()
) {
    val fileCountLabel: String
        get() = "$fileCount ${if (fileCount == 1) "File" else "Files"}"

    val calibrationCountLabel: String
        get() = "$totalValidCalibrationCount ${if (totalValidCalibrationCount == 1) "Calibration" else "Calibrations"}"

    val summaryLine: String
        get() = "$fileCountLabel • $calibrationCountLabel"

    val hasConflicts: Boolean
        get() = conflicts.isNotEmpty() || status == ProjectCalibrationStatus.CONFLICT

    /**
     * Returns only verified, non-conflicting consolidated calibration records safe for runtime application.
     */
    fun toRuntimeCalibrationMap(): Map<String, KmzManualCalibration> {
        if (conflictingCalibrationIds.isEmpty()) return consolidatedCalibrations
        return consolidatedCalibrations.filterValues { it.id !in conflictingCalibrationIds }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("projectId", projectId)
        put("status", status.name)
        put("fileCount", fileCount)
        put("totalValidCalibrationCount", totalValidCalibrationCount)
        put("totalMarkerReferenceCount", totalMarkerReferenceCount)
        put("totalEquationCount", totalEquationCount)
        put("duplicateCount", duplicateCount)
        put("lastUpdatedAtMs", lastUpdatedAtMs)
        val conflictsArr = JSONArray()
        conflicts.forEach { conflictsArr.put(it.toJson()) }
        put("conflicts", conflictsArr)
        val eqArr = JSONArray()
        equations.forEach { eqArr.put(it.toJson()) }
        put("equations", eqArr)
        val contribArr = JSONArray()
        fileContributions.forEach { contribArr.put(it.toJson()) }
        put("fileContributions", contribArr)
        val conflictIdsArr = JSONArray()
        conflictingCalibrationIds.forEach { conflictIdsArr.put(it) }
        put("conflictingCalibrationIds", conflictIdsArr)
        val calObj = JSONObject()
        consolidatedCalibrations.forEach { (k, v) -> calObj.put(k, v.toJson()) }
        put("consolidatedCalibrations", calObj)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ProjectCalibrationSnapshot? {
            if (obj == null) return null
            val projectId = obj.optString("projectId", "").trim()
            if (projectId.isEmpty()) return null
            val status = runCatching {
                ProjectCalibrationStatus.valueOf(obj.optString("status", ProjectCalibrationStatus.ACTIVE.name))
            }.getOrDefault(ProjectCalibrationStatus.ACTIVE)

            val conflicts = mutableListOf<ProjectCalibrationConflict>()
            obj.optJSONArray("conflicts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    ProjectCalibrationConflict.fromJson(item)?.let { conflicts.add(it) }
                }
            }
            val equations = mutableListOf<ProjectCalibrationEquationRecord>()
            obj.optJSONArray("equations")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    ProjectCalibrationEquationRecord.fromJson(item)?.let { equations.add(it) }
                }
            }
            val contributions = mutableListOf<ProjectCalibrationFileContribution>()
            obj.optJSONArray("fileContributions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    ProjectCalibrationFileContribution.fromJson(item)?.let { contributions.add(it) }
                }
            }
            val conflictIds = linkedSetOf<String>()
            obj.optJSONArray("conflictingCalibrationIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i, "").trim()
                    if (id.isNotEmpty()) conflictIds.add(id)
                }
            }
            val calMap = linkedMapOf<String, KmzManualCalibration>()
            obj.optJSONObject("consolidatedCalibrations")?.let { calObj ->
                val keys = calObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = calObj.optJSONObject(key) ?: continue
                    KmzManualCalibration.fromJson(item)?.let { calMap[key] = it }
                }
            }
            return ProjectCalibrationSnapshot(
                projectId = projectId,
                status = status,
                fileCount = obj.optInt("fileCount", contributions.size),
                totalValidCalibrationCount = obj.optInt("totalValidCalibrationCount", calMap.size),
                totalMarkerReferenceCount = obj.optInt("totalMarkerReferenceCount", 0),
                totalEquationCount = obj.optInt("totalEquationCount", equations.size),
                duplicateCount = obj.optInt("duplicateCount", 0),
                conflicts = conflicts,
                equations = equations,
                fileContributions = contributions,
                conflictingCalibrationIds = conflictIds,
                consolidatedCalibrations = calMap,
                lastUpdatedAtMs = obj.optLong("lastUpdatedAtMs", 0L)
            )
        }
    }
}
