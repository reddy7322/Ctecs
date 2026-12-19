package com.example.globalchainage

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Automatic & User-Reviewable Highway Centreline Generator for Global Chainage Correction.
 *
 * - Detects an existing centreline if already present in the imported KML/KMZ.
 * - Otherwise generates a smooth centreline from paired LHS/RHS carriageways, road boundary
 *   polylines, or corridor polygons while excluding service roads and unrelated far roads.
 * - Handles curves & bends via arc-length resampling + local nearest-correspondence midpoints.
 * - Detects gaps & invalid geometry and maintains alignment direction.
 * - Never alters original geographic coordinates or original imported geometry.
 */
object CentrelineGenerator {

    private const val MIN_CORRIDOR_WIDTH_METRES = 3.0
    private const val MAX_CORRIDOR_WIDTH_METRES = 95.0
    private const val DEFAULT_RESAMPLE_STEP_METRES = 25.0
    private const val GAP_DETECTION_THRESHOLD_METRES = 45.0

    /**
     * Generates the best automatic centreline candidate for [pkg].
     * Always leaves original package geometry intact.
     */
    fun generateCentreline(
        pkg: ImportedAlignmentPackage,
        preferredSource: CentrelineSourceType? = null
    ): CentrelineResult {
        val excludedNames = pkg.geometries
            .filter { it.carriagewayClass == CarriagewayClass.SERVICE_ROAD }
            .map { it.name }
            .distinct()

        // 1. Existing centreline detection (stitching connected segments if split into multiple LineStrings)
        if (preferredSource == null || preferredSource == CentrelineSourceType.EXISTING_CENTRELINE) {
            val existingCl = findExistingCentreline(pkg)
            if (existingCl != null) {
                val allClPaths = pkg.geometries
                    .filter { it.carriagewayClass == CarriagewayClass.CENTRELINE && it.linePaths.isNotEmpty() }
                    .flatMap { it.linePaths }
                val stitched = if (allClPaths.size > 1) {
                    stitchSegments(allClPaths).maxByOrNull { GlobalKmlKmzParser.polylineLengthMetres(it) }
                        ?: existingCl.primaryPolyline
                } else {
                    existingCl.primaryPolyline
                }
                val cleanedLine = simplifyCollinearVertices(stitched, toleranceMetres = 0.4)
                return buildCentrelineResult(
                    sourceType = CentrelineSourceType.EXISTING_CENTRELINE,
                    sourceDescription = "Detected existing centreline '${existingCl.name}' (${existingCl.folderDisplay})",
                    rawPoints = orientWithPlacemarks(cleanedLine, pkg.chainagePlacemarks),
                    pkg = pkg,
                    pairedNames = listOf(existingCl.name),
                    excludedNames = excludedNames
                )
            }
        }

        // 2. Paired LHS & RHS carriageways (divided highways)
        if (preferredSource == null || preferredSource == CentrelineSourceType.GENERATED_FROM_LHS_RHS) {
            val lhsPoly = mergeCarriagewayPolylines(pkg, CarriagewayClass.LHS)
            val rhsPoly = mergeCarriagewayPolylines(pkg, CarriagewayClass.RHS)
            if (lhsPoly != null && rhsPoly != null) {
                val generated = computeMidlineBetweenBoundaries(lhsPoly.second, rhsPoly.second)
                if (generated != null && generated.points.size >= 2) {
                    val oriented = orientWithPlacemarks(generated.points, pkg.chainagePlacemarks)
                    return buildCentrelineResult(
                        sourceType = CentrelineSourceType.GENERATED_FROM_LHS_RHS,
                        sourceDescription = "Auto-generated from LHS & RHS carriageways (avg width ${String.format("%.1f", generated.avgWidthMetres)} m)",
                        rawPoints = oriented,
                        pkg = pkg,
                        pairedNames = listOf(lhsPoly.first, rhsPoly.first),
                        excludedNames = excludedNames + generated.rejectedNotes,
                        avgWidthMetres = generated.avgWidthMetres,
                        extraWarnings = generated.warnings
                    )
                }
            }
        }

        // 3. Paired unnamed / generic road boundaries (excluding service roads & far unrelated lines)
        if (preferredSource == null || preferredSource == CentrelineSourceType.GENERATED_FROM_BOUNDARIES) {
            val pair = findBestBoundaryPair(pkg)
            if (pair != null) {
                val generated = computeMidlineBetweenBoundaries(pair.first.second, pair.second.second)
                if (generated != null && generated.points.size >= 2) {
                    val oriented = orientWithPlacemarks(generated.points, pkg.chainagePlacemarks)
                    return buildCentrelineResult(
                        sourceType = CentrelineSourceType.GENERATED_FROM_BOUNDARIES,
                        sourceDescription = "Auto-generated from road boundaries '${pair.first.first}' & '${pair.second.first}'",
                        rawPoints = oriented,
                        pkg = pkg,
                        pairedNames = listOf(pair.first.first, pair.second.first),
                        excludedNames = excludedNames,
                        avgWidthMetres = generated.avgWidthMetres,
                        extraWarnings = generated.warnings
                    )
                }
            }
        }

        // 4. Corridor polygons / MultiPolygon -> split outer ring along longest axis into opposing edges and compute midline
        if (preferredSource == null || preferredSource == CentrelineSourceType.GENERATED_FROM_POLYGONS) {
            val polyCandidate = pkg.geometries
                .filter { it.carriagewayClass != CarriagewayClass.SERVICE_ROAD && it.polygonRings.isNotEmpty() }
                .maxByOrNull { it.lengthMetres }
            if (polyCandidate != null) {
                val ring = polyCandidate.polygonRings.maxByOrNull { GlobalKmlKmzParser.polylineLengthMetres(it) }
                if (ring != null && ring.size >= 4) {
                    val (sideA, sideB) = splitPolygonIntoOpposingSides(ring)
                    val generated = computeMidlineBetweenBoundaries(sideA, sideB)
                    if (generated != null && generated.points.size >= 2) {
                        val oriented = orientWithPlacemarks(generated.points, pkg.chainagePlacemarks)
                        return buildCentrelineResult(
                            sourceType = CentrelineSourceType.GENERATED_FROM_POLYGONS,
                            sourceDescription = "Auto-generated from corridor polygon '${polyCandidate.name}'",
                            rawPoints = oriented,
                            pkg = pkg,
                            pairedNames = listOf(polyCandidate.name),
                            excludedNames = excludedNames,
                            avgWidthMetres = generated.avgWidthMetres,
                            extraWarnings = generated.warnings
                        )
                    }
                }
            }
        }

        // 5. Primary longest non-service road alignment (stitch connected main segments if split)
        if (preferredSource == null || preferredSource == CentrelineSourceType.PRIMARY_ALIGNMENT) {
            val nonServiceLines = pkg.geometries
                .filter { it.carriagewayClass != CarriagewayClass.SERVICE_ROAD && it.linePaths.isNotEmpty() }
                .sortedByDescending { it.lengthMetres }
            val primary = nonServiceLines.firstOrNull()
            if (primary != null && primary.primaryPolyline.size >= 2) {
                val stitchedPrimary = if (primary.linePaths.size > 1) {
                    stitchSegments(primary.linePaths).maxByOrNull { GlobalKmlKmzParser.polylineLengthMetres(it) }
                        ?: primary.primaryPolyline
                } else {
                    primary.primaryPolyline
                }
                val cleanedPrimary = simplifyCollinearVertices(stitchedPrimary, toleranceMetres = 0.4)
                val oriented = orientWithPlacemarks(cleanedPrimary, pkg.chainagePlacemarks)
                return buildCentrelineResult(
                    sourceType = CentrelineSourceType.PRIMARY_ALIGNMENT,
                    sourceDescription = "Derived from primary corridor alignment '${primary.name}'",
                    rawPoints = oriented,
                    pkg = pkg,
                    pairedNames = listOf(primary.name),
                    excludedNames = excludedNames
                )
            }
        }

        // 6. Marker-guided fallback (if file only contained chainage points)
        if (pkg.chainagePlacemarks.size >= 2) {
            val pts = pkg.chainagePlacemarks.sortedBy { it.originalChainage.metres }.map { it.point }
            return buildCentrelineResult(
                sourceType = CentrelineSourceType.MARKER_GUIDED,
                sourceDescription = "Guided through ${pkg.chainagePlacemarks.size} chainage placemarks",
                rawPoints = pts,
                pkg = pkg,
                pairedNames = emptyList(),
                excludedNames = excludedNames,
                extraWarnings = listOf("No paired road boundaries or centreline polyline found; centreline traced through chainage placemarks.")
            )
        }

        return CentrelineResult(
            id = UUID.randomUUID().toString(),
            sourceType = CentrelineSourceType.MANUAL_SELECTION,
            sourceDescription = "Unable to automatically generate a centreline",
            points = emptyList(),
            cumulativeDistancesMetres = emptyList(),
            totalLengthMetres = 0.0,
            direction = AlignmentDirection.UNKNOWN,
            excludedGeometryNames = excludedNames,
            warnings = listOf("No valid corridor geometry or chainage markers available for centreline generation."),
            isApproved = false
        )
    }

