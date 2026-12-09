package com.example.morth

import com.example.model.BituminousBinderGrade
import com.example.model.ContractSpecificationConfig
import com.example.model.HighwayWorkActivity
import com.example.model.MoRTHRevision
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * Road authority / project class governing MoRTH Sixth Revision applicability.
 * Circular No. 407.29 dated 29 October 2026 makes Sixth Revision effective for
 * National Highway (NH) works from 1 January 2027; State PWD and non-NH works
 * must be evaluated separately per their governing contract specification.
 */
enum class ProjectRoadAuthority(
    val displayName: String,
    val shortLabel: String
) {
    NATIONAL_HIGHWAY("National Highway (NH)", "NH"),
    STATE_PWD("State Highway / PWD", "State PWD"),
    OTHER_NON_NH("Other / Non-NH Authority", "Non-NH");

    companion object {
        fun fromName(raw: String?): ProjectRoadAuthority =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NATIONAL_HIGHWAY
    }
}

/**
 * Standard highway fieldwork activities covered by the central MoRTH compliance engine.
 */
enum class MorthWorkActivity(
    val displayName: String,
    val shortName: String,
    val requiresSurfaceTempMeasurement: Boolean,
    val requiresDrySurfaceVerification: Boolean,
    val mappedHighwayActivity: HighwayWorkActivity
) {
    BC_LAYING("BC Laying", "BC", true, true, HighwayWorkActivity.BC_LAYING),
    DBM_LAYING("DBM Laying", "DBM", true, true, HighwayWorkActivity.DBM_LAYING),
    TACK_COAT("Tack Coat", "Tack Coat", true, true, HighwayWorkActivity.TACK_COAT_APPLICATION),
    PRIME_COAT("Prime Coat", "Prime Coat", true, true, HighwayWorkActivity.PRIME_COAT_APPLICATION),
    MILLING("Milling", "Milling", false, false, HighwayWorkActivity.MILLING_OPERATIONS),
    GLASS_GRID("Glass Grid", "Glass Grid", true, true, HighwayWorkActivity.GLASS_GRID_APPLICATION),
    ROAD_MARKING("Road Marking", "Road Marking", true, true, HighwayWorkActivity.ROAD_MARKING),
    KERB_PAINTING("Kerb Painting", "Kerb Painting", true, true, HighwayWorkActivity.ROAD_MARKING),
    SHOULDER_WORK("Shoulder Work", "Shoulder", false, false, HighwayWorkActivity.EARTHWORK),
    CONCRETE_WORKS("Concrete Works", "Concrete", false, false, HighwayWorkActivity.CONCRETE_WORKS),
    GSB_WMM("GSB / WMM", "GSB/WMM", false, false, HighwayWorkActivity.WMM_OPERATIONS),
    SAFETY_WORK_ZONE("Work Zone Safety", "Safety", false, false, HighwayWorkActivity.GENERAL_HIGHWAY_MAINTENANCE);

    companion object {
        val WEATHER_PRIMARY_ACTIVITIES: List<MorthWorkActivity> = listOf(
            BC_LAYING,
            DBM_LAYING,
            TACK_COAT,
            PRIME_COAT,
            MILLING,
            GLASS_GRID,
            ROAD_MARKING,
            KERB_PAINTING,
            SHOULDER_WORK
        )

        fun fromHighwayActivity(activity: HighwayWorkActivity): MorthWorkActivity = when (activity) {
            HighwayWorkActivity.BC_LAYING -> BC_LAYING
            HighwayWorkActivity.DBM_LAYING -> DBM_LAYING
            HighwayWorkActivity.TACK_COAT_APPLICATION -> TACK_COAT
            HighwayWorkActivity.PRIME_COAT_APPLICATION -> PRIME_COAT
            HighwayWorkActivity.MILLING_OPERATIONS -> MILLING
            HighwayWorkActivity.GLASS_GRID_APPLICATION -> GLASS_GRID
            HighwayWorkActivity.ROAD_MARKING -> ROAD_MARKING
            HighwayWorkActivity.CONCRETE_WORKS -> CONCRETE_WORKS
            HighwayWorkActivity.GSB_OPERATIONS, HighwayWorkActivity.WMM_OPERATIONS -> GSB_WMM
            HighwayWorkActivity.EARTHWORK -> SHOULDER_WORK
            else -> SAFETY_WORK_ZONE
        }

        fun fromTextHint(raw: String?): MorthWorkActivity {
            val t = raw.orEmpty().trim().lowercase()
            return when {
                t.contains("bc") || t.contains("bituminous concrete") -> BC_LAYING
                t.contains("dbm") || t.contains("dense bituminous") -> DBM_LAYING
                t.contains("tack") -> TACK_COAT
                t.contains("prime") -> PRIME_COAT
                t.contains("mill") || t.contains("scarif") -> MILLING
                t.contains("glass") || t.contains("grid") || t.contains("geogrid") -> GLASS_GRID
                t.contains("kerb") || t.contains("curb") -> KERB_PAINTING
                t.contains("mark") || t.contains("thermoplastic") -> ROAD_MARKING
                t.contains("shoulder") || t.contains("embank") || t.contains("earth") -> SHOULDER_WORK
                t.contains("concrete") || t.contains("pqc") || t.contains("dlc") -> CONCRETE_WORKS
                t.contains("gsb") || t.contains("wmm") -> GSB_WMM
                else -> BC_LAYING
            }
        }
    }
}

