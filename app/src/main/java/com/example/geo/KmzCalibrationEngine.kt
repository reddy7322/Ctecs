package com.example.geo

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
    const val IMPORTED_ANCHOR_MAX_OFFSET_METRES = 60.0
    const val MAX_SUGGESTION_GPS_ACCURACY_METRES = 5.0f
    const val MAX_SUGGESTION_LATERAL_OFFSET_METRES = 20.0
    const val DEFAULT_REQUIRED_STABLE_SAMPLES = 2
    const val SAME_ANCHOR_MERGE_PROXIMITY_METRES = 25L
    const val CONFLICTING_REFERENCE_PROXIMITY_METRES = 250.0

    private val CAL_CODE_REGEX = Regex("""^CAL-(\d+)$""", RegexOption.IGNORE_CASE)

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

    fun parseManualReferenceChainage(rawInput: String?): Pair<Chainage?, String?> {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return null to "Enter a manual reference chainage (for example: 170+000)."
        }
        if (trimmed.startsWith("-")) {
            return null to "Negative chainage is not valid."
        }
        if (trimmed.contains("+")) {
            val m = STRICT_PLUS_REGEX.matchEntire(trimmed)
                ?: return null to "Invalid format. Use KM+MMM (for example: 170+000)."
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
                ?: return null to "Invalid format. Use KM+MMM (for example: 170+000)."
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
        return null to "Invalid chainage format. Use KM+MMM (for example: 170+000)."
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
        existingCalibrations: Collection<KmzManualCalibration> = emptyList()
    ): KmzManualCalibration {
        val targetAlign = alignment ?: resolveEffectiveAlignment(routeData)
        val resolvedPos = if (anchorDistanceAlongMetres == null || anchorPoint == null) {
            resolveAlignmentPositionForOriginalChainage(routeData, originalKmzMetres, targetAlign)
        } else null
        val effectiveDist = anchorDistanceAlongMetres ?: resolvedPos?.distanceAlongAlignmentMetres ?: 0.0
        val effectivePt = anchorPoint ?: resolvedPos?.point
        val effectiveAlignId = targetAlign?.id?.takeIf { it.isNotBlank() } ?: routeData.id
        val effectiveAlignName = targetAlign?.name?.takeIf { it.isNotBlank() } ?: routeData.name
        val fingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        val resolvedZone = centerlineOffsetZone ?: KmzManualCalibration.resolveZoneFromSignedOffset(signedLateralOffsetMetres)
        val recordId = idOverride?.takeIf { it.isNotBlank() }
            ?: KmzManualCalibration.buildCalibrationId(routeData.id, effectiveAlignId, originalKmzMetres)
        val resolvedCode = calibrationCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: generateNextCalibrationCode(existingCalibrations)

        val defaultRadiusLong = COVERAGE_RADIUS_METRES.roundToLong()
        val effectiveStart = (startChainageMetresOverride ?: (manualReferenceMetres - defaultRadiusLong)).coerceAtLeast(0L)
        val effectiveEnd = (endChainageMetresOverride ?: (manualReferenceMetres + defaultRadiusLong)).coerceAtLeast(manualReferenceMetres)
        val effectiveBefore = if (startChainageMetresOverride != null) {
            (manualReferenceMetres - effectiveStart).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveAfter = if (endChainageMetresOverride != null) {
            (effectiveEnd - manualReferenceMetres).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveRadius = maxOf(effectiveBefore, effectiveAfter).coerceAtLeast(1.0)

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
            originalKmzMetres = originalKmzMetres,
            manualReferenceMetres = manualReferenceMetres,
            anchorDistanceAlongMetres = effectiveDist,
            anchorLatitude = effectivePt?.latitude,
            anchorLongitude = effectivePt?.longitude,
            coverageRadiusMetres = effectiveRadius,
            coverageBeforeMetres = effectiveBefore,
            coverageAfterMetres = effectiveAfter,
            startChainageMetres = effectiveStart,
            endChainageMetres = effectiveEnd,
            verificationStatus = verificationStatus,
            isManuallyAdjusted = isManuallyAdjusted || manuallyAdjustedFields.isNotEmpty(),
            manuallyAdjustedFields = manuallyAdjustedFields,
            appendedToKmlKmz = appendedToKmlKmz,
            sourceOrigin = sourceOrigin,
            updatedAtMs = nowMs,
            createdAtMs = nowMs,
            gpsAccuracyAtCalibrationMetres = gpsAccuracyMetres.coerceAtLeast(0.1f),
            signedLateralOffsetMetres = signedLateralOffsetMetres,
            centerlineOffsetZone = resolvedZone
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
        appendedToKmlKmz: Boolean? = null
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

        val defaultRadiusLong = COVERAGE_RADIUS_METRES.roundToLong()
        val effectiveStart = (newStartChainageMetres ?: (newManualReferenceMetres - defaultRadiusLong)).coerceAtLeast(0L)
        val effectiveEnd = (newEndChainageMetres ?: (newManualReferenceMetres + defaultRadiusLong)).coerceAtLeast(newManualReferenceMetres)
        val effectiveBefore = if (newStartChainageMetres != null) {
            (newManualReferenceMetres - effectiveStart).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveAfter = if (newEndChainageMetres != null) {
            (effectiveEnd - newManualReferenceMetres).coerceAtLeast(0L).toDouble()
        } else {
            COVERAGE_RADIUS_METRES
        }
        val effectiveRadius = maxOf(effectiveBefore, effectiveAfter).coerceAtLeast(1.0)
        val resolvedFields = manuallyAdjustedFields ?: existing.manuallyAdjustedFields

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
            manualReferenceMetres = newManualReferenceMetres,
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
        if (calibration.startChainageMetres >= calibration.endChainageMetres ||
            calibration.manualReferenceMetres !in calibration.startChainageMetres..calibration.endChainageMetres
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
        if (!isLaneCompatible(calibration.laneOrDirection, activeLaneOrDirection)) {
            return CalibrationValidationOutcome(
                isValid = false,
                requiresManualReview = false,
                reason = "Lane/direction mismatch (saved ${calibration.laneOrDirection}, active $activeLaneOrDirection)."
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
     * Evaluates the display status (`Active`, `Inactive`, `Outside Coverage`, or `Invalid`)
     * for a record in the Smart Calibration Chainage List.
     */
    fun evaluateRecordStatus(
        calibration: KmzManualCalibration,
        routeData: RouteData?,
        activeAlignmentId: String? = null,
        currentDistanceAlongMetres: Double? = null,
        activeCalibrationId: String? = null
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

        val currentFingerprint = computeAlignmentFingerprint(routeData, targetAlign)
        if (calibration.alignmentFingerprint.isNotBlank() &&
            calibration.alignmentFingerprint != currentFingerprint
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

        val decreasing = isDecreasingAlignment(routeData, targetAlign)
        if (currentDistanceAlongMetres != null && currentDistanceAlongMetres.isFinite()) {
            if (!calibration.isWithinCoverage(currentDistanceAlongMetres, decreasing)) {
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

    private fun isLaneCompatible(calLane: String, activeLaneOrDirection: String?): Boolean {
        val cleanCal = calLane.trim().uppercase(Locale.US)
        val cleanActive = activeLaneOrDirection?.trim()?.uppercase(Locale.US).orEmpty()
        if (cleanCal.isEmpty() || cleanCal == "BOTH" || cleanCal == "ALL" || cleanCal == "BHS") return true
        if (cleanActive.isEmpty() || cleanActive == "BOTH" || cleanActive == "ALL" || cleanActive == "BHS") return true
        return cleanCal == cleanActive
    }

    /**
     * Smart GPS Location-Based Calibration Selector:
     * - Supports AUTOMATIC (GPS-driven) and MANUAL (validated against current project & route) modes.
     * - Resolves overlapping 5 KM coverages using route geometry, verification status, lane/direction match,
     *   anchor proximity, and recency.
     * - Applies anti-drift switching hysteresis ([SWITCH_HYSTERESIS_METRES]) so GPS jitter near overlap
     *   boundaries never causes rapid oscillation.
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
        activeProjectId: String? = null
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

        // Manual Mode: validate selected calibration against current project, route, alignment, and fingerprint
        if (selectionMode == CalibrationSelectionMode.MANUAL && !manualSelectedCalibrationId.isNullOrBlank()) {
            val manualCal = calibrations.values.firstOrNull { it.id == manualSelectedCalibrationId }
            if (manualCal != null && manualCal.isEnabled && manualCal.routeId == routeData.id) {
                val alignMatches = manualCal.alignmentId == effectiveAlignId ||
                    (matchedAlignmentName.isNotBlank() && manualCal.alignmentName == matchedAlignmentName) ||
                    (routeData.alignments.size <= 1 && (manualCal.alignmentId == routeData.id || manualCal.alignmentId.isBlank()))
                val projectMatches = activeProjectId.isNullOrBlank() ||
                    manualCal.projectId.isBlank() ||
                    manualCal.projectId.equals(activeProjectId.trim(), ignoreCase = true)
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

        val candidates = calibrations.values.filter { cal ->
            cal.isEnabled &&
                cal.isVerified &&
                cal.routeId == routeData.id &&
                (activeProjectId.isNullOrBlank() || cal.projectId.isBlank() ||
                    cal.projectId.equals(activeProjectId.trim(), ignoreCase = true)) &&
                isLaneCompatible(cal.laneOrDirection, activeLaneOrDirection) &&
                (
                    cal.alignmentId == effectiveAlignId ||
                        (matchedAlignmentName.isNotBlank() && cal.alignmentName == matchedAlignmentName) ||
                        (routeData.alignments.size <= 1 && (cal.alignmentId == routeData.id || cal.alignmentId.isBlank()))
                    )
        }.distinctBy { it.id }

        val candidate = when {
            candidates.isEmpty() -> {
                val exactKey = storageKey(routeData.id, effectiveAlignId)
                calibrations[exactKey]?.takeIf { it.isEnabled && it.isVerified }
            }
            candidates.size == 1 -> candidates.first()
            currentDistanceAlongMetres != null && currentDistanceAlongMetres.isFinite() -> {
                val withinCoverage = candidates.filter { it.isWithinCoverage(currentDistanceAlongMetres, decreasing) }
                if (withinCoverage.isNotEmpty()) {
                    val best = withinCoverage.minWithOrNull(
                        compareBy<KmzManualCalibration> {
                            // Exact lane match scores ahead of generic "BOTH"
                            val hasExactLane = !activeLaneOrDirection.isNullOrBlank() &&
                                it.laneOrDirection.equals(activeLaneOrDirection.trim(), ignoreCase = true)
                            if (hasExactLane) 0 else 1
                        }.thenBy { abs(currentDistanceAlongMetres - it.anchorDistanceAlongMetres) }
                            .thenByDescending { it.updatedAtMs }
                            .thenBy { it.id }
                    )
                    // Anti-drift hysteresis: keep previously active calibration if still within coverage
                    // and the competing overlapping reference is not strictly closer by > SWITCH_HYSTERESIS_METRES.
                    val prevActive = previousActiveCalibrationId?.let { prevId ->
                        withinCoverage.firstOrNull { it.id == prevId }
                    }
                    if (prevActive != null && best != null && prevActive.id != best.id) {
                        val prevDist = abs(currentDistanceAlongMetres - prevActive.anchorDistanceAlongMetres)
                        val bestDist = abs(currentDistanceAlongMetres - best.anchorDistanceAlongMetres)
                        val prevExactLane = !activeLaneOrDirection.isNullOrBlank() &&
                            prevActive.laneOrDirection.equals(activeLaneOrDirection.trim(), ignoreCase = true)
                        val bestExactLane = !activeLaneOrDirection.isNullOrBlank() &&
                            best.laneOrDirection.equals(activeLaneOrDirection.trim(), ignoreCase = true)
                        if (prevExactLane == bestExactLane && (prevDist - bestDist) <= SWITCH_HYSTERESIS_METRES) {
                            prevActive
                        } else {
                            best
                        }
                    } else {
                        best
                    }
                } else {
                    candidates.minWithOrNull(
                        compareBy<KmzManualCalibration> { abs(currentDistanceAlongMetres - it.anchorDistanceAlongMetres) }
                            .thenByDescending { it.updatedAtMs }
                            .thenBy { it.id }
                    )
                }
            }
            else -> candidates.maxWithOrNull(compareBy<KmzManualCalibration> { it.updatedAtMs }.thenBy { it.id })
        } ?: return null to null

        if (candidate.alignmentFingerprint.isNotBlank() &&
            candidate.alignmentFingerprint != currentFingerprint
        ) {
            return candidate to KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH
        }
        return candidate to null
    }

    /**
     * Evaluates and applies [calibration] to [rawChainage] at [distanceAlongAlignmentMetres]
     * using integer millimetre fixed-point representation.
     * Guarantees:
     * - Forced first priority for valid calibration within its 2.5 KM before/after coverage.
     * - Offset is applied ONCE: Corrected = Original + Offset.
     * - Outside coverage, returns [rawChainage] untouched with OUTSIDE_2KM_RANGE status.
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
        activeProjectId: String? = null
    ): KmzCalibrationApplicationResult {
        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchedAlignmentId.takeIf { it.isNotBlank() },
            alignmentName = matchedAlignmentName.takeIf { it.isNotBlank() }
        )
        val decreasing = isDecreasingAlignment(routeData, targetAlign)

        val (calibration, mismatchStatus) = findCalibrationForMatch(
            calibrations = calibrations,
            routeData = routeData,
            matchedAlignmentId = matchedAlignmentId,
            matchedAlignmentName = matchedAlignmentName,
            currentDistanceAlongMetres = distanceAlongAlignmentMetres,
            previousActiveCalibrationId = previousActiveCalibrationId,
            selectionMode = selectionMode,
            manualSelectedCalibrationId = manualSelectedCalibrationId,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId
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
                coverageProgressFraction = 0f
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
                coverageProgressFraction = 0f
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
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = 0.5f
            )
        }

        val distFromAnchor = abs(distanceAlongAlignmentMetres - calibration.anchorDistanceAlongMetres)
        val withinRange = calibration.isWithinCoverage(distanceAlongAlignmentMetres, decreasing)
        val progress = calibration.computeCoverageProgress(distanceAlongAlignmentMetres, decreasing)
        val isManualOverrideActive = selectionMode == CalibrationSelectionMode.MANUAL &&
            manualSelectedCalibrationId == calibration.id

        return if (withinRange || isManualOverrideActive) {
            val correctedMillimetres = rawChainageMillimetres + calibration.offsetMillimetres
            val correctedMetres = rawChainage.metres + calibration.offsetMetres
            val corrected = Chainage(correctedMetres)
            val modePrefix = if (isManualOverrideActive) "[MANUAL] ${calibration.displayCode}" else calibration.displayCode
            val rangeLimitLabel = String.format(Locale.US, "%,d m", calibration.coverageRadiusMetres.roundToLong())
            KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE,
                outputChainage = corrected,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = calibration.offsetMetres,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = "$modePrefix Calibrated ${calibration.formattedOffset} (${distFromAnchor.roundToLong()} m / $rangeLimitLabel)",
                outputChainageMillimetres = correctedMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = progress
            )
        } else {
            val rangeKm = String.format(Locale.US, "%.1f", calibration.coverageRadiusMetres / 1000.0)
            KmzCalibrationApplicationResult(
                status = KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE,
                outputChainage = rawChainage,
                rawKmzChainage = rawChainage,
                appliedOffsetMetres = 0L,
                distanceFromAnchorMetres = distFromAnchor,
                calibration = calibration,
                statusMessage = "Outside $rangeKm km calibration range (${distFromAnchor.roundToLong()} m) — using original KMZ",
                outputChainageMillimetres = rawChainageMillimetres,
                rawKmzChainageMillimetres = rawChainageMillimetres,
                selectionMode = selectionMode,
                coverageProgressFraction = progress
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
                manualCalibrationOffsetMetres = 0L
            )
        }

        val rawMm = if (kmzMatch.source == ChainageSource.CUSTOM_CORRECTION && kmzMatch.rawUncorrectedChainage != null) {
            rawKmzChainage.totalMillimetres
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
            previousActiveCalibrationId = previousActiveCalibrationId,
            selectionMode = selectionMode,
            manualSelectedCalibrationId = manualSelectedCalibrationId,
            activeLaneOrDirection = activeLaneOrDirection,
            activeProjectId = activeProjectId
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
                correctionPointInfo = calEval.statusMessage,
                statusMessage = calEval.statusMessage,
                manualCalibrationAnchorMetres = calEval.calibration.manualReferenceMetres,
                manualCalibrationOffsetMetres = calEval.appliedOffsetMetres,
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
                preciseChainageMillimetres = calEval.outputChainageMillimetres
            )
        }
    }

    /**
     * Resolves the complete synchronized Smart Calibration navigation summary
     * (active, previous, next, upcoming references, progress fraction, status banner)
     * for Camera Mini-Map, Survey Mini-Map, Alignment Track, and Quick Calibration Switch.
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
        isTravelDecreasing: Boolean = false
    ): SmartCalibrationNavSummary {
        if (routeData == null) {
            return SmartCalibrationNavSummary(
                selectionMode = selectionMode,
                manualSelectedCalibrationId = manualSelectedCalibrationId,
                currentChainageFormatted = matchResult?.chainage?.format() ?: "--+---"
            )
        }

        val targetAlign = resolveEffectiveAlignment(
            routeData = routeData,
            alignmentId = matchResult?.matchedAlignmentId?.takeIf { it.isNotBlank() },
            alignmentName = matchResult?.matchedAlignmentName?.takeIf { it.isNotBlank() }
        )
        val effectiveAlignId = targetAlign?.id ?: routeData.id
        val routeCals = listCalibrationsForRoute(calibrations, routeData.id, effectiveAlignId)
            .sortedBy { it.manualReferenceMetres }

        val currentDist = matchResult?.distanceAlongAlignmentMetres
            ?.takeIf { matchResult.confidence != MatchConfidence.NO_MATCH && it.isFinite() }
        val rawCh = matchResult?.rawUncorrectedChainage ?: matchResult?.chainage

        val eval = if (rawCh != null && currentDist != null) {
            evaluateAndApply(
                rawChainage = rawCh,
                distanceAlongAlignmentMetres = currentDist,
                routeData = routeData,
                calibrations = calibrations,
                matchedAlignmentId = effectiveAlignId,
                matchedAlignmentName = targetAlign?.name.orEmpty(),
                previousActiveCalibrationId = previousActiveCalibrationId,
                selectionMode = selectionMode,
                manualSelectedCalibrationId = manualSelectedCalibrationId,
                activeLaneOrDirection = activeLaneOrDirection,
                activeProjectId = activeProjectId
            )
        } else null

        val activeCal = eval?.calibration?.takeIf { eval.isCalibratedOutputActive }
            ?: if (selectionMode == CalibrationSelectionMode.MANUAL && !manualSelectedCalibrationId.isNullOrBlank()) {
                routeCals.firstOrNull { it.id == manualSelectedCalibrationId && it.isEnabled }
            } else null

        val ordered = if (isTravelDecreasing) routeCals.reversed() else routeCals
        val activeIdx = activeCal?.let { a -> ordered.indexOfFirst { it.id == a.id } } ?: -1

        val prevCal: KmzManualCalibration?
        val nextCal: KmzManualCalibration?
        val upcomingCal: KmzManualCalibration?

        if (activeIdx >= 0) {
            prevCal = ordered.getOrNull(activeIdx - 1)
            nextCal = ordered.getOrNull(activeIdx + 1)
            upcomingCal = nextCal
        } else if (currentDist != null && ordered.isNotEmpty()) {
            val ahead = ordered.filter {
                if (isTravelDecreasing) it.anchorDistanceAlongMetres < currentDist
                else it.anchorDistanceAlongMetres > currentDist
            }
            val behind = ordered.filter {
                if (isTravelDecreasing) it.anchorDistanceAlongMetres >= currentDist
                else it.anchorDistanceAlongMetres <= currentDist
            }
            prevCal = behind.lastOrNull()
            nextCal = ahead.firstOrNull()
            upcomingCal = nextCal
        } else {
            prevCal = null
            nextCal = ordered.firstOrNull()
            upcomingCal = nextCal
        }

        val isActive = eval?.isCalibratedOutputActive == true ||
            (selectionMode == CalibrationSelectionMode.MANUAL && activeCal != null)

        val banner = when {
            isActive && selectionMode == CalibrationSelectionMode.MANUAL -> "MANUAL CALIBRATION ACTIVE"
            isActive -> "SMART CALIBRATION ACTIVE"
            eval?.status == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE -> "OUTSIDE 5 KM COVERAGE"
            routeCals.isNotEmpty() -> "CALIBRATION READY"
            else -> "NO CALIBRATION"
        }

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
            currentChainageFormatted = (eval?.outputChainage ?: matchResult?.chainage)?.format() ?: "--+---",
            activeStatusBanner = banner,
            isReusedFromKmlKmz = activeCal?.sourceOrigin == CalibrationSourceOrigin.KML_KMZ_EMBEDDED,
            distanceFromActiveAnchorMetres = eval?.distanceFromAnchorMetres,
            coverageStatus = eval?.status ?: if (routeCals.isEmpty()) {
                KmzCalibrationCoverageStatus.NOT_CALIBRATED
            } else {
                KmzCalibrationCoverageStatus.GPS_UNAVAILABLE
            }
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
        val rawMin = routeData.startChainage?.metres
            ?: routeData.markers.minOfOrNull { it.chainage.metres }
            ?: 0L
        val rawMax = routeData.endChainage?.metres
            ?: routeData.markers.maxOfOrNull { it.chainage.metres }
            ?: rawMin
        val baseMin = minOf(rawMin, rawMax)
        val baseMax = maxOf(rawMin, rawMax)

        if (calibration == null || calibration.routeId != routeData.id) {
            return baseMin to baseMax
        }
        if (targetAlignment != null &&
            calibration.alignmentId.isNotBlank() &&
            calibration.alignmentId != targetAlignIdOrRoute(targetAlignment, routeData)
        ) {
            return baseMin to baseMax
        }

        val cached = if (targetAlignment != null && targetAlignment.points.size >= 2) {
            ChainageMatcher.getOrCreateCachedGeometry(targetAlignment, routeData.markers)
        } else null

        val calMinCandidate = calibration.startChainageMetres
        val calMaxCandidate = calibration.endChainageMetres
        if (cached == null || cached.mappedMarkers.isEmpty()) {
            return minOf(baseMin, calMinCandidate) to maxOf(baseMax, calMaxCandidate)
        }

        val anchorDist = calibration.anchorDistanceAlongMetres
        val startCovDist = (anchorDist - calibration.coverageBeforeMetres).coerceIn(0.0, cached.totalLengthM)
        val endCovDist = (anchorDist + calibration.coverageAfterMetres).coerceIn(0.0, cached.totalLengthM)
        val startRaw = interpolateOriginalMetresAtDistance(cached, startCovDist)
        val endRaw = interpolateOriginalMetresAtDistance(cached, endCovDist)
        val calMin = minOf(startRaw, endRaw) + calibration.offsetMetres
        val calMax = maxOf(startRaw, endRaw) + calibration.offsetMetres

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
        targetAlignment: RouteAlignment? = resolveEffectiveAlignment(routeData)
    ): Pair<Double, Long> {
        val decreasing = isDecreasingAlignment(routeData, targetAlignment)
        if (calibration != null && calibration.routeId == routeData.id &&
            (targetAlignment == null || calibration.alignmentId.isBlank() ||
                calibration.alignmentId == targetAlignIdOrRoute(targetAlignment, routeData))
        ) {
            val candidateRaw = targetCalibratedMetres - calibration.offsetMetres
            val candidatePos = resolveAlignmentPositionForOriginalChainage(
                routeData = routeData,
                originalKmzMetres = candidateRaw,
                targetAlignment = targetAlignment
            )
            if (calibration.isWithinCoverage(candidatePos.distanceAlongAlignmentMetres, decreasing)) {
                return candidatePos.distanceAlongAlignmentMetres to candidateRaw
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
}
