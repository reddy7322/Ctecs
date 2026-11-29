package com.example.ui.tools

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class CoatTestType(
    val code: String,
    val title: String,
    val materialLabel: String,
    val rateLabel: String,
    val averageRateLabel: String,
    val beforeWeightLabel: String,
    val afterWeightLabel: String,
    val morthClauseReference: String
) {
    TACK_COAT(
        code = "TACK_COAT",
        title = "Tack Coat Test",
        materialLabel = "Binder Type",
        rateLabel = "Spray Rate (kg/m²)",
        averageRateLabel = "Average Spray Rate",
        beforeWeightLabel = "Before Spray (kg)",
        afterWeightLabel = "After Spray (kg)",
        morthClauseReference = "MoRTH Cl. 503 (Table 500-4)"
    ),
    PRIME_COAT(
        code = "PRIME_COAT",
        title = "Prime Coat Test",
        materialLabel = "Primer Type",
        rateLabel = "Application Rate (kg/m²)",
        averageRateLabel = "Average Application Rate",
        beforeWeightLabel = "Before App. (kg)",
        afterWeightLabel = "After App. (kg)",
        morthClauseReference = "MoRTH Cl. 502 (Table 500-3)"
    )
}

enum class CoatTestStatus(val label: String) {
    PASS("PASS"),
    FAIL("FAIL"),
    REVIEW("REVIEW")
}

data class CoatSpecOption(
    val id: String,
    val testType: CoatTestType,
    val label: String,
    val shortLabel: String,
    val minRateKgPerSqm: Double?,
    val maxRateKgPerSqm: Double?,
    val standardRef: String,
    val isApprovedProjectCustom: Boolean = false
)

object CoatTestSpecifications {
    const val TACK_APPROVED_PROJECT_ID = "tack_approved_project"
    const val PRIME_APPROVED_PROJECT_ID = "prime_approved_project"

    val tackCoatSpecs: List<CoatSpecOption> = listOf(
        CoatSpecOption(
            id = "tack_normal_bituminous",
            testType = CoatTestType.TACK_COAT,
            label = "Normal bituminous surface (0.20–0.25 kg/m²)",
            shortLabel = "Normal bituminous",
            minRateKgPerSqm = 0.20,
            maxRateKgPerSqm = 0.25,
            standardRef = "MoRTH Table 500-4"
        ),
        CoatSpecOption(
            id = "tack_dry_hungry_bituminous",
            testType = CoatTestType.TACK_COAT,
            label = "Dry / hungry bituminous surface (0.25–0.30 kg/m²)",
            shortLabel = "Dry / hungry bituminous",
            minRateKgPerSqm = 0.25,
            maxRateKgPerSqm = 0.30,
            standardRef = "MoRTH Table 500-4"
        ),
        CoatSpecOption(
            id = "tack_granular_primed",
            testType = CoatTestType.TACK_COAT,
            label = "Granular surface treated with primer (0.25–0.30 kg/m²)",
            shortLabel = "Primed granular",
            minRateKgPerSqm = 0.25,
            maxRateKgPerSqm = 0.30,
            standardRef = "MoRTH Table 500-4"
        ),
        CoatSpecOption(
            id = "tack_non_bituminous_cc",
            testType = CoatTestType.TACK_COAT,
            label = "Non-bituminous / Cement concrete (0.30–0.35 kg/m²)",
            shortLabel = "Non-bituminous / CC",
            minRateKgPerSqm = 0.30,
            maxRateKgPerSqm = 0.35,
            standardRef = "MoRTH Table 500-4"
        ),
        CoatSpecOption(
            id = TACK_APPROVED_PROJECT_ID,
            testType = CoatTestType.TACK_COAT,
            label = "Approved Project Specification",
            shortLabel = "Approved Project Spec",
            minRateKgPerSqm = null,
            maxRateKgPerSqm = null,
            standardRef = "Approved Project Rate",
            isApprovedProjectCustom = true
        )
    )

