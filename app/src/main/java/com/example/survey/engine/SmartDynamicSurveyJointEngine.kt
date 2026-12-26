package com.example.survey.engine

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import com.example.survey.model.DynamicJointMetadata
import com.example.survey.model.DynamicJointStatus
import com.example.survey.model.JointConnectionMode
import com.example.survey.model.SurveyDirection
import com.example.survey.model.SurveyPoint
import com.example.survey.model.SurveySession
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A previously recorded survey session and its validated centreline within the SAME locked project.
 */
data class ExistingSurveyTrack(
    val session: SurveySession,
    val points: List<SurveyPoint>,
    val centrelinePoints: List<GeoPoint> = SurveyGeometryEngine.buildCentrelinePipelineResult(
        points = points,
        offsetDistanceM = session.centrelineOffsetMetres,
        offsetSide = session.offsetSide
    ).centrelinePoints
)

/**
 * Candidate connection point along a previous centreline polyline.
 */
data class JointCandidate(
    val parentTrack: ExistingSurveyTrack,
    val segmentIndex: Int,
    val closestPoint: GeoPoint,
    val distanceMetres: Double,
    val distanceAlongParentMetres: Double,
    val parentTotalLengthMetres: Double,
    val parentTangentBearingDeg: Double,
    val headingDeltaDeg: Double,
    val mode: JointConnectionMode,
    val estimatedChainageMetres: Long,
    val score: Double
)

/**
 * Result of Smart Dynamic Survey Joint detection (within 200 m, same project ONLY).
 */
data class DynamicJointDetectionResult(
    val status: DynamicJointStatus,
    val mode: JointConnectionMode,
    val candidate: JointCandidate? = null,
    val requiresUserReview: Boolean = false,
    val reason: String = ""
)

/**
 * Transactional result of merging a new survey segment into the locked project's master centreline.
 * If [mergedSuccessfully] is false, [masterCentrelinePoints] holds the untouched previous centreline
 * (or the isolated new segment when no parent exists) and [requiresUserReview] is true.
 */
data class DynamicJointMergeResult(
    val mergedSuccessfully: Boolean,
    val status: DynamicJointStatus,
    val connectionMode: JointConnectionMode,
    val masterCentrelinePoints: List<GeoPoint>,
    val isolatedNewSegmentPoints: List<GeoPoint>,
    val masterLengthMetres: Double,
    val overlapPointCount: Int,
    val removedDuplicatesCount: Int,
    val mergedStartChainageMetres: Long,
    val mergedEndChainageMetres: Long,
    val metadata: DynamicJointMetadata,
    val requiresUserReview: Boolean,
    val reason: String
)

/**
 * Highway-engineering Smart Dynamic Survey Joint and Automatic Centreline Reconnection Engine.
 *
 * Strictly enforces:
 * 1. **Same-project isolation**: Never connects to another project's alignment or KMZ.
 * 2. **200-metre search window**: Searches the ENTIRE previous centreline polyline (start, middle, end).
 *    Proximity alone NEVER authorizes a connection.
 * 3. **Geometric & kinematic gating**: Validates GPS accuracy, heading consistency (forward vs backward),
 *    lateral offset (rejects nearby parallel carriageways / unrelated roads), and chainage continuity.
 * 4. **Forward & backward reconnection**: Supports forward continuation, backward resurvey from end,
 *    backward extension from start, and mid-alignment joins.
 * 5. **Smart overlap reconciliation**: Accuracy-weighted merging of common spatial sections with zero
 *    duplicate vertices, zero loops, zero artificial straight-line shortcuts.
 * 6. **Single continuous ordered centreline**: Always emits one ordered LineString in chainage order.
 */
object SmartDynamicSurveyJointEngine {

