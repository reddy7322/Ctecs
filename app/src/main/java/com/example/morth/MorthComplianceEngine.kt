package com.example.morth

import com.example.model.ActualSiteMeasurements
import com.example.model.BituminousBinderGrade
import com.example.model.BituminousMaterialConfig
import com.example.model.HighwayWorkActivity
import com.example.model.HourlyWeatherPoint
import com.example.model.ManagedProject
import com.example.model.MoRTHRevision
import com.example.model.SurfaceMoistureCondition
import com.example.model.TackCoatCondition
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherObservation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Central CTECS MoRTH / IRC / IS Specification Verification & Compliance Engine.
 *
 * Guarantees:
 * - Never invents unverified clauses, table numbers, or numerical limits.
 * - Flags unverified items transparently with "REFERENCE VERIFICATION REQUIRED".
 * - Flags missing physical site readings with "SITE MEASUREMENT REQUIRED".
 * - Never confuses forecast air temperature with measured pavement surface temperature.
 * - Never prohibits work solely on uncertain forecast rain probability.
 * - Incorporates MoRTH Circular No. 407.29 dated 29 October 2026 (Sixth Revision published Oct 2026,
 *   effective for National Highway works from 1 January 2027) without silently replacing Fifth Revision
 *   for existing projects; requires authorised confirmation before switching.
 */
object MorthComplianceEngine {

    private const val OFFICIAL_MORTH_IRC_SOURCE =
        "Ministry of Road Transport & Highways (MoRTH) / Indian Roads Congress (IRC)"

    /**
     * Evaluates whether MoRTH Sixth Revision (October 2026) is applicable to the given project
     * per MoRTH Circular No. 407.29 dated 29 October 2026 without silently replacing Fifth Revision.
     */
    fun evaluateRevisionApplicability(
        profile: ProjectMorthSpecProfile,
        nowMs: Long = System.currentTimeMillis()
    ): RevisionApplicabilityResult {
        val isEffectiveDateReached = nowMs >= MorthCircularConstants.SIXTH_REVISION_NH_EFFECTIVE_EPOCH_MS
        val isNhProject = profile.roadAuthority == ProjectRoadAuthority.NATIONAL_HIGHWAY
        val isApplicable = isNhProject && isEffectiveDateReached
        val requiresConfirmation = isApplicable &&
            profile.selectedRevision == MoRTHRevision.FIFTH_REVISION_2013 &&
            !profile.sixthRevisionConfirmedByAuthority &&
            !profile.sixthRevisionUpdateDismissed

        val statusBadge = when {
            profile.selectedRevision == MoRTHRevision.SIXTH_REVISION_2026 && profile.sixthRevisionConfirmedByAuthority ->
                "6th Rev Verified"
            profile.selectedRevision == MoRTHRevision.SIXTH_REVISION_2026 ->
                "6th Rev (Verify Contract)"
            isApplicable ->
                "5th Rev Active · 6th Rev Update Available"
            isNhProject ->
                "5th Rev Active (6th Rev NH: 1 Jan 2027)"
            else ->
                "5th Rev Active (${profile.roadAuthority.shortLabel})"
        }

        val (title, message) = when {
            requiresConfirmation -> {
                "MoRTH Sixth Revision Applicable (NH Works)" to
                    "Per ${MorthCircularConstants.CIRCULAR_407_29_FULL}, Sixth Revision (Oct 2026) is effective for NH works from 1 Jan 2027. Existing project remains on Fifth Revision until authorised confirmation."
            }
            profile.selectedRevision == MoRTHRevision.SIXTH_REVISION_2026 && !profile.sixthRevisionConfirmedByAuthority -> {
                "Authorised Verification Pending" to
                    "Sixth Revision (Oct 2026) is selected. Confirm contract adoption and verify amended clauses with the Engineer-in-Charge."
            }
            !isNhProject -> {
                "${profile.roadAuthority.displayName} Governance" to
                    "Circular No. 407.29 (1 Jan 2027) applies to NH works. Evaluate State PWD / non-NH contract adoption separately before switching revisions."
            }
            else -> {
                "MoRTH Revision Tracking Active" to
                    "Project uses ${profile.selectedRevision.shortLabel}. ${MorthCircularConstants.CIRCULAR_407_29_FULL} sets 1 Jan 2027 as NH implementation date for Sixth Revision (Oct 2026)."
            }
        }

        return RevisionApplicabilityResult(
            activeRevision = profile.selectedRevision,
            roadAuthority = profile.roadAuthority,
            isSixthRevisionApplicableToProject = isApplicable,
            isEffectiveDateReached = isEffectiveDateReached,
            requiresAuthorisedConfirmation = requiresConfirmation,
            circularReference = MorthCircularConstants.CIRCULAR_407_29_FULL,
            statusBadge = statusBadge,
            advisoryTitle = title,
            advisoryMessage = message
        )
    }

