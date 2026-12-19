package com.example.globalchainage

import com.example.geo.GeoUtils
import com.example.model.Chainage
import com.example.model.GeoPoint
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Independent Dynamic Offset, Multi-Reference Validation & Global Chainage Correction Engine.
 *
 * Key guarantees:
 * - Dynamic signed offset: Offset = Actual Verified Chainage - Existing File Chainage.
 *   Never hardcodes sign (+ or -) or magnitude.
 * - Constant Global Offset model when all verified references agree within configurable tolerance.
 * - Variable Global Chainage Correction model (continuous distance-along-alignment piecewise linear
 *   interpolation) when verified offsets vary along the alignment, with explicit extrapolation rule
 *   and unverified section flagging.
 * - Changes chainage values ONLY; never distorts physical geometry or GPS coordinates.
 */
object GlobalChainageCorrectionEngine {

    const val DEFAULT_CONSISTENCY_TOLERANCE_METRES = 10.0
    const val DEFAULT_GOOD_GPS_ACCURACY_METRES = 15.0f
    const val DEFAULT_MAX_GPS_ACCURACY_METRES = 30.0f
    const val MAX_CORRIDOR_MATCH_LATERAL_METRES = 120.0
    const val LARGE_REFERENCE_GAP_METRES = 5_000.0

    data class CoordinateMatchResult(
        val inputPoint: GeoPoint,
        val snappedPoint: GeoPoint,
        val distanceAlongCentrelineMetres: Double,
        val lateralDistanceMetres: Double,
        val matchedCarriageway: CarriagewayClass,
        val existingFileChainageMetres: Long,
        val isWithinCorridor: Boolean,
        val isServiceRoadCloser: Boolean,
        val matchMessage: String
    )

    /**
     * Parses flexible highway chainage inputs into numeric metres internally:
     * - "28+000" / "23+081" / "0+060" -> km * 1000 + metres
     * - "28.000" / "23.081" / "41.5"  -> decimal kilometres * 1000
     * - "28000"  / "42000"  / "60"    -> numeric metres directly
     * Optional prefixes like "CH", "KM", "RD" are ignored.
     */
    fun parseFlexibleChainageMetres(raw: String): Chainage? {
        val cleaned = raw.trim()
            .replace(",", "")
            .replace(Regex("^(?i)(ch\\.?|km\\.?|rd\\.?)\\s*[:=]?\\s*"), "")
            .trim()
        if (cleaned.isEmpty()) return null

        // Format 1: km+mmm (e.g., 28+000, 23+081, 0+060, 28+125.5)
        val plusMatch = Regex("^(\\d+)\\s*\\+\\s*(\\d+(?:\\.\\d+)?)$").matchEntire(cleaned)
        if (plusMatch != null) {
            val km = plusMatch.groupValues[1].toLongOrNull() ?: return null
            val m = plusMatch.groupValues[2].toDoubleOrNull() ?: return null
            if (m < 0.0 || m >= 1000.0) return null
            return Chainage(km * 1_000L + m.roundToLong())
        }

        // Format 2: Decimal km (e.g., 28.000, 23.081, 41.5)
        val decKmMatch = Regex("^(\\d+\\.\\d+)$").matchEntire(cleaned)
        if (decKmMatch != null) {
            val kmDouble = decKmMatch.groupValues[1].toDoubleOrNull() ?: return null
            if (kmDouble < 0.0) return null
            return Chainage((kmDouble * 1_000.0).roundToLong())
        }

        // Format 3: Pure integer metres (e.g., 28000, 42000, 60)
        val metresMatch = Regex("^(\\d+)$").matchEntire(cleaned)
        if (metresMatch != null) {
            val metres = metresMatch.groupValues[1].toLongOrNull() ?: return null
            if (metres < 0L) return null
            return Chainage(metres)
        }

        return null
    }

    /**
     * Matches a GPS or map-selected coordinate onto the approved centreline, detects carriageway
     * (LHS/RHS/Centreline/Service), and retrieves the existing KML/KMZ chainage at that location.
     */
    fun matchCoordinateToAlignment(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        point: GeoPoint
    ): CoordinateMatchResult {
        if (centreline.points.size < 2) {
            return CoordinateMatchResult(
                inputPoint = point,
                snappedPoint = point,
                distanceAlongCentrelineMetres = 0.0,
                lateralDistanceMetres = Double.MAX_VALUE,
                matchedCarriageway = CarriagewayClass.OTHER,
                existingFileChainageMetres = pkg.existingStartChainage?.metres ?: 0L,
                isWithinCorridor = false,
                isServiceRoadCloser = false,
                matchMessage = "Centreline not generated yet."
            )
        }

        val clProj = CentrelineGenerator.projectOntoPolyline(
            point = point,
            polyline = centreline.points,
            cumDistances = centreline.cumulativeDistancesMetres
        )

        // Compare lateral distances to LHS, RHS, and Service Road geometries to prevent mismatch
        val lhsDist = minDistanceToClass(pkg, point, CarriagewayClass.LHS)
        val rhsDist = minDistanceToClass(pkg, point, CarriagewayClass.RHS)
        val serviceDist = minDistanceToClass(pkg, point, CarriagewayClass.SERVICE_ROAD)

        val isServiceRoadCloser = serviceDist != null && serviceDist + 4.0 < clProj.distanceMetres &&
            (lhsDist == null || serviceDist + 4.0 < lhsDist) &&
            (rhsDist == null || serviceDist + 4.0 < rhsDist)

        val matchedCarriageway = when {
            isServiceRoadCloser -> CarriagewayClass.SERVICE_ROAD
            lhsDist != null && rhsDist != null -> {
                when {
                    clProj.distanceMetres <= 3.5 -> CarriagewayClass.CENTRELINE
                    lhsDist < rhsDist -> CarriagewayClass.LHS
                    else -> CarriagewayClass.RHS
                }
            }
            lhsDist != null && lhsDist < clProj.distanceMetres -> CarriagewayClass.LHS
            rhsDist != null && rhsDist < clProj.distanceMetres -> CarriagewayClass.RHS
            else -> CarriagewayClass.CENTRELINE
        }

        val existingMetres = existingChainageAtDistance(pkg, centreline, clProj.distanceAlongMetres)
        val withinCorridor = clProj.distanceMetres <= MAX_CORRIDOR_MATCH_LATERAL_METRES && !isServiceRoadCloser

        val msg = when {
            isServiceRoadCloser ->
                "Point is closer to a service/slip road (${String.format(Locale.US, "%.1f", serviceDist)} m) than main corridor (${String.format(Locale.US, "%.1f", clProj.distanceMetres)} m). Verify location."
            clProj.distanceMetres > MAX_CORRIDOR_MATCH_LATERAL_METRES ->
                "Point is ${String.format(Locale.US, "%.0f", clProj.distanceMetres)} m away from approved centreline (outside corridor)."
            else ->
                "Matched to ${matchedCarriageway.label} (${String.format(Locale.US, "%.1f", clProj.distanceMetres)} m lateral offset)."
        }

        return CoordinateMatchResult(
            inputPoint = point,
            snappedPoint = clProj.projectedPoint,
            distanceAlongCentrelineMetres = clProj.distanceAlongMetres,
            lateralDistanceMetres = clProj.distanceMetres,
            matchedCarriageway = matchedCarriageway,
            existingFileChainageMetres = existingMetres,
            isWithinCorridor = withinCorridor,
            isServiceRoadCloser = isServiceRoadCloser,
            matchMessage = msg
        )
    }

