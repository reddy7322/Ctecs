package com.example.geo

import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.AutoProjectEvaluationState
import com.example.model.AutoProjectMatchStatus
import com.example.model.AutoProjectSwitchingSettings
import com.example.model.GeoPoint
import com.example.model.RouteData
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Candidate project alignment input fed into [AutoProjectDetector].
 * Contains ONLY genuine KMZ/KML LineString/MultiLineString alignment routes belonging to the project.
 */
data class AutoProjectCandidate(
    val projectId: String,
    val projectName: String,
    val projectCode: String = "",
    val routes: List<RouteData> = emptyList(),
    val geometryVersion: Long = 0L
) {
    val displayLabel: String
        get() = projectCode.trim().ifBlank { projectName.trim() }.ifBlank { projectId }
}

/**
 * Cached bounding-box indexed geometry for a single project's valid LineString / MultiLineString segments.
 */
private class CachedProjectAlignmentSet(
    val projectId: String,
    val geometryVersion: Long,
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
    val alignments: List<CachedPolyline>
)

private class CachedPolyline(
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
    val points: List<GeoPoint>
)

/**
 * Lightweight, spatial-indexed automatic project detection & switching engine.
 *
 * Guarantees:
 * - Uses actual shortest perpendicular geodesic distance to valid KMZ/KML LineString/MultiLineString
 *   alignment segments (never centroids, markers, filenames, or bounding-box centers).
 * - Default detection radius: 10 KM (configurable via [AutoProjectSwitchingSettings]).
 * - Caches parsed alignment geometry and pre-filters with project + polyline bounding boxes.
 * - Recalculates only on meaningful GPS movement or catalog/geometry revision changes.
 * - Requires consecutive reliable GPS fixes beating the active project by [AutoProjectSwitchingSettings.switchingMarginMetres]
 *   before switching, eliminating corridor ping-pong and GPS jitter flips.
 * - Respects disabled auto-switch and temporary manual selection override cleanly.
 * - Never invents a match when GPS is missing/poor/stale or no alignment is within radius.
 */
class AutoProjectDetector {

    private val geometryCache = ConcurrentHashMap<String, CachedProjectAlignmentSet>()

    private var lastEvaluatedPoint: GeoPoint? = null
    private var lastCatalogSignature: Int = 0
    private var lastActiveProjectId: String? = null
    private var lastEvaluation: AutoProjectEvaluationState = AutoProjectEvaluationState()

    // Candidate switch hysteresis
    private var pendingCandidateProjectId: String? = null
    private var pendingCandidateCount: Int = 0
    private var lastSwitchTimestampMs: Long = 0L
    private var lastSwitchedProjectId: String? = null
    private var lastEvaluatedFixTimeMs: Long = Long.MIN_VALUE

    // Temporary manual override respect policy
    private var manualOverrideProjectId: String? = null
    private var manualOverrideAnchorPoint: GeoPoint? = null
    private var manualOverrideTimestampMs: Long = 0L

    @Synchronized
    fun currentState(): AutoProjectEvaluationState = lastEvaluation

    @Synchronized
    fun clearCache() {
        geometryCache.clear()
        lastCatalogSignature = 0
        lastEvaluatedPoint = null
    }

    @Synchronized
    fun invalidateProject(projectId: String) {
        geometryCache.remove(projectId)
        lastCatalogSignature = 0
        lastEvaluatedPoint = null
    }

    /**
     * Records an explicit user manual project selection so auto-switching temporarily respects it
     * while the user stays near that project (or until they move significantly closer to another corridor).
     */
    @Synchronized
    fun onManualProjectSelected(
        projectId: String,
        currentPoint: GeoPoint?,
        nowMs: Long = System.currentTimeMillis()
    ) {
        manualOverrideProjectId = projectId
        manualOverrideAnchorPoint = currentPoint
        manualOverrideTimestampMs = nowMs
        pendingCandidateProjectId = null
        pendingCandidateCount = 0
        lastSwitchedProjectId = null
        lastEvaluatedPoint = null
    }

    @Synchronized
    fun clearManualOverride() {
        manualOverrideProjectId = null
        manualOverrideAnchorPoint = null
        manualOverrideTimestampMs = 0L
    }

    @Synchronized
    fun reset() {
        geometryCache.clear()
        lastEvaluatedPoint = null
        lastCatalogSignature = 0
        lastActiveProjectId = null
        pendingCandidateProjectId = null
        pendingCandidateCount = 0
        lastSwitchTimestampMs = 0L
        lastSwitchedProjectId = null
        lastEvaluatedFixTimeMs = Long.MIN_VALUE
        manualOverrideProjectId = null
        manualOverrideAnchorPoint = null
        manualOverrideTimestampMs = 0L
        lastEvaluation = AutoProjectEvaluationState()
    }

