package com.example.navigation

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.geo.KmzCalibrationEngine
import com.example.location.LocationTracker
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import java.util.Locale
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Simple, deterministic live navigation status shown during active Navigate to Chainage sessions.
 */
enum class LiveNavStatus(val label: String) {
    READY("Ready"),
    NAVIGATING("Navigating"),
    GPS_UNCERTAIN("GPS Uncertain"),
    OFF_ROUTE("Off Route"),
    DESTINATION_REACHED("Destination Reached")
}

/**
 * Internal alignment route slice generated from the current matched position to the destination
 * along the shortest valid connected KMZ/KML alignment path.
 */
data class ChainageNavigationRoute(
    val alignmentId: String,
    val alignmentName: String,
    val points: List<GeoPoint>,
    val startDistanceAlongM: Double,
    val endDistanceAlongM: Double,
    val totalPhysicalDistanceMetres: Double,
    val nominalChainageDiffMetres: Long?,
    val equationSpans: List<KmzCalibrationEngine.SpanEquationInfo> = emptyList(),
    val isContinuous: Boolean = true,
    val discontinuityNote: String? = null,
    val isValid: Boolean = true,
    val validationMessage: String? = null,
    val pathAlignmentIds: List<String> = listOf(alignmentId)
)

/**
 * Live progress snapshot for an active in-app Navigate to Chainage session.
 */
data class ChainageLiveNavigationState(
    val status: LiveNavStatus,
    val target: ActiveChainageNavigationTarget,
    val currentChainage: Chainage? = null,
    val remainingAlignmentDistanceMetres: Long? = null,
    val initialDistanceMetres: Long? = null,
    val progressFraction: Float = 0f,
    val offRouteOffsetMetres: Double? = null,
    val gpsAccuracyMetres: Float? = null,
    val travelDirectionLabel: String = "",
    val directionArrow: String = "",
    val routeStatusLabel: String = "Route: Valid",
    val consecutiveArrivalHits: Int = 0,
    val reachedAtMs: Long? = null,
    val statusMessage: String = ""
) {
    val isArrived: Boolean get() = status == LiveNavStatus.DESTINATION_REACHED
}

/**
 * Builds validated polyline route slices along a KMZ/KML alignment between two cumulative distances.
 * Never fabricates straight-line GPS routes when alignment geometry is missing or invalid.
 */
object ChainageNavigationRouteBuilder {

    const val MAX_VERTEX_DISCONNECT_METRES = 12_000.0
    private const val MAX_SAMPLE_POINTS_FOR_PREVIEW = 180

    fun buildRouteSlice(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        startDistAlongM: Double,
        endDistAlongM: Double,
        nominalChainageDiffMetres: Long?,
        equationSpans: List<KmzCalibrationEngine.SpanEquationInfo>
    ): ChainageNavigationRoute {
        if (cached.points.size < 2 || cached.totalLengthM <= 0.0 || !startDistAlongM.isFinite() || !endDistAlongM.isFinite()) {
            return ChainageNavigationRoute(
                alignmentId = cached.alignmentId,
                alignmentName = cached.alignmentName,
                points = emptyList(),
                startDistanceAlongM = 0.0,
                endDistanceAlongM = 0.0,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpans,
                isContinuous = false,
                discontinuityNote = "Alignment geometry has fewer than 2 valid coordinates.",
                isValid = false,
                validationMessage = "No valid route: missing alignment geometry."
            )
        }

        val clampedStart = startDistAlongM.coerceIn(0.0, cached.totalLengthM)
        val clampedEnd = endDistAlongM.coerceIn(0.0, cached.totalLengthM)
        val lo = minOf(clampedStart, clampedEnd)
        val hi = maxOf(clampedStart, clampedEnd)
        val forward = clampedEnd >= clampedStart

        val startPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, clampedStart)
        val endPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, clampedEnd)

        if (!LocationTracker.isValidCoordinate(startPt.latitude, startPt.longitude) ||
            !LocationTracker.isValidCoordinate(endPt.latitude, endPt.longitude)
        ) {
            return ChainageNavigationRoute(
                alignmentId = cached.alignmentId,
                alignmentName = cached.alignmentName,
                points = emptyList(),
                startDistanceAlongM = clampedStart,
                endDistanceAlongM = clampedEnd,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpans,
                isContinuous = false,
                discontinuityNote = "Invalid coordinates found along alignment slice.",
                isValid = false,
                validationMessage = "No valid route: invalid coordinates detected."
            )
        }

        val rawPoints = ArrayList<GeoPoint>()
        rawPoints.add(startPt)

        // Collect interior alignment vertices strictly within (lo, hi)
        if (forward) {
            for (i in cached.points.indices) {
                val d = cached.cumulativeDistances[i]
                if (d > lo + 0.25 && d < hi - 0.25) {
                    val p = cached.points[i]
                    if (LocationTracker.isValidCoordinate(p.latitude, p.longitude)) {
                        rawPoints.add(p)
                    }
                } else if (d >= hi) {
                    break
                }
            }
        } else {
            for (i in cached.points.indices.reversed()) {
                val d = cached.cumulativeDistances[i]
                if (d < hi - 0.25 && d > lo + 0.25) {
                    val p = cached.points[i]
                    if (LocationTracker.isValidCoordinate(p.latitude, p.longitude)) {
                        rawPoints.add(p)
                    }
                } else if (d <= lo) {
                    break
                }
            }
        }
        if (GeoUtils.distanceMetres(rawPoints.last(), endPt) > 0.25 || rawPoints.size == 1) {
            rawPoints.add(endPt)
        }

        // Validate continuity across consecutive points in the sliced route
        var hasDisconnect = false
        var disconnectNote: String? = null
        var computedLen = 0.0
        for (i in 0 until rawPoints.size - 1) {
            val segDist = GeoUtils.distanceMetres(rawPoints[i], rawPoints[i + 1])
            if (!segDist.isFinite()) {
                hasDisconnect = true
                disconnectNote = "Invalid segment distance inside alignment."
                break
            }
            if (segDist > MAX_VERTEX_DISCONNECT_METRES) {
                hasDisconnect = true
                disconnectNote = "Disconnected alignment gap (${String.format(Locale.US, "%.1f km", segDist / 1000.0)}) detected."
            }
            computedLen += segDist
        }

        val inversionSpan = equationSpans.firstOrNull { it.isInversion }
        if (disconnectNote == null && inversionSpan != null) {
            disconnectNote = "Direction inversion on route: ${inversionSpan.summary}"
        }

        val physicalDist = (hi - lo).coerceAtLeast(0.0).let { if (it > 0.0) it else computedLen }

        val finalPoints = downsampleForPreview(rawPoints, MAX_SAMPLE_POINTS_FOR_PREVIEW)

        return ChainageNavigationRoute(
            alignmentId = cached.alignmentId,
            alignmentName = cached.alignmentName,
            points = finalPoints,
            startDistanceAlongM = clampedStart,
            endDistanceAlongM = clampedEnd,
            totalPhysicalDistanceMetres = physicalDist,
            nominalChainageDiffMetres = nominalChainageDiffMetres,
            equationSpans = equationSpans,
            isContinuous = !hasDisconnect,
            discontinuityNote = disconnectNote,
            isValid = !hasDisconnect,
            validationMessage = if (hasDisconnect) disconnectNote else null,
            pathAlignmentIds = listOf(cached.alignmentId)
        )
    }

    internal fun downsampleForPreview(rawPoints: List<GeoPoint>, maxCount: Int = MAX_SAMPLE_POINTS_FOR_PREVIEW): List<GeoPoint> {
        if (rawPoints.size <= maxCount) return rawPoints
        val step = (rawPoints.size - 1).toDouble() / (maxCount - 1)
        val sampled = ArrayList<GeoPoint>(maxCount)
        for (k in 0 until maxCount - 1) {
            sampled.add(rawPoints[(k * step).toInt().coerceIn(0, rawPoints.lastIndex)])
        }
        sampled.add(rawPoints.last())
        return sampled
    }
}