/**
 * Work caution status indicator for the Weather page and app-wide MoRTH compliance checks.
 */
enum class WorkCautionStatus(val badgeLabel: String) {
    RECOMMENDED("RECOMMENDED"),
    CAUTION("CAUTION"),
    NOT_RECOMMENDED("NOT RECOMMENDED")
}

/**
 * Project-specific MoRTH/IRC/IS compliance configuration persisted inside each [com.example.model.ManagedProject].
 * Existing projects default to Fifth Revision (2013) and are NEVER silently switched to Sixth Revision.
 */
data class ProjectMorthSpecProfile(
    val selectedRevision: MoRTHRevision = MoRTHRevision.FIFTH_REVISION_2013,
    val roadAuthority: ProjectRoadAuthority = ProjectRoadAuthority.NATIONAL_HIGHWAY,
    val contractSpecification: String = "MoRTH Specifications for Road and Bridge Works (5th Revision, 2013)",
    val amendments: String = "",
    val ircAndIsReferences: String = "IRC:105-2019, IRC:111-2009, IRC:35-2015, IRC:SP:55",
    val projectSpecificRequirements: String = "",
    val approvedDeviations: String = "",
    val engineerApprovedInstructions: String = "",
    val lastVerifiedDate: String = "",
    val verifiedByAuthority: String = "",
    val sixthRevisionConfirmedByAuthority: Boolean = false,
    val sixthRevisionUpdateDismissed: Boolean = false
) {
    fun toContractSpecificationConfig(
        projectName: String,
        base: ContractSpecificationConfig = ContractSpecificationConfig()
    ): ContractSpecificationConfig = base.copy(
        projectName = projectName.ifBlank { base.projectName },
        morthRevision = selectedRevision,
        sixthRevisionContractVerified = sixthRevisionConfirmedByAuthority,
        ircReferences = ircAndIsReferences.ifBlank { base.ircReferences },
        contractAmendments = amendments,
        approvedMethodology = projectSpecificRequirements,
        engineerApprovedWeatherNotes = listOf(engineerApprovedInstructions, approvedDeviations)
            .filter { it.isNotBlank() }
            .joinToString(" | ")
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("selectedRevision", selectedRevision.name)
        put("roadAuthority", roadAuthority.name)
        put("contractSpecification", contractSpecification)
        put("amendments", amendments)
        put("ircAndIsReferences", ircAndIsReferences)
        put("projectSpecificRequirements", projectSpecificRequirements)
        put("approvedDeviations", approvedDeviations)
        put("engineerApprovedInstructions", engineerApprovedInstructions)
        put("lastVerifiedDate", lastVerifiedDate)
        put("verifiedByAuthority", verifiedByAuthority)
        put("sixthRevisionConfirmedByAuthority", sixthRevisionConfirmedByAuthority)
        put("sixthRevisionUpdateDismissed", sixthRevisionUpdateDismissed)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ProjectMorthSpecProfile {
            if (obj == null) return ProjectMorthSpecProfile()
            return ProjectMorthSpecProfile(
                selectedRevision = MoRTHRevision.fromName(obj.optString("selectedRevision", "")),
                roadAuthority = ProjectRoadAuthority.fromName(obj.optString("roadAuthority", "")),
                contractSpecification = obj.optString(
                    "contractSpecification",
                    "MoRTH Specifications for Road and Bridge Works (5th Revision, 2013)"
                ).ifBlank { "MoRTH Specifications for Road and Bridge Works (5th Revision, 2013)" },
                amendments = obj.optString("amendments", ""),
                ircAndIsReferences = obj.optString(
                    "ircAndIsReferences",
                    "IRC:105-2019, IRC:111-2009, IRC:35-2015, IRC:SP:55"
                ),
                projectSpecificRequirements = obj.optString("projectSpecificRequirements", ""),
                approvedDeviations = obj.optString("approvedDeviations", ""),
                engineerApprovedInstructions = obj.optString("engineerApprovedInstructions", ""),
                lastVerifiedDate = obj.optString("lastVerifiedDate", ""),
                verifiedByAuthority = obj.optString("verifiedByAuthority", ""),
                sixthRevisionConfirmedByAuthority = obj.optBoolean("sixthRevisionConfirmedByAuthority", false),
                sixthRevisionUpdateDismissed = obj.optBoolean("sixthRevisionUpdateDismissed", false)
            )
        }
    }
}