    /**
     * Evaluates all saved project candidates against the current GPS fix.
     *
     * Returns an [AutoProjectEvaluationState] whose [AutoProjectEvaluationState.shouldSwitchToProjectId]
     * is non-null ONLY when an automatic switch has passed all reliability, radius, margin, and stability checks.
     */
    @Synchronized
    fun evaluate(
        locationState: LocationState?,
        candidates: List<AutoProjectCandidate>,
        activeProjectId: String?,
        settings: AutoProjectSwitchingSettings = AutoProjectSwitchingSettings(),
        nowMs: Long = System.currentTimeMillis()
    ): AutoProjectEvaluationState {
        val activeCandidate = candidates.firstOrNull { it.projectId == activeProjectId }
        val activeLabel = activeCandidate?.displayLabel?.uppercase(Locale.ROOT)
        val radiusM = settings.sanitizedRadiusMetres
        val marginM = settings.sanitizedSwitchingMarginMetres
        val requiredSamples = settings.sanitizedStabilitySamples

        if (!settings.enabled) {
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            val text = if (!activeLabel.isNullOrBlank()) "$activeLabel · ACTIVE" else ""
            return AutoProjectEvaluationState(
                status = AutoProjectMatchStatus.DISABLED,
                activeProjectId = activeProjectId,
                activeProjectName = activeCandidate?.projectName,
                compactStatusText = text,
                lastSwitchTimestampMs = lastSwitchTimestampMs
            ).also { lastEvaluation = it }
        }

        // Prune removed projects from cache
        val validIds = candidates.mapTo(HashSet()) { it.projectId }
        geometryCache.keys.removeAll { it !in validIds }

        val catalogSignature = computeCatalogSignature(candidates, activeProjectId, settings)
        val gpsPoint = locationState?.point
        val isReliable = isReliableGps(locationState, settings.maxGpsAccuracyMetres, nowMs)

        if (gpsPoint == null || !isReliable) {
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            val statusText = when {
                !activeLabel.isNullOrBlank() && lastSwitchedProjectId == activeProjectId &&
                    (nowMs - lastSwitchTimestampMs) <= SWITCHED_BADGE_TTL_MS -> "$activeLabel · SWITCHED"
                gpsPoint == null -> "GPS SEARCHING"
                !activeLabel.isNullOrBlank() -> "$activeLabel · ACTIVE"
                else -> "GPS SEARCHING"
            }
            return AutoProjectEvaluationState(
                status = AutoProjectMatchStatus.GPS_SEARCHING,
                activeProjectId = activeProjectId,
                activeProjectName = activeCandidate?.projectName,
                compactStatusText = statusText,
                lastSwitchTimestampMs = lastSwitchTimestampMs
            ).also { lastEvaluation = it }
        }

        // Avoid redundant recalculation when movement is negligible and catalog is unchanged
        val prevPoint = lastEvaluatedPoint
        val fixTime = locationState.lastFixTime
        val isNewFix = fixTime <= 0L || fixTime != lastEvaluatedFixTimeMs
        val movedM = prevPoint?.let { GeoUtils.distanceMetres(it, gpsPoint) } ?: Double.MAX_VALUE
        val activeChanged = activeProjectId != lastActiveProjectId
        val catalogChanged = catalogSignature != lastCatalogSignature

        if (!catalogChanged && !activeChanged && movedM < settings.minimumRecalcMovementMetres && !isNewFix) {
            return lastEvaluation.copy(shouldSwitchToProjectId = null)
        }

        lastEvaluatedPoint = gpsPoint
        lastCatalogSignature = catalogSignature
        lastActiveProjectId = activeProjectId
        lastEvaluatedFixTimeMs = fixTime

        if (candidates.isEmpty()) {
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            return AutoProjectEvaluationState(
                status = AutoProjectMatchStatus.NO_NEARBY_ALIGNMENT,
                activeProjectId = activeProjectId,
                activeProjectName = activeCandidate?.projectName,
                compactStatusText = "NO NEARBY ALIGNMENT",
                lastSwitchTimestampMs = lastSwitchTimestampMs
            ).also { lastEvaluation = it }
        }

        // Calculate exact shortest perpendicular geodesic distance to each project's valid alignment segments
        var nearestCandidate: AutoProjectCandidate? = null
        var nearestDistM = Double.MAX_VALUE
        var activeDistM: Double? = null

        for (candidate in candidates) {
            val cachedSet = getOrBuildCache(candidate)
            if (cachedSet == null) {
                continue
            }
            val bboxLowerBound = approxDistanceToBoundsMetres(
                gpsPoint,
                cachedSet.minLat,
                cachedSet.maxLat,
                cachedSet.minLng,
                cachedSet.maxLng
            )
            // Skip projects definitively outside radius and farther than current best
            // (still compute exact distance for the active project if it is plausibly within radius)
            val isThisActive = candidate.projectId == activeProjectId
            val pruneThreshold = if (isThisActive) radiusM + marginM else minOf(radiusM, nearestDistM)
            if (bboxLowerBound > pruneThreshold + BBOX_SAFETY_BUFFER_M) {
                continue
            }

            val exactDist = shortestDistanceToProjectAlignments(gpsPoint, cachedSet) ?: continue
            if (isThisActive) {
                activeDistM = exactDist
            }
            if (exactDist <= radiusM) {
                val isStrictlyBetter = exactDist + TIE_EPSILON_M < nearestDistM
                val isTieFavoringActive = abs(exactDist - nearestDistM) <= TIE_EPSILON_M && isThisActive
                if (isStrictlyBetter || isTieFavoringActive) {
                    nearestDistM = exactDist
                    nearestCandidate = candidate
                }
            }
        }

        // Case 1: No project alignment within detection radius (default 10 KM)
        if (nearestCandidate == null) {
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            return AutoProjectEvaluationState(
                status = AutoProjectMatchStatus.NO_NEARBY_ALIGNMENT,
                activeProjectId = activeProjectId,
                activeProjectName = activeCandidate?.projectName,
                nearestProjectId = null,
                nearestProjectName = null,
                nearestDistanceMetres = null,
                activeProjectDistanceMetres = activeDistM,
                compactStatusText = "NO NEARBY ALIGNMENT",
                lastSwitchTimestampMs = lastSwitchTimestampMs
            ).also { lastEvaluation = it }
        }

        val nearestLabel = nearestCandidate.displayLabel.uppercase(Locale.ROOT)

        // Case 2: Active project is already the nearest within radius -> keep steady
        if (activeProjectId == nearestCandidate.projectId) {
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            // Once user is actually on their manually chosen project, clear override gracefully on next corridor departure
            val recentlySwitched = lastSwitchedProjectId == activeProjectId &&
                (nowMs - lastSwitchTimestampMs) <= SWITCHED_BADGE_TTL_MS
            val status = if (recentlySwitched) AutoProjectMatchStatus.SWITCHED else AutoProjectMatchStatus.ACTIVE
            val label = if (recentlySwitched) "$nearestLabel · SWITCHED" else "$nearestLabel · ACTIVE"
            return AutoProjectEvaluationState(
                status = status,
                activeProjectId = activeProjectId,
                activeProjectName = activeCandidate?.projectName ?: nearestCandidate.projectName,
                nearestProjectId = nearestCandidate.projectId,
                nearestProjectName = nearestCandidate.projectName,
                nearestDistanceMetres = nearestDistM,
                activeProjectDistanceMetres = activeDistM ?: nearestDistM,
                compactStatusText = label,
                lastSwitchTimestampMs = lastSwitchTimestampMs
            ).also { lastEvaluation = it }
        }

        // Case 3: Active project exists and is within margin of candidate -> keep current project to prevent flip-flop
        val activeWithinMargin = activeDistM != null &&
            activeDistM <= radiusM &&
            (activeDistM - nearestDistM) <= marginM
        if (activeWithinMargin) {
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            val label = if (!activeLabel.isNullOrBlank()) "$activeLabel · ACTIVE" else "NEARBY PROJECT DETECTED"
            return AutoProjectEvaluationState(
                status = AutoProjectMatchStatus.ACTIVE,
                activeProjectId = activeProjectId,
                activeProjectName = activeCandidate?.projectName,
                nearestProjectId = nearestCandidate.projectId,
                nearestProjectName = nearestCandidate.projectName,
                nearestDistanceMetres = nearestDistM,
                activeProjectDistanceMetres = activeDistM,
                compactStatusText = label,
                lastSwitchTimestampMs = lastSwitchTimestampMs
            ).also { lastEvaluation = it }
        }

        // Case 4: Respect temporary manual selection while user stays near their manual anchor
        val manualId = manualOverrideProjectId
        if (manualId != null && manualId == activeProjectId) {
            val anchor = manualOverrideAnchorPoint
            val movedFromManualM = anchor?.let { GeoUtils.distanceMetres(it, gpsPoint) } ?: Double.MAX_VALUE
            val elapsedManualMs = (nowMs - manualOverrideTimestampMs).coerceAtLeast(0L)
            val stillRespectingManual = elapsedManualMs < MANUAL_OVERRIDE_RESPECT_MS &&
                movedFromManualM < MANUAL_OVERRIDE_ESCAPE_DISTANCE_M &&
                (activeDistM == null || activeDistM <= radiusM)
            if (stillRespectingManual) {
                pendingCandidateProjectId = null
                pendingCandidateCount = 0
                val label = if (!activeLabel.isNullOrBlank()) "$activeLabel · MANUAL" else "NEARBY PROJECT DETECTED"
                return AutoProjectEvaluationState(
                    status = AutoProjectMatchStatus.MANUAL_OVERRIDE,
                    activeProjectId = activeProjectId,
                    activeProjectName = activeCandidate?.projectName,
                    nearestProjectId = nearestCandidate.projectId,
                    nearestProjectName = nearestCandidate.projectName,
                    nearestDistanceMetres = nearestDistM,
                    activeProjectDistanceMetres = activeDistM,
                    compactStatusText = label,
                    lastSwitchTimestampMs = lastSwitchTimestampMs
                ).also { lastEvaluation = it }
            } else {
                // User drove away from manual anchor or override window expired -> resume auto policy
                clearManualOverride()
            }
        }

        // Case 5: Validate candidate switch across consecutive reliable GPS readings
        if (pendingCandidateProjectId == nearestCandidate.projectId) {
            if (isNewFix || pendingCandidateCount == 0) {
                pendingCandidateCount += 1
            }
        } else {
            pendingCandidateProjectId = nearestCandidate.projectId
            pendingCandidateCount = 1
        }

        if (pendingCandidateCount >= requiredSamples) {
            val targetId = nearestCandidate.projectId
            pendingCandidateProjectId = null
            pendingCandidateCount = 0
            lastSwitchTimestampMs = nowMs
            lastSwitchedProjectId = targetId
            return AutoProjectEvaluationState(
                status = AutoProjectMatchStatus.SWITCHED,
                activeProjectId = targetId,
                activeProjectName = nearestCandidate.projectName,
                nearestProjectId = targetId,
                nearestProjectName = nearestCandidate.projectName,
                nearestDistanceMetres = nearestDistM,
                activeProjectDistanceMetres = nearestDistM,
                shouldSwitchToProjectId = targetId,
                lastSwitchTimestampMs = nowMs,
                compactStatusText = "$nearestLabel · SWITCHED"
            ).also { lastEvaluation = it }
        }

        return AutoProjectEvaluationState(
            status = AutoProjectMatchStatus.NEARBY_DETECTED,
            activeProjectId = activeProjectId,
            activeProjectName = activeCandidate?.projectName,
            nearestProjectId = nearestCandidate.projectId,
            nearestProjectName = nearestCandidate.projectName,
            nearestDistanceMetres = nearestDistM,
            activeProjectDistanceMetres = activeDistM,
            pendingCandidateProjectId = pendingCandidateProjectId,
            pendingCandidateCount = pendingCandidateCount,
            compactStatusText = "NEARBY PROJECT DETECTED",
            lastSwitchTimestampMs = lastSwitchTimestampMs
        ).also { lastEvaluation = it }
    }

