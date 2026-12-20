package com.example.geo

import com.example.location.LocationTracker
import com.example.model.CalibrationSourceOrigin
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.ProjectCalibrationConflict
import com.example.model.ProjectCalibrationConflictEntry
import com.example.model.ProjectCalibrationEquationRecord
import com.example.model.ProjectCalibrationFileContribution
import com.example.model.ProjectCalibrationSnapshot
import com.example.model.ProjectCalibrationStatus
import com.example.model.RouteAlignment
import com.example.model.RouteData
import java.util.Locale
import kotlin.math.abs

/**
 * Consolidates valid chainage correction and calibration data from EVERY KMZ/KML file
 * attached to a single [ManagedProject] — regardless of which file is marked Primary.
 *
 * Guarantees:
 * - Strictly isolated per project (never mixes routes or calibrations across projects).
 * - Preserves each record's original source-file reference (routeId, routeFileName, alignment).
 * - Deduplicates consistent records to prevent duplicate or double-applied corrections.
 * - Detects conflicting corrections at the same alignment/side and chainage location without
 *   arbitrarily overwriting values or applying conflicting corrections together.
 * - Collects markers and chainage equations from Primary, Centreline, Secondary, and Parallel files
 *   without blindly merging unrelated alignment geometries.
 */
object ProjectCalibrationConsolidator {

    const val DUPLICATE_CHAINAGE_TOLERANCE_METRES = 2L
    const val DUPLICATE_OFFSET_TOLERANCE_METRES = 2L
    const val CROSS_FILE_ANCHOR_PROXIMITY_METRES = 60.0

    private val CENTRELINE_NAME_REGEX = Regex(
        """\b(centreline|centerline|centre\s*line|center\s*line|cl|main\s*line)\b""",
        RegexOption.IGNORE_CASE
    )

    private data class CandidateRecord(
        val calibration: KmzManualCalibration,
        val sourceRoute: RouteData,
        val isPrimarySource: Boolean,
        val isCentrelineSource: Boolean,
        val alignmentSide: String?,
        val geometryPerpDistanceMetres: Double?,
        val validationNote: String
    )