/**
 * Full metadata record for a single MoRTH / IRC / IS technical requirement.
 */
data class MorthTechnicalReference(
    val id: String,
    val specificationName: String,
    val revisionAndPublicationDate: String,
    val sectionClauseNumber: String,
    val tableNumber: String,
    val applicableWorkActivity: MorthWorkActivity,
    val technicalLimit: String,
    val effectiveDate: String,
    val amendmentCircularDetails: String,
    val officialDocumentSource: String,
    val lastVerificationDate: String,
    val applicableProjectAndContract: String = "Project Contract Specification",
    val isVerified: Boolean = true
) {
    val compactCitation: String
        get() = buildString {
            append(specificationName)
            if (sectionClauseNumber.isNotBlank()) {
                append(" ")
                append(sectionClauseNumber)
            }
            if (tableNumber.isNotBlank() && !tableNumber.equals("N/A", ignoreCase = true)) {
                append(" (")
                append(tableNumber)
                append(")")
            }
        }
}

/**
 * Result of checking MoRTH Fifth vs Sixth Revision applicability for a specific project.
 */
data class RevisionApplicabilityResult(
    val activeRevision: MoRTHRevision,
    val roadAuthority: ProjectRoadAuthority,
    val isSixthRevisionApplicableToProject: Boolean,
    val isEffectiveDateReached: Boolean,
    val requiresAuthorisedConfirmation: Boolean,
    val circularReference: String,
    val statusBadge: String,
    val advisoryTitle: String,
    val advisoryMessage: String
)

/**
 * Rain Advisory card data separating forecast probabilities from confirmed active rainfall.
 */
data class RainAdvisorySummary(
    val isActiveRainfall: Boolean,
    val headline: String,
    val probabilityPercent: Int,
    val expectedRainfallMm: Double,
    val expectedTimeLabel: String,
    val durationLabel: String?,
    val workCaution: String,
    val morthReference: String
)

/**
 * Single Activity-based Work Caution item rendered on the Weather Page with expandable technical details.
 */
data class WeatherActivityCaution(
    val activity: MorthWorkActivity,
    val status: WorkCautionStatus,
    val weatherConditionSummary: String,
    val shortCaution: String,
    val requiredSiteVerification: String,
    val recommendedSiteAction: String,
    val applicableReference: MorthTechnicalReference,
    val referenceVerificationFlag: String?, // "REFERENCE VERIFICATION REQUIRED" when unverified
    val siteMeasurementFlag: String?,       // "SITE MEASUREMENT REQUIRED" when site measurement missing
    val binderGradeUsed: BituminousBinderGrade? = null
)

/**
 * Lightweight, non-cluttering MoRTH compliance hint shared across Home, Camera, Survey, DPR, Notes, Projects & Tools.
 */
data class ModuleComplianceBanner(
    val moduleKey: String,
    val revisionLabel: String,
    val title: String,
    val guidance: String,
    val clauseCitation: String,
    val isAlert: Boolean = false,
    val verificationFlag: String? = null
)

object MorthCircularConstants {
    const val CIRCULAR_407_29_NUMBER = "MoRTH Circular No. 407.29"
    const val CIRCULAR_407_29_DATE = "29 October 2026"
    const val CIRCULAR_407_29_FULL = "MoRTH Circular No. 407.29 dated 29 October 2026"
    const val SIXTH_REVISION_NAME = "MoRTH Specifications for Road and Bridge Works (Sixth Revision)"
    const val SIXTH_REVISION_PUBLICATION_DATE = "October 2026"
    const val SIXTH_REVISION_NH_EFFECTIVE_DATE_LABEL = "1 January 2027"
    const val FIFTH_REVISION_NAME = "MoRTH Specifications for Road and Bridge Works (Fifth Revision)"
    const val FIFTH_REVISION_PUBLICATION_DATE = "April 2013"
    const val FLAG_REFERENCE_VERIFICATION_REQUIRED = "REFERENCE VERIFICATION REQUIRED"
    const val FLAG_SITE_MEASUREMENT_REQUIRED = "SITE MEASUREMENT REQUIRED"

    val SIXTH_REVISION_NH_EFFECTIVE_EPOCH_MS: Long = Calendar.getInstance(TimeZone.getTimeZone("GMT+05:30")).apply {
        set(2027, Calendar.JANUARY, 1, 0, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
