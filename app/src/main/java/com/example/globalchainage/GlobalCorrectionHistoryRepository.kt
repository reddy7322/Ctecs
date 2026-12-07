package com.example.globalchainage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Independent local storage for Global Chainage Correction & KMZ Converter history and exported files.
 *
 * Stored exclusively under `filesDir/global_chainage_converter/` — never mixes with or touches
 * existing Local Chainage Calibration records or project route storage.
 */
class GlobalCorrectionHistoryRepository(private val rootDir: File) {

    constructor(context: Context) : this(File(context.filesDir, ROOT_DIR_NAME))

    private val historyFile: File get() = File(rootDir, HISTORY_JSON_NAME)
    val exportsDirectory: File get() = File(rootDir, EXPORTS_DIR_NAME)

    init {
        if (!rootDir.exists()) rootDir.mkdirs()
        if (!exportsDirectory.exists()) exportsDirectory.mkdirs()
    }

    fun loadHistory(): List<ConversionHistoryRecord> {
        if (!historyFile.exists()) return emptyList()
        return try {
            val raw = historyFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val list = ArrayList<ConversionHistoryRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(fromJson(obj))
            }
            list.sortedByDescending { it.createdAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveRecord(record: ConversionHistoryRecord): List<ConversionHistoryRecord> {
        val existing = loadHistory().filterNot { it.id == record.id }.toMutableList()
        existing.add(0, record)
        val trimmed = existing.take(MAX_HISTORY_RECORDS)
        persistList(trimmed)
        return trimmed
    }

    fun recordExportArtifact(
        recordId: String,
        artifact: ExportedAlignmentArtifact
    ): List<ConversionHistoryRecord> {
        val current = loadHistory().map { rec ->
            if (rec.id == recordId) {
                val updatedFormats = (rec.exportFormats + artifact.format.label).distinct()
                val updatedPaths = rec.exportedFilePaths.toMutableMap().apply {
                    put(artifact.format.label, artifact.filePath)
                }
                rec.copy(
                    convertedFileName = artifact.fileName,
                    exportFormats = updatedFormats,
                    exportedFilePaths = updatedPaths
                )
            } else rec
        }
        persistList(current)
        return current
    }

    fun deleteRecord(recordId: String): List<ConversionHistoryRecord> {
        val current = loadHistory()
        val target = current.firstOrNull { it.id == recordId }
        target?.exportedFilePaths?.values?.forEach { path ->
            runCatching { File(path).delete() }
        }
        val remaining = current.filterNot { it.id == recordId }
        persistList(remaining)
        return remaining
    }

    private fun persistList(records: List<ConversionHistoryRecord>) {
        if (!rootDir.exists()) rootDir.mkdirs()
        val arr = JSONArray()
        records.forEach { arr.put(toJson(it)) }
        historyFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    private fun toJson(r: ConversionHistoryRecord): JSONObject {
        val refsArr = JSONArray()
        r.referenceSummaries.forEach { refsArr.put(it) }
        val fmtsArr = JSONArray()
        r.exportFormats.forEach { fmtsArr.put(it) }
        val pathsObj = JSONObject()
        r.exportedFilePaths.forEach { (k, v) -> pathsObj.put(k, v) }

        return JSONObject().apply {
            put("id", r.id)
            put("originalFileName", r.originalFileName)
            put("convertedFileName", r.convertedFileName)
            put("existingRangeLabel", r.existingRangeLabel)
            put("correctedRangeLabel", r.correctedRangeLabel)
            put("modelTypeLabel", r.modelTypeLabel)
            put("offsetSummary", r.offsetSummary)
            put("validationRangeLabel", r.validationRangeLabel)
            put("centrelineStatus", r.centrelineStatus)
            if (r.averageGpsAccuracyMetres != null) {
                put("averageGpsAccuracyMetres", r.averageGpsAccuracyMetres.toDouble())
            }
            put("referenceCount", r.referenceCount)
            put("referenceSummaries", refsArr)
            put("exportFormats", fmtsArr)
            put("exportedFilePaths", pathsObj)
            put("validationStatus", r.validationStatus)
            put("createdAtMs", r.createdAtMs)
        }
    }

    private fun fromJson(obj: JSONObject): ConversionHistoryRecord {
        val refs = mutableListOf<String>()
        val refsArr = obj.optJSONArray("referenceSummaries")
        if (refsArr != null) {
            for (i in 0 until refsArr.length()) refs.add(refsArr.optString(i))
        }
        val fmts = mutableListOf<String>()
        val fmtsArr = obj.optJSONArray("exportFormats")
        if (fmtsArr != null) {
            for (i in 0 until fmtsArr.length()) fmts.add(fmtsArr.optString(i))
        }
        val paths = LinkedHashMap<String, String>()
        val pathsObj = obj.optJSONObject("exportedFilePaths")
        if (pathsObj != null) {
            val keys = pathsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                paths[k] = pathsObj.optString(k)
            }
        }
        val avgAcc = if (obj.has("averageGpsAccuracyMetres") && !obj.isNull("averageGpsAccuracyMetres")) {
            obj.optDouble("averageGpsAccuracyMetres").toFloat()
        } else null

        return ConversionHistoryRecord(
            id = obj.optString("id"),
            originalFileName = obj.optString("originalFileName"),
            convertedFileName = obj.optString("convertedFileName"),
            existingRangeLabel = obj.optString("existingRangeLabel"),
            correctedRangeLabel = obj.optString("correctedRangeLabel"),
            modelTypeLabel = obj.optString("modelTypeLabel"),
            offsetSummary = obj.optString("offsetSummary"),
            validationRangeLabel = obj.optString("validationRangeLabel"),
            centrelineStatus = obj.optString("centrelineStatus"),
            averageGpsAccuracyMetres = avgAcc,
            referenceCount = obj.optInt("referenceCount", refs.size),
            referenceSummaries = refs,
            exportFormats = fmts,
            exportedFilePaths = paths,
            validationStatus = obj.optString("validationStatus"),
            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
        )
    }

    companion object {
        const val ROOT_DIR_NAME = "global_chainage_converter"
        const val EXPORTS_DIR_NAME = "exports"
        const val HISTORY_JSON_NAME = "conversion_history.json"
        const val MAX_HISTORY_RECORDS = 50
    }
}