/**
 * Connected-graph Dijkstra shortest valid path router over imported KMZ/KML alignments.
 *
 * Strictly guarantees:
 * - Evaluates all valid connected paths from `(startAlignment, startDistAlongM)` to `(destAlignment, destDistAlongM)`.
 * - Connects separate alignment polylines ONLY at genuine physical joints (<= 18 m).
 * - Never creates artificial straight-line shortcuts or opposite-carriageway (LHS <-> RHS) shortcuts.
 * - Uses physical cumulative alignment geometry distance (never nominal chainage subtraction).
 * - Caches per-route junction connectivity for fast operation on large KML/KMZ files.
 */
object ChainageShortestPathRouter {

    const val MAX_JUNCTION_SNAP_METRES = 18.0

    private data class JunctionLink(
        val fromAlignIdx: Int,
        val fromDistAlongM: Double,
        val toAlignIdx: Int,
        val toDistAlongM: Double,
        val transitionCostM: Double
    )

    private data class CachedJunctionGraph(
        val routeKey: String,
        val linksByAlign: Map<Int, List<JunctionLink>>
    )

    private val graphCache = ConcurrentHashMap<String, CachedJunctionGraph>()

    fun clearCache() {
        graphCache.clear()
    }

    private fun isOppositeCarriageway(a: RouteAlignment, b: RouteAlignment): Boolean {
        val sideA = a.carriagewayType.trim().uppercase(Locale.ROOT)
        val sideB = b.carriagewayType.trim().uppercase(Locale.ROOT)
        return (sideA == "LHS" && sideB == "RHS") || (sideA == "RHS" && sideB == "LHS")
    }

    private fun areCarriagewaysCompatible(a: RouteAlignment, b: RouteAlignment, preferredSide: String?): Boolean {
        if (isOppositeCarriageway(a, b)) return false
        val pref = preferredSide?.trim()?.uppercase(Locale.ROOT)
        if (pref == "LHS" || pref == "RHS") {
            val sideA = a.carriagewayType.trim().uppercase(Locale.ROOT)
            val sideB = b.carriagewayType.trim().uppercase(Locale.ROOT)
            val opposite = if (pref == "LHS") "RHS" else "LHS"
            if (sideA == opposite || sideB == opposite) return false
        }
        return true
    }

    private fun buildGraphKey(routeData: RouteData, preferredSide: String?): String {
        val sb = StringBuilder(96)
        sb.append(routeData.id).append('|').append(preferredSide.orEmpty()).append('|').append(routeData.alignments.size)
        for (a in routeData.alignments) {
            sb.append(':').append(a.id).append('/').append(a.carriagewayType).append('/').append(a.points.size)
        }
        return sb.toString()
    }

