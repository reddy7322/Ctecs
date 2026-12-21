package com.example.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Categorized project document or external reference link (drawings, DPR, QC, contract, etc.).
 */
data class ProjectRelatedLink(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val category: String = "Documents",
    val description: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("url", url)
        put("category", category)
        put("description", description)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        val CATEGORY_PRESETS = listOf(
            "Drawings",
            "DPR",
            "Quality Control",
            "Site Instructions",
            "Contract",
            "Documents",
            "Other"
        )

        fun fromJson(obj: JSONObject): ProjectRelatedLink? {
            val title = obj.optString("title", "").trim()
            val url = obj.optString("url", "").trim()
            if (title.isEmpty() && url.isEmpty()) return null
            return ProjectRelatedLink(
                id = obj.optString("id", UUID.randomUUID().toString()).ifBlank { UUID.randomUUID().toString() },
                title = title.ifBlank { url },
                url = url,
                category = obj.optString("category", "Documents").ifBlank { "Documents" },
                description = obj.optString("description", ""),
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
            )
        }
    }
}

/**
 * Project-associated route definition and history entry linked to a KMZ/KML alignment.
 */
data class ProjectRouteRecord(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    val name: String,
    val startPointName: String = "",
    val endPointName: String = "",
    val startChainage: String = "",
    val endChainage: String = "",
    val associatedKmzRouteId: String? = null,
    val selectedAlignmentId: String? = null,
    val direction: String = "Increasing",
    val notes: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("projectId", projectId)
        put("name", name)
        put("startPointName", startPointName)
        put("endPointName", endPointName)
        put("startChainage", startChainage)
        put("endChainage", endChainage)
        put("associatedKmzRouteId", associatedKmzRouteId ?: "")
        put("selectedAlignmentId", selectedAlignmentId ?: "")
        put("direction", direction)
        put("notes", notes)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        val DIRECTION_PRESETS = listOf("Increasing", "Decreasing", "Both")

        fun fromJson(obj: JSONObject, fallbackProjectId: String): ProjectRouteRecord? {
            val name = obj.optString("name", "").trim()
            if (name.isEmpty()) return null
            return ProjectRouteRecord(
                id = obj.optString("id", UUID.randomUUID().toString()).ifBlank { UUID.randomUUID().toString() },
                projectId = obj.optString("projectId", fallbackProjectId).ifBlank { fallbackProjectId },
                name = name,
                startPointName = obj.optString("startPointName", ""),
                endPointName = obj.optString("endPointName", ""),
                startChainage = obj.optString("startChainage", ""),
                endChainage = obj.optString("endChainage", ""),
                associatedKmzRouteId = obj.optString("associatedKmzRouteId", "").ifBlank { null },
                selectedAlignmentId = obj.optString("selectedAlignmentId", "").ifBlank { null },
                direction = obj.optString("direction", "Increasing").ifBlank { "Increasing" },
                notes = obj.optString("notes", ""),
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
            )
        }
    }
}

/**
 * Project-specific GPS, alignment matching, and LHS/RHS direction configuration.
 */