    /**
     * Creates a new [CorrectionReferencePoint] from GPS or map coordinates + user-entered actual site chainage.
     */
    fun createReferencePoint(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        latitude: Double,
        longitude: Double,
        gpsAccuracyMetres: Float?,
        locationSource: ReferenceLocationSource,
        actualSiteChainageMetres: Long,
        label: String? = null,
        existingReferenceCount: Int = 0
    ): CorrectionReferencePoint {
        val point = GeoPoint(latitude, longitude)
        val match = matchCoordinateToAlignment(pkg, centreline, point)
        val refLabel = label?.takeIf { it.isNotBlank() } ?: "Ref #${existingReferenceCount + 1}"
        return CorrectionReferencePoint(
            id = UUID.randomUUID().toString(),
            label = refLabel,
            latitude = latitude,
            longitude = longitude,
            gpsAccuracyMetres = gpsAccuracyMetres,
            locationSource = locationSource,
            existingFileChainageMetres = match.existingFileChainageMetres,
            actualSiteChainageMetres = actualSiteChainageMetres,
            distanceAlongCentrelineMetres = match.distanceAlongCentrelineMetres,
            lateralDistanceMetres = match.lateralDistanceMetres,
            matchedCarriageway = match.matchedCarriageway,
            alignmentDirection = centreline.direction,
            snappedPoint = match.snappedPoint,
            timestampMs = System.currentTimeMillis(),
            status = if (match.isWithinCorridor) ReferenceValidationStatus.VERIFIED else ReferenceValidationStatus.REVIEW_REQUIRED,
            validationMessages = listOf(match.matchMessage)
        )
    }

    /**
     * Validates all calibration reference points (2-5+ supported) for GPS quality, corridor matching,
     * duplicates/conflicts, monotonic progression, direction reversals, and offset consistency.
     */
    fun validateReferences(
        references: List<CorrectionReferencePoint>,
        consistencyToleranceMetres: Double = DEFAULT_CONSISTENCY_TOLERANCE_METRES,
        maxAcceptableGpsAccuracyMetres: Float = DEFAULT_MAX_GPS_ACCURACY_METRES
    ): List<CorrectionReferencePoint> {
        if (references.isEmpty()) return emptyList()

        val sortedByDist = references.sortedBy { it.distanceAlongCentrelineMetres }
        val statusById = HashMap<String, ReferenceValidationStatus>()
        val msgsById = HashMap<String, MutableList<String>>()
        references.forEach { msgsById[it.id] = mutableListOf() }

        // Pass 1: Per-reference corridor, service road, and GPS accuracy validation
        for (ref in references) {
            val msgs = msgsById[ref.id]!!
            var status = ReferenceValidationStatus.VERIFIED

            if (ref.lateralDistanceMetres > MAX_CORRIDOR_MATCH_LATERAL_METRES) {
                status = ReferenceValidationStatus.INVALID_REFERENCE
                msgs.add("Outside corridor (${String.format(Locale.US, "%.0f", ref.lateralDistanceMetres)} m from centreline).")
            } else if (ref.matchedCarriageway == CarriagewayClass.SERVICE_ROAD) {
                status = ReferenceValidationStatus.REVIEW_REQUIRED
                msgs.add("Matched near a service/slip road — verify you are on the main carriageway.")
            }

            val acc = ref.gpsAccuracyMetres
            if (ref.locationSource == ReferenceLocationSource.LIVE_GPS && acc != null) {
                if (acc > maxAcceptableGpsAccuracyMetres) {
                    if (status != ReferenceValidationStatus.INVALID_REFERENCE) {
                        status = ReferenceValidationStatus.LOW_GPS_ACCURACY
                    }
                    msgs.add("Low GPS accuracy (±${String.format(Locale.US, "%.1f", acc)} m). Move to open sky or re-verify.")
                } else if (acc > DEFAULT_GOOD_GPS_ACCURACY_METRES) {
                    msgs.add("Moderate GPS accuracy (±${String.format(Locale.US, "%.1f", acc)} m). Standard phone GPS is not survey-grade.")
                }
            }

            statusById[ref.id] = status
        }

        // Pass 2: Duplicate / conflicting locations & monotonic chainage order check
        for (i in 0 until sortedByDist.size - 1) {
            val a = sortedByDist[i]
            val b = sortedByDist[i + 1]
            val deltaDist = abs(b.distanceAlongCentrelineMetres - a.distanceAlongCentrelineMetres)
            val deltaActual = b.actualSiteChainageMetres - a.actualSiteChainageMetres
            val deltaExisting = b.existingFileChainageMetres - a.existingFileChainageMetres

            if (deltaDist < 30.0) {
                if (abs(a.offsetMetres - b.offsetMetres) > consistencyToleranceMetres) {
                    statusById[a.id] = ReferenceValidationStatus.INVALID_REFERENCE
                    statusById[b.id] = ReferenceValidationStatus.INVALID_REFERENCE
                    msgsById[a.id]!!.add("Conflicting offset with nearby ${b.label} (${String.format(Locale.US, "%.0f", deltaDist)} m apart).")
                    msgsById[b.id]!!.add("Conflicting offset with nearby ${a.label} (${String.format(Locale.US, "%.0f", deltaDist)} m apart).")
                } else {
                    msgsById[b.id]!!.add("Near-duplicate of ${a.label} (${String.format(Locale.US, "%.0f", deltaDist)} m apart).")
                    if (statusById[b.id] == ReferenceValidationStatus.VERIFIED) {
                        statusById[b.id] = ReferenceValidationStatus.REVIEW_REQUIRED
                    }
                }
            } else if (deltaExisting != 0L) {
                // Check direction agreement (actual progression should match existing progression sign)
                val existingIncreasing = deltaExisting > 0L
                val actualIncreasing = deltaActual > 0L
                if (deltaActual == 0L || existingIncreasing != actualIncreasing) {
                    statusById[a.id] = ReferenceValidationStatus.REVIEW_REQUIRED
                    statusById[b.id] = ReferenceValidationStatus.REVIEW_REQUIRED
                    val err = "Non-monotonic / reversed chainage order between ${a.label} (${a.actualChainage.format()}) and ${b.label} (${b.actualChainage.format()}). Check alignment direction or entered chainage."
                    msgsById[a.id]!!.add(err)
                    msgsById[b.id]!!.add(err)
                } else {
                    // Check unrealistic distortion (> 30% offset drift over >= 150m indicates wrong carriageway / geometry error)
                    val offsetDelta = abs(b.offsetMetres - a.offsetMetres).toDouble()
                    if (deltaDist >= 150.0 && (offsetDelta / deltaDist) > 0.30) {
                        statusById[a.id] = ReferenceValidationStatus.REVIEW_REQUIRED
                        statusById[b.id] = ReferenceValidationStatus.REVIEW_REQUIRED
                        val warn = "Abnormal offset jump (${formatSignedMetres(b.offsetMetres - a.offsetMetres)} over ${String.format(Locale.US, "%.0f", deltaDist)} m) between ${a.label} and ${b.label}. Possible route geometry error or wrong carriageway."
                        msgsById[a.id]!!.add(warn)
                        msgsById[b.id]!!.add(warn)
                    }
                }
            }
        }

        // Pass 3: Offset consistency & consensus outlier detection across usable verified references
        val outlierIds = HashSet<String>()
        val deviationById = HashMap<String, Long>()
        val usable = sortedByDist.filter {
            it.isIncludedInModel &&
                statusById[it.id] != ReferenceValidationStatus.INVALID_REFERENCE &&
                statusById[it.id] != ReferenceValidationStatus.REVIEW_REQUIRED &&
                statusById[it.id] != ReferenceValidationStatus.LOW_GPS_ACCURACY
        }

        if (usable.size >= 2) {
            val minOff = usable.minOf { it.offsetMetres }
            val maxOff = usable.maxOf { it.offsetMetres }
            val spread = (maxOff - minOff).toDouble()
            if (spread <= consistencyToleranceMetres) {
                for (ref in usable) {
                    statusById[ref.id] = ReferenceValidationStatus.OFFSET_CONSISTENT
                    msgsById[ref.id]!!.add("Verified — consistent within ±${consistencyToleranceMetres.roundToLong()} m tolerance (spread ${spread.roundToLong()} m).")
                }
            } else {
                // Detect if a clear majority cluster agrees within tolerance while 1+ points deviate (e.g. typo / GPS mismatch)
                var bestCluster: List<CorrectionReferencePoint> = emptyList()
                if (usable.size >= 3) {
                    for (anchor in usable) {
                        val cluster = usable.filter {
                            abs(it.offsetMetres - anchor.offsetMetres).toDouble() <= consistencyToleranceMetres
                        }
                        if (cluster.size > bestCluster.size) {
                            bestCluster = cluster
                        }
                    }
                }
                val hasMajorityConsensus = bestCluster.size >= 2 &&
                    bestCluster.size > usable.size / 2 &&
                    bestCluster.size < usable.size

                if (hasMajorityConsensus) {
                    val consensusOffset = bestCluster.map { it.offsetMetres.toDouble() }.average().roundToLong()
                    val consensusIdSet = bestCluster.map { it.id }.toSet()
                    for (ref in usable) {
                        val dev = ref.offsetMetres - consensusOffset
                        deviationById[ref.id] = dev
                        if (ref.id in consensusIdSet) {
                            statusById[ref.id] = ReferenceValidationStatus.OFFSET_CONSISTENT
                            msgsById[ref.id]!!.add("Verified — matches ${bestCluster.size} consistent references (${formatSignedMetres(consensusOffset)}).")
                        } else {
                            outlierIds.add(ref.id)
                            statusById[ref.id] = ReferenceValidationStatus.REVIEW_REQUIRED
                            msgsById[ref.id]!!.add(
                                "Review required — differs by ${formatSignedMetres(dev)} from consistent offset ${formatSignedMetres(consensusOffset)}. Verify manual entry/GPS match, edit/delete this point, or switch to Variable Correction."
                            )
                        }
                    }
                } else {
                    for (ref in usable) {
                        statusById[ref.id] = ReferenceValidationStatus.OFFSET_VARIATION_DETECTED
                        msgsById[ref.id]!!.add("Offset varies by ${spread.roundToLong()} m across references — Variable Global Correction recommended.")
                    }
                }
            }
        } else if (usable.size == 1) {
            val single = usable.first()
            msgsById[single.id]!!.add("Verified reference (${single.formattedOffset}). Add 1–4 more points along the highway to confirm global consistency.")
        }

        return references.map { ref ->
            ref.copy(
                status = statusById[ref.id] ?: ReferenceValidationStatus.GPS_MATCH_PENDING,
                validationMessages = msgsById[ref.id]?.distinct().orEmpty(),
                isConsensusOutlier = ref.id in outlierIds,
                deviationFromConsensusMetres = deviationById[ref.id]
            )
        }
    }