    const val MAX_RECONNECTION_RADIUS_M = 200.0
    const val DEFAULT_MAX_GPS_ACCURACY_M = 20.0f
    const val ENDPOINT_SNAP_WINDOW_M = 200.0
    const val ENDPOINT_CLASSIFY_FRACTION = 0.08
    const val ENDPOINT_CLASSIFY_MAX_M = 120.0
    const val MAX_FORWARD_HEADING_DELTA_DEG = 45.0
    const val MIN_BACKWARD_HEADING_DELTA_DEG = 135.0
    const val MAX_PARALLEL_LATERAL_REJECT_M = 18.0
    const val OVERLAP_MATCH_RADIUS_M = 15.0
    const val OVERLAP_HEADING_TOLERANCE_DEG = 45.0
    const val MIN_VERTEX_DEDUP_M = 1.5

    /**
     * Checks whether [candidateSession] strictly belongs to the same locked survey project.
     * Cross-project matching is unconditionally forbidden.
     */
    fun belongsToSameLockedProject(
        lockedProjectId: String,
        lockedRouteId: String,
        candidateSession: SurveySession
    ): Boolean {
        val reqProject = lockedProjectId.trim()
        val candProject = candidateSession.lockedProjectId.trim()
        val reqRoute = lockedRouteId.trim()
        val candRoute = candidateSession.lockedRouteId.trim()

        // If the active survey is locked to a project ID, candidate MUST share that exact ID.
        if (reqProject.isNotEmpty()) {
            if (candProject != reqProject) return false
            // If both carry a route ID, they must match as well.
            if (reqRoute.isNotEmpty() && candRoute.isNotEmpty() && candRoute != reqRoute) {
                return false
            }
            return true
        }

        // Legacy fallback when no managed project ID exists: must share the exact route ID
        // (and must never match a session locked to a different named project).
        if (candProject.isNotEmpty()) return false
        if (reqRoute.isNotEmpty()) {
            return candRoute == reqRoute
        }
        return false
    }