    val primeCoatSpecs: List<CoatSpecOption> = listOf(
        CoatSpecOption(
            id = "prime_low_porosity",
            testType = CoatTestType.PRIME_COAT,
            label = "Low porosity WMM / WBM base (0.70–1.00 kg/m²)",
            shortLabel = "Low porosity (WMM/WBM)",
            minRateKgPerSqm = 0.70,
            maxRateKgPerSqm = 1.00,
            standardRef = "MoRTH Table 500-3"
        ),
        CoatSpecOption(
            id = "prime_medium_porosity",
            testType = CoatTestType.PRIME_COAT,
            label = "Medium porosity granular base (0.90–1.20 kg/m²)",
            shortLabel = "Medium porosity",
            minRateKgPerSqm = 0.90,
            maxRateKgPerSqm = 1.20,
            standardRef = "MoRTH Table 500-3"
        ),
        CoatSpecOption(
            id = "prime_high_porosity",
            testType = CoatTestType.PRIME_COAT,
            label = "High porosity granular base (1.20–1.50 kg/m²)",
            shortLabel = "High porosity",
            minRateKgPerSqm = 1.20,
            maxRateKgPerSqm = 1.50,
            standardRef = "MoRTH Table 500-3"
        ),
        CoatSpecOption(
            id = PRIME_APPROVED_PROJECT_ID,
            testType = CoatTestType.PRIME_COAT,
            label = "Approved Project Specification",
            shortLabel = "Approved Project Spec",
            minRateKgPerSqm = null,
            maxRateKgPerSqm = null,
            standardRef = "Approved Project Rate",
            isApprovedProjectCustom = true
        )
    )

    val tackBinderPresets: List<String> = listOf("RS-1", "RS-2", "CSS-1", "Other approved")
    val primeMaterialPresets: List<String> = listOf("SS-1", "MC-30", "MC-70", "Other approved")
    val sidePresets: List<String> = listOf("LHS", "RHS", "Both")
    val lanePresets: List<String> = listOf("L1", "L2", "L3", "Shoulder", "Full Width")

    fun specsFor(type: CoatTestType): List<CoatSpecOption> =
        if (type == CoatTestType.TACK_COAT) tackCoatSpecs else primeCoatSpecs

    fun defaultSpecFor(type: CoatTestType): CoatSpecOption = specsFor(type).first()

    fun findSpec(type: CoatTestType, specId: String): CoatSpecOption =
        specsFor(type).firstOrNull { it.id == specId } ?: defaultSpecFor(type)

    fun materialPresetsFor(type: CoatTestType): List<String> =
        if (type == CoatTestType.TACK_COAT) tackBinderPresets else primeMaterialPresets
}

data class CoatTrayReading(
    val id: String = UUID.randomUUID().toString(),
    val trayNumber: String,
    val trayAreaSqmText: String = "",
    val weightBeforeKgText: String = "",
    val weightAfterKgText: String = ""
)

data class EvaluatedTrayReading(
    val tray: CoatTrayReading,
    val trayAreaSqm: Double?,
    val weightBeforeKg: Double?,
    val weightAfterKg: Double?,
    val materialWeightKg: Double?,
    val rateKgPerSqm: Double?,
    val isBlank: Boolean,
    val isComplete: Boolean,
    val isValid: Boolean,
    val validationError: String?
)

data class CoatTestEvaluation(
    val trayResults: List<EvaluatedTrayReading>,
    val validTrayCount: Int,
    val invalidTrayCount: Int,
    val incompleteTrayCount: Int,
    val averageRateKgPerSqm: Double?,
    val applicableSpecRangeText: String,
    val minSpecRate: Double?,
    val maxSpecRate: Double?,
    val status: CoatTestStatus,
    val autoRemark: String
)

data class CoatTestRecord(
    val id: String = UUID.randomUUID().toString(),
    val testType: CoatTestType,
    val chainage: String = "",
    val side: String = "RHS",
    val lane: String = "L1",
    val materialType: String = if (testType == CoatTestType.TACK_COAT) "RS-1" else "SS-1",
    val customMaterialType: String = "",
    val specId: String = CoatTestSpecifications.defaultSpecFor(testType).id,
    val approvedMinRateText: String = "",
    val approvedMaxRateText: String = "",
    val dateString: String = todayDateString(),
    val temperatureC: String = "",
    val trays: List<CoatTrayReading> = defaultTrays(),
    val userRemarks: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val effectiveMaterialType: String
        get() = if (materialType == "Other approved") {
            customMaterialType.trim().ifEmpty { "Other approved" }
        } else {
            materialType
        }

    fun hasMeaningfulUserData(): Boolean {
        if (chainage.isNotBlank() || temperatureC.isNotBlank() || userRemarks.isNotBlank()) return true
        if (approvedMinRateText.isNotBlank() || approvedMaxRateText.isNotBlank()) return true
        if (customMaterialType.isNotBlank()) return true
        return trays.any {
            it.trayAreaSqmText.isNotBlank() ||
                it.weightBeforeKgText.isNotBlank() ||
                it.weightAfterKgText.isNotBlank()
        }
    }

    companion object {
        const val MIN_REQUIRED_TRAYS = 3

        fun todayDateString(): String =
            SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date())

        fun defaultTrays(): List<CoatTrayReading> = listOf(
            CoatTrayReading(trayNumber = "1"),
            CoatTrayReading(trayNumber = "2"),
            CoatTrayReading(trayNumber = "3")
        )
    }
}