    /**
     * Allows manual reversal of the generated centreline direction while preserving coordinates.
     */
    fun reverseCentrelineDirection(current: CentrelineResult): CentrelineResult {
        if (current.points.size < 2) return current
        val reversedPts = current.points.asReversed()
        val cumDist = computeCumulativeDistances(reversedPts)
        val flippedDir = when (current.direction) {
            AlignmentDirection.INCREASING -> AlignmentDirection.DECREASING
            AlignmentDirection.DECREASING -> AlignmentDirection.INCREASING
            AlignmentDirection.UNKNOWN -> AlignmentDirection.INCREASING
        }
        return current.copy(
            points = reversedPts,
            cumulativeDistancesMetres = cumDist,
            totalLengthMetres = cumDist.lastOrNull() ?: 0.0,
            direction = flippedDir,
            isManuallyAdjusted = true,
            isApproved = false
        )
    }

    /**
     * Allows user to manually select any specific imported geometry item as the centreline.
     */
    fun useGeometryAsCentreline(
        pkg: ImportedAlignmentPackage,
        geometry: ImportedGeometryItem
    ): CentrelineResult {
        val raw = geometry.primaryPolyline
        val oriented = orientWithPlacemarks(raw, pkg.chainagePlacemarks)
        return buildCentrelineResult(
            sourceType = CentrelineSourceType.MANUAL_SELECTION,
            sourceDescription = "Manually selected '${geometry.name}' (${geometry.carriagewayClass.label})",
            rawPoints = oriented,
            pkg = pkg,
            pairedNames = listOf(geometry.name),
            excludedNames = emptyList()
        ).copy(isManuallyAdjusted = true)
    }