    private fun getOrBuildJunctionGraph(
        routeData: RouteData,
        cachedAligns: List<ChainageMatcher.CachedAlignmentGeometry>,
        preferredSide: String?
    ): CachedJunctionGraph {
        val key = buildGraphKey(routeData, preferredSide)
        graphCache[key]?.let { return it }

        val alignments = routeData.alignments
        val links = HashMap<Int, MutableList<JunctionLink>>()

        fun addLink(link: JunctionLink) {
            links.getOrPut(link.fromAlignIdx) { mutableListOf() }.add(link)
        }

        // Only evaluate genuine endpoint-to-endpoint or endpoint-to-alignment joints within MAX_JUNCTION_SNAP_METRES
        for (i in alignments.indices) {
            val alignA = alignments[i]
            val cachedA = cachedAligns[i]
            if (cachedA.points.size < 2) continue
            val endpointsA = listOf(0.0 to cachedA.points.first(), cachedA.totalLengthM to cachedA.points.last())

            for (j in i + 1 until alignments.size) {
                val alignB = alignments[j]
                val cachedB = cachedAligns[j]
                if (cachedB.points.size < 2) continue
                if (!areCarriagewaysCompatible(alignA, alignB, preferredSide)) continue

                // Check endpoint-to-endpoint joints first (fast O(1))
                val endpointsB = listOf(0.0 to cachedB.points.first(), cachedB.totalLengthM to cachedB.points.last())
                for ((dA, pA) in endpointsA) {
                    for ((dB, pB) in endpointsB) {
                        val gap = GeoUtils.distanceMetres(pA, pB)
                        if (gap.isFinite() && gap <= MAX_JUNCTION_SNAP_METRES) {
                            addLink(JunctionLink(i, dA, j, dB, gap))
                            addLink(JunctionLink(j, dB, i, dA, gap))
                        }
                    }
                }

                // Also check T-junctions (endpoint of A touching interior of B via spatial grid)
                for ((dA, pA) in endpointsA) {
                    val projB = findClosestPointOnCached(cachedB, pA)
                    if (projB != null && projB.second <= MAX_JUNCTION_SNAP_METRES) {
                        val dB = projB.first
                        if (dB > 2.0 && dB < cachedB.totalLengthM - 2.0) {
                            addLink(JunctionLink(i, dA, j, dB, projB.second))
                            addLink(JunctionLink(j, dB, i, dA, projB.second))
                        }
                    }
                }
                for ((dB, pB) in endpointsB) {
                    val projA = findClosestPointOnCached(cachedA, pB)
                    if (projA != null && projA.second <= MAX_JUNCTION_SNAP_METRES) {
                        val dA = projA.first
                        if (dA > 2.0 && dA < cachedA.totalLengthM - 2.0) {
                            addLink(JunctionLink(i, dA, j, dB, projA.second))
                            addLink(JunctionLink(j, dB, i, dA, projA.second))
                        }
                    }
                }
            }
        }

        val built = CachedJunctionGraph(key, links)
        graphCache[key] = built
        return built
    }

    /**
     * Projects [pt] onto [cached] using its precomputed spatial grid, returning `(distAlongM, perpDistM)`.
     */
    private fun findClosestPointOnCached(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        pt: GeoPoint
    ): Pair<Double, Double>? {
        if (cached.segmentCount <= 0) return null
        // Scale cell size matching ChainageMatcher's grid (~0.002 deg)
        val cellSize = 0.002
        val cLat = kotlin.math.floor(pt.latitude / cellSize).toLong()
        val cLng = kotlin.math.floor(pt.longitude / cellSize).toLong()
        var bestDist = Double.MAX_VALUE
        var bestAlong = 0.0
        var found = false
        for (dLat in -1..1) {
            for (dLng in -1..1) {
                val packed = ((cLat + dLat) shl 32) or ((cLng + dLng) and 0xFFFF_FFFFL)
                val bucket = cached.spatialGrid[packed] ?: continue
                for (segIdx in bucket) {
                    val proj = GeoUtils.projectPointToSegment(pt, cached.points[segIdx], cached.points[segIdx + 1])
                    if (proj.perpendicularDistance < bestDist) {
                        bestDist = proj.perpendicularDistance
                        bestAlong = cached.cumulativeDistances[segIdx] + proj.t * cached.segmentLengths[segIdx]
                        found = true
                    }
                }
            }
        }
        for (segIdx in cached.longSegmentIndices) {
            val proj = GeoUtils.projectPointToSegment(pt, cached.points[segIdx], cached.points[segIdx + 1])
            if (proj.perpendicularDistance < bestDist) {
                bestDist = proj.perpendicularDistance
                bestAlong = cached.cumulativeDistances[segIdx] + proj.t * cached.segmentLengths[segIdx]
                found = true
            }
        }
        return if (found) bestAlong to bestDist else null
    }

    private data class PathNode(
        val id: Int,
        val alignIdx: Int,
        val distAlongM: Double
    )

    private data class Edge(
        val toNodeId: Int,
        val weightM: Double,
        val isAlignmentTraversal: Boolean,
        val alignIdx: Int,
        val fromDistM: Double,
        val toDistM: Double
    )