    /**
     * Rebuilds the complete consolidated [ProjectCalibrationSnapshot] from all attached project files
     * and existing persisted project calibration records.
     */
    fun consolidate(
        project: ManagedProject,
        attachedRoutes: List<RouteData>,
        existingCalibrations: Map<String, KmzManualCalibration> = project.calibrations,
        nowMs: Long = System.currentTimeMillis()
    ): ProjectCalibrationSnapshot {
        val allowedRouteIds = project.associatedRouteIds.toSet()
        // Strict project isolation: only inspect routes genuinely attached to this project.
        val projectRoutes = attachedRoutes
            .filter { it.id in allowedRouteIds }
            .distinctBy { it.id }
            .sortedByDescending { it.id == project.primaryRouteId }
        val routeById = projectRoutes.associateBy { it.id }

        val markerKeys = LinkedHashSet<String>()
        val equationsById = LinkedHashMap<String, ProjectCalibrationEquationRecord>()
        val equationCountByRoute = mutableMapOf<String, Int>()
        val markerCountByRoute = mutableMapOf<String, Int>()
        val validCandidates = mutableListOf<CandidateRecord>()
        val candidateCountByRoute = mutableMapOf<String, Int>()

        // 1. Collect markers, equations, and embedded calibrations from ALL attached KMZ/KML files.
        for (route in projectRoutes) {
            val isPrimary = route.id == project.primaryRouteId
            val isCentrelineFile = isCentrelineRoute(route)

            // Valid chainage markers (deduplicated per project by rounded coordinate + chainage)
            var validMarkersInFile = 0
            for (marker in route.markers) {
                if (!LocationTracker.isValidCoordinate(marker.point.latitude, marker.point.longitude)) continue
                if (marker.chainage.metres < 0L) continue
                validMarkersInFile++
                val key = buildMarkerDedupKey(marker.chainage.metres, marker.point)
                markerKeys.add(key)
            }
            markerCountByRoute[route.id] = validMarkersInFile

            // Chainage equations from diagnostics and alignment geometry
            var fileEqCount = 0
            route.diagnostics?.chainageEquations.orEmpty().forEachIndexed { idx, rawEq ->
                val clean = rawEq.trim()
                if (clean.isNotEmpty()) {
                    val eqId = "${route.id}::diag::$idx::${clean.hashCode()}"
                    if (equationsById.putIfAbsent(
                            eqId,
                            ProjectCalibrationEquationRecord(
                                id = eqId,
                                sourceRouteId = route.id,
                                sourceFileName = route.fileName,
                                description = clean
                            )
                        ) == null
                    ) {
                        fileEqCount++
                    }
                }
            }
            for (align in route.alignments) {
                if (align.points.size < 2) continue
                val cached = ChainageMatcher.getOrCreateCachedGeometry(align, route.markers)
                if (cached.mappedMarkers.size < 2) continue
                val spanEquations = KmzCalibrationEngine.detectSpanEquations(
                    cached = cached,
                    startDistAlongM = 0.0,
                    endDistAlongM = cached.totalLengthM,
                    minDiscrepancyMetres = 15.0
                )
                for (eq in spanEquations) {
                    val eqId = "${route.id}::${align.id}::${eq.fromChainageMetres}->${eq.toChainageMetres}"
                    if (equationsById.putIfAbsent(
                            eqId,
                            ProjectCalibrationEquationRecord(
                                id = eqId,
                                sourceRouteId = route.id,
                                sourceFileName = route.fileName,
                                alignmentId = align.id,
                                alignmentName = align.name,
                                description = eq.summary,
                                fromChainageMetres = eq.fromChainageMetres,
                                toChainageMetres = eq.toChainageMetres,
                                discrepancyMetres = eq.discrepancyMetres
                            )
                        ) == null
                    ) {
                        fileEqCount++
                    }
                }
            }
            equationCountByRoute[route.id] = fileEqCount

            // Embedded calibrations stored inside this KMZ/KML file
            for (embedded in route.embeddedCalibrations) {
                if (!matchesProjectScope(embedded.projectId, project)) continue
                val validation = KmzCalibrationEngine.validateImportedCalibration(
                    calibration = embedded,
                    routeData = route,
                    activeProjectId = resolveValidationProjectId(embedded.projectId, project),
                    activeLaneOrDirection = embedded.laneOrDirection.takeIf { it.isNotBlank() }
                )
                if (!validation.isValid) continue

                val bound = KmzCalibrationEngine.bindValidatedImportedCalibration(embedded, route, validation)
                    .copy(
                        projectId = project.id,
                        routeId = route.id,
                        routeFileName = route.fileName,
                        isFromProjectConsolidation = true
                    )
                val targetAlign = KmzCalibrationEngine.resolveEffectiveAlignment(
                    routeData = route,
                    alignmentId = bound.alignmentId.takeIf { it.isNotBlank() },
                    alignmentName = bound.alignmentName.takeIf { it.isNotBlank() }
                )
                val perpDist = computeAnchorPerpDistance(bound, route, targetAlign)
                validCandidates.add(
                    CandidateRecord(
                        calibration = bound,
                        sourceRoute = route,
                        isPrimarySource = isPrimary,
                        isCentrelineSource = isCentrelineFile || isCentrelineAlignment(targetAlign),
                        alignmentSide = resolveSide(bound.laneOrDirection, targetAlign),
                        geometryPerpDistanceMetres = perpDist,
                        validationNote = validation.reason
                    )
                )
                candidateCountByRoute[route.id] = (candidateCountByRoute[route.id] ?: 0) + 1
            }
        }

        // 2. Collect persisted project/local calibrations whose source route is still attached to this project.
        for (cal in existingCalibrations.values.distinctBy { it.id }) {
            if (!cal.isEnabled || !cal.isVerified) continue
            if (cal.routeId !in allowedRouteIds) continue
            if (!matchesProjectScope(cal.projectId, project)) continue
            val sourceRoute = routeById[cal.routeId] ?: continue

            val targetAlign = KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = sourceRoute,
                alignmentId = cal.alignmentId.takeIf { it.isNotBlank() },
                alignmentName = cal.alignmentName.takeIf { it.isNotBlank() }
            )
            // Validate boundaries and geometry consistency before adopting
            val normStart = cal.normalizedStartChainageMetres
            val normEnd = cal.normalizedEndChainageMetres
            if (normStart >= normEnd || cal.manualReferenceMetres !in normStart..normEnd) continue

            val currentFp = KmzCalibrationEngine.computeAlignmentFingerprint(sourceRoute, targetAlign)
            val fpMatches = cal.alignmentFingerprint.isBlank() || cal.alignmentFingerprint == currentFp
            val perpDist = computeAnchorPerpDistance(cal, sourceRoute, targetAlign)
            if (!fpMatches && (perpDist == null || perpDist > CROSS_FILE_ANCHOR_PROXIMITY_METRES)) continue

            val isPrimary = sourceRoute.id == project.primaryRouteId
            val normalizedCal = cal.copy(
                projectId = project.id,
                routeFileName = cal.routeFileName.ifBlank { sourceRoute.fileName },
                alignmentId = cal.alignmentId.ifBlank { targetAlign?.id ?: sourceRoute.id },
                alignmentName = cal.alignmentName.ifBlank { targetAlign?.name ?: sourceRoute.name },
                isFromProjectConsolidation = true
            )
            validCandidates.add(
                CandidateRecord(
                    calibration = normalizedCal,
                    sourceRoute = sourceRoute,
                    isPrimarySource = isPrimary,
                    isCentrelineSource = isCentrelineRoute(sourceRoute) || isCentrelineAlignment(targetAlign),
                    alignmentSide = resolveSide(normalizedCal.laneOrDirection, targetAlign),
                    geometryPerpDistanceMetres = perpDist,
                    validationNote = if (fpMatches) "Verified against source geometry" else "Matched anchor within ${"%.1f".format(Locale.US, perpDist ?: 0.0)} m"
                )
            )
            candidateCountByRoute[sourceRoute.id] = (candidateCountByRoute[sourceRoute.id] ?: 0) + 1
        }