    /**
     * Marks the centreline as user-approved for GPS matching and global chainage correction.
     */
    fun approveCentreline(current: CentrelineResult): CentrelineResult {
        return current.copy(isApproved = current.points.size >= 2)
    }

    private data class MidlineComputation(
        val points: List<GeoPoint>,
        val avgWidthMetres: Double,
        val warnings: List<String>,
        val rejectedNotes: List<String>
    )

    private fun computeMidlineBetweenBoundaries(
        boundaryA: List<GeoPoint>,
        boundaryB: List<GeoPoint>
    ): MidlineComputation? {
        if (boundaryA.size < 2 || boundaryB.size < 2) return null

        val lenA = GlobalKmlKmzParser.polylineLengthMetres(boundaryA)
        val lenB = GlobalKmlKmzParser.polylineLengthMetres(boundaryB)
        if (lenA < 10.0 || lenB < 10.0) return null

        // Align boundaryB orientation to match boundaryA
        val alignedB = alignPolylineOrientation(boundaryA, boundaryB)
        val step = if (max(lenA, lenB) > 25_000.0) 50.0 else DEFAULT_RESAMPLE_STEP_METRES
        val sampledA = resamplePolyline(boundaryA, step)

        val midPoints = ArrayList<GeoPoint>(sampledA.size)
        val widths = ArrayList<Double>(sampledA.size)
        val warnings = mutableListOf<String>()
        var rejectedFarSamples = 0

        for (ptA in sampledA) {
            val proj = projectOntoPolyline(ptA, alignedB)
            val width = proj.distanceMetres
            if (width in MIN_CORRIDOR_WIDTH_METRES..MAX_CORRIDOR_WIDTH_METRES) {
                midPoints.add(
                    GeoPoint(
                        latitude = (ptA.latitude + proj.projectedPoint.latitude) / 2.0,
                        longitude = (ptA.longitude + proj.projectedPoint.longitude) / 2.0,
                        altitude = (ptA.altitude + proj.projectedPoint.altitude) / 2.0
                    )
                )
                widths.add(width)
            } else if (width < MIN_CORRIDOR_WIDTH_METRES) {
                // Boundaries touch (e.g., taper / undivided join) — still include midpoint
                midPoints.add(
                    GeoPoint(
                        latitude = (ptA.latitude + proj.projectedPoint.latitude) / 2.0,
                        longitude = (ptA.longitude + proj.projectedPoint.longitude) / 2.0,
                        altitude = (ptA.altitude + proj.projectedPoint.altitude) / 2.0
                    )
                )
                widths.add(width)
            } else {
                rejectedFarSamples++
            }
        }

        if (midPoints.size < 2) return null

        val smoothed = smoothMidlinePreservingEndpoints(GlobalKmlKmzParser.dedupPoints(midPoints))
        val avgWidth = if (widths.isNotEmpty()) widths.average() else 0.0
        if (rejectedFarSamples > 0) {
            warnings.add("Excluded $rejectedFarSamples non-corresponding sample(s) wider than ${MAX_CORRIDOR_WIDTH_METRES.toInt()} m (possible service road or ramp).")
        }
        return MidlineComputation(
            points = smoothed,
            avgWidthMetres = avgWidth,
            warnings = warnings,
            rejectedNotes = emptyList()
        )
    }