    /**
     * Builds the intelligent Global Chainage Correction Model (Constant or Variable) from validated
     * reference points without distorting road geometry.
     */
    fun buildGlobalModel(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        references: List<CorrectionReferencePoint>,
        consistencyToleranceMetres: Double = DEFAULT_CONSISTENCY_TOLERANCE_METRES,
        extrapolationRule: ExtrapolationRule = ExtrapolationRule.HOLD_NEAREST_ENDPOINT,
        manualOffsetOverrideMetres: Long? = null,
        isApprovedByUser: Boolean = false
    ): GlobalCorrectionModel? {
        if (centreline.points.size < 2) return null
        val validated = validateReferences(references, consistencyToleranceMetres)

        val geometryErrors = mutableListOf<String>()
        val usable = validated
            .filter {
                it.isIncludedInModel &&
                    it.status != ReferenceValidationStatus.INVALID_REFERENCE
            }
            .sortedBy { it.distanceAlongCentrelineMetres }

        if (usable.isEmpty()) return null

        // Collect geometry/order warnings
        for (i in 0 until usable.size - 1) {
            val a = usable[i]
            val b = usable[i + 1]
            val deltaDist = abs(b.distanceAlongCentrelineMetres - a.distanceAlongCentrelineMetres)
            val deltaActual = b.actualSiteChainageMetres - a.actualSiteChainageMetres
            val deltaExisting = b.existingFileChainageMetres - a.existingFileChainageMetres
            if (deltaDist >= 30.0 && deltaExisting != 0L && ((deltaExisting > 0L) != (deltaActual > 0L) || deltaActual == 0L)) {
                geometryErrors.add("Reversed or non-monotonic actual chainage order between ${a.label} and ${b.label}.")
            }
            if (deltaDist >= 150.0 && abs(b.offsetMetres - a.offsetMetres) / deltaDist > 0.30) {
                geometryErrors.add("Severe offset discontinuity (${formatSignedMetres(b.offsetMetres - a.offsetMetres)} over ${String.format(Locale.US, "%.0f", deltaDist)} m) between ${a.label} and ${b.label}. Inspect alignment geometry.")
            }
        }

        val minOff = usable.minOf { it.offsetMetres }
        val maxOff = usable.maxOf { it.offsetMetres }
        val spread = maxOff - minOff

        val isConstant = manualOffsetOverrideMetres != null ||
            usable.size == 1 ||
            spread.toDouble() <= consistencyToleranceMetres

        val modelType = if (isConstant) {
            GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET
        } else {
            GlobalCorrectionModelType.VARIABLE_GLOBAL_INTERPOLATED
        }

        val constantOffset = if (isConstant) {
            manualOffsetOverrideMetres ?: usable.map { it.offsetMetres.toDouble() }.average().roundToLong()
        } else {
            null
        }

        // Large gap warnings between consecutive references
        val largeGapWarnings = mutableListOf<String>()
        for (i in 0 until usable.size - 1) {
            val gap = usable[i + 1].distanceAlongCentrelineMetres - usable[i].distanceAlongCentrelineMetres
            if (gap > LARGE_REFERENCE_GAP_METRES) {
                largeGapWarnings.add(
                    "Large gap (${formatLengthKmReadable(gap)}) between ${usable[i].label} (${usable[i].actualChainage.format()}) and ${usable[i + 1].label} (${usable[i + 1].actualChainage.format()}). Add an intermediate reference for higher confidence."
                )
            }
        }

        // Unverified / extrapolated sections beyond first & last reference
        val totalLen = centreline.totalLengthMetres
        val covStart = usable.first().distanceAlongCentrelineMetres.coerceIn(0.0, totalLen)
        val covEnd = usable.last().distanceAlongCentrelineMetres.coerceIn(0.0, totalLen)
        val unverified = mutableListOf<UnverifiedAlignmentSection>()

        if (covStart > 25.0) {
            val exStart = Chainage(existingChainageAtDistance(pkg, centreline, 0.0))
            val exEnd = Chainage(existingChainageAtDistance(pkg, centreline, covStart))
            val isExtrap = modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ||
                extrapolationRule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT
            unverified.add(
                UnverifiedAlignmentSection(
                    startDistanceMetres = 0.0,
                    endDistanceMetres = covStart,
                    existingStartChainage = exStart,
                    existingEndChainage = exEnd,
                    reason = if (isExtrap) {
                        "Extrapolated before first verified reference (${usable.first().label}, ${formatLengthKmReadable(covStart)})"
                    } else {
                        "Unverified section before first verified reference (${usable.first().label}, ${formatLengthKmReadable(covStart)})"
                    },
                    isExtrapolated = isExtrap
                )
            )
        }
        if (totalLen - covEnd > 25.0) {
            val exStart = Chainage(existingChainageAtDistance(pkg, centreline, covEnd))
            val exEnd = Chainage(existingChainageAtDistance(pkg, centreline, totalLen))
            val isExtrap = modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ||
                extrapolationRule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT
            unverified.add(
                UnverifiedAlignmentSection(
                    startDistanceMetres = covEnd,
                    endDistanceMetres = totalLen,
                    existingStartChainage = exStart,
                    existingEndChainage = exEnd,
                    reason = if (isExtrap) {
                        "Extrapolated after last verified reference (${usable.last().label}, ${formatLengthKmReadable(totalLen - covEnd)})"
                    } else {
                        "Unverified section after last verified reference (${usable.last().label}, ${formatLengthKmReadable(totalLen - covEnd)})"
                    },
                    isExtrapolated = isExtrap
                )
            )
        }

        val overallStatus = when {
            geometryErrors.isNotEmpty() -> ReferenceValidationStatus.REVIEW_REQUIRED
            usable.any { it.status == ReferenceValidationStatus.LOW_GPS_ACCURACY } -> ReferenceValidationStatus.LOW_GPS_ACCURACY
            usable.any { it.status == ReferenceValidationStatus.REVIEW_REQUIRED } -> ReferenceValidationStatus.REVIEW_REQUIRED
            modelType == GlobalCorrectionModelType.VARIABLE_GLOBAL_INTERPOLATED -> ReferenceValidationStatus.OFFSET_VARIATION_DETECTED
            usable.size >= 2 -> ReferenceValidationStatus.OFFSET_CONSISTENT
            else -> ReferenceValidationStatus.VERIFIED
        }

        val outliers = usable.filter { it.isConsensusOutlier }
        val consensusRefs = usable.filterNot { it.isConsensusOutlier }
        val hasConsensusWithOutliers = outliers.isNotEmpty() && consensusRefs.size >= 2
        val consensusOffset = if (hasConsensusWithOutliers) {
            consensusRefs.map { it.offsetMetres.toDouble() }.average().roundToLong()
        } else if (isConstant) {
            constantOffset
        } else {
            null
        }

        val summary = when {
            hasConsensusWithOutliers -> {
                val outlierLabels = outliers.joinToString(", ") { "${it.label} (${it.formattedOffset})" }
                "${consensusRefs.size} points agree on ${formatSignedMetres(consensusOffset ?: 0L)}, but $outlierLabels differs. Review/edit/remove flagged point or explicitly approve Variable Global Correction."
            }
            modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET -> {
                val off = constantOffset ?: 0L
                if (usable.size >= 2) {
                    "Global Correction Confirmed — Constant Global Offset ${formatSignedMetres(off)} verified across ${usable.size} references (spread ${spread} m ≤ ±${consistencyToleranceMetres.roundToLong()} m)."
                } else {
                    "Constant Global Offset ${formatSignedMetres(off)} from 1 verified reference. Add 1–4 more points to confirm consistency."
                }
            }
            else ->
                "Variable Global Chainage Correction (${formatSignedMetres(minOff)} to ${formatSignedMetres(maxOff)}) interpolated smoothly across ${usable.size} references."
        }

        return GlobalCorrectionModel(
            modelType = modelType,
            consistencyToleranceMetres = consistencyToleranceMetres,
            extrapolationRule = extrapolationRule,
            constantOffsetMetres = constantOffset,
            minOffsetMetres = minOff,
            maxOffsetMetres = maxOff,
            offsetSpreadMetres = spread,
            sortedVerifiedReferences = usable,
            verifiedCoverageStartDistMetres = covStart,
            verifiedCoverageEndDistMetres = covEnd,
            unverifiedSections = unverified,
            largeGapWarnings = largeGapWarnings,
            geometryOrOrderErrors = geometryErrors,
            overallStatus = overallStatus,
            requiresUserApproval = true,
            isApprovedByUser = isApprovedByUser,
            manualOffsetOverrideMetres = manualOffsetOverrideMetres,
            summaryMessage = summary,
            isManualGlobalModel = false,
            consensusOffsetMetres = consensusOffset,
            outlierReferenceIds = outliers.map { it.id },
            hasConsensusWithOutliers = hasConsensusWithOutliers
        )
    }