    private fun getOrBuildCache(candidate: AutoProjectCandidate): CachedProjectAlignmentSet? {
        val existing = geometryCache[candidate.projectId]
        if (existing != null && existing.geometryVersion == candidate.geometryVersion) {
            return existing
        }

        val polylines = mutableListOf<CachedPolyline>()
        var projMinLat = Double.MAX_VALUE
        var projMaxLat = -Double.MAX_VALUE
        var projMinLng = Double.MAX_VALUE
        var projMaxLng = -Double.MAX_VALUE

        for (route in candidate.routes) {
            for (alignment in route.alignments) {
                val validPts = alignment.points.filter {
                    it.latitude.isFinite() && it.longitude.isFinite() &&
                        it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
                }
                if (validPts.size < 2) continue

                var aMinLat = Double.MAX_VALUE
                var aMaxLat = -Double.MAX_VALUE
                var aMinLng = Double.MAX_VALUE
                var aMaxLng = -Double.MAX_VALUE
                for (p in validPts) {
                    if (p.latitude < aMinLat) aMinLat = p.latitude
                    if (p.latitude > aMaxLat) aMaxLat = p.latitude
                    if (p.longitude < aMinLng) aMinLng = p.longitude
                    if (p.longitude > aMaxLng) aMaxLng = p.longitude
                }
                if (aMinLat < projMinLat) projMinLat = aMinLat
                if (aMaxLat > projMaxLat) projMaxLat = aMaxLat
                if (aMinLng < projMinLng) projMinLng = aMinLng
                if (aMaxLng > projMaxLng) projMaxLng = aMaxLng

                polylines.add(CachedPolyline(aMinLat, aMaxLat, aMinLng, aMaxLng, validPts))
            }
        }

        if (polylines.isEmpty()) {
            geometryCache.remove(candidate.projectId)
            return null
        }

        return CachedProjectAlignmentSet(
            projectId = candidate.projectId,
            geometryVersion = candidate.geometryVersion,
            minLat = projMinLat,
            maxLat = projMaxLat,
            minLng = projMinLng,
            maxLng = projMaxLng,
            alignments = polylines
        ).also { geometryCache[candidate.projectId] = it }
    }