    private fun findExistingCentreline(pkg: ImportedAlignmentPackage): ImportedGeometryItem? {
        val candidates = pkg.geometries.filter {
            it.carriagewayClass == CarriagewayClass.CENTRELINE && it.primaryPolyline.size >= 2
        }
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { it.lengthMetres }
    }

    private fun mergeCarriagewayPolylines(
        pkg: ImportedAlignmentPackage,
        targetClass: CarriagewayClass
    ): Pair<String, List<GeoPoint>>? {
        val items = pkg.geometries
            .filter { it.carriagewayClass == targetClass && it.linePaths.isNotEmpty() }
            .sortedByDescending { it.lengthMetres }
        if (items.isEmpty()) return null
        val best = items.first()
        val combined = stitchSegments(items.flatMap { it.linePaths })
        val pts = combined.maxByOrNull { GlobalKmlKmzParser.polylineLengthMetres(it) } ?: best.primaryPolyline
        return if (pts.size >= 2) best.name to pts else null
    }

    private fun findBestBoundaryPair(
        pkg: ImportedAlignmentPackage
    ): Pair<Pair<String, List<GeoPoint>>, Pair<String, List<GeoPoint>>>? {
        val candidates = pkg.geometries
            .filter {
                it.carriagewayClass != CarriagewayClass.SERVICE_ROAD &&
                    it.linePaths.isNotEmpty() &&
                    it.lengthMetres >= 40.0
            }
            .sortedByDescending { it.lengthMetres }
            .take(12)

        if (candidates.size < 2) return null

        var bestPair: Pair<Pair<String, List<GeoPoint>>, Pair<String, List<GeoPoint>>>? = null
        var bestScore = Double.NEGATIVE_INFINITY

        for (i in 0 until candidates.size) {
            for (j in i + 1 until candidates.size) {
                val a = candidates[i]
                val b = candidates[j]
                val polyA = a.primaryPolyline
                val polyB = alignPolylineOrientation(polyA, b.primaryPolyline)
                if (polyA.size < 2 || polyB.size < 2) continue

                val lenRatio = min(a.lengthMetres, b.lengthMetres) / max(a.lengthMetres, b.lengthMetres)
                if (lenRatio < 0.55) continue

                val midA = polyA[polyA.size / 2]
                val startDist = projectOntoPolyline(polyA.first(), polyB).distanceMetres
                val midDist = projectOntoPolyline(midA, polyB).distanceMetres
                val endDist = projectOntoPolyline(polyA.last(), polyB).distanceMetres
                val avgDist = (startDist + midDist + endDist) / 3.0

                if (avgDist in MIN_CORRIDOR_WIDTH_METRES..MAX_CORRIDOR_WIDTH_METRES) {
                    val consistency = 1.0 / (1.0 + abs(startDist - endDist))
                    val score = (a.lengthMetres + b.lengthMetres) * lenRatio * (0.5 + consistency)
                    if (score > bestScore) {
                        bestScore = score
                        bestPair = (a.name to polyA) to (b.name to polyB)
                    }
                }
            }
        }
        return bestPair
    }

