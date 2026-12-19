package com.example.ui.map

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import com.example.model.MiniMapOrientationMode
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Distinguishes calculated geodesic distance markers along the KMZ/KML centreline
 * from physical kilometre stones and mile stones parsed directly from the source file.
 */
enum class CentrelineMarkerKind {
    /** Calculated marker placed every 500 m (500 m, 1.5 km, 2.5 km, ...) along actual route geometry. */
    CALCULATED_500M,
    /** Calculated milestone marker placed every 1 km (1 km, 2 km, 3 km, ...) along actual route geometry. */
    CALCULATED_1KM,
    /** Physical kilometre stone genuinely present in the source KMZ/KML file. */
    SOURCE_KM_STONE,
    /** Physical mile stone genuinely present in the source KMZ/KML file. */
    SOURCE_MILE_STONE
}

/**
 * Adaptive detail tier for decluttering markers and labels smoothly as zoom changes.
 */
enum class MiniMapDetailLevel {
    /** Close-up walking / low-speed detail (span <= 950 m): road shoulders, dashed guide, 500 m & 1 km labels. */
    CLOSE,
    /** Standard cruising detail (span <= 3,000 m): road casing, 500 m dots, 1 km labels & source stones. */
    MEDIUM,
    /** Wide route overview (span > 3,000 m): uncluttered corridor, 1 km milestones & source stones. */
    OVERVIEW
}

/**
 * Secondary parallel alignment descriptor (e.g., LHS/RHS carriageway or service road)
 * for subtle carriageway visual differentiation on the display-only mini map.
 */
data class SecondaryAlignmentGeometry(
    val points: List<GeoPoint>,
    val carriagewayType: String,
    val name: String
)

/**
 * Immutable visual marker descriptor for the display-only KMZ/KML centreline mini map.
 * Strictly read-only — never fed back into any chainage, calibration, GPS, or direction engine.
 */
data class CentrelineMiniMapMarker(
    val point: GeoPoint,
    val distanceAlongRouteMetres: Double,
    val kind: CentrelineMarkerKind,
    val label: String,
    val isFromSourceData: Boolean
)

/**
 * Pure read-only visual snapshot of an imported KMZ/KML project for offline centreline rendering.
 */
data class CentrelineMiniMapModel(
    val routeId: String?,
    val routeName: String,
    val primaryCentrelinePoints: List<GeoPoint>,
    val secondaryAlignments: List<List<GeoPoint>>,
    val totalRouteLengthMetres: Double,
    val calculated500mMarkers: List<CentrelineMiniMapMarker>,
    val calculated1kmMarkers: List<CentrelineMiniMapMarker>,
    val sourcePhysicalStones: List<CentrelineMiniMapMarker>,
    val secondaryAlignmentGeometries: List<SecondaryAlignmentGeometry> = emptyList(),
    val primaryCarriagewayType: String = "MAIN"
) {
    val hasCentreline: Boolean
        get() = primaryCentrelinePoints.size >= 2

    val allCalculatedMarkers: List<CentrelineMiniMapMarker>
        get() = (calculated500mMarkers + calculated1kmMarkers).sortedBy { it.distanceAlongRouteMetres }

    val sourceKmStones: List<CentrelineMiniMapMarker>
        get() = sourcePhysicalStones.filter { it.kind == CentrelineMarkerKind.SOURCE_KM_STONE }

    val sourceMileStones: List<CentrelineMiniMapMarker>
        get() = sourcePhysicalStones.filter { it.kind == CentrelineMarkerKind.SOURCE_MILE_STONE }

    companion object {
        val EMPTY = CentrelineMiniMapModel(
            routeId = null,
            routeName = "",
            primaryCentrelinePoints = emptyList(),
            secondaryAlignments = emptyList(),
            totalRouteLengthMetres = 0.0,
            calculated500mMarkers = emptyList(),
            calculated1kmMarkers = emptyList(),
            sourcePhysicalStones = emptyList(),
            secondaryAlignmentGeometries = emptyList(),
            primaryCarriagewayType = "MAIN"
        )
    }
}

/**
 * Local 2D metric projection helper for offline vector centreline display.
 */
data class LocalMetricPoint(
    val xMetres: Double,
    val yMetres: Double
)

/**
 * Read-only smart navigation-style viewport framing result.
 */