data class ProjectGpsDirectionConfig(
    val gpsAccuracyThresholdMeters: Float = 15f,
    val routeMatchingRadiusMeters: Double = 100.0,
    val directionControlMode: DirectionControlMode = DirectionControlMode.AUTO,
    val manualSide: String = "RHS",
    val alignmentDirectionConvention: AlignmentDirectionConvention = AlignmentDirectionConvention.AUTO_FROM_ALIGNMENT,
    val lhsLateralOffsetMetres: Double = 0.0,
    val rhsLateralOffsetMetres: Double = 0.0,
    val preferredMapLayer: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("gpsAccuracyThresholdMeters", gpsAccuracyThresholdMeters.toDouble())
        put("routeMatchingRadiusMeters", routeMatchingRadiusMeters)
        put("directionControlMode", directionControlMode.name)
        put("manualSide", manualSide)
        put("alignmentDirectionConvention", alignmentDirectionConvention.name)
        put("lhsLateralOffsetMetres", lhsLateralOffsetMetres)
        put("rhsLateralOffsetMetres", rhsLateralOffsetMetres)
        put("preferredMapLayer", preferredMapLayer)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ProjectGpsDirectionConfig {
            if (obj == null) return ProjectGpsDirectionConfig()
            val mode = runCatching {
                DirectionControlMode.valueOf(obj.optString("directionControlMode", DirectionControlMode.AUTO.name))
            }.getOrDefault(DirectionControlMode.AUTO)
            val conv = runCatching {
                AlignmentDirectionConvention.valueOf(
                    obj.optString("alignmentDirectionConvention", AlignmentDirectionConvention.AUTO_FROM_ALIGNMENT.name)
                )
            }.getOrDefault(AlignmentDirectionConvention.AUTO_FROM_ALIGNMENT)
            val rawLayer = obj.optString("preferredMapLayer", "").trim().lowercase()
            val cleanLayer = when (rawLayer) {
                "satellite", "standard" -> rawLayer
                else -> ""
            }
            return ProjectGpsDirectionConfig(
                gpsAccuracyThresholdMeters = obj.optDouble("gpsAccuracyThresholdMeters", 15.0).toFloat().coerceIn(5f, 50f),
                routeMatchingRadiusMeters = obj.optDouble("routeMatchingRadiusMeters", 100.0).coerceIn(20.0, 300.0),
                directionControlMode = mode,
                manualSide = obj.optString("manualSide", "RHS").ifBlank { "RHS" },
                alignmentDirectionConvention = conv,
                lhsLateralOffsetMetres = obj.optDouble("lhsLateralOffsetMetres", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 60.0) ?: 0.0,
                rhsLateralOffsetMetres = obj.optDouble("rhsLateralOffsetMetres", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 60.0) ?: 0.0,
                preferredMapLayer = cleanLayer
            )
        }
    }
}

/**
 * Project-specific Camera stamping and field tagging configuration.
 */
data class ProjectCameraConfig(
    val showProjectInfo: Boolean = true,
    val showChainage: Boolean = true,
    val showTimestampProjectId: Boolean = true,
    val showTimestampWorkType: Boolean = true,
    val showTimestampStretchName: Boolean = false,
    val showTimestampNatureOfWork: Boolean = false,
    val defaultRoadSide: String = "NONE",
    val defaultLane: String = "NONE",
    val defaultWorkType: String = "",
    val defaultActivity: String = "NONE",
    val defaultSubActivity: String = "",
    val customDescription: String = "",
    val separator: String = "||"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("showProjectInfo", showProjectInfo)
        put("showChainage", showChainage)
        put("showTimestampProjectId", showTimestampProjectId)
        put("showTimestampWorkType", showTimestampWorkType)
        put("showTimestampStretchName", showTimestampStretchName)
        put("showTimestampNatureOfWork", showTimestampNatureOfWork)
        put("defaultRoadSide", defaultRoadSide)
        put("defaultLane", defaultLane)
        put("defaultWorkType", defaultWorkType)
        put("defaultActivity", defaultActivity)
        put("defaultSubActivity", defaultSubActivity)
        put("customDescription", customDescription)
        put("separator", separator)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ProjectCameraConfig {
            if (obj == null) return ProjectCameraConfig()
            return ProjectCameraConfig(
                showProjectInfo = obj.optBoolean("showProjectInfo", true),
                showChainage = obj.optBoolean("showChainage", true),
                showTimestampProjectId = obj.optBoolean("showTimestampProjectId", true),
                showTimestampWorkType = obj.optBoolean("showTimestampWorkType", true),
                showTimestampStretchName = obj.optBoolean("showTimestampStretchName", false),
                showTimestampNatureOfWork = obj.optBoolean("showTimestampNatureOfWork", false),
                defaultRoadSide = obj.optString("defaultRoadSide", "NONE").ifBlank { "NONE" },
                defaultLane = obj.optString("defaultLane", "NONE").ifBlank { "NONE" },
                defaultWorkType = obj.optString("defaultWorkType", ""),
                defaultActivity = obj.optString("defaultActivity", "NONE").ifBlank { "NONE" },
                defaultSubActivity = obj.optString("defaultSubActivity", ""),
                customDescription = obj.optString("customDescription", ""),
                separator = obj.optString("separator", "||").ifBlank { "||" }
            )
        }
    }
}

/**
 * Project-specific Survey and Daily Project Report (DPR) configuration.
 */