    /**
     * Method A: Manual Global Chainage Correction model.
     * Dynamically calculates signed offset = Actual Site Chainage - Existing File Chainage
     * and applies it uniformly across the entire alignment without altering coordinates.
     */
    fun buildManualGlobalModel(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        existingChainageMetres: Long,
        actualChainageMetres: Long,
        isApprovedByUser: Boolean = false
    ): GlobalCorrectionModel? {
        if (centreline.points.size < 2) return null
        val offset = actualChainageMetres - existingChainageMetres
        val exCh = Chainage(existingChainageMetres)
        val actCh = Chainage(actualChainageMetres)
        return GlobalCorrectionModel(
            modelType = GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET,
            consistencyToleranceMetres = DEFAULT_CONSISTENCY_TOLERANCE_METRES,
            extrapolationRule = ExtrapolationRule.HOLD_NEAREST_ENDPOINT,
            constantOffsetMetres = offset,
            minOffsetMetres = offset,
            maxOffsetMetres = offset,
            offsetSpreadMetres = 0L,
            sortedVerifiedReferences = emptyList(),
            verifiedCoverageStartDistMetres = 0.0,
            verifiedCoverageEndDistMetres = centreline.totalLengthMetres,
            unverifiedSections = emptyList(),
            largeGapWarnings = emptyList(),
            geometryOrOrderErrors = emptyList(),
            overallStatus = ReferenceValidationStatus.VERIFIED,
            requiresUserApproval = true,
            isApprovedByUser = isApprovedByUser,
            manualOffsetOverrideMetres = offset,
            summaryMessage = "Manual Global Offset ${formatSignedMetres(offset)} (${exCh.format()} → ${actCh.format()}). Applied uniformly across entire alignment.",
            isManualGlobalModel = true,
            consensusOffsetMetres = offset,
            outlierReferenceIds = emptyList(),
            hasConsensusWithOutliers = false
        )
    }

    /**
     * Resolves a [ValidationRangeConfig] into concrete `(startDistMetres, endDistMetres, label)`
     * along [centreline], supporting 2 KM, 3 KM, 5 KM, 10 KM, Custom Range, and Full Alignment.
     */
    fun resolveRangeBounds(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        references: List<CorrectionReferencePoint>,
        config: ValidationRangeConfig,
        anchorChainageMetres: Long? = null
    ): Triple<Double, Double, String> {
        val totalLen = centreline.totalLengthMetres.coerceAtLeast(1.0)
        return when (config.preset) {
            ValidationRangePreset.ENTIRE_ALIGNMENT ->
                Triple(0.0, totalLen, "Full Alignment")
            ValidationRangePreset.CUSTOM -> {
                val baseStart = pkg.existingStartChainage?.metres ?: 0L
                val sCh = config.customStartExistingMetres ?: baseStart
                val eCh = config.customEndExistingMetres ?: (pkg.existingEndChainage?.metres ?: (baseStart + totalLen.roundToLong()))
                val d1 = distanceForExistingChainage(pkg, centreline, sCh).coerceIn(0.0, totalLen)
                val d2 = distanceForExistingChainage(pkg, centreline, eCh).coerceIn(0.0, totalLen)
                val low = min(d1, d2)
                val high = max(d1, d2)
                if (high - low < 1.0) {
                    Triple(0.0, totalLen, "Custom Range")
                } else {
                    Triple(low, high, "Custom Range")
                }
            }
            else -> {
                val span = config.preset.spanMetres ?: totalLen
                val center = config.centerDistanceAlongMetres
                    ?: anchorChainageMetres?.let { distanceForExistingChainage(pkg, centreline, it) }
                    ?: references.map { it.distanceAlongCentrelineMetres }.takeIf { it.isNotEmpty() }?.average()
                    ?: (totalLen / 2.0)
                val half = span / 2.0
                val clampedSpan = min(span, totalLen)
                val s = (center - half).coerceIn(0.0, max(0.0, totalLen - clampedSpan))
                val e = (s + clampedSpan).coerceAtMost(totalLen)
                val label = when (config.preset) {
                    ValidationRangePreset.RANGE_2_KM -> "2 KM"
                    ValidationRangePreset.RANGE_3_KM -> "3 KM"
                    ValidationRangePreset.RANGE_5_KM -> "5 KM"
                    ValidationRangePreset.RANGE_10_KM -> "10 KM"
                    else -> config.preset.label
                }
                Triple(s, e, label)
            }
        }
    }

