package com.example.geo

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
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Centralized Manual Reference Calibration Engine for KMZ/KML alignments.
 *
 * Core Rules:
 * 1. Offset = Manual Reference Chainage - Original KMZ/KML Chainage at the reference position.
 * 2. Corrected Chainage = Original KMZ/KML Chainage + Offset (applied once in fixed-point integer millimetres, never cumulatively).
 * 3. Offset applies ONLY within ±2,000 m along the selected road alignment from the reference anchor.
 * 4. Outside ±2,000 m, original KMZ/KML chainage is returned untouched with clear coverage status.
 * 5. Supports Smart Calibration Chainage List (add, edit with preserved history, delete individual record, duplicate prevention).
 * 6. Evaluates Smart Calibration Suggestions using GPS accuracy <= ±5 m and lateral centerline offset <= 20 m.
 */
object KmzCalibrationEngine {

    const val COVERAGE_RADIUS_METRES = KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
    const val COVERAGE_BOUNDARY_EPSILON_METRES = KmzManualCalibration.COVERAGE_BOUNDARY_EPSILON_METRES
    const val MAX_SUGGESTION_GPS_ACCURACY_METRES = 5.0f
    const val MAX_SUGGESTION_LATERAL_OFFSET_METRES = 20.0
    const val DEFAULT_REQUIRED_STABLE_SAMPLES = 2
    const val SAME_ANCHOR_MERGE_PROXIMITY_METRES = 25L
    const val CONFLICTING_REFERENCE_PROXIMITY_METRES = 250.0
    const val SAME_STRETCH_CONFLICT_PROXIMITY_METRES = 500.0
    const val EQUIDISTANT_CONFLICT_TOLERANCE_METRES = 100.0
    const val CONFLICT_OFFSET_DIFFERENCE_TOLERANCE_METRES = 2L
    const val BOUNDARY_APPROACH_THRESHOLD_METRES = 500.0

