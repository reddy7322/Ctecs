package com.example.data

import android.content.Context
import com.example.model.CameraSettings
import com.example.model.DefinedProject
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.OverlayConfig
import com.example.model.ProjectCameraConfig
import com.example.model.ProjectGpsDirectionConfig
import com.example.model.ProjectProfile
import com.example.model.ProjectRelatedLink
import com.example.model.ProjectRouteRecord
import com.example.model.ProjectSortOrder
import com.example.model.SmartDirectionPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Single source of truth for all CTECS Managed Projects.
 * Enforces:
 * - Unique Project ID per project
 * - Single active project at a time
 * - Active project ALWAYS ordered first in the project list
 * - Crash-safe atomic persistence with backup recovery
 * - Non-destructive migration from legacy ProjectProfile / DefinedProjects / HighwayProjectEntity
 */
class CentralizedProjectRepository(private val storageFile: File) {

    private val lock = Any()
    private val backupFile = File(storageFile.parentFile, "${storageFile.name}.bak")

    private val _projects = MutableStateFlow<List<ManagedProject>>(emptyList())
    val projects: StateFlow<List<ManagedProject>> = _projects.asStateFlow()

    private val _activeProject = MutableStateFlow<ManagedProject?>(null)
    val activeProject: StateFlow<ManagedProject?> = _activeProject.asStateFlow()

    init {
        val loaded = normalizeAndOrder(loadFromDisk())
        _projects.value = loaded
        _activeProject.value = loaded.firstOrNull { it.isActive }
    }

    private fun isAutoSeededDummyProject(project: ManagedProject): Boolean {
        val hasUserArtifacts = project.associatedRouteIds.isNotEmpty() ||
            project.calibrations.isNotEmpty() ||
            project.savedRoutes.isNotEmpty() ||
            project.relatedLinks.isNotEmpty() ||
            project.description.isNotBlank() ||
            project.independentEngineer.isNotBlank() ||
            project.concessionaire.isNotBlank()
        if (hasUserArtifacts) return false

        val isSeededNh48 = project.name == "NH-48 Delhi-Mumbai Expressway" &&
            project.client == "National Highways Authority of India" &&
            project.contractor == "Highway Infra Consortium"
        val isSyntheticDefault = project.name == "Default Highway Project" &&
            project.location.isBlank() &&
            project.client.isBlank() &&
            project.contractor.isBlank()
        return isSeededNh48 || isSyntheticDefault
    }

    private fun isAutoSeededHighwayEntity(entity: HighwayProjectEntity): Boolean {
        return entity.id == "NH-48" &&
            entity.name == "NH-48 Delhi-Mumbai Expressway" &&
            entity.clientName == "National Highways Authority of India" &&
            entity.contractorName == "Highway Infra Consortium"
    }