    /**
     * Scopes an existing [GlobalCorrectionModel] to the user-selected calibration range.
     * Stations outside the selected range retain their original chainages unchanged.
     */
    fun applyRangeScopeToModel(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        model: GlobalCorrectionModel,
        rangeConfig: ValidationRangeConfig,
        anchorChainageMetres: Long? = null
    ): GlobalCorrectionModel {
        if (rangeConfig.preset == ValidationRangePreset.ENTIRE_ALIGNMENT) {
            return model.copy(
                appliedRangeStartDistMetres = null,
                appliedRangeEndDistMetres = null,
                appliedRangeLabel = "Full Alignment"
            )
        }
        val (startDist, endDist, label) = resolveRangeBounds(
            pkg = pkg,
            centreline = centreline,
            references = model.sortedVerifiedReferences,
            config = rangeConfig,
            anchorChainageMetres = anchorChainageMetres
        )
        return model.copy(
            appliedRangeStartDistMetres = startDist,
            appliedRangeEndDistMetres = endDist,
            appliedRangeLabel = label
        )
    }

    /**
     * Builds a clean before-vs-after preview table across the complete alignment so the user can
     * inspect Existing Chainage → Corrected Chainage stations before final approval.
     */
    fun buildAlignmentPreviewStations(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        model: GlobalCorrectionModel,
        maxStations: Int = 10
    ): List<AlignmentPreviewStation> {
        if (centreline.points.size < 2) return emptyList()
        val rows = mutableListOf<AlignmentPreviewStation>()
        val seenExisting = HashSet<Long>()

        if (pkg.chainagePlacemarks.isNotEmpty()) {
            val projected = pkg.chainagePlacemarks.map { pm ->
                val proj = CentrelineGenerator.projectOntoPolyline(
                    pm.point,
                    centreline.points,
                    centreline.cumulativeDistancesMetres
                )
                proj.distanceAlongMetres to pm
            }.sortedBy { it.first }

            val step = max(1, (projected.size - 1) / max(1, maxStations - 1))
            val sampledIndices = linkedSetOf<Int>()
            var idx = 0
            while (idx < projected.size) {
                sampledIndices.add(idx)
                idx += step
            }
            sampledIndices.add(projected.lastIndex)

            for (i in sampledIndices) {
                val (dist, pm) = projected[i]
                if (!seenExisting.add(pm.originalChainage.metres)) continue
                val inApplied = !model.isRangeRestricted ||
                    (dist in ((model.appliedRangeStartDistMetres ?: 0.0) - 1.0)..((model.appliedRangeEndDistMetres ?: Double.MAX_VALUE) + 1.0))
                val (off, isOutside) = computeOffsetAtDistance(model, dist)
                val statusLabel = when {
                    !inApplied -> "Unchanged"
                    model.isManualGlobalModel -> "Manual"
                    !isOutside -> "Verified"
                    model.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ||
                        model.extrapolationRule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT -> "Extrapolated"
                    else -> "Unverified"
                }
                rows.add(
                    AlignmentPreviewStation(
                        label = pm.originalLabel.ifBlank { pm.originalChainage.format() },
                        existingChainage = pm.originalChainage,
                        correctedChainage = Chainage((pm.originalChainage.metres + off).coerceAtLeast(0L)),
                        offsetMetres = off,
                        isReferencePoint = false,
                        statusLabel = statusLabel,
                        isWithinAppliedRange = inApplied
                    )
                )
            }
        } else {
            val total = centreline.totalLengthMetres.coerceAtLeast(1.0)
            val rangeStart = model.appliedRangeStartDistMetres
            val rangeEnd = model.appliedRangeEndDistMetres
            val sampleDistances = if (rangeStart != null && rangeEnd != null) {
                val mid = (rangeStart + rangeEnd) / 2.0
                listOf(rangeStart, (rangeStart + mid) / 2.0, mid, (mid + rangeEnd) / 2.0, rangeEnd)
                    .map { it.coerceIn(0.0, total) }
                    .distinct()
            } else {
                val count = max(2, min(maxStations, 8))
                (0 until count).map { i -> total * i.toDouble() / (count - 1).toDouble() }
            }
            for (dist in sampleDistances) {
                val exMetres = existingChainageAtDistance(pkg, centreline, dist)
                if (!seenExisting.add(exMetres)) continue
                val inApplied = !model.isRangeRestricted ||
                    (dist in ((rangeStart ?: 0.0) - 1.0)..((rangeEnd ?: Double.MAX_VALUE) + 1.0))
                val (off, isOutside) = computeOffsetAtDistance(model, dist)
                val exCh = Chainage(exMetres)
                rows.add(
                    AlignmentPreviewStation(
                        label = exCh.format(),
                        existingChainage = exCh,
                        correctedChainage = Chainage((exMetres + off).coerceAtLeast(0L)),
                        offsetMetres = off,
                        isReferencePoint = false,
                        statusLabel = when {
                            !inApplied -> "Unchanged"
                            model.isManualGlobalModel || !isOutside -> "Verified"
                            else -> "Extrapolated"
                        },
                        isWithinAppliedRange = inApplied
                    )
                )
            }
        }
        return rows
    }

    /**
     * Evaluates the dynamic signed offset in metres at any distance along the approved centreline.
     * - When a partial calibration range is set on [model], distances outside that range return 0 m
     *   so stations outside the selected range keep their original chainage intact.
     * - Constant model: returns constant offset across the active range (including Manual Global mode).
     * - Variable model: smooth continuous piecewise-linear interpolation between consecutive
     *   verified references; outside verified span follows the explicit [ExtrapolationRule].
     */
    fun computeOffsetAtDistance(
        model: GlobalCorrectionModel,
        distanceAlongMetres: Double
    ): Pair<Long, Boolean> {
        val rangeStart = model.appliedRangeStartDistMetres
        val rangeEnd = model.appliedRangeEndDistMetres
        if (rangeStart != null && rangeEnd != null) {
            if (distanceAlongMetres < rangeStart - 1.0 || distanceAlongMetres > rangeEnd + 1.0) {
                return 0L to true
            }
        }

        val refs = model.sortedVerifiedReferences

        if (model.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET) {
            val constOff = model.constantOffsetMetres ?: refs.firstOrNull()?.offsetMetres ?: return 0L to false
            val isOutside = if (model.isManualGlobalModel) {
                false
            } else {
                distanceAlongMetres < model.verifiedCoverageStartDistMetres - 1.0 ||
                    distanceAlongMetres > model.verifiedCoverageEndDistMetres + 1.0
            }
            return constOff to isOutside
        }

        if (refs.isEmpty()) return 0L to false

        // Variable piecewise-linear interpolation
        val first = refs.first()
        val last = refs.last()
        if (distanceAlongMetres <= first.distanceAlongCentrelineMetres) {
            val isOutside = distanceAlongMetres < first.distanceAlongCentrelineMetres - 1.0
            return when (model.extrapolationRule) {
                ExtrapolationRule.HOLD_NEAREST_ENDPOINT -> first.offsetMetres to isOutside
                ExtrapolationRule.LEAVE_UNVERIFIED_OUTSIDE_RANGE -> (if (isOutside) 0L else first.offsetMetres) to isOutside
            }
        }
        if (distanceAlongMetres >= last.distanceAlongCentrelineMetres) {
            val isOutside = distanceAlongMetres > last.distanceAlongCentrelineMetres + 1.0
            return when (model.extrapolationRule) {
                ExtrapolationRule.HOLD_NEAREST_ENDPOINT -> last.offsetMetres to isOutside
                ExtrapolationRule.LEAVE_UNVERIFIED_OUTSIDE_RANGE -> (if (isOutside) 0L else last.offsetMetres) to isOutside
            }
        }

        for (i in 0 until refs.size - 1) {
            val a = refs[i]
            val b = refs[i + 1]
            if (distanceAlongMetres in a.distanceAlongCentrelineMetres..b.distanceAlongCentrelineMetres) {
                val span = b.distanceAlongCentrelineMetres - a.distanceAlongCentrelineMetres
                val frac = if (span > 1e-3) {
                    ((distanceAlongMetres - a.distanceAlongCentrelineMetres) / span).coerceIn(0.0, 1.0)
                } else 0.0
                val interp = a.offsetMetres + frac * (b.offsetMetres - a.offsetMetres)
                return interp.roundToLong() to false
            }
        }
        return last.offsetMetres to false
    }