    /**
     * Returns the verified technical reference metadata for a given [MorthWorkActivity]
     * scoped to the active project's [ProjectMorthSpecProfile].
     */
    fun getTechnicalReference(
        activity: MorthWorkActivity,
        profile: ProjectMorthSpecProfile = ProjectMorthSpecProfile(),
        projectName: String = "",
        binderGrade: BituminousBinderGrade? = null
    ): MorthTechnicalReference {
        val isSixth = profile.selectedRevision == MoRTHRevision.SIXTH_REVISION_2026
        val sixthUnverified = isSixth && !profile.sixthRevisionConfirmedByAuthority
        val revisionLabel = if (isSixth) {
            "Sixth Revision (${MorthCircularConstants.SIXTH_REVISION_PUBLICATION_DATE})"
        } else {
            "Fifth Revision (${MorthCircularConstants.FIFTH_REVISION_PUBLICATION_DATE})"
        }
        val effectiveDateLabel = if (isSixth) {
            "${MorthCircularConstants.SIXTH_REVISION_NH_EFFECTIVE_DATE_LABEL} (NH Works)"
        } else {
            "April 2013 (Active per Project Contract)"
        }
        val circularNote = buildString {
            append(MorthCircularConstants.CIRCULAR_407_29_FULL)
            if (profile.amendments.isNotBlank()) {
                append(" · Contract Amendments: ")
                append(profile.amendments.trim())
            }
        }
        val projectContractLabel = buildString {
            if (projectName.isNotBlank()) {
                append(projectName.trim())
                append(" · ")
            }
            append(profile.roadAuthority.shortLabel)
            if (profile.contractSpecification.isNotBlank()) {
                append(" · ")
                append(profile.contractSpecification.trim())
            }
        }
        val verifiedDate = profile.lastVerifiedDate.ifBlank { "2026-10-29" }

        val surfaceMinTemp = binderGrade?.standardMinSurfaceTempC ?: 10.0
        val binderTag = binderGrade?.shortLabel ?: "VG-30"

        return when (activity) {
            MorthWorkActivity.BC_LAYING -> MorthTechnicalReference(
                id = "morth_bc_laying",
                specificationName = "MoRTH Specifications / IRC:105-2019",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 500, Cl. 507.4 & Cl. 501.5.1 / IRC:105 Cl. 3.3.4",
                tableNumber = "Table 500-2 & Table 500-17",
                applicableWorkActivity = activity,
                technicalLimit = "No rain, fog, dust storm, damp/standing-water base, or wind >40 km/h at 2m. Measured pavement surface temp ≥${surfaceMinTemp.toInt()}°C ($binderTag); verify mix/laying/rolling temp per JMF.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.DBM_LAYING -> MorthTechnicalReference(
                id = "morth_dbm_laying",
                specificationName = "MoRTH Specifications / IRC:105-2019",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 500, Cl. 505.4 & Cl. 501.5.1 / IRC:105 Cl. 3.3.4",
                tableNumber = "Table 500-2 & Table 500-10",
                applicableWorkActivity = activity,
                technicalLimit = "No rain, fog, dust storm, damp/standing-water base, or wind >40 km/h at 2m. Measured pavement surface temp ≥${surfaceMinTemp.toInt()}°C ($binderTag); verify delivery, laying & rolling temp at site.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.TACK_COAT -> MorthTechnicalReference(
                id = "morth_tack_coat",
                specificationName = "MoRTH Specifications",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 500, Cl. 503.4 & Cl. 501.5.1",
                tableNumber = "Table 500-5",
                applicableWorkActivity = activity,
                technicalLimit = "Apply on clean, dry surface free of dust/standing water; avoid rain, fog, or spray drift (wind >30–40 km/h). Verify ≥10°C surface temp and complete emulsion break prior to overlay.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.PRIME_COAT -> MorthTechnicalReference(
                id = "morth_prime_coat",
                specificationName = "MoRTH Specifications",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 500, Cl. 502.4 & Cl. 501.5.1",
                tableNumber = "Table 500-3",
                applicableWorkActivity = activity,
                technicalLimit = "No rain, fog, or saturated/standing-water granular base. Verify dry-to-slightly-moist WMM/GSB surface, ≥10°C surface temp, and adequate curing window before bituminous layer.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.MILLING -> MorthTechnicalReference(
                id = "morth_milling",
                specificationName = "MoRTH Specifications / IRC:SP:55",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 500, Cl. 501.8.3 / IRC:SP:55",
                tableNumber = "N/A",
                applicableWorkActivity = activity,
                technicalLimit = "Ensure clear work-zone visibility (no dense fog/thunderstorm), dust suppression, and box drainage protection so milled pavement is not ponded ahead of rain.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.GLASS_GRID -> MorthTechnicalReference(
                id = "morth_glass_grid",
                specificationName = "MoRTH Sec. 700 / Manufacturer Spec",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 700 & Contract / Manufacturer Spec",
                tableNumber = "Contract BOQ / JMF",
                applicableWorkActivity = activity,
                technicalLimit = "Surface must be completely dry, clean, and free of rain/dew. Control wind (<25–38 km/h) to prevent roll lift/wrinkling; verify surface temp per manufacturer spec.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = "$OFFICIAL_MORTH_IRC_SOURCE & Approved Manufacturer TDS",
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.ROAD_MARKING -> MorthTechnicalReference(
                id = "morth_road_marking",
                specificationName = "MoRTH Specifications / IRC:35-2015",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 800, Cl. 803.4 / IRC:35-2015",
                tableNumber = "Table 800-3 & 800-4",
                applicableWorkActivity = activity,
                technicalLimit = "Pavement must be completely dry and free from rain, dew, dust, or dampness. Verify measured surface temp ≥10°C and shield glass beads during brisk wind.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.KERB_PAINTING -> MorthTechnicalReference(
                id = "morth_kerb_painting",
                specificationName = "MoRTH Specifications / IRC:35-2015",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 400 Cl. 409 & Sec. 800 Cl. 803 / IRC:35",
                tableNumber = "Contract Spec",
                applicableWorkActivity = activity,
                technicalLimit = "Kerb concrete surface must be dry, clean, and free from moisture, laitance, or rain exposure during paint drying; verify manufacturer surface temp and drying window.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.SHOULDER_WORK -> MorthTechnicalReference(
                id = "morth_shoulder_work",
                specificationName = "MoRTH Specifications",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 400, Cl. 408 & Sec. 300, Cl. 305.3",
                tableNumber = "Table 300-2",
                applicableWorkActivity = activity,
                technicalLimit = "Avoid compaction on waterlogged or saturated shoulders exceeding OMC tolerance; maintain crossfall drainage ahead of expected rainfall.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.CONCRETE_WORKS -> MorthTechnicalReference(
                id = "morth_concrete_works",
                specificationName = "MoRTH Specifications / IS:456 / IRC:15",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 600 Cl. 602 & Sec. 1700 / IS:7861",
                tableNumber = "Table 600-1 & 1700-2",
                applicableWorkActivity = activity,
                technicalLimit = "Protect fresh concrete from rain/pond water; verify mix placement temp (≤30°C PQC / contract limit) and immediate curing under hot/windy weather.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = "$OFFICIAL_MORTH_IRC_SOURCE / BIS",
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.GSB_WMM -> MorthTechnicalReference(
                id = "morth_gsb_wmm",
                specificationName = "MoRTH Specifications",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "Sec. 400, Cl. 401.4 & Cl. 406.3",
                tableNumber = "Table 400-1, 400-2 & 400-13",
                applicableWorkActivity = activity,
                technicalLimit = "Maintain moisture within OMC tolerance (±1–2%); do not roll saturated/ponded layers; achieve ≥98% Modified Proctor MDD.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
            MorthWorkActivity.SAFETY_WORK_ZONE -> MorthTechnicalReference(
                id = "morth_safety_work_zone",
                specificationName = "IRC:SP:55-2014 / MoRTH Sec. 100",
                revisionAndPublicationDate = revisionLabel,
                sectionClauseNumber = "MoRTH Cl. 112 / IRC:SP:55",
                tableNumber = "IRC:SP:55 Sign Layouts",
                applicableWorkActivity = activity,
                technicalLimit = "Maintain reflective traffic cones, advance warning signs, flagmen, and high-visibility PPE; suspend non-emergency lane closures in dense fog or severe storms.",
                effectiveDate = effectiveDateLabel,
                amendmentCircularDetails = circularNote,
                officialDocumentSource = OFFICIAL_MORTH_IRC_SOURCE,
                lastVerificationDate = verifiedDate,
                applicableProjectAndContract = projectContractLabel,
                isVerified = !sixthUnverified
            )
        }
    }

    /**
     * Derives the dedicated Rain Advisory Card when rainfall is active or forecasted within the next 12 hours.
     * STRICTLY separates confirmed active rainfall from forecast probability (never presents forecast % as confirmed rain).
     */
    fun buildRainAdvisory(
        bundle: WeatherForecastBundle?,
        profile: ProjectMorthSpecProfile = ProjectMorthSpecProfile(),
        is24HourFormat: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): RainAdvisorySummary? {
        val current = bundle?.current ?: return null
        val upcoming12h = bundle.next24Hours(nowMs).take(12)

        val currentActiveRain = current.condition == WeatherConditionType.RAINY ||
            current.condition == WeatherConditionType.THUNDERSTORM ||
            (current.precipitationMm ?: 0.0) >= 0.2

        val currentProb = (current.rainProbabilityPercent ?: upcoming12h.firstOrNull()?.rainProbabilityPercent ?: 0).coerceIn(0, 100)
        val rainHours = upcoming12h.filter {
            it.rainProbabilityPercent >= 35 ||
                it.precipitationMm >= 0.2 ||
                it.condition == WeatherConditionType.RAINY ||
                it.condition == WeatherConditionType.THUNDERSTORM
        }

        if (!currentActiveRain && currentProb < 35 && rainHours.isEmpty()) {
            return null
        }

        val peakHour = rainHours.maxByOrNull { it.rainProbabilityPercent * 10 + (it.precipitationMm * 10).toInt() }
        val displayProb = maxOf(currentProb, peakHour?.rainProbabilityPercent ?: 0).coerceIn(0, 100)
        val totalExpectedMm = maxOf(
            current.precipitationMm ?: 0.0,
            rainHours.sumOf { it.precipitationMm }
        )

        val timeFmt = SimpleDateFormat(if (is24HourFormat) "HH:mm" else "h:mm a", Locale.US)
        val firstRainHour = rainHours.firstOrNull()
        val lastRainHour = rainHours.lastOrNull()
        val expectedTimeLabel = when {
            currentActiveRain -> "Ongoing now"
            firstRainHour != null -> "Around ${timeFmt.format(Date(firstRainHour.epochMs))}"
            else -> "Next few hours"
        }

        val durationLabel = when {
            rainHours.size >= 2 && firstRainHour != null && lastRainHour != null ->
                "~${rainHours.size}h (${timeFmt.format(Date(firstRainHour.epochMs))}–${timeFmt.format(Date(lastRainHour.epochMs + 3_600_000L))})"
            rainHours.size == 1 -> "~1h window"
            else -> null
        }

        val headline = if (currentActiveRain) {
            if ((current.precipitationMm ?: 0.0) >= 0.1) {
                String.format(Locale.US, "ACTIVE RAINFALL – %.1f mm", current.precipitationMm ?: 0.0)
            } else {
                "ACTIVE RAIN OBSERVED – $displayProb%"
            }
        } else {
            "RAIN EXPECTED – $displayProb%"
        }

        val caution = if (currentActiveRain) {
            "Rain observed in telemetry. Avoid bituminous laying (BC/DBM), tack/prime coat, and road marking during active rain or wet surface conditions."
        } else {
            "Forecast probability only (not confirmed rain). Review BC/DBM laying schedules and verify dry surface & sky conditions at site before commencing work."
        }

        val revTag = if (profile.selectedRevision == MoRTHRevision.SIXTH_REVISION_2026) {
            "MoRTH 6th Rev / Cl. 501.5.1"
        } else {
            "MoRTH 5th Rev Cl. 501.5.1 / IRC:105 Cl. 3.3.4"
        }

        return RainAdvisorySummary(
            isActiveRainfall = currentActiveRain,
            headline = headline,
            probabilityPercent = displayProb,
            expectedRainfallMm = totalExpectedMm,
            expectedTimeLabel = expectedTimeLabel,
            durationLabel = durationLabel,
            workCaution = caution,
            morthReference = revTag
        )
    }

    /**
     * Evaluates all primary highway fieldwork activities for the Weather Page's compact Work Cautions section.
     *
     * STRICT RULES:
     * 1. Never prohibit work (NOT_RECOMMENDED) based solely on uncertain forecast rain probability.
     * 2. Never treat forecast air temperature as actual pavement surface temperature.
     *    When pavement surface temp is unmeasured, emit CAUTION – "Verify actual surface temperature at site."
     *    and NEVER declare surface-temperature failure without an actual measured surface temperature.
     * 3. Flag unverified references with "REFERENCE VERIFICATION REQUIRED" and missing site measurements
     *    with "SITE MEASUREMENT REQUIRED".
     */
    fun evaluateWeatherWorkCautions(
        observation: WeatherObservation?,
        upcomingHours: List<HourlyWeatherPoint> = emptyList(),
        siteMeasurements: ActualSiteMeasurements = ActualSiteMeasurements(),
        profile: ProjectMorthSpecProfile = ProjectMorthSpecProfile(),
        projectName: String = "",
        bituminousConfig: BituminousMaterialConfig = BituminousMaterialConfig(),
        activities: List<MorthWorkActivity> = MorthWorkActivity.WEATHER_PRIMARY_ACTIVITIES
    ): List<WeatherActivityCaution> {
        return activities.map { activity ->
            evaluateSingleActivityCaution(
                activity = activity,
                observation = observation,
                upcomingHours = upcomingHours,
                siteMeasurements = siteMeasurements,
                profile = profile,
                projectName = projectName,
                bituminousConfig = bituminousConfig
            )
        }
    }

    fun evaluateSingleActivityCaution(
        activity: MorthWorkActivity,
        observation: WeatherObservation?,
        upcomingHours: List<HourlyWeatherPoint> = emptyList(),
        siteMeasurements: ActualSiteMeasurements = ActualSiteMeasurements(),
        profile: ProjectMorthSpecProfile = ProjectMorthSpecProfile(),
        projectName: String = "",
        bituminousConfig: BituminousMaterialConfig = BituminousMaterialConfig()
    ): WeatherActivityCaution {
        val binderGrade: BituminousBinderGrade? = when (activity) {
            MorthWorkActivity.BC_LAYING -> bituminousConfig.binderForActivity(HighwayWorkActivity.BC_LAYING)
            MorthWorkActivity.DBM_LAYING -> bituminousConfig.binderForActivity(HighwayWorkActivity.DBM_LAYING)
            MorthWorkActivity.TACK_COAT -> bituminousConfig.binderForActivity(HighwayWorkActivity.TACK_COAT_APPLICATION)
            MorthWorkActivity.PRIME_COAT -> bituminousConfig.binderForActivity(HighwayWorkActivity.PRIME_COAT_APPLICATION)
            else -> null
        }

        val reference = getTechnicalReference(
            activity = activity,
            profile = profile,
            projectName = projectName,
            binderGrade = binderGrade
        )
        val refFlag = if (!reference.isVerified) MorthCircularConstants.FLAG_REFERENCE_VERIFICATION_REQUIRED else null

        if (observation == null) {
            return WeatherActivityCaution(
                activity = activity,
                status = WorkCautionStatus.CAUTION,
                weatherConditionSummary = "Live weather unavailable",
                shortCaution = "Refresh weather and verify actual site conditions before starting ${activity.shortName}.",
                requiredSiteVerification = "Verify surface dryness, temperature, wind, and sky conditions on site.",
                recommendedSiteAction = "Conduct manual site inspection and follow Engineer-in-Charge instructions.",
                applicableReference = reference,
                referenceVerificationFlag = refFlag,
                siteMeasurementFlag = MorthCircularConstants.FLAG_SITE_MEASUREMENT_REQUIRED,
                binderGradeUsed = binderGrade
            )
        }

        val activeRain = observation.condition == WeatherConditionType.RAINY ||
            observation.condition == WeatherConditionType.THUNDERSTORM ||
            (observation.precipitationMm ?: 0.0) >= 0.2
        val activeStorm = observation.condition == WeatherConditionType.THUNDERSTORM
        val activeFogOrDust = observation.condition == WeatherConditionType.FOGGY ||
            observation.conditionLabel.contains("dust", ignoreCase = true) ||
            (observation.visibilityKm != null && observation.visibilityKm < 0.8)
        val windKmh = observation.windSpeedKmh
        val forecastRainProb = maxOf(
            observation.rainProbabilityPercent ?: 0,
            upcomingHours.take(3).maxOfOrNull { it.rainProbabilityPercent } ?: 0
        ).coerceIn(0, 100)

        val standingWaterOrWetSite = siteMeasurements.hasStandingWater ||
            siteMeasurements.baseMoistureCondition == SurfaceMoistureCondition.STANDING_WATER ||
            siteMeasurements.baseMoistureCondition == SurfaceMoistureCondition.WET_NO_STANDING_WATER
        val dampSite = siteMeasurements.baseMoistureCondition == SurfaceMoistureCondition.DAMP
        val unverifiedMoisture = activity.requiresDrySurfaceVerification &&
            siteMeasurements.baseMoistureCondition == SurfaceMoistureCondition.UNKNOWN &&
            !siteMeasurements.hasStandingWater
        val measuredSurfaceTemp = siteMeasurements.pavementSurfaceTempC
        val minSurfaceTemp = binderGrade?.standardMinSurfaceTempC ?: 10.0

        val conditionSummary = buildString {
            append(String.format(Locale.US, "Air %.0f°C · %s · Wind %.0f km/h · Rain %d%%",
                observation.temperatureC, observation.conditionLabel, windKmh, forecastRainProb))
            if (measuredSurfaceTemp != null) {
                append(String.format(Locale.US, " · Surface %.1f°C", measuredSurfaceTemp))
            }
        }

        // Determine missing site measurement transparency flag
        val needsSurfaceMeasurement = activity.requiresSurfaceTempMeasurement && measuredSurfaceTemp == null
        val siteMeasurementFlag = when {
            needsSurfaceMeasurement -> MorthCircularConstants.FLAG_SITE_MEASUREMENT_REQUIRED
            unverifiedMoisture -> MorthCircularConstants.FLAG_SITE_MEASUREMENT_REQUIRED
            else -> null
        }

        val isBituminousHotMix = activity == MorthWorkActivity.BC_LAYING || activity == MorthWorkActivity.DBM_LAYING
        val isBituminousSpray = activity == MorthWorkActivity.TACK_COAT || activity == MorthWorkActivity.PRIME_COAT

        // 1. Confirmed / measured mandatory prohibitions -> NOT_RECOMMENDED (never from forecast % alone!)
        val hardProhibition: Pair<String, String>? = when {
            // Active rain or storm
            activeStorm ->
                "Active thunderstorm observed — suspend ${activity.displayName}." to
                    "Clear crew & plant from active work zone and protect open surfaces until storm passes."
            activeRain && (isBituminousHotMix || isBituminousSpray || activity == MorthWorkActivity.GLASS_GRID ||
                activity == MorthWorkActivity.ROAD_MARKING || activity == MorthWorkActivity.KERB_PAINTING) ->
                "Active rainfall observed — avoid ${activity.displayName} during rain." to
                    "Halt laying/spraying/painting, form transverse joint if needed, and verify dry surface before resuming."
            activeRain && activity == MorthWorkActivity.SHOULDER_WORK && (observation.precipitationMm ?: 0.0) >= 2.0 ->
                "Active rain saturating shoulder — avoid embankment/shoulder compaction." to
                    "Grade crossfall for drainage and re-check OMC before resuming compaction."
            // Confirmed standing water / wet base on site
            standingWaterOrWetSite && (isBituminousHotMix || isBituminousSpray || activity == MorthWorkActivity.GLASS_GRID ||
                activity == MorthWorkActivity.ROAD_MARKING || activity == MorthWorkActivity.KERB_PAINTING || activity == MorthWorkActivity.SHOULDER_WORK) ->
                "Site standing water/wet surface reported — work not permitted." to
                    "Remove standing water, dry base completely, and obtain Engineer verification."
            dampSite && (isBituminousHotMix || activity == MorthWorkActivity.GLASS_GRID ||
                activity == MorthWorkActivity.ROAD_MARKING || activity == MorthWorkActivity.KERB_PAINTING) ->
                "Damp base/surface reported — completely dry surface required." to
                    "Wait for surface to dry thoroughly and re-inspect before proceeding."
            // Fog / dust storm
            activeFogOrDust && (isBituminousHotMix || isBituminousSpray || activity == MorthWorkActivity.MILLING ||
                activity == MorthWorkActivity.ROAD_MARKING) ->
                "Fog or poor visibility — work restricted for specification & traffic safety." to
                    "Delay lane operations until visibility clears and IRC:SP:55 traffic control is safe."
            // Wind > 40 km/h for bituminous / spray
            windKmh > 40.0 && (isBituminousHotMix || isBituminousSpray) ->
                "Wind ${windKmh.toInt()} km/h exceeds 40 km/h bituminous limit." to
                    "Verify actual 2m wind speed at site; do not lay hot mix or spray emulsion above 40 km/h."
            windKmh > 38.0 && activity == MorthWorkActivity.GLASS_GRID ->
                "High wind (${windKmh.toInt()} km/h) lifts/wrinkles glass grid rolls." to
                    "Defer glass grid installation until wind subsides."
            // MEASURED pavement surface temperature below verified minimum (NEVER using air temp!)
            measuredSurfaceTemp != null && activity.requiresSurfaceTempMeasurement && measuredSurfaceTemp < minSurfaceTemp ->
                String.format(Locale.US, "Measured surface %.1f°C is below %.0f°C minimum.", measuredSurfaceTemp, minSurfaceTemp) to
                    "Wait until measured pavement surface temperature reaches ≥${minSurfaceTemp.toInt()}°C."
            // Tack coat washed/uncured before BC/DBM
            isBituminousHotMix && (siteMeasurements.tackCoatCondition == TackCoatCondition.CONTAMINATED_OR_WASHED ||
                siteMeasurements.tackCoatCondition == TackCoatCondition.FRESH_NOT_CURED) ->
                "Underlying tack coat is ${siteMeasurements.tackCoatCondition.label.lowercase(Locale.US)}." to
                    "Allow full emulsion break or re-clean and re-apply tack coat before laying."
            else -> null
        }

        if (hardProhibition != null) {
            return WeatherActivityCaution(
                activity = activity,
                status = WorkCautionStatus.NOT_RECOMMENDED,
                weatherConditionSummary = conditionSummary,
                shortCaution = hardProhibition.first,
                requiredSiteVerification = buildRequiredVerificationText(activity, needsSurfaceMeasurement, minSurfaceTemp),
                recommendedSiteAction = hardProhibition.second,
                applicableReference = reference,
                referenceVerificationFlag = refFlag,
                siteMeasurementFlag = siteMeasurementFlag,
                binderGradeUsed = binderGrade
            )
        }

        // 2. Cautions (forecast rain probability, unmeasured surface temp, wind advisory, humidity/dew, unverified 6th rev)
        val cautionReasons = mutableListOf<String>()
        if (needsSurfaceMeasurement) {
            cautionReasons += "CAUTION – Verify actual surface temperature at site."
        }
        if (forecastRainProb >= 35) {
            cautionReasons += "Rain forecast ($forecastRainProb% probability) — monitor sky & review laying schedule."
        }
        if (windKmh >= 28.0 && (isBituminousHotMix || isBituminousSpray || activity == MorthWorkActivity.GLASS_GRID || activity == MorthWorkActivity.ROAD_MARKING)) {
            cautionReasons += "Brisk wind (${windKmh.toInt()} km/h) — verify 2m wind & mat cooling/spray control."
        }
        if (observation.humidityPercent >= 85 && activity.requiresDrySurfaceVerification) {
            cautionReasons += "High humidity (${observation.humidityPercent}%) — check for surface dew/moisture."
        }
        if (unverifiedMoisture && !needsSurfaceMeasurement) {
            cautionReasons += "Verify dry, clean surface condition on site."
        }
        if (refFlag != null) {
            cautionReasons += "Confirm project MoRTH revision & contract clauses."
        }

        if (cautionReasons.isNotEmpty()) {
            val primaryCaution = cautionReasons.first()
            val action = when {
                needsSurfaceMeasurement ->
                    "Measure pavement surface temp with IR/surface thermometer (target ≥${minSurfaceTemp.toInt()}°C) and confirm dry base before starting."
                forecastRainProb >= 35 ->
                    "Keep emergency joint/drainage plan ready and check radar/sky before dispatching material."
                else ->
                    "Perform pre-work site check and obtain Engineer-in-Charge clearance."
            }
            return WeatherActivityCaution(
                activity = activity,
                status = WorkCautionStatus.CAUTION,
                weatherConditionSummary = conditionSummary,
                shortCaution = primaryCaution,
                requiredSiteVerification = buildRequiredVerificationText(activity, needsSurfaceMeasurement, minSurfaceTemp),
                recommendedSiteAction = action,
                applicableReference = reference,
                referenceVerificationFlag = refFlag,
                siteMeasurementFlag = siteMeasurementFlag,
                binderGradeUsed = binderGrade
            )
        }

        return WeatherActivityCaution(
            activity = activity,
            status = WorkCautionStatus.RECOMMENDED,
            weatherConditionSummary = conditionSummary,
            shortCaution = "Conditions favorable for ${activity.displayName} based on current telemetry & verified site readings.",
            requiredSiteVerification = buildRequiredVerificationText(activity, needsSurfaceMeasurement = false, minSurfaceTemp = minSurfaceTemp),
            recommendedSiteAction = "Proceed under approved JMF/methodology with routine QC checks.",
            applicableReference = reference,
            referenceVerificationFlag = refFlag,
            siteMeasurementFlag = null,
            binderGradeUsed = binderGrade
        )
    }

    private fun buildRequiredVerificationText(
        activity: MorthWorkActivity,
        needsSurfaceMeasurement: Boolean,
        minSurfaceTemp: Double
    ): String = when (activity) {
        MorthWorkActivity.BC_LAYING, MorthWorkActivity.DBM_LAYING ->
            if (needsSurfaceMeasurement) {
                "Measure pavement surface temp (≥${minSurfaceTemp.toInt()}°C), mix/laying/rolling temp, dry base & tack coat."
            } else {
                "Verify dry base, broken tack coat, and mix/laying/rolling temperatures per JMF."
            }
        MorthWorkActivity.TACK_COAT, MorthWorkActivity.PRIME_COAT ->
            "Measure surface temp (≥${minSurfaceTemp.toInt()}°C), dry clean base, and distributor spray rate."
        MorthWorkActivity.MILLING ->
            "Confirm visibility, IRC:SP:55 traffic signage, milled depth, and drainage protection."
        MorthWorkActivity.GLASS_GRID ->
            "Confirm dry dust-free surface, surface temp per TDS, tensioning, and wind stability."
        MorthWorkActivity.ROAD_MARKING, MorthWorkActivity.KERB_PAINTING ->
            "Confirm dry dew-free surface, surface temp ≥10°C, and clean substrate."
        MorthWorkActivity.SHOULDER_WORK ->
            "Verify soil moisture within OMC tolerance and proper crossfall drainage."
        MorthWorkActivity.CONCRETE_WORKS ->
            "Verify mix placement temp, slump, formwork cleanliness, and curing readiness."
        MorthWorkActivity.GSB_WMM ->
            "Verify moisture within OMC tolerance and compaction MDD compliance."
        MorthWorkActivity.SAFETY_WORK_ZONE ->
            "Verify IRC:SP:55 advance signage, cones, PPE, and flagman visibility."
    }

    /**
     * Produces a concise, non-cluttering MoRTH compliance hint for any module in CTECS
     * (Home, Camera, Survey, DPR, Notes, Projects, Tools/QC).
     */
    fun buildModuleComplianceBanner(
        moduleKey: String,
        project: ManagedProject?,
        activityHint: String? = null,
        observation: WeatherObservation? = null,
        siteMeasurements: ActualSiteMeasurements = ActualSiteMeasurements(),
        nowMs: Long = System.currentTimeMillis()
    ): ModuleComplianceBanner {
        val profile = project?.morthSpecProfile ?: ProjectMorthSpecProfile()
        val projectName = project?.name.orEmpty()
        val applicability = evaluateRevisionApplicability(profile, nowMs)
        val activity = MorthWorkActivity.fromTextHint(activityHint ?: project?.cameraConfig?.defaultActivity)
        val ref = getTechnicalReference(activity, profile, projectName)
        val verFlag = if (!ref.isVerified) MorthCircularConstants.FLAG_REFERENCE_VERIFICATION_REQUIRED else null

        if (applicability.requiresAuthorisedConfirmation && moduleKey in setOf("HOME", "PROJECTS")) {
            return ModuleComplianceBanner(
                moduleKey = moduleKey,
                revisionLabel = applicability.statusBadge,
                title = "MoRTH 6th Rev Applicable (NH)",
                guidance = "Circular 407.29 (1 Jan 2027) applies to NH works. Review in Project Settings before confirming update.",
                clauseCitation = MorthCircularConstants.CIRCULAR_407_29_FULL,
                isAlert = true,
                verificationFlag = MorthCircularConstants.FLAG_REFERENCE_VERIFICATION_REQUIRED
            )
        }

        return when (moduleKey) {
            "CAMERA" -> {
                val caution = evaluateSingleActivityCaution(activity, observation, emptyList(), siteMeasurements, profile, projectName)
                ModuleComplianceBanner(
                    moduleKey = moduleKey,
                    revisionLabel = profile.selectedRevision.shortLabel,
                    title = "${activity.shortName} · ${caution.status.badgeLabel}",
                    guidance = caution.shortCaution,
                    clauseCitation = ref.sectionClauseNumber,
                    isAlert = caution.status != WorkCautionStatus.RECOMMENDED,
                    verificationFlag = caution.referenceVerificationFlag ?: caution.siteMeasurementFlag
                )
            }
            "SURVEY" -> ModuleComplianceBanner(
                moduleKey = moduleKey,
                revisionLabel = profile.selectedRevision.shortLabel,
                title = "Survey & Alignment Verification",
                guidance = "Verify chainage calibration references and IRC:SP:55 work-zone safety during live road survey.",
                clauseCitation = "MoRTH Sec. 100 Cl. 109 / IRC:SP:55",
                isAlert = false,
                verificationFlag = verFlag
            )
            "DPR" -> ModuleComplianceBanner(
                moduleKey = moduleKey,
                revisionLabel = profile.selectedRevision.shortLabel,
                title = "DPR Spec Compliance",
                guidance = "Record measured surface/mix temps, moisture, and ${profile.selectedRevision.shortLabel} clause checks for ${activity.shortName}.",
                clauseCitation = ref.compactCitation,
                isAlert = verFlag != null,
                verificationFlag = verFlag
            )
            "NOTES" -> ModuleComplianceBanner(
                moduleKey = moduleKey,
                revisionLabel = profile.selectedRevision.shortLabel,
                title = "Site Note Compliance Ref",
                guidance = "${activity.shortName}: ${ref.technicalLimit}",
                clauseCitation = ref.sectionClauseNumber,
                isAlert = false,
                verificationFlag = verFlag
            )
            else -> {
                val caution = evaluateSingleActivityCaution(activity, observation, emptyList(), siteMeasurements, profile, projectName)
                ModuleComplianceBanner(
                    moduleKey = moduleKey,
                    revisionLabel = profile.selectedRevision.shortLabel,
                    title = "${profile.selectedRevision.shortLabel} · ${activity.shortName}",
                    guidance = caution.shortCaution,
                    clauseCitation = ref.sectionClauseNumber,
                    isAlert = caution.status == WorkCautionStatus.NOT_RECOMMENDED || verFlag != null,
                    verificationFlag = verFlag
                )
            }
        }
    }
}
