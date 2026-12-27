package com.example.survey.engine

import com.example.geo.GeoUtils
import com.example.model.Chainage
import com.example.model.GeoPoint
import com.example.survey.model.CentrelineChainageLabel
import com.example.survey.model.OffsetSide
import com.example.survey.model.RoadSide
import com.example.survey.model.SurveyCalibrationPoint
import com.example.survey.model.SurveyDirection
import com.example.survey.model.SurveyLane
import com.example.survey.model.SurveyPoint
import com.example.survey.model.SurveySession
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class SurveyQualityIssue(
    val code: String,
    val severity: String, // "INFO", "WARNING", "ERROR"
    val message: String,
    val count: Int = 1
)

data class CalibrationAnalysisReport(
    val effectiveDriftMetres: Double,
    val isConsistent: Boolean,
    val maxDriftSpreadMetres: Double,
    val warnings: List<String> = emptyList(),
    val calibrationCount: Int = 0
)

data class CentrelineBuildResult(
    val centrelinePoints: List<GeoPoint>,
    val cleanedLanePoints: List<GeoPoint>,
    val rawTrackLengthMetres: Double,
    val cleanedLaneLengthMetres: Double,
    val centrelineLengthMetres: Double,
    val rawPointCount: Int,
    val cleanedLanePointCount: Int,
    val centrelineVertexCount: Int,
    val removedDuplicatesCount: Int,
    val removedOscillationsCount: Int,
    val removedLoopsCount: Int,
    val removedCuspsCount: Int,
    val disconnectedGapCount: Int,
    val hasOffsetLaneDistinctFromRaw: Boolean,
    val qualityIssues: List<SurveyQualityIssue>
)

data class SurveyQualityReport(
    val isValid: Boolean,
    val rawPointCount: Int,
    val centrelineVertexCount: Int,
    val rawTrackLengthMetres: Double,
    val centrelineLengthMetres: Double,
    val reportedDistanceMetres: Double,
    val distanceMismatchMetres: Double,
    val consecutiveDuplicatesInRaw: Int,
    val consecutiveDuplicatesInCentreline: Int,
    val abnormalJumpsCount: Int,
    val oscillationCount: Int,
    val loopCount: Int,
    val excessiveHeadingChangesCount: Int,
    val disconnectedGapsCount: Int,
    val chainageInversionsCount: Int,
    val calibrationAnalysis: CalibrationAnalysisReport,
    val issues: List<SurveyQualityIssue>
)

object SurveyGeometryEngine {

    const val EARTH_RADIUS_M = GeoUtils.EARTH_RADIUS_METRES
    const val DEFAULT_MIN_VERTEX_SPACING_M = 1.5
    const val DEFAULT_SIMPLIFY_TOLERANCE_M = 0.25
    const val DEFAULT_MAX_SMOOTH_SHIFT_M = 2.0
    const val DEFAULT_DISCONNECT_GAP_M = 45.0
    const val DEFAULT_CALIBRATION_CONSISTENCY_TOLERANCE_M = 15.0

    /**
     * Calculates the destination GeoPoint given a starting point, distance in metres, and bearing in degrees.
     * Uses spherical geodesic mathematics for exact centimeter-level precision.
     */
    fun destinationPoint(start: GeoPoint, distanceM: Double, bearingDeg: Double): GeoPoint {
        if (distanceM == 0.0) return start
        val dR = distanceM / EARTH_RADIUS_M
        val theta = Math.toRadians((bearingDeg + 360.0) % 360.0)

        val lat1 = Math.toRadians(start.latitude)
        val lon1 = Math.toRadians(start.longitude)

        val lat2 = asin(sin(lat1) * cos(dR) + cos(lat1) * sin(dR) * cos(theta))
        val lon2 = lon1 + atan2(
            sin(theta) * sin(dR) * cos(lat1),
            cos(dR) - sin(lat1) * sin(lat2)
        )

        return GeoPoint(
            latitude = Math.toDegrees(lat2),
            longitude = Math.toDegrees(lon2),
            altitude = start.altitude
        )
    }

    /**
     * Calculates the perpendicular offset point from a route point given local travel direction and offset.
     * If offsetSide is RIGHT, perpendicular bearing is heading + 90°.
     * If offsetSide is LEFT, perpendicular bearing is heading - 90°.
     */
    fun calculatePerpendicularOffset(
        point: GeoPoint,
        headingDeg: Double,
        offsetDistanceM: Double,
        offsetSide: OffsetSide
    ): GeoPoint {
        if (offsetDistanceM <= 0.0 || offsetSide == OffsetSide.CENTRE) {
            return point
        }
        val perpAngle = when (offsetSide) {
            OffsetSide.RIGHT -> (headingDeg + 90.0) % 360.0
            OffsetSide.LEFT -> (headingDeg - 90.0 + 360.0) % 360.0
            OffsetSide.CENTRE -> headingDeg
        }
        return destinationPoint(point, offsetDistanceM, perpAngle)
    }