data class SmartMiniMapViewport(
    val centerXMetres: Double,
    val centerYMetres: Double,
    val spanMetres: Double,
    val rotationDegrees: Float,
    val isDirectionUpActive: Boolean,
    val detailLevel: MiniMapDetailLevel,
    val effectiveBearingDegrees: Float?
)

/**
 * Pure read-only split of an alignment polyline into route already traversed (behind) and
 * route remaining ahead relative to the live GPS position and travel direction.
 * Never mutates the source KMZ/KML coordinate list.
 */
data class SplitRouteGeometry(
    val behindPoints: List<GeoPoint>,
    val aheadPoints: List<GeoPoint>,
    val projectedPoint: GeoPoint?,
    val splitSegmentIndex: Int
)

/**
 * Pure, read-only, side-effect-free geometry, adaptive framing & distance-marker engine
 * for the CTECS Smart Display-Only KMZ/KML Centreline Mini Map.
 *
 * Guarantees:
 * - Preserves original imported KMZ/KML centreline geometry.
 * - Places 500 m and 1 km markers strictly by cumulative geodesic distance along the route
 *   polyline (NEVER straight-line distance).
 * - Displays physical kilometre stones and mile stones ONLY when present in the source KMZ/KML;
 *   NEVER invents physical stones if absent from the source file.
 * - Provides Google Maps-inspired adaptive speed/accuracy zoom, Direction-Up / North-Up orientation
 *   with forward look-ahead framing, and automatic label/detail decluttering.
 * - Purely read-only visual derivation: cannot mutate chainage, GPS, calibration, LHS/RHS,
 *   project settings, or Survey state.
 */
object KmzCentrelineMiniMapEngine {

    const val INTERVAL_500M = 500.0
    const val INTERVAL_1KM = 1000.0
    const val MILESTONE_APPROACH_GLOW_METRES = 160.0
    private const val MAX_GENERATED_MARKERS = 4_000
    private const val WHOLE_KM_TOLERANCE_METRES = 15L

    private val MILE_STONE_REGEX = Regex(
        """(?i)\b(mile\s*stone|milestone|mile\s*\d+|m\.s\.|ms[\s\-_#]*\d+|\d+\s*mi\b|mi[\s\-_#]*\d+)\b"""
    )
    private val EXPLICIT_KM_STONE_REGEX = Regex(
        """(?i)\b(km\s*stone|kilometre\s*stone|kilometer\s*stone|km[\s\-_#]*\d+(?:\.\d+)?|\d+\s*km|ch[\s\-_#]*\d+\+000)\b"""
    )

    /**
     * Builds the read-only visual centreline model from an imported [RouteData].
     */
    fun buildModel(routeData: RouteData?): CentrelineMiniMapModel {
        if (routeData == null) return CentrelineMiniMapModel.EMPTY

        val validAlignments = routeData.alignments.filter { it.points.size >= 2 }
        val primaryAlignment = selectPrimaryCentreline(routeData, validAlignments)
        val primaryPoints = primaryAlignment?.points.orEmpty()
        val secondaryAlignObjs = validAlignments.filter { it.id != primaryAlignment?.id }
        val secondaryPolylines = secondaryAlignObjs.map { it.points }
        val secondaryGeoms = secondaryAlignObjs.map { align ->
            SecondaryAlignmentGeometry(
                points = align.points,
                carriagewayType = align.carriagewayType,
                name = align.name
            )
        }

        val combinedSourceMarkers = if (routeData.physicalStones.isEmpty()) {
            routeData.markers
        } else {
            (routeData.markers + routeData.physicalStones).distinctBy {
                "${it.label.trim().lowercase(Locale.ROOT)}:${"%.6f".format(Locale.US, it.point.latitude)}:${"%.6f".format(Locale.US, it.point.longitude)}"
            }
        }

        if (primaryPoints.size < 2) {
            val stones = extractSourcePhysicalStones(combinedSourceMarkers, emptyList())
            return CentrelineMiniMapModel(
                routeId = routeData.id,
                routeName = routeData.name,
                primaryCentrelinePoints = primaryPoints,
                secondaryAlignments = secondaryPolylines,
                totalRouteLengthMetres = 0.0,
                calculated500mMarkers = emptyList(),
                calculated1kmMarkers = emptyList(),
                sourcePhysicalStones = stones,
                secondaryAlignmentGeometries = secondaryGeoms,
                primaryCarriagewayType = primaryAlignment?.carriagewayType ?: "MAIN"
            )
        }

        val (totalLenM, markers500m, markers1km) = generateGeodesicDistanceMarkers(primaryPoints)
        val physicalStones = extractSourcePhysicalStones(combinedSourceMarkers, primaryPoints)

        return CentrelineMiniMapModel(
            routeId = routeData.id,
            routeName = routeData.name,
            primaryCentrelinePoints = primaryPoints,
            secondaryAlignments = secondaryPolylines,
            totalRouteLengthMetres = totalLenM,
            calculated500mMarkers = markers500m,
            calculated1kmMarkers = markers1km,
            sourcePhysicalStones = physicalStones,
            secondaryAlignmentGeometries = secondaryGeoms,
            primaryCarriagewayType = primaryAlignment?.carriagewayType ?: "MAIN"
        )
    }