    /**
     * Computes the existing file chainage (metres) at a distance along the approved centreline.
     */
    fun existingChainageAtDistance(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        distanceAlongMetres: Double
    ): Long {
        if (centreline.points.size < 2) {
            return (pkg.existingStartChainage?.metres ?: 0L) + distanceAlongMetres.roundToLong()
        }
        val placemarks = pkg.chainagePlacemarks
        if (placemarks.isEmpty()) {
            val start = pkg.existingStartChainage?.metres ?: 0L
            return start + distanceAlongMetres.roundToLong()
        }

        // Project placemarks onto centreline once
        val projected = placemarks.map { pm ->
            val proj = CentrelineGenerator.projectOntoPolyline(
                pm.point,
                centreline.points,
                centreline.cumulativeDistancesMetres
            )
            proj.distanceAlongMetres to pm.originalChainage.metres
        }.sortedBy { it.first }

        if (projected.size == 1) {
            val (d0, ch0) = projected.first()
            val dirSign = if (centreline.direction == AlignmentDirection.DECREASING) -1.0 else 1.0
            return ch0 + ((distanceAlongMetres - d0) * dirSign).roundToLong()
        }

        val first = projected.first()
        val last = projected.last()
        val overallDirSign = if (last.second >= first.second) 1.0 else -1.0

        if (distanceAlongMetres <= first.first) {
            return first.second - ((first.first - distanceAlongMetres) * overallDirSign).roundToLong()
        }
        if (distanceAlongMetres >= last.first) {
            return last.second + ((distanceAlongMetres - last.first) * overallDirSign).roundToLong()
        }

        for (i in 0 until projected.size - 1) {
            val (d0, ch0) = projected[i]
            val (d1, ch1) = projected[i + 1]
            if (distanceAlongMetres in d0..d1) {
                val span = d1 - d0
                if (span < 1e-3) return ch0
                val frac = ((distanceAlongMetres - d0) / span).coerceIn(0.0, 1.0)
                return (ch0 + frac * (ch1 - ch0)).roundToLong()
            }
        }
        return last.second
    }

    /**
     * Evaluates a user-selected Validation Range (2 km, 3 km, 5 km, 10 km, Custom, Entire Alignment).
     */
    fun evaluateValidationRange(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        references: List<CorrectionReferencePoint>,
        model: GlobalCorrectionModel?,
        config: ValidationRangeConfig
    ): ValidationRangeSummary {
        val totalLen = centreline.totalLengthMetres.coerceAtLeast(1.0)
        val validatedRefs = validateReferences(references)

        val (startDist, endDist) = when (config.preset) {
            ValidationRangePreset.ENTIRE_ALIGNMENT -> 0.0 to totalLen
            ValidationRangePreset.CUSTOM -> {
                val baseStart = pkg.existingStartChainage?.metres ?: 0L
                val sCh = config.customStartExistingMetres ?: baseStart
                val eCh = config.customEndExistingMetres ?: (pkg.existingEndChainage?.metres ?: (baseStart + totalLen.roundToLong()))
                val sD = distanceForExistingChainage(pkg, centreline, min(sCh, eCh)).coerceIn(0.0, totalLen)
                val eD = distanceForExistingChainage(pkg, centreline, max(sCh, eCh)).coerceIn(0.0, totalLen)
                if (eD - sD < 10.0) 0.0 to totalLen else sD to eD
            }
            else -> {
                val span = config.preset.spanMetres ?: totalLen
                val center = config.centerDistanceAlongMetres
                    ?: validatedRefs.map { it.distanceAlongCentrelineMetres }.takeIf { it.isNotEmpty() }?.average()
                    ?: (totalLen / 2.0)
                val half = span / 2.0
                val s = (center - half).coerceIn(0.0, max(0.0, totalLen - min(span, totalLen)))
                val e = (s + span).coerceAtMost(totalLen)
                s to e
            }
        }

        val refsInRange = validatedRefs.filter {
            it.distanceAlongCentrelineMetres in (startDist - 1.0)..(endDist + 1.0)
        }
        val verifiedInRange = refsInRange.filter {
            it.isIncludedInModel &&
                it.status != ReferenceValidationStatus.INVALID_REFERENCE &&
                it.status != ReferenceValidationStatus.LOW_GPS_ACCURACY
        }

        val existingStart = Chainage(existingChainageAtDistance(pkg, centreline, startDist))
        val existingEnd = Chainage(existingChainageAtDistance(pkg, centreline, endDist))

        val startOff = model?.let { computeOffsetAtDistance(it, startDist).first } ?: 0L
        val endOff = model?.let { computeOffsetAtDistance(it, endDist).first } ?: 0L
        val correctedStart = Chainage(existingStart.metres + startOff)
        val correctedEnd = Chainage(existingEnd.metres + endOff)

        val minOff = verifiedInRange.minOfOrNull { it.offsetMetres } ?: model?.minOffsetMetres
        val maxOff = verifiedInRange.maxOfOrNull { it.offsetMetres } ?: model?.maxOffsetMetres

        val unverifiedInRange = model?.unverifiedSections?.filter {
            it.endDistanceMetres > startDist + 5.0 && it.startDistanceMetres < endDist - 5.0
        }.orEmpty()

        val gpsStatusLabel = when {
            refsInRange.isEmpty() -> "GPS Match Pending (no references in range)"
            verifiedInRange.isEmpty() -> "Review Required (references need verification)"
            verifiedInRange.size == 1 -> "1 Verified Reference in Range"
            minOff != null && maxOff != null && (maxOff - minOff) <= (model?.consistencyToleranceMetres ?: DEFAULT_CONSISTENCY_TOLERANCE_METRES) ->
                "${verifiedInRange.size} Consistent GPS References"
            else -> "${verifiedInRange.size} References (Variable Offset)"
        }

        val notes = mutableListOf<String>()
        if (refsInRange.isEmpty()) {
            notes.add("No calibration references fall inside this ${config.preset.label} section.")
        }
        if (unverifiedInRange.isNotEmpty()) {
            notes.add("${unverifiedInRange.size} section(s) outside verified reference span.")
        }

        return ValidationRangeSummary(
            preset = config.preset,
            rangeStartDistanceMetres = startDist,
            rangeEndDistanceMetres = endDist,
            existingStartChainage = existingStart,
            existingEndChainage = existingEnd,
            correctedStartChainage = correctedStart,
            correctedEndChainage = correctedEnd,
            referencesInRangeCount = refsInRange.size,
            verifiedReferencesInRangeCount = verifiedInRange.size,
            gpsMatchStatusLabel = gpsStatusLabel,
            minOffsetMetres = minOff,
            maxOffsetMetres = maxOff,
            coverageLengthMetres = (endDist - startDist).coerceAtLeast(0.0),
            unverifiedSectionsCount = unverifiedInRange.size,
            unverifiedSummary = if (unverifiedInRange.isEmpty()) {
                "Fully covered by verified references"
            } else {
                unverifiedInRange.joinToString("; ") { it.reason }
            },
            isValidated = verifiedInRange.isNotEmpty() && (model?.geometryOrOrderErrors?.isEmpty() != false),
            notes = notes
        )
    }

