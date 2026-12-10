package com.example.ui.map

import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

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
 * Immutable visual marker descriptor for the display-only Home Page KMZ/KML centreline mini map.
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
    val sourcePhysicalStones: List<CentrelineMiniMapMarker>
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
            sourcePhysicalStones = emptyList()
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
 * Pure, read-only, side-effect-free geometry & distance-marker engine for the CTECS
 * Home Page KMZ/KML Centreline Mini Map.
 *
 * Guarantees:
 * - Preserves original imported KMZ/KML centreline geometry.
 * - Places 500 m and 1 km markers strictly by cumulative geodesic distance along the route
 *   polyline (NEVER straight-line distance).
 * - Displays physical kilometre stones and mile stones ONLY when present in the source KMZ/KML;
 *   NEVER invents physical stones if absent from the source file.
 * - Purely read-only visual derivation: cannot mutate chainage, GPS, calibration, LHS/RHS,
 *   project settings, or Survey state.
 */
object KmzCentrelineMiniMapEngine {

    const val INTERVAL_500M = 500.0
    const val INTERVAL_1KM = 1000.0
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
        val secondaryPolylines = validAlignments
            .filter { it.id != primaryAlignment?.id }
            .map { it.points }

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
                sourcePhysicalStones = stones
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
            sourcePhysicalStones = physicalStones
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
            // Strictly ignore synthetic baseline markers generated internally by KmzParser
            // for polyline-only KMZ/KML files — NEVER display fabricated physical stones.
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
        // Also recognize standard whole-kilometre chainage placemark labels like "12+000" or "198+000"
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
     * Computes clean auto-framing viewport (centerX, centerY, spanMetres) for display-only viewing:
     * - When GPS is available and within 2 km of the route (or no route exists), frames a crisp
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
                kotlin.math.hypot(v.xMetres - projectedGps.xMetres, v.yMetres - projectedGps.yMetres)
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
}