object CoatTestEvaluator {
    private const val EPSILON = 1e-9

    fun evaluateTray(reading: CoatTrayReading): EvaluatedTrayReading {
        val areaStr = reading.trayAreaSqmText.trim()
        val beforeStr = reading.weightBeforeKgText.trim()
        val afterStr = reading.weightAfterKgText.trim()

        if (areaStr.isEmpty() && beforeStr.isEmpty() && afterStr.isEmpty()) {
            return EvaluatedTrayReading(
                tray = reading,
                trayAreaSqm = null,
                weightBeforeKg = null,
                weightAfterKg = null,
                materialWeightKg = null,
                rateKgPerSqm = null,
                isBlank = true,
                isComplete = false,
                isValid = false,
                validationError = null
            )
        }

        val area = areaStr.toDoubleOrNull()
        val before = beforeStr.toDoubleOrNull()
        val after = afterStr.toDoubleOrNull()

        val areaParseErr = areaStr.isNotEmpty() && (area == null || !area.isFinite())
        val beforeParseErr = beforeStr.isNotEmpty() && (before == null || !before.isFinite())
        val afterParseErr = afterStr.isNotEmpty() && (after == null || !after.isFinite())

        val materialWeight = if (before != null && after != null && before.isFinite() && after.isFinite()) {
            after - before
        } else {
            null
        }

        val error = when {
            areaParseErr || beforeParseErr || afterParseErr -> "Invalid numeric entry"
            area != null && area <= 0.0 -> "Tray area must be > 0 m²"
            before != null && before < 0.0 -> "Before weight cannot be negative"
            after != null && after < 0.0 -> "After weight cannot be negative"
            materialWeight != null && materialWeight <= 0.0 -> "After weight must exceed before weight"
            else -> null
        }

        val isComplete = area != null && before != null && after != null
        val rate = if (error == null && isComplete && materialWeight != null && area > 0.0) {
            val computed = materialWeight / area
            if (computed.isFinite() && computed > 0.0) computed else null
        } else {
            null
        }

        val isValid = error == null && isComplete && rate != null
        return EvaluatedTrayReading(
            tray = reading,
            trayAreaSqm = area,
            weightBeforeKg = before,
            weightAfterKg = after,
            materialWeightKg = materialWeight,
            rateKgPerSqm = rate,
            isBlank = false,
            isComplete = isComplete,
            isValid = isValid,
            validationError = error
        )
    }