    private fun splitPolygonIntoOpposingSides(ring: List<GeoPoint>): Pair<List<GeoPoint>, List<GeoPoint>> {
        val open = if (ring.size >= 4 && GeoUtils.distanceMetres(ring.first(), ring.last()) < 1.0) {
            ring.dropLast(1)
        } else ring

        // Find the two farthest vertices (approximate longitudinal ends of road polygon)
        var bestI = 0
        var bestJ = open.size / 2
        var maxDist = -1.0
        val stride = max(1, open.size / 40)
        for (i in open.indices step stride) {
            for (j in i + 1 until open.size step stride) {
                val d = GeoUtils.distanceMetres(open[i], open[j])
                if (d > maxDist) {
                    maxDist = d
                    bestI = i
                    bestJ = j
                }
            }
        }

        val sideA = mutableListOf<GeoPoint>()
        var idx = bestI
        while (true) {
            sideA.add(open[idx])
            if (idx == bestJ) break
            idx = (idx + 1) % open.size
        }

        val sideB = mutableListOf<GeoPoint>()
        idx = bestJ
        while (true) {
            sideB.add(open[idx])
            if (idx == bestI) break
            idx = (idx + 1) % open.size
        }
        return sideA to sideB.asReversed()
    }

    private fun buildCentrelineResult(
        sourceType: CentrelineSourceType,
        sourceDescription: String,
        rawPoints: List<GeoPoint>,
        pkg: ImportedAlignmentPackage,
        pairedNames: List<String>,
        excludedNames: List<String>,
        avgWidthMetres: Double? = null,
        extraWarnings: List<String> = emptyList()
    ): CentrelineResult {
        val deduped = GlobalKmlKmzParser.dedupPoints(rawPoints)
        val cleaned = if (deduped.size > 120) simplifyCollinearVertices(deduped, toleranceMetres = 0.35) else deduped
        val cumDist = computeCumulativeDistances(cleaned)
        val totalLen = cumDist.lastOrNull() ?: 0.0
        val warnings = extraWarnings.toMutableList()

        // Detect gaps / invalid jumps along generated centreline
        val gaps = mutableListOf<CentrelineGap>()
        if (cleaned.size >= 3) {
            val segLengths = (0 until cleaned.size - 1).map { GeoUtils.distanceMetres(cleaned[it], cleaned[it + 1]) }
            val medianSeg = segLengths.sorted()[segLengths.size / 2]
            val gapThreshold = max(GAP_DETECTION_THRESHOLD_METRES, medianSeg * 4.0)
            for (i in 0 until cleaned.size - 1) {
                val seg = segLengths[i]
                if (seg > gapThreshold && seg > 150.0) {
                    gaps.add(
                        CentrelineGap(
                            index = i,
                            fromPoint = cleaned[i],
                            toPoint = cleaned[i + 1],
                            gapMetres = seg,
                            distanceAlongMetres = cumDist[i]
                        )
                    )
                }
            }
        }
        if (gaps.isNotEmpty()) {
            warnings.add("Detected ${gaps.size} potential geometry gap(s) along centreline. Please inspect before applying.")
        }

        val direction = determineDirectionFromPlacemarks(cleaned, pkg.chainagePlacemarks)

        return CentrelineResult(
            id = UUID.randomUUID().toString(),
            sourceType = sourceType,
            sourceDescription = sourceDescription,
            points = cleaned,
            cumulativeDistancesMetres = cumDist,
            totalLengthMetres = totalLen,
            direction = direction,
            pairedBoundaryNames = pairedNames,
            excludedGeometryNames = excludedNames,
            gaps = gaps,
            warnings = warnings,
            averageCorridorWidthMetres = avgWidthMetres,
            isApproved = false
        )
    }