data class ProjectSurveyDprConfig(
    val defaultSurveyDirection: String = "INCREASING",
    val defaultSurveyLane: String = "FAST",
    val confirmationIntervalMetres: Long = 2000L,
    val dprPreparedBy: String = "",
    val dprVerifiedBy: String = "",
    val dprDefaultRemarks: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("defaultSurveyDirection", defaultSurveyDirection)
        put("defaultSurveyLane", defaultSurveyLane)
        put("confirmationIntervalMetres", confirmationIntervalMetres)
        put("dprPreparedBy", dprPreparedBy)
        put("dprVerifiedBy", dprVerifiedBy)
        put("dprDefaultRemarks", dprDefaultRemarks)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ProjectSurveyDprConfig {
            if (obj == null) return ProjectSurveyDprConfig()
            return ProjectSurveyDprConfig(
                defaultSurveyDirection = obj.optString("defaultSurveyDirection", "INCREASING").ifBlank { "INCREASING" },
                defaultSurveyLane = obj.optString("defaultSurveyLane", "FAST").ifBlank { "FAST" },
                confirmationIntervalMetres = obj.optLong("confirmationIntervalMetres", 2000L).coerceAtLeast(100L),
                dprPreparedBy = obj.optString("dprPreparedBy", ""),
                dprVerifiedBy = obj.optString("dprVerifiedBy", ""),
                dprDefaultRemarks = obj.optString("dprDefaultRemarks", "")
            )
        }
    }
}

/**
 * Single source of truth for a CTECS Highway Project.
 * All project info, KMZ/KML alignments, chainage calibrations, routes, settings, and links
 * are strictly scoped to this unique [id].
 */