    /**
     * Selects the primary centreline alignment from [routeData], honoring user-selected alignment
     * first, then explicit MAIN/BHS centreline, then longest alignment polyline.
     */
    private fun selectPrimaryCentreline(
        routeData: RouteData,
        validAlignments: List<RouteAlignment>
    ): RouteAlignment? {
        if (validAlignments.isEmpty()) return null
        val selectedId = routeData.selectedAlignmentId
        if (!selectedId.isNullOrBlank()) {
            validAlignments.firstOrNull { it.id == selectedId }?.let { return it }
        }
        val mainOrMedian = validAlignments.filter {
            val cw = it.carriagewayType.trim().uppercase(Locale.ROOT)
            cw == "MAIN" || cw == "BHS"
        }
        return (if (mainOrMedian.isNotEmpty()) mainOrMedian else validAlignments)
            .maxByOrNull { it.totalLengthMetres }
    }

    /**
     * Walks the original polyline geometry segment-by-segment using geodesic distance
     * ([GeoUtils.distanceMetres]) and places:
     * - 500 m markers at 500 m, 1500 m, 2500 m, ... along the actual route
     * - 1 km milestone markers at 1000 m, 2000 m, 3000 m, ... along the actual route
     *
     * Never uses straight-line distance between endpoints.
     */
    fun generateGeodesicDistanceMarkers(
        centrelinePoints: List<GeoPoint>
    ): Triple<Double, List<CentrelineMiniMapMarker>, List<CentrelineMiniMapMarker>> {
        if (centrelinePoints.size < 2) {
            return Triple(0.0, emptyList(), emptyList())
        }

        val markers500m = mutableListOf<CentrelineMiniMapMarker>()
        val markers1km = mutableListOf<CentrelineMiniMapMarker>()

        var cumulativeM = 0.0
        var nextTargetM = INTERVAL_500M
        var generatedCount = 0

        for (i in 0 until centrelinePoints.lastIndex) {
            val p1 = centrelinePoints[i]
            val p2 = centrelinePoints[i + 1]
            val segLenM = GeoUtils.distanceMetres(p1, p2)
            if (segLenM <= 1e-6) continue

            val segEndM = cumulativeM + segLenM
            while (nextTargetM <= segEndM + 1e-4 && generatedCount < MAX_GENERATED_MARKERS) {
                val t = ((nextTargetM - cumulativeM) / segLenM).coerceIn(0.0, 1.0)
                val interpPoint = GeoPoint(
                    latitude = p1.latitude + (p2.latitude - p1.latitude) * t,
                    longitude = p1.longitude + (p2.longitude - p1.longitude) * t
                )
                val roundedMetres = nextTargetM.roundToLong()
                val isFullKm = (roundedMetres % 1000L) == 0L
                if (isFullKm) {
                    val kmNumber = roundedMetres / 1000L
                    markers1km.add(
                        CentrelineMiniMapMarker(
                            point = interpPoint,
                            distanceAlongRouteMetres = nextTargetM,
                            kind = CentrelineMarkerKind.CALCULATED_1KM,
                            label = "$kmNumber km",
                            isFromSourceData = false
                        )
                    )
                } else {
                    val label = if (roundedMetres < 1000L) {
                        "${roundedMetres} m"
                    } else {
                        String.format(Locale.US, "%.1f km", roundedMetres / 1000.0)
                    }
                    markers500m.add(
                        CentrelineMiniMapMarker(
                            point = interpPoint,
                            distanceAlongRouteMetres = nextTargetM,
                            kind = CentrelineMarkerKind.CALCULATED_500M,
                            label = label,
                            isFromSourceData = false
                        )
                    )
                }
                nextTargetM += INTERVAL_500M
                generatedCount++
            }
            cumulativeM = segEndM
        }

        return Triple(cumulativeM, markers500m, markers1km)
    }