    /**
     * Tapping any point on the interactive alignment map inspects exact existing vs corrected
     * chainage, offset, distance along centreline, and verification coverage status.
     */
    fun inspectPoint(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        model: GlobalCorrectionModel?,
        tapPoint: GeoPoint
    ): AlignmentSampleInspection {
        val proj = CentrelineGenerator.projectOntoPolyline(
            tapPoint,
            centreline.points,
            centreline.cumulativeDistancesMetres
        )
        val existingMetres = existingChainageAtDistance(pkg, centreline, proj.distanceAlongMetres)
        val offsetPair = model?.let { computeOffsetAtDistance(it, proj.distanceAlongMetres) } ?: (0L to true)
        val offset = offsetPair.first
        val isOutside = offsetPair.second
        val isWithinVerified = model != null &&
            proj.distanceAlongMetres in (model.verifiedCoverageStartDistMetres - 1.0)..(model.verifiedCoverageEndDistMetres + 1.0)
        val isExtrap = model != null && isOutside && (
            model.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ||
                model.extrapolationRule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT
            )

        val status = when {
            model == null -> "Unconverted (No calibration references yet)"
            proj.distanceMetres > MAX_CORRIDOR_MATCH_LATERAL_METRES -> "Outside Corridor (${String.format(Locale.US, "%.0f", proj.distanceMetres)} m away)"
            isWithinVerified -> "Within Verified Reference Coverage"
            isExtrap -> "Extrapolated Beyond Verified Span"
            else -> "Unverified Outside Reference Span"
        }

        return AlignmentSampleInspection(
            point = proj.projectedPoint,
            distanceAlongCentrelineMetres = proj.distanceAlongMetres,
            lateralDistanceMetres = proj.distanceMetres,
            existingChainage = Chainage(existingMetres),
            correctedChainage = Chainage(existingMetres + offset),
            calculatedOffsetMetres = offset,
            isWithinVerifiedSpan = isWithinVerified,
            isExtrapolated = isExtrap,
            matchStatus = status
        )
    }

    /**
     * Builds a zero-offset identity model so users can convert any file into a clean Single
     * Continuous Centreline with auto-generated or preserved chainages even without applying an offset.
     */
    fun buildIdentitySingleCentrelineModel(centreline: CentrelineResult): GlobalCorrectionModel? {
        if (centreline.points.size < 2) return null
        return GlobalCorrectionModel(
            modelType = GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET,
            consistencyToleranceMetres = DEFAULT_CONSISTENCY_TOLERANCE_METRES,
            extrapolationRule = ExtrapolationRule.HOLD_NEAREST_ENDPOINT,
            constantOffsetMetres = 0L,
            minOffsetMetres = 0L,
            maxOffsetMetres = 0L,
            offsetSpreadMetres = 0L,
            sortedVerifiedReferences = emptyList(),
            verifiedCoverageStartDistMetres = 0.0,
            verifiedCoverageEndDistMetres = centreline.totalLengthMetres,
            unverifiedSections = emptyList(),
            largeGapWarnings = emptyList(),
            geometryOrOrderErrors = emptyList(),
            overallStatus = ReferenceValidationStatus.VERIFIED,
            requiresUserApproval = false,
            isApprovedByUser = true,
            manualOffsetOverrideMetres = 0L,
            summaryMessage = "Single Continuous Centreline (0 m offset — original/generated chainages preserved).",
            isManualGlobalModel = true,
            consensusOffsetMetres = 0L,
            outlierReferenceIds = emptyList(),
            hasConsensusWithOutliers = false
        )
    }

    /**
     * Applies the user-approved [GlobalCorrectionModel] across the entire imported alignment,
     * supporting optional automatic chainage generation at configurable intervals (100 m, 250 m,
     * 500 m, 1,000 m, or custom), manual start chainage, and increasing/decreasing directions.
     * Geographic coordinates of the alignment are never distorted.
     */
    fun applyGlobalCorrection(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        model: GlobalCorrectionModel,
        allowReapplyOnPreviouslyCorrectedFile: Boolean = false,
        chainageConfig: ChainageGenerationConfig = ChainageGenerationConfig()
    ): Result<ConvertedAlignmentResult> {
        if (centreline.points.size < 2) {
            return Result.failure(IllegalStateException("Approved centreline is required before converting."))
        }
        val isZeroOffsetIdentity = model.isManualGlobalModel && (model.constantOffsetMetres == 0L)
        if (pkg.alreadyGlobalCorrected && !allowReapplyOnPreviouslyCorrectedFile && !isZeroOffsetIdentity) {
            return Result.failure(
                IllegalStateException("This file already has Global Chainage Correction applied. Reset to original file or confirm reprocessing to prevent duplicate offsets.")
            )
        }

        val totalLen = centreline.totalLengthMetres
        val dirSign = if (chainageConfig.direction == AlignmentDirection.DECREASING) -1L else 1L
        val manualStart = chainageConfig.manualStartChainageMetres

        val origStartMetres = manualStart ?: existingChainageAtDistance(pkg, centreline, 0.0)
        val origEndMetres = if (manualStart != null) {
            (manualStart + dirSign * totalLen.roundToLong()).coerceAtLeast(0L)
        } else {
            existingChainageAtDistance(pkg, centreline, totalLen)
        }

        val startOffset = computeOffsetAtDistance(model, 0.0).first
        val endOffset = computeOffsetAtDistance(model, totalLen).first

        val correctedStart = Chainage((origStartMetres + startOffset).coerceAtLeast(0L))
        val correctedEnd = Chainage((origEndMetres + endOffset).coerceAtLeast(0L))

        val requestedInterval = chainageConfig.effectiveIntervalMetres
        val shouldGenerateByInterval = requestedInterval != null ||
            manualStart != null ||
            pkg.chainagePlacemarks.isEmpty()

        val rawEntries = if (!shouldGenerateByInterval && pkg.chainagePlacemarks.isNotEmpty()) {
            pkg.chainagePlacemarks.map { pm ->
                val proj = CentrelineGenerator.projectOntoPolyline(
                    pm.point,
                    centreline.points,
                    centreline.cumulativeDistancesMetres
                )
                val (off, isOutside) = computeOffsetAtDistance(model, proj.distanceAlongMetres)
                val isVerified = proj.distanceAlongMetres in
                    (model.verifiedCoverageStartDistMetres - 1.0)..(model.verifiedCoverageEndDistMetres + 1.0)
                val isExtrap = isOutside && (
                    model.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ||
                        model.extrapolationRule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT
                    )
                CorrectedPlacemarkEntry(
                    id = pm.id,
                    originalLabel = pm.originalLabel,
                    originalChainage = pm.originalChainage,
                    correctedChainage = Chainage((pm.originalChainage.metres + off).coerceAtLeast(0L)),
                    offsetMetres = off,
                    point = pm.point, // Exact original geographic coordinates untouched!
                    distanceAlongMetres = proj.distanceAlongMetres,
                    folderPath = pm.folderPath,
                    description = pm.description,
                    carriagewayClass = pm.carriagewayClass,
                    isExtrapolated = isExtrap,
                    isVerifiedCoverage = isVerified
                )
            }
        } else {
            val interval = (requestedInterval ?: 100.0).coerceIn(10.0, 10_000.0)
            generateStationsAlongCentreline(
                pkg = pkg,
                centreline = centreline,
                model = model,
                intervalMetres = interval,
                manualStartMetres = manualStart,
                direction = chainageConfig.direction
            )
        }

        // Prevent duplicate chainage markers at the same distance/chainage
        val correctedEntries = deduplicateCorrectedStations(rawEntries)

        // Verify monotonic chainage progression after conversion (within calibrated span if partial range)
        val orderedByDist = correctedEntries.sortedBy { it.distanceAlongMetres }
        var progressionValid = true
        val validationNotes = mutableListOf<String>()
        val expectIncreasing = origEndMetres >= origStartMetres
        val rangeStartBound = model.appliedRangeStartDistMetres
        val rangeEndBound = model.appliedRangeEndDistMetres

        val monotonicCheckList = if (rangeStartBound != null && rangeEndBound != null) {
            orderedByDist.filter { it.distanceAlongMetres in (rangeStartBound - 1.0)..(rangeEndBound + 1.0) }
        } else {
            orderedByDist
        }

        for (i in 0 until monotonicCheckList.size - 1) {
            val a = monotonicCheckList[i]
            val b = monotonicCheckList[i + 1]
            if (abs(b.distanceAlongMetres - a.distanceAlongMetres) < 5.0) continue
            val deltaCorr = b.correctedChainage.metres - a.correctedChainage.metres
            if ((expectIncreasing && deltaCorr < -2L) || (!expectIncreasing && deltaCorr > 2L)) {
                progressionValid = false
                validationNotes.add(
                    "Chainage progression reversal near ${a.correctedChainage.format()} → ${b.correctedChainage.format()}. Check reference points."
                )
                break
            }
        }

        if (progressionValid) {
            validationNotes.add(
                "Continuous chainage verified (${correctedStart.format()} → ${correctedEnd.format()}, ${correctedEntries.size} markers)."
            )
        }
        if (rangeStartBound != null && rangeEndBound != null) {
            validationNotes.add(
                "Correction applied to ${model.appliedRangeLabel} (${formatLengthKmReadable(rangeEndBound - rangeStartBound)})."
            )
        }
        if (requestedInterval != null) {
            validationNotes.add("Chainage stations generated along centreline every ${requestedInterval.roundToLong()} m.")
        }
        if (model.unverifiedSections.isNotEmpty()) {
            validationNotes.add("${model.unverifiedSections.size} section(s) outside verified reference span (${model.extrapolationRule.label}).")
        }
        validationNotes.addAll(model.largeGapWarnings)

        val offsetDisplay = when {
            isZeroOffsetIdentity -> "0 m (Single Centreline Conversion)"
            model.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ->
                "${formatSignedMetres(model.constantOffsetMetres ?: 0L)} (Constant Global Offset)"
            else ->
                "${formatSignedMetres(model.minOffsetMetres)} to ${formatSignedMetres(model.maxOffsetMetres)} (Variable Interpolated)"
        }

        val comparisonRows = listOf(
            ChainageComparisonRow(
                label = "Start Chainage",
                existingValue = Chainage(origStartMetres).format(),
                correctedValue = correctedStart.format(),
                highlight = true
            ),
            ChainageComparisonRow(
                label = "End Chainage",
                existingValue = Chainage(origEndMetres).format(),
                correctedValue = correctedEnd.format(),
                highlight = true
            ),
            ChainageComparisonRow(
                label = "Correction",
                existingValue = "0 m (Original)",
                correctedValue = offsetDisplay,
                highlight = true
            ),
            ChainageComparisonRow(
                label = "Centreline",
                existingValue = if (pkg.hasExistingCentreline) "Existing Detected" else "Not Present",
                correctedValue = "${centreline.sourceType.label} (${formatLengthKmReadable(centreline.totalLengthMetres)})"
            ),
            ChainageComparisonRow(
                label = "Chainage Markers",
                existingValue = "${pkg.chainagePlacemarks.size} source pts",
                correctedValue = "${correctedEntries.size} clean stations"
            ),
            ChainageComparisonRow(
                label = "GPS Coordinates",
                existingValue = "Original (${pkg.coordinateSystem})",
                correctedValue = "100% Preserved"
            )
        )

        return Result.success(
            ConvertedAlignmentResult(
                id = UUID.randomUUID().toString(),
                sourcePackageId = pkg.id,
                originalFileName = pkg.fileName,
                baseOutputName = pkg.baseName,
                appliedAtMs = System.currentTimeMillis(),
                model = model,
                centreline = centreline,
                originalStartChainage = Chainage(origStartMetres),
                originalEndChainage = Chainage(origEndMetres),
                correctedStartChainage = correctedStart,
                correctedEndChainage = correctedEnd,
                correctedPlacemarks = correctedEntries,
                comparisonRows = comparisonRows,
                chainageProgressionValid = progressionValid,
                validationNotes = validationNotes
            )
        )
    }