    private fun shortestDistanceToProjectAlignments(
        gpsPoint: GeoPoint,
        cachedSet: CachedProjectAlignmentSet
    ): Double? {
        var bestDist = Double.MAX_VALUE
        for (poly in cachedSet.alignments) {
            val boxDist = approxDistanceToBoundsMetres(
                gpsPoint,
                poly.minLat,
                poly.maxLat,
                poly.minLng,
                poly.maxLng
            )
            if (boxDist > bestDist + BBOX_SAFETY_BUFFER_M) continue
            val pts = poly.points
            for (i in 0 until pts.size - 1) {
                val p1 = pts[i]
                val p2 = pts[i + 1]
                val proj = GeoUtils.projectPointToSegment(gpsPoint, p1, p2)
                if (proj.perpendicularDistance.isFinite() && proj.perpendicularDistance < bestDist) {
                    bestDist = proj.perpendicularDistance
                }
            }
        }
        return if (bestDist.isFinite() && bestDist < Double.MAX_VALUE) bestDist else null
    }

    private fun isReliableGps(
        locationState: LocationState?,
        maxAccuracyMetres: Float,
        nowMs: Long
    ): Boolean {
        if (locationState == null || !locationState.isUsable || locationState.point == null) return false
        val pt = locationState.point
        if (!pt.latitude.isFinite() || !pt.longitude.isFinite()) return false
        if (pt.latitude !in -90.0..90.0 || pt.longitude !in -180.0..180.0) return false
        if (locationState.status == LocationStatus.POOR_ACCURACY ||
            locationState.status == LocationStatus.DISABLED ||
            locationState.status == LocationStatus.PERMISSION_DENIED ||
            locationState.status == LocationStatus.STALE
        ) {
            return false
        }
        val acc = locationState.accuracy
        if (!acc.isFinite() || acc <= 0f || acc > maxAccuracyMetres) return false
        if (locationState.lastFixTime > 0L && nowMs > 0L) {
            val ageMs = nowMs - locationState.lastFixTime
            if (ageMs > MAX_FIX_AGE_MS) return false
        }
        return true
    }