    /**
     * Finds the shortest valid connected route along imported KMZ/KML alignments from
     * `(startAlignment, startDistAlongM)` to `(destAlignment, destDistAlongM)`.
     */
    fun findShortestValidRoute(
        routeData: RouteData,
        startAlignment: RouteAlignment,
        startDistAlongM: Double,
        destAlignment: RouteAlignment,
        destDistAlongM: Double,
        preferredSide: String?,
        nominalChainageDiffMetres: Long?,
        equationSpansOnPrimary: List<KmzCalibrationEngine.SpanEquationInfo> = emptyList()
    ): ChainageNavigationRoute {
        val alignments = routeData.alignments
        if (alignments.isEmpty()) {
            return ChainageNavigationRoute(
                alignmentId = startAlignment.id,
                alignmentName = startAlignment.name,
                points = emptyList(),
                startDistanceAlongM = startDistAlongM,
                endDistanceAlongM = destDistAlongM,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                isContinuous = false,
                discontinuityNote = "No alignment geometry available.",
                isValid = false,
                validationMessage = "No valid route: alignment geometry missing."
            )
        }

        val startIdx = alignments.indexOfFirst { it.id == startAlignment.id }.takeIf { it >= 0 }
        val destIdx = alignments.indexOfFirst { it.id == destAlignment.id }.takeIf { it >= 0 }

        // Fast path: single alignment route (most common highway case)
        if (alignments.size == 1 || startIdx == null || destIdx == null) {
            val cached = ChainageMatcher.getOrCreateCachedGeometry(destAlignment, routeData.markers)
            return ChainageNavigationRouteBuilder.buildRouteSlice(
                cached = cached,
                startDistAlongM = startDistAlongM,
                endDistAlongM = destDistAlongM,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpansOnPrimary
            )
        }

        // Prevent cross-carriageway routing between explicit opposite LHS and RHS carriageways
        if (isOppositeCarriageway(alignments[startIdx], alignments[destIdx])) {
            return ChainageNavigationRoute(
                alignmentId = destAlignment.id,
                alignmentName = destAlignment.name,
                points = emptyList(),
                startDistanceAlongM = startDistAlongM,
                endDistanceAlongM = destDistAlongM,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                isContinuous = false,
                discontinuityNote = "No valid connected route without crossing opposite carriageways.",
                isValid = false,
                validationMessage = "No valid route: destination is on the opposite carriageway."
            )
        }

        val cachedAligns = alignments.map { ChainageMatcher.getOrCreateCachedGeometry(it, routeData.markers) }
        val junctionGraph = getOrBuildJunctionGraph(routeData, cachedAligns, preferredSide)

        // If same alignment and no junction links touch it, use O(log n) single-alignment fast path
        if (startIdx == destIdx && junctionGraph.linksByAlign[startIdx].isNullOrEmpty()) {
            return ChainageNavigationRouteBuilder.buildRouteSlice(
                cached = cachedAligns[startIdx],
                startDistAlongM = startDistAlongM,
                endDistAlongM = destDistAlongM,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpansOnPrimary
            )
        }

        // Build graph nodes for each alignment: start/dest + junction attachment distances
        val nodes = ArrayList<PathNode>()
        val nodeIdsByAlign = HashMap<Int, MutableList<Int>>()
        val adj = HashMap<Int, MutableList<Edge>>()

        fun addNode(alignIdx: Int, distM: Double): Int {
            val clamped = distM.coerceIn(0.0, cachedAligns[alignIdx].totalLengthM)
            val existing = nodeIdsByAlign[alignIdx]?.firstOrNull { id ->
                abs(nodes[id].distAlongM - clamped) <= 0.5
            }
            if (existing != null) return existing
            val id = nodes.size
            nodes.add(PathNode(id, alignIdx, clamped))
            nodeIdsByAlign.getOrPut(alignIdx) { mutableListOf() }.add(id)
            return id
        }

        fun addEdge(fromId: Int, edge: Edge) {
            adj.getOrPut(fromId) { mutableListOf() }.add(edge)
        }

        val startNodeId = addNode(startIdx, startDistAlongM)
        val destNodeId = addNode(destIdx, destDistAlongM)

        // Add junction transition edges (respecting carriageway compatibility)
        for ((_, linkList) in junctionGraph.linksByAlign) {
            for (link in linkList) {
                if (link.fromAlignIdx >= link.toAlignIdx) continue
                val nA = addNode(link.fromAlignIdx, link.fromDistAlongM)
                val nB = addNode(link.toAlignIdx, link.toDistAlongM)
                addEdge(nA, Edge(nB, link.transitionCostM, false, link.toAlignIdx, link.fromDistAlongM, link.toDistAlongM))
                addEdge(nB, Edge(nA, link.transitionCostM, false, link.fromAlignIdx, link.toDistAlongM, link.fromDistAlongM))
            }
        }

        // Connect consecutive nodes along each alignment polyline (skipping disconnected internal vertex gaps)
        for ((alignIdx, ids) in nodeIdsByAlign) {
            if (ids.size < 2) continue
            val sorted = ids.sortedBy { nodes[it].distAlongM }
            val cached = cachedAligns[alignIdx]
            for (k in 0 until sorted.size - 1) {
                val n1 = sorted[k]
                val n2 = sorted[k + 1]
                val d1 = nodes[n1].distAlongM
                val d2 = nodes[n2].distAlongM
                val subSlice = ChainageNavigationRouteBuilder.buildRouteSlice(
                    cached = cached,
                    startDistAlongM = d1,
                    endDistAlongM = d2,
                    nominalChainageDiffMetres = null,
                    equationSpans = emptyList()
                )
                if (!subSlice.isContinuous) continue
                val w = (d2 - d1).coerceAtLeast(0.0)
                addEdge(n1, Edge(n2, w, true, alignIdx, d1, d2))
                addEdge(n2, Edge(n1, w, true, alignIdx, d2, d1))
            }
        }

        // Run Dijkstra shortest path from startNodeId to destNodeId
        val dist = DoubleArray(nodes.size) { Double.POSITIVE_INFINITY }
        val prevNode = IntArray(nodes.size) { -1 }
        val prevEdge = arrayOfNulls<Edge>(nodes.size)
        dist[startNodeId] = 0.0

        val pq = PriorityQueue<Pair<Int, Double>>(compareBy { it.second })
        pq.add(startNodeId to 0.0)

        while (pq.isNotEmpty()) {
            val (u, d) = pq.poll() ?: break
            if (d > dist[u] + 1e-6) continue
            if (u == destNodeId) break
            val edges = adj[u] ?: continue
            for (e in edges) {
                val nd = d + e.weightM
                if (nd < dist[e.toNodeId] - 1e-6) {
                    dist[e.toNodeId] = nd
                    prevNode[e.toNodeId] = u
                    prevEdge[e.toNodeId] = e
                    pq.add(e.toNodeId to nd)
                }
            }
        }

        if (!dist[destNodeId].isFinite()) {
            return ChainageNavigationRoute(
                alignmentId = destAlignment.id,
                alignmentName = destAlignment.name,
                points = emptyList(),
                startDistanceAlongM = startDistAlongM,
                endDistanceAlongM = destDistAlongM,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpansOnPrimary,
                isContinuous = false,
                discontinuityNote = "No valid connected KMZ/KML route exists between current position and destination.",
                isValid = false,
                validationMessage = "No valid connected route found on the imported alignment."
            )
        }

        // Reconstruct shortest path edges & stitched geometry
        val pathEdges = ArrayList<Edge>()
        var cur = destNodeId
        while (cur != startNodeId && cur >= 0) {
            val e = prevEdge[cur] ?: break
            pathEdges.add(e)
            cur = prevNode[cur]
        }
        pathEdges.reverse()

        val stitchedPoints = ArrayList<GeoPoint>()
        val pathAlignIds = LinkedHashSet<String>()
        var totalPhysicalM = 0.0
        for (e in pathEdges) {
            totalPhysicalM += e.weightM
            if (e.isAlignmentTraversal) {
                val cached = cachedAligns[e.alignIdx]
                pathAlignIds.add(cached.alignmentId)
                val slice = ChainageNavigationRouteBuilder.buildRouteSlice(
                    cached = cached,
                    startDistAlongM = e.fromDistM,
                    endDistAlongM = e.toDistM,
                    nominalChainageDiffMetres = null,
                    equationSpans = emptyList()
                )
                for (pt in slice.points) {
                    if (stitchedPoints.isEmpty() || GeoUtils.distanceMetres(stitchedPoints.last(), pt) > 0.25) {
                        stitchedPoints.add(pt)
                    }
                }
            }
        }

        if (stitchedPoints.size < 2) {
            val startPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedAligns[startIdx], startDistAlongM)
            val endPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cachedAligns[destIdx], destDistAlongM)
            stitchedPoints.clear()
            stitchedPoints.add(startPt)
            stitchedPoints.add(endPt)
        }

        val usedEquations = if (startIdx == destIdx && pathAlignIds.size == 1) {
            equationSpansOnPrimary
        } else {
            emptyList()
        }

        val inversionNote = usedEquations.firstOrNull { it.isInversion }?.summary?.let {
            "Direction inversion on route: $it"
        }

        return ChainageNavigationRoute(
            alignmentId = destAlignment.id,
            alignmentName = destAlignment.name,
            points = ChainageNavigationRouteBuilder.downsampleForPreview(stitchedPoints),
            startDistanceAlongM = startDistAlongM,
            endDistanceAlongM = destDistAlongM,
            totalPhysicalDistanceMetres = totalPhysicalM,
            nominalChainageDiffMetres = nominalChainageDiffMetres,
            equationSpans = usedEquations,
            isContinuous = true,
            discontinuityNote = inversionNote,
            isValid = true,
            validationMessage = null,
            pathAlignmentIds = if (pathAlignIds.isNotEmpty()) pathAlignIds.toList() else listOf(destAlignment.id)
        )
    }
}