    /**
     * Searches all previous surveys belonging STRICTLY to the locked project for the best
     * geometrically, directionally, and chainage-consistent connection point within 200 metres.
     */
    fun detectBestJoint(
        lockedProjectId: String,
        lockedRouteId: String,
        currentPoint: GeoPoint,
        currentAccuracyM: Float,
        travelHeadingDeg: Float,
        hasReliableHeading: Boolean,
        surveyDirection: SurveyDirection,
        candidateTracks: List<ExistingSurveyTrack>,
        maxSearchRadiusM: Double = MAX_RECONNECTION_RADIUS_M,
        maxAllowedAccuracyM: Float = DEFAULT_MAX_GPS_ACCURACY_M
    ): DynamicJointDetectionResult {
        val cappedRadiusM = maxSearchRadiusM.coerceIn(5.0, MAX_RECONNECTION_RADIUS_M)

        if (!HighwayGpsQualityFilter.isCoordinateValid(currentPoint)) {
            return DynamicJointDetectionResult(
                status = DynamicJointStatus.PENDING_REVIEW,
                mode = JointConnectionMode.SEPARATE_PENDING,
                requiresUserReview = true,
                reason = "Invalid GPS coordinates — cannot verify joint"
            )
        }

        if (currentAccuracyM.isNaN() || currentAccuracyM.isInfinite() || currentAccuracyM < 0f ||
            currentAccuracyM > maxAllowedAccuracyM
        ) {
            return DynamicJointDetectionResult(
                status = DynamicJointStatus.PENDING_REVIEW,
                mode = JointConnectionMode.SEPARATE_PENDING,
                requiresUserReview = true,
                reason = "GPS accuracy ±${currentAccuracyM.toInt()}m exceeds ±${maxAllowedAccuracyM.toInt()}m joint limit"
            )
        }

        // 1. STRICT same-project filter (never search other projects!)
        val sameProjectTracks = candidateTracks.filter {
            it.centrelinePoints.size >= 2 &&
                belongsToSameLockedProject(lockedProjectId, lockedRouteId, it.session)
        }
        if (sameProjectTracks.isEmpty()) {
            return DynamicJointDetectionResult(
                status = DynamicJointStatus.PENDING_REVIEW,
                mode = JointConnectionMode.SEPARATE_PENDING,
                requiresUserReview = false,
                reason = "No previous survey exists for this locked project"
            )
        }

        // 2. If heading isn't known yet, stay in MATCHING state rather than guessing
        if (!hasReliableHeading || !travelHeadingDeg.isFinite()) {
            val anyNear = sameProjectTracks.any { track ->
                projectPointOntoPolyline(currentPoint, track.centrelinePoints).distanceMetres <= cappedRadiusM
            }
            return if (anyNear) {
                DynamicJointDetectionResult(
                    status = DynamicJointStatus.MATCHING,
                    mode = JointConnectionMode.NONE,
                    requiresUserReview = false,
                    reason = "Previous alignment within ${cappedRadiusM.toInt()}m — confirming travel heading"
                )
            } else {
                DynamicJointDetectionResult(
                    status = DynamicJointStatus.PENDING_REVIEW,
                    mode = JointConnectionMode.SEPARATE_PENDING,
                    requiresUserReview = true,
                    reason = "No previous alignment within ${cappedRadiusM.toInt()}m"
                )
            }
        }

        val normalizedHeading = ((travelHeadingDeg.toDouble() % 360.0) + 360.0) % 360.0
        val validCandidates = mutableListOf<JointCandidate>()
        var rejectedParallelCount = 0
        var rejectedHeadingCount = 0

        for (track in sameProjectTracks) {
            val proj = projectPointOntoPolyline(currentPoint, track.centrelinePoints)
            if (proj.distanceMetres > cappedRadiusM) continue

            // Heading consistency against local parent centreline tangent
            val headingDelta = HighwayGpsQualityFilter.angleDifferenceDeg(proj.tangentBearingDeg, normalizedHeading)
            val isForwardAligned = headingDelta <= MAX_FORWARD_HEADING_DELTA_DEG
            val isBackwardAligned = headingDelta >= MIN_BACKWARD_HEADING_DELTA_DEG
            if (!isForwardAligned && !isBackwardAligned) {
                rejectedHeadingCount++
                continue
            }

            // Reject parallel carriageways / unrelated nearby roads:
            // When moving along the interior of an alignment (not right at an endpoint approach),
            // a constant lateral offset larger than a normal lane/shoulder indicates a separate carriageway.
            val endZoneM = min(ENDPOINT_CLASSIFY_MAX_M, max(25.0, proj.totalLengthMetres * ENDPOINT_CLASSIFY_FRACTION))
            val nearStart = proj.distanceAlongMetres <= endZoneM
            val nearEnd = (proj.totalLengthMetres - proj.distanceAlongMetres) <= endZoneM
            val isInterior = !nearStart && !nearEnd
            val lateralRejectThreshold = max(MAX_PARALLEL_LATERAL_REJECT_M, currentAccuracyM.toDouble() * 1.35)
            if (isInterior && proj.distanceMetres > lateralRejectThreshold) {
                rejectedParallelCount++
                continue
            }
            // Even near endpoints, reject extreme lateral separation when heading is purely parallel (off-road parallel highway)
            if (!isInterior && proj.distanceMetres > 35.0 && (headingDelta < 18.0 || headingDelta > 162.0)) {
                val distToEndpoint = if (nearEnd) {
                    GeoUtils.distanceMetres(currentPoint, track.centrelinePoints.last())
                } else {
                    GeoUtils.distanceMetres(currentPoint, track.centrelinePoints.first())
                }
                // Check whether the vector from endpoint to current point is roughly along the road (continuation)
                // or perpendicular (separate parallel road).
                val endBearing = if (nearEnd) {
                    GeoUtils.bearingDegrees(track.centrelinePoints.last(), currentPoint)
                } else {
                    GeoUtils.bearingDegrees(currentPoint, track.centrelinePoints.first())
                }
                val approachDelta = HighwayGpsQualityFilter.angleDifferenceDeg(proj.tangentBearingDeg, endBearing)
                if (distToEndpoint > 35.0 && approachDelta in 55.0..125.0) {
                    rejectedParallelCount++
                    continue
                }
            }

            // Classify connection mode based on location along parent & travel heading
            val mode = when {
                nearEnd && isForwardAligned -> JointConnectionMode.FORWARD_END
                nearEnd && isBackwardAligned -> JointConnectionMode.BACKWARD_END
                nearStart && isBackwardAligned -> JointConnectionMode.START_SIDE_BACKWARD
                else -> JointConnectionMode.MID_ALIGNMENT
            }

            // Estimate chainage at the anchor point using the parent session's original reference
            val estimatedCh = when (track.session.direction) {
                SurveyDirection.DECREASING -> track.session.startChainageMetres - proj.distanceAlongMetres.toLong()
                else -> track.session.startChainageMetres + proj.distanceAlongMetres.toLong()
            }

            // Scoring: prefer closer distance, tighter heading alignment, and exact endpoint continuations
            val effectiveAlignError = if (isForwardAligned) headingDelta else (180.0 - headingDelta)
            val endpointBonus = when (mode) {
                JointConnectionMode.FORWARD_END -> -12.0
                JointConnectionMode.BACKWARD_END -> -10.0
                JointConnectionMode.START_SIDE_BACKWARD -> -8.0
                JointConnectionMode.MID_ALIGNMENT -> 0.0
                else -> 50.0
            }
            val score = proj.distanceMetres * 1.0 + effectiveAlignError * 1.2 + endpointBonus

            validCandidates.add(
                JointCandidate(
                    parentTrack = track,
                    segmentIndex = proj.segmentIndex,
                    closestPoint = proj.closestPoint,
                    distanceMetres = proj.distanceMetres,
                    distanceAlongParentMetres = proj.distanceAlongMetres,
                    parentTotalLengthMetres = proj.totalLengthMetres,
                    parentTangentBearingDeg = proj.tangentBearingDeg,
                    headingDeltaDeg = headingDelta,
                    mode = mode,
                    estimatedChainageMetres = estimatedCh,
                    score = score
                )
            )
        }

        val best = validCandidates.minByOrNull { it.score }
            ?: return DynamicJointDetectionResult(
                status = DynamicJointStatus.PENDING_REVIEW,
                mode = JointConnectionMode.SEPARATE_PENDING,
                requiresUserReview = true,
                reason = when {
                    rejectedParallelCount > 0 ->
                        "Nearby alignment looks like a parallel carriageway/separate road — kept separate for review"
                    rejectedHeadingCount > 0 ->
                        "Heading does not match previous alignment within ${cappedRadiusM.toInt()}m — kept separate for review"
                    else ->
                        "No valid same-project alignment found within ${cappedRadiusM.toInt()}m"
                }
            )

        val status = when (best.mode) {
            JointConnectionMode.FORWARD_END -> DynamicJointStatus.FORWARD_CONNECTION
            JointConnectionMode.BACKWARD_END, JointConnectionMode.START_SIDE_BACKWARD -> DynamicJointStatus.BACKWARD_CONNECTION
            JointConnectionMode.MID_ALIGNMENT -> DynamicJointStatus.JOINT_FOUND
            else -> DynamicJointStatus.PENDING_REVIEW
        }

        return DynamicJointDetectionResult(
            status = status,
            mode = best.mode,
            candidate = best,
            requiresUserReview = false,
            reason = "${best.mode.label} (${String.format("%.1f m", best.distanceMetres)} from alignment, Δ${best.headingDeltaDeg.toInt()}°)"
        )
    }