        // 3. Cluster matching locations to deduplicate consistent records and isolate true conflicts.
        val clusters = mutableListOf<MutableList<CandidateRecord>>()
        for (candidate in validCandidates) {
            val matchingCluster = clusters.firstOrNull { cluster ->
                cluster.any { existing -> isSameCalibrationLocation(existing, candidate) }
            }
            if (matchingCluster != null) {
                matchingCluster.add(candidate)
            } else {
                clusters.add(mutableListOf(candidate))
            }
        }

        val consolidatedMap = LinkedHashMap<String, KmzManualCalibration>()
        val conflicts = mutableListOf<ProjectCalibrationConflict>()
        val conflictingIds = LinkedHashSet<String>()
        val conflictCountByRoute = mutableMapOf<String, Int>()
        var duplicateCount = 0

        for (cluster in clusters) {
            if (cluster.isEmpty()) continue
            val first = cluster.first()
            val hasConflict = cluster.any { item ->
                abs(item.calibration.offsetMetres - first.calibration.offsetMetres) > DUPLICATE_OFFSET_TOLERANCE_METRES ||
                    abs(item.calibration.manualReferenceMetres - first.calibration.manualReferenceMetres) > DUPLICATE_CHAINAGE_TOLERANCE_METRES
            }

            if (!hasConflict) {
                // Deduplicate identical/consistent records without losing the best verified source reference.
                val uniqueById = cluster.distinctBy { "${it.calibration.routeId}|${it.calibration.id}|${it.calibration.sourceOrigin}" }
                if (cluster.size > 1) {
                    duplicateCount += (cluster.size - 1)
                }
                val winner = selectCanonicalRecord(uniqueById)
                val key = KmzCalibrationEngine.recordStorageKey(winner.calibration)
                consolidatedMap[key] = winner.calibration
            } else {
                // Conflict detected: NEVER overwrite arbitrarily and NEVER apply conflicting corrections together.
                val distinctEntries = cluster
                    .distinctBy { "${it.calibration.routeId}|${it.calibration.alignmentId}|${it.calibration.originalKmzMetres}|${it.calibration.manualReferenceMetres}|${it.calibration.sourceOrigin}" }
                val conflictEntries = distinctEntries.map { rec ->
                    conflictingIds.add(rec.calibration.id)
                    conflictCountByRoute[rec.sourceRoute.id] = (conflictCountByRoute[rec.sourceRoute.id] ?: 0) + 1
                    ProjectCalibrationConflictEntry(
                        calibrationId = rec.calibration.id,
                        sourceRouteId = rec.sourceRoute.id,
                        sourceFileName = rec.sourceRoute.fileName,
                        alignmentId = rec.calibration.alignmentId,
                        alignmentName = rec.calibration.alignmentName,
                        originalKmzMetres = rec.calibration.originalKmzMetres,
                        manualReferenceMetres = rec.calibration.manualReferenceMetres,
                        offsetMetres = rec.calibration.offsetMetres,
                        sourceOrigin = rec.calibration.sourceOrigin,
                        isPrimarySource = rec.isPrimarySource,
                        updatedAtMs = rec.calibration.updatedAtMs,
                        validationNote = rec.validationNote
                    )
                }
                // Also block any duplicate IDs inside the same cluster
                cluster.forEach { conflictingIds.add(it.calibration.id) }

                val sideKey = first.alignmentSide ?: "CENTERLINE"
                val chainageBucket = first.calibration.originalKmzMetres
                val offsetsSummary = conflictEntries
                    .map { "${it.sourceFileName.ifBlank { it.sourceRouteId }}: ${if (it.offsetMetres >= 0) "+" else ""}${it.offsetMetres}m" }
                    .distinct()
                    .joinToString(" vs ")
                val conflictId = "${project.id}::${sideKey}::$chainageBucket"
                conflicts.add(
                    ProjectCalibrationConflict(
                        id = conflictId,
                        projectId = project.id,
                        alignmentKey = sideKey,
                        chainageMetres = chainageBucket,
                        records = conflictEntries,
                        reason = "Conflicting corrections at $sideKey ${first.calibration.formattedOriginalKmz} ($offsetsSummary)"
                    )
                )
            }
        }