    private fun orientWithPlacemarks(
        polyline: List<GeoPoint>,
        placemarks: List<ChainagePlacemark>
    ): List<GeoPoint> {
        if (polyline.size < 2 || placemarks.size < 2) return polyline
        val sorted = placemarks.sortedBy { it.originalChainage.metres }
        val firstMarker = sorted.first().point
        val lastMarker = sorted.last().point
        val forwardCost = GeoUtils.distanceMetres(polyline.first(), firstMarker) +
            GeoUtils.distanceMetres(polyline.last(), lastMarker)
        val reverseCost = GeoUtils.distanceMetres(polyline.last(), firstMarker) +
            GeoUtils.distanceMetres(polyline.first(), lastMarker)
        return if (reverseCost + 10.0 < forwardCost) polyline.asReversed() else polyline
    }

    private fun determineDirectionFromPlacemarks(
        polyline: List<GeoPoint>,
        placemarks: List<ChainagePlacemark>
    ): AlignmentDirection {
        if (polyline.size < 2 || placemarks.size < 2) {
            return if (polyline.size >= 2) AlignmentDirection.INCREASING else AlignmentDirection.UNKNOWN
        }
        val nearStart = placemarks.minByOrNull { GeoUtils.distanceMetres(it.point, polyline.first()) }
        val nearEnd = placemarks.minByOrNull { GeoUtils.distanceMetres(it.point, polyline.last()) }
        return if (nearStart != null && nearEnd != null && nearStart.id != nearEnd.id) {
            if (nearEnd.originalChainage.metres >= nearStart.originalChainage.metres) {
                AlignmentDirection.INCREASING
            } else {
                AlignmentDirection.DECREASING
            }
        } else {
            AlignmentDirection.INCREASING
        }
    }

    private fun alignPolylineOrientation(reference: List<GeoPoint>, candidate: List<GeoPoint>): List<GeoPoint> {
        if (reference.size < 2 || candidate.size < 2) return candidate
        val forward = GeoUtils.distanceMetres(reference.first(), candidate.first()) +
            GeoUtils.distanceMetres(reference.last(), candidate.last())
        val reversed = GeoUtils.distanceMetres(reference.first(), candidate.last()) +
            GeoUtils.distanceMetres(reference.last(), candidate.first())
        return if (reversed < forward) candidate.asReversed() else candidate
    }