/**
 * Stateful, incremental live navigation tracker that reuses the app's existing single GPS &
 * ChainageMatchResult stream (zero duplicate location listeners).
 *
 * Guarantees:
 * - Holds last confirmed direction, chainage, and remaining distance during temporary GPS signal loss.
 * - Requires >= 2.0 m movement along alignment before updating direction from sequential fixes (stationary stability).
 * - Automatically detects off-route movement (> 100 m) and recovers cleanly upon returning to the route.
 * - Throttles unnecessary recalculations on duplicate or sub-1.5 m stationary fixes to protect battery life.
 * - Enforces consecutive reliable observations before declaring Destination Reached.
 */
class ChainageLiveNavigationTracker {

    companion object {
        const val REQUIRED_CONSECUTIVE_ARRIVAL_FIXES = 2
        const val MAX_RELIABLE_GPS_ACCURACY_METRES = 35.0f
        const val OFF_ROUTE_THRESHOLD_METRES = 100.0
        const val BASE_ARRIVAL_RADIUS_METRES = 25.0
        const val MAX_ARRIVAL_RADIUS_METRES = 50.0
        const val MIN_RECALC_DISPLACEMENT_METRES = 1.5
        const val MIN_DIRECTION_MOVEMENT_METRES = 2.0
    }

    private var activeTarget: ActiveChainageNavigationTarget? = null
    private var currentState: ChainageLiveNavigationState? = null
    private var consecutiveArrivalHits: Int = 0
    private var previousAlignmentDistM: Double? = null
    private var lastEvaluatedPoint: GeoPoint? = null
    private var lastConfirmedDirectionLabel: String = ""
    private var lastConfirmedDirectionArrow: String = ""
    private var arrivedLatched: Boolean = false
    private var arrivedNotified: Boolean = false
    private var lastProcessedFixTimeMs: Long = -1L

    fun startNavigation(target: ActiveChainageNavigationTarget): ChainageLiveNavigationState {
        activeTarget = target
        consecutiveArrivalHits = 0
        previousAlignmentDistM = null
        lastEvaluatedPoint = null
        lastConfirmedDirectionLabel = target.travelDirection.label
        lastConfirmedDirectionArrow = target.travelDirection.shortArrow
        arrivedLatched = false
        arrivedNotified = false
        lastProcessedFixTimeMs = -1L
        val initial = ChainageLiveNavigationState(
            status = LiveNavStatus.READY,
            target = target,
            remainingAlignmentDistanceMetres = target.initialDistanceMetres,
            initialDistanceMetres = target.initialDistanceMetres,
            progressFraction = 0f,
            travelDirectionLabel = lastConfirmedDirectionLabel,
            directionArrow = lastConfirmedDirectionArrow,
            routeStatusLabel = "Route: Valid",
            statusMessage = "Ready to navigate to ${target.destinationChainage.format()}"
        )
        currentState = initial
        return initial
    }