    private fun deduplicateCorrectedStations(entries: List<CorrectedPlacemarkEntry>): List<CorrectedPlacemarkEntry> {
        if (entries.size <= 1) return entries
        val sorted = entries.sortedBy { it.distanceAlongMetres }
        val clean = ArrayList<CorrectedPlacemarkEntry>(sorted.size)
        for (entry in sorted) {
            val prev = clean.lastOrNull()
            if (prev != null &&
                abs(prev.correctedChainage.metres - entry.correctedChainage.metres) < 2L &&
                abs(prev.distanceAlongMetres - entry.distanceAlongMetres) < 15.0
            ) {
                continue
            }
            clean.add(entry)
        }
        return clean
    }

    private fun generateStationsAlongCentreline(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        model: GlobalCorrectionModel,
        intervalMetres: Double,
        manualStartMetres: Long? = null,
        direction: AlignmentDirection = centreline.direction
    ): List<CorrectedPlacemarkEntry> {
        val total = centreline.totalLengthMetres
        if (total <= 1.0) return emptyList()
        val safeInterval = intervalMetres.coerceAtLeast(10.0)
        val dirSign = if (direction == AlignmentDirection.DECREASING) -1L else 1L
        val result = mutableListOf<CorrectedPlacemarkEntry>()
        var d = 0.0
        var idx = 0

        fun buildStation(dist: Double, id: String, desc: String): CorrectedPlacemarkEntry {
            val pt = CentrelineGenerator.interpolatePointAtDistance(
                centreline.points,
                centreline.cumulativeDistancesMetres,
                dist
            )
            val origMetres = if (manualStartMetres != null) {
                (manualStartMetres + dirSign * dist.roundToLong()).coerceAtLeast(0L)
            } else {
                existingChainageAtDistance(pkg, centreline, dist).coerceAtLeast(0L)
            }
            val origCh = Chainage(origMetres)
            val (off, isOutside) = computeOffsetAtDistance(model, dist)
            val isVerified = dist in (model.verifiedCoverageStartDistMetres - 1.0)..(model.verifiedCoverageEndDistMetres + 1.0)
            return CorrectedPlacemarkEntry(
                id = id,
                originalLabel = origCh.format(),
                originalChainage = origCh,
                correctedChainage = Chainage((origCh.metres + off).coerceAtLeast(0L)),
                offsetMetres = off,
                point = pt,
                distanceAlongMetres = dist,
                folderPath = listOf("Chainage Markers"),
                description = desc,
                carriagewayClass = CarriagewayClass.CENTRELINE,
                isExtrapolated = isOutside && model.extrapolationRule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT,
                isVerifiedCoverage = isVerified
            )
        }

        while (d < total - 1.0) {
            result.add(buildStation(d, "gen-st-$idx", "Centreline chainage station"))
            idx++
            d += safeInterval
        }
        // Always include exact end station (avoiding near-duplicate if last station was within 2 m of end)
        val lastDist = result.lastOrNull()?.distanceAlongMetres ?: -100.0
        if (total - lastDist > 2.0) {
            result.add(buildStation(total, "gen-st-end", "Centreline end station"))
        }
        return result
    }

    private fun distanceForExistingChainage(
        pkg: ImportedAlignmentPackage,
        centreline: CentrelineResult,
        targetExistingMetres: Long
    ): Double {
        val total = centreline.totalLengthMetres
        val startCh = existingChainageAtDistance(pkg, centreline, 0.0)
        val endCh = existingChainageAtDistance(pkg, centreline, total)
        if (endCh == startCh) return 0.0
        val frac = (targetExistingMetres - startCh).toDouble() / (endCh - startCh).toDouble()
        return (frac * total).coerceIn(0.0, total)
    }

    private fun minDistanceToClass(
        pkg: ImportedAlignmentPackage,
        point: GeoPoint,
        targetClass: CarriagewayClass
    ): Double? {
        var best = Double.MAX_VALUE
        var found = false
        for (g in pkg.geometries) {
            if (g.carriagewayClass != targetClass) continue
            for (path in g.linePaths) {
                if (path.size >= 2) {
                    val d = CentrelineGenerator.projectOntoPolyline(point, path).distanceMetres
                    if (d < best) {
                        best = d
                        found = true
                    }
                }
            }
            for (ring in g.polygonRings) {
                if (ring.size >= 3) {
                    val d = CentrelineGenerator.projectOntoPolyline(point, ring).distanceMetres
                    if (d < best) {
                        best = d
                        found = true
                    }
                }
            }
        }
        return if (found) best else null
    }
}