    /**
     * One-time non-destructive migration of existing CTECS projects, alignments,
     * calibrations, and settings into the centralized project store.
     * Strictly creates NO prefilled or synthetic default project when no user project data exists.
     */
    fun migrateLegacyIfNeeded(
        currentProfile: ProjectProfile,
        definedProjects: List<DefinedProject>,
        highwayProjects: List<HighwayProjectEntity>,
        existingRoutes: List<RouteEntity>,
        activeRouteId: String?,
        existingCalibrations: Map<String, KmzManualCalibration>,
        smartDirectionPrefs: SmartDirectionPreferences,
        cameraSettings: CameraSettings,
        overlayConfig: OverlayConfig
    ): ManagedProject? {
        synchronized(lock) {
            if (_projects.value.isNotEmpty()) {
                val cleanedExisting = _projects.value.filterNot { isAutoSeededDummyProject(it) }
                if (cleanedExisting.size != _projects.value.size) {
                    commitInternal(cleanedExisting)
                }
                if (_projects.value.isEmpty()) {
                    return null
                }
                // Ensure any orphaned existing routes not assigned to ANY project get safely
                // attached to the active project so zero existing files are ever lost.
                val assignedIds = _projects.value.flatMap { it.associatedRouteIds }.toSet()
                val unassigned = existingRoutes.map { it.id }.filter { it !in assignedIds }
                val active = _projects.value.firstOrNull { it.isActive } ?: _projects.value.first()
                val mergedRouteIds = if (unassigned.isNotEmpty()) {
                    (active.associatedRouteIds + unassigned).distinct()
                } else {
                    active.associatedRouteIds
                }
                val resolvedPrimaryRoute = active.primaryRouteId
                    ?: activeRouteId?.takeIf { it in mergedRouteIds }
                    ?: mergedRouteIds.firstOrNull()

                // Merge any saved calibrations belonging to the active project or its routes
                // so calibrations persisted in DataStore are never lost across app restarts or version updates.
                val matchingSavedCalibrations = existingCalibrations.filter { (_, cal) ->
                    val projectMatches = cal.projectId.isBlank() || cal.projectId == active.id
                    val routeMatches = cal.routeId in mergedRouteIds ||
                        (resolvedPrimaryRoute != null && cal.routeId == resolvedPrimaryRoute)
                    projectMatches && (routeMatches || mergedRouteIds.isEmpty())
                }
                val mergedCalibrations = LinkedHashMap<String, KmzManualCalibration>(active.calibrations)
                var calibrationsChanged = false
                matchingSavedCalibrations.forEach { (k, savedCal) ->
                    val existingById = mergedCalibrations.entries.firstOrNull { it.value.id == savedCal.id || it.key == k }
                    if (existingById == null) {
                        mergedCalibrations[k] = savedCal
                        calibrationsChanged = true
                    } else if (savedCal.updatedAtMs > existingById.value.updatedAtMs) {
                        mergedCalibrations.remove(existingById.key)
                        mergedCalibrations[k] = savedCal
                        calibrationsChanged = true
                    }
                }

                if (unassigned.isNotEmpty() || calibrationsChanged) {
                    val updated = active.copy(
                        associatedRouteIds = mergedRouteIds,
                        primaryRouteId = resolvedPrimaryRoute,
                        calibrations = mergedCalibrations,
                        primaryCalibrationId = active.primaryCalibrationId
                            ?: mergedCalibrations.values.maxByOrNull { it.updatedAtMs }?.id
                    )
                    commitInternal(_projects.value.map { if (it.id == updated.id) updated else it })
                }
                return _activeProject.value
            }

            val realHighwayProjects = highwayProjects.filterNot { isAutoSeededHighwayEntity(it) }
            val realDefinedProjects = definedProjects.filter { it.name.isNotBlank() }
            val cleanProfileName = currentProfile.highwayId.trim()
                .takeIf { it.isNotBlank() && it != "NH-48 Delhi-Mumbai Expressway" && it != "Default Highway Project" }
                .orEmpty()

            val hasRealLegacyData = cleanProfileName.isNotEmpty() ||
                realDefinedProjects.isNotEmpty() ||
                realHighwayProjects.isNotEmpty() ||
                existingRoutes.isNotEmpty() ||
                existingCalibrations.isNotEmpty()

            if (!hasRealLegacyData) {
                return null
            }

            val now = System.currentTimeMillis()
            val migrated = mutableListOf<ManagedProject>()

            val primaryName = cleanProfileName
                .ifBlank { realDefinedProjects.firstOrNull()?.name?.trim().orEmpty() }
                .ifBlank { realHighwayProjects.firstOrNull()?.name?.trim().orEmpty() }
                .ifBlank { existingRoutes.firstOrNull { it.isActive }?.name?.trim().orEmpty() }
                .ifBlank { existingRoutes.firstOrNull()?.name?.trim().orEmpty() }

            if (primaryName.isEmpty()) {
                return null
            }

            val matchingEntity = realHighwayProjects.firstOrNull {
                it.id.equals(primaryName, ignoreCase = true) || it.name.equals(primaryName, ignoreCase = true)
            }

            val allExistingRouteIds = existingRoutes.map { it.id }.distinct()
            val resolvedPrimaryRouteId = activeRouteId?.takeIf { id -> allExistingRouteIds.contains(id) }
                ?: existingRoutes.firstOrNull { it.isActive }?.id
                ?: allExistingRouteIds.firstOrNull()

            val primaryProject = ManagedProject(
                id = matchingEntity?.id?.takeIf { it.isNotBlank() } ?: ManagedProject.generateProjectId(),
                projectCode = primaryName.take(18).uppercase().replace(Regex("\\s+"), "-"),
                name = primaryName,
                highwayName = primaryName,
                location = currentProfile.packageSection.trim(),
                startChainage = currentProfile.startChainage.ifBlank { matchingEntity?.startChainage.orEmpty() },
                endChainage = currentProfile.endChainage.ifBlank { matchingEntity?.endChainage.orEmpty() },
                client = matchingEntity?.clientName.orEmpty(),
                contractor = matchingEntity?.contractorName.orEmpty(),
                projectManager = currentProfile.inspectorName.trim(),
                isActive = true,
                isArchived = false,
                createdAtMs = matchingEntity?.createdAt ?: now,
                lastAccessedAtMs = now,
                associatedRouteIds = allExistingRouteIds,
                primaryRouteId = resolvedPrimaryRouteId,
                calibrations = existingCalibrations,
                gpsDirectionConfig = ProjectGpsDirectionConfig(
                    gpsAccuracyThresholdMeters = cameraSettings.gpsAccuracyThresholdMeters,
                    routeMatchingRadiusMeters = cameraSettings.routeMatchingRadiusMeters,
                    directionControlMode = smartDirectionPrefs.controlMode,
                    manualSide = smartDirectionPrefs.normalizedManualSide ?: "RHS",
                    alignmentDirectionConvention = smartDirectionPrefs.alignmentConvention
                ),
                cameraConfig = ProjectCameraConfig(
                    showProjectInfo = overlayConfig.showProjectInfo,
                    showChainage = overlayConfig.showChainage,
                    showTimestampProjectId = overlayConfig.showTimestampProjectId,
                    showTimestampWorkType = overlayConfig.showTimestampWorkType,
                    showTimestampStretchName = currentProfile.packageSection.isNotBlank() && overlayConfig.showTimestampStretchName,
                    showTimestampNatureOfWork = overlayConfig.showTimestampNatureOfWork,
                    defaultRoadSide = currentProfile.roadSide.label,
                    defaultLane = currentProfile.lane,
                    defaultWorkType = currentProfile.workType,
                    defaultActivity = currentProfile.activity,
                    defaultSubActivity = currentProfile.subActivity,
                    customDescription = currentProfile.customDescription,
                    separator = currentProfile.separator
                )
            )
            migrated.add(primaryProject)

            // Migrate other saved DefinedProjects without overwriting or losing any
            realDefinedProjects.forEachIndexed { idx, dp ->
                val cleanName = dp.name.trim()
                if (cleanName.isNotEmpty() && migrated.none { it.name.equals(cleanName, ignoreCase = true) }) {
                    val entity = realHighwayProjects.firstOrNull {
                        it.id.equals(cleanName, ignoreCase = true) || it.name.equals(cleanName, ignoreCase = true)
                    }
                    migrated.add(
                        ManagedProject(
                            id = entity?.id?.takeIf { it.isNotBlank() && migrated.none { m -> m.id == it } }
                                ?: ManagedProject.generateProjectId(),
                            projectCode = cleanName.take(18).uppercase().replace(Regex("\\s+"), "-"),
                            name = cleanName,
                            highwayName = cleanName,
                            location = dp.stretch.trim(),
                            startChainage = dp.startChainage.trim(),
                            endChainage = dp.endChainage.trim(),
                            client = entity?.clientName.orEmpty(),
                            contractor = entity?.contractorName.orEmpty(),
                            isActive = false,
                            isArchived = false,
                            createdAtMs = entity?.createdAt ?: (now - (idx + 1) * 1000L),
                            lastAccessedAtMs = now - (idx + 1) * 1000L,
                            cameraConfig = ProjectCameraConfig(defaultWorkType = dp.workType)
                        )
                    )
                }
            }

            // Migrate any remaining HighwayProjectEntity entries from Room
            realHighwayProjects.forEachIndexed { idx, hp ->
                val cleanName = hp.name.trim()
                if (cleanName.isNotEmpty() &&
                    migrated.none { it.id == hp.id || it.name.equals(cleanName, ignoreCase = true) }
                ) {
                    migrated.add(
                        ManagedProject(
                            id = hp.id.ifBlank { ManagedProject.generateProjectId() },
                            projectCode = hp.id.ifBlank { cleanName.take(18).uppercase() },
                            name = cleanName,
                            highwayName = cleanName,
                            startChainage = hp.startChainage.trim(),
                            endChainage = hp.endChainage.trim(),
                            client = hp.clientName,
                            contractor = hp.contractorName,
                            isActive = false,
                            isArchived = false,
                            createdAtMs = hp.createdAt,
                            lastAccessedAtMs = hp.createdAt - (idx + 1) * 500L
                        )
                    )
                }
            }

            commitInternal(migrated)
            return _activeProject.value
        }
    }