data class ManagedProject(
    val id: String = generateProjectId(),
    val projectCode: String = "",
    val name: String,
    val highwayName: String = "",
    val location: String = "",
    val workType: String = "",
    val natureOfWork: String = "",
    val laneConfiguration: String = "",
    val startChainage: String = "",
    val endChainage: String = "",
    val client: String = "",
    val independentEngineer: String = "",
    val concessionaire: String = "",
    val projectManager: String = "",
    val contractor: String = "",
    val description: String = "",
    val isActive: Boolean = false,
    val isArchived: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastAccessedAtMs: Long = System.currentTimeMillis(),
    val associatedRouteIds: List<String> = emptyList(),
    val primaryRouteId: String? = null,
    val selectedAlignmentId: String? = null,
    val alignmentUrls: List<String> = emptyList(),
    val calibrations: Map<String, KmzManualCalibration> = emptyMap(),
    val projectCalibration: ProjectCalibrationSnapshot? = null,
    val savedRoutes: List<ProjectRouteRecord> = emptyList(),
    val gpsDirectionConfig: ProjectGpsDirectionConfig = ProjectGpsDirectionConfig(),
    val cameraConfig: ProjectCameraConfig = ProjectCameraConfig(),
    val surveyDprConfig: ProjectSurveyDprConfig = ProjectSurveyDprConfig(),
    val morthSpecProfile: com.example.morth.ProjectMorthSpecProfile = com.example.morth.ProjectMorthSpecProfile(),
    val relatedLinks: List<ProjectRelatedLink> = emptyList(),
    val lastExportedAtMs: Long? = null,
    val lastImportedAtMs: Long? = null
) {
    /**
     * Returns verified, non-conflicting calibration records safe for runtime application.
     * Conflicting records remain preserved in [calibrations] / [projectCalibration.conflicts] for verification
     * and are never applied together.
     */
    fun effectiveRuntimeCalibrations(): Map<String, KmzManualCalibration> {
        val snapshot = projectCalibration ?: return calibrations
        val blockedIds = snapshot.conflictingCalibrationIds
        if (snapshot.consolidatedCalibrations.isNotEmpty()) {
            return snapshot.toRuntimeCalibrationMap()
        }
        return if (blockedIds.isEmpty()) calibrations else calibrations.filterValues { it.id !in blockedIds }
    }
    /**
     * Converts this centralized project into the [ProjectProfile] model used by
     * camera overlay, EXIF metadata, DPR headers, tools, and home display.
     */
    fun toProjectProfile(): ProjectProfile = ProjectProfile(
        projectId = projectCode.ifBlank { id },
        highwayId = name.ifBlank { highwayName },
        packageSection = location,
        startChainage = startChainage,
        endChainage = endChainage,
        workType = workType.ifBlank { cameraConfig.defaultWorkType },
        natureOfWork = natureOfWork,
        laneConfiguration = laneConfiguration,
        roadSide = RoadSide.fromString(cameraConfig.defaultRoadSide),
        lane = cameraConfig.defaultLane,
        activity = cameraConfig.defaultActivity,
        subActivity = cameraConfig.defaultSubActivity,
        customDescription = cameraConfig.customDescription,
        inspectorName = projectManager.ifBlank { surveyDprConfig.dprPreparedBy },
        separator = cameraConfig.separator.ifBlank { "||" }
    )

    fun toDefinedProject(): DefinedProject = DefinedProject(
        name = name,
        stretch = location,
        workType = workType.ifBlank { cameraConfig.defaultWorkType },
        startChainage = startChainage,
        endChainage = endChainage
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("projectCode", projectCode)
        put("name", name)
        put("highwayName", highwayName)
        put("location", location)
        put("workType", workType)
        put("natureOfWork", natureOfWork)
        put("laneConfiguration", laneConfiguration)
        put("startChainage", startChainage)
        put("endChainage", endChainage)
        put("client", client)
        put("independentEngineer", independentEngineer)
        put("concessionaire", concessionaire)
        put("projectManager", projectManager)
        put("contractor", contractor)
        put("description", description)
        put("isActive", isActive)
        put("isArchived", isArchived)
        put("createdAtMs", createdAtMs)
        put("lastAccessedAtMs", lastAccessedAtMs)
        put("associatedRouteIds", JSONArray(associatedRouteIds.distinct()))
        put("primaryRouteId", primaryRouteId ?: "")
        put("selectedAlignmentId", selectedAlignmentId ?: "")
        put("alignmentUrls", JSONArray(alignmentUrls.distinct()))
        val calObj = JSONObject()
        calibrations.forEach { (key, cal) ->
            calObj.put(key, cal.toJson())
        }
        put("calibrations", calObj)
        if (projectCalibration != null) put("projectCalibration", projectCalibration.toJson())
        val routesArr = JSONArray()
        savedRoutes.forEach { routesArr.put(it.toJson()) }
        put("savedRoutes", routesArr)
        put("gpsDirectionConfig", gpsDirectionConfig.toJson())
        put("cameraConfig", cameraConfig.toJson())
        put("surveyDprConfig", surveyDprConfig.toJson())
        put("morthSpecProfile", morthSpecProfile.toJson())
        val linksArr = JSONArray()
        relatedLinks.forEach { linksArr.put(it.toJson()) }
        put("relatedLinks", linksArr)
        if (lastExportedAtMs != null) put("lastExportedAtMs", lastExportedAtMs)
        if (lastImportedAtMs != null) put("lastImportedAtMs", lastImportedAtMs)
    }

    companion object {
        const val CUSTOM_OPTION_LABEL = "Custom / Manual Input"

        val WORK_TYPE_OPTIONS = listOf(
            "MM – Major Maintenance",
            "RM – Routine Maintenance",
            "NC – New Construction",
            "COS",
            CUSTOM_OPTION_LABEL
        )

        val NATURE_OF_WORK_OPTIONS = listOf(
            "PMC",
            "GMC",
            "LIE – Lenders Investment Engineer",
            "SI – Structure Investigation",
            "Tech DD – Technical Due Diligence",
            CUSTOM_OPTION_LABEL
        )

        val LANE_CONFIGURATION_OPTIONS = listOf(
            "4 Lane",
            "6 Lane",
            "8 Lane",
            CUSTOM_OPTION_LABEL
        )

        /**
         * Validates optional or required start/end chainage inputs in standard highway format
         * (e.g. "168+100"). Returns null when valid, or a human-readable validation error message.
         */
        fun validateChainageRange(startRaw: String, endRaw: String): String? {
            val s = startRaw.trim()
            val e = endRaw.trim()
            if (s.isEmpty() && e.isEmpty()) return null
            val parsedStart = if (s.isNotEmpty()) Chainage.parse(s) else null
            if (s.isNotEmpty() && parsedStart == null) {
                return "Invalid Start Chainage format (use e.g. 168+100)."
            }
            val parsedEnd = if (e.isNotEmpty()) Chainage.parse(e) else null
            if (e.isNotEmpty() && parsedEnd == null) {
                return "Invalid End Chainage format (use e.g. 192+500)."
            }
            if (parsedStart != null && parsedEnd != null && parsedEnd.metres <= parsedStart.metres) {
                return "End Chainage (${parsedEnd.format()}) must be greater than Start Chainage (${parsedStart.format()})."
            }
            return null
        }

        /**
         * Extracts concise work type code for compact overlays while preserving custom labels.
         */
        fun shortWorkTypeTag(workType: String): String {
            val trimmed = workType.trim()
            if (trimmed.isEmpty()) return ""
            return when {
                trimmed.startsWith("MM", ignoreCase = true) && trimmed.contains("Major", ignoreCase = true) -> "MM"
                trimmed.startsWith("RM", ignoreCase = true) && trimmed.contains("Routine", ignoreCase = true) -> "RM"
                trimmed.startsWith("NC", ignoreCase = true) && trimmed.contains("New", ignoreCase = true) -> "NC"
                else -> trimmed
            }
        }

        /**
         * Extracts concise nature-of-work code (e.g. PMC, GMC, LIE, SI, Tech DD) while preserving custom inputs.
         */
        fun shortNatureOfWorkTag(natureOfWork: String): String {
            val trimmed = natureOfWork.trim()
            if (trimmed.isEmpty()) return ""
            return when {
                trimmed.startsWith("LIE", ignoreCase = true) && trimmed.contains("Lenders", ignoreCase = true) -> "LIE"
                trimmed.startsWith("SI", ignoreCase = true) && trimmed.contains("Structure", ignoreCase = true) -> "SI"
                trimmed.startsWith("Tech DD", ignoreCase = true) && trimmed.contains("Due Diligence", ignoreCase = true) -> "Tech DD"
                else -> trimmed
            }
        }

        fun generateProjectId(): String = "PRJ-${UUID.randomUUID().toString().take(8).uppercase()}"

        fun fromJson(obj: JSONObject): ManagedProject? {
            val id = obj.optString("id", "").trim().ifBlank { generateProjectId() }
            val name = obj.optString("name", "").trim()
            if (name.isEmpty()) return null

            val routeIds = mutableListOf<String>()
            obj.optJSONArray("associatedRouteIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val rid = arr.optString(i, "").trim()
                    if (rid.isNotEmpty() && rid !in routeIds) routeIds.add(rid)
                }
            }

            val urls = mutableListOf<String>()
            obj.optJSONArray("alignmentUrls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i, "").trim()
                    if (u.isNotEmpty() && u !in urls) urls.add(u)
                }
            }

            val calMap = linkedMapOf<String, KmzManualCalibration>()
            obj.optJSONObject("calibrations")?.let { calObj ->
                val keys = calObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = calObj.optJSONObject(key) ?: continue
                    KmzManualCalibration.fromJson(item)?.let { calMap[key] = it }
                }
            }

            val savedRoutes = mutableListOf<ProjectRouteRecord>()
            obj.optJSONArray("savedRoutes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    ProjectRouteRecord.fromJson(item, id)?.let { savedRoutes.add(it) }
                }
            }

            val links = mutableListOf<ProjectRelatedLink>()
            obj.optJSONArray("relatedLinks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    ProjectRelatedLink.fromJson(item)?.let { links.add(it) }
                }
            }

            val primaryRoute = obj.optString("primaryRouteId", "").ifBlank { null }
            if (primaryRoute != null && primaryRoute !in routeIds) {
                routeIds.add(0, primaryRoute)
            }

            val cameraCfg = ProjectCameraConfig.fromJson(obj.optJSONObject("cameraConfig"))
            val parsedWorkType = obj.optString("workType", "").trim()
                .ifBlank { cameraCfg.defaultWorkType.trim() }

            return ManagedProject(
                id = id,
                projectCode = obj.optString("projectCode", ""),
                name = name,
                highwayName = obj.optString("highwayName", ""),
                location = obj.optString("location", ""),
                workType = parsedWorkType,
                natureOfWork = obj.optString("natureOfWork", ""),
                laneConfiguration = obj.optString("laneConfiguration", ""),
                startChainage = obj.optString("startChainage", ""),
                endChainage = obj.optString("endChainage", ""),
                client = obj.optString("client", ""),
                independentEngineer = obj.optString("independentEngineer", ""),
                concessionaire = obj.optString("concessionaire", ""),
                projectManager = obj.optString("projectManager", ""),
                contractor = obj.optString("contractor", ""),
                description = obj.optString("description", ""),
                isActive = obj.optBoolean("isActive", false),
                isArchived = obj.optBoolean("isArchived", false),
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                lastAccessedAtMs = obj.optLong("lastAccessedAtMs", System.currentTimeMillis()),
                associatedRouteIds = routeIds,
                primaryRouteId = primaryRoute,
                selectedAlignmentId = obj.optString("selectedAlignmentId", "").ifBlank { null },
                alignmentUrls = urls,
                calibrations = calMap,
                projectCalibration = ProjectCalibrationSnapshot.fromJson(obj.optJSONObject("projectCalibration")),
                savedRoutes = savedRoutes,
                gpsDirectionConfig = ProjectGpsDirectionConfig.fromJson(obj.optJSONObject("gpsDirectionConfig")),
                cameraConfig = cameraCfg,
                surveyDprConfig = ProjectSurveyDprConfig.fromJson(obj.optJSONObject("surveyDprConfig")),
                morthSpecProfile = com.example.morth.ProjectMorthSpecProfile.fromJson(obj.optJSONObject("morthSpecProfile")),
                relatedLinks = links,
                lastExportedAtMs = if (obj.has("lastExportedAtMs")) obj.optLong("lastExportedAtMs") else null,
                lastImportedAtMs = if (obj.has("lastImportedAtMs")) obj.optLong("lastImportedAtMs") else null
            )
        }
    }
}

