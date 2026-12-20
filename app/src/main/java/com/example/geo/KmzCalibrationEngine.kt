package com.example.geo

import com.example.model.CalibrationDynamicStatus
import com.example.model.CalibrationSelectionMode
import com.example.model.CalibrationSourceOrigin
import com.example.model.CalibrationValidationOutcome
import com.example.model.CalibrationVerificationStatus
import com.example.model.CenterlineOffsetZone
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationApplicationResult
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzCalibrationEditHistoryEntry
import com.example.model.KmzCalibrationRecordStatus
import com.example.model.KmzCalibrationSuggestion
import com.example.model.KmzCalibrationSuggestionStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.ParallelCenterlineOffset
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.SmartCalibrationNavSummary
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Centralized Smart Chainage Correction Calibration Engine for KMZ/KML alignments.
 *
 * Core Rules:
 * 1. Priority Order:
 *    (1) Valid Chainage Correction Calibration — mandatory first priority within coverage.
 *    (2) Existing KML/KMZ chainage — fallback outside valid calibration coverage.
 *    (3) Existing default chainage — final fallback.
 * 2. Smart Coverage: default 2,500 m before + 2,500 m after reference (5 KM total), editable per reference.
 * 3. Offset = Manual Reference Chainage - Original KMZ/KML Chainage (applied once in integer millimetres).
 * 4. Smart GPS Automatic Switching across multiple references with overlap resolution & anti-drift hysteresis.
 * 5. Permanent KML/KMZ calibration validation & automatic future-visit reuse.
 */
object KmzCalibrationEngine {

    const val COVERAGE_RADIUS_METRES = KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
    const val COVERAGE_BOUNDARY_EPSILON_METRES = KmzManualCalibration.COVERAGE_BOUNDARY_EPSILON_METRES
    const val SWITCH_HYSTERESIS_METRES = 35.0
    const val TRANSITION_CORRIDOR_MAX_DELTA_METRES = 120.0
    const val APPROACHING_NEXT_RANGE_THRESHOLD_METRES = 500.0
    const val BOUNDARY_JITTER_HYSTERESIS_METRES = 2.0
    const val MAX_CONSISTENT_OFFSET_SLOPE = 0.5
    const val IMPORTED_ANCHOR_MAX_OFFSET_METRES = 60.0
    const val MAX_SUGGESTION_GPS_ACCURACY_METRES = 5.0f
    const val MAX_SUGGESTION_LATERAL_OFFSET_METRES = 20.0
    const val DEFAULT_REQUIRED_STABLE_SAMPLES = 2
    const val SAME_ANCHOR_MERGE_PROXIMITY_METRES = 25L
    const val CONFLICTING_REFERENCE_PROXIMITY_METRES = 250.0

    private val anchorDistanceCache = ConcurrentHashMap<String, Double>()
    private val markerCorridorAlignmentCache = ConcurrentHashMap<String, RouteAlignment>()
    private val LANE_TOKEN_REGEX = Regex("""[^A-Z0-9]+""")

    const val MARKER_CORRIDOR_ALIGNMENT_ID = "marker-corridor"
    const val MARKER_CORRIDOR_SUFFIX = "::marker-corridor"

    fun clearAnchorCache() {
        anchorDistanceCache.clear()
        markerCorridorAlignmentCache.clear()
    }

    private val CAL_CODE_REGEX = Regex("""^CAL-(\d+)$""", RegexOption.IGNORE_CASE)