        // 4. Build per-file contribution records (count unique non-conflicting records per source file).
        val validCountByRoute = consolidatedMap.values.groupingBy { it.routeId }.eachCount()
        val contributions = projectRoutes.map { route ->
            ProjectCalibrationFileContribution(
                routeId = route.id,
                fileName = route.fileName,
                isPrimary = route.id == project.primaryRouteId,
                isCentreline = isCentrelineRoute(route),
                markerCount = markerCountByRoute[route.id] ?: 0,
                validCalibrationCount = validCountByRoute[route.id] ?: 0,
                equationCount = equationCountByRoute[route.id] ?: 0,
                conflictCount = conflictCountByRoute[route.id] ?: 0
            )
        }

        val status = if (conflicts.isNotEmpty()) {
            ProjectCalibrationStatus.CONFLICT
        } else {
            ProjectCalibrationStatus.ACTIVE
        }

        return ProjectCalibrationSnapshot(
            projectId = project.id,
            status = status,
            fileCount = projectRoutes.size,
            totalValidCalibrationCount = consolidatedMap.size,
            totalMarkerReferenceCount = markerKeys.size,
            totalEquationCount = equationsById.size,
            duplicateCount = duplicateCount,
            conflicts = conflicts,
            equations = equationsById.values.toList(),
            fileContributions = contributions,
            conflictingCalibrationIds = conflictingIds,
            consolidatedCalibrations = consolidatedMap,
            lastUpdatedAtMs = nowMs
        )
    }

    private fun selectCanonicalRecord(candidates: List<CandidateRecord>): CandidateRecord {
        return candidates.maxWith(
            compareBy<CandidateRecord> {
                // 1. Prefer user-edited / local verified records over raw embedded duplicates
                if (it.calibration.sourceOrigin == CalibrationSourceOrigin.LOCAL) 1 else 0
            }.thenBy {
                if (it.calibration.isManuallyAdjusted) 1 else 0
            }.thenBy {
                // 2. Prefer Primary file when local/embedded rank ties
                if (it.isPrimarySource) 1 else 0
            }.thenBy {
                // 3. Prefer closer geometric anchor fit
                -(it.geometryPerpDistanceMetres ?: 999.0)
            }.thenBy {
                it.calibration.updatedAtMs
            }
        )
    }

    private fun isSameCalibrationLocation(a: CandidateRecord, b: CandidateRecord): Boolean {
        // Opposite dedicated carriageways (LHS vs RHS) are independent parallel references.
        if (a.alignmentSide != null && b.alignmentSide != null && a.alignmentSide != b.alignmentSide) {
            return false
        }
        val chDelta = abs(a.calibration.originalKmzMetres - b.calibration.originalKmzMetres)
        if (chDelta > DUPLICATE_CHAINAGE_TOLERANCE_METRES) {
            return false
        }
        // Same source file & alignment
        if (a.calibration.routeId == b.calibration.routeId &&
            a.calibration.alignmentId == b.calibration.alignmentId
        ) {
            return true
        }
        // Cross-file comparison requires physical proximity when both anchors exist
        val latA = a.calibration.anchorLatitude
        val lngA = a.calibration.anchorLongitude
        val latB = b.calibration.anchorLatitude
        val lngB = b.calibration.anchorLongitude
        if (latA != null && lngA != null && latB != null && lngB != null) {
            val distM = GeoUtils.distanceMetres(GeoPoint(latA, lngA), GeoPoint(latB, lngB))
            return distM <= CROSS_FILE_ANCHOR_PROXIMITY_METRES
        }
        // Without GPS anchors on both records, only match when one is a centreline reference
        // or their alignment names clearly match (avoid blind merging of unrelated alignments).
        val sameAlignName = a.calibration.alignmentName.isNotBlank() &&
            a.calibration.alignmentName.equals(b.calibration.alignmentName, ignoreCase = true)
        return sameAlignName || (a.isCentrelineSource && b.isCentrelineSource)
    }

    private fun matchesProjectScope(recordProjectId: String, project: ManagedProject): Boolean {
        val clean = recordProjectId.trim()
        if (clean.isEmpty()) return true
        if (clean.equals(project.id.trim(), ignoreCase = true)) return true
        if (project.projectCode.isNotBlank() && clean.equals(project.projectCode.trim(), ignoreCase = true)) return true
        return false
    }

    private fun resolveValidationProjectId(recordProjectId: String, project: ManagedProject): String {
        val clean = recordProjectId.trim()
        return when {
            clean.isEmpty() -> project.id
            clean.equals(project.projectCode.trim(), ignoreCase = true) -> project.projectCode
            else -> project.id
        }
    }

    private fun resolveSide(laneOrDirection: String?, alignment: RouteAlignment?): String? {
        return KmzCalibrationEngine.extractCarriagewaySide(laneOrDirection)
            ?: KmzCalibrationEngine.extractCarriagewaySide(alignment?.carriagewayType)
            ?: KmzCalibrationEngine.extractCarriagewaySide(alignment?.name)
    }

    private fun isCentrelineRoute(route: RouteData): Boolean {
        if (CENTRELINE_NAME_REGEX.containsMatchIn(route.fileName) ||
            CENTRELINE_NAME_REGEX.containsMatchIn(route.name)
        ) {
            return true
        }
        return route.alignments.any { isCentrelineAlignment(it) }
    }

    private fun isCentrelineAlignment(alignment: RouteAlignment?): Boolean {
        if (alignment == null) return false
        val cw = alignment.carriagewayType.trim().uppercase(Locale.ROOT)
        if (cw == "MAIN" || cw == "BHS") return true
        return CENTRELINE_NAME_REGEX.containsMatchIn(alignment.name)
    }

    private fun computeAnchorPerpDistance(
        calibration: KmzManualCalibration,
        routeData: RouteData,
        alignment: RouteAlignment?
    ): Double? {
        val lat = calibration.anchorLatitude ?: return null
        val lng = calibration.anchorLongitude ?: return null
        if (alignment == null || alignment.points.size < 2) return null
        val projected = KmzCalibrationEngine.resolveAlignmentPositionFromGps(
            routeData = routeData,
            alignment = alignment,
            gpsPoint = GeoPoint(lat, lng),
            gpsAccuracy = calibration.gpsAccuracyAtCalibrationMetres
        ) ?: return null
        return projected.parallelOffset?.perpendicularDistanceMetres?.takeIf { it.isFinite() }
    }

    private fun buildMarkerDedupKey(chainageMetres: Long, point: GeoPoint): String {
        // Group identical markers at ~1m precision
        val latKey = (point.latitude * 100_000.0).toLong()
        val lngKey = (point.longitude * 100_000.0).toLong()
        return "$chainageMetres|$latKey|$lngKey"
    }
}