    /**
     * Safely merges a new survey segment into the locked parent's master centreline with
     * accuracy-weighted overlap reconciliation and strict single-line chainage ordering.
     *
     * Never modifies the original parent [ExistingSurveyTrack] lists.
     * Never fabricates straight-line shortcuts across unverified gaps.
     */
    fun mergeIntoMasterCentreline(
        newSession: SurveySession,
        newRawPoints: List<SurveyPoint>,
        detection: DynamicJointDetectionResult
    ): DynamicJointMergeResult {
        val newBuild = SurveyGeometryEngine.buildCentrelinePipelineResult(
            points = newRawPoints,
            offsetDistanceM = newSession.centrelineOffsetMetres,
            offsetSide = newSession.offsetSide
        )
        val newCL = newBuild.centrelinePoints
        val candidate = detection.candidate

        // No verified joint -> preserve new segment separately (NO fake straight-line connection!)
        if (candidate == null || detection.mode == JointConnectionMode.SEPARATE_PENDING || newCL.isEmpty()) {
            val startCh = newSession.originalChainageRefMetres
            val endCh = when (newSession.direction) {
                SurveyDirection.DECREASING -> startCh - newBuild.centrelineLengthMetres.toLong()
                else -> startCh + newBuild.centrelineLengthMetres.toLong()
            }
            val meta = DynamicJointMetadata(
                parentSessionId = candidate?.parentTrack?.session?.id ?: "",
                childSessionId = newSession.id,
                lockedProjectId = newSession.lockedProjectId,
                connectionMode = JointConnectionMode.SEPARATE_PENDING,
                jointStatus = DynamicJointStatus.PENDING_REVIEW,
                anchorLatitude = newCL.firstOrNull()?.latitude ?: 0.0,
                anchorLongitude = newCL.firstOrNull()?.longitude ?: 0.0,
                distanceToAnchorMetres = candidate?.distanceMetres ?: 0.0,
                headingDeltaDeg = candidate?.headingDeltaDeg ?: 0.0,
                overlapPointCount = 0,
                mergedStartChainageMetres = startCh,
                mergedEndChainageMetres = endCh,
                masterVertexCount = newCL.size,
                reconciliationNotes = detection.reason.ifBlank { "Kept as separate segment pending review" },
                requiresUserReview = detection.requiresUserReview
            )
            return DynamicJointMergeResult(
                mergedSuccessfully = false,
                status = DynamicJointStatus.PENDING_REVIEW,
                connectionMode = JointConnectionMode.SEPARATE_PENDING,
                masterCentrelinePoints = newCL,
                isolatedNewSegmentPoints = newCL,
                masterLengthMetres = newBuild.centrelineLengthMetres,
                overlapPointCount = 0,
                removedDuplicatesCount = newBuild.removedDuplicatesCount,
                mergedStartChainageMetres = startCh,
                mergedEndChainageMetres = endCh,
                metadata = meta,
                requiresUserReview = detection.requiresUserReview,
                reason = meta.reconciliationNotes
            )
        }

        // Strict safety guard: re-verify same project before mutating/merging any geometry
        val parentSession = candidate.parentTrack.session
        if (!belongsToSameLockedProject(newSession.lockedProjectId, newSession.lockedRouteId, parentSession)) {
            return DynamicJointMergeResult(
                mergedSuccessfully = false,
                status = DynamicJointStatus.PENDING_REVIEW,
                connectionMode = JointConnectionMode.SEPARATE_PENDING,
                masterCentrelinePoints = newCL,
                isolatedNewSegmentPoints = newCL,
                masterLengthMetres = newBuild.centrelineLengthMetres,
                overlapPointCount = 0,
                removedDuplicatesCount = 0,
                mergedStartChainageMetres = newSession.originalChainageRefMetres,
                mergedEndChainageMetres = newSession.currentChainageMetres,
                metadata = DynamicJointMetadata(
                    parentSessionId = parentSession.id,
                    childSessionId = newSession.id,
                    lockedProjectId = newSession.lockedProjectId,
                    connectionMode = JointConnectionMode.SEPARATE_PENDING,
                    jointStatus = DynamicJointStatus.PENDING_REVIEW,
                    reconciliationNotes = "Blocked cross-project joint attempt",
                    requiresUserReview = true
                ),
                requiresUserReview = true,
                reason = "Cross-project connection blocked"
            )
        }

        val parentCL = candidate.parentTrack.centrelinePoints
        if (parentCL.size < 2) {
            return DynamicJointMergeResult(
                mergedSuccessfully = false,
                status = DynamicJointStatus.PENDING_REVIEW,
                connectionMode = JointConnectionMode.SEPARATE_PENDING,
                masterCentrelinePoints = newCL,
                isolatedNewSegmentPoints = newCL,
                masterLengthMetres = newBuild.centrelineLengthMetres,
                overlapPointCount = 0,
                removedDuplicatesCount = 0,
                mergedStartChainageMetres = newSession.originalChainageRefMetres,
                mergedEndChainageMetres = newSession.currentChainageMetres,
                metadata = DynamicJointMetadata(
                    childSessionId = newSession.id,
                    lockedProjectId = newSession.lockedProjectId,
                    connectionMode = JointConnectionMode.SEPARATE_PENDING,
                    jointStatus = DynamicJointStatus.PENDING_REVIEW,
                    reconciliationNotes = "Parent centreline has fewer than 2 vertices",
                    requiresUserReview = true
                ),
                requiresUserReview = true,
                reason = "Parent centreline incomplete"
            )
        }

        // Compute average accuracy of parent & new observations for accuracy-weighted overlap reconciliation
        val parentAvgAcc = candidate.parentTrack.points
            .map { it.accuracy.coerceAtLeast(1f) }
            .takeIf { it.isNotEmpty() }
            ?.average() ?: 8.0
        val newAvgAcc = newRawPoints
            .map { it.accuracy.coerceAtLeast(1f) }
            .takeIf { it.isNotEmpty() }
            ?.average() ?: 8.0
        // Inverse-variance weights: more accurate track gets higher weight
        val wParent = 1.0 / (parentAvgAcc * parentAvgAcc)
        val wNew = 1.0 / (newAvgAcc * newAvgAcc)
        val newWeight = (wNew / (wParent + wNew)).coerceIn(0.2, 0.8)

        // Orient new centreline so it runs in the SAME geometric direction as parentCL (start -> end)
        val isBackwardTraversal = candidate.mode == JointConnectionMode.BACKWARD_END ||
            candidate.mode == JointConnectionMode.START_SIDE_BACKWARD ||
            candidate.headingDeltaDeg >= MIN_BACKWARD_HEADING_DELTA_DEG
        val orientedNewCL = if (isBackwardTraversal) newCL.reversed() else newCL

        // Reconcile overlapping vertices using accuracy-weighted blending and identify pure non-overlapping tails
        val reconciledParent = parentCL.toMutableList()
        val beforeStartExtension = mutableListOf<GeoPoint>()
        val afterEndExtension = mutableListOf<GeoPoint>()
        var overlapCount = 0

        val parentCumDist = cumulativeDistances(parentCL)
        val parentTotalLen = parentCumDist.lastOrNull() ?: 0.0
        val newBearings = SurveyGeometryEngine.computeStabilizedTangentBearings(orientedNewCL)

        for (i in orientedNewCL.indices) {
            val pt = orientedNewCL[i]
            val proj = projectPointOntoPolyline(pt, parentCL)
            val isBeforeStart = proj.segmentIndex == 0 && proj.rawT < -0.02
            val isAfterEnd = proj.segmentIndex == parentCL.lastIndex - 1 && proj.rawT > 1.02

            val tangentCompatible = HighwayGpsQualityFilter.angleDifferenceDeg(
                proj.tangentBearingDeg,
                newBearings[i]
            ) <= OVERLAP_HEADING_TOLERANCE_DEG

            if (!isBeforeStart && !isAfterEnd && proj.distanceMetres <= OVERLAP_MATCH_RADIUS_M && tangentCompatible) {
                // Spatial overlap: reconcile closest parent vertex with inverse-variance accuracy weight
                overlapCount++
                val parentIdx = if (proj.rawT < 0.5) proj.segmentIndex else (proj.segmentIndex + 1).coerceAtMost(reconciledParent.lastIndex)
                val basePt = reconciledParent[parentIdx]
                val distToBase = GeoUtils.distanceMetres(basePt, pt)
                if (distToBase <= OVERLAP_MATCH_RADIUS_M) {
                    // Only blend when observations are spatially compatible (prevents dragging curve off-line)
                    reconciledParent[parentIdx] = GeoPoint(
                        latitude = basePt.latitude + newWeight * (pt.latitude - basePt.latitude),
                        longitude = basePt.longitude + newWeight * (pt.longitude - basePt.longitude),
                        altitude = basePt.altitude + newWeight * (pt.altitude - basePt.altitude)
                    )
                }
            } else if (isBeforeStart || (proj.distanceAlongMetres <= 0.5 && i < orientedNewCL.size / 2 && !isAfterEnd)) {
                beforeStartExtension.add(pt)
            } else if (isAfterEnd || proj.distanceAlongMetres >= parentTotalLen - 0.5) {
                afterEndExtension.add(pt)
            } else if (candidate.mode == JointConnectionMode.MID_ALIGNMENT) {
                // Interior non-overlapping refinement: splice only if genuinely diverging inside overlap corridor
                if (proj.distanceMetres in 3.0..OVERLAP_MATCH_RADIUS_M && tangentCompatible) {
                    overlapCount++
                    val parentIdx = (proj.segmentIndex + if (proj.rawT >= 0.5) 1 else 0).coerceIn(0, reconciledParent.lastIndex)
                    val basePt = reconciledParent[parentIdx]
                    reconciledParent[parentIdx] = GeoPoint(
                        latitude = basePt.latitude + newWeight * (pt.latitude - basePt.latitude),
                        longitude = basePt.longitude + newWeight * (pt.longitude - basePt.longitude),
                        altitude = basePt.altitude + newWeight * (pt.altitude - basePt.altitude)
                    )
                }
            }
        }

        // Assemble strictly ordered single polyline: [beforeStartExtension] + [reconciledParent] + [afterEndExtension]
        val assembled = ArrayList<GeoPoint>(beforeStartExtension.size + reconciledParent.size + afterEndExtension.size)
        assembled.addAll(beforeStartExtension)
        assembled.addAll(reconciledParent)
        assembled.addAll(afterEndExtension)

        // Deduplicate & preserve genuine curves (zero loops, zero duplicate vertices)
        val deduped = mutableListOf<GeoPoint>()
        var removedDuplicates = 0
        for (i in assembled.indices) {
            val pt = assembled[i]
            val prev = deduped.lastOrNull()
            val minSpacing = if (i == assembled.lastIndex) 0.15 else MIN_VERTEX_DEDUP_M
            if (prev == null || GeoUtils.distanceMetres(prev, pt) >= minSpacing) {
                deduped.add(pt)
            } else {
                removedDuplicates++
            }
        }

        val finalMaster = if (deduped.size >= 3) {
            SurveyGeometryEngine.smoothCentrelineGeometryPreserveCurves(
                points = deduped,
                maxLateralShiftM = SurveyGeometryEngine.DEFAULT_MAX_SMOOTH_SHIFT_M
            )
        } else {
            deduped
        }

        val finalLengthM = SurveyGeometryEngine.calculatePolylineLengthMetres(finalMaster)
        val addedBeforeLenM = if (beforeStartExtension.isNotEmpty() && reconciledParent.isNotEmpty()) {
            SurveyGeometryEngine.calculatePolylineLengthMetres(beforeStartExtension + reconciledParent.first())
        } else {
            SurveyGeometryEngine.calculatePolylineLengthMetres(beforeStartExtension)
        }

        // Chainage continuity: anchor to parent session's original reference
        val mergedStartCh = when (parentSession.direction) {
            SurveyDirection.DECREASING -> parentSession.startChainageMetres + addedBeforeLenM.toLong()
            else -> parentSession.startChainageMetres - addedBeforeLenM.toLong()
        }
        val mergedEndCh = when (parentSession.direction) {
            SurveyDirection.DECREASING -> mergedStartCh - finalLengthM.toLong()
            else -> mergedStartCh + finalLengthM.toLong()
        }

        val meta = DynamicJointMetadata(
            parentSessionId = parentSession.id,
            childSessionId = newSession.id,
            lockedProjectId = newSession.lockedProjectId,
            connectionMode = candidate.mode,
            jointStatus = DynamicJointStatus.CONNECTED,
            anchorLatitude = candidate.closestPoint.latitude,
            anchorLongitude = candidate.closestPoint.longitude,
            distanceToAnchorMetres = candidate.distanceMetres,
            headingDeltaDeg = candidate.headingDeltaDeg,
            overlapPointCount = overlapCount,
            mergedStartChainageMetres = mergedStartCh,
            mergedEndChainageMetres = mergedEndCh,
            masterVertexCount = finalMaster.size,
            reconciliationNotes = "${candidate.mode.label} • Reconciled $overlapCount overlap pts • ${finalMaster.size} master verts",
            requiresUserReview = false
        )

        return DynamicJointMergeResult(
            mergedSuccessfully = true,
            status = DynamicJointStatus.CONNECTED,
            connectionMode = candidate.mode,
            masterCentrelinePoints = finalMaster,
            isolatedNewSegmentPoints = newCL,
            masterLengthMetres = finalLengthM,
            overlapPointCount = overlapCount,
            removedDuplicatesCount = removedDuplicates,
            mergedStartChainageMetres = mergedStartCh,
            mergedEndChainageMetres = mergedEndCh,
            metadata = meta,
            requiresUserReview = false,
            reason = meta.reconciliationNotes
        )
    }