    fun evaluate(record: CoatTestRecord): CoatTestEvaluation {
        val trayResults = record.trays.map { evaluateTray(it) }
        val validTrays = trayResults.filter { it.isValid }
        val invalidTrays = trayResults.filter { it.validationError != null }
        val incompleteTrays = trayResults.filter { !it.isBlank && !it.isComplete && it.validationError == null }

        val specOption = CoatTestSpecifications.findSpec(record.testType, record.specId)
        val hasApprovedOverrideInput =
            record.approvedMinRateText.isNotBlank() || record.approvedMaxRateText.isNotBlank()
        val useApprovedSpec = specOption.isApprovedProjectCustom || hasApprovedOverrideInput

        val resolvedMin: Double?
        val resolvedMax: Double?
        val specRangeText: String
        val specIsValid: Boolean

        if (useApprovedSpec) {
            val parsedMin = record.approvedMinRateText.trim().toDoubleOrNull()
            val parsedMax = record.approvedMaxRateText.trim().toDoubleOrNull()
            if (parsedMin != null && parsedMax != null &&
                parsedMin.isFinite() && parsedMax.isFinite() &&
                parsedMin > 0.0 && parsedMax >= parsedMin
            ) {
                resolvedMin = parsedMin
                resolvedMax = parsedMax
                specIsValid = true
                specRangeText = "${formatRate2(parsedMin)}–${formatRate2(parsedMax)} kg/m² (Approved Project Rate)"
            } else {
                resolvedMin = null
                resolvedMax = null
                specIsValid = false
                specRangeText = "Approved project rate not set"
            }
        } else {
            resolvedMin = specOption.minRateKgPerSqm
            resolvedMax = specOption.maxRateKgPerSqm
            specIsValid = resolvedMin != null && resolvedMax != null && resolvedMin > 0.0 && resolvedMax >= resolvedMin
            specRangeText = if (specIsValid) {
                "${formatRate2(resolvedMin!!)}–${formatRate2(resolvedMax!!)} kg/m² (${specOption.standardRef})"
            } else {
                "Specification not defined"
            }
        }

        val averageRate = if (validTrays.isNotEmpty() && invalidTrays.isEmpty()) {
            validTrays.mapNotNull { it.rateKgPerSqm }.average()
        } else {
            null
        }

        val (status, autoRemark) = when {
            invalidTrays.isNotEmpty() -> {
                val firstErr = invalidTrays.first()
                CoatTestStatus.FAIL to
                    "Invalid reading in Tray ${firstErr.tray.trayNumber}: ${firstErr.validationError}."
            }
            !specIsValid -> {
                CoatTestStatus.REVIEW to
                    "Enter valid approved project specification min/max rate (kg/m²) before acceptance."
            }
            incompleteTrays.isNotEmpty() -> {
                CoatTestStatus.REVIEW to
                    "Incomplete tray reading(s) detected. Complete all entered trays."
            }
            validTrays.size < CoatTestRecord.MIN_REQUIRED_TRAYS -> {
                CoatTestStatus.REVIEW to
                    "Minimum ${CoatTestRecord.MIN_REQUIRED_TRAYS} valid tray readings required (${validTrays.size}/${CoatTestRecord.MIN_REQUIRED_TRAYS} completed)."
            }
            averageRate == null -> {
                CoatTestStatus.REVIEW to
                    "Unable to compute average rate from entered readings."
            }
            averageRate < (resolvedMin!! - EPSILON) -> {
                CoatTestStatus.FAIL to
                    "Average rate (${formatRate3(averageRate)} kg/m²) is below specification (${formatRate2(resolvedMin)}–${formatRate2(resolvedMax!!)} kg/m²)."
            }
            averageRate > (resolvedMax!! + EPSILON) -> {
                CoatTestStatus.FAIL to
                    "Average rate (${formatRate3(averageRate)} kg/m²) exceeds specification (${formatRate2(resolvedMin)}–${formatRate2(resolvedMax)} kg/m²)."
            }
            else -> {
                val outOfRangeTrays = validTrays.filter { evaluated ->
                    val r = evaluated.rateKgPerSqm ?: return@filter true
                    r < (resolvedMin - EPSILON) || r > (resolvedMax + EPSILON)
                }
                if (outOfRangeTrays.isNotEmpty()) {
                    val trayNums = outOfRangeTrays.joinToString(", ") { "T${it.tray.trayNumber}" }
                    CoatTestStatus.REVIEW to
                        "Average rate is within specification, but $trayNums fall outside ${formatRate2(resolvedMin)}–${formatRate2(resolvedMax)} kg/m². Check spray uniformity."
                } else {
                    CoatTestStatus.PASS to
                        "Average rate and all ${validTrays.size} tray readings comply with applicable specification."
                }
            }
        }

        return CoatTestEvaluation(
            trayResults = trayResults,
            validTrayCount = validTrays.size,
            invalidTrayCount = invalidTrays.size,
            incompleteTrayCount = incompleteTrays.size,
            averageRateKgPerSqm = averageRate,
            applicableSpecRangeText = specRangeText,
            minSpecRate = resolvedMin,
            maxSpecRate = resolvedMax,
            status = status,
            autoRemark = autoRemark
        )
    }

    fun formatRate2(value: Double): String = String.format(Locale.US, "%.2f", value)
    fun formatRate3(value: Double): String = String.format(Locale.US, "%.3f", value)
    fun formatWeight3(value: Double): String = String.format(Locale.US, "%.3f", value)
}

/**
 * Self-contained offline JSON repository for Tack Coat and Prime Coat field test records.
 * Keeps persistence atomic, local, and isolated from other CTECS modules.
 */
class CoatTestLocalRepository(private val storageFile: File) {
    private val lock = Any()
    private val _records = MutableStateFlow<List<CoatTestRecord>>(emptyList())
    val records: StateFlow<List<CoatTestRecord>> = _records.asStateFlow()

    init {
        _records.value = loadFromDisk()
    }