    private val STRICT_PLUS_REGEX = Regex(
        """^\s*(?:CH|CHAINAGE|KM|STA|STATION)?[:\s.\-]*(\d{1,5})\s*\+\s*(\d{1,3}(?:\.\d{1,2})?)\s*(?:m)?\s*$""",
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
        val parallelOffset: ParallelCenterlineOffset? = null
    )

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
            routeData.alignments.firstOrNull { it.id == alignmentId }?.let { return it }
        }
        if (!alignmentName.isNullOrBlank()) {
            routeData.alignments.firstOrNull { it.name == alignmentName }?.let { return it }
        }
        if (!routeData.selectedAlignmentId.isNullOrBlank()) {
            routeData.alignments.firstOrNull { it.id == routeData.selectedAlignmentId }?.let { return it }
        }
        return routeData.activeAlignment ?: routeData.alignments.firstOrNull()
    }

    private const val MAX_FINGERPRINT_CACHE_ENTRIES = 32
    private val alignmentFingerprintCache = ConcurrentHashMap<String, String>()

    fun clearFingerprintCache() {
        alignmentFingerprintCache.clear()
    }

    /**
     * Computes a stable SHA-256 fingerprint for an alignment's geometry and markers so
     * switching or modifying KMZ/KML files never silently applies an incompatible offset.
     */
    fun computeAlignmentFingerprint(
        routeData: RouteData,
        alignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): String {
        val firstRawM = routeData.markers.firstOrNull()
        val lastRawM = routeData.markers.lastOrNull()
        val firstPt = alignment?.points?.firstOrNull()
        val lastPt = alignment?.points?.lastOrNull()
        val memoKey = buildString {
            append(routeData.fileName.trim()).append('|')
            append(alignment?.id.orEmpty()).append('|')
            append(alignment?.name.orEmpty()).append('|')
            append(alignment?.direction.orEmpty()).append('|')
            append(alignment?.points?.size ?: 0).append('|')
            append(firstPt?.latitude).append(',').append(firstPt?.longitude).append('|')
            append(lastPt?.latitude).append(',').append(lastPt?.longitude).append('|')
            append(routeData.markers.size).append('|')
            append(firstRawM?.chainage?.metres).append('@').append(firstRawM?.point?.latitude).append(',').append(firstRawM?.point?.longitude).append('|')
            append(lastRawM?.chainage?.metres).append('@').append(lastRawM?.point?.latitude).append(',').append(lastRawM?.point?.longitude)
        }
        alignmentFingerprintCache[memoKey]?.let { return it }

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
        val fingerprint = digest.take(12).joinToString("") { "%02x".format(it) }
        if (alignmentFingerprintCache.size >= MAX_FINGERPRINT_CACHE_ENTRIES) {
            alignmentFingerprintCache.keys.firstOrNull()?.let { alignmentFingerprintCache.remove(it) }
        }
        alignmentFingerprintCache[memoKey] = fingerprint
        return fingerprint
    }

    fun parseManualReferenceChainage(rawInput: String?): Pair<Chainage?, String?> {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return null to "Enter a manual reference chainage (for example: 192+230)."
        }
        if (trimmed.startsWith("-")) {
            return null to "Negative chainage is not valid."
        }
        if (trimmed.contains("+")) {
            val m = STRICT_PLUS_REGEX.matchEntire(trimmed)
                ?: return null to "Invalid format. Use KM+MMM (for example: 192+230)."
            val km = m.groupValues[1].toLongOrNull()
                ?: return null to "Invalid kilometre value."
            val metresVal = m.groupValues[2].toDoubleOrNull()
                ?: return null to "Invalid metre value."
            if (metresVal < 0.0 || metresVal >= 1000.0) {
                return null to "Metres after '+' must be between 000 and 999."
            }
            return Chainage(km * 1000L + Math.round(metresVal)) to null
        }
        if (trimmed.contains("/")) {
            val m = STRICT_SLASH_REGEX.matchEntire(trimmed)
                ?: return null to "Invalid format. Use KM+MMM (for example: 192+230)."
            val parsed = Chainage.parse(trimmed)
            return if (parsed != null && parsed.metres >= 0L) {
                parsed to null
            } else {
                null to "Invalid chainage value."
            }
        }
        val dec = STRICT_DECIMAL_KM_REGEX.matchEntire(trimmed)
        if (dec != null) {
            val km = dec.groupValues[1].toLongOrNull() ?: return null to "Invalid chainage value."
            val m = dec.groupValues[2].padEnd(3, '0').take(3).toLongOrNull()
                ?: return null to "Invalid chainage value."
            return Chainage(km * 1000L + m) to null
        }
        val digits = STRICT_DIGITS_REGEX.matchEntire(trimmed)
        if (digits != null) {
            val raw = digits.groupValues[1]
            val value = raw.toLongOrNull() ?: return null to "Invalid chainage number."
            val metres = if (raw.length <= 3 && !raw.startsWith("0")) value * 1000L else value
            return Chainage(metres) to null
        }
        return null to "Invalid chainage format. Use KM+MMM (for example: 192+230)."
    }

    /**
     * Resolves exact cumulative distance along [targetAlignment] and interpolated coordinate for an
     * original KMZ/KML chainage value, supporting increasing, decreasing, and non-uniform markers.
     */
    fun resolveAlignmentPositionForOriginalChainage(
        routeData: RouteData,
        originalKmzMetres: Long,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): ResolvedAlignmentPosition {
        if (targetAlignment == null || targetAlignment.points.size < 2) {
            val nearest = routeData.markers.minByOrNull { abs(it.chainage.metres - originalKmzMetres) }
            return ResolvedAlignmentPosition(
                originalKmzMetres = originalKmzMetres,
                distanceAlongAlignmentMetres = 0.0,
                point = nearest?.point ?: routeData.bounds.center,
                alignmentId = targetAlignment?.id ?: routeData.id,
                alignmentName = targetAlignment?.name ?: routeData.name
            )
        }

        val cached = ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
        val mapped = cached.mappedMarkers
        val distAlongM: Double = when {
            mapped.isEmpty() -> 0.0
            mapped.size == 1 -> {
                val single = mapped[0]
                val sign = if (cached.direction == "DECREASING") -1.0 else 1.0
                (single.distanceAlongAlignmentM + sign * (originalKmzMetres - single.chainageMetres))
                    .coerceIn(0.0, cached.totalLengthM)
            }
            else -> {
                val first = mapped.first()
                val last = mapped.last()
                val isDecreasing = first.chainageMetres > last.chainageMetres
                var resolvedDist: Double? = null

                for (i in 0 until mapped.size - 1) {
                    val mA = mapped[i]
                    val mB = mapped[i + 1]
                    val minCh = minOf(mA.chainageMetres, mB.chainageMetres)
                    val maxCh = maxOf(mA.chainageMetres, mB.chainageMetres)
                    if (originalKmzMetres in minCh..maxCh) {
                        val chSpan = (mB.chainageMetres - mA.chainageMetres).toDouble()
                        val frac = if (abs(chSpan) > 0.01) {
                            ((originalKmzMetres - mA.chainageMetres).toDouble() / chSpan).coerceIn(0.0, 1.0)
                        } else 0.0
                        resolvedDist = mA.distanceAlongAlignmentM +
                            frac * (mB.distanceAlongAlignmentM - mA.distanceAlongAlignmentM)
                        break
                    }
                }

                if (resolvedDist != null) {
                    resolvedDist.coerceIn(0.0, cached.totalLengthM)
                } else {
                    val sign = if (isDecreasing) -1.0 else 1.0
                    val beforeStart = if (isDecreasing) {
                        originalKmzMetres > first.chainageMetres
                    } else {
                        originalKmzMetres < first.chainageMetres
                    }
                    if (beforeStart) {
                        (first.distanceAlongAlignmentM + sign * (originalKmzMetres - first.chainageMetres))
                            .coerceIn(0.0, cached.totalLengthM)
                    } else {
                        (last.distanceAlongAlignmentM + sign * (originalKmzMetres - last.chainageMetres))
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
            alignmentName = cached.alignmentName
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
        return ResolvedAlignmentPosition(
            originalKmzMetres = ch.metres,
            distanceAlongAlignmentMetres = match.distanceAlongAlignmentMetres,
            point = match.projectedPoint ?: gpsPoint,
            alignmentId = alignment.id,
            alignmentName = alignment.name,
            parallelOffset = match.parallelCenterlineOffset
        )
    }

    /**
     * Creates a manual reference calibration record bound to [routeData] and [alignment].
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
        isPrimary: Boolean = false,
        projectId: String = "",
        alignmentDirection: String = "",
        isValidated: Boolean = true
    ): KmzManualCalibration {
        val targetAlign = alignment ?: resolveEffectiveAlignment(routeData)
        val resolvedPos = if (anchorDistanceAlongMetres == null || anchorPoint == null) {
            resolveAlignmentPositionForOriginalChainage(routeData, originalKmzMetres, targetAlign)
        } else null
        val effectiveDist = anchorDistanceAlongMetres ?: resolvedPos?.distanceAlongAlignmentMetres ?: 0.0
        val effectivePt = anchorPoint ?: resolvedPos?.point
        val effectiveAlignId = targetAlign?.id?.takeIf { it.isNotBlank() } ?: routeData.id
        val effectiveAlignName = targetAlign?.name?.takeIf { it.isNotBlank() } ?: routeData.name
        val effectiveDirection = alignmentDirection.trim().ifEmpty { targetAlign?.direction?.trim().orEmpty() }
        val fingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val resolvedZone = centerlineOffsetZone ?: KmzManualCalibration.resolveZoneFromSignedOffset(signedLateralOffsetMetres)
        val recordId = idOverride?.takeIf { it.isNotBlank() }
            ?: KmzManualCalibration.buildCalibrationId(routeData.id, effectiveAlignId, originalKmzMetres)

        return KmzManualCalibration(
            id = recordId,
            routeId = routeData.id,
            routeFileName = routeData.fileName,
            alignmentId = effectiveAlignId,
            alignmentName = effectiveAlignName,
            alignmentFingerprint = fingerprint,
            originalKmzMetres = originalKmzMetres,
            manualReferenceMetres = manualReferenceMetres,
            anchorDistanceAlongMetres = effectiveDist,
            anchorLatitude = effectivePt?.latitude,
            anchorLongitude = effectivePt?.longitude,
            coverageRadiusMetres = COVERAGE_RADIUS_METRES,
            updatedAtMs = nowMs,
            createdAtMs = nowMs,
            gpsAccuracyAtCalibrationMetres = gpsAccuracyMetres.coerceAtLeast(0.1f),
            signedLateralOffsetMetres = signedLateralOffsetMetres,
            centerlineOffsetZone = resolvedZone,
            isPrimary = isPrimary,
            projectId = projectId.trim(),
            alignmentDirection = effectiveDirection,
            isValidated = isValidated
        )
    }

    /**
     * Edits an existing calibration reference:
     * - Updates manual reference chainage and/or GPS reference position (or original KMZ chainage).
     * - Recalculates correction offset automatically.
     * - Revalidates alignment matching, lateral offset, and GPS accuracy.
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
        projectId: String? = null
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

        val effectiveOriginalMetres = newOriginalKmzMetres
            ?: resolvedFromGps?.originalKmzMetres
            ?: existing.originalKmzMetres

        val resolvedPos = resolveAlignmentPositionForOriginalChainage(
            routeData = routeData,
            originalKmzMetres = effectiveOriginalMetres,
            targetAlignment = targetAlign
        )

        val effectiveDistAlong = resolvedFromGps?.distanceAlongAlignmentMetres
            ?.takeIf { newOriginalKmzMetres == null || abs(resolvedFromGps.originalKmzMetres - newOriginalKmzMetres) <= 5L }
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
        val effectiveDirection = targetAlign?.direction?.trim()?.takeIf { it.isNotBlank() }
            ?: existing.alignmentDirection
        val effectiveProjectId = projectId?.trim()?.takeIf { it.isNotBlank() } ?: existing.projectId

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
            routeFileName = routeData.fileName,
            alignmentId = targetAlign?.id?.takeIf { it.isNotBlank() } ?: existing.alignmentId,
            alignmentName = targetAlign?.name?.takeIf { it.isNotBlank() } ?: existing.alignmentName,
            alignmentFingerprint = fingerprint,
            originalKmzMetres = effectiveOriginalMetres,
            manualReferenceMetres = newManualReferenceMetres,
            anchorDistanceAlongMetres = effectiveDistAlong,
            anchorLatitude = effectiveAnchorLat,
            anchorLongitude = effectiveAnchorLng,
            gpsAccuracyAtCalibrationMetres = effectiveGpsAcc,
            signedLateralOffsetMetres = effectiveSignedLateral,
            centerlineOffsetZone = effectiveZone,
            updatedAtMs = nowMs,
            editHistory = existing.editHistory + historySnapshot,
            projectId = effectiveProjectId,
            alignmentDirection = effectiveDirection,
            isValidated = true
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
     * sorted by most recently updated or by chainage order.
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
     * Evaluates the display status (`Active`, `Inactive`, `Outside Coverage`, or `Invalid`)
     * for a record in the Smart Calibration Chainage List.
     */
    fun evaluateRecordStatus(
        calibration: KmzManualCalibration,
        routeData: RouteData?,
        activeAlignmentId: String? = null,
        currentDistanceAlongMetres: Double? = null,
        activeCalibrationId: String? = null,
        isCalibrationActive: Boolean = true,
        activeProjectId: String? = null,
        conflictingCalibrationIds: Set<String> = emptySet()
    ): KmzCalibrationRecordStatus {
        if (!calibration.isEnabled || !isCalibrationActive) return KmzCalibrationRecordStatus.INACTIVE
        if (!calibration.isValidated) return KmzCalibrationRecordStatus.INVALID
        if (!activeProjectId.isNullOrBlank() &&
            calibration.projectId.isNotBlank() &&
            calibration.projectId != activeProjectId
        ) {
            return KmzCalibrationRecordStatus.INACTIVE
        }
        if (routeData == null || calibration.routeId != routeData.id) {
            return KmzCalibrationRecordStatus.INACTIVE
        }

        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = calibration.alignmentId.takeIf { it.isNotBlank() },
            alignmentName = calibration.alignmentName.takeIf { it.isNotBlank() }
        ) ?: return KmzCalibrationRecordStatus.INVALID

        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        if (calibration.alignmentFingerprint.isNotBlank() &&
            calibration.alignmentFingerprint != currentFingerprint
        ) {
            return KmzCalibrationRecordStatus.INVALID
        }
        if (calibration.alignmentDirection.isNotBlank() &&
            targetAlign.direction.isNotBlank() &&
            !calibration.alignmentDirection.equals(targetAlign.direction, ignoreCase = true)
        ) {
            return KmzCalibrationRecordStatus.INVALID
        }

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

        val effectiveActiveAlignId = activeAlignmentId?.takeIf { it.isNotBlank() }
            ?: routeData.selectedAlignmentId?.takeIf { it.isNotBlank() }
            ?: routeData.activeAlignment?.id?.takeIf { it.isNotBlank() }
            ?: routeData.id

        val calAlignId = calibration.alignmentId.ifBlank { calibration.routeId }
        val isOnSelectedAlignment = calAlignId == effectiveActiveAlignId ||
            (routeData.alignments.size <= 1 && calAlignId == routeData.id)
        if (!isOnSelectedAlignment) {
            return KmzCalibrationRecordStatus.INACTIVE
        }

        if (calibration.id in conflictingCalibrationIds) {
            return KmzCalibrationRecordStatus.CONFLICT
        }

        if (currentDistanceAlongMetres != null && currentDistanceAlongMetres.isFinite()) {
            if (!calibration.isWithinCoverage(currentDistanceAlongMetres)) {
                return KmzCalibrationRecordStatus.OUTSIDE_COVERAGE
            }
            if (activeCalibrationId != null && activeCalibrationId != calibration.id) {
                return KmzCalibrationRecordStatus.INACTIVE
            }
            return KmzCalibrationRecordStatus.ACTIVE
        }

        return if (activeCalibrationId == null || activeCalibrationId == calibration.id) {
            KmzCalibrationRecordStatus.ACTIVE
        } else {
            KmzCalibrationRecordStatus.INACTIVE
        }
    }

    /**
     * Resolves the authoritative primary calibration reference among [candidates], honoring
     * [primaryCalibrationId] first and explicit [KmzManualCalibration.isPrimary] flag second.
     */
    fun resolveDesignatedPrimary(
        candidates: List<KmzManualCalibration>,
        primaryCalibrationId: String? = null
    ): KmzManualCalibration? {
        if (candidates.isEmpty()) return null
        if (!primaryCalibrationId.isNullOrBlank()) {
            candidates.firstOrNull { it.id == primaryCalibrationId }?.let { return it }
        }
        return candidates
            .filter { it.isPrimary }
            .maxWithOrNull(compareBy<KmzManualCalibration> { it.updatedAtMs }.thenBy { it.id })
    }

    /**
     * Detects irreconcilable overlapping calibrations among [coveringCandidates] (all valid, enabled,
     * covering the current alignment position).
     *
     * Rules:
     * - If an explicit [primaryCalibrationId] is in [coveringCandidates], that single selection resolves any conflict.
     * - If multiple distinct-offset records both claim `isPrimary == true`, flag conflict.
     * - If a single `isPrimary == true` record exists in [coveringCandidates], it wins cleanly.
     * - Otherwise (no primary designated in this coverage zone):
     *   - Two records with divergent offsets (`> 2 m`) anchored on the same local stretch (`<= 500 m`) conflict.
     *   - Two records with divergent offsets whose distances from [currentDistanceAlongMetres] are nearly
     *     equidistant (`<= 100 m` apart) conflict rather than guessing across a boundary tie.
     */
    private fun detectRawConflicts(
        coveringCandidates: List<KmzManualCalibration>,
        currentDistanceAlongMetres: Double?
    ): List<KmzManualCalibration> {
        if (coveringCandidates.size <= 1) return emptyList()
        val conflictIds = linkedSetOf<String>()
        for (i in coveringCandidates.indices) {
            for (j in i + 1 until coveringCandidates.size) {
                val a = coveringCandidates[i]
                val b = coveringCandidates[j]
                if (abs(a.offsetMetres - b.offsetMetres) <= CONFLICT_OFFSET_DIFFERENCE_TOLERANCE_METRES) {
                    continue
                }
                val anchorSep = abs(a.anchorDistanceAlongMetres - b.anchorDistanceAlongMetres)
                if (anchorSep <= SAME_STRETCH_CONFLICT_PROXIMITY_METRES) {
                    conflictIds.add(a.id)
                    conflictIds.add(b.id)
                }
            }
        }
        if (conflictIds.isNotEmpty()) {
            return coveringCandidates.filter { it.id in conflictIds }
        }

        if (currentDistanceAlongMetres != null && currentDistanceAlongMetres.isFinite()) {
            val byProximity = coveringCandidates.sortedWith(
                compareBy<KmzManualCalibration> { abs(currentDistanceAlongMetres - it.anchorDistanceAlongMetres) }
                    .thenByDescending { it.updatedAtMs }
            )
            val closest = byProximity.first()
            val closestDist = abs(currentDistanceAlongMetres - closest.anchorDistanceAlongMetres)
            val tiedConflicts = byProximity.drop(1).filter { other ->
                abs(other.offsetMetres - closest.offsetMetres) > CONFLICT_OFFSET_DIFFERENCE_TOLERANCE_METRES &&
                    abs(abs(currentDistanceAlongMetres - other.anchorDistanceAlongMetres) - closestDist) <= EQUIDISTANT_CONFLICT_TOLERANCE_METRES
            }
            if (tiedConflicts.isNotEmpty()) {
                return listOf(closest) + tiedConflicts
            }
        }
        return emptyList()
    }

    fun findConflictingCoveringCalibrations(
        coveringCandidates: List<KmzManualCalibration>,
        currentDistanceAlongMetres: Double? = null,
        primaryCalibrationId: String? = null
    ): List<KmzManualCalibration> {
        val rawConflicts = detectRawConflicts(coveringCandidates, currentDistanceAlongMetres)
        if (rawConflicts.isEmpty()) return emptyList()

        // Explicit user conflict resolution selection within the conflicting set resolves the overlap cleanly
        if (!primaryCalibrationId.isNullOrBlank() &&
            rawConflicts.any { it.id == primaryCalibrationId }
        ) {
            return emptyList()
        }

        val explicitResolved = rawConflicts.filter { it.isPrimary }
        if (explicitResolved.size == 1) {
            return emptyList()
        }

        return rawConflicts
    }

    data class CalibrationSelectionResult(
        val calibration: KmzManualCalibration?,
        val statusOverride: KmzCalibrationCoverageStatus?,
        val conflictingCalibrations: List<KmzManualCalibration> = emptyList()
    )

    fun findCalibrationSelectionForMatch(
        calibrations: Map<String, KmzManualCalibration>,
        routeData: RouteData?,
        matchedAlignmentId: String = "",
        matchedAlignmentName: String = "",
        currentDistanceAlongMetres: Double? = null,
        isCalibrationActive: Boolean = true,
        primaryCalibrationId: String? = null,
        activeProjectId: String? = null
    ): CalibrationSelectionResult {
        if (routeData == null || calibrations.isEmpty()) {
            return CalibrationSelectionResult(null, null)
        }

        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchedAlignmentId.takeIf { it.isNotBlank() },
            alignmentName = matchedAlignmentName.takeIf { it.isNotBlank() }
        )
        val effectiveAlignId = targetAlign?.id?.takeIf { it.isNotBlank() }
            ?: matchedAlignmentId.takeIf { it.isNotBlank() }
            ?: routeData.id
        val effectiveDirection = targetAlign?.direction?.trim().orEmpty()
        val cleanProjectId = activeProjectId?.trim().orEmpty()

        val candidates = calibrations.values.filter { cal ->
            val projectMatches = cleanProjectId.isEmpty() || cal.projectId.isBlank() || cal.projectId == cleanProjectId
            val alignMatches = cal.alignmentId == effectiveAlignId ||
                (matchedAlignmentName.isNotBlank() && cal.alignmentName == matchedAlignmentName) ||
                (routeData.alignments.size <= 1 && (cal.alignmentId == routeData.id || cal.alignmentId.isBlank()))
            cal.isEnabled && cal.isValidated && cal.routeId == routeData.id && projectMatches && alignMatches
        }.distinctBy { it.id }.ifEmpty {
            val exactKey = storageKey(routeData.id, effectiveAlignId)
            val fallback = calibrations[exactKey]?.takeIf { cal ->
                val projectMatches = cleanProjectId.isEmpty() || cal.projectId.isBlank() || cal.projectId == cleanProjectId
                cal.isEnabled && cal.isValidated && projectMatches
            }
            if (fallback != null) listOf(fallback) else emptyList()
        }

        if (candidates.isEmpty()) {
            return CalibrationSelectionResult(null, null)
        }

        if (!isCalibrationActive) {
            val inactiveRep = candidates.maxWithOrNull(compareBy<KmzManualCalibration> { it.updatedAtMs }.thenBy { it.id })
            return CalibrationSelectionResult(inactiveRep, KmzCalibrationCoverageStatus.MANUALLY_INACTIVE)
        }

        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val validCandidates = candidates.filter { cal ->
            val fingerprintOk = cal.alignmentFingerprint.isBlank() || cal.alignmentFingerprint == currentFingerprint
            val directionOk = effectiveDirection.isEmpty() ||
                cal.alignmentDirection.isBlank() ||
                cal.alignmentDirection.equals(effectiveDirection, ignoreCase = true)
            fingerprintOk && directionOk
        }

        if (validCandidates.isEmpty()) {
            val mismatchRep = candidates.maxWithOrNull(compareBy<KmzManualCalibration> { it.updatedAtMs }.thenBy { it.id })
            return CalibrationSelectionResult(mismatchRep, KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH)
        }

        if (currentDistanceAlongMetres != null && currentDistanceAlongMetres.isFinite()) {
            val withinCoverage = validCandidates.filter { it.isWithinCoverage(currentDistanceAlongMetres) }
            if (withinCoverage.isNotEmpty()) {
                val rawConflicts = detectRawConflicts(withinCoverage, currentDistanceAlongMetres)
                if (rawConflicts.isNotEmpty()) {
                    val resolvedConflict = if (!primaryCalibrationId.isNullOrBlank()) {
                        rawConflicts.firstOrNull { it.id == primaryCalibrationId }
                    } else {
                        rawConflicts.filter { it.isPrimary }.singleOrNull()
                    }
                    if (resolvedConflict != null) {
                        return CalibrationSelectionResult(resolvedConflict, null)
                    }
                    return CalibrationSelectionResult(
                        calibration = rawConflicts.first(),
                        statusOverride = KmzCalibrationCoverageStatus.CONFLICT_REQUIRES_VALIDATION,
                        conflictingCalibrations = rawConflicts
                    )
                }

                // Unified Calibration selection: choose the valid calibration covering this location
                // whose reference anchor is closest along the alignment, breaking ties by most recent timestamp.
                val chosen = withinCoverage.minWithOrNull(
                    compareBy<KmzManualCalibration> { abs(currentDistanceAlongMetres - it.anchorDistanceAlongMetres) }
                        .thenByDescending { it.updatedAtMs }
                        .thenBy { it.id }
                )
                return CalibrationSelectionResult(chosen, null)
            }

            // No valid calibration covers this location -> pick nearest reference so evaluateAndApply
            // reports OUTSIDE_2KM_RANGE cleanly and falls back to original KMZ/KML.
            val outsideRep = validCandidates.minWithOrNull(
                compareBy<KmzManualCalibration> { abs(currentDistanceAlongMetres - it.anchorDistanceAlongMetres) }
                    .thenByDescending { it.updatedAtMs }
                    .thenBy { it.id }
            )
            return CalibrationSelectionResult(outsideRep, null)
        }

        val selectedNoGps = validCandidates.maxWithOrNull(compareBy<KmzManualCalibration> { it.updatedAtMs }.thenBy { it.id })
        return CalibrationSelectionResult(selectedNoGps, null)
    }

    /**
     * Finds the best calibration matching the active route & matched alignment, validating project,
     * alignment identity, direction, and geometry fingerprint so switching KMZ/KML files or alignments
     * never leaks an unrelated offset.
     *
     * Priority & Coordination rules:
     * 1. Validated & active calibration covering the current GPS position always wins over KMZ/KML.
     * 2. If a designated/latest primary calibration does NOT cover the current position, another
     *    valid verified calibration covering the position automatically applies before KMZ/KML fallback.
     * 3. Irreconcilable overlapping conflicts at a position are detected and flagged for manual validation.
     */
    fun findCalibrationForMatch(
        calibrations: Map<String, KmzManualCalibration>,
        routeData: RouteData?,
        matchedAlignmentId: String = "",
        matchedAlignmentName: String = "",
        currentDistanceAlongMetres: Double? = null,
        isCalibrationActive: Boolean = true,
        primaryCalibrationId: String? = null,
        activeProjectId: String? = null
    ): Pair<KmzManualCalibration?, KmzCalibrationCoverageStatus?> {
        val selection = findCalibrationSelectionForMatch(
            calibrations = calibrations,
            routeData = routeData,
            matchedAlignmentId = matchedAlignmentId,
            matchedAlignmentName = matchedAlignmentName,
            currentDistanceAlongMetres = currentDistanceAlongMetres,
            isCalibrationActive = isCalibrationActive,
            primaryCalibrationId = primaryCalibrationId,
            activeProjectId = activeProjectId
        )
        return selection.calibration to selection.statusOverride
    }

    /**
     * Evaluates and applies the coordinated calibration to [rawChainage] at [distanceAlongAlignmentMetres]
     * using integer millimetre fixed-point representation.
     * Guarantees:
     * - Offset is applied ONCE: Corrected = Original + Offset.
     * - Offset applies ONLY within ±2,000 m along the selected road alignment.
     * - Outside all valid ±2,000 m coverages, returns [rawChainage] untouched with OUTSIDE_2KM_RANGE status.
     * - Conflicting overlapping records are flagged with CONFLICT_REQUIRES_VALIDATION without guessing or stacking.
     */
    fun evaluateAndApply(
        rawChainage: Chainage,
        distanceAlongAlignmentMetres: Double,
        routeData: RouteData,
        calibrations: Map<String, KmzManualCalibration>,
        matchedAlignmentId: String = "",
        matchedAlignmentName: String = "",
        rawChainageMillimetres: Long = rawChainage.totalMillimetres,
        isCalibrationActive: Boolean = true,
        primaryCalibrationId: String? = null,
        activeProjectId: String? = null
    ): KmzCalibrationApplicationResult {
        val selection = findCalibrationSelectionForMatch(
            calibrations = calibrations,
            routeData = routeData,
            matchedAlignmentId = matchedAlignmentId,
            matchedAlignmentName = matchedAlignmentName,
            currentDistanceAlongMetres = distanceAlongAlignmentMetres,
            isCalibrationActive = isCalibrationActive,
            primaryCalibrationId = primaryCalibrationId,
            activeProjectId = activeProjectId
        )
        val calibration = selection.calibration
        val statusOverride = selection.statusOverride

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
                rawKmzChainageMillimetres = rawChainageMillimetres
            )
        }

        if (statusOverride == KmzCalibrationCoverageStatus.MANUALLY_INACTIVE) {
            val distFromAnchor = if (distanceAlongAlignmentMetres.isFinite()) {
                abs(distanceAlongAlignmentMetres - calibration.anchorDistanceAlongMetres)
            } else null
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.MANUALLY_INACTIVE,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = KmzCalibrationCoverageStatus.MANUALLY_INACTIVE.detailLabel,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres
            )
        }

        if (statusOverride == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH) {
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = null,
                calibration = calibration,
                statusMessage = KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.detailLabel,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres
            )
        }

        if (statusOverride == KmzCalibrationCoverageStatus.CONFLICT_REQUIRES_VALIDATION) {
            val conflictIds = selection.conflictingCalibrations.map { it.id }
            val conflictLabels = selection.conflictingCalibrations.joinToString(" vs ") {
                "${it.manualReferenceChainage.format()} (${it.formattedOffset})"
            }
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.CONFLICT_REQUIRES_VALIDATION,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = if (distanceAlongAlignmentMetres.isFinite()) {
                    abs(distanceAlongAlignmentMetres - calibration.anchorDistanceAlongMetres)
                } else null,
                calibration = calibration,
                statusMessage = "Calibration conflict ($conflictLabels) — validate or select active reference",
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                conflictingCalibrationIds = conflictIds
            )
        }

        if (!distanceAlongAlignmentMetres.isFinite()) {
            return KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.GPS_UNAVAILABLE,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = null,
                calibration = calibration,
                statusMessage = KmzCalibrationCoverageStatus.GPS_UNAVAILABLE.detailLabel,
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres
            )
        }

        val distFromAnchor = abs(distanceAlongAlignmentMetres - calibration.anchorDistanceAlongMetres)
        val withinRange = calibration.isWithinCoverage(distanceAlongAlignmentMetres)

        return if (withinRange) {
            val correctedMillimetres = rawChainageMillimetres + calibration.offsetMillimetres
            val correctedMetres = rawChainage.metres + calibration.offsetMetres
            val corrected = Chainage(correctedMetres)
            val remainingMetres = (calibration.coverageRadiusMetres - distFromAnchor).coerceAtLeast(0.0)
            val directionSign = if (distanceAlongAlignmentMetres >= calibration.anchorDistanceAlongMetres) 1.0 else -1.0
            val boundaryProbeDist = calibration.anchorDistanceAlongMetres +
                directionSign * (calibration.coverageRadiusMetres + 100.0)
            val hasNextCoveringCalibration = calibrations.values.any { other ->
                other.id != calibration.id &&
                    other.isEnabled &&
                    other.isValidated &&
                    other.routeId == routeData.id &&
                    other.isWithinCoverage(boundaryProbeDist)
            }
            val approachingBoundary = remainingMetres <= BOUNDARY_APPROACH_THRESHOLD_METRES && !hasNextCoveringCalibration
            val radiusLong = calibration.coverageRadiusMetres.roundToLong()
            val nextRangeText = if (approachingBoundary) {
                val nextStart = Chainage((correctedMetres - radiusLong).coerceAtLeast(0L)).format()
                val nextEnd = Chainage(correctedMetres + radiusLong).format()
                "$nextStart ↔ $nextEnd"
            } else null
            val statusMsg = if (approachingBoundary) {
                "Calibrated ${calibration.formattedOffset} (${distFromAnchor.roundToLong()} m / 2,000 m • ${remainingMetres.roundToLong()} m remaining)"
            } else {
                "Calibrated ${calibration.formattedOffset} (${distFromAnchor.roundToLong()} m / 2,000 m)"
            }
            KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE,
                outputChainage = corrected,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = calibration.offsetMetres,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = statusMsg,
                outputChainageMillimetres = correctedMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                remainingCoverageMetres = remainingMetres,
                isApproachingCoverageBoundary = approachingBoundary,
                suggestedNextReferenceChainage = if (approachingBoundary) corrected else null,
                suggestedNextCoverageRangeText = nextRangeText
            )
        } else {
            KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = "Outside 2 km calibration range (${distFromAnchor.roundToLong()} m) — using original KMZ",
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                remainingCoverageMetres = 0.0
            )
        }
    }

    /**
     * Single centralized entry point for applying KMZ/KML manual reference calibration to any
     * [ChainageMatchResult] across ViewModel, Camera, Photos, Videos, Survey, Widgets, and Foreground Services.
     *
     * Strictly guarantees:
     * - Always reads [ChainageMatchResult.rawUncorrectedChainage] when present (never double-corrects).
     * - Never applies calibration to NO_MATCH or unanchored unreliable fixes (poor GPS with no prior reliable anchor).
     * - Applies offset once within ±2,000 m along the actual road alignment and reverts cleanly outside ±2,000 m.
     */
    fun applyCalibrationToMatchResult(
        kmzMatch: ChainageMatchResult,
        routeData: RouteData,
        calibrations: Map<String, KmzManualCalibration>,
        isCalibrationActive: Boolean = true,
        primaryCalibrationId: String? = null,
        activeProjectId: String? = null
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
                manualCalibrationOffsetMetres = 0L,
                calibrationConflictIds = emptyList()
            )
        }

        val rawMm = if (kmzMatch.source == ChainageSource.CUSTOM_CORRECTION && kmzMatch.rawUncorrectedChainage != null) {
            val prevPrecise = kmzMatch.preciseChainageMillimetres
            if (prevPrecise != null) {
                prevPrecise - ((kmzMatch.manualCalibrationOffsetMetres ?: 0L) * Chainage.MILLIMETRES_PER_METRE)
            } else {
                rawKmzChainage.totalMillimetres
            }
        } else {
            kmzMatch.preciseChainageMillimetres ?: rawKmzChainage.totalMillimetres
        }

        val calEval = evaluateAndApply(
            rawChainage = rawKmzChainage,
            distanceAlongAlignmentMetres = kmzMatch.distanceAlongAlignmentMetres,
            routeData = routeData,
            calibrations = calibrations,
            matchedAlignmentId = kmzMatch.matchedAlignmentId,
            matchedAlignmentName = kmzMatch.matchedAlignmentName,
            rawChainageMillimetres = rawMm,
            isCalibrationActive = isCalibrationActive,
            primaryCalibrationId = primaryCalibrationId,
            activeProjectId = activeProjectId
        )

        // When crossing the ±2,000 m calibration coverage boundary on the same alignment,
        // allow seamless transition back to original KMZ chainage without holding the calibrated anchor.
        val isBoundaryTransition = calEval.status == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE &&
            (calEval.distanceFromAnchorMetres ?: Double.MAX_VALUE) <= 5_000.0 &&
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
                correctionPointInfo = calEval.statusMessage,
                statusMessage = calEval.statusMessage,
                manualCalibrationAnchorMetres = calEval.calibration.manualReferenceMetres,
                manualCalibrationOffsetMetres = calEval.appliedOffsetMetres,
                calibrationValidationStatus = calEval.status.name,
                calibrationValidationReason = calEval.statusMessage,
                calibrationAttemptedOffsetMetres = calEval.calibration.offsetMetres,
                distanceFromCalibrationAnchorMetres = calEval.distanceFromAnchorMetres,
                preciseChainageMillimetres = calEval.outputChainageMillimetres,
                calibrationConflictIds = emptyList()
            )
        } else {
            effectiveMatch.copy(
                chainage = rawKmzChainage,
                source = ChainageSource.KMZ,
                rawUncorrectedChainage = rawKmzChainage,
                correctionPointInfo = calEval.statusMessage.takeIf { calEval.status != KmzCalibrationCoverageStatus.NOT_CALIBRATED },
                statusMessage = if (calEval.status == KmzCalibrationCoverageStatus.NOT_CALIBRATED) {
                    effectiveMatch.statusMessage
                } else {
                    calEval.statusMessage
                },
                manualCalibrationAnchorMetres = calEval.calibration?.manualReferenceMetres,
                manualCalibrationOffsetMetres = 0L,
                calibrationValidationStatus = calEval.status.name,
                calibrationValidationReason = calEval.statusMessage,
                calibrationAttemptedOffsetMetres = calEval.calibration?.offsetMetres,
                distanceFromCalibrationAnchorMetres = calEval.distanceFromAnchorMetres,
                preciseChainageMillimetres = calEval.outputChainageMillimetres,
                calibrationConflictIds = calEval.conflictingCalibrationIds
            )
        }
    }

    /**
     * Evaluates the Smart Calibration Suggestion Engine for the current GPS fix and alignment match.
     *
     * Suggestion conditions (ALL 7 must hold):
     * 1. GPS horizontal accuracy is ±5 m or better (<= 5.0 m).
     * 2. GPS position matches the correct KMZ/KML alignment.
     * 3. Absolute perpendicular centerline offset is no greater than 20 m (<= 20.0 m).
     * 4. Multiple reliable GPS samples confirm a stable position ([stableSampleCount] >= [requiredStableSamples]).
     * 5. The correct carriageway and alignment are identified.
     * 6. No conflicting reference exists nearby.
     * 7. The proposed reference position is within the alignment's valid chainage range.
     *
     * Note: The 20 m threshold is strictly a suggestion eligibility limit. Lateral offset is NEVER
     * added to or subtracted from chainage, and suggestions are NEVER auto-applied.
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

        // Condition 2 & 5: Valid route, GPS fix, and alignment match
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

        // Condition 1: GPS horizontal accuracy must be ±5 m or better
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

        // Condition 3: Absolute perpendicular centerline offset must be <= 20 m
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

        // Condition 7: Proposed reference position must be within the alignment's valid chainage range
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

        // Condition 6: Check if a conflicting reference already exists nearby on the same alignment
        val existingOnAlign = listCalibrationsForRoute(calibrations, routeData.id, alignId)
            .filter { it.isEnabled && it.isValidated }
        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val validExistingOnAlign = existingOnAlign.filter { cal ->
            cal.alignmentFingerprint.isBlank() || cal.alignmentFingerprint == currentFingerprint
        }

        // Check active covering calibration and remaining distance to its ±2,000 m boundary
        val coveringCal = if (matchResult.distanceAlongAlignmentMetres.isFinite()) {
            validExistingOnAlign
                .filter { it.isWithinCoverage(matchResult.distanceAlongAlignmentMetres) }
                .minWithOrNull(
                    compareBy<KmzManualCalibration> {
                        abs(matchResult.distanceAlongAlignmentMetres - it.anchorDistanceAlongMetres)
                    }.thenByDescending { it.updatedAtMs }
                )
        } else null

        val remainingCoverageMetres = coveringCal?.let { cal ->
            (cal.coverageRadiusMetres - abs(matchResult.distanceAlongAlignmentMetres - cal.anchorDistanceAlongMetres))
                .coerceAtLeast(0.0)
        }
        val hasNextCoveringCalibration = coveringCal?.let { cal ->
            val directionSign = if (matchResult.distanceAlongAlignmentMetres >= cal.anchorDistanceAlongMetres) 1.0 else -1.0
            val boundaryProbeDist = cal.anchorDistanceAlongMetres + directionSign * (cal.coverageRadiusMetres + 100.0)
            validExistingOnAlign.any { other ->
                other.id != cal.id && other.isWithinCoverage(boundaryProbeDist)
            }
        } ?: false
        val isApproachingBoundary = coveringCal != null &&
            remainingCoverageMetres != null &&
            remainingCoverageMetres <= BOUNDARY_APPROACH_THRESHOLD_METRES &&
            !hasNextCoveringCalibration

        val suggestedNextCoverageRangeText = if (coveringCal != null) {
            val projectedRefMetres = rawChainage.metres + coveringCal.offsetMetres
            val radiusLong = coveringCal.coverageRadiusMetres.roundToLong()
            val nextStart = Chainage((projectedRefMetres - radiusLong).coerceAtLeast(0L)).format()
            val nextEnd = Chainage(projectedRefMetres + radiusLong).format()
            "$nextStart ↔ $nextEnd"
        } else null

        val hasNearbyConflict = validExistingOnAlign.any { cal ->
            abs(matchResult.distanceAlongAlignmentMetres - cal.anchorDistanceAlongMetres) <= CONFLICTING_REFERENCE_PROXIMITY_METRES ||
                abs(rawChainage.metres - cal.originalKmzMetres) <= CONFLICTING_REFERENCE_PROXIMITY_METRES.roundToLong()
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
                guidanceMessage = "A verified calibration reference already exists nearby on this alignment.",
                remainingCoverageMetres = remainingCoverageMetres,
                activeCalibrationReferenceChainage = coveringCal?.manualReferenceChainage,
                activeCoverageRangeText = coveringCal?.formattedCoverageRange,
                suggestedNextCoverageRangeText = suggestedNextCoverageRangeText,
                isApproachingBoundary = false
            )
        }

        // Condition 4: Multiple reliable GPS samples confirm a stable position (no jump uncertainty)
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
                guidanceMessage = "Confirming stable GPS position ($stableSampleCount/$requiredStableSamples reliable samples).",
                remainingCoverageMetres = remainingCoverageMetres,
                activeCalibrationReferenceChainage = coveringCal?.manualReferenceChainage,
                activeCoverageRangeText = coveringCal?.formattedCoverageRange,
                suggestedNextCoverageRangeText = suggestedNextCoverageRangeText,
                isApproachingBoundary = isApproachingBoundary
            )
        }

        if (isApproachingBoundary && coveringCal != null && remainingCoverageMetres != null) {
            val remRounded = remainingCoverageMetres.roundToLong()
            return KmzCalibrationSuggestion(
                status = KmzCalibrationSuggestionStatus.APPROACHING_COVERAGE_BOUNDARY,
                originalKmzChainage = rawChainage,
                gpsAccuracyMetres = gpsAccuracyMetres,
                parallelOffset = parallelOffset,
                matchedAlignmentId = alignId,
                matchedAlignmentName = alignName,
                stableSampleCount = stableSampleCount,
                requiredStableSamples = requiredStableSamples,
                telemetryLine = telemetryLine,
                guidanceMessage = "Approaching end of ${coveringCal.manualReferenceChainage.format()} coverage (${remRounded} m remaining). Add next verified reference to extend coverage (${suggestedNextCoverageRangeText.orEmpty()}).",
                remainingCoverageMetres = remainingCoverageMetres,
                activeCalibrationReferenceChainage = coveringCal.manualReferenceChainage,
                activeCoverageRangeText = coveringCal.formattedCoverageRange,
                suggestedNextCoverageRangeText = suggestedNextCoverageRangeText,
                isApproachingBoundary = true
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
            guidanceMessage = "Suggest entering a verified KM stone or known site chainage.",
            remainingCoverageMetres = remainingCoverageMetres,
            activeCalibrationReferenceChainage = coveringCal?.manualReferenceChainage,
            activeCoverageRangeText = coveringCal?.formattedCoverageRange,
            suggestedNextCoverageRangeText = suggestedNextCoverageRangeText,
            isApproachingBoundary = false
        )
    }

    /**
     * Resolves the alignment chainage min/max bounds taking into account that [calibration]
     * only shifts chainages within ±2,000 m of its anchor along the alignment.
     */
    fun computeCalibratedRouteRange(
        routeData: RouteData,
        calibration: KmzManualCalibration?,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): Pair<Long, Long> {
        return computeCalibratedRouteRange(
            routeData = routeData,
            calibrations = listOfNotNull(calibration),
            targetAlignment = targetAlignment,
            isCalibrationActive = calibration != null
        )
    }

    /**
     * Multi-zone overload: expands route bounds across all valid, enabled calibrations matching
     * [routeData], [targetAlignment], and [activeProjectId].
     */
    fun computeCalibratedRouteRange(
        routeData: RouteData,
        calibrations: List<KmzManualCalibration>,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData),
        isCalibrationActive: Boolean = true,
        activeProjectId: String? = null
    ): Pair<Long, Long> {
        val rawMin = routeData.startChainage?.metres
            ?: routeData.markers.minOfOrNull { it.chainage.metres }
            ?: 0L
        val rawMax = routeData.endChainage?.metres
            ?: routeData.markers.maxOfOrNull { it.chainage.metres }
            ?: rawMin
        var minBound = minOf(rawMin, rawMax)
        var maxBound = maxOf(rawMin, rawMax)

        if (!isCalibrationActive || calibrations.isEmpty()) {
            return minBound to maxBound
        }

        val effectiveAlignId = targetAlignment?.let { targetAlignIdOrRoute(it, routeData) }
        val effectiveDirection = targetAlignment?.direction?.trim().orEmpty()
        val cleanProjectId = activeProjectId?.trim().orEmpty()
        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlignment)

        val eligible = calibrations.filter { cal ->
            cal.isEnabled &&
                cal.isValidated &&
                cal.routeId == routeData.id &&
                (cleanProjectId.isEmpty() || cal.projectId.isBlank() || cal.projectId == cleanProjectId) &&
                (effectiveAlignId == null || cal.alignmentId.isBlank() || cal.alignmentId == effectiveAlignId ||
                    (routeData.alignments.size <= 1 && cal.alignmentId == routeData.id)) &&
                (cal.alignmentFingerprint.isBlank() || cal.alignmentFingerprint == currentFingerprint) &&
                (effectiveDirection.isEmpty() || cal.alignmentDirection.isBlank() ||
                    cal.alignmentDirection.equals(effectiveDirection, ignoreCase = true))
        }.distinctBy { it.id }

        if (eligible.isEmpty()) {
            return minBound to maxBound
        }

        val cached = if (targetAlignment != null && targetAlignment.points.size >= 2) {
            ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
        } else null

        for (cal in eligible) {
            if (cached == null || cached.mappedMarkers.isEmpty()) {
                val calMinCandidate = cal.manualReferenceMetres - cal.coverageRadiusMetres.roundToLong()
                val calMaxCandidate = cal.manualReferenceMetres + cal.coverageRadiusMetres.roundToLong()
                minBound = minOf(minBound, calMinCandidate)
                maxBound = maxOf(maxBound, calMaxCandidate)
            } else {
                val anchorDist = cal.anchorDistanceAlongMetres
                val startCovDist = (anchorDist - cal.coverageRadiusMetres).coerceIn(0.0, cached.totalLengthM)
                val endCovDist = (anchorDist + cal.coverageRadiusMetres).coerceIn(0.0, cached.totalLengthM)
                val startRaw = interpolateOriginalMetresAtDistance(cached, startCovDist)
                val endRaw = interpolateOriginalMetresAtDistance(cached, endCovDist)
                val calMin = minOf(startRaw, endRaw) + cal.offsetMetres
                val calMax = maxOf(startRaw, endRaw) + cal.offsetMetres
                minBound = minOf(minBound, calMin)
                maxBound = maxOf(maxBound, calMax)
            }
        }
        return minBound to maxBound
    }

    /**
     * Inverse lookup for navigation: given a target calibrated chainage, returns
     * `(distanceAlongAlignmentMetres, originalKmzMetresAtThatPosition)`.
     */
    fun resolveAlignmentDistanceForCalibratedChainage(
        targetCalibratedMetres: Long,
        routeData: RouteData,
        calibration: KmzManualCalibration?,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): Pair<Double, Long> {
        return resolveAlignmentDistanceForCalibratedChainage(
            targetCalibratedMetres = targetCalibratedMetres,
            routeData = routeData,
            calibrations = listOfNotNull(calibration),
            targetAlignment = targetAlignment,
            isCalibrationActive = calibration != null,
            primaryCalibrationId = calibration?.id
        )
    }

    /**
     * Multi-zone inverse lookup for navigation across multiple verified calibration zones,
     * honoring primary priority first and falling back cleanly to original KMZ/KML outside coverage.
     */
    fun resolveAlignmentDistanceForCalibratedChainage(
        targetCalibratedMetres: Long,
        routeData: RouteData,
        calibrations: List<KmzManualCalibration>,
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData),
        isCalibrationActive: Boolean = true,
        primaryCalibrationId: String? = null,
        activeProjectId: String? = null
    ): Pair<Double, Long> {
        if (isCalibrationActive && calibrations.isNotEmpty()) {
            val effectiveAlignId = targetAlignment?.let { targetAlignIdOrRoute(it, routeData) }
            val effectiveDirection = targetAlignment?.direction?.trim().orEmpty()
            val cleanProjectId = activeProjectId?.trim().orEmpty()
            val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlignment)

            val eligible = calibrations.filter { cal ->
                cal.isEnabled &&
                    cal.isValidated &&
                    cal.routeId == routeData.id &&
                    (cleanProjectId.isEmpty() || cal.projectId.isBlank() || cal.projectId == cleanProjectId) &&
                    (effectiveAlignId == null || cal.alignmentId.isBlank() || cal.alignmentId == effectiveAlignId ||
                        (routeData.alignments.size <= 1 && cal.alignmentId == routeData.id)) &&
                    (cal.alignmentFingerprint.isBlank() || cal.alignmentFingerprint == currentFingerprint) &&
                    (effectiveDirection.isEmpty() || cal.alignmentDirection.isBlank() ||
                        cal.alignmentDirection.equals(effectiveDirection, ignoreCase = true))
            }.distinctBy { it.id }.sortedWith(
                compareByDescending<KmzManualCalibration> { it.id == primaryCalibrationId || it.isPrimary }
                    .thenByDescending { it.updatedAtMs }
            )

            for (cal in eligible) {
                val candidateRaw = targetCalibratedMetres - cal.offsetMetres
                val candidatePos = resolveAlignmentPositionForOriginalChainage(
                    routeData = routeData,
                    originalKmzMetres = candidateRaw,
                    targetAlignment = targetAlignment
                )
                if (cal.isWithinCoverage(candidatePos.distanceAlongAlignmentMetres)) {
                    return candidatePos.distanceAlongAlignmentMetres to candidateRaw
                }
            }
        }

        val rawPos = resolveAlignmentPositionForOriginalChainage(
            routeData = routeData,
            originalKmzMetres = targetCalibratedMetres,
            targetAlignment = targetAlignment
        )
        return rawPos.distanceAlongAlignmentMetres to targetCalibratedMetres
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
        var low = 0
        var high = mapped.size - 2
        var bracketIdx = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val mA = mapped[mid]
            val mB = mapped[mid + 1]
            when {
                distAlongM < mA.distanceAlongAlignmentM -> high = mid - 1
                distAlongM > mB.distanceAlongAlignmentM -> low = mid + 1
                else -> {
                    bracketIdx = mid
                    break
                }
            }
        }
        val mA = mapped[bracketIdx]
        val mB = mapped[bracketIdx + 1]
        val span = mB.distanceAlongAlignmentM - mA.distanceAlongAlignmentM
        val frac = if (span > 0.01) ((distAlongM - mA.distanceAlongAlignmentM) / span).coerceIn(0.0, 1.0) else 0.0
        return (mA.chainageMetres + frac * (mB.chainageMetres - mA.chainageMetres)).roundToLong()
    }
}