    private fun stitchSegments(segments: List<List<GeoPoint>>): List<List<GeoPoint>> {
        if (segments.size <= 1) return segments
        val remaining = segments.filter { it.size >= 2 }.toMutableList()
        val stitched = mutableListOf<List<GeoPoint>>()

        while (remaining.isNotEmpty()) {
            val current = remaining.removeAt(0).toMutableList()
            var extended = true
            while (extended) {
                extended = false
                var bestIdx = -1
                var bestDist = 35.0
                var attachAtEnd = true
                var reverseCand = false

                for (i in remaining.indices) {
                    val seg = remaining[i]
                    val dEndStart = GeoUtils.distanceMetres(current.last(), seg.first())
                    val dEndEnd = GeoUtils.distanceMetres(current.last(), seg.last())
                    val dStartEnd = GeoUtils.distanceMetres(current.first(), seg.last())
                    val dStartStart = GeoUtils.distanceMetres(current.first(), seg.first())
                    val minD = minOf(dEndStart, dEndEnd, dStartEnd, dStartStart)
                    if (minD < bestDist) {
                        bestDist = minD
                        bestIdx = i
                        when (minD) {
                            dEndStart -> { attachAtEnd = true; reverseCand = false }
                            dEndEnd -> { attachAtEnd = true; reverseCand = true }
                            dStartEnd -> { attachAtEnd = false; reverseCand = false }
                            else -> { attachAtEnd = false; reverseCand = true }
                        }
                    }
                }
                if (bestIdx >= 0) {
                    val seg = remaining.removeAt(bestIdx)
                    val ordered = if (reverseCand) seg.asReversed() else seg
                    if (attachAtEnd) {
                        current.addAll(ordered.drop(1))
                    } else {
                        current.addAll(0, ordered.dropLast(1))
                    }
                    extended = true
                }
            }
            stitched.add(GlobalKmlKmzParser.dedupPoints(current))
        }
        return stitched
    }