    private fun approxDistanceToBoundsMetres(
        p: GeoPoint,
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double
    ): Double {
        val clampedLat = p.latitude.coerceIn(minLat, maxLat)
        val clampedLng = p.longitude.coerceIn(minLng, maxLng)
        if (clampedLat == p.latitude && clampedLng == p.longitude) return 0.0
        return GeoUtils.distanceMetres(p, GeoPoint(clampedLat, clampedLng))
    }

    private fun computeCatalogSignature(
        candidates: List<AutoProjectCandidate>,
        activeProjectId: String?,
        settings: AutoProjectSwitchingSettings
    ): Int {
        var hash = activeProjectId.hashCode()
        hash = 31 * hash + settings.hashCode()
        for (c in candidates) {
            hash = 31 * hash + c.projectId.hashCode()
            hash = 31 * hash + c.geometryVersion.hashCode()
            hash = 31 * hash + c.routes.size
        }
        return hash
    }

    companion object {
        private const val BBOX_SAFETY_BUFFER_M = 100.0
        private const val TIE_EPSILON_M = 1.0
        private const val MAX_FIX_AGE_MS = 30_000L
        private const val SWITCHED_BADGE_TTL_MS = 25_000L
        const val MANUAL_OVERRIDE_RESPECT_MS = 15L * 60L * 1000L
        const val MANUAL_OVERRIDE_ESCAPE_DISTANCE_M = 2_000.0
    }
}
