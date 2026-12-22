package com.example.ui.tools

import androidx.compose.runtime.compositionLocalOf
import com.example.model.ManagedProject
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReportField(
    val label: String,
    val value: String
)

data class ProjectReportInfo(
    val projectId: String? = null,
    val projectName: String? = null,
    val workType: String? = null,
    val stretchName: String? = null,
    val natureOfWork: String? = null,
    val roadSide: String? = null,
    val lane: String? = null
) {
    fun toDisplayFields(): List<ReportField> {
        val list = mutableListOf<ReportField>()
        fun add(label: String, value: String?) {
            val cleaned = SmartActivityShareGenerator.cleanText(value) ?: return
            list.add(ReportField(label, cleaned))
        }
        add("Project ID", projectId)
        if (projectName != null && !projectName.equals(projectId, ignoreCase = true)) {
            add("Project Name", projectName)
        }
        add("Work Type", workType)
        add("Stretch Name", stretchName)
        add("Nature of Work", natureOfWork)
        add("Road Side", roadSide)
        add("Lane", lane)
        return list
    }

    companion object {
        fun from(
            managedProject: ManagedProject?,
            profile: ProjectProfile?
        ): ProjectReportInfo? {
            fun clean(s: String?): String? = SmartActivityShareGenerator.cleanText(s)
            val projectId = clean(managedProject?.projectCode)
                ?: clean(managedProject?.id)
                ?: clean(profile?.projectId)
            val projectName = clean(managedProject?.name)
                ?: clean(profile?.highwayId)
            val workType = clean(managedProject?.workType)
                ?: clean(profile?.workType)
            val stretchName = clean(managedProject?.location)
                ?: clean(profile?.packageSection)
            val natureOfWork = clean(managedProject?.natureOfWork)
                ?: clean(profile?.natureOfWork)
            val roadSide = profile?.roadSide
                ?.takeIf { it != RoadSide.NONE }
                ?.label
                ?.let(::clean)
            val lane = clean(profile?.lane)

            val info = ProjectReportInfo(
                projectId = projectId,
                projectName = projectName,
                workType = workType,
                stretchName = stretchName,
                natureOfWork = natureOfWork,
                roadSide = roadSide,
                lane = lane
            )
            return if (info.toDisplayFields().isEmpty()) null else info
        }
    }
}

data class CalculationReportData(
    val calculatorId: String,
    val calculatorName: String,
    val morthClause: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val projectInfo: ProjectReportInfo? = null,
    val fromChainage: String? = null,
    val toChainage: String? = null,
    val stretchLengthLabel: String? = null,
    val lengthSourceLabel: String? = null,
    val inputs: List<ReportField> = emptyList(),
    val results: List<ReportField> = emptyList(),
    val primaryResultLabel: String? = null,
    val primaryResultValue: String? = null,
    val secondaryResultLabel: String? = null,
    val secondaryResultValue: String? = null,
    val notes: String? = null
) {
    /**
     * Returns only valid, non-empty, non-"NONE" project fields.
     */
    fun validProjectFields(): List<ReportField> = projectInfo?.toDisplayFields().orEmpty()

    /**
     * Returns only valid chainage details (From / To / Stretch Length).
     */
    fun validChainageFields(): List<ReportField> {
        val list = mutableListOf<ReportField>()
        SmartActivityShareGenerator.cleanText(fromChainage)?.let {
            list.add(ReportField("From Chainage", it))
        }
        SmartActivityShareGenerator.cleanText(toChainage)?.let {
            list.add(ReportField("To Chainage", it))
        }
        SmartActivityShareGenerator.cleanText(stretchLengthLabel)?.let {
            val src = SmartActivityShareGenerator.cleanText(lengthSourceLabel)
            val label = if (src != null) "Stretch Length ($src)" else "Stretch Length"
            list.add(ReportField(label, it))
        }
        return list
    }

    /**
     * Filters out empty / invalid input rows.
     */
    fun validInputFields(): List<ReportField> =
        inputs.filter { SmartActivityShareGenerator.cleanText(it.value) != null }

    /**
     * Filters out empty / invalid result rows.
     */
    fun validResultFields(): List<ReportField> =
        results.filter { SmartActivityShareGenerator.cleanText(it.value) != null }

    fun buildCaption(): String {
        val cleanFrom = SmartActivityShareGenerator.cleanText(fromChainage)
        val cleanTo = SmartActivityShareGenerator.cleanText(toChainage)
        val title = calculatorName.removeSuffix(" Calculator").trim()
        val reportTitle = if (title.endsWith("Report", ignoreCase = true)) title else "$title Report"
        return when {
            cleanFrom != null && cleanTo != null -> "CTECS | $reportTitle | Ch. $cleanFrom to $cleanTo"
            cleanFrom != null -> "CTECS | $reportTitle | Ch. $cleanFrom"
            else -> "CTECS | $reportTitle"
        }
    }

    fun buildShareFilename(): String {
        val safeName = calculatorId
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { "calculation" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMs))
        return "CTECS_${safeName}_$stamp.png"
    }

    fun formattedDateTime(): String =
        SimpleDateFormat("dd MMM yyyy • hh:mm a", Locale.US).format(Date(timestampMs))
}

data class CalculationReportRequest(
    val initialData: CalculationReportData,
    val regenerateProvider: (() -> CalculationReportData)? = null
)

val LocalCalculatorProjectInfo = compositionLocalOf<ProjectReportInfo?> { null }
val LocalCalculationShareLauncher = compositionLocalOf<((CalculationReportRequest) -> Unit)?> { null }