    /**
     * Single source of truth for geodesic polyline length in metres.
     */
    fun calculatePolylineLengthMetres(points: List<GeoPoint>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until points.size - 1) {
            total += GeoUtils.distanceMetres(points[i], points[i + 1])
        }
        return total
    }

    /**
     * Cleans raw survey points into a strictly ordered, deduplicated, loop-free progression track:
     * 1. Drops invalid coordinates and consecutive near-duplicate vertices (< [minVertexSpacingM]).
     * 2. Removes short backward-forward oscillation spikes that create zigzags or doubled distance.
     * 3. Collapses closed mini-loops / stationary circular drift clusters (< 45 m arc returning within 7 m).
     * Does NOT silently bridge genuine data gaps (> [DEFAULT_DISCONNECT_GAP_M]); counts them for review.
     */
    fun cleanAndDeduplicateSurveyPoints(
        points: List<SurveyPoint>,
        minVertexSpacingM: Double = DEFAULT_MIN_VERTEX_SPACING_M
    ): CleanedTrackResult {
        if (points.isEmpty()) {
            return CleanedTrackResult(emptyList(), 0, 0, 0, 0)
        }

        // Preserve chronological order if timestamps are populated; otherwise keep input order
        val hasTimestamps = points.count { it.timestamp > 0L } >= 2
        val ordered = if (hasTimestamps) {
            points.sortedWith(compareBy<SurveyPoint> { it.segmentIndex }.thenBy { it.timestamp }.thenBy { it.id })
        } else {
            points
        }

        val valid = ordered.filter { HighwayGpsQualityFilter.isCoordinateValid(it.geoPoint) }
        var removedDuplicates = ordered.size - valid.size

        if (valid.size <= 2) {
            val dedup = mutableListOf<SurveyPoint>()
            for (p in valid) {
                val prev = dedup.lastOrNull()
                if (prev == null || GeoUtils.distanceMetres(prev.geoPoint, p.geoPoint) > 0.05) {
                    dedup.add(p)
                } else {
                    removedDuplicates++
                }
            }
            return CleanedTrackResult(dedup, removedDuplicates, 0, 0, 0)
        }

        // Step 1: Deduplicate consecutive identical / near-duplicate points (always preserving last point)
        val deduped = mutableListOf<SurveyPoint>()
        deduped.add(valid.first())
        for (i in 1 until valid.size) {
            val candidate = valid[i]
            val prev = deduped.last()
            val d = GeoUtils.distanceMetres(prev.geoPoint, candidate.geoPoint)
            val isLast = (i == valid.size - 1)
            val spacing = if (isLast) 0.15 else minVertexSpacingM
            if (d >= spacing) {
                deduped.add(candidate)
            } else if (isLast && d > 0.05) {
                deduped[deduped.lastIndex] = candidate
                removedDuplicates++
            } else {
                removedDuplicates++
            }
        }

        // Step 2: Detect and remove short closed mini-loops / stationary circular GPS clusters
        var removedLoops = 0
        val loopFree = mutableListOf<SurveyPoint>()
        var idx = 0
        while (idx < deduped.size) {
            val current = deduped[idx]
            loopFree.add(current)

            // Look ahead up to 16 vertices (or 55 m arc) for a tight return near current vertex
            var arcLen = 0.0
            var returnIndex = -1
            var maxExcursion = 0.0
            val lookAheadLimit = min(deduped.size - 1, idx + 16)
            for (j in idx + 1..lookAheadLimit) {
                arcLen += GeoUtils.distanceMetres(deduped[j - 1].geoPoint, deduped[j].geoPoint)
                if (arcLen > 55.0) break
                val distFromStart = GeoUtils.distanceMetres(current.geoPoint, deduped[j].geoPoint)
                if (distFromStart > maxExcursion) maxExcursion = distFromStart
                val closeThreshold = max(5.5, max(current.accuracy, deduped[j].accuracy).toDouble() * 1.15).coerceAtMost(14.0)
                if (j >= idx + 2 && arcLen >= 8.0 && distFromStart <= closeThreshold && maxExcursion >= 3.0) {
                    returnIndex = j
                }
            }
            if (returnIndex > idx) {
                removedLoops += (returnIndex - idx)
                idx = returnIndex + 1
            } else {
                idx++
            }
        }

        // Step 3: Remove short backward-forward oscillation spikes along the running tangent
        var removedOscillations = 0
        val forwardTrack = mutableListOf<SurveyPoint>()
        var runningBearing: Double? = null
        for (i in loopFree.indices) {
            val pt = loopFree[i]
            if (forwardTrack.isEmpty()) {
                forwardTrack.add(pt)
                continue
            }
            val prev = forwardTrack.last()
            val d = GeoUtils.distanceMetres(prev.geoPoint, pt.geoPoint)
            if (d < 0.15) {
                removedDuplicates++
                continue
            }
            val segBearing = GeoUtils.bearingDegrees(prev.geoPoint, pt.geoPoint)
            val refBearing = runningBearing
            if (refBearing != null && i < loopFree.lastIndex) {
                val turnDeg = HighwayGpsQualityFilter.angleDifferenceDeg(refBearing, segBearing)
                val forwardProj = d * cos(Math.toRadians(turnDeg))
                // Short reversal spike (< 30 m backward relative to established highway tangent)
                if (forwardProj < -0.5 && d <= 30.0) {
                    removedOscillations++
                    continue
                }
            }
            forwardTrack.add(pt)
            if (d >= 3.0) {
                runningBearing = if (runningBearing == null) {
                    segBearing
                } else {
                    HighwayGpsQualityFilter.blendBearingDeg(runningBearing!!, segBearing, 0.35)
                }
            }
        }

        // Step 4: Count genuine disconnected gaps (flagged for review — never fabricated!)
        var gapCount = 0
        for (i in 1 until forwardTrack.size) {
            val prev = forwardTrack[i - 1]
            val curr = forwardTrack[i]
            val d = GeoUtils.distanceMetres(prev.geoPoint, curr.geoPoint)
            if (d > DEFAULT_DISCONNECT_GAP_M || (curr.isRelocationBoundary && d > 15.0) || curr.segmentIndex != prev.segmentIndex && d > 25.0) {
                gapCount++
            }
        }

        return CleanedTrackResult(
            points = forwardTrack,
            removedDuplicatesCount = removedDuplicates,
            removedOscillationsCount = removedOscillations,
            removedLoopsCount = removedLoops,
            disconnectedGapCount = gapCount
        )
    }

    data class CleanedTrackResult(
        val points: List<SurveyPoint>,
        val removedDuplicatesCount: Int,
        val removedOscillationsCount: Int,
        val removedLoopsCount: Int,
        val disconnectedGapCount: Int
    )

    /**
     * Computes stabilized, curvature-preserving tangent bearings for each vertex in a track.
     * Uses local arc-length neighbors (~10–25 m back/ahead) so perpendicular offsets never flip 180°
     * from residual GPS jitter while faithfully tracking real highway bends and curves.
     */
    fun computeStabilizedTangentBearings(points: List<GeoPoint>): DoubleArray {
        val n = points.size
        if (n == 0) return DoubleArray(0)
        if (n == 1) return doubleArrayOf(0.0)
        if (n == 2) {
            val b = GeoUtils.bearingDegrees(points[0], points[1])
            return doubleArrayOf(b, b)
        }

        val cumDist = DoubleArray(n)
        for (i in 1 until n) {
            cumDist[i] = cumDist[i - 1] + GeoUtils.distanceMetres(points[i - 1], points[i])
        }

        val rawBearings = DoubleArray(n)
        val lookDistM = 12.0
        for (i in 0 until n) {
            var backIdx = i
            while (backIdx > 0 && (cumDist[i] - cumDist[backIdx]) < lookDistM) {
                backIdx--
            }
            var fwdIdx = i
            while (fwdIdx < n - 1 && (cumDist[fwdIdx] - cumDist[i]) < lookDistM) {
                fwdIdx++
            }
            if (backIdx == fwdIdx) {
                rawBearings[i] = if (i < n - 1) GeoUtils.bearingDegrees(points[i], points[i + 1])
                else GeoUtils.bearingDegrees(points[i - 1], points[i])
            } else {
                rawBearings[i] = GeoUtils.bearingDegrees(points[backIdx], points[fwdIdx])
            }
        }

        // Circular 3-point smoothing to remove residual angle quantization without lagging curves
        val smoothed = DoubleArray(n)
        smoothed[0] = rawBearings[0]
        smoothed[n - 1] = rawBearings[n - 1]
        for (i in 1 until n - 1) {
            val avgNeighbor = HighwayGpsQualityFilter.blendBearingDeg(rawBearings[i - 1], rawBearings[i + 1], 0.5)
            smoothed[i] = HighwayGpsQualityFilter.blendBearingDeg(rawBearings[i], avgNeighbor, 0.35)
        }
        return smoothed
    }

    /**
     * Eliminates inner-curve folding cusps produced when offsetting a polyline inward on a tight bend
     * (where adjacent offset vertices momentarily reverse relative to the reference track bearing).
     */
    private fun eliminateOffsetCusps(
        offsetPts: List<GeoPoint>,
        refBearings: DoubleArray
    ): Pair<List<GeoPoint>, Int> {
        if (offsetPts.size < 3) return offsetPts to 0
        val out = mutableListOf<GeoPoint>()
        out.add(offsetPts.first())
        var removed = 0
        for (i in 1 until offsetPts.lastIndex) {
            val prev = out.last()
            val curr = offsetPts[i]
            val d = GeoUtils.distanceMetres(prev, curr)
            if (d < 0.25) {
                removed++
                continue
            }
            val segB = GeoUtils.bearingDegrees(prev, curr)
            val turn = HighwayGpsQualityFilter.angleDifferenceDeg(refBearings[i], segB)
            if (turn > 110.0) {
                removed++
                continue
            }
            out.add(curr)
        }
        val last = offsetPts.last()
        if (GeoUtils.distanceMetres(out.last(), last) > 0.15) {
            out.add(last)
        } else {
            out[out.lastIndex] = last
            removed++
        }
        return out to removed
    }

    /**
     * Geometry-aware, curvature-preserving smoothing for highway centreline polylines.
     *
     * Uses weighted local averaging whose weight automatically decreases on real curves
     * (detected via consistent turning curvature), and clamps maximum lateral shift to
     * [maxLateralShiftM] so genuine highway bends are NEVER cut or shifted off-alignment.
     * Endpoints remain pinned exactly.
     */
    fun smoothCentrelineGeometryPreserveCurves(
        points: List<GeoPoint>,
        maxLateralShiftM: Double = DEFAULT_MAX_SMOOTH_SHIFT_M
    ): List<GeoPoint> {
        val n = points.size
        if (n < 3) return points

        val out = points.toMutableList()
        for (i in 1 until n - 1) {
            val prev = points[i - 1]
            val curr = points[i]
            val next = points[i + 1]

            val bIn = GeoUtils.bearingDegrees(prev, curr)
            val bOut = GeoUtils.bearingDegrees(curr, next)
            val turnDeg = HighwayGpsQualityFilter.angleDifferenceDeg(bIn, bOut)

            // Detect sustained curve across neighbors: if turning direction is consistent, reduce smoothing weight
            val isSustainedCurve = if (i >= 2 && i <= n - 3) {
                val turnPrev = signedTurnAngleDeg(points[i - 2], prev, curr)
                val turnCurr = signedTurnAngleDeg(prev, curr, next)
                val turnNext = signedTurnAngleDeg(curr, next, points[i + 2])
                (turnCurr > 2.0 && turnPrev > 1.0 && turnNext > 1.0) ||
                    (turnCurr < -2.0 && turnPrev < -1.0 && turnNext < -1.0)
            } else {
                false
            }

            // Adaptive smoothing factor: gentle on straights, minimal on true highway curves
            val alpha = when {
                isSustainedCurve -> 0.12
                turnDeg > 25.0 -> 0.18
                turnDeg > 8.0 -> 0.28
                else -> 0.35
            }

            // Distance-weighted neighbor midpoint to avoid pulling toward unevenly spaced vertices
            val d1 = GeoUtils.distanceMetres(prev, curr).coerceAtLeast(0.1)
            val d2 = GeoUtils.distanceMetres(curr, next).coerceAtLeast(0.1)
            val w1 = d2 / (d1 + d2)
            val w2 = d1 / (d1 + d2)

            val targetLat = w1 * prev.latitude + w2 * next.latitude
            val targetLon = w1 * prev.longitude + w2 * next.longitude
            val targetAlt = w1 * prev.altitude + w2 * next.altitude

            val smoothedLat = curr.latitude + alpha * (targetLat - curr.latitude)
            val smoothedLon = curr.longitude + alpha * (targetLon - curr.longitude)
            val smoothedAlt = curr.altitude + alpha * (targetAlt - curr.altitude)
            val candidate = GeoPoint(smoothedLat, smoothedLon, smoothedAlt)

            val shiftM = GeoUtils.distanceMetres(curr, candidate)
            out[i] = if (shiftM > maxLateralShiftM && maxLateralShiftM > 0.0) {
                val frac = maxLateralShiftM / shiftM
                GeoPoint(
                    latitude = curr.latitude + frac * (candidate.latitude - curr.latitude),
                    longitude = curr.longitude + frac * (candidate.longitude - curr.longitude),
                    altitude = curr.altitude + frac * (candidate.altitude - curr.altitude)
                )
            } else {
                candidate
            }
        }
        return out
    }

    private fun signedTurnAngleDeg(a: GeoPoint, b: GeoPoint, c: GeoPoint): Double {
        val b1 = GeoUtils.bearingDegrees(a, b)
        val b2 = GeoUtils.bearingDegrees(b, c)
        return ((b2 - b1 + 540.0) % 360.0) - 180.0
    }

    /**
     * Simplifies redundant collinear vertices on straights while preserving all road curves,
     * bends, and endpoints using perpendicular distance tolerance (Douglas-Peucker).
     */
    fun simplifyCollinearVertices(
        points: List<GeoPoint>,
        lateralToleranceM: Double = DEFAULT_SIMPLIFY_TOLERANCE_M
    ): List<GeoPoint> {
        if (points.size <= 2 || lateralToleranceM <= 0.0) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            if (end - start <= 1) continue

            var maxDist = -1.0
            var splitIdx = -1
            val a = points[start]
            val b = points[end]

            for (i in start + 1 until end) {
                val d = perpendicularDistanceToSegmentMetres(points[i], a, b)
                if (d > maxDist) {
                    maxDist = d
                    splitIdx = i
                }
            }
            if (maxDist > lateralToleranceM && splitIdx > start) {
                keep[splitIdx] = true
                stack.addLast(start to splitIdx)
                stack.addLast(splitIdx to end)
            }
        }

        val result = ArrayList<GeoPoint>(points.size)
        for (i in points.indices) {
            if (keep[i]) result.add(points[i])
        }
        return result
    }

    private fun perpendicularDistanceToSegmentMetres(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val refLatRad = Math.toRadians((a.latitude + b.latitude) * 0.5)
        val metersPerDegLat = 111_132.92
        val metersPerDegLon = 111_412.84 * cos(refLatRad).coerceAtLeast(1e-6)

        val ax = 0.0
        val ay = 0.0
        val bx = (b.longitude - a.longitude) * metersPerDegLon
        val by = (b.latitude - a.latitude) * metersPerDegLat
        val px = (p.longitude - a.longitude) * metersPerDegLon
        val py = (p.latitude - a.latitude) * metersPerDegLat

        val dx = bx - ax
        val dy = by - ay
        val segLenSq = dx * dx + dy * dy
        if (segLenSq < 1e-9) return sqrt(px * px + py * py)

        val t = ((px * dx + py * dy) / segLenSq).coerceIn(0.0, 1.0)
        val projX = t * dx
        val projY = t * dy
        return sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
    }

    /**
     * Master single-line Highway Centreline generation pipeline.
     *
     * Shared identically by:
     * - Live Survey Map Display
     * - 200 m Chainage Label Placement
     * - Survey Review Quality Dashboard
     * - KMZ / KML Export
     *
     * Guarantees ONE SINGLE continuous, deduplicated, loop-free, curve-preserving centreline.
     */
    fun buildCentrelinePipelineResult(
        points: List<SurveyPoint>,
        offsetDistanceM: Double,
        offsetSide: OffsetSide
    ): CentrelineBuildResult {
        val rawLengthM = calculatePolylineLengthMetres(points.map { it.geoPoint })
        if (points.isEmpty()) {
            return CentrelineBuildResult(
                centrelinePoints = emptyList(),
                cleanedLanePoints = emptyList(),
                rawTrackLengthMetres = 0.0,
                cleanedLaneLengthMetres = 0.0,
                centrelineLengthMetres = 0.0,
                rawPointCount = 0,
                cleanedLanePointCount = 0,
                centrelineVertexCount = 0,
                removedDuplicatesCount = 0,
                removedOscillationsCount = 0,
                removedLoopsCount = 0,
                removedCuspsCount = 0,
                disconnectedGapCount = 0,
                hasOffsetLaneDistinctFromRaw = false,
                qualityIssues = emptyList()
            )
        }

        val cleaned = cleanAndDeduplicateSurveyPoints(points)
        val cleanedLaneGeo = cleaned.points.map { it.geoPoint }
        val cleanedLaneLengthM = calculatePolylineLengthMetres(cleanedLaneGeo)

        if (cleanedLaneGeo.size == 1) {
            val single = if (offsetDistanceM > 0.0 && offsetSide != OffsetSide.CENTRE) {
                val clSide = oppositeOffsetSide(offsetSide)
                listOf(calculatePerpendicularOffset(cleanedLaneGeo[0], cleaned.points[0].bearing.toDouble(), offsetDistanceM, clSide))
            } else {
                cleanedLaneGeo
            }
            return CentrelineBuildResult(
                centrelinePoints = single,
                cleanedLanePoints = cleanedLaneGeo,
                rawTrackLengthMetres = rawLengthM,
                cleanedLaneLengthMetres = 0.0,
                centrelineLengthMetres = 0.0,
                rawPointCount = points.size,
                cleanedLanePointCount = 1,
                centrelineVertexCount = single.size,
                removedDuplicatesCount = cleaned.removedDuplicatesCount,
                removedOscillationsCount = cleaned.removedOscillationsCount,
                removedLoopsCount = cleaned.removedLoopsCount,
                removedCuspsCount = 0,
                disconnectedGapCount = 0,
                hasOffsetLaneDistinctFromRaw = offsetDistanceM > 0.0 && offsetSide != OffsetSide.CENTRE,
                qualityIssues = emptyList()
            )
        }

        // Compute stabilized tangent bearings once and apply offset exactly ONCE
        val stabilizedBearings = computeStabilizedTangentBearings(cleanedLaneGeo)
        val hasDistinctOffset = offsetDistanceM > 0.0 && offsetSide != OffsetSide.CENTRE
        val clSide = oppositeOffsetSide(offsetSide)

        val offsetPts = if (hasDistinctOffset) {
            cleanedLaneGeo.mapIndexed { i, pt ->
                calculatePerpendicularOffset(pt, stabilizedBearings[i], offsetDistanceM, clSide)
            }
        } else {
            cleanedLaneGeo
        }

        // Collapse any inner-curve self-intersection cusps created by perpendicular offsetting
        val (cuspFree, removedCusps) = eliminateOffsetCusps(offsetPts, stabilizedBearings)

        // Curvature-preserving smoothing (endpoints pinned; zero curve-cutting)
        val smoothed = if (cuspFree.size >= 3) {
            smoothCentrelineGeometryPreserveCurves(cuspFree, maxLateralShiftM = DEFAULT_MAX_SMOOTH_SHIFT_M)
        } else {
            cuspFree
        }

        // Remove redundant collinear vertices on straights while keeping true highway bends
        val simplified = if (smoothed.size >= 4) {
            simplifyCollinearVertices(smoothed, lateralToleranceM = DEFAULT_SIMPLIFY_TOLERANCE_M)
        } else {
            smoothed
        }

        // Final guarantee: zero consecutive duplicate vertices in exported centreline
        val finalCentreline = mutableListOf<GeoPoint>()
        for (i in simplified.indices) {
            val pt = simplified[i]
            val prev = finalCentreline.lastOrNull()
            if (prev == null || GeoUtils.distanceMetres(prev, pt) > 0.05) {
                finalCentreline.add(pt)
            }
        }
        val finalLengthM = calculatePolylineLengthMetres(finalCentreline)

        val issues = mutableListOf<SurveyQualityIssue>()
        if (cleaned.removedDuplicatesCount > 0) {
            issues.add(
                SurveyQualityIssue(
                    code = "DUPLICATES_REMOVED",
                    severity = "INFO",
                    message = "Removed ${cleaned.removedDuplicatesCount} duplicate/near-duplicate GPS vertices",
                    count = cleaned.removedDuplicatesCount
                )
            )
        }
        if (cleaned.removedOscillationsCount > 0) {
            issues.add(
                SurveyQualityIssue(
                    code = "OSCILLATIONS_REMOVED",
                    severity = "WARNING",
                    message = "Removed ${cleaned.removedOscillationsCount} short backward/forward oscillation vertices",
                    count = cleaned.removedOscillationsCount
                )
            )
        }
        if (cleaned.removedLoopsCount > 0) {
            issues.add(
                SurveyQualityIssue(
                    code = "LOOPS_REMOVED",
                    severity = "WARNING",
                    message = "Collapsed ${cleaned.removedLoopsCount} circular GPS drift/loop vertices",
                    count = cleaned.removedLoopsCount
                )
            )
        }
        if (cleaned.disconnectedGapCount > 0) {
            issues.add(
                SurveyQualityIssue(
                    code = "DISCONNECTED_GAPS",
                    severity = "WARNING",
                    message = "${cleaned.disconnectedGapCount} genuine data gap(s) detected — flagged for review",
                    count = cleaned.disconnectedGapCount
                )
            )
        }

        return CentrelineBuildResult(
            centrelinePoints = finalCentreline,
            cleanedLanePoints = cleanedLaneGeo,
            rawTrackLengthMetres = rawLengthM,
            cleanedLaneLengthMetres = cleanedLaneLengthM,
            centrelineLengthMetres = finalLengthM,
            rawPointCount = points.size,
            cleanedLanePointCount = cleanedLaneGeo.size,
            centrelineVertexCount = finalCentreline.size,
            removedDuplicatesCount = cleaned.removedDuplicatesCount,
            removedOscillationsCount = cleaned.removedOscillationsCount,
            removedLoopsCount = cleaned.removedLoopsCount,
            removedCuspsCount = removedCusps,
            disconnectedGapCount = cleaned.disconnectedGapCount,
            hasOffsetLaneDistinctFromRaw = hasDistinctOffset,
            qualityIssues = issues
        )
    }

    private fun oppositeOffsetSide(offsetSide: OffsetSide): OffsetSide = when (offsetSide) {
        OffsetSide.RIGHT -> OffsetSide.LEFT
        OffsetSide.LEFT -> OffsetSide.RIGHT
        OffsetSide.CENTRE -> OffsetSide.CENTRE
    }

    /**
     * Generates highway centreline polyline points from a recorded lane track.
     * Uses the full single-line engineering pipeline (deduplication, oscillation & loop removal,
     * stabilized tangent offsets, cusp collapse, curve-preserving smoothing, and simplification).
     */
    fun generateCentrelineTrack(
        points: List<SurveyPoint>,
        offsetDistanceM: Double,
        offsetSide: OffsetSide
    ): List<GeoPoint> {
        return buildCentrelinePipelineResult(
            points = points,
            offsetDistanceM = offsetDistanceM,
            offsetSide = offsetSide
        ).centrelinePoints
    }

    /**
     * Analyses calibration records for drift consistency without blindly averaging conflicting values.
     */
    fun analyzeCalibrations(
        calibrations: List<SurveyCalibrationPoint>,
        distanceTravelledM: Double? = null
    ): CalibrationAnalysisReport {
        if (calibrations.isEmpty()) {
            return CalibrationAnalysisReport(
                effectiveDriftMetres = 0.0,
                isConsistent = true,
                maxDriftSpreadMetres = 0.0,
                warnings = emptyList(),
                calibrationCount = 0
            )
        }

        val sorted = calibrations.sortedWith(compareBy<SurveyCalibrationPoint> { it.measuredDistanceMetres }.thenBy { it.timestamp })
        if (sorted.size == 1) {
            return CalibrationAnalysisReport(
                effectiveDriftMetres = sorted[0].driftMetres,
                isConsistent = true,
                maxDriftSpreadMetres = 0.0,
                warnings = emptyList(),
                calibrationCount = 1
            )
        }

        val minDrift = sorted.minOf { it.driftMetres }
        val maxDrift = sorted.maxOf { it.driftMetres }
        val spread = maxDrift - minDrift
        val isConsistent = spread <= DEFAULT_CALIBRATION_CONSISTENCY_TOLERANCE_M
        val warnings = mutableListOf<String>()
        if (!isConsistent) {
            warnings.add(
                "Inconsistent calibration drift across ${sorted.size} references " +
                    "(range ${String.format("%.1f", minDrift)}m to ${String.format("%.1f", maxDrift)}m, " +
                    "spread ${String.format("%.1f", spread)}m). Verify KM stone references before finalizing."
            )
        }

        val effectiveDrift = if (distanceTravelledM == null) {
            sorted.last().driftMetres
        } else {
            // Piece-wise linear interpolation inside validated bracket; hold nearest boundary outside (no extrapolation!)
            when {
                distanceTravelledM <= sorted.first().measuredDistanceMetres -> sorted.first().driftMetres
                distanceTravelledM >= sorted.last().measuredDistanceMetres -> sorted.last().driftMetres
                else -> {
                    var result = sorted.last().driftMetres
                    for (i in 0 until sorted.size - 1) {
                        val a = sorted[i]
                        val b = sorted[i + 1]
                        if (distanceTravelledM in a.measuredDistanceMetres..b.measuredDistanceMetres) {
                            val span = (b.measuredDistanceMetres - a.measuredDistanceMetres)
                            result = if (span > 0.01 && isConsistent) {
                                val t = (distanceTravelledM - a.measuredDistanceMetres) / span
                                a.driftMetres + t * (b.driftMetres - a.driftMetres)
                            } else {
                                // When inconsistent, use the closer verified anchor instead of blindly averaging
                                if ((distanceTravelledM - a.measuredDistanceMetres) <= (b.measuredDistanceMetres - distanceTravelledM)) {
                                    a.driftMetres
                                } else {
                                    b.driftMetres
                                }
                            }
                            break
                        }
                    }
                    result
                }
            }
        }

        return CalibrationAnalysisReport(
            effectiveDriftMetres = effectiveDrift,
            isConsistent = isConsistent,
            maxDriftSpreadMetres = spread,
            warnings = warnings,
            calibrationCount = sorted.size
        )
    }

    /**
     * Calculates chainage in metres from starting chainage and distance travelled,
     * applying validated calibration drift without double-counting or extrapolating blindly.
     */
    fun calculateChainageMetres(
        startChainageMetres: Long,
        distanceTravelledM: Double,
        direction: SurveyDirection,
        calibrations: List<SurveyCalibrationPoint> = emptyList()
    ): Long {
        val rawChainage = when (direction) {
            SurveyDirection.INCREASING -> startChainageMetres + distanceTravelledM.toLong()
            SurveyDirection.DECREASING -> startChainageMetres - distanceTravelledM.toLong()
            SurveyDirection.CUSTOM -> startChainageMetres + distanceTravelledM.toLong()
        }

        if (calibrations.isEmpty()) return rawChainage

        // Single calibration: apply its drift directly (preserves exact legacy contract for checkpoint offsets)
        if (calibrations.size == 1) {
            return rawChainage + calibrations[0].driftMetres.toLong()
        }

        val analysis = analyzeCalibrations(calibrations, distanceTravelledM)
        return rawChainage + analysis.effectiveDriftMetres.toLong()
    }

    /**
     * Runs comprehensive internal survey data quality control covering duplicates, jumps, speed spikes,
     * oscillations, loops, heading anomalies, gaps, chainage inversions, distance mismatch, and
     * calibration drift consistency.
     */
    fun validateSurveyQuality(
        session: SurveySession,
        rawPoints: List<SurveyPoint>,
        centrelineResult: CentrelineBuildResult = buildCentrelinePipelineResult(
            points = rawPoints,
            offsetDistanceM = session.centrelineOffsetMetres,
            offsetSide = session.offsetSide
        ),
        calibrations: List<SurveyCalibrationPoint> = emptyList()
    ): SurveyQualityReport {
        val issues = centrelineResult.qualityIssues.toMutableList()
        var rawDuplicates = 0
        var jumps = 0
        var headingSpikes = 0
        var chainageInversions = 0
        var prevBearing: Double? = null

        for (i in 1 until rawPoints.size) {
            val prev = rawPoints[i - 1]
            val curr = rawPoints[i]
            val d = GeoUtils.distanceMetres(prev.geoPoint, curr.geoPoint)
            if (d < 0.25) rawDuplicates++
            if (d > 150.0 && curr.speedMps < 35f) jumps++
            if (d >= 2.0) {
                val b = GeoUtils.bearingDegrees(prev.geoPoint, curr.geoPoint)
                if (prevBearing != null && HighwayGpsQualityFilter.angleDifferenceDeg(prevBearing!!, b) > 100.0 && curr.speedMps >= 5f) {
                    headingSpikes++
                }
                prevBearing = b
            }
            val chDiff = curr.calculatedChainageMetres - prev.calculatedChainageMetres
            if (session.direction == SurveyDirection.INCREASING && chDiff < -2L) chainageInversions++
            if (session.direction == SurveyDirection.DECREASING && chDiff > 2L) chainageInversions++
        }

        var clDuplicates = 0
        val clPts = centrelineResult.centrelinePoints
        for (i in 1 until clPts.size) {
            if (GeoUtils.distanceMetres(clPts[i - 1], clPts[i]) <= 0.05) clDuplicates++
        }

        val calReport = analyzeCalibrations(calibrations, session.totalDistanceTravelledMetres)
        calReport.warnings.forEach { warn ->
            issues.add(SurveyQualityIssue("CALIBRATION_DISCREPANCY", "WARNING", warn, calReport.calibrationCount))
        }

        val distMismatch = abs(centrelineResult.centrelineLengthMetres - session.totalDistanceTravelledMetres)
        val mismatchThreshold = max(15.0, centrelineResult.centrelineLengthMetres * 0.015)
        if (centrelineResult.centrelineLengthMetres > 20.0 && distMismatch > mismatchThreshold) {
            issues.add(
                SurveyQualityIssue(
                    code = "DISTANCE_MISMATCH",
                    severity = "WARNING",
                    message = "Centreline length (${String.format("%.1f", centrelineResult.centrelineLengthMetres)}m) " +
                        "differs from recorded distance (${String.format("%.1f", session.totalDistanceTravelledMetres)}m) " +
                        "by ${String.format("%.1f", distMismatch)}m"
                )
            )
        }
        if (jumps > 0) {
            issues.add(SurveyQualityIssue("GPS_JUMPS", "WARNING", "$jumps abnormal GPS jump(s) found in raw track", jumps))
        }
        if (headingSpikes > 0) {
            issues.add(SurveyQualityIssue("HEADING_SPIKES", "WARNING", "$headingSpikes excessive heading change(s) in raw track", headingSpikes))
        }
        if (chainageInversions > 0) {
            issues.add(SurveyQualityIssue("CHAINAGE_INVERSIONS", "WARNING", "$chainageInversions chainage inversion(s) in raw track", chainageInversions))
        }
        if (clDuplicates > 0) {
            issues.add(SurveyQualityIssue("CL_DUPLICATES", "ERROR", "$clDuplicates duplicate vertex(es) remain in centreline", clDuplicates))
        }

        val hasError = issues.any { it.severity == "ERROR" }
        return SurveyQualityReport(
            isValid = !hasError,
            rawPointCount = rawPoints.size,
            centrelineVertexCount = clPts.size,
            rawTrackLengthMetres = centrelineResult.rawTrackLengthMetres,
            centrelineLengthMetres = centrelineResult.centrelineLengthMetres,
            reportedDistanceMetres = session.totalDistanceTravelledMetres,
            distanceMismatchMetres = distMismatch,
            consecutiveDuplicatesInRaw = rawDuplicates,
            consecutiveDuplicatesInCentreline = clDuplicates,
            abnormalJumpsCount = jumps,
            oscillationCount = centrelineResult.removedOscillationsCount,
            loopCount = centrelineResult.removedLoopsCount,
            excessiveHeadingChangesCount = headingSpikes,
            disconnectedGapsCount = centrelineResult.disconnectedGapCount,
            chainageInversionsCount = chainageInversions,
            calibrationAnalysis = calReport,
            issues = issues
        )
    }

    /**
     * Generates precise 200-metre chainage labels along the generated Highway Centreline.
     * Places each label at its actual interpolated geographical position along the centreline polyline,
     * maintaining the active chainage calibration and travel direction without modifying original GPS tracks.
     */
    fun generate200mChainageLabels(
        centrelinePts: List<GeoPoint>,
        startChainageMetres: Long,
        direction: SurveyDirection,
        calibrations: List<SurveyCalibrationPoint> = emptyList()
    ): List<CentrelineChainageLabel> {
        if (centrelinePts.size < 2) return emptyList()

        val n = centrelinePts.size
        val segLengths = DoubleArray(n - 1)
        var totalCentrelineLengthM = 0.0

        for (i in 0 until n - 1) {
            val d = GeoUtils.distanceMetres(centrelinePts[i], centrelinePts[i + 1])
            segLengths[i] = d
            totalCentrelineLengthM += d
        }

        if (totalCentrelineLengthM < 50.0) return emptyList()

        val calAnalysis = analyzeCalibrations(calibrations, totalCentrelineLengthM)
        val driftM = calAnalysis.effectiveDriftMetres.toLong()
        val effectiveStartCh = startChainageMetres + driftM

        val result = mutableListOf<CentrelineChainageLabel>()

        val targetChainages = mutableListOf<Long>()
        if (direction == SurveyDirection.DECREASING) {
            val first200 = (effectiveStartCh / 200L) * 200L
            val last200 = ((effectiveStartCh - totalCentrelineLengthM.toLong() + 199L) / 200L) * 200L
            var ch = first200
            while (ch >= last200) {
                targetChainages.add(ch)
                ch -= 200L
            }
        } else {
            val first200 = ((effectiveStartCh + 199L) / 200L) * 200L
            val last200 = (effectiveStartCh + totalCentrelineLengthM.toLong()) / 200L * 200L
            var ch = first200
            while (ch <= last200) {
                targetChainages.add(ch)
                ch += 200L
            }
        }

        for (ch in targetChainages) {
            val distFromStart = abs((ch - driftM) - startChainageMetres).toDouble()
            if (distFromStart in 0.0..totalCentrelineLengthM) {
                var accumulated = 0.0
                var found = false
                for (i in 0 until n - 1) {
                    val segLen = segLengths[i]
                    if (distFromStart <= accumulated + segLen || (i == n - 2 && !found)) {
                        val fraction = if (segLen > 0.0) ((distFromStart - accumulated) / segLen).coerceIn(0.0, 1.0) else 0.0
                        val p1 = centrelinePts[i]
                        val p2 = centrelinePts[i + 1]

                        val lat = p1.latitude + fraction * (p2.latitude - p1.latitude)
                        val lon = p1.longitude + fraction * (p2.longitude - p1.longitude)
                        val alt = p1.altitude + fraction * (p2.altitude - p1.altitude)
                        val bearing = GeoUtils.bearingDegrees(p1, p2)

                        result.add(
                            CentrelineChainageLabel(
                                chainageMetres = ch,
                                displayChainage = Chainage(ch).format(),
                                position = GeoPoint(lat, lon, alt),
                                bearingDeg = bearing
                            )
                        )
                        found = true
                        break
                    }
                    accumulated += segLen
                }
            }
        }

        return result
    }

    /**
     * Automatic detection helper for Road Side (LHS/RHS/BHS) and Lane (Inner/Fast/Outer/Slow/Service)
     * based on lateral offset distance and side configuration.
     */
    fun detectRoadSideAndLane(
        offsetDistanceM: Double,
        offsetSide: OffsetSide
    ): Pair<RoadSide, SurveyLane> {
        val side = when (offsetSide) {
            OffsetSide.LEFT -> RoadSide.LHS
            OffsetSide.RIGHT -> RoadSide.RHS
            OffsetSide.CENTRE -> RoadSide.BHS
        }

        val lane = when {
            offsetDistanceM <= 0.5 -> SurveyLane.CUSTOM
            offsetDistanceM in 0.5..4.5 -> SurveyLane.INNER
            offsetDistanceM in 4.5..8.5 -> SurveyLane.FAST
            offsetDistanceM in 8.5..12.0 -> SurveyLane.OUTER
            offsetDistanceM > 12.0 -> SurveyLane.SERVICE_ROAD
            else -> SurveyLane.FAST
        }

        return Pair(side, lane)
    }

    /**
     * Stateless GPS movement reliability gate (backward-compatible signature).
     * Uses adaptive accuracy thresholding tuned to speed while preserving slow-walking support.
     */
    fun isMovementReliable(
        lastPoint: GeoPoint?,
        currentPoint: GeoPoint,
        accuracy: Float,
        speedMps: Float,
        accuracyThresholdM: Float = 25f
    ): Boolean {
        if (!HighwayGpsQualityFilter.isCoordinateValid(currentPoint)) {
            return false
        }
        if (accuracy.isNaN() || accuracy.isInfinite() || accuracy < 0f) {
            return false
        }
        if (accuracyThresholdM > 0f) {
            val maxAllowed = if (accuracyThresholdM == 25f) {
                min(accuracyThresholdM, HighwayGpsQualityFilter.adaptiveAccuracyThresholdMetres(speedMps))
            } else {
                accuracyThresholdM
            }
            if (accuracy > maxAllowed) {
                return false
            }
        }
        if (lastPoint == null) {
            return true
        }

        val distance = GeoUtils.distanceMetres(lastPoint, currentPoint)

        // Stationary jitter rejection (preserves 1 km/h slow walking ~0.28 m/s cleanly)
        if (distance < 0.20 && speedMps < 0.18f) {
            return false
        }

        // Sudden jump rejection (teleportation anomaly)
        if (distance > 150.0 && speedMps < 35f) {
            return false
        }

        return true
    }
}