enum class ProjectSortOrder(val label: String) {
    ACTIVE_FIRST("Active First"),
    RECENTLY_ACCESSED("Recently Accessed"),
    NAME_ASC("Name (A–Z)"),
    CODE_ASC("Project Code")
}

enum class ProjectDashboardCategory(
    val id: String,
    val title: String,
    val sections: List<ProjectDashboardSection>
) {
    PROJECT_SETUP(
        id = "project_setup",
        title = "Project Setup",
        sections = listOf(
            ProjectDashboardSection.PROJECT_INFO,
            ProjectDashboardSection.MORTH_SPECIFICATIONS,
            ProjectDashboardSection.HIGHWAY_ALIGNMENT,
            ProjectDashboardSection.KMZ_KML_MANAGEMENT,
            ProjectDashboardSection.CAMERA_CONFIG
        )
    ),
    CHAINAGE_GPS(
        id = "chainage_gps",
        title = "Chainage & GPS",
        sections = listOf(
            ProjectDashboardSection.CHAINAGE_CALIBRATION,
            ProjectDashboardSection.GPS_DIRECTION
        )
    ),
    FIELD_OPERATIONS(
        id = "field_operations",
        title = "Field Operations",
        sections = listOf(
            ProjectDashboardSection.ROUTES,
            ProjectDashboardSection.SURVEY_DPR
        )
    ),
    RECORDS_DOCUMENTS(
        id = "records_documents",
        title = "Records & Documents",
        sections = listOf(
            ProjectDashboardSection.PROGRESS_RECORDS,
            ProjectDashboardSection.QC_RECORDS,
            ProjectDashboardSection.DOCUMENTS_LINKS
        )
    ),
    BACKUP_RESTORE(
        id = "backup_restore",
        title = "Backup & Restore",
        sections = listOf(
            ProjectDashboardSection.EXPORT_PROJECT,
            ProjectDashboardSection.IMPORT_PROJECT
        )
    )
}

enum class ProjectDashboardSection(val id: String, val number: Int, val title: String, val subtitle: String) {
    PROJECT_INFO("info", 1, "Project Information", ""),
    HIGHWAY_ALIGNMENT("alignment", 2, "Highway Alignment", ""),
    KMZ_KML_MANAGEMENT("kmz", 3, "KMZ / KML Management", ""),
    CHAINAGE_CALIBRATION("calibration", 4, "Chainage Correction & Calibration", ""),
    ROUTES("routes", 5, "Routes", ""),
    GPS_DIRECTION("gps_direction", 6, "GPS & Direction", ""),
    CAMERA_CONFIG("camera", 7, "Camera Configuration", ""),
    SURVEY_DPR("survey_dpr", 8, "Survey & DPR", ""),
    PROGRESS_RECORDS("records", 9, "Site Progress & Records", ""),
    QC_RECORDS("qc_records", 10, "QC Records", ""),
    DOCUMENTS_LINKS("links", 11, "Documents & Links", ""),
    EXPORT_PROJECT("export", 12, "Export Project", ""),
    IMPORT_PROJECT("import", 13, "Import Project", ""),
    MORTH_SPECIFICATIONS("morth_specs", 14, "MoRTH Specifications", "")
}