    /**
     * Extracts ONLY physical kilometre stones and mile stones that genuinely exist in
     * [sourceMarkers] from the imported KMZ/KML file.
     *
     * Strictly NEVER invents physical kilometre or mile stones when absent from source data.
     */
    fun extractSourcePhysicalStones(
        sourceMarkers: List<RouteMarker>,
        centrelinePoints: List<GeoPoint>
    ): List<CentrelineMiniMapMarker> {
        if (sourceMarkers.isEmpty()) return emptyList()

        val result = mutableListOf<CentrelineMiniMapMarker>()
        for (marker in sourceMarkers) {
            if (isSyntheticGeneratedMarker(marker)) continue

            val combinedMeta = "${marker.label} ${marker.folderName} ${marker.description}".trim()
            val kind = classifySourceStoneKind(marker, combinedMeta) ?: continue
            val distAlong = if (centrelinePoints.size >= 2) {
                estimateDistanceAlongPolyline(marker.point, centrelinePoints)
            } else {
                marker.chainage.metres.toDouble()
            }
            val displayLabel = formatSourceStoneLabel(marker, kind)
            result.add(
                CentrelineMiniMapMarker(
                    point = marker.point,
                    distanceAlongRouteMetres = distAlong,
                    kind = kind,
                    label = displayLabel,
                    isFromSourceData = true
                )
            )
        }
        return result.sortedBy { it.distanceAlongRouteMetres }
    }

    private fun isSyntheticGeneratedMarker(marker: RouteMarker): Boolean {
        val idLower = marker.id.trim().lowercase(Locale.ROOT)
        val descLower = marker.description.trim().lowercase(Locale.ROOT)
        val folderLower = marker.folderName.trim().lowercase(Locale.ROOT)
        return idLower.startsWith("path-baseline") ||
            idLower.startsWith("auto-") ||
            descLower.contains("path start baseline") ||
            descLower.contains("path end baseline") ||
            descLower.contains("path baseline") ||
            descLower.contains("auto-generated") ||
            folderLower.contains("auto-generated")
    }

    private fun classifySourceStoneKind(
        marker: RouteMarker,
        combinedMeta: String
    ): CentrelineMarkerKind? {
        if (MILE_STONE_REGEX.containsMatchIn(combinedMeta)) {
            return CentrelineMarkerKind.SOURCE_MILE_STONE
        }
        if (EXPLICIT_KM_STONE_REGEX.containsMatchIn(combinedMeta)) {
            val mod = ((marker.chainage.metres % 1000L) + 1000L) % 1000L
            val isWholeKm = mod <= WHOLE_KM_TOLERANCE_METRES || mod >= (1000L - WHOLE_KM_TOLERANCE_METRES)
            val explicitlyNamedStone = combinedMeta.contains("stone", ignoreCase = true) ||
                combinedMeta.trim().startsWith("km", ignoreCase = true)
            if (isWholeKm || explicitlyNamedStone) {
                return CentrelineMarkerKind.SOURCE_KM_STONE
            }
        }
        val trimmedLabel = marker.label.trim()
        if (Regex("""^\d+\+000$""").matches(trimmedLabel)) {
            return CentrelineMarkerKind.SOURCE_KM_STONE
        }
        return null
    }

    private fun formatSourceStoneLabel(marker: RouteMarker, kind: CentrelineMarkerKind): String {
        val cleaned = marker.label.trim()
        if (cleaned.isNotBlank() && cleaned.length <= 12) {
            return cleaned
        }
        return when (kind) {
            CentrelineMarkerKind.SOURCE_MILE_STONE -> {
                val num = Regex("""\d+(?:\.\d+)?""").find(cleaned)?.value
                if (num != null) "MS $num" else "MS"
            }
            CentrelineMarkerKind.SOURCE_KM_STONE -> {
                val km = (marker.chainage.metres.toDouble() / 1000.0).roundToInt()
                "KM $km"
            }
            else -> cleaned
        }
    }