    private val STRICT_PLUS_REGEX = Regex(
        """^\s*(?:CH|CHAINAGE|KM|STA|STATION)?[:\s.\-]*(\d{1,5})\s*\+\s*(\d{1,3}(?:\.\d{1,3})?)\s*(?:m)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val STRICT_SLASH_REGEX = Regex(
        """^\s*(?:CH|CHAINAGE|KM)?[:\s.\-]*(\d{1,5})\s*/\s*(\d{1,3})\s*(?:m)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val STRICT_DECIMAL_KM_REGEX = Regex(
        """^\s*(\d{1,5})\.(\d{1,3})\s*(?:km)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val STRICT_DIGITS_REGEX = Regex("""^\s*(\d{1,8})\s*$""")

    data class ResolvedAlignmentPosition(
        val originalKmzMetres: Long,
        val distanceAlongAlignmentMetres: Double,
        val point: GeoPoint,
        val alignmentId: String,
        val alignmentName: String,
        val parallelOffset: ParallelCenterlineOffset? = null,
        val originalKmzMillimetres: Long = originalKmzMetres * Chainage.MILLIMETRES_PER_METRE
    )

    /**
     * Single authoritative read-only live alignment snapshot shared by the KMZ Calibration header,
     * 2D Schematic Alignment Map, and Before/After 500 m Table so all views render from the exact
     * same active corridor geometry, current GPS position, and calibration eligibility state.
     */
    data class LiveCalibrationAlignmentState(
        val nominalAlignment: RouteAlignment?,
        val geometryAlignment: RouteAlignment?,
        val isUsingMarkerCorridorGeometry: Boolean,
        val isGpsLiveAndValid: Boolean,
        val isGpsStaleOrUnavailable: Boolean,
        val currentOriginalKmzMillimetres: Long?,
        val currentOriginalKmzMetres: Long?,
        val distanceAlongGeometryMetres: Double?,
        val liveEvaluation: KmzCalibrationApplicationResult?,
        val activeCalibrationAtCurrentPosition: KmzManualCalibration?
    )

    /**
     * Generates the next sequential human-readable Calibration ID (e.g., CAL-01, CAL-02, CAL-03).
     */
    fun generateNextCalibrationCode(existing: Collection<KmzManualCalibration>): String {
        val usedNumbers = existing.mapNotNull { cal ->
            CAL_CODE_REGEX.matchEntire(cal.calibrationCode.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
        }.toSet()
        var next = 1
        while (next in usedNumbers) {
            next++
        }
        return "CAL-${next.toString().padStart(2, '0')}"
    }

    fun isDecreasingAlignment(routeData: RouteData?, alignment: RouteAlignment?): Boolean {
        if (alignment != null) {
            if (alignment.direction.equals("DECREASING", ignoreCase = true)) return true
            if (alignment.direction.equals("INCREASING", ignoreCase = true)) return false
            if (routeData != null && alignment.points.size >= 2) {
                val mapped = ChainageMatcher.getOrCreateCachedGeometry(alignment, routeData.markers).mappedMarkers
                if (mapped.size >= 2) {
                    return mapped.first().chainageMetres > mapped.last().chainageMetres
                }
            }
        }
        if (routeData != null && routeData.startChainage != null && routeData.endChainage != null) {
            return routeData.startChainage.metres > routeData.endChainage.metres
        }
        return false
    }

    fun storageKey(routeId: String, alignmentId: String?): String {
        val cleanRoute = routeId.trim()
        val cleanAlign = alignmentId?.trim().takeIf { !it.isNullOrEmpty() } ?: cleanRoute
        return "$cleanRoute::$cleanAlign"
    }

    fun recordStorageKey(calibration: KmzManualCalibration): String {
        val base = storageKey(calibration.routeId, calibration.alignmentId)
        val cleanId = calibration.id.trim()
        return if (cleanId.isNotEmpty() && cleanId.startsWith("$base::")) {
            cleanId
        } else if (cleanId.isNotEmpty()) {
            "$base::$cleanId"
        } else {
            "$base::${calibration.originalKmzMetres}"
        }
    }

    fun resolveEffectiveAlignment(
        routeData: RouteData,
        alignmentId: String? = null,
        alignmentName: String? = null
    ): RouteAlignment? {
        if (routeData.alignments.isEmpty()) return null
        if (!alignmentId.isNullOrBlank()) {
            val normalizedId = alignmentId.removeSuffix(MARKER_CORRIDOR_SUFFIX)
            routeData.alignments.firstOrNull { it.id == normalizedId }?.let { return it }
        }
        if (!alignmentName.isNullOrBlank()) {
            routeData.alignments.firstOrNull { it.name == alignmentName }?.let { return it }
        }
        if (!routeData.selectedAlignmentId.isNullOrBlank()) {
            routeData.alignments.firstOrNull { it.id == routeData.selectedAlignmentId }?.let { return it }
        }
        return routeData.activeAlignment ?: routeData.alignments.firstOrNull()
    }

    /**
     * Builds (and caches) a continuous marker-corridor [RouteAlignment] from [RouteData.markers]
     * ordered by chainage. Used when [ChainageMatcher] falls back to `"marker-corridor"` or when
     * the nominal polyline covers only a sub-section of the highway (e.g. 163+xxx..209+883) while
     * the route's markers cover the full corridor including the live GPS position (e.g. 130+000..209+883).
     */
    fun buildMarkerCorridorAlignment(
        routeData: RouteData,
        nominalAlignment: RouteAlignment? = null
    ): RouteAlignment? {
        if (routeData.markers.size < 2) return null
        val firstMarker = routeData.markers.firstOrNull()
        val lastMarker = routeData.markers.lastOrNull()
        val baseId = nominalAlignment?.id?.takeIf { it.isNotBlank() }?.removeSuffix(MARKER_CORRIDOR_SUFFIX)
            ?: routeData.id
        val cacheKey = "${routeData.id}|$baseId|${routeData.markers.size}|${firstMarker?.chainageMillimetres}|${lastMarker?.chainageMillimetres}"
        markerCorridorAlignmentCache[cacheKey]?.let { return it }

        val sorted = routeData.markers.sortedBy { it.chainageMillimetres }
        val corridorPoints = ArrayList<GeoPoint>(sorted.size)
        for (marker in sorted) {
            val prev = corridorPoints.lastOrNull()
            if (prev == null || GeoUtils.distanceMetres(prev, marker.point) >= 0.25) {
                corridorPoints.add(marker.point)
            }
        }
        if (corridorPoints.size < 2) return null

        val built = RouteAlignment(
            id = "$baseId$MARKER_CORRIDOR_SUFFIX",
            name = nominalAlignment?.name?.takeIf { it.isNotBlank() } ?: routeData.name,
            points = corridorPoints,
            direction = "INCREASING",
            carriagewayType = nominalAlignment?.carriagewayType ?: "MAIN",
            laneType = nominalAlignment?.laneType.orEmpty()
        )
        if (markerCorridorAlignmentCache.size > 64) {
            markerCorridorAlignmentCache.clear()
        }
        markerCorridorAlignmentCache[cacheKey] = built
        return built
    }

    /**
     * Resolves the authoritative [RouteAlignment] geometry covering [targetOriginalChainageMetres]
     * (and [matchedAlignmentId]). Returns [nominalAlignment] whenever its polyline covers the live
     * position; seamlessly switches to the cached marker-corridor alignment when the match fell back
     * to `"marker-corridor"` or when the live chainage lies outside a partial polyline's span while
     * [RouteData.markers] covers it.
     */
    fun resolveGeometryAlignmentForLivePosition(
        routeData: RouteData?,
        nominalAlignment: RouteAlignment? = routeData?.let { resolveEffectiveAlignment(it) },
        targetOriginalChainageMetres: Long? = null,
        matchedAlignmentId: String? = null
    ): RouteAlignment? {
        if (routeData == null) return nominalAlignment
        val nominal = nominalAlignment ?: resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchedAlignmentId?.takeIf {
                it.isNotBlank() && !it.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)
            }
        )
        if (routeData.markers.size < 2) return nominal
        if (nominal == null || nominal.points.size < 2) {
            return buildMarkerCorridorAlignment(routeData, nominal) ?: nominal
        }
        if (nominal.id.endsWith(MARKER_CORRIDOR_SUFFIX)) {
            return nominal
        }

        val isExplicitMarkerCorridorMatch = matchedAlignmentId.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)
        if (isExplicitMarkerCorridorMatch) {
            return buildMarkerCorridorAlignment(routeData, nominal) ?: nominal
        }

        if (targetOriginalChainageMetres != null) {
            val cachedNominal = ChainageMatcher.getOrCreateCachedGeometry(nominal, routeData.markers)
            if (cachedNominal.mappedMarkers.isNotEmpty() && cachedNominal.totalLengthM > 1.0) {
                val nomStartCh = interpolateOriginalMetresAtDistance(cachedNominal, 0.0)
                val nomEndCh = interpolateOriginalMetresAtDistance(cachedNominal, cachedNominal.totalLengthM)
                val nomMin = minOf(nomStartCh, nomEndCh)
                val nomMax = maxOf(nomStartCh, nomEndCh)
                val outsideNominal = targetOriginalChainageMetres < (nomMin - 500L) ||
                    targetOriginalChainageMetres > (nomMax + 500L)
                if (outsideNominal) {
                    val markerMin = routeData.markers.minOf { it.chainage.metres }
                    val markerMax = routeData.markers.maxOf { it.chainage.metres }
                    if (targetOriginalChainageMetres in (markerMin - 500L)..(markerMax + 500L)) {
                        return buildMarkerCorridorAlignment(routeData, nominal) ?: nominal
                    }
                }
            }
        }
        return nominal
    }

    /**
     * Resolves a single unified [LiveCalibrationAlignmentState] from the latest live GPS match,
     * route data, and saved calibrations so the KMZ Calibration Map, Before/After 500 m Table,
     * and live telemetry header remain 100% synchronized at all times.
     */
    fun resolveLiveCalibrationAlignmentState(
        routeData: RouteData?,
        matchResult: ChainageMatchResult,
        currentGpsPoint: GeoPoint?,
        currentGpsAccuracy: Float,
        calibrations: Map<String, KmzManualCalibration>,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        previousActiveCalibrationId: String? = null
    ): LiveCalibrationAlignmentState {
        val nominalAlign = routeData?.let {
            resolveEffectiveAlignment(
                routeData = it,
                alignmentId = matchResult.matchedAlignmentId.takeIf { id ->
                    id.isNotBlank() && !id.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)
                }
            )
        }

        val isGpsStaleOrUnavailable = currentGpsPoint == null || matchResult.isGpsStaleOrUnavailable
        val isGpsLiveAndValid = !isGpsStaleOrUnavailable &&
            matchResult.confidence != MatchConfidence.NO_MATCH &&
            matchResult.projectedPoint != null

        val currentOrigMm: Long? = if (isGpsStaleOrUnavailable) {
            null
        } else {
            when {
                matchResult.effectiveRawPreciseMillimetres != null &&
                    matchResult.confidence != MatchConfidence.NO_MATCH ->
                    matchResult.effectiveRawPreciseMillimetres
                (matchResult.source == ChainageSource.KMZ || matchResult.source == ChainageSource.CUSTOM_CORRECTION) &&
                    matchResult.effectivePreciseMillimetres != null &&
                    matchResult.confidence != MatchConfidence.NO_MATCH ->
                    matchResult.effectivePreciseMillimetres
                routeData != null && currentGpsPoint != null && nominalAlign != null -> {
                    resolveAlignmentPositionFromGps(
                        routeData = routeData,
                        alignment = nominalAlign,
                        gpsPoint = currentGpsPoint,
                        gpsAccuracy = currentGpsAccuracy
                    )?.originalKmzMillimetres
                }
                else -> null
            }
        }
        val currentOrigM = currentOrigMm?.let { Chainage.millimetresToRoundedMetres(it) }

        val geometryAlign = resolveGeometryAlignmentForLivePosition(
            routeData = routeData,
            nominalAlignment = nominalAlign,
            targetOriginalChainageMetres = currentOrigM,
            matchedAlignmentId = if (isGpsStaleOrUnavailable) null else matchResult.matchedAlignmentId
        )
        val usingMarkerCorridor = geometryAlign != null &&
            (nominalAlign == null || geometryAlign.id != nominalAlign.id)

        val distanceAlongGeometry: Double? = if (isGpsStaleOrUnavailable || routeData == null || geometryAlign == null) {
            null
        } else {
            val matchAlignsWithGeometry = (usingMarkerCorridor &&
                matchResult.matchedAlignmentId.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)) ||
                (!usingMarkerCorridor && (
                    matchResult.matchedAlignmentId.isBlank() ||
                        matchResult.matchedAlignmentId == geometryAlign.id
                    ))
            val candidateDist = if (matchAlignsWithGeometry &&
                matchResult.confidence != MatchConfidence.NO_MATCH &&
                matchResult.distanceAlongAlignmentMetres.isFinite()
            ) {
                matchResult.distanceAlongAlignmentMetres
            } else {
                null
            }
            resolveConsistentDistanceAlongAlignment(
                routeData = routeData,
                targetAlignment = geometryAlign,
                originalChainageMillimetres = currentOrigMm,
                candidateDistanceAlongMetres = candidateDist
            )
        }

        val liveEval = if (!isGpsStaleOrUnavailable &&
            routeData != null &&
            currentOrigMm != null &&
            distanceAlongGeometry != null
        ) {
            evaluateAndApply(
                rawChainage = Chainage.fromMillimetres(currentOrigMm),
                distanceAlongAlignmentMetres = distanceAlongGeometry,
                routeData = routeData,
                calibrations = calibrations,
                matchedAlignmentId = nominalAlign?.id.orEmpty(),
                matchedAlignmentName = nominalAlign?.name.orEmpty(),
                rawChainageMillimetres = currentOrigMm,
                previousActiveCalibrationId = previousActiveCalibrationId,
                gpsAccuracyMetres = currentGpsAccuracy,
                activeLaneOrDirection = activeLaneOrDirection,
                activeProjectId = activeProjectId
            )
        } else {
            null
        }

        return LiveCalibrationAlignmentState(
            nominalAlignment = nominalAlign,
            geometryAlignment = geometryAlign,
            isUsingMarkerCorridorGeometry = usingMarkerCorridor,
            isGpsLiveAndValid = isGpsLiveAndValid,
            isGpsStaleOrUnavailable = isGpsStaleOrUnavailable,
            currentOriginalKmzMillimetres = currentOrigMm,
            currentOriginalKmzMetres = currentOrigM,
            distanceAlongGeometryMetres = distanceAlongGeometry,
            liveEvaluation = liveEval,
            activeCalibrationAtCurrentPosition = liveEval?.calibration?.takeIf { liveEval.isCalibratedOutputActive }
        )
    }

    /**
     * Computes a stable SHA-256 fingerprint for an alignment's geometry and markers so
     * switching or modifying KMZ/KML files never silently applies an incompatible offset.
     */
    fun computeAlignmentFingerprint(
        routeData: RouteData,
        alignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): String {
        val sb = StringBuilder()
        sb.append(routeData.fileName.trim()).append('|')
        if (alignment != null) {
            sb.append(alignment.id).append('|')
            sb.append(alignment.name).append('|')
            sb.append(alignment.direction).append('|')
            sb.append(alignment.points.size).append('|')
            alignment.points.firstOrNull()?.let {
                sb.append(String.format(Locale.US, "%.5f,%.5f", it.latitude, it.longitude)).append('|')
            }
            alignment.points.lastOrNull()?.let {
                sb.append(String.format(Locale.US, "%.5f,%.5f", it.latitude, it.longitude)).append('|')
            }
        }
        val markers = if (alignment != null && alignment.points.size >= 2) {
            ChainageMatcher.getOrCreateCachedGeometry(alignment, routeData.markers).mappedMarkers
                .map { it.marker }
        } else {
            routeData.markers
        }
        sb.append(markers.size).append('|')
        markers.firstOrNull()?.let {
            sb.append(it.chainage.metres).append('@')
                .append(String.format(Locale.US, "%.5f,%.5f", it.point.latitude, it.point.longitude))
                .append('|')
        }
        markers.lastOrNull()?.let {
            sb.append(it.chainage.metres).append('@')
                .append(String.format(Locale.US, "%.5f,%.5f", it.point.latitude, it.point.longitude))
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun parseManualReferenceChainageMillimetres(rawInput: String?): Pair<Long?, String?> {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return null to "Enter a manual reference chainage (for example: 170+000 or 170+000.000)."
        }
        if (trimmed.startsWith("-")) {
            return null to "Negative chainage is not valid."
        }
        if (trimmed.contains("+")) {
            val m = STRICT_PLUS_REGEX.matchEntire(trimmed)
                ?: return null to "Invalid format. Use KM+MMM or KM+MMM.mmm (for example: 170+000.000)."
            val km = m.groupValues[1].toLongOrNull()
                ?: return null to "Invalid kilometre value."
            val metresVal = m.groupValues[2].toDoubleOrNull()
                ?: return null to "Invalid metre value."
            if (metresVal < 0.0 || metresVal >= 1000.0) {
                return null to "Metres after '+' must be between 000 and 999.999."
            }
            return (km * 1_000_000L + Chainage.metresToMillimetres(metresVal)) to null
        }
        if (trimmed.contains("/")) {
            STRICT_SLASH_REGEX.matchEntire(trimmed)
                ?: return null to "Invalid format. Use KM+MMM or KM+MMM.mmm (for example: 170+000.000)."
            val parsedMm = Chainage.parseMillimetres(trimmed)
            return if (parsedMm != null && parsedMm >= 0L) {
                parsedMm to null
            } else {
                null to "Invalid chainage value."
            }
        }
        val dec = STRICT_DECIMAL_KM_REGEX.matchEntire(trimmed)
        if (dec != null) {
            val km = dec.groupValues[1].toLongOrNull() ?: return null to "Invalid chainage value."
            val m = dec.groupValues[2].padEnd(3, '0').take(3).toLongOrNull()
                ?: return null to "Invalid chainage value."
            return ((km * 1000L + m) * Chainage.MILLIMETRES_PER_METRE) to null
        }
        val digits = STRICT_DIGITS_REGEX.matchEntire(trimmed)
        if (digits != null) {
            val raw = digits.groupValues[1]
            val value = raw.toLongOrNull() ?: return null to "Invalid chainage number."
            val metres = if (raw.length <= 3 && !raw.startsWith("0")) value * 1000L else value
            return (metres * Chainage.MILLIMETRES_PER_METRE) to null
        }
        return null to "Invalid chainage format. Use KM+MMM or KM+MMM.mmm (for example: 170+000.000)."
    }

    fun parseManualReferenceChainage(rawInput: String?): Pair<Chainage?, String?> {
        val (mm, err) = parseManualReferenceChainageMillimetres(rawInput)
        return (mm?.let { Chainage.fromMillimetres(it) }) to err
    }

    /**
     * Resolves exact cumulative distance along [targetAlignment] and interpolated coordinate for an
     * original KMZ/KML chainage value, supporting increasing, decreasing, and non-uniform markers.
     */
    fun resolveAlignmentPositionForOriginalChainage(
        routeData: RouteData,
        originalKmzMetres: Long,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData),
        preferredDistanceAlongMetres: Double? = null
    ): ResolvedAlignmentPosition = resolveAlignmentPositionForOriginalChainageMillimetres(
        routeData = routeData,
        originalKmzMillimetres = originalKmzMetres * Chainage.MILLIMETRES_PER_METRE,
        targetAlignment = targetAlignment,
        preferredDistanceAlongMetres = preferredDistanceAlongMetres
    )

    fun resolveAlignmentPositionForOriginalChainageMillimetres(
        routeData: RouteData,
        originalKmzMillimetres: Long,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData),
        preferredDistanceAlongMetres: Double? = null
    ): ResolvedAlignmentPosition {
        val originalKmzMetres = Chainage.millimetresToRoundedMetres(originalKmzMillimetres)
        if (targetAlignment == null || targetAlignment.points.size < 2) {
            val nearest = routeData.markers.minByOrNull { abs(it.chainageMillimetres - originalKmzMillimetres) }
            return ResolvedAlignmentPosition(
                originalKmzMetres = originalKmzMetres,
                distanceAlongAlignmentMetres = 0.0,
                point = nearest?.point ?: routeData.bounds.center,
                alignmentId = targetAlignment?.id ?: routeData.id,
                alignmentName = targetAlignment?.name ?: routeData.name,
                originalKmzMillimetres = originalKmzMillimetres
            )
        }

        val cached = ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
        val mapped = cached.mappedMarkers
        val distAlongM: Double = when {
            mapped.isEmpty() -> 0.0
            mapped.size == 1 -> {
                val single = mapped[0]
                val sign = if (cached.direction == "DECREASING") -1.0 else 1.0
                (single.distanceAlongAlignmentM + sign * ((originalKmzMillimetres - single.chainageMillimetres) / 1000.0))
                    .coerceIn(0.0, cached.totalLengthM)
            }
            else -> {
                val first = mapped.first()
                val last = mapped.last()
                val isDecreasing = first.chainageMillimetres > last.chainageMillimetres
                var resolvedDist: Double? = null
                var bestPrefDelta = Double.MAX_VALUE

                for (i in 0 until mapped.size - 1) {
                    val mA = mapped[i]
                    val mB = mapped[i + 1]
                    val minCh = minOf(mA.chainageMillimetres, mB.chainageMillimetres)
                    val maxCh = maxOf(mA.chainageMillimetres, mB.chainageMillimetres)
                    if (originalKmzMillimetres in minCh..maxCh) {
                        val chSpan = (mB.chainageMillimetres - mA.chainageMillimetres).toDouble()
                        val frac = if (abs(chSpan) > 1.0) {
                            ((originalKmzMillimetres - mA.chainageMillimetres).toDouble() / chSpan).coerceIn(0.0, 1.0)
                        } else 0.0
                        val candidateDist = mA.distanceAlongAlignmentM +
                            frac * (mB.distanceAlongAlignmentM - mA.distanceAlongAlignmentM)
                        if (preferredDistanceAlongMetres == null || !preferredDistanceAlongMetres.isFinite()) {
                            resolvedDist = candidateDist
                            break
                        } else {
                            val prefDelta = abs(candidateDist - preferredDistanceAlongMetres)
                            if (prefDelta < bestPrefDelta) {
                                bestPrefDelta = prefDelta
                                resolvedDist = candidateDist
                            }
                        }
                    }
                }

                if (resolvedDist != null) {
                    resolvedDist.coerceIn(0.0, cached.totalLengthM)
                } else {
                    val sign = if (isDecreasing) -1.0 else 1.0
                    val beforeStart = if (isDecreasing) {
                        originalKmzMillimetres > first.chainageMillimetres
                    } else {
                        originalKmzMillimetres < first.chainageMillimetres
                    }
                    if (beforeStart) {
                        (first.distanceAlongAlignmentM + sign * ((originalKmzMillimetres - first.chainageMillimetres) / 1000.0))
                            .coerceIn(0.0, cached.totalLengthM)
                    } else {
                        (last.distanceAlongAlignmentM + sign * ((originalKmzMillimetres - last.chainageMillimetres) / 1000.0))
                            .coerceIn(0.0, cached.totalLengthM)
                    }
                }
            }
        }

        val pt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, distAlongM)
        return ResolvedAlignmentPosition(
            originalKmzMetres = originalKmzMetres,
            distanceAlongAlignmentMetres = distAlongM,
            point = pt,
            alignmentId = cached.alignmentId,
            alignmentName = cached.alignmentName,
            originalKmzMillimetres = originalKmzMillimetres
        )
    }

    /**
     * Resolves an original KMZ/KML chainage, alignment distance, and parallel centerline offset
     * from a GPS coordinate on [alignment].
     */
    fun resolveAlignmentPositionFromGps(
        routeData: RouteData,
        alignment: RouteAlignment?,
        gpsPoint: GeoPoint,
        gpsAccuracy: Float = 5.0f
    ): ResolvedAlignmentPosition? {
        if (alignment == null || alignment.points.size < 2) return null
        val singleRoute = routeData.copy(
            alignments = listOf(alignment),
            selectedAlignmentId = alignment.id
        )
        val match = ChainageMatcher.match(
            gpsPoint = gpsPoint,
            gpsAccuracy = gpsAccuracy,
            routeData = singleRoute,
            previousResult = null
        )
        val ch = match.rawUncorrectedChainage ?: match.chainage ?: return null
        val exactMm = match.effectiveRawPreciseMillimetres
            ?: match.effectivePreciseMillimetres
            ?: ch.totalMillimetres
        val fellBackToMarkerCorridor =
            match.matchedAlignmentId.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true) &&
                !alignment.id.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true) &&
                !alignment.id.endsWith(MARKER_CORRIDOR_SUFFIX)
        return ResolvedAlignmentPosition(
            originalKmzMetres = Chainage.millimetresToRoundedMetres(exactMm),
            distanceAlongAlignmentMetres = match.distanceAlongAlignmentMetres,
            point = match.projectedPoint ?: gpsPoint,
            alignmentId = if (fellBackToMarkerCorridor) match.matchedAlignmentId else alignment.id,
            alignmentName = if (fellBackToMarkerCorridor) {
                match.matchedAlignmentName.ifBlank { alignment.name }
            } else {
                alignment.name
            },
            parallelOffset = match.parallelCenterlineOffset,
            originalKmzMillimetres = exactMm
        )
    }

    /**
     * Creates a Smart Calibration reference record bound to [routeData] and [alignment]
     * with automatic 2,500 m before and 2,500 m after coverage (5 KM total) unless
     * explicitly overridden by user-edited Start/End chainages.
     */
    fun createCalibration(
        routeData: RouteData,
        alignment: RouteAlignment?,
        originalKmzMetres: Long,
        manualReferenceMetres: Long,
        anchorDistanceAlongMetres: Double? = null,
        anchorPoint: GeoPoint? = null,
        nowMs: Long = System.currentTimeMillis(),
        gpsAccuracyMetres: Float = 3.5f,
        signedLateralOffsetMetres: Double = 0.0,
        centerlineOffsetZone: CenterlineOffsetZone? = null,
        idOverride: String? = null,
        calibrationCode: String? = null,
        projectId: String = "",
        highwayId: String = "",
        laneOrDirection: String = "",
        startChainageMetresOverride: Long? = null,
        endChainageMetresOverride: Long? = null,
        verificationStatus: CalibrationVerificationStatus = CalibrationVerificationStatus.VERIFIED,
        isManuallyAdjusted: Boolean = false,
        manuallyAdjustedFields: Set<String> = emptySet(),
        appendedToKmlKmz: Boolean = false,
        sourceOrigin: CalibrationSourceOrigin = CalibrationSourceOrigin.LOCAL,
        existingCalibrations: Collection<KmzManualCalibration> = emptyList(),
        originalKmzMillimetresOverride: Long? = null,
        manualReferenceMillimetresOverride: Long? = null
    ): KmzManualCalibration {
        val targetAlign = alignment ?: resolveEffectiveAlignment(routeData)
        val effectiveOrigMm = originalKmzMillimetresOverride ?: (originalKmzMetres * Chainage.MILLIMETRES_PER_METRE)
        val effectiveManualMm = manualReferenceMillimetresOverride ?: (manualReferenceMetres * Chainage.MILLIMETRES_PER_METRE)
        val resolvedOrigM = Chainage.millimetresToRoundedMetres(effectiveOrigMm)
        val resolvedManualM = Chainage.millimetresToRoundedMetres(effectiveManualMm)
        val resolvedPos = if (anchorDistanceAlongMetres == null || anchorPoint == null) {
            resolveAlignmentPositionForOriginalChainageMillimetres(routeData, effectiveOrigMm, targetAlign)
        } else null
        val effectiveDist = anchorDistanceAlongMetres ?: resolvedPos?.distanceAlongAlignmentMetres ?: 0.0
        val effectivePt = anchorPoint ?: resolvedPos?.point
        val effectiveAlignId = targetAlign?.id?.takeIf { it.isNotBlank() } ?: routeData.id
        val effectiveAlignName = targetAlign?.name?.takeIf { it.isNotBlank() } ?: routeData.name
        val fingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val resolvedZone = centerlineOffsetZone ?: KmzManualCalibration.resolveZoneFromSignedOffset(signedLateralOffsetMetres)
        val recordId = idOverride?.takeIf { it.isNotBlank() }
            ?: KmzManualCalibration.buildCalibrationId(routeData.id, effectiveAlignId, resolvedOrigM)
        val resolvedCode = calibrationCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: generateNextCalibrationCode(existingCalibrations)

        val defaultRadiusLong = COVERAGE_RADIUS_METRES.roundToLong()
        val rawStart = (startChainageMetresOverride ?: (resolvedManualM - defaultRadiusLong)).coerceAtLeast(0L)
        val rawEnd = (endChainageMetresOverride ?: (resolvedManualM + defaultRadiusLong)).coerceAtLeast(0L)
        val effectiveStart = minOf(rawStart, rawEnd)
        val effectiveEnd = maxOf(rawStart, rawEnd)
        val hasExplicitBounds = startChainageMetresOverride != null || endChainageMetresOverride != null
        val effectiveBefore = if (hasExplicitBounds) {
            (resolvedManualM - effectiveStart).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveAfter = if (hasExplicitBounds) {
            (effectiveEnd - resolvedManualM).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveRadius = maxOf(effectiveBefore, effectiveAfter).coerceAtLeast(1.0)
        val resolvedAdjustedFields = manuallyAdjustedFields.toMutableSet().apply {
            if (startChainageMetresOverride != null) add("startChainage")
            if (endChainageMetresOverride != null) add("endChainage")
        }.toSet()

        return KmzManualCalibration(
            id = recordId,
            calibrationCode = resolvedCode,
            routeId = routeData.id,
            routeFileName = routeData.fileName,
            alignmentId = effectiveAlignId,
            alignmentName = effectiveAlignName,
            alignmentFingerprint = fingerprint,
            projectId = projectId.trim(),
            highwayId = highwayId.trim(),
            laneOrDirection = laneOrDirection.trim().uppercase(Locale.US),
            originalKmzMetres = resolvedOrigM,
            manualReferenceMetres = resolvedManualM,
            anchorDistanceAlongMetres = effectiveDist,
            anchorLatitude = effectivePt?.latitude,
            anchorLongitude = effectivePt?.longitude,
            coverageRadiusMetres = effectiveRadius,
            coverageBeforeMetres = effectiveBefore,
            coverageAfterMetres = effectiveAfter,
            startChainageMetres = effectiveStart,
            endChainageMetres = effectiveEnd,
            verificationStatus = verificationStatus,
            isManuallyAdjusted = isManuallyAdjusted || resolvedAdjustedFields.isNotEmpty(),
            manuallyAdjustedFields = resolvedAdjustedFields,
            appendedToKmlKmz = appendedToKmlKmz,
            sourceOrigin = sourceOrigin,
            updatedAtMs = nowMs,
            createdAtMs = nowMs,
            gpsAccuracyAtCalibrationMetres = gpsAccuracyMetres.coerceAtLeast(0.1f),
            signedLateralOffsetMetres = signedLateralOffsetMetres,
            centerlineOffsetZone = resolvedZone,
            originalKmzMillimetres = effectiveOrigMm,
            manualReferenceMillimetres = effectiveManualMm
        )
    }

    /**
     * Edits an existing calibration reference:
     * - Updates manual reference chainage, optional start/end coverage, code, lane/direction, and/or GPS position.
     * - Recalculates correction offset automatically.
     * - Auto-recalculates ±2,500 m boundaries when reference changes unless start/end were manually provided.
     * - Preserves previous reference details in [KmzManualCalibration.editHistory].
     */
    fun editCalibration(
        existing: KmzManualCalibration,
        routeData: RouteData,
        alignment: RouteAlignment? = resolveEffectiveAlignment(routeData, existing.alignmentId, existing.alignmentName),
        newManualReferenceMetres: Long,
        newOriginalKmzMetres: Long? = null,
        newGpsPoint: GeoPoint? = null,
        newGpsAccuracyMetres: Float? = null,
        newSignedLateralOffsetMetres: Double? = null,
        nowMs: Long = System.currentTimeMillis(),
        newCalibrationCode: String? = null,
        newStartChainageMetres: Long? = null,
        newEndChainageMetres: Long? = null,
        newLaneOrDirection: String? = null,
        newVerificationStatus: CalibrationVerificationStatus? = null,
        isManuallyAdjusted: Boolean? = null,
        manuallyAdjustedFields: Set<String>? = null,
        appendedToKmlKmz: Boolean? = null,
        newManualReferenceMillimetres: Long? = null,
        newOriginalKmzMillimetres: Long? = null
    ): KmzManualCalibration {
        val targetAlign = alignment ?: resolveEffectiveAlignment(routeData, existing.alignmentId, existing.alignmentName)
        val resolvedFromGps = if (newGpsPoint != null && targetAlign != null) {
            resolveAlignmentPositionFromGps(
                routeData = routeData,
                alignment = targetAlign,
                gpsPoint = newGpsPoint,
                gpsAccuracy = newGpsAccuracyMetres ?: existing.gpsAccuracyAtCalibrationMetres
            )
        } else null

        val effectiveOriginalMm = newOriginalKmzMillimetres
            ?: newOriginalKmzMetres?.times(Chainage.MILLIMETRES_PER_METRE)
            ?: resolvedFromGps?.originalKmzMillimetres
            ?: existing.originalKmzMillimetres
        val effectiveOriginalMetres = Chainage.millimetresToRoundedMetres(effectiveOriginalMm)
        val effectiveManualMm = newManualReferenceMillimetres ?: (newManualReferenceMetres * Chainage.MILLIMETRES_PER_METRE)
        val resolvedManualMetres = Chainage.millimetresToRoundedMetres(effectiveManualMm)

        val resolvedPos = resolveAlignmentPositionForOriginalChainageMillimetres(
            routeData = routeData,
            originalKmzMillimetres = effectiveOriginalMm,
            targetAlignment = targetAlign
        )

        val effectiveDistAlong = resolvedFromGps?.distanceAlongAlignmentMetres
            ?.takeIf { newOriginalKmzMetres == null && newOriginalKmzMillimetres == null || abs(resolvedFromGps.originalKmzMetres - effectiveOriginalMetres) <= 5L }
            ?: resolvedPos.distanceAlongAlignmentMetres

        val effectiveAnchorLat = newGpsPoint?.latitude ?: existing.anchorLatitude ?: resolvedPos.point.latitude
        val effectiveAnchorLng = newGpsPoint?.longitude ?: existing.anchorLongitude ?: resolvedPos.point.longitude
        val effectiveGpsAcc = (newGpsAccuracyMetres ?: existing.gpsAccuracyAtCalibrationMetres).coerceAtLeast(0.1f)
        val effectiveSignedLateral = newSignedLateralOffsetMetres
            ?: resolvedFromGps?.parallelOffset?.signedLateralOffsetMetres
            ?: existing.signedLateralOffsetMetres
        val effectiveZone = resolvedFromGps?.parallelOffset?.zone
            ?: KmzManualCalibration.resolveZoneFromSignedOffset(effectiveSignedLateral)
        val fingerprint = computeAlignmentFingerprint(routeData, targetAlign)

        val defaultRadiusLong = COVERAGE_RADIUS_METRES.roundToLong()
        val hasExistingCustomBounds = "startChainage" in existing.manuallyAdjustedFields ||
            "endChainage" in existing.manuallyAdjustedFields
        val preserveExistingCustomBounds = newStartChainageMetres == null &&
            newEndChainageMetres == null &&
            hasExistingCustomBounds &&
            resolvedManualMetres == existing.manualReferenceMetres
        val rawStart = when {
            newStartChainageMetres != null -> newStartChainageMetres.coerceAtLeast(0L)
            preserveExistingCustomBounds -> existing.normalizedStartChainageMetres.coerceAtLeast(0L)
            else -> (resolvedManualMetres - defaultRadiusLong).coerceAtLeast(0L)
        }
        val rawEnd = when {
            newEndChainageMetres != null -> newEndChainageMetres.coerceAtLeast(0L)
            preserveExistingCustomBounds -> existing.normalizedEndChainageMetres.coerceAtLeast(0L)
            else -> (resolvedManualMetres + defaultRadiusLong).coerceAtLeast(0L)
        }
        val effectiveStart = minOf(rawStart, rawEnd)
        val effectiveEnd = maxOf(rawStart, rawEnd)
        val hasExplicitBounds = newStartChainageMetres != null ||
            newEndChainageMetres != null ||
            preserveExistingCustomBounds
        val effectiveBefore = if (hasExplicitBounds) {
            (resolvedManualMetres - effectiveStart).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveAfter = if (hasExplicitBounds) {
            (effectiveEnd - resolvedManualMetres).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveRadius = maxOf(effectiveBefore, effectiveAfter).coerceAtLeast(1.0)
        val resolvedFields = (manuallyAdjustedFields ?: existing.manuallyAdjustedFields).toMutableSet().apply {
            if (newStartChainageMetres != null) add("startChainage")
            if (newEndChainageMetres != null) add("endChainage")
        }.toSet()

        val historySnapshot = KmzCalibrationEditHistoryEntry(
            previousManualReferenceMetres = existing.manualReferenceMetres,
            previousOriginalKmzMetres = existing.originalKmzMetres,
            previousOffsetMetres = existing.offsetMetres,
            previousAnchorDistanceAlongMetres = existing.anchorDistanceAlongMetres,
            previousAnchorLatitude = existing.anchorLatitude,
            previousAnchorLongitude = existing.anchorLongitude,
            previousGpsAccuracyMetres = existing.gpsAccuracyAtCalibrationMetres,
            previousSignedLateralOffsetMetres = existing.signedLateralOffsetMetres,
            editedAtMs = nowMs
        )

        return existing.copy(
            calibrationCode = newCalibrationCode?.trim()?.takeIf { it.isNotEmpty() } ?: existing.displayCode,
            routeFileName = routeData.fileName,
            alignmentId = targetAlign?.id?.takeIf { it.isNotBlank() } ?: existing.alignmentId,
            alignmentName = targetAlign?.name?.takeIf { it.isNotBlank() } ?: existing.alignmentName,
            alignmentFingerprint = fingerprint,
            laneOrDirection = newLaneOrDirection?.trim()?.uppercase(Locale.US) ?: existing.laneOrDirection,
            originalKmzMetres = effectiveOriginalMetres,
            manualReferenceMetres = resolvedManualMetres,
            originalKmzMillimetres = effectiveOriginalMm,
            manualReferenceMillimetres = effectiveManualMm,
            anchorDistanceAlongMetres = effectiveDistAlong,
            anchorLatitude = effectiveAnchorLat,
            anchorLongitude = effectiveAnchorLng,
            coverageRadiusMetres = effectiveRadius,
            coverageBeforeMetres = effectiveBefore,
            coverageAfterMetres = effectiveAfter,
            startChainageMetres = effectiveStart,
            endChainageMetres = effectiveEnd,
            verificationStatus = newVerificationStatus ?: existing.verificationStatus,
            isManuallyAdjusted = isManuallyAdjusted ?: (existing.isManuallyAdjusted || resolvedFields.isNotEmpty()),
            manuallyAdjustedFields = resolvedFields,
            appendedToKmlKmz = appendedToKmlKmz ?: existing.appendedToKmlKmz,
            gpsAccuracyAtCalibrationMetres = effectiveGpsAcc,
            signedLateralOffsetMetres = effectiveSignedLateral,
            centerlineOffsetZone = effectiveZone,
            updatedAtMs = nowMs,
            editHistory = existing.editHistory + historySnapshot
        )
    }

    /**
     * Checks if an identical calibration reference already exists for the same route, alignment,
     * original KMZ chainage (within 2 m), and manual reference chainage.
     */
    fun isDuplicateCalibration(
        calibrations: Map<String, KmzManualCalibration>,
        routeId: String,
        alignmentId: String,
        originalKmzMetres: Long,
        manualReferenceMetres: Long,
        excludeCalibrationId: String? = null
    ): Boolean {
        val cleanRoute = routeId.trim()
        val cleanAlign = alignmentId.trim().ifEmpty { cleanRoute }
        return calibrations.values.any { cal ->
            val calAlign = cal.alignmentId.trim().ifEmpty { cal.routeId.trim() }
            cal.id != excludeCalibrationId &&
                cal.routeId.trim() == cleanRoute &&
                calAlign == cleanAlign &&
                abs(cal.originalKmzMetres - originalKmzMetres) <= 2L &&
                cal.manualReferenceMetres == manualReferenceMetres
        }
    }

    /**
     * Lists all calibration references for [routeId] (optionally filtered to [alignmentId]),
     * sorted by chainage/alignment order or most recently updated.
     */
    fun listCalibrationsForRoute(
        calibrations: Map<String, KmzManualCalibration>,
        routeId: String? = null,
        alignmentId: String? = null
    ): List<KmzManualCalibration> {
        return calibrations.values
            .filter { cal ->
                val routeMatches = routeId.isNullOrBlank() || cal.routeId == routeId
                val alignMatches = alignmentId.isNullOrBlank() ||
                    cal.alignmentId == alignmentId ||
                    cal.alignmentId == cal.routeId
                routeMatches && alignMatches
            }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<KmzManualCalibration> { it.updatedAtMs }.thenBy { it.originalKmzMetres })
    }

    /**
     * Validates an embedded KML/KMZ calibration before auto-activating on a future visit.
     * Ensures project/route compatibility, CRS & units, metadata version, verification status,
     * and alignment geometry/anchor compatibility.
     */
    fun validateImportedCalibration(
        calibration: KmzManualCalibration,
        routeData: RouteData,
        activeProjectId: String? = null,
        activeLaneOrDirection: String? = null
    ): CalibrationValidationOutcome {
        if (calibration.metadataVersion > KmzManualCalibration.CURRENT_METADATA_VERSION) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = true,
                reason = "Unsupported calibration metadata version v${calibration.metadataVersion}."
            )
        }
        val normalizedCrs = calibration.crs.trim().uppercase(Locale.US)
        if (normalizedCrs.isNotEmpty() &&
            normalizedCrs != "EPSG:4326" &&
            normalizedCrs != "WGS84" &&
            normalizedCrs != "WGS-84"
        ) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = true,
                reason = "Unsupported coordinate reference system (${calibration.crs})."
            )
        }
        val normalizedUnits = calibration.units.trim().lowercase(Locale.US)
        if (normalizedUnits.isNotEmpty() &&
            normalizedUnits != "metres" &&
            normalizedUnits != "meters" &&
            normalizedUnits != "m"
        ) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = true,
                reason = "Unsupported calibration units (${calibration.units})."
            )
        }
        val normStart = calibration.normalizedStartChainageMetres
        val normEnd = calibration.normalizedEndChainageMetres
        if (normStart >= normEnd ||
            calibration.manualReferenceMetres !in normStart..normEnd
        ) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = true,
                reason = "Invalid calibration boundaries (${calibration.formattedBoundarySpan})."
            )
        }
        if (!calibration.isVerified) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = true,
                reason = "Calibration ${calibration.displayCode} is ${calibration.verificationStatus.label} — manual verification required."
            )
        }
        if (!activeProjectId.isNullOrBlank() &&
            calibration.projectId.isNotBlank() &&
            !calibration.projectId.equals(activeProjectId.trim(), ignoreCase = true)
        ) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = true,
                reason = "Saved calibration ${calibration.displayCode} belongs to project '${calibration.projectId}' — verify before applying."
            )
        }
        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = calibration.alignmentId.takeIf { it.isNotBlank() },
            alignmentName = calibration.alignmentName.takeIf { it.isNotBlank() }
        ) ?: return CalibrationValidationOutcome(
            isValid = false,
            requiresManualReview = true,
            reason = "Target highway alignment not found in imported KML/KMZ."
        )

        if (!isLaneEligibleForAlignment(calibration, targetAlign, activeLaneOrDirection)) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = false,
                reason = "Lane/direction mismatch (saved ${calibration.laneOrDirection}, active $activeLaneOrDirection)."
            )
        }

        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val fingerprintMatches = calibration.alignmentFingerprint.isBlank() ||
            calibration.alignmentFingerprint == currentFingerprint

        val anchorPt = if (calibration.anchorLatitude != null && calibration.anchorLongitude != null) {
            GeoPoint(calibration.anchorLatitude, calibration.anchorLongitude)
        } else null

        val gpsProjected = anchorPt?.let { pt ->
            resolveAlignmentPositionFromGps(
                routeData = routeData,
                alignment = targetAlign,
                gpsPoint = pt,
                gpsAccuracy = calibration.gpsAccuracyAtCalibrationMetres
            )
        }

        if (!fingerprintMatches) {
            // Allow matching if verified GPS anchor still lies directly on the road geometry within 60 m
            val perpDist = gpsProjected?.parallelOffset?.perpendicularDistanceMetres ?: Double.MAX_VALUE
            if (perpDist > IMPORTED_ANCHOR_MAX_OFFSET_METRES) {
                return CalibrationValidationOutcome(
                    isValid = false,
                    requiresManualReview = true,
                    reason = "Route geometry changed since ${calibration.displayCode} was saved — manual verification required."
                )
            }
        }

        val resolvedAnchorDist = gpsProjected?.distanceAlongAlignmentMetres
            ?: resolveAlignmentPositionForOriginalChainage(
                routeData = routeData,
                originalKmzMetres = calibration.originalKmzMetres,
                targetAlignment = targetAlign
            ).distanceAlongAlignmentMetres

        return CalibrationValidationOutcome(
            isValid = true,
            requiresManualReview = false,
            reason = "Validated ${calibration.displayCode} (${calibration.formattedBoundarySpan})",
            resolvedAlignmentId = targetAlign.id,
            resolvedAnchorDistanceMetres = resolvedAnchorDist
        )
    }

    /**
     * Re-binds a validated embedded KML/KMZ calibration onto [routeData] so future visits
     * (even when the KML/KMZ file is re-imported with a fresh routeId) automatically reuse it.
     */
    fun bindValidatedImportedCalibration(
        calibration: KmzManualCalibration,
        routeData: RouteData,
        validation: CalibrationValidationOutcome
    ): KmzManualCalibration {
        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = validation.resolvedAlignmentId ?: calibration.alignmentId.takeIf { it.isNotBlank() },
            alignmentName = calibration.alignmentName.takeIf { it.isNotBlank() }
        )
        val alignId = targetAlign?.id?.takeIf { it.isNotBlank() } ?: routeData.id
        val alignName = targetAlign?.name?.takeIf { it.isNotBlank() } ?: routeData.name
        val fingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val boundId = KmzManualCalibration.buildCalibrationId(routeData.id, alignId, calibration.originalKmzMetres)
        return calibration.copy(
            id = boundId,
            routeId = routeData.id,
            routeFileName = routeData.fileName,
            alignmentId = alignId,
            alignmentName = alignName,
            alignmentFingerprint = fingerprint,
            anchorDistanceAlongMetres = validation.resolvedAnchorDistanceMetres ?: calibration.anchorDistanceAlongMetres,
            appendedToKmlKmz = true,
            sourceOrigin = CalibrationSourceOrigin.KML_KMZ_EMBEDDED
        )
    }

    /**
     * Authoritative reason why a calibration record is or is not eligible at the current location.
     * Shared across Saved Calibration List, Live Chainage, Navigation Summary, Map, Before/After Table, and Export.
     */
    enum class CalibrationEligibilityReason {
        ELIGIBLE,
        DISABLED,
        UNVERIFIED,
        ROUTE_MISMATCH,
        ALIGNMENT_MISMATCH,
        ALIGNMENT_FINGERPRINT_MISMATCH,
        PROJECT_MISMATCH,
        LANE_MISMATCH,
        OUTSIDE_CHAINAGE_RANGE,
        GPS_UNAVAILABLE
    }

    data class CalibrationEligibilityResult(
        val isEligible: Boolean,
        val reason: CalibrationEligibilityReason
    )

    /**
     * Resolves an alignment-consistent distance along [targetAlignment] for [originalChainageMillimetres].
     * Uses [candidateDistanceAlongMetres] when finite and geometrically consistent with
     * [originalChainageMillimetres] on [targetAlignment]; otherwise resolves directly from
     * [originalChainageMillimetres] along [targetAlignment] so stale, zero, or cross-alignment
     * distances (e.g., marker-corridor fallback) never corrupt coverage evaluation, progress, or tables.
     */
    fun resolveConsistentDistanceAlongAlignment(
        routeData: RouteData?,
        targetAlignment: RouteAlignment?,
        originalChainageMillimetres: Long?,
        candidateDistanceAlongMetres: Double?
    ): Double? {
        if (candidateDistanceAlongMetres == null || !candidateDistanceAlongMetres.isFinite()) {
            return if (routeData != null && originalChainageMillimetres != null) {
                resolveAlignmentPositionForOriginalChainageMillimetres(
                    routeData = routeData,
                    originalKmzMillimetres = originalChainageMillimetres,
                    targetAlignment = targetAlignment
                ).distanceAlongAlignmentMetres
            } else {
                null
            }
        }
        if (routeData != null && targetAlignment != null && targetAlignment.points.size >= 2 && originalChainageMillimetres != null) {
            val cached = ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
            if (cached.totalLengthM > 1.0 && cached.mappedMarkers.isNotEmpty()) {
                val outOfBounds = candidateDistanceAlongMetres < -5.0 ||
                    candidateDistanceAlongMetres > (cached.totalLengthM + 5.0)
                val clampedDist = candidateDistanceAlongMetres.coerceIn(0.0, cached.totalLengthM)
                val expectedOrigM = interpolateOriginalMetresAtDistance(cached, clampedDist)
                val actualOrigM = Chainage.millimetresToRoundedMetres(originalChainageMillimetres)
                val chainageMismatchM = abs(expectedOrigM - actualOrigM)
                if (outOfBounds || chainageMismatchM > 75L) {
                    return resolveAlignmentPositionForOriginalChainageMillimetres(
                        routeData = routeData,
                        originalKmzMillimetres = originalChainageMillimetres,
                        targetAlignment = targetAlignment
                    ).distanceAlongAlignmentMetres
                }
            }
        }
        return candidateDistanceAlongMetres
    }

    /**
     * Single shared calibration eligibility evaluator used consistently across Saved Calibration List,
     * Live Chainage evaluation, Navigation Summary, Map, Before/After Table, and Export.
     */
    fun evaluateCalibrationEligibility(
        calibration: KmzManualCalibration,
        routeData: RouteData?,
        activeAlignmentId: String? = null,
        activeAlignmentName: String? = null,
        originalChainageMillimetres: Long? = null,
        distanceAlongAlignmentMetres: Double? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        enforceLaneCompatibility: Boolean = true
    ): CalibrationEligibilityResult {
        if (!calibration.isEnabled) {
            return CalibrationEligibilityResult(false, CalibrationEligibilityReason.DISABLED)
        }
        if (!calibration.isVerified) {
            return CalibrationEligibilityResult(false, CalibrationEligibilityReason.UNVERIFIED)
        }
        if (routeData == null) {
            return CalibrationEligibilityResult(false, CalibrationEligibilityReason.ROUTE_MISMATCH)
        }
        val activeAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = activeAlignmentId?.takeIf { it.isNotBlank() },
            alignmentName = activeAlignmentName?.takeIf { it.isNotBlank() }
        )
        val isCrossFileProjectCal = calibration.isFromProjectConsolidation && calibration.routeId != routeData.id
        if (isCrossFileProjectCal) {
            if (!isCrossFileProjectCalibrationCompatible(
                    calibration = calibration,
                    routeData = routeData,
                    targetAlignment = activeAlign,
                    activeProjectId = activeProjectId,
                    activeLaneOrDirection = activeLaneOrDirection,
                    enforceLaneCompatibility = enforceLaneCompatibility
                )
            ) {
                return CalibrationEligibilityResult(false, CalibrationEligibilityReason.ROUTE_MISMATCH)
            }
        } else {
            if (calibration.routeId != routeData.id) {
                return CalibrationEligibilityResult(false, CalibrationEligibilityReason.ROUTE_MISMATCH)
            }

            val effectiveActiveAlignId = activeAlign?.id?.takeIf { it.isNotBlank() }
                ?: activeAlignmentId?.takeIf { it.isNotBlank() }
                ?: routeData.selectedAlignmentId?.takeIf { it.isNotBlank() }
                ?: routeData.activeAlignment?.id?.takeIf { it.isNotBlank() }
                ?: routeData.id

            val calAlignId = calibration.alignmentId.ifBlank { calibration.routeId }
            val isOnSelectedAlignment = calAlignId == effectiveActiveAlignId ||
                (!activeAlignmentName.isNullOrBlank() && calibration.alignmentName == activeAlignmentName) ||
                (routeData.alignments.size <= 1 && (calAlignId == routeData.id || calibration.alignmentId.isBlank()))
            if (!isOnSelectedAlignment) {
                return CalibrationEligibilityResult(false, CalibrationEligibilityReason.ALIGNMENT_MISMATCH)
            }

            val targetAlign = resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = calibration.alignmentId.takeIf { it.isNotBlank() },
                alignmentName = calibration.alignmentName.takeIf { it.isNotBlank() }
            ) ?: activeAlign

            val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
            if (calibration.alignmentFingerprint.isNotBlank() &&
                calibration.alignmentFingerprint != currentFingerprint
            ) {
                return CalibrationEligibilityResult(false, CalibrationEligibilityReason.ALIGNMENT_FINGERPRINT_MISMATCH)
            }

            if (!isProjectCompatible(calibration, activeProjectId)) {
                return CalibrationEligibilityResult(false, CalibrationEligibilityReason.PROJECT_MISMATCH)
            }

            if (enforceLaneCompatibility && !isLaneEligibleForAlignment(calibration, targetAlign, activeLaneOrDirection)) {
                return CalibrationEligibilityResult(false, CalibrationEligibilityReason.LANE_MISMATCH)
            }
        }
        val targetAlign = if (isCrossFileProjectCal) {
            activeAlign
        } else {
            resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = calibration.alignmentId.takeIf { it.isNotBlank() },
                alignmentName = calibration.alignmentName.takeIf { it.isNotBlank() }
            ) ?: activeAlign
        }

        if (originalChainageMillimetres != null) {
            return if (calibration.isWithinOriginalChainageRangeMillimetres(originalChainageMillimetres)) {
                CalibrationEligibilityResult(true, CalibrationEligibilityReason.ELIGIBLE)
            } else {
                CalibrationEligibilityResult(false, CalibrationEligibilityReason.OUTSIDE_CHAINAGE_RANGE)
            }
        }

        if (distanceAlongAlignmentMetres != null && distanceAlongAlignmentMetres.isFinite()) {
            val decreasing = isDecreasingAlignment(routeData, targetAlign)
            val effAnchorDist = resolveEffectiveAnchorDistanceAlongMetres(calibration, routeData, targetAlign)
            val (wStart, wEnd) = resolveRangeDistanceWindowAlongAlignment(
                calibration = calibration,
                routeData = routeData,
                targetAlignment = targetAlign,
                effectiveAnchorDist = effAnchorDist,
                isDecreasingAlignment = decreasing
            )
            val tol = COVERAGE_BOUNDARY_EPSILON_METRES
            return if (distanceAlongAlignmentMetres >= (wStart - tol) &&
                distanceAlongAlignmentMetres <= (wEnd + tol)
            ) {
                CalibrationEligibilityResult(true, CalibrationEligibilityReason.ELIGIBLE)
            } else {
                CalibrationEligibilityResult(false, CalibrationEligibilityReason.OUTSIDE_CHAINAGE_RANGE)
            }
        }

        return CalibrationEligibilityResult(false, CalibrationEligibilityReason.GPS_UNAVAILABLE)
    }

    /**
     * Evaluates the display status (`Active`, `Inactive`, `Outside Coverage`, or `Invalid`)
     * for a record in the Smart Calibration Chainage List using the same authoritative
     * eligibility logic as Live Chainage.
     */
    fun evaluateRecordStatus(
        calibration: KmzManualCalibration,
        routeData: RouteData?,
        activeAlignmentId: String? = null,
        currentDistanceAlongMetres: Double? = null,
        activeCalibrationId: String? = null,
        currentOriginalChainageMillimetres: Long? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null
    ): KmzCalibrationRecordStatus {
        if (!calibration.isEnabled) return KmzCalibrationRecordStatus.INACTIVE
        if (routeData == null || calibration.routeId != routeData.id) {
            return KmzCalibrationRecordStatus.INACTIVE
        }
        if (!calibration.isVerified) {
            return KmzCalibrationRecordStatus.INVALID
        }

        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = calibration.alignmentId.takeIf { it.isNotBlank() },
            alignmentName = calibration.alignmentName.takeIf { it.isNotBlank() }
        ) ?: return KmzCalibrationRecordStatus.INVALID

        // Check if original KMZ chainage is grossly outside alignment valid range (> 5km off endpoints)
        val rawMin = routeData.startChainage?.metres ?: routeData.markers.minOfOrNull { it.chainage.metres }
        val rawMax = routeData.endChainage?.metres ?: routeData.markers.maxOfOrNull { it.chainage.metres }
        if (rawMin != null && rawMax != null) {
            val lo = minOf(rawMin, rawMax) - 5_000L
            val hi = maxOf(rawMin, rawMax) + 5_000L
            if (calibration.originalKmzMetres !in lo..hi) {
                return KmzCalibrationRecordStatus.INVALID
            }
        }

        val consistentDist = resolveConsistentDistanceAlongAlignment(
            routeData = routeData,
            targetAlignment = targetAlign,
            originalChainageMillimetres = currentOriginalChainageMillimetres,
            candidateDistanceAlongMetres = currentDistanceAlongMetres
        )

        val eligibility = evaluateCalibrationEligibility(
            calibration = calibration,
            routeData = routeData,
            activeAlignmentId = activeAlignmentId,
            originalChainageMillimetres = currentOriginalChainageMillimetres,
            distanceAlongAlignmentMetres = consistentDist,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId
        )

        return when (eligibility.reason) {
            CalibrationEligibilityReason.ELIGIBLE -> {
                if (activeCalibrationId != null && activeCalibrationId != calibration.id) {
                    KmzCalibrationRecordStatus.INACTIVE
                } else {
                    KmzCalibrationRecordStatus.ACTIVE
                }
            }
            CalibrationEligibilityReason.OUTSIDE_CHAINAGE_RANGE -> KmzCalibrationRecordStatus.OUTSIDE_COVERAGE
            CalibrationEligibilityReason.UNVERIFIED,
            CalibrationEligibilityReason.ALIGNMENT_FINGERPRINT_MISMATCH -> KmzCalibrationRecordStatus.INVALID
            CalibrationEligibilityReason.DISABLED,
            CalibrationEligibilityReason.ROUTE_MISMATCH,
            CalibrationEligibilityReason.ALIGNMENT_MISMATCH,
            CalibrationEligibilityReason.PROJECT_MISMATCH,
            CalibrationEligibilityReason.LANE_MISMATCH -> KmzCalibrationRecordStatus.INACTIVE
            CalibrationEligibilityReason.GPS_UNAVAILABLE -> {
                if (activeCalibrationId == null || activeCalibrationId == calibration.id) {
                    KmzCalibrationRecordStatus.ACTIVE
                } else {
                    KmzCalibrationRecordStatus.INACTIVE
                }
            }
        }
    }

    /**
     * Extracts normalized carriageway side (`LHS` or `RHS`) from free-form lane/direction strings
     * such as `"RHS LANE 1"`, `"LHS 2L"`, `"RHS"`, `"BOTH"`, or `"BHS"`.
     */
    fun extractCarriagewaySide(laneOrDirection: String?): String? {
        val clean = laneOrDirection?.trim()?.uppercase(Locale.US).orEmpty()
        if (clean.isEmpty()) return null
        val tokens = clean.split(LANE_TOKEN_REGEX).filter { it.isNotEmpty() }
        if (tokens.any { it == "BOTH" || it == "ALL" || it == "BHS" || it == "CENTER" || it == "CENTRE" }) {
            return null
        }
        val hasLhs = tokens.any { it == "LHS" || it == "LEFT" }
        val hasRhs = tokens.any { it == "RHS" || it == "RIGHT" }
        return when {
            hasLhs && !hasRhs -> "LHS"
            hasRhs && !hasLhs -> "RHS"
            else -> null
        }
    }

    private fun isLaneCompatible(calLane: String, activeLaneOrDirection: String?): Boolean {
        val calSide = extractCarriagewaySide(calLane)
        val activeSide = extractCarriagewaySide(activeLaneOrDirection)
        if (calSide == null || activeSide == null) return true
        return calSide == activeSide
    }

    /**
     * Direction-aware lane compatibility for an alignment:
     * - Dedicated directional carriageways (`LHS` or `RHS` alignment) or calibrations explicitly restricted
     *   by the user (`"laneOrDirection" in manuallyAdjustedFields`) enforce strict side matching.
     * - Common centerline alignments (`MAIN` / `BHS` / `UNKNOWN`) allow a saved centerline calibration
     *   to apply seamlessly in both FWD (LHS) and REV (RHS) travel while exact-side calibrations
     *   still take priority whenever both sides exist.
     */
    private fun isLaneEligibleForAlignment(
        calibration: KmzManualCalibration,
        targetAlignment: RouteAlignment?,
        activeLaneOrDirection: String?
    ): Boolean {
        if (isLaneCompatible(calibration.laneOrDirection, activeLaneOrDirection)) return true
        val alignmentSide = extractCarriagewaySide(targetAlignment?.carriagewayType)
        val isCommonCenterline = alignmentSide == null
        val isExplicitlyLaneRestricted = "laneOrDirection" in calibration.manuallyAdjustedFields
        return isCommonCenterline && !isExplicitlyLaneRestricted
    }

    private fun isProjectCompatible(
        calibration: KmzManualCalibration,
        activeProjectId: String?
    ): Boolean {
        val activeProj = activeProjectId?.trim().orEmpty()
        val calProj = calibration.projectId.trim()
        if (activeProj.isEmpty() || calProj.isEmpty()) return true
        if (calProj.equals(activeProj, ignoreCase = true)) return true
        // Allow seamless match when legacy calibration stored highwayId as projectId
        val calHighway = calibration.highwayId.trim()
        if (calHighway.isNotEmpty() &&
            calProj.equals(calHighway, ignoreCase = true) &&
            calHighway.equals(activeProj, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    /**
     * Resolves and caches the authoritative centreline distance (metres along [targetAlignment])
     * for [calibration]. Uses stored [KmzManualCalibration.anchorDistanceAlongMetres] when valid and
     * consistent with the alignment geometry; automatically repairs missing, zero, or out-of-bounds
     * legacy anchor distances using verified GPS coordinates or original KMZ chainage along the centreline.
     */
    fun resolveEffectiveAnchorDistanceAlongMetres(
        calibration: KmzManualCalibration,
        routeData: RouteData?,
        targetAlignment: RouteAlignment?
    ): Double {
        val stored = calibration.anchorDistanceAlongMetres
        if (routeData == null || targetAlignment == null || targetAlignment.points.size < 2) {
            return stored.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        }

        val cacheKey = "${routeData.id}|${targetAlignment.id}|${targetAlignment.points.size}|${routeData.markers.size}|${calibration.id}|${calibration.updatedAtMs}|$stored"
        anchorDistanceCache[cacheKey]?.let { return it }

        val cached = ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
        val totalLen = cached.totalLengthM

        var resolved = stored
        val isCrossFile = calibration.isFromProjectConsolidation && calibration.routeId != routeData.id
        val isStoredInBounds = stored.isFinite() && stored >= 0.0 && stored <= (totalLen + 5.0)
        var needsRepair = isCrossFile || !isStoredInBounds

        if (!needsRepair && totalLen > 50.0 && cached.mappedMarkers.isNotEmpty()) {
            val expectedOrigAtStored = interpolateOriginalMetresAtDistance(cached, stored.coerceIn(0.0, totalLen))
            val chainageMismatch = abs(expectedOrigAtStored - calibration.originalKmzMetres)
            // Repair uninitialized 0.0 anchors (e.g., from legacy JSON/KML) or anchors grossly out of sync with centreline
            if ((stored <= 0.5 && chainageMismatch > 25L) ||
                (cached.mappedMarkers.size >= 2 && chainageMismatch > maxOf(500L, (calibration.coverageRadiusMetres * 0.5).roundToLong()))
            ) {
                needsRepair = true
            }
        }

        if (needsRepair) {
            val gpsAnchorDist = if (calibration.anchorLatitude != null && calibration.anchorLongitude != null) {
                resolveAlignmentPositionFromGps(
                    routeData = routeData,
                    alignment = targetAlignment,
                    gpsPoint = GeoPoint(calibration.anchorLatitude, calibration.anchorLongitude),
                    gpsAccuracy = calibration.gpsAccuracyAtCalibrationMetres
                )?.takeIf { pos ->
                    pos.alignmentId == targetAlignment.id &&
                        (pos.parallelOffset?.perpendicularDistanceMetres ?: Double.MAX_VALUE) <= IMPORTED_ANCHOR_MAX_OFFSET_METRES
                }?.distanceAlongAlignmentMetres
            } else null

            resolved = gpsAnchorDist ?: resolveAlignmentPositionForOriginalChainage(
                routeData = routeData,
                originalKmzMetres = calibration.originalKmzMetres,
                targetAlignment = targetAlignment
            ).distanceAlongAlignmentMetres
        }

        if (anchorDistanceCache.size > 2048) {
            anchorDistanceCache.clear()
        }
        anchorDistanceCache[cacheKey] = resolved
        return resolved
    }

    /**
     * Validates that transitioning between two verified references ([calA] -> [calB]) produces
     * a consistent, monotonic chainage gradient without an implausible reversal or jump.
     */
    fun isConsistentCalibrationTransition(
        calA: KmzManualCalibration,
        anchorDistA: Double,
        calB: KmzManualCalibration,
        anchorDistB: Double
    ): Boolean {
        val separation = abs(anchorDistB - anchorDistA)
        if (separation < 1.0) return abs(calB.offsetMetres - calA.offsetMetres) <= 5L
        val offsetDiff = abs(calB.offsetMetres - calA.offsetMetres).toDouble()
        return (offsetDiff / separation) <= MAX_CONSISTENT_OFFSET_SLOPE
    }

    /**
     * Computes validated linear interpolated offset (in integer millimetres) between two verified
     * overlapping calibration references [calA] and [calB] at [currentDistanceAlongMetres].
     * Guarantees exact anchor offsets at both anchors, zero duplicate offsets, and monotonic chainage.
     */
    fun computeValidatedInterpolatedOffsetMillimetres(
        calA: KmzManualCalibration,
        anchorDistA: Double,
        calB: KmzManualCalibration,
        anchorDistB: Double,
        currentDistanceAlongMetres: Double
    ): Long {
        val span = anchorDistB - anchorDistA
        if (!span.isFinite() || abs(span) < 1.0) {
            return calA.offsetMillimetres
        }
        if (!isConsistentCalibrationTransition(calA, anchorDistA, calB, anchorDistB)) {
            return if (abs(currentDistanceAlongMetres - anchorDistA) <= abs(currentDistanceAlongMetres - anchorDistB)) {
                calA.offsetMillimetres
            } else {
                calB.offsetMillimetres
            }
        }
        val t = ((currentDistanceAlongMetres - anchorDistA) / span).coerceIn(0.0, 1.0)
        return ((1.0 - t) * calA.offsetMillimetres + t * calB.offsetMillimetres).roundToLong()
    }

    private data class CandidateAnchor(
        val calibration: KmzManualCalibration,
        val effectiveAnchorDist: Double
    )

    private fun computeCoverageWindowAlongAlignment(
        calibration: KmzManualCalibration,
        effectiveAnchorDist: Double,
        isDecreasingAlignment: Boolean
    ): Pair<Double, Double> {
        val deltaToStart = (calibration.normalizedStartChainageMetres - calibration.originalKmzMetres).toDouble()
        val deltaToEnd = (calibration.normalizedEndChainageMetres - calibration.originalKmzMetres).toDouble()
        return if (!isDecreasingAlignment) {
            val a = effectiveAnchorDist + deltaToStart
            val b = effectiveAnchorDist + deltaToEnd
            minOf(a, b) to maxOf(a, b)
        } else {
            val a = effectiveAnchorDist - deltaToEnd
            val b = effectiveAnchorDist - deltaToStart
            minOf(a, b) to maxOf(a, b)
        }
    }

    /**
     * Resolves the centreline distance window `[minDistM, maxDistM]` along [targetAlignment]
     * corresponding to [calibration]'s user-selected `[normalizedStartChainageMetres, normalizedEndChainageMetres]`.
     */
    fun resolveRangeDistanceWindowAlongAlignment(
        calibration: KmzManualCalibration,
        routeData: RouteData?,
        targetAlignment: RouteAlignment?,
        effectiveAnchorDist: Double = resolveEffectiveAnchorDistanceAlongMetres(calibration, routeData, targetAlignment),
        isDecreasingAlignment: Boolean = isDecreasingAlignment(routeData, targetAlignment)
    ): Pair<Double, Double> {
        if (routeData != null && targetAlignment != null && targetAlignment.points.size >= 2) {
            val cached = ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
            if (cached.mappedMarkers.isNotEmpty() && cached.totalLengthM > 1.0) {
                val dStart = resolveAlignmentPositionForOriginalChainage(
                    routeData = routeData,
                    originalKmzMetres = calibration.normalizedStartChainageMetres,
                    targetAlignment = targetAlignment
                ).distanceAlongAlignmentMetres
                val dEnd = resolveAlignmentPositionForOriginalChainage(
                    routeData = routeData,
                    originalKmzMetres = calibration.normalizedEndChainageMetres,
                    targetAlignment = targetAlignment
                ).distanceAlongAlignmentMetres
                return minOf(dStart, dEnd) to maxOf(dStart, dEnd)
            }
        }
        return computeCoverageWindowAlongAlignment(calibration, effectiveAnchorDist, isDecreasingAlignment)
    }

    /**
     * Single authoritative range-eligibility rule shared across Live Chainage, Camera, GPS Tracking,
     * Map, Before/After Table, Calibration Status, Navigation, and Cumulative KMZ/KML Export.
     *
     * Guarantees:
     * 1. Calibration must be enabled and verified.
     * 2. ORIGINAL uncorrected chainage MUST satisfy
     *    `min(startChainage, endChainage) <= originalChainage <= max(startChainage, endChainage)`
     *    (direction-safe, inclusive at both boundaries, strictly prohibited beyond either boundary).
     * 3. Stale, zero, or cross-alignment distance readings never falsely reject an in-range original chainage.
     */
    fun isCalibrationEligibleForOriginalChainage(
        calibration: KmzManualCalibration,
        originalChainageMillimetres: Long,
        distanceAlongAlignmentMetres: Double? = null,
        routeData: RouteData? = null,
        targetAlignment: RouteAlignment? = null,
        effectiveAnchorDist: Double? = null,
        isDecreasingAlignment: Boolean? = null
    ): Boolean {
        if (!calibration.isEnabled || !calibration.isVerified) return false
        return calibration.isWithinOriginalChainageRangeMillimetres(originalChainageMillimetres)
    }

    private fun distanceToCoverageBoundary(
        currentDistanceAlongMetres: Double,
        windowStart: Double,
        windowEnd: Double
    ): Double = when {
        currentDistanceAlongMetres < windowStart -> windowStart - currentDistanceAlongMetres
        currentDistanceAlongMetres > windowEnd -> currentDistanceAlongMetres - windowEnd
        else -> 0.0
    }

    /**
     * Checks whether a consolidated calibration record originating from a different KMZ/KML file
     * in the same project can safely apply to [routeData] / [targetAlignment].
     * Strictly requires: matching non-blank project scope, compatible carriageway/side, and
     * geometric anchor proximity (<= 60 m) when anchor coordinates are present.
     */
    fun isCrossFileProjectCalibrationCompatible(
        calibration: KmzManualCalibration,
        routeData: RouteData,
        targetAlignment: RouteAlignment?,
        activeProjectId: String?,
        activeLaneOrDirection: String?,
        enforceLaneCompatibility: Boolean = true
    ): Boolean {
        if (!calibration.isFromProjectConsolidation) return false
        if (!calibration.isEnabled || !calibration.isVerified) return false
        val calProj = calibration.projectId.trim()
        val actProj = activeProjectId?.trim().orEmpty()
        if (calProj.isEmpty() || actProj.isEmpty()) return false
        if (!isProjectCompatible(calibration, activeProjectId)) return false
        if (enforceLaneCompatibility && !isLaneEligibleForAlignment(calibration, targetAlignment, activeLaneOrDirection)) {
            return false
        }
        val anchorLat = calibration.anchorLatitude
        val anchorLng = calibration.anchorLongitude
        if (anchorLat != null && anchorLng != null && targetAlignment != null && targetAlignment.points.size >= 2) {
            val projected = resolveAlignmentPositionFromGps(
                routeData = routeData,
                alignment = targetAlignment,
                gpsPoint = GeoPoint(anchorLat, anchorLng),
                gpsAccuracy = calibration.gpsAccuracyAtCalibrationMetres
            ) ?: return false
            val perpDist = projected.parallelOffset?.perpendicularDistanceMetres ?: Double.MAX_VALUE
            if (perpDist > IMPORTED_ANCHOR_MAX_OFFSET_METRES) return false
        }
        return true
    }

    private fun collectEligibleAlignmentCandidates(
        calibrations: Map<String, KmzManualCalibration>,
        routeData: RouteData,
        effectiveAlignId: String,
        matchedAlignmentName: String,
        activeLaneOrDirection: String?,
        activeProjectId: String?,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = effectiveAlignId.takeIf { it.isNotBlank() },
            alignmentName = matchedAlignmentName.takeIf { it.isNotBlank() }
        )
    ): List<KmzManualCalibration> {
        return calibrations.values.filter { cal ->
            if (!cal.isEnabled || !cal.isVerified) return@filter false
            if (cal.routeId == routeData.id) {
                isProjectCompatible(cal, activeProjectId) &&
                    isLaneEligibleForAlignment(cal, targetAlignment, activeLaneOrDirection) &&
                    (
                        cal.alignmentId == effectiveAlignId ||
                            (matchedAlignmentName.isNotBlank() && cal.alignmentName == matchedAlignmentName) ||
                            (routeData.alignments.size <= 1 && (cal.alignmentId == routeData.id || cal.alignmentId.isBlank()))
                        )
            } else {
                isCrossFileProjectCalibrationCompatible(
                    calibration = cal,
                    routeData = routeData,
                    targetAlignment = targetAlignment,
                    activeProjectId = activeProjectId,
                    activeLaneOrDirection = activeLaneOrDirection
                )
            }
        }.distinctBy { it.id }
    }

    /**
     * Smart GPS Location-Based Calibration Selector:
     * - Highest priority for verified calibrations whose ±2.5 km (or custom) centreline coverage contains current location.
     * - Partitions valid-fingerprint calibrations ahead of mismatched ones so a stale record never hides a valid reference.
     * - Supports AUTOMATIC (GPS-driven dynamic range shifting) and MANUAL (validated against current project & route) modes.
     * - Resolves overlapping coverages using exact lane match, centreline anchor proximity, and anti-drift hysteresis.
     */
    fun findCalibrationForMatch(
        calibrations: Map<String, KmzManualCalibration>,
        routeData: RouteData?,
        matchedAlignmentId: String = "",
        matchedAlignmentName: String = "",
        currentDistanceAlongMetres: Double? = null,
        previousActiveCalibrationId: String? = null,
        selectionMode: CalibrationSelectionMode = CalibrationSelectionMode.AUTOMATIC,
        manualSelectedCalibrationId: String? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        gpsAccuracyMetres: Float = 3.5f,
        rawChainageMillimetres: Long? = null
    ): Pair<KmzManualCalibration?, KmzCalibrationCoverageStatus?> {
        if (routeData == null || calibrations.isEmpty()) return null to null

        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchedAlignmentId.takeIf { it.isNotBlank() },
            alignmentName = matchedAlignmentName.takeIf { it.isNotBlank() }
        )
        val effectiveAlignId = targetAlign?.id?.takeIf { it.isNotBlank() }
            ?: matchedAlignmentId.takeIf { it.isNotBlank() }
            ?: routeData.id
        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val decreasing = isDecreasingAlignment(routeData, targetAlign)
        val effectiveDist = resolveConsistentDistanceAlongAlignment(
            routeData = routeData,
            targetAlignment = targetAlign,
            originalChainageMillimetres = rawChainageMillimetres,
            candidateDistanceAlongMetres = currentDistanceAlongMetres
        )

        // Manual Mode: validate selected calibration against current project, route, alignment, and fingerprint
        if (selectionMode == CalibrationSelectionMode.MANUAL && !manualSelectedCalibrationId.isNullOrBlank()) {
            val manualCal = calibrations.values.firstOrNull { it.id == manualSelectedCalibrationId }
            if (manualCal != null && manualCal.isEnabled && manualCal.isVerified && manualCal.routeId == routeData.id) {
                val alignMatches = manualCal.alignmentId == effectiveAlignId ||
                    (matchedAlignmentName.isNotBlank() && manualCal.alignmentName == matchedAlignmentName) ||
                    (routeData.alignments.size <= 1 && (manualCal.alignmentId == routeData.id || manualCal.alignmentId.isBlank()))
                val projectMatches = isProjectCompatible(manualCal, activeProjectId)
                if (!alignMatches || !projectMatches) {
                    return manualCal to KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH
                }
                if (manualCal.alignmentFingerprint.isNotBlank() &&
                    manualCal.alignmentFingerprint != currentFingerprint
                ) {
                    return manualCal to KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH
                }
                return manualCal to null
            }
        }

        val allCandidates = collectEligibleAlignmentCandidates(
            calibrations = calibrations,
            routeData = routeData,
            effectiveAlignId = effectiveAlignId,
            matchedAlignmentName = matchedAlignmentName,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId,
            targetAlignment = targetAlign
        )

        // Always prioritize calibrations with matching (or blank) alignment fingerprint OR validated
        // consolidated cross-file project calibrations so stale entries never block valid ones.
        val validFingerprintCandidates = allCandidates.filter { cal ->
            (cal.isFromProjectConsolidation && cal.routeId != routeData.id) ||
                cal.alignmentFingerprint.isBlank() ||
                cal.alignmentFingerprint == currentFingerprint
        }
        val candidates = if (validFingerprintCandidates.isNotEmpty()) {
            validFingerprintCandidates
        } else {
            allCandidates
        }

        val candidateAnchors = candidates.map { cal ->
            CandidateAnchor(
                calibration = cal,
                effectiveAnchorDist = resolveEffectiveAnchorDistanceAlongMetres(cal, routeData, targetAlign)
            )
        }

        val activeSide = extractCarriagewaySide(activeLaneOrDirection)
        fun lanePriorityTier(cal: KmzManualCalibration): Int {
            val calSide = extractCarriagewaySide(cal.laneOrDirection)
            return when {
                activeSide != null && calSide == activeSide -> 0
                calSide == null -> 1
                else -> 2
            }
        }

        val candidate = when {
            candidateAnchors.isEmpty() -> {
                val exactKey = storageKey(routeData.id, effectiveAlignId)
                calibrations[exactKey]?.takeIf {
                    it.isEnabled &&
                        it.isVerified &&
                        isProjectCompatible(it, activeProjectId) &&
                        isLaneEligibleForAlignment(it, targetAlign, activeLaneOrDirection)
                }
            }
            candidateAnchors.size == 1 -> candidateAnchors.first().calibration
            rawChainageMillimetres != null || (effectiveDist != null && effectiveDist.isFinite()) -> {
                val withinCoverage = candidateAnchors.filter { entry ->
                    if (rawChainageMillimetres != null) {
                        isCalibrationEligibleForOriginalChainage(
                            calibration = entry.calibration,
                            originalChainageMillimetres = rawChainageMillimetres,
                            distanceAlongAlignmentMetres = effectiveDist,
                            routeData = routeData,
                            targetAlignment = targetAlign,
                            effectiveAnchorDist = entry.effectiveAnchorDist,
                            isDecreasingAlignment = decreasing
                        )
                    } else {
                        val distVal = effectiveDist!!
                        val (wStart, wEnd) = resolveRangeDistanceWindowAlongAlignment(
                            calibration = entry.calibration,
                            routeData = routeData,
                            targetAlignment = targetAlign,
                            effectiveAnchorDist = entry.effectiveAnchorDist,
                            isDecreasingAlignment = decreasing
                        )
                        distVal >= (wStart - COVERAGE_BOUNDARY_EPSILON_METRES) &&
                            distVal <= (wEnd + COVERAGE_BOUNDARY_EPSILON_METRES)
                    }
                }
                fun proximityToAnchor(entry: CandidateAnchor): Double = when {
                    effectiveDist != null && effectiveDist.isFinite() -> abs(effectiveDist - entry.effectiveAnchorDist)
                    rawChainageMillimetres != null -> abs(rawChainageMillimetres - entry.calibration.originalKmzMillimetres) / 1000.0
                    else -> 0.0
                }
                if (withinCoverage.isNotEmpty()) {
                    val best = withinCoverage.minWithOrNull(
                        compareBy<CandidateAnchor> { lanePriorityTier(it.calibration) }
                            .thenBy { if (it.calibration.routeId == routeData.id) 0 else 1 }
                            .thenBy { proximityToAnchor(it) }
                            .thenByDescending { it.calibration.updatedAtMs }
                            .thenBy { it.calibration.id }
                    )
                    // Anti-drift hysteresis: retain previously active calibration while still inside coverage
                    // unless the competing overlapping reference is strictly closer by > SWITCH_HYSTERESIS_METRES.
                    val prevActive = previousActiveCalibrationId?.let { prevId ->
                        withinCoverage.firstOrNull { it.calibration.id == prevId }
                    }
                    if (prevActive != null && best != null && prevActive.calibration.id != best.calibration.id) {
                        val prevDist = proximityToAnchor(prevActive)
                        val bestDist = proximityToAnchor(best)
                        if (lanePriorityTier(prevActive.calibration) == lanePriorityTier(best.calibration) &&
                            (prevDist - bestDist) <= SWITCH_HYSTERESIS_METRES
                        ) {
                            prevActive.calibration
                        } else {
                            best.calibration
                        }
                    } else {
                        best?.calibration
                    }
                } else {
                    candidateAnchors.minWithOrNull(
                        compareBy<CandidateAnchor> { lanePriorityTier(it.calibration) }
                            .thenBy { proximityToAnchor(it) }
                            .thenByDescending { it.calibration.updatedAtMs }
                            .thenBy { it.calibration.id }
                    )?.calibration
                }
            }
            else -> candidateAnchors.maxWithOrNull(
                compareBy<CandidateAnchor> { -lanePriorityTier(it.calibration) }
                    .thenBy { it.calibration.updatedAtMs }
                    .thenBy { it.calibration.id }
            )?.calibration
        } ?: return null to null

        val isCrossFileMatch = candidate.isFromProjectConsolidation && candidate.routeId != routeData.id
        if (!isCrossFileMatch &&
            candidate.alignmentFingerprint.isNotBlank() &&
            candidate.alignmentFingerprint != currentFingerprint
        ) {
            return candidate to KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH
        }
        return candidate to null
    }

    /**
     * Evaluates and applies verified calibration to [rawChainage] at [distanceAlongAlignmentMetres]
     * using integer millimetre fixed-point representation.
     *
     * Guarantees:
     * 1. Highest priority for valid verified calibration within ±2,500 m (or custom) centreline coverage.
     * 2. Never falls back to original KMZ chainage while ANY verified calibration covers the location.
     * 3. Automatically detects upcoming verified range ([CalibrationDynamicStatus.APPROACHING_NEXT_RANGE])
     *    and dynamically shifts to the next verified range ([CalibrationDynamicStatus.NEXT_RANGE_ACTIVE])
     *    with validated continuity and controlled transition blending (zero jumps, zero duplicate offsets).
     * 4. Outside all verified ranges, returns [rawChainage] untouched with [CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE]
     *    and never invents new offsets or references.
     */
    fun evaluateAndApply(
        rawChainage: Chainage,
        distanceAlongAlignmentMetres: Double,
        routeData: RouteData,
        calibrations: Map<String, KmzManualCalibration>,
        matchedAlignmentId: String = "",
        matchedAlignmentName: String = "",
        rawChainageMillimetres: Long = rawChainage.totalMillimetres,
        previousActiveCalibrationId: String? = null,
        selectionMode: CalibrationSelectionMode = CalibrationSelectionMode.AUTOMATIC,
        manualSelectedCalibrationId: String? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        isTravelDecreasingAlongAlignment: Boolean = false,
        gpsAccuracyMetres: Float = 3.5f,
        enableValidatedOverlapInterpolation: Boolean = false
    ): KmzCalibrationApplicationResult {
        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchedAlignmentId.takeIf { it.isNotBlank() && !it.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true) },
            alignmentName = matchedAlignmentName.takeIf { it.isNotBlank() }
        )
        val effectiveAlignId = targetAlign?.id?.takeIf { it.isNotBlank() }
            ?: matchedAlignmentId.takeIf { it.isNotBlank() && !it.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true) }
            ?: routeData.id
        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val geomAlign = resolveGeometryAlignmentForLivePosition(
            routeData = routeData,
            nominalAlignment = targetAlign,
            targetOriginalChainageMetres = Chainage.millimetresToRoundedMetres(rawChainageMillimetres),
            matchedAlignmentId = matchedAlignmentId
        ) ?: targetAlign
        val decreasing = isDecreasingAlignment(routeData, geomAlign)
        val effectiveDist = if (distanceAlongAlignmentMetres.isFinite()) {
            resolveConsistentDistanceAlongAlignment(
                routeData = routeData,
                targetAlignment = geomAlign,
                originalChainageMillimetres = rawChainageMillimetres,
                candidateDistanceAlongMetres = distanceAlongAlignmentMetres
            ) ?: distanceAlongAlignmentMetres
        } else {
            distanceAlongAlignmentMetres
        }

        val (calibration, mismatchStatus) = findCalibrationForMatch(
            calibrations = calibrations,
            routeData = routeData,
            matchedAlignmentId = effectiveAlignId,
            matchedAlignmentName = targetAlign?.name?.ifBlank { matchedAlignmentName } ?: matchedAlignmentName,
            currentDistanceAlongMetres = effectiveDist,
            previousActiveCalibrationId = previousActiveCalibrationId,
            selectionMode = selectionMode,
            manualSelectedCalibrationId = manualSelectedCalibrationId,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId,
            gpsAccuracyMetres = gpsAccuracyMetres,
            rawChainageMillimetres = rawChainageMillimetres
        )

        if (calibration == null) {
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.NOT_CALIBRATED,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = null,
                calibration = null,
                statusMessage = KmzCalibrationCoverageStatus.NOT_CALIBRATED.detailLabel,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = 0f,
                dynamicStatus = CalibrationDynamicStatus.MATCHED
            )
        }

        if (mismatchStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH) {
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = null,
                calibration = calibration,
                statusMessage = KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.detailLabel,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = 0f,
                dynamicStatus = CalibrationDynamicStatus.MATCHED
            )
        }

        if (!effectiveDist.isFinite()) {
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.GPS_UNAVAILABLE,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = null,
                calibration = calibration,
                statusMessage = KmzCalibrationCoverageStatus.GPS_UNAVAILABLE.detailLabel,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = 0.5f,
                dynamicStatus = CalibrationDynamicStatus.WAITING_FOR_GPS
            )
        }

        val effectiveAnchorDist = resolveEffectiveAnchorDistanceAlongMetres(calibration, routeData, geomAlign)
        val distFromAnchor = abs(effectiveDist - effectiveAnchorDist)
        val withinRange = isCalibrationEligibleForOriginalChainage(
            calibration = calibration,
            originalChainageMillimetres = rawChainageMillimetres,
            distanceAlongAlignmentMetres = effectiveDist,
            routeData = routeData,
            targetAlignment = geomAlign,
            effectiveAnchorDist = effectiveAnchorDist,
            isDecreasingAlignment = decreasing
        )
        val progress = calibration.computeCoverageProgress(
            currentDistanceAlongMetres = effectiveDist,
            isDecreasingAlignment = decreasing,
            effectiveAnchorDistanceAlongMetres = effectiveAnchorDist
        )
        val remainingM = calibration.computeRemainingCoverageMetres(
            currentDistanceAlongMetres = effectiveDist,
            effectiveAnchorDistanceAlongMetres = effectiveAnchorDist,
            isDecreasingAlignment = decreasing
        )
        val isManualOverrideActive = selectionMode == CalibrationSelectionMode.MANUAL &&
            manualSelectedCalibrationId == calibration.id

        // Resolve all valid verified references along this alignment to detect next available range & transitions
        val validRouteAnchors = collectEligibleAlignmentCandidates(
            calibrations = calibrations,
            routeData = routeData,
            effectiveAlignId = effectiveAlignId,
            matchedAlignmentName = targetAlign?.name?.ifBlank { matchedAlignmentName } ?: matchedAlignmentName,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId,
            targetAlignment = targetAlign
        ).filter { it.alignmentFingerprint.isBlank() || it.alignmentFingerprint == currentFingerprint }
            .map { CandidateAnchor(it, resolveEffectiveAnchorDistanceAlongMetres(it, routeData, geomAlign)) }
            .sortedBy { it.effectiveAnchorDist }

        val travelOrdered = if (isTravelDecreasingAlongAlignment) {
            validRouteAnchors.reversed()
        } else {
            validRouteAnchors
        }

        val nextEntry: CandidateAnchor? = run {
            val activeIdx = travelOrdered.indexOfFirst { it.calibration.id == calibration.id }
            when {
                withinRange && activeIdx >= 0 -> travelOrdered.getOrNull(activeIdx + 1)
                else -> travelOrdered.firstOrNull { entry ->
                    if (isTravelDecreasingAlongAlignment) {
                        entry.effectiveAnchorDist < effectiveDist
                    } else {
                        entry.effectiveAnchorDist > effectiveDist
                    }
                }
            }
        }
        val nextDistToBoundaryM: Double? = nextEntry?.let { entry ->
            val (wStart, wEnd) = resolveRangeDistanceWindowAlongAlignment(
                calibration = entry.calibration,
                routeData = routeData,
                targetAlignment = geomAlign,
                effectiveAnchorDist = entry.effectiveAnchorDist,
                isDecreasingAlignment = decreasing
            )
            distanceToCoverageBoundary(effectiveDist, wStart, wEnd)
        }

        return if (withinRange) {
            val prevActiveEntry = previousActiveCalibrationId?.takeIf { it != calibration.id }?.let { prevId ->
                validRouteAnchors.firstOrNull { it.calibration.id == prevId }
            }
            val isShifted = prevActiveEntry != null && !isManualOverrideActive

            // Seamless transition & validated variable-offset interpolation:
            // 1. When explicitly requested across overlapping verified references, interpolate smoothly between bracketing references.
            // 2. When shifting between overlapping references just past the hysteresis threshold (35m..120m delta),
            //    blend smoothly across the narrow transition corridor so corrected chainage never jumps discontinuously.
            var appliedOffsetMm = calibration.offsetMillimetres
            var isInterpolated = false

            if (!isManualOverrideActive) {
                val activeSideForBlend = extractCarriagewaySide(activeLaneOrDirection)
                val selectedHasExactLane = activeSideForBlend != null &&
                    extractCarriagewaySide(calibration.laneOrDirection) == activeSideForBlend
                val coveringAnchors = validRouteAnchors.filter {
                    (!selectedHasExactLane || isLaneCompatible(it.calibration.laneOrDirection, activeLaneOrDirection)) &&
                        isCalibrationEligibleForOriginalChainage(
                            calibration = it.calibration,
                            originalChainageMillimetres = rawChainageMillimetres,
                            distanceAlongAlignmentMetres = effectiveDist,
                            routeData = routeData,
                            targetAlignment = targetAlign,
                            effectiveAnchorDist = it.effectiveAnchorDist,
                            isDecreasingAlignment = decreasing
                        )
                }.sortedBy { it.effectiveAnchorDist }
                if (coveringAnchors.size >= 2) {
                    val leftRef = coveringAnchors.lastOrNull { it.effectiveAnchorDist <= effectiveDist }
                    val rightRef = coveringAnchors.firstOrNull { it.effectiveAnchorDist >= effectiveDist }
                    if (leftRef != null && rightRef != null && leftRef.calibration.id != rightRef.calibration.id &&
                        leftRef.calibration.offsetMillimetres != rightRef.calibration.offsetMillimetres &&
                        isConsistentCalibrationTransition(leftRef.calibration, leftRef.effectiveAnchorDist, rightRef.calibration, rightRef.effectiveAnchorDist)
                    ) {
                        if (enableValidatedOverlapInterpolation) {
                            appliedOffsetMm = computeValidatedInterpolatedOffsetMillimetres(
                                calA = leftRef.calibration,
                                anchorDistA = leftRef.effectiveAnchorDist,
                                calB = rightRef.calibration,
                                anchorDistB = rightRef.effectiveAnchorDist,
                                currentDistanceAlongMetres = effectiveDist
                            )
                            isInterpolated = true
                        } else {
                            // Symmetric C0-continuous narrow transition corridor around the overlap midpoint:
                            // smoothly ramps from leftRef offset to rightRef offset across ±80 m of the midpoint
                            // so switching active reference from leftRef -> rightRef never produces a sudden jump.
                            val distFromLeft = abs(effectiveDist - leftRef.effectiveAnchorDist)
                            val distFromRight = abs(effectiveDist - rightRef.effectiveAnchorDist)
                            val signedDelta = distFromLeft - distFromRight
                            if (abs(signedDelta) < TRANSITION_CORRIDOR_MAX_DELTA_METRES) {
                                val blendT = ((signedDelta + TRANSITION_CORRIDOR_MAX_DELTA_METRES) /
                                    (2.0 * TRANSITION_CORRIDOR_MAX_DELTA_METRES)).coerceIn(0.0, 1.0)
                                appliedOffsetMm = ((1.0 - blendT) * leftRef.calibration.offsetMillimetres +
                                    blendT * rightRef.calibration.offsetMillimetres).roundToLong()
                                isInterpolated = true
                            }
                        }
                    }
                }
            }

            val appliedOffsetM = Chainage.millimetresToRoundedMetres(appliedOffsetMm)
            val correctedMillimetres = rawChainageMillimetres + appliedOffsetMm
            val correctedMetres = Chainage.millimetresToRoundedMetres(correctedMillimetres)
            val corrected = Chainage(correctedMetres)

            val isApproachingNext = !isShifted && nextEntry != null && (
                remainingM <= APPROACHING_NEXT_RANGE_THRESHOLD_METRES ||
                    (nextDistToBoundaryM != null && nextDistToBoundaryM <= APPROACHING_NEXT_RANGE_THRESHOLD_METRES)
                )

            val resolvedDynamicStatus = when {
                isShifted -> CalibrationDynamicStatus.NEXT_RANGE_ACTIVE
                isApproachingNext -> CalibrationDynamicStatus.APPROACHING_NEXT_RANGE
                else -> CalibrationDynamicStatus.WITHIN_RANGE
            }

            val modePrefix = if (isManualOverrideActive) "[MANUAL] ${calibration.displayCode}" else calibration.displayCode
            val rangeLimitLabel = String.format(Locale.US, "%,d m", calibration.coverageRadiusMetres.roundToLong())
            val signedAppliedLabel = Chainage.formatOffsetMetresStandard(appliedOffsetMm)
            val statusMsg = when (resolvedDynamicStatus) {
                CalibrationDynamicStatus.NEXT_RANGE_ACTIVE ->
                    "$modePrefix Next range active ($signedAppliedLabel · ${distFromAnchor.roundToLong()} m / $rangeLimitLabel)"
                CalibrationDynamicStatus.APPROACHING_NEXT_RANGE ->
                    "$modePrefix Active ($signedAppliedLabel · ${remainingM.roundToLong()} m left · Next ${nextEntry?.calibration?.displayCode})"
                else ->
                    "$modePrefix Calibrated $signedAppliedLabel (${distFromAnchor.roundToLong()} m / $rangeLimitLabel)"
            }

            KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE,
                outputChainage = corrected,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = appliedOffsetM,
                appliedOffsetMillimetres = appliedOffsetMm,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = statusMsg,
                outputChainageMillimetres = correctedMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = progress,
                dynamicStatus = resolvedDynamicStatus,
                remainingCoverageMetres = remainingM,
                nextAvailableCalibration = nextEntry?.calibration,
                distanceToNextRangeMetres = nextDistToBoundaryM,
                isShiftedToNextRange = isShifted,
                isInterpolatedTransition = isInterpolated,
                effectiveAnchorDistanceMetres = effectiveAnchorDist
            )
        } else {
            val rangeKm = String.format(Locale.US, "%.1f", calibration.coverageRadiusMetres / 1000.0)
            val isApproachingUpcoming = nextEntry != null &&
                nextDistToBoundaryM != null &&
                nextDistToBoundaryM > 0.0 &&
                nextDistToBoundaryM <= APPROACHING_NEXT_RANGE_THRESHOLD_METRES
            val resolvedDynamicStatus = if (isApproachingUpcoming) {
                CalibrationDynamicStatus.APPROACHING_NEXT_RANGE
            } else {
                CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE
            }
            val statusMsg = when {
                nextEntry != null && nextDistToBoundaryM != null ->
                    "Outside verified $rangeKm km range (${distFromAnchor.roundToLong()} m) — using original KMZ · Next ${nextEntry.calibration.displayCode} in ${nextDistToBoundaryM.roundToLong()} m"
                else ->
                    "Outside verified $rangeKm km calibration range (${distFromAnchor.roundToLong()} m) — using original KMZ (add new verified reference)"
            }
            KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                appliedOffsetMillimetres = 0L,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = statusMsg,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = progress,
                dynamicStatus = resolvedDynamicStatus,
                remainingCoverageMetres = 0.0,
                nextAvailableCalibration = nextEntry?.calibration,
                distanceToNextRangeMetres = nextDistToBoundaryM,
                isShiftedToNextRange = false,
                isInterpolatedTransition = false,
                effectiveAnchorDistanceMetres = effectiveAnchorDist
            )
        }
    }

    /**
     * Single centralized authoritative entry point for applying Smart Chainage Correction Calibration
     * to any [ChainageMatchResult] across ViewModel, Camera, Photos, Videos, Survey, Mini-Maps,
     * Widgets, and Foreground Services.
     *
     * Priority order strictly enforced:
     * 1. Valid Chainage Correction Calibration (mandatory first priority within coverage).
     * 2. Existing KML/KMZ chainage (fallback outside valid calibration coverage).
     * 3. Existing default chainage (final fallback when KMZ unavailable).
     */
    fun applyCalibrationToMatchResult(
        kmzMatch: ChainageMatchResult,
        routeData: RouteData,
        calibrations: Map<String, KmzManualCalibration>,
        previousActiveCalibrationId: String? = null,
        selectionMode: CalibrationSelectionMode = CalibrationSelectionMode.AUTOMATIC,
        manualSelectedCalibrationId: String? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        isTravelDecreasingAlongAlignment: Boolean = false
    ): ChainageMatchResult {
        val rawKmzChainage = kmzMatch.rawUncorrectedChainage ?: kmzMatch.chainage
        if (kmzMatch.confidence == MatchConfidence.NO_MATCH || rawKmzChainage == null) {
            return kmzMatch
        }

        // Never claim calibrated precision on an unanchored unreliable fix (e.g., first fix > 35m GPS accuracy)
        if (kmzMatch.isUncertain && kmzMatch.lastReliableChainage == null && kmzMatch.gpsAccuracy > 35.0f) {
            return kmzMatch.copy(
                chainage = rawKmzChainage,
                rawUncorrectedChainage = rawKmzChainage,
                source = ChainageSource.KMZ,
                manualCalibrationOffsetMetres = 0L
            )
        }

        val rawMm = kmzMatch.effectiveRawPreciseMillimetres
            ?: kmzMatch.preciseChainageMillimetres?.takeIf {
                abs(it - rawKmzChainage.totalMillimetres) <= 1_000L
            }
            ?: rawKmzChainage.totalMillimetres

        val calEval = evaluateAndApply(
            rawChainage = rawKmzChainage,
            distanceAlongAlignmentMetres = kmzMatch.distanceAlongAlignmentMetres,
            routeData = routeData,
            calibrations = calibrations,
            matchedAlignmentId = kmzMatch.matchedAlignmentId,
            matchedAlignmentName = kmzMatch.matchedAlignmentName,
            rawChainageMillimetres = rawMm,
            previousActiveCalibrationId = previousActiveCalibrationId,
            selectionMode = selectionMode,
            manualSelectedCalibrationId = manualSelectedCalibrationId,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId,
            isTravelDecreasingAlongAlignment = isTravelDecreasingAlongAlignment,
            gpsAccuracyMetres = kmzMatch.gpsAccuracy
        )

        // When crossing the ±2,500 m calibration coverage boundary on the same alignment,
        // allow seamless transition back to original KMZ chainage without holding the calibrated anchor.
        val isBoundaryTransition = calEval.status == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE &&
            (calEval.distanceFromAnchorMetres ?: Double.MAX_VALUE) <= 6_000.0 &&
            kmzMatch.offsetMetres <= ChainageMatcher.DEFAULT_MAX_MATCH_OFFSET_METRES &&
            kmzMatch.gpsAccuracy <= 25.0f

        val effectiveMatch = if (isBoundaryTransition && kmzMatch.isUncertain) {
            kmzMatch.copy(
                isUncertain = false,
                confidence = if (kmzMatch.offsetMetres <= ChainageMatcher.DEFAULT_HIGH_CONFIDENCE_OFFSET_METRES &&
                    kmzMatch.gpsAccuracy <= ChainageMatcher.DEFAULT_MAX_GPS_ACCURACY_METRES
                ) {
                    MatchConfidence.HIGH
                } else {
                    MatchConfidence.MEDIUM
                }
            )
        } else {
            kmzMatch
        }

        return if (calEval.isCalibratedOutputActive && calEval.calibration != null) {
            effectiveMatch.copy(
                chainage = calEval.outputChainage,
                source = ChainageSource.CUSTOM_CORRECTION,
                rawUncorrectedChainage = rawKmzChainage,
                rawPreciseChainageMillimetres = rawMm,
                correctionPointInfo = calEval.statusMessage,
                statusMessage = calEval.statusMessage,
                manualCalibrationAnchorMetres = calEval.calibration.manualReferenceMetres,
                manualCalibrationOffsetMetres = calEval.appliedOffsetMetres,
                calibrationReferenceMillimetres = calEval.calibration.manualReferenceMillimetres,
                calibrationOffsetMillimetres = calEval.appliedOffsetMillimetres,
                calibrationCode = calEval.calibration.displayCode,
                calibrationValidationStatus = calEval.status.name,
                calibrationValidationReason = calEval.statusMessage,
                calibrationAttemptedOffsetMetres = calEval.calibration.offsetMetres,
                distanceFromCalibrationAnchorMetres = calEval.distanceFromAnchorMetres,
                preciseChainageMillimetres = calEval.outputChainageMillimetres
            )
        } else {
            effectiveMatch.copy(
                chainage = rawKmzChainage,
                source = ChainageSource.KMZ,
                rawUncorrectedChainage = rawKmzChainage,
                rawPreciseChainageMillimetres = rawMm,
                correctionPointInfo = calEval.statusMessage.takeIf { calEval.status != KmzCalibrationCoverageStatus.NOT_CALIBRATED },
                statusMessage = if (calEval.status == KmzCalibrationCoverageStatus.NOT_CALIBRATED) {
                    effectiveMatch.statusMessage
                } else {
                    calEval.statusMessage
                },
                manualCalibrationAnchorMetres = calEval.calibration?.manualReferenceMetres,
                manualCalibrationOffsetMetres = 0L,
                calibrationReferenceMillimetres = null,
                calibrationOffsetMillimetres = 0L,
                calibrationCode = null,
                calibrationValidationStatus = calEval.status.name,
                calibrationValidationReason = calEval.statusMessage,
                calibrationAttemptedOffsetMetres = calEval.calibration?.offsetMetres,
                distanceFromCalibrationAnchorMetres = calEval.distanceFromAnchorMetres,
                preciseChainageMillimetres = calEval.outputChainageMillimetres
            )
        }
    }

    /**
     * Resolves the complete synchronized Smart Calibration navigation summary
     * (active, previous, next, upcoming references, progress fraction, remaining coverage, dynamic status)
     * for Camera Mini-Map, Survey Mini-Map, Alignment Track, Calibration Dialog, and Quick Calibration Switch.
     *
     * Safely preserves [lastValidSummary] on transient GPS loss without fabricating offsets.
     */
    fun resolveCalibrationNavigationSummary(
        routeData: RouteData?,
        calibrations: Map<String, KmzManualCalibration>,
        matchResult: ChainageMatchResult?,
        selectionMode: CalibrationSelectionMode = CalibrationSelectionMode.AUTOMATIC,
        manualSelectedCalibrationId: String? = null,
        previousActiveCalibrationId: String? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        isTravelDecreasing: Boolean = false,
        gpsAccuracyMetres: Float? = null,
        lastValidSummary: SmartCalibrationNavSummary? = null
    ): SmartCalibrationNavSummary {
        if (routeData == null) {
            return SmartCalibrationNavSummary(
                selectionMode = selectionMode,
                manualSelectedCalibrationId = manualSelectedCalibrationId,
                currentChainageFormatted = matchResult?.effectivePreciseMillimetres?.let { Chainage.formatStandardFromMillimetres(it) } ?: "--+---",
                originalChainageFormatted = matchResult?.effectiveRawPreciseMillimetres?.let { Chainage.formatStandardFromMillimetres(it) } ?: "--+---",
                dynamicStatus = CalibrationDynamicStatus.WAITING_FOR_GPS,
                gpsAccuracyMetres = gpsAccuracyMetres ?: matchResult?.gpsAccuracy?.takeIf { it > 0f && it.isFinite() },
                isGpsTemporarilyLostPreserved = matchResult?.isGpsStaleOrUnavailable == true
            )
        }

        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchResult?.matchedAlignmentId?.takeIf { it.isNotBlank() },
            alignmentName = matchResult?.matchedAlignmentName?.takeIf { it.isNotBlank() }
        )
        val effectiveAlignId = targetAlign?.id ?: routeData.id
        val routeCals = listCalibrationsForRoute(calibrations, routeData.id, effectiveAlignId)
            .filter {
                isProjectCompatible(it, activeProjectId) &&
                    isLaneEligibleForAlignment(it, targetAlign, activeLaneOrDirection)
            }
            .sortedBy { resolveEffectiveAnchorDistanceAlongMetres(it, routeData, targetAlign) }

        val gpsUnavailable = matchResult?.isGpsStaleOrUnavailable == true
        val rawCh = matchResult?.rawUncorrectedChainage ?: matchResult?.chainage
        val rawChMm = matchResult?.effectiveRawPreciseMillimetres ?: rawCh?.totalMillimetres
        val rawDist = if (!gpsUnavailable) {
            matchResult?.distanceAlongAlignmentMetres
                ?.takeIf { matchResult.confidence != MatchConfidence.NO_MATCH && it.isFinite() }
        } else null
        val currentDist = if (!gpsUnavailable) {
            resolveConsistentDistanceAlongAlignment(
                routeData = routeData,
                targetAlignment = targetAlign,
                originalChainageMillimetres = rawChMm,
                candidateDistanceAlongMetres = rawDist
            )
        } else null
        val effectiveGpsAcc = gpsAccuracyMetres?.takeIf { it > 0f && it.isFinite() }
            ?: matchResult?.gpsAccuracy?.takeIf { it > 0f && it.isFinite() }

        // Preserve last valid calibrated state safely during temporary GPS signal loss on the same route
        val isTransientGpsLoss = (gpsUnavailable || currentDist == null || rawCh == null) &&
            lastValidSummary != null &&
            lastValidSummary.activeCalibration != null &&
            lastValidSummary.activeCalibration.routeId == routeData.id &&
            routeCals.any { it.id == lastValidSummary.activeCalibration.id && it.isEnabled }
        if (isTransientGpsLoss && lastValidSummary != null) {
            return lastValidSummary.copy(
                allRouteCalibrations = routeCals,
                selectionMode = selectionMode,
                manualSelectedCalibrationId = manualSelectedCalibrationId,
                dynamicStatus = CalibrationDynamicStatus.WAITING_FOR_GPS,
                coverageStatus = KmzCalibrationCoverageStatus.GPS_UNAVAILABLE,
                activeStatusBanner = CalibrationDynamicStatus.WAITING_FOR_GPS.label,
                gpsAccuracyMetres = effectiveGpsAcc,
                isGpsTemporarilyLostPreserved = true
            )
        }

        val eval = if (!gpsUnavailable && rawCh != null && rawChMm != null && currentDist != null) {
            evaluateAndApply(
                rawChainage = rawCh,
                distanceAlongAlignmentMetres = currentDist,
                routeData = routeData,
                calibrations = calibrations,
                matchedAlignmentId = effectiveAlignId,
                matchedAlignmentName = targetAlign?.name.orEmpty(),
                rawChainageMillimetres = rawChMm,
                previousActiveCalibrationId = previousActiveCalibrationId,
                selectionMode = selectionMode,
                manualSelectedCalibrationId = manualSelectedCalibrationId,
                activeLaneOrDirection = activeLaneOrDirection,
                activeProjectId = activeProjectId,
                isTravelDecreasingAlongAlignment = isTravelDecreasing,
                gpsAccuracyMetres = effectiveGpsAcc ?: 3.5f
            )
        } else null

        val activeCal = eval?.calibration?.takeIf { eval.isCalibratedOutputActive }

        val ordered = if (isTravelDecreasing) routeCals.reversed() else routeCals
        val activeIdx = activeCal?.let { a -> ordered.indexOfFirst { it.id == a.id } } ?: -1

        val prevCal: KmzManualCalibration?
        val nextCal: KmzManualCalibration?
        val upcomingCal: KmzManualCalibration?

        if (activeIdx >= 0) {
            prevCal = ordered.getOrNull(activeIdx - 1)
            nextCal = eval?.nextAvailableCalibration ?: ordered.getOrNull(activeIdx + 1)
            upcomingCal = nextCal
        } else if (currentDist != null && ordered.isNotEmpty()) {
            val ahead = ordered.filter {
                val aDist = resolveEffectiveAnchorDistanceAlongMetres(it, routeData, targetAlign)
                if (isTravelDecreasing) aDist < currentDist else aDist > currentDist
            }
            val behind = ordered.filter {
                val aDist = resolveEffectiveAnchorDistanceAlongMetres(it, routeData, targetAlign)
                if (isTravelDecreasing) aDist >= currentDist else aDist <= currentDist
            }
            prevCal = behind.lastOrNull()
            nextCal = eval?.nextAvailableCalibration ?: ahead.firstOrNull()
            upcomingCal = nextCal
        } else {
            prevCal = null
            nextCal = ordered.firstOrNull()
            upcomingCal = nextCal
        }

        val isActive = eval?.isCalibratedOutputActive == true

        val resolvedDynamicStatus = eval?.dynamicStatus ?: when {
            gpsUnavailable || currentDist == null || rawCh == null -> CalibrationDynamicStatus.WAITING_FOR_GPS
            routeCals.isEmpty() -> CalibrationDynamicStatus.MATCHED
            else -> CalibrationDynamicStatus.WAITING_FOR_GPS
        }

        val banner = when {
            gpsUnavailable -> CalibrationDynamicStatus.WAITING_FOR_GPS.label
            isActive && selectionMode == CalibrationSelectionMode.MANUAL -> "MANUAL CALIBRATION ACTIVE"
            resolvedDynamicStatus == CalibrationDynamicStatus.NEXT_RANGE_ACTIVE -> CalibrationDynamicStatus.NEXT_RANGE_ACTIVE.label
            resolvedDynamicStatus == CalibrationDynamicStatus.APPROACHING_NEXT_RANGE && isActive ->
                CalibrationDynamicStatus.APPROACHING_NEXT_RANGE.label
            isActive -> "CALIBRATION ACTIVE"
            eval?.status == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE -> CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE.label
            routeCals.isNotEmpty() -> "CALIBRATION READY"
            else -> "NO CALIBRATION"
        }

        val currentOutMm = eval?.outputChainageMillimetres ?: matchResult?.effectivePreciseMillimetres
        val rawOutMm = eval?.rawKmzChainageMillimetres ?: rawChMm

        return SmartCalibrationNavSummary(
            activeCalibration = activeCal,
            previousCalibration = prevCal,
            nextCalibration = nextCal,
            upcomingCalibration = upcomingCal,
            allRouteCalibrations = routeCals,
            selectionMode = selectionMode,
            manualSelectedCalibrationId = manualSelectedCalibrationId,
            coverageProgressFraction = eval?.coverageProgressFraction ?: 0.5f,
            isSmartCalibrationActive = isActive,
            currentChainageFormatted = currentOutMm?.let { Chainage.formatStandardFromMillimetres(it) } ?: "--+---",
            activeStatusBanner = banner,
            isReusedFromKmlKmz = activeCal?.sourceOrigin == CalibrationSourceOrigin.KML_KMZ_EMBEDDED,
            distanceFromActiveAnchorMetres = eval?.distanceFromAnchorMetres,
            coverageStatus = eval?.status ?: if (routeCals.isEmpty() && !gpsUnavailable) {
                KmzCalibrationCoverageStatus.NOT_CALIBRATED
            } else {
                KmzCalibrationCoverageStatus.GPS_UNAVAILABLE
            },
            dynamicStatus = resolvedDynamicStatus,
            remainingCoverageMetres = eval?.remainingCoverageMetres,
            distanceToNextRangeMetres = eval?.distanceToNextRangeMetres,
            originalChainageFormatted = rawOutMm?.let { Chainage.formatStandardFromMillimetres(it) } ?: "--+---",
            gpsAccuracyMetres = effectiveGpsAcc,
            isGpsTemporarilyLostPreserved = gpsUnavailable
        )
    }

    /**
     * Evaluates the Smart Calibration Suggestion Engine for the current GPS fix and alignment match.
     */
    fun evaluateCalibrationSuggestion(
        routeData: RouteData?,
        matchResult: ChainageMatchResult,
        gpsPoint: GeoPoint?,
        gpsAccuracyMetres: Float,
        calibrations: Map<String, KmzManualCalibration> = emptyMap(),
        stableSampleCount: Int = DEFAULT_REQUIRED_STABLE_SAMPLES,
        requiredStableSamples: Int = DEFAULT_REQUIRED_STABLE_SAMPLES
    ): KmzCalibrationSuggestion {
        val rawChainage = matchResult.rawUncorrectedChainage ?: matchResult.chainage
        val parallelOffset = matchResult.parallelCenterlineOffset ?: run {
            val signed = matchResult.signedLateralOffsetMetres
            val perp = matchResult.offsetMetres
            val zone = if (matchResult.confidence == MatchConfidence.NO_MATCH || gpsPoint == null) {
                CenterlineOffsetZone.OUTSIDE
            } else if (perp <= ParallelCenterlineOffset.ON_CENTERLINE_THRESHOLD_METRES) {
                CenterlineOffsetZone.ON_LINE
            } else if (signed >= 0.0) {
                CenterlineOffsetZone.LEFT
            } else {
                CenterlineOffsetZone.RIGHT
            }
            ParallelCenterlineOffset(
                zone = zone,
                perpendicularDistanceMetres = perp,
                signedLateralOffsetMetres = signed,
                localTangentBearingDegrees = matchResult.localTangentBearingDegrees,
                projectedPoint = matchResult.projectedPoint,
                gpsPoint = gpsPoint,
                matchedAlignmentId = matchResult.matchedAlignmentId,
                matchedAlignmentName = matchResult.matchedAlignmentName
            )
        }

        val targetAlign = routeData?.let {
            resolveEffectiveAlignment(
                routeData = it,
                alignmentId = matchResult.matchedAlignmentId.takeIf { id -> id.isNotBlank() },
                alignmentName = matchResult.matchedAlignmentName.takeIf { name -> name.isNotBlank() }
            )
        }
        val alignId = targetAlign?.id ?: matchResult.matchedAlignmentId
        val alignName = targetAlign?.name?.takeIf { it.isNotBlank() }
            ?: matchResult.matchedAlignmentName.ifBlank { routeData?.name.orEmpty() }

        val accText = if (gpsAccuracyMetres > 0f && gpsAccuracyMetres.isFinite()) {
            String.format(Locale.US, "GPS ±%.0f m", gpsAccuracyMetres)
        } else {
            "GPS --"
        }
        val offsetTelemetry = when (parallelOffset.zone) {
            CenterlineOffsetZone.LEFT -> String.format(Locale.US, "Left offset %.1f m (%s)", parallelOffset.perpendicularDistanceMetres, parallelOffset.formattedBadge)
            CenterlineOffsetZone.RIGHT -> String.format(Locale.US, "Right centerline offset %.1f m (%s)", parallelOffset.perpendicularDistanceMetres, parallelOffset.formattedBadge)
            CenterlineOffsetZone.ON_LINE -> "Near centerline (ON LINE)"
            CenterlineOffsetZone.OUTSIDE -> "Outside matching range (OUTSIDE)"
        }
        val telemetryLine = "$accText · $offsetTelemetry"

        if (routeData == null || gpsPoint == null || rawChainage == null ||
            matchResult.confidence == MatchConfidence.NO_MATCH ||
            parallelOffset.zone == CenterlineOffsetZone.OUTSIDE ||
            alignId.isBlank()
        ) {
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.ALIGNMENT_OR_GPS_UNAVAILABLE,
                originalKmzChainage = null,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "Waiting for valid GPS match on the selected KMZ/KML alignment."
            )
        }

        if (gpsAccuracyMetres <= 0f || !gpsAccuracyMetres.isFinite() ||
            gpsAccuracyMetres > MAX_SUGGESTION_GPS_ACCURACY_METRES
        ) {
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.WAIT_POOR_GPS_ACCURACY,
                originalKmzChainage = rawChainage,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "Do not suggest calibration until GPS accuracy improves (±5 m or better required)."
            )
        }

        val absLateralOffset = abs(parallelOffset.perpendicularDistanceMetres)
        if (absLateralOffset > MAX_SUGGESTION_LATERAL_OFFSET_METRES) {
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.RECHECK_EXCESSIVE_LATERAL_OFFSET,
                originalKmzChainage = rawChainage,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "Do not suggest calibration. Recheck centerline and carriageway matching (max 20 m lateral offset)."
            )
        }

        val startCh = routeData.startChainage?.metres ?: routeData.markers.minOfOrNull { it.chainage.metres }
        val endCh = routeData.endChainage?.metres ?: routeData.markers.maxOfOrNull { it.chainage.metres }
        val isExtrapolatedOut = matchResult.sourceKmzReferenceStatus.startsWith("Extrapolated", ignoreCase = true)
        val isOutOfChainageBounds = if (startCh != null && endCh != null) {
            val minCh = minOf(startCh, endCh)
            val maxCh = maxOf(startCh, endCh)
            rawChainage.metres !in minCh..maxCh
        } else false

        if (isExtrapolatedOut || isOutOfChainageBounds) {
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.OUT_OF_ALIGNMENT_RANGE,
                originalKmzChainage = rawChainage,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "Position is outside the alignment's valid chainage range."
            )
        }

        val existingOnAlign = listCalibrationsForRoute(calibrations, routeData.id, alignId)
            .filter { it.isEnabled }
        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val hasNearbyConflict = existingOnAlign.any { cal ->
            val fingerprintValid = cal.alignmentFingerprint.isBlank() || cal.alignmentFingerprint == currentFingerprint
            fingerprintValid && (
                abs(matchResult.distanceAlongAlignmentMetres - cal.anchorDistanceAlongMetres) <= CONFLICTING_REFERENCE_PROXIMITY_METRES ||
                    abs(rawChainage.metres - cal.originalKmzMetres) <= CONFLICTING_REFERENCE_PROXIMITY_METRES.roundToLong()
                )
        }
        if (hasNearbyConflict) {
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.CONFLICTING_REFERENCE_NEARBY,
                originalKmzChainage = rawChainage,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "A verified calibration reference already exists nearby on this alignment."
            )
        }

        if (matchResult.isUncertain || stableSampleCount < requiredStableSamples) {
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.WAIT_STABILIZING_SAMPLES,
                originalKmzChainage = rawChainage,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "Confirming stable GPS position ($stableSampleCount/$requiredStableSamples reliable samples)."
            )
        }

        return KmzCalibrationSuggestion(
            status = KmzCalibrationSuggestionStatus.ELIGIBLE_SUGGEST_CALIBRATION,
            originalKmzChainage = rawChainage,
            gpsAccuracyMetres = gpsAccuracyMetres,
            parallelOffset = parallelOffset,
            matchedAlignmentId = alignId,
            matchedAlignmentName = alignName,
            stableSampleCount = stableSampleCount,
            requiredStableSamples = requiredStableSamples,
            telemetryLine = telemetryLine,
            guidanceMessage = "Suggest entering a verified KM stone or known site chainage."
        )
    }

    /**
     * Resolves the alignment chainage min/max bounds taking into account that [calibration]
     * shifts chainages within its active coverage window along the alignment.
     */
    fun computeCalibratedRouteRange(
        routeData: RouteData,
        calibration: KmzManualCalibration?,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): Pair<Long, Long> {
        // Scope range directly to targetAlignment's mapped markers when available so multi-alignment
        // KMZ files never validate one alignment's chainage against another alignment's bounds.
        val alignMapped = if (targetAlignment != null && targetAlignment.points.size >= 2 && routeData.alignments.size > 1) {
            ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers).mappedMarkers
        } else {
            emptyList()
        }
        val rawMin = if (alignMapped.isNotEmpty()) {
            alignMapped.minOf { it.chainageMetres }
        } else {
            routeData.startChainage?.metres
                ?: routeData.markers.minOfOrNull { it.chainage.metres }
                ?: 0L
        }
        val rawMax = if (alignMapped.isNotEmpty()) {
            alignMapped.maxOf { it.chainageMetres }
        } else {
            routeData.endChainage?.metres
                ?: routeData.markers.maxOfOrNull { it.chainage.metres }
                ?: rawMin
        }
        val baseMin = minOf(rawMin, rawMax)
        val baseMax = maxOf(rawMin, rawMax)

        if (calibration == null || !calibration.isEnabled || !calibration.isVerified || calibration.routeId != routeData.id) {
            return baseMin to baseMax
        }
        if (targetAlignment != null &&
            calibration.alignmentId.isNotBlank() &&
            calibration.alignmentId != targetAlignIdOrRoute(targetAlignment, routeData)
        ) {
            return baseMin to baseMax
        }

        val calStartM = calibration.normalizedStartChainageMetres
        val calEndM = calibration.normalizedEndChainageMetres
        if (calEndM < baseMin || calStartM > baseMax) {
            return baseMin to baseMax
        }
        val overlapLow = maxOf(baseMin, calStartM)
        val overlapHigh = minOf(baseMax, calEndM)
        val calMin = overlapLow + calibration.offsetMetres
        val calMax = overlapHigh + calibration.offsetMetres

        return minOf(baseMin, calMin) to maxOf(baseMax, calMax)
    }

    /**
     * Inverse lookup for navigation: given a target calibrated chainage, returns
     * `(distanceAlongAlignmentMetres, originalKmzMetresAtThatPosition)`.
     */
    fun resolveAlignmentDistanceForCalibratedChainage(
        targetCalibratedMetres: Long,
        routeData: RouteData,
        calibration: KmzManualCalibration?,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData),
        preferredDistanceAlongMetres: Double? = null
    ): Pair<Double, Long> {
        val decreasing = isDecreasingAlignment(routeData, targetAlignment)
        if (calibration != null &&
            calibration.isEnabled &&
            calibration.isVerified &&
            calibration.routeId == routeData.id &&
            (targetAlignment == null || calibration.alignmentId.isBlank() ||
                calibration.alignmentId == targetAlignIdOrRoute(targetAlignment, routeData))
        ) {
            val candidateRaw = targetCalibratedMetres - calibration.offsetMetres
            val candidatePos = resolveAlignmentPositionForOriginalChainage(
                routeData = routeData,
                originalKmzMetres = candidateRaw,
                targetAlignment = targetAlignment,
                preferredDistanceAlongMetres = preferredDistanceAlongMetres
            )
            if (isCalibrationEligibleForOriginalChainage(
                    calibration = calibration,
                    originalChainageMillimetres = candidateRaw * Chainage.MILLIMETRES_PER_METRE,
                    distanceAlongAlignmentMetres = candidatePos.distanceAlongAlignmentMetres,
                    routeData = routeData,
                    targetAlignment = targetAlignment,
                    isDecreasingAlignment = decreasing
                )
            ) {
                return candidatePos.distanceAlongAlignmentMetres to candidateRaw
            }
        }

        val rawPos = resolveAlignmentPositionForOriginalChainage(
            routeData = routeData,
            originalKmzMetres = targetCalibratedMetres,
            targetAlignment = targetAlignment,
            preferredDistanceAlongMetres = preferredDistanceAlongMetres
        )
        return rawPos.distanceAlongAlignmentMetres to targetCalibratedMetres
    }

    /**
     * Structured chainage equation / discontinuity span detected between consecutive mapped markers.
     */
    data class SpanEquationInfo(
        val fromChainageMetres: Long,
        val toChainageMetres: Long,
        val fromDistanceAlongM: Double,
        val toDistanceAlongM: Double,
        val nominalDeltaMetres: Long,
        val physicalDistanceMetres: Double,
        val discrepancyMetres: Double,
        val isBackEquation: Boolean,
        val isAheadEquation: Boolean,
        val isInversion: Boolean
    ) {
        val summary: String
            get() {
                val fromStr = Chainage.fromMetres(fromChainageMetres).format()
                val toStr = Chainage.fromMetres(toChainageMetres).format()
                val kind = when {
                    isInversion -> "Direction inversion"
                    isBackEquation -> "Back equation"
                    isAheadEquation -> "Ahead equation"
                    else -> "Chainage equation"
                }
                return "$kind $fromStr → $toStr (Δ ${nominalDeltaMetres}m vs geom ${physicalDistanceMetres.roundToLong()}m)"
            }
    }

    /**
     * Detects real chainage equations (back/ahead/discontinuity/inversion) lying strictly between
     * [startDistAlongM] and [endDistAlongM] along [cached]. Never double-applies offsets or masks
     * equations behind percentage thresholds.
     */
    fun detectSpanEquations(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        startDistAlongM: Double,
        endDistAlongM: Double,
        minDiscrepancyMetres: Double = 15.0
    ): List<SpanEquationInfo> {
        val mapped = cached.mappedMarkers
        if (mapped.size < 2) return emptyList()
        val lo = minOf(startDistAlongM, endDistAlongM)
        val hi = maxOf(startDistAlongM, endDistAlongM)
        val overallIncreasing = mapped.last().chainageMillimetres >= mapped.first().chainageMillimetres
        val results = mutableListOf<SpanEquationInfo>()
        for (i in 0 until mapped.size - 1) {
            val mA = mapped[i]
            val mB = mapped[i + 1]
            // Include marker spans that intersect [lo, hi]
            if (mB.distanceAlongAlignmentM < lo || mA.distanceAlongAlignmentM > hi) continue
            val geomSpanM = (mB.distanceAlongAlignmentM - mA.distanceAlongAlignmentM).coerceAtLeast(0.0)
            val signedChDeltaM = (mB.chainageMetres - mA.chainageMetres)
            val absChDeltaM = abs(signedChDeltaM)
            val isInversion = (overallIncreasing && signedChDeltaM < -1L) || (!overallIncreasing && signedChDeltaM > 1L)
            val discrepancy = abs(geomSpanM - absChDeltaM.toDouble())
            if (discrepancy >= minDiscrepancyMetres || isInversion) {
                val isBack = !isInversion && geomSpanM > absChDeltaM.toDouble() + minDiscrepancyMetres
                val isAhead = !isInversion && absChDeltaM.toDouble() > geomSpanM + minDiscrepancyMetres
                results.add(
                    SpanEquationInfo(
                        fromChainageMetres = mA.chainageMetres,
                        toChainageMetres = mB.chainageMetres,
                        fromDistanceAlongM = mA.distanceAlongAlignmentM,
                        toDistanceAlongM = mB.distanceAlongAlignmentM,
                        nominalDeltaMetres = absChDeltaM,
                        physicalDistanceMetres = geomSpanM,
                        discrepancyMetres = discrepancy,
                        isBackEquation = isBack,
                        isAheadEquation = isAhead,
                        isInversion = isInversion
                    )
                )
            }
        }
        return results
    }

    private fun targetAlignIdOrRoute(alignment: RouteAlignment, routeData: RouteData): String =
        alignment.id.takeIf { it.isNotBlank() } ?: routeData.id

    fun interpolateOriginalMetresAtDistance(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        distAlongM: Double
    ): Long {
        val mapped = cached.mappedMarkers
        if (mapped.isEmpty()) return 0L
        if (mapped.size == 1) {
            val single = mapped[0]
            val sign = if (cached.direction == "DECREASING") -1 else 1
            return (single.chainageMetres + sign * (distAlongM - single.distanceAlongAlignmentM)).roundToLong()
        }
        val first = mapped.first()
        val last = mapped.last()
        val sign = if (first.chainageMetres <= last.chainageMetres) 1 else -1
        if (distAlongM <= first.distanceAlongAlignmentM) {
            return (first.chainageMetres + sign * (distAlongM - first.distanceAlongAlignmentM)).roundToLong()
        }
        if (distAlongM >= last.distanceAlongAlignmentM) {
            return (last.chainageMetres + sign * (distAlongM - last.distanceAlongAlignmentM)).roundToLong()
        }
        for (i in 0 until mapped.size - 1) {
            val mA = mapped[i]
            val mB = mapped[i + 1]
            if (distAlongM in mA.distanceAlongAlignmentM..mB.distanceAlongAlignmentM) {
                val span = mB.distanceAlongAlignmentM - mA.distanceAlongAlignmentM
                val frac = if (span > 0.01) ((distAlongM - mA.distanceAlongAlignmentM) / span).coerceIn(0.0, 1.0) else 0.0
                return (mA.chainageMetres + frac * (mB.chainageMetres - mA.chainageMetres)).roundToLong()
            }
        }
        return last.chainageMetres
    }

    /**
     * Generates a compact 500 m interval Before/After Chainage comparison list using ONLY real
     * alignment geometry and verified calibration data (plus an optional unsaved preview calibration).
     *
     * Guarantees:
     * - Entries at every 500 m across the selected scope (±2.5 KM active range, Custom range, or Full Alignment).
     * - Exact verified reference chainage(s) always included even if not on a 500 m multiple.
     * - Single live row closest to [currentOriginalKmzMetres] highlighted as the current vehicle row.
     * - Zero fabricated/sample values and zero double-applied offsets.
     */
    fun generateBeforeAfterComparisonRows(
        routeData: RouteData?,
        targetAlignment: RouteAlignment?,
        calibrations: Map<String, KmzManualCalibration>,
        activeCalibration: KmzManualCalibration? = null,
        previewCalibration: KmzManualCalibration? = null,
        scope: com.example.model.CalibrationComparisonScope = com.example.model.CalibrationComparisonScope.ACTIVE_RANGE,
        customStartMetres: Long? = null,
        customEndMetres: Long? = null,
        currentOriginalKmzMetres: Long? = null,
        currentDistanceAlongMetres: Double? = null,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        intervalMetres: Long = 500L,
        matchedAlignmentId: String? = null,
        geometryAlignmentOverride: RouteAlignment? = null,
        isGpsUnavailableOrStale: Boolean = false
    ): List<com.example.model.ChainageComparisonRow> {
        if (routeData == null) return emptyList()
        if (isGpsUnavailableOrStale &&
            scope == com.example.model.CalibrationComparisonScope.ACTIVE_RANGE &&
            previewCalibration == null
        ) {
            return emptyList()
        }
        val nominalAlign = targetAlignment?.takeIf { !it.id.endsWith(MARKER_CORRIDOR_SUFFIX) }
            ?: resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = targetAlignment?.id?.removeSuffix(MARKER_CORRIDOR_SUFFIX)
                    ?: matchedAlignmentId?.takeIf {
                        it.isNotBlank() && !it.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)
                    }
            )
        val focusChainageHintM = previewCalibration?.originalKmzMetres
            ?: currentOriginalKmzMetres
            ?: activeCalibration?.originalKmzMetres
            ?: customStartMetres
        val geomAlign = geometryAlignmentOverride ?: resolveGeometryAlignmentForLivePosition(
            routeData = routeData,
            nominalAlignment = nominalAlign,
            targetOriginalChainageMetres = focusChainageHintM,
            matchedAlignmentId = matchedAlignmentId
        )
        val cached = if (geomAlign != null && geomAlign.points.size >= 2) {
            ChainageMatcher.getOrCreateCachedGeometry(geomAlign, routeData.markers)
        } else null
        if (cached == null || cached.totalLengthM <= 1.0) return emptyList()

        val decreasing = isDecreasingAlignment(routeData, geomAlign)
        val effectiveAlignId = nominalAlign?.id?.takeIf { it.isNotBlank() } ?: routeData.id
        val effectiveAlignName = nominalAlign?.name.orEmpty()

        // Merge preview calibration (if user is previewing a new reference before applying) cleanly into an eval copy
        val evalMap = if (previewCalibration != null) {
            calibrations.toMutableMap().apply {
                put(recordStorageKey(previewCalibration), previewCalibration)
            }.toMap()
        } else {
            calibrations
        }

        val startChOfAlign = interpolateOriginalMetresAtDistance(cached, 0.0)
        val endChOfAlign = interpolateOriginalMetresAtDistance(cached, cached.totalLengthM)
        val minAlignCh = minOf(startChOfAlign, endChOfAlign)
        val maxAlignCh = maxOf(startChOfAlign, endChOfAlign)
        val currentOrigMm = currentOriginalKmzMetres?.times(Chainage.MILLIMETRES_PER_METRE)
        val effectiveCurrentDist = resolveConsistentDistanceAlongAlignment(
            routeData = routeData,
            targetAlignment = geomAlign,
            originalChainageMillimetres = currentOrigMm,
            candidateDistanceAlongMetres = currentDistanceAlongMetres
        )

        // Resolve the authoritative calibration for ACTIVE_RANGE so stale/out-of-range calibrations
        // never pin the table to old chainage segments (e.g. 163+500..166+000 while vehicle is at 132+242).
        val focusCal: KmzManualCalibration? = when {
            previewCalibration != null -> previewCalibration
            currentOrigMm != null -> {
                val activeEligible = activeCalibration?.takeIf { cal ->
                    evaluateCalibrationEligibility(
                        calibration = cal,
                        routeData = routeData,
                        activeAlignmentId = effectiveAlignId,
                        activeAlignmentName = effectiveAlignName,
                        originalChainageMillimetres = currentOrigMm,
                        distanceAlongAlignmentMetres = effectiveCurrentDist,
                        activeLaneOrDirection = activeLaneOrDirection,
                        activeProjectId = activeProjectId
                    ).isEligible
                }
                activeEligible ?: findCalibrationForMatch(
                    calibrations = evalMap,
                    routeData = routeData,
                    matchedAlignmentId = effectiveAlignId,
                    matchedAlignmentName = effectiveAlignName,
                    currentDistanceAlongMetres = effectiveCurrentDist,
                    activeLaneOrDirection = activeLaneOrDirection,
                    activeProjectId = activeProjectId,
                    rawChainageMillimetres = currentOrigMm
                ).first?.takeIf { cal ->
                    evaluateCalibrationEligibility(
                        calibration = cal,
                        routeData = routeData,
                        activeAlignmentId = effectiveAlignId,
                        activeAlignmentName = effectiveAlignName,
                        originalChainageMillimetres = currentOrigMm,
                        distanceAlongAlignmentMetres = effectiveCurrentDist,
                        activeLaneOrDirection = activeLaneOrDirection,
                        activeProjectId = activeProjectId
                    ).isEligible
                }
            }
            else -> activeCalibration
        }

        fun resolveCurrentLocationFallbackSpan(): Pair<Long, Long> {
            val radiusM = COVERAGE_RADIUS_METRES.roundToLong()
            if (currentOriginalKmzMetres != null &&
                currentOriginalKmzMetres in (minAlignCh - radiusM)..(maxAlignCh + radiusM)
            ) {
                val lo = (currentOriginalKmzMetres - radiusM).coerceIn(minAlignCh, maxAlignCh)
                val hi = (currentOriginalKmzMetres + radiusM).coerceIn(minAlignCh, maxAlignCh)
                if (hi >= lo) return lo to hi
            }
            if (effectiveCurrentDist != null && effectiveCurrentDist.isFinite()) {
                val wStart = (effectiveCurrentDist - COVERAGE_RADIUS_METRES).coerceIn(0.0, cached.totalLengthM)
                val wEnd = (effectiveCurrentDist + COVERAGE_RADIUS_METRES).coerceIn(0.0, cached.totalLengthM)
                val chA = interpolateOriginalMetresAtDistance(cached, wStart)
                val chB = interpolateOriginalMetresAtDistance(cached, wEnd)
                return minOf(chA, chB) to maxOf(chA, chB)
            }
            val fallbackEnd = minOf(cached.totalLengthM, COVERAGE_RADIUS_METRES * 2.0)
            val chA = interpolateOriginalMetresAtDistance(cached, 0.0)
            val chB = interpolateOriginalMetresAtDistance(cached, fallbackEnd)
            return minOf(chA, chB) to maxOf(chA, chB)
        }

        val (spanLowCh, spanHighCh) = when (scope) {
            com.example.model.CalibrationComparisonScope.CUSTOM_RANGE -> {
                val lo = (customStartMetres ?: minAlignCh).coerceIn(minAlignCh, maxAlignCh)
                val hi = (customEndMetres ?: maxAlignCh).coerceIn(minAlignCh, maxAlignCh)
                minOf(lo, hi) to maxOf(lo, hi)
            }
            com.example.model.CalibrationComparisonScope.FULL_ALIGNMENT -> {
                minAlignCh to maxAlignCh
            }
            com.example.model.CalibrationComparisonScope.ACTIVE_RANGE -> {
                if (focusCal != null) {
                    val calLow = focusCal.normalizedStartChainageMetres
                    val calHigh = focusCal.normalizedEndChainageMetres
                    if (calLow <= maxAlignCh && calHigh >= minAlignCh) {
                        maxOf(calLow, minAlignCh) to minOf(calHigh, maxAlignCh)
                    } else {
                        resolveCurrentLocationFallbackSpan()
                    }
                } else {
                    resolveCurrentLocationFallbackSpan()
                }
            }
        }

        val step = intervalMetres.coerceAtLeast(100L)
        val rawStations = sortedSetOf<Long>()

        // Add exact span boundary if needed and every 500 m multiple inside [spanLowCh, spanHighCh]
        val firstMultiple = if (spanLowCh % step == 0L) spanLowCh else ((spanLowCh / step) + 1L) * step
        var ch = firstMultiple
        var guard = 0
        while (ch <= spanHighCh && guard < 4_000) {
            rawStations.add(ch)
            ch += step
            guard++
        }
        // Always include exact endpoints of active/custom range if span is narrow and has no 500 m multiple
        if (rawStations.isEmpty()) {
            rawStations.add(spanLowCh)
            if (spanHighCh != spanLowCh) rawStations.add(spanHighCh)
        }

        // Always include exact verified reference point(s) inside this span even if not on a 500 m multiple
        val verifiedRefsInSpan = evalMap.values
            .filter { cal ->
                cal.isEnabled &&
                    cal.verificationStatus == CalibrationVerificationStatus.VERIFIED &&
                    cal.routeId == routeData.id &&
                    isLaneEligibleForAlignment(cal, nominalAlign, activeLaneOrDirection) &&
                    isProjectCompatible(cal, activeProjectId) &&
                    (cal.alignmentId.isBlank() || cal.alignmentId == effectiveAlignId || cal.alignmentId == routeData.id) &&
                    cal.originalKmzMetres in spanLowCh..spanHighCh
            }
        val refOriginalSet = verifiedRefsInSpan.map { it.originalKmzMetres }.toSet()
        verifiedRefsInSpan.forEach { rawStations.add(it.originalKmzMetres) }

        val orderedStations = if (decreasing) rawStations.descendingSet().toList() else rawStations.toList()
        if (orderedStations.isEmpty()) return emptyList()

        val draftRows = orderedStations.map { origM ->
            val origMm = origM * Chainage.MILLIMETRES_PER_METRE
            val pos = resolveAlignmentPositionForOriginalChainageMillimetres(routeData, origMm, geomAlign)
            val eval = evaluateAndApply(
                rawChainage = Chainage(origM),
                distanceAlongAlignmentMetres = pos.distanceAlongAlignmentMetres,
                routeData = routeData,
                calibrations = evalMap,
                matchedAlignmentId = effectiveAlignId,
                matchedAlignmentName = effectiveAlignName,
                rawChainageMillimetres = origMm,
                activeLaneOrDirection = activeLaneOrDirection,
                activeProjectId = activeProjectId
            )
            val offMm = eval.outputChainageMillimetres - origMm
            com.example.model.ChainageComparisonRow(
                originalKmzMetres = origM,
                correctedMetres = eval.outputChainage.metres,
                offsetMetres = eval.appliedOffsetMetres,
                distanceAlongMetres = pos.distanceAlongAlignmentMetres,
                isVerifiedReference = origM in refOriginalSet,
                isCurrentVehicleRow = false,
                isCalibrated = eval.isCalibratedOutputActive,
                calibrationCode = eval.calibration?.displayCode?.takeIf { eval.isCalibratedOutputActive },
                originalKmzMillimetres = origMm,
                correctedMillimetres = eval.outputChainageMillimetres,
                offsetMillimetres = offMm
            )
        }

        // Highlight the single row closest to current live GPS chainage (within 500 m of span)
        val liveOrig = currentOriginalKmzMetres
        if (liveOrig == null) return draftRows

        var bestIdx = -1
        var bestDiff = Long.MAX_VALUE
        draftRows.forEachIndexed { idx, row ->
            val diff = abs(row.originalKmzMetres - liveOrig)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = idx
            }
        }
        return if (bestIdx >= 0 && bestDiff <= step) {
            draftRows.mapIndexed { idx, row ->
                if (idx == bestIdx) row.copy(isCurrentVehicleRow = true) else row
            }
        } else {
            draftRows
        }
    }

    /**
     * Generates every 1 KM stone and subtle 500 m intermediate marker along the actual loaded
     * highway centreline, strictly computed from alignment geometry, route direction, and chainages.
     *
     * Avoids duplicates and visually classifies stones as PASSED, CURRENT, or UPCOMING relative to
     * [currentDistanceAlongMetres] and travel direction.
     */
    fun generateAlignmentStoneMarkers(
        routeData: RouteData?,
        targetAlignment: RouteAlignment?,
        calibrations: Map<String, KmzManualCalibration> = emptyMap(),
        currentDistanceAlongMetres: Double? = null,
        isTravelDecreasingAlongAlignment: Boolean = false,
        activeLaneOrDirection: String? = null,
        activeProjectId: String? = null,
        includeHalfKmMarkers: Boolean = true,
        focusOriginalChainageMetres: Long? = null,
        matchedAlignmentId: String? = null,
        geometryAlignmentOverride: RouteAlignment? = null
    ): List<com.example.model.AlignmentStoneMarker> {
        if (routeData == null) return emptyList()
        val nominalAlign = targetAlignment?.takeIf { !it.id.endsWith(MARKER_CORRIDOR_SUFFIX) }
            ?: resolveEffectiveAlignment(
                routeData = routeData,
                alignmentId = targetAlignment?.id?.removeSuffix(MARKER_CORRIDOR_SUFFIX)
                    ?: matchedAlignmentId?.takeIf {
                        it.isNotBlank() && !it.equals(MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)
                    }
            )
        val geomAlign = geometryAlignmentOverride ?: resolveGeometryAlignmentForLivePosition(
            routeData = routeData,
            nominalAlignment = nominalAlign,
            targetOriginalChainageMetres = focusOriginalChainageMetres,
            matchedAlignmentId = matchedAlignmentId
        )
        val cached = if (geomAlign != null && geomAlign.points.size >= 2) {
            ChainageMatcher.getOrCreateCachedGeometry(geomAlign, routeData.markers)
        } else null
        if (cached == null || cached.totalLengthM <= 1.0) return emptyList()

        val startCh = interpolateOriginalMetresAtDistance(cached, 0.0)
        val endCh = interpolateOriginalMetresAtDistance(cached, cached.totalLengthM)
        val minCh = minOf(startCh, endCh)
        val maxCh = maxOf(startCh, endCh)
        val step = if (includeHalfKmMarkers) 500L else 1000L
        val firstStation = if (minCh % step == 0L) minCh else ((minCh / step) + 1L) * step

        val effectiveAlignId = nominalAlign?.id?.takeIf { it.isNotBlank() } ?: routeData.id
        val effectiveAlignName = nominalAlign?.name.orEmpty()

        val rawList = mutableListOf<com.example.model.AlignmentStoneMarker>()
        val seenStations = HashSet<Long>()
        var ch = firstStation
        var guard = 0
        while (ch <= maxCh && guard < 4_000) {
            if (seenStations.add(ch)) {
                val isKm = (ch % 1000L == 0L)
                val pos = resolveAlignmentPositionForOriginalChainage(routeData, ch, geomAlign)
                val distAlong = pos.distanceAlongAlignmentMetres.coerceIn(0.0, cached.totalLengthM)
                val pt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, distAlong)

                val eval = if (calibrations.isNotEmpty()) {
                    evaluateAndApply(
                        rawChainage = Chainage(ch),
                        distanceAlongAlignmentMetres = distAlong,
                        routeData = routeData,
                        calibrations = calibrations,
                        matchedAlignmentId = effectiveAlignId,
                        matchedAlignmentName = effectiveAlignName,
                        activeLaneOrDirection = activeLaneOrDirection,
                        activeProjectId = activeProjectId
                    )
                } else null
                val displayChM = eval?.outputChainage?.metres ?: ch

                val state = if (currentDistanceAlongMetres == null || !currentDistanceAlongMetres.isFinite()) {
                    com.example.model.AlignmentStoneState.UPCOMING
                } else {
                    val delta = distAlong - currentDistanceAlongMetres
                    when {
                        isKm && abs(delta) <= 250.0 -> com.example.model.AlignmentStoneState.CURRENT
                        !isTravelDecreasingAlongAlignment && delta < 0.0 -> com.example.model.AlignmentStoneState.PASSED
                        isTravelDecreasingAlongAlignment && delta > 0.0 -> com.example.model.AlignmentStoneState.PASSED
                        else -> com.example.model.AlignmentStoneState.UPCOMING
                    }
                }

                rawList.add(
                    com.example.model.AlignmentStoneMarker(
                        chainageMetres = ch,
                        correctedChainageMetres = displayChM,
                        label = Chainage(displayChM).format(),
                        distanceAlongMetres = distAlong,
                        point = pt,
                        isKmStone = isKm,
                        state = state
                    )
                )
            }
            ch += step
            guard++
        }
        return rawList.sortedBy { it.distanceAlongMetres }
    }
}