    fun isProjectIdUnique(candidateId: String, excludeInternalId: String? = null): Boolean {
        val clean = candidateId.trim()
        if (clean.isEmpty()) return false
        return _projects.value.none { existing ->
            if (excludeInternalId != null && existing.id == excludeInternalId) return@none false
            existing.id.equals(clean, ignoreCase = true) ||
                (existing.projectCode.isNotBlank() && existing.projectCode.equals(clean, ignoreCase = true))
        }
    }

    fun getProjectById(projectId: String): ManagedProject? =
        _projects.value.firstOrNull { it.id == projectId }

    fun getOrderedProjects(
        query: String = "",
        sortOrder: ProjectSortOrder = ProjectSortOrder.ACTIVE_FIRST,
        includeArchived: Boolean = false
    ): List<ManagedProject> {
        val trimmed = query.trim().lowercase()
        val filtered = _projects.value.filter { project ->
            val archiveOk = includeArchived || !project.isArchived || project.isActive
            val searchOk = trimmed.isEmpty() ||
                project.name.lowercase().contains(trimmed) ||
                project.projectCode.lowercase().contains(trimmed) ||
                project.highwayName.lowercase().contains(trimmed) ||
                project.location.lowercase().contains(trimmed) ||
                project.workType.lowercase().contains(trimmed) ||
                project.natureOfWork.lowercase().contains(trimmed) ||
                project.id.lowercase().contains(trimmed)
            archiveOk && searchOk
        }

        // Strict requirement: Active project ALWAYS appears at the top of the Project List.
        val active = filtered.filter { it.isActive }
        val inactive = filtered.filterNot { it.isActive }
        val sortedInactive = when (sortOrder) {
            ProjectSortOrder.ACTIVE_FIRST,
            ProjectSortOrder.RECENTLY_ACCESSED -> inactive.sortedByDescending { it.lastAccessedAtMs }
            ProjectSortOrder.NAME_ASC -> inactive.sortedBy { it.name.lowercase() }
            ProjectSortOrder.CODE_ASC -> inactive.sortedBy { it.projectCode.ifBlank { it.id }.lowercase() }
        }
        return active + sortedInactive
    }