    private fun estimateDistanceAlongPolyline(point: GeoPoint, polyline: List<GeoPoint>): Double {
        if (polyline.size < 2) return 0.0
        var bestDistAlong = 0.0
        var bestPerp = Double.MAX_VALUE
        var cumulative = 0.0
        for (i in 0 until polyline.lastIndex) {
            val p1 = polyline[i]
            val p2 = polyline[i + 1]
            val segLen = GeoUtils.distanceMetres(p1, p2)
            val proj = GeoUtils.projectPointToSegment(point, p1, p2)
            if (proj.perpendicularDistance < bestPerp) {
                bestPerp = proj.perpendicularDistance
                bestDistAlong = cumulative + proj.t * segLen
            }
            cumulative += segLen
        }
        return bestDistAlong
    }

    /**
     * Projects [point] into local equirectangular metres relative to [origin]
     * (East = +X, South = +Y for standard Android Canvas coordinates).
     */
    fun projectToLocalMetres(point: GeoPoint, origin: GeoPoint): LocalMetricPoint {
        val cosLat = cos(Math.toRadians(origin.latitude)).coerceAtLeast(0.1)
        val dx = (point.longitude - origin.longitude) * 111_320.0 * cosLat
        val dy = -(point.latitude - origin.latitude) * 110_540.0
        return LocalMetricPoint(dx, dy)
    }