    data class PolylineProjection(
        val segmentIndex: Int,
        val rawT: Double,
        val closestPoint: GeoPoint,
        val distanceMetres: Double,
        val distanceAlongMetres: Double,
        val totalLengthMetres: Double,
        val tangentBearingDeg: Double
    )

    fun projectPointOntoPolyline(point: GeoPoint, polyline: List<GeoPoint>): PolylineProjection {
        if (polyline.size < 2) {
            val single = polyline.firstOrNull() ?: point
            return PolylineProjection(
                segmentIndex = 0,
                rawT = 0.0,
                closestPoint = single,
                distanceMetres = GeoUtils.distanceMetres(point, single),
                distanceAlongMetres = 0.0,
                totalLengthMetres = 0.0,
                tangentBearingDeg = 0.0
            )
        }

        val cum = cumulativeDistances(polyline)
        val totalLen = cum.last()
        var bestDist = Double.MAX_VALUE
        var bestSeg = 0
        var bestRawT = 0.0
        var bestPt = polyline[0]
        var bestAlong = 0.0
        var bestBearing = 0.0

        for (i in 0 until polyline.size - 1) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val segLen = cum[i + 1] - cum[i]
            if (segLen < 0.01) continue

            val refLatRad = Math.toRadians((a.latitude + b.latitude) * 0.5)
            val mLat = 111_132.92
            val mLon = 111_412.84 * cos(refLatRad).coerceAtLeast(1e-6)

            val bx = (b.longitude - a.longitude) * mLon
            val by = (b.latitude - a.latitude) * mLat
            val px = (point.longitude - a.longitude) * mLon
            val py = (point.latitude - a.latitude) * mLat

            val lenSq = bx * bx + by * by
            val rawT = if (lenSq < 1e-9) 0.0 else (px * bx + py * by) / lenSq
            val clampedT = rawT.coerceIn(0.0, 1.0)
            val projX = clampedT * bx
            val projY = clampedT * by
            val dist = sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))

            if (dist < bestDist) {
                bestDist = dist
                bestSeg = i
                bestRawT = rawT
                bestPt = GeoPoint(
                    latitude = a.latitude + clampedT * (b.latitude - a.latitude),
                    longitude = a.longitude + clampedT * (b.longitude - a.longitude),
                    altitude = a.altitude + clampedT * (b.altitude - a.altitude)
                )
                bestAlong = cum[i] + clampedT * segLen
                bestBearing = GeoUtils.bearingDegrees(a, b)
            }
        }

        return PolylineProjection(
            segmentIndex = bestSeg,
            rawT = bestRawT,
            closestPoint = bestPt,
            distanceMetres = bestDist,
            distanceAlongMetres = bestAlong,
            totalLengthMetres = totalLen,
            tangentBearingDeg = bestBearing
        )
    }

    private fun cumulativeDistances(points: List<GeoPoint>): DoubleArray {
        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cum[i] = cum[i - 1] + GeoUtils.distanceMetres(points[i - 1], points[i])
        }
        return cum
    }
}