    fun createProject(project: ManagedProject, activateImmediately: Boolean = false): ManagedProject {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val requestedCode = project.projectCode.trim()
            val uniqueId = when {
                project.id.isNotBlank() && _projects.value.none { it.id.equals(project.id, ignoreCase = true) } -> project.id
                requestedCode.isNotBlank() && _projects.value.none { it.id.equals(requestedCode, ignoreCase = true) } -> requestedCode
                else -> ManagedProject.generateProjectId()
            }
            val resolvedCode = requestedCode.ifBlank { uniqueId }
            val resolvedWorkType = project.workType.trim().ifBlank { project.cameraConfig.defaultWorkType.trim() }
            val syncedCameraCfg = if (resolvedWorkType.isNotBlank() && project.cameraConfig.defaultWorkType.isBlank()) {
                project.cameraConfig.copy(defaultWorkType = ManagedProject.shortWorkTypeTag(resolvedWorkType))
            } else {
                project.cameraConfig
            }
            val shouldBeActive = activateImmediately || _projects.value.none { it.isActive }
            val created = project.copy(
                id = uniqueId,
                projectCode = resolvedCode,
                workType = resolvedWorkType,
                cameraConfig = syncedCameraCfg,
                isActive = shouldBeActive,
                isArchived = false,
                createdAtMs = now,
                lastAccessedAtMs = now
            )
            val baseList = if (shouldBeActive) {
                _projects.value.map { it.copy(isActive = false) }
            } else {
                _projects.value
            }
            commitInternal(listOf(created) + baseList)
            return getProjectById(created.id) ?: created
        }
    }

    fun updateProject(updated: ManagedProject): ManagedProject {
        synchronized(lock) {
            val existing = _projects.value.firstOrNull { it.id == updated.id }
            val resolvedWorkType = updated.workType.trim()
            val normalizedUpdated = if (resolvedWorkType != existing?.workType?.trim()) {
                updated.copy(
                    workType = resolvedWorkType,
                    cameraConfig = updated.cameraConfig.copy(
                        defaultWorkType = ManagedProject.shortWorkTypeTag(resolvedWorkType)
                    )
                )
            } else {
                updated
            }
            val nextList = if (existing == null) {
                _projects.value + normalizedUpdated
            } else {
                _projects.value.map { item ->
                    when {
                        item.id == normalizedUpdated.id -> normalizedUpdated.copy(lastAccessedAtMs = System.currentTimeMillis())
                        normalizedUpdated.isActive -> item.copy(isActive = false)
                        else -> item
                    }
                }
            }
            commitInternal(nextList)
            return getProjectById(normalizedUpdated.id) ?: normalizedUpdated
        }
    }

    fun activateProject(projectId: String): ManagedProject? {
        synchronized(lock) {
            if (_projects.value.none { it.id == projectId }) return null
            val now = System.currentTimeMillis()
            val updated = _projects.value.map { project ->
                if (project.id == projectId) {
                    project.copy(isActive = true, isArchived = false, lastAccessedAtMs = now)
                } else {
                    project.copy(isActive = false)
                }
            }
            commitInternal(updated)
            return _activeProject.value
        }
    }

    fun setArchived(projectId: String, archived: Boolean): ManagedProject? {
        synchronized(lock) {
            val target = _projects.value.firstOrNull { it.id == projectId } ?: return null
            // Active project cannot be archived without activating another project first
            if (archived && target.isActive) {
                val fallback = _projects.value.firstOrNull { it.id != projectId && !it.isArchived }
                val updated = _projects.value.map { p ->
                    when (p.id) {
                        projectId -> p.copy(isActive = false, isArchived = true)
                        fallback?.id -> p.copy(isActive = true, lastAccessedAtMs = System.currentTimeMillis())
                        else -> p
                    }
                }
                commitInternal(updated)
            } else {
                val updated = _projects.value.map { p ->
                    if (p.id == projectId) p.copy(isArchived = archived) else p
                }
                commitInternal(updated)
            }
            return getProjectById(projectId)
        }
    }

    fun deleteProject(projectId: String): Boolean {
        synchronized(lock) {
            val target = _projects.value.firstOrNull { it.id == projectId } ?: return false
            val remaining = _projects.value.filterNot { it.id == projectId }
            val promoted = if (target.isActive && remaining.isNotEmpty()) {
                val candidate = remaining.firstOrNull { !it.isArchived } ?: remaining.first()
                remaining.map {
                    if (it.id == candidate.id) it.copy(isActive = true, isArchived = false, lastAccessedAtMs = System.currentTimeMillis())
                    else it.copy(isActive = false)
                }
            } else {
                remaining
            }
            commitInternal(promoted)
            return true
        }
    }

    fun attachRouteToProject(
        projectId: String,
        routeId: String,
        setAsPrimary: Boolean = true,
        sourceUrl: String? = null
    ): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            val mergedRoutes = (target.associatedRouteIds + routeId).distinct()
            val mergedUrls = if (!sourceUrl.isNullOrBlank()) {
                (target.alignmentUrls + sourceUrl.trim()).distinct()
            } else {
                target.alignmentUrls
            }
            val updated = target.copy(
                associatedRouteIds = mergedRoutes,
                primaryRouteId = if (setAsPrimary || target.primaryRouteId == null) routeId else target.primaryRouteId,
                selectedAlignmentId = if (setAsPrimary) null else target.selectedAlignmentId,
                alignmentUrls = mergedUrls,
                lastAccessedAtMs = System.currentTimeMillis()
            )
            return updateProject(updated)
        }
    }

    fun replaceRouteInProject(
        projectId: String,
        oldRouteId: String,
        newRouteId: String
    ): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            val replacedIds = target.associatedRouteIds
                .map { if (it == oldRouteId) newRouteId else it }
                .plus(newRouteId)
                .distinct()
            val nextPrimary = if (target.primaryRouteId == oldRouteId || target.primaryRouteId == null) {
                newRouteId
            } else {
                target.primaryRouteId
            }
            val remappedSavedRoutes = target.savedRoutes.map { sr ->
                if (sr.associatedKmzRouteId == oldRouteId) sr.copy(associatedKmzRouteId = newRouteId) else sr
            }
            val filteredCals = target.calibrations.filterValues { it.routeId != oldRouteId }
            val updated = target.copy(
                associatedRouteIds = replacedIds,
                primaryRouteId = nextPrimary,
                selectedAlignmentId = if (target.primaryRouteId == oldRouteId) null else target.selectedAlignmentId,
                savedRoutes = remappedSavedRoutes,
                calibrations = filteredCals,
                lastAccessedAtMs = System.currentTimeMillis()
            )
            return updateProject(updated)
        }
    }

    fun removeRouteFromProject(projectId: String, routeId: String): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            val remaining = target.associatedRouteIds.filterNot { it == routeId }
            val nextPrimary = if (target.primaryRouteId == routeId) remaining.firstOrNull() else target.primaryRouteId
            val updated = target.copy(
                associatedRouteIds = remaining,
                primaryRouteId = nextPrimary,
                selectedAlignmentId = if (target.primaryRouteId == routeId) null else target.selectedAlignmentId,
                calibrations = target.calibrations.filterValues { it.routeId != routeId },
                savedRoutes = target.savedRoutes.map { sr ->
                    if (sr.associatedKmzRouteId == routeId) sr.copy(associatedKmzRouteId = null) else sr
                },
                lastAccessedAtMs = System.currentTimeMillis()
            )
            return updateProject(updated)
        }
    }

    fun updateCalibrations(projectId: String, calibrations: Map<String, KmzManualCalibration>): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            return updateProject(target.copy(calibrations = calibrations))
        }
    }

    fun updateCalibrationState(
        projectId: String,
        calibrations: Map<String, KmzManualCalibration>? = null,
        primaryCalibrationActive: Boolean? = null,
        primaryCalibrationId: String? = null,
        updatePrimaryId: Boolean = false
    ): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            return updateProject(
                target.copy(
                    calibrations = calibrations ?: target.calibrations,
                    primaryCalibrationActive = primaryCalibrationActive ?: target.primaryCalibrationActive,
                    primaryCalibrationId = if (updatePrimaryId) primaryCalibrationId else target.primaryCalibrationId
                )
            )
        }
    }

    fun upsertProjectRoute(projectId: String, route: ProjectRouteRecord): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            val stamped = route.copy(projectId = projectId, updatedAtMs = System.currentTimeMillis())
            val next = target.savedRoutes.filterNot { it.id == stamped.id } + stamped
            return updateProject(target.copy(savedRoutes = next.sortedByDescending { it.updatedAtMs }))
        }
    }

    fun deleteProjectRoute(projectId: String, routeRecordId: String): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            return updateProject(target.copy(savedRoutes = target.savedRoutes.filterNot { it.id == routeRecordId }))
        }
    }

    fun upsertRelatedLink(projectId: String, link: ProjectRelatedLink): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            val stamped = link.copy(updatedAtMs = System.currentTimeMillis())
            val next = target.relatedLinks.filterNot { it.id == stamped.id } + stamped
            return updateProject(target.copy(relatedLinks = next.sortedByDescending { it.updatedAtMs }))
        }
    }

    fun deleteRelatedLink(projectId: String, linkId: String): ManagedProject? {
        synchronized(lock) {
            val target = getProjectById(projectId) ?: return null
            return updateProject(target.copy(relatedLinks = target.relatedLinks.filterNot { it.id == linkId }))
        }
    }

    fun snapshotAll(): List<ManagedProject> = synchronized(lock) { _projects.value.toList() }

    fun restoreSnapshot(snapshot: List<ManagedProject>) {
        synchronized(lock) {
            commitInternal(snapshot)
        }
    }

    private fun commitInternal(list: List<ManagedProject>) {
        val normalized = normalizeAndOrder(list)
        _projects.value = normalized
        _activeProject.value = normalized.firstOrNull { it.isActive }
        writeToDisk(normalized)
    }

    private fun normalizeAndOrder(list: List<ManagedProject>): List<ManagedProject> {
        if (list.isEmpty()) return emptyList()
        val deduped = list.distinctBy { it.id }
        val activeIds = deduped.filter { it.isActive }.map { it.id }
        val chosenActiveId = activeIds.firstOrNull()
            ?: deduped.firstOrNull { !it.isArchived }?.id
            ?: deduped.first().id

        val normalized = deduped.map { project ->
            val isChosen = project.id == chosenActiveId
            project.copy(
                isActive = isChosen,
                isArchived = if (isChosen) false else project.isArchived
            )
        }
        val active = normalized.filter { it.isActive }
        val rest = normalized.filterNot { it.isActive }.sortedByDescending { it.lastAccessedAtMs }
        return active + rest
    }

    private fun loadFromDisk(): List<ManagedProject> {
        val primary = parseFile(storageFile)
        if (primary != null) return primary
        val fallback = parseFile(backupFile)
        if (fallback != null) return fallback
        return emptyList()
    }

    private fun parseFile(file: File): List<ManagedProject>? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return@runCatching emptyList()
            val root = JSONObject(raw)
            val arr = root.optJSONArray("projects") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    ManagedProject.fromJson(obj)?.let { add(it) }
                }
            }
        }.getOrNull()
    }

    private fun writeToDisk(list: List<ManagedProject>) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", 1)
                put("updatedAtMs", System.currentTimeMillis())
                val arr = JSONArray()
                list.forEach { arr.put(it.toJson()) }
                put("projects", arr)
            }
            val json = root.toString()
            if (storageFile.exists() && storageFile.length() > 0L) {
                storageFile.copyTo(backupFile, overwrite = true)
            }
            val temp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            temp.writeText(json, Charsets.UTF_8)
            if (!temp.renameTo(storageFile)) {
                storageFile.writeText(json, Charsets.UTF_8)
                temp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "ctecs_centralized_projects_v1.json"

        fun createDefault(context: Context): CentralizedProjectRepository {
            return CentralizedProjectRepository(
                File(context.applicationContext.filesDir, FILE_NAME)
            )
        }
    }
}