    /**
     * Estimates the local road centreline tangent compass bearing (0° = North, 90° = East)
     * nearest to [referencePoint], used as a clean fallback for Direction-Up orientation
     * when the device is stationary or walking slowly without a sensor bearing.
     */
    fun estimateRouteTangentBearing(
        projectedCentreline: List<LocalMetricPoint>,
        referencePoint: LocalMetricPoint
    ): Float? {
        if (projectedCentreline.size < 2) return null
        var bestIdx = 0
        var bestDist = Double.MAX_VALUE
        for (i in projectedCentreline.indices) {
            val d = hypot(
                projectedCentreline[i].xMetres - referencePoint.xMetres,
                projectedCentreline[i].yMetres - referencePoint.yMetres
            )
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        val prevIdx = (bestIdx - 1).coerceAtLeast(0)
        val nextIdx = (bestIdx + 1).coerceAtMost(projectedCentreline.lastIndex)
        val dx = projectedCentreline[nextIdx].xMetres - projectedCentreline[prevIdx].xMetres
        val dy = projectedCentreline[nextIdx].yMetres - projectedCentreline[prevIdx].yMetres
        if (hypot(dx, dy) < 1e-4) return null
        val deg = ((Math.toDegrees(atan2(dx, -dy)) % 360.0) + 360.0) % 360.0
        return deg.toFloat()
    }

    /**
     * Computes adaptive zoom span (metres) inspired by Google Maps navigation:
     * - Walking / slow inspection (< 2.0 m/s): crisp close corridor (~550–700 m) showing road geometry & 500 m ticks.
     * - Slow vehicle (2–8 m/s): balanced ~950 m view.
     * - Arterial / urban cruise (8–17 m/s): ~1,450 m view showing multiple 500 m & 1 km milestones ahead.
     * - Highway speed (> 17 m/s): ~2,150 m forward-looking corridor.
     * - Gently widens when GPS accuracy is degraded so the accuracy ring stays naturally framed.
     */
    fun resolveAdaptiveSpanMetres(
        speedMps: Float?,
        gpsAccuracyMetres: Float
    ): Double {
        val validSpeed = speedMps?.takeIf { it.isFinite() && it >= 0f }
        val baseSpan = when {
            validSpeed == null -> 1_250.0
            validSpeed < 1.8f -> 680.0
            validSpeed < 5.5f -> 950.0
            validSpeed < 12.0f -> 1_350.0
            validSpeed < 20.0f -> 1_750.0
            else -> 2_250.0
        }
        val accuracyPadding = if (gpsAccuracyMetres.isFinite() && gpsAccuracyMetres > 15f) {
            ((gpsAccuracyMetres - 15f) * 14.0).coerceIn(0.0, 700.0)
        } else {
            0.0
        }
        return (baseSpan + accuracyPadding).coerceIn(520.0, 3_200.0)
    }

    /**
     * Resolves clean detail level for marker/label decluttering based on current viewport span.
     */
    fun resolveDetailLevel(spanMetres: Double): MiniMapDetailLevel = when {
        spanMetres <= 950.0 -> MiniMapDetailLevel.CLOSE
        spanMetres <= 3_000.0 -> MiniMapDetailLevel.MEDIUM
        else -> MiniMapDetailLevel.OVERVIEW
    }

    /**
     * Returns true when [markerPoint] is within [MILESTONE_APPROACH_GLOW_METRES] of [gpsPoint]
     * so upcoming 1 km milestones receive a subtle navigation approach highlight.
     */
    fun isApproachingMilestone(
        gpsPoint: LocalMetricPoint?,
        markerPoint: LocalMetricPoint,
        thresholdMetres: Double = MILESTONE_APPROACH_GLOW_METRES
    ): Boolean {
        if (gpsPoint == null) return false
        return hypot(
            markerPoint.xMetres - gpsPoint.xMetres,
            markerPoint.yMetres - gpsPoint.yMetres
        ) <= thresholdMetres
    }

    /**
     * Computes the full Google Maps-inspired read-only navigation viewport:
     * - Adaptive speed/accuracy zoom when live GPS is near the route.
     * - Direction-Up rotation with subtle forward look-ahead framing so upcoming road & milestones
     *   occupy the majority of the screen, OR clean North-Up orientation.
     * - Full-corridor auto-fit when GPS is unavailable or far off-route.
     */
    fun computeSmartViewport(
        projectedCentreline: List<LocalMetricPoint>,
        projectedGps: LocalMetricPoint?,
        speedMps: Float? = null,
        gpsAccuracyMetres: Float = 0f,
        bearingDegrees: Float? = null,
        orientationMode: MiniMapOrientationMode = MiniMapOrientationMode.DIRECTION_UP
    ): SmartMiniMapViewport {
        val validGpsBearing = bearingDegrees?.takeIf { it.isFinite() }?.let { ((it % 360f) + 360f) % 360f }
        val fallbackTangent = if (projectedGps != null && projectedCentreline.size >= 2) {
            estimateRouteTangentBearing(projectedCentreline, projectedGps)
        } else {
            null
        }
        val effectiveBearing = validGpsBearing ?: fallbackTangent

        val minDistToRoute = if (projectedGps != null && projectedCentreline.isNotEmpty()) {
            projectedCentreline.minOfOrNull { v ->
                hypot(v.xMetres - projectedGps.xMetres, v.yMetres - projectedGps.yMetres)
            } ?: Double.MAX_VALUE
        } else {
            Double.MAX_VALUE
        }

        val followGps = projectedGps != null && (projectedCentreline.isEmpty() || minDistToRoute <= 2_500.0)
        if (followGps && projectedGps != null) {
            val adaptiveSpan = resolveAdaptiveSpanMetres(speedMps, gpsAccuracyMetres)
            val directionUp = orientationMode != MiniMapOrientationMode.NORTH_UP && effectiveBearing != null
            val rotationDeg = if (directionUp && effectiveBearing != null) -effectiveBearing else 0f

            // Subtle Google Maps-style forward look-ahead offset (places GPS slightly below center in Direction-Up
            // so ~62% of the mini map shows the upcoming road and milestones ahead)
            val lookAheadM = if (directionUp && effectiveBearing != null) adaptiveSpan * 0.14 else 0.0
            val rad = if (effectiveBearing != null) Math.toRadians(effectiveBearing.toDouble()) else 0.0
            val centerX = projectedGps.xMetres + sin(rad) * lookAheadM
            val centerY = projectedGps.yMetres - cos(rad) * lookAheadM

            return SmartMiniMapViewport(
                centerXMetres = centerX,
                centerYMetres = centerY,
                spanMetres = adaptiveSpan,
                rotationDegrees = rotationDeg,
                isDirectionUpActive = directionUp,
                detailLevel = resolveDetailLevel(adaptiveSpan),
                effectiveBearingDegrees = effectiveBearing
            )
        }

        // Fallback: fit full imported KMZ/KML centreline cleanly in North-Up overview
        val (cx, cy, span) = computeViewportFrame(projectedCentreline, null)
        return SmartMiniMapViewport(
            centerXMetres = cx,
            centerYMetres = cy,
            spanMetres = span,
            rotationDegrees = 0f,
            isDirectionUpActive = false,
            detailLevel = resolveDetailLevel(span),
            effectiveBearingDegrees = effectiveBearing
        )
    }

    /**
     * Computes clean auto-framing viewport (centerX, centerY, spanMetres) for display-only viewing:
     * - When GPS is available and within 2.5 km of the route (or no route exists), frames a crisp
     *   ~1,600 m corridor window centered on the GPS position so 500 m and 1 km markers are clearly visible.
     * - When GPS is unavailable or far off-route, fits the full imported centreline cleanly.
     */
    fun computeViewportFrame(
        projectedCentreline: List<LocalMetricPoint>,
        projectedGps: LocalMetricPoint?
    ): Triple<Double, Double, Double> {
        if (projectedGps != null) {
            if (projectedCentreline.isEmpty()) {
                return Triple(projectedGps.xMetres, projectedGps.yMetres, 1_400.0)
            }
            val minDistToRoute = projectedCentreline.minOfOrNull { v ->
                hypot(v.xMetres - projectedGps.xMetres, v.yMetres - projectedGps.yMetres)
            } ?: Double.MAX_VALUE
            if (minDistToRoute <= 2_500.0) {
                return Triple(projectedGps.xMetres, projectedGps.yMetres, 1_600.0)
            }
        }
        if (projectedCentreline.isEmpty()) {
            return Triple(0.0, 0.0, 1_600.0)
        }
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        for (v in projectedCentreline) {
            minX = min(minX, v.xMetres)
            maxX = max(maxX, v.xMetres)
            minY = min(minY, v.yMetres)
            maxY = max(maxY, v.yMetres)
        }
        val cx = (minX + maxX) / 2.0
        val cy = (minY + maxY) / 2.0
        val span = max(maxX - minX, maxY - minY).coerceIn(350.0, 60_000.0) * 1.18
        return Triple(cx, cy, span)
    }

    /**
     * Splits a KMZ/KML centreline polyline at the orthogonal projection of [currentLocation]
     * into visual `behindPoints` (already traversed) and `aheadPoints` (upcoming road ahead)
     * according to [isIncreasingTravel].
     *
     * - Preserves every vertex and curve of the original geometry without modifying the source list.
     * - When GPS is unavailable or more than 2.5 km away from the route, keeps the entire route
     *   in `aheadPoints` so the full alignment stays clearly visible.
     */
    fun splitCentrelineAheadBehind(
        points: List<GeoPoint>,
        currentLocation: GeoPoint?,
        isIncreasingTravel: Boolean = true
    ): SplitRouteGeometry {
        if (points.size < 2 || currentLocation == null) {
            return SplitRouteGeometry(
                behindPoints = emptyList(),
                aheadPoints = points,
                projectedPoint = null,
                splitSegmentIndex = -1
            )
        }

        var bestIdx = 0
        var bestT = 0.0
        var bestPerp = Double.MAX_VALUE
        var bestProjected = points.first()

        for (i in 0 until points.lastIndex) {
            val p1 = points[i]
            val p2 = points[i + 1]
            val proj = GeoUtils.projectPointToSegment(currentLocation, p1, p2)
            if (proj.perpendicularDistance < bestPerp) {
                bestPerp = proj.perpendicularDistance
                bestIdx = i
                bestT = proj.t
                bestProjected = proj.projectedPoint
            }
        }

        if (bestPerp > 2_500.0) {
            return SplitRouteGeometry(
                behindPoints = emptyList(),
                aheadPoints = points,
                projectedPoint = null,
                splitSegmentIndex = -1
            )
        }

        val firstHalf = ArrayList<GeoPoint>(bestIdx + 2)
        for (i in 0..bestIdx) {
            firstHalf.add(points[i])
        }
        if (bestT > 1e-6) {
            firstHalf.add(bestProjected)
        }

        val secondHalf = ArrayList<GeoPoint>(points.size - bestIdx + 1)
        if (bestT < 1.0 - 1e-6) {
            secondHalf.add(bestProjected)
        }
        for (i in (bestIdx + 1) until points.size) {
            secondHalf.add(points[i])
        }

        return if (isIncreasingTravel) {
            SplitRouteGeometry(
                behindPoints = firstHalf,
                aheadPoints = secondHalf,
                projectedPoint = bestProjected,
                splitSegmentIndex = bestIdx
            )
        } else {
            SplitRouteGeometry(
                behindPoints = secondHalf,
                aheadPoints = firstHalf,
                projectedPoint = bestProjected,
                splitSegmentIndex = bestIdx
            )
        }
    }
}