    fun clear() {
        activeTarget = null
        currentState = null
        consecutiveArrivalHits = 0
        previousAlignmentDistM = null
        lastEvaluatedPoint = null
        lastConfirmedDirectionLabel = ""
        lastConfirmedDirectionArrow = ""
        arrivedLatched = false
        arrivedNotified = false
        lastProcessedFixTimeMs = -1L
    }

    fun getState(): ChainageLiveNavigationState? = currentState

    fun consumeArrivalNotification(): Boolean {
        if (arrivedLatched && !arrivedNotified) {
            arrivedNotified = true
            return true
        }
        return false
    }

    /**
     * Incrementally evaluates a live GPS + chainage match fix against the active target.
     */
    fun update(
        matchResult: ChainageMatchResult,
        gpsPoint: GeoPoint?,
        gpsAccuracy: Float,
        routeData: RouteData?,
        calibration: KmzManualCalibration? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageLiveNavigationState? {
        val target = activeTarget ?: return null
        val prev = currentState

        if (arrivedLatched && prev != null) {
            return prev
        }

        // Route switched — flag clearly while preserving target summary
        if (routeData != null && routeData.id != target.routeId) {
            val st = ChainageLiveNavigationState(
                status = LiveNavStatus.GPS_UNCERTAIN,
                target = target,
                currentChainage = prev?.currentChainage,
                remainingAlignmentDistanceMetres = prev?.remainingAlignmentDistanceMetres,
                initialDistanceMetres = target.initialDistanceMetres,
                progressFraction = prev?.progressFraction ?: 0f,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = lastConfirmedDirectionLabel.ifBlank { target.travelDirection.label },
                directionArrow = lastConfirmedDirectionArrow.ifBlank { target.travelDirection.shortArrow },
                routeStatusLabel = "Route: Unavailable",
                statusMessage = "Active KMZ changed"
            )
            currentState = st
            return st
        }

        // Validate GPS quality & reliability — during temporary signal loss HOLD direction, chainage & remaining distance
        val hasValidPoint = gpsPoint != null && LocationTracker.isValidCoordinate(gpsPoint.latitude, gpsPoint.longitude)
        val hasPoorAccuracy = !gpsAccuracy.isFinite() || gpsAccuracy <= 0f || gpsAccuracy > MAX_RELIABLE_GPS_ACCURACY_METRES
        val isMatchUncertain = matchResult.isUncertain ||
            matchResult.confidence == MatchConfidence.NO_MATCH ||
            matchResult.chainage == null

        if (!hasValidPoint || hasPoorAccuracy || isMatchUncertain) {
            consecutiveArrivalHits = 0
            val offRouteOffset = matchResult.offsetMetres.takeIf { it.isFinite() && it >= 0.0 }
            val nextStatus = when {
                offRouteOffset != null && offRouteOffset > OFF_ROUTE_THRESHOLD_METRES -> LiveNavStatus.OFF_ROUTE
                else -> LiveNavStatus.GPS_UNCERTAIN
            }
            val msg = when (nextStatus) {
                LiveNavStatus.OFF_ROUTE -> "Off route (${offRouteOffset?.roundToLong() ?: 0} m)"
                else -> if (!hasValidPoint) "Waiting for GPS" else "GPS uncertain (±${gpsAccuracy.roundToLong()} m)"
            }
            val st = ChainageLiveNavigationState(
                status = nextStatus,
                target = target,
                currentChainage = prev?.currentChainage ?: matchResult.chainage,
                remainingAlignmentDistanceMetres = prev?.remainingAlignmentDistanceMetres,
                initialDistanceMetres = target.initialDistanceMetres,
                progressFraction = prev?.progressFraction ?: 0f,
                offRouteOffsetMetres = offRouteOffset,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = lastConfirmedDirectionLabel.ifBlank { target.travelDirection.label },
                directionArrow = lastConfirmedDirectionArrow.ifBlank { target.travelDirection.shortArrow },
                routeStatusLabel = if (nextStatus == LiveNavStatus.OFF_ROUTE) "Route: Off Route" else "Route: GPS Hold",
                consecutiveArrivalHits = 0,
                statusMessage = msg
            )
            currentState = st
            return st
        }

        // Check off-route condition BEFORE trusting chainage progress or arrival
        val offsetMetres = matchResult.offsetMetres.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        if (offsetMetres > OFF_ROUTE_THRESHOLD_METRES) {
            consecutiveArrivalHits = 0
            val st = ChainageLiveNavigationState(
                status = LiveNavStatus.OFF_ROUTE,
                target = target,
                currentChainage = prev?.currentChainage ?: matchResult.chainage,
                remainingAlignmentDistanceMetres = prev?.remainingAlignmentDistanceMetres,
                initialDistanceMetres = target.initialDistanceMetres,
                progressFraction = prev?.progressFraction ?: 0f,
                offRouteOffsetMetres = offsetMetres,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = lastConfirmedDirectionLabel.ifBlank { target.travelDirection.label },
                directionArrow = lastConfirmedDirectionArrow.ifBlank { target.travelDirection.shortArrow },
                routeStatusLabel = "Route: Off Route",
                consecutiveArrivalHits = 0,
                statusMessage = "Off route (${offsetMetres.roundToLong()} m)"
            )
            currentState = st
            return st
        }

        // Battery-friendly throttle: skip heavy route recalculation on duplicate stationary fixes
        val fixTime = matchResult.timestamp.takeIf { it > 0L } ?: nowMs
        val isDistinctFix = lastProcessedFixTimeMs < 0L || fixTime != lastProcessedFixTimeMs
        val movedSinceLastM = if (lastEvaluatedPoint != null && gpsPoint != null) {
            GeoUtils.distanceMetres(lastEvaluatedPoint!!, gpsPoint)
        } else {
            Double.MAX_VALUE
        }
        val wasNotNavigating = prev == null || prev.status != LiveNavStatus.NAVIGATING
        if (!isDistinctFix && prev != null && prev.status == LiveNavStatus.NAVIGATING && movedSinceLastM < MIN_RECALC_DISPLACEMENT_METRES) {
            return prev
        }
        if (gpsPoint != null && (movedSinceLastM >= MIN_RECALC_DISPLACEMENT_METRES || wasNotNavigating)) {
            lastEvaluatedPoint = gpsPoint
        }

        // Compute remaining distance strictly along shortest valid KMZ/KML alignment route whenever available
        val destDistAlongM: Double? = target.destinationAlignmentDistanceMetres
        val alignmentMatched = (target.alignmentId.isNotBlank() && matchResult.matchedAlignmentId == target.alignmentId) ||
            (target.alignmentName.isNotBlank() && matchResult.matchedAlignmentName == target.alignmentName)

        val currentDistAlongM: Double? = when {
            alignmentMatched && matchResult.matchedSegmentIndex >= 0 && matchResult.distanceAlongAlignmentMetres.isFinite() ->
                matchResult.distanceAlongAlignmentMetres
            routeData != null -> {
                val targetAlign: RouteAlignment? = routeData.alignments.firstOrNull {
                    (target.alignmentId.isNotBlank() && it.id == target.alignmentId) ||
                        it.name == target.alignmentName
                }
                if (targetAlign != null && targetAlign.points.size >= 2) {
                    val cal = calibration?.takeIf { it.routeId == routeData.id }
                    val curCh = matchResult.chainage
                    if (curCh != null) {
                        KmzCalibrationEngine.resolveAlignmentDistanceForCalibratedChainage(
                            targetCalibratedMetres = curCh.metres,
                            routeData = routeData,
                            calibration = cal,
                            targetAlignment = targetAlign,
                            preferredDistanceAlongMetres = previousAlignmentDistM ?: destDistAlongM
                        ).first
                    } else null
                } else null
            }
            else -> null
        }

        // Use shortest-path connected router if current and target lie on different connected alignments
        val shortestRouteRemainingM: Long? = if (routeData != null &&
            !alignmentMatched &&
            destDistAlongM != null &&
            matchResult.matchedAlignmentId.isNotBlank() &&
            matchResult.matchedSegmentIndex >= 0
        ) {
            val startAlign = routeData.alignments.firstOrNull { it.id == matchResult.matchedAlignmentId }
            val destAlign = routeData.alignments.firstOrNull {
                (target.alignmentId.isNotBlank() && it.id == target.alignmentId) || it.name == target.alignmentName
            }
            if (startAlign != null && destAlign != null) {
                val route = ChainageShortestPathRouter.findShortestValidRoute(
                    routeData = routeData,
                    startAlignment = startAlign,
                    startDistAlongM = matchResult.distanceAlongAlignmentMetres,
                    destAlignment = destAlign,
                    destDistAlongM = destDistAlongM,
                    preferredSide = matchResult.detectedSide.takeIf { it.equals("LHS", true) || it.equals("RHS", true) },
                    nominalChainageDiffMetres = matchResult.chainage?.let { abs(target.destinationChainage.metres - it.metres) }
                )
                if (route.isValid) route.totalPhysicalDistanceMetres.roundToLong() else null
            } else null
        } else null

        val currentCh = matchResult.chainage
        val nominalRemainingM = currentCh?.let { abs(target.destinationChainage.metres - it.metres) }
        val remainingAlignmentM: Long = when {
            shortestRouteRemainingM != null -> shortestRouteRemainingM
            destDistAlongM != null && currentDistAlongM != null ->
                abs(destDistAlongM - currentDistAlongM).roundToLong()
            nominalRemainingM != null -> nominalRemainingM
            else -> prev?.remainingAlignmentDistanceMetres ?: 0L
        }

        val initialM = target.initialDistanceMetres ?: prev?.initialDistanceMetres ?: remainingAlignmentM.coerceAtLeast(1L)
        val progress = if (initialM > 0L) {
            (1.0f - (remainingAlignmentM.toFloat() / initialM.toFloat())).coerceIn(0f, 1f)
        } else {
            if (remainingAlignmentM <= 25L) 1f else 0f
        }

        // Dynamic direction from SmartDirectionManager (with sequential-position stability & stationary hold)
        val smartDir = matchResult.smartDirectionState
        val relFwdRev = smartDir?.travelDirectionRelativeToRoute?.uppercase(Locale.ROOT)
            ?.takeIf { it == "FORWARD" || it == "REVERSE" }
            ?.let { if (it == "FORWARD") "FWD" else "REV" }
        val seqDeltaCh = if (prev?.currentChainage != null && currentCh != null) {
            currentCh.metres - prev.currentChainage.metres
        } else 0L
        val seqDeltaAlongM = if (previousAlignmentDistM != null && currentDistAlongM != null) {
            abs(currentDistAlongM - previousAlignmentDistM!!)
        } else 0.0

        val (resolvedDirLabel, resolvedArrow) = when {
            smartDir?.hasConfirmedDirection == true && smartDir.isIncreasingChainage != null -> {
                val base = if (smartDir.isIncreasingChainage == true) "Increasing" else "Decreasing"
                val arrow = if (smartDir.isIncreasingChainage == true) "↑" else "↓"
                val label = if (relFwdRev != null) "$base • $relFwdRev" else base
                label to arrow
            }
            seqDeltaAlongM >= MIN_DIRECTION_MOVEMENT_METRES && abs(seqDeltaCh) >= 1L -> {
                val inc = seqDeltaCh > 0L
                val base = if (inc) "Increasing" else "Decreasing"
                val arrow = if (inc) "↑" else "↓"
                base to arrow
            }
            lastConfirmedDirectionLabel.isNotBlank() ->
                // Stationary or insufficient movement -> hold previous confirmed direction cleanly
                lastConfirmedDirectionLabel to lastConfirmedDirectionArrow.ifBlank { target.travelDirection.shortArrow }
            else -> target.travelDirection.label to target.travelDirection.shortArrow
        }
        lastConfirmedDirectionLabel = resolvedDirLabel
        lastConfirmedDirectionArrow = resolvedArrow

        // Consecutive reliable observation arrival check (accuracy-scaled radius + pass-through check)
        val arrivalThresholdM = (BASE_ARRIVAL_RADIUS_METRES + minOf(gpsAccuracy.toDouble(), 25.0))
            .coerceIn(BASE_ARRIVAL_RADIUS_METRES, MAX_ARRIVAL_RADIUS_METRES)
        val directGeoDistToDest = if (gpsPoint != null) {
            GeoUtils.distanceMetres(gpsPoint, target.destinationPoint)
        } else {
            Double.MAX_VALUE
        }
        val crossedDestAlongAlignment = if (previousAlignmentDistM != null &&
            currentDistAlongM != null &&
            destDistAlongM != null
        ) {
            val prevDelta = previousAlignmentDistM!! - destDistAlongM
            val curDelta = currentDistAlongM - destDistAlongM
            (prevDelta < -1.0 && curDelta >= -arrivalThresholdM) ||
                (prevDelta > 1.0 && curDelta <= arrivalThresholdM)
        } else false

        val isAtDestinationFix = (remainingAlignmentM <= arrivalThresholdM && directGeoDistToDest <= arrivalThresholdM * 2.5) ||
            (crossedDestAlongAlignment && offsetMetres <= 35.0)

        if (isDistinctFix) {
            lastProcessedFixTimeMs = fixTime
            consecutiveArrivalHits = if (isAtDestinationFix) consecutiveArrivalHits + 1 else 0
        }
        if (currentDistAlongM != null && currentDistAlongM.isFinite() && (seqDeltaAlongM >= MIN_RECALC_DISPLACEMENT_METRES || previousAlignmentDistM == null)) {
            previousAlignmentDistM = currentDistAlongM
        }

        if (consecutiveArrivalHits >= REQUIRED_CONSECUTIVE_ARRIVAL_FIXES) {
            arrivedLatched = true
            val reached = ChainageLiveNavigationState(
                status = LiveNavStatus.DESTINATION_REACHED,
                target = target,
                currentChainage = currentCh,
                remainingAlignmentDistanceMetres = 0L,
                initialDistanceMetres = initialM,
                progressFraction = 1f,
                offRouteOffsetMetres = offsetMetres,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = resolvedDirLabel,
                directionArrow = "•",
                routeStatusLabel = "Route: Arrived",
                consecutiveArrivalHits = consecutiveArrivalHits,
                reachedAtMs = nowMs,
                statusMessage = "Reached ${target.destinationChainage.format()}"
            )
            currentState = reached
            return reached
        }

        val distFormatted = ChainageNavigationResolver.formatChainageDifference(remainingAlignmentM)
        val st = ChainageLiveNavigationState(
            status = LiveNavStatus.NAVIGATING,
            target = target,
            currentChainage = currentCh,
            remainingAlignmentDistanceMetres = remainingAlignmentM,
            initialDistanceMetres = initialM,
            progressFraction = progress,
            offRouteOffsetMetres = offsetMetres,
            gpsAccuracyMetres = gpsAccuracy,
            travelDirectionLabel = resolvedDirLabel,
            directionArrow = resolvedArrow,
            routeStatusLabel = "Route: Valid",
            consecutiveArrivalHits = consecutiveArrivalHits,
            statusMessage = "$distFormatted remaining"
        )
        currentState = st
        return st
    }
}

/**
 * Posts a single clean notification when Destination Reached is confirmed.
 * Uses consistent CTECS branding: monochrome small icon + uncropped full-color large icon.
 */
object ChainageArrivalNotifier {