    fun upsert(record: CoatTestRecord) {
        synchronized(lock) {
            val stamped = record.copy(updatedAtMs = System.currentTimeMillis())
            val updated = _records.value
                .filterNot { it.id == stamped.id }
                .plus(stamped)
                .sortedByDescending { it.updatedAtMs }
            _records.value = updated
            writeToDisk(updated)
        }
    }

    fun delete(recordId: String) {
        synchronized(lock) {
            val updated = _records.value.filterNot { it.id == recordId }
            _records.value = updated
            writeToDisk(updated)
        }
    }

    private fun loadFromDisk(): List<CoatTestRecord> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val raw = storageFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    parseRecord(obj)?.let { add(it) }
                }
            }.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    private fun writeToDisk(list: List<CoatTestRecord>) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val array = JSONArray()
            list.forEach { array.put(serializeRecord(it)) }
            val temp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            temp.writeText(array.toString(), Charsets.UTF_8)
            if (!temp.renameTo(storageFile)) {
                storageFile.writeText(array.toString(), Charsets.UTF_8)
                temp.delete()
            }
        }
    }

    private fun serializeRecord(record: CoatTestRecord): JSONObject {
        val traysArray = JSONArray()
        record.trays.forEach { tray ->
            traysArray.put(
                JSONObject().apply {
                    put("id", tray.id)
                    put("trayNumber", tray.trayNumber)
                    put("trayAreaSqmText", tray.trayAreaSqmText)
                    put("weightBeforeKgText", tray.weightBeforeKgText)
                    put("weightAfterKgText", tray.weightAfterKgText)
                }
            )
        }
        return JSONObject().apply {
            put("id", record.id)
            put("testType", record.testType.code)
            put("chainage", record.chainage)
            put("side", record.side)
            put("lane", record.lane)
            put("materialType", record.materialType)
            put("customMaterialType", record.customMaterialType)
            put("specId", record.specId)
            put("approvedMinRateText", record.approvedMinRateText)
            put("approvedMaxRateText", record.approvedMaxRateText)
            put("dateString", record.dateString)
            put("temperatureC", record.temperatureC)
            put("trays", traysArray)
            put("userRemarks", record.userRemarks)
            put("updatedAtMs", record.updatedAtMs)
        }
    }

    private fun parseRecord(obj: JSONObject): CoatTestRecord? {
        val typeCode = obj.optString("testType", "")
        val testType = CoatTestType.entries.firstOrNull { it.code == typeCode } ?: return null
        val traysJson = obj.optJSONArray("trays") ?: JSONArray()
        val trays = buildList {
            for (i in 0 until traysJson.length()) {
                val t = traysJson.optJSONObject(i) ?: continue
                add(
                    CoatTrayReading(
                        id = t.optString("id", UUID.randomUUID().toString()),
                        trayNumber = t.optString("trayNumber", "${i + 1}"),
                        trayAreaSqmText = t.optString("trayAreaSqmText", ""),
                        weightBeforeKgText = t.optString("weightBeforeKgText", ""),
                        weightAfterKgText = t.optString("weightAfterKgText", "")
                    )
                )
            }
        }.ifEmpty { CoatTestRecord.defaultTrays() }

        return CoatTestRecord(
            id = obj.optString("id", UUID.randomUUID().toString()),
            testType = testType,
            chainage = obj.optString("chainage", ""),
            side = obj.optString("side", "RHS"),
            lane = obj.optString("lane", "L1"),
            materialType = obj.optString("materialType", CoatTestSpecifications.materialPresetsFor(testType).first()),
            customMaterialType = obj.optString("customMaterialType", ""),
            specId = obj.optString("specId", CoatTestSpecifications.defaultSpecFor(testType).id),
            approvedMinRateText = obj.optString("approvedMinRateText", ""),
            approvedMaxRateText = obj.optString("approvedMaxRateText", ""),
            dateString = obj.optString("dateString", CoatTestRecord.todayDateString()),
            temperatureC = obj.optString("temperatureC", ""),
            trays = trays,
            userRemarks = obj.optString("userRemarks", ""),
            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
        )
    }

    companion object {
        private const val FILE_NAME = "ctecs_coat_tests_v1.json"

        @Volatile
        private var instance: CoatTestLocalRepository? = null

        fun getInstance(context: Context): CoatTestLocalRepository {
            return instance ?: synchronized(this) {
                instance ?: CoatTestLocalRepository(
                    File(context.applicationContext.filesDir, FILE_NAME)
                ).also { instance = it }
            }
        }
    }
}