    internal fun resamplePolyline(points: List<GeoPoint>, stepMetres: Double): List<GeoPoint> {
        if (points.size < 2) return points
        val safeStep = stepMetres.coerceAtLeast(5.0)
        val result = mutableListOf(points.first())
        var cumDist = 0.0
        var nextDist = safeStep

        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val segLen = GeoUtils.distanceMetres(a, b)
            if (segLen < 1e-3) continue
            while (cumDist + segLen >= nextDist) {
                val frac = ((nextDist - cumDist) / segLen).coerceIn(0.0, 1.0)
                result.add(
                    GeoPoint(
                        latitude = a.latitude + frac * (b.latitude - a.latitude),
                        longitude = a.longitude + frac * (b.longitude - a.longitude),
                        altitude = a.altitude + frac * (b.altitude - a.altitude)
                    )
                )
                nextDist += safeStep
            }
            cumDist += segLen
        }
        if (GeoUtils.distanceMetres(result.last(), points.last()) > 0.5) {
            result.add(points.last())
        }
        return result
    }

    private fun smoothMidlinePreservingEndpoints(points: List<GeoPoint>): List<GeoPoint> {
        if (points.size < 3) return points
        val out = ArrayList<GeoPoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.size - 1) {
            val prev = points[i - 1]
            val curr = points[i]
            val next = points[i + 1]
            out.add(
                GeoPoint(
                    latitude = (prev.latitude + 2.0 * curr.latitude + next.latitude) / 4.0,
                    longitude = (prev.longitude + 2.0 * curr.longitude + next.longitude) / 4.0,
                    altitude = (prev.altitude + 2.0 * curr.altitude + next.altitude) / 4.0
                )
            )
        }
        out.add(points.last())
        return out
    }

    /**
     * Gentle Douglas-Peucker simplification removing redundant near-collinear CAD vertices
     * while preserving true curves, bends, endpoints, and full geographic accuracy.
     */
    internal fun simplifyCollinearVertices(
        points: List<GeoPoint>,
        toleranceMetres: Double = 0.4
    ): List<GeoPoint> {
        if (points.size <= 3 || toleranceMetres <= 0.0) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            if (end - start <= 1) continue
            var maxDist = -1.0
            var maxIdx = -1
            val a = points[start]
            val b = points[end]
            for (i in (start + 1) until end) {
                val d = GeoUtils.projectPointToSegment(points[i], a, b).perpendicularDistance
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }
            if (maxDist > toleranceMetres && maxIdx > start) {
                keep[maxIdx] = true
                stack.addLast(start to maxIdx)
                stack.addLast(maxIdx to end)
            }
        }

        val result = ArrayList<GeoPoint>(points.size)
        for (i in points.indices) {
            if (keep[i]) result.add(points[i])
        }
        return if (result.size >= 2) result else points
    }

    internal data class PolylineProjection(
        val projectedPoint: GeoPoint,
        val distanceMetres: Double,
        val distanceAlongMetres: Double,
        val segmentIndex: Int
    )

    internal fun computeCumulativeDistances(points: List<GeoPoint>): List<Double> {
        if (points.isEmpty()) return emptyList()
        val cum = ArrayList<Double>(points.size)
        cum.add(0.0)
        var acc = 0.0
        for (i in 1 until points.size) {
            acc += GeoUtils.distanceMetres(points[i - 1], points[i])
            cum.add(acc)
        }
        return cum
    }

    internal fun projectOntoPolyline(
        point: GeoPoint,
        polyline: List<GeoPoint>,
        cumDistances: List<Double>? = null
    ): PolylineProjection {
        if (polyline.isEmpty()) {
            return PolylineProjection(point, Double.MAX_VALUE, 0.0, 0)
        }
        if (polyline.size == 1) {
            return PolylineProjection(polyline[0], GeoUtils.distanceMetres(point, polyline[0]), 0.0, 0)
        }
        val cum = cumDistances ?: computeCumulativeDistances(polyline)
        var bestDist = Double.MAX_VALUE
        var bestProj = polyline[0]
        var bestAlong = 0.0
        var bestSeg = 0

        for (i in 0 until polyline.size - 1) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val segProj = GeoUtils.projectPointToSegment(point, a, b)
            if (segProj.perpendicularDistance < bestDist) {
                bestDist = segProj.perpendicularDistance
                bestProj = segProj.projectedPoint
                val segLen = cum[i + 1] - cum[i]
                bestAlong = cum[i] + segProj.t * segLen
                bestSeg = i
            }
        }
        return PolylineProjection(
            projectedPoint = bestProj,
            distanceMetres = bestDist,
            distanceAlongMetres = bestAlong,
            segmentIndex = bestSeg
        )
    }

    internal fun interpolatePointAtDistance(
        polyline: List<GeoPoint>,
        cumDistances: List<Double>,
        targetDistanceMetres: Double
    ): GeoPoint {
        if (polyline.isEmpty()) return GeoPoint(0.0, 0.0)
        if (polyline.size == 1 || targetDistanceMetres <= 0.0) return polyline.first()
        val total = cumDistances.lastOrNull() ?: 0.0
        if (targetDistanceMetres >= total) return polyline.last()

        for (i in 0 until polyline.size - 1) {
            val d0 = cumDistances[i]
            val d1 = cumDistances[i + 1]
            if (targetDistanceMetres in d0..d1) {
                val segLen = d1 - d0
                val frac = if (segLen > 1e-6) ((targetDistanceMetres - d0) / segLen).coerceIn(0.0, 1.0) else 0.0
                val a = polyline[i]
                val b = polyline[i + 1]
                return GeoPoint(
                    latitude = a.latitude + frac * (b.latitude - a.latitude),
                    longitude = a.longitude + frac * (b.longitude - a.longitude),
                    altitude = a.altitude + frac * (b.altitude - a.altitude)
                )
            }
        }
        return polyline.last()
    }
}