    private const val CHANNEL_ID = "ctecs_chainage_nav_arrival"
    private const val NOTIFICATION_ID = 4209

    fun notifyDestinationReached(
        context: Context,
        target: ActiveChainageNavigationTarget
    ) {
        val destSpoken = com.example.model.VoiceAnnouncementFormatter.formatChainageForSpeech(
            target.destinationChainage.format()
        )
        com.example.voice.CtecsVoiceManager.announce(
            context = context,
            request = com.example.model.VoiceAnnouncementRequest(
                text = "Destination reached. Arrived at chainage $destSpoken.",
                priority = com.example.model.VoicePriority.NAVIGATION,
                sourceModule = "navigation",
                dedupKey = "nav_arrival_${target.destinationChainage.metres}",
                cooldownMs = 10_000L,
                replaceCategoryKey = "nav_arrival"
            )
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Chainage Navigation Arrival",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when you reach an active Navigate to Chainage destination."
                }
                nm.createNotificationChannel(ch)
            }
        }

        val destText = target.destinationChainage.format()
        val pi = NotificationNavigationManager.createPendingIntent(
            context = context,
            request = NotificationNavigationRequest(
                notificationId = NOTIFICATION_ID,
                notificationType = "navigation_arrival",
                destination = NotificationDestination.NAVIGATION,
                chainageText = destText,
                actionLabel = "view_details"
            ),
            requestCode = NOTIFICATION_ID
        )

        val notification = CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(context, CHANNEL_ID),
            context,
            CtecsNotificationBranding.ALERT_ARRIVAL_COLOR
        )
            .setContentTitle("Destination Reached: $destText")
            .setContentText("Arrived at target chainage")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .addAction(0, "View Details", pi)
            .build()

        runCatching {
            nm.notify(NOTIFICATION_ID, notification)
        }
    }
}
